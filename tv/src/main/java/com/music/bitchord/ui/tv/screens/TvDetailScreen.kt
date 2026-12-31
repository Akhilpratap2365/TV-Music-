package com.music.bitchord.ui.tv.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.session.MediaController
import com.music.bitchord.data.apple.AppleMusicTvRepository
import com.music.bitchord.data.spotify.SpotifyTvRepository
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.playback.PlayerState
import com.music.bitchord.playback.playSongs
import com.music.bitchord.playback.QueueCoordinator.asQueueEntry
import com.music.bitchord.playback.fromAutoplay
import com.music.bitchord.playback.toMediaItem
import com.music.bitchord.playback.toSong
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.graphics.takeIfKnownArtwork
import com.music.bitchord.ui.tv.components.ProvideTvComfortScrolling
import com.music.bitchord.ui.tv.components.TvActivityIndicator
import com.music.bitchord.ui.tv.components.TvArtwork
import com.music.bitchord.ui.tv.components.TvChromeScrollEffect
import com.music.bitchord.ui.tv.components.TvEmptyState
import com.music.bitchord.ui.tv.components.TvErrorState
import com.music.bitchord.ui.tv.components.TvLockup
import com.music.bitchord.ui.tv.components.TvShelf
import com.music.bitchord.ui.tv.components.TvShelfTitle
import com.music.bitchord.ui.tv.components.TvSongRow
import com.music.bitchord.ui.tv.components.rememberDominantCardColor
import com.music.bitchord.ui.tv.dialogs.TvSongMenu
import com.music.bitchord.ui.tv.theme.TvDimensions
import com.music.bitchord.ui.tv.theme.TvGlass
import com.music.bitchord.ui.tv.theme.TvType
import kotlinx.coroutines.launch

@Composable
fun TvDetailScreen(
    browseId: String,
    initialTitle: String,
    initialSubtitle: String,
    initialThumbnailUrl: String?,
    type: BrowseType,
    viewModel: MainViewModel,
    mediaController: MediaController?,
    playerState: PlayerState,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    onNavigateToNowPlaying: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isApple = AppleMusicTvRepository.isAppleBrowseId(browseId)
    val isSpotify = SpotifyTvRepository.isSpotifyBrowseId(browseId)
    val detailStack by viewModel.detailStack.collectAsState()
    val ytPage = detailStack.lastOrNull { it.browseId == browseId }
    val appleSyncEpoch by AppleMusicTvRepository.syncEpoch.collectAsState()
    val spotifySyncEpoch by SpotifyTvRepository.syncEpoch.collectAsState()
    var applePage by remember(browseId) { mutableStateOf<DetailPage?>(null) }
    var spotifyPage by remember(browseId) { mutableStateOf<DetailPage?>(null) }
    var externalReloadTick by remember(browseId) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var menuSong by remember { mutableStateOf<Song?>(null) }

    val reopen: () -> Unit = {
        if (isApple || isSpotify) {
            externalReloadTick++
        } else {
            viewModel.openDetail(browseId, initialTitle, initialSubtitle, initialThumbnailUrl, type)
        }
    }

    LaunchedEffect(browseId, appleSyncEpoch, spotifySyncEpoch, externalReloadTick) {
        if (isApple) {
            if (applePage == null) {
                applePage = DetailPage(
                    browseId = browseId,
                    title = initialTitle,
                    subtitle = initialSubtitle,
                    thumbnailUrl = initialThumbnailUrl,
                    songs = UiState.Loading,
                    type = type,
                )
            }
            applePage = AppleMusicTvRepository.loadDetail(
                browseId = browseId,
                fallbackTitle = initialTitle,
                fallbackSubtitle = initialSubtitle,
                fallbackThumbnail = initialThumbnailUrl,
                type = type,
            ).fold(
                onSuccess = { it },
                onFailure = {
                    DetailPage(
                        browseId = browseId,
                        title = initialTitle,
                        subtitle = initialSubtitle,
                        thumbnailUrl = initialThumbnailUrl,
                        songs = UiState.Error(it.message ?: "Unable to load Apple Music page."),
                        type = type,
                    )
                },
            )
        } else if (isSpotify) {
            if (spotifyPage == null) {
                spotifyPage = DetailPage(
                    browseId = browseId,
                    title = initialTitle,
                    subtitle = initialSubtitle,
                    thumbnailUrl = initialThumbnailUrl,
                    songs = UiState.Loading,
                    type = type,
                )
            }
            spotifyPage = SpotifyTvRepository.loadDetail(
                browseId = browseId,
                fallbackTitle = initialTitle,
                fallbackSubtitle = initialSubtitle,
                fallbackThumbnail = initialThumbnailUrl,
                type = type,
            ).fold(
                onSuccess = { it },
                onFailure = {
                    DetailPage(
                        browseId = browseId,
                        title = initialTitle,
                        subtitle = initialSubtitle,
                        thumbnailUrl = initialThumbnailUrl,
                        songs = UiState.Error(it.message ?: "Unable to load Spotify page."),
                        type = type,
                    )
                },
            )
        } else if (ytPage == null) {
            viewModel.openDetail(browseId, initialTitle, initialSubtitle, initialThumbnailUrl, type)
        }
    }

    val page = when {
        isApple -> applePage
        isSpotify -> spotifyPage
        else -> ytPage
    }

    val playWithShuffle: (List<Song>, Int, Boolean) -> Unit = { songs, index, enableShuffle ->
        scope.launch {
            val c = mediaController ?: return@launch
            if (songs.isEmpty()) return@launch
            if (enableShuffle) com.music.bitchord.playback.QueueShuffle.enableForNextQueue()
            val safeIndex = index.coerceIn(songs.indices)
            val isAppleQueue = isApple || songs.any { AppleMusicTvRepository.isAppleSong(it) }
            val isSpotifyQueue = !isAppleQueue && (isSpotify || songs.any { SpotifyTvRepository.isSpotifySong(it) })
            val isExternalQueue = isAppleQueue || isSpotifyQueue
            val shuffleExternal = isExternalQueue && (enableShuffle || com.music.bitchord.playback.QueueShuffle.enabled.value) && songs.size > 1
            val externalOrderedSongs = if (shuffleExternal) {
                buildList(songs.size) {
                    add(songs[safeIndex])
                    addAll(songs.filterIndexed { i, _ -> i != safeIndex }.shuffled())
                }
            } else {
                songs
            }
            val externalStartIndex = if (shuffleExternal) 0 else safeIndex
            val (readySongs, readyIndex) = when {
                isAppleQueue -> AppleMusicTvRepository.resolvePlayableQueue(externalOrderedSongs, externalStartIndex)
                isSpotifyQueue -> SpotifyTvRepository.resolvePlayableQueue(externalOrderedSongs, externalStartIndex)
                else -> songs to safeIndex
            }
            if (readySongs.isEmpty()) return@launch
            val currentTimeline = (0 until c.mediaItemCount).map { idx ->
                c.getMediaItemAt(idx).toSong()
            }
            val sourceTitle = page?.title?.ifBlank { initialTitle } ?: initialTitle
            val contextSource = com.music.bitchord.playback.QueueSource(
                title = sourceTitle,
                type = com.music.bitchord.data.model.PlaybackSourceType.BROWSE,
                id = browseId,
            )
            val built = com.music.bitchord.playback.QueueCoordinator.buildContextQueue(
                currentTimeline = currentTimeline,
                currentIndex = c.currentMediaItemIndex,
                newContextSongs = readySongs,
                selectedIndex = readyIndex,
                contextSource = contextSource,
            )
            if (built.timeline.isNotEmpty()) {
                val hasRemainingExternal = isExternalQueue && externalOrderedSongs.size > externalStartIndex + 4
                if (hasRemainingExternal) {
                    com.music.bitchord.playback.PlaylistAutoplayGate.beginExternalQueueResolution()
                }
                try {
                    c.playSongs(built.timeline, built.startIndex)
                } catch (t: Throwable) {
                    if (hasRemainingExternal) {
                        com.music.bitchord.playback.PlaylistAutoplayGate.endExternalQueueResolution()
                    }
                    throw t
                }
                if (hasRemainingExternal) {
                    val firstPlayedId = built.timeline.getOrNull(built.startIndex)?.videoId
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
                                    val insertAt = c.mediaItemCount
                                    val items = batch.map { song ->
                                        song.copy(
                                            playbackSource = contextSource.title,
                                            playbackSourceType = contextSource.type,
                                            playbackSourceId = contextSource.id,
                                        ).asQueueEntry(com.music.bitchord.data.model.QueueTier.CONTEXT).toMediaItem()
                                    }
                                    c.addMediaItems(insertAt, items)
                                }
                            }
                            if (isAppleQueue) {
                                AppleMusicTvRepository.resolveRemainingPlayableSongs(externalOrderedSongs, externalStartIndex, onBatchResolved = appendBatch)
                            } else {
                                SpotifyTvRepository.resolveRemainingPlayableSongs(externalOrderedSongs, externalStartIndex, onBatchResolved = appendBatch)
                            }
                        } finally {
                            com.music.bitchord.playback.PlaylistAutoplayGate.endExternalQueueResolution()
                        }
                    }
                }
            }
            onNavigateToNowPlaying()
        }
    }
    val play: (List<Song>, Int) -> Unit = { songs, index -> playWithShuffle(songs, index, false) }
    val shuffle: (List<Song>) -> Unit = { songs ->
        if (songs.isNotEmpty()) playWithShuffle(songs, songs.indices.random(), true)
    }

    if ((page?.type ?: type) == BrowseType.ARTIST) {
        TvArtistContent(
            page = page,
            title = page?.title ?: initialTitle,
            artworkUrl = page?.thumbnailUrl ?: initialThumbnailUrl,
            playingId = playerState.song?.videoId,
            isPlaying = playerState.isPlaying,
            onPlay = play,
            onShuffle = shuffle,
            onSongMenu = { menuSong = it },
            onToggleSubscription = { if (!isApple) viewModel.toggleSubscription(browseId) },
            onRetry = reopen,
            onNavigateToDetail = onNavigateToDetail,
            modifier = modifier,
        )
    } else {
        TvReleaseContent(
            page = page,
            title = page?.title ?: initialTitle,
            subtitle = page?.subtitle ?: initialSubtitle,
            artworkUrl = page?.thumbnailUrl ?: initialThumbnailUrl,
            type = page?.type ?: type,
            playingId = playerState.song?.videoId,
            isPlaying = playerState.isPlaying,
            onPlay = play,
            onShuffle = shuffle,
            onSongMenu = { menuSong = it },
            onRetry = reopen,
            onNavigateToDetail = onNavigateToDetail,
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

@Composable
private fun TvReleaseContent(
    page: DetailPage?,
    title: String,
    subtitle: String,
    artworkUrl: String?,
    type: BrowseType,
    playingId: String?,
    isPlaying: Boolean,
    onPlay: (List<Song>, Int) -> Unit,
    onShuffle: (List<Song>) -> Unit,
    onSongMenu: (Song) -> Unit,
    onRetry: () -> Unit,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val songsState = page?.songs
    val songs = (songsState as? UiState.Success)?.data.orEmpty()
    val suggested = page?.suggestedSongs.orEmpty()
    val numbered = type == BrowseType.ALBUM
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    TvChromeScrollEffect(listState)

    val knownArtworkUrl = artworkUrl.takeIfKnownArtwork()
    val remoteGroupArtwork = com.music.bitchord.ui.components.rememberRemoteGroupArtworkUrl(
        if (knownArtworkUrl == null) songs else emptyList(),
    )
    val effectiveArtworkUrl = knownArtworkUrl ?: remoteGroupArtwork ?: songs.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl

    val tint = animateColorAsState(
        targetValue = rememberDominantCardColor(effectiveArtworkUrl, Color.Transparent),
        animationSpec = tween(500),
        label = "releaseTint",
    )

    ProvideTvComfortScrolling(top = TvDimensions.ContentTop, bottom = 58.dp) {
        LazyColumn(
            state = listState,
            modifier = modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(
                        Brush.verticalGradient(
                            0f to tint.value.copy(alpha = tint.value.alpha * 0.8f),
                            0.75f to Color.Transparent,
                        ),
                    )
                },
            contentPadding = PaddingValues(top = TvDimensions.ContentTop + 5.dp, bottom = 45.dp),
        ) {
            item(key = "header") {
                TvReleaseHeader(
                    title = title,
                    subtitle = subtitle,
                    artworkUrl = effectiveArtworkUrl,
                    summary = songs.summary(),
                    description = page?.description,
                    canPlay = songs.isNotEmpty(),
                    onPlay = { com.music.bitchord.playback.QueueShuffle.disableForNextQueue(); onPlay(songs, 0) },
                    onShuffle = { onShuffle(songs) },
                    onActionsFocused = { scope.launch { listState.animateScrollToItem(0) } },
                )
            }

            when (songsState) {
                null, UiState.Loading -> item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) {
                        TvActivityIndicator()
                    }
                }
                is UiState.Error -> item(key = "error") {
                    TvErrorState(message = songsState.message, onRetry = onRetry, modifier = Modifier.height(224.dp))
                }
                is UiState.Success -> if (songs.isEmpty()) {
                    item(key = "empty") {
                        TvEmptyState(
                            title = "No Songs",
                            message = "There's nothing to play here yet.",
                            modifier = Modifier.height(208.dp),
                        )
                    }
                } else {
                    itemsIndexed(songs, key = { index, song -> "${song.videoId}#$index" }) { index, song ->
                        TvTrackLine(
                            song = song,
                            number = if (numbered) (song.trackNumber?.takeIf { it > 0 } ?: (index + 1)) else null,
                            isCurrent = song.videoId == playingId,
                            isPlaying = isPlaying,
                            divider = index < songs.lastIndex,
                            onClick = { onPlay(songs, index) },
                            onLongClick = { onSongMenu(song) },
                        )
                    }
                }
            }

            if (suggested.isNotEmpty()) {
                item(key = "suggestedTitle") {
                    TvShelfTitle(title = "Suggestions", modifier = Modifier.padding(top = 24.dp, bottom = 6.dp))
                }
                itemsIndexed(suggested, key = { index, song -> "s:${song.videoId}#$index" }) { index, song ->
                    TvTrackLine(
                        song = song,
                        number = null,
                        isCurrent = song.videoId == playingId,
                        isPlaying = isPlaying,
                        divider = index < suggested.lastIndex,
                        onClick = { onPlay(suggested, index) },
                        onLongClick = { onSongMenu(song) },
                    )
                }
            }

            page?.sections?.forEachIndexed { index, shelf ->
                if (shelf.items.isEmpty()) return@forEachIndexed
                item(key = "section#$index") {
                    TvShelf(
                        title = shelf.title,
                        items = shelf.items,
                        key = { it.videoId ?: it.browseId ?: it.title },
                        modifier = Modifier.padding(top = 21.dp),
                    ) { item ->
                        TvLockup(
                            title = item.title,
                            subtitle = item.subtitle,
                            artworkUrl = item.thumbnailUrl,
                            circle = item.browseId?.let { it.startsWith("UC") || it.startsWith("am:artist:") } == true,
                            width = 131.dp,
                            onClick = { openShelfItem(item, { song -> onPlay(listOf(song), 0) }, onNavigateToDetail) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TvReleaseHeader(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    summary: String?,
    description: String?,
    canPlay: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onActionsFocused: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = TvDimensions.SafeMarginHorizontal)
            .padding(bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(32.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        val shape = RoundedCornerShape(10.dp)
        TvArtwork(
            url = artworkUrl,
            px = 512,
            shape = shape,
            modifier = Modifier
                .size(232.dp)
                .shadow(12.dp, shape),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = TvType.LargeTitle.copy(fontSize = 31.sp, lineHeight = 36.sp, fontWeight = FontWeight.W800),
                color = TvGlass.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(5.dp))
                Text(
                    text = subtitle,
                    style = TvType.Body.copy(fontSize = 16.sp, fontWeight = FontWeight.W600),
                    color = TvGlass.AppleRed,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!summary.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(text = summary, style = TvType.Callout, color = TvGlass.TextSecondary, maxLines = 1)
            }
            if (!description.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = description,
                    style = TvType.Callout,
                    color = TvGlass.TextSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 512.dp),
                )
            }
            Spacer(Modifier.height(19.dp))
            TvActionRow(
                canPlay = canPlay,
                onPlay = onPlay,
                onShuffle = onShuffle,
                onFocused = onActionsFocused,
            )
        }
    }
}

@Composable
private fun TvTrackLine(
    song: Song,
    number: Int?,
    isCurrent: Boolean,
    isPlaying: Boolean,
    divider: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(modifier = Modifier.padding(horizontal = TvDimensions.SafeMarginHorizontal - 11.dp)) {
        TvSongRow(
            song = song,
            number = number,
            showArtwork = number == null,
            isCurrent = isCurrent,
            isPlaying = isPlaying,
            onClick = onClick,
            onLongClick = onLongClick,
        )
        if (divider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = if (number != null) 43.dp else 56.dp, end = 11.dp)
                    .height(1.dp)
                    .background(TvGlass.Hairline),
            )
        }
    }
}

private fun List<Song>.summary(): String? {
    if (isEmpty()) return null
    val totalSeconds = sumOf { song ->
        song.durationText
            ?.split(":")
            ?.mapNotNull { it.trim().toLongOrNull() }
            ?.fold(0L) { acc, part -> acc * 60 + part }
            ?: 0L
    }
    val count = if (size == 1) "1 song" else "$size songs"
    val minutes = totalSeconds / 60
    return when {
        totalSeconds <= 0 -> count
        minutes >= 60 -> "$count, ${minutes / 60} hr ${minutes % 60} min"
        else -> "$count, $minutes minutes"
    }
}
