package com.music.bitchord.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.RecentActors
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.music.bitchord.ui.graphics.rememberCompactArtworkRequest
import com.music.bitchord.R
import com.music.bitchord.data.LocalGenreSplitter
import com.music.bitchord.data.LocalGroup
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.matchesSearch
import com.music.bitchord.data.LocalLibraryIndex
import com.music.bitchord.data.LocalPlayHistory
import com.music.bitchord.data.RECENT_LIMIT
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.data.model.playingRowMatcher
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.GLASS_EDGE_WIDTH
import com.music.bitchord.ui.components.LocalLiquidGlassEnabled
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.components.SongRow
import com.music.bitchord.ui.components.isGlassSupported
import com.music.bitchord.ui.components.liquidGlassRim
import com.music.bitchord.ui.components.menuAnchor
import com.music.bitchord.ui.components.thumbnailBorder
import androidx.compose.runtime.getValue
import com.music.bitchord.ui.theme.ArtworkPalette

@Immutable
internal data class LocalHubCounts(
    val songs: Int = 0,
    val hiRes: Int = 0,
    val albums: Int = 0,
    val artists: Int = 0,
    val albumArtists: Int = 0,
    val genres: Int = 0,
    val years: Int = 0,
    val folders: Int = 0,
    val playlists: Int = 0,
    val recentlyAdded: Int = 0,
    val recentlyPlayed: Int = 0,
    val mostPlayed: Int = 0,
)

internal data class LocalHubSearchResult(
    val artists: List<LocalGroup> = emptyList(),
    val albums: List<LocalGroup> = emptyList(),
    val playlists: List<LocalGroup> = emptyList(),
    val folders: List<LocalGroup> = emptyList(),
    val genres: List<LocalGroup> = emptyList(),
    val songs: List<Song> = emptyList(),
)

internal fun computeLocalHubSearch(
    allSongs: List<Song>,
    playlists: List<LocalGroup> = emptyList(),
    query: String,
): LocalHubSearchResult {
    if (query.isBlank() || (allSongs.isEmpty() && playlists.isEmpty())) return LocalHubSearchResult()
    val term = com.music.bitchord.data.SearchTerm(query)
    val matchedSongs = allSongs.filter { it.matchesSearch(term) }
    val matchedAlbums = LocalGroups.albumsOf("local:all", allSongs, emptyList())
        .filter { term.matches(it.title) || term.matches(it.subtitle) }
        .take(8)
    val matchedArtists = LocalGroups.artistsOf("local:all", allSongs)
        .filter { term.matches(it.title) }
        .take(6)
    val matchedPlaylists = playlists
        .filter { term.matches(it.title) }
        .take(6)
    val matchedFolders = LocalGroups.foldersOf("local:all", allSongs)
        .filter { term.matches(it.title) || term.matches(it.subtitle) }
        .take(6)
    val matchedGenres = LocalGroups.genresOf(
        "local:all",
        allSongs.filter { LocalGenreSplitter.split(it.localGenre).isNotEmpty() },
    )
        .filter { term.matches(it.title) }
        .take(6)
    return LocalHubSearchResult(
        artists = matchedArtists,
        albums = matchedAlbums,
        playlists = matchedPlaylists,
        folders = matchedFolders,
        genres = matchedGenres,
        songs = matchedSongs,
    )
}

internal fun computeStaticHubCounts(
    songs: List<Song>,
    playlistsCount: Int,
): LocalHubCounts {
    var hiRes = 0
    val artists = HashSet<String>(minOf(songs.size, 256))
    val genres = HashSet<String>(64)
    val years = HashSet<Int>(64)
    var hasUnknownGenre = false
    var hasUnknownYear = false
    for (s in songs) {
        if (s.sourceHiRes) hiRes++
        if (s.artist.isNotBlank()) artists += s.artist
        val splitGenres = LocalGenreSplitter.split(s.localGenre)
        if (splitGenres.isEmpty()) {
            hasUnknownGenre = true
        } else {
            for (g in splitGenres) genres += g.lowercase(java.util.Locale.ROOT)
        }
        val y = s.localYear?.takeIf { it > 0 }
        if (y != null) years += y else hasUnknownYear = true
    }
    val (albumsCount, albumArtistsCount) = LocalGroups.hubAlbumCountsOf(songs)
    return LocalHubCounts(
        songs = songs.size,
        hiRes = hiRes,
        albums = albumsCount,
        artists = artists.size,
        albumArtists = albumArtistsCount,
        genres = genres.size + if (hasUnknownGenre) 1 else 0,
        years = years.size + if (hasUnknownYear) 1 else 0,
        folders = LocalGroups.folderRootsOf("local:all", songs).size,
        playlists = playlistsCount,
        recentlyAdded = minOf(songs.size, RECENT_LIMIT),
    )
}

internal fun LocalHubCounts.withPlayHistory(
    songs: List<Song>,
    recentKeys: List<String>,
    playCounts: Map<String, Int>,
): LocalHubCounts = copy(
    recentlyPlayed = LocalPlayHistory.resolveRecentlyPlayed(songs, recentKeys, RECENT_LIMIT).size,
    mostPlayed = LocalPlayHistory.resolveMostPlayed(songs, playCounts, recentKeys, RECENT_LIMIT).size,
)

internal fun computeLocalHubCounts(
    songs: List<Song>,
    playlistsCount: Int,
    recentKeys: List<String>,
    playCounts: Map<String, Int>,
): LocalHubCounts = computeStaticHubCounts(songs, playlistsCount).withPlayHistory(songs, recentKeys, playCounts)

internal data class LocalHubCategorySpec(
    val tab: LocalFolderTab,
    val icon: ImageVector,
    val subtitle: @Composable (LocalHubCounts) -> String,
)

internal val LOCAL_HUB_CATEGORIES: List<LocalHubCategorySpec> = listOf(
    LocalHubCategorySpec(LocalFolderTab.SONGS, Icons.Rounded.MusicNote) { counts ->
        pluralStringResource(R.plurals.song_count_plural, counts.songs, counts.songs)
    },
    LocalHubCategorySpec(LocalFolderTab.HI_RES, Icons.Rounded.GraphicEq) { counts ->
        pluralStringResource(R.plurals.song_count_plural, counts.hiRes, counts.hiRes)
    },
    LocalHubCategorySpec(LocalFolderTab.ALBUMS, Icons.Rounded.Album) { counts ->
        pluralStringResource(R.plurals.album_count, counts.albums, counts.albums)
    },
    LocalHubCategorySpec(LocalFolderTab.ARTISTS, Icons.Rounded.Person) { counts ->
        pluralStringResource(R.plurals.artist_count, counts.artists, counts.artists)
    },
    LocalHubCategorySpec(LocalFolderTab.ALBUM_ARTISTS, Icons.Rounded.RecentActors) { counts ->
        pluralStringResource(R.plurals.artist_count, counts.albumArtists, counts.albumArtists)
    },
    LocalHubCategorySpec(LocalFolderTab.GENRES, Icons.Rounded.Category) { counts ->
        pluralStringResource(R.plurals.genre_count_plural, counts.genres, counts.genres)
    },
    LocalHubCategorySpec(LocalFolderTab.YEARS, Icons.Rounded.CalendarToday) { counts ->
        pluralStringResource(R.plurals.year_count_plural, counts.years, counts.years)
    },
    LocalHubCategorySpec(LocalFolderTab.FOLDERS, Icons.Rounded.Folder) { counts ->
        pluralStringResource(R.plurals.folder_count_plural, counts.folders, counts.folders)
    },
    LocalHubCategorySpec(LocalFolderTab.PLAYLISTS, Icons.AutoMirrored.Rounded.QueueMusic) { counts ->
        pluralStringResource(R.plurals.playlist_count_plural, counts.playlists, counts.playlists)
    },
    LocalHubCategorySpec(LocalFolderTab.RECENTLY_ADDED, Icons.Rounded.NewReleases) { counts ->
        pluralStringResource(R.plurals.song_count_plural, counts.recentlyAdded, counts.recentlyAdded)
    },
    LocalHubCategorySpec(LocalFolderTab.RECENTLY_PLAYED, Icons.Rounded.History) { counts ->
        pluralStringResource(R.plurals.song_count_plural, counts.recentlyPlayed, counts.recentlyPlayed)
    },
    LocalHubCategorySpec(LocalFolderTab.MOST_PLAYED, Icons.Rounded.TrendingUp) { counts ->
        pluralStringResource(R.plurals.song_count_plural, counts.mostPlayed, counts.mostPlayed)
    },
)

/**
 * Sony Walkman-inspired 2-column category tile grid for Local Music (`local:all`),
 * adapting to 3 columns on landscape/medium screens and 4 columns on wide tablets.
 * When [searching] is true and [query] is non-blank, renders live grouped search
 * results across local Artists, Albums, and Songs.
 */
internal fun LazyListScope.localMusicHubItems(
    folder: LocalFolder,
    allSongs: List<Song>,
    counts: LocalHubCounts,
    query: String,
    searching: Boolean,
    searchResult: LocalHubSearchResult,
    scanProgress: LocalLibraryIndex.ScanProgress,
    palette: ArtworkPalette,
    currentSong: Song?,
    isPlaying: Boolean,
    hiddenCategories: Set<String> = emptySet(),
    compactHeight: Boolean = false,
    availableWidth: Dp = 360.dp,
    onOpenCategory: (LocalFolderTab, String) -> Unit,
    onSongClick: (List<Song>, Int) -> Unit,
    onSongLongPress: (Song) -> Unit,
    onSongSwipe: (Song) -> Unit,
) {
    if (folder.isNotConfigured && !scanProgress.isActive && allSongs.isEmpty() && query.isBlank()) {
        item(key = "local-setup-optin") {
            LocalMusicSetupView(
                palette = palette,
                onSearchAll = folder.onSearchAllFolders,
                onSearchSpecific = folder.onSearchSpecificFolders,
            )
        }
        return
    }

    if (scanProgress.phase != LocalLibraryIndex.ScanPhase.IDLE || scanProgress.revokedFolders.isNotEmpty()) {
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

    if (searching && query.isNotBlank()) {
        val matchedSongs = searchResult.songs
        val matchedAlbums = searchResult.albums
        val matchedArtists = searchResult.artists
        val matchedPlaylists = searchResult.playlists
        val matchedFolders = searchResult.folders
        val matchedGenres = searchResult.genres

        if (matchedArtists.isEmpty() && matchedAlbums.isEmpty() && matchedPlaylists.isEmpty() &&
            matchedFolders.isEmpty() && matchedGenres.isEmpty() && matchedSongs.isEmpty()
        ) {
            item(key = "hub-search-empty") {
                com.music.bitchord.ui.components.MessageState(
                    stringResource(R.string.nothing_matches, query.trim()),
                )
            }
            return
        }

        if (matchedArtists.isNotEmpty()) {
            item(key = "hub-search-artists-hdr", contentType = "hub-header") {
                HubSectionHeader(stringResource(R.string.artists), palette)
            }
            items(matchedArtists, key = { "hub-art:${it.browseId}" }, contentType = { "hub-group" }) { group ->
                LocalGroupSearchRow(
                    group = group,
                    palette = palette,
                    onClick = { folder.onOpenGroup(group) },
                    onMore = { folder.onGroupLongPress(group) },
                )
            }
        }
        if (matchedAlbums.isNotEmpty()) {
            item(key = "hub-search-albums-hdr", contentType = "hub-header") {
                HubSectionHeader(stringResource(R.string.albums), palette)
            }
            items(matchedAlbums, key = { "hub-alb:${it.browseId}" }, contentType = { "hub-group" }) { group ->
                LocalGroupSearchRow(
                    group = group,
                    palette = palette,
                    onClick = { folder.onOpenGroup(group) },
                    onMore = { folder.onGroupLongPress(group) },
                )
            }
        }
        if (matchedPlaylists.isNotEmpty()) {
            item(key = "hub-search-playlists-hdr", contentType = "hub-header") {
                HubSectionHeader(stringResource(R.string.playlists), palette)
            }
            items(matchedPlaylists, key = { "hub-pl:${it.browseId}" }, contentType = { "hub-group" }) { group ->
                LocalGroupSearchRow(
                    group = group,
                    palette = palette,
                    onClick = { folder.onOpenGroup(group) },
                    onMore = { folder.onGroupLongPress(group) },
                )
            }
        }
        if (matchedFolders.isNotEmpty()) {
            item(key = "hub-search-folders-hdr", contentType = "hub-header") {
                HubSectionHeader(stringResource(R.string.folders), palette)
            }
            items(matchedFolders, key = { "hub-fld:${it.browseId}" }, contentType = { "hub-group" }) { group ->
                LocalGroupSearchRow(
                    group = group,
                    palette = palette,
                    onClick = { folder.onOpenGroup(group) },
                    onMore = { folder.onGroupLongPress(group) },
                )
            }
        }
        if (matchedGenres.isNotEmpty()) {
            item(key = "hub-search-genres-hdr", contentType = "hub-header") {
                HubSectionHeader(stringResource(R.string.local_tab_genres), palette)
            }
            items(matchedGenres, key = { "hub-gen:${it.browseId}" }, contentType = { "hub-group" }) { group ->
                LocalGroupSearchRow(
                    group = group,
                    palette = palette,
                    onClick = { folder.onOpenGroup(group) },
                    onMore = { folder.onGroupLongPress(group) },
                )
            }
        }
        if (matchedSongs.isNotEmpty()) {
            item(key = "hub-search-songs-hdr", contentType = "hub-header") {
                HubSectionHeader(stringResource(R.string.songs), palette)
            }
            val isCurrentRow = playingRowMatcher(matchedSongs, currentSong)
            items(
                count = matchedSongs.size,
                key = { "hub-song:${matchedSongs[it].videoId}:$it" },
                contentType = { "hub-song" },
            ) { index ->
                val song = matchedSongs[index]
                SongRow(
                    song = song,
                    isCurrent = isCurrentRow(song),
                    isPlaying = isCurrentRow(song) && isPlaying,
                    searchPlayingStyle = true,
                    activeTint = palette.accent,
                    titleColor = palette.onBackground,
                    subtitleColor = palette.onBackgroundVariant,
                    rowBackground = androidx.compose.ui.graphics.Color.Transparent,
                    downloadedTint = null,
                    showDuration = false,
                    onClick = { onSongClick(matchedSongs, index) },
                    onLongPress = { onSongLongPress(song) },
                    onMore = { onSongLongPress(song) },
                    onSwipeToQueue = { onSongSwipe(song) },
                )
            }
        }
        return
    }

    item(key = "hub-tile-grid") {
        val tiles = LOCAL_HUB_CATEGORIES
            .filter { it.tab.name !in hiddenCategories }
            .ifEmpty { listOf(LOCAL_HUB_CATEGORIES.first()) }
        val innerWidth = (availableWidth - PAGE_GUTTER * 2).coerceAtLeast(240.dp)
        val cols = when {
            innerWidth >= 840.dp -> 4
            innerWidth >= 560.dp -> 3
            else -> 2
        }
        val tightPadding = compactHeight || innerWidth < 360.dp
        val rows = tiles.chunked(cols)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PAGE_GUTTER, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(if (tightPadding) 8.dp else 10.dp),
        ) {
            rows.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(if (tightPadding) 8.dp else 10.dp),
                ) {
                    row.forEach { tile ->
                        val title = tile.tab.label()
                        WalkmanHubTile(
                            icon = tile.icon,
                            title = title,
                            subtitle = tile.subtitle(counts),
                            palette = palette,
                            compact = tightPadding,
                            onClick = { onOpenCategory(tile.tab, title) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(cols - row.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun WalkmanHubTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    palette: ArtworkPalette,
    compact: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    val badgeShape = RoundedCornerShape(10.dp)
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val useGlass = LocalLiquidGlassEnabled.current && isGlassSupported() && !reduceDynamicBlur
    val isLight = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val iconAccent = MaterialTheme.colorScheme.primary
    val surfaceColor = if (useGlass) {
        palette.onBackground.copy(alpha = if (isLight) 0.045f else 0.05f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (useGlass) {
        palette.onBackground.copy(alpha = if (isLight) 0.10f else 0.08f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    }
    Column(
        modifier = modifier
            .clip(shape)
            .background(surfaceColor, shape)
            .then(if (useGlass) Modifier.liquidGlassRim(shape) else Modifier)
            .border(if (useGlass) 0.5.dp else 0.75.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 12.dp else 14.dp, vertical = if (compact) 10.dp else 14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(badgeShape)
                .background(iconAccent.copy(alpha = if (isLight) 0.12f else 0.15f), badgeShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconAccent,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = palette.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = palette.onBackgroundVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HubSectionHeader(title: String, palette: ArtworkPalette) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = palette.onBackgroundVariant,
        modifier = Modifier.padding(start = PAGE_GUTTER, end = PAGE_GUTTER, top = 14.dp, bottom = 6.dp),
    )
}

@Composable
private fun LocalGroupSearchRow(
    group: LocalGroup,
    palette: ArtworkPalette,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    val isArtistGroup = LocalGroups.isArtist(group.browseId)
    val isDirGroup = LocalGroups.isDirectory(group.browseId)
    val isLikedOffline = com.music.bitchord.data.OfflinePlaylists.isLikedPage(group.browseId)
    val hasCustomPlaylistCover = com.music.bitchord.data.OfflinePlaylists.isOfflinePlaylist(group.browseId) &&
        com.music.bitchord.data.OfflinePlaylists.get(group.browseId)?.customCoverUrl() != null
    val allowCollage = isDirGroup ||
        (group.type == com.music.bitchord.data.model.BrowseType.PLAYLIST && !isLikedOffline && !hasCustomPlaylistCover)
    val resolvedArt = rememberLocalGroupArtwork(
        group = group,
        allowCollage = allowCollage,
        includeRemoteFallback = true,
    )
    val collage = resolvedArt.collageCovers
    val coverArt = resolvedArt.singleCover
    val thumbShape = if (isArtistGroup) CircleShape else RoundedCornerShape(8.dp)
    val fallbackIcon = when {
        isArtistGroup -> Icons.Rounded.Person
        isDirGroup -> Icons.Rounded.Folder
        group.type == com.music.bitchord.data.model.BrowseType.ALBUM -> Icons.Rounded.Album
        else -> Icons.Rounded.LibraryMusic
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = PAGE_GUTTER, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(thumbShape)
                .background(palette.onBackground.copy(alpha = 0.08f))
                .thumbnailBorder(thumbShape),
            contentAlignment = Alignment.Center,
        ) {
            when {
                isLikedOffline -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.linearGradient(listOf(Color(0xFFE91E63), Color(0xFF8E24AA)))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
                collage.size >= 4 -> ArtworkCollageSleeve(
                    covers = collage,
                    decodePx = 96,
                    modifier = Modifier.fillMaxSize(),
                    fallback = {
                        Icon(
                            imageVector = fallbackIcon,
                            contentDescription = null,
                            tint = palette.onBackgroundVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    },
                )
                else -> {
                    Icon(
                        imageVector = fallbackIcon,
                        contentDescription = null,
                        tint = palette.onBackgroundVariant,
                        modifier = Modifier.size(22.dp),
                    )
                    if (coverArt != null) {
                        AsyncImage(
                            model = rememberLocalThumbModel(coverArt, 160),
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
                style = MaterialTheme.typography.titleMedium,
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
        androidx.compose.material3.IconButton(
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
    }
}

/**
 * Scrollable dialog for hiding/showing any of the 12 Local Music categories in both the
 * 2-column Hub menu and the classic horizontal Tabs layout (always keeps at least 1 visible).
 */
@Composable
fun LocalHubCustomizeDialog(
    hiddenCategories: Set<String>,
    onToggle: (tabName: String, visible: Boolean) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val visibleCount = LOCAL_HUB_CATEGORIES.count { it.tab.name !in hiddenCategories }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            val isLandscape = maxWidth >= 560.dp && maxHeight < maxWidth
            val dialogWidth = if (isLandscape) (maxWidth * 0.86f).coerceAtMost(560.dp) else maxWidth.coerceAtMost(420.dp)
            val dialogMaxHeight = (maxHeight * 0.90f).coerceAtMost(if (isLandscape) 440.dp else 600.dp)

            Surface(
                modifier = Modifier
                    .width(dialogWidth)
                    .heightIn(max = dialogMaxHeight),
                shape = RoundedCornerShape(24.dp),
                color = scheme.surface,
                contentColor = scheme.onSurface,
                border = BorderStroke(1.dp, scheme.outline),
                tonalElevation = 0.dp,
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.local_customize_categories),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.local_customize_categories_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        LOCAL_HUB_CATEGORIES.forEach { entry ->
                            val visible = entry.tab.name !in hiddenCategories
                            val canDisable = !visible || visibleCount > 1
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = canDisable) {
                                        onToggle(entry.tab.name, !visible)
                                    }
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = entry.icon,
                                    contentDescription = null,
                                    tint = if (visible) scheme.primary else scheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = entry.tab.label(),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = scheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Switch(
                                    checked = visible,
                                    enabled = canDisable,
                                    onCheckedChange = { onToggle(entry.tab.name, it) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = scheme.onPrimary,
                                        checkedTrackColor = scheme.primary,
                                        uncheckedThumbColor = scheme.onSurfaceVariant,
                                        uncheckedTrackColor = scheme.onSurface.copy(alpha = 0.14f),
                                        uncheckedBorderColor = scheme.outline,
                                    ),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (hiddenCategories.isNotEmpty()) {
                            TextButton(
                                onClick = onReset,
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = scheme.onSurfaceVariant,
                                ),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.reset_order),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        TextButton(
                            onClick = onDismiss,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = scheme.onSurface,
                            ),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.done),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
