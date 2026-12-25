package com.music.bitchord.data.lyrics

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.remote.EmbeddedArt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * The lyrics already sitting inside a downloaded file.
 *
 * The read side of what the download path wrote — see `MediaTagger`, and the
 * three taggers under it. A track that was downloaded had its lyrics fetched
 * once, at download time, and written into the file; asking four servers for
 * them again every time it is played is a network round trip to arrive at a
 * string that is already on disk, and it is the reason a downloaded song showed
 * nothing at all with the connection off.
 *
 * Two fields are read, in this order:
 *
 *  - `BITCHORD_LYRICS`, this app's own, holding the "enhanced" A2 form with the
 *    word timings intact — see [toEnhancedLrc].
 *  - the container's standard lyrics field, holding plain `[mm:ss.xx]` LRC.
 *
 * The second is what every other player reads and what older downloads have,
 * so it is the fallback rather than the exception. Preferring the first is what
 * keeps a downloaded song lighting up word by word instead of a line at a time.
 *
 * Never throws. A file that isn't one of the three containers, or is one and
 * has no lyrics in it, is a null — the caller falls back to the network, which
 * is exactly what it did before this existed.
 *
 * ### Offline packages
 *
 * One kind of download has no container to have been written into: an HLS or
 * DASH stream is saved as a directory of fMP4 segments behind a playlist, and
 * its `localUri` points at that playlist. `OfflineHls` and `OfflineDash` write
 * the lyrics beside it as a `lyrics.lrc` sidecar for exactly that reason — so
 * [sidecar] is tried first, and a package's lyrics come back the same shape as
 * a tagged file's. Without it those tracks fetched their lyrics from the
 * network on every play and showed none at all offline, which is the failure
 * this whole object exists to prevent.
 */
object EmbeddedLyrics {

    private const val TAG = "BitChord"

    /**
     * Most bytes worth pulling to find a tag.
     *
     * A cap rather than a size: this reads whatever region of the file holds
     * the metadata, and that region is small in all three containers — but its
     * length is stated *by the file*, so a corrupt or hostile one could claim
     * any number at all. `LyricsTag` caps what it writes at 64k, so anything
     * past this is not a tag this app produced.
     */
    private const val MAX_TAG_BYTES = 8 * 1024 * 1024

    /**
     * The lyrics inside [uriString], or null when it has none worth showing.
     *
     * Touches the filesystem, so it runs on [Dispatchers.IO] regardless of
     * where it is called from.
     */
    suspend fun forUri(context: Context, uriString: String): List<LyricLine>? =
        withContext(Dispatchers.IO) {
            val raw = runCatching { read(context, Uri.parse(uriString)) }
                .onFailure { Log.d(TAG, "no embedded lyrics in $uriString: ${it.message}") }
                .getOrNull()
                ?: return@withContext null
            // The same last pass the network sources get, so a downloaded track
            // and a streamed one draw their backing vocals the same way.
            linesOf(raw)?.withBackgroundVocals()
        }

    /**
     * [raw] as lines: LRC where it is stamped, else the words as plain,
     * unsynced lines — which is how most taggers store lyrics, and what an
     * MP3's `USLT` usually holds (#1020). Null when there is nothing to show.
     */
    internal fun linesOf(raw: String): List<LyricLine>? {
        val synced = LrcLib.parseLrc(raw).takeIf { lines -> lines.any { it.text.isNotBlank() } }
        if (synced != null) return synced
        // An LRC header with no stamped lines under it (`[ar:…]`, `[ti:…]`,
        // `[length:…]`) is metadata, not words to sing.
        return raw.lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !LRC_ID_TAG.matches(it) }
            .map { LyricLine(0L, it) }.toList().ifEmpty { null }
    }

    /**
     * Whether [lines] carry timing. Only timed lyrics from the file end the
     * lookup; plain ones are a fallback a network source may still beat with
     * synced lines, as every MP3 got before its `USLT` was read.
     */
    fun isSynced(lines: List<LyricLine>): Boolean = lines.any { it.timeMs > 0L }

    /** The raw LRC text for the file, preferring this app's word-timed field. */
    private fun read(context: Context, uri: Uri): String? {
        sidecar(uri.path.takeIf { uri.scheme == "file" })?.let { return it }
        openSeekableReader(context, uri)?.let { reader ->
            return try {
                fromReader(reader)
            } finally {
                runCatching { reader.close() }
            }
        }
        return open(context, uri)?.use { fromBytes(it.readAtMost(MAX_TAG_BYTES)) }
    }

    /**
     * The `lyrics.lrc` written next to the offline package playlist at [path].
     *
     * Recognised by the playlist rather than by the directory it sits in: the
     * package lives under a path this module has no business knowing, and a
     * local `.m3u8` is only ever one of these packages — nothing else in the
     * app saves a playlist to disk. What the sidecar holds is the enhanced A2
     * form where the download found one, which is why it is preferred over a
     * container search rather than used as a fallback to it.
     *
     * Takes the path rather than the `Uri` it came out of so the pairing with
     * the writers can be tested on a real directory, without a device.
     */
    internal fun sidecar(path: String?): String? {
        val playlist = path?.let(::File)?.takeIf { it.name.endsWith(".m3u8", ignoreCase = true) }
            ?: return null
        val file = File(playlist.parentFile ?: return null, "lyrics.lrc")
        // Bounded for the same reason [MAX_TAG_BYTES] is: this is read into a
        // string, and the size on disk is the only thing that says how big one.
        if (!file.isFile || file.length() !in 1..MAX_TAG_BYTES.toLong()) return null
        return runCatching { file.readText() }
            .onFailure { Log.d(TAG, "could not read $file: ${it.message}") }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    /**
     * The raw LRC text in [head], whichever of the three containers it is.
     *
     * Split from [read] so the parsing can be tested against bytes a tagger
     * just produced, without a device or a `Context` in the way — the round
     * trip is the only thing that proves a reader and a writer agree.
     */
    /**
     * Seek-backed reader for local `file://` and `content://` tracks: skips audio payloads
     * (`mdat`, Matroska `Cluster`, FLAC frames) so metadata stored past 8 MB is still found
     * without buffering large audio files in RAM.
     */
    internal fun fromReader(reader: EmbeddedArt.Reader): String? {
        val total = reader.size
        if (total < 12L) return null
        val probe = readExact(reader, 0L, minOf(16L, total).toInt()) ?: return null
        val found = when {
            probe.startsWith(FLAC_MAGIC) -> flacSeekable(reader)
            probe.startsWith(MATROSKA_MAGIC) -> matroskaSeekable(reader)
            probe.isMp4() -> mp4Seekable(reader)
            probe.startsWith(OGG_MAGIC) -> oggSeekable(reader)
            probe.startsWith(ID3_MAGIC) -> id3Seekable(reader)
            else -> null
        }
        return found?.takeIf { it.isNotBlank() }
    }

    internal fun fromBytes(head: ByteArray): String? {
        val found = when {
            head.startsWith(FLAC_MAGIC) -> flac(head)
            head.startsWith(MATROSKA_MAGIC) -> matroska(head)
            head.isMp4() -> mp4(head)
            head.startsWith(OGG_MAGIC) -> ogg(head)
            head.startsWith(ID3_MAGIC) -> id3(head)
            else -> null
        }
        return found?.takeIf { it.isNotBlank() }
    }

    private fun openSeekableReader(context: Context, uri: Uri): EmbeddedArt.Reader? {
        if (uri.scheme == "file") {
            val file = uri.path?.let(::File)?.takeIf { it.isFile && it.canRead() } ?: return null
            return runCatching {
                val raf = RandomAccessFile(file, "r")
                object : EmbeddedArt.Reader {
                    override val size: Long = file.length()
                    override fun read(offset: Long, length: Int): ByteArray {
                        if (offset < 0L || length <= 0 || offset >= size) return ByteArray(0)
                        val want = minOf(length.toLong(), size - offset).toInt()
                        val buf = ByteArray(want)
                        raf.seek(offset)
                        var filled = 0
                        while (filled < want) {
                            val n = raf.read(buf, filled, want - filled)
                            if (n <= 0) break
                            filled += n
                        }
                        return if (filled == want) buf else buf.copyOf(filled)
                    }
                    override fun close() { runCatching { raf.close() } }
                }
            }.getOrNull()
        }
        var pfd: ParcelFileDescriptor? = null
        var fis: FileInputStream? = null
        return try {
            pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
            fis = FileInputStream(pfd.fileDescriptor)
            val channel = fis.channel
            val sz = runCatching { channel.size() }.getOrDefault(-1L)
            if (sz <= 0L) {
                runCatching { fis.close() }
                runCatching { pfd.close() }
                return null
            }
            val ownedPfd = pfd
            val ownedFis = fis
            object : EmbeddedArt.Reader {
                override val size: Long = sz
                override fun read(offset: Long, length: Int): ByteArray {
                    if (offset < 0L || length <= 0 || offset >= size) return ByteArray(0)
                    val want = minOf(length.toLong(), size - offset).toInt()
                    val buf = ByteBuffer.allocate(want)
                    var pos = offset
                    while (buf.hasRemaining()) {
                        val n = channel.read(buf, pos)
                        if (n <= 0) break
                        pos += n
                    }
                    val filled = buf.position()
                    if (filled <= 0) return ByteArray(0)
                    return if (filled == want) buf.array() else buf.array().copyOf(filled)
                }
                override fun close() {
                    runCatching { ownedFis.close() }
                    runCatching { ownedPfd.close() }
                }
            }
        } catch (_: Throwable) {
            runCatching { fis?.close() }
            runCatching { pfd?.close() }
            null
        }
    }

    private fun readExact(reader: EmbeddedArt.Reader, offset: Long, length: Int): ByteArray? {
        if (length <= 0 || offset < 0L || offset + length > reader.size) return null
        val bytes = reader.read(offset, length)
        return if (bytes.size == length) bytes else null
    }

    private fun mp4Seekable(reader: EmbeddedArt.Reader): String? {
        var pos = 0L
        var boxCount = 0
        while (pos + 8L <= reader.size && ++boxCount <= 2_048) {
            val hdr = readExact(reader, pos, 8) ?: return null
            val declared = readU32(hdr, 0)
            var headerLen = 8L
            var size = declared
            if (declared == 1L) {
                val ext = readExact(reader, pos + 8L, 8) ?: return null
                size = readU64(ext, 0)
                headerLen = 16L
            } else if (declared == 0L) {
                size = reader.size - pos
            }
            if (size < headerLen || pos + size > reader.size) return null
            val type = String(hdr, 4, 4, Charsets.ISO_8859_1)
            if (type == "moov") {
                if (size > MAX_TAG_BYTES) return null
                val moovBytes = readExact(reader, pos, size.toInt()) ?: return null
                return ilstText(moovBytes, 0, moovBytes.size, freeform = true)
                    ?: ilstText(moovBytes, 0, moovBytes.size, freeform = false)
            }
            pos += size
        }
        return null
    }

    private fun flacSeekable(reader: EmbeddedArt.Reader): String? {
        var pos = FLAC_MAGIC.size.toLong()
        var blockCount = 0
        while (pos + 4L <= reader.size && ++blockCount <= 256) {
            val hdr = readExact(reader, pos, 4) ?: return null
            val flags = hdr[0].toInt() and 0xFF
            val length = ((hdr[1].toInt() and 0xFF) shl 16) or
                ((hdr[2].toInt() and 0xFF) shl 8) or
                (hdr[3].toInt() and 0xFF)
            val start = pos + 4L
            if (length < 0 || start + length > reader.size) return null
            if (flags and 0x7F == FLAC_VORBIS_COMMENT) {
                if (length > MAX_TAG_BYTES) return null
                val payload = readExact(reader, start, length) ?: return null
                return vorbisComment(payload, 0, payload.size)
            }
            if (flags and 0x80 != 0) return null
            pos = start + length
        }
        return null
    }

    private fun id3Seekable(reader: EmbeddedArt.Reader): String? {
        val hdr = readExact(reader, 0L, 10) ?: return null
        val tagBodySize = syncsafe(hdr, 6)
        if (tagBodySize <= 0) return null
        val total = minOf(reader.size, minOf(10L + tagBodySize.toLong(), MAX_TAG_BYTES.toLong())).toInt()
        val buf = readExact(reader, 0L, total) ?: return null
        return id3(buf)
    }

    private fun matroskaSeekable(reader: EmbeddedArt.Reader): String? {
        val ebmlId = readReaderElementId(reader, 0L) ?: return null
        if (ebmlId.value != ID_EBML) return null
        val ebmlSize = readReaderVintSize(reader, ebmlId.width.toLong()) ?: return null
        if (ebmlSize.isUnknown) return null
        val segStart = ebmlId.width.toLong() + ebmlSize.width.toLong() + ebmlSize.value
        val segId = readReaderElementId(reader, segStart) ?: return null
        if (segId.value != ID_SEGMENT) return null
        val segSize = readReaderVintSize(reader, segStart + segId.width) ?: return null
        val segContentStart = segStart + segId.width + segSize.width
        val segEnd = if (segSize.isUnknown) reader.size else minOf(reader.size, segContentStart + segSize.value)

        var pos = segContentStart
        var count = 0
        var plain: String? = null
        while (pos < segEnd && ++count <= 65_536) {
            val id = readReaderElementId(reader, pos) ?: break
            val sz = readReaderVintSize(reader, pos + id.width) ?: break
            if (sz.isUnknown) {
                // Live-remux WebM streams can carry an unknown-size Cluster with Tags appended at
                // EOF (e.g. WebmTagger fallback). Tail-scan up to 1 MB at EOF so offline lyrics work.
                val tailLen = minOf(segEnd - pos, MATROSKA_UNKNOWN_CLUSTER_TAIL_BYTES).toInt()
                if (tailLen > 0) {
                    val tail = readExact(reader, segEnd - tailLen, tailLen)
                    if (tail != null) {
                        val word = matroskaFindTag(tail, WORD_LYRICS_FIELD)
                        if (word != null) return word
                        if (plain == null) plain = matroskaFindTag(tail, "LYRICS")
                    }
                }
                break
            }
            val contentStart = pos + id.width + sz.width
            val elemEnd = contentStart + sz.value
            if (elemEnd > segEnd) break
            if (id.value == ID_TAGS && sz.value in 1L..MAX_TAG_BYTES.toLong()) {
                val payload = readExact(reader, contentStart, sz.value.toInt())
                if (payload != null) {
                    val word = matroskaFindTag(payload, WORD_LYRICS_FIELD)
                    if (word != null) return word
                    if (plain == null) plain = matroskaFindTag(payload, "LYRICS")
                }
            }
            pos = elemEnd
        }
        return plain
    }

    private fun oggSeekable(reader: EmbeddedArt.Reader): String? {
        val commentPacket = extractOggCommentPacket(reader) ?: return null
        return parseOggCommentPacket(commentPacket)
    }

    private fun ogg(bytes: ByteArray): String? {
        val memReader = object : EmbeddedArt.Reader {
            override val size: Long = bytes.size.toLong()
            override fun read(offset: Long, length: Int): ByteArray {
                if (offset < 0L || length <= 0 || offset >= size) return ByteArray(0)
                val end = minOf(bytes.size, offset.toInt() + length)
                return bytes.copyOfRange(offset.toInt(), end)
            }
            override fun close() = Unit
        }
        return oggSeekable(memReader)
    }

    /** Assembles the 2nd logical Ogg packet (Vorbis `\x03vorbis` or Opus `OpusTags`) across pages. */
    private fun extractOggCommentPacket(reader: EmbeddedArt.Reader): ByteArray? {
        var pos = 0L
        var packetIndex = 0
        val commentBuf = ByteArrayOutputStream()
        var collecting = false
        var pageCount = 0
        while (pos + 27L <= reader.size && ++pageCount <= 512) {
            val hdr = readExact(reader, pos, 27) ?: return null
            if (!hdr.startsWith(OGG_MAGIC)) return null
            val segCount = hdr[26].toInt() and 0xFF
            if (segCount == 0) {
                pos += 27L
                continue
            }
            val lacing = readExact(reader, pos + 27L, segCount) ?: return null
            var payloadOff = pos + 27L + segCount
            var pageBytes = 0L
            for (b in lacing) pageBytes += (b.toInt() and 0xFF)
            if (payloadOff + pageBytes > reader.size) return null

            var segCursor = payloadOff
            for (i in 0 until segCount) {
                val segLen = lacing[i].toInt() and 0xFF
                if (packetIndex == 1) {
                    collecting = true
                    if (segLen > 0) {
                        if (commentBuf.size() + segLen > MAX_TAG_BYTES) return null
                        val chunk = readExact(reader, segCursor, segLen) ?: return null
                        commentBuf.write(chunk)
                    }
                }
                segCursor += segLen
                if (segLen < 255) {
                    if (collecting) return commentBuf.toByteArray()
                    packetIndex++
                    if (packetIndex > 1) return null
                }
            }
            pos = payloadOff + pageBytes
        }
        return if (collecting && commentBuf.size() > 0) commentBuf.toByteArray() else null
    }

    private fun parseOggCommentPacket(packet: ByteArray): String? = when {
        packet.size > 7 && packet[0] == 3.toByte() &&
            String(packet, 1, 6, Charsets.US_ASCII) == "vorbis" ->
            vorbisComment(packet, 7, packet.size)
        packet.size > 8 && String(packet, 0, 8, Charsets.US_ASCII) == "OpusTags" ->
            vorbisComment(packet, 8, packet.size)
        else -> null
    }

    private data class ReaderVint(val value: Long, val width: Int, val isUnknown: Boolean = false)

    private fun readReaderElementId(reader: EmbeddedArt.Reader, offset: Long): ReaderVint? {
        val b0 = readExact(reader, offset, 1)?.get(0)?.toInt()?.and(0xFF) ?: return null
        var width = 1
        var mask = 0x80
        while (mask != 0 && (b0 and mask) == 0) {
            mask = mask shr 1
            width++
        }
        if (mask == 0 || width > 4) return null
        val bytes = if (width == 1) byteArrayOf(b0.toByte()) else readExact(reader, offset, width) ?: return null
        var value = b0.toLong()
        for (i in 1 until width) value = (value shl 8) or (bytes[i].toLong() and 0xFF)
        return ReaderVint(value, width)
    }

    private fun readReaderVintSize(reader: EmbeddedArt.Reader, offset: Long): ReaderVint? {
        val b0 = readExact(reader, offset, 1)?.get(0)?.toInt()?.and(0xFF) ?: return null
        var width = 1
        var mask = 0x80
        while (mask != 0 && (b0 and mask) == 0) {
            mask = mask shr 1
            width++
        }
        if (mask == 0 || width > 8) return null
        val bytes = if (width == 1) byteArrayOf(b0.toByte()) else readExact(reader, offset, width) ?: return null
        var value = (b0 and (mask - 1)).toLong()
        for (i in 1 until width) value = (value shl 8) or (bytes[i].toLong() and 0xFF)
        val maxVal = (1L shl (7 * width)) - 1L
        return ReaderVint(value, width, value == maxVal)
    }

    private fun matroskaFindTag(bytes: ByteArray, name: String): String? {
        val needle = name.toByteArray(Charsets.US_ASCII)
        var from = 0
        while (true) {
            val at = bytes.indexOf(needle, from, bytes.size) ?: return null
            from = at + needle.size
            if (at < 3 || bytes[at - 3] != ID_TAGNAME[0] || bytes[at - 2] != ID_TAGNAME[1]) continue
            if ((bytes[at - 1].toInt() and 0x7F) != needle.size) continue
            val string = bytes.indexOf(ID_TAGSTRING, from, bytes.size) ?: continue
            val size = readVint(bytes, string + 2) ?: continue
            val valueAt = string + 2 + size.width
            if (size.value <= 0 || valueAt + size.value > bytes.size) continue
            val value = String(bytes, valueAt, size.value.toInt(), Charsets.UTF_8)
            if (value.isNotBlank()) return value
        }
    }

    private fun open(context: Context, uri: Uri): InputStream? =
        if (uri.scheme == "file") {
            uri.path?.let { File(it).takeIf(File::exists)?.inputStream() }
        } else {
            context.contentResolver.openInputStream(uri)
        }

    // ---- MP4 / M4A ----------------------------------------------------------

    /**
     * The `©lyr` atom's text, or this app's freeform one where it is present.
     *
     * Both live under `moov/udta/meta/ilst`, and the search is scoped to `moov`
     * rather than run over the file: a four-byte pattern turns up in audio data
     * often enough that scanning the whole thing would eventually read a frame
     * as a tag. Inside `moov` the same pattern is a tag or it is nothing.
     */
    private fun mp4(bytes: ByteArray): String? {
        val moov = topLevelBox(bytes, "moov") ?: return null
        // Exclusive, and deliberately so: the lyrics are the last item written
        // into `ilst`, so their value ends exactly on `moov`'s own end — an
        // inclusive bound here rejects the one atom this is looking for.
        val end = moov.last + 1
        return ilstText(bytes, moov.first, end, freeform = true)
            ?: ilstText(bytes, moov.first, end, freeform = false)
    }

    /**
     * The bounds of a top-level box, without walking into it.
     *
     * `moov` is not required to come before the audio — a file written without
     * the faststart pass puts it after `mdat` — so this steps box to box rather
     * than assuming a position.
     */
    private fun topLevelBox(bytes: ByteArray, type: String): IntRange? {
        var pos = 0
        while (pos + 8 <= bytes.size) {
            val declared = readU32(bytes, pos)
            var headerLen = 8
            var size = declared
            if (declared == 1L) {
                if (pos + 16 > bytes.size) return null
                size = readU64(bytes, pos + 8)
                headerLen = 16
            } else if (declared == 0L) {
                size = (bytes.size - pos).toLong()
            }
            if (size < headerLen || size > Int.MAX_VALUE) return null
            val end = (pos + size).toInt().coerceAtMost(bytes.size)
            if (String(bytes, pos + 4, 4, Charsets.ISO_8859_1) == type) return pos until end
            pos += size.toInt()
        }
        return null
    }

    /**
     * The text of the lyrics item inside [within].
     *
     * [freeform] picks which of the two: this app's `----` item, whose name is
     * carried in a `name` box beside the value, or the standard `©lyr`, whose
     * four-byte type *is* the name. They are stored differently enough that one
     * search cannot find both.
     */
    private fun ilstText(bytes: ByteArray, from: Int, endExclusive: Int, freeform: Boolean): String? {
        val marker = if (freeform) WORD_LYRICS_FIELD.toByteArray(Charsets.UTF_8) else LYR_ATOM
        var at = from
        while (true) {
            val found = bytes.indexOf(marker, at, endExclusive) ?: return null
            // The value is the first `data` box after the name, in both layouts:
            // a freeform item is mean/name/data, a standard one is type/data.
            val data = bytes.indexOf(DATA_ATOM, found, endExclusive) ?: return null
            dataText(bytes, data, endExclusive)?.let { return it }
            at = found + marker.size
        }
    }

    /**
     * An iTunes `data` box's payload as text.
     *
     * The box is version/flags(4) + locale(4) + the value, and the length in
     * front of it is what says where the value stops — a lyric sheet has
     * newlines in it and nothing else terminates it.
     */
    private fun dataText(bytes: ByteArray, dataAt: Int, endExclusive: Int): String? {
        val start = dataAt - 4
        if (start < 0 || dataAt + 12 > endExclusive) return null
        val size = readU32(bytes, start).toInt()
        if (size <= 16 || start + size > endExclusive) return null
        // Type indicator 1 is UTF-8 text; a cover's 13/14 is the other thing a
        // `data` box holds, and decoding a JPEG as a string is not a lyric.
        if (readU32(bytes, dataAt + 4).toInt() != 1) return null
        return String(bytes, dataAt + 12, start + size - (dataAt + 12), Charsets.UTF_8)
    }

    // ---- FLAC ---------------------------------------------------------------

    /**
     * The `LYRICS` (or [WORD_LYRICS_FIELD]) comment out of the `VORBIS_COMMENT` block.
     *
     * Every length in the block is **little-endian** — it reuses Ogg Vorbis'
     * layout, which is the one part of FLAC that isn't big-endian.
     */
    private fun flac(bytes: ByteArray): String? {
        var pos = FLAC_MAGIC.size
        while (pos + 4 <= bytes.size) {
            val flags = bytes[pos].toInt() and 0xFF
            val length = ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
                (bytes[pos + 3].toInt() and 0xFF)
            val start = pos + 4
            if (start + length > bytes.size) return null
            if (flags and 0x7F == FLAC_VORBIS_COMMENT) {
                return vorbisComment(bytes, start, start + length)
            }
            if (flags and 0x80 != 0) return null
            pos = start + length
        }
        return null
    }

    private fun vorbisComment(bytes: ByteArray, start: Int, end: Int): String? {
        var pos = start
        fun u32(): Int? {
            if (pos + 4 > end) return null
            val v = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8) or
                ((bytes[pos + 2].toInt() and 0xFF) shl 16) or ((bytes[pos + 3].toInt() and 0xFF) shl 24)
            pos += 4
            return v
        }
        val vendor = u32() ?: return null
        pos += vendor
        val count = u32() ?: return null
        var plain: String? = null
        repeat(count.coerceAtMost(4_096)) {
            val length = u32() ?: return plain
            if (length < 0 || pos + length > end) return plain
            val entry = String(bytes, pos, length, Charsets.UTF_8)
            pos += length
            val name = entry.substringBefore('=').uppercase()
            val value = entry.substringAfter('=', "")
            // This app's own field wins outright; standard LYRICS beats UNSYNCEDLYRICS.
            if (name == WORD_LYRICS_FIELD && value.isNotBlank()) return value
            if (name == "LYRICS" && value.isNotBlank()) plain = value
            if (name == "UNSYNCEDLYRICS" && plain == null && value.isNotBlank()) plain = value
        }
        return plain
    }

    // ---- Matroska / WebM ----------------------------------------------------

    /**
     * The `LYRICS` SimpleTag's string.
     *
     * Scanned for rather than walked down to: the tags a download writes are
     * appended after everything else (see `WebmTagger`), so reaching them
     * properly would mean parsing the whole Segment — every cluster of audio —
     * to arrive at the last few hundred bytes. The name is matched inside a
     * `TagName` element and the value read out of the `TagString` that follows,
     * so this is looking at tag structure rather than guessing at loose bytes.
     */
    private fun matroska(bytes: ByteArray): String? {
        var plain: String? = null
        for (name in listOf(WORD_LYRICS_FIELD, "LYRICS")) {
            val needle = name.toByteArray(Charsets.US_ASCII)
            var from = 0
            while (true) {
                val at = bytes.indexOf(needle, from, bytes.size) ?: break
                from = at + needle.size
                // The name element's own header sits immediately in front of it:
                // id(2) + a one-byte length for a name this short.
                if (at < 3 || bytes[at - 3] != ID_TAGNAME[0] || bytes[at - 2] != ID_TAGNAME[1]) continue
                if ((bytes[at - 1].toInt() and 0x7F) != needle.size) continue
                val string = bytes.indexOf(ID_TAGSTRING, from, bytes.size) ?: continue
                val size = readVint(bytes, string + 2) ?: continue
                val valueAt = string + 2 + size.width
                if (size.value <= 0 || valueAt + size.value > bytes.size) continue
                val value = String(bytes, valueAt, size.value.toInt(), Charsets.UTF_8)
                if (value.isBlank()) continue
                if (name == WORD_LYRICS_FIELD) return value
                if (plain == null) plain = value
            }
        }
        return plain
    }

    private class Vint(val value: Long, val width: Int)

    /**
     * An EBML variable-length integer: the highest set bit of the first byte
     * gives the width, and the bits after it are the value.
     */
    private fun readVint(bytes: ByteArray, offset: Int): Vint? {
        if (offset >= bytes.size) return null
        val first = bytes[offset].toInt() and 0xFF
        if (first == 0) return null
        var width = 1
        var mask = 0x80
        while (first and mask == 0) {
            mask = mask shr 1
            width++
        }
        if (offset + width > bytes.size) return null
        var value = (first and mask.inv() and 0xFF).toLong()
        for (i in 1 until width) value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        return Vint(value, width)
    }

    // ---- Bytes --------------------------------------------------------------

    /** Reads up to [max] bytes, which is all of a normal file and a prefix of a huge one. */
    private fun InputStream.readAtMost(max: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(max, 1 shl 16))
        val buffer = ByteArray(1 shl 16)
        var total = 0
        while (total < max) {
            val read = read(buffer, 0, minOf(buffer.size, max - total))
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    // ---- MP3 (ID3v2) ---------------------------------------------------------

    /**
     * The first `USLT` frame's text (`ULT` in ID3v2.2): the lyrics field every
     * MP3 tagger writes, and the one other players read (#1020).
     *
     * ponytail: v2.4's per-frame unsynchronisation and compression flags are
     * not undone; such a frame reads as no lyrics, as every MP3 did before.
     */
    private fun id3(head: ByteArray): String? {
        if (head.size < 10) return null
        val major = head[3].toInt()
        if (major !in 2..4) return null
        val flags = head[5].toInt()
        val tagEnd = minOf(head.size, 10 + syncsafe(head, 6))
        // v2.2 and v2.3 may unsynchronise the whole tag: FF 00 stands for FF.
        val bytes = if (flags and 0x80 != 0 && major < 4) deUnsync(head, 10, tagEnd) else head.copyOfRange(10, tagEnd)
        var at = 0
        if (flags and 0x40 != 0 && major >= 3 && bytes.size >= 4) {
            at += if (major == 4) syncsafe(bytes, 0) else readU32(bytes, 0).toInt() + 4
        }
        val idLength = if (major == 2) 3 else 4
        val headerLength = if (major == 2) 6 else 10
        val wanted = if (major == 2) "ULT" else "USLT"
        while (at in 0..bytes.size - headerLength) {
            if (bytes[at] == 0.toByte()) break // padding
            val id = String(bytes, at, idLength, Charsets.ISO_8859_1)
            val size = when (major) {
                2 -> ((bytes[at + 3].toInt() and 0xFF) shl 16) or ((bytes[at + 4].toInt() and 0xFF) shl 8) or
                    (bytes[at + 5].toInt() and 0xFF)
                4 -> syncsafe(bytes, at + 4)
                else -> readU32(bytes, at + 4).toInt()
            }
            val body = at + headerLength
            if (size <= 0 || body + size > bytes.size) break
            if (id == wanted) usltText(bytes, body, body + size)?.let { return it }
            at = body + size
        }
        return null
    }

    /** encoding, three-letter language, a terminated description, then the lyrics. */
    private fun usltText(bytes: ByteArray, from: Int, until: Int): String? {
        if (until - from < 5) return null
        val charset = when (bytes[from].toInt()) {
            0 -> Charsets.ISO_8859_1
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> return null
        }
        val wide = charset == Charsets.UTF_16 || charset == Charsets.UTF_16BE
        var at = from + 4
        // Skip the description up to and past its terminator.
        while (at < until) {
            if (!wide && bytes[at] == 0.toByte()) { at += 1; break }
            if (wide && at + 1 < until && bytes[at] == 0.toByte() && bytes[at + 1] == 0.toByte()) { at += 2; break }
            at += if (wide) 2 else 1
        }
        if (at >= until) return null
        return String(bytes, at, until - at, charset).trimEnd('\u0000').takeIf { it.isNotBlank() }
    }

    private fun syncsafe(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0x7F) shl 21) or ((b[off + 1].toInt() and 0x7F) shl 14) or
            ((b[off + 2].toInt() and 0x7F) shl 7) or (b[off + 3].toInt() and 0x7F)

    private fun deUnsync(b: ByteArray, from: Int, until: Int): ByteArray {
        val out = ByteArrayOutputStream(until - from)
        var i = from
        while (i < until) {
            out.write(b[i].toInt())
            i += if (b[i] == 0xFF.toByte() && i + 1 < until && b[i + 1] == 0.toByte()) 2 else 1
        }
        return out.toByteArray()
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean {
        if (size < prefix.size) return false
        return prefix.indices.all { this[it] == prefix[it] }
    }

    /** `ftyp` at offset 4 is what says "this is an MP4" — there is no leading magic. */
    private fun ByteArray.isMp4(): Boolean =
        size > 12 && this[4] == 'f'.code.toByte() && this[5] == 't'.code.toByte() &&
            this[6] == 'y'.code.toByte() && this[7] == 'p'.code.toByte()

    private fun ByteArray.indexOf(needle: ByteArray, from: Int, until: Int): Int? {
        if (needle.isEmpty()) return null
        val last = minOf(until, size) - needle.size
        var i = from.coerceAtLeast(0)
        outer@ while (i <= last) {
            for (j in needle.indices) {
                if (this[i + j] != needle[j]) {
                    i++
                    continue@outer
                }
            }
            return i
        }
        return null
    }

    private fun readU32(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFF) shl 24) or ((b[off + 1].toLong() and 0xFF) shl 16) or
            ((b[off + 2].toLong() and 0xFF) shl 8) or (b[off + 3].toLong() and 0xFF)

    private fun readU64(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }

    private const val FLAC_VORBIS_COMMENT = 4
    private const val MATROSKA_UNKNOWN_CLUSTER_TAIL_BYTES = 1L * 1024 * 1024
    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_TAGS = 0x1254C367L
    private val FLAC_MAGIC = "fLaC".toByteArray(Charsets.US_ASCII)
    private val OGG_MAGIC = "OggS".toByteArray(Charsets.US_ASCII)
    private val ID3_MAGIC = "ID3".toByteArray(Charsets.US_ASCII)
    private val LRC_ID_TAG = Regex("""\[[A-Za-z#]+:[^\]]*]""")
    private val MATROSKA_MAGIC = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())
    private val DATA_ATOM = "data".toByteArray(Charsets.ISO_8859_1)
    private val LYR_ATOM = byteArrayOf(0xA9.toByte()) + "lyr".toByteArray(Charsets.ISO_8859_1)
    private val ID_TAGNAME = byteArrayOf(0x45, 0xA3.toByte())
    private val ID_TAGSTRING = byteArrayOf(0x44, 0x87.toByte())
}
