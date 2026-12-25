package com.music.bitchord.data.smb

import com.music.bitchord.data.FastAudioTagReader
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.remote.RemoteArtwork
import com.music.bitchord.data.remote.RemoteTagMetadata
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * SMB library as [Song] rows, shaped like every other library in the app so
 * the same Songs / Artists / Albums view can draw it.
 *
 * Reads leading file headers (cached in [SmbTagCache] by id + size + mtime)
 * via [FastAudioTagReader] so embedded artist, album artist, album, track/disc
 * numbers, duration, genre, year, Hi-Res specs, and ReplayGain populate
 * accurately, with smart path/filename fallbacks when tags are absent.
 */
object SmbRepository {

    private const val TAG_READ_CONCURRENCY = 4
    private const val CACHE_CHECKPOINT_EVERY = 500

    private data class HeaderReadResult(
        val readSucceeded: Boolean,
        val tags: FastAudioTagReader.FastTags?,
    )

    fun isConfigured(): Boolean =
        SmbConfig.isConfigured(AppSettings.smbHost.value, AppSettings.smbShare.value)

    suspend fun getSongs(): List<Song> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext emptyList()
        val host = SmbAuth.host
        val share = SmbAuth.share
        val basePath = SmbAuth.basePath
        val listing = SmbClient.listLibrary().getOrThrow()
        val audio = listing.audio
        if (audio.isEmpty()) return@withContext emptyList()
        val artByDir = listing.images.groupBy(
            keySelector = { dirKey(it.path) },
            valueTransform = { streamUrl(host, share, it.path) },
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
                            val id = SmbConfig.idFor(host, share, entry.path)
                            val cached = SmbTagCache.get(id, entry.size, entry.lastModifiedMs)
                            val fastTags = cached ?: run {
                                val result = readFastTags(entry)
                                if (result.readSucceeded) {
                                    SmbTagCache.put(id, entry.size, entry.lastModifiedMs, result.tags)
                                    if (newlyCached.incrementAndGet() % CACHE_CHECKPOINT_EVERY == 0) {
                                        SmbTagCache.saveIfDirty()
                                    }
                                }
                                result.tags
                            }
                            val coverUrl = RemoteArtwork.pickForTrack(dirKey(entry.path), artByDir)
                            results[idx] = mergeSmbTags(
                                host = host,
                                share = share,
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
            SmbTagCache.saveIfDirty()
        }
    }

    suspend fun testConnection(
        host: String,
        share: String,
        basePath: String,
        username: String,
        password: String,
    ): Result<Unit> = SmbClient.testConnection(host, share, basePath, username, password)

    private fun readFastTags(entry: SmbClient.Entry): HeaderReadResult {
        val ext = entry.path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isBlank()) return HeaderReadResult(readSucceeded = true, tags = null)
        val headerResult = runCatching { SmbClient.readHeader(entry.path) }
        if (headerResult.isFailure) {
            return HeaderReadResult(readSucceeded = false, tags = null)
        }
        val header = headerResult.getOrNull() ?: ByteArray(0)
        if (header.isEmpty()) return HeaderReadResult(readSucceeded = true, tags = null)
        val parsed = runCatching {
            FastAudioTagReader.readStream(ByteArrayInputStream(header), ext, entry.size)
        }.getOrNull()
        return HeaderReadResult(readSucceeded = true, tags = parsed)
    }

    internal fun mergeSmbTags(
        host: String,
        share: String,
        basePath: String,
        entry: SmbClient.Entry,
        coverUrl: String?,
        fastTags: FastAudioTagReader.FastTags?,
    ): Song {
        val fullPath = entry.path
        val ext = fullPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val inferred = RemoteTagMetadata.inferPathMetadata(fullPath, basePath)
        val albumName = fastTags?.album?.trim()?.takeUnless {
            it.isEmpty() || it.equals("<unknown>", ignoreCase = true) || it.equals("null", ignoreCase = true)
        } ?: inferred.albumName
        return RemoteTagMetadata.mergeRemoteTags(
            baseSong = SmbConfig.songFor(host, share, fullPath, albumName = albumName),
            extension = ext,
            inferred = inferred,
            fileSizeBytes = entry.size,
            coverUrl = coverUrl,
            fastTags = fastTags,
            lastModifiedMs = entry.lastModifiedMs,
        )
    }

    private fun streamUrl(host: String, share: String, path: String): String =
        "smb://${SmbConfig.normalizeHost(host)}/${share.trim().trim('/')}/${path.trim('/')}"

    private fun dirKey(path: String): String =
        RemoteArtwork.normalizeDirKey(path.replace('\\', '/').trim('/').substringBeforeLast('/', ""))
}
