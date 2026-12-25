package com.music.bitchord.playback.aiff

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.metadata.id3.Id3Decoder
import com.music.bitchord.data.FastAudioTagReader
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Media3 [Extractor] for AIFF (`.aiff`, `.aif`) and AIFF-C (`.aifc`) files.
 *
 * Emits standard little-endian `audio/raw` PCM (or `audio/g711-alaw` / `audio/g711-mlaw`
 * for AIFC companded streams) so every renderer, DSP stage, crossfade mixer, and
 * bit-perfect USB DAC transport handles AIFF identically to lossless WAV/FLAC while
 * preserving exact original sample rate and bit depth.
 */
@UnstableApi
class AiffExtractor : Extractor {

    private enum class State { HEADER, AUDIO }

    private enum class SampleKind {
        PCM_BE,
        PCM_LE,
        SIGNED_8BIT,
        FLOAT32_BE,
        FLOAT64_BE,
        ALAW,
        ULAW,
    }

    private data class AiffSpec(
        val channels: Int,
        val sampleRateHz: Int,
        val bitsPerSample: Int,
        val inputBytesPerFrame: Int,
        val outputBytesPerFrame: Int,
        val totalFrames: Long,
        val kind: SampleKind,
        val pcmEncoding: Int,
        val mimeType: String,
    )

    private var state = State.HEADER
    private lateinit var output: ExtractorOutput
    private var track: TrackOutput? = null
    private var spec: AiffSpec? = null
    private var metadata: Metadata? = null
    private var audioDataStart = -1L
    private var audioDataEnd = -1L
    private var currentFrame = 0L
    private var pendingSeekPos = -1L
    private var readBuf = ByteArray(0)
    private var outBuf = ByteArray(0)
    private val sampleScratch = ParsableByteArray()

    override fun sniff(input: ExtractorInput): Boolean {
        val header = ByteArray(12)
        if (!input.peekFully(header, 0, 12, true)) return false
        val form = String(header, 0, 4, Charsets.ISO_8859_1)
        val type = String(header, 8, 4, Charsets.ISO_8859_1)
        if (form != "FORM") return false
        if (type == "AIFF") return true
        if (type != "AIFC") return false
        // Peek ahead past leading small chunks (standard AIFF-C places a 12-byte FVER chunk before COMM)
        // to reject unsupported AIFC codecs (e.g. ima4, MAC3) at sniff time so fallback extractors can try.
        val hdrBuf = ByteArray(8)
        for (i in 0 until 4) {
            if (!input.peekFully(hdrBuf, 0, 8, true)) return true
            val chunkId = String(hdrBuf, 0, 4, Charsets.ISO_8859_1)
            val chunkSize = u32(hdrBuf, 4)
            if (chunkId == "COMM" && chunkSize >= 22L) {
                val commHead = ByteArray(22)
                if (!input.peekFully(commHead, 0, 22, true)) return true
                val comp = String(commHead, 18, 4, Charsets.ISO_8859_1)
                return comp in SUPPORTED_AIFC_COMPRESSIONS
            }
            val skip = chunkSize + (chunkSize and 1L)
            if (skip !in 0L..1024L || !input.advancePeekPosition(skip.toInt(), true)) return true
        }
        return true
    }

    override fun init(output: ExtractorOutput) {
        this.output = output
    }

    override fun seek(position: Long, timeUs: Long) {
        val activeSpec = spec
        if (state == State.HEADER || activeSpec == null || audioDataStart < 0L) {
            state = State.HEADER
            currentFrame = 0L
            pendingSeekPos = -1L
            return
        }
        val targetFrame = if (position <= audioDataStart) {
            0L
        } else {
            ((position - audioDataStart) / activeSpec.inputBytesPerFrame.toLong())
                .coerceIn(0L, activeSpec.totalFrames)
        }
        currentFrame = targetFrame
        pendingSeekPos = audioDataStart + targetFrame * activeSpec.inputBytesPerFrame.toLong()
    }

    override fun release() {
        readBuf = ByteArray(0)
        outBuf = ByteArray(0)
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (state == State.HEADER) {
            return parseHeader(input, seekPosition)
        }
        if (pendingSeekPos >= 0L) {
            val target = pendingSeekPos
            pendingSeekPos = -1L
            if (input.position != target) {
                seekPosition.position = target
                return Extractor.RESULT_SEEK
            }
        }
        return readAudio(input)
    }

    private fun parseHeader(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (input.position != 0L) {
            seekPosition.position = 0L
            return Extractor.RESULT_SEEK
        }
        val formHdr = ByteArray(12)
        input.readFully(formHdr, 0, 12)
        val form = String(formHdr, 0, 4, Charsets.ISO_8859_1)
        val formSize = u32(formHdr, 4)
        val formType = String(formHdr, 8, 4, Charsets.ISO_8859_1)
        if (form != "FORM" || (formType != "AIFF" && formType != "AIFC")) {
            throw ParserException.createForMalformedContainer("Not an AIFF/AIFC container", null)
        }
        val declaredEnd = (8L + formSize).let { end ->
            if (input.length != C.LENGTH_UNSET.toLong()) minOf(end, input.length) else end
        }
        val chunkHdr = ByteArray(8)
        var parsedSpec: AiffSpec? = null
        var ssndStart = -1L
        var ssndSize = -1L
        var chunks = 0

        while (chunks++ < MAX_CHUNKS) {
            if (input.length != C.LENGTH_UNSET.toLong() && input.position + 8L > input.length) break
            if (formSize > 0L && input.position + 8L > declaredEnd) break
            if (!input.readFully(chunkHdr, 0, 8, true)) break

            val chunkId = String(chunkHdr, 0, 4, Charsets.ISO_8859_1)
            val chunkSize = u32(chunkHdr, 4)
            val payloadStart = input.position
            val paddedSize = chunkSize + (chunkSize and 1L)

            when (chunkId) {
                "COMM" -> {
                    if (chunkSize < 18L || chunkSize > 4096L) {
                        throw ParserException.createForMalformedContainer("Invalid AIFF COMM chunk size: $chunkSize", null)
                    }
                    val comm = ByteArray(chunkSize.toInt())
                    input.readFully(comm, 0, comm.size)
                    if ((chunkSize and 1L) != 0L) skipExact(input, 1L)
                    parsedSpec = parseComm(comm, isAifc = formType == "AIFC")
                }
                "SSND" -> {
                    if (chunkSize < 8L) {
                        throw ParserException.createForMalformedContainer("Invalid AIFF SSND chunk size: $chunkSize", null)
                    }
                    val ssndHdr = ByteArray(8)
                    input.readFully(ssndHdr, 0, 8)
                    val offset = u32(ssndHdr, 0)
                    val remaining = chunkSize - 8L
                    if (offset > remaining) {
                        throw ParserException.createForMalformedContainer("AIFF SSND offset exceeds payload", null)
                    }
                    ssndStart = payloadStart + 8L + offset
                    ssndSize = remaining - offset
                    // Once both COMM and SSND are known, seek directly to audio payload to start streaming promptly.
                    if (parsedSpec != null) break
                    val toSkip = (paddedSize - 8L).coerceAtLeast(0L)
                    if (toSkip > 0L) skipExact(input, toSkip)
                }
                "ID3 ", "id3 " -> {
                    if (chunkSize in 10L..MAX_ID3_BYTES.toLong()) {
                        val id3Bytes = ByteArray(chunkSize.toInt())
                        input.readFully(id3Bytes, 0, id3Bytes.size)
                        if ((chunkSize and 1L) != 0L) skipExact(input, 1L)
                        metadata = Id3Decoder().decode(id3Bytes, id3Bytes.size)
                    } else {
                        skipExact(input, paddedSize)
                    }
                }
                else -> {
                    if (paddedSize > 0L) skipExact(input, paddedSize)
                }
            }
        }

        val finalSpec = parsedSpec
            ?: throw ParserException.createForMalformedContainer("Missing AIFF COMM chunk", null)
        if (ssndStart < 0L || ssndSize <= 0L) {
            throw ParserException.createForMalformedContainer("Missing AIFF SSND chunk", null)
        }

        val maxFramesInSsnd = ssndSize / finalSpec.inputBytesPerFrame.toLong()
        val effectiveFrames = if (finalSpec.totalFrames in 1L..maxFramesInSsnd) {
            finalSpec.totalFrames
        } else {
            maxFramesInSsnd
        }
        val effectiveSpec = finalSpec.copy(totalFrames = effectiveFrames)
        spec = effectiveSpec
        audioDataStart = ssndStart
        audioDataEnd = ssndStart + effectiveFrames * effectiveSpec.inputBytesPerFrame.toLong()
        currentFrame = 0L

        val trackOut = output.track(0, C.TRACK_TYPE_AUDIO)
        val formatBuilder = Format.Builder()
            .setSampleMimeType(effectiveSpec.mimeType)
            .setChannelCount(effectiveSpec.channels)
            .setSampleRate(effectiveSpec.sampleRateHz)
            .setAverageBitrate(
                (effectiveSpec.sampleRateHz.toLong() * effectiveSpec.channels * effectiveSpec.bitsPerSample)
                    .coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            )
            .setMetadata(metadata)
        if (effectiveSpec.mimeType == MimeTypes.AUDIO_RAW) {
            formatBuilder.setPcmEncoding(effectiveSpec.pcmEncoding)
        }
        trackOut.format(formatBuilder.build())
        track = trackOut

        val durationUs = if (effectiveFrames > 0L) {
            (effectiveFrames * C.MICROS_PER_SECOND) / effectiveSpec.sampleRateHz.toLong()
        } else {
            C.TIME_UNSET
        }
        output.seekMap(AiffSeekMap(effectiveSpec, audioDataStart, durationUs))
        output.endTracks()

        val maxChunkBytes = FRAMES_PER_READ * effectiveSpec.inputBytesPerFrame
        readBuf = ByteArray(maxChunkBytes)
        outBuf = ByteArray(FRAMES_PER_READ * effectiveSpec.outputBytesPerFrame)
        state = State.AUDIO

        if (input.position != audioDataStart) {
            seekPosition.position = audioDataStart
            return Extractor.RESULT_SEEK
        }
        return Extractor.RESULT_CONTINUE
    }

    private fun readAudio(input: ExtractorInput): Int {
        val activeSpec = spec ?: return Extractor.RESULT_END_OF_INPUT
        val trackOut = track ?: return Extractor.RESULT_END_OF_INPUT
        val remainingBytes = (audioDataEnd - input.position).coerceAtLeast(0L)
        if (remainingBytes < activeSpec.inputBytesPerFrame.toLong()) {
            return Extractor.RESULT_END_OF_INPUT
        }

        val maxFrames = minOf(
            FRAMES_PER_READ.toLong(),
            remainingBytes / activeSpec.inputBytesPerFrame.toLong(),
        ).toInt()
        if (maxFrames <= 0) return Extractor.RESULT_END_OF_INPUT

        val toRead = maxFrames * activeSpec.inputBytesPerFrame
        val bytesRead = input.read(readBuf, 0, toRead)
        if (bytesRead == C.RESULT_END_OF_INPUT) return Extractor.RESULT_END_OF_INPUT
        if (bytesRead <= 0) return Extractor.RESULT_CONTINUE

        // Ensure complete audio frames before emitting.
        val remainder = bytesRead % activeSpec.inputBytesPerFrame
        var validRead = bytesRead
        if (remainder != 0) {
            val need = activeSpec.inputBytesPerFrame - remainder
            if (validRead + need <= readBuf.size && input.readFully(readBuf, validRead, need, true)) {
                validRead += need
            } else {
                validRead -= remainder
            }
        }
        if (validRead <= 0) return Extractor.RESULT_END_OF_INPUT

        val framesRead = validRead / activeSpec.inputBytesPerFrame
        val outSize = convertChunk(activeSpec, validRead)
        val ptsUs = (currentFrame * C.MICROS_PER_SECOND) / activeSpec.sampleRateHz.toLong()
        currentFrame += framesRead.toLong()

        sampleScratch.reset(outBuf, outSize)
        trackOut.sampleData(sampleScratch, outSize)
        trackOut.sampleMetadata(ptsUs, C.BUFFER_FLAG_KEY_FRAME, outSize, 0, null)
        return Extractor.RESULT_CONTINUE
    }

    private fun convertChunk(activeSpec: AiffSpec, inputLen: Int): Int {
        return when (activeSpec.kind) {
            SampleKind.PCM_LE, SampleKind.ALAW, SampleKind.ULAW -> {
                System.arraycopy(readBuf, 0, outBuf, 0, inputLen)
                inputLen
            }
            SampleKind.SIGNED_8BIT -> {
                // AIFF 8-bit PCM is signed; Media3 C.ENCODING_PCM_8BIT is unsigned (offset by 0x80).
                for (i in 0 until inputLen) {
                    outBuf[i] = (readBuf[i].toInt() xor 0x80).toByte()
                }
                inputLen
            }
            SampleKind.PCM_BE -> {
                when (activeSpec.bitsPerSample) {
                    16 -> {
                        var i = 0
                        while (i + 1 < inputLen) {
                            outBuf[i] = readBuf[i + 1]
                            outBuf[i + 1] = readBuf[i]
                            i += 2
                        }
                    }
                    24 -> {
                        var i = 0
                        while (i + 2 < inputLen) {
                            outBuf[i] = readBuf[i + 2]
                            outBuf[i + 1] = readBuf[i + 1]
                            outBuf[i + 2] = readBuf[i]
                            i += 3
                        }
                    }
                    32 -> {
                        var i = 0
                        while (i + 3 < inputLen) {
                            outBuf[i] = readBuf[i + 3]
                            outBuf[i + 1] = readBuf[i + 2]
                            outBuf[i + 2] = readBuf[i + 1]
                            outBuf[i + 3] = readBuf[i]
                            i += 4
                        }
                    }
                }
                inputLen
            }
            SampleKind.FLOAT32_BE -> {
                var i = 0
                while (i + 3 < inputLen) {
                    outBuf[i] = readBuf[i + 3]
                    outBuf[i + 1] = readBuf[i + 2]
                    outBuf[i + 2] = readBuf[i + 1]
                    outBuf[i + 3] = readBuf[i]
                    i += 4
                }
                inputLen
            }
            SampleKind.FLOAT64_BE -> {
                val outBb = ByteBuffer.wrap(outBuf).order(ByteOrder.LITTLE_ENDIAN)
                var i = 0
                while (i + 7 < inputLen) {
                    var bits = 0L
                    for (k in 0 until 8) bits = (bits shl 8) or (readBuf[i + k].toLong() and 0xFF)
                    val sample = java.lang.Double.longBitsToDouble(bits).toFloat()
                    outBb.putFloat(sample)
                    i += 8
                }
                outBb.position()
            }
        }
    }

    private fun parseComm(comm: ByteArray, isAifc: Boolean): AiffSpec {
        val channels = ((comm[0].toInt() and 0xFF) shl 8) or (comm[1].toInt() and 0xFF)
        val totalFrames = u32(comm, 2)
        val rawBits = ((comm[6].toInt() and 0xFF) shl 8) or (comm[7].toInt() and 0xFF)
        val sampleRate = FastAudioTagReader.parseExtended80(comm, 8).toInt()
        if (channels !in 1..16 || sampleRate !in 8_000..768_000) {
            throw ParserException.createForMalformedContainer(
                "Unsupported AIFF stream parameters: ch=$channels sr=$sampleRate",
                null,
            )
        }
        val comp = if (isAifc && comm.size >= 22) {
            String(comm, 18, 4, Charsets.ISO_8859_1)
        } else {
            "NONE"
        }
        val bytesPerSample = ((rawBits + 7) / 8).coerceIn(1, 8)
        return when (comp) {
            "NONE", "twos", "raw ", "in24", "in32" -> {
                val effectiveBytes = when (comp) {
                    "in24" -> 3
                    "in32" -> 4
                    else -> bytesPerSample
                }
                val (kind, enc, bps) = when (effectiveBytes) {
                    1 -> Triple(if (comp == "raw ") SampleKind.PCM_LE else SampleKind.SIGNED_8BIT, C.ENCODING_PCM_8BIT, 8)
                    2 -> Triple(SampleKind.PCM_BE, C.ENCODING_PCM_16BIT, 16)
                    3 -> Triple(SampleKind.PCM_BE, C.ENCODING_PCM_24BIT, 24)
                    4 -> Triple(SampleKind.PCM_BE, C.ENCODING_PCM_32BIT, 32)
                    else -> throw ParserException.createForUnsupportedContainerFeature("Unsupported AIFF bit depth: $rawBits")
                }
                AiffSpec(
                    channels = channels,
                    sampleRateHz = sampleRate,
                    bitsPerSample = bps,
                    inputBytesPerFrame = channels * effectiveBytes,
                    outputBytesPerFrame = channels * effectiveBytes,
                    totalFrames = totalFrames,
                    kind = kind,
                    pcmEncoding = enc,
                    mimeType = MimeTypes.AUDIO_RAW,
                )
            }
            "sowt" -> {
                val (kind, enc, bps) = when (bytesPerSample) {
                    1 -> Triple(SampleKind.SIGNED_8BIT, C.ENCODING_PCM_8BIT, 8)
                    2 -> Triple(SampleKind.PCM_LE, C.ENCODING_PCM_16BIT, 16)
                    3 -> Triple(SampleKind.PCM_LE, C.ENCODING_PCM_24BIT, 24)
                    4 -> Triple(SampleKind.PCM_LE, C.ENCODING_PCM_32BIT, 32)
                    else -> throw ParserException.createForUnsupportedContainerFeature("Unsupported AIFC sowt bit depth: $rawBits")
                }
                AiffSpec(
                    channels = channels,
                    sampleRateHz = sampleRate,
                    bitsPerSample = bps,
                    inputBytesPerFrame = channels * bytesPerSample,
                    outputBytesPerFrame = channels * bytesPerSample,
                    totalFrames = totalFrames,
                    kind = kind,
                    pcmEncoding = enc,
                    mimeType = MimeTypes.AUDIO_RAW,
                )
            }
            "fl32", "FL32" -> AiffSpec(
                channels = channels,
                sampleRateHz = sampleRate,
                bitsPerSample = 32,
                inputBytesPerFrame = channels * 4,
                outputBytesPerFrame = channels * 4,
                totalFrames = totalFrames,
                kind = SampleKind.FLOAT32_BE,
                pcmEncoding = C.ENCODING_PCM_FLOAT,
                mimeType = MimeTypes.AUDIO_RAW,
            )
            "fl64", "FL64" -> AiffSpec(
                channels = channels,
                sampleRateHz = sampleRate,
                bitsPerSample = 32,
                inputBytesPerFrame = channels * 8,
                outputBytesPerFrame = channels * 4,
                totalFrames = totalFrames,
                kind = SampleKind.FLOAT64_BE,
                pcmEncoding = C.ENCODING_PCM_FLOAT,
                mimeType = MimeTypes.AUDIO_RAW,
            )
            "alaw", "ALAW" -> AiffSpec(
                channels = channels,
                sampleRateHz = sampleRate,
                bitsPerSample = 8,
                inputBytesPerFrame = channels,
                outputBytesPerFrame = channels,
                totalFrames = totalFrames,
                kind = SampleKind.ALAW,
                pcmEncoding = C.ENCODING_INVALID,
                mimeType = MimeTypes.AUDIO_ALAW,
            )
            "ulaw", "ULAW" -> AiffSpec(
                channels = channels,
                sampleRateHz = sampleRate,
                bitsPerSample = 8,
                inputBytesPerFrame = channels,
                outputBytesPerFrame = channels,
                totalFrames = totalFrames,
                kind = SampleKind.ULAW,
                pcmEncoding = C.ENCODING_INVALID,
                mimeType = MimeTypes.AUDIO_MLAW,
            )
            else -> throw ParserException.createForUnsupportedContainerFeature("Unsupported AIFC compression: $comp")
        }
    }

    private fun skipExact(input: ExtractorInput, bytes: Long) {
        var remaining = bytes
        while (remaining > 0L) {
            val step = minOf(remaining, Int.MAX_VALUE.toLong()).toInt()
            try {
                input.skipFully(step)
            } catch (_: EOFException) {
                return
            }
            remaining -= step.toLong()
        }
    }

    private fun u32(buf: ByteArray, offset: Int): Long =
        ((buf[offset].toLong() and 0xFF) shl 24) or
            ((buf[offset + 1].toLong() and 0xFF) shl 16) or
            ((buf[offset + 2].toLong() and 0xFF) shl 8) or
            (buf[offset + 3].toLong() and 0xFF)

    private class AiffSeekMap(
        private val spec: AiffSpec,
        private val dataStart: Long,
        private val durationUs: Long,
    ) : SeekMap {
        override fun isSeekable(): Boolean = spec.totalFrames > 0L
        override fun getDurationUs(): Long = durationUs
        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            if (spec.totalFrames <= 0L) return SeekMap.SeekPoints(SeekPoint(0L, dataStart))
            val clampedUs = if (durationUs != C.TIME_UNSET) timeUs.coerceIn(0L, durationUs) else timeUs.coerceAtLeast(0L)
            val frame = ((clampedUs * spec.sampleRateHz.toLong()) / C.MICROS_PER_SECOND)
                .coerceIn(0L, spec.totalFrames)
            val pos = dataStart + frame * spec.inputBytesPerFrame.toLong()
            val actualUs = (frame * C.MICROS_PER_SECOND) / spec.sampleRateHz.toLong()
            val point = SeekPoint(actualUs, pos)
            return SeekMap.SeekPoints(point)
        }
    }

    companion object {
        private const val FRAMES_PER_READ = 4_096
        private const val MAX_CHUNKS = 4_096
        private const val MAX_ID3_BYTES = 4 * 1024 * 1024
        private val SUPPORTED_AIFC_COMPRESSIONS = setOf(
            "NONE", "twos", "raw ", "in24", "in32", "sowt",
            "fl32", "FL32", "fl64", "FL64",
            "alaw", "ALAW", "ulaw", "ULAW",
        )
    }
}
