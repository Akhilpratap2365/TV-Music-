package com.music.bitchord.ui.viewmodel

import android.app.Application
import com.music.bitchord.data.LikedOrderStore
import com.music.bitchord.data.PlaylistMembershipIndex
import com.music.bitchord.data.PlaylistMutationCoordinator
import com.music.bitchord.data.PlaylistSnapshotCache
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.LibraryPage
import com.music.bitchord.data.model.LibraryState
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.UserPlaylist
import com.music.bitchord.data.playlist.dedupeSongsByVideoId
import com.music.bitchord.data.playlist.playlistEntryKey
import com.music.bitchord.data.model.hasYouTubeIdentity
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns playlist management operations (rename, reorder, custom Liked Music
 * ordering, delete, and ownership checks) for [com.music.bitchord.ui.MainViewModel].
 */
internal class PlaylistManagementViewModelDelegate(
    private val app: Application,
    private val scope: CoroutineScope,
    private val signedIn: StateFlow<Boolean>,
    private val libraryState: MutableStateFlow<UiState<LibraryPage>>,
    private val detailStack: MutableStateFlow<List<DetailPage>>,
    private val playlistsState: MutableStateFlow<List<UserPlaylist>>,
    private val playlistOwnedState: MutableStateFlow<Map<String, Boolean>>,
    private val playlistCacheListener: () -> String?,
    private val requireSignIn: () -> Boolean,
    private val markLibraryStale: () -> Unit,
    private val setPlaylistTitle: (UserPlaylist, String) -> Unit,
    private val syncPlaylistPresentation: (String, String?, String?, String?) -> Unit,
    private val editPlaylistShelf: ((List<ShelfItem>) -> List<ShelfItem>) -> Unit,
    private val showPlaylistEditFailure: () -> Unit,
    private val onDetailStackShrunk: (Int) -> Unit,
    private val applyLocalPlaylistAdds: suspend (String, List<Pair<Song, String?>>, Boolean) -> Unit,
) {
    /** Guards against a second lookup while the first is still out. */
    private val ownershipInFlight = mutableSetOf<String>()
    private val libraryTogglesInFlight = HashSet<String>()

    fun clearOwnershipInFlight() {
        ownershipInFlight.clear()
    }

    /**
     * Renames a playlist, and says so everywhere it is named — see
     * [setPlaylistTitle]. Renaming is nearly always done from the playlist's
     * own page or its card, so there is always something on screen still
     * showing the old name.
     */
    fun renamePlaylist(playlist: UserPlaylist, title: String) {
        if (!requireSignIn()) return
        val name = title.trim()
        if (name.isBlank() || name == playlist.title.trim()) return
        val normalizedId = playlist.playlistId.removePrefix("VL")
        val normalized = if (normalizedId == playlist.playlistId) playlist else playlist.copy(playlistId = normalizedId)
        scope.launch {
            YtMusicRepository.renamePlaylist(normalized.playlistId, name).fold(
                onSuccess = {
                    setPlaylistTitle(normalized, name)
                    playlistCacheListener()?.let { listener ->
                        PlaylistSnapshotCache.recordPlaylistRenamed(listener, normalized.browseId, name)
                        PlaylistSnapshotCache.updateMetadata(
                            app, listener, normalized.browseId, title = name,
                        )
                    }
                    markLibraryStale()
                },
                onFailure = { showPlaylistEditFailure() },
            )
        }
    }

    /**
     * Uploads a square JPEG cover to YouTube Music for an owned playlist, then
     * propagates the returned official thumbnail across open pages, cache, and shelves.
     */
    fun setOnlinePlaylistCover(
        playlist: UserPlaylist,
        jpegBytes: ByteArray,
        onResult: (Result<String?>) -> Unit = {},
    ) {
        if (!requireSignIn()) {
            onResult(Result.failure(IllegalStateException("Not signed in")))
            return
        }
        val normalizedId = playlist.playlistId.removePrefix("VL")
        val normalized = if (normalizedId == playlist.playlistId) playlist else playlist.copy(playlistId = normalizedId)
        val previousUrl = normalized.thumbnailUrl
        scope.launch {
            val result = YtMusicRepository.setPlaylistCustomThumbnail(normalized.playlistId, jpegBytes)
            result.onSuccess { newUrl ->
                applyUpdatedPlaylistCover(normalized, newUrl, previousUrl)
            }
            onResult(result)
        }
    }

    private suspend fun applyUpdatedPlaylistCover(
        playlist: UserPlaylist,
        newUrl: String?,
        previousUrl: String?,
    ) {
        if (!newUrl.isNullOrBlank()) {
            syncPlaylistPresentation(playlist.browseId, null, null, newUrl)
            playlistCacheListener()?.let { listener ->
                PlaylistSnapshotCache.updateMetadata(
                    app, listener, playlist.browseId, thumbnailUrl = newUrl,
                )
            }
        }
        markLibraryStale()
        // YouTube's CDN can serve the previous cover briefly right after an edit;
        // do one short delayed refresh when no new URL was returned yet.
        if (newUrl.isNullOrBlank() || newUrl == previousUrl) {
            scope.launch {
                kotlinx.coroutines.delay(2_000L)
                val refreshed = YtMusicRepository.fetchPlaylistThumbnailUrl(playlist.playlistId)
                if (!refreshed.isNullOrBlank() && refreshed != previousUrl) {
                    syncPlaylistPresentation(playlist.browseId, null, null, refreshed)
                    playlistCacheListener()?.let { listener ->
                        PlaylistSnapshotCache.updateMetadata(
                            app, listener, playlist.browseId, thumbnailUrl = refreshed,
                        )
                    }
                    markLibraryStale()
                }
            }
        }
    }

    fun applyLikedOrderIfNeeded(
        browseId: String,
        listener: String?,
        songs: List<Song>,
    ): List<Song> {
        if (browseId != YtMusicRepository.LIKED_MUSIC || listener == null) return songs
        return LikedOrderStore.apply(app, listener, songs)
    }

    fun hasCustomLikedOrder(): Boolean {
        val listener = playlistCacheListener() ?: return false
        return LikedOrderStore.hasCustomOrder(app, listener)
    }

    /**
     * Loads the playlist's entries for the reorder screen, cache-first so cached
     * playlists open immediately while a non-blocking background sync checks for
     * upstream YouTube Music changes.
     */
    fun loadPlaylistEntries(playlist: UserPlaylist, onResult: (Result<List<Song>>) -> Unit) {
        if (!requireSignIn()) return onResult(Result.failure(IllegalStateException("signed out")))
        scope.launch {
            val listener = playlistCacheListener()
            val isLiked = playlist.browseId == YtMusicRepository.LIKED_MUSIC

            if (isLiked) {
                val cached = listener?.let { PlaylistSnapshotCache.read(app, it, playlist.browseId)?.songs }
                val openSongs = detailStack.value
                    .firstOrNull { it.browseId == playlist.browseId }
                    ?.let { (it.songs as? UiState.Success)?.data }
                val fastSongs = cached ?: openSongs
                if (fastSongs != null) {
                    val ordered = dedupeSongsByVideoId(
                        if (cached != null) applyLikedOrderIfNeeded(playlist.browseId, listener, cached)
                        else fastSongs,
                    )
                    onResult(Result.success(ordered))
                    if (listener != null) {
                        PlaylistSnapshotCache.requestSync(app, listener, playlist.browseId, force = false)
                    }
                    return@launch
                }
                val fetched = YtMusicRepository.allSongs(playlist.browseId).map { rows ->
                    val reconciled = PlaylistSnapshotCache.reconcileSongs(
                        listener, playlist.browseId, rows, serverIsComplete = true,
                    )
                    dedupeSongsByVideoId(applyLikedOrderIfNeeded(playlist.browseId, listener, reconciled))
                }
                onResult(fetched)
                return@launch
            }

            // Real owned playlist: instant cache-first when every row already carries setVideoId.
            val cached = listener?.let { PlaylistSnapshotCache.read(app, it, playlist.browseId)?.songs }
            if (!cached.isNullOrEmpty() && cached.all { !it.setVideoId.isNullOrBlank() }) {
                onResult(Result.success(cached))
                PlaylistSnapshotCache.requestSync(app, listener, playlist.browseId, force = false)
                return@launch
            }
            onResult(YtMusicRepository.playlistEntries(playlist.browseId))
        }
    }

    /**
     * Saves a new running order for [playlist].
     * - For Liked Music (`VLLM`), persists the user's custom order locally via
     *   [LikedOrderStore] (YouTube Music does not support remote reordering of `LM`)
     *   and updates the open page + Library immediately.
     * - For real playlists, sends the fewest moves from [original] to [reordered]
     *   to YouTube Music and updates the cache + open page immediately.
     */
    fun reorderPlaylist(
        playlist: UserPlaylist,
        original: List<Song>,
        reordered: List<Song>,
        onResult: (Boolean) -> Unit = {},
    ) {
        if (!requireSignIn()) return onResult(false)
        val normalizedBrowseId = PlaylistSnapshotCache.normalizeOnlineBrowseId(playlist.browseId)
        val normalizedPlaylistId = playlist.playlistId.removePrefix("VL")
        if (normalizedBrowseId == YtMusicRepository.LIKED_MUSIC) {
            val listener = playlistCacheListener() ?: return onResult(false)
            scope.launch {
                val reorderedIds = reordered.map { it.videoId }
                val reorderedSet = reorderedIds.toHashSet()
                val fullOrderIds = withContext(Dispatchers.IO) {
                    val cachedTailIds = PlaylistSnapshotCache.read(app, listener, YtMusicRepository.LIKED_MUSIC)
                        ?.songs
                        ?.map { it.videoId }
                        ?.filterNot { it in reorderedSet }
                        .orEmpty()
                    val combined = reorderedIds + cachedTailIds
                    LikedOrderStore.save(app, listener, combined)
                    combined
                }
                val fullSongs = withContext(Dispatchers.IO) {
                    val cached = PlaylistSnapshotCache.read(app, listener, YtMusicRepository.LIKED_MUSIC)?.songs
                    if (cached != null) {
                        val byId = cached.associateBy { it.videoId }
                        fullOrderIds.mapNotNull { byId[it] }.ifEmpty { reordered }
                    } else {
                        reordered
                    }
                }
                applyLikedSongsToUi(fullSongs)
                onResult(true)
            }
            return
        }
        scope.launch {
            YtMusicRepository.reorderPlaylist(
                normalizedPlaylistId,
                current = original.mapNotNull { it.setVideoId },
                target = reordered.mapNotNull { it.setVideoId },
            ).fold(
                onSuccess = {
                    markLibraryStale()
                    val reorderedKeys = reordered.map(::playlistEntryKey).toSet()
                    playlistCacheListener()?.let { listener ->
                        PlaylistSnapshotCache.mutate(app, listener, normalizedBrowseId) { rows ->
                            if (rows.size == reordered.size &&
                                rows.map(::playlistEntryKey).toSet() == reorderedKeys
                            ) reordered else rows
                        }
                    }
                    detailStack.value = detailStack.value.map { page ->
                        val songsState = page.songs
                        if (page.browseId != normalizedBrowseId || songsState !is UiState.Success) {
                            page
                        } else {
                            val openSongs = songsState.data
                            if (openSongs.size == reordered.size &&
                                openSongs.map(::playlistEntryKey).toSet() == reorderedKeys
                            ) {
                                page.copy(songs = UiState.Success(reordered.withArtwork(page.thumbnailUrl)))
                            } else {
                                page
                            }
                        }
                    }
                    onResult(true)
                },
                onFailure = {
                    // If the playlist was concurrently edited elsewhere, force a fresh sync
                    // so the cached order catches up with YouTube Music.
                    playlistCacheListener()?.let { listener ->
                        PlaylistSnapshotCache.requestSync(app, listener, normalizedBrowseId, force = true)
                    }
                    onResult(false)
                },
            )
        }
    }

    /** Clears the local custom order for Liked Music and restores YouTube Music's default order immediately. */
    fun resetLikedOrder(
        onOrderRestored: (List<Song>) -> Unit = {},
        onResult: (Boolean) -> Unit = {},
    ) {
        val listener = playlistCacheListener() ?: return onResult(false)
        scope.launch {
            val natural = withContext(Dispatchers.IO) {
                LikedOrderStore.clear(app, listener)
                PlaylistSnapshotCache.read(app, listener, YtMusicRepository.LIKED_MUSIC)?.songs
            }
            if (natural != null) {
                applyLikedSongsToUi(natural)
                onOrderRestored(natural)
            } else {
                PlaylistSnapshotCache.requestSync(app, listener, YtMusicRepository.LIKED_MUSIC, force = true)
            }
            onResult(true)
        }
    }

    private fun applyLikedSongsToUi(songs: List<Song>) {
        val library = (libraryState.value as? UiState.Success)?.data
        if (library != null) {
            val updatedLiked = songs.take(100)
            if (library.likedSongs != updatedLiked) {
                libraryState.value = UiState.Success(library.copy(likedSongs = updatedLiked))
            }
        }
        detailStack.value = detailStack.value.map { page ->
            if (page.browseId != YtMusicRepository.LIKED_MUSIC || page.songs !is UiState.Success) {
                page
            } else {
                page.copy(songs = UiState.Success(songs.withArtwork(page.thumbnailUrl)))
            }
        }
    }

    fun deletePlaylist(playlist: UserPlaylist, onDeleted: () -> Unit = {}) {
        if (!requireSignIn()) return
        val normalizedId = playlist.playlistId.removePrefix("VL")
        val normalizedBrowseId = "VL$normalizedId"
        if (!PlaylistMutationCoordinator.tryBeginDelete(normalizedBrowseId)) return
        scope.launch {
            try {
                YtMusicRepository.deletePlaylist(normalizedId).fold(
                    onSuccess = {
                        playlistCacheListener()?.let { listener ->
                            PlaylistSnapshotCache.remove(app, listener, normalizedBrowseId)
                        }
                        AppSettings.unpinPlaylist(normalizedBrowseId)
                        PlaylistMembershipIndex.onOnlinePlaylistDeleted(normalizedBrowseId)
                        playlistOwnedState.update { it - normalizedBrowseId - normalizedId }
                        playlistsState.value = playlistsState.value
                            .filterNot { it.playlistId.removePrefix("VL") == normalizedId }
                        editPlaylistShelf { items ->
                            items.filterNot { item ->
                                val bid = item.browseId
                                bid == normalizedBrowseId || bid == normalizedId
                            }
                        }
                        detailStack.value = detailStack.value
                            .filterNot { it.browseId == normalizedBrowseId || it.browseId == normalizedId }
                        onDetailStackShrunk(detailStack.value.size)
                        markLibraryStale()
                        onDeleted()
                    },
                    onFailure = { showPlaylistEditFailure() },
                )
            } finally {
                PlaylistMutationCoordinator.endDelete(normalizedBrowseId)
            }
        }
    }

    /** Removes a non-owned saved playlist from the user's YouTube Music library. */
    fun removeSavedPlaylist(browseId: String, onRemoved: () -> Unit = {}) {
        if (!requireSignIn()) return
        val normalizedBrowseId = PlaylistSnapshotCache.normalizeOnlineBrowseId(browseId)
        val playlistId = normalizedBrowseId.removePrefix("VL")
        if (playlistId.isBlank()) return
        if (!PlaylistMutationCoordinator.tryBeginDelete(normalizedBrowseId)) return
        scope.launch {
            try {
                YtMusicRepository.setSaved(playlistId, false).fold(
                    onSuccess = {
                        val unsavedState = LibraryState(playlistId, saved = false)
                        playlistCacheListener()?.let { listener ->
                            PlaylistSnapshotCache.recordPlaylistRemovedFromLibrary(listener, normalizedBrowseId)
                            PlaylistSnapshotCache.updateLibraryState(app, listener, normalizedBrowseId, unsavedState)
                        }
                        AppSettings.unpinPlaylist(normalizedBrowseId)
                        PlaylistMembershipIndex.onOnlinePlaylistDeleted(normalizedBrowseId)
                        playlistsState.value = playlistsState.value
                            .filterNot { it.playlistId.removePrefix("VL") == playlistId }
                        editPlaylistShelf { items ->
                            items.filterNot { item ->
                                val bid = item.browseId
                                bid == normalizedBrowseId || bid == playlistId
                            }
                        }
                        detailStack.value = detailStack.value.map { page ->
                            if (page.browseId != normalizedBrowseId && page.browseId != playlistId) {
                                page
                            } else {
                                page.copy(library = unsavedState)
                            }
                        }
                        markLibraryStale()
                        onRemoved()
                    },
                    onFailure = { showPlaylistEditFailure() },
                )
            } finally {
                PlaylistMutationCoordinator.endDelete(normalizedBrowseId)
            }
        }
    }

    /**
     * Whether [browseId] is a playlist this account can be asked to edit.
     * Synthesizes a [UserPlaylist] from open detail / library shelf metadata when
     * ownership is confirmed even before `_playlists` has finished loading.
     */
    fun editablePlaylist(browseId: String?): UserPlaylist? {
        if (browseId.isNullOrBlank()) return null
        val normalized = PlaylistSnapshotCache.normalizeOnlineBrowseId(browseId)
        if (playlistOwnedState.value[normalized] != true) return null
        playlistsState.value.firstOrNull {
            PlaylistSnapshotCache.normalizeOnlineBrowseId(it.browseId) == normalized
        }?.let { return it }
        val openPage = detailStack.value.firstOrNull {
            PlaylistSnapshotCache.normalizeOnlineBrowseId(it.browseId) == normalized
        }
        if (openPage != null) {
            return UserPlaylist(
                playlistId = normalized.removePrefix("VL"),
                title = openPage.title,
                subtitle = openPage.subtitle,
                thumbnailUrl = openPage.thumbnailUrl,
            )
        }
        val shelfItem = (libraryState.value as? UiState.Success)?.data?.shelves
            ?.firstOrNull { it.title == YtMusicRepository.PLAYLISTS_SHELF }
            ?.items?.firstOrNull { item ->
                item.browseId?.let(PlaylistSnapshotCache::normalizeOnlineBrowseId) == normalized
            }
        return shelfItem?.let {
            UserPlaylist(
                playlistId = normalized.removePrefix("VL"),
                title = it.title,
                subtitle = it.subtitle,
                thumbnailUrl = it.thumbnailUrl,
            )
        }
    }

    /**
     * Finds out who made the playlist at [browseId], if it isn't already known.
     * Hydrates from [PlaylistSnapshotCache] first when [!force], and does not
     * abort when `_playlists` has not loaded yet.
     */
    fun resolvePlaylistOwnership(browseId: String?, force: Boolean = false) {
        if (!signedIn.value || browseId.isNullOrBlank()) return
        val normalized = PlaylistSnapshotCache.normalizeOnlineBrowseId(browseId)
        if (!normalized.startsWith("VL") ||
            normalized == YtMusicRepository.LIKED_MUSIC ||
            normalized.startsWith("VLOLAK") ||
            normalized.startsWith("VLRD")
        ) return
        if ((!force && normalized in playlistOwnedState.value) || normalized in ownershipInFlight) return
        ownershipInFlight += normalized
        scope.launch {
            try {
                if (!force) {
                    val listener = playlistCacheListener()
                    val cachedOwned = listener?.let {
                        PlaylistSnapshotCache.read(app, it, normalized, applyPending = false)?.owned
                    }
                    if (cachedOwned != null) {
                        setPlaylistOwned(normalized, cachedOwned)
                        return@launch
                    }
                }
                YtMusicRepository.playlistOwned(normalized).onSuccess { owned ->
                    if (owned != null) setPlaylistOwned(normalized, owned)
                }
            } finally {
                ownershipInFlight -= normalized
            }
        }
    }

    fun setPlaylistOwned(browseId: String, owned: Boolean) {
        val normalized = PlaylistSnapshotCache.normalizeOnlineBrowseId(browseId)
        playlistOwnedState.value = playlistOwnedState.value + (normalized to owned)
    }

    /**
     * Returns the subset of [playlists] (by [UserPlaylist.playlistId]) known to already
     * contain at least one track in [songs], checking both [PlaylistMembershipIndex] and
     * any currently open playlist pages in [detailStack].
     */
    fun onlineDuplicatePlaylistIds(
        playlists: List<UserPlaylist>,
        songs: Collection<Song>,
    ): Set<String> {
        if (playlists.isEmpty() || songs.isEmpty()) return emptySet()
        val targetVideoIds = songs.mapNotNullTo(HashSet()) {
            it.videoId.takeIf { id -> id.isNotBlank() && it.hasYouTubeIdentity() }
        }
        if (targetVideoIds.isEmpty()) return emptySet()
        val byBrowseId = playlists.associateBy { it.browseId }
        val hits = HashSet<String>()
        PlaylistMembershipIndex.onlinePlaylistsContainingAny(byBrowseId.keys, targetVideoIds)
            .forEach { browseId -> byBrowseId[browseId]?.let { hits.add(it.playlistId) } }
        for (page in detailStack.value) {
            val playlist = byBrowseId[page.browseId] ?: continue
            if (playlist.playlistId in hits) continue
            val openSongs = (page.songs as? UiState.Success)?.data ?: continue
            if (openSongs.any { it.videoId in targetVideoIds }) {
                hits.add(playlist.playlistId)
            }
        }
        return hits
    }

    fun mergeOpenPlaylistAdds(
        songs: List<Song>,
        entries: List<Song>,
        newestFirst: Boolean,
        fallbackThumbnail: String?,
        allowDuplicates: Boolean,
    ): List<Song> {
        var newestRank = songs.mapIndexed { i, entry ->
            entry.playlistAddedOrdinal ?: if (newestFirst) (songs.size - i).toLong() else (i + 1).toLong()
        }.maxOrNull() ?: 0L
        val next = songs.toMutableList()
        for (entry in entries) {
            val cleanSetId = entry.setVideoId?.takeIf(String::isNotBlank)
            if (allowDuplicates) {
                val sameSetEntry = cleanSetId != null &&
                    next.any { it.setVideoId == cleanSetId }
                if (!sameSetEntry) {
                    newestRank += 1L
                    next.add(entry.copy(playlistAddedOrdinal = newestRank, thumbnailUrl = entry.thumbnailUrl ?: fallbackThumbnail))
                }
            } else {
                val existingIdx = if (cleanSetId != null) {
                    next.indexOfFirst { it.setVideoId == cleanSetId }
                        .takeIf { it >= 0 }
                        ?: next.indexOfFirst { it.videoId == entry.videoId }
                } else {
                    next.indexOfFirst { it.videoId == entry.videoId }
                }
                if (existingIdx >= 0) {
                    if (next[existingIdx].setVideoId.isNullOrBlank() && cleanSetId != null) {
                        next[existingIdx] = next[existingIdx].copy(setVideoId = cleanSetId)
                    }
                } else {
                    newestRank += 1L
                    next.add(entry.copy(playlistAddedOrdinal = newestRank, thumbnailUrl = entry.thumbnailUrl ?: fallbackThumbnail))
                }
            }
        }
        return next
    }

    fun mergeCachedPlaylistAdds(
        rows: List<Song>,
        entries: List<Song>,
        allowDuplicates: Boolean,
    ): List<Song> {
        val next = rows.toMutableList()
        for (entry in entries) {
            val cleanSetId = entry.setVideoId?.takeIf(String::isNotBlank)
            val already = if (allowDuplicates) {
                cleanSetId != null && next.any { it.setVideoId == cleanSetId }
            } else {
                next.any {
                    (cleanSetId != null && it.setVideoId == cleanSetId) ||
                        playlistEntryKey(it) == playlistEntryKey(entry) ||
                        (it.setVideoId.isNullOrBlank() && it.videoId == entry.videoId)
                }
            }
            if (!already) next.add(entry)
        }
        return next
    }

    fun toggleLibrary(browseId: String) {
        if (!requireSignIn()) return
        val normalizedBrowseId = if (PlaylistSnapshotCache.isPlaylist(browseId) || browseId.startsWith("PL")) {
            PlaylistSnapshotCache.normalizeOnlineBrowseId(browseId)
        } else {
            browseId
        }
        if (!libraryTogglesInFlight.add(normalizedBrowseId)) return
        val openPage = detailStack.value.firstOrNull {
            it.browseId == browseId || it.browseId == normalizedBrowseId
        }
        val current = openPage?.library ?: run {
            libraryTogglesInFlight.remove(normalizedBrowseId)
            return
        }
        val target = !current.saved
        val nextState = LibraryState(current.playlistId, target)
        val isPlaylist = openPage.type == BrowseType.PLAYLIST && PlaylistSnapshotCache.isPlaylist(normalizedBrowseId)
        val cacheListener = playlistCacheListener()?.takeIf { isPlaylist }
        cacheListener?.let { PlaylistSnapshotCache.setPendingLibraryState(it, normalizedBrowseId, nextState) }
        setSavedOnPage(openPage.browseId, target)
        scope.launch {
            try {
                if (YtMusicRepository.setSaved(current.playlistId, target).isSuccess) {
                    markLibraryStale()
                    PlaylistSnapshotCache.notifyExternalPlaylistChange()
                    cacheListener?.let { listener ->
                        if (target) {
                            PlaylistSnapshotCache.recordPlaylistCreated(
                                listener,
                                UserPlaylist(
                                    playlistId = current.playlistId.removePrefix("VL"),
                                    title = openPage.title,
                                    subtitle = openPage.subtitle,
                                    thumbnailUrl = openPage.thumbnailUrl,
                                ),
                            )
                        } else {
                            PlaylistSnapshotCache.recordPlaylistRemovedFromLibrary(listener, normalizedBrowseId)
                        }
                        PlaylistSnapshotCache.updateLibraryState(
                            app,
                            listener,
                            normalizedBrowseId,
                            nextState,
                        )
                    }
                    if (isPlaylist && !target) {
                        AppSettings.unpinPlaylist(normalizedBrowseId)
                        PlaylistMembershipIndex.onOnlinePlaylistDeleted(normalizedBrowseId)
                        playlistsState.value = playlistsState.value.filterNot {
                            PlaylistSnapshotCache.normalizeOnlineBrowseId(it.browseId) == normalizedBrowseId
                        }
                        editPlaylistShelf { items ->
                            items.filterNot { item ->
                                item.browseId?.let(PlaylistSnapshotCache::normalizeOnlineBrowseId) == normalizedBrowseId
                            }
                        }
                    }
                } else {
                    cacheListener?.let { PlaylistSnapshotCache.clearPendingLibraryState(it, normalizedBrowseId, nextState) }
                    setSavedOnPage(openPage.browseId, current.saved)
                    showPlaylistEditFailure()
                }
            } finally {
                libraryTogglesInFlight.remove(normalizedBrowseId)
            }
        }
    }

    private fun setSavedOnPage(browseId: String, saved: Boolean) {
        detailStack.value = detailStack.value.map { page ->
            val library = page.library
            if (page.browseId != browseId || library == null) {
                page
            } else {
                page.copy(library = library.copy(saved = saved))
            }
        }
    }

    fun addSongsToPlaylists(
        playlists: List<UserPlaylist>,
        songs: List<Song>,
        allowDuplicates: Boolean = false,
        onResult: (added: Int, alreadyThere: Int, failed: Int) -> Unit = { _, _, _ -> },
    ) {
        if (songs.isEmpty()) return onResult(0, 0, 0)
        if (!requireSignIn() || playlists.isEmpty()) return onResult(0, 0, songs.size)
        val validSongs = songs.filter { it.hasYouTubeIdentity() }
        val invalidCount = songs.size - validSongs.size
        if (validSongs.isEmpty()) return onResult(0, 0, songs.size)
        scope.launch {
            val targetSongs = if (allowDuplicates) validSongs else validSongs.distinctBy { it.videoId }
            val inputDuplicateCount = if (allowDuplicates) 0 else (validSongs.size - targetSongs.size)
            val addedIndices = HashSet<Int>()
            val alreadyIndices = HashSet<Int>()
            val failedIndices = HashSet<Int>()
            playlists.forEach { playlist ->
                PlaylistMutationCoordinator.withPlaylistLock(playlist.browseId) {
                    val indexedToAdd = if (allowDuplicates) {
                        targetSongs.withIndex().toList()
                    } else {
                        val knownIds = knownPlaylistSongs(playlist.browseId)
                            .mapTo(HashSet()) { it.videoId }
                        val missing = ArrayList<IndexedValue<Song>>(targetSongs.size)
                        targetSongs.forEachIndexed { idx, s ->
                            if (s.videoId in knownIds) alreadyIndices.add(idx)
                            else missing.add(IndexedValue(idx, s))
                        }
                        missing
                    }
                    var refused = false
                    for (chunk in indexedToAdd.chunked(50)) {
                        if (refused) {
                            chunk.forEach { failedIndices.add(it.index) }
                            continue
                        }
                        val res = PlaylistMutationCoordinator.addTrackChunk(
                            playlistId = playlist.playlistId,
                            browseId = playlist.browseId,
                            chunk = chunk.map { it.value },
                            allowDuplicates = allowDuplicates,
                        )
                        if (res.refusedAsUnowned) {
                            resolvePlaylistOwnership(playlist.browseId, force = true)
                            refused = true
                        }
                        if (res.accepted.isNotEmpty()) {
                            markLibraryStale()
                            applyLocalPlaylistAdds(
                                playlist.browseId,
                                res.accepted,
                                allowDuplicates,
                            )
                            val acceptedCounts = res.accepted.groupingBy { it.first.videoId }.eachCount().toMutableMap()
                            for (indexed in chunk) {
                                val remaining = acceptedCounts[indexed.value.videoId] ?: 0
                                if (remaining > 0) {
                                    addedIndices.add(indexed.index)
                                    acceptedCounts[indexed.value.videoId] = remaining - 1
                                } else {
                                    failedIndices.add(indexed.index)
                                }
                            }
                        } else if (res.failedCount > 0 || res.refusedAsUnowned) {
                            chunk.forEach { failedIndices.add(it.index) }
                        } else {
                            chunk.forEach { alreadyIndices.add(it.index) }
                        }
                    }
                }
            }
            val addedCount = addedIndices.size
            val alreadyThereCount = (alreadyIndices - addedIndices).size + inputDuplicateCount
            val failedCount = (failedIndices - addedIndices - alreadyIndices).size + invalidCount
            onResult(addedCount, alreadyThereCount, failedCount)
        }
    }

    suspend fun knownPlaylistSongs(browseId: String): List<Song> {
        val open = (detailStack.value.firstOrNull { it.browseId == browseId }
            ?.songs as? UiState.Success)?.data.orEmpty()
        val listener = playlistCacheListener()
        val cached = listener?.let {
            PlaylistSnapshotCache.read(app, it, browseId)?.songs
        }.orEmpty()
        val overlay = PlaylistSnapshotCache.pendingOverlay(listener, browseId)
        val combined = open + cached
        if (overlay.isEmpty) return combined
        val removedVideoIds = overlay.removed.filter { it.setVideoId.isNullOrBlank() }.mapTo(HashSet()) { it.videoId }
        val removedSetIds = overlay.removed.mapNotNullTo(HashSet()) { it.setVideoId?.takeIf(String::isNotBlank) }
        val removedWithSetVideoIds = overlay.removed.filter { !it.setVideoId.isNullOrBlank() }.mapTo(HashSet()) { it.videoId }
        val filtered = combined.filterNot { row ->
            row.videoId in removedVideoIds ||
                (row.setVideoId != null && row.setVideoId in removedSetIds) ||
                (row.setVideoId.isNullOrBlank() && row.videoId in removedWithSetVideoIds)
        }
        return filtered + overlay.added.map { it.song }
    }

    private fun List<Song>.withArtwork(fallback: String?): List<Song> {
        if (fallback == null) return this
        return map { if (it.thumbnailUrl == null) it.copy(thumbnailUrl = fallback) else it }
    }
}
