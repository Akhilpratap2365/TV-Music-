package com.music.bitchord.ui.screens

import com.music.bitchord.ui.components.uniqueKeys

import com.music.bitchord.ui.components.trackArtSize
import android.os.Build
import com.music.bitchord.R

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import com.music.bitchord.ui.components.horizontalSafeInsets
import com.music.bitchord.ui.components.liquidGlassRim
import com.music.bitchord.ui.components.continuous
import com.music.bitchord.ui.components.FadingText
import com.music.bitchord.ui.components.longPressMenuClickable
import com.music.bitchord.ui.components.menuAnchor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import com.music.bitchord.data.model.LibraryState
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import com.music.bitchord.ui.components.PullToRefresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.music.bitchord.ui.graphics.rememberCompactArtworkRequest
import com.music.bitchord.ui.graphics.takeIfKnownArtwork
import coil3.request.transformations
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.Surface
import com.music.bitchord.data.LocalAlphabet
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.matchesSearch
import com.music.bitchord.data.settings.LocalMusicSort
import com.music.bitchord.data.recentlyAddedTracks
import com.music.bitchord.data.sortedForDetailPage
import com.music.bitchord.data.sortedForLibrary
import com.music.bitchord.data.sortedLocalGroups
import com.music.bitchord.data.useTrackTags
import com.music.bitchord.ui.components.CoverPlaceholder
import com.music.bitchord.ui.components.rememberRemoteArtworkUrl
import com.music.bitchord.ui.components.rememberRemoteGroupArtworkUrl
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.canvas.SignatureInkTransformation
import com.music.bitchord.data.canvas.keyColors
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import com.music.bitchord.data.canvas.CanvasArtwork
import com.music.bitchord.data.canvas.CanvasSource
import com.music.bitchord.data.canvas.CanvasRepository
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.CARD_ART_PX
import com.music.bitchord.data.model.HEADER_ART_PX
import com.music.bitchord.data.model.PLAYER_ART_MEMORY_CACHE_KEY_EXTRA
import com.music.bitchord.data.model.PLAYER_ART_PX
import com.music.bitchord.data.model.ROW_ART_PX
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.settings.SongSort
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.SubscriptionState
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.data.model.durationMillis
import com.music.bitchord.data.model.playingRowMatcher
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.DownloadedBadge
import com.music.bitchord.ui.components.ExplicitSongTitle
import com.music.bitchord.ui.components.LIBRARY_GRID_SPACING
import com.music.bitchord.ui.components.MessageState
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.components.NUMBERED_ROW_DIVIDER_INSET
import com.music.bitchord.ui.components.RowMoreButton
import com.music.bitchord.ui.components.ROW_DIVIDER_INSET
import com.music.bitchord.ui.components.SHELF_CARD_WIDTH
import com.music.bitchord.ui.components.SongRow
import com.music.bitchord.ui.components.SearchPlayingBars
import com.music.bitchord.ui.components.libraryGrid
import com.music.bitchord.ui.components.LocalAppBackdrop
import com.music.bitchord.ui.components.LocalLiquidGlassEnabled
import com.music.bitchord.ui.components.backdrop.backdrops.layerBackdrop
import com.music.bitchord.ui.components.backdrop.backdrops.rememberLayerBackdrop
import com.music.bitchord.ui.components.glassIndicatorColor
import com.music.bitchord.ui.components.isGlassSupported
import com.music.bitchord.ui.components.lightweightLiquidGlass
import com.music.bitchord.ui.components.liquidGlass
import com.music.bitchord.ui.components.thumbnailBorder
import com.music.bitchord.ui.components.detailSkeleton
import com.music.bitchord.ui.components.topBarContentPadding
import com.music.bitchord.ui.components.trackColumnWidth
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.graphics.FADE_CURVE_STOPS
import com.music.bitchord.ui.graphics.smootherStep
import com.music.bitchord.ui.player.CanvasArtworkPlayer
import com.music.bitchord.ui.theme.ArtworkPalette
import com.music.bitchord.ui.theme.rememberArtworkPalette
import kotlin.math.roundToInt
import java.util.Locale

/**
 * Album / artist / playlist page. Rendered inside the main content area
 * rather than as a sheet, so the tab bar and mini player stay visible.
 *
 * The page paints itself in the artwork's own colours — one solid tint behind
 * everything, secondary text in a lighter shade of the same hue, and an accent
 * taken off the sleeve for whatever is playing. See [rememberArtworkPalette]
 * for how those are derived and kept legible.
 *
 * A release is one layer: the list, sleeve and all, on a flat colour. An
 * artist page adds [PageBackground] under it — the photograph, dissolving into
 * the tint — since that picture runs edge to edge up under the bar. Nothing in
 * either is re-blurred while the page scrolls.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    page: DetailPage,
    currentSong: Song?,
    isPlaying: Boolean,
    onSongClick: (List<Song>, Int) -> Unit,
    onSongLongPress: (Song) -> Unit,
    onSongSwipe: (Song) -> Unit,
    onShuffle: (List<Song>) -> Unit,
    /** The Play button: the songs from the top, in order. */
    onPlay: (List<Song>) -> Unit,
    onSectionItemClick: (ShelfItem) -> Unit,
    onArtistClick: (String, String) -> Unit,
    onAddSuggested: (Song) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    activeShelf: HomeShelf? = null,
    onActiveShelfChange: (HomeShelf?) -> Unit = {},
    /**
     * Holding one of the album cards on an artist page — the same menu the
     * shelves on every other tab open, so a release can be queued from
     * wherever it is seen rather than only from its own page.
     */
    onSectionItemLongPress: ((ShelfItem) -> Unit)? = null,
    /**
     * Whether the filter box is open under the header. Owned by the caller
     * because the control that opens it sits in the top bar, beside the sort
     * and overflow buttons, not on this page.
     */
    searching: Boolean = false,
    onSearchingChange: (Boolean) -> Unit = {},
    /**
     * Saves this release to the account's library, or takes it out —
     * [DetailPage.library] says which way round. Null hides the control
     * entirely, which is the answer for a guest and for the pages YouTube never
     * offers to save; there is nothing to show a signed-out user here that
     * wouldn't just be refused.
     */
    onToggleLibrary: (() -> Unit)? = null,
    /**
     * Subscribes to this artist's channel, or unsubscribes —
     * [DetailPage.subscription] says which way round. The artist page's answer
     * to [onToggleLibrary], and null in the same circumstances: a guest, or a
     * page whose header never offered the button.
     */
    onToggleSubscription: (() -> Unit)? = null,
    /** Library state of releases shown as cards on this page, by browse id. */
    releaseLibrary: Map<String, LibraryState> = emptyMap(),
    onLoadReleaseLibrary: ((String) -> Unit)? = null,
    /** Null where saving isn't offered — a guest. */
    onToggleReleaseLibrary: ((String) -> Unit)? = null,
    /**
     * How the track list is ordered — the release's own running order by
     * default, or alphabetical. Owned by the caller rather than this page
     * because the control for it lives in the top bar, alongside the account
     * photo, not in this header.
     */
    songSort: SongSort = SongSort.DEFAULT,
    /**
     * Set when this page is a device folder — Downloads, Local Music and the
     * like. The header is the same as any playlist's; under it, instead of one
     * running order, come the folder's Songs / Artists / Albums tabs. See
     * [LocalFolder].
     */
    folder: LocalFolder? = null,
    floatingBarsHeightPx: () -> Int = { 0 },
    /** Pull-to-refresh callback for cached online playlists (null for local/album/artist pages). */
    onRefreshPlaylist: (() -> Unit)? = null,
    allArtistSongsLoading: Boolean = false,
    onLoadAllArtistSongs: () -> Unit = {},
    /** Opens a nested LocalGroup (local album from artist shelf, child subfolder or breadcrumb). */
    onOpenLocalGroup: ((com.music.bitchord.data.LocalGroup) -> Unit)? = null,
    /** Opens the action menu for a nested LocalGroup (child subfolder or local artist album). */
    onLocalGroupLongPress: ((com.music.bitchord.data.LocalGroup) -> Unit)? = null,
    /**
     * Set while this playlist's songs are being rearranged: drawn in place of
     * the track list, over the same page colour, and handed the page's
     * [ArtworkPalette] so it reads as this page rather than a sheet over it.
     */
    reorder: (@Composable (ArtworkPalette) -> Unit)? = null,
) {
    val isPlaylistSyncing = rememberIsPlaylistSyncing(page.browseId, onRefreshPlaylist != null)
    var manualPlaylistRefreshing by remember(page.browseId) { mutableStateOf(false) }
    LaunchedEffect(manualPlaylistRefreshing, isPlaylistSyncing) {
        if (!manualPlaylistRefreshing) return@LaunchedEffect
        if (!isPlaylistSyncing) {
            delay(350)
            if (!isPlaylistSyncing) manualPlaylistRefreshing = false
        }
    }
    val rawSongs = (page.songs as? UiState.Success)?.data.orEmpty()
    val localRoot = LocalGroups.folderOf(page.browseId)
    val isLocalDeviceRoot = page.browseId == "local:all"
    val localMusicLayout by AppSettings.localMusicLayout.collectAsStateWithLifecycle()
    val localHubHidden by AppSettings.localHubHiddenCategories.collectAsStateWithLifecycle()
    val isLocalHub = isLocalDeviceRoot && localMusicLayout == com.music.bitchord.data.settings.LocalMusicLayout.HUB
    val isLocalCategory = LocalFolderTab.fromCategoryBrowseId(page.browseId) != null
    val localArtistPage = localRoot != null && LocalGroups.isArtist(page.browseId)
    val localDirectoryPath = remember(page.browseId) { LocalGroups.directoryPathOf(page.browseId) }
    val localPage = isLocalDeviceRoot || isLocalCategory || localRoot == "local:all" ||
        page.browseId.startsWith(OfflinePlaylists.PREFIX)
    // For nested folder tree navigation, observe the live library index only while viewing a directory.
    val allLocalForTree = if (localDirectoryPath != null) {
        com.music.bitchord.data.LocalLibraryIndex.songs.collectAsStateWithLifecycle().value
    } else emptyList()
    val context = androidx.compose.ui.platform.LocalContext.current
    val externalFallbackLabel = stringResource(R.string.local_storage_external)
    val internalStorageLabel = stringResource(R.string.local_storage_internal)
    val volumeLabels by produceState(
        initialValue = com.music.bitchord.data.LocalStorageVolumes.peekExternalDisplayLabels(),
        key1 = localDirectoryPath != null,
    ) {
        if (localDirectoryPath != null) {
            value = withContext(Dispatchers.IO) {
                com.music.bitchord.data.LocalStorageVolumes.externalDisplayLabels(context)
            }
        }
    }
    val folderTree = rememberFolderTree(
        localDirectoryPath = localDirectoryPath,
        localRoot = localRoot,
        source = allLocalForTree.ifEmpty { rawSongs },
        volumeLabels = volumeLabels,
        externalFallbackLabel = externalFallbackLabel,
        internalStorageLabel = internalStorageLabel,
    )
    val locale = LocalConfiguration.current.locales[0]
    val ignoreArticles by AppSettings.localIgnoreArticles.collectAsStateWithLifecycle()
    val trackAlphabet = remember(locale) { LocalAlphabet(locale, ignoreThe = false) }
    val groupAlphabet = remember(locale, folder?.state?.tab, ignoreArticles) {
        LocalAlphabet.forArticles(
            locale = locale,
            articles = ignoreArticles,
            allowArticleStripping = folder?.state?.tab in setOf(
                LocalFolderTab.ALBUMS, LocalFolderTab.ARTISTS, LocalFolderTab.ALBUM_ARTISTS,
            ),
        )
    }
    val artistAlbumAlphabet = remember(locale, ignoreArticles) {
        LocalAlphabet.forArticles(locale, ignoreArticles, allowArticleStripping = true)
    }
    val localArtistAlbums = remember(localArtistPage, localRoot, rawSongs, songSort, artistAlbumAlphabet) {
        if (localArtistPage) {
            val base = LocalGroups.albumsOf(localRoot ?: "local:all", rawSongs, emptyList())
                .filter { it.songs.firstOrNull()?.albumName != null }
            val albumSort = when (songSort) {
                SongSort.YEAR_DESC -> LocalMusicSort.YEAR_DESC
                SongSort.YEAR_ASC -> LocalMusicSort.YEAR_ASC
                SongSort.TITLE_ASC, SongSort.ALBUM_ASC -> LocalMusicSort.TITLE_ASC
                SongSort.TITLE_DESC, SongSort.ALBUM_DESC -> LocalMusicSort.TITLE_DESC
                SongSort.DATE_ADDED_DESC -> LocalMusicSort.DATE_ADDED
                SongSort.DATE_ADDED_ASC -> LocalMusicSort.DATE_ADDED_OLDEST
                SongSort.DATE_MODIFIED_DESC -> LocalMusicSort.DATE_MODIFIED
                SongSort.DATE_MODIFIED_ASC -> LocalMusicSort.DATE_MODIFIED_OLDEST
                SongSort.DURATION_DESC -> LocalMusicSort.DURATION_DESC
                SongSort.DURATION_ASC -> LocalMusicSort.DURATION_ASC
                SongSort.FILE_SIZE_DESC -> LocalMusicSort.FILE_SIZE_DESC
                SongSort.FILE_SIZE_ASC -> LocalMusicSort.FILE_SIZE_ASC
                SongSort.TRACK_COUNT_DESC -> LocalMusicSort.TRACK_COUNT_DESC
                SongSort.TRACK_COUNT_ASC -> LocalMusicSort.TRACK_COUNT_ASC
                else -> null
            }
            if (albumSort != null) base.sortedLocalGroups(albumSort, artistAlbumAlphabet) else base
        } else emptyList()
    }
    val localArtistAlbumById = remember(localArtistAlbums) {
        localArtistAlbums.associateBy { it.browseId }
    }
    val localArtistTopRelease = remember(localArtistPage, localArtistAlbums) {
        if (!localArtistPage || localArtistAlbums.isEmpty()) {
            null
        } else {
            val latest = localArtistAlbums.maxWithOrNull(
                compareBy<com.music.bitchord.data.LocalGroup>(
                    { g -> g.songs.maxOfOrNull { it.localYear ?: 0 } ?: 0 },
                    { g -> g.songs.maxOfOrNull { it.localDateAddedSeconds ?: 0L } ?: 0L },
                ),
            ) ?: localArtistAlbums.first()
            val year = latest.songs.mapNotNull { it.localYear?.takeIf { y -> y > 0 } }.maxOrNull()
            ShelfItem(
                title = latest.title,
                subtitle = year?.toString() ?: latest.subtitle,
                thumbnailUrl = latest.thumbnailUrl,
                videoId = null,
                browseId = latest.browseId,
            )
        }
    }
    val albumsSectionTitle = stringResource(R.string.albums)
    val localArtistAlbumsShelf = remember(localArtistPage, localArtistAlbums, albumsSectionTitle) {
        if (!localArtistPage || localArtistAlbums.isEmpty()) {
            null
        } else {
            HomeShelf(
                title = albumsSectionTitle,
                items = localArtistAlbums.map { album ->
                    val year = album.songs.mapNotNull { it.localYear?.takeIf { y -> y > 0 } }.maxOrNull()
                    ShelfItem(
                        title = album.title,
                        subtitle = year?.toString() ?: album.subtitle,
                        thumbnailUrl = album.thumbnailUrl,
                        videoId = null,
                        browseId = album.browseId,
                    )
                },
            )
        }
    }
    val allSongsTitle = stringResource(R.string.all_songs)
    LaunchedEffect(activeShelf?.moreBrowseId, page.browseId, page.type) {
        if (page.type == BrowseType.ARTIST && activeShelf?.moreBrowseId == ARTIST_ALL_SONGS_SHELF_ID) {
            onLoadAllArtistSongs()
        }
    }
    val artistId = remember(localArtistPage, rawSongs, page.title) {
        if (!localArtistPage) null else rawSongs.asSequence()
            .flatMap { song ->
                val refs = song.artists.asSequence().filter { it.name.equals(page.title, ignoreCase = true) }
                    .mapNotNull { it.browseId }
                if (song.artist.equals(page.title, ignoreCase = true)) refs + listOfNotNull(song.artistId).asSequence() else refs
            }
            .filter { it.startsWith("UC") }.distinct().take(2).toList().singleOrNull()
    }
    var localArtistPhoto by remember(artistId, page.title) { mutableStateOf<String?>(null) }
    LaunchedEffect(artistId, page.title) {
        val id = artistId ?: return@LaunchedEffect
        localArtistPhoto = YtMusicRepository.artistLanding(id).getOrNull()
            ?.takeIf { it.name?.equals(page.title, ignoreCase = true) == true }
            ?.thumbnailUrl
    }
    // A folder keeps its own sort — the one its top bar menu sets — rather
    // than the per-page one a release takes.
    val folderSort = folder?.let { it.state.sortFor(it.state.tab, it.sort) }
    val groupSort = folderSort ?: LocalMusicSort.TITLE_ASC
    val hiResActive = folder?.state?.let { it.tab == LocalFolderTab.HI_RES || it.hiResOnly } == true
    val filteredRawSongs = remember(rawSongs, hiResActive) {
        if (hiResActive) rawSongs.filter { it.sourceHiRes } else rawSongs
    }
    val recentPlayedKeys by com.music.bitchord.data.LocalPlayHistory.recentKeys.collectAsStateWithLifecycle()
    val localPlayCounts by com.music.bitchord.data.LocalPlayHistory.playCounts.collectAsStateWithLifecycle()
    val activeTab = folder?.state?.tab
    val recent = activeTab == LocalFolderTab.RECENTLY_ADDED
    val preservePlayedOrder = activeTab == LocalFolderTab.RECENTLY_PLAYED || activeTab == LocalFolderTab.MOST_PLAYED
    // Snapshot play-history ordering when entering Recently/Most Played so tapping a row
    // does not jump tracks out from under the user's finger while browsing the list.
    val snapshotRecentKeys = remember(page.browseId, activeTab, filteredRawSongs) { recentPlayedKeys }
    val snapshotPlayCounts = remember(page.browseId, activeTab, filteredRawSongs) { localPlayCounts }
    val recentSongs = remember(filteredRawSongs, activeTab, snapshotRecentKeys, snapshotPlayCounts) {
        when (activeTab) {
            LocalFolderTab.RECENTLY_ADDED -> recentlyAddedTracks(filteredRawSongs)
            LocalFolderTab.RECENTLY_PLAYED -> com.music.bitchord.data.LocalPlayHistory.resolveRecentlyPlayed(filteredRawSongs, snapshotRecentKeys)
            LocalFolderTab.MOST_PLAYED -> com.music.bitchord.data.LocalPlayHistory.resolveMostPlayed(filteredRawSongs, snapshotPlayCounts, snapshotRecentKeys)
            else -> filteredRawSongs
        }
    }
    val playlistCount = folder?.playlists?.size ?: 0
    val initialStaticHubCounts = remember(rawSongs, playlistCount, isLocalHub) {
        if (isLocalHub && rawSongs.size <= 400) computeStaticHubCounts(rawSongs, playlistCount) else LocalHubCounts()
    }
    val staticHubCounts by produceState(
        initialValue = initialStaticHubCounts,
        key1 = rawSongs,
        key2 = playlistCount,
        key3 = isLocalHub,
    ) {
        value = if (!isLocalHub) {
            LocalHubCounts()
        } else if (rawSongs.size <= 400) {
            initialStaticHubCounts
        } else {
            withContext(Dispatchers.Default) { computeStaticHubCounts(rawSongs, playlistCount) }
        }
    }
    val initialHubCounts = remember(staticHubCounts, rawSongs, recentPlayedKeys, localPlayCounts, isLocalHub) {
        if (isLocalHub && rawSongs.size <= 400) {
            staticHubCounts.withPlayHistory(rawSongs, recentPlayedKeys, localPlayCounts)
        } else {
            staticHubCounts
        }
    }
    val hubCounts by produceState(
        initialValue = initialHubCounts,
        key1 = staticHubCounts,
        key2 = rawSongs,
        key3 = Triple(recentPlayedKeys, localPlayCounts, isLocalHub),
    ) {
        value = if (!isLocalHub) {
            LocalHubCounts()
        } else if (rawSongs.size <= 400) {
            initialHubCounts
        } else {
            withContext(Dispatchers.Default) {
                staticHubCounts.withPlayHistory(rawSongs, recentPlayedKeys, localPlayCounts)
            }
        }
    }
    val sortCacheKey = "${page.browseId}|${folderSort?.name}|${songSort.name}|${activeTab?.name}|$hiResActive|${trackAlphabet.cacheKey}"
    val newestFirstDateOrder = com.music.bitchord.data.playlist.isNewestFirstPlaylist(page.browseId)
    fun computeSorted(source: List<Song>): List<Song> =
        if (preservePlayedOrder) source
        else LocalGroups.getOrComputeSortedSongs(source, sortCacheKey) {
            if (folderSort != null) source.sortedForLibrary(folderSort, trackAlphabet)
            else source.sortedForDetail(songSort, trackAlphabet, newestFirstDateOrder)
        }
    val scanProgress = if (folder?.onRefreshIndex != null) {
        val phases = remember {
            com.music.bitchord.data.LocalLibraryIndex.progress
                .map { it.copy(processed = 0, total = 0, discovered = 0) }
                .distinctUntilChanged()
        }
        val initialPhase = com.music.bitchord.data.LocalLibraryIndex.progress.value
            .copy(processed = 0, total = 0, discovered = 0)
        phases.collectAsStateWithLifecycle(initialValue = initialPhase).value
    } else com.music.bitchord.data.LocalLibraryIndex.ScanProgress()
    // The initial index can be large, so prepare it off-thread. Once that
    // snapshot has appeared, a menu change only sorts the same in-memory rows.
    val hasPreparedThisInput = remember(recentSongs) { mutableStateOf(false) }
    val cachedSorted = LocalGroups.peekCachedSortedSongs(recentSongs, sortCacheKey)
        ?: if ((!scanProgress.isActive && recentSongs.size <= 400) || hasPreparedThisInput.value) {
            computeSorted(recentSongs)
        } else null
    val preparedLocalSongs = if (localPage && recentSongs.isNotEmpty()) {
        rememberPreparedLocalRows(sortCacheKey, recentSongs, cachedSorted, ::computeSorted)
    } else null
    SideEffect {
        if (!hasPreparedThisInput.value &&
            LocalGroups.peekCachedSortedSongs(recentSongs, sortCacheKey) != null
        ) hasPreparedThisInput.value = true
    }
    val localSongsPreparing = localPage && recentSongs.isNotEmpty() && preparedLocalSongs == null
    val songs = if (localPage) {
        preparedLocalSongs.orEmpty()
    } else if (recentSongs.isEmpty()) {
        emptyList()
    } else {
        // Key on (browseId, sortCacheKey) so continuation appends on >400-song playlists
        // retain the previous sorted list until the background sort finishes without
        // flashing unsorted rows, while removals and default-order reorders apply immediately.
        var asyncSorted by remember(page.browseId, sortCacheKey) { mutableStateOf<List<Song>?>(cachedSorted) }
        LaunchedEffect(recentSongs, sortCacheKey, cachedSorted) {
            asyncSorted = cachedSorted ?: withContext(Dispatchers.Default) { computeSorted(recentSongs) }
        }
        val prev = asyncSorted
        val retained = when {
            cachedSorted != null -> cachedSorted
            prev == null -> recentSongs
            recentSongs.size > prev.size -> prev
            recentSongs.size < prev.size -> {
                val presentKeys = recentSongs.mapTo(HashSet(recentSongs.size)) { it.setVideoId ?: it.videoId }
                prev.filter { (it.setVideoId ?: it.videoId) in presentKeys }
            }
            songSort == SongSort.DEFAULT -> recentSongs
            else -> prev
        }
        retained
    }
    // What a numbered row shows regardless of [songSort] — an album's track
    // numbers are the sleeve's own and must not relabel themselves to match
    // wherever a sort put the row. An album grouped off a device's files
    // numbers from its tags where they say, since a release with a track
    // missing must not renumber the rest.
    val originalTrackNumbers = remember(rawSongs, folder != null) {
        if (folder != null) emptyMap()
        else {
            val byTag = rawSongs.useTrackTags()
            rawSongs.withIndex().associate { (i, s) -> s.videoId to ((if (byTag) s.trackNumber else null) ?: (i + 1)) }
        }
    }
    val isArtist = page.type == BrowseType.ARTIST
    val isArtistLayout = isArtist || localArtistPage
    val isLocalAlbum = localRoot != null && LocalGroups.isAlbum(page.browseId)
    // Whether the top release card's album is already saved isn't on the shelf
    // item; it is read off the album once, as soon as the card is known.
    val topReleaseId = if (isArtist) page.sections.topRelease()?.browseId else null
    LaunchedEffect(topReleaseId) { topReleaseId?.let { onLoadReleaseLibrary?.invoke(it) } }
    // Apple Music's hero photo and title logo for this artist, found by name and
    // confirmed by a shared title in both catalogues — so it waits for the
    // page's songs. Works for both online and local artist/album-artist pages
    // (including in Pure Local Mode) and falls back silently when offline.
    val isGenericArtistName = remember(page.title) {
        val norm = page.title.trim().lowercase(java.util.Locale.ROOT)
        norm.isEmpty() || norm in GENERIC_ARTIST_NAMES
    }
    val songsLoading = page.songs is UiState.Loading
    // Opened from a track, the title is the whole credit ("A, B & C") until the
    // page loads and swaps in the one artist's name. Searching a credit finds
    // nobody, so a title that reads as several artists waits for that swap; any
    // other name starts the moment the page opens.
    val nameSettled = !page.title.looksLikeCredit() || page.songs !is UiState.Loading
    val artistHeaderArt = rememberArtistHeaderArtState(
        page = page,
        rawSongs = rawSongs,
        localArtistAlbums = localArtistAlbums,
        isArtistLayout = isArtistLayout,
        localArtistPage = localArtistPage,
        isGenericArtistName = isGenericArtistName,
        songsLoading = songsLoading,
        nameSettled = nameSettled,
    )
    val appleArt = artistHeaderArt.appleArt
    val appleChecked = artistHeaderArt.appleChecked
    val signature = artistHeaderArt.signature
    val negativeRev by com.music.bitchord.data.LocalArtwork.negativeCacheRevision.collectAsStateWithLifecycle()
    val localArtistFallbackCover = remember(localArtistPage, rawSongs, negativeRev) {
        if (localArtistPage) LocalGroups.bestCover(rawSongs) else null
    }
    val effectivePageThumbUrl = remember(page.thumbnailUrl, negativeRev) { page.thumbnailUrl.takeIfKnownArtwork() }
    val isLocalPlaylist = OfflinePlaylists.isOfflinePlaylist(page.browseId) && !OfflinePlaylists.isLikedPage(page.browseId)
    val isLocalDirectory = localDirectoryPath != null
    val hasCustomPlaylistCover = isLocalPlaylist && OfflinePlaylists.get(page.browseId)?.customCoverUrl() != null
    val collageCovers = remember(isLocalPlaylist, hasCustomPlaylistCover, isLocalDirectory, rawSongs, folderTree, negativeRev) {
        val src = folderTree?.allRecursiveSongs ?: rawSongs
        if ((isLocalPlaylist && !hasCustomPlaylistCover) || isLocalDirectory) {
            LocalGroups.latestUniqueCovers(src, newestFirst = false, byDateAdded = isLocalDirectory, limit = 4)
        } else emptyList()
    }
    val isLocalRootLibrary = isLocalDeviceRoot || isLocalCategory ||
        page.browseId == "local:smb" || page.browseId == "local:webdav" || page.browseId == "local:jellyfin"
    val isLikedOfflinePage = OfflinePlaylists.isLikedPage(page.browseId)
    val localBestCoverBase = remember(isLocalRootLibrary, isLikedOfflinePage, effectivePageThumbUrl, rawSongs, negativeRev) {
        if (isLocalRootLibrary || isLikedOfflinePage || effectivePageThumbUrl != null) null
        else LocalGroups.bestCover(rawSongs)
    }
    val remoteGroupCover = rememberRemoteGroupArtworkUrl(
        if (!isLocalRootLibrary && !isLikedOfflinePage &&
            effectivePageThumbUrl == null && localBestCoverBase == null && collageCovers.isEmpty()
        ) {
            folderTree?.allRecursiveSongs ?: rawSongs
        } else {
            emptyList()
        },
    )
    val localBestCover = localBestCoverBase ?: remoteGroupCover
    val effectiveLocalArtistHero = localArtistPhoto.takeIfKnownArtwork()
        ?: effectivePageThumbUrl
        ?: localArtistFallbackCover
        ?: if (localArtistPage) remoteGroupCover else null
    val detailArtworkUrl = appleArt?.heroUrl
        ?: if (collageCovers.isNotEmpty()) collageCovers.first().takeIfKnownArtwork()
        else (effectiveLocalArtistHero ?: effectivePageThumbUrl ?: localBestCover)
    val paletteState = rememberDetailPalette(
        imageUrl = detailArtworkUrl,
        keyColors = appleArt?.keyColors(),
        canUseMesh = !isLocalHub && !isLocalRootLibrary,
    )
    val palette = paletteState.palette

    // Narrowing the running order in place — the release equivalent of the
    // filter box on the Local Music tab, and the one thing a long track list
    // needs that scrolling can't give it. [searching] says whether it is open;
    // the text itself is the page's, and goes when the box does: a filter left
    // on an album that was closed and reopened would be a page that appears to
    // have lost most of its tracks.
    var query by rememberSaveable(page.browseId) { mutableStateOf("") }
    // Whether the field still owes the keyboard an appearance. Held here rather
    // than in the field, which is a row in a lazy list: scrolled out of sight it
    // is disposed, and a field that asks for focus every time it is composed
    // would throw the keyboard back up each time it scrolled into view.
    var focusSearch by remember(page.browseId) { mutableStateOf(false) }
    var shelfQuery by rememberSaveable(page.browseId, activeShelf?.title) { mutableStateOf("") }
    var focusShelfSearch by remember(page.browseId, activeShelf?.title) { mutableStateOf(false) }
    val closeSearch = { onSearchingChange(false) }
    // Back closes the search first — this handler is registered after the one
    // that pops the page, so it is the one that answers while it's enabled.
    BackHandler(enabled = searching) { closeSearch() }

    // Each surviving row still knows where it sat in the full running order, so
    // an album's track numbers stay the album's rather than becoming positions
    // in the filtered list.
    // Debounce search on large libraries (> 400 tracks) so typing never blocks the UI thread on DAPs/Head-Units.
    val effectiveQuery by produceState(initialValue = query, key1 = query, key2 = songs.size > 400) {
        if (query.isBlank() || songs.size <= 400) {
            value = query
        } else {
            delay(120L)
            value = query
        }
    }
    // With nothing typed this is the whole list, on a device folder too. A state
    // that is produced keeps its last value while the next is computed, so the
    // first letter finds the full list still standing here for the frame it takes
    // to filter it; held empty, it read as "Nothing matches" for that frame.
    // The first value is worked out once: the parameter would be evaluated on every
    // recomposition and thrown away, a full copy of a big library each time.
    val needsIndexedMatches = folder == null || effectiveQuery.isNotBlank()
    val firstMatches = remember {
        if (!needsIndexedMatches) emptyList()
        else if (effectiveQuery.isBlank()) songs.withIndex().toList()
        else songs.matching(effectiveQuery)
    }
    val matches by produceState(
        initialValue = firstMatches,
        key1 = songs,
        key2 = effectiveQuery,
        key3 = needsIndexedMatches,
    ) {
        if (!needsIndexedMatches) {
            value = emptyList()
            return@produceState
        }
        fun compute() = if (effectiveQuery.isBlank()) songs.withIndex().toList() else songs.matching(effectiveQuery)
        value = if (songs.size > 400) withContext(Dispatchers.Default) { compute() } else compute()
    }
    val hubPlaylists = folder?.playlists.orEmpty()
    val hubSearchResult by produceState(
        initialValue = LocalHubSearchResult(),
        key1 = rawSongs,
        key2 = hubPlaylists,
        key3 = if (isLocalHub && searching) effectiveQuery else "",
    ) {
        if (!isLocalHub || !searching || effectiveQuery.isBlank()) {
            value = LocalHubSearchResult()
        } else {
            value = withContext(Dispatchers.Default) {
                computeLocalHubSearch(rawSongs, hubPlaylists, effectiveQuery)
            }
        }
    }
    // What a tap plays: derived strictly from `matches` whenever `matches` drives
    // the visible list so async `produceState` recomputation on >400-track playlists
    // can never pair a tapped row from `matches` with a different index in `songs`.
    val queue = remember(songs, matches, needsIndexedMatches) {
        if (!needsIndexedMatches) songs else matches.map { it.value }
    }
    // A tap on a search result plays that song and carries on through the whole
    // library in its running order, not only through the matches; the songs
    // narrowed to are listed, the library is what plays on.
    val playFromLibrary: (List<Song>, Int) -> Unit = { list, index ->
        // `matches` is rebuilt after the library changes (a sort, a rescan), so
        // an index it still holds from the old list is only trusted when it
        // lands on the very song that was tapped.
        val tapped = list.getOrNull(index)
        val original = if (localPage && effectiveQuery.isNotBlank()) {
            matches.getOrNull(index)?.index?.takeIf { songs.getOrNull(it)?.videoId == tapped?.videoId }
        } else null
        if (original != null) onSongClick(songs, original) else onSongClick(list, index)
    }
    // A local search's filter field stays pinned under the top bar while the list
    // scrolls, on every tab, so the text can be changed from anywhere in it.
    val pinSearch = searching && localPage
    // Play and Shuffle sit inside that field: only for a list of songs, not on the
    // Albums or Artists tabs, which list groups. Present from the moment the search
    // opens, playing the whole list while nothing is typed.
    val searchPlays = pinSearch && folder?.state?.tab?.isTrackList != false
    val localSongKeys = remember(queue) { uniqueKeys(queue) { "local-song:${it.videoId}" } }
    // Resolve the highlighted track only when the queue or current song changes,
    // not whenever the lazy list recomposes while scrolling.
    val currentQueueRow = remember(queue, currentSong) { playingRowMatcher(queue, currentSong) }
    val suggested = remember(page.suggestedSongs, effectiveQuery) {
        page.suggestedSongs.matching(effectiveQuery).map { it.value }
    }

    val suggestedKeys = remember(suggested) { uniqueKeys(suggested) { it.videoId } }
    val displayedSections = remember(page.sections, localArtistPage, searching, localArtistAlbumsShelf) {
        if (localArtistPage && !searching && localArtistAlbumsShelf != null) {
            listOf(localArtistAlbumsShelf)
        } else {
            page.sections
        }
    }
    val sectionKeys = remember(displayedSections) { uniqueKeys(displayedSections) { it.title } }
    val handleSectionItemClick: (ShelfItem) -> Unit = { item ->
        val localGroup = item.browseId?.let { localArtistAlbumById[it] }
        if (localGroup != null && onOpenLocalGroup != null) {
            onOpenLocalGroup(localGroup)
        } else {
            onSectionItemClick(item)
        }
    }
    val handleSectionItemLongPress: ((ShelfItem) -> Unit)? =
        if (onSectionItemLongPress != null || (localArtistPage && onLocalGroupLongPress != null)) {
            { item ->
                val localGroup = item.browseId?.let { localArtistAlbumById[it] }
                if (localGroup != null && onLocalGroupLongPress != null) {
                    onLocalGroupLongPress(localGroup)
                } else {
                    onSectionItemLongPress?.invoke(item)
                }
            }
        } else null

    // A device folder's tab and Downloads selection. The selection answers
    // Back before the search does: it is registered after it, so it is asked
    // first while it is on.
    val folderState = folder?.state
    val (folderGroups, folderGroupsLoading) = if (folder != null && folderState != null) {
        rememberLocalFolderGroups(page.browseId, folder, folderState.tab, filteredRawSongs, effectiveQuery, scanProgress.isActive)
    } else {
        emptyList<com.music.bitchord.data.LocalGroup>() to false
    }
    BackHandler(enabled = folderState?.selecting == true) { folderState?.clear() }

    // What marks a row as already downloaded, tinted from the sleeve like the
    // rest of the page. Null on any page that is itself a reading of this
    // device — the Downloads folder, one downloaded playlist — where every row
    // qualifies and the badge would be decoration rather than information.
    val downloadedTint = palette.accent.takeUnless { page.browseId.startsWith("local:") }

    // Animated cover art on the header, the same feature the player has.
    // Albums only: a playlist's artwork is a collage and an artist page's is a
    // photograph, and neither is something a label publishes a canvas for.
    val canvasEnabled by AppSettings.animatedCanvas.collectAsStateWithLifecycle()
    val fullBleedArtwork by AppSettings.fullBleedDetailArtwork.collectAsStateWithLifecycle()
    val prioritizeSpotifyCanvas by AppSettings.effectivePrioritizeSpotifyCanvas.collectAsStateWithLifecycle()
    val disableSpotifyCanvas by AppSettings.disableSpotifyCanvas.collectAsStateWithLifecycle()
    // The credit line the header shows is the artist as far as the catalogue
    // services are concerned. A browse card's subtitle sometimes omits it, in
    // which case the tracks themselves know who it is.
    val credit = if (isLocalAlbum) {
        resolveLocalAlbumCanvasCredit(rawSongs)
            .ifBlank { page.headerLines(songs.size).first.ifBlank { songs.firstOrNull()?.artist.orEmpty() } }
    } else {
        page.headerLines(songs.size).first.ifBlank { songs.firstOrNull()?.artist.orEmpty() }
    }
    var canvas by remember(page.browseId) { mutableStateOf<CanvasArtwork?>(null) }
    LaunchedEffect(page.browseId, page.title, credit, songsLoading, canvasEnabled, prioritizeSpotifyCanvas, disableSpotifyCanvas) {
        // An artist's clip is set below, by the lookup that finds it.
        if (isArtistLayout) return@LaunchedEffect
        val isAlbumPage = page.type == BrowseType.ALBUM || isLocalAlbum
        if (!canvasEnabled || !isAlbumPage) {
            canvas = null
            return@LaunchedEffect
        }
        // Wait for local album tracks to populate before looking up so a
        // placeholder subtitle never locks a permanent miss in CanvasRepository.
        if (isLocalAlbum && songsLoading && rawSongs.isEmpty()) return@LaunchedEffect
        // As on the player: the credit fills in once the tracks load, so this
        // can run twice. Keep a clip that is already playing if the second
        // pass comes back empty.
        if (disableSpotifyCanvas && canvas?.source == CanvasSource.SPOTIFY) canvas = null
        val lookupCredit = if (isLocalAlbum) primaryArtistForArtworkLookup(credit).ifBlank { credit } else credit
        canvas = CanvasRepository.canvasForAlbum(page.title, lookupCredit) ?: canvas
    }
    // An artist's clip comes with the same Apple lookup as its photograph.
    val artistVideo = appleArt?.videoUrl
    LaunchedEffect(artistVideo, canvasEnabled, isArtistLayout) {
        if (isArtistLayout) canvas = artistVideo?.takeIf { canvasEnabled }?.let { CanvasArtwork(url = it) }
    }
    val visibleCanvas = canvas?.takeIf { !disableSpotifyCanvas || it.source != CanvasSource.SPOTIFY }

    // Opening the search carries the page up to it, so the field lands just
    // clear of the frosted bar with the tracks under it rather than at the foot
    // of a screen still filled with artwork. Done as an effect rather than in
    // the tap, so the row it scrolls to is already in the list by the time it
    // runs.
    val searchStop = with(LocalDensity.current) { topBarContentPadding().roundToPx() }
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val activeDetailListState = listState
    LaunchedEffect(searching, activeDetailListState, activeShelf?.title) {
        if (activeShelf != null) {
            if (searching) {
                focusShelfSearch = true
            } else {
                shelfQuery = ""
                focusShelfSearch = false
            }
            return@LaunchedEffect
        }
        if (searching) {
            focusSearch = true
            // A local page folds its Play and Shuffle away as the search opens:
            // let that finish, or the scroll chases a header still changing height.
            if (localPage && !reduceAnimation) delay(HEADER_COLLAPSE_MS)
            activeDetailListState.animateScrollToItem(SEARCH_ITEM_INDEX, -searchStop)
        } else {
            query = ""
        }
    }

    AnimatedContent(
        targetState = activeShelf,
        transitionSpec = {
            val isPush = targetState != null && initialState == null
            if (reduceAnimation) {
                if (isPush) {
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
            } else if (isPush) {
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
        },
        label = "artist_shelf_transition",
        modifier = modifier.fillMaxSize().clipToBounds(),
    ) { targetShelf ->
        if (targetShelf == null) {
            val effectiveListState = listState
            // An artist's photograph dissolves into [ArtworkPalette.wash]; a
            // release's sleeve sits framed on one flat colour with nothing to
            // dissolve, so it takes the same [ArtworkPalette.background] the
            // bars at either end of the screen are already fading into.
            val pageColor = if (isArtistLayout && fullBleedArtwork) palette.wash else palette.background
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides palette.onBackground) {
            BoxWithConstraints(Modifier.fillMaxSize().background(pageColor)) {
                if (paletteState.useMesh) {
                    DetailMeshBackdrop(
                        imageUrl = detailArtworkUrl,
                        fallback = pageColor,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                val layoutDir = LocalLayoutDirection.current
                val safeHorizontal = horizontalSafeInsets.asPaddingValues()
                val safeStart = safeHorizontal.calculateStartPadding(layoutDir)
                val safeEnd = safeHorizontal.calculateEndPadding(layoutDir)
                val safeWidth = (maxWidth - safeStart - safeEnd).coerceAtLeast(240.dp)
                // Measured rather than read off the window. The player runs
                // full-screen at every window size, so this page's own width in
                // landscape is the *whole* window. Straight off that width, the ratio hands back
                // a picture taller than the window itself — the artwork and track list
                // end up scrolled out of sight beneath what reads as a blank page.
                // Capping against the window's own height is what keeps the ratio's
                // math honest once the width it's fed is no longer guaranteed to be
                // the narrow one it was written for.
                val artHeight = (maxWidth / ARTIST_PHOTO_RATIO).coerceAtMost(maxHeight * 0.6f)
                val sleeveSize = (maxWidth * SLEEVE_FRACTION).coerceAtMost(maxHeight * SLEEVE_MAX_HEIGHT)
                val isCompactLandscape = maxWidth > maxHeight && maxHeight < 480.dp
                val fullBleedMaxHeight = maxHeight * if (isCompactLandscape) FULL_BLEED_COMPACT_MAX_HEIGHT else FULL_BLEED_MAX_HEIGHT
                // A folder's grid view: the same column count the Library's
                // "Show all" grids reach at this width.
                val tab = folderState?.tab
                val grouped = tab != null && !tab.isTrackList
                val titleSort = if (grouped) groupSort else folderSort
                val alphabetic = titleSort == LocalMusicSort.TITLE_ASC || titleSort == LocalMusicSort.TITLE_DESC ||
                    (titleSort == null && songSort in setOf(SongSort.TITLE_ASC, SongSort.TITLE_DESC))
                val indexAlphabet = if (grouped) groupAlphabet else trackAlphabet
                val libraryScrollStyle by AppSettings.libraryScrollStyle.collectAsStateWithLifecycle()
                val useScrollBar = libraryScrollStyle == com.music.bitchord.data.settings.LibraryScrollStyle.SCROLL_BAR
                val isImmersiveArtistOrAlbum = isArtistLayout || page.type == BrowseType.ALBUM || isLocalAlbum
                val suppressFastScroll = isLocalHub || isImmersiveArtistOrAlbum
                val totalScrollItems = if (grouped) folderGroups.size else queue.size
                val letterCacheKey = remember(alphabetic, grouped, folderGroups, queue, indexAlphabet, useScrollBar, suppressFastScroll) {
                    if (!alphabetic || useScrollBar || suppressFastScroll) {
                        ""
                    } else if (grouped) {
                        "g:${System.identityHashCode(folderGroups)}:${folderGroups.size}:${folderGroups.firstOrNull()?.browseId.orEmpty()}:${folderGroups.lastOrNull()?.browseId.orEmpty()}:${indexAlphabet.cacheKey}"
                    } else {
                        "s:${System.identityHashCode(queue)}:${queue.size}:${queue.firstOrNull()?.videoId.orEmpty()}:${queue.lastOrNull()?.videoId.orEmpty()}:${indexAlphabet.cacheKey}"
                    }
                }
                val initialLetterOffsets = remember(letterCacheKey) {
                    if (letterCacheKey.isEmpty()) emptyMap()
                    else LocalGroups.peekLetterPositions(letterCacheKey)
                        ?: if (totalScrollItems <= 400) {
                            LocalGroups.getOrComputeLetterPositions(letterCacheKey) {
                                val items = if (grouped) {
                                    folderGroups.map { it.title to it.sortTitle }
                                } else {
                                    queue.map { it.title to it.localTitleSort }
                                }
                                localLetterPositionsExplicit(items, 0, 1, indexAlphabet)
                            }
                        } else emptyMap()
                }
                val baseLetterOffsets by produceState(
                    initialValue = initialLetterOffsets,
                    key1 = letterCacheKey,
                ) {
                    if (letterCacheKey.isEmpty()) {
                        value = emptyMap()
                        return@produceState
                    }
                    LocalGroups.peekLetterPositions(letterCacheKey)?.let {
                        value = it
                        return@produceState
                    }
                    value = withContext(Dispatchers.Default) {
                        LocalGroups.getOrComputeLetterPositions(letterCacheKey) {
                            val items = if (grouped) {
                                folderGroups.map { it.title to it.sortTitle }
                            } else {
                                queue.map { it.title to it.localTitleSort }
                            }
                            localLetterPositionsExplicit(items, 0, 1, indexAlphabet)
                        }
                    }
                }
                val sections = baseLetterOffsets.size
                val listScrollable by remember(effectiveListState) {
                    derivedStateOf { effectiveListState.canScrollForward || effectiveListState.canScrollBackward }
                }
                val totalLazyItems by remember(effectiveListState) {
                    derivedStateOf { effectiveListState.layoutInfo.totalItemsCount }
                }
                var letterPreview by remember(page.browseId, tab) { mutableStateOf<String?>(null) }
                // Guarantee zero dead-zones on scrollable lists and playlists, while keeping
                // immersive Artist, Album Artist, and Album screens (both Local and Online)
                // completely clean with zero vertical scroll bar, A–Z rail, or 32dp gutter overlap.
                val showAlphabetRail = !suppressFastScroll && !useScrollBar && alphabetic && sections > 1
                val showContinuousBar = !suppressFastScroll && !showAlphabetRail && (totalScrollItems >= 12 || listScrollable)
                val hasFastScroll = !suppressFastScroll && (showAlphabetRail || showContinuousBar)
                // Keep the 32.dp right gutter strictly deterministic before layout so rows and
                // grid column counts never jump sideways after the first frame.
                val reserveGutter = !suppressFastScroll && reorder == null && (
                    showAlphabetRail || totalScrollItems >= 12
                    )
                val wantedGutter = if (reserveGutter) 32.dp else 0.dp
                // Kept as it was while a search is open: the letters come from the
                // matches, so a few of them leave one section and the gutter would
                // switch off, widening every row sideways as the text is typed.
                // Per tab, and while searching it only grows: a search restored already
                // open (a rotation) or a list still loading starts from what is wanted
                // then, and widens to it once it is known, never the other way round.
                var keptGutter by remember(page.browseId, tab) { mutableStateOf(wantedGutter) }
                if (keptGutter != wantedGutter && (!searching || wantedGutter > keptGutter)) {
                    SideEffect { keptGutter = wantedGutter }
                }
                val gutter = if (searching) keptGutter else wantedGutter
                val gridColumns = libraryGrid(safeWidth - PAGE_GUTTER * 2 - gutter).columns
                val tabFadeAlpha = remember(page.browseId) { Animatable(1f) }
                val tabSlideOffset = remember(page.browseId) { Animatable(0f) }
                var previousFolderTab by remember(page.browseId) { mutableStateOf(folderState?.tab) }
                val currentFolderTab = folderState?.tab
                LaunchedEffect(currentFolderTab, reduceAnimation) {
                    val prev = previousFolderTab
                    previousFolderTab = currentFolderTab
                    if (prev != null && currentFolderTab != null && prev != currentFolderTab) {
                        if (reduceAnimation) {
                            val dir = if (currentFolderTab.ordinal >= prev.ordinal) 1f else -1f
                            tabFadeAlpha.snapTo(1f)
                            tabSlideOffset.snapTo(dir * 28f)
                            tabSlideOffset.animateTo(0f, tween(150, easing = FastOutSlowInEasing))
                        } else {
                            tabSlideOffset.snapTo(0f)
                            tabFadeAlpha.snapTo(0.25f)
                            tabFadeAlpha.animateTo(1f, tween(150, easing = FastOutSlowInEasing))
                        }
                    }
                }
                val tabTransitionModifier = if (currentFolderTab != null) {
                    Modifier.graphicsLayer {
                        if (reduceAnimation) {
                            translationX = tabSlideOffset.value
                        } else {
                            alpha = tabFadeAlpha.value
                        }
                    }
                } else {
                    Modifier
                }
                val tabScrollScope = rememberCoroutineScope()
                val tabStickyPx = with(LocalDensity.current) { topBarContentPadding().roundToPx() }
                // The pinned search field, when a local search has one, sits above the pinned tabs.
                val searchBarPx = if (pinSearch) with(LocalDensity.current) { SEARCH_BAR_HEIGHT.roundToPx() } else 0
                // Single source of truth for header row indices above the list content.
                val hasAlbumAbout = !page.description.isNullOrBlank() && page.type == BrowseType.ALBUM
                val hasTabNote = (folder?.tabs?.size ?: 0) <= 1 && !searching && queue.isNotEmpty() &&
                    tab in setOf(LocalFolderTab.RECENTLY_ADDED, LocalFolderTab.RECENTLY_PLAYED, LocalFolderTab.MOST_PLAYED)
                val showTreePrefix = localDirectoryPath != null && folderTree != null && !searching && onOpenLocalGroup != null
                val listLayoutSpec = computeDetailListLayoutSpec(
                    searching = searching,
                    hasAlbumAbout = hasAlbumAbout,
                    hasTabsOrNote = (folder?.tabs?.size ?: 0) > 1 || hasTabNote,
                    hasScanBanner = scanProgress.phase != com.music.bitchord.data.LocalLibraryIndex.ScanPhase.IDLE ||
                        scanProgress.revokedFolders.isNotEmpty(),
                    hasBackgroundStatus = folder?.onManageFolders != null,
                    hasCreatePlaylistRow = tab == LocalFolderTab.PLAYLISTS && !searching && folder?.onCreatePlaylist != null,
                    hasImportPlaylistRow = tab == LocalFolderTab.PLAYLISTS && !searching && folder?.onImportPlaylist != null,
                    hasBreadcrumbsRow = showTreePrefix && (folderTree?.breadcrumbs?.size ?: 0) > 1,
                    childFolderCount = if (showTreePrefix) (folderTree?.childFolders?.size ?: 0) else 0,
                )
                val tabsRowIndex = listLayoutSpec.tabsRowIndex
                val keepsScroll = folder != null && folderState != null && (page.browseId == "local:all" || isLocalCategory)
                val folderTabsScroll = rememberScrollState()
                val scrollHandlers = rememberLocalDetailScrollHandlers(
                    browseId = page.browseId,
                    keepsScroll = keepsScroll,
                    folderState = folderState,
                    listState = listState,
                    tabScrollScope = tabScrollScope,
                    tabsRowIndex = tabsRowIndex,
                    tabStickyPx = tabStickyPx,
                    searchBarPx = searchBarPx,
                    searching = searching,
                    rowsLoading = folderGroupsLoading || localSongsPreparing,
                )
                val onSelectFolderTab = scrollHandlers.onSelectFolderTab
                val onReselectFolderTab = scrollHandlers.onReselectFolderTab

                // The artist photo is drawn behind the list rather than in it, so
                // both need to agree on its height without being able to ask each
                // other — see [artHeight]. A release has no such layer: its sleeve
                // is an ordinary item at the top of the list.
                val artistHeroUrl = appleArt?.heroUrl ?: if (isArtist) null else effectiveLocalArtistHero
                if (isArtistLayout && fullBleedArtwork) {
                    PageBackground(
                        page = page,
                        palette = palette,
                        canvas = visibleCanvas,
                        artHeight = artHeight,
                        listState = effectiveListState,
                        heroUrl = artistHeroUrl,
                        overMesh = paletteState.useMesh,
                        modifier = Modifier.matchParentSize(),
                    )
                }

                // Foreground content (song lists, headers, grids, fast-scroll rails)
                // stays strictly inside horizontal safe insets so the front camera
                // cutout or side navigation bar never blocks interactive rows in landscape.
                val canPinTabs = !isLocalHub && folder != null && folderState != null && folder.tabs.size > 1 &&
                    !folder.isNotConfigured && !folderState.selecting
                val stickyTopPx = with(LocalDensity.current) { topBarContentPadding().roundToPx() }
                val pinnedBarHeight = if (isCompactLandscape) 48.dp else 56.dp
                val pinnedBarHeightPx = with(LocalDensity.current) { pinnedBarHeight.toPx().coerceAtLeast(1f) }
                val showStickyTabs by remember(effectiveListState, stickyTopPx, searchBarPx, canPinTabs, tabsRowIndex) {
                    derivedStateOf {
                        if (!canPinTabs) {
                            false
                        } else {
                            val tabsInfo = effectiveListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "folder-tabs" }
                            if (tabsInfo != null) {
                                // With a search field above the tabs, the pinned tabs sit
                                // below the pinned field, so the real ones are taken over there.
                                tabsInfo.offset <= stickyTopPx + searchBarPx
                            } else {
                                effectiveListState.firstVisibleItemIndex >= tabsRowIndex
                            }
                        }
                    }
                }
                val reduceDynamicBlurTabs by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
                val progressiveBlurTabs by AppSettings.progressiveBlur.collectAsStateWithLifecycle()
                val glassTabsActive = LocalLiquidGlassEnabled.current &&
                    isGlassSupported() &&
                    !reduceDynamicBlurTabs
                val stickyTabsBackdrop = if (canPinTabs && glassTabsActive) {
                    val backdropDraw = remember(pageColor) {
                        val draw: androidx.compose.ui.graphics.drawscope.ContentDrawScope.() -> Unit = {
                            drawRect(pageColor)
                            drawContent()
                        }
                        draw
                    }
                    rememberLayerBackdrop(onDraw = backdropDraw)
                } else {
                    null
                }
                if (reorder != null) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .windowInsetsPadding(horizontalSafeInsets),
                    ) {
                        reorder(palette)
                    }
                } else {
                    val playlistPullState = rememberPullToRefreshState()
                    val headerSongs = remember(folderTree, songs, songSort, trackAlphabet, newestFirstDateOrder) {
                        val recursive = folderTree?.allRecursiveSongs ?: return@remember songs
                        if (songSort == SongSort.DEFAULT) {
                            recursive
                        } else {
                            recursive.sortedForDetail(songSort, trackAlphabet, newestFirstDateOrder)
                        }
                    }
                    val headerBundle = DetailHeaderBundle(
                        isArtistLayout = isArtistLayout,
                        page = page,
                        palette = palette,
                        artHeight = artHeight,
                        appleArt = appleArt,
                        signature = signature,
                        appleChecked = appleChecked,
                        sleeveSize = sleeveSize,
                        fullBleed = fullBleedArtwork,
                        fullBleedMaxHeight = fullBleedMaxHeight,
                        showSleeve = !isLocalRootLibrary,
                        allowFallbackBestCover = !isLocalRootLibrary,
                        heroUrl = artistHeroUrl,
                        compactLandscape = isCompactLandscape && folder != null,
                        isSyncing = isPlaylistSyncing,
                        manualRefreshing = manualPlaylistRefreshing,
                        collageCovers = collageCovers,
                        fallbackRemoteCover = remoteGroupCover,
                        canvas = visibleCanvas,
                        songs = headerSongs,
                        onPlay = { onPlay(headerSongs) },
                        onShuffle = { onShuffle(headerSongs) },
                        showActions = !(localPage && searching),
                        onArtistClick = onArtistClick.takeIf { folder == null },
                        onToggleLibrary = onToggleLibrary,
                        onDownloadAll = folder?.onDownload?.let { download -> { download(songs) } },
                    )
                    val listContent: @Composable () -> Unit = {
                        val trackedOnlineIds by com.music.bitchord.data.PlaylistMembershipIndex.trackedOnlineIds.collectAsStateWithLifecycle()
                        com.music.bitchord.ui.components.ProvideShimmerClock(
                            active = page.songs is UiState.Loading && page.browseId != "local:all",
                        ) {
                        LazyColumn(
                            state = effectiveListState,
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (stickyTabsBackdrop != null) {
                                        Modifier.layerBackdrop(
                                            backdrop = stickyTabsBackdrop,
                                            frozen = { !showStickyTabs },
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .windowInsetsPadding(horizontalSafeInsets),
                            // The artist photo runs edge-to-edge up under the glass bar;
                            // a release header clears the bar itself, see [ReleaseHeader].
                            contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                        ) {
            item(key = "header") {
                DetailHeaderSlot(headerBundle)
            }

            if (searching) {
                item(key = "search") {
                    DetailSearchField(
                        query = query,
                        onQueryChange = { query = it },
                        onClose = closeSearch,
                        autoFocus = focusSearch,
                        onFocused = { focusSearch = false },
                        palette = palette,
                        type = page.type,
                        // Play and Shuffle for just what was found; a tap on a result
                        // plays on through the whole library instead — see
                        // [playFromLibrary]. Nothing to play when nothing matches.
                        onPlay = if (searchPlays && queue.isNotEmpty()) ({ onPlay(queue) }) else null,
                        onShuffle = if (searchPlays && queue.isNotEmpty()) ({ onShuffle(queue) }) else null,
                    )
                }
            }

            val description = page.description

            if (songs.isNotEmpty() && isArtistLayout && !(localPage && searching)) {
                item(key = "actions") {
                    ActionRow(
                        onPlay = { onPlay(songs) },
                        onShuffle = { onShuffle(songs) },
                        subscription = if (isArtist) page.subscription?.takeIf { onToggleSubscription != null } else null,
                        onToggleSubscription = if (isArtist) onToggleSubscription else null,
                        bottomSpace = 22.dp,
                        playColor = if (isArtist) appleArt?.keyColor?.let { Color(it) } else null,
                    )
                }
            }

            // The first release on the shelves below, pulled out as a card of its own.
            val topRelease = when {
                isArtist -> page.sections.topRelease()
                localArtistPage && !searching -> localArtistTopRelease
                else -> null
            }
            if (topRelease != null) {
                item(key = "top-release") {
                    TopReleaseCard(
                        item = topRelease,
                        palette = palette,
                        onClick = { handleSectionItemClick(topRelease) },
                        onLongPress = handleSectionItemLongPress?.let { { it(topRelease) } },
                        saved = if (isArtist) topRelease.browseId?.let { releaseLibrary[it]?.saved } else null,
                        onToggleSaved = if (isArtist) {
                            onToggleReleaseLibrary?.let { toggle ->
                                topRelease.browseId?.let { id -> { toggle(id) } }
                            }
                        } else null,
                        fallbackSongs = topRelease.browseId?.let { localArtistAlbumById[it]?.songs }.orEmpty(),
                    )
                }
            }

            // YouTube's own editorial blurb — an album or an artist only, per
            // [DetailPage.description]. A playlist never carries one, and the
            // section is skipped for it even on the rare response that does.
            //
            // On an artist page it closes the page, after the shelves, rather
            // than sitting between the action row and the songs.
            // The artist's counts close it, under the text, so a page whose blurb is
            // empty still gets the section for them.
            val hasStats = isArtist &&
                (page.subscriberCountText != null || page.monthlyListenerCount != null)
            // The header holds Apple's logo here, so the ink goes at the foot of the page instead.
            val aboutSignature = if (isArtistLayout && appleChecked && appleArt?.logoUrl != null) signature else null
            val showAbout = (!description.isNullOrBlank() &&
                (page.type == BrowseType.ALBUM || isArtist)) || hasStats || aboutSignature != null
            if (!isArtist) {
                detailAboutItem(
                    showAbout = showAbout,
                    isArtist = isArtist,
                    isArtistLayout = isArtistLayout,
                    page = page,
                    description = description,
                    palette = palette,
                    hasStats = hasStats,
                    aboutSignature = aboutSignature,
                )
            }

            detailSongsContent(
                page = page,
                isArtist = isArtist,
                localArtistPage = localArtistPage,
                localPage = localPage,
                localRoot = localRoot,
                isLocalHub = isLocalHub,
                searching = searching,
                query = query,
                effectiveQuery = effectiveQuery,
                songSort = songSort,
                rawSongs = rawSongs,
                queue = queue,
                matches = matches,
                originalTrackNumbers = originalTrackNumbers,
                trackedOnlineIds = trackedOnlineIds,
                folder = folder,
                folderState = folderState,
                folderGroups = folderGroups,
                folderGroupsLoading = folderGroupsLoading,
                localSongsPreparing = localSongsPreparing,
                folderTree = folderTree,
                hubCounts = hubCounts,
                hubSearchResult = hubSearchResult,
                localHubHidden = localHubHidden,
                scanProgress = scanProgress,
                palette = palette,
                downloadedTint = downloadedTint,
                currentSong = currentSong,
                isPlaying = isPlaying,
                localSongKeys = localSongKeys,
                currentQueueRow = currentQueueRow,
                gridColumns = gridColumns,
                gutter = gutter,
                safeWidth = safeWidth,
                isCompactLandscape = isCompactLandscape,
                folderTabsScroll = folderTabsScroll,
                tabTransitionModifier = tabTransitionModifier,
                onReselectFolderTab = onReselectFolderTab,
                onSelectFolderTab = onSelectFolderTab,
                onShowAllArtistSongs = { onActiveShelfChange(HomeShelf(allSongsTitle, emptyList(), moreBrowseId = ARTIST_ALL_SONGS_SHELF_ID)) },
                onSongClick = onSongClick,
                playFromLibrary = playFromLibrary,
                onSongLongPress = onSongLongPress,
                onSongSwipe = onSongSwipe,
                onOpenLocalGroup = onOpenLocalGroup,
                onLocalGroupLongPress = onLocalGroupLongPress,
            )

            detailSuggestedAndSections(
                suggested = suggested,
                suggestedKeys = suggestedKeys,
                displayedSections = displayedSections,
                sectionKeys = sectionKeys,
                localArtistAlbumById = localArtistAlbumById,
                palette = palette,
                downloadedTint = downloadedTint,
                currentSong = currentSong,
                isPlaying = isPlaying,
                gutter = gutter,
                onSongClick = onSongClick,
                onSongLongPress = onSongLongPress,
                onAddSuggested = onAddSuggested,
                onActiveShelfChange = onActiveShelfChange,
                handleSectionItemClick = handleSectionItemClick,
                handleSectionItemLongPress = handleSectionItemLongPress,
            )

            if (isArtist) {
                detailAboutItem(
                    showAbout = showAbout,
                    isArtist = isArtist,
                    isArtistLayout = isArtistLayout,
                    page = page,
                    description = description,
                    palette = palette,
                    hasStats = hasStats,
                    aboutSignature = aboutSignature,
                )
            }
                        }
                        }
                    }
                    if (onRefreshPlaylist != null) {
                        PullToRefresh(
                            refreshing = manualPlaylistRefreshing && isPlaylistSyncing,
                            onRefresh = {
                                manualPlaylistRefreshing = true
                                onRefreshPlaylist()
                            },
                            state = playlistPullState,
                        ) {
                            listContent()
                        }
                    } else {
                        listContent()
                    }
                }

                // The filter field's own pin, for a local search: it takes over from the
                // one in the list as that one reaches the top bar. Not while a selection
                // is under way, whose bar occupies the same place.
                val showPinnedSearch by remember(effectiveListState, stickyTopPx, pinSearch, folderState, showStickyTabs) {
                    derivedStateOf {
                        if (!pinSearch || folderState?.selecting == true) {
                            false
                        } else if (showStickyTabs) {
                            // The tabs are pinned below it, so it is always up with them.
                            true
                        } else {
                            val field = effectiveListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "search" }
                            if (field != null) field.offset < stickyTopPx else effectiveListState.firstVisibleItemIndex > 0
                        }
                    }
                }
                // Continuous top-bar backdrop fade over the final pinnedBarHeight of scroll
                // before the pill bar pins. Kept as a State object and read only inside
                // drawBehind so scrolling never triggers recomposition of DetailScreen.
                val topShieldAlphaState = remember(
                    effectiveListState,
                    stickyTopPx,
                    searchBarPx,
                    canPinTabs,
                    tabsRowIndex,
                    pinnedBarHeightPx,
                    showPinnedSearch,
                ) {
                    derivedStateOf {
                        if (showPinnedSearch) {
                            1f
                        } else if (!canPinTabs) {
                            0f
                        } else {
                            val tabsInfo = effectiveListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "folder-tabs" }
                            if (tabsInfo != null) {
                                val pinY = stickyTopPx + searchBarPx
                                ((pinY + pinnedBarHeightPx - tabsInfo.offset) / pinnedBarHeightPx).coerceIn(0f, 1f)
                            } else if (effectiveListState.firstVisibleItemIndex >= tabsRowIndex) {
                                1f
                            } else {
                                0f
                            }
                        }
                    }
                }
                // Typing in the pinned field narrows the list, which can bring it back to
                // the top and take the pinned copy away mid-word. The keyboard still being
                // up says the listener was typing, so the field in the list takes the focus.
                @OptIn(ExperimentalLayoutApi::class)
                val keyboardUp by rememberUpdatedState(WindowInsets.isImeVisible)
                // The same going down: the field in the list leaves the screen as the
                // pinned one arrives, so the typing carries over to it.
                var focusPinned by remember(page.browseId) { mutableStateOf(false) }
                LaunchedEffect(showPinnedSearch) {
                    if (!showPinnedSearch) focusPinned = false
                    if (showPinnedSearch) {
                        if (keyboardUp) focusPinned = true
                    } else if (pinSearch && keyboardUp && folderState?.selecting != true) {
                        // Not for a selection starting, which also takes the pinned copy
                        // away while the field in the list is far off screen.
                        focusSearch = true
                    }
                }
                // Stay clear of Play/Shuffle at scroll=0 (especially on 320-360dp DAPs),
                // and keep the rail alive while actively dragging (letterPreview != null)
                // so scrubbing back to the top never drops the gesture mid-drag.
                val showLetterIndex by remember(effectiveListState, showStickyTabs, canPinTabs, isLocalHub) {
                    derivedStateOf {
                        when {
                            isLocalHub -> false
                            letterPreview != null -> true
                            canPinTabs -> showStickyTabs || effectiveListState.firstVisibleItemIndex > 0
                            else -> effectiveListState.firstVisibleItemIndex > 0
                        }
                    }
                }

                // Render the rail/bar whenever the view is scrollable (even if fewer than 12

                DetailFastScrollAndPinnedOverlays(
                    page = page,
                    palette = palette,
                    pageColor = pageColor,
                    maxWidth = maxWidth,
                    maxHeight = maxHeight,
                    isCompactLandscape = isCompactLandscape,
                    isArtistLayout = isArtistLayout,
                    isLocalHub = isLocalHub,
                    effectiveListState = effectiveListState,
                    contentPadding = contentPadding,
                    floatingBarsHeightPx = floatingBarsHeightPx,
                    reorderActive = reorder != null,
                    hasFastScroll = hasFastScroll,
                    showAlphabetRail = showAlphabetRail,
                    showLetterIndex = showLetterIndex,
                    reduceAnimation = reduceAnimation,
                    alphabetic = alphabetic,
                    grouped = grouped,
                    totalScrollItems = totalScrollItems,
                    totalLazyItems = totalLazyItems,
                    gridColumns = gridColumns,
                    gutter = gutter,
                    baseLetterOffsets = baseLetterOffsets,
                    indexAlphabet = indexAlphabet,
                    listLayoutSpec = listLayoutSpec,
                    folder = folder,
                    folderState = folderState,
                    folderGroups = folderGroups,
                    songs = songs,
                    queue = queue,
                    letterPreview = letterPreview,
                    onLetterPreviewChange = { letterPreview = it },
                    canPinTabs = canPinTabs,
                    showStickyTabs = showStickyTabs,
                    showPinnedSearch = showPinnedSearch,
                    pinSearch = pinSearch,
                    searchPlays = searchPlays,
                    pinnedBarHeight = pinnedBarHeight,
                    glassTabsActive = glassTabsActive,
                    progressiveBlurTabs = progressiveBlurTabs,
                    stickyTabsBackdrop = stickyTabsBackdrop,
                    topShieldAlphaState = topShieldAlphaState,
                    query = query,
                    onQueryChange = { query = it },
                    closeSearch = closeSearch,
                    focusPinned = focusPinned,
                    onFocusedPinned = { focusPinned = false },
                    onPlay = onPlay,
                    onShuffle = onShuffle,
                    folderTabsScroll = folderTabsScroll,
                    onSelectFolderTab = onSelectFolderTab,
                    onReselectFolderTab = onReselectFolderTab,
                )
    }
            }
} else if (targetShelf.moreBrowseId == ARTIST_ALL_SONGS_SHELF_ID) {
    ArtistAllSongsPage(
        title = targetShelf.title, songs = queue, loading = allArtistSongsLoading, palette = palette, type = page.type,
        searching = searching, query = shelfQuery, onQueryChange = { shelfQuery = it }, onCloseSearch = closeSearch,
        autoFocusSearch = focusShelfSearch, onSearchFocused = { focusShelfSearch = false }, currentSong = currentSong,
        isPlaying = isPlaying, downloadedTint = downloadedTint, onSongClick = onSongClick, onSongLongPress = onSongLongPress,
        onSongSwipe = onSongSwipe, contentPadding = contentPadding,
    )
} else {
    val resolvedShelf = if (localArtistPage && localArtistAlbumsShelf != null && targetShelf.title == localArtistAlbumsShelf.title) {
        localArtistAlbumsShelf
    } else {
        targetShelf
    }
    ArtistShelfGridPage(
        shelf = resolvedShelf,
        palette = palette,
        type = page.type,
        searching = searching,
        query = shelfQuery,
        onQueryChange = { shelfQuery = it },
        onCloseSearch = closeSearch,
        autoFocusSearch = focusShelfSearch,
        onSearchFocused = { focusShelfSearch = false },
        onItemClick = handleSectionItemClick,
        onItemLongPress = handleSectionItemLongPress,
        contentPadding = contentPadding,
        sort = songSort,
        applyShelfSort = !localArtistPage,
        alphabet = artistAlbumAlphabet,
        fallbackSongsFor = { item -> item.browseId?.let { localArtistAlbumById[it]?.songs }.orEmpty() },
    )
}
}
}
