package com.music.bitchord.data

import java.util.Locale

/**
 * Single source of truth for audio file extensions and codec-aware format labels
 * across Local Music scanning (MediaStore / filesystem / SAF), Downloads,
 * FileWatcher, SMB, WebDAV, tag probing, and direct-file playback URI routing.
 */
object AudioFileFormats {

    /**
     * All playable / indexable audio extensions across Local, Downloads, SMB, and WebDAV.
     * Deliberately excludes unplayable legacy containers (`.wma`, `.tta`, `.caf`, `.mpc`)
     * that lack demuxers/decoders in the bundled Media3 + FFmpeg pipeline.
     */
    val SCAN_EXTENSIONS: Set<String> = setOf(
        "mp3", "mp2",
        "m4a", "m4b", "mp4", "alac",
        "flac", "wav",
        "aiff", "aif", "aifc",
        "ogg", "oga", "opus", "aac",
        "mka", "webm",
        "dsf", "dff",
        "wv", "ape",
        "ac3", "eac3", "dts",
        "amr", "3gp",
    )

    /** Container extensions that can carry a video track and require audio-only verification. */
    val POSSIBLE_VIDEO_EXTENSIONS: Set<String> = setOf("mp4", "webm", "3gp")

    /**
     * Audio extensions for remote NAS / cloud libraries (SMB, WebDAV) where full video-track
     * probing on every file is impractical — excludes video-heavy `.mp4` and `.3gp`.
     */
    val REMOTE_AUDIO_EXTENSIONS: Set<String> = SCAN_EXTENSIONS - setOf("mp4", "3gp")

    /** Extensions whose container is inherently lossless regardless of inner codec tag. */
    val LOSSLESS_EXTENSIONS: Set<String> = setOf(
        "flac", "wav", "aiff", "aif", "aifc", "wv", "ape", "alac", "dsf", "dff",
    )

    /** Uppercase codec tokens (from MP4 `stsd` or Matroska `Tracks`) that represent lossless audio. */
    val LOSSLESS_CODECS: Set<String> = setOf(
        "ALAC", "FLAC", "PCM", "LPCM", "WAV", "AIFF", "DSD", "WV", "APE", "TRUEHD", "MLP",
    )

    /** Generic multi-codec container extensions whose display format should prefer the detected codec. */
    private val GENERIC_CONTAINER_EXTENSIONS: Set<String> = setOf(
        "m4a", "m4b", "mp4", "mka", "webm", "ogg", "oga",
    )

    /** Extensions with native fast binary header/tag readers in [FastAudioTagReader]. */
    val FAST_HEADER_EXTENSIONS: Set<String> = setOf(
        "flac", "wav", "aiff", "aif", "aifc",
        "dsf", "dff",
        "alac", "m4a", "m4b", "mp4", "aac",
        "mp3", "mp2",
        "ogg", "oga", "opus",
        "wv", "ape",
        "webm", "mka",
    )

    /** Playlist extensions watched alongside audio files by [LocalLibraryWatcher]. */
    val PLAYLIST_EXTENSIONS: Set<String> = setOf("m3u", "m3u8", "pls", "cue", "xspf", "wpl")

    val WATCHED_MEDIA_EXTENSIONS: Set<String> = SCAN_EXTENSIONS + PLAYLIST_EXTENSIONS

    /**
     * Containers whose headers/tags require backward seeking (`content://` ContentDataSource
     * is unreliable for backward seeks; direct `file://` URI works cleanly when readable).
     */
    val DIRECT_FILE_URI_EXTENSIONS: Set<String> = setOf(
        "m4a", "m4b", "m4p", "mp4", "aac", "3ga", "3gp", "3gpp",
        "alac", "amr", "awb", "wma",
        "flac",
        "aif", "aiff", "aifc",
        "mka", "webm",
        "ac3", "eac3", "dts",
        "dsf", "dff",
        "wv", "ape",
    )

    fun extensionOf(nameOrPath: String?): String =
        nameOrPath?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.substringAfterLast('.', "")
            ?.lowercase(Locale.ROOT)
            .orEmpty()

    fun isAudioFileName(name: String): Boolean = extensionOf(name) in SCAN_EXTENSIONS

    fun isLossless(extension: String?, codec: String? = null, isLosslessHint: Boolean? = null): Boolean {
        if (isLosslessHint == true) return true
        val normCodec = codec?.trim()?.uppercase(Locale.ROOT)
        if (normCodec != null && normCodec in LOSSLESS_CODECS) return true
        val ext = extension?.trim()?.lowercase(Locale.ROOT)?.trimStart('.')
        return ext != null && ext in LOSSLESS_EXTENSIONS
    }

    /**
     * Resolves the user-facing format badge (e.g. `"ALAC"` instead of `"M4A"`, `"FLAC"` instead of `"MKA"`)
     * when a generic container carries a lossless inner codec. Lossy containers keep their container
     * label (`M4A`, `MKA`, `OGG`) so downstream consumers are never surprised.
     */
    fun displayFormat(extension: String?, codec: String? = null): String? {
        val ext = extension?.trim()?.lowercase(Locale.ROOT)?.trimStart('.').orEmpty()
        val normCodec = codec?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        if (normCodec != null && normCodec in LOSSLESS_CODECS && (ext.isEmpty() || ext in GENERIC_CONTAINER_EXTENSIONS)) {
            return normCodec
        }
        return when (ext) {
            "aif", "aiff" -> "AIFF"
            "aifc" -> "AIFC"
            "" -> normCodec
            else -> ext.uppercase(Locale.ROOT)
        }
    }
}
