package com.music.bitchord.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsShareVideoProfileTest {

    @Test
    fun storyResolutionProducesPrimary1080pAndFallback720pProfiles() {
        val profiles = exportProfilesFor(1080, 1920)
        assertEquals(2, profiles.size)
        assertEquals(VideoExportProfile(1080, 1920, 10_000_000), profiles[0])
        assertEquals(VideoExportProfile(720, 1280, 4_000_000), profiles[1])
    }

    @Test
    fun oddCardDimensionsAreAlwaysRoundedToEvenH264Sides() {
        val profiles = exportProfilesFor(1081, 1335)
        assertEquals(2, profiles.size)
        for (p in profiles) {
            assertEquals(0, p.width % 2)
            assertEquals(0, p.height % 2)
            assertTrue(p.width >= 2 && p.height >= 2)
        }
    }

    @Test
    fun alreadySmallFramesDoNotAddRedundantFallback() {
        val profiles = exportProfilesFor(720, 1280)
        assertEquals(1, profiles.size)
        assertEquals(720, profiles[0].width)
        assertEquals(1280, profiles[0].height)
    }
}
