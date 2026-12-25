package com.music.bitchord.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.SourceFetchResult
import com.music.bitchord.data.remote.EmbeddedArt
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.Locale
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import okio.buffer
import okio.source

/**
 * Thumbnail disk-cache store and 3-tier embedded/sidecar artwork decoder used
 * by [LocalArtwork.Factory] and background thumbnail pre-warming.
 */
internal object LocalArtworkDecoder {
    private const val MAX_BYTES = 16 * 1024 * 1024
    private const val THUMB_PX = 256
    private const val FULL_MEDIASTORE_PX = 1200
    private const val THUMB_CACHE_BYTES = 256L * 1024 * 1024

    @Volatile private var sharedDiskCache: DiskCache? = null
    private val cacheLock = Any()

    fun thumbnailCache(context: Context): DiskCache {
        sharedDiskCache?.let { return it }
        return synchronized(cacheLock) {
            sharedDiskCache ?: DiskCache.Builder()
                .directory(File(context.applicationContext.cacheDir, LocalArtwork.THUMB_CACHE_DIR).toOkioPath())
                .maxSizeBytes(THUMB_CACHE_BYTES)
                .build()
                .also { sharedDiskCache = it }
        }
    }

    fun removeFromDiskCache(context: Context, urls: Set<String>) {
        runCatching {
            val disk = thumbnailCache(context)
            for (u in urls) {
                disk.remove(u)
                disk.remove("$u#thumb")
                disk.remove("$u#full")
            }
        }
    }

    fun clearDiskCache(context: Context) {
        synchronized(cacheLock) {
            runCatching { sharedDiskCache?.clear() }
            sharedDiskCache = null
            runCatching { File(context.cacheDir, LocalArtwork.THUMB_CACHE_DIR).deleteRecursively() }
        }
    }

    fun thumbnailIsMissing(cache: DiskCache, url: String): Boolean =
        runCatching { cache.openSnapshot(url)?.use { false } ?: true }.getOrDefault(false)

    fun cachedThumbnail(cache: DiskCache, url: String): SourceFetchResult? =
        runCatching { cache.openSnapshot(url) }.getOrNull()?.let { snapshot ->
            SourceFetchResult(
                source = ImageSource(
                    file = snapshot.data,
                    fileSystem = cache.fileSystem,
                    diskCacheKey = url,
                    closeable = snapshot,
                ),
                mimeType = null,
                dataSource = DataSource.DISK,
            )
        }

    fun saveThumbnail(cache: DiskCache, url: String, bytes: ByteArray): Boolean = synchronized(cacheLock) {
        if (cache !== sharedDiskCache) return@synchronized false
        runCatching {
            val editor = cache.openEditor(url) ?: return@runCatching !thumbnailIsMissing(cache, url)
            try {
                cache.fileSystem.write(editor.metadata) {}
                cache.fileSystem.write(editor.data) { write(bytes) }
                editor.commit()
                true
            } catch (error: Exception) {
                editor.abort()
                throw error
            }
        }.getOrDefault(false)
    }

    internal fun isAbsentArtworkFailure(error: Throwable?): Boolean =
        error is java.io.FileNotFoundException

    fun decodeArtwork(context: Context, url: String, thumbnails: DiskCache?): ByteArray? {
        if (LocalArtworkNegativeCache.knownMissing(context, url)) return null
        var confirmedAbsent = true
        val sources = url.removePrefix(LocalArtwork.PREFIX).split('|').drop(1)
        val fullRes = thumbnails == null
        for (encoded in sources) {
            val source = Uri.decode(encoded)
            val result = runCatching { read(context, source, fullRes = fullRes) }
            val bytes = result.getOrNull()
            if (result.isFailure && !isAbsentArtworkFailure(result.exceptionOrNull())) {
                confirmedAbsent = false
            }
            if (bytes != null) {
                confirmedAbsent = false
                decodeCover(bytes, thumbnails != null)?.let { return it }
            }
        }
        if (confirmedAbsent && sources.isNotEmpty()) {
            LocalArtworkNegativeCache.record(context, url)
        }
        return null
    }

    fun readArtwork(context: Context, url: String, thumbnails: DiskCache? = null): SourceFetchResult {
        val bytes = decodeArtwork(context, url, thumbnails) ?: error("No readable local cover")
        if (thumbnails != null) saveThumbnail(thumbnails, url, bytes)
        return SourceFetchResult(
            source = ImageSource(bytes.inputStream().source().buffer(), FileSystem.SYSTEM),
            mimeType = null,
            dataSource = DataSource.DISK,
        )
    }

    private fun decodeCover(bytes: ByteArray, thumbnail: Boolean): ByteArray? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else if (!thumbnail) {
            // Bounds verified; let Coil decode the full-resolution image once directly.
            bytes
        } else {
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            val sample = Integer.highestOneBit((longest / THUMB_PX).coerceAtLeast(1))
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                inSampleSize = sample
                // Opaque JPEG thumbnails need half the decode memory with RGB_565.
                if (bounds.outMimeType == "image/jpeg") {
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
            })
            if (bitmap == null) {
                null
            } else {
                var resized: Bitmap? = null
                try {
                    val ratio = (THUMB_PX.toFloat() / maxOf(bitmap.width, bitmap.height)).coerceAtMost(1f)
                    val target = if (ratio == 1f) bitmap else Bitmap.createScaledBitmap(
                        bitmap, (bitmap.width * ratio).toInt().coerceAtLeast(1),
                        (bitmap.height * ratio).toInt().coerceAtLeast(1), true,
                    ).also { resized = it }
                    val output = ByteArrayOutputStream()
                    val format = if (target.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    if (target.compress(format, 80, output)) output.toByteArray() else null
                } finally {
                    resized?.takeIf { it !== bitmap }?.recycle()
                    bitmap.recycle()
                }
            }
        }
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun read(context: Context, source: String, fullRes: Boolean = false): ByteArray? = when {
        source.startsWith("embedded:") -> {
            val raw = source.removePrefix("embedded:")
            val mediaUri = raw.substringBefore("|path:")
            val filePath = raw.substringAfter("|path:", "").takeIf { it.isNotBlank() }
            readEmbeddedPicture(context, mediaUri, filePath)
        }
        source.startsWith("mediastore:") -> {
            val mediaUri = source.removePrefix("mediastore:")
            readMediaStoreThumbnail(context, mediaUri, targetPx = if (fullRes) FULL_MEDIASTORE_PX else THUMB_PX)
        }
        source.startsWith("file:") -> {
            val file = File(source.removePrefix("file:"))
            if (!file.exists()) return null
            if (!file.isFile || !file.canRead()) throw java.io.IOException("Artwork file is unavailable")
            file.takeIf { it.length() in 1..MAX_BYTES.toLong() }?.readBytes()
        }
        else -> {
            val stream = try {
                context.contentResolver.openInputStream(Uri.parse(source))
            } catch (_: java.io.FileNotFoundException) {
                return null
            } ?: return null
            stream.use { opened ->
                opened.source().buffer().use { input ->
                    if (input.request(MAX_BYTES.toLong() + 1)) null else input.readByteArray()
                }
            }
        }
    }

    /**
     * 3-tier embedded picture extraction:
     * 1. [FastAudioTagReader] (pure-Kotlin FLAC/MP3 fast path, zero IPC)
     * 2. [EmbeddedArt.extract] over local [File] or [ContentResolver] `ParcelFileDescriptor`
     *    (covers M4A/ALAC/OGG/Opus/SAF/MediaStore content URIs without IPC)
     * 3. [MediaMetadataRetriever] (system fallback for WMA/WAV/APE/AIFF/exotic containers)
     *
     * Throws only if the underlying file/URI could not be opened by any tier so unmounted
     * media is never cached in `absent-covers.txt`.
     */
    private fun readEmbeddedPicture(context: Context, mediaUri: String, filePath: String?): ByteArray? {
        val resolvedFile = filePath?.let(::File)
            ?: mediaUri.takeIf { it.startsWith("file://") }?.let { Uri.parse(it).path?.let(::File) }
        var openedAny = false
        var lastError: Throwable? = null

        val ext = resolvedFile?.extension?.lowercase(Locale.ROOT)
        if (resolvedFile != null && (ext == "flac" || ext == "mp3") && resolvedFile.isFile && resolvedFile.canRead()) {
            val fastResult = runCatching {
                FastAudioTagReader.readEmbeddedPictureFile(resolvedFile, MAX_BYTES)
            }
            if (fastResult.isSuccess) {
                val fastPicture = fastResult.getOrNull()
                if (fastPicture != null && fastPicture.isNotEmpty()) return fastPicture
            } else {
                lastError = fastResult.exceptionOrNull()
            }
        }

        val embeddedResult = extractEmbeddedViaReader(context, mediaUri, resolvedFile)
        if (embeddedResult.isSuccess) {
            val (didRead, bytes) = embeddedResult.getOrThrow()
            if (didRead) openedAny = true
            if (bytes != null && bytes.isNotEmpty()) return bytes
        } else {
            lastError = embeddedResult.exceptionOrNull()
        }

        val retrieverResult = runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                try {
                    retriever.setDataSource(context, Uri.parse(mediaUri))
                } catch (uriError: Throwable) {
                    if (resolvedFile != null && resolvedFile.isFile && resolvedFile.canRead()) {
                        retriever.setDataSource(resolvedFile.path)
                    } else {
                        throw uriError
                    }
                }
                retriever.embeddedPicture?.takeIf { it.size <= MAX_BYTES }
            } finally {
                runCatching { retriever.release() }
            }
        }
        if (retrieverResult.isSuccess) {
            openedAny = true
            val retrieverPicture = retrieverResult.getOrNull()
            if (retrieverPicture != null && retrieverPicture.isNotEmpty()) return retrieverPicture
        } else {
            lastError = retrieverResult.exceptionOrNull()
        }

        if (!openedAny && lastError != null) throw lastError!!
        return null
    }

    private fun extractEmbeddedViaReader(
        context: Context,
        mediaUri: String,
        resolvedFile: File?,
    ): Result<Pair<Boolean, ByteArray?>> = runCatching {
        if (resolvedFile != null && resolvedFile.isFile && resolvedFile.canRead()) {
            RandomAccessFile(resolvedFile, "r").use { raf ->
                val fileSize = raf.length()
                var readError: Throwable? = null
                val reader = object : EmbeddedArt.Reader {
                    override val size: Long = fileSize
                    override fun read(offset: Long, length: Int): ByteArray {
                        if (length <= 0 || offset < 0 || offset >= fileSize) return ByteArray(0)
                        return try {
                            val count = minOf(length.toLong(), fileSize - offset).toInt()
                            val buf = ByteArray(count)
                            raf.seek(offset)
                            var at = 0
                            while (at < count) {
                                val n = raf.read(buf, at, count - at)
                                if (n <= 0) break
                                at += n
                            }
                            if (at == count) buf else buf.copyOf(at)
                        } catch (t: Throwable) {
                            readError = t
                            throw t
                        }
                    }
                }
                val extracted = EmbeddedArt.extract(reader)?.bytes?.takeIf { it.size <= MAX_BYTES }
                if (extracted == null && readError != null) throw readError!!
                return@runCatching true to extracted
            }
        }
        val pfd = context.contentResolver.openFileDescriptor(Uri.parse(mediaUri), "r") ?: return@runCatching (false to null)
        pfd.use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { fis ->
                val channel = fis.channel
                val fileSize = runCatching { channel.size() }.getOrDefault(-1L)
                if (fileSize <= 0L) return@runCatching (false to null)
                var readError: Throwable? = null
                val reader = object : EmbeddedArt.Reader {
                    override val size: Long = fileSize
                    override fun read(offset: Long, length: Int): ByteArray {
                        if (length <= 0 || offset < 0 || offset >= fileSize) return ByteArray(0)
                        return try {
                            val count = minOf(length.toLong(), fileSize - offset).toInt()
                            val buf = ByteBuffer.allocate(count)
                            var pos = offset
                            while (buf.hasRemaining()) {
                                val n = channel.read(buf, pos)
                                if (n <= 0) break
                                pos += n
                            }
                            val readBytes = buf.position()
                            if (readBytes == count) buf.array() else buf.array().copyOf(readBytes)
                        } catch (t: Throwable) {
                            readError = t
                            throw t
                        }
                    }
                }
                val extracted = EmbeddedArt.extract(reader)?.bytes?.takeIf { it.size <= MAX_BYTES }
                if (extracted == null && readError != null) throw readError!!
                true to extracted
            }
        }
    }

    private fun readMediaStoreThumbnail(context: Context, mediaUri: String, targetPx: Int = THUMB_PX): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val bitmap = try {
            context.contentResolver.loadThumbnail(Uri.parse(mediaUri), Size(targetPx, targetPx), null)
        } catch (_: Throwable) {
            return null
        }
        return try {
            val out = ByteArrayOutputStream()
            val format = if (bitmap.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            if (bitmap.compress(format, 85, out)) out.toByteArray() else null
        } finally {
            bitmap.recycle()
        }
    }
}
