package com.music.bitchord.playback.queue

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.AutoplayRadio
import com.music.bitchord.playback.BoundedContextRequests
import com.music.bitchord.playback.BoundedQueueEditState
import com.music.bitchord.playback.ContextRegistry
import com.music.bitchord.playback.CrossfadeController
import com.music.bitchord.playback.PartyPersonalQueueStash
import com.music.bitchord.playback.PartySync
import com.music.bitchord.playback.QueueSource
import com.music.bitchord.playback.QueueWindow
import com.music.bitchord.playback.QueueWindowSnapshot
import com.music.bitchord.playback.cast.CastPlayback
import com.music.bitchord.playback.cast.RemoteSpeaker
import com.music.bitchord.playback.cast.Speakers
import com.music.bitchord.playback.output.OutputRouter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * The state of the session's queue: the bounded context it was started from,
 * AutoPlay, repeat-all, undo and what has been saved. The work on it is in
 * this package, one file per concern.
 */
internal class SessionQueue(
    val context: Context,
    val scope: CoroutineScope,
    private val host: Host,
) {
    /** What the queue needs from the player's owner, on the main thread. */
    interface Host {
        val player: ExoPlayer?
        val crossfade: CrossfadeController?
        val mediaSession: MediaLibrarySession?
        val partySync: PartySync?
        val versionSwapJob: Job?
        val outputRouter: OutputRouter
        val castPlayback: CastPlayback
        val watchSpeaker: RemoteSpeaker
        val speakers: Speakers
        fun refreshCustomLayouts()
    }

    val player: ExoPlayer?
        get() = host.player
    val crossfade: CrossfadeController?
        get() = host.crossfade
    val mediaSession: MediaLibrarySession?
        get() = host.mediaSession
    val partySync: PartySync?
        get() = host.partySync
    val versionSwapJob: Job?
        get() = host.versionSwapJob
    val outputRouter: OutputRouter
        get() = host.outputRouter
    val castPlayback: CastPlayback
        get() = host.castPlayback
    val watchSpeaker: RemoteSpeaker
        get() = host.watchSpeaker
    val speakers: Speakers
        get() = host.speakers

    fun refreshCustomLayouts() = host.refreshCustomLayouts()

    fun getString(id: Int, vararg args: Any): String = context.getString(id, *args)

    /** Index in the live queue represented by entry zero of the persisted window. */
    var persistedQueueStart = 0

    var queueUndoEdit: QueueUndoEdit? = null

    var queueUndoExpiryJob: Job? = null

    var queueUndoRestoreBatch: QueueUndoRestoreBatch? = null

    var queueUndoRouteRevision = 0L

    var queueUndoInvalidationRevision = 0L

    var queueUndoMutationSettled: CompletableDeferred<Unit>? = null

    val queueMoveMutex = Mutex()

    /** Canonical context owner for the active local bounded album/playlist. */
    val boundedContextRegistry = ContextRegistry { snapshot ->
        scope.launch {
            val window = boundedContextWindow ?: return@launch
            if (snapshot.contextToken != boundedContextToken) return@launch
            window.extendTo(snapshot.songs.size)
            boundedContextRequest?.let { BoundedContextRequests.publish(it, snapshot) }
            player?.let(::saveBoundedContextSnapshot)
            scheduleBoundedContextTopUp()
        }
    }

    var boundedContextWindow: QueueWindow? = null

    var boundedContextToken: String? = null

    var boundedContextSource: QueueSource? = null

    var boundedContextRequest: BoundedContextRequests.Request? = null

    var boundedCanonicalJob: Job? = null

    var boundedContinuationJob: Job? = null

    var boundedTopUpJob: Job? = null

    /** Cold-start queue restoration job running off the main thread. */
    @Volatile var initialRestoreJob: Job? = null

    /**
     * True while cold-start queue restoration is still in flight.
     * Prevents an early [saveQueueSnapshot] / [saveQueueSnapshotImmediately]
     * from wiping persisted queue files before the restored items land.
     */
    @Volatile var initialRestorePending: Boolean = false

    internal var initialRestoreOnFinished: (() -> Unit)? = null

    /**
     * Completes the cold-start lifecycle hook once. Always posts the callback to
     * [Dispatchers.Main] (never re-entrant) so callers like [prepareBoundedContext]
     * finish installing their queue before [CastController.attach] runs.
     */
    internal fun finishInitialRestore() {
        initialRestorePending = false
        initialRestoreJob = null
        val callback = initialRestoreOnFinished
        initialRestoreOnFinished = null
        if (callback != null) {
            scope.launch(Dispatchers.Main) { callback() }
        }
    }

    /**
     * Cancels any in-flight cold-start restore (call on the main thread).
     * Pass [clearStashedPersonalQueue] = true when a real user queue replacement
     * preempts an in-flight cold-start restore outside a party so a stale party
     * stash cannot resurrect on the next launch; keep false on service teardown
     * or party entry.
     */
    internal fun cancelInitialRestore(clearStashedPersonalQueue: Boolean = false) {
        if (clearStashedPersonalQueue && initialRestorePending && !ListenTogether.state.value.inParty) {
            PartyPersonalQueueStash.clear()
        }
        initialRestoreJob?.cancel()
        finishInitialRestore()
    }

    /** Suspends until cold-start queue restore completes (or returns immediately if none is running). */
    internal suspend fun awaitInitialRestore() {
        initialRestoreJob?.join()
    }

    /** Coalesced bounded edits waiting for CrossfadeController settlement. */
    var boundedEditState = BoundedQueueEditState()

    /** One party top-up at a time; see [topUpPartyAutoplay]. */
    val partyAutoplayLock = Mutex()

    /** AutoPlay tracks ahead of the current one as of the last queue edit. */
    var autoplayAheadSeen = 0

    var autoplayLoadJob: Job? = null

    /** In-flight lookup for the next album when Continue to Next Album is enabled. */
    var nextAlbumJob: Job? = null

    /** Album browseIds already queued in the current album-to-album chain. */
    val visitedNextAlbums = LinkedHashSet<String>()

    /** Album browseId for which no further album was found (lets Autoplay take over cleanly). */
    var nextAlbumExhaustedFor: String? = null

    var autoplayRadio = AutoplayRadio()

    var autoplaySeed: String? = null

    val autoplayModeStash = mutableMapOf<com.music.bitchord.data.model.AutoplayMode, List<Song>>()

    var autoplayModeStashSeed: String? = null

    /**
     * Every song AutoPlay has offered or played this service instance, kept
     * only so "don't repeat suggestions" has something to check against once
     * a song scrolls out of the live queue or the queue itself is replaced.
     * Never persisted — a fresh process means a fresh session.
     */
    val sessionSongHistory = mutableListOf<Song>()
}

internal data class QueueUndoFingerprint(
    val player: ExoPlayer,
    val items: List<MediaItem>,
    val currentIndex: Int,
    val repeatMode: Int,
    val playWhenReady: Boolean,
    val contextToken: String?,
    val contextRegistryToken: String?,
    val contextVersion: Long?,
    val window: QueueWindowSnapshot?,
    val edits: BoundedQueueEditState,
    val source: QueueSource?,
    val sourceConfigs: List<*>,
    val routeRevision: Long,
    val castActive: Boolean,
    val watchActive: Boolean,
    val outputId: Int?,
    val selectedOutputId: Int?,
    val partyCode: String?,
    val partyQueueSeq: Long,
    val partyPlaybackSeq: Long,
    val partyPlaybackQueueSeq: Long,
    val controlsLocked: Boolean,
)

internal data class QueueUndoEdit(
    val token: String,
    val before: QueueUndoFingerprint,
    val positionMs: Long,
    val removedCurrent: Boolean,
    val after: QueueUndoFingerprint,
    val expiresAt: Long,
    val softSkippedAutoplay: List<Song> = emptyList(),
)

/** Only a matching restoration event batch may bypass pruning/cursor advancement. */
internal data class QueueUndoRestoreBatch(val player: ExoPlayer, val items: List<MediaItem>, val index: Int) {
    var applying = true
    val settled = CompletableDeferred<Unit>()
    fun matches(active: ExoPlayer): Boolean = player === active &&
        active.currentMediaItemIndex == index && active.mediaItemCount == items.size &&
        items.indices.all { active.getMediaItemAt(it) === items[it] }
}
