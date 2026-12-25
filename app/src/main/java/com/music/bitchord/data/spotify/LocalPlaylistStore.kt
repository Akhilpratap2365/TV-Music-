package com.music.bitchord.data.spotify

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class LocalPlaylist(
    val id: String,
    val title: String,
    val songs: List<Song>,
) {
    val browseId: String get() = "local:playlist:$id"
}

object LocalPlaylistStore {
    private const val PREF_NAME = "bitchord_local_playlists"
    private const val KEY_PLAYLISTS = "playlists_json"
    private const val KEY_PLAYLISTS_CORRUPT_PREFIX = "playlists_json_corrupt_"

    private var prefs: SharedPreferences? = null
    private val lock = Any()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var initStarted = false
    private var loadedFromDisk = false
    private var loadGeneration = 0L
    private var persistJob: Job? = null
    private var synchronousPersistForTests = false
    private val pendingMutations = ArrayList<(List<LocalPlaylist>) -> List<LocalPlaylist>>()
    private const val MAX_PENDING_PRELOAD_MUTATIONS = 256

    /** Set when the stored blob could not be rescued, so writes must not overwrite it. */
    @Volatile
    private var loadFailed = false

    private val _playlists = MutableStateFlow<List<LocalPlaylist>>(emptyList())
    val playlists = _playlists.asStateFlow()

    const val LOCAL_IMPORTED_PREFIX = "local:playlist:sp_local_"

    fun init(context: Context) {
        val appContext = context.applicationContext
        val gen: Long
        synchronized(lock) {
            if (initStarted) return
            initStarted = true
            synchronousPersistForTests = false
            gen = ++loadGeneration
        }
        io.launch {
            val store = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val parsed = parsePlaylists(store, store.getString(KEY_PLAYLISTS, null))
            val baseline: List<LocalPlaylist>
            val hadPending: Boolean
            synchronized(lock) {
                if (loadGeneration != gen) return@launch
                prefs = store
                loadFailed = parsed.lockWrites
                var merged = parsed.playlists
                hadPending = pendingMutations.isNotEmpty()
                for (op in pendingMutations) merged = op(merged)
                pendingMutations.clear()
                loadedFromDisk = true
                _playlists.value = merged
                baseline = merged
            }
            if (hadPending) writeToPrefs(store, baseline)
            val collector = io.launch {
                playlists.filter { it !== baseline }.conflate().collect { writeToPrefs(store, it) }
            }
            synchronized(lock) {
                if (loadGeneration == gen) {
                    persistJob?.cancel()
                    persistJob = collector
                } else {
                    collector.cancel()
                }
            }
        }
    }

    internal fun initForTesting(
        testPrefs: SharedPreferences,
        asyncLoad: Boolean = false,
        diskLoader: (() -> List<LocalPlaylist>)? = null,
    ): Job? {
        val gen: Long
        synchronized(lock) {
            persistJob?.cancel()
            persistJob = null
            initStarted = true
            pendingMutations.clear()
            gen = ++loadGeneration
            if (!asyncLoad) {
                synchronousPersistForTests = true
                prefs = testPrefs
                loadedFromDisk = true
                val parsed = parseForTesting(testPrefs, diskLoader)
                loadFailed = parsed.lockWrites
                _playlists.value = parsed.playlists
                return null
            }
            synchronousPersistForTests = false
            prefs = null
            loadedFromDisk = false
            loadFailed = false
            _playlists.value = emptyList()
        }
        return io.launch {
            val parsed = parseForTesting(testPrefs, diskLoader)
            val baseline: List<LocalPlaylist>
            val hadPending: Boolean
            synchronized(lock) {
                if (loadGeneration != gen) return@launch
                prefs = testPrefs
                loadFailed = parsed.lockWrites
                var merged = parsed.playlists
                hadPending = pendingMutations.isNotEmpty()
                for (op in pendingMutations) merged = op(merged)
                pendingMutations.clear()
                loadedFromDisk = true
                _playlists.value = merged
                baseline = merged
            }
            if (hadPending) writeToPrefs(testPrefs, baseline)
        }
    }

    fun isImportedPlaylist(browseId: String): Boolean =
        browseId.startsWith(LOCAL_IMPORTED_PREFIX) || getPlaylist(browseId) != null

    private data class ParsedPlaylists(
        val playlists: List<LocalPlaylist>,
        val lockWrites: Boolean,
    )

    private fun parseForTesting(
        store: SharedPreferences,
        diskLoader: (() -> List<LocalPlaylist>)?,
    ): ParsedPlaylists = if (diskLoader != null) {
        ParsedPlaylists(diskLoader(), lockWrites = false)
    } else {
        parsePlaylists(store, store.getString(KEY_PLAYLISTS, null))
    }

    private fun parsePlaylists(store: SharedPreferences, raw: String?): ParsedPlaylists {
        if (raw == null) return ParsedPlaylists(emptyList(), lockWrites = false)
        val jsonArray = try {
            JSONArray(raw)
        } catch (_: Exception) {
            // Keep the raw blob so later saves cannot erase the only copy. Only
            // lock writes when that rescue copy could not be stored.
            return ParsedPlaylists(emptyList(), lockWrites = !quarantineRaw(store, raw))
        }
        val list = mutableListOf<LocalPlaylist>()
        var skippedMalformedRow = false
        for (i in 0 until jsonArray.length()) {
            try {
                val obj = jsonArray.getJSONObject(i)
                val id = obj.getString("id")
                val title = obj.getString("title")
                val songsArray = obj.getJSONArray("songs")
                val songs = mutableListOf<Song>()
                for (j in 0 until songsArray.length()) {
                    songs.add(parseSong(songsArray.getJSONObject(j)))
                }
                list.add(LocalPlaylist(id, title, songs))
            } catch (_: Exception) {
                skippedMalformedRow = true
            }
        }
        return ParsedPlaylists(
            playlists = list,
            lockWrites = skippedMalformedRow && !quarantineRaw(store, raw),
        )
    }

    private fun mutate(change: (List<LocalPlaylist>) -> List<LocalPlaylist>): List<LocalPlaylist> {
        val updated: List<LocalPlaylist>
        val syncStore: SharedPreferences?
        synchronized(lock) {
            if (!loadedFromDisk && pendingMutations.size < MAX_PENDING_PRELOAD_MUTATIONS) {
                pendingMutations.add(change)
            }
            updated = change(_playlists.value)
            _playlists.value = updated
            syncStore = if (synchronousPersistForTests) prefs else null
        }
        if (syncStore != null) writeToPrefs(syncStore, updated)
        return updated
    }

    private val idSequence = java.util.concurrent.atomic.AtomicInteger(0)

    fun savePlaylist(title: String, songs: List<Song>): LocalPlaylist {
        val id = "sp_local_${System.currentTimeMillis()}_${idSequence.incrementAndGet()}"
        val playlist = LocalPlaylist(id = id, title = title, songs = songs)
        mutate { list -> listOf(playlist) + list.filterNot { it.id == id } }
        return playlist
    }

    fun deletePlaylist(id: String) {
        mutate { list ->
            list.filterNot { it.id == id || it.browseId == id || it.id == id.removePrefix("local:playlist:") }
        }
    }

    fun renamePlaylist(id: String, newTitle: String) {
        val cleanId = id.removePrefix("local:playlist:").removePrefix("VL")
        mutate { list ->
            list.map {
                if (it.id == cleanId || it.id == id || it.browseId == id) {
                    it.copy(title = newTitle)
                } else it
            }
        }
    }

    /** Appends [songs] to an existing imported playlist, deduplicating by videoId unless [allowDuplicates] is true. */
    fun addSongs(id: String, songs: List<Song>, allowDuplicates: Boolean = false): Int {
        if (songs.isEmpty()) return 0
        val cleanId = id.removePrefix("local:playlist:").removePrefix("VL")
        var addedCount = 0
        mutate { list ->
            list.map { playlist ->
                if (playlist.id != cleanId && playlist.id != id && playlist.browseId != id) {
                    return@map playlist
                }
                val toAppend = if (allowDuplicates) {
                    songs
                } else {
                    val existingIds = playlist.songs.mapTo(HashSet()) { it.videoId }
                    songs.filter { existingIds.add(it.videoId) }
                }
                if (toAppend.isEmpty()) {
                    playlist
                } else {
                    addedCount = toAppend.size
                    playlist.copy(songs = playlist.songs + toAppend)
                }
            }
        }
        return addedCount
    }

    /**
     * Takes one row of [song] out of the playlist at [browseId], matching exact
     * entry identity when available before falling back to the first matching videoId.
     */
    fun removeSong(browseId: String, song: Song) {
        val cleanId = browseId.removePrefix("local:playlist:").removePrefix("VL")
        mutate { list ->
            list.map { playlist ->
                if (playlist.id != cleanId && playlist.id != browseId && playlist.browseId != browseId) {
                    return@map playlist
                }
                val exactIndex = when {
                    !song.setVideoId.isNullOrBlank() ->
                        playlist.songs.indexOfFirst { it.setVideoId == song.setVideoId }
                    song.playlistAddedOrdinal != null ->
                        playlist.songs.indexOfFirst {
                            it.videoId == song.videoId && it.playlistAddedOrdinal == song.playlistAddedOrdinal
                        }
                    else -> -1
                }
                val index = if (exactIndex >= 0) exactIndex
                else playlist.songs.indexOfFirst { it.videoId == song.videoId }
                if (index < 0) playlist else playlist.copy(songs = playlist.songs.filterIndexed { i, _ -> i != index })
            }
        }
    }

    /**
     * Replaces the song order for an imported local playlist.
     *
     * When [originalSnapshot] is supplied, rejects stale saves if the playlist changed
     * concurrently while the reorder screen was open. Also verifies [reordered] preserves
     * the exact multiset of `videoId`s (including duplicate rows) so no track is ever
     * silently dropped or duplicated.
     */
    fun reorder(id: String, reordered: List<Song>, originalSnapshot: List<Song>? = null): Boolean {
        val cleanId = id.removePrefix("local:playlist:").removePrefix("VL")
        var succeeded = false
        val updated: List<LocalPlaylist>?
        val syncStore: SharedPreferences?
        synchronized(lock) {
            val current = _playlists.value
            val targetIndex = current.indexOfFirst { it.id == cleanId || it.id == id || it.browseId == id }
            if (targetIndex < 0) return false
            val target = current[targetIndex]
            if (originalSnapshot != null) {
                if (target.songs.size != originalSnapshot.size ||
                    target.songs.indices.any { target.songs[it].videoId != originalSnapshot[it].videoId }
                ) {
                    return false
                }
            }
            if (reordered.size != target.songs.size) return false
            if (target.songs.groupingBy { it.videoId }.eachCount() != reordered.groupingBy { it.videoId }.eachCount()) {
                return false
            }
            val next = current.toMutableList().apply {
                this[targetIndex] = target.copy(songs = reordered.toList())
            }
            val reorderedCopy = reordered.toList()
            if (!loadedFromDisk && pendingMutations.size < MAX_PENDING_PRELOAD_MUTATIONS) {
                pendingMutations.add { list ->
                    val idx = list.indexOfFirst { it.id == cleanId || it.id == id || it.browseId == id }
                    if (idx < 0) list else list.toMutableList().apply { this[idx] = list[idx].copy(songs = reorderedCopy) }
                }
            }
            _playlists.value = next
            succeeded = true
            updated = next
            syncStore = if (synchronousPersistForTests) prefs else null
        }
        if (succeeded && syncStore != null && updated != null) writeToPrefs(syncStore, updated)
        return succeeded
    }

    fun getPlaylist(id: String): LocalPlaylist? {
        val cleanId = id.removePrefix("local:playlist:").removePrefix("VL")
        return _playlists.value.firstOrNull { it.id == cleanId || it.id == id || it.browseId == id }
    }

    private fun writeToPrefs(store: SharedPreferences, list: List<LocalPlaylist>) {
        if (loadFailed) return
        runCatching {
            val jsonArray = JSONArray()
            for (playlist in list) {
                val pObj = JSONObject()
                pObj.put("id", playlist.id)
                pObj.put("title", playlist.title)
                val songsArray = JSONArray()
                for (song in playlist.songs) {
                    val sObj = JSONObject()
                    sObj.put("videoId", song.videoId)
                    sObj.put("title", song.title)
                    sObj.put("artist", song.artist)
                    sObj.put("thumbnailUrl", song.thumbnailUrl)
                    sObj.put("durationText", song.durationText)
                    sObj.put("artistId", song.artistId)
                    sObj.put("albumId", song.albumId)
                    sObj.put("albumName", song.albumName)
                    sObj.put("isVideo", song.isVideo)
                    sObj.put("isVideoOrigin", song.isVideoOrigin)
                    song.setVideoId?.let { sObj.put("setVideoId", it) }
                    song.localUri?.let { sObj.put("localUri", it) }
                    song.localPath?.let { sObj.put("localPath", it) }
                    song.trackNumber?.let { sObj.put("trackNumber", it) }
                    song.sourceQuality?.let { sObj.put("sourceQuality", it) }
                    sObj.put("sourceHiRes", song.sourceHiRes)
                    if (song.artists.isNotEmpty()) {
                        val artistsArray = JSONArray()
                        for (artist in song.artists) {
                            val aObj = JSONObject()
                            aObj.put("name", artist.name)
                            artist.browseId?.let { aObj.put("browseId", it) }
                            artistsArray.put(aObj)
                        }
                        sObj.put("artists", artistsArray)
                    }
                    song.clipStartMs?.let { sObj.put("clipStartMs", it) }
                    song.clipEndMs?.let { sObj.put("clipEndMs", it) }
                    songsArray.put(sObj)
                }
                pObj.put("songs", songsArray)
                jsonArray.put(pObj)
            }
            store.edit().putString(KEY_PLAYLISTS, jsonArray.toString()).apply()
        }
    }

    private fun parseSong(sObj: JSONObject): Song {
        val isVideo = sObj.optBoolean("isVideo", false)
        return Song(
            videoId = sObj.optString("videoId", ""),
            title = sObj.optString("title", ""),
            artist = sObj.optString("artist", ""),
            thumbnailUrl = sObj.optNullableString("thumbnailUrl"),
            durationText = sObj.optNullableString("durationText"),
            artistId = sObj.optNullableString("artistId"),
            artists = sObj.optArtists("artists"),
            albumId = sObj.optNullableString("albumId"),
            albumName = sObj.optNullableString("albumName"),
            isVideo = isVideo,
            isVideoOrigin = if (sObj.has("isVideoOrigin") && !sObj.isNull("isVideoOrigin")) {
                sObj.getBoolean("isVideoOrigin")
            } else {
                isVideo
            },
            setVideoId = sObj.optNullableString("setVideoId"),
            localUri = sObj.optNullableString("localUri"),
            localPath = sObj.optNullableString("localPath"),
            trackNumber = sObj.optNullableInt("trackNumber"),
            sourceQuality = sObj.optNullableString("sourceQuality"),
            sourceHiRes = sObj.optBoolean("sourceHiRes", false),
            clipStartMs = sObj.optNullableLong("clipStartMs"),
            clipEndMs = sObj.optNullableLong("clipEndMs"),
        )
    }

    private fun quarantineRaw(store: SharedPreferences, raw: String): Boolean {
        val hash = (raw.hashCode().toLong() and 0xFFFFFFFFL).toString(16)
        val baseKey = KEY_PLAYLISTS_CORRUPT_PREFIX + hash
        var key = baseKey
        var suffix = 1
        while (true) {
            val existing = store.getString(key, null)
            if (existing == raw) return true
            if (existing == null) break
            key = baseKey + "_" + suffix++
        }
        return runCatching {
            store.edit().putString(key, raw).commit()
        }.getOrDefault(false)
    }
}

private fun JSONObject.optNullableString(key: String): String? =
    optString(key, null).takeIf { !it.isNullOrBlank() && it != "null" }

private fun JSONObject.optNullableInt(key: String): Int? =
    if (has(key) && !isNull(key)) getInt(key) else null

private fun JSONObject.optNullableLong(key: String): Long? =
    if (has(key) && !isNull(key)) getLong(key) else null

private fun JSONObject.optArtists(key: String): List<ArtistRef> {
    val array = optJSONArray(key) ?: return emptyList()
    val artists = mutableListOf<ArtistRef>()
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        val name = obj.optNullableString("name") ?: continue
        artists.add(ArtistRef(name = name, browseId = obj.optNullableString("browseId")))
    }
    return artists
}
