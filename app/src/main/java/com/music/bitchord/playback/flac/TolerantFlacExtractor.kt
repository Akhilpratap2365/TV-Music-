package com.music.bitchord.playback.flac

import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.flac.FlacExtractor
import java.io.EOFException

/**
 * Wraps Media3's [FlacExtractor] to recover cleanly from real-world FLAC files
 * that carry stray zero-padding or tag bytes between the last metadata block
 * and the first audio frame sync word.
 *
 * Compliant FLAC files pass straight through with zero overhead. Only when
 * [FlacExtractor.read] throws `"First frame does not start with sync code."`
 * (where `input.position` sits right at the end of metadata and the extractor
 * remains in `STATE_GET_FRAME_START_MARKER`) does this scan forward for the
 * first CRC-8-verified FLAC frame header and skip the stray pre-frame bytes.
 */
@UnstableApi
class TolerantFlacExtractor(
    private val delegate: Extractor = FlacExtractor(),
) : Extractor {

    private var resyncAttempted = false

    override fun sniff(input: ExtractorInput): Boolean = delegate.sniff(input)

    override fun init(output: ExtractorOutput) {
        delegate.init(output)
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        return try {
            delegate.read(input, seekPosition)
        } catch (error: ParserException) {
            if (resyncAttempted || error.message?.contains(FIRST_FRAME_SYNC_ERROR) != true) {
                throw error
            }
            resyncAttempted = true
            if (!advanceToFirstValidFrame(input)) {
                throw error
            }
            delegate.read(input, seekPosition)
        }
    }

    override fun seek(position: Long, timeUs: Long) {
        if (position == 0L) resyncAttempted = false
        delegate.seek(position, timeUs)
    }

    override fun release() {
        delegate.release()
    }

    private fun advanceToFirstValidFrame(input: ExtractorInput): Boolean {
        var scanned = 0
        val chunk = ByteArray(SCAN_CHUNK_BYTES)
        while (scanned < MAX_RESYNC_SCAN_BYTES) {
            input.resetPeekPosition()
            val toPeek = minOf(SCAN_CHUNK_BYTES, MAX_RESYNC_SCAN_BYTES - scanned)
            val peeked = peekUpTo(input, chunk, 0, toPeek)
            if (peeked <= 0) return false
            val matchOffset = findValidFlacFrameOffset(chunk, peeked)
            if (matchOffset >= 0) {
                input.resetPeekPosition()
                if (matchOffset > 0) input.skipFully(matchOffset)
                return true
            }
            if (peeked < toPeek) return false
            // Leave MAX_FRAME_HEADER_BYTES unconsumed so a frame header straddling
            // two chunks starts cleanly inside the next peek window.
            val step = (peeked - MAX_FRAME_HEADER_BYTES).coerceAtLeast(1)
            input.resetPeekPosition()
            input.skipFully(step)
            scanned += step
        }
        return false
    }

    private fun peekUpTo(input: ExtractorInput, target: ByteArray, offset: Int, maxLength: Int): Int {
        var total = 0
        while (total < maxLength) {
            val read = try {
                input.peek(target, offset + total, maxLength - total)
            } catch (_: EOFException) {
                break
            }
            if (read <= 0) break
            total += read
        }
        return total
    }

    companion object {
        private const val FIRST_FRAME_SYNC_ERROR = "First frame does not start with sync code"
        private const val MAX_RESYNC_SCAN_BYTES = 131_072
        private const val SCAN_CHUNK_BYTES = 4_096
        private const val MAX_FRAME_HEADER_BYTES = 16

        /**
         * Scans [data]`[0 until length)` for the first byte offset that starts a
         * structurally valid FLAC audio frame header with a matching CRC-8.
         */
        internal fun findValidFlacFrameOffset(data: ByteArray, length: Int): Int {
            val limit = minOf(length, data.size)
            for (i in 0 until limit - 5) {
                if (isValidFlacFrameHeader(data, i, limit)) return i
            }
            return -1
        }

        /**
         * Validates RFC 9639 / FLAC frame header syntax and its 8-bit header CRC
         * (`poly = 0x07`, init `0x00`) at [offset].
         */
        internal fun isValidFlacFrameHeader(data: ByteArray, offset: Int, limit: Int): Boolean {
            if (offset + 6 > limit) return false
            val b0 = data[offset].toInt() and 0xFF
            val b1 = data[offset + 1].toInt() and 0xFF
            // 14-bit sync code 0b11111111111110 + 1 reserved bit (0) + 1 blocking-strategy bit.
            if (b0 != 0xFF || (b1 and 0xFE) != 0xF8) return false

            val b2 = data[offset + 2].toInt() and 0xFF
            val blockSizeCode = (b2 ushr 4) and 0x0F
            val sampleRateCode = b2 and 0x0F
            if (blockSizeCode == 0 || sampleRateCode == 0x0F) return false

            val b3 = data[offset + 3].toInt() and 0xFF
            val channelAssignment = (b3 ushr 4) and 0x0F
            val sampleSizeCode = (b3 ushr 1) and 0x07
            val reserved = b3 and 0x01
            if (channelAssignment > 10 || sampleSizeCode == 3 || sampleSizeCode == 7 || reserved != 0) {
                return false
            }

            // UTF-8 coded frame or sample number (1 to 7 bytes per FLAC spec).
            var pos = offset + 4
            val utfLen = flacUtf8Length(data, pos, limit)
            if (utfLen <= 0) return false
            pos += utfLen

            // Optional uncommon blocksize (8-bit or 16-bit).
            pos += when (blockSizeCode) {
                6 -> 1
                7 -> 2
                else -> 0
            }
            // Optional uncommon sample rate (8-bit kHz or 16-bit Hz / 10 Hz).
            pos += when (sampleRateCode) {
                12 -> 1
                13, 14 -> 2
                else -> 0
            }
            if (pos >= limit) return false

            val expectedCrc = flacCrc8(data, offset, pos)
            val actualCrc = data[pos].toInt() and 0xFF
            return expectedCrc == actualCrc
        }

        private fun flacUtf8Length(data: ByteArray, offset: Int, limit: Int): Int {
            if (offset >= limit) return -1
            val first = data[offset].toInt() and 0xFF
            val len = when {
                (first and 0x80) == 0x00 -> 1
                (first and 0xE0) == 0xC0 -> 2
                (first and 0xF0) == 0xE0 -> 3
                (first and 0xF8) == 0xF0 -> 4
                (first and 0xFC) == 0xF8 -> 5
                (first and 0xFE) == 0xFC -> 6
                first == 0xFE -> 7
                else -> return -1
            }
            if (offset + len > limit) return -1
            for (k in 1 until len) {
                if ((data[offset + k].toInt() and 0xC0) != 0x80) return -1
            }
            return len
        }

        internal fun flacCrc8(data: ByteArray, start: Int, endExclusive: Int): Int {
            var crc = 0
            for (i in start until endExclusive) {
                crc = crc xor (data[i].toInt() and 0xFF)
                repeat(8) {
                    crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF
                }
            }
            return crc
        }
    }
}
