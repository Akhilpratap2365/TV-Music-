package com.music.bitchord.ui.player

import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkFadeCoverageTest {

    @Test
    fun artworkFadeCoversOnlyASmallFootOfTheBanner() {
        assertTrue("Fade should cover only the cover's foot", HERO_FADE_FRACTION in 0.05f..0.16f)
        assertTrue("Compact banner fades no more than the standard one", COMPACT_HERO_FADE_FRACTION <= HERO_FADE_FRACTION)
        assertTrue("Compact banner still feathers its foot", COMPACT_HERO_FADE_FRACTION > 0f)
    }
}
