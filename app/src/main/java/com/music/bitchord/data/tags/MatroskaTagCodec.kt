package com.music.bitchord.data.tags

import com.music.bitchord.data.lyrics.WORD_LYRICS_FIELD
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Pure-Kotlin streaming Matroska / WebM (`.webm`, `.mka`) `Tags` rewriter.
 *
 * Preserves `Attachments` (cover art), `LYRICS`, word lyrics, `Cues`, `SeekHead`, and every
 * audio `Cluster` without shifting offsets:
 * - Trailing `Tags` elements at the end of `Segment` are cleanly replaced.
 * - Inline `Tags` elements sitting before `Cluster` are overwritten in-place with an exact-length
 *   Matroska `Void` (`0xEC`) element so zero byte offsets move, and updated `Tags` are appended.
 */
internal object MatroskaTagCodec : AudioTagCodec {
    override val name: String = "Matroska"

    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_TAGS = 0x1254C367L
    private const val ID_TAG = 0x7373L
    private const val ID_TARGETS = 0x63C0L
    private const val ID_SIMPLETAG = 0x67C8L
    private const val ID_TAGNAME = 0x45A3L
    private const val ID_TAGSTRING = 0x4487L
    private const val ID_VOID = 0xECL
    private const val ID_ATTACHMENTS = 0x1941A469L

    private val BYTES_TAGS = byteArrayOf(0x12, 0x54, 0xC3.toByte(), 0x67)
    private val BYTES_TAG = byteArrayOf(0x73, 0x73)
    private val BYTES_TARGETS = byteArrayOf(0x63, 0xC0.toByte())
    private val BYTES_SIMPLETAG = byteArrayOf(0x67, 0xC8.toByte())
    private val BYTES_TAGNAME = byteArrayOf(0x45, 0xA3.toByte())
    private val BYTES_TAGSTRING = byteArrayOf(0x44, 0x87.toByte())
    private val BYTES_ATTACHMENTS = byteArrayOf(0x19, 0x41, 0xA4.toByte(), 0x69)
    private val BYTES_ATTACHEDFILE = byteArrayOf(0x61, 0xA7.toByte())
    private val BYTES_FILENAME = byteArrayOf(0x46, 0x6E)
    private val BYTES_FILEDESCRIPTION = byteArrayOf(0x46, 0x7E)
    private val BYTES_FILEMIMETYPE = byteArrayOf(0x46, 0x60)
    private val BYTES_FILEDATA = byteArrayOf(0x46, 0x5C)
    private val BYTES_FILEUID = byteArrayOf(0x46, 0xAE.toByte())

    private val REPLACED_NAMES = setOf(
        "TITLE", "ARTIST", "ALBUM", "ALBUM_ARTIST", "ALBUMARTIST",
        "PART_NUMBER", "TRACK", "DISCNUMBER", "DISC", "GENRE", "DATE_RELEASED", "DATE", "YEAR",
    )

    private data class Vint(val value: Long, val width: Int, val isUnknown: Boolean = false)
    private data class ElementSpan(val offset: Long, val totalSize: Long, val id: Long)

    override fun rewrite(inputFile: File, outputFile: File, tags: EditableTags): Boolean =
        rewriteWithExtras(inputFile, outputFile, tags, ExtraTagPayload())

    /**
     * Streaming Matroska/WebM rewriter supporting editable tags, lyrics (`LYRICS` + [WORD_LYRICS_FIELD]),
     * and cover art (`Attachments`) without loading audio `Cluster`s into memory.
     */
    fun rewriteWithExtras(
        inputFile: File,
        outputFile: File,
        tags: EditableTags?,
        extras: ExtraTagPayload,
    ): Boolean {
        val fileLen = inputFile.length()
        if (fileLen < 16L) return false

        val existingTags = ArrayList<Pair<String, String>>()
        val spans = ArrayList<ElementSpan>()
        val segmentSizeOffset: Long
        val segmentSize: Vint
        val segmentContentStart: Long

        RandomAccessFile(inputFile, "r").use { raf ->
            val ebmlId = readElementId(raf, fileLen) ?: return false
            if (ebmlId.value != ID_EBML) return false
            val ebmlSize = readVintSize(raf, fileLen) ?: return false
            if (ebmlSize.isUnknown) return false
            val segStart = raf.filePointer + ebmlSize.value
            if (segStart + 5L > fileLen) return false

            raf.seek(segStart)
            val segId = readElementId(raf, fileLen) ?: return false
            if (segId.value != ID_SEGMENT) return false
            segmentSizeOffset = raf.filePointer
            segmentSize = readVintSize(raf, fileLen) ?: return false
            segmentContentStart = raf.filePointer

            val segEnd = if (segmentSize.isUnknown) {
                fileLen
            } else {
                val end = segmentContentStart + segmentSize.value
                if (end != fileLen) return false
                end
            }

            var pos = segmentContentStart
            var count = 0
            while (pos < segEnd && ++count <= 65_536) {
                raf.seek(pos)
                val id = readElementId(raf, segEnd) ?: return false
                val sz = readVintSize(raf, segEnd) ?: return false
                if (sz.isUnknown) {
                    // An unknown-size Cluster runs to EOF; appending sibling Tags after it is
                    // invalid Matroska and unreadable by FastAudioTagReader — fail closed.
                    return false
                }
                val contentPos = raf.filePointer
                val elemEnd = contentPos + sz.value
                if (elemEnd > segEnd) return false
                spans.add(ElementSpan(pos, elemEnd - pos, id.value))
                if (id.value == ID_TAGS && sz.value <= TagCodecLimits.MAX_METADATA_BYTES) {
                    val buf = ByteArray(sz.value.toInt())
                    raf.readFully(buf)
                    parseTagsPayload(buf, existingTags)
                }
                pos = elemEnd
            }
            if (pos != segEnd) return false
        }

        val replaceAttachments = extras.replaceCover || (extras.coverArt != null && extras.coverArt.bytes.isNotEmpty())
        val stripIds = if (replaceAttachments) setOf(ID_TAGS, ID_VOID, ID_ATTACHMENTS) else setOf(ID_TAGS, ID_VOID)
        val voidIds = if (replaceAttachments) setOf(ID_TAGS, ID_ATTACHMENTS) else setOf(ID_TAGS)

        // Strip trailing Tags/Void (and Attachments when replacing cover); void inline occurrences in place.
        var stripCount = 0
        for (i in spans.lastIndex downTo 0) {
            if (spans[i].id in stripIds) stripCount++ else break
        }
        val keptSpans = spans.subList(0, spans.size - stripCount)
        val copyEnd = if (keptSpans.isEmpty()) segmentContentStart else keptSpans.last().let { it.offset + it.totalSize }
        val inlineVoidRanges = keptSpans.filter { it.id in voidIds }

        val newTagsElem = buildTagsElement(existingTags, tags, extras)
        val newAttachElem = extras.coverArt?.takeIf { it.bytes.isNotEmpty() }?.let { buildCoverAttachment(it) }
        val appendedBytes = (newTagsElem?.size ?: 0).toLong() + (newAttachElem?.size ?: 0).toLong()
        val newSegmentSize = (copyEnd - segmentContentStart) + appendedBytes
        if (!segmentSize.isUnknown) {
            val maxForWidth = (1L shl (7 * segmentSize.width)) - 2L
            if (newSegmentSize > maxForWidth) return false
        }

        BufferedInputStream(FileInputStream(inputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { input ->
            BufferedOutputStream(FileOutputStream(outputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { output ->
                var cursor = 0L
                for (span in inlineVoidRanges) {
                    val gap = span.offset - cursor
                    if (gap > 0L && !TagIo.copyExact(input, output, gap)) return false
                    if (!TagIo.skipExact(input, span.totalSize)) return false
                    val voidBytes = buildExactVoidElement(span.totalSize) ?: return false
                    output.write(voidBytes)
                    cursor = span.offset + span.totalSize
                }
                val remain = copyEnd - cursor
                if (remain > 0L && !TagIo.copyExact(input, output, remain)) return false
                if (newTagsElem != null) output.write(newTagsElem)
                if (newAttachElem != null) output.write(newAttachElem)
                output.flush()
            }
        }

        if (!segmentSize.isUnknown) {
            RandomAccessFile(outputFile, "rw").use { raf ->
                raf.seek(segmentSizeOffset)
                val vintBytes = ByteArray(segmentSize.width)
                writeVint(vintBytes, 0, newSegmentSize, segmentSize.width)
                raf.write(vintBytes)
            }
        }
        return true
    }

    private fun buildExactVoidElement(totalBytes: Long): ByteArray? {
        if (totalBytes < 2L || totalBytes > TagCodecLimits.MAX_METADATA_BYTES) return null
        // 1 byte ID (0xEC) + W bytes VINT size + payload = totalBytes.
        for (w in 1..8) {
            val payloadLen = totalBytes - 1L - w.toLong()
            if (payloadLen < 0L) return null
            val maxForW = (1L shl (7 * w)) - 2L
            if (payloadLen <= maxForW) {
                val out = ByteArray(totalBytes.toInt())
                out[0] = 0xEC.toByte()
                writeVint(out, 1, payloadLen, w)
                return out
            }
        }
        return null
    }

    private fun parseTagsPayload(buf: ByteArray, out: MutableList<Pair<String, String>>) {
        var pos = 0
        while (pos < buf.size) {
            val (id, idW) = readMemElementId(buf, pos) ?: break
            pos += idW
            val (sz, szW) = readMemVintSize(buf, pos) ?: break
            pos += szW
            if (sz < 0L || pos + sz > buf.size) break
            val end = pos + sz.toInt()
            if (id == ID_TAG) {
                parseTagChildren(buf, pos, end, out)
            }
            pos = end
        }
    }

    private fun parseTagChildren(buf: ByteArray, start: Int, end: Int, out: MutableList<Pair<String, String>>) {
        var pos = start
        while (pos < end) {
            val (id, idW) = readMemElementId(buf, pos) ?: break
            pos += idW
            val (sz, szW) = readMemVintSize(buf, pos) ?: break
            pos += szW
            if (sz < 0L || pos + sz > end) break
            val elemEnd = pos + sz.toInt()
            if (id == ID_SIMPLETAG) {
                parseSimpleTag(buf, pos, elemEnd)?.let(out::add)
            }
            pos = elemEnd
        }
    }

    private fun parseSimpleTag(buf: ByteArray, start: Int, end: Int): Pair<String, String>? {
        var pos = start
        var name: String? = null
        var value: String? = null
        while (pos < end) {
            val (id, idW) = readMemElementId(buf, pos) ?: break
            pos += idW
            val (sz, szW) = readMemVintSize(buf, pos) ?: break
            pos += szW
            if (sz < 0L || pos + sz > end) break
            val elemEnd = pos + sz.toInt()
            when (id) {
                ID_TAGNAME -> name = String(buf, pos, sz.toInt(), Charsets.UTF_8)
                ID_TAGSTRING -> value = String(buf, pos, sz.toInt(), Charsets.UTF_8)
            }
            pos = elemEnd
        }
        return if (!name.isNullOrBlank() && value != null) name to value else null
    }

    private fun buildTagsElement(
        existing: List<Pair<String, String>>,
        tags: EditableTags?,
        extras: ExtraTagPayload,
    ): ByteArray? {
        val dropped = HashSet<String>()
        if (tags != null) {
            if (!extras.preserveBlankTags) {
                dropped.addAll(REPLACED_NAMES)
            } else {
                if (tags.title.isNotBlank()) dropped.add("TITLE")
                if (tags.artist.isNotBlank()) dropped.add("ARTIST")
                if (tags.album.isNotBlank()) dropped.add("ALBUM")
                if (tags.albumArtist.isNotBlank()) {
                    dropped.add("ALBUM_ARTIST")
                    dropped.add("ALBUMARTIST")
                }
                if (tags.trackNumber != null) {
                    dropped.add("PART_NUMBER")
                    dropped.add("TRACK")
                }
                if (tags.discNumber != null) {
                    dropped.add("DISCNUMBER")
                    dropped.add("DISC")
                }
                if (tags.genre.isNotBlank()) dropped.add("GENRE")
                if (tags.year.isNotBlank()) {
                    dropped.add("DATE_RELEASED")
                    dropped.add("DATE")
                    dropped.add("YEAR")
                }
            }
        }
        if (!extras.plainLyrics.isNullOrBlank()) dropped.add("LYRICS")
        if (!extras.wordLyrics.isNullOrBlank()) dropped.add(WORD_LYRICS_FIELD.uppercase(Locale.ROOT))

        val simpleElems = ArrayList<ByteArray>()
        for ((k, v) in existing) {
            if (k.uppercase(Locale.ROOT) !in dropped) {
                simpleElems.add(simpleTag(k, v))
            }
        }
        fun add(name: String, value: String?) {
            val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return
            simpleElems.add(simpleTag(name, v))
        }
        if (tags != null) {
            add("TITLE", tags.title)
            add("ARTIST", tags.artist)
            add("ALBUM", tags.album)
            add("ALBUM_ARTIST", tags.albumArtist)
            add("PART_NUMBER", tags.trackNumber?.toString())
            add("DISCNUMBER", tags.discNumber?.toString())
            add("GENRE", tags.genre)
            add("DATE_RELEASED", tags.year)
        }
        if (!extras.plainLyrics.isNullOrBlank()) simpleElems.add(simpleTag("LYRICS", extras.plainLyrics))
        if (!extras.wordLyrics.isNullOrBlank()) simpleElems.add(simpleTag(WORD_LYRICS_FIELD, extras.wordLyrics))
        if (simpleElems.isEmpty()) return null

        val payload = ByteArrayOutputStream()
        payload.write(elem(BYTES_TARGETS, ByteArray(0)))
        for (s in simpleElems) payload.write(s)
        return elem(BYTES_TAGS, elem(BYTES_TAG, payload.toByteArray()))
    }

    private fun buildCoverAttachment(cover: CoverArtSpec): ByteArray {
        val fileName = if (cover.isPng) "cover.png" else "cover.jpg"
        val nameElem = elem(BYTES_FILENAME, fileName.toByteArray(Charsets.UTF_8))
        val descElem = elem(BYTES_FILEDESCRIPTION, "Cover (front)".toByteArray(Charsets.UTF_8))
        val mimeElem = elem(BYTES_FILEMIMETYPE, cover.mimeType.toByteArray(Charsets.US_ASCII))
        val uidElem = elem(BYTES_FILEUID, byteArrayOf(0, 0, 0, 0, 0, 0, 0, 1))
        val dataElem = elem(BYTES_FILEDATA, cover.bytes)
        val attached = elem(BYTES_ATTACHEDFILE, nameElem + descElem + mimeElem + uidElem + dataElem)
        return elem(BYTES_ATTACHMENTS, attached)
    }

    private fun simpleTag(name: String, value: String): ByteArray {
        val nameElem = elem(BYTES_TAGNAME, name.toByteArray(Charsets.UTF_8))
        val valElem = elem(BYTES_TAGSTRING, value.toByteArray(Charsets.UTF_8))
        return elem(BYTES_SIMPLETAG, nameElem + valElem)
    }

    private fun elem(id: ByteArray, payload: ByteArray): ByteArray =
        id + encodeVint(payload.size.toLong()) + payload

    private fun readElementId(raf: RandomAccessFile, limit: Long): Vint? {
        if (raf.filePointer >= limit) return null
        val first = raf.read()
        if (first < 0) return null
        var width = 1
        var mask = 0x80
        while (mask != 0 && (first and mask) == 0) {
            mask = mask shr 1
            width++
        }
        if (mask == 0 || width > 4 || raf.filePointer + (width - 1) > limit) return null
        var value = first.toLong()
        for (i in 1 until width) {
            val b = raf.read()
            if (b < 0) return null
            value = (value shl 8) or (b.toLong() and 0xFF)
        }
        return Vint(value, width)
    }

    private fun readVintSize(raf: RandomAccessFile, limit: Long): Vint? {
        if (raf.filePointer >= limit) return null
        val first = raf.read()
        if (first < 0) return null
        var width = 1
        var mask = 0x80
        while (mask != 0 && (first and mask) == 0) {
            mask = mask shr 1
            width++
        }
        if (mask == 0 || width > 8 || raf.filePointer + (width - 1) > limit) return null
        var value = (first and (mask - 1)).toLong()
        for (i in 1 until width) {
            val b = raf.read()
            if (b < 0) return null
            value = (value shl 8) or (b.toLong() and 0xFF)
        }
        val maxVal = (1L shl (7 * width)) - 1L
        return Vint(value, width, value == maxVal)
    }

    private fun readMemElementId(buf: ByteArray, off: Int): Pair<Long, Int>? {
        if (off >= buf.size) return null
        val first = buf[off].toInt() and 0xFF
        var width = 1
        var mask = 0x80
        while (mask != 0 && (first and mask) == 0) {
            mask = mask shr 1
            width++
        }
        if (mask == 0 || width > 4 || off + width > buf.size) return null
        var value = first.toLong()
        for (i in 1 until width) value = (value shl 8) or (buf[off + i].toLong() and 0xFF)
        return value to width
    }

    private fun readMemVintSize(buf: ByteArray, off: Int): Pair<Long, Int>? {
        if (off >= buf.size) return null
        val first = buf[off].toInt() and 0xFF
        var width = 1
        var mask = 0x80
        while (mask != 0 && (first and mask) == 0) {
            mask = mask shr 1
            width++
        }
        if (mask == 0 || width > 8 || off + width > buf.size) return null
        var value = (first and (mask - 1)).toLong()
        for (i in 1 until width) value = (value shl 8) or (buf[off + i].toLong() and 0xFF)
        val maxVal = (1L shl (7 * width)) - 1L
        return (if (value == maxVal) -1L else value) to width
    }

    private fun encodeVint(value: Long): ByteArray {
        var width = 1
        while (width < 8 && value > (1L shl (7 * width)) - 2L) width++
        return ByteArray(width).also { writeVint(it, 0, value, width) }
    }

    private fun writeVint(buf: ByteArray, offset: Int, value: Long, width: Int) {
        var v = value
        for (i in width - 1 downTo 0) {
            buf[offset + i] = (v and 0xFF).toByte()
            v = v ushr 8
        }
        buf[offset] = (buf[offset].toInt() or (0x80 shr (width - 1))).toByte()
    }
}
