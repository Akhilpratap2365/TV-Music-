package com.music.bitchord

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.music.bitchord.auth.DiscordOAuthFlow
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.listentogether.JamInviteLink
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppMode
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.AppTelemetry
import com.music.bitchord.data.settings.ThemeMode
import com.music.bitchord.data.spotify.LocalPlaylistStore
import com.music.bitchord.data.toGroup
import com.music.bitchord.download.Downloads
import com.music.bitchord.playback.MusicLink
import com.music.bitchord.playback.PlayerDeepLink
import com.music.bitchord.playback.autoplayEnabledFor
import com.music.bitchord.playback.rememberMediaController
import com.music.bitchord.playback.rememberPlayerReads
import com.music.bitchord.playback.rememberTvSyncedPlayerReads
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.app.AppBottomChromeBars
import com.music.bitchord.ui.app.AppBrowseActionsHost
import com.music.bitchord.ui.app.AppChromeDialogsHost
import com.music.bitchord.ui.app.AppOnboardingAndAuthOverlays
import com.music.bitchord.ui.app.AppPageHost
import com.music.bitchord.ui.app.AppPageSongMenus
import com.music.bitchord.ui.app.AppPlaybackActions
import com.music.bitchord.ui.app.AppPlaylistPickersHost
import com.music.bitchord.ui.app.AppPortraitNowPlayingSheet
import com.music.bitchord.ui.app.AppReplayOverlays
import com.music.bitchord.ui.app.AppShellLifecycleEffects
import com.music.bitchord.ui.app.AppShellState
import com.music.bitchord.ui.app.AppSongMenuBody
import com.music.bitchord.ui.app.AppTopChromeBar
import com.music.bitchord.ui.app.PageBackdropCaptureEffect
import com.music.bitchord.ui.app.TAB_HOME
import com.music.bitchord.ui.app.TAB_LOCAL
import com.music.bitchord.ui.app.explainedDownloadExclusions
import com.music.bitchord.ui.app.isDeviceFolder
import com.music.bitchord.ui.app.localPlaylistShelfItems
import com.music.bitchord.ui.app.rememberAppChromeScrollBundle
import com.music.bitchord.ui.app.rememberAppReplayBundle
import com.music.bitchord.ui.app.rememberAppShellLabels
import com.music.bitchord.ui.app.rememberAppShellState
import com.music.bitchord.ui.app.rememberBackfilledPlayerSong
import com.music.bitchord.ui.app.rememberDownloadStarter
import com.music.bitchord.ui.app.rememberMediaPermissionStarter
import com.music.bitchord.ui.components.LocalAppBackdrop
import com.music.bitchord.ui.components.LocalLiquidGlassEnabled
import com.music.bitchord.ui.components.backdrop.backdrops.LayerBackdrop
import com.music.bitchord.ui.components.backdrop.backdrops.rememberLayerBackdrop
import com.music.bitchord.ui.components.backdrop.backdrops.snapshotBackdropSource
import com.music.bitchord.ui.components.handleDacVolumeKey
import com.music.bitchord.ui.components.isGlassSupported
import com.music.bitchord.ui.components.topBarContentPadding
import com.music.bitchord.ui.navigation.AppRoute
import com.music.bitchord.ui.performance.resolvePerformanceRefreshRate
import com.music.bitchord.ui.rememberIsForeground
import com.music.bitchord.ui.screens.rememberLocalPlaylistExportLauncher
import com.music.bitchord.ui.screens.rememberLocalPlaylistImportLauncher
import com.music.bitchord.ui.theme.BitChordTheme
import com.music.bitchord.ui.utils.rememberIosOverscrollFactory

internal fun shouldSkipAfterDislike(
    previousStatus: LikeStatus,
    targetVideoId: String,
    currentVideoId: String?,
): Boolean = previousStatus != LikeStatus.DISLIKE && targetVideoId == currentVideoId

/**
 * [shown] keeps [page]'s own order: every entry is the page's, in the page's
 * sequence, though a search may have left some out. A sort breaks that, and
 * then the page snapshot can't stand in for the list on screen (#1141).
 */
internal fun inPageOrder(shown: List<String>, page: List<String>): Boolean {
    val rest = page.iterator()
    return shown.all { key -> rest.asSequence().any { it == key } }
}

class MainActivity : AppCompatActivity() {

    override fun onStart() {
        super.onStart()
        AppTelemetry.pingIfDue(applicationContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        if (!DiscordOAuthFlow.handleCallback(intent)) {
            PlayerDeepLink.consume(intent)
            JamInviteLink.consume(intent)
            MusicLink.consume(intent)
        }
        setContent {
            val theme by AppSettings.themeMode.collectAsStateWithLifecycle()
            val appFont by AppSettings.appFont.collectAsStateWithLifecycle()
            val highPerformance by AppSettings.highPerformanceMode.collectAsStateWithLifecycle()
            val liquidGlassEnabled by AppSettings.liquidGlass.collectAsStateWithLifecycle()
            val iosOverscrollFactory = rememberIosOverscrollFactory()
            val performanceRefreshRate by AppSettings.performanceRefreshRate.collectAsStateWithLifecycle()
            val composeView = LocalView.current
            LaunchedEffect(highPerformance, performanceRefreshRate, composeView) {
                applyPerformanceMode(highPerformance, performanceRefreshRate, composeView)
            }
            val darkTheme = when (theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK, ThemeMode.AMOLED -> true
            }
            BitChordTheme(darkTheme = darkTheme, amoled = theme == ThemeMode.AMOLED, font = appFont) {
                val windowBackground = MaterialTheme.colorScheme.background
                val paintBackdrop: ContentDrawScope.() -> Unit = remember(windowBackground) {
                    {
                        drawRect(windowBackground)
                        drawContent()
                    }
                }
                val appBackdrop = rememberLayerBackdrop(onDraw = paintBackdrop)
                CompositionLocalProvider(
                    LocalOverscrollFactory provides iosOverscrollFactory,
                    LocalLiquidGlassEnabled provides liquidGlassEnabled,
                    LocalAppBackdrop provides appBackdrop,
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(windowBackground),
                    ) {
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            BitChordApp(
                                darkTheme = darkTheme,
                                windowWidth = maxWidth,
                                windowHeight = maxHeight,
                                appBackdrop = appBackdrop,
                            )
                        }
                    }
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        handleDacVolumeKey(event) || super.dispatchKeyEvent(event)

    private fun applyPerformanceMode(enabled: Boolean, refreshRate: Int, composeView: View) {
        val supportedRefreshRate = composeView.display.resolvePerformanceRefreshRate(refreshRate)
        window.attributes = window.attributes.apply {
            preferredRefreshRate = if (enabled) supportedRefreshRate.toFloat() else 0f
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.setFrameRatePowerSavingsBalanced(!enabled)
            composeView.requestedFrameRate = if (enabled) {
                supportedRefreshRate.toFloat()
            } else {
                View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!DiscordOAuthFlow.handleCallback(intent)) {
            PlayerDeepLink.consume(intent)
            JamInviteLink.consume(intent)
            MusicLink.consume(intent)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BitChordApp(
    darkTheme: Boolean,
    windowWidth: Dp,
    windowHeight: Dp,
    appBackdrop: LayerBackdrop,
    viewModel: MainViewModel = viewModel(),
) {
    val context = LocalContext.current
    val hostActivity = context as? Activity
    val scope = rememberCoroutineScope()
    val shell = rememberAppShellState()

    val glassActive = LocalLiquidGlassEnabled.current && isGlassSupported()
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val progressiveBlur by AppSettings.progressiveBlur.collectAsStateWithLifecycle()

    val appModeState = AppSettings.appMode.collectAsStateWithLifecycle()
    val localOnlyState = remember { derivedStateOf { appModeState.value == AppMode.LOCAL_ONLY } }
    val localOnly = localOnlyState.value
    val nowPlayingLayout by AppSettings.nowPlayingLayout.collectAsStateWithLifecycle()
    val reducePlayerMotionState = AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val reducePlayerMotion = reducePlayerMotionState.value
    val activeDock = shell.playerDock.takeIf { !reducePlayerMotion }

    val appForeground = rememberIsForeground()
    val coveredByPlayer by remember {
        derivedStateOf { shell.showNowPlaying && shell.playerDock.attached && shell.playerDock.openFraction() >= 1f }
    }
    val onboardingComplete by AppSettings.onboardingComplete.collectAsStateWithLifecycle()
    val onboardingShown = remember { MutableTransitionState(!onboardingComplete) }
    onboardingShown.targetState = !onboardingComplete

    val navigator = viewModel.navigator
    val detailStack by viewModel.detailStack.collectAsStateWithLifecycle()
    val topEntry = navigator.visibleEntry(detailStack.size)
    val artistShelfRoute = topEntry?.route as? AppRoute.ArtistShelf
    val visibleEntry = topEntry?.takeIf { artistShelfRoute == null }
    val detailActiveShelf = artistShelfRoute?.shelf
    val route = visibleEntry?.route
    val topDetail = detailStack.lastOrNull()
    val detail = topDetail?.takeIf { visibleEntry == null }
    val selectedMoodGenre by viewModel.selectedMoodGenre.collectAsStateWithLifecycle()
    val localRootPage by viewModel.localRootPage.collectAsStateWithLifecycle()
    val activeLocalPage = detail ?: localRootPage.takeIf {
        route == null && selectedMoodGenre == null && shell.selectedTab == TAB_LOCAL
    }
    val isLocalDetail = activeLocalPage?.browseId.isDeviceFolder()
    val isLocalArtistDetail = detail != null && LocalGroups.isArtist(detail.browseId)
    val isReleaseDetail = detail != null && !isLocalDetail && detail.type != BrowseType.ARTIST && !isLocalArtistDetail

    val searchScopeKey = when {
        topDetail != null && detailActiveShelf != null -> "${topDetail.browseId}|shelf:${detailActiveShelf.title}"
        route is AppRoute.LibraryShowAll -> "library|shelf:${route.shelf.title}"
        topDetail != null -> topDetail.browseId
        shell.selectedTab == TAB_LOCAL -> "local:all"
        else -> null
    }
    shell.detailSearchingBacking = rememberSaveable(searchScopeKey) { mutableStateOf(false) }

    val signedInState = viewModel.signedIn.collectAsStateWithLifecycle()
    val signedIn = signedInState.value
    val account by viewModel.account.collectAsStateWithLifecycle()
    val updateNotice by viewModel.updateAvailable.collectAsStateWithLifecycle()
    val topPicksState = viewModel.topPicks.collectAsStateWithLifecycle()
    val likeStatusesState = viewModel.likeStatuses.collectAsStateWithLifecycle()
    val offlineLikedState = OfflinePlaylists.liked.collectAsStateWithLifecycle()
    val offlinePlaylists by OfflinePlaylists.playlists.collectAsStateWithLifecycle()
    val offlinePlaylistGroups = remember(offlinePlaylists) { offlinePlaylists.map { it.toGroup() } }
    val savedDownloads by Downloads.saved.collectAsStateWithLifecycle()
    val savedCollectionsState = Downloads.collections.collectAsStateWithLifecycle()
    val savedCollections = savedCollectionsState.value
    val downloadedReleases = remember(savedCollections, savedDownloads) { Downloads.savedReleases() }
    val localPlaylists by LocalPlaylistStore.playlists.collectAsStateWithLifecycle()
    val localPlaylistItems = localPlaylistShelfItems(localPlaylists)
    val localMusicScanModeState = AppSettings.localMusicScanMode.collectAsStateWithLifecycle()
    val webdavUrl by AppSettings.webdavUrl.collectAsStateWithLifecycle()

    val controller = rememberMediaController()
    val player = rememberTvSyncedPlayerReads(controller)
    val partyState by ListenTogether.state.collectAsStateWithLifecycle()
    val autoplay by AppSettings.autoplay.collectAsStateWithLifecycle()
    val awaitingPartyStart by ListenTogether.awaitingStart.collectAsStateWithLifecycle()
    val playPauseBusy by remember(player, awaitingPartyStart) {
        derivedStateOf { player.isLoading || awaitingPartyStart }
    }

    val importLocalPlaylist = rememberLocalPlaylistImportLauncher()
    val exportLocalPlaylist = rememberLocalPlaylistExportLauncher()
    val startDownload = rememberDownloadStarter(
        context = context,
        scope = scope,
        explainedDownloadExclusions = explainedDownloadExclusions,
        onAddonLeftOut = { shell.chromeModals.addonLeftOutOfDownload = it },
    )
    val launchMediaPermission = rememberMediaPermissionStarter(shell, viewModel)
    val tvRemoteEnabled by AppSettings.tvRemoteEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(tvRemoteEnabled, localOnly) {
        if (!tvRemoteEnabled && shell.selectedTab == com.music.bitchord.ui.app.TAB_REMOTE) {
            shell.selectedTab = if (localOnly) TAB_LOCAL else com.music.bitchord.ui.app.TAB_HOME
        }
    }
    val labels = rememberAppShellLabels(localOnly = localOnly, selectedTab = shell.selectedTab)

    val actions = remember(context, scope, viewModel, shell) {
        AppPlaybackActions(
            context = context,
            scope = scope,
            viewModel = viewModel,
            shell = shell,
            signedInState = signedInState,
            localOnlyState = localOnlyState,
            likeStatusesState = likeStatusesState,
            offlineLikedState = offlineLikedState,
            savedCollectionsState = savedCollectionsState,
            topPicksState = topPicksState,
            localMusicScanModeState = localMusicScanModeState,
            reducePlayerMotionState = reducePlayerMotionState,
        )
    }
    actions.controller = controller
    actions.player = player
    actions.topDetail = topDetail
    actions.detail = detail
    actions.route = route
    actions.selectedMoodGenre = selectedMoodGenre
    actions.visibleTabIds = labels.visibleTabIds
    actions.hostOnlyMessage = labels.hostOnlyMessage
    actions.removedFromCacheMessage = labels.removedFromCacheMessage
    actions.queueLabel = labels.queue
    actions.searchLabel = labels.search
    actions.startDownload = startDownload
    actions.launchMediaPermission = launchMediaPermission

    val chrome = rememberAppChromeScrollBundle(
        shell = shell,
        viewModel = viewModel,
        route = route,
        detail = detail,
        topDetail = topDetail,
        detailActiveShelf = detailActiveShelf,
        selectedMoodGenre = selectedMoodGenre,
        isLocalDetail = isLocalDetail,
        isLocalArtistDetail = isLocalArtistDetail,
    )
    val replayBundle = rememberAppReplayBundle(
        shell = shell,
        route = route,
        detail = detail,
        replayEntryId = chrome.replayEntryId,
    )
    val listPadding = PaddingValues(
        top = topBarContentPadding(),
        bottom = if (player.song != null) 210.dp else 140.dp,
    )
    val playerSong = rememberBackfilledPlayerSong(player.song, shell.showNowPlaying, shell, player.queueIndex)

    AppShellLifecycleEffects(
        shell = shell,
        viewModel = viewModel,
        actions = actions,
        controller = controller,
        player = player,
        hostActivity = hostActivity,
        darkTheme = darkTheme,
        appForeground = appForeground,
        onboardingVisible = onboardingShown.currentState || onboardingShown.targetState,
        localOnly = localOnly,
        signedIn = signedIn,
        route = route,
        visibleEntryPresent = visibleEntry != null,
        detail = detail,
        topDetail = topDetail,
        detailStack = detailStack,
        currentFeed = chrome.currentFeed,
        updateNotice = updateNotice,
        nowPlayingLayout = nowPlayingLayout,
        savedDownloads = savedDownloads,
        savedCollections = savedCollections,
        offlinePlaylists = offlinePlaylists,
        localPlaylists = localPlaylists,
        webdavUrl = webdavUrl,
        labels = labels,
    )

    val canGoBack = navigator.entries.isNotEmpty() || detailStack.isNotEmpty() ||
        selectedMoodGenre != null || shell.selectedTab != (if (localOnly) TAB_LOCAL else TAB_HOME)
    val playerRaised = shell.showNowPlaying && playerSong != null
    val songMenuBody: @Composable (Song) -> Unit = { heldSong ->
        AppSongMenuBody(
            heldSong = heldSong,
            shell = shell,
            viewModel = viewModel,
            actions = actions,
            player = player,
            controller = controller,
            detail = detail,
            signedIn = signedIn,
            localOnly = localOnly,
            controlsLocked = partyState.controlsLocked,
            webdavUrl = webdavUrl,
            localPlaylists = localPlaylists,
            onOpenEqualizer = { navigator.push(AppRoute.Equalizer) },
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .drawWithContent {
                if (!coveredByPlayer) drawContent()
            },
    ) {
        AppBackHandlers(
            shell = shell,
            canGoBack = canGoBack,
            onGoBack = actions::goBack,
            replayDrawable = replayBundle.replay.summary?.isEmpty == false,
        )

        Row(
            Modifier
                .fillMaxSize()
                .snapshotBackdropSource(shell.pageBackdrop, floor = MaterialTheme.colorScheme.background),
        ) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                AppPageHost(
                    shell = shell,
                    viewModel = viewModel,
                    actions = actions,
                    player = player,
                    controller = controller,
                    windowWidth = windowWidth,
                    windowHeight = windowHeight,
                    appBackdrop = appBackdrop,
                    reduceDynamicBlur = reduceDynamicBlur,
                    glassActive = glassActive,
                    glassSamplesBackdrop = glassActive && !reduceDynamicBlur,
                    reducePlayerMotion = reducePlayerMotion,
                    artworkMotion = appForeground && !shell.showNowPlaying,
                    localOnly = localOnly,
                    signedIn = signedIn,
                    account = account,
                    visibleEntry = visibleEntry,
                    detail = detail,
                    detailStack = detailStack,
                    detailActiveShelf = detailActiveShelf,
                    localRootPage = localRootPage,
                    activeLocalPage = activeLocalPage,
                    selectedMoodGenre = selectedMoodGenre,
                    refreshing = chrome.refreshing,
                    homePull = chrome.homePull,
                    explorePull = chrome.explorePull,
                    libraryPull = chrome.libraryPull,
                    listPadding = listPadding,
                    replay = replayBundle.replay,
                    setReplayPeriod = replayBundle.setReplayPeriod,
                    replayCards = replayBundle.replayCards,
                    replayYearBadge = replayBundle.replayYearBadge,
                    replayListState = chrome.replayListState,
                    detailSongSorts = chrome.detailSongSorts,
                    folderSortOf = chrome.folderSortOf,
                    folderViewTypeOf = chrome.folderViewTypeOf,
                    localMusicScanMode = localMusicScanModeState.value,
                    webdavUrl = webdavUrl,
                    savedCollections = savedCollections,
                    offlinePlaylistGroups = offlinePlaylistGroups,
                    downloadedReleases = downloadedReleases,
                    localPlaylistItems = localPlaylistItems,
                    importLocalPlaylist = importLocalPlaylist,
                    launchMediaPermission = launchMediaPermission,
                    topPicks = topPicksState.value,
                    exploreLabel = labels.explore,
                    historyLabel = labels.history,
                    replayLabel = labels.replay,
                    searchLabel = labels.search,
                )

                AppTopChromeBar(
                    shell = shell,
                    viewModel = viewModel,
                    actions = actions,
                    route = route,
                    detail = detail,
                    activeLocalPage = activeLocalPage,
                    detailActiveShelf = detailActiveShelf,
                    selectedMoodGenre = selectedMoodGenre,
                    isDetailVisible = chrome.isDetailVisible,
                    isLocalDetail = isLocalDetail,
                    isLocalArtistDetail = isLocalArtistDetail,
                    isReleaseDetail = isReleaseDetail,
                    chromePageColor = chrome.chromePageColor,
                    reduceDynamicBlur = reduceDynamicBlur,
                    glassActive = glassActive,
                    progressiveBlur = progressiveBlur,
                    localOnly = localOnly,
                    signedIn = signedIn,
                    account = account,
                    tabs = labels.tabs,
                    selectedBarIndex = labels.selectedBarIndex,
                    exploreLabel = labels.explore,
                    scrolled = chrome.scrolled,
                    replayScrolled = chrome.replayScrolled,
                    detailScrolled = chrome.detailScrolled,
                    currentFeed = chrome.currentFeed,
                    refreshing = chrome.refreshing,
                    currentPull = chrome.currentPull,
                    updateNotice = updateNotice,
                    songSort = chrome.songSort,
                )

                AppBottomChromeBars(
                    shell = shell,
                    actions = actions,
                    player = player,
                    controller = controller,
                    windowWidth = windowWidth,
                    windowHeight = windowHeight,
                    chromePageColor = chrome.chromePageColor,
                    glassActive = glassActive,
                    nowPlayingLayout = nowPlayingLayout,
                    activeDock = activeDock,
                    reducePlayerMotion = reducePlayerMotion,
                    playPauseBusy = playPauseBusy,
                    controlsLocked = partyState.controlsLocked,
                    tabs = labels.tabs,
                    selectedBarIndex = labels.selectedBarIndex,
                    route = route,
                    detail = detail,
                    selectedMoodGenre = selectedMoodGenre,
                    currentListState = chrome.currentListState,
                )
            }
        }

        PageBackdropCaptureEffect(
            shell = shell,
            playerRaised = playerRaised,
            reduceDynamicBlur = reduceDynamicBlur,
        )

        if (playerRaised) {
            AppPortraitNowPlayingSheet(
                playerSong = playerSong!!,
                shell = shell,
                viewModel = viewModel,
                actions = actions,
                player = player,
                controller = controller,
                windowWidth = windowWidth,
                windowHeight = windowHeight,
                hostActivity = hostActivity,
                nowPlayingLayout = nowPlayingLayout,
                activeDock = activeDock,
                reducePlayerMotion = reducePlayerMotion,
                reduceDynamicBlur = reduceDynamicBlur,
                playPauseBusy = playPauseBusy,
                signedIn = signedIn,
                localOnly = localOnly,
                account = account,
                autoplayEnabled = autoplayEnabledFor(partyState, autoplay),
                queueLabel = labels.queue,
                songMenuBody = songMenuBody,
            )
        }

        AppReplayOverlays(
            shell = shell,
            replay = replayBundle.replay,
            replayYear = replayBundle.replayYear,
            account = account,
        )

        AppPageSongMenus(
            shell = shell,
            viewModel = viewModel,
            actions = actions,
            playerRaised = playerRaised,
            songMenuBody = songMenuBody,
        )

        AppPlaylistPickersHost(
            shell = shell,
            viewModel = viewModel,
            signedIn = signedIn,
            offlinePlaylists = offlinePlaylists,
        )

        AppBrowseActionsHost(
            shell = shell,
            viewModel = viewModel,
            actions = actions,
            controller = controller,
            detail = detail,
            signedIn = signedIn,
            localPlaylists = localPlaylists,
            exportLocalPlaylist = exportLocalPlaylist,
        )

        AppOnboardingAndAuthOverlays(
            shell = shell,
            viewModel = viewModel,
            onboardingShown = onboardingShown,
            signedIn = signedIn,
            account = account,
        )

        AppChromeDialogsHost(
            shell = shell,
            viewModel = viewModel,
            controller = controller,
            onboardingComplete = onboardingComplete,
            updateNotice = updateNotice,
            detail = detail,
            activeLocalPage = activeLocalPage,
            detailListState = chrome.detailListState,
            isLocalArtistDetail = isLocalArtistDetail,
            songSort = chrome.songSort,
            folderSortOf = chrome.folderSortOf,
            folderViewTypeOf = chrome.folderViewTypeOf,
            localMusicScanMode = localMusicScanModeState.value,
            importLocalPlaylist = importLocalPlaylist,
            launchMediaPermission = launchMediaPermission,
            playerRaised = playerRaised,
        )
    }
}

@Composable
private fun AppBackHandlers(
    shell: AppShellState,
    canGoBack: Boolean,
    onGoBack: () -> Unit,
    replayDrawable: Boolean,
) {
    val modals = shell.chromeModals
    // Back handlers answer newest-registered first, so this exact order is the
    // precedence order from lowest (page stack) to highest (root alerts).
    BackHandler(enabled = canGoBack, onBack = onGoBack)
    BackHandler(enabled = replayDrawable && shell.replayStory != null && !shell.showReplayShare) { shell.replayStory = null }
    BackHandler(enabled = replayDrawable && shell.showReplayShare) { shell.showReplayShare = false }
    BackHandler(enabled = shell.showUpdateDialog) { shell.showUpdateDialog = false }
    BackHandler(enabled = modals.showListenBrainzLogin) { modals.showListenBrainzLogin = false }
    BackHandler(enabled = modals.discordDialog != null) { modals.discordDialog = null }
    BackHandler(enabled = modals.editingSource != null) { modals.editingSource = null }
    BackHandler(enabled = modals.choosingSourceQuality != null) { modals.choosingSourceQuality = null }
    BackHandler(enabled = modals.editingPartyServer) { modals.editingPartyServer = false }
    BackHandler(enabled = modals.editingSignatureApi) { modals.editingSignatureApi = false }
}
