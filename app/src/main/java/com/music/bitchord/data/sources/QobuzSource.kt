package com.music.bitchord.data.sources

import com.music.bitchord.auth.QobuzAuth
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.sources.addon.AddonQualityOption
import com.music.bitchord.data.sources.qobuz.QobuzAuthException
import com.music.bitchord.data.sources.qobuz.QobuzClient
import com.music.bitchord.data.sources.qobuz.QobuzFileUrlResponse
import com.music.bitchord.data.sources.qobuz.QobuzGeoBlockedException
import com.music.bitchord.data.sources.qobuz.QobuzQualityTier
import com.music.bitchord.data.sources.qobuz.QobuzTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.Locale
import kotlin.math.roundToInt

/**
 * First-party [MusicSource] backed by the user's own Qobuz account.
 *
 * Ranks ahead of configured addons ([SourceKind.QOBUZ], rank `-1`) so signed-in
 * listeners stream directly from Qobuz at maximum quality (up to 24-bit/192 kHz
 * Hi-Res FLAC), falling back seamlessly to addons → JioSaavn → YouTube when a
 * track is unavailable or preview-only.
 */
class QobuzSource(
    override val config: SourceConfig,
    private val client: QobuzClient = QobuzClient(),
) : MusicSource, SourceRegistry.ConfigBacked {

    override val configId: String get() = config.id
    override val kind: SourceKind get() = SourceKind.QOBUZ
    override val displayName: String get() = config.label.ifBlank { SourceKind.QOBUZ.label }

    private val trackCache = Collections.synchronizedMap(
        object : LinkedHashMap<String, QobuzTrack>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<String, QobuzTrack>) = size > MAX_CACHED_TRACKS
        },
    )

    override suspend fun health(): SourceHealth = withContext(Dispatchers.IO) {
        val token = QobuzAuth.userAuthToken
        if (token.isNullOrBlank()) {
            return@withContext SourceHealth.Rejected("Not signed in")
        }
        try {
            val user = client.verifySession(
                userAuthToken = token,
                userId = QobuzAuth.state.value.userId,
            )
            QobuzAuth.updateProfile(
                userId = user.id.takeIf { it > 0L }?.toString(),
                displayName = user.bestName,
                subscriptionLabel = user.subscriptionLabel,
                canStream = user.canStreamFullTracks,
            )
            if (!user.canStreamFullTracks) {
                return@withContext SourceHealth.Rejected(
                    "Signed in (${user.bestName}) · No active streaming subscription (30s previews skipped)",
                )
            }
            val detail = listOfNotNull(
                user.bestName,
                user.subscriptionLabel,
            ).joinToString(" · ")
            SourceHealth.Ok(detail.ifBlank { null })
        } catch (e: CancellationException) {
            throw e
        } catch (e: QobuzAuthException) {
            SourceHealth.Rejected(e.message ?: "Qobuz session expired — sign in again")
        } catch (e: QobuzGeoBlockedException) {
            SourceHealth.Unreachable(e.message ?: "Unavailable in this region (VPN may be required)")
        } catch (e: Exception) {
            TrackLog.w(TAG, "Qobuz health check failed: ${e.message}")
            SourceHealth.Unreachable(e.message ?: "Could not reach Qobuz")
        }
    }

    override suspend fun search(
        query: String,
        limit: Int,
        waitForAll: Boolean,
        request: StreamRequest?,
    ): List<Song> = withContext(Dispatchers.IO) {
        if (query.isBlank() || !QobuzAuth.isSignedIn) return@withContext emptyList()
        val tracks = try {
            client.searchTracks(query, limit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TrackLog.w(TAG, "Qobuz search failed: ${e.message}")
            return@withContext emptyList()
        }
        tracks.asSequence()
            .filter { it.id > 0L && it.title.isNotBlank() && it.streamable }
            .take(limit)
            .map { track ->
                val trackId = track.id.toString()
                trackCache[trackId] = track
                track.toSong(config.id)
            }
            .toList()
    }

    override suspend fun stream(trackId: String, request: StreamRequest): SourceStream? = withContext(Dispatchers.IO) {
        if (trackId.isBlank() || !QobuzAuth.isSignedIn) return@withContext null
        val requestedTier = resolveTier(request, config.pickedQuality)
        val fileUrl = try {
            client.getTrackFileUrl(trackId, requestedTier)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TrackLog.w(TAG, "Qobuz stream failed for $trackId: ${e.message}")
            return@withContext null
        } ?: return@withContext null

        val format = fileUrl.toStreamFormat()
        val belowRequest = request is StreamRequest.Lossless && format.isLossless != true
        val durationSec = fileUrl.duration.takeIf { it > 0 } ?: trackCache[trackId]?.duration?.takeIf { it > 0 }
        SourceStream(
            url = fileUrl.url,
            format = format,
            belowRequest = belowRequest,
            durationSec = durationSec,
        )
    }

    fun clearCompletedCalls() = client.clearCompletedCalls()

    fun trimMemory() {
        trackCache.clear()
        client.trimMemory()
    }

    fun release() {
        trackCache.clear()
        client.release()
    }

    companion object {
        private const val TAG = "BitChord"
        private const val MAX_CACHED_TRACKS = 256

        val QUALITY_OPTIONS: List<AddonQualityOption> = QobuzQualityTier.entries.map { tier ->
            AddonQualityOption(value = tier.optionValue, label = tier.label)
        }

        internal fun resolveTier(request: StreamRequest, pickedQuality: String?): QobuzQualityTier {
            val picked = QobuzQualityTier.fromOptionValue(pickedQuality)
            return when (request) {
                is StreamRequest.Lossless -> picked
                is StreamRequest.Best -> QobuzQualityTier.MP3_320
                is StreamRequest.Capped -> QobuzQualityTier.MP3_320
            }
        }

        internal fun QobuzTrack.toSong(configId: String): Song {
            val isHiRes = hiresStreamable || hires || (maximumBitDepth ?: 0) >= 24 || (maximumSamplingRate ?: 0.0) > 48.0
            return Song(
                videoId = SourceRegistry.trackKey(configId, id.toString()),
                title = fullTitle,
                artist = bestArtist,
                albumName = album?.title?.takeIf { it.isNotBlank() },
                thumbnailUrl = bestArtwork,
                durationText = duration.takeIf { it > 0 }?.let {
                    "${it / 60}:${"%02d".format(Locale.ROOT, it % 60)}"
                },
                isExplicit = parentalWarning,
                sourceQuality = ModuleSource.LOSSLESS,
                sourceHiRes = isHiRes,
            )
        }

        internal fun QobuzFileUrlResponse.toStreamFormat(): StreamFormat {
            val codec = when {
                formatId == QobuzQualityTier.MP3_320.formatId -> "mp3"
                mimeType?.contains("flac", ignoreCase = true) == true -> "flac"
                mimeType?.contains("mpeg", ignoreCase = true) == true -> "mp3"
                formatId in setOf(6, 7, 27) -> "flac"
                else -> null
            }
            // Qobuz reports sampling_rate in kHz (e.g. 192.0, 96.0, 44.1); StreamFormat expects Hz.
            val sampleRateHz = samplingRateKhz?.takeIf { it > 0.0 }?.let { (it * 1000.0).roundToInt() }
            val resolvedBitDepth = bitDepth?.takeIf { it > 0 } ?: when (formatId) {
                27, 7 -> 24
                6 -> 16
                else -> null
            }
            val kbps = if (codec == "mp3") 320 else null
            return StreamFormat(
                codec = codec,
                kbps = kbps,
                sampleRateHz = sampleRateHz,
                bitDepth = if (codec == "flac") resolvedBitDepth else null,
                kbpsInferred = codec == "mp3",
            )
        }
    }
}
