package com.music.bitchord.data.spotify

import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.Http
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.canvas.SpotifyToken
import com.music.bitchord.data.model.BrowseItem
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.LibraryPage
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.TvSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.serialization.json.intOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Full Spotify Catalog & User Library client for TV Music+.
 *
 * Combines Pathfinder GraphQL ([SpotifyLibrary]) and Spotify Web API (`api.spotify.com/v1`
 * with full WebPlayer headers + automatic token refresh) plus persistent local TV playback
 * history and resilient catalog search fallback so Home, Recently Played, Library, and
 * Search stay complete and reliable on Android TV.
 */
object SpotifyTvRepository {

    private const val TAG = "SpotifyTvRepo"
    private const val SPOTIFY_API = "https://api.spotify.com/v1"
    private const val MAX_LOCAL_RECENTS = 30
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // Bounded LRU cache (max 400 entries) so 2 GB RAM TVs stay lean.
    private val resolvedVideoIdCache = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 400
    }

    private val _syncEpoch = MutableStateFlow(0L)
    val syncEpoch: StateFlow<Long> = _syncEpoch.asStateFlow()

    private val _liveHomeShelves = MutableStateFlow<List<HomeShelf>>(emptyList())
    val liveHomeShelves: StateFlow<List<HomeShelf>> = _liveHomeShelves.asStateFlow()

    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var homeHarvestJob: Job? = null
    @Volatile private var lastTokenInvalidateMs = 0L

    private val _localRecentlyPlayed = MutableStateFlow<List<Song>>(emptyList())
    val localRecentlyPlayed: StateFlow<List<Song>> = _localRecentlyPlayed.asStateFlow()

    @Volatile
    private var localRecentsLoaded = false

    private fun ensureLocalRecentsLoaded(): List<Song> {
        if (!localRecentsLoaded) {
            synchronized(this) {
                if (!localRecentsLoaded) {
                    _localRecentlyPlayed.value = decodePersistedRecents(TvSettings.spotifyRecentJson.value)
                    localRecentsLoaded = true
                }
            }
        }
        return _localRecentlyPlayed.value
    }

    /** Records a track played in Spotify mode immediately so Home and Library Recently Played update live. */
    fun recordPlayed(song: Song) {
        if (song.title.isBlank()) return
        synchronized(this) {
            val current = ensureLocalRecentsLoaded()
            val normKey = normalizeSongKey(song)
            val updated = buildList {
                add(song)
                current.forEach { existing ->
                    if (existing.videoId != song.videoId && normalizeSongKey(existing) != normKey) {
                        add(existing)
                    }
                }
            }.take(MAX_LOCAL_RECENTS)
            _localRecentlyPlayed.value = updated
            TvSettings.setSpotifyRecentJson(encodePersistedRecents(updated))
        }
    }

    /** Merges local TV Spotify playback history ahead of remote Spotify recently-played tracks without duplicates. */
    fun mergeRecentlyPlayed(local: List<Song>, remote: List<Song>): List<Song> {
        val seenIds = HashSet<String>()
        val seenKeys = HashSet<String>()
        return buildList {
            (local + remote).forEach { song ->
                val key = normalizeSongKey(song)
                if (seenIds.add(song.videoId) && seenKeys.add(key)) {
                    add(song)
                }
            }
        }.take(MAX_LOCAL_RECENTS)
    }

    /** Triggers an automatic fresh pull of Spotify playlists, Liked Songs, suggestions, and home shelves. */
    fun requestSync() {
        _syncEpoch.value = System.currentTimeMillis()
    }

    val isSignedIn: Boolean
        get() = AppSettings.spotifySpdcToken.value.isNotBlank()

    fun isSpotifyBrowseId(browseId: String): Boolean = browseId.startsWith("sp:")

    fun isSpotifySong(song: Song): Boolean = song.videoId.startsWith("sp:track:")

    /**
     * Loads all Spotify Home shelves in parallel:
     * Your Playlists, Recently Played, Liked Songs, Your Top Tracks,
     * Suggested For You, Jump Back In, Your Top Artists, Saved Albums, and New Releases.
     */
    suspend fun loadHome(): Result<List<HomeShelf>> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isSignedIn) {
                return@runCatching emptyList()
            }
            // Use already-cached Pathfinder Home immediately (0ms); never block initial Home render on WebView!
            val cachedPayloads = SpotifyToken.cachedHomePayloadsIfFresh()
            val parsedHome = parsePathfinderHomePayloads(cachedPayloads)

            val bearer = SpotifyToken.accessToken()
                ?: error("Spotify session expired. Please sign in to Spotify again in Settings.")
            val clientToken = SpotifyToken.clientToken()
            val localRecent = ensureLocalRecentsLoaded()

            coroutineScope {
                val playlistsDeferred = async { runCatching { SpotifyLibrary.playlists() }.getOrDefault(emptyList()) }
                val likedDeferred = async {
                    runCatching {
                        SpotifyLibrary.tracks(SpotifyLibrary.LIKED_ID).take(25).map { it.toSong() }
                    }.getOrDefault(emptyList())
                }
                val remoteRecentDeferred = async {
                    withTimeoutOrNull(2_500L) { runCatching { fetchRecentlyPlayed(bearer, clientToken, 30) }.getOrDefault(emptyList()) }.orEmpty()
                }
                val topTracksDeferred = async {
                    withTimeoutOrNull(2_500L) { runCatching { fetchTopTracks(bearer, clientToken, 20) }.getOrDefault(emptyList()) }.orEmpty()
                }
                val topArtistsDeferred = async {
                    withTimeoutOrNull(2_500L) { runCatching { fetchTopArtistsShelf(bearer, clientToken) }.getOrNull() }
                }
                val savedAlbumsDeferred = async {
                    withTimeoutOrNull(2_500L) { runCatching { fetchSavedAlbumsShelf(bearer, clientToken) }.getOrNull() }
                }
                val newReleasesDeferred = async {
                    withTimeoutOrNull(2_500L) { runCatching { fetchNewReleasesShelf(bearer, clientToken) }.getOrNull() }
                }

                val playlists = playlistsDeferred.await()
                val likedSongs = likedDeferred.await()
                val remoteRecent = remoteRecentDeferred.await()
                val topTracks = topTracksDeferred.await()
                val topArtistsShelf = topArtistsDeferred.await()
                val savedAlbumsShelf = savedAlbumsDeferred.await()
                val newReleasesShelf = newReleasesDeferred.await()

                val mergedRecent = mergeRecentlyPlayed(localRecent, parsedHome.recentTracks + remoteRecent)

                // Pull tracks from the user's first custom playlist for "Jump Back In"
                val firstCustomPlaylist = playlists.firstOrNull { it.id != SpotifyLibrary.LIKED_ID }
                val jumpBackDeferred = async {
                    if (firstCustomPlaylist == null) {
                        emptyList()
                    } else {
                        runCatching {
                            SpotifyLibrary.tracks(firstCustomPlaylist.id).take(20).map { it.toSong() }
                        }.getOrDefault(emptyList())
                    }
                }

                // Suggestions seeded from top tracks, recent tracks, or Liked Songs (with resilient fallback)
                val seedSongs = (topTracks + mergedRecent + likedSongs).distinctBy { it.videoId }
                val seedTrackIds = seedSongs
                    .filter { isSpotifySong(it) }
                    .map { it.videoId.removePrefix("sp:track:") }
                    .distinct()
                    .take(5)
                val suggestionsDeferred = async {
                    runCatching { fetchSuggestedTracks(bearer, clientToken, seedTrackIds, seedSongs) }
                        .getOrDefault(emptyList())
                }

                val jumpBackSongs = jumpBackDeferred.await()
                val suggestions = suggestionsDeferred.await()

                val shelves = mutableListOf<HomeShelf>()

                // 1. Your Playlists (Liked Songs + all personal playlists)
                if (playlists.isNotEmpty()) {
                    val items = playlists.map { pl ->
                        ShelfItem(
                            title = pl.name,
                            subtitle = pl.owner ?: if (pl.id == SpotifyLibrary.LIKED_ID) "Spotify" else "Playlist",
                            thumbnailUrl = pl.imageUrl,
                            videoId = null,
                            browseId = "sp:playlist:${pl.id}",
                        )
                    }
                    shelves.add(HomeShelf("Your Playlists", items))
                }

                // 2. Recently Played (local TV plays + Spotify account history)
                if (mergedRecent.isNotEmpty()) {
                    shelves.add(HomeShelf("Recently Played", mergedRecent.map { it.toShelfItem() }))
                }

                // 3. Liked Songs (direct playable cards right on Home)
                if (likedSongs.isNotEmpty()) {
                    shelves.add(HomeShelf("Liked Songs", likedSongs.map { it.toShelfItem() }))
                }

                // 4. Your Top Tracks
                if (topTracks.isNotEmpty()) {
                    shelves.add(HomeShelf("Your Top Tracks", topTracks.map { it.toShelfItem() }))
                }

                // 5. Suggested For You
                if (suggestions.isNotEmpty()) {
                    shelves.add(HomeShelf("Suggested For You", suggestions.map { it.toShelfItem() }))
                }

                // 6. Jump Back In (from user's top playlist)
                if (jumpBackSongs.isNotEmpty()) {
                    val title = firstCustomPlaylist?.name?.takeIf { it.isNotBlank() }?.let { "Jump Back In · $it" }
                        ?: "Jump Back In"
                    shelves.add(HomeShelf(title, jumpBackSongs.map { it.toShelfItem() }))
                }

                // 7. Your Top Artists (fallback to Followed Artists if top-artists is restricted)
                val artistsShelf = topArtistsShelf
                    ?: runCatching { fetchFollowedArtistsShelf(bearer, clientToken) }.getOrNull()
                if (artistsShelf != null && artistsShelf.items.isNotEmpty()) {
                    shelves.add(artistsShelf)
                }

                // 8. Saved Albums
                if (savedAlbumsShelf != null && savedAlbumsShelf.items.isNotEmpty()) {
                    shelves.add(savedAlbumsShelf)
                }

                // 9. New Releases
                if (newReleasesShelf != null && newReleasesShelf.items.isNotEmpty()) {
                    shelves.add(newReleasesShelf)
                }

                // 10. ALL live personalized & editorial shelves from open.spotify.com Home
                // (Popular radio, Popular albums and singles, Popular artists, Top artists & tracks of 2026,
                //  Made For You, Your top mixes, Recommended stations, Charts, Jump back in, etc.)
                val existingTitles = shelves.map { it.title.trim().lowercase(Locale.ROOT) }.toHashSet()
                parsedHome.shelves.forEach { shelf ->
                    val norm = shelf.title.trim().lowercase(Locale.ROOT)
                    if (norm == "recently played" && existingTitles.contains("recently played")) {
                        // Merge any non-track items (recent playlists/albums/artists) from Spotify's Recently Played shelf
                        val idx = shelves.indexOfFirst { it.title.equals("Recently Played", ignoreCase = true) }
                        if (idx >= 0) {
                            val current = shelves[idx]
                            val seenKeys = current.items.map { "${it.videoId}|${it.browseId}|${it.title.lowercase(Locale.ROOT)}" }.toHashSet()
                            val extra = shelf.items.filter { seenKeys.add("${it.videoId}|${it.browseId}|${it.title.lowercase(Locale.ROOT)}") }
                            if (extra.isNotEmpty()) {
                                shelves[idx] = current.copy(items = current.items + extra)
                            }
                        }
                    } else if (shelf.items.isNotEmpty() && existingTitles.add(norm)) {
                        shelves.add(shelf)
                    }
                }

                if (shelves.isEmpty()) error("No Spotify shelves available right now. Try syncing again.")
                _liveHomeShelves.value = shelves.toList()

                // If live open.spotify.com editorial shelves aren't cached yet, harvest them in the background
                // and merge them into Home smoothly without blocking the initial load.
                if (cachedPayloads.isEmpty()) {
                    triggerBackgroundHomeHarvest(shelves.toList())
                }
                shelves
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    private fun triggerBackgroundHomeHarvest(baseShelves: List<HomeShelf>) {
        if (homeHarvestJob?.isActive == true) return
        homeHarvestJob = bgScope.launch {
            val payloads = runCatching { SpotifyToken.harvestHomePayloads() }.getOrDefault(emptyList())
            if (payloads.isEmpty()) return@launch
            val parsed = parsePathfinderHomePayloads(payloads)
            if (parsed.shelves.isEmpty()) return@launch

            val merged = baseShelves.toMutableList()
            val existingTitles = merged.map { it.title.trim().lowercase(Locale.ROOT) }.toHashSet()
            parsed.shelves.forEach { shelf ->
                val norm = shelf.title.trim().lowercase(Locale.ROOT)
                if (norm == "recently played" && existingTitles.contains("recently played")) {
                    val idx = merged.indexOfFirst { it.title.equals("Recently Played", ignoreCase = true) }
                    if (idx >= 0) {
                        val current = merged[idx]
                        val seenKeys = current.items.map { "${it.videoId}|${it.browseId}|${it.title.lowercase(Locale.ROOT)}" }.toHashSet()
                        val extra = shelf.items.filter { seenKeys.add("${it.videoId}|${it.browseId}|${it.title.lowercase(Locale.ROOT)}") }
                        if (extra.isNotEmpty()) {
                            merged[idx] = current.copy(items = current.items + extra)
                        }
                    }
                } else if (shelf.items.isNotEmpty() && existingTitles.add(norm)) {
                    merged.add(shelf)
                }
            }
            _liveHomeShelves.value = merged
        }
    }

    /**
     * Searches Spotify across songs, albums, artists, and playlists.
     * Uses WebPlayer headers + market + 401 refresh, and falls back gracefully to
     * personal Spotify playlist matches + catalog search if Spotify's Web API restricts `/v1/search`.
     */
    suspend fun search(query: String, filter: SearchFilter): Result<List<SearchResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@runCatching emptyList()

            val bearer = withTimeoutOrNull(4_000L) { SpotifyToken.accessToken() }
            val clientToken = withTimeoutOrNull(3_000L) { SpotifyToken.clientToken() }
            val market = currentMarket()

            val types = when (filter) {
                SearchFilter.SONGS -> "track"
                SearchFilter.ALBUMS -> "album"
                SearchFilter.ARTISTS -> "artist"
                SearchFilter.PLAYLISTS -> "playlist"
                else -> "track,album,artist,playlist"
            }

            val spotifyResults = if (!bearer.isNullOrBlank()) {
                val url = "$SPOTIFY_API/search".toHttpUrl().newBuilder()
                    .addQueryParameter("q", trimmed)
                    .addQueryParameter("type", types)
                    .addQueryParameter("market", market)
                    .addQueryParameter("limit", "20")
                    .build()
                    .toString()
                val body = withTimeoutOrNull(4_500L) { spotifyGet(url, bearer, clientToken) }
                if (!body.isNullOrBlank()) {
                    parseSearchBody(body, filter)
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }

            if (spotifyResults.isNotEmpty()) {
                return@runCatching spotifyResults
            }

            // Resilient fallback: match user's own Spotify playlists + catalog search so Search never errors out
            val playlistHits = if (isSignedIn && (filter == SearchFilter.ALL || filter == SearchFilter.PLAYLISTS)) {
                runCatching { SpotifyLibrary.playlists() }.getOrDefault(emptyList())
                    .filter { it.name.contains(trimmed, ignoreCase = true) }
                    .map { pl ->
                        SearchResult.Browse(
                            BrowseItem(
                                browseId = "sp:playlist:${pl.id}",
                                title = pl.name,
                                subtitle = pl.owner ?: "Spotify Playlist",
                                thumbnailUrl = pl.imageUrl,
                                type = BrowseType.PLAYLIST,
                            ),
                        )
                    }
            } else {
                emptyList()
            }

            val catalogHits = YtMusicRepository.search(trimmed, filter).getOrDefault(emptyList())
            (playlistHits + catalogHits)
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** Loads the signed-in user's Spotify Library: Liked Songs, Playlists, Saved Albums, Followed Artists. */
    suspend fun loadLibrary(): Result<LibraryPage> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isSignedIn) {
                return@runCatching LibraryPage(emptyList(), emptyList(), emptyList())
            }
            val bearer = SpotifyToken.accessToken()
                ?: error("Spotify session expired. Please sign in again.")
            val clientToken = SpotifyToken.clientToken()

            coroutineScope {
                val playlistsDef = async { runCatching { fetchUserPlaylistsShelf() }.getOrNull() }
                val likedDef = async {
                    runCatching {
                        SpotifyLibrary.tracks(SpotifyLibrary.LIKED_ID).map { it.toSong() }
                    }.getOrDefault(emptyList())
                }
                val albumsDef = async { runCatching { fetchSavedAlbumsShelf(bearer, clientToken) }.getOrNull() }
                val artistsDef = async { runCatching { fetchFollowedArtistsShelf(bearer, clientToken) }.getOrNull() }

                val playlistsShelf = playlistsDef.await()
                val likedSongs = likedDef.await()
                val albumsShelf = albumsDef.await()
                val artistsShelf = artistsDef.await()

                val shelves = listOfNotNull(playlistsShelf, albumsShelf, artistsShelf).filter { it.items.isNotEmpty() }
                LibraryPage(
                    likedSongs = likedSongs,
                    librarySongs = likedSongs,
                    shelves = shelves,
                )
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** Loads recently played songs by merging local TV Spotify plays with the user's Spotify account history. */
    suspend fun loadRecentlyPlayed(): Result<List<Song>> = withContext(Dispatchers.IO) {
        runCatching {
            val local = ensureLocalRecentsLoaded()
            if (!isSignedIn) return@runCatching local
            val bearer = SpotifyToken.accessToken() ?: return@runCatching local
            val clientToken = SpotifyToken.clientToken()
            val pfRecent = runCatching {
                parsePathfinderHomePayloads(SpotifyToken.harvestHomePayloads()).recentTracks
            }.getOrDefault(emptyList())
            val remote = runCatching { fetchRecentlyPlayed(bearer, clientToken, 30) }.getOrDefault(emptyList())
            mergeRecentlyPlayed(local, pfRecent + remote)
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** Loads a Spotify playlist, Liked Songs, album, or artist detail page. */
    suspend fun loadDetail(
        browseId: String,
        fallbackTitle: String,
        fallbackSubtitle: String,
        fallbackThumbnail: String?,
        type: BrowseType,
    ): Result<DetailPage> = withContext(Dispatchers.IO) {
        runCatching {
            val bearer = SpotifyToken.accessToken()
                ?: error("Sign in to Spotify to open this item.")
            val clientToken = SpotifyToken.clientToken()
            val market = currentMarket()

            when {
                browseId.startsWith("sp:playlist:") -> {
                    val id = browseId.removePrefix("sp:playlist:")
                    val libTracks = runCatching { SpotifyLibrary.tracks(id).map { it.toSong() } }.getOrNull()
                    val libCover = if (fallbackThumbnail.isNullOrBlank()) {
                        runCatching { SpotifyLibrary.cover(id) }.getOrNull()
                    } else {
                        null
                    }
                    if (!libTracks.isNullOrEmpty()) {
                        DetailPage(
                            browseId = browseId,
                            title = fallbackTitle,
                            subtitle = fallbackSubtitle,
                            thumbnailUrl = libCover ?: fallbackThumbnail,
                            songs = UiState.Success(libTracks),
                            type = BrowseType.PLAYLIST,
                        )
                    } else if (id != SpotifyLibrary.LIKED_ID) {
                        val body = spotifyGet("$SPOTIFY_API/playlists/$id?market=$market", bearer, clientToken)
                            ?: error("Could not load Spotify playlist.")
                        val obj = json.parseToJsonElement(body).jsonObject
                        val title = obj["name"]?.jsonPrimitive?.contentOrNull ?: fallbackTitle
                        val owner = obj["owner"]?.jsonObject?.get("display_name")?.jsonPrimitive?.contentOrNull
                            ?: fallbackSubtitle
                        val art = largestImageUrl(obj["images"]?.jsonArray) ?: fallbackThumbnail
                        val items = obj["tracks"]?.jsonObject?.get("items")?.jsonArray.orEmpty()
                            .mapNotNull { entry ->
                                val trackObj = (entry as? JsonObject)?.get("track") as? JsonObject
                                parseTrackObject(trackObj)
                            }
                        DetailPage(
                            browseId = browseId,
                            title = title,
                            subtitle = owner,
                            thumbnailUrl = art,
                            songs = UiState.Success(items),
                            type = BrowseType.PLAYLIST,
                        )
                    } else {
                        DetailPage(
                            browseId = browseId,
                            title = fallbackTitle,
                            subtitle = fallbackSubtitle,
                            thumbnailUrl = libCover ?: fallbackThumbnail,
                            songs = UiState.Success(emptyList()),
                            type = BrowseType.PLAYLIST,
                        )
                    }
                }

                browseId.startsWith("sp:album:") -> {
                    val id = browseId.removePrefix("sp:album:")
                    val body = withTimeoutOrNull(2_500L) { spotifyGet("$SPOTIFY_API/albums/$id?market=$market", bearer, clientToken, allowRetryOn401 = false) }
                    if (!body.isNullOrBlank()) {
                        val obj = json.parseToJsonElement(body).jsonObject
                        val title = obj["name"]?.jsonPrimitive?.contentOrNull ?: fallbackTitle
                        val artist = joinArtists(obj["artists"]?.jsonArray).ifBlank { fallbackSubtitle }
                        val art = largestImageUrl(obj["images"]?.jsonArray) ?: fallbackThumbnail
                        val tracks = obj["tracks"]?.jsonObject?.get("items")?.jsonArray.orEmpty()
                            .mapNotNull { parseTrackObject(it as? JsonObject, fallbackArtwork = art) }
                        DetailPage(
                            browseId = browseId,
                            title = title,
                            subtitle = artist,
                            thumbnailUrl = art,
                            songs = UiState.Success(tracks),
                            type = BrowseType.ALBUM,
                        )
                    } else {
                        val query = "$fallbackTitle $fallbackSubtitle".trim()
                        val fallbackTracks = YtMusicRepository.search(query, SearchFilter.SONGS)
                            .getOrDefault(emptyList())
                            .mapNotNull {
                                when (it) {
                                    is SearchResult.TopTrack -> it.song
                                    is SearchResult.Track -> it.song
                                    else -> null
                                }
                            }
                            .take(25)
                        DetailPage(
                            browseId = browseId,
                            title = fallbackTitle,
                            subtitle = fallbackSubtitle,
                            thumbnailUrl = fallbackThumbnail,
                            songs = UiState.Success(fallbackTracks),
                            type = BrowseType.ALBUM,
                        )
                    }
                }

                browseId.startsWith("sp:artist:") -> {
                    val id = browseId.removePrefix("sp:artist:")
                    val artistBody = withTimeoutOrNull(2_500L) { spotifyGet("$SPOTIFY_API/artists/$id", bearer, clientToken, allowRetryOn401 = false) }
                    val artistObj = artistBody?.let { json.parseToJsonElement(it).jsonObject }
                    val title = artistObj?.get("name")?.jsonPrimitive?.contentOrNull ?: fallbackTitle
                    val art = largestImageUrl(artistObj?.get("images")?.jsonArray) ?: fallbackThumbnail

                    val topBody = withTimeoutOrNull(2_500L) { spotifyGet("$SPOTIFY_API/artists/$id/top-tracks?market=$market", bearer, clientToken, allowRetryOn401 = false) }
                    var topSongs = topBody?.let { b ->
                        json.parseToJsonElement(b).jsonObject["tracks"]?.jsonArray.orEmpty()
                            .mapNotNull { parseTrackObject(it as? JsonObject) }
                    }.orEmpty()
                    if (topSongs.isEmpty() && title.isNotBlank()) {
                        topSongs = YtMusicRepository.search("$title top songs", SearchFilter.SONGS)
                            .getOrDefault(emptyList())
                            .mapNotNull {
                                when (it) {
                                    is SearchResult.TopTrack -> it.song
                                    is SearchResult.Track -> it.song
                                    else -> null
                                }
                            }
                            .take(25)
                    }

                    val albumsBody = spotifyGet(
                        "$SPOTIFY_API/artists/$id/albums?include_groups=album,single&limit=20&market=$market",
                        bearer,
                        clientToken,
                    )
                    val albums = albumsBody?.let { b ->
                        json.parseToJsonElement(b).jsonObject["items"]?.jsonArray.orEmpty()
                            .mapNotNull { parseAlbumBrowse(it as? JsonObject)?.toShelfItem() }
                    }.orEmpty()
                    val sections = if (albums.isNotEmpty()) listOf(HomeShelf("Albums", albums)) else emptyList()

                    DetailPage(
                        browseId = browseId,
                        title = title,
                        subtitle = fallbackSubtitle,
                        thumbnailUrl = art,
                        songs = UiState.Success(topSongs),
                        type = BrowseType.ARTIST,
                        sections = sections,
                    )
                }

                else -> error("Unsupported Spotify item: $browseId")
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    /**
     * Resolves a Spotify song (or list of songs) to playable stream IDs while
     * preserving Spotify title, artist, album, and high-res artwork, and records
     * the started track into local Spotify Recently Played.
     */
    suspend fun resolvePlayableQueue(songs: List<Song>, startIndex: Int): Pair<List<Song>, Int> =
        withContext(Dispatchers.IO) {
            if (songs.isEmpty()) return@withContext emptyList<Song>() to 0
            val safeStart = startIndex.coerceIn(0, songs.lastIndex)
            recordPlayed(songs[safeStart])
            val windowEnd = (safeStart + 4).coerceAtMost(songs.size)
            val window = songs.subList(safeStart, windowEnd)
            val gate = Semaphore(4)

            val resolved = coroutineScope {
                window.map { song ->
                    async {
                        if (!isSpotifySong(song)) return@async song
                        gate.withPermit { resolveSingleSongInternal(song) }
                    }
                }.awaitAll()
            }.filterNotNull()

            resolved to 0
        }

    /**
     * Resolves the remaining playlist songs after the initial fast-start window
     * in batches so the full user playlist queues up in order without stalling start.
     */
    suspend fun resolveRemainingPlayableSongs(
        songs: List<Song>,
        startIndex: Int,
        initialWindow: Int = 4,
        onBatchResolved: suspend (List<Song>) -> Unit,
    ) = withContext(Dispatchers.IO) {
        if (songs.isEmpty()) return@withContext
        val safeStart = startIndex.coerceIn(0, songs.lastIndex)
        val tailStart = (safeStart + initialWindow).coerceAtMost(songs.size)
        if (tailStart >= songs.size) return@withContext
        val remaining = songs.subList(tailStart, (tailStart + 200).coerceAtMost(songs.size))
        val gate = Semaphore(6)
        remaining.chunked(6).forEach { batch ->
            val resolvedBatch = coroutineScope {
                batch.map { song ->
                    async {
                        if (!isSpotifySong(song)) return@async song
                        gate.withPermit { resolveSingleSongInternal(song) }
                    }
                }.awaitAll()
            }.filterNotNull()
            if (resolvedBatch.isNotEmpty()) {
                onBatchResolved(resolvedBatch)
            }
        }
    }

    suspend fun resolveSingleSong(song: Song): Song? = withContext(Dispatchers.IO) {
        recordPlayed(song)
        resolveSingleSongInternal(song)
    }

    private suspend fun resolveSingleSongInternal(song: Song): Song? {
        if (!isSpotifySong(song)) return song
        val cached = synchronized(resolvedVideoIdCache) { resolvedVideoIdCache[song.videoId] }
        if (cached != null) {
            return song.copy(videoId = cached)
        }
        val query = "${song.title} ${song.artist}".trim()
        val hits = YtMusicRepository.search(query, SearchFilter.SONGS)
            .getOrDefault(emptyList())
            .mapNotNull {
                when (it) {
                    is SearchResult.TopTrack -> it.song
                    is SearchResult.Track -> it.song
                    else -> null
                }
            }
        val best = hits.firstOrNull { hit ->
            hit.title.equals(song.title, ignoreCase = true) ||
                hit.artist.contains(song.artist.substringBefore(",").trim(), ignoreCase = true)
        } ?: hits.firstOrNull() ?: return null

        synchronized(resolvedVideoIdCache) {
            resolvedVideoIdCache[song.videoId] = best.videoId
        }
        return song.copy(
            videoId = best.videoId,
            thumbnailUrl = song.thumbnailUrl ?: best.thumbnailUrl,
            durationText = song.durationText ?: best.durationText,
        )
    }


    private data class ParsedPathfinderHome(
        val shelves: List<HomeShelf>,
        val recentTracks: List<Song>,
    )

    private fun parsePathfinderHomePayloads(payloads: List<String>): ParsedPathfinderHome {
        if (payloads.isEmpty()) return ParsedPathfinderHome(emptyList(), emptyList())
        val shelves = mutableListOf<HomeShelf>()
        val recentTracks = mutableListOf<Song>()
        val seenShelfTitles = HashSet<String>()

        for (raw in payloads) {
            runCatching {
                val root = json.parseToJsonElement(raw).jsonObject
                val data = root["data"]?.jsonObject ?: return@runCatching
                val sections = data["home"]?.jsonObject
                    ?.get("sectionContainer")?.jsonObject
                    ?.get("sections")?.jsonObject
                    ?.get("items")?.jsonArray
                    ?: return@runCatching

                for (secEl in sections) {
                    val secObj = secEl as? JsonObject ?: continue
                    val secData = secObj["data"]?.jsonObject
                    val title = secData?.get("title")?.jsonObject?.get("transformedLabel")?.jsonPrimitive?.contentOrNull
                        ?: secData?.get("title")?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                        ?: secData?.get("headerText")?.jsonPrimitive?.contentOrNull
                        ?: continue
                    val cleanTitle = title.trim()
                    if (cleanTitle.isBlank()) continue
                    val sectionItems = secObj["sectionItems"]?.jsonObject?.get("items")?.jsonArray ?: continue
                    val isRecentSection = cleanTitle.contains("recent", ignoreCase = true)

                    val shelfItems = mutableListOf<ShelfItem>()
                    val seenCardKeys = HashSet<String>()
                    for (itemEl in sectionItems) {
                        val itemObj = itemEl as? JsonObject ?: continue
                        val content = itemObj["content"]?.jsonObject ?: continue
                        val inner = content["data"]?.jsonObject ?: continue
                        val parsed = parsePathfinderCard(inner, isRecentSection, recentTracks) ?: continue
                        val cardKey = "${parsed.videoId}|${parsed.browseId}|${parsed.title}"
                        if (seenCardKeys.add(cardKey)) {
                            shelfItems.add(parsed)
                        }
                    }
                    if (shelfItems.isNotEmpty() && seenShelfTitles.add(cleanTitle.lowercase(Locale.ROOT))) {
                        shelves.add(HomeShelf(cleanTitle, shelfItems))
                    }
                }
            }
        }
        return ParsedPathfinderHome(shelves = shelves, recentTracks = recentTracks)
    }

    private fun parsePathfinderCard(
        inner: JsonObject,
        collectRecentTrack: Boolean,
        recentTracksOut: MutableList<Song>,
    ): ShelfItem? {
        val typeName = inner["__typename"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val uri = inner["uri"]?.jsonPrimitive?.contentOrNull.orEmpty()

        fun firstSourceUrl(imagesContainer: JsonObject?): String? {
            val sources = imagesContainer?.get("sources")?.jsonArray ?: return null
            return sources.mapNotNull { it as? JsonObject }
                .maxByOrNull { it["width"]?.jsonPrimitive?.intOrNull ?: 0 }
                ?.get("url")?.jsonPrimitive?.contentOrNull
        }

        fun firstImageFromItems(imagesObj: JsonObject?): String? {
            val items = imagesObj?.get("items")?.jsonArray ?: return null
            for (el in items) {
                val url = firstSourceUrl(el as? JsonObject)
                if (!url.isNullOrBlank()) return url
            }
            return null
        }

        return when {
            typeName.contains("Playlist", ignoreCase = true) || uri.startsWith("spotify:playlist:") -> {
                val id = uri.substringAfter("spotify:playlist:", "").takeIf { it.isNotBlank() } ?: return null
                val name = inner["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
                val desc = inner["description"]?.jsonPrimitive?.contentOrNull?.replace(Regex("<[^>]*>"), "")?.trim()
                val owner = inner["ownerV2"]?.jsonObject?.get("data")?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
                val img = firstImageFromItems(inner["images"]?.jsonObject)
                ShelfItem(
                    title = name,
                    subtitle = owner?.takeIf { it.isNotBlank() } ?: desc?.takeIf { it.isNotBlank() } ?: "Spotify",
                    thumbnailUrl = img,
                    videoId = null,
                    browseId = "sp:playlist:$id",
                )
            }

            typeName.contains("Album", ignoreCase = true) || uri.startsWith("spotify:album:") -> {
                val id = uri.substringAfter("spotify:album:", "").takeIf { it.isNotBlank() } ?: return null
                val name = inner["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
                val artists = inner["artists"]?.jsonObject?.get("items")?.jsonArray.orEmpty()
                    .mapNotNull { (it as? JsonObject)?.get("profile")?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull }
                    .joinToString(", ")
                val img = firstSourceUrl(inner["coverArt"]?.jsonObject)
                ShelfItem(
                    title = name,
                    subtitle = artists.ifBlank { "Album" },
                    thumbnailUrl = img,
                    videoId = null,
                    browseId = "sp:album:$id",
                )
            }

            typeName.contains("Artist", ignoreCase = true) || uri.startsWith("spotify:artist:") -> {
                val id = uri.substringAfter("spotify:artist:", "").takeIf { it.isNotBlank() } ?: return null
                val name = inner["profile"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: inner["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: return null
                val img = firstSourceUrl(inner["visuals"]?.jsonObject?.get("avatarImage")?.jsonObject)
                ShelfItem(
                    title = name,
                    subtitle = "Artist",
                    thumbnailUrl = img,
                    videoId = null,
                    browseId = "sp:artist:$id",
                )
            }

            typeName.contains("Track", ignoreCase = true) || uri.startsWith("spotify:track:") -> {
                val id = uri.substringAfter("spotify:track:", "").takeIf { it.isNotBlank() } ?: return null
                val name = inner["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
                val artists = inner["artists"]?.jsonObject?.get("items")?.jsonArray.orEmpty()
                    .mapNotNull { (it as? JsonObject)?.get("profile")?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull }
                    .joinToString(", ")
                val albumObj = inner["albumOfTrack"]?.jsonObject
                val img = firstSourceUrl(albumObj?.get("coverArt")?.jsonObject)
                val song = Song(
                    videoId = "sp:track:$id",
                    title = name,
                    artist = artists.ifBlank { "Spotify" },
                    thumbnailUrl = img,
                    durationText = null,
                )
                if (collectRecentTrack) {
                    recentTracksOut.add(song)
                }
                song.toShelfItem()
            }

            else -> null
        }
    }

    // ── Private helpers ────────────────────────────────────────────────────────

    private fun parseSearchBody(body: String, filter: SearchFilter): List<SearchResult> {
        val root = json.parseToJsonElement(body).jsonObject
        return buildList {
            val tracks = root["tracks"]?.jsonObject?.get("items")?.jsonArray.orEmpty()
                .mapNotNull { parseTrackObject(it as? JsonObject) }
            tracks.forEachIndexed { idx, song ->
                add(if (idx == 0 && filter == SearchFilter.ALL) SearchResult.TopTrack(song) else SearchResult.Track(song))
            }

            val artists = root["artists"]?.jsonObject?.get("items")?.jsonArray.orEmpty()
                .mapNotNull { parseArtistBrowse(it as? JsonObject) }
            artists.forEach { add(SearchResult.Browse(it)) }

            val albums = root["albums"]?.jsonObject?.get("items")?.jsonArray.orEmpty()
                .mapNotNull { parseAlbumBrowse(it as? JsonObject) }
            albums.forEach { add(SearchResult.Browse(it)) }

            val playlists = root["playlists"]?.jsonObject?.get("items")?.jsonArray.orEmpty()
                .mapNotNull { parsePlaylistBrowse(it as? JsonObject) }
            playlists.forEach { add(SearchResult.Browse(it)) }
        }
    }

    private suspend fun fetchUserPlaylistsShelf(): HomeShelf? {
        val playlists = SpotifyLibrary.playlists()
        if (playlists.isEmpty()) return null
        val items = playlists.map { pl ->
            ShelfItem(
                title = pl.name,
                subtitle = pl.owner ?: if (pl.id == SpotifyLibrary.LIKED_ID) "Spotify" else "Playlist",
                thumbnailUrl = pl.imageUrl,
                videoId = null,
                browseId = "sp:playlist:${pl.id}",
            )
        }
        return HomeShelf("Your Playlists", items)
    }

    private suspend fun fetchRecentlyPlayed(bearer: String, clientToken: String?, limit: Int): List<Song> {
        val body = spotifyGet("$SPOTIFY_API/me/player/recently-played?limit=$limit", bearer, clientToken)
            ?: return emptyList()
        val items = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray ?: return emptyList()
        val seen = HashSet<String>()
        return items.mapNotNull { entry ->
            val trackObj = (entry as? JsonObject)?.get("track") as? JsonObject
            parseTrackObject(trackObj)?.takeIf { seen.add(it.videoId) }
        }
    }

    private suspend fun fetchTopTracks(bearer: String, clientToken: String?, limit: Int): List<Song> {
        for (range in listOf("short_term", "medium_term", "long_term")) {
            val body = spotifyGet("$SPOTIFY_API/me/top/tracks?limit=$limit&time_range=$range", bearer, clientToken)
            if (!body.isNullOrBlank()) {
                val items = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray.orEmpty()
                    .mapNotNull { parseTrackObject(it as? JsonObject) }
                if (items.isNotEmpty()) return items
            }
        }
        return emptyList()
    }

    private suspend fun fetchSuggestedTracks(
        bearer: String,
        clientToken: String?,
        seedTrackIds: List<String>,
        seedSongs: List<Song>,
    ): List<Song> {
        val market = currentMarket()
        if (seedTrackIds.isNotEmpty()) {
            val recUrl = "$SPOTIFY_API/recommendations".toHttpUrl().newBuilder()
                .addQueryParameter("seed_tracks", seedTrackIds.joinToString(","))
                .addQueryParameter("market", market)
                .addQueryParameter("limit", "20")
                .build()
                .toString()
            val body = spotifyGet(recUrl, bearer, clientToken)
            if (!body.isNullOrBlank()) {
                val tracks = json.parseToJsonElement(body).jsonObject["tracks"]?.jsonArray.orEmpty()
                    .mapNotNull { parseTrackObject(it as? JsonObject) }
                if (tracks.isNotEmpty()) return tracks
            }
        }
        // Fallback 1: medium-term top tracks when recommendations endpoint is restricted
        val body = spotifyGet("$SPOTIFY_API/me/top/tracks?limit=20&time_range=medium_term", bearer, clientToken)
        if (!body.isNullOrBlank()) {
            val items = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray.orEmpty()
                .mapNotNull { parseTrackObject(it as? JsonObject) }
            if (items.isNotEmpty()) return items
        }
        // Fallback 2: artist-seeded suggestions so "Suggested For You" always populates on Home
        val seedArtists = seedSongs.map { it.artist.substringBefore(",").trim() }
            .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
            .distinct()
            .take(3)
        if (seedArtists.isNotEmpty()) {
            val existingKeys = seedSongs.map { normalizeSongKey(it) }.toHashSet()
            val discovered = mutableListOf<Song>()
            for (artist in seedArtists) {
                val hits = YtMusicRepository.search("$artist popular songs", SearchFilter.SONGS)
                    .getOrDefault(emptyList())
                    .mapNotNull {
                        when (it) {
                            is SearchResult.TopTrack -> it.song
                            is SearchResult.Track -> it.song
                            else -> null
                        }
                    }
                    .filter { existingKeys.add(normalizeSongKey(it)) }
                    .take(7)
                discovered.addAll(hits)
            }
            if (discovered.isNotEmpty()) return discovered.take(20)
        }
        return emptyList()
    }

    private suspend fun fetchTopArtistsShelf(bearer: String, clientToken: String?): HomeShelf? {
        val body = spotifyGet("$SPOTIFY_API/me/top/artists?limit=20&time_range=short_term", bearer, clientToken)
            ?: spotifyGet("$SPOTIFY_API/me/top/artists?limit=20&time_range=medium_term", bearer, clientToken)
            ?: return null
        val items = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray.orEmpty()
            .mapNotNull { parseArtistBrowse(it as? JsonObject)?.toShelfItem() }
        return if (items.isNotEmpty()) HomeShelf("Your Top Artists", items) else null
    }

    private suspend fun fetchNewReleasesShelf(bearer: String, clientToken: String?): HomeShelf? {
        val market = currentMarket()
        val body = spotifyGet("$SPOTIFY_API/browse/new-releases?limit=20&country=$market", bearer, clientToken)
            ?: return null
        val items = json.parseToJsonElement(body).jsonObject["albums"]?.jsonObject?.get("items")?.jsonArray.orEmpty()
            .mapNotNull { parseAlbumBrowse(it as? JsonObject)?.toShelfItem() }
        return if (items.isNotEmpty()) HomeShelf("New Releases", items) else null
    }

    private suspend fun fetchSavedAlbumsShelf(bearer: String, clientToken: String?): HomeShelf? {
        val body = spotifyGet("$SPOTIFY_API/me/albums?limit=30", bearer, clientToken) ?: return null
        val items = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray.orEmpty()
            .mapNotNull { entry ->
                val albumObj = (entry as? JsonObject)?.get("album") as? JsonObject
                parseAlbumBrowse(albumObj)?.toShelfItem()
            }
        return if (items.isNotEmpty()) HomeShelf("Albums", items) else null
    }

    private suspend fun fetchFollowedArtistsShelf(bearer: String, clientToken: String?): HomeShelf? {
        val body = spotifyGet("$SPOTIFY_API/me/following?type=artist&limit=30", bearer, clientToken) ?: return null
        val items = json.parseToJsonElement(body).jsonObject["artists"]?.jsonObject?.get("items")?.jsonArray.orEmpty()
            .mapNotNull { parseArtistBrowse(it as? JsonObject)?.toShelfItem() }
        return if (items.isNotEmpty()) HomeShelf("Artists", items) else null
    }

    private suspend fun spotifyGet(
        url: String,
        bearer: String,
        clientToken: String?,
        allowRetryOn401: Boolean = true,
    ): String? {
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $bearer")
            .header("Accept", "application/json")
            .header("Accept-Language", "en")
            .header("app-platform", "WebPlayer")
            .header("Origin", "https://open.spotify.com")
            .header("Referer", "https://open.spotify.com/")
            .header("User-Agent", USER_AGENT)
            .apply {
                if (!clientToken.isNullOrBlank()) header("Client-Token", clientToken)
            }
            .get()
            .build()
        return try {
            val (code, body) = awaitCallWithCode(req)
            val now = System.currentTimeMillis()
            if (code == 401 && allowRetryOn401 && isSignedIn && now - lastTokenInvalidateMs > 60_000L) {
                lastTokenInvalidateMs = now
                SpotifyToken.invalidate()
                val freshBearer = SpotifyToken.accessToken() ?: return null
                val freshClient = SpotifyToken.clientToken()
                return spotifyGet(url, freshBearer, freshClient, allowRetryOn401 = false)
            }
            if (code !in 200..299) {
                Log.w(TAG, "Spotify GET HTTP $code for $url")
                return null
            }
            body
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Spotify GET failed for $url: ${e.message}")
            null
        }
    }

    private suspend fun awaitCallWithCode(request: Request): Pair<Int, String?> = suspendCancellableCoroutine { cont ->
        val call = Http.client.newCall(request)
        cont.invokeOnCancellation { runCatching { call.cancel() } }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isCancelled) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val text = if (resp.isSuccessful) resp.body?.string() else null
                    if (!cont.isCancelled) cont.resume(resp.code to text)
                }
            }
        })
    }

    private fun currentMarket(): String =
        Locale.getDefault().country.takeIf { it.length == 2 }?.uppercase(Locale.ROOT) ?: "IN"

    private fun normalizeSongKey(song: Song): String =
        "${song.title.trim().lowercase(Locale.ROOT)}|${song.artist.substringBefore(",").trim().lowercase(Locale.ROOT)}"

    private fun encodePersistedRecents(songs: List<Song>): String =
        buildJsonArray {
            songs.forEach { song ->
                addJsonObject {
                    put("videoId", song.videoId)
                    put("title", song.title)
                    put("artist", song.artist)
                    song.thumbnailUrl?.let { put("thumbnailUrl", it) }
                    song.durationText?.let { put("durationText", it) }
                }
            }
        }.toString()

    private fun decodePersistedRecents(raw: String): List<Song> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.parseToJsonElement(raw).jsonArray.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val videoId = obj["videoId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                val artist = obj["artist"]?.jsonPrimitive?.contentOrNull.orEmpty()
                Song(
                    videoId = videoId,
                    title = title,
                    artist = artist,
                    thumbnailUrl = obj["thumbnailUrl"]?.jsonPrimitive?.contentOrNull,
                    durationText = obj["durationText"]?.jsonPrimitive?.contentOrNull,
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun Song.toShelfItem(): ShelfItem = ShelfItem(
        title = title,
        subtitle = artist,
        thumbnailUrl = thumbnailUrl,
        videoId = videoId,
        browseId = null,
    )

    private fun BrowseItem.toShelfItem(): ShelfItem = ShelfItem(
        title = title,
        subtitle = subtitle,
        thumbnailUrl = thumbnailUrl,
        videoId = null,
        browseId = browseId,
    )

    private fun SpotifyTrack.toSong(): Song = Song(
        videoId = "sp:track:$id",
        title = title,
        artist = artist,
        thumbnailUrl = imageUrl,
        durationText = formatDurationMs(durationMs.toLong()),
    )

    private fun parseTrackObject(
        obj: JsonObject?,
        fallbackArtwork: String? = null,
    ): Song? {
        obj ?: return null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val artist = joinArtists(obj["artists"]?.jsonArray).ifBlank { "Unknown Artist" }
        val albumObj = obj["album"] as? JsonObject
        val art = largestImageUrl(albumObj?.get("images")?.jsonArray) ?: fallbackArtwork
        val durMs = obj["duration_ms"]?.jsonPrimitive?.longOrNull ?: 0L
        return Song(
            videoId = "sp:track:$id",
            title = name,
            artist = artist,
            thumbnailUrl = art,
            durationText = formatDurationMs(durMs),
        )
    }

    private fun parseAlbumBrowse(obj: JsonObject?): BrowseItem? {
        obj ?: return null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val artist = joinArtists(obj["artists"]?.jsonArray)
        val art = largestImageUrl(obj["images"]?.jsonArray)
        return BrowseItem(
            browseId = "sp:album:$id",
            title = name,
            subtitle = artist.ifBlank { "Album" },
            thumbnailUrl = art,
            type = BrowseType.ALBUM,
        )
    }

    private fun parseArtistBrowse(obj: JsonObject?): BrowseItem? {
        obj ?: return null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val art = largestImageUrl(obj["images"]?.jsonArray)
        return BrowseItem(
            browseId = "sp:artist:$id",
            title = name,
            subtitle = "Artist",
            thumbnailUrl = art,
            type = BrowseType.ARTIST,
        )
    }

    private fun parsePlaylistBrowse(obj: JsonObject?): BrowseItem? {
        obj ?: return null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val owner = obj["owner"]?.jsonObject?.get("display_name")?.jsonPrimitive?.contentOrNull
        val art = largestImageUrl(obj["images"]?.jsonArray)
        return BrowseItem(
            browseId = "sp:playlist:$id",
            title = name,
            subtitle = owner ?: "Playlist",
            thumbnailUrl = art,
            type = BrowseType.PLAYLIST,
        )
    }

    private fun joinArtists(arr: JsonArray?): String =
        arr.orEmpty()
            .mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
            .joinToString(", ")

    private fun largestImageUrl(arr: JsonArray?): String? =
        arr.orEmpty()
            .mapNotNull { it as? JsonObject }
            .firstOrNull { !it["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank() }
            ?.get("url")?.jsonPrimitive?.contentOrNull

    private fun formatDurationMs(ms: Long): String? {
        if (ms <= 0L) return null
        val totalSec = ms / 1000L
        val m = totalSec / 60L
        val s = totalSec % 60L
        return "%d:%02d".format(Locale.US, m, s)
    }
}
