package com.music.bitchord.ui.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.session.MediaController
import com.music.bitchord.R
import com.music.bitchord.auth.WebSessionMode
import com.music.bitchord.data.LocalArtwork
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.OfflinePlaylist
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.UserPlaylist
import com.music.bitchord.data.settings.AppMode
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.data.settings.DownloadSaveMode
import com.music.bitchord.data.settings.LocalMusicScanMode
import com.music.bitchord.data.settings.LocalScanFolder
import com.music.bitchord.data.smb.SmbConfig
import com.music.bitchord.data.sources.SourceConfig
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.spotify.LocalPlaylist
import com.music.bitchord.data.spotify.LocalPlaylistStore
import com.music.bitchord.data.webdav.WebDavConfig
import com.music.bitchord.download.DownloadPathTemplate
import com.music.bitchord.download.DownloadStore
import com.music.bitchord.download.DownloadTarget
import com.music.bitchord.download.Downloads
import com.music.bitchord.download.MediaTagger
import com.music.bitchord.playback.AudioCache
import com.music.bitchord.playback.QualityUpgrade
import com.music.bitchord.playback.SessionTasteFeedback
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.SearchSource
import com.music.bitchord.ui.components.BrowseTarget
import com.music.bitchord.ui.components.BulkPlaylistPickerState
import com.music.bitchord.ui.components.HeldItem
import com.music.bitchord.ui.components.LongPressOrigin
import com.music.bitchord.ui.components.MenuAnchor
import com.music.bitchord.ui.components.QueueActionNotice
import com.music.bitchord.ui.components.isGlassSupported
import com.music.bitchord.ui.components.backdrop.backdrops.SnapshotBackdrop
import com.music.bitchord.ui.components.backdrop.backdrops.rememberSnapshotBackdrop
import com.music.bitchord.ui.components.floatingtabbar.FloatingTabBarScrollConnection
import com.music.bitchord.ui.components.floatingtabbar.rememberFloatingTabBarScrollConnection
import com.music.bitchord.ui.player.PlayerDock
import com.music.bitchord.ui.player.PlayerSheetMotion
import com.music.bitchord.ui.replay.ReplayStoryPage
import com.music.bitchord.ui.screens.CACHE_FOLDER_BROWSE_ID
import com.music.bitchord.ui.screens.DiscordDialog
import com.music.bitchord.ui.screens.DriveBackupAlerts
import com.music.bitchord.ui.screens.LocalFolderState
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale

internal const val TAB_HOME = 0
internal const val TAB_LIBRARY = 1
internal const val TAB_LOCAL = 2
internal const val TAB_SEARCH = 3
internal const val TAB_REMOTE = 4

/** How much of an artist page's header scrolls away before the top fade begins. */
internal const val TOP_FADE_START = 0.55f

/** How much of the header's height the fade takes to reach full strength. */
internal const val TOP_FADE_RAMP = 0.3f

/** A full first screen of a native YouTube Music radio before AutoPlay tops it up. */
internal const val INITIAL_RADIO_TRACKS = 24

/** Duration of the smooth scroll-to-top animation in milliseconds. */
internal const val SCROLL_TO_TOP_DURATION_MS = 550

/** Number of items above which we treat a list as "far" and do a bounded jump near the top. */
internal const val FAR_LIST_THRESHOLD = 15

/**
 * How far short of the end a seek is allowed to land.
 *
 * Seeking to the final millisecond is indistinguishable from the track running
 * out, so it starts the next song — which is not what anyone dragging to the end
 * of the bar, or tapping the last line of a lyric, is asking for. A second back
 * from the end plays the outro instead.
 */
internal const val SEEK_END_GUARD_MS = 1_000L

/**
 * How far a detail page scrolls before its title moves up into the bar.
 *
 * Roughly the height of the sleeve and the credit stacked above the Play pair,
 * so the two titles hand over as the header one leaves rather than sitting on
 * screen together. The bar cross-fades over 220ms, which absorbs the difference
 * between that estimate and a particular page's real header.
 */
internal val DETAIL_TITLE_DROP = 320.dp

/**
 * How fast, a second, a mini-player pull has to be moving when the finger
 * lifts to decide open or closed on its own, wherever it got to.
 */
internal val PLAYER_PULL_FLING_VELOCITY = 400.dp

/** M3's own scrim strength, which the player's dim stands in for. */
internal const val PLAYER_SCRIM_ALPHA = 0.32f

/** Longer than the ⋯ menu's exit, so its panel keeps its frost on the way out. */
internal const val SNAPSHOT_RELEASE_DELAY_MS = 400L

/**
 * The addon exclusions already explained this session, as `configId:reason` —
 * see [SourceRegistry.addonsLeftOutOfDownloads]. Process-wide rather than
 * remembered by the composition, so turning the phone doesn't say it again.
 */
internal val explainedDownloadExclusions: MutableSet<String> =
    java.util.Collections.synchronizedSet(mutableSetOf())

/** UIKit's sheet curve: leaves at once, settles long — a sheet let go of, not pushed. */
internal val OnboardingDismissEasing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

@Stable
internal class AppChromeModals {
    var blockedAddonSong by mutableStateOf<Song?>(null)
    var addonLeftOutOfDownload by mutableStateOf<Pair<String, SourceRegistry.DownloadExclusion>?>(null)
    var editingPartyServer by mutableStateOf(false)
    var editingSignatureApi by mutableStateOf(false)
    var librarySortMenuOpen by mutableStateOf(false)
    var showLyricsSources by mutableStateOf(false)
    var showAppLanguage by mutableStateOf(false)
    var showTranslationLanguage by mutableStateOf(false)
    var showAccountSelector by mutableStateOf(false)
    var showListenBrainzLogin by mutableStateOf(false)
    var showWebDavEditor by mutableStateOf(false)
    var showSmbEditor by mutableStateOf(false)
    var showJellyfinEditor by mutableStateOf(false)
    var showDiscordLogin by mutableStateOf(false)
    var showSpotifyLogin by mutableStateOf(false)
    var showQobuzAccount by mutableStateOf(false)
    var showQobuzLogin by mutableStateOf(false)
    var discordDialog by mutableStateOf<DiscordDialog?>(null)
    var songActions by mutableStateOf<Song?>(null)
    var showLyricsOffset by mutableStateOf(false)
    var showSpotifyCanvasAuth by mutableStateOf(false)
    var editingSource by mutableStateOf<SourceConfig?>(null)
    var importingSources by mutableStateOf(false)
    var choosingSourceQuality by mutableStateOf<SourceConfig?>(null)
    var confirmJioSaavn by mutableStateOf(false)
    var showAudioPipeline by mutableStateOf(false)
    val driveAlerts = DriveBackupAlerts()
    val radioListState = LazyListState()
}

@Stable
internal class AppShellState(
    val hazeState: HazeState,
    val navBarScroll: FloatingTabBarScrollConnection,
    val artworkScroll: NestedScrollConnection,
    val playerDock: PlayerDock,
    val playerSheetMotion: PlayerSheetMotion,
    val pageBackdrop: SnapshotBackdrop,
    val chromeModals: AppChromeModals,
    val homeListState: LazyListState,
    val exploreListState: LazyListState,
    val moodGenreListState: LazyListState,
    val libraryListState: LazyListState,
    val localTabListState: LazyListState,
    val historyListState: LazyListState,
    val libraryShowAllGridState: LazyGridState,
    val moodsGridState: LazyGridState,
    val searchListState: LazyListState,
    val pageStates: SaveableStateHolder,
    val showNowPlayingState: MutableState<Boolean>,
    val selectedTabState: MutableIntState,
    val replayLandingPageState: MutableState<ReplayStoryPage>,
    val replayStoryState: MutableState<ReplayStoryPage?>,
    val showReplayShareState: MutableState<Boolean>,
    val replaySharePageState: MutableState<ReplayStoryPage?>,
    val yearStoryOpenState: MutableState<Boolean>,
    val updateDialogShownState: MutableState<Boolean>,
    val activeJamInviteCodeState: MutableState<String?>,
    val activeJamInviteServerState: MutableState<String?>,
) {
    var selectedTab: Int
        get() = selectedTabState.intValue
        set(value) { selectedTabState.intValue = value }

    var showNowPlaying: Boolean
        get() = showNowPlayingState.value
        set(value) { showNowPlayingState.value = value }

    val showPlayerLayoutsState: MutableState<Boolean> = mutableStateOf(false)
    var showPlayerLayouts by showPlayerLayoutsState

    val fullVideoModeState: MutableState<Boolean> = mutableStateOf(false)
    var fullVideoMode by fullVideoModeState

    val fullVideoSearchingState: MutableState<Boolean> = mutableStateOf(false)
    var fullVideoSearching by fullVideoSearchingState

    val playerOrientationOverrideState: MutableIntState = mutableIntStateOf(0)
    var playerOrientationOverride by playerOrientationOverrideState

    var webSession by mutableStateOf<WebSessionMode?>(null)

    var replayLandingPage: ReplayStoryPage
        get() = replayLandingPageState.value
        set(value) { replayLandingPageState.value = value }

    var replayStory: ReplayStoryPage?
        get() = replayStoryState.value
        set(value) { replayStoryState.value = value }

    var showReplayShare: Boolean
        get() = showReplayShareState.value
        set(value) { showReplayShareState.value = value }

    var replaySharePage: ReplayStoryPage?
        get() = replaySharePageState.value
        set(value) { replaySharePageState.value = value }

    var yearStoryOpen: Boolean
        get() = yearStoryOpenState.value
        set(value) { yearStoryOpenState.value = value }

    var updateDialogShown: Boolean
        get() = updateDialogShownState.value
        set(value) { updateDialogShownState.value = value }

    var showUpdateDialog by mutableStateOf(false)

    var activeJamInviteCode: String?
        get() = activeJamInviteCodeState.value
        set(value) { activeJamInviteCodeState.value = value }

    var activeJamInviteServer: String?
        get() = activeJamInviteServerState.value
        set(value) { activeJamInviteServerState.value = value }

    var menuFromPlayer by mutableStateOf(false)
    var menuFromQueue by mutableStateOf(false)
    var menuQueueIndex by mutableIntStateOf(-1)
    var queueSelectTarget by mutableStateOf<Pair<Int, Song>?>(null)
    var menuFromHistory by mutableStateOf(false)
    var songMenuOrigin by mutableStateOf<HeldItem?>(null)
    var songMenuAnchor by mutableStateOf<Rect?>(null)
    var linksLoading by mutableStateOf(false)
    var playlistTarget by mutableStateOf<Song?>(null)
    var albumPlaylistTarget by mutableStateOf<BrowseTarget?>(null)
    val bulkPlaylistPicker = BulkPlaylistPickerState()
    var creatingPlaylist by mutableStateOf(false)
    var offlinePlaylistTarget by mutableStateOf<List<Song>>(emptyList())
    var creatingOfflinePlaylist by mutableStateOf(false)
    var showSpotifyImportDialog by mutableStateOf(false)
    var browseActions by mutableStateOf<BrowseTarget?>(null)
    var browseMenuOrigin by mutableStateOf<HeldItem?>(null)
    var browseMenuAnchor by mutableStateOf<Rect?>(null)
    var browseRenameInSheet by mutableStateOf(false)
    var reorderTarget by mutableStateOf<UserPlaylist?>(null)
    var reorderEntries by mutableStateOf<UiState<List<Song>>>(UiState.Loading)
    var reorderSaving by mutableStateOf(false)
    var searchFocusRequested by mutableStateOf(false)
    val searchFieldFocus = FocusRequester()
    var playRequestGeneration by mutableIntStateOf(0)
    var activeRadioSeed by mutableStateOf<Pair<String, String>?>(null)
    var listenTogetherAfterPlayer by mutableStateOf(false)
    var leftForeground by mutableStateOf(false)
    var preLocalOnlySearchSource by mutableStateOf<SearchSource?>(null)
    var songSortMenuOpen by mutableStateOf(false)
    var folderMenuOpen by mutableStateOf(false)
    var showLocalFolderPicker by mutableStateOf(false)
    var showClearLocalConfirm by mutableStateOf(false)
    var pendingLocalScan by mutableStateOf<Triple<LocalMusicScanMode, List<LocalScanFolder>, List<LocalScanFolder>>?>(null)
    var queueNotice by mutableStateOf<QueueActionNotice?>(null)
    var queueNoticeId by mutableIntStateOf(0)
    var queueUndoNotice by mutableStateOf<QueueActionNotice?>(null)
    val missingVersions = mutableStateListOf<String>()
    var convertedFromVideo by mutableStateOf<Song?>(null)
    var convertedAudioId by mutableStateOf<String?>(null)
    var switchingAudioVersion by mutableStateOf(false)
    var optimisticVersionSong by mutableStateOf<Song?>(null)

    val localFolderStates: MutableMap<String, LocalFolderState> = mutableMapOf()
    val detailListStates: MutableMap<String, LazyListState> = mutableMapOf()
    val pageKeysSeen: MutableSet<String> = mutableSetOf()
    val floatingBarsHeight: MutableIntState = mutableIntStateOf(0)

    internal lateinit var detailSearchingBacking: MutableState<Boolean>
    var detailSearching: Boolean
        get() = detailSearchingBacking.value
        set(value) { detailSearchingBacking.value = value }

    fun showQueueNotice(message: String) {
        queueNoticeId += 1
        queueNotice = QueueActionNotice(queueNoticeId, message)
    }

    fun openSongMenu(song: Song) {
        menuFromPlayer = false
        menuFromQueue = false
        val origin = LongPressOrigin.consume()
        songMenuOrigin = origin
        songMenuAnchor = MenuAnchor.consume()
        if (origin == null && !AppSettings.reduceDynamicBlur.value && isGlassSupported()) {
            pageBackdrop.capture()
        }
        chromeModals.songActions = song
    }

    fun openBrowseMenu(target: BrowseTarget) {
        val origin = LongPressOrigin.consume()
        browseMenuOrigin = origin
        browseMenuAnchor = MenuAnchor.consume()
        browseRenameInSheet = false
        if (origin == null && !AppSettings.reduceDynamicBlur.value && isGlassSupported()) {
            pageBackdrop.capture()
        }
        browseActions = target
    }

    fun dismissPlayer(reducePlayerMotion: Boolean) {
        if (reducePlayerMotion) showNowPlaying = false else playerSheetMotion.close()
    }
}

@Composable
internal fun rememberAppShellState(): AppShellState {
    val hazeState = remember { HazeState() }
    val navBarScroll = rememberFloatingTabBarScrollConnection()
    val artworkScroll = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (consumed != Offset.Zero) LocalArtwork.notifyUserScrolling()
                return Offset.Zero
            }
        }
    }
    val selectedTabState = rememberSaveable {
        mutableIntStateOf(if (AppSettings.appMode.value == AppMode.LOCAL_ONLY) TAB_LOCAL else TAB_HOME)
    }
    val showNowPlayingState = remember { mutableStateOf(false) }
    val playerDock = remember { PlayerDock() }
    val playerSheetScope = rememberCoroutineScope()
    val playerSheetMotion = remember {
        PlayerSheetMotion(
            scope = playerSheetScope,
            dock = playerDock,
            shown = { showNowPlayingState.value },
            setShown = { showNowPlayingState.value = it },
        )
    }
    playerSheetMotion.windowInfo = LocalWindowInfo.current
    playerSheetMotion.flingVelocity = with(LocalDensity.current) { PLAYER_PULL_FLING_VELOCITY.toPx() }

    val replayLandingPageState = rememberSaveable { mutableStateOf(ReplayStoryPage.INTRO) }
    val replayStoryState = rememberSaveable { mutableStateOf<ReplayStoryPage?>(null) }
    val showReplayShareState = rememberSaveable { mutableStateOf(false) }
    val replaySharePageState = rememberSaveable { mutableStateOf<ReplayStoryPage?>(null) }
    val yearStoryOpenState = rememberSaveable { mutableStateOf(false) }
    val updateDialogShownState = rememberSaveable { mutableStateOf(false) }
    val activeJamInviteCodeState = rememberSaveable { mutableStateOf<String?>(null) }
    val activeJamInviteServerState = rememberSaveable { mutableStateOf<String?>(null) }

    val chromeModals = remember { AppChromeModals() }
    val pageBackdrop = rememberSnapshotBackdrop()

    val homeListState = rememberLazyListState()
    val exploreListState = rememberLazyListState()
    val moodGenreListState = rememberLazyListState()
    val libraryListState = rememberLazyListState()
    val localTabListState = rememberLazyListState()
    val historyListState = rememberLazyListState()
    val libraryShowAllGridState = rememberLazyGridState()
    val moodsGridState = rememberLazyGridState()
    val searchListState = rememberLazyListState()
    val pageStates = rememberSaveableStateHolder()

    return remember {
        AppShellState(
            hazeState = hazeState,
            navBarScroll = navBarScroll,
            artworkScroll = artworkScroll,
            playerDock = playerDock,
            playerSheetMotion = playerSheetMotion,
            pageBackdrop = pageBackdrop,
            chromeModals = chromeModals,
            homeListState = homeListState,
            exploreListState = exploreListState,
            moodGenreListState = moodGenreListState,
            libraryListState = libraryListState,
            localTabListState = localTabListState,
            historyListState = historyListState,
            libraryShowAllGridState = libraryShowAllGridState,
            moodsGridState = moodsGridState,
            searchListState = searchListState,
            pageStates = pageStates,
            showNowPlayingState = showNowPlayingState,
            selectedTabState = selectedTabState,
            replayLandingPageState = replayLandingPageState,
            replayStoryState = replayStoryState,
            showReplayShareState = showReplayShareState,
            replaySharePageState = replaySharePageState,
            yearStoryOpenState = yearStoryOpenState,
            updateDialogShownState = updateDialogShownState,
            activeJamInviteCodeState = activeJamInviteCodeState,
            activeJamInviteServerState = activeJamInviteServerState,
        )
    }
}

/**
 * [content] in a recompose scope of its own, so state read inside it
 * recomposes it alone rather than everything it is written in.
 */
@Composable
internal fun Isolated(content: @Composable () -> Unit) = content()

/**
 * Whether this page id is one of the device folders — `local:downloads`,
 * `local:all` and the rest, the pages with Songs / Artists / Albums tabs.
 */
internal fun String?.isDeviceFolder(): Boolean =
    this != null && startsWith("local:") &&
        !startsWith(Downloads.PLAYLIST_PREFIX) && !startsWith(LocalGroups.PREFIX) &&
        !startsWith(OfflinePlaylists.PREFIX)

/**
 * Whether [videoId] is the track playing, and is known to be playing YouTube's
 * own copy — which decides whether the player menu leads with "Revert to
 * original" or with "Upgrade quality".
 */
internal fun playingYouTubesOwn(videoId: String, controller: MediaController?): Boolean {
    val item = controller?.currentMediaItem?.takeIf { it.mediaId == videoId } ?: return false
    val uri = item.localConfiguration?.uri
    return QualityUpgrade.isKnownToBePlayingYouTubesOwn(
        videoId,
        uri?.let(QualityUpgrade::cacheTag),
        uri?.let(AudioCache::originOf),
    )
}

/** `M:SS`/`H:MM:SS`, the same shape [String?.durationMillis] parses back. */
internal fun formatDurationText(ms: Long): String {
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(Locale.ROOT, minutes, seconds)
}

internal fun UserPlaylist.effectiveBrowseId(): String =
    if (playlistId.startsWith("local:")) playlistId else browseId

internal fun Song.isLocalDeviceFile(): Boolean =
    localUri != null && (videoId.startsWith("content://") || videoId.startsWith("file://"))

internal fun Song.withLocalAlbumIdIfNeeded(): Song {
    if (!isLocalDeviceFile()) return this
    val album = albumName?.takeIf { it.isNotBlank() } ?: return this
    val localId = LocalGroups.albumPageId("local:all", album)
    return if (albumId == localId) this else copy(albumId = localId)
}

internal fun openLocalFolderFor(viewModel: MainViewModel, song: Song) {
    val dir = LocalGroups.directoryOf(song) ?: return
    val title = dir.substringAfterLast('/').ifEmpty { dir }
    // Open by directory browseId so MainViewModel computes recursive songs off the UI thread.
    viewModel.openDetail(
        browseId = LocalGroups.directoryPageId("local:all", dir),
        title = title,
        subtitle = "",
        thumbnailUrl = null,
        type = BrowseType.PLAYLIST,
    )
}

internal fun recordOnlineQueueIntent(song: Song) {
    if (song.localUri == null &&
        !song.videoId.startsWith("content://") &&
        !song.videoId.startsWith("file://")
    ) {
        SessionTasteFeedback.recordQueuedIntent(song)
    }
}

@Composable
internal fun localPlaylistShelfItems(
    localPlaylists: List<LocalPlaylist>,
): List<ShelfItem> = localPlaylists.map { playlist ->
    ShelfItem(
        title = playlist.title,
        subtitle = stringResource(R.string.local_playlist_subtitle, playlist.songs.size),
        thumbnailUrl = playlist.songs.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl,
        videoId = null,
        browseId = playlist.browseId,
    )
}

@Composable
internal fun LocalDetailSyncEffects(
    topDetail: DetailPage?,
    savedDownloads: Map<String, String>,
    savedCollections: Map<String, *>,
    offlinePlaylists: List<OfflinePlaylist>,
    localPlaylists: List<LocalPlaylist>,
    webdavUrl: String,
    viewModel: MainViewModel,
) {
    val smbHost by AppSettings.smbHost.collectAsStateWithLifecycle()
    val jellyfinUrl by AppSettings.jellyfinUrl.collectAsStateWithLifecycle()
    val jellyfinUserId by AppSettings.jellyfinUserId.collectAsStateWithLifecycle()
    val openImportedPlaylist = topDetail?.browseId?.let { id ->
        localPlaylists.firstOrNull { it.browseId == id }
    }
    LaunchedEffect(savedDownloads, savedCollections, topDetail?.browseId) {
        val openPage = topDetail ?: return@LaunchedEffect
        val open = openPage.browseId
        val folder = LocalGroups.folderOf(open) ?: open
        if (openPage.songs !is UiState.Loading &&
            (folder == "local:downloads" || folder == CACHE_FOLDER_BROWSE_ID || Downloads.recordIdOf(open) != null ||
                LocalPlaylistStore.getPlaylist(open) != null)
        ) {
            viewModel.reloadLocalDetail(open)
        }
    }
    LaunchedEffect(topDetail?.browseId, offlinePlaylists) {
        val openPage = topDetail ?: return@LaunchedEffect
        if (openPage.songs !is UiState.Loading && OfflinePlaylists.isOfflinePlaylist(openPage.browseId)) {
            viewModel.reloadLocalDetail(openPage.browseId)
        }
    }
    LaunchedEffect(openImportedPlaylist) {
        val openPage = topDetail ?: return@LaunchedEffect
        if (openPage.songs !is UiState.Loading && openImportedPlaylist != null) {
            viewModel.reloadLocalDetail(openPage.browseId)
        }
    }
    LaunchedEffect(webdavUrl) {
        if (topDetail?.browseId == WebDavConfig.BROWSE_ID) {
            viewModel.reloadLocalDetail(WebDavConfig.BROWSE_ID)
        }
    }
    LaunchedEffect(smbHost) {
        if (topDetail?.browseId == SmbConfig.BROWSE_ID) {
            viewModel.reloadLocalDetail(SmbConfig.BROWSE_ID)
        }
    }
    LaunchedEffect(jellyfinUrl, jellyfinUserId) {
        if (topDetail?.browseId == com.music.bitchord.data.jellyfin.JellyfinConfig.BROWSE_ID) {
            viewModel.reloadLocalDetail(com.music.bitchord.data.jellyfin.JellyfinConfig.BROWSE_ID)
        }
    }
}

@Composable
internal fun rememberDownloadStarter(
    context: Context,
    scope: CoroutineScope,
    explainedDownloadExclusions: MutableSet<String>,
    onAddonLeftOut: (Pair<String, SourceRegistry.DownloadExclusion>) -> Unit,
): (List<Song>, DownloadTarget?) -> Unit {
    var downloadPending by remember { mutableStateOf<List<Song>>(emptyList()) }
    var downloadPendingFrom by remember { mutableStateOf<DownloadTarget?>(null) }
    val notifyPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Refusing costs the progress notification, not the download. */ }
    val storagePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val songs = downloadPending
        val from = downloadPendingFrom
        downloadPending = emptyList()
        downloadPendingFrom = null
        when {
            songs.isEmpty() -> Unit
            granted -> Downloads.enqueueBatch(context, songs, from)
            else -> Toast
                .makeText(context, context.getString(R.string.storage_required_save), Toast.LENGTH_SHORT)
                .show()
        }
    }
    val onAddonLeftOutState by rememberUpdatedState(onAddonLeftOut)
    return remember(context, scope) {
        { requested, from ->
            val songs = DownloadPathTemplate.prepareForDownload(
                requested,
                Downloads.savedCopies.value,
                from,
            )
            val blocked = songs.isNotEmpty() && !AppSettings.downloadsAllowedNow &&
                songs.none { Downloads.servableFromCache(it.videoId) }
            if (songs.isNotEmpty() && !blocked) {
                val needsStorage = AppSettings.downloadSaveMode.value == DownloadSaveMode.MUSIC &&
                    DownloadStore.needsLegacyPermission() &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    ) != PackageManager.PERMISSION_GRANTED

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }

                if (needsStorage) {
                    downloadPending = songs
                    downloadPendingFrom = from
                    storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else {
                    Downloads.enqueueBatch(context, songs, from)
                }
                if (!songs.all { Downloads.servableFromCache(it.videoId) }) {
                    SourceRegistry.addonsLeftOutOfDownloads()
                        .firstOrNull { (config, why) -> explainedDownloadExclusions.add("${config.id}:$why") }
                        ?.let { (config, why) -> onAddonLeftOutState(config.displayName to why) }
                }
            }
            if (from != null && !blocked) {
                Downloads.rememberCollection(from, requested)
                if (!from.thumbnailUrl.isNullOrBlank()) {
                    scope.launch(Dispatchers.IO) {
                        MediaTagger.cacheArtwork(context.applicationContext, from.thumbnailUrl)
                            ?.let { Downloads.rememberCollectionArtwork(from.id, it) }
                    }
                }
            }
            when {
                blocked -> Toast.makeText(
                    context,
                    context.getString(R.string.wifi_only_download_refusal),
                    Toast.LENGTH_LONG,
                ).show()
                requested.size > 1 -> {
                    val message = if (songs.isEmpty()) {
                        context.getString(R.string.already_downloaded)
                    } else {
                        context.resources.getQuantityString(
                            R.plurals.downloading_song_count,
                            songs.size,
                            songs.size,
                        )
                    }
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

@Composable
internal fun NotificationPermissionEffect() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val onboardingComplete by AppSettings.onboardingComplete.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(onboardingComplete) {
        if (!onboardingComplete) return@LaunchedEffect
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        ) return@LaunchedEffect
        val prefs = context.getSharedPreferences("bitchord_permission_prompts", Context.MODE_PRIVATE)
        if (prefs.getBoolean("post_notifications_asked", false)) return@LaunchedEffect
        prefs.edit().putBoolean("post_notifications_asked", true).apply()
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
