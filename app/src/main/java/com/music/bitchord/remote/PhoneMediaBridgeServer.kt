package com.music.bitchord.remote

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight local-Wi-Fi HTTP audio bridge for streaming downloaded and local phone tracks
 * directly to TV Music+ at original quality (with full HTTP Range seeking) while paired.
 * Runs only while connected to TV and stops immediately on disconnect.
 */
object PhoneMediaBridgeServer {

    private data class HostedTrack(
        val uriString: String,
        val mimeType: String,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val hosted = ConcurrentHashMap<String, HostedTrack>()
    private val lock = Any()

    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var port: Int = 0
    @Volatile
    private var appContext: Context? = null

    fun ensureStarted(context: Context): Boolean {
        appContext = context.applicationContext
        synchronized(lock) {
            if (serverSocket != null && serverSocket?.isClosed == false && port > 0) return true
            return runCatching {
                val ss = ServerSocket(0)
                ss.reuseAddress = true
                serverSocket = ss
                port = ss.localPort
                scope.launch { acceptLoop(ss) }
                true
            }.getOrDefault(false)
        }
    }

    fun stop() {
        synchronized(lock) {
            runCatching { serverSocket?.close() }
            serverSocket = null
            port = 0
            hosted.clear()
        }
    }

    /**
     * Registers a local/downloaded URI (`file://`, raw path, or `content://`) and returns
     * a LAN-accessible `http://<phone-ip>:<port>/stream/<id>` URL for TV ExoPlayer.
     */
    fun registerTrack(context: Context, localUriOrPath: String): String? {
        if (localUriOrPath.isBlank()) return null
        if (!ensureStarted(context)) return null
        val ip = findLanIpv4() ?: return null
        val currentPort = port
        if (currentPort <= 0) return null

        val normalized = when {
            localUriOrPath.startsWith("content://") || localUriOrPath.startsWith("file://") -> localUriOrPath
            localUriOrPath.startsWith("/") -> "file://$localUriOrPath"
            else -> return null
        }

        // Verify readable before handing URL to TV
        if (normalized.startsWith("file://")) {
            val f = File(Uri.parse(normalized).path.orEmpty())
            if (!f.isFile || !f.canRead() || f.length() <= 0L) return null
        }

        // Keep map bounded to avoid unbounded memory growth
        if (hosted.size > 60) {
            hosted.keys.take(20).forEach { hosted.remove(it) }
        }

        val id = UUID.randomUUID().toString().replace("-", "").take(16)
        hosted[id] = HostedTrack(
            uriString = normalized,
            mimeType = guessMime(normalized),
        )
        return "http://$ip:$currentPort/stream/$id"
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (!ss.isClosed) {
            val client = runCatching { ss.accept() }.getOrNull() ?: break
            scope.launch {
                client.use { handleClient(it) }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        runCatching {
            socket.soTimeout = 15_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore("?")

            var rangeHeader: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(":").trim()
                }
            }

            val out = BufferedOutputStream(socket.getOutputStream(), 65536)
            if (method != "GET" && method != "HEAD") {
                writeSimple(out, 405, "Method Not Allowed")
                return
            }

            if (!path.startsWith("/stream/")) {
                writeSimple(out, 404, "Not Found")
                return
            }
            val id = path.removePrefix("/stream/").trim()
            val track = hosted[id]
            if (track == null) {
                writeSimple(out, 404, "Track Not Found")
                return
            }

            val ctx = appContext ?: run {
                writeSimple(out, 500, "No Context")
                return
            }

            if (track.uriString.startsWith("file://")) {
                val file = File(Uri.parse(track.uriString).path.orEmpty())
                if (!file.isFile || !file.canRead()) {
                    writeSimple(out, 404, "File Missing")
                    return
                }
                val totalLen = file.length()
                FileInputStream(file).use { fis ->
                    streamWithRange(out, fis, totalLen, track.mimeType, rangeHeader, headOnly = method == "HEAD")
                }
            } else {
                val uri = Uri.parse(track.uriString)
                val pfd: ParcelFileDescriptor? = runCatching {
                    ctx.contentResolver.openFileDescriptor(uri, "r")
                }.getOrNull()
                if (pfd == null) {
                    writeSimple(out, 404, "Content Missing")
                    return
                }
                pfd.use { fd ->
                    val totalLen = fd.statSize
                    FileInputStream(fd.fileDescriptor).use { fis ->
                        if (totalLen > 0L) {
                            streamWithRange(out, fis, totalLen, track.mimeType, rangeHeader, headOnly = method == "HEAD")
                        } else {
                            // Unknown length fallback
                            val headers = buildString {
                                append("HTTP/1.1 200 OK\r\n")
                                append("Content-Type: ${track.mimeType}\r\n")
                                append("Connection: close\r\n\r\n")
                            }
                            out.write(headers.toByteArray(Charsets.US_ASCII))
                            if (method != "HEAD") {
                                BufferedInputStream(fis, 65536).copyTo(out, 65536)
                            }
                            out.flush()
                        }
                    }
                }
            }
        }
    }

    private fun streamWithRange(
        out: BufferedOutputStream,
        fis: FileInputStream,
        totalLen: Long,
        mimeType: String,
        rangeHeader: String?,
        headOnly: Boolean,
    ) {
        var start = 0L
        var end = (totalLen - 1L).coerceAtLeast(0L)
        var partial = false

        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=", ignoreCase = true)) {
            val spec = rangeHeader.substringAfter("=", "").substringBefore(",").trim()
            val dash = spec.indexOf('-')
            if (dash >= 0) {
                val sPart = spec.substring(0, dash).trim()
                val ePart = spec.substring(dash + 1).trim()
                val parsedStart = sPart.toLongOrNull()
                val parsedEnd = ePart.toLongOrNull()
                if (parsedStart != null) {
                    start = parsedStart.coerceIn(0L, (totalLen - 1L).coerceAtLeast(0L))
                    if (parsedEnd != null) {
                        end = parsedEnd.coerceIn(start, (totalLen - 1L).coerceAtLeast(0L))
                    }
                    partial = true
                } else if (parsedEnd != null && parsedEnd > 0L) {
                    start = (totalLen - parsedEnd).coerceAtLeast(0L)
                    partial = true
                }
            }
        }

        val contentLen = (end - start + 1L).coerceAtLeast(0L)
        val headers = buildString {
            if (partial) {
                append("HTTP/1.1 206 Partial Content\r\n")
                append("Content-Range: bytes $start-$end/$totalLen\r\n")
            } else {
                append("HTTP/1.1 200 OK\r\n")
            }
            append("Content-Type: $mimeType\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: $contentLen\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray(Charsets.US_ASCII))
        if (!headOnly && contentLen > 0L) {
            if (start > 0L) {
                fis.channel.position(start)
            }
            val buf = ByteArray(65536)
            var remaining = contentLen
            while (remaining > 0L) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val read = fis.read(buf, 0, toRead)
                if (read <= 0) break
                out.write(buf, 0, read)
                remaining -= read
            }
        }
        out.flush()
    }

    private fun writeSimple(out: BufferedOutputStream, code: Int, msg: String) {
        val resp = "HTTP/1.1 $code $msg\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        out.write(resp.toByteArray(Charsets.US_ASCII))
        out.flush()
    }

    private fun guessMime(uri: String): String {
        val lower = uri.lowercase()
        return when {
            lower.endsWith(".flac") -> "audio/flac"
            lower.endsWith(".m4a") || lower.endsWith(".mp4") -> "audio/mp4"
            lower.endsWith(".mp3") -> "audio/mpeg"
            lower.endsWith(".opus") || lower.endsWith(".ogg") -> "audio/ogg"
            lower.endsWith(".webm") -> "audio/webm"
            lower.endsWith(".wav") -> "audio/wav"
            lower.endsWith(".aac") -> "audio/aac"
            else -> "audio/mpeg"
        }
    }

    private fun findLanIpv4(): String? = runCatching {
        val ifaces = NetworkInterface.getNetworkInterfaces()?.let { java.util.Collections.list(it) }.orEmpty()
        val candidates = mutableListOf<String>()
        for (iface in ifaces) {
            if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
            for (addr in java.util.Collections.list(iface.inetAddresses)) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val host = addr.hostAddress ?: continue
                    if (host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("172.")) {
                        candidates.add(host)
                    }
                }
            }
        }
        candidates.firstOrNull { it.startsWith("192.168.") } ?: candidates.firstOrNull()
    }.getOrNull()
}
