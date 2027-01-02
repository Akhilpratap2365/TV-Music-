package com.music.bitchord.data.apple

import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.Http
import com.music.bitchord.data.YtMusicRepository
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
import android.util.Base64
import java.io.IOException
import java.net.URLDecoder
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Full Apple Music Catalog & User Library client for TV Music+.
 *
 * Uses Apple Music's anonymous web developer bearer token for catalog browsing,
 * charts, genres, and search, plus the user's `Media-User-Token` (when signed in)
 * to load personal Apple Music playlists, favorite/library songs, albums, artists,
 * recommendations, and recently played history (merged live with local TV plays).
 */
object AppleMusicAppRepository {

    private const val TAG = "AppleMusicAppRepo"
    private const val AMP_API = "https://amp-api.music.apple.com/v1"
    private const val MAX_LOCAL_RECENTS = 30
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Volatile
    private var cachedDevToken: String? = null

    @Volatile
    private var devTokenExpiresAtMs: Long = 0L

    @Volatile
    private var detectedStorefrontToken: String? = null

    @Volatile
    private var detectedStorefrontCode: String? = null

    private val tokenLock = Any()
    private val devTokenMutex = Mutex()
    private val rejectedDevTokens = HashSet<String>()
    private const val DEV_TOKEN_FALLBACK_TTL_MS = 6 * 60 * 60 * 1000L

    // Bounded LRU cache (max 400 entries) so 2 GB RAM TVs stay lean.
    private val resolvedVideoIdCache = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 400
    }

    private val _syncEpoch = MutableStateFlow(0L)
    val syncEpoch: StateFlow<Long> = _syncEpoch.asStateFlow()

    private val _localRecentlyPlayed = MutableStateFlow<List<Song>>(emptyList())
    val localRecentlyPlayed: StateFlow<List<Song>> = _localRecentlyPlayed.asStateFlow()

    @Volatile
    private var localRecentsLoaded = false

    private fun ensureLocalRecentsLoaded(): List<Song> {
        if (!localRecentsLoaded) {
            synchronized(this) {
                if (!localRecentsLoaded) {
                    _localRecentlyPlayed.value = decodePersistedRecents(AppSettings.appleRecentJson.value)
                    localRecentsLoaded = true
                }
            }
        }
        return _localRecentlyPlayed.value
    }

    /** Records a track played in Apple Music mode immediately so Home and Library Recently Played update live. */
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
            AppSettings.setAppleRecentJson(encodePersistedRecents(updated))
        }
    }

    /** Merges local TV Apple Music playback history ahead of remote Apple Music recently-played tracks. */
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

    /** Triggers an automatic fresh pull of Apple Music playlists, favorites, and home shelves. */
    fun requestSync() {
        _syncEpoch.value = System.currentTimeMillis()
    }

    val isSignedIn: Boolean
        get() = normalizedUserToken() != null

    /**
     * Sanitizes a pasted or cookie-captured Apple Music Media-User-Token:
     * strips optional `media-user-token=` prefix, trailing cookie attributes,
     * surrounding quotes/whitespace, and URL-decodes `%2B`/`%2F`/`%3D` if encoded.
     */
    private fun normalizedUserToken(): String? {
        var raw = AppSettings.appleMusicUserToken.value.trim()
        if (raw.isBlank()) return null
        if (raw.startsWith("media-user-token=", ignoreCase = true)) {
            raw = raw.substringAfter("=").trim()
        }
        if (';' in raw) {
            raw = raw.substringBefore(';').trim()
        }
        raw = raw.trim('"', '\'', ' ', '\n', '\r', '\t')
        if (raw.contains("%2B", ignoreCase = true) ||
            raw.contains("%2F", ignoreCase = true) ||
            raw.contains("%3D", ignoreCase = true)
        ) {
            raw = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
        }
        raw = raw.filter { it in '\u0021'..'\u007e' }
        return raw.takeIf { it.isNotBlank() }
    }

    fun storefront(): String {
        val detected = detectedStorefrontCode?.takeIf { it.length == 2 }
        if (detected != null) return detected
        val saved = AppSettings.appleMusicStorefront.value.trim().lowercase(Locale.ROOT)
        if (saved.length == 2) return saved
        return Locale.getDefault().country.takeIf { it.length == 2 }?.lowercase(Locale.ROOT) ?: "in"
    }

    private suspend fun resolveUserStorefront(bearer: String, userToken: String): String {
        if (detectedStorefrontToken == userToken && !detectedStorefrontCode.isNullOrBlank()) {
            return detectedStorefrontCode!!
        }
        val body = ampGet("$AMP_API/me/storefront", bearer, userToken, allowRetryOn401 = false)
        val sf = body?.let {
            runCatching {
                json.parseToJsonElement(it).jsonObject["data"]?.jsonArray
                    ?.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
                    ?.trim()?.lowercase(Locale.ROOT)
            }.getOrNull()
        }?.takeIf { it.length == 2 }
        if (sf != null) {
            detectedStorefrontToken = userToken
            detectedStorefrontCode = sf
            return sf
        }
        return storefront()
    }

    fun isAppleBrowseId(browseId: String): Boolean = browseId.startsWith("am:")

    fun isAppleSong(song: Song): Boolean = song.videoId.startsWith("am:song:")

    /**
     * Loads all Apple Music Home shelves in parallel:
     * Personal Playlists, Recently Played (local + remote), Favorite Songs,
     * Personalized Recommendations, Saved Albums, plus Storefront Top Playlists, Top Songs, and Top Albums.
     */
    suspend fun loadHome(): Result<List<HomeShelf>> = withContext(Dispatchers.IO) {
        runCatching {
            val bearer = withTimeoutOrNull(15_000L) { developerToken() } ?: error("Unable to connect to Apple Music.")
            val userToken = normalizedUserToken()
            val sf = if (userToken != null) resolveUserStorefront(bearer, userToken) else storefront()
            val localRecent = ensureLocalRecentsLoaded()

            coroutineScope {
                val playlistsDef = async {
                    if (userToken != null) runCatching { fetchUserPlaylistsShelf(bearer, userToken) }.getOrNull() else null
                }
                val remoteRecentDef = async {
                    if (userToken != null) runCatching { fetchRecentlyPlayedSongs(bearer, userToken, 30) }.getOrDefault(emptyList()) else emptyList()
                }
                val heavyRotationDef = async {
                    if (userToken != null) runCatching { fetchHeavyRotationShelf(bearer, userToken) }.getOrNull() else null
                }
                val recentContainersDef = async {
                    if (userToken != null) runCatching { fetchRecentlyPlayedContainersShelf(bearer, userToken) }.getOrNull() else null
                }
                val recsDef = async {
                    if (userToken != null) runCatching { fetchRecommendationsShelves(bearer, userToken) }.getOrDefault(emptyList()) else emptyList()
                }
                val albumsDef = async {
                    if (userToken != null) runCatching { fetchUserAlbumsShelf(bearer, userToken) }.getOrNull() else null
                }
                val chartsDef = async {
                    val chartsUrl = "$AMP_API/catalog/$sf/charts".toHttpUrl().newBuilder()
                        .addQueryParameter("types", "songs,albums,playlists")
                        .addQueryParameter("limit", "20")
                        .build()
                        .toString()
                    ampGet(chartsUrl, bearer, userToken)
                }

                val playlistsShelf = playlistsDef.await()
                val remoteRecent = remoteRecentDef.await()
                val heavyRotationShelf = heavyRotationDef.await()
                val recentContainersShelf = recentContainersDef.await()
                val recsShelves = recsDef.await()
                val savedAlbumsShelf = albumsDef.await()
                val chartsBody = chartsDef.await()

                val favSongs = if (userToken != null) {
                    runCatching { fetchUserFavoriteSongs(bearer, userToken, playlistsShelf) }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }

                val mergedRecent = mergeRecentlyPlayed(localRecent, remoteRecent)
                val shelves = mutableListOf<HomeShelf>()

                if (playlistsShelf != null && playlistsShelf.items.isNotEmpty()) {
                    shelves.add(playlistsShelf)
                }
                if (mergedRecent.isNotEmpty()) {
                    shelves.add(HomeShelf(title = "Recently Played", items = mergedRecent.map { it.toShelfItem() }))
                }
                if (recentContainersShelf != null && recentContainersShelf.items.isNotEmpty()) {
                    shelves.add(recentContainersShelf)
                }
                if (heavyRotationShelf != null && heavyRotationShelf.items.isNotEmpty()) {
                    shelves.add(heavyRotationShelf)
                }
                if (favSongs.isNotEmpty()) {
                    shelves.add(HomeShelf(title = "Favorite Songs", items = favSongs.take(25).map { it.toShelfItem() }))
                }
                if (recsShelves.isNotEmpty()) {
                    shelves.addAll(recsShelves)
                }
                if (savedAlbumsShelf != null && savedAlbumsShelf.items.isNotEmpty()) {
                    shelves.add(savedAlbumsShelf)
                }

                if (chartsBody != null) {
                    val root = json.parseToJsonElement(chartsBody).jsonObject
                    val results = root["results"]?.jsonObject
                    parseChartGroup(results?.get("playlists")?.jsonArray, "Top Playlists", BrowseType.PLAYLIST)?.let(shelves::add)
                    parseChartGroup(results?.get("songs")?.jsonArray, "Top Songs", null)?.let(shelves::add)
                    parseChartGroup(results?.get("albums")?.jsonArray, "Top Albums", BrowseType.ALBUM)?.let(shelves::add)
                }

                val uniqueShelves = dedupeShelves(shelves)
                if (uniqueShelves.isEmpty()) error("No Apple Music shelves available right now.")
                uniqueShelves
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    /**
     * Searches the full Apple Music catalog across songs, albums, artists, and playlists.
     * Falls back seamlessly to catalog search if Apple Music's AMP API is temporarily unavailable.
     */
    suspend fun search(query: String, filter: SearchFilter): Result<List<SearchResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@runCatching emptyList()
            val bearer = withTimeoutOrNull(12_000L) { developerToken() }
            val userToken = normalizedUserToken()
            val sf = if (!bearer.isNullOrBlank() && userToken != null) resolveUserStorefront(bearer, userToken) else storefront()
            val types = when (filter) {
                SearchFilter.SONGS -> "songs"
                SearchFilter.ALBUMS -> "albums"
                SearchFilter.ARTISTS -> "artists"
                SearchFilter.PLAYLISTS -> "playlists"
                else -> "songs,albums,artists,playlists"
            }

            val appleResults = if (!bearer.isNullOrBlank()) {
                val url = "$AMP_API/catalog/$sf/search".toHttpUrl().newBuilder()
                    .addQueryParameter("term", trimmed)
                    .addQueryParameter("types", types)
                    .addQueryParameter("limit", "20")
                    .build()
                    .toString()
                val body = withTimeoutOrNull(8_000L) { ampGet(url, bearer, userToken) }
                if (!body.isNullOrBlank()) {
                    val results = json.parseToJsonElement(body).jsonObject["results"]?.jsonObject
                    if (results != null) {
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
                    } else {
                        emptyList()
                    }
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }

            if (appleResults.isNotEmpty()) {
                return@runCatching appleResults
            }

            // Resilient fallback so Apple Music Search never dead-ends on an error screen
            YtMusicRepository.search(trimmed, filter).getOrDefault(emptyList())
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** Loads the signed-in user's Apple Music Library: Favorites, Library Songs, Playlists, Albums, Artists. */
    suspend fun loadLibrary(): Result<LibraryPage> = withContext(Dispatchers.IO) {
        runCatching {
            val userToken = normalizedUserToken()
                ?: return@runCatching LibraryPage(emptyList(), emptyList(), emptyList())
            val bearer = withTimeoutOrNull(15_000L) { developerToken() } ?: error("Unable to connect to Apple Music.")
            resolveUserStorefront(bearer, userToken)

            coroutineScope {
                val playlistsDef = async { runCatching { fetchUserPlaylistsShelf(bearer, userToken) }.getOrNull() }
                val albumsDef = async { runCatching { fetchUserAlbumsShelf(bearer, userToken) }.getOrNull() }
                val artistsDef = async { runCatching { fetchUserArtistsShelf(bearer, userToken) }.getOrNull() }
                val songsDef = async { runCatching { fetchUserLibrarySongs(bearer, userToken) }.getOrDefault(emptyList()) }

                val playlistsShelf = playlistsDef.await()
                val albumsShelf = albumsDef.await()
                val artistsShelf = artistsDef.await()
                val librarySongs = songsDef.await()
                val favorites = runCatching { fetchUserFavoriteSongs(bearer, userToken, playlistsShelf) }.getOrDefault(emptyList())

                val shelves = dedupeShelves(listOfNotNull(playlistsShelf, albumsShelf, artistsShelf))
                val uniqueLibrarySongs = librarySongs.distinctBy { it.videoId }
                val uniqueFavorites = favorites.distinctBy { it.videoId }
                LibraryPage(
                    likedSongs = uniqueFavorites.ifEmpty { uniqueLibrarySongs.take(50) },
                    librarySongs = uniqueLibrarySongs,
                    shelves = shelves,
                )
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** Loads recently played songs by merging local TV plays with the user's Apple Music account history. */
    suspend fun loadRecentlyPlayed(): Result<List<Song>> = withContext(Dispatchers.IO) {
        runCatching {
            val local = ensureLocalRecentsLoaded()
            val userToken = normalizedUserToken() ?: return@runCatching local
            val bearer = withTimeoutOrNull(12_000L) { developerToken() } ?: return@runCatching local
            val remote = runCatching { fetchRecentlyPlayedSongs(bearer, userToken, 30) }.getOrDefault(emptyList())
            mergeRecentlyPlayed(local, remote)
        }.onFailure { if (it is CancellationException) throw it }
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
            val bearer = withTimeoutOrNull(15_000L) { developerToken() } ?: error("Unable to connect to Apple Music.")
            val userToken = normalizedUserToken()
            val sf = if (userToken != null) resolveUserStorefront(bearer, userToken) else storefront()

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
                    val uniqueAlbums = dedupeShelfItems(albums)
                    val sections = if (uniqueAlbums.isNotEmpty()) listOf(HomeShelf("Albums", uniqueAlbums)) else emptyList()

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
        }.onFailure { if (it is CancellationException) throw it }
    }

    /**
     * Resolves an Apple Music song (or list of songs) to playable stream IDs while
     * preserving Apple Music title, artist, album, and high-res artwork, and records
     * the started track into local Apple Music Recently Played.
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
                        if (!isAppleSong(song)) return@async song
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
                        if (!isAppleSong(song)) return@async song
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
        if (!isAppleSong(song)) return song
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

    // ── Private helpers ────────────────────────────────────────────────────────

    private suspend fun fetchUserPlaylistsShelf(bearer: String, userToken: String): HomeShelf? {
        val body = ampGet("$AMP_API/me/library/playlists?limit=100", bearer, userToken) ?: return null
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

    private suspend fun fetchRecentlyPlayedSongs(bearer: String, userToken: String, limit: Int): List<Song> {
        val body = ampGet("$AMP_API/me/recent/played/tracks?limit=$limit", bearer, userToken) ?: return emptyList()
        val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: return emptyList()
        return data.mapNotNull { parseSong(it as? JsonObject) }
    }

    private suspend fun fetchHeavyRotationShelf(bearer: String, userToken: String): HomeShelf? {
        val body = ampGet("$AMP_API/me/history/heavy-rotation?limit=20", bearer, userToken) ?: return null
        val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: return null
        val items = data.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val rawType = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            when {
                rawType.contains("song") -> parseSong(obj)?.toShelfItem()
                rawType.contains("playlist") -> parseShelfItem(obj, BrowseType.PLAYLIST, rawType.startsWith("library"))
                rawType.contains("album") -> parseShelfItem(obj, BrowseType.ALBUM, rawType.startsWith("library"))
                rawType.contains("artist") -> parseShelfItem(obj, BrowseType.ARTIST, rawType.startsWith("library"))
                else -> null
            }
        }
        return if (items.isNotEmpty()) HomeShelf(title = "Heavy Rotation", items = items) else null
    }

    private suspend fun fetchRecentlyPlayedContainersShelf(bearer: String, userToken: String): HomeShelf? {
        val body = ampGet("$AMP_API/me/recent/played?limit=20", bearer, userToken) ?: return null
        val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: return null
        val items = data.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val rawType = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            when {
                rawType.contains("playlist") -> parseShelfItem(obj, BrowseType.PLAYLIST, rawType.startsWith("library"))
                rawType.contains("album") -> parseShelfItem(obj, BrowseType.ALBUM, rawType.startsWith("library"))
                rawType.contains("artist") -> parseShelfItem(obj, BrowseType.ARTIST, rawType.startsWith("library"))
                else -> null
            }
        }
        return if (items.isNotEmpty()) HomeShelf(title = "Recently Played Albums & Playlists", items = items) else null
    }

    private suspend fun fetchRecommendationsShelves(bearer: String, userToken: String): List<HomeShelf> {
        val body = ampGet("$AMP_API/me/recommendations?limit=20", bearer, userToken) ?: return emptyList()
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
                    rawType.contains("song") -> parseSong(itemObj)?.toShelfItem()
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
                parseSong(obj)?.toShelfItem()
            } else {
                parseShelfItem(obj, browseType, isLibrary = false)
            }
        }
        return if (items.isNotEmpty()) HomeShelf(title = title, items = items) else null
    }

    private fun Song.toShelfItem(): ShelfItem = ShelfItem(
        title = title,
        subtitle = artist,
        thumbnailUrl = thumbnailUrl,
        videoId = videoId,
        browseId = null,
    )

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

    private fun dedupeShelfItems(items: List<ShelfItem>): List<ShelfItem> {
        val seen = HashSet<String>(items.size)
        return items.filter { item ->
            val key = item.browseId ?: item.videoId ?: "${item.title}|${item.subtitle}"
            seen.add(key)
        }
    }

    private fun dedupeShelves(shelves: List<HomeShelf>): List<HomeShelf> {
        val seenTitles = HashSet<String>(shelves.size)
        return shelves.mapNotNull { shelf ->
            val cleanItems = dedupeShelfItems(shelf.items)
            if (cleanItems.isEmpty()) return@mapNotNull null
            val normTitle = shelf.title.trim().lowercase(Locale.ROOT)
            if (!seenTitles.add(normTitle)) return@mapNotNull null
            shelf.copy(items = cleanItems)
        }
    }

    private suspend fun executeCancellableWithCode(request: Request): Pair<Int, String?> =
        suspendCancellableCoroutine { cont ->
            val call = Http.transportClient.newCall(request)
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        runCatching { cont.resumeWithException(e) }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { resp ->
                            if (!cont.isActive) return
                            val body = if (resp.isSuccessful) {
                                runCatching { resp.body?.string() }.getOrNull()
                            } else {
                                Log.w(TAG, "AMP HTTP ${resp.code} for ${request.url}")
                                null
                            }
                            if (cont.isActive) {
                                runCatching { cont.resume(resp.code to body) }
                            }
                        }
                    } catch (t: Throwable) {
                        if (cont.isActive) {
                            runCatching { cont.resumeWithException(t) }
                        }
                    }
                }
            })
        }

    private suspend fun ampGet(
        url: String,
        bearer: String,
        userToken: String?,
        allowRetryOn401: Boolean = true,
    ): String? {
        return try {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $bearer")
                .header("Origin", "https://music.apple.com")
                .header("Accept", "application/json")
                .header("Accept-Language", "en-IN,en;q=0.9")
                .header("Cache-Control", "no-cache, no-store")
                .header("Pragma", "no-cache")
                .header("Referer", "https://music.apple.com/")
                .header("User-Agent", USER_AGENT)
            if (!userToken.isNullOrBlank()) {
                reqBuilder.header("Media-User-Token", userToken)
            }
            val (code, body) = executeCancellableWithCode(reqBuilder.build())
            if (code == 401 && allowRetryOn401) {
                synchronized(tokenLock) {
                    if (userToken.isNullOrBlank() || !url.contains("/me/")) {
                        rejectedDevTokens += bearer
                    }
                    if (cachedDevToken == bearer) {
                        cachedDevToken = null
                        devTokenExpiresAtMs = 0L
                    }
                }
                val freshBearer = developerToken() ?: return null
                return ampGet(url, freshBearer, userToken, allowRetryOn401 = false)
            }
            body
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "AMP request failed: ${t.message}")
            null
        }
    }

    private suspend fun fetchWebText(url: String): String? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept-Language", "en-IN,en;q=0.9")
                .build()
            withTimeoutOrNull(6_000L) {
                executeCancellableWithCode(req).second
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "Web fetch failed for $url: ${t.message}")
            null
        }
    }

    private fun isWebPlayerToken(jwt: String): Boolean = runCatching {
        val parts = jwt.split(".")
        if (parts.size != 3) return false
        val header = String(Base64.decode(parts[0], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)
        val payload = String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)
        header.contains("WebPlayKid", ignoreCase = true) || payload.contains("AMPWebPlay", ignoreCase = true)
    }.getOrDefault(false)

    private fun jwtExpiryMs(jwt: String): Long? = runCatching {
        val parts = jwt.split(".")
        if (parts.size != 3) return null
        val payload = String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)
        val expSec = json.parseToJsonElement(payload).jsonObject["exp"]?.jsonPrimitive?.longOrNull ?: return null
        expSec * 1_000L
    }.getOrNull()

    private fun extractBestJwt(text: String, now: Long): Pair<String, Long>? {
        val rejected = synchronized(tokenLock) { rejectedDevTokens.toSet() }
        val candidates = Regex("""ey[A-Za-z0-9_-]+\.ey[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""")
            .findAll(text)
            .map(MatchResult::value)
            .distinct()
            .filter { it !in rejected }
            .mapNotNull { jwt ->
                val exp = jwtExpiryMs(jwt) ?: (now + DEV_TOKEN_FALLBACK_TTL_MS)
                if (exp > now + 30_000L) jwt to exp else null
            }
            .toList()
        if (candidates.isEmpty()) return null
        return candidates.firstOrNull { isWebPlayerToken(it.first) } ?: candidates.first()
    }

    private suspend fun developerToken(): String? = devTokenMutex.withLock {
        val now = System.currentTimeMillis()
        val existing = cachedDevToken
        val isRejected = synchronized(tokenLock) { existing != null && existing in rejectedDevTokens }
        if (existing != null && now < devTokenExpiresAtMs - 60_000L && !isRejected) {
            return@withLock existing
        }
        val sf = storefront()
        val pageUrls = listOf(
            "https://music.apple.com/$sf/browse",
            "https://music.apple.com/us/browse",
            "https://beta.music.apple.com/$sf/browse",
        ).distinct()

        for (pageUrl in pageUrls) {
            val html = fetchWebText(pageUrl) ?: continue
            // 1. Check inline HTML / meta config first (zero extra network round-trip if present)
            extractBestJwt(html, now)?.let { (jwt, exp) ->
                cachedDevToken = jwt
                devTokenExpiresAtMs = exp
                return@withLock jwt
            }
            // 2. Scan index JS bundles (preferring modern non-legacy bundles first, capped to 3)
            val scripts = Regex("""(?:https://music\.apple\.com)?/assets/index(?:-legacy)?[~-][A-Za-z0-9_.-]+\.js""")
                .findAll(html)
                .map(MatchResult::value)
                .distinct()
                .sortedBy { if (it.contains("-legacy")) 1 else 0 }
                .take(3)
                .toList()
            for (rawSrc in scripts) {
                val jsUrl = if (rawSrc.startsWith("http")) rawSrc else "https://music.apple.com$rawSrc"
                val js = fetchWebText(jsUrl) ?: continue
                extractBestJwt(js, now)?.let { (jwt, exp) ->
                    cachedDevToken = jwt
                    devTokenExpiresAtMs = exp
                    return@withLock jwt
                }
            }
        }
        val stillRejected = synchronized(tokenLock) { existing != null && existing in rejectedDevTokens }
        existing?.takeIf { !stillRejected }
    }
}
