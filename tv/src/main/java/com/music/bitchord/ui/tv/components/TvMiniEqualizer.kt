package com.music.bitchord.ui.tv.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.sin

/**
 * Throttled (~12.5 Hz) Canvas-based 3-bar equalizer indicator.
 * Avoids 60 Hz composition/layout loops on 2 GB RAM Android TV devices while
 * staying visually crisp and completely idle when paused.
 */
@Composable
fun TvMiniEqualizer(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    barColor: Color = Color.White,
    maxHeight: Dp = 10.dp,
    barWidth: Dp = 2.dp,
    barSpacing: Dp = 2.dp,
) {
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        while (isActive) {
            phase.floatValue = (phase.floatValue + 0.52f) % (2f * PI.toFloat() * 12f)
            delay(80L)
        }
    }

    val totalWidth = barWidth * 3 + barSpacing * 2
    Canvas(modifier = modifier.size(width = totalWidth, height = maxHeight)) {
        val w = barWidth.toPx()
        val gap = barSpacing.toPx()
        val h = size.height
        val radius = CornerRadius(1.dp.toPx(), 1.dp.toPx())

        val t = phase.floatValue
        val f0 = if (isPlaying) 0.34f + 0.62f * ((sin(t.toDouble()).toFloat() + 1f) * 0.5f) else 0.32f
        val f1 = if (isPlaying) 0.28f + 0.68f * ((sin((t * 1.23f + 1.9f).toDouble()).toFloat() + 1f) * 0.5f) else 0.55f
        val f2 = if (isPlaying) 0.36f + 0.56f * ((sin((t * 0.87f + 3.6f).toDouble()).toFloat() + 1f) * 0.5f) else 0.38f

        val h0 = h * f0
        val h1 = h * f1
        val h2 = h * f2

        drawRoundRect(
            color = barColor,
            topLeft = Offset(0f, h - h0),
            size = Size(w, h0),
            cornerRadius = radius,
        )
        drawRoundRect(
            color = barColor,
            topLeft = Offset(w + gap, h - h1),
            size = Size(w, h1),
            cornerRadius = radius,
        )
        drawRoundRect(
            color = barColor,
            topLeft = Offset((w + gap) * 2f, h - h2),
            size = Size(w, h2),
            cornerRadius = radius,
        )
    }
}
