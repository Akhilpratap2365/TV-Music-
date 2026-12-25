package com.music.bitchord

import com.music.bitchord.data.LocalAlphabet
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.LibrarySort
import com.music.bitchord.data.settings.LocalMusicSort
import com.music.bitchord.data.settings.SongSort
import com.music.bitchord.ui.app.applicableArtistShelfSortSpecs
import com.music.bitchord.ui.app.applicableLibrarySortSpecs
import com.music.bitchord.ui.app.applicableSongSortSpecs
import com.music.bitchord.ui.app.filterApplicableLocalSorts
import com.music.bitchord.ui.app.resolveDetailTopBarFlags
import com.music.bitchord.ui.screens.LocalFolderTab
import com.music.bitchord.ui.screens.detailSortKey
import com.music.bitchord.ui.screens.filterArtistShelfItems
import com.music.bitchord.ui.screens.sortArtistShelfItems
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistShelfSearchTest {

    private val albums = listOf(
        ShelfItem(
            title = "Random Access Memories",
            subtitle = "2013",
            thumbnailUrl = null,
            videoId = null,
            browseId = "localgroup:local:all:album:ram",
        ),
        ShelfItem(
            title = "Discovery",
            subtitle = "2001",
            thumbnailUrl = null,
            videoId = null,
            browseId = "localgroup:local:all:album:discovery",
        ),
        ShelfItem(
            title = "Alive 2007 (Deluxe)",
            subtitle = "2007 • Live",
            thumbnailUrl = null,
            videoId = null,
            browseId = "localgroup:local:all:album:alive2007",
        ),
    )

    @Test
    fun blankOrWhitespaceQuery_returnsAllItemsUnchanged() {
        assertEquals(albums, filterArtistShelfItems(albums, ""))
        assertEquals(albums, filterArtistShelfItems(albums, "   "))
    }

    @Test
    fun queryMatchesTitleAndSubtitleCaseInsensitively() {
        val byTitle = filterArtistShelfItems(albums, "discov")
        assertEquals(listOf("Discovery"), byTitle.map { it.title })

        val byYear = filterArtistShelfItems(albums, "2013")
        assertEquals(listOf("Random Access Memories"), byYear.map { it.title })

        val byMultiWord = filterArtistShelfItems(albums, "alive deluxe")
        assertEquals(listOf("Alive 2007 (Deluxe)"), byMultiWord.map { it.title })
    }

    @Test
    fun nonMatchingQuery_returnsEmptyList() {
        assertTrue(filterArtistShelfItems(albums, "Homework").isEmpty())
    }

    @Test
    fun detailSortKey_isolatesOnlineShelvesAndSharesLocalArtistId() {
        val albumsShelf = HomeShelf("Albums", albums)
        val singlesShelf = HomeShelf("Singles & EPs", albums)

        assertEquals("UC123|shelf:Albums", detailSortKey("UC123", albumsShelf, isLocalArtist = false))
        assertEquals("UC123|shelf:Singles & EPs", detailSortKey("UC123", singlesShelf, isLocalArtist = false))
        assertEquals("local:group:artist:all:Daft", detailSortKey("local:group:artist:all:Daft", albumsShelf, isLocalArtist = true))
        assertEquals("MPREb_123", detailSortKey("MPREb_123", null, isLocalArtist = false))
    }

    @Test
    fun sortArtistShelfItems_handlesTitleAndYearWithUndatedTrailing() {
        val items = listOf(
            ShelfItem("Random Access Memories", "Album • 2013", null, null, "MPRE1"),
            ShelfItem("Unreleased Mix", "Live", null, null, "MPRE2"),
            ShelfItem("Discovery", "Album • 2001", null, null, "MPRE3"),
            ShelfItem("Alive 2007", "2007", null, null, "MPRE4"),
        )
        val alpha = LocalAlphabet(Locale.US, ignoreThe = false)

        assertEquals(
            listOf("Alive 2007", "Discovery", "Random Access Memories", "Unreleased Mix"),
            sortArtistShelfItems(items, SongSort.TITLE_ASC, alpha).map { it.title },
        )
        assertEquals(
            listOf("Unreleased Mix", "Random Access Memories", "Discovery", "Alive 2007"),
            sortArtistShelfItems(items, SongSort.TITLE_DESC, alpha).map { it.title },
        )
        assertEquals(
            listOf("Random Access Memories", "Alive 2007", "Discovery", "Unreleased Mix"),
            sortArtistShelfItems(items, SongSort.YEAR_DESC, alpha).map { it.title },
        )
        assertEquals(
            listOf("Discovery", "Alive 2007", "Random Access Memories", "Unreleased Mix"),
            sortArtistShelfItems(items, SongSort.YEAR_ASC, alpha).map { it.title },
        )
    }

    @Test
    fun topBarFlags_showProfileUnlessThreeOtherActionsExist() {
        // Online Artist -> Show all: [Search] [Sort] [Profile]
        val onlineShelf = resolveDetailTopBarFlags(
            isLibraryShowAll = false,
            libraryShowAllHasItems = false,
            hasActiveArtistShelf = true,
            activeArtistShelfHasItems = true,
            isReleaseDetail = false,
            isLocalDetail = false,
            isLocalArtistDetail = false,
            hasActiveLocalPage = true,
            releaseHasSongs = false,
            isOnlineArtistChannel = false,
            showLibraryHistory = false,
            showHomeUpdate = false,
        )
        assertTrue(onlineShelf.showSearch)
        assertTrue(onlineShelf.showSort)
        assertFalse(onlineShelf.showMore)
        assertTrue(onlineShelf.showProfile)

        // Local Artist -> Show all: identical [Search] [Sort] [Profile]
        val localShelf = resolveDetailTopBarFlags(
            isLibraryShowAll = false,
            libraryShowAllHasItems = false,
            hasActiveArtistShelf = true,
            activeArtistShelfHasItems = true,
            isReleaseDetail = false,
            isLocalDetail = false,
            isLocalArtistDetail = true,
            hasActiveLocalPage = true,
            releaseHasSongs = true,
            isOnlineArtistChannel = false,
            showLibraryHistory = false,
            showHomeUpdate = false,
        )
        assertEquals(onlineShelf, localShelf)

        // Library -> Show all: identical [Search] [Sort] [Profile]
        val libraryShelf = resolveDetailTopBarFlags(
            isLibraryShowAll = true,
            libraryShowAllHasItems = true,
            hasActiveArtistShelf = false,
            activeArtistShelfHasItems = false,
            isReleaseDetail = false,
            isLocalDetail = false,
            isLocalArtistDetail = false,
            hasActiveLocalPage = false,
            releaseHasSongs = false,
            isOnlineArtistChannel = false,
            showLibraryHistory = false,
            showHomeUpdate = false,
        )
        assertTrue(libraryShelf.showSearch)
        assertTrue(libraryShelf.showSort)
        assertTrue(libraryShelf.showProfile)

        // Release / Local Artist detail: 3 actions [Search] [Sort] [More] -> Profile hidden
        val albumDetail = resolveDetailTopBarFlags(
            isLibraryShowAll = false,
            libraryShowAllHasItems = false,
            hasActiveArtistShelf = false,
            activeArtistShelfHasItems = false,
            isReleaseDetail = true,
            isLocalDetail = false,
            isLocalArtistDetail = false,
            hasActiveLocalPage = true,
            releaseHasSongs = true,
            isOnlineArtistChannel = false,
            showLibraryHistory = false,
            showHomeUpdate = false,
        )
        assertTrue(albumDetail.showSearch)
        assertTrue(albumDetail.showSort)
        assertTrue(albumDetail.showMore)
        assertFalse(albumDetail.showProfile)

        // Empty/loading detail page (< 3 actions): Profile still visible
        val loadingAlbum = resolveDetailTopBarFlags(
            isLibraryShowAll = false,
            libraryShowAllHasItems = false,
            hasActiveArtistShelf = false,
            activeArtistShelfHasItems = false,
            isReleaseDetail = true,
            isLocalDetail = false,
            isLocalArtistDetail = false,
            hasActiveLocalPage = true,
            releaseHasSongs = false,
            isOnlineArtistChannel = false,
            showLibraryHistory = false,
            showHomeUpdate = false,
        )
        assertFalse(loadingAlbum.showSearch)
        assertTrue(loadingAlbum.showSort)
        assertFalse(loadingAlbum.showMore)
        assertTrue(loadingAlbum.showProfile)

        // Empty playlist detail: More (...) stays visible so users can Rename/Delete empty playlists
        val emptyPlaylist = resolveDetailTopBarFlags(
            isLibraryShowAll = false,
            libraryShowAllHasItems = false,
            hasActiveArtistShelf = false,
            activeArtistShelfHasItems = false,
            isReleaseDetail = true,
            isLocalDetail = false,
            isLocalArtistDetail = false,
            hasActiveLocalPage = true,
            releaseHasSongs = false,
            isOnlineArtistChannel = false,
            showLibraryHistory = false,
            showHomeUpdate = false,
            isPlaylistDetail = true,
        )
        assertFalse(emptyPlaylist.showSearch)
        assertTrue(emptyPlaylist.showSort)
        assertTrue(emptyPlaylist.showMore)

        // Empty Library Show All hides both Search and Sort
        val emptyLibraryShowAll = resolveDetailTopBarFlags(
            isLibraryShowAll = true,
            libraryShowAllHasItems = false,
            hasActiveArtistShelf = false,
            activeArtistShelfHasItems = false,
            isReleaseDetail = false,
            isLocalDetail = false,
            isLocalArtistDetail = false,
            hasActiveLocalPage = false,
            releaseHasSongs = false,
            isOnlineArtistChannel = false,
            showLibraryHistory = false,
            showHomeUpdate = false,
        )
        assertFalse(emptyLibraryShowAll.showSearch)
        assertFalse(emptyLibraryShowAll.showSort)
    }

    @Test
    fun applicableSongSortSpecs_matchesActualPageMetadata() {
        val soloOnlineAlbum = listOf(
            Song(videoId = "1", title = "Track 1", artist = "Eagles", thumbnailUrl = null, durationText = "3:30", albumName = "Hotel California"),
            Song(videoId = "2", title = "Track 2", artist = "Eagles", thumbnailUrl = null, durationText = "4:10", albumName = "Hotel California"),
        )
        assertEquals(
            listOf(SongSort.TITLE_ASC, SongSort.DURATION_ASC),
            applicableSongSortSpecs(soloOnlineAlbum, "MPRE1", isAlbum = true).map { it.asc },
        )

        val collabOnlineAlbum = listOf(
            Song(videoId = "1", title = "Track 1", artist = "Artist A", thumbnailUrl = null, durationText = "3:30", albumName = "Comp"),
            Song(videoId = "2", title = "Track 2", artist = "Artist B", thumbnailUrl = null, durationText = "4:10", albumName = "Comp"),
        )
        assertEquals(
            listOf(SongSort.TITLE_ASC, SongSort.ARTIST_ASC, SongSort.DURATION_ASC),
            applicableSongSortSpecs(collabOnlineAlbum, "MPRE2", isAlbum = true).map { it.asc },
        )

        val undatedMix = listOf(
            Song(videoId = "1", title = "A", artist = "X", thumbnailUrl = null, albumName = "Alb", durationText = "3:00"),
        )
        assertFalse(applicableSongSortSpecs(undatedMix, "RDCLAK5uy_abc").any { it.asc == SongSort.DATE_ADDED_ASC })
        assertTrue(applicableSongSortSpecs(undatedMix, "VLLM").any { it.asc == SongSort.DATE_ADDED_ASC })

        val localTracks = listOf(
            Song(
                videoId = "f1",
                title = "A",
                artist = "X",
                thumbnailUrl = null,
                albumName = "Alb",
                durationText = "3:00",
                localPath = "/music/rock/a.flac",
                localGenre = "Rock",
                localYear = 2020,
                localDateAddedSeconds = 100L,
                localDateModifiedSeconds = 200L,
                localFileSizeBytes = 10_000L,
                localSampleRateHz = 96_000,
            ),
        )
        assertFalse(applicableSongSortSpecs(localTracks, "local:group:genre:all:Rock", isLocalGenre = true).any { it.asc == SongSort.GENRE_ASC })
        assertFalse(applicableSongSortSpecs(localTracks, "local:group:year:all:2020", isLocalYear = true).any { it.asc == SongSort.YEAR_ASC })
        assertFalse(applicableSongSortSpecs(localTracks, "local:group:folder:all:/music/rock", isLocalFolder = true).any { it.asc == SongSort.FOLDER_PATH_ASC })
    }

    @Test
    fun applicableShelfAndLibrarySortSpecs_useNameForArtistsAndRealMetadataOnly() {
        val onlineAlbums = HomeShelf("Albums", listOf(ShelfItem("Discovery", "Album • 2001", null, null, "MPRE1")))
        assertEquals(
            listOf(R.string.sort_title, R.string.sort_year),
            applicableArtistShelfSortSpecs(onlineAlbums, isLocalArtist = false).map { it.labelRes },
        )

        val similarArtists = HomeShelf("Fans might also like", listOf(ShelfItem("Justice", "500K subscribers", null, null, "UC999")))
        assertEquals(
            listOf(R.string.name),
            applicableArtistShelfSortSpecs(similarArtists, isLocalArtist = false).map { it.labelRes },
        )

        val libArtists = HomeShelf("Artists", listOf(ShelfItem("Eagles", "14 songs", null, null, "MPLA1")))
        val libArtistSpecs = applicableLibrarySortSpecs(libArtists)
        assertEquals(listOf(R.string.name, R.string.sort_track_count), libArtistSpecs.map { it.labelRes })
        assertEquals(listOf(LibrarySort.TITLE_ASC, LibrarySort.TRACK_COUNT_ASC), libArtistSpecs.map { it.asc })

        val libSubs = HomeShelf("Subscriptions", listOf(ShelfItem("Eagles", "2.1M subscribers", null, null, "UC1")))
        assertEquals(listOf(R.string.name), applicableLibrarySortSpecs(libSubs).map { it.labelRes })

        val libAlbums = HomeShelf("Albums", listOf(ShelfItem("Hotel California", "Album • Eagles • 1976", null, null, "MPRE1")))
        assertEquals(
            listOf(LibrarySort.TITLE_ASC, LibrarySort.ARTIST_ASC, LibrarySort.YEAR_ASC),
            applicableLibrarySortSpecs(libAlbums).map { it.asc },
        )

        val unindexedDownloads = listOf(Song(videoId = "d1", title = "Song", artist = "Art", thumbnailUrl = null, durationText = "3:00"))
        val filtered = filterApplicableLocalSorts(LocalFolderTab.SONGS, LocalFolderTab.SONGS.sortOptions, unindexedDownloads)
        assertFalse(LocalMusicSort.FILE_SIZE_DESC in filtered)
        assertTrue(LocalMusicSort.DURATION_DESC in filtered)
    }
}
