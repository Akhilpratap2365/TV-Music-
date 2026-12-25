package com.music.bitchord.ui.viewmodel

import android.app.Application
import android.content.Context
import com.music.bitchord.R
import com.music.bitchord.data.LocalGroup
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.LocalMediaRepository
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.playlist.preservePlaylistAddedOrder
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.download.Downloads
import com.music.bitchord.playback.AudioCache
import com.music.bitchord.ui.screens.CACHE_FOLDER_BROWSE_ID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns device Local Music scanning/root page, Downloads/Cache/SMB/WebDAV page
 * listing builders, and open-page metadata patching for [com.music.bitchord.ui.MainViewModel].
 */
internal class LocalLibraryViewModelDelegate(
    private val app: Application,
    private val scope: CoroutineScope,
    private val detailStack: MutableStateFlow<List<DetailPage>>,
    private val onLibrarySongsCleared: () -> Unit,
    private val onIndexedLocalSongsUpdated: (List<Song>) -> Unit,
    private val text: (Int) -> String,
) {
    private val _localRootPage = MutableStateFlow(
        DetailPage(
            browseId = "local:all",
            title = text(R.string.local_music),
            subtitle = text(R.string.audio_files_on_device),
            thumbnailUrl = null,
            songs = UiState.Success(com.music.bitchord.data.LocalLibraryIndex.songs.value),
            type = BrowseType.PLAYLIST,
        ),
    )
    val localRootPage: StateFlow<DetailPage> = _localRootPage.asStateFlow()

    @OptIn(FlowPreview::class)
    fun startObservers() {
        scope.launch(Dispatchers.IO) {
            delay(500)
            if (AppSettings.localMusicScanMode.value != com.music.bitchord.data.settings.LocalMusicScanMode.NOT_CONFIGURED) {
                com.music.bitchord.data.LocalLibraryIndex.get(app)
            }
        }
        scope.launch {
            AppSettings.filterNonMusicAudio.drop(1).collect {
                if (AppSettings.localMusicScanMode.value != com.music.bitchord.data.settings.LocalMusicScanMode.NOT_CONFIGURED) {
                    refreshLocalLibraryIfConfigured()
                }
            }
        }
        scope.launch {
            com.music.bitchord.data.LocalLibraryIndex.songs.collect { songs ->
                val scanMode = AppSettings.localMusicScanMode.value
                val rootSongsState = if (
                    songs.isEmpty() &&
                    scanMode != com.music.bitchord.data.settings.LocalMusicScanMode.NOT_CONFIGURED &&
                    !com.music.bitchord.data.LocalLibraryIndex.progress.value.isActive &&
                    !LocalMediaRepository.hasStoragePermission(app)
                ) {
                    UiState.Error(text(R.string.storage_required_read))
                } else {
                    UiState.Success(songs)
                }
                _localRootPage.value = _localRootPage.value.copy(songs = rootSongsState)
                onIndexedLocalSongsUpdated(songs)
                val currentStack = detailStack.value
                fun isLocalRootPage(id: String) =
                    id == "local:all" || com.music.bitchord.ui.screens.LocalFolderTab.fromCategoryBrowseId(id) != null
                if (currentStack.any { isLocalRootPage(it.browseId) || LocalGroups.folderOf(it.browseId) == "local:all" }) {
                    val updatedStack = withContext(Dispatchers.Default) {
                        currentStack.map { page ->
                            when {
                                isLocalRootPage(page.browseId) -> page.copy(songs = rootSongsState)
                                LocalGroups.folderOf(page.browseId) == "local:all" -> {
                                    val groupSongs = LocalGroups.songsOf(page.browseId, songs, useCachedGroup = false)
                                    val nextCover = if (LocalGroups.isAlbum(page.browseId)) {
                                        com.music.bitchord.data.LocalArtwork.albumCover(groupSongs) ?: page.thumbnailUrl
                                    } else {
                                        page.thumbnailUrl
                                    }
                                    page.copy(
                                        songs = UiState.Success(groupSongs),
                                        thumbnailUrl = nextCover,
                                    )
                                }
                                else -> page
                            }
                        }
                    }
                    val localPages = updatedStack.filter {
                        isLocalRootPage(it.browseId) || LocalGroups.folderOf(it.browseId) == "local:all"
                    }.associateBy { it.browseId }
                    detailStack.update { stack ->
                        stack.map { page ->
                            localPages[page.browseId]?.let {
                                page.copy(songs = it.songs, thumbnailUrl = it.thumbnailUrl ?: page.thumbnailUrl)
                            } ?: page
                        }
                    }
                }
            }
        }
        scope.launch {
            OfflinePlaylists.playlists.drop(1).collect { playlists ->
                val openOfflineIds = detailStack.value
                    .map { it.browseId }
                    .filter { OfflinePlaylists.isOfflinePlaylist(it) }
                    .distinct()
                openOfflineIds.forEach { browseId ->
                    if (playlists.any { it.browseId == browseId }) {
                        reloadLocalDetail(browseId)
                    }
                }
            }
        }
        scope.launch {
            com.music.bitchord.data.spotify.LocalPlaylistStore.playlists.drop(1).collect { playlists ->
                val openLocalIds = detailStack.value
                    .map { it.browseId }
                    .filter { id -> playlists.any { it.browseId == id } }
                    .distinct()
                openLocalIds.forEach { reloadLocalDetail(it) }
            }
        }
        scope.launch {
            // Emptied from Settings while the folder sits open underneath.
            AudioCache.contentsChanged.drop(1).collect {
                if (detailStack.value.any { page -> page.browseId == CACHE_FOLDER_BROWSE_ID }) {
                    reloadLocalDetail(CACHE_FOLDER_BROWSE_ID)
                }
            }
        }
        scope.launch {
            AppSettings.webdavUrl.drop(1).collect {
                reloadRemoteDetail(com.music.bitchord.data.webdav.WebDavConfig.BROWSE_ID)
            }
        }
        scope.launch {
            combine(
                AppSettings.smbHost,
                AppSettings.smbShare,
                AppSettings.smbBasePath,
                AppSettings.smbUsername,
                AppSettings.smbPassword,
            ) { fields -> fields.toList() }
                .drop(1)
                .debounce(300)
                .collect { reloadRemoteDetail(com.music.bitchord.data.smb.SmbConfig.BROWSE_ID) }
        }
        scope.launch {
            combine(
                AppSettings.jellyfinUrl,
                AppSettings.jellyfinUserId,
                AppSettings.jellyfinToken,
            ) { fields -> fields.toList() }
                .drop(1)
                .debounce(300)
                .collect { reloadRemoteDetail(com.music.bitchord.data.jellyfin.JellyfinConfig.BROWSE_ID) }
        }
    }

    private data class RemoteLibrary(
        val emptyRes: Int,
        val songs: suspend () -> List<Song>,
    )

    private fun remoteLibrary(browseId: String): RemoteLibrary? = when (browseId) {
        com.music.bitchord.data.webdav.WebDavConfig.BROWSE_ID ->
            RemoteLibrary(
                R.string.webdav_empty,
                com.music.bitchord.data.webdav.WebDavRepository::getSongs,
            )
        com.music.bitchord.data.smb.SmbConfig.BROWSE_ID ->
            RemoteLibrary(
                R.string.smb_empty,
                com.music.bitchord.data.smb.SmbRepository::getSongs,
            )
        com.music.bitchord.data.jellyfin.JellyfinConfig.BROWSE_ID ->
            RemoteLibrary(
                R.string.jellyfin_empty,
                com.music.bitchord.data.jellyfin.JellyfinRepository::getSongs,
            )
        else -> null
    }

    fun isRemoteLibrary(browseId: String): Boolean = remoteLibrary(browseId) != null

    private suspend fun remoteSongsState(remote: RemoteLibrary): UiState<List<Song>> {
        val result = try {
            Result.success(remote.songs())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
        return com.music.bitchord.data.remote.RemoteListing.state(result, text(remote.emptyRes))
    }

    private fun reloadRemoteDetail(browseId: String) {
        if (detailStack.value.any { page -> page.browseId == browseId }) {
            reloadLocalDetail(browseId)
        }
    }

    fun updateOfflinePlaylistCoverInOpenPages(browseId: String, coverUrl: String?) {
        detailStack.update { stack ->
            stack.map { page ->
                if (page.browseId == browseId) page.copy(thumbnailUrl = coverUrl) else page
            }
        }
    }

    fun onLocalSongMetadataUpdated(updated: Song, includeArtwork: Boolean = false) =
        onLocalSongsMetadataUpdated(listOf(updated), includeArtwork = includeArtwork)

    fun onLocalSongsMetadataUpdated(updatedSongs: Collection<Song>, includeArtwork: Boolean = false) {
        if (updatedSongs.isEmpty()) return
        val byVideoId = HashMap<String, Song>(updatedSongs.size)
        val byLocalUri = HashMap<String, Song>(updatedSongs.size)
        for (song in updatedSongs) {
            byVideoId[song.videoId] = song
            if (song.clipStartMs == null && !song.localUri.isNullOrBlank()) {
                byLocalUri[song.localUri!!] = song
            }
        }
        detailStack.update { stack ->
            stack.map { page ->
                val state = page.songs as? UiState.Success ?: return@map page
                var changed = false
                var firstUpdatedCover: String? = null
                val nextSongs = state.data.map { s ->
                    val updated = if (s.clipStartMs != null) {
                        byVideoId[s.videoId]
                    } else {
                        byVideoId[s.videoId] ?: s.localUri?.let { byLocalUri[it] }
                    }
                    if (updated != null) {
                        val patched = s.copy(
                            title = updated.title,
                            artist = updated.artist,
                            albumName = updated.albumName,
                            thumbnailUrl = if (includeArtwork) updated.thumbnailUrl else s.thumbnailUrl,
                            localAlbumArtwork = if (includeArtwork) updated.localAlbumArtwork else s.localAlbumArtwork,
                            localAlbumArtist = updated.localAlbumArtist,
                            trackNumber = updated.trackNumber,
                            localDiscNumber = updated.localDiscNumber,
                            localGenre = updated.localGenre,
                            localYear = updated.localYear,
                            localFileSizeBytes = updated.localFileSizeBytes ?: s.localFileSizeBytes,
                            localDateModifiedSeconds = updated.localDateModifiedSeconds ?: s.localDateModifiedSeconds,
                        )
                        if (patched != s) {
                            changed = true
                            if (includeArtwork && firstUpdatedCover == null) {
                                firstUpdatedCover = patched.localAlbumArtwork ?: patched.thumbnailUrl
                            }
                        }
                        patched
                    } else {
                        s
                    }
                }
                if (changed) {
                    val isLocalGroup = includeArtwork &&
                        page.browseId.startsWith("local:") &&
                        !page.browseId.startsWith("local:playlist:") &&
                        !page.browseId.startsWith("local:offline:")
                    val nextThumb = if (isLocalGroup) {
                        firstUpdatedCover ?: nextSongs.firstNotNullOfOrNull { it.localAlbumArtwork ?: it.thumbnailUrl }
                    } else {
                        page.thumbnailUrl
                    }
                    page.copy(songs = UiState.Success(nextSongs), thumbnailUrl = nextThumb)
                } else {
                    page
                }
            }
        }
    }

    fun openLocalGroup(group: LocalGroup) {
        if (detailStack.value.lastOrNull()?.browseId == group.browseId) return
        detailStack.value += DetailPage(
            browseId = group.browseId,
            title = group.title,
            subtitle = group.subtitle,
            thumbnailUrl = group.thumbnailUrl,
            songs = if (group.songs.isEmpty()) UiState.Error(text(R.string.no_tracks_here)) else UiState.Success(group.songs),
            type = group.type,
        )
    }

    fun openLocalCategory(tab: com.music.bitchord.ui.screens.LocalFolderTab, title: String) {
        val id = tab.categoryBrowseId()
        val currentSongs = com.music.bitchord.data.LocalLibraryIndex.songs.value
        val page = DetailPage(
            browseId = id,
            title = title,
            subtitle = "",
            thumbnailUrl = null,
            songs = UiState.Success(currentSongs),
            type = BrowseType.PLAYLIST,
        )
        detailStack.update { stack ->
            val top = stack.lastOrNull()?.browseId
            when {
                top == id -> stack
                top?.startsWith(com.music.bitchord.ui.screens.LocalFolderTab.CATEGORY_PREFIX) == true ->
                    stack.dropLast(1) + page
                else -> stack + page
            }
        }
    }

    fun retitleDetail(browseId: String, title: String) {
        if (title.isBlank()) return
        detailStack.value = detailStack.value.map { if (it.browseId == browseId) it.copy(title = title) else it }
    }

    fun refreshLocalLibrary() {
        if (AppSettings.localMusicScanMode.value == com.music.bitchord.data.settings.LocalMusicScanMode.NOT_CONFIGURED) return
        com.music.bitchord.data.LocalLibraryIndex.startScan(app, forceFull = false)
    }

    fun refreshLocalLibraryIfConfigured() {
        com.music.bitchord.data.LocalLibraryIndex.refreshIfConfigured(app)
    }

    fun forceFullLocalRescan() {
        if (AppSettings.localMusicScanMode.value == com.music.bitchord.data.settings.LocalMusicScanMode.NOT_CONFIGURED) return
        com.music.bitchord.data.LocalLibraryIndex.startScan(app, forceFull = true)
    }

    fun startLocalScanAll() {
        AppSettings.setLocalMusicScanMode(com.music.bitchord.data.settings.LocalMusicScanMode.ALL_FOLDERS)
        com.music.bitchord.data.LocalLibraryIndex.startScan(app, forceFull = false, restart = true)
    }

    fun startLocalScanFolders(
        mode: com.music.bitchord.data.settings.LocalMusicScanMode,
        folders: List<com.music.bitchord.data.settings.LocalScanFolder>,
        excluded: List<com.music.bitchord.data.settings.LocalScanFolder>,
    ) {
        AppSettings.setLocalMusicFolders(folders)
        AppSettings.setLocalMusicExcludedFolders(excluded)
        AppSettings.setLocalMusicScanMode(mode)
        com.music.bitchord.data.LocalLibraryIndex.startScan(app, forceFull = false, restart = true)
    }

    fun cancelLocalScan() {
        com.music.bitchord.data.LocalLibraryIndex.cancelScan()
    }

    fun clearLocalLibrary() {
        scope.launch {
            com.music.bitchord.data.LocalLibraryIndex.clearLibrary(app)
            onLibrarySongsCleared()
            _localRootPage.value = _localRootPage.value.copy(songs = UiState.Success(emptyList()))
            detailStack.value = detailStack.value.map { page ->
                if (page.browseId == "local:all") page.copy(songs = UiState.Success(emptyList())) else page
            }
        }
    }

    fun reloadLocalDetail(browseId: String) {
        scope.launch {
            val state = localPageState(browseId) ?: return@launch
            if (browseId == "local:all") {
                _localRootPage.value = _localRootPage.value.copy(songs = state)
            }
            val offline = OfflinePlaylists.get(browseId)
            val imported = com.music.bitchord.data.spotify.LocalPlaylistStore.getPlaylist(browseId)
            val refreshedTitle = offline?.title ?: imported?.title
            val refreshedSubtitle = when {
                offline != null -> {
                    val count = (state as? UiState.Success)?.data?.size ?: 0
                    app.resources.getQuantityString(R.plurals.song_count_plural, count, count)
                }
                imported != null -> {
                    val count = (state as? UiState.Success)?.data?.size ?: 0
                    app.getString(R.string.local_playlist_subtitle, count)
                }
                else -> null
            }
            val refreshedThumb = when {
                offline != null -> offline.customCoverUrl()
                imported != null -> (state as? UiState.Success)?.data
                    ?.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl
                else -> null
            }
            detailStack.value = detailStack.value.map {
                if (it.browseId == browseId) {
                    it.copy(
                        songs = state,
                        title = refreshedTitle?.takeIf(String::isNotBlank) ?: it.title,
                        subtitle = refreshedSubtitle ?: it.subtitle,
                        thumbnailUrl = if (offline != null) refreshedThumb else (refreshedThumb ?: it.thumbnailUrl),
                    )
                } else it
            }
        }
    }

    suspend fun indexedOrFetchLocalMusic(context: Context): List<Song> {
        if (com.music.bitchord.data.LocalLibraryIndex.clearing.value ||
            AppSettings.localMusicScanMode.value == com.music.bitchord.data.settings.LocalMusicScanMode.NOT_CONFIGURED
        ) {
            return emptyList()
        }
        val live = com.music.bitchord.data.LocalLibraryIndex.songs.value
        if (live.isNotEmpty()) return live
        return LocalMediaRepository.getLocalMusic(context)
    }

    suspend fun localPageState(browseId: String): UiState<List<Song>>? {
        fun nonEmpty(songs: List<Song>, empty: () -> String): UiState<List<Song>> =
            if (songs.isEmpty()) UiState.Error(empty()) else UiState.Success(songs)

        if (OfflinePlaylists.isOfflinePlaylist(browseId)) {
            val playlist = OfflinePlaylists.get(browseId) ?: return UiState.Error(text(R.string.no_tracks_here))
            val indexed = indexedOrFetchLocalMusic(app).associateBy { OfflinePlaylists.likeKey(it) }
            val present = LocalMediaRepository.present(app, playlist.songs)
            return nonEmpty(present.map { song ->
                indexed[OfflinePlaylists.likeKey(song)]?.let { row ->
                    song.copy(
                        thumbnailUrl = row.thumbnailUrl,
                        localPath = row.localPath ?: song.localPath,
                        localDateAddedSeconds = row.localDateAddedSeconds ?: song.localDateAddedSeconds,
                        localDateModifiedSeconds = row.localDateModifiedSeconds ?: song.localDateModifiedSeconds,
                        trackNumber = row.trackNumber ?: song.trackNumber,
                        sourceHiRes = row.sourceHiRes,
                        localAlbumArtist = row.localAlbumArtist ?: song.localAlbumArtist,
                        localDiscNumber = row.localDiscNumber ?: song.localDiscNumber,
                        localSampleRateHz = row.localSampleRateHz ?: song.localSampleRateHz,
                        localBitsPerSample = row.localBitsPerSample ?: song.localBitsPerSample,
                        localChannels = row.localChannels ?: song.localChannels,
                        localFormat = row.localFormat ?: song.localFormat,
                        localGenre = row.localGenre ?: song.localGenre,
                        localYear = row.localYear ?: song.localYear,
                        localAlbumArtwork = row.localAlbumArtwork,
                    )
                } ?: song
            }) {
                text(if (playlist.isLiked) R.string.offline_liked_empty else R.string.offline_playlist_empty)
            }
        }
        com.music.bitchord.data.spotify.LocalPlaylistStore.getPlaylist(browseId)?.let { playlist ->
            return nonEmpty(playlist.songs) { text(R.string.spotify_import_empty_playlist) }
        }
        remoteLibrary(browseId)?.let { return remoteSongsState(it) }
        LocalGroups.folderOf(browseId)?.let { folderId ->
            return when (val folder = localPageState(folderId)) {
                is UiState.Success -> nonEmpty(withContext(Dispatchers.Default) { LocalGroups.songsOf(browseId, folder.data) }) {
                    text(R.string.no_tracks_here)
                }
                null -> UiState.Error(text(R.string.no_tracks_here))
                else -> folder
            }
        }
        return when {
            Downloads.recordIdOf(browseId) != null ->
                nonEmpty(downloadedPlaylist(browseId)) { text(R.string.downloaded_playlist_empty) }
            browseId == "local:downloads" ->
                nonEmpty(Downloads.getDownloadedSongs(app)) { "No downloaded tracks" }
            browseId == CACHE_FOLDER_BROWSE_ID -> cachedSongsState()
            browseId == "local:all" || com.music.bitchord.ui.screens.LocalFolderTab.fromCategoryBrowseId(browseId) != null -> {
                val mode = AppSettings.localMusicScanMode.value
                if (mode == com.music.bitchord.data.settings.LocalMusicScanMode.NOT_CONFIGURED) {
                    UiState.Success(emptyList())
                } else {
                    val current = indexedOrFetchLocalMusic(app)
                    if (current.isNotEmpty() || com.music.bitchord.data.LocalLibraryIndex.progress.value.isActive) {
                        UiState.Success(current)
                    } else {
                        val hasSaf = mode == com.music.bitchord.data.settings.LocalMusicScanMode.SPECIFIC_FOLDERS &&
                            AppSettings.localMusicFolders.value.any { it.isTreeUri }
                        val hasExternalUsbOrAllFiles = com.music.bitchord.data.LocalFileOps.hasAllFilesAccess() ||
                            withContext(Dispatchers.IO) {
                                com.music.bitchord.data.LocalStorageVolumes.readableExternalVolumes(app).isNotEmpty()
                            }
                        if (LocalMediaRepository.hasStoragePermission(app) || hasSaf || hasExternalUsbOrAllFiles) {
                            UiState.Success(emptyList())
                        } else {
                            UiState.Error(text(R.string.storage_required_read))
                        }
                    }
                }
            }
            else -> null
        }
    }

    private fun withDownloadedPlaylistChronology(collectionId: String, songs: List<Song>): List<Song> {
        val collection = Downloads.collections.value[collectionId]
        if (collection?.playlist != true) return songs
        val newestFirst = collectionId == YtMusicRepository.LIKED_MUSIC || collectionId == "LM"
        return preservePlaylistAddedOrder(null, songs, newestFirst = newestFirst)
    }

    private suspend fun downloadedPlaylist(browseId: String): List<Song> {
        val id = Downloads.recordIdOf(browseId) ?: return emptyList()
        return withDownloadedPlaylistChronology(id, Downloads.getCollectionSongs(app, id))
    }

    suspend fun downloadedCopyOf(browseId: String): List<Song> {
        val bare = browseId.removePrefix("VL")
        val id = Downloads.collections.value.keys.firstOrNull { it.removePrefix("VL") == bare } ?: return emptyList()
        return withDownloadedPlaylistChronology(id, Downloads.getCollectionSongs(app, id))
    }

    private suspend fun cachedSongsState(): UiState<List<Song>> {
        val songs = AudioCache.cachedSongs().map { it.song }
        return if (songs.isEmpty()) UiState.Error(text(R.string.cached_songs_empty)) else UiState.Success(songs)
    }
}
