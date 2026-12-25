package com.music.bitchord.data.sources

import com.music.bitchord.data.model.Song
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackMatcherAccentsTest {
    private fun song(title: String, artist: String) =
        Song(videoId = "x", title = title, artist = artist, thumbnailUrl = null)

    @Test
    fun aTurkishTitleMatchesItsUnaccentedUpload() {
        assertTrue(TrackMatcher.matches(song("Simarik", "Tarkan"), "Şımarık", "Tarkan"))
        assertTrue(TrackMatcher.matches(song("Şımarık", "Tarkan"), "Simarik", "Tarkan"))
    }

    @Test
    fun anAccentedArtistMatchesItsUnaccentedSpelling() {
        assertTrue(TrackMatcher.matches(song("Nilüfer", "Muslum Gurses"), "Nilüfer", "Müslüm Gürses"))
    }

    @Test
    fun aDifferentTitleStillDoesNotMatch() {
        assertFalse(TrackMatcher.matches(song("Kuzu Kuzu", "Tarkan"), "Şımarık", "Tarkan"))
    }

    @Test
    fun otherScriptsKeepTheirMarks() {
        // Hindi vowel signs are combining marks; they tell these two words apart.
        assertTrue(TrackMatcher.foldLatin("दिल") != TrackMatcher.foldLatin("दल"))
    }

    @Test
    fun aCjkTitlesAccentedRomanizationStillFilesTheUpload() {
        // The bracketed romaji is compared with the other title's (folded) core.
        val cjk = TrackMatcher.parseTitle("東京 (Tōkyō)")
        val latin = TrackMatcher.parseTitle("Tōkyō")
        assertTrue(TrackMatcher.isTranslationMatch(cjk, latin))
        assertTrue(TrackMatcher.isTranslationMatch(latin, cjk))
    }

    @Test
    fun shortTitleDoesNotMatchLongerUnrelatedTitleBySubstring() {
        assertFalse(TrackMatcher.matches(song("Love Story", "Taylor Swift"), "Love", "Taylor Swift"))
        assertFalse(TrackMatcher.matches(song("Hometown", "Twenty One Pilots"), "Home", "Twenty One Pilots"))
        assertFalse(TrackMatcher.matches(song("Love", "Artist"), "Endless Love", "Artist"))
        assertFalse(TrackMatcher.matches(song("Love You So", "The Walters"), "Love You", "The Walters"))
        assertFalse(TrackMatcher.matches(song("Starboys", "The Weeknd"), "Starboy", "The Weeknd"))
        assertFalse(TrackMatcher.matches(song("Runaways", "The Killers"), "Runaway", "The Killers"))
    }

    @Test
    fun bestOfficialCounterpartRejectsBlankArtistInstrumentalExplicitAndExtremeDuration() {
        val blankTarget = TrackMatcher.Target("Stay", "", durationSec = 200, isVideo = true)
        val unknownTarget = TrackMatcher.Target("Stay", "Unknown artist", durationSec = 200, isVideo = true)
        val candidate = Song("c1", "Stay", "Some Artist", null, durationText = "3:20")
        assertNull(TrackMatcher.bestOfficialCounterpart(listOf(candidate), blankTarget))
        assertNull(TrackMatcher.bestOfficialCounterpart(listOf(candidate), unknownTarget))

        val vocalTarget = TrackMatcher.Target("Dreaming", "Metro Boomin", durationSec = 256, isExplicit = true, isVideo = true)
        val instrumentalAlbum = Song("c2", "Dreaming", "Metro Boomin", null, durationText = "4:16", albumName = "Heroes (Instrumental Edition)")
        val cleanVersion = Song("c3", "Dreaming", "Metro Boomin", null, durationText = "4:16", isExplicit = false)
        val skitVersion = Song("c4", "Dreaming", "Metro Boomin", null, durationText = "0:45", isExplicit = true)
        assertNull(TrackMatcher.bestOfficialCounterpart(listOf(instrumentalAlbum, cleanVersion, skitVersion), vocalTarget))
    }
}
