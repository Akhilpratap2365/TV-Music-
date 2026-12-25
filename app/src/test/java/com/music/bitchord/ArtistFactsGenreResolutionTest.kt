package com.music.bitchord

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.stats.ArtistFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistFactsGenreResolutionTest {

    private fun localSong(
        artist: String,
        genre: String?,
        albumArtist: String? = null,
        id: String = "local:1",
    ) = Song(
        videoId = id,
        title = "Track",
        artist = artist,
        thumbnailUrl = null,
        localGenre = genre,
        localAlbumArtist = albumArtist,
    )

    @Test
    fun `genresAvailable mirrors replayGenres setting live`() {
        val original = AppSettings.replayGenres.value
        try {
            AppSettings.replayGenres.value = true
            assertTrue(ArtistFacts.genresAvailable)

            AppSettings.replayGenres.value = false
            assertFalse(ArtistFacts.genresAvailable)
        } finally {
            AppSettings.replayGenres.value = original
        }
    }

    @Test
    fun `onGenresPreferenceChanged bumps revision`() {
        val before = ArtistFacts.revision.value
        ArtistFacts.onGenresPreferenceChanged(true)
        assertTrue(ArtistFacts.revision.value > before)
    }

    @Test
    fun `extractCanonicalGenres normalises composite tags and rejects folksonomy`() {
        assertEquals(listOf("Hip-Hop"), ArtistFacts.extractCanonicalGenres("Hip-Hop/Rap"))
        assertEquals(listOf("R&B", "Soul"), ArtistFacts.extractCanonicalGenres("R&B/Soul"))
        assertEquals(listOf("Metalcore", "Hard Rock"), ArtistFacts.extractCanonicalGenres("Metalcore; Hard Rock; Rock"))
        assertEquals(listOf("Christian"), ArtistFacts.extractCanonicalGenres("Christian & Gospel"))
        assertEquals(listOf("J-Pop"), ArtistFacts.extractCanonicalGenres("Anime"))
        assertEquals(emptyList<String>(), ArtistFacts.extractCanonicalGenres("seen live"))
        assertEquals(emptyList<String>(), ArtistFacts.extractCanonicalGenres("favorites"))
    }

    @Test
    fun `resolveLocalArtistGenres ranks embedded tags by frequency and matches albumArtist`() {
        val songs = listOf(
            localSong("Bullet For My Valentine", "Metalcore", id = "1"),
            localSong("Bullet For My Valentine", "Metalcore", id = "2"),
            localSong("Bullet For My Valentine", "Heavy Metal", id = "3"),
            localSong("Bullet For My Valentine feat. Guest", "Hard Rock", albumArtist = "Bullet For My Valentine", id = "4"),
            localSong("Other Artist", "Jazz", id = "5"),
        )
        assertEquals(
            listOf("Metalcore", "Heavy Metal"),
            ArtistFacts.resolveLocalArtistGenres("bullet for my valentine", songs),
        )
    }

    @Test
    fun `parseItunesArtistGenres matches exact artist name and skips strangers`() {
        val json = """
            {
              "resultCount": 2,
              "results": [
                {"artistName": "Daft Punk Tribute", "primaryGenreName": "Pop"},
                {"artistName": "Daft Punk", "primaryGenreName": "Electronic"}
              ]
            }
        """.trimIndent()
        assertEquals(listOf("Electronic"), ArtistFacts.parseItunesArtistGenres(json, "daft punk"))
        assertEquals(emptyList<String>(), ArtistFacts.parseItunesArtistGenres(json, "Unknown Artist"))
        assertEquals(emptyList<String>(), ArtistFacts.parseItunesArtistGenres("not json", "Daft Punk"))
    }
}
