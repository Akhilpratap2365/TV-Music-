package com.music.bitchord.ui.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.music.bitchord.R
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.model.Account
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.data.model.QueueTier
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.TrackMutationTarget
import com.music.bitchord.data.model.resolveMutationTarget
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.KeepScreenOnMode
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.playback.MusicOnlyPlayback
import com.music.bitchord.playback.PlayerReads
import com.music.bitchord.remote.TvRemoteClient
import com.music.bitchord.playback.QueueScreenUndo
import com.music.bitchord.playback.QueueShuffle
import com.music.bitchord.playback.VersionDisplayAction
import com.music.bitchord.playback.clearUserQueueWithUndo
import com.music.bitchord.playback.moveQueueEntryToUser
import com.music.bitchord.playback.moveQueueItemSynchronized
import com.music.bitchord.playback.refreshAutoplayMode
import com.music.bitchord.playback.removeQueueEntriesWithUndo
import com.music.bitchord.playback.removeQueueItemWithUndo
import com.music.bitchord.playback.replayFromHistory
import com.music.bitchord.playback.setQueueDragActive
import com.music.bitchord.playback.toSong
import com.music.bitchord.playback.toggleAutoplay
import com.music.bitchord.playback.toggleShuffle
import com.music.bitchord.playback.undoQueueEdit
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.components.DacVolumeKeys
import com.music.bitchord.ui.components.HeldContextMenu
import com.music.bitchord.ui.components.IosMenuPopover
import com.music.bitchord.ui.components.LocalOpenAudioSettings
import com.music.bitchord.ui.components.LongPressOrigin
import com.music.bitchord.ui.components.MenuAnchor
import com.music.bitchord.ui.components.QueueActionNoticeHost
import com.music.bitchord.ui.components.horizontalSafeInsets
import com.music.bitchord.ui.navigation.AppRoute
import com.music.bitchord.ui.player.LocalPlayerDock
import com.music.bitchord.ui.player.MusicVideoEngine
import com.music.bitchord.ui.player.NowPlayingLayoutPicker
import com.music.bitchord.ui.player.NowPlayingScreen
import com.music.bitchord.ui.player.PlayerDock
import com.music.bitchord.ui.player.QueueBulkAction
import com.music.bitchord.ui.player.QueueSongPreview
import com.music.bitchord.ui.replay.ReplayStoryPage
import com.music.bitchord.ui.screens.SettingsCategory
import com.music.bitchord.ui.utils.guardSheetFromContentTouches
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppPortraitNowPlayingSheet(
    playerSong: Song,
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    player: PlayerReads,
    controller: MediaController?,
    windowWidth: Dp,
    windowHeight: Dp,
    hostActivity: Activity?,
    nowPlayingLayout: NowPlayingLayout,
    activeDock: PlayerDock?,
    reducePlayerMotion: Boolean,
    reduceDynamicBlur: Boolean,
    playPauseBusy: Boolean,
    signedIn: Boolean,
    localOnly: Boolean,
    account: Account?,
    autoplayEnabled: Boolean,
    queueLabel: String,
    songMenuBody: @Composable (Song) -> Unit,
) {
    val sheetDensity = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> com.music.bitchord.playback.audio.PosterSpectrumTap.uiForeground = true
                Lifecycle.Event.ON_STOP -> com.music.bitchord.playback.audio.PosterSpectrumTap.uiForeground = false
                else -> Unit
            }
        }
        com.music.bitchord.playback.audio.PosterSpectrumTap.uiForeground =
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            com.music.bitchord.playback.audio.PosterSpectrumTap.uiForeground = false
        }
    }
    val latestReducePlayerMotion by rememberUpdatedState(reducePlayerMotion)
    val confirmSheetValue: (SheetValue) -> Boolean = { value ->
        if (value == SheetValue.Hidden && !latestReducePlayerMotion) {
            shell.playerSheetMotion.close()
            false
        } else {
            true
        }
    }
    val nowPlayingSheetState = rememberSaveable(
        saver = SheetState.Saver(
            skipPartiallyExpanded = true,
            confirmValueChange = confirmSheetValue,
            density = sheetDensity,
            skipHiddenState = false,
        ),
    ) {
        SheetState(
            skipPartiallyExpanded = true,
            density = sheetDensity,
            initialValue = if (shell.playerSheetMotion.holding) SheetValue.Expanded else SheetValue.Hidden,
            confirmValueChange = confirmSheetValue,
        )
    }
    DisposableEffect(nowPlayingSheetState) {
        shell.playerSheetMotion.sheet = nowPlayingSheetState
        shell.playerDock.sheetOffset = shell.playerSheetMotion::position
        onDispose {
            shell.playerDock.sheetOffset = null
            shell.playerSheetMotion.onSheetGone()
        }
    }
    if (shell.showPlayerLayouts) {
        PlayerLayoutPickerDialog(
            windowWidth = windowWidth,
            windowHeight = windowHeight,
            nowPlayingLayout = nowPlayingLayout,
            artwork = player.song?.thumbnailUrl,
            onDismiss = { shell.showPlayerLayouts = false },
        )
    }
    ModalBottomSheet(
        onDismissRequest = { shell.showNowPlaying = false },
        sheetState = nowPlayingSheetState,
        scrimColor = if (reducePlayerMotion) BottomSheetDefaults.ScrimColor else Color.Transparent,
        shape = PlayerSheetShape,
        containerColor = Color.Transparent,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        sheetMaxWidth = Dp.Unspecified,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = reducePlayerMotion),
    ) {
        BackHandler(enabled = !reducePlayerMotion) { shell.playerSheetMotion.close() }
        val sheetWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        DacVolumeKeys()
        PlayerSheetWindowAppearanceEffect(sheetWindow, shell, reducePlayerMotion)

        val playerMenuHaze = remember { HazeState() }
        Box(
            Modifier
                .offset { IntOffset(0, shell.playerSheetMotion.contentOffsetPx()) }
                .drawBehind {
                    val open = shell.playerDock.openFraction()
                    if (!reducePlayerMotion && open > 0f && !(open >= 1f && shell.playerDock.attached)) {
                        val top = shell.playerSheetMotion.position().takeUnless { it.isNaN() } ?: 0f
                        drawRect(
                            color = Color.Black.copy(alpha = PLAYER_SCRIM_ALPHA * open),
                            topLeft = Offset(0f, -top.toInt().toFloat()),
                            size = Size(size.width, size.height),
                        )
                    }
                }
                .guardSheetFromContentTouches(nowPlayingSheetState)
                .onSizeChanged {
                    shell.playerDock.sheetTravel = it.height.toFloat()
                    shell.playerSheetMotion.laidOut = true
                },
        ) {
            Box(
                if (reduceDynamicBlur) Modifier else Modifier.hazeSource(playerMenuHaze),
            ) {
                CompositionLocalProvider(LocalPlayerDock provides activeDock) {
                    AppNowPlayingContent(
                        song = playerSong,
                        shell = shell,
                        viewModel = viewModel,
                        actions = actions,
                        player = player,
                        controller = controller,
                        windowWidth = windowWidth,
                        windowHeight = windowHeight,
                        hostActivity = hostActivity,
                        nowPlayingLayout = nowPlayingLayout,
                        playPauseBusy = playPauseBusy,
                        signedIn = signedIn,
                        localOnly = localOnly,
                        account = account,
                        autoplayEnabled = autoplayEnabled,
                        queueLabel = queueLabel,
                    )
                }
            }
            IosMenuPopover(
                item = shell.chromeModals.songActions?.takeIf { shell.songMenuOrigin == null && shell.menuFromPlayer },
                anchor = shell.songMenuAnchor,
                onDismiss = { shell.chromeModals.songActions = null },
                hazeState = playerMenuHaze,
            ) { song ->
                songMenuBody(song)
            }
            HeldContextMenu(
                item = shell.chromeModals.songActions?.takeIf { shell.menuFromPlayer },
                held = shell.songMenuOrigin,
                hazeState = playerMenuHaze,
                inPlayerSheet = true,
                preview = if (shell.menuFromQueue) { { song -> QueueSongPreview(song) } } else null,
                onDismiss = { shell.chromeModals.songActions = null },
                onPreviewClick = { song ->
                    song.albumId?.let { id ->
                        shell.chromeModals.songActions = null
                        actions.dismissPlayer()
                        viewModel.openDetail(id, song.albumName ?: song.title, song.artist, song.thumbnailUrl, BrowseType.ALBUM)
                    }
                },
            ) { song ->
                songMenuBody(song)
            }
        }
    }
}

@Composable
private fun PlayerLayoutPickerDialog(
    windowWidth: Dp,
    windowHeight: Dp,
    nowPlayingLayout: NowPlayingLayout,
    artwork: String?,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val dialogMaxWidth = if (windowWidth > windowHeight) 740.dp else 460.dp
        val dialogMaxHeight = (windowHeight - 24.dp).coerceAtLeast(240.dp)
        Surface(
            modifier = Modifier
                .windowInsetsPadding(horizontalSafeInsets)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .widthIn(max = dialogMaxWidth)
                .heightIn(max = dialogMaxHeight),
            shape = MaterialTheme.shapes.extraLarge,
        ) {
            NowPlayingLayoutPicker(
                selected = nowPlayingLayout,
                onApply = {
                    AppSettings.setNowPlayingLayout(it)
                    onDismiss()
                },
                onDismiss = onDismiss,
                artwork = artwork,
                availableHeight = dialogMaxHeight,
            )
        }
    }
}

@Composable
private fun PlayerSheetWindowAppearanceEffect(
    sheetWindow: android.view.Window?,
    shell: AppShellState,
    reducePlayerMotion: Boolean,
) {
    DisposableEffect(sheetWindow, reducePlayerMotion) {
        if (!reducePlayerMotion) shell.playerSheetMotion.attachWindow(sheetWindow)
        @Suppress("DEPRECATION")
        val previousNavColor = sheetWindow?.navigationBarColor
        val previousNavContrast = if (Build.VERSION.SDK_INT >= 29) {
            sheetWindow?.isNavigationBarContrastEnforced
        } else null
        val insetsController = sheetWindow?.let {
            WindowCompat.getInsetsController(it, it.decorView)
        }
        val previousLightNav = insetsController?.isAppearanceLightNavigationBars
        val previousCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            sheetWindow?.attributes?.layoutInDisplayCutoutMode
        } else null
        sheetWindow?.let { window ->
            WindowCompat.setDecorFitsSystemWindows(window, false)
            // Opt into the display cutout upfront so hiding the status bar inside
            // the player never resizes or shifts the dialog window mid-open.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val targetCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                if (window.attributes.layoutInDisplayCutoutMode != targetCutoutMode) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode = targetCutoutMode
                    }
                }
            }
            @Suppress("DEPRECATION")
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 29) {
                window.isNavigationBarContrastEnforced = false
            }
            insetsController?.isAppearanceLightNavigationBars = false
        }
        onDispose {
            sheetWindow?.let { window ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && previousCutoutMode != null &&
                    window.attributes.layoutInDisplayCutoutMode != previousCutoutMode
                ) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode = previousCutoutMode
                    }
                }
                if (previousNavColor != null) {
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = previousNavColor
                }
                if (Build.VERSION.SDK_INT >= 29 && previousNavContrast != null) {
                    window.isNavigationBarContrastEnforced = previousNavContrast
                }
                if (previousLightNav != null) {
                    insetsController?.isAppearanceLightNavigationBars = previousLightNav
                }
            }
        }
    }
}

@Composable
internal fun AppNowPlayingContent(
    song: Song,
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    player: PlayerReads,
    controller: MediaController?,
    windowWidth: Dp,
    windowHeight: Dp,
    hostActivity: Activity?,
    nowPlayingLayout: NowPlayingLayout,
    playPauseBusy: Boolean,
    signedIn: Boolean,
    localOnly: Boolean,
    account: Account?,
    autoplayEnabled: Boolean,
    queueLabel: String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val partyState by ListenTogether.state.collectAsStateWithLifecycle()
    val shuffleEnabled by QueueShuffle.enabled.collectAsStateWithLifecycle()
    val tvRemoteState by TvRemoteClient.state.collectAsStateWithLifecycle()
    val companionVideoId by MusicVideoEngine.companionVideoId.collectAsStateWithLifecycle()
    val autoplayMode by AppSettings.autoplayMode.collectAsStateWithLifecycle()
    val lyrics by viewModel.lyrics.collectAsStateWithLifecycle()
    val lyricsSource by viewModel.lyricsSource.collectAsStateWithLifecycle()
    val lyricsChecked by viewModel.lyricsChecked.collectAsStateWithLifecycle()
    val lyricsProviderStates by viewModel.lyricsProviderStates.collectAsStateWithLifecycle()
    val queueUndo by QueueScreenUndo.notice.collectAsStateWithLifecycle()

    val displayedSong = rememberDisplayedPlayerSong(song, shell)
    val playedBy = partyState
        .takeIf { it.inParty && it.playback.track?.videoId == displayedSong.videoId }
        ?.playback
        ?.let { playback ->
            playback.startedByName?.takeIf(String::isNotBlank)
                ?: partyState.members.firstOrNull { it.memberId == playback.startedBy }
                    ?.displayName?.takeIf(String::isNotBlank)
        }
    val activeCompanionId = companionVideoId?.takeIf { displayedSong.videoId == player.song?.videoId }

    CompositionLocalProvider(
        LocalOpenAudioSettings provides {
            actions.dismissPlayer()
            val target = AppRoute.SettingsSection(SettingsCategory.PLAYBACK)
            if (viewModel.navigator.visibleRoute() != target) {
                viewModel.navigator.push(target)
            }
        },
    ) {
        NowPlayingScreen(
        song = displayedSong.withLocalAlbumIdIfNeeded(),
        wantsPlayback = if (tvRemoteState.connected) tvRemoteState.isPlaying else (controller?.playWhenReady ?: player.isPlaying),
        onTvVolumeDown = if (tvRemoteState.connected) ({ TvRemoteClient.sendAction("vol_down") }) else null,
        onTvVolumeUp = if (tvRemoteState.connected) ({ TvRemoteClient.sendAction("vol_up") }) else null,
        companionVideoId = activeCompanionId,
        layout = effectiveNowPlayingLayout(
            savedLayout = nowPlayingLayout,
            song = displayedSong,
            companionVideoId = activeCompanionId,
            fullVideoMode = shell.fullVideoMode,
        ),
        onOpenLayoutPicker = { shell.showPlayerLayouts = true },
        onToggleRotate = if (hostActivity != null) {
            { shell.playerOrientationOverride = if (windowWidth > windowHeight) -1 else 1 }
        } else null,
        fullVideoMode = shell.fullVideoMode,
        fullVideoSearching = shell.fullVideoSearching,
        onExitVideoMode = { shell.fullVideoMode = false },
        playedBy = playedBy,
        accountName = account?.name,
        windowWidth = windowWidth,
        windowHeight = windowHeight,
        menuOpen = { shell.chromeModals.songActions != null && shell.menuFromPlayer && shell.songMenuOrigin == null },
        isPlaying = player.isPlaying,
        isLoading = playPauseBusy,
        position = player.position,
        durationMs = player.durationMs,
        audioVersionSwitching = shell.switchingAudioVersion,
        qualityUpgraded = player.isQualityUpgraded,
        onPlayPause = actions::togglePlayPause,
        onNext = { if (tvRemoteState.connected) TvRemoteClient.sendAction("next") else controller?.seekToNextMediaItem() },
        onPrevious = { if (tvRemoteState.connected) TvRemoteClient.sendAction("prev") else controller?.seekToPrevious() },
        onSwipePrevious = { if (tvRemoteState.connected) TvRemoteClient.sendAction("prev") else controller?.seekToPreviousMediaItem() },
        previousRestarts = {
            if (tvRemoteState.connected) {
                tvRemoteState.positionMs > 3_000L
            } else {
                controller?.let {
                    it.currentPosition > it.maxSeekToPreviousPosition || !it.hasPreviousMediaItem()
                } ?: true
            }
        },
        currentPlaybackSong = { if (tvRemoteState.connected) player.song else controller?.currentMediaItem?.toSong() },
        onBlockedControl = actions::showHostOnlyNotice,
        onSeekFraction = { fraction ->
            if (tvRemoteState.connected) {
                val dur = tvRemoteState.durationMs
                if (dur > 0L) TvRemoteClient.sendAction("seek", (fraction.coerceIn(0f, 1f) * dur).toLong())
            } else {
                seekControllerFraction(controller, fraction)
            }
        },
        onSeek = { target -> if (tvRemoteState.connected) TvRemoteClient.sendAction("seek", target.coerceAtLeast(0L)) else seekControllerMs(controller, target) },
        queue = player.queue,
        queueIndex = player.queueIndex,
        hasPrevious = player.hasPrevious,
        hasNext = player.hasNext,
        repeatMode = player.repeatMode,
        shuffleEnabled = if (tvRemoteState.connected) tvRemoteState.shuffleEnabled else shuffleEnabled,
        autoplayEnabled = autoplayEnabled,
        autoplayMode = autoplayMode,
        onAutoplayModeChange = { mode ->
            if (AppSettings.autoplayMode.value != mode) {
                AppSettings.setAutoplayMode(mode)
                controller?.refreshAutoplayMode()
            }
        },
        signedIn = signedIn,
        likeStatus = actions.likeStatusOf(displayedSong),
        canLike = displayedSong.resolveMutationTarget(signedIn = signedIn, localOnlyMode = localOnly) != TrackMutationTarget.NONE,
        onToggleLike = { actions.toggleLikeOf(displayedSong) },
        onToggleShuffle = { if (tvRemoteState.connected) TvRemoteClient.sendAction("shuffle") else controller?.toggleShuffle() },
        onCycleRepeat = { if (tvRemoteState.connected) TvRemoteClient.sendAction("repeat") else cycleControllerRepeat(controller) },
        onToggleAutoplay = { controller?.toggleAutoplay() },
        onJumpTo = { index ->
            if (tvRemoteState.connected) {
                tvRemoteState.upNext.getOrNull(index - 1)?.index?.let { TvRemoteClient.jumpQueueItem(it) }
            } else {
                jumpControllerToQueueIndex(controller, player, index, scope)
            }
        },
        onRemoveFromQueue = { index ->
            if (tvRemoteState.connected) {
                tvRemoteState.upNext.getOrNull(index - 1)?.index?.let { TvRemoteClient.removeQueueItem(it) }
            } else {
                val queueSong = player.queue.getOrNull(index)
                if (controller != null && queueSong != null) {
                    scope.launch { controller.removeQueueItemWithUndo(index, queueSong) }
                }
            }
        },
        onQueueSwipeToQueue = { index, queueSong -> controller?.moveQueueEntryToUser(index, queueSong) ?: false },
        onQueueBulkAction = actions::performQueueBulkAction,
        onQueueRemoveEntries = { entries -> controller?.removeQueueEntriesWithUndo(entries) ?: false },
        onQueueAddAllToPlaylist = { songs ->
            scope.launch { actions.performQueueBulkAction(songs, QueueBulkAction.PLAYLIST) }
        },
        queueSelectTarget = shell.queueSelectTarget,
        onConsumeQueueSelect = { shell.queueSelectTarget = null },
        queueUndoNotice = { queueHaze ->
            QueueActionNoticeHost(
                notice = shell.queueUndoNotice,
                hazeState = queueHaze,
                modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
                actionLabel = stringResource(R.string.queue_undo_action),
                onAction = {
                    val token = queueUndo?.token
                    if (controller != null && token != null) scope.launch { controller.undoQueueEdit(token) }
                },
            )
        },
        onMoveInQueue = { from, to ->
            if (tvRemoteState.connected) {
                val fromItem = tvRemoteState.upNext.getOrNull(from - 1)
                val toItem = tvRemoteState.upNext.getOrNull(to - 1)
                if (fromItem != null && toItem != null) {
                    TvRemoteClient.moveQueueItem(fromItem.index, toItem.index)
                }
            } else {
                controller?.let { c -> scope.launch { c.moveQueueItemSynchronized(from, to) } }
            }
        },
        onQueueDragActiveChange = { active -> controller?.setQueueDragActive(active) },
        onQueueSongMenu = { timelineIndex, queueSong ->
            shell.menuFromQueue = true
            shell.menuQueueIndex = timelineIndex
            shell.menuFromPlayer = true
            shell.songMenuOrigin = LongPressOrigin.consume()
            shell.songMenuAnchor = MenuAnchor.consume()
            shell.chromeModals.songActions = queueSong
        },
        onOpenMenu = {
            shell.menuFromQueue = false
            shell.menuFromPlayer = true
            shell.songMenuOrigin = null
            shell.songMenuAnchor = MenuAnchor.consume()
            shell.chromeModals.songActions = song
        },
        onOpenAlbum = { id ->
            actions.dismissPlayer()
            val targetId = if (displayedSong.isLocalDeviceFile()) {
                LocalGroups.albumPageId("local:all", displayedSong.albumName ?: displayedSong.title)
            } else {
                id
            }
            viewModel.openDetail(
                targetId,
                displayedSong.albumName ?: displayedSong.title,
                displayedSong.artist,
                displayedSong.thumbnailUrl,
                BrowseType.ALBUM,
            )
        },
        onOpenArtist = { id, name ->
            openArtistFromPlayer(context, scope, displayedSong, id, name, viewModel, actions)
        },
        onOpenPlaybackSource = {
            openPlaybackSourceFromPlayer(context, displayedSong, queueLabel, localOnly, shell, viewModel, actions)
        },
        lyrics = lyrics?.takeIf { it == viewModel.lyricsForVideoAlignment(song.videoId) },
        lyricsSource = lyricsSource,
        lyricsProviderStates = lyricsProviderStates,
        onSelectLyricsProvider = viewModel::selectLyricsProvider,
        lyricsUnavailable = lyricsChecked && lyrics.isNullOrEmpty(),
        lyricsOffsetOpen = shell.chromeModals.showLyricsOffset,
        onDismissLyricsOffset = { shell.chromeModals.showLyricsOffset = false },
        onListenTogether = {
            shell.listenTogetherAfterPlayer = true
            actions.dismissPlayer()
        },
        onClearQueue = {
            controller?.let { c -> scope.launch { c.clearUserQueueWithUndo(QueueTier.USER_QUEUE) } }
        },
        onClearAppendQueue = {
            controller?.let { c -> scope.launch { c.clearUserQueueWithUndo(QueueTier.APPEND_QUEUE) } }
        },
        )
    }
}

private fun rememberDisplayedPlayerSong(song: Song, shell: AppShellState): Song {
    val effectiveSong = shell.optimisticVersionSong?.takeIf {
        it.videoId == shell.convertedAudioId ||
            it.videoId == YtMusicRepository.cachedAudioVersion(song.videoId)?.videoId ||
            it.videoId == YtMusicRepository.cachedVideoVersion(song.videoId)?.videoId
    } ?: song
    return shell.activeRadioSeed
        ?.takeIf { (videoId, _) -> effectiveSong.radioName == null && videoId == effectiveSong.videoId }
        ?.let { (videoId, name) ->
            effectiveSong.copy(
                radioName = name,
                playbackSource = name,
                playbackSourceType = PlaybackSourceType.SHARED_LINK,
                playbackSourceId = videoId,
            )
        }
        ?: effectiveSong
}

private fun seekControllerFraction(controller: MediaController?, fraction: Float) {
    controller?.let { c ->
        val duration = c.duration
        if (duration > 0) {
            c.seekTo(
                (fraction * duration).toLong()
                    .coerceIn(0L, (duration - SEEK_END_GUARD_MS).coerceAtLeast(0L)),
            )
        }
    }
}

private fun seekControllerMs(controller: MediaController?, target: Long) {
    controller?.let { c ->
        val duration = c.duration
        c.seekTo(
            if (duration > 0) {
                target.coerceIn(0L, (duration - SEEK_END_GUARD_MS).coerceAtLeast(0L))
            } else {
                target.coerceAtLeast(0L)
            },
        )
    }
}

private fun cycleControllerRepeat(controller: MediaController?) {
    controller?.let {
        val next = when (it.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        AppSettings.setRepeatMode(next)
        it.repeatMode = next
    }
}

private fun jumpControllerToQueueIndex(
    controller: MediaController?,
    player: PlayerReads,
    index: Int,
    scope: CoroutineScope,
) {
    controller?.let { c ->
        val historySong = player.queue.getOrNull(index)?.takeIf { index < c.currentMediaItemIndex }
        if (historySong == null) {
            c.seekTo(index, 0L)
            c.play()
        } else {
            scope.launch {
                if (!c.replayFromHistory(index, historySong)) c.seekTo(index, 0L)
                c.play()
            }
        }
    }
}

private fun openArtistFromPlayer(
    context: Context,
    scope: CoroutineScope,
    displayedSong: Song,
    id: String?,
    name: String,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
) {
    actions.dismissPlayer()
    if (displayedSong.isLocalDeviceFile()) {
        viewModel.openDetail(
            LocalGroups.artistPageId("local:all", name),
            name,
            context.getString(R.string.artist),
            null,
            BrowseType.ARTIST,
        )
    } else if (id != null) {
        viewModel.openDetail(id, name, context.getString(R.string.artist), null, BrowseType.ARTIST)
    } else {
        scope.launch {
            val found = YtMusicRepository.findArtistPageId(name).getOrNull()
            if (found != null) {
                viewModel.openDetail(found, name, context.getString(R.string.artist), null, BrowseType.ARTIST)
            } else {
                Toast.makeText(context, context.getString(R.string.couldnt_find, name), Toast.LENGTH_SHORT).show()
            }
        }
    }
}

private fun openPlaybackSourceFromPlayer(
    context: Context,
    displayedSong: Song,
    queueLabel: String,
    localOnly: Boolean,
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
) {
    val sourceType = displayedSong.playbackSourceType ?: PlaybackSourceType.QUEUE
    val sourceTitle = displayedSong.playbackSource ?: displayedSong.albumName ?: queueLabel
    val sourceId = displayedSong.playbackSourceId
    val navigator = viewModel.navigator

    actions.dismissPlayer()
    navigator.clear()

    when (sourceType) {
        PlaybackSourceType.BROWSE -> {
            val id = sourceId ?: return
            viewModel.closeMoodGenre()
            shell.detailSearching = false
            if (id == "local:all") {
                shell.selectedTab = TAB_LOCAL
            } else {
                viewModel.openDetail(id, sourceTitle)
            }
        }
        PlaybackSourceType.HOME -> {
            viewModel.closeMoodGenre()
            shell.selectedTab = if (localOnly) TAB_LOCAL else TAB_HOME
        }
        PlaybackSourceType.SEARCH -> {
            viewModel.closeMoodGenre()
            shell.selectedTab = TAB_SEARCH
        }
        PlaybackSourceType.HISTORY -> {
            navigator.push(AppRoute.History)
            viewModel.loadHistory()
        }
        PlaybackSourceType.REPLAY -> {
            shell.replayLandingPage = ReplayStoryPage.INTRO
            navigator.push(AppRoute.Replay)
        }
        PlaybackSourceType.EXPLORE -> {
            if (!localOnly) {
                navigator.push(AppRoute.Explore)
                viewModel.onExploreShown()
            }
        }
        PlaybackSourceType.SHARED_LINK -> {
            val id = sourceId ?: return
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/watch?v=$id")),
            )
        }
        PlaybackSourceType.QUEUE -> Unit
    }
}

internal object PlayerSheetShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rectangle(Rect(0f, -size.height, size.width, size.height))
}

@Composable
internal fun PlayerWindowEffects(
    showNowPlaying: Boolean,
    hasCurrentSong: Boolean,
    nowPlayingLayout: NowPlayingLayout,
    hostActivity: Activity?,
    showPlayerLayouts: MutableState<Boolean>,
    fullVideoMode: MutableState<Boolean>,
    playerOrientationOverride: MutableIntState,
) {
    LaunchedEffect(showNowPlaying, nowPlayingLayout, playerOrientationOverride.intValue) {
        if (!showNowPlaying) {
            showPlayerLayouts.value = false
            fullVideoMode.value = false
            playerOrientationOverride.intValue = 0
        }
        val active = showNowPlaying && nowPlayingLayout != NowPlayingLayout.DEFAULT
        hostActivity?.requestedOrientation = when {
            !active || playerOrientationOverride.intValue == 0 -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            playerOrientationOverride.intValue > 0 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }
    val keepScreenOn by AppSettings.keepScreenOn.collectAsStateWithLifecycle()
    val keepAwake = when (keepScreenOn) {
        KeepScreenOnMode.OFF -> false
        KeepScreenOnMode.NOW_PLAYING -> showNowPlaying && hasCurrentSong
        KeepScreenOnMode.ALWAYS -> true
    }
    DisposableEffect(hostActivity, keepAwake) {
        val window = hostActivity?.window
        if (keepAwake) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    NotificationPermissionEffect()
}

internal fun playbackVersionAction(song: Song, hasCompanion: Boolean): VersionDisplayAction =
    VersionDisplayAction.forPlayback(
        isVideo = song.isVideo,
        hasCompanionPicture = hasCompanion,
        preferMusicOnlyActive = MusicOnlyPlayback.isActive(),
        showsNativePicture = MusicOnlyPlayback.showsPicture(song.videoId),
    )

@Composable
internal fun effectiveNowPlayingLayout(
    savedLayout: NowPlayingLayout,
    song: Song,
    companionVideoId: String?,
    fullVideoMode: Boolean,
): NowPlayingLayout = savedLayout

internal suspend fun resolveVideoPicture(song: Song, knownVideo: Song? = null): Song? = knownVideo ?: try {
    YtMusicRepository.resolveVideo(song)
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    TrackLog.w("Player", "video lookup failed: ${e.javaClass.simpleName}", song.videoId)
    null
}

@Composable
internal fun FullVideoModeEffect(
    fullVideoMode: MutableState<Boolean>,
    fullVideoSearching: MutableState<Boolean>,
    showNowPlaying: Boolean,
    appForeground: Boolean,
    controller: MediaController?,
    switchingAudioVersion: Boolean,
    videoModeSong: Song?,
    queueIndex: Int,
    convertedFromVideo: Song?,
    convertedAudioId: String?,
    versionContext: Context,
    viewModel: MainViewModel,
    showQueueNotice: (String) -> Unit,
) {
    val activeVideoMode = fullVideoMode.value
    LaunchedEffect(
        activeVideoMode, showNowPlaying, appForeground, controller, switchingAudioVersion,
        videoModeSong?.videoId, videoModeSong?.queueEntryId, queueIndex,
    ) {
        if (!activeVideoMode || !showNowPlaying || !appForeground) return@LaunchedEffect
        if (switchingAudioVersion) {
            fullVideoSearching.value = true
            return@LaunchedEffect
        }
        val activeController = controller ?: return@LaunchedEffect
        val current = activeController.currentMediaItem?.toSong() ?: return@LaunchedEffect
        val index = activeController.currentMediaItemIndex
        fun isCurrent(): Boolean {
            val song = activeController.currentMediaItem?.toSong() ?: return false
            return fullVideoMode.value && showNowPlaying && controller === activeController &&
                activeController.currentMediaItemIndex == index && song.videoId == current.videoId &&
                song.queueEntryId == current.queueEntryId
        }
        if ((current.isVideo && MusicOnlyPlayback.showsPicture(current.videoId)) ||
            MusicVideoEngine.companionVideoId.value != null
        ) {
            fullVideoSearching.value = false
            return@LaunchedEffect
        }

        var ownedPicture: String? = null
        fullVideoSearching.value = true
        try {
            val tapAt = android.os.SystemClock.elapsedRealtime()
            val video = if (current.isVideo) current else resolveVideoPicture(
                current, convertedFromVideo?.takeIf { convertedAudioId == current.videoId },
            )
            if (video == null) {
                if (isCurrent()) {
                    fullVideoMode.value = false
                    showQueueNotice(versionContext.getString(R.string.no_video_version))
                }
                return@LaunchedEffect
            }
            if (!isCurrent()) return@LaunchedEffect
            val shown = MusicVideoEngine.showCompanion(
                versionContext, current, video, tapAt, ::isCurrent,
                allowApproximate = true,
                audioLyrics = viewModel.lyricsForVideoAlignment(current.videoId),
                onShown = {
                    ownedPicture = video.videoId
                    fullVideoSearching.value = false
                },
            )
            if (shown) {
                awaitCancellation()
            } else if (isCurrent()) {
                fullVideoMode.value = false
                showQueueNotice(versionContext.getString(R.string.no_video_version))
            }
        } finally {
            ownedPicture?.let { MusicVideoEngine.clearCompanion(current, it) }
            fullVideoSearching.value = false
        }
    }
}
