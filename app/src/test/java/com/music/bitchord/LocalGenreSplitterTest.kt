package com.music.bitchord

import com.music.bitchord.data.LocalGenreSplitter
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.matchesSearch
import com.music.bitchord.data.normalizedGenre
import com.music.bitchord.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalGenreSplitterTest {

    private fun song(id: String, title: String, genre: String?) = Song(
        videoId = id,
        title = title,
        artist = "Artist",
        thumbnailUrl = null,
        localGenre = genre,
        localPath = "/storage/emulated/0/Music/$id.flac",
    )

    @Test
    fun singleGenreFastPath() {
        assertEquals(listOf("Jazz"), LocalGenreSplitter.split("Jazz"))
        assertEquals(listOf("Lo-Fi"), LocalGenreSplitter.split("  Lo-Fi  "))
        assertEquals(listOf("K-Pop"), LocalGenreSplitter.split("K-Pop"))
    }

    @Test
    fun splitsUnambiguousMultiValueDelimiters() {
        assertEquals(listOf("Rock", "Alternative"), LocalGenreSplitter.split("Rock, Alternative"))
        assertEquals(listOf("Rock", "Indie"), LocalGenreSplitter.split("Rock; Indie"))
        assertEquals(listOf("Rock", "Jazz"), LocalGenreSplitter.split("Rock / Jazz"))
        assertEquals(listOf("Rock", "Jazz"), LocalGenreSplitter.split("Rock // Jazz"))
        assertEquals(listOf("Rock", "Jazz"), LocalGenreSplitter.split("Rock | Jazz"))
        assertEquals(listOf("Rock", "Jazz"), LocalGenreSplitter.split("Rock\u0000Jazz"))
        assertEquals(
            listOf("Rock", "Alternative", "Jazz", "Blues", "Electronic", "Ambient"),
            LocalGenreSplitter.split("Rock, Alternative; Jazz / Blues // Electronic | Ambient"),
        )
    }

    @Test
    fun keepsTightSlashBasedCompoundGenresIntact() {
        assertEquals(listOf("R&B/Soul"), LocalGenreSplitter.split("R&B/Soul"))
        assertEquals(listOf("Hip-Hop/Rap"), LocalGenreSplitter.split("Hip-Hop/Rap"))
        assertEquals(listOf("Singer/Songwriter"), LocalGenreSplitter.split("Singer/Songwriter"))
        assertEquals(listOf("Math Rock/Emo"), LocalGenreSplitter.split("Math Rock/Emo"))
        assertEquals(
            listOf("R&B/Soul", "Pop", "Electronic"),
            LocalGenreSplitter.split("R&B/Soul, Pop / Electronic"),
        )
        assertEquals(
            listOf("Math Rock/Emo", "Midwest Emo"),
            LocalGenreSplitter.split("Math Rock/Emo / Midwest Emo"),
        )
    }

    @Test
    fun deduplicatesCaseInsensitivelyAndHandlesBlankOrDelimiterOnly() {
        assertEquals(listOf("Rock"), LocalGenreSplitter.split("Rock; rock, ROCK"))
        assertEquals(listOf("Rock", "Jazz"), LocalGenreSplitter.split("/Rock/ , ; | Jazz /"))
        assertEquals(emptyList<String>(), LocalGenreSplitter.split(null))
        assertEquals(emptyList<String>(), LocalGenreSplitter.split(""))
        assertEquals(emptyList<String>(), LocalGenreSplitter.split("   "))
        assertEquals(emptyList<String>(), LocalGenreSplitter.split(", ; | // /"))
    }

    @Test
    fun handlesInternationalAndAccentedGenres() {
        assertEquals(
            listOf("Bossa Nova", "シティポップ", "Música"),
            LocalGenreSplitter.split("Bossa Nova, シティポップ; Música"),
        )
    }

    @Test
    fun localGroups_splitsGenresRoundTripsSongsOfAndUsesSingleTitleInGroupOf() {
        val tracks = listOf(
            song("1", "Track A", "Rock, Alternative"),
            song("2", "Track B", "R&B/Soul; rock"),
            song("3", "Track C", null),
        )
        val genres = LocalGroups.genresOf("local:all", tracks, unknownLabel = "Unknown Genre")
        assertEquals(listOf("Alternative", "R&B/Soul", "Rock", "Unknown Genre"), genres.map { it.title })

        val rockGroup = genres.first { it.title == "Rock" }
        assertEquals(listOf("1", "2"), LocalGroups.songsOf(rockGroup.browseId, tracks).map { it.videoId })
        assertEquals("Rock", LocalGroups.groupOf(rockGroup.browseId, tracks)?.title)

        val altGroup = genres.first { it.title == "Alternative" }
        assertEquals(listOf("1"), LocalGroups.songsOf(altGroup.browseId, tracks).map { it.videoId })
        assertEquals("Alternative", LocalGroups.groupOf(altGroup.browseId, tracks)?.title)

        val rnbGroup = genres.first { it.title == "R&B/Soul" }
        assertEquals(listOf("2"), LocalGroups.songsOf(rnbGroup.browseId, tracks).map { it.videoId })
        assertEquals("R&B/Soul", LocalGroups.groupOf(rnbGroup.browseId, tracks)?.title)

        val unknownGroup = genres.last()
        assertEquals(listOf("3"), LocalGroups.songsOf(unknownGroup.browseId, tracks).map { it.videoId })
    }

    @Test
    fun matchesSearch_findsSplitGenres() {
        val track = song("1", "Midnight", "Rock, Alternative; R&B/Soul")
        assertTrue(track.matchesSearch("Alternative"))
        assertTrue(track.matchesSearch("R&B/Soul"))
        assertTrue(track.matchesSearch("rock"))
        assertFalse(track.matchesSearch("Classical"))
    }

    @Test
    fun normalizedGenre_usesFirstSplitGenreAndTreatsDelimiterOnlyAsMissing() {
        assertEquals("Rock", song("1", "A", "Rock; Indie").normalizedGenre())
        assertEquals("R&B/Soul", song("2", "B", "R&B/Soul, Pop").normalizedGenre())
        assertEquals(null, song("3", "C", " ; , | / ").normalizedGenre())
        assertEquals(null, song("4", "D", null).normalizedGenre())
    }
}
