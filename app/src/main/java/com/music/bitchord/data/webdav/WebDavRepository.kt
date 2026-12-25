package com.music.bitchord.data.webdav

import com.music.bitchord.data.FastAudioTagReader
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.remote.RemoteArtwork
import com.music.bitchord.data.remote.RemoteTagMetadata
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * WebDAV library as [Song] rows, shaped like the on-device and SMB libraries
 * so the same Songs / Artists / Albums view can draw it.
 *
 * Reads leading file headers via bounded HTTP `Range` requests (cached in
 * [WebDavTagCache] by `webdav:<url>` + size + lastModifiedMs + etag) and parses
 * them with [FastAudioTagReader], falling back to path/filename metadata when
 * embedded tags are absent or unreadable.
 */
object WebDavRepository {

    private const val TAG_READ_CONCURRENCY = 4
    private const val CACHE_CHECKPOINT_EVERY = 500

    private data class HeaderReadResult(
        val readSucceeded: Boolean,
        val tags: FastAudioTagReader.FastTags?,
    )

    fun isConfigured(): Boolean =
        WebDavConfig.isConfigured(AppSettings.webdavUrl.value)

    suspend fun getSongs(): List<Song> {
        val url = AppSettings.webdavUrl.value
        if (!WebDavConfig.isConfigured(url)) return emptyList()
        return getSongsFrom(
            baseUrl = url,
            username = AppSettings.webdavUsername.value,
            password = AppSettings.webdavPassword.value,
        )
    }

    internal suspend fun getSongsFrom(
        baseUrl: String,
        username: String,
        password: String,
    ): List<Song> = withContext(Dispatchers.IO) {
        if (!WebDavConfig.isConfigured(baseUrl)) return@withContext emptyList()
        val normalizedBase = WebDavConfig.normalizeUrl(baseUrl)
        val listing = WebDavClient.listLibrary(
            baseUrl = normalizedBase,
            username = username,
            password = password,
        ).getOrThrow()
        val audio = listing.audio
        if (audio.isEmpty()) return@withContext emptyList()
        val basePath = decodedPathOf(normalizedBase)
        val artByDir = listing.images.groupBy(
            keySelector = { dirKey(it.url) },
            valueTransform = { it.url },
        )
        val results = arrayOfNulls<Song>(audio.size)
        val nextIndex = AtomicInteger(0)
        val newlyCached = AtomicInteger(0)
        val workerCount = minOf(TAG_READ_CONCURRENCY, audio.size)
        try {
            coroutineScope {
                repeat(workerCount) {
                    launch {
                        while (true) {
                            ensureActive()
                            val idx = nextIndex.getAndIncrement()
                            if (idx >= audio.size) break
                            val entry = audio[idx]
                            val id = WebDavConfig.idFor(entry.url)
                            val cacheable = entry.sizeBytes >= 0L || entry.lastModifiedMs > 0L || entry.etag != null
                            val cached = if (cacheable) {
                                WebDavTagCache.get(
                                    id = id,
                                    size = entry.sizeBytes,
                                    lastModifiedMs = entry.lastModifiedMs,
                                    etag = entry.etag,
                                )
                            } else {
                                null
                            }
                            val fastTags = cached ?: run {
                                val result = readFastTags(entry, username, password)
                                if (cacheable && result.readSucceeded) {
                                    WebDavTagCache.put(
                                        id = id,
                                        size = entry.sizeBytes,
                                        lastModifiedMs = entry.lastModifiedMs,
                                        tags = result.tags,
                                        etag = entry.etag,
                                    )
                                    if (newlyCached.incrementAndGet() % CACHE_CHECKPOINT_EVERY == 0) {
                                        WebDavTagCache.saveIfDirty()
                                    }
                                }
                                result.tags
                            }
                            val coverUrl = RemoteArtwork.pickForTrack(dirKey(entry.url), artByDir)
                            results[idx] = mergeWebDavTags(
                                basePath = basePath,
                                entry = entry,
                                coverUrl = coverUrl,
                                fastTags = fastTags,
                            )
                        }
                    }
                }
            }
            results.filterNotNull()
        } finally {
            WebDavTagCache.saveIfDirty()
        }
    }

    suspend fun testConnection(
        url: String,
        username: String,
        password: String,
    ): Result<Unit> = WebDavClient.testConnection(url, username, password)

    private suspend fun readFastTags(
        entry: WebDavClient.Entry,
        username: String,
        password: String,
    ): HeaderReadResult {
        val name = entry.displayName.ifBlank { entry.url }
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isBlank()) return HeaderReadResult(readSucceeded = true, tags = null)
        val header = try {
            WebDavClient.readHeader(entry.url, username, password)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return HeaderReadResult(readSucceeded = false, tags = null)
        }
        if (header.isEmpty()) {
            // Only treat an empty body as a cacheable read when the file itself is 0 bytes.
            val emptyFile = entry.sizeBytes == 0L
            return HeaderReadResult(readSucceeded = emptyFile, tags = null)
        }
        val expectedMinBytes = if (entry.sizeBytes > 0L) {
            minOf(WebDavClient.DEFAULT_HEADER_BYTES.toLong(), entry.sizeBytes)
        } else {
            0L
        }
        val truncated = expectedMinBytes > 0L && header.size.toLong() < expectedMinBytes
        val parsed = runCatching {
            FastAudioTagReader.readStream(
                ByteArrayInputStream(header),
                ext,
                entry.sizeBytes.coerceAtLeast(0L),
            )
        }.getOrNull()
        return HeaderReadResult(readSucceeded = !truncated, tags = parsed)
    }

    internal fun mergeWebDavTags(
        basePath: String,
        entry: WebDavClient.Entry,
        coverUrl: String?,
        fastTags: FastAudioTagReader.FastTags?,
    ): Song {
        val decodedPath = decodedPathOf(entry.url)
        val name = entry.displayName.ifBlank { decodedPath.substringAfterLast('/') }
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val inferredPath = if (decodedPath.isNotBlank()) decodedPath else name
        val inferred = RemoteTagMetadata.inferPathMetadata(inferredPath, basePath)
        val albumName = fastTags?.album?.trim()?.takeUnless {
            it.isEmpty() || it.equals("<unknown>", ignoreCase = true) || it.equals("null", ignoreCase = true)
        } ?: inferred.albumName ?: parentFolderName(entry.url)
        return RemoteTagMetadata.mergeRemoteTags(
            baseSong = WebDavConfig.songFor(entry.url, albumName = albumName),
            extension = ext,
            inferred = inferred.copy(albumName = albumName),
            fileSizeBytes = entry.sizeBytes,
            coverUrl = coverUrl,
            fastTags = fastTags,
            lastModifiedMs = entry.lastModifiedMs,
        )
    }

    fun WebDavClient.Entry.toSong(artworkUrl: String? = null): Song =
        mergeWebDavTags(basePath = "", entry = this, coverUrl = artworkUrl, fastTags = null)

    /**
     * The cover for a track: a picture filed beside it. Embedded pictures
     * inside the audio itself are extracted lazily via [RemoteArtworkStore].
     */
    fun artworkFor(fileUrl: String, siblings: List<WebDavClient.Entry>): String? =
        RemoteArtwork.pick(siblings.map { it.url })

    private fun dirKey(fileUrl: String): String = RemoteArtwork.normalizeDirKey(
        runCatching {
            val uri = URI(fileUrl)
            "${uri.host.orEmpty()}${uri.path.orEmpty().trimEnd('/').substringBeforeLast('/', "")}"
        }.getOrDefault(fileUrl.substringBeforeLast('/')),
    )

    private fun decodedPathOf(url: String): String = runCatching {
        val rawPath = URI(url).rawPath.orEmpty().trim('/')
        URLDecoder.decode(rawPath.replace("+", "%2B"), "UTF-8")
    }.getOrDefault("")

    internal fun parentFolderName(fileUrl: String): String? = runCatching {
        val path = URI(fileUrl).path.orEmpty().trimEnd('/')
        val parent = path.substringBeforeLast('/', "").substringAfterLast('/').trim()
        URLDecoder.decode(parent, "UTF-8").takeIf { it.isNotBlank() }
    }.getOrNull()
}
