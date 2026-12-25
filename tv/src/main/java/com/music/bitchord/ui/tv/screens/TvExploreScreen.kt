package com.music.bitchord.ui.tv.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.session.MediaController
import com.music.bitchord.data.apple.AppleMusicTvRepository
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.MoodGenreSection
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.settings.TvMusicSource
import com.music.bitchord.data.settings.TvSettings
import com.music.bitchord.playback.playSongs
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.screens.MOOD_CARD_ASPECT
import com.music.bitchord.ui.tv.components.ProvideTvComfortScrolling
import com.music.bitchord.ui.tv.components.TvChromeScrollEffect
import com.music.bitchord.ui.tv.components.TvErrorState
import com.music.bitchord.ui.tv.components.TvMoodCard
import com.music.bitchord.ui.tv.dialogs.TvSongMenu
import com.music.bitchord.ui.tv.theme.TvDimensions
import com.music.bitchord.ui.tv.theme.TvGlass
import com.music.bitchord.ui.tv.theme.TvType
import kotlinx.coroutines.launch

/**
 * Explore: displays moods and genres for the active exclusive music source
 * (YouTube Music or Apple Music). Choosing one opens its charts/playlists as shelves.
 */
@Composable
fun TvExploreScreen(
    viewModel: MainViewModel,
    mediaController: MediaController?,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    onNavigateToNowPlaying: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val musicSource by TvSettings.tvMusicSource.collectAsState()
    if (musicSource == TvMusicSource.APPLE_MUSIC) {
        TvAppleExploreContent(
            viewModel = viewModel,
            mediaController = mediaController,
            onNavigateToDetail = onNavigateToDetail,
            onNavigateToNowPlaying = onNavigateToNowPlaying,
            modifier = modifier,
        )
        return
    }

    val selected by viewModel.selectedMoodGenre.collectAsState()
    val mood = selected
    if (mood == null) {
        val explore by viewModel.explore.collectAsState()
        TvMoodGrid(
            state = explore,
            onCategory = viewModel::openMoodGenre,
            onRetry = { viewModel.loadExplore() },
            modifier = modifier,
        )
    } else {
        BackHandler { viewModel.closeMoodGenre() }
        TvMoodPage(
            mood = mood,
            viewModel = viewModel,
            mediaController = mediaController,
            onNavigateToDetail = onNavigateToDetail,
            onNavigateToNowPlaying = onNavigateToNowPlaying,
            modifier = modifier,
        )
    }
}

@Composable
private fun TvAppleExploreContent(
    viewModel: MainViewModel,
    mediaController: MediaController?,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    onNavigateToNowPlaying: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val storefront by TvSettings.appleMusicStorefront.collectAsState()
    var exploreState by remember { mutableStateOf<UiState<List<MoodGenreSection>>>(UiState.Loading) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var selectedGenre by remember { mutableStateOf<MoodGenre?>(null) }
    var genreShelves by remember { mutableStateOf<UiState<List<HomeShelf>>>(UiState.Loading) }
    var genreReloadTick by remember { mutableIntStateOf(0) }
    var menuSong by remember { mutableStateOf<Song?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(storefront, reloadTick) {
        exploreState = UiState.Loading
        exploreState = AppleMusicTvRepository.loadExplore().fold(
            onSuccess = { UiState.Success(it) },
            onFailure = { UiState.Error(it.message ?: "Unable to load Apple Music genres.") },
        )
    }

    val genre = selectedGenre
    LaunchedEffect(genre, genreReloadTick) {
        if (genre != null) {
            genreShelves = UiState.Loading
            genreShelves = AppleMusicTvRepository.loadGenreShelves(genre.params.orEmpty()).fold(
                onSuccess = { UiState.Success(it) },
                onFailure = { UiState.Error(it.message ?: "Unable to load ${genre.title}.") },
            )
        }
    }

    if (genre == null) {
        TvMoodGrid(
            state = exploreState,
            onCategory = { selectedGenre = it },
            onRetry = { reloadTick++ },
            modifier = modifier,
        )
    } else {
        BackHandler { selectedGenre = null }
        when (val state = genreShelves) {
            UiState.Loading -> TvShelvesLoading(modifier)
            is UiState.Error -> TvErrorState(
                message = state.message,
                onRetry = { genreReloadTick++ },
                modifier = modifier,
            )
            is UiState.Success -> TvShelfFeed(
                shelves = state.data,
                onPlaySong = { song ->
                    scope.launch {
                        val playable = if (AppleMusicTvRepository.isAppleSong(song)) {
                            AppleMusicTvRepository.resolveSingleSong(song) ?: return@launch
                        } else {
                            song
                        }
                        mediaController?.playSongs(listOf(playable), 0)
                        onNavigateToNowPlaying()
                    }
                },
                onSongMenu = { menuSong = it },
                onNavigateToDetail = onNavigateToDetail,
                header = {
                    Text(
                        text = genre.title,
                        style = TvType.LargeTitle,
                        color = TvGlass.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            start = TvDimensions.SafeMarginHorizontal,
                            end = TvDimensions.SafeMarginHorizontal,
                            bottom = 3.dp,
                        ),
                    )
                },
                modifier = modifier,
            )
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
private fun TvMoodGrid(
    state: UiState<List<MoodGenreSection>>,
    onCategory: (MoodGenre) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val gridState = rememberLazyGridState()
    TvChromeScrollEffect(gridState)

    ProvideTvComfortScrolling(top = TvDimensions.ContentTop, bottom = 52.dp) {
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(MOOD_MIN_WIDTH),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = TvDimensions.SafeMarginHorizontal,
            end = TvDimensions.SafeMarginHorizontal,
            top = TvDimensions.ContentTop + 3.dp,
            bottom = 38.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(MOOD_SPACING),
        verticalArrangement = Arrangement.spacedBy(MOOD_SPACING),
    ) {
        when (state) {
            UiState.Loading -> items(16) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(MOOD_CARD_ASPECT)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Color.White.copy(alpha = 0.06f)),
                )
            }
            is UiState.Error -> item(span = { GridItemSpan(maxLineSpan) }) {
                TvErrorState(message = state.message, onRetry = onRetry, modifier = Modifier.padding(top = 48.dp))
            }
            is UiState.Success -> {
                val moods = state.data.flatMap(MoodGenreSection::items).distinctBy { it.browseId to it.params }
                items(moods, key = { "${it.browseId}|${it.params}" }) { item ->
                    TvMoodCard(item = item, onClick = { onCategory(item) })
                }
            }
        }
    }
    }
}

@Composable
private fun TvMoodPage(
    mood: MoodGenre,
    viewModel: MainViewModel,
    mediaController: MediaController?,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    onNavigateToNowPlaying: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shelves by viewModel.moodGenreShelves.collectAsState()
    val scope = rememberCoroutineScope()
    var menuSong by remember { mutableStateOf<Song?>(null) }

    when (val state = shelves) {
        UiState.Loading -> TvShelvesLoading(modifier)
        is UiState.Error -> TvErrorState(
            message = state.message,
            onRetry = { viewModel.openMoodGenre(mood) },
            modifier = modifier,
        )
        is UiState.Success -> TvShelfFeed(
            shelves = state.data,
            onPlaySong = { song ->
                scope.launch { mediaController?.playSongs(listOf(song), 0) }
                onNavigateToNowPlaying()
            },
            onSongMenu = { menuSong = it },
            onNavigateToDetail = onNavigateToDetail,
            header = {
                Text(
                    text = mood.title,
                    style = TvType.LargeTitle,
                    color = TvGlass.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(
                        start = TvDimensions.SafeMarginHorizontal,
                        end = TvDimensions.SafeMarginHorizontal,
                        bottom = 3.dp,
                    ),
                )
            },
            modifier = modifier,
        )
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

/** Floor for a mood/genre card width on 43-inch TV; fits 4-5 balanced columns. */
private val MOOD_MIN_WIDTH = 176.dp
private val MOOD_SPACING = 14.dp
