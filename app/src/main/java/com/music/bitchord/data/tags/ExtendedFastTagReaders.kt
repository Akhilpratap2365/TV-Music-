package com.music.bitchord.data.tags

import com.music.bitchord.data.FastAudioTagReader
import com.music.bitchord.data.FastAudioTagReader.FastTags
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Seek-backed, zero-truncation file tag readers paired with our streaming tag codecs so
 * every format ReChord writes (WAV, AIFF, DSF, DFF, WavPack, APE, Ogg Vorbis/Opus, WebM/MKA)
 * is read back accurately even after 100+ MB audio chunks or multi-page embedded covers.
 */
internal object ExtendedFastTagReaders {

    private val VORBIS_ID = byteArrayOf(0x01, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte())
    private val VORBIS_COMMENT = byteArrayOf(0x03, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte())
    private val OPUS_HEAD = "OpusHead".toByteArray(Charsets.US_ASCII)
    private val OPUS_TAGS = "OpusTags".toByteArray(Charsets.US_ASCII)
    private val APE_PREAMBLE = "APETAGEX".toByteArray(Charsets.US_ASCII)

    fun readWavFile(file: File): FastTags? = RandomAccessFile(file, "r").use { raf ->
        val fileLen = raf.length()
        if (fileLen < 12L) return null
        val hdr = ByteArray(12)
        raf.readFully(hdr)
        if (String(hdr, 0, 4, Charsets.ISO_8859_1) != "RIFF" ||
            String(hdr, 8, 4, Charsets.ISO_8859_1) != "WAVE"
        ) return null

        var byteRate = 0
        var dataSize = 0L
        var sampleRateHz: Int? = null
        var bitsPerSample: Int? = null
        var channels: Int? = null
        var infoTitle: String? = null
        var infoArtist: String? = null
        var infoAlbum: String? = null
        var infoTrack: Int? = null
        var infoGenre: String? = null
        var infoYear: Int? = null
        var hasInfo = false
        var id3Tags: FastTags? = null
        var hasId3 = false

        val chunkHdr = ByteArray(8)
        var pos = 12L
        var chunks = 0
        while (pos + 8L <= fileLen && ++chunks <= 4096) {
            raf.seek(pos)
            raf.readFully(chunkHdr)
            val id = String(chunkHdr, 0, 4, Charsets.ISO_8859_1)
            val size = TagIo.le32(chunkHdr, 4).toLong() and 0xFFFFFFFFL
            val payloadStart = pos + 8L
            val nextPos = payloadStart + size + (size and 1L)
            if (payloadStart + size > fileLen) break

            when (id) {
                "fmt " -> if (size in 16L..4096L) {
                    val fmt = ByteArray(size.toInt())
                    raf.readFully(fmt)
                    val ch = (fmt[2].toInt() and 0xFF) or ((fmt[3].toInt() and 0xFF) shl 8)
                    val sr = TagIo.le32(fmt, 4)
                    byteRate = TagIo.le32(fmt, 8)
                    val bps = (fmt[14].toInt() and 0xFF) or ((fmt[15].toInt() and 0xFF) shl 8)
                    if (ch in 1..16) channels = ch
                    if (sr > 0) sampleRateHz = sr
                    if (bps in 1..64) bitsPerSample = bps
                }
                "data" -> dataSize = size
                "LIST" -> if (size in 4L..1_048_576L) {
                    val listData = ByteArray(size.toInt())
                    raf.readFully(listData)
                    if (String(listData, 0, 4, Charsets.ISO_8859_1) == "INFO") {
                        var p = 4
                        while (p + 8 <= listData.size) {
                            val subId = String(listData, p, 4, Charsets.ISO_8859_1)
                            val subSz = TagIo.le32(listData, p + 4)
                            p += 8
                            if (subSz < 0 || subSz > listData.size - p) break
                            val value = String(listData, p, subSz, Charsets.UTF_8)
                                .trim { it == '\u0000' || it.isWhitespace() }
                                .takeIf { it.isNotEmpty() }
                            when (subId) {
                                "INAM" -> { infoTitle = value ?: infoTitle; if (value != null) hasInfo = true }
                                "IART" -> { infoArtist = value ?: infoArtist; if (value != null) hasInfo = true }
                                "IPRD" -> { infoAlbum = value ?: infoAlbum; if (value != null) hasInfo = true }
                                "ITRK" -> {
                                    val parsed = FastAudioTagReader.parseNumber(value)
                                    if (parsed != null) { infoTrack = parsed; hasInfo = true }
                                }
                                "IGNR" -> { infoGenre = value ?: infoGenre; if (value != null) hasInfo = true }
                                "ICRD", "IDIT", "YEAR" -> {
                                    val parsed = FastAudioTagReader.parseYear(value)
                                    if (parsed != null) { infoYear = parsed; hasInfo = true }
                                }
                            }
                            p += subSz + (subSz and 1)
                        }
                    }
                }
                "id3 ", "ID3 " -> if (size in 10L..TagCodecLimits.MAX_METADATA_BYTES.toLong()) {
                    id3Tags = FastAudioTagReader.readId3v2FromRandomAccessFile(raf, payloadStart, size)
                    hasId3 = id3Tags != null
                }
            }
            pos = nextPos
        }

        val durationMs = if (byteRate > 0 && dataSize > 0L) (dataSize * 1_000L) / byteRate else null
        val hasMeta = hasId3 || hasInfo
        if (!hasMeta && durationMs == null && sampleRateHz == null) return null
        FastTags(
            title = id3Tags?.title ?: infoTitle,
            artist = id3Tags?.artist ?: infoArtist,
            album = id3Tags?.album ?: infoAlbum,
            albumArtist = id3Tags?.albumArtist,
            durationMs = durationMs,
            trackNumber = id3Tags?.trackNumber ?: infoTrack,
            discNumber = id3Tags?.discNumber,
            sampleRateHz = sampleRateHz,
            bitsPerSample = bitsPerSample,
            channels = channels,
            genre = id3Tags?.genre ?: infoGenre,
            year = id3Tags?.year ?: infoYear,
            replayGainTrackDb = id3Tags?.replayGainTrackDb,
            replayGainAlbumDb = id3Tags?.replayGainAlbumDb,
            replayGainTrackPeak = id3Tags?.replayGainTrackPeak,
            replayGainAlbumPeak = id3Tags?.replayGainAlbumPeak,
            hasMetadataBlock = hasMeta,
        )
    }

    fun readAiffFile(file: File): FastTags? = RandomAccessFile(file, "r").use { raf ->
        val fileLen = raf.length()
        if (fileLen < 12L) return null
        val hdr = ByteArray(12)
        raf.readFully(hdr)
        val magic = String(hdr, 0, 4, Charsets.ISO_8859_1)
        val formType = String(hdr, 8, 4, Charsets.ISO_8859_1)
        if (magic != "FORM" || (formType != "AIFF" && formType != "AIFC")) return null

        var durationMs: Long? = null
        var sampleRateHz: Int? = null
        var bitsPerSample: Int? = null
        var channels: Int? = null
        var nameTitle: String? = null
        var authArtist: String? = null
        var hasBasic = false
        var id3Tags: FastTags? = null
        var hasId3 = false

        val chunkHdr = ByteArray(8)
        var pos = 12L
        var chunks = 0
        while (pos + 8L <= fileLen && ++chunks <= 4096) {
            raf.seek(pos)
            raf.readFully(chunkHdr)
            val id = String(chunkHdr, 0, 4, Charsets.ISO_8859_1)
            val size = TagIo.be32(chunkHdr, 4).toLong() and 0xFFFFFFFFL
            val payloadStart = pos + 8L
            val nextPos = payloadStart + size + (size and 1L)
            if (payloadStart + size > fileLen) break

            when (id) {
                "COMM" -> if (size in 18L..4096L) {
                    val comm = ByteArray(size.toInt())
                    raf.readFully(comm)
                    val ch = ((comm[0].toInt() and 0xFF) shl 8) or (comm[1].toInt() and 0xFF)
                    val frames = TagIo.be32(comm, 2).toLong() and 0xFFFFFFFFL
                    val bps = ((comm[6].toInt() and 0xFF) shl 8) or (comm[7].toInt() and 0xFF)
                    val sr = FastAudioTagReader.parseExtended80(comm, 8)
                    if (ch in 1..16) channels = ch
                    if (bps in 1..64) bitsPerSample = bps
                    if (sr > 0.0) sampleRateHz = sr.toInt()
                    if (frames > 0L && sr > 0.0) durationMs = ((frames.toDouble() / sr) * 1_000.0).toLong()
                }
                "NAME" -> if (size in 1L..4096L) {
                    val raw = ByteArray(size.toInt())
                    raf.readFully(raw)
                    nameTitle = String(raw, Charsets.UTF_8).trim { it == '\u0000' || it.isWhitespace() }.ifEmpty { null }
                    if (nameTitle != null) hasBasic = true
                }
                "AUTH" -> if (size in 1L..4096L) {
                    val raw = ByteArray(size.toInt())
                    raf.readFully(raw)
                    authArtist = String(raw, Charsets.UTF_8).trim { it == '\u0000' || it.isWhitespace() }.ifEmpty { null }
                    if (authArtist != null) hasBasic = true
                }
                "ID3 ", "id3 " -> if (size in 10L..TagCodecLimits.MAX_METADATA_BYTES.toLong()) {
                    id3Tags = FastAudioTagReader.readId3v2FromRandomAccessFile(raf, payloadStart, size)
                    hasId3 = id3Tags != null
                }
            }
            pos = nextPos
        }

        val hasMeta = hasId3 || hasBasic
        if (!hasMeta && durationMs == null && sampleRateHz == null) return null
        FastTags(
            title = id3Tags?.title ?: nameTitle,
            artist = id3Tags?.artist ?: authArtist,
            album = id3Tags?.album,
            albumArtist = id3Tags?.albumArtist,
            durationMs = durationMs,
            trackNumber = id3Tags?.trackNumber,
            discNumber = id3Tags?.discNumber,
            sampleRateHz = sampleRateHz,
            bitsPerSample = bitsPerSample,
            channels = channels,
            genre = id3Tags?.genre,
            year = id3Tags?.year,
            replayGainTrackDb = id3Tags?.replayGainTrackDb,
            replayGainAlbumDb = id3Tags?.replayGainAlbumDb,
            replayGainTrackPeak = id3Tags?.replayGainTrackPeak,
            replayGainAlbumPeak = id3Tags?.replayGainAlbumPeak,
            hasMetadataBlock = hasMeta,
        )
    }

    fun readDsfFile(file: File): FastTags? = RandomAccessFile(file, "r").use { raf ->
        val fileLen = raf.length()
        if (fileLen < 80L) return null
        val dsdHdr = ByteArray(28)
        raf.readFully(dsdHdr)
        if (String(dsdHdr, 0, 4, Charsets.ISO_8859_1) != "DSD ") return null
        val metadataOffset = TagIo.le64(dsdHdr, 20)

        val fmtChunk = ByteArray(52)
        raf.readFully(fmtChunk)
        var durationMs: Long? = null
        var sampleRateHz: Int? = null
        var channels: Int? = null
        var bitsPerSample: Int? = null
        if (String(fmtChunk, 0, 4, Charsets.ISO_8859_1) == "fmt ") {
            val ch = TagIo.le32(fmtChunk, 24)
            val freq = TagIo.le32(fmtChunk, 28)
            val bps = TagIo.le32(fmtChunk, 32)
            val sampleCount = TagIo.le64(fmtChunk, 36)
            if (ch in 1..16) channels = ch
            if (freq > 0) sampleRateHz = freq
            if (bps in 1..64) bitsPerSample = bps
            if (freq > 0 && sampleCount > 0L) durationMs = (sampleCount * 1_000L) / freq
        }

        var id3: FastTags? = null
        var hasId3 = false
        if (metadataOffset in 80L until fileLen) {
            val id3Len = fileLen - metadataOffset
            if (id3Len in 10L..TagCodecLimits.MAX_METADATA_BYTES.toLong()) {
                id3 = FastAudioTagReader.readId3v2FromRandomAccessFile(raf, metadataOffset, id3Len)
                hasId3 = id3 != null
            }
        }

        if (!hasId3 && durationMs == null && sampleRateHz == null) return null
        (id3 ?: FastTags()).copy(
            durationMs = durationMs ?: id3?.durationMs,
            sampleRateHz = sampleRateHz ?: id3?.sampleRateHz,
            channels = channels ?: id3?.channels,
            bitsPerSample = bitsPerSample ?: id3?.bitsPerSample,
            hasMetadataBlock = hasId3,
        )
    }

    fun readDffFile(file: File): FastTags? = RandomAccessFile(file, "r").use { raf ->
        val fileLen = raf.length()
        if (fileLen < 16L) return null
        val hdr = ByteArray(16)
        raf.readFully(hdr)
        if (String(hdr, 0, 4, Charsets.ISO_8859_1) != "FRM8" ||
            String(hdr, 12, 4, Charsets.ISO_8859_1) != "DSD "
        ) return null

        var sampleRateHz: Int? = null
        var channels: Int? = null
        var dsdDataBytes = 0L
        var diinTitle: String? = null
        var diinArtist: String? = null
        var hasDiin = false
        var id3: FastTags? = null
        var hasId3 = false

        val chunkHdr = ByteArray(12)
        var pos = 16L
        var chunks = 0
        while (pos + 12L <= fileLen && ++chunks <= 4096) {
            raf.seek(pos)
            raf.readFully(chunkHdr)
            val id = String(chunkHdr, 0, 4, Charsets.ISO_8859_1)
            val size = TagIo.be64(chunkHdr, 4)
            val payloadStart = pos + 12L
            if (size < 0L || size > fileLen - payloadStart) break
            val step = size + (size and 1L)
            val nextPos = if (step > fileLen - payloadStart) fileLen else payloadStart + step

            when (id) {
                "PROP" -> if (size in 4L..65_536L) {
                    val buf = ByteArray(size.toInt())
                    raf.readFully(buf)
                    if (String(buf, 0, 4, Charsets.ISO_8859_1) == "SND ") {
                        var p = 4
                        var subChunks = 0
                        while (p + 12 <= buf.size && ++subChunks <= 256) {
                            val subId = String(buf, p, 4, Charsets.ISO_8859_1)
                            val subSz = TagIo.be64(buf, p + 4)
                            p += 12
                            if (subSz < 0L || subSz > (buf.size - p).toLong()) break
                            when (subId) {
                                "FS  " -> if (subSz >= 4L) {
                                    val sr = TagIo.be32(buf, p)
                                    if (sr > 0) sampleRateHz = sr
                                }
                                "CHNL" -> if (subSz >= 2L) {
                                    val ch = ((buf[p].toInt() and 0xFF) shl 8) or (buf[p + 1].toInt() and 0xFF)
                                    if (ch in 1..16) channels = ch
                                }
                            }
                            val step = subSz + (subSz and 1L)
                            if (step > (buf.size - p).toLong()) break
                            p += step.toInt()
                        }
                    }
                }
                "DSD " -> dsdDataBytes = size
                "DIIN" -> if (size in 12L..65_536L) {
                    val buf = ByteArray(size.toInt())
                    raf.readFully(buf)
                    var p = 0
                    var subChunks = 0
                    while (p + 12 <= buf.size && ++subChunks <= 256) {
                        val subId = String(buf, p, 4, Charsets.ISO_8859_1)
                        val subSz = TagIo.be64(buf, p + 4)
                        p += 12
                        if (subSz < 0L || subSz > (buf.size - p).toLong()) break
                        if ((subId == "DITI" || subId == "DIAR") && subSz >= 4L) {
                            val strLen = TagIo.be32(buf, p)
                            if (strLen in 1..(subSz - 4L).toInt()) {
                                val text = String(buf, p + 4, strLen, Charsets.UTF_8).trimEnd('\u0000').trim()
                                if (text.isNotEmpty()) {
                                    hasDiin = true
                                    if (subId == "DITI") diinTitle = text else diinArtist = text
                                }
                            }
                        }
                        val step = subSz + (subSz and 1L)
                        if (step > (buf.size - p).toLong()) break
                        p += step.toInt()
                    }
                }
                "ID3 ", "id3 " -> if (size in 10L..TagCodecLimits.MAX_METADATA_BYTES.toLong()) {
                    id3 = FastAudioTagReader.readId3v2FromRandomAccessFile(raf, payloadStart, size)
                    hasId3 = id3 != null
                }
            }
            pos = nextPos
        }

        val durationMs = if (dsdDataBytes > 0L && sampleRateHz != null && channels != null && sampleRateHz!! > 0 && channels!! > 0) {
            ((dsdDataBytes * 8L) / channels!!) * 1_000L / sampleRateHz!!
        } else {
            null
        }
        val hasMeta = hasId3 || hasDiin
        if (!hasMeta && durationMs == null && sampleRateHz == null) return null
        FastTags(
            title = id3?.title ?: diinTitle,
            artist = id3?.artist ?: diinArtist,
            album = id3?.album,
            albumArtist = id3?.albumArtist,
            durationMs = durationMs,
            trackNumber = id3?.trackNumber,
            discNumber = id3?.discNumber,
            sampleRateHz = sampleRateHz,
            bitsPerSample = 1,
            channels = channels,
            genre = id3?.genre,
            year = id3?.year,
            replayGainTrackDb = id3?.replayGainTrackDb,
            replayGainAlbumDb = id3?.replayGainAlbumDb,
            replayGainTrackPeak = id3?.replayGainTrackPeak,
            replayGainAlbumPeak = id3?.replayGainAlbumPeak,
            hasMetadataBlock = hasMeta,
        )
    }

    fun readApeV2File(file: File): FastTags? = RandomAccessFile(file, "r").use { raf ->
        val fileLen = raf.length()
        if (fileLen < 32L) return null

        var tailEnd = fileLen
        if (tailEnd >= 128L) {
            val id3v1 = ByteArray(3)
            raf.seek(tailEnd - 128L)
            raf.readFully(id3v1)
            if (id3v1[0] == 'T'.code.toByte() && id3v1[1] == 'A'.code.toByte() && id3v1[2] == 'G'.code.toByte()) {
                tailEnd -= 128L
            }
        }
        if (tailEnd < 32L) return null

        val footer = ByteArray(32)
        raf.seek(tailEnd - 32L)
        raf.readFully(footer)
        for (i in APE_PREAMBLE.indices) if (footer[i] != APE_PREAMBLE[i]) return null

        val version = TagIo.le32(footer, 8)
        val tagSize = TagIo.le32(footer, 12).toLong() and 0xFFFFFFFFL
        val itemCount = TagIo.le32(footer, 16)
        if ((version != 1000 && version != 2000) || tagSize < 32L || tagSize > tailEnd ||
            tagSize > TagCodecLimits.MAX_METADATA_BYTES
        ) return null

        val itemsLen = (tagSize - 32L).toInt()
        val map = HashMap<String, String>()
        if (itemsLen > 0) {
            val buf = ByteArray(itemsLen)
            raf.seek(tailEnd - tagSize)
            raf.readFully(buf)
            var pos = 0
            for (i in 0 until itemCount.coerceIn(0, 4096)) {
                if (pos + 8 > buf.size) break
                val valLen = TagIo.le32(buf, pos)
                val flags = TagIo.le32(buf, pos + 4)
                pos += 8
                if (valLen < 0) break
                var keyEnd = pos
                while (keyEnd < buf.size && buf[keyEnd] != 0.toByte()) keyEnd++
                if (keyEnd >= buf.size) break
                val key = String(buf, pos, keyEnd - pos, Charsets.US_ASCII).uppercase(Locale.ROOT)
                pos = keyEnd + 1
                if (valLen > buf.size - pos) break
                val itemType = (flags ushr 1) and 0x03
                if (itemType == 0) { // UTF-8 text (APEv2 separates multiple values with NUL)
                    val raw = String(buf, pos, valLen, Charsets.UTF_8)
                    val multiKey = key == "ARTIST" || key == "ALBUMARTIST" || key == "ALBUM ARTIST" || key == "GENRE"
                    val text = if (multiKey && raw.indexOf('\u0000') >= 0) {
                        var joined: String? = null
                        for (part in raw.split('\u0000')) {
                            val clean = part.trim()
                            if (clean.isNotEmpty()) joined = FastAudioTagReader.joinUniqueTagValue(joined, clean)
                        }
                        joined.orEmpty()
                    } else {
                        raw.substringBefore('\u0000').trim()
                    }
                    if (text.isNotEmpty()) {
                        val prev = map[key]
                        if (prev == null) map[key] = text
                        else if (multiKey) map[key] = FastAudioTagReader.joinUniqueTagValue(prev, text)
                    }
                }
                pos += valLen
            }
        }

        val aTitle = map["TITLE"]
        val aArtist = map["ARTIST"]
        val aAlbum = map["ALBUM"]
        val aAlbumArtist = map["ALBUM ARTIST"] ?: map["ALBUMARTIST"]
        val aTitleSort = map["TITLESORT"]
        val aArtistSort = map["ARTISTSORT"]
        val aAlbumSort = map["ALBUMSORT"]
        val aAlbumArtistSort = map["ALBUMARTISTSORT"] ?: map["ALBUM ARTIST SORT"]
        val aTrack = FastAudioTagReader.parseNumber(map["TRACK"])
        val aDisc = FastAudioTagReader.parseNumber(map["DISC"])
        val aGenre = FastAudioTagReader.cleanId3Genre(map["GENRE"])
        val aYear = FastAudioTagReader.parseYear(
            map["YEAR"] ?: map["DATE"] ?: map["ORIGINALDATE"] ?: map["RELEASE DATE"] ?: map["RECORD DATE"],
        )
        val aRgTrack = FastAudioTagReader.parseReplayGainDb(map["REPLAYGAIN_TRACK_GAIN"])
        val aRgAlbum = FastAudioTagReader.parseReplayGainDb(map["REPLAYGAIN_ALBUM_GAIN"])
        val aRgTrackPeak = FastAudioTagReader.parseReplayGainPeak(map["REPLAYGAIN_TRACK_PEAK"])
        val aRgAlbumPeak = FastAudioTagReader.parseReplayGainPeak(map["REPLAYGAIN_ALBUM_PEAK"])
        val hasParsedApeTag = aTitle != null || aArtist != null || aAlbum != null || aAlbumArtist != null ||
            aTitleSort != null || aArtistSort != null || aAlbumSort != null || aAlbumArtistSort != null ||
            aTrack != null || aDisc != null || aGenre != null || aYear != null ||
            aRgTrack != null || aRgAlbum != null || aRgTrackPeak != null || aRgAlbumPeak != null
        if (!hasParsedApeTag) return null
        FastTags(
            title = aTitle,
            artist = aArtist,
            album = aAlbum,
            albumArtist = aAlbumArtist,
            titleSort = aTitleSort,
            artistSort = aArtistSort,
            albumSort = aAlbumSort,
            albumArtistSort = aAlbumArtistSort,
            trackNumber = aTrack,
            discNumber = aDisc,
            genre = aGenre,
            year = aYear,
            replayGainTrackDb = aRgTrack,
            replayGainAlbumDb = aRgAlbum,
            replayGainTrackPeak = aRgTrackPeak,
            replayGainAlbumPeak = aRgAlbumPeak,
            hasMetadataBlock = true,
        )
    }

    /** Multi-page Ogg Vorbis / Opus reader without 64 KB truncation on large embedded covers. */
    fun readOggFile(file: File): FastTags? = BufferedInputStream(FileInputStream(file), 32 * 1024).use { input ->
        fun readPagePayload(): Pair<ByteArray, ByteArray>? {
            val hdr = TagIo.readExact(input, 27) ?: return null
            if (hdr[0] != 'O'.code.toByte() || hdr[1] != 'g'.code.toByte() ||
                hdr[2] != 'g'.code.toByte() || hdr[3] != 'S'.code.toByte()
            ) return null
            val segCount = hdr[26].toInt() and 0xFF
            val segs = TagIo.readExact(input, segCount) ?: return null
            var total = 0
            for (s in segs) total += s.toInt() and 0xFF
            val payload = TagIo.readExact(input, total) ?: return null
            return segs to payload
        }

        val (_, page0) = readPagePayload() ?: return null
        var sampleRateHz: Int? = null
        var channels: Int? = null
        val isOpus = startsWith(page0, OPUS_HEAD)
        val isVorbis = !isOpus && startsWith(page0, VORBIS_ID)
        if (!isOpus && !isVorbis) return null

        if (isOpus && page0.size >= 16) {
            val ch = page0[9].toInt() and 0xFF
            if (ch in 1..16) channels = ch
            sampleRateHz = 48_000
        } else if (isVorbis && page0.size >= 16) {
            val ch = page0[11].toInt() and 0xFF
            val sr = TagIo.le32(page0, 12)
            if (ch in 1..16) channels = ch
            if (sr in 8_000..768_000) sampleRateHz = sr
        }

        // Assemble complete comment packet (packet #1) across any number of Ogg pages.
        val pktOut = ByteArrayOutputStream()
        var done = false
        var pagesRead = 0
        while (!done && ++pagesRead <= 512) {
            val (segs, payload) = readPagePayload() ?: break
            var off = 0
            for (s in segs) {
                val len = s.toInt() and 0xFF
                if (off + len > payload.size) return null
                if (pktOut.size() + len > TagCodecLimits.MAX_METADATA_BYTES) return null
                if (len > 0) pktOut.write(payload, off, len)
                off += len
                if (len < 255) {
                    done = true
                    break
                }
            }
        }
        val packet = pktOut.toByteArray()
        val commentOffset = when {
            isOpus && startsWith(packet, OPUS_TAGS) -> OPUS_TAGS.size
            isVorbis && startsWith(packet, VORBIS_COMMENT) -> VORBIS_COMMENT.size
            else -> -1
        }
        val hasComments = commentOffset >= 0 && commentOffset + 8 <= packet.size
        val comments = if (hasComments) {
            FastAudioTagReader.parseVorbisComment(packet.copyOfRange(commentOffset, packet.size))
        } else {
            emptyMap()
        }
        if (!hasComments && sampleRateHz == null) return null

        val r128Track = comments["R128_TRACK_GAIN"]?.trim()?.toIntOrNull()?.let { it / 256.0f + 5.0f }
        val r128Album = comments["R128_ALBUM_GAIN"]?.trim()?.toIntOrNull()?.let { it / 256.0f + 5.0f }
        val oggTitle = comments["TITLE"]
        val oggArtist = comments["ARTIST"]
        val oggAlbum = comments["ALBUM"]
        val oggAlbumArtist = comments["ALBUMARTIST"] ?: comments["ALBUM ARTIST"]
        val oggTitleSort = comments["TITLESORT"]
        val oggArtistSort = comments["ARTISTSORT"]
        val oggAlbumSort = comments["ALBUMSORT"]
        val oggAlbumArtistSort = comments["ALBUMARTISTSORT"] ?: comments["ALBUM ARTIST SORT"]
        val oggTrack = FastAudioTagReader.parseNumber(comments["TRACKNUMBER"] ?: comments["TRACK"])
        val oggDisc = FastAudioTagReader.parseNumber(comments["DISCNUMBER"] ?: comments["DISC"])
        val oggGenre = comments["GENRE"]
        val oggYear = FastAudioTagReader.parseVorbisYear(comments)
        val oggRgTrack = FastAudioTagReader.parseReplayGainDb(comments["REPLAYGAIN_TRACK_GAIN"]) ?: r128Track
        val oggRgAlbum = FastAudioTagReader.parseReplayGainDb(comments["REPLAYGAIN_ALBUM_GAIN"]) ?: r128Album
        val oggRgTrackPeak = FastAudioTagReader.parseReplayGainPeak(comments["REPLAYGAIN_TRACK_PEAK"])
        val oggRgAlbumPeak = FastAudioTagReader.parseReplayGainPeak(comments["REPLAYGAIN_ALBUM_PEAK"])
        val hasParsedOggTag = oggTitle != null || oggArtist != null || oggAlbum != null || oggAlbumArtist != null ||
            oggTitleSort != null || oggArtistSort != null || oggAlbumSort != null || oggAlbumArtistSort != null ||
            oggTrack != null || oggDisc != null || oggGenre != null || oggYear != null ||
            oggRgTrack != null || oggRgAlbum != null || oggRgTrackPeak != null || oggRgAlbumPeak != null
        FastTags(
            title = oggTitle,
            artist = oggArtist,
            album = oggAlbum,
            albumArtist = oggAlbumArtist,
            titleSort = oggTitleSort,
            artistSort = oggArtistSort,
            albumSort = oggAlbumSort,
            albumArtistSort = oggAlbumArtistSort,
            trackNumber = oggTrack,
            discNumber = oggDisc,
            sampleRateHz = sampleRateHz,
            channels = channels,
            genre = oggGenre,
            year = oggYear,
            replayGainTrackDb = oggRgTrack,
            replayGainAlbumDb = oggRgAlbum,
            replayGainTrackPeak = oggRgTrackPeak,
            replayGainAlbumPeak = oggRgAlbumPeak,
            hasMetadataBlock = hasParsedOggTag,
        )
    }

    fun readWebmFile(file: File): FastTags? = RandomAccessFile(file, "r").use { raf ->
        val fileLen = raf.length()
        if (fileLen < 16L) return null

        fun readElemId(limit: Long): Long? {
            if (raf.filePointer >= limit) return null
            val first = raf.read()
            if (first < 0) return null
            var w = 1
            var mask = 0x80
            while (mask != 0 && (first and mask) == 0) { mask = mask shr 1; w++ }
            if (mask == 0 || w > 4 || raf.filePointer + (w - 1) > limit) return null
            var v = first.toLong()
            for (i in 1 until w) {
                val b = raf.read()
                if (b < 0) return null
                v = (v shl 8) or (b.toLong() and 0xFF)
            }
            return v
        }

        fun readSize(limit: Long): Long? {
            if (raf.filePointer >= limit) return null
            val first = raf.read()
            if (first < 0) return null
            var w = 1
            var mask = 0x80
            while (mask != 0 && (first and mask) == 0) { mask = mask shr 1; w++ }
            if (mask == 0 || w > 8 || raf.filePointer + (w - 1) > limit) return null
            var v = (first and (mask - 1)).toLong()
            for (i in 1 until w) {
                val b = raf.read()
                if (b < 0) return null
                v = (v shl 8) or (b.toLong() and 0xFF)
            }
            val maxVal = (1L shl (7 * w)) - 1L
            return if (v == maxVal) -1L else v
        }

        if (readElemId(fileLen) != 0x1A45DFA3L) return null
        val ebmlSz = readSize(fileLen) ?: return null
        if (ebmlSz < 0L) return null
        val segPos = raf.filePointer + ebmlSz
        if (segPos + 5L > fileLen) return null
        raf.seek(segPos)
        if (readElemId(fileLen) != 0x18538067L) return null
        val segSz = readSize(fileLen) ?: return null
        val segEnd = if (segSz < 0L) fileLen else minOf(fileLen, raf.filePointer + segSz)

        val map = HashMap<String, String>()
        var hasTagsElem = false
        var info = MatroskaInfo()
        var trackSpec = MatroskaTrackSpec()
        var pos = raf.filePointer
        var elems = 0
        while (pos < segEnd && ++elems <= 65_536) {
            raf.seek(pos)
            val id = readElemId(segEnd) ?: break
            val sz = readSize(segEnd) ?: break
            if (sz < 0L) break
            val next = raf.filePointer + sz
            if (next > segEnd) break
            when (id) {
                0x1549A966L -> if (sz in 1L..262_144L) {
                    val buf = ByteArray(sz.toInt())
                    raf.readFully(buf)
                    info = parseMatroskaInfo(buf)
                }
                0x1654AE6BL -> if (sz in 1L..524_288L) {
                    val buf = ByteArray(sz.toInt())
                    raf.readFully(buf)
                    trackSpec = parseMatroskaTracks(buf)
                }
                0x1254C367L -> if (sz <= TagCodecLimits.MAX_METADATA_BYTES) {
                    val buf = ByteArray(sz.toInt())
                    raf.readFully(buf)
                    parseMatroskaTags(buf, map)
                    if (map.isNotEmpty()) hasTagsElem = true
                }
            }
            pos = next
        }

        buildMatroskaFastTags(map, hasTagsElem, info, trackSpec)
    }

    /** Stream-based Matroska / WebM / MKA header reader (for SAF, SMB, WebDAV). */
    fun readMatroskaStream(stream: java.io.InputStream): FastTags? {
        val buf = ByteArray(512 * 1024)
        var total = 0
        while (total < buf.size) {
            val n = stream.read(buf, total, buf.size - total)
            if (n <= 0) break
            total += n
        }
        if (total < 16) return null
        val data = if (total == buf.size) buf else buf.copyOf(total)
        val ebml = readEbmlId(data, 0) ?: return null
        if (ebml.first != 0x1A45DFA3L) return null
        val ebmlSz = readEbmlSize(data, ebml.second) ?: return null
        if (ebmlSz.first < 0L) return null
        val segStart = ebmlSz.second + ebmlSz.first.toInt()
        if (segStart < 0 || segStart + 5 > data.size) return null
        val seg = readEbmlId(data, segStart) ?: return null
        if (seg.first != 0x18538067L) return null
        val segSz = readEbmlSize(data, seg.second) ?: return null
        val segEnd = if (segSz.first < 0L) data.size else minOf(data.size, segSz.second + segSz.first.coerceAtMost(data.size.toLong()).toInt())

        val map = HashMap<String, String>()
        var hasTagsElem = false
        var info = MatroskaInfo()
        var trackSpec = MatroskaTrackSpec()
        var pos = segSz.second
        var elems = 0
        while (pos < segEnd && ++elems <= 4096) {
            val id = readEbmlId(data, pos) ?: break
            val sz = readEbmlSize(data, id.second) ?: break
            if (sz.first < 0L) break
            val payloadStart = sz.second
            val payloadEnd = payloadStart + sz.first.coerceAtMost((segEnd - payloadStart).toLong()).toInt()
            if (payloadStart >= segEnd) break
            val complete = payloadStart + sz.first <= segEnd.toLong()
            when (id.first) {
                0x1549A966L -> if (complete && sz.first in 1L..262_144L) {
                    info = parseMatroskaInfo(data.copyOfRange(payloadStart, payloadEnd))
                }
                0x1654AE6BL -> if (complete && sz.first in 1L..524_288L) {
                    trackSpec = parseMatroskaTracks(data.copyOfRange(payloadStart, payloadEnd))
                }
                0x1254C367L -> if (complete && sz.first <= TagCodecLimits.MAX_METADATA_BYTES) {
                    parseMatroskaTags(data.copyOfRange(payloadStart, payloadEnd), map)
                    if (map.isNotEmpty()) hasTagsElem = true
                }
                0x1F43B675L -> break // Reached Cluster (audio payload); stop scanning header stream.
            }
            if (!complete) break
            pos = payloadEnd
        }
        return buildMatroskaFastTags(map, hasTagsElem, info, trackSpec)
    }

    private data class MatroskaInfo(
        val durationMs: Long? = null,
        val title: String? = null,
    )

    private data class MatroskaTrackSpec(
        val codec: String? = null,
        val isLossless: Boolean? = null,
        val sampleRateHz: Int? = null,
        val bitsPerSample: Int? = null,
        val channels: Int? = null,
        val hasVideoTrack: Boolean? = null,
    )

    private fun buildMatroskaFastTags(
        map: Map<String, String>,
        hasTagsElem: Boolean,
        info: MatroskaInfo,
        trackSpec: MatroskaTrackSpec,
    ): FastTags? {
        if (!hasTagsElem && info.durationMs == null && trackSpec.sampleRateHz == null &&
            trackSpec.codec == null && trackSpec.hasVideoTrack == null
        ) return null
        val mTitle = map["TITLE"] ?: info.title
        val mArtist = map["ARTIST"]
        val mAlbum = map["ALBUM"]
        val mAlbumArtist = map["ALBUM_ARTIST"] ?: map["ALBUMARTIST"]
        val mTitleSort = map["TITLESORT"] ?: map["TITLE_SORT"] ?: map["SORT_WITH"]
        val mArtistSort = map["ARTISTSORT"] ?: map["ARTIST_SORT"]
        val mAlbumSort = map["ALBUMSORT"] ?: map["ALBUM_SORT"]
        val mAlbumArtistSort = map["ALBUMARTISTSORT"] ?: map["ALBUM_ARTIST_SORT"] ?: map["ALBUM ARTIST SORT"]
        val mTrack = FastAudioTagReader.parseNumber(map["PART_NUMBER"] ?: map["TRACK"])
        val mDisc = FastAudioTagReader.parseNumber(map["DISCNUMBER"] ?: map["DISC"])
        val mGenre = map["GENRE"]
        val mYear = FastAudioTagReader.parseYear(
            map["DATE_RELEASED"] ?: map["DATE_RECORDED"] ?: map["ORIGINAL_DATE"]
                ?: map["RELEASE_DATE"] ?: map["DATE"] ?: map["YEAR"],
        )
        val mRgTrack = FastAudioTagReader.parseReplayGainDb(map["REPLAYGAIN_TRACK_GAIN"])
        val mRgAlbum = FastAudioTagReader.parseReplayGainDb(map["REPLAYGAIN_ALBUM_GAIN"])
        val mRgTrackPeak = FastAudioTagReader.parseReplayGainPeak(map["REPLAYGAIN_TRACK_PEAK"])
        val mRgAlbumPeak = FastAudioTagReader.parseReplayGainPeak(map["REPLAYGAIN_ALBUM_PEAK"])
        val hasParsedMatroskaTag = hasTagsElem && (
            map["TITLE"] != null || mArtist != null || mAlbum != null || mAlbumArtist != null ||
                mTitleSort != null || mArtistSort != null || mAlbumSort != null || mAlbumArtistSort != null ||
                mTrack != null || mDisc != null || mGenre != null || mYear != null ||
                mRgTrack != null || mRgAlbum != null || mRgTrackPeak != null || mRgAlbumPeak != null
            )
        return FastTags(
            title = mTitle,
            artist = mArtist,
            album = mAlbum,
            albumArtist = mAlbumArtist,
            titleSort = mTitleSort,
            artistSort = mArtistSort,
            albumSort = mAlbumSort,
            albumArtistSort = mAlbumArtistSort,
            durationMs = info.durationMs,
            trackNumber = mTrack,
            discNumber = mDisc,
            sampleRateHz = trackSpec.sampleRateHz,
            bitsPerSample = trackSpec.bitsPerSample,
            channels = trackSpec.channels,
            genre = mGenre,
            year = mYear,
            replayGainTrackDb = mRgTrack,
            replayGainAlbumDb = mRgAlbum,
            replayGainTrackPeak = mRgTrackPeak,
            replayGainAlbumPeak = mRgAlbumPeak,
            hasMetadataBlock = hasParsedMatroskaTag,
            codec = trackSpec.codec,
            isLossless = trackSpec.isLossless,
            hasVideoTrack = trackSpec.hasVideoTrack,
        )
    }

    private fun readEbmlId(buf: ByteArray, off: Int): Pair<Long, Int>? {
        if (off >= buf.size) return null
        val first = buf[off].toInt() and 0xFF
        var w = 1
        var mask = 0x80
        while (mask != 0 && (first and mask) == 0) { mask = mask shr 1; w++ }
        if (mask == 0 || w > 4 || off + w > buf.size) return null
        var v = first.toLong()
        for (i in 1 until w) v = (v shl 8) or (buf[off + i].toLong() and 0xFF)
        return v to (off + w)
    }

    private fun readEbmlSize(buf: ByteArray, off: Int): Pair<Long, Int>? {
        if (off >= buf.size) return null
        val first = buf[off].toInt() and 0xFF
        var w = 1
        var mask = 0x80
        while (mask != 0 && (first and mask) == 0) { mask = mask shr 1; w++ }
        if (mask == 0 || w > 8 || off + w > buf.size) return null
        var v = (first and (mask - 1)).toLong()
        for (i in 1 until w) v = (v shl 8) or (buf[off + i].toLong() and 0xFF)
        val maxVal = (1L shl (7 * w)) - 1L
        return (if (v == maxVal) -1L else v) to (off + w)
    }

    private fun readEbmlUint(buf: ByteArray, off: Int, len: Int): Long {
        var v = 0L
        for (i in 0 until minOf(len, 8)) {
            v = (v shl 8) or (buf[off + i].toLong() and 0xFF)
        }
        return v
    }

    private fun readEbmlFloat(buf: ByteArray, off: Int, len: Int): Double? = when (len) {
        4 -> java.lang.Float.intBitsToFloat(TagIo.be32(buf, off)).toDouble().takeIf { it.isFinite() }
        8 -> {
            var bits = 0L
            for (i in 0 until 8) bits = (bits shl 8) or (buf[off + i].toLong() and 0xFF)
            java.lang.Double.longBitsToDouble(bits).takeIf { it.isFinite() }
        }
        else -> null
    }

    private fun parseMatroskaInfo(buf: ByteArray): MatroskaInfo {
        var timestampScale = 1_000_000L
        var durationTicks: Double? = null
        var title: String? = null
        var pos = 0
        while (pos < buf.size) {
            val id = readEbmlId(buf, pos) ?: break
            val sz = readEbmlSize(buf, id.second) ?: break
            if (sz.first !in 0L..(buf.size - sz.second).toLong()) break
            val len = sz.first.toInt()
            when (id.first) {
                0x2AD7B1L -> readEbmlUint(buf, sz.second, len).takeIf { it > 0L }?.let { timestampScale = it }
                0x4489L -> readEbmlFloat(buf, sz.second, len)?.takeIf { it > 0.0 }?.let { durationTicks = it }
                0x7BA9L -> if (len in 1..4096) {
                    title = String(buf, sz.second, len, Charsets.UTF_8)
                        .trim { it == '\u0000' || it.isWhitespace() }
                        .takeIf { it.isNotEmpty() }
                }
            }
            pos = sz.second + len
        }
        val durationMs = durationTicks?.let { ticks ->
            ((ticks * timestampScale.toDouble()) / 1_000_000.0).toLong().takeIf { it > 0L }
        }
        return MatroskaInfo(durationMs = durationMs, title = title)
    }

    private fun parseMatroskaTracks(buf: ByteArray): MatroskaTrackSpec {
        var sawVideo = false
        var sawAudio = false
        var bestCodec: String? = null
        var bestLossless: Boolean? = null
        var bestSr: Int? = null
        var bestBps: Int? = null
        var bestCh: Int? = null

        var pos = 0
        while (pos < buf.size) {
            val id = readEbmlId(buf, pos) ?: break
            val sz = readEbmlSize(buf, id.second) ?: break
            if (sz.first !in 0L..(buf.size - sz.second).toLong()) break
            val len = sz.first.toInt()
            if (id.first == 0xAEL) { // TrackEntry
                var trackType = 0L
                var codecId: String? = null
                var codecPrivate: ByteArray? = null
                var sr: Int? = null
                var outSr: Int? = null
                var ch: Int? = null
                var bps: Int? = null

                var tp = sz.second
                val te = sz.second + len
                while (tp < te) {
                    val tid = readEbmlId(buf, tp) ?: break
                    val tsz = readEbmlSize(buf, tid.second) ?: break
                    if (tsz.first !in 0L..(te - tsz.second).toLong()) break
                    val tlen = tsz.first.toInt()
                    when (tid.first) {
                        0x83L -> trackType = readEbmlUint(buf, tsz.second, tlen)
                        0x86L -> codecId = String(buf, tsz.second, tlen, Charsets.UTF_8).trim { it == '\u0000' || it.isWhitespace() }
                        0x63A2L -> if (tlen in 1..65_536) codecPrivate = buf.copyOfRange(tsz.second, tsz.second + tlen)
                        0xE1L -> { // Audio
                            var ap = tsz.second
                            val ae = tsz.second + tlen
                            while (ap < ae) {
                                val aid = readEbmlId(buf, ap) ?: break
                                val asz = readEbmlSize(buf, aid.second) ?: break
                                if (asz.first !in 0L..(ae - asz.second).toLong()) break
                                val alen = asz.first.toInt()
                                when (aid.first) {
                                    0xB5L -> readEbmlFloat(buf, asz.second, alen)?.toInt()?.takeIf { it in 8_000..768_000 }?.let { sr = it }
                                    0x78B5L -> readEbmlFloat(buf, asz.second, alen)?.toInt()?.takeIf { it in 8_000..768_000 }?.let { outSr = it }
                                    0x9FL -> readEbmlUint(buf, asz.second, alen).toInt().takeIf { it in 1..16 }?.let { ch = it }
                                    0x6264L -> readEbmlUint(buf, asz.second, alen).toInt().takeIf { it in 1..64 }?.let { bps = it }
                                }
                                ap = asz.second + alen
                            }
                        }
                    }
                    tp = tsz.second + tlen
                }

                when (trackType) {
                    1L -> sawVideo = true
                    2L -> {
                        sawAudio = true
                        if (bestCodec == null) {
                            val mapped: Pair<String, Boolean>? = when {
                                codecId == "A_FLAC" -> "FLAC" to true
                                codecId == "A_ALAC" -> "ALAC" to true
                                codecId?.startsWith("A_PCM/") == true -> "PCM" to true
                                codecId == "A_TRUEHD" -> "TRUEHD" to true
                                codecId == "A_OPUS" -> "OPUS" to false
                                codecId == "A_VORBIS" -> "VORBIS" to false
                                codecId?.startsWith("A_AAC") == true -> "AAC" to false
                                codecId == "A_MPEG/L3" -> "MP3" to false
                                codecId == "A_MPEG/L2" -> "MP2" to false
                                codecId == "A_AC3" -> "AC3" to false
                                codecId == "A_EAC3" -> "EAC3" to false
                                codecId?.startsWith("A_DTS") == true -> "DTS" to false
                                else -> null
                            }
                            bestCodec = mapped?.first
                            bestLossless = mapped?.second
                            var resolvedSr = outSr ?: sr
                            var resolvedCh = ch
                            var resolvedBps = bps
                            // Inspect FLAC STREAMINFO or ALAC SpecificConfig in CodecPrivate when BitDepth/SR is omitted.
                            val cp = codecPrivate
                            if (codecId == "A_FLAC" && cp != null && cp.size >= 42 &&
                                cp[0] == 'f'.code.toByte() && cp[1] == 'L'.code.toByte() &&
                                cp[2] == 'a'.code.toByte() && cp[3] == 'C'.code.toByte()
                            ) {
                                val si = 8
                                val flacSr = ((cp[si + 10].toInt() and 0xFF) shl 12) or
                                    ((cp[si + 11].toInt() and 0xFF) shl 4) or
                                    ((cp[si + 12].toInt() and 0xF0) ushr 4)
                                val flacCh = ((cp[si + 12].toInt() and 0x0E) ushr 1) + 1
                                val flacBps = (((cp[si + 12].toInt() and 0x01) shl 4) or ((cp[si + 13].toInt() and 0xF0) ushr 4)) + 1
                                if (flacSr in 8_000..768_000) resolvedSr = flacSr
                                if (flacCh in 1..16) resolvedCh = flacCh
                                if (flacBps in 1..64) resolvedBps = flacBps
                            } else if (codecId == "A_ALAC" && cp != null && cp.size >= 24) {
                                val off = if (cp.size >= 36 && String(cp, 4, 4, Charsets.ISO_8859_1) == "alac") 12 else 0
                                if (off + 24 <= cp.size) {
                                    val alacBps = cp[off + 5].toInt() and 0xFF
                                    val alacCh = cp[off + 9].toInt() and 0xFF
                                    val alacSr = TagIo.be32(cp, off + 20)
                                    if (alacBps in 8..64) resolvedBps = alacBps
                                    if (alacCh in 1..16) resolvedCh = alacCh
                                    if (alacSr in 8_000..768_000) resolvedSr = alacSr
                                }
                            } else if (codecId == "A_OPUS" && resolvedSr == null) {
                                resolvedSr = 48_000
                            }
                            bestSr = resolvedSr
                            bestBps = resolvedBps
                            bestCh = resolvedCh
                        }
                    }
                }
            }
            pos = sz.second + len
        }
        val hasVideo: Boolean? = when {
            sawVideo -> true
            sawAudio -> false
            else -> null
        }
        return MatroskaTrackSpec(
            codec = bestCodec,
            isLossless = bestLossless,
            sampleRateHz = bestSr,
            bitsPerSample = bestBps,
            channels = bestCh,
            hasVideoTrack = hasVideo,
        )
    }

    private fun parseMatroskaTags(buf: ByteArray, out: MutableMap<String, String>) {
        fun readId(off: Int): Pair<Long, Int>? {
            if (off >= buf.size) return null
            val first = buf[off].toInt() and 0xFF
            var w = 1
            var mask = 0x80
            while (mask != 0 && (first and mask) == 0) { mask = mask shr 1; w++ }
            if (mask == 0 || w > 4 || off + w > buf.size) return null
            var v = first.toLong()
            for (i in 1 until w) v = (v shl 8) or (buf[off + i].toLong() and 0xFF)
            return v to w
        }
        fun readSz(off: Int): Pair<Long, Int>? {
            if (off >= buf.size) return null
            val first = buf[off].toInt() and 0xFF
            var w = 1
            var mask = 0x80
            while (mask != 0 && (first and mask) == 0) { mask = mask shr 1; w++ }
            if (mask == 0 || w > 8 || off + w > buf.size) return null
            var v = (first and (mask - 1)).toLong()
            for (i in 1 until w) v = (v shl 8) or (buf[off + i].toLong() and 0xFF)
            return v to w
        }

        fun walk(start: Int, end: Int, depth: Int) {
            if (depth > 4) return
            var p = start
            while (p < end) {
                val (id, iw) = readId(p) ?: break
                p += iw
                val (sz, sw) = readSz(p) ?: break
                p += sw
                if (sz < 0L || p + sz > end) break
                val childEnd = p + sz.toInt()
                when (id) {
                    0x7373L -> walk(p, childEnd, depth + 1) // Tag
                    0x67C8L -> { // SimpleTag
                        var sp = p
                        var name: String? = null
                        var value: String? = null
                        while (sp < childEnd) {
                            val (sid, siw) = readId(sp) ?: break
                            sp += siw
                            val (ssz, ssw) = readSz(sp) ?: break
                            sp += ssw
                            if (ssz < 0L || sp + ssz > childEnd) break
                            val se = sp + ssz.toInt()
                            when (sid) {
                                0x45A3L -> name = String(buf, sp, ssz.toInt(), Charsets.UTF_8).uppercase(Locale.ROOT)
                                0x4487L -> value = String(buf, sp, ssz.toInt(), Charsets.UTF_8).trim()
                            }
                            sp = se
                        }
                        if (!name.isNullOrBlank() && !value.isNullOrEmpty()) {
                            out[name] = value
                        }
                    }
                }
                p = childEnd
            }
        }
        walk(0, buf.size, 0)
    }

    private fun startsWith(data: ByteArray, prefix: ByteArray): Boolean {
        if (data.size < prefix.size) return false
        for (i in prefix.indices) if (data[i] != prefix[i]) return false
        return true
    }
}
