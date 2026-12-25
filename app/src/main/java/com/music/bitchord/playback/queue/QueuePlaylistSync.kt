package com.music.bitchord.playback.queue

import android.os.Bundle
import androidx.media3.common.MediaItem
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.model.QueueTier
import com.music.bitchord.playback.EXTRA_PLAYBACK_SOURCE_ID
import com.music.bitchord.playback.EXTRA_PLAYLIST_SYNC_BROWSE_ID
import com.music.bitchord.playback.EXTRA_PLAYLIST_SYNC_KIND
import com.music.bitchord.playback.EXTRA_PLAYLIST_SYNC_ORDERED_IDS
import com.music.bitchord.playback.EXTRA_PLAYLIST_SYNC_REMOVED_SET_ID
import com.music.bitchord.playback.EXTRA_PLAYLIST_SYNC_REMOVED_VIDEO_ID
import com.music.bitchord.playback.QueueShuffle
import com.music.bitchord.playback.QueueWindowEntry
import com.music.bitchord.playback.canonicalIndex
import com.music.bitchord.playback.contextCycleId
import com.music.bitchord.playback.queueTier
import com.music.bitchord.playback.toSong

internal const val PLAYLIST_SYNC_REMOVE = "REMOVE"
internal const val PLAYLIST_SYNC_DELETE = "DELETE"
internal const val PLAYLIST_SYNC_REORDER = "REORDER"

/**
 * Keeps the active playback queue synchronized when the playlist currently being played
 * is edited, reordered, or deleted from elsewhere in the app.
 */
internal fun SessionQueue.applyPlaylistQueueSync(args: Bundle): Boolean {
    if (ListenTogether.state.value.inParty) return false
    val browseId = args.getString(EXTRA_PLAYLIST_SYNC_BROWSE_ID)?.takeIf { it.isNotBlank() } ?: return false
    val kind = args.getString(EXTRA_PLAYLIST_SYNC_KIND)?.takeIf { it.isNotBlank() } ?: return false
    val exo = player ?: return false
    if (exo.mediaItemCount == 0) return false

    val normalizedTarget = normalizePlaylistBrowseId(browseId)
    val matchesActiveContext = boundedContextSource?.id?.let(::normalizePlaylistBrowseId) == normalizedTarget ||
        (0 until exo.mediaItemCount).any { idx ->
            val item = exo.getMediaItemAt(idx)
            item.queueTier == QueueTier.CONTEXT &&
                item.mediaMetadata.extras?.getString(EXTRA_PLAYBACK_SOURCE_ID)
                    ?.let(::normalizePlaylistBrowseId) == normalizedTarget
        }
    if (!matchesActiveContext) return false

    return when (kind) {
        PLAYLIST_SYNC_REMOVE -> syncRemovedPlaylistTrack(
            exo = exo,
            normalizedTarget = normalizedTarget,
            videoId = args.getString(EXTRA_PLAYLIST_SYNC_REMOVED_VIDEO_ID).orEmpty(),
            setVideoId = args.getString(EXTRA_PLAYLIST_SYNC_REMOVED_SET_ID),
        )
        PLAYLIST_SYNC_DELETE -> syncDeletedPlaylist(exo, normalizedTarget)
        PLAYLIST_SYNC_REORDER -> syncReorderedPlaylist(
            exo = exo,
            normalizedTarget = normalizedTarget,
            orderedIds = args.getStringArrayList(EXTRA_PLAYLIST_SYNC_ORDERED_IDS).orEmpty(),
        )
        else -> false
    }
}

private fun SessionQueue.syncRemovedPlaylistTrack(
    exo: androidx.media3.exoplayer.ExoPlayer,
    normalizedTarget: String,
    videoId: String,
    setVideoId: String?,
): Boolean {
    if (videoId.isBlank()) return false
    val current = exo.currentMediaItemIndex
    val window = boundedContextWindow
    var removedAny = false
    var removedCanonicalIndex: Int? = null

    // Remove matching upcoming CONTEXT rows belonging to this playlist across active and
    // materialized Repeat-All next-cycle slices.
    val toRemove = ArrayList<Int>()
    for (i in (current + 1) until exo.mediaItemCount) {
        val item = exo.getMediaItemAt(i)
        if (item.queueTier != QueueTier.CONTEXT) continue
        val itemSourceId = item.mediaMetadata.extras?.getString(EXTRA_PLAYBACK_SOURCE_ID)
            ?.let(::normalizePlaylistBrowseId)
        if (itemSourceId != null && itemSourceId != normalizedTarget) continue
        val song = item.toSong()
        val canonical = item.canonicalIndex
        val matches = if (removedCanonicalIndex != null && canonical != null) {
            canonical == removedCanonicalIndex
        } else if (!setVideoId.isNullOrBlank() && !song.setVideoId.isNullOrBlank()) {
            song.setVideoId == setVideoId
        } else {
            item.mediaId == videoId
        }
        if (!matches) continue
        if (removedCanonicalIndex == null && canonical != null) removedCanonicalIndex = canonical
        toRemove += i
        if (window != null && canonical != null) {
            val cycle = item.contextCycleId ?: window.cycleId
            window.exclude(QueueWindowEntry(canonical, cycle))
        }
        // Without a canonical index (unbounded playlist), remove only the first matching copy.
        if (removedCanonicalIndex == null) break
    }

    if (toRemove.isNotEmpty()) {
        invalidateQueueUndo()
        for (idx in toRemove.asReversed()) {
            exo.removeMediaItem(idx)
        }
        removedAny = true
    }

    // Also exclude an unmaterialized canonical occurrence (and next Repeat-All cycle) in boundedContextRegistry.
    if (window != null) {
        val snapshot = boundedContextRegistry.snapshot()
        if (snapshot != null && snapshot.contextToken == boundedContextToken) {
            val canonicalIdx = removedCanonicalIndex ?: snapshot.songs.indexOfFirst { s ->
                if (!setVideoId.isNullOrBlank() && !s.setVideoId.isNullOrBlank()) {
                    s.setVideoId == setVideoId
                } else {
                    s.videoId == videoId
                }
            }
            if (canonicalIdx >= 0) {
                if (window.exclude(QueueWindowEntry(canonicalIdx, window.cycleId))) removedAny = true
                if (window.cycleId < Long.MAX_VALUE) {
                    window.exclude(QueueWindowEntry(canonicalIdx, window.cycleId + 1L))
                }
            }
        }
    }

    if (removedAny) saveQueueSnapshotImmediately(exo)
    return removedAny
}

private fun SessionQueue.syncDeletedPlaylist(
    exo: androidx.media3.exoplayer.ExoPlayer,
    normalizedTarget: String,
): Boolean {
    var updated = false
    if (boundedContextSource?.id?.let(::normalizePlaylistBrowseId) == normalizedTarget) {
        boundedContinuationJob?.cancel()
        boundedContinuationJob = null
        boundedContextWindow = null
        boundedContextToken = null
        boundedContextRequest = null
        boundedContextSource = boundedContextSource?.copy(id = null)
        updated = true
    }
    for (i in 0 until exo.mediaItemCount) {
        val item = exo.getMediaItemAt(i)
        val extras = item.mediaMetadata.extras ?: continue
        val itemSourceId = extras.getString(EXTRA_PLAYBACK_SOURCE_ID)
            ?.let(::normalizePlaylistBrowseId)
        if (itemSourceId != normalizedTarget) continue
        val nextExtras = Bundle(extras).apply { remove(EXTRA_PLAYBACK_SOURCE_ID) }
        val nextMeta = item.mediaMetadata.buildUpon().setExtras(nextExtras).build()
        if (!updated) invalidateQueueUndo()
        exo.replaceMediaItem(i, item.buildUpon().setMediaMetadata(nextMeta).build())
        updated = true
    }
    if (updated) saveQueueSnapshotImmediately(exo)
    return updated
}

private fun SessionQueue.syncReorderedPlaylist(
    exo: androidx.media3.exoplayer.ExoPlayer,
    normalizedTarget: String,
    orderedIds: List<String>,
): Boolean {
    if (orderedIds.size < 2) return false
    // Preserve every occurrence's rank so duplicate videoIds in a playlist do not collapse.
    val ranksById = HashMap<String, ArrayList<Int>>(orderedIds.size)
    orderedIds.forEachIndexed { idx, id ->
        ranksById.getOrPut(id) { ArrayList(1) }.add(idx)
    }

    // Always synchronize the full boundedContextWindow (including when shuffle is active or
    // playback is at the tail) so unshuffling, top-ups, and Repeat-All follow the new order.
    val window = boundedContextWindow
    var windowChanged = false
    var rankByCanonical: Map<Int, Int>? = null
    if (window != null) {
        val snapshot = boundedContextRegistry.snapshot()
        if (snapshot != null && snapshot.contextToken == boundedContextToken) {
            val rankCursors = HashMap<String, Int>(ranksById.size)
            val canonicalMap = HashMap<Int, Int>(snapshot.songs.size)
            snapshot.songs.forEachIndexed { cIdx, song ->
                val list = ranksById[song.videoId] ?: return@forEachIndexed
                val cursor = rankCursors[song.videoId] ?: 0
                val rank = list.getOrElse(cursor) { list.last() }
                rankCursors[song.videoId] = cursor + 1
                canonicalMap[cIdx] = rank
            }
            rankByCanonical = canonicalMap
            windowChanged = window.reorderUpcomingByRank(canonicalMap)
        }
    }

    if (QueueShuffle.enabled.value) {
        if (windowChanged) saveQueueSnapshotImmediately(exo)
        return windowChanged
    }

    val current = exo.currentMediaItemIndex
    val start = current + 1
    if (start >= exo.mediaItemCount) {
        if (windowChanged) saveQueueSnapshotImmediately(exo)
        return windowChanged
    }

    val upcoming = (start until exo.mediaItemCount).map(exo::getMediaItemAt)
    val contextPositions = upcoming.indices.filter { idx ->
        val item = upcoming[idx]
        if (item.queueTier != QueueTier.CONTEXT) return@filter false
        val srcId = item.mediaMetadata.extras?.getString(EXTRA_PLAYBACK_SOURCE_ID)
            ?.let(::normalizePlaylistBrowseId)
        srcId == null || srcId == normalizedTarget
    }
    // Sort CONTEXT positions within each Repeat-All cycle independently so active-cycle and
    // next-cycle slices never interleave or cross APPEND_QUEUE items between cycles.
    val rebuilt = upcoming.toMutableList()
    val positionsByCycle = contextPositions.groupBy { upcoming[it].contextCycleId }
    positionsByCycle.forEach { (cycleId, cyclePositions) ->
        if (cyclePositions.size < 2) return@forEach
        // For unbounded queues without canonicalIndex, offset cursors by occurrences already
        // in 0..current of this same cycle so duplicate videoIds stay aligned with the full list.
        val cycleCursors = HashMap<String, Int>(cyclePositions.size)
        for (i in 0..current.coerceAtMost(exo.mediaItemCount - 1)) {
            val past = exo.getMediaItemAt(i)
            if (past.queueTier == QueueTier.CONTEXT && past.contextCycleId == cycleId) {
                val srcId = past.mediaMetadata.extras?.getString(EXTRA_PLAYBACK_SOURCE_ID)
                    ?.let(::normalizePlaylistBrowseId)
                if (srcId == null || srcId == normalizedTarget) {
                    cycleCursors[past.mediaId] = (cycleCursors[past.mediaId] ?: 0) + 1
                }
            }
        }
        val rankedCycle = cyclePositions.map { pos ->
            val item = upcoming[pos]
            val canonicalRank = item.canonicalIndex?.let { rankByCanonical?.get(it) }
            val rank = canonicalRank ?: run {
                val list = ranksById[item.mediaId]
                if (list != null) {
                    val cursor = cycleCursors[item.mediaId] ?: 0
                    cycleCursors[item.mediaId] = cursor + 1
                    list.getOrElse(cursor) { list.last() }
                } else {
                    Int.MAX_VALUE
                }
            }
            item to rank
        }.sortedBy { it.second }
        cyclePositions.forEachIndexed { slot, pos -> rebuilt[pos] = rankedCycle[slot].first }
    }

    val playerChanged = if (rebuilt != upcoming) {
        invalidateQueueUndo()
        QueueShuffle.replaceChanged(exo, start, exo.mediaItemCount, rebuilt)
    } else false
    if (!playerChanged && !windowChanged) return false
    saveQueueSnapshotImmediately(exo)
    return true
}

private fun normalizePlaylistBrowseId(id: String): String =
    id.removePrefix("local:playlist:").removePrefix("VL")
