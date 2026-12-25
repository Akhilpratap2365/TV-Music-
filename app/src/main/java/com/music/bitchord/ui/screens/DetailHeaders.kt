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

/** The artist photo, very slightly taller than it is wide. */
internal const val ARTIST_PHOTO_RATIO = 0.95f

/** The framed sleeve on a release page, as a fraction of the page width. */
internal const val SLEEVE_FRACTION = 0.76f

/** ...and of its height, so a landscape window still shows the title under it. */
internal const val SLEEVE_MAX_HEIGHT = 0.5f

private val SLEEVE_SHAPE = RoundedCornerShape(12.dp)
private val SLEEVE_SHADOW = 18.dp

/**
 * The tallest a full-bleed sleeve may be, as a fraction of the page's height.
 * Wide and landscape windows cap the hero height here so the title, actions,
 * and opening tracks stay visible above the fold while still running full-bleed.
 */
internal const val FULL_BLEED_MAX_HEIGHT = 0.62f

/** Tighter hero height cap on compact phone landscape screens (< 480dp tall). */
internal const val FULL_BLEED_COMPACT_MAX_HEIGHT = 0.48f

/** How much of a full-bleed sleeve's foot dissolves into the page — the player's banner's share. */
private const val FULL_BLEED_FADE_FRACTION = 0.42f

/** How far the title rides up into that dissolve, where the sleeve has all but gone. */
private val FULL_BLEED_TITLE_OVERLAP = 44.dp

/** Shuffle and Add to Library either side of the release page's Play pill. */
private val RELEASE_SIDE_BUTTON = 50.dp
private val RELEASE_ACTION_GAP = 14.dp

/**
 * The height of the local search's filter row (the 46.dp field and the 10.dp under
 * it), in the list and pinned under the top bar alike. The pinned copy sits this
 * far above the tabs, so every place that compares the real tabs row with the pin
 * line adds it.
 */
internal val SEARCH_FIELD_HEIGHT = 46.dp
internal val SEARCH_FIELD_GAP = 10.dp
internal val SEARCH_BAR_HEIGHT = SEARCH_FIELD_HEIGHT + SEARCH_FIELD_GAP

/** Past this the Play pill stops growing, so a tablet doesn't get a bar. */
private val RELEASE_ACTIONS_MAX_WIDTH = 420.dp
internal val PILL_SHAPE = RoundedCornerShape(12.dp)

/**
 * Where the search field sits once it is open — directly under the header,
 * which is item zero. The one place that has to know, so that opening the
 * search can carry the page up to it.
 */
internal const val SEARCH_ITEM_INDEX = 1

/** How long the header's Play and Shuffle take to fold away, with a little to settle. */
internal const val HEADER_COLLAPSE_MS = 240L

/** The inset the header text and the action pills share. */
internal val HEADER_GUTTER = PAGE_GUTTER + 8.dp

/** Extra breathing room for the editorial copy on album and artist pages. */
internal val ABOUT_GUTTER = PAGE_GUTTER + 6.dp

/** The artist bio and everything below it: the page edge every page shares. */
internal val ARTIST_CONTENT_GUTTER = PAGE_GUTTER

/**
 * How far past the foot of the artist photo the name is allowed to hang.
 *
 * Sat flush to the bottom of the picture it lands wherever the picture happens
 * to be busy, and on a photo with anything going on down there the name reads
 * as part of it rather than as a caption to it. Dropped clear, it sits on the
 * blurred colour instead, which has nothing in it to compete.
 */
private val HEADER_DROP = 44.dp

/** How far the artist name/logo and everything under it sit above the usual [HEADER_DROP]. */
private val ARTIST_HEADER_LIFT = 64.dp

/** The artist action row: a large Play flanked by two smaller glass circles. */
private val ARTIST_PLAY_BUTTON = 70.dp

/** A larger share of a smaller circle than the release headers' 0.44. */
private const val ARTIST_PLAY_ICON_SCALE = 0.56f
private val ARTIST_SIDE_BUTTON = 52.dp
private val ARTIST_ACTION_GAP = 24.dp

/** The title logo's widest share of the page, and tallest share of the photo. */
private const val ARTIST_LOGO_WIDTH = 0.82f

/** The signature closing the About section. */
private val ABOUT_LOGO_HEIGHT = 56.dp

/** A signature is drawn at this share of a title logo's size. */
private const val SIGNATURE_SCALE = 0.7f
private const val ARTIST_LOGO_MAX_HEIGHT = 0.30f

private const val LOGO_RETRIES = 2
private const val LOGO_RETRY_DELAY_MS = 800L

/** Vector signatures decode at this width so small files stay crisp laid out large. */
private const val SVG_DECODE_WIDTH = 1600

private val CREDIT_SEPARATOR = Regex(""",\s|\s&\s|\s(?:x|and|feat\.?|ft\.?|with)\s""", RegexOption.IGNORE_CASE)

/** Whether this reads as several artists credited together rather than one name. */
internal fun String.looksLikeCredit() = CREDIT_SEPARATOR.containsMatchIn(this)


/**
 * An album or playlist, laid out as Apple Music does: the sleeve framed in the
 * middle of the page, the title, credit and meta under it, then Shuffle, a
 * labelled Play pill and Add to Library across one row.
 *
 * One flat page colour behind all of it — the sleeve is a picture *on* the
 * page, not the page's top edge, so there is nothing to blend into and no
 * layer drawn behind the list. Search, sort and the overflow menu are the top
 * bar's, not this header's.
 */
internal class DetailHeaderBundle(
    val isArtistLayout: Boolean,
    val page: DetailPage,
    val palette: ArtworkPalette,
    val artHeight: Dp,
    val appleArt: AppleArtistArt?,
    val signature: ArtistSignature?,
    val appleChecked: Boolean,
    val sleeveSize: Dp,
    val fullBleed: Boolean,
    val fullBleedMaxHeight: Dp = Dp.Unspecified,
    val showSleeve: Boolean,
    val allowFallbackBestCover: Boolean = true,
    val heroUrl: String? = null,
    val compactLandscape: Boolean,
    val isSyncing: Boolean,
    val manualRefreshing: Boolean,
    val collageCovers: List<String>,
    val fallbackRemoteCover: String?,
    val canvas: CanvasArtwork?,
    val songs: List<Song>,
    val onPlay: () -> Unit,
    val onShuffle: () -> Unit,
    val showActions: Boolean,
    val onArtistClick: ((String, String) -> Unit)?,
    val onToggleLibrary: (() -> Unit)?,
    val onDownloadAll: (() -> Unit)?,
)

@Composable
internal fun DetailHeaderSlot(bundle: DetailHeaderBundle) {
    if (bundle.isArtistLayout) {
        ArtistHeader(
            page = bundle.page,
            palette = bundle.palette,
            artHeight = bundle.artHeight,
            appleArt = bundle.appleArt,
            signature = bundle.signature,
            appleChecked = bundle.appleChecked,
            fullBleed = bundle.fullBleed,
            sleeveSize = bundle.sleeveSize,
            heroUrl = bundle.heroUrl,
            canvas = bundle.canvas,
        )
    } else {
        ReleaseHeader(
            page = bundle.page,
            palette = bundle.palette,
            sleeveSize = bundle.sleeveSize,
            fullBleed = bundle.fullBleed,
            fullBleedMaxHeight = bundle.fullBleedMaxHeight,
            showSleeve = bundle.showSleeve,
            allowFallbackBestCover = bundle.allowFallbackBestCover,
            compactLandscape = bundle.compactLandscape,
            isSyncing = bundle.isSyncing,
            manualRefreshing = bundle.manualRefreshing,
            localArtistPhoto = null,
            collageCovers = bundle.collageCovers,
            fallbackRemoteCover = bundle.fallbackRemoteCover,
            artistAlbumCount = null,
            canvas = bundle.canvas,
            songs = bundle.songs,
            onPlay = bundle.onPlay,
            onShuffle = bundle.onShuffle,
            showActions = bundle.showActions,
            onArtistClick = bundle.onArtistClick,
            onToggleLibrary = bundle.onToggleLibrary,
            onDownloadAll = bundle.onDownloadAll,
        )
    }
}

@Composable
private fun ReleaseHeader(
    page: DetailPage,
    palette: ArtworkPalette,
    sleeveSize: Dp,
    /**
     * Runs the sleeve the page's width off the top of the screen, dissolving
     * into the page colour like the player's banner, in place of the framed
     * one. Everything under it is unchanged.
     */
    fullBleed: Boolean,
    fullBleedMaxHeight: Dp = Dp.Unspecified,
    showSleeve: Boolean,
    allowFallbackBestCover: Boolean = true,
    localArtistPhoto: String?,
    collageCovers: List<String> = emptyList(),
    fallbackRemoteCover: String? = null,
    artistAlbumCount: Int?,
    canvas: CanvasArtwork?,
    songs: List<Song>,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onArtistClick: ((String, String) -> Unit)?,
    onToggleLibrary: (() -> Unit)?,
    /** The Cached songs folder's: saves every track on it to Downloads. Null hides it. */
    onDownloadAll: (() -> Unit)? = null,
    compactLandscape: Boolean = false,
    isSyncing: Boolean = false,
    manualRefreshing: Boolean = false,
    /** Play and Shuffle fold away while a local page is being searched. */
    showActions: Boolean = true,
) {
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val sleeveMaxPx = with(LocalDensity.current) {
        val targetDp = if (fullBleed) LocalConfiguration.current.screenWidthDp.dp else sleeveSize
        targetDp.roundToPx().coerceIn(HEADER_ART_PX, PLAYER_ART_PX)
    }
    val actionsEnter = if (reduceAnimation) EnterTransition.None else expandVertically(tween(220)) + fadeIn(tween(180))
    val actionsExit = if (reduceAnimation) ExitTransition.None else shrinkVertically(tween(200)) + fadeOut(tween(140))
    var showUpdating by remember(page.browseId) { mutableStateOf(false) }
    LaunchedEffect(isSyncing, manualRefreshing) {
        if (!isSyncing) {
            showUpdating = false
        } else if (manualRefreshing) {
            showUpdating = true
        } else {
            delay(250)
            showUpdating = true
        }
    }
    val (credit, details) = page.headerLines(songs.size, songs.playtime())
    val meta = artistAlbumCount?.let { count ->
        listOf(pluralStringResource(R.plurals.album_count, count, count), details)
            .filter { it.isNotBlank() }.joinToString(" · ")
    } ?: details
    // Every row on a release carries the same credit — see [pageCredit] — so
    // the first one speaks for the whole page, the same source the rows'
    // own long-press "Open artist" already reads from.
    val artist = songs.firstOrNull()
    val localRoot = LocalGroups.folderOf(page.browseId)
    val artistTargetId = if (localRoot != null && page.type == BrowseType.ALBUM && credit.isNotBlank()) {
        if (credit.equals(LocalGroups.VARIOUS_ARTISTS, ignoreCase = true)) {
            LocalGroups.albumArtistPageId(localRoot, LocalGroups.VARIOUS_ARTISTS)
        } else {
            LocalGroups.artistPageId(localRoot, credit)
        }
    } else {
        artist?.artistId
    }
    val artistTargetName = if (localRoot != null && page.type == BrowseType.ALBUM) {
        credit
    } else {
        artist?.artist?.takeIf { artist.artistId != null } ?: credit
    }
    val negativeRev by com.music.bitchord.data.LocalArtwork.negativeCacheRevision.collectAsStateWithLifecycle()
    val effectivePageThumb = remember(page.thumbnailUrl, negativeRev) { page.thumbnailUrl.takeIfKnownArtwork() }
    val effectiveArtistPhoto = remember(localArtistPhoto, negativeRev) { localArtistPhoto.takeIfKnownArtwork() }
    val isLikedOffline = OfflinePlaylists.isLikedPage(page.browseId)
    val fallbackBestCover = remember(allowFallbackBestCover, effectivePageThumb, collageCovers, songs, isLikedOffline, negativeRev) {
        if (!allowFallbackBestCover || collageCovers.isNotEmpty() || effectivePageThumb != null || isLikedOffline) null
        else LocalGroups.bestCover(songs)
    }
    val singleCoverUrl = remember(collageCovers, isLikedOffline, effectivePageThumb, fallbackBestCover, fallbackRemoteCover, negativeRev) {
        if (collageCovers.isNotEmpty()) {
            collageCovers.first().takeIfKnownArtwork()
        } else if (isLikedOffline) {
            null
        } else {
            effectivePageThumb ?: fallbackBestCover ?: fallbackRemoteCover
        }
    }
    var artFailed by remember(effectivePageThumb, singleCoverUrl, effectiveArtistPhoto) { mutableStateOf(false) }
    // A placeholder is a sleeve or it is nothing, as on the player: blown out
    // to the page's width it would only tint the top of the screen. Every page
    // that has real artwork (single cover, fallback cover, 4-cover collage, or
    // the Offline Liked Songs gradient + heart) honors the full-bleed toggle.
    val hasBleedArt = isLikedOffline || collageCovers.size >= 4 || singleCoverUrl != null
    val bleed = showSleeve && fullBleed && hasBleedArt && !artFailed

    if (compactLandscape && showSleeve && !bleed && page.browseId.startsWith("local:")) {
        val sideSleeveSize = 96.dp
        val buttonSize = 42.dp
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    top = topBarContentPadding(),
                    start = HEADER_GUTTER,
                    end = HEADER_GUTTER,
                    bottom = 12.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(sideSleeveSize)
                    .shadow(10.dp, SLEEVE_SHAPE)
                    .background(palette.elevated)
                    .thumbnailBorder(SLEEVE_SHAPE),
            ) {
                when {
                    isLikedOffline -> {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFFE91E63), Color(0xFF8E24AA)),
                                    ),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Favorite,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(sideSleeveSize * 0.42f),
                            )
                        }
                    }
                    collageCovers.size >= 4 -> {
                        ArtworkCollageSleeve(
                            covers = collageCovers,
                            decodePx = 192,
                            modifier = Modifier.matchParentSize(),
                            fallback = {
                                CoverPlaceholder(
                                    icon = page.placeholderIcon(),
                                    base = palette.elevated,
                                    tint = palette.onBackgroundVariant,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            },
                        )
                    }
                    else -> {
                        CoverPlaceholder(
                            icon = page.placeholderIcon(),
                            base = palette.elevated,
                            tint = palette.onBackgroundVariant,
                            modifier = Modifier.matchParentSize(),
                        )
                        if (singleCoverUrl != null) {
                            AsyncImage(
                                model = rememberHighResArtRequest(singleCoverUrl, maxPx = sleeveMaxPx),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                onState = { artFailed = it is AsyncImagePainter.State.Error },
                                modifier = Modifier.matchParentSize(),
                            )
                        }
                    }
                }
                canvas?.let { clip ->
                    CanvasArtworkPlayer(
                        canvas = clip,
                        isPlaying = true,
                        modifier = Modifier.matchParentSize(),
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = page.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (credit.isNotBlank()) {
                    Text(
                        text = credit,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.onBackgroundVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.let { m ->
                            if (artistTargetId == null || onArtistClick == null) m
                            else m.clip(RoundedCornerShape(6.dp)).clickable { onArtistClick(artistTargetId, artistTargetName) }
                        },
                    )
                }
                if (meta.isNotBlank() || showUpdating) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.onBackgroundVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                        AnimatedVisibility(
                            visible = showUpdating,
                            enter = fadeIn(tween(180)),
                            exit = fadeOut(tween(220)),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(11.dp),
                                    strokeWidth = 1.5.dp,
                                    color = palette.accent,
                                )
                                Text(
                                    text = stringResource(R.string.playlist_updating),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.onBackgroundVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                // Visible from the start, so a page whose songs arrive late draws
                // its pills as before; only a search opening or closing animates.
                AnimatedVisibility(
                    visible = showActions,
                    enter = actionsEnter,
                    exit = actionsExit,
                ) {
                    if (songs.isNotEmpty()) Column {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(RELEASE_ACTION_GAP),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ActionPill(
                                icon = BitChordIcons.Play,
                                label = stringResource(R.string.play),
                                onClick = onPlay,
                                filled = true,
                                size = buttonSize,
                                modifier = Modifier.weight(1f),
                            )
                            ActionPill(
                                icon = BitChordIcons.Shuffle,
                                label = stringResource(R.string.shuffle),
                                onClick = onShuffle,
                                filled = false,
                                size = buttonSize,
                                modifier = Modifier.weight(1f),
                            )
                            onDownloadAll?.let {
                                CircleIconButton(
                                    icon = Icons.Rounded.Download,
                                    contentDescription = stringResource(R.string.download_all),
                                    onClick = it,
                                    size = buttonSize,
                                )
                            }
                        }
                    }
                }
            }
        }
        return
    }

    val actionButtonSize = if (compactLandscape) 42.dp else RELEASE_SIDE_BUTTON

    Column(
        modifier = Modifier
            .fillMaxWidth()
            // Clear of the floating bar, which only a full-bleed sleeve runs under.
            .padding(
                top = if (bleed) 0.dp else topBarContentPadding(),
                bottom = if (compactLandscape) 10.dp else 18.dp,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (bleed) {
            Box(
                Modifier
                    .fillMaxWidth()
                    // Laid out shorter than it draws, so the title rides up into
                    // the dissolve rather than starting under a band of page
                    // colour where the sleeve has already gone. Capped against
                    // [fullBleedMaxHeight] so wide and landscape windows keep
                    // the title, actions, and tracks above the fold.
                    .layout { measurable, constraints ->
                        val maxH = if (fullBleedMaxHeight != Dp.Unspecified) {
                            fullBleedMaxHeight.roundToPx().coerceAtLeast(1)
                        } else {
                            constraints.maxWidth
                        }
                        val boxHeight = minOf(constraints.maxWidth, maxH)
                        val placeable = measurable.measure(
                            constraints.copy(minHeight = boxHeight, maxHeight = boxHeight),
                        )
                        val height = (placeable.height - FULL_BLEED_TITLE_OVERLAP.roundToPx()).coerceAtLeast(0)
                        layout(placeable.width, height) { placeable.place(0, 0) }
                    },
            ) {
                var canvasCover by remember(canvas) { mutableStateOf(0f) }
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        // The mask below erases part of what this layer drew,
                        // which it can only do in a buffer of its own.
                        .graphicsLayer {
                            compositingStrategy = CompositingStrategy.Offscreen
                            // Hand off to the clip so its dissolve reveals the
                            // page colour, not the still sleeve underneath.
                            alpha = 1f - canvasCover
                        }
                        .drawWithContent {
                            drawContent()
                            // The player banner's dissolve, along smootherstep so
                            // neither end of it shows as a line.
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colorStops = Array(FADE_CURVE_STOPS + 1) { i ->
                                        val t = i / FADE_CURVE_STOPS.toFloat()
                                        t to Color.Black.copy(alpha = 1f - smootherStep(t))
                                    },
                                    startY = size.height * (1f - FULL_BLEED_FADE_FRACTION),
                                    endY = size.height,
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                        .background(palette.elevated),
                ) {
                    when {
                        isLikedOffline -> {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .background(
                                        Brush.linearGradient(
                                            listOf(Color(0xFFE91E63), Color(0xFF8E24AA)),
                                        ),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Favorite,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier
                                        .padding(bottom = if (compactLandscape) 14.dp else FULL_BLEED_TITLE_OVERLAP * 0.5f)
                                        .size(minOf(sleeveSize * 0.45f, if (compactLandscape) 64.dp else 104.dp)),
                                )
                            }
                        }
                        collageCovers.size >= 4 -> {
                            ArtworkCollageSleeve(
                                covers = collageCovers,
                                decodePx = (sleeveMaxPx / 2).coerceAtLeast(CARD_ART_PX),
                                modifier = Modifier.matchParentSize(),
                                onAllFailed = { artFailed = true },
                                fallback = {
                                    Box(Modifier.fillMaxSize().background(palette.elevated))
                                },
                            )
                        }
                        else -> {
                            AsyncImage(
                                model = rememberHighResArtRequest(singleCoverUrl, maxPx = sleeveMaxPx),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                onState = { artFailed = it is AsyncImagePainter.State.Error },
                                modifier = Modifier.matchParentSize(),
                            )
                        }
                    }
                }
                // Beside the still rather than inside its layer: a clip's
                // TextureView takes no Compose mask, so it dissolves itself.
                canvas?.let { clip ->
                    CanvasArtworkPlayer(
                        canvas = clip,
                        isPlaying = true,
                        bottomFade = FULL_BLEED_FADE_FRACTION,
                        onCoverChanged = { canvasCover = it },
                        modifier = Modifier.matchParentSize(),
                    )
                }
            }
        } else if (showSleeve) Box(
            Modifier
                .size(sleeveSize)
                .shadow(SLEEVE_SHADOW, SLEEVE_SHAPE)
                .background(palette.elevated)
                .thumbnailBorder(SLEEVE_SHAPE),
        ) {
            when {
                isLikedOffline -> {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFFE91E63), Color(0xFF8E24AA)),
                                ),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Favorite,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(sleeveSize * 0.42f),
                        )
                    }
                }
                collageCovers.size >= 4 -> {
                    ArtworkCollageSleeve(
                        covers = collageCovers,
                        modifier = Modifier.matchParentSize(),
                        fallback = {
                            CoverPlaceholder(
                                icon = page.placeholderIcon(),
                                base = palette.elevated,
                                tint = palette.onBackgroundVariant,
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                    )
                }
                else -> {
                    CoverPlaceholder(
                        icon = page.placeholderIcon(),
                        base = palette.elevated,
                        tint = palette.onBackgroundVariant,
                        modifier = Modifier.matchParentSize(),
                    )
                    if (singleCoverUrl != null) {
                        AsyncImage(
                            model = rememberHighResArtRequest(singleCoverUrl, maxPx = sleeveMaxPx),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            onState = { artFailed = it is AsyncImagePainter.State.Error },
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                }
            }
            // Animated cover art, inside the same frame. Always running:
            // unlike the player's sleeve there is no transport here to follow,
            // and the page is only up while it's being read.
            canvas?.let { clip ->
                CanvasArtworkPlayer(
                    canvas = clip,
                    isPlaying = true,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }

        if (!showSleeve && effectiveArtistPhoto != null && !artFailed) {
            AsyncImage(
                model = rememberHighResArtRequest(effectiveArtistPhoto, maxPx = HEADER_ART_PX),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onState = { artFailed = it is AsyncImagePainter.State.Error },
                modifier = Modifier.size(if (compactLandscape) 48.dp else 64.dp).clip(CircleShape),
            )
        }
        Spacer(Modifier.height(if (showSleeve) 20.dp else if (compactLandscape) 4.dp else 8.dp))
        Text(
            text = page.title,
            style = if (compactLandscape) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
            color = palette.onBackground,
            textAlign = TextAlign.Center,
            maxLines = if (compactLandscape) 1 else 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = HEADER_GUTTER),
        )
        if (credit.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = credit,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.Normal,
                    fontSize = if (compactLandscape) 15.sp else 19.sp,
                ),
                color = palette.onBackgroundVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(horizontal = HEADER_GUTTER)
                    .let { m ->
                        if (artistTargetId == null || onArtistClick == null) {
                            m
                        } else {
                            m.clip(RoundedCornerShape(6.dp))
                                .clickable { onArtistClick(artistTargetId, artistTargetName) }
                        }
                    },
            )
        }
        if (meta.isNotBlank() || showUpdating) {
            Spacer(Modifier.height(if (compactLandscape) 2.dp else 4.dp))
            Row(
                modifier = Modifier.padding(horizontal = HEADER_GUTTER),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            ) {
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.onBackgroundVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                AnimatedVisibility(
                    visible = showUpdating,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(220)),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            strokeWidth = 1.5.dp,
                            color = palette.accent,
                        )
                        Text(
                            text = stringResource(R.string.playlist_updating),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.onBackgroundVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showActions,
            enter = actionsEnter,
            exit = actionsExit,
        ) {
            val emptySaveableLibrary = if (songs.isEmpty()) page.library?.takeIf { onToggleLibrary != null } else null
            if (songs.isEmpty() && emptySaveableLibrary != null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(if (compactLandscape) 10.dp else 18.dp))
                    CircleIconButton(
                        icon = if (emptySaveableLibrary.saved) BitChordIcons.Check else BitChordIcons.Plus,
                        contentDescription = if (emptySaveableLibrary.saved) {
                            stringResource(R.string.remove_from_library)
                        } else {
                            stringResource(R.string.add_to_library)
                        },
                        onClick = { onToggleLibrary?.invoke() },
                        haptic = if (emptySaveableLibrary.saved) Haptic.ToggleOff else Haptic.ToggleOn,
                        size = actionButtonSize,
                    )
                }
            } else if (songs.isNotEmpty()) Column {
                // Only where YouTube said the release can be saved and the caller
                // is willing to take the write — see [onToggleLibrary].
                val library = page.library?.takeIf { onToggleLibrary != null }
                Spacer(Modifier.height(if (compactLandscape) 10.dp else 18.dp))
                Row(
                    modifier = Modifier
                        .widthIn(max = RELEASE_ACTIONS_MAX_WIDTH)
                        .fillMaxWidth()
                        .padding(horizontal = HEADER_GUTTER),
                    horizontalArrangement = Arrangement.spacedBy(RELEASE_ACTION_GAP),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (page.browseId.startsWith("local:") || (onToggleLibrary != null && page.library == null)) {
                        // Either already on this device (folder, download, local playlist) or a
                        // signed-in view that YouTube never offered to bookmark (own playlists,
                        // Liked Music, auto-playlists, Spotify/WebDAV/SMB): show Play and Shuffle
                        // cleanly side by side instead of a dead greyed-out plus button.
                        ActionPill(
                            icon = BitChordIcons.Play,
                            label = stringResource(R.string.play),
                            onClick = onPlay,
                            filled = true,
                            size = actionButtonSize,
                            modifier = Modifier.weight(1f),
                        )
                        ActionPill(
                            icon = BitChordIcons.Shuffle,
                            label = stringResource(R.string.shuffle),
                            onClick = onShuffle,
                            filled = false,
                            size = actionButtonSize,
                            modifier = Modifier.weight(1f),
                        )
                        // The song cache's copies, saved to Downloads in one go —
                        // from disk, so it works offline. See [LocalFolder.onDownload].
                        onDownloadAll?.let {
                            CircleIconButton(
                                icon = Icons.Rounded.Download,
                                contentDescription = stringResource(R.string.download_all),
                                onClick = it,
                                size = actionButtonSize,
                            )
                        }
                        return@Row
                    }
                    CircleIconButton(
                        icon = BitChordIcons.Shuffle,
                        contentDescription = stringResource(R.string.shuffle),
                        onClick = onShuffle,
                        haptic = Haptic.Resume,
                        size = actionButtonSize,
                    )
                    ActionPill(
                        icon = BitChordIcons.Play,
                        label = stringResource(R.string.play),
                        onClick = onPlay,
                        filled = true,
                        size = actionButtonSize,
                        modifier = Modifier.weight(1f),
                    )
                    if (library != null) {
                        CircleIconButton(
                            // A tick, not a filled-in plus: the pair reads as
                            // "not yet / done", which is what the state is.
                            icon = if (library.saved) BitChordIcons.Check else BitChordIcons.Plus,
                            contentDescription = if (library.saved) {
                                stringResource(R.string.remove_from_library)
                            } else {
                                stringResource(R.string.add_to_library)
                            },
                            onClick = { onToggleLibrary?.invoke() },
                            haptic = if (library.saved) Haptic.ToggleOff else Haptic.ToggleOn,
                            size = actionButtonSize,
                        )
                    } else {
                        // Shown but greyed out for a guest, rather than leaving a
                        // hole beside Play.
                        CircleIconButton(
                            icon = BitChordIcons.Plus,
                            contentDescription = stringResource(R.string.add_to_library),
                            onClick = {},
                            size = actionButtonSize,
                            enabled = false,
                        )
                    }
                }
            }
        }
    }
}


/** Apple's title logo wins; the signature is used only after Apple has answered with none. */
internal fun artistHeaderArtUrl(
    appleArt: AppleArtistArt?,
    signature: ArtistSignature?,
    appleChecked: Boolean,
): String? = appleArt?.logoUrl ?: signature?.imageUrl?.takeIf { appleChecked }

/**
 * An artist: their name across the foot of the photo [PageBackground] is
 * drawing behind this.
 *
 * The photograph itself is not here — it is pinned behind the list while this
 * scrolls over it. What this item holds in its place is a spacer of exactly
 * the picture's height, which is what keeps the two in step: the list
 * reserves the room, the background fills it.
 */
@Composable
private fun ArtistHeader(
    page: DetailPage,
    palette: ArtworkPalette,
    artHeight: Dp,
    appleArt: AppleArtistArt?,
    signature: ArtistSignature?,
    appleChecked: Boolean,
    fullBleed: Boolean = true,
    sleeveSize: Dp = 220.dp,
    heroUrl: String? = null,
    canvas: CanvasArtwork? = null,
) {
    val logoUrl = appleArt?.logoUrl
    val imageUrl = artistHeaderArtUrl(appleArt, signature, appleChecked)
    val isSignature = logoUrl == null && signature != null
    val tint = when {
        isSignature && !fullBleed -> ColorFilter.tint(palette.onBackground)
        isSignature && signature?.format == "svg" -> ColorFilter.tint(Color.White)
        else -> null
    }
    var logoShown by remember(imageUrl) { mutableStateOf(false) }

    val titlePlate: @Composable (Modifier) -> Unit = { plateModifier ->
        Box(plateModifier, contentAlignment = Alignment.BottomCenter) {
            if (imageUrl != null) {
                val context = LocalPlatformContext.current
                var attempt by remember(imageUrl) { mutableIntStateOf(0) }
                var failed by remember(imageUrl) { mutableStateOf(false) }
                val isSignatureSvg = logoUrl == null && signature?.format == "svg"
                val isSignatureScan = logoUrl == null && signature != null && !isSignatureSvg
                val aspect = (if (logoUrl != null) appleArt?.logoAspect else signature?.aspect)
                    ?.coerceIn(0.4f, 6f) ?: 1f
                val request = remember(imageUrl, attempt) {
                    ImageRequest.Builder(context).data(imageUrl).apply {
                        if (isSignatureSvg) {
                            size(SVG_DECODE_WIDTH, (SVG_DECODE_WIDTH / aspect).roundToInt())
                        } else if (isSignatureScan) {
                            size(1024, 512)
                        } else {
                            size(coil3.size.Size.ORIGINAL)
                        }
                        if (isSignatureScan) transformations(SignatureInkTransformation)
                    }.build()
                }
                LaunchedEffect(failed) {
                    if (failed && attempt < LOGO_RETRIES) {
                        delay(LOGO_RETRY_DELAY_MS)
                        failed = false
                        attempt++
                    }
                }
                val isSignature = logoUrl == null && signature != null
                val sizeFactor = if (isSignature) SIGNATURE_SCALE else 1f
                val maxLogoHeight = (if (fullBleed) artHeight else sleeveSize) * ARTIST_LOGO_MAX_HEIGHT * sizeFactor
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AsyncImage(
                        model = request,
                        contentDescription = page.title,
                        contentScale = ContentScale.Fit,
                        colorFilter = tint,
                        onState = { state ->
                            when (state) {
                                is AsyncImagePainter.State.Success -> logoShown = true
                                is AsyncImagePainter.State.Error -> {
                                    val cause = (state as? AsyncImagePainter.State.Error)
                                        ?.result?.throwable?.let { "${it.javaClass.simpleName}: ${it.message}" }
                                    Log.d("ArtistHeader", "image load failed: $imageUrl attempt $attempt cause=$cause")
                                    failed = true
                                }
                                else -> Unit
                            }
                        },
                        modifier = Modifier
                            .padding(top = if (fullBleed) 14.dp else 4.dp, bottom = if (isSignature) 6.dp else 14.dp)
                            .layout { measurable, constraints ->
                                val widest = constraints.maxWidth * ARTIST_LOGO_WIDTH * sizeFactor
                                val height = minOf(widest / aspect, maxLogoHeight.toPx()).roundToInt()
                                val width = (height * aspect).roundToInt()
                                val placeable = measurable.measure(Constraints.fixed(width, height))
                                layout(width, height) { placeable.place(0, 0) }
                            },
                    )
                    if (isSignature && logoShown) {
                        SignedByCaption(
                            name = page.title,
                            palette = palette,
                            modifier = Modifier.padding(horizontal = HEADER_GUTTER).padding(bottom = 14.dp),
                        )
                    }
                }
            }
            if (!logoShown) Text(
                text = page.title,
                style = if (fullBleed) MaterialTheme.typography.displayLarge else MaterialTheme.typography.headlineMedium,
                color = palette.onBackground,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(
                    start = HEADER_GUTTER,
                    end = HEADER_GUTTER,
                    top = if (fullBleed) 14.dp else 0.dp,
                    bottom = 7.dp,
                ),
            )
        }
    }

    if (!fullBleed) {
        val sleeveMaxPx = with(LocalDensity.current) {
            sleeveSize.roundToPx().coerceIn(HEADER_ART_PX, 1600)
        }
        val framedArt = rememberHighResArtRequest(heroUrl ?: page.thumbnailUrl, maxPx = sleeveMaxPx)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topBarContentPadding(), bottom = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .size(sleeveSize)
                    .shadow(SLEEVE_SHADOW, SLEEVE_SHAPE)
                    .background(palette.elevated)
                    .thumbnailBorder(SLEEVE_SHAPE),
            ) {
                CoverPlaceholder(
                    icon = page.placeholderIcon(),
                    base = palette.elevated,
                    tint = palette.onBackgroundVariant,
                    modifier = Modifier.fillMaxSize(),
                )
                if (framedArt != null) {
                    AsyncImage(
                        model = framedArt,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                canvas?.let { clip ->
                    CanvasArtworkPlayer(
                        canvas = clip,
                        isPlaying = true,
                        modifier = Modifier.matchParentSize(),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            titlePlate(Modifier.fillMaxWidth())
        }
        return
    }

    Box(Modifier.fillMaxWidth()) {
        Spacer(Modifier.fillMaxWidth().height(artHeight + HEADER_DROP - ARTIST_HEADER_LIFT))
        titlePlate(Modifier.fillMaxWidth().align(Alignment.BottomCenter))
    }
}

internal class DetailPaletteState(
    val palette: ArtworkPalette,
    val useMesh: Boolean,
)

@Composable
internal fun rememberDetailPalette(
    imageUrl: String?,
    keyColors: com.music.bitchord.ui.theme.ArtworkKeyColors?,
    canUseMesh: Boolean,
): DetailPaletteState {
    val meshEnabled by AppSettings.detailMeshBackground.collectAsStateWithLifecycle()
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val negativeRev by com.music.bitchord.data.LocalArtwork.negativeCacheRevision.collectAsStateWithLifecycle()
    val effectiveUrl = remember(meshEnabled, imageUrl, negativeRev) {
        if (meshEnabled) imageUrl.takeIfKnownArtwork() else null
    }
    val useMesh = canUseMesh && meshEnabled && !reduceDynamicBlur && effectiveUrl != null
    val darkScheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val palette = rememberArtworkPalette(
        imageUrl = effectiveUrl,
        dark = darkScheme || useMesh,
        keyColors = if (meshEnabled) keyColors else null,
    )
    return DetailPaletteState(palette = palette, useMesh = useMesh)
}

@Composable
internal fun DetailMeshBackdrop(
    imageUrl: String?,
    fallback: Color,
    modifier: Modifier = Modifier,
) {
    val mesh = com.music.bitchord.ui.player.rememberArtworkMesh(
        imageUrl = imageUrl,
        artPx = HEADER_ART_PX,
    )
    Box(modifier) {
        com.music.bitchord.ui.player.ArtworkMeshBackdrop(
            mesh = mesh,
            fallback = fallback,
            modifier = Modifier.matchParentSize(),
        )
        // Keeps white text/icons above WCAG contrast even on pure-white dominant covers
        // (ArtworkMeshBackdrop already caps mesh cells at MESH_CEILING = 0.46).
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0.00f to Color.Black.copy(alpha = 0.18f),
                        0.45f to Color.Black.copy(alpha = 0.24f),
                        1.00f to Color.Black.copy(alpha = 0.36f),
                    ),
                ),
        )
    }
}

/**
 * Everything on an artist page that is colour rather than words: the photo,
 * with its foot dissolved into the solid [ArtworkPalette.wash] the page is
 * painted in. A release page has no such layer — its sleeve is framed.
 *
 * A layer of its own so the list can be scrolled over it rather than carry it.
 * It follows the scroll instead of being scrolled: the list owns the gesture
 * and reserves the room, and the picture is offset to follow whatever the list
 * did with item zero. Read in a placement block, so a scroll moves it without
 * recomposing anything.
 *
 * The join used to be hidden by a live blur laid across it, re-run on every
 * frame of every scroll. A blurred copy of the sleeve does the same job here
 * drawn once: nothing about it changes as the page moves, so it is rasterised
 * on the first frame and only composited after that.
 */
@Composable
internal fun PageBackground(
    page: DetailPage,
    palette: ArtworkPalette,
    canvas: CanvasArtwork?,
    artHeight: Dp,
    listState: LazyListState,
    heroUrl: String? = null,
    overMesh: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    // Not under a canvas: a still blurred over the foot of a moving clip would
    // freeze the bottom of the video into the wrong picture.
    val softenFoot = !overMesh && canvas == null && !reduceDynamicBlur &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val heroMaxPx = with(LocalDensity.current) {
        maxOf(LocalConfiguration.current.screenWidthDp.dp.roundToPx(), artHeight.roundToPx())
            .coerceIn(HEADER_ART_PX, 1600)
    }
    val art = rememberHighResArtRequest(heroUrl ?: page.thumbnailUrl, maxPx = heroMaxPx)

    Box(modifier.clipToBounds()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(artHeight)
                .offset { IntOffset(0, listState.headerTop(artHeight.toPx()).roundToInt()) },
        ) {
            var canvasCover by remember(canvas) { mutableStateOf(0f) }
            AsyncImage(
                model = art,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize()
                    .then(
                        if (overMesh) {
                            Modifier
                                .graphicsLayer {
                                    compositingStrategy = CompositingStrategy.Offscreen
                                    // Hand off to the motion clip so its bottom fade
                                    // reveals the mesh, not the still photo underneath.
                                    alpha = 1f - canvasCover
                                }
                                .drawWithContent {
                                    drawContent()
                                    drawRect(
                                        Brush.verticalGradient(
                                            0.00f to Color.Black,
                                            0.48f to Color.Black,
                                            0.74f to Color.Black.copy(alpha = 0.55f),
                                            0.90f to Color.Black.copy(alpha = 0.14f),
                                            1.00f to Color.Transparent,
                                        ),
                                        blendMode = BlendMode.DstIn,
                                    )
                                }
                        } else {
                            Modifier
                                .graphicsLayer { alpha = 1f - canvasCover }
                                .background(palette.elevated)
                        },
                    ),
            )

            // Above the still art but below the scrim, so the scrim that
            // settles the header into the page still sits over it. Always
            // running: unlike the player's sleeve there is no transport here
            // to follow, and the page is only up while it's being read.
            canvas?.let { clip ->
                CanvasArtworkPlayer(
                    canvas = clip,
                    isPlaying = true,
                    bottomFade = if (overMesh) 0.52f else 0f,
                    onCoverChanged = { canvasCover = it },
                    modifier = Modifier.matchParentSize(),
                )
            }

            // The same sleeve, blurred and faded in over the lower half, so the
            // picture loses its detail before it loses its colour — a merge
            // rather than a fade to a flat tint. The same request as the sharp
            // copy, so it is a memory-cache hit and lands on the same frame.
            if (softenFoot) {
                AsyncImage(
                    model = art,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .matchParentSize()
                        // Offscreen so the mask cuts the blurred result rather
                        // than each draw beneath it.
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawRect(SOFT_FOOT_MASK, blendMode = BlendMode.DstIn)
                        }
                        // Rectangle keeps the edges clamped to the picture's own
                        // colour rather than fading to transparent at the foot.
                        .blur(SOFT_FOOT_BLUR, BlurredEdgeTreatment.Rectangle),
                )
            }

            if (!overMesh) {
                // Ends on the page colour at full strength, so there is no edge
                // left where the artwork stops. Eased rather than run straight: a
                // gradient that changes slope at a stop shows a line at that stop,
                // however close the colours either side of it are.
                Box(
                    Modifier
                        .matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                0.45f to Color.Transparent,
                                0.65f to palette.wash.copy(alpha = 0.30f),
                                0.82f to palette.wash.copy(alpha = 0.72f),
                                0.94f to palette.wash.copy(alpha = 0.95f),
                                1.00f to palette.wash,
                            ),
                        ),
                )
            }
        }
    }
}

/**
 * Where the top of the artwork currently is.
 *
 * The list is the one being scrolled; the background only has to agree with it.
 * While the header is item zero and on screen, how far it has been scrolled off
 * the top is exactly the offset the picture behind it needs. Once it isn't,
 * there is nothing to agree with, and the picture parks two artwork-heights up
 * — far enough that no part of it comes back down.
 */
private fun LazyListState.headerTop(artHeightPx: Float): Float =
    if (firstVisibleItemIndex == 0) -firstVisibleItemScrollOffset.toFloat() else -artHeightPx * 2f

/** Where the blurred copy starts to show and where it has fully taken over. */
private val SOFT_FOOT_MASK = Brush.verticalGradient(
    0.55f to Color.Transparent,
    0.85f to Color.Black,
)

/**
 * Wide enough that no shapes survive where the blurred copy is at full
 * strength — a blur that leaves them reads as a blurred photograph, and a
 * blurred photograph next to a flat colour is still two surfaces.
 */
private val SOFT_FOOT_BLUR = 48.dp

/**
 * Shuffle • Play • Star — the artist page's action row, as Apple Music lays
 * it out: a large Play circle with a small glass circle either side.
 *
 * The star is the page's existing subscribe toggle. Where the page offers none
 * (a guest) it stays, greyed out and untappable, so Play keeps the middle.
 */
@Composable
internal fun ActionRow(
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    bottomSpace: Dp = 22.dp,
    /** The artist header's subscribe state, or null where it isn't offered. */
    subscription: SubscriptionState? = null,
    onToggleSubscription: (() -> Unit)? = null,
    /** Apple's fill for the Play circle; null leaves it white. */
    playColor: Color? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = HEADER_GUTTER),
        horizontalArrangement = Arrangement.spacedBy(ARTIST_ACTION_GAP, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIconButton(
            icon = BitChordIcons.Shuffle,
            contentDescription = stringResource(R.string.shuffle),
            onClick = onShuffle,
            haptic = Haptic.Resume,
            size = ARTIST_SIDE_BUTTON,
        )

        PlayCircle(
            onClick = onPlay,
            size = ARTIST_PLAY_BUTTON,
            iconScale = ARTIST_PLAY_ICON_SCALE,
            containerColor = playColor ?: Color.White,
        )

        if (subscription != null) {
            CircleIconButton(
                icon = if (subscription.subscribed) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                contentDescription = stringResource(
                    if (subscription.subscribed) R.string.unsubscribe else R.string.subscribe,
                ),
                onClick = { onToggleSubscription?.invoke() },
                haptic = if (subscription.subscribed) Haptic.ToggleOff else Haptic.ToggleOn,
                size = ARTIST_SIDE_BUTTON,
            )
        } else {
            CircleIconButton(
                icon = Icons.Rounded.StarBorder,
                contentDescription = stringResource(R.string.subscribe),
                onClick = {},
                size = ARTIST_SIDE_BUTTON,
                enabled = false,
            )
        }
    }
    Spacer(Modifier.height(bottomSpace))
}

/**
 * A labelled pill in the release page's action row. [filled] is Play: white
 * with black content, so the primary action survives every palette, filling
 * whatever width the row leaves it. Otherwise it wears the light veil and glass
 * rim of the circles beside it — Shuffle, on a page with no Add to sit opposite.
 */
@Composable
private fun ActionPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    filled: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 50.dp,
    horizontalPadding: Dp = 24.dp,
) {
    // Resume rather than a flat tap: both start a queue, and the rising pair
    // says so.
    val haptics = rememberHaptics()
    val content = if (filled) Color.Black else androidx.compose.material3.LocalContentColor.current
    Row(
        modifier = modifier
            .height(size)
            .clip(CircleShape)
            .then(
                if (filled) {
                    Modifier.background(Color.White)
                } else {
                    Modifier
                        .background(Color.White.copy(alpha = LIGHT_FILL_ALPHA), CircleShape)
                        .liquidGlassRim(CircleShape)
                        .border(1.dp, Color.White.copy(alpha = TOP_RELEASE_EDGE_ALPHA), CircleShape)
                },
            )
            .clickable {
                haptics.play(Haptic.Resume)
                onClick()
            }
            .padding(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = content,
            maxLines = 1,
        )
    }
}

/**
 * The artist page's Play: a filled circle with the triangle punched out of it,
 * so the page shows through, as Apple's does.
 */
@Composable
private fun PlayCircle(
    onClick: () -> Unit,
    size: Dp,
    iconScale: Float,
    containerColor: Color,
) {
    val haptics = rememberHaptics()
    val description = stringResource(R.string.play)
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .clickable {
                haptics.play(Haptic.Resume)
                onClick()
            }
            // Offscreen so the clear below cuts the circle drawn under it,
            // not whatever the page has behind.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawCircle(containerColor)
                val box = this.size.minDimension * iconScale
                val unit = box / 24f
                val origin = Offset((this.size.width - box) / 2f, (this.size.height - box) / 2f)
                val triangle = androidx.compose.ui.graphics.Path().apply {
                    moveTo(origin.x + 6.8f * unit, origin.y + 4.8f * unit)
                    lineTo(origin.x + 19.2f * unit, origin.y + 12f * unit)
                    lineTo(origin.x + 6.8f * unit, origin.y + 19.2f * unit)
                    close()
                }
                drawPath(triangle, Color.Black, blendMode = BlendMode.Clear)
                // The same round-joined pen the icon is drawn with.
                drawPath(
                    triangle,
                    Color.Black,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = 2f * unit,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                        join = androidx.compose.ui.graphics.StrokeJoin.Round,
                    ),
                    blendMode = BlendMode.Clear,
                )
            }
            .semantics { contentDescription = description },
    )
}

/**
 * Small circular icon-only button — Shuffle and its partner either side of
 * Play, on both the release and the artist page. A light veil with a hairline
 * edge, Apple's look for these, rather than the dark glass.
 */
@Composable
private fun CircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    haptic: Haptic = Haptic.Tap,
    size: Dp = 50.dp,
    /**
     * False greys the button out and stops it taking taps, for an action the
     * page offers but this user can't take — a guest's Add or Subscribe.
     * Dimmed rather than dropped, so the row keeps its shape.
     */
    enabled: Boolean = true,
) {
    val haptics = rememberHaptics()
    Box(
        modifier = Modifier
            .size(size)
            .alpha(if (enabled) 1f else DISABLED_ACTION_ALPHA)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = LIGHT_FILL_ALPHA), CircleShape)
            // The glass rim the floating bars wear, with Liquid Glass on. Rim
            // only: over the page's flat tint a blurred fill would look the same.
            .liquidGlassRim(CircleShape)
            .border(1.dp, Color.White.copy(alpha = TOP_RELEASE_EDGE_ALPHA), CircleShape)
            .clickable(enabled = enabled) {
                haptics.play(haptic)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = androidx.compose.material3.LocalContentColor.current,
            modifier = Modifier.size(size * 0.44f),
        )
    }
}

/** "1.2M subscribers" and "3.4M monthly listeners", off the artist header. */
@Composable
internal fun ArtistStatsRow(
    subscriberCountText: String?,
    monthlyListenerCount: String?,
    palette: ArtworkPalette,
) {
    // Stacked and left-aligned with the text under it, since this now sits in
    // the About section rather than across the header.
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ARTIST_CONTENT_GUTTER, end = ARTIST_CONTENT_GUTTER, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        // YouTube's own count text already reads "1.2M subscribers" in full,
        // so only the number is kept and the label re-said in the app's own
        // words — the one way to fit both stats on one line on a narrow
        // screen without either wrapping into two.
        subscriberCountText?.let {
            StatChip(
                icon = Icons.Rounded.Person,
                text = stringResource(R.string.subscribers, it.substringBefore(' ')),
                palette = palette,
            )
        }
        monthlyListenerCount?.let {
            StatChip(
                icon = Icons.Rounded.GraphicEq,
                text = stringResource(R.string.monthly_listeners, it.substringBefore(' ')),
                palette = palette,
            )
        }
    }
}

@Composable
private fun StatChip(icon: ImageVector, text: String, palette: ArtworkPalette) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .lightweightLiquidGlass(
                shape = CircleShape,
                fallbackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.onBackgroundVariant,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = palette.onBackgroundVariant,
        )
    }
}

/**
 * YouTube's own editorial note for a release or an artist, collapsed to a
 * few lines with a tap to read the rest — the same "About" block Apple
 * Music and YouTube Music itself show under the header.
 *
 * Whether there's anything to expand is only knowable once the text has
 * been laid out at the collapsed line count, so the "More" toggle is held
 * back until that measurement says the clipped text actually lost
 * something — otherwise a two-line bio would show a toggle with nothing
 * behind it to reveal.
 */
/** "Signed by **Name**" — the artist's name in bold, whatever order the language puts it in. */
@Composable
private fun SignedByCaption(
    name: String,
    palette: ArtworkPalette,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Center,
) {
    val signed = stringResource(R.string.signed_by, name)
    val nameAt = signed.indexOf(name)
    Text(
        text = buildAnnotatedString {
            append(signed)
            if (nameAt >= 0) {
                addStyle(SpanStyle(fontWeight = FontWeight.Bold), nameAt, nameAt + name.length)
            }
        },
        style = MaterialTheme.typography.bodyMedium,
        color = palette.onBackground.copy(alpha = 0.8f),
        textAlign = textAlign,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/**
 * The handwritten signature with its signed-by line, closing the About section of an artist whose
 * header already carries Apple's title logo.
 */
@Composable
internal fun AboutSignature(
    signature: ArtistSignature,
    name: String,
    palette: ArtworkPalette,
    horizontalPadding: Dp,
) {
    val context = LocalPlatformContext.current
    val isSvg = signature.format == "svg"
    val aspect = signature.aspect.coerceIn(0.4f, 6f)
    val request = remember(signature.imageUrl) {
        ImageRequest.Builder(context).data(signature.imageUrl).apply {
            if (isSvg) {
                size(SVG_DECODE_WIDTH, (SVG_DECODE_WIDTH / aspect).roundToInt())
            } else {
                size(1024, 512)
                transformations(SignatureInkTransformation)
            }
        }.build()
    }
    var loaded by remember(signature.imageUrl) { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding),
        horizontalAlignment = Alignment.Start,
    ) {
        AsyncImage(
            model = request,
            contentDescription = name,
            contentScale = ContentScale.Fit,
            colorFilter = if (isSvg) ColorFilter.tint(Color.White) else null,
            onState = { if (it is AsyncImagePainter.State.Success) loaded = true },
            modifier = Modifier
                .padding(top = 20.dp, bottom = 6.dp)
                .height(ABOUT_LOGO_HEIGHT)
                .aspectRatio(aspect),
        )
        if (loaded) SignedByCaption(name = name, palette = palette, textAlign = TextAlign.Start)
    }
}

@Composable
internal fun AboutSection(
    title: String,
    text: String?,
    palette: ArtworkPalette,
    horizontalPadding: Dp = ABOUT_GUTTER,
    /** Drawn under the text. */
    stats: (@Composable () -> Unit)? = null,
    /** Drawn last, under the stats. */
    footer: (@Composable () -> Unit)? = null,
) {
    var expanded by remember(text) { mutableStateOf(false) }
    var clipped by remember(text) { mutableStateOf(false) }
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = palette.onBackground,
            modifier = Modifier.padding(
                start = horizontalPadding,
                end = horizontalPadding,
                top = 2.dp,
                bottom = 6.dp,
            ),
        )
        if (text != null) Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = palette.onBackgroundVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { result -> if (!expanded) clipped = result.hasVisualOverflow },
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize()
                .padding(horizontal = horizontalPadding)
                .let { m -> if (clipped || expanded) m.clickable { expanded = !expanded } else m },
        )
        if (clipped || expanded) {
            Text(
                text = stringResource(if (expanded) R.string.less else R.string.more),
                style = MaterialTheme.typography.labelLarge,
                color = palette.accent,
                modifier = Modifier
                    .padding(horizontal = horizontalPadding, vertical = 4.dp)
                    .clickable { expanded = !expanded },
            )
        }
        if (stats != null) {
            Spacer(Modifier.height(if (text != null) 12.dp else 4.dp))
            stats()
        }
        footer?.invoke()
    }
}

