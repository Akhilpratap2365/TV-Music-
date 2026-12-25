package com.music.bitchord

import com.music.bitchord.data.jellyfin.JellyfinAuth
import com.music.bitchord.data.jellyfin.JellyfinConfig
import com.music.bitchord.data.jellyfin.updateFromUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinConfigTest {

    @Test
    fun normalizeUrl_addsHttpsAndTrimsTrailingSlash() {
        assertEquals("https://music.example.com", JellyfinConfig.normalizeUrl("music.example.com/"))
        assertEquals("http://192.168.1.5:8096", JellyfinConfig.normalizeUrl(" http://192.168.1.5:8096/// "))
        assertEquals("", JellyfinConfig.normalizeUrl("   "))
    }

    @Test
    fun cleartextRefusal_blocksHttpWhenDisallowed() {
        assertNotNull(JellyfinConfig.cleartextRefusal("http://192.168.1.5:8096", cleartextAllowed = false))
        assertNull(JellyfinConfig.cleartextRefusal("http://192.168.1.5:8096", cleartextAllowed = true))
        assertNull(JellyfinConfig.cleartextRefusal("https://music.example.com", cleartextAllowed = false))
    }

    @Test
    fun hostPortOf_usesDefaultPortsWhenOmitted() {
        assertEquals("music.example.com" to 443, JellyfinConfig.hostPortOf("https://music.example.com"))
        assertEquals("192.168.1.5" to 80, JellyfinConfig.hostPortOf("http://192.168.1.5"))
        assertEquals("192.168.1.5" to 8096, JellyfinConfig.hostPortOf("http://192.168.1.5:8096/jf"))
        assertEquals("::1" to 8096, JellyfinConfig.hostPortOf("http://[::1]:8096"))
        assertNull(JellyfinConfig.hostPortOf("not a valid url"))
    }

    @Test
    fun jellyfinAuth_scopesBySchemeHostAndPort() {
        JellyfinAuth.updateFromUrl("https://nas.example.com:8096", token = "secret-tok", userId = "user-1")
        assertTrue(JellyfinAuth.shouldAuthorize("nas.example.com", 8096, requestIsHttps = true))
        assertFalse(JellyfinAuth.shouldAuthorize("nas.example.com", 8096, requestIsHttps = false))
        assertFalse(JellyfinAuth.shouldAuthorize("nas.example.com", 8097, requestIsHttps = true))
        assertFalse(JellyfinAuth.shouldAuthorize("other.example.com", 8096, requestIsHttps = true))

        assertEquals("https://nas.example.com:8096", JellyfinConfig.originOf("https://nas.example.com:8096/jf"))
        assertEquals("http://nas.example.com:8096", JellyfinConfig.originOf("http://nas.example.com:8096/jf"))

        JellyfinAuth.updateFromUrl("", token = null, userId = null)
        assertFalse(JellyfinAuth.shouldAuthorize("nas.example.com", 8096, requestIsHttps = true))
    }

    @Test
    fun streamAndImageUrls_neverContainCredentials() {
        val stream = JellyfinConfig.streamUrl("http://192.168.1.5:8096/", "item-123", "FLAC")
        assertEquals("http://192.168.1.5:8096/Audio/item-123/stream?static=true&container=flac", stream)
        assertFalse(stream.contains("api_key", ignoreCase = true))
        assertFalse(stream.contains("token", ignoreCase = true))

        val image = JellyfinConfig.imageUrl("https://jf.example.com", "alb-1", tag = "abc123", maxSize = 600)
        assertEquals(
            "https://jf.example.com/Items/alb-1/Images/Primary?maxWidth=600&maxHeight=600&quality=90&tag=abc123",
            image,
        )
    }

    @Test
    fun formatDurationFromTicks_handlesZeroNullAndHours() {
        assertNull(JellyfinConfig.formatDurationFromTicks(null))
        assertNull(JellyfinConfig.formatDurationFromTicks(0L))
        assertEquals("3:05", JellyfinConfig.formatDurationFromTicks(185L * 10_000_000L))
        assertEquals("1:02:03", JellyfinConfig.formatDurationFromTicks(3723L * 10_000_000L))
    }

    @Test
    fun matchesSavedOrigin_acceptsLegacyHostPortAndRejectsSchemeMismatch() {
        assertTrue(JellyfinConfig.matchesSavedOrigin("https://nas.example.com:8096", "https://nas.example.com:8096"))
        assertTrue(JellyfinConfig.matchesSavedOrigin("http://100.118.102.86:8096", "100.118.102.86:8096"))
        assertTrue(JellyfinConfig.matchesSavedOrigin("https://nas.example.com", "nas.example.com:443"))
        assertFalse(JellyfinConfig.matchesSavedOrigin("http://nas.example.com:8096", "https://nas.example.com:8096"))
        assertFalse(JellyfinConfig.matchesSavedOrigin("https://nas.example.com:8096", "other.example.com:8096"))
        assertFalse(JellyfinConfig.matchesSavedOrigin("https://nas.example.com:8096", null))
    }

    @Test
    fun authorizationHeader_stripsQuotesAndNewlines() {
        val header = JellyfinConfig.authorizationHeader(
            deviceId = "dev\"1\n",
            token = "tok\"2\r",
        )
        assertEquals(
            "MediaBrowser Client=\"ReChord\", Device=\"Android\", DeviceId=\"dev1\", Version=\"1.0\", Token=\"tok2\"",
            header,
        )
    }
}
