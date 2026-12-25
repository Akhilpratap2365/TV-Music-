package com.music.bitchord.playback.queue

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.music.bitchord.playback.safeCurrentIndex
import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.model.QueueTier
import com.music.bitchord.data.settings.AppMode
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.BoundedContextPersistence
import com.music.bitchord.playback.BoundedContextRequests
import com.music.bitchord.playback.BoundedQueueEdits
import com.music.bitchord.playback.LastPlayed
import com.music.bitchord.playback.PartyPersonalQueueStash
import com.music.bitchord.playback.QueueShuffle
import com.music.bitchord.playback.QueueWindow
import com.music.bitchord.playback.beginRadioQueue
import com.music.bitchord.playback.canonicalIndex
import com.music.bitchord.playback.contextCycleId
import com.music.bitchord.playback.queueEntryId
import com.music.bitchord.playback.queueTier
import com.music.bitchord.playback.toMediaItem
import com.music.bitchord.playback.toSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Serialize only the bounded window needed for a future cold-start resume. */
internal fun SessionQueue.saveQueueSnapshot(player: ExoPlayer) {
    if (ListenTogether.state.value.inParty) return
    if (player.mediaItemCount == 0) {
        if (initialRestorePending) return
        persistedQueueStart = 0
        LastPlayed.clear()
        BoundedContextPersistence.clear()
        return
    }
    val range = LastPlayed.window(player.mediaItemCount, player.currentMediaItemIndex)
    if (range.isEmpty()) return
    persistedQueueStart = range.first
    LastPlayed.saveQueue(
        songs = range.map { player.getMediaItemAt(it).toSong() },
        index = player.currentMediaItemIndex - range.first,
    )
    saveBoundedContextSnapshot(player)
    savePlaybackState(player)
}

/** Make the newly installed radio queue the durable cold-start boundary. */
internal fun SessionQueue.saveQueueSnapshotImmediately(player: ExoPlayer) {
    if (ListenTogether.state.value.inParty) return
    if (player.mediaItemCount == 0) {
        if (initialRestorePending) return
        persistedQueueStart = 0
        LastPlayed.clearImmediately()
        BoundedContextPersistence.clearImmediately()
        return
    }
    val range = LastPlayed.window(player.mediaItemCount, player.currentMediaItemIndex)
    persistedQueueStart = range.first
    LastPlayed.saveQueueImmediately(
        songs = range.map { player.getMediaItemAt(it).toSong() },
        index = player.currentMediaItemIndex - range.first,
        positionMs = player.currentPosition,
    )
    saveBoundedContextSnapshot(player, immediately = true)
}

/** Capture logical state and only the materialized bounded projection. */
internal fun SessionQueue.saveBoundedContextSnapshot(player: ExoPlayer, immediately: Boolean = false) {
    if (ListenTogether.state.value.inParty) return
    val window = boundedContextWindow ?: return
    val context = boundedContextRegistry.snapshot() ?: return
    val source = boundedContextSource ?: return
    if (context.contextToken != boundedContextToken || context.songs.isEmpty()) return
    val currentIndex = safeCurrentIndex(player.currentMediaItemIndex, player.mediaItemCount)
    val range = LastPlayed.window(player.mediaItemCount, currentIndex)
    if (range.isEmpty()) return
    val entries = range.map { index ->
        val item = player.getMediaItemAt(index)
        BoundedContextPersistence.Entry(
            song = item.toSong(),
            canonicalIndex = if (item.queueTier == QueueTier.CONTEXT) item.canonicalIndex else null,
            cycleId = if (item.queueTier == QueueTier.CONTEXT) item.contextCycleId else null,
        )
    }
    val state = BoundedContextPersistence.State(
        context = context,
        source = source,
        window = window.snapshot(),
        entries = entries,
        currentIndex = currentIndex - range.first,
        positionMs = player.currentPosition,
    )
    if (immediately) BoundedContextPersistence.saveImmediately(state) else BoundedContextPersistence.save(state)
}

/** Drop every service-side reference that could resurrect the former queue. */
internal fun SessionQueue.beginRadioQueue() {
    cancelInitialRestore(clearStashedPersonalQueue = true)
    crossfade?.onSkipRequested()
    clearBoundedContext()
    autoplayLoadJob?.cancel()
    autoplayLoadJob = null
    autoplaySeed = null
    sessionSongHistory.clear()
    persistedQueueStart = 0
    LastPlayed.clearImmediately()
}

/** Persist index and position without touching or serializing queue contents. */
internal fun SessionQueue.savePlaybackState(player: ExoPlayer) {
    if (player.mediaItemCount == 0) return
    if (boundedContextWindow != null && !ListenTogether.state.value.inParty) {
        BoundedContextPersistence.savePlaybackState(
            currentEntryId = player.currentMediaItem?.queueEntryId,
            positionMs = player.currentPosition,
        )
    }
    LastPlayed.savePlaybackState(
        index = player.currentMediaItemIndex - persistedQueueStart,
        positionMs = player.currentPosition,
    )
}

/** Restore the bounded queue without preparing or resolving a stream. */
internal fun SessionQueue.restoreLastQueue(player: ExoPlayer): Boolean {
    val last = LastPlayed.load() ?: return false
    val localOnly = com.music.bitchord.data.settings.AppSettings.appMode.value ==
        com.music.bitchord.data.settings.AppMode.LOCAL_ONLY
    val songs = if (localOnly) {
        last.songs.filter { isLocalOnlyQueueMediaId(it.videoId) }
    } else {
        last.songs
    }
    if (songs.isEmpty()) {
        if (localOnly) LastPlayed.clear()
        return false
    }
    val restoredIndex = if (localOnly) {
        val prevId = last.songs.getOrNull(last.index)?.videoId
        songs.indexOfFirst { it.videoId == prevId }.takeIf { it >= 0 } ?: 0
    } else {
        last.index
    }
    val restoredPos = if (localOnly && last.songs.getOrNull(last.index)?.videoId != songs[restoredIndex].videoId) {
        0L
    } else {
        last.positionMs
    }
    persistedQueueStart = 0
    player.setMediaItems(songs.map { it.toMediaItem() }, restoredIndex, restoredPos)
    return true
}

/**
 * Restore the logical bounded context first, falling back to the unchanged
 * LastPlayed physical snapshot when the new record is absent or unsafe.
 */
internal fun SessionQueue.restoreBoundedQueueOrLast(player: ExoPlayer): Boolean {
    val persisted = BoundedContextPersistence.load()
    if (persisted != null && restoreBoundedQueue(player, persisted)) {
        if (com.music.bitchord.data.settings.AppSettings.appMode.value ==
            com.music.bitchord.data.settings.AppMode.LOCAL_ONLY
        ) {
            purgeOnlineTracksForLocalOnlyMode()
            if (player.mediaItemCount > 0) return true
        } else {
            return true
        }
    }
    if (persisted != null) BoundedContextPersistence.clearImmediately()
    return restoreLastQueue(player)
}

internal fun SessionQueue.restoreBoundedQueue(
    exoPlayer: ExoPlayer,
    persisted: BoundedContextPersistence.State,
): Boolean {
    val projected = BoundedContextPersistence.restoreProjection(
        persisted,
        repeatAll = exoPlayer.repeatMode == Player.REPEAT_MODE_ALL &&
            !autoplayEnabled(ListenTogether.state.value),
    ) ?: return false
    val restoredWindow = runCatching { QueueWindow.restore(projected.window) }.getOrNull()
        ?: return false
    if (restoredWindow.canonicalSize != projected.context.songs.size) return false
    val restoredCurrent = restoredWindow.currentCanonicalIndex ?: return false
    if (projected.currentIndex !in projected.entries.indices) return false

    val restoredContext = runCatching {
        boundedContextRegistry.restore(projected.context)
    }.getOrNull() ?: return false
    if (restoredContext.songs.isEmpty()) return false

    val contextToken = restoredContext.contextToken
    QueueShuffle.setCanonicalContext(restoredContext.songs, contextToken)

    val items = projected.entries.map { entry ->
        val canonicalIndex = entry.canonicalIndex
        if (canonicalIndex == null) {
            entry.song.toMediaItem()
        } else {
            boundedMediaItem(
                entry.song.copy(queueTier = QueueTier.CONTEXT),
                canonicalIndex,
                entry.cycleId ?: restoredWindow.cycleId,
            )
        }
    }
    if (items.size != projected.entries.size) return false

    boundedContextWindow = restoredWindow
    if (boundedContextToken != contextToken) resetAutoplayRadio()
    boundedContextToken = contextToken
    boundedContextSource = persisted.source
    boundedContextRequest = BoundedContextRequests.restore(
        BoundedContextRequests.Request(
            songs = restoredContext.songs,
            startIndex = restoredCurrent,
            source = persisted.source,
            continuationToken = restoredContext.continuationToken,
            shuffle = restoredWindow.isShuffleEnabled,
        ),
    )
    boundedEditState = BoundedQueueEdits.invalidateContext(boundedEditState)
    persistedQueueStart = 0
    // The restored physical queue is authoritative: keep the button and
    // persisted preference aligned instead of showing a stale Shuffle state.
    QueueShuffle.setEnabled(restoredWindow.isShuffleEnabled)
    AppSettings.setShuffleEnabled(restoredWindow.isShuffleEnabled)
    exoPlayer.setMediaItems(items, projected.currentIndex, projected.positionMs)
    startBoundedContinuationLoading(contextToken)
    return true
}

/** Off-main pre-built payload for cold-start queue restoration. */
internal sealed interface PreparedInitialRestore {
    data class Stashed(
        val items: List<MediaItem>,
        val index: Int,
        val positionMs: Long,
    ) : PreparedInitialRestore

    data class Bounded(
        val persisted: BoundedContextPersistence.State,
        val projected: BoundedContextPersistence.State,
        val restoredWindow: QueueWindow,
        val restoredCurrent: Int,
        val canonicalCtx: QueueShuffle.CanonicalCtx?,
        val items: List<MediaItem>,
        val startIndex: Int,
        val positionMs: Long,
        val localOnlyPurged: Boolean = false,
    ) : PreparedInitialRestore

    data class Last(
        val items: List<MediaItem>,
        val index: Int,
        val positionMs: Long,
        val clearBoundedContext: Boolean = false,
        val clearLastPlayed: Boolean = false,
        val saveSnapshotAfterCommit: Boolean = false,
    ) : PreparedInitialRestore

    data class Empty(
        val clearBoundedContext: Boolean = false,
        val clearLastPlayed: Boolean = false,
    ) : PreparedInitialRestore
}

/**
 * Loads, validates, filters, and materializes the cold-start queue completely off
 * the main thread (all JSON disk reads, [File.canRead] checks, artwork URI hashing,
 * and canonical index building happen on [Dispatchers.IO]).
 */
internal fun prepareInitialRestore(
    repeatAll: Boolean,
    localOnly: Boolean = AppSettings.appMode.value == AppMode.LOCAL_ONLY,
): PreparedInitialRestore {
    if (PartyPersonalQueueStash.hasStash()) {
        val stashed = PartyPersonalQueueStash.load()
        if (stashed != null && stashed.songs.isNotEmpty()) {
            val items = stashed.songs.map { it.toMediaItem() }
            return PreparedInitialRestore.Stashed(
                items = items,
                index = stashed.index.coerceIn(items.indices),
                positionMs = stashed.positionMs.coerceAtLeast(0L),
            )
        }
        PartyPersonalQueueStash.clear()
        return prepareLastPlayedRestore(localOnly, clearBoundedContext = false)
    }

    val persisted = BoundedContextPersistence.load()
    if (persisted != null) {
        val projected = BoundedContextPersistence.restoreProjection(persisted, repeatAll = repeatAll)
        val restoredWindow = projected?.let { runCatching { QueueWindow.restore(it.window) }.getOrNull() }
        val restoredCurrent = restoredWindow?.currentCanonicalIndex
        if (projected != null &&
            restoredWindow != null &&
            restoredWindow.canonicalSize == projected.context.songs.size &&
            restoredCurrent != null &&
            projected.currentIndex in projected.entries.indices &&
            projected.context.songs.isNotEmpty()
        ) {
            if (localOnly) {
                val origCurrentEntry = projected.entries[projected.currentIndex]
                val keptEntries = projected.entries.filter { entry ->
                    entry.song.queueTier != QueueTier.AUTOPLAY && isLocalOnlyQueueMediaId(entry.song.videoId)
                }
                val hasOnlineInContext = projected.context.songs.any { !isLocalOnlyQueueMediaId(it.videoId) }
                if (keptEntries.isEmpty()) {
                    return prepareLastPlayedRestore(localOnly = true, clearBoundedContext = true)
                }
                val currentSurvived = keptEntries.indexOfFirst { it === origCurrentEntry }
                val remappedIndex = if (currentSurvived >= 0) currentSurvived else 0
                val remappedPos = if (currentSurvived >= 0) projected.positionMs else 0L
                val removedAny = keptEntries.size != projected.entries.size || hasOnlineInContext
                if (hasOnlineInContext) {
                    val items = keptEntries.map { it.song.toMediaItem() }
                    return PreparedInitialRestore.Last(
                        items = items,
                        index = remappedIndex,
                        positionMs = remappedPos,
                        clearBoundedContext = true,
                        saveSnapshotAfterCommit = removedAny,
                    )
                }
                val items = keptEntries.map { entry ->
                    val canonicalIndex = entry.canonicalIndex
                    if (canonicalIndex == null) {
                        entry.song.toMediaItem()
                    } else {
                        buildBoundedMediaItem(
                            projected.context.contextToken,
                            entry.song.copy(queueTier = QueueTier.CONTEXT),
                            canonicalIndex,
                            entry.cycleId ?: restoredWindow.cycleId,
                        )
                    }
                }
                val canonicalCtx = QueueShuffle.buildCanonicalContext(
                    projected.context.songs,
                    projected.context.contextToken,
                )
                return PreparedInitialRestore.Bounded(
                    persisted = persisted,
                    projected = projected,
                    restoredWindow = restoredWindow,
                    restoredCurrent = restoredCurrent,
                    canonicalCtx = canonicalCtx,
                    items = items,
                    startIndex = remappedIndex,
                    positionMs = remappedPos,
                    localOnlyPurged = removedAny,
                )
            }

            val items = projected.entries.map { entry ->
                val canonicalIndex = entry.canonicalIndex
                if (canonicalIndex == null) {
                    entry.song.toMediaItem()
                } else {
                    buildBoundedMediaItem(
                        projected.context.contextToken,
                        entry.song.copy(queueTier = QueueTier.CONTEXT),
                        canonicalIndex,
                        entry.cycleId ?: restoredWindow.cycleId,
                    )
                }
            }
            val canonicalCtx = QueueShuffle.buildCanonicalContext(
                projected.context.songs,
                projected.context.contextToken,
            )
            return PreparedInitialRestore.Bounded(
                persisted = persisted,
                projected = projected,
                restoredWindow = restoredWindow,
                restoredCurrent = restoredCurrent,
                canonicalCtx = canonicalCtx,
                items = items,
                startIndex = projected.currentIndex,
                positionMs = projected.positionMs,
            )
        }
        return prepareLastPlayedRestore(localOnly, clearBoundedContext = true)
    }

    return prepareLastPlayedRestore(localOnly, clearBoundedContext = false)
}

private fun prepareLastPlayedRestore(
    localOnly: Boolean,
    clearBoundedContext: Boolean,
): PreparedInitialRestore {
    val last = LastPlayed.load() ?: return PreparedInitialRestore.Empty(clearBoundedContext = clearBoundedContext)
    val songs = if (localOnly) {
        last.songs.filter { isLocalOnlyQueueMediaId(it.videoId) }
    } else {
        last.songs
    }
    if (songs.isEmpty()) {
        return PreparedInitialRestore.Empty(
            clearBoundedContext = clearBoundedContext,
            clearLastPlayed = localOnly,
        )
    }
    val restoredIndex = if (localOnly) {
        val prevId = last.songs.getOrNull(last.index)?.videoId
        songs.indexOfFirst { it.videoId == prevId }.takeIf { it >= 0 } ?: 0
    } else {
        last.index.coerceIn(songs.indices)
    }
    val restoredPos = if (localOnly && last.songs.getOrNull(last.index)?.videoId != songs[restoredIndex].videoId) {
        0L
    } else {
        last.positionMs
    }
    return PreparedInitialRestore.Last(
        items = songs.map { it.toMediaItem() },
        index = restoredIndex,
        positionMs = restoredPos,
        clearBoundedContext = clearBoundedContext,
    )
}

/**
 * Restores the persisted queue off the main thread during service startup so
 * [PlaybackService.onCreate] never blocks on disk I/O, JSON parsing, or file stats.
 *
 * Preemption-safe: if any user action, party sync, Cast session, or MediaSession
 * command populates the player first, the late restore aborts without overwriting
 * the active queue or clearing a stashed personal queue.
 */
internal fun SessionQueue.startInitialRestore(
    exoPlayer: ExoPlayer,
    onCommit: (items: List<MediaItem>, index: Int, positionMs: Long) -> Unit,
    onEmpty: () -> Unit,
    onFinished: () -> Unit,
) {
    cancelInitialRestore()
    initialRestorePending = true
    initialRestoreOnFinished = onFinished
    val repeatAll = exoPlayer.repeatMode == Player.REPEAT_MODE_ALL &&
        !autoplayEnabled(ListenTogether.state.value)
    initialRestoreJob = scope.launch(Dispatchers.IO) {
        val prepared = try {
            prepareInitialRestore(repeatAll = repeatAll)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            PreparedInitialRestore.Empty()
        }
        val needsLastFallback = withContext(Dispatchers.Main.immediate) {
            if (!isActive || player !== exoPlayer || exoPlayer.mediaItemCount > 0 ||
                ListenTogether.state.value.inParty || castPlayback.active ||
                speakers.active || boundedContextToken != null
            ) {
                // A real non-party queue replacement preempted a stashed restore:
                // drop the stale stash so it never overrides the user's newer queue later.
                if (prepared is PreparedInitialRestore.Stashed &&
                    exoPlayer.mediaItemCount > 0 &&
                    !ListenTogether.state.value.inParty
                ) {
                    PartyPersonalQueueStash.clear()
                }
                finishInitialRestore()
                return@withContext false
            }
            val applied = applyPreparedInitialRestore(exoPlayer, prepared, onCommit, onEmpty)
            if (applied) {
                finishInitialRestore()
                false
            } else {
                true
            }
        }
        if (needsLastFallback) {
            val fallback = try {
                prepareLastPlayedRestore(
                    localOnly = AppSettings.appMode.value == AppMode.LOCAL_ONLY,
                    clearBoundedContext = true,
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                PreparedInitialRestore.Empty(clearBoundedContext = true)
            }
            withContext(Dispatchers.Main.immediate) {
                try {
                    if (!isActive || player !== exoPlayer || exoPlayer.mediaItemCount > 0 ||
                        ListenTogether.state.value.inParty || castPlayback.active ||
                        speakers.active || boundedContextToken != null
                    ) {
                        return@withContext
                    }
                    applyPreparedInitialRestore(exoPlayer, fallback, onCommit, onEmpty)
                } finally {
                    finishInitialRestore()
                }
            }
        }
    }
}

/**
 * Commits [prepared] on the main thread. Returns false only when a bounded
 * context failed [ContextRegistry.restore], signalling the caller to fall back
 * to [LastPlayed] off the main thread without calling [onEmpty].
 */
internal fun SessionQueue.applyPreparedInitialRestore(
    exoPlayer: ExoPlayer,
    prepared: PreparedInitialRestore,
    onCommit: (items: List<MediaItem>, index: Int, positionMs: Long) -> Unit,
    onEmpty: () -> Unit,
): Boolean {
    when (prepared) {
        is PreparedInitialRestore.Stashed -> {
            PartyPersonalQueueStash.clear()
            persistedQueueStart = 0
            onCommit(prepared.items, prepared.index, prepared.positionMs)
            if (AppSettings.appMode.value == AppMode.LOCAL_ONLY) {
                purgeOnlineTracksForLocalOnlyMode()
                if (exoPlayer.mediaItemCount == 0) {
                    onEmpty()
                }
            }
            return true
        }
        is PreparedInitialRestore.Bounded -> {
            val restoredContext = runCatching {
                boundedContextRegistry.restore(prepared.projected.context)
            }.getOrNull()
            if (restoredContext == null || restoredContext.songs.isEmpty()) {
                BoundedContextPersistence.clear()
                return false
            }
            val contextToken = restoredContext.contextToken
            QueueShuffle.applyCanonicalContext(prepared.canonicalCtx)
            boundedContextWindow = prepared.restoredWindow
            if (boundedContextToken != contextToken) resetAutoplayRadio()
            boundedContextToken = contextToken
            boundedContextSource = prepared.persisted.source
            boundedContextRequest = BoundedContextRequests.restore(
                BoundedContextRequests.Request(
                    songs = restoredContext.songs,
                    startIndex = prepared.restoredCurrent,
                    source = prepared.persisted.source,
                    continuationToken = restoredContext.continuationToken,
                    shuffle = prepared.restoredWindow.isShuffleEnabled,
                ),
            )
            boundedEditState = BoundedQueueEdits.invalidateContext(boundedEditState)
            persistedQueueStart = 0
            QueueShuffle.setEnabled(prepared.restoredWindow.isShuffleEnabled)
            AppSettings.setShuffleEnabled(prepared.restoredWindow.isShuffleEnabled)
            onCommit(prepared.items, prepared.startIndex, prepared.positionMs)
            if (prepared.localOnlyPurged) {
                saveQueueSnapshot(exoPlayer)
            }
            // Guard against appMode switching to LOCAL_ONLY while IO restore was in flight.
            if (AppSettings.appMode.value == AppMode.LOCAL_ONLY) {
                purgeOnlineTracksForLocalOnlyMode()
                if (exoPlayer.mediaItemCount == 0) {
                    onEmpty()
                    return true
                }
            }
            if (boundedContextToken == contextToken) {
                startBoundedContinuationLoading(contextToken)
            }
            return true
        }
        is PreparedInitialRestore.Last -> {
            if (prepared.clearBoundedContext) BoundedContextPersistence.clear()
            if (prepared.clearLastPlayed) LastPlayed.clear()
            persistedQueueStart = 0
            onCommit(prepared.items, prepared.index, prepared.positionMs)
            if (prepared.saveSnapshotAfterCommit) {
                saveQueueSnapshot(exoPlayer)
            }
            if (AppSettings.appMode.value == AppMode.LOCAL_ONLY) {
                purgeOnlineTracksForLocalOnlyMode()
                if (exoPlayer.mediaItemCount == 0) {
                    onEmpty()
                }
            }
            return true
        }
        is PreparedInitialRestore.Empty -> {
            if (prepared.clearBoundedContext) BoundedContextPersistence.clear()
            if (prepared.clearLastPlayed) LastPlayed.clear()
            onEmpty()
            return true
        }
    }
}
