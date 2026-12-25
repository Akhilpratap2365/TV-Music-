package com.music.bitchord.ui.app

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.session.MediaController
import com.music.bitchord.R
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.LocalLibraryCoordinator
import com.music.bitchord.data.LocalLibraryIndex
import com.music.bitchord.data.NerdStats
import com.music.bitchord.data.OfflinePlaylist
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.PlaylistMembershipIndex
import com.music.bitchord.data.PlaylistSnapshotCache
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.TrackMutationTarget
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.UserPlaylist
import com.music.bitchord.data.model.hasYouTubeIdentity
import com.music.bitchord.data.model.resolveMutationTarget
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.EqualizerMode
import com.music.bitchord.data.settings.LocalScanFolder
import com.music.bitchord.data.spotify.LocalPlaylist
import com.music.bitchord.data.spotify.LocalPlaylistStore
import com.music.bitchord.data.webdav.WebDavConfig
import com.music.bitchord.data.webdav.WebDavUploads
import com.music.bitchord.download.DownloadTarget
import com.music.bitchord.download.Downloads
import com.music.bitchord.playback.AudioCache
import com.music.bitchord.playback.MusicOnlyPlayback
import com.music.bitchord.playback.OriginalVersion
import com.music.bitchord.playback.PlayerReads
import com.music.bitchord.playback.QueueShuffle
import com.music.bitchord.playback.SessionTasteFeedback
import com.music.bitchord.playback.VersionDisplayAction
import com.music.bitchord.playback.hasYouTubeOriginal
import com.music.bitchord.playback.pruneArtistAutoplay
import com.music.bitchord.playback.removeQueueItemWithUndo
import com.music.bitchord.playback.revertToOriginal
import com.music.bitchord.playback.syncPlaylistQueueDeletion
import com.music.bitchord.playback.syncPlaylistQueueRemoval
import com.music.bitchord.playback.toSong
import com.music.bitchord.playback.upgradeQuality
import com.music.bitchord.shouldSkipAfterDislike
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.components.BrowseActionsMenu
import com.music.bitchord.ui.components.BrowseTarget
import com.music.bitchord.ui.components.BulkPlaylistPicker
import com.music.bitchord.ui.components.HeldContextMenu
import com.music.bitchord.ui.components.IosMenuPopover
import com.music.bitchord.ui.components.PlaylistPickerSheet
import com.music.bitchord.ui.components.SongActionsMenu
import com.music.bitchord.ui.components.SpotifyImportAlert
import com.music.bitchord.ui.components.isGlassSupported
import com.music.bitchord.ui.player.MixViewRequest
import com.music.bitchord.ui.player.MusicVideoEngine
import com.music.bitchord.ui.player.QueueSongPreview
import com.music.bitchord.ui.screens.CACHE_FOLDER_BROWSE_ID
import com.music.bitchord.ui.screens.LocalMusicDialogRequests
import com.music.bitchord.ui.screens.localizedLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PageBackdropCaptureEffect(
    shell: AppShellState,
    playerRaised: Boolean,
    reduceDynamicBlur: Boolean,
) {
    Isolated {
        val pageMenuUp =
            (shell.chromeModals.songActions != null && shell.songMenuOrigin == null && !(shell.menuFromPlayer && playerRaised)) ||
                (shell.browseActions != null && shell.browseMenuOrigin == null && !shell.browseRenameInSheet)
        LaunchedEffect(pageMenuUp, reduceDynamicBlur) {
            if (pageMenuUp && !reduceDynamicBlur && isGlassSupported()) {
                if (!shell.pageBackdrop.hasStill && !shell.pageBackdrop.hasPendingCapture) {
                    shell.pageBackdrop.capture()
                }
            } else {
                delay(SNAPSHOT_RELEASE_DELAY_MS)
                shell.pageBackdrop.release()
            }
        }
    }
}

@Composable
internal fun AppSongMenuBody(
    heldSong: Song,
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    player: PlayerReads,
    controller: MediaController?,
    detail: DetailPage?,
    signedIn: Boolean,
    localOnly: Boolean,
    controlsLocked: Boolean,
    webdavUrl: String,
    localPlaylists: List<LocalPlaylist>,
    onOpenEqualizer: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val modals = shell.chromeModals
    val fromPlayer = shell.menuFromPlayer
    val fromQueue = shell.menuFromQueue
    val companionVideoId by MusicVideoEngine.companionVideoId.collectAsStateWithLifecycle()
    val partyState by ListenTogether.state.collectAsStateWithLifecycle()
    val pinnedToOriginal by OriginalVersion.pinned.collectAsStateWithLifecycle()
    val qualityUpgradesInFlight by NerdStats.racingLossless.collectAsStateWithLifecycle()

    val needsLinks = (!fromPlayer || fromQueue) && heldSong.localUri == null &&
        heldSong.hasYouTubeIdentity() && !localOnly &&
        (heldSong.albumId == null || heldSong.artistId == null)
    var menuLinks by remember(heldSong.videoId) { mutableStateOf<Song?>(null) }
    var menuLinksLoading by remember(heldSong.videoId) { mutableStateOf(needsLinks) }
    LaunchedEffect(heldSong.videoId, needsLinks) {
        if (!needsLinks) return@LaunchedEffect
        menuLinksLoading = true
        menuLinks = YtMusicRepository.trackLinks(heldSong.videoId).getOrNull()
        menuLinksLoading = false
    }
    val song = menuLinks?.takeIf { needsLinks && it.videoId == heldSong.videoId }?.let { extra ->
        heldSong.copy(
            artistId = heldSong.artistId ?: extra.artistId,
            albumId = heldSong.albumId ?: extra.albumId,
            albumName = heldSong.albumName ?: extra.albumName,
        )
    } ?: heldSong

    val openPage: (String, String, String, BrowseType) -> Unit = { id, title, sub, type ->
        modals.songActions = null
        actions.dismissPlayer()
        val art = song.thumbnailUrl.takeUnless { type == BrowseType.ARTIST }
        viewModel.openDetail(id, title, sub, art, type)
    }
    val versionMenuSong = player.song?.takeIf { it.videoId == song.videoId }
    val versionMenuAction = versionMenuSong?.let { playbackVersionAction(it, companionVideoId != null) }
    val menuIsAudioVersion = versionMenuAction == VersionDisplayAction.SHOW_PICTURE
    val onToggleVersion: (() -> Unit)? = versionMenuAction?.let { action ->
        {
            handleSongVersionToggle(
                action = action,
                song = song,
                versionMenuSong = versionMenuSong,
                inParty = partyState.inParty,
                context = context,
                scope = scope,
                shell = shell,
                controller = controller,
                actions = actions,
            )
        }
    }

    LaunchedEffect(song.videoId) {
        if (song.hasYouTubeIdentity() && !localOnly) viewModel.loadSongMenu(song.videoId)
    }
    val inOpenPlaylist = song.setVideoId != null ||
        (detail?.songs as? UiState.Success)?.data?.any { it.videoId == song.videoId } == true
    val editable = viewModel.editablePlaylist(detail?.browseId)
        ?.takeIf { !fromPlayer && inOpenPlaylist }
    val automixOn by AppSettings.smartFadeEnabled.collectAsStateWithLifecycle()
    val cacheVersion by AudioCache.contentsChanged.collectAsStateWithLifecycle()
    val inCache by produceState(false, song.videoId, cacheVersion) {
        value = song.localUri == null && withContext(Dispatchers.IO) { AudioCache.holds(song.videoId) }
    }
    val onRemoveFromPlaylist = buildRemoveFromPlaylistAction(
        editable = editable,
        detail = detail,
        fromPlayer = fromPlayer,
        song = song,
        localPlaylists = localPlaylists,
        shell = shell,
        viewModel = viewModel,
        controller = controller,
    )

    SongActionsMenu(
        song = song,
        fromQueue = fromQueue,
        onSelectSongs = if (fromQueue && !controlsLocked) {
            {
                val index = shell.menuQueueIndex
                modals.songActions = null
                shell.queueSelectTarget = index to song
            }
        } else null,
        onRemoveFromQueue = if (fromQueue && !controlsLocked && shell.menuQueueIndex >= 0 && shell.menuQueueIndex != player.queueIndex) {
            {
                val index = shell.menuQueueIndex
                modals.songActions = null
                controller?.let { c -> scope.launch { c.removeQueueItemWithUndo(index, song) } }
            }
        } else null,
        signedIn = signedIn,
        localOnly = localOnly,
        likeStatus = actions.likeStatusOf(song),
        onPlayNext = { actions.playNext(song); modals.songActions = null },
        onAddToQueue = { actions.addToQueue(song); modals.songActions = null },
        onStartRadio = { actions.startRadio(song); modals.songActions = null },
        onDownload = {
            if (!fromPlayer && detail?.browseId == CACHE_FOLDER_BROWSE_ID) {
                actions.downloadFromCache(listOf(song))
            } else {
                actions.downloadSong(song)
            }
        },
        onUploadToWebDav = if (WebDavConfig.isConfigured(webdavUrl) && WebDavUploads.isUploadable(song)) {
            {
                modals.songActions = null
                actions.uploadToWebDav(listOf(song))
            }
        } else null,
        onToggleLike = { actions.toggleLikeOf(song) },
        onToggleDislike = { handleSongDislike(song, player.song?.videoId, viewModel, controller) },
        onAddToPlaylist = {
            modals.songActions = null
            when (song.resolveMutationTarget(signedIn = signedIn, localOnlyMode = localOnly)) {
                TrackMutationTarget.OFFLINE -> shell.offlinePlaylistTarget = listOf(song)
                TrackMutationTarget.YOUTUBE -> {
                    viewModel.loadPlaylists()
                    shell.playlistTarget = song
                }
                TrackMutationTarget.NONE -> Unit
            }
        },
        onRemoveFromPlaylist = onRemoveFromPlaylist,
        onRemoveFromCache = if (inCache) {
            { modals.songActions = null; actions.removeFromCache(listOf(song)) }
        } else null,
        onRemoveFromHistory = song.feedbackToken?.takeIf { shell.menuFromHistory }?.let { token ->
            {
                modals.songActions = null
                viewModel.removeFromHistory(token, onFailure = {
                    Toast.makeText(context, R.string.remove_from_history_failed, Toast.LENGTH_SHORT).show()
                })
            }
        },
        onRemoveFromLibrary = if (song.isLocalDeviceFile()) {
            {
                modals.songActions = null
                LocalLibraryCoordinator.onLocalSongsHidden(listOf(song))
                shell.showQueueNotice(context.getString(R.string.local_removed_from_library))
            }
        } else null,
        onEditTags = if (song.localUri != null) {
            { modals.songActions = null; LocalMusicDialogRequests.editTagsTarget.value = song }
        } else null,
        onChangeArtwork = if (song.localUri != null) {
            { modals.songActions = null; LocalMusicDialogRequests.openSongArtwork(song) }
        } else null,
        onOpenFolder = if (song.isLocalDeviceFile() && song.localPath != null) {
            {
                modals.songActions = null
                actions.dismissPlayer()
                openLocalFolderFor(viewModel, song)
            }
        } else null,
        onDeleteFromDevice = if (song.isLocalDeviceFile()) {
            { modals.songActions = null; LocalMusicDialogRequests.deleteDeviceTargets.value = listOf(song) }
        } else null,
        onOpenAlbum = { id -> openPage(id, song.albumName ?: song.title, song.artist, BrowseType.ALBUM) },
        onOpenArtist = { id -> openPage(id, song.artist, context.getString(R.string.artist), BrowseType.ARTIST) },
        resolvingLinks = if (fromPlayer && !fromQueue) shell.linksLoading else needsLinks && menuLinksLoading,
        showSleepTimer = fromPlayer && !fromQueue,
        onRollbackToOriginal = if (fromPlayer &&
            song.hasYouTubeOriginal() &&
            !song.isDirectFilePlayback &&
            song.videoId !in pinnedToOriginal &&
            !playingYouTubesOwn(song.videoId, controller) &&
            controller?.currentMediaItem?.mediaId == song.videoId
        ) {
            { controller.revertToOriginal(); modals.songActions = null }
        } else null,
        onUpgradeQuality = if (fromPlayer &&
            (song.videoId in pinnedToOriginal || playingYouTubesOwn(song.videoId, controller)) &&
            !song.isDirectFilePlayback &&
            controller?.currentMediaItem?.mediaId == song.videoId
        ) {
            { controller.upgradeQuality(); modals.songActions = null }
        } else null,
        upgradeQualityInProgress = fromPlayer && !song.isDirectFilePlayback && song.videoId in qualityUpgradesInFlight,
        onToggleAudioVersion = onToggleVersion,
        toggleAudioVersionEnabled = versionMenuAction != VersionDisplayAction.AUDIO_UNAVAILABLE,
        onNowPlayingLayout = if (fromPlayer) {
            { modals.songActions = null; shell.showPlayerLayouts = true }
        } else null,
        onVideoMode = if (fromPlayer &&
            !shell.fullVideoMode &&
            MusicVideoEngine.companionVideoId.value == null &&
            !(song.isVideo && MusicOnlyPlayback.showsPicture(song.videoId))
        ) {
            {
                modals.songActions = null
                shell.fullVideoSearching = true
                shell.fullVideoMode = true
            }
        } else null,
        onEqualizer = if (fromPlayer && !fromQueue) {
            {
                modals.songActions = null
                actions.dismissPlayer()
                onOpenEqualizer()
            }
        } else null,
        equalizerValue = if (fromPlayer && !fromQueue) rememberEqualizerMenuStatus() else null,
        isAudioVersion = menuIsAudioVersion,
        audioVersionMissing = song.videoId in shell.missingVersions,
        onShare = if (song.videoId.isNotBlank()) {
            {
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "https://music.youtube.com/watch?v=${song.videoId}")
                }
                context.startActivity(Intent.createChooser(sendIntent, song.title))
                modals.songActions = null
            }
        } else null,
        onCopyLog = if (fromPlayer && !fromQueue) {
            {
                modals.songActions = null
                scope.launch {
                    val text = TrackLog.forTrack(song, NerdStats.current.value)
                    clipboard.setText(AnnotatedString(text))
                    val lineCount = text.lineSequence().count()
                    Toast.makeText(
                        context,
                        context.resources.getQuantityString(R.plurals.log_copied_line_count, lineCount, lineCount),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        } else null,
        onLyricsOffset = if (fromPlayer && !fromQueue) {
            { modals.songActions = null; modals.showLyricsOffset = true }
        } else null,
        onAutomixOverview = if (fromPlayer && !fromQueue && automixOn) {
            { modals.songActions = null; MixViewRequest.open = true }
        } else null,
    )
}

@Composable
private fun rememberEqualizerMenuStatus(): String {
    val enabled by AppSettings.equalizerEnabled.collectAsStateWithLifecycle()
    if (!enabled) return stringResource(R.string.off)
    val mode by AppSettings.equalizerMode.collectAsStateWithLifecycle()
    if (mode == EqualizerMode.DYNAMIC) return mode.localizedLabel()
    val bands by AppSettings.equalizerBands.collectAsStateWithLifecycle()
    val preampDb by AppSettings.equalizerPreampDb.collectAsStateWithLifecycle()
    val customPresets by AppSettings.equalizerCustomPresets.collectAsStateWithLifecycle()
    val preset by AppSettings.equalizerPreset.collectAsStateWithLifecycle()
    val matchingCustomPreset = remember(customPresets, bands, preampDb) {
        customPresets.firstOrNull { it.matches(bands, preampDb) }
    }
    return matchingCustomPreset?.name ?: preset.localizedLabel()
}

private fun handleSongVersionToggle(
    action: VersionDisplayAction,
    song: Song,
    versionMenuSong: Song,
    inParty: Boolean,
    context: Context,
    scope: CoroutineScope,
    shell: AppShellState,
    controller: MediaController?,
    actions: AppPlaybackActions,
) {
    shell.chromeModals.songActions = null
    if (inParty) {
        shell.showQueueNotice(context.getString(R.string.version_switch_in_party))
        return
    }
    if (shell.switchingAudioVersion) return
    val current = controller?.currentMediaItem?.toSong() ?: return
    val currentAction = playbackVersionAction(current, MusicVideoEngine.companionVideoId.value != null)
    if (current.videoId != song.videoId ||
        current.queueEntryId != versionMenuSong.queueEntryId ||
        currentAction != action
    ) {
        TrackLog.d("Player", "discarded stale version menu action $action", song.videoId)
        return
    }
    TrackLog.d("Player", "version menu action=$action", current.videoId)
    when (action) {
        VersionDisplayAction.HIDE_PICTURE -> {
            shell.fullVideoMode = false
            MusicVideoEngine.clearCompanion()
        }
        VersionDisplayAction.SHOW_PICTURE -> {
            val original = shell.convertedFromVideo?.takeIf { shell.convertedAudioId == current.videoId }
            scope.launch { actions.switchToVideo(current, original) }
        }
        VersionDisplayAction.HIDE_NATIVE_PICTURE -> {
            shell.fullVideoMode = false
            MusicOnlyPlayback.settle(current.videoId)
            MusicOnlyPlayback.letGo(current.videoId)
        }
        VersionDisplayAction.AUDIO_UNAVAILABLE -> Unit
    }
}

private fun handleSongDislike(
    song: Song,
    currentVideoId: String?,
    viewModel: MainViewModel,
    controller: MediaController?,
) {
    val previousStatus = viewModel.toggleDislike(song.videoId)
    if (previousStatus != null && previousStatus != LikeStatus.DISLIKE) {
        val cooledArtist = SessionTasteFeedback.recordDislike(song)
        controller?.pruneArtistAutoplay(cooledArtist)
    }
    if (previousStatus != null &&
        shouldSkipAfterDislike(
            previousStatus = previousStatus,
            targetVideoId = song.videoId,
            currentVideoId = currentVideoId,
        )
    ) {
        controller?.seekToNextMediaItem()
    }
}

private fun buildRemoveFromPlaylistAction(
    editable: UserPlaylist?,
    detail: DetailPage?,
    fromPlayer: Boolean,
    song: Song,
    localPlaylists: List<LocalPlaylist>,
    shell: AppShellState,
    viewModel: MainViewModel,
    controller: MediaController?,
): (() -> Unit)? = editable?.let {
    {
        shell.chromeModals.songActions = null
        val targetBrowseId = it.browseId
        viewModel.removeFromPlaylist(targetBrowseId, song) { resolvedSetVideoId ->
            controller?.syncPlaylistQueueRemoval(
                targetBrowseId,
                song.videoId,
                resolvedSetVideoId ?: song.setVideoId,
            )
        }
    }
} ?: detail?.browseId
    ?.takeIf { !fromPlayer && song.localUri != null && OfflinePlaylists.isOfflinePlaylist(it) }
    ?.let { id ->
        {
            shell.chromeModals.songActions = null
            OfflinePlaylists.remove(id, song)
            controller?.syncPlaylistQueueRemoval(id, song.videoId, song.setVideoId)
        }
    } ?: detail?.browseId
    ?.takeIf { id -> !fromPlayer && localPlaylists.any { it.browseId == id } }
    ?.let { id ->
        {
            shell.chromeModals.songActions = null
            LocalPlaylistStore.removeSong(id, song)
            viewModel.reloadLocalDetail(id)
            controller?.syncPlaylistQueueRemoval(id, song.videoId, song.setVideoId)
        }
    }

@Composable
internal fun AppPageSongMenus(
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    playerRaised: Boolean,
    songMenuBody: @Composable (Song) -> Unit,
) {
    Isolated {
        val modals = shell.chromeModals
        HeldContextMenu(
            item = modals.songActions?.takeUnless { shell.menuFromPlayer && playerRaised },
            held = shell.songMenuOrigin,
            hazeState = shell.hazeState,
            onDismiss = { modals.songActions = null },
            preview = if (shell.menuFromQueue) { { song -> QueueSongPreview(song) } } else null,
            onPreviewClick = { song ->
                song.albumId?.let { id ->
                    modals.songActions = null
                    actions.dismissPlayer()
                    viewModel.openDetail(id, song.albumName ?: song.title, song.artist, song.thumbnailUrl, BrowseType.ALBUM)
                }
            },
        ) { song ->
            songMenuBody(song)
        }
        LaunchedEffect(playerRaised) {
            if (!playerRaised && shell.menuFromPlayer) modals.songActions = null
        }
        IosMenuPopover(
            item = modals.songActions?.takeIf { shell.songMenuOrigin == null && !(shell.menuFromPlayer && playerRaised) },
            anchor = shell.songMenuAnchor,
            onDismiss = { modals.songActions = null },
            backdrop = shell.pageBackdrop,
            hazeState = shell.hazeState,
        ) { song ->
            songMenuBody(song)
        }
        LaunchedEffect(modals.songActions == null) {
            if (modals.songActions == null) {
                shell.songMenuOrigin = null
                shell.songMenuAnchor = null
                shell.menuFromQueue = false
                shell.menuQueueIndex = -1
                shell.menuFromHistory = false
            }
        }
    }
}

@Composable
internal fun AppPlaylistPickersHost(
    shell: AppShellState,
    viewModel: MainViewModel,
    signedIn: Boolean,
    offlinePlaylists: List<OfflinePlaylist>,
) {
    val context = LocalContext.current
    val playlists by viewModel.editablePickerPlaylists.collectAsStateWithLifecycle()
    val playlistsLoading by viewModel.playlistsLoading.collectAsStateWithLifecycle()
    val membershipKeys by PlaylistMembershipIndex.memberKeys.collectAsStateWithLifecycle()

    shell.bulkPlaylistPicker.request?.let { request ->
        key(request) {
            BulkPlaylistPicker(
                songs = request.songs,
                viewModel = viewModel,
                onNotice = { message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show() },
                onComplete = { request.result.complete(true) },
                onDismiss = { request.result.complete(false) },
            )
        }
    }

    if (shell.playlistTarget != null || shell.creatingPlaylist) {
        val target = shell.playlistTarget
        val dismiss = {
            shell.playlistTarget = null
            shell.creatingPlaylist = false
        }
        val alreadyContainsIds = remember(playlists, target, membershipKeys) {
            if (target == null) emptySet()
            else viewModel.onlineDuplicatePlaylistIds(playlists, listOf(target))
        }
        PlaylistPickerSheet(
            playlists = playlists,
            loading = playlistsLoading,
            song = target,
            startCreating = target == null,
            alreadyContainsIds = alreadyContainsIds,
            onDismiss = dismiss,
            onAdd = { picked, allowDuplicates, finish ->
                target?.let { song ->
                    viewModel.addToPlaylists(picked, song, allowDuplicates = allowDuplicates) { added, alreadyThere, failed ->
                        shell.showQueueNotice(
                            when {
                                added > 1 -> context.resources.getQuantityString(
                                    R.plurals.added_to_playlists_notice, added, added,
                                )
                                added == 1 -> context.getString(R.string.song_added_to_playlist)
                                alreadyThere > 0 && failed == 0 ->
                                    context.getString(R.string.song_already_in_playlist)
                                else -> context.getString(R.string.failed)
                            },
                        )
                        finish()
                    }
                } ?: finish()
            },
            onCreate = { title, privacy, finish ->
                viewModel.createPlaylist(title, privacy, target) { ok ->
                    if (ok && target != null) {
                        shell.showQueueNotice(context.getString(R.string.song_added_to_playlist))
                    }
                    finish()
                }
            },
        )
    }

    shell.albumPlaylistTarget?.let { target ->
        val alreadyContainsIds = remember(playlists, target.songs, membershipKeys) {
            viewModel.onlineDuplicatePlaylistIds(playlists, target.songs)
        }
        PlaylistPickerSheet(
            playlists = playlists,
            loading = playlistsLoading,
            song = target.songs.firstOrNull(),
            songs = target.songs,
            headerTitle = target.title,
            alreadyContainsIds = alreadyContainsIds,
            onDismiss = { shell.albumPlaylistTarget = null },
            onAdd = { picked, allowDuplicates, finish ->
                viewModel.addSongsToPlaylists(picked, target.songs, allowDuplicates = allowDuplicates) { added, alreadyThere, failed ->
                    shell.showQueueNotice(
                        when {
                            added > 0 -> context.getString(R.string.song_added_to_playlist)
                            alreadyThere > 0 && failed == 0 -> context.getString(R.string.song_already_in_playlist)
                            else -> context.getString(R.string.failed)
                        },
                    )
                    finish()
                }
            },
            onCreate = { title, privacy, finish ->
                viewModel.createPlaylist(title, privacy, target.songs) { added, alreadyThere, failed ->
                    shell.showQueueNotice(
                        when {
                            added > 0 -> context.getString(R.string.song_added_to_playlist)
                            alreadyThere > 0 && failed == 0 -> context.getString(R.string.song_already_in_playlist)
                            else -> context.getString(R.string.failed)
                        },
                    )
                    finish()
                }
            },
        )
    }

    if (shell.offlinePlaylistTarget.isNotEmpty() || shell.creatingOfflinePlaylist) {
        val targets = shell.offlinePlaylistTarget
        val dismiss = {
            shell.offlinePlaylistTarget = emptyList()
            shell.creatingOfflinePlaylist = false
        }
        val choices = remember(offlinePlaylists) {
            offlinePlaylists.map { playlist ->
                UserPlaylist(
                    playlistId = playlist.id,
                    title = playlist.title,
                    subtitle = context.resources.getQuantityString(
                        R.plurals.song_count_plural,
                        playlist.songs.size,
                        playlist.songs.size,
                    ),
                    thumbnailUrl = playlist.songs.firstNotNullOfOrNull { it.thumbnailUrl }
                        .takeUnless { playlist.isLiked },
                )
            }
        }
        val alreadyContainsIds = remember(offlinePlaylists, targets) {
            PlaylistMembershipIndex.offlinePlaylistsContainingAny(
                playlists = offlinePlaylists,
                songs = targets,
                includeLiked = true,
            )
        }
        val confirmDuplicateIds = remember(alreadyContainsIds) {
            alreadyContainsIds - OfflinePlaylists.LIKED_ID
        }
        PlaylistPickerSheet(
            playlists = choices,
            loading = false,
            song = targets.firstOrNull(),
            songs = if (targets.size > 1) targets else emptyList(),
            startCreating = targets.isEmpty(),
            offline = true,
            alreadyContainsIds = alreadyContainsIds,
            confirmDuplicateIds = confirmDuplicateIds,
            onDismiss = dismiss,
            onAdd = { picked, allowDuplicates, finish ->
                if (targets.isNotEmpty()) {
                    val result = OfflinePlaylists.add(
                        ids = picked.mapTo(HashSet()) { it.playlistId },
                        songs = targets,
                        allowDuplicates = allowDuplicates,
                    )
                    shell.showQueueNotice(
                        when {
                            result.added > 1 -> context.resources.getQuantityString(
                                R.plurals.added_to_playlists_notice, result.added, result.added,
                            )
                            result.added == 1 -> context.getString(R.string.song_added_to_playlist)
                            result.alreadyThere > 0 -> context.getString(R.string.song_already_in_playlist)
                            else -> context.getString(R.string.failed)
                        },
                    )
                }
                finish()
            },
            onCreate = { title, _, finish ->
                OfflinePlaylists.create(title, targets)
                if (targets.isNotEmpty()) shell.showQueueNotice(context.getString(R.string.song_added_to_playlist))
                finish()
            },
        )
    }

    if (shell.showSpotifyImportDialog) {
        SpotifyImportAlert(
            hazeState = shell.hazeState,
            signedIn = signedIn,
            onImported = { title, privacy, songs ->
                viewModel.createPlaylistWithVideoIds(
                    title,
                    privacy,
                    songs.map { it.videoId },
                    songs,
                ) { browseId, pTitle, savedLocally ->
                    shell.showQueueNotice(
                        context.getString(
                            if (savedLocally && signedIn) R.string.spotify_import_local_fallback
                            else R.string.spotify_import_done,
                            pTitle,
                        ),
                    )
                    browseId?.let { id ->
                        viewModel.openDetail(id, pTitle, "${songs.size} songs", songs.firstOrNull()?.thumbnailUrl)
                    }
                }
            },
            onDismiss = { shell.showSpotifyImportDialog = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppBrowseActionsHost(
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    controller: MediaController?,
    detail: DetailPage?,
    signedIn: Boolean,
    localPlaylists: List<LocalPlaylist>,
    exportLocalPlaylist: (String, String, List<Song>) -> Unit,
) {
    Isolated {
        shell.browseActions?.takeIf { shell.browseRenameInSheet }?.let { target ->
            ModalBottomSheet(
                onDismissRequest = { shell.browseActions = null },
                containerColor = MaterialTheme.colorScheme.background,
            ) {
                AppBrowseMenuBody(
                    target = target,
                    shell = shell,
                    viewModel = viewModel,
                    actions = actions,
                    controller = controller,
                    detail = detail,
                    signedIn = signedIn,
                    localPlaylists = localPlaylists,
                    exportLocalPlaylist = exportLocalPlaylist,
                )
            }
        }
        HeldContextMenu(
            item = shell.browseActions,
            held = shell.browseMenuOrigin,
            hazeState = shell.hazeState,
            onDismiss = { shell.browseActions = null },
            onPreviewClick = { target ->
                if (target.featuredPick != null) {
                    shell.browseActions = null
                } else {
                    target.browseId?.let { id ->
                        shell.browseActions = null
                        viewModel.openDetail(
                            browseId = id,
                            title = target.title,
                            subtitle = target.subtitle,
                            thumbnailUrl = target.thumbnailUrl,
                            type = target.type,
                        )
                    }
                }
            },
        ) { target ->
            AppBrowseMenuBody(
                target = target,
                shell = shell,
                viewModel = viewModel,
                actions = actions,
                controller = controller,
                detail = detail,
                signedIn = signedIn,
                localPlaylists = localPlaylists,
                exportLocalPlaylist = exportLocalPlaylist,
            )
        }
        IosMenuPopover(
            item = shell.browseActions?.takeIf { shell.browseMenuOrigin == null && !shell.browseRenameInSheet },
            anchor = shell.browseMenuAnchor,
            onDismiss = { shell.browseActions = null },
            backdrop = shell.pageBackdrop,
            hazeState = shell.hazeState,
        ) { target ->
            AppBrowseMenuBody(
                target = target,
                shell = shell,
                viewModel = viewModel,
                actions = actions,
                controller = controller,
                detail = detail,
                signedIn = signedIn,
                localPlaylists = localPlaylists,
                exportLocalPlaylist = exportLocalPlaylist,
            )
        }
        LaunchedEffect(shell.browseActions == null) {
            if (shell.browseActions == null) {
                shell.browseMenuOrigin = null
                shell.browseMenuAnchor = null
                shell.browseRenameInSheet = false
            }
        }
    }
}

@Composable
private fun AppBrowseMenuBody(
    target: BrowseTarget,
    shell: AppShellState,
    viewModel: MainViewModel,
    actions: AppPlaybackActions,
    controller: MediaController?,
    detail: DetailPage?,
    signedIn: Boolean,
    localPlaylists: List<LocalPlaylist>,
    exportLocalPlaylist: (String, String, List<Song>) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playlists by viewModel.editablePickerPlaylists.collectAsStateWithLifecycle()
    val allAccountPlaylists by viewModel.playlists.collectAsStateWithLifecycle()
    val libraryState by viewModel.library.collectAsStateWithLifecycle()
    val ownedPlaylists by viewModel.playlistOwned.collectAsStateWithLifecycle()
    val pinnedPlaylists by AppSettings.pinnedPlaylists.collectAsStateWithLifecycle()

    LaunchedEffect(target.browseId) {
        viewModel.resolvePlaylistOwnership(target.browseId)
    }

    val act: ((List<Song>) -> Unit) -> () -> Unit = { action ->
        {
            shell.browseActions = null
            actions.withBrowseSongs(target, action)
        }
    }
    val normalizedBrowseId = target.browseId?.let { id ->
        if (id.startsWith("VL") || id.startsWith("PL")) PlaylistSnapshotCache.normalizeOnlineBrowseId(id) else id
    }
    val playlist = normalizedBrowseId
        ?.takeIf { signedIn && ownedPlaylists[it] == true }
        ?.let { id ->
            playlists.firstOrNull { PlaylistSnapshotCache.normalizeOnlineBrowseId(it.browseId) == id }
                ?: viewModel.editablePlaylist(id)
                ?: UserPlaylist(
                    playlistId = id.removePrefix("VL"),
                    title = target.title,
                    subtitle = target.subtitle,
                    thumbnailUrl = target.thumbnailUrl,
                )
        }
    val remote = normalizedBrowseId?.startsWith("local:") == false &&
        normalizedBrowseId?.startsWith(Downloads.PLAYLIST_PREFIX) == false
    val downloadable = remote || target.browseId?.startsWith("local:playlist:sp_local_") == true
    val hasPlayableSongs = target.fromCard || target.songs.isNotEmpty()
    val pinnableId = target.browseId?.takeIf {
        target.type == BrowseType.PLAYLIST &&
            !it.startsWith(OfflinePlaylists.PREFIX) && !it.startsWith(LocalGroups.PREFIX)
    }
    val offlineEditable = OfflinePlaylists.get(target.browseId)?.takeUnless { it.isLiked }
    val importEditable = localPlaylists.firstOrNull { it.browseId == target.browseId }
    val isInUserLibrary = normalizedBrowseId != null && (
        allAccountPlaylists.any {
            PlaylistSnapshotCache.normalizeOnlineBrowseId(it.browseId) == normalizedBrowseId
        } || (libraryState as? UiState.Success)?.data?.shelves
            ?.firstOrNull { it.title == YtMusicRepository.PLAYLISTS_SHELF }
            ?.items?.any { item ->
                item.browseId?.let(PlaylistSnapshotCache::normalizeOnlineBrowseId) == normalizedBrowseId
            } == true
        )
    val isOpenSavedDetail = normalizedBrowseId != null &&
        detail?.browseId?.let(PlaylistSnapshotCache::normalizeOnlineBrowseId) == normalizedBrowseId &&
        detail.library?.saved == true
    val canRemoveFromLibrary = signedIn && remote && target.type == BrowseType.PLAYLIST &&
        normalizedBrowseId != null &&
        normalizedBrowseId != YtMusicRepository.LIKED_MUSIC &&
        playlist == null &&
        (
            (ownedPlaylists[normalizedBrowseId] == false && (isInUserLibrary || isOpenSavedDetail)) ||
                (ownedPlaylists[normalizedBrowseId] != true && isOpenSavedDetail)
        )

    BrowseActionsMenu(
        target = target.copy(
            playlist = playlist ?: offlineEditable?.let {
                UserPlaylist(playlistId = it.id, title = it.title, subtitle = "", thumbnailUrl = null)
            } ?: importEditable?.let {
                UserPlaylist(playlistId = it.id, title = it.title, subtitle = "", thumbnailUrl = null)
            },
        ),
        onRenameInSheet = {
            shell.browseRenameInSheet = true
            shell.browseMenuOrigin = null
        },
        startRenaming = shell.browseRenameInSheet,
        onPlayNext = act(actions::playSongsNext).takeIf { hasPlayableSongs },
        onAddToQueue = act(actions::addSongsToQueue).takeIf { hasPlayableSongs },
        onPlay = act { songs ->
            QueueShuffle.disableForNextQueue()
            actions.play(songs, 0)
        }.takeIf { target.fromCard },
        onShuffle = act { songs ->
            QueueShuffle.enableForNextQueue()
            actions.play(songs, songs.indices.random())
        }.takeIf { target.fromCard },
        onAddToPlaylists = if (
            signedIn && (
                (target.type == BrowseType.ALBUM && target.browseId != null) ||
                    (target.featuredPick != null && target.songs.isNotEmpty())
                )
        ) {
            {
                shell.browseActions = null
                viewModel.loadPlaylists()
                actions.withBrowseSongs(target) { songs ->
                    if (songs.isNotEmpty()) shell.albumPlaylistTarget = target.copy(songs = songs)
                }
            }
        } else null,
        onOpen = target.browseId?.takeIf { target.fromCard }?.let { id ->
            {
                shell.browseActions = null
                viewModel.openDetail(
                    browseId = id,
                    title = target.title,
                    subtitle = target.subtitle,
                    thumbnailUrl = target.thumbnailUrl,
                    type = target.type,
                )
            }
        },
        onDownloadAll = act { songs ->
            actions.startDownload(
                songs,
                target.browseId?.takeIf { target.type != BrowseType.ARTIST }?.let { id ->
                    DownloadTarget(
                        id = id,
                        title = target.title,
                        subtitle = target.subtitle,
                        thumbnailUrl = target.thumbnailUrl,
                        playlist = target.type == BrowseType.PLAYLIST,
                    )
                },
            )
        }.takeIf { downloadable && hasPlayableSongs },
        onShare = target.browseId
            ?.takeIf { remote && (target.type == BrowseType.ALBUM || target.type == BrowseType.PLAYLIST) }
            ?.let { id ->
                {
                    val url = if (target.type == BrowseType.PLAYLIST) {
                        "https://music.youtube.com/playlist?list=${id.removePrefix("VL")}"
                    } else {
                        "https://music.youtube.com/browse/$id"
                    }
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, url)
                    }
                    context.startActivity(Intent.createChooser(sendIntent, target.title))
                    shell.browseActions = null
                }
            },
        isPinned = pinnableId != null && pinnableId in pinnedPlaylists,
        onTogglePin = pinnableId?.let { id ->
            {
                val nowPinned = AppSettings.togglePinnedPlaylist(id)
                if (!nowPinned && id !in pinnedPlaylists) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.pinned_playlist_limit, AppSettings.MAX_PINNED_PLAYLISTS),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                shell.browseActions = null
            }
        },
        onRename = playlist?.let { p ->
            { name: String -> shell.browseActions = null; viewModel.renamePlaylist(p, name) }
        } ?: offlineEditable?.let { p ->
            { name: String ->
                shell.browseActions = null
                OfflinePlaylists.rename(p.browseId, name)
                viewModel.retitleDetail(p.browseId, name.trim())
            }
        } ?: importEditable?.let { p ->
            { name: String ->
                shell.browseActions = null
                LocalPlaylistStore.renamePlaylist(p.browseId, name.trim())
                viewModel.retitleDetail(p.browseId, name.trim())
            }
        },
        onReorder = buildBrowseReorderAction(
            playlist = playlist,
            target = target,
            importEditable = importEditable,
            signedIn = signedIn,
            detail = detail,
            context = context,
            shell = shell,
            viewModel = viewModel,
        ),
        onExportPlaylist = OfflinePlaylists.get(target.browseId)?.takeIf { it.songs.isNotEmpty() }?.let { offline ->
            { shell.browseActions = null; exportLocalPlaylist(offline.browseId, offline.title, offline.songs) }
        },
        onChangeAlbumArt = target.browseId?.takeIf { LocalGroups.isAlbum(it) }?.let { albumBrowseId ->
            {
                val songs = target.songs.ifEmpty {
                    LocalGroups.songsOf(albumBrowseId, LocalLibraryIndex.songs.value)
                }
                shell.browseActions = null
                LocalMusicDialogRequests.openAlbumArtwork(
                    title = target.title,
                    subtitle = target.subtitle.orEmpty(),
                    songs = songs,
                    currentCoverUrl = target.thumbnailUrl,
                )
            }
        },
        onChangeCover = when {
            offlineEditable != null -> {
                { shell.browseActions = null; LocalMusicDialogRequests.playlistCoverTarget.value = offlineEditable.browseId }
            }
            playlist != null &&
                normalizedBrowseId != YtMusicRepository.LIKED_MUSIC &&
                playlist.playlistId.removePrefix("VL") != "LM" -> {
                {
                    shell.browseActions = null
                    LocalMusicDialogRequests.openOnlinePlaylistArtwork(
                        playlist = playlist,
                        currentCoverUrl = target.thumbnailUrl ?: playlist.thumbnailUrl,
                    )
                }
            }
            else -> null
        },
        onResetCover = offlineEditable?.takeIf { it.customCoverUrl() != null }?.let { offline ->
            {
                shell.browseActions = null
                scope.launch {
                    withContext(Dispatchers.IO) { OfflinePlaylists.setCustomCover(context, offline.browseId, null) }
                    viewModel.updateOfflinePlaylistCoverInOpenPages(offline.browseId, null)
                    shell.showQueueNotice(context.getString(R.string.artwork_reset_done))
                }
            }
        },
        onExcludeFolder = LocalGroups.directoryPathOf(target.browseId)?.let { dirPath ->
            {
                shell.browseActions = null
                AppSettings.addLocalMusicExcludedFolder(
                    LocalScanFolder(id = dirPath, isTreeUri = false, label = target.title, includeSubfolders = true),
                )
                if (detail?.browseId == target.browseId) viewModel.closeDetail()
                shell.showQueueNotice(context.getString(R.string.local_folder_excluded, target.title))
            }
        },
        onRemoveFromLibrary = if (canRemoveFromLibrary && normalizedBrowseId != null) {
            {
                shell.browseActions = null
                viewModel.removeSavedPlaylist(normalizedBrowseId) {
                    controller?.syncPlaylistQueueDeletion(normalizedBrowseId)
                }
            }
        } else null,
        onDelete = playlist?.let { p ->
            {
                shell.browseActions = null
                viewModel.deletePlaylist(p) { controller?.syncPlaylistQueueDeletion(p.browseId) }
            }
        } ?: offlineEditable?.let { p ->
            {
                shell.browseActions = null
                AppSettings.unpinPlaylist(p.browseId)
                viewModel.closeDetailsFor(p.browseId)
                OfflinePlaylists.delete(p.browseId)
                controller?.syncPlaylistQueueDeletion(p.browseId)
            }
        } ?: importEditable?.let { p ->
            {
                shell.browseActions = null
                AppSettings.unpinPlaylist(p.browseId)
                viewModel.closeDetailsFor(p.browseId)
                LocalPlaylistStore.deletePlaylist(p.browseId)
                controller?.syncPlaylistQueueDeletion(p.browseId)
            }
        },
        onDeleteDownload = target.downloadId?.let { id ->
            { shell.browseActions = null; scope.launch { Downloads.deleteCollection(context, id) } }
        },
        onOpenArtist = target.featuredPick?.artistBrowseId?.let { artistId ->
            {
                val pick = target.featuredPick
                shell.browseActions = null
                viewModel.openDetail(
                    browseId = artistId,
                    title = pick.artistName ?: pick.subtitle,
                    subtitle = "",
                    thumbnailUrl = pick.images.firstOrNull(),
                    type = BrowseType.ARTIST,
                )
            }
        },
        onNotInterested = target.featuredPick?.let { pick ->
            { shell.browseActions = null; viewModel.dismissTopPick(pick) }
        },
    )
}

private fun buildBrowseReorderAction(
    playlist: UserPlaylist?,
    target: BrowseTarget,
    importEditable: LocalPlaylist?,
    signedIn: Boolean,
    detail: DetailPage?,
    context: Context,
    shell: AppShellState,
    viewModel: MainViewModel,
): (() -> Unit)? = (playlist ?: likedReorderPlaylist(target, signedIn, context))?.let { p ->
    {
        shell.browseActions = null
        if (detail?.browseId != p.browseId) {
            viewModel.openDetail(
                browseId = p.browseId,
                title = p.title,
                subtitle = p.subtitle,
                thumbnailUrl = p.thumbnailUrl,
                type = BrowseType.PLAYLIST,
            )
        }
        shell.detailSearching = false
        shell.reorderTarget = p
        shell.reorderEntries = UiState.Loading
        shell.reorderSaving = false
        viewModel.loadPlaylistEntries(p) { result ->
            if (shell.reorderTarget != p) return@loadPlaylistEntries
            shell.reorderEntries = result.fold(
                onSuccess = { UiState.Success(it) },
                onFailure = { UiState.Error(context.getString(R.string.failed)) },
            )
        }
    }
} ?: localReorderTarget(target, importEditable)?.let { (localPlaylist, songs) ->
    {
        shell.browseActions = null
        if (detail?.browseId != localPlaylist.playlistId) {
            viewModel.openDetail(
                browseId = localPlaylist.playlistId,
                title = localPlaylist.title,
                subtitle = "",
                thumbnailUrl = target.thumbnailUrl,
                type = BrowseType.PLAYLIST,
            )
        }
        shell.detailSearching = false
        shell.reorderTarget = localPlaylist
        shell.reorderEntries = UiState.Success(songs)
        shell.reorderSaving = false
    }
}
