package com.music.bitchord.ui.screens

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.LocalGroup
import com.music.bitchord.data.LocalLibraryCoordinator
import com.music.bitchord.data.LocalMediaRepository
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.LibraryViewType
import com.music.bitchord.data.settings.LocalMusicLayout
import com.music.bitchord.data.settings.LocalMusicScanMode
import com.music.bitchord.data.settings.LocalMusicSort
import com.music.bitchord.data.settings.LocalMusicViewPrefs
import com.music.bitchord.data.webdav.WebDavConfig
import com.music.bitchord.download.Downloads
import com.music.bitchord.playback.QueueShuffle
import com.music.bitchord.playback.QueueSource
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.components.BrowseTarget
import com.music.bitchord.ui.components.shareLocalSongs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Restores a [LocalFolderState] for [browseId] from [LocalMusicViewPrefs], keeping
 * exact key/value compatibility with [com.music.bitchord.data.stats.Backup].
 */
internal fun restoreLocalFolderState(
    prefs: SharedPreferences,
    browseId: String,
    folderTabs: List<LocalFolderTab>,
    localCategory: LocalFolderTab?,
    restoreScroll: Boolean,
): LocalFolderState = LocalFolderState().apply {
    hiResOnly = LocalMusicViewPrefs.getHiResOnly(prefs, browseId)
    groupSorts = LocalFolderTab.entries.mapNotNull { group ->
        LocalMusicViewPrefs.getTabSort(prefs, browseId, group.name, group.sortOptions)
            ?.let { group to it }
    }.toMap()
    viewTypes = LocalFolderTab.entries.mapNotNull { group ->
        LocalMusicViewPrefs.getTabViewType(prefs, browseId, group.name)
            ?.let { group to it }
    }.toMap()
    if (restoreScroll) {
        savedScrollByTab = LocalFolderTab.entries.mapNotNull { group ->
            LocalMusicViewPrefs.getScrollPosition(prefs, browseId, group.name)
                ?.let { group to it }
        }.toMap()
    }
    tab = localCategory ?: folderTabs.firstOrNull() ?: LocalFolderTab.SONGS
}

@Composable
internal fun localFolderTabsFor(
    isDeviceHub: Boolean,
    localCategory: LocalFolderTab?,
): List<LocalFolderTab> {
    if (localCategory != null) return listOf(localCategory)
    if (!isDeviceHub) return LocalFolderTab.BASIC
    val layout by AppSettings.localMusicLayout.collectAsStateWithLifecycle()
    if (layout == LocalMusicLayout.HUB) return emptyList()
    val hidden by AppSettings.localHubHiddenCategories.collectAsStateWithLifecycle()
    return remember(hidden) {
        LocalFolderTab.DEVICE.filter { it.name !in hidden }.ifEmpty { listOf(LocalFolderTab.SONGS) }
    }
}

@Immutable
internal data class LocalFolderHostCallbacks(
    val openBrowseMenu: (BrowseTarget) -> Unit,
    val uploadToWebDav: (List<Song>) -> Unit,
    val downloadFromCache: (List<Song>) -> Unit,
    val removeFromCache: (List<Song>) -> Unit,
    val onCreateOfflinePlaylist: () -> Unit,
    val importLocalPlaylist: () -> Unit,
    val onRequestAllFoldersScanPermission: () -> Unit,
    val onOpenFolderPicker: () -> Unit,
    val playSongsNext: (List<Song>) -> Unit,
    val addSongsToQueue: (List<Song>) -> Unit,
    val onOpenDownloadsPlaylistPicker: (List<Song>) -> Unit,
    val onOpenOfflinePlaylistPicker: (List<Song>) -> Unit,
    val playFrom: (List<Song>, Int, QueueSource) -> Unit,
    val showQueueNotice: (String) -> Unit,
)

/**
 * Builds the [LocalFolder] descriptor for a device/downloads/cache detail page.
 * Extracted out of `MainActivity.BitChordApp` to keep `BitChordApp` well below
 * the 64 KB JVM method bytecode limit and the DEX register budget.
 */
@Composable
internal fun rememberLocalFolderConfig(
    context: Context,
    scope: CoroutineScope,
    page: DetailPage,
    localFolderStates: MutableMap<String, LocalFolderState>,
    savedCollections: Map<String, *>,
    offlinePlaylistGroups: List<LocalGroup>,
    localMusicScanMode: LocalMusicScanMode,
    webdavUrl: String,
    folderSort: LocalMusicSort,
    folderViewType: LibraryViewType,
    viewModel: MainViewModel,
    callbacks: LocalFolderHostCallbacks,
): LocalFolder {
    val isDownloads = page.browseId == "local:downloads"
    val isCache = page.browseId == CACHE_FOLDER_BROWSE_ID
    val localCategory = LocalFolderTab.fromCategoryBrowseId(page.browseId)
    val isDeviceHub = page.browseId == "local:all"
    // The whole device: the Walkman Hub (`local:all`) and each
    // pill-free category page (`local:cat:<TAB>`) under it.
    val isDevice = isDeviceHub || localCategory != null
    val folderSongs = (page.songs as? UiState.Success)?.data.orEmpty()
    val downloadCollections = remember(folderSongs, savedCollections, isDownloads) {
        if (isDownloads) Downloads.collectionsAmong(folderSongs) else emptyList()
    }
    val folderTabs = localFolderTabsFor(isDeviceHub, localCategory)
    val resolvedState = localFolderStates.getOrPut(page.browseId) {
        restoreLocalFolderState(
            prefs = LocalMusicViewPrefs.prefs(context),
            browseId = page.browseId,
            folderTabs = folderTabs,
            localCategory = localCategory,
            restoreScroll = isDevice,
        )
    }
    LaunchedEffect(resolvedState, folderTabs) {
        if (folderTabs.isNotEmpty() && resolvedState.tab !in folderTabs) {
            resolvedState.tab = folderTabs.first()
        }
    }
    return LocalFolder(
        state = resolvedState,
        sort = folderSort,
        viewType = folderViewType,
        collections = downloadCollections,
        selectable = isDownloads || isCache || isDevice,
        onOpenGroup = viewModel::openLocalGroup,
        onOpenCategory = if (isDeviceHub) viewModel::openLocalCategory else null,
        onGroupLongPress = { group ->
            callbacks.openBrowseMenu(
                BrowseTarget(
                    browseId = group.browseId,
                    title = group.title,
                    subtitle = group.subtitle,
                    thumbnailUrl = group.thumbnailUrl,
                    type = group.type,
                    songs = group.songs,
                    downloadId = group.downloadId,
                ),
            )
        },
        onDelete = if (isDownloads) {
            { selected ->
                scope.launch {
                    Downloads.deleteBatch(context, selected.map { it.videoId })
                }
            }
        } else {
            null
        },
        onUpload = if (isDownloads && WebDavConfig.isConfigured(webdavUrl)) {
            { selected -> callbacks.uploadToWebDav(selected) }
        } else {
            null
        },
        onDownload = if (isCache) callbacks.downloadFromCache else null,
        onRemoveFromCache = if (isCache) callbacks.removeFromCache else null,
        tabs = folderTabs,
        playlists = if (isDevice) offlinePlaylistGroups else emptyList(),
        onCreatePlaylist = if (isDevice) callbacks.onCreateOfflinePlaylist else null,
        onImportPlaylist = if (isDevice) callbacks.importLocalPlaylist else null,
        onRefreshIndex = if (isDevice) viewModel::refreshLocalLibrary else null,
        isNotConfigured = isDevice && localMusicScanMode == LocalMusicScanMode.NOT_CONFIGURED,
        onSearchAllFolders = if (isDevice) {
            {
                if (LocalMediaRepository.hasStoragePermission(context)) {
                    viewModel.startLocalScanAll()
                } else {
                    callbacks.onRequestAllFoldersScanPermission()
                }
            }
        } else {
            null
        },
        onSearchSpecificFolders = if (isDevice) callbacks.onOpenFolderPicker else null,
        onCancelScan = if (isDevice) viewModel::cancelLocalScan else null,
        onManageFolders = if (isDevice) callbacks.onOpenFolderPicker else null,
        onPlayNext = if (isDevice) callbacks.playSongsNext else null,
        onAddToQueue = if (isDevice) callbacks.addSongsToQueue else null,
        onAddToPlaylist = when {
            isDownloads -> callbacks.onOpenDownloadsPlaylistPicker
            isDevice -> callbacks.onOpenOfflinePlaylistPicker
            else -> null
        },
        onFavoriteSelected = if (isDevice) {
            { sel ->
                sel.forEach { s -> if (!OfflinePlaylists.isLiked(s)) OfflinePlaylists.toggleLike(s) }
            }
        } else {
            null
        },
        onShuffleSelected = if (isDevice) {
            { sel ->
                if (sel.isNotEmpty()) {
                    QueueShuffle.enableForNextQueue()
                    callbacks.playFrom(
                        sel,
                        sel.indices.random(),
                        QueueSource(page.title, PlaybackSourceType.BROWSE, page.browseId),
                    )
                }
            }
        } else {
            null
        },
        onShareSelected = if (isDevice) { sel -> shareLocalSongs(context, sel) } else null,
        onRemoveFromLibrary = if (isDevice) {
            { sel ->
                LocalLibraryCoordinator.onLocalSongsHidden(sel)
                callbacks.showQueueNotice(context.getString(R.string.local_removed_from_library))
            }
        } else {
            null
        },
        onDeleteFromDevice = if (isDevice) {
            { sel -> LocalMusicDialogRequests.deleteDeviceTargets.value = sel }
        } else {
            null
        },
    )
}
