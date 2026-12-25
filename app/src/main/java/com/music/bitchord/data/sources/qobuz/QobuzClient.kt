package com.music.bitchord.data.sources.qobuz

import com.music.bitchord.auth.QobuzAuth
import com.music.bitchord.data.Http
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.sources.module.SharedCalls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale

/**
 * Direct Qobuz API client (`https://www.qobuz.com/api.json/0.2/`).
 *
 * Uses ReChord's shared [Http.client] (OkHttp + SecureDns) and [SharedCalls]
 * singleflight caching (5 min for track searches, 2 min for signed Akamai CDN
 * stream URLs; errors are never cached). All credentials and signed stream URLs
 * are omitted from [TrackLog].
 */
class QobuzClient(
    private val httpClient: OkHttpClient = Http.client,
    private val tokenProvider: () -> String? = { QobuzAuth.userAuthToken },
    private val appCredentialsProvider: () -> QobuzAppCredentials? = {
        val id = QobuzAuth.appId
        val secret = QobuzAuth.appSecret
        if (!id.isNullOrBlank() && !secret.isNullOrBlank()) QobuzAppCredentials(id, secret) else null
    },
    private val saveAppCredentials: (QobuzAppCredentials) -> Unit = { creds ->
        QobuzAuth.saveAppCredentials(creds.appId, creds.appSecret)
    },
    private val bundleExtractor: suspend (String?) -> QobuzAppCredentials = { token ->
        QobuzBundleExtractor.extract(httpClient, token)
    },
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000L },
) {
    private val json = Json {
        isLenient = true
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    private val callsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val searches = SharedCalls<List<QobuzTrack>>(
        ttlMs = SEARCH_TTL_MS,
        scope = callsScope,
        log = { TrackLog.d(TAG, "Qobuz: $it") },
    )

    private val streams = SharedCalls<QobuzFileUrlResponse?>(
        ttlMs = STREAM_TTL_MS,
        scope = callsScope,
        log = { TrackLog.d(TAG, "Qobuz: $it") },
    )

    suspend fun ensureAppCredentials(
        forceRefresh: Boolean = false,
        customAppId: String? = null,
        customAppSecret: String? = null,
        userAuthToken: String? = null,
    ): QobuzAppCredentials {
        if (!customAppId.isNullOrBlank() && !customAppSecret.isNullOrBlank()) {
            val manual = QobuzAppCredentials(customAppId.trim(), customAppSecret.trim())
            saveAppCredentials(manual)
            return manual
        }
        if (!forceRefresh) {
            appCredentialsProvider()?.let { return it }
        }
        val extracted = bundleExtractor(userAuthToken ?: tokenProvider())
        saveAppCredentials(extracted)
        return extracted
    }

    /**
     * Validates a `user_auth_token` (from WebView login or manual paste) and
     * returns the user profile + subscription entitlement.
     */
    suspend fun verifySession(
        userAuthToken: String,
        customAppId: String? = null,
        customAppSecret: String? = null,
        userId: String? = null,
    ): QobuzUser = withContext(Dispatchers.IO) {
        val cleanToken = normalizeAuthToken(userAuthToken)
            ?: throw QobuzAuthException("Invalid Qobuz auth token")
        val resolvedAppId = customAppId?.trim()?.takeIf { it.isNotEmpty() }
            ?: try {
                ensureAppCredentials(
                    customAppId = customAppId,
                    customAppSecret = customAppSecret,
                    userAuthToken = cleanToken,
                ).appId
            } catch (e: CancellationException) {
                throw e
            } catch (e: QobuzGeoBlockedException) {
                throw e
            } catch (e: Exception) {
                TrackLog.w(TAG, "Qobuz app credential extraction failed during verify: ${e.message}")
                appCredentialsProvider()?.appId
            }
            ?: throw IllegalStateException("Could not determine Qobuz app ID. Try signing in again.")

        val urlBuilder = "$API_BASE/user/get".toHttpUrl().newBuilder()
            .addQueryParameter("app_id", resolvedAppId)
            .addQueryParameter("user_auth_token", cleanToken)
        if (!userId.isNullOrBlank()) {
            urlBuilder.addQueryParameter("user_id", userId.trim())
        }
        val request = Request.Builder()
            .url(urlBuilder.build())
            .header("X-App-Id", resolvedAppId)
            .header("X-User-Auth-Token", cleanToken)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            when (response.code) {
                200 -> json.decodeFromString(QobuzUser.serializer(), body)
                else -> {
                    val apiMessage = parseApiErrorMessage(body)
                    TrackLog.w(TAG, "Qobuz user/get failed: HTTP ${response.code} ${apiMessage.orEmpty()}".trim())
                    when {
                        isGeoBlockedResponse(response.code, body, apiMessage) -> throw QobuzGeoBlockedException(
                            apiMessage ?: "Qobuz is unavailable in this region (HTTP ${response.code}). A VPN may be required.",
                        )
                        response.code == 401 || response.code == 403 -> throw QobuzAuthException(
                            apiMessage ?: "Qobuz session expired or token is invalid (HTTP ${response.code})",
                        )
                        else -> throw IOException(
                            apiMessage ?: "Qobuz account check failed (HTTP ${response.code})",
                        )
                    }
                }
            }
        }
    }

    /**
     * Searches Qobuz's track catalogue. Properly URL-encodes international scripts.
     */
    suspend fun searchTracks(query: String, limit: Int = 25): List<QobuzTrack> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val key = "${trimmed.lowercase(Locale.ROOT)}|$limit"
        return searches.get(
            key = key,
            describe = { "search '$trimmed'" },
        ) {
            runCatching {
                executeSearch(trimmed, limit)
            }.onFailure { if (it is CancellationException) throw it }
        }.getOrThrow()
    }

    private suspend fun executeSearch(query: String, limit: Int): List<QobuzTrack> = withContext(Dispatchers.IO) {
        val token = normalizeAuthToken(tokenProvider()) ?: throw QobuzAuthException("Not signed in to Qobuz")
        val creds = ensureAppCredentials(userAuthToken = token)
        val url = "$API_BASE/track/search".toHttpUrl().newBuilder()
            .addQueryParameter("query", query)
            .addQueryParameter("limit", limit.coerceIn(1, 50).toString())
            .build()
        val request = Request.Builder()
            .url(url)
            .header("X-App-Id", creds.appId)
            .header("X-User-Auth-Token", token)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            when (response.code) {
                200 -> {
                    val parsed = json.decodeFromString(QobuzTrackSearchResponse.serializer(), body)
                    parsed.tracks?.items.orEmpty()
                }
                else -> {
                    val apiMessage = parseApiErrorMessage(body)
                    TrackLog.w(TAG, "Qobuz track/search failed: HTTP ${response.code} ${apiMessage.orEmpty()}".trim())
                    when {
                        isGeoBlockedResponse(response.code, body, apiMessage) -> throw QobuzGeoBlockedException(
                            apiMessage ?: "Qobuz unavailable in this region",
                        )
                        response.code == 401 -> throw QobuzAuthException(
                            apiMessage ?: "Qobuz session expired (HTTP 401)",
                        )
                        else -> throw IOException(apiMessage ?: "Qobuz search failed (HTTP ${response.code})")
                    }
                }
            }
        }
    }

    /**
     * Fetches the highest non-preview stream URL starting at [requestedTier].
     *
     * Automatically steps down `27 → 7 → 6 → 5` if a higher tier returns a
     * 30-second sample, and retries once after refreshing bundle credentials if
     * Qobuz returns HTTP 400 (rotated `app_secret`). Returns `null` if the track
     * is preview-only or unavailable so callers fall back cleanly to addons/YouTube.
     */
    suspend fun getTrackFileUrl(
        trackId: String,
        requestedTier: QobuzQualityTier,
    ): QobuzFileUrlResponse? {
        val key = "$trackId|${requestedTier.formatId}"
        return streams.get(
            key = key,
            describe = { "stream $trackId@${requestedTier.formatId}" },
        ) {
            runCatching {
                resolveWithLadder(trackId, requestedTier)
            }.onFailure { if (it is CancellationException) throw it }
        }.getOrThrow()
    }

    private suspend fun resolveWithLadder(
        trackId: String,
        requestedTier: QobuzQualityTier,
    ): QobuzFileUrlResponse? = withContext(Dispatchers.IO) {
        val token = normalizeAuthToken(tokenProvider()) ?: throw QobuzAuthException("Not signed in to Qobuz")
        var creds = ensureAppCredentials(userAuthToken = token)
        var refreshedBundle = false

        for (tier in QobuzQualityTier.fallbackLadder(requestedTier)) {
            val response = try {
                requestFileUrl(trackId, tier.formatId, token, creds)
            } catch (e: QobuzInvalidSignatureException) {
                if (refreshedBundle) throw e
                refreshedBundle = true
                creds = ensureAppCredentials(forceRefresh = true, userAuthToken = token)
                requestFileUrl(trackId, tier.formatId, token, creds)
            }

            if (response != null && response.url.isNotBlank() && !response.isPreviewOrRestricted) {
                return@withContext response
            }
        }
        null
    }

    private fun requestFileUrl(
        trackId: String,
        formatId: Int,
        userAuthToken: String,
        creds: QobuzAppCredentials,
    ): QobuzFileUrlResponse? {
        val ts = nowSec().toString()
        val sig = QobuzBundleExtractor.signGetFileUrl(
            trackId = trackId,
            formatId = formatId,
            requestTs = ts,
            appSecret = creds.appSecret,
        )
        val url = "$API_BASE/track/getFileUrl".toHttpUrl().newBuilder()
            .addQueryParameter("track_id", trackId)
            .addQueryParameter("format_id", formatId.toString())
            .addQueryParameter("intent", "stream")
            .addQueryParameter("request_ts", ts)
            .addQueryParameter("request_sig", sig)
            .build()
        val request = Request.Builder()
            .url(url)
            .header("X-App-Id", creds.appId)
            .header("X-User-Auth-Token", userAuthToken)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            return when (response.code) {
                200 -> json.decodeFromString(QobuzFileUrlResponse.serializer(), body)
                400 -> throw QobuzInvalidSignatureException("Qobuz rejected request signature (HTTP 400)")
                402, 404 -> null
                else -> {
                    val apiMessage = parseApiErrorMessage(body)
                    TrackLog.w(TAG, "Qobuz track/getFileUrl failed: HTTP ${response.code} ${apiMessage.orEmpty()}".trim())
                    when {
                        isGeoBlockedResponse(response.code, body, apiMessage) -> throw QobuzGeoBlockedException(
                            apiMessage ?: "Qobuz stream blocked in this region",
                        )
                        response.code == 401 -> throw QobuzAuthException(
                            apiMessage ?: "Qobuz session expired (HTTP 401)",
                        )
                        else -> throw IOException(apiMessage ?: "Qobuz stream failed (HTTP ${response.code})")
                    }
                }
            }
        }
    }

    fun clearCompletedCalls() {
        searches.clearCompleted()
        streams.clearCompleted()
    }

    fun trimMemory() {
        searches.clearCompleted()
        streams.clearCompleted()
    }

    fun release() {
        searches.clear()
        streams.clear()
        callsScope.cancel()
    }

    companion object {
        private const val TAG = "BitChord"
        private const val API_BASE = "https://www.qobuz.com/api.json/0.2"
        private const val SEARCH_TTL_MS = 5L * 60L * 1000L
        /** Kept well below Qobuz Akamai CDN signed-URL expiry (~5–15 min). */
        private const val STREAM_TTL_MS = 2L * 60L * 1000L
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val errorJson = Json { ignoreUnknownKeys = true; isLenient = true }

        /**
         * Sanitizes tokens captured from WebView/JS or pasted manually: strips
         * whitespace and surrounding/escaped JSON quotes, and rejects empty or
         * placeholder values (`"null"`, `"undefined"`).
         */
        internal fun normalizeAuthToken(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            var cleaned = raw.trim()
            repeat(2) {
                cleaned = cleaned
                    .replace("\\\"", "\"")
                    .removeSurrounding("\"")
                    .removeSurrounding("'")
                    .trim()
            }
            if (cleaned.isEmpty()) return null
            if (cleaned.equals("null", ignoreCase = true) || cleaned.equals("undefined", ignoreCase = true)) {
                return null
            }
            return cleaned
        }

        internal fun parseApiErrorMessage(body: String): String? {
            if (body.isBlank()) return null
            return runCatching {
                val obj = errorJson.parseToJsonElement(body) as? kotlinx.serialization.json.JsonObject
                val msg = (obj?.get("message") as? kotlinx.serialization.json.JsonPrimitive)?.content
                msg?.trim()?.takeIf { it.isNotEmpty() }
            }.getOrNull()
        }

        internal fun isGeoBlockedResponse(code: Int, body: String, apiMessage: String?): Boolean {
            if (code == 451) return true
            val combined = "${apiMessage.orEmpty()} $body".lowercase(Locale.ROOT)
            return combined.contains("not available in your country") ||
                combined.contains("unavailable in your country") ||
                combined.contains("not yet available in your country") ||
                combined.contains("not available in your region") ||
                combined.contains("country not supported") ||
                combined.contains("geo-block") ||
                combined.contains("geoblock")
        }
    }
}
