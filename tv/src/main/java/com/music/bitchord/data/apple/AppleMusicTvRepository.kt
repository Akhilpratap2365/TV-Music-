package com.music.bitchord.data.apple

import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.Http
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.BrowseItem
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.LibraryPage
import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.MoodGenreSection
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.settings.TvSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.util.Locale

/**
 * Full Apple Music Catalog & User Library client for TV Music+.
 *
 * Uses Apple Music's anonymous web developer bearer token for catalog browsing,
 * charts, genres, and search, plus the user's `Media-User-Token` (when signed in)
 * to load personal Apple Music playlists, favorite/library songs, albums, artists,
 * and recently played history. Playback resolves each Apple Music track to a
 * lossless/high-quality stream while preserving Apple Music metadata and artwork.
 */
object AppleMusicTvRepository {

    private const val TAG = "AppleMusicTvRepo"
    private const val AMP_API = "https://amp-api.music.apple.com/v1"
    private const val WEB_PLAYER = "https://music.apple.com/us/browse"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Volatile
    private var cachedDevToken: String? = null

    @Volatile
    private var devTokenFetchedAtMs: Long = 0L
    private const val DEV_TOKEN_TTL_MS = 6 * 60 * 60 * 1000L

    // Bounded LRU cache (max 400 entries) so 2 GB RAM TVs stay lean.
    private val resolvedVideoIdCache = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 400
    }

    private val _syncEpoch = MutableStateFlow(0L)
    val syncEpoch: StateFlow<Long> = _syncEpoch.asStateFlow()

    /** Triggers an automatic fresh pull of Apple Music playlists, favorites, and home shelves. */
    fun requestSync() {
        _syncEpoch.value = System.currentTimeMillis()
    }

    val isSignedIn: Boolean
        get() = TvSettings.appleMusicUserToken.value.isNotBlank()

    fun storefront(): String {
        val saved = TvSettings.appleMusicStorefront.value.trim().lowercase(Locale.ROOT)
        if (saved.length == 2) return saved
        return Locale.getDefault().country.takeIf { it.length == 2 }?.lowercase(Locale.ROOT) ?: "in"
    }

    fun isAppleBrowseId(browseId: String): Boolean = browseId.startsWith("am:")

    fun isAppleSong(song: Song): Boolean = song.videoId.startsWith("am:song:")

    /** Loads Apple Music Home shelves: personal library/recommendations (if signed in) + storefront Top Charts. */
    suspend fun loadHome(): Result<List<HomeShelf>> = withContext(Dispatchers.IO) {
        runCatching {
            val bearer = developerToken() ?: error("Unable to connect to Apple Music.")
            val sf = storefront()
            val userToken = TvSettings.appleMusicUserToken.value.trim().takeIf { it.isNotBlank() }
            val shelves = mutableListOf<HomeShelf>()

            // 1. Personal Apple Music shelves when signed in
            if (userToken != null) {
                runCatching { fetchUserPlaylistsShelf(bearer, userToken) }.getOrNull()?.let {
                    if (it.items.isNotEmpty()) shelves.add(it)
                }
                runCatching { fetchRecentlyPlayedShelf(bearer, userToken) }.getOrNull()?.let {
                    if (it.items.isNotEmpty()) shelves.add(it)
                }
                runCatching { fetchRecommendationsShelves(bearer, userToken) }.getOrNull()?.let {
                    shelves.addAll(it)
                }
            }

            // 2. Storefront Top Charts (Top Songs, Top Albums, Top Playlists)
            val chartsUrl = "$AMP_API/catalog/$sf/charts".toHttpUrl().newBuilder()
                .addQueryParameter("types", "songs,albums,playlists")
                .addQueryParameter("limit", "20")
                .build()
                .toString()
            val chartsBody = ampGet(chartsUrl, bearer, userToken)
            if (chartsBody != null) {
                val root = json.parseToJsonElement(chartsBody).jsonObject
                val results = root["results"]?.jsonObject
                parseChartGroup(results?.get("playlists")?.jsonArray, "Top Playlists", BrowseType.PLAYLIST)?.let(shelves::add)
                parseChartGroup(results?.get("songs")?.jsonArray, "Top Songs", null)?.let(shelves::add)
                parseChartGroup(results?.get("albums")?.jsonArray, "Top Albums", BrowseType.ALBUM)?.let(shelves::add)
            }

            if (shelves.isEmpty()) error("No Apple Music shelves available right now.")
            shelves
        }
    }

    /** Loads Apple Music genres for the Explore grid. */
    suspend fun loadExplore(): Result<List<MoodGenreSection>> = withContext(Dispatchers.IO) {
        runCatching {
            val bearer = developerToken() ?: error("Unable to connect to Apple Music.")
            val sf = storefront()
            val url = "$AMP_API/catalog/$sf/genres".toHttpUrl().newBuilder()
                .addQueryParameter("limit", "40")
                .build()
                .toString()
            val body = ampGet(url, bearer, null) ?: error("Could not load Apple Music genres.")
            val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: JsonArray(emptyList())

            val palette = listOf(
                0xFFFA2D48L, 0xFF0A84FFL, 0xFFBF5AF2L, 0xFFFF9F0AL,
                0xFF30D158L, 0xFF64D2FFL, 0xFFFF375FL, 0xFF5E5CE6L,
            )
            val items = data.mapIndexedNotNull { idx, el ->
                val obj = el as? JsonObject ?: return@mapIndexedNotNull null
                val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapIndexedNotNull null
                val name = obj["attributes"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
                    ?: return@mapIndexedNotNull null
                if (name.equals("Music", ignoreCase = true)) return@mapIndexedNotNull null
                MoodGenre(
                    title = name,
                    browseId = "am:genre:$id",
                    params = id,
                    thumbnailUrl = null,
                    stripeColor = palette[idx % palette.size],
                )
            }
            listOf(MoodGenreSection(title = "Apple Music Genres", items = items))
        }
    }

    /** Loads charts for a chosen Apple Music genre. */
    suspend fun loadGenreShelves(genreId: String): Result<List<HomeShelf>> = withContext(Dispatchers.IO) {
        runCatching {
            val bearer = developerToken() ?: error("Unable to connect to Apple Music.")
            val sf = storefront()
            val cleanId = genreId.removePrefix("am:genre:")
            val url = "$AMP_API/catalog/$sf/charts".toHttpUrl().newBuilder()
                .addQueryParameter("types", "songs,albums,playlists")
                .addQueryParameter("genre", cleanId)
                .addQueryParameter("limit", "20")
                .build()
                .toString()
            val body = ampGet(url, bearer, null) ?: error("Could not load genre charts.")
            val results = json.parseToJsonElement(body).jsonObject["results"]?.jsonObject
            buildList {
                parseChartGroup(results?.get("songs")?.jsonArray, "Top Songs", null)?.let(::add)
                parseChartGroup(results?.get("albums")?.jsonArray, "Top Albums", BrowseType.ALBUM)?.let(::add)
                parseChartGroup(results?.get("playlists")?.jsonArray, "Top Playlists", BrowseType.PLAYLIST)?.let(::add)
            }
        }
    }

    /** Searches the full Apple Music catalog across songs, albums, artists, and playlists. */
    suspend fun search(query: String, filter: SearchFilter): Result<List<SearchResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@runCatching emptyList()
            val bearer = developerToken() ?: error("Unable to connect to Apple Music.")
            val sf = storefront()
            val types = when (filter) {
                SearchFilter.SONGS -> "songs"
                SearchFilter.ALBUMS -> "albums"
                SearchFilter.ARTISTS -> "artists"
                SearchFilter.PLAYLISTS -> "playlists"
                else -> "songs,albums,artists,playlists"
            }
            val url = "$AMP_API/catalog/$sf/search".toHttpUrl().newBuilder()
                .addQueryParameter("term", trimmed)
                .addQueryParameter("types", types)
                .addQueryParameter("limit", "20")
                .build()
                .toString()
            val body = ampGet(url, bearer, null) ?: error("Apple Music search failed.")
            val results = json.parseToJsonElement(body).jsonObject["results"]?.jsonObject ?: return@runCatching emptyList()

            buildList {
                val songs = results["songs"]?.jsonObject?.get("data")?.jsonArray.orEmpty()
                    .mapNotNull { parseSong(it as? JsonObject) }
                songs.forEachIndexed { idx, song ->
                    add(if (idx == 0 && filter == SearchFilter.ALL) SearchResult.TopTrack(song) else SearchResult.Track(song))
                }
                val artists = results["artists"]?.jsonObject?.get("data")?.jsonArray.orEmpty()
                    .mapNotNull { parseBrowseItem(it as? JsonObject, BrowseType.ARTIST, isLibrary = false) }
                artists.forEach { add(SearchResult.Browse(it)) }

                val albums = results["albums"]?.jsonObject?.get("data")?.jsonArray.orEmpty()
                    .mapNotNull { parseBrowseItem(it as? JsonObject, BrowseType.ALBUM, isLibrary = false) }
                albums.forEach { add(SearchResult.Browse(it)) }

                val playlists = results["playlists"]?.jsonObject?.get("data")?.jsonArray.orEmpty()
                    .mapNotNull { parseBrowseItem(it as? JsonObject, BrowseType.PLAYLIST, isLibrary = false) }
                playlists.forEach { add(SearchResult.Browse(it)) }
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** Loads the signed-in user's Apple Music Library: Favorites, Library Songs, Playlists, Albums, Artists. */
    suspend fun loadLibrary(): Result<LibraryPage> = withContext(Dispatchers.IO) {
        runCatching {
            val userToken = TvSettings.appleMusicUserToken.value.trim()
            if (userToken.isBlank()) {
                return@runCatching LibraryPage(emptyList(), emptyList(), emptyList())
            }
            val bearer = developerToken() ?: error("Unable to connect to Apple Music.")

            val playlistsShelf = runCatching { fetchUserPlaylistsShelf(bearer, userToken) }.getOrNull()
            val albumsShelf = runCatching { fetchUserAlbumsShelf(bearer, userToken) }.getOrNull()
            val artistsShelf = runCatching { fetchUserArtistsShelf(bearer, userToken) }.getOrNull()
            val librarySongs = runCatching { fetchUserLibrarySongs(bearer, userToken) }.getOrDefault(emptyList())
            val favorites = runCatching { fetchUserFavoriteSongs(bearer, userToken, playlistsShelf) }.getOrDefault(emptyList())

            val shelves = listOfNotNull(playlistsShelf, albumsShelf, artistsShelf).filter { it.items.isNotEmpty() }
            LibraryPage(
                likedSongs = favorites.ifEmpty { librarySongs.take(50) },
                librarySongs = librarySongs,
                shelves = shelves,
            )
        }
    }

    /** Loads recently played songs from the user's Apple Music account. */
    suspend fun loadRecentlyPlayed(): Result<List<Song>> = withContext(Dispatchers.IO) {
        runCatching {
            val userToken = TvSettings.appleMusicUserToken.value.trim()
            if (userToken.isBlank()) return@runCatching emptyList()
            val bearer = developerToken() ?: return@runCatching emptyList()
            val url = "$AMP_API/me/recent/played/tracks?limit=30"
            val body = ampGet(url, bearer, userToken) ?: return@runCatching emptyList()
            val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: return@runCatching emptyList()
            data.mapNotNull { parseSong(it as? JsonObject) }
        }
    }

    /** Loads an Apple Music album, playlist, library playlist, or artist detail page. */
    suspend fun loadDetail(
        browseId: String,
        fallbackTitle: String,
        fallbackSubtitle: String,
        fallbackThumbnail: String?,
        type: BrowseType,
    ): Result<DetailPage> = withContext(Dispatchers.IO) {
        runCatching {
            val bearer = developerToken() ?: error("Unable to connect to Apple Music.")
            val sf = storefront()
            val userToken = TvSettings.appleMusicUserToken.value.trim().takeIf { it.isNotBlank() }

            when {
                browseId.startsWith("am:lib_playlist:") -> {
                    val id = browseId.removePrefix("am:lib_playlist:")
                    val ut = userToken ?: error("Sign in to Apple Music to open your library playlist.")
                    val metaBody = ampGet("$AMP_API/me/library/playlists/$id", bearer, ut)
                    val metaObj = metaBody?.let {
                        json.parseToJsonElement(it).jsonObject["data"]?.jsonArray?.firstOrNull() as? JsonObject
                    }
                    val attrs = metaObj?.get("attributes")?.jsonObject
                    val title = attrs?.get("name")?.jsonPrimitive?.contentOrNull ?: fallbackTitle
                    val desc = attrs?.get("description")?.jsonObject?.get("standard")?.jsonPrimitive?.contentOrNull
                        ?: fallbackSubtitle
                    val art = extractArtworkUrl(attrs?.get("artwork")?.jsonObject) ?: fallbackThumbnail

                    val tracksBody = ampGet("$AMP_API/me/library/playlists/$id/tracks?limit=100", bearer, ut)
                    val songs = tracksBody?.let { body ->
                        json.parseToJsonElement(body).jsonObject["data"]?.jsonArray.orEmpty()
                            .mapNotNull { parseSong(it as? JsonObject) }
                    }.orEmpty()

                    DetailPage(
                        browseId = browseId,
                        title = title,
                        subtitle = desc,
                        thumbnailUrl = art,
                        songs = UiState.Success(songs),
                        type = BrowseType.PLAYLIST,
                    )
                }

                browseId.startsWith("am:playlist:") -> {
                    val id = browseId.removePrefix("am:playlist:")
                    val body = ampGet("$AMP_API/catalog/$sf/playlists/$id?include=tracks", bearer, userToken)
                        ?: error("Could not load Apple Music playlist.")
                    val obj = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray?.firstOrNull() as? JsonObject
                    val attrs = obj?.get("attributes")?.jsonObject
                    val title = attrs?.get("name")?.jsonPrimitive?.contentOrNull ?: fallbackTitle
                    val subtitle = attrs?.get("curatorName")?.jsonPrimitive?.contentOrNull ?: fallbackSubtitle
                    val art = extractArtworkUrl(attrs?.get("artwork")?.jsonObject) ?: fallbackThumbnail
                    val tracks = obj?.get("relationships")?.jsonObject
                        ?.get("tracks")?.jsonObject
                        ?.get("data")?.jsonArray.orEmpty()
                        .mapNotNull { parseSong(it as? JsonObject) }

                    DetailPage(
                        browseId = browseId,
                        title = title,
                        subtitle = subtitle,
                        thumbnailUrl = art,
                        songs = UiState.Success(tracks),
                        type = BrowseType.PLAYLIST,
                    )
                }

                browseId.startsWith("am:album:") || browseId.startsWith("am:lib_album:") -> {
                    val isLib = browseId.startsWith("am:lib_album:")
                    val id = browseId.removePrefix(if (isLib) "am:lib_album:" else "am:album:")
                    val url = if (isLib) {
                        "$AMP_API/me/library/albums/$id?include=tracks"
                    } else {
                        "$AMP_API/catalog/$sf/albums/$id?include=tracks"
                    }
                    val body = ampGet(url, bearer, if (isLib) userToken else null)
                        ?: error("Could not load Apple Music album.")
                    val obj = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray?.firstOrNull() as? JsonObject
                    val attrs = obj?.get("attributes")?.jsonObject
                    val title = attrs?.get("name")?.jsonPrimitive?.contentOrNull ?: fallbackTitle
                    val artist = attrs?.get("artistName")?.jsonPrimitive?.contentOrNull ?: fallbackSubtitle
                    val art = extractArtworkUrl(attrs?.get("artwork")?.jsonObject) ?: fallbackThumbnail
                    val tracks = obj?.get("relationships")?.jsonObject
                        ?.get("tracks")?.jsonObject
                        ?.get("data")?.jsonArray.orEmpty()
                        .mapNotNull { parseSong(it as? JsonObject, fallbackArtwork = art, fallbackAlbum = title) }

                    DetailPage(
                        browseId = browseId,
                        title = title,
                        subtitle = artist,
                        thumbnailUrl = art,
                        songs = UiState.Success(tracks),
                        type = BrowseType.ALBUM,
                    )
                }

                browseId.startsWith("am:artist:") || browseId.startsWith("am:lib_artist:") -> {
                    val isLib = browseId.startsWith("am:lib_artist:")
                    val id = browseId.removePrefix(if (isLib) "am:lib_artist:" else "am:artist:")
                    val url = if (isLib) {
                        "$AMP_API/me/library/artists/$id?include=albums"
                    } else {
                        "$AMP_API/catalog/$sf/artists/$id?views=top-songs,featured-albums&include=albums"
                    }
                    val body = ampGet(url, bearer, if (isLib) userToken else null)
                        ?: error("Could not load Apple Music artist.")
                    val obj = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray?.firstOrNull() as? JsonObject
                    val attrs = obj?.get("attributes")?.jsonObject
                    val title = attrs?.get("name")?.jsonPrimitive?.contentOrNull ?: fallbackTitle
                    val art = extractArtworkUrl(attrs?.get("artwork")?.jsonObject) ?: fallbackThumbnail
                    val topSongs = obj?.get("views")?.jsonObject
                        ?.get("top-songs")?.jsonObject
                        ?.get("data")?.jsonArray.orEmpty()
                        .mapNotNull { parseSong(it as? JsonObject) }
                    val albums = obj?.get("relationships")?.jsonObject
                        ?.get("albums")?.jsonObject
                        ?.get("data")?.jsonArray.orEmpty()
                        .mapNotNull { parseShelfItem(it as? JsonObject, BrowseType.ALBUM, isLibrary = isLib) }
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

                else -> error("Unsupported Apple Music item: $browseId")
            }
        }
    }

    /**
     * Resolves an Apple Music song (or list of songs) to playable stream IDs while
     * preserving Apple Music title, artist, album, and high-res artwork.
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
                        if (!isAppleSong(song)) return@async song
                        gate.withPermit { resolveSingleSong(song) }
                    }
                }.awaitAll()
            }.filterNotNull()

            resolved to 0
        }

    suspend fun resolveSingleSong(song: Song): Song? = withContext(Dispatchers.IO) {
        if (!isAppleSong(song)) return@withContext song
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

    private suspend fun fetchUserPlaylistsShelf(bearer: String, userToken: String): HomeShelf? {
        val body = ampGet("$AMP_API/me/library/playlists?limit=50", bearer, userToken) ?: return null
        val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: return null
        val items = data.mapNotNull { parseShelfItem(it as? JsonObject, BrowseType.PLAYLIST, isLibrary = true) }
        return if (items.isNotEmpty()) HomeShelf(title = "Your Apple Music Playlists", items = items) else null
    }

    private suspend fun fetchUserAlbumsShelf(bearer: String, userToken: String): HomeShelf? {
        val body = ampGet("$AMP_API/me/library/albums?limit=50", bearer, userToken) ?: return null
        val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: return null
        val items = data.mapNotNull { parseShelfItem(it as? JsonObject, BrowseType.ALBUM, isLibrary = true) }
        return if (items.isNotEmpty()) HomeShelf(title = "Albums", items = items) else null
    }

    private suspend fun fetchUserArtistsShelf(bearer: String, userToken: String): HomeShelf? {
        val body = ampGet("$AMP_API/me/library/artists?limit=50", bearer, userToken) ?: return null
        val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: return null
        val items = data.mapNotNull { parseShelfItem(it as? JsonObject, BrowseType.ARTIST, isLibrary = true) }
        return if (items.isNotEmpty()) HomeShelf(title = "Artists", items = items) else null
    }

    private suspend fun fetchUserLibrarySongs(bearer: String, userToken: String): List<Song> {
        val body = ampGet("$AMP_API/me/library/songs?limit=100", bearer, userToken) ?: return emptyList()
        val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: return emptyList()
        return data.mapNotNull { parseSong(it as? JsonObject) }
    }

    private suspend fun fetchUserFavoriteSongs(bearer: String, userToken: String, playlistsShelf: HomeShelf?): List<Song> {
        val favPlaylist = playlistsShelf?.items?.firstOrNull {
            it.title.equals("Favourite Songs", ignoreCase = true) ||
                it.title.equals("Favorite Songs", ignoreCase = true)
        } ?: return emptyList()
        val id = favPlaylist.browseId?.removePrefix("am:lib_playlist:") ?: return emptyList()
        val body = ampGet("$AMP_API/me/library/playlists/$id/tracks?limit=100", bearer, userToken) ?: return emptyList()
        val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: return emptyList()
        return data.mapNotNull { parseSong(it as? JsonObject) }
    }

    private suspend fun fetchRecentlyPlayedShelf(bearer: String, userToken: String): HomeShelf? {
        val body = ampGet("$AMP_API/me/recent/played/tracks?limit=20", bearer, userToken) ?: return null
        val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: return null
        val items = data.mapNotNull { el ->
            val song = parseSong(el as? JsonObject) ?: return@mapNotNull null
            ShelfItem(
                title = song.title,
                subtitle = song.artist,
                thumbnailUrl = song.thumbnailUrl,
                videoId = song.videoId,
                browseId = null,
            )
        }
        return if (items.isNotEmpty()) HomeShelf(title = "Recently Played", items = items) else null
    }

    private suspend fun fetchRecommendationsShelves(bearer: String, userToken: String): List<HomeShelf> {
        val body = ampGet("$AMP_API/me/recommendations?limit=8", bearer, userToken) ?: return emptyList()
        val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: return emptyList()
        return data.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val title = obj["attributes"]?.jsonObject?.get("title")?.jsonObject?.get("stringForDisplay")?.jsonPrimitive?.contentOrNull
                ?: return@mapNotNull null
            val contents = obj["relationships"]?.jsonObject?.get("contents")?.jsonObject?.get("data")?.jsonArray
                ?: return@mapNotNull null
            val items = contents.mapNotNull { itemEl ->
                val itemObj = itemEl as? JsonObject ?: return@mapNotNull null
                val rawType = itemObj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                when {
                    rawType.contains("playlist") -> parseShelfItem(itemObj, BrowseType.PLAYLIST, rawType.startsWith("library"))
                    rawType.contains("album") -> parseShelfItem(itemObj, BrowseType.ALBUM, rawType.startsWith("library"))
                    rawType.contains("artist") -> parseShelfItem(itemObj, BrowseType.ARTIST, rawType.startsWith("library"))
                    else -> null
                }
            }
            if (items.isNotEmpty()) HomeShelf(title = title, items = items) else null
        }
    }

    private fun parseChartGroup(arr: JsonArray?, defaultTitle: String, browseType: BrowseType?): HomeShelf? {
        val first = arr?.firstOrNull() as? JsonObject ?: return null
        val title = first["name"]?.jsonPrimitive?.contentOrNull ?: defaultTitle
        val data = first["data"]?.jsonArray ?: return null
        val items = data.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            if (browseType == null) {
                val song = parseSong(obj) ?: return@mapNotNull null
                ShelfItem(
                    title = song.title,
                    subtitle = song.artist,
                    thumbnailUrl = song.thumbnailUrl,
                    videoId = song.videoId,
                    browseId = null,
                )
            } else {
                parseShelfItem(obj, browseType, isLibrary = false)
            }
        }
        return if (items.isNotEmpty()) HomeShelf(title = title, items = items) else null
    }

    private fun parseSong(
        obj: JsonObject?,
        fallbackArtwork: String? = null,
        fallbackAlbum: String? = null,
    ): Song? {
        if (obj == null) return null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val attrs = obj["attributes"]?.jsonObject ?: return null
        val title = attrs["name"]?.jsonPrimitive?.contentOrNull ?: return null
        val artist = attrs["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val art = extractArtworkUrl(attrs["artwork"]?.jsonObject) ?: fallbackArtwork
        val durMs = attrs["durationInMillis"]?.jsonPrimitive?.longOrNull
        val durationText = durMs?.let { formatDuration(it) }
        return Song(
            videoId = "am:song:$id",
            title = title,
            artist = artist,
            thumbnailUrl = art,
            durationText = durationText,
        )
    }

    private fun parseShelfItem(obj: JsonObject?, type: BrowseType, isLibrary: Boolean): ShelfItem? {
        val b = parseBrowseItem(obj, type, isLibrary) ?: return null
        return ShelfItem(
            title = b.title,
            subtitle = b.subtitle,
            thumbnailUrl = b.thumbnailUrl,
            videoId = null,
            browseId = b.browseId,
        )
    }

    private fun parseBrowseItem(obj: JsonObject?, type: BrowseType, isLibrary: Boolean): BrowseItem? {
        if (obj == null) return null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val attrs = obj["attributes"]?.jsonObject ?: return null
        val title = attrs["name"]?.jsonPrimitive?.contentOrNull ?: return null
        val subtitle = attrs["artistName"]?.jsonPrimitive?.contentOrNull
            ?: attrs["curatorName"]?.jsonPrimitive?.contentOrNull
            ?: ""
        val art = extractArtworkUrl(attrs["artwork"]?.jsonObject)
        val prefix = when (type) {
            BrowseType.ALBUM -> if (isLibrary) "am:lib_album:" else "am:album:"
            BrowseType.PLAYLIST -> if (isLibrary) "am:lib_playlist:" else "am:playlist:"
            BrowseType.ARTIST -> if (isLibrary) "am:lib_artist:" else "am:artist:"
            BrowseType.OTHER -> "am:other:"
        }
        return BrowseItem(
            browseId = "$prefix$id",
            title = title,
            subtitle = subtitle,
            thumbnailUrl = art,
            type = type,
        )
    }

    private fun extractArtworkUrl(artwork: JsonObject?, size: Int = 600): String? {
        val raw = artwork?.get("url")?.jsonPrimitive?.contentOrNull ?: return null
        return raw.replace("{w}", size.toString()).replace("{h}", size.toString())
    }

    private fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60
        val s = totalSec % 60
        return "%d:%02d".format(Locale.US, m, s)
    }

    private suspend fun executeCancellable(request: Request): String? =
        suspendCancellableCoroutine { cont ->
            val call = Http.transportClient.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isCancelled) return
                    cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (cont.isCancelled) return
                        if (!resp.isSuccessful) {
                            Log.w(TAG, "AMP HTTP ${resp.code} for ${request.url}")
                            cont.resume(null)
                        } else {
                            cont.resume(resp.body?.string())
                        }
                    }
                }
            })
        }

    private suspend fun ampGet(url: String, bearer: String, userToken: String?): String? {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $bearer")
            .header("Origin", "https://music.apple.com")
            .header("Cache-Control", "no-cache, no-store")
            .header("Pragma", "no-cache")
            .header("Referer", "https://music.apple.com/")
            .header("User-Agent", USER_AGENT)
        if (!userToken.isNullOrBlank()) {
            reqBuilder.header("Media-User-Token", userToken)
        }
        return try {
            executeCancellable(reqBuilder.build())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "AMP request failed: ${t.message}")
            null
        }
    }

    @Synchronized
    private fun developerToken(): String? {
        val now = System.currentTimeMillis()
        val existing = cachedDevToken
        if (existing != null && (now - devTokenFetchedAtMs) < DEV_TOKEN_TTL_MS) {
            return existing
        }
        val html = runCatching {
            val req = Request.Builder().url(WEB_PLAYER).header("User-Agent", USER_AGENT).build()
            Http.transportClient.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
        }.getOrNull() ?: return existing

        val jsMatch = Regex("src=\"(/assets/index[^\"]+\\.js)\"").find(html) ?: return existing
        val jsUrl = "https://music.apple.com${jsMatch.groupValues[1]}"
        val js = runCatching {
            val req = Request.Builder().url(jsUrl).header("User-Agent", USER_AGENT).build()
            Http.transportClient.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
        }.getOrNull() ?: return existing

        val jwt = Regex("""eyJhbGciOiJFUzI1NiIsInR5cCI6IkpXVCIsImtpZCI6[^"']+""").find(js)?.value ?: return existing
        cachedDevToken = jwt
        devTokenFetchedAtMs = now
        return jwt
    }
}
