package com.music.bitchord

import com.music.bitchord.data.LocalArtistSplitter
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalArtistSplitterTest {

    private fun track(
        id: String,
        artist: String,
        album: String? = "Album",
        albumArtist: String? = null,
        artistSort: String? = null,
    ) = Song(
        videoId = id,
        title = "Track $id",
        artist = artist,
        thumbnailUrl = null,
        albumName = album,
        localAlbumArtist = albumArtist,
        localArtistSort = artistSort,
        localPath = "/storage/emulated/0/Music/$album/$id.flac",
    )

    @Test
    fun splitsCommaSemicolonSlashAndFeatCollaborations() {
        assertEquals(listOf("Bruno Mars", "Lady Gaga"), LocalArtistSplitter.split("Bruno Mars, Lady Gaga"))
        assertEquals(listOf("Daft Punk", "Pharrell Williams", "Nile Rodgers"), LocalArtistSplitter.split("Daft Punk; Pharrell Williams; Nile Rodgers"))
        assertEquals(listOf("Drake", "Rihanna"), LocalArtistSplitter.split("Drake (feat. Rihanna)"))
        assertEquals(listOf("Kanye West", "Pusha T"), LocalArtistSplitter.split("Kanye West ft. Pusha T"))
        assertEquals(listOf("Aimer", "SawanoHiroyuki[nZk]"), LocalArtistSplitter.split("Aimer / SawanoHiroyuki[nZk]"))
        assertEquals(listOf("Bruno Mars", "Lady Gaga"), LocalArtistSplitter.split("Bruno Mars/Lady Gaga"))
        // Case-insensitive deduplication preserves first spelling.
        assertEquals(listOf("TWICE"), LocalArtistSplitter.split("TWICE; twice"))
    }

    @Test
    fun protectsBuiltInAtomicCommaAndSlashBandsAndSuffixes() {
        assertEquals(listOf("Tyler, The Creator"), LocalArtistSplitter.split("Tyler, The Creator"))
        assertEquals(listOf("Earth, Wind & Fire"), LocalArtistSplitter.split("Earth, Wind & Fire"))
        assertEquals(listOf("Crosby, Stills, Nash & Young"), LocalArtistSplitter.split("Crosby, Stills, Nash & Young"))
        assertEquals(listOf("AC/DC"), LocalArtistSplitter.split("AC/DC"))
        assertEquals(listOf("K/DA"), LocalArtistSplitter.split("K/DA"))
        assertEquals(listOf("Sammy Davis, Jr."), LocalArtistSplitter.split("Sammy Davis, Jr."))
        assertEquals(listOf("Hank Williams, Sr."), LocalArtistSplitter.split("Hank Williams, Sr."))
        assertEquals(listOf("Gorillaz, Inc."), LocalArtistSplitter.split("Gorillaz, Inc."))
        // Protected band paired with a guest still splits cleanly around the band.
        assertEquals(
            listOf("Tyler, The Creator", "Playboi Carti"),
            LocalArtistSplitter.split("Tyler, The Creator, Playboi Carti"),
        )
        assertEquals(
            listOf("Earth, Wind & Fire", "The Emotions"),
            LocalArtistSplitter.split("Earth, Wind & Fire feat. The Emotions"),
        )
    }

    @Test
    fun protectsLibraryLearnedAlbumArtistsContainingCommas() {
        val library = listOf(
            track("1", "Hanoi, Rocks", albumArtist = "Hanoi, Rocks"),
            track("2", "Hanoi, Rocks, Guest Star", albumArtist = null),
        )
        val learned = LocalArtistSplitter.protectedNamesFromLibrary(library)
        assertEquals(listOf("Hanoi, Rocks"), LocalArtistSplitter.split("Hanoi, Rocks", learned))
        assertEquals(listOf("Hanoi, Rocks", "Guest Star"), LocalArtistSplitter.split("Hanoi, Rocks, Guest Star", learned))
    }

    @Test
    fun artistsTabSplitsCollaborationsMergesCaseAndKeepsSongsOfAligned() {
        LocalGroups.clearCaches()
        val songs = listOf(
            track("1", "Bruno Mars, Lady Gaga"),
            track("2", "Tyler, The Creator"),
            track("3", "TWICE"),
            track("4", "twice"),
        )
        val artists = LocalGroups.artistsOf("local:all", songs, albumArtists = false)
        assertEquals(
            listOf("Bruno Mars", "Lady Gaga", "TWICE", "Tyler, The Creator"),
            artists.map { it.title },
        )
        val twiceGroup = artists.first { it.title == "TWICE" }
        assertEquals(listOf("3", "4"), twiceGroup.songs.map { it.videoId })
        assertEquals(
            listOf("1"),
            LocalGroups.songsOf(LocalGroups.artistPageId("local:all", "Lady Gaga"), songs, useCachedGroup = false).map { it.videoId },
        )
        assertEquals(
            listOf("2"),
            LocalGroups.songsOf(LocalGroups.artistPageId("local:all", "Tyler, The Creator"), songs, useCachedGroup = false).map { it.videoId },
        )
    }

    @Test
    fun soloAlbumWithCommaCollabsKeepsSoloArtistWhileCompilationsStayVariousArtists() {
        val brunoAlbum = listOf(
            track("1", "Bruno Mars", album = "24K Magic"),
            track("2", "Bruno Mars, Cardi B", album = "24K Magic"),
            track("3", "Bruno Mars, Anderson .Paak", album = "24K Magic"),
        )
        assertEquals("Bruno Mars", LocalGroups.resolvedAlbumCredit(brunoAlbum))

        val tylerAlbum = listOf(
            track("1", "Tyler, The Creator", album = "IGOR"),
            track("2", "Tyler, The Creator, Playboi Carti", album = "IGOR"),
        )
        assertEquals("Tyler, The Creator", LocalGroups.resolvedAlbumCredit(tylerAlbum))

        val compilation = listOf(
            track("1", "Daft Punk", album = "Drive OST"),
            track("2", "Kavinsky", album = "Drive OST"),
            track("3", "College, Electric Youth", album = "Drive OST"),
        )
        assertEquals(LocalGroups.VARIOUS_ARTISTS, LocalGroups.resolvedAlbumCredit(compilation))

        // Shared featured guest or incidental cross-appearance must still resolve to Various Artists.
        val sharedGuestOnly = listOf(
            track("1", "Artist A feat. Guest C", album = "Collab Mix"),
            track("2", "Artist B feat. Guest C", album = "Collab Mix"),
        )
        assertEquals(LocalGroups.VARIOUS_ARTISTS, LocalGroups.resolvedAlbumCredit(sharedGuestOnly))

        val incidentalCross = listOf(
            track("1", "Artist A", album = "Split EP"),
            track("2", "Artist B feat. Artist A", album = "Split EP"),
        )
        assertEquals(LocalGroups.VARIOUS_ARTISTS, LocalGroups.resolvedAlbumCredit(incidentalCross))
    }
}
