package com.music.bitchord.playback.audio

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.ReplayGainMode
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.log10

/**
 * Lock-free, audio-thread-safe store for per-track ReplayGain tags and pure
 * gain computation (Track / Album / Smart + Preamp + Peak Clipping Prevention).
 *
 * Read directly from [SessionDsp.loudnessGainFor] on ExoPlayer's audio thread:
 * performs only O(1) map reads and scalar math with zero allocations or I/O.
 */
object ReplayGainStore {

    enum class GainSource(val label: String) {
        TRACK_TAG("ReplayGain (Track)"),
        ALBUM_TAG("ReplayGain (Album)"),
        UNTAGGED_PREAMP("ReplayGain (Preamp)"),
    }

    data class GainResult(
        val gainDb: Float,
        val source: GainSource,
    )

    data class ReplayGainInfo(
        val trackGainDb: Float? = null,
        val albumGainDb: Float? = null,
        val trackPeak: Float? = null,
        val albumPeak: Float? = null,
    ) {
        val hasAnyGain: Boolean get() = trackGainDb != null || albumGainDb != null
    }

    /** Increments whenever library sync or per-track registration changes stored tags. */
    val revision = MutableStateFlow(0L)

    /** Increments only on full library snapshot replacement (clears negative hydration caches). */
    val libraryRevision = MutableStateFlow(0L)

    @Volatile
    private var entries: Map<String, ReplayGainInfo> = emptyMap()
    private val extraEntries = ConcurrentHashMap<String, ReplayGainInfo>()
    private val extraOrder = ConcurrentLinkedQueue<String>()
    private val albumContextByMediaId = ConcurrentHashMap<String, Boolean>()
    private val albumContextOrder = ConcurrentLinkedQueue<String>()
    private val directFileByMediaId = ConcurrentHashMap<String, Boolean>()
    private val localUriByMediaId = ConcurrentHashMap<String, String>()
    private val trackMetaOrder = ConcurrentLinkedQueue<String>()

    /** Replaces the indexed library ReplayGain snapshot atomically (safe for concurrent audio-thread readers). */
    fun syncFromLibrary(songs: List<Song>) {
        if (songs.isEmpty()) {
            val hadEntries = entries.isNotEmpty()
            entries = emptyMap()
            libraryRevision.update { it + 1L }
            if (hadEntries) revision.update { it + 1L }
            return
        }
        val map = HashMap<String, ReplayGainInfo>(songs.size)
        for (song in songs) {
            val info = infoFromSong(song) ?: continue
            map[song.videoId] = info
            song.localUri?.takeIf { it.isNotBlank() && it != song.videoId }?.let { map[it] = info }
        }
        val changed = entries != map
        entries = map
        libraryRevision.update { it + 1L }
        if (changed) revision.update { it + 1L }
    }

    /** Registers a single song opened outside the main library index. */
    fun register(song: Song) {
        val info = infoFromSong(song) ?: return
        register(song.videoId, song.localUri, info)
    }

    /** Registers parsed ReplayGain tags directly by media id and optional local URI. */
    fun register(mediaId: String, localUri: String?, info: ReplayGainInfo) {
        if (!info.hasAnyGain) return
        var changed = false
        if (mediaId.isNotBlank() && entries[mediaId] != info && extraEntries[mediaId] != info) {
            putBounded(extraEntries, extraOrder, mediaId, info, MAX_EXTRA_ENTRIES)
            changed = true
        }
        val alt = localUri?.takeIf { it.isNotBlank() && it != mediaId }
        if (alt != null && entries[alt] != info && extraEntries[alt] != info) {
            putBounded(extraEntries, extraOrder, alt, info, MAX_EXTRA_ENTRIES)
            changed = true
        }
        if (changed) {
            revision.update { it + 1L }
        }
    }

    fun infoFor(mediaId: String): ReplayGainInfo? = entries[mediaId] ?: extraEntries[mediaId]

    fun infoFor(mediaId: String, localUri: String?): ReplayGainInfo? =
        infoFor(mediaId) ?: localUri?.takeIf { it.isNotBlank() }?.let(::infoFor)

    /** Records per-track album-context flag so gapless and crossfade transitions never shift the other player's gain. */
    fun setAlbumContext(mediaId: String?, isAlbum: Boolean) {
        val id = mediaId?.takeIf { it.isNotBlank() } ?: return
        putBounded(albumContextByMediaId, albumContextOrder, id, isAlbum, MAX_META_ENTRIES)
    }

    fun isAlbumContextFor(mediaId: String): Boolean = albumContextByMediaId[mediaId] == true

    /**
     * Records direct-file playback status and fallback local URI for [mediaId]
     * so audio-thread gain lookups stay O(1) and allocation-free.
     */
    fun setTrackMeta(mediaId: String?, isDirectFile: Boolean, localUri: String?) {
        val id = mediaId?.takeIf { it.isNotBlank() } ?: return
        val existing = directFileByMediaId.put(id, isDirectFile)
        val cleanUri = localUri?.takeIf { it.isNotBlank() && it != id }
        if (cleanUri != null) {
            localUriByMediaId[id] = cleanUri
        } else {
            localUriByMediaId.remove(id)
        }
        if (existing == null) {
            trackMetaOrder.offer(id)
            while (directFileByMediaId.size > MAX_META_ENTRIES) {
                val oldest = trackMetaOrder.poll() ?: break
                if (oldest != id) {
                    directFileByMediaId.remove(oldest)
                    localUriByMediaId.remove(oldest)
                }
            }
        }
    }

    private fun <V : Any> putBounded(
        map: ConcurrentHashMap<String, V>,
        order: ConcurrentLinkedQueue<String>,
        key: String,
        value: V,
        maxSize: Int,
    ) {
        val previous = map.put(key, value)
        if (previous == null) {
            order.offer(key)
            while (map.size > maxSize) {
                val oldest = order.poll() ?: break
                if (oldest != key) map.remove(oldest)
            }
        }
    }

    fun isDirectFileFor(mediaId: String): Boolean = directFileByMediaId[mediaId] == true

    fun localUriFor(mediaId: String): String? = localUriByMediaId[mediaId]

    internal fun infoFromSong(song: Song): ReplayGainInfo? {
        if (song.localReplayGainTrackDb == null && song.localReplayGainAlbumDb == null) return null
        return ReplayGainInfo(
            trackGainDb = song.localReplayGainTrackDb,
            albumGainDb = song.localReplayGainAlbumDb,
            trackPeak = song.localReplayGainTrackPeak,
            albumPeak = song.localReplayGainAlbumPeak,
        )
    }

    /**
     * Zero-allocation scalar gain computation for the audio thread.
     * Matches [evaluateGain] exactly without allocating a [GainResult].
     */
    fun computeGainDb(
        info: ReplayGainInfo?,
        mode: ReplayGainMode,
        isAlbumContext: Boolean,
        preampDb: Float,
        preventClipping: Boolean,
        isDirectFile: Boolean = false,
    ): Float? {
        if (mode == ReplayGainMode.OFF) return null
        val clampedPreamp = preampDb.coerceIn(MIN_PREAMP_DB, MAX_PREAMP_DB)
        val useAlbum = when (mode) {
            ReplayGainMode.OFF -> return null
            ReplayGainMode.TRACK -> false
            ReplayGainMode.ALBUM -> true
            ReplayGainMode.SMART -> isAlbumContext
        }
        val baseGain = if (info != null) {
            if (useAlbum) info.albumGainDb ?: info.trackGainDb else info.trackGainDb ?: info.albumGainDb
        } else {
            null
        }
        if (baseGain == null) {
            if (!isDirectFile || clampedPreamp == 0f) return null
            return clampedPreamp.coerceIn(MIN_TOTAL_GAIN_DB, MAX_TOTAL_GAIN_DB)
        }
        val peak = if (useAlbum) {
            if (info?.albumGainDb != null) info.albumPeak ?: info.trackPeak else info?.trackPeak ?: info?.albumPeak
        } else {
            if (info?.trackGainDb != null) info.trackPeak ?: info.albumPeak else info?.albumPeak ?: info?.trackPeak
        }
        var gainDb = baseGain + clampedPreamp
        if (preventClipping && peak != null && peak.isFinite() && peak > 0f) {
            val maxSafeGainDb = (20.0 * log10(1.0 / peak.toDouble())).toFloat()
            if (gainDb > maxSafeGainDb) {
                gainDb = maxSafeGainDb
            }
        }
        return gainDb.coerceIn(MIN_TOTAL_GAIN_DB, MAX_TOTAL_GAIN_DB)
    }

    /**
     * Evaluates effective ReplayGain adjustment and its source for [info] under the active user settings.
     * Used on the main thread for telemetry/UI; audio-thread callers use [computeGainDb].
     */
    fun evaluateGain(
        info: ReplayGainInfo?,
        mode: ReplayGainMode,
        isAlbumContext: Boolean,
        preampDb: Float,
        preventClipping: Boolean,
        isDirectFile: Boolean = false,
    ): GainResult? {
        val gainDb = computeGainDb(info, mode, isAlbumContext, preampDb, preventClipping, isDirectFile)
            ?: return null
        val useAlbum = when (mode) {
            ReplayGainMode.OFF -> return null
            ReplayGainMode.TRACK -> false
            ReplayGainMode.ALBUM -> true
            ReplayGainMode.SMART -> isAlbumContext
        }
        val hasTag = info != null && (info.trackGainDb != null || info.albumGainDb != null)
        val source = when {
            !hasTag -> GainSource.UNTAGGED_PREAMP
            (useAlbum && info?.albumGainDb != null) || (!useAlbum && info?.trackGainDb == null && info?.albumGainDb != null) ->
                GainSource.ALBUM_TAG
            else -> GainSource.TRACK_TAG
        }
        return GainResult(gainDb = gainDb, source = source)
    }

    private const val MAX_EXTRA_ENTRIES = 1024
    private const val MAX_META_ENTRIES = 1024

    const val MIN_PREAMP_DB = -6f
    const val MAX_PREAMP_DB = 6f
    const val MIN_TOTAL_GAIN_DB = -20f
    const val MAX_TOTAL_GAIN_DB = 12f
}
