package com.music.bitchord.data.model

/**
 * Where a track's Like / Add-to-Playlist mutation belongs.
 *
 * Single source of truth shared across Phone UI, Notification/Widget/Wear/Auto,
 * Android TV, and Queue multi-select so menus never offer actions that route to
 * the wrong store or send bogus IDs to YouTube Music.
 */
enum class TrackMutationTarget {
    YOUTUBE,
    OFFLINE,
    NONE,
}

/**
 * True when a raw [videoId] string is a valid YouTube Music identifier rather than
 * a local/SMB/WebDAV URI, internal `local:` id, or unresolved Spotify placeholder.
 */
fun String.isYouTubeVideoId(): Boolean =
    isNotBlank() &&
        !startsWith(SPOTIFY_PENDING_PREFIX) &&
        !startsWith(SPOTIFY_MISSING_PREFIX) &&
        !startsWith("src:") &&
        !startsWith("content://") &&
        !startsWith("file://") &&
        !startsWith("smb:") &&
        !startsWith("webdav:") &&
        !startsWith("jellyfin:") &&
        !startsWith("local:")

/**
 * True for tracks that do not represent a real YouTube Music video id:
 * device/SAF files, SMB/WebDAV network shares, split `.cue` tracks, internal
 * `local:` placeholders, and unresolved/missing Spotify placeholders.
 */
fun Song.isNonYouTubeTrack(): Boolean =
    !videoId.isYouTubeVideoId() ||
        clipStartMs != null ||
        clipEndMs != null

/** True when [videoId] is a real YouTube Music identifier suitable for InnerTube APIs. */
fun Song.hasYouTubeIdentity(): Boolean = !isNonYouTubeTrack()

/**
 * Resolves where Like / Add-to-Playlist actions for this track should go:
 * - Unresolved Spotify placeholders (`sp:` / `sp-miss:`) and blank IDs -> [TrackMutationTarget.NONE].
 * - Device files, split `.cue` tracks, SMB, and WebDAV files -> [TrackMutationTarget.OFFLINE]
 *   when backed by a [localUri], otherwise [TrackMutationTarget.NONE].
 * - Real YouTube Music tracks (streaming, matched Spotify, or downloaded YouTube tracks):
 *   sync with [TrackMutationTarget.YOUTUBE] while signed in and online (`!localOnlyMode`);
 *   fall back to [TrackMutationTarget.OFFLINE] for downloaded copies (`localUri != null`) when
 *   signed out or in `LOCAL_ONLY` mode; otherwise [TrackMutationTarget.NONE].
 */
fun Song.resolveMutationTarget(
    signedIn: Boolean,
    localOnlyMode: Boolean,
): TrackMutationTarget {
    if (videoId.isBlank() || isUnresolvedSpotify) return TrackMutationTarget.NONE
    if (isNonYouTubeTrack()) {
        return if (!localUri.isNullOrBlank()) TrackMutationTarget.OFFLINE else TrackMutationTarget.NONE
    }
    if (signedIn && !localOnlyMode) return TrackMutationTarget.YOUTUBE
    return if (!localUri.isNullOrBlank()) TrackMutationTarget.OFFLINE else TrackMutationTarget.NONE
}
