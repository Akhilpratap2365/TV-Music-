package com.music.bitchord.data.tags

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Pure-Kotlin streaming Ogg Vorbis (`.ogg`/`.oga`) and Ogg Opus (`.opus`) comment rewriter.
 *
 * Preserves the BOS identification page (`\x01vorbis` / `OpusHead`), any co-located setup header
 * packet (`\x05vorbis`), `METADATA_BLOCK_PICTURE` artwork, ReplayGain / R128 comments, and every
 * audio page payload verbatim while recomputing Ogg CRC-32 and sequential page numbers.
 */
internal object OggTagCodec : AudioTagCodec {
    override val name: String = "Ogg"

    private val VORBIS_ID = byteArrayOf(0x01, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte())
    private val VORBIS_COMMENT = byteArrayOf(0x03, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte())
    private val OPUS_HEAD = "OpusHead".toByteArray(Charsets.US_ASCII)
    private val OPUS_TAGS = "OpusTags".toByteArray(Charsets.US_ASCII)

    private val CRC_TABLE = IntArray(256).also { table ->
        for (i in 0 until 256) {
            var r = i shl 24
            repeat(8) {
                r = if ((r and 0x80000000.toInt()) != 0) (r shl 1) xor 0x04C11DB7 else (r shl 1)
            }
            table[i] = r
        }
    }

    private data class OggPage(
        val headerType: Int,
        val granule: Long,
        val serial: Int,
        val sequence: Int,
        val segments: ByteArray,
        val payload: ByteArray,
    )

    override fun rewrite(inputFile: File, outputFile: File, tags: EditableTags): Boolean {
        return BufferedInputStream(FileInputStream(inputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { input ->
            BufferedOutputStream(FileOutputStream(outputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { output ->
                rewriteStream(input, output, tags)
            }
        }
    }

    fun rewriteStream(input: InputStream, output: OutputStream, tags: EditableTags): Boolean {
        val page0 = readPage(input) ?: return false
        if ((page0.headerType and 0x02) == 0) return false
        val isOpus = startsWith(page0.payload, OPUS_HEAD)
        val isVorbis = !isOpus && startsWith(page0.payload, VORBIS_ID)
        if (!isOpus && !isVorbis) return false

        val serial = page0.serial

        // Collect the header page(s) containing packet #1 (the comment header) and any
        // trailing packet that shares its last page (e.g. Vorbis `\x05vorbis` setup packet).
        val headerPages = ArrayList<OggPage>()
        val packets = ArrayList<ByteArray>()
        var currentPacket = ByteArrayOutputStream()
        var totalHeaderBytes = 0
        var commentFinished = false
        var trailingOpen = false

        while (true) {
            val page = readPage(input) ?: return false
            if (page.serial != serial) return false
            totalHeaderBytes += page.payload.size
            if (totalHeaderBytes > TagCodecLimits.MAX_METADATA_BYTES) return false
            headerPages.add(page)

            var off = 0
            for (segByte in page.segments) {
                val segLen = segByte.toInt() and 0xFF
                if (off + segLen > page.payload.size) return false
                if (segLen > 0) currentPacket.write(page.payload, off, segLen)
                off += segLen
                if (segLen < 255) {
                    packets.add(currentPacket.toByteArray())
                    currentPacket = ByteArrayOutputStream()
                    if (!commentFinished) commentFinished = true
                }
            }
            trailingOpen = currentPacket.size() > 0
            if (commentFinished && !trailingOpen) break
        }
        if (packets.isEmpty()) return false

        val commentPacket = packets[0]
        val newCommentPacket = if (isOpus) {
            if (!startsWith(commentPacket, OPUS_TAGS)) return false
            val existing = ArrayList<Pair<String, String>>()
            val vendor = FlacTagCodec.parseVorbisCommentsPreserving(
                commentPacket.copyOfRange(OPUS_TAGS.size, commentPacket.size),
                existing,
            ) ?: "ReChord"
            val encoded = FlacTagCodec.encodeVorbisComments(vendor, FlacTagCodec.mergeVorbisComments(existing, tags))
            OPUS_TAGS + encoded
        } else {
            if (!startsWith(commentPacket, VORBIS_COMMENT)) return false
            val existing = ArrayList<Pair<String, String>>()
            val vendor = FlacTagCodec.parseVorbisCommentsPreserving(
                commentPacket.copyOfRange(VORBIS_COMMENT.size, commentPacket.size),
                existing,
            ) ?: "ReChord"
            val encoded = FlacTagCodec.encodeVorbisComments(vendor, FlacTagCodec.mergeVorbisComments(existing, tags))
            // Vorbis comment packet requires a trailing framing byte (0x01).
            VORBIS_COMMENT + encoded + byteArrayOf(0x01)
        }

        // Write page 0 verbatim.
        writePage(output, page0)

        // Emit rewritten comment packet pages (granule = 0), then any preserved trailing header packets.
        var nextSeq = 1
        val lastHeaderGranule = headerPages.last().granule
        val lastHeaderEos = (headerPages.last().headerType and 0x04) != 0
        val trailingPackets = packets.drop(1)

        nextSeq = emitPacketPages(
            output = output,
            packet = newCommentPacket,
            serial = serial,
            startSeq = nextSeq,
            granule = if (trailingPackets.isEmpty()) lastHeaderGranule else 0L,
            isEos = trailingPackets.isEmpty() && lastHeaderEos,
        )
        for (i in trailingPackets.indices) {
            val isLast = i == trailingPackets.lastIndex
            nextSeq = emitPacketPages(
                output = output,
                packet = trailingPackets[i],
                serial = serial,
                startSeq = nextSeq,
                granule = if (isLast) lastHeaderGranule else 0L,
                isEos = isLast && lastHeaderEos,
            )
        }

        val oldNextSeq = headerPages.last().sequence + 1
        val seqDelta = nextSeq - oldNextSeq

        if (seqDelta == 0) {
            input.copyTo(output, bufferSize = TagCodecLimits.COPY_BUFFER_BYTES)
        } else {
            while (true) {
                val first = input.read()
                if (first < 0) break
                val page = readPageWithFirstByte(input, first) ?: return false
                val adjusted = if (page.serial == serial) {
                    page.copy(sequence = page.sequence + seqDelta)
                } else {
                    page
                }
                writePage(output, adjusted)
            }
        }
        output.flush()
        return true
    }

    private fun emitPacketPages(
        output: OutputStream,
        packet: ByteArray,
        serial: Int,
        startSeq: Int,
        granule: Long,
        isEos: Boolean,
    ): Int {
        // Max segments per page = 255 (255 * 255 = 65,025 bytes).
        val fullSegs = packet.size / 255
        val rem = packet.size % 255
        val allSegs = ByteArray(fullSegs + 1)
        for (i in 0 until fullSegs) allSegs[i] = 0xFF.toByte()
        allSegs[fullSegs] = rem.toByte()

        var seq = startSeq
        var segIdx = 0
        var byteOff = 0
        while (segIdx < allSegs.size) {
            val count = minOf(255, allSegs.size - segIdx)
            val isFirst = segIdx == 0
            val isLast = segIdx + count == allSegs.size
            val pageSegs = allSegs.copyOfRange(segIdx, segIdx + count)
            var pageLen = 0
            for (b in pageSegs) pageLen += b.toInt() and 0xFF
            val pagePayload = packet.copyOfRange(byteOff, byteOff + pageLen)
            var flags = if (isFirst) 0x00 else 0x01
            if (isLast && isEos) flags = flags or 0x04
            val pageGranule = if (isLast) granule else -1L
            writePage(output, OggPage(flags, pageGranule, serial, seq, pageSegs, pagePayload))
            seq++
            segIdx += count
            byteOff += pageLen
        }
        return seq
    }

    private fun readPage(input: InputStream): OggPage? {
        val first = input.read()
        if (first < 0) return null
        return readPageWithFirstByte(input, first)
    }

    private fun readPageWithFirstByte(input: InputStream, firstByte: Int): OggPage? {
        val rest = TagIo.readExact(input, 26) ?: return null
        val hdr = ByteArray(27)
        hdr[0] = firstByte.toByte()
        rest.copyInto(hdr, 1)
        if (hdr[0] != 'O'.code.toByte() || hdr[1] != 'g'.code.toByte() ||
            hdr[2] != 'g'.code.toByte() || hdr[3] != 'S'.code.toByte()
        ) return null
        if (hdr[4] != 0.toByte()) return null
        val headerType = hdr[5].toInt() and 0xFF
        val granule = TagIo.le64(hdr, 6)
        val serial = TagIo.le32(hdr, 14)
        val sequence = TagIo.le32(hdr, 18)
        val segCount = hdr[26].toInt() and 0xFF
        val segments = TagIo.readExact(input, segCount) ?: return null
        var payloadLen = 0
        for (b in segments) payloadLen += b.toInt() and 0xFF
        val payload = TagIo.readExact(input, payloadLen) ?: return null
        return OggPage(headerType, granule, serial, sequence, segments, payload)
    }

    private fun writePage(output: OutputStream, page: OggPage) {
        val raw = ByteArray(27 + page.segments.size + page.payload.size)
        raw[0] = 'O'.code.toByte()
        raw[1] = 'g'.code.toByte()
        raw[2] = 'g'.code.toByte()
        raw[3] = 'S'.code.toByte()
        raw[4] = 0
        raw[5] = page.headerType.toByte()
        TagIo.writeLe64Bytes(raw, 6, page.granule)
        TagIo.writeLe32Bytes(raw, 14, page.serial)
        TagIo.writeLe32Bytes(raw, 18, page.sequence)
        // CRC bytes 22..25 stay zero while computing CRC.
        raw[26] = page.segments.size.toByte()
        page.segments.copyInto(raw, 27)
        page.payload.copyInto(raw, 27 + page.segments.size)
        val crc = oggCrc32(raw)
        TagIo.writeLe32Bytes(raw, 22, crc)
        output.write(raw)
    }

    internal fun oggCrc32(bytes: ByteArray): Int {
        var crc = 0
        for (b in bytes) {
            val idx = ((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF
            crc = (crc shl 8) xor CRC_TABLE[idx]
        }
        return crc
    }

    private fun startsWith(data: ByteArray, prefix: ByteArray): Boolean {
        if (data.size < prefix.size) return false
        for (i in prefix.indices) if (data[i] != prefix[i]) return false
        return true
    }
}
