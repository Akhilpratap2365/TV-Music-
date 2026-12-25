package com.music.bitchord.data.tags

import java.io.File
import java.io.FileInputStream
import java.util.Locale

/**
 * Single registry routing audio files to the matching pure-Kotlin streaming [AudioTagCodec].
 *
 * Inspects container magic bytes before falling back to extension so misnamed files
 * (e.g. MP4-wrapped `.aac` vs raw ADTS `.aac`, `.ogg` carrying Opus vs Vorbis) route accurately
 * and never corrupt an unrecognized container.
 */
internal object AudioTagCodecRegistry {

    val SUPPORTED_EXTENSIONS: Set<String> = setOf(
        "flac",
        "mp3",
        "m4a", "mp4", "alac", "m4b", "aac",
        "ogg", "oga", "opus",
        "wav",
        "aiff", "aif", "aifc",
        "dsf", "dff",
        "wv", "ape",
        "webm", "mka",
    )

    fun supportsExtension(ext: String?): Boolean =
        ext?.lowercase(Locale.ROOT)?.trimStart('.') in SUPPORTED_EXTENSIONS

    /** Resolves the right [AudioTagCodec] using container magic first, then extension hint. */
    fun resolve(file: File, extensionHint: String? = null): AudioTagCodec? {
        val header = ByteArray(16)
        val read = runCatching {
            FileInputStream(file).use { TagIo.readUpTo(it, header) }
        }.getOrDefault(0)

        if (read >= 4) {
            val s0 = String(header, 0, 4, Charsets.ISO_8859_1)
            when {
                s0 == "fLaC" -> return FlacTagCodec
                s0 == "OggS" -> return OggTagCodec
                s0 == "RIFF" && read >= 12 && String(header, 8, 4, Charsets.ISO_8859_1) == "WAVE" -> return WavTagCodec
                s0 == "FORM" && read >= 12 &&
                    (String(header, 8, 4, Charsets.ISO_8859_1) == "AIFF" || String(header, 8, 4, Charsets.ISO_8859_1) == "AIFC") -> return AiffTagCodec
                s0 == "DSD " -> return DsfTagCodec
                s0 == "FRM8" && read >= 16 && String(header, 12, 4, Charsets.ISO_8859_1) == "DSD " -> return DffTagCodec
                s0 == "wvpk" || s0 == "MAC " -> return ApeV2TagCodec
                header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
                    header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte() -> return MatroskaTagCodec
                read >= 8 && (String(header, 4, 4, Charsets.ISO_8859_1) == "ftyp" ||
                    String(header, 4, 4, Charsets.ISO_8859_1) == "moov" ||
                    String(header, 4, 4, Charsets.ISO_8859_1) == "mdat" ||
                    String(header, 4, 4, Charsets.ISO_8859_1) == "free") -> return Mp4StreamingTagCodec
                header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte() -> {
                    val ext = (extensionHint ?: file.extension).lowercase(Locale.ROOT)
                    if (ext == "mp3" || ext == "aac" || ext.isBlank()) return Id3TagCodec
                }
            }
        }

        return when ((extensionHint ?: file.extension).lowercase(Locale.ROOT)) {
            "flac" -> FlacTagCodec
            "mp3", "aac" -> Id3TagCodec
            "m4a", "mp4", "alac", "m4b" -> Mp4StreamingTagCodec
            "ogg", "oga", "opus" -> OggTagCodec
            "wav" -> WavTagCodec
            "aiff", "aif", "aifc" -> AiffTagCodec
            "dsf" -> DsfTagCodec
            "dff" -> DffTagCodec
            "wv", "ape" -> ApeV2TagCodec
            "webm", "mka" -> MatroskaTagCodec
            else -> null
        }
    }
}
