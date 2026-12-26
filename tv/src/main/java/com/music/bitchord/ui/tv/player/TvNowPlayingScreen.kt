package com.music.bitchord.ui.tv.player

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.lyrics.lyricsArtist
import com.music.bitchord.data.model.AutoplayMode
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.TrackMutationTarget
import com.music.bitchord.data.model.resolveMutationTarget
import com.music.bitchord.data.settings.AppMode
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.data.settings.TvLyricsMode
import com.music.bitchord.data.settings.TvSettings
import com.music.bitchord.data.settings.effectiveTvLyricsMode
import com.music.bitchord.data.settings.tvPlayerLayoutSummary
import com.music.bitchord.data.settings.tvSpeakerAppearance
import com.music.bitchord.data.settings.tvTapeDeckAppearance
import com.music.bitchord.data.settings.tvVinylAppearance
import com.music.bitchord.playback.PlayerState
import com.music.bitchord.playback.refreshAutoplayMode
import com.music.bitchord.playback.toggleAutoplay
import com.music.bitchord.playback.toggleShuffle
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.player.rememberTvLyricsTranslation
import com.music.bitchord.ui.player.rememberTvSpeakerAccent
import com.music.bitchord.ui.theme.rememberArtworkPlayerAnalysis
import com.music.bitchord.ui.tv.dialogs.TvPlayerLayoutDialog
import com.music.bitchord.ui.tv.dialogs.TvSongActionMenuDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut

/** The accent for a song whose cover gives none. */
private val DefaultAccent = Color(0xFF8E95A5)

/** How long the transport stays up after the last key press. */
private const val ControlsTimeoutMs = 5_000L

/** Single D-pad click on the scrubber (±10 seconds). */
private const val ScrubStepMs = 10_000L

/** Continuous hold-scrub step (±5 seconds every 130 ms after 320 ms hold). */
private const val HoldScrubInitialDelayMs = 320L
private const val HoldScrubIntervalMs = 130L
private const val HoldScrubStepMs = 5_000L

/** How long the scrubber waits for more clicks before committing the seek. */
private const val ScrubCommitDelayMs = 600L

private enum class PlayerSheet { Menu, Layout }

/**
 * Now Playing for TV Music+ across all 5 layouts (Default, Vinyl, Poster, Tape Deck, Speaker).
 * Supports both Horizontal (Left/Right ±10s + hold) and Vertical Down-to-Up (Up/Down ±10s + hold)
 * seek bars with full synced & interactive lyrics animations.
 */
@Composable
fun TvNowPlayingScreen(
    viewModel: MainViewModel,
    mediaController: MediaController?,
    playerState: PlayerState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val song = playerState.song
    if (song == null) {
        BackHandler(onBack = onBack)
        TvNothingPlaying(onBrowse = onBack, modifier = modifier)
        return
    }

    val scope = rememberCoroutineScope()
    val isPlaying = playerState.isPlaying

    // Keep the TV awake (no screensaver) while a song plays on this screen.
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(isPlaying) {
        view.keepScreenOn = isPlaying
        onDispose { view.keepScreenOn = false }
    }
    val position = playerState.position
    val durationMs = playerState.durationMs

    val lyrics by viewModel.lyrics.collectAsState()
    val lyricsChecked by viewModel.lyricsChecked.collectAsState()
    val likeStatuses by viewModel.likeStatuses.collectAsState()
    val offlineLiked by OfflinePlaylists.liked.collectAsState()
    val signedIn by viewModel.signedIn.collectAsState()
    val appMode by AppSettings.appMode.collectAsState()
    val likeTarget = song.resolveMutationTarget(signedIn = signedIn, localOnlyMode = appMode == AppMode.LOCAL_ONLY)
    val isLiked = when (likeTarget) {
        TrackMutationTarget.OFFLINE -> OfflinePlaylists.likeKey(song)?.let { it in offlineLiked } == true
        TrackMutationTarget.YOUTUBE -> likeStatuses[song.videoId] == LikeStatus.LIKE
        TrackMutationTarget.NONE -> false
    }
    val toggleLike: () -> Unit = {
        when (likeTarget) {
            TrackMutationTarget.OFFLINE -> OfflinePlaylists.toggleLike(song)
            TrackMutationTarget.YOUTUBE -> viewModel.toggleLike(song.videoId, song)
            TrackMutationTarget.NONE -> Unit
        }
    }
    val shuffle by com.music.bitchord.playback.QueueShuffle.enabled.collectAsState()
    val autoplay by AppSettings.autoplay.collectAsState()
    val autoplayMode by AppSettings.autoplayMode.collectAsState()
    val playerStyle by TvSettings.tvPlayerStyle.collectAsState()
    val playerLayout by TvSettings.tvPlayerLayout.collectAsState()
    val playerLayoutRandom by TvSettings.tvPlayerLayoutRandom.collectAsState()
    var activeRandomLayout by remember { mutableStateOf(NowPlayingLayout.entries.random()) }
    LaunchedEffect(song.videoId, playerLayoutRandom) {
        if (playerLayoutRandom) {
            val candidates = NowPlayingLayout.entries.filter { it != activeRandomLayout }
            activeRandomLayout = candidates.random()
        }
    }
    val activeLayout = if (playerLayoutRandom) activeRandomLayout else playerLayout
    val explicitLyricsMode by TvSettings.tvLyricsMode.collectAsState()
    val vinylFullDisc by TvSettings.tvVinylFullDisc.collectAsState()
    val vinylColorMode by TvSettings.tvVinylColorMode.collectAsState()
    val vinylFinish by TvSettings.tvVinylFinish.collectAsState()
    val posterVisualizer by TvSettings.tvPosterVisualizer.collectAsState()
    val posterAnimatedArtwork by TvSettings.tvPosterAnimatedArtwork.collectAsState()
    val tapeDeckWholeReels by TvSettings.tvTapeDeckWholeReels.collectAsState()
    val tapeDeckReelsLevel by TvSettings.tvTapeDeckReelsLevel.collectAsState()
    val tapeDeckReelFinish by TvSettings.tvTapeDeckReelFinish.collectAsState()
    val tapeDeckColorMode by TvSettings.tvTapeDeckColorMode.collectAsState()
    val tapeDeckTapeColor by TvSettings.tvTapeDeckTapeColor.collectAsState()
    val tapeDeckReelCover by TvSettings.tvTapeDeckReelCover.collectAsState()
    val speakerFull by TvSettings.tvSpeakerFull.collectAsState()
    val speakerConeFinish by TvSettings.tvSpeakerConeFinish.collectAsState()
    val speakerColorMode by TvSettings.tvSpeakerColorMode.collectAsState()
    val speakerMoveWithMusic by TvSettings.tvSpeakerMoveWithMusic.collectAsState()
    val reduceMotion by AppSettings.reduceAnimation.collectAsState()
    val reduceBlur by AppSettings.reduceDynamicBlur.collectAsState()
    val interactiveLyrics = effectiveTvLyricsMode(activeLayout, explicitLyricsMode) == TvLyricsMode.INTERACTIVE
    val artworkAnalysis = rememberArtworkPlayerAnalysis(song.thumbnailUrl, 256)
    val rawAccent = if (activeLayout == NowPlayingLayout.SPEAKER) {
        rememberTvSpeakerAccent(song, artworkAnalysis.accent, artworkAnalysis.unavailable, DefaultAccent)
    } else {
        artworkAnalysis.accent ?: DefaultAccent
    }
    val accent by animateColorAsState(
        targetValue = rawAccent,
        animationSpec = tween(480, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
        label = "tvPlayerAccent",
    )

    LaunchedEffect(song.videoId, durationMs) {
        viewModel.loadLyrics(
            videoId = song.videoId,
            title = song.title,
            artist = song.lyricsArtist(),
            durationMs = durationMs.coerceAtLeast(0L),
            album = song.albumName,
            localUri = null,
        )
    }

    var lyricsHidden by rememberSaveable { mutableStateOf(false) }
    val hasLyrics = !lyrics.isNullOrEmpty()
    val showLyrics = hasLyrics && !lyricsHidden
    val lyricsTranslation = rememberTvLyricsTranslation(
        trackId = song.videoId,
        lyrics = lyrics,
        lyricsUnavailable = lyricsChecked && lyrics.isNullOrEmpty(),
    )
    val lyricsSubAlpha = if (lyricsTranslation.showingRomanization) 0.74f else 0.56f

    var controlsVisible by remember { mutableStateOf(true) }
    var upNextOpen by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<PlayerSheet?>(null) }
    var lastInput by remember { mutableLongStateOf(0L) }
    var flash by remember { mutableStateOf<TvFlash?>(null) }
    var flashTick by remember { mutableIntStateOf(0) }
    // A scrub in progress: where the playhead will go once the presses/hold stop.
    var scrubTarget by remember { mutableStateOf<Long?>(null) }
    var scrubJob by remember { mutableStateOf<Job?>(null) }
    var holdScrubJob by remember { mutableStateOf<Job?>(null) }
    var holdScrubRan by remember { mutableStateOf(false) }

    // Cancel any active scrub coroutines cleanly if the screen is disposed.
    DisposableEffect(Unit) {
        onDispose {
            holdScrubJob?.cancel()
            scrubJob?.cancel()
        }
    }

    val stageFocus = remember { FocusRequester() }
    val scrubberFocus = remember { FocusRequester() }
    val upNextFocus = remember { FocusRequester() }

    val togglePlay: () -> Unit = {
        mediaController?.let { if (it.isPlaying) it.pause() else it.play() }
    }
    val showFlash: (TvFlash) -> Unit = {
        flash = it
        flashTick++
    }
    val skipNext: () -> Unit = {
        mediaController?.seekToNextMediaItem()
        if (!controlsVisible) showFlash(TvFlash.Next)
    }
    val skipPrevious: () -> Unit = {
        mediaController?.seekToPrevious()
        if (!controlsVisible) showFlash(TvFlash.Previous)
    }
    val commitScrub: () -> Unit = {
        holdScrubJob?.cancel()
        holdScrubJob = null
        holdScrubRan = false
        scrubJob?.cancel()
        scrubTarget?.let { mediaController?.seekTo(it) }
        scrubTarget = null
    }
    val scrubBy: (Long) -> Unit = { delta ->
        val maxMs = durationMs.coerceAtLeast(0L)
        val from = scrubTarget ?: position.positionMs
        scrubTarget = (from + delta).coerceIn(0L, maxMs)
        scrubJob?.cancel()
        scrubJob = scope.launch {
            delay(ScrubCommitDelayMs)
            commitScrub()
        }
    }
    // Single click skips ±10s; holding continuously scrubs smoothly until released or track edge is reached.
    val startHoldScrub: (Int) -> Unit = { direction ->
        val sign = if (direction >= 0) 1L else -1L
        lastInput = System.nanoTime()
        holdScrubJob?.cancel()
        holdScrubRan = false
        scrubBy(sign * ScrubStepMs)
        holdScrubJob = scope.launch {
            delay(HoldScrubInitialDelayMs)
            holdScrubRan = true
            while (isActive) {
                val maxMs = durationMs.coerceAtLeast(0L)
                val current = scrubTarget ?: position.positionMs
                val next = (current + sign * HoldScrubStepMs).coerceIn(0L, maxMs)
                scrubTarget = next
                lastInput = System.nanoTime()
                scrubJob?.cancel()
                if (next == current) break
                delay(HoldScrubIntervalMs)
            }
        }
    }
    val stopHoldScrub: () -> Unit = {
        val wasHolding = holdScrubRan
        holdScrubJob?.cancel()
        holdScrubJob = null
        holdScrubRan = false
        if (wasHolding && scrubTarget != null) {
            commitScrub()
        }
    }

    val revealControls: () -> Unit = { controlsVisible = true }
    val hideControls: () -> Unit = {
        upNextOpen = false
        controlsVisible = false
    }

    // The transport steps away after a few idle seconds — never while Up Next
    // or a sheet is open, a scrub is pending, or the music is paused.
    LaunchedEffect(controlsVisible, lastInput, upNextOpen, sheet, isPlaying, scrubTarget) {
        if (controlsVisible && !upNextOpen && sheet == null && isPlaying && scrubTarget == null) {
            delay(ControlsTimeoutMs)
            hideControls()
        }
    }
    // Focus follows what's on screen: the scrubber when the transport rises,
    // the stage (which takes the remote's presses) when it goes.
    LaunchedEffect(controlsVisible) {
        delay(60)
        runCatching { if (controlsVisible) scrubberFocus.requestFocus() else stageFocus.requestFocus() }
    }
    LaunchedEffect(upNextOpen) {
        if (upNextOpen) {
            delay(60)
            runCatching { upNextFocus.requestFocus() }
        } else if (controlsVisible) {
            runCatching { scrubberFocus.requestFocus() }
        }
    }

    BackHandler(enabled = sheet == null) {
        when {
            upNextOpen -> upNextOpen = false
            controlsVisible -> hideControls()
            else -> onBack()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                val code = event.nativeKeyEvent.keyCode
                if (event.type == KeyEventType.KeyUp) {
                    if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                        stopHoldScrub()
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                lastInput = System.nanoTime()
                when (code) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> {
                        togglePlay()
                        if (!controlsVisible) showFlash(if (isPlaying) TvFlash.Pause else TvFlash.Play)
                        true
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY -> { mediaController?.play(); true }
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> { mediaController?.pause(); true }
                    KeyEvent.KEYCODE_MEDIA_NEXT -> { skipNext(); true }
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { skipPrevious(); true }
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        revealControls()
                        if (event.nativeKeyEvent.repeatCount == 0) startHoldScrub(+1)
                        true
                    }
                    KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        revealControls()
                        if (event.nativeKeyEvent.repeatCount == 0) startHoldScrub(-1)
                        true
                    }
                    else -> false
                }
            },
    ) {
        TvPlayerBackground(
            artworkUrl = song.thumbnailUrl,
            style = playerStyle,
            layout = activeLayout,
            accent = accent,
        )

        // The stage: takes the remote while the transport is down.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(stageFocus)
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown || controlsVisible) return@onKeyEvent false
                    when (event.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { revealControls(); true }
                        KeyEvent.KEYCODE_DPAD_LEFT -> { skipPrevious(); true }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> { skipNext(); true }
                        else -> false
                    }
                }
                .focusable(),
        )

        val dimState = animateFloatAsState(if (upNextOpen) 0.12f else 1f, tween(260), label = "stageDim")
        AnimatedContent(
            targetState = activeLayout,
            transitionSpec = {
                val fluid = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
                (fadeIn(tween(380, easing = fluid)) +
                    scaleIn(initialScale = 0.98f, animationSpec = tween(380, easing = fluid)))
                    .togetherWith(
                        fadeOut(tween(200, easing = fluid)) +
                            scaleOut(targetScale = 1.012f, animationSpec = tween(200, easing = fluid)),
                    )
            },
            label = "tvNowPlayingStageTransition",
        ) { stageLayout ->
        when (stageLayout) {
            NowPlayingLayout.DEFAULT -> TvNowPlayingStage(
                song = song,
                isPlaying = isPlaying,
                position = position,
                lyrics = lyricsTranslation.primaryLines,
                subLines = lyricsTranslation.subLines,
                subAlpha = lyricsSubAlpha,
                showLyrics = showLyrics,
                lyricsLoading = !lyricsChecked && lyrics == null && !lyricsHidden,
                interactiveLyrics = interactiveLyrics,
                accent = accent,
                controlsVisible = controlsVisible,
                onSeek = { mediaController?.seekTo(it) },
                modifier = Modifier.graphicsLayer { alpha = dimState.value },
            )
            NowPlayingLayout.VINYL -> TvVinylNowPlayingStage(
                song = song,
                isPlaying = isPlaying,
                position = position,
                durationMs = durationMs,
                scrubTargetMs = scrubTarget,
                lyrics = lyricsTranslation.primaryLines,
                subLines = lyricsTranslation.subLines,
                subAlpha = lyricsSubAlpha,
                showLyrics = showLyrics,
                lyricsLoading = !lyricsChecked && lyrics == null && !lyricsHidden,
                interactiveLyrics = interactiveLyrics,
                fullDisc = vinylFullDisc,
                vinylAppearance = tvVinylAppearance(vinylColorMode, vinylFinish),
                accent = accent,
                reduceMotion = reduceMotion,
                reduceBlur = reduceBlur,
                controlsVisible = controlsVisible,
                onSeek = { mediaController?.seekTo(it) },
                modifier = Modifier.graphicsLayer { alpha = dimState.value },
            )
            NowPlayingLayout.POSTER -> TvPosterNowPlayingStage(
                song = song,
                isPlaying = isPlaying,
                position = position,
                durationMs = durationMs,
                scrubTargetMs = scrubTarget,
                lyrics = lyricsTranslation.primaryLines,
                subLines = lyricsTranslation.subLines,
                subAlpha = lyricsSubAlpha,
                showLyrics = showLyrics,
                lyricsHidden = lyricsHidden,
                lyricsLoading = !lyricsChecked && lyrics == null && !lyricsHidden,
                interactiveLyrics = interactiveLyrics,
                visualizerEnabled = posterVisualizer,
                posterAnimatedArtwork = posterAnimatedArtwork,
                accent = accent,
                reduceMotion = reduceMotion,
                controlsVisible = controlsVisible,
                onSeek = { mediaController?.seekTo(it) },
                modifier = Modifier.graphicsLayer { alpha = dimState.value },
            )
            NowPlayingLayout.TAPE_DECK -> TvTapeDeckNowPlayingStage(
                song = song,
                isPlaying = isPlaying,
                position = position,
                durationMs = durationMs,
                scrubTargetMs = scrubTarget,
                lyrics = lyricsTranslation.primaryLines,
                subLines = lyricsTranslation.subLines,
                subAlpha = lyricsSubAlpha,
                showLyrics = showLyrics,
                lyricsLoading = !lyricsChecked && lyrics == null && !lyricsHidden,
                interactiveLyrics = interactiveLyrics,
                wholeReels = tapeDeckWholeReels,
                reelsLevel = tapeDeckReelsLevel,
                tapeDeckAppearance = tvTapeDeckAppearance(
                    finish = tapeDeckReelFinish,
                    colorMode = tapeDeckColorMode,
                    tape = tapeDeckTapeColor,
                    cover = tapeDeckReelCover,
                ),
                accent = accent,
                reduceMotion = reduceMotion,
                controlsVisible = controlsVisible,
                onSeek = { mediaController?.seekTo(it) },
                modifier = Modifier.graphicsLayer { alpha = dimState.value },
            )
            NowPlayingLayout.SPEAKER -> TvSpeakerNowPlayingStage(
                song = song,
                isPlaying = isPlaying,
                position = position,
                durationMs = durationMs,
                scrubTargetMs = scrubTarget,
                lyrics = lyricsTranslation.primaryLines,
                subLines = lyricsTranslation.subLines,
                subAlpha = lyricsSubAlpha,
                showLyrics = showLyrics,
                lyricsLoading = !lyricsChecked && lyrics == null && !lyricsHidden,
                interactiveLyrics = interactiveLyrics,
                speakerAppearance = tvSpeakerAppearance(
                    finish = speakerConeFinish,
                    colorMode = speakerColorMode,
                    fullSpeaker = speakerFull,
                    moveWithMusic = speakerMoveWithMusic,
                ),
                accent = accent,
                reduceMotion = reduceMotion,
                controlsVisible = controlsVisible,
                onSeek = { mediaController?.seekTo(it) },
                modifier = Modifier.graphicsLayer { alpha = dimState.value },
            )
        }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(240)) + slideInVertically(tween(320)) { it / 6 },
            exit = fadeOut(tween(320)) + slideOutVertically(tween(320)) { it / 6 },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            TvTransport(
                song = song,
                isPlaying = isPlaying,
                isLoading = playerState.isLoading,
                position = position,
                durationMs = durationMs,
                scrubTarget = scrubTarget,
                isLiked = isLiked,
                canLike = likeTarget != TrackMutationTarget.NONE,
                lyricsAvailable = hasLyrics,
                lyricsOn = showLyrics,
                upNextOpen = upNextOpen,
                scrubberFocus = scrubberFocus,
                onScrubHoldStart = startHoldScrub,
                onScrubHoldStop = stopHoldScrub,
                onSelectOnScrubber = {
                    if (scrubTarget != null) commitScrub() else togglePlay()
                },
                onOpenUpNext = { upNextOpen = true },
                onToggleLike = toggleLike,
                onToggleLyrics = { lyricsHidden = !lyricsHidden },
                onToggleUpNext = { upNextOpen = !upNextOpen },
                onMore = { sheet = PlayerSheet.Menu },
                upNext = {
                    TvUpNext(
                        queue = playerState.queue,
                        currentIndex = playerState.queueIndex,
                        shuffle = shuffle,
                        repeatMode = playerState.repeatMode,
                        autoplay = autoplay,
                        autoplayMode = autoplayMode,
                        firstCardFocus = upNextFocus,
                        onJump = { index ->
                            mediaController?.seekToDefaultPosition(index)
                            mediaController?.play()
                        },
                        onToggleShuffle = { mediaController?.toggleShuffle() },
                        onCycleRepeat = {
                            mediaController?.let {
                                val next = when (it.repeatMode) {
                                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                    else -> Player.REPEAT_MODE_OFF
                                }
                                AppSettings.setRepeatMode(next)
                                it.repeatMode = next
                            }
                        },
                        onToggleAutoplay = { mediaController?.toggleAutoplay() },
                        onToggleAutoplayMode = {
                            val next = if (autoplayMode == AutoplayMode.FAMILIAR) {
                                AutoplayMode.DISCOVERY
                            } else {
                                AutoplayMode.FAMILIAR
                            }
                            AppSettings.setAutoplayMode(next)
                            mediaController?.refreshAutoplayMode()
                        },
                    )
                },
            )
        }

        TvFlashGlyph(
            flash = flash,
            tick = flashTick,
            modifier = Modifier.align(Alignment.Center),
        )
    }

    when (sheet) {
        PlayerSheet.Menu -> TvSongActionMenuDialog(
            song = song,
            isLiked = isLiked,
            viewModel = viewModel,
            mediaController = mediaController,
            onToggleLike = toggleLike,
            onOpenPlayerLayout = { sheet = PlayerSheet.Layout },
            playerLayoutSummary = tvPlayerLayoutSummary(
                playerLayout,
                vinylFullDisc,
                tapeDeckWholeReels,
                tapeDeckReelsLevel,
                speakerFull,
            ),
            onToggleTranslation = if (hasLyrics) ({ lyricsTranslation.toggleTranslation(); sheet = null }) else null,
            showingTranslation = lyricsTranslation.showingTranslation,
            onToggleRomanization = if (hasLyrics) ({ lyricsTranslation.toggleRomanization(); sheet = null }) else null,
            showingRomanization = lyricsTranslation.showingRomanization,
            onDismiss = { sheet = null },
        )
        PlayerSheet.Layout -> TvPlayerLayoutDialog(
            onDismiss = { sheet = null },
        )
        null -> Unit
    }
}
