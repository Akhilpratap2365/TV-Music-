package com.music.bitchord

import com.music.bitchord.data.FastAudioTagReader
import com.music.bitchord.data.LocalAlphabet
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.LocalIgnoreArticles
import com.music.bitchord.data.settings.LocalMusicSort
import com.music.bitchord.data.settings.SongSort
import com.music.bitchord.data.sortedForAlbum
import com.music.bitchord.data.sortedForDetailPage
import com.music.bitchord.data.sortedForFolder
import com.music.bitchord.data.sortedForLibrary
import com.music.bitchord.data.sortedLocalGroups
import com.music.bitchord.ui.screens.localLetterPositionsExplicit
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class LocalSortingParityTest {

    private fun song(
        id: String,
        title: String,
        artist: String = "Artist",
        album: String? = "Album",
        track: Int? = null,
        disc: Int? = null,
        path: String? = null,
        sizeBytes: Long? = null,
        titleSort: String? = null,
        artistSort: String? = null,
        albumSort: String? = null,
        albumArtistSort: String? = null,
        albumArtist: String? = null,
    ) = Song(
        videoId = id,
        title = title,
        artist = artist,
        thumbnailUrl = null,
        albumName = album,
        localPath = path,
        trackNumber = track,
        localDiscNumber = disc,
        localFileSizeBytes = sizeBytes,
        localTitleSort = titleSort,
        localArtistSort = artistSort,
        localAlbumSort = albumSort,
        localAlbumArtistSort = albumArtistSort,
        localAlbumArtist = albumArtist,
    )

    @Test
    fun naturalNumericSortingOrdersFilenamesFoldersAndTitlesProperly() {
        val alpha = LocalAlphabet(Locale.US, ignoreThe = false)
        val titles = listOf("Track 10", "Track 2", "Track 1", "Track 9").sortedWith(alpha::compare)
        assertEquals(listOf("Track 1", "Track 2", "Track 9", "Track 10"), titles)

        val files = listOf(
            song("10", "Z", path = "/music/10.flac"),
            song("2", "A", path = "/music/2.flac"),
            song("1", "M", path = "/music/1.flac"),
        )
        assertEquals(listOf("1", "2", "10"), files.sortedForLibrary(LocalMusicSort.FILENAME_ASC).map { it.videoId })
        assertEquals(listOf("10", "2", "1"), files.sortedForLibrary(LocalMusicSort.FILENAME_DESC).map { it.videoId })

        val folderTracks = listOf(
            song("c10", "Z", path = "/music/CD 10/01.flac"),
            song("c2", "A", path = "/music/CD 2/01.flac"),
            song("c1", "M", path = "/music/CD 1/01.flac"),
        )
        val tree = LocalGroups.folderTreeOf("local:all", "/music", folderTracks)
        assertEquals(listOf("CD 1", "CD 2", "CD 10"), tree.childFolders.map { it.title })
    }

    @Test
    fun folderDefaultSortUsesDiscTrackAndNaturalFilenameInsteadOfTitle() {
        val tagged = listOf(
            song("d2t1", "AAA", disc = 2, track = 1, path = "/music/Album/02-01.flac"),
            song("d1t2", "BBB", disc = 1, track = 2, path = "/music/Album/01-02.flac"),
            song("d1t1", "ZZZ", disc = 1, track = 1, path = "/music/Album/01-01.flac"),
        )
        assertEquals(listOf("d1t1", "d1t2", "d2t1"), tagged.sortedForFolder().map { it.videoId })

        val untagged = listOf(
            song("f10", "AAA", path = "/music/Mix/10 - AAA.flac"),
            song("f2", "BBB", path = "/music/Mix/2 - BBB.flac"),
            song("f1", "ZZZ", path = "/music/Mix/1 - ZZZ.flac"),
        )
        assertEquals(listOf("f1", "f2", "f10"), untagged.sortedForFolder().map { it.videoId })
    }

    @Test
    fun discOnlyAlbumAndTrackNumberSortAscendingAndDescendingWork() {
        val discOnly = listOf(
            song("d2", "Alpha", disc = 2, track = null, path = "/music/Alb/2-01.flac"),
            song("d1", "Zeta", disc = 1, track = null, path = "/music/Alb/1-01.flac"),
        )
        assertEquals(listOf("d1", "d2"), discOnly.sortedForAlbum().map { it.videoId })
        assertEquals(listOf("d1", "d2"), discOnly.sortedForDetailPage(SongSort.TRACK_NUMBER).map { it.videoId })
        assertEquals(listOf("d2", "d1"), discOnly.sortedForDetailPage(SongSort.TRACK_NUMBER_DESC).map { it.videoId })

        // Flat Songs tab Track Number sort groups by Album -> Disc -> Track.
        val multiAlbum = listOf(
            song("b1", "B1", album = "Beta", disc = 1, track = 1),
            song("a2", "A2", album = "Alpha", disc = 1, track = 2),
            song("a1", "A1", album = "Alpha", disc = 1, track = 1),
            song("b2", "B2", album = "Beta", disc = 2, track = 1),
        )
        assertEquals(
            listOf("a1", "a2", "b1", "b2"),
            multiAlbum.sortedForLibrary(LocalMusicSort.TRACK_NUMBER_ASC).map { it.videoId },
        )
    }

    @Test
    fun folderPathAndFileSizeSortsOrderProperlyWithMissingLast() {
        val songs = listOf(
            song("big", "Alpha", path = "/music/B/02.flac", track = 2, sizeBytes = 50_000_000L),
            song("small", "Beta", path = "/music/A/01.flac", track = 1, sizeBytes = 5_000_000L),
            song("mid", "Gamma", path = "/music/B/01.flac", track = 1, sizeBytes = 20_000_000L),
            song("nosize", "Delta", path = null, sizeBytes = null),
        )
        assertEquals(
            listOf("small", "mid", "big", "nosize"),
            songs.sortedForLibrary(LocalMusicSort.FOLDER_PATH_ASC).map { it.videoId },
        )
        assertEquals(
            listOf("mid", "big", "small", "nosize"),
            songs.sortedForLibrary(LocalMusicSort.FOLDER_PATH_DESC).map { it.videoId },
        )
        assertEquals(
            listOf("big", "mid", "small", "nosize"),
            songs.sortedForLibrary(LocalMusicSort.FILE_SIZE_DESC).map { it.videoId },
        )
        assertEquals(
            listOf("small", "mid", "big", "nosize"),
            songs.sortedForLibrary(LocalMusicSort.FILE_SIZE_ASC).map { it.videoId },
        )
        assertEquals(
            listOf("big", "mid", "small", "nosize"),
            songs.sortedForDetailPage(SongSort.FILE_SIZE_DESC).map { it.videoId },
        )
    }

    @Test
    fun embeddedSortTagsAlignBothListOrderAndAlphabetRail() {
        LocalGroups.clearCaches()
        val songs = listOf(
            song("1", "Prelude", artist = "Johann Sebastian Bach", album = "Works", artistSort = "Bach, Johann Sebastian", albumSort = "001 Works"),
            song("2", "Lemon", artist = "米津玄師", album = "Stray Sheep", artistSort = "よねづけんし"),
            song("3", "Hey Jude", artist = "The Beatles", album = "Past Masters", artistSort = "Beatles, The"),
            song("4", "Closer", artist = "Aaron Copland", album = "Appalachian"),
        )
        // Even with ignoreArticles = OFF, explicit ARTISTSORT "Beatles, The" still sorts under B.
        val alphaOff = LocalAlphabet.forArticles(Locale.US, LocalIgnoreArticles.OFF)
        val artists = LocalGroups.artistsOf("local:all", songs, albumArtists = false)
            .sortedLocalGroups(LocalMusicSort.TITLE_ASC, alphaOff)
        assertEquals(
            listOf("Aaron Copland", "Johann Sebastian Bach", "The Beatles", "米津玄師"),
            artists.map { it.title },
        )
        val rail = localLetterPositionsExplicit(
            artists.map { it.title to it.sortTitle },
            start = 0,
            columns = 1,
            alphabet = alphaOff,
        )
        assertEquals(mapOf("A" to 0, "B" to 1, "あ" to 3), rail)
    }

    @Test
    fun ignoreLeadingArticlesModesAndTabCacheInvalidationWork() {
        LocalGroups.clearCaches()
        val songs = listOf(
            song("1", "T1", album = "The Beatles"),
            song("2", "T2", album = "A Day to Remember"),
            song("3", "T3", album = "An Awesome Wave"),
            song("4", "T4", album = "A"),
            song("5", "T5", album = "Cinder"),
        )
        fun orderFor(mode: LocalIgnoreArticles): List<String> {
            val alpha = LocalAlphabet.forArticles(Locale.US, mode)
            return LocalGroups.getOrComputeSortedTabGroups(
                songs = songs,
                tabKey = "albums-articles-test",
                sort = LocalMusicSort.TITLE_ASC,
                alphabet = alpha,
            ) { LocalGroups.albumsOf("local:all", songs, emptyList()) }.map { it.title }
        }
        assertEquals(
            listOf("A", "A Day to Remember", "An Awesome Wave", "Cinder", "The Beatles"),
            orderFor(LocalIgnoreArticles.OFF),
        )
        assertEquals(
            listOf("A", "A Day to Remember", "An Awesome Wave", "The Beatles", "Cinder"),
            orderFor(LocalIgnoreArticles.THE),
        )
        // Under THE_A_AN: "A" stays "A", "An Awesome Wave" -> "Awesome Wave", "The Beatles" -> "Beatles", "Cinder", "A Day to Remember" -> "Day to Remember".
        assertEquals(
            listOf("A", "An Awesome Wave", "The Beatles", "Cinder", "A Day to Remember"),
            orderFor(LocalIgnoreArticles.THE_A_AN),
        )
    }

    @Test
    fun vorbisCommentReadsRepeatedArtistsDiscTrackAliasesAndSortTags() {
        val entries = listOf(
            "TITLE=Die With A Smile",
            "ARTIST=Lady Gaga",
            "ARTIST=Bruno Mars",
            "ARTIST=lady gaga",
            "ALBUM=Mayhem",
            "TRACK=3/12",
            "DISC=2/2",
            "ARTISTSORT=Gaga, Lady",
            "ALBUMSORT=Mayhem 2025",
            "ALBUMARTISTSORT=Gaga, Lady",
            "TITLESORT=Die With A Smile Sort",
        )
        val bos = ByteArrayOutputStream()
        fun writeLe32(v: Int) {
            bos.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        }
        val vendor = "ReChord".toByteArray(Charsets.UTF_8)
        writeLe32(vendor.size)
        bos.write(vendor)
        writeLe32(entries.size)
        for (e in entries) {
            val bytes = e.toByteArray(Charsets.UTF_8)
            writeLe32(bytes.size)
            bos.write(bytes)
        }
        val vorbisPayload = bos.toByteArray()

        // Wrap inside minimal FLAC stream (fLaC + VORBIS_COMMENT block type 4 marked last).
        val flac = ByteArrayOutputStream()
        flac.write("fLaC".toByteArray(Charsets.US_ASCII))
        flac.write(0x84) // last block + type 4 (VORBIS_COMMENT)
        flac.write((vorbisPayload.size ushr 16) and 0xFF)
        flac.write((vorbisPayload.size ushr 8) and 0xFF)
        flac.write(vorbisPayload.size and 0xFF)
        flac.write(vorbisPayload)

        val tags = FastAudioTagReader.readFlac(ByteArrayInputStream(flac.toByteArray()))
        assertNotNull(tags)
        assertEquals("Lady Gaga; Bruno Mars", tags?.artist)
        assertEquals(3, tags?.trackNumber)
        assertEquals(2, tags?.discNumber)
        assertEquals("Gaga, Lady", tags?.artistSort)
        assertEquals("Mayhem 2025", tags?.albumSort)
        assertEquals("Gaga, Lady", tags?.albumArtistSort)
        assertEquals("Die With A Smile Sort", tags?.titleSort)
    }

    @Test
    fun id3v24ReadsNullSeparatedMultiArtistsAndSortFrames() {
        fun frame(id: String, payload: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(id.toByteArray(Charsets.ISO_8859_1))
            val sz = payload.size
            // ID3v2.4 syncsafe 4-byte size
            out.write((sz ushr 21) and 0x7F)
            out.write((sz ushr 14) and 0x7F)
            out.write((sz ushr 7) and 0x7F)
            out.write(sz and 0x7F)
            out.write(0)
            out.write(0)
            out.write(payload)
            return out.toByteArray()
        }
        fun utf8Payload(text: String): ByteArray = byteArrayOf(3) + text.toByteArray(Charsets.UTF_8)

        val body = ByteArrayOutputStream()
        body.write(frame("TIT2", utf8Payload("Symphony No. 5")))
        body.write(frame("TPE1", utf8Payload("Ludwig van Beethoven\u0000Berlin Philharmonic")))
        body.write(frame("TSOP", utf8Payload("Beethoven, Ludwig van")))
        body.write(frame("TSOA", utf8Payload("005 Symphony")))
        body.write(frame("TSO2", utf8Payload("Beethoven, Ludwig van")))
        body.write(frame("TSOT", utf8Payload("Symphony 005")))
        val bodyBytes = body.toByteArray()

        val tag = ByteArrayOutputStream()
        tag.write("ID3".toByteArray(Charsets.ISO_8859_1))
        tag.write(4) // v2.4
        tag.write(0)
        tag.write(0)
        val total = bodyBytes.size
        tag.write((total ushr 21) and 0x7F)
        tag.write((total ushr 14) and 0x7F)
        tag.write((total ushr 7) and 0x7F)
        tag.write(total and 0x7F)
        tag.write(bodyBytes)

        val tags = FastAudioTagReader.readMp3Stream(ByteArrayInputStream(tag.toByteArray()))
        assertNotNull(tags)
        assertEquals("Ludwig van Beethoven; Berlin Philharmonic", tags?.artist)
        assertEquals("Beethoven, Ludwig van", tags?.artistSort)
        assertEquals("005 Symphony", tags?.albumSort)
        assertEquals("Beethoven, Ludwig van", tags?.albumArtistSort)
        assertEquals("Symphony 005", tags?.titleSort)
    }

    @Test
    fun auditFixesPartialAlbumSortPathSegmentGroupingJoinDedupAndTransitivity() {
        // 1. Partial ALBUMSORT on half the tracks never splits the album across other albums.
        val partial = listOf(
            song("a1", "One", album = "The Beatles", track = 1, albumSort = "Beatles, The"),
            song("a2", "Two", album = "The Beatles", track = 2, albumSort = null),
            song("m1", "Mid", album = "Coldplay", track = 1),
        )
        assertEquals(listOf("a1", "a2", "m1"), partial.sortedForLibrary(LocalMusicSort.ALBUM_ASC).map { it.videoId })

        // 2. Segment-wise path sort keeps `/music/CD 1/Sub` adjacent to `/music/CD 1` before `/music/CD 1 Bonus`.
        val pathSongs = listOf(
            song("bonus", "Bonus", path = "/music/CD 1 Bonus/01.flac"),
            song("sub", "Sub", path = "/music/CD 1/Sub/01.flac"),
            song("root", "Root", path = "/music/CD 1/01.flac"),
        )
        assertEquals(
            listOf("root", "sub", "bonus"),
            pathSongs.sortedForLibrary(LocalMusicSort.FOLDER_PATH_ASC).map { it.videoId },
        )

        // 3. joinUniqueTagValue deduplicates multi-value additions cleanly.
        assertEquals("A; B; C", FastAudioTagReader.joinUniqueTagValue("A; B", "A; B; C"))

        // 4. LocalAlphabet comparator satisfies strict weak ordering (reflexivity, antisymmetry, transitivity).
        val alpha = LocalAlphabet(Locale.US, ignoreThe = true)
        val tricky = listOf(
            "a-b", "ab", "a b", "a 1", "a 2", "a 10", "a 02", "a-1", "a-10",
            "Café 2", "Cafe 10", "Cafe 2", "The 2", "The 10", "2", "10", "02", "100",
        )
        val sorted = tricky.sortedWith(alpha::compare)
        for (x in sorted) {
            assertEquals(0, alpha.compare(x, x))
        }
        for (i in sorted.indices) {
            for (j in i + 1 until sorted.size) {
                val ij = alpha.compare(sorted[i], sorted[j])
                val ji = alpha.compare(sorted[j], sorted[i])
                assertEquals("Antisymmetry failed for ${sorted[i]} vs ${sorted[j]}", true, ij <= 0 && ji >= 0 && (ij == 0) == (ji == 0))
            }
        }
    }
}
