package com.music.bitchord.data.tags

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Pure-Kotlin streaming RIFF WAV (`LIST/INFO` + trailing `id3 `) and IFF AIFF/AIFC
 * (`NAME`/`AUTH` + trailing `ID3 `) tag rewriters.
 *
 * Streams `data` / `SSND` audio chunks verbatim in 64 KB blocks, preserves `APIC` artwork and
 * unknown ID3 frames inside `id3 `/`ID3 `, and honors 2-byte chunk alignment.
 */
internal object WavTagCodec : AudioTagCodec {
    override val name: String = "WAV"

    private const val MAX_RIFF_FILE_BYTES = 0xFFFFFF00L

    override fun rewrite(inputFile: File, outputFile: File, tags: EditableTags): Boolean {
        val fileLen = inputFile.length()
        if (fileLen < 12L || fileLen > MAX_RIFF_FILE_BYTES) return false

        var existingId3: ByteArray? = null
        val preservedInfoSubchunks = ArrayList<Pair<String, ByteArray>>()
        var sawDataChunk = false
        BufferedInputStream(FileInputStream(inputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { input ->
            val hdr = TagIo.readExact(input, 12) ?: return false
            if (String(hdr, 0, 4, Charsets.ISO_8859_1) != "RIFF" ||
                String(hdr, 8, 4, Charsets.ISO_8859_1) != "WAVE"
            ) return false

            val declaredSize = TagIo.le32(hdr, 4).toLong() and 0xFFFFFFFFL
            if (declaredSize < 4L) return false
            val declaredEnd = 8L + declaredSize
            // Fail closed if header size claims less than the actual file (e.g. crashed recorder size=0).
            if (declaredEnd < fileLen - 1L || declaredEnd > fileLen + 1L) return false
            val limit = minOf(fileLen, declaredEnd)

            BufferedOutputStream(FileOutputStream(outputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { output ->
                output.write(hdr)
                var pos = 12L
                var chunkCount = 0
                while (pos + 8L <= limit && ++chunkCount <= 4096) {
                    val ch = TagIo.readExact(input, 8) ?: return false
                    pos += 8L
                    val id = String(ch, 0, 4, Charsets.ISO_8859_1)
                    val size = TagIo.le32(ch, 4).toLong() and 0xFFFFFFFFL
                    val pad = size and 1L
                    if (pos + size > fileLen) return false

                    when {
                        id == "id3 " || id == "ID3 " -> {
                            if (size > TagCodecLimits.MAX_METADATA_BYTES) return false
                            existingId3 = TagIo.readExact(input, size.toInt()) ?: return false
                            if (pad == 1L && pos + size < fileLen) TagIo.skipExact(input, 1L)
                        }
                        id == "LIST" && size >= 4L && size <= TagCodecLimits.MAX_METADATA_BYTES -> {
                            val listType = TagIo.readExact(input, 4) ?: return false
                            val remain = size - 4L
                            if (String(listType, Charsets.ISO_8859_1) == "INFO") {
                                val infoBody = TagIo.readExact(input, remain.toInt()) ?: return false
                                parseUnknownInfoSubchunks(infoBody, preservedInfoSubchunks)
                                if (pad == 1L && pos + size < fileLen) TagIo.skipExact(input, 1L)
                            } else {
                                output.write(ch)
                                output.write(listType)
                                if (!TagIo.copyExact(input, output, remain)) return false
                                if (pad == 1L) {
                                    if (pos + size < fileLen) TagIo.skipExact(input, 1L)
                                    output.write(0)
                                }
                            }
                        }
                        else -> {
                            if (id == "data") sawDataChunk = true
                            output.write(ch)
                            if (!TagIo.copyExact(input, output, size)) return false
                            if (pad == 1L) {
                                if (pos + size < fileLen) TagIo.skipExact(input, 1L)
                                output.write(0)
                            }
                        }
                    }
                    pos += size + pad
                }
                if (!sawDataChunk || pos < limit - 1L) return false

                // Append LIST/INFO for legacy WAV players & DAPs (preserving unknown subchunks like ICMT/ISFT).
                buildListInfoChunk(tags, preservedInfoSubchunks)?.let { output.write(it) }

                // Append full Unicode + artwork-preserving ID3v2 chunk.
                val id3Bytes = Id3TagCodec.rewriteTagBlock(existingId3, tags) ?: return false
                output.write("id3 ".toByteArray(Charsets.ISO_8859_1))
                TagIo.writeLe32(output, id3Bytes.size)
                output.write(id3Bytes)
                if ((id3Bytes.size and 1) != 0) output.write(0)
                output.flush()
            }
        }

        val outLen = outputFile.length()
        if (outLen < 12L || outLen > MAX_RIFF_FILE_BYTES) return false
        RandomAccessFile(outputFile, "rw").use { raf ->
            raf.seek(4L)
            val sz = ByteArray(4)
            TagIo.writeLe32Bytes(sz, 0, (outLen - 8L).toInt())
            raf.write(sz)
        }
        return true
    }

    private val REPLACED_INFO_IDS = setOf("INAM", "IART", "IPRD", "ITRK", "IGNR", "ICRD")

    private fun parseUnknownInfoSubchunks(
        infoBody: ByteArray,
        out: MutableList<Pair<String, ByteArray>>,
    ) {
        var pos = 0
        while (pos + 8 <= infoBody.size) {
            val id = String(infoBody, pos, 4, Charsets.ISO_8859_1)
            val sz = TagIo.le32(infoBody, pos + 4)
            pos += 8
            if (sz < 0 || pos + sz > infoBody.size) break
            if (id !in REPLACED_INFO_IDS) {
                out.add(id to infoBody.copyOfRange(pos, pos + sz))
            }
            pos += sz + (sz and 1)
        }
    }

    private fun buildListInfoChunk(
        tags: EditableTags,
        preserved: List<Pair<String, ByteArray>>,
    ): ByteArray? {
        val body = ByteArrayOutputStream()
        for ((id, raw) in preserved) {
            body.write(id.toByteArray(Charsets.ISO_8859_1))
            TagIo.writeLe32(body, raw.size)
            body.write(raw)
            if ((raw.size and 1) != 0) body.write(0)
        }
        fun addSub(id: String, value: String?) {
            val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return
            val raw = (v + "\u0000").toByteArray(Charsets.UTF_8)
            body.write(id.toByteArray(Charsets.ISO_8859_1))
            TagIo.writeLe32(body, raw.size)
            body.write(raw)
            if ((raw.size and 1) != 0) body.write(0)
        }
        addSub("INAM", tags.title)
        addSub("IART", tags.artist)
        addSub("IPRD", tags.album)
        addSub("ITRK", tags.trackNumber?.toString())
        addSub("IGNR", tags.genre)
        addSub("ICRD", tags.year)
        val items = body.toByteArray()
        if (items.isEmpty()) return null

        val chunk = ByteArrayOutputStream(12 + items.size)
        chunk.write("LIST".toByteArray(Charsets.ISO_8859_1))
        TagIo.writeLe32(chunk, 4 + items.size)
        chunk.write("INFO".toByteArray(Charsets.ISO_8859_1))
        chunk.write(items)
        return chunk.toByteArray()
    }
}

internal object AiffTagCodec : AudioTagCodec {
    override val name: String = "AIFF"

    private const val MAX_IFF_FILE_BYTES = 0xFFFFFF00L

    override fun rewrite(inputFile: File, outputFile: File, tags: EditableTags): Boolean {
        val fileLen = inputFile.length()
        if (fileLen < 12L || fileLen > MAX_IFF_FILE_BYTES) return false

        var existingId3: ByteArray? = null
        var sawSsndChunk = false
        BufferedInputStream(FileInputStream(inputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { input ->
            val hdr = TagIo.readExact(input, 12) ?: return false
            val magic = String(hdr, 0, 4, Charsets.ISO_8859_1)
            val formType = String(hdr, 8, 4, Charsets.ISO_8859_1)
            if (magic != "FORM" || (formType != "AIFF" && formType != "AIFC")) return false

            val declaredSize = TagIo.be32(hdr, 4).toLong() and 0xFFFFFFFFL
            if (declaredSize < 4L) return false
            val declaredEnd = 8L + declaredSize
            if (declaredEnd < fileLen - 1L || declaredEnd > fileLen + 1L) return false
            val limit = minOf(fileLen, declaredEnd)

            BufferedOutputStream(FileOutputStream(outputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { output ->
                output.write(hdr)
                var pos = 12L
                var chunkCount = 0
                while (pos + 8L <= limit && ++chunkCount <= 4096) {
                    val ch = TagIo.readExact(input, 8) ?: return false
                    pos += 8L
                    val id = String(ch, 0, 4, Charsets.ISO_8859_1)
                    val size = TagIo.be32(ch, 4).toLong() and 0xFFFFFFFFL
                    val pad = size and 1L
                    if (pos + size > fileLen) return false

                    when (id) {
                        "ID3 ", "id3 " -> {
                            if (size > TagCodecLimits.MAX_METADATA_BYTES) return false
                            existingId3 = TagIo.readExact(input, size.toInt()) ?: return false
                            if (pad == 1L && pos + size < fileLen) TagIo.skipExact(input, 1L)
                        }
                        "NAME", "AUTH" -> {
                            if (!TagIo.skipExact(input, size)) return false
                            if (pad == 1L && pos + size < fileLen) TagIo.skipExact(input, 1L)
                        }
                        else -> {
                            if (id == "SSND") sawSsndChunk = true
                            output.write(ch)
                            if (!TagIo.copyExact(input, output, size)) return false
                            if (pad == 1L) {
                                if (pos + size < fileLen) TagIo.skipExact(input, 1L)
                                output.write(0)
                            }
                        }
                    }
                    pos += size + pad
                }
                if (!sawSsndChunk || pos < limit - 1L) return false

                fun writeTextChunk(id: String, value: String?) {
                    val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return
                    val raw = v.toByteArray(Charsets.UTF_8)
                    output.write(id.toByteArray(Charsets.ISO_8859_1))
                    TagIo.writeBe32(output, raw.size)
                    output.write(raw)
                    if ((raw.size and 1) != 0) output.write(0)
                }
                writeTextChunk("NAME", tags.title)
                writeTextChunk("AUTH", tags.artist)

                val id3Bytes = Id3TagCodec.rewriteTagBlock(existingId3, tags) ?: return false
                output.write("ID3 ".toByteArray(Charsets.ISO_8859_1))
                TagIo.writeBe32(output, id3Bytes.size)
                output.write(id3Bytes)
                if ((id3Bytes.size and 1) != 0) output.write(0)
                output.flush()
            }
        }

        val outLen = outputFile.length()
        if (outLen < 12L || outLen > MAX_IFF_FILE_BYTES) return false
        RandomAccessFile(outputFile, "rw").use { raf ->
            raf.seek(4L)
            val sz = ByteArray(4)
            TagIo.writeBe32Bytes(sz, 0, (outLen - 8L).toInt())
            raf.write(sz)
        }
        return true
    }
}
