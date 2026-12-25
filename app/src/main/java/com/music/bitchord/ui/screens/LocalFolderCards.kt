package com.music.bitchord.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.music.bitchord.R
import com.music.bitchord.data.LocalArtwork
import com.music.bitchord.data.LocalGroup
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.remote.RemoteArtworkStore
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.download.DownloadState
import com.music.bitchord.download.Downloads
import com.music.bitchord.ui.components.CoverPlaceholder
import com.music.bitchord.ui.components.ExplicitSongTitle
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.components.ROW_DIVIDER_INSET
import com.music.bitchord.ui.components.SearchPlayingBars
import com.music.bitchord.ui.components.longPressMenuClickable
import com.music.bitchord.ui.components.menuAnchor
import com.music.bitchord.ui.components.rememberRemoteArtworkUrl
import com.music.bitchord.ui.components.rememberRemoteGroupArtworkUrl
import com.music.bitchord.ui.components.thumbnailBorder
import com.music.bitchord.ui.graphics.rememberCompactArtworkRequest
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.theme.ArtworkPalette

@Immutable
internal data class ResolvedGroupArtwork(
    val collageCovers: List<String>,
    val singleCover: String?,
)

/**
 * Single canonical collage & cover resolution shared by Local Music rows,
 * grid cards, Hub search results, and nested child folder rows.
 */
@Composable
internal fun rememberLocalGroupArtwork(
    group: LocalGroup,
    allowCollage: Boolean = group.usesFourTileCollage(),
    includeRemoteFallback: Boolean = true,
): ResolvedGroupArtwork {
    val negativeRev by LocalArtwork.negativeCacheRevision.collectAsStateWithLifecycle()
    val collage = remember(group.browseId, group.songs, allowCollage, negativeRev) {
        if (allowCollage) {
            LocalGroups.getOrComputeCollageCovers(
                group = group,
                byDateAdded = LocalGroups.isDirectory(group.browseId),
                limit = 4,
            )
        } else {
            emptyList()
        }
    }
    val singleCover = collage.firstOrNull()?.takeUnless(LocalArtwork::isKnownMissing)
        ?: group.coverArt(includeRemoteFallback = includeRemoteFallback)
    return ResolvedGroupArtwork(collageCovers = collage, singleCover = singleCover)
}

@Composable
internal fun FolderDivider(palette: ArtworkPalette) {
    HorizontalDivider(
        modifier = Modifier.padding(start = ROW_DIVIDER_INSET),
        thickness = 0.5.dp,
        color = palette.divider,
    )
}

/** Tinted behind a card that is part of the Downloads selection. */
@Composable
internal fun selectionFill(selected: Boolean): Color =
    if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent

private val CARD_SHAPE = RoundedCornerShape(12.dp)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SongGridCard(
    song: Song,
    selected: Boolean,
    selecting: Boolean,
    isCurrent: Boolean,
    isPlaying: Boolean,
    palette: ArtworkPalette,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(CARD_SHAPE)
            .background(selectionFill(selected))
            .longPressMenuClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(4.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(CARD_SHAPE)
                .thumbnailBorder(CARD_SHAPE),
            contentAlignment = Alignment.Center,
        ) {
            val isRemoteFile = RemoteArtworkStore.isRemoteSong(song)
            val artUrl = if (song.localUri != null && !isRemoteFile) {
                song.localAlbumArtwork?.takeIf(String::isNotBlank) ?: song.thumbnailUrl
            } else {
                rememberRemoteArtworkUrl(song)
            }
            CoverPlaceholder(Icons.Rounded.MusicNote, Modifier.fillMaxSize())
            if (artUrl != null) {
                AsyncImage(
                    model = rememberLocalThumbModel(artUrl, 256),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (isCurrent && isPlaying) {
                SearchPlayingBars(Modifier.align(Alignment.Center))
            } else if (isCurrent) {
                Icon(
                    Icons.Rounded.GraphicEq,
                    contentDescription = stringResource(R.string.now_playing),
                    tint = palette.accent,
                    modifier = Modifier.size(28.dp),
                )
            }
            GridCardCornerAction(
                selected = selected,
                selecting = selecting,
                onMore = onMore,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        ExplicitSongTitle(
            song = song,
            style = MaterialTheme.typography.titleMedium,
            color = if (isCurrent) palette.accent else palette.onBackground,
        )
        Text(
            text = song.artist.ifBlank { stringResource(R.string.unknown_artist) },
            style = MaterialTheme.typography.bodySmall,
            color = palette.onBackgroundVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** An artist's avatar: real artwork from the artist's tracks, in a circle. */
@Composable
internal fun ArtistAvatar(group: LocalGroup, modifier: Modifier) {
    val art = group.coverArt()
    Box(modifier.clip(CircleShape).thumbnailBorder(CircleShape)) {
        CoverPlaceholder(Icons.Rounded.Person, Modifier.fillMaxSize(), iconFraction = 0.5f)
        if (art != null) {
            AsyncImage(
                model = rememberLocalThumbModel(art, 256),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ArtistRow(
    group: LocalGroup,
    palette: ArtworkPalette,
    selected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onMore: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(selectionFill(selected))
            .longPressMenuClickable(
                onClick = onClick,
                onLongClick = onLongPress,
                liftPadding = PaddingValues(horizontal = PAGE_GUTTER),
            )
            .padding(start = PAGE_GUTTER, end = if (selecting) PAGE_GUTTER else 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtistAvatar(group, Modifier.size(52.dp))
        Spacer(Modifier.width(16.dp))
        GroupLabels(
            title = group.title,
            subtitle = pluralStringResource(R.plurals.song_count_plural, group.songs.size, group.songs.size),
            palette = palette,
            modifier = Modifier.weight(1f),
        )
        RowTrailingAction(selected = selected, selecting = selecting, palette = palette, onMore = onMore)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ArtistGridCard(
    group: LocalGroup,
    palette: ArtworkPalette,
    selected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(CARD_SHAPE)
            .background(selectionFill(selected))
            .longPressMenuClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            ArtistAvatar(group, Modifier.fillMaxWidth(0.88f).aspectRatio(1f))
            GridCardCornerAction(
                selected = selected,
                selecting = selecting,
                onMore = onMore,
                modifier = Modifier.align(Alignment.TopEnd).padding(2.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = group.title,
            style = MaterialTheme.typography.titleMedium,
            color = palette.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Text(
            text = pluralStringResource(R.plurals.song_count_plural, group.songs.size, group.songs.size),
            style = MaterialTheme.typography.bodySmall,
            color = palette.onBackgroundVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * "Artist · 12 songs", or "Playlist · 40 songs" — a playlist's tracks are off
 * forty different releases, so the kind of thing it is says more than any one
 * of their artists would.
 */
@Composable
private fun LocalGroup.albumSubtitle(): String {
    val count = pluralStringResource(R.plurals.song_count_plural, songs.size, songs.size)
    return when {
        LocalGroups.isDirectory(browseId) -> if (subtitle.isNotBlank()) "$subtitle · $count" else count
        type == BrowseType.PLAYLIST -> "${stringResource(R.string.playlist)} · $count"
        subtitle.isNotBlank() && subtitle != title -> "$subtitle · $count"
        else -> count
    }
}

/**
 * The cover an album/playlist/artist/folder row or card shows: the group's own, else
 * any local track artwork across its songs, else — for a remote track — embedded art.
 */
@Composable
internal fun LocalGroup.coverArt(includeRemoteFallback: Boolean = true): String? {
    val negativeRev by LocalArtwork.negativeCacheRevision.collectAsStateWithLifecycle()
    thumbnailUrl?.takeIf { it.isNotBlank() && !LocalArtwork.isKnownMissing(it) }?.let { return it }
    val localBest = remember(songs, negativeRev) { LocalGroups.bestCover(songs) }
    if (localBest != null) return localBest
    if (!includeRemoteFallback) return null
    return rememberRemoteGroupArtworkUrl(songs)
}

internal fun LocalGroup.usesFourTileCollage(): Boolean =
    (OfflinePlaylists.isOfflinePlaylist(browseId) &&
        !OfflinePlaylists.isLikedPage(browseId) &&
        OfflinePlaylists.get(browseId)?.customCoverUrl() == null) ||
        LocalGroups.isDirectory(browseId)

@Composable
internal fun rememberLocalThumbModel(url: String?, px: Int): Any? {
    if (url == null || LocalArtwork.isKnownMissing(url)) return null
    val isLocalCover = url.startsWith("localcover:")
    val resolved = if (isLocalCover) url else url.artworkAt(px)
    return rememberCompactArtworkRequest(resolved, px, opaque = isLocalCover)
}

private fun LocalGroup.placeholderIcon(): ImageVector = when {
    OfflinePlaylists.isLikedPage(browseId) -> Icons.Rounded.Favorite
    LocalGroups.isDirectory(browseId) -> Icons.Rounded.Folder
    type == BrowseType.PLAYLIST -> Icons.AutoMirrored.Rounded.QueueMusic
    else -> Icons.Rounded.Album
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AlbumGridCard(
    group: LocalGroup,
    palette: ArtworkPalette,
    selected: Boolean,
    selecting: Boolean,
    /** Handed the group with the cover this card found, so its page opens on the same one. */
    onClick: (LocalGroup) -> Unit,
    onLongPress: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val resolvedArt = rememberLocalGroupArtwork(group)
    val collage = resolvedArt.collageCovers
    val art = resolvedArt.singleCover
    val isLikedOffline = OfflinePlaylists.isLikedPage(group.browseId)
    Column(
        modifier = modifier
            .clip(CARD_SHAPE)
            .background(selectionFill(selected))
            .longPressMenuClickable(onClick = { onClick(group.copy(thumbnailUrl = art)) }, onLongClick = onLongPress)
            .padding(4.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(CARD_SHAPE)
                .thumbnailBorder(CARD_SHAPE),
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
                        modifier = Modifier.size(44.dp),
                    )
                }
                collage.size >= 4 -> ArtworkCollageSleeve(
                    covers = collage,
                    decodePx = 192,
                    modifier = Modifier.fillMaxSize(),
                    fallback = {
                        CoverPlaceholder(group.placeholderIcon(), Modifier.fillMaxSize())
                    },
                )
                else -> {
                    CoverPlaceholder(group.placeholderIcon(), Modifier.fillMaxSize())
                    if (art != null) {
                        AsyncImage(
                            model = rememberLocalThumbModel(art, 256),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
            GridCardCornerAction(
                selected = selected,
                selecting = selecting,
                onMore = onMore,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = group.title,
            style = MaterialTheme.typography.titleMedium,
            color = palette.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = group.albumSubtitle(),
            style = MaterialTheme.typography.bodySmall,
            color = palette.onBackgroundVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AlbumRow(
    group: LocalGroup,
    palette: ArtworkPalette,
    selected: Boolean,
    selecting: Boolean,
    onClick: (LocalGroup) -> Unit,
    onLongPress: () -> Unit,
    onMore: () -> Unit,
) {
    val resolvedArt = rememberLocalGroupArtwork(group)
    val collage = resolvedArt.collageCovers
    val art = resolvedArt.singleCover
    val isLikedOffline = OfflinePlaylists.isLikedPage(group.browseId)
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(selectionFill(selected))
            .longPressMenuClickable(
                onClick = { onClick(group.copy(thumbnailUrl = art)) },
                onLongClick = onLongPress,
                liftPadding = PaddingValues(horizontal = PAGE_GUTTER),
            )
            .padding(start = PAGE_GUTTER, end = if (selecting) PAGE_GUTTER else 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp).clip(shape).thumbnailBorder(shape)) {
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
                        modifier = Modifier.size(24.dp),
                    )
                }
                collage.size >= 4 -> ArtworkCollageSleeve(
                    covers = collage,
                    decodePx = 128,
                    modifier = Modifier.fillMaxSize(),
                    fallback = {
                        CoverPlaceholder(group.placeholderIcon(), Modifier.fillMaxSize(), iconFraction = 0.46f)
                    },
                )
                else -> {
                    CoverPlaceholder(group.placeholderIcon(), Modifier.fillMaxSize(), iconFraction = 0.46f)
                    if (art != null) {
                        AsyncImage(
                            model = rememberLocalThumbModel(art, 160),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(16.dp))
        GroupLabels(
            title = group.title,
            subtitle = group.albumSubtitle(),
            palette = palette,
            modifier = Modifier.weight(1f),
        )
        RowTrailingAction(selected = selected, selecting = selecting, palette = palette, onMore = onMore)
    }
}

@Composable
private fun RowTrailingAction(
    selected: Boolean,
    selecting: Boolean,
    palette: ArtworkPalette,
    onMore: () -> Unit,
) {
    if (selecting) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = if (selected) stringResource(R.string.selected) else null,
            tint = if (selected) MaterialTheme.colorScheme.primary else palette.onBackgroundVariant.copy(alpha = 0.28f),
            modifier = Modifier.size(22.dp),
        )
    } else {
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
    }
}

@Composable
private fun GridCardCornerAction(
    selected: Boolean,
    selecting: Boolean,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (selecting) {
        if (selected) {
            Box(
                modifier = modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = stringResource(R.string.selected),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    } else {
        Box(
            modifier = modifier
                .size(48.dp)
                .menuAnchor()
                .clickable(onClick = onMore),
            contentAlignment = Alignment.TopEnd,
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.local_more_actions),
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun GroupLabels(title: String, subtitle: String, palette: ArtworkPalette, modifier: Modifier) {
    Column(modifier) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = palette.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.onBackgroundVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A chevron, since the row opens a page — or a tick while it is part of the selection. */
@Composable
internal fun TrailingGlyph(selected: Boolean, palette: ArtworkPalette) {
    Icon(
        imageVector = if (selected) Icons.Rounded.CheckCircle else BitChordIcons.ChevronRight,
        contentDescription = if (selected) stringResource(R.string.selected) else null,
        tint = if (selected) MaterialTheme.colorScheme.primary else palette.onBackgroundVariant,
        modifier = Modifier.size(if (selected) 22.dp else 16.dp),
    )
}

/**
 * A Cached songs row's own download button, showing where that track's download
 * stands: tap to save it, a ring while it is queued or saving (tap again to
 * call it off), a tick once it is in Downloads, and a retry after a failure.
 */
@Composable
internal fun RowDownloadButton(song: Song, palette: ArtworkPalette, onDownload: () -> Unit) {
    val active by Downloads.active.collectAsStateWithLifecycle()
    val saved by Downloads.saved.collectAsStateWithLifecycle()
    val state = active[song.videoId]
    val done = state == null && song.videoId in saved
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = !done) {
                when (state) {
                    is DownloadState.Queued, is DownloadState.Running -> Downloads.cancel(song.videoId)
                    else -> onDownload()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when (state) {
            is DownloadState.Queued -> CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = palette.accent,
            )
            is DownloadState.Running -> if (state.fraction > 0f) {
                CircularProgressIndicator(
                    progress = { state.fraction },
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = palette.accent,
                )
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = palette.accent,
                )
            }
            is DownloadState.Failed -> Icon(
                Icons.Rounded.ErrorOutline,
                contentDescription = stringResource(R.string.retry),
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp),
            )
            null -> Icon(
                if (done) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                contentDescription = stringResource(if (done) R.string.downloaded else R.string.download),
                tint = if (done) palette.accent else palette.onBackgroundVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
