package com.music.bitchord

import com.music.bitchord.data.lyrics.EmbeddedLyrics
import com.music.bitchord.data.lyrics.WORD_LYRICS_FIELD
import com.music.bitchord.data.remote.EmbeddedArt
import com.music.bitchord.data.tags.CoverArtSpec
import com.music.bitchord.data.tags.EditableTags
import com.music.bitchord.data.tags.ExtraTagPayload
import com.music.bitchord.data.tags.FlacTagCodec
import com.music.bitchord.data.tags.MatroskaTagCodec
import com.music.bitchord.data.tags.Mp4StreamingTagCodec
import com.music.bitchord.download.Mp4Boxes
import com.music.bitchord.download.Mp4Sidx
import com.music.bitchord.download.WebmTagger
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StreamingTagAndLyricsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private inline fun <T> withFileReader(file: File, block: (EmbeddedArt.Reader) -> T): T {
        val raf = RandomAccessFile(file, "r")
        val reader = object : EmbeddedArt.Reader {
            override val size: Long = file.length()
            override fun read(offset: Long, length: Int): ByteArray {
                if (offset < 0L || length <= 0 || offset >= size) return ByteArray(0)
                val want = minOf(length.toLong(), size - offset).toInt()
                val buf = ByteArray(want)
                raf.seek(offset)
                raf.readFully(buf)
                return buf
            }
            override fun close() = raf.close()
        }
        return try {
            block(reader)
        } finally {
            reader.close()
        }
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        val size = out.size
        out[0] = (size ushr 24).toByte()
        out[1] = (size ushr 16).toByte()
        out[2] = (size ushr 8).toByte()
        out[3] = size.toByte()
        type.toByteArray(Charsets.ISO_8859_1).copyInto(out, 4)
        payload.copyInto(out, 8)
        return out
    }

    private fun u32(v: Int): ByteArray = byteArrayOf(
        (v ushr 24).toByte(),
        (v ushr 16).toByte(),
        (v ushr 8).toByte(),
        v.toByte(),
    )

    private fun buildMp4(mdatPayload: ByteArray, trailingMoov: Boolean = false): ByteArray {
        val ftyp = box("ftyp", ByteArray(8))
        fun moovWithOffset(off: Int): ByteArray {
            val stco = ByteArray(12).apply {
                this[7] = 1
                u32(off).copyInto(this, 8)
            }
            return box("moov", box("trak", box("mdia", box("minf", box("stbl", box("stco", stco))))))
        }
        return if (trailingMoov) {
            val mdat = box("mdat", mdatPayload)
            val mdatPayloadOffset = ftyp.size + 8
            ftyp + mdat + moovWithOffset(mdatPayloadOffset)
        } else {
            val placeholder = moovWithOffset(0)
            val mdatPayloadOffset = ftyp.size + placeholder.size + 8
            ftyp + moovWithOffset(mdatPayloadOffset) + box("mdat", mdatPayload)
        }
    }

    private fun ebmlVint(value: Long): ByteArray {
        var width = 1
        while (width < 8 && value > (1L shl (7 * width)) - 2L) width++
        val out = ByteArray(width)
        var v = value
        for (i in width - 1 downTo 0) {
            out[i] = (v and 0xFF).toByte()
            v = v ushr 8
        }
        out[0] = (out[0].toInt() or (0x80 shr (width - 1))).toByte()
        return out
    }

    private fun ebmlElem(id: ByteArray, payload: ByteArray): ByteArray = id + ebmlVint(payload.size.toLong()) + payload

    private fun buildWebm(clusterPayloadSize: Int): ByteArray {
        val ebml = ebmlElem(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()), byteArrayOf(0x42, 0x86.toByte(), 0x81.toByte(), 0x01))
        val cluster = ebmlElem(byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75), ByteArray(clusterPayloadSize) { 0x2A })
        val segSizeBytes = ByteArray(8).also { buf ->
            var v = cluster.size.toLong()
            for (i in 7 downTo 0) {
                buf[i] = (v and 0xFF).toByte()
                v = v ushr 8
            }
            buf[0] = (buf[0].toInt() or 0x01).toByte()
        }
        return ebml + byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67) + segSizeBytes + cluster
    }

    private fun buildMinimalFlac(audioBytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.US_ASCII))
        // STREAMINFO (type 0, last=1, 34 bytes)
        out.write(0x80)
        out.write(0)
        out.write(0)
        out.write(34)
        out.write(ByteArray(34))
        out.write(audioBytes)
        return out.toByteArray()
    }

    private fun buildOggPacketPage(packet: ByteArray, serial: Int, seq: Int, bos: Boolean): ByteArray {
        val segs = ArrayList<Int>()
        var rem = packet.size
        while (rem >= 255) {
            segs.add(255)
            rem -= 255
        }
        segs.add(rem)
        val out = ByteArrayOutputStream()
        out.write("OggS".toByteArray(Charsets.US_ASCII))
        out.write(0) // version
        out.write(if (bos) 0x02 else 0x00)
        out.write(ByteArray(8)) // granule
        out.write(byteArrayOf((serial and 0xFF).toByte(), 0, 0, 0))
        out.write(byteArrayOf((seq and 0xFF).toByte(), 0, 0, 0))
        out.write(ByteArray(4)) // crc
        out.write(segs.size)
        for (s in segs) out.write(s)
        out.write(packet)
        return out.toByteArray()
    }

    private fun encodeVorbisComments(entries: List<String>): ByteArray {
        fun le32(v: Int): ByteArray = byteArrayOf(
            (v and 0xFF).toByte(),
            ((v ushr 8) and 0xFF).toByte(),
            ((v ushr 16) and 0xFF).toByte(),
            ((v ushr 24) and 0xFF).toByte(),
        )
        val out = ByteArrayOutputStream()
        val vendor = "ReChord".toByteArray(Charsets.UTF_8)
        out.write(le32(vendor.size))
        out.write(vendor)
        out.write(le32(entries.size))
        for (e in entries) {
            val b = e.toByteArray(Charsets.UTF_8)
            out.write(le32(b.size))
            out.write(b)
        }
        return out.toByteArray()
    }

    @Test
    fun `mp4 streaming rewrite embeds lyrics, cover, and reads trailing moov past 8MB`() {
        val input = tempFolder.newFile("trailing.m4a")
        val output = tempFolder.newFile("trailing-out.m4a")
        // 9 MB mdat before moov exceeds the legacy 8 MB prefix read cap.
        input.writeBytes(buildMp4(ByteArray(9 * 1024 * 1024) { 0x11 }, trailingMoov = true))

        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
        val ok = Mp4StreamingTagCodec.rewriteWithExtras(
            inputFile = input,
            outputFile = output,
            tags = EditableTags("Song", "Artist", "Album", "Album Artist", 3, 1, "Rock", "2024"),
            extras = ExtraTagPayload(
                plainLyrics = "[00:01.00]Plain line",
                wordLyrics = "[00:01.00]<00:01.00>Word line",
                coverArt = CoverArtSpec(jpeg, "image/jpeg", isPng = false),
                replaceCover = true,
            ),
        )
        assertTrue(ok)

        val lyrics = withFileReader(output) { EmbeddedLyrics.fromReader(it) }
        assertEquals("[00:01.00]<00:01.00>Word line", lyrics)

        val pic = withFileReader(output) { EmbeddedArt.extract(it) }
        assertNotNull(pic)
        assertArrayEquals(jpeg, pic!!.bytes)

        // Replace cover streaming preserves lyrics while removing cover.
        val stripped = tempFolder.newFile("trailing-nocover.m4a")
        assertTrue(Mp4StreamingTagCodec.replaceCoverStreaming(output, stripped, null))
        assertNull(withFileReader(stripped) { EmbeddedArt.extract(it) })
        assertEquals("[00:01.00]<00:01.00>Word line", withFileReader(stripped) { EmbeddedLyrics.fromReader(it) })
    }

    @Test
    fun `matroska streaming rewrite embeds lyrics and reads trailing Tags past 8MB`() {
        val input = tempFolder.newFile("large.webm")
        val output = tempFolder.newFile("large-out.webm")
        input.writeBytes(buildWebm(9 * 1024 * 1024))

        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDB.toByte(), 5, 6, 7, 8)
        val ok = MatroskaTagCodec.rewriteWithExtras(
            inputFile = input,
            outputFile = output,
            tags = EditableTags("WebM Song", "WebM Artist", "WebM Album", "", null, null, "", ""),
            extras = ExtraTagPayload(
                plainLyrics = "[00:02.00]Plain webm",
                wordLyrics = "[00:02.00]<00:02.00>Word webm",
                coverArt = CoverArtSpec(jpeg, "image/jpeg"),
                replaceCover = true,
            ),
        )
        assertTrue(ok)

        val lyrics = withFileReader(output) { EmbeddedLyrics.fromReader(it) }
        assertEquals("[00:02.00]<00:02.00>Word webm", lyrics)
    }

    @Test
    fun `flac streaming rewrite embeds lyrics and cover art`() {
        val input = tempFolder.newFile("track.flac")
        val output = tempFolder.newFile("track-out.flac")
        val audio = byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 1, 2, 3, 4, 5, 6)
        input.writeBytes(buildMinimalFlac(audio))

        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 9, 8, 7)
        val ok = FlacTagCodec.rewriteWithExtras(
            inputFile = input,
            outputFile = output,
            tags = EditableTags("Flac Title", "Flac Artist", "Flac Album", "", 1, null, "Jazz", "2023"),
            extras = ExtraTagPayload(
                plainLyrics = "[00:03.00]Flac plain",
                coverArt = CoverArtSpec(jpeg, "image/jpeg"),
                replaceCover = true,
            ),
        )
        assertTrue(ok)

        val lyrics = withFileReader(output) { EmbeddedLyrics.fromReader(it) }
        assertEquals("[00:03.00]Flac plain", lyrics)
        val pic = withFileReader(output) { EmbeddedArt.extract(it) }
        assertNotNull(pic)
        assertArrayEquals(jpeg, pic!!.bytes)
    }

    @Test
    fun `embedded lyrics parses Ogg Opus and Vorbis comments preferring word lyrics over LYRICS over UNSYNCEDLYRICS`() {
        val opusHead = "OpusHead".toByteArray(Charsets.US_ASCII) + ByteArray(11)
        val opusTags = "OpusTags".toByteArray(Charsets.US_ASCII) + encodeVorbisComments(
            listOf(
                "UNSYNCEDLYRICS=Fallback plain",
                "LYRICS=[00:04.00]Standard LRC",
                "$WORD_LYRICS_FIELD=[00:04.00]<00:04.00>Enhanced Opus",
            ),
        )
        val opusBytes = buildOggPacketPage(opusHead, 1, 0, bos = true) +
            buildOggPacketPage(opusTags, 1, 1, bos = false)
        assertEquals("[00:04.00]<00:04.00>Enhanced Opus", EmbeddedLyrics.fromBytes(opusBytes))

        val vorbisHead = byteArrayOf(1) + "vorbis".toByteArray(Charsets.US_ASCII) + ByteArray(23)
        val vorbisTags = byteArrayOf(3) + "vorbis".toByteArray(Charsets.US_ASCII) + encodeVorbisComments(
            listOf("UNSYNCEDLYRICS=Vorbis unsynced line"),
        )
        val vorbisFile = tempFolder.newFile("sample.ogg").apply {
            writeBytes(
                buildOggPacketPage(vorbisHead, 2, 0, bos = true) +
                    buildOggPacketPage(vorbisTags, 2, 1, bos = false),
            )
        }
        assertEquals("Vorbis unsynced line", withFileReader(vorbisFile) { EmbeddedLyrics.fromReader(it) })
    }

    @Test
    fun `streaming fragmented mp4 rewrite builds valid sidx matching Mp4Sidx ensure and preserves blank provider tags`() {
        // Build a minimal 2-fragment fMP4: ftyp + moov(mvex/trex + trak/tkhd + mdia/mdhd + udta/meta/ilst) + 2x(moof + mdat)
        val ftyp = box("ftyp", ByteArray(8))
        val tkhd = box("tkhd", ByteArray(84).apply { u32(1).copyInto(this, 12) })
        val mdhd = box("mdhd", ByteArray(24).apply { u32(48_000).copyInto(this, 12) })
        val mdia = box("mdia", mdhd)
        val trak = box("trak", tkhd + mdia)
        val trex = box("trex", ByteArray(24).apply {
            u32(1).copyInto(this, 4) // trackId
            u32(1024).copyInto(this, 12) // default sample duration
            u32(16).copyInto(this, 16) // default sample size
        })
        val mvex = box("mvex", trex)
        val moov = box("moov", trak + mvex)

        fun buildFragment(decodeTime: Int, samples: Int): ByteArray {
            val tfhd = box("tfhd", ByteArray(8).apply { u32(1).copyInto(this, 4) })
            val tfdt = box("tfdt", ByteArray(8).apply { u32(decodeTime).copyInto(this, 4) })
            val trun = box("trun", ByteArray(8).apply { u32(samples).copyInto(this, 4) })
            val moof = box("moof", box("traf", tfhd + tfdt + trun))
            val mdat = box("mdat", ByteArray(samples * 16) { 0x33 })
            return moof + mdat
        }

        val fmp4Bytes = ftyp + moov + buildFragment(0, 4) + buildFragment(4096, 4)
        val expectedWithSidx = Mp4Sidx.ensure(fmp4Bytes)
        val expectedSidxBox = Mp4Boxes.boxes(expectedWithSidx).firstOrNull { it.type == "sidx" }
        assertNotNull("Baseline Mp4Sidx.ensure should produce sidx", expectedSidxBox)

        // First seed a provider year tag ("2020") into the fMP4.
        val seeded = tempFolder.newFile("fmp4-seeded.m4a")
        val rawFile = tempFolder.newFile("fmp4-raw.m4a").apply { writeBytes(fmp4Bytes) }
        assertTrue(
            Mp4StreamingTagCodec.rewrite(
                rawFile,
                seeded,
                EditableTags("Old", "OldArt", "OldAlb", "", 7, null, "Rock", "2020"),
            ),
        )

        // Now run streaming download tagging with blank year/genre/trackNumber and preserveBlankTags=true + ensureSidx=true.
        val tagged = tempFolder.newFile("fmp4-tagged.m4a")
        assertTrue(
            Mp4StreamingTagCodec.rewriteWithExtras(
                inputFile = seeded,
                outputFile = tagged,
                tags = EditableTags("New Title", "New Artist", "New Album", "", null, null, "", ""),
                extras = ExtraTagPayload(
                    plainLyrics = "[00:05.00]Atmos line",
                    ensureSidx = true,
                    preserveBlankTags = true,
                ),
            ),
        )

        val outBytes = tagged.readBytes()
        val topBoxes = Mp4Boxes.boxes(outBytes)
        val sidx = topBoxes.firstOrNull { it.type == "sidx" }
        assertNotNull("Streaming rewriteWithExtras(ensureSidx=true) must emit sidx", sidx)
        assertArrayEquals(
            expectedWithSidx.copyOfRange(expectedSidxBox!!.offset, expectedSidxBox.end),
            outBytes.copyOfRange(sidx!!.offset, sidx.end),
        )
        // Pre-existing provider year ("2020") and genre ("Rock") must survive preserveBlankTags=true.
        val outStr = String(outBytes, Charsets.ISO_8859_1)
        assertTrue("Provider year should be preserved", outStr.contains("2020"))
        assertTrue("Provider genre should be preserved", outStr.contains("Rock"))
        assertEquals("[00:05.00]Atmos line", withFileReader(tagged) { EmbeddedLyrics.fromReader(it) })
    }

    @Test
    fun `embedded lyrics reads unknown-size WebM Cluster tail tags and handles 0-segment Ogg pages`() {
        // Unknown-size WebM Cluster (all-ones VINT size) with trailing Tags appended by WebmTagger.
        val ebml = ebmlElem(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()), byteArrayOf(0x42, 0x86.toByte(), 0x81.toByte(), 0x01))
        val unknownCluster = byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75, 0xFF.toByte()) + ByteArray(64) { 0x55 }
        val unknownSeg = byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67, 0xFF.toByte()) + unknownCluster
        val liveWebm = WebmTagger.tag(ebml + unknownSeg, "Live", "Art", null, "[00:01.00]Live tail", null, "image/jpeg")
        val liveFile = tempFolder.newFile("live.webm").apply { writeBytes(liveWebm) }
        assertEquals("[00:01.00]Live tail", withFileReader(liveFile) { EmbeddedLyrics.fromReader(it) })

        // Ogg file with a valid 0-segment page between OpusHead and OpusTags.
        val zeroSegPage = ByteArrayOutputStream().apply {
            write("OggS".toByteArray(Charsets.US_ASCII))
            write(0); write(0); write(ByteArray(8)); write(byteArrayOf(1, 0, 0, 0)); write(byteArrayOf(1, 0, 0, 0)); write(ByteArray(4))
            write(0) // segCount == 0
        }.toByteArray()
        val opusHead = "OpusHead".toByteArray(Charsets.US_ASCII) + ByteArray(11)
        val opusTags = "OpusTags".toByteArray(Charsets.US_ASCII) + encodeVorbisComments(listOf("LYRICS=[00:02.00]Zero seg OK"))
        val oggFile = tempFolder.newFile("zeroseg.opus").apply {
            writeBytes(
                buildOggPacketPage(opusHead, 1, 0, bos = true) +
                    zeroSegPage +
                    buildOggPacketPage(opusTags, 1, 2, bos = false),
            )
        }
        assertEquals("[00:02.00]Zero seg OK", withFileReader(oggFile) { EmbeddedLyrics.fromReader(it) })
    }
}
