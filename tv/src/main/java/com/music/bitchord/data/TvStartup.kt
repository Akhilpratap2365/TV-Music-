package com.music.bitchord.data

import android.content.Context
import androidx.startup.Initializer
import com.music.bitchord.data.settings.AppMode
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.ThemeMode
import com.music.bitchord.data.settings.TvSettings
import com.music.bitchord.ui.player.CanvasPlaybackLimits
import com.music.bitchord.ui.tv.DeviceType

/**
 * Runs once at process start, before any activity or the playback service, so
 * the TV-only hooks into the shared code are in place whichever of them gets
 * there first. Registered in the TV manifest.
 */
class TvStartup : Initializer<Unit> {
    override fun create(context: Context) {
        TvSettings.init(context)
        // Enforce dark/AMOLED-only mode and online streaming on TV Music+.
        runCatching {
            AppSettings.init(context)
            if (AppSettings.themeMode.value != ThemeMode.DARK && AppSettings.themeMode.value != ThemeMode.AMOLED) {
                AppSettings.setThemeMode(ThemeMode.DARK)
            }
            if (AppSettings.appMode.value == AppMode.LOCAL_ONLY) {
                AppSettings.setAppMode(AppMode.ONLINE_AND_LOCAL)
            }
        }
        // Keep looping video canvas capped at 24 fps to preserve 2 GB TV RAM/GPU headroom
        // while letting the TV MEMC engine interpolate smoothly up to 72 fps.
        if (DeviceType.isTv(context)) CanvasPlaybackLimits.maxFrameRate = 24
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()
}
