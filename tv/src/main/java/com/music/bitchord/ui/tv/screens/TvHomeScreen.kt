package com.music.bitchord.ui.tv.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.session.MediaController
import com.music.bitchord.data.apple.AppleMusicTvRepository
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.spotify.SpotifyTvRepository
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.settings.TvMusicSource
import com.music.bitchord.data.settings.TvSettings
import com.music.bitchord.playback.playSongs
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.tv.components.ProvideTvFeedScrolling
import com.music.bitchord.ui.tv.components.TvActivityIndicator
import com.music.bitchord.ui.tv.components.TvCard
import com.music.bitchord.ui.tv.components.TvChromeScrollEffect
import com.music.bitchord.ui.tv.components.TvEmptyState
import com.music.bitchord.ui.tv.components.TvErrorState
import com.music.bitchord.ui.tv.components.TvLockup
import com.music.bitchord.ui.tv.components.TvShelf
import com.music.bitchord.ui.tv.components.TvShelfPlaceholder
import com.music.bitchord.ui.tv.dialogs.TvSongMenu
import com.music.bitchord.ui.tv.theme.TvDimensions
import kotlinx.coroutines.launch

@Composable
fun TvHomeScreen(
    viewModel: MainViewModel,
    mediaController: MediaController?,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    onNavigateToNowPlaying: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val musicSource by TvSettings.tvMusicSource.collectAsState()
    val appleToken by TvSettings.appleMusicUserToken.collectAsState()
    val appleStorefront by TvSettings.appleMusicStorefront.collectAsState()
    val ytHomeState by viewModel.home.collectAsState()
    val loadingMore by viewModel.homeLoadingMore.collectAsState()
    val scope = rememberCoroutineScope()
    var menuSong by remember { mutableStateOf<Song?>(null) }

    val appleSyncEpoch by AppleMusicTvRepository.syncEpoch.collectAsState()
    val appleLocalRecent by AppleMusicTvRepository.localRecentlyPlayed.collectAsState()
    var appleHomeState by remember { mutableStateOf<UiState<List<HomeShelf>>>(UiState.Loading) }
    var appleReloadTick by remember { mutableIntStateOf(0) }

    val spotifyToken by AppSettings.spotifySpdcToken.collectAsState()
    val spotifySyncEpoch by SpotifyTvRepository.syncEpoch.collectAsState()
    val spotifyLocalRecent by SpotifyTvRepository.localRecentlyPlayed.collectAsState()
    val spotifyLiveShelves by SpotifyTvRepository.liveHomeShelves.collectAsState()
    var spotifyHomeState by remember {
        mutableStateOf<UiState<List<HomeShelf>>>(
            spotifyLiveShelves.takeIf { it.isNotEmpty() }?.let { UiState.Success(it) } ?: UiState.Loading,
        )
    }
    var spotifyReloadTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(spotifyLiveShelves) {
        if (spotifyLiveShelves.isNotEmpty()) {
            spotifyHomeState = UiState.Success(spotifyLiveShelves)
        }
    }

    LaunchedEffect(musicSource, appleToken, appleStorefront, appleSyncEpoch, appleReloadTick) {
        if (musicSource == TvMusicSource.APPLE_MUSIC) {
            if (appleHomeState !is UiState.Success) {
                appleHomeState = UiState.Loading
            }
            AppleMusicTvRepository.loadHome().fold(
                onSuccess = { appleHomeState = UiState.Success(it) },
                onFailure = {
                    if (appleHomeState !is UiState.Success) {
                        appleHomeState = UiState.Error(it.message ?: "Unable to load Apple Music Home.")
                    }
                },
            )
        }
    }

    LaunchedEffect(musicSource) {
        if (musicSource == TvMusicSource.YOUTUBE_MUSIC && ytHomeState !is UiState.Success) {
            viewModel.refresh(MainViewModel.Feed.HOME)
        }
    }

    LaunchedEffect(musicSource, spotifyToken, spotifySyncEpoch, spotifyReloadTick) {
        if (musicSource == TvMusicSource.SPOTIFY) {
            if (spotifyHomeState !is UiState.Success) {
                spotifyHomeState = UiState.Loading
            }
            SpotifyTvRepository.loadHome().fold(
                onSuccess = { spotifyHomeState = UiState.Success(it) },
                onFailure = {
                    if (spotifyHomeState !is UiState.Success) {
                        spotifyHomeState = UiState.Error(it.message ?: "Unable to load Spotify Home.")
                    }
                },
            )
        }
    }

    val effectiveSpotifyHomeState = remember(spotifyHomeState, spotifyLocalRecent) {
        val current = spotifyHomeState
        if (current !is UiState.Success || spotifyLocalRecent.isEmpty()) {
            current
        } else {
            val existingRecentIdx = current.data.indexOfFirst { it.title == "Recently Played" }
            val localItems = spotifyLocalRecent.map { song ->
                ShelfItem(
                    title = song.title,
                    subtitle = song.artist,
                    thumbnailUrl = song.thumbnailUrl,
                    videoId = song.videoId,
                    browseId = null,
                )
            }
            val updatedShelves = if (existingRecentIdx >= 0) {
                val existingItems = current.data[existingRecentIdx].items
                val seen = HashSet<String>()
                val merged = (localItems + existingItems).filter { item ->
                    val key = "${item.title.trim().lowercase()}|${item.subtitle.trim().lowercase()}"
                    seen.add(key)
                }.take(25)
                current.data.toMutableList().apply {
                    this[existingRecentIdx] = HomeShelf("Recently Played", merged)
                }
            } else {
                val insertAt = if (current.data.firstOrNull()?.title == "Your Playlists") 1 else 0
                current.data.toMutableList().apply {
                    add(insertAt, HomeShelf("Recently Played", localItems))
                }
            }
            UiState.Success(updatedShelves)
        }
    }

    val effectiveAppleHomeState = remember(appleHomeState, appleLocalRecent) {
        val current = appleHomeState
        if (current !is UiState.Success || appleLocalRecent.isEmpty()) {
            current
        } else {
            val existingRecentIdx = current.data.indexOfFirst { it.title == "Recently Played" }
            val localItems = appleLocalRecent.map { song ->
                ShelfItem(
                    title = song.title,
                    subtitle = song.artist,
                    thumbnailUrl = song.thumbnailUrl,
                    videoId = song.videoId,
                    browseId = null,
                )
            }
            val updatedShelves = if (existingRecentIdx >= 0) {
                val existingItems = current.data[existingRecentIdx].items
                val seen = HashSet<String>()
                val merged = (localItems + existingItems).filter { item ->
                    val key = "${item.title.trim().lowercase()}|${item.subtitle.trim().lowercase()}"
                    seen.add(key)
                }.take(25)
                current.data.toMutableList().apply {
                    this[existingRecentIdx] = HomeShelf("Recently Played", merged)
                }
            } else {
                val insertAt = if (current.data.firstOrNull()?.title?.contains("Playlists") == true) 1 else 0
                current.data.toMutableList().apply {
                    add(insertAt, HomeShelf("Recently Played", localItems))
                }
            }
            UiState.Success(updatedShelves)
        }
    }

    val activeState = when (musicSource) {
        TvMusicSource.APPLE_MUSIC -> effectiveAppleHomeState
        TvMusicSource.SPOTIFY -> effectiveSpotifyHomeState
        TvMusicSource.YOUTUBE_MUSIC -> ytHomeState
    }

    when (val state = activeState) {
        is UiState.Loading -> TvShelvesLoading(modifier)
        is UiState.Error -> TvErrorState(
            message = state.message,
            onRetry = {
                when (musicSource) {
                    TvMusicSource.APPLE_MUSIC -> appleReloadTick++
                    TvMusicSource.SPOTIFY -> spotifyReloadTick++
                    TvMusicSource.YOUTUBE_MUSIC -> viewModel.refresh(MainViewModel.Feed.HOME)
                }
            },
            modifier = modifier,
        )
        is UiState.Success -> {
            if (state.data.isEmpty()) {
                TvEmptyState(
                    title = "Nothing Here Yet",
                    message = when (musicSource) {
                        TvMusicSource.APPLE_MUSIC -> "Sign in to Apple Music in Settings, or check your connection."
                        TvMusicSource.SPOTIFY -> "Sign in to Spotify in Settings (or tap the top-right account icon) to load your playlists, Liked Songs, and suggestions."
                        TvMusicSource.YOUTUBE_MUSIC -> "Sign in from Settings, or check your connection, to see your recommendations."
                    },
                    modifier = modifier,
                )
            } else {
                key(musicSource) {
                TvShelfFeed(
                    shelves = state.data,
                    loadingMore = musicSource == TvMusicSource.YOUTUBE_MUSIC && loadingMore,
                    onNearEnd = if (musicSource == TvMusicSource.YOUTUBE_MUSIC) ({ viewModel.loadMoreHome() }) else null,
                    onPlaySong = { song ->
                        scope.launch {
                            val playable = when {
                                AppleMusicTvRepository.isAppleSong(song) ->
                                    AppleMusicTvRepository.resolveSingleSong(song) ?: return@launch
                                SpotifyTvRepository.isSpotifySong(song) ->
                                    SpotifyTvRepository.resolveSingleSong(song) ?: return@launch
                                else -> {
                                    if (musicSource == TvMusicSource.SPOTIFY) SpotifyTvRepository.recordPlayed(song)
                                    else if (musicSource == TvMusicSource.APPLE_MUSIC) AppleMusicTvRepository.recordPlayed(song)
                                    song
                                }
                            }
                            mediaController?.playSongs(listOf(playable), 0)
                            onNavigateToNowPlaying()
                        }
                    },
                    onSongMenu = { menuSong = it },
                    onNavigateToDetail = onNavigateToDetail,
                    picksFirst = true,
                    modifier = modifier,
                )
                }
            }
        }
    }

    menuSong?.let { song ->
        TvSongMenu(
            song = song,
            viewModel = viewModel,
            mediaController = mediaController,
            onNavigateToDetail = onNavigateToDetail,
            onDismiss = { menuSong = null },
        )
    }
}

/** Placeholder shelves while a feed loads. */
@Composable
internal fun TvShelvesLoading(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = TvDimensions.ContentTop + 6.dp),
        verticalArrangement = Arrangement.spacedBy(TvDimensions.ShelfSpacing),
    ) {
        TvShelfPlaceholder(width = 160.dp, count = 5)
        TvShelfPlaceholder()
    }
}

/**
 * A vertical run of shelves under the tab bar — Home, an Explore category, an
 * artist's releases. With [picksFirst] the first shelf gets the large Top Picks
 * cards; every other shelf is lockups.
 */
@Composable
internal fun TvShelfFeed(
    shelves: List<HomeShelf>,
    onPlaySong: (Song) -> Unit,
    onSongMenu: (Song) -> Unit,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    modifier: Modifier = Modifier,
    picksFirst: Boolean = false,
    loadingMore: Boolean = false,
    onNearEnd: (() -> Unit)? = null,
    header: (@Composable () -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    TvChromeScrollEffect(listState)

    if (onNearEnd != null) {
        val nearEnd by remember(listState) {
            derivedStateOf {
                val info = listState.layoutInfo
                val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
                info.totalItemsCount > 0 && last >= info.totalItemsCount - 3
            }
        }
        LaunchedEffect(nearEnd, shelves.size) { if (nearEnd) onNearEnd() }
    }

    // The first shelf's cards rest just under its title: ContentTop, the title's
    // line, then the row's own top padding. Every focused shelf stops there.
    ProvideTvFeedScrolling(anchor = TvDimensions.ContentTop + 19.dp + 11.dp) {
        LazyColumn(
            state = listState,
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = TvDimensions.ContentTop, bottom = 45.dp),
            verticalArrangement = Arrangement.spacedBy(TvDimensions.ShelfSpacing - 11.dp),
        ) {
            if (header != null) {
                item(key = "header", contentType = "header") { header() }
            }
            itemsIndexed(
                items = shelves,
                key = { index, shelf -> "${shelf.title}#$index" },
                contentType = { index, shelf ->
                    when {
                        picksFirst && index == 0 -> "picks"
                        shelf.isArtistShelf() -> "artists"
                        else -> "lockups"
                    }
                },
            ) { index, shelf ->
                val onItem: (ShelfItem) -> Unit = { item ->
                    openShelfItem(item, onPlaySong, onNavigateToDetail)
                }
                val onItemMenu: (ShelfItem) -> (() -> Unit)? = { item ->
                    item.toSong()?.let { song -> { onSongMenu(song) } }
                }
                when {
                    picksFirst && index == 0 -> TvShelf(
                        title = shelf.title,
                        subtitle = shelf.subtitle.takeIf { it.isNotBlank() },
                        items = shelf.items,
                        key = { it.itemKey() },
                    ) { item ->
                        TvCard(
                            title = item.title,
                            subtitle = item.subtitle,
                            artworkUrl = item.thumbnailUrl,
                            cardWidth = 163.dp,
                            onClick = { onItem(item) },
                            onLongClick = onItemMenu(item),
                        )
                    }
                    shelf.isArtistShelf() -> TvShelf(
                        title = shelf.title,
                        subtitle = shelf.subtitle.takeIf { it.isNotBlank() },
                        items = shelf.items,
                        key = { it.itemKey() },
                    ) { item ->
                        TvLockup(
                            title = item.title,
                            subtitle = null,
                            artworkUrl = item.thumbnailUrl,
                            circle = true,
                            width = 120.dp,
                            onClick = { onItem(item) },
                        )
                    }
                    else -> TvShelf(
                        title = shelf.title,
                        subtitle = shelf.subtitle.takeIf { it.isNotBlank() },
                        items = shelf.items,
                        key = { it.itemKey() },
                    ) { item ->
                        TvLockup(
                            title = item.title,
                            subtitle = item.subtitle,
                            artworkUrl = item.thumbnailUrl,
                            width = 131.dp,
                            onClick = { onItem(item) },
                            onLongClick = onItemMenu(item),
                        )
                    }
                }
            }
            if (loadingMore) {
                item(key = "more", contentType = "more") {
                    Box(modifier = Modifier.fillMaxWidth().padding(19.dp), contentAlignment = Alignment.Center) {
                        TvActivityIndicator()
                    }
                }
            }
        }
    }
}

private fun ShelfItem.itemKey(): String = videoId ?: browseId ?: title

private fun HomeShelf.isArtistShelf(): Boolean =
    items.isNotEmpty() && items.count {
        val id = it.browseId
        id != null && (id.startsWith("UC") || id.startsWith("am:artist:"))
    } * 2 > items.size

internal fun ShelfItem.toSong(): Song? = videoId?.let {
    Song(videoId = it, title = title, artist = subtitle, thumbnailUrl = thumbnailUrl)
}

internal fun browseTypeOf(browseId: String): BrowseType = when {
    browseId.startsWith("am:artist:") -> BrowseType.ARTIST
    browseId.startsWith("am:album:") || browseId.startsWith("am:lib-album:") -> BrowseType.ALBUM
    browseId.startsWith("am:playlist:") || browseId.startsWith("am:lib-playlist:") -> BrowseType.PLAYLIST
    browseId.startsWith("UC") || browseId.startsWith("FEmusic_artist") -> BrowseType.ARTIST
    browseId.startsWith("MPRE") || browseId.startsWith("FEmusic_album") -> BrowseType.ALBUM
    browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RD") || browseId == "LM" -> BrowseType.PLAYLIST
    else -> BrowseType.OTHER
}

internal fun openShelfItem(
    item: ShelfItem,
    onPlaySong: (Song) -> Unit,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
) {
    val song = item.toSong()
    val browseId = item.browseId
    when {
        song != null -> onPlaySong(song)
        browseId != null -> onNavigateToDetail(browseId, item.title, item.subtitle, item.thumbnailUrl, browseTypeOf(browseId))
    }
}
