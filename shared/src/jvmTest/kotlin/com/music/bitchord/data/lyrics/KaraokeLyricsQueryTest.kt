package com.music.bitchord.data.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KaraokeLyricsQueryTest {

    @Test
    fun detectsExplicitKaraokeMarkersOnly() {
        assertTrue(isKaraokeTitle("My Way (Karaoke Version)"))
        assertTrue(isKaraokeTitle("Bohemian Rhapsody - Karaoke"))
        assertTrue(isKaraokeTitle("Tadhana [Minus One]"))
        assertTrue(isKaraokeTitle("Lemon (Off Vocal)"))
        assertTrue(isKaraokeTitle("Shallow (Sing Along)"))

        assertFalse(isKaraokeTitle("Bohemian Rhapsody (Remastered 2011)"))
        assertFalse(isKaraokeTitle("Fix You (Live)"))
        assertFalse(isKaraokeTitle("Blinding Lights (Official Video)"))
    }

    @Test
    fun extractsTitleAndArtistFromKaraokeChannels() {
        val singKing = karaokeFallbackQueries(
            title = "Adele - Someone Like You (Karaoke Version)",
            artist = "Sing King",
        )
        assertTrue("Someone Like You" to "Adele" in singKing)

        val coversPh = karaokeFallbackQueries(
            title = "Tadhana - Up Dharma Down (Karaoke)",
            artist = "CoversPH",
        )
        assertTrue("Tadhana" to "Up Dharma Down" in coversPh)
    }

    @Test
    fun extractsInTheStyleOfArtistAndStripsPackaging() {
        val styled = karaokeFallbackQueries(
            title = "My Way (Karaoke Version) [In the Style of Frank Sinatra]",
            artist = "KaraFun Karaoke",
        )
        assertEquals(listOf("My Way" to "Frank Sinatra"), styled)
    }

    @Test
    fun returnsEmptyForRegularNonKaraokeTracks() {
        assertTrue(karaokeFallbackQueries("Someone Like You", "Adele").isEmpty())
        assertTrue(karaokeFallbackQueries("Someone Like You (Live)", "Adele").isEmpty())
    }
}
