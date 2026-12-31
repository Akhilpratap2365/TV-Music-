package com.music.bitchord.ui.tv.player

import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.media3.common.Player
import com.music.bitchord.data.NerdStats
import com.music.bitchord.data.canvas.CanvasArtwork
import com.music.bitchord.data.canvas.CanvasRepository
import com.music.bitchord.data.canvas.CanvasSource
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.AutoplayMode
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.data.settings.SpeakerAppearance
import com.music.bitchord.data.settings.TapeDeckAppearance
import com.music.bitchord.data.settings.TvSettings
import com.music.bitchord.data.settings.VinylAppearance
import com.music.bitchord.playback.PlaybackPosition
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.ic_dolby_atmos
import com.music.bitchord.sharedui.resources.ic_lossless
import com.music.bitchord.sharedui.resources.ic_player_next
import com.music.bitchord.sharedui.resources.ic_player_pause
import com.music.bitchord.sharedui.resources.ic_player_play
import com.music.bitchord.sharedui.resources.ic_player_previous
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.data.settings.TvPlayerStyle
import com.music.bitchord.ui.player.ArtworkMeshBackdrop
import com.music.bitchord.ui.player.CanvasArtworkPlayer
import com.music.bitchord.ui.player.SyncedLyricsPanel
import com.music.bitchord.ui.player.TvPosterArtworkPanel
import com.music.bitchord.ui.player.TvPosterInteractiveLyricsPanel
import com.music.bitchord.ui.player.TvSpeakerStage
import com.music.bitchord.ui.player.TvTapeDeckStage
import com.music.bitchord.ui.player.TvVinylTurntableStage
import com.music.bitchord.ui.player.rememberArtworkMesh
import com.music.bitchord.ui.tv.components.TvActivityIndicator
import com.music.bitchord.ui.tv.components.TvArtwork
import com.music.bitchord.ui.tv.components.TvButton
import com.music.bitchord.ui.tv.components.TvRow
import com.music.bitchord.ui.tv.components.TvLockup
import com.music.bitchord.ui.tv.components.tvClick
import com.music.bitchord.ui.tv.components.tvInitialFocus
import com.music.bitchord.ui.tv.components.tvLift
import com.music.bitchord.ui.tv.components.tvPlatter
import com.music.bitchord.ui.tv.theme.TvGlass
import com.music.bitchord.ui.tv.theme.TvType
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource
import java.util.Locale
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import kotlinx.coroutines.isActive

// ─────────────────────────────────────────────────────────────────────────────
// Backdrop
private val FluidEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
// ─────────────────────────────────────────────────────────────────────────────

/**
 * The artwork's colours, smeared into the phone's moving mesh, darkened a touch
 * so white type always reads over it — or plain black under [TvPlayerStyle.AMOLED].
 */
@Composable
fun TvPlayerBackground(
    artworkUrl: String?,
    style: TvPlayerStyle,
    layout: NowPlayingLayout = NowPlayingLayout.DEFAULT,
    accent: Color = Color(0xFF424652),
    modifier: Modifier = Modifier,
) {
    if (style == TvPlayerStyle.AMOLED) {
        Box(modifier = modifier.fillMaxSize().background(Color.Black))
        return
    }
    if (layout != NowPlayingLayout.DEFAULT) {
        val tint = if (accent == Color.Unspecified) Color(0xFF424652) else accent
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color(0xFF141417))
                .drawWithCache {
                    val radial = Brush.radialGradient(
                        colors = listOf(
                            tint.copy(alpha = 0.36f),
                            tint.copy(alpha = 0.14f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width * 0.28f, size.height * 0.48f),
                        radius = (size.maxDimension * 0.85f).coerceAtLeast(1f),
                    )
                    val vignette = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.65f to Color.Black.copy(alpha = 0.16f),
                        1f to Color.Black.copy(alpha = 0.42f),
                    )
                    onDrawBehind {
                        drawRect(brush = radial)
                        drawRect(brush = vignette)
                    }
                },
        )
        return
    }
    val mesh = rememberArtworkMesh(imageUrl = artworkUrl)
    Box(modifier = modifier.fillMaxSize()) {
        ArtworkMeshBackdrop(
            mesh = mesh,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.22f)),
        )
    }
}

/**
 * Shared right-side lyrics pane usable on Default, Vinyl, and Poster TV layouts.
 * Switches cleanly between classic scrolling lyrics and large interactive Poster lyrics.
 */
@Composable
private fun TvLyricsPane(
    song: Song,
    lyrics: List<LyricLine>,
    subLines: List<LyricLine>?,
    subAlpha: Float,
    position: PlaybackPosition,
    lyricsLoading: Boolean,
    isPlaying: Boolean,
    interactiveLyrics: Boolean,
    accent: Color,
    underControls: () -> Float,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (interactiveLyrics) {
        // Keep Interactive Lyrics completely above TvTransport without slicing the bottom
        // through a DstIn alpha fade: smoothly scale into the clear upper area when controls rise.
        BoxWithConstraints(modifier = modifier.graphicsLayer {}.clipToBounds()) {
            val clearFraction = ((maxHeight - 144.dp) / maxHeight.coerceAtLeast(1.dp)).coerceIn(0.55f, 0.82f)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val interactiveScale = lerp(1f, clearFraction, underControls().coerceIn(0f, 1f))
                        scaleX = interactiveScale
                        scaleY = interactiveScale
                        transformOrigin = TransformOrigin(0f, 0f)
                    },
            ) {
                AnimatedContent(
                    targetState = song.videoId,
                    transitionSpec = {
                        (fadeIn(tween(340, easing = FluidEasing)) +
                            slideInVertically(tween(340, easing = FluidEasing)) { it / 24 })
                            .togetherWith(
                                fadeOut(tween(180, easing = FluidEasing)) +
                                    slideOutVertically(tween(180, easing = FluidEasing)) { -it / 32 },
                            )
                    },
                    label = "tvInteractiveLyricsTrackSwitch",
                    modifier = Modifier.fillMaxSize(),
                ) { activeTrackId ->
                    TvPosterInteractiveLyricsPanel(
                        lines = lyrics,
                        title = song.title,
                        trackKey = activeTrackId,
                        position = position,
                        isPlaying = isPlaying,
                        accent = accent,
                        subLines = subLines,
                        subAlpha = subAlpha,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        return
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                compositingStrategy = if (underControls() > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
            .drawWithCache {
                var cachedAlpha = -1f
                var cachedFade: Brush? = null
                onDrawWithContent {
                    drawContent()
                    val uc = underControls()
                    if (uc > 0f) {
                        val edgeAlpha = (1f - uc).coerceIn(0f, 1f)
                        val fadeBrush = if (cachedFade != null && cachedAlpha == edgeAlpha) {
                            cachedFade!!
                        } else {
                            cachedAlpha = edgeAlpha
                            Brush.verticalGradient(
                                0f to Color.Black,
                                0.56f to Color.Black,
                                0.74f to Color.Black.copy(alpha = edgeAlpha),
                                1f to Color.Black.copy(alpha = edgeAlpha),
                            ).also { cachedFade = it }
                        }
                        drawRect(brush = fadeBrush, blendMode = BlendMode.DstIn)
                    }
                }
            },
    ) {
        val density = LocalDensity.current
        val lyricDensity = remember(density) {
            Density(density = density.density, fontScale = density.fontScale * LYRIC_FONT_SCALE)
        }
        CompositionLocalProvider(LocalDensity provides lyricDensity) {
            SyncedLyricsPanel(
                lines = lyrics,
                trackKey = song.videoId,
                position = position,
                looking = lyricsLoading,
                isPlaying = isPlaying,
                onSeekToLine = onSeek,
                subLines = subLines,
                centerFocus = true,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun TvStageTitleColumn(
    song: Song,
    controlsVisible: Boolean,
    modifier: Modifier = Modifier,
) {
    val captionAlpha by animateFloatAsState(
        if (controlsVisible) 0f else 1f,
        tween(340, easing = FluidEasing),
        label = "skinCaption",
    )
    AnimatedContent(
        targetState = song,
        contentKey = { it.videoId },
        transitionSpec = {
            (fadeIn(tween(340, easing = FluidEasing)) +
                slideInVertically(tween(340, easing = FluidEasing)) { it / 6 })
                .togetherWith(
                    fadeOut(tween(180, easing = FluidEasing)) +
                        slideOutVertically(tween(180, easing = FluidEasing)) { -it / 8 },
                )
        },
        label = "tvStageTitleGlide",
        modifier = modifier.graphicsLayer { alpha = captionAlpha },
    ) { currentSong ->
        Column(verticalArrangement = Arrangement.Center) {
            Text(
                text = currentSong.title,
                style = TvType.Title.copy(fontSize = 30.sp, lineHeight = 36.sp),
                color = TvGlass.TextPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (currentSong.artist.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = currentSong.artist,
                    style = TvType.Headline.copy(fontWeight = FontWeight.W500),
                    color = TvGlass.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val album = currentSong.albumName?.takeIf { it.isNotBlank() }
            if (album != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = album,
                    style = TvType.Body,
                    color = TvGlass.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Stage: artwork and lyrics
// ─────────────────────────────────────────────────────────────────────────────

/**
 * The cover, and the lyrics beside it when the song has them. Without lyrics the
 * cover sits centred and a little larger; it glides to the left as lyrics arrive.
 * The move is a single layer transform, so it costs no layout.
 */
@Composable
internal fun TvNowPlayingStage(
    song: Song,
    isPlaying: Boolean,
    position: PlaybackPosition,
    lyrics: List<LyricLine>,
    subLines: List<LyricLine>?,
    subAlpha: Float,
    showLyrics: Boolean,
    lyricsLoading: Boolean,
    interactiveLyrics: Boolean,
    accent: Color,
    controlsVisible: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    // While the transport is up the lyrics fade out above it rather than run under it.
    val underControlsState = animateFloatAsState(if (controlsVisible) 1f else 0f, tween(320, easing = FastOutSlowInEasing), label = "lyricsFade")
    val canvasEnabled by AppSettings.animatedCanvas.collectAsState()
    val canvasOverCellular by AppSettings.canvasOverCellular.collectAsState()
    val meteredConnection by AppSettings.meteredConnection.collectAsState()
    val lyricsCanvasEnabled by TvSettings.tvLyricsCanvasEnabled.collectAsState()
    val disableSpotifyCanvas by AppSettings.disableSpotifyCanvas.collectAsState()
    val allowCanvas = canvasEnabled &&
        (meteredConnection != true || canvasOverCellular) &&
        (!showLyrics || lyricsCanvasEnabled)
    var canvas by remember(song.videoId) { mutableStateOf<CanvasArtwork?>(null) }
    LaunchedEffect(song.videoId, allowCanvas, disableSpotifyCanvas) {
        canvas = null
        canvas = if (allowCanvas) CanvasRepository.canvasFor(song) else null
    }
    val sideState = animateFloatAsState(if (showLyrics) 1f else 0f, tween(420, easing = FluidEasing), label = "artToSide")
    val showLyricsPanel by remember(showLyrics) { derivedStateOf { showLyrics || sideState.value > 0f } }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val centredSize = (maxHeight * 0.62f).coerceAtMost(320.dp)
        val sideSize = (maxHeight * 0.54f).coerceAtMost(272.dp)
        val sideStart = 51.dp
        val lift = 21.dp // sit a little above centre, clear of the transport
        val centredX = (maxWidth - centredSize) / 2
        val centredY = (maxHeight - centredSize) / 2 - lift
        val sideY = (maxHeight - sideSize) / 2 - lift
        val shape = RoundedCornerShape(11.dp)

        Box(
            modifier = Modifier
                .offset(x = centredX, y = centredY)
                .size(centredSize)
                .graphicsLayer {
                    val s = sideState.value
                    val scale = lerp(1f, sideSize / centredSize, s)
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                    translationX = lerp(0f, (sideStart - centredX).toPx(), s)
                    translationY = lerp(0f, (sideY - centredY).toPx(), s)
                    shadowElevation = 16.dp.toPx()
                    this.shape = shape
                    clip = true
                },
        ) {
            TvArtwork(url = song.thumbnailUrl, px = 512, shape = RectangleShape, crossfadeMs = 420, modifier = Modifier.fillMaxSize())
            if (allowCanvas) {
                canvas?.takeIf { !disableSpotifyCanvas || it.source != CanvasSource.SPOTIFY }?.let {
                    CanvasArtworkPlayer(canvas = it, isPlaying = isPlaying, modifier = Modifier.fillMaxSize())
                }
            }
        }

        // With the transport away, the song is named under the cover: the title and
        // artist the transport carries, riding the same glide to the side.
        val captionShown by animateFloatAsState(if (controlsVisible) 0f else 1f, tween(320, easing = FastOutSlowInEasing), label = "captionFade")
        if (captionShown > 0f) {
            val captionGap = 14.dp
            val sideCaptionY = sideY + sideSize + captionGap
            AnimatedContent(
                targetState = song,
                contentKey = { it.videoId },
                transitionSpec = {
                    (fadeIn(tween(340, easing = FluidEasing)) +
                        slideInVertically(tween(340, easing = FluidEasing)) { it / 6 })
                        .togetherWith(
                            fadeOut(tween(180, easing = FluidEasing)) +
                                slideOutVertically(tween(180, easing = FluidEasing)) { -it / 8 },
                        )
                },
                label = "tvDefaultCaptionGlide",
                modifier = Modifier
                    .offset(x = centredX, y = centredY + centredSize + captionGap)
                    .width(centredSize)
                    .graphicsLayer {
                        val s = sideState.value
                        val scale = lerp(1f, sideSize / centredSize, s)
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = scale
                        scaleY = scale
                        translationX = lerp(0f, (sideStart - centredX).toPx(), s)
                        translationY = lerp(0f, (sideCaptionY - (centredY + centredSize + captionGap)).toPx(), s)
                        alpha = captionShown
                    },
            ) { currentSong ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = currentSong.title,
                        style = TvType.Title.copy(fontSize = 19.sp, lineHeight = 24.sp),
                        color = TvGlass.TextPrimary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (currentSong.artist.isNotBlank()) {
                        Text(
                            text = currentSong.artist,
                            style = TvType.Body.copy(fontWeight = FontWeight.W400, fontSize = 14.sp),
                            color = TvGlass.TextSecondary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (showLyricsPanel) {
            TvLyricsPane(
                song = song,
                lyrics = lyrics,
                subLines = subLines,
                subAlpha = subAlpha,
                position = position,
                lyricsLoading = lyricsLoading,
                isPlaying = isPlaying,
                interactiveLyrics = interactiveLyrics,
                accent = accent,
                underControls = { underControlsState.value },
                onSeek = onSeek,
                modifier = Modifier
                    .padding(
                        start = sideStart + sideSize + 51.dp,
                        end = 38.dp,
                        top = if (interactiveLyrics) 36.dp else 0.dp,
                        bottom = if (interactiveLyrics) 44.dp else 0.dp,
                    )
                    .fillMaxHeight()
                    .graphicsLayer { alpha = sideState.value },
            )
        }
    }
}

/**
 * Spinning vinyl turntable stage for TV landscape Now Playing.
 * Supports both Full Disc and Cropped framing plus Normal or Interactive lyrics on the right.
 */
@Composable
internal fun TvVinylNowPlayingStage(
    song: Song,
    isPlaying: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    scrubTargetMs: Long?,
    lyrics: List<LyricLine>,
    subLines: List<LyricLine>?,
    subAlpha: Float,
    showLyrics: Boolean,
    lyricsLoading: Boolean,
    interactiveLyrics: Boolean,
    fullDisc: Boolean,
    vinylAppearance: VinylAppearance,
    accent: Color,
    reduceMotion: Boolean,
    reduceBlur: Boolean,
    controlsVisible: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val underControlsState = animateFloatAsState(if (controlsVisible) 1f else 0f, tween(320, easing = FluidEasing), label = "vinylLyricsFade")
    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(
                start = if (fullDisc) 28.dp else 0.dp,
                end = 44.dp,
                top = 20.dp,
                bottom = 20.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvVinylTurntableStage(
            artworkUrl = song.thumbnailUrl,
            trackKey = song.videoId,
            albumKey = song.albumId ?: song.videoId,
            style = vinylAppearance,
            palette = accent,
            isPlaying = isPlaying,
            position = position,
            durationMs = durationMs,
            scrubTargetMs = scrubTargetMs,
            fullDisc = fullDisc,
            reduceMotion = reduceMotion,
            reduceBlur = reduceBlur,
            modifier = Modifier
                .weight(0.50f)
                .fillMaxHeight()
                .graphicsLayer {},
        )
        Box(
            modifier = Modifier
                .weight(0.50f)
                .fillMaxHeight()
                .graphicsLayer {}
                .padding(
                    start = 24.dp,
                    top = if (interactiveLyrics) 16.dp else 8.dp,
                    bottom = if (interactiveLyrics) 24.dp else 8.dp,
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (showLyrics) {
                TvLyricsPane(
                    song = song,
                    lyrics = lyrics,
                    subLines = subLines,
                    subAlpha = subAlpha,
                    position = position,
                    lyricsLoading = lyricsLoading,
                    isPlaying = isPlaying,
                    interactiveLyrics = interactiveLyrics,
                    accent = accent,
                    underControls = { underControlsState.value },
                    onSeek = onSeek,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                TvStageTitleColumn(
                    song = song,
                    controlsVisible = controlsVisible,
                    modifier = Modifier.fillMaxWidth().padding(end = 16.dp),
                )
            }
        }
    }
}

/**
 * Reel-to-reel Tape Deck stage for TV landscape Now Playing.
 * Supports Whole (Staggered or Level) and Cropped framings plus Normal or Interactive lyrics on the right.
 */
@Composable
internal fun TvTapeDeckNowPlayingStage(
    song: Song,
    isPlaying: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    scrubTargetMs: Long?,
    lyrics: List<LyricLine>,
    subLines: List<LyricLine>?,
    subAlpha: Float,
    showLyrics: Boolean,
    lyricsLoading: Boolean,
    interactiveLyrics: Boolean,
    wholeReels: Boolean,
    reelsLevel: Boolean,
    tapeDeckAppearance: TapeDeckAppearance,
    accent: Color,
    reduceMotion: Boolean,
    controlsVisible: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    TvDeckNowPlayingStage(
        song = song,
        isPlaying = isPlaying,
        position = position,
        lyrics = lyrics,
        subLines = subLines,
        subAlpha = subAlpha,
        showLyrics = showLyrics,
        lyricsLoading = lyricsLoading,
        interactiveLyrics = interactiveLyrics,
        whole = wholeReels,
        accent = accent,
        controlsVisible = controlsVisible,
        onSeek = onSeek,
        modifier = modifier,
    ) { deckModifier ->
        TvTapeDeckStage(
            song = song,
            artworkUrl = song.thumbnailUrl,
            style = tapeDeckAppearance,
            palette = accent,
            isPlaying = isPlaying,
            position = position,
            durationMs = durationMs,
            scrubTargetMs = scrubTargetMs,
            wholeReels = wholeReels,
            reelsLevel = reelsLevel,
            reduceMotion = reduceMotion,
            modifier = deckModifier,
        )
    }
}

/**
 * Speaker stage for TV landscape Now Playing: the whole speaker or a close-up, plus Normal or Interactive lyrics on
 * the right.
 */
@Composable
internal fun TvSpeakerNowPlayingStage(
    song: Song,
    isPlaying: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    scrubTargetMs: Long?,
    lyrics: List<LyricLine>,
    subLines: List<LyricLine>?,
    subAlpha: Float,
    showLyrics: Boolean,
    lyricsLoading: Boolean,
    interactiveLyrics: Boolean,
    speakerAppearance: SpeakerAppearance,
    accent: Color,
    reduceMotion: Boolean,
    controlsVisible: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    TvDeckNowPlayingStage(
        song = song,
        isPlaying = isPlaying,
        position = position,
        lyrics = lyrics,
        subLines = subLines,
        subAlpha = subAlpha,
        showLyrics = showLyrics,
        lyricsLoading = lyricsLoading,
        interactiveLyrics = interactiveLyrics,
        whole = speakerAppearance.fullSpeaker,
        accent = accent,
        controlsVisible = controlsVisible,
        onSeek = onSeek,
        modifier = modifier,
    ) { deckModifier ->
        TvSpeakerStage(
            song = song,
            artworkUrl = song.thumbnailUrl,
            style = speakerAppearance,
            palette = accent,
            isPlaying = isPlaying,
            position = position,
            durationMs = durationMs,
            scrubTargetMs = scrubTargetMs,
            reduceMotion = reduceMotion,
            modifier = deckModifier,
        )
    }
}

/** The page Tape Deck and Speaker share: the [deck] on the left, lyrics or the title on the right. */
@Composable
private fun TvDeckNowPlayingStage(
    song: Song,
    isPlaying: Boolean,
    position: PlaybackPosition,
    lyrics: List<LyricLine>,
    subLines: List<LyricLine>?,
    subAlpha: Float,
    showLyrics: Boolean,
    lyricsLoading: Boolean,
    interactiveLyrics: Boolean,
    /** All of the deck is shown, with a margin; otherwise it runs off the screen's edges. */
    whole: Boolean,
    accent: Color,
    controlsVisible: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier,
    deck: @Composable (Modifier) -> Unit,
) {
    val underControlsState = animateFloatAsState(if (controlsVisible) 1f else 0f, tween(320, easing = FluidEasing), label = "deckLyricsFade")
    val showDeckScrim by remember { derivedStateOf { underControlsState.value > 0.01f } }
    Box(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = if (whole) 24.dp else 0.dp,
                    end = 44.dp,
                    top = if (whole) 20.dp else 0.dp,
                    bottom = if (whole) 20.dp else 0.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            deck(
                Modifier
                    .weight(0.50f)
                    .fillMaxHeight()
                    .graphicsLayer {},
            )
            Box(
                modifier = Modifier
                    .weight(0.50f)
                    .fillMaxHeight()
                    .graphicsLayer {}
                    .padding(
                        start = 24.dp,
                        top = when {
                            !whole && interactiveLyrics -> 36.dp
                            !whole -> 28.dp
                            interactiveLyrics -> 16.dp
                            else -> 8.dp
                        },
                        bottom = when {
                            !whole && interactiveLyrics -> 44.dp
                            !whole -> 28.dp
                            interactiveLyrics -> 24.dp
                            else -> 8.dp
                        },
                    ),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (showLyrics) {
                    TvLyricsPane(
                        song = song,
                        lyrics = lyrics,
                        subLines = subLines,
                        subAlpha = subAlpha,
                        position = position,
                        lyricsLoading = lyricsLoading,
                        isPlaying = isPlaying,
                        interactiveLyrics = interactiveLyrics,
                        accent = accent,
                        underControls = { underControlsState.value },
                        onSeek = onSeek,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    TvStageTitleColumn(
                        song = song,
                        controlsVisible = controlsVisible,
                        modifier = Modifier.fillMaxWidth().padding(end = 16.dp),
                    )
                }
            }
        }
        // Subtle bottom contrast scrim only while TvTransport is visible so title, artist,
        // codec info, and seekbar stay legible over a bright deck without dimming
        // the deck when controls auto-hide.
        if (showDeckScrim) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = underControlsState.value }
                    .drawWithCache {
                        val scrim = Brush.verticalGradient(
                            0.50f to Color.Transparent,
                            0.76f to Color.Black.copy(alpha = 0.58f),
                            1f to Color.Black.copy(alpha = 0.86f),
                        )
                        onDrawBehind { drawRect(brush = scrim) }
                    },
            )
        }
    }
}

/**
 * Curved-edge Poster stage for TV landscape Now Playing.
 * Renders the curved artwork (with optional Motion Artwork / Spotify Canvas clipped inside),
 * thicker curved progress rim, live rim visualizer, and Normal or Interactive lyrics on the right.
 */
@Composable
internal fun TvPosterNowPlayingStage(
    song: Song,
    isPlaying: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    scrubTargetMs: Long?,
    lyrics: List<LyricLine>,
    subLines: List<LyricLine>?,
    subAlpha: Float,
    showLyrics: Boolean,
    lyricsHidden: Boolean,
    lyricsLoading: Boolean,
    interactiveLyrics: Boolean,
    visualizerEnabled: Boolean,
    posterAnimatedArtwork: Boolean,
    accent: Color,
    reduceMotion: Boolean,
    controlsVisible: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val underControlsState = animateFloatAsState(if (controlsVisible) 1f else 0f, tween(320, easing = FluidEasing), label = "posterLyricsFade")
    val canvasEnabled by AppSettings.animatedCanvas.collectAsState()
    val canvasOverCellular by AppSettings.canvasOverCellular.collectAsState()
    val meteredConnection by AppSettings.meteredConnection.collectAsState()
    val lyricsCanvasEnabled by TvSettings.tvLyricsCanvasEnabled.collectAsState()
    val disableSpotifyCanvas by AppSettings.disableSpotifyCanvas.collectAsState()
    val lyricsPaneVisible = showLyrics || (interactiveLyrics && !lyricsHidden)
    val allowPosterCanvas = canvasEnabled &&
        (meteredConnection != true || canvasOverCellular) &&
        posterAnimatedArtwork &&
        !reduceMotion &&
        (!lyricsPaneVisible || lyricsCanvasEnabled)
    var canvas by remember(song.videoId) { mutableStateOf<CanvasArtwork?>(null) }
    LaunchedEffect(song.videoId, allowPosterCanvas, disableSpotifyCanvas) {
        canvas = null
        canvas = if (allowPosterCanvas) CanvasRepository.canvasFor(song) else null
    }
    val activeCanvas = if (allowPosterCanvas) {
        canvas?.takeIf { !disableSpotifyCanvas || it.source != CanvasSource.SPOTIFY }
    } else null

    Row(
        modifier = modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvPosterArtworkPanel(
            artworkUrl = song.thumbnailUrl,
            trackKey = song.videoId,
            posterCanvas = activeCanvas,
            accent = accent,
            isPlaying = isPlaying,
            position = position,
            durationMs = durationMs,
            scrubTargetMs = scrubTargetMs,
            visualizerEnabled = visualizerEnabled,
            reduceMotion = reduceMotion,
            modifier = Modifier
                .weight(0.48f)
                .fillMaxHeight()
                .graphicsLayer {},
        )
        Box(
            modifier = Modifier
                .weight(0.52f)
                .fillMaxHeight()
                .graphicsLayer {}
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
                .padding(
                    start = 18.dp,
                    end = 44.dp,
                    top = if (interactiveLyrics) 36.dp else 28.dp,
                    bottom = if (interactiveLyrics) 44.dp else 28.dp,
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (lyricsPaneVisible) {
                TvLyricsPane(
                    song = song,
                    lyrics = lyrics,
                    subLines = subLines,
                    subAlpha = subAlpha,
                    position = position,
                    lyricsLoading = lyricsLoading,
                    isPlaying = isPlaying,
                    interactiveLyrics = interactiveLyrics,
                    accent = accent,
                    underControls = { underControlsState.value },
                    onSeek = onSeek,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                TvStageTitleColumn(
                    song = song,
                    controlsVisible = controlsVisible,
                    modifier = Modifier.fillMaxWidth().padding(end = 16.dp),
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Transport
// ─────────────────────────────────────────────────────────────────────────────

private const val LYRIC_FONT_SCALE = 0.8f

private val TransportScrim = Brush.verticalGradient(
    0f to Color.Transparent,
    0.4f to Color.Black.copy(alpha = 0.38f),
    1f to Color.Black.copy(alpha = 0.66f),
)

/**
 * The transport: what's playing and its quality on the left, the song's buttons
 * on the right, the scrubber under both. Up Next opens beneath the scrubber and
 * pushes the rest up.
 */
@Composable
internal fun TvTransport(
    song: Song,
    isPlaying: Boolean,
    isLoading: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    scrubTarget: Long?,
    isLiked: Boolean,
    canLike: Boolean = true,
    lyricsAvailable: Boolean,
    lyricsOn: Boolean,
    upNextOpen: Boolean,
    scrubberFocus: FocusRequester,
    onScrubHoldStart: (Int) -> Unit,
    onScrubHoldStop: () -> Unit,
    onSelectOnScrubber: () -> Unit,
    onOpenUpNext: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleLyrics: () -> Unit,
    onToggleUpNext: () -> Unit,
    onMore: () -> Unit,
    upNext: @Composable () -> Unit,
) {
    val showStats by AppSettings.showNerdStats.collectAsState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind { drawRect(TransportScrim) }
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(start = 45.dp, end = 45.dp, top = 77.dp, bottom = 24.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            AnimatedContent(
                targetState = song,
                contentKey = { it.videoId },
                transitionSpec = {
                    (fadeIn(tween(320, easing = FluidEasing)) +
                        slideInVertically(tween(320, easing = FluidEasing)) { it / 6 })
                        .togetherWith(
                            fadeOut(tween(170, easing = FluidEasing)) +
                                slideOutVertically(tween(170, easing = FluidEasing)) { -it / 8 },
                        )
                },
                label = "tvTransportTrackGlide",
                modifier = Modifier.weight(1f),
            ) { currentSong ->
                Column {
                    Text(
                        text = currentSong.title,
                        style = TvType.Title.copy(fontSize = 19.sp, lineHeight = 24.sp),
                        color = TvGlass.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOf(currentSong.artist, currentSong.albumName.orEmpty()).filter { it.isNotBlank() }.joinToString(" — "),
                        style = TvType.Body.copy(fontWeight = FontWeight.W400, fontSize = 14.sp),
                        color = TvGlass.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TvQualityLine(
                        songVideoId = currentSong.videoId,
                        showStats = showStats,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                TvTransportButton(
                    icon = if (isLiked) BitChordIcons.StarFilled else BitChordIcons.Star,
                    contentDescription = if (isLiked) "Unfavorite" else "Favorite",
                    enabled = canLike,
                    onClick = onToggleLike,
                )
                TvTransportButton(
                    icon = BitChordIcons.LyricsQuote,
                    contentDescription = "Lyrics",
                    active = lyricsOn,
                    enabled = lyricsAvailable,
                    onClick = onToggleLyrics,
                )
                TvTransportButton(
                    icon = BitChordIcons.Queue,
                    contentDescription = "Up Next",
                    active = upNextOpen,
                    onClick = onToggleUpNext,
                )
                TvTransportButton(
                    icon = Icons.Rounded.MoreHoriz,
                    contentDescription = "More",
                    onClick = onMore,
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        TvScrubber(
            position = position,
            durationMs = durationMs,
            isPlaying = isPlaying,
            isLoading = isLoading,
            scrubTarget = scrubTarget,
            focusRequester = scrubberFocus,
            onScrubHoldStart = onScrubHoldStart,
            onScrubHoldStop = onScrubHoldStop,
            onSelect = onSelectOnScrubber,
            onDown = onOpenUpNext,
        )
        AnimatedVisibility(
            visible = upNextOpen,
            enter = expandVertically(tween(340, easing = FluidEasing)) + fadeIn(tween(240, easing = FastOutSlowInEasing)),
            exit = shrinkVertically(tween(240, easing = FastOutSlowInEasing)) + fadeOut(tween(180, easing = FastOutSlowInEasing)),
        ) {
            Column {
                Spacer(modifier = Modifier.height(18.dp))
                upNext()
            }
        }
    }
}

/** A round glyph button on the transport; [active] keeps it lit while focus is elsewhere. */
@Composable
private fun TvTransportButton(
    icon: ImageVector?,
    contentDescription: String,
    onClick: () -> Unit,
    active: Boolean = false,
    enabled: Boolean = true,
    size: androidx.compose.ui.unit.Dp = 37.dp,
    badge: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier = Modifier
            .size(size)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .tvLift(interaction, CircleShape, focusedScale = 1.1f, elevation = 10.dp)
            .tvPlatter(interaction, resting = if (active) TvGlass.FillSelected else TvGlass.Fill)
            .tvClick(interaction, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (focused) TvGlass.OnPlatter else TvGlass.TextPrimary,
                modifier = Modifier.size(size * 0.46f),
            )
        } else if (badge != null) {
            // The phone's Repeat One: the digit in place of the loop.
            Text(
                text = badge,
                style = TvType.Body.copy(fontSize = 14.sp, fontWeight = FontWeight.W700),
                color = if (focused) TvGlass.OnPlatter else TvGlass.TextPrimary,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Scrubber
// ─────────────────────────────────────────────────────────────────────────────

/**
 * The playhead. Its bar is drawn straight from [PlaybackPosition] on every frame
 * while playing — carried forward between the player's readings by the time they
 * were taken — so it glides rather than stepping, and redraws only itself.
 * Left and right scrub; the seek happens once the presses stop.
 */
@Composable
private fun TvScrubber(
    position: PlaybackPosition,
    durationMs: Long,
    isPlaying: Boolean,
    isLoading: Boolean,
    scrubTarget: Long?,
    focusRequester: FocusRequester,
    onScrubHoldStart: (Int) -> Unit,
    onScrubHoldStop: () -> Unit,
    onSelect: () -> Unit,
    onDown: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    var hadFocus by remember { mutableStateOf(false) }
    val frame = remember { mutableLongStateOf(0L) }
    // Smooth 30 Hz glide while focused for fluid scrubbing; low-power 8 Hz when unfocused.
    LaunchedEffect(isPlaying, focused) {
        if (!isPlaying) return@LaunchedEffect
        val stepMs = if (focused) 33L else 120L
        while (isActive) {
            frame.longValue = System.nanoTime()
            delay(stepMs)
        }
    }
    val thicknessState = animateDpAsState(if (focused) 6.dp else 4.dp, tween(160), label = "scrubThickness")

    Column {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp)
                .focusRequester(focusRequester)
                .onKeyEvent { event ->
                    val code = event.nativeKeyEvent.keyCode
                    if (event.type == KeyEventType.KeyUp) {
                        if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                            onScrubHoldStop()
                            return@onKeyEvent true
                        }
                        return@onKeyEvent false
                    }
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (event.nativeKeyEvent.repeatCount == 0) onScrubHoldStart(-1)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (event.nativeKeyEvent.repeatCount == 0) onScrubHoldStart(+1)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { onDown(); true }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            onSelect(); true
                        }
                        else -> false
                    }
                }
                .onFocusChanged {
                    if (hadFocus && !it.isFocused) onScrubHoldStop()
                    hadFocus = it.isFocused
                }
                .focusable(interactionSource = interaction)
                .drawBehind {
                    val now = frame.longValue
                    val shown = scrubTarget ?: livePosition(position, isPlaying, now, durationMs)
                    if (size.width <= 0f) return@drawBehind
                    val fraction = if (durationMs > 0) (shown.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
                    val h = thicknessState.value.toPx()
                    val top = (size.height - h) / 2f
                    val radius = CornerRadius(h / 2f)
                    drawRoundRect(
                        color = Color.White.copy(alpha = if (focused) 0.30f else 0.22f),
                        topLeft = Offset(0f, top),
                        size = Size(size.width, h),
                        cornerRadius = radius,
                    )
                    drawRoundRect(
                        color = Color.White.copy(alpha = if (focused) 1f else 0.88f),
                        topLeft = Offset(0f, top),
                        size = Size(size.width * fraction, h),
                        cornerRadius = radius,
                    )
                    if (focused) {
                        val x = if (size.width > 2f * h) {
                            (size.width * fraction).coerceIn(h, size.width - h)
                        } else {
                            size.width / 2f
                        }
                        drawCircle(Color.White.copy(alpha = 0.28f), radius = h * 1.85f, center = Offset(x, size.height / 2f))
                        drawCircle(Color.White, radius = h * 1.15f, center = Offset(x, size.height / 2f))
                    }
                },
        )
        TvScrubTimes(
            position = position,
            durationMs = durationMs,
            scrubTarget = scrubTarget,
            isLoading = isLoading,
        )
    }
}

private fun livePosition(position: PlaybackPosition, isPlaying: Boolean, frameNanos: Long, durationMs: Long): Long {
    val read = position.positionMs
    if (!isPlaying || !position.advancing || position.sampledAtNanos == 0L || frameNanos == 0L) return read
    val carried = (frameNanos - position.sampledAtNanos) / 1_000_000L
    return (read + carried.coerceIn(0L, 1_500L)).coerceAtMost(durationMs.coerceAtLeast(read))
}

/** Elapsed on the left, remaining on the right — recomposed once a second, not once a frame. */
@Composable
private fun TvScrubTimes(
    position: PlaybackPosition,
    durationMs: Long,
    scrubTarget: Long?,
    isLoading: Boolean,
) {
    val second by remember(position) { derivedStateOf { position.positionMs / 1000L } }
    val shownMs = scrubTarget ?: (second * 1000L)
    Box(modifier = Modifier.fillMaxWidth().padding(top = 3.dp)) {
        Text(
            text = formatClock(shownMs),
            style = TvType.Caption,
            color = if (scrubTarget != null) TvGlass.TextPrimary else TvGlass.TextSecondary,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        if (isLoading) {
            TvActivityIndicator(size = 13.dp, modifier = Modifier.align(Alignment.Center))
        }
        Text(
            text = if (durationMs > 0) "-" + formatClock((durationMs - shownMs).coerceAtLeast(0L)) else "",
            style = TvType.Caption,
            color = TvGlass.TextSecondary,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

internal fun formatClock(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}

// ─────────────────────────────────────────────────────────────────────────────
// Quality
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Apple Music's quality badge — Dolby Atmos, Hi-Res Lossless or Lossless — read
 * from what's actually decoding, and with Stats for Nerds on, the stream itself.
 */
internal fun matchingTvNerdStats(
    snapshot: NerdStats.Snapshot?,
    songVideoId: String,
): NerdStats.Snapshot? = snapshot?.takeIf { it.mediaId == null || it.mediaId == songVideoId }

@Composable
private fun TvQualityLine(songVideoId: String, showStats: Boolean, modifier: Modifier = Modifier) {
    val snapshot by NerdStats.current.collectAsState()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsState()
    val stats = matchingTvNerdStats(snapshot, songVideoId) ?: return
    val label = when {
        stats.isDolbyAtmos -> "Dolby Atmos"
        stats.isHiRes -> "Hi-Res Lossless"
        stats.isLossless || stats.isHiQuality || !stats.mimeType.isNullOrBlank() -> "Lossless"
        else -> null
    }
    val detail = if (showStats) streamDetail(stats) else null
    if (label == null && detail.isNullOrBlank()) return
    val shimmerProgress = remember { Animatable(0f) }
    var sweeping by remember { mutableStateOf(false) }
    LaunchedEffect(label, reduceAnimation) {
        if (label == null || reduceAnimation) {
            sweeping = false
            shimmerProgress.snapTo(0f)
            return@LaunchedEffect
        }
        while (true) {
            sweeping = true
            shimmerProgress.snapTo(0f)
            shimmerProgress.animateTo(1f, tween(durationMillis = 1_400, easing = LinearEasing))
            sweeping = false
            delay(4_600L)
        }
    }
    val baseTint = TvGlass.TextPrimary.copy(alpha = 0.68f)
    val highlightTint = Color.White
    val shimmerStops = remember(baseTint, highlightTint) {
        arrayOf(0f to baseTint, 0.5f to highlightTint, 1f to baseTint)
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (label != null) {
            val badgeShimmerModifier = if (sweeping) {
                Modifier
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        val width = size.width
                        val band = width * 0.55f
                        val center = -band + shimmerProgress.value * (width + 2f * band)
                        drawRect(
                            brush = Brush.linearGradient(
                                colorStops = shimmerStops,
                                start = Offset(center - band, 0f),
                                end = Offset(center + band, 0f),
                            ),
                            blendMode = BlendMode.SrcIn,
                        )
                    }
            } else {
                Modifier
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.White.copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = badgeShimmerModifier,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        painter = painterResource(
                            if (stats.isDolbyAtmos) Res.drawable.ic_dolby_atmos else Res.drawable.ic_lossless,
                        ),
                        contentDescription = null,
                        tint = if (sweeping) highlightTint else TvGlass.TextPrimary.copy(alpha = 0.85f),
                        modifier = Modifier.height(if (stats.isDolbyAtmos) 9.dp else 10.dp),
                    )
                    Text(
                        text = label,
                        style = TvType.Caption.copy(fontSize = 11.sp, fontWeight = FontWeight.W600),
                        color = if (sweeping) highlightTint else TvGlass.TextPrimary.copy(alpha = 0.85f),
                    )
                }
            }
        }
        if (!detail.isNullOrBlank()) {
            Text(text = detail, style = TvType.Caption, color = TvGlass.TextTertiary, maxLines = 1)
        }
    }
}

internal fun streamDetail(
    s: NerdStats.Snapshot,
    @Suppress("UNUSED_PARAMETER") activeSourceLabel: String? = null,
): String {
    val codec = when (val mime = s.mimeType?.lowercase()) {
        null -> null
        "audio/flac" -> "FLAC"
        "audio/alac" -> "ALAC"
        "audio/aiff", "audio/x-aiff" -> "AIFF"
        "audio/x-matroska" -> "MKA"
        "audio/mp4a-latm", "audio/aac" -> "AAC"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/mpeg" -> "MP3"
        "audio/eac3", "audio/eac3-joc" -> "Dolby Digital Plus"
        "audio/ac3" -> "Dolby Digital"
        "audio/ac4" -> "Dolby AC-4"
        "audio/raw" -> "PCM"
        else -> mime.substringAfter('/').uppercase()
    }
    val rate = s.sampleRateHz
    val depth = s.bitDepth
    val format = when {
        depth != null && rate != null -> "$depth-bit/${khz(rate)}"
        rate != null -> khz(rate)
        else -> null
    }
    val bitrate = s.bitrateKbps?.takeIf { it > 0 }?.let { "$it kbps" }
    return listOfNotNull(codec, format, bitrate).joinToString(" · ")
}

private fun khz(hz: Int): String {
    val k = hz / 1000f
    return if (k % 1f == 0f) "${k.toInt()} kHz" else String.format(Locale.US, "%.1f kHz", k)
}

// ─────────────────────────────────────────────────────────────────────────────
// Up Next
// ─────────────────────────────────────────────────────────────────────────────

/** What plays after this song, with the queue's Shuffle, Repeat and Autoplay. */
@Composable
internal fun TvUpNext(
    queue: List<Song>,
    currentIndex: Int,
    shuffle: Boolean,
    repeatMode: Int,
    autoplay: Boolean,
    autoplayMode: AutoplayMode,
    firstCardFocus: FocusRequester,
    onJump: (Int) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onToggleAutoplayMode: () -> Unit,
) {
    val upcoming = remember(queue, currentIndex) { queue.drop(currentIndex + 1) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Up Next",
                style = TvType.Headline,
                color = TvGlass.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvTransportButton(
                    icon = BitChordIcons.Shuffle,
                    contentDescription = "Shuffle",
                    active = shuffle,
                    size = 32.dp,
                    onClick = onToggleShuffle,
                )
                TvTransportButton(
                    icon = if (repeatMode == Player.REPEAT_MODE_ONE) null else BitChordIcons.Repeat,
                    contentDescription = when (repeatMode) {
                        Player.REPEAT_MODE_ONE -> "Repeat One"
                        Player.REPEAT_MODE_ALL -> "Repeat All"
                        else -> "Repeat Off"
                    },
                    active = repeatMode != Player.REPEAT_MODE_OFF,
                    badge = if (repeatMode == Player.REPEAT_MODE_ONE) "1" else null,
                    size = 32.dp,
                    onClick = onCycleRepeat,
                )
                TvTransportButton(
                    icon = BitChordIcons.Infinity,
                    contentDescription = "Autoplay",
                    active = autoplay,
                    size = 32.dp,
                    onClick = onToggleAutoplay,
                )
                if (autoplay) {
                    TvAutoplayModePill(
                        mode = autoplayMode,
                        onClick = onToggleAutoplayMode,
                    )
                }
            }
        }
        if (upcoming.isEmpty()) {
            Text(
                text = if (autoplay) "Similar music will play when this song ends." else "Nothing is queued after this song.",
                style = TvType.Callout,
                color = TvGlass.TextSecondary,
                modifier = Modifier
                    .padding(vertical = 21.dp)
                    .focusRequester(firstCardFocus)
                    .focusable(),
            )
        } else {
            val keyed = remember(upcoming) {
                val seen = HashMap<String, Int>()
                val usedKeys = HashSet<String>()
                upcoming.mapIndexed { idx, song ->
                    val occ = seen.getOrDefault(song.videoId, 0).also { seen[song.videoId] = it + 1 }
                    val base = song.queueEntryId ?: "${song.videoId}#$occ"
                    var key = base
                    var repeat = 1
                    while (!usedKeys.add(key)) key = "$base~${repeat++}"
                    Triple(idx, key, song)
                }
            }
            TvRow(
                items = keyed,
                key = { it.second },
                leading = 0.dp,
                trailing = 19.dp,
                spacing = 16.dp,
                top = 13.dp,
                bottom = 5.dp,
            ) { i, entry ->
                TvLockup(
                    title = entry.third.title,
                    subtitle = entry.third.artist,
                    artworkUrl = entry.third.thumbnailUrl,
                    width = 99.dp,
                    onClick = { onJump(currentIndex + 1 + i) },
                    modifier = if (i == 0) Modifier.focusRequester(firstCardFocus) else Modifier,
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Feedback
// ─────────────────────────────────────────────────────────────────────────────

internal enum class TvFlash { Play, Pause, Next, Previous }

@Composable
private fun TvAutoplayModePill(
    mode: AutoplayMode,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val label = if (mode == AutoplayMode.FAMILIAR) "Familiar" else "Discovery"
    Box(
        modifier = Modifier
            .height(32.dp)
            .tvLift(interaction, CircleShape, focusedScale = 1.06f, elevation = 10.dp)
            .tvPlatter(interaction, resting = TvGlass.FillSelected)
            .tvClick(interaction, onClick = onClick)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = TvType.Caption.copy(fontSize = 12.sp, fontWeight = FontWeight.W600),
            color = if (focused) TvGlass.OnPlatter else TvGlass.TextPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The glyph that answers a remote press while the transport is hidden — play,
 * pause, next, previous — in the phone's own transport icons. Shows, holds, fades.
 */
@Composable
internal fun TvFlashGlyph(flash: TvFlash?, tick: Int, modifier: Modifier = Modifier) {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(tick) {
        if (tick == 0) return@LaunchedEffect
        alpha.snapTo(1f)
        delay(420)
        alpha.animateTo(0f, tween(360))
    }
    val shown = flash ?: return
    Box(
        modifier = modifier
            .size(94.dp)
            .graphicsLayer {
                this.alpha = alpha.value
                val s = 0.92f + 0.08f * alpha.value
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.34f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(
                when (shown) {
                    TvFlash.Play -> Res.drawable.ic_player_play
                    TvFlash.Pause -> Res.drawable.ic_player_pause
                    TvFlash.Next -> Res.drawable.ic_player_next
                    TvFlash.Previous -> Res.drawable.ic_player_previous
                },
            ),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(40.dp),
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Nothing playing
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TvNothingPlaying(onBrowse: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(38.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = BitChordIcons.MusicNote,
            contentDescription = null,
            tint = TvGlass.TextTertiary,
            modifier = Modifier.size(58.dp),
        )
        Spacer(modifier = Modifier.height(19.dp))
        Text(text = "Not Playing", style = TvType.Title, color = TvGlass.TextPrimary)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Choose something from Home, Search or your Library.",
            style = TvType.Callout,
            color = TvGlass.TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 384.dp),
        )
        Spacer(modifier = Modifier.height(21.dp))
        TvButton(text = "Browse Music", onClick = onBrowse, modifier = Modifier.width(208.dp).tvInitialFocus())
    }
}
