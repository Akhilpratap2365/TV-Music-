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

data class TvRemoteStatus(
    val isPlaying: Boolean,
    val title: String,
    val artist: String,
    val artworkUrl: String?,
    val currentPositionMs: Long,
    val durationMs: Long,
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
    private const val SESSION_TOKEN_TTL_MS = 24 * 60 * 60 * 1000L // 24-hour LAN session token
    private const val MAX_REQUEST_LINE_BYTES = 2_048
    private const val MAX_HEADER_LINES = 64
    private const val MAX_HEADER_LINE_BYTES = 4_096
    private const val MAX_BODY_BYTES = 65_536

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

    @Volatile
    var sessionToken: String = generateSessionToken()
        private set

    @Volatile
    private var cookieCallback: ((String) -> Unit)? = null

    private val isRunning = AtomicBoolean(false)

    private val _endpoint = MutableStateFlow<TvServerEndpoint?>(null)
    val endpoint: StateFlow<TvServerEndpoint?> = _endpoint.asStateFlow()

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
            val sock = serverSocket
            val info = activeAddressInfo
            if (isRunning.get() && sock != null && !sock.isClosed && info != null) {
                _endpoint.value = TvServerEndpoint(sock.localPort, info.ip, sessionToken)
            }
        }
    }

    /** Immediately revokes the current session token so any connected phone must rescan the QR code. */
    fun revokeSessionToken() {
        synchronized(lifecycleLock) {
            sessionRevoked = true
            sessionToken = generateSessionToken()
            sessionTokenIssuedAtMs = 0L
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
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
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

            val localInfo = activeAddressInfo ?: getLocalAddressInfo(appContext)
            val sameSubnet = isClientOnSameSubnet(client.inetAddress, localInfo)
            val cookieToken = parseCookieHeader(headers["cookie"], "tv_session")

            // API endpoints accept token via X-Auth-Token header or same-origin tv_session cookie.
            // HTML pages accept ?token=, form token, tv_session cookie, or direct same-LAN entry.
            val providedToken = if (path.startsWith("/api/")) {
                headers["x-auth-token"] ?: cookieToken
            } else {
                headers["x-auth-token"]
                    ?: parseFormParam(requestBody, "token")
                    ?: parseQueryParam(query, "token")
                    ?: cookieToken
            }

            val allowDirectLanHtml = !path.startsWith("/api/") &&
                method == "GET" &&
                path in setOf("/", "/remote", "/listenbrainz", "/spotify") &&
                providedToken.isNullOrBlank() &&
                sameSubnet &&
                !sessionRevoked

            val isAuthorized = if (allowDirectLanHtml) {
                if ((System.currentTimeMillis() - sessionTokenIssuedAtMs) > SESSION_TOKEN_TTL_MS) {
                    rotateSessionToken()
                }
                true
            } else {
                isTokenValid(providedToken)
            }

            if (!isAuthorized) {
                if (path.startsWith("/api/")) {
                    sendJsonResponse(output, 401, "Unauthorized", """{"error":"Session expired or revoked. Rescan QR code on TV."}""")
                } else {
                    sendHtmlResponse(output, 401, "Unauthorized", getUnauthorizedHtml())
                }
                return
            }

            val sessionCookieHeader = "tv_session=$sessionToken; Path=/; SameSite=Lax; Max-Age=86400"

            when {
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
                            put("sameSubnet", sameSubnet)
                            put("tvIp", localInfo?.ip ?: "")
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
                        "play_pause" -> {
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
                                    val song = (item as? SearchResult.Track)?.song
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

                    val song = Song(videoId = videoId, title = title, artist = artist, thumbnailUrl = thumb)
                    val result = runBlocking(Dispatchers.IO) {
                        withTimeoutOrNull(PLAY_TIMEOUT_MS) {
                            runCatching { handler.invoke(song) }
                                .getOrElse { TvCommandResult(TvCommandStatus.FAILED, "Playback failed") }
                        }
                    }
                    sendCommandResult(output, result)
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
<title>TV Music+ • Pairing Required</title>
<style>
body { background: #08080B; color: #FFF; font-family: -apple-system, sans-serif; display: flex; align-items: center; justify-content: center; min-height: 100vh; padding: 20px; text-align: center; }
.card { background: rgba(255,255,255,0.08); border: 1px solid rgba(255,255,255,0.15); border-radius: 24px; padding: 28px; max-width: 380px; }
</style>
</head>
<body>
<div class="card">
  <h1 style="font-size: 20px; margin-bottom: 10px;">Session Expired or Required</h1>
  <p style="font-size: 14px; color: #B4B4C2;">Please scan the current QR code shown on your TV Music+ screen to start a fresh pairing or remote session.</p>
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
<title>TV Music+ • Mobile Remote</title>
<style>
* { box-sizing: border-box; margin: 0; padding: 0; -webkit-tap-highlight-color: transparent; }
body { background: #08080B; color: #FFF; font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", sans-serif; min-height: 100vh; padding: 18px; display: flex; flex-direction: column; align-items: center; }
.header { display: flex; align-items: center; justify-content: space-between; width: 100%; max-width: 400px; padding: 10px 0 16px; }
.header-left { display: flex; align-items: center; gap: 10px; }
.logo-badge { width: 34px; height: 34px; border-radius: 50%; background: #FA2D48; display: flex; align-items: center; justify-content: center; font-size: 18px; }
.header h1 { font-size: 20px; font-weight: 800; letter-spacing: -0.4px; }
.disconnect-btn { background: rgba(255,255,255,0.12); color: #DDD; border: 1px solid rgba(255,255,255,0.18); border-radius: 10px; padding: 6px 10px; font-size: 12px; cursor: pointer; }
.warn-banner { width: 100%; max-width: 400px; background: rgba(255, 180, 0, 0.16); border: 1px solid rgba(255, 180, 0, 0.4); color: #FFD97D; border-radius: 14px; padding: 10px 14px; font-size: 12px; line-height: 1.4; margin-bottom: 12px; }
.card { width: 100%; max-width: 400px; background: rgba(255,255,255,0.08); border: 1px solid rgba(255,255,255,0.12); border-radius: 24px; padding: 20px; margin-bottom: 16px; backdrop-filter: blur(20px); }
.now-playing { display: flex; gap: 14px; align-items: center; margin-bottom: 14px; }
.art { width: 68px; height: 68px; border-radius: 14px; background: #222; object-fit: cover; box-shadow: 0 8px 20px rgba(0,0,0,0.5); }
.info { flex: 1; min-width: 0; }
.title { font-size: 16px; font-weight: 700; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.artist { font-size: 13px; color: #B0B0BC; margin-top: 3px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.progress-bar { width: 100%; height: 6px; background: rgba(255,255,255,0.2); border-radius: 3px; position: relative; margin: 12px 0 6px; cursor: pointer; }
.progress-fill { height: 100%; background: #FA2D48; border-radius: 3px; width: 0%; transition: width 0.3s linear; }
.time-row { display: flex; justify-content: space-between; font-size: 11px; color: #9A9AA8; }
.transport-row { display: flex; justify-content: center; align-items: center; gap: 16px; margin-top: 14px; }
.btn { border: none; outline: none; background: rgba(255,255,255,0.15); color: #FFF; border-radius: 50%; width: 48px; height: 48px; display: flex; align-items: center; justify-content: center; font-size: 18px; cursor: pointer; }
.btn:active { transform: scale(0.92); }
.btn-play { width: 60px; height: 60px; background: #FA2D48; font-size: 24px; box-shadow: 0 4px 18px rgba(250,45,72,0.4); }
.dpad-card { width: 100%; max-width: 400px; display: flex; flex-direction: column; align-items: center; gap: 8px; margin-bottom: 16px; }
.dpad-row { display: flex; gap: 8px; }
.dpad-btn { width: 72px; height: 54px; border-radius: 14px; background: rgba(255,255,255,0.1); border: 1px solid rgba(255,255,255,0.15); color: #FFF; font-size: 16px; font-weight: bold; cursor: pointer; }
.dpad-ok { background: #FA2D48; border-color: #FA2D48; }
.search-card { width: 100%; max-width: 400px; }
.search-input { width: 100%; height: 44px; border-radius: 14px; background: rgba(255,255,255,0.12); border: 1px solid rgba(255,255,255,0.18); color: #FFF; padding: 0 14px; font-size: 15px; outline: none; }
.search-results { margin-top: 10px; max-height: 220px; overflow-y: auto; }
.result-item { display: flex; align-items: center; gap: 10px; padding: 8px; border-radius: 10px; cursor: pointer; margin-bottom: 4px; }
.result-item:hover { background: rgba(255,255,255,0.1); }
.result-thumb { width: 40px; height: 40px; border-radius: 8px; object-fit: cover; background: #222; }
.result-text { flex: 1; min-width: 0; }
.result-title { font-size: 13px; font-weight: bold; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.result-sub { font-size: 11px; color: #9A9AA8; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.status-note { padding: 10px; text-align: center; color: #6BE5FF; font-size: 13px; }
.action-err { margin-top: 10px; text-align: center; color: #FF6B81; font-size: 12px; min-height: 16px; }
</style>
</head>
<body>
<div class="header">
  <div class="header-left">
    <div class="logo-badge">♪</div>
    <h1>TV Music+ Remote</h1>
  </div>
  <button class="disconnect-btn" onclick="disconnectSession()">Disconnect</button>
</div>

<div id="subnetWarn" class="warn-banner" style="$subnetWarningStyle">
  Phone and TV appear to be on different subnets (e.g. Guest Wi-Fi or VPN). If controls disconnect, connect both to the same Wi-Fi network.
</div>

<div class="card">
  <div class="now-playing">
    <img id="trackArt" class="art" alt="" style="display:none;" />
    <div class="info">
      <div id="trackTitle" class="title">Loading TV...</div>
      <div id="trackArtist" class="artist">Connecting to TV Music+</div>
    </div>
  </div>
  <div class="progress-bar" id="pBar" onclick="handleSeek(event)">
    <div class="progress-fill" id="pFill"></div>
  </div>
  <div class="time-row">
    <span id="tElapsed">0:00</span>
    <span id="tRemain">-0:00</span>
  </div>
  <div class="transport-row">
    <button class="btn" title="Previous" onclick="sendAction('prev')">⏮</button>
    <button class="btn btn-play" id="playBtn" title="Play / Pause" onclick="sendAction('play_pause')">▶</button>
    <button class="btn" title="Next" onclick="sendAction('next')">⏭</button>
  </div>
  <div id="actionErr" class="action-err"></div>
</div>

<div class="card dpad-card">
  <div class="dpad-row"><button class="dpad-btn" onclick="sendAction('key_up')">▲</button></div>
  <div class="dpad-row">
    <button class="dpad-btn" onclick="sendAction('key_left')">◀</button>
    <button class="dpad-btn dpad-ok" onclick="sendAction('key_select')">OK</button>
    <button class="dpad-btn" onclick="sendAction('key_right')">▶</button>
  </div>
  <div class="dpad-row"><button class="dpad-btn" onclick="sendAction('key_down')">▼</button></div>
  <div class="dpad-row" style="margin-top: 6px;">
    <button class="dpad-btn" style="width: 110px;" onclick="sendAction('key_back')">Back</button>
  </div>
</div>

<div class="card search-card">
  <input type="text" class="search-input" id="sQuery" placeholder="Search song to play on TV..." onkeydown="if(event.key==='Enter')searchMusic()" />
  <div class="search-results" id="sResults"></div>
</div>

<script>
const AUTH_TOKEN = "$safeToken";
const POLL_INTERVAL_MS = 1200;
const STATUS_TIMEOUT_MS = 5000;

// Strip session token from the browser address bar & history immediately
try {
  if (window.location.search.indexOf('token=') !== -1) {
    window.history.replaceState(null, '', window.location.pathname);
  }
} catch (_) {}

let dur = 0;
let statusInFlight = false;
let statusTimer = null;
let statusAbort = null;
let activeSearchAbort = null;
let pageClosing = false;
let sessionExpired = false;
let consecutivePollErrors = 0;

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

function scheduleNextPoll(delayMs) {
  if (pageClosing || sessionExpired || document.hidden) return;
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
  document.getElementById('actionErr').textContent = 'Session expired or TV IP changed. Rescan QR code on TV.';
}

function disconnectSession() {
  fetch('/api/logout', { method: 'POST', headers: authHeaders() }).catch(() => {});
  handleSessionExpired();
}

function pollStatus() {
  if (pageClosing || sessionExpired || document.hidden || statusInFlight) return;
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
      consecutivePollErrors = 0;
      document.getElementById('actionErr').textContent = '';
      document.getElementById('trackTitle').textContent = data.title || "No Song Playing";
      document.getElementById('trackArtist').textContent = data.artist || "TV Music+";
      document.getElementById('subnetWarn').style.display = data.sameSubnet === false ? 'block' : 'none';
      const art = document.getElementById('trackArt');
      const safeArt = safeHttpUrl(data.artworkUrl);
      if (safeArt) {
        art.src = safeArt;
        art.style.display = 'block';
      } else {
        art.removeAttribute('src');
        art.style.display = 'none';
      }
      document.getElementById('playBtn').textContent = data.isPlaying ? '❚❚' : '▶';
      dur = data.durationMs || 0;
      const pos = data.currentPositionMs || 0;
      const pct = dur > 0 ? Math.min(100, Math.max(0, (pos / dur) * 100)) : 0;
      document.getElementById('pFill').style.width = pct + '%';
      document.getElementById('tElapsed').textContent = fmtTime(pos);
      document.getElementById('tRemain').textContent = dur > 0 ? ('-' + fmtTime(Math.max(0, dur - pos))) : '--:--';
    })
    .catch(() => {
      if (!pageClosing && !sessionExpired) {
        consecutivePollErrors++;
        if (consecutivePollErrors >= 2) {
          document.getElementById('actionErr').textContent = 'Reconnecting to TV...';
        }
      }
    })
    .finally(() => {
      clearTimeout(timeoutId);
      if (statusAbort === controller) statusAbort = null;
      statusInFlight = false;
      scheduleNextPoll(consecutivePollErrors >= 2 ? 2500 : POLL_INTERVAL_MS);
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
          scheduleNextPoll(180);
        }
      });
    })
    .catch(() => {
      errEl.textContent = 'Could not reach TV.';
    });
}

function handleSeek(e) {
  if (dur <= 0) return;
  const rect = document.getElementById('pBar').getBoundingClientRect();
  const pct = Math.min(1, Math.max(0, (e.clientX - rect.left) / rect.width));
  const targetMs = Math.floor(pct * dur);
  sendAction('seek', { ms: targetMs });
}

function showResultStatus(container, message) {
  const note = document.createElement('div');
  note.className = 'status-note';
  note.textContent = message;
  container.replaceChildren(note);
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
      items.forEach(item => {
        const row = document.createElement('div');
        row.className = 'result-item';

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
        row.appendChild(img);
        row.appendChild(textWrap);

        row.addEventListener('click', () => {
          showResultStatus(container, 'Starting ' + (item.title || 'track') + ' on TV...');
          const playBody = new URLSearchParams();
          playBody.set('videoId', item.videoId || '');
          playBody.set('title', item.title || 'Track');
          playBody.set('artist', item.subtitle || '');
          if (thumbUrl) playBody.set('thumbnailUrl', thumbUrl);
          fetch('/api/play', {
            method: 'POST',
            headers: authHeaders({ 'Content-Type': 'application/x-www-form-urlencoded' }),
            body: playBody.toString()
          })
            .then(r => {
              if (r.status === 401) {
                handleSessionExpired();
                return;
              }
              if (r.ok) {
                showResultStatus(container, 'Playing ' + (item.title || 'track') + ' on TV!');
                scheduleNextPoll(250);
              } else {
                showResultStatus(container, 'Could not resolve or start track on TV.');
              }
            })
            .catch(() => {
              showResultStatus(container, 'Could not reach TV.');
            });
        });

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
  if (document.hidden) {
    cancelOutstandingRequests();
  } else if (!pageClosing && !sessionExpired) {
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
            "<div style='background:rgba(255,180,0,0.16);border:1px solid rgba(255,180,0,0.4);color:#FFD97D;border-radius:12px;padding:10px 12px;font-size:12px;margin-bottom:14px;width:100%;max-width:460px;'>Phone and TV appear to be on different subnets. For best reliability, connect both devices to the same Wi-Fi network.</div>"
        } else {
            ""
        }
        return """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>TV Music+ • 1-Tap Sign In</title>
<style>
* { box-sizing: border-box; margin: 0; padding: 0; }
body { background: #08080B; color: #FFF; font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", sans-serif; padding: 24px 16px; display: flex; flex-direction: column; align-items: center; }
.card { width: 100%; max-width: 460px; background: rgba(255,255,255,0.08); border: 1px solid rgba(255,255,255,0.14); border-radius: 24px; padding: 24px; margin-bottom: 20px; backdrop-filter: blur(24px); }
.btn-google { width: 100%; height: 52px; background: #FFFFFF; color: #000; border: none; border-radius: 16px; font-size: 16px; font-weight: 700; cursor: pointer; text-decoration: none; display: flex; align-items: center; justify-content: center; gap: 10px; margin-top: 14px; box-shadow: 0 4px 16px rgba(255,255,255,0.15); }
.btn-primary { width: 100%; height: 50px; background: #FA2D48; color: #FFF; border: none; border-radius: 14px; font-size: 16px; font-weight: bold; cursor: pointer; text-decoration: none; display: flex; align-items: center; justify-content: center; margin-top: 12px; }
textarea { width: 100%; height: 90px; background: rgba(0,0,0,0.5); border: 1px solid rgba(255,255,255,0.2); border-radius: 14px; color: #FFF; padding: 12px; font-size: 13px; font-family: monospace; margin-top: 10px; outline: none; }
.step-box { background: rgba(255,255,255,0.05); border-radius: 14px; padding: 14px; margin-top: 14px; font-size: 13px; line-height: 1.5; color: #DDD; }
</style>
</head>
<body>
$subnetWarning
<div class="card" style="text-align: center;">
  <div style="width: 52px; height: 52px; border-radius: 50%; background: #FA2D48; margin: 0 auto 12px; display: flex; align-items: center; justify-content: center; font-size: 24px;">♪</div>
  <h1 style="font-size: 22px; font-weight: 800; margin-bottom: 6px;">Sign In to TV Music+</h1>
  <p style="font-size: 14px; color: #A0A0AB;">Fast &amp; easy login from your mobile phone</p>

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
  <p style="font-size: 13px; color: #AAA; line-height: 1.4;">Paste your YouTube Music session cookie / headers to immediately log in on TV:</p>
  ${if (safeError != null) "<div style='color:#FF375F;font-size:13px;margin-top:8px;'>$safeError</div>" else ""}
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
<title>TV Music+ • Connected</title>
<style>
body { background: #08080B; color: #FFF; font-family: -apple-system, sans-serif; display: flex; flex-direction: column; align-items: center; justify-content: center; min-height: 100vh; padding: 20px; text-align: center; }
.card { background: rgba(255,255,255,0.08); border: 1px solid rgba(255,255,255,0.15); border-radius: 24px; padding: 32px; max-width: 380px; }
.btn { display: inline-block; background: #FA2D48; color: #FFF; padding: 12px 24px; border-radius: 14px; text-decoration: none; font-weight: bold; margin-top: 18px; }
</style>
</head>
<body>
<div class="card">
  <div style="font-size: 48px; margin-bottom: 12px;">✅</div>
  <h1 style="font-size: 22px; font-weight: bold; margin-bottom: 8px;">Paired Successfully!</h1>
  <p style="font-size: 14px; color: #AAA;">Your TV Music+ is now connected. You can now use the mobile remote to control playback.</p>
  <a href="/remote?token=$safeToken" class="btn">📱 Open TV Remote</a>
</div>
</body>
</html>
""".trimIndent()
    }

    private fun getListenBrainzHtml(token: String, error: String? = null, success: String? = null): String {
        val statusBanner = when {
            !success.isNullOrBlank() -> "<div style=\"padding:12px;border-radius:10px;background:#143622;color:#7ef0a6;margin-bottom:14px;font-size:14px;\">${escapeHtml(success)}</div>"
            !error.isNullOrBlank() -> "<div style=\"padding:12px;border-radius:10px;background:#3a1619;color:#ff8a93;margin-bottom:14px;font-size:14px;\">${escapeHtml(error)}</div>"
            else -> ""
        }
        return """<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>TV Music+ · ListenBrainz</title>
<style>
body{margin:0;background:#0a0a0c;color:#f5f5f7;font-family:-apple-system,BlinkMacSystemFont,Segoe UI,Roboto,sans-serif;display:flex;justify-content:center;padding:24px;}
.card{width:100%;max-width:460px;background:#16161a;border:1px solid #2b2b32;border-radius:18px;padding:22px;}
h1{margin:0 0 8px;font-size:20px;} p{color:#a1a1aa;font-size:14px;line-height:1.45;}
input{width:100%;box-sizing:border-box;padding:12px;border-radius:10px;border:1px solid #35353f;background:#0d0d10;color:#fff;font-size:15px;margin:10px 0 14px;}
button{width:100%;padding:13px;border:0;border-radius:10px;background:#ffffff;color:#000;font-weight:700;font-size:15px;cursor:pointer;}
a{color:#7cc4ff;}
</style></head><body><div class="card">
<h1>Connect ListenBrainz</h1>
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
            !success.isNullOrBlank() -> "<div style=\"padding:12px;border-radius:10px;background:#143622;color:#7ef0a6;margin-bottom:14px;font-size:14px;\">${escapeHtml(success)}</div>"
            !error.isNullOrBlank() -> "<div style=\"padding:12px;border-radius:10px;background:#3a1619;color:#ff8a93;margin-bottom:14px;font-size:14px;\">${escapeHtml(error)}</div>"
            else -> ""
        }
        return """<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>TV Music+ · Connect Spotify</title>
<style>
body{margin:0;background:#0a0a0c;color:#f5f5f7;font-family:-apple-system,BlinkMacSystemFont,Segoe UI,Roboto,sans-serif;display:flex;justify-content:center;padding:24px;}
.card{width:100%;max-width:460px;background:#16161a;border:1px solid #2b2b32;border-radius:18px;padding:22px;}
h1{margin:0 0 8px;font-size:20px;color:#1ED760;} p{color:#a1a1aa;font-size:14px;line-height:1.45;}
textarea{width:100%;height:90px;box-sizing:border-box;padding:12px;border-radius:10px;border:1px solid #35353f;background:#0d0d10;color:#fff;font-size:14px;font-family:monospace;margin:10px 0 14px;}
button{width:100%;padding:13px;border:0;border-radius:10px;background:#1ED760;color:#000;font-weight:700;font-size:15px;cursor:pointer;}
a{color:#1ED760;}
</style></head><body><div class="card">
<h1>Connect Spotify to TV Music+</h1>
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
