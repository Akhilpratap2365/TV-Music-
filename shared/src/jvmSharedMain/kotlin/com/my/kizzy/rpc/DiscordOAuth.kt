package com.my.kizzy.rpc

import com.music.bitchord.data.SecureDns
import com.music.bitchord.data.discord.DiscordApplication
import com.my.kizzy.gateway.entities.Properties
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.Parameters
import io.ktor.http.URLBuilder
import io.ktor.http.contentLength
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.ConnectionPool
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

data class DiscordPkcePair(
    val codeVerifier: String,
    val codeChallenge: String,
)

data class DiscordOAuthSession(
    val authorizeUrl: String,
    val redirectUri: String,
    val codeVerifier: String,
    val state: String,
)

@Serializable
data class DiscordOAuthTokens(
    @SerialName("access_token")
    val accessToken: String,
    @SerialName("refresh_token")
    val refreshToken: String? = null,
    @SerialName("expires_in")
    val expiresInSec: Long = 0L,
    @SerialName("scope")
    val scope: String? = null,
    @SerialName("token_type")
    val tokenType: String? = null,
)

/** Thrown when Discord permanently rejects a refresh token or authorization code. */
class DiscordOAuthInvalidGrantException(message: String) : IOException(message)

/** Result of attempting to refresh an expired OAuth2 access token. */
sealed class DiscordTokenRefreshResult {
    data class Refreshed(val accessToken: String) : DiscordTokenRefreshResult()
    data object Revoked : DiscordTokenRefreshResult()
    data object TransientFailure : DiscordTokenRefreshResult()
}

/**
 * Discord Social SDK OAuth2 PKCE (`openid sdk.social_layer_presence`) client.
 *
 * Uses a public OAuth2 client with S256 PKCE so mobile/desktop apps never embed
 * a client secret while obtaining official Bearer tokens authorized for Gateway
 * v10 presence, `/external-assets` cover proxying, and `/users/@me`.
 */
object DiscordOAuth {
    private const val MAX_RESPONSE_BYTES = 64L * 1024L
    private const val CODE_VERIFIER_BYTES = 64
    private const val STATE_BYTES = 16
    private val secureRandom = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }

    fun generatePkcePair(): DiscordPkcePair {
        val verifierBytes = ByteArray(CODE_VERIFIER_BYTES)
        secureRandom.nextBytes(verifierBytes)
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(verifierBytes)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        return DiscordPkcePair(
            codeVerifier = verifier,
            codeChallenge = challenge,
        )
    }

    fun generateState(): String {
        val stateBytes = ByteArray(STATE_BYTES)
        secureRandom.nextBytes(stateBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(stateBytes)
    }

    fun createAuthSession(
        clientId: String = DiscordApplication.ID,
        redirectUri: String = DiscordApplication.OAUTH_REDIRECT_URI,
        scopes: String = DiscordApplication.OAUTH_SCOPES,
        authorizeBaseUrl: String = DiscordApplication.OAUTH_AUTHORIZE_URL,
    ): DiscordOAuthSession {
        val pkce = generatePkcePair()
        val state = generateState()
        val authorizeUrl = URLBuilder(authorizeBaseUrl).apply {
            parameters.append("client_id", clientId)
            parameters.append("response_type", "code")
            parameters.append("redirect_uri", redirectUri)
            parameters.append("scope", scopes)
            parameters.append("state", state)
            parameters.append("code_challenge_method", "S256")
            parameters.append("code_challenge", pkce.codeChallenge)
            parameters.append("prompt", "consent")
        }.buildString()
        return DiscordOAuthSession(
            authorizeUrl = authorizeUrl,
            redirectUri = redirectUri,
            codeVerifier = pkce.codeVerifier,
            state = state,
        )
    }

    suspend fun exchangeCode(
        code: String,
        codeVerifier: String,
        clientId: String = DiscordApplication.ID,
        redirectUri: String = DiscordApplication.OAUTH_REDIRECT_URI,
        tokenUrl: String = DiscordApplication.OAUTH_TOKEN_URL,
    ): DiscordOAuthTokens = postTokenRequest(
        tokenUrl = tokenUrl,
        formParams = Parameters.build {
            append("client_id", clientId)
            append("grant_type", "authorization_code")
            append("code", code)
            append("redirect_uri", redirectUri)
            append("code_verifier", codeVerifier)
        },
    )

    suspend fun refreshAccessToken(
        refreshToken: String,
        clientId: String = DiscordApplication.ID,
        tokenUrl: String = DiscordApplication.OAUTH_TOKEN_URL,
    ): DiscordOAuthTokens = postTokenRequest(
        tokenUrl = tokenUrl,
        formParams = Parameters.build {
            append("client_id", clientId)
            append("grant_type", "refresh_token")
            append("refresh_token", refreshToken)
        },
    )

    suspend fun fetchOAuthUserInfo(
        accessToken: String,
        userInfoUrl: String = DiscordApplication.OAUTH_USER_INFO_URL,
        userAgent: String = Properties.DEFAULT_ANDROID_USER_AGENT,
    ): UserInfo = withTransientClient { client ->
        val responseText = client.prepareGet(userInfoUrl) {
            header("Authorization", "Bearer $accessToken")
            header("User-Agent", userAgent)
        }.execute { response ->
            val statusCode = response.status.value
            if (statusCode !in 200..299) {
                val errBody = runCatching {
                    response.bodyAsChannel().readRemaining(4_096L).readByteArray().decodeToString()
                }.getOrNull()
                val detail = extractDiscordErrorSummary(errBody)?.let { " ($it)" }.orEmpty()
                if (statusCode == 401) {
                    throw DiscordUnauthorizedException("Discord refused OAuth user info (HTTP 401$detail)")
                }
                throw IOException("Discord refused OAuth user info (HTTP $statusCode$detail)")
            }
            readBoundedBody(response.contentLength(), response.bodyAsChannel())
        }
        val obj = (json.parseToJsonElement(responseText) as? JsonObject)
            ?: throw IOException("Discord returned non-object OAuth user info")
        fun field(name: String): String? =
            (obj[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it != "null" && it.isNotBlank() }
        val id = field("id") ?: throw IOException("Discord OAuth user info missing id")
        val username = field("username") ?: throw IOException("Discord OAuth user info missing username")
        val name = field("global_name") ?: username
        val avatarHash = field("avatar").orEmpty()
        val avatar = if (avatarHash.isNotEmpty()) {
            "https://cdn.discordapp.com/avatars/$id/$avatarHash.png"
        } else {
            null
        }
        UserInfo(id = id, username = username, name = name, avatar = avatar)
    }

    private suspend fun postTokenRequest(
        tokenUrl: String,
        formParams: Parameters,
    ): DiscordOAuthTokens = withTransientClient { client ->
        val responseText = client.preparePost(tokenUrl) {
            header("User-Agent", Properties.DEFAULT_ANDROID_USER_AGENT)
            setBody(FormDataContent(formParams))
        }.execute { response ->
            val statusCode = response.status.value
            if (statusCode !in 200..299) {
                val errBody = runCatching {
                    response.bodyAsChannel().readRemaining(4_096L).readByteArray().decodeToString()
                }.getOrNull()
                val oauthError = parseOAuthErrorCode(errBody)
                val oauthDesc = parseOAuthErrorDescription(errBody)
                val summary = listOfNotNull(oauthError, oauthDesc)
                    .joinToString(": ")
                    .ifBlank { extractDiscordErrorSummary(errBody).orEmpty() }
                    .let { if (it.isNotEmpty()) " ($it)" else "" }
                if (statusCode == 401 || (statusCode == 400 && oauthError == "invalid_grant")) {
                    throw DiscordOAuthInvalidGrantException("Discord OAuth rejected grant (HTTP $statusCode$summary)")
                }
                throw IOException("Discord OAuth token request failed (HTTP $statusCode$summary)")
            }
            readBoundedBody(response.contentLength(), response.bodyAsChannel())
        }
        val tokens = json.decodeFromString<DiscordOAuthTokens>(responseText)
        if (tokens.accessToken.isBlank()) {
            throw IOException("Discord OAuth token response missing access_token")
        }
        tokens
    }

    private suspend fun readBoundedBody(
        contentLength: Long?,
        channel: io.ktor.utils.io.ByteReadChannel,
    ): String {
        if ((contentLength ?: 0L) > MAX_RESPONSE_BYTES) {
            throw IOException("Discord OAuth response too large")
        }
        val bytes = channel.readRemaining(MAX_RESPONSE_BYTES + 1L).readByteArray()
        if (bytes.size.toLong() > MAX_RESPONSE_BYTES) {
            throw IOException("Discord OAuth response exceeded limit")
        }
        return bytes.decodeToString()
    }

    private fun parseOAuthErrorCode(bodyText: String?): String? {
        if (bodyText.isNullOrBlank()) return null
        val obj = runCatching { json.parseToJsonElement(bodyText) as? JsonObject }.getOrNull() ?: return null
        return (obj["error"] as? JsonPrimitive)?.contentOrNull?.take(48)
    }

    private fun parseOAuthErrorDescription(bodyText: String?): String? {
        if (bodyText.isNullOrBlank()) return null
        val obj = runCatching { json.parseToJsonElement(bodyText) as? JsonObject }.getOrNull() ?: return null
        return (obj["error_description"] as? JsonPrimitive)?.contentOrNull?.take(80)
    }

    private suspend inline fun <T> withTransientClient(block: (HttpClient) -> T): T {
        val pool = ConnectionPool(1, 5, TimeUnit.SECONDS)
        return try {
            HttpClient(OkHttp) {
                engine {
                    config {
                        dns(SecureDns)
                        connectionPool(pool)
                        connectTimeout(10, TimeUnit.SECONDS)
                        readTimeout(15, TimeUnit.SECONDS)
                        writeTimeout(10, TimeUnit.SECONDS)
                    }
                }
            }.use { client ->
                block(client)
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            pool.evictAll()
        }
    }
}
