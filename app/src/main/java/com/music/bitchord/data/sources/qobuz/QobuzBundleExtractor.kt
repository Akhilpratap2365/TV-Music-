package com.music.bitchord.data.sources.qobuz

import com.music.bitchord.auth.isQobuzGeoBlockedUrl
import com.music.bitchord.data.Http
import com.music.bitchord.data.TrackLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

/**
 * Dynamically extracts Qobuz's public web-player `app_id` and `app_secret`
 * from `https://play.qobuz.com/login` → `bundle.js` so zero secrets are ever
 * hardcoded in the repository.
 *
 * If `play.qobuz.com` geo-blocks the current IP (common in countries where
 * Qobuz does not operate), throws [QobuzGeoBlockedException] so the UI can
 * clearly inform the user that a VPN is needed for initial sign-in.
 */
object QobuzBundleExtractor {

    private const val TAG = "BitChord"
    private const val LOGIN_PAGE_URL = "https://play.qobuz.com/login"
    private const val PLAY_ORIGIN = "https://play.qobuz.com"
    private const val VERIFY_TRACK_ID = "5966783"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val BUNDLE_SCRIPT_REGEX = Regex("""<script[^>]+src=["'](/resources/[^"']+/bundle\.js)["']""", RegexOption.IGNORE_CASE)
    private val APP_ID_REGEX = Regex("""production:\{api:\{appId:"(\d+)",appSecret:""")
    private val APP_ID_FALLBACK_REGEX = Regex("""app_id:"(\d+)"""")
    private val SEED_REGEX = Regex("""[a-z]\.initialSeed\("([\w=]+)",window\.utimezone\.([a-z]+)\)""")

    private val mutex = Mutex()

    suspend fun extract(
        httpClient: OkHttpClient = Http.client,
        userAuthToken: String? = null,
    ): QobuzAppCredentials = mutex.withLock {
        withContext(Dispatchers.IO) {
            val loginHtml = fetchText(httpClient, LOGIN_PAGE_URL)
            val bundlePath = findBundleScriptPath(loginHtml)
                ?: throw IllegalStateException(
                    "Could not load Qobuz app configuration from play.qobuz.com. Try Sign in with Web or Auth Token.",
                )
            val bundleJs = fetchText(httpClient, "$PLAY_ORIGIN$bundlePath")
            val parsed = parseBundle(bundleJs)
                ?: throw IllegalStateException(
                    "Could not parse Qobuz app configuration from play.qobuz.com. Try Sign in with Web or Auth Token.",
                )
            val validSecret = parsed.second.firstOrNull { secret ->
                verifySecret(httpClient, parsed.first, secret, userAuthToken)
            } ?: parsed.second.firstOrNull()
                ?: throw IllegalStateException(
                    "Could not verify Qobuz app credentials. Try Sign in with Web or Auth Token.",
                )

            TrackLog.d(TAG, "Qobuz: extracted web-player app credentials")
            QobuzAppCredentials(appId = parsed.first, appSecret = validSecret)
        }
    }

    internal fun findBundleScriptPath(loginHtml: String): String? =
        BUNDLE_SCRIPT_REGEX.find(loginHtml)?.groupValues?.getOrNull(1)

    /**
     * Pure parser extracted for deterministic JVM unit tests.
     * Returns `(appId, candidateSecrets)` or `null` if the bundle format didn't match.
     */
    internal fun parseBundle(bundleJs: String): Pair<String, List<String>>? {
        val appId = APP_ID_REGEX.find(bundleJs)?.groupValues?.getOrNull(1)
            ?: APP_ID_FALLBACK_REGEX.find(bundleJs)?.groupValues?.getOrNull(1)
            ?: return null

        val seeds = LinkedHashMap<String, String>()
        for (match in SEED_REGEX.findAll(bundleJs)) {
            val seed = match.groupValues[1]
            val tz = match.groupValues[2].lowercase(Locale.ROOT)
            seeds[tz] = seed
        }
        if (seeds.isEmpty()) return null

        val tzPattern = seeds.keys.joinToString("|") { tz ->
            tz.replaceFirstChar { it.uppercase(Locale.ROOT) }
        }
        val infoExtrasRegex = Regex(
            """name:"\w+/($tzPattern)[^"]*",info:"([\w=]+)",extras:"([\w=]+)"""",
            RegexOption.IGNORE_CASE,
        )

        val secrets = mutableListOf<String>()
        for (match in infoExtrasRegex.findAll(bundleJs)) {
            val tz = match.groupValues[1].lowercase(Locale.ROOT)
            val seed = seeds[tz] ?: continue
            val combined = seed + match.groupValues[2] + match.groupValues[3]
            if (combined.length <= 44) continue
            val trimmed = combined.dropLast(44)
            val decoded = runCatching {
                String(Base64.getDecoder().decode(trimmed), Charsets.UTF_8)
            }.getOrNull()?.takeIf { it.isNotBlank() }
            if (decoded != null && decoded !in secrets) {
                secrets.add(decoded)
            }
        }
        return if (secrets.isNotEmpty()) appId to secrets else null
    }

    private fun verifySecret(
        httpClient: OkHttpClient,
        appId: String,
        secret: String,
        userAuthToken: String?,
    ): Boolean {
        val ts = (System.currentTimeMillis() / 1000L).toString()
        val sig = signGetFileUrl(
            trackId = VERIFY_TRACK_ID,
            formatId = QobuzQualityTier.MP3_320.formatId,
            requestTs = ts,
            appSecret = secret,
        )
        val url = "https://www.qobuz.com/api.json/0.2/track/getFileUrl" +
            "?track_id=$VERIFY_TRACK_ID&format_id=5&intent=stream&request_ts=$ts&request_sig=$sig"
        val reqBuilder = Request.Builder()
            .url(url)
            .header("X-App-Id", appId)
            .header("User-Agent", USER_AGENT)
        if (!userAuthToken.isNullOrBlank()) {
            reqBuilder.header("X-User-Auth-Token", userAuthToken)
        }
        return runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                // HTTP 400 indicates Invalid Request Signature; 200/401/402 means the signature itself passed.
                isAcceptedVerifyStatus(resp.code)
            }
        }.getOrDefault(false)
    }

    internal fun isAcceptedVerifyStatus(code: Int): Boolean =
        code == 200 || code == 401 || code == 402

    private fun fetchText(httpClient: OkHttpClient, url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .build()
        httpClient.newCall(request).execute().use { response ->
            val finalUrl = response.request.url.toString()
            val body = response.body?.string().orEmpty()
            val lower = body.lowercase(Locale.ROOT)
            val bodyGeoBlocked = lower.contains("not available in your country") ||
                lower.contains("unavailable in your country") ||
                lower.contains("not yet available in your country") ||
                lower.contains("not available in your region")
            if (isQobuzGeoBlockedUrl(finalUrl) || response.code == 451 || bodyGeoBlocked) {
                throw QobuzGeoBlockedException(
                    "Qobuz is not available in this region (HTTP ${response.code}). Turn on a VPN to a Qobuz-supported country to sign in once.",
                )
            }
            if (!response.isSuccessful) {
                throw IllegalStateException("Qobuz web player returned HTTP ${response.code}")
            }
            return body
        }
    }

    internal fun signGetFileUrl(
        trackId: String,
        formatId: Int,
        requestTs: String,
        appSecret: String,
    ): String {
        val payload = "trackgetFileUrlformat_id${formatId}intentstreamtrack_id${trackId}${requestTs}${appSecret}"
        return md5Hex(payload)
    }

    internal fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                val v = b.toInt() and 0xFF
                append(HEX_CHARS[v ushr 4])
                append(HEX_CHARS[v and 0x0F])
            }
        }
    }

    private val HEX_CHARS = "0123456789abcdef".toCharArray()
}
