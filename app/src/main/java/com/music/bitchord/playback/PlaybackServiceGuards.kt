package com.music.bitchord.playback

import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSessionService
import com.music.bitchord.data.TrackLog

/**
 * Guards [PlaybackService] against Android 12+ foreground-service start
 * restrictions during rapid startup or background resume races, logging the
 * refusal instead of crashing the app process.
 */
@UnstableApi
internal fun createForegroundServiceGuardListener(): MediaSessionService.Listener =
    object : MediaSessionService.Listener {
        override fun onForegroundServiceStartNotAllowedException() {
            TrackLog.w(
                "PlaybackService",
                "foreground media service promotion blocked by OS; continuing without FGS crash",
                about = null,
            )
        }
    }
