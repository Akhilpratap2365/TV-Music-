package com.my.kizzy.rpc

import com.my.kizzy.gateway.entities.Properties
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import io.ktor.http.contentLength
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.util.logging.Logger

@Serializable
private data class ExternalAssetRequest(
    val urls: List<String>,
)

@Serializable
private data class ExternalAssetResponse(
    val url: String? = null,
    @SerialName("external_asset_path")
    val externalAssetPath: String? = null,
)

private val externalAssetJson = Json { ignoreUnknownKeys = true }
private val externalAssetLogger = Logger.getLogger("DiscordExternalAssets")
private const val ATTEMPT_TIMEOUT_MS = 8_000L
private const val RETRY_DELAY_MS = 300L
private const val MAX_RETRY_AFTER_MS = 3_500L
private const val MAX_ATTEMPTS = 2
private const val MAX_EXTERNAL_ASSET_BYTES = 64L * 1024L
internal const val MAX_ASSET_IMAGE_LENGTH = 313

internal fun normalizeExternalAssetPath(rawPath: String?): String? {
    val cleaned = rawPath?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val normalized = when {
        cleaned.startsWith("mp:") -> cleaned
        cleaned.startsWith("http://") || cleaned.startsWith("https://") -> null
        else -> "mp:$cleaned"
    } ?: return null
    return normalized.takeIf { it.length <= MAX_ASSET_IMAGE_LENGTH }
}

private fun parseRetryAfterMs(headerValue: String?, bodyText: String?): Long {
    val headerSec = headerValue?.trim()?.toDoubleOrNull()
    val bodySec = if (headerSec == null && !bodyText.isNullOrBlank()) {
        runCatching {
            (externalAssetJson.parseToJsonElement(bodyText) as? JsonObject)
                ?.get("retry_after")?.jsonPrimitive?.doubleOrNull
        }.getOrNull()
    } else {
        null
    }
    val seconds = headerSec ?: bodySec ?: return RETRY_DELAY_MS
    return (seconds * 1_000.0).toLong().coerceIn(RETRY_DELAY_MS, MAX_RETRY_AFTER_MS)
}

private fun safeHost(url: String): String =
    runCatching { URI(url).host }.getOrNull().orEmpty().ifBlank { "unknown" }

internal fun extractDiscordErrorSummary(bodyText: String?): String? {
    if (bodyText.isNullOrBlank()) return null
    val obj = runCatching { externalAssetJson.parseToJsonElement(bodyText) as? JsonObject }.getOrNull()
        ?: return null
    val code = (obj["code"] as? JsonPrimitive)?.intOrNull
    val message = (obj["message"] as? JsonPrimitive)?.contentOrNull?.take(80)
    return when {
        code != null && !message.isNullOrBlank() -> "code=$code, msg=$message"
        !message.isNullOrBlank() -> "msg=$message"
        code != null -> "code=$code"
        else -> null
    }
}

suspend fun fetchExternalAsset(
    client: HttpClient,
    applicationId: String,
    token: String,
    imageUrl: String,
    userAgent: String? = null,
    superPropertiesBase64: String? = null,
    isBearerToken: Boolean = false,
    onUnauthorizedRefresh: (suspend (failedToken: String) -> DiscordTokenRefreshResult)? = null,
    onRetry: (() -> Unit)? = null,
    onDiagnosticLog: ((String) -> Unit)? = null,
    endpointUrl: String = "https://discord.com/api/v9/applications/$applicationId/external-assets",
): String? {
    if (imageUrl.startsWith("mp:")) return normalizeExternalAssetPath(imageUrl)
    val payload = externalAssetJson.encodeToString(ExternalAssetRequest(urls = listOf(imageUrl)))
    val host = safeHost(imageUrl)
    var activeToken = token
    var refreshedAuth = false
    var attempt = 0

    while (attempt < MAX_ATTEMPTS) {
        var shouldRetry = false
        var unauthorized = false
        var retryDelayMs = RETRY_DELAY_MS
        var timedOut = true
        val authHeader = if (isBearerToken && !activeToken.startsWith("Bearer ")) {
            "Bearer $activeToken"
        } else {
            activeToken
        }
        val result = withTimeoutOrNull(ATTEMPT_TIMEOUT_MS) {
            try {
                client.preparePost(endpointUrl) {
                    header("Authorization", authHeader)
                    header("User-Agent", userAgent ?: Properties.DEFAULT_ANDROID_USER_AGENT)
                    if (superPropertiesBase64 != null) header("X-Super-Properties", superPropertiesBase64)
                    setBody(TextContent(payload, ContentType.Application.Json))
                }.execute { response ->
                    val code = response.status.value
                    if (code !in 200..299) {
                        timedOut = false
                        val errorText = runCatching {
                            response.bodyAsChannel().readRemaining(4_096L).readByteArray().decodeToString()
                        }.getOrNull()
                        if (code == 401) {
                            unauthorized = true
                        } else if (code == 429) {
                            shouldRetry = true
                            retryDelayMs = parseRetryAfterMs(response.headers["Retry-After"], errorText)
                        } else {
                            shouldRetry = code >= 500
                        }
                        val detail = extractDiscordErrorSummary(errorText)?.let { " ($it)" }.orEmpty()
                        val msg = "external-assets HTTP $code$detail host=$host (attempt ${attempt + 1}/$MAX_ATTEMPTS)"
                        externalAssetLogger.warning(msg)
                        runCatching { onDiagnosticLog?.invoke(msg) }
                        return@execute null
                    }
                    if ((response.contentLength() ?: 0L) > MAX_EXTERNAL_ASSET_BYTES) {
                        timedOut = false
                        return@execute null
                    }
                    val packet = response.bodyAsChannel().readRemaining(MAX_EXTERNAL_ASSET_BYTES + 1L)
                    val bytes = packet.readByteArray()
                    timedOut = false
                    if (bytes.size.toLong() > MAX_EXTERNAL_ASSET_BYTES) return@execute null
                    val text = bytes.decodeToString()
                    val list = externalAssetJson.decodeFromString<List<ExternalAssetResponse>>(text)
                    val rawPath = list.firstOrNull()?.externalAssetPath
                    val asset = normalizeExternalAssetPath(rawPath)
                    if (asset == null) {
                        val reason = if (rawPath != null && rawPath.trim().length > MAX_ASSET_IMAGE_LENGTH - 3) {
                            "oversized path (${rawPath.trim().length} chars)"
                        } else {
                            "empty path"
                        }
                        val msg = "external-assets returned $reason for host=$host"
                        externalAssetLogger.warning(msg)
                        runCatching { onDiagnosticLog?.invoke(msg) }
                    }
                    asset
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                timedOut = false
                shouldRetry = true
                val msg = "external-assets error host=$host (attempt ${attempt + 1}/$MAX_ATTEMPTS): ${e.message?.take(80).orEmpty()}"
                externalAssetLogger.warning(msg)
                runCatching { onDiagnosticLog?.invoke(msg) }
                null
            }
        }
        if (result != null) return result
        if (unauthorized && isBearerToken && !refreshedAuth && onUnauthorizedRefresh != null) {
            refreshedAuth = true
            val refreshResult = try {
                onUnauthorizedRefresh.invoke(activeToken)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val msg = "external-assets OAuth refresh error: ${e.javaClass.simpleName}"
                externalAssetLogger.warning(msg)
                runCatching { onDiagnosticLog?.invoke(msg) }
                DiscordTokenRefreshResult.TransientFailure
            }
            val refreshed = (refreshResult as? DiscordTokenRefreshResult.Refreshed)
                ?.accessToken
                ?.takeIf { it.isNotBlank() }
            if (refreshed != null) {
                activeToken = refreshed
                onRetry?.invoke()
                continue
            }
            return null
        }
        if (timedOut) {
            val msg = "external-assets timeout ${ATTEMPT_TIMEOUT_MS}ms host=$host (attempt ${attempt + 1}/$MAX_ATTEMPTS)"
            externalAssetLogger.warning(msg)
            runCatching { onDiagnosticLog?.invoke(msg) }
        }
        attempt += 1
        if (attempt >= MAX_ATTEMPTS || (!timedOut && !shouldRetry)) return null
        delay(retryDelayMs)
        onRetry?.invoke()
    }
    return null
}
