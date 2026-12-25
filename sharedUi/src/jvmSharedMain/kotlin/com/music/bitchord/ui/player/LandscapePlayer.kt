package com.music.bitchord.ui.player

import dev.chrisbanes.haze.HazeState
import com.music.bitchord.sharedui.resources.*

import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.music.bitchord.ui.components.ExplicitBadge
import com.music.bitchord.ui.components.menuAnchor
import com.music.bitchord.ui.graphics.FADE_CURVE_STOPS
import com.music.bitchord.ui.graphics.smootherStep
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.theme.stableStatusBarInsets
import com.music.bitchord.data.canvas.CanvasArtwork
import com.music.bitchord.data.canvas.CanvasSource
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.Song

/**
 * The widest the two columns are allowed to get between them, centred in
 * whatever is left over.
 *
 * Without a cap the lyric column simply takes every pixel past the artwork,
 * and on a wide window that is a column of text with a hand's width of empty
 * backdrop trailing off the right of every line. Lyrics are read down, not
 * across: past a certain measure the extra width is further for the eye to
 * travel back rather than more room for the words.
 */
private val LANDSCAPE_PLAYER_MAX_WIDTH = 1100.dp

/**
 * Below this height the landscape player tightens its right column — smaller
 * transport, shorter gaps — so a phone on its side fits the credits, the
 * scrubber, the transport and the volume bar between its status and
 * navigation bars without any of them falling off the bottom.
 */
private val LANDSCAPE_COMPACT_HEIGHT = 440.dp

internal fun landscapeFooterBottomPadding(safeHeight: Dp): Dp =
    if (safeHeight < LANDSCAPE_COMPACT_HEIGHT) 8.dp else 20.dp

/**
 * Symmetric horizontal padding for the left-half full-bleed footer (`BestPartPill`
 * and bottom actions row) so it stays dead-center at `halfWidth / 2` while clearing
 * both the start-edge display cutout (`safeStart`) and the right-edge dissolve.
 * Falls back to asymmetric start-preserving padding on narrow foldables where
 * symmetric padding would squeeze the 3-icon action row below `224.dp`.
 */
internal fun landscapeFullBleedFooterHorizontalPadding(
    halfWidth: Dp,
    safeStart: Dp,
    gutter: Dp,
): Pair<Dp, Dp> {
    val symPad = maxOf(safeStart, gutter)
    val minContentWidth = 224.dp
    if (halfWidth - symPad * 2 >= minContentWidth) {
        return symPad to symPad
    }
    val start = maxOf(safeStart, minOf(gutter, 10.dp))
    val remaining = (halfWidth - start - minContentWidth).coerceAtLeast(0.dp)
    val end = minOf(gutter, remaining).coerceAtLeast(minOf(10.dp, remaining))
    return start to end
}

/**
 * Side margin of the landscape player's sleeve column and credits on a
 * phone-height window, in place of [PLAYER_GUTTER].
 */
private val LANDSCAPE_GUTTER_COMPACT = 20.dp

/**
 * How the right column hands over between the player, the lyrics and the
 * queue. The left column never moves, so a crossfade is the whole transition —
 * the same page being turned, not a panel being opened.
 */
private const val LANDSCAPE_PANE_FADE_IN_MS = 150
private const val LANDSCAPE_PANE_FADE_IN_DELAY_MS = 40
private const val LANDSCAPE_PANE_FADE_OUT_MS = 90

/** Which of its three things the player's content column is showing. */
internal enum class PlayerPane { Main, Lyrics, Queue }

/** The landscape sleeve's corner radius, at rest. */
internal val LANDSCAPE_ART_CORNER = 10.dp

/** The landscape sleeve's shape at rest, for a caller with no docking to do. */
private val LandscapeArtShape = RoundedCornerShape(LANDSCAPE_ART_CORNER)

/** Room above the landscape columns for the sheet's drag handle. */
private val LANDSCAPE_HANDLE_STRIP = 24.dp

/** Horizontal dissolve width on the inner edge of the left-half full-bleed artwork. */
private const val LANDSCAPE_FULL_BLEED_RIGHT_FADE = 0.28f

private fun Modifier.landscapeEdgeDissolve(
    fadeEndLeft: Boolean,
    enabled: () -> Boolean = { true },
    layerAlpha: () -> Float = { 1f },
): Modifier = this
    .graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        alpha = layerAlpha()
    }
    .drawWithCache {
        val w = size.width
        val fadeBrush = if (w > 0f) {
            val startX = if (fadeEndLeft) w * LANDSCAPE_FULL_BLEED_RIGHT_FADE else w * (1f - LANDSCAPE_FULL_BLEED_RIGHT_FADE)
            val endX = if (fadeEndLeft) 0f else w
            Brush.horizontalGradient(
                colorStops = Array(FADE_CURVE_STOPS + 1) { i ->
                    val t = i / FADE_CURVE_STOPS.toFloat()
                    t to Color.Black.copy(alpha = 1f - smootherStep(t))
                },
                startX = startX,
                endX = endX,
            )
        } else null
        onDrawWithContent {
            drawContent()
            if (fadeBrush != null && enabled()) {
                drawRect(brush = fadeBrush, blendMode = BlendMode.DstIn)
            }
        }
    }

@Composable
private fun LandscapeRightPane(
    pane: PlayerPane,
    compact: Boolean,
    gutter: Dp,
    mainPane: @Composable (compact: Boolean) -> Unit,
    lyricsPane: @Composable () -> Unit,
    queuePane: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = pane,
        transitionSpec = {
            fadeIn(
                tween(
                    LANDSCAPE_PANE_FADE_IN_MS,
                    delayMillis = LANDSCAPE_PANE_FADE_IN_DELAY_MS,
                ),
            ) togetherWith fadeOut(tween(LANDSCAPE_PANE_FADE_OUT_MS))
        },
        contentAlignment = Alignment.Center,
        modifier = modifier,
        label = "landscapePane",
    ) { shown ->
        when (shown) {
            PlayerPane.Main -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = gutter),
                contentAlignment = Alignment.Center,
            ) {
                mainPane(compact)
            }
            // The lyric sheet and the queue both reach back across
            // [PLAYER_GUTTER] on their own (see
            // [bleedHorizontally]), so that is the padding they
            // get: their scroll areas then run exactly to the
            // column's edges.
            PlayerPane.Lyrics -> Box(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = PLAYER_GUTTER),
            ) {
                lyricsPane()
            }
            PlayerPane.Queue -> Box(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = PLAYER_GUTTER),
            ) {
                queuePane()
            }
        }
    }
}

/**
 * The player in a landscape window — a tablet, or a phone on its side. See
 * [landscapePlayerAvailable].
 *
 * Two columns of equal width. The left one is the same in every state: the
 * sleeve, and under it the lyrics / output / queue row with the output name —
 * the controls for *which* of the three the right column shows. The right one
 * is that one thing: the credits and transport, the lyric sheet or the queue.
 * Nothing else is drawn twice and nothing moves between columns, so opening
 * the lyrics or the queue is only ever the right column's page being turned.
 *
 * Purely the arrangement. Every slot is built by [NowPlayingScreen], which is
 * where the state behind all of them lives — the same state the portrait
 * player reads, so rotating mid-song carries the open panel, the scrub and the
 * translation mode straight across.
 *
 * Held to [LANDSCAPE_PLAYER_MAX_WIDTH] and centred, inside the safe-drawing
 * insets: a phone on its side has its status bar, navigation bar and camera
 * cutout down the short edges, and the player's content keeps clear of all
 * three while its backdrop still runs underneath them.
 */
@Composable
internal fun LandscapePlayerLayout(
    pane: PlayerPane,
    background: @Composable (Modifier) -> Unit,
    /** The sleeve; handed a modifier that already fixes its size. */
    artwork: @Composable (Modifier) -> Unit,
    /** The row under the sleeve, emitted into its column. */
    actions: @Composable (compactToFit: Boolean) -> Unit,
    /** Optional stats/best-part strip placed above [actions] in full-bleed mode. */
    leftFooterOverlay: (@Composable () -> Unit)? = null,
    /** Credits and transport. [compact] is a phone-height window. */
    mainPane: @Composable (compact: Boolean) -> Unit,
    lyricsPane: @Composable () -> Unit,
    queuePane: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    artworkAspect: Float = 1f,
    /** Left-half edge-to-edge cover art (top, bottom, start) dissolving into the right panel. */
    fullBleed: Boolean = false,
    /** When true, skips host window insets so miniature layout previews match full-screen proportions. */
    layoutPreview: Boolean = false,
    /** Optional modifier applied to the top drag-handle hit strip (e.g. long-press layout picker). */
    handleModifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        background(Modifier.fillMaxSize())

        if (fullBleed) {
            val safeInsets = if (layoutPreview) null else WindowInsets.safeDrawing.union(stableStatusBarInsets()).asPaddingValues()
            val layoutDir = LocalLayoutDirection.current
            val safeTop = safeInsets?.calculateTopPadding() ?: 0.dp
            val safeBottom = safeInsets?.calculateBottomPadding() ?: 0.dp
            val safeStart = safeInsets?.calculateStartPadding(layoutDir) ?: 0.dp
            val safeEnd = safeInsets?.calculateEndPadding(layoutDir) ?: 0.dp

            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val safeHeight = (maxHeight - safeTop - safeBottom).coerceAtLeast(0.dp)
                val compact = safeHeight < LANDSCAPE_COMPACT_HEIGHT
                val gutter = if (compact) LANDSCAPE_GUTTER_COMPACT else PLAYER_GUTTER
                val footerBottom = landscapeFooterBottomPadding(safeHeight)
                val halfWidth = maxWidth / 2
                val (footerStart, footerEnd) = landscapeFullBleedFooterHorizontalPadding(
                    halfWidth = halfWidth,
                    safeStart = safeStart,
                    gutter = gutter,
                )
                val narrowLeftFooter = (halfWidth - footerStart - footerEnd) < 290.dp

                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    ) {
                        artwork(Modifier.fillMaxSize())
                        // Subtle bottom scrim so the best-part pill and
                        // lyrics / output / queue row stay legible over bright art.
                        // Dissolve its inner edge on the same curve as the artwork so
                        // it never leaves a hard vertical seam at the center split.
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(144.dp + safeBottom)
                                .landscapeEdgeDissolve(fadeEndLeft = layoutDir == LayoutDirection.Rtl)
                                .background(
                                    Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        0.45f to Color.Black.copy(alpha = 0.30f),
                                        1f to Color.Black.copy(alpha = 0.65f),
                                    ),
                                ),
                        )
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(
                                    start = footerStart,
                                    end = footerEnd,
                                    bottom = safeBottom + footerBottom,
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            leftFooterOverlay?.invoke()
                            actions(narrowLeftFooter)
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(
                                top = safeTop + LANDSCAPE_HANDLE_STRIP,
                                end = safeEnd,
                                bottom = safeBottom + footerBottom,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        LandscapeRightPane(
                            pane = pane,
                            compact = compact,
                            gutter = gutter,
                            mainPane = mainPane,
                            lyricsPane = lyricsPane,
                            queuePane = queuePane,
                            modifier = Modifier
                                .widthIn(max = LANDSCAPE_PLAYER_MAX_WIDTH / 2)
                                .fillMaxSize(),
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = safeTop)
                        .width(96.dp)
                        .height(LANDSCAPE_HANDLE_STRIP)
                        .then(handleModifier),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(
                        Modifier
                            .offset(y = 8.dp)
                            .width(38.dp)
                            .height(5.dp)
                            .shadow(2.dp, RoundedCornerShape(3.dp), clip = false)
                            .clip(RoundedCornerShape(3.dp))
                            .additiveChrome(LocalPlayerChrome.current)
                            .background(chromeWhite(0.70f)),
                    )
                }
            }
        } else {
            val liveInsets = if (layoutPreview) null else WindowInsets.safeDrawing.asPaddingValues()
            val layoutDir = LocalLayoutDirection.current
            val visibleTop = liveInsets?.calculateTopPadding() ?: 0.dp
            val safeBottom = liveInsets?.calculateBottomPadding() ?: 0.dp
            val safeStart = liveInsets?.calculateStartPadding(layoutDir) ?: 0.dp
            val safeEnd = liveInsets?.calculateEndPadding(layoutDir) ?: 0.dp

            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
            ) {
                val safeHeight = (maxHeight - visibleTop - safeBottom).coerceAtLeast(0.dp)
                val compact = safeHeight < LANDSCAPE_COMPACT_HEIGHT
                val gutter = if (compact) LANDSCAPE_GUTTER_COMPACT else PLAYER_GUTTER
                val footerBottom = landscapeFooterBottomPadding(safeHeight)
                val rowWidth = minOf(maxWidth, LANDSCAPE_PLAYER_MAX_WIDTH)
                val leftWeight = if (compact && rowWidth > safeHeight * 1.9f) 0.45f else 0.5f
                val rightWeight = 1f - leftWeight
                val leftStartPad = maxOf(safeStart, if (compact) 10.dp else 18.dp)
                val leftEndPad = if (compact) 8.dp else 14.dp
                val narrowLeftFooter = (rowWidth * leftWeight - leftStartPad - leftEndPad) < 290.dp

                Row(
                    modifier = Modifier
                        .widthIn(max = LANDSCAPE_PLAYER_MAX_WIDTH)
                        .fillMaxSize(),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(leftWeight)
                            .fillMaxHeight()
                            .padding(
                                top = maxOf(visibleTop, if (compact) 10.dp else 16.dp),
                                start = leftStartPad,
                                end = leftEndPad,
                                bottom = safeBottom + if (compact) 6.dp else 14.dp,
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // The sleeve is square (or widescreen in video mode) and takes
                        // whichever axis runs out first once the row below has had its height.
                        BoxWithConstraints(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            val ratio = artworkAspect.coerceIn(0.5f, 2.5f)
                            val fitW = minOf(maxWidth, maxHeight * ratio)
                            val fitH = fitW / ratio
                            artwork(Modifier.size(fitW, fitH))
                        }
                        Spacer(Modifier.height(if (compact) 6.dp else 12.dp))
                        actions(narrowLeftFooter)
                    }

                    LandscapeRightPane(
                        pane = pane,
                        compact = compact,
                        gutter = gutter,
                        mainPane = mainPane,
                        lyricsPane = lyricsPane,
                        queuePane = queuePane,
                        modifier = Modifier
                            .weight(rightWeight)
                            .fillMaxHeight()
                            .padding(
                                top = visibleTop + LANDSCAPE_HANDLE_STRIP,
                                end = safeEnd,
                                bottom = safeBottom + footerBottom,
                            ),
                    )
                }

                // The sheet closes from a downward drag anywhere nothing else
                // claims, as it does in portrait; this is only the promise.
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = visibleTop)
                        .width(96.dp)
                        .height(LANDSCAPE_HANDLE_STRIP)
                        .then(handleModifier),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(
                        Modifier
                            .offset(y = 8.dp)
                            .width(38.dp)
                            .height(5.dp)
                            .shadow(2.dp, RoundedCornerShape(3.dp), clip = false)
                            .clip(RoundedCornerShape(3.dp))
                            .additiveChrome(LocalPlayerChrome.current)
                            .background(chromeWhite(0.70f)),
                    )
                }
            }
        }
    }
}

/**
 * The landscape player's sleeve: the still cover, and over it the looping
 * clip when there is one.
 *
 * Draws from the screen's own [request][PlayerArtwork.request] rather than a
 * request of its own, so it shares the portrait sleeve's bitmap, its retries
 * and its [loaded][PlayerArtwork.loaded] — rotating never reloads the cover.
 *
 * The clip keeps playing whichever pane is up. The portrait player stops it
 * because its sleeve shrinks to a thumbnail behind a panel; this one never
 * shrinks.
 */
@Composable
internal fun LandscapeArtwork(
    art: PlayerArtwork,
    autoMixFrames: AutoMixCoverFrames?,
    artLoaded: Boolean,
    canvas: CanvasArtwork?,
    canvasPair: AutoMixCanvasTracks?,
    canvasRendered: Boolean,
    isPlaying: Boolean,
    onCanvasRenderedChange: (Boolean) -> Unit,
    hideCanvas: Boolean,
    /** A hidden clip's opacity: zero, or an outgoing Spotify Canvas fading out before an AutoMix reveal. */
    hiddenCanvasAlpha: () -> Float = { 0f },
    /** Hold the outgoing clip on its frame for the AutoMix reveal. */
    freezeCanvas: Boolean = false,
    transitionAlpha: () -> Float,
    transitionStill: () -> ImageBitmap?,
    transitionStillVisible: () -> Boolean,
    captureStill: Boolean,
    onStillCaptured: (ImageBitmap?, Long) -> Unit,
    onClipResumed: () -> Unit,
    modifier: Modifier = Modifier,
    /** Halts the clip for a transition — see [CanvasArtworkPlayer]'s own. */
    pausedForTransition: Boolean = false,
    /**
     * The sleeve's shape, asked for each frame: its corner rounds off into the
     * mini player's cover's as the player docks into it.
     */
    sleeveShape: () -> Shape = { LandscapeArtShape },
    /** How much of the sleeve's shadow is cast, 1 at rest. */
    shadowFraction: () -> Float = { 1f },
    videoRendered: Boolean = false,
    video: (@Composable BoxScope.() -> Unit)? = null,
    coverOffsetFraction: (() -> Float)? = null,
    prevCover: Any? = null,
    nextCover: Any? = null,
    prevKey: String? = null,
    nextKey: String? = null,
    fullBleed: Boolean = false,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val bleed = fullBleed && !videoRendered
    val casts = !bleed && (artLoaded || canvasRendered || videoRendered)
    val effectiveAutoMixFrames = if (videoRendered) null else autoMixFrames
    val effectiveCanvasPair = if (videoRendered) null else canvasPair
    var canvasCover by remember(canvas) { mutableFloatStateOf(0f) }
    val fadeEndLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    shadowElevation = if (casts) 14.dp.toPx() * shadowFraction() else 0f
                    shape = sleeveShape()
                    clip = casts
                }
                .graphicsLayer {
                    shape = sleeveShape()
                    clip = true
                }
                .background(
                    when {
                        videoRendered -> Color.Black
                        bleed -> Color.Transparent
                        else -> Color.Black.copy(alpha = 0.18f)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (!artLoaded && !canvasRendered && !videoRendered) {
                Icon(
                    imageVector = BitChordIcons.MusicNote,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxSize(0.36f),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (bleed) {
                            Modifier.landscapeEdgeDissolve(
                                fadeEndLeft = fadeEndLeft,
                                // Only dissolve at rest so the miniature flying to the
                                // square mini-player cover stays crisp and opaque.
                                enabled = { shadowFraction() >= 0.99f },
                                layerAlpha = {
                                    if (!hideCanvas && !transitionStillVisible() && canvasRendered) {
                                        1f - canvasCover
                                    } else {
                                        1f
                                    }
                                },
                            )
                        } else {
                            Modifier
                        },
                    ),
            ) {
                val swipeOffset = if (!videoRendered) coverOffsetFraction?.invoke() ?: 0f else 0f
                if (kotlin.math.abs(swipeOffset) > 0.001f) {
                    if (prevKey != null) {
                        key(prevKey) {
                            LayoutArtwork(
                                prevCover,
                                Modifier.fillMaxSize().graphicsLayer {
                                    translationX = (-1f + swipeOffset) * size.width
                                },
                            )
                        }
                    }
                    if (nextKey != null) {
                        key(nextKey) {
                            LayoutArtwork(
                                nextCover,
                                Modifier.fillMaxSize().graphicsLayer {
                                    translationX = (1f + swipeOffset) * size.width
                                },
                            )
                        }
                    }
                }
                AutoMixPlayerCover(
                    art = art,
                    frames = effectiveAutoMixFrames.baseUnderCanvas(effectiveCanvasPair),
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val o = if (!videoRendered) coverOffsetFraction?.invoke() ?: 0f else 0f
                            translationX = o * size.width
                        }
                        .drawWithContent {
                            if (!videoRendered && (artLoaded || !canvasRendered)) drawContent()
                            if (!videoRendered && !hideCanvas && canvas?.source == CanvasSource.APPLE && transitionStillVisible()) {
                                transitionStill()?.let { drawCropped(it, if (artLoaded) transitionAlpha() else 1f) }
                            }
                        },
                )
            }
            CanvasPresentationHost(canvas, effectiveCanvasPair?.incomingClip) { clip, standby ->
                CanvasArtworkPlayer(
                    canvas = clip,
                    isPlaying = isPlaying,
                    pausedForTransition = pausedForTransition || (standby && effectiveCanvasPair?.started != true) ||
                        (!standby && freezeCanvas),
                    presentationAlpha = {
                        if (standby) 1f
                        else if (hideCanvas) hiddenCanvasAlpha()
                        else if (clip.source != CanvasSource.APPLE) 1f
                        else if (transitionStillVisible()) 0f
                        else if (artLoaded) transitionAlpha() else 1f
                    },
                    onCoverChanged = { if (!standby) canvasCover = it },
                    rightFade = if (bleed) LANDSCAPE_FULL_BLEED_RIGHT_FADE else 0f,
                    captureStill = !standby && !hideCanvas && clip.source == CanvasSource.APPLE && captureStill,
                    onStillCaptured = { image, position ->
                        if (!standby && clip.source == CanvasSource.APPLE) onStillCaptured(image, position)
                    },
                    onResumed = { if (!standby && clip.source == CanvasSource.APPLE) onClipResumed() },
                    onRenderedChanged = {
                        if (standby) effectiveCanvasPair?.reportIncoming(it) else {
                            onCanvasRenderedChange(it)
                            effectiveCanvasPair?.reportOutgoing(it)
                        }
                    },
                    revealInstantly = standby,
                    nowPlaying = true,
                    organicReveal = if (standby) effectiveCanvasPair?.standbyReveal(!pausedForTransition) else null,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            val incoming = effectiveAutoMixFrames?.incoming
            if (incoming != null && effectiveCanvasPair?.liveOutgoing == true && !effectiveCanvasPair.liveIncoming) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (bleed) {
                                Modifier.landscapeEdgeDissolve(
                                    fadeEndLeft = fadeEndLeft,
                                    enabled = { shadowFraction() >= 0.99f },
                                )
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    AutoMixIncomingStill(incoming, effectiveCanvasPair::reveal, effectiveCanvasPair.generation)
                }
            }
            video?.invoke(this)
        }
        overlay()
    }
}

/**
 * The landscape player's right column in its main state: where the session
 * came from, the credits, the current line, the scrubber, the transport and
 * the volume bar — the portrait half-player, less the row the left column
 * already has.
 *
 * Centred in the column rather than pinned to its foot: there is no artwork
 * above it here to hand the spare height to.
 */
@Composable
internal fun LandscapeMainPane(
    compact: Boolean,
    /** "Playing from …", or null where Settings hides it. */
    caption: String?,
    onOpenCaption: () -> Unit,
    credits: @Composable () -> Unit,
    /** The one-line lyric over the scrubber; null where synced lyrics are off. */
    lyricStrip: (@Composable () -> Unit)?,
    scrubber: @Composable () -> Unit,
    transport: @Composable () -> Unit,
    /** Null where Settings hides the volume bar. */
    volume: (@Composable () -> Unit)?,
    /** Optional centered stats/automix strip at the bottom of the right pane. */
    nerdStats: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .widthIn(max = PLAYER_MAX_WIDTH)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        credits()
        if (caption != null) {
            Spacer(Modifier.height(2.dp))
            PlaybackOriginCaption(
                text = caption,
                onClick = onOpenCaption,
                textAlign = TextAlign.Start,
                contentPadding = PaddingValues(vertical = 2.dp),
            )
        }
        Spacer(Modifier.height(if (compact) 2.dp else 10.dp))
        lyricStrip?.invoke()
        scrubber()
        Spacer(Modifier.height(if (compact) 0.dp else 8.dp))
        transport()
        if (volume != null) {
            Spacer(Modifier.height(if (compact) 0.dp else 12.dp))
            volume()
        }
        if (nerdStats != null) {
            Spacer(Modifier.height(if (compact) 4.dp else 10.dp))
            nerdStats()
        }
    }
}

/**
 * Title, artist, like and the three-dot menu, for the landscape player.
 *
 * Marquee rather than a plain ellipsis, matching the portrait player: a tablet
 * is wider, not infinitely wide, and a long title truncated on the one surface
 * with room to scroll it would be the odd one out.
 */
@Composable
internal fun LandscapeCredits(
    song: Song,
    infoTransition: SongInfoTransition,
    signedIn: Boolean,
    likeStatus: LikeStatus,
    canLike: Boolean = signedIn || song.localUri != null,
    /** The menu glyph is briefly the undo arrow after a quality upgrade. */
    showRevertCue: Boolean,
    onToggleLike: () -> Unit,
    onOpenMenu: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    /** Null browse id for anyone but the lead credit — see [NowPlayingScreen]. */
    onOpenArtist: (browseId: String?, name: String) -> Unit,
    modifier: Modifier = Modifier,
    /** Blurred behind the star and ⋯ — see [GlassDiscPair]. */
    hazeState: HazeState? = null,
    overlayOpen: () -> Boolean = { false },
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        SlidingSongInfo(
            song = song,
            transition = infoTransition,
            modifier = Modifier.weight(1f).additiveChrome(LocalPlayerChrome.current),
        ) { infoSong ->
            val song = infoSong
            Column {
                var titleOverflowing by remember { mutableStateOf(false) }
                val artistColor = chromeWhite(0.55f)
                MarqueeText(
                    text = song.title,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    onOverflowChange = { titleOverflowing = it },
                    // Before the title, in the artist line's colour.
                    leading = if (song.isExplicit == true) {
                        { ExplicitBadge(artistColor) }
                    } else {
                        null
                    },
                    modifier = Modifier.opensPage(song.albumId, onOpenAlbum),
                )
                Spacer(Modifier.height(2.dp))
                ArtistCreditsMarquee(
                    text = song.artist,
                    credits = remember(song.artist, song.artists, song.artistId) {
                        artistCredits(song.artist, song.artists, song.artistId)
                    },
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.W500),
                    color = artistColor,
                    // A title that's also scrolling gets to go first — starting
                    // together reads as clutter, so the artist waits a beat.
                    startDelayMillis = if (titleOverflowing) MARQUEE_ARTIST_STAGGER_MS else 0L,
                    onOpenArtist = onOpenArtist,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        // Same gate as the portrait player's: no account to like against for a
        // guest — but a local file or a finished download is liked on the
        // device, which needs none.
        GlassDiscPair(hazeState = hazeState, overlayOpen = overlayOpen) {
            if (canLike) {
                val liked = likeStatus == LikeStatus.LIKE
                CircleGlyph(
                    icon = if (liked) BitChordIcons.StarFilled else BitChordIcons.Star,
                    contentDescription = stringResource(
                        if (liked) Res.string.remove_from_liked else Res.string.like,
                    ),
                    onClick = onToggleLike,
                    active = liked,
                    haptic = if (liked) Haptic.ToggleOff else Haptic.ToggleOn,
                )
                Spacer(Modifier.width(8.dp))
            }
            CircleGlyph(
                icon = if (showRevertCue) Icons.AutoMirrored.Rounded.Undo else Icons.Rounded.MoreHoriz,
                contentDescription = stringResource(Res.string.more),
                onClick = onOpenMenu,
                modifier = Modifier.menuAnchor(),
            )
        }
    }
}

/**
 * The landscape player's right column with the lyrics open: the sheet, and
 * under it the romanize / source / translate bar.
 *
 * The bar is where the portrait player's status line and its two floating
 * toggles went. There the line sits over the scrubber and the toggles float
 * over the foot of the words; here there is no scrubber beside the lyrics, and
 * the bar gives all three a place of their own that costs the sheet no lines.
 */
@Composable
internal fun LandscapeLyricsPane(
    hasLyrics: Boolean,
    /** Shown in place of the sheet while there are no lines to draw. */
    placeholder: String,
    status: String,
    onStatusClick: () -> Unit,
    /** Whether lines are being picked, which is what the bar stands in for. */
    picking: Boolean = false,
    /** The pick bar itself, drawn in place of the row below. */
    pickBar: @Composable () -> Unit = {},
    romanizationToggle: @Composable () -> Unit,
    translationToggle: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    panel: @Composable (Modifier) -> Unit,
) {
    Column(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (hasLyrics) {
                panel(Modifier.fillMaxSize())
            } else if (placeholder == LYRICS_LOADING_SENTINEL) {
                AnimatedLyricsDots(
                    color = Color.White.copy(alpha = 0.85f),
                    dotSize = 9.dp,
                    dotGap = 6.dp,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                // Held at a fixed line rather than through
                // [LyricsUnavailableLine]: that fades out after a few seconds,
                // which here would leave the whole column blank for as long as
                // the track keeps playing.
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White.copy(alpha = 0.6f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
        // While a pick is open the row below gives way to the bar: the two
        // toggles in it would redraw the very lines the pick is indexing, and
        // the status line is the one thing the bar's own Cancel and Share sit
        // where.
        if (picking) {
            Box(Modifier.fillMaxWidth()) { pickBar() }
        } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Fixed slots either side whether or not the toggles are drawn, so
            // the status line stays centred as lyrics arrive.
            Box(Modifier.size(34.dp)) { if (hasLyrics) romanizationToggle() }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (hasLyrics || status != LYRICS_LOADING_SENTINEL) {
                    LyricsStatusWithChange(
                        status = status,
                        onStatusClick = onStatusClick,
                    )
                }
            }
            Box(Modifier.size(34.dp)) { if (hasLyrics) translationToggle() }
        }
        }
    }
}
