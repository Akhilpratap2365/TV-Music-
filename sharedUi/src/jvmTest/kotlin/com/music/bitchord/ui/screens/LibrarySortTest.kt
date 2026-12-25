package com.music.bitchord.ui.screens

import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.settings.LibrarySort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LibrarySortTest {

    @Test
    fun subtitleParsersExtractYearArtistAndTrackCountCleanly() {
        assertEquals(1976, shelfItemReleaseYear("Album • Eagles • 1976"))
        assertEquals("Eagles", shelfItemArtist("Album • Eagles • 1976"))
        assertNull(shelfItemTrackCount("Album • Eagles • 1976"))

        assertEquals(14, shelfItemTrackCount("14 songs"))
        assertNull(shelfItemArtist("14 songs"))

        assertEquals("Marlon", shelfItemArtist("Marlon • 42 songs"))
        assertEquals(42, shelfItemTrackCount("Marlon • 42 songs"))

        assertNull(shelfItemTrackCount("2.1M subscribers"))
        assertNull(shelfItemArtist("2.1M subscribers"))

        // Numeric artist names must never be misparsed as track counts
        assertEquals("50 Cent", shelfItemArtist("Album • 50 Cent • 2005"))
        assertEquals(2005, shelfItemReleaseYear("Album • 50 Cent • 2005"))
        assertNull(shelfItemTrackCount("Album • 50 Cent • 2005"))

        assertEquals("21 Savage", shelfItemArtist("Album • 21 Savage • 2024"))
        assertNull(shelfItemTrackCount("Album • 21 Savage • 2024"))

        // Large track counts like "2000 songs" must never be misparsed as release year 2000
        assertEquals(2000, shelfItemTrackCount("2000 songs"))
        assertNull(shelfItemReleaseYear("2000 songs"))

        // Band names containing a 4-digit year ("The 1975") must never override or fabricate a release year
        assertEquals("The 1975", shelfItemArtist("Album • The 1975 • 2022"))
        assertEquals(2022, shelfItemReleaseYear("Album • The 1975 • 2022"))
        assertEquals("The 1975", shelfItemArtist("Single • The 1975"))
        assertNull(shelfItemReleaseYear("Single • The 1975"))
    }

    @Test
    fun sortedForLibraryOrdersByArtistYearAndTrackCountWithMissingLast() {
        val albums = HomeShelf(
            title = "Albums",
            items = listOf(
                ShelfItem("Zebra", "Album • Beatles • 1969", null, null, "MPRE1"),
                ShelfItem("Mystery", "Album", null, null, "MPRE2"),
                ShelfItem("Alpha", "Album • Adele • 2021", null, null, "MPRE3"),
            ),
        )
        assertEquals(
            listOf("Alpha", "Zebra", "Mystery"),
            albums.sortedForLibrary(LibrarySort.ARTIST_ASC).items.map { it.title },
        )
        assertEquals(
            listOf("Alpha", "Zebra", "Mystery"),
            albums.sortedForLibrary(LibrarySort.YEAR_DESC).items.map { it.title },
        )
        assertEquals(
            listOf("Zebra", "Alpha", "Mystery"),
            albums.sortedForLibrary(LibrarySort.YEAR_ASC).items.map { it.title },
        )

        val artists = HomeShelf(
            title = "Artists",
            items = listOf(
                ShelfItem("Beta", "5 songs", null, null, "MPLA1"),
                ShelfItem("Gamma", "", null, null, "MPLA2"),
                ShelfItem("Alpha", "20 songs", null, null, "MPLA3"),
            ),
        )
        assertEquals(
            listOf("Alpha", "Beta", "Gamma"),
            artists.sortedForLibrary(LibrarySort.TRACK_COUNT_DESC).items.map { it.title },
        )
        assertEquals(
            listOf("Beta", "Alpha", "Gamma"),
            artists.sortedForLibrary(LibrarySort.TRACK_COUNT_ASC).items.map { it.title },
        )
    }

    @Test
    fun filterShelfItemsMatchesMultiWordQueries() {
        val items = listOf(
            ShelfItem("Hotel California", "Album • Eagles • 1976", null, null, "MPRE1"),
            ShelfItem("Discovery", "Album • Daft Punk • 2001", null, null, "MPRE2"),
        )
        assertEquals(listOf("Hotel California"), filterShelfItems(items, "eagles 1976").map { it.title })
    }
}
