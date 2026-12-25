package com.music.bitchord.playback.flac

import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import com.music.bitchord.data.AudioFileFormats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.EOFException

@OptIn(UnstableApi::class)
class TolerantFlacExtractorTest {

    @Test
    fun flacUsesDirectFileUriRouting() {
        assertTrue("flac" in AudioFileFormats.DIRECT_FILE_URI_EXTENSIONS)
    }

    @Test
    fun extractsCompliantFlacDirectly() {
        val flac = buildMinimalFlac(preFrameGarbage = ByteArray(0))
        val output = runExtractor(flac)
        assertNotNull(output.format)
        assertEquals(MimeTypes.AUDIO_FLAC, output.format!!.sampleMimeType)
        assertEquals(44_100, output.format!!.sampleRate)
        assertEquals(2, output.format!!.channelCount)
    }

    @Test
    fun recoversWhenStrayZeroAndTagBytesPrecedeFirstFrame() {
        val stray = ByteArray(128) { i -> if (i % 7 == 0) 0x5A else 0x00 }
        val flac = buildMinimalFlac(preFrameGarbage = stray)
        val output = runExtractor(flac)
        assertNotNull(output.format)
        assertEquals(MimeTypes.AUDIO_FLAC, output.format!!.sampleMimeType)
        assertEquals(44_100, output.format!!.sampleRate)
    }

    @Test
    fun recoversWhenFirstFrameStraddlesScanChunkBoundary() {
        // 4094 bytes of zero padding puts the 6-byte frame header right across the 4096-byte scan chunk boundary.
        val stray = ByteArray(4_094) { 0x00 }
        val flac = buildMinimalFlac(preFrameGarbage = stray)
        val output = runExtractor(flac)
        assertNotNull(output.format)
        assertEquals(MimeTypes.AUDIO_FLAC, output.format!!.sampleMimeType)
    }

    @Test
    fun rejectsStreamWithNoValidFlacFrameAfterMetadata() {
        val broken = buildMinimalFlac(preFrameGarbage = ByteArray(256) { 0x11 }, includeFrame = false)
        try {
            runExtractor(broken)
            fail("Expected ParserException when no valid FLAC frame exists")
        } catch (_: ParserException) {
            // Expected
        }
    }

    @Test
    fun crc8RejectsFakeSyncBytes() {
        val fake = byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0xC9.toByte(), 0x18.toByte(), 0x00, 0x00)
        assertEquals(-1, TolerantFlacExtractor.findValidFlacFrameOffset(fake, fake.size))
        val valid = buildValidFlacFrameHeader()
        assertEquals(0, TolerantFlacExtractor.findValidFlacFrameOffset(valid, valid.size))
    }

    private fun buildValidFlacFrameHeader(): ByteArray {
        // Fixed blocksize (0xFFF8), blocksize=4096 (0xC), sampleRate=44.1kHz (0x9),
        // stereo (0x1 << 4), 16-bit (0x4 << 1), frame number 0 (0x00).
        val header = byteArrayOf(
            0xFF.toByte(),
            0xF8.toByte(),
            0xC9.toByte(),
            0x18.toByte(),
            0x00,
        )
        val crc = TolerantFlacExtractor.flacCrc8(header, 0, header.size).toByte()
        return header + byteArrayOf(crc, 0x00, 0x00, 0x00, 0x00)
    }

    private fun buildMinimalFlac(preFrameGarbage: ByteArray, includeFrame: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.ISO_8859_1))
        // Last metadata block (0x80 | 0 = STREAMINFO), length = 34 bytes.
        out.write(byteArrayOf(0x80.toByte(), 0x00, 0x00, 34))
        val streamInfo = ByteArray(34)
        // minBlockSize = 4096, maxBlockSize = 4096
        streamInfo[0] = 0x10; streamInfo[1] = 0x00
        streamInfo[2] = 0x10; streamInfo[3] = 0x00
        // sampleRate (20 bits) = 44100 (0x0AC44), channels-1 (3 bits) = 1, bitsPerSample-1 (5 bits) = 15, totalSamples (36 bits) = 4096
        val sampleRate = 44_100
        val channelsMinus1 = 1
        val bpsMinus1 = 15
        streamInfo[10] = ((sampleRate ushr 12) and 0xFF).toByte()
        streamInfo[11] = ((sampleRate ushr 4) and 0xFF).toByte()
        streamInfo[12] = (((sampleRate and 0x0F) shl 4) or (channelsMinus1 shl 1) or ((bpsMinus1 ushr 4) and 0x01)).toByte()
        streamInfo[13] = ((bpsMinus1 and 0x0F) shl 4).toByte()
        streamInfo[16] = 0x10; streamInfo[17] = 0x00
        out.write(streamInfo)
        out.write(preFrameGarbage)
        if (includeFrame) {
            out.write(buildValidFlacFrameHeader())
        }
        return out.toByteArray()
    }

    private fun runExtractor(bytes: ByteArray): FakeTrackOutput {
        val extractor = TolerantFlacExtractor(delegate = StrictFlacStubExtractor())
        val input = MemoryExtractorInput(bytes)
        assertTrue(extractor.sniff(input))
        input.resetPeekPosition()
        val fakeOutput = FakeExtractorOutput()
        extractor.init(fakeOutput)
        val holder = PositionHolder()
        var steps = 0
        while (steps++ < 32) {
            val result = extractor.read(input, holder)
            if (result == Extractor.RESULT_SEEK) {
                input.seekTo(holder.position)
            } else if (result == Extractor.RESULT_END_OF_INPUT) {
                break
            }
        }
        return fakeOutput.track
    }

    /**
     * Pure-JVM mirror of Media3 [androidx.media3.extractor.flac.FlacExtractor]'s
     * metadata + `FlacMetadataReader.getFrameStartMarker` state machine without
     * touching Android's `Build.FINGERPRINT` stub inside `ParsableByteArray`.
     */
    private class StrictFlacStubExtractor : Extractor {
        private var state = 0 // 0=marker, 1=metadata, 2=frameStartMarker, 3=frames
        private var track: TrackOutput? = null
        private var sampleRate = 0
        private var channels = 0

        override fun sniff(input: ExtractorInput): Boolean {
            val marker = ByteArray(4)
            return input.peekFully(marker, 0, 4, true) &&
                marker.contentEquals("fLaC".toByteArray(Charsets.ISO_8859_1))
        }

        override fun init(output: ExtractorOutput) {
            track = output.track(0, androidx.media3.common.C.TRACK_TYPE_AUDIO)
        }

        override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
            when (state) {
                0 -> {
                    val marker = ByteArray(4)
                    input.readFully(marker, 0, 4)
                    state = 1
                    return Extractor.RESULT_CONTINUE
                }
                1 -> {
                    var isLast = false
                    while (!isLast) {
                        val header = ByteArray(4)
                        input.readFully(header, 0, 4)
                        isLast = (header[0].toInt() and 0x80) != 0
                        val blockType = header[0].toInt() and 0x7F
                        val len = ((header[1].toInt() and 0xFF) shl 16) or
                            ((header[2].toInt() and 0xFF) shl 8) or
                            (header[3].toInt() and 0xFF)
                        val body = ByteArray(len)
                        input.readFully(body, 0, len)
                        if (blockType == 0 && len >= 18) {
                            sampleRate = ((body[10].toInt() and 0xFF) shl 12) or
                                ((body[11].toInt() and 0xFF) shl 4) or
                                ((body[12].toInt() and 0xFF) ushr 4)
                            channels = (((body[12].toInt() and 0xFF) ushr 1) and 0x07) + 1
                        }
                    }
                    state = 2
                    return Extractor.RESULT_CONTINUE
                }
                2 -> {
                    input.resetPeekPosition()
                    val sync = ByteArray(2)
                    input.peekFully(sync, 0, 2)
                    val marker = ((sync[0].toInt() and 0xFF) shl 8) or (sync[1].toInt() and 0xFF)
                    input.resetPeekPosition()
                    if ((marker ushr 2) != 0x3FFE) {
                        throw ParserException.createForMalformedContainer(
                            "First frame does not start with sync code.",
                            null,
                        )
                    }
                    track?.format(
                        Format.Builder()
                            .setSampleMimeType(MimeTypes.AUDIO_FLAC)
                            .setSampleRate(sampleRate)
                            .setChannelCount(channels)
                            .build(),
                    )
                    state = 3
                    return Extractor.RESULT_CONTINUE
                }
                else -> return Extractor.RESULT_END_OF_INPUT
            }
        }

        override fun seek(position: Long, timeUs: Long) {
            state = if (position == 0L) 0 else 3
        }

        override fun release() {}
    }

    private class FakeExtractorOutput : ExtractorOutput {
        val track = FakeTrackOutput()
        var seekMap: SeekMap? = null
        override fun track(id: Int, type: Int): TrackOutput = track
        override fun endTracks() {}
        override fun seekMap(seekMap: SeekMap) { this.seekMap = seekMap }
    }

    private class FakeTrackOutput : TrackOutput {
        var format: Format? = null
        override fun format(format: Format) { this.format = format }
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val buf = ByteArray(length)
            return input.read(buf, 0, length)
        }
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            data.skipBytes(length)
        }
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {}
    }

    private class MemoryExtractorInput(private val data: ByteArray) : ExtractorInput {
        private var pos = 0
        private var peekPos = 0

        fun seekTo(target: Long) {
            pos = target.toInt().coerceIn(0, data.size)
            peekPos = pos
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (pos >= data.size) return -1
            val n = minOf(length, data.size - pos)
            System.arraycopy(data, pos, buffer, offset, n)
            pos += n
            peekPos = pos
            return n
        }

        override fun readFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (pos + length > data.size) {
                if (allowEndOfInput && pos == data.size) return false
                throw EOFException()
            }
            System.arraycopy(data, pos, target, offset, length)
            pos += length
            peekPos = pos
            return true
        }

        override fun readFully(target: ByteArray, offset: Int, length: Int) {
            readFully(target, offset, length, allowEndOfInput = false)
        }

        override fun skip(length: Int): Int {
            if (pos >= data.size) return -1
            val n = minOf(length, data.size - pos)
            pos += n
            peekPos = pos
            return n
        }

        override fun skipFully(length: Int, allowEndOfInput: Boolean): Boolean {
            if (pos + length > data.size) {
                if (allowEndOfInput && pos == data.size) return false
                throw EOFException()
            }
            pos += length
            peekPos = pos
            return true
        }

        override fun skipFully(length: Int) {
            skipFully(length, allowEndOfInput = false)
        }

        override fun peek(target: ByteArray, offset: Int, length: Int): Int {
            if (peekPos >= data.size) return -1
            val n = minOf(length, data.size - peekPos)
            System.arraycopy(data, peekPos, target, offset, n)
            peekPos += n
            return n
        }

        override fun peekFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (peekPos + length > data.size) {
                if (allowEndOfInput && peekPos == data.size) return false
                throw EOFException()
            }
            System.arraycopy(data, peekPos, target, offset, length)
            peekPos += length
            return true
        }

        override fun peekFully(target: ByteArray, offset: Int, length: Int) {
            peekFully(target, offset, length, allowEndOfInput = false)
        }

        override fun advancePeekPosition(length: Int, allowEndOfInput: Boolean): Boolean {
            if (peekPos + length > data.size) {
                if (allowEndOfInput) return false
                throw EOFException()
            }
            peekPos += length
            return true
        }

        override fun advancePeekPosition(length: Int) {
            advancePeekPosition(length, allowEndOfInput = false)
        }

        override fun resetPeekPosition() { peekPos = pos }
        override fun getPeekPosition(): Long = peekPos.toLong()
        override fun getPosition(): Long = pos.toLong()
        override fun getLength(): Long = data.size.toLong()
        override fun <E : Throwable> setRetryPosition(position: Long, e: E) { throw e }
    }
}
