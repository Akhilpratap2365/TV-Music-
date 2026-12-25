package com.music.bitchord

import com.music.bitchord.data.FastAudioTagReader
import com.music.bitchord.data.LocalMediaRepository
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.tags.AudioTagCodecRegistry
import com.music.bitchord.data.tags.EditableTags
import com.music.bitchord.data.tags.OggTagCodec
import com.music.bitchord.data.tags.TagIo
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioTagCodecsRoundTripTest {

    private val sampleTags = EditableTags(
        title = "Bohemian Rhapsody",
        artist = "Queen",
        album = "A Night at the Opera",
        albumArtist = "Queen",
        trackNumber = 11,
        discNumber = 1,
        genre = "Classic Rock",
        year = "1975",
    )

    private fun tempDir(): File = Files.createTempDirectory("rechord-tag-codecs").toFile().apply { deleteOnExit() }

    private fun rewriteAndRead(input: File, extHint: String? = null, tags: EditableTags = sampleTags): Pair<File, FastAudioTagReader.FastTags> {
        val output = File(input.parentFile, "out.${input.extension}")
        val codec = AudioTagCodecRegistry.resolve(input, extHint)
        assertNotNull("Expected codec for ${input.name}", codec)
        assertTrue("Codec ${codec!!.name} failed for ${input.name}", codec.rewrite(input, output, tags))
        val parsed = FastAudioTagReader.readFile(output)
        assertNotNull("FastAudioTagReader failed to read ${output.name}", parsed)
        return output to parsed!!
    }

    private fun assertMatchesSample(parsed: FastAudioTagReader.FastTags, tags: EditableTags = sampleTags) {
        assertEquals(tags.title, parsed.title)
        assertEquals(tags.artist, parsed.artist)
        assertEquals(tags.album.ifBlank { null }, parsed.album)
        assertEquals(tags.albumArtist.ifBlank { null }, parsed.albumArtist)
        assertEquals(tags.trackNumber, parsed.trackNumber)
        assertEquals(tags.discNumber, parsed.discNumber)
        assertEquals(tags.genre.ifBlank { null }, parsed.genre)
        assertEquals(tags.year.toIntOrNull(), parsed.year)
        assertTrue("Expected hasMetadataBlock=true", parsed.hasMetadataBlock)
    }

    @Test
    fun id3v24WithFooterPreservesVersionArtworkAndAudio() {
        val dir = tempDir()
        val input = File(dir, "v24.mp3")
        val fakeAudio = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00, 0x42, 0x43, 0x44)
        val fakeCover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xAA.toByte(), 0xBB.toByte(), 0xFF.toByte(), 0xD9.toByte())

        val apicPayload = ByteArrayOutputStream().apply {
            write(0); write("image/jpeg".toByteArray(Charsets.ISO_8859_1)); write(0); write(3); write(0); write(fakeCover)
        }.toByteArray()
        val body = ByteArrayOutputStream().apply {
            write("APIC".toByteArray(Charsets.ISO_8859_1))
            val sz = apicPayload.size
            write((sz ushr 21) and 0x7F); write((sz ushr 14) and 0x7F); write((sz ushr 7) and 0x7F); write(sz and 0x7F)
            write(0); write(0)
            write(apicPayload)
        }.toByteArray()
        val bsz = body.size
        val tag = ByteArrayOutputStream().apply {
            // ID3v2.4.0 with footer flag (0x10)
            write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0x10))
            write(byteArrayOf(((bsz ushr 21) and 0x7F).toByte(), ((bsz ushr 14) and 0x7F).toByte(), ((bsz ushr 7) and 0x7F).toByte(), (bsz and 0x7F).toByte()))
            write(body)
            // 10-byte `3DI` footer
            write(byteArrayOf('3'.code.toByte(), 'D'.code.toByte(), 'I'.code.toByte(), 4, 0, 0x10, 0, 0, 0, 0))
            write(fakeAudio)
        }.toByteArray()
        input.writeBytes(tag)

        val (output, parsed) = rewriteAndRead(input)
        assertMatchesSample(parsed)
        val outBytes = output.readBytes()
        assertEquals(4, outBytes[3].toInt() and 0xFF) // Preserved ID3v2.4
        assertArrayEquals(fakeAudio, outBytes.copyOfRange(outBytes.size - fakeAudio.size, outBytes.size))
        val preservedCover = FastAudioTagReader.readEmbeddedPictureFile(output)
        assertNotNull(preservedCover)
        assertArrayEquals(fakeCover, preservedCover)
    }

    @Test
    fun id3v22UpgradesPicToApicWithoutDroppingArtwork() {
        val dir = tempDir()
        val input = File(dir, "legacy.mp3")
        val fakeAudio = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00, 0x55, 0x66)
        val fakeCover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x11, 0x22, 0xFF.toByte(), 0xD9.toByte())
        val picPayload = ByteArrayOutputStream().apply {
            write(0); write("JPG".toByteArray(Charsets.ISO_8859_1)); write(3); write(0); write(fakeCover)
        }.toByteArray()
        val body = ByteArrayOutputStream().apply {
            write("PIC".toByteArray(Charsets.ISO_8859_1))
            write((picPayload.size ushr 16) and 0xFF); write((picPayload.size ushr 8) and 0xFF); write(picPayload.size and 0xFF)
            write(picPayload)
        }.toByteArray()
        val bsz = body.size
        input.writeBytes(
            byteArrayOf(
                'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 2, 0, 0,
                ((bsz ushr 21) and 0x7F).toByte(), ((bsz ushr 14) and 0x7F).toByte(),
                ((bsz ushr 7) and 0x7F).toByte(), (bsz and 0x7F).toByte(),
            ) + body + fakeAudio,
        )

        val (output, parsed) = rewriteAndRead(input)
        assertMatchesSample(parsed)
        val preservedCover = FastAudioTagReader.readEmbeddedPictureFile(output)
        assertNotNull(preservedCover)
        assertArrayEquals(fakeCover, preservedCover)
    }

    @Test
    fun mp4StreamingHandlesLeadingAndTrailingMoovAndPatchesStcoAccurately() {
        val dir = tempDir()
        val ftyp = mp4Box("ftyp", "M4A ".toByteArray() + ByteArray(8))
        val mdatPayload = ByteArray(1024) { (it and 0xFF).toByte() }
        val mdat = mp4Box("mdat", mdatPayload)

        // Case 1: Leading moov (ftyp -> moov -> mdat): stco offset MUST shift by delta.
        val initStcoLeading = mp4Stco(0)
        val moovPlaceholder = mp4Box("moov", mp4Box("trak", mp4Box("mdia", mp4Box("minf", mp4Box("stbl", initStcoLeading)))))
        val origMdatStart = ftyp.size + moovPlaceholder.size + 8
        val moovLeading = mp4Box("moov", mp4Box("trak", mp4Box("mdia", mp4Box("minf", mp4Box("stbl", mp4Stco(origMdatStart))))))
        val leadingFile = File(dir, "leading.m4a").apply { writeBytes(ftyp + moovLeading + mdat) }

        val (outLead, parsedLead) = rewriteAndRead(leadingFile)
        assertMatchesSample(parsedLead)
        val leadBytes = outLead.readBytes()
        val delta = leadBytes.size - leadingFile.length().toInt()
        assertTrue(delta > 0)
        val newStcoOff = findFirstStcoOffset(leadBytes)
        assertEquals(origMdatStart + delta, newStcoOff)
        assertArrayEquals(mdatPayload, leadBytes.copyOfRange(newStcoOff, newStcoOff + mdatPayload.size))

        // Case 2: Trailing moov (ftyp -> mdat -> moov): stco offset BEFORE moov MUST NOT shift!
        val trailingMdatDataStart = ftyp.size + 8
        val moovTrailing = mp4Box("moov", mp4Box("trak", mp4Box("mdia", mp4Box("minf", mp4Box("stbl", mp4Stco(trailingMdatDataStart))))))
        val trailingFile = File(dir, "trailing.aac").apply { writeBytes(ftyp + mdat + moovTrailing) }

        val (outTrail, parsedTrail) = rewriteAndRead(trailingFile)
        assertMatchesSample(parsedTrail)
        val trailBytes = outTrail.readBytes()
        assertEquals(trailingMdatDataStart, findFirstStcoOffset(trailBytes))
        assertArrayEquals(mdatPayload, trailBytes.copyOfRange(trailingMdatDataStart, trailingMdatDataStart + mdatPayload.size))
    }

    @Test
    fun oggVorbisAndOpusRoundTripPreserveHeadersAudioAndMultiPageComments() {
        val dir = tempDir()
        // Ogg Opus
        val opusHead = ByteArray(19).apply {
            "OpusHead".toByteArray(Charsets.US_ASCII).copyInto(this, 0)
            this[8] = 1
            this[9] = 2 // stereo
        }
        val opusTags = "OpusTags".toByteArray(Charsets.US_ASCII) + encodeVorbisComment("libopus", listOf("R128_TRACK_GAIN" to "-256"))
        val audioPayload = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06)
        val opusFile = File(dir, "track.opus").apply {
            writeBytes(
                buildOggPage(0x02, 0L, 42, 0, opusHead) +
                    buildOggPage(0x00, 0L, 42, 1, opusTags) +
                    buildOggPage(0x04, 960L, 42, 2, audioPayload),
            )
        }
        val (_, parsedOpus) = rewriteAndRead(opusFile)
        assertMatchesSample(parsedOpus)
        assertEquals(48_000, parsedOpus.sampleRateHz)
        assertEquals(2, parsedOpus.channels)
        assertNotNull(parsedOpus.replayGainTrackDb)

        // Ogg Vorbis with co-located setup packet on page 1
        val vorbisId = ByteArray(30).apply {
            this[0] = 0x01
            "vorbis".toByteArray(Charsets.US_ASCII).copyInto(this, 1)
            this[11] = 2
            TagIo.writeLe32Bytes(this, 12, 44_100)
        }
        val vorbisComment = byteArrayOf(0x03) + "vorbis".toByteArray(Charsets.US_ASCII) +
            encodeVorbisComment("libvorbis", listOf("REPLAYGAIN_TRACK_GAIN" to "-3.5 dB")) + byteArrayOf(0x01)
        val vorbisSetup = byteArrayOf(0x05) + "vorbis".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x77, 0x88.toByte())
        val vorbisFile = File(dir, "track.ogg").apply {
            writeBytes(
                buildOggPage(0x02, 0L, 7, 0, vorbisId) +
                    buildOggPageMultiPacket(0x00, 0L, 7, 1, listOf(vorbisComment, vorbisSetup)) +
                    buildOggPage(0x04, 1024L, 7, 2, audioPayload),
            )
        }
        val (outVorbis, parsedVorbis) = rewriteAndRead(vorbisFile)
        assertMatchesSample(parsedVorbis)
        assertEquals(44_100, parsedVorbis.sampleRateHz)
        assertEquals(-3.5f, parsedVorbis.replayGainTrackDb!!, 0.01f)
        // Verify setup packet magic survived in output
        assertTrue(String(outVorbis.readBytes(), Charsets.ISO_8859_1).contains("\u0005vorbis"))
    }

    @Test
    fun wavAndAiffRoundTripPreservePcmAudioAndReadTrailingId3() {
        val dir = tempDir()
        val pcm = ByteArray(4096) { (it * 7 and 0xFF).toByte() }

        // WAV
        val fmt = ByteArray(16).apply {
            this[0] = 1; this[2] = 2 // PCM stereo
            TagIo.writeLe32Bytes(this, 4, 48_000)
            TagIo.writeLe32Bytes(this, 8, 48_000 * 6) // 24-bit stereo byteRate
            this[14] = 24
        }
        val wavBody = ByteArrayOutputStream().apply {
            write("WAVE".toByteArray())
            write("fmt ".toByteArray()); TagIo.writeLe32(this, fmt.size); write(fmt)
            write("data".toByteArray()); TagIo.writeLe32(this, pcm.size); write(pcm)
        }.toByteArray()
        val wavFile = File(dir, "hi_res.wav").apply {
            val out = ByteArrayOutputStream()
            out.write("RIFF".toByteArray()); TagIo.writeLe32(out, wavBody.size); out.write(wavBody)
            writeBytes(out.toByteArray())
        }
        val (outWav, parsedWav) = rewriteAndRead(wavFile)
        assertMatchesSample(parsedWav)
        assertEquals(48_000, parsedWav.sampleRateHz)
        assertEquals(24, parsedWav.bitsPerSample)
        assertTrue(indexOfBytes(outWav.readBytes(), pcm) >= 0)

        // AIFF
        val comm = ByteArray(18).apply {
            this[1] = 2 // 2ch
            TagIo.writeBe32Bytes(this, 2, 44_100) // 1s frames
            this[7] = 16 // 16-bit
            // 44100.0 in 80-bit IEEE extended: 0x400E, 0xAC44, 0,0,0,0,0,0
            this[8] = 0x40; this[9] = 0x0E; this[10] = 0xAC.toByte(); this[11] = 0x44
        }
        val ssnd = ByteArray(8) + pcm
        val aiffBody = ByteArrayOutputStream().apply {
            write("AIFF".toByteArray())
            write("COMM".toByteArray()); TagIo.writeBe32(this, comm.size); write(comm)
            write("SSND".toByteArray()); TagIo.writeBe32(this, ssnd.size); write(ssnd)
        }.toByteArray()
        val aiffFile = File(dir, "studio.aiff").apply {
            val out = ByteArrayOutputStream()
            out.write("FORM".toByteArray()); TagIo.writeBe32(out, aiffBody.size); out.write(aiffBody)
            writeBytes(out.toByteArray())
        }
        val (outAiff, parsedAiff) = rewriteAndRead(aiffFile)
        assertMatchesSample(parsedAiff)
        assertEquals(44_100, parsedAiff.sampleRateHz)
        assertEquals(16, parsedAiff.bitsPerSample)
        assertTrue(indexOfBytes(outAiff.readBytes(), pcm) >= 0)
    }

    @Test
    fun dsfAndDffRoundTripUpdateHeadersAndPreserveDsdPayload() {
        val dir = tempDir()
        val dsdAudio = ByteArray(2048) { (it xor 0x5A).toByte() }

        // DSF
        val dsdHdr = ByteArray(28).apply {
            "DSD ".toByteArray().copyInto(this, 0)
            TagIo.writeLe64Bytes(this, 4, 28L)
            TagIo.writeLe64Bytes(this, 12, (28 + 52 + 12 + dsdAudio.size).toLong())
            TagIo.writeLe64Bytes(this, 20, 0L)
        }
        val fmtChunk = ByteArray(52).apply {
            "fmt ".toByteArray().copyInto(this, 0)
            TagIo.writeLe64Bytes(this, 4, 52L)
            TagIo.writeLe32Bytes(this, 24, 2)
            TagIo.writeLe32Bytes(this, 28, 2_822_400)
            TagIo.writeLe32Bytes(this, 32, 1)
            TagIo.writeLe64Bytes(this, 36, 2_822_400L)
        }
        val dataChunk = ByteArrayOutputStream().apply {
            write("data".toByteArray())
            val sz = ByteArray(8); TagIo.writeLe64Bytes(sz, 0, (12 + dsdAudio.size).toLong()); write(sz)
            write(dsdAudio)
        }.toByteArray()
        val dsfFile = File(dir, "sacd.dsf").apply { writeBytes(dsdHdr + fmtChunk + dataChunk) }
        val (outDsf, parsedDsf) = rewriteAndRead(dsfFile)
        assertMatchesSample(parsedDsf)
        assertEquals(2_822_400, parsedDsf.sampleRateHz)
        val outDsfBytes = outDsf.readBytes()
        assertEquals(outDsfBytes.size.toLong(), TagIo.le64(outDsfBytes, 12))
        assertEquals((28 + 52 + 12 + dsdAudio.size).toLong(), TagIo.le64(outDsfBytes, 20))
        assertTrue(indexOfBytes(outDsfBytes, dsdAudio) >= 0)

        // DFF
        val propPayload = ByteArrayOutputStream().apply {
            write("SND ".toByteArray())
            write("FS  ".toByteArray()); TagIo.writeBe64(this, 4L); TagIo.writeBe32(this, 2_822_400)
            write("CHNL".toByteArray()); TagIo.writeBe64(this, 2L); write(0); write(2)
        }.toByteArray()
        val dffInner = ByteArrayOutputStream().apply {
            write("DSD ".toByteArray())
            write("FVER".toByteArray()); TagIo.writeBe64(this, 4L); TagIo.writeBe32(this, 0x01050000)
            write("PROP".toByteArray()); TagIo.writeBe64(this, propPayload.size.toLong()); write(propPayload)
            write("DSD ".toByteArray()); TagIo.writeBe64(this, dsdAudio.size.toLong()); write(dsdAudio)
        }.toByteArray()
        val dffFile = File(dir, "sacd.dff").apply {
            val out = ByteArrayOutputStream()
            out.write("FRM8".toByteArray()); TagIo.writeBe64(out, dffInner.size.toLong()); out.write(dffInner)
            writeBytes(out.toByteArray())
        }
        val (outDff, parsedDff) = rewriteAndRead(dffFile)
        assertMatchesSample(parsedDff)
        assertEquals(2_822_400, parsedDff.sampleRateHz)
        assertTrue(indexOfBytes(outDff.readBytes(), dsdAudio) >= 0)
    }

    @Test
    fun wavPackAndApeRoundTripPreserveAudioAndBinaryCover() {
        val dir = tempDir()
        val wvAudio = "wvpk".toByteArray() + ByteArray(512) { it.toByte() }
        val wvFile = File(dir, "lossless.wv").apply { writeBytes(wvAudio) }
        val (outWv, parsedWv) = rewriteAndRead(wvFile)
        assertMatchesSample(parsedWv)
        assertArrayEquals(wvAudio, outWv.readBytes().copyOfRange(0, wvAudio.size))

        val apeAudio = "MAC ".toByteArray() + ByteArray(512) { (255 - it).toByte() }
        val apeFile = File(dir, "lossless.ape").apply { writeBytes(apeAudio) }
        val (outApe, parsedApe) = rewriteAndRead(apeFile)
        assertMatchesSample(parsedApe)
        assertArrayEquals(apeAudio, outApe.readBytes().copyOfRange(0, apeAudio.size))
    }

    @Test
    fun webmMatroskaRoundTripVoidsInlineTagsWithoutShiftingClusterOffset() {
        val dir = tempDir()
        val ebml = ebmlElem(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()), ByteArray(8))
        val oldTags = ebmlElem(
            byteArrayOf(0x12, 0x54, 0xC3.toByte(), 0x67),
            ebmlElem(
                byteArrayOf(0x73, 0x73),
                ebmlElem(byteArrayOf(0x63, 0xC0.toByte()), ByteArray(0)) +
                    ebmlElem(
                        byteArrayOf(0x67, 0xC8.toByte()),
                        ebmlElem(byteArrayOf(0x45, 0xA3.toByte()), "LYRICS".toByteArray()) +
                            ebmlElem(byteArrayOf(0x44, 0x87.toByte()), "[00:01.00] Hello".toByteArray()),
                    ),
            ),
        )
        val cluster = ebmlElem(byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75), ByteArray(256) { 0x33 })
        val segContent = oldTags + cluster
        // 8-byte VINT width for Segment size so it can grow cleanly.
        val segSizeVint = ByteArray(8).apply {
            var v = segContent.size.toLong()
            for (i in 7 downTo 0) { this[i] = (v and 0xFF).toByte(); v = v ushr 8 }
            this[0] = (this[0].toInt() or 0x01).toByte()
        }
        val origBytes = ebml + byteArrayOf(0x18, 0x53.toByte(), 0x80.toByte(), 0x67) + segSizeVint + segContent
        val origClusterOffset = indexOfBytes(origBytes, cluster)
        assertTrue(origClusterOffset > 0)

        val webmFile = File(dir, "download.webm").apply { writeBytes(origBytes) }
        val (outWebm, parsedWebm) = rewriteAndRead(webmFile)
        assertMatchesSample(parsedWebm)
        val outBytes = outWebm.readBytes()
        assertEquals("Cluster offset must not shift when inline Tags are voided", origClusterOffset, indexOfBytes(outBytes, cluster))
        assertTrue("Preserved LYRICS simple tag", String(outBytes, Charsets.UTF_8).contains("[00:01.00] Hello"))
    }

    @Test
    fun mergeMediaStoreFastTagsRespectsClearedFieldsWhenMetadataBlockPresent() {
        val mediaStoreSong = Song(
            videoId = "content://media/external/audio/media/99",
            title = "Old Title",
            artist = "Old Artist",
            thumbnailUrl = null,
            albumName = "Stale Album",
            localAlbumArtist = "Stale Album Artist",
            trackNumber = 7,
            localDiscNumber = 2,
            localGenre = "Stale Genre",
            localYear = 2001,
            localPath = "/Music/test.flac",
        )
        val clearedFast = FastAudioTagReader.FastTags(
            title = "Updated Title",
            artist = "Updated Artist",
            album = null,
            albumArtist = null,
            trackNumber = null,
            discNumber = null,
            genre = null,
            year = null,
            hasMetadataBlock = true,
        )
        val merged = LocalMediaRepository.mergeMediaStoreFastTags(mediaStoreSong, clearedFast, "FLAC", 12345L)
        assertEquals("Updated Title", merged.title)
        assertEquals("Updated Artist", merged.artist)
        assertNull(merged.albumName)
        assertNull(merged.localAlbumArtist)
        assertNull(merged.trackNumber)
        assertNull(merged.localDiscNumber)
        assertNull(merged.localGenre)
        assertNull(merged.localYear)
    }

    @Test
    fun malformedWavAiffDffAndCorruptOggFailClosedWithoutDroppingAudio() {
        val dir = tempDir()
        val pcm = ByteArray(1024) { 0x2A }

        // 1. WAV with crashed-recorder RIFF size = 0 MUST fail closed (never drop fmt/data!)
        val badWav = File(dir, "bad_size.wav").apply {
            val out = ByteArrayOutputStream()
            out.write("RIFF".toByteArray()); TagIo.writeLe32(out, 0); out.write("WAVE".toByteArray())
            out.write("data".toByteArray()); TagIo.writeLe32(out, pcm.size); out.write(pcm)
            writeBytes(out.toByteArray())
        }
        val badWavOut = File(dir, "bad_size_out.wav")
        assertTrue(!AudioTagCodecRegistry.resolve(badWav)!!.rewrite(badWav, badWavOut, sampleTags))

        // 2. WAV preserves unknown LIST/INFO subchunks (ICMT / ISFT) across tag edits
        val icmt = "Keep this comment\u0000".toByteArray(Charsets.UTF_8)
        val infoPayload = ByteArrayOutputStream().apply {
            write("INFO".toByteArray())
            write("ICMT".toByteArray()); TagIo.writeLe32(this, icmt.size); write(icmt)
            if ((icmt.size and 1) != 0) write(0)
        }.toByteArray()
        val fmt = ByteArray(16).apply {
            this[0] = 1; this[2] = 2; TagIo.writeLe32Bytes(this, 4, 44_100); TagIo.writeLe32Bytes(this, 8, 176_400); this[14] = 16
        }
        val wavBody = ByteArrayOutputStream().apply {
            write("WAVE".toByteArray())
            write("fmt ".toByteArray()); TagIo.writeLe32(this, fmt.size); write(fmt)
            write("LIST".toByteArray()); TagIo.writeLe32(this, infoPayload.size); write(infoPayload)
            write("data".toByteArray()); TagIo.writeLe32(this, pcm.size); write(pcm)
        }.toByteArray()
        val wavWithComment = File(dir, "comment.wav").apply {
            val out = ByteArrayOutputStream()
            out.write("RIFF".toByteArray()); TagIo.writeLe32(out, wavBody.size); out.write(wavBody)
            writeBytes(out.toByteArray())
        }
        val (wavOut, parsedWav) = rewriteAndRead(wavWithComment)
        assertMatchesSample(parsedWav)
        assertTrue(String(wavOut.readBytes(), Charsets.UTF_8).contains("Keep this comment"))

        // 3. AIFF with truncated FORM size MUST fail closed
        val badAiff = File(dir, "bad.aiff").apply {
            val out = ByteArrayOutputStream()
            out.write("FORM".toByteArray()); TagIo.writeBe32(out, 4); out.write("AIFF".toByteArray())
            out.write("SSND".toByteArray()); TagIo.writeBe32(out, pcm.size); out.write(pcm)
            writeBytes(out.toByteArray())
        }
        assertTrue(!AudioTagCodecRegistry.resolve(badAiff)!!.rewrite(badAiff, File(dir, "bad_out.aiff"), sampleTags))

        // 4. DFF with truncated FRM8 size MUST fail closed
        val badDff = File(dir, "bad.dff").apply {
            val out = ByteArrayOutputStream()
            out.write("FRM8".toByteArray()); TagIo.writeBe64(out, 4L); out.write("DSD ".toByteArray())
            out.write("DSD ".toByteArray()); TagIo.writeBe64(out, pcm.size.toLong()); out.write(pcm)
            writeBytes(out.toByteArray())
        }
        assertTrue(!AudioTagCodecRegistry.resolve(badDff)!!.rewrite(badDff, File(dir, "bad_out.dff"), sampleTags))

        // 5. Ogg with corrupt trailing bytes when comment page count changes MUST fail closed
        val opusHead = ByteArray(19).apply { "OpusHead".toByteArray().copyInto(this, 0); this[8] = 1; this[9] = 2 }
        val opusTags = "OpusTags".toByteArray() + encodeVorbisComment("libopus", emptyList())
        val bigTitle = "X".repeat(70_000) // forces multi-page comment packet -> seqDelta > 0
        val corruptOgg = File(dir, "corrupt.opus").apply {
            writeBytes(buildOggPage(0x02, 0L, 1, 0, opusHead) + buildOggPage(0x00, 0L, 1, 1, opusTags) + "GARBAGE_BYTES".toByteArray())
        }
        assertTrue(
            !AudioTagCodecRegistry.resolve(corruptOgg)!!.rewrite(
                corruptOgg,
                File(dir, "corrupt_out.opus"),
                sampleTags.copy(title = bigTitle),
            ),
        )

        // 6. Corrupt APEv2 trailer (invalid version / oversized tag) MUST fail closed
        val badApeFooter = ByteArray(32).apply {
            "APETAGEX".toByteArray().copyInto(this, 0)
            TagIo.writeLe32Bytes(this, 8, 9999) // invalid version
            TagIo.writeLe32Bytes(this, 12, 32)
        }
        val badWv = File(dir, "bad_ape.wv").apply { writeBytes("wvpk".toByteArray() + ByteArray(64) + badApeFooter) }
        assertTrue(!AudioTagCodecRegistry.resolve(badWv)!!.rewrite(badWv, File(dir, "bad_ape_out.wv"), sampleTags))

        // 7. Matroska with unknown-size Cluster MUST fail closed (reader/writer symmetry)
        val ebml = ebmlElem(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()), ByteArray(8))
        val unknownSeg = byteArrayOf(0x18, 0x53.toByte(), 0x80.toByte(), 0x67, 0xFF.toByte())
        val unknownCluster = byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75, 0xFF.toByte()) + ByteArray(64)
        val unknownWebm = File(dir, "live.webm").apply { writeBytes(ebml + unknownSeg + unknownCluster) }
        assertTrue(!AudioTagCodecRegistry.resolve(unknownWebm)!!.rewrite(unknownWebm, File(dir, "live_out.webm"), sampleTags))
    }

    @Test
    fun offlinePlaylistsUpdateSongMetadataPropagatesToExistingEntries() {
        val original = Song(
            videoId = "file:///Music/prop.flac",
            title = "Old",
            artist = "Old Artist",
            thumbnailUrl = null,
            albumName = "Old Album",
            localUri = "file:///Music/prop.flac",
        )
        OfflinePlaylists.add(listOf(OfflinePlaylists.LIKED_ID), listOf(original))
        val edited = original.copy(title = "New", artist = "New Artist", albumName = "New Album", localGenre = "Jazz")
        OfflinePlaylists.updateSongMetadata(edited)
        val stored = OfflinePlaylists.playlists.value
            .first { it.id == OfflinePlaylists.LIKED_ID }
            .songs
            .first { it.videoId == original.videoId }
        assertEquals("New", stored.title)
        assertEquals("New Artist", stored.artist)
        assertEquals("New Album", stored.albumName)
        assertEquals("Jazz", stored.localGenre)

        val withArt = edited.copy(
            thumbnailUrl = "file:///cache/custom_cover.jpg",
            localAlbumArtwork = "file:///cache/custom_cover.jpg",
        )
        OfflinePlaylists.updateSongsMetadata(listOf(withArt), includeArtwork = true)
        val storedArt = OfflinePlaylists.playlists.value
            .first { it.id == OfflinePlaylists.LIKED_ID }
            .songs
            .first { it.videoId == original.videoId }
        assertEquals("file:///cache/custom_cover.jpg", storedArt.thumbnailUrl)
        assertEquals("file:///cache/custom_cover.jpg", storedArt.localAlbumArtwork)

        // Text-only tag edits (includeArtwork = false) must preserve existing artwork.
        OfflinePlaylists.updateSongMetadata(withArt.copy(title = "Retitled", thumbnailUrl = null, localAlbumArtwork = null))
        val preservedArt = OfflinePlaylists.playlists.value
            .first { it.id == OfflinePlaylists.LIKED_ID }
            .songs
            .first { it.videoId == original.videoId }
        assertEquals("Retitled", preservedArt.title)
        assertEquals("file:///cache/custom_cover.jpg", preservedArt.thumbnailUrl)
        assertEquals("file:///cache/custom_cover.jpg", preservedArt.localAlbumArtwork)

        // Explicit artwork clearing (includeArtwork = true) must propagate back to null.
        OfflinePlaylists.updateSongsMetadata(
            listOf(withArt.copy(thumbnailUrl = null, localAlbumArtwork = null)),
            includeArtwork = true,
        )
        val clearedArt = OfflinePlaylists.playlists.value
            .first { it.id == OfflinePlaylists.LIKED_ID }
            .songs
            .first { it.videoId == original.videoId }
        assertEquals(null, clearedArt.thumbnailUrl)
        assertEquals(null, clearedArt.localAlbumArtwork)

        OfflinePlaylists.remove(OfflinePlaylists.LIKED_ID, edited)
    }

    // ── Synthetic fixture builders ────────────────────────────────────────

    private fun mp4Box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        TagIo.writeBe32Bytes(out, 0, out.size)
        type.toByteArray(Charsets.ISO_8859_1).copyInto(out, 4)
        payload.copyInto(out, 8)
        return out
    }

    private fun mp4Stco(offset: Int): ByteArray {
        val payload = ByteArray(12)
        TagIo.writeBe32Bytes(payload, 4, 1)
        TagIo.writeBe32Bytes(payload, 8, offset)
        return mp4Box("stco", payload)
    }

    private fun findFirstStcoOffset(bytes: ByteArray): Int {
        val needle = "stco".toByteArray(Charsets.ISO_8859_1)
        val idx = indexOfBytes(bytes, needle)
        assertTrue("stco not found", idx >= 4)
        return TagIo.be32(bytes, idx + 4 + 8)
    }

    private fun encodeVorbisComment(vendor: String, pairs: List<Pair<String, String>>): ByteArray {
        val out = ByteArrayOutputStream()
        val v = vendor.toByteArray(Charsets.UTF_8)
        TagIo.writeLe32(out, v.size); out.write(v)
        TagIo.writeLe32(out, pairs.size)
        for ((k, value) in pairs) {
            val e = "$k=$value".toByteArray(Charsets.UTF_8)
            TagIo.writeLe32(out, e.size); out.write(e)
        }
        return out.toByteArray()
    }

    private fun buildOggPage(type: Int, granule: Long, serial: Int, seq: Int, packet: ByteArray): ByteArray =
        buildOggPageMultiPacket(type, granule, serial, seq, listOf(packet))

    private fun buildOggPageMultiPacket(type: Int, granule: Long, serial: Int, seq: Int, packets: List<ByteArray>): ByteArray {
        val segs = ByteArrayOutputStream()
        val payload = ByteArrayOutputStream()
        for (p in packets) {
            var rem = p.size
            while (rem >= 255) { segs.write(255); rem -= 255 }
            segs.write(rem)
            payload.write(p)
        }
        val segBytes = segs.toByteArray()
        val payBytes = payload.toByteArray()
        val raw = ByteArray(27 + segBytes.size + payBytes.size)
        "OggS".toByteArray().copyInto(raw, 0)
        raw[5] = type.toByte()
        TagIo.writeLe64Bytes(raw, 6, granule)
        TagIo.writeLe32Bytes(raw, 14, serial)
        TagIo.writeLe32Bytes(raw, 18, seq)
        raw[26] = segBytes.size.toByte()
        segBytes.copyInto(raw, 27)
        payBytes.copyInto(raw, 27 + segBytes.size)
        TagIo.writeLe32Bytes(raw, 22, OggTagCodec.oggCrc32(raw))
        return raw
    }

    private fun ebmlElem(id: ByteArray, payload: ByteArray): ByteArray {
        val sz = payload.size.toLong()
        var w = 1
        while (w < 8 && sz > (1L shl (7 * w)) - 2L) w++
        val vint = ByteArray(w)
        var v = sz
        for (i in w - 1 downTo 0) { vint[i] = (v and 0xFF).toByte(); v = v ushr 8 }
        vint[0] = (vint[0].toInt() or (0x80 shr (w - 1))).toByte()
        return id + vint + payload
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
}
