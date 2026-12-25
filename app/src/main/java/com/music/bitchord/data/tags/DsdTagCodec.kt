package com.music.bitchord.data.tags

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Pure-Kotlin streaming DSD tag rewriters:
 * - **DSF** (`.dsf`): rewrites/appends trailing ID3v2 block at `metadataOffset` and patches
 *   64-bit `totalFileSize` & `metadataOffset` in the 28-byte `DSD ` header.
 * - **DFF** (`.dff`, DSDIFF): rewrites/appends trailing `ID3 ` chunk inside `FRM8` and patches
 *   the 64-bit `FRM8` payload size (decoded by both `FastAudioTagReader` and `DsdExtractor`).
 */
internal object DsfTagCodec : AudioTagCodec {
    override val name: String = "DSF"

    override fun rewrite(inputFile: File, outputFile: File, tags: EditableTags): Boolean {
        val fileLen = inputFile.length()
        if (fileLen < 80L) return false

        val dsdHeader = ByteArray(28)
        var existingId3: ByteArray? = null
        val audioEnd: Long

        RandomAccessFile(inputFile, "r").use { raf ->
            raf.readFully(dsdHeader)
            if (String(dsdHeader, 0, 4, Charsets.ISO_8859_1) != "DSD ") return false
            val chunkSize = TagIo.le64(dsdHeader, 4)
            if (chunkSize != 28L) return false
            val metaOffset = TagIo.le64(dsdHeader, 20)
            audioEnd = if (metaOffset in 80L until fileLen) metaOffset else fileLen
            if (metaOffset in 80L until fileLen) {
                val id3Len = fileLen - metaOffset
                if (id3Len > TagCodecLimits.MAX_METADATA_BYTES) return false
                existingId3 = ByteArray(id3Len.toInt())
                raf.seek(metaOffset)
                raf.readFully(existingId3)
            }
        }

        val newId3 = Id3TagCodec.rewriteTagBlock(existingId3, tags) ?: return false
        val newMetaOffset = audioEnd
        val newTotalSize = audioEnd + newId3.size.toLong()
        val patchedHeader = dsdHeader.copyOf()
        TagIo.writeLe64Bytes(patchedHeader, 12, newTotalSize)
        TagIo.writeLe64Bytes(patchedHeader, 20, newMetaOffset)

        BufferedInputStream(FileInputStream(inputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { input ->
            if (!TagIo.skipExact(input, 28L)) return false
            BufferedOutputStream(FileOutputStream(outputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { output ->
                output.write(patchedHeader)
                if (!TagIo.copyExact(input, output, audioEnd - 28L)) return false
                output.write(newId3)
                output.flush()
            }
        }
        return true
    }
}

internal object DffTagCodec : AudioTagCodec {
    override val name: String = "DFF"

    override fun rewrite(inputFile: File, outputFile: File, tags: EditableTags): Boolean {
        val fileLen = inputFile.length()
        if (fileLen < 16L) return false

        var existingId3: ByteArray? = null
        var sawAudioChunk = false
        BufferedInputStream(FileInputStream(inputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { input ->
            val hdr = TagIo.readExact(input, 16) ?: return false
            if (String(hdr, 0, 4, Charsets.ISO_8859_1) != "FRM8" ||
                String(hdr, 12, 4, Charsets.ISO_8859_1) != "DSD "
            ) return false

            val declaredFormSize = TagIo.be64(hdr, 4)
            if (declaredFormSize < 4L) return false
            val declaredEnd = 12L + declaredFormSize
            if (declaredEnd < fileLen - 1L || declaredEnd > fileLen + 1L) return false
            val limit = minOf(fileLen, declaredEnd)

            BufferedOutputStream(FileOutputStream(outputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { output ->
                output.write(hdr)
                var pos = 16L
                var chunkCount = 0
                while (pos + 12L <= limit && ++chunkCount <= 4096) {
                    val ch = TagIo.readExact(input, 12) ?: return false
                    pos += 12L
                    val id = String(ch, 0, 4, Charsets.ISO_8859_1)
                    val size = TagIo.be64(ch, 4)
                    if (size < 0L || pos + size > fileLen) return false
                    val pad = size and 1L

                    if (id == "ID3 " || id == "id3 ") {
                        if (size > TagCodecLimits.MAX_METADATA_BYTES) return false
                        existingId3 = TagIo.readExact(input, size.toInt()) ?: return false
                        if (pad == 1L && pos + size < fileLen) TagIo.skipExact(input, 1L)
                    } else {
                        if (id == "DSD " || id == "DST ") sawAudioChunk = true
                        output.write(ch)
                        if (!TagIo.copyExact(input, output, size)) return false
                        if (pad == 1L) {
                            if (pos + size < fileLen) TagIo.skipExact(input, 1L)
                            output.write(0)
                        }
                    }
                    pos += size + pad
                }
                if (!sawAudioChunk || pos < limit - 1L) return false

                val newId3 = Id3TagCodec.rewriteTagBlock(existingId3, tags) ?: return false
                output.write("ID3 ".toByteArray(Charsets.ISO_8859_1))
                TagIo.writeBe64(output, newId3.size.toLong())
                output.write(newId3)
                if ((newId3.size and 1) != 0) output.write(0)
                output.flush()
            }
        }

        val outLen = outputFile.length()
        if (outLen < 16L) return false
        RandomAccessFile(outputFile, "rw").use { raf ->
            raf.seek(4L)
            val sz = ByteArray(8)
            TagIo.writeBe64Bytes(sz, 0, outLen - 12L)
            raf.write(sz)
        }
        return true
    }
}
