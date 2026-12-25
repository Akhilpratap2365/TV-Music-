package com.music.bitchord.data

import android.content.Context
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Process-wide, read-only membership index of tracks that belong to at least one
 * user playlist (excluding the built-in Liked Songs / `VLLM` lists).
 *
 * Aggregates:
 * - Offline user playlists from [OfflinePlaylists.playlists] keyed by [OfflinePlaylists.likeKey].
 * - Online YouTube Music user playlists from [PlaylistSnapshotCache] keyed by [Song.videoId].
 *
 * Designed for O(1) lookups inside scrolling song lists via [memberKeys] and
 * per-playlist duplicate checks inside playlist pickers without touching disk or
 * network on the main thread.
 */
object PlaylistMembershipIndex {

    private val lock = Any()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var offlineObserverStarted = false
    private var activeListener: String? = null
    private var trackedOnlineBrowseIds: Set<String> = emptySet()
    private var onlineSyncJob: Job? = null

    private val offlineByPlaylist = HashMap<String, Set<String>>()
    private val onlineByPlaylist = HashMap<String, Set<String>>()

    private val _memberKeys = MutableStateFlow<Set<String>>(emptySet())

    /** Union of all membership keys (`videoId` or offline `likeKey`) across user playlists. */
    val memberKeys: StateFlow<Set<String>> = _memberKeys.asStateFlow()

    private val _trackedOnlineIds = MutableStateFlow<Set<String>>(emptySet())

    /** Reactive set of the signed-in user's own tracked online playlist browse IDs. */
    val trackedOnlineIds: StateFlow<Set<String>> = _trackedOnlineIds.asStateFlow()

    /** Starts observing [OfflinePlaylists.playlists] once per process. */
    fun startOfflineObserver() {
        synchronized(lock) {
            if (offlineObserverStarted) return
            offlineObserverStarted = true
            updateOfflineLocked(OfflinePlaylists.playlists.value)
        }
        io.launch {
            OfflinePlaylists.playlists.collect { playlists ->
                synchronized(lock) {
                    updateOfflineLocked(playlists)
                }
            }
        }
    }

    /**
     * Synchronizes tracked online playlists for [listener].
     *
     * Immediately hydrates from cached [PlaylistSnapshotCache] snapshots on [Dispatchers.IO]
     * (so indicators work offline and on cold start) and schedules bounded non-forced
     * background syncs for playlists not yet cached.
     */
    fun onOnlinePlaylistsChanged(
        context: Context,
        listener: String?,
        browseIds: Collection<String>,
    ) {
        val appContext = context.applicationContext
        val normalized = browseIds
            .asSequence()
            .filter { it.isNotBlank() && it != YtMusicRepository.LIKED_MUSIC }
            .toSet()

        val listenerKey = listener?.takeIf(String::isNotBlank)
        synchronized(lock) {
            onlineSyncJob?.cancel()
            onlineSyncJob = null

            if (listenerKey == null || normalized.isEmpty()) {
                activeListener = listenerKey
                trackedOnlineBrowseIds = emptySet()
                _trackedOnlineIds.value = emptySet()
                if (onlineByPlaylist.isNotEmpty()) {
                    onlineByPlaylist.clear()
                    publishLocked()
                }
                return
            }

            if (activeListener != listenerKey) {
                activeListener = listenerKey
                onlineByPlaylist.clear()
            } else {
                onlineByPlaylist.keys.retainAll(normalized)
            }
            trackedOnlineBrowseIds = normalized
            _trackedOnlineIds.value = normalized
            publishLocked()
        }

        if (listenerKey == null) return
        val job = io.launch {
            val loaded = HashMap<String, Set<String>>(normalized.size)
            val missing = ArrayList<String>()
            for (browseId in normalized) {
                val snap = PlaylistSnapshotCache.read(appContext, listenerKey, browseId)
                if (snap != null) {
                    loaded[browseId] = extractVideoIds(snap.songs)
                } else {
                    missing.add(browseId)
                }
            }
            synchronized(lock) {
                if (activeListener != listenerKey) return@launch
                for ((browseId, ids) in loaded) {
                    if (browseId in trackedOnlineBrowseIds) {
                        onlineByPlaylist[browseId] = ids
                    }
                }
                publishLocked()
            }
            // Gently warm uncached user playlists one at a time in the background
            // (non-forced: skips fresh/active) so cold sign-in never bursts 30+ parallel requests.
            for (browseId in missing) {
                if (synchronized(lock) { activeListener != listenerKey || browseId !in trackedOnlineBrowseIds }) {
                    break
                }
                PlaylistSnapshotCache.requestSync(appContext, listenerKey, browseId, force = false).join()
            }
        }
        synchronized(lock) {
            if (activeListener == listenerKey && trackedOnlineBrowseIds == normalized) {
                onlineSyncJob = job
            } else {
                job.cancel()
            }
        }
    }

    /** Updates membership for a single online playlist when [PlaylistSnapshotCache] emits an update. */
    fun onOnlinePlaylistSongsUpdated(listener: String?, browseId: String, songs: List<Song>) {
        if (listener.isNullOrBlank() || browseId == YtMusicRepository.LIKED_MUSIC) return
        val ids = extractVideoIds(songs)
        synchronized(lock) {
            if (activeListener != listener || browseId !in trackedOnlineBrowseIds) return
            if (onlineByPlaylist[browseId] == ids) return
            onlineByPlaylist[browseId] = ids
            publishLocked()
        }
    }

    /** Records an optimistic or confirmed track addition into an online playlist immediately. */
    fun onOnlineSongsAdded(listener: String?, browseId: String, songs: Collection<Song>) {
        if (listener.isNullOrBlank() || browseId == YtMusicRepository.LIKED_MUSIC || songs.isEmpty()) return
        val addedIds = extractVideoIds(songs)
        if (addedIds.isEmpty()) return
        synchronized(lock) {
            if (activeListener != listener || browseId !in trackedOnlineBrowseIds) return
            val existing = onlineByPlaylist[browseId].orEmpty()
            val merged = existing + addedIds
            if (merged.size == existing.size) return
            onlineByPlaylist[browseId] = merged
            publishLocked()
        }
    }

    /** Records a confirmed track removal from an uncached online playlist immediately. */
    fun onOnlineSongRemoved(listener: String?, browseId: String, videoId: String) {
        if (listener.isNullOrBlank() || browseId == YtMusicRepository.LIKED_MUSIC || videoId.isBlank()) return
        synchronized(lock) {
            if (activeListener != listener || browseId !in trackedOnlineBrowseIds) return
            val existing = onlineByPlaylist[browseId] ?: return
            if (videoId !in existing) return
            onlineByPlaylist[browseId] = existing - videoId
            publishLocked()
        }
    }

    /** Drops a deleted online playlist from the index immediately. */
    fun onOnlinePlaylistDeleted(browseId: String) {
        synchronized(lock) {
            trackedOnlineBrowseIds = trackedOnlineBrowseIds - browseId
            _trackedOnlineIds.value = trackedOnlineBrowseIds
            if (onlineByPlaylist.remove(browseId) != null) {
                publishLocked()
            }
        }
    }

    /** Returns whether [browseId] is one of the signed-in user's own tracked online playlists. */
    fun isTrackedOnlinePlaylist(browseId: String): Boolean =
        synchronized(lock) { browseId in trackedOnlineBrowseIds }

    /** Clears online membership state (e.g. on sign-out or switching to LOCAL_ONLY mode). */
    fun clearOnline() {
        synchronized(lock) {
            onlineSyncJob?.cancel()
            onlineSyncJob = null
            activeListener = null
            trackedOnlineBrowseIds = emptySet()
            _trackedOnlineIds.value = emptySet()
            if (onlineByPlaylist.isNotEmpty()) {
                onlineByPlaylist.clear()
                publishLocked()
            }
        }
    }

    /** Cancels any background warm-up work under memory pressure without dropping active UI state. */
    fun trimMemory() {
        synchronized(lock) {
            onlineSyncJob?.cancel()
            onlineSyncJob = null
        }
    }

    /**
     * Returns the subset of [browseIds] whose indexed online snapshot currently contains
     * at least one of [videoIds].
     */
    fun onlinePlaylistsContainingAny(
        browseIds: Collection<String>,
        videoIds: Collection<String>,
    ): Set<String> {
        if (browseIds.isEmpty() || videoIds.isEmpty()) return emptySet()
        val targets = videoIds.asSequence().filter(String::isNotBlank).toHashSet()
        if (targets.isEmpty()) return emptySet()
        return synchronized(lock) {
            val hits = HashSet<String>()
            for (browseId in browseIds) {
                val members = onlineByPlaylist[browseId] ?: continue
                if (targets.any { it in members }) hits.add(browseId)
            }
            hits
        }
    }

    /**
     * Returns the subset of offline playlist IDs in [playlists] that already contain
     * at least one of [songs] (using [OfflinePlaylists.likeKey]).
     */
    fun offlinePlaylistsContainingAny(
        playlists: List<OfflinePlaylist>,
        songs: Collection<Song>,
        includeLiked: Boolean = true,
    ): Set<String> {
        if (playlists.isEmpty() || songs.isEmpty()) return emptySet()
        val targetKeys = songs.mapNotNullTo(HashSet()) { OfflinePlaylists.likeKey(it) }
        if (targetKeys.isEmpty()) return emptySet()
        val hits = HashSet<String>()
        for (playlist in playlists) {
            if (!includeLiked && playlist.isLiked) continue
            if (playlist.songs.any { OfflinePlaylists.likeKey(it) in targetKeys }) {
                hits.add(playlist.id)
            }
        }
        return hits
    }

    private fun updateOfflineLocked(playlists: List<OfflinePlaylist>) {
        offlineByPlaylist.clear()
        for (playlist in playlists) {
            if (playlist.isLiked) continue
            val keys = playlist.songs.mapNotNullTo(HashSet()) { OfflinePlaylists.likeKey(it) }
            if (keys.isNotEmpty()) {
                offlineByPlaylist[playlist.id] = keys
            }
        }
        publishLocked()
    }

    private fun publishLocked() {
        val combined = HashSet<String>()
        for (keys in offlineByPlaylist.values) combined.addAll(keys)
        for (ids in onlineByPlaylist.values) combined.addAll(ids)
        _memberKeys.value = combined
    }

    private fun extractVideoIds(songs: Collection<Song>): Set<String> =
        songs.mapNotNullTo(HashSet()) { it.videoId.takeIf(String::isNotBlank) }

    internal fun resetForTesting() {
        synchronized(lock) {
            onlineSyncJob?.cancel()
            onlineSyncJob = null
            offlineObserverStarted = false
            activeListener = null
            trackedOnlineBrowseIds = emptySet()
            _trackedOnlineIds.value = emptySet()
            offlineByPlaylist.clear()
            onlineByPlaylist.clear()
            _memberKeys.value = emptySet()
        }
    }

    internal fun setOfflinePlaylistsForTesting(playlists: List<OfflinePlaylist>) {
        synchronized(lock) {
            updateOfflineLocked(playlists)
        }
    }

    internal fun setOnlineSnapshotsForTesting(
        listener: String,
        browseIds: Set<String>,
        songsByBrowseId: Map<String, List<Song>>,
    ) {
        synchronized(lock) {
            activeListener = listener
            trackedOnlineBrowseIds = browseIds.filterTo(HashSet()) {
                it.isNotBlank() && it != YtMusicRepository.LIKED_MUSIC
            }
            _trackedOnlineIds.value = trackedOnlineBrowseIds
            onlineByPlaylist.clear()
            for ((browseId, songs) in songsByBrowseId) {
                if (browseId in trackedOnlineBrowseIds) {
                    onlineByPlaylist[browseId] = extractVideoIds(songs)
                }
            }
            publishLocked()
        }
    }
}
