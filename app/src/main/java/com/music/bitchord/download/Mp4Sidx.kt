package com.music.bitchord.download

import com.music.bitchord.data.tags.TagCodecLimits
import com.music.bitchord.download.Mp4Boxes.boxes
import com.music.bitchord.download.Mp4Boxes.child
import com.music.bitchord.download.Mp4Boxes.readU32
import com.music.bitchord.download.Mp4Boxes.readU64
import com.music.bitchord.download.Mp4Boxes.writeU32
import com.music.bitchord.download.Mp4Boxes.writeU64
import java.io.File
import java.io.RandomAccessFile

/**
 * Gives a fragmented MP4 the segment index its player needs in order to seek.
 *
 * A fragmented MP4 — `moov` with no samples in it, then a run of `moof`+`mdat`
 * pairs — says nothing about where in time each fragment sits. The only thing
 * that does is a `sidx` box, and a stream that was cut up for adaptive delivery
 * (which is where a Dolby Atmos or ALAC download comes from) usually carries it
 * on the manifest side instead. Saved as a file, the index is simply gone.
 * Media3's `FragmentedMp4Extractor` then reports the file as unseekable: it
 * plays from the start perfectly, and every seek — the scrubber, a tap on a
 * lyric line — is ignored and playback carries on where it was.
 *
 * Rebuilding the index is cheap because the fragments describe themselves. Each
 * `moof` states its sample durations and the first one its decode time, so the
 * `sidx` is a sum over boxes already in the file. It is inserted directly after
 * `moov`; nothing in a fragmented file addresses itself by absolute offset
 * (`trun` data offsets are relative to their own `moof`), so nothing shifts.
 *
 * Anything unfamiliar — not fragmented, already indexed, more than one track,
 * a box that doesn't fit — returns the input array itself, the same "nothing
 * safe to do" signal [Mp4Tagger] uses.
 */
object Mp4Sidx {

    private class Fragment(val offset: Long, var end: Long, val ticks: Long, val decodeTime: Long?)

    fun ensure(bytes: ByteArray): ByteArray = runCatching { index(bytes) }.getOrNull() ?: bytes

    /**
     * Streaming variant of [ensure]: builds only the `sidx` box bytes to insert directly after
     * `moov` by seeking past every `mdat` and reading only `moof` headers from [file].
     *
     * Returns `null` when the file is not a single-track fragmented MP4 or already carries `sidx`.
     */
    fun buildSidxForFile(file: File, moovBytes: ByteArray, moovEndOffset: Long): ByteArray? = runCatching {
        val fileLen = file.length()
        if (moovBytes.size < 8 || moovEndOffset <= 0L || moovEndOffset >= fileLen) return@runCatching null

        val moov = boxes(moovBytes, 0, moovBytes.size).firstOrNull { it.type == "moov" }
            ?: return@runCatching null
        val moovChildren = boxes(moovBytes, moov.content, moov.end)
        val mvex = moovChildren.firstOrNull { it.type == "mvex" } ?: return@runCatching null
        val traks = moovChildren.filter { it.type == "trak" }
        if (traks.size != 1) return@runCatching null
        val mdhd = child(moovBytes, child(moovBytes, traks.first(), "mdia") ?: return@runCatching null, "mdhd")
            ?: return@runCatching null
        val timescale = readU32(moovBytes, mdhd.content + if (moovBytes[mdhd.content].toInt() == 1) 20 else 12)
        if (timescale <= 0L) return@runCatching null
        val tkhd = child(moovBytes, traks.first(), "tkhd") ?: return@runCatching null
        val trackId = readU32(moovBytes, tkhd.content + if (moovBytes[tkhd.content].toInt() == 1) 20 else 12)
        val trex = boxes(moovBytes, mvex.content, mvex.end)
            .firstOrNull { it.type == "trex" && readU32(moovBytes, it.content + 4) == trackId }
        val trexDuration = trex?.let { readU32(moovBytes, it.content + 12) } ?: 0L
        val trexSize = trex?.let { readU32(moovBytes, it.content + 16) } ?: 0L

        val fragments = ArrayList<Fragment>()
        RandomAccessFile(file, "r").use { raf ->
            var pos = 0L
            val hdr = ByteArray(16)
            var boxCount = 0
            while (pos + 8L <= fileLen && ++boxCount <= 65_536) {
                raf.seek(pos)
                raf.readFully(hdr, 0, 8)
                val size32 = readU32(hdr, 0)
                val type = String(hdr, 4, 4, Charsets.ISO_8859_1)
                var headerLen = 8
                var size = size32
                if (size32 == 1L) {
                    if (pos + 16L > fileLen) return@runCatching null
                    raf.readFully(hdr, 8, 8)
                    size = readU64(hdr, 8)
                    headerLen = 16
                } else if (size32 == 0L) {
                    size = fileLen - pos
                }
                if (size < headerLen || pos + size > fileLen) return@runCatching null
                if (type == "sidx") return@runCatching null
                if (type == "moof") {
                    if (pos < moovEndOffset) return@runCatching null
                    if (size > TagCodecLimits.MAX_METADATA_BYTES) return@runCatching null
                    val moofBuf = ByteArray(size.toInt())
                    raf.seek(pos)
                    raf.readFully(moofBuf)
                    val moofBox = boxes(moofBuf, 0, moofBuf.size).firstOrNull { it.type == "moof" }
                        ?: return@runCatching null
                    val ticks = Mp4Boxes.fragmentDuration(moofBuf, moofBox, trackId, trexDuration, trexSize)
                        ?: return@runCatching null
                    fragments += Fragment(pos, pos + size, ticks, decodeTime(moofBuf, moofBox))
                }
                pos += size
            }
            if (pos != fileLen) return@runCatching null
        }
        if (fragments.isEmpty() || fragments.size > 65_535) return@runCatching null
        fragments.forEachIndexed { i, f ->
            f.end = fragments.getOrNull(i + 1)?.offset ?: fileLen
        }
        if (fragments.any { it.ticks <= 0L || it.end - it.offset <= 0L || it.end - it.offset > 0x7FFFFFFFL }) {
            return@runCatching null
        }
        encodeSidxBox(trackId, timescale, fragments, moovEndOffset)
    }.getOrNull()

    private fun encodeSidxBox(
        trackId: Long,
        timescale: Long,
        fragments: List<Fragment>,
        moovEnd: Long,
    ): ByteArray {
        val sidxSize = 40 + 12 * fragments.size
        val firstOffset = fragments.first().offset - moovEnd
        val out = ByteArray(sidxSize)
        writeU32(out, 0, sidxSize.toLong())
        "sidx".forEachIndexed { i, c -> out[4 + i] = c.code.toByte() }
        out[8] = 1 // version 1: 64-bit times and offset
        writeU32(out, 12, trackId)
        writeU32(out, 16, timescale)
        writeU64(out, 20, fragments.first().decodeTime ?: 0L)
        writeU64(out, 28, firstOffset)
        out[38] = (fragments.size shr 8).toByte()
        out[39] = fragments.size.toByte()
        fragments.forEachIndexed { i, f ->
            val at = 40 + 12 * i
            writeU32(out, at, f.end - f.offset)
            writeU32(out, at + 4, f.ticks)
            // starts_with_SAP, SAP type 1: every audio frame is a sync sample.
            writeU32(out, at + 8, 0x90000000L)
        }
        return out
    }

    private fun index(bytes: ByteArray): ByteArray? {
        val top = boxes(bytes)
        if (top.any { it.type == "sidx" }) return null
        val moov = top.firstOrNull { it.type == "moov" } ?: return null
        val moofs = top.filter { it.type == "moof" }
        if (moofs.isEmpty() || moofs.size > 65_535 || moofs.first().offset < moov.end) return null

        val moovChildren = boxes(bytes, moov.content, moov.end)
        val mvex = moovChildren.firstOrNull { it.type == "mvex" } ?: return null
        val traks = moovChildren.filter { it.type == "trak" }
        if (traks.size != 1) return null
        val mdhd = child(bytes, child(bytes, traks.first(), "mdia") ?: return null, "mdhd") ?: return null
        val timescale = readU32(bytes, mdhd.content + if (bytes[mdhd.content].toInt() == 1) 20 else 12)
        if (timescale <= 0) return null
        val tkhd = child(bytes, traks.first(), "tkhd") ?: return null
        val trackId = readU32(bytes, tkhd.content + if (bytes[tkhd.content].toInt() == 1) 20 else 12)
        val trex = boxes(bytes, mvex.content, mvex.end)
            .firstOrNull { it.type == "trex" && readU32(bytes, it.content + 4) == trackId }
        val trexDuration = trex?.let { readU32(bytes, it.content + 12) } ?: 0L
        val trexSize = trex?.let { readU32(bytes, it.content + 16) } ?: 0L

        val fragments = moofs.map { moof ->
            val samples = Mp4Boxes.samples(bytes, moof, trackId, trexDuration, trexSize) ?: return null
            Fragment(moof.offset.toLong(), moof.end.toLong(), samples.sumOf { it.duration }, decodeTime(bytes, moof))
        }
        // A fragment runs until the next one starts, so whatever sits between a
        // moof and the following one — its mdat, a `free` — is counted into it,
        // and the last one runs to the end of the file.
        fragments.forEachIndexed { i, f ->
            f.end = fragments.getOrNull(i + 1)?.offset ?: bytes.size.toLong()
        }
        if (fragments.any { it.ticks <= 0 || it.end - it.offset <= 0 }) return null

        val out = encodeSidxBox(trackId, timescale, fragments, moov.end.toLong())

        return bytes.copyOf(moov.end) + out + bytes.copyOfRange(moov.end, bytes.size)
    }

    private fun decodeTime(bytes: ByteArray, moof: Mp4Boxes.Box): Long? {
        val traf = child(bytes, moof, "traf") ?: return null
        val tfdt = child(bytes, traf, "tfdt") ?: return null
        return if (bytes[tfdt.content].toInt() == 1) readU64(bytes, tfdt.content + 4) else readU32(bytes, tfdt.content + 4)
    }
}
