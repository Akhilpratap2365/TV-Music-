package com.music.bitchord.playback.aiff

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(UnstableApi::class)
class AiffExtractorTest {

    @Test
    fun sniffsAndExtracts24BitBigEndianAiffToLittleEndianPcm() {
        // 2 stereo frames of 24-bit big-endian PCM:
        // Frame 0: L=0x112233, R=0x445566 -> LE: 33 22 11 66 55 44
        // Frame 1: L=0x778899, R=0xAABBCC -> LE: 99 88 77 CC BB AA
        val ssndAudio = byteArrayOf(
            0x11, 0x22, 0x33, 0x44, 0x55, 0x66,
            0x77, 0x88.toByte(), 0x99.toByte(), 0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(),
        )
        val expectedLe = byteArrayOf(
            0x33, 0x22, 0x11, 0x66, 0x55, 0x44,
            0x99.toByte(), 0x88.toByte(), 0x77, 0xCC.toByte(), 0xBB.toByte(), 0xAA.toByte(),
        )
        val aiff = buildAiff(
            formType = "AIFF",
            channels = 2,
            frames = 2,
            bitsPerSample = 24,
            sampleRate = 96_000,
            compType = null,
            audioBytes = ssndAudio,
        )

        val extractor = AiffExtractor()
        val input = ByteArrayExtractorInput(aiff)
        assertTrue(extractor.sniff(input))
        input.resetPeekPosition()

        val fakeOut = CapturingExtractorOutput()
        extractor.init(fakeOut)
        val posHolder = PositionHolder()
        var iterations = 0
        while (iterations++ < 20) {
            val res = extractor.read(input, posHolder)
            if (res == Extractor.RESULT_SEEK) {
                input.seekTo(posHolder.position)
            } else if (res == Extractor.RESULT_END_OF_INPUT) {
                break
            }
        }

        val format = fakeOut.track.format
        assertNotNull(format)
        assertEquals(MimeTypes.AUDIO_RAW, format!!.sampleMimeType)
        assertEquals(C.ENCODING_PCM_24BIT, format.pcmEncoding)
        assertEquals(96_000, format.sampleRate)
        assertEquals(2, format.channelCount)
        assertArrayEquals(expectedLe, fakeOut.track.emitted.toByteArray())
        assertTrue(fakeOut.seekMap!!.isSeekable)
    }

    @Test
    fun extractsAifcSowtLittleEndianAndRejectsNonAiff() {
        val extractor = AiffExtractor()
        assertFalse(extractor.sniff(ByteArrayExtractorInput("RIFF1234WAVE".toByteArray(Charsets.ISO_8859_1))))
        val unsupportedAifc = buildAiff(
            formType = "AIFC",
            channels = 2,
            frames = 1,
            bitsPerSample = 16,
            sampleRate = 44_100,
            compType = "ima4",
            audioBytes = byteArrayOf(0, 0, 0, 0),
            includeFver = true,
        )
        assertFalse("Unsupported AIFC codec after FVER must not be claimed at sniff time", extractor.sniff(ByteArrayExtractorInput(unsupportedAifc)))

        val pcmLe = byteArrayOf(0x01, 0x02, 0x03, 0x04) // 1 stereo 16-bit frame
        val aifc = buildAiff(
            formType = "AIFC",
            channels = 2,
            frames = 1,
            bitsPerSample = 16,
            sampleRate = 48_000,
            compType = "sowt",
            audioBytes = pcmLe,
        )
        val input = ByteArrayExtractorInput(aifc)
        assertTrue(extractor.sniff(input))
        input.resetPeekPosition()

        val fakeOut = CapturingExtractorOutput()
        extractor.init(fakeOut)
        val posHolder = PositionHolder()
        var iterations = 0
        while (iterations++ < 20) {
            val res = extractor.read(input, posHolder)
            if (res == Extractor.RESULT_SEEK) {
                input.seekTo(posHolder.position)
            } else if (res == Extractor.RESULT_END_OF_INPUT) {
                break
            }
        }

        assertEquals(C.ENCODING_PCM_16BIT, fakeOut.track.format!!.pcmEncoding)
        assertEquals(48_000, fakeOut.track.format!!.sampleRate)
        assertArrayEquals(pcmLe, fakeOut.track.emitted.toByteArray())
    }

    private fun buildAiff(
        formType: String,
        channels: Int,
        frames: Int,
        bitsPerSample: Int,
        sampleRate: Int,
        compType: String?,
        audioBytes: ByteArray,
        includeFver: Boolean = false,
    ): ByteArray {
        val fverChunk = if (includeFver) chunk("FVER", be32(0xA2805140.toInt())) else ByteArray(0)
        val commOut = ByteArrayOutputStream()
        commOut.write(byteArrayOf((channels shr 8).toByte(), channels.toByte()))
        commOut.write(be32(frames))
        commOut.write(byteArrayOf((bitsPerSample shr 8).toByte(), bitsPerSample.toByte()))
        commOut.write(encodeExtended80(sampleRate.toDouble()))
        if (compType != null) {
            commOut.write(compType.toByteArray(Charsets.ISO_8859_1))
            commOut.write(0) // empty pstring
            commOut.write(0) // pad to even
        }
        val commChunk = chunk("COMM", commOut.toByteArray())
        val ssndChunk = chunk("SSND", ByteArray(8) + audioBytes)
        val body = formType.toByteArray(Charsets.ISO_8859_1) + fverChunk + commChunk + ssndChunk
        return "FORM".toByteArray(Charsets.ISO_8859_1) + be32(body.size) + body
    }

    private fun chunk(id: String, payload: ByteArray): ByteArray {
        val pad = if ((payload.size and 1) == 1) byteArrayOf(0) else ByteArray(0)
        return id.toByteArray(Charsets.ISO_8859_1) + be32(payload.size) + payload + pad
    }

    private fun be32(v: Int): ByteArray = byteArrayOf(
        (v ushr 24).toByte(),
        (v ushr 16).toByte(),
        (v ushr 8).toByte(),
        v.toByte(),
    )

    private fun encodeExtended80(value: Double): ByteArray {
        val bits = java.lang.Double.doubleToRawLongBits(value)
        val exp = (((bits ushr 52) and 0x7FFL).toInt() - 1023) + 16383
        val mantissa = ((bits and 0x000F_FFFF_FFFF_FFFFL) or 0x0010_0000_0000_0000L) shl 11
        val bb = ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN)
        bb.putShort(exp.toShort())
        bb.putLong(mantissa)
        return bb.array()
    }

    private class CapturingTrackOutput : TrackOutput {
        var format: Format? = null
        val emitted = ByteArrayOutputStream()
        override fun format(format: Format) { this.format = format }
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int =
            throw UnsupportedOperationException()
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            emitted.write(data.data, data.position, length)
            data.skipBytes(length)
        }
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {}
    }

    private class CapturingExtractorOutput : ExtractorOutput {
        val track = CapturingTrackOutput()
        var seekMap: SeekMap? = null
        override fun track(id: Int, type: Int): TrackOutput = track
        override fun endTracks() {}
        override fun seekMap(seekMap: SeekMap) { this.seekMap = seekMap }
    }

    private class ByteArrayExtractorInput(private val data: ByteArray) : ExtractorInput {
        private var pos = 0
        private var peekPos = 0

        fun seekTo(target: Long) {
            pos = target.toInt()
            peekPos = pos
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (pos >= data.size) return C.RESULT_END_OF_INPUT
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
            readFully(target, offset, length, false)
        }

        override fun skip(length: Int): Int {
            if (pos >= data.size) return C.RESULT_END_OF_INPUT
            val n = minOf(length, data.size - pos)
            pos += n
            peekPos = pos
            return n
        }

        override fun skipFully(length: Int, allowEndOfInput: Boolean): Boolean {
            if (pos + length > data.size) {
                if (allowEndOfInput) return false
                throw EOFException()
            }
            pos += length
            peekPos = pos
            return true
        }

        override fun skipFully(length: Int) { skipFully(length, false) }

        override fun peek(target: ByteArray, offset: Int, length: Int): Int {
            if (peekPos >= data.size) return C.RESULT_END_OF_INPUT
            val n = minOf(length, data.size - peekPos)
            System.arraycopy(data, peekPos, target, offset, n)
            peekPos += n
            return n
        }

        override fun peekFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (peekPos + length > data.size) {
                if (allowEndOfInput) return false
                throw EOFException()
            }
            System.arraycopy(data, peekPos, target, offset, length)
            peekPos += length
            return true
        }

        override fun peekFully(target: ByteArray, offset: Int, length: Int) { peekFully(target, offset, length, false) }

        override fun advancePeekPosition(length: Int, allowEndOfInput: Boolean): Boolean {
            if (peekPos + length > data.size) {
                if (allowEndOfInput) return false
                throw EOFException()
            }
            peekPos += length
            return true
        }

        override fun advancePeekPosition(length: Int) { advancePeekPosition(length, false) }
        override fun resetPeekPosition() { peekPos = pos }
        override fun getPeekPosition(): Long = peekPos.toLong()
        override fun getPosition(): Long = pos.toLong()
        override fun getLength(): Long = data.size.toLong()
        override fun <E : Throwable?> setRetryPosition(position: Long, e: E) { throw e!! }
    }
}
