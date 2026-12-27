package com.music.bitchord.ui.app

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.session.MediaController
import com.music.bitchord.R
import com.music.bitchord.auth.DiscordOAuthFlow
import com.music.bitchord.auth.WebSessionMode
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.PlaylistSnapshotCache
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.InnertubeParser
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.model.Account
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.EntityType
import com.music.bitchord.data.model.HomeSections
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.data.model.SearchHistoryEntity
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.TopPick
import com.music.bitchord.data.model.TopPickKind
import com.music.bitchord.data.model.TrackMutationTarget
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.UserPlaylist
import com.music.bitchord.data.model.resolveMutationTarget
import com.music.bitchord.data.model.withoutVideos
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.LibraryViewType
import com.music.bitchord.data.settings.LocalMusicScanMode
import com.music.bitchord.data.settings.LocalMusicSort
import com.music.bitchord.data.settings.SongSort
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.spotify.LocalPlaylist
import com.music.bitchord.data.spotify.LocalPlaylistStore
import com.music.bitchord.data.spotify.SPOTIFY_PAGE_PREFIX
import com.music.bitchord.data.spotify.SpotifySnapshotCache
import com.music.bitchord.data.stats.ReplayPeriod
import com.music.bitchord.download.Downloads
import com.music.bitchord.download.SavedCollection
import com.music.bitchord.inPageOrder
import com.music.bitchord.playback.PlayerReads
import com.music.bitchord.playback.QueueShuffle
import com.music.bitchord.playback.QueueSource
import com.music.bitchord.playback.cast.CastController
import com.music.bitchord.playback.contextEntryKey
import com.music.bitchord.playback.syncPlaylistQueueReorder
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.SearchSource
import com.music.bitchord.ui.components.BrowseTarget
import com.music.bitchord.ui.components.GlassMotion
import com.music.bitchord.ui.components.LocalPlayingBarsMotion
import com.music.bitchord.ui.components.ReorderPlaylistPage
import com.music.bitchord.ui.components.backdrop.backdrops.LayerBackdrop
import com.music.bitchord.ui.components.backdrop.backdrops.layerBackdrop
import com.music.bitchord.ui.components.horizontalSafeInsets
import com.music.bitchord.ui.components.rememberRemoteArtworkUrl
import com.music.bitchord.ui.components.topBarHeight
import com.music.bitchord.ui.navigation.AppDestination
import com.music.bitchord.ui.navigation.AppRoute
import com.music.bitchord.ui.navigation.RouteEntry
import com.music.bitchord.ui.replay.ReplayHeroCard
import com.music.bitchord.ui.replay.ReplayState
import com.music.bitchord.ui.replay.ReplayStoryPage
import com.music.bitchord.ui.replay.ReplayScreen
import com.music.bitchord.ui.screens.AccountAndScrobblingScreen
import com.music.bitchord.ui.screens.DetailScreen
import com.music.bitchord.ui.screens.DiscordScreen
import com.music.bitchord.ui.screens.DriveBackupScreen
import com.music.bitchord.ui.screens.DriveDevicesScreen
import com.music.bitchord.ui.screens.EqualizerPresetPage
import com.music.bitchord.ui.screens.EqualizerScreen
import com.music.bitchord.ui.screens.ExploreScreen
import com.music.bitchord.ui.screens.HistoryScreen
import com.music.bitchord.ui.screens.HomeScreen
import com.music.bitchord.ui.screens.LibraryGridPage
import com.music.bitchord.ui.screens.LibraryReplayEntry
import com.music.bitchord.ui.screens.LibraryScreen
import com.music.bitchord.ui.screens.ListenTogetherScreen
import com.music.bitchord.ui.screens.LocalFolderHostCallbacks
import com.music.bitchord.ui.screens.MixesScreen
import com.music.bitchord.ui.screens.MoodGenrePlaylistsScreen
import com.music.bitchord.ui.screens.MoodGridPage
import com.music.bitchord.ui.screens.ReplayYearBadge
import com.music.bitchord.ui.screens.SearchScreen
import com.music.bitchord.ui.screens.SegmentedControl
import com.music.bitchord.ui.screens.SettingsChoicePage
import com.music.bitchord.ui.screens.SettingsScreen
import com.music.bitchord.ui.screens.SourcesScreen
import com.music.bitchord.ui.screens.SpotifyLibraryScreen
import com.music.bitchord.ui.screens.WearOsScreen
import com.music.bitchord.ui.screens.libraryDeviceItems
import com.music.bitchord.ui.screens.libraryLinks
import com.music.bitchord.ui.screens.rememberLocalFolderConfig
import com.music.bitchord.ui.screens.detailSortKey
import com.music.bitchord.ui.screens.songSortForBrowseId
import com.music.bitchord.ui.components.DownloadManagerPage
import com.music.bitchord.ui.theme.ArtworkPalette
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppPageHost(
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    player: PlayerReads,
    controller: MediaController?,
    windowWidth: Dp,
    windowHeight: Dp,
    appBackdrop: LayerBackdrop,
    reduceDynamicBlur: Boolean,
    glassActive: Boolean,
    glassSamplesBackdrop: Boolean,
    reducePlayerMotion: Boolean,
    artworkMotion: Boolean,
    localOnly: Boolean,
    signedIn: Boolean,
    account: Account?,
    visibleEntry: RouteEntry?,
    detail: DetailPage?,
    detailStack: List<DetailPage>,
    detailActiveShelf: HomeShelf?,
    localRootPage: DetailPage?,
    activeLocalPage: DetailPage?,
    selectedMoodGenre: MoodGenre?,
    refreshing: Set<MainViewModel.Feed>,
    homePull: PullToRefreshState,
    explorePull: PullToRefreshState,
    libraryPull: PullToRefreshState,
    listPadding: PaddingValues,
    replay: ReplayState,
    setReplayPeriod: (ReplayPeriod) -> Unit,
    replayCards: List<ReplayHeroCard>,
    replayYearBadge: ReplayYearBadge?,
    replayListState: LazyListState,
    detailSongSorts: Map<String, SongSort>,
    folderSortOf: (String) -> LocalMusicSort,
    folderViewTypeOf: (String) -> LibraryViewType,
    localMusicScanMode: LocalMusicScanMode,
    webdavUrl: String,
    savedCollections: Map<String, *>,
    offlinePlaylistGroups: List<com.music.bitchord.data.LocalGroup>,
    downloadedReleases: List<SavedCollection>,
    localPlaylistItems: List<ShelfItem>,
    importLocalPlaylist: () -> Unit,
    launchMediaPermission: () -> Unit,
    topPicks: List<TopPick>?,
    exploreLabel: String,
    historyLabel: String,
    replayLabel: String,
    searchLabel: String,
) {
    val navigator = viewModel.navigator
    LaunchedEffect(visibleEntry?.id, detail?.browseId, detailActiveShelf, shell.selectedTab) {
        GlassMotion.nav.moved()
    }
    val stackDepth = navigator.entries.count { it.route !is AppRoute.ArtistShelf } + detailStack.size
    AnimatedContent(
        targetState = when {
            visibleEntry != null -> AppDestination.Route(visibleEntry, depth = stackDepth)
            detail != null -> AppDestination.Release(detail.browseId, depth = stackDepth)
            else -> AppDestination.Tab(shell.selectedTab)
        },
        contentKey = { it.key },
        transitionSpec = { pageTransitionSpec(reducePlayerMotion) },
        modifier = mainContentModifier(
            artworkScroll = shell.artworkScroll,
            reduceDynamicBlur = reduceDynamicBlur,
            hazeState = shell.hazeState,
            glassActive = glassActive,
            glassSamplesBackdrop = glassSamplesBackdrop,
            appBackdrop = appBackdrop,
            navBarScroll = shell.navBarScroll,
        ),
        label = "content",
    ) { destination ->
        val key = destination.key
        val pageRoute = (destination as? AppDestination.Route)?.entry?.route
        val live = when {
            destination is AppDestination.Release ->
                detailStack.lastOrNull()?.takeIf { it.browseId == destination.browseId }
            (destination as? AppDestination.Tab)?.index == TAB_LOCAL ->
                localRootPage
            else -> null
        }
        val held = remember(key) { mutableStateOf(live) }
        if (live != null) held.value = live
        val page = held.value
        val pageDetailListState = if ((destination as? AppDestination.Tab)?.index == TAB_LOCAL) {
            shell.localTabListState
        } else {
            remember(key) {
                shell.detailListStates.getOrPut(key) { LazyListState() }
            }
        }
        PageDestinationSlot(
            barsMotion = artworkMotion && transition.targetState == EnterExitState.Visible,
            destination = destination,
            pageRoute = pageRoute,
            key = key,
            pageKeysSeen = shell.pageKeysSeen,
            pageStates = shell.pageStates,
        ) {
            when {
                pageRoute != null -> AppRoutePage(
                    pageRoute = pageRoute,
                    shell = shell,
                    viewModel = viewModel,
                    actions = actions,
                    player = player,
                    windowWidth = windowWidth,
                    windowHeight = windowHeight,
                    signedIn = signedIn,
                    account = account,
                    selectedMoodGenre = selectedMoodGenre,
                    refreshing = refreshing,
                    explorePull = explorePull,
                    listPadding = listPadding,
                    replay = replay,
                    setReplayPeriod = setReplayPeriod,
                    replayListState = replayListState,
                    historyLabel = historyLabel,
                    replayLabel = replayLabel,
                )
                page != null -> AppReleaseDetailPage(
                    page = page,
                    shell = shell,
                    viewModel = viewModel,
                    actions = actions,
                    player = player,
                    controller = controller,
                    windowWidth = windowWidth,
                    windowHeight = windowHeight,
                    signedIn = signedIn,
                    activeLocalPage = activeLocalPage,
                    detailActiveShelf = detailActiveShelf,
                    pageDetailListState = pageDetailListState,
                    detailSongSorts = detailSongSorts,
                    folderSortOf = folderSortOf,
                    folderViewTypeOf = folderViewTypeOf,
                    localMusicScanMode = localMusicScanMode,
                    webdavUrl = webdavUrl,
                    savedCollections = savedCollections,
                    offlinePlaylistGroups = offlinePlaylistGroups,
                    importLocalPlaylist = importLocalPlaylist,
                    launchMediaPermission = launchMediaPermission,
                    listPadding = listPadding,
                )
                else -> AppTabPage(
                    tabIndex = (destination as? AppDestination.Tab)?.index ?: shell.selectedTab,
                    shell = shell,
                    viewModel = viewModel,
                    actions = actions,
                    player = player,
                    windowHeight = windowHeight,
                    localOnly = localOnly,
                    signedIn = signedIn,
                    account = account,
                    refreshing = refreshing,
                    homePull = homePull,
                    libraryPull = libraryPull,
                    listPadding = listPadding,
                    topPicks = topPicks,
                    artworkMotion = artworkMotion,
                    replay = replay,
                    replayCards = replayCards,
                    replayYearBadge = replayYearBadge,
                    downloadedReleases = downloadedReleases,
                    localPlaylistItems = localPlaylistItems,
                    exploreLabel = exploreLabel,
                    searchLabel = searchLabel,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppRoutePage(
    pageRoute: AppRoute,
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    player: PlayerReads,
    windowWidth: Dp,
    windowHeight: Dp,
    signedIn: Boolean,
    account: Account?,
    selectedMoodGenre: MoodGenre?,
    refreshing: Set<MainViewModel.Feed>,
    explorePull: PullToRefreshState,
    listPadding: PaddingValues,
    replay: ReplayState,
    setReplayPeriod: (ReplayPeriod) -> Unit,
    replayListState: LazyListState,
    historyLabel: String,
    replayLabel: String,
) {
    when {
        pageRoute == AppRoute.History -> {
            val historyState by viewModel.history.collectAsStateWithLifecycle()
            HistoryScreen(
                state = historyState,
                listState = shell.historyListState,
                currentSong = player.song,
                isPlaying = player.isPlaying,
                onSongClick = { songs, index ->
                    actions.playFrom(songs, index, QueueSource(historyLabel, PlaybackSourceType.HISTORY))
                },
                onSongLongPress = { song ->
                    shell.menuFromHistory = true
                    shell.openSongMenu(song)
                },
                onSongSwipe = actions::onSongSwipe,
                onRetry = viewModel::loadHistory,
                contentPadding = listPadding,
                floatingBarsHeightPx = { railBarsPx(windowWidth, windowHeight, shell.floatingBarsHeight.intValue) },
            )
        }
        pageRoute is AppRoute.LibraryShowAll -> {
            val context = LocalContext.current
            val libraryState by viewModel.library.collectAsStateWithLifecycle()
            val appMode by AppSettings.appMode.collectAsStateWithLifecycle()
            val localOnlyMode = appMode == com.music.bitchord.data.settings.AppMode.LOCAL_ONLY
            val routeShelf = pageRoute.shelf
            val shelf = remember(routeShelf, libraryState) {
                val liveLibraryShelf = (libraryState as? UiState.Success)?.data?.shelves
                    ?.firstOrNull { it.title == routeShelf.title }
                when {
                    liveLibraryShelf != null -> liveLibraryShelf
                    routeShelf.title == YtMusicRepository.PLAYLISTS_SHELF && libraryState is UiState.Success ->
                        HomeShelf(routeShelf.title, emptyList())
                    else -> routeShelf
                }
            }
            val libraryShelfSorts by AppSettings.libraryShelfSorts.collectAsStateWithLifecycle()
            val shelfQuery = androidx.compose.runtime.saveable.rememberSaveable(shelf.title) {
                androidx.compose.runtime.mutableStateOf("")
            }
            androidx.compose.runtime.LaunchedEffect(shell.detailSearching) {
                if (!shell.detailSearching && shelfQuery.value.isNotEmpty()) shelfQuery.value = ""
            }
            if (shell.detailSearching) {
                androidx.activity.compose.BackHandler { shell.detailSearching = false }
            }
            LibraryGridPage(
                shelf = shelf,
                gridState = shell.libraryShowAllGridState,
                onItemClick = actions::onLibraryItemClick,
                onItemLongPress = actions::onBrowseLongPress,
                onNewPlaylist = if (shelf.title == YtMusicRepository.PLAYLISTS_SHELF) {
                    {
                        when {
                            signedIn -> shell.creatingPlaylist = true
                            localOnlyMode -> shell.creatingOfflinePlaylist = true
                            else -> {
                                Toast.makeText(context, R.string.sign_in_youtube_music, Toast.LENGTH_SHORT).show()
                                shell.webSession = WebSessionMode.SIGN_IN
                            }
                        }
                    }
                } else {
                    null
                },
                sortOverride = libraryShelfSorts[shelf.title.trim()],
                searching = shell.detailSearching,
                query = shelfQuery.value,
                onQueryChange = { shelfQuery.value = it },
                onCloseSearch = { shell.detailSearching = false },
                contentPadding = listPadding,
            )
        }
        pageRoute == AppRoute.Moods -> MoodGridPage(
            gridState = shell.moodsGridState,
            onClick = actions::playMood,
            contentPadding = listPadding,
        )
        pageRoute == AppRoute.Explore -> ExploreRoutePage(
            shell = shell,
            viewModel = viewModel,
            actions = actions,
            selectedMoodGenre = selectedMoodGenre,
            refreshing = MainViewModel.Feed.EXPLORE in refreshing,
            explorePull = explorePull,
            listPadding = listPadding,
        )
        pageRoute == AppRoute.Radio -> RadioRoutePage(
            viewModel = viewModel,
            signedIn = signedIn,
            account = account,
            listState = shell.chromeModals.radioListState,
            refreshing = MainViewModel.Feed.MIXES in refreshing,
            onItemLongPress = actions::onShelfLongPress,
            onSignIn = { shell.webSession = WebSessionMode.SIGN_IN },
            contentPadding = listPadding,
        )
        pageRoute == AppRoute.Replay -> ReplayScreen(
            state = replay,
            holder = account?.name.orEmpty(),
            onPeriodChange = setReplayPeriod,
            onOpenStory = { shell.replayStory = it },
            onPlaySong = { song ->
                actions.playRadio(song, QueueSource(replayLabel, PlaybackSourceType.REPLAY))
            },
            onOpenArtist = { id, name -> actions.openByName(id, name, null, BrowseType.ARTIST) },
            onOpenAlbum = { id, title, artist, art -> actions.openByName(id, title, artist, BrowseType.ALBUM, art) },
            onShare = {
                shell.replaySharePage = null
                shell.showReplayShare = true
            },
            contentPadding = listPadding,
            listState = replayListState,
            landingPage = shell.replayLandingPage,
        )
        isSettingsOrIntegrationRoute(pageRoute) -> {
            val selectedChannelName by viewModel.selectedChannelName.collectAsStateWithLifecycle()
            SettingsAndIntegrationRoute(
                pageRoute = pageRoute,
                viewModel = viewModel,
                chromeModals = shell.chromeModals,
                player = player,
                windowWidth = windowWidth,
                windowHeight = windowHeight,
                signedIn = signedIn,
                account = account,
                selectedChannelName = selectedChannelName,
                activeJamInviteCode = shell.activeJamInviteCode,
                activeJamInviteServer = shell.activeJamInviteServer,
                onClearJamInvite = {
                    shell.activeJamInviteCode = null
                    shell.activeJamInviteServer = null
                },
                onSignIn = {
                    viewModel.navigator.clear()
                    shell.webSession = WebSessionMode.SIGN_IN
                },
                onOpenReplay = {
                    shell.replayLandingPage = ReplayStoryPage.INTRO
                    viewModel.navigator.push(AppRoute.Replay)
                },
                contentPadding = listPadding,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExploreRoutePage(
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    selectedMoodGenre: MoodGenre?,
    refreshing: Boolean,
    explorePull: PullToRefreshState,
    listPadding: PaddingValues,
) {
    val exploreState by viewModel.explore.collectAsStateWithLifecycle()
    val exploreReleases by viewModel.exploreReleases.collectAsStateWithLifecycle()
    val moodGenreShelves by viewModel.moodGenreShelves.collectAsStateWithLifecycle()
    selectedMoodGenre?.let { category ->
        MoodGenrePlaylistsScreen(
            title = category.title,
            state = moodGenreShelves,
            listState = shell.moodGenreListState,
            onItemClick = { item ->
                item.videoId?.let { videoId ->
                    actions.playRadio(
                        Song(
                            videoId = videoId,
                            title = item.title,
                            artist = InnertubeParser.artistFromSubtitle(item.subtitle),
                            thumbnailUrl = item.thumbnailUrl,
                            isVideo = item.isVideo,
                        ),
                        QueueSource(category.title, PlaybackSourceType.EXPLORE, category.browseId),
                    )
                } ?: item.browseId?.let { browseId ->
                    viewModel.openDetail(
                        browseId = browseId,
                        title = item.title,
                        subtitle = item.subtitle,
                        thumbnailUrl = item.thumbnailUrl,
                    )
                }
            },
            onRetry = { viewModel.openMoodGenre(category) },
            contentPadding = listPadding,
        )
    } ?: ExploreScreen(
        state = exploreState,
        newReleases = exploreReleases,
        onReleaseClick = { release ->
            release.browseId?.let { viewModel.openDetail(it, release.title, release.subtitle, release.thumbnailUrl) }
        },
        listState = shell.exploreListState,
        onCategoryClick = viewModel::openMoodGenre,
        onRetry = viewModel::loadExplore,
        refreshing = refreshing,
        onRefresh = { viewModel.refresh(MainViewModel.Feed.EXPLORE) },
        pullState = explorePull,
        contentPadding = listPadding,
    )
}

@Composable
private fun AppReleaseDetailPage(
    page: DetailPage,
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    player: PlayerReads,
    controller: MediaController?,
    windowWidth: Dp,
    windowHeight: Dp,
    signedIn: Boolean,
    activeLocalPage: DetailPage?,
    detailActiveShelf: HomeShelf?,
    pageDetailListState: LazyListState,
    detailSongSorts: Map<String, SongSort>,
    folderSortOf: (String) -> LocalMusicSort,
    folderViewTypeOf: (String) -> LibraryViewType,
    localMusicScanMode: LocalMusicScanMode,
    webdavUrl: String,
    savedCollections: Map<String, *>,
    offlinePlaylistGroups: List<com.music.bitchord.data.LocalGroup>,
    importLocalPlaylist: () -> Unit,
    launchMediaPermission: () -> Unit,
    listPadding: PaddingValues,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val navigator = viewModel.navigator
    val releaseLibrary by viewModel.releaseLibrary.collectAsStateWithLifecycle()

    val folder = if (page.browseId.isDeviceFolder()) {
        rememberLocalFolderConfig(
            context = context,
            scope = scope,
            page = page,
            localFolderStates = shell.localFolderStates,
            savedCollections = savedCollections,
            offlinePlaylistGroups = offlinePlaylistGroups,
            localMusicScanMode = localMusicScanMode,
            webdavUrl = webdavUrl,
            folderSort = folderSortOf(page.browseId),
            folderViewType = folderViewTypeOf(page.browseId),
            viewModel = viewModel,
            callbacks = LocalFolderHostCallbacks(
                openBrowseMenu = shell::openBrowseMenu,
                uploadToWebDav = actions::uploadToWebDav,
                downloadFromCache = actions::downloadFromCache,
                removeFromCache = actions::removeFromCache,
                onCreateOfflinePlaylist = { shell.creatingOfflinePlaylist = true },
                importLocalPlaylist = importLocalPlaylist,
                onRequestAllFoldersScanPermission = {
                    shell.pendingLocalScan = Triple(
                        LocalMusicScanMode.ALL_FOLDERS,
                        AppSettings.localMusicFolders.value,
                        AppSettings.localMusicExcludedFolders.value,
                    )
                    launchMediaPermission()
                },
                onOpenFolderPicker = { shell.showLocalFolderPicker = true },
                playSongsNext = actions::playSongsNext,
                addSongsToQueue = actions::addSongsToQueue,
                onOpenDownloadsPlaylistPicker = actions::openBulkPlaylistPicker,
                onOpenOfflinePlaylistPicker = { sel -> shell.offlinePlaylistTarget = sel },
                playFrom = { songs, idx, src -> actions.playFrom(songs, idx, src) },
                showQueueNotice = shell::showQueueNotice,
            ),
        )
    } else {
        null
    }
    val withAlbum: (Song) -> Song = { song ->
        if (page.type == BrowseType.ALBUM) {
            song.copy(albumName = song.albumName ?: page.title)
        } else {
            song
        }
    }
    val playDetailSongs: (List<Song>, Int) -> Unit = { songs, index ->
        playDetailPageSongs(
            page = page,
            songs = songs,
            index = index,
            withAlbum = withAlbum,
            viewModel = viewModel,
            actions = actions,
        )
    }
    val reordering = shell.reorderTarget?.takeIf { it.effectiveBrowseId() == page.browseId }
    val artistAllSongsLoading by viewModel.artistAllSongsLoading.collectAsStateWithLifecycle()
    DetailScreen(
        page = page,
        currentSong = player.song,
        isPlaying = player.isPlaying,
        listState = pageDetailListState,
        activeShelf = detailActiveShelf,
        onActiveShelfChange = { shelf ->
            if (shelf != null) navigator.push(AppRoute.ArtistShelf(page.browseId, shelf))
            else navigator.pop()
        },
        allArtistSongsLoading = page.browseId in artistAllSongsLoading,
        onLoadAllArtistSongs = { viewModel.loadAllArtistSongs(page.browseId) },
        onSongClick = playDetailSongs,
        onSongLongPress = { shell.openSongMenu(withAlbum(it)) },
        onSongSwipe = { actions.onSongSwipe(withAlbum(it)) },
        onPlay = { songs ->
            if (songs.isNotEmpty()) {
                QueueShuffle.disableForNextQueue()
                playDetailSongs(songs, 0)
            }
        },
        onShuffle = { songs ->
            if (songs.isNotEmpty()) {
                QueueShuffle.enableForNextQueue()
                playDetailSongs(songs, songs.indices.random())
            }
        },
        onSectionItemClick = { item ->
            val video = actions.shelfSong(item)?.takeIf { item.browseId == null }
            if (video != null) {
                actions.playRadio(video, QueueSource(page.title, PlaybackSourceType.BROWSE, page.browseId))
            } else {
                item.browseId?.let { id ->
                    viewModel.openDetail(
                        browseId = id,
                        title = item.title,
                        subtitle = item.subtitle,
                        thumbnailUrl = item.thumbnailUrl,
                        type = BrowseType.ALBUM,
                    )
                }
            }
        },
        onSectionItemLongPress = actions::onShelfLongPress,
        searching = shell.detailSearching && page.browseId == activeLocalPage?.browseId,
        onSearchingChange = { shell.detailSearching = it },
        onArtistClick = { id, name -> viewModel.openDetail(id, name, "Artist", null, BrowseType.ARTIST) },
        onAddSuggested = { song -> viewModel.addSuggestedSong(page.browseId, song) },
        onToggleLibrary = if (signedIn) { { viewModel.toggleLibrary(page.browseId) } } else null,
        onToggleSubscription = if (signedIn) { { viewModel.toggleSubscription(page.browseId) } } else null,
        releaseLibrary = releaseLibrary,
        onLoadReleaseLibrary = viewModel::loadReleaseLibrary,
        onToggleReleaseLibrary = if (signedIn) viewModel::toggleReleaseLibrary else null,
        songSort = songSortForBrowseId(
            detailSortKey(
                browseId = page.browseId,
                activeShelf = detailActiveShelf,
                isLocalArtist = LocalGroups.isArtist(page.browseId),
            ),
            detailSongSorts,
        ),
        folder = folder,
        contentPadding = listPadding,
        floatingBarsHeightPx = { railBarsPx(windowWidth, windowHeight, shell.floatingBarsHeight.intValue) },
        onRefreshPlaylist = if (
            PlaylistSnapshotCache.isPlaylist(page.browseId) ||
            SpotifySnapshotCache.isSpotifyPlaylist(page.browseId)
        ) {
            { viewModel.refreshPlaylist(page.browseId) }
        } else null,
        onOpenLocalGroup = { group ->
            if (group.songs.isEmpty()) {
                viewModel.openDetail(
                    browseId = group.browseId,
                    title = group.title,
                    subtitle = group.subtitle,
                    thumbnailUrl = group.thumbnailUrl,
                    type = group.type,
                )
            } else {
                viewModel.openLocalGroup(group)
            }
        },
        onLocalGroupLongPress = { group ->
            shell.openBrowseMenu(
                BrowseTarget(
                    browseId = group.browseId,
                    title = group.title,
                    subtitle = group.subtitle,
                    thumbnailUrl = group.thumbnailUrl,
                    type = group.type,
                    songs = group.songs,
                    downloadId = group.downloadId,
                ),
            )
        },
        reorder = if (reordering != null) {
            { palette ->
                DetailReorderContent(
                    reordering = reordering,
                    reorderEntries = shell.reorderEntries,
                    reorderSaving = shell.reorderSaving,
                    palette = palette,
                    bottomPadding = listPadding.calculateBottomPadding(),
                    viewModel = viewModel,
                    onSetSaving = { shell.reorderSaving = it },
                    onClearIfSame = { if (shell.reorderTarget == reordering) shell.reorderTarget = null },
                    onClose = { shell.reorderTarget = null },
                    onNotice = shell::showQueueNotice,
                    onReordered = { browseId, ordered ->
                        controller?.syncPlaylistQueueReorder(browseId, ordered.map { it.videoId })
                    },
                )
            }
        } else {
            null
        },
    )
}

private fun playDetailPageSongs(
    page: DetailPage,
    songs: List<Song>,
    index: Int,
    withAlbum: (Song) -> Song,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
) {
    if (ListenTogether.state.value.controlsLocked) {
        actions.refusedByHost()
        return
    }
    val source = QueueSource(page.title, PlaybackSourceType.BROWSE, page.browseId)
    val selected = songs.getOrNull(index)
    val canUseBounded = (page.type == BrowseType.ALBUM || page.type == BrowseType.PLAYLIST) &&
        !page.browseId.startsWith("local:") &&
        !CastController.state.value.casting
    val useBounded = if (canUseBounded) {
        val pageKeys = (page.songs as? UiState.Success)?.data.orEmpty().map { it.contextEntryKey() }
        selected?.contextEntryKey()?.let(pageKeys.toHashSet()::contains) == true &&
            inPageOrder(songs.map { it.contextEntryKey() }, pageKeys)
    } else {
        false
    }
    val latestPage = if (useBounded) viewModel.takePlaybackContext(page.browseId) else null
    val latestSongs = latestPage
        ?.let { (it.songs as? UiState.Success)?.data.orEmpty() }
        ?.let { if (page.type == BrowseType.ALBUM) it.map(withAlbum) else it }
        ?.takeIf { it.isNotEmpty() }
    val selectedKey = selected?.contextEntryKey()
    val matchedLatestIndex = if (latestSongs != null && selectedKey != null) {
        if (latestSongs.getOrNull(index)?.contextEntryKey() == selectedKey) {
            index
        } else {
            latestSongs.indexOfFirst { it.contextEntryKey() == selectedKey }.takeIf { it >= 0 }
        }
    } else {
        null
    }
    // Only bind latestSongs when the tapped song is actually found in it; otherwise
    // keep the displayed songs list so raw index fallback never starts a different song.
    val queue = if (latestSongs != null && matchedLatestIndex != null) {
        latestSongs
    } else {
        if (page.type == BrowseType.ALBUM) songs.map(withAlbum) else songs
    }
    if (queue.isEmpty()) return
    val queueIndex = matchedLatestIndex ?: index
    actions.playFrom(
        queue,
        queueIndex.coerceIn(queue.indices),
        source,
        boundedContext = useBounded && (latestSongs == null || matchedLatestIndex != null),
        continuationToken = latestPage?.continuation ?: page.continuation,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppTabPage(
    tabIndex: Int,
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    player: PlayerReads,
    windowHeight: Dp,
    localOnly: Boolean,
    signedIn: Boolean,
    account: Account?,
    refreshing: Set<MainViewModel.Feed>,
    homePull: PullToRefreshState,
    libraryPull: PullToRefreshState,
    listPadding: PaddingValues,
    topPicks: List<TopPick>?,
    artworkMotion: Boolean,
    replay: ReplayState,
    replayCards: List<ReplayHeroCard>,
    replayYearBadge: ReplayYearBadge?,
    downloadedReleases: List<SavedCollection>,
    localPlaylistItems: List<ShelfItem>,
    exploreLabel: String,
    searchLabel: String,
) {
    val activeSource by com.music.bitchord.data.settings.AppMusicSourceStore.activeSource.collectAsStateWithLifecycle()
    val useExternalFeed = activeSource != com.music.bitchord.data.settings.AppMusicSource.YOUTUBE_MUSIC
    when (tabIndex) {
        TAB_HOME -> if (useExternalFeed) {
            com.music.bitchord.ui.sources.MobileSourceHomeScreen(
                source = activeSource,
                contentPadding = listPadding,
                onPlaySongs = { songs, idx ->
                    actions.playFrom(songs, idx, QueueSource(activeSource.label, PlaybackSourceType.HOME))
                },
                onOpenSpotifyImporter = { viewModel.navigator.push(AppRoute.Spotify) },
                onNotice = { shell.showQueueNotice(it) },
            )
        } else {
            HomeTabContent(
                shell = shell,
                viewModel = viewModel,
                actions = actions,
                player = player,
                windowHeight = windowHeight,
                signedIn = signedIn,
                account = account,
                refreshing = MainViewModel.Feed.HOME in refreshing,
                homePull = homePull,
                listPadding = listPadding,
                topPicks = topPicks,
                artworkMotion = artworkMotion,
                replayYearBadge = replayYearBadge,
                exploreLabel = exploreLabel,
            )
        }
        TAB_REMOTE -> com.music.bitchord.ui.remote.TvRemoteTabScreen(
            contentPadding = listPadding,
        )
        TAB_SEARCH -> if (useExternalFeed) {
            com.music.bitchord.ui.sources.MobileSourceSearchScreen(
                source = activeSource,
                contentPadding = listPadding,
                onPlaySongs = { songs, idx ->
                    actions.playFrom(songs, idx, QueueSource(activeSource.label, PlaybackSourceType.SEARCH))
                },
                onNotice = { shell.showQueueNotice(it) },
            )
        } else {
            SearchTabContent(
                shell = shell,
                viewModel = viewModel,
                actions = actions,
                player = player,
                localOnly = localOnly,
                listPadding = listPadding,
                searchLabel = searchLabel,
            )
        }
        else -> if (useExternalFeed) {
            com.music.bitchord.ui.sources.MobileSourceLibraryScreen(
                source = activeSource,
                contentPadding = listPadding,
                onPlaySongs = { songs, idx ->
                    actions.playFrom(songs, idx, QueueSource(activeSource.label, PlaybackSourceType.BROWSE))
                },
                onOpenSpotifyImporter = { viewModel.navigator.push(AppRoute.Spotify) },
                onNotice = { shell.showQueueNotice(it) },
            )
        } else {
            LibraryTabContent(
                shell = shell,
                viewModel = viewModel,
                actions = actions,
                localOnly = localOnly,
                signedIn = signedIn,
                account = account,
                refreshing = MainViewModel.Feed.LIBRARY in refreshing,
                libraryPull = libraryPull,
                listPadding = listPadding,
                replay = replay,
                replayCards = replayCards,
                downloadedReleases = downloadedReleases,
                localPlaylistItems = localPlaylistItems,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeTabContent(
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    player: PlayerReads,
    windowHeight: Dp,
    signedIn: Boolean,
    account: Account?,
    refreshing: Boolean,
    homePull: PullToRefreshState,
    listPadding: PaddingValues,
    topPicks: List<TopPick>?,
    artworkMotion: Boolean,
    replayYearBadge: ReplayYearBadge?,
    exploreLabel: String,
) {
    val homeState by viewModel.home.collectAsStateWithLifecycle()
    val hideHomeVideos by AppSettings.hideHomeVideos.collectAsStateWithLifecycle()
    val homeSections by AppSettings.homeSectionOverrides.collectAsStateWithLifecycle()
    val visibleHomeState = remember(homeState, hideHomeVideos, homeSections) {
        val loaded = homeState as? UiState.Success
        if (loaded == null) {
            homeState
        } else {
            val source = if (hideHomeVideos) loaded.data.withoutVideos() else loaded.data
            UiState.Success(HomeSections.arrange(source, homeSections))
        }
    }
    val homeLoadingMore by viewModel.homeLoadingMore.collectAsStateWithLifecycle()
    val homeRecentlyPlayedLoading by viewModel.homeRecentlyPlayedLoading.collectAsStateWithLifecycle()
    val topPicksLoading by viewModel.topPicksLoading.collectAsStateWithLifecycle()
    val navigator = viewModel.navigator

    HomeScreen(
        state = visibleHomeState,
        listState = shell.homeListState,
        currentSong = player.song,
        isPlaying = player.isPlaying,
        title = stringResource(R.string.listen_now),
        signedIn = signedIn,
        onSignIn = { shell.webSession = WebSessionMode.SIGN_IN },
        onItemClick = { item, shelfTitle ->
            val song = actions.shelfSong(item)
            val browseId = item.browseId
            when {
                song != null -> actions.playRadio(song, QueueSource(shelfTitle, PlaybackSourceType.HOME))
                browseId != null -> viewModel.openDetail(
                    browseId = browseId,
                    title = item.title,
                    subtitle = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                )
            }
        },
        onItemLongPress = actions::onShelfLongPress,
        onRetry = viewModel::loadHome,
        refreshing = refreshing,
        onRefresh = { viewModel.refresh(MainViewModel.Feed.HOME) },
        pullState = homePull,
        contentPadding = listPadding,
        onLoadMore = viewModel::loadMoreHome,
        loadingMore = homeLoadingMore,
        recentlyPlayedLoading = homeRecentlyPlayedLoading && HomeSections.visible(HomeSections.RECENTS, homeSections),
        topPicks = topPicks,
        topPicksLoading = topPicksLoading,
        listenerName = account?.name,
        homeSections = homeSections,
        featuredHeightLimit = minOf(
            windowHeight * 0.56f,
            (windowHeight - listPadding.calculateTopPadding() -
                listPadding.calculateBottomPadding() - 100.dp).coerceAtLeast(140.dp),
        ),
        onTopPickClick = { pick, label ->
            if (pick.kind == TopPickKind.CONTINUE_LISTENING) {
                if (player.isPlaying) shell.showNowPlaying = true else actions.togglePlayPause()
            } else {
                actions.openTopPick(pick, label)
            }
        },
        onMoodClick = if (HomeSections.visible(HomeSections.MOODS, homeSections)) actions::playMood else null,
        onMoodsShowAll = { navigator.push(AppRoute.Moods) },
        exploreTitle = exploreLabel,
        onExploreClick = {
            viewModel.closeMoodGenre()
            navigator.push(AppRoute.Explore)
            viewModel.onExploreShown()
        },
        radioTitle = stringResource(R.string.radio),
        onRadioClick = {
            navigator.push(AppRoute.Radio)
            viewModel.onMixesShown()
        },
        artworkMotion = artworkMotion,
        replayYear = replayYearBadge,
        onTopPickLongPress = { pick ->
            handleTopPickLongPress(pick, player.song, shell::openSongMenu, shell::openBrowseMenu)
        },
    )
}

@Composable
private fun SearchTabContent(
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    player: PlayerReads,
    localOnly: Boolean,
    listPadding: PaddingValues,
    searchLabel: String,
) {
    val context = LocalContext.current
    val signedIn by viewModel.signedIn.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val searchSource by viewModel.searchSource.collectAsStateWithLifecycle()
    val libraryResults by viewModel.libraryResults.collectAsStateWithLifecycle()
    val addonResults by viewModel.addonResults.collectAsStateWithLifecycle()
    val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()
    val searchSuggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    val typeaheadResults by viewModel.typeaheadResults.collectAsStateWithLifecycle()
    val addonHistory by viewModel.addonSearchHistory.collectAsStateWithLifecycle()
    val searchLoadingMore by viewModel.searchLoadingMore.collectAsStateWithLifecycle()
    val searchScrollReset by viewModel.searchScrollReset.collectAsStateWithLifecycle()
    val addonCeiling = AppSettings.ceilingFor(
        wifi = AppSettings.audioQualityWifi.collectAsStateWithLifecycle().value,
        cellular = AppSettings.audioQualityCellular.collectAsStateWithLifecycle().value,
        metered = AppSettings.meteredConnection.collectAsStateWithLifecycle().value,
        override = AppSettings.streamCeilingOverride.collectAsStateWithLifecycle().value,
    )

    SearchScreen(
        query = query,
        onQueryChange = viewModel::onQueryChange,
        filter = filter,
        currentSong = player.song,
        isPlaying = player.isPlaying,
        onFilterChange = viewModel::onFilterChange,
        results = results,
        loadingMore = searchLoadingMore,
        onLoadMore = viewModel::loadMoreSearchResults,
        listState = shell.searchListState,
        scrollResetTrigger = searchScrollReset,
        focusRequested = shell.searchFocusRequested,
        onFocusHandled = { shell.searchFocusRequested = false },
        onSongClick = { songs, index ->
            songs.getOrNull(index)?.let { song ->
                viewModel.recordEntity(
                    SearchHistoryEntity(
                        id = song.videoId,
                        title = song.title,
                        subtitle = song.artist.ifEmpty { "" },
                        artworkUrl = song.thumbnailUrl,
                        entityType = EntityType.TRACK,
                        isVideo = song.isVideo,
                    ),
                )
                actions.playRadio(song, QueueSource(searchLabel, PlaybackSourceType.SEARCH))
            }
        },
        onSongLongPress = shell::openSongMenu,
        onSongSwipe = actions::onSongSwipe,
        onTopResultPlay = { song ->
            viewModel.recordEntity(
                SearchHistoryEntity(
                    id = song.videoId,
                    title = song.title,
                    subtitle = song.artist.ifEmpty { "" },
                    artworkUrl = song.thumbnailUrl,
                    entityType = EntityType.TRACK,
                    isVideo = song.isVideo,
                ),
            )
            actions.playRadio(song, QueueSource(searchLabel, PlaybackSourceType.SEARCH))
        },
        onTopResultPlaylist = { song ->
            viewModel.recordEntity(
                SearchHistoryEntity(
                    id = song.videoId,
                    title = song.title,
                    subtitle = song.artist.ifEmpty { "" },
                    artworkUrl = song.thumbnailUrl,
                    entityType = EntityType.TRACK,
                    isVideo = song.isVideo,
                ),
            )
            when (song.resolveMutationTarget(signedIn = signedIn, localOnlyMode = localOnly)) {
                TrackMutationTarget.OFFLINE -> shell.offlinePlaylistTarget = listOf(song)
                TrackMutationTarget.YOUTUBE -> {
                    viewModel.loadPlaylists()
                    shell.playlistTarget = song
                }
                TrackMutationTarget.NONE -> if (!signedIn && !localOnly) {
                    Toast.makeText(context, R.string.sign_in_youtube_music, Toast.LENGTH_SHORT).show()
                    shell.webSession = WebSessionMode.SIGN_IN
                }
            }
        },
        onBrowseClick = { item ->
            viewModel.recordEntity(
                SearchHistoryEntity(
                    id = item.browseId ?: "",
                    title = item.title,
                    subtitle = item.subtitle.ifBlank { "" },
                    artworkUrl = item.thumbnailUrl,
                    entityType = when (item.type) {
                        BrowseType.ALBUM -> EntityType.ALBUM
                        BrowseType.ARTIST -> EntityType.ARTIST
                        BrowseType.PLAYLIST -> EntityType.PLAYLIST
                        BrowseType.OTHER -> EntityType.OTHER
                    },
                ),
            )
            viewModel.openDetail(
                browseId = item.browseId,
                title = item.title,
                subtitle = item.subtitle,
                thumbnailUrl = item.thumbnailUrl,
                type = item.type,
            )
        },
        onBrowseLongPress = { item ->
            if (item.type != BrowseType.ARTIST) {
                shell.openBrowseMenu(
                    BrowseTarget(
                        browseId = item.browseId,
                        title = item.title,
                        subtitle = item.subtitle,
                        thumbnailUrl = item.thumbnailUrl,
                        type = item.type,
                        downloadId = actions.downloadIdFor(item.browseId),
                    ),
                )
            }
        },
        history = searchHistory,
        suggestions = searchSuggestions,
        typeaheadResults = typeaheadResults,
        onSubmit = viewModel::submitSearch,
        onSuggestionClick = viewModel::searchFor,
        onHistoryClick = { entity ->
            when (entity.entityType) {
                EntityType.TRACK -> actions.playRadio(
                    Song(
                        videoId = entity.id,
                        title = entity.title,
                        artist = entity.subtitle,
                        thumbnailUrl = entity.artworkUrl,
                        isVideo = entity.isVideo,
                    ),
                    QueueSource(entity.title, PlaybackSourceType.SEARCH),
                )
                EntityType.ALBUM, EntityType.ARTIST, EntityType.PLAYLIST, EntityType.OTHER -> {
                    viewModel.openDetail(
                        browseId = entity.id,
                        title = entity.title,
                        subtitle = entity.subtitle,
                        thumbnailUrl = entity.artworkUrl,
                    )
                }
            }
        },
        onHistoryRemove = viewModel::removeSearch,
        onHistoryClear = viewModel::clearSearchHistory,
        onTypeaheadLongPress = shell::openSongMenu,
        contentPadding = listPadding,
        topPadding = topBarHeight() + 4.dp,
        showField = false,
        sourceSwitcher = if (localOnly) null else {
            {
                SegmentedControl(
                    options = listOf(
                        stringResource(R.string.search_source_youtube),
                        stringResource(R.string.library),
                        stringResource(R.string.search_source_addons),
                    ),
                    selectedIndex = searchSource.ordinal,
                    onSelect = { index -> actions.onSearchSourceChange(SearchSource.entries[index]) },
                )
            }
        },
        searchingLibrary = localOnly || searchSource == SearchSource.LIBRARY,
        libraryResults = libraryResults,
        searchingAddons = !localOnly && searchSource == SearchSource.ADDONS,
        addonResults = addonResults,
        isBlocked = { song ->
            val configId = SourceRegistry.parseTrackKey(song.videoId)?.first
            !SourceRegistry.permitsForPlayback(configId, addonCeiling)
        },
        onBlockedSongClick = { song -> shell.chromeModals.blockedAddonSong = song },
        addonHistory = addonHistory,
        onAddonHistoryClick = { term ->
            viewModel.onQueryChange(term)
            viewModel.submitSearch()
        },
        onAddonHistoryRemove = viewModel::removeAddonSearch,
        onAddonHistoryClear = viewModel::clearAddonSearchHistory,
        onLibrarySongClick = { songs, index ->
            if (searchSource == SearchSource.ADDONS) {
                songs.getOrNull(index)?.let { song ->
                    actions.playRadio(
                        song,
                        QueueSource(
                            context.getString(R.string.search_source_addons),
                            PlaybackSourceType.SEARCH,
                            "addons:search",
                        ),
                    )
                }
            } else {
                actions.playFrom(
                    songs,
                    index,
                    QueueSource(
                        context.getString(R.string.local_music),
                        PlaybackSourceType.BROWSE,
                        "local:all",
                    ),
                )
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryTabContent(
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    localOnly: Boolean,
    signedIn: Boolean,
    account: Account?,
    refreshing: Boolean,
    libraryPull: PullToRefreshState,
    listPadding: PaddingValues,
    replay: ReplayState,
    replayCards: List<ReplayHeroCard>,
    downloadedReleases: List<SavedCollection>,
    localPlaylistItems: List<ShelfItem>,
) {
    val context = LocalContext.current
    val libraryState by viewModel.library.collectAsStateWithLifecycle()
    val navigator = viewModel.navigator
    LibraryScreen(
        signedIn = signedIn,
        state = libraryState,
        listState = shell.libraryListState,
        onShelfItemClick = actions::onLibraryItemClick,
        onShelfItemLongPress = actions::onBrowseLongPress,
        onNewPlaylist = {
            when {
                signedIn -> shell.creatingPlaylist = true
                localOnly -> shell.creatingOfflinePlaylist = true
                else -> {
                    Toast.makeText(context, R.string.sign_in_youtube_music, Toast.LENGTH_SHORT).show()
                    shell.webSession = WebSessionMode.SIGN_IN
                }
            }
        },
        onImportSpotifyPlaylist = { shell.showSpotifyImportDialog = true },
        onShowAll = { shelf -> navigator.push(AppRoute.LibraryShowAll(shelf)) },
        replay = {
            LibraryReplayEntry(
                cards = replayCards,
                loading = replay.loading,
                holder = account?.name.orEmpty(),
                memberSince = replay.memberSince,
                onOpenReplay = { page ->
                    shell.replayLandingPage = page
                    navigator.push(AppRoute.Replay)
                },
            )
        },
        onSignIn = { shell.webSession = WebSessionMode.SIGN_IN },
        onRetry = viewModel::loadLibrary,
        refreshing = refreshing,
        onRefresh = { viewModel.refresh(MainViewModel.Feed.LIBRARY) },
        pullState = libraryPull,
        contentPadding = listPadding,
        links = libraryLinks(localOnly = localOnly),
        deviceItems = libraryDeviceItems(downloadedReleases) + localPlaylistItems,
        localOnly = localOnly,
    )
}

internal fun isSettingsOrIntegrationRoute(route: AppRoute?): Boolean = when (route) {
    AppRoute.Spotify,
    AppRoute.Discord,
    AppRoute.AccountScrobbling,
    AppRoute.Sources,
    AppRoute.Downloads,
    AppRoute.WearOs,
    AppRoute.DriveBackup,
    AppRoute.DriveDevices,
    AppRoute.ListenTogether,
    AppRoute.Equalizer,
    AppRoute.EqualizerPresets,
    AppRoute.Settings,
    is AppRoute.SettingsChoice,
    is AppRoute.SettingsSection,
    -> true
    else -> false
}

@Composable
internal fun SettingsAndIntegrationRoute(
    pageRoute: AppRoute,
    viewModel: MainViewModel,
    chromeModals: AppChromeModals,
    player: PlayerReads,
    windowWidth: Dp,
    windowHeight: Dp,
    signedIn: Boolean,
    account: Account?,
    selectedChannelName: String?,
    activeJamInviteCode: String?,
    activeJamInviteServer: String?,
    onClearJamInvite: () -> Unit,
    onSignIn: () -> Unit,
    onOpenReplay: () -> Unit,
    contentPadding: PaddingValues,
) {
    val context = LocalContext.current
    val navigator = viewModel.navigator
    with(chromeModals) {
        when (pageRoute) {
            AppRoute.Spotify -> SpotifyLibraryScreen(
                onOpenPlaylist = { playlist ->
                    viewModel.openDetail(
                        browseId = SPOTIFY_PAGE_PREFIX + playlist.id,
                        title = playlist.name,
                        subtitle = playlist.owner ?: context.getString(R.string.spotify),
                        thumbnailUrl = playlist.imageUrl,
                        type = BrowseType.PLAYLIST,
                    )
                },
                onOpenLogin = { showSpotifyLogin = true },
                onOpenTokenSetup = { showSpotifyCanvasAuth = true },
                contentPadding = contentPadding,
            )
            AppRoute.Discord -> DiscordScreen(
                song = player.song,
                positionMs = player.position.positionMs,
                durationMs = player.durationMs,
                onOpenLogin = { DiscordOAuthFlow.startLogin(context) },
                onOpenDialog = { discordDialog = it },
                contentPadding = contentPadding,
            )
            AppRoute.AccountScrobbling -> AccountAndScrobblingScreen(
                signedIn = signedIn,
                account = account,
                channelName = selectedChannelName,
                onSignIn = onSignIn,
                onSwitchChannel = {
                    viewModel.loadChannels()
                    showAccountSelector = true
                },
                onSignOut = { viewModel.signOut() },
                onOpenListenBrainzLogin = { showListenBrainzLogin = true },
                onOpenDiscord = { navigator.push(AppRoute.Discord) },
                onOpenSpotify = { navigator.push(AppRoute.Spotify) },
                contentPadding = contentPadding,
            )
            AppRoute.Sources -> SourcesScreen(
                contentPadding = contentPadding,
                onEditSource = { editingSource = it },
                onImportSources = { importingSources = true },
                onChooseSourceQuality = { choosingSourceQuality = it },
                onOpenQobuzAccount = { showQobuzAccount = true },
                onEditWebDav = { showWebDavEditor = true },
                onEditSmb = { showSmbEditor = true },
                onEditJellyfin = { showJellyfinEditor = true },
                onConfirmJioSaavn = { confirmJioSaavn = true },
            )
            AppRoute.Downloads -> DownloadManagerPage(
                onCleared = { navigator.pop() },
                contentPadding = contentPadding,
            )
            AppRoute.WearOs -> WearOsScreen(contentPadding = contentPadding)
            AppRoute.DriveBackup -> DriveBackupScreen(
                contentPadding = contentPadding,
                onOpenDevices = { navigator.push(AppRoute.DriveDevices) },
                onConfirmDisconnect = { driveAlerts.disconnect = true },
                onConfirmRemove = { driveAlerts.remove = it },
                onRename = { driveAlerts.renaming = it },
            )
            AppRoute.DriveDevices -> DriveDevicesScreen(
                contentPadding = contentPadding,
                onConfirmRestore = { driveAlerts.restore = it },
                onDone = { navigator.pop() },
            )
            AppRoute.ListenTogether -> ListenTogetherScreen(
                signedIn = signedIn,
                inviteCode = activeJamInviteCode,
                inviteServer = activeJamInviteServer,
                onInviteHandled = onClearJamInvite,
                onSignIn = onSignIn,
                contentPadding = contentPadding,
                onEditServer = { editingPartyServer = true },
            )
            AppRoute.Equalizer -> EqualizerScreen(
                contentPadding = contentPadding,
                onOpenPresets = { navigator.push(AppRoute.EqualizerPresets) },
            )
            AppRoute.EqualizerPresets -> EqualizerPresetPage(
                onChosen = { navigator.pop() },
                contentPadding = contentPadding,
            )
            is AppRoute.SettingsChoice -> SettingsChoicePage(
                choice = pageRoute.choice,
                windowWidth = windowWidth,
                windowHeight = windowHeight,
                onChosen = { navigator.pop() },
                contentPadding = contentPadding,
                currentArtwork = rememberRemoteArtworkUrl(player.song),
                onOpenChoice = { navigator.push(AppRoute.SettingsChoice(it)) },
                onSpotifyCanvasAuth = { showSpotifyCanvasAuth = true },
            )
            AppRoute.Settings, is AppRoute.SettingsSection -> SettingsScreen(
                section = (pageRoute as? AppRoute.SettingsSection)?.category,
                onOpenSection = { navigator.push(AppRoute.SettingsSection(it)) },
                onOpenChoice = { navigator.push(AppRoute.SettingsChoice(it)) },
                windowWidth = windowWidth,
                signedIn = signedIn,
                account = account,
                onSignIn = onSignIn,
                onSignOut = { viewModel.signOut() },
                onAccountScrobbling = { navigator.push(AppRoute.AccountScrobbling) },
                onEqualizer = { navigator.push(AppRoute.Equalizer) },
                onOpenReplay = onOpenReplay,
                onDriveBackup = { navigator.push(AppRoute.DriveBackup) },
                onLyricsSources = { showLyricsSources = true },
                onTranslationLanguage = { showTranslationLanguage = true },
                onSources = { navigator.push(AppRoute.Sources) },
                onListenTogether = { navigator.push(AppRoute.ListenTogether) },
                onWearOs = { navigator.push(AppRoute.WearOs) },
                onSpotifyCanvasAuth = { showSpotifyCanvasAuth = true },
                onAppLanguage = { showAppLanguage = true },
                onEditSignatureApi = { editingSignatureApi = true },
                onOpenAudioPipeline = { showAudioPipeline = true },
                onConfirmJioSaavn = { confirmJioSaavn = true },
                contentPadding = contentPadding,
            )
            else -> Unit
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RadioRoutePage(
    viewModel: MainViewModel,
    signedIn: Boolean,
    account: Account?,
    listState: LazyListState,
    refreshing: Boolean,
    onItemLongPress: (ShelfItem) -> Unit,
    onSignIn: () -> Unit,
    contentPadding: PaddingValues,
) {
    val pullState = rememberPullToRefreshState()
    val mixesState by viewModel.mixes.collectAsStateWithLifecycle()
    LaunchedEffect(signedIn, account) {
        viewModel.onMixesShown()
    }
    MixesScreen(
        title = stringResource(R.string.radio),
        state = mixesState,
        signedIn = signedIn,
        listState = listState,
        onItemClick = { item ->
            item.browseId?.let { browseId ->
                viewModel.openDetail(
                    browseId = browseId,
                    title = item.title,
                    subtitle = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                )
            }
        },
        onItemLongPress = onItemLongPress,
        onRetry = viewModel::loadMixes,
        onSignIn = onSignIn,
        refreshing = refreshing,
        onRefresh = { viewModel.refresh(MainViewModel.Feed.MIXES) },
        pullState = pullState,
        contentPadding = contentPadding,
    )
}

/** Returns a synthetic reorder target for Liked Music (`VLLM`) when signed in. */
internal fun likedReorderPlaylist(
    target: BrowseTarget,
    signedIn: Boolean,
    context: Context,
): UserPlaylist? {
    if (!signedIn || target.browseId != YtMusicRepository.LIKED_MUSIC) return null
    return UserPlaylist(
        playlistId = "LM",
        title = target.title.ifBlank { context.getString(R.string.auto_liked) },
        subtitle = target.subtitle,
        thumbnailUrl = target.thumbnailUrl,
    )
}

/** Builds a BrowseTarget for a Home Featured card (`RELATED_SONG` or `ARTIST_AND_SIMILAR`). */
internal fun featuredBrowseTarget(pick: TopPick): BrowseTarget = BrowseTarget(
    browseId = null,
    title = pick.title,
    subtitle = pick.artistName ?: pick.subtitle,
    thumbnailUrl = pick.images.firstOrNull(),
    type = BrowseType.PLAYLIST,
    songs = pick.recommendations,
    fromCard = true,
    featuredPick = pick,
)

/** Builds a BrowseTarget for a Home Featured `LATEST_RELEASE` album card. */
internal fun featuredLatestReleaseTarget(pick: TopPick): BrowseTarget = BrowseTarget(
    browseId = pick.browseId,
    title = pick.title,
    subtitle = pick.artistName ?: pick.subtitle,
    thumbnailUrl = pick.images.firstOrNull(),
    type = BrowseType.ALBUM,
    fromCard = true,
    featuredPick = pick,
)

internal fun handleTopPickLongPress(
    pick: TopPick,
    currentSong: Song?,
    openSongMenu: (Song) -> Unit,
    openBrowseMenu: (BrowseTarget) -> Unit,
) {
    when (pick.kind) {
        TopPickKind.CONTINUE_LISTENING -> currentSong?.let(openSongMenu)
        TopPickKind.LATEST_RELEASE -> pick.browseId?.let {
            openBrowseMenu(featuredLatestReleaseTarget(pick))
        }
        TopPickKind.RELATED_SONG,
        TopPickKind.ARTIST_AND_SIMILAR,
        TopPickKind.REDISCOVER_LIKED -> {
            if (pick.recommendations.isNotEmpty()) {
                openBrowseMenu(featuredBrowseTarget(pick))
            }
        }
        else -> Unit
    }
}

@Composable
internal fun DetailReorderContent(
    reordering: UserPlaylist,
    reorderEntries: UiState<List<Song>>,
    reorderSaving: Boolean,
    palette: ArtworkPalette,
    bottomPadding: Dp,
    viewModel: MainViewModel,
    onSetSaving: (Boolean) -> Unit,
    onClearIfSame: () -> Unit,
    onClose: () -> Unit,
    onNotice: (String) -> Unit,
    onReordered: (String, List<Song>) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    ReorderPlaylistPage(
        playlist = reordering,
        entries = reorderEntries,
        saving = reorderSaving,
        palette = palette,
        contentPadding = PaddingValues(bottom = bottomPadding),
        onClose = onClose,
        onResetOrder = if (
            reordering.browseId == YtMusicRepository.LIKED_MUSIC &&
            viewModel.hasCustomLikedOrder()
        ) {
            {
                onSetSaving(true)
                viewModel.resetLikedOrder(
                    onOrderRestored = { natural ->
                        onReordered(YtMusicRepository.LIKED_MUSIC, natural)
                    },
                ) {
                    onSetSaving(false)
                    onClearIfSame()
                }
            }
        } else null,
        onSave = { original, reordered ->
            if (OfflinePlaylists.isOfflinePlaylist(reordering.playlistId)) {
                onSetSaving(true)
                scope.launch {
                    val saved = withContext(Dispatchers.Default) {
                        OfflinePlaylists.reorder(reordering.playlistId, reordered, originalSnapshot = original)
                    }
                    onSetSaving(false)
                    onNotice(context.getString(if (saved) R.string.playlist_reordered else R.string.reorder_failed))
                    if (saved) {
                        onReordered(reordering.effectiveBrowseId(), reordered)
                        onClearIfSame()
                    }
                }
            } else if (LocalPlaylistStore.isImportedPlaylist(reordering.playlistId)) {
                onSetSaving(true)
                scope.launch {
                    val saved = withContext(Dispatchers.Default) {
                        LocalPlaylistStore.reorder(
                            id = reordering.playlistId,
                            reordered = reordered,
                            originalSnapshot = original,
                        )
                    }
                    onSetSaving(false)
                    onNotice(context.getString(if (saved) R.string.playlist_reordered else R.string.reorder_failed))
                    if (saved) {
                        onReordered(reordering.effectiveBrowseId(), reordered)
                        onClearIfSame()
                    }
                }
            } else {
                onSetSaving(true)
                viewModel.reorderPlaylist(reordering, original, reordered) { saved ->
                    onSetSaving(false)
                    onNotice(context.getString(if (saved) R.string.playlist_reordered else R.string.reorder_failed))
                    if (saved) {
                        onReordered(reordering.effectiveBrowseId(), reordered)
                        onClearIfSame()
                    }
                }
            }
        },
    )
}

internal fun localReorderTarget(
    target: BrowseTarget,
    importEditable: LocalPlaylist?,
): Pair<UserPlaylist, List<Song>>? {
    val offline = OfflinePlaylists.get(target.browseId)?.takeIf { !it.isLiked && it.songs.size > 1 }
    if (offline != null) {
        return UserPlaylist(
            playlistId = offline.browseId,
            title = offline.title,
            subtitle = "",
            thumbnailUrl = target.thumbnailUrl,
        ) to offline.songs
    }
    val imported = importEditable?.takeIf { it.songs.size > 1 } ?: return null
    return UserPlaylist(
        playlistId = imported.browseId,
        title = imported.title,
        subtitle = "",
        thumbnailUrl = target.thumbnailUrl,
    ) to imported.songs
}

internal fun mainContentModifier(
    artworkScroll: NestedScrollConnection,
    reduceDynamicBlur: Boolean,
    hazeState: HazeState,
    glassActive: Boolean,
    glassSamplesBackdrop: Boolean,
    appBackdrop: LayerBackdrop,
    navBarScroll: NestedScrollConnection,
): Modifier = Modifier
    .clipToBounds()
    .nestedScroll(artworkScroll)
    .then(if (reduceDynamicBlur) Modifier else Modifier.hazeSource(hazeState))
    .then(
        if (glassActive) {
            Modifier
                .then(
                    if (glassSamplesBackdrop) {
                        Modifier.layerBackdrop(
                            backdrop = appBackdrop,
                            frozen = GLASS_BACKDROP_FROZEN,
                        )
                    } else {
                        Modifier
                    },
                )
                .nestedScroll(navBarScroll)
        } else {
            Modifier
        },
    )

@Composable
internal fun PageDestinationSlot(
    barsMotion: Boolean,
    destination: AppDestination,
    pageRoute: AppRoute?,
    key: String,
    pageKeysSeen: MutableSet<String>,
    pageStates: SaveableStateHolder,
    pageContent: @Composable () -> Unit,
) {
    val managesOwnHorizontalInsets = destination is AppDestination.Release ||
        (destination as? AppDestination.Tab)?.index == TAB_LOCAL
    CompositionLocalProvider(LocalPlayingBarsMotion provides barsMotion) {
        if (destination is AppDestination.Tab) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .then(
                        if (managesOwnHorizontalInsets) Modifier
                        else Modifier.windowInsetsPadding(horizontalSafeInsets),
                    ),
            ) {
                pageContent()
            }
        } else if (pageRoute is AppRoute.LibraryShowAll) {
            pageKeysSeen += key
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(horizontalSafeInsets),
            ) {
                pageStates.SaveableStateProvider(key, pageContent)
            }
        } else {
            pageKeysSeen += key
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .then(
                        if (managesOwnHorizontalInsets) Modifier
                        else Modifier.windowInsetsPadding(horizontalSafeInsets),
                    ),
            ) {
                pageStates.SaveableStateProvider(key, pageContent)
            }
        }
    }
}

private val GLASS_BACKDROP_FROZEN: () -> Boolean = {
    GlassMotion.nav.frozen() || GlassMotion.scroll.frozen()
}

internal fun AnimatedContentTransitionScope<AppDestination>.pageTransitionSpec(
    reduceAnimation: Boolean,
): ContentTransform {
    val initial = initialState
    val target = targetState
    if (initial is AppDestination.Tab && target is AppDestination.Tab) {
        if (reduceAnimation) {
            val forward = target.index >= initial.index
            return ContentTransform(
                targetContentEnter = slideInHorizontally(tween(150, easing = FastOutSlowInEasing)) {
                    if (forward) it / 5 else -it / 5
                },
                initialContentExit = slideOutHorizontally(tween(150, easing = FastOutSlowInEasing)) {
                    if (forward) -it / 5 else it / 5
                },
                targetContentZIndex = 1f,
            )
        }
        return ContentTransform(
            targetContentEnter = fadeIn(tween(140, easing = FastOutSlowInEasing)),
            initialContentExit = fadeOut(tween(110, easing = FastOutSlowInEasing)),
            targetContentZIndex = 1f,
        )
    }
    val isPush = target.depth >= initial.depth
    if (reduceAnimation) {
        return if (isPush) {
            ContentTransform(
                targetContentEnter = slideInHorizontally(tween(160, easing = FastOutSlowInEasing)) { it },
                initialContentExit = slideOutHorizontally(tween(160, easing = FastOutSlowInEasing)) { -it / 4 },
                targetContentZIndex = 1f,
            )
        } else {
            ContentTransform(
                targetContentEnter = slideInHorizontally(tween(160, easing = FastOutSlowInEasing)) { -it / 4 },
                initialContentExit = slideOutHorizontally(tween(160, easing = FastOutSlowInEasing)) { it },
                targetContentZIndex = 0f,
            )
        }
    }
    return if (isPush) {
        ContentTransform(
            targetContentEnter = fadeIn(tween(150, easing = FastOutSlowInEasing)),
            initialContentExit = ExitTransition.KeepUntilTransitionsFinished,
            targetContentZIndex = 1f,
        )
    } else {
        ContentTransform(
            targetContentEnter = EnterTransition.None,
            initialContentExit = fadeOut(tween(140, easing = FastOutSlowInEasing)),
            targetContentZIndex = 0f,
        )
    }
}
