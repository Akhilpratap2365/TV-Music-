package com.music.bitchord.playback.audio

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.data.AudioFileFormats
import com.music.bitchord.data.FastAudioTagReader
import com.music.bitchord.data.LocalLibraryIndex
import com.music.bitchord.data.LocalMediaRepository
import com.music.bitchord.data.innertube.StreamResolver
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.EqualizerMode
import com.music.bitchord.data.settings.ReplayGainMode
import com.music.bitchord.download.Downloads
import com.music.bitchord.playback.AudioOutputStatus
import com.music.bitchord.playback.AudioRouting
import com.music.bitchord.playback.CrossfadeController
import com.music.bitchord.playback.EXTRA_LOCAL_PATH
import com.music.bitchord.playback.EXTRA_LOCAL_URI
import com.music.bitchord.playback.EqualizerProcessor
import com.music.bitchord.playback.LoudnessProcessor
import com.music.bitchord.playback.SpatialAudioProcessor
import com.music.bitchord.playback.TransitionFilterProcessor
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.music.bitchord.playback.toneCurve
import com.music.bitchord.playback.manualCurve

/**
 * The effects both players carry, one set each, and which set belongs to the
 * session player. The sets stay with their players; only the roles trade
 * places, at every handoff.
 */
internal class SessionDsp(
    private val scope: CoroutineScope,
    private val context: Context? = null,
    /** The player the session is on, read on the main thread. */
    private val player: () -> ExoPlayer?,
) {
    /** The stages built into one player's sink. */
    class Chain(
        val spatial: SpatialAudioProcessor,
        val equalizer: EqualizerProcessor,
        val filter: TransitionFilterProcessor,
        val loudness: LoudnessProcessor,
    )

    private fun chain() = Chain(
        SpatialAudioProcessor(),
        EqualizerProcessor(),
        TransitionFilterProcessor(),
        LoudnessProcessor().apply { gainFor = ::loudnessGainFor },
    )

    val first = chain()
    val second = chain()

    /** Read on the playback thread to tell the audible sink from the spare. */
    var activeFilter: TransitionFilterProcessor = first.filter
        private set
    var spareFilter: TransitionFilterProcessor = second.filter
        private set

    private var loudnessRetryJob: Job? = null
    private var replayGainHydrateJob: Job? = null
    private var replayGainHydratingId: String? = null
    private val replayGainHydratedMisses = ConcurrentHashMap.newKeySet<String>()

    /**
     * Whether the format currently arriving at the active player's decoder
     * is Dolby Atmos (E-AC-3 JOC). Widening a JOC stream would fight the
     * object-based mix Dolby already spatializes, so the effect is forced
     * off for as long as this is true.
     */
    var activeTrackIsDolbyAtmos = false

    fun swapRoles() {
        val held = activeFilter
        activeFilter = spareFilter
        spareFilter = held
    }

    /** Back to the roles the first player is built with. */
    fun resetRoles() {
        activeFilter = first.filter
        spareFilter = second.filter
    }

    /**
     * The loudness stage on the session player. Read off [activeFilter]'s role,
     * so the two can never disagree about which sink is which.
     */
    private fun activeLoudness(): LoudnessProcessor =
        if (activeFilter === first.filter) first.loudness else second.loudness

    private fun spareLoudness(): LoudnessProcessor =
        if (activeFilter === first.filter) second.loudness else first.loudness

    /** Points the session player's loudness at the track now queued after it. */
    fun followQueue(exoPlayer: ExoPlayer) {
        updateAlbumContexts(exoPlayer)
        activeLoudness().nextMediaId = nextMediaIdOf(exoPlayer)
    }

    /** Points the spare player's loudness at the track it is being armed with. */
    fun armSpare(mediaId: String, nextMediaId: String?) = spareLoudness().track(mediaId, nextMediaId)

    fun armSpare(mediaId: String, standby: ExoPlayer) {
        updateAlbumContexts(standby)
        armSpare(mediaId, nextMediaIdOf(standby))
    }

    fun setBlendTrim(trim: Float) {
        first.loudness.setBlendTrim(trim)
        second.loudness.setBlendTrim(trim)
    }

    fun parkEchoes() {
        first.filter.parkEcho()
        second.filter.parkEcho()
    }

    fun close() {
        loudnessRetryJob?.cancel()
        replayGainHydrateJob?.cancel()
        replayGainHydratingId = null
        replayGainHydratedMisses.clear()
    }

    /**
     * Observes DSP-related settings (spatial audio, loudness/ReplayGain, speaker bypass, and
     * equalizer) on [scope] and pushes updates into both player chains.
     */
    fun observeSettings() {
        scope.launch {
            AppSettings.spatialAudio.collect { applySpatialAudioEnabled() }
        }
        scope.launch {
            AppSettings.loudnessNormalization.collect {
                setupLoudness(player()?.currentMediaItem?.mediaId)
            }
        }
        scope.launch {
            combine(
                AppSettings.replayGainMode,
                AppSettings.replayGainPreampDb,
                AppSettings.replayGainPreventClipping,
            ) { _, _, _ -> Unit }.drop(1).collect {
                setupLoudness(player()?.currentMediaItem?.mediaId)
            }
        }
        scope.launch {
            ReplayGainStore.libraryRevision.drop(1).collect {
                replayGainHydratedMisses.clear()
            }
        }
        scope.launch {
            ReplayGainStore.revision.drop(1).collect {
                setupLoudness(player()?.currentMediaItem?.mediaId)
            }
        }
        scope.launch {
            // Same route the player's output caption reads, so "on speaker"
            // means the same thing here as there.
            combine(
                AppSettings.loudnessOffOnSpeaker,
                AudioOutputStatus.current.map { it.routeKind == AudioRouting.Kind.PHONE }.distinctUntilChanged(),
            ) { off, onSpeaker -> off && onSpeaker }
                .distinctUntilChanged()
                .drop(1)
                .collect { setupLoudness(player()?.currentMediaItem?.mediaId) }
        }
        scope.launch {
            // Explicit <Any, _>: these flows have mixed element types, and
            // letting the reified vararg combine() infer T lands on an
            // intersection type. Nothing is read out of the array — the
            // equaliser reads the settings it wants directly — because seven
            // sources of one curve is seven chances to destructure them in the
            // wrong order.
            combine<Any, Unit>(
                AppSettings.equalizerEnabled,
                AppSettings.equalizerMode,
                AppSettings.equalizerToneX,
                AppSettings.equalizerToneY,
                AppSettings.equalizerFocused,
                AppSettings.equalizerBalance,
                AppSettings.equalizerBands,
                AppSettings.equalizerPreampDb,
                AppSettings.equalizerAutoPreamp,
                AppSettings.equalizerLimiter,
            ) { }.collect { applyEqualizer() }
        }
    }

    fun applyEqualizer() {
        val enabled = AppSettings.equalizerEnabled.value
        val curve = when (AppSettings.equalizerMode.value) {
            EqualizerMode.DYNAMIC -> toneCurve(
                x = AppSettings.equalizerToneX.value,
                y = AppSettings.equalizerToneY.value,
                focused = AppSettings.equalizerFocused.value,
            )
            EqualizerMode.MANUAL -> manualCurve(
                bandsDb = AppSettings.equalizerBands.value,
                manualPreampDb = AppSettings.equalizerPreampDb.value,
                autoPreamp = AppSettings.equalizerAutoPreamp.value,
            )
        }
        val balance = AppSettings.equalizerBalance.value
        val limiter = AppSettings.equalizerLimiter.value
        first.equalizer.limiterEnabled = limiter
        second.equalizer.limiterEnabled = limiter
        first.equalizer.setTuning(enabled, curve, balance)
        second.equalizer.setTuning(enabled, curve, balance)
    }

    /**
     * The effective spatial-audio state: the user's toggle, unless the
     * active player's decoder is currently on a Dolby Atmos (E-AC-3 JOC)
     * stream, in which case it's forced off. [activeTrackIsDolbyAtmos] only
     * ever describes the active player — see [formatListener] — so both
     * processors are kept in lockstep rather than tracking a role swap.
     */
    fun applySpatialAudioEnabled() {
        val enabled = AppSettings.spatialAudio.value && !activeTrackIsDolbyAtmos
        first.spatial.enabled = enabled
        second.spatial.enabled = enabled
    }

    /**
     * The linear gain [LoudnessProcessor] applies to [mediaId]: YouTube's own
     * normalization figure — see
     * [com.music.bitchord.data.innertube.StreamResolver.loudnessDbFor] —
     * bounded the way the platform effect this replaced was, or exactly 1 when
     * nothing is known yet or the setting is off.
     *
     * Called on the audio thread, so it only reads things that are safe there:
     * a StateFlow value and a ConcurrentHashMap.
     *
     * A track substituted to JioSaavn or an addon still carries a figure here
     * as long as it was queued from YouTube, because [StreamResolver] resolves
     * the YouTube stream alongside the substitute lookup rather than only when
     * one fails — see [StreamResolver.loudnessDbFor]'s own doc.
     */
    fun loudnessGainFor(mediaId: String): Float = loudnessGainMb(mediaId)
        ?.let { 10.0.pow(it / 2000.0).toFloat() }
        ?: 1f

    private fun replayGainDb(mediaId: String?): Float? {
        val mode = AppSettings.replayGainMode.value
        if (mode == ReplayGainMode.OFF) return null
        val id = mediaId?.takeIf { it.isNotBlank() } ?: return null
        val localUri = ReplayGainStore.localUriFor(id)
        val info = ReplayGainStore.infoFor(id, localUri)
        return ReplayGainStore.computeGainDb(
            info = info,
            mode = mode,
            isAlbumContext = ReplayGainStore.isAlbumContextFor(id),
            preampDb = AppSettings.replayGainPreampDb.value,
            preventClipping = AppSettings.replayGainPreventClipping.value,
            isDirectFile = ReplayGainStore.isDirectFileFor(id),
        )
    }

    private fun replayGainEvaluation(mediaId: String?): ReplayGainStore.GainResult? {
        val mode = AppSettings.replayGainMode.value
        if (mode == ReplayGainMode.OFF) return null
        val id = mediaId?.takeIf { it.isNotBlank() } ?: return null
        val localUri = ReplayGainStore.localUriFor(id)
        val info = ReplayGainStore.infoFor(id, localUri)
        return ReplayGainStore.evaluateGain(
            info = info,
            mode = mode,
            isAlbumContext = ReplayGainStore.isAlbumContextFor(id),
            preampDb = AppSettings.replayGainPreampDb.value,
            preventClipping = AppSettings.replayGainPreventClipping.value,
            isDirectFile = ReplayGainStore.isDirectFileFor(id),
        )
    }

    private fun loudnessGainMb(mediaId: String?): Int? {
        // Prefer ReplayGain (embedded tags, or untagged direct-file preamp) when ReplayGain is enabled.
        replayGainDb(mediaId)?.let { rgDb ->
            return (rgDb * 100.0).roundToInt().coerceIn(MIN_REPLAYGAIN_MB, MAX_REPLAYGAIN_MB)
        }
        if (!AppSettings.loudnessNormalization.value) return null
        if (AppSettings.loudnessOffOnSpeaker.value &&
            AudioOutputStatus.current.value.routeKind == AudioRouting.Kind.PHONE
        ) return null
        val id = mediaId?.takeIf { it.isNotBlank() } ?: return null
        val loudnessDb = StreamResolver.loudnessDbFor(id) ?: return null
        return (-loudnessDb * 100.0).roundToInt().coerceIn(MIN_LOUDNESS_GAIN_MB, MAX_LOUDNESS_GAIN_MB)
    }

    /**
     * Points the session player's loudness stage at [mediaId] and the track
     * queued after it, and publishes the figure for the pipeline readout.
     *
     * Only the session player's: the spare is pointed at its own track when a
     * transition arms it — see [CrossfadeController]'s `onArmIncoming` — which
     * is the whole point of the stage being per player.
     */
    fun setupLoudness(mediaId: String?) {
        val exoPlayer = player() ?: return
        updateAlbumContexts(exoPlayer)
        activeLoudness().track(mediaId, nextMediaIdOf(exoPlayer))
        publishLoudnessFor(mediaId)
        maybeHydrateReplayGain(exoPlayer.currentMediaItem)
    }

    private fun updateAlbumContexts(exoPlayer: ExoPlayer) {
        val cur = exoPlayer.currentMediaItemIndex
        if (cur in 0 until exoPlayer.mediaItemCount) {
            val item = exoPlayer.getMediaItemAt(cur)
            val id = item.mediaId
            ReplayGainStore.setAlbumContext(id, isAlbumContextAt(exoPlayer, cur))
            ReplayGainStore.setTrackMeta(id, isDirectFile = isDirectFileItem(item), localUri = resolveItemLocalUri(item))
        }
        val next = exoPlayer.nextMediaItemIndex
        if (next != C.INDEX_UNSET && next in 0 until exoPlayer.mediaItemCount) {
            val nextItem = exoPlayer.getMediaItemAt(next)
            val nextId = nextItem.mediaId
            ReplayGainStore.setAlbumContext(nextId, isAlbumContextAt(exoPlayer, next))
            ReplayGainStore.setTrackMeta(nextId, isDirectFile = isDirectFileItem(nextItem), localUri = resolveItemLocalUri(nextItem))
        }
    }

    private fun isDirectFileItem(item: MediaItem): Boolean {
        val mediaId = item.mediaId
        if (mediaId.startsWith("content://") || mediaId.startsWith("file://") ||
            mediaId.startsWith("/") || mediaId.startsWith("smb:") || mediaId.startsWith("webdav:")
        ) {
            return true
        }
        val uriScheme = item.localConfiguration?.uri?.scheme?.lowercase()
        if (uriScheme == "file" || uriScheme == "content" || uriScheme == "smb") return true
        val reqScheme = item.requestMetadata.mediaUri?.scheme?.lowercase()
        if (reqScheme == "file" || reqScheme == "content" || reqScheme == "smb") return true
        val extras = item.mediaMetadata.extras
        if (!extras?.getString(EXTRA_LOCAL_URI).isNullOrBlank()) return true
        if (!extras?.getString(EXTRA_LOCAL_PATH).isNullOrBlank()) return true
        return Downloads.verifiedSavedUri(mediaId) != null
    }

    private fun resolveItemLocalUri(item: MediaItem): String? {
        val mediaId = item.mediaId
        if (mediaId.startsWith("content://") || mediaId.startsWith("file://")) return mediaId
        if (mediaId.startsWith("/")) return "file://$mediaId"
        val localUri = item.localConfiguration?.uri
        if (localUri != null && (localUri.scheme == "file" || localUri.scheme == "content")) {
            return localUri.toString()
        }
        val extraUri = item.mediaMetadata.extras?.getString(EXTRA_LOCAL_URI)
        if (!extraUri.isNullOrBlank()) return extraUri
        val extraPath = item.mediaMetadata.extras?.getString(EXTRA_LOCAL_PATH)
        if (!extraPath.isNullOrBlank()) return Uri.fromFile(File(extraPath)).toString()
        return Downloads.verifiedSavedUri(mediaId)
    }

    private fun maybeHydrateReplayGain(item: MediaItem?) {
        val appContext = context?.applicationContext ?: return
        if (AppSettings.replayGainMode.value == ReplayGainMode.OFF) return
        val mediaItem = item ?: return
        val id = mediaItem.mediaId.takeIf { it.isNotBlank() } ?: return
        if (!isDirectFileItem(mediaItem)) return
        val localUri = resolveItemLocalUri(mediaItem)
        if (ReplayGainStore.infoFor(id, localUri) != null) return
        if (id in replayGainHydratedMisses) return
        // Avoid cancelling and re-reading when hydration for this exact track is already in flight.
        if (replayGainHydrateJob?.isActive == true && replayGainHydratingId == id) return
        // Only local device/content/file URIs can be header-read via local filesystem or ContentResolver.
        val localPath = mediaItem.mediaMetadata.extras?.getString(EXTRA_LOCAL_PATH)
        val canReadLocally = !localPath.isNullOrBlank() ||
            localUri?.startsWith("file://") == true ||
            localUri?.startsWith("content://") == true
        if (!canReadLocally) return
        if (replayGainHydratedMisses.size > 256) replayGainHydratedMisses.clear()

        replayGainHydrateJob?.cancel()
        replayGainHydratingId = id
        replayGainHydrateJob = scope.launch {
            try {
                val found = withContext(Dispatchers.IO) {
                    if (LocalLibraryIndex.songs.value.isEmpty()) {
                        // LocalLibraryIndex.init syncs ReplayGainStore automatically once songs emit.
                        runCatching { LocalLibraryIndex.get(appContext) }
                        if (ReplayGainStore.infoFor(id, localUri) != null) return@withContext true
                    }
                    val file = localPath?.let(::File)?.takeIf { it.canRead() }
                        ?: localUri?.takeIf { it.startsWith("file://") }?.let { runCatching { Uri.parse(it).path }.getOrNull() }
                            ?.let(::File)?.takeIf { it.canRead() }
                    val ext = resolveAudioExtension(appContext, localPath, localUri)
                    val fast = when {
                        file != null -> FastAudioTagReader.readFile(file)
                        !localUri.isNullOrBlank() && !ext.isNullOrBlank() ->
                            LocalMediaRepository.readFastTagsFromUri(appContext, localUri, ext)
                        else -> null
                    }
                    if (fast != null && (fast.replayGainTrackDb != null || fast.replayGainAlbumDb != null)) {
                        ReplayGainStore.register(
                            mediaId = id,
                            localUri = localUri,
                            info = ReplayGainStore.ReplayGainInfo(
                                trackGainDb = fast.replayGainTrackDb,
                                albumGainDb = fast.replayGainAlbumDb,
                                trackPeak = fast.replayGainTrackPeak,
                                albumPeak = fast.replayGainAlbumPeak,
                            ),
                        )
                        true
                    } else {
                        false
                    }
                }
                if (!found) {
                    replayGainHydratedMisses.add(id)
                }
                if (player()?.currentMediaItem?.mediaId == id) {
                    publishLoudnessFor(id)
                }
            } finally {
                if (replayGainHydratingId == id) replayGainHydratingId = null
            }
        }
    }

    private fun resolveAudioExtension(context: Context, localPath: String?, localUri: String?): String? {
        AudioFileFormats.extensionOf(localPath).takeIf { it.isNotBlank() }?.let { return it }
        AudioFileFormats.extensionOf(localUri?.substringBefore('?')).takeIf { it.isNotBlank() }?.let { return it }
        val parsed = localUri?.takeIf { it.startsWith("content://") }?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?: return null
        val displayName = runCatching {
            context.contentResolver.query(parsed, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        return AudioFileFormats.extensionOf(displayName).takeIf { it.isNotBlank() }
    }

    private fun isAlbumContextAt(exoPlayer: ExoPlayer, index: Int): Boolean {
        if (exoPlayer.shuffleModeEnabled) return false
        val count = exoPlayer.mediaItemCount
        if (count < 2 || index !in 0 until count) return false
        val item = exoPlayer.getMediaItemAt(index)
        val album = item.mediaMetadata.albumTitle?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val artist = (item.mediaMetadata.albumArtist ?: item.mediaMetadata.artist)?.toString()?.trim().orEmpty()
        fun matchesNeighbor(neighborIndex: Int): Boolean {
            if (neighborIndex == index || neighborIndex !in 0 until count) return false
            val other = exoPlayer.getMediaItemAt(neighborIndex)
            val otherAlbum = other.mediaMetadata.albumTitle?.toString()?.trim() ?: return false
            if (!album.equals(otherAlbum, ignoreCase = true)) return false
            val otherArtist = (other.mediaMetadata.albumArtist ?: other.mediaMetadata.artist)?.toString()?.trim().orEmpty()
            return artist.isEmpty() || otherArtist.isEmpty() || artist.equals(otherArtist, ignoreCase = true)
        }
        return matchesNeighbor(index - 1) || matchesNeighbor(index + 1)
    }

    /** The track [exoPlayer] will move onto gaplessly, if any. */
    private fun nextMediaIdOf(exoPlayer: ExoPlayer): String? {
        val next = exoPlayer.nextMediaItemIndex
        if (next == C.INDEX_UNSET || next !in 0 until exoPlayer.mediaItemCount) return null
        return exoPlayer.getMediaItemAt(next).mediaId
    }

    private fun publishLoudnessFor(mediaId: String?) {
        val rg = replayGainEvaluation(mediaId)
        if (rg != null) {
            val kind = when (rg.source) {
                ReplayGainStore.GainSource.TRACK_TAG -> AudioOutputStatus.LoudnessKind.REPLAYGAIN_TRACK
                ReplayGainStore.GainSource.ALBUM_TAG -> AudioOutputStatus.LoudnessKind.REPLAYGAIN_ALBUM
                ReplayGainStore.GainSource.UNTAGGED_PREAMP -> AudioOutputStatus.LoudnessKind.REPLAYGAIN_PREAMP
            }
            AudioOutputStatus.publishLoudness(gainDb = rg.gainDb, lufs = null, source = rg.source.label, kind = kind)
            return
        }
        val gainMb = loudnessGainMb(mediaId)
        val lufs = mediaId?.takeIf { it.isNotBlank() }?.let(StreamResolver::loudnessDbFor)
        if (gainMb == null || lufs == null) {
            AudioOutputStatus.publishLoudness(
                gainDb = null,
                lufs = null,
                source = null,
                kind = AudioOutputStatus.LoudnessKind.NONE,
            )
        } else {
            AudioOutputStatus.publishLoudness(
                gainDb = gainMb / 100f,
                lufs = lufs.toFloat(),
                source = "Loudness",
                kind = AudioOutputStatus.LoudnessKind.LOUDNESS_NORMALIZATION,
            )
        }
    }

    /**
     * One re-read of the readout, a few seconds after a transition, for the
     * track whose YouTube figure had not resolved yet when [setupLoudness]
     * first ran — the substitute lookup that wins the race for a JioSaavn or
     * addon track is often quicker than the YouTube walk running alongside it.
     *
     * Only the readout: the gain itself is read lazily by [LoudnessProcessor]
     * and glides in on its own the moment the figure lands.
     */
    fun scheduleLoudnessRetry(mediaId: String?) {
        loudnessRetryJob?.cancel()
        val id = mediaId?.takeIf { it.isNotBlank() } ?: return
        if (StreamResolver.loudnessDbFor(id) != null) return
        loudnessRetryJob = scope.launch {
            delay(LOUDNESS_RETRY_MS)
            if (player()?.currentMediaItem?.mediaId == id) publishLoudnessFor(id)
        }
    }

    private companion object {
        /** Bounds on a track's normalization gain, in millibels: the range the platform LoudnessEnhancer this replaced accepted. */
        const val MIN_LOUDNESS_GAIN_MB = -1500
        const val MAX_LOUDNESS_GAIN_MB = 300
        const val MIN_REPLAYGAIN_MB = -2000
        const val MAX_REPLAYGAIN_MB = 1200
        /** How long [scheduleLoudnessRetry] waits for a still-resolving figure. */
        const val LOUDNESS_RETRY_MS = 6_000L
    }
}
