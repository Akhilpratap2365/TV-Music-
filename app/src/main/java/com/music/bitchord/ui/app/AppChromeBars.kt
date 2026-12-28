package com.music.bitchord.ui.app

import android.content.Intent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Upgrade
import com.music.bitchord.data.settings.AppMusicSourceStore
import com.music.bitchord.data.settings.AppMusicSource
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.layout.ContentScale
import com.music.bitchord.remote.TvRemoteClient
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.session.MediaController
import com.music.bitchord.R
import com.music.bitchord.data.AppUpdateChecker
import com.music.bitchord.data.LocalAlphabet
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.listentogether.ServerConnectionState
import com.music.bitchord.data.model.Account
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.data.settings.SongSort
import com.music.bitchord.playback.PlayerReads
import com.music.bitchord.sharedui.resources.Res as SharedRes
import com.music.bitchord.sharedui.resources.search_addons_hint
import com.music.bitchord.sharedui.resources.search_hint
import com.music.bitchord.sharedui.resources.search_library_hint
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.SearchSource
import com.music.bitchord.ui.components.BottomFadeScrim
import com.music.bitchord.ui.components.BottomTab
import com.music.bitchord.ui.components.BrowseTarget
import com.music.bitchord.ui.components.FLOATING_BAR_MAX_WIDTH
import com.music.bitchord.ui.components.FloatingBarsTapGuard
import com.music.bitchord.ui.components.FloatingBottomBar
import com.music.bitchord.ui.components.FrostedTopBar
import com.music.bitchord.ui.components.GlassNavBar
import com.music.bitchord.ui.components.MiniPlayer
import com.music.bitchord.ui.components.NAV_BAR_LIFT
import com.music.bitchord.ui.components.QueueActionNoticeHost
import com.music.bitchord.ui.components.SearchField
import com.music.bitchord.ui.components.TopBarAccountButton
import com.music.bitchord.ui.components.TopBarDownloadButton
import com.music.bitchord.ui.components.TopFadeBlur
import com.music.bitchord.ui.components.floatingBarInsets
import com.music.bitchord.ui.components.horizontalSafeInsets
import com.music.bitchord.ui.components.menuAnchor
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.navigation.AppRoute
import com.music.bitchord.ui.player.PlayerDock
import com.music.bitchord.ui.player.rememberMiniAutoMixArtwork
import com.music.bitchord.ui.screens.sortedForDetail
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BoxScope.AppTopChromeBar(
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    route: AppRoute?,
    detail: DetailPage?,
    activeLocalPage: DetailPage?,
    detailActiveShelf: HomeShelf?,
    selectedMoodGenre: MoodGenre?,
    isDetailVisible: Boolean,
    isLocalDetail: Boolean,
    isLocalArtistDetail: Boolean,
    isReleaseDetail: Boolean,
    chromePageColor: Color,
    reduceDynamicBlur: Boolean,
    glassActive: Boolean,
    progressiveBlur: Boolean,
    localOnly: Boolean,
    signedIn: Boolean,
    account: Account?,
    tabs: List<BottomTab>,
    selectedBarIndex: Int,
    exploreLabel: String,
    scrolled: Boolean,
    replayScrolled: Boolean,
    detailScrolled: Boolean,
    currentFeed: MainViewModel.Feed?,
    refreshing: Set<MainViewModel.Feed>,
    currentPull: PullToRefreshState?,
    updateNotice: AppUpdateChecker.UpdateInfo?,
    songSort: SongSort,
) {
    val artistListState = detail
        ?.takeIf { isDetailVisible && (it.type == BrowseType.ARTIST || isLocalArtistDetail) }
        ?.let { shell.detailListStates.getOrPut(it.browseId) { LazyListState() } }
    val homeHeadingVisible = route == null && detail == null && shell.selectedTab == TAB_HOME
    val headerListState = artistListState ?: shell.homeListState.takeIf { homeHeadingVisible }
    val fadeStart = if (artistListState != null) TOP_FADE_START else 0f
    val fadeRamp = if (artistListState != null) TOP_FADE_RAMP else 1f
    val topFadeAlpha by remember(headerListState, fadeStart, fadeRamp) {
        derivedStateOf {
            val list = headerListState ?: return@derivedStateOf 1f
            if (list.firstVisibleItemIndex > 0) return@derivedStateOf 1f
            val header = list.layoutInfo.visibleItemsInfo
                .firstOrNull { it.index == 0 }?.size?.toFloat()
                ?: return@derivedStateOf 0f
            ((list.firstVisibleItemScrollOffset - header * fadeStart) /
                (header * fadeRamp)).coerceIn(0f, 1f)
        }
    }
    if (reduceDynamicBlur || !glassActive || !progressiveBlur) {
        BottomFadeScrim(
            pageColor = chromePageColor,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .rotate(180f)
                .graphicsLayer { alpha = topFadeAlpha },
        )
    } else {
        TopFadeBlur(
            hazeState = shell.hazeState,
            pageColor = chromePageColor,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .graphicsLayer { alpha = topFadeAlpha },
        )
    }

    if (shell.reorderTarget == null) {
        val title = resolveTopBarTitle(
            route = route,
            detail = detail,
            detailActiveShelf = detailActiveShelf,
            selectedMoodGenre = selectedMoodGenre,
            tabs = tabs,
            selectedBarIndex = selectedBarIndex,
            exploreLabel = exploreLabel,
        )
        FrostedTopBar(
            title = title,
            transparentBackdrop = true,
            artworkPageChrome = true,
            backButtonHazeState = shell.hazeState,
            trailingTitle = if (detail != null && detailActiveShelf != null) detail.title else null,
            scrolled = {
                when {
                    route == AppRoute.Replay -> replayScrolled
                    route == AppRoute.Explore -> selectedMoodGenre != null || scrolled
                    route == AppRoute.Radio -> scrolled
                    route != null -> true
                    detail != null && detailActiveShelf != null -> true
                    detail != null -> detailScrolled
                    selectedMoodGenre != null -> true
                    else -> scrolled || shell.selectedTab == TAB_SEARCH
                }
            },
            refreshing = currentFeed != null && currentFeed in refreshing,
            pullFraction = { currentPull?.distanceFraction ?: 0f },
            onBack = when {
                route != null || detail != null || selectedMoodGenre != null -> actions::goBack
                else -> null
            },
            modifier = Modifier.align(Alignment.TopCenter),
            leading = if (route == null && detail == null &&
                selectedMoodGenre == null && shell.selectedTab == TAB_HOME
            ) {
                {
                    Image(
                        painter = painterResource(R.drawable.ic_tv_music_plus_logo),
                        contentDescription = "Music+",
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(9.dp)),
                    )
                }
            } else null,
            accessory = if (
                shell.selectedTab == TAB_SEARCH && route == null && detail == null && selectedMoodGenre == null
            ) {
                { TopBarSearchAccessory(shell = shell, viewModel = viewModel, localOnly = localOnly) }
            } else null,
            actions = {
                AppTopBarActions(
                    shell = shell,
                    viewModel = viewModel,
                    actions = actions,
                    route = route,
                    detail = detail,
                    activeLocalPage = activeLocalPage,
                    detailActiveShelf = detailActiveShelf,
                    isLocalDetail = isLocalDetail,
                    isLocalArtistDetail = isLocalArtistDetail,
                    isReleaseDetail = isReleaseDetail,
                    localOnly = localOnly,
                    signedIn = signedIn,
                    account = account,
                    updateNotice = updateNotice,
                    songSort = songSort,
                )
            },
        )
    }
}

@Composable
private fun resolveTopBarTitle(
    route: AppRoute?,
    detail: DetailPage?,
    detailActiveShelf: HomeShelf?,
    selectedMoodGenre: MoodGenre?,
    tabs: List<BottomTab>,
    selectedBarIndex: Int,
    exploreLabel: String,
): String = when (route) {
    AppRoute.Spotify -> stringResource(R.string.spotify)
    AppRoute.Downloads -> stringResource(R.string.downloads)
    AppRoute.Explore -> selectedMoodGenre?.title ?: exploreLabel
    AppRoute.Radio -> stringResource(R.string.radio)
    AppRoute.Discord -> "Discord"
    AppRoute.History -> stringResource(R.string.history)
    is AppRoute.LibraryShowAll -> route.shelf.title
    is AppRoute.ArtistShelf -> route.shelf.title
    AppRoute.Moods -> stringResource(R.string.find_your_mood)
    AppRoute.AccountScrobbling -> stringResource(R.string.account_scrobbling)
    AppRoute.Sources -> stringResource(R.string.sources)
    AppRoute.ListenTogether -> stringResource(R.string.listen_together)
    AppRoute.WearOs -> stringResource(R.string.wear_os_page_title)
    AppRoute.DriveBackup -> stringResource(R.string.drive_backup_title)
    AppRoute.DriveDevices -> stringResource(R.string.drive_devices_title)
    AppRoute.Equalizer -> stringResource(R.string.equalizer)
    AppRoute.Settings -> stringResource(R.string.settings)
    is AppRoute.SettingsSection -> stringResource(route.category.title)
    is AppRoute.SettingsChoice -> stringResource(route.choice.title)
    AppRoute.EqualizerPresets -> stringResource(R.string.equalizer_preset)
    AppRoute.Replay -> stringResource(R.string.replay)
    null -> when {
        detail != null && detailActiveShelf != null -> detailActiveShelf.title
        detail != null -> detail.title
        selectedMoodGenre != null -> selectedMoodGenre.title
        else -> tabs[selectedBarIndex].let {
            if (it.label == "Play") stringResource(R.string.listen_now) else it.label
        }
    }
}

@Composable
private fun TopBarSearchAccessory(
    shell: AppShellState,
    viewModel: MainViewModel,
    localOnly: Boolean,
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val searchSource by viewModel.searchSource.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(shell.searchFocusRequested) {
        if (shell.searchFocusRequested) {
            shell.searchFieldFocus.requestFocus()
            keyboard?.show()
            shell.searchFocusRequested = false
        }
    }
    SearchField(
        query = query,
        onQueryChange = viewModel::onQueryChange,
        onSubmit = viewModel::submitSearch,
        focusRequester = shell.searchFieldFocus,
        placeholder = org.jetbrains.compose.resources.stringResource(
            if (localOnly || searchSource == SearchSource.LIBRARY) {
                SharedRes.string.search_library_hint
            } else if (searchSource == SearchSource.ADDONS) {
                SharedRes.string.search_addons_hint
            } else {
                SharedRes.string.search_hint
            },
        ),
    )
}

/**
 * Single source of truth for top-bar button visibility. Profile stays visible
 * whenever fewer than 3 other action buttons occupy the pill.
 */
internal data class DetailTopBarFlags(
    val showSearch: Boolean = false,
    val showSort: Boolean = false,
    val showMore: Boolean = false,
    val showShare: Boolean = false,
    val showHistory: Boolean = false,
    val showUpdate: Boolean = false,
) {
    val nonProfileActionCount: Int
        get() = (if (showSearch) 1 else 0) +
            (if (showSort) 1 else 0) +
            (if (showMore) 1 else 0) +
            (if (showShare) 1 else 0) +
            (if (showHistory) 1 else 0) +
            (if (showUpdate) 1 else 0)

    val showProfile: Boolean
        get() = nonProfileActionCount < 3
}

internal fun resolveDetailTopBarFlags(
    isLibraryShowAll: Boolean,
    libraryShowAllHasItems: Boolean,
    hasActiveArtistShelf: Boolean,
    activeArtistShelfHasItems: Boolean,
    isReleaseDetail: Boolean,
    isLocalDetail: Boolean,
    isLocalArtistDetail: Boolean,
    hasActiveLocalPage: Boolean,
    releaseHasSongs: Boolean,
    isOnlineArtistChannel: Boolean,
    showLibraryHistory: Boolean,
    showHomeUpdate: Boolean,
    isPlaylistDetail: Boolean = false,
): DetailTopBarFlags {
    if (isLibraryShowAll) {
        return DetailTopBarFlags(
            showSearch = libraryShowAllHasItems,
            showSort = libraryShowAllHasItems,
        )
    }
    if (hasActiveArtistShelf) {
        return DetailTopBarFlags(
            showSearch = activeArtistShelfHasItems,
            showSort = activeArtistShelfHasItems || isLocalArtistDetail,
        )
    }
    val showDetailActions = (isReleaseDetail || isLocalDetail || isLocalArtistDetail) && hasActiveLocalPage
    val threeSlotReleaseBar = (isReleaseDetail || isLocalArtistDetail) && hasActiveLocalPage
    return DetailTopBarFlags(
        showSearch = showDetailActions && releaseHasSongs,
        showSort = showDetailActions,
        showMore = threeSlotReleaseBar && (releaseHasSongs || isPlaylistDetail),
        showShare = isOnlineArtistChannel,
        showHistory = showLibraryHistory,
        showUpdate = showHomeUpdate,
    )
}

@Composable
private fun AppTopBarActions(
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    route: AppRoute?,
    detail: DetailPage?,
    activeLocalPage: DetailPage?,
    detailActiveShelf: HomeShelf?,
    isLocalDetail: Boolean,
    isLocalArtistDetail: Boolean,
    isReleaseDetail: Boolean,
    localOnly: Boolean,
    signedIn: Boolean,
    account: Account?,
    updateNotice: AppUpdateChecker.UpdateInfo?,
    songSort: SongSort,
) {
    val context = LocalContext.current
    val navigator = viewModel.navigator
    if (route == AppRoute.ListenTogether) {
        ListenTogetherPingIndicator()
    }
    val inSettings = route != null && AppRoute.Settings in navigator
    val libraryShelfRoute = route as? AppRoute.LibraryShowAll
    val liveLibraryShowAllItems = if (libraryShelfRoute != null) {
        val libraryState by viewModel.library.collectAsStateWithLifecycle()
        val liveShelf = (libraryState as? UiState.Success)?.data?.shelves
            ?.firstOrNull { it.title == libraryShelfRoute.shelf.title }
        when {
            liveShelf != null -> liveShelf.items
            libraryShelfRoute.shelf.title == YtMusicRepository.PLAYLISTS_SHELF && libraryState is UiState.Success ->
                emptyList()
            else -> libraryShelfRoute.shelf.items
        }
    } else {
        emptyList()
    }
    val releaseSongs = (activeLocalPage?.songs as? UiState.Success)?.data.orEmpty()
    val flags = resolveDetailTopBarFlags(
        isLibraryShowAll = libraryShelfRoute != null,
        libraryShowAllHasItems = liveLibraryShowAllItems.isNotEmpty(),
        hasActiveArtistShelf = detailActiveShelf != null,
        activeArtistShelfHasItems = detailActiveShelf?.items?.isNotEmpty() == true ||
            (detailActiveShelf?.moreBrowseId == com.music.bitchord.ui.screens.ARTIST_ALL_SONGS_SHELF_ID && releaseSongs.isNotEmpty()),
        isReleaseDetail = isReleaseDetail,
        isLocalDetail = isLocalDetail,
        isLocalArtistDetail = isLocalArtistDetail,
        hasActiveLocalPage = activeLocalPage != null,
        releaseHasSongs = releaseSongs.isNotEmpty(),
        isOnlineArtistChannel = detail != null && !isLocalDetail && detail.type == BrowseType.ARTIST &&
            detailActiveShelf == null && detail.browseId.startsWith("UC"),
        showLibraryHistory = !localOnly && route == null && detail == null && shell.selectedTab == TAB_LIBRARY,
        showHomeUpdate = route == null && detail == null && shell.selectedTab == TAB_HOME && updateNotice != null,
        isPlaylistDetail = detail != null && detail.type == BrowseType.PLAYLIST && detail.songs !is UiState.Loading,
    )
    if (flags.showUpdate) {
        updateNotice?.let { update ->
            IconButton(onClick = { shell.showUpdateDialog = true }) {
                Icon(
                    Icons.Rounded.Upgrade,
                    contentDescription = stringResource(R.string.update_available, update.version),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
    if (!inSettings) {
        if (route == null && detail == null && shell.selectedTab != TAB_REMOTE) {
            val remoteState by TvRemoteClient.state.collectAsStateWithLifecycle()
            if (!localOnly && shell.selectedTab != TAB_LOCAL) {
            val activeSource by AppMusicSourceStore.activeSource.collectAsStateWithLifecycle()
            androidx.compose.material3.TextButton(
                onClick = {
                    val next = AppMusicSourceStore.toggleSource()
                    if (remoteState.connected) {
                        TvRemoteClient.setTvSource(next)
                    }
                    shell.showQueueNotice(
                        if (remoteState.connected) "Switched Phone & TV to ${next.label}"
                        else "Source: ${next.label}",
                    )
                },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                AnimatedContent(
                    targetState = activeSource,
                    transitionSpec = { fadeIn(tween(180)).togetherWith(fadeOut(tween(140))) },
                    label = "mobileSourceLogo",
                ) { source ->
                    Image(
                        painter = painterResource(
                            when (source) {
                                AppMusicSource.YOUTUBE_MUSIC -> R.drawable.ic_app_source_yt_music_dark
                                AppMusicSource.SPOTIFY -> R.drawable.ic_app_source_spotify_dark
                                AppMusicSource.APPLE_MUSIC -> R.drawable.ic_app_source_apple_music_dark
                            },
                        ),
                        contentDescription = source.label,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .height(18.dp)
                            .widthIn(max = 86.dp),
                    )
                }
                androidx.compose.foundation.layout.Spacer(modifier = Modifier.width(5.dp))
                Icon(
                    imageVector = Icons.Rounded.SwapHoriz,
                    contentDescription = "Switch music source",
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                    modifier = Modifier.size(15.dp),
                )
            }
            }
            val tvRemoteEnabled by AppSettings.tvRemoteEnabled.collectAsStateWithLifecycle()
            if (tvRemoteEnabled) {
                IconButton(
                    onClick = { shell.selectedTab = TAB_REMOTE },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tv,
                        contentDescription = if (remoteState.connected) "TV Connected" else "Connect TV",
                        tint = if (remoteState.connected) Color(0xFF30D158) else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        if (flags.showHistory) {
            IconButton(
                onClick = {
                    navigator.push(AppRoute.History)
                    viewModel.loadHistory()
                },
            ) {
                Icon(
                    Icons.Rounded.History,
                    contentDescription = stringResource(R.string.listening_history),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (flags.showSearch) {
            IconButton(onClick = { shell.detailSearching = !shell.detailSearching }) {
                Icon(
                    if (shell.detailSearching) Icons.Rounded.Close else BitChordIcons.Search,
                    contentDescription = stringResource(
                        if (shell.detailSearching) R.string.close_search else R.string.search_this_list,
                    ),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (flags.showSort) {
            when {
                libraryShelfRoute != null -> {
                    IconButton(onClick = { shell.chromeModals.librarySortMenuOpen = true }) {
                        Icon(
                            Icons.Rounded.Sort,
                            contentDescription = stringResource(R.string.sort_library),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                detailActiveShelf != null -> {
                    IconButton(onClick = { shell.songSortMenuOpen = true }) {
                        Icon(
                            Icons.Rounded.Sort,
                            contentDescription = stringResource(R.string.sort_library),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                else -> {
                    val localHasSorts = if (isLocalDetail && activeLocalPage != null) {
                        val localMusicLayout by AppSettings.localMusicLayout.collectAsStateWithLifecycle()
                        val id = activeLocalPage.browseId
                        val isHub = id == "local:all" && localMusicLayout == com.music.bitchord.data.settings.LocalMusicLayout.HUB
                        val activeTab = com.music.bitchord.ui.screens.LocalFolderTab.fromCategoryBrowseId(id)
                            ?: shell.localFolderStates[id]?.tab
                            ?: com.music.bitchord.ui.screens.LocalFolderTab.SONGS
                        !isHub && activeTab.sortOptions.isNotEmpty()
                    } else {
                        true
                    }
                    IconButton(
                        onClick = { if (isLocalDetail) shell.folderMenuOpen = true else shell.songSortMenuOpen = true },
                    ) {
                        Icon(
                            if (localHasSorts) Icons.Rounded.Sort else Icons.Rounded.MoreVert,
                            contentDescription = stringResource(
                                if (!localHasSorts) R.string.more
                                else if (isLocalDetail) R.string.sort_music
                                else R.string.sort_songs,
                            ),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        if (flags.showMore && detail != null) {
            val locale = LocalConfiguration.current.locales[0]
            IconButton(
                modifier = Modifier.menuAnchor(),
                onClick = {
                    val newestFirst = com.music.bitchord.data.playlist.isNewestFirstPlaylist(detail.browseId)
                    shell.openBrowseMenu(
                        BrowseTarget(
                            browseId = detail.browseId,
                            title = detail.title,
                            subtitle = detail.subtitle,
                            thumbnailUrl = detail.thumbnailUrl,
                            type = detail.type,
                            songs = releaseSongs.sortedForDetail(
                                sort = songSort,
                                alphabet = LocalAlphabet(locale, ignoreThe = false),
                                defaultDateOrderNewestFirst = newestFirst,
                            ).map { song ->
                                if (detail.type == BrowseType.ALBUM) {
                                    song.copy(albumName = song.albumName ?: detail.title)
                                } else {
                                    song
                                }
                            },
                            fromCard = false,
                            downloadId = actions.downloadIdFor(detail.browseId),
                        ),
                    )
                },
            ) {
                Icon(
                    Icons.Rounded.MoreHoriz,
                    contentDescription = stringResource(R.string.more),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (flags.showShare && detail != null) {
            IconButton(
                onClick = {
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(
                            Intent.EXTRA_TEXT,
                            "https://music.youtube.com/channel/${detail.browseId}",
                        )
                    }
                    context.startActivity(Intent.createChooser(sendIntent, detail.title))
                },
            ) {
                Icon(
                    Icons.Rounded.IosShare,
                    contentDescription = stringResource(R.string.share),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (route != AppRoute.Downloads) {
            TopBarDownloadButton(onClick = { navigator.push(AppRoute.Downloads) })
        }
        if (flags.showProfile) {
            TopBarAccountButton(
                account = account,
                onClick = {
                    if (signedIn) {
                        viewModel.loadChannels()
                        shell.chromeModals.showAccountSelector = true
                    } else navigator.push(AppRoute.Settings)
                },
                onSwipeProfile = { forward -> viewModel.stepProfile(forward) },
            )
        }
    }
}

@Composable
private fun ListenTogetherPingIndicator() {
    val partyServerStatus by ListenTogether.serverConnectionState.collectAsStateWithLifecycle()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 8.dp),
    ) {
        when (val state = partyServerStatus) {
            is ServerConnectionState.CustomFallback -> {
                Icon(
                    Icons.Rounded.CloudOff,
                    contentDescription = stringResource(
                        R.string.listen_together_top_bar_fallback,
                        stringResource(R.string.listen_together_ping, state.latencyMs),
                    ),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.listen_together_ping, state.latencyMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                )
            }
            is ServerConnectionState.CustomOnline -> {
                Text(
                    text = stringResource(R.string.listen_together_ping, state.latencyMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
            }
            is ServerConnectionState.DefaultOnline -> {
                Text(
                    text = stringResource(R.string.listen_together_ping, state.latencyMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
            }
            ServerConnectionState.Checking -> {
                Text(
                    text = stringResource(R.string.listen_together_server_checking),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            ServerConnectionState.Offline -> {
                Text(
                    text = stringResource(R.string.listen_together_server_offline_dash),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun BoxScope.AppBottomChromeBars(
    shell: AppShellState,
    actions: AppPlaybackActions,
    player: PlayerReads,
    controller: MediaController?,
    windowWidth: Dp,
    windowHeight: Dp,
    chromePageColor: Color,
    glassActive: Boolean,
    nowPlayingLayout: NowPlayingLayout,
    activeDock: PlayerDock?,
    reducePlayerMotion: Boolean,
    playPauseBusy: Boolean,
    controlsLocked: Boolean,
    tabs: List<BottomTab>,
    selectedBarIndex: Int,
    route: AppRoute?,
    detail: DetailPage?,
    selectedMoodGenre: MoodGenre?,
    currentListState: LazyListState,
) {
    BottomFadeScrim(
        withMiniPlayer = player.song != null,
        sideBySide = landscapeChrome(windowWidth, windowHeight),
        pageColor = chromePageColor,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .widthIn(max = bottomScrimMaxWidth(windowWidth, windowHeight)),
    )

    FloatingBarsTapGuard(
        barsHeight = { shell.floatingBarsHeight.intValue },
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .widthIn(max = bottomScrimMaxWidth(windowWidth, windowHeight)),
    )

    val haptics = rememberHaptics()
    val scrollScope = rememberCoroutineScope()
    var scrollJob by remember { mutableStateOf<Job?>(null) }
    val onActiveTabTap: () -> Unit = fun() {
        if (route != null || detail != null || selectedMoodGenre != null) return
        if (shell.selectedTab == TAB_SEARCH) return
        haptics.play(Haptic.Select)
        scrollJob?.cancel()
        scrollJob = scrollScope.launch {
            currentListState.scrollToTopEased()
        }
    }

    val miniArtwork = if (nowPlayingLayout == NowPlayingLayout.DEFAULT) {
        rememberMiniAutoMixArtwork(player.song, player.queue, player.queueIndex, dock = activeDock)
    } else {
        null
    }
    val onExpand: () -> Unit = if (reducePlayerMotion) {
        { shell.showNowPlaying = true }
    } else {
        shell.playerSheetMotion::open
    }
    if (glassActive && !landscapeChrome(windowWidth, windowHeight)) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(horizontalSafeInsets)
                .widthIn(max = FLOATING_BAR_MAX_WIDTH)
                .fillMaxWidth()
                .onSizeChanged { shell.floatingBarsHeight.intValue = it.height },
        ) {
            Isolated {
                QueueActionNoticeHost(shell.queueNotice)
                GlassNavBar(
                    tabs = tabs,
                    selectedIndex = selectedBarIndex,
                    onTabSelected = actions::onTabSelected,
                    scrollConnection = shell.navBarScroll,
                    song = player.song,
                    isPlaying = player.isPlaying,
                    isLoading = playPauseBusy,
                    animationsActive = !shell.showNowPlaying,
                    onPlayPause = actions::togglePlayPause,
                    onNext = { controller?.seekToNextMediaItem() },
                    onPrevious = { controller?.seekToPrevious() },
                    onExpand = onExpand,
                    controlsLocked = controlsLocked,
                    onBlockedControl = actions::showHostOnlyNotice,
                    dock = activeDock,
                    pull = shell.playerSheetMotion.takeIf { !reducePlayerMotion },
                    modifier = Modifier.fillMaxWidth(),
                    onActiveTabTap = onActiveTabTap,
                    autoMixArtwork = miniArtwork,
                )
            }
        }
    } else {
        val sideBySideChrome = landscapeChrome(windowWidth, windowHeight) && player.song != null
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(horizontalSafeInsets)
                .widthIn(max = chromeMaxWidth(sideBySideChrome, windowWidth))
                .fillMaxWidth()
                .onSizeChanged { shell.floatingBarsHeight.intValue = it.height },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Isolated {
                QueueActionNoticeHost(shell.queueNotice)
                if (sideBySideChrome) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        FloatingBottomBar(
                            tabs = tabs,
                            selectedIndex = selectedBarIndex,
                            hazeState = shell.hazeState,
                            onTabSelected = actions::onTabSelected,
                            onActiveTabTap = onActiveTabTap,
                            modifier = Modifier.weight(if (tabs.size >= 5) 1.18f else 1.08f),
                        )
                        player.song?.let { song ->
                            MiniPlayer(
                                song = song,
                                isPlaying = player.isPlaying,
                                isLoading = playPauseBusy,
                                animationsActive = !shell.showNowPlaying,
                                hazeState = shell.hazeState,
                                onPlayPause = actions::togglePlayPause,
                                onNext = { if (TvRemoteClient.isConnected) TvRemoteClient.sendAction("next") else controller?.seekToNextMediaItem() },
                                onPrevious = { if (TvRemoteClient.isConnected) TvRemoteClient.sendAction("prev") else controller?.seekToPrevious() },
                                onExpand = onExpand,
                                controlsLocked = controlsLocked,
                                onBlockedControl = actions::showHostOnlyNotice,
                                dock = activeDock,
                                pull = shell.playerSheetMotion.takeIf { !reducePlayerMotion },
                                modifier = Modifier
                                    .weight(if (tabs.size >= 5) 0.82f else 0.92f)
                                    .windowInsetsPadding(floatingBarInsets)
                                    .padding(bottom = NAV_BAR_LIFT),
                                autoMixArtwork = miniArtwork,
                            )
                        }
                    }
                } else {
                    player.song?.let { song ->
                        MiniPlayer(
                            song = song,
                            isPlaying = player.isPlaying,
                            isLoading = playPauseBusy,
                            animationsActive = !shell.showNowPlaying,
                            hazeState = shell.hazeState,
                            onPlayPause = actions::togglePlayPause,
                            onNext = { if (TvRemoteClient.isConnected) TvRemoteClient.sendAction("next") else controller?.seekToNextMediaItem() },
                            onPrevious = { if (TvRemoteClient.isConnected) TvRemoteClient.sendAction("prev") else controller?.seekToPrevious() },
                            onExpand = onExpand,
                            controlsLocked = controlsLocked,
                            onBlockedControl = actions::showHostOnlyNotice,
                            dock = activeDock,
                            pull = shell.playerSheetMotion.takeIf { !reducePlayerMotion },
                            modifier = Modifier.fillMaxWidth(),
                            autoMixArtwork = miniArtwork,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    FloatingBottomBar(
                        tabs = tabs,
                        selectedIndex = selectedBarIndex,
                        hazeState = shell.hazeState,
                        onTabSelected = actions::onTabSelected,
                        onActiveTabTap = onActiveTabTap,
                    )
                }
            }
        }
    }
}

internal fun buildBottomTabs(
    localOnly: Boolean,
    homeLabel: String,
    libraryLabel: String,
    localMusicLabel: String,
    searchLabel: String,
    showRemote: Boolean = false,
): List<BottomTab> = buildList {
    if (localOnly) {
        add(BottomTab(localMusicLabel, Icons.Rounded.LibraryMusic))
        add(BottomTab(libraryLabel, BitChordIcons.TabLibrary))
        add(BottomTab(searchLabel, BitChordIcons.TabSearch))
    } else {
        add(BottomTab(homeLabel, BitChordIcons.Home))
        add(BottomTab(libraryLabel, BitChordIcons.TabLibrary))
        add(BottomTab(localMusicLabel, Icons.Rounded.LibraryMusic))
        add(BottomTab(searchLabel, BitChordIcons.TabSearch))
    }
    if (showRemote) {
        add(BottomTab("Remote", Icons.Rounded.Tv))
    }
}

internal suspend fun LazyListState.scrollToTopEased() {
    val firstIndex = this.firstVisibleItemIndex
    val scrollOffset = this.firstVisibleItemScrollOffset
    if (firstIndex == 0 && scrollOffset == 0) return

    val visibleItems = this.layoutInfo.visibleItemsInfo
    if (visibleItems.isEmpty()) return

    val avgHeight: Float = visibleItems.sumOf { it.size }.toFloat() / visibleItems.size
    val estimatedDistance: Float = avgHeight * firstIndex + scrollOffset

    if (firstIndex > FAR_LIST_THRESHOLD) {
        val targetIndex = firstIndex - FAR_LIST_THRESHOLD.coerceAtMost(firstIndex)
        this.scrollToItem(targetIndex)
        delay(16L)
        val remainingOffset: Float = this.firstVisibleItemScrollOffset.toFloat() +
            visibleItems.getOrNull(0)?.size?.toFloat().orZero()
        if (remainingOffset > 0) {
            this.animateScrollBy(
                value = -remainingOffset,
                animationSpec = tween(SCROLL_TO_TOP_DURATION_MS, easing = FastOutSlowInEasing),
            )
        }
    } else {
        if (estimatedDistance > 0) {
            this.animateScrollBy(
                value = -estimatedDistance,
                animationSpec = tween(SCROLL_TO_TOP_DURATION_MS, easing = FastOutSlowInEasing),
            )
        }
    }
    if (this.firstVisibleItemIndex != 0 || this.firstVisibleItemScrollOffset != 0) {
        this.animateScrollToItem(0)
    }
}

private fun Float?.orZero(): Float = this ?: 0f

/** Landscape windows (DAP, car head units, phones) put the menu and Now Playing side by side. */
internal fun landscapeChrome(width: Dp, height: Dp): Boolean = width >= 560.dp && width > height

/** Bar row width, leaving free edge strips for the A–Z rail when side by side. */
internal fun chromeMaxWidth(sideBySide: Boolean, width: Dp): Dp =
    if (sideBySide) 880.dp.coerceAtMost(width - 96.dp) else FLOATING_BAR_MAX_WIDTH

/** Caps the bottom fade scrim and tap guard to the bar row in landscape so the A–Z rail stays un-faded and tappable. */
internal fun bottomScrimMaxWidth(width: Dp, height: Dp): Dp =
    if (landscapeChrome(width, height)) 880.dp.coerceAtMost(width - 96.dp) else Dp.Unspecified

/** -1 signals landscape side-by-side mode so the A–Z rail aligns level with the bottom edge of the Now Playing pill. */
internal fun railBarsPx(width: Dp, height: Dp, measured: Int): Int =
    if (landscapeChrome(width, height)) -1 else measured
