package com.music.bitchord

import com.music.bitchord.data.FastAudioTagReader
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.LocalMediaRepository
import com.music.bitchord.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class LocalMediaTagEnrichmentTest {

    private fun baseSong(
        id: String,
        title: String,
        artist: String,
        album: String?,
        albumArtist: String?,
        track: Int? = null,
        disc: Int? = null,
        path: String = "/storage/emulated/0/Music/Album/$id.flac",
    ) = Song(
        videoId = "local:$id",
        title = title,
        artist = artist,
        thumbnailUrl = null,
        albumName = album,
        localAlbumArtist = albumArtist,
        trackNumber = track,
        localDiscNumber = disc,
        localUri = "content://media/external/audio/media/$id",
        localPath = path,
    )

    @Test
    fun mergeMediaStoreFastTags_prefersEmbeddedTagsOverStaleMediaStore() {
        val stale = baseSong(
            id = "1",
            title = "01_stale_filename",
            artist = "Featured Artist",
            album = "Album (Wrong)",
            albumArtist = null,
            track = 99,
            disc = 1,
        )
        val fast = FastAudioTagReader.FastTags(
            title = "Real Track Title.flac",
            artist = "Primary Artist feat. Guest",
            album = "Real Album",
            albumArtist = "Primary Artist",
            trackNumber = 3,
            discNumber = 2,
            genre = "Indie Rock",
            year = 2024,
            sampleRateHz = 96_000,
            bitsPerSample = 24,
            channels = 2,
        )

        val merged = LocalMediaRepository.mergeMediaStoreFastTags(stale, fast, "FLAC", 42_000_000L)

        assertEquals("Real Track Title", merged.title)
        assertEquals("Primary Artist feat. Guest", merged.artist)
        assertEquals("Real Album", merged.albumName)
        assertEquals("Primary Artist", merged.localAlbumArtist)
        assertEquals(3, merged.trackNumber)
        assertEquals(2, merged.localDiscNumber)
        assertEquals("Indie Rock", merged.localGenre)
        assertEquals(2024, merged.localYear)
        assertTrue(merged.sourceHiRes)
        assertEquals("FLAC", merged.localFormat)
        assertEquals(42_000_000L, merged.localFileSizeBytes)
    }

    @Test
    fun mergeMediaStoreFastTags_fallsBackToMediaStoreWhenFastNullOrBlank() {
        val original = baseSong(
            id = "2",
            title = "MediaStore Title",
            artist = "MediaStore Artist",
            album = "MediaStore Album",
            albumArtist = "MediaStore Album Artist",
            track = 5,
            disc = 1,
        )
        val blankFast = FastAudioTagReader.FastTags(
            title = "   ",
            artist = "<unknown>",
            album = "",
            albumArtist = "null",
            trackNumber = 0,
            discNumber = -1,
            genre = "  ",
            year = 0,
        )

        val fromNull = LocalMediaRepository.mergeMediaStoreFastTags(original, null, "FLAC", 10_000L)
        val fromBlank = LocalMediaRepository.mergeMediaStoreFastTags(original, blankFast, "FLAC", 10_000L)

        for (merged in listOf(fromNull, fromBlank)) {
            assertEquals("MediaStore Title", merged.title)
            assertEquals("MediaStore Artist", merged.artist)
            assertEquals("MediaStore Album", merged.albumName)
            assertEquals("MediaStore Album Artist", merged.localAlbumArtist)
            assertEquals(5, merged.trackNumber)
            assertEquals(1, merged.localDiscNumber)
            assertNull(merged.localGenre)
            assertNull(merged.localYear)
        }
    }

    @Test
    fun mergeMediaStoreFastTags_reunitesSingleSplitTrackIntoAlbum() {
        val track1 = baseSong(
            id = "10",
            title = "Opening",
            artist = "Band",
            album = "Shared Album",
            albumArtist = "Band",
            track = 1,
        )
        // MediaStore wrote the track artist into ALBUM_ARTIST on track 2,
        // which splits track 2 into a separate album group from track 1.
        val splitTrack2 = baseSong(
            id = "11",
            title = "Collab Song",
            artist = "Band & Guest",
            album = "Shared Album",
            albumArtist = "Band & Guest",
            track = 2,
        )
        assertEquals(2, LocalGroups.albumsOf("local:all", listOf(track1, splitTrack2), emptyList()).size)

        val enrichedTrack2 = LocalMediaRepository.mergeMediaStoreFastTags(
            song = splitTrack2,
            fast = FastAudioTagReader.FastTags(
                album = "Shared Album",
                albumArtist = "Band",
            ),
            formatLabel = "FLAC",
            sizeBytes = 25_000_000L,
        )

        val albums = LocalGroups.albumsOf("local:all", listOf(track1, enrichedTrack2), emptyList())
        assertEquals(1, albums.size)
        assertEquals(2, albums.single().songs.size)
    }

    @Test
    fun mp3WithArtworkOnlyId3v2_doesNotWipeMediaStoreMetadata() {
        val dir = Files.createTempDirectory("rechord-mp3-meta-").toFile()
        try {
            val mp3 = File(dir, "art_only.mp3")
            val apicPayload = ByteArrayOutputStream().apply {
                write(0)
                write("image/jpeg".toByteArray(Charsets.ISO_8859_1))
                write(0)
                write(3)
                write(0)
                write(ByteArray(32) { 0x5A })
            }.toByteArray()
            val body = ByteArrayOutputStream().apply {
                write("APIC".toByteArray(Charsets.ISO_8859_1))
                writeBe32(apicPayload.size)
                write(0); write(0)
                write(apicPayload)
            }.toByteArray()
            val out = ByteArrayOutputStream().apply {
                write("ID3".toByteArray(Charsets.ISO_8859_1))
                write(3); write(0); write(0)
                writeSyncSafe32(body.size)
                write(body)
                // Minimal MPEG1 Layer III frame header (44.1 kHz, stereo)
                write(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00))
                write(ByteArray(128))
            }
            mp3.writeBytes(out.toByteArray())

            val parsed = FastAudioTagReader.readFile(mp3)
            assertNotNull(parsed)
            assertFalse("Artwork-only ID3v2 must not set hasMetadataBlock=true", parsed!!.hasMetadataBlock)

            val original = baseSong(
                id = "20",
                title = "MediaStore Song",
                artist = "MediaStore Artist",
                album = "MediaStore Album",
                albumArtist = "MediaStore Album Artist",
                track = 4,
                disc = 2,
                path = mp3.path,
            ).copy(localGenre = "Jazz", localYear = 1999)

            val merged = LocalMediaRepository.mergeMediaStoreFastTags(original, parsed, "MP3", mp3.length())
            assertEquals("MediaStore Album", merged.albumName)
            assertEquals("MediaStore Album Artist", merged.localAlbumArtist)
            assertEquals(4, merged.trackNumber)
            assertEquals(2, merged.localDiscNumber)
            assertEquals("Jazz", merged.localGenre)
            assertEquals(1999, merged.localYear)
            assertEquals(44_100, merged.localSampleRateHz)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun wavWithSoftwareOnlyListInfo_doesNotWipeMediaStoreMetadata() {
        val dir = Files.createTempDirectory("rechord-wav-meta-").toFile()
        try {
            val wav = File(dir, "isft_only.wav")
            val fmt = ByteArray(16).apply {
                // PCM format=1, ch=2, sr=44100, byteRate=176400, blockAlign=4, bps=16
                putLe16(0, 1); putLe16(2, 2); putLe32(4, 44_100)
                putLe32(8, 176_400); putLe16(12, 4); putLe16(14, 16)
            }
            val software = "Lavf60.16.100\u0000".toByteArray(Charsets.UTF_8)
            val infoPayload = ByteArrayOutputStream().apply {
                write("INFO".toByteArray(Charsets.ISO_8859_1))
                write("ISFT".toByteArray(Charsets.ISO_8859_1))
                writeLe32(software.size)
                write(software)
                if ((software.size and 1) != 0) write(0)
            }.toByteArray()
            val data = ByteArray(64)
            val riffBody = ByteArrayOutputStream().apply {
                write("WAVE".toByteArray(Charsets.ISO_8859_1))
                write("fmt ".toByteArray(Charsets.ISO_8859_1)); writeLe32(fmt.size); write(fmt)
                write("LIST".toByteArray(Charsets.ISO_8859_1)); writeLe32(infoPayload.size); write(infoPayload)
                write("data".toByteArray(Charsets.ISO_8859_1)); writeLe32(data.size); write(data)
            }.toByteArray()
            wav.writeBytes(
                ByteArrayOutputStream().apply {
                    write("RIFF".toByteArray(Charsets.ISO_8859_1))
                    writeLe32(riffBody.size)
                    write(riffBody)
                }.toByteArray(),
            )

            val parsed = FastAudioTagReader.readFile(wav)
            assertNotNull(parsed)
            assertFalse("ISFT-only LIST/INFO must not set hasMetadataBlock=true", parsed!!.hasMetadataBlock)
            assertEquals(44_100, parsed.sampleRateHz)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun wavWithLargeCoverBeforeId3TextFrames_parsesTagsPast512Kb() {
        val dir = Files.createTempDirectory("rechord-wav-big-apic-").toFile()
        try {
            val wav = File(dir, "big_apic.wav")
            val fmt = ByteArray(16).apply {
                putLe16(0, 1); putLe16(2, 2); putLe32(4, 48_000)
                putLe32(8, 192_000); putLe16(12, 4); putLe16(14, 16)
            }
            val apicPayload = ByteArrayOutputStream().apply {
                write(0)
                write("image/jpeg".toByteArray(Charsets.ISO_8859_1))
                write(0); write(3); write(0)
                write(ByteArray(600 * 1024) { 0x11 })
            }.toByteArray()
            val id3Body = ByteArrayOutputStream().apply {
                write("APIC".toByteArray(Charsets.ISO_8859_1)); writeBe32(apicPayload.size); write(0); write(0); write(apicPayload)
                writeId3v23TextFrame("TIT2", "After Cover Title")
                writeId3v23TextFrame("TPE1", "After Cover Artist")
                writeId3v23TextFrame("TALB", "After Cover Album")
                writeId3v23TextFrame("TYER", "2025")
            }.toByteArray()
            val id3Chunk = ByteArrayOutputStream().apply {
                write("ID3".toByteArray(Charsets.ISO_8859_1))
                write(3); write(0); write(0)
                writeSyncSafe32(id3Body.size)
                write(id3Body)
            }.toByteArray()
            val data = ByteArray(64)
            val riffBody = ByteArrayOutputStream().apply {
                write("WAVE".toByteArray(Charsets.ISO_8859_1))
                write("fmt ".toByteArray(Charsets.ISO_8859_1)); writeLe32(fmt.size); write(fmt)
                write("data".toByteArray(Charsets.ISO_8859_1)); writeLe32(data.size); write(data)
                write("id3 ".toByteArray(Charsets.ISO_8859_1)); writeLe32(id3Chunk.size); write(id3Chunk)
                if ((id3Chunk.size and 1) != 0) write(0)
            }.toByteArray()
            wav.writeBytes(
                ByteArrayOutputStream().apply {
                    write("RIFF".toByteArray(Charsets.ISO_8859_1))
                    writeLe32(riffBody.size)
                    write(riffBody)
                }.toByteArray(),
            )

            val parsed = FastAudioTagReader.readFile(wav)
            assertNotNull(parsed)
            assertTrue(parsed!!.hasMetadataBlock)
            assertEquals("After Cover Title", parsed.title)
            assertEquals("After Cover Artist", parsed.artist)
            assertEquals("After Cover Album", parsed.album)
            assertEquals(2025, parsed.year)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mp4SeekReader_parsesSortTags() {
        val dir = Files.createTempDirectory("rechord-m4a-sort-").toFile()
        try {
            val m4a = File(dir, "sort_tags.m4a")
            val ilst = ByteArrayOutputStream().apply {
                writeMp4TextAtom("\u00A9nam", "The Song")
                writeMp4TextAtom("sonm", "Song, The")
                writeMp4TextAtom("soar", "Artist, The")
                writeMp4TextAtom("soal", "Album, The")
                writeMp4TextAtom("soaa", "Album Artist, The")
            }.toByteArray()
            val meta = ByteArrayOutputStream().apply {
                write(ByteArray(4)) // version/flags
                writeMp4Box("ilst", ilst)
            }.toByteArray()
            val udta = ByteArrayOutputStream().apply { writeMp4Box("meta", meta) }.toByteArray()
            val moov = ByteArrayOutputStream().apply { writeMp4Box("udta", udta) }.toByteArray()
            m4a.writeBytes(
                ByteArrayOutputStream().apply {
                    writeMp4Box("ftyp", "M4A \u0000\u0000\u0000\u0000isom".toByteArray(Charsets.ISO_8859_1))
                    writeMp4Box("moov", moov)
                }.toByteArray(),
            )

            val parsed = FastAudioTagReader.readFile(m4a)
            assertNotNull(parsed)
            assertTrue(parsed!!.hasMetadataBlock)
            assertEquals("Song, The", parsed.titleSort)
            assertEquals("Artist, The", parsed.artistSort)
            assertEquals("Album, The", parsed.albumSort)
            assertEquals("Album Artist, The", parsed.albumArtistSort)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun apeV2WithEncoderOnlyTag_returnsNullAndPreservesMediaStoreMetadata() {
        val dir = Files.createTempDirectory("rechord-ape-encoder-").toFile()
        try {
            val wv = File(dir, "encoder_only.wv")
            val key = "Encoder".toByteArray(Charsets.US_ASCII)
            val value = "WavPack 5.6.0".toByteArray(Charsets.UTF_8)
            val item = ByteArrayOutputStream().apply {
                writeLe32(value.size)
                writeLe32(0) // UTF-8 text item
                write(key)
                write(0)
                write(value)
            }.toByteArray()
            val tagSize = item.size + 32 // items + footer
            val footer = ByteArrayOutputStream().apply {
                write("APETAGEX".toByteArray(Charsets.US_ASCII))
                writeLe32(2000) // APEv2
                writeLe32(tagSize)
                writeLe32(1) // itemCount
                writeLe32(0) // flags
                write(ByteArray(8)) // reserved
            }.toByteArray()
            wv.writeBytes(
                ByteArrayOutputStream().apply {
                    write(ByteArray(64))
                    write(item)
                    write(footer)
                }.toByteArray(),
            )

            assertNull("Encoder-only APEv2 must return null so MediaStore/retriever fallback runs", FastAudioTagReader.readFile(wv))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun schemaVersion_bumpedForMetadataRescan() {
        assertTrue(FastAudioTagReader.SCHEMA_VERSION >= 8)
    }

    @Test
    fun malformedDffWithOverflowSubchunkSize_terminatesWithoutHang() {
        val dir = Files.createTempDirectory("rechord-dff-overflow-").toFile()
        try {
            val dff = File(dir, "malformed_overflow.dff")
            // PROP chunk with SND + unknown subchunk whose 64-bit size = Long.MAX_VALUE - 11
            // (previously overflowed `p + subSz` to negative and looped infinitely).
            val propBody = ByteArrayOutputStream().apply {
                write("SND ".toByteArray(Charsets.ISO_8859_1))
                write("XXXX".toByteArray(Charsets.ISO_8859_1))
                writeBe64(Long.MAX_VALUE - 11L)
                write(ByteArray(16))
            }.toByteArray()
            val frm8Body = ByteArrayOutputStream().apply {
                write("DSD ".toByteArray(Charsets.ISO_8859_1))
                write("PROP".toByteArray(Charsets.ISO_8859_1))
                writeBe64(propBody.size.toLong())
                write(propBody)
            }.toByteArray()
            dff.writeBytes(
                ByteArrayOutputStream().apply {
                    write("FRM8".toByteArray(Charsets.ISO_8859_1))
                    writeBe64(frm8Body.size.toLong())
                    write(frm8Body)
                }.toByteArray(),
            )
            // Must finish immediately rather than hanging in an infinite loop.
            assertNull(FastAudioTagReader.readFile(dff))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun ByteArray.putLe16(off: Int, value: Int) {
        this[off] = (value and 0xFF).toByte()
        this[off + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun ByteArray.putLe32(off: Int, value: Int) {
        this[off] = (value and 0xFF).toByte()
        this[off + 1] = ((value ushr 8) and 0xFF).toByte()
        this[off + 2] = ((value ushr 16) and 0xFF).toByte()
        this[off + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun ByteArrayOutputStream.writeLe32(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 24) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeBe32(value: Int) {
        write((value ushr 24) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 8) and 0xFF)
        write(value and 0xFF)
    }

    private fun ByteArrayOutputStream.writeBe64(value: Long) {
        for (shift in 56 downTo 0 step 8) {
            write(((value ushr shift) and 0xFFL).toInt())
        }
    }

    private fun ByteArrayOutputStream.writeSyncSafe32(value: Int) {
        write((value ushr 21) and 0x7F)
        write((value ushr 14) and 0x7F)
        write((value ushr 7) and 0x7F)
        write(value and 0x7F)
    }

    private fun ByteArrayOutputStream.writeId3v23TextFrame(id: String, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        write(id.toByteArray(Charsets.ISO_8859_1))
        writeBe32(1 + bytes.size)
        write(0); write(0)
        write(3) // UTF-8
        write(bytes)
    }

    private fun ByteArrayOutputStream.writeMp4Box(type: String, payload: ByteArray) {
        writeBe32(8 + payload.size)
        write(type.toByteArray(Charsets.ISO_8859_1))
        write(payload)
    }

    private fun ByteArrayOutputStream.writeMp4TextAtom(type: String, value: String) {
        val text = value.toByteArray(Charsets.UTF_8)
        val data = ByteArrayOutputStream().apply {
            writeBe32(16 + text.size)
            write("data".toByteArray(Charsets.ISO_8859_1))
            writeBe32(1) // UTF-8
            writeBe32(0) // locale
            write(text)
        }.toByteArray()
        writeMp4Box(type, data)
    }
}
