package com.music.bitchord

import com.music.bitchord.data.AudioFileFormats
import com.music.bitchord.data.FastAudioTagReader
import com.music.bitchord.data.LocalMediaRepository
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.remote.EmbeddedArt
import com.music.bitchord.data.smb.SmbConfig
import com.music.bitchord.data.tags.AudioTagCodecRegistry
import com.music.bitchord.data.webdav.WebDavConfig
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioFileFormatsAndAlacTest {

    @Test
    fun canonicalFormatRegistryCoversPlayableFormatsAndSkipsUnplayableLegacy() {
        assertEquals(AudioFileFormats.REMOTE_AUDIO_EXTENSIONS, SmbConfig.audioExtensions)
        assertEquals(AudioFileFormats.REMOTE_AUDIO_EXTENSIONS, WebDavConfig.audioExtensions)
        assertTrue("3gp" in AudioFileFormats.POSSIBLE_VIDEO_EXTENSIONS)
        assertFalse("Remote SMB must exclude video-heavy .mp4", SmbConfig.isAudioFile("movie.mp4"))
        assertFalse("Remote WebDAV must exclude video-heavy .3gp", WebDavConfig.isAudioFile("clip.3gp"))

        val expectedPlayable = listOf(
            "aiff", "aif", "aifc", "mka", "alac", "m4a", "m4b", "mp4",
            "flac", "wav", "dsf", "dff", "ogg", "oga", "opus", "mp3", "mp2",
            "aac", "webm", "ac3", "eac3", "dts", "amr", "3gp",
        )
        for (ext in expectedPlayable) {
            assertTrue("Expected .$ext in AudioFileFormats", AudioFileFormats.isAudioFileName("track.$ext"))
            if (ext != "mp4" && ext != "3gp") {
                assertTrue("Expected .$ext in SmbConfig", SmbConfig.isAudioFile("track.$ext"))
                assertTrue("Expected .$ext in WebDavConfig", WebDavConfig.isAudioFile("track.$ext"))
            }
        }

        val skippedLegacy = listOf("wma", "tta", "caf", "mpc")
        for (ext in skippedLegacy) {
            assertFalse("Expected unplayable .$ext excluded", AudioFileFormats.isAudioFileName("track.$ext"))
        }

        assertTrue(AudioTagCodecRegistry.supportsExtension("aifc"))
        assertTrue(AudioTagCodecRegistry.supportsExtension("mka"))
        assertTrue(AudioTagCodecRegistry.supportsExtension("alac"))
    }

    @Test
    fun mp4AlacStsdV0V1V2DetectsCodecSampleRateBitDepthAndHiRes() {
        for (version in listOf(0, 1, 2)) {
            val mp4Bytes = buildSyntheticAlacMp4(
                stsdVersion = version,
                sampleRate = 96_000,
                bitDepth = 24,
                channels = 2,
                includeVideoTrack = false,
                freeformYear = "2023",
            )
            val tmp = File.createTempFile("alac-v$version-", ".m4a")
            try {
                tmp.writeBytes(mp4Bytes)
                val tags = FastAudioTagReader.readFile(tmp)
                assertNotNull("Expected FastTags for ALAC stsd v$version", tags)
                assertEquals("ALAC", tags!!.codec)
                assertEquals(true, tags.isLossless)
                assertEquals(false, tags.hasVideoTrack)
                assertEquals(96_000, tags.sampleRateHz)
                assertEquals(24, tags.bitsPerSample)
                assertEquals(2, tags.channels)
                assertEquals(2023, tags.year)
                assertTrue(
                    "ALAC inside .m4a (24-bit/96kHz) must qualify as Hi-Res",
                    FastAudioTagReader.isHiResAudio("m4a", tags.sampleRateHz, tags.bitsPerSample, tags.codec, tags.isLossless),
                )
                assertEquals("ALAC", AudioFileFormats.displayFormat("m4a", tags.codec))

                // Stream path (SMB/WebDAV) must match seek-backed file path.
                val streamTags = FastAudioTagReader.readStream(ByteArrayInputStream(mp4Bytes), "m4a", mp4Bytes.size.toLong())
                assertNotNull(streamTags)
                assertEquals("ALAC", streamTags!!.codec)
                assertEquals(true, streamTags.isLossless)
                assertEquals(96_000, streamTags.sampleRateHz)
                assertEquals(24, streamTags.bitsPerSample)
                assertEquals(false, streamTags.hasVideoTrack)
            } finally {
                tmp.delete()
            }
        }
    }

    @Test
    fun mp4WithVideoTrackFlagsHasVideoTrackTrue() {
        val mp4Bytes = buildSyntheticAlacMp4(
            stsdVersion = 0,
            sampleRate = 48_000,
            bitDepth = 16,
            channels = 2,
            includeVideoTrack = true,
            freeformYear = null,
        )
        val tmp = File.createTempFile("mp4-video-", ".mp4")
        try {
            tmp.writeBytes(mp4Bytes)
            val tags = FastAudioTagReader.readFile(tmp)
            assertNotNull(tags)
            assertEquals(true, tags!!.hasVideoTrack)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun matroskaMkaReadsAudioSpecsTagsHiResAndEmbeddedCover() {
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10, 0x4A, 0x46)
        val mkaBytes = buildSyntheticMka(
            codecId = "A_FLAC",
            sampleRate = 96_000.0,
            channels = 2,
            bitDepth = 24,
            durationMs = 185_000.0,
            title = "Lossless MKA",
            dateRecorded = "2022-05-11",
            coverJpeg = fakeJpeg,
        )
        val tmp = File.createTempFile("sample-", ".mka")
        try {
            tmp.writeBytes(mkaBytes)
            val fileTags = FastAudioTagReader.readFile(tmp)
            assertNotNull(fileTags)
            assertEquals("FLAC", fileTags!!.codec)
            assertEquals(true, fileTags.isLossless)
            assertEquals(false, fileTags.hasVideoTrack)
            assertEquals(96_000, fileTags.sampleRateHz)
            assertEquals(24, fileTags.bitsPerSample)
            assertEquals(2, fileTags.channels)
            assertEquals(185_000L, fileTags.durationMs)
            assertEquals("Lossless MKA", fileTags.title)
            assertEquals(2022, fileTags.year)
            assertTrue(
                FastAudioTagReader.isHiResAudio("mka", fileTags.sampleRateHz, fileTags.bitsPerSample, fileTags.codec, fileTags.isLossless),
            )
            assertEquals("FLAC", AudioFileFormats.displayFormat("mka", fileTags.codec))

            val streamTags = FastAudioTagReader.readStream(ByteArrayInputStream(mkaBytes), "mka", mkaBytes.size.toLong())
            assertNotNull(streamTags)
            assertEquals("FLAC", streamTags!!.codec)
            assertEquals(96_000, streamTags.sampleRateHz)
            assertEquals(24, streamTags.bitsPerSample)
            assertEquals(2022, streamTags.year)

            val pic = EmbeddedArt.extract(object : EmbeddedArt.Reader {
                override val size: Long = mkaBytes.size.toLong()
                override fun read(offset: Long, length: Int): ByteArray {
                    val start = offset.toInt().coerceIn(0, mkaBytes.size)
                    val end = (start + length).coerceAtMost(mkaBytes.size)
                    return mkaBytes.copyOfRange(start, end)
                }
            })
            assertNotNull("Expected embedded cover art from .mka Attachments", pic)
            assertArrayEquals(fakeJpeg, pic!!.bytes)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun id3v22AndId3v24ExtendedYearTagsParseCleanly() {
        // ID3v2.2 with TT2 + TYE (1998)
        val tt2Payload = byteArrayOf(0x00) + "Retro Track".toByteArray(Charsets.ISO_8859_1)
        val tyePayload = byteArrayOf(0x00) + "1998".toByteArray(Charsets.ISO_8859_1)
        val body = ByteArrayOutputStream().apply {
            write("TT2".toByteArray(Charsets.ISO_8859_1))
            write(byteArrayOf(0, (tt2Payload.size shr 8).toByte(), tt2Payload.size.toByte()))
            write(tt2Payload)
            write("TYE".toByteArray(Charsets.ISO_8859_1))
            write(byteArrayOf(0, (tyePayload.size shr 8).toByte(), tyePayload.size.toByte()))
            write(tyePayload)
        }.toByteArray()
        val id3v22 = ByteArrayOutputStream().apply {
            write("ID3".toByteArray(Charsets.ISO_8859_1))
            write(byteArrayOf(2, 0, 0))
            write(syncSafe(body.size))
            write(body)
        }.toByteArray()
        val parsedV22 = FastAudioTagReader.readId3v2(ByteArrayInputStream(id3v22))
        assertNotNull(parsedV22)
        assertEquals("Retro Track", parsedV22!!.title)
        assertEquals(1998, parsedV22.year)

        // ID3v2.4 with TDRL + TXXX ORIGINALYEAR fallback
        val tdrlPayload = byteArrayOf(0x03) + "2021-08-19".toByteArray(Charsets.UTF_8)
        val v24Body = ByteArrayOutputStream().apply {
            write("TDRL".toByteArray(Charsets.ISO_8859_1))
            write(syncSafe(tdrlPayload.size))
            write(byteArrayOf(0, 0))
            write(tdrlPayload)
        }.toByteArray()
        val id3v24 = ByteArrayOutputStream().apply {
            write("ID3".toByteArray(Charsets.ISO_8859_1))
            write(byteArrayOf(4, 0, 0))
            write(syncSafe(v24Body.size))
            write(v24Body)
        }.toByteArray()
        val parsedV24 = FastAudioTagReader.readId3v2(ByteArrayInputStream(id3v24))
        assertNotNull(parsedV24)
        assertEquals(2021, parsedV24!!.year)
    }

    @Test
    fun mergeMediaStoreFastTagsPreservesMediaStoreYearWhenNoMetadataBlockAndUpgradesAlacHiRes() {
        val mediaStoreSong = Song(
            videoId = "local:1",
            title = "Track",
            artist = "Artist",
            thumbnailUrl = null,
            localUri = "content://media/external/audio/media/1",
            localPath = "/storage/emulated/0/Music/Track.m4a",
            localYear = 2019,
            localGenre = "Jazz",
        )
        val fastAudioSpecsOnly = FastAudioTagReader.FastTags(
            sampleRateHz = 96_000,
            bitsPerSample = 24,
            channels = 2,
            codec = "ALAC",
            isLossless = true,
            hasMetadataBlock = false,
        )
        val merged = LocalMediaRepository.mergeMediaStoreFastTags(
            song = mediaStoreSong,
            fast = fastAudioSpecsOnly,
            formatLabel = "M4A",
            sizeBytes = 25_000_000L,
        )
        assertEquals(2019, merged.localYear)
        assertEquals("Jazz", merged.localGenre)
        assertEquals("ALAC", merged.localFormat)
        assertTrue(merged.sourceHiRes)
    }

    // ── Synthetic binary container builders ──────────────────────────────

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        val size = out.size
        out[0] = (size ushr 24).toByte()
        out[1] = (size ushr 16).toByte()
        out[2] = (size ushr 8).toByte()
        out[3] = size.toByte()
        System.arraycopy(type.toByteArray(Charsets.ISO_8859_1), 0, out, 4, 4)
        System.arraycopy(payload, 0, out, 8, payload.size)
        return out
    }

    private fun buildSyntheticAlacMp4(
        stsdVersion: Int,
        sampleRate: Int,
        bitDepth: Int,
        channels: Int,
        includeVideoTrack: Boolean,
        freeformYear: String?,
    ): ByteArray {
        val alacCfg = ByteArray(28) // 4 version/flags + 24 ALACSpecificConfig
        alacCfg[9] = bitDepth.toByte()
        alacCfg[13] = channels.toByte()
        alacCfg[24] = (sampleRate ushr 24).toByte()
        alacCfg[25] = (sampleRate ushr 16).toByte()
        alacCfg[26] = (sampleRate ushr 8).toByte()
        alacCfg[27] = sampleRate.toByte()
        val alacCookie = box("alac", alacCfg)

        val fixedHeaderSize = when (stsdVersion) {
            1 -> 44
            2 -> 64
            else -> 28
        }
        val entryPayload = ByteArray(fixedHeaderSize + alacCookie.size)
        // entryVersion sits at payload offset 8 (box offset 16)
        entryPayload[8] = (stsdVersion ushr 8).toByte()
        entryPayload[9] = stsdVersion.toByte()
        entryPayload[16] = 0
        entryPayload[17] = 2 // ch
        entryPayload[18] = 0
        entryPayload[19] = 16 // legacy sampleSize often stuck at 16
        entryPayload[24] = ((sampleRate and 0xFFFF) ushr 8).toByte()
        entryPayload[25] = (sampleRate and 0xFF).toByte()
        if (stsdVersion == 2) {
            val srBits = java.lang.Double.doubleToRawLongBits(sampleRate.toDouble())
            for (k in 0 until 8) entryPayload[32 + k] = (srBits ushr (56 - 8 * k)).toByte()
            entryPayload[43] = channels.toByte()
            entryPayload[51] = bitDepth.toByte()
        }
        System.arraycopy(alacCookie, 0, entryPayload, fixedHeaderSize, alacCookie.size)
        val entry = box("alac", entryPayload)

        val stsdPayload = ByteArray(8 + entry.size)
        stsdPayload[7] = 1 // entryCount
        System.arraycopy(entry, 0, stsdPayload, 8, entry.size)

        val sounHdlr = box("hdlr", ByteArray(12).also {
            System.arraycopy("soun".toByteArray(Charsets.ISO_8859_1), 0, it, 8, 4)
        })
        val audioTrak = box("trak", box("mdia", sounHdlr + box("minf", box("stbl", box("stsd", stsdPayload)))))

        val videoTrak = if (includeVideoTrack) {
            val videHdlr = box("hdlr", ByteArray(12).also {
                System.arraycopy("vide".toByteArray(Charsets.ISO_8859_1), 0, it, 8, 4)
            })
            box("trak", box("mdia", videHdlr))
        } else ByteArray(0)

        val udta = if (freeformYear != null) {
            val nameAtom = box("name", ByteArray(4) + "ORIGINALYEAR".toByteArray(Charsets.UTF_8))
            val dataAtom = box("data", ByteArray(8) + freeformYear.toByteArray(Charsets.UTF_8))
            val freeform = box("----", nameAtom + dataAtom)
            box("udta", box("meta", ByteArray(4) + box("ilst", freeform)))
        } else ByteArray(0)

        val ftyp = box("ftyp", "M4A ".toByteArray(Charsets.ISO_8859_1) + ByteArray(4))
        val moov = box("moov", audioTrak + videoTrak + udta)
        return ftyp + moov
    }

    private fun ebmlElem(idBytes: ByteArray, payload: ByteArray): ByteArray {
        val len = payload.size
        val sizeBytes = when {
            len < 0x7F -> byteArrayOf((0x80 or len).toByte())
            len < 0x3FFF -> byteArrayOf((0x40 or (len shr 8)).toByte(), (len and 0xFF).toByte())
            else -> byteArrayOf(
                (0x20 or (len shr 16)).toByte(),
                ((len shr 8) and 0xFF).toByte(),
                (len and 0xFF).toByte(),
            )
        }
        return idBytes + sizeBytes + payload
    }

    private fun buildSyntheticMka(
        codecId: String,
        sampleRate: Double,
        channels: Int,
        bitDepth: Int,
        durationMs: Double,
        title: String,
        dateRecorded: String,
        coverJpeg: ByteArray,
    ): ByteArray {
        val ebml = ebmlElem(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()), byteArrayOf(0x42, 0x86.toByte(), 0x81.toByte(), 0x01))

        val durBytes = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putDouble(durationMs).array()
        val info = ebmlElem(
            byteArrayOf(0x15, 0x49, 0xA9.toByte(), 0x66),
            ebmlElem(byteArrayOf(0x2A, 0xD7.toByte(), 0xB1.toByte()), byteArrayOf(0x0F, 0x42, 0x40)) +
                ebmlElem(byteArrayOf(0x44, 0x89.toByte()), durBytes) +
                ebmlElem(byteArrayOf(0x7B, 0xA9.toByte()), title.toByteArray(Charsets.UTF_8)),
        )

        val srBytes = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putDouble(sampleRate).array()
        val audioElem = ebmlElem(
            byteArrayOf(0xE1.toByte()),
            ebmlElem(byteArrayOf(0xB5.toByte()), srBytes) +
                ebmlElem(byteArrayOf(0x9F.toByte()), byteArrayOf(channels.toByte())) +
                ebmlElem(byteArrayOf(0x62, 0x64), byteArrayOf(bitDepth.toByte())),
        )
        val trackEntry = ebmlElem(
            byteArrayOf(0xAE.toByte()),
            ebmlElem(byteArrayOf(0x83.toByte()), byteArrayOf(2)) +
                ebmlElem(byteArrayOf(0x86.toByte()), codecId.toByteArray(Charsets.UTF_8)) +
                audioElem,
        )
        val tracks = ebmlElem(byteArrayOf(0x16, 0x54, 0xAE.toByte(), 0x6B), trackEntry)

        fun simpleTag(name: String, value: String) = ebmlElem(
            byteArrayOf(0x67, 0xC8.toByte()),
            ebmlElem(byteArrayOf(0x45, 0xA3.toByte()), name.toByteArray(Charsets.UTF_8)) +
                ebmlElem(byteArrayOf(0x44, 0x87.toByte()), value.toByteArray(Charsets.UTF_8)),
        )
        val tags = ebmlElem(
            byteArrayOf(0x12, 0x54, 0xC3.toByte(), 0x67),
            ebmlElem(
                byteArrayOf(0x73, 0x73),
                simpleTag("DATE_RECORDED", dateRecorded),
            ),
        )

        val attachedFile = ebmlElem(
            byteArrayOf(0x61, 0xA7.toByte()),
            ebmlElem(byteArrayOf(0x46, 0x6E), "cover.jpg".toByteArray(Charsets.UTF_8)) +
                ebmlElem(byteArrayOf(0x46, 0x60), "image/jpeg".toByteArray(Charsets.UTF_8)) +
                ebmlElem(byteArrayOf(0x46, 0x5C), coverJpeg),
        )
        val attachments = ebmlElem(byteArrayOf(0x19, 0x41, 0xA4.toByte(), 0x69), attachedFile)

        val segment = ebmlElem(byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67), info + tracks + tags + attachments)
        return ebml + segment
    }

    private fun syncSafe(v: Int): ByteArray = byteArrayOf(
        ((v shr 21) and 0x7F).toByte(),
        ((v shr 14) and 0x7F).toByte(),
        ((v shr 7) and 0x7F).toByte(),
        (v and 0x7F).toByte(),
    )
}
