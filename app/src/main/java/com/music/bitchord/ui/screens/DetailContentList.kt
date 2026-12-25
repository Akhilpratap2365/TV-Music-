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
import com.music.bitchord.data.canvas.AppleArtistArt
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.canvas.AppleArtistArtRepository
import com.music.bitchord.data.canvas.appleCatalogue
import com.music.bitchord.data.canvas.ArtistSignature
import com.music.bitchord.data.canvas.ArtistSignatureRepository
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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.State
import com.music.bitchord.ui.components.backdrop.backdrops.LayerBackdrop

private const val MAX_ARTIST_SONGS = 20
private const val SONGS_PER_COLUMN = 4
private const val ARTIST_ROW_MAX_ITEMS = 5

internal fun LazyListScope.detailAboutItem(
    showAbout: Boolean,
    isArtist: Boolean,
    isArtistLayout: Boolean,
    page: DetailPage,
    description: String?,
    palette: ArtworkPalette,
    hasStats: Boolean,
    aboutSignature: ArtistSignature?,
) {
    if (!showAbout) return
                item(key = "about") {
                    // Clear of the last shelf above it.
                    Box(Modifier.padding(top = if (isArtistLayout) 28.dp else 0.dp)) {
                    AboutSection(
                        title = stringResource(
                            if (isArtistLayout) R.string.about_artist else R.string.about_album,
                        ),
                        text = description?.takeIf { it.isNotBlank() },
                        palette = palette,
                        horizontalPadding = if (isArtist) ARTIST_CONTENT_GUTTER else ABOUT_GUTTER,
                        stats = if (hasStats) {
                            {
                                ArtistStatsRow(
                                    subscriberCountText = page.subscriberCountText,
                                    monthlyListenerCount = page.monthlyListenerCount,
                                    palette = palette,
                                )
                            }
                        } else {
                            null
                        },
                        footer = aboutSignature?.let { sig ->
                            {
                                AboutSignature(
                                    signature = sig,
                                    name = page.title,
                                    palette = palette,
                                    horizontalPadding = ARTIST_CONTENT_GUTTER,
                                )
                            }
                        },
                    )
                    }
                }

}

internal fun LazyListScope.detailSongsContent(
    page: DetailPage,
    isArtist: Boolean,
    localArtistPage: Boolean,
    localPage: Boolean,
    localRoot: String?,
    isLocalHub: Boolean,
    searching: Boolean,
    query: String,
    effectiveQuery: String,
    songSort: SongSort,
    rawSongs: List<Song>,
    queue: List<Song>,
    matches: List<IndexedValue<Song>>,
    originalTrackNumbers: Map<String, Int>,
    trackedOnlineIds: Set<String>,
    folder: LocalFolder?,
    folderState: LocalFolderState?,
    folderGroups: List<com.music.bitchord.data.LocalGroup>,
    folderGroupsLoading: Boolean,
    localSongsPreparing: Boolean,
    folderTree: LocalGroups.FolderTreeNode?,
    hubCounts: LocalHubCounts,
    hubSearchResult: LocalHubSearchResult,
    localHubHidden: Set<String>,
    scanProgress: com.music.bitchord.data.LocalLibraryIndex.ScanProgress,
    palette: ArtworkPalette,
    downloadedTint: Color?,
    currentSong: Song?,
    isPlaying: Boolean,
    localSongKeys: List<String>,
    currentQueueRow: (Song) -> Boolean,
    gridColumns: Int,
    gutter: Dp,
    safeWidth: Dp,
    isCompactLandscape: Boolean,
    folderTabsScroll: ScrollState,
    tabTransitionModifier: Modifier,
    onReselectFolderTab: (LocalFolderTab) -> Unit,
    onSelectFolderTab: (LocalFolderTab) -> Unit,
    onShowAllArtistSongs: () -> Unit,
    onSongClick: (List<Song>, Int) -> Unit,
    playFromLibrary: (List<Song>, Int) -> Unit,
    onSongLongPress: (Song) -> Unit,
    onSongSwipe: (Song) -> Unit,
    onOpenLocalGroup: ((com.music.bitchord.data.LocalGroup) -> Unit)?,
    onLocalGroupLongPress: ((com.music.bitchord.data.LocalGroup) -> Unit)?,
) {
            when (val state = page.songs) {
                is UiState.Loading -> if (isLocalHub && folder != null && folderState != null) {
                    localMusicHubItems(
                        folder = folder,
                        allSongs = emptyList(),
                        counts = hubCounts,
                        query = query,
                        searching = searching,
                        searchResult = LocalHubSearchResult(),
                        scanProgress = scanProgress,
                        palette = palette,
                        currentSong = currentSong,
                        isPlaying = isPlaying,
                        hiddenCategories = localHubHidden,
                        compactHeight = isCompactLandscape,
                        availableWidth = safeWidth,
                        onOpenCategory = { t, title -> folder.onOpenCategory?.invoke(t, title) },
                        onSongClick = onSongClick,
                        onSongLongPress = onSongLongPress,
                        onSongSwipe = onSongSwipe,
                    )
                } else {
                    detailSkeleton(isArtist)
                }
                is UiState.Error -> if (isLocalHub && folder != null && folderState != null &&
                    (folder.isNotConfigured || scanProgress.isActive)
                ) {
                    localMusicHubItems(
                        folder = folder,
                        allSongs = emptyList(),
                        counts = hubCounts,
                        query = query,
                        searching = searching,
                        searchResult = LocalHubSearchResult(),
                        scanProgress = scanProgress,
                        palette = palette,
                        currentSong = currentSong,
                        isPlaying = isPlaying,
                        hiddenCategories = localHubHidden,
                        compactHeight = isCompactLandscape,
                        availableWidth = safeWidth,
                        onOpenCategory = { t, title -> folder.onOpenCategory?.invoke(t, title) },
                        onSongClick = onSongClick,
                        onSongLongPress = onSongLongPress,
                        onSongSwipe = onSongSwipe,
                    )
                } else {
                    item { MessageState(state.message) }
                }
                is UiState.Success -> if (isLocalHub && folder != null && folderState != null) {
                    localMusicHubItems(
                        folder = folder,
                        allSongs = rawSongs,
                        counts = hubCounts,
                        query = effectiveQuery,
                        searching = searching,
                        searchResult = hubSearchResult,
                        scanProgress = scanProgress,
                        palette = palette,
                        currentSong = currentSong,
                        isPlaying = isPlaying,
                        hiddenCategories = localHubHidden,
                        compactHeight = isCompactLandscape,
                        availableWidth = safeWidth,
                        onOpenCategory = { t, title -> folder.onOpenCategory?.invoke(t, title) },
                        onSongClick = onSongClick,
                        onSongLongPress = onSongLongPress,
                        onSongSwipe = onSongSwipe,
                    )
                } else if (folder != null && folderState != null) {
                    localFolderItems(
                        folder = folder,
                        state = folderState,
                        songs = queue,
                        groups = folderGroups,
                        query = effectiveQuery,
                        searching = searching,
                        columns = gridColumns,
                        indexGutter = gutter,
                        scanProgress = scanProgress,
                        palette = palette,
                        currentSong = currentSong,
                        isPlaying = isPlaying,
                        songKeys = localSongKeys,
                        isCurrentSong = currentQueueRow,
                        groupsLoading = folderGroupsLoading || (folderState.tab.isTrackList && localSongsPreparing),
                        compactTabs = isCompactLandscape,
                        tabsScrollState = folderTabsScroll,
                        onTabReselected = onReselectFolderTab,
                        onTabSelected = onSelectFolderTab,
                        itemTransitionModifier = tabTransitionModifier,
                        onSongClick = playFromLibrary,
                        onSongLongPress = onSongLongPress,
                        onSongSwipe = onSongSwipe,
                    )
                } else if ((isArtist || localArtistPage) && !searching) {
                    // An artist's full song list would bury the album shelves, so
                    // it pages sideways four at a time and stops at twenty.
                    val sourceSongs = if (localArtistPage) queue else state.data
                    val canShowAllSongs = sourceSongs.size > MAX_ARTIST_SONGS ||
                        (isArtist && page.sections.any { s -> s.items.any { it.browseId?.startsWith("MPREb") == true } })
                    if (sourceSongs.isNotEmpty()) {
                        item(key = "artist-songs-hdr") {
                            SectionHeading(
                                title = stringResource(if (isArtist) R.string.top_songs else R.string.songs),
                                palette = palette,
                                onShowAll = if (canShowAllSongs) onShowAllArtistSongs else null,
                                actionLabel = stringResource(R.string.all_songs),
                                horizontalPadding = ARTIST_CONTENT_GUTTER,
                                modifier = Modifier.padding(end = gutter),
                            )
                        }
                        item(key = "artist-songs-pager") {
                            val top = sourceSongs.take(MAX_ARTIST_SONGS)
                            val isCurrentRow = playingRowMatcher(top, currentSong)
                            BoxWithConstraints(Modifier.animateItem()) {
                                val columnWidth = trackColumnWidth(maxWidth - gutter)
                                val topSongsState = rememberLazyListState()
                                LazyRow(
                                    state = topSongsState,
                                    contentPadding = PaddingValues(
                                        start = ARTIST_CONTENT_GUTTER,
                                        end = ARTIST_CONTENT_GUTTER + gutter,
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    flingBehavior = rememberSnapFlingBehavior(lazyListState = topSongsState),
                                ) {
                                    items(top.chunked(SONGS_PER_COLUMN)) { column ->
                                        Column(Modifier.width(columnWidth)) {
                                            column.forEach { song ->
                                                CompactSongRow(
                                                    song = song,
                                                    palette = palette,
                                                    onClick = { onSongClick(top, top.indexOf(song)) },
                                                    onLongPress = { onSongLongPress(song) },
                                                    downloadedTint = downloadedTint,
                                                    isCurrent = isCurrentRow(song),
                                                    isPlaying = isCurrentRow(song) && isPlaying,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Nested Folder Tree: breadcrumbs + immediate child subfolders above direct tracks.
                    val activeTree = folderTree
                    if (activeTree != null && !searching && onOpenLocalGroup != null) {
                        if (activeTree.breadcrumbs.size > 1) {
                            item(key = "folder-breadcrumbs") {
                                FolderBreadcrumbsRow(
                                    breadcrumbs = activeTree.breadcrumbs,
                                    palette = palette,
                                    onSelectPath = { targetPath, targetLabel ->
                                        if (targetPath != activeTree.path) {
                                            // Pass empty songs so MainViewModel loads recursive tracks via songsOf off-thread
                                            // instead of scanning the whole library on the UI thread inside the tap handler.
                                            onOpenLocalGroup(
                                                com.music.bitchord.data.LocalGroup(
                                                    browseId = LocalGroups.directoryPageId(localRoot ?: "local:all", targetPath),
                                                    title = targetLabel,
                                                    subtitle = "",
                                                    thumbnailUrl = LocalGroups.bestCover(activeTree.allRecursiveSongs),
                                                    type = BrowseType.PLAYLIST,
                                                    songs = emptyList(),
                                                ),
                                            )
                                        }
                                    },
                                )
                            }
                        }
                        if (activeTree.childFolders.isNotEmpty()) {
                            items(activeTree.childFolders, key = { "child-dir:${it.browseId}" }) { child ->
                                LocalChildFolderRow(
                                    group = child,
                                    palette = palette,
                                    onClick = { onOpenLocalGroup(child) },
                                    onMore = onLocalGroupLongPress?.let { { it(child) } },
                                )
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = ROW_DIVIDER_INSET),
                                    thickness = 0.5.dp,
                                    color = palette.divider,
                                )
                            }
                        }
                    }

                    // Every row on an album carries the same sleeve, which is
                    // already the largest thing on the page — Apple Music
                    // numbers those rows instead, and so does this.
                    val numbered = page.type == BrowseType.ALBUM
                    val displayedMatches = if (activeTree != null && effectiveQuery.isBlank()) {
                        val directUris = activeTree.directSongs.mapTo(HashSet()) { it.videoId }
                        matches.filter { it.value.videoId in directUris }
                    } else matches
                    // Always derive displayedQueue from displayedMatches so tapped row identity
                    // and queue position can never desync during async >400-track recomputes.
                    val displayedQueue = displayedMatches.map { it.value }
                    val normalizedBrowseId = page.browseId.removePrefix(
                        com.music.bitchord.download.Downloads.PLAYLIST_PREFIX,
                    )
                    val hideInPlaylistBadge = page.type == BrowseType.PLAYLIST && (
                        page.browseId in trackedOnlineIds ||
                            normalizedBrowseId in trackedOnlineIds ||
                            normalizedBrowseId == YtMusicRepository.LIKED_MUSIC ||
                            OfflinePlaylists.isOfflinePlaylist(page.browseId)
                    )
                    val showDiscHeaders = numbered && localPage &&
                        (songSort == SongSort.DEFAULT || songSort == SongSort.TRACK_NUMBER || songSort == SongSort.TRACK_NUMBER_DESC) &&
                        effectiveQuery.isBlank() &&
                        displayedMatches.map { it.value.localDiscNumber ?: 1 }.distinct().size >= 2
                    val isCurrentRow = currentQueueRow
                    if (displayedMatches.isEmpty() && state.data.isNotEmpty() && (activeTree == null || activeTree.childFolders.isEmpty())) {
                        item(key = "no-matches") {
                            MessageState(stringResource(R.string.nothing_matches, query))
                        }
                    }
                    val displayedKeys = ArrayList<String>(displayedMatches.size).apply {
                        val seen = HashMap<String, Int>(displayedMatches.size)
                        for (entry in displayedMatches) {
                            val base = entry.value.setVideoId?.takeIf(String::isNotBlank) ?: entry.value.videoId
                            val occurrence = seen[base] ?: 0
                            seen[base] = occurrence + 1
                            add(if (occurrence == 0) base else "$base#$occurrence")
                        }
                    }
                    itemsIndexed(
                        items = displayedMatches,
                        key = { position, _ -> displayedKeys[position] },
                        contentType = { _, _ -> "track" },
                    ) { position, entry ->
                        val song = entry.value
                        val isCurrent = isCurrentRow(song)
                        if (showDiscHeaders) {
                            val disc = song.localDiscNumber ?: 1
                            val prevDisc = if (position > 0) (displayedMatches[position - 1].value.localDiscNumber ?: 1) else null
                            if (position == 0 || disc != prevDisc) {
                                Text(
                                    text = stringResource(R.string.local_disc_header, disc),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.onBackgroundVariant,
                                    modifier = Modifier.padding(
                                        start = PAGE_GUTTER,
                                        end = PAGE_GUTTER,
                                        top = if (position == 0) 6.dp else 16.dp,
                                        bottom = 6.dp,
                                    ),
                                )
                            }
                        }
                        // Artwork fallback is identical for every scroll frame;
                        // don't create another Song object on each recomposition.
                        val displaySong = remember(song, numbered, page.thumbnailUrl) {
                            if (numbered || song.thumbnailUrl != null || page.thumbnailUrl == null) song
                            else song.copy(thumbnailUrl = page.thumbnailUrl)
                        }
                        SongRow(
                            song = displaySong,
                            modifier = Modifier.padding(end = gutter),
                            onClick = {
                                val verifiedIndex = displayedQueue.getOrNull(position)
                                    ?.takeIf { it.videoId == song.videoId && it.setVideoId == song.setVideoId }
                                    ?.let { position }
                                    ?: displayedQueue.indexOfFirst {
                                        it.videoId == song.videoId && it.setVideoId == song.setVideoId
                                    }.takeIf { it >= 0 }
                                    ?: position
                                playFromLibrary(displayedQueue, verifiedIndex)
                            },
                            onLongPress = { onSongLongPress(song) },
                            onSwipeToQueue = { onSongSwipe(song) },
                            rowBackground = Color.Transparent,
                            // The track's place on the release, not its place in
                            // what the filter — or a sort — left standing.
                            trackNumber = originalTrackNumbers[song.videoId].takeIf { numbered },
                            titleColor = palette.onBackground,
                            subtitleColor = palette.onBackgroundVariant,
                            downloadedTint = downloadedTint,
                            isCurrent = isCurrent,
                            isPlaying = isCurrent && isPlaying,
                            activeTint = palette.accent,
                            searchPlayingStyle = true,
                            showInPlaylistBadge = !hideInPlaylistBadge,
                        )
                        if (position < displayedMatches.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(
                                    start = if (numbered) NUMBERED_ROW_DIVIDER_INSET else ROW_DIVIDER_INSET,
                                ),
                                thickness = 0.5.dp,
                                color = palette.divider,
                            )
                        }
                    }
                }
            }

}

internal fun LazyListScope.detailSuggestedAndSections(
    suggested: List<Song>,
    suggestedKeys: List<String>,
    displayedSections: List<HomeShelf>,
    sectionKeys: List<String>,
    localArtistAlbumById: Map<String, com.music.bitchord.data.LocalGroup>,
    palette: ArtworkPalette,
    downloadedTint: Color?,
    currentSong: Song?,
    isPlaying: Boolean,
    gutter: Dp,
    onSongClick: (List<Song>, Int) -> Unit,
    onSongLongPress: (Song) -> Unit,
    onAddSuggested: (Song) -> Unit,
    onActiveShelfChange: (HomeShelf?) -> Unit,
    handleSectionItemClick: (ShelfItem) -> Unit,
    handleSectionItemLongPress: ((ShelfItem) -> Unit)?,
) {
            if (suggested.isNotEmpty()) {
                item(key = "suggested-heading") {
                    SectionHeading(stringResource(R.string.suggested), palette)
                }
                val isSuggestedCurrent = playingRowMatcher(suggested, currentSong)
                itemsIndexed(
                    suggested,
                    key = { index, _ -> "suggested:${suggestedKeys[index]}" },
                    contentType = { _, _ -> "track" },
                ) { index, song ->
                    SuggestedSongRow(
                        song = song,
                        palette = palette,
                        onClick = { onSongClick(suggested, index) },
                        onLongPress = { onSongLongPress(song) },
                        onAdd = { onAddSuggested(song) },
                        downloadedTint = downloadedTint,
                        isCurrent = isSuggestedCurrent(song),
                        isPlaying = isSuggestedCurrent(song) && isPlaying,
                    )
                    if (index < suggested.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = ROW_DIVIDER_INSET),
                            thickness = 0.5.dp,
                            color = palette.divider,
                        )
                    }
                }
            }

            // Albums / Singles & EPs carousels (online and local artist pages).
            items(displayedSections.size, key = { "section:${sectionKeys[it]}" }, contentType = { "shelf" }) { sectionIndex ->
                val shelf = displayedSections[sectionIndex]
                val canShowAll = shelf.items.size > ARTIST_ROW_MAX_ITEMS
                val displayItems = remember(shelf.items) {
                    if (canShowAll) shelf.items.take(ARTIST_ROW_MAX_ITEMS) else shelf.items
                }
                val cardKeys = remember(displayItems) { uniqueKeys(displayItems) { it.browseId ?: it.videoId ?: it.title } }
                Column(Modifier.padding(top = 22.dp)) {
                    SectionHeading(
                        title = shelf.title,
                        palette = palette,
                        onShowAll = if (canShowAll) { { onActiveShelfChange(shelf) } } else null,
                        horizontalPadding = ARTIST_CONTENT_GUTTER,
                        modifier = Modifier.padding(end = gutter),
                    )
                    val carouselState = rememberLazyListState()
                    LazyRow(
                        state = carouselState,
                        contentPadding = PaddingValues(
                            start = ARTIST_CONTENT_GUTTER,
                            end = ARTIST_CONTENT_GUTTER + gutter,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        flingBehavior = rememberSnapFlingBehavior(lazyListState = carouselState),
                    ) {
                        items(displayItems.size, key = { cardKeys[it] }, contentType = { "card" }) { index ->
                            val item = displayItems[index]
                            SectionCard(
                                item = item,
                                palette = palette,
                                onClick = { handleSectionItemClick(item) },
                                onLongPress = handleSectionItemLongPress?.let { { it(item) } },
                                modifier = Modifier.width(if (item.isVideo) VIDEO_CARD_WIDTH else SHELF_CARD_WIDTH),
                                fallbackSongs = item.browseId?.let { localArtistAlbumById[it]?.songs }.orEmpty(),
                            )
                        }
                    }
                }
            }

}

@Composable
internal fun BoxScope.DetailFastScrollAndPinnedOverlays(
    page: DetailPage,
    palette: ArtworkPalette,
    pageColor: Color,
    maxWidth: Dp,
    maxHeight: Dp,
    isCompactLandscape: Boolean,
    isArtistLayout: Boolean,
    isLocalHub: Boolean,
    effectiveListState: LazyListState,
    contentPadding: PaddingValues,
    floatingBarsHeightPx: () -> Int,
    reorderActive: Boolean,
    hasFastScroll: Boolean,
    showAlphabetRail: Boolean,
    showLetterIndex: Boolean,
    reduceAnimation: Boolean,
    alphabetic: Boolean,
    grouped: Boolean,
    totalScrollItems: Int,
    totalLazyItems: Int,
    gridColumns: Int,
    gutter: Dp,
    baseLetterOffsets: Map<String, Int>,
    indexAlphabet: LocalAlphabet,
    listLayoutSpec: DetailListLayoutSpec,
    folder: LocalFolder?,
    folderState: LocalFolderState?,
    folderGroups: List<com.music.bitchord.data.LocalGroup>,
    songs: List<Song>,
    queue: List<Song>,
    letterPreview: String?,
    onLetterPreviewChange: (String?) -> Unit,
    canPinTabs: Boolean,
    showStickyTabs: Boolean,
    showPinnedSearch: Boolean,
    pinSearch: Boolean,
    searchPlays: Boolean,
    pinnedBarHeight: Dp,
    glassTabsActive: Boolean,
    progressiveBlurTabs: Boolean,
    stickyTabsBackdrop: LayerBackdrop?,
    topShieldAlphaState: State<Float>,
    query: String,
    onQueryChange: (String) -> Unit,
    closeSearch: () -> Unit,
    focusPinned: Boolean,
    onFocusedPinned: () -> Unit,
    onPlay: (List<Song>) -> Unit,
    onShuffle: (List<Song>) -> Unit,
    folderTabsScroll: ScrollState,
    onSelectFolderTab: (LocalFolderTab) -> Unit,
    onReselectFolderTab: (LocalFolderTab) -> Unit,
) {
    val reorder: Any? = if (reorderActive) Unit else null
                if (hasFastScroll && reorder == null) {
                    val start = listLayoutSpec.contentStartIndex
                    val activeViewType = folderState?.let { it.viewTypes[it.tab] } ?: folder?.viewType
                    val columns = (if (activeViewType == com.music.bitchord.data.settings.LibraryViewType.GRID) gridColumns else 1).coerceAtLeast(1)
                    val positions = remember(baseLetterOffsets, start, columns) {
                        baseLetterOffsets.mapValues { (_, rawIdx) -> start + rawIdx / columns }
                    }
                    val pinnedHeaderExtra = when {
                        canPinTabs -> pinnedBarHeight + if (pinSearch) SEARCH_BAR_HEIGHT else 0.dp
                        showPinnedSearch -> SEARCH_BAR_HEIGHT
                        folderState?.selecting == true -> pinnedBarHeight
                        else -> 0.dp
                    }
                    val railTopInset = topBarContentPadding() + pinnedHeaderExtra
                    val railScrollOffsetPx = with(LocalDensity.current) { railTopInset.roundToPx() }
                    if (!showAlphabetRail) {
                        val scrollFullList = isArtistLayout || totalScrollItems == 0
                        val barItemCount = if (scrollFullList) totalLazyItems.coerceAtLeast(1) else totalScrollItems
                        val barColumns = if (scrollFullList) 1 else columns
                        val barFirstRow = if (scrollFullList) 0 else start
                        LocalFastScrollBar(
                            itemCount = barItemCount,
                            columns = barColumns,
                            list = effectiveListState,
                            firstRowIndex = barFirstRow,
                            topInset = railTopInset,
                            bottomInset = contentPadding.calculateBottomPadding(),
                            scrollOffsetPx = railScrollOffsetPx,
                            visible = showLetterIndex,
                            reduceAnimation = reduceAnimation,
                            floatingBarsHeightPx = floatingBarsHeightPx,
                            previewLabelForIndex = { idx ->
                                if (!scrollFullList && alphabetic) {
                                    val title = if (grouped) folderGroups.getOrNull(idx)?.title else queue.getOrNull(idx)?.title
                                    title?.let(indexAlphabet::label) ?: "${((idx + 1) * 100 / barItemCount.coerceAtLeast(1))}%"
                                } else {
                                    "${((idx + 1) * 100 / barItemCount.coerceAtLeast(1))}%"
                                }
                            },
                            onPreview = { onLetterPreviewChange(it) },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .windowInsetsPadding(horizontalSafeInsets)
                                .padding(end = if (maxWidth > maxHeight) 8.dp else 6.dp)
                                .width(24.dp),
                        )
                    } else {
                        LocalLetterIndex(
                            positions = positions,
                            list = effectiveListState,
                            firstRowIndex = start,
                            topInset = railTopInset,
                            bottomInset = contentPadding.calculateBottomPadding(),
                            scrollOffsetPx = railScrollOffsetPx,
                            visible = showLetterIndex,
                            floatingBarsHeightPx = floatingBarsHeightPx,
                            onPreview = { onLetterPreviewChange(it) },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .windowInsetsPadding(horizontalSafeInsets)
                                .padding(end = if (maxWidth > maxHeight) 8.dp else 6.dp)
                                .width(24.dp),
                        )
                    }
                }

                letterPreview?.takeIf { hasFastScroll && reorder == null }?.let { label ->
                    Surface(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .windowInsetsPadding(horizontalSafeInsets)
                            .padding(end = (if (gutter > 0.dp) gutter else 32.dp) + 12.dp),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    ) {
                        Text(label, Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.titleLarge)
                    }
                }

                // Continuous top-bar backdrop shield fades in gradually as the pill bar approaches
                // its sticky resting position. Under Liquid Glass + Progressive Blur (when not
                // searching), TopFadeBlur provides real progressive blur so we skip the opaque shield.
                val floatingGlassTabs = glassTabsActive && stickyTabsBackdrop != null && !showPinnedSearch
                if (folderState?.selecting != true &&
                    (canPinTabs || showPinnedSearch) &&
                    !(floatingGlassTabs && progressiveBlurTabs)
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(topBarContentPadding())
                            .drawBehind {
                                val a = topShieldAlphaState.value
                                if (a > 0f) drawRect(pageColor.copy(alpha = a))
                            },
                    )
                }

                // Sticky tab pill bar: header (title + Play/Shuffle) scrolls away naturally while
                // the pill strip pins right below the top bar sharing the same horizontal ScrollState.
                // Under Liquid Glass (when not searching), the pinned pill floats directly over the
                // scrolling content using a dedicated sibling LayerBackdrop instead of an opaque slab.
                val pinTabs = showStickyTabs && folder != null && folderState != null
                if (pinTabs || showPinnedSearch) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(top = topBarContentPadding())
                            .then(if (floatingGlassTabs) Modifier else Modifier.background(pageColor))
                            .windowInsetsPadding(horizontalSafeInsets),
                    ) {
                        // The local search's filter field stays on screen with the tabs: a
                        // long result list should not need a scroll back up to change the
                        // text or to play what it found.
                        if (showPinnedSearch) {
                            DetailSearchField(
                                query = query,
                                onQueryChange = { onQueryChange(it) },
                                onClose = closeSearch,
                                autoFocus = focusPinned,
                                onFocused = { onFocusedPinned() },
                                palette = palette,
                                type = page.type,
                                onPlay = if (searchPlays && queue.isNotEmpty()) ({ onPlay(queue) }) else null,
                                onShuffle = if (searchPlays && queue.isNotEmpty()) ({ onShuffle(queue) }) else null,
                            )
                        }
                        if (pinTabs && folder != null && folderState != null) {
                            val isLightSurface = MaterialTheme.colorScheme.surface.luminance() > 0.5f
                            val pillContent: @Composable () -> Unit = {
                                SegmentedControl(
                                    options = folder.tabs.map { it.label() },
                                    selectedIndex = folder.tabs.indexOf(folderState.tab).coerceAtLeast(0),
                                    onSelect = { onSelectFolderTab(folder.tabs[it]) },
                                    onReselect = { onReselectFolderTab(folder.tabs[it]) },
                                    scrollState = folderTabsScroll,
                                    pillColor = if (floatingGlassTabs) {
                                        if (isLightSurface) Color.White else glassIndicatorColor()
                                    } else {
                                        null
                                    },
                                    trackModifier = if (floatingGlassTabs) Modifier.liquidGlass(CircleShape) else Modifier,
                                    modifier = Modifier.padding(
                                        horizontal = PAGE_GUTTER,
                                        vertical = if (isCompactLandscape) 4.dp else 8.dp,
                                    ),
                                )
                            }
                            if (floatingGlassTabs && stickyTabsBackdrop != null) {
                                androidx.compose.runtime.CompositionLocalProvider(
                                    LocalAppBackdrop provides stickyTabsBackdrop,
                                    content = pillContent,
                                )
                            } else {
                                pillContent()
                                HorizontalDivider(thickness = 0.5.dp, color = palette.divider)
                            }
                        }
                    }
                }

                if (folder != null && folderState != null && folderState.selecting) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .background(pageColor)
                            .windowInsetsPadding(horizontalSafeInsets)
                            .padding(top = topBarContentPadding(), start = PAGE_GUTTER, end = PAGE_GUTTER, bottom = 6.dp),
                    ) {
                        LocalFolderSelectionBar(
                            folder = folder,
                            state = folderState,
                            songs = songs,
                        )
                    }
                }

}
