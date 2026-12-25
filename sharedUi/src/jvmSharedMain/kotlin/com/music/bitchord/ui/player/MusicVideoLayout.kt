package com.music.bitchord.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Crop169
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.enter_full_screen
import com.music.bitchord.sharedui.resources.exit_full_screen
import com.music.bitchord.sharedui.resources.video_aspect_original
import com.music.bitchord.sharedui.resources.video_aspect_square
import com.music.bitchord.sharedui.resources.video_quality
import com.music.bitchord.sharedui.resources.video_quality_auto
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import dev.chrisbanes.haze.HazeState
import org.jetbrains.compose.resources.stringResource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.theme.HideSystemBars
import kotlinx.coroutines.delay

/** How long the controls stay over a playing video untouched. */
private const val VIDEO_CONTROLS_IDLE_MS = 3_500L

/**
 * A music video on a phone held sideways, or on a tablet whose full-screen
 * button asked for it, in either orientation: the picture is the whole screen,
 * letterboxed in black, with the system bars away. A tap brings the controls
 * up over it — the title, the scrubber and the transport — and they stand
 * down again a few seconds after the last touch while it plays, as in every
 * video player. [onExitFullscreen] goes back to the ordinary landscape player.
 */
@Composable
internal fun FullscreenVideoPlayer(
    song: Song,
    isPlaying: Boolean,
    artRequest: ImageRequest,
    onRenderedChanged: (Boolean) -> Unit,
    rendered: Boolean,
    onExitFullscreen: () -> Unit,
    onOpenQuality: () -> Unit,
    scrubber: @Composable () -> Unit,
    transport: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    pictureId: String? = song.videoId,
    status: String? = null,
    showArtworkUntilReady: Boolean = false,
) {
    HideSystemBars(true)
    var controlsShown by remember { mutableStateOf(true) }
    // Bumped by every touch on the controls, so the idle timer starts over.
    var touches by remember { mutableIntStateOf(0) }
    LaunchedEffect(controlsShown, isPlaying, touches) {
        if (controlsShown && isPlaying) {
            delay(VIDEO_CONTROLS_IDLE_MS)
            controlsShown = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { controlsShown = !controlsShown },
    ) {
        if (!rendered || pictureId == null) {
            if (showArtworkUntilReady) {
                AsyncImage(
                    model = artRequest, contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                )
            }
            if (status != null) {
                Text(
                    status, color = Color.White,
                    modifier = Modifier.align(Alignment.Center)
                        .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            } else {
                VideoLoadingBackdrop(Modifier.fillMaxSize())
            }
        }
        if (pictureId != null) {
            MusicVideoSurface(
                videoId = pictureId,
                fit = true,
                onRenderedChanged = onRenderedChanged,
                modifier = Modifier.fillMaxSize(),
            )
        }

        AnimatedVisibility(
            visible = controlsShown,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(300)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.62f),
                            0.30f to Color.Transparent,
                            0.55f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.78f),
                        ),
                    )
                    // Any touch on the controls starts the idle timer over.
                    // Watched, not taken: a tap on bare picture still reaches
                    // the box below and puts them away.
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(PointerEventPass.Initial)
                                touches++
                            }
                        }
                    }
                    .windowInsetsPadding(WindowInsets.displayCutout)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                Row(
                    modifier = Modifier.align(Alignment.TopStart).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = song.title,
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = song.artist,
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    VideoCornerControls(fullscreen = true, onToggleFullscreen = onExitFullscreen, onOpenQuality = onOpenQuality)
                }
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .widthIn(max = 420.dp),
                ) {
                    transport()
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    scrubber()
                }
            }
        }
    }
}

/**
 * What stands in for a music video until its first frame lands: black, with a
 * spinner, rather than the still artwork. Shared by the portrait card and the
 * fullscreen landscape player.
 */
@Composable
internal fun VideoLoadingBackdrop(modifier: Modifier = Modifier) {
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            color = Color.White,
            strokeWidth = 3.dp,
            modifier = Modifier.size(36.dp),
        )
    }
}

/** Safe aspect ratio bounds for Original video mode (vertical clips through ultrawide). */
internal const val MIN_VIDEO_CONTAINER_ASPECT = 0.45f
internal const val MAX_VIDEO_CONTAINER_ASPECT = 2.6f

internal data class VideoBoxSize(val width: Float, val height: Float)

/**
 * Fits an inline music video container inside [maxWidth] x [maxHeight]:
 * - [square] = true: largest 1:1 square that fits (picture crops to fill cleanly).
 * - [square] = false: largest box at the video's true original aspect ratio without overflowing.
 */
internal fun computeVideoBoxSize(
    maxWidth: Float,
    maxHeight: Float,
    videoAspect: Float,
    square: Boolean,
): VideoBoxSize {
    val w = maxWidth.coerceAtLeast(1f)
    val h = maxHeight.coerceAtLeast(1f)
    if (square) {
        val side = minOf(w, h)
        return VideoBoxSize(side, side)
    }
    val ratio = videoAspect
        .takeIf { it.isFinite() && it > 0f }
        ?.coerceIn(MIN_VIDEO_CONTAINER_ASPECT, MAX_VIDEO_CONTAINER_ASPECT)
        ?: (16f / 9f)
    val fitW = minOf(w, h * ratio)
    val fitH = fitW / ratio
    return VideoBoxSize(fitW, fitH)
}

/**
 * Shared inline video surface + loading backdrop + corner controls + status overlay,
 * used across Default (portrait & landscape) and alternate skins (Vinyl, Poster, Tape Deck).
 */
@Composable
internal fun InlineVideoSurfaceContent(
    pictureId: String,
    videoMode: Boolean,
    videoRendered: Boolean,
    fullVideoSearching: Boolean,
    squareVideo: Boolean,
    videoStatus: String?,
    showCornerControls: Boolean,
    onRenderedChanged: (Boolean) -> Unit,
    onToggleFullscreen: () -> Unit,
    onOpenQuality: () -> Unit,
    onToggleAspectRatio: () -> Unit,
    modifier: Modifier = Modifier,
    statusAlignment: Alignment = Alignment.BottomCenter,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (!videoRendered && (videoMode || fullVideoSearching)) {
            VideoLoadingBackdrop(Modifier.fillMaxSize())
        }
        if (videoMode) {
            MusicVideoSurface(
                videoId = pictureId,
                fit = !squareVideo,
                onRenderedChanged = onRenderedChanged,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (showCornerControls) {
            VideoCornerControls(
                fullscreen = false,
                onToggleFullscreen = onToggleFullscreen,
                onOpenQuality = onOpenQuality,
                squareAspect = squareVideo,
                onToggleAspectRatio = onToggleAspectRatio,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            )
        }
        if (videoStatus != null) {
            Text(
                videoStatus,
                color = Color.White,
                modifier = Modifier.align(statusAlignment).padding(8.dp),
            )
        }
    }
}

/**
 * Maximized video container + ReChord-styled compact scrubber for Vinyl, Poster, and Tape Deck
 * skins, replacing only the top/left artwork slot without shifting any surrounding controls.
 */
@Composable
internal fun AlternateVideoStage(
    videoAspect: Float,
    videoSquare: Boolean,
    shown: () -> Float,
    durationMs: Long,
    canSeek: Boolean,
    controlsLocked: Boolean,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onBlockedControl: () -> Unit,
    video: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    videoModifier: Modifier = Modifier,
    swipeOffset: () -> Float = { 0f },
) {
    val density = LocalDensity.current
    val scrubberReserve = 52.dp
    val scrubberGap = 4.dp
    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        val maxWPx = with(density) { maxWidth.toPx() }
        val maxHPx = with(density) { (maxHeight - scrubberReserve - scrubberGap).coerceAtLeast(80.dp).toPx() }
        val box = computeVideoBoxSize(maxWPx, maxHPx, videoAspect, videoSquare)
        val boxWidthDp = with(density) { box.width.toDp() }
        val boxHeightDp = with(density) { box.height.toDp() }
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(scrubberGap),
        ) {
            Box(
                modifier = Modifier
                    .size(boxWidthDp, boxHeightDp)
                    .then(videoModifier)
                    .graphicsLayer {
                        translationX = swipeOffset() * size.width * 0.25f
                    }
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black),
            ) {
                video()
            }
            CompactVideoScrubber(
                shown = shown,
                durationMs = durationMs,
                canSeek = canSeek,
                controlsLocked = controlsLocked,
                onScrub = onScrub,
                onScrubFinished = onScrubFinished,
                onBlockedControl = onBlockedControl,
                modifier = Modifier.width(boxWidthDp),
            )
        }
    }
}

/**
 * ReChord-styled compact scrubber (matching [VolumeRow]'s [ThinSlider] geometry) shown directly
 * under the inline video on Vinyl, Poster, and Tape Deck when the video replaces the skin's
 * native drag-to-seek artwork.
 */
@Composable
private fun CompactVideoScrubber(
    shown: () -> Float,
    durationMs: Long,
    canSeek: Boolean,
    controlsLocked: Boolean,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onBlockedControl: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = shown()
    val showTotalDuration by PlayerSettings.showTotalDuration.collectAsStateWithLifecycle()
    val totalDuration = durationMs.takeIf { it > 0L }
    val timeColor = LocalPlayerAccent.current.copy(alpha = 0.65f)
    Column(modifier = modifier) {
        ThinSlider(
            value = progress,
            onValueChange = { target ->
                if (canSeek) onScrub(target) else if (controlsLocked) onBlockedControl()
            },
            onValueChangeFinished = { if (canSeek) onScrubFinished() },
            idleHeight = 6.dp,
            activeHeight = 10.dp,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .offset(y = -SCRUBBER_LABEL_LIFT)
                .additiveChrome(LocalPlayerChrome.current),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatTime((progress * durationMs).toLong()),
                style = MaterialTheme.typography.labelMedium,
                color = timeColor,
            )
            Text(
                text = if (showTotalDuration && totalDuration != null) {
                    formatTime(totalDuration)
                } else {
                    "-" + formatTime((durationMs - (progress * durationMs).toLong()).coerceAtLeast(0L))
                },
                style = MaterialTheme.typography.labelMedium,
                color = timeColor,
            )
        }
    }
}

/**
 * The glass boxes in a music video's top-right corner: quality selector,
 * inline Square ↔ Original aspect ratio toggle (hidden in fullscreen),
 * and the full-screen button beside them.
 */
@Composable
internal fun VideoCornerControls(
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onOpenQuality: () -> Unit,
    modifier: Modifier = Modifier,
    squareAspect: Boolean = false,
    onToggleAspectRatio: (() -> Unit)? = null,
) {
    val haptics = rememberHaptics()
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VideoQualityBox(onClick = onOpenQuality)
        if (!fullscreen && onToggleAspectRatio != null) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.38f))
                    .clickable {
                        haptics.play(Haptic.Tap)
                        onToggleAspectRatio()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (squareAspect) Icons.Rounded.Crop169 else Icons.Rounded.CropSquare,
                    contentDescription = stringResource(
                        if (squareAspect) Res.string.video_aspect_original else Res.string.video_aspect_square,
                    ),
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black.copy(alpha = 0.38f))
                .clickable(onClick = onToggleFullscreen),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (fullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                contentDescription = stringResource(
                    if (fullscreen) Res.string.exit_full_screen else Res.string.enter_full_screen,
                ),
                tint = Color.White,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/** What the quality box and drawer say is playing: the held height, else the one on screen. */
private fun MusicVideoQualityUi.selected(): Int? =
    if (held == null || held !in heights) activeHeight else held

/**
 * The playing video's quality: 360p, 480p, HD, FullHD, 2K, 4K — what is on
 * screen, which is not always what was picked (4K held, then a video shot in
 * 1080p). Nothing until the renditions are known and there is a choice to make.
 */
@Composable
private fun VideoQualityBox(onClick: () -> Unit) {
    val quality by PlayerPlatform.host.musicVideoQuality.collectAsStateWithLifecycle()
    if (quality.heights.size < 2) return
    val label = quality.selected()?.let(::videoQualityLabel) ?: "Auto"
    Box(
        modifier = Modifier
            .height(30.dp)
            .widthIn(min = 44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.38f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = label,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(220)) },
            label = "videoQualityLabel",
        ) { text ->
            Text(
                text = text,
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp,
                maxLines = 1,
            )
        }
    }
}

/**
 * The quality list, in the same drawer as the audio output: Auto, then every
 * height this video offers, the one playing marked. Picking one holds it from
 * now on — for the next video too, where that video has it.
 */
@Composable
internal fun VideoQualitySheet(hazeState: HazeState, onDismiss: () -> Unit) {
    val quality by PlayerPlatform.host.musicVideoQuality.collectAsStateWithLifecycle()
    val selected = quality.selected()
    PlayerDrawer(
        hazeState = hazeState,
        title = stringResource(Res.string.video_quality),
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            QualityRow(
                name = stringResource(Res.string.video_quality_auto),
                detail = if (quality.held == null) selected?.let(::videoQualityLabel) else null,
                active = quality.held == null,
            ) {
                PlayerPlatform.host.setMusicVideoQuality(null)
                onDismiss()
            }
            quality.heights.forEach { height ->
                QualityRow(
                    name = videoQualityLabel(height),
                    detail = "${height}p",
                    active = quality.held != null && selected == height,
                ) {
                    PlayerPlatform.host.setMusicVideoQuality(height)
                    onDismiss()
                }
            }
        }
    }
}

/** One row of [VideoQualitySheet], drawn as the audio output drawer draws an output. */
@Composable
private fun QualityRow(name: String, detail: String?, active: Boolean, onSelect: () -> Unit) {
    val haptics = rememberHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ROW_SHAPE)
            .background(Color.White.copy(alpha = if (active) 0.10f else 0.05f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = !active,
            ) {
                haptics.play(Haptic.Select)
                onSelect()
            }
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = Color.White.copy(alpha = if (active) 1f else 0.85f),
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (detail != null) {
            Text(
                text = detail,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.55f),
                modifier = Modifier.padding(horizontal = 10.dp),
            )
        }
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            if (active) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
