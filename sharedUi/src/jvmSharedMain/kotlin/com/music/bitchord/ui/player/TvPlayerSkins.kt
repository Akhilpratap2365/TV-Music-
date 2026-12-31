package com.music.bitchord.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import coil3.compose.LocalPlatformContext
import coil3.request.crossfade
import com.music.bitchord.data.canvas.CanvasArtwork
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.data.settings.SpeakerAppearance
import com.music.bitchord.data.settings.TapeDeckAppearance
import com.music.bitchord.data.settings.VinylAppearance
import com.music.bitchord.playback.PlaybackPosition
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.rememberIsForeground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.exp

/**
 * Spinning vinyl turntable stage for Android TV landscape Now Playing.
 * Supports both Full Disc ([fullDisc] = true) and Cropped ([fullDisc] = false) framing,
 * with scrub/focus disabled so TV D-pad controls stay on the native TV transport.
 */
@Composable
fun TvVinylTurntableStage(
    artworkUrl: String?,
    trackKey: String,
    albumKey: String,
    style: VinylAppearance,
    palette: Color,
    isPlaying: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    scrubTargetMs: Long?,
    fullDisc: Boolean,
    reduceMotion: Boolean,
    reduceBlur: Boolean,
    modifier: Modifier = Modifier,
) {
    val platformContext = LocalPlatformContext.current
    val coverModel = remember(platformContext, artworkUrl) {
        val sized = artworkUrl?.artworkAt(512)
        if (sized != null) {
            playerCoverRequest(platformContext, sized, 512).crossfade(320).build()
        } else {
            null
        }
    }
    var tonearmSeated by remember(trackKey) { mutableStateOf(true) }
    val frame = remember { mutableLongStateOf(0L) }
    val foreground = rememberIsForeground()
    LaunchedEffect(isPlaying, foreground, reduceMotion, durationMs) {
        if (isPlaying && foreground && !reduceMotion && durationMs > 0L) {
            while (true) withFrameNanos { if (it - frame.longValue >= 100_000_000L) frame.longValue = it }
        }
    }
    LaunchedEffect(style, albumKey, palette, artworkUrl != null) {
        withContext(Dispatchers.Default) {
            prebakeVinylWax(style, albumKey, palette, artworkUrl != null)
        }
    }
    val posState = rememberUpdatedState(position)
    val playingState = rememberUpdatedState(isPlaying)
    val durationState = rememberUpdatedState(durationMs)
    val scrubState = rememberUpdatedState(scrubTargetMs)
    val shown: () -> Float = remember {
        {
            val dur = durationState.value
            if (dur <= 0L) {
                0f
            } else {
                val ms = scrubState.value ?: carriedPlaybackMs(posState.value, playingState.value, frame.longValue, dur)
                (ms.toFloat() / dur).coerceIn(0f, 1f)
            }
        }
    }

    Box(modifier.graphicsLayer {}) {
        VinylDisc(
            artwork = coverModel,
            trackKey = trackKey,
            albumKey = albumKey,
            style = style,
            palette = palette,
            spin = isPlaying && tonearmSeated && !reduceMotion,
            shown = shown,
            seeking = { false },
            coastOnPause = !reduceMotion,
            landscape = true,
            wholeDisc = fullDisc,
            modifier = Modifier.fillMaxSize(),
        )
        VinylTonearm(
            shown = shown,
            onScrub = null,
            onFinish = {},
            onCancel = {},
            onSeeking = {},
            reduced = reduceMotion,
            blurReduced = reduceBlur,
            moving = { 0f },
            durationMs = durationMs,
            trackKey = trackKey,
            isPlaying = isPlaying,
            landscape = true,
            wholeDisc = fullDisc,
            recordLanded = true,
            onNeedleSeated = { tonearmSeated = it },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * Reel-to-reel Tape Deck stage for Android TV landscape Now Playing.
 * Supports Whole (Staggered or Level) and Cropped framings, metallic finishes,
 * album cover modes, and tape colors, while keeping scrubbing on the native TV transport.
 */
@Composable
fun TvTapeDeckStage(
    song: Song,
    artworkUrl: String?,
    style: TapeDeckAppearance,
    palette: Color,
    isPlaying: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    scrubTargetMs: Long?,
    wholeReels: Boolean,
    reelsLevel: Boolean,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    trackKey: String = song.swipeIdentity,
) {
    val platformContext = LocalPlatformContext.current
    val coverModel = remember(platformContext, artworkUrl) {
        val sized = artworkUrl?.artworkAt(512)
        if (sized != null) {
            playerCoverRequest(platformContext, sized, 512).crossfade(320).build()
        } else {
            null
        }
    }
    val frame = remember { mutableLongStateOf(0L) }
    val foreground = rememberIsForeground()
    var readyForReload by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        readyForReload = true
    }
    LaunchedEffect(isPlaying, foreground, reduceMotion, durationMs) {
        if (isPlaying && foreground && !reduceMotion && durationMs > 0L) {
            while (true) withFrameNanos { if (it - frame.longValue >= 100_000_000L) frame.longValue = it }
        }
    }
    val posState = rememberUpdatedState(position)
    val playingState = rememberUpdatedState(isPlaying)
    val durationState = rememberUpdatedState(durationMs)
    val scrubState = rememberUpdatedState(scrubTargetMs)
    val shown: () -> Float = remember {
        {
            val dur = durationState.value
            if (dur <= 0L) {
                0f
            } else {
                val ms = scrubState.value ?: carriedPlaybackMs(posState.value, playingState.value, frame.longValue, dur)
                (ms.toFloat() / dur).coerceIn(0f, 1f)
            }
        }
    }

    TapeDeck(
        song = song,
        artwork = coverModel,
        trackKey = trackKey,
        palette = palette,
        spin = isPlaying && !reduceMotion,
        shown = shown,
        seeking = { false },
        modifier = modifier.graphicsLayer {}.clipLandscapeReels(),
        labelPlacement = null,
        coastOnPause = !reduceMotion,
        coverAlpha = { 1f },
        mountTopInset = 0,
        maxDiscBottom = null,
        landscape = true,
        dropElevation = { if (readyForReload) 1f else 0f },
        wholeTape = wholeReels,
        current = true,
        appearance = style,
        wholeOverride = wholeReels,
        levelOverride = reelsLevel,
        activeDeckOverride = true,
    )
}

/**
 * Speaker stage for Android TV landscape Now Playing: the cover on the screen of a speaker whose cone moves with the
 * music, with the song's progress round its frame. Scrubbing stays on the native TV transport.
 */
@Composable
fun TvSpeakerStage(
    song: Song,
    artworkUrl: String?,
    style: SpeakerAppearance,
    palette: Color,
    isPlaying: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    scrubTargetMs: Long?,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val platformContext = LocalPlatformContext.current
    val coverModel = remember(platformContext, artworkUrl) {
        val sized = artworkUrl?.artworkAt(512)
        if (sized != null) {
            playerCoverRequest(platformContext, sized, 512).crossfade(320).build()
        } else {
            null
        }
    }
    val frame = remember { mutableLongStateOf(0L) }
    val foreground = rememberIsForeground()
    // Opening the player shows the speaker as it is; only a song change after that switches its screen off and on.
    var readyForSwap by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        readyForSwap = true
    }
    LaunchedEffect(isPlaying, foreground, reduceMotion, durationMs) {
        if (isPlaying && foreground && !reduceMotion && durationMs > 0L) {
            // The arc creeps along by a few pixels a second; the cone keeps its own, faster clock.
            while (true) withFrameNanos { if (it - frame.longValue >= 100_000_000L) frame.longValue = it }
        }
    }
    val posState = rememberUpdatedState(position)
    val playingState = rememberUpdatedState(isPlaying)
    val durationState = rememberUpdatedState(durationMs)
    val scrubState = rememberUpdatedState(scrubTargetMs)
    val shown: () -> Float = remember {
        {
            val dur = durationState.value
            if (dur <= 0L) {
                0f
            } else {
                val ms = scrubState.value ?: carriedPlaybackMs(posState.value, playingState.value, frame.longValue, dur)
                (ms.toFloat() / dur).coerceIn(0f, 1f)
            }
        }
    }

    CompositionLocalProvider(LocalPlayerAccent provides palette) {
        Box(modifier.graphicsLayer {}) {
            SpeakerDriver(
                artwork = coverModel,
                trackKey = song.swipeIdentity,
                palette = palette,
                spin = isPlaying,
                modifier = Modifier.fillMaxSize(),
                labelPlacement = null,
                coverAlpha = { 1f },
                mountTopInset = 0,
                maxDiscBottom = null,
                landscape = true,
                dropElevation = { if (readyForSwap) 1f else 0f },
                whole = false,
                current = true,
                appearance = style,
            )
            SpeakerScrubber(
                shown = shown,
                onScrub = null,
                onFinish = {},
                onCancel = {},
                onSeeking = {},
                reduced = reduceMotion,
                modifier = Modifier.fillMaxSize(),
                durationMs = durationMs,
                mountTopInset = 0,
                maxDiscBottom = null,
                landscape = true,
                recordLanded = true,
                onNeedleSeated = {},
                whole = false,
                appearance = style,
            )
        }
    }
}

/**
 * The accent for TV's Speaker layout. [resolved] is the current song's own accent, or null while its cover is still
 * being read. The old song's stays until the speaker's screen comes back on, so the speaker, the background and the
 * lyrics change colour with the cover.
 */
@Composable
fun rememberTvSpeakerAccent(song: Song, resolved: Color?, unavailable: Boolean, fallback: Color): Color {
    val last = remember { arrayOfNulls<Color>(1) }
    val target = resolved ?: if (unavailable) fallback else last[0] ?: fallback
    if (resolved != null || unavailable) last[0] = target
    return speakerColorHold.tone(target, song.swipeIdentity)
}

/**
 * Curved-edge Poster artwork panel for Android TV landscape Now Playing,
 * with optional Motion Artwork / Spotify Canvas clipped natively inside Poster's curved mask,
 * live rim progress arc, and audio-reactive rim visualizer.
 */
@Composable
fun TvPosterArtworkPanel(
    artworkUrl: String?,
    trackKey: String,
    posterCanvas: CanvasArtwork?,
    accent: Color,
    isPlaying: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    scrubTargetMs: Long?,
    visualizerEnabled: Boolean,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val platformContext = LocalPlatformContext.current
    val coverModel = remember(platformContext, artworkUrl) {
        val sized = artworkUrl?.artworkAt(512)
        if (sized != null) {
            playerCoverRequest(platformContext, sized, 512).crossfade(320).build()
        } else {
            null
        }
    }
    val foreground = rememberIsForeground()
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(isPlaying, foreground, reduceMotion, durationMs) {
        if (isPlaying && foreground && !reduceMotion && durationMs > 0L) {
            while (true) withFrameNanos { if (it - frame.longValue >= 100_000_000L) frame.longValue = it }
        }
    }

    val visualizerActive = foreground && visualizerEnabled && !reduceMotion
    val visualizerLevels = remember { FloatArray(24) }
    val visualizerRaw = remember { FloatArray(24) }
    val visualizerTick = remember { mutableLongStateOf(0L) }
    val captureVisualizer = visualizerActive && isPlaying
    if (captureVisualizer) {
        DisposableEffect(Unit) {
            PlayerPlatform.host.setVisualizerActive(true)
            onDispose { PlayerPlatform.host.setVisualizerActive(false) }
        }
    }
    LaunchedEffect(visualizerActive, isPlaying) {
        if (!visualizerActive) {
            visualizerLevels.fill(0f)
            visualizerTick.longValue++
            return@LaunchedEffect
        }
        var lastNs = 0L
        val minStepNs = 33_000_000L
        while (true) {
            val now = withFrameNanos { it }
            if (lastNs != 0L && now - lastNs < minStepNs) continue
            val dt = if (lastNs == 0L) 0.016f else ((now - lastNs) / 1e9f).coerceIn(0.001f, 0.08f)
            lastNs = now
            val heard = isPlaying && PlayerPlatform.host.readVisualizerSpectrum(visualizerRaw)
            var maxLevel = 0f
            val attack = 1f - exp(-dt * 28f)
            val decay = 1f - exp(-dt * 11f)
            for (i in visualizerLevels.indices) {
                val target = if (heard) visualizerRaw[i] else 0f
                val cur = visualizerLevels[i]
                val next = cur + (target - cur) * if (target > cur) attack else decay
                visualizerLevels[i] = if (next < 0.003f) 0f else next
                if (visualizerLevels[i] > maxLevel) maxLevel = visualizerLevels[i]
            }
            visualizerTick.longValue = now
            if (!isPlaying && maxLevel == 0f) break
        }
    }

    val posState = rememberUpdatedState(position)
    val playingState = rememberUpdatedState(isPlaying)
    val durationState = rememberUpdatedState(durationMs)
    val scrubState = rememberUpdatedState(scrubTargetMs)
    val shown: () -> Float = remember {
        {
            val dur = durationState.value
            if (dur <= 0L) {
                0f
            } else {
                val ms = scrubState.value ?: carriedPlaybackMs(posState.value, playingState.value, frame.longValue, dur)
                (ms.toFloat() / dur).coerceIn(0f, 1f)
            }
        }
    }

    CompositionLocalProvider(LocalPlayerAccent provides accent) {
        PosterArtworkSideways(
            shown = shown,
            modifier = modifier.graphicsLayer {},
            leftBleed = 0,
            onScrub = null,
            durationMs = durationMs,
            reduced = reduceMotion,
            trackKey = trackKey,
            isPlaying = isPlaying,
            visualizer = visualizerActive,
            visualizerLevels = { visualizerLevels },
            visualizerTick = { visualizerTick.longValue },
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val bottomScrim = Brush.verticalGradient(
                            0.58f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.52f),
                        )
                        onDrawWithContent {
                            drawContent()
                            drawRect(brush = bottomScrim)
                        }
                    },
            ) {
                LayoutArtwork(coverModel, Modifier.fillMaxSize(), trackId = trackKey)
                if (posterCanvas != null && !reduceMotion) {
                    key(posterCanvas.url) {
                        CanvasArtworkPlayer(
                            canvas = posterCanvas,
                            isPlaying = isPlaying,
                            contentMode = CanvasContentMode.CROP,
                            nowPlaying = true,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

/** Public TV handle over [rememberLyricsTranslation] so TV shares mobile's translation/romanization/swap engine. */
class TvLyricsTranslationState(
    val primaryLines: List<LyricLine>,
    val subLines: List<LyricLine>?,
    val showingTranslation: Boolean,
    val showingRomanization: Boolean,
    val toggleTranslation: () -> Unit,
    val toggleRomanization: () -> Unit,
)

@Composable
fun rememberTvLyricsTranslation(
    trackId: String,
    lyrics: List<LyricLine>?,
    lyricsUnavailable: Boolean,
): TvLyricsTranslationState {
    val haptics = rememberHaptics()
    val ui = rememberLyricsTranslation(
        trackId = trackId,
        lyrics = lyrics,
        lyricsSource = null,
        lyricsUnavailable = lyricsUnavailable,
        loadingText = "",
        haptics = haptics,
    )
    return TvLyricsTranslationState(
        primaryLines = ui.primaryLines,
        subLines = ui.subLines,
        showingTranslation = ui.showingTranslation,
        showingRomanization = ui.showingRomanization,
        toggleTranslation = ui.toggleTranslation,
        toggleRomanization = ui.toggleRomanization,
    )
}

/**
 * Interactive expressive Poster lyrics pane for Android TV (usable on Default, Vinyl, and Poster skins).
 * Non-clickable so TV D-pad focus stays on the native TV stage/transport.
 */
@Composable
fun TvPosterInteractiveLyricsPanel(
    lines: List<LyricLine>,
    title: String,
    trackKey: String,
    position: PlaybackPosition,
    isPlaying: Boolean,
    accent: Color,
    subLines: List<LyricLine>? = null,
    subAlpha: Float = 0.56f,
    modifier: Modifier = Modifier,
) {
    val playhead = rememberLyricPlayhead(position, trackKey)
    CompositionLocalProvider(LocalPlayerAccent provides accent) {
        Box(modifier.graphicsLayer {}) {
            PosterLyricSpotlight(
                lines = lines,
                title = title,
                trackKey = trackKey,
                playhead = playhead,
                isPlaying = isPlaying,
                onOpenLyrics = {},
                subLines = subLines,
                subAlpha = subAlpha,
                landscape = true,
                clickable = false,
                tvOptimized = true,
            )
        }
    }
}

private fun carriedPlaybackMs(
    position: PlaybackPosition,
    isPlaying: Boolean,
    frameNanos: Long,
    durationMs: Long,
): Long {
    val read = position.positionMs
    if (!isPlaying || !position.advancing || position.sampledAtNanos == 0L || frameNanos == 0L) return read
    val carried = (frameNanos - position.sampledAtNanos) / 1_000_000L
    return (read + carried.coerceIn(0L, 1_500L)).coerceAtMost(durationMs.coerceAtLeast(read))
}
