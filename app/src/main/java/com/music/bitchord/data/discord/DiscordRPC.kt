package com.music.bitchord.data.discord

import android.content.Context
import com.music.bitchord.R
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.data.model.durationMillis
import com.my.kizzy.gateway.entities.Properties
import com.my.kizzy.rpc.DiscordTokenRefreshResult
import com.my.kizzy.rpc.KizzyRPC
import com.my.kizzy.rpc.RpcImage
import com.my.kizzy.rpc.UserInfo
import kotlinx.coroutines.CancellationException
import java.net.URI
import java.util.Locale

/**
 * Publishes what's playing to Discord as a Rich Presence activity.
 *
 * This talks to Discord as a *user*, over the same gateway its own client
 * uses — there is no official API for a third-party app to set a user's
 * presence, so the token in [token] is the account's own bearer token and the
 * socket identifies itself as Discord Android (see [SuperProperties]). That is
 * the only way this feature can exist, and it is why the settings screen warns
 * about it before asking for a login.
 *
 * The presence Discord renders from one [updateSong] call:
 *
 * ```
 *   Listening to ReChord          <- activityName, or the app's own name
 *   ┌────┐  Song title             <- details
 *   │art │  Artist                 <- state
 *   └────┘  Hi-Res Lossless · FLAC · 4608 kbps · 24-bit · 96 kHz
 *           ▁▁▁▁▁▁ 1:04 / 3:47     <- from the timestamps
 *   [ Listen on YouTube Music ]    <- button 1
 *   [ Visit ReChord           ]   <- button 2
 * ```
 */
class DiscordRPC(
    val context: Context,
    token: String,
    useOAuthBearer: Boolean = false,
    tokenProvider: (suspend () -> String)? = null,
    onRefreshToken: (suspend (failedToken: String) -> DiscordTokenRefreshResult)? = null,
    onUserReady: ((UserInfo) -> Unit)? = null,
    onAuthFailed: (() -> Unit)? = null,
) : KizzyRPC(
    token = token,
    os = "Android",
    browser = "Discord Android",
    device = if (useOAuthBearer) DiscordApplication.ID else SuperProperties.device,
    userAgent = SuperProperties.userAgent,
    superPropertiesBase64 = if (useOAuthBearer) null else SuperProperties.superPropertiesBase64,
    properties = if (useOAuthBearer) {
        Properties(
            os = "Android",
            browser = "Discord Android",
            device = DiscordApplication.ID,
        )
    } else {
        SuperProperties.gatewayProperties
    },
    useOAuthBearer = useOAuthBearer,
    tokenProvider = tokenProvider,
    onRefreshToken = onRefreshToken,
    onUserReady = onUserReady,
    onAuthFailed = onAuthFailed,
    onDiagnosticLog = { TrackLog.d("Discord", it, about = null) },
) {
    /**
     * Pushes [song] to Discord as the current activity.
     *
     * [currentPlaybackTimeMillis] and [durationMillis] are turned into a
     * start/end timestamp pair rather than a progress value, because Discord
     * counts the bar down on its own clock from those two instants. So a
     * presence set once stays correct for the rest of the track, and the only
     * reason to send another is that something about the track *changed* —
     * which is also why [playbackSpeed] has to be divided out of both: at 1.5x
     * the wall-clock time left is not the media time left, and a presence that
     * ignored it would finish its countdown while the song was still playing.
     */
    suspend fun updateSong(
        song: Song,
        currentPlaybackTimeMillis: Long,
        durationMillis: Long,
        playbackSpeed: Float = 1.0f,
        useDetails: Boolean = false,
        status: String = "online",
        button1Text: String = "",
        button1Visible: Boolean = true,
        button2Text: String = "",
        button2Visible: Boolean = true,
        activityType: String = "listening",
        activityName: String = "",
        audioQuality: String? = null,
        artworkSource: String = DiscordArtworkSource.AUTO.value,
    ) = runCatching {
        val currentTime = System.currentTimeMillis()
        val safeSpeed = if (playbackSpeed.isFinite() && playbackSpeed > 0f) playbackSpeed else 1.0f
        val (calculatedStartTime, calculatedEndTime) = computeTimestamps(
            nowMs = currentTime,
            positionMs = currentPlaybackTimeMillis,
            durationMs = durationMillis,
            songDurationMs = song.durationMillis(),
            playbackSpeed = safeSpeed,
        )

        val songTitleWithRate = if (safeSpeed != 1.0f) {
            "${song.title} [${String.format(Locale.ROOT, "%.2fx", safeSpeed)}]"
        } else {
            song.title
        }

        val trackUrl = watchUrl(song)
        val buttonsList = mutableListOf<Pair<String, String>>()
        if (button1Visible && trackUrl != null) {
            val resolvedText = sanitizeButtonLabel(
                resolveVariables(button1Text.ifEmpty { DEFAULT_BUTTON_1 }, song),
                DEFAULT_BUTTON_1,
            )
            buttonsList.add(resolvedText to trackUrl)
        }
        if (button2Visible) {
            val resolvedText = sanitizeButtonLabel(
                resolveVariables(button2Text.ifEmpty { DEFAULT_BUTTON_2 }, song),
                DEFAULT_BUTTON_2,
            )
            buttonsList.add(resolvedText to PROJECT_URL)
        }

        val type = when (activityType) {
            "playing" -> Type.PLAYING
            "watching" -> Type.WATCHING
            "competing" -> Type.COMPETING
            else -> Type.LISTENING
        }

        val name = sanitizeActivityName(activityName, appName())
        val details = sanitizePresenceField(songTitleWithRate)
        val state = sanitizePresenceField(song.artist)

        // Never leak a personal Jellyfin server hostname/artwork URL to Discord.
        val primaryArtworkUrl = if (song.videoId.startsWith("jellyfin:")) {
            null
        } else {
            song.artworkAt(ART_PX)
                ?.let(::normalizeArtworkUrlForDiscord)
                ?.takeIf(::isPublicHttpUrl)
        }
        val ytFallbackUrl = if (primaryArtworkUrl != null && isYouTubeVideoId(song.videoId)) {
            "https://i.ytimg.com/vi/${song.videoId}/hqdefault.jpg"
        } else {
            null
        }
        val eagerCandidates = listOfNotNull(primaryArtworkUrl, ytFallbackUrl).distinct()
        val parsedArtworkSource = DiscordArtworkSource.fromValue(artworkSource)
        val largeImage = RpcImage.FallbackExternalImages(
            candidates = eagerCandidates,
            lazyFallbacks = {
                listOfNotNull(
                    DiscordArtworkLookup.resolve(song, parsedArtworkSource)
                        ?.takeIf(::isPublicHttpUrl),
                )
            },
        )

        setActivity(
            name = name,
            details = details,
            state = state,
            detailsUrl = trackUrl,
            // Asked for at a size Discord's own card actually draws — the row
            // thumbnail our lists use is 160px and reads soft blown up to the
            // 96dp sleeve in a presence card.
            //
            // Local, SMB, WebDAV, LAN, and downloaded tracks — as well as
            // primary URLs Discord's media proxy rejects — fall back through
            // YouTube JPEG and [DiscordArtworkLookup]; if that is off or finds
            // no confident match, Discord draws ReChord's own application icon.
            largeImage = largeImage,
            smallImage = null,
            // The card's optional third information line. Kept absent for
            // ordinary lossy streams so Discord only calls attention to a
            // measured premium format.
            largeText = sanitizePresenceField(audioQuality),
            smallText = null,
            buttons = if (buttonsList.isNotEmpty()) buttonsList else null,
            type = type,
            statusDisplayType = if (useDetails) StatusDisplayType.DETAILS else StatusDisplayType.STATE,
            since = currentTime,
            startTime = calculatedStartTime,
            endTime = calculatedEndTime,
            applicationId = DiscordApplication.ID,
            status = status,
        )
    }.onFailure { if (it is CancellationException) throw it }

    /**
     * The name Discord puts after "Listening to". Taken from the app's own
     * label so it tracks a rename, with the dev/preview flavor's suffix dropped —
     * a side-by-side preview install should still look like ReChord to everyone
     * else on Discord.
     */
    private fun appName(): String =
        context.getString(R.string.app_name)
            .removeSuffix(" Preview")
            .removeSuffix(" Dev")

    companion object {
        const val PROJECT_URL = "https://github.com/dabestakoh/ReChord"

        const val DEFAULT_BUTTON_1 = "Listen on YouTube Music"
        const val DEFAULT_BUTTON_2 = "Visit ReChord"

        /** Discord draws the sleeve at roughly 96dp; 480px covers it on any density. */
        private const val ART_PX = 480
        private const val DISCORD_TEXT_LIMIT = 128
        private const val DISCORD_BUTTON_LIMIT = 32
        private val YOUTUBE_VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
        private val YT_VI_WEBP_REGEX = Regex(
            """^https?://i\d*\.ytimg\.com/vi_webp/([A-Za-z0-9_-]{11})/[^?]+(?:\?.*)?$""",
            RegexOption.IGNORE_CASE,
        )
        private val IPV4_REGEX = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

        fun isYouTubeVideoId(videoId: String): Boolean =
            YOUTUBE_VIDEO_ID_REGEX.matches(videoId)

        fun watchUrl(song: Song): String? =
            song.videoId.takeIf(::isYouTubeVideoId)?.let { "https://music.youtube.com/watch?v=$it" }

        /**
         * Resolves template variables in text.
         * Supported: {song_name}, {artist_name}, {album_name}
         */
        fun resolveVariables(text: String, song: Song): String {
            return text
                .replace("{song_name}", song.title)
                .replace("{artist_name}", song.artist)
                .replace("{album_name}", song.albumName ?: "")
        }

        internal fun sanitizeActivityName(raw: String, fallback: String): String =
            raw.trim().ifEmpty { fallback }.take(DISCORD_TEXT_LIMIT).trimEnd().ifEmpty { fallback.take(DISCORD_TEXT_LIMIT) }

        /**
         * Discord requires `details` and `state` to be 2..128 chars when present;
         * blank strings or strings >128 chars can cause the gateway to drop the
         * entire presence update.
         */
        internal fun sanitizePresenceField(raw: String?): String? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val clamped = trimmed.take(DISCORD_TEXT_LIMIT).trimEnd()
            return when {
                clamped.isEmpty() -> null
                clamped.length == 1 -> "$clamped\u200B"
                else -> clamped
            }
        }

        internal fun sanitizeButtonLabel(raw: String, fallback: String): String =
            raw.trim().ifEmpty { fallback }.take(DISCORD_BUTTON_LIMIT).trimEnd().ifEmpty { fallback.take(DISCORD_BUTTON_LIMIT) }

        internal fun computeTimestamps(
            nowMs: Long,
            positionMs: Long,
            durationMs: Long,
            songDurationMs: Long,
            playbackSpeed: Float,
        ): Pair<Long, Long?> {
            val safeSpeed = if (playbackSpeed.isFinite() && playbackSpeed > 0f) playbackSpeed else 1.0f
            val effectiveDuration = durationMs.takeIf { it > 0L } ?: songDurationMs.takeIf { it > 0L } ?: 0L
            val safePosition = if (effectiveDuration > 0L) {
                positionMs.coerceIn(0L, effectiveDuration)
            } else {
                positionMs.coerceAtLeast(0L)
            }
            val startTime = nowMs - (safePosition / safeSpeed).toLong()
            val endTime = if (effectiveDuration > 0L) {
                nowMs + ((effectiveDuration - safePosition) / safeSpeed).toLong()
            } else {
                null
            }
            return startTime to endTime
        }

        internal fun normalizeArtworkUrlForDiscord(url: String): String {
            val ytFallback = com.music.bitchord.data.model.youTubeThumbnailFallback(url) ?: url
            val webpMatch = YT_VI_WEBP_REGEX.matchEntire(ytFallback)
            return if (webpMatch != null) {
                "https://i.ytimg.com/vi/${webpMatch.groupValues[1]}/hqdefault.jpg"
            } else {
                ytFallback
            }
        }

        /**
         * Rejects loopback, private LAN, and link-local HTTP URLs (such as
         * local WebDAV/Navidrome servers) that Discord's cloud proxy can never
         * fetch, so those tracks fall through to [DiscordArtworkLookup].
         */
        internal fun isPublicHttpUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) {
                return false
            }
            val host = runCatching { URI(url).host }.getOrNull()
                ?.lowercase(Locale.ROOT)
                ?.trim('[', ']')
                ?.takeIf { it.isNotBlank() }
                ?: return false
            if (host == "localhost" ||
                host.endsWith(".localhost") ||
                host.endsWith(".local") ||
                host.endsWith(".internal") ||
                host == "::1" ||
                host == "0:0:0:0:0:0:0:1"
            ) {
                return false
            }
            if (':' in host) {
                // IPv6 link-local (fe80::/10) or unique local (fc00::/7).
                val firstHextet = host.substringBefore(':').toIntOrNull(16) ?: return false
                if (firstHextet in 0xFE80..0xFEBF || firstHextet in 0xFC00..0xFDFF || firstHextet == 0) {
                    return false
                }
                return true
            }
            val ipv4 = IPV4_REGEX.matchEntire(host)
            if (ipv4 != null) {
                val a = ipv4.groupValues[1].toIntOrNull() ?: return false
                val b = ipv4.groupValues[2].toIntOrNull() ?: return false
                val c = ipv4.groupValues[3].toIntOrNull() ?: return false
                val d = ipv4.groupValues[4].toIntOrNull() ?: return false
                if (a > 255 || b > 255 || c > 255 || d > 255) return false
                return when {
                    a == 0 || a == 10 || a == 127 -> false
                    a == 169 && b == 254 -> false
                    a == 172 && b in 16..31 -> false
                    a == 192 && b == 168 -> false
                    a == 100 && b in 64..127 -> false
                    else -> true
                }
            }
            return '.' in host
        }
    }
}
