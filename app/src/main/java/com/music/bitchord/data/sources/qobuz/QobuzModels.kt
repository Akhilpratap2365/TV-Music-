package com.music.bitchord.data.sources.qobuz

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Thrown when Qobuz blocks access based on the caller's country/IP (e.g.
 * `play.qobuz.com` redirecting to `/unavailable` or HTTP 403 geo-block).
 */
class QobuzGeoBlockedException(message: String) : Exception(message)

/**
 * Thrown when Qobuz rejects the user's credentials or session token (HTTP 401/403).
 */
class QobuzAuthException(message: String) : Exception(message)

/**
 * Thrown when Qobuz rejects `request_sig` (HTTP 400 Invalid Request Signature),
 * indicating the cached web bundle secret has rotated.
 */
class QobuzInvalidSignatureException(message: String) : Exception(message)

/**
 * Qobuz `format_id` tiers ordered from highest to lowest quality.
 */
enum class QobuzQualityTier(
    val formatId: Int,
    val optionValue: String,
    val label: String,
    val isLossless: Boolean,
) {
    HI_RES_192(27, "27", "Max · Hi-Res 24-bit / 192 kHz", true),
    HI_RES_96(7, "7", "Hi-Res 24-bit / 96 kHz", true),
    CD_LOSSLESS(6, "6", "CD Lossless 16-bit / 44.1 kHz", true),
    MP3_320(5, "5", "MP3 320 kbps", false),
    ;

    companion object {
        fun fromOptionValue(value: String?): QobuzQualityTier =
            entries.firstOrNull { it.optionValue == value } ?: HI_RES_192

        /** Fallback ladder starting at [start] down to MP3 320 when a higher tier is sample-only. */
        fun fallbackLadder(start: QobuzQualityTier): List<QobuzQualityTier> =
            entries.dropWhile { it != start }
    }
}

data class QobuzAppCredentials(
    val appId: String,
    val appSecret: String,
)

@Serializable
data class QobuzUser(
    val id: Long = 0L,
    val login: String? = null,
    val email: String? = null,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("country_code") val countryCode: String? = null,
    val credential: QobuzCredential? = null,
    val subscription: QobuzSubscription? = null,
) {
    val bestName: String
        get() = displayName?.takeIf { it.isNotBlank() }
            ?: email?.takeIf { it.isNotBlank() }
            ?: login?.takeIf { it.isNotBlank() }
            ?: "Qobuz"

    val subscriptionLabel: String?
        get() = subscription?.offer?.takeIf { it.isNotBlank() }
            ?: credential?.label?.takeIf { it.isNotBlank() }
            ?: credential?.description?.takeIf { it.isNotBlank() }

    /**
     * Whether this account has an active streaming entitlement (as opposed to a
     * free/expired account that only receives 30-second previews).
     */
    val canStreamFullTracks: Boolean
        get() {
            val params = credential?.parameters ?: return true
            return params.hiresStreaming == true ||
                params.losslessStreaming == true ||
                params.lossyStreaming == true ||
                params.hiresPurchasesStreaming == true
        }
}

@Serializable
data class QobuzCredential(
    val label: String? = null,
    val description: String? = null,
    val parameters: QobuzCredentialParameters? = null,
)

@Serializable
data class QobuzCredentialParameters(
    @SerialName("lossy_streaming") val lossyStreaming: Boolean? = null,
    @SerialName("lossless_streaming") val losslessStreaming: Boolean? = null,
    @SerialName("hires_streaming") val hiresStreaming: Boolean? = null,
    @SerialName("hires_purchases_streaming") val hiresPurchasesStreaming: Boolean? = null,
)

@Serializable
data class QobuzSubscription(
    val offer: String? = null,
)

@Serializable
data class QobuzTrackSearchResponse(
    val tracks: QobuzTrackPage? = null,
)

@Serializable
data class QobuzTrackPage(
    val items: List<QobuzTrack> = emptyList(),
)

@Serializable
data class QobuzTrack(
    val id: Long = 0L,
    val title: String = "",
    val version: String? = null,
    val duration: Int = 0,
    val streamable: Boolean = true,
    val hires: Boolean = false,
    @SerialName("hires_streamable") val hiresStreamable: Boolean = false,
    @SerialName("maximum_bit_depth") val maximumBitDepth: Int? = null,
    @SerialName("maximum_sampling_rate") val maximumSamplingRate: Double? = null,
    @SerialName("parental_warning") val parentalWarning: Boolean? = null,
    val isrc: String? = null,
    val performer: QobuzArtist? = null,
    val album: QobuzAlbum? = null,
) {
    /**
     * Qobuz separates track version markers (e.g. "Live", "Acoustic", "2015 Remaster")
     * into [version]. Combining them preserves [TrackMatcher]'s version-marker protection.
     */
    val fullTitle: String
        get() {
            val cleanTitle = title.trim()
            val cleanVersion = version?.trim().orEmpty()
            return if (cleanVersion.isNotEmpty() && !cleanTitle.contains(cleanVersion, ignoreCase = true)) {
                "$cleanTitle ($cleanVersion)"
            } else {
                cleanTitle
            }
        }

    val bestArtist: String
        get() = performer?.name?.takeIf { it.isNotBlank() }
            ?: album?.artist?.name?.takeIf { it.isNotBlank() }
            ?: ""

    val bestArtwork: String
        get() = album?.image?.large?.takeIf { it.isNotBlank() }
            ?: album?.image?.small?.takeIf { it.isNotBlank() }
            ?: album?.image?.thumbnail?.takeIf { it.isNotBlank() }
            ?: ""
}

@Serializable
data class QobuzArtist(
    val name: String = "",
)

@Serializable
data class QobuzAlbum(
    val title: String = "",
    val artist: QobuzArtist? = null,
    val image: QobuzImage? = null,
)

@Serializable
data class QobuzImage(
    val small: String? = null,
    val thumbnail: String? = null,
    val large: String? = null,
)

@Serializable
data class QobuzFileUrlResponse(
    @SerialName("track_id") val trackId: Long = 0L,
    val duration: Int = 0,
    val url: String = "",
    @SerialName("format_id") val formatId: Int = 0,
    @SerialName("mime_type") val mimeType: String? = null,
    @SerialName("sampling_rate") val samplingRateKhz: Double? = null,
    @SerialName("bit_depth") val bitDepth: Int? = null,
    val sample: Boolean = false,
    val restrictions: List<QobuzRestriction> = emptyList(),
) {
    val isPreviewOrRestricted: Boolean
        get() = sample || restrictions.any { restriction ->
            val code = restriction.code.orEmpty()
            code.contains("Sample", ignoreCase = true) ||
                code.contains("Restricted", ignoreCase = true) ||
                code.contains("Unavailable", ignoreCase = true)
        }
}

@Serializable
data class QobuzRestriction(
    val code: String? = null,
)
