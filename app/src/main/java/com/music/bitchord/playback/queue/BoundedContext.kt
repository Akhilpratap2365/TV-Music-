package com.music.bitchord.playback.queue

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.model.QueueTier
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.isUnresolvedSpotify
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.AutoplayRadio
import com.music.bitchord.playback.BoundedContextPersistence
import com.music.bitchord.playback.BoundedContextPlan
import com.music.bitchord.playback.BoundedContextRequests
import com.music.bitchord.playback.BoundedQueueEdits
import com.music.bitchord.playback.BoundedQueuePlanner
import com.music.bitchord.playback.ContinuationPage
import com.music.bitchord.playback.ContinuationResultStatus
import com.music.bitchord.playback.EXTRA_BOUNDED_CONTEXT_SONGS
import com.music.bitchord.playback.QueueShuffle
import com.music.bitchord.playback.QueueTimeline
import com.music.bitchord.playback.QueueWindow
import com.music.bitchord.playback.QueueWindowEntry
import com.music.bitchord.playback.SessionTasteFeedback
import com.music.bitchord.playback.canonicalIndex
import com.music.bitchord.playback.cast.CastController
import com.music.bitchord.playback.contextCycleId
import com.music.bitchord.playback.contextEntryKey
import com.music.bitchord.playback.queueEntryId
import com.music.bitchord.playback.queueTier
import com.music.bitchord.playback.toMediaItem
import com.music.bitchord.playback.toSong
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Backoff before each retry of a failed bounded continuation page. */
private val BOUNDED_CONTINUATION_RETRIES_MS = longArrayOf(2_000L, 5_000L, 15_000L)

/**
 * Latest desired shuffle state wins. Nothing logical is mutated until the
 * actual crossfade settlement callback; thus the outgoing and standby
 * queues cannot be based on different generations of the logical order.
 */
internal fun SessionQueue.applyDeferredBoundedQueueEdit() {
    val exoPlayer = player ?: return
    val window = boundedContextWindow ?: return
    if (ListenTogether.state.value.inParty || crossfade?.isTransitioning() == true) return
    val settlement = BoundedQueueEdits.settle(
        state = boundedEditState,
        settledGeneration = boundedEditState.contextGeneration,
    )
    val edit = settlement.edit ?: return
    boundedEditState = settlement.state
    boundedContextAnchor(exoPlayer)?.let { anchor ->
        if (window.currentCanonicalIndex != anchor) window.jumpTo(anchor)
    }
    if (edit.desiredShuffle != null) {
        window.setShuffle(edit.desiredShuffle, shuffleSeed = Random.nextLong())
        QueueShuffle.setEnabled(edit.desiredShuffle)
        AppSettings.setShuffleEnabled(edit.desiredShuffle)
        replaceBoundedUpcoming(exoPlayer, window)
    }
    if (edit.refresh) replaceBoundedUpcoming(exoPlayer, window)
    if (edit.topUp) {
        applyBoundedContextTopUp()
    }
    refreshCustomLayouts()
}

/** Schedules a bounded upcoming refresh (applied immediately unless crossfade is active). */
internal fun SessionQueue.refreshBoundedUpcomingIfActive() {
    if (boundedContextWindow == null) return
    boundedEditState = BoundedQueueEdits.requestRefresh(boundedEditState)
    if (crossfade?.isTransitioning() != true) applyDeferredBoundedQueueEdit()
}

/** Replace only the bounded upcoming tail, retaining current/history and tiers. */
internal fun SessionQueue.replaceBoundedUpcoming(exoPlayer: ExoPlayer, window: QueueWindow) {
    val snapshot = boundedContextRegistry.snapshot() ?: return
    if (snapshot.contextToken != boundedContextToken) return
    window.extendTo(snapshot.songs.size)
    val from = exoPlayer.currentMediaItemIndex + 1
    if (from < 0) return
    val existing = (from until exoPlayer.mediaItemCount).map(exoPlayer::getMediaItemAt)
    val users = existing.filter { it.queueTier == QueueTier.USER_QUEUE }
    val append = existing.filter { it.queueTier == QueueTier.APPEND_QUEUE }
    val autoplay = existing.filter { it.queueTier == QueueTier.AUTOPLAY }
    val existingContext = existing.filter { it.queueTier == QueueTier.CONTEXT }
        .associateBy { QueueWindowEntry(it.canonicalIndex ?: -1, it.contextCycleId ?: window.cycleId) }
    val physical = BoundedQueuePlanner.physicalUpcoming(
        window = window,
        repeatAll = exoPlayer.repeatMode == Player.REPEAT_MODE_ALL &&
            !autoplayEnabled(ListenTogether.state.value) &&
            BoundedQueuePlanner.canRepeat(snapshot.continuationState),
    )
    val (activeCycleEntries, nextCycleEntries) = physical.partition { it.cycleId == window.cycleId }
    val toItem: (QueueWindowEntry) -> MediaItem = { entry ->
        existingContext[entry] ?: boundedMediaItem(
            snapshot.songs[entry.canonicalIndex], entry.canonicalIndex, entry.cycleId,
        )
    }
    val activeContext = activeCycleEntries.map(toItem)
    val nextContext = nextCycleEntries.map(toItem)
    QueueShuffle.replaceChanged(
        exoPlayer,
        from,
        exoPlayer.mediaItemCount,
        users + activeContext + append + nextContext + autoplay,
    )
}

/**
 * Installs the first bounded window for an album/playlist request.  The
 * complete list stays in [boundedContextRegistry]; only the bounded plan is
 * converted to Media3 items.  This command is intentionally handled by the
 * service so the physical edit uses the raw ExoPlayer and never trips the
 * PartySync user-intent path.
 */
internal fun SessionQueue.startBoundedContext(args: Bundle) {
    val requestToken = args.getString(EXTRA_BOUNDED_CONTEXT_SONGS) ?: return
    val request = BoundedContextRequests.take(requestToken) ?: return
    val result = prepareBoundedContext(request) ?: return
    val exoPlayer = player ?: return
    crossfade?.cancelAutoMixVisual()
    exoPlayer.setMediaItems(result.mediaItems, result.startIndex, result.startPositionMs)
    saveBoundedContextSnapshot(exoPlayer)
    exoPlayer.prepare()
    exoPlayer.play()
}

// Must run on the player/application thread. Does not set the player's queue.
internal fun SessionQueue.prepareBoundedContext(
    request: BoundedContextRequests.Request,
): MediaSession.MediaItemsWithStartPosition? {
    val exoPlayer = player ?: return null
    if (CastController.state.value.casting || castPlayback.active) {
        request.handoffToken?.let(BoundedContextRequests::discard)
        return null
    }
    BoundedContextPersistence.clear()
    boundedEditState = BoundedQueueEdits.invalidateContext(boundedEditState)

    val source = request.source
    val requestedSongs = request.songs
        .filterNot { it.isUnresolvedSpotify }
        .map { it.copy(
            queueTier = QueueTier.CONTEXT,
            playbackSource = source.title,
            playbackSourceType = source.type,
            playbackSourceId = source.id,
        ) }
    if (requestedSongs.isEmpty()) return null

    val requestedIndex = request.startIndex
        .coerceIn(requestedSongs.indices)
    val selectedKey = requestedSongs[requestedIndex].contextEntryKey()
    val contextToken = "${source.type.name}:${source.id.orEmpty()}:${UUID.randomUUID()}"
    val registered = boundedContextRegistry.register(
        contextToken = contextToken,
        sourceKey = "${source.type.name}:${source.id.orEmpty()}",
        browseId = source.id,
        songs = requestedSongs,
        continuationToken = request.continuationToken,
    )
    val selectedIndex = if (registered.songs.getOrNull(requestedIndex)?.contextEntryKey() == selectedKey) {
        requestedIndex
    } else {
        registered.songs.indexOfFirst { it.contextEntryKey() == selectedKey }.takeIf { it >= 0 } ?: 0
    }
    val shuffle = request.shuffle
    // Bounded queues use QueueWindow rather than QueueShuffle to physically order
    // the timeline. Keep the shared state (Now Playing/notification) and the
    // persisted preference in sync with the order we are about to install.
    QueueShuffle.setEnabled(shuffle)
    AppSettings.setShuffleEnabled(shuffle)
    // A fresh seed per start: the default one is fixed, which gave the
    // same album the same "shuffled" order every time it was played.
    val window = QueueWindow(registered.songs.size, shuffleSeed = Random.nextLong())
        .startAt(selectedIndex, shuffle)

    boundedContinuationJob?.cancel()
    boundedContextWindow = window
    if (boundedContextToken != contextToken) resetAutoplayRadio()
    boundedContextToken = contextToken
    boundedContextSource = source
    boundedContextRequest = request
    BoundedContextRequests.publish(request, registered)

    val currentIndex = exoPlayer.currentMediaItemIndex
    val upcoming = if (currentIndex in 0 until exoPlayer.mediaItemCount) {
        (currentIndex + 1 until exoPlayer.mediaItemCount).map { exoPlayer.getMediaItemAt(it) }
    } else {
        emptyList()
    }
    val userQueue = upcoming.filter { it.queueTier == QueueTier.USER_QUEUE }.map(MediaItem::toSong)
    val appendQueue = upcoming.filter { it.queueTier == QueueTier.APPEND_QUEUE }.map(MediaItem::toSong)
    // The old queue's AutoPlay tail is not carried over, as the flat path
    // in [QueueTimeline.buildContextQueue] does not: it was suggested for
    // the music being replaced, and with ten of them already waiting at the
    // end [loadAutoplayForCurrentTrack] never asks for this context's own.
    val repeatAll = exoPlayer.repeatMode == Player.REPEAT_MODE_ALL &&
        !autoplayEnabled(ListenTogether.state.value)
    val plan = BoundedQueuePlanner.buildInitialPlan(
        contextSnapshot = registered,
        selectedIndex = selectedIndex,
        queueWindow = window,
        preservedUserQueue = userQueue,
        preservedAppendQueue = appendQueue,
        repeatAll = repeatAll,
    )

    // Off the main thread for large collections; builds only lightweight string
    // index maps (no MediaItem allocation, no File.canRead(), no SHA-256).
    cancelInitialRestore(clearStashedPersonalQueue = true)
    boundedCanonicalJob?.cancel()
    QueueShuffle.clearCanonicalContext()
    if (registered.songs.size <= 2_000) {
        QueueShuffle.setCanonicalContext(registered.songs, contextToken)
    } else {
        boundedCanonicalJob = scope.launch(Dispatchers.Default) {
            val built = QueueShuffle.buildCanonicalContext(registered.songs, contextToken)
            if (isActive) QueueShuffle.applyCanonicalContext(built)
        }
    }

    val items = boundedMediaItems(plan, window)
    val start = plan.history.size
    startBoundedContinuationLoading(contextToken)
    return MediaSession.MediaItemsWithStartPosition(
        ImmutableList.copyOf(items), start.coerceIn(items.indices), 0L,
    )
}

/** Clears local bounded state before a non-context queue replaces the player. */
internal fun SessionQueue.resetAutoplayRadio() {
    resetNextAlbumContinuation()
    autoplayLoadJob?.cancel()
    autoplayLoadJob = null
    autoplaySeed = null
    autoplayRadio = AutoplayRadio()
    autoplayModeStash.clear()
    autoplayModeStashSeed = null
    SessionTasteFeedback.clearAnchor()
}

internal fun SessionQueue.clearBoundedContext() {
    cancelInitialRestore(clearStashedPersonalQueue = true)
    resetAutoplayRadio()
    boundedEditState = BoundedQueueEdits.invalidateContext(boundedEditState)
    boundedContextRequest?.handoffToken?.let(BoundedContextRequests::discard)
    boundedCanonicalJob?.cancel()
    boundedCanonicalJob = null
    boundedContinuationJob?.cancel()
    boundedContinuationJob = null
    boundedTopUpJob?.cancel()
    boundedTopUpJob = null
    boundedContextRegistry.register(
        contextToken = "cleared:${UUID.randomUUID()}",
        sourceKey = "cleared",
        browseId = null,
        songs = emptyList(),
        continuationToken = null,
    )
    BoundedContextPersistence.clearImmediately()
    boundedContextWindow = null
    boundedContextToken = null
    boundedContextSource = null
    boundedContextRequest = null
    QueueShuffle.clearCanonicalContext()
}

/** Follows the continuation independently of the detail-page lifecycle. */
internal fun SessionQueue.startBoundedContinuationLoading(contextToken: String) {
    boundedContinuationJob?.cancel()
    boundedContinuationJob = scope.launch {
        var failures = 0
        while (isActive && boundedContextToken == contextToken) {
            val request = boundedContextRegistry.claimContinuation(contextToken) ?: return@launch
            val page = withContext(Dispatchers.IO) {
                YtMusicRepository.moreSongs(request.continuationToken).getOrNull()
            }
            if (page == null) {
                // fail() leaves the token claimable. A single dropped
                // request used to end loading for good, leaving both the
                // queue and the page cut short; retry with backoff, then
                // hand the walk back to the detail page.
                boundedContextRegistry.fail(request)
                if (++failures > BOUNDED_CONTINUATION_RETRIES_MS.size) {
                    boundedContextRequest?.handoffToken?.let(BoundedContextRequests::release)
                    return@launch
                }
                delay(BOUNDED_CONTINUATION_RETRIES_MS[failures - 1])
                continue
            }
            failures = 0
            val source = boundedContextSource
            val songs = page.songs.map { song ->
                if (source == null) song else song.copy(
                    queueTier = QueueTier.CONTEXT,
                    playbackSource = source.title,
                    playbackSourceType = source.type,
                    playbackSourceId = source.id,
                )
            }
            val result = boundedContextRegistry.complete(
                request,
                ContinuationPage(songs = songs, continuationToken = page.continuation),
            )
            if (result.status != ContinuationResultStatus.COMPLETED) return@launch
        }
    }
}

internal fun SessionQueue.scheduleBoundedContextTopUp() {
    if (player?.let(::isQueueUndoRestoring) == true) return
    if (boundedContextWindow == null || boundedContextToken == null) return
    boundedEditState = BoundedQueueEdits.requestTopUp(boundedEditState)
    if (boundedTopUpJob?.isActive == true) return
    boundedTopUpJob = scope.launch {
        if (ListenTogether.state.value.inParty) return@launch
        if (crossfade?.isTransitioning() == true) {
            return@launch
        }
        applyBoundedContextTopUp()
        boundedEditState = boundedEditState.copy(topUpPending = false)
    }
}

internal fun SessionQueue.applyBoundedContextTopUp() {
    val exoPlayer = player ?: return
    val window = boundedContextWindow ?: return
    val snapshot = boundedContextRegistry.snapshot() ?: return
    if (snapshot.contextToken != boundedContextToken) return
    window.extendTo(snapshot.songs.size)
    val currentIndex = boundedContextAnchor(exoPlayer) ?: window.currentCanonicalIndex ?: return
    if (window.currentCanonicalIndex != currentIndex) {
        window.jumpTo(currentIndex)
    }
    val now = exoPlayer.currentMediaItemIndex
    val afterCurrent = if (now in 0 until exoPlayer.mediaItemCount) {
        (now + 1 until exoPlayer.mediaItemCount).map { exoPlayer.getMediaItemAt(it) }
    } else emptyList()
    val existingEntries = afterCurrent
        .filter { it.queueTier == QueueTier.CONTEXT }
        .mapNotNull { item ->
            val canonicalIndex = QueueShuffle.getCanonicalIndex(item) ?: return@mapNotNull null
            QueueWindowEntry(canonicalIndex, item.contextCycleId ?: window.cycleId)
        }
    val repeatAll = exoPlayer.repeatMode == Player.REPEAT_MODE_ALL &&
        !autoplayEnabled(ListenTogether.state.value) &&
        BoundedQueuePlanner.canRepeat(snapshot.continuationState)
    val additions = BoundedQueuePlanner.topUpEntries(
        window = window,
        materialized = existingEntries,
        repeatAll = repeatAll,
    )
    if (additions.isEmpty()) return
    val (sameCycle, nextCycle) = additions.partition { it.cycleId == window.cycleId }
    if (sameCycle.isNotEmpty()) {
        // Active-cycle playlist tracks always fill ahead of Added to Queue (APPEND_QUEUE),
        // next-cycle Repeat-All context rows, and AutoPlay.
        val insertAt = (now + 1 until exoPlayer.mediaItemCount)
            .firstOrNull {
                val item = exoPlayer.getMediaItemAt(it)
                val tier = item.queueTier
                tier == QueueTier.APPEND_QUEUE ||
                    tier == QueueTier.AUTOPLAY ||
                    (tier == QueueTier.CONTEXT && (item.contextCycleId ?: window.cycleId) > window.cycleId)
            }
            ?: exoPlayer.mediaItemCount
        val items = sameCycle.map { entry ->
            boundedMediaItem(snapshot.songs[entry.canonicalIndex], entry.canonicalIndex, entry.cycleId)
        }
        exoPlayer.addMediaItems(insertAt, items)
    }
    if (nextCycle.isNotEmpty()) {
        // Next Repeat-All cycle materializes after Added to Queue (before AutoPlay) so tracks the
        // listener added to the end of the playlist play once the current cycle finishes.
        val insertAt = (now + 1 until exoPlayer.mediaItemCount)
            .firstOrNull { exoPlayer.getMediaItemAt(it).queueTier == QueueTier.AUTOPLAY }
            ?: exoPlayer.mediaItemCount
        val items = nextCycle.map { entry ->
            boundedMediaItem(snapshot.songs[entry.canonicalIndex], entry.canonicalIndex, entry.cycleId)
        }
        exoPlayer.addMediaItems(insertAt, items)
    }
}

/**
 * Reorders a queue row while keeping [boundedContextWindow] synchronized when dragging an
 * upcoming [QueueTier.CONTEXT] entry, preventing top-up stalls or snap-backs on shuffle/restore.
 */
internal fun SessionQueue.moveQueueItemSynchronized(from: Int, to: Int): Boolean {
    if (ListenTogether.state.value.controlsLocked) return false
    val active = mediaSession?.player ?: return false
    val count = active.mediaItemCount
    if (from !in 0 until count || to !in 0 until count || from == to) return false
    val current = active.currentMediaItemIndex
    val fromItem = active.getMediaItemAt(from)
    val toItem = active.getMediaItemAt(to)
    val window = boundedContextWindow
    if (window != null &&
        !ListenTogether.state.value.inParty &&
        from > current && to > current &&
        fromItem.queueTier == QueueTier.CONTEXT &&
        toItem.queueTier == QueueTier.CONTEXT
    ) {
        val fromCanonical = fromItem.canonicalIndex
        val fromCycle = fromItem.contextCycleId
        val toCanonical = toItem.canonicalIndex
        val toCycle = toItem.contextCycleId
        if (fromCanonical == null || fromCycle == null || toCanonical == null || toCycle == null) {
            return false
        }
        if (!window.moveUpcoming(
                QueueWindowEntry(fromCanonical, fromCycle),
                QueueWindowEntry(toCanonical, toCycle),
            )
        ) {
            return false
        }
    }
    active.moveMediaItem(from, to)
    player?.let(::saveQueueSnapshotImmediately)
    return true
}

internal fun SessionQueue.boundedContextAnchor(exoPlayer: ExoPlayer): Int? {
    val current = exoPlayer.currentMediaItem
    if (current?.queueTier == QueueTier.CONTEXT) {
        QueueShuffle.getCanonicalIndex(current)?.let { return it }
    }
    val currentIndex = exoPlayer.currentMediaItemIndex
    for (index in currentIndex - 1 downTo 0) {
        val item = exoPlayer.getMediaItemAt(index)
        if (item.queueTier == QueueTier.CONTEXT) {
            QueueShuffle.getCanonicalIndex(item)?.let { return it }
        }
    }
    return null
}

internal fun SessionQueue.syncBoundedContextCursor(exoPlayer: ExoPlayer, mediaItem: MediaItem?) {
    if (isQueueUndoRestoring(exoPlayer)) return
    val window = boundedContextWindow ?: return
    if (ListenTogether.state.value.inParty) return
    if (mediaItem?.queueTier != QueueTier.CONTEXT) return
    val canonicalIndex = QueueShuffle.getCanonicalIndex(mediaItem) ?: return
    val cycle = mediaItem.contextCycleId
    if (cycle != null) {
        window.commit(QueueWindowEntry(canonicalIndex, cycle))
    } else if (window.currentCanonicalIndex != canonicalIndex) {
        window.jumpTo(canonicalIndex)
    }
}

/** Re-establishes the local bounded projection after PartySync gives up ownership. */
internal fun SessionQueue.rebuildBoundedContextAfterParty() {
    if (com.music.bitchord.playback.PartyPersonalQueueStash.hasStash()) return
    val exoPlayer = player ?: return
    val window = boundedContextWindow ?: return
    val snapshot = boundedContextRegistry.snapshot() ?: return
    if (snapshot.contextToken != boundedContextToken) return
    val anchor = boundedContextAnchor(exoPlayer)
    if (anchor == null || anchor !in snapshot.songs.indices) {
        // The party may have replaced the queue with tracks that have no
        // local canonical identity. Preserve that queue rather than reset
        // playback into an unproven bounded reconstruction.
        clearBoundedContext()
        return
    }
    if (window.currentCanonicalIndex != anchor) window.jumpTo(anchor)
    // Shuffle toggled in the party cleared this; rebuild lightweight index maps directly.
    boundedCanonicalJob?.cancel()
    if (snapshot.songs.size <= 2_000) {
        QueueShuffle.setCanonicalContext(snapshot.songs, snapshot.contextToken)
    } else {
        boundedCanonicalJob = scope.launch(Dispatchers.Default) {
            val built = QueueShuffle.buildCanonicalContext(snapshot.songs, snapshot.contextToken)
            if (isActive) QueueShuffle.applyCanonicalContext(built)
        }
    }
    boundedEditState = BoundedQueueEdits.requestRefresh(boundedEditState)
    if (crossfade?.isTransitioning() != true) applyDeferredBoundedQueueEdit()
}

internal fun SessionQueue.boundedMediaItems(plan: BoundedContextPlan, window: QueueWindow): List<MediaItem> {
    val canonical = plan.canonicalContext
    val history = plan.history.map { song ->
        boundedMediaItem(song, canonical.indexOfFirst { it.contextEntryKey() == song.contextEntryKey() }, window.cycleId)
    }
    val current = boundedMediaItem(plan.current, plan.currentCanonicalIndex, window.cycleId)
    val user = plan.userQueue.map { it.copy(queueEntryId = it.queueEntryId ?: UUID.randomUUID().toString()).toMediaItem() }
    val context = plan.contextUpcoming.map { entry ->
        boundedMediaItem(canonical[entry.canonicalIndex], entry.canonicalIndex, entry.cycleId)
    }
    val append = plan.appendQueue.map { it.copy(queueEntryId = it.queueEntryId ?: UUID.randomUUID().toString()).toMediaItem() }
    val autoplay = plan.autoplay.map { it.copy(queueEntryId = it.queueEntryId ?: UUID.randomUUID().toString()).toMediaItem() }
    return history + listOf(current) + user + context + append + autoplay
}

internal fun SessionQueue.boundedMediaItem(song: Song, canonicalIndex: Int, cycleId: Long): MediaItem =
    buildBoundedMediaItem(boundedContextToken, song, canonicalIndex, cycleId)

internal fun buildBoundedMediaItem(
    token: String?,
    song: Song,
    canonicalIndex: Int,
    cycleId: Long,
): MediaItem {
    val deterministicId = if (token != null && cycleId == 0L && canonicalIndex >= 0) {
        "context:$token:$canonicalIndex"
    } else if (token != null && canonicalIndex >= 0) {
        "context:$token:$cycleId:$canonicalIndex"
    } else {
        "window:${UUID.randomUUID()}"
    }
    val entry = song.copy(
        queueTier = QueueTier.CONTEXT,
        queueEntryId = deterministicId,
    )
    return QueueShuffle.withQueueMetadata(
        entry.toMediaItem(),
        newEntryId = entry.queueEntryId,
        newCanonicalIndex = canonicalIndex,
        newTier = QueueTier.CONTEXT,
        newContextCycleId = cycleId,
    )
}
