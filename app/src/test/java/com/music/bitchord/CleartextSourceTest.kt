package com.music.bitchord

import com.music.bitchord.data.CleartextGuard
import com.music.bitchord.data.sources.addon.cleartextAddonRefusal
import com.music.bitchord.data.sources.cleartextPermitted
import com.music.bitchord.data.sources.isPrivateOrTailscaleHost
import com.music.bitchord.data.webdav.WebDavConfig
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleartextSourceTest {

    @Test
    fun `release builds refuse plain-HTTP addons with an actionable message`() {
        val refusal = cleartextAddonRefusal("http://192.168.1.10:8080", cleartextAllowed = false)
        assertNotNull(refusal)
        assertNotNull(refusal!!.contains("HTTPS"))
        assertNull(cleartextAddonRefusal("https://addon.example", cleartextAllowed = false))
    }

    @Test
    fun `debug builds still allow local HTTP addon development`() {
        assertNull(cleartextAddonRefusal("http://127.0.0.1:8080", cleartextAllowed = true))
    }

    @Test
    fun `release builds refuse plain-HTTP WebDAV`() {
        val refusal = WebDavConfig.cleartextRefusal("http://dav.local", cleartextAllowed = false)
        assertNotNull(refusal)
        assertNull(WebDavConfig.cleartextRefusal("https://dav.example", cleartextAllowed = false))
        assertNull(WebDavConfig.cleartextRefusal("http://dav.local", cleartextAllowed = true))
    }

    @Test
    fun `isPrivateOrTailscaleHost allows LAN, Tailscale, loopback, and local hostnames only`() {
        assertTrue(isPrivateOrTailscaleHost("100.118.102.86"))
        assertTrue(isPrivateOrTailscaleHost("100.64.0.1"))
        assertTrue(isPrivateOrTailscaleHost("100.127.255.254"))
        assertTrue(isPrivateOrTailscaleHost("192.168.1.10"))
        assertTrue(isPrivateOrTailscaleHost("10.0.0.5"))
        assertTrue(isPrivateOrTailscaleHost("172.16.0.1"))
        assertTrue(isPrivateOrTailscaleHost("172.31.255.254"))
        assertTrue(isPrivateOrTailscaleHost("127.0.0.1"))
        assertTrue(isPrivateOrTailscaleHost("localhost"))
        assertTrue(isPrivateOrTailscaleHost("jellyfin"))
        assertTrue(isPrivateOrTailscaleHost("nas.local"))
        assertTrue(isPrivateOrTailscaleHost("media.lan"))
        assertTrue(isPrivateOrTailscaleHost("nas.localdomain"))
        assertTrue(isPrivateOrTailscaleHost("nas.tail1234.ts.net"))
        assertTrue(isPrivateOrTailscaleHost("[::1]"))
        assertTrue(isPrivateOrTailscaleHost("[fd7a:115c:a1e0::1]"))
        assertTrue(isPrivateOrTailscaleHost("fe80::1%wlan0"))

        assertFalse(isPrivateOrTailscaleHost("100.63.255.254"))
        assertFalse(isPrivateOrTailscaleHost("100.128.0.1"))
        assertFalse(isPrivateOrTailscaleHost("172.32.0.1"))
        assertFalse(isPrivateOrTailscaleHost("8.8.8.8"))
        assertFalse(isPrivateOrTailscaleHost("134744072"))
        assertFalse(isPrivateOrTailscaleHost("0x08080808"))
        assertFalse(isPrivateOrTailscaleHost("010.0.0.1"))
        assertFalse(isPrivateOrTailscaleHost("ai."))
        assertFalse(isPrivateOrTailscaleHost("music.example.com"))
        assertFalse(isPrivateOrTailscaleHost(""))
    }

    @Test
    fun `CleartextGuard enforces HTTPS for public hosts and IPv4-mapped public IPv6`() {
        val prev = CleartextGuard.allowAllCleartext
        try {
            CleartextGuard.allowAllCleartext = false
            assertTrue(CleartextGuard.isAllowed("http://100.118.102.86:8096".toHttpUrl()))
            assertTrue(CleartextGuard.isAllowed("http://[::ffff:192.168.1.10]:8096".toHttpUrl()))
            assertTrue(CleartextGuard.isAllowed("https://music.example.com".toHttpUrl()))
            assertFalse(CleartextGuard.isAllowed("http://music.example.com".toHttpUrl()))
            assertFalse(CleartextGuard.isAllowed("http://[::ffff:8.8.8.8]:8096".toHttpUrl()))
        } finally {
            CleartextGuard.allowAllCleartext = prev
        }
    }

    @Test
    fun `cleartextPermitted fails closed on malformed http URLs`() {
        assertFalse(cleartextPermitted("http://bad host:8096"))
        assertFalse(cleartextPermitted("http://[fe80::1%eth0]:8096"))
        assertTrue(cleartextPermitted("https://bad host"))
    }
}
