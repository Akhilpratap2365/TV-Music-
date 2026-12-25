package com.music.bitchord.data.jellyfin

import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.data.model.Song
import java.net.URI
import java.net.URLEncoder
import java.util.Locale

/**
 * Jellyfin music library configuration, URL builders, and auth header helpers.
 *
 * Mirrors [com.music.bitchord.data.webdav.WebDavConfig] and
 * [com.music.bitchord.data.smb.SmbConfig]: tracks play original files directly
 * over HTTP(S) without baking credentials into stream or artwork URIs.
 */
object JellyfinConfig {

    const val BROWSE_ID = "local:jellyfin"
    const val SOURCE_NAME = "Jellyfin"
    const val DEFAULT_CLIENT_NAME = "ReChord"
    const val DEFAULT_DEVICE_NAME = "Android"

    private const val TICKS_PER_SECOND = 10_000_000L

    fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    /**
     * When this build's network policy blocks cleartext, reject `http://`
     * explicitly with an actionable message instead of letting every request
     * fail as an unexplained connection error.
     */
    fun cleartextRefusal(url: String, cleartextAllowed: Boolean): String? {
        val normalized = normalizeUrl(url)
        if (!cleartextAllowed && normalized.startsWith("http://", ignoreCase = true)) {
            return "Jellyfin requires an HTTPS address; plain HTTP is blocked by this build's network policy"
        }
        return null
    }

    fun defaultPort(scheme: String?): Int =
        if (scheme.equals("http", ignoreCase = true)) 80 else 443

    /** Parses `(lowercaseHost, effectivePort)` from [url], or null if invalid. */
    fun hostPortOf(url: String): Pair<String, Int>? = runCatching {
        val uri = URI(normalizeUrl(url))
        val rawHost = uri.host ?: return@runCatching null
        val host = rawHost.removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT)
            .takeIf { it.isNotBlank() } ?: return@runCatching null
        val port = if (uri.port in 1..65535) uri.port else defaultPort(uri.scheme)
        host to port
    }.getOrNull()

    fun hostOf(url: String): String? = hostPortOf(url)?.first

    /** Normalized `scheme://host:port` origin for binding session tokens safely. */
    fun originOf(url: String): String? {
        val normalized = normalizeUrl(url)
        val isHttps = when {
            normalized.startsWith("https://", ignoreCase = true) -> true
            normalized.startsWith("http://", ignoreCase = true) -> false
            else -> return null
        }
        val (host, port) = hostPortOf(normalized) ?: return null
        return "${if (isHttps) "https" else "http"}://$host:$port"
    }

    /**
     * Whether [savedOrigin] authorizes [url]. Matches exact `scheme://host:port`
     * origins and legacy scheme-less `"host:port"` entries saved before v1.32.0.
     */
    fun matchesSavedOrigin(url: String, savedOrigin: String?): Boolean {
        val current = originOf(url) ?: return false
        val saved = savedOrigin?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (saved.equals(current, ignoreCase = true)) return true
        if ("://" in saved) return false
        val legacy = hostPortOf(url)?.let { "${it.first}:${it.second}" } ?: return false
        return saved.equals(legacy, ignoreCase = true)
    }

    fun hasValidServerUrl(url: String): Boolean {
        val normalized = normalizeUrl(url)
        if (!normalized.startsWith("http://", ignoreCase = true) &&
            !normalized.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        return hostPortOf(normalized) != null
    }

    fun isConfigured(url: String, userId: String, token: String): Boolean =
        hasValidServerUrl(url) && userId.isNotBlank() && token.isNotBlank()

    fun idFor(itemId: String): String = "jellyfin:${itemId.trim()}"

    fun isJellyfinId(videoId: String): Boolean = videoId.startsWith("jellyfin:")

    fun itemIdOf(videoId: String): String? =
        videoId.removePrefix("jellyfin:").takeIf { isJellyfinId(videoId) && it.isNotBlank() }

    /**
     * Direct original-file stream endpoint (`static=true`). Never includes
     * credentials in the URI; [com.music.bitchord.data.Http]'s interceptor
     * supplies `X-Emby-Token` when the request host+port match [JellyfinAuth].
     */
    fun streamUrl(baseUrl: String, itemId: String, container: String? = null): String {
        val base = normalizeUrl(baseUrl)
        val encodedId = encodePathSegment(itemId.trim())
        val query = buildString {
            append("static=true")
            val cleanContainer = container?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            if (cleanContainer != null) {
                append("&container=")
                append(URLEncoder.encode(cleanContainer, "UTF-8"))
            }
        }
        return "$base/Audio/$encodedId/stream?$query"
    }

    /** Primary artwork endpoint for an item or album. Never includes credentials. */
    fun imageUrl(
        baseUrl: String,
        itemId: String,
        tag: String? = null,
        maxSize: Int = 800,
    ): String {
        val base = normalizeUrl(baseUrl)
        val encodedId = encodePathSegment(itemId.trim())
        return buildString {
            append("$base/Items/$encodedId/Images/Primary")
            append("?maxWidth=$maxSize&maxHeight=$maxSize&quality=90")
            val cleanTag = tag?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanTag != null) {
                append("&tag=")
                append(URLEncoder.encode(cleanTag, "UTF-8"))
            }
        }
    }

    /**
     * Jellyfin `Authorization` header formatted per the MediaBrowser spec.
     * Quotes are stripped from header fields so malformed input cannot break
     * header framing.
     */
    fun authorizationHeader(
        deviceId: String,
        token: String? = null,
        version: String = "1.0",
        clientName: String = DEFAULT_CLIENT_NAME,
        deviceName: String = DEFAULT_DEVICE_NAME,
    ): String {
        fun clean(value: String): String = value.replace("\"", "").replace("\r", "").replace("\n", "")
        return buildString {
            append("MediaBrowser Client=\"").append(clean(clientName))
            append("\", Device=\"").append(clean(deviceName))
            append("\", DeviceId=\"").append(clean(deviceId))
            append("\", Version=\"").append(clean(version)).append("\"")
            val cleanToken = token?.let(::clean)?.takeIf { it.isNotBlank() }
            if (cleanToken != null) {
                append(", Token=\"").append(cleanToken).append("\"")
            }
        }
    }

    fun formatDurationFromTicks(runTimeTicks: Long?): String? {
        if (runTimeTicks == null || runTimeTicks <= 0L) return null
        val totalSeconds = runTimeTicks / TICKS_PER_SECOND
        if (totalSeconds <= 0L) return null
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun songFromFields(
        baseUrl: String,
        itemId: String,
        title: String,
        artist: String,
        albumName: String?,
        albumArtist: String?,
        runTimeTicks: Long?,
        primaryImageTag: String?,
        albumId: String?,
        albumPrimaryImageTag: String?,
        container: String?,
        genre: String?,
        year: Int?,
        sampleRateHz: Int?,
        bitDepth: Int?,
        channels: Int?,
        sizeBytes: Long?,
        discNumber: Int?,
        trackNumber: Int? = null,
    ): Song {
        val artworkId = when {
            !primaryImageTag.isNullOrBlank() -> itemId to primaryImageTag
            !albumId.isNullOrBlank() && !albumPrimaryImageTag.isNullOrBlank() -> albumId to albumPrimaryImageTag
            !albumId.isNullOrBlank() -> albumId to null
            else -> null
        }
        val thumbUrl = artworkId?.let { (id, tag) -> imageUrl(baseUrl, id, tag) }
        val durationText = formatDurationFromTicks(runTimeTicks)
        val cleanFormat = container?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        return Song(
            videoId = idFor(itemId),
            title = title.ifBlank { "Untitled" },
            artist = artist.ifBlank { albumArtist?.takeIf { it.isNotBlank() } ?: "Unknown Artist" },
            thumbnailUrl = thumbUrl,
            durationText = durationText,
            albumName = albumName?.takeIf { it.isNotBlank() },
            localUri = streamUrl(baseUrl, itemId, container),
            playbackSource = SOURCE_NAME,
            playbackSourceType = PlaybackSourceType.BROWSE,
            playbackSourceId = BROWSE_ID,
            localAlbumArtist = albumArtist?.takeIf { it.isNotBlank() },
            trackNumber = trackNumber?.takeIf { it > 0 },
            localDiscNumber = discNumber?.takeIf { it > 0 },
            localAlbumArtwork = albumId?.takeIf { it.isNotBlank() }
                ?.takeIf { !albumPrimaryImageTag.isNullOrBlank() }
                ?.let { imageUrl(baseUrl, it, albumPrimaryImageTag) },
            localGenre = genre?.takeIf { it.isNotBlank() },
            localYear = year?.takeIf { it > 0 },
            localSampleRateHz = sampleRateHz?.takeIf { it > 0 },
            localBitsPerSample = bitDepth?.takeIf { it > 0 },
            localChannels = channels?.takeIf { it > 0 },
            localFormat = cleanFormat,
            localFileSizeBytes = sizeBytes?.takeIf { it > 0L },
        )
    }

    private fun encodePathSegment(raw: String): String =
        URLEncoder.encode(raw, "UTF-8").replace("+", "%20")
}

/** Publishes the saved server's scheme, host, port, token, and user ID to [JellyfinAuth]. */
fun JellyfinAuth.updateFromUrl(url: String, token: String?, userId: String?) {
    val normalized = JellyfinConfig.normalizeUrl(url)
    val hostPort = if (JellyfinConfig.hasValidServerUrl(normalized)) JellyfinConfig.hostPortOf(normalized) else null
    val isHttps = normalized.startsWith("https://", ignoreCase = true)
    val cleanToken = token?.takeIf { it.isNotBlank() }
    val cleanUserId = userId?.takeIf { it.isNotBlank() }
    if (hostPort == null || cleanToken == null || cleanUserId == null) {
        update(host = null, port = null, isHttps = true, token = null, userId = null)
    } else {
        update(host = hostPort.first, port = hostPort.second, isHttps = isHttps, token = cleanToken, userId = cleanUserId)
    }
}
