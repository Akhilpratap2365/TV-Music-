package com.music.bitchord.ui.app

import android.Manifest
import android.app.Activity
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.session.MediaController
import com.music.bitchord.R
import com.music.bitchord.data.AppUpdateChecker
import com.music.bitchord.data.LocalArtwork
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.LocalLibraryIndex
import com.music.bitchord.data.OfflinePlaylist
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.canvas.AppleArtistArtRepository
import com.music.bitchord.data.canvas.keyColors
import com.music.bitchord.data.listentogether.JamInviteLink
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.HomeSections
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.hasYouTubeIdentity
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.LibraryViewType
import com.music.bitchord.data.settings.LocalMusicSort
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.data.settings.SongSort
import com.music.bitchord.data.spotify.LocalPlaylist
import com.music.bitchord.data.stats.ReplayPeriod
import com.music.bitchord.playback.PlayerDeepLink
import com.music.bitchord.playback.PlayerReads
import com.music.bitchord.playback.QueueScreenUndo
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.SearchSource
import com.music.bitchord.ui.components.BottomTab
import com.music.bitchord.ui.components.QueueActionNotice
import com.music.bitchord.ui.components.VolumeHud
import com.music.bitchord.ui.navigation.AppDestination
import com.music.bitchord.ui.navigation.AppRoute
import com.music.bitchord.ui.player.MusicVideoEngine
import com.music.bitchord.ui.replay.ReplayHeroCard
import com.music.bitchord.ui.replay.ReplayState
import com.music.bitchord.ui.replay.cards
import com.music.bitchord.ui.replay.rememberReplayState
import com.music.bitchord.ui.replay.year.ReplayYear
import com.music.bitchord.ui.replay.year.rememberReplayYear
import com.music.bitchord.ui.screens.ReplayYearBadge
import com.music.bitchord.ui.screens.detailSortKey
import com.music.bitchord.ui.screens.songSortForBrowseId
import com.music.bitchord.ui.theme.SystemBarIcons
import com.music.bitchord.ui.theme.rememberArtworkPalette
import kotlinx.coroutines.delay

@Stable
internal class AppShellLabels(
    val home: String,
    val explore: String,
    val library: String,
    val localMusic: String,
    val search: String,
    val history: String,
    val replay: String,
    val queue: String,
    val sharedLink: String,
    val openedFile: String,
    val hostOnlyMessage: String,
    val removedFromCacheMessage: String,
    val visibleTabIds: List<Int>,
    val selectedBarIndex: Int,
    val tabs: List<BottomTab>,
)

@Composable
internal fun rememberAppShellLabels(
    localOnly: Boolean,
    selectedTab: Int,
): AppShellLabels {
    val home = stringResource(R.string.home)
    val explore = stringResource(R.string.explore)
    val library = stringResource(R.string.library)
    val localMusic = stringResource(R.string.local_music)
    val search = stringResource(R.string.search)
    val history = stringResource(R.string.history)
    val replay = stringResource(R.string.replay)
    val queue = stringResource(R.string.queue)
    val sharedLink = stringResource(R.string.shared_link)
    val openedFile = stringResource(R.string.opened_file)
    val hostOnlyMessage = stringResource(R.string.listen_together_host_only_notice)
    val removedFromCacheMessage = stringResource(R.string.removed_from_cache)
    val tvRemoteEnabled by com.music.bitchord.data.settings.AppSettings.tvRemoteEnabled.collectAsStateWithLifecycle()
    val visibleTabIds = remember(localOnly, tvRemoteEnabled) {
        buildList {
            if (localOnly) {
                add(TAB_LOCAL); add(TAB_LIBRARY); add(TAB_SEARCH)
            } else {
                add(TAB_HOME); add(TAB_LIBRARY); add(TAB_LOCAL); add(TAB_SEARCH)
            }
            if (tvRemoteEnabled) add(TAB_REMOTE)
        }
    }
    val selectedBarIndex = visibleTabIds.indexOf(selectedTab).coerceAtLeast(0)
    val tabs = remember(localOnly, tvRemoteEnabled, home, library, localMusic, search) {
        buildBottomTabs(localOnly, home, library, localMusic, search, showRemote = tvRemoteEnabled)
    }
    return AppShellLabels(
        home = home,
        explore = explore,
        library = library,
        localMusic = localMusic,
        search = search,
        history = history,
        replay = replay,
        queue = queue,
        sharedLink = sharedLink,
        openedFile = openedFile,
        hostOnlyMessage = hostOnlyMessage,
        removedFromCacheMessage = removedFromCacheMessage,
        visibleTabIds = visibleTabIds,
        selectedBarIndex = selectedBarIndex,
        tabs = tabs,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Stable
internal class AppChromeScrollBundle(
    val detailSongSorts: Map<String, SongSort>,
    val songSort: SongSort,
    val folderSortOf: (String) -> LocalMusicSort,
    val folderViewTypeOf: (String) -> LibraryViewType,
    val currentListState: LazyListState,
    val homePull: PullToRefreshState,
    val explorePull: PullToRefreshState,
    val libraryPull: PullToRefreshState,
    val refreshing: Set<MainViewModel.Feed>,
    val currentFeed: MainViewModel.Feed?,
    val currentPull: PullToRefreshState?,
    val scrolled: Boolean,
    val replayListState: LazyListState,
    val replayScrolled: Boolean,
    val detailListState: LazyListState,
    val detailScrolled: Boolean,
    val isDetailVisible: Boolean,
    val chromePageColor: Color,
    val replayEntryId: Long?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberAppChromeScrollBundle(
    shell: AppShellState,
    viewModel: MainViewModel,
    route: AppRoute?,
    detail: DetailPage?,
    topDetail: DetailPage?,
    detailActiveShelf: HomeShelf?,
    selectedMoodGenre: MoodGenre?,
    isLocalDetail: Boolean,
    isLocalArtistDetail: Boolean,
): AppChromeScrollBundle {
    val detailSongSorts by AppSettings.detailSongSorts.collectAsStateWithLifecycle()
    val songSort = topDetail?.browseId?.let {
        songSortForBrowseId(detailSortKey(it, detailActiveShelf, isLocalArtistDetail), detailSongSorts)
    } ?: SongSort.DEFAULT
    val downloadedMusicSort by AppSettings.downloadedMusicSort.collectAsStateWithLifecycle()
    val localMusicSort by AppSettings.localMusicSort.collectAsStateWithLifecycle()
    val downloadedMusicViewType by AppSettings.downloadedMusicViewType.collectAsStateWithLifecycle()
    val localMusicViewType by AppSettings.localMusicViewType.collectAsStateWithLifecycle()
    val folderSortOf: (String) -> LocalMusicSort = { id ->
        if (id == "local:downloads") downloadedMusicSort else localMusicSort
    }
    val folderViewTypeOf: (String) -> LibraryViewType = { id ->
        val st = shell.localFolderStates[id]
        st?.viewTypes?.get(st.tab)
            ?: if (id == "local:downloads") downloadedMusicViewType else localMusicViewType
    }
    val currentListState = when {
        route == AppRoute.Explore && detail == null ->
            if (selectedMoodGenre == null) shell.exploreListState else shell.moodGenreListState
        route == AppRoute.Radio && detail == null -> shell.chromeModals.radioListState
        shell.selectedTab == TAB_HOME -> shell.homeListState
        shell.selectedTab == TAB_LIBRARY -> shell.libraryListState
        shell.selectedTab == TAB_LOCAL -> shell.localTabListState
        else -> shell.searchListState
    }
    val homePull = rememberPullToRefreshState()
    val explorePull = rememberPullToRefreshState()
    val libraryPull = rememberPullToRefreshState()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val currentFeed = when {
        route == AppRoute.Explore && detail == null && selectedMoodGenre == null -> MainViewModel.Feed.EXPLORE
        route == AppRoute.Radio && detail == null -> MainViewModel.Feed.MIXES
        route != null || detail != null -> null
        shell.selectedTab == TAB_HOME -> MainViewModel.Feed.HOME
        shell.selectedTab == TAB_LIBRARY -> MainViewModel.Feed.LIBRARY
        else -> null
    }
    val currentPull = when (currentFeed) {
        MainViewModel.Feed.HOME -> homePull
        MainViewModel.Feed.EXPLORE -> explorePull
        MainViewModel.Feed.LIBRARY -> libraryPull
        MainViewModel.Feed.MIXES -> explorePull
        null -> null
    }
    val detailTitleDrop = with(LocalDensity.current) { DETAIL_TITLE_DROP.toPx() }
    val scrolled by remember(currentListState, shell.selectedTab, route, detailTitleDrop) {
        derivedStateOf {
            val threshold = if (route == null && shell.selectedTab == TAB_LOCAL) detailTitleDrop else 24f
            currentListState.firstVisibleItemIndex > 0 ||
                currentListState.firstVisibleItemScrollOffset > threshold
        }
    }
    val replayEntryId = viewModel.navigator.entries.lastOrNull { it.route == AppRoute.Replay }?.id
    val replayListState = remember(replayEntryId, shell.replayLandingPage) { LazyListState() }
    val replayScrolled by remember(replayListState) {
        derivedStateOf {
            replayListState.firstVisibleItemIndex > 0 || replayListState.firstVisibleItemScrollOffset > 24
        }
    }
    val detailListState = topDetail?.browseId?.let { browseId ->
        shell.detailListStates.getOrPut(browseId) { LazyListState() }
    } ?: remember { LazyListState() }
    val detailScrolled by remember(detailListState, detailTitleDrop) {
        derivedStateOf {
            detailListState.firstVisibleItemIndex > 0 || detailListState.firstVisibleItemScrollOffset > detailTitleDrop
        }
    }
    val isDetailVisible = detail != null &&
        (detail.type == BrowseType.ALBUM ||
            detail.type == BrowseType.PLAYLIST ||
            detail.type == BrowseType.ARTIST ||
            isLocalArtistDetail) &&
        !isLocalDetail
    val detailPalette = rememberDetailChromePalette(topDetail)
    val chromePageColor = if (isDetailVisible) {
        if (isLocalArtistDetail) detailPalette.wash else detailPalette.background
    } else {
        MaterialTheme.colorScheme.background
    }
    return AppChromeScrollBundle(
        detailSongSorts = detailSongSorts,
        songSort = songSort,
        folderSortOf = folderSortOf,
        folderViewTypeOf = folderViewTypeOf,
        currentListState = currentListState,
        homePull = homePull,
        explorePull = explorePull,
        libraryPull = libraryPull,
        refreshing = refreshing,
        currentFeed = currentFeed,
        currentPull = currentPull,
        scrolled = scrolled,
        replayListState = replayListState,
        replayScrolled = replayScrolled,
        detailListState = detailListState,
        detailScrolled = detailScrolled,
        isDetailVisible = isDetailVisible,
        chromePageColor = chromePageColor,
        replayEntryId = replayEntryId,
    )
}

@Stable
internal class AppReplayBundle(
    val replay: ReplayState,
    val setReplayPeriod: (ReplayPeriod) -> Unit,
    val replayYear: ReplayYear?,
    val replayYearBadge: ReplayYearBadge?,
    val replayCards: List<ReplayHeroCard>,
)

@Composable
internal fun rememberAppReplayBundle(
    shell: AppShellState,
    route: AppRoute?,
    detail: DetailPage?,
    replayEntryId: Long?,
): AppReplayBundle {
    val context = LocalContext.current
    val replayOpen = route == AppRoute.Replay || shell.replayStory != null || shell.showReplayShare ||
        (shell.selectedTab == TAB_LIBRARY && detail == null && route == null)
    val replayPageOpen = replayEntryId != null || shell.replayStory != null || shell.showReplayShare
    val (replay, setReplayPeriod) = rememberReplayState(replayOpen, replayPageOpen)
    val replayYear = rememberReplayYear(active = shell.selectedTab == TAB_HOME || shell.yearStoryOpen)
    val replayYearDescription = replayYear?.let { stringResource(R.string.replay_year_open, it.year.toString()) }
    val replayYearBadge = remember(replayYear, replayYearDescription) {
        replayYear?.let { year ->
            ReplayYearBadge(
                year = year.year,
                artworkUrl = year.data.summary.songs.firstOrNull()?.song?.thumbnailUrl,
                contentDescription = replayYearDescription.orEmpty(),
                onOpen = { shell.yearStoryOpen = true },
            )
        }
    }
    val replayCards = remember(replay.summary) {
        replay.summary?.takeUnless { it.isEmpty }?.cards(context).orEmpty()
    }
    return AppReplayBundle(
        replay = replay,
        setReplayPeriod = setReplayPeriod,
        replayYear = replayYear,
        replayYearBadge = replayYearBadge,
        replayCards = replayCards,
    )
}

@Composable
internal fun rememberMediaPermissionStarter(
    shell: AppShellState,
    viewModel: MainViewModel,
): () -> Unit {
    val context = LocalContext.current
    val mediaPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val pending = shell.pendingLocalScan
        shell.pendingLocalScan = null
        if (granted) {
            if (pending != null) {
                viewModel.startLocalScanFolders(pending.first, pending.second, pending.third)
            } else {
                viewModel.refreshLocalLibraryIfConfigured()
            }
            viewModel.reloadLocalDetail("local:all")
            viewModel.reloadLocalDetail("local:downloads")
            viewModel.loadLibrarySongs()
        } else {
            Toast.makeText(context, context.getString(R.string.storage_required_read), Toast.LENGTH_SHORT).show()
        }
    }
    return { launcher.launch(mediaPermission) }
}

@Composable
internal fun rememberDetailChromePalette(topDetail: DetailPage?) = run {
    val meshEnabled by AppSettings.detailMeshBackground.collectAsStateWithLifecycle()
    val negativeRev by LocalArtwork.negativeCacheRevision.collectAsStateWithLifecycle()
    val appleArtVersion by AppleArtistArtRepository.updates.collectAsStateWithLifecycle()
    val detailApple = remember(topDetail?.browseId, topDetail?.type, appleArtVersion, meshEnabled) {
        if (!meshEnabled) null
        else topDetail?.takeIf { it.type == BrowseType.ARTIST }
            ?.let { AppleArtistArtRepository.cached(it.browseId) }
    }
    val detailFallbackArt = remember(topDetail?.browseId, topDetail?.thumbnailUrl, topDetail?.songs, meshEnabled, negativeRev) {
        if (!meshEnabled) null
        else topDetail?.thumbnailUrl?.takeIf {
            it.isNotBlank() && !LocalArtwork.isKnownMissing(it)
        } ?: (topDetail?.songs as? UiState.Success)?.data?.let(LocalGroups::bestCover)
    }
    rememberArtworkPalette(
        imageUrl = if (meshEnabled) (detailApple?.heroUrl ?: detailFallbackArt) else null,
        keyColors = if (meshEnabled) detailApple?.keyColors() else null,
    )
}

@Composable
internal fun rememberBackfilledPlayerSong(
    currentSong: Song?,
    playerShowing: Boolean,
    shell: AppShellState,
    queueIndex: Int,
): Song? {
    var links by remember { mutableStateOf<Song?>(null) }
    LaunchedEffect(currentSong?.videoId, playerShowing) {
        links = null
        shell.linksLoading = false
        if (!playerShowing) return@LaunchedEffect
        val current = currentSong ?: return@LaunchedEffect
        if (!current.hasYouTubeIdentity()) return@LaunchedEffect
        if (current.albumId != null && current.artistId != null) return@LaunchedEffect
        shell.linksLoading = true
        links = YtMusicRepository.trackLinks(current.videoId).getOrNull()
        shell.linksLoading = false
    }
    val playerSong = currentSong?.let { current ->
        val extra = links?.takeIf { it.videoId == current.videoId } ?: return@let current
        current.copy(
            artistId = current.artistId ?: extra.artistId,
            albumId = current.albumId ?: extra.albumId,
            albumName = current.albumName ?: extra.albumName,
        )
    }
    LaunchedEffect(playerSong) {
        if (playerSong != null &&
            shell.chromeModals.songActions?.videoId == playerSong.videoId &&
            (!shell.menuFromQueue || shell.menuQueueIndex == queueIndex)
        ) {
            shell.chromeModals.songActions = playerSong
        }
    }
    return playerSong
}

@Composable
internal fun AppShellLifecycleEffects(
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    controller: MediaController?,
    player: PlayerReads,
    hostActivity: Activity?,
    darkTheme: Boolean,
    appForeground: Boolean,
    onboardingVisible: Boolean,
    localOnly: Boolean,
    signedIn: Boolean,
    route: AppRoute?,
    visibleEntryPresent: Boolean,
    detail: DetailPage?,
    topDetail: DetailPage?,
    detailStack: List<DetailPage>,
    currentFeed: MainViewModel.Feed?,
    updateNotice: AppUpdateChecker.UpdateInfo?,
    nowPlayingLayout: NowPlayingLayout,
    savedDownloads: Map<String, String>,
    savedCollections: Map<String, *>,
    offlinePlaylists: List<OfflinePlaylist>,
    localPlaylists: List<LocalPlaylist>,
    webdavUrl: String,
    labels: AppShellLabels,
) {
    val context = LocalContext.current
    val navigator = viewModel.navigator

    SideEffect { VolumeHud.suppressed = shell.showNowPlaying }

    LaunchedEffect(shell.selectedTab) {
        if (shell.selectedTab == TAB_LOCAL) viewModel.refreshLocalLibraryIfConfigured()
    }
    LaunchedEffect(appForeground) {
        if (appForeground) viewModel.refreshTopPicksIfStale()
    }
    val openPlayerRequested by PlayerDeepLink.pending.collectAsStateWithLifecycle()
    LaunchedEffect(openPlayerRequested) {
        if (openPlayerRequested) {
            shell.showNowPlaying = true
            PlayerDeepLink.handled()
        }
    }
    LaunchedEffect(shell.listenTogetherAfterPlayer, shell.showNowPlaying) {
        if (shell.listenTogetherAfterPlayer && !shell.showNowPlaying) {
            withFrameNanos { }
            navigator.pushAll(AppRoute.Settings, AppRoute.ListenTogether)
            shell.listenTogetherAfterPlayer = false
        }
    }
    LaunchedEffect(appForeground) {
        if (!appForeground) {
            shell.leftForeground = true
        } else if (shell.leftForeground) {
            shell.leftForeground = false
            viewModel.onAppForegroundReturn(
                openBrowseId = detail?.browseId,
                onLibraryTab = detail == null && !visibleEntryPresent && shell.selectedTab == TAB_LIBRARY,
            )
        }
    }
    LaunchedEffect(detail?.browseId) {
        if (shell.reorderTarget?.effectiveBrowseId() != detail?.browseId) shell.reorderTarget = null
    }
    SystemBarIcons(
        dark = !darkTheme && !shell.showNowPlaying && route != AppRoute.Replay &&
            shell.replayStory == null && !onboardingVisible,
    )
    AppHomeShelvesSyncEffect(viewModel)

    LaunchedEffect(updateNotice) {
        if (updateNotice != null && !shell.updateDialogShown) {
            shell.updateDialogShown = true
            shell.showUpdateDialog = true
        }
    }
    LaunchedEffect(localOnly) {
        if (localOnly) {
            if (shell.selectedTab == TAB_HOME) shell.selectedTab = TAB_LOCAL
            val currentSource = viewModel.searchSource.value
            if (currentSource != SearchSource.LIBRARY) {
                shell.preLocalOnlySearchSource = currentSource
                viewModel.setSearchSource(SearchSource.LIBRARY)
            }
        } else {
            shell.preLocalOnlySearchSource?.let { prev ->
                if (viewModel.searchSource.value == SearchSource.LIBRARY) viewModel.setSearchSource(prev)
                shell.preLocalOnlySearchSource = null
            }
        }
    }
    LaunchedEffect(localOnly, route) {
        if (localOnly && (route == AppRoute.Explore || route == AppRoute.Radio)) {
            navigator.pop()
        }
    }
    val incomingJamInvite by JamInviteLink.pending.collectAsStateWithLifecycle()
    LaunchedEffect(incomingJamInvite) {
        val invite = incomingJamInvite ?: return@LaunchedEffect
        shell.activeJamInviteCode = invite.code
        shell.activeJamInviteServer = invite.serverUrl
        actions.dismissPlayer()
        shell.replayStory = null
        shell.showReplayShare = false
        shell.webSession = null
        navigator.reset(AppRoute.Settings, AppRoute.ListenTogether)
        JamInviteLink.handled()
    }
    LaunchedEffect(signedIn, shell.activeJamInviteCode) {
        if (signedIn && shell.activeJamInviteCode != null) {
            navigator.pushAll(AppRoute.Settings, AppRoute.ListenTogether)
        }
    }
    LaunchedEffect(viewModel) {
        LocalLibraryIndex.changes(context).collect { change ->
            LocalLibraryIndex.refreshIfConfigured(context, change.reason, change.uri)
        }
    }
    LocalDetailSyncEffects(
        topDetail = topDetail,
        savedDownloads = savedDownloads,
        savedCollections = savedCollections,
        offlinePlaylists = offlinePlaylists,
        localPlaylists = localPlaylists,
        webdavUrl = webdavUrl,
        viewModel = viewModel,
    )
    PlayerWindowEffects(
        showNowPlaying = shell.showNowPlaying,
        hasCurrentSong = player.song != null,
        nowPlayingLayout = nowPlayingLayout,
        hostActivity = hostActivity,
        showPlayerLayouts = shell.showPlayerLayoutsState,
        fullVideoMode = shell.fullVideoModeState,
        playerOrientationOverride = shell.playerOrientationOverrideState,
    )
    val queueUndo by QueueScreenUndo.notice.collectAsStateWithLifecycle()
    LaunchedEffect(queueUndo) {
        shell.queueUndoNotice = queueUndo?.let { notice ->
            shell.queueNoticeId += 1
            QueueActionNotice(shell.queueNoticeId, notice.message)
        }
    }
    LaunchedEffect(shell.queueNotice?.id) {
        val shown = shell.queueNotice ?: return@LaunchedEffect
        delay(3_000)
        if (shell.queueNotice?.id == shown.id) shell.queueNotice = null
    }
    DisposableEffect(controller) {
        MusicVideoEngine.attach(controller)
        onDispose { MusicVideoEngine.attach(null) }
    }
    AppLyricsLoaderEffect(
        song = player.song,
        durationMs = player.durationMs,
        viewModel = viewModel,
    )
    AppVersionSyncEffect(
        songVideoId = player.song?.videoId,
        shell = shell,
    )
    FullVideoModeEffect(
        fullVideoMode = shell.fullVideoModeState,
        fullVideoSearching = shell.fullVideoSearchingState,
        showNowPlaying = shell.showNowPlaying,
        appForeground = appForeground,
        controller = controller,
        switchingAudioVersion = shell.switchingAudioVersion,
        videoModeSong = player.song,
        queueIndex = player.queueIndex,
        convertedFromVideo = shell.convertedFromVideo,
        convertedAudioId = shell.convertedAudioId,
        versionContext = context,
        viewModel = viewModel,
        showQueueNotice = shell::showQueueNotice,
    )
    AppExternalLinkEffect(
        context = context,
        controller = controller,
        viewModel = viewModel,
        shell = shell,
        actions = actions,
        sharedLinkLabel = labels.sharedLink,
        searchLabel = labels.search,
        openedFileLabel = labels.openedFile,
    )
    LaunchedEffect(currentFeed) {
        if (currentFeed == MainViewModel.Feed.HOME) viewModel.onHomeShown()
        if (currentFeed == MainViewModel.Feed.LIBRARY) viewModel.onLibraryShown()
    }
    LaunchedEffect(detailStack.map { it.browseId }) {
        val open = detailStack.mapTo(HashSet()) { it.browseId }
        open.add("local:all")
        shell.detailListStates.keys.retainAll(open)
        shell.localFolderStates.keys.retainAll(open)
    }
    val livePageKeys = navigator.entries.map { AppDestination.Route(it).key } +
        detailStack.map { AppDestination.Release(it.browseId).key }
    LaunchedEffect(livePageKeys) {
        val gone = shell.pageKeysSeen.filter { it !in livePageKeys }
        gone.forEach(shell.pageStates::removeState)
        shell.pageKeysSeen.removeAll(gone.toSet())
    }
    LaunchedEffect(shell.yearStoryOpen) {
        if (shell.yearStoryOpen) controller?.pause()
    }
}

@Composable
private fun AppHomeShelvesSyncEffect(viewModel: MainViewModel) {
    val homeState by viewModel.home.collectAsStateWithLifecycle()
    LaunchedEffect(homeState) {
        val shelves = (homeState as? UiState.Success)?.data.orEmpty()
        AppSettings.rememberHomeShelves(
            shelves.filter(HomeSections::isRecurring).associate { HomeSections.key(it) to it.title },
        )
    }
}
