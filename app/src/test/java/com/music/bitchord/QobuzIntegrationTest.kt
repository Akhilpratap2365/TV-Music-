package com.music.bitchord

import com.music.bitchord.auth.isQobuzGeoBlockedUrl
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.sources.MusicSource
import com.music.bitchord.data.sources.QobuzSource
import com.music.bitchord.data.sources.QobuzSource.Companion.toStreamFormat
import com.music.bitchord.data.sources.SourceHealth
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.SourceResolver
import com.music.bitchord.data.sources.SourceStream
import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.data.sources.StreamRequest
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.data.sources.qobuz.QobuzAlbum
import com.music.bitchord.data.sources.qobuz.QobuzAppCredentials
import com.music.bitchord.data.sources.qobuz.QobuzArtist
import com.music.bitchord.data.sources.qobuz.QobuzAuthException
import com.music.bitchord.data.sources.qobuz.QobuzBundleExtractor
import com.music.bitchord.data.sources.qobuz.QobuzClient
import com.music.bitchord.data.sources.qobuz.QobuzFileUrlResponse
import com.music.bitchord.data.sources.qobuz.QobuzGeoBlockedException
import com.music.bitchord.data.sources.qobuz.QobuzQualityTier
import com.music.bitchord.data.sources.qobuz.QobuzRestriction
import com.music.bitchord.data.sources.qobuz.QobuzTrack
import com.music.bitchord.playback.AudioCache
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

class QobuzIntegrationTest {

    @Test
    fun `bundle parser extracts app_id and decodes timezone secret`() {
        val expectedSecret = "0123456789abcdef0123456789abcdef"
        val encoded = Base64.getEncoder().encodeToString(expectedSecret.toByteArray(Charsets.UTF_8))
        val padding44 = "A".repeat(44)
        val combined = encoded + padding44
        val seed = combined.substring(0, 12)
        val info = combined.substring(12, 28)
        val extras = combined.substring(28)

        val bundleJs = """
            var x={production:{api:{appId:"950096963",appSecret:""}}};
            d.initialSeed("$seed",window.utimezone.berlin);
            {name:"Europe/Berlin",info:"$info",extras:"$extras"}
        """.trimIndent()

        val parsed = QobuzBundleExtractor.parseBundle(bundleJs)
        assertNotNull(parsed)
        assertEquals("950096963", parsed!!.first)
        assertEquals(listOf(expectedSecret), parsed.second)
    }

    @Test
    fun `request_sig computes deterministic lowercase MD5`() {
        val sig = QobuzBundleExtractor.signGetFileUrl(
            trackId = "5966783",
            formatId = 27,
            requestTs = "1700000000",
            appSecret = "secret123",
        )
        assertEquals(32, sig.length)
        assertEquals(
            QobuzBundleExtractor.md5Hex("trackgetFileUrlformat_id27intentstreamtrack_id59667831700000000secret123"),
            sig,
        )
    }

    @Test
    fun `geo-blocked URL detection flags unavailable redirects`() {
        assertTrue(isQobuzGeoBlockedUrl("https://www.qobuz.com/us-en/unavailable"))
        assertTrue(isQobuzGeoBlockedUrl("https://play.qobuz.com/country-not-supported"))
        assertFalse(isQobuzGeoBlockedUrl("https://play.qobuz.com/login"))
        assertFalse(isQobuzGeoBlockedUrl("https://play.qobuz.com/featured"))
    }

    @Test
    fun `bundle script regex matches alternate script attributes and quotes`() {
        assertEquals(
            "/resources/7.1.0-b012/bundle.js",
            QobuzBundleExtractor.findBundleScriptPath("""<script src="/resources/7.1.0-b012/bundle.js"></script>"""),
        )
        assertEquals(
            "/resources/8.0.0-abc/bundle.js",
            QobuzBundleExtractor.findBundleScriptPath("""<script type="text/javascript" defer src='/resources/8.0.0-abc/bundle.js'></script>"""),
        )
    }

    @Test
    fun `verifySecret status check accepts only 200, 401, and 402`() {
        assertTrue(QobuzBundleExtractor.isAcceptedVerifyStatus(200))
        assertTrue(QobuzBundleExtractor.isAcceptedVerifyStatus(401))
        assertTrue(QobuzBundleExtractor.isAcceptedVerifyStatus(402))
        assertFalse(QobuzBundleExtractor.isAcceptedVerifyStatus(400))
        assertFalse(QobuzBundleExtractor.isAcceptedVerifyStatus(403))
        assertFalse(QobuzBundleExtractor.isAcceptedVerifyStatus(429))
        assertFalse(QobuzBundleExtractor.isAcceptedVerifyStatus(451))
        assertFalse(QobuzBundleExtractor.isAcceptedVerifyStatus(500))
        assertFalse(QobuzBundleExtractor.isAcceptedVerifyStatus(503))
    }

    @Test
    fun `API error classifier detects geo-blocks without false positives`() {
        val wrongPwdBody = """{"status":"error","code":401,"message":"Invalid username or password"}"""
        val msg = com.music.bitchord.data.sources.qobuz.QobuzClient.parseApiErrorMessage(wrongPwdBody)
        assertEquals("Invalid username or password", msg)
        assertFalse(com.music.bitchord.data.sources.qobuz.QobuzClient.isGeoBlockedResponse(401, wrongPwdBody, msg))

        val bad400 = """{"status":"error","code":400,"message":"Invalid password"}"""
        val bad400Msg = com.music.bitchord.data.sources.qobuz.QobuzClient.parseApiErrorMessage(bad400)
        assertFalse(com.music.bitchord.data.sources.qobuz.QobuzClient.isGeoBlockedResponse(400, bad400, bad400Msg))

        val generic403 = """{"status":"error","code":403,"message":"Forbidden"}"""
        val generic403Msg = com.music.bitchord.data.sources.qobuz.QobuzClient.parseApiErrorMessage(generic403)
        assertFalse(com.music.bitchord.data.sources.qobuz.QobuzClient.isGeoBlockedResponse(403, generic403, generic403Msg))

        val geo403 = """{"status":"error","code":403,"message":"Qobuz is not available in your country."}"""
        val geo403Msg = com.music.bitchord.data.sources.qobuz.QobuzClient.parseApiErrorMessage(geo403)
        assertTrue(com.music.bitchord.data.sources.qobuz.QobuzClient.isGeoBlockedResponse(403, geo403, geo403Msg))
        assertTrue(com.music.bitchord.data.sources.qobuz.QobuzClient.isGeoBlockedResponse(451, "", null))
    }

    @Test
    fun `normalizeAuthToken strips quotes and rejects placeholders`() {
        val normalize = com.music.bitchord.data.sources.qobuz.QobuzClient::normalizeAuthToken
        assertEquals("abc123token", normalize("abc123token"))
        assertEquals("abc123token", normalize("  \"abc123token\"  "))
        assertEquals("abc123token", normalize("\"\\\"abc123token\\\"\""))
        assertEquals("abc123token", normalize("'abc123token'"))
        assertEquals(null, normalize(null))
        assertEquals(null, normalize(""))
        assertEquals(null, normalize("   "))
        assertEquals(null, normalize("null"))
        assertEquals(null, normalize("\"null\""))
        assertEquals(null, normalize("undefined"))
    }

    @Test
    fun `QobuzTrack merges title and version without duplicating`() {
        val remaster = QobuzTrack(
            id = 1L,
            title = "Take on Me",
            version = "2015 Remaster",
            performer = QobuzArtist("a-ha"),
            album = QobuzAlbum("Hunting High and Low", artist = QobuzArtist("Various Artists")),
        )
        assertEquals("Take on Me (2015 Remaster)", remaster.fullTitle)
        assertEquals("a-ha", remaster.bestArtist)

        val alreadyIncluded = QobuzTrack(
            id = 2L,
            title = "Take on Me (Live)",
            version = "Live",
        )
        assertEquals("Take on Me (Live)", alreadyIncluded.fullTitle)
    }

    @Test
    fun `QobuzFileUrlResponse converts sampling rate kHz to Hz and rejects previews`() {
        val hiRes = QobuzFileUrlResponse(
            trackId = 10L,
            duration = 225,
            url = "https://streaming-qobuz-std.akamaized.net/file.flac",
            formatId = 27,
            mimeType = "audio/flac",
            samplingRateKhz = 192.0,
            bitDepth = 24,
            sample = false,
        )
        val format = hiRes.toStreamFormat()
        assertEquals("flac", format.codec)
        assertEquals(24, format.bitDepth)
        assertEquals(192_000, format.sampleRateHz)
        assertEquals(true, format.isLossless)
        assertFalse(hiRes.isPreviewOrRestricted)

        val preview = hiRes.copy(sample = true)
        assertTrue(preview.isPreviewOrRestricted)

        val restricted = hiRes.copy(restrictions = listOf(QobuzRestriction("TrackRestrictedByRightHolders")))
        assertTrue(restricted.isPreviewOrRestricted)
    }

    @Test
    fun `quality tier fallback ladder steps down from requested tier`() {
        assertEquals(
            listOf(
                QobuzQualityTier.HI_RES_192,
                QobuzQualityTier.HI_RES_96,
                QobuzQualityTier.CD_LOSSLESS,
                QobuzQualityTier.MP3_320,
            ),
            QobuzQualityTier.fallbackLadder(QobuzQualityTier.HI_RES_192),
        )
        assertEquals(
            listOf(QobuzQualityTier.CD_LOSSLESS, QobuzQualityTier.MP3_320),
            QobuzQualityTier.fallbackLadder(QobuzQualityTier.CD_LOSSLESS),
        )
    }

    @Test
    fun `Qobuz ranks ahead of addons and wins even when an addon answers faster`() = runBlocking {
        assertTrue(SourceKind.QOBUZ.rank < SourceKind.ADDON.rank)

        val target = TrackMatcher.Target(title = "Dreams", artist = "Fleetwood Mac", durationSec = 257)
        val qobuz = FakeSource(
            configId = "qobuz-1",
            kind = SourceKind.QOBUZ,
            delayMs = 150L,
            stream = SourceStream(
                url = "https://streaming-qobuz-std.akamaized.net/dreams.flac",
                format = StreamFormat(codec = "flac", bitDepth = 24, sampleRateHz = 96_000),
                durationSec = 257,
            ),
        )
        val fastAddon = FakeSource(
            configId = "addon-1",
            kind = SourceKind.ADDON,
            delayMs = 10L,
            stream = SourceStream(
                url = "https://addon.example/dreams.flac",
                format = StreamFormat(codec = "flac", bitDepth = 16, sampleRateHz = 44_100),
                durationSec = 257,
            ),
        )

        val winner = SourceResolver.bestAcross(
            sources = listOf(qobuz, fastAddon),
            target = target,
            request = StreamRequest.Lossless,
            waitForAll = false,
            strictLength = true,
            requireSharedArtist = true,
        )
        assertNotNull(winner)
        assertEquals(SourceKind.QOBUZ, winner!!.first.kind)
        assertEquals(96_000, winner.second.format.sampleRateHz)
    }

    @Test
    fun `held addon answer wins immediately when Qobuz has no match`() = runBlocking {
        val target = TrackMatcher.Target(title = "Rare Track", artist = "Indie Artist", durationSec = 200)
        val qobuzMiss = FakeSource(
            configId = "qobuz-1",
            kind = SourceKind.QOBUZ,
            delayMs = 80L,
            stream = null,
        )
        val fastAddon = FakeSource(
            configId = "addon-1",
            kind = SourceKind.ADDON,
            delayMs = 10L,
            stream = SourceStream(
                url = "https://addon.example/rare.flac",
                format = StreamFormat(codec = "flac", bitDepth = 16, sampleRateHz = 44_100),
                durationSec = 200,
            ),
        )

        val winner = SourceResolver.bestAcross(
            sources = listOf(qobuzMiss, fastAddon),
            target = target,
            request = StreamRequest.Lossless,
            waitForAll = false,
            strictLength = true,
            requireSharedArtist = true,
        )
        assertNotNull(winner)
        assertEquals(SourceKind.ADDON, winner!!.first.kind)
    }

    @Test
    fun `waitForAll fast-exits when Qobuz returns lossless without waiting for slow addon`() = runBlocking {
        val previousAtmos = AppSettings.dolbyAtmos.value
        AppSettings.dolbyAtmos.value = false
        try {
            val target = TrackMatcher.Target(title = "Dreams", artist = "Fleetwood Mac", durationSec = 257)
            val qobuz = FakeSource(
                configId = "qobuz-1",
                kind = SourceKind.QOBUZ,
                delayMs = 40L,
                stream = SourceStream(
                    url = "https://streaming-qobuz-std.akamaized.net/dreams.flac",
                    format = StreamFormat(codec = "flac", bitDepth = 24, sampleRateHz = 96_000),
                    durationSec = 257,
                ),
            )
            val slowAddon = FakeSource(
                configId = "addon-slow",
                kind = SourceKind.ADDON,
                delayMs = 60_000L,
                stream = SourceStream(
                    url = "https://addon.example/dreams.flac",
                    format = StreamFormat(codec = "flac", bitDepth = 16, sampleRateHz = 44_100),
                    durationSec = 257,
                ),
            )

            val winner = SourceResolver.bestAcross(
                sources = listOf(qobuz, slowAddon),
                target = target,
                request = StreamRequest.Lossless,
                waitForAll = true,
                strictLength = true,
                requireSharedArtist = true,
            )

            assertNotNull(winner)
            assertEquals(SourceKind.QOBUZ, winner!!.first.kind)
            assertFalse("Slow addon should be cancelled instead of waited on", slowAddon.completed.get())
        } finally {
            AppSettings.dolbyAtmos.value = previousAtmos
        }
    }

    @Test
    fun `QobuzTrack toSong uses LOSSLESS tag so Hi-Res ranks ahead of CD and preserves explicit and isrc`() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val cd = json.decodeFromString(
            QobuzTrack.serializer(),
            """{"id":1,"title":"Dreams","duration":257,"parental_warning":false,"isrc":"USRH10400001","maximum_bit_depth":16,"maximum_sampling_rate":44.1,"performer":{"name":"Fleetwood Mac"}}""",
        )
        val hiRes = json.decodeFromString(
            QobuzTrack.serializer(),
            """{"id":2,"title":"Dreams","duration":257,"parental_warning":true,"isrc":"USRH10400002","hires":true,"maximum_bit_depth":24,"maximum_sampling_rate":96.0,"performer":{"name":"Fleetwood Mac"}}""",
        )

        assertEquals(false, cd.parentalWarning)
        assertEquals("USRH10400001", cd.isrc)
        assertEquals(true, hiRes.parentalWarning)
        assertEquals("USRH10400002", hiRes.isrc)

        val cdSong = with(QobuzSource) { cd.toSong("qobuz-1") }
        val hiResSong = with(QobuzSource) { hiRes.toSong("qobuz-1") }

        assertEquals(com.music.bitchord.data.sources.ModuleSource.LOSSLESS, cdSong.sourceQuality)
        assertEquals(com.music.bitchord.data.sources.ModuleSource.LOSSLESS, hiResSong.sourceQuality)
        assertFalse(cdSong.sourceHiRes)
        assertTrue(hiResSong.sourceHiRes)
        assertEquals(false, cdSong.isExplicit)
        assertEquals(true, hiResSong.isExplicit)

        val target = TrackMatcher.Target(title = "Dreams", artist = "Fleetwood Mac", durationSec = 257)
        val ordered = SourceResolver.preferred(listOf(cdSong, hiResSong), target, wantsLossless = true)
        assertEquals(hiResSong.videoId, ordered.first().videoId)
    }

    @Test
    fun `AudioCache gates Origin QOBUZ on qobuzEnabled flag`() {
        assertTrue(
            AudioCache.isAllowedCachedOrigin(
                origin = AudioCache.Origin.QOBUZ,
                jioSaavnEnabled = false,
                allowOther = false,
                qobuzEnabled = true,
            ),
        )
        assertFalse(
            AudioCache.isAllowedCachedOrigin(
                origin = AudioCache.Origin.QOBUZ,
                jioSaavnEnabled = true,
                allowOther = true,
                qobuzEnabled = false,
            ),
        )
    }

    @Test
    fun `verifySession classifies 5xx as IOException, 401 and 403 as AuthException, and propagates geo-block`() =
        runBlocking {
            fun clientReturning(code: Int, body: String): QobuzClient {
                val http = OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(code)
                            .message("stub")
                            .body(body.toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    .build()
                return QobuzClient(
                    httpClient = http,
                    appCredentialsProvider = { QobuzAppCredentials("950096963", "0123456789abcdef0123456789abcdef") },
                    saveAppCredentials = {},
                )
            }

            val token = "valid_qobuz_token_1234567890"
            val outageClient = clientReturning(503, """{"message":"Service temporarily unavailable"}""")
            try {
                outageClient.verifySession(userAuthToken = token, customAppId = "950096963")
                fail("Expected IOException for HTTP 503")
            } catch (_: IOException) {
                // Expected transient outage classification
            } finally {
                outageClient.release()
            }

            val rejectedClient = clientReturning(401, """{"message":"Invalid user_auth_token"}""")
            try {
                rejectedClient.verifySession(userAuthToken = token, customAppId = "950096963")
                fail("Expected QobuzAuthException for HTTP 401")
            } catch (_: QobuzAuthException) {
                // Expected auth rejection
            } finally {
                rejectedClient.release()
            }

            val geoClient = QobuzClient(
                httpClient = OkHttpClient(),
                appCredentialsProvider = { null },
                saveAppCredentials = {},
                bundleExtractor = { throw QobuzGeoBlockedException("Blocked in region") },
            )
            try {
                geoClient.verifySession(userAuthToken = token)
                fail("Expected QobuzGeoBlockedException to propagate from bundleExtractor")
            } catch (_: QobuzGeoBlockedException) {
                // Expected geo-block propagation
            } finally {
                geoClient.release()
            }
        }

    private class FakeSource(
        override val configId: String,
        override val kind: SourceKind,
        private val delayMs: Long,
        private val stream: SourceStream?,
    ) : MusicSource {
        val completed = AtomicBoolean(false)
        override val displayName: String = kind.label
        override suspend fun health(): SourceHealth = SourceHealth.Ok()

        override suspend fun search(
            query: String,
            limit: Int,
            waitForAll: Boolean,
            request: StreamRequest?,
        ): List<Song> {
            delay(delayMs)
            completed.set(true)
            if (stream == null) return emptyList()
            val dur = stream.durationSec ?: 200
            return listOf(
                Song(
                    videoId = SourceRegistry.trackKey(configId, "track-1"),
                    title = if (query.contains("Rare", ignoreCase = true)) "Rare Track" else "Dreams",
                    artist = if (query.contains("Rare", ignoreCase = true)) "Indie Artist" else "Fleetwood Mac",
                    thumbnailUrl = "",
                    durationText = "${dur / 60}:${"%02d".format(dur % 60)}",
                    fromAutoplay = false,
                ),
            )
        }

        override suspend fun stream(trackId: String, request: StreamRequest): SourceStream? = stream
    }
}
