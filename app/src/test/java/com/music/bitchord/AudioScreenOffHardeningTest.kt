package com.music.bitchord

import com.music.bitchord.data.jellyfin.JellyfinAuth
import com.music.bitchord.playback.audio.AudioThreadHintSession
import com.music.bitchord.playback.audio.PosterSpectrumTap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioScreenOffHardeningTest {

    @After
    fun tearDown() {
        PosterSpectrumTap.active = false
        PosterSpectrumTap.uiForeground = true
        PosterSpectrumTap.autoSyncActive = false
        JellyfinAuth.update(null, null, true, null, null)
    }

    @Test
    fun `PosterSpectrumTap pauses observing when UI is stopped while keeping autoSync active`() {
        PosterSpectrumTap.active = true
        PosterSpectrumTap.uiForeground = true
        assertTrue(PosterSpectrumTap.observing)

        PosterSpectrumTap.uiForeground = false
        assertFalse(PosterSpectrumTap.observing)

        PosterSpectrumTap.autoSyncActive = true
        assertTrue(PosterSpectrumTap.observing)
    }

    @Test
    fun `AudioThreadHintSession reports steady work normally and boosts on stall gap`() {
        assertEquals(AudioThreadHintSession.STEADY_WORK_NS, AudioThreadHintSession.computeWorkNs(0L))
        assertEquals(
            AudioThreadHintSession.STEADY_WORK_NS,
            AudioThreadHintSession.computeWorkNs(AudioThreadHintSession.STALL_GAP_NS),
        )
        assertEquals(
            AudioThreadHintSession.BOOST_WORK_NS,
            AudioThreadHintSession.computeWorkNs(AudioThreadHintSession.STALL_GAP_NS + 1L),
        )
    }

    @Test
    fun `JellyfinAuth rejects tokens with control or non-ASCII characters`() {
        JellyfinAuth.update("music.example.com", 443, true, "bad\r\ntoken", "u1")
        assertNull(JellyfinAuth.tokenFor("music.example.com", 443, true))

        JellyfinAuth.update("music.example.com", 443, true, "bad\u0000token", "u1")
        assertNull(JellyfinAuth.tokenFor("music.example.com", 443, true))

        JellyfinAuth.update("music.example.com", 443, true, "tokén", "u1")
        assertNull(JellyfinAuth.tokenFor("music.example.com", 443, true))

        JellyfinAuth.update("music.example.com", 443, true, "valid-token_123", "u1")
        assertEquals("valid-token_123", JellyfinAuth.tokenFor("music.example.com", 443, true))
    }
}
