package com.music.bitchord.data.playlist

import com.music.bitchord.data.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaylistChronologyTest {
    private fun song(id: String, entry: String = "entry-$id") =
        Song(videoId = id, title = id, artist = "Artist", thumbnailUrl = null, setVideoId = entry)

    @Test
    fun `first snapshot preserves server order as a chronology baseline`() {
        val first = preservePlaylistAddedOrder(null, listOf(song("new"), song("middle"), song("old")))
        assertEquals(listOf("new", "middle", "old"),
            first.sortedByDescending { it.playlistAddedOrdinal }.map { it.videoId })
        assertEquals(listOf("old", "middle", "new"),
            first.sortedBy { it.playlistAddedOrdinal }.map { it.videoId })
    }

    @Test
    fun `new additions sort above earlier songs even if the server places them elsewhere`() {
        val existing = preservePlaylistAddedOrder(null, listOf(song("bye-bye"), song("dragon-ball")))
        val refreshed = preservePlaylistAddedOrder(existing,
            listOf(song("lemonade"), song("bye-bye"), song("dragon-ball"), song("deserve")))
        assertEquals(listOf("lemonade", "deserve"), refreshed
            .sortedByDescending { it.playlistAddedOrdinal }.take(2).map { it.videoId })
        assertEquals("dragon-ball", refreshed.minBy { it.playlistAddedOrdinal!! }.videoId)
    }

    @Test
    fun `reordering and metadata refresh retain the original insertion ranks`() {
        val original = preservePlaylistAddedOrder(null, listOf(song("A"), song("B")))
        val reordered = preservePlaylistAddedOrder(original, listOf(song("B").copy(title = "new title"), song("A")))
        assertEquals(original.associate { it.videoId to it.playlistAddedOrdinal },
            reordered.associate { it.videoId to it.playlistAddedOrdinal })
    }

    @Test
    fun `duplicates by recording have independent insertion ranks`() {
        val old = preservePlaylistAddedOrder(null, listOf(song("same", "first")))
        val now = preservePlaylistAddedOrder(old, listOf(song("same", "second"), song("same", "first")))
        assertEquals(2, now.size)
        assertTrue(now[0].playlistAddedOrdinal!! > now[1].playlistAddedOrdinal!!)
    }

    @Test
    fun `old schema snapshots with missing sequence are upgraded without dropping tracks`() {
        val legacy = listOf(song("A"), song("B"), song("C"))
        val migrated = preservePlaylistAddedOrder(legacy, legacy)
        assertEquals(listOf(3L, 2L, 1L), migrated.map { it.playlistAddedOrdinal })
    }

    @Test
    fun `oldest-first user playlists baseline oldest as 1 and newest as N`() {
        val first = preservePlaylistAddedOrder(
            previous = null,
            incoming = listOf(song("oldest"), song("middle"), song("newest")),
            newestFirst = false,
        )
        assertEquals(listOf(1L, 2L, 3L), first.map { it.playlistAddedOrdinal })
        assertEquals(
            listOf("newest", "middle", "oldest"),
            first.sortedByDescending { it.playlistAddedOrdinal }.map { it.videoId },
        )
    }

    @Test
    fun `oldest-first user playlists preserve order on multi-track tail appends and head prepends`() {
        val existing = preservePlaylistAddedOrder(
            previous = null,
            incoming = listOf(song("oldest"), song("second")),
            newestFirst = false,
        )
        val appended = preservePlaylistAddedOrder(
            previous = existing,
            incoming = listOf(song("oldest"), song("second"), song("third"), song("fourth")),
            newestFirst = false,
        )
        assertEquals(listOf(1L, 2L, 3L, 4L), appended.map { it.playlistAddedOrdinal })

        // If user switches playlist to "Newest first" on YouTube, head-prepended tracks still rank newest.
        val prepended = preservePlaylistAddedOrder(
            previous = existing,
            incoming = listOf(song("newest-top"), song("earlier-top"), song("oldest"), song("second")),
            newestFirst = false,
        )
        assertEquals(
            listOf("newest-top", "earlier-top", "second", "oldest"),
            prepended.sortedByDescending { it.playlistAddedOrdinal }.map { it.videoId },
        )
    }

    @Test
    fun `duplicate server copies consume null setVideoId baseline at most once`() {
        val baseline = listOf(
            Song(videoId = "dup", title = "Dup", artist = "Artist", thumbnailUrl = null, setVideoId = null, playlistAddedOrdinal = 10L),
        )
        val incoming = listOf(song("dup", "s1"), song("dup", "s2"))
        val result = preservePlaylistAddedOrder(baseline, incoming, newestFirst = false)
        assertEquals(2, result.size)
        assertEquals(10L, result[0].playlistAddedOrdinal)
        assertEquals(11L, result[1].playlistAddedOrdinal)

        // Null-setVideoId row + resolved server duplicate in incoming must also receive distinct ordinals.
        val mixedIncoming = listOf(
            Song(videoId = "dup", title = "Dup", artist = "Artist", thumbnailUrl = null, setVideoId = null),
            song("dup", "s2"),
        )
        val mixedResult = preservePlaylistAddedOrder(baseline, mixedIncoming, newestFirst = false)
        assertEquals(listOf(10L, 11L), mixedResult.map { it.playlistAddedOrdinal })
    }
}
