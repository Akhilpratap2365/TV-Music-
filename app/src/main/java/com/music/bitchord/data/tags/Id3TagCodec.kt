package com.music.bitchord.data.tags

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Pure-Kotlin streaming ID3v2.3 / ID3v2.4 tag engine shared by MP3, raw ADTS AAC,
 * WAV (`id3 `), AIFF (`ID3 `), DSF, and DFF (`ID3 `).
 *
 * Key safety guarantees:
 * - Preserves ID3v2.4 files as ID3v2.4 (UTF-8 + syncsafe frame sizes) so existing v2.4 frames
 *   are never corrupted by being copied into a v2.3 header; skips trailing 10-byte `3DI` footers.
 * - Preserves ID3v2.3 files as ID3v2.3 (UTF-16 w/ BOM + big-endian frame sizes).
 * - Upgrades legacy ID3v2.2 preserved frames (`PIC` -> `APIC`, `ULT` -> `USLT`, `COM` -> `COMM`,
 *   `TXX` -> `TXXX`) so embedded cover art and lyrics survive edits.
 * - Fails closed on rare tag-level unsynchronized ID3v2 headers (`flags & 0x80`).
 */
internal object Id3TagCodec : AudioTagCodec {
    override val name: String = "ID3v2"

    private val REPLACED_FRAMES = setOf(
        "TIT2", "TPE1", "TALB", "TPE2", "TRCK", "TPOS", "TCON", "TYER", "TDRC",
    )
    private val FALLBACK_YEAR_FRAMES = setOf("TDOR", "TORY")
    private val V22_UPGRADE_MAP = mapOf(
        "ULT" to "USLT",
        "COM" to "COMM",
        "TXX" to "TXXX",
        "TPB" to "TPUB",
        "TCM" to "TCOM",
        "TCR" to "TCOP",
        "TEN" to "TENC",
        "TSS" to "TSSE",
        "WXX" to "WXXX",
    )

    private data class PreservedFrame(
        val id: String,
        val flags: ByteArray,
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
        val prefix = ByteArray(10)
        val firstRead = TagIo.readUpTo(input, prefix)
        var pendingPrefix: ByteArray? = null
        val preserved = ArrayList<PreservedFrame>()
        var targetMajor = 3

        if (firstRead == 10 && prefix[0] == 'I'.code.toByte() && prefix[1] == 'D'.code.toByte() && prefix[2] == '3'.code.toByte()) {
            val parsed = parseExistingTagBody(prefix, input, tags.year.isBlank(), preserved) ?: return false
            targetMajor = parsed
        } else if (firstRead > 0) {
            pendingPrefix = prefix.copyOf(firstRead)
        }

        val tagBlock = buildId3TagBytes(targetMajor, tags, preserved)
        output.write(tagBlock)
        if (pendingPrefix != null) output.write(pendingPrefix)
        input.copyTo(output, bufferSize = TagCodecLimits.COPY_BUFFER_BYTES)
        output.flush()
        return true
    }

    /**
     * Rewrites a standalone ID3v2 block (used for WAV `id3 `, AIFF `ID3 `, DSF trailing tag,
     * and DFF `ID3 ` chunk) while preserving existing `APIC` artwork and unknown frames.
     * Returns `null` if an existing tag is corrupt or uses unsupported tag-level unsync.
     */
    fun rewriteTagBlock(existingTag: ByteArray?, tags: EditableTags): ByteArray? {
        val preserved = ArrayList<PreservedFrame>()
        var targetMajor = 3
        if (existingTag != null && existingTag.size >= 10 &&
            existingTag[0] == 'I'.code.toByte() && existingTag[1] == 'D'.code.toByte() && existingTag[2] == '3'.code.toByte()
        ) {
            val stream = ByteArrayInputStream(existingTag)
            val prefix = TagIo.readExact(stream, 10) ?: return null
            targetMajor = parseExistingTagBody(prefix, stream, tags.year.isBlank(), preserved) ?: return null
        }
        return buildId3TagBytes(targetMajor, tags, preserved)
    }

    private fun parseExistingTagBody(
        prefix: ByteArray,
        input: InputStream,
        clearYear: Boolean,
        outPreserved: MutableList<PreservedFrame>,
    ): Int? {
        val major = prefix[3].toInt() and 0xFF
        val flags = prefix[5].toInt() and 0xFF
        if ((flags and 0x80) != 0) return null
        if (major !in 2..4) return null

        val tagSize = syncsafeToInt(prefix, 6)
        if (tagSize < 0 || tagSize > TagCodecLimits.MAX_METADATA_BYTES) return null
        val tagBody = TagIo.readExact(input, tagSize) ?: return null

        if (major == 2) {
            parseV22Frames(tagBody, outPreserved)
            return 3
        }

        var pos = 0
        if ((flags and 0x40) != 0 && tagBody.size >= 4) {
            pos = if (major == 4) {
                syncsafeToInt(tagBody, 0)
            } else {
                4 + TagIo.be32(tagBody, 0)
            }
            if (pos < 0 || pos > tagBody.size) return null
        }

        while (pos + 10 <= tagBody.size) {
            if (tagBody[pos] == 0.toByte()) break
            val id = String(tagBody, pos, 4, Charsets.ISO_8859_1)
            val frameSize = if (major == 4) {
                syncsafeToInt(tagBody, pos + 4)
            } else {
                TagIo.be32(tagBody, pos + 4)
            }
            val frameFlags = byteArrayOf(tagBody[pos + 8], tagBody[pos + 9])
            pos += 10
            if (frameSize < 0 || pos + frameSize > tagBody.size) break
            if (frameSize == 0) continue
            if (id !in REPLACED_FRAMES && !(clearYear && id in FALLBACK_YEAR_FRAMES)) {
                outPreserved.add(PreservedFrame(id, frameFlags, tagBody.copyOfRange(pos, pos + frameSize)))
            }
            pos += frameSize
        }

        // Skip trailing 10-byte ID3v2.4 `3DI` footer so it never leaks into MPEG/ADTS audio.
        if (major == 4 && (flags and 0x10) != 0) {
            TagIo.readExact(input, 10) ?: return null
        }

        return major
    }

    private fun parseV22Frames(tagBody: ByteArray, outPreserved: MutableList<PreservedFrame>) {
        var pos = 0
        while (pos + 6 <= tagBody.size) {
            if (tagBody[pos] == 0.toByte()) break
            val id = String(tagBody, pos, 3, Charsets.ISO_8859_1)
            val frameSize = ((tagBody[pos + 3].toInt() and 0xFF) shl 16) or
                ((tagBody[pos + 4].toInt() and 0xFF) shl 8) or
                (tagBody[pos + 5].toInt() and 0xFF)
            pos += 6
            if (frameSize <= 0 || pos + frameSize > tagBody.size) break
            val payload = tagBody.copyOfRange(pos, pos + frameSize)
            pos += frameSize

            if (id == "PIC" && payload.size >= 6) {
                upgradeV22PicToApic(payload)?.let { apic ->
                    outPreserved.add(PreservedFrame("APIC", byteArrayOf(0, 0), apic))
                }
            } else {
                V22_UPGRADE_MAP[id]?.let { upgraded ->
                    outPreserved.add(PreservedFrame(upgraded, byteArrayOf(0, 0), payload))
                }
            }
        }
    }

    private fun upgradeV22PicToApic(pic: ByteArray): ByteArray? {
        val encoding = pic[0].toInt() and 0xFF
        val fmt = String(pic, 1, 3, Charsets.ISO_8859_1).uppercase()
        val mime = when (fmt) {
            "JPG", "JPE" -> "image/jpeg"
            "PNG" -> "image/png"
            else -> "image/jpeg"
        }.toByteArray(Charsets.ISO_8859_1)
        val out = ByteArrayOutputStream(pic.size + mime.size + 2)
        out.write(encoding)
        out.write(mime)
        out.write(0)
        // Copy picture type + description + image bytes from index 4 onward.
        out.write(pic, 4, pic.size - 4)
        return out.toByteArray()
    }

    private fun buildId3TagBytes(
        targetMajor: Int,
        tags: EditableTags,
        preserved: List<PreservedFrame>,
    ): ByteArray {
        val framesOut = ByteArrayOutputStream()
        fun writeFrame(id: String, frameFlags: ByteArray, payload: ByteArray) {
            framesOut.write(id.toByteArray(Charsets.ISO_8859_1))
            val sz = payload.size
            if (targetMajor == 4) {
                framesOut.write((sz ushr 21) and 0x7F)
                framesOut.write((sz ushr 14) and 0x7F)
                framesOut.write((sz ushr 7) and 0x7F)
                framesOut.write(sz and 0x7F)
            } else {
                TagIo.writeBe32(framesOut, sz)
            }
            framesOut.write(frameFlags)
            framesOut.write(payload)
        }

        fun writeTextFrame(id: String, value: String?) {
            val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return
            val payload = if (targetMajor == 4) {
                val encoded = v.toByteArray(Charsets.UTF_8)
                ByteArray(1 + encoded.size).also {
                    it[0] = 3 // UTF-8 (ID3v2.4)
                    System.arraycopy(encoded, 0, it, 1, encoded.size)
                }
            } else {
                val encoded = v.toByteArray(Charsets.UTF_16)
                ByteArray(1 + encoded.size).also {
                    it[0] = 1 // UTF-16 w/ BOM (ID3v2.3)
                    System.arraycopy(encoded, 0, it, 1, encoded.size)
                }
            }
            writeFrame(id, byteArrayOf(0, 0), payload)
        }

        writeTextFrame("TIT2", tags.title)
        writeTextFrame("TPE1", tags.artist)
        writeTextFrame("TALB", tags.album)
        writeTextFrame("TPE2", tags.albumArtist)
        writeTextFrame("TRCK", tags.trackNumber?.toString())
        writeTextFrame("TPOS", tags.discNumber?.toString())
        writeTextFrame("TCON", tags.genre)
        writeTextFrame(if (targetMajor == 4) "TDRC" else "TYER", tags.year)

        for (frame in preserved) {
            writeFrame(frame.id, frame.flags, frame.payload)
        }

        val bodyBytes = framesOut.toByteArray()
        val sz = bodyBytes.size
        val out = ByteArray(10 + sz)
        out[0] = 'I'.code.toByte()
        out[1] = 'D'.code.toByte()
        out[2] = '3'.code.toByte()
        out[3] = targetMajor.toByte()
        out[4] = 0
        out[5] = 0
        out[6] = ((sz ushr 21) and 0x7F).toByte()
        out[7] = ((sz ushr 14) and 0x7F).toByte()
        out[8] = ((sz ushr 7) and 0x7F).toByte()
        out[9] = (sz and 0x7F).toByte()
        System.arraycopy(bodyBytes, 0, out, 10, sz)
        return out
    }

    private fun syncsafeToInt(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0x7F) shl 21) or
            ((b[o + 1].toInt() and 0x7F) shl 14) or
            ((b[o + 2].toInt() and 0x7F) shl 7) or
            (b[o + 3].toInt() and 0x7F)
}
