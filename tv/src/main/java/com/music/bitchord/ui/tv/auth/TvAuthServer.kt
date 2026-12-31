package com.music.bitchord.ui.tv.auth

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import com.music.bitchord.R
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.apple.AppleMusicTvRepository
import com.music.bitchord.data.spotify.SpotifyTvRepository
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.TvMusicSource
import com.music.bitchord.data.settings.TvSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

data class TvRemoteQueueItem(
    val index: Int,
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String?,
)

data class TvRemoteStatus(
    val isPlaying: Boolean,
    val title: String,
    val artist: String,
    val artworkUrl: String?,
    val currentPositionMs: Long,
    val durationMs: Long,
    val repeatMode: Int = 0,
    val shuffleEnabled: Boolean = false,
    val upNext: List<TvRemoteQueueItem> = emptyList(),
)

data class TvLocalAddressInfo(
    val ip: String,
    val prefixLength: Int,
)

data class TvServerEndpoint(
    val port: Int,
    val ip: String,
    val pairingToken: String,
)

enum class TvCommandStatus(val wireName: String) {
    EXECUTED("executed"),
    ACCEPTED("accepted"),
    INVALID("invalid"),
    UNAVAILABLE("unavailable"),
    FAILED("failed"),
}

data class TvCommandResult(
    val status: TvCommandStatus,
    val detail: String? = null,
)

object TvAuthServer {

    private const val TAG = "TvAuthServer"
    private const val DEFAULT_PORT = 8765

    // Resource limits for 2 GB RAM Android TV devices.
    // Search is capped to 2 permits out of 6 workers so at least 4 slots stay reserved for controls.
    private const val MAX_CONCURRENT_CLIENTS = 6
    private const val MAX_CONCURRENT_SEARCHES = 2
    private const val SOCKET_TIMEOUT_MS = 10_000
    private const val COMMAND_TIMEOUT_MS = 4_000L
    private const val SEARCH_TIMEOUT_MS = 8_000L
    private const val PLAY_TIMEOUT_MS = 12_000L
    private const val SESSION_TOKEN_TTL_MS = 7 * 24 * 60 * 60 * 1000L // 7-day rolling LAN session token
    private const val MAX_REQUEST_LINE_BYTES = 2_048
    private const val MAX_HEADER_LINES = 64
    private const val MAX_HEADER_LINE_BYTES = 4_096
    private const val MAX_BODY_BYTES = 524_288

    private val VIRTUAL_IFACE_PREFIXES = listOf(
        "tun", "tap", "ppp", "wg", "rmnet", "veth", "docker", "br-", "p2p", "dummy", "lo",
    )

    private val secureRandom = SecureRandom()
    private val lifecycleMutex = Mutex()
    private val lifecycleLock = Any()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var workerPool: ExecutorService? = null

    @Volatile
    private var concurrencyPermits: Semaphore = Semaphore(MAX_CONCURRENT_CLIENTS)

    @Volatile
    private var searchPermits: Semaphore = Semaphore(MAX_CONCURRENT_SEARCHES)

    @Volatile
    private var activeAddressInfo: TvLocalAddressInfo? = null

    @Volatile
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var latestStatusSnapshot: TvRemoteStatus? = null

    @Volatile
    private var sessionTokenIssuedAtMs: Long = System.currentTimeMillis()

    @Volatile
    private var sessionRevoked: Boolean = false

    // Exclusive single-device controller lock (prevents a 2nd phone from hijacking TV)
    private const val CLIENT_LOCK_TTL_MS = 25_000L
    private val clientLockMonitor = Any()
    @Volatile
    private var activeClientId: String? = null
    @Volatile
    private var activeClientName: String = ""
    @Volatile
    private var activeClientLastSeenMs: Long = 0L

    @Volatile
    var sessionToken: String = generateSessionToken()
        private set

    @Volatile
    private var cookieCallback: ((String) -> Unit)? = null

    private val isRunning = AtomicBoolean(false)

    private val _endpoint = MutableStateFlow<TvServerEndpoint?>(null)
    val endpoint: StateFlow<TvServerEndpoint?> = _endpoint.asStateFlow()

    private val _connectedDeviceName = MutableStateFlow<String?>(null)
    val connectedDeviceName: StateFlow<String?> = _connectedDeviceName.asStateFlow()

    // Separate, verified suspend remote callbacks (bound to real MediaController / Activity by TvApp)
    @Volatile
    var onPlayAction: (suspend () -> TvCommandResult)? = null

    @Volatile
    var onPauseAction: (suspend () -> TvCommandResult)? = null

    @Volatile
    var onPlayPauseAction: (suspend () -> TvCommandResult)? = null

    @Volatile
    var onNextAction: (suspend () -> TvCommandResult)? = null

    @Volatile
    var onPreviousAction: (suspend () -> TvCommandResult)? = null

    @Volatile
    var onSeekAction: (suspend (Long) -> TvCommandResult)? = null

    @Volatile
    var onPlaySongAction: (suspend (Song) -> TvCommandResult)? = null

    @Volatile
    var onPlayQueueAction: (suspend (List<Song>, Int, Boolean, String?) -> TvCommandResult)? = null

    @Volatile
    var onPlayNextSongAction: (suspend (Song) -> TvCommandResult)? = null

    @Volatile
    var onAddToQueueSongAction: (suspend (Song) -> TvCommandResult)? = null

    @Volatile
    var onExtraAction: (suspend (String) -> TvCommandResult)? = null

    @Volatile
    var onQueueEditAction: (suspend (String, Int, Int) -> TvCommandResult)? = null

    @Volatile
    private var cachedLogoPng: ByteArray? = null

    @Volatile
    var onKeyAction: (suspend (String) -> TvCommandResult)? = null

    val currentEndpoint: Pair<Int, String>?
        get() = _endpoint.value?.let { Pair(it.port, it.ip) }

    /** Publishes an immutable playback snapshot from the UI/main thread for safe HTTP worker reads. */
    fun updatePlaybackStatus(status: TvRemoteStatus?) {
        latestStatusSnapshot = status
    }

    private fun generateSessionToken(): String {
        val bytes = ByteArray(8)
        secureRandom.nextBytes(bytes)
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    /** Rotates the session token (invalidating any previously issued token) and refreshes observable endpoint state. */
    fun rotateSessionToken() {
        synchronized(lifecycleLock) {
            sessionToken = generateSessionToken()
            sessionTokenIssuedAtMs = System.currentTimeMillis()
            sessionRevoked = false
            synchronized(clientLockMonitor) {
                activeClientId = null
                activeClientName = ""
                activeClientLastSeenMs = 0L
                _connectedDeviceName.value = null
            }
            val sock = serverSocket
            val info = activeAddressInfo
            if (isRunning.get() && sock != null && !sock.isClosed && info != null) {
                _endpoint.value = TvServerEndpoint(sock.localPort, info.ip, sessionToken)
            }
        }
    }

    /** Disconnects any currently paired phone and optionally rotates the QR session token. */
    fun disconnectActiveClient(rotateToken: Boolean = true) {
        synchronized(clientLockMonitor) {
            activeClientId = null
            activeClientName = ""
            activeClientLastSeenMs = 0L
            _connectedDeviceName.value = null
        }
        if (rotateToken) {
            rotateSessionToken()
        }
    }

    /** Re-evaluates the active phone lock TTL and clears the connected state if the phone timed out. */
    fun refreshConnectedDeviceState() {
        val now = System.currentTimeMillis()
        synchronized(clientLockMonitor) {
            val current = activeClientId
            val expired = current == null || (now - activeClientLastSeenMs) > CLIENT_LOCK_TTL_MS
            if (expired) {
                activeClientId = null
                activeClientName = ""
                activeClientLastSeenMs = 0L
                _connectedDeviceName.value = null
            } else {
                _connectedDeviceName.value = activeClientName.ifBlank { "Phone Remote" }
            }
        }
    }

    /** Immediately revokes the current session token so any connected phone must rescan the QR code. */
    fun revokeSessionToken() {
        synchronized(lifecycleLock) {
            sessionRevoked = true
            sessionToken = generateSessionToken()
            sessionTokenIssuedAtMs = 0L
            synchronized(clientLockMonitor) {
                activeClientId = null
                activeClientName = ""
                activeClientLastSeenMs = 0L
                _connectedDeviceName.value = null
            }
        }
    }

    fun buildPairingUrl(ip: String, port: Int, token: String = sessionToken): String =
        "http://$ip:$port/?token=$token"

    fun buildRemoteUrl(ip: String, port: Int, token: String = sessionToken): String =
        "http://$ip:$port/remote?token=$token"

    fun buildListenBrainzUrl(ip: String, port: Int, token: String = sessionToken): String =
        "http://$ip:$port/listenbrainz?token=$token"

    fun buildSpotifyUrl(ip: String, port: Int, token: String = sessionToken): String =
        "http://$ip:$port/spotify?token=$token"

    fun clearCookieCallback() {
        cookieCallback = null
    }

    private fun isTokenValid(candidate: String?): Boolean {
        if (sessionRevoked || candidate.isNullOrBlank()) return false
        val ageMs = System.currentTimeMillis() - sessionTokenIssuedAtMs
        if (ageMs < 0L || ageMs > SESSION_TOKEN_TTL_MS) return false
        val expected = sessionToken.toByteArray(StandardCharsets.UTF_8)
        val provided = candidate.trim().toByteArray(StandardCharsets.UTF_8)
        return MessageDigest.isEqual(expected, provided)
    }

    private fun isUsableLanIpv4(addr: InetAddress): Boolean {
        if (addr !is Inet4Address) return false
        if (addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isMulticastAddress || addr.isAnyLocalAddress) {
            return false
        }
        return true
    }

    private fun pickIpv4LinkAddress(addresses: List<LinkAddress>): TvLocalAddressInfo? {
        val ipv4 = addresses.filter { isUsableLanIpv4(it.address) }
        val preferred = ipv4.firstOrNull { it.address.isSiteLocalAddress } ?: ipv4.firstOrNull() ?: return null
        val host = preferred.address.hostAddress ?: return null
        return TvLocalAddressInfo(ip = host, prefixLength = preferred.prefixLength.coerceIn(1, 32))
    }

    /**
     * Resolves the TV's usable LAN IPv4 address + subnet prefix, preferring Android's active
     * non-VPN Wi-Fi/Ethernet network LinkProperties over blind interface enumeration.
     */
    fun getLocalAddressInfo(context: Context? = appContext): TvLocalAddressInfo? {
        val ctx = context?.applicationContext ?: appContext
        if (ctx != null) {
            appContext = ctx
            try {
                val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val activeNet = cm.activeNetwork
                    val activeCaps = activeNet?.let { cm.getNetworkCapabilities(it) }
                    val activeIsLan = activeCaps != null &&
                        !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                        (activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                            activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))

                    if (activeNet != null && activeIsLan) {
                        cm.getLinkProperties(activeNet)?.linkAddresses?.let { addrs ->
                            pickIpv4LinkAddress(addrs)?.let { return it }
                        }
                    }

                    @Suppress("DEPRECATION")
                    val allNets = cm.allNetworks
                    val rankedNets = allNets.sortedBy { net ->
                        val caps = cm.getNetworkCapabilities(net)
                        when {
                            caps == null -> 99
                            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> 50
                            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 0
                            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 1
                            else -> 10
                        }
                    }
                    for (net in rankedNets) {
                        val caps = cm.getNetworkCapabilities(net) ?: continue
                        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                            !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                        ) continue
                        cm.getLinkProperties(net)?.linkAddresses?.let { addrs ->
                            pickIpv4LinkAddress(addrs)?.let { return it }
                        }
                    }

                    if (activeNet != null) {
                        cm.getLinkProperties(activeNet)?.linkAddresses?.let { addrs ->
                            pickIpv4LinkAddress(addrs)?.let { return it }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "ConnectivityManager lookup failed, falling back to NetworkInterface", e)
            }
        }

        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.let { java.util.Collections.list(it) }.orEmpty()
                .filter { iface ->
                    if (iface.isLoopback || !iface.isUp || iface.isVirtual) return@filter false
                    val name = iface.name.orEmpty().lowercase()
                    VIRTUAL_IFACE_PREFIXES.none { name.startsWith(it) }
                }
                .sortedBy { iface ->
                    val name = iface.name.orEmpty().lowercase()
                    when {
                        name.startsWith("eth") -> 0
                        name.startsWith("wlan") || name.startsWith("wifi") -> 1
                        else -> 2
                    }
                }

            var fallback: TvLocalAddressInfo? = null
            for (iface in interfaces) {
                for (ifaceAddr in iface.interfaceAddresses) {
                    val addr = ifaceAddr.address ?: continue
                    if (!isUsableLanIpv4(addr)) continue
                    val host = addr.hostAddress ?: continue
                    val prefix = ifaceAddr.networkPrefixLength.toInt().coerceIn(1, 32)
                    val info = TvLocalAddressInfo(ip = host, prefixLength = prefix)
                    if (addr.isSiteLocalAddress) return info
                    if (fallback == null) fallback = info
                }
            }
            return fallback
        } catch (e: Exception) {
            Log.w(TAG, "Failed to resolve local IP", e)
        }
        return null
    }

    fun getLocalIpAddress(context: Context? = appContext): String? =
        getLocalAddressInfo(context)?.ip

    private fun refreshActiveAddress() {
        synchronized(lifecycleLock) {
            val sock = serverSocket
            if (!isRunning.get() || sock == null || sock.isClosed) {
                _endpoint.value = null
                return
            }
            val prevIp = activeAddressInfo?.ip
            val info = getLocalAddressInfo(appContext)
            activeAddressInfo = info
            if (info == null) {
                _endpoint.value = null
                return
            }
            // If the TV switched interfaces/IPs, rotate the session token so stale links are invalidated
            if (prevIp != null && prevIp != info.ip) {
                sessionToken = generateSessionToken()
                sessionTokenIssuedAtMs = System.currentTimeMillis()
                sessionRevoked = false
            }
            _endpoint.value = TvServerEndpoint(sock.localPort, info.ip, sessionToken)
        }
    }

    private fun registerNetworkMonitorLocked(context: Context?) {
        val ctx = context?.applicationContext ?: return
        if (networkCallback != null) return
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refreshActiveAddress()
            override fun onLost(network: Network) = refreshActiveAddress()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = refreshActiveAddress()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refreshActiveAddress()
        }
        runCatching {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .build()
            cm.registerNetworkCallback(request, cb)
            networkCallback = cb
        }.onFailure {
            Log.w(TAG, "Failed to register network monitor", it)
        }
    }

    private fun unregisterNetworkMonitorLocked() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    private fun ipv4ToInt(addr: Inet4Address): Int {
        val b = addr.address
        return ((b[0].toInt() and 0xFF) shl 24) or
            ((b[1].toInt() and 0xFF) shl 16) or
            ((b[2].toInt() and 0xFF) shl 8) or
            (b[3].toInt() and 0xFF)
    }

    private fun isClientOnSameSubnet(clientAddress: InetAddress?, localInfo: TvLocalAddressInfo?): Boolean {
        if (clientAddress !is Inet4Address || localInfo == null) return true
        val localAddr = runCatching { InetAddress.getByName(localInfo.ip) as? Inet4Address }.getOrNull() ?: return true
        val prefix = localInfo.prefixLength.coerceIn(1, 32)
        val mask = if (prefix == 32) -1 else (-1 shl (32 - prefix))
        return (ipv4ToInt(clientAddress) and mask) == (ipv4ToInt(localAddr) and mask)
    }

    /**
     * Starts the persistent companion/auth HTTP server if not already running.
     * Protected by [lifecycleMutex] + [lifecycleLock] so simultaneous calls never create duplicate sockets.
     */
    suspend fun ensureStarted(
        context: Context? = null,
        onCookieReceived: ((String) -> Unit)? = null,
    ): Pair<Int, String>? = lifecycleMutex.withLock {
        withContext(Dispatchers.IO) {
            synchronized(lifecycleLock) {
                if (context != null) appContext = context.applicationContext
                if (onCookieReceived != null) cookieCallback = onCookieReceived

                val existing = serverSocket
                if (isRunning.get() && existing != null && !existing.isClosed) {
                    registerNetworkMonitorLocked(appContext)
                    val freshInfo = getLocalAddressInfo(appContext) ?: activeAddressInfo
                    if (freshInfo != null) {
                        activeAddressInfo = freshInfo
                        if (sessionRevoked || (System.currentTimeMillis() - sessionTokenIssuedAtMs) > SESSION_TOKEN_TTL_MS) {
                            sessionToken = generateSessionToken()
                            sessionTokenIssuedAtMs = System.currentTimeMillis()
                            sessionRevoked = false
                        }
                        _endpoint.value = TvServerEndpoint(existing.localPort, freshInfo.ip, sessionToken)
                        return@synchronized Pair(existing.localPort, freshInfo.ip)
                    }
                }

                stopLocked(preserveCookieCallback = onCookieReceived != null)

                val addrInfo = getLocalAddressInfo(appContext) ?: return@synchronized null
                try {
                    val socket = try {
                        ServerSocket(DEFAULT_PORT)
                    } catch (_: Exception) {
                        ServerSocket(0)
                    }
                    sessionToken = generateSessionToken()
                    sessionTokenIssuedAtMs = System.currentTimeMillis()
                    sessionRevoked = false
                    activeAddressInfo = addrInfo
                    val pool = Executors.newFixedThreadPool(MAX_CONCURRENT_CLIENTS)
                    val permits = Semaphore(MAX_CONCURRENT_CLIENTS)
                    val sPermits = Semaphore(MAX_CONCURRENT_SEARCHES)
                    serverSocket = socket
                    workerPool = pool
                    concurrencyPermits = permits
                    searchPermits = sPermits
                    isRunning.set(true)
                    registerNetworkMonitorLocked(appContext)

                    _endpoint.value = TvServerEndpoint(socket.localPort, addrInfo.ip, sessionToken)

                    Thread({
                        while (isRunning.get() && !socket.isClosed) {
                            try {
                                val client = socket.accept()
                                if (!permits.tryAcquire()) {
                                    rejectBusy(client)
                                    continue
                                }
                                try {
                                    pool.execute {
                                        try {
                                            handleClient(client)
                                        } finally {
                                            permits.release()
                                        }
                                    }
                                } catch (_: Exception) {
                                    permits.release()
                                    runCatching { client.close() }
                                }
                            } catch (_: Exception) {
                                if (!isRunning.get()) break
                            }
                        }
                    }, "TvAuthServer-Accept").apply {
                        isDaemon = true
                        start()
                    }

                    Pair(socket.localPort, addrInfo.ip)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to start TV server", e)
                    stopLocked(preserveCookieCallback = false)
                    null
                }
            }
        }
    }

    suspend fun start(
        onCookieReceived: ((String) -> Unit)? = null,
    ): Pair<Int, String>? = ensureStarted(context = appContext, onCookieReceived = onCookieReceived)

    fun stop() {
        synchronized(lifecycleLock) {
            stopLocked(preserveCookieCallback = false)
        }
    }

    private fun stopLocked(preserveCookieCallback: Boolean) {
        isRunning.set(false)
        if (!preserveCookieCallback) cookieCallback = null
        activeAddressInfo = null
        _endpoint.value = null
        unregisterNetworkMonitorLocked()
        try {
            serverSocket?.close()
        } catch (_: Exception) {}
        serverSocket = null
        try {
            workerPool?.shutdownNow()
        } catch (_: Exception) {}
        workerPool = null
    }

    private fun rejectBusy(client: Socket) {
        try {
            client.soTimeout = 2_000
            sendJsonResponse(
                client.getOutputStream(),
                statusCode = 503,
                statusText = "Service Unavailable",
                json = """{"error":"Server busy. Please retry."}""",
            )
        } catch (_: Exception) {
        } finally {
            runCatching { client.close() }
        }
    }

    private class LineTooLongException : IOException("HTTP line exceeded maximum length")

    private fun readBoundedLine(input: BufferedInputStream, maxBytes: Int): String? {
        val buf = ByteArrayOutputStream(128)
        var sawAny = false
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (sawAny) buf.toString(StandardCharsets.UTF_8.name()) else null
            }
            sawAny = true
            if (b == '\n'.code) {
                break
            }
            if (b != '\r'.code) {
                if (buf.size() >= maxBytes) throw LineTooLongException()
                buf.write(b)
            }
        }
        return buf.toString(StandardCharsets.UTF_8.name())
    }

    private fun readExactBytesOrNull(input: BufferedInputStream, length: Int): ByteArray? {
        val data = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val count = input.read(data, offset, length - offset)
            if (count <= 0) return null
            offset += count
        }
        return data
    }

    private fun sendCommandResult(output: OutputStream, result: TvCommandResult?) {
        if (result == null) {
            sendJsonResponse(
                output,
                504,
                "Gateway Timeout",
                """{"success":false,"status":"timeout","error":"Command timed out on TV"}""",
            )
            return
        }
        val payload = JSONObject().apply {
            put("success", result.status == TvCommandStatus.EXECUTED || result.status == TvCommandStatus.ACCEPTED)
            put("status", result.status.wireName)
            if (!result.detail.isNullOrBlank()) {
                put("error", result.detail)
            }
        }.toString()

        when (result.status) {
            TvCommandStatus.EXECUTED -> sendJsonResponse(output, 200, "OK", payload)
            TvCommandStatus.ACCEPTED -> sendJsonResponse(output, 202, "Accepted", payload)
            TvCommandStatus.INVALID -> sendJsonResponse(output, 400, "Bad Request", payload)
            TvCommandStatus.UNAVAILABLE -> sendJsonResponse(output, 503, "Service Unavailable", payload)
            TvCommandStatus.FAILED -> sendJsonResponse(output, 502, "Bad Gateway", payload)
        }
    }

    private fun handleClient(client: Socket) {
        try {
            client.soTimeout = SOCKET_TIMEOUT_MS
            val input = BufferedInputStream(client.getInputStream())
            val output = client.getOutputStream()

            val remoteAddr = client.inetAddress
            if (remoteAddr != null && !remoteAddr.isSiteLocalAddress && !remoteAddr.isLoopbackAddress) {
                sendJsonResponse(output, 403, "Forbidden", """{"error":"Local home network access only"}""")
                return
            }

            val requestLine = try {
                readBoundedLine(input, MAX_REQUEST_LINE_BYTES)
            } catch (_: LineTooLongException) {
                sendJsonResponse(output, 414, "URI Too Long", """{"error":"Request line too long"}""")
                return
            } ?: return

            val parts = requestLine.trim().split(" ")
            if (parts.size < 2) {
                sendJsonResponse(output, 400, "Bad Request", """{"error":"Malformed request line"}""")
                return
            }
            val method = parts[0].uppercase()
            if (method !in setOf("GET", "POST", "HEAD")) {
                sendJsonResponse(output, 405, "Method Not Allowed", """{"error":"Method not allowed"}""")
                return
            }

            val rawPath = parts[1]
            val path = rawPath.substringBefore("?")
            val query = if (rawPath.contains("?")) rawPath.substringAfter("?") else ""

            val headers = HashMap<String, String>()
            var headerCount = 0
            while (true) {
                val line = try {
                    readBoundedLine(input, MAX_HEADER_LINE_BYTES)
                } catch (_: LineTooLongException) {
                    sendJsonResponse(output, 431, "Request Header Fields Too Large", """{"error":"Header too large"}""")
                    return
                } ?: break
                if (line.isEmpty()) break
                headerCount++
                if (headerCount > MAX_HEADER_LINES) {
                    sendJsonResponse(output, 431, "Request Header Fields Too Large", """{"error":"Too many headers"}""")
                    return
                }
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    headers[key] = value
                }
            }

            val contentLengthHeader = headers["content-length"]
            val contentLength = if (contentLengthHeader != null) {
                contentLengthHeader.toIntOrNull() ?: run {
                    sendJsonResponse(output, 400, "Bad Request", """{"error":"Invalid Content-Length"}""")
                    return
                }
            } else {
                0
            }

            if (contentLength < 0) {
                sendJsonResponse(output, 400, "Bad Request", """{"error":"Invalid Content-Length"}""")
                return
            }
            if (contentLength > MAX_BODY_BYTES) {
                sendJsonResponse(output, 413, "Payload Too Large", """{"error":"Request body too large"}""")
                return
            }

            val requestBody = if (contentLength > 0) {
                val bodyBytes = readExactBytesOrNull(input, contentLength)
                if (bodyBytes == null) {
                    sendJsonResponse(output, 400, "Bad Request", """{"error":"Incomplete request body"}""")
                    return
                }
                String(bodyBytes, StandardCharsets.UTF_8)
            } else {
                ""
            }

            if ((path == "/logo.png" || path == "/favicon.ico") && method == "GET") {
                val logoBytes = loadLogoPngBytes()
                if (logoBytes != null) {
                    sendBinaryResponse(output, 200, "OK", "image/png", logoBytes, "public, max-age=86400")
                } else {
                    sendJsonResponse(output, 404, "Not Found", """{"error":"Logo unavailable"}""")
                }
                return
            }

            val localInfo = activeAddressInfo ?: getLocalAddressInfo(appContext)
            val sameSubnet = isClientOnSameSubnet(client.inetAddress, localInfo)
            val cookieToken = parseCookieHeader(headers["cookie"], "tv_session")

            // API endpoints accept token via X-Auth-Token header or same-origin tv_session cookie.
            // HTML pages accept ?token=, form token, tv_session cookie, or direct same-LAN entry.
            val providedToken = headers["x-auth-token"]
                ?: headers["x-remote-token"]
                ?: parseFormParam(requestBody, "token")
                ?: parseQueryParam(query, "token")
                ?: cookieToken

            val clientId = headers["x-client-id"]?.trim()?.takeIf { it.isNotBlank() }
                ?: parseFormParam(requestBody, "clientId")?.trim()?.takeIf { it.isNotBlank() }
                ?: client.inetAddress.hostAddress.orEmpty()
            val clientName = (
                headers["x-client-name"]?.trim()?.takeIf { it.isNotBlank() }
                    ?: parseFormParam(requestBody, "clientName")?.trim()?.takeIf { it.isNotBlank() }
                    ?: "Another device"
                ).take(60)

            // Instant QR connect & same-LAN zero-expiry: never show "Session Expired" on same Wi-Fi.
            val tokenValid = isTokenValid(providedToken)
            val isConnectAttempt = path == "/api/connect" && method == "POST"
            val isAuthorized = if (tokenValid || (sameSubnet && (isConnectAttempt || !sessionRevoked))) {
                sessionRevoked = false
                sessionTokenIssuedAtMs = System.currentTimeMillis()
                true
            } else {
                false
            }

            if (!isAuthorized) {
                if (path.startsWith("/api/")) {
                    sendJsonResponse(output, 401, "Unauthorized", """{"error":"Session disconnected. Rescan QR code on TV."}""")
                } else {
                    sendHtmlResponse(output, 401, "Unauthorized", getUnauthorizedHtml())
                }
                return
            }

            // Enforce single-device exclusive lock on all /api/ endpoints
            if (path.startsWith("/api/") && path != "/api/disconnect") {
                val now = System.currentTimeMillis()
                val blockedBy: String? = synchronized(clientLockMonitor) {
                    val current = activeClientId
                    val expired = current == null || (now - activeClientLastSeenMs) > CLIENT_LOCK_TTL_MS
                    if (!expired && current != clientId) {
                        activeClientName.ifBlank { "Another device" }
                    } else {
                        activeClientId = clientId
                        activeClientName = clientName
                        activeClientLastSeenMs = now
                        _connectedDeviceName.value = clientName.ifBlank { "Phone Remote" }
                        null
                    }
                }
                if (blockedBy != null) {
                    val safeName = blockedBy.replace('"', '\'')
                    sendJsonResponse(
                        output,
                        409,
                        "Conflict",
                        """{"error":"Another device ($safeName) is already connected to TV Music+. Disconnect it first.","lockedBy":"$safeName"}""",
                    )
                    return
                }
            }

            val sessionCookieHeader = "tv_session=$sessionToken; Path=/; SameSite=Lax; Max-Age=604800"

            when {
                // 0a. API: Exclusive Connect Handshake (instant QR connect)
                path == "/api/connect" && method == "POST" -> {
                    val json = JSONObject().apply {
                        put("connected", true)
                        put("source", com.music.bitchord.data.settings.TvSettings.tvMusicSource.value.id)
                        put("sessionToken", sessionToken)
                        put("tvIp", localInfo?.ip ?: "")
                    }
                    sendJsonResponse(output, 200, "OK", json.toString())
                }

                // 0b. API: Explicit Disconnect (immediately releases exclusive single-device lock)
                path == "/api/disconnect" && method == "POST" -> {
                    synchronized(clientLockMonitor) {
                        if (activeClientId == null || activeClientId == clientId) {
                            activeClientId = null
                            activeClientName = ""
                            activeClientLastSeenMs = 0L
                            _connectedDeviceName.value = null
                        }
                    }
                    sendJsonResponse(output, 200, "OK", """{"disconnected":true}""")
                }

                // 1. API: Get Current Status (thread-safe immutable snapshot)
                path == "/api/status" && method == "GET" -> {
                    val status = latestStatusSnapshot
                    if (status == null) {
                        sendJsonResponse(
                            output,
                            503,
                            "Service Unavailable",
                            """{"error":"TV player not connected yet"}""",
                        )
                    } else {
                        val json = JSONObject().apply {
                            put("isPlaying", status.isPlaying)
                            put("title", status.title)
                            put("artist", status.artist)
                            put("artworkUrl", status.artworkUrl ?: "")
                            put("currentPositionMs", status.currentPositionMs)
                            put("durationMs", status.durationMs)
                            put("repeatMode", status.repeatMode)
                            put("shuffleEnabled", status.shuffleEnabled)
                            put("upNext", JSONArray().apply {
                                status.upNext.forEach { s ->
                                    put(JSONObject().apply {
                                        put("index", s.index)
                                        put("videoId", s.videoId)
                                        put("title", s.title)
                                        put("artist", s.artist)
                                        put("thumbnailUrl", s.thumbnailUrl ?: "")
                                    })
                                }
                            })
                            put("source", com.music.bitchord.data.settings.TvSettings.tvMusicSource.value.id)
                            put("sameSubnet", sameSubnet)
                            put("tvIp", localInfo?.ip ?: "")
                            put("sessionToken", sessionToken)
                        }
                        sendJsonResponse(output, 200, "OK", json.toString())
                    }
                }

                // 2. API: Control Playback Actions (separate Play, Pause, Play/Pause; verified execution)
                path == "/api/action" && method == "POST" -> {
                    val action = parseFormParam(requestBody, "action")
                    val result: TvCommandResult? = when (action) {
                        "play" -> {
                            val h = onPlayAction
                            if (h == null) TvCommandResult(TvCommandStatus.UNAVAILABLE, "Play handler unavailable")
                            else runBlocking(Dispatchers.IO) { withTimeoutOrNull(COMMAND_TIMEOUT_MS) { h.invoke() } }
                        }
                        "pause" -> {
                            val h = onPauseAction
                            if (h == null) TvCommandResult(TvCommandStatus.UNAVAILABLE, "Pause handler unavailable")
                            else runBlocking(Dispatchers.IO) { withTimeoutOrNull(COMMAND_TIMEOUT_MS) { h.invoke() } }
                        }
                        "play_pause", "toggle" -> {
                            val h = onPlayPauseAction
                            if (h == null) TvCommandResult(TvCommandStatus.UNAVAILABLE, "Play/Pause handler unavailable")
                            else runBlocking(Dispatchers.IO) { withTimeoutOrNull(COMMAND_TIMEOUT_MS) { h.invoke() } }
                        }
                        "next" -> {
                            val h = onNextAction
                            if (h == null) TvCommandResult(TvCommandStatus.UNAVAILABLE, "Next handler unavailable")
                            else runBlocking(Dispatchers.IO) { withTimeoutOrNull(COMMAND_TIMEOUT_MS) { h.invoke() } }
                        }
                        "prev", "previous" -> {
                            val h = onPreviousAction
                            if (h == null) TvCommandResult(TvCommandStatus.UNAVAILABLE, "Previous handler unavailable")
                            else runBlocking(Dispatchers.IO) { withTimeoutOrNull(COMMAND_TIMEOUT_MS) { h.invoke() } }
                        }
                        "seek" -> {
                            val ms = parseFormParam(requestBody, "ms")?.toLongOrNull()
                            if (ms == null || ms < 0L) {
                                TvCommandResult(TvCommandStatus.INVALID, "Invalid seek position")
                            } else {
                                val h = onSeekAction
                                if (h == null) TvCommandResult(TvCommandStatus.UNAVAILABLE, "Seek handler unavailable")
                                else runBlocking(Dispatchers.IO) { withTimeoutOrNull(COMMAND_TIMEOUT_MS) { h.invoke(ms) } }
                            }
                        }
                        "key_up", "key_down", "key_left", "key_right", "key_select", "key_back" -> {
                            val h = onKeyAction
                            if (h == null) TvCommandResult(TvCommandStatus.UNAVAILABLE, "D-pad handler unavailable")
                            else runBlocking(Dispatchers.IO) { withTimeoutOrNull(COMMAND_TIMEOUT_MS) { h.invoke(action) } }
                        }
                        "shuffle", "repeat", "vol_up", "vol_down", "vol_mute", "toggle_now_playing", "open_player" -> {
                            val h = onExtraAction
                            val mapped = if (action == "open_player") "toggle_now_playing" else action
                            if (h == null) TvCommandResult(TvCommandStatus.UNAVAILABLE, "Action handler unavailable")
                            else runBlocking(Dispatchers.IO) { withTimeoutOrNull(COMMAND_TIMEOUT_MS) { h.invoke(mapped) } }
                        }
                        else -> TvCommandResult(TvCommandStatus.INVALID, "Unknown action")
                    }
                    sendCommandResult(output, result)
                }

                // 3. API: Revoke Session from Phone
                path == "/api/logout" && method == "POST" -> {
                    revokeSessionToken()
                    sendJsonResponse(output, 200, "OK", """{"success":true,"status":"revoked"}""")
                }

                // 4. API: Search Music from Phone (isolated search permits + cancellable HTTP timeout)
                path == "/api/search" && method == "GET" -> {
                    val q = (parseQueryParam(query, "q") ?: "").trim().take(120)
                    if (q.isBlank()) {
                        sendJsonResponse(output, 200, "OK", "[]")
                    } else if (!searchPermits.tryAcquire()) {
                        sendJsonResponse(
                            output,
                            429,
                            "Too Many Requests",
                            """{"error":"Too many concurrent searches. Please retry."}""",
                        )
                    } else {
                        try {
                            val results = runBlocking(Dispatchers.IO) {
                                withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                                    when (TvSettings.tvMusicSource.value) {
                                        TvMusicSource.APPLE_MUSIC ->
                                            AppleMusicTvRepository.search(q, SearchFilter.SONGS).getOrDefault(emptyList())
                                        TvMusicSource.SPOTIFY ->
                                            SpotifyTvRepository.search(q, SearchFilter.SONGS).getOrDefault(emptyList())
                                        TvMusicSource.YOUTUBE_MUSIC ->
                                            YtMusicRepository.search(q, SearchFilter.SONGS).getOrDefault(emptyList())
                                    }
                                }
                            }
                            if (results == null) {
                                sendJsonResponse(output, 504, "Gateway Timeout", """{"error":"Search timed out"}""")
                            } else {
                                val arr = JSONArray()
                                results.take(15).forEach { item ->
                                    val song = when (item) {
                                        is SearchResult.Track -> item.song
                                        is SearchResult.TopTrack -> item.song
                                        else -> null
                                    }
                                    if (song != null) {
                                        val itemObj = JSONObject().apply {
                                            put("videoId", song.videoId)
                                            put("title", song.title)
                                            put("subtitle", song.artist)
                                            put("thumbnailUrl", song.thumbnailUrl ?: "")
                                        }
                                        arr.put(itemObj)
                                    }
                                }
                                sendJsonResponse(output, 200, "OK", arr.toString())
                            }
                        } finally {
                            searchPermits.release()
                        }
                    }
                }

                // 5. API: Play Song from Phone Search (awaits resolution + playback result honestly)
                path == "/api/play" && method == "POST" -> {
                    val videoId = parseFormParam(requestBody, "videoId")
                    if (videoId.isNullOrBlank()) {
                        sendCommandResult(output, TvCommandResult(TvCommandStatus.INVALID, "Missing videoId"))
                        return
                    }
                    val handler = onPlaySongAction
                    if (handler == null) {
                        sendCommandResult(output, TvCommandResult(TvCommandStatus.UNAVAILABLE, "TV player unavailable"))
                        return
                    }
                    val title = (parseFormParam(requestBody, "title") ?: "Track").take(200)
                    val artist = (parseFormParam(requestBody, "artist") ?: "").take(200)
                    val thumb = parseFormParam(requestBody, "thumbnailUrl")
                        ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

                    val streamUrl = parseFormParam(requestBody, "streamUrl")
                        ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                    val song = Song(videoId = videoId, title = title, artist = artist, thumbnailUrl = thumb, localUri = streamUrl)
                    val result = runBlocking(Dispatchers.IO) {
                        withTimeoutOrNull(PLAY_TIMEOUT_MS) {
                            runCatching { handler.invoke(song) }
                                .getOrElse { TvCommandResult(TvCommandStatus.FAILED, "Playback failed") }
                        }
                    }
                    sendCommandResult(output, result)
                }

                // 5a. API: Play Full Playlist / Queue from Phone Remote
                path == "/api/play_queue" && method == "POST" -> {
                    val tracksRaw = parseFormParam(requestBody, "tracksJson")
                    if (tracksRaw.isNullOrBlank()) {
                        sendCommandResult(output, TvCommandResult(TvCommandStatus.INVALID, "Missing tracksJson"))
                        return
                    }
                    val handler = onPlayQueueAction
                    if (handler == null) {
                        sendCommandResult(output, TvCommandResult(TvCommandStatus.UNAVAILABLE, "TV player unavailable"))
                        return
                    }
                    val startIndex = parseFormParam(requestBody, "startIndex")?.toIntOrNull() ?: 0
                    val shuffleRaw = parseFormParam(requestBody, "shuffle")?.trim()?.lowercase()
                    val shuffle = shuffleRaw == "1" || shuffleRaw == "true"
                    val sourceTitle = parseFormParam(requestBody, "sourceTitle")?.takeIf { it.isNotBlank() }?.take(200)
                    val songs = runCatching {
                        val arr = JSONArray(tracksRaw)
                        buildList(arr.length().coerceAtMost(200)) {
                            for (i in 0 until arr.length().coerceAtMost(200)) {
                                val obj = arr.optJSONObject(i) ?: continue
                                val vid = obj.optString("videoId").trim()
                                if (vid.isBlank()) continue
                                val t = obj.optString("title").ifBlank { "Track" }.take(200)
                                val a = obj.optString("artist").take(200)
                                val th = obj.optString("thumbnailUrl")
                                    .takeIf { it.startsWith("https://") || it.startsWith("http://") }
                                val su = obj.optString("streamUrl")
                                    .takeIf { it.startsWith("http://") || it.startsWith("https://") }
                                add(
                                    Song(
                                        videoId = vid,
                                        title = t,
                                        artist = a,
                                        thumbnailUrl = th,
                                        localUri = su,
                                        playbackSource = sourceTitle,
                                        playbackSourceType = com.music.bitchord.data.model.PlaybackSourceType.BROWSE,
                                    ),
                                )
                            }
                        }
                    }.getOrElse { emptyList() }
                    if (songs.isEmpty()) {
                        sendCommandResult(output, TvCommandResult(TvCommandStatus.INVALID, "Empty playlist"))
                        return
                    }
                    val result = runBlocking(Dispatchers.IO) {
                        withTimeoutOrNull(PLAY_TIMEOUT_MS) {
                            runCatching { handler.invoke(songs, startIndex, shuffle, sourceTitle) }
                                .getOrElse { TvCommandResult(TvCommandStatus.FAILED, "Playlist playback failed") }
                        }
                    }
                    sendCommandResult(output, result)
                }

                // 5b. API: Play Next Song from Phone Search
                path == "/api/play_next" && method == "POST" -> {
                    val videoId = parseFormParam(requestBody, "videoId")
                    if (videoId.isNullOrBlank()) {
                        sendCommandResult(output, TvCommandResult(TvCommandStatus.INVALID, "Missing videoId"))
                        return
                    }
                    val handler = onPlayNextSongAction
                    if (handler == null) {
                        sendCommandResult(output, TvCommandResult(TvCommandStatus.UNAVAILABLE, "TV player unavailable"))
                        return
                    }
                    val title = (parseFormParam(requestBody, "title") ?: "Track").take(200)
                    val artist = (parseFormParam(requestBody, "artist") ?: "").take(200)
                    val thumb = parseFormParam(requestBody, "thumbnailUrl")
                        ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

                    val streamUrl = parseFormParam(requestBody, "streamUrl")
                        ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                    val song = Song(videoId = videoId, title = title, artist = artist, thumbnailUrl = thumb, localUri = streamUrl)
                    val result = runBlocking(Dispatchers.IO) {
                        withTimeoutOrNull(PLAY_TIMEOUT_MS) {
                            runCatching { handler.invoke(song) }
                                .getOrElse { TvCommandResult(TvCommandStatus.FAILED, "Could not queue track") }
                        }
                    }
                    sendCommandResult(output, result)
                }

                // 5c. API: Add Song to Queue from Phone Search
                path == "/api/add_queue" && method == "POST" -> {
                    val videoId = parseFormParam(requestBody, "videoId")
                    if (videoId.isNullOrBlank()) {
                        sendCommandResult(output, TvCommandResult(TvCommandStatus.INVALID, "Missing videoId"))
                        return
                    }
                    val handler = onAddToQueueSongAction
                    if (handler == null) {
                        sendCommandResult(output, TvCommandResult(TvCommandStatus.UNAVAILABLE, "TV player unavailable"))
                        return
                    }
                    val title = (parseFormParam(requestBody, "title") ?: "Track").take(200)
                    val artist = (parseFormParam(requestBody, "artist") ?: "").take(200)
                    val thumb = parseFormParam(requestBody, "thumbnailUrl")
                        ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

                    val streamUrl = parseFormParam(requestBody, "streamUrl")
                        ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                    val song = Song(videoId = videoId, title = title, artist = artist, thumbnailUrl = thumb, localUri = streamUrl)
                    val result = runBlocking(Dispatchers.IO) {
                        withTimeoutOrNull(PLAY_TIMEOUT_MS) {
                            runCatching { handler.invoke(song) }
                                .getOrElse { TvCommandResult(TvCommandStatus.FAILED, "Could not add track to queue") }
                        }
                    }
                    sendCommandResult(output, result)
                }

                // 5d. API: Reorder (shift), Remove, or Jump to a track in Up Next Queue
                path == "/api/queue" && method == "POST" -> {
                    val op = parseFormParam(requestBody, "op")?.trim().orEmpty()
                    val fromIdx = parseFormParam(requestBody, "from")?.toIntOrNull()
                    val toIdx = parseFormParam(requestBody, "to")?.toIntOrNull() ?: fromIdx ?: -1
                    if (op !in setOf("move", "remove", "jump") || fromIdx == null || fromIdx < 0) {
                        sendCommandResult(output, TvCommandResult(TvCommandStatus.INVALID, "Invalid queue command"))
                        return
                    }
                    val handler = onQueueEditAction
                    if (handler == null) {
                        sendCommandResult(output, TvCommandResult(TvCommandStatus.UNAVAILABLE, "Queue control unavailable"))
                        return
                    }
                    val result = runBlocking(Dispatchers.IO) {
                        withTimeoutOrNull(COMMAND_TIMEOUT_MS) {
                            runCatching { handler.invoke(op, fromIdx, toIdx) }
                                .getOrElse { TvCommandResult(TvCommandStatus.FAILED, "Queue update failed") }
                        }
                    }
                    sendCommandResult(output, result)
                }

                // 5e. API: Switch TV Music Source (YouTube Music / Spotify / Apple Music)
                path == "/api/source" && method == "POST" -> {
                    val srcRaw = parseFormParam(requestBody, "source")?.trim().orEmpty()
                    val parsed = com.music.bitchord.data.settings.TvMusicSource.fromId(srcRaw)
                    com.music.bitchord.data.settings.TvSettings.setTvMusicSource(parsed)
                    sendCommandResult(output, TvCommandResult(TvCommandStatus.EXECUTED, "Switched TV to ${parsed.label}"))
                }

                // 5f. API: Sync all shared Playback, Audio Engine, Lyrics & Visual settings from connected Phone
                path == "/api/sync-settings" && method == "POST" -> {
                    fun parseBoolParam(key: String): Boolean? =
                        when (parseFormParam(requestBody, key)?.trim()?.lowercase()) {
                            "1", "true" -> true
                            "0", "false" -> false
                            else -> null
                        }
                    parseBoolParam("smartFadeEnabled")?.let {
                        com.music.bitchord.data.settings.AppSettings.setSmartFadeEnabled(it)
                    }
                    parseFormParam(requestBody, "crossfadeSeconds")?.trim()?.toIntOrNull()?.let { sec ->
                        com.music.bitchord.data.settings.AppSettings.setCrossfadeSeconds(sec.coerceIn(0, 12))
                    }
                    parseFormParam(requestBody, "automixPerformanceMode")?.trim()?.let { raw ->
                        runCatching {
                            com.music.bitchord.data.settings.AutomixPerformanceMode.valueOf(raw)
                        }.getOrNull()?.let { mode ->
                            com.music.bitchord.data.settings.AppSettings.setAutomixPerformanceMode(mode)
                        }
                    }
                    parseBoolParam("autoplay")?.let {
                        com.music.bitchord.data.settings.AppSettings.setAutoplay(it)
                    }
                    parseFormParam(requestBody, "autoplayMode")?.trim()?.let { raw ->
                        runCatching {
                            com.music.bitchord.data.model.AutoplayMode.valueOf(raw)
                        }.getOrNull()?.let { mode ->
                            com.music.bitchord.data.settings.AppSettings.setAutoplayMode(mode)
                        }
                    }
                    parseBoolParam("skipSilence")?.let {
                        com.music.bitchord.data.settings.AppSettings.setSkipSilence(it)
                    }
                    parseFormParam(requestBody, "audioQuality")?.trim()?.let { raw ->
                        runCatching {
                            com.music.bitchord.data.settings.AudioQuality.valueOf(raw)
                        }.getOrNull()?.let { q ->
                            com.music.bitchord.data.settings.AppSettings.setAudioQualityWifi(q)
                            com.music.bitchord.data.settings.AppSettings.setAudioQualityCellular(q)
                        }
                    }
                    parseFormParam(requestBody, "outputPcmMode")?.trim()?.let { raw ->
                        runCatching {
                            com.music.bitchord.data.settings.OutputPcmMode.valueOf(raw)
                        }.getOrNull()?.let { mode ->
                            com.music.bitchord.data.settings.AppSettings.setOutputPcmMode(mode)
                        }
                    }
                    parseBoolParam("dolbyAtmos")?.let {
                        com.music.bitchord.data.settings.AppSettings.setDolbyAtmos(it)
                    }
                    parseBoolParam("equalizerEnabled")?.let {
                        com.music.bitchord.data.settings.AppSettings.setEqualizerEnabled(it)
                    }
                    parseBoolParam("spatialAudio")?.let {
                        com.music.bitchord.data.settings.AppSettings.setSpatialAudio(it)
                    }
                    parseBoolParam("loudnessNormalization")?.let {
                        com.music.bitchord.data.settings.AppSettings.setLoudnessNormalization(it)
                    }
                    parseFormParam(requestBody, "replayGainMode")?.trim()?.let { raw ->
                        runCatching {
                            com.music.bitchord.data.settings.ReplayGainMode.valueOf(raw)
                        }.getOrNull()?.let { mode ->
                            com.music.bitchord.data.settings.AppSettings.setReplayGainMode(mode)
                        }
                    }
                    parseFormParam(requestBody, "replayGainPreampDb")?.trim()?.toFloatOrNull()?.let { db ->
                        com.music.bitchord.data.settings.AppSettings.setReplayGainPreampDb(db.coerceIn(-12f, 12f))
                    }
                    parseBoolParam("syncedLyrics")?.let {
                        com.music.bitchord.data.settings.AppSettings.setSyncedLyrics(it)
                    }
                    parseFormParam(requestBody, "lyricsStyle")?.trim()?.let { raw ->
                        runCatching {
                            com.music.bitchord.data.settings.LyricsStyle.valueOf(raw)
                        }.getOrNull()?.let { style ->
                            com.music.bitchord.data.settings.AppSettings.setLyricsStyle(style)
                        }
                    }
                    parseBoolParam("autoTranslateLyrics")?.let {
                        com.music.bitchord.data.settings.AppSettings.setAutoTranslateLyrics(it)
                    }
                    parseBoolParam("autoRomanizeLyrics")?.let {
                        com.music.bitchord.data.settings.AppSettings.setAutoRomanizeLyrics(it)
                    }
                    parseBoolParam("swapTranslatedLyrics")?.let {
                        com.music.bitchord.data.settings.AppSettings.setSwapTranslatedLyrics(it)
                    }
                    parseBoolParam("animatedCanvas")?.let {
                        com.music.bitchord.data.settings.AppSettings.setAnimatedCanvas(it)
                    }
                    parseBoolParam("showNerdStats")?.let {
                        com.music.bitchord.data.settings.AppSettings.setShowNerdStats(it)
                    }
                    sendCommandResult(output, TvCommandResult(TvCommandStatus.EXECUTED, "Synced all settings"))
                }

                // 6. Auth Cookie Submission
                path == "/submit" && method == "POST" -> {
                    val cookieValue = parseCookieFromBody(requestBody)
                    val handler = cookieCallback
                    if (cookieValue.isNullOrBlank()) {
                        sendHtmlResponse(
                            output,
                            400,
                            "Bad Request",
                            getAuthHtml(token = sessionToken, error = "No cookie detected. Please follow the instructions.", sameSubnet = sameSubnet),
                        )
                    } else if (handler == null) {
                        sendHtmlResponse(
                            output,
                            409,
                            "Conflict",
                            getAuthHtml(token = sessionToken, error = "Sign-in screen is not open on the TV. Re-open Sign In on TV and retry.", sameSubnet = sameSubnet),
                        )
                    } else {
                        handler.invoke(cookieValue)
                        sendHtmlResponse(output, 200, "OK", getSuccessHtml(sessionToken))
                    }
                }

                // 6b. ListenBrainz Token Page (/listenbrainz)
                path == "/listenbrainz" && method == "GET" -> {
                    sendHtmlResponse(output, 200, "OK", getListenBrainzHtml(sessionToken), setCookie = sessionCookieHeader)
                }

                path == "/listenbrainz" && method == "POST" -> {
                    val lbToken = parseFormParam(requestBody, "lb_token")?.trim().orEmpty()
                    if (lbToken.isBlank()) {
                        sendHtmlResponse(
                            output,
                            400,
                            "Bad Request",
                            getListenBrainzHtml(sessionToken, error = "Please paste a valid ListenBrainz user token."),
                        )
                    } else {
                        com.music.bitchord.data.settings.AppSettings.setListenBrainzToken(lbToken)
                        sendHtmlResponse(
                            output,
                            200,
                            "OK",
                            getListenBrainzHtml(sessionToken, success = "ListenBrainz connected on TV Music+! You can close this tab."),
                        )
                    }
                }

                // 6c. Spotify sp_dc Token Page (/spotify)
                path == "/spotify" && method == "GET" -> {
                    sendHtmlResponse(output, 200, "OK", getSpotifyAuthHtml(sessionToken), setCookie = sessionCookieHeader)
                }

                path == "/spotify" && method == "POST" -> {
                    val raw = parseFormParam(requestBody, "sp_dc")?.trim().orEmpty()
                    val spdc = Regex("""(?:^|;\s*)sp_dc=([^;\s]+)""").find(raw)?.groupValues?.getOrNull(1) ?: raw
                    if (spdc.isBlank()) {
                        sendHtmlResponse(
                            output,
                            400,
                            "Bad Request",
                            getSpotifyAuthHtml(sessionToken, error = "Please paste a valid Spotify sp_dc token."),
                            setCookie = sessionCookieHeader,
                        )
                    } else {
                        com.music.bitchord.data.settings.AppSettings.setSpotifySpdcToken(spdc)
                        SpotifyTvRepository.requestSync()
                        sendHtmlResponse(
                            output,
                            200,
                            "OK",
                            getSpotifyAuthHtml(sessionToken, success = "Spotify connected on TV Music+! Playlists & suggestions are syncing now."),
                            setCookie = sessionCookieHeader,
                        )
                    }
                }

                // 7. Mobile Web Remote Control Page (/remote)
                path == "/remote" && method == "GET" -> {
                    sendHtmlResponse(output, 200, "OK", getRemoteControlHtml(sessionToken, sameSubnet), setCookie = sessionCookieHeader)
                }

                // 8. Default Landing & Auth Page (/)
                path == "/" && method == "GET" -> {
                    sendHtmlResponse(output, 200, "OK", getAuthHtml(token = sessionToken, sameSubnet = sameSubnet), setCookie = sessionCookieHeader)
                }

                else -> {
                    sendJsonResponse(output, 404, "Not Found", """{"error":"Not found"}""")
                }
            }
        } catch (_: SocketTimeoutException) {
            Log.w(TAG, "Client socket timed out in TvAuthServer")
        } catch (e: Exception) {
            Log.w(TAG, "Client error in TvAuthServer", e)
        } finally {
            try {
                client.close()
            } catch (_: Exception) {}
        }
    }

    private fun sendJsonResponse(
        output: OutputStream,
        statusCode: Int,
        statusText: String,
        json: String,
    ) {
        val bodyBytes = json.toByteArray(StandardCharsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 ").append(statusCode).append(' ').append(statusText).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Cache-Control: no-store\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("X-Frame-Options: DENY\r\n")
            append("Connection: close\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        output.write(headers)
        output.write(bodyBytes)
        output.flush()
    }

    private fun sendHtmlResponse(
        output: OutputStream,
        statusCode: Int,
        statusText: String,
        html: String,
        setCookie: String? = null,
    ) {
        val bodyBytes = html.toByteArray(StandardCharsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 ").append(statusCode).append(' ').append(statusText).append("\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Cache-Control: no-store\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("X-Frame-Options: DENY\r\n")
            if (!setCookie.isNullOrBlank()) {
                append("Set-Cookie: ").append(setCookie).append("\r\n")
            }
            append("Connection: close\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        output.write(headers)
        output.write(bodyBytes)
        output.flush()
    }

    private fun loadLogoPngBytes(): ByteArray? {
        cachedLogoPng?.let { return it }
        val ctx = appContext ?: return null
        return runCatching {
            ctx.resources.openRawResource(R.drawable.ic_tv_music_plus_logo).use { it.readBytes() }
        }.getOrNull()?.also { cachedLogoPng = it }
    }

    private fun sendBinaryResponse(
        output: OutputStream,
        statusCode: Int,
        statusText: String,
        contentType: String,
        bodyBytes: ByteArray,
        cacheControl: String = "no-store",
    ) {
        val headers = buildString {
            append("HTTP/1.1 ").append(statusCode).append(' ').append(statusText).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Cache-Control: ").append(cacheControl).append("\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Connection: close\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        output.write(headers)
        output.write(bodyBytes)
        output.flush()
    }

    private fun parseCookieHeader(cookieHeader: String?, name: String): String? {
        if (cookieHeader.isNullOrBlank()) return null
        for (part in cookieHeader.split(";")) {
            val idx = part.indexOf('=')
            if (idx > 0) {
                val k = part.substring(0, idx).trim()
                if (k == name) {
                    return part.substring(idx + 1).trim().takeIf { it.isNotBlank() }
                }
            }
        }
        return null
    }

    private fun escapeHtml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    private fun parseFormParam(body: String, param: String): String? {
        if (body.isBlank()) return null
        val pairs = body.split("&")
        for (pair in pairs) {
            val idx = pair.indexOf("=")
            if (idx > 0) {
                val key = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrNull() ?: continue
                if (key == param) {
                    return runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrNull()
                }
            }
        }
        return null
    }

    private fun parseQueryParam(query: String, param: String): String? {
        return parseFormParam(query, param)
    }

    private fun parseCookieFromBody(body: String): String? {
        return parseFormParam(body, "cookie")?.trim()?.takeIf { it.isNotBlank() }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // HTML Templates: Mobile Remote & Sign-In Pages (DOM-safe, token stripped from URL)
    // ─────────────────────────────────────────────────────────────────────────

    private fun getUnauthorizedHtml(): String = """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<meta name="theme-color" content="#000000">
<link rel="icon" type="image/png" href="/logo.png">
<link rel="apple-touch-icon" href="/logo.png">
<title>TV Music+ • Pairing Required</title>
<style>
body { background: #000000; color: #FFFFFF; font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", sans-serif; display: flex; align-items: center; justify-content: center; min-height: 100vh; padding: 20px; text-align: center; }
.card { background: #0B0B0B; border: 1px solid #1A1A1A; border-radius: 24px; padding: 28px; max-width: 380px; }
.logo-img { width: 52px; height: 52px; border-radius: 14px; object-fit: cover; margin-bottom: 14px; border: 1px solid #1E1E1E; }
</style>
</head>
<body>
<div class="card">
  <img src="/logo.png" class="logo-img" alt="TV Music+" />
  <h1 style="font-size: 20px; margin-bottom: 10px;">Session Expired or Required</h1>
  <p style="font-size: 14px; color: #BDBDC8;">Please scan the current QR code shown on your TV Music+ screen to start a fresh pairing or remote session.</p>
</div>
</body>
</html>
""".trimIndent()

    private fun getRemoteControlHtml(token: String, sameSubnet: Boolean): String {
        val safeToken = escapeHtml(token)
        val subnetWarningStyle = if (sameSubnet) "display:none;" else "display:block;"
        return """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
<meta name="theme-color" content="#000000">
<meta name="apple-mobile-web-app-capable" content="yes">
<meta name="apple-mobile-web-app-status-bar-style" content="black">
<link rel="icon" type="image/png" href="/logo.png">
<link rel="apple-touch-icon" href="/logo.png">
<title>TV Music+ • Remote</title>
<style>
:root {
  --bg: #000000;
  --surface: #0A0A0C;
  --surface-alt: #141417;
  --surface-press: #242429;
  --border: #1C1C20;
  --border-strong: #2C2C32;
  --platter: #FFFFFF;
  --on-platter: #0C0C0E;
  --text-primary: #FFFFFF;
  --text-secondary: #BDBDC8;
  --text-muted: #8A8A96;
  --spring: cubic-bezier(0.22, 1, 0.36, 1);
}
* { box-sizing: border-box; margin: 0; padding: 0; -webkit-tap-highlight-color: transparent; }
html, body { background: var(--bg); color: var(--text-primary); overscroll-behavior-y: none; }
body {
  font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "Segoe UI", Roboto, sans-serif;
  min-height: 100vh;
  padding: 16px 14px 86px;
  display: flex;
  flex-direction: column;
  align-items: center;
  position: relative;
  overflow-x: hidden;
}

/* Subtle ambient album-art glow on top edge only — rest of screen stays true #000000 AMOLED */
.ambient-wrap {
  position: fixed;
  top: -80px;
  left: 50%;
  transform: translateX(-50%);
  width: 340px;
  height: 240px;
  pointer-events: none;
  z-index: 0;
  opacity: 0;
  transition: opacity 0.65s var(--spring);
}
.ambient-wrap.visible { opacity: 0.32; }
.ambient-img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  filter: blur(68px) saturate(1.4);
  border-radius: 50%;
}

.shell {
  position: relative;
  z-index: 1;
  width: 100%;
  max-width: 420px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

@keyframes fadeSlideUp {
  from { opacity: 0; transform: translateY(10px) scale(0.985); }
  to { opacity: 1; transform: translateY(0) scale(1); }
}

.header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 4px 2px 6px;
  animation: fadeSlideUp 0.38s var(--spring) both;
}
.header-left { display: flex; align-items: center; gap: 10px; min-width: 0; }
.logo-img {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  object-fit: cover;
  background: #0E0E0E;
  border: 1px solid var(--border-strong);
  flex-shrink: 0;
}
.brand-text { display: flex; flex-direction: column; min-width: 0; }
.header h1 { font-size: 17px; font-weight: 700; letter-spacing: -0.3px; line-height: 1.15; }
.live-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 10px;
  font-weight: 600;
  color: var(--text-muted);
  margin-top: 2px;
}
.live-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #30D158;
  transition: background 0.25s ease;
}
.live-dot.offline { background: #FF9F0A; }

.header-actions { display: flex; align-items: center; gap: 6px; flex-shrink: 0; }
.pill-btn {
  background: var(--surface-alt);
  color: var(--text-secondary);
  border: 1px solid var(--border-strong);
  border-radius: 999px;
  padding: 6px 11px;
  font-size: 11px;
  font-weight: 700;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  transition: transform 0.14s var(--spring), background 0.2s var(--spring), color 0.2s var(--spring), border-color 0.2s ease;
}
.pill-btn:active { transform: scale(0.92); background: var(--surface-press); }
.pill-btn.active {
  background: var(--platter);
  color: var(--on-platter);
  border-color: var(--platter);
}

.warn-banner {
  background: rgba(255, 180, 0, 0.12);
  border: 1px solid rgba(255, 180, 0, 0.35);
  color: #FFD97D;
  border-radius: 14px;
  padding: 10px 14px;
  font-size: 12px;
  line-height: 1.4;
}

.card {
  background: rgba(11, 11, 13, 0.92);
  border: 1px solid var(--border);
  border-radius: 24px;
  padding: 18px;
  animation: fadeSlideUp 0.42s var(--spring) both;
}

/* Now Playing Hero */
.now-playing { display: flex; gap: 14px; align-items: center; margin-bottom: 14px; }
.art-wrap {
  position: relative;
  width: 72px;
  height: 72px;
  border-radius: 16px;
  background: #141417;
  border: 1px solid var(--border-strong);
  overflow: hidden;
  flex-shrink: 0;
  transition: transform 0.35s var(--spring), box-shadow 0.35s var(--spring);
}
.art-wrap.playing {
  transform: scale(1.02);
  box-shadow: 0 10px 26px rgba(0, 0, 0, 0.8);
}
.art {
  width: 100%;
  height: 100%;
  object-fit: cover;
  opacity: 0;
  transition: opacity 0.35s ease;
}
.art.loaded { opacity: 1; }
.art-fallback {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 24px;
  color: var(--text-muted);
}

.info { flex: 1; min-width: 0; }
.title-row { display: flex; align-items: center; gap: 7px; }
.title {
  font-size: 17px;
  font-weight: 700;
  letter-spacing: -0.25px;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.artist {
  font-size: 13px;
  color: var(--text-secondary);
  margin-top: 3px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* Smooth CSS equalizer bars (transform-only GPU composited) */
.eq {
  display: inline-flex;
  align-items: flex-end;
  gap: 2px;
  height: 12px;
  flex-shrink: 0;
  opacity: 0;
  transition: opacity 0.25s ease;
}
.eq.on { opacity: 1; }
.eq span {
  width: 2.5px;
  height: 100%;
  background: var(--platter);
  border-radius: 2px;
  transform-origin: bottom;
  animation: eqBounce 0.9s ease-in-out infinite alternate;
}
.eq span:nth-child(2) { animation-delay: 0.22s; animation-duration: 0.72s; }
.eq span:nth-child(3) { animation-delay: 0.41s; animation-duration: 1.05s; }
@keyframes eqBounce {
  0% { transform: scaleY(0.22); }
  100% { transform: scaleY(1); }
}

/* Scrubbable Progress Bar */
.progress-hit {
  padding: 8px 0;
  cursor: pointer;
  touch-action: none;
}
.progress-bar {
  width: 100%;
  height: 5px;
  background: #222228;
  border-radius: 999px;
  position: relative;
  overflow: visible;
}
.progress-fill {
  height: 100%;
  background: var(--platter);
  border-radius: 999px;
  width: 0%;
  position: relative;
  transition: width 0.28s linear;
}
.progress-hit.dragging .progress-fill { transition: none; }
.progress-knob {
  position: absolute;
  right: -6px;
  top: 50%;
  width: 12px;
  height: 12px;
  border-radius: 50%;
  background: var(--platter);
  transform: translateY(-50%) scale(0.75);
  transition: transform 0.16s var(--spring);
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.7);
}
.progress-hit.dragging .progress-knob { transform: translateY(-50%) scale(1.25); }
.time-row {
  display: flex;
  justify-content: space-between;
  font-size: 11px;
  color: var(--text-muted);
  font-variant-numeric: tabular-nums;
  margin-top: 2px;
}

/* Transport Controls */
.transport-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 14px;
  padding: 0 4px;
}
.btn {
  border: 1px solid var(--border-strong);
  outline: none;
  background: var(--surface-alt);
  color: var(--text-primary);
  border-radius: 50%;
  width: 46px;
  height: 46px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 17px;
  cursor: pointer;
  transition: transform 0.16s var(--spring), background 0.18s ease, color 0.18s ease, border-color 0.18s ease;
}
.btn:active { transform: scale(0.88); background: var(--surface-press); }
.btn-sm {
  width: 38px;
  height: 38px;
  font-size: 14px;
  color: var(--text-secondary);
  background: transparent;
  border-color: var(--border);
}
.btn-sm.active {
  background: var(--platter);
  color: var(--on-platter);
  border-color: var(--platter);
}
.btn-play {
  width: 62px;
  height: 62px;
  background: var(--platter);
  color: var(--on-platter);
  border-color: var(--platter);
  font-size: 22px;
  font-weight: 700;
  box-shadow: 0 6px 22px rgba(255, 255, 255, 0.14);
}
.btn-play:active { transform: scale(0.9); background: #E5E5EA; }

/* Quick TV Utility Strip (Volume + Fullscreen TV Player) */
.util-row {
  display: grid;
  grid-template-columns: 1fr 1fr 1fr 1.35fr;
  gap: 7px;
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--border);
}
.util-btn {
  height: 36px;
  border-radius: 12px;
  background: var(--surface-alt);
  border: 1px solid var(--border);
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  transition: transform 0.14s var(--spring), background 0.15s ease, color 0.15s ease;
}
.util-btn:active { transform: scale(0.93); background: var(--surface-press); color: var(--text-primary); }

.action-err {
  margin-top: 8px;
  text-align: center;
  color: #FF6961;
  font-size: 12px;
  min-height: 0;
}

/* Segmented Mode Switcher (Search / Up Next / D-Pad) */
.seg-bar {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: 16px;
  padding: 4px;
  position: relative;
  animation: fadeSlideUp 0.45s var(--spring) both;
}
.seg-indicator {
  position: absolute;
  top: 4px;
  left: 4px;
  width: calc((100% - 8px) / 3);
  height: calc(100% - 8px);
  background: var(--platter);
  border-radius: 12px;
  transition: transform 0.28s var(--spring);
  z-index: 0;
}
.seg-btn {
  position: relative;
  z-index: 1;
  background: transparent;
  border: none;
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 700;
  padding: 9px 4px;
  border-radius: 12px;
  cursor: pointer;
  transition: color 0.22s ease;
}
.seg-btn.active { color: var(--on-platter); }

.tab-panel { display: none; }
.tab-panel.active {
  display: block;
  animation: fadeSlideUp 0.28s var(--spring) both;
}

/* Search & Queue Controls */
.search-bar { display: flex; gap: 8px; align-items: center; }
.search-input {
  flex: 1;
  height: 44px;
  border-radius: 14px;
  background: var(--surface-alt);
  border: 1px solid var(--border-strong);
  color: var(--text-primary);
  padding: 0 14px;
  font-size: 15px;
  outline: none;
  transition: border-color 0.2s ease, background 0.2s ease;
}
.search-input:focus { border-color: rgba(255, 255, 255, 0.65); background: #18181C; }
.search-input::placeholder { color: var(--text-muted); }
.search-go {
  height: 44px;
  padding: 0 15px;
  border-radius: 14px;
  background: var(--platter);
  color: var(--on-platter);
  border: none;
  font-size: 13px;
  font-weight: 700;
  cursor: pointer;
  flex-shrink: 0;
  transition: transform 0.14s var(--spring), background 0.15s ease;
}
.search-go:active { transform: scale(0.94); background: #E5E5EA; }

.search-results {
  margin-top: 10px;
  max-height: 360px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.result-item {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 8px;
  border-radius: 14px;
  background: #050506;
  border: 1px solid #17171B;
  animation: fadeSlideUp 0.26s var(--spring) both;
}
.result-main {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: 1;
  min-width: 0;
  cursor: pointer;
}
.result-main:active { opacity: 0.72; }
.result-thumb {
  width: 42px;
  height: 42px;
  border-radius: 9px;
  object-fit: cover;
  background: #161619;
  flex-shrink: 0;
}
.result-text { flex: 1; min-width: 0; }
.result-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.result-sub {
  font-size: 11px;
  color: var(--text-muted);
  margin-top: 2px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.row-actions { display: flex; gap: 5px; flex-shrink: 0; }
.mini-btn {
  background: var(--surface-alt);
  color: var(--text-primary);
  border: 1px solid var(--border-strong);
  border-radius: 10px;
  padding: 7px 9px;
  font-size: 11px;
  font-weight: 700;
  cursor: pointer;
  white-space: nowrap;
  transition: transform 0.14s var(--spring), background 0.18s ease, color 0.18s ease, border-color 0.18s ease;
}
.mini-btn:active { transform: scale(0.9); background: var(--surface-press); }
.mini-btn.done {
  background: var(--platter);
  color: var(--on-platter);
  border-color: var(--platter);
}
.q-btn {
  width: 30px;
  height: 30px;
  border-radius: 9px;
  background: var(--surface-alt);
  color: var(--text-primary);
  border: 1px solid var(--border-strong);
  font-size: 13px;
  font-weight: 700;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  transition: transform 0.14s var(--spring), background 0.15s ease, opacity 0.15s ease;
}
.q-btn:active { transform: scale(0.88); background: var(--surface-press); }
.q-btn:disabled { opacity: 0.28; cursor: default; }
.q-btn.rm { color: #FF6961; border-color: rgba(255, 105, 97, 0.28); }
.q-btn.rm:active { background: rgba(255, 105, 97, 0.2); }

/* D-Pad */
.dpad-card { display: flex; flex-direction: column; align-items: center; gap: 10px; padding: 20px 18px; }
.dpad-row { display: flex; gap: 10px; }
.dpad-btn {
  width: 78px;
  height: 54px;
  border-radius: 16px;
  background: var(--surface-alt);
  border: 1px solid var(--border-strong);
  color: var(--text-primary);
  font-size: 16px;
  font-weight: 700;
  cursor: pointer;
  transition: transform 0.14s var(--spring), background 0.15s ease;
}
.dpad-btn:active { transform: scale(0.92); background: var(--surface-press); }
.dpad-ok { background: var(--platter); border-color: var(--platter); color: var(--on-platter); }
.dpad-ok:active { background: #E5E5EA; }

.status-note { padding: 14px 10px; text-align: center; color: var(--text-muted); font-size: 13px; }

/* Floating Bottom Toast */
.float-toast {
  position: fixed;
  bottom: 18px;
  left: 50%;
  transform: translateX(-50%) translateY(20px);
  background: var(--platter);
  color: var(--on-platter);
  font-size: 13px;
  font-weight: 700;
  padding: 10px 18px;
  border-radius: 999px;
  box-shadow: 0 10px 30px rgba(0, 0, 0, 0.85);
  opacity: 0;
  pointer-events: none;
  z-index: 50;
  max-width: 90vw;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  transition: opacity 0.24s var(--spring), transform 0.28s var(--spring);
}
.float-toast.show { opacity: 1; transform: translateX(-50%) translateY(0); }
</style>
</head>
<body>
<div id="ambientWrap" class="ambient-wrap"><img id="ambientImg" class="ambient-img" alt="" /></div>

<div class="shell">
  <div class="header">
    <div class="header-left">
      <img src="/logo.png" class="logo-img" alt="TV Music+" />
      <div class="brand-text">
        <h1>TV Music+</h1>
        <div class="live-pill"><span id="liveDot" class="live-dot"></span><span id="liveText">Connected to TV</span></div>
      </div>
    </div>
    <div class="header-actions">
      <button id="notifBtn" class="pill-btn" onclick="toggleNotificationControls()" title="Enable Play/Pause in Phone Notification Panel">🔔 Notif</button>
      <button class="pill-btn" onclick="disconnectSession()" title="Disconnect">✕</button>
    </div>
  </div>

  <div id="subnetWarn" class="warn-banner" style="$subnetWarningStyle">
    Phone and TV appear to be on different subnets. Connect both to the same Wi-Fi for fastest response.
  </div>

  <div class="card">
    <div class="now-playing">
      <div id="artWrap" class="art-wrap">
        <div class="art-fallback">♪</div>
        <img id="trackArt" class="art" alt="" />
      </div>
      <div class="info">
        <div class="title-row">
          <div id="trackTitle" class="title">Loading TV...</div>
          <div id="eqBars" class="eq"><span></span><span></span><span></span></div>
        </div>
        <div id="trackArtist" class="artist">Connecting to TV Music+</div>
      </div>
    </div>

    <div class="progress-hit" id="pHit">
      <div class="progress-bar" id="pBar">
        <div class="progress-fill" id="pFill"><div class="progress-knob"></div></div>
      </div>
    </div>
    <div class="time-row">
      <span id="tElapsed">0:00</span>
      <span id="tRemain">-0:00</span>
    </div>

    <div class="transport-row">
      <button class="btn btn-sm" id="shuffleBtn" title="Shuffle" onclick="sendAction('shuffle')">⇄</button>
      <button class="btn" title="Previous" onclick="sendAction('prev')">⏮</button>
      <button class="btn btn-play" id="playBtn" title="Play / Pause" onclick="sendAction('play_pause')">▶</button>
      <button class="btn" title="Next" onclick="sendAction('next')">⏭</button>
      <button class="btn btn-sm" id="repeatBtn" title="Repeat" onclick="sendAction('repeat')">↻</button>
    </div>

    <div class="util-row">
      <button class="util-btn" onclick="sendAction('vol_down')">Vol −</button>
      <button class="util-btn" onclick="sendAction('vol_mute')">Mute</button>
      <button class="util-btn" onclick="sendAction('vol_up')">Vol +</button>
      <button class="util-btn" onclick="sendAction('toggle_now_playing')">TV Player</button>
    </div>
    <div id="actionErr" class="action-err"></div>
  </div>

  <div class="seg-bar">
    <div id="segIndicator" class="seg-indicator"></div>
    <button class="seg-btn active" onclick="switchTab(0)">Search</button>
    <button class="seg-btn" onclick="switchTab(1)">Up Next</button>
    <button class="seg-btn" onclick="switchTab(2)">TV D-Pad</button>
  </div>

  <div id="tab0" class="card tab-panel active">
    <div class="search-bar">
      <input type="text" class="search-input" id="sQuery" placeholder="Search songs to play or queue..." onkeydown="if(event.key==='Enter')searchMusic()" />
      <button class="search-go" onclick="searchMusic()">Search</button>
    </div>
    <div class="search-results" id="sResults">
      <div class="status-note">Search any track — tap to play now, or use <b>Next</b> / <b>Queue</b>.</div>
    </div>
  </div>

  <div id="tab1" class="card tab-panel">
    <div class="search-results" id="upNextList" style="margin-top:0;">
      <div class="status-note">Nothing queued up next yet.</div>
    </div>
  </div>

  <div id="tab2" class="card tab-panel">
    <div class="dpad-card" style="padding:4px 0;">
      <div class="dpad-row"><button class="dpad-btn" onclick="sendAction('key_up')">▲</button></div>
      <div class="dpad-row">
        <button class="dpad-btn" onclick="sendAction('key_left')">◀</button>
        <button class="dpad-btn dpad-ok" onclick="sendAction('key_select')">OK</button>
        <button class="dpad-btn" onclick="sendAction('key_right')">▶</button>
      </div>
      <div class="dpad-row"><button class="dpad-btn" onclick="sendAction('key_down')">▼</button></div>
      <div class="dpad-row" style="margin-top: 6px;">
        <button class="dpad-btn" style="width: 120px;" onclick="sendAction('key_back')">Back</button>
      </div>
    </div>
  </div>
</div>

<div id="floatToast" class="float-toast"></div>

<script>
let AUTH_TOKEN = "$safeToken";
const POLL_INTERVAL_MS = 1200;
const STATUS_TIMEOUT_MS = 5000;

try {
  if (window.location.search.indexOf('token=') !== -1) {
    window.history.replaceState(null, '', window.location.pathname);
  }
} catch (_) {}

let dur = 0;
let lastArtUrl = '';
let lastTrackKey = '';
let lastUpNextSig = '';
let statusInFlight = false;
let statusTimer = null;
let statusAbort = null;
let activeSearchAbort = null;
let toastTimer = null;
let pageClosing = false;
let sessionExpired = false;
let consecutivePollErrors = 0;
let isDraggingSeek = false;
let dragPct = 0;
let notifEnabled = false;
let silentAudio = null;

function safeHttpUrl(url) {
  if (typeof url !== 'string') return '';
  const trimmed = url.trim();
  return /^https?:\/\//i.test(trimmed) ? trimmed : '';
}

function authHeaders(extra) {
  return Object.assign({ 'X-Auth-Token': AUTH_TOKEN }, extra || {});
}

function fmtTime(ms) {
  if (ms <= 0) return "0:00";
  const s = Math.floor(ms / 1000), m = Math.floor(s / 60), r = s % 60;
  return m + ":" + (r < 10 ? "0" : "") + r;
}

function showToast(msg) {
  const el = document.getElementById('floatToast');
  if (!el) return;
  el.textContent = msg;
  el.classList.add('show');
  if (toastTimer) clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.remove('show'), 2600);
}

function switchTab(idx) {
  const ind = document.getElementById('segIndicator');
  if (ind) ind.style.transform = 'translateX(' + (idx * 100) + '%)';
  document.querySelectorAll('.seg-btn').forEach((b, i) => b.classList.toggle('active', i === idx));
  [0, 1, 2].forEach(i => {
    const p = document.getElementById('tab' + i);
    if (p) p.classList.toggle('active', i === idx);
  });
}

// Generate a tiny 1-second silent WAV in memory so Android Chrome can keep a real
// MediaSession notification (Play/Pause + artwork) in the phone's notification panel.
function createSilentWavUrl() {
  const sampleRate = 8000;
  const numSamples = sampleRate;
  const buffer = new ArrayBuffer(44 + numSamples);
  const view = new DataView(buffer);
  const writeStr = (off, str) => { for (let i = 0; i < str.length; i++) view.setUint8(off + i, str.charCodeAt(i)); };
  writeStr(0, 'RIFF');
  view.setUint32(4, 36 + numSamples, true);
  writeStr(8, 'WAVE');
  writeStr(12, 'fmt ');
  view.setUint32(16, 16, true);
  view.setUint16(20, 1, true);
  view.setUint16(22, 1, true);
  view.setUint32(24, sampleRate, true);
  view.setUint32(28, sampleRate, true);
  view.setUint16(32, 1, true);
  view.setUint16(34, 8, true);
  writeStr(36, 'data');
  view.setUint32(40, numSamples, true);
  for (let i = 0; i < numSamples; i++) view.setUint8(44 + i, 128);
  return URL.createObjectURL(new Blob([buffer], { type: 'audio/wav' }));
}

function toggleNotificationControls() {
  const btn = document.getElementById('notifBtn');
  if (!('mediaSession' in navigator)) {
    showToast('Notification controls not supported in this browser');
    return;
  }
  if (!notifEnabled) {
    if (!silentAudio) {
      silentAudio = new Audio(createSilentWavUrl());
      silentAudio.loop = true;
      silentAudio.volume = 0.01;
    }
    silentAudio.play().then(() => {
      notifEnabled = true;
      if (btn) {
        btn.classList.add('active');
        btn.textContent = '🔔 On';
      }
      try {
        navigator.mediaSession.setActionHandler('play', () => {
          sendAction('play');
          if (silentAudio && silentAudio.paused) silentAudio.play().catch(() => {});
          navigator.mediaSession.playbackState = 'playing';
        });
        navigator.mediaSession.setActionHandler('pause', () => {
          sendAction('pause');
          navigator.mediaSession.playbackState = 'paused';
        });
        navigator.mediaSession.setActionHandler('previoustrack', () => sendAction('prev'));
        navigator.mediaSession.setActionHandler('nexttrack', () => sendAction('next'));
      } catch (_) {}
      showToast('Notification panel controls enabled');
      pollStatus();
    }).catch(() => {
      showToast('Tap again to allow notification controls');
    });
  } else {
    notifEnabled = false;
    if (silentAudio) {
      silentAudio.pause();
    }
    if (btn) {
      btn.classList.remove('active');
      btn.textContent = '🔔 Notif';
    }
    try { navigator.mediaSession.playbackState = 'none'; } catch (_) {}
    showToast('Notification controls turned off');
  }
}

function syncMediaSession(data, safeArt) {
  if (!notifEnabled || !('mediaSession' in navigator)) return;
  try {
    const key = (data.title || '') + '|' + (data.artist || '') + '|' + safeArt;
    if (key !== lastTrackKey) {
      lastTrackKey = key;
      const artwork = safeArt
        ? [{ src: safeArt, sizes: '512x512', type: 'image/jpeg' }]
        : [{ src: '/logo.png', sizes: '512x512', type: 'image/png' }];
      navigator.mediaSession.metadata = new MediaMetadata({
        title: data.title || 'TV Music+',
        artist: data.artist || 'Playing on TV',
        album: 'TV Music+',
        artwork: artwork
      });
    }
    navigator.mediaSession.playbackState = data.isPlaying ? 'playing' : 'paused';
  } catch (_) {}
}

function sendQueueEdit(op, fromIdx, toIdx, toastMsg) {
  if (sessionExpired) return;
  const body = new URLSearchParams();
  body.set('op', op);
  body.set('from', String(fromIdx));
  if (typeof toIdx === 'number') body.set('to', String(toIdx));
  fetch('/api/queue', {
    method: 'POST',
    headers: authHeaders({ 'Content-Type': 'application/x-www-form-urlencoded' }),
    body: body.toString()
  })
    .then(r => {
      if (r.status === 401) { handleSessionExpired(); return; }
      if (r.ok) {
        lastUpNextSig = '';
        if (toastMsg) showToast(toastMsg);
        scheduleNextPoll(140);
      } else {
        showToast('Could not update queue');
      }
    })
    .catch(() => showToast('Could not reach TV'));
}

function renderUpNext(list) {
  const container = document.getElementById('upNextList');
  if (!container) return;
  const sig = JSON.stringify((list || []).map(x => x.index + '|' + x.videoId + '|' + x.title));
  if (sig === lastUpNextSig) return;
  lastUpNextSig = sig;
  container.replaceChildren();
  if (!Array.isArray(list) || list.length === 0) {
    showResultStatus(container, 'Nothing queued up next yet.');
    return;
  }
  list.forEach((item, idx) => {
    const row = document.createElement('div');
    row.className = 'result-item';
    row.style.animationDelay = Math.min(idx * 22, 160) + 'ms';

    const mainTap = document.createElement('div');
    mainTap.className = 'result-main';
    mainTap.addEventListener('click', () => {
      sendQueueEdit('jump', item.index, item.index, 'Playing: ' + (item.title || 'track'));
    });

    const img = document.createElement('img');
    img.className = 'result-thumb';
    img.alt = '';
    const thumbUrl = safeHttpUrl(item.thumbnailUrl);
    if (thumbUrl) img.src = thumbUrl;

    const textWrap = document.createElement('div');
    textWrap.className = 'result-text';

    const titleEl = document.createElement('div');
    titleEl.className = 'result-title';
    titleEl.textContent = (idx + 1) + '. ' + (item.title || 'Track');

    const subEl = document.createElement('div');
    subEl.className = 'result-sub';
    subEl.textContent = item.artist || '';

    textWrap.appendChild(titleEl);
    textWrap.appendChild(subEl);
    mainTap.appendChild(img);
    mainTap.appendChild(textWrap);

    const actions = document.createElement('div');
    actions.className = 'row-actions';

    const upBtn = document.createElement('button');
    upBtn.type = 'button';
    upBtn.className = 'q-btn';
    upBtn.textContent = '↑';
    upBtn.title = 'Move Up';
    upBtn.disabled = idx === 0;
    upBtn.addEventListener('click', (e) => {
      e.stopPropagation();
      if (idx === 0) return;
      sendQueueEdit('move', item.index, list[idx - 1].index, 'Moved up: ' + (item.title || 'track'));
    });

    const downBtn = document.createElement('button');
    downBtn.type = 'button';
    downBtn.className = 'q-btn';
    downBtn.textContent = '↓';
    downBtn.title = 'Move Down';
    downBtn.disabled = idx === list.length - 1;
    downBtn.addEventListener('click', (e) => {
      e.stopPropagation();
      if (idx >= list.length - 1) return;
      sendQueueEdit('move', item.index, list[idx + 1].index, 'Moved down: ' + (item.title || 'track'));
    });

    const rmBtn = document.createElement('button');
    rmBtn.type = 'button';
    rmBtn.className = 'q-btn rm';
    rmBtn.textContent = '✕';
    rmBtn.title = 'Remove from Queue';
    rmBtn.addEventListener('click', (e) => {
      e.stopPropagation();
      sendQueueEdit('remove', item.index, item.index, 'Removed: ' + (item.title || 'track'));
    });

    actions.appendChild(upBtn);
    actions.appendChild(downBtn);
    actions.appendChild(rmBtn);
    row.appendChild(mainTap);
    row.appendChild(actions);
    container.appendChild(row);
  });
}

function scheduleNextPoll(delayMs) {
  if (pageClosing || sessionExpired) return;
  if (document.hidden && !notifEnabled) return;
  if (statusTimer) clearTimeout(statusTimer);
  statusTimer = setTimeout(pollStatus, delayMs);
}

function cancelOutstandingRequests() {
  if (statusTimer) {
    clearTimeout(statusTimer);
    statusTimer = null;
  }
  if (statusAbort) {
    statusAbort.abort();
    statusAbort = null;
  }
  if (activeSearchAbort) {
    activeSearchAbort.abort();
    activeSearchAbort = null;
  }
  statusInFlight = false;
}

function handleSessionExpired() {
  sessionExpired = true;
  cancelOutstandingRequests();
  document.getElementById('liveDot').classList.add('offline');
  document.getElementById('liveText').textContent = 'Disconnected';
  document.getElementById('actionErr').textContent = 'Disconnected. Re-open Phone Remote QR on TV to reconnect.';
}

function disconnectSession() {
  fetch('/api/logout', { method: 'POST', headers: authHeaders() }).catch(() => {});
  handleSessionExpired();
}

function pollStatus() {
  if (pageClosing || sessionExpired || statusInFlight) return;
  if (document.hidden && !notifEnabled) return;
  statusInFlight = true;
  const controller = new AbortController();
  statusAbort = controller;
  const timeoutId = setTimeout(() => controller.abort(), STATUS_TIMEOUT_MS);

  fetch('/api/status', { headers: authHeaders(), signal: controller.signal })
    .then(r => {
      if (r.status === 401) {
        handleSessionExpired();
        return Promise.reject(new Error('401'));
      }
      return r.ok ? r.json() : Promise.reject(new Error('HTTP ' + r.status));
    })
    .then(data => {
      if (data.sessionToken && typeof data.sessionToken === 'string') {
        AUTH_TOKEN = data.sessionToken;
      }
      consecutivePollErrors = 0;
      document.getElementById('actionErr').textContent = '';
      document.getElementById('liveDot').classList.remove('offline');
      document.getElementById('liveText').textContent = data.isPlaying ? 'Playing on TV' : 'Connected to TV';
      document.getElementById('trackTitle').textContent = data.title || "No Song Playing";
      document.getElementById('trackArtist').textContent = data.artist || "TV Music+";
      document.getElementById('subnetWarn').style.display = data.sameSubnet === false ? 'block' : 'none';

      const art = document.getElementById('trackArt');
      const artWrap = document.getElementById('artWrap');
      const ambWrap = document.getElementById('ambientWrap');
      const ambImg = document.getElementById('ambientImg');
      const safeArt = safeHttpUrl(data.artworkUrl);
      if (safeArt && safeArt !== lastArtUrl) {
        lastArtUrl = safeArt;
        art.classList.remove('loaded');
        art.onload = () => art.classList.add('loaded');
        art.src = safeArt;
        ambImg.src = safeArt;
        ambWrap.classList.add('visible');
      } else if (!safeArt && lastArtUrl !== '') {
        lastArtUrl = '';
        art.classList.remove('loaded');
        art.removeAttribute('src');
        ambWrap.classList.remove('visible');
      }
      artWrap.classList.toggle('playing', !!data.isPlaying);
      document.getElementById('eqBars').classList.toggle('on', !!data.isPlaying);
      document.getElementById('playBtn').textContent = data.isPlaying ? '❚❚' : '▶';

      const shufBtn = document.getElementById('shuffleBtn');
      if (shufBtn) shufBtn.classList.toggle('active', !!data.shuffleEnabled);
      const repBtn = document.getElementById('repeatBtn');
      if (repBtn) {
        const rm = data.repeatMode || 0;
        repBtn.classList.toggle('active', rm !== 0);
        repBtn.textContent = rm === 1 ? '↻1' : '↻';
      }

      dur = data.durationMs || 0;
      if (!isDraggingSeek) {
        const pos = data.currentPositionMs || 0;
        const pct = dur > 0 ? Math.min(100, Math.max(0, (pos / dur) * 100)) : 0;
        document.getElementById('pFill').style.width = pct + '%';
        document.getElementById('tElapsed').textContent = fmtTime(pos);
        document.getElementById('tRemain').textContent = dur > 0 ? ('-' + fmtTime(Math.max(0, dur - pos))) : '--:--';
      }
      renderUpNext(data.upNext);
      syncMediaSession(data, safeArt);
    })
    .catch(() => {
      if (!pageClosing && !sessionExpired) {
        consecutivePollErrors++;
        if (consecutivePollErrors >= 2) {
          document.getElementById('liveDot').classList.add('offline');
          document.getElementById('liveText').textContent = 'Reconnecting...';
        }
      }
    })
    .finally(() => {
      clearTimeout(timeoutId);
      if (statusAbort === controller) statusAbort = null;
      statusInFlight = false;
      const nextDelay = document.hidden ? 3500 : (consecutivePollErrors >= 2 ? 2500 : POLL_INTERVAL_MS);
      scheduleNextPoll(nextDelay);
    });
}

function sendAction(act, params) {
  if (sessionExpired) return;
  const errEl = document.getElementById('actionErr');
  const body = new URLSearchParams();
  body.set('action', act);
  if (params) {
    Object.keys(params).forEach(k => body.set(k, String(params[k])));
  }
  fetch('/api/action', {
    method: 'POST',
    headers: authHeaders({ 'Content-Type': 'application/x-www-form-urlencoded' }),
    body: body.toString()
  })
    .then(r => {
      if (r.status === 401) {
        handleSessionExpired();
        return;
      }
      return r.json().catch(() => ({})).then(data => {
        if (!r.ok) {
          errEl.textContent = data.error || 'TV player unavailable for this action.';
        } else {
          errEl.textContent = '';
          if (data.detail) showToast(data.detail);
          scheduleNextPoll(160);
        }
      });
    })
    .catch(() => {
      errEl.textContent = 'Could not reach TV.';
    });
}

// Smooth touch + mouse scrub bar
(function initScrub() {
  const hit = document.getElementById('pHit');
  const bar = document.getElementById('pBar');
  if (!hit || !bar) return;
  function updateVisual(clientX) {
    if (dur <= 0) return;
    const rect = bar.getBoundingClientRect();
    dragPct = Math.min(1, Math.max(0, (clientX - rect.left) / rect.width));
    document.getElementById('pFill').style.width = (dragPct * 100) + '%';
    const previewMs = Math.floor(dragPct * dur);
    document.getElementById('tElapsed').textContent = fmtTime(previewMs);
    document.getElementById('tRemain').textContent = '-' + fmtTime(Math.max(0, dur - previewMs));
  }
  hit.addEventListener('pointerdown', (e) => {
    if (dur <= 0) return;
    isDraggingSeek = true;
    hit.classList.add('dragging');
    hit.setPointerCapture(e.pointerId);
    updateVisual(e.clientX);
  });
  hit.addEventListener('pointermove', (e) => {
    if (!isDraggingSeek) return;
    updateVisual(e.clientX);
  });
  const finishSeek = () => {
    if (!isDraggingSeek) return;
    isDraggingSeek = false;
    hit.classList.remove('dragging');
    if (dur > 0) sendAction('seek', { ms: Math.floor(dragPct * dur) });
  };
  hit.addEventListener('pointerup', finishSeek);
  hit.addEventListener('pointercancel', finishSeek);
})();

function showResultStatus(container, message) {
  const note = document.createElement('div');
  note.className = 'status-note';
  note.textContent = message;
  container.replaceChildren(note);
}

function buildTrackBody(item, thumbUrl) {
  const body = new URLSearchParams();
  body.set('videoId', item.videoId || '');
  body.set('title', item.title || 'Track');
  body.set('artist', item.subtitle || '');
  if (thumbUrl) body.set('thumbnailUrl', thumbUrl);
  return body.toString();
}

function searchMusic() {
  if (sessionExpired) return;
  const q = document.getElementById('sQuery').value.trim();
  if (!q) return;
  const container = document.getElementById('sResults');
  showResultStatus(container, 'Searching...');

  if (activeSearchAbort) activeSearchAbort.abort();
  const controller = new AbortController();
  activeSearchAbort = controller;

  fetch('/api/search?q=' + encodeURIComponent(q), { headers: authHeaders(), signal: controller.signal })
    .then(r => {
      if (r.status === 401) {
        handleSessionExpired();
        return Promise.reject(new Error('401'));
      }
      return r.ok ? r.json() : Promise.reject();
    })
    .then(items => {
      container.replaceChildren();
      if (!Array.isArray(items) || items.length === 0) {
        showResultStatus(container, 'No tracks found.');
        return;
      }
      items.forEach((item, idx) => {
        const row = document.createElement('div');
        row.className = 'result-item';
        row.style.animationDelay = Math.min(idx * 28, 220) + 'ms';

        const mainTap = document.createElement('div');
        mainTap.className = 'result-main';

        const img = document.createElement('img');
        img.className = 'result-thumb';
        img.alt = '';
        const thumbUrl = safeHttpUrl(item.thumbnailUrl);
        if (thumbUrl) img.src = thumbUrl;

        const textWrap = document.createElement('div');
        textWrap.className = 'result-text';

        const titleEl = document.createElement('div');
        titleEl.className = 'result-title';
        titleEl.textContent = item.title || 'Track';

        const subEl = document.createElement('div');
        subEl.className = 'result-sub';
        subEl.textContent = item.subtitle || '';

        textWrap.appendChild(titleEl);
        textWrap.appendChild(subEl);
        mainTap.appendChild(img);
        mainTap.appendChild(textWrap);

        mainTap.addEventListener('click', () => {
          showToast('Starting ' + (item.title || 'track') + '...');
          fetch('/api/play', {
            method: 'POST',
            headers: authHeaders({ 'Content-Type': 'application/x-www-form-urlencoded' }),
            body: buildTrackBody(item, thumbUrl)
          })
            .then(r => {
              if (r.status === 401) {
                handleSessionExpired();
                return;
              }
              if (r.ok) {
                showToast('Playing: ' + (item.title || 'track'));
                scheduleNextPoll(250);
              } else {
                showToast('Could not start track on TV');
              }
            })
            .catch(() => showToast('Could not reach TV'));
        });

        const actions = document.createElement('div');
        actions.className = 'row-actions';

        const nextBtn = document.createElement('button');
        nextBtn.type = 'button';
        nextBtn.className = 'mini-btn';
        nextBtn.textContent = 'Next';
        nextBtn.title = 'Play Next on TV';
        nextBtn.addEventListener('click', (e) => {
          e.stopPropagation();
          if (nextBtn.disabled) return;
          nextBtn.disabled = true;
          nextBtn.textContent = '...';
          fetch('/api/play_next', {
            method: 'POST',
            headers: authHeaders({ 'Content-Type': 'application/x-www-form-urlencoded' }),
            body: buildTrackBody(item, thumbUrl)
          })
            .then(r => {
              if (r.status === 401) { handleSessionExpired(); return; }
              if (r.ok) {
                nextBtn.classList.add('done');
                nextBtn.textContent = '✓ Next';
                showToast('Playing next: ' + (item.title || 'track'));
                scheduleNextPoll(350);
              } else {
                nextBtn.disabled = false;
                nextBtn.textContent = 'Next';
                showToast('Could not queue track');
              }
            })
            .catch(() => {
              nextBtn.disabled = false;
              nextBtn.textContent = 'Next';
              showToast('Could not reach TV');
            });
        });

        const queueBtn = document.createElement('button');
        queueBtn.type = 'button';
        queueBtn.className = 'mini-btn';
        queueBtn.textContent = '+ Queue';
        queueBtn.title = 'Add to Queue on TV';
        queueBtn.addEventListener('click', (e) => {
          e.stopPropagation();
          if (queueBtn.disabled) return;
          queueBtn.disabled = true;
          queueBtn.textContent = '...';
          fetch('/api/add_queue', {
            method: 'POST',
            headers: authHeaders({ 'Content-Type': 'application/x-www-form-urlencoded' }),
            body: buildTrackBody(item, thumbUrl)
          })
            .then(r => {
              if (r.status === 401) { handleSessionExpired(); return; }
              if (r.ok) {
                queueBtn.classList.add('done');
                queueBtn.textContent = '✓ Added';
                showToast('Added to queue: ' + (item.title || 'track'));
                scheduleNextPoll(350);
              } else {
                queueBtn.disabled = false;
                queueBtn.textContent = '+ Queue';
                showToast('Could not add to queue');
              }
            })
            .catch(() => {
              queueBtn.disabled = false;
              queueBtn.textContent = '+ Queue';
              showToast('Could not reach TV');
            });
        });

        actions.appendChild(nextBtn);
        actions.appendChild(queueBtn);
        row.appendChild(mainTap);
        row.appendChild(actions);
        container.appendChild(row);
      });
    })
    .catch(err => {
      if (err && err.name === 'AbortError') return;
      showResultStatus(container, 'Search failed. Check TV connection.');
    })
    .finally(() => {
      if (activeSearchAbort === controller) activeSearchAbort = null;
    });
}

window.addEventListener('pagehide', () => {
  pageClosing = true;
  cancelOutstandingRequests();
});
window.addEventListener('beforeunload', () => {
  pageClosing = true;
  cancelOutstandingRequests();
});
document.addEventListener('visibilitychange', () => {
  if (document.hidden && !notifEnabled) {
    cancelOutstandingRequests();
  } else if (!document.hidden && !pageClosing && !sessionExpired) {
    pollStatus();
  }
});

pollStatus();
</script>
</body>
</html>
""".trimIndent()
    }

    private fun getAuthHtml(token: String, error: String? = null, sameSubnet: Boolean = true): String {
        val safeToken = escapeHtml(token)
        val safeError = error?.let { escapeHtml(it) }
        val subnetWarning = if (!sameSubnet) {
            "<div style='background:rgba(255,180,0,0.12);border:1px solid rgba(255,180,0,0.35);color:#FFD97D;border-radius:12px;padding:10px 12px;font-size:12px;margin-bottom:14px;width:100%;max-width:460px;'>Phone and TV appear to be on different subnets. For best reliability, connect both devices to the same Wi-Fi network.</div>"
        } else {
            ""
        }
        return """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<meta name="theme-color" content="#000000">
<link rel="icon" type="image/png" href="/logo.png">
<link rel="apple-touch-icon" href="/logo.png">
<title>TV Music+ • 1-Tap Sign In</title>
<style>
* { box-sizing: border-box; margin: 0; padding: 0; }
body { background: #000000; color: #FFFFFF; font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", sans-serif; padding: 24px 16px; display: flex; flex-direction: column; align-items: center; }
.card { width: 100%; max-width: 460px; background: #0B0B0B; border: 1px solid #1C1C1E; border-radius: 24px; padding: 24px; margin-bottom: 18px; }
.logo-img { width: 54px; height: 54px; border-radius: 14px; object-fit: cover; margin: 0 auto 12px; display: block; border: 1px solid #2C2C2E; }
.btn-google { width: 100%; height: 52px; background: #FFFFFF; color: #0C0C0E; border: none; border-radius: 16px; font-size: 16px; font-weight: 700; cursor: pointer; text-decoration: none; display: flex; align-items: center; justify-content: center; gap: 10px; margin-top: 14px; }
.btn-primary { width: 100%; height: 50px; background: #FFFFFF; color: #0C0C0E; border: none; border-radius: 14px; font-size: 16px; font-weight: 700; cursor: pointer; text-decoration: none; display: flex; align-items: center; justify-content: center; margin-top: 12px; }
textarea { width: 100%; height: 90px; background: #141414; border: 1px solid #2C2C2E; border-radius: 14px; color: #FFFFFF; padding: 12px; font-size: 13px; font-family: monospace; margin-top: 10px; outline: none; }
.step-box { background: #141414; border: 1px solid #1F1F22; border-radius: 14px; padding: 14px; margin-top: 14px; font-size: 13px; line-height: 1.5; color: #BDBDC8; }
</style>
</head>
<body>
$subnetWarning
<div class="card" style="text-align: center;">
  <img src="/logo.png" class="logo-img" alt="TV Music+" />
  <h1 style="font-size: 22px; font-weight: 800; margin-bottom: 6px;">Sign In to TV Music+</h1>
  <p style="font-size: 14px; color: #BDBDC8;">Fast &amp; easy login from your mobile phone</p>

  <div class="step-box" style="text-align: left; margin-top: 18px;">
    <strong>Option 1 (Fastest):</strong>
    <ol style="margin-left: 18px; margin-top: 6px;">
      <li>Tap the button below to open YouTube Music in your browser.</li>
      <li>Sign in with your Google Account if not already logged in.</li>
      <li>Return here and paste your cookie to connect TV Music+.</li>
    </ol>
  </div>

  <a href="https://music.youtube.com" target="_blank" rel="noopener noreferrer" class="btn-google">
    <svg width="20" height="20" viewBox="0 0 24 24"><path fill="#4285F4" d="M23.745 12.27c0-.7-.06-1.4-.19-2.07H12v4.51h6.6c-.29 1.52-1.14 2.82-2.4 3.68v3.05h3.88c2.27-2.09 3.66-5.17 3.66-9.17z"/><path fill="#34A853" d="M12 24c3.24 0 5.95-1.08 7.93-2.91l-3.88-3.05c-1.08.72-2.45 1.16-4.05 1.16-3.12 0-5.77-2.1-6.72-4.93H1.25v3.15C3.26 21.36 7.34 24 12 24z"/><path fill="#FBBC05" d="M5.28 14.27c-.25-.72-.38-1.49-.38-2.27s.13-1.55.38-2.27V6.58H1.25C.45 8.18 0 9.99 0 12s.45 3.82 1.25 5.42l4.03-3.15z"/><path fill="#EA4335" d="M12 4.75c1.77 0 3.35.61 4.6 1.8l3.42-3.42C17.95 1.19 15.24 0 12 0 7.34 0 3.26 2.64 1.25 6.58l4.03 3.15c.95-2.83 3.6-4.98 6.72-4.98z"/></svg>
    Open YouTube Music on Phone
  </a>
</div>

<div class="card">
  <h2 style="font-size: 17px; font-weight: bold; margin-bottom: 8px;">Direct Session Submission</h2>
  <p style="font-size: 13px; color: #BDBDC8; line-height: 1.4;">Paste your YouTube Music session cookie / headers to immediately log in on TV:</p>
  ${if (safeError != null) "<div style='color:#FF6961;font-size:13px;margin-top:8px;'>$safeError</div>" else ""}
  <form action="/submit" method="POST">
    <input type="hidden" name="token" value="$safeToken" />
    <textarea name="cookie" placeholder="Paste SAPISID / Session Cookie here..."></textarea>
    <button type="submit" class="btn-primary">Connect Account to TV</button>
  </form>
</div>
<script>
try {
  if (window.location.search.indexOf('token=') !== -1) {
    window.history.replaceState(null, '', window.location.pathname);
  }
} catch (_) {}
</script>
</body>
</html>
""".trimIndent()
    }

    private fun getSuccessHtml(token: String): String {
        val safeToken = escapeHtml(token)
        return """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<meta name="theme-color" content="#000000">
<link rel="icon" type="image/png" href="/logo.png">
<link rel="apple-touch-icon" href="/logo.png">
<title>TV Music+ • Connected</title>
<style>
body { background: #000000; color: #FFFFFF; font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", sans-serif; display: flex; flex-direction: column; align-items: center; justify-content: center; min-height: 100vh; padding: 20px; text-align: center; }
.card { background: #0B0B0B; border: 1px solid #1C1C1E; border-radius: 24px; padding: 32px; max-width: 380px; }
.logo-img { width: 54px; height: 54px; border-radius: 14px; object-fit: cover; margin: 0 auto 14px; display: block; border: 1px solid #2C2C2E; }
.btn { display: inline-block; background: #FFFFFF; color: #0C0C0E; padding: 12px 24px; border-radius: 14px; text-decoration: none; font-weight: 700; margin-top: 18px; }
</style>
</head>
<body>
<div class="card">
  <img src="/logo.png" class="logo-img" alt="TV Music+" />
  <h1 style="font-size: 22px; font-weight: bold; margin-bottom: 8px;">Paired Successfully</h1>
  <p style="font-size: 14px; color: #BDBDC8;">Your TV Music+ is now connected. You can use the mobile remote to control playback.</p>
  <a href="/remote?token=$safeToken" class="btn">Open TV Remote</a>
</div>
</body>
</html>
""".trimIndent()
    }

    private fun getListenBrainzHtml(token: String, error: String? = null, success: String? = null): String {
        val statusBanner = when {
            !success.isNullOrBlank() -> "<div style=\"padding:12px;border-radius:10px;background:#10291a;color:#7ef0a6;margin-bottom:14px;font-size:14px;\">${escapeHtml(success)}</div>"
            !error.isNullOrBlank() -> "<div style=\"padding:12px;border-radius:10px;background:#2e1215;color:#ff8a93;margin-bottom:14px;font-size:14px;\">${escapeHtml(error)}</div>"
            else -> ""
        }
        return """<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="theme-color" content="#000000">
<link rel="icon" type="image/png" href="/logo.png"><link rel="apple-touch-icon" href="/logo.png">
<title>TV Music+ · ListenBrainz</title>
<style>
body{margin:0;background:#000000;color:#FFFFFF;font-family:-apple-system,BlinkMacSystemFont,"SF Pro Display",Segoe UI,Roboto,sans-serif;display:flex;justify-content:center;padding:24px;}
.card{width:100%;max-width:460px;background:#0B0B0B;border:1px solid #1C1C1E;border-radius:20px;padding:22px;}
.head{display:flex;align-items:center;gap:10px;margin-bottom:10px;}
.logo-img{width:34px;height:34px;border-radius:9px;object-fit:cover;border:1px solid #2C2C2E;}
h1{margin:0;font-size:20px;} p{color:#BDBDC8;font-size:14px;line-height:1.45;}
input{width:100%;box-sizing:border-box;padding:12px;border-radius:12px;border:1px solid #2C2C2E;background:#141414;color:#fff;font-size:15px;margin:10px 0 14px;}
button{width:100%;padding:13px;border:0;border-radius:12px;background:#FFFFFF;color:#0C0C0E;font-weight:700;font-size:15px;cursor:pointer;}
a{color:#FFFFFF;}
</style></head><body><div class="card">
<div class="head"><img src="/logo.png" class="logo-img" alt="TV Music+" /><h1>Connect ListenBrainz</h1></div>
<p>1. Open <a href="https://listenbrainz.org/settings/" target="_blank" rel="noopener">listenbrainz.org/settings</a> on your phone and copy your <b>User Token</b>.<br>2. Paste it below to save it straight to TV Music+.</p>
$statusBanner
<form method="POST" action="/listenbrainz">
<input type="hidden" name="token" value="${escapeHtml(token)}">
<input type="text" name="lb_token" placeholder="Paste ListenBrainz User Token" autocomplete="off" required>
<button type="submit">Save to TV</button>
</form>
<p style="margin-top:16px;font-size:13px;"><a href="/remote?token=${escapeHtml(token)}">Open Phone Remote instead →</a></p>
</div>
<script>if(window.history&&window.history.replaceState){window.history.replaceState({},document.title,'/listenbrainz');}</script>
</body></html>"""
    }

    private fun getSpotifyAuthHtml(token: String, error: String? = null, success: String? = null): String {
        val statusBanner = when {
            !success.isNullOrBlank() -> "<div style=\"padding:12px;border-radius:10px;background:#10291a;color:#7ef0a6;margin-bottom:14px;font-size:14px;\">${escapeHtml(success)}</div>"
            !error.isNullOrBlank() -> "<div style=\"padding:12px;border-radius:10px;background:#2e1215;color:#ff8a93;margin-bottom:14px;font-size:14px;\">${escapeHtml(error)}</div>"
            else -> ""
        }
        return """<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="theme-color" content="#000000">
<link rel="icon" type="image/png" href="/logo.png"><link rel="apple-touch-icon" href="/logo.png">
<title>TV Music+ · Connect Spotify</title>
<style>
body{margin:0;background:#000000;color:#FFFFFF;font-family:-apple-system,BlinkMacSystemFont,"SF Pro Display",Segoe UI,Roboto,sans-serif;display:flex;justify-content:center;padding:24px;}
.card{width:100%;max-width:460px;background:#0B0B0B;border:1px solid #1C1C1E;border-radius:20px;padding:22px;}
.head{display:flex;align-items:center;gap:10px;margin-bottom:10px;}
.logo-img{width:34px;height:34px;border-radius:9px;object-fit:cover;border:1px solid #2C2C2E;}
h1{margin:0;font-size:20px;color:#FFFFFF;} p{color:#BDBDC8;font-size:14px;line-height:1.45;}
textarea{width:100%;height:90px;box-sizing:border-box;padding:12px;border-radius:12px;border:1px solid #2C2C2E;background:#141414;color:#fff;font-size:14px;font-family:monospace;margin:10px 0 14px;}
button{width:100%;padding:13px;border:0;border-radius:12px;background:#FFFFFF;color:#0C0C0E;font-weight:700;font-size:15px;cursor:pointer;}
a{color:#FFFFFF;}
</style></head><body><div class="card">
<div class="head"><img src="/logo.png" class="logo-img" alt="TV Music+" /><h1>Connect Spotify to TV Music+</h1></div>
<p>Paste your Spotify <b>sp_dc</b> cookie value from <a href="https://open.spotify.com" target="_blank" rel="noopener">open.spotify.com</a> to sync your playlists, Liked Songs, recently played, and suggestions.</p>
$statusBanner
<form method="POST" action="/spotify">
<input type="hidden" name="token" value="${escapeHtml(token)}">
<textarea name="sp_dc" placeholder="Paste sp_dc value here..." required></textarea>
<button type="submit">Connect Spotify to TV</button>
</form>
<p style="margin-top:16px;font-size:13px;"><a href="/remote?token=${escapeHtml(token)}">Open Phone Remote instead →</a></p>
</div>
<script>if(window.history&&window.history.replaceState){window.history.replaceState({},document.title,'/spotify');}</script>
</body></html>"""
    }

}
