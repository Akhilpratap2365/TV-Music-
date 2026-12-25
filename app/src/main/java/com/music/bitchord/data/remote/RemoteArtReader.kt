package com.music.bitchord.data.remote

import com.music.bitchord.data.Http
import com.music.bitchord.data.smb.SmbClient
import com.music.bitchord.data.smb.SmbConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import java.util.concurrent.atomic.AtomicReference

/**
 * [EmbeddedArt.Reader] backends, one per remote protocol. Both stay dumb
 * byte fetchers — all format knowledge lives in [EmbeddedArt].
 */
object RemoteArtReader {

    /**
     * Distinguishes confirmed-absent embedded artwork from transient I/O,
     * auth, timeout, or offline failures so callers never cache network errors.
     */
    sealed interface PictureResult {
        data class Found(val picture: EmbeddedArt.Picture) : PictureResult
        data object Absent : PictureResult
        data object Failed : PictureResult
    }

    private interface RangeStatusReader : EmbeddedArt.Reader {
        val sawUnsupportedRangeSeek: Boolean
    }

    /**
     * Reads [url] over HTTP byte ranges through the shared client, so the
     * server's auth interceptor applies exactly as it does for playback.
     * Servers that ignore Range answer 200 with the whole file; the read is
     * sliced down rather than failing, because a cover at the front is still
     * reachable that way.
     */
    fun http(url: String): EmbeddedArt.Reader = object : RangeStatusReader {
        private var knownSize: Long = Long.MAX_VALUE
        private val activeCall = AtomicReference<Call?>(null)
        override var sawUnsupportedRangeSeek: Boolean = false
            private set
        override val size: Long get() = knownSize

        override fun read(offset: Long, length: Int): ByteArray {
            if (length <= 0 || offset < 0) return ByteArray(0)
            val request = Request.Builder()
                .url(url)
                .header("Range", "bytes=$offset-${offset + length - 1}")
                .get()
                .build()
            val call = Http.client.newCall(request)
            activeCall.set(call)
            try {
                call.execute().use { response ->
                    if (response.code != 206 && response.code != 200) {
                        throw java.io.IOException("Range read failed with ${response.code}")
                    }
                    if (response.code == 206) {
                        response.header("Content-Range")
                            ?.substringAfter('/', "")
                            ?.trim()
                            ?.toLongOrNull()
                            ?.takeIf { it > 0L }
                            ?.let { knownSize = it }
                    } else if (response.code == 200) {
                        response.body?.contentLength()?.takeIf { it > 0L }?.let { knownSize = it }
                    }
                    if (response.code == 200 && offset > 0) {
                        // No range support: only the front is usable; mark so callers don't cache Absent.
                        sawUnsupportedRangeSeek = true
                        call.cancel()
                        return ByteArray(0)
                    }
                    val body = response.body ?: return ByteArray(0)
                    // Bounded either way: a 200 answer carries the whole file,
                    // and only the requested window is ever kept.
                    val buffer = okio.Buffer()
                    var remaining = length.toLong()
                    body.source().use { source ->
                        while (remaining > 0) {
                            val read = source.read(buffer, remaining)
                            if (read == -1L) break
                            remaining -= read
                        }
                    }
                    if (response.code == 200 && remaining == 0L) {
                        call.cancel()
                    }
                    return buffer.readByteArray()
                }
            } finally {
                activeCall.compareAndSet(call, null)
            }
        }

        override fun close() {
            activeCall.getAndSet(null)?.cancel()
        }
    }

    /**
     * Reads an `smb://` URL through the pooled session. The handle opens on
     * the first read and closes with the reader — one session, one handle
     * per extraction, never shared across threads.
     */
    fun smb(streamUrl: String): EmbeddedArt.Reader = object : EmbeddedArt.Reader {
        private var knownSize: Long = Long.MAX_VALUE
        override val size: Long get() = knownSize

        private var file: com.hierynomus.smbj.share.File? = null
        private var path: String? = null

        private fun handle(): com.hierynomus.smbj.share.File {
            file?.let { return it }
            val share = com.music.bitchord.data.smb.SmbAuth.share
            val resolved = SmbConfig.relativePath(streamUrl, share)
                ?: throw java.io.IOException("Not an SMB file: $streamUrl")
            path = resolved
            val opened = SmbClient.openFile(resolved)
            runCatching { opened.fileInformation.standardInformation.endOfFile }
                .getOrNull()
                ?.takeIf { it > 0L }
                ?.let { knownSize = it }
            file = opened
            return opened
        }

        override fun read(offset: Long, length: Int): ByteArray {
            if (length <= 0 || offset < 0) return ByteArray(0)
            val handle = handle()
            val buf = ByteArray(length)
            var at = 0
            var pos = offset
            while (at < length) {
                val read = handle.read(buf, pos, at, length - at)
                if (read <= 0) break
                at += read
                pos += read
            }
            return if (at == length) buf else buf.copyOf(at)
        }

        override fun close() {
            runCatching { file?.close() }
            file = null
        }
    }

    /**
     * Extracts the embedded picture at [url], returning [PictureResult.Absent]
     * only when header bytes were actually read without any I/O error and no
     * embedded cover was found.
     */
    suspend fun fetchPicture(url: String, isSmb: Boolean): PictureResult =
        withContext(Dispatchers.IO) {
            val delegate = if (isSmb) smb(url) else http(url)
            var sawError = false
            var sawBytes = false
            val tracking = object : EmbeddedArt.Reader {
                override val size: Long get() = delegate.size
                override fun read(offset: Long, length: Int): ByteArray = try {
                    val bytes = delegate.read(offset, length)
                    if (bytes.isNotEmpty()) sawBytes = true
                    bytes
                } catch (t: Throwable) {
                    sawError = true
                    throw t
                }
                override fun close() = delegate.close()
            }
            val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
                if (cause != null) runCatching { delegate.close() }
            }
            try {
                val extracted = EmbeddedArt.extract(tracking)
                val rangeSeekSkipped = (delegate as? RangeStatusReader)?.sawUnsupportedRangeSeek == true
                when {
                    extracted != null -> PictureResult.Found(extracted)
                    sawError || !sawBytes || rangeSeekSkipped -> PictureResult.Failed
                    else -> PictureResult.Absent
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                PictureResult.Failed
            } finally {
                cancelHandle.dispose()
                runCatching { delegate.close() }
            }
        }

    /** Extracts the embedded picture at [url], or null when absent or unreachable. */
    suspend fun picture(url: String, isSmb: Boolean): EmbeddedArt.Picture? =
        (fetchPicture(url, isSmb) as? PictureResult.Found)?.picture
}
