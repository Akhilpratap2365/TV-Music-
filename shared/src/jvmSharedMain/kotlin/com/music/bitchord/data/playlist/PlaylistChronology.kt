package com.music.bitchord.data.playlist

import com.music.bitchord.data.model.Song

/**
 * Stable, cache-local insertion order, not an invented date. Playlist browse
 * rows do not contain an added-at timestamp. Existing entries retain their
 * sequence even if YouTube changes its custom row order. Unseen entries
 * receive newer sequence numbers, preserving their relative server order.
 *
 * First snapshots use their received order as a best-effort baseline:
 * - [newestFirst] = `true` (Liked Music `VLLM`): first row newest, last oldest.
 * - [newestFirst] = `false` (user playlists): first row oldest, last newest.
 */
fun preservePlaylistAddedOrder(
    previous: List<Song>?,
    incoming: List<Song>,
    newestFirst: Boolean = true,
): List<Song> {
    if (previous.isNullOrEmpty()) {
        return incoming.mapIndexed { index, song ->
            val fallback = if (newestFirst) (incoming.size - index).toLong() else (index + 1).toLong()
            song.copy(playlistAddedOrdinal = song.playlistAddedOrdinal ?: fallback)
        }
    }
    val baseline = previous.mapIndexed { index, song ->
        val fallback = if (newestFirst) (previous.size - index).toLong() else (index + 1).toLong()
        song.copy(playlistAddedOrdinal = song.playlistAddedOrdinal ?: fallback)
    }
    val known = baseline
        .filter { !it.setVideoId.isNullOrBlank() }
        .associateBy(::playlistEntryKey)
    val knownWithoutSetId = HashMap<String, ArrayDeque<Long>>()
    for (song in baseline) {
        if (song.setVideoId.isNullOrBlank()) {
            val ord = song.playlistAddedOrdinal ?: continue
            knownWithoutSetId.getOrPut(song.videoId) { ArrayDeque() }.addLast(ord)
        }
    }
    // Resolve exact setVideoId matches first, then consume each null-setVideoId
    // baseline ordinal at most once so duplicate rows (with or without setVideoId)
    // never collapse onto the same ordinal.
    val resolvedOrdinals = arrayOfNulls<Long>(incoming.size)
    for (i in incoming.indices) {
        val song = incoming[i]
        if (song.setVideoId.isNullOrBlank()) continue
        val exact = known[playlistEntryKey(song)]?.playlistAddedOrdinal
        if (exact != null) {
            resolvedOrdinals[i] = exact
        }
    }
    for (i in incoming.indices) {
        if (resolvedOrdinals[i] != null) continue
        val queue = knownWithoutSetId[incoming[i].videoId]
        if (!queue.isNullOrEmpty()) {
            resolvedOrdinals[i] = queue.removeFirst()
        }
    }

    var highest = baseline.maxOfOrNull { it.playlistAddedOrdinal ?: 0L } ?: 0L
    if (newestFirst) {
        // Liked Music lists recent additions before older entries.
        for (i in (incoming.size - 1) downTo 0) {
            if (resolvedOrdinals[i] == null) {
                resolvedOrdinals[i] = ++highest
            }
        }
    } else {
        val firstKnownIndex = resolvedOrdinals.indexOfFirst { it != null }
        if (firstKnownIndex < 0) {
            for (i in incoming.indices) {
                resolvedOrdinals[i] = ++highest
            }
        } else {
            // Tail-appended tracks (standard YouTube Music playlist order): forward order, last = newest.
            for (i in (firstKnownIndex + 1) until incoming.size) {
                if (resolvedOrdinals[i] == null) {
                    resolvedOrdinals[i] = ++highest
                }
            }
            // Head-prepended tracks (if user configured YouTube playlist as "Newest first"): reverse order, index 0 = newest.
            for (i in (firstKnownIndex - 1) downTo 0) {
                if (resolvedOrdinals[i] == null) {
                    resolvedOrdinals[i] = ++highest
                }
            }
        }
    }
    return incoming.mapIndexed { index, song ->
        song.copy(playlistAddedOrdinal = resolvedOrdinals[index])
    }
}
