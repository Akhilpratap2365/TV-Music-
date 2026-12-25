package com.music.bitchord.data.jellyfin

import com.music.bitchord.data.Http
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.sources.cleartextPermitted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Thin REST client for Jellyfin's public, auth, and Audio library endpoints.
 *
 * Uses [Http.client] for normal library requests and a short-timeout clone of
 * [Http.transportClient] for explicit sign-in / test / logout calls so credentials
 * are never accidentally mixed across servers during editor tests.
 */
object JellyfinClient {

    private const val PAGE_SIZE = 500
    private const val MAX_ITEMS = 25_000
    private const val MAX_SMALL_BODY_BYTES = 1 * 1024 * 1024
    private const val MAX_PAGE_BODY_BYTES = 16 * 1024 * 1024
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun readBoundedBody(body: ResponseBody?, maxBytes: Int): String {
        if (body == null) return ""
        val contentLength = body.contentLength()
        if (contentLength > maxBytes) {
            throw IOException("Jellyfin response too large ($contentLength bytes)")
        }
        val source = body.source()
        if (source.request(maxBytes.toLong() + 1L)) {
            throw IOException("Jellyfin response exceeded $maxBytes byte limit")
        }
        return source.readUtf8()
    }

    internal val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val authClient by lazy {
        Http.transportClient.newBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .addNetworkInterceptor(Http.jellyfinRedirectGuard)
            .build()
    }

    data class AuthSession(
        val accessToken: String,
        val userId: String,
        val userName: String,
        val serverName: String?,
    )

    class SessionExpiredException(message: String) : IOException(message)

    suspend fun ping(baseUrl: String): Result<String?> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = validateBaseUrl(baseUrl)
            val request = Request.Builder()
                .url("$normalized/System/Info/Public")
                .get()
                .build()
            authClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Server returned HTTP ${response.code}")
                }
                val body = readBoundedBody(response.body, MAX_SMALL_BODY_BYTES)
                val info = runCatching { json.decodeFromString<PublicSystemInfo>(body) }.getOrNull()
                info?.serverName?.takeIf { it.isNotBlank() }
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun authenticateByName(
        baseUrl: String,
        username: String,
        password: String,
        deviceId: String,
    ): Result<AuthSession> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = validateBaseUrl(baseUrl)
            val cleanUser = username.trim()
            require(cleanUser.isNotEmpty()) { "Username is required" }

            val serverName = runCatching {
                val pingReq = Request.Builder()
                    .url("$normalized/System/Info/Public")
                    .get()
                    .build()
                authClient.newCall(pingReq).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    json.decodeFromString<PublicSystemInfo>(readBoundedBody(resp.body, MAX_SMALL_BODY_BYTES))
                        .serverName?.takeIf { it.isNotBlank() }
                }
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()

            val payload = json.encodeToString(
                AuthRequest.serializer(),
                AuthRequest(username = cleanUser, pw = password),
            )
            val request = Request.Builder()
                .url("$normalized/Users/AuthenticateByName")
                .header("Authorization", JellyfinConfig.authorizationHeader(deviceId))
                .post(payload.toRequestBody(jsonMediaType))
                .build()

            authClient.newCall(request).execute().use { response ->
                when (response.code) {
                    401 -> throw IOException("Invalid username or password")
                    403 -> throw IOException("Access denied by Jellyfin server")
                }
                if (!response.isSuccessful) {
                    throw IOException("Sign-in failed (HTTP ${response.code})")
                }
                val body = readBoundedBody(response.body, MAX_SMALL_BODY_BYTES)
                val parsed = json.decodeFromString<AuthResponse>(body)
                val token = parsed.accessToken?.takeIf { it.isNotBlank() }
                    ?: throw IOException("Jellyfin did not return an access token")
                val userId = parsed.user?.id?.takeIf { it.isNotBlank() }
                    ?: throw IOException("Jellyfin did not return a user ID")
                AuthSession(
                    accessToken = token,
                    userId = userId,
                    userName = parsed.user.name?.takeIf { it.isNotBlank() } ?: cleanUser,
                    serverName = serverName,
                )
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    /**
     * Best-effort logout so disconnected sessions don't linger on the server.
     * Never throws or blocks clearing local credentials when offline.
     */
    suspend fun logout(baseUrl: String, token: String, deviceId: String) = withContext(Dispatchers.IO) {
        if (!JellyfinConfig.hasValidServerUrl(baseUrl) || token.isBlank()) return@withContext
        val normalized = JellyfinConfig.normalizeUrl(baseUrl)
        if (JellyfinConfig.cleartextRefusal(normalized, cleartextPermitted(normalized)) != null) {
            return@withContext
        }
        val shortClient = authClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .build()
        runCatching {
            val request = Request.Builder()
                .url("$normalized/Sessions/Logout")
                .header("X-Emby-Token", token)
                .header("Authorization", JellyfinConfig.authorizationHeader(deviceId, token))
                .post("".toRequestBody(null))
                .build()
            shortClient.newCall(request).execute().close()
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun checkConnection(
        baseUrl: String,
        userId: String,
        token: String,
        deviceId: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = validateBaseUrl(baseUrl)
            require(userId.isNotBlank()) { "Jellyfin user ID is missing" }
            require(token.isNotBlank()) { "Session expired — sign in again in Sources" }
            val encodedUserId = encodePathSegment(userId)
            val url = "$normalized/Users/$encodedUserId/Items?IncludeItemTypes=Audio&Recursive=true&Limit=1"
            val request = Request.Builder()
                .url(url)
                .header("X-Emby-Token", token)
                .header("Authorization", JellyfinConfig.authorizationHeader(deviceId, token))
                .get()
                .build()
            Http.client.newCall(request).execute().use { response ->
                when (response.code) {
                    401 -> throw SessionExpiredException("Session expired — sign in again in Sources")
                    403 -> throw IOException("Access denied by Jellyfin server")
                }
                if (!response.isSuccessful) {
                    throw IOException("Failed to reach Jellyfin (HTTP ${response.code})")
                }
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun listAudioSongs(
        baseUrl: String,
        userId: String,
        token: String,
        deviceId: String,
    ): Result<List<Song>> = withContext(Dispatchers.IO) {
        try {
            val normalized = validateBaseUrl(baseUrl)
            require(userId.isNotBlank()) { "Jellyfin user ID is missing" }
            require(token.isNotBlank()) { "Session expired — sign in again in Sources" }

            val encodedUserId = encodePathSegment(userId)
            val collected = ArrayList<Song>()
            var startIndex = 0
            while (collected.size < MAX_ITEMS && startIndex < MAX_ITEMS) {
                coroutineContext.ensureActive()
                val url = buildString {
                    append("$normalized/Users/$encodedUserId/Items")
                    append("?IncludeItemTypes=Audio")
                    append("&Recursive=true")
                    append("&SortBy=AlbumArtist,Album,ParentIndexNumber,IndexNumber,SortName")
                    append("&SortOrder=Ascending")
                    append("&Fields=MediaSources,Genres,AlbumArtist,Artists,RunTimeTicks,ProductionYear")
                    append("&StartIndex=$startIndex")
                    append("&Limit=$PAGE_SIZE")
                }
                val request = Request.Builder()
                    .url(url)
                    .header("X-Emby-Token", token)
                    .header("Authorization", JellyfinConfig.authorizationHeader(deviceId, token))
                    .get()
                    .build()

                val page = Http.client.newCall(request).execute().use { response ->
                    when (response.code) {
                        401 -> throw SessionExpiredException("Session expired — sign in again in Sources")
                        403 -> throw IOException("Access denied by Jellyfin server")
                    }
                    if (!response.isSuccessful) {
                        throw IOException("Failed to load Jellyfin library (HTTP ${response.code})")
                    }
                    val body = readBoundedBody(response.body, MAX_PAGE_BODY_BYTES)
                    json.decodeFromString<ItemsResponse>(body)
                }

                val items = page.items.orEmpty()
                if (items.isEmpty()) break
                for (item in items) {
                    if (collected.size >= MAX_ITEMS) break
                    val song = mapItemToSong(normalized, item) ?: continue
                    collected.add(song)
                }
                startIndex += items.size
                val total = page.totalRecordCount ?: 0
                if (items.size < PAGE_SIZE || (total > 0 && startIndex >= total)) {
                    break
                }
            }
            Result.success(collected)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    internal fun mapItemToSong(baseUrl: String, item: AudioItem): Song? {
        val id = item.id?.takeIf { it.isNotBlank() } ?: return null
        val source = item.mediaSources?.firstOrNull()
        val audioStream = source?.mediaStreams?.firstOrNull {
            it.type.equals("Audio", ignoreCase = true)
        }
        val artist = item.artists
            ?.mapNotNull { it.takeIf(String::isNotBlank) }
            ?.takeIf { it.isNotEmpty() }
            ?.joinToString(", ")
            ?: item.albumArtist?.takeIf { it.isNotBlank() }
            ?: ""
        val genre = item.genres
            ?.mapNotNull { it.takeIf(String::isNotBlank) }
            ?.takeIf { it.isNotEmpty() }
            ?.joinToString(", ")
        return JellyfinConfig.songFromFields(
            baseUrl = baseUrl,
            itemId = id,
            title = item.name.orEmpty(),
            artist = artist,
            albumName = item.album,
            albumArtist = item.albumArtist,
            runTimeTicks = item.runTimeTicks,
            primaryImageTag = item.imageTags?.primary,
            albumId = item.albumId,
            albumPrimaryImageTag = item.albumPrimaryImageTag,
            container = source?.container ?: item.container,
            genre = genre,
            year = item.productionYear,
            sampleRateHz = audioStream?.sampleRate,
            bitDepth = audioStream?.bitDepth,
            channels = audioStream?.channels,
            sizeBytes = source?.size,
            discNumber = item.parentIndexNumber,
            trackNumber = item.indexNumber,
        )
    }

    private fun encodePathSegment(raw: String): String =
        java.net.URLEncoder.encode(raw.trim(), "UTF-8").replace("+", "%20")

    private fun validateBaseUrl(raw: String): String {
        require(JellyfinConfig.hasValidServerUrl(raw)) { "Enter a valid Jellyfin server URL" }
        val normalized = JellyfinConfig.normalizeUrl(raw)
        JellyfinConfig.cleartextRefusal(normalized, cleartextPermitted(normalized))?.let {
            throw IOException(it)
        }
        return normalized
    }

    @Serializable
    internal data class PublicSystemInfo(
        @SerialName("ServerName") val serverName: String? = null,
    )

    @Serializable
    internal data class AuthRequest(
        @SerialName("Username") val username: String,
        @SerialName("Pw") val pw: String,
    )

    @Serializable
    internal data class AuthResponse(
        @SerialName("AccessToken") val accessToken: String? = null,
        @SerialName("User") val user: AuthUser? = null,
    )

    @Serializable
    internal data class AuthUser(
        @SerialName("Id") val id: String? = null,
        @SerialName("Name") val name: String? = null,
    )

    @Serializable
    internal data class ItemsResponse(
        @SerialName("Items") val items: List<AudioItem>? = null,
        @SerialName("TotalRecordCount") val totalRecordCount: Int? = null,
    )

    @Serializable
    internal data class AudioItem(
        @SerialName("Id") val id: String? = null,
        @SerialName("Name") val name: String? = null,
        @SerialName("Artists") val artists: List<String>? = null,
        @SerialName("AlbumArtist") val albumArtist: String? = null,
        @SerialName("Album") val album: String? = null,
        @SerialName("AlbumId") val albumId: String? = null,
        @SerialName("AlbumPrimaryImageTag") val albumPrimaryImageTag: String? = null,
        @SerialName("ImageTags") val imageTags: ImageTags? = null,
        @SerialName("RunTimeTicks") val runTimeTicks: Long? = null,
        @SerialName("ProductionYear") val productionYear: Int? = null,
        @SerialName("Genres") val genres: List<String>? = null,
        @SerialName("Container") val container: String? = null,
        @SerialName("ParentIndexNumber") val parentIndexNumber: Int? = null,
        @SerialName("IndexNumber") val indexNumber: Int? = null,
        @SerialName("MediaSources") val mediaSources: List<MediaSource>? = null,
    )

    @Serializable
    internal data class ImageTags(
        @SerialName("Primary") val primary: String? = null,
    )

    @Serializable
    internal data class MediaSource(
        @SerialName("Container") val container: String? = null,
        @SerialName("Size") val size: Long? = null,
        @SerialName("MediaStreams") val mediaStreams: List<MediaStream>? = null,
    )

    @Serializable
    internal data class MediaStream(
        @SerialName("Type") val type: String? = null,
        @SerialName("SampleRate") val sampleRate: Int? = null,
        @SerialName("BitDepth") val bitDepth: Int? = null,
        @SerialName("Channels") val channels: Int? = null,
    )
}
