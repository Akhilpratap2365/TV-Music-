package com.music.bitchord.data.remote

import android.content.Context
import com.music.bitchord.data.FastAudioTagReader
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File

/**
 * Shared persistent bounded-LRU disk cache for remote audio header tags
 * (SMB & WebDAV), validated by `(size, lastModifiedMs, etag, FastAudioTagReader.SCHEMA_VERSION)`.
 *
 * Uses streaming JSON (`encodeToStream` / `decodeFromStream`) with atomic
 * `.tmp` -> `renameTo` commits and stays safe when [init] has not been called
 * (e.g. JVM unit tests).
 */
internal class RemoteTagCache(private val cacheFileName: String) {

    companion object {
        private const val MAX_ENTRIES = 20_000
    }

    @Serializable
    internal data class CachedEntry(
        val size: Long,
        val lastModifiedMs: Long,
        val schemaVersion: Int = 0,
        val etag: String? = null,
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val albumArtist: String? = null,
        val durationMs: Long? = null,
        val trackNumber: Int? = null,
        val discNumber: Int? = null,
        val sampleRateHz: Int? = null,
        val bitsPerSample: Int? = null,
        val channels: Int? = null,
        val genre: String? = null,
        val year: Int? = null,
        val replayGainTrackDb: Float? = null,
        val replayGainAlbumDb: Float? = null,
        val replayGainTrackPeak: Float? = null,
        val replayGainAlbumPeak: Float? = null,
        val codec: String? = null,
        val isLossless: Boolean? = null,
    ) {
        fun toFastTags(): FastAudioTagReader.FastTags = FastAudioTagReader.FastTags(
            title = title,
            artist = artist,
            album = album,
            albumArtist = albumArtist,
            durationMs = durationMs,
            trackNumber = trackNumber,
            discNumber = discNumber,
            sampleRateHz = sampleRateHz,
            bitsPerSample = bitsPerSample,
            channels = channels,
            genre = genre,
            year = year,
            replayGainTrackDb = replayGainTrackDb,
            replayGainAlbumDb = replayGainAlbumDb,
            replayGainTrackPeak = replayGainTrackPeak,
            replayGainAlbumPeak = replayGainAlbumPeak,
            codec = codec,
            isLossless = isLossless,
        )
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }
    private val mapSerializer = MapSerializer(String.serializer(), CachedEntry.serializer())

    private val lock = Any()
    private val writeLock = Any()
    @Volatile private var cacheFile: File? = null
    private var loaded = false
    private var dirty = false
    private var saving = false
    private val entries = LinkedHashMap<String, CachedEntry>(64, 0.75f, true)

    fun init(context: Context) {
        synchronized(lock) {
            cacheFile = File(context.cacheDir, cacheFileName)
        }
    }

    internal fun resetForTest(file: File?) {
        synchronized(lock) {
            entries.clear()
            loaded = false
            dirty = false
            saving = false
            cacheFile = file
        }
    }

    /**
     * Releases the in-memory tag map under memory pressure when all entries are
     * already persisted on disk and no save is in flight; reloads lazily on next access.
     */
    fun trimMemory() {
        synchronized(lock) {
            if (!dirty && !saving && entries.isNotEmpty()) {
                entries.clear()
                loaded = false
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun ensureLoadedLocked() {
        if (loaded) return
        val file = cacheFile ?: return
        loaded = true
        if (!file.isFile) return
        val parsed = runCatching {
            BufferedInputStream(file.inputStream()).use { stream ->
                json.decodeFromStream(mapSerializer, stream)
            }
        }.getOrNull() ?: return
        entries.clear()
        for ((k, v) in parsed) {
            if (entries.size >= MAX_ENTRIES) break
            entries[k] = v
        }
    }

    /**
     * Returns cached [FastAudioTagReader.FastTags] if [id] matches [size],
     * [lastModifiedMs], [etag], and [FastAudioTagReader.SCHEMA_VERSION], or `null` on miss.
     */
    fun get(
        id: String,
        size: Long,
        lastModifiedMs: Long,
        etag: String? = null,
    ): FastAudioTagReader.FastTags? =
        synchronized(lock) {
            ensureLoadedLocked()
            val hit = entries[id] ?: return@synchronized null
            if (hit.size != size ||
                hit.lastModifiedMs != lastModifiedMs ||
                hit.etag != etag ||
                hit.schemaVersion != FastAudioTagReader.SCHEMA_VERSION
            ) {
                return@synchronized null
            }
            hit.toFastTags()
        }

    fun put(
        id: String,
        size: Long,
        lastModifiedMs: Long,
        tags: FastAudioTagReader.FastTags?,
        etag: String? = null,
    ) {
        synchronized(lock) {
            ensureLoadedLocked()
            val entry = CachedEntry(
                size = size,
                lastModifiedMs = lastModifiedMs,
                schemaVersion = FastAudioTagReader.SCHEMA_VERSION,
                etag = etag,
                title = tags?.title,
                artist = tags?.artist,
                album = tags?.album,
                albumArtist = tags?.albumArtist,
                durationMs = tags?.durationMs,
                trackNumber = tags?.trackNumber,
                discNumber = tags?.discNumber,
                sampleRateHz = tags?.sampleRateHz,
                bitsPerSample = tags?.bitsPerSample,
                channels = tags?.channels,
                genre = tags?.genre,
                year = tags?.year,
                replayGainTrackDb = tags?.replayGainTrackDb,
                replayGainAlbumDb = tags?.replayGainAlbumDb,
                replayGainTrackPeak = tags?.replayGainTrackPeak,
                replayGainAlbumPeak = tags?.replayGainAlbumPeak,
                codec = tags?.codec,
                isLossless = tags?.isLossless,
            )
            entries[id] = entry
            val iter = entries.entries.iterator()
            while (entries.size > MAX_ENTRIES && iter.hasNext()) {
                iter.next()
                iter.remove()
            }
            dirty = true
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun saveIfDirty() {
        synchronized(writeLock) {
            val file: File
            val snapshot: Map<String, CachedEntry>
            synchronized(lock) {
                if (!dirty) return
                file = cacheFile ?: return
                snapshot = LinkedHashMap(entries)
                dirty = false
                saving = true
            }
            var written = false
            try {
                written = runCatching {
                    file.parentFile?.mkdirs()
                    val tmp = File(file.parentFile, "${file.name}.tmp")
                    BufferedOutputStream(tmp.outputStream()).use { stream ->
                        json.encodeToStream(mapSerializer, snapshot, stream)
                    }
                    if (!tmp.renameTo(file)) {
                        BufferedOutputStream(file.outputStream()).use { stream ->
                            json.encodeToStream(mapSerializer, snapshot, stream)
                        }
                        tmp.delete()
                    }
                }.isSuccess
            } finally {
                synchronized(lock) {
                    saving = false
                    if (!written) dirty = true
                }
            }
        }
    }
}
