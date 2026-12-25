package com.music.bitchord.data.playlist

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.Song

/** Where a locally confirmed addition belongs when reconciling against an eventually-consistent server. */
enum class PlaylistInsertPosition {
    HEAD,
    TAIL,
}

/**
 * A confirmed local playlist edit kept briefly while YouTube Music's eventually-consistent
 * browse feeds catch up. Automatically settles as soon as the server reflects the edit,
 * or expires after its TTL so external edits on other devices always remain authoritative.
 */
sealed interface PendingPlaylistMutation {
    val videoId: String
    val confirmedAtMs: Long
    val mutationKey: String

    data class Added(
        val song: Song,
        override val confirmedAtMs: Long,
        val position: PlaylistInsertPosition,
    ) : PendingPlaylistMutation {
        override val videoId: String get() = song.videoId
        override val mutationKey: String get() = playlistEntryKey(song)
    }

    data class Removed(
        override val videoId: String,
        val setVideoId: String?,
        override val confirmedAtMs: Long,
        val count: Int = 1,
    ) : PendingPlaylistMutation {
        override val mutationKey: String
            get() = setVideoId?.takeIf(String::isNotBlank)?.let { "entry:$it" } ?: "video:$videoId"
    }
}

data class ReconciledPlaylist(
    val songs: List<Song>,
    val remainingPending: Map<String, PendingPlaylistMutation>,
)

/**
 * Whether [browseId]'s natural server/storage order lists newest additions first (index 0).
 * Liked Music (`VLLM`), offline Liked songs, and Spotify Liked Songs are newest-first;
 * standard user playlists append additions at the end (oldest-first).
 */
fun isNewestFirstPlaylist(browseId: String): Boolean =
    browseId == YtMusicRepository.LIKED_MUSIC ||
        browseId == "local:offline:liked" ||
        browseId == "spotify:playlist:liked"

/**
 * Records a confirmed local [mutation] into [current], resolving any opposite pending entry
 * for the same track/slot so rapid Like -> Unlike -> Like sequences stay coherent.
 */
fun recordPendingMutation(
    current: Map<String, PendingPlaylistMutation>,
    mutation: PendingPlaylistMutation,
): Map<String, PendingPlaylistMutation> {
    val next = LinkedHashMap(current)
    when (mutation) {
        is PendingPlaylistMutation.Added -> {
            val addSetId = mutation.song.setVideoId?.takeIf(String::isNotBlank)
            val nullRemovedKey = "video:${mutation.videoId}"
            val existingNullRemoved = next[nullRemovedKey] as? PendingPlaylistMutation.Removed
            if (existingNullRemoved != null && existingNullRemoved.setVideoId.isNullOrBlank()) {
                if (existingNullRemoved.count > 1) {
                    next[nullRemovedKey] = existingNullRemoved.copy(count = existingNullRemoved.count - 1)
                } else {
                    next.remove(nullRemovedKey)
                }
            }
            if (addSetId != null) {
                next.entries.removeIf { (_, existing) ->
                    existing is PendingPlaylistMutation.Removed &&
                        existing.videoId == mutation.videoId &&
                        existing.setVideoId == addSetId
                }
            }
            // Replace any earlier pending add for the same videoId when adding without setVideoId
            // (e.g., VLLM like) so duplicate rows are never injected.
            if (addSetId == null) {
                next.entries.removeIf { (_, existing) ->
                    existing is PendingPlaylistMutation.Added && existing.videoId == mutation.videoId
                }
            }
            next[mutation.mutationKey] = mutation
        }
        is PendingPlaylistMutation.Removed -> {
            val removeSetId = mutation.setVideoId?.takeIf(String::isNotBlank)
            val hadMatchingAdd = next.entries.removeIf { (_, existing) ->
                existing is PendingPlaylistMutation.Added &&
                    existing.videoId == mutation.videoId &&
                    (removeSetId == null || existing.song.setVideoId.isNullOrBlank() || existing.song.setVideoId == removeSetId)
            }
            if (removeSetId != null) {
                val nullRemovedKey = "video:${mutation.videoId}"
                val existingNullRemoved = next[nullRemovedKey] as? PendingPlaylistMutation.Removed
                if (existingNullRemoved != null && existingNullRemoved.setVideoId.isNullOrBlank()) {
                    if (existingNullRemoved.count > 1) {
                        next[nullRemovedKey] = existingNullRemoved.copy(count = existingNullRemoved.count - 1)
                    } else {
                        next.remove(nullRemovedKey)
                    }
                }
                next[mutation.mutationKey] = mutation
            } else {
                val existingNullRemoved = next[mutation.mutationKey] as? PendingPlaylistMutation.Removed
                val mergedCount = if (existingNullRemoved != null && existingNullRemoved.setVideoId.isNullOrBlank()) {
                    if (hadMatchingAdd) existingNullRemoved.count else existingNullRemoved.count + mutation.count.coerceAtLeast(1)
                } else {
                    mutation.count.coerceAtLeast(1)
                }
                next[mutation.mutationKey] = if (mergedCount == mutation.count) {
                    mutation
                } else {
                    mutation.copy(count = mergedCount)
                }
            }
        }
    }
    return next
}

private fun PendingPlaylistMutation.Added.presentIn(
    videoIds: Set<String>,
    setVideoIds: Set<String>,
): Boolean {
    val targetSetId = song.setVideoId?.takeIf(String::isNotBlank)
    // HEAD additions (Liked Music VLLM) are keyed by videoId — a track liked while viewing
    // another playlist may have carried that other playlist's setVideoId.
    if (position == PlaylistInsertPosition.HEAD || targetSetId == null) {
        return song.videoId in videoIds
    }
    return targetSetId in setVideoIds
}

/**
 * Removes one entry from [rows] matching [setVideoId] when present, otherwise
 * removing a single row matching [videoId] (preferring a row without a
 * `setVideoId`, e.g. a newly added or freshly seeded track). Returns the
 * updated list and the removed index (`-1` if not found).
 */
fun removePlaylistEntry(
    rows: List<Song>,
    videoId: String,
    setVideoId: String? = null,
): Pair<List<Song>, Int> {
    val cleanSetId = setVideoId?.takeIf(String::isNotBlank)
    val exactIndex = if (cleanSetId != null) {
        rows.indexOfFirst { it.setVideoId == cleanSetId }
    } else {
        -1
    }
    val removeIndex = if (exactIndex >= 0) {
        exactIndex
    } else {
        rows.indexOfFirst { it.videoId == videoId && it.setVideoId.isNullOrBlank() }
            .takeIf { it >= 0 }
            ?: rows.indexOfFirst { it.videoId == videoId }
    }
    if (removeIndex < 0) return rows to -1
    val next = ArrayList<Song>(rows.size - 1)
    for (i in rows.indices) {
        if (i != removeIndex) next.add(rows[i])
    }
    return next to removeIndex
}

/**
 * Pure read-only overlay of active [pending] mutations over [mergedSongs], used
 * for progressive first-load page emits and pre-lock previews without settling
 * or mutating any pending ledger entries.
 */
fun applyPendingPlaylistOverlay(
    mergedSongs: List<Song>,
    pending: Map<String, PendingPlaylistMutation>,
    nowMs: Long,
    ttlMs: Long,
): List<Song> = reconcilePlaylistWithPendingMutations(
    mergedSongs = mergedSongs,
    pending = pending,
    nowMs = nowMs,
    ttlMs = ttlMs,
    serverIsComplete = false,
    fetchedServerSongs = emptyList(),
).songs

/**
 * Reconciles [mergedSongs] (either a complete server scan, a Page-1 head-merged snapshot,
 * or a Library preview) against confirmed local [pending] mutations.
 *
 * Settlement (deciding that YouTube Music has caught up) is checked strictly against
 * [fetchedServerSongs] — never against cached tail rows — while protection (injecting
 * missing confirmed adds and filtering stale confirmed removals) is applied to [mergedSongs].
 */
fun reconcilePlaylistWithPendingMutations(
    mergedSongs: List<Song>,
    pending: Map<String, PendingPlaylistMutation>,
    nowMs: Long,
    ttlMs: Long,
    serverIsComplete: Boolean,
    fetchedServerSongs: List<Song> = mergedSongs,
): ReconciledPlaylist {
    if (pending.isEmpty()) return ReconciledPlaylist(mergedSongs, emptyMap())

    val active = LinkedHashMap<String, PendingPlaylistMutation>(pending.size)
    for ((k, m) in pending) {
        val age = nowMs - m.confirmedAtMs
        if (age in 0L..ttlMs) {
            active[k] = m
        }
    }
    if (active.isEmpty()) return ReconciledPlaylist(mergedSongs, emptyMap())

    val fetchedVideoIds = fetchedServerSongs.mapTo(HashSet(fetchedServerSongs.size)) { it.videoId }
    val fetchedSetVideoIds = fetchedServerSongs.mapNotNullTo(HashSet()) { it.setVideoId?.takeIf(String::isNotBlank) }
    val mergedSetVideoIds = mergedSongs.mapNotNullTo(HashSet()) { it.setVideoId?.takeIf(String::isNotBlank) }

    val remaining = LinkedHashMap<String, PendingPlaylistMutation>(active.size)
    val removedVideoIdCounts = HashMap<String, Int>()
    val removedSetVideoIds = HashSet<String>()
    val fallbackNullSetVideoIds = HashMap<String, Int>()
    val activeAddedNullSetVideoIds = active.values
        .filterIsInstance<PendingPlaylistMutation.Added>()
        .filter { it.song.setVideoId.isNullOrBlank() }
        .mapTo(HashSet()) { it.videoId }

    for ((key, mutation) in active) {
        if (mutation is PendingPlaylistMutation.Removed) {
            val targetSetId = mutation.setVideoId?.takeIf(String::isNotBlank)
            val stillOnServer = if (targetSetId != null) {
                targetSetId in fetchedSetVideoIds
            } else {
                mutation.videoId in fetchedVideoIds
            }
            if (targetSetId != null) {
                removedSetVideoIds.add(targetSetId)
                // A cached row added without a server-returned setVideoId must still be
                // filtered when a subsequent removal resolves its real setVideoId — unless
                // a newer pending null-setVideoId add intentionally re-added this videoId.
                if (targetSetId !in mergedSetVideoIds && mutation.videoId !in activeAddedNullSetVideoIds) {
                    fallbackNullSetVideoIds[mutation.videoId] =
                        (fallbackNullSetVideoIds[mutation.videoId] ?: 0) + 1
                }
            } else {
                val dropCount = mutation.count.coerceAtLeast(1)
                removedVideoIdCounts[mutation.videoId] =
                    (removedVideoIdCounts[mutation.videoId] ?: 0) + dropCount
            }
            if (stillOnServer || !serverIsComplete) {
                remaining[key] = mutation
            }
        }
    }

    fun filterRemoved(rows: List<Song>, includeFallbackNullSet: Boolean): List<Song> {
        if (removedVideoIdCounts.isEmpty() && removedSetVideoIds.isEmpty() &&
            (!includeFallbackNullSet || fallbackNullSetVideoIds.isEmpty())
        ) {
            return rows
        }
        val remainingVideoDrops = if (removedVideoIdCounts.isEmpty()) null else HashMap(removedVideoIdCounts)
        val remainingNullDrops = if (!includeFallbackNullSet || fallbackNullSetVideoIds.isEmpty()) {
            null
        } else {
            HashMap(fallbackNullSetVideoIds)
        }
        // First drop exact setVideoId matches and null-setVideoId rows for duplicate-safe removals.
        val dropIndices = BooleanArray(rows.size)
        for (i in rows.indices) {
            val song = rows[i]
            when {
                song.setVideoId != null && song.setVideoId in removedSetVideoIds -> {
                    dropIndices[i] = true
                }
                remainingVideoDrops != null &&
                    song.setVideoId.isNullOrBlank() &&
                    (remainingVideoDrops[song.videoId] ?: 0) > 0 -> {
                    val count = remainingVideoDrops[song.videoId] ?: 0
                    dropIndices[i] = true
                    if (count == 1) remainingVideoDrops.remove(song.videoId)
                    else remainingVideoDrops[song.videoId] = count - 1
                }
                remainingNullDrops != null &&
                    song.setVideoId.isNullOrBlank() &&
                    (remainingNullDrops[song.videoId] ?: 0) > 0 -> {
                    val count = remainingNullDrops[song.videoId] ?: 0
                    dropIndices[i] = true
                    if (count == 1) remainingNullDrops.remove(song.videoId)
                    else remainingNullDrops[song.videoId] = count - 1
                }
            }
        }
        if (remainingVideoDrops != null && remainingVideoDrops.isNotEmpty()) {
            for (i in rows.indices) {
                if (dropIndices[i]) continue
                val song = rows[i]
                val count = remainingVideoDrops[song.videoId] ?: 0
                if (count > 0) {
                    dropIndices[i] = true
                    if (count == 1) remainingVideoDrops.remove(song.videoId)
                    else remainingVideoDrops[song.videoId] = count - 1
                }
            }
        }
        val out = ArrayList<Song>(rows.size)
        for (i in rows.indices) {
            if (!dropIndices[i]) out.add(rows[i])
        }
        return out
    }

    val filtered = filterRemoved(mergedSongs, includeFallbackNullSet = true)

    // Check Added settlement strictly against server rows that survive active Removed
    // mutations so a rapid Remove(set1) -> Re-add(setVideoId=null) never falsely settles
    // against the stale removed row on YouTube's server and disappears.
    val survivingFetched = filterRemoved(fetchedServerSongs, includeFallbackNullSet = false)
    val survivingFetchedVideoIds = survivingFetched.mapTo(HashSet(survivingFetched.size)) { it.videoId }
    val survivingFetchedSetVideoIds = survivingFetched.mapNotNullTo(HashSet()) { it.setVideoId?.takeIf(String::isNotBlank) }

    val filteredVideoIds = filtered.mapTo(HashSet(filtered.size)) { it.videoId }
    val filteredSetVideoIds = filtered.mapNotNullTo(HashSet()) { it.setVideoId?.takeIf(String::isNotBlank) }

    val headAdds = ArrayList<PendingPlaylistMutation.Added>()
    val tailAdds = ArrayList<PendingPlaylistMutation.Added>()

    for ((key, mutation) in active) {
        if (mutation is PendingPlaylistMutation.Added) {
            val confirmedOnServer = mutation.presentIn(survivingFetchedVideoIds, survivingFetchedSetVideoIds)
            if (confirmedOnServer) continue
            remaining[key] = mutation
            val alreadyInMerged = mutation.presentIn(filteredVideoIds, filteredSetVideoIds)
            if (!alreadyInMerged) {
                when (mutation.position) {
                    PlaylistInsertPosition.HEAD -> headAdds.add(mutation)
                    PlaylistInsertPosition.TAIL -> tailAdds.add(mutation)
                }
            }
        }
    }

    if (headAdds.isEmpty() && tailAdds.isEmpty()) {
        return ReconciledPlaylist(filtered, remaining)
    }

    headAdds.sortByDescending { it.confirmedAtMs }
    tailAdds.sortBy { it.confirmedAtMs }

    val result = ArrayList<Song>(headAdds.size + filtered.size + tailAdds.size)
    headAdds.forEach { result.add(it.song) }
    result.addAll(filtered)
    tailAdds.forEach { result.add(it.song) }
    return ReconciledPlaylist(result, remaining)
}
