package com.music.bitchord.wear.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.music.bitchord.wear.data.NowPlaying
import com.music.bitchord.wear.data.Volume
import kotlinx.coroutines.delay
import kotlin.math.min

/**
 * How far through the song it is, once round the edge of the screen from the
 * top. While the phone is still finding a stream — play pressed, nothing
 * audible yet — a piece of it runs round instead, so a slow YouTube resolve
 * reads as "working" rather than as a tap that didn't land. Thicker, and at the
 * target, while [scrubMs] is being chosen.
 *
 * [volumeAlpha] hands the edge over to the phone's volume, beside the crown.
 */
@Composable
fun EdgeProgress(np: NowPlaying, scrubMs: Long?, volume: Volume?, volumeAlpha: State<Float>) {
    val ink = LocalInk.current
    val shape = LocalWatchShape.current
    val progress = rememberProgress(np)
    val ambient = LocalAmbient.current.active
    val spin = if (np.playing && !np.advancing && !ambient && scrubMs == null) {
        rememberInfiniteTransition(label = "buffering").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1_600, easing = LinearEasing)),
            label = "spin",
        )
    } else {
        null
    }
    val level = animateFloatAsState(volume?.fraction ?: 0f, tween(120), label = "volumeLevel")

    Spacer(
        Modifier
            .fillMaxSize()
            .drawWithCache {
                val inset = EDGE_LINE.dp.toPx()
                val corner = when (shape) {
                    WatchShape.Round -> min(size.width, size.height) / 2f
                    is WatchShape.Rect -> shape.corner.dp.toPx()
                } - inset
                val loop = edgeLoop(size, inset, corner.coerceAtLeast(0f))
                val measure = PathMeasure().apply { setPath(loop, false) }
                val length = measure.length
                val piece = Path()
                val stroke = Stroke((if (scrubMs != null) 5.dp else 3.5.dp).toPx(), cap = StrokeCap.Round)

                fun DrawScope.part(from: Float, to: Float, alpha: Float) {
                    piece.reset()
                    measure.getSegment(from * length, to * length, piece, true)
                    drawPath(piece, ink, alpha = alpha, style = stroke)
                }

                onDrawBehind {
                    val shown = 1f - volumeAlpha.value
                    if (shown > 0f) {
                        drawPath(loop, ink, alpha = InkAlpha.TRACK * shown, style = stroke)
                        val turning = spin?.value
                        val fraction = if (scrubMs != null && np.durationMs > 0) {
                            (scrubMs.toFloat() / np.durationMs).coerceIn(0f, 1f)
                        } else {
                            progress.value
                        }
                        if (turning != null) {
                            val end = turning + 0.2f
                            part(turning, min(end, 1f), shown)
                            if (end > 1f) part(0f, end - 1f, shown)
                        } else if (fraction > 0.002f) {
                            part(0f, fraction, shown)
                        }
                    }
                    if (volumeAlpha.value > 0f) {
                        drawVolume(level.value, volumeAlpha.value, shape, inset) { path, alpha ->
                            drawPath(path, ink, alpha = alpha, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
                        }
                    }
                }
            },
    )
}

/** Filled from the foot up: an arc where the screen is round, a bar where it is straight. */
private fun DrawScope.drawVolume(
    level: Float, alpha: Float, shape: WatchShape, inset: Float, draw: DrawScope.(Path, Float) -> Unit,
) {
    val edge = inset + 1.dp.toPx()
    fun line(fraction: Float) = Path().apply {
        if (shape == WatchShape.Round) {
            arcTo(Rect(edge, edge, size.width - edge, size.height - edge), 45f, -90f * fraction, true)
        } else {
            moveTo(size.width - edge, size.height * 0.73f)
            lineTo(size.width - edge, size.height * (0.73f - 0.46f * fraction))
        }
    }
    draw(line(1f), InkAlpha.TRACK * alpha)
    if (level > 0f) draw(line(level), alpha)
}

/** Clockwise round the screen from the middle of the top. */
private fun edgeLoop(size: Size, inset: Float, corner: Float) = Path().apply {
    val box = Rect(Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset))
    val d = 2 * corner
    moveTo(box.center.x, box.top)
    lineTo(box.right - corner, box.top)
    arcTo(Rect(box.right - d, box.top, box.right, box.top + d), -90f, 90f, false)
    lineTo(box.right, box.bottom - corner)
    arcTo(Rect(box.right - d, box.bottom - d, box.right, box.bottom), 0f, 90f, false)
    lineTo(box.left + corner, box.bottom)
    arcTo(Rect(box.left, box.bottom - d, box.left + d, box.bottom), 90f, 90f, false)
    lineTo(box.left, box.top + corner)
    arcTo(Rect(box.left, box.top, box.left + d, box.top + d), 180f, 90f, false)
    lineTo(box.center.x, box.top)
}

/** 1 while the crown turns and for a moment after, then back to 0. [nudge] moves on each step. */
@Composable
fun rememberVolumeAlpha(nudge: Int): State<Float> {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(nudge) {
        visible = false
        if (nudge == 0) return@LaunchedEffect
        visible = true
        delay(VOLUME_SHOWN_MS)
        visible = false
    }
    return animateFloatAsState(if (visible) 1f else 0f, tween(if (visible) 120 else 400), label = "volumeAlpha")
}

/**
 * The playhead, run on from the phone's last reading.
 *
 * Read only in the line's draw pass, so a tick redraws one path and recomposes
 * nothing. Twice a second is a pixel or so of line on a three-minute song —
 * smooth to the eye at a fraction of a frame-clock's cost — and only while the
 * screen is on.
 */
@Composable
private fun rememberProgress(np: NowPlaying): State<Float> {
    val progress = remember { mutableFloatStateOf(np.progressAt(System.currentTimeMillis())) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // The always-on screen shows no progress; this one rests.
    val ambient = LocalAmbient.current.active
    LaunchedEffect(np, ambient) {
        progress.floatValue = np.progressAt(System.currentTimeMillis())
        if (!np.advancing || ambient) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                progress.floatValue = np.progressAt(System.currentTimeMillis())
                delay(PROGRESS_TICK_MS)
            }
        }
    }
    return progress
}

private const val PROGRESS_TICK_MS = 500L
private const val VOLUME_SHOWN_MS = 2_000L
