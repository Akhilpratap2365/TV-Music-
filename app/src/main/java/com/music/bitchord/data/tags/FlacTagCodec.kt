package com.music.bitchord.data.tags

import com.music.bitchord.data.lyrics.WORD_LYRICS_FIELD
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale

/**
 * Pure-Kotlin streaming FLAC `VORBIS_COMMENT` rewriter.
 *
 * Preserves `STREAMINFO`, `PICTURE` artwork, `SEEKTABLE`, `CUESHEET`, ReplayGain, `LYRICS`,
 * multi-valued custom comments, and audio frames verbatim while updating editable fields.
 */
internal object FlacTagCodec : AudioTagCodec {
    override val name: String = "FLAC"

    private const val MAX_FLAC_BLOCK_BYTES = 0xFFFFFF

    private val REPLACED_KEYS = setOf(
        "TITLE", "ARTIST", "ALBUM", "ALBUMARTIST", "ALBUM ARTIST",
        "TRACKNUMBER", "DISCNUMBER", "GENRE", "DATE", "YEAR",
    )

    override fun rewrite(inputFile: File, outputFile: File, tags: EditableTags): Boolean =
        rewriteWithExtras(inputFile, outputFile, tags, ExtraTagPayload())

    fun rewriteWithExtras(
        inputFile: File,
        outputFile: File,
        tags: EditableTags?,
        extras: ExtraTagPayload,
    ): Boolean {
        return BufferedInputStream(FileInputStream(inputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { input ->
            BufferedOutputStream(FileOutputStream(outputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { output ->
                rewriteStreamWithExtras(input, output, tags, extras)
            }
        }
    }

    fun rewriteStream(input: InputStream, output: OutputStream, tags: EditableTags): Boolean =
        rewriteStreamWithExtras(input, output, tags, ExtraTagPayload())

    fun rewriteStreamWithExtras(
        input: InputStream,
        output: OutputStream,
        tags: EditableTags?,
        extras: ExtraTagPayload,
    ): Boolean {
        val magic = TagIo.readExact(input, 4) ?: return false
        if (String(magic, Charsets.ISO_8859_1) != "fLaC") return false

        val blocks = ArrayList<Pair<Int, ByteArray>>()
        var vendor = "ReChord"
        val existingComments = ArrayList<Pair<String, String>>()
        var totalBlockBytes = 0
        val newPicturePayload = extras.coverArt?.takeIf { it.bytes.isNotEmpty() }?.let { cover ->
            val encoded = encodeFlacPicture(cover)
            if (encoded.size <= MAX_FLAC_BLOCK_BYTES) encoded else null
        }
        // Only drop existing PICTURE blocks when explicitly clearing cover or when the new cover fits.
        val replacePicture = (extras.replaceCover && extras.coverArt == null) || newPicturePayload != null

        while (true) {
            val hdr = TagIo.readExact(input, 4) ?: return false
            val isLast = (hdr[0].toInt() and 0x80) != 0
            val type = hdr[0].toInt() and 0x7F
            val len = ((hdr[1].toInt() and 0xFF) shl 16) or
                ((hdr[2].toInt() and 0xFF) shl 8) or
                (hdr[3].toInt() and 0xFF)
            totalBlockBytes += len
            if (len < 0 || totalBlockBytes > TagCodecLimits.MAX_METADATA_BYTES) return false
            val payload = TagIo.readExact(input, len) ?: return false
            when (type) {
                4 -> parseVorbisCommentsPreserving(payload, existingComments)?.let { vendor = it }
                6 -> if (!replacePicture) blocks.add(type to payload)
                else -> blocks.add(type to payload)
            }
            if (isLast) break
        }
        if (blocks.isEmpty() || blocks[0].first != 0) return false

        val updatedComments = mergeVorbisComments(existingComments, tags, extras)
        val vorbisPayload = encodeVorbisComments(vendor, updatedComments)
        if (vorbisPayload.size > MAX_FLAC_BLOCK_BYTES) return false

        // Insert VORBIS_COMMENT right after STREAMINFO (index 1).
        blocks.add(1, 4 to vorbisPayload)

        if (newPicturePayload != null) {
            blocks.add(6 to newPicturePayload)
        }

        output.write(magic)
        for (i in blocks.indices) {
            val (type, payload) = blocks[i]
            val lastBit = if (i == blocks.lastIndex) 0x80 else 0
            val len = payload.size
            output.write(lastBit or (type and 0x7F))
            output.write((len ushr 16) and 0xFF)
            output.write((len ushr 8) and 0xFF)
            output.write(len and 0xFF)
            output.write(payload)
        }
        input.copyTo(output, bufferSize = TagCodecLimits.COPY_BUFFER_BYTES)
        output.flush()
        return true
    }

    internal fun parseVorbisCommentsPreserving(
        data: ByteArray,
        out: MutableList<Pair<String, String>>,
    ): String? {
        if (data.size < 8) return null
        var off = 0
        val vendorLen = TagIo.le32(data, off)
        off += 4
        if (vendorLen < 0 || off + vendorLen + 4 > data.size) return null
        val vendor = String(data, off, vendorLen, Charsets.UTF_8)
        off += vendorLen
        val count = TagIo.le32(data, off)
        off += 4
        if (count < 0) return null
        for (i in 0 until count.coerceAtMost(4096)) {
            if (off + 4 > data.size) break
            val len = TagIo.le32(data, off)
            off += 4
            if (len < 0 || off + len > data.size) break
            val entry = String(data, off, len, Charsets.UTF_8)
            off += len
            val eq = entry.indexOf('=')
            if (eq > 0) {
                val k = entry.substring(0, eq).uppercase(Locale.ROOT)
                val v = entry.substring(eq + 1)
                out.add(k to v)
            }
        }
        return vendor
    }

    internal fun mergeVorbisComments(
        existing: List<Pair<String, String>>,
        tags: EditableTags?,
        extras: ExtraTagPayload = ExtraTagPayload(),
    ): List<Pair<String, String>> {
        val clearYear = tags != null && !extras.preserveBlankTags && tags.year.isBlank()
        val dropPlainLyrics = !extras.plainLyrics.isNullOrBlank()
        val dropWordLyrics = !extras.wordLyrics.isNullOrBlank()
        val wordKey = WORD_LYRICS_FIELD.uppercase(Locale.ROOT)
        val droppedBasicKeys: Set<String> = when {
            tags == null -> emptySet()
            !extras.preserveBlankTags -> REPLACED_KEYS
            else -> buildSet {
                if (tags.title.isNotBlank()) add("TITLE")
                if (tags.artist.isNotBlank()) add("ARTIST")
                if (tags.album.isNotBlank()) add("ALBUM")
                if (tags.albumArtist.isNotBlank()) {
                    add("ALBUMARTIST")
                    add("ALBUM ARTIST")
                }
                if (tags.trackNumber != null) add("TRACKNUMBER")
                if (tags.discNumber != null) add("DISCNUMBER")
                if (tags.genre.isNotBlank()) add("GENRE")
                if (tags.year.isNotBlank()) {
                    add("DATE")
                    add("YEAR")
                }
            }
        }
        val preserved = existing.filterTo(ArrayList(existing.size + 10)) { (k, _) ->
            val upper = k.uppercase(Locale.ROOT)
            val dropBasic = upper in droppedBasicKeys || (clearYear && upper == "ORIGINALDATE")
            val dropLyrics = (dropPlainLyrics && upper == "LYRICS") || (dropWordLyrics && upper == wordKey)
            !dropBasic && !dropLyrics
        }
        fun addIfPresent(key: String, value: String?) {
            val trimmed = value?.trim()
            if (!trimmed.isNullOrEmpty()) preserved.add(key to trimmed)
        }
        if (tags != null) {
            addIfPresent("TITLE", tags.title)
            addIfPresent("ARTIST", tags.artist)
            addIfPresent("ALBUM", tags.album)
            addIfPresent("ALBUMARTIST", tags.albumArtist)
            addIfPresent("TRACKNUMBER", tags.trackNumber?.toString())
            addIfPresent("DISCNUMBER", tags.discNumber?.toString())
            addIfPresent("GENRE", tags.genre)
            addIfPresent("DATE", tags.year)
        }
        if (dropPlainLyrics) preserved.add("LYRICS" to extras.plainLyrics!!)
        if (dropWordLyrics) preserved.add(WORD_LYRICS_FIELD to extras.wordLyrics!!)
        return preserved
    }

    private fun encodeFlacPicture(cover: CoverArtSpec): ByteArray {
        val mime = cover.mimeType.toByteArray(Charsets.US_ASCII)
        val out = ByteArrayOutputStream(32 + mime.size + cover.bytes.size)
        TagIo.writeBe32(out, 3) // Cover (front)
        TagIo.writeBe32(out, mime.size)
        out.write(mime)
        TagIo.writeBe32(out, 0) // description length
        TagIo.writeBe32(out, 0) // width
        TagIo.writeBe32(out, 0) // height
        TagIo.writeBe32(out, 0) // color depth
        TagIo.writeBe32(out, 0) // indexed colors
        TagIo.writeBe32(out, cover.bytes.size)
        out.write(cover.bytes)
        return out.toByteArray()
    }

    internal fun encodeVorbisComments(
        vendor: String,
        comments: List<Pair<String, String>>,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val vendorBytes = vendor.toByteArray(Charsets.UTF_8)
        TagIo.writeLe32(out, vendorBytes.size)
        out.write(vendorBytes)
        TagIo.writeLe32(out, comments.size)
        for ((k, v) in comments) {
            val bytes = "$k=$v".toByteArray(Charsets.UTF_8)
            TagIo.writeLe32(out, bytes.size)
            out.write(bytes)
        }
        return out.toByteArray()
    }
}

internal object TagIo {
    fun readExact(stream: InputStream, count: Int): ByteArray? {
        if (count == 0) return ByteArray(0)
        if (count < 0) return null
        val buf = ByteArray(count)
        var off = 0
        while (off < count) {
            val n = stream.read(buf, off, count - off)
            if (n <= 0) return null
            off += n
        }
        return buf
    }

    fun readUpTo(stream: InputStream, buf: ByteArray): Int {
        var off = 0
        while (off < buf.size) {
            val n = stream.read(buf, off, buf.size - off)
            if (n <= 0) break
            off += n
        }
        return off
    }

    fun copyExact(input: InputStream, output: OutputStream, byteCount: Long): Boolean {
        if (byteCount < 0L) return false
        var remaining = byteCount
        val buf = ByteArray(TagCodecLimits.COPY_BUFFER_BYTES)
        while (remaining > 0L) {
            val want = minOf(buf.size.toLong(), remaining).toInt()
            val n = input.read(buf, 0, want)
            if (n <= 0) return false
            output.write(buf, 0, n)
            remaining -= n
        }
        return true
    }

    fun skipExact(input: InputStream, byteCount: Long): Boolean {
        if (byteCount < 0L) return false
        var remaining = byteCount
        val buf = ByteArray(8192)
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
                continue
            }
            val want = minOf(buf.size.toLong(), remaining).toInt()
            val n = input.read(buf, 0, want)
            if (n <= 0) return false
            remaining -= n
        }
        return true
    }

    fun le32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or
            ((b[o + 3].toInt() and 0xFF) shl 24)

    fun le64(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) {
            v = (v shl 8) or (b[o + i].toLong() and 0xFF)
        }
        return v
    }

    fun be32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or
            ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or
            (b[o + 3].toInt() and 0xFF)

    fun be64(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 0 until 8) {
            v = (v shl 8) or (b[o + i].toLong() and 0xFF)
        }
        return v
    }

    fun writeLe32(out: OutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }

    fun writeLe32Bytes(buf: ByteArray, o: Int, v: Int) {
        buf[o] = (v and 0xFF).toByte()
        buf[o + 1] = ((v ushr 8) and 0xFF).toByte()
        buf[o + 2] = ((v ushr 16) and 0xFF).toByte()
        buf[o + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    fun writeLe64Bytes(buf: ByteArray, o: Int, v: Long) {
        for (i in 0 until 8) {
            buf[o + i] = ((v ushr (8 * i)) and 0xFF).toByte()
        }
    }

    fun writeBe32(out: OutputStream, v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    fun writeBe32Bytes(buf: ByteArray, o: Int, v: Int) {
        buf[o] = ((v ushr 24) and 0xFF).toByte()
        buf[o + 1] = ((v ushr 16) and 0xFF).toByte()
        buf[o + 2] = ((v ushr 8) and 0xFF).toByte()
        buf[o + 3] = (v and 0xFF).toByte()
    }

    fun writeBe64(out: OutputStream, v: Long) {
        for (i in 7 downTo 0) {
            out.write(((v ushr (8 * i)) and 0xFF).toInt())
        }
    }

    fun writeBe64Bytes(buf: ByteArray, o: Int, v: Long) {
        for (i in 0 until 8) {
            buf[o + i] = ((v ushr (8 * (7 - i))) and 0xFF).toByte()
        }
    }
}
