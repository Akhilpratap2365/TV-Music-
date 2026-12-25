package com.music.bitchord.data.tags

import com.music.bitchord.data.lyrics.WORD_LYRICS_FIELD
import com.music.bitchord.download.Mp4Sidx
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Pure-Kotlin streaming `moov`-only MP4/M4A/ALAC/M4B tag rewriter.
 *
 * Unlike loading the whole file into memory (which OOMs on 100+ MB Hi-Res ALAC tracks),
 * this reads only the `moov` box into memory, updates `udta/meta/ilst` while preserving
 * `covr`, `©lyr`, `----` freeform atoms, and `trkn`/`disk` totals, patches `stco`/`co64`
 * offsets strictly for chunks located after `moov`, and streams `mdat` directly file-to-file.
 */
internal object Mp4StreamingTagCodec : AudioTagCodec {
    override val name: String = "MP4"

    private val CONTAINERS = setOf("moov", "trak", "mdia", "minf", "stbl")
    private val EDITABLE_TAG_ATOMS = setOf("©nam", "©ART", "©alb", "aART", "trkn", "disk", "©gen", "gnre", "©day")
    private const val FREEFORM_MEAN = "com.music.bitchord"

    private data class FileBoxRef(
        val offset: Long,
        val headerLen: Int,
        val size: Long,
        val rawSize32: Long,
        val type: String,
    ) {
        val end: Long get() = offset + size
    }

    private data class MemBoxRef(
        val offset: Int,
        val headerLen: Int,
        val size: Int,
        val rawSize32: Long,
        val type: String,
    ) {
        val contentOffset: Int get() = offset + headerLen
        val end: Int get() = offset + size
    }

    override fun rewrite(inputFile: File, outputFile: File, tags: EditableTags): Boolean =
        rewriteWithExtras(inputFile, outputFile, tags, ExtraTagPayload())

    /**
     * Replaces or removes only the `covr` artwork atom while streaming `mdat` file-to-file.
     * Preserves all text, numeric, lyrics, and custom atoms verbatim.
     */
    fun replaceCoverStreaming(inputFile: File, outputFile: File, cover: CoverArtSpec?): Boolean =
        rewriteWithExtras(
            inputFile = inputFile,
            outputFile = outputFile,
            tags = null,
            extras = ExtraTagPayload(coverArt = cover, replaceCover = true),
        )

    /**
     * Streaming MP4/M4A metadata rewriter supporting text tags, lyrics (`©lyr` + [WORD_LYRICS_FIELD]),
     * cover art (`covr`), and optional fragmented-MP4 `sidx` insertion in a single streaming copy.
     */
    fun rewriteWithExtras(
        inputFile: File,
        outputFile: File,
        tags: EditableTags?,
        extras: ExtraTagPayload,
    ): Boolean {
        val fileLen = inputFile.length()
        if (fileLen < 16L) return false

        val moovBox = findTopLevelMoov(inputFile, fileLen) ?: return false
        if (moovBox.size < 8L || moovBox.size > TagCodecLimits.MAX_METADATA_BYTES) return false

        val originalMoov = ByteArray(moovBox.size.toInt())
        RandomAccessFile(inputFile, "r").use { raf ->
            raf.seek(moovBox.offset)
            raf.readFully(originalMoov)
        }

        val sidxBytes = if (extras.ensureSidx) {
            Mp4Sidx.buildSidxForFile(inputFile, originalMoov, moovBox.end)
        } else {
            null
        }

        val rewrittenMoov = rewriteMoovBytes(
            moovBytes = originalMoov,
            moovFileOffset = moovBox.offset,
            originalMoovFileEnd = moovBox.end,
            tags = tags,
            extras = extras,
            extraPostMoovBytes = sidxBytes?.size?.toLong() ?: 0L,
        ) ?: return false

        BufferedInputStream(FileInputStream(inputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { input ->
            BufferedOutputStream(FileOutputStream(outputFile), TagCodecLimits.COPY_BUFFER_BYTES).use { output ->
                if (!TagIo.copyExact(input, output, moovBox.offset)) return false
                if (!TagIo.skipExact(input, moovBox.size)) return false
                output.write(rewrittenMoov)
                if (sidxBytes != null) output.write(sidxBytes)
                val trailing = fileLen - moovBox.end
                if (!TagIo.copyExact(input, output, trailing)) return false
                output.flush()
            }
        }
        return true
    }

    private fun findTopLevelMoov(file: File, fileLen: Long): FileBoxRef? {
        return RandomAccessFile(file, "r").use { raf ->
            var pos = 0L
            val hdr = ByteArray(16)
            var foundMoov: FileBoxRef? = null
            var seenFtypOrMoov = false
            var boxCount = 0
            while (pos + 8L <= fileLen && ++boxCount <= 1024) {
                raf.seek(pos)
                raf.readFully(hdr, 0, 8)
                val size32 = TagIo.be32(hdr, 0).toLong() and 0xFFFFFFFFL
                val type = String(hdr, 4, 4, Charsets.ISO_8859_1)
                var headerLen = 8
                var size = size32
                if (size32 == 1L) {
                    if (pos + 16L > fileLen) break
                    raf.readFully(hdr, 8, 8)
                    size = TagIo.be64(hdr, 8)
                    headerLen = 16
                } else if (size32 == 0L) {
                    size = fileLen - pos
                }
                if (size < headerLen || pos + size > fileLen) return@use null
                if (type == "ftyp" || type == "moov") seenFtypOrMoov = true
                if (type == "moov" && foundMoov == null) {
                    foundMoov = FileBoxRef(pos, headerLen, size, size32, type)
                }
                pos += size
            }
            if (seenFtypOrMoov) foundMoov else null
        }
    }

    internal fun rewriteMoovBytes(
        moovBytes: ByteArray,
        moovFileOffset: Long,
        originalMoovFileEnd: Long,
        tags: EditableTags?,
        extras: ExtraTagPayload = ExtraTagPayload(),
        extraPostMoovBytes: Long = 0L,
    ): ByteArray? {
        val initialMoov = parseBoxes(moovBytes, 0, moovBytes.size).firstOrNull { it.type == "moov" }
            ?: return null
        val removeAtomTypes = HashSet<String>()
        val newItems = ArrayList<ByteArray>(12)
        if (tags != null) {
            if (!extras.preserveBlankTags) {
                removeAtomTypes.addAll(EDITABLE_TAG_ATOMS)
            } else {
                if (tags.title.isNotBlank()) removeAtomTypes.add("©nam")
                if (tags.artist.isNotBlank()) removeAtomTypes.add("©ART")
                if (tags.album.isNotBlank()) removeAtomTypes.add("©alb")
                if (tags.albumArtist.isNotBlank()) removeAtomTypes.add("aART")
                if (tags.trackNumber != null && tags.trackNumber in 1..65535) removeAtomTypes.add("trkn")
                if (tags.discNumber != null && tags.discNumber in 1..65535) removeAtomTypes.add("disk")
                if (tags.genre.isNotBlank()) {
                    removeAtomTypes.add("©gen")
                    removeAtomTypes.add("gnre")
                }
                if (tags.year.isNotBlank()) removeAtomTypes.add("©day")
            }
            val existingTrackTotal = readExistingPairTotal(moovBytes, initialMoov, "trkn")
            val existingDiscTotal = readExistingPairTotal(moovBytes, initialMoov, "disk")
            newItems.addAll(buildEditableItems(tags, existingTrackTotal, existingDiscTotal))
        }
        if (!extras.plainLyrics.isNullOrBlank()) {
            removeAtomTypes.add("©lyr")
            newItems += textItem("©lyr", extras.plainLyrics)
        }
        val replaceWordLyrics = !extras.wordLyrics.isNullOrBlank()
        if (replaceWordLyrics) {
            newItems += freeformItem(WORD_LYRICS_FIELD, extras.wordLyrics!!)
        }
        val replaceCover = extras.replaceCover || (extras.coverArt != null && extras.coverArt.bytes.isNotEmpty())
        if (replaceCover) {
            removeAtomTypes.add("covr")
            extras.coverArt?.takeIf { it.bytes.isNotEmpty() }?.let { art ->
                newItems += coverItem(art.bytes, art.isPng)
            }
        }

        return runCatching {
            val udtaTargets = collectIlstLocations(moovBytes, initialMoov)
            val updatedMoov: ByteArray = if (udtaTargets.isEmpty()) {
                val udtaWithoutIlst = parseBoxes(moovBytes, initialMoov.contentOffset, initialMoov.end)
                    .firstOrNull { it.type == "udta" }
                if (newItems.isEmpty()) {
                    moovBytes
                } else if (udtaWithoutIlst != null) {
                    val existingMeta = parseBoxes(moovBytes, udtaWithoutIlst.contentOffset, udtaWithoutIlst.end)
                        .firstOrNull { it.type == "meta" }
                    if (existingMeta != null) {
                        val ilst = ilstAtom(newItems)
                        insertIntoBox(moovBytes, listOf(initialMoov, udtaWithoutIlst, existingMeta), existingMeta.end, ilst)
                    } else {
                        val meta = metaAtom(ilstAtom(newItems))
                        insertIntoBox(moovBytes, listOf(initialMoov, udtaWithoutIlst), udtaWithoutIlst.end, meta)
                    }
                } else {
                    val udta = box("udta", metaAtom(ilstAtom(newItems)))
                    insertIntoBox(moovBytes, listOf(initialMoov), initialMoov.end, udta)
                }
            } else {
                var current = moovBytes
                for (targetIndex in (udtaTargets.size - 1) downTo 0) {
                    val moov = parseBoxes(current, 0, current.size).firstOrNull { it.type == "moov" }
                        ?: return@runCatching null
                    val locations = collectIlstLocations(current, moov)
                    val (udta, meta, ilst) = locations.getOrNull(targetIndex) ?: continue
                    val children = parseBoxes(current, ilst.contentOffset, ilst.end)
                    val kept = ArrayList<ByteArray>(children.size + if (targetIndex == 0) newItems.size else 0)
                    for (child in children) {
                        val dropFreeform = replaceWordLyrics && child.type == "----" &&
                            isNamedFreeformAtom(current, child, WORD_LYRICS_FIELD)
                        if (child.type !in removeAtomTypes && !dropFreeform) {
                            kept.add(current.copyOfRange(child.offset, child.end))
                        }
                    }
                    if (targetIndex == 0) kept.addAll(newItems)
                    val newIlst = ilstAtom(kept)
                    val delta = newIlst.size - ilst.size
                    val next = ByteArray(current.size + delta)
                    current.copyInto(next, 0, 0, ilst.offset)
                    newIlst.copyInto(next, ilst.offset)
                    current.copyInto(next, ilst.offset + newIlst.size, ilst.end, current.size)
                    updateBoxSize(next, meta, delta)
                    updateBoxSize(next, udta, delta)
                    updateBoxSize(next, moov, delta)
                    current = next
                }
                current
            }

            val totalDelta = (updatedMoov.size.toLong() - moovBytes.size.toLong()) + extraPostMoovBytes
            if (totalDelta != 0L) {
                val parsedMoov = parseBoxes(updatedMoov, 0, updatedMoov.size).firstOrNull { it.type == "moov" }
                    ?: return@runCatching null
                val offsetBoxes = ArrayList<MemBoxRef>()
                collectOffsetBoxes(updatedMoov, parsedMoov, offsetBoxes)
                for (box in offsetBoxes) {
                    when (box.type) {
                        "stco" -> if (!patchStco(updatedMoov, box, originalMoovFileEnd, totalDelta)) return@runCatching null
                        "co64" -> if (!patchCo64(updatedMoov, box, originalMoovFileEnd, totalDelta)) return@runCatching null
                    }
                }
            }
            // Note: moovFileOffset is guaranteed <= originalMoovFileEnd; chunks before moovFileOffset
            // are strictly < originalMoovFileEnd and are untouched by the >= originalMoovFileEnd check.
            if (moovFileOffset < 0L) return@runCatching null
            updatedMoov
        }.getOrNull()
    }

    private fun insertIntoBox(
        bytes: ByteArray,
        ancestors: List<MemBoxRef>,
        insertAt: Int,
        insertion: ByteArray,
    ): ByteArray {
        val delta = insertion.size
        val next = ByteArray(bytes.size + delta)
        bytes.copyInto(next, 0, 0, insertAt)
        insertion.copyInto(next, insertAt)
        bytes.copyInto(next, insertAt + delta, insertAt, bytes.size)
        for (box in ancestors) {
            updateBoxSize(next, box, delta)
        }
        return next
    }

    private fun updateBoxSize(buf: ByteArray, box: MemBoxRef, delta: Int) {
        if (box.rawSize32 == 0L) return
        val newSize = box.size.toLong() + delta.toLong()
        require(newSize >= box.headerLen) { "Invalid MP4 box size" }
        if (box.headerLen == 16) {
            TagIo.writeBe64Bytes(buf, box.offset + 8, newSize)
        } else {
            require(newSize <= 0xFFFFFFFFL) { "MP4 box size overflow" }
            TagIo.writeBe32Bytes(buf, box.offset, newSize.toInt())
        }
    }

    private fun collectIlstLocations(
        bytes: ByteArray,
        moov: MemBoxRef,
    ): List<Triple<MemBoxRef, MemBoxRef, MemBoxRef>> {
        val out = ArrayList<Triple<MemBoxRef, MemBoxRef, MemBoxRef>>()
        for (u in parseBoxes(bytes, moov.contentOffset, moov.end)) {
            if (u.type != "udta") continue
            for (m in parseBoxes(bytes, u.contentOffset, u.end)) {
                if (m.type != "meta") continue
                val off = metaChildrenOffset(bytes, m) ?: continue
                for (ilst in parseBoxes(bytes, off, m.end)) {
                    if (ilst.type == "ilst") out.add(Triple(u, m, ilst))
                }
            }
        }
        return out
    }

    private fun readExistingPairTotal(bytes: ByteArray, moov: MemBoxRef, atomType: String): Int = runCatching {
        for ((_, _, ilst) in collectIlstLocations(bytes, moov)) {
            val atom = parseBoxes(bytes, ilst.contentOffset, ilst.end).firstOrNull { it.type == atomType } ?: continue
            val data = parseBoxes(bytes, atom.contentOffset, atom.end).firstOrNull { it.type == "data" } ?: continue
            val payloadStart = data.contentOffset + 8
            if (payloadStart + 6 <= data.end) {
                val total = ((bytes[payloadStart + 4].toInt() and 0xFF) shl 8) or
                    (bytes[payloadStart + 5].toInt() and 0xFF)
                if (total in 1..65535) return total
            }
        }
        0
    }.getOrDefault(0)

    private fun metaChildrenOffset(bytes: ByteArray, meta: MemBoxRef): Int? {
        if (meta.contentOffset + 8 <= meta.end) {
            val quickTimeChild = String(bytes, meta.contentOffset + 4, 4, Charsets.ISO_8859_1)
            if (quickTimeChild == "hdlr" || quickTimeChild == "ilst") return meta.contentOffset
        }
        return if (meta.contentOffset + 4 <= meta.end) meta.contentOffset + 4 else null
    }

    private fun buildEditableItems(
        tags: EditableTags,
        existingTrackTotal: Int,
        existingDiscTotal: Int,
    ): List<ByteArray> {
        val items = ArrayList<ByteArray>(8)
        if (tags.title.isNotBlank()) items += textItem("©nam", tags.title.trim())
        if (tags.artist.isNotBlank()) items += textItem("©ART", tags.artist.trim())
        if (tags.album.isNotBlank()) items += textItem("©alb", tags.album.trim())
        if (tags.albumArtist.isNotBlank()) items += textItem("aART", tags.albumArtist.trim())
        tags.trackNumber?.takeIf { it in 1..65535 }?.let {
            items += pairItem("trkn", it, existingTrackTotal, payloadBytes = 8)
        }
        tags.discNumber?.takeIf { it in 1..65535 }?.let {
            items += pairItem("disk", it, existingDiscTotal, payloadBytes = 6)
        }
        if (tags.genre.isNotBlank()) items += textItem("©gen", tags.genre.trim())
        if (tags.year.isNotBlank()) items += textItem("©day", tags.year.trim())
        return items
    }

    private fun collectOffsetBoxes(bytes: ByteArray, box: MemBoxRef, out: MutableList<MemBoxRef>) {
        if (box.type == "stco" || box.type == "co64") {
            out += box
            return
        }
        if (box.type in CONTAINERS) {
            parseBoxes(bytes, box.contentOffset, box.end).forEach { collectOffsetBoxes(bytes, it, out) }
        }
    }

    private fun patchStco(bytes: ByteArray, box: MemBoxRef, originalMoovFileEnd: Long, delta: Long): Boolean {
        val base = box.contentOffset + 4
        if (base + 4 > box.end) return false
        val count = (TagIo.be32(bytes, base).toLong() and 0xFFFFFFFFL).toInt()
        if (count < 0 || base + 4L + count.toLong() * 4L > box.end.toLong()) return false
        var p = base + 4
        repeat(count) {
            val off = TagIo.be32(bytes, p).toLong() and 0xFFFFFFFFL
            if (off >= originalMoovFileEnd) {
                val shifted = off + delta
                if (shifted < 0L || shifted > 0xFFFFFFFFL) return false
                TagIo.writeBe32Bytes(bytes, p, shifted.toInt())
            }
            p += 4
        }
        return true
    }

    private fun patchCo64(bytes: ByteArray, box: MemBoxRef, originalMoovFileEnd: Long, delta: Long): Boolean {
        val base = box.contentOffset + 4
        if (base + 4 > box.end) return false
        val count = (TagIo.be32(bytes, base).toLong() and 0xFFFFFFFFL).toInt()
        if (count < 0 || base + 4L + count.toLong() * 8L > box.end.toLong()) return false
        var p = base + 4
        repeat(count) {
            val off = TagIo.be64(bytes, p)
            if (off >= originalMoovFileEnd) {
                val shifted = off + delta
                if (shifted < 0L) return false
                TagIo.writeBe64Bytes(bytes, p, shifted)
            }
            p += 8
        }
        return true
    }

    private fun parseBoxes(bytes: ByteArray, start: Int, end: Int): List<MemBoxRef> {
        val out = ArrayList<MemBoxRef>()
        var pos = start
        while (pos + 8 <= end) {
            val size32 = TagIo.be32(bytes, pos).toLong() and 0xFFFFFFFFL
            val type = String(bytes, pos + 4, 4, Charsets.ISO_8859_1)
            var headerLen = 8
            var size = size32
            if (size32 == 1L) {
                if (pos + 16 > end) break
                size = TagIo.be64(bytes, pos + 8)
                headerLen = 16
            } else if (size32 == 0L) {
                size = (end - pos).toLong()
            }
            if (size < headerLen || pos + size > end || size > Int.MAX_VALUE) break
            out += MemBoxRef(pos, headerLen, size.toInt(), size32, type)
            pos += size.toInt()
        }
        return out
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        TagIo.writeBe32Bytes(out, 0, 8 + payload.size)
        type.toByteArray(Charsets.ISO_8859_1).copyInto(out, 4)
        payload.copyInto(out, 8)
        return out
    }

    private fun dataAtom(typeIndicator: Int, payload: ByteArray): ByteArray {
        val body = ByteArray(8 + payload.size)
        TagIo.writeBe32Bytes(body, 0, typeIndicator)
        payload.copyInto(body, 8)
        return box("data", body)
    }

    private fun textItem(fourCc: String, text: String): ByteArray =
        box(fourCc, dataAtom(1, text.toByteArray(Charsets.UTF_8)))

    private fun coverItem(image: ByteArray, isPng: Boolean): ByteArray =
        box("covr", dataAtom(if (isPng) 14 else 13, image))

    private fun freeformItem(name: String, text: String): ByteArray {
        val mean = box("mean", ByteArray(4) + FREEFORM_MEAN.toByteArray(Charsets.UTF_8))
        val label = box("name", ByteArray(4) + name.toByteArray(Charsets.UTF_8))
        return box("----", mean + label + dataAtom(1, text.toByteArray(Charsets.UTF_8)))
    }

    private fun isNamedFreeformAtom(bytes: ByteArray, atom: MemBoxRef, targetName: String): Boolean {
        for (child in parseBoxes(bytes, atom.contentOffset, atom.end)) {
            if (child.type == "name" && child.contentOffset + 4 <= child.end) {
                val n = String(bytes, child.contentOffset + 4, child.end - (child.contentOffset + 4), Charsets.UTF_8)
                if (n == targetName) return true
            }
        }
        return false
    }

    private fun pairItem(fourCc: String, number: Int, total: Int, payloadBytes: Int): ByteArray {
        val payload = ByteArray(payloadBytes)
        payload[2] = ((number ushr 8) and 0xFF).toByte()
        payload[3] = (number and 0xFF).toByte()
        payload[4] = ((total ushr 8) and 0xFF).toByte()
        payload[5] = (total and 0xFF).toByte()
        return box(fourCc, dataAtom(0, payload))
    }

    private fun ilstAtom(items: List<ByteArray>): ByteArray {
        val payload = ByteArray(items.sumOf { it.size })
        var p = 0
        items.forEach { it.copyInto(payload, p); p += it.size }
        return box("ilst", payload)
    }

    private fun metaAtom(ilst: ByteArray): ByteArray {
        val body = ByteArray(25)
        "mdir".toByteArray(Charsets.ISO_8859_1).copyInto(body, 8)
        val hdlr = box("hdlr", body)
        val payload = ByteArray(4 + hdlr.size + ilst.size)
        hdlr.copyInto(payload, 4)
        ilst.copyInto(payload, 4 + hdlr.size)
        return box("meta", payload)
    }
}
