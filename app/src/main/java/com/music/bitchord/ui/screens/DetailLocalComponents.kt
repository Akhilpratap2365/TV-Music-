package com.music.bitchord.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import com.music.bitchord.R
import com.music.bitchord.data.LocalGroup
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.model.CARD_ART_PX
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.data.settings.LocalMusicViewPrefs
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.components.longPressMenuClickable
import com.music.bitchord.ui.components.menuAnchor
import com.music.bitchord.ui.components.thumbnailBorder
import com.music.bitchord.ui.graphics.rememberCompactArtworkRequest
import com.music.bitchord.ui.graphics.takeIfKnownArtwork
import com.music.bitchord.ui.theme.ArtworkPalette
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Single source of truth for the fixed LazyColumn header row indices on
 * [DetailScreen], keeping sticky tab jump offsets, `LocalFastScrollBar`, and
 * `LocalLetterIndex` strictly aligned with emitted items.
 */
@Immutable
internal data class DetailListLayoutSpec(
    val tabsRowIndex: Int,
    val contentStartIndex: Int,
)

internal fun computeDetailListLayoutSpec(
    searching: Boolean,
    hasAlbumAbout: Boolean,
    hasTabsOrNote: Boolean,
    hasScanBanner: Boolean,
    hasBackgroundStatus: Boolean,
    hasCreatePlaylistRow: Boolean,
    hasImportPlaylistRow: Boolean,
    hasBreadcrumbsRow: Boolean,
    childFolderCount: Int,
): DetailListLayoutSpec {
    val tabsRowIndex = 1 + (if (searching) 1 else 0) + (if (hasAlbumAbout) 1 else 0)
    val contentStartIndex = tabsRowIndex +
        (if (hasTabsOrNote) 1 else 0) +
        (if (hasScanBanner) 1 else 0) +
        (if (hasBackgroundStatus) 1 else 0) +
        (if (hasCreatePlaylistRow) 1 else 0) +
        (if (hasImportPlaylistRow) 1 else 0) +
        (if (hasBreadcrumbsRow) 1 else 0) +
        childFolderCount.coerceAtLeast(0)
    return DetailListLayoutSpec(
        tabsRowIndex = tabsRowIndex,
        contentStartIndex = contentStartIndex,
    )
}

@Immutable
internal data class LocalDetailScrollHandlers(
    val onSelectFolderTab: (LocalFolderTab) -> Unit,
    val onReselectFolderTab: (LocalFolderTab) -> Unit,
)

/**
 * Owns scroll-position restoration, debounced persistence via [LocalMusicViewPrefs],
 * and synchronous tab-switch scroll handoffs for Local Music detail pages.
 */
@Composable
internal fun rememberLocalDetailScrollHandlers(
    browseId: String,
    keepsScroll: Boolean,
    folderState: LocalFolderState?,
    listState: LazyListState,
    tabScrollScope: CoroutineScope,
    tabsRowIndex: Int,
    tabStickyPx: Int,
    searchBarPx: Int,
    searching: Boolean,
    rowsLoading: Boolean,
): LocalDetailScrollHandlers {
    val context = LocalContext.current
    val scrollPrefs = remember(context) { LocalMusicViewPrefs.prefs(context) }

    fun keepScroll(scrollTab: LocalFolderTab, index: Int, offset: Int) {
        LocalMusicViewPrefs.saveScrollPosition(scrollPrefs, browseId, scrollTab.name, index, offset)
    }

    // False until the position kept from the last run has been tried.
    var scrollSettled by remember(browseId) { mutableStateOf(folderState?.diskScrollApplied == true) }
    // A restore that gave up leaves the top of its tab showing; that top is
    // not the listener's choice, so it is not saved over the position kept.
    var gaveUpTab by remember(browseId) { mutableStateOf<LocalFolderTab?>(null) }
    val searchingNow by rememberUpdatedState(searching)
    val rowsLoadingNow by rememberUpdatedState(rowsLoading)

    fun savableScroll(scrollTab: LocalFolderTab, index: Int, offset: Int): Boolean =
        keepsScroll && scrollSettled && !searchingNow && !rowsLoadingNow &&
            !(gaveUpTab == scrollTab && index == 0 && offset == 0)

    LaunchedEffect(browseId, folderState) {
        if (!keepsScroll || folderState == null) return@LaunchedEffect
        if (!folderState.diskScrollApplied) {
            val targetTab = folderState.tab
            val saved = folderState.savedScrollByTab[targetTab]
            if (saved != null && (saved.first > 0 || saved.second > 0)) {
                val total = withTimeoutOrNull(4_000) {
                    snapshotFlow { if (rowsLoadingNow) 0 else listState.layoutInfo.totalItemsCount }
                        .first { it > saved.first }
                }
                val stillWanted = folderState.tab == targetTab &&
                    folderState.savedScrollByTab[targetTab] == saved
                if (total != null && stillWanted && listState.firstVisibleItemIndex == 0 &&
                    listState.firstVisibleItemScrollOffset == 0
                ) {
                    listState.scrollToItem(saved.first.coerceAtMost(total - 1), saved.second)
                } else if (total == null && stillWanted) {
                    gaveUpTab = targetTab
                }
            }
            folderState.diskScrollApplied = true
        }
        scrollSettled = true
    }

    LaunchedEffect(scrollSettled, folderState, listState) {
        if (!keepsScroll || folderState == null || !scrollSettled) return@LaunchedEffect
        snapshotFlow {
            Triple(folderState.tab, listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        }.collectLatest { (scrollTab, index, offset) ->
            delay(400)
            if (!savableScroll(scrollTab, index, offset)) return@collectLatest
            if (gaveUpTab == scrollTab) gaveUpTab = null
            keepScroll(scrollTab, index, offset)
        }
    }

    val onSelectFolderTab: (LocalFolderTab) -> Unit = { nextTab ->
        if (folderState != null && folderState.tab != nextTab) {
            val prev = folderState.tab
            val tabsInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "folder-tabs" }
            val pinned = if (tabsInfo != null) tabsInfo.offset < tabStickyPx + searchBarPx
            else listState.firstVisibleItemIndex > 0
            val leftIndex = listState.firstVisibleItemIndex
            val leftOffset = listState.firstVisibleItemScrollOffset
            if (!keepsScroll || savableScroll(prev, leftIndex, leftOffset)) {
                folderState.savedScrollByTab = folderState.savedScrollByTab + (prev to (leftIndex to leftOffset))
                if (keepsScroll) {
                    if (gaveUpTab == prev) gaveUpTab = null
                    keepScroll(prev, leftIndex, leftOffset)
                }
            }
            val saved = folderState.savedScrollByTab[nextTab]
            folderState.tab = nextTab
            if (saved != null && (saved.first > 0 || saved.second > 0)) {
                listState.requestScrollToItem(saved.first, saved.second)
            } else if (pinned) {
                listState.requestScrollToItem(tabsRowIndex, -(tabStickyPx + searchBarPx))
            }
        }
    }

    val onReselectFolderTab: (LocalFolderTab) -> Unit = { tab ->
        if (folderState != null) {
            folderState.savedScrollByTab = folderState.savedScrollByTab - tab
            if (keepsScroll) keepScroll(tab, 0, 0)
            if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                tabScrollScope.launch {
                    if (listState.firstVisibleItemIndex > 12) listState.scrollToItem(12)
                    listState.animateScrollToItem(0)
                }
            }
        }
    }

    return LocalDetailScrollHandlers(
        onSelectFolderTab = onSelectFolderTab,
        onReselectFolderTab = onReselectFolderTab,
    )
}

private const val SYNC_FOLDER_TREE_LIMIT = 1_500

@Composable
internal fun rememberFolderTree(
    localDirectoryPath: String?,
    localRoot: String?,
    source: List<Song>,
    volumeLabels: Map<String, String>,
    externalFallbackLabel: String,
    internalStorageLabel: String,
): LocalGroups.FolderTreeNode? {
    if (localDirectoryPath == null) return null
    val syncTree = remember(
        localDirectoryPath,
        localRoot,
        source,
        volumeLabels,
        externalFallbackLabel,
        internalStorageLabel,
    ) {
        if (source.size <= SYNC_FOLDER_TREE_LIMIT) {
            LocalGroups.folderTreeOf(
                folderId = localRoot ?: "local:all",
                dirPath = localDirectoryPath,
                allSongs = source,
                volumeLabels = volumeLabels,
                externalFallback = externalFallbackLabel,
                internalLabel = internalStorageLabel,
            )
        } else {
            null
        }
    }
    if (syncTree != null) return syncTree
    var retained by remember(localDirectoryPath) { mutableStateOf<LocalGroups.FolderTreeNode?>(null) }
    val asyncTree by produceState<LocalGroups.FolderTreeNode?>(
        initialValue = retained,
        keys = arrayOf(
            localDirectoryPath,
            localRoot,
            source,
            volumeLabels,
            externalFallbackLabel,
            internalStorageLabel,
        ),
    ) {
        val computed = withContext(Dispatchers.Default) {
            LocalGroups.folderTreeOf(
                folderId = localRoot ?: "local:all",
                dirPath = localDirectoryPath,
                allSongs = source,
                volumeLabels = volumeLabels,
                externalFallback = externalFallbackLabel,
                internalLabel = internalStorageLabel,
            )
        }
        retained = computed
        value = computed
    }
    return asyncTree
}

private const val COLLAGE_TILE_LOADING = 0
private const val COLLAGE_TILE_LOADED = 1
private const val COLLAGE_TILE_ERROR = -1

@Composable
internal fun rememberCompactThumbRequest(url: String?, decodePx: Int): ImageRequest? {
    val effectiveUrl = url.takeIfKnownArtwork() ?: return null
    val isLocalCover = effectiveUrl.startsWith("localcover:")
    val resolved = if (isLocalCover) effectiveUrl else effectiveUrl.artworkAt(decodePx)
    return rememberCompactArtworkRequest(resolved, decodePx, opaque = isLocalCover)
}

/**
 * 2x2 cover collage expecting 4 distinct cover URLs (all callers guard `covers.size >= 4`).
 * Keeps [fallback] visible until all 4 tiles load, or falls back deterministically to the first
 * loaded cover once settled so artless or partial-art folders never render blank quadrants.
 */
@Composable
internal fun ArtworkCollageSleeve(
    covers: List<String>,
    modifier: Modifier = Modifier,
    decodePx: Int = CARD_ART_PX,
    onAllFailed: (() -> Unit)? = null,
    fallback: @Composable () -> Unit = {},
) {
    val negativeRev by com.music.bitchord.data.LocalArtwork.negativeCacheRevision.collectAsStateWithLifecycle()
    val c0 = covers.getOrNull(0)
    val c1 = covers.getOrNull(1)
    val c2 = covers.getOrNull(2)
    val c3 = covers.getOrNull(3)
    var s0 by remember(c0, decodePx, negativeRev) {
        mutableIntStateOf(if (c0.takeIfKnownArtwork() == null) COLLAGE_TILE_ERROR else COLLAGE_TILE_LOADING)
    }
    var s1 by remember(c1, decodePx, negativeRev) {
        mutableIntStateOf(if (c1.takeIfKnownArtwork() == null) COLLAGE_TILE_ERROR else COLLAGE_TILE_LOADING)
    }
    var s2 by remember(c2, decodePx, negativeRev) {
        mutableIntStateOf(if (c2.takeIfKnownArtwork() == null) COLLAGE_TILE_ERROR else COLLAGE_TILE_LOADING)
    }
    var s3 by remember(c3, decodePx, negativeRev) {
        mutableIntStateOf(if (c3.takeIfKnownArtwork() == null) COLLAGE_TILE_ERROR else COLLAGE_TILE_LOADING)
    }
    val allLoaded = s0 == COLLAGE_TILE_LOADED && s1 == COLLAGE_TILE_LOADED &&
        s2 == COLLAGE_TILE_LOADED && s3 == COLLAGE_TILE_LOADED
    val allSettled = s0 != COLLAGE_TILE_LOADING && s1 != COLLAGE_TILE_LOADING &&
        s2 != COLLAGE_TILE_LOADING && s3 != COLLAGE_TILE_LOADING
    val singleFallbackCover = if (allSettled && !allLoaded) {
        when {
            s0 == COLLAGE_TILE_LOADED -> c0
            s1 == COLLAGE_TILE_LOADED -> c1
            s2 == COLLAGE_TILE_LOADED -> c2
            s3 == COLLAGE_TILE_LOADED -> c3
            else -> null
        }
    } else null
    var singleFallbackLoaded by remember(singleFallbackCover, decodePx) { mutableStateOf(false) }
    val allFailed = allSettled && !allLoaded && singleFallbackCover == null
    if (onAllFailed != null) {
        androidx.compose.runtime.LaunchedEffect(allFailed) {
            if (allFailed) onAllFailed()
        }
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (!allLoaded && !singleFallbackLoaded) {
            fallback()
        }
        Column(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer { alpha = if (allLoaded) 1f else 0f },
        ) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                CollageTile(c0, decodePx, Modifier.weight(1f).fillMaxSize()) { s0 = it }
                CollageTile(c1, decodePx, Modifier.weight(1f).fillMaxSize()) { s1 = it }
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                CollageTile(c2, decodePx, Modifier.weight(1f).fillMaxSize()) { s2 = it }
                CollageTile(c3, decodePx, Modifier.weight(1f).fillMaxSize()) { s3 = it }
            }
        }
        if (singleFallbackCover != null) {
            AsyncImage(
                model = rememberCompactThumbRequest(singleFallbackCover, decodePx),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onState = { state ->
                    if (state is AsyncImagePainter.State.Success) {
                        singleFallbackLoaded = true
                    }
                },
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

@Composable
private fun CollageTile(
    url: String?,
    decodePx: Int,
    modifier: Modifier,
    onTileState: (Int) -> Unit,
) {
    val request = rememberCompactThumbRequest(url, decodePx)
    if (request == null) {
        SideEffect { onTileState(COLLAGE_TILE_ERROR) }
        Box(modifier)
    } else {
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onState = { state ->
                when (state) {
                    is AsyncImagePainter.State.Success -> onTileState(COLLAGE_TILE_LOADED)
                    is AsyncImagePainter.State.Error -> onTileState(COLLAGE_TILE_ERROR)
                    is AsyncImagePainter.State.Loading, is AsyncImagePainter.State.Empty -> onTileState(COLLAGE_TILE_LOADING)
                }
            },
            modifier = modifier,
        )
    }
}

@Composable
internal fun FolderBreadcrumbsRow(
    breadcrumbs: List<Pair<String, String>>,
    palette: ArtworkPalette,
    onSelectPath: (String, String) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = PAGE_GUTTER, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(breadcrumbs, key = { i, item -> "crumb:$i:${item.first}" }) { index, (path, label) ->
            val isLast = index == breadcrumbs.lastIndex
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(enabled = !isLast) {
                            onSelectPath(path, label)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (isLast) palette.accent.copy(alpha = 0.16f) else palette.onBackground.copy(alpha = 0.08f),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isLast) palette.accent else palette.onBackground,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
                if (!isLast) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = palette.onBackgroundVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LocalChildFolderRow(
    group: LocalGroup,
    palette: ArtworkPalette,
    onClick: () -> Unit,
    onMore: (() -> Unit)? = null,
) {
    val resolvedArt = rememberLocalGroupArtwork(
        group = group,
        allowCollage = true,
        includeRemoteFallback = true,
    )
    val collage = resolvedArt.collageCovers
    val coverArt = resolvedArt.singleCover
    val thumbShape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onMore != null) {
                    Modifier.longPressMenuClickable(
                        onClick = onClick,
                        onLongClick = onMore,
                        liftPadding = PaddingValues(horizontal = PAGE_GUTTER),
                    )
                } else {
                    Modifier.clickable(onClick = onClick)
                },
            )
            .padding(start = PAGE_GUTTER, end = if (onMore != null) 6.dp else PAGE_GUTTER, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(thumbShape)
                .background(palette.onBackground.copy(alpha = 0.08f))
                .thumbnailBorder(thumbShape),
            contentAlignment = Alignment.Center,
        ) {
            when {
                collage.size >= 4 -> ArtworkCollageSleeve(
                    covers = collage,
                    decodePx = 128,
                    modifier = Modifier.fillMaxSize(),
                    fallback = {
                        Icon(
                            imageVector = Icons.Rounded.Folder,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                )
                else -> {
                    Icon(
                        imageVector = Icons.Rounded.Folder,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(24.dp),
                    )
                    if (coverArt != null) {
                        AsyncImage(
                            model = rememberCompactThumbRequest(coverArt, 160),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = group.title,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = pluralStringResource(R.plurals.song_count_plural, group.songs.size, group.songs.size),
                style = MaterialTheme.typography.bodySmall,
                color = palette.onBackgroundVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onMore != null) {
            IconButton(
                onClick = onMore,
                modifier = Modifier.menuAnchor(),
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.local_more_actions),
                    tint = palette.onBackgroundVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = palette.onBackgroundVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * Builds a deduplicated catalogue of local album and track titles for a Local Artist or
 * Local Album Artist page so [com.music.bitchord.data.AppleArtistArtRepository] can confirm an artist match safely.
 */
internal fun primaryArtistForArtworkLookup(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val stripped = trimmed
        .split(ARTIST_CREDIT_SPLIT_REGEX, limit = 2)
        .first()
        .trim()
        .trimEnd(',', ';', '/', '&', '-')
        .trim()
    val norm = stripped.lowercase(Locale.ROOT)
    return if (norm in GENERIC_ARTIST_NAMES) "" else stripped
}

internal fun resolveLocalAlbumCanvasCredit(songs: List<Song>): String {
    if (LocalGroups.resolvedAlbumCredit(songs) == LocalGroups.VARIOUS_ARTISTS) {
        return LocalGroups.VARIOUS_ARTISTS
    }
    val albumArtist = songs
        .mapNotNull { it.localAlbumArtist?.let(::primaryArtistForArtworkLookup)?.takeIf(String::isNotEmpty) }
        .groupingBy { it }
        .eachCount()
        .maxByOrNull { it.value }
        ?.key
    if (!albumArtist.isNullOrBlank()) return albumArtist
    return songs
        .mapNotNull { primaryArtistForArtworkLookup(it.artist).takeIf(String::isNotEmpty) }
        .groupingBy { it }
        .eachCount()
        .maxByOrNull { it.value }
        ?.key
        .orEmpty()
}

private val ARTIST_CREDIT_SPLIT_REGEX = Regex(
    """(?i)(?:\s*;\s*|\s+/\s+|\s+\bfeat\.?\b|\s+\bft\.?\b|\s+\bfeaturing\b)""",
)
private val TRACK_NUMBER_PREFIX_REGEX = Regex("""^\d{1,3}\s*(?:[-._)]\s+)""")
internal val GENERIC_ARTIST_NAMES = setOf(
    "unknown",
    "unknown artist",
    "various",
    "various artists",
    "va",
    "v.a.",
    "v.a",
    "<unknown>",
)

internal fun localArtistAppleCatalogue(
    songs: List<Song>,
    albums: List<LocalGroup>,
): List<String> = buildList {
    val seen = LinkedHashSet<String>()
    fun addTitle(raw: String?) {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return
        if (seen.add(trimmed.lowercase(Locale.ROOT))) add(trimmed)
        val stripped = trimmed.replace(TRACK_NUMBER_PREFIX_REGEX, "").trim()
        if (stripped.isNotEmpty() && seen.add(stripped.lowercase(Locale.ROOT))) add(stripped)
    }
    albums.forEach { addTitle(it.title) }
    songs.forEach {
        addTitle(it.albumName)
        addTitle(it.title)
    }
}
