package com.music.bitchord

import com.music.bitchord.data.LocalArtwork
import com.music.bitchord.data.LocalGroup
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.OfflinePlaylist
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.toGroup
import com.music.bitchord.download.DownloadedCollection
import com.music.bitchord.ui.graphics.isKnownMissingArtwork
import com.music.bitchord.ui.graphics.takeIfKnownArtwork
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ArtworkFlickerGuardTest {

    private var previousPredicate: ((String) -> Boolean)? = null

    @Before
    fun setUp() {
        previousPredicate = isKnownMissingArtwork
        LocalArtwork.clearKnownMissingForTest()
        LocalGroups.clearCaches()
        isKnownMissingArtwork = LocalArtwork::isKnownMissing
    }

    @After
    fun tearDown() {
        LocalArtwork.clearKnownMissingForTest()
        LocalGroups.clearCaches()
        previousPredicate?.let { isKnownMissingArtwork = it }
    }

    private fun localSong(id: String, cover: String?, album: String? = null, dateAdded: Long = 100L) = Song(
        videoId = "local:$id",
        title = "Track $id",
        artist = "Artist",
        albumName = album,
        thumbnailUrl = cover,
        localAlbumArtwork = cover,
        localUri = "content://media/external/audio/media/$id",
        localPath = "/storage/emulated/0/Music/Test/$id.mp3",
        localDateAddedSeconds = dateAdded,
    )

    @Test
    fun takeIfKnownArtworkFiltersBlankAndKnownMissingUrls() {
        val missing = "localcover:r3:1:100|embedded%3A1"
        val present = "localcover:r3:2:200|embedded%3A2"
        LocalArtwork.markKnownMissingForTest(missing)

        assertNull((null as String?).takeIfKnownArtwork())
        assertNull("".takeIfKnownArtwork())
        assertNull("   ".takeIfKnownArtwork())
        assertNull(missing.takeIfKnownArtwork())
        assertEquals(present, present.takeIfKnownArtwork())
    }

    @Test
    fun collageCoversCacheRefreshesAutomaticallyWhenUrlBecomesKnownMissing() {
        val c1 = "localcover:r3:1:1|a"
        val c2 = "localcover:r3:2:2|b"
        val c3 = "localcover:r3:3:3|c"
        val c4 = "localcover:r3:4:4|d"
        val c5 = "localcover:r3:5:5|e"
        val songs = listOf(
            localSong("1", c1, dateAdded = 500L),
            localSong("2", c2, dateAdded = 400L),
            localSong("3", c3, dateAdded = 300L),
            localSong("4", c4, dateAdded = 200L),
            localSong("5", c5, dateAdded = 100L),
        )
        val group = LocalGroup(
            browseId = "local:group:folder:local:all:/storage/emulated/0/Music/Test",
            title = "Test",
            subtitle = "Music",
            thumbnailUrl = c1,
            type = BrowseType.PLAYLIST,
            songs = songs,
        )

        val initial = LocalGroups.getOrComputeCollageCovers(group, byDateAdded = true, limit = 4)
        assertEquals(listOf(c1, c2, c3, c4), initial)

        // Simulate Coil discovering c2 and c3 have no embedded art.
        LocalArtwork.markKnownMissingForTest(c2)
        LocalArtwork.markKnownMissingForTest(c3)

        val refreshed = LocalGroups.getOrComputeCollageCovers(group, byDateAdded = true, limit = 4)
        assertEquals(listOf(c1, c4, c5), refreshed)

        // Once all remaining tracks are known missing, collage empties so UI shows folder placeholder.
        LocalArtwork.markKnownMissingForTest(c1)
        LocalArtwork.markKnownMissingForTest(c4)
        LocalArtwork.markKnownMissingForTest(c5)

        val allMissing = LocalGroups.getOrComputeCollageCovers(group, byDateAdded = true, limit = 4)
        assertTrue(allMissing.isEmpty())
    }

    @Test
    fun albumsOfAndOfflinePlaylistSkipKnownMissingCovers() {
        val missing = "localcover:r3:10:10|missing"
        val valid = "localcover:r3:20:20|valid"
        LocalArtwork.markKnownMissingForTest(missing)

        val songs = listOf(
            localSong("10", missing, album = "Album A"),
            localSong("20", valid, album = "Album A"),
        )
        val collection = DownloadedCollection(
            id = "col-1",
            title = "Album A",
            subtitle = "Artist",
            thumbnailUrl = missing,
            playlist = false,
            songs = songs,
        )

        val groups = LocalGroups.albumsOf("local:all", songs, listOf(collection))
        assertEquals(1, groups.size)
        assertEquals(valid, groups.first().thumbnailUrl)

        val playlist = OfflinePlaylist(id = "pl-1", title = "My Mix", songs = songs)
        assertEquals(valid, playlist.toGroup().thumbnailUrl)
    }

    @Test
    fun trimMemoryRetainsRecentAbsentCoversUnderCap() {
        val missing = "localcover:r3:30:30|retained"
        LocalArtwork.markKnownMissingForTest(missing)

        LocalArtwork.trimMemory()

        assertTrue(LocalArtwork.isKnownMissing(missing))
    }
}
