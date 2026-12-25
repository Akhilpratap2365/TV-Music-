package com.my.kizzy.rpc

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RpcImageTest {

    @Before
    fun setUp() {
        ArtworkCache.clear()
    }

    @Test
    fun externalImage_returnsNullInsteadOfRawHttpUrlWhenMirrorFails() = runBlocking {
        val url = "https://yt3.googleusercontent.com/test-cover=w480-h480-l90-rj"
        val resolved = RpcImage.ExternalImage(url).resolveImage { null }
        assertNull(resolved)
    }

    @Test
    fun externalImage_doesNotCacheNullFailureAndRetriesOnNextPush() = runBlocking {
        val url = "https://yt3.googleusercontent.com/retry-cover=w480-h480-l90-rj"
        var calls = 0

        val first = RpcImage.ExternalImage(url).resolveImage {
            calls++
            null
        }
        assertNull(first)
        assertEquals(1, calls)

        val second = RpcImage.ExternalImage(url).resolveImage {
            calls++
            "mp:external/abc123/https/yt3.googleusercontent.com/retry-cover"
        }
        assertEquals("mp:external/abc123/https/yt3.googleusercontent.com/retry-cover", second)
        assertEquals(2, calls)

        // Third call hits cache without invoking resolver again.
        val third = RpcImage.ExternalImage(url).resolveImage {
            calls++
            "mp:external/should-not-be-called"
        }
        assertEquals("mp:external/abc123/https/yt3.googleusercontent.com/retry-cover", third)
        assertEquals(2, calls)
    }

    @Test
    fun trimArtworkCache_evictsCachedAsset() = runBlocking {
        val url = "https://example.com/clear-me.jpg"
        var calls = 0
        RpcImage.ExternalImage(url).resolveImage {
            calls++
            "mp:external/v1"
        }
        KizzyRPC.trimArtworkCache()
        val afterClear = RpcImage.ExternalImage(url).resolveImage {
            calls++
            "mp:external/v2"
        }
        assertEquals("mp:external/v2", afterClear)
        assertEquals(2, calls)
    }

    @Test
    fun fallbackExternalImages_usesSecondaryAndLazyFallbackOnlyWhenEarlierFail() = runBlocking {
        var lazyCalled = false
        val primarySuccess = RpcImage.FallbackExternalImages(
            candidates = listOf("https://cdn.example/1.jpg", "https://cdn.example/2.jpg"),
            lazyFallbacks = {
                lazyCalled = true
                listOf("https://cdn.example/3.jpg")
            },
        ).resolveImage { url -> if (url.endsWith("1.jpg")) "mp:external/first" else null }
        assertEquals("mp:external/first", primarySuccess)
        assertFalse(lazyCalled)

        val lazySuccess = RpcImage.FallbackExternalImages(
            candidates = listOf("https://cdn.example/fail1.jpg"),
            lazyFallbacks = {
                lazyCalled = true
                listOf("https://cdn.example/fallback.jpg")
            },
        ).resolveImage { url -> if (url.endsWith("fallback.jpg")) "mp:external/lazy" else null }
        assertEquals("mp:external/lazy", lazySuccess)
        assertTrue(lazyCalled)
    }

    @Test
    fun normalizeExternalAssetPath_avoidsDoublePrefixAndRejectsHttpUrls() {
        assertEquals("mp:external/abc/https/example.com/a.jpg", normalizeExternalAssetPath("external/abc/https/example.com/a.jpg"))
        assertEquals("mp:external/abc/https/example.com/a.jpg", normalizeExternalAssetPath("mp:external/abc/https/example.com/a.jpg"))
        assertNull(normalizeExternalAssetPath("https://example.com/raw.jpg"))
        assertNull(normalizeExternalAssetPath("   "))
        assertNull(normalizeExternalAssetPath("mp:" + "a".repeat(MAX_ASSET_IMAGE_LENGTH)))
        assertEquals(
            "mp:" + "a".repeat(MAX_ASSET_IMAGE_LENGTH - 3),
            normalizeExternalAssetPath("mp:" + "a".repeat(MAX_ASSET_IMAGE_LENGTH - 3)),
        )
    }

    @Test
    fun fetchExternalAsset_retriesAfterHttp429AndReturnsAsset() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .addHeader("Retry-After", "0.1")
                .setBody("""{"retry_after":0.1}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""[{"external_asset_path":"external/hash123/https/i.ytimg.com/vi/abc/hqdefault.jpg"}]"""),
        )
        server.start()
        val client = HttpClient(OkHttp)
        try {
            val result = fetchExternalAsset(
                client = client,
                applicationId = "1581905664471732328",
                token = "test-token",
                imageUrl = "https://i.ytimg.com/vi/abc/hqdefault.jpg",
                endpointUrl = server.url("/external-assets").toString(),
            )
            assertEquals("mp:external/hash123/https/i.ytimg.com/vi/abc/hqdefault.jpg", result)
            assertEquals(2, server.requestCount)
            val firstReq = server.takeRequest()
            assertEquals("Discord-Android/314013;RNA", firstReq.getHeader("User-Agent"))
            assertNull("Native Android request must not send browser Origin", firstReq.getHeader("Origin"))
            assertNull("Native Android request must not send browser Referer", firstReq.getHeader("Referer"))
        } finally {
            client.close()
            server.shutdown()
        }
    }

    @Test
    fun fetchExternalAsset_bearerModeSendsJsonAndRefreshesOnceOnHttp401() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"code":0,"message":"401: Unauthorized"}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""[{"external_asset_path":"external/fresh999/https/is1-ssl.mzstatic.com/art.jpg"}]"""),
        )
        server.start()
        val client = HttpClient(OkHttp)
        var refreshCalledWith: String? = null
        try {
            val result = fetchExternalAsset(
                client = client,
                applicationId = "1581905664471732328",
                token = "expired-oauth-token",
                imageUrl = "https://is1-ssl.mzstatic.com/art.jpg",
                isBearerToken = true,
                onUnauthorizedRefresh = { failed ->
                    refreshCalledWith = failed
                    DiscordTokenRefreshResult.Refreshed("fresh-oauth-token")
                },
                endpointUrl = server.url("/external-assets").toString(),
            )
            assertEquals("mp:external/fresh999/https/is1-ssl.mzstatic.com/art.jpg", result)
            assertEquals("expired-oauth-token", refreshCalledWith)
            assertEquals(2, server.requestCount)

            val firstReq = server.takeRequest()
            assertEquals("Bearer expired-oauth-token", firstReq.getHeader("Authorization"))
            assertTrue(firstReq.getHeader("Content-Type").orEmpty().startsWith("application/json"))

            val secondReq = server.takeRequest()
            assertEquals("Bearer fresh-oauth-token", secondReq.getHeader("Authorization"))
        } finally {
            client.close()
            server.shutdown()
        }
    }
}
