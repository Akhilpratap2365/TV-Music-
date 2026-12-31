package com.music.bitchord.playback.queue

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.listentogether.partyQueueIndexOf
import com.music.bitchord.data.listentogether.partyUpcomingAfter
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.BoundedQueuePlanner
import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.playback.MAX_QUEUED_AUTOPLAY
import com.music.bitchord.playback.PlaylistAutoplayGate
import com.music.bitchord.playback.QueueBuilder
import com.music.bitchord.playback.autoplayEnabledFor
import com.music.bitchord.playback.autoplayQueueNeedsRefresh
import com.music.bitchord.playback.autoplaySupplierId
import com.music.bitchord.playback.fromAutoplay
import com.music.bitchord.playback.shouldResumeAutoplay
import com.music.bitchord.playback.toMediaItem
import com.music.bitchord.playback.toPartyTrack
import com.music.bitchord.playback.toSong
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Avoid hammering the radio endpoint while an empty AutoPlay queue heals. */
private const val AUTOPLAY_EMPTY_REFRESH_DELAY_MS = 2_000L

/** One quick fresh request first; then the watchdog below. */
private const val MAX_AUTOPLAY_EMPTY_REFRESHES = 1

/**
 * With nothing after the playing song, AutoPlay asks again this often
 * (seeding from earlier songs once this one's radio is spent), for as
 * long as the song plays. The web player's watchdog does the same.
 */
private const val AUTOPLAY_WATCHDOG_MS = 15_000L

/**
 * How long AutoPlay waits for the party to echo back the tracks it just
 * sent, before assuming they were refused.
 *
 * A queue control is applied and broadcast in the same handler, so the
 * echo is one round trip — generous here because the cost of being
 * wrong is only a retry, while being impatient on a slow connection
 * would throw away a top-up that did land.
 */
private const val PARTY_QUEUE_ECHO_TIMEOUT_MS = 5_000L

internal fun SessionQueue.toggleAutoplayFromNotification() {
    val party = ListenTogether.state.value
    val enabled = if (party.inParty) !party.playback.autoplayEnabled else !AppSettings.autoplay.value
    if (party.inParty) {
        // Host-controlled AutoPlay: only the room host toggles party AutoPlay.
        if (party.you?.isHost == true) {
            ListenTogether.setAutoplay(enabled)
        }
        refreshCustomLayouts()
        return
    }
    // Party AutoPlay is shared state; changing it must not overwrite the
    // listener's separate local AutoPlay preference for when they leave.
    AppSettings.setAutoplay(enabled)
    autoplayLoadJob?.cancel()
    autoplayLoadJob = null
    autoplaySeed = null
    if (enabled) {
        // Drop any materialized next-cycle Repeat-All context rows now that
        // AutoPlay owns what plays after the current queue finishes.
        refreshBoundedUpcomingIfActive()
        loadAutoplayForCurrentTrack()
    } else {
        dropAutoplayTracksFromQueue()
        if (player?.repeatMode == Player.REPEAT_MODE_ALL && boundedContextWindow != null) {
            scheduleBoundedContextTopUp()
        }
    }
    refreshCustomLayouts()
}

/**
 * Tops the queue back up to [MAX_QUEUED_AUTOPLAY] AutoPlay-suggested tracks
 * ahead of whatever is currently playing. Run on every track change rather
 * than only once the queue runs dry, so a freshly played suggestion is
 * replaced by a new one appended after the ones still waiting instead of
 * everything arriving in one burst at the end of the queue.
 */
internal fun SessionQueue.loadAutoplayForCurrentTrack() {
    val exoPlayer = player ?: return
    if (isQueueUndoRestoring(exoPlayer)) return
    val party = ListenTogether.state.value
    val currentTrack = exoPlayer.currentMediaItem?.toSong()
    if (currentTrack != null && AppSettings.dontRepeatSuggestions.value) {
        sessionSongHistory += currentTrack
    }
    // Run Continue to Next Album BEFORE checking autoplayEnabled so it works cleanly
    // even when Autoplay is OFF, and holds Autoplay off while another album is available.
    // Never hijack a shared Listen Together party with one device's local album queue.
    if (!party.inParty && tryContinueNextAlbum(exoPlayer)) return
    if (!autoplayEnabled(party) ||
        (party.inParty && autoplaySupplierId(party) != party.you?.memberId)
    ) {
        return
    }
    if (shouldBlockAutoplayForPlaylist(exoPlayer)) {
        return
    }
    val current = exoPlayer.currentMediaItem?.toSong() ?: return
    if (AppSettings.dontRepeatSuggestions.value) sessionSongHistory += current
    // In a party the server's queue is the one being topped up, and this
    // player's copy of it lags behind by however long reconcile is held off
    // — read from the copy, a batch that had already landed counted as
    // missing and the same station was sent again.
    val queuedAutoplay = partyAutoplayWaiting(party, current.videoId)
        ?: (exoPlayer.currentMediaItemIndex + 1 until exoPlayer.mediaItemCount)
            .count { exoPlayer.getMediaItemAt(it).fromAutoplay }
    val needed = MAX_QUEUED_AUTOPLAY - queuedAutoplay
    if (needed <= 0) return
    if (autoplaySeed == current.videoId) return
    autoplaySeed = current.videoId
    autoplayLoadJob = scope.launch {
        var remaining = needed
        var emptyRefreshesRemaining = MAX_AUTOPLAY_EMPTY_REFRESHES
        var partialBatches = 0
        val radio = autoplayRadio
        val contextAtStart = boundedContextToken
        val partyAtStart = party.code
        while (isActive) {
            val activePlayer = player ?: return@launch
            val activeParty = ListenTogether.state.value
            if (!autoplayEnabled(activeParty) ||
                shouldBlockAutoplayForPlaylist(activePlayer) ||
                activePlayer.currentMediaItem?.mediaId != current.videoId ||
                autoplayRadio !== radio || boundedContextToken != contextAtStart || activeParty.code != partyAtStart ||
                (activeParty.inParty && autoplaySupplierId(activeParty) != activeParty.you?.memberId)
            ) {
                return@launch
            }
            val queueSongs = (0 until activePlayer.mediaItemCount)
                .map { activePlayer.getMediaItemAt(it).toSong() } +
                activeParty.queue.items.takeIf { activeParty.inParty }.orEmpty().map { it.toSong() }
            val existing = if (AppSettings.dontRepeatSuggestions.value) {
                queueSongs + sessionSongHistory
            } else {
                queueSongs
            }
            val resolved = radio.load(existing, queueSongs, remaining)
            val latestPlayer = player ?: return@launch
            val latestParty = ListenTogether.state.value
            if (!autoplayEnabled(latestParty) ||
                shouldBlockAutoplayForPlaylist(latestPlayer) ||
                latestPlayer.currentMediaItem?.mediaId != current.videoId ||
                autoplayRadio !== radio || boundedContextToken != contextAtStart || latestParty.code != partyAtStart ||
                (latestParty.inParty && autoplaySupplierId(latestParty) != latestParty.you?.memberId)
            ) {
                return@launch
            }
            if (resolved.isNotEmpty()) {
                var addedCount = 0
                if (latestParty.inParty) {
                    // Do not mutate ExoPlayer directly here. The server's
                    // state broadcast reconciles every device atomically,
                    // including this one, and keeps the AutoPlay section
                    // identical for all listeners.
                    val landed = topUpPartyAutoplay(current.videoId, resolved)
                    if (!landed) {
                        TrackLog.w(
                            "BitChord",
                            "party did not take AutoPlay's tracks; releasing the seed to retry",
                            about = current.videoId,
                        )
                        // Nothing was queued, so these are still unheard and
                        // must not be written off as already suggested.
                        autoplaySeed = null
                        return@launch
                    }
                    addedCount = resolved.size
                } else {
                    // The queue may have changed while the radio request
                    // was out — a station landing behind it is the usual
                    // case — so check against what is queued now, not the
                    // snapshot the batch was picked against.
                    val queuedNow = (0 until latestPlayer.mediaItemCount)
                        .map { latestPlayer.getMediaItemAt(it).toSong() }
                    val room = MAX_QUEUED_AUTOPLAY -
                        (latestPlayer.currentMediaItemIndex + 1 until latestPlayer.mediaItemCount)
                            .count { latestPlayer.getMediaItemAt(it).fromAutoplay }
                    val fresh = resolved
                        .filterNot { song -> queuedNow.any { QueueBuilder.isSameRecording(it, song) } }
                        .take(room.coerceAtLeast(0))
                    if (fresh.isNotEmpty()) {
                        val ended = latestPlayer.playbackState == Player.STATE_ENDED
                        latestPlayer.addMediaItems(fresh.map { it.toMediaItem() })
                        if (shouldResumeAutoplay(ended, latestPlayer.playWhenReady, latestPlayer.hasNextMediaItem())) {
                            latestPlayer.seekToNextMediaItem()
                            if (latestPlayer.playbackState == Player.STATE_IDLE) latestPlayer.prepare()
                        }
                        addedCount = fresh.size
                    }
                }
                if (AppSettings.dontRepeatSuggestions.value) sessionSongHistory += resolved
                remaining = MAX_QUEUED_AUTOPLAY -
                    (latestPlayer.currentMediaItemIndex + 1 until latestPlayer.mediaItemCount)
                        .count { latestPlayer.getMediaItemAt(it).fromAutoplay }
                if (remaining <= 0 || addedCount == 0 || ++partialBatches >= 3) {
                    return@launch
                }
                continue
            }

            // Empty and failed responses used to leave [autoplaySeed]
            // latched to this track, suppressing every later callback and
            // leaving AutoPlay visibly on with no queue. While the current
            // item is genuinely the end of the queue, make a delayed fresh
            // request. Keep it bounded: a radio with no usable unique songs
            // must not turn into a permanent background polling loop: it
            // asks again every [AUTOPLAY_WATCHDOG_MS] only while this song
            // plays at the end of the queue, and stops with it.
            val at = latestPlayer.currentMediaItemIndex
            if (at < 0 || at != latestPlayer.mediaItemCount - 1) return@launch
            if (emptyRefreshesRemaining-- > 0) {
                delay(AUTOPLAY_EMPTY_REFRESH_DELAY_MS)
            } else {
                delay(AUTOPLAY_WATCHDOG_MS)
                // Paused: wait for play rather than asking on behalf of nobody.
                while (isActive && player?.playWhenReady == false) delay(AUTOPLAY_WATCHDOG_MS)

            }
            remaining = MAX_QUEUED_AUTOPLAY
        }
    }
}

/**
 * How many AutoPlay tracks the party already has waiting after [videoId],
 * or null outside a party or while its queue does not hold that track yet.
 */
internal fun SessionQueue.partyAutoplayWaiting(party: ListenTogether.State, videoId: String): Int? {
    if (!party.inParty) return null
    if (partyQueueIndexOf(party.queue, party.playback, videoId) < 0) return null
    return partyUpcomingAfter(party.queue, party.playback, videoId).count { it.fromAutoplay }
}

/**
 * Sends [suggestions] to the party and waits for them to come back.
 *
 * A control is a request, not a write, and the server does refuse these: a
 * queue already at its upcoming limit, or a party locked to a host this
 * device is not. The refusal comes back on a frame nothing here is waiting
 * for, so the party's own copy of the queue is the only confirmation — and
 * what this returns.
 *
 * Serialised, and the send-and-wait not cancellable, because a track change
 * cancels the load in flight and starts another: the second used to read
 * the party before the first batch had echoed, find nothing waiting, and
 * send the same station again — every suggestion twice, on every device.
 * Holding the lock until the echo means the next top-up reads a queue that
 * already has these in it, and filters against it.
 */
internal suspend fun SessionQueue.topUpPartyAutoplay(currentId: String, suggestions: List<Song>): Boolean =
    partyAutoplayLock.withLock {
        withContext(NonCancellable) {
            val party = ListenTogether.state.value
            val waiting = partyUpcomingAfter(party.queue, party.playback, currentId)
            val waitingIds = waiting.mapTo(HashSet()) { it.videoId }
            val room = MAX_QUEUED_AUTOPLAY - waiting.count { it.fromAutoplay }
            val fresh = suggestions.filterNot { it.videoId in waitingIds }.take(room.coerceAtLeast(0))
            if (fresh.isEmpty()) return@withContext true
            ListenTogether.queueAdd(fresh.map { it.toPartyTrack(0L) })
            val added = fresh.first().videoId
            withTimeoutOrNull(PARTY_QUEUE_ECHO_TIMEOUT_MS) {
                ListenTogether.state.first { state -> state.queue.items.any { it.videoId == added } }
            } != null
        }
    }

/** Re-arms AutoPlay when an external queue edit empties or shrinks its tail. */
internal fun SessionQueue.refreshAutoplayIfQueueEmpty() {
    val exoPlayer = player ?: return
    if (isQueueUndoRestoring(exoPlayer)) return
    if (shouldBlockAutoplayForPlaylist(exoPlayer)) return
    val aheadNow = (exoPlayer.currentMediaItemIndex + 1 until exoPlayer.mediaItemCount)
        .count { exoPlayer.getMediaItemAt(it).fromAutoplay }
    // Removing some of AutoPlay's tracks leaves a non-empty tail, which the
    // empty-tail check below misses; a shrunken tail needs topping up too.
    val tailShrank = aheadNow < autoplayAheadSeen
    autoplayAheadSeen = aheadNow
    if (!autoplayQueueNeedsRefresh(
            enabled = autoplayEnabled(ListenTogether.state.value),
            repeatAll = exoPlayer.repeatMode == Player.REPEAT_MODE_ALL,
            currentIndex = exoPlayer.currentMediaItemIndex,
            itemCount = exoPlayer.mediaItemCount,
            loadInProgress = autoplayLoadJob?.isActive == true,
        ) && !(tailShrank && aheadNow < MAX_QUEUED_AUTOPLAY &&
            autoplayEnabled(ListenTogether.state.value) &&
            autoplayLoadJob?.isActive != true)
    ) {
        return
    }
    autoplayLoadJob = null
    autoplaySeed = null
    loadAutoplayForCurrentTrack()
}

/**
 * Suppresses AutoPlay completely while a playlist/album has any remaining unplayed songs,
 * while external playlist tracks are still resolving in the background, or while the final
 * song of a playlist is still playing (waiting until [Player.STATE_ENDED] once the playlist finishes).
 */
internal fun SessionQueue.shouldBlockAutoplayForPlaylist(exoPlayer: ExoPlayer): Boolean {
    if (PlaylistAutoplayGate.isResolvingExternalQueue) return true
    if (boundedContextWindow != null && !boundedAutoplayEligible(exoPlayer)) return true
    val curIdx = exoPlayer.currentMediaItemIndex
    if (curIdx >= 0) {
        val hasUpcomingNonAutoplay = (curIdx + 1 until exoPlayer.mediaItemCount)
            .any { !exoPlayer.getMediaItemAt(it).fromAutoplay }
        if (hasUpcomingNonAutoplay) return true
    }
    val currentSong = exoPlayer.currentMediaItem?.toSong()
    val inPlaylistContext = boundedContextWindow != null ||
        currentSong?.playbackSourceType == PlaybackSourceType.BROWSE
    if (inPlaylistContext && exoPlayer.playbackState != Player.STATE_ENDED) {
        return true
    }
    return false
}

internal fun SessionQueue.boundedAutoplayEligible(exoPlayer: ExoPlayer): Boolean {
    val window = boundedContextWindow ?: return true
    val snapshot = boundedContextRegistry.snapshot() ?: return false
    if (snapshot.contextToken != boundedContextToken) return false
    boundedContextAnchor(exoPlayer)?.let { anchor ->
        if (window.currentCanonicalIndex != anchor) window.jumpTo(anchor)
    }
    return BoundedQueuePlanner.autoplayEligible(
        window = window,
        continuationState = snapshot.continuationState,
        repeatAll = exoPlayer.repeatMode == Player.REPEAT_MODE_ALL,
    )
}

/** @see autoplayEnabledFor — shared with the player, which draws the toggle. */
internal fun SessionQueue.autoplayEnabled(party: ListenTogether.State): Boolean =
    AppSettings.appMode.value != com.music.bitchord.data.settings.AppMode.LOCAL_ONLY &&
        autoplayEnabledFor(party, AppSettings.autoplay.value)

internal fun isLocalOnlyQueueMediaId(mediaId: String): Boolean =
    mediaId.startsWith("content://") || mediaId.startsWith("file://")

/**
 * Watches [AppSettings.appMode] and purges any online tracks and online autoplay
 * from the active queue as soon as the app enters Local-only mode.
 */
internal fun SessionQueue.observeAppModeForLocalOnly() {
    scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
        AppSettings.appMode.collect { mode ->
            if (mode == com.music.bitchord.data.settings.AppMode.LOCAL_ONLY) {
                purgeOnlineTracksForLocalOnlyMode()
            }
        }
    }
}

/**
 * Removes all non-local tracks and all autoplay items from the player queue so
 * Local-only mode stays strictly scoped to local device files.
 */
internal fun SessionQueue.purgeOnlineTracksForLocalOnlyMode() {
    autoplayLoadJob?.cancel()
    autoplayLoadJob = null
    autoplaySeed = null

    val exoPlayer = player ?: return
    val currentId = exoPlayer.currentMediaItem?.mediaId
    val currentWasOnline = currentId != null && !isLocalOnlyQueueMediaId(currentId)

    var removedAny = false
    for (index in exoPlayer.mediaItemCount - 1 downTo 0) {
        val item = exoPlayer.getMediaItemAt(index)
        if (item.fromAutoplay || !isLocalOnlyQueueMediaId(item.mediaId)) {
            exoPlayer.removeMediaItem(index)
            removedAny = true
        }
    }

    if (boundedContextToken != null) {
        val hasOnlineInContext = boundedContextRegistry.snapshot()?.songs?.any {
            !isLocalOnlyQueueMediaId(it.videoId)
        } == true
        if (hasOnlineInContext) {
            clearBoundedContext()
            removedAny = true
        }
    }

    if (!removedAny) return

    if (exoPlayer.mediaItemCount == 0) {
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        com.music.bitchord.playback.LastPlayed.clear()
        com.music.bitchord.playback.BoundedContextPersistence.clearImmediately()
    } else {
        if (currentWasOnline) {
            exoPlayer.playWhenReady = false
        }
        saveQueueSnapshotImmediately(exoPlayer)
    }
}

/**
 * Takes back what AutoPlay queued and hasn't played yet — what switching
 * AutoPlay off means for a queue it has already been extending. Removed
 * from the bottom up so the indexes ahead of each removal still hold, and
 * handed back in queue order for the one caller that intends to put them
 * in again.
 */
internal fun SessionQueue.dropAutoplayTracksFromQueue(): List<MediaItem> {
    val exoPlayer = player ?: return emptyList()
    val dropped = mutableListOf<MediaItem>()
    for (index in exoPlayer.mediaItemCount - 1 downTo exoPlayer.currentMediaItemIndex + 1) {
        val item = exoPlayer.getMediaItemAt(index)
        if (!item.fromAutoplay) continue
        dropped += item
        exoPlayer.removeMediaItem(index)
    }
    return dropped.reversed()
}
