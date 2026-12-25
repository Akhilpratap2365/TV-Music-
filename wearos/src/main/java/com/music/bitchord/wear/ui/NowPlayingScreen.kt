package com.music.bitchord.wear.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.wear.compose.foundation.CurvedLayout
import androidx.wear.compose.foundation.CurvedTextStyle
import androidx.wear.compose.foundation.basicCurvedText
import androidx.wear.compose.foundation.requestFocusOnHierarchyActive
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeTextDefaults
import com.music.bitchord.wear.R
import com.music.bitchord.wear.data.NowPlaying
import com.music.bitchord.wear.data.Volume
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** What the player can ask of the phone. */
class PlayerActions(
    val togglePlay: () -> Unit,
    val next: () -> Unit,
    val previous: () -> Unit,
    val toggleLike: () -> Unit,
    val volume: (Int) -> Unit,
    val seekTo: (Long) -> Unit,
)

/**
 * The phone's player, drawn to the outline of the screen: the cover in the
 * middle, the controls curved round it, the progress line along the edge (see
 * WatchGeometry for how they fit).
 *
 * The cover *is* the play button, and slid sideways or held it is a scrubber.
 * The crown is the phone's volume, as on every watch media app, until the level
 * it shows is tapped: then it moves through the song. Draws no backdrop of its
 * own; the pages it is one of share theirs.
 */
@Composable
fun NowPlayingScreen(
    np: NowPlaying,
    artwork: ImageBitmap?,
    volume: Volume?,
    actions: PlayerActions,
    openControls: () -> Unit,
    openQueue: () -> Unit,
) {
    val view = LocalView.current
    val ink = LocalInk.current
    val shape = LocalWatchShape.current
    val density = LocalDensity.current
    var rotary by remember { mutableFloatStateOf(0f) }
    // Bumped on every crown step; the readout shows while it keeps changing.
    var volumeNudge by remember { mutableIntStateOf(0) }

    // Hold-to-seek: the target while the cover is a scrubber, null otherwise.
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    var scrubHeld by remember { mutableStateOf(false) }
    var scrubActivity by remember { mutableIntStateOf(0) }
    // The crown was handed the song: longer to settle, and nothing sought until it turns.
    var crownScrub by remember { mutableStateOf(false) }
    var scrubMoved by remember { mutableStateOf(false) }
    // Read through state: `::scrubBy` equals its older self, so the cover may hold on to the
    // first one it was given, from before the phone knew how long the song is.
    val latestDuration by rememberUpdatedState(np.durationMs)
    val latestSeek by rememberUpdatedState(actions.seekTo)
    fun scrubBy(deltaMs: Long) {
        val from = scrubMs ?: return
        scrubMs = (from + deltaMs).coerceIn(0L, latestDuration.coerceAtLeast(0L))
        scrubMoved = true
        scrubActivity++
    }
    fun endScrub() {
        scrubMs = null
        scrubHeld = false
        crownScrub = false
        scrubMoved = false
    }
    fun commitScrub() {
        if (scrubMoved) scrubMs?.let(latestSeek)
        endScrub()
    }
    // Let go and left alone for a moment: that is the answer.
    LaunchedEffect(scrubActivity, scrubHeld) {
        if (scrubMs == null || scrubHeld) return@LaunchedEffect
        delay(if (crownScrub) CROWN_SETTLE_MS else SCRUB_SETTLE_MS)
        commitScrub()
    }
    // Swiped to another page before that moment was up: still the answer.
    DisposableEffect(Unit) { onDispose { if (scrubMoved) scrubMs?.let(latestSeek) } }
    // A new track makes the old target meaningless.
    LaunchedEffect(np.mediaId) { endScrub() }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .onRotaryScrollEvent { event ->
                val px = event.verticalScrollPixels
                // A notched bezel reports one big event per detent, a smooth
                // crown a stream of small ones: one step per detent either way.
                val steps = if (abs(px) >= ROTARY_STEP_PX) {
                    rotary = 0f
                    if (px > 0) 1 else -1
                } else {
                    rotary += px
                    (rotary / ROTARY_STEP_PX).toInt().also { rotary -= it * ROTARY_STEP_PX }
                }
                if (steps != 0) {
                    // While scrubbing the bezel seeks instead, five seconds a detent.
                    if (scrubMs != null) {
                        scrubBy(steps * SCRUB_STEP_MS)
                    } else {
                        // Up is louder: the level is drawn on the right, where
                        // a finger running down the edge reports as forwards.
                        actions.volume(-steps)
                        volumeNudge++
                    }
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                true
            }
            // The crown goes to whichever screen is on top, so this one takes
            // focus back whenever another page is swiped away.
            .requestFocusOnHierarchyActive()
            .focusable(),
    ) {
        val actionCount = if (np.canLike) 3 else 2
        // Lines as tall as the wearer's text size makes them; the cover yields to them.
        val clock = with(density) { WearType.clock.lineHeight.toDp() }
        val title = with(density) { WearType.title.lineHeight.toDp() }
        val artist = with(density) { WearType.subtitle.lineHeight.toDp() }
        val layout = remember(maxWidth, maxHeight, shape, clock, title, artist, actionCount) {
            playerLayout(maxWidth.value, maxHeight.value, shape, clock.value, title.value, artist.value, actionCount)
        }
        val screen = min(maxWidth, maxHeight)
        val glyph = screen * 0.1f
        val volumeAlpha = rememberVolumeAlpha(volumeNudge)

        EdgeProgress(np = np, scrubMs = scrubMs, volume = volume, volumeAlpha = volumeAlpha)
        PlayerClock()

        key(np.mediaId) {
            Text(
                text = np.title,
                style = WearType.title,
                color = ink,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = layout.titleTop.dp)
                    .widthIn(max = layout.titleWidth.dp)
                    // Twice, then rest: a title that scrolls forever is a
                    // screen that never stops redrawing.
                    .basicMarquee(iterations = 2, initialDelayMillis = 1_200, repeatDelayMillis = 2_000),
            )
        }
        if (layout.showArtist) {
            Text(
                text = np.artist,
                style = WearType.subtitle,
                color = ink.copy(alpha = InkAlpha.SECONDARY),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = layout.titleTop.dp + title)
                    .widthIn(max = layout.artistWidth.dp),
            )
        }

        CurvedButton(
            slot = layout.previous,
            icon = R.drawable.ic_previous,
            label = stringResource(R.string.previous),
            iconSize = glyph,
            onClick = actions.previous,
        )
        CurvedButton(
            slot = layout.next,
            icon = R.drawable.ic_next,
            label = stringResource(R.string.next),
            iconSize = glyph,
            enabled = np.hasNext,
            onClick = actions.next,
        )
        val small = screen * 0.085f
        CurvedButton(
            slot = layout.actions.first(),
            icon = R.drawable.ic_controls,
            label = stringResource(R.string.controls),
            iconSize = small,
            onClick = openControls,
        )
        // Only where the phone's player shows one: signed in, not a local file.
        if (np.canLike) CurvedButton(
            slot = layout.actions[1],
            icon = if (np.liked) R.drawable.ic_heart_filled else R.drawable.ic_heart,
            label = stringResource(if (np.liked) R.string.loved else R.string.love),
            iconSize = small,
            onClick = actions.toggleLike,
        )
        CurvedButton(
            slot = layout.actions.last(),
            icon = R.drawable.ic_queue,
            label = stringResource(R.string.up_next),
            iconSize = small,
            onClick = openQueue,
        )

        CoverButton(
            np = np,
            artwork = artwork,
            layout = layout,
            scrubMs = scrubMs,
            // While the level shows, a tap hands the crown the song instead.
            onToggle = {
                if (volumeAlpha.value > 0f && np.durationMs > 0) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    volumeNudge = 0
                    crownScrub = true
                    scrubMs = np.positionAt(System.currentTimeMillis())
                    scrubActivity++
                } else {
                    actions.togglePlay()
                }
            },
            onScrubStart = {
                scrubHeld = true
                // Picked up again before it settled: on from where it was left.
                scrubMs = scrubMs ?: np.positionAt(System.currentTimeMillis())
                scrubActivity++
            },
            onScrubBy = ::scrubBy,
            onScrubRelease = {
                scrubHeld = false
                scrubActivity++
            },
            onCommit = ::commitScrub,
        )
        VolumeReadout(volume, volumeAlpha, Modifier.centredAt(layout.cover.x.dp, layout.cover.y.dp))
    }
}

/**
 * The time, small enough to leave the top of the screen to the song. Curved
 * where the screen is.
 */
@Composable
private fun BoxScope.PlayerClock() {
    val time = TimeTextDefaults.rememberTimeSource(TimeTextDefaults.timeFormat()).currentTime()
    val style = WearType.clock.copy(color = LocalInk.current.copy(alpha = InkAlpha.SECONDARY))
    if (LocalWatchShape.current == WatchShape.Round) {
        CurvedLayout(Modifier.fillMaxSize().padding(CLOCK_TOP)) {
            basicCurvedText(time, CurvedTextStyle(style))
        }
    } else {
        Text(time, style = style, maxLines = 1, modifier = Modifier.align(Alignment.TopCenter).padding(top = CLOCK_TOP))
    }
}

/**
 * The cover, with the play glyph on top.
 *
 * Slid sideways it moves through the song, and goes there when let go. Held
 * first, the same slide is finer, and the bezel steps it too. The edge line
 * thickens and follows the target ([scrubMs]) and the centre reads it out; the
 * caller commits it.
 */
@Composable
private fun CoverButton(
    np: NowPlaying,
    artwork: ImageBitmap?,
    layout: PlayerLayout,
    scrubMs: Long?,
    onToggle: () -> Unit,
    onScrubStart: () -> Unit,
    onScrubBy: (Long) -> Unit,
    onScrubRelease: () -> Unit,
    onCommit: () -> Unit,
) {
    val size = (layout.coverRadius * 2f).dp
    val shape = if (layout.round) CircleShape else RoundedCornerShape(COVER_CORNER.dp)
    val view = LocalView.current
    val ink = LocalInk.current
    val scrubbing = scrubMs != null
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        if (pressed && !scrubbing) 0.95f else 1f,
        label = "coverPress",
    )
    // Read by the gesture blocks, which live across recompositions.
    val latestScrubbing by rememberUpdatedState(scrubbing)
    val latestDuration by rememberUpdatedState(np.durationMs)
    val latestToggle by rememberUpdatedState(onToggle)
    val latestStart by rememberUpdatedState(onScrubStart)
    val latestScrubBy by rememberUpdatedState(onScrubBy)
    val latestRelease by rememberUpdatedState(onScrubRelease)
    val latestCommit by rememberUpdatedState(onCommit)
    val toggleLabel = stringResource(if (np.playing) R.string.pause else R.string.play)

    Box(
        modifier = Modifier
            .offset((layout.cover.x - layout.coverRadius).dp, (layout.cover.y - layout.coverRadius).dp)
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(ink.copy(alpha = InkAlpha.FILL))
            .semantics {
                role = Role.Button
                contentDescription = toggleLabel
                onClick {
                    onToggle()
                    true
                }
            }
            // Outside the two below, so a hold that has turned into a scrub has
            // already taken the drag by the time it gets here.
            .pointerInput(Unit) {
                // A screen's width is the whole song: anywhere in it is a slide or two.
                val screenPx = SCRUB_WIDTH.toPx()
                detectHorizontalDragGestures(
                    onDragStart = {
                        if (latestDuration > 0) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            latestStart()
                        }
                    },
                    onHorizontalDrag = { change, dx ->
                        change.consume()
                        latestScrubBy((dx / screenPx * latestDuration).toLong())
                    },
                    onDragEnd = { latestCommit() },
                    onDragCancel = { latestRelease() },
                )
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    // The drag detector below owns the hold; this is set only
                    // so a hold is never also taken as a tap when let go.
                    onLongPress = {},
                    onTap = { if (latestScrubbing) latestCommit() else latestToggle() },
                )
            }
            .pointerInput(Unit) {
                // A full screen's width of drag covers half the song, but never
                // less than a minute, so a short track stays controllable.
                val screenPx = SCRUB_WIDTH.toPx()
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        if (latestDuration > 0) {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            latestStart()
                        }
                    },
                    onDrag = { change, drag ->
                        change.consume()
                        if (latestScrubbing) {
                            val span = maxOf(latestDuration / 2, 60_000L)
                            latestScrubBy((drag.x / screenPx * span).toLong())
                        }
                    },
                    onDragEnd = { latestRelease() },
                    onDragCancel = { latestRelease() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (artwork != null) {
            Image(
                bitmap = artwork,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(
            Modifier
                .fillMaxSize()
                .background(
                    Color.Black.copy(
                        alpha = when {
                            scrubbing -> 0.62f
                            artwork != null -> 0.12f
                            else -> 0f
                        },
                    ),
                ),
        )
        if (scrubMs != null) {
            val from = remember(np) { np.positionAt(System.currentTimeMillis()) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = formatTime(scrubMs),
                    style = WearType.title.copy(fontFeatureSettings = "tnum"),
                    color = ink,
                )
                Text(
                    text = formatDelta(scrubMs - from),
                    style = WearType.caption.copy(fontFeatureSettings = "tnum"),
                    color = ink.copy(alpha = InkAlpha.SECONDARY),
                )
            }
        } else {
            // Behind the glyph alone, so it reads on a bright cover without
            // the whole cover being darkened for it.
            if (artwork != null) {
                Spacer(
                    Modifier
                        .size(size * 0.52f)
                        .clip(shape)
                        .background(Color.Black.copy(alpha = 0.5f)),
                )
            }
            Icon(
                painter = painterResource(if (np.playing) R.drawable.ic_pause else R.drawable.ic_play),
                contentDescription = null,
                tint = ink,
                modifier = Modifier.size(size * 0.38f),
            )
        }
    }
}

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}

private fun formatDelta(ms: Long): String =
    (if (ms < 0) "−" else "+") + formatTime(abs(ms))

/** What the crown has set the phone to, over the middle of the cover while it turns. */
@Composable
private fun VolumeReadout(volume: Volume?, alpha: State<Float>, modifier: Modifier) {
    val shown by remember(alpha) { derivedStateOf { alpha.value > 0f } }
    if (!shown || volume == null) return
    val ink = LocalInk.current
    Row(
        modifier
            .graphicsLayer { this.alpha = alpha.value }
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.78f))
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_volume),
            contentDescription = stringResource(R.string.volume),
            tint = ink,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = (volume.fraction * 100).roundToInt().toString(),
            style = WearType.title.copy(fontFeatureSettings = "tnum"),
            color = ink,
        )
    }
}

/** Crown travel per volume step, for crowns that report a stream of small events. */
private const val ROTARY_STEP_PX = 48f

/** About a screen's width of drag, which is what a slide through the song is measured in. */
private val SCRUB_WIDTH = 210.dp

/** Just inside the progress line. */
private val CLOCK_TOP = 8.dp
private const val SCRUB_STEP_MS = 5_000L
private const val SCRUB_SETTLE_MS = 1_200L
private const val CROWN_SETTLE_MS = 2_500L
