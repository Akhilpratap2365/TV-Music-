package com.music.bitchord.ui.tv.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.media3.session.MediaController
import com.music.bitchord.data.apple.AppleMusicTvRepository
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.spotify.SpotifyTvRepository
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.LibraryPage
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.settings.TvMusicSource
import com.music.bitchord.data.settings.TvSettings
import com.music.bitchord.playback.PlayerState
import com.music.bitchord.playback.QueueCoordinator.asQueueEntry
import com.music.bitchord.playback.fromAutoplay
import com.music.bitchord.playback.playSongs
import com.music.bitchord.playback.toMediaItem
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.tv.components.TvActivityIndicator
import com.music.bitchord.ui.tv.components.TvButton
import com.music.bitchord.ui.tv.components.ProvideTvComfortScrolling
import com.music.bitchord.ui.tv.components.TvChromePinned
import com.music.bitchord.ui.tv.components.TvEmptyState
import com.music.bitchord.ui.tv.components.TvErrorState
import com.music.bitchord.ui.tv.components.TvListRow
import com.music.bitchord.ui.tv.components.TvLockup
import com.music.bitchord.ui.tv.components.TvSongRow
import com.music.bitchord.ui.tv.dialogs.TvSongMenu
import com.music.bitchord.ui.tv.theme.TvDimensions
import com.music.bitchord.ui.tv.theme.TvGlass
import kotlinx.coroutines.launch

/** One entry in Library's sidebar. [key] survives the library reloading under it. */
private sealed class LibraryCategory(val key: String, val title: String) {
    data object RecentlyPlayed : LibraryCategory("recent", "Recently Played")
    data object Liked : LibraryCategory("liked", "Favorites")
    data object Songs : LibraryCategory("songs", "Songs")
    class Collection(val shelf: HomeShelf) : LibraryCategory("shelf:${shelf.title}", shelf.title)
}

/**
 * Library for the active exclusive music source (YouTube Music OR Apple Music).
 * Local device / USB music is completely removed.
 */
@Composable
fun TvLibraryScreen(
    viewModel: MainViewModel,
    mediaController: MediaController?,
    playerState: PlayerState,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    onNavigateToNowPlaying: () -> Unit,
    onOpenAccount: () -> Unit,
    onOpenAppleMusicAccount: () -> Unit = onOpenAccount,
    onOpenSpotifyAccount: () -> Unit = onOpenAccount,
    modifier: Modifier = Modifier,
) {
    TvChromePinned()
    val musicSource by TvSettings.tvMusicSource.collectAsState()
    val ytSignedIn by viewModel.signedIn.collectAsState()
    val ytLibraryState by viewModel.library.collectAsState()
    val appleToken by TvSettings.appleMusicUserToken.collectAsState()
    val appleSignedIn = appleToken.isNotBlank()
    val spotifyToken by AppSettings.spotifySpdcToken.collectAsState()
    val spotifySignedIn = spotifyToken.isNotBlank()

    val appleSyncEpoch by AppleMusicTvRepository.syncEpoch.collectAsState()
    val appleLocalRecent by AppleMusicTvRepository.localRecentlyPlayed.collectAsState()
    var appleLibraryState by remember { mutableStateOf<UiState<LibraryPage>>(UiState.Loading) }
    var appleRecentState by remember { mutableStateOf<UiState<List<Song>>>(UiState.Loading) }
    var appleReloadTick by remember { mutableIntStateOf(0) }

    val spotifySyncEpoch by SpotifyTvRepository.syncEpoch.collectAsState()
    val spotifyLocalRecent by SpotifyTvRepository.localRecentlyPlayed.collectAsState()
    var spotifyLibraryState by remember { mutableStateOf<UiState<LibraryPage>>(UiState.Loading) }
    var spotifyRecentState by remember { mutableStateOf<UiState<List<Song>>>(UiState.Loading) }
    var spotifyReloadTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(musicSource, appleToken, appleSyncEpoch, appleReloadTick) {
        if (musicSource == TvMusicSource.APPLE_MUSIC && appleToken.isNotBlank()) {
            if (appleLibraryState !is UiState.Success) appleLibraryState = UiState.Loading
            AppleMusicTvRepository.loadLibrary().fold(
                onSuccess = { appleLibraryState = UiState.Success(it) },
                onFailure = {
                    if (appleLibraryState !is UiState.Success) {
                        appleLibraryState = UiState.Error(it.message ?: "Could not load Apple Music library.")
                    }
                },
            )
            if (appleRecentState !is UiState.Success) appleRecentState = UiState.Loading
            AppleMusicTvRepository.loadRecentlyPlayed().fold(
                onSuccess = { appleRecentState = UiState.Success(it) },
                onFailure = {
                    if (appleRecentState !is UiState.Success) {
                        appleRecentState = UiState.Error(it.message ?: "Could not load recently played.")
                    }
                },
            )
        }
    }

    LaunchedEffect(musicSource, spotifyToken, spotifySyncEpoch, spotifyReloadTick) {
        if (musicSource == TvMusicSource.SPOTIFY && spotifyToken.isNotBlank()) {
            if (spotifyLibraryState !is UiState.Success) spotifyLibraryState = UiState.Loading
            SpotifyTvRepository.loadLibrary().fold(
                onSuccess = { spotifyLibraryState = UiState.Success(it) },
                onFailure = {
                    if (spotifyLibraryState !is UiState.Success) {
                        spotifyLibraryState = UiState.Error(it.message ?: "Could not load Spotify library.")
                    }
                },
            )
            if (spotifyRecentState !is UiState.Success) spotifyRecentState = UiState.Loading
            SpotifyTvRepository.loadRecentlyPlayed().fold(
                onSuccess = { spotifyRecentState = UiState.Success(it) },
                onFailure = {
                    if (spotifyRecentState !is UiState.Success) {
                        spotifyRecentState = UiState.Error(it.message ?: "Could not load Spotify recently played.")
                    }
                },
            )
        }
    }

    val isApple = musicSource == TvMusicSource.APPLE_MUSIC
    val isSpotify = musicSource == TvMusicSource.SPOTIFY
    val signedIn = when (musicSource) {
        TvMusicSource.APPLE_MUSIC -> appleSignedIn
        TvMusicSource.SPOTIFY -> spotifySignedIn
        TvMusicSource.YOUTUBE_MUSIC -> ytSignedIn
    }
    val libraryState = when (musicSource) {
        TvMusicSource.APPLE_MUSIC -> appleLibraryState
        TvMusicSource.SPOTIFY -> spotifyLibraryState
        TvMusicSource.YOUTUBE_MUSIC -> ytLibraryState
    }
    val library = (libraryState as? UiState.Success)?.data
    val scope = rememberCoroutineScope()
    var menuSong by remember { mutableStateOf<Song?>(null) }

    val categories = remember(library, signedIn, musicSource) {
        buildList {
            add(LibraryCategory.RecentlyPlayed)
            if (signedIn && library != null) {
                if (library.likedSongs.isNotEmpty()) add(LibraryCategory.Liked)
                if (library.librarySongs.isNotEmpty()) add(LibraryCategory.Songs)
                library.shelves.filter { it.items.isNotEmpty() }.forEach { add(LibraryCategory.Collection(it)) }
            }
        }
    }
    var selectedKey by rememberSaveable(musicSource.id) { mutableStateOf(LibraryCategory.RecentlyPlayed.key) }
    val selected = categories.firstOrNull { it.key == selectedKey } ?: categories.first()

    val play: (List<Song>, Int) -> Unit = { songs, index ->
        scope.launch {
            val c = mediaController ?: return@launch
            if (songs.isEmpty()) return@launch
            val safeIndex = index.coerceIn(songs.indices)
            val isAppleQueue = isApple || songs.any { AppleMusicTvRepository.isAppleSong(it) }
            val isSpotifyQueue = !isAppleQueue && (isSpotify || songs.any { SpotifyTvRepository.isSpotifySong(it) })
            if (isAppleQueue || isSpotifyQueue) {
                val shuffleExternal = com.music.bitchord.playback.QueueShuffle.enabled.value && songs.size > 1
                val orderedSongs = if (shuffleExternal) {
                    buildList(songs.size) {
                        add(songs[safeIndex])
                        addAll(songs.filterIndexed { i, _ -> i != safeIndex }.shuffled())
                    }
                } else {
                    songs
                }
                val startIdxInput = if (shuffleExternal) 0 else safeIndex
                val (resolved, startIdx) = if (isAppleQueue) {
                    AppleMusicTvRepository.resolvePlayableQueue(orderedSongs, startIdxInput)
                } else {
                    SpotifyTvRepository.resolvePlayableQueue(orderedSongs, startIdxInput)
                }
                if (resolved.isNotEmpty()) {
                    val hasRemainingExternal = orderedSongs.size > startIdxInput + 4
                    if (hasRemainingExternal) {
                        com.music.bitchord.playback.PlaylistAutoplayGate.beginExternalQueueResolution()
                    }
                    val taggedResolved = resolved.map {
                        it.copy(playbackSourceType = com.music.bitchord.data.model.PlaybackSourceType.BROWSE)
                    }
                    try {
                        c.playSongs(taggedResolved, startIdx)
                    } catch (t: Throwable) {
                        if (hasRemainingExternal) {
                            com.music.bitchord.playback.PlaylistAutoplayGate.endExternalQueueResolution()
                        }
                        throw t
                    }
                    if (hasRemainingExternal) {
                        val firstPlayedId = taggedResolved.getOrNull(startIdx)?.videoId
                        scope.launch {
                            try {
                                val appendBatch: suspend (List<Song>) -> Unit = { batch ->
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        val currentIds = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }.toSet()
                                        if (firstPlayedId != null && firstPlayedId !in currentIds) return@withContext
                                        val curIdx = c.currentMediaItemIndex.coerceAtLeast(0)
                                        for (rm in c.mediaItemCount - 1 downTo curIdx + 1) {
                                            if (c.getMediaItemAt(rm).fromAutoplay) {
                                                c.removeMediaItem(rm)
                                            }
                                        }
                                        val items = batch.map { song ->
                                            song.copy(playbackSourceType = com.music.bitchord.data.model.PlaybackSourceType.BROWSE)
                                                .asQueueEntry(com.music.bitchord.data.model.QueueTier.CONTEXT)
                                                .toMediaItem()
                                        }
                                        c.addMediaItems(c.mediaItemCount, items)
                                    }
                                }
                                if (isAppleQueue) {
                                    AppleMusicTvRepository.resolveRemainingPlayableSongs(orderedSongs, startIdxInput, onBatchResolved = appendBatch)
                                } else {
                                    SpotifyTvRepository.resolveRemainingPlayableSongs(orderedSongs, startIdxInput, onBatchResolved = appendBatch)
                                }
                            } finally {
                                com.music.bitchord.playback.PlaylistAutoplayGate.endExternalQueueResolution()
                            }
                        }
                    }
                    onNavigateToNowPlaying()
                }
            } else {
                c.playSongs(songs, safeIndex)
                onNavigateToNowPlaying()
            }
        }
    }

    ProvideTvComfortScrolling(top = 24.dp, bottom = 52.dp) {
    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(top = TvDimensions.ContentTop),
    ) {
        LazyColumn(
            modifier = Modifier
                .width(240.dp)
                .fillMaxHeight(),
            contentPadding = PaddingValues(start = TvDimensions.SafeMarginHorizontal - 10.dp, end = 6.dp, bottom = 32.dp, top = 5.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            items(categories, key = { it.key }) { category ->
                TvListRow(
                    title = category.title,
                    resting = if (category.key == selected.key) Color.White.copy(alpha = 0.12f) else Color.Transparent,
                    onFocused = { selectedKey = category.key },
                    onClick = { selectedKey = category.key },
                )
            }
            if (!signedIn) {
                item(key = "signin") {
                    TvListRow(
                        title = when (musicSource) {
                            TvMusicSource.APPLE_MUSIC -> "Sign In to Apple Music…"
                            TvMusicSource.SPOTIFY -> "Sign In to Spotify…"
                            TvMusicSource.YOUTUBE_MUSIC -> "Sign In…"
                        },
                        resting = Color.Transparent,
                        onClick = when (musicSource) {
                            TvMusicSource.APPLE_MUSIC -> onOpenAppleMusicAccount
                            TvMusicSource.SPOTIFY -> onOpenSpotifyAccount
                            TvMusicSource.YOUTUBE_MUSIC -> onOpenAccount
                        },
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        ) {
            if (isApple && !appleSignedIn) {
                TvEmptyState(
                    title = "Connect Apple Music",
                    message = "Sign in to load your Apple Music playlists, favorites, albums, and recently played tracks.",
                    action = { TvButton(text = "Sign In to Apple Music", onClick = onOpenAppleMusicAccount) },
                )
            } else if (isSpotify && !spotifySignedIn) {
                TvEmptyState(
                    title = "Connect Spotify",
                    message = "Sign in to load your Spotify playlists, Liked Songs, albums, artists, and recently played tracks.",
                    action = { TvButton(text = "Sign In to Spotify", onClick = onOpenSpotifyAccount) },
                )
            } else {
                when (selected) {
                    LibraryCategory.RecentlyPlayed -> if (isApple) {
                        val effectiveAppleRecent = remember(appleRecentState, appleLocalRecent) {
                            when (val s = appleRecentState) {
                                is UiState.Success -> UiState.Success(
                                    AppleMusicTvRepository.mergeRecentlyPlayed(appleLocalRecent, s.data),
                                )
                                else -> if (appleLocalRecent.isNotEmpty()) {
                                    UiState.Success(appleLocalRecent)
                                } else {
                                    s
                                }
                            }
                        }
                        when (val state = effectiveAppleRecent) {
                            UiState.Loading -> TvPaneLoading()
                            is UiState.Error -> TvErrorState(message = state.message, onRetry = { appleReloadTick++ })
                            is UiState.Success -> if (state.data.isEmpty()) {
                                TvEmptyState(title = "Nothing Played Yet", message = "Songs you play on Apple Music show up here.")
                            } else {
                                TvLibrarySongs(state.data, playerState.song?.videoId, playerState.isPlaying, play) { menuSong = it }
                            }
                        }
                    } else if (isSpotify) {
                        val effectiveSpotifyRecent = remember(spotifyRecentState, spotifyLocalRecent) {
                            when (val s = spotifyRecentState) {
                                is UiState.Success -> UiState.Success(
                                    SpotifyTvRepository.mergeRecentlyPlayed(spotifyLocalRecent, s.data),
                                )
                                else -> if (spotifyLocalRecent.isNotEmpty()) {
                                    UiState.Success(spotifyLocalRecent)
                                } else {
                                    s
                                }
                            }
                        }
                        when (val state = effectiveSpotifyRecent) {
                            UiState.Loading -> TvPaneLoading()
                            is UiState.Error -> TvErrorState(message = state.message, onRetry = { spotifyReloadTick++ })
                            is UiState.Success -> if (state.data.isEmpty()) {
                                TvEmptyState(title = "Nothing Played Yet", message = "Songs you play on Spotify show up here.")
                            } else {
                                TvLibrarySongs(state.data, playerState.song?.videoId, playerState.isPlaying, play) { menuSong = it }
                            }
                        }
                    } else {
                        TvRecentlyPlayed(
                            viewModel = viewModel,
                            playingId = playerState.song?.videoId,
                            isPlaying = playerState.isPlaying,
                            onPlay = play,
                            onSongMenu = { menuSong = it },
                        )
                    }
                    LibraryCategory.Liked -> TvLibrarySongs(
                        songs = library?.likedSongs.orEmpty(),
                        playingId = playerState.song?.videoId,
                        isPlaying = playerState.isPlaying,
                        onPlay = play,
                        onSongMenu = { menuSong = it },
                    )
                    LibraryCategory.Songs -> TvLibrarySongs(
                        songs = library?.librarySongs.orEmpty(),
                        playingId = playerState.song?.videoId,
                        isPlaying = playerState.isPlaying,
                        onPlay = play,
                        onSongMenu = { menuSong = it },
                    )
                    is LibraryCategory.Collection -> TvLibraryGrid(
                        shelf = selected.shelf,
                        onPlaySong = { play(listOf(it), 0) },
                        onNavigateToDetail = onNavigateToDetail,
                    )
                }

                if (signedIn && selected == LibraryCategory.RecentlyPlayed) {
                    when (val state = libraryState) {
                        is UiState.Error -> TvLibraryBanner(
                            message = state.message,
                            onRetry = {
                                when (musicSource) {
                                    TvMusicSource.APPLE_MUSIC -> appleReloadTick++
                                    TvMusicSource.SPOTIFY -> spotifyReloadTick++
                                    TvMusicSource.YOUTUBE_MUSIC -> viewModel.loadLibrary()
                                }
                            },
                        )
                        else -> Unit
                    }
                }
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

@Composable
private fun TvRecentlyPlayed(
    viewModel: MainViewModel,
    playingId: String?,
    isPlaying: Boolean,
    onPlay: (List<Song>, Int) -> Unit,
    onSongMenu: (Song) -> Unit,
) {
    LaunchedEffect(Unit) { viewModel.loadHistory() }
    val history by viewModel.history.collectAsState()
    when (val state = history) {
        UiState.Loading -> TvPaneLoading()
        is UiState.Error -> TvErrorState(message = state.message, onRetry = { viewModel.loadHistory() })
        is UiState.Success -> if (state.data.isEmpty()) {
            TvEmptyState(title = "Nothing Played Yet", message = "Songs you play show up here.")
        } else {
            TvLibrarySongs(state.data, playingId, isPlaying, onPlay, onSongMenu)
        }
    }
}

@Composable
private fun TvLibrarySongs(
    songs: List<Song>,
    playingId: String?,
    isPlaying: Boolean,
    onPlay: (List<Song>, Int) -> Unit,
    onSongMenu: (Song) -> Unit,
) {
    if (songs.isEmpty()) {
        TvEmptyState(title = "No Songs", message = "There's nothing here yet.")
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = TvDimensions.SafeMarginHorizontal, top = 5.dp, bottom = 38.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        itemsIndexed(songs, key = { index, song -> "${song.videoId}#$index" }) { index, song ->
            TvSongRow(
                song = song,
                isCurrent = song.videoId == playingId,
                isPlaying = isPlaying,
                showArtwork = true,
                onClick = { onPlay(songs, index) },
                onLongClick = { onSongMenu(song) },
            )
        }
    }
}

@Composable
private fun TvLibraryGrid(
    shelf: HomeShelf,
    onPlaySong: (Song) -> Unit,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(120.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 22.dp, end = TvDimensions.SafeMarginHorizontal, top = 11.dp, bottom = 38.dp),
        horizontalArrangement = Arrangement.spacedBy(TvDimensions.CardSpacing),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        items(shelf.items, key = { it.browseId ?: it.videoId ?: it.title }) { item ->
            val artist = item.browseId?.let { it.startsWith("UC") || it.startsWith("am:artist:") } == true
            TvLockup(
                title = item.title,
                subtitle = if (artist) null else item.subtitle,
                artworkUrl = item.thumbnailUrl,
                circle = artist,
                width = 120.dp,
                onClick = { openShelfItem(item, onPlaySong, onNavigateToDetail) },
            )
        }
    }
}

@Composable
private fun TvPaneLoading() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        TvActivityIndicator()
    }
}

/** The library failed to load; Recently Played still works, so this sits at the bottom instead of replacing it. */
@Composable
private fun TvLibraryBanner(message: String, onRetry: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().padding(bottom = 22.dp), contentAlignment = Alignment.BottomCenter) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            androidx.compose.material3.Text(
                text = message,
                style = com.music.bitchord.ui.tv.theme.TvType.Caption,
                color = TvGlass.TextSecondary,
                maxLines = 1,
            )
            TvButton(text = "Reload Library", onClick = onRetry)
        }
    }
}
