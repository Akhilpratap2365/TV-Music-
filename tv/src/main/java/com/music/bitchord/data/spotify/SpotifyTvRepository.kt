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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Full Spotify Catalog & User Library client for TV Music+.
 *
 * Uses [SpotifyToken] (minted from [AppSettings.spotifySpdcToken]) together with
 * [SpotifyLibrary] (Pathfinder GraphQL) and Spotify's Web API (`api.spotify.com/v1`)
 * to load personal playlists, Liked Songs, recently played tracks, personalized
 * recommendations/suggestions, saved albums, followed artists, and full search.
 * Playback resolves each Spotify track to a stream through TV Music+'s audio engine
 * (supporting Hi-Res Lossless / Dolby Atmos when available from configured lossless
 * sources, with best-available YouTube fallback) while preserving Spotify metadata.
 */
object SpotifyTvRepository {

    private const val TAG = "SpotifyTvRepo"
    private const val SPOTIFY_API = "https://api.spotify.com/v1"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // Bounded LRU cache (max 400 entries) so 2 GB RAM TVs stay lean.
    private val resolvedVideoIdCache = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 400
    }

    private val _syncEpoch = MutableStateFlow(0L)
    val syncEpoch: StateFlow<Long> = _syncEpoch.asStateFlow()

    /** Triggers an automatic fresh pull of Spotify playlists, Liked Songs, suggestions, and home shelves. */
    fun requestSync() {
        _syncEpoch.value = System.currentTimeMillis()
    }

    val isSignedIn: Boolean
        get() = AppSettings.spotifySpdcToken.value.isNotBlank()

    fun isSpotifyBrowseId(browseId: String): Boolean = browseId.startsWith("sp:")

    fun isSpotifySong(song: Song): Boolean = song.videoId.startsWith("sp:track:")

    /** Loads Spotify Home shelves: Your Playlists, Recently Played, Top Tracks, Suggested For You, Top Artists, New Releases. */
    suspend fun loadHome(): Result<List<HomeShelf>> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isSignedIn) {
                return@runCatching emptyList()
            }
            val bearer = SpotifyToken.accessToken()
                ?: error("Spotify session expired. Please sign in to Spotify again in Settings.")
            val clientToken = SpotifyToken.clientToken()
            val shelves = mutableListOf<HomeShelf>()

            // 1. Personal Playlists (including Liked Songs)
            runCatching { fetchUserPlaylistsShelf() }.getOrNull()?.let {
                if (it.items.isNotEmpty()) shelves.add(it)
            }

            // 2. Recently Played
            val recentSongs = runCatching { fetchRecentlyPlayed(bearer, clientToken, 20) }.getOrDefault(emptyList())
            if (recentSongs.isNotEmpty()) {
                shelves.add(HomeShelf("Recently Played", recentSongs.map { it.toShelfItem() }))
            }

            // 3. Your Top Tracks
            val topTracks = runCatching { fetchTopTracks(bearer, clientToken, 20) }.getOrDefault(emptyList())
            if (topTracks.isNotEmpty()) {
                shelves.add(HomeShelf("Your Top Tracks", topTracks.map { it.toShelfItem() }))
            }

            // 4. Personalized Suggestions (Recommendations seeded from top / recent tracks, or related artists fallback)
            val seedTrackIds = (topTracks + recentSongs)
                .map { it.videoId.removePrefix("sp:track:") }
                .distinct()
                .take(5)
            val suggestions = runCatching { fetchSuggestedTracks(bearer, clientToken, seedTrackIds) }
                .getOrDefault(emptyList())
            if (suggestions.isNotEmpty()) {
                shelves.add(HomeShelf("Suggested For You", suggestions.map { it.toShelfItem() }))
            }

            // 5. Your Top Artists
            runCatching { fetchTopArtistsShelf(bearer, clientToken) }.getOrNull()?.let {
                if (it.items.isNotEmpty()) shelves.add(it)
            }

            // 6. New Releases
            runCatching { fetchNewReleasesShelf(bearer, clientToken) }.getOrNull()?.let {
                if (it.items.isNotEmpty()) shelves.add(it)
            }

            if (shelves.isEmpty()) error("No Spotify shelves available right now. Try syncing again.")
            shelves
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** Searches Spotify across songs, albums, artists, and playlists. */
    suspend fun search(query: String, filter: SearchFilter): Result<List<SearchResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@runCatching emptyList()
            val bearer = SpotifyToken.accessToken()
                ?: error("Sign in to Spotify in Settings to search Spotify.")
            val clientToken = SpotifyToken.clientToken()
            val types = when (filter) {
                SearchFilter.SONGS -> "track"
                SearchFilter.ALBUMS -> "album"
                SearchFilter.ARTISTS -> "artist"
                SearchFilter.PLAYLISTS -> "playlist"
                else -> "track,album,artist,playlist"
            }
            val url = "$SPOTIFY_API/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", trimmed)
                .addQueryParameter("type", types)
                .addQueryParameter("limit", "20")
                .build()
                .toString()
            val body = spotifyGet(url, bearer, clientToken) ?: error("Spotify search failed.")
            val root = json.parseToJsonElement(body).jsonObject

            buildList {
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

            val playlistsShelf = runCatching { fetchUserPlaylistsShelf() }.getOrNull()
            val likedSongs = runCatching {
                SpotifyLibrary.tracks(SpotifyLibrary.LIKED_ID).map { it.toSong() }
            }.getOrDefault(emptyList())
            val albumsShelf = runCatching { fetchSavedAlbumsShelf(bearer, clientToken) }.getOrNull()
            val artistsShelf = runCatching { fetchFollowedArtistsShelf(bearer, clientToken) }.getOrNull()

            val shelves = listOfNotNull(playlistsShelf, albumsShelf, artistsShelf).filter { it.items.isNotEmpty() }
            LibraryPage(
                likedSongs = likedSongs,
                librarySongs = likedSongs,
                shelves = shelves,
            )
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** Loads recently played songs from the user's Spotify account. */
    suspend fun loadRecentlyPlayed(): Result<List<Song>> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isSignedIn) return@runCatching emptyList()
            val bearer = SpotifyToken.accessToken() ?: return@runCatching emptyList()
            val clientToken = SpotifyToken.clientToken()
            fetchRecentlyPlayed(bearer, clientToken, 30)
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

            when {
                browseId.startsWith("sp:playlist:") -> {
                    val id = browseId.removePrefix("sp:playlist:")
                    val libTracks = runCatching { SpotifyLibrary.tracks(id).map { it.toSong() } }.getOrNull()
                    val libCover = runCatching { SpotifyLibrary.cover(id) }.getOrNull()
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
                        val body = spotifyGet("$SPOTIFY_API/playlists/$id", bearer, clientToken)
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
                    val body = spotifyGet("$SPOTIFY_API/albums/$id", bearer, clientToken)
                        ?: error("Could not load Spotify album.")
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
                }

                browseId.startsWith("sp:artist:") -> {
                    val id = browseId.removePrefix("sp:artist:")
                    val artistBody = spotifyGet("$SPOTIFY_API/artists/$id", bearer, clientToken)
                    val artistObj = artistBody?.let { json.parseToJsonElement(it).jsonObject }
                    val title = artistObj?.get("name")?.jsonPrimitive?.contentOrNull ?: fallbackTitle
                    val art = largestImageUrl(artistObj?.get("images")?.jsonArray) ?: fallbackThumbnail
                    val market = Locale.getDefault().country.takeIf { it.length == 2 }?.uppercase(Locale.ROOT) ?: "IN"

                    val topBody = spotifyGet("$SPOTIFY_API/artists/$id/top-tracks?market=$market", bearer, clientToken)
                    val topSongs = topBody?.let { b ->
                        json.parseToJsonElement(b).jsonObject["tracks"]?.jsonArray.orEmpty()
                            .mapNotNull { parseTrackObject(it as? JsonObject) }
                    }.orEmpty()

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
     * preserving Spotify title, artist, album, and high-res artwork.
     */
    suspend fun resolvePlayableQueue(songs: List<Song>, startIndex: Int): Pair<List<Song>, Int> =
        withContext(Dispatchers.IO) {
            if (songs.isEmpty()) return@withContext emptyList<Song>() to 0
            val safeStart = startIndex.coerceIn(0, songs.lastIndex)
            val windowEnd = (safeStart + 20).coerceAtMost(songs.size)
            val window = songs.subList(safeStart, windowEnd)
            val gate = Semaphore(3)

            val resolved = coroutineScope {
                window.map { song ->
                    async {
                        if (!isSpotifySong(song)) return@async song
                        gate.withPermit { resolveSingleSong(song) }
                    }
                }.awaitAll()
            }.filterNotNull()

            resolved to 0
        }

    suspend fun resolveSingleSong(song: Song): Song? = withContext(Dispatchers.IO) {
        if (!isSpotifySong(song)) return@withContext song
        val cached = synchronized(resolvedVideoIdCache) { resolvedVideoIdCache[song.videoId] }
        if (cached != null) {
            return@withContext song.copy(videoId = cached)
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
        } ?: hits.firstOrNull() ?: return@withContext null

        synchronized(resolvedVideoIdCache) {
            resolvedVideoIdCache[song.videoId] = best.videoId
        }
        song.copy(
            videoId = best.videoId,
            thumbnailUrl = song.thumbnailUrl ?: best.thumbnailUrl,
            durationText = song.durationText ?: best.durationText,
        )
    }

    // ── Private helpers ────────────────────────────────────────────────────────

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
        val body = spotifyGet("$SPOTIFY_API/me/top/tracks?limit=$limit&time_range=short_term", bearer, clientToken)
            ?: return emptyList()
        val items = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray ?: return emptyList()
        return items.mapNotNull { parseTrackObject(it as? JsonObject) }
    }

    private suspend fun fetchSuggestedTracks(
        bearer: String,
        clientToken: String?,
        seedTrackIds: List<String>,
    ): List<Song> {
        if (seedTrackIds.isNotEmpty()) {
            val recUrl = "$SPOTIFY_API/recommendations".toHttpUrl().newBuilder()
                .addQueryParameter("seed_tracks", seedTrackIds.joinToString(","))
                .addQueryParameter("limit", "20")
                .build()
                .toString()
            val body = spotifyGet(recUrl, bearer, clientToken)
            if (body != null) {
                val tracks = json.parseToJsonElement(body).jsonObject["tracks"]?.jsonArray.orEmpty()
                    .mapNotNull { parseTrackObject(it as? JsonObject) }
                if (tracks.isNotEmpty()) return tracks
            }
        }
        // Fallback: medium-term top tracks when recommendations endpoint is restricted
        val body = spotifyGet("$SPOTIFY_API/me/top/tracks?limit=20&time_range=medium_term", bearer, clientToken)
            ?: return emptyList()
        val items = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray ?: return emptyList()
        return items.mapNotNull { parseTrackObject(it as? JsonObject) }
    }

    private suspend fun fetchTopArtistsShelf(bearer: String, clientToken: String?): HomeShelf? {
        val body = spotifyGet("$SPOTIFY_API/me/top/artists?limit=20&time_range=short_term", bearer, clientToken)
            ?: return null
        val items = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray.orEmpty()
            .mapNotNull { parseArtistBrowse(it as? JsonObject)?.toShelfItem() }
        return if (items.isNotEmpty()) HomeShelf("Your Top Artists", items) else null
    }

    private suspend fun fetchNewReleasesShelf(bearer: String, clientToken: String?): HomeShelf? {
        val market = Locale.getDefault().country.takeIf { it.length == 2 }?.uppercase(Locale.ROOT) ?: "IN"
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

    private suspend fun spotifyGet(url: String, bearer: String, clientToken: String?): String? {
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $bearer")
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .apply {
                if (!clientToken.isNullOrBlank()) header("Client-Token", clientToken)
            }
            .get()
            .build()
        return try {
            awaitCall(req)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Spotify GET failed for $url: ${e.message}")
            null
        }
    }

    private suspend fun awaitCall(request: Request): String? = suspendCancellableCoroutine { cont ->
        val call = Http.client.newCall(request)
        cont.invokeOnCancellation { runCatching { call.cancel() } }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isCancelled) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val text = if (resp.isSuccessful) resp.body?.string() else null
                    if (!cont.isCancelled) cont.resume(text)
                }
            }
        })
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
