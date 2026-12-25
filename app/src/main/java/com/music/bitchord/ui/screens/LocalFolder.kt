package com.music.bitchord.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.LocalLibraryIndex
import com.music.bitchord.ui.components.GLASS_EDGE_COLOR
import com.music.bitchord.ui.components.GLASS_EDGE_WIDTH
import com.music.bitchord.ui.components.LocalLiquidGlassEnabled
import com.music.bitchord.ui.components.glassIndicatorColor
import com.music.bitchord.ui.components.isGlassSupported
import com.music.bitchord.ui.components.liquidGlassRim
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.music.bitchord.data.LocalArtwork
import com.music.bitchord.ui.graphics.rememberCompactArtworkRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import com.music.bitchord.R
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.music.bitchord.data.LocalAlphabet
import com.music.bitchord.data.LocalGroup
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.LocalStorageVolumes
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.sortedLocalGroups
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.CARD_ART_PX
import com.music.bitchord.data.model.ROW_ART_PX
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.data.model.playingRowMatcher
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.LibraryViewType
import com.music.bitchord.data.settings.LocalMusicSort
import com.music.bitchord.download.DownloadState
import com.music.bitchord.download.DownloadedCollection
import com.music.bitchord.download.Downloads
import com.music.bitchord.ui.components.CoverPlaceholder
import com.music.bitchord.ui.components.ExplicitSongTitle
import com.music.bitchord.ui.components.GLASS_EDGE_WIDTH
import com.music.bitchord.ui.components.LIBRARY_GRID_SPACING
import com.music.bitchord.ui.components.MessageState
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.components.ROW_DIVIDER_INSET
import com.music.bitchord.ui.components.SearchPlayingBars
import com.music.bitchord.ui.components.SongRow
import com.music.bitchord.ui.components.lightweightLiquidGlass
import com.music.bitchord.ui.components.liquidGlassRim
import com.music.bitchord.ui.components.longPressMenuClickable
import com.music.bitchord.ui.components.menuAnchor
import com.music.bitchord.ui.components.rememberRemoteArtworkUrl
import com.music.bitchord.ui.components.thumbnailBorder
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.theme.ArtworkPalette

/**
 * What a device folder — Downloads, Local Music, the song cache, a file
 * server — adds to the release page it is drawn on. See `folder` on
 * [DetailScreen].
 *
 * A folder *is* a release page now: a cover (the placeholder, since a folder
 * has none), its name, Play and Shuffle, then its tracks — the same page an
 * album or playlist off YouTube gets, so the two can't drift apart. What a
 * folder has that an album hasn't is a choice of how to look at its tracks,
 * Songs, Artists or Albums, on a segmented control under the header. An album
 * or artist tapped there opens as a release page of its own (see
 * [LocalGroups]), which is what makes a Local Music album look like the album
 * it is.
 */
class LocalFolder(
    /**
     * Held by the caller beside the page's scroll position, not remembered by
     * the page: an album opened from the folder replaces the folder's page
     * until Back, and the tab it was opened from has to still be showing then.
     */
    val state: LocalFolderState,
    /** The running order, from the top bar's sort menu. */
    val sort: LocalMusicSort,
    val viewType: LibraryViewType,
    /** Downloads only: the releases those files were asked for as — see [LocalGroups.albumsOf]. */
    val collections: List<DownloadedCollection> = emptyList(),
    /**
     * Downloads only: holding a song or an album selects it, for [onDelete] and
     * [onUpload] to act on, and the row's ⋮ carries the actions sheet instead.
     */
    val selectable: Boolean = false,
    val onOpenGroup: (LocalGroup) -> Unit,
    /** Opens a Walkman Hub category (`local:cat:<TAB>`) from the Local Music Hub (`local:all`). */
    val onOpenCategory: ((LocalFolderTab, String) -> Unit)? = null,
    /** An album or artist held — its menu, with the rows it covers in hand. */
    val onGroupLongPress: (LocalGroup) -> Unit,
    val onDelete: ((List<Song>) -> Unit)? = null,
    /** Copies the selection to WebDAV; null (no server configured) hides the action. */
    val onUpload: ((List<Song>) -> Unit)? = null,
    /**
     * Cached songs only: saves tracks to Downloads straight from the song
     * cache. Set, it puts a download button on every row, Download all in the
     * header, and Download on the selection.
     */
    val onDownload: ((List<Song>) -> Unit)? = null,
    /** Cached songs only: takes the selection out of the song cache. */
    val onRemoveFromCache: ((List<Song>) -> Unit)? = null,
    /** Which ways of looking at the tracks this folder offers, in order. */
    val tabs: List<LocalFolderTab> = LocalFolderTab.BASIC,
    /**
     * Local Music only: the offline player's own playlists, Liked first, as
     * the Playlists tab lists them — see [com.music.bitchord.data.OfflinePlaylists].
     */
    val playlists: List<LocalGroup> = emptyList(),
    /** Puts "New playlist" at the head of the Playlists tab. */
    val onCreatePlaylist: (() -> Unit)? = null,
    /** Puts "Import playlist" (.m3u/.m3u8/.pls/.xspf/.wpl/.cue) beneath "New playlist". */
    val onImportPlaylist: (() -> Unit)? = null,
    val onRefreshIndex: (() -> Unit)? = null,
    val isNotConfigured: Boolean = false,
    val onSearchAllFolders: (() -> Unit)? = null,
    val onSearchSpecificFolders: (() -> Unit)? = null,
    val onCancelScan: (() -> Unit)? = null,
    val onManageFolders: (() -> Unit)? = null,
    val onPlayNext: ((List<Song>) -> Unit)? = null,
    val onAddToQueue: ((List<Song>) -> Unit)? = null,
    val onAddToPlaylist: ((List<Song>) -> Unit)? = null,
    val onFavoriteSelected: ((List<Song>) -> Unit)? = null,
    val onShuffleSelected: ((List<Song>) -> Unit)? = null,
    val onShareSelected: ((List<Song>) -> Unit)? = null,
    val onRemoveFromLibrary: ((List<Song>) -> Unit)? = null,
    val onDeleteFromDevice: ((List<Song>) -> Unit)? = null,
)

enum class LocalFolderTab {
    SONGS,
    HI_RES,
    ALBUMS,
    ARTISTS,
    ALBUM_ARTISTS,
    GENRES,
    YEARS,
    RECENTLY_ADDED,
    RECENTLY_PLAYED,
    MOST_PLAYED,

    /** Playlists made on this device, of files on this device. */
    PLAYLISTS,

    /** The device's own directories, as a file manager shows them. */
    FOLDERS,
    ;

    val isTrackList: Boolean
        get() = this == SONGS || this == HI_RES || this == RECENTLY_ADDED ||
            this == RECENTLY_PLAYED || this == MOST_PLAYED

    val sortOptions: List<LocalMusicSort>
        get() = when (this) {
            SONGS, HI_RES -> listOf(
                LocalMusicSort.TITLE_ASC,
                LocalMusicSort.TITLE_DESC,
                LocalMusicSort.ARTIST_ASC,
                LocalMusicSort.ARTIST_DESC,
                LocalMusicSort.ALBUM_ASC,
                LocalMusicSort.ALBUM_DESC,
                LocalMusicSort.GENRE_ASC,
                LocalMusicSort.GENRE_DESC,
                LocalMusicSort.YEAR_DESC,
                LocalMusicSort.YEAR_ASC,
                LocalMusicSort.DATE_ADDED,
                LocalMusicSort.DATE_ADDED_OLDEST,
                LocalMusicSort.DATE_MODIFIED,
                LocalMusicSort.DATE_MODIFIED_OLDEST,
                LocalMusicSort.DURATION_DESC,
                LocalMusicSort.DURATION_ASC,
                LocalMusicSort.FILENAME_ASC,
                LocalMusicSort.FILENAME_DESC,
                LocalMusicSort.FOLDER_PATH_ASC,
                LocalMusicSort.FOLDER_PATH_DESC,
                LocalMusicSort.FILE_SIZE_DESC,
                LocalMusicSort.FILE_SIZE_ASC,
                LocalMusicSort.SAMPLE_RATE_DESC,
                LocalMusicSort.SAMPLE_RATE_ASC,
                LocalMusicSort.TRACK_NUMBER_ASC,
                LocalMusicSort.TRACK_NUMBER_DESC,
            )
            ALBUMS -> listOf(
                LocalMusicSort.TITLE_ASC,
                LocalMusicSort.TITLE_DESC,
                LocalMusicSort.ARTIST_ASC,
                LocalMusicSort.ARTIST_DESC,
                LocalMusicSort.GENRE_ASC,
                LocalMusicSort.GENRE_DESC,
                LocalMusicSort.YEAR_DESC,
                LocalMusicSort.YEAR_ASC,
                LocalMusicSort.DATE_ADDED,
                LocalMusicSort.DATE_ADDED_OLDEST,
                LocalMusicSort.DATE_MODIFIED,
                LocalMusicSort.DATE_MODIFIED_OLDEST,
                LocalMusicSort.DURATION_DESC,
                LocalMusicSort.DURATION_ASC,
                LocalMusicSort.FILE_SIZE_DESC,
                LocalMusicSort.FILE_SIZE_ASC,
                LocalMusicSort.SAMPLE_RATE_DESC,
                LocalMusicSort.SAMPLE_RATE_ASC,
                LocalMusicSort.TRACK_COUNT_DESC,
                LocalMusicSort.TRACK_COUNT_ASC,
            )
            ARTISTS, ALBUM_ARTISTS -> listOf(
                LocalMusicSort.TITLE_ASC,
                LocalMusicSort.TITLE_DESC,
                LocalMusicSort.GENRE_ASC,
                LocalMusicSort.GENRE_DESC,
                LocalMusicSort.YEAR_DESC,
                LocalMusicSort.YEAR_ASC,
                LocalMusicSort.DATE_ADDED,
                LocalMusicSort.DATE_ADDED_OLDEST,
                LocalMusicSort.DATE_MODIFIED,
                LocalMusicSort.DATE_MODIFIED_OLDEST,
                LocalMusicSort.DURATION_DESC,
                LocalMusicSort.DURATION_ASC,
                LocalMusicSort.FILE_SIZE_DESC,
                LocalMusicSort.FILE_SIZE_ASC,
                LocalMusicSort.SAMPLE_RATE_DESC,
                LocalMusicSort.SAMPLE_RATE_ASC,
                LocalMusicSort.TRACK_COUNT_DESC,
                LocalMusicSort.TRACK_COUNT_ASC,
            )
            GENRES -> listOf(
                LocalMusicSort.TITLE_ASC,
                LocalMusicSort.TITLE_DESC,
                LocalMusicSort.YEAR_DESC,
                LocalMusicSort.YEAR_ASC,
                LocalMusicSort.DATE_ADDED,
                LocalMusicSort.DATE_ADDED_OLDEST,
                LocalMusicSort.DATE_MODIFIED,
                LocalMusicSort.DATE_MODIFIED_OLDEST,
                LocalMusicSort.DURATION_DESC,
                LocalMusicSort.DURATION_ASC,
                LocalMusicSort.FILE_SIZE_DESC,
                LocalMusicSort.FILE_SIZE_ASC,
                LocalMusicSort.SAMPLE_RATE_DESC,
                LocalMusicSort.SAMPLE_RATE_ASC,
                LocalMusicSort.TRACK_COUNT_DESC,
                LocalMusicSort.TRACK_COUNT_ASC,
            )
            FOLDERS -> listOf(
                LocalMusicSort.TITLE_ASC,
                LocalMusicSort.TITLE_DESC,
                LocalMusicSort.DATE_ADDED,
                LocalMusicSort.DATE_ADDED_OLDEST,
                LocalMusicSort.DATE_MODIFIED,
                LocalMusicSort.DATE_MODIFIED_OLDEST,
                LocalMusicSort.DURATION_DESC,
                LocalMusicSort.DURATION_ASC,
                LocalMusicSort.FILE_SIZE_DESC,
                LocalMusicSort.FILE_SIZE_ASC,
                LocalMusicSort.SAMPLE_RATE_DESC,
                LocalMusicSort.SAMPLE_RATE_ASC,
                LocalMusicSort.TRACK_COUNT_DESC,
                LocalMusicSort.TRACK_COUNT_ASC,
            )
            YEARS -> listOf(
                LocalMusicSort.YEAR_DESC,
                LocalMusicSort.YEAR_ASC,
                LocalMusicSort.DATE_ADDED,
                LocalMusicSort.DATE_ADDED_OLDEST,
                LocalMusicSort.DATE_MODIFIED,
                LocalMusicSort.DATE_MODIFIED_OLDEST,
                LocalMusicSort.DURATION_DESC,
                LocalMusicSort.DURATION_ASC,
                LocalMusicSort.FILE_SIZE_DESC,
                LocalMusicSort.FILE_SIZE_ASC,
                LocalMusicSort.SAMPLE_RATE_DESC,
                LocalMusicSort.SAMPLE_RATE_ASC,
                LocalMusicSort.TRACK_COUNT_DESC,
                LocalMusicSort.TRACK_COUNT_ASC,
            )
            PLAYLISTS -> listOf(
                LocalMusicSort.TITLE_ASC,
                LocalMusicSort.TITLE_DESC,
                LocalMusicSort.DATE_ADDED,
                LocalMusicSort.DATE_ADDED_OLDEST,
                LocalMusicSort.DATE_MODIFIED,
                LocalMusicSort.DATE_MODIFIED_OLDEST,
                LocalMusicSort.DURATION_DESC,
                LocalMusicSort.DURATION_ASC,
                LocalMusicSort.FILE_SIZE_DESC,
                LocalMusicSort.FILE_SIZE_ASC,
                LocalMusicSort.TRACK_COUNT_DESC,
                LocalMusicSort.TRACK_COUNT_ASC,
            )
            RECENTLY_ADDED -> listOf(
                LocalMusicSort.DATE_ADDED,
                LocalMusicSort.DATE_ADDED_OLDEST,
                LocalMusicSort.TITLE_ASC,
                LocalMusicSort.TITLE_DESC,
                LocalMusicSort.ARTIST_ASC,
                LocalMusicSort.ARTIST_DESC,
                LocalMusicSort.ALBUM_ASC,
                LocalMusicSort.ALBUM_DESC,
                LocalMusicSort.GENRE_ASC,
                LocalMusicSort.GENRE_DESC,
                LocalMusicSort.YEAR_DESC,
                LocalMusicSort.YEAR_ASC,
                LocalMusicSort.DATE_MODIFIED,
                LocalMusicSort.DATE_MODIFIED_OLDEST,
                LocalMusicSort.DURATION_DESC,
                LocalMusicSort.DURATION_ASC,
                LocalMusicSort.FILENAME_ASC,
                LocalMusicSort.FILENAME_DESC,
                LocalMusicSort.FOLDER_PATH_ASC,
                LocalMusicSort.FOLDER_PATH_DESC,
                LocalMusicSort.FILE_SIZE_DESC,
                LocalMusicSort.FILE_SIZE_ASC,
                LocalMusicSort.SAMPLE_RATE_DESC,
                LocalMusicSort.SAMPLE_RATE_ASC,
                LocalMusicSort.TRACK_NUMBER_ASC,
                LocalMusicSort.TRACK_NUMBER_DESC,
            )
            RECENTLY_PLAYED, MOST_PLAYED -> emptyList()
        }

    fun categoryBrowseId(): String = "$CATEGORY_PREFIX$name"

    companion object {
        const val CATEGORY_PREFIX = "local:cat:"

        fun fromCategoryBrowseId(browseId: String?): LocalFolderTab? {
            if (browseId == null || !browseId.startsWith(CATEGORY_PREFIX)) return null
            val raw = browseId.removePrefix(CATEGORY_PREFIX)
            return entries.firstOrNull { it.name == raw }
        }

        /** Every folder's: the three readings any set of tracks has. */
        val BASIC = listOf(SONGS, ARTISTS, ALBUMS)

        /** Local Music's: the whole device, so its playlists and directories too. */
        val DEVICE = listOf(
            SONGS, HI_RES, ALBUMS, ARTISTS, ALBUM_ARTISTS,
            GENRES, YEARS, FOLDERS, PLAYLISTS,
            RECENTLY_ADDED, RECENTLY_PLAYED, MOST_PLAYED,
        )
    }
}

/**
 * A folder's own state while its page is on the stack: the tab showing, and
 * the Downloads multi-selection.
 *
 * Albums are selected by key as well as by their tracks: different albums can
 * share tracks, so inferring an album's selection from track ids made one held
 * playlist appear to select unrelated albums.
 */
@Stable
class LocalFolderState {
    var tab by mutableStateOf(LocalFolderTab.SONGS)
    var hiResOnly by mutableStateOf(false)
    var groupSorts by mutableStateOf<Map<LocalFolderTab, LocalMusicSort>>(emptyMap())
    var savedScrollByTab by mutableStateOf<Map<LocalFolderTab, Pair<Int, Int>>>(emptyMap())

    /** Whether the position kept from the last run has been tried: once per run, not on every return to the page. */
    var diskScrollApplied = false
    var viewTypes by mutableStateOf<Map<LocalFolderTab, LibraryViewType>>(emptyMap())

    /** One persisted choice per view; only the historical Songs sort uses the old setting. */
    fun sortFor(view: LocalFolderTab, legacySongsSort: LocalMusicSort = LocalMusicSort.TITLE_ASC): LocalMusicSort =
        groupSorts[view] ?: when (view) {
            LocalFolderTab.RECENTLY_ADDED -> LocalMusicSort.DATE_ADDED
            LocalFolderTab.YEARS -> LocalMusicSort.YEAR_DESC
            LocalFolderTab.SONGS -> legacySongsSort
            else -> LocalMusicSort.TITLE_ASC
        }

    var selectedIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var selectedGroups by mutableStateOf<Set<String>>(emptySet())
        private set
    val selecting: Boolean get() = selectedIds.isNotEmpty()

    fun select(song: Song) {
        selectedIds = selectedIds + song.videoId
    }

    fun toggle(song: Song) {
        selectedIds = if (song.videoId in selectedIds) selectedIds - song.videoId else selectedIds + song.videoId
    }

    fun select(group: LocalGroup) {
        selectedGroups = selectedGroups + group.browseId
        selectedIds = selectedIds + group.songs.map { it.videoId }
    }

    fun toggle(group: LocalGroup) {
        if (group.browseId in selectedGroups) {
            selectedGroups = selectedGroups - group.browseId
            selectedIds = selectedIds - group.songs.mapTo(HashSet()) { it.videoId }
        } else {
            select(group)
        }
    }

    fun selectAll(songs: List<Song>) {
        selectedIds = songs.mapTo(linkedSetOf()) { it.videoId }
    }

    /** Selects what was not selected and the other way round; nothing left selected ends selecting. */
    fun invert(songs: List<Song>) {
        selectedIds = songs.mapTo(linkedSetOf()) { it.videoId } - selectedIds
        selectedGroups = emptySet()
    }

    fun clear() {
        selectedIds = emptySet()
        selectedGroups = emptySet()
    }
}

/** Retain the visible result while preparing the newest pending index snapshot. */
@Composable
internal fun <Input, Row> rememberPreparedLocalRows(
    viewKey: Any,
    input: Input,
    initialRows: List<Row>?,
    prepare: (Input) -> List<Row>,
): List<Row>? {
    val latestInput by rememberUpdatedState(input)
    val latestPrepare by rememberUpdatedState(prepare)
    // Keep the currently rendered rows while a new sort or refreshed index is
    // prepared. Resetting this state with [viewKey] made large libraries flash
    // empty and made a sort tap look as if it had done nothing.
    var rows by remember { mutableStateOf(initialRows) }
    LaunchedEffect(viewKey) {
        if (initialRows != null) rows = initialRows
        snapshotFlow { latestInput }.conflate().collect { pending ->
            val prepareRows = latestPrepare
            rows = withContext(Dispatchers.Default) { prepareRows(pending) }
        }
    }
    // A newly selected order already in the in-memory cache must be visible
    // in this composition, rather than one frame after the effect starts.
    return initialRows ?: rows
}

/**
 * The Artists or Albums tab's entries, narrowed by [query]; empty on Songs,
 * which lists the page's own filtered tracks.
 *
 * Grouped off [songs] as listed rather than as sorted, so a grouping comes out
 * in the same order its page reads it back in (see [LocalGroups.songsOf]).
 */
/**
 * Computes Local Music tab groupings off the Main thread (`Dispatchers.Default`)
 * with an in-memory cache per `(songs, tab)` and background pre-warming of
 * Albums/Artists/Folders so switching tabs on 5,000+ tracks is instant (< 16 ms)
 * and never triggers an Android ANR.
 */
@Composable
fun rememberLocalFolderGroups(
    browseId: String,
    folder: LocalFolder,
    tab: LocalFolderTab,
    songs: List<Song>,
    query: String,
    scanActive: Boolean,
): Pair<List<LocalGroup>, Boolean> {
    val singlesTitle = if (LocalGroups.isArtist(browseId)) stringResource(R.string.local_singles_other) else null
    val hiResTag = if (folder.state.hiResOnly) "1" else "0"
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val externalFallback = stringResource(R.string.local_storage_external)
    val unknownGenreLabel = stringResource(R.string.local_unknown_genre)
    val unknownYearLabel = stringResource(R.string.local_unknown_year)
    val volumeLabels by produceState(
        initialValue = LocalStorageVolumes.peekExternalDisplayLabels(),
        key1 = context,
        key2 = locale,
    ) {
        value = withContext(Dispatchers.IO) { LocalStorageVolumes.externalDisplayLabels(context) }
        LocalStorageVolumes.volumeChanges(context).collect {
            value = withContext(Dispatchers.IO) { LocalStorageVolumes.externalDisplayLabels(context) }
        }
    }
    val groupRoot = if (LocalFolderTab.fromCategoryBrowseId(browseId) != null) {
        "local:all"
    } else {
        LocalGroups.folderOf(browseId) ?: browseId
    }
    fun cacheKey(
        targetTab: LocalFolderTab,
        source: Triple<List<Song>, List<DownloadedCollection>, List<LocalGroup>>,
    ): String =
        "$groupRoot|${targetTab.name}|$hiResTag|${System.identityHashCode(source.second)}|${System.identityHashCode(source.third)}|${singlesTitle.orEmpty()}|${locale.toLanguageTag()}|${volumeLabels.hashCode()}"

    val hiResOnly = folder.state.hiResOnly
    val input = Triple(songs, folder.collections, folder.playlists)
    fun computeRaw(targetTab: LocalFolderTab, source: Triple<List<Song>, List<DownloadedCollection>, List<LocalGroup>>): List<LocalGroup> {
        val (tracks, collections, playlists) = source
        return when (targetTab) {
            LocalFolderTab.SONGS, LocalFolderTab.HI_RES, LocalFolderTab.RECENTLY_ADDED,
            LocalFolderTab.RECENTLY_PLAYED, LocalFolderTab.MOST_PLAYED -> emptyList()
            LocalFolderTab.ALBUM_ARTISTS -> LocalGroups.artistsOf(groupRoot, tracks, albumArtists = true)
            LocalFolderTab.ARTISTS -> LocalGroups.artistsOf(groupRoot, tracks)
            LocalFolderTab.GENRES -> LocalGroups.genresOf(groupRoot, tracks, unknownGenreLabel)
            LocalFolderTab.YEARS -> LocalGroups.yearsOf(groupRoot, tracks, unknownYearLabel)
            LocalFolderTab.ALBUMS -> LocalGroups.albumsOf(
                groupRoot,
                tracks,
                collections,
                singlesTitle,
            )
            LocalFolderTab.PLAYLISTS -> {
                if (hiResOnly) {
                    playlists.mapNotNull { g ->
                        val hiResSongs = g.songs.filter { it.sourceHiRes }
                        if (hiResSongs.isEmpty()) null else g.copy(songs = hiResSongs)
                    }
                } else {
                    playlists
                }
            }
            LocalFolderTab.FOLDERS -> LocalGroups.folderRootsOf(groupRoot, tracks, volumeLabels, externalFallback)
        }
    }

    val ignoreArticles by AppSettings.localIgnoreArticles.collectAsStateWithLifecycle()
    fun sortFor(t: LocalFolderTab): LocalMusicSort = folder.state.sortFor(t, folder.sort)
    fun alphabetFor(t: LocalFolderTab): LocalAlphabet = LocalAlphabet.forArticles(
        locale = locale,
        articles = ignoreArticles,
        allowArticleStripping = t == LocalFolderTab.ALBUMS || t == LocalFolderTab.ARTISTS || t == LocalFolderTab.ALBUM_ARTISTS,
    )

    fun sortedFor(
        t: LocalFolderTab,
        source: Triple<List<Song>, List<DownloadedCollection>, List<LocalGroup>>,
        sort: LocalMusicSort,
    ): List<LocalGroup> =
        LocalGroups.getOrComputeSortedTabGroups(source.first, cacheKey(t, source), sort, alphabetFor(t)) { computeRaw(t, source) }

    // Pre-warm only the two heaviest primary tabs (Albums & Artists) after navigation settles
    // so entering Local Music never fights page-transition animations or Coil decoders.
    val sortsKey = folder.state.groupSorts
    LaunchedEffect(browseId, input, singlesTitle, hiResTag, sortsKey, scanActive, ignoreArticles) {
        // Skip eager background prewarming on huge (>10k track) libraries to avoid
        // multiplying peak RAM; tabs compute on demand when opened.
        if (scanActive || songs.isEmpty() || songs.size > 10_000) return@LaunchedEffect
        kotlinx.coroutines.delay(400L)
        withContext(Dispatchers.Default) {
            for (t in folder.tabs) {
                if (t == LocalFolderTab.ALBUMS || t == LocalFolderTab.ARTISTS) {
                    sortedFor(t, input, sortsKey[t] ?: LocalMusicSort.TITLE_ASC)
                }
            }
        }
    }

    if (tab.isTrackList) return emptyList<LocalGroup>() to false

    val tabAlphabet = alphabetFor(tab)
    val cachedForTab = LocalGroups.peekCachedSortedTabGroups(songs, cacheKey(tab, input), sortFor(tab), tabAlphabet.cacheKey)
        ?: if ((!scanActive && songs.size <= 600) ||
                LocalGroups.peekCachedTabGroups(songs, cacheKey(tab, input)) != null) {
            // Changing the sort of a visible view only reorders its existing
            // groups; it does not regroup or rescan the library.
            sortedFor(tab, input, sortFor(tab))
        } else null

    val syncFiltered = remember(cachedForTab, query, tab) {
        when {
            tab == LocalFolderTab.FOLDERS && query.isNotBlank() -> null
            cachedForTab == null -> null
            query.isBlank() -> cachedForTab
            cachedForTab.size <= 400 -> {
                val term = com.music.bitchord.data.SearchTerm(query)
                cachedForTab.filter { term.matches(it.title) || term.matches(it.subtitle) }
            }
            else -> null
        }
    }

    val sort = sortFor(tab)
    val prepared = rememberPreparedLocalRows(
        viewKey = listOf(browseId, tab, query, hiResTag, sort, locale, singlesTitle, ignoreArticles),
        input = input,
        initialRows = syncFiltered,
    ) { pending ->
        if (tab == LocalFolderTab.FOLDERS && query.isNotBlank()) {
            // Search across ALL nested folders so typing a subfolder name always finds it.
            val term = com.music.bitchord.data.SearchTerm(query)
            LocalGroups.foldersOf(groupRoot, pending.first, volumeLabels, externalFallback)
                .filter { term.matches(it.title) || term.matches(it.subtitle) }
                .sortedLocalGroups(sort, alphabetFor(tab))
        } else {
            val base = sortedFor(tab, pending, sort)
            if (query.isBlank()) base else {
                val term = com.music.bitchord.data.SearchTerm(query)
                base.filter { term.matches(it.title) || term.matches(it.subtitle) }
            }
        }
    }
    val result = if (songs.isEmpty() && tab != LocalFolderTab.PLAYLISTS) syncFiltered.orEmpty() else prepared
    return result.orEmpty() to (result == null)
}

/**
 * The folder's part of the release page's list, from the tab control down.
 *
 * [songs] is what the Songs tab lists and a tap there plays: the page's own
 * running order, already narrowed by the filter box. A grid is laid out as rows
 * of cards inside the page's one list, so the header scrolls away with it the
 * way it does on every other release page.
 */
internal fun LazyListScope.localFolderItems(
    folder: LocalFolder,
    state: LocalFolderState,
    songs: List<Song>,
    groups: List<LocalGroup>,
    query: String,
    /**
     * Whether the page's search is open. What the list shows around its rows is
     * decided by this and not by the text: a note or a row that left on the first
     * letter shifted everything under it as the text was typed.
     */
    searching: Boolean = false,
    columns: Int,
    indexGutter: Dp,
    scanProgress: LocalLibraryIndex.ScanProgress,
    palette: ArtworkPalette,
    currentSong: Song?,
    isPlaying: Boolean,
    songKeys: List<String> = emptyList(),
    isCurrentSong: ((Song) -> Boolean)? = null,
    groupsLoading: Boolean = false,
    tabsPinned: Boolean = false,
    compactTabs: Boolean = false,
    tabsScrollState: ScrollState? = null,
    onTabReselected: (LocalFolderTab) -> Unit = {},
    onTabSelected: (LocalFolderTab) -> Unit = { state.tab = it },
    itemTransitionModifier: Modifier = Modifier,
    onSongClick: (List<Song>, Int) -> Unit,
    onSongLongPress: (Song) -> Unit,
    onSongSwipe: (Song) -> Unit,
) {
    val tabs = folder.tabs
    val tabNoteRes = when (state.tab) {
        LocalFolderTab.RECENTLY_ADDED -> R.string.local_recently_added_note
        LocalFolderTab.RECENTLY_PLAYED -> R.string.local_recently_played_note
        LocalFolderTab.MOST_PLAYED -> R.string.local_most_played_note
        else -> null
    }
    if (tabs.size > 1) item(key = "folder-tabs") {
        // The note is part of this row, not a row of its own: the A-Z rail and
        // the tab jumps count the rows above the list, and one more would shift them.
        val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
        val useGlass = LocalLiquidGlassEnabled.current && isGlassSupported() && !reduceDynamicBlur
        val isLight = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        val glassRim = if (useGlass) Modifier.liquidGlassRim(CircleShape) else Modifier
        val restingGlassModifier = remember(useGlass, isLight, glassRim) {
            if (useGlass) {
                val trackBg = if (isLight) {
                    Color(0xFF767680).copy(alpha = 0.14f)
                } else {
                    Color(0xFF141414).copy(alpha = 0.58f)
                }
                Modifier
                    .clip(CircleShape)
                    .background(trackBg, CircleShape)
                    .then(glassRim)
                    .border(GLASS_EDGE_WIDTH, GLASS_EDGE_COLOR, CircleShape)
            } else {
                Modifier
            }
        }
        val restingPillColor = when {
            !useGlass -> null
            isLight -> Color.White
            else -> glassIndicatorColor()
        }
        Column {
            SegmentedControl(
                options = tabs.map { it.label() },
                selectedIndex = tabs.indexOf(state.tab).coerceAtLeast(0),
                onSelect = { onTabSelected(tabs[it]) },
                onReselect = { onTabReselected(tabs[it]) },
                scrollState = tabsScrollState ?: rememberScrollState(),
                pillColor = restingPillColor,
                trackModifier = restingGlassModifier,
                modifier = Modifier
                    .padding(horizontal = PAGE_GUTTER, vertical = if (compactTabs) 4.dp else 8.dp),
            )
            if (tabNoteRes != null && !searching && songs.isNotEmpty()) {
                Text(
                    text = stringResource(tabNoteRes, com.music.bitchord.data.RECENT_LIMIT),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.onBackgroundVariant,
                    modifier = Modifier.padding(start = PAGE_GUTTER, end = PAGE_GUTTER, top = 2.dp, bottom = 10.dp),
                )
            }
        }
    } else if (tabNoteRes != null && !searching && songs.isNotEmpty()) {
        item(key = "folder-tab-note") {
            Text(
                text = stringResource(tabNoteRes, com.music.bitchord.data.RECENT_LIMIT),
                style = MaterialTheme.typography.labelMedium,
                color = palette.onBackgroundVariant,
                modifier = Modifier.padding(start = PAGE_GUTTER, end = PAGE_GUTTER, bottom = 10.dp),
            )
        }
    }

    // First-time opt-in view: shown when Local Music has not been configured yet
    // and no scan is running, while keeping the Playlists tab accessible.
    if (folder.isNotConfigured &&
        state.tab != LocalFolderTab.PLAYLISTS &&
        !scanProgress.isActive &&
        songs.isEmpty() &&
        query.isBlank()
    ) {
        item(key = "local-setup-optin") {
            LocalMusicSetupView(
                palette = palette,
                onSearchAll = folder.onSearchAllFolders,
                onSearchSpecific = folder.onSearchSpecificFolders,
            )
        }
        return
    }

    val showScanBanner = scanProgress.phase != LocalLibraryIndex.ScanPhase.IDLE ||
        scanProgress.revokedFolders.isNotEmpty()
    if (showScanBanner) {
        item(key = "local-scan-status") {
            LocalScanProgressBanner(
                progress = LocalLibraryIndex.progress.collectAsStateWithLifecycle().value,
                palette = palette,
                onRetry = folder.onRefreshIndex,
                onCancel = folder.onCancelScan,
                onManageFolders = folder.onManageFolders,
            )
        }
    }
    if (folder.onManageFolders != null) {
        item(key = "local-bg-status") {
            LocalBackgroundStatusLine(
                palette = palette,
                scanActive = scanProgress.isActive,
            )
        }
    }

    // Ahead of the list rather than in the top bar: making a playlist is the
    // one thing this tab is for before there is anything on it.
    if (state.tab == LocalFolderTab.PLAYLISTS && !searching) {
        folder.onCreatePlaylist?.let { create ->
            item(key = "folder-new-playlist") {
                NewPlaylistRow(palette, onClick = create)
                FolderDivider(palette)
            }
        }
        folder.onImportPlaylist?.let { importFile ->
            item(key = "folder-import-playlist") {
                ImportPlaylistRow(palette, onClick = importFile)
                FolderDivider(palette)
            }
        }
    }

    val grid = (state.viewTypes[state.tab] ?: folder.viewType) == LibraryViewType.GRID
    val empty = when {
        state.tab.isTrackList -> songs.isEmpty()
        else -> groups.isEmpty()
    }
    if (empty) {
        if (!scanProgress.isActive && !groupsLoading) {
            item(key = "folder-empty") {
                MessageState(
                    if (query.isNotBlank()) {
                        stringResource(R.string.nothing_matches, query)
                    } else if (state.tab == LocalFolderTab.HI_RES || state.hiResOnly) {
                        stringResource(R.string.no_hi_res_tracks)
                    } else if (state.tab == LocalFolderTab.ALBUMS) {
                        // A device library says what groups it into albums; the
                        // Downloads wording is about downloading, which a device is not.
                        stringResource(
                            if (folder.onRefreshIndex != null) R.string.no_local_albums_device else R.string.no_local_albums,
                        )
                    } else if (state.tab == LocalFolderTab.FOLDERS) {
                        stringResource(R.string.no_local_folders)
                    } else if (state.tab == LocalFolderTab.RECENTLY_PLAYED) {
                        stringResource(R.string.local_recently_played_empty)
                    } else if (state.tab == LocalFolderTab.MOST_PLAYED) {
                        stringResource(R.string.local_most_played_empty)
                    } else {
                        stringResource(
                            if (folder.onRefreshIndex != null) R.string.no_tracks_device else R.string.no_tracks_here,
                        )
                    },
                )
            }
        }
        return
    }

    // Downloads redefines the hold as "select", so the ⋮ has to carry the
    // actions sheet itself or the page loses it.
    val songClick: (Int) -> Unit = { index ->
        if (state.selecting) state.toggle(songs[index]) else onSongClick(songs, index)
    }
    val songHold: (Song) -> Unit = { song ->
        if (folder.selectable) state.select(song) else onSongLongPress(song)
    }
    val groupClick: (LocalGroup) -> Unit = { group ->
        if (state.selecting) state.toggle(group) else folder.onOpenGroup(group)
    }
    val groupHold: (LocalGroup) -> Unit = { group ->
        if (folder.selectable) state.select(group) else folder.onGroupLongPress(group)
    }

    val isCurrentRow = isCurrentSong ?: playingRowMatcher(songs, currentSong)
    when (state.tab) {
        LocalFolderTab.SONGS, LocalFolderTab.HI_RES, LocalFolderTab.RECENTLY_ADDED,
        LocalFolderTab.RECENTLY_PLAYED, LocalFolderTab.MOST_PLAYED -> if (grid) {
            val keys = if (songKeys.size == songs.size) songKeys else com.music.bitchord.ui.components.uniqueKeys(songs) { "local-song:${it.videoId}" }
            gridRowsIndexed(songs.size, columns, indexGutter, key = { keys[it] }) { index ->
                val song = songs[index]
                val isSelected = state.selecting && song.videoId in state.selectedIds
                SongGridCard(
                    song = song,
                    selected = isSelected,
                    selecting = state.selecting,
                    isCurrent = isCurrentRow(song),
                    isPlaying = isCurrentRow(song) && isPlaying,
                    palette = palette,
                    onClick = { songClick(index) },
                    onLongPress = { songHold(song) },
                    onMore = { onSongLongPress(song) },
                    modifier = itemTransitionModifier,
                )
            }
        } else {
            val keys = if (songKeys.size == songs.size) songKeys else com.music.bitchord.ui.components.uniqueKeys(songs) { "local-song:${it.videoId}" }
            items(songs.size, key = { keys[it] }, contentType = { "local-song" }) { index ->
                val song = songs[index]
                val isSelected = state.selecting && song.videoId in state.selectedIds
                Column(Modifier.fillMaxWidth().then(itemTransitionModifier).padding(end = indexGutter)) {
                    SongRow(
                        song = song,
                        selected = isSelected,
                        isCurrent = isCurrentRow(song),
                        isPlaying = isCurrentRow(song) && isPlaying,
                        searchPlayingStyle = true,
                        activeTint = palette.accent,
                        titleColor = palette.onBackground,
                        subtitleColor = palette.onBackgroundVariant,
                        rowBackground = Color.Transparent,
                        // Every row here is on the device already.
                        downloadedTint = null,
                        showDuration = false,
                        showHiRes = !state.selecting,
                        onClick = { songClick(index) },
                        onLongPress = { songHold(song) },
                        onMore = { onSongLongPress(song) },
                        onSwipeToQueue = if (state.selecting) null else ({ onSongSwipe(song) }),
                        trailing = folder.onDownload?.let { download ->
                            { RowDownloadButton(song, palette) { download(listOf(song)) } }
                        },
                    )
                    if (index < songs.lastIndex) FolderDivider(palette)
                }
            }
        }

        LocalFolderTab.ARTISTS, LocalFolderTab.ALBUM_ARTISTS -> if (grid) {
            gridRows(groups, columns, indexGutter, key = { it.browseId }) { group ->
                val isSelected = state.selecting && group.browseId in state.selectedGroups
                ArtistGridCard(
                    group = group,
                    palette = palette,
                    selected = isSelected,
                    selecting = state.selecting,
                    onClick = { groupClick(group) },
                    onLongPress = { groupHold(group) },
                    onMore = { folder.onGroupLongPress(group) },
                    modifier = itemTransitionModifier,
                )
            }
        } else {
            items(groups, key = { it.browseId }, contentType = { "local-artist" }) { group ->
                val isSelected = state.selecting && group.browseId in state.selectedGroups
                Column(Modifier.fillMaxWidth().then(itemTransitionModifier).padding(end = indexGutter)) {
                    ArtistRow(
                        group = group,
                        palette = palette,
                        selected = isSelected,
                        selecting = state.selecting,
                        onClick = { groupClick(group) },
                        onLongPress = { groupHold(group) },
                        onMore = { folder.onGroupLongPress(group) },
                    )
                    FolderDivider(palette)
                }
            }
        }

        LocalFolderTab.ALBUMS, LocalFolderTab.PLAYLISTS, LocalFolderTab.FOLDERS,
        LocalFolderTab.GENRES, LocalFolderTab.YEARS -> if (grid) {
            gridRows(groups, columns, indexGutter, key = { it.browseId }) { group ->
                val isSelected = state.selecting && group.browseId in state.selectedGroups
                AlbumGridCard(
                    group = group,
                    palette = palette,
                    selected = isSelected,
                    selecting = state.selecting,
                    onClick = groupClick,
                    onLongPress = { groupHold(group) },
                    onMore = { folder.onGroupLongPress(group) },
                    modifier = itemTransitionModifier,
                )
            }
        } else {
            items(groups, key = { it.browseId }, contentType = { "local-album" }) { group ->
                val isSelected = state.selecting && group.browseId in state.selectedGroups
                Column(Modifier.fillMaxWidth().then(itemTransitionModifier).padding(end = indexGutter)) {
                    AlbumRow(
                        group = group,
                        palette = palette,
                        selected = isSelected,
                        selecting = state.selecting,
                        onClick = groupClick,
                        onLongPress = { groupHold(group) },
                        onMore = { folder.onGroupLongPress(group) },
                    )
                    FolderDivider(palette)
                }
            }
        }
    }
}

@Composable
internal fun LocalFolderTab.label(): String = stringResource(
    when (this) {
        LocalFolderTab.SONGS -> R.string.songs
        LocalFolderTab.HI_RES -> R.string.local_tab_hi_res
        LocalFolderTab.ARTISTS -> R.string.artists
        LocalFolderTab.ALBUMS -> R.string.albums
        LocalFolderTab.PLAYLISTS -> R.string.playlists
        LocalFolderTab.FOLDERS -> R.string.folders
        LocalFolderTab.ALBUM_ARTISTS -> R.string.local_album_artists
        LocalFolderTab.GENRES -> R.string.local_tab_genres
        LocalFolderTab.YEARS -> R.string.local_tab_years
        LocalFolderTab.RECENTLY_ADDED -> R.string.local_recently_added
        LocalFolderTab.RECENTLY_PLAYED -> R.string.local_recently_played
        LocalFolderTab.MOST_PLAYED -> R.string.local_most_played
    },
)

/**
 * [items] as rows of [columns] cards, each row one item of the page's list.
 * A short last row keeps its cards the width of the rest rather than
 * stretching them across the gap.
 */
private fun LazyListScope.gridRowsIndexed(
    count: Int,
    columns: Int,
    indexGutter: Dp,
    key: (Int) -> Any,
    card: @Composable (Int) -> Unit,
) {
    if (count <= 0) return
    val cols = columns.coerceAtLeast(1)
    val rowCount = (count + cols - 1) / cols
    items(rowCount, key = { row -> "grid-${key(row * cols)}" }, contentType = { "local-grid" }) { row ->
        val start = row * cols
        val end = minOf(start + cols, count)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = PAGE_GUTTER, end = PAGE_GUTTER + indexGutter, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(LIBRARY_GRID_SPACING),
        ) {
            for (idx in start until end) {
                androidx.compose.runtime.key(key(idx)) {
                    Box(Modifier.weight(1f)) { card(idx) }
                }
            }
            repeat(cols - (end - start)) {
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

private fun <T> LazyListScope.gridRows(
    items: List<T>,
    columns: Int,
    indexGutter: Dp,
    key: (T) -> Any,
    card: @Composable (T) -> Unit,
) {
    val rows = items.chunked(columns.coerceAtLeast(1))
    items(rows.size, key = { "grid-${key(rows[it].first())}" }, contentType = { "local-grid" }) { row ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = PAGE_GUTTER, end = PAGE_GUTTER + indexGutter, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(LIBRARY_GRID_SPACING),
        ) {
            rows[row].forEach { entry ->
                androidx.compose.runtime.key(key(entry)) {
                    Box(Modifier.weight(1f)) { card(entry) }
                }
            }
            repeat(columns - rows[row].size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
internal fun LocalMusicSort.localizedLabel(): String = when (this) {
    LocalMusicSort.TITLE_ASC -> stringResource(R.string.sort_title_ascending)
    LocalMusicSort.TITLE_DESC -> stringResource(R.string.sort_title_descending)
    LocalMusicSort.DATE_ADDED -> stringResource(R.string.sort_date_added)
    LocalMusicSort.DATE_ADDED_OLDEST -> stringResource(R.string.sort_date_added_oldest)
    LocalMusicSort.DATE_MODIFIED, LocalMusicSort.DATE_MODIFIED_OLDEST -> stringResource(R.string.sort_date_modified_toggle)
    LocalMusicSort.ARTIST_ASC, LocalMusicSort.ARTIST_DESC -> stringResource(R.string.sort_artist)
    LocalMusicSort.ALBUM_ASC, LocalMusicSort.ALBUM_DESC -> stringResource(R.string.sort_album)
    LocalMusicSort.GENRE_ASC, LocalMusicSort.GENRE_DESC -> stringResource(R.string.sort_genre)
    LocalMusicSort.YEAR_DESC -> stringResource(R.string.sort_year_newest)
    LocalMusicSort.YEAR_ASC -> stringResource(R.string.sort_year_oldest)
    LocalMusicSort.DURATION_DESC -> stringResource(R.string.sort_duration_longest)
    LocalMusicSort.DURATION_ASC -> stringResource(R.string.sort_duration_shortest)
    LocalMusicSort.FILENAME_ASC, LocalMusicSort.FILENAME_DESC -> stringResource(R.string.sort_filename)
    LocalMusicSort.FOLDER_PATH_ASC, LocalMusicSort.FOLDER_PATH_DESC -> stringResource(R.string.sort_folder_path)
    LocalMusicSort.FILE_SIZE_DESC, LocalMusicSort.FILE_SIZE_ASC -> stringResource(R.string.sort_file_size)
    LocalMusicSort.SAMPLE_RATE_DESC, LocalMusicSort.SAMPLE_RATE_ASC -> stringResource(R.string.sort_sample_rate_label)
    LocalMusicSort.TRACK_NUMBER_ASC, LocalMusicSort.TRACK_NUMBER_DESC -> stringResource(R.string.sort_track_number)
    LocalMusicSort.TRACK_COUNT_DESC, LocalMusicSort.TRACK_COUNT_ASC -> stringResource(R.string.sort_track_count)
}
