package com.music.bitchord.wear.ui

import android.os.Build
import android.view.RoundedCorner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView

/** The outline every screen is drawn to follow. */
@Immutable
sealed interface WatchShape {
    data object Round : WatchShape

    /** Square or tall, its corners rounded by [corner] dp. */
    data class Rect(val corner: Float) : WatchShape
}

val LocalWatchShape = compositionLocalOf<WatchShape> { WatchShape.Round }

@Composable
fun rememberWatchShape(): WatchShape {
    val config = LocalConfiguration.current
    val view = LocalView.current
    val density = LocalDensity.current.density
    return remember(config, view, density) {
        if (config.isScreenRound) return@remember WatchShape.Round
        // Wear OS 3 can't say how round its corners are; this is a typical one.
        val usual = minOf(config.screenWidthDp, config.screenHeightDp) * 0.18f
        val told = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            view.display?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.div(density)
        } else {
            null
        }
        WatchShape.Rect(told ?: usual)
    }
}
