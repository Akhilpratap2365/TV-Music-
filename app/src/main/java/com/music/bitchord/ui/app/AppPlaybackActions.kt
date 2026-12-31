package com.music.bitchord.ui.app

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.session.MediaController
import com.music.bitchord.R
import com.music.bitchord.data.LocalMediaRepository
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.TopPicks
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.InnertubeParser
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.listentogether.partyQueueIndexOf
import com.music.bitchord.data.lyrics.lyricsArtist
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.TopPick
import com.music.bitchord.data.model.TopPickKind
import com.music.bitchord.data.model.TopPickMood
import com.music.bitchord.data.model.TrackMutationTarget
import com.music.bitchord.data.model.durationMillis
import com.music.bitchord.data.model.isUnresolvedSpotify
import com.music.bitchord.data.model.resolveMutationTarget
import com.music.bitchord.data.model.QueueTier
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.LocalMusicScanMode
import com.music.bitchord.data.webdav.WebDavConfig
import com.music.bitchord.data.webdav.WebDavUploads
import com.music.bitchord.download.DownloadTarget
import com.music.bitchord.download.Downloads
import com.music.bitchord.playback.AudioCache
import com.music.bitchord.playback.BoundedQueuePlanner
import com.music.bitchord.playback.LinkRequest
import com.music.bitchord.playback.MusicLink
import com.music.bitchord.playback.MusicOnlyPlayback
import com.music.bitchord.playback.PlayerReads
import com.music.bitchord.playback.QueueCoordinator
import com.music.bitchord.playback.QueueCoordinator.asQueueEntry
import com.music.bitchord.playback.QueueShuffle
import com.music.bitchord.playback.QueueSource
import com.music.bitchord.playback.awaitInitialRestore
import com.music.bitchord.playback.beginRadioQueue
import com.music.bitchord.playback.cast.CastController
import com.music.bitchord.playback.commitRadioQueue
import com.music.bitchord.playback.fromAutoplay
import com.music.bitchord.playback.loadAutoplayTracks
import com.music.bitchord.playback.playBoundedContext
import com.music.bitchord.playback.playSongs
import com.music.bitchord.playback.smart.VersionAudioAligner
import com.music.bitchord.playback.swapToVersion
import com.music.bitchord.playback.toMediaItem
import com.music.bitchord.playback.toSong
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.SearchSource
import com.music.bitchord.ui.components.BrowseTarget
import com.music.bitchord.ui.navigation.AppRoute
import com.music.bitchord.ui.player.MusicVideoEngine
import com.music.bitchord.ui.player.QueueBulkAction
import com.music.bitchord.ui.screens.SPOTIFY_BROWSE_ID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Stable
internal class AppPlaybackActions(
    private val context: Context,
    private val scope: CoroutineScope,
    private val viewModel: MainViewModel,
    private val shell: AppShellState,
    private val signedInState: State<Boolean>,
    private val localOnlyState: State<Boolean>,
    private val likeStatusesState: State<Map<String, LikeStatus>>,
    private val offlineLikedState: State<Set<String>>,
    private val savedCollectionsState: State<Map<String, *>>,
    private val topPicksState: State<List<TopPick>?>,
    private val localMusicScanModeState: State<LocalMusicScanMode>,
    private val reducePlayerMotionState: State<Boolean>,
) {
    var controller: MediaController? = null
    lateinit var player: PlayerReads
    var topDetail: DetailPage? = null
    var detail: DetailPage? = null
    var route: AppRoute? = null
    var selectedMoodGenre: Any? = null
    var visibleTabIds: List<Int> = emptyList()
    var hostOnlyMessage: String = ""
    var removedFromCacheMessage: String = ""
    var queueLabel: String = ""
    var searchLabel: String = ""
    var startDownload: (List<Song>, DownloadTarget?) -> Unit = { _, _ -> }
    var launchMediaPermission: () -> Unit = {}

    fun dismissPlayer() {
        shell.dismissPlayer(reducePlayerMotionState.value)
    }

    fun showHostOnlyNotice() {
        shell.showQueueNotice(hostOnlyMessage)
    }

    fun refusedByHost(): Boolean {
        val locked = ListenTogether.state.value.controlsLocked
        if (locked) showHostOnlyNotice()
        return locked
    }

    fun likeStatusOf(song: Song): LikeStatus =
        when (song.resolveMutationTarget(signedIn = signedInState.value, localOnlyMode = localOnlyState.value)) {
            TrackMutationTarget.OFFLINE -> {
                val key = OfflinePlaylists.likeKey(song)
                if (key != null && key in offlineLikedState.value) LikeStatus.LIKE else LikeStatus.INDIFFERENT
            }
            TrackMutationTarget.YOUTUBE -> likeStatusesState.value[song.videoId] ?: LikeStatus.INDIFFERENT
            TrackMutationTarget.NONE -> LikeStatus.INDIFFERENT
        }

    fun toggleLikeOf(song: Song) {
        when (song.resolveMutationTarget(signedIn = signedInState.value, localOnlyMode = localOnlyState.value)) {
            TrackMutationTarget.OFFLINE -> OfflinePlaylists.toggleLike(song)
            TrackMutationTarget.YOUTUBE -> viewModel.toggleLike(song.videoId, song)
            TrackMutationTarget.NONE -> Unit
        }
    }

    fun downloadIdFor(id: String?): String? =
        id?.let { Downloads.recordIdOf(it) ?: it }?.takeIf { it in savedCollectionsState.value }

    fun togglePlayPause() {
        if (com.music.bitchord.remote.TvRemoteClient.isConnected) {
            com.music.bitchord.remote.TvRemoteClient.sendAction("toggle")
            return
        }
        controller?.let { c ->
            val party = ListenTogether.state.value
            if (party.controlsLocked && !party.playback.isPlaying && !c.isPlaying) {
                showHostOnlyNotice()
            } else if (c.isPlaying) {
                c.pause()
            } else {
                c.play()
            }
        }
    }

    fun uploadToWebDav(songs: List<Song>) {
        scope.launch {
            val summary = WebDavUploads.upload(context, songs)
            if (summary.total > 0) {
                shell.showQueueNotice(
                    context.getString(
                        R.string.webdav_upload_summary,
                        summary.uploaded,
                        summary.skipped,
                        summary.failed,
                    ),
                )
            }
            if (summary.uploaded > 0 && topDetail?.browseId == WebDavConfig.BROWSE_ID) {
                viewModel.reloadLocalDetail(WebDavConfig.BROWSE_ID)
            }
        }
    }

    suspend fun switchToMusicOnly(song: Song, pauseWhileResolving: Boolean) {
        val c = controller ?: return
        val index = c.currentMediaItemIndex
        if (index !in 0 until c.mediaItemCount ||
            c.currentMediaItem?.mediaId != song.videoId ||
            shell.switchingAudioVersion
        ) return

        val resumeAfterResolution = pauseWhileResolving && c.playWhenReady
        shell.switchingAudioVersion = true
        val holdUntilAligned = AppSettings.smartVersionAlignment.value
        if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = true
        if (pauseWhileResolving) c.pause()
        try {
            TrackLog.d("Player", "audio switch requested for '${song.title}'", song.videoId)
            val audio = runCatching { YtMusicRepository.resolveAudio(song) }.getOrNull()
            val stillCurrent = c.currentMediaItemIndex == index &&
                c.currentMediaItem?.mediaId == song.videoId

            if (audio == null || audio.videoId == song.videoId || audio.isVideo) {
                TrackLog.w("Player", "audio switch found no distinct official song", song.videoId)
                if (song.videoId !in shell.missingVersions) shell.missingVersions += song.videoId
                if (stillCurrent) shell.showQueueNotice(context.getString(R.string.no_audio_version))
                if (stillCurrent && resumeAfterResolution) c.play()
                return
            }
            if (!stillCurrent) {
                TrackLog.d("Player", "audio switch discarded; listener changed track", song.videoId)
                return
            }

            shell.convertedFromVideo = song
            shell.convertedAudioId = audio.videoId
            TrackLog.d("Player", "audio switch applying '${audio.title}' (${audio.videoId})", song.videoId)
            val target = audio.copy(
                isVideoOrigin = true,
                queueTier = song.queueTier,
                queueEntryId = song.queueEntryId,
                radioName = song.radioName,
                playbackSource = song.playbackSource,
                playbackSourceType = song.playbackSourceType,
                playbackSourceId = song.playbackSourceId,
            )
            if (!holdUntilAligned ||
                VersionAudioAligner.getCachedOffsetMs(song.videoId, target.videoId) != null ||
                YtMusicRepository.versionTimeMap(song.videoId, target.videoId) != null
            ) {
                shell.optimisticVersionSong = target
            }
            if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = false
            c.swapToVersion(target)
        } finally {
            if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = false
            shell.switchingAudioVersion = false
        }
    }

    suspend fun switchToVideo(song: Song, knownVideo: Song? = null) {
        val c = controller ?: return
        val index = c.currentMediaItemIndex
        fun isCurrent(): Boolean = c.currentMediaItemIndex == index &&
            c.currentMediaItem?.mediaId == song.videoId && c === controller
        if (index !in 0 until c.mediaItemCount || !isCurrent() || shell.switchingAudioVersion) return

        val tapAt = android.os.SystemClock.elapsedRealtime()
        if (song.isVideo && !MusicOnlyPlayback.showsPicture(song.videoId)) {
            MusicOnlyPlayback.keep(song.videoId)
            return
        }
        shell.switchingAudioVersion = true
        try {
            val video = resolveVideoPicture(song, knownVideo)
            if (!isCurrent()) return
            if (video == null) {
                shell.showQueueNotice(context.getString(R.string.no_video_version))
                return
            }
            TrackLog.d("Player", "video match after ${android.os.SystemClock.elapsedRealtime() - tapAt}ms", song.videoId)
            val shown = MusicVideoEngine.showCompanion(
                context, song, video, tapAt, ::isCurrent,
                allowApproximate = true,
                audioLyrics = viewModel.lyricsForVideoAlignment(song.videoId),
            )
            if (!shown && isCurrent()) {
                shell.showQueueNotice(context.getString(R.string.video_picture_unavailable))
            }
        } finally {
            shell.switchingAudioVersion = false
        }
    }

    fun playFrom(
        allSongs: List<Song>,
        allIndex: Int,
        source: QueueSource,
        boundedContext: Boolean = false,
        continuationToken: String? = null,
    ) {
        val isBlockedPlaceholder: (Song) -> Boolean = {
            it.isUnresolvedSpotify && !com.music.bitchord.data.spotify.SpotifyAppRepository.isSpotifySong(it)
        }
        if (allSongs.getOrNull(allIndex)?.let(isBlockedPlaceholder) == true) return
        val hasUnresolved = allSongs.any(isBlockedPlaceholder)
        val songs = if (hasUnresolved) allSongs.filterNot(isBlockedPlaceholder) else allSongs
        val index = if (hasUnresolved) {
            songs.indexOf(allSongs.getOrNull(allIndex)).coerceAtLeast(0)
        } else {
            allIndex.coerceIn(0, (songs.size - 1).coerceAtLeast(0))
        }
        val tappedForTv = songs.getOrNull(index)
        if (com.music.bitchord.remote.TvRemoteClient.isConnected && tappedForTv != null) {
            scope.launch {
                if (songs.size > 1) {
                    val shuffleTv = QueueShuffle.enabled.value
                    val orderedForTv = if (shuffleTv) {
                        buildList(songs.size) {
                            add(songs[index])
                            addAll(songs.filterIndexed { i, _ -> i != index }.shuffled())
                        }
                    } else {
                        songs
                    }
                    val startForTv = if (shuffleTv) 0 else index
                    val firstSong = orderedForTv[startForTv]
                    when {
                        com.music.bitchord.data.spotify.SpotifyAppRepository.isSpotifySong(firstSong) ->
                            com.music.bitchord.data.spotify.SpotifyAppRepository.recordPlayed(firstSong)
                        com.music.bitchord.data.apple.AppleMusicAppRepository.isAppleSong(firstSong) ->
                            com.music.bitchord.data.apple.AppleMusicAppRepository.recordPlayed(firstSong)
                    }
                    com.music.bitchord.remote.TvRemoteClient.playQueueOnTv(
                        songs = orderedForTv,
                        startIndex = startForTv,
                        shuffle = shuffleTv,
                        sourceTitle = source.title,
                    ) { ok ->
                        shell.showQueueNotice(
                            if (ok) "Playing on TV: ${firstSong.title} (${orderedForTv.size} tracks)"
                            else "Could not send playlist to TV",
                        )
                    }
                } else {
                    val resolvedForTv = when {
                        com.music.bitchord.data.spotify.SpotifyAppRepository.isSpotifySong(tappedForTv) -> {
                            com.music.bitchord.data.spotify.SpotifyAppRepository.recordPlayed(tappedForTv)
                            com.music.bitchord.data.spotify.SpotifyAppRepository.resolveSingleSong(tappedForTv) ?: tappedForTv
                        }
                        com.music.bitchord.data.apple.AppleMusicAppRepository.isAppleSong(tappedForTv) -> {
                            com.music.bitchord.data.apple.AppleMusicAppRepository.recordPlayed(tappedForTv)
                            com.music.bitchord.data.apple.AppleMusicAppRepository.resolveSingleSong(tappedForTv) ?: tappedForTv
                        }
                        else -> tappedForTv
                    }
                    com.music.bitchord.remote.TvRemoteClient.playOnTv(resolvedForTv) { ok ->
                        shell.showQueueNotice(
                            if (ok) "Playing on TV: ${resolvedForTv.title}"
                            else "Could not send track to TV",
                        )
                    }
                }
            }
            return
        }
        shell.playRequestGeneration++
        shell.activeRadioSeed = null
        scope.launch {
            if (refusedByHost()) return@launch
            val c = controller ?: return@launch
            val requestGen = shell.playRequestGeneration
            val tappedSong = songs.getOrNull(index)
            val isSpotifyQueue = tappedSong != null && (
                com.music.bitchord.data.spotify.SpotifyAppRepository.isSpotifySong(tappedSong) ||
                    songs.any { com.music.bitchord.data.spotify.SpotifyAppRepository.isSpotifySong(it) }
                )
            val isAppleQueue = !isSpotifyQueue && tappedSong != null && (
                com.music.bitchord.data.apple.AppleMusicAppRepository.isAppleSong(tappedSong) ||
                    songs.any { com.music.bitchord.data.apple.AppleMusicAppRepository.isAppleSong(it) }
                )
            val isExternalPlaylist = isSpotifyQueue || isAppleQueue
            val shuffleExternal = isExternalPlaylist && QueueShuffle.enabled.value && songs.size > 1
            val externalOrderedSongs = if (shuffleExternal) {
                buildList(songs.size) {
                    add(songs[index])
                    addAll(songs.filterIndexed { i, _ -> i != index }.shuffled())
                }
            } else {
                songs
            }
            val externalStartIndex = if (shuffleExternal) 0 else index
            val (resolvedSongs, resolvedIndex) = when {
                isSpotifyQueue -> {
                    com.music.bitchord.data.spotify.SpotifyAppRepository.recordPlayed(tappedSong)
                    com.music.bitchord.data.spotify.SpotifyAppRepository.resolvePlayableQueue(externalOrderedSongs, externalStartIndex)
                }
                isAppleQueue -> {
                    com.music.bitchord.data.apple.AppleMusicAppRepository.recordPlayed(tappedSong)
                    com.music.bitchord.data.apple.AppleMusicAppRepository.resolvePlayableQueue(externalOrderedSongs, externalStartIndex)
                }
                else -> songs to index
            }
            if (resolvedSongs.isEmpty()) {
                shell.showQueueNotice("Couldn't resolve track for playback")
                return@launch
            }
            val currentTimeline = player.queue.takeIf { it.size == c.mediaItemCount }
                ?: (0 until c.mediaItemCount).map { c.getMediaItemAt(it).toSong() }
            val currentIndex = c.currentMediaItemIndex

            if (ListenTogether.state.value.inParty) {
                val selectedSong = resolvedSongs.getOrNull(resolvedIndex) ?: return@launch
                val party = ListenTogether.state.value
                val partyQueue = party.queue.items
                val partyIndex = partyQueueIndexOf(party.queue, party.playback, party.playback.track?.videoId)
                val upcomingPartyTracks = if (partyIndex >= 0) {
                    partyQueue.drop(partyIndex + 1)
                } else {
                    emptyList()
                }
                val timeline = QueueCoordinator.buildPartyPlaybackQueue(
                    tappedSong = selectedSong,
                    source = source,
                    upcomingPartyTracks = upcomingPartyTracks,
                )
                c.playSongs(timeline, 0)
            } else {
                val bounded = !isExternalPlaylist && (boundedContext || resolvedSongs.size > BoundedQueuePlanner.MAX_PHYSICAL_CONTEXT)
                if (bounded && !CastController.state.value.casting) {
                    c.playBoundedContext(resolvedSongs, resolvedIndex, source, continuationToken)
                } else {
                    val result = QueueCoordinator.buildContextQueue(
                        currentTimeline = currentTimeline,
                        currentIndex = currentIndex,
                        newContextSongs = resolvedSongs,
                        selectedIndex = resolvedIndex,
                        contextSource = source,
                    )
                    val hasRemainingExternal = isExternalPlaylist && externalOrderedSongs.size > externalStartIndex + 4
                    if (hasRemainingExternal) {
                        com.music.bitchord.playback.PlaylistAutoplayGate.beginExternalQueueResolution()
                    }
                    try {
                        c.playSongs(result.timeline, result.startIndex)
                    } catch (t: Throwable) {
                        if (hasRemainingExternal) {
                            com.music.bitchord.playback.PlaylistAutoplayGate.endExternalQueueResolution()
                        }
                        throw t
                    }
                    if (hasRemainingExternal) {
                        scope.launch {
                            try {
                                val appendBatch: suspend (List<Song>) -> Unit = { batch ->
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        if (shell.playRequestGeneration != requestGen) return@withContext
                                        val activeController = controller ?: return@withContext
                                        val curIdx = activeController.currentMediaItemIndex.coerceAtLeast(0)
                                        for (rm in activeController.mediaItemCount - 1 downTo curIdx + 1) {
                                            if (activeController.getMediaItemAt(rm).fromAutoplay) {
                                                activeController.removeMediaItem(rm)
                                            }
                                        }
                                        val insertAt = activeController.mediaItemCount
                                        val items = batch.map { song ->
                                            song.copy(playbackSource = source.title, playbackSourceType = source.type, playbackSourceId = source.id).asQueueEntry(QueueTier.CONTEXT).toMediaItem()
                                        }
                                        activeController.addMediaItems(insertAt, items)
                                    }
                                }
                                if (isSpotifyQueue) {
                                    com.music.bitchord.data.spotify.SpotifyAppRepository.resolveRemainingPlayableSongs(
                                        songs = externalOrderedSongs,
                                        startIndex = externalStartIndex,
                                        onBatchResolved = appendBatch,
                                    )
                                } else {
                                    com.music.bitchord.data.apple.AppleMusicAppRepository.resolveRemainingPlayableSongs(
                                        songs = externalOrderedSongs,
                                        startIndex = externalStartIndex,
                                        onBatchResolved = appendBatch,
                                    )
                                }
                            } finally {
                                com.music.bitchord.playback.PlaylistAutoplayGate.endExternalQueueResolution()
                            }
                        }
                    }
                }
            }
        }
    }

    fun play(songs: List<Song>, index: Int) {
        val first = songs.getOrNull(index)
        val source = QueueSource(
            title = first?.playbackSource ?: first?.albumName ?: queueLabel,
            type = first?.playbackSourceType ?: PlaybackSourceType.QUEUE,
            id = first?.playbackSourceId,
        )
        playFrom(songs, index, source)
    }

    private suspend fun resolveExternalSong(song: Song): Song = when {
        com.music.bitchord.data.spotify.SpotifyAppRepository.isSpotifySong(song) -> {
            com.music.bitchord.data.spotify.SpotifyAppRepository.recordPlayed(song)
            com.music.bitchord.data.spotify.SpotifyAppRepository.resolveSingleSong(song) ?: song
        }
        com.music.bitchord.data.apple.AppleMusicAppRepository.isAppleSong(song) -> {
            com.music.bitchord.data.apple.AppleMusicAppRepository.recordPlayed(song)
            com.music.bitchord.data.apple.AppleMusicAppRepository.resolveSingleSong(song) ?: song
        }
        else -> song
    }

    fun playRadio(song: Song, source: QueueSource) {
        if (com.music.bitchord.remote.TvRemoteClient.isConnected) {
            scope.launch {
                val resolved = resolveExternalSong(song)
                com.music.bitchord.remote.TvRemoteClient.playOnTv(resolved) { ok ->
                    shell.showQueueNotice(
                        if (ok) "Playing on TV: ${resolved.title}"
                        else "Could not send track to TV",
                    )
                }
            }
            return
        }
        shell.playRequestGeneration++
        shell.activeRadioSeed = null
        scope.launch {
            if (refusedByHost()) return@launch
            val c = controller ?: return@launch
            val currentTimeline = player.queue.takeIf { it.size == c.mediaItemCount }
                ?: (0 until c.mediaItemCount).map { c.getMediaItemAt(it).toSong() }
            val currentIndex = c.currentMediaItemIndex
            val resolvedSong = resolveExternalSong(song)
            val oneOffQueue = QueueCoordinator.buildOneOffQueue(
                currentTimeline = currentTimeline,
                currentIndex = currentIndex,
                tappedSong = resolvedSong,
                source = source,
            )
            c.playSongs(oneOffQueue, 0)
        }
    }

    fun startRadio(song: Song) {
        if (com.music.bitchord.remote.TvRemoteClient.isConnected) {
            com.music.bitchord.remote.TvRemoteClient.playOnTv(song) { ok ->
                shell.showQueueNotice(
                    if (ok) "Playing on TV: ${song.title}"
                    else "Could not send track to TV",
                )
            }
            return
        }
        val originalController = controller
        if (originalController != null && !refusedByHost()) {
            val request = ++shell.playRequestGeneration
            val originalManualQueue = (0 until originalController.mediaItemCount)
                .map { originalController.getMediaItemAt(it) }
                .filterNot { it.fromAutoplay }
                .map { it.mediaId }
            scope.launch {
                val seed = song.copy(
                    radioName = song.title,
                    playbackSource = song.title,
                    playbackSourceType = PlaybackSourceType.SHARED_LINK,
                    playbackSourceId = song.videoId,
                )
                val related = loadAutoplayTracks(
                    existing = listOf(seed),
                    seedSong = seed,
                    limit = INITIAL_RADIO_TRACKS,
                ).getOrElse {
                    if (request == shell.playRequestGeneration) {
                        Toast.makeText(context, R.string.couldnt_load_tracks, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                if (related.isEmpty()) {
                    if (request == shell.playRequestGeneration) {
                        Toast.makeText(context, R.string.couldnt_load_tracks, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val activeController = controller ?: return@launch
                val activeManualQueue = (0 until activeController.mediaItemCount)
                    .map { activeController.getMediaItemAt(it) }
                    .filterNot { it.fromAutoplay }
                    .map { it.mediaId }
                if (request != shell.playRequestGeneration || activeManualQueue != originalManualQueue) {
                    return@launch
                }
                QueueShuffle.disableForNextQueue(resetsShuffle = true)
                activeController.beginRadioQueue()
                val currentIndex = activeController.currentMediaItemIndex
                val currentItem = activeController.currentMediaItem
                if (currentIndex >= 0 && currentItem?.mediaId == song.videoId) {
                    activeController.addMediaItems(currentIndex + 1, related.map { it.toMediaItem() })
                    val oldTail = currentIndex + 1 + related.size
                    if (oldTail < activeController.mediaItemCount) {
                        activeController.removeMediaItems(oldTail, activeController.mediaItemCount)
                    }
                    if (currentIndex > 0) activeController.removeMediaItems(0, currentIndex)
                    shell.activeRadioSeed = song.videoId to song.title
                } else {
                    shell.activeRadioSeed = null
                    activeController.playSongs(listOf(seed) + related, 0)
                }
                activeController.commitRadioQueue()
                Toast.makeText(
                    context,
                    context.getString(R.string.radio_started, song.title),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    fun openTopPick(pick: TopPick, label: String) {
        val browseId = pick.browseId
        if (pick.kind == TopPickKind.LATEST_RELEASE && browseId != null) {
            viewModel.openDetail(
                browseId = browseId,
                title = pick.title,
                subtitle = pick.artistName.orEmpty(),
                thumbnailUrl = pick.images.firstOrNull(),
            )
        } else if (controller != null && !refusedByHost()) {
            val request = ++shell.playRequestGeneration
            scope.launch {
                val songs = viewModel.topPickQueue(pick).getOrNull().orEmpty()
                if (request != shell.playRequestGeneration) return@launch
                val activeController = controller ?: return@launch
                if (songs.isEmpty()) {
                    Toast.makeText(context, R.string.couldnt_load_tracks, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val sourceId = pick.watch?.playlistId ?: pick.mood?.name
                val station = songs.map {
                    it.copy(
                        radioName = label,
                        playbackSource = label,
                        playbackSourceType = PlaybackSourceType.HOME,
                        playbackSourceId = sourceId,
                    )
                }
                shell.activeRadioSeed = null
                activeController.beginRadioQueue()
                activeController.playSongs(
                    station, 0, pick.radioContinuation, pick.artistName, pick.artistBrowseId,
                )
                activeController.commitRadioQueue()
            }
        }
    }

    fun playMood(mood: TopPickMood, title: String) {
        val hints = topPicksState.value?.firstOrNull { it.kind == TopPickKind.MOOD }?.hints
        openTopPick(
            if (hints != null) TopPicks.moodStation(mood, hints) else TopPicks.moodStation(mood),
            title,
        )
    }

    fun addToQueue(song: Song) {
        if (com.music.bitchord.remote.TvRemoteClient.isConnected) {
            scope.launch {
                val resolved = resolveExternalSong(song)
                com.music.bitchord.remote.TvRemoteClient.addToQueueOnTv(resolved) { ok ->
                    shell.showQueueNotice(
                        if (ok) "Added to TV queue: ${resolved.title}"
                        else "Could not queue track on TV",
                    )
                }
            }
            return
        }
        scope.launch {
            if (refusedByHost()) return@launch
            val c = controller
            if (c != null && c.mediaItemCount == 0) c.awaitInitialRestore()
            if (c == null || c.mediaItemCount == 0) {
                play(listOf(song), 0)
                return@launch
            }
            val inParty = ListenTogether.state.value.inParty
            if (inParty) {
                val upcoming = (c.mediaItemCount - (c.currentMediaItemIndex + 1)).coerceAtLeast(0)
                if (upcoming >= 25) {
                    shell.showQueueNotice(context.getString(R.string.party_queue_full, 25))
                    return@launch
                }
            }
            val at = QueueCoordinator.findUserQueueInsertionIndex(c, isNext = false)
            val queued = song.copy(
                radioName = null,
                playbackSource = queueLabel,
                playbackSourceType = PlaybackSourceType.QUEUE,
                playbackSourceId = null,
            ).asQueueEntry(QueueTier.USER_QUEUE)
            c.addMediaItem(at, queued.toMediaItem())
            recordOnlineQueueIntent(song)
            shell.showQueueNotice(context.getString(R.string.song_added_to_queue))
        }
    }

    fun playNext(song: Song) {
        if (com.music.bitchord.remote.TvRemoteClient.isConnected) {
            scope.launch {
                val resolved = resolveExternalSong(song)
                com.music.bitchord.remote.TvRemoteClient.playNextOnTv(resolved) { ok ->
                    shell.showQueueNotice(
                        if (ok) "Playing next on TV: ${resolved.title}"
                        else "Could not queue track on TV",
                    )
                }
            }
            return
        }
        scope.launch {
            if (refusedByHost()) return@launch
            val c = controller
            if (c != null && c.mediaItemCount == 0) c.awaitInitialRestore()
            if (c == null || c.mediaItemCount == 0) {
                play(listOf(song), 0)
                return@launch
            }
            if (ListenTogether.state.value.inParty) {
                val upcoming = (c.mediaItemCount - (c.currentMediaItemIndex + 1)).coerceAtLeast(0)
                if (upcoming >= 25) {
                    shell.showQueueNotice(context.getString(R.string.party_queue_full, 25))
                    return@launch
                }
            }
            val timeline = player.queue.takeIf { q -> q.size == c.mediaItemCount }
                ?: (0 until c.mediaItemCount).map { idx -> c.getMediaItemAt(idx).toSong() }
            val at = QueueCoordinator.findUserQueueInsertionIndex(
                timeline = timeline,
                currentIndex = c.currentMediaItemIndex,
                isNext = true,
            )
            val queued = song.copy(
                radioName = null,
                playbackSource = queueLabel,
                playbackSourceType = PlaybackSourceType.QUEUE,
                playbackSourceId = null,
            ).asQueueEntry(QueueTier.USER_QUEUE)
            c.addMediaItem(at, queued.toMediaItem())
            recordOnlineQueueIntent(song)
            shell.showQueueNotice(context.getString(R.string.song_will_play_next))
        }
    }

    fun onSongSwipe(song: Song) {
        if (AppSettings.swipeToPlayNext.value) playNext(song) else addToQueue(song)
    }

    fun openByName(
        browseId: String?,
        name: String,
        subtitle: String?,
        type: BrowseType,
        artwork: String? = null,
    ) {
        if (browseId != null) {
            val credit = subtitle ?: context.getString(
                if (type == BrowseType.ARTIST) R.string.artist else R.string.album,
            )
            viewModel.openDetail(browseId, name, credit, artwork, type)
            return
        }
        scope.launch {
            val filter = if (type == BrowseType.ARTIST) {
                SearchFilter.ARTISTS
            } else {
                SearchFilter.ALBUMS
            }
            val query = listOfNotNull(name, subtitle).joinToString(" ")
            val hit = YtMusicRepository.search(query, filter).getOrNull()
                ?.filterIsInstance<SearchResult.Browse>()
                ?.firstOrNull()
                ?.item
            if (hit == null) {
                Toast.makeText(
                    context,
                    context.getString(R.string.couldnt_find, name),
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                viewModel.openDetail(
                    hit.browseId,
                    hit.title,
                    hit.subtitle,
                    hit.thumbnailUrl ?: artwork,
                    hit.type,
                )
            }
        }
    }

    fun queueSongs(songs: List<Song>, next: Boolean) {
        if (songs.isNotEmpty()) {
            scope.launch {
                if (refusedByHost()) return@launch
                val c = controller
                if (c != null && c.mediaItemCount == 0) c.awaitInitialRestore()
                if (c == null || c.mediaItemCount == 0) {
                    play(songs, 0)
                } else {
                    val inParty = ListenTogether.state.value.inParty
                    val toAdd = if (inParty) {
                        val upcoming = (c.mediaItemCount - (c.currentMediaItemIndex + 1)).coerceAtLeast(0)
                        val slotsLeft = (25 - upcoming).coerceAtLeast(0)
                        if (slotsLeft <= 0) {
                            shell.showQueueNotice(context.getString(R.string.party_queue_full, 25))
                            return@launch
                        }
                        songs.take(slotsLeft)
                    } else {
                        songs
                    }
                    val at = QueueCoordinator.findUserQueueInsertionIndex(c, isNext = next)
                    val targetTier = QueueTier.USER_QUEUE
                    c.addMediaItems(
                        at,
                        toAdd.map {
                            it.copy(
                                radioName = null,
                                playbackSource = queueLabel,
                                playbackSourceType = PlaybackSourceType.QUEUE,
                                playbackSourceId = null,
                            ).asQueueEntry(targetTier).toMediaItem()
                        },
                    )
                    val message = context.resources.getQuantityString(
                        if (next) R.plurals.songs_will_play_next else R.plurals.songs_added_to_queue,
                        toAdd.size,
                        toAdd.size,
                    )
                    shell.showQueueNotice(message)
                }
            }
        }
    }

    fun addSongsToQueue(songs: List<Song>) = queueSongs(songs, false)
    fun playSongsNext(songs: List<Song>) = queueSongs(songs, true)

    fun onBrowseLongPress(item: ShelfItem) {
        val id = item.browseId
        val type = id?.let { viewModel.browseTypeOf(it) }
        if (id != null && type != BrowseType.ARTIST) {
            shell.openBrowseMenu(
                BrowseTarget(
                    browseId = id,
                    title = item.title,
                    subtitle = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                    type = type ?: BrowseType.OTHER,
                    downloadId = downloadIdFor(id),
                ),
            )
        }
    }

    fun shelfSong(item: ShelfItem): Song? =
        item.videoId?.let { videoId ->
            Song(
                videoId = videoId,
                title = item.title,
                artist = InnertubeParser.artistFromSubtitle(item.subtitle),
                thumbnailUrl = item.thumbnailUrl,
                isVideo = item.isVideo,
            )
        }

    fun onShelfLongPress(item: ShelfItem) {
        val song = shelfSong(item)
        if (song != null) shell.openSongMenu(song) else onBrowseLongPress(item)
    }

    fun withBrowseSongs(target: BrowseTarget, action: (List<Song>) -> Unit) {
        val stamp: (List<Song>) -> Unit = { songs ->
            action(
                songs.map { song ->
                    song.copy(
                        albumName = if (target.type == BrowseType.ALBUM) {
                            song.albumName ?: target.title
                        } else {
                            song.albumName
                        },
                        playbackSource = target.title,
                        playbackSourceType = PlaybackSourceType.BROWSE,
                        playbackSourceId = target.browseId,
                    )
                },
            )
        }
        when {
            target.songs.isNotEmpty() -> stamp(target.songs)
            target.browseId == null ->
                Toast.makeText(context, context.getString(R.string.no_tracks_here), Toast.LENGTH_SHORT).show()
            else -> viewModel.collectSongs(target.browseId, target.thumbnailUrl) { result ->
                result.fold(
                    onSuccess = stamp,
                    onFailure = {
                        val message = it.message ?: context.getString(R.string.couldnt_load_tracks)
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }

    fun onSearchSourceChange(source: SearchSource) {
        if (source == SearchSource.LIBRARY &&
            localMusicScanModeState.value != LocalMusicScanMode.NOT_CONFIGURED &&
            !LocalMediaRepository.hasStoragePermission(context)
        ) {
            launchMediaPermission()
        }
        viewModel.setSearchSource(source)
    }

    fun onLibraryItemClick(item: ShelfItem) {
        item.browseId?.let { id ->
            if (id == SPOTIFY_BROWSE_ID) {
                viewModel.navigator.push(AppRoute.Spotify)
                return@let
            }
            val scanMode = localMusicScanModeState.value
            val needsPerm = when (id) {
                "local:downloads" -> !LocalMediaRepository.hasStoragePermission(context)
                "local:all" -> scanMode != LocalMusicScanMode.NOT_CONFIGURED &&
                    !LocalMediaRepository.hasStoragePermission(context) &&
                    !(scanMode == LocalMusicScanMode.SPECIFIC_FOLDERS &&
                        AppSettings.localMusicFolders.value.any { it.isTreeUri })
                else -> false
            }
            if (needsPerm) {
                launchMediaPermission()
            }
            viewModel.openDetail(
                browseId = id,
                title = item.title,
                subtitle = item.subtitle,
                thumbnailUrl = item.thumbnailUrl,
            )
        }
    }

    fun downloadFromCache(songs: List<Song>) {
        val cleaned = songs.map { it.copy(downloadFormat = null, localDateAddedSeconds = null) }
        Downloads.preferCachedCopy(cleaned.map { it.videoId })
        startDownload(cleaned, null)
    }

    fun removeFromCache(songs: List<Song>) {
        scope.launch {
            val removed = songs.sumOf { AudioCache.remove(it.videoId) }
            if (removed > 0) shell.showQueueNotice(removedFromCacheMessage)
        }
    }

    fun downloadSong(song: Song) {
        val withDuration = if (song.durationMillis() <= 0L &&
            player.song?.videoId == song.videoId && player.durationMs > 0L
        ) {
            song.copy(durationText = formatDurationText(player.durationMs))
        } else {
            song
        }
        startDownload(listOf(withDuration), null)
    }

    fun openBulkPlaylistPicker(songs: List<Song>) {
        scope.launch { shell.bulkPlaylistPicker.pick(songs) }
    }

    suspend fun performQueueBulkAction(songs: List<Song>, action: QueueBulkAction): Boolean = try {
        when (action) {
            QueueBulkAction.PLAYLIST -> shell.bulkPlaylistPicker.pick(songs)
            QueueBulkAction.DOWNLOAD -> {
                val requested = songs.filter { it.localUri == null }.distinctBy { it.videoId }
                if (requested.isEmpty()) {
                    Toast.makeText(context, R.string.already_downloaded, Toast.LENGTH_SHORT).show()
                } else startDownload(requested, null)
                true
            }
            QueueBulkAction.PLAY_NEXT -> {
                playSongsNext(songs)
                true
            }
            QueueBulkAction.ADD_TO_QUEUE -> {
                addSongsToQueue(songs)
                true
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Toast.makeText(context, R.string.failed, Toast.LENGTH_SHORT).show()
        false
    }

    fun onTabSelected(barIndex: Int) {
        val tabId = visibleTabIds.getOrNull(barIndex)
        if (tabId != null) {
            viewModel.navigator.clear()
            viewModel.closeMoodGenre()
            shell.detailSearching = false
            shell.selectedTab = tabId
            if (tabId == TAB_SEARCH) {
                viewModel.onQueryChange("")
                shell.searchFocusRequested = true
            }
        }
    }

    fun goBack() {
        val defaultTab = if (localOnlyState.value) TAB_LOCAL else TAB_HOME
        val popped = if (route == AppRoute.Explore && detail == null && selectedMoodGenre != null) {
            viewModel.closeMoodGenre()
        } else {
            viewModel.navigator.pop() || viewModel.closeMoodGenre()
        }
        if (!popped) shell.selectedTab = defaultTab
    }
}

@Composable
internal fun AppLyricsLoaderEffect(
    song: Song?,
    durationMs: Long,
    viewModel: MainViewModel,
) {
    val syncedLyricsEnabled by AppSettings.syncedLyrics.collectAsStateWithLifecycle()
    val lyricsSources by AppSettings.lyricsSources.collectAsStateWithLifecycle()
    val lyricsSourceOrder by AppSettings.lyricsSourceOrder.collectAsStateWithLifecycle()
    LaunchedEffect(
        song?.videoId, song?.title, song?.lyricsArtist(), song?.albumName,
        durationMs, syncedLyricsEnabled, lyricsSources, lyricsSourceOrder,
    ) {
        song?.let {
            viewModel.loadLyrics(
                it.videoId,
                it.title,
                it.lyricsArtist(),
                durationMs.takeIf { ms -> ms > 0L } ?: it.durationMillis(),
                it.albumName,
                it.localUri,
            )
        }
    }
}

@Composable
internal fun AppVersionSyncEffect(
    songVideoId: String?,
    shell: AppShellState,
) {
    LaunchedEffect(songVideoId) {
        if (shell.optimisticVersionSong?.videoId == songVideoId ||
            (shell.optimisticVersionSong != null && songVideoId != shell.convertedAudioId)
        ) {
            shell.optimisticVersionSong = null
        }
        if (shell.activeRadioSeed?.first != songVideoId) shell.activeRadioSeed = null
        if (songVideoId != shell.convertedAudioId) {
            shell.convertedFromVideo = null
            shell.convertedAudioId = null
            shell.switchingAudioVersion = false
        }
    }
}

@Composable
internal fun AppExternalLinkEffect(
    context: Context,
    controller: MediaController?,
    viewModel: MainViewModel,
    shell: AppShellState,
    actions: AppPlaybackActions,
    sharedLinkLabel: String,
    searchLabel: String,
    openedFileLabel: String,
) {
    val linkRequest by MusicLink.pending.collectAsStateWithLifecycle()
    LaunchedEffect(linkRequest, controller) {
        val request = linkRequest ?: return@LaunchedEffect
        val session = controller ?: return@LaunchedEffect
        try {
            when (request) {
                is LinkRequest.Track -> {
                    val song = YtMusicRepository.trackLinks(request.videoId).getOrNull()
                    if (song == null) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.couldnt_open_link),
                            Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        actions.playRadio(
                            song,
                            QueueSource(sharedLinkLabel, PlaybackSourceType.SHARED_LINK, song.videoId),
                        )
                        shell.showNowPlaying = true
                    }
                }
                is LinkRequest.Page -> {
                    actions.dismissPlayer()
                    viewModel.navigator.clear()
                    viewModel.openDetail(request.browseId, title = "")
                }
                is LinkRequest.Search -> {
                    val songs = if (!request.play) null else {
                        YtMusicRepository.search(request.query, SearchFilter.SONGS).getOrNull()
                            ?.filterIsInstance<SearchResult.Track>()
                    }
                    val top = songs?.firstOrNull()?.song
                    if (top != null) {
                        actions.playRadio(top, QueueSource(searchLabel, PlaybackSourceType.SEARCH))
                    } else {
                        actions.dismissPlayer()
                        viewModel.navigator.clear()
                        shell.selectedTab = TAB_SEARCH
                        viewModel.searchFor(request.query)
                    }
                }
                LinkRequest.Resume -> if (session.mediaItemCount > 0) session.play()
                is LinkRequest.LocalFile -> {
                    runCatching {
                        context.contentResolver.takePersistableUriPermission(
                            request.uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    }
                    val song = LocalMediaRepository.songFromUri(context, request.uri)
                    actions.playFrom(
                        listOf(song),
                        0,
                        QueueSource(openedFileLabel, PlaybackSourceType.QUEUE, null),
                    )
                    shell.showNowPlaying = true
                }
            }
            MusicLink.handled(request)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            MusicLink.handled(request)
        }
    }
}
