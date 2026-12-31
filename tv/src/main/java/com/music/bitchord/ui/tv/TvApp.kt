package com.music.bitchord.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.music.bitchord.data.apple.AppleMusicTvRepository
import com.music.bitchord.data.spotify.SpotifyTvRepository
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.media3.session.MediaController
import com.music.bitchord.R
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.TvMusicSource
import com.music.bitchord.data.settings.TvSettings
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.view.KeyEvent
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.music.bitchord.playback.PlayerDeepLink
import com.music.bitchord.playback.PlayerState
import com.music.bitchord.playback.QueueCoordinator.asQueueEntry
import com.music.bitchord.playback.fromAutoplay
import com.music.bitchord.playback.playSongs
import com.music.bitchord.playback.toMediaItem
import com.music.bitchord.playback.toSong
import com.music.bitchord.ui.MainViewModel
import androidx.media3.common.C
import androidx.media3.common.Player
import com.music.bitchord.ui.tv.auth.TvAuthServer
import com.music.bitchord.ui.tv.auth.TvCommandResult
import com.music.bitchord.ui.tv.auth.TvCommandStatus
import com.music.bitchord.ui.tv.auth.TvRemoteQueueItem
import com.music.bitchord.ui.tv.auth.TvRemoteStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.music.bitchord.ui.tv.components.LocalTvChrome
import com.music.bitchord.ui.tv.components.TvArtwork
import com.music.bitchord.ui.tv.components.TvChrome
import com.music.bitchord.ui.tv.components.TvTabIcon
import com.music.bitchord.ui.tv.components.TvTabPill
import com.music.bitchord.ui.tv.components.rememberDominantCardColor
import com.music.bitchord.ui.tv.components.tvClick
import com.music.bitchord.ui.tv.components.tvLift
import com.music.bitchord.ui.tv.components.tvPlatter
import com.music.bitchord.ui.tv.dialogs.TvAccountDialog
import com.music.bitchord.ui.tv.dialogs.TvAppleMusicSignInDialog
import com.music.bitchord.ui.tv.dialogs.TvPhoneRemoteDialog
import com.music.bitchord.ui.tv.dialogs.TvSpotifySignInDialog
import com.music.bitchord.ui.tv.dialogs.TvUpdateDialog
import com.music.bitchord.ui.tv.display.TvRefreshRateController
import com.music.bitchord.ui.tv.player.TvNowPlayingScreen
import com.music.bitchord.ui.tv.screens.TvDetailScreen
import com.music.bitchord.ui.tv.screens.TvHomeScreen
import com.music.bitchord.ui.tv.screens.TvLibraryScreen
import com.music.bitchord.ui.tv.screens.TvSearchScreen
import com.music.bitchord.ui.tv.screens.TvSettingsScreen
import com.music.bitchord.ui.tv.theme.TvDimensions
import com.music.bitchord.ui.tv.theme.TvGlass
import com.music.bitchord.ui.tv.theme.TvThemeColors
import com.music.bitchord.ui.tv.theme.TvType
import kotlinx.coroutines.delay
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.draw.drawWithCache

/** The tabs of the top bar. Now Playing is a tab too, but it opens the player rather than a page. */
enum class TvDestination(val label: String) {
    HOME("Home"),
    LIBRARY("Library"),
    SEARCH("Search"),
    SETTINGS("Settings"),
}

/** A pushed album, playlist or artist page. */
data class TvDetailRoute(
    val browseId: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val type: BrowseType,
)

typealias TvOpenDetail = (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit

@Composable
fun TvApp(
    viewModel: MainViewModel,
    mediaController: MediaController?,
    playerState: PlayerState,
    modifier: Modifier = Modifier,
) {
    val setupVersionCompleted by TvSettings.tvSetupVersionCompleted.collectAsState()
    var isRunningSetup by remember(setupVersionCompleted) { mutableStateOf(setupVersionCompleted == 0) }
    var isNowPlayingOpen by remember { mutableStateOf(false) }
    val pendingOpenPlayer by PlayerDeepLink.pending.collectAsState()

    // Jump straight to full Now Playing when launched from Google TV's Quick Settings / Dashboard media card.
    LaunchedEffect(pendingOpenPlayer, isRunningSetup, playerState.song) {
        if (pendingOpenPlayer && !isRunningSetup && playerState.song != null) {
            isNowPlayingOpen = true
            PlayerDeepLink.handled()
        }
    }
    val googleAccounts by viewModel.googleAccounts.collectAsState()
    val activeAccountId by viewModel.activeAccountId.collectAsState()
    val activeProfileId by viewModel.activeProfileId.collectAsState()

    // Request 72 fps during Now Playing (lyrics & animations) and variable 24–72 fps while browsing for MEMC.
    LaunchedEffect(isNowPlayingOpen) {
        TvRefreshRateController.setHighMotionScene(isNowPlayingOpen)
    }

    // Track every song that actually plays (including auto-advanced queue tracks, not just the first clicked track)
    // in the active music source's persistent Recently Played list.
    val activeMusicSource by TvSettings.tvMusicSource.collectAsState()
    LaunchedEffect(playerState.song?.videoId, activeMusicSource) {
        val currentSong = playerState.song ?: return@LaunchedEffect
        when (activeMusicSource) {
            TvMusicSource.SPOTIFY -> SpotifyTvRepository.recordPlayed(currentSong)
            TvMusicSource.APPLE_MUSIC -> AppleMusicTvRepository.recordPlayed(currentSong)
            TvMusicSource.YOUTUBE_MUSIC -> Unit
        }
    }

    // Auto-sync Apple Music playlists & favorites every time TV Music+ is opened or resumed.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (AppleMusicTvRepository.isSignedIn) AppleMusicTvRepository.requestSync()
                if (SpotifyTvRepository.isSignedIn) SpotifyTvRepository.requestSync()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Persistent Phone Remote Companion Server: bound to TvApp lifecycle and real MediaController / Activity
    val appContext = LocalContext.current
    val remoteScope = rememberCoroutineScope()
    val latestController by rememberUpdatedState(mediaController)
    val hostActivity = remember(appContext) {
        var ctx: Context? = appContext
        while (ctx is ContextWrapper) {
            if (ctx is Activity) break
            ctx = ctx.baseContext
        }
        ctx as? Activity
    }

    // Publish an immutable playback snapshot without reading positionMs during TvApp composition
    // (reading positionMs directly in TvApp recomposed the entire TV UI tree every tick, causing jitters).
    LaunchedEffect(playerState) {
        snapshotFlow {
            val song = playerState.song
            val upNext = if (playerState.queue.isNotEmpty() && playerState.queueIndex in playerState.queue.indices) {
                playerState.queue.drop(playerState.queueIndex + 1).take(15).mapIndexed { offset, s ->
                    TvRemoteQueueItem(
                        index = playerState.queueIndex + 1 + offset,
                        videoId = s.videoId,
                        title = s.title,
                        artist = s.artist,
                        thumbnailUrl = s.thumbnailUrl,
                    )
                }
            } else {
                emptyList()
            }
            TvRemoteStatus(
                isPlaying = playerState.isPlaying,
                title = song?.title ?: "No Song Playing",
                artist = song?.artist ?: "TV Music+",
                artworkUrl = song?.thumbnailUrl,
                currentPositionMs = (playerState.position.positionMs / 1000L) * 1000L,
                durationMs = playerState.durationMs,
                repeatMode = playerState.repeatMode,
                shuffleEnabled = latestController?.shuffleModeEnabled == true,
                upNext = upNext,
            )
        }.collect { snapshot ->
            TvAuthServer.updatePlaybackStatus(snapshot)
        }
    }

    DisposableEffect(appContext, hostActivity) {
        TvAuthServer.onPlayAction = {
            withContext(Dispatchers.Main) {
                val controller = latestController
                    ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "MediaController not connected")
                if (!controller.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) {
                    return@withContext TvCommandResult(TvCommandStatus.INVALID, "Play command not available")
                }
                controller.play()
                TvCommandResult(TvCommandStatus.EXECUTED)
            }
        }
        TvAuthServer.onPauseAction = {
            withContext(Dispatchers.Main) {
                val controller = latestController
                    ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "MediaController not connected")
                if (!controller.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) {
                    return@withContext TvCommandResult(TvCommandStatus.INVALID, "Pause command not available")
                }
                controller.pause()
                TvCommandResult(TvCommandStatus.EXECUTED)
            }
        }
        TvAuthServer.onPlayPauseAction = {
            withContext(Dispatchers.Main) {
                val controller = latestController
                    ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "MediaController not connected")
                if (!controller.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) {
                    return@withContext TvCommandResult(TvCommandStatus.INVALID, "Play/Pause command not available")
                }
                if (controller.isPlaying) controller.pause() else controller.play()
                TvCommandResult(TvCommandStatus.EXECUTED)
            }
        }
        TvAuthServer.onNextAction = {
            withContext(Dispatchers.Main) {
                val controller = latestController
                    ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "MediaController not connected")
                val canNext = controller.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT) ||
                    controller.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                if (!canNext || !controller.hasNextMediaItem()) {
                    return@withContext TvCommandResult(TvCommandStatus.INVALID, "No next track available")
                }
                controller.seekToNext()
                TvCommandResult(TvCommandStatus.EXECUTED)
            }
        }
        TvAuthServer.onPreviousAction = {
            withContext(Dispatchers.Main) {
                val controller = latestController
                    ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "MediaController not connected")
                val posMs = controller.currentPosition.coerceAtLeast(0L)
                when {
                    posMs > 3_000L && controller.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) -> {
                        controller.seekTo(0L)
                        TvCommandResult(TvCommandStatus.EXECUTED)
                    }
                    controller.hasPreviousMediaItem() &&
                        controller.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM) -> {
                        controller.seekToPreviousMediaItem()
                        TvCommandResult(TvCommandStatus.EXECUTED)
                    }
                    controller.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS) -> {
                        controller.seekToPrevious()
                        TvCommandResult(TvCommandStatus.EXECUTED)
                    }
                    else -> TvCommandResult(TvCommandStatus.INVALID, "No previous track available")
                }
            }
        }
        TvAuthServer.onSeekAction = { targetMs ->
            withContext(Dispatchers.Main) {
                val controller = latestController
                    ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "MediaController not connected")
                if (!controller.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
                    return@withContext TvCommandResult(TvCommandStatus.INVALID, "Seeking is not supported for this track")
                }
                if (controller.isCurrentMediaItemLive) {
                    return@withContext TvCommandResult(TvCommandStatus.INVALID, "Cannot seek inside a live stream")
                }
                val duration = controller.duration
                if (duration == C.TIME_UNSET || duration <= 0L) {
                    return@withContext TvCommandResult(TvCommandStatus.INVALID, "Track duration is unknown")
                }
                controller.seekTo(targetMs.coerceIn(0L, duration))
                TvCommandResult(TvCommandStatus.EXECUTED)
            }
        }
        TvAuthServer.onPlaySongAction = { song ->
            val playable = when {
                AppleMusicTvRepository.isAppleSong(song) ->
                    withContext(Dispatchers.IO) { AppleMusicTvRepository.resolveSingleSong(song) }
                SpotifyTvRepository.isSpotifySong(song) ->
                    withContext(Dispatchers.IO) { SpotifyTvRepository.resolveSingleSong(song) }
                else -> song
            }
            if (playable == null) {
                TvCommandResult(TvCommandStatus.FAILED, "Could not resolve track")
            } else {
                withContext(Dispatchers.Main) {
                    val controller = latestController
                        ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "MediaController not connected")
                    controller.playSongs(listOf(playable), 0)
                    isNowPlayingOpen = true
                    TvCommandResult(TvCommandStatus.EXECUTED)
                }
            }
        }
        TvAuthServer.onPlayQueueAction = { songs, startIndex, shuffle, sourceTitle ->
            if (songs.isEmpty()) {
                TvCommandResult(TvCommandStatus.INVALID, "Empty playlist")
            } else {
                val safeStart = startIndex.coerceIn(songs.indices)
                val isAppleQueue = songs.any { AppleMusicTvRepository.isAppleSong(it) }
                val isSpotifyQueue = !isAppleQueue && songs.any { SpotifyTvRepository.isSpotifySong(it) }
                val isExternalQueue = isAppleQueue || isSpotifyQueue
                val (readySongs, readyStart) = when {
                    isAppleQueue -> withContext(Dispatchers.IO) {
                        AppleMusicTvRepository.resolvePlayableQueue(songs, safeStart)
                    }
                    isSpotifyQueue -> withContext(Dispatchers.IO) {
                        SpotifyTvRepository.resolvePlayableQueue(songs, safeStart)
                    }
                    else -> songs to safeStart
                }
                if (readySongs.isEmpty()) {
                    TvCommandResult(TvCommandStatus.FAILED, "Could not resolve playlist tracks")
                } else {
                    withContext(Dispatchers.Main) {
                        val controller = latestController
                            ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "MediaController not connected")
                        // Phone already sent the exact order (including shuffled order when shuffle=true),
                        // so install the queue in exact order and keep QueueShuffle aligned.
                        com.music.bitchord.playback.QueueShuffle.disableForNextQueue()
                        val tagged = readySongs.map { song ->
                            song.copy(
                                playbackSource = sourceTitle ?: song.playbackSource,
                                playbackSourceType = com.music.bitchord.data.model.PlaybackSourceType.BROWSE,
                            ).asQueueEntry(com.music.bitchord.data.model.QueueTier.CONTEXT)
                        }
                        val hasRemainingExternal = isExternalQueue && songs.size > safeStart + 4
                        if (hasRemainingExternal) {
                            com.music.bitchord.playback.PlaylistAutoplayGate.beginExternalQueueResolution()
                        }
                        try {
                            controller.playSongs(tagged, readyStart.coerceIn(tagged.indices))
                            if (shuffle) {
                                com.music.bitchord.playback.QueueShuffle.setEnabled(true)
                            }
                        } catch (t: Throwable) {
                            if (hasRemainingExternal) {
                                com.music.bitchord.playback.PlaylistAutoplayGate.endExternalQueueResolution()
                            }
                            throw t
                        }
                        if (hasRemainingExternal) {
                            val firstPlayedId = tagged.getOrNull(readyStart.coerceIn(tagged.indices))?.videoId
                            remoteScope.launch {
                                try {
                                    val appendBatch: suspend (List<com.music.bitchord.data.model.Song>) -> Unit = { batch ->
                                        withContext(Dispatchers.Main) {
                                            val active = latestController ?: return@withContext
                                            val currentIds = (0 until active.mediaItemCount).map { active.getMediaItemAt(it).mediaId }.toSet()
                                            if (firstPlayedId != null && firstPlayedId !in currentIds) return@withContext
                                            val curIdx = active.currentMediaItemIndex.coerceAtLeast(0)
                                            for (rm in active.mediaItemCount - 1 downTo curIdx + 1) {
                                                if (active.getMediaItemAt(rm).fromAutoplay) {
                                                    active.removeMediaItem(rm)
                                                }
                                            }
                                            val items = batch.map { song ->
                                                song.copy(
                                                    playbackSource = sourceTitle ?: song.playbackSource,
                                                    playbackSourceType = com.music.bitchord.data.model.PlaybackSourceType.BROWSE,
                                                ).asQueueEntry(com.music.bitchord.data.model.QueueTier.CONTEXT).toMediaItem()
                                            }
                                            active.addMediaItems(active.mediaItemCount, items)
                                        }
                                    }
                                    if (isAppleQueue) {
                                        AppleMusicTvRepository.resolveRemainingPlayableSongs(songs, safeStart, onBatchResolved = appendBatch)
                                    } else {
                                        SpotifyTvRepository.resolveRemainingPlayableSongs(songs, safeStart, onBatchResolved = appendBatch)
                                    }
                                } finally {
                                    com.music.bitchord.playback.PlaylistAutoplayGate.endExternalQueueResolution()
                                }
                            }
                        }
                        isNowPlayingOpen = true
                        TvCommandResult(TvCommandStatus.EXECUTED)
                    }
                }
            }
        }
        TvAuthServer.onPlayNextSongAction = { song ->
            val playable = when {
                AppleMusicTvRepository.isAppleSong(song) ->
                    withContext(Dispatchers.IO) { AppleMusicTvRepository.resolveSingleSong(song) }
                SpotifyTvRepository.isSpotifySong(song) ->
                    withContext(Dispatchers.IO) { SpotifyTvRepository.resolveSingleSong(song) }
                else -> song
            }
            if (playable == null) {
                TvCommandResult(TvCommandStatus.FAILED, "Could not resolve track")
            } else {
                withContext(Dispatchers.Main) {
                    val controller = latestController
                        ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "MediaController not connected")
                    if (controller.mediaItemCount == 0) {
                        controller.playSongs(listOf(playable), 0)
                        isNowPlayingOpen = true
                    } else {
                        val timeline = (0 until controller.mediaItemCount)
                            .map { idx -> controller.getMediaItemAt(idx).toSong() }
                        val at = com.music.bitchord.playback.QueueCoordinator.findUserQueueInsertionIndex(
                            timeline = timeline,
                            currentIndex = controller.currentMediaItemIndex,
                            isNext = true,
                        )
                        val queued = with(com.music.bitchord.playback.QueueCoordinator) {
                            playable.copy(
                                radioName = null,
                                playbackSource = "Queue",
                                playbackSourceType = com.music.bitchord.data.model.PlaybackSourceType.QUEUE,
                                playbackSourceId = null,
                            ).asQueueEntry(com.music.bitchord.data.model.QueueTier.USER_QUEUE)
                        }
                        controller.addMediaItem(at, queued.toMediaItem())
                    }
                    TvCommandResult(TvCommandStatus.EXECUTED)
                }
            }
        }
        TvAuthServer.onAddToQueueSongAction = { song ->
            val playable = when {
                AppleMusicTvRepository.isAppleSong(song) ->
                    withContext(Dispatchers.IO) { AppleMusicTvRepository.resolveSingleSong(song) }
                SpotifyTvRepository.isSpotifySong(song) ->
                    withContext(Dispatchers.IO) { SpotifyTvRepository.resolveSingleSong(song) }
                else -> song
            }
            if (playable == null) {
                TvCommandResult(TvCommandStatus.FAILED, "Could not resolve track")
            } else {
                withContext(Dispatchers.Main) {
                    val controller = latestController
                        ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "MediaController not connected")
                    if (controller.mediaItemCount == 0) {
                        controller.playSongs(listOf(playable), 0)
                        isNowPlayingOpen = true
                    } else {
                        val timeline = (0 until controller.mediaItemCount)
                            .map { idx -> controller.getMediaItemAt(idx).toSong() }
                        val at = com.music.bitchord.playback.QueueCoordinator.findUserQueueInsertionIndex(
                            timeline = timeline,
                            currentIndex = controller.currentMediaItemIndex,
                            isNext = false,
                        )
                        val queued = with(com.music.bitchord.playback.QueueCoordinator) {
                            playable.copy(
                                radioName = null,
                                playbackSource = "Queue",
                                playbackSourceType = com.music.bitchord.data.model.PlaybackSourceType.QUEUE,
                                playbackSourceId = null,
                            ).asQueueEntry(com.music.bitchord.data.model.QueueTier.USER_QUEUE)
                        }
                        controller.addMediaItem(at, queued.toMediaItem())
                    }
                    TvCommandResult(TvCommandStatus.EXECUTED)
                }
            }
        }
        TvAuthServer.onExtraAction = { action ->
            withContext(Dispatchers.Main) {
                when (action) {
                    "shuffle" -> {
                        val controller = latestController
                            ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "MediaController not connected")
                        controller.shuffleModeEnabled = !controller.shuffleModeEnabled
                        TvCommandResult(TvCommandStatus.EXECUTED, if (controller.shuffleModeEnabled) "Shuffle On" else "Shuffle Off")
                    }
                    "repeat" -> {
                        val controller = latestController
                            ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "MediaController not connected")
                        val nextMode = when (controller.repeatMode) {
                            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                            else -> Player.REPEAT_MODE_OFF
                        }
                        controller.repeatMode = nextMode
                        val label = when (nextMode) {
                            Player.REPEAT_MODE_ALL -> "Repeat All"
                            Player.REPEAT_MODE_ONE -> "Repeat One"
                            else -> "Repeat Off"
                        }
                        TvCommandResult(TvCommandStatus.EXECUTED, label)
                    }
                    "vol_up", "vol_down", "vol_mute" -> {
                        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                            ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "Audio service unavailable")
                        val dir = when (action) {
                            "vol_up" -> AudioManager.ADJUST_RAISE
                            "vol_down" -> AudioManager.ADJUST_LOWER
                            else -> AudioManager.ADJUST_TOGGLE_MUTE
                        }
                        runCatching {
                            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
                        }
                        TvCommandResult(TvCommandStatus.EXECUTED)
                    }
                    "toggle_now_playing" -> {
                        isNowPlayingOpen = !isNowPlayingOpen
                        TvCommandResult(TvCommandStatus.EXECUTED)
                    }
                    else -> TvCommandResult(TvCommandStatus.INVALID, "Unknown action")
                }
            }
        }
        TvAuthServer.onQueueEditAction = { op, fromIndex, toIndex ->
            withContext(Dispatchers.Main) {
                val controller = latestController
                    ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "MediaController not connected")
                val count = controller.mediaItemCount
                val current = controller.currentMediaItemIndex
                when (op) {
                    "jump" -> {
                        if (fromIndex !in 0 until count) {
                            return@withContext TvCommandResult(TvCommandStatus.INVALID, "Track no longer in queue")
                        }
                        controller.seekToDefaultPosition(fromIndex)
                        controller.play()
                        TvCommandResult(TvCommandStatus.EXECUTED)
                    }
                    "move" -> {
                        if (fromIndex <= current || toIndex <= current || fromIndex >= count || toIndex >= count || fromIndex == toIndex) {
                            return@withContext TvCommandResult(TvCommandStatus.INVALID, "Cannot shift this track")
                        }
                        controller.moveMediaItem(fromIndex, toIndex)
                        TvCommandResult(TvCommandStatus.EXECUTED)
                    }
                    "remove" -> {
                        if (fromIndex <= current || fromIndex >= count) {
                            return@withContext TvCommandResult(TvCommandStatus.INVALID, "Cannot remove this track")
                        }
                        controller.removeMediaItem(fromIndex)
                        TvCommandResult(TvCommandStatus.EXECUTED)
                    }
                    else -> TvCommandResult(TvCommandStatus.INVALID, "Unknown queue op")
                }
            }
        }
        TvAuthServer.onKeyAction = { action ->
            val keyCode = when (action) {
                "key_up" -> KeyEvent.KEYCODE_DPAD_UP
                "key_down" -> KeyEvent.KEYCODE_DPAD_DOWN
                "key_left" -> KeyEvent.KEYCODE_DPAD_LEFT
                "key_right" -> KeyEvent.KEYCODE_DPAD_RIGHT
                "key_select" -> KeyEvent.KEYCODE_DPAD_CENTER
                "key_back" -> KeyEvent.KEYCODE_BACK
                else -> null
            }
            if (keyCode == null) {
                TvCommandResult(TvCommandStatus.INVALID, "Unknown key action")
            } else {
                withContext(Dispatchers.Main) {
                    val act = hostActivity
                        ?: return@withContext TvCommandResult(TvCommandStatus.UNAVAILABLE, "TV Activity unavailable")
                    act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                    act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                    TvCommandResult(TvCommandStatus.ACCEPTED)
                }
            }
        }

        val startJob = remoteScope.launch {
            TvAuthServer.ensureStarted(context = appContext)
        }

        onDispose {
            startJob.cancel()
            TvAuthServer.updatePlaybackStatus(null)
            TvAuthServer.onPlayAction = null
            TvAuthServer.onPauseAction = null
            TvAuthServer.onPlayPauseAction = null
            TvAuthServer.onNextAction = null
            TvAuthServer.onPreviousAction = null
            TvAuthServer.onSeekAction = null
            TvAuthServer.onPlaySongAction = null
            TvAuthServer.onPlayQueueAction = null
            TvAuthServer.onPlayNextSongAction = null
            TvAuthServer.onAddToQueueSongAction = null
            TvAuthServer.onExtraAction = null
            TvAuthServer.onQueueEditAction = null
            TvAuthServer.onKeyAction = null
            TvAuthServer.stop()
        }
    }

    val initialProfileLocked = remember {
        val profId = viewModel.activeProfileId.value
            ?: viewModel.googleAccounts.value.firstOrNull { it.accountId == viewModel.activeAccountId.value }
                ?.let { acc ->
                    if (acc.profiles.isNotEmpty()) {
                        acc.profiles.firstOrNull { !it.isBrandAccount }?.profileId
                            ?: acc.profiles.firstOrNull()?.profileId
                    } else {
                        "default:${acc.accountId}"
                    }
                }
            ?: viewModel.googleAccounts.value.firstOrNull()?.let { acc ->
                if (acc.profiles.isNotEmpty()) {
                    acc.profiles.firstOrNull { !it.isBrandAccount }?.profileId
                        ?: acc.profiles.firstOrNull()?.profileId
                } else {
                    "default:${acc.accountId}"
                }
            }
        profId != null && TvSettings.isProfileLocked(profId)
    }

    var sessionAuthenticated by remember { mutableStateOf(!initialProfileLocked) }
    var showAccountDialog by remember { mutableStateOf(initialProfileLocked) }
    var showAppleMusicDialog by remember { mutableStateOf(false) }
    var showSpotifyDialog by remember { mutableStateOf(false) }
    var showPhoneRemoteDialog by remember { mutableStateOf(false) }

    val currentActiveProfileId = remember(googleAccounts, activeAccountId, activeProfileId) {
        if (activeProfileId != null) {
            activeProfileId
        } else {
            val account = googleAccounts.firstOrNull { it.accountId == activeAccountId }
                ?: googleAccounts.firstOrNull()
            if (account != null) {
                if (account.profiles.isNotEmpty()) {
                    account.profiles.firstOrNull { !it.isBrandAccount }?.profileId
                        ?: account.profiles.firstOrNull()?.profileId
                } else {
                    "default:${account.accountId}"
                }
            } else {
                null
            }
        }
    }
    val isCurrentProfileLocked = currentActiveProfileId != null && TvSettings.isProfileLocked(currentActiveProfileId)

    LaunchedEffect(isCurrentProfileLocked) {
        if (isCurrentProfileLocked && !sessionAuthenticated) {
            showAccountDialog = true
        }
    }

    // Offered once per launch, and not over first-time setup. Settings'
    // "Software Update" row reopens it after it is dismissed.
    val update by viewModel.updateAvailable.collectAsState()
    var updateDismissed by remember { mutableStateOf(false) }

    val signedIn by viewModel.signedIn.collectAsState()
    LaunchedEffect(signedIn) {
        if (!signedIn) {
            TvSettings.wipeAllPins()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .tvCanvas(playerState.song?.thumbnailUrl),
    ) {
        AnimatedContent(
            targetState = isRunningSetup,
            transitionSpec = { fadeIn(tween(220)).togetherWith(fadeOut(tween(160))) },
            label = "tvAppView",
            modifier = Modifier.fillMaxSize(),
        ) { setup ->
            if (setup) {
                com.music.bitchord.ui.tv.onboarding.TvSetupScreen(
                    viewModel = viewModel,
                    onComplete = { isRunningSetup = false },
                )
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    // The pages stay alive under the player, so closing it comes
                    // back to the same tab, scroll position and focused card.
                    TvMainShell(
                        viewModel = viewModel,
                        mediaController = mediaController,
                        playerState = playerState,
                        covered = isNowPlayingOpen,
                        onOpenNowPlaying = { isNowPlayingOpen = true },
                        onOpenAccount = {
                            sessionAuthenticated = false
                            showAccountDialog = true
                        },
                        onOpenAppleMusicAccount = {
                            showAppleMusicDialog = true
                        },
                        onOpenSpotifyAccount = {
                            showSpotifyDialog = true
                        },
                        onOpenPhoneRemote = {
                            showPhoneRemoteDialog = true
                        },
                        onRunSetupAgain = { isRunningSetup = true },
                    )
                    AnimatedVisibility(
                        visible = isNowPlayingOpen,
                        enter = scaleIn(initialScale = 0.95f, animationSpec = tween(300, easing = FastOutSlowInEasing)) +
                            fadeIn(tween(260, easing = FastOutSlowInEasing)),
                        exit = fadeOut(tween(210, easing = FastOutSlowInEasing)) +
                            scaleOut(targetScale = 0.97f, animationSpec = tween(210, easing = FastOutSlowInEasing)),
                    ) {
                        // The player places its own focus (scrubber or stage).
                        Box(modifier = Modifier.fillMaxSize().focusGroup()) {
                            TvNowPlayingScreen(
                                viewModel = viewModel,
                                mediaController = mediaController,
                                playerState = playerState,
                                onBack = { isNowPlayingOpen = false },
                            )
                        }
                    }
                }
            }
        }

        if (showAccountDialog && !isRunningSetup) {
            TvAccountDialog(
                viewModel = viewModel,
                onDismiss = {
                    sessionAuthenticated = true
                    showAccountDialog = false
                },
                allowPhoneSignIn = false,
            )
        }

        if (showAppleMusicDialog && !isRunningSetup) {
            TvAppleMusicSignInDialog(
                onDismiss = { showAppleMusicDialog = false },
            )
        }

        if (showSpotifyDialog && !isRunningSetup) {
            TvSpotifySignInDialog(
                onDismiss = { showSpotifyDialog = false },
            )
        }
        if (showPhoneRemoteDialog && !isRunningSetup) {
            TvPhoneRemoteDialog(
                onDismiss = { showPhoneRemoteDialog = false },
            )
        }

        val pendingUpdate = update
        if (pendingUpdate != null && !updateDismissed && !isRunningSetup && !showAccountDialog && !showAppleMusicDialog && !showSpotifyDialog && !showPhoneRemoteDialog) {
            TvUpdateDialog(update = pendingUpdate, onDismiss = { updateDismissed = true })
        }
    }
}

/**
 * The screen-filling background: a soft top-to-bottom gradient with a wash of the
 * playing song's artwork colour across the top, as Apple Music tints its canvas.
 * Drawn behind everything in one pass; the tint animates in the draw phase.
 */
@Composable
private fun Modifier.tvCanvas(artworkUrl: String?): Modifier {
    val palette = TvThemeColors.current
    val tintSource = rememberDominantCardColor(
        artworkUrl = if (palette.tintsCanvas) artworkUrl else null,
        defaultColor = palette.canvasTop,
    )
    val tint = animateColorAsState(tintSource, tween(520, easing = FastOutSlowInEasing), label = "canvasTint")
    val top = palette.canvasTop
    val bottom = palette.canvasBottom
    val tintsCanvas = palette.tintsCanvas
    return drawWithCache {
        val baseGradient = Brush.verticalGradient(listOf(top, bottom))
        val radialCenter = Offset(size.width * 0.5f, -size.height * 0.15f)
        val radialRadius = (size.width * 0.75f).coerceAtLeast(1f)
        var cachedTint = Color.Unspecified
        var cachedRadial: Brush? = null
        onDrawBehind {
            drawRect(baseGradient)
            if (tintsCanvas) {
                val currentTint = tint.value
                val radial = if (cachedRadial != null && cachedTint == currentTint) {
                    cachedRadial!!
                } else {
                    cachedTint = currentTint
                    Brush.radialGradient(
                        colors = listOf(currentTint.copy(alpha = 0.55f), Color.Transparent),
                        center = radialCenter,
                        radius = radialRadius,
                    ).also { cachedRadial = it }
                }
                drawRect(radial)
            }
        }
    }
}

@Composable
private fun TvMainShell(
    viewModel: MainViewModel,
    mediaController: MediaController?,
    playerState: PlayerState,
    covered: Boolean,
    onOpenNowPlaying: () -> Unit,
    onOpenAccount: () -> Unit,
    onOpenAppleMusicAccount: () -> Unit,
    onOpenSpotifyAccount: () -> Unit,
    onOpenPhoneRemote: () -> Unit,
    onRunSetupAgain: () -> Unit,
) {
    val chrome = remember { TvChrome() }
    // What had focus when the player opened over this shell; it gets it back on close.
    var focusBeforePlayer by remember { mutableStateOf<FocusRequester?>(null) }
    val openNowPlaying: () -> Unit = {
        focusBeforePlayer = chrome.lastFocused
        onOpenNowPlaying()
    }
    val stateHolder = rememberSaveableStateHolder()
    var destination by remember { mutableStateOf(TvDestination.HOME) }
    val detailStack = remember { mutableStateListOf<TvDetailRoute>() }
    val tabFocus = remember { FocusRequester() }
    var barHasFocus by remember { mutableStateOf(false) }
    // The card each pushed page was opened from, so Back can hand focus back to it.
    val returnFocus = remember { mutableListOf<FocusRequester?>() }

    val musicSource by TvSettings.tvMusicSource.collectAsState()

    // Switching exclusive music source (YouTube Music <-> Apple Music) clears open detail pages cleanly
    // and triggers a fresh Apple Music sync when Apple Music becomes active.
    LaunchedEffect(musicSource) {
        if (detailStack.isNotEmpty()) {
            detailStack.clear()
            returnFocus.clear()
            viewModel.clearDetail()
        }
        chrome.contentScrolled = false
        if (musicSource == TvMusicSource.APPLE_MUSIC && AppleMusicTvRepository.isSignedIn) {
            AppleMusicTvRepository.requestSync()
        } else if (musicSource == TvMusicSource.SPOTIFY && SpotifyTvRepository.isSignedIn) {
            SpotifyTvRepository.requestSync()
        }
    }

    val signedIn by viewModel.signedIn.collectAsState()
    val activeProfileId by viewModel.activeProfileId.collectAsState()
    LaunchedEffect(signedIn, activeProfileId) {
        if (!signedIn) {
            if (detailStack.isNotEmpty()) {
                detailStack.clear()
                returnFocus.clear()
                viewModel.clearDetail()
            }
            chrome.contentScrolled = false
            destination = TvDestination.HOME
        } else if (detailStack.isNotEmpty()) {
            detailStack.clear()
            returnFocus.clear()
            viewModel.clearDetail()
        }
    }

    val select: (TvDestination) -> Unit = { next ->
        if (detailStack.isNotEmpty()) {
            detailStack.clear()
            returnFocus.clear()
            viewModel.clearDetail()
        }
        if (next != destination) {
            chrome.contentScrolled = false
            destination = next
        }
    }
    val openDetail: TvOpenDetail = { browseId, title, subtitle, thumb, type ->
        returnFocus.add(chrome.lastFocused)
        detailStack.add(TvDetailRoute(browseId, title, subtitle, thumb, type))
    }
    val activeDetail = detailStack.lastOrNull()
    val contentFocus = remember { FocusRequester() }
    val detailFocus = remember { FocusRequester() }
    var pendingReturn by remember { mutableStateOf<FocusRequester?>(null) }
    val popDetail: () -> Unit = {
        detailStack.removeAt(detailStack.lastIndex)
        pendingReturn = returnFocus.removeLastOrNull()
        chrome.epoch++
        viewModel.closeDetail()
    }
    // Leaving the last pushed page: put focus back on the card that opened it.
    var hadDetail by remember { mutableStateOf(false) }
    LaunchedEffect(activeDetail == null) {
        if (activeDetail != null) {
            hadDetail = true
            barHasFocus = false
        } else if (hadDetail) {
            hadDetail = false
            delay(16)
            val back = pendingReturn
            pendingReturn = null
            if (back == null || !runCatching { back.requestFocus() }.getOrDefault(false)) {
                runCatching { contentFocus.requestFocus() }
            }
        }
    }

    // tvOS Back: pop a pushed page; otherwise go back up to the tab bar; from
    // there, back to Home; from Home's tab, leave the app.
    BackHandler(enabled = !covered && (activeDetail != null || !barHasFocus || destination != TvDestination.HOME)) {
        when {
            activeDetail != null -> popDetail()
            !barHasFocus -> {
                chrome.scrollToTopRequests++
                runCatching { tabFocus.requestFocus() }
            }
            else -> select(TvDestination.HOME)
        }
    }

    LaunchedEffect(Unit) {
        delay(60)
        runCatching { tabFocus.requestFocus() }
    }
    // The tab bar only ever sits over a page at its top: taking focus sends the
    // page home, rather than leaving the bar floating over scrolled content.
    LaunchedEffect(barHasFocus) {
        if (barHasFocus) chrome.scrollToTopRequests++
    }
    var wasCovered by remember { mutableStateOf(false) }
    LaunchedEffect(covered) {
        if (covered) {
            wasCovered = true
        } else if (wasCovered) {
            wasCovered = false
            delay(40)
            val back = focusBeforePlayer
            focusBeforePlayer = null
            if (back == null || !runCatching { back.requestFocus() }.getOrDefault(false)) {
                runCatching { tabFocus.requestFocus() }
            }
        }
    }

    // The bar floats over pushed pages too, stepping aside as they scroll.
    val barVisible = !chrome.contentScrolled || barHasFocus
    val barProgressState = animateFloatAsState(
        if (barVisible) 1f else 0f,
        tween(240, easing = FastOutSlowInEasing),
        label = "barProgress",
    )
    val shellAlphaState = animateFloatAsState(
        if (covered) 0f else 1f,
        tween(200, easing = FastOutSlowInEasing),
        label = "shellAlpha",
    )
    val basePageAlphaState = animateFloatAsState(
        if (activeDetail == null) 1f else 0f,
        tween(180, easing = FastOutSlowInEasing),
        label = "basePageAlpha",
    )

    CompositionLocalProvider(LocalTvChrome provides chrome) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = shellAlphaState.value }
                .focusProperties { onEnter = { if (covered) cancelFocusChange() } }
                .focusGroup(),
        ) {
            // The tab's page stays composed under a pushed page — smoothly dimmed out
            // and fenced off from focus — so Back lands on the card that pushed it.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = basePageAlphaState.value }
                    .focusProperties { onEnter = { if (detailStack.isNotEmpty()) cancelFocusChange() } }
                    .focusGroup(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        // Down from the tab bar enters the page at its top, never at
                        // a row remembered from further down.
                        .focusRequester(contentFocus)
                        .focusGroup(),
                ) {
                    AnimatedContent(
                        targetState = musicSource to destination,
                        transitionSpec = {
                            fadeIn(tween(220, easing = FastOutSlowInEasing))
                                .togetherWith(fadeOut(tween(150, easing = FastOutSlowInEasing)))
                        },
                        label = "tvTabTransition",
                        modifier = Modifier.fillMaxSize(),
                    ) { (source, dest) ->
                        stateHolder.SaveableStateProvider("${source.id}:${dest.name}") {
                            when (dest) {
                                TvDestination.HOME -> TvHomeScreen(
                                    viewModel = viewModel,
                                    mediaController = mediaController,
                                    onNavigateToDetail = openDetail,
                                    onNavigateToNowPlaying = openNowPlaying,
                                )
                                TvDestination.LIBRARY -> TvLibraryScreen(
                                    viewModel = viewModel,
                                    mediaController = mediaController,
                                    playerState = playerState,
                                    onNavigateToDetail = openDetail,
                                    onNavigateToNowPlaying = openNowPlaying,
                                    onOpenAccount = onOpenAccount,
                                    onOpenAppleMusicAccount = onOpenAppleMusicAccount,
                                    onOpenSpotifyAccount = onOpenSpotifyAccount,
                                )
                                TvDestination.SEARCH -> TvSearchScreen(
                                    viewModel = viewModel,
                                    mediaController = mediaController,
                                    onNavigateToDetail = openDetail,
                                    onNavigateToNowPlaying = openNowPlaying,
                                )
                                TvDestination.SETTINGS -> TvSettingsScreen(
                                    viewModel = viewModel,
                                    mediaController = mediaController,
                                    onOpenAccount = onOpenAccount,
                                    onOpenAppleMusicAccount = onOpenAppleMusicAccount,
                                    onOpenSpotifyAccount = onOpenSpotifyAccount,
                                    onRunSetupAgain = onRunSetupAgain,
                                )
                            }
                        }
                    }
                }
            }

            AnimatedContent(
                targetState = activeDetail,
                transitionSpec = {
                    if (targetState != null) {
                        (fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                            scaleIn(initialScale = 0.975f, animationSpec = tween(240, easing = FastOutSlowInEasing)))
                            .togetherWith(fadeOut(tween(160, easing = FastOutSlowInEasing)))
                    } else {
                        fadeIn(tween(160, easing = FastOutSlowInEasing))
                            .togetherWith(
                                fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                                    scaleOut(targetScale = 0.98f, animationSpec = tween(180, easing = FastOutSlowInEasing)),
                            )
                    }
                },
                label = "tvDetailTransition",
                modifier = Modifier.fillMaxSize(),
            ) { detail ->
                if (detail != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .focusRequester(detailFocus)
                            .focusGroup(),
                    ) {
                        TvDetailScreen(
                            browseId = detail.browseId,
                            initialTitle = detail.title,
                            initialSubtitle = detail.subtitle,
                            initialThumbnailUrl = detail.thumbnailUrl,
                            type = detail.type,
                            viewModel = viewModel,
                            mediaController = mediaController,
                            playerState = playerState,
                            onNavigateToDetail = openDetail,
                            onNavigateToNowPlaying = openNowPlaying,
                            onBack = popDetail,
                        )
                    }
                }
            }

            TvTopBar(
                destination = destination,
                musicSource = musicSource,
                viewModel = viewModel,
                tabFocus = tabFocus,
                // Down from the bar goes into whatever page is on top.
                contentFocus = if (activeDetail != null) detailFocus else contentFocus,
                onSelect = select,
                onSwitchSource = { TvSettings.toggleTvMusicSource() },
                onOpenNowPlaying = openNowPlaying,
                onOpenPhoneRemote = onOpenPhoneRemote,
                onOpenAccount = {
                    when (musicSource) {
                        TvMusicSource.APPLE_MUSIC -> onOpenAppleMusicAccount()
                        TvMusicSource.SPOTIFY -> onOpenSpotifyAccount()
                        TvMusicSource.YOUTUBE_MUSIC -> onOpenAccount()
                    }
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(10f)
                    .graphicsLayer {
                        val p = barProgressState.value
                        alpha = p
                        translationY = -(1f - p) * 72.dp.toPx()
                    }
                    .onFocusChanged { barHasFocus = it.hasFocus },
            )
        }
    }
}

/**
 * Top navigation bar: active service dark-mode logo + D-pad source switcher on the left,
 * translucent capsule tabs in the center, and active account avatar on the right.
 */
@Composable
private fun TvTopBar(
    destination: TvDestination,
    musicSource: TvMusicSource,
    viewModel: MainViewModel,
    tabFocus: FocusRequester,
    contentFocus: FocusRequester,
    onSelect: (TvDestination) -> Unit,
    onSwitchSource: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    onOpenPhoneRemote: () -> Unit,
    onOpenAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val googleAccounts by viewModel.googleAccounts.collectAsState()
    val activeAccountId by viewModel.activeAccountId.collectAsState()
    val activeProfileId by viewModel.activeProfileId.collectAsState()
    val account by viewModel.account.collectAsState()
    val signedIn by viewModel.signedIn.collectAsState()
    val appleToken by TvSettings.appleMusicUserToken.collectAsState()
    val spotifyToken by AppSettings.spotifySpdcToken.collectAsState()

    val avatarUrl = remember(googleAccounts, activeAccountId, activeProfileId, account, musicSource) {
        if (musicSource != TvMusicSource.YOUTUBE_MUSIC) {
            null
        } else {
            googleAccounts.firstOrNull { it.accountId == activeAccountId }
                ?.profiles?.firstOrNull { it.profileId == activeProfileId }
                ?.avatar
                ?: account?.thumbnailUrl
        }
    }

    // Pages fill the screen from its top edge so they can scroll under this bar,
    // which puts them outside a plain "below" search from a tab. Point Down at them.
    val downToContent = Modifier.focusProperties { down = contentFocus }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 16.dp, start = TvDimensions.SafeMarginHorizontal, end = TvDimensions.SafeMarginHorizontal),
    ) {
        // Active service dark-mode logo + exclusive source switch button right beside it.
        Row(
            modifier = Modifier.align(Alignment.CenterStart),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedContent(
                targetState = musicSource,
                transitionSpec = { fadeIn(tween(180)).togetherWith(fadeOut(tween(140))) },
                label = "activeSourceLogo",
            ) { source ->
                Image(
                    painter = painterResource(
                        when (source) {
                            TvMusicSource.YOUTUBE_MUSIC -> R.drawable.ic_source_yt_music_dark
                            TvMusicSource.APPLE_MUSIC -> R.drawable.ic_source_apple_music_dark
                            TvMusicSource.SPOTIFY -> R.drawable.ic_source_spotify_dark
                        },
                    ),
                    contentDescription = source.label,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .height(22.dp)
                        .widthIn(max = 104.dp),
                )
            }
            TvSourceSwitchButton(
                activeSource = musicSource,
                onClick = onSwitchSource,
                modifier = downToContent,
            )
        }

        TvAvatarButton(
            imageUrl = if (signedIn && musicSource == TvMusicSource.YOUTUBE_MUSIC) avatarUrl else null,
            connectedDot = (musicSource == TvMusicSource.APPLE_MUSIC && appleToken.isNotBlank()) ||
                (musicSource == TvMusicSource.SPOTIFY && spotifyToken.isNotBlank()),
            onClick = onOpenAccount,
            modifier = Modifier.align(Alignment.CenterEnd).then(downToContent),
        )

        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .clip(CircleShape)
                .background(TvGlass.Bar)
                .padding(4.dp)
                .focusRestorer(tabFocus)
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(TvDestination.HOME, TvDestination.LIBRARY).forEach { tab ->
                val interaction = remember { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                LaunchedEffect(focused) {
                    if (focused && destination != tab) {
                        delay(140)
                        onSelect(tab)
                    }
                }
                TvTabPill(
                    label = tab.label,
                    selected = destination == tab,
                    interactionSource = interaction,
                    onClick = { onSelect(tab) },
                    modifier = downToContent.then(if (destination == tab) Modifier.focusRequester(tabFocus) else Modifier),
                )
            }
            TvTabPill(
                label = "Now Playing",
                selected = false,
                modifier = downToContent,
                onClick = onOpenNowPlaying,
            )
            TvTabIcon(
                icon = Icons.Rounded.Search,
                contentDescription = "Search",
                selected = destination == TvDestination.SEARCH,
                onClick = { onSelect(TvDestination.SEARCH) },
                modifier = downToContent.then(if (destination == TvDestination.SEARCH) Modifier.focusRequester(tabFocus) else Modifier),
            )
            TvTabIcon(
                icon = Icons.Rounded.QrCode2,
                contentDescription = "Connect Phone Remote",
                selected = false,
                onClick = onOpenPhoneRemote,
                modifier = downToContent,
            )
            TvTabIcon(
                icon = Icons.Rounded.Settings,
                contentDescription = "Settings",
                selected = destination == TvDestination.SETTINGS,
                onClick = { onSelect(TvDestination.SETTINGS) },
                modifier = downToContent.then(if (destination == TvDestination.SETTINGS) Modifier.focusRequester(tabFocus) else Modifier),
            )
        }
    }
}

/** Theme-matched D-pad pill right beside the active service logo to switch between YouTube Music & Apple Music. */
@Composable
private fun TvSourceSwitchButton(
    activeSource: TvMusicSource,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val tint = if (focused) TvGlass.OnPlatter else TvGlass.TextPrimary
    Row(
        modifier = modifier
            .height(30.dp)
            .tvLift(interaction, CircleShape, focusedScale = 1.08f, elevation = 10.dp)
            .tvPlatter(interaction, resting = TvGlass.Bar)
            .tvClick(interaction, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.SwapHoriz,
            contentDescription = when (activeSource) {
                TvMusicSource.YOUTUBE_MUSIC -> "Switch to Spotify"
                TvMusicSource.SPOTIFY -> "Switch to Apple Music"
                TvMusicSource.APPLE_MUSIC -> "Switch to YouTube Music"
            },
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = "Switch",
            style = TvType.Caption.copy(fontSize = 12.sp),
            color = tint,
            maxLines = 1,
        )
    }
}

/** The account's picture at the bar's trailing edge; opens YouTube Music or Apple Music Account. */
@Composable
private fun TvAvatarButton(
    imageUrl: String?,
    connectedDot: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier = modifier
            .size(34.dp)
            .tvLift(interaction, CircleShape, focusedScale = 1.14f, elevation = 8.dp)
            .tvPlatter(interaction, resting = TvGlass.Fill)
            .tvClick(interaction, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (imageUrl.isNullOrBlank()) {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = "Account",
                tint = if (focused) TvGlass.OnPlatter else if (connectedDot) TvGlass.AppleRed else TvGlass.TextSecondary,
                modifier = Modifier.size(19.dp),
            )
        } else {
            TvArtwork(url = imageUrl, px = 256, shape = CircleShape, modifier = Modifier.fillMaxSize())
        }
    }
}

/** The TV Music+ app icon mark, used in setup, settings, and about. */
@Composable
fun TvAppMark(modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 96.dp) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.225f))
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_tv_music_plus_logo),
            contentDescription = "TV Music+",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
