package com.music.bitchord.data.remote

import com.music.bitchord.data.AudioFileFormats
import com.music.bitchord.data.FastAudioTagReader
import com.music.bitchord.data.model.Song
import java.util.Locale

/**
 * Shared path-based fallback metadata inference and [FastAudioTagReader.FastTags]
 * merge logic for remote libraries (SMB & WebDAV).
 */
internal object RemoteTagMetadata {

    private const val UNKNOWN_ARTIST = "Unknown Artist"

    private val DISC_FOLDER_REGEX = Regex(
        "^(?:cd|disc|disk)[\\s._-]*0*([1-9]\\d?)(?:$|\\s*[-–—_:(\\[].*)$",
        RegexOption.IGNORE_CASE,
    )
    private val DISC_TRACK_PREFIX_REGEX = Regex("^(\\d{1,2})-(\\d{2})\\s*[-._\\s]+(.+)$")
    // Require either an explicit separator (`.`, `-`, `_`) or a zero-padded 2-digit prefix (`01 Title`)
    // so song titles starting with a number (`21 Guns`, `7 Rings`) are never stripped as track numbers.
    private val TRACK_PREFIX_REGEX = Regex("^(?:(\\d{1,2})\\s*[.\\-_]\\s*|0(\\d)\\s+)(.+)$")

    data class PathMetadata(
        val title: String,
        val artist: String?,
        val albumArtist: String?,
        val albumName: String?,
        val trackNumber: Int?,
        val discNumber: Int?,
    )

    /**
     * Infers fallback metadata from a share/server-relative [path] (e.g.
     * `Artist/Album/01 - Track.flac` or `Artist/Album/Disc 1/02 Track.flac`)
     * when embedded audio tags are missing.
     */
    fun inferPathMetadata(path: String, basePath: String = ""): PathMetadata {
        val normalizedPath = path.replace('\\', '/').trim('/')
        val normalizedBase = basePath.replace('\\', '/').trim('/')
        val relative = if (
            normalizedBase.isNotEmpty() &&
            normalizedPath.startsWith("$normalizedBase/", ignoreCase = true)
        ) {
            normalizedPath.substring(normalizedBase.length + 1)
        } else {
            normalizedPath
        }
        val segments = relative.split('/').filter { it.isNotBlank() }
        val fileName = segments.lastOrNull().orEmpty()
        val stem = fileName.substringBeforeLast('.', fileName).trim()

        var discFromFile: Int? = null
        var trackNumber: Int? = null
        var remainder = stem
        val discTrackMatch = DISC_TRACK_PREFIX_REGEX.matchEntire(stem)
        if (discTrackMatch != null) {
            discFromFile = discTrackMatch.groupValues[1].toIntOrNull()?.takeIf { it > 0 }
            trackNumber = discTrackMatch.groupValues[2].toIntOrNull()?.takeIf { it > 0 }
            remainder = discTrackMatch.groupValues[3].trim()
        } else {
            val trackMatch = TRACK_PREFIX_REGEX.matchEntire(stem)
            if (trackMatch != null) {
                val rawNum = trackMatch.groupValues[1].ifEmpty { trackMatch.groupValues[2] }
                trackNumber = rawNum.toIntOrNull()?.takeIf { it > 0 }
                remainder = trackMatch.groupValues[3].trim()
            }
        }

        val dashIndex = remainder.indexOf(" - ")
        val fileArtist: String?
        val title: String
        if (dashIndex > 0) {
            val left = remainder.substring(0, dashIndex).trim()
            val right = remainder.substring(dashIndex + 3).trim()
            if (left.isNotEmpty() && right.isNotEmpty() && left.toIntOrNull() == null) {
                fileArtist = left
                title = right
            } else {
                fileArtist = null
                title = remainder.ifBlank { stem }
            }
        } else {
            fileArtist = null
            title = remainder.ifBlank { stem }
        }

        val dirs = if (segments.size > 1) segments.dropLast(1) else emptyList()
        var discFromFolder: Int? = null
        var albumName: String? = null
        var folderArtist: String? = null
        if (dirs.isNotEmpty()) {
            val lastDir = dirs.last()
            val discMatch = DISC_FOLDER_REGEX.matchEntire(lastDir)
            if (discMatch != null) {
                discFromFolder = discMatch.groupValues[1].toIntOrNull()?.takeIf { it > 0 }
                albumName = dirs.getOrNull(dirs.size - 2)?.trim()?.takeIf { it.isNotBlank() }
                folderArtist = dirs.getOrNull(dirs.size - 3)?.trim()?.takeIf { it.isNotBlank() }
            } else {
                albumName = lastDir.trim().takeIf { it.isNotBlank() }
                folderArtist = dirs.getOrNull(dirs.size - 2)?.trim()?.takeIf { it.isNotBlank() }
            }
        }

        val artist = fileArtist ?: folderArtist
        val albumArtist = folderArtist ?: fileArtist
        return PathMetadata(
            title = title,
            artist = artist,
            albumArtist = albumArtist,
            albumName = albumName,
            trackNumber = trackNumber,
            discNumber = discFromFile ?: discFromFolder,
        )
    }

    /**
     * Merges parsed [fastTags] with [inferred] path metadata onto [baseSong],
     * populating duration, track/disc numbers, Hi-Res specs, genre, year, and ReplayGain.
     */
    fun mergeRemoteTags(
        baseSong: Song,
        extension: String,
        inferred: PathMetadata,
        fileSizeBytes: Long,
        coverUrl: String?,
        fastTags: FastAudioTagReader.FastTags?,
        lastModifiedMs: Long = 0L,
    ): Song {
        val ext = extension.lowercase(Locale.ROOT)
        val formatLabel = AudioFileFormats.displayFormat(ext, fastTags?.codec)

        val title = fastTags?.title.cleanTag() ?: inferred.title.ifBlank { baseSong.title }
        val artist = fastTags?.artist.cleanTag() ?: inferred.artist ?: UNKNOWN_ARTIST
        val albumArtist = fastTags?.albumArtist.cleanTag()
            ?: inferred.albumArtist
            ?: fastTags?.artist.cleanTag()
        val albumName = fastTags?.album.cleanTag() ?: inferred.albumName
        val trackNumber = fastTags?.trackNumber?.takeIf { it > 0 } ?: inferred.trackNumber
        val discNumber = fastTags?.discNumber?.takeIf { it > 0 } ?: inferred.discNumber
        val durationText = fastTags?.durationMs?.takeIf { it > 0L }?.let(::formatDuration)
        val sr = fastTags?.sampleRateHz
        val bps = fastTags?.bitsPerSample
        val ch = fastTags?.channels
        val hiRes = FastAudioTagReader.isHiResAudio(ext, sr, bps, fastTags?.codec, fastTags?.isLossless)
        val genre = fastTags?.genre.cleanTag()
        val year = fastTags?.year?.takeIf { it in 1000..2999 }
        val modSec = lastModifiedMs.takeIf { it > 0L }?.div(1_000L)

        return baseSong.copy(
            title = title,
            artist = artist,
            albumName = albumName,
            localAlbumArtist = albumArtist,
            trackNumber = trackNumber,
            localDiscNumber = discNumber,
            durationText = durationText,
            thumbnailUrl = coverUrl,
            localDateAddedSeconds = modSec ?: baseSong.localDateAddedSeconds,
            localDateModifiedSeconds = modSec ?: baseSong.localDateModifiedSeconds,
            sourceHiRes = hiRes,
            localSampleRateHz = sr,
            localBitsPerSample = bps,
            localChannels = ch,
            localFormat = formatLabel,
            localFileSizeBytes = fileSizeBytes.takeIf { it > 0L },
            localGenre = genre,
            localYear = year,
            localReplayGainTrackDb = fastTags?.replayGainTrackDb,
            localReplayGainAlbumDb = fastTags?.replayGainAlbumDb,
            localReplayGainTrackPeak = fastTags?.replayGainTrackPeak,
            localReplayGainAlbumPeak = fastTags?.replayGainAlbumPeak,
        )
    }

    private fun String?.cleanTag(): String? {
        val trimmed = this?.trim() ?: return null
        if (trimmed.isEmpty() ||
            trimmed.equals("<unknown>", ignoreCase = true) ||
            trimmed.equals("null", ignoreCase = true)
        ) {
            return null
        }
        return trimmed
    }

    private fun formatDuration(ms: Long): String {
        val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) "%d:%02d:%02d".format(Locale.US, hours, minutes, seconds)
        else "%d:%02d".format(Locale.US, minutes, seconds)
    }
}
