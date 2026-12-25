package com.music.bitchord.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.ArtworkSearchRepository
import com.music.bitchord.data.LocalArtwork
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.LocalLibraryIndex
import com.music.bitchord.data.LocalMediaRepository
import com.music.bitchord.data.LocalStorageVolumes
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UserPlaylist
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.LocalMusicScanMode
import com.music.bitchord.data.settings.LocalScanFolder
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.components.ArtworkEditRequest
import com.music.bitchord.ui.components.ArtworkPickerDialog
import com.music.bitchord.ui.components.LocalDeleteFromDeviceDialog
import com.music.bitchord.ui.components.LocalTagEditorDialog
import com.music.bitchord.ui.theme.AccentRed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Side-effects and modal dialog request bus for Local Music management, kept
 * outside `BitChordApp` to keep `MainActivityKt.BitChordApp` under the 64 KB
 * JVM method bytecode limit.
 */
internal object LocalMusicDialogRequests {
    val editTagsTarget = MutableStateFlow<Song?>(null)
    val songTagsUpdated = MutableSharedFlow<Song>(extraBufferCapacity = 4)
    val artworkTarget = MutableStateFlow<ArtworkEditRequest?>(null)
    val playlistCoverTarget = MutableStateFlow<String?>(null)
    val deleteDeviceTargets = MutableStateFlow<List<Song>>(emptyList())
    val customizeHubCategories = MutableStateFlow(false)

    fun openSongArtwork(song: Song) {
        val query = listOfNotNull(
            song.artist.takeIf { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) },
            song.albumName?.takeIf { it.isNotBlank() } ?: song.title.takeIf { it.isNotBlank() },
        ).joinToString(" ")
        artworkTarget.value = ArtworkEditRequest(
            songs = listOf(song),
            title = song.title,
            subtitle = song.artist,
            initialQuery = query,
            currentCoverUrl = song.thumbnailUrl,
            albumMode = false,
        )
    }

    fun openAlbumArtwork(
        title: String,
        subtitle: String,
        songs: List<Song>,
        currentCoverUrl: String?,
    ) {
        if (songs.isEmpty()) return
        val artist = subtitle.takeIf { it.isNotBlank() }
            ?: songs.firstNotNullOfOrNull { it.localAlbumArtist?.takeIf(String::isNotBlank) }
            ?: songs.firstOrNull()?.artist.orEmpty()
        val query = listOfNotNull(
            artist.takeIf { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) },
            title.takeIf { it.isNotBlank() },
        ).joinToString(" ")
        artworkTarget.value = ArtworkEditRequest(
            songs = songs,
            title = title,
            subtitle = artist,
            initialQuery = query,
            currentCoverUrl = currentCoverUrl ?: LocalArtwork.albumCover(songs),
            albumMode = true,
        )
    }

    fun openOnlinePlaylistArtwork(
        playlist: UserPlaylist,
        currentCoverUrl: String?,
    ) {
        artworkTarget.value = ArtworkEditRequest(
            songs = emptyList(),
            title = playlist.title,
            subtitle = playlist.subtitle.orEmpty(),
            initialQuery = playlist.title,
            currentCoverUrl = currentCoverUrl ?: playlist.thumbnailUrl,
            albumMode = false,
            onlinePlaylist = playlist,
            centerCropSquare = true,
        )
    }
}

@Composable
internal fun LocalMusicEffectsAndDialogs(
    viewModel: MainViewModel,
    topDetailBrowseId: String?,
    showFolderPicker: Boolean,
    showClearConfirm: Boolean,
    onDismissFolderPicker: () -> Unit,
    onDismissClearConfirm: () -> Unit,
    onRequestStorageForScan: (LocalMusicScanMode, List<LocalScanFolder>, List<LocalScanFolder>) -> Unit,
    onSongsDeleted: (List<Song>) -> Unit = {},
    onSongTagsUpdated: (Song) -> Unit = {},
    onArtworkUpdated: (List<Song>) -> Unit = {},
    onNotice: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val localMusicFolderUri by AppSettings.localMusicFolderUri.collectAsStateWithLifecycle()
    val localMusicScanMode by AppSettings.localMusicScanMode.collectAsStateWithLifecycle()
    val localMusicFolders by AppSettings.localMusicFolders.collectAsStateWithLifecycle()
    val localMusicExcludedFolders by AppSettings.localMusicExcludedFolders.collectAsStateWithLifecycle()
    val localLegacyScanMode by AppSettings.localLegacyScanMode.collectAsStateWithLifecycle()
    val localMusicMinDurationSec by AppSettings.localMusicMinDurationSec.collectAsStateWithLifecycle()
    val filterNonMusicAudio by AppSettings.filterNonMusicAudio.collectAsStateWithLifecycle()
    val localMusicRespectNomedia by AppSettings.localMusicRespectNomedia.collectAsStateWithLifecycle()
    val editTagsTarget by LocalMusicDialogRequests.editTagsTarget.collectAsStateWithLifecycle()
    val artworkTarget by LocalMusicDialogRequests.artworkTarget.collectAsStateWithLifecycle()
    val playlistCoverTarget by LocalMusicDialogRequests.playlistCoverTarget.collectAsStateWithLifecycle()
    val deleteDeviceTargets by LocalMusicDialogRequests.deleteDeviceTargets.collectAsStateWithLifecycle()
    val showCustomizeHub by LocalMusicDialogRequests.customizeHubCategories.collectAsStateWithLifecycle()
    val localHubHidden by AppSettings.localHubHiddenCategories.collectAsStateWithLifecycle()

    var pendingPlaylistCoverId by rememberSaveable { mutableStateOf<String?>(null) }
    fun applyPickedPlaylistCover(uri: android.net.Uri?) {
        val browseId = pendingPlaylistCoverId
        pendingPlaylistCoverId = null
        if (uri == null || browseId == null) return
        scope.launch {
            val normalized = ArtworkSearchRepository.decodeAndNormalizeJpeg(context, uri)
            if (normalized == null) {
                onNotice(context.getString(R.string.artwork_update_failed))
                return@launch
            }
            val newUrl = withContext(Dispatchers.IO) {
                OfflinePlaylists.setCustomCover(context, browseId, normalized)
            }
            if (newUrl != null) {
                viewModel.updateOfflinePlaylistCoverInOpenPages(browseId, newUrl)
                onNotice(context.getString(R.string.artwork_updated))
            } else {
                onNotice(context.getString(R.string.artwork_update_failed))
            }
        }
    }
    val playlistPhotoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
        onResult = ::applyPickedPlaylistCover,
    )
    val playlistFallbackPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
        onResult = ::applyPickedPlaylistCover,
    )
    LaunchedEffect(playlistCoverTarget) {
        val browseId = playlistCoverTarget ?: return@LaunchedEffect
        LocalMusicDialogRequests.playlistCoverTarget.value = null
        pendingPlaylistCoverId = browseId
        runCatching {
            playlistPhotoPicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        }.onFailure {
            runCatching { playlistFallbackPicker.launch("image/*") }.onFailure {
                pendingPlaylistCoverId = null
                onNotice(context.getString(R.string.artwork_update_failed))
            }
        }
    }

    val currentOnSongTagsUpdated by rememberUpdatedState(onSongTagsUpdated)
    LaunchedEffect(Unit) {
        LocalMusicDialogRequests.songTagsUpdated.collect { currentOnSongTagsUpdated(it) }
    }
    LaunchedEffect(Unit) {
        LocalStorageVolumes.volumeChanges(context).collect {
            delay(1_000)
            viewModel.refreshLocalLibraryIfConfigured()
        }
    }
    LaunchedEffect(Unit) {
        LocalLibraryIndex.scanCompletions.collect { result ->
            val msg = when {
                result.added == 0 && result.removed == 0 ->
                    context.getString(R.string.local_scan_up_to_date, result.total)
                result.added > 0 && result.removed == 0 ->
                    context.getString(R.string.local_scan_added, result.added, result.total)
                result.added == 0 && result.removed > 0 ->
                    context.getString(R.string.local_scan_removed, result.removed, result.total)
                else ->
                    context.getString(R.string.local_scan_updated, result.added, result.removed, result.total)
            }
            onNotice(msg)
        }
    }
    LaunchedEffect(
        localMusicFolderUri,
        localMusicScanMode,
        localMusicFolders,
        localMusicExcludedFolders,
        localLegacyScanMode,
        localMusicMinDurationSec,
        filterNonMusicAudio,
        localMusicRespectNomedia,
    ) {
        if (localMusicScanMode != LocalMusicScanMode.NOT_CONFIGURED) {
            viewModel.refreshLocalLibraryIfConfigured()
        }
        if (topDetailBrowseId == "local:all" || LocalGroups.folderOf(topDetailBrowseId) == "local:all") {
            viewModel.reloadLocalDetail(topDetailBrowseId!!)
        }
    }
    LaunchedEffect(topDetailBrowseId) {
        if (topDetailBrowseId == "local:all" && localMusicScanMode != LocalMusicScanMode.NOT_CONFIGURED) {
            viewModel.refreshLocalLibraryIfConfigured()
        }
    }
    if (showFolderPicker) {
        LocalFolderPickerDialog(
            initialMode = localMusicScanMode,
            initialFolders = localMusicFolders,
            initialExcludedFolders = localMusicExcludedFolders,
            onConfirm = { mode, folders, excluded ->
                onDismissFolderPicker()
                // Request audio/storage permission immediately for ALL_FOLDERS or any
                // SPECIFIC_FOLDERS scan when not granted yet so scanning starts right away.
                val needsPermission = !LocalMediaRepository.hasStoragePermission(context) && (
                    mode == LocalMusicScanMode.ALL_FOLDERS ||
                        folders.any { !it.isTreeUri } ||
                        folders.any { it.isTreeUri }
                    )
                if (needsPermission) {
                    onRequestStorageForScan(mode, folders, excluded)
                } else {
                    viewModel.startLocalScanFolders(mode, folders, excluded)
                }
            },
            onDismiss = onDismissFolderPicker,
        )
    }
    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = onDismissClearConfirm,
            containerColor = scheme.surface,
            titleContentColor = scheme.onSurface,
            textContentColor = scheme.onSurfaceVariant,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.local_clear_library_confirm_title)) },
            text = { Text(stringResource(R.string.local_clear_library_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDismissClearConfirm()
                        viewModel.clearLocalLibrary()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = AccentRed),
                ) {
                    Text(stringResource(R.string.local_clear_library), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onDismissClearConfirm,
                    colors = ButtonDefaults.textButtonColors(contentColor = scheme.onSurface),
                ) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
    editTagsTarget?.let { target ->
        LocalTagEditorDialog(
            song = target,
            onSaved = onSongTagsUpdated,
            onChangeArtwork = { LocalMusicDialogRequests.openSongArtwork(target) },
            onDismiss = { LocalMusicDialogRequests.editTagsTarget.value = null },
        )
    }
    artworkTarget?.let { req ->
        ArtworkPickerDialog(
            request = req,
            onApplied = { updated ->
                onArtworkUpdated(updated)
            },
            onSaveOnlinePlaylist = { playlist, jpeg ->
                viewModel.setOnlinePlaylistCover(playlist, jpeg.bytes) { result ->
                    val msg = when {
                        result.isSuccess -> context.getString(R.string.artwork_updated)
                        result.exceptionOrNull() is com.music.bitchord.data.innertube.Innertube.PlaylistEditRefusedException ->
                            context.getString(R.string.playlist_cover_upload_refused)
                        else -> context.getString(R.string.artwork_update_failed)
                    }
                    onNotice(msg)
                }
            },
            onDismiss = { LocalMusicDialogRequests.artworkTarget.value = null },
        )
    }
    if (deleteDeviceTargets.isNotEmpty()) {
        LocalDeleteFromDeviceDialog(
            songs = deleteDeviceTargets,
            onDeleted = onSongsDeleted,
            onDismiss = { LocalMusicDialogRequests.deleteDeviceTargets.value = emptyList() },
        )
    }
    if (showCustomizeHub) {
        LocalHubCustomizeDialog(
            hiddenCategories = localHubHidden,
            onToggle = { tabName, visible -> AppSettings.setLocalHubCategoryVisible(tabName, visible) },
            onReset = AppSettings::resetLocalHubCategories,
            onDismiss = { LocalMusicDialogRequests.customizeHubCategories.value = false },
        )
    }
}
