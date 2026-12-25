package com.music.bitchord.ui.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VideoLayoutMathTest {

    @Test
    fun squareModeFitsLargestSquareInPortraitAndLandscape() {
        val portrait = computeVideoBoxSize(maxWidth = 360f, maxHeight = 420f, videoAspect = 16f / 9f, square = true)
        assertEquals(360f, portrait.width, 0.01f)
        assertEquals(360f, portrait.height, 0.01f)

        val landscape = computeVideoBoxSize(maxWidth = 420f, maxHeight = 280f, videoAspect = 16f / 9f, square = true)
        assertEquals(280f, landscape.width, 0.01f)
        assertEquals(280f, landscape.height, 0.01f)
    }

    @Test
    fun originalModePreservesWideAndVerticalRatiosWithinBounds() {
        val wide = computeVideoBoxSize(maxWidth = 360f, maxHeight = 360f, videoAspect = 16f / 9f, square = false)
        assertEquals(360f, wide.width, 0.01f)
        assertEquals(202.5f, wide.height, 0.01f)

        val vertical = computeVideoBoxSize(maxWidth = 360f, maxHeight = 360f, videoAspect = 9f / 16f, square = false)
        assertEquals(202.5f, vertical.width, 0.01f)
        assertEquals(360f, vertical.height, 0.01f)

        val ultrawide = computeVideoBoxSize(maxWidth = 400f, maxHeight = 300f, videoAspect = 21f / 9f, square = false)
        assertTrue(ultrawide.width <= 400.01f && ultrawide.height <= 300.01f)
        assertEquals(21f / 9f, ultrawide.width / ultrawide.height, 0.02f)
    }

    @Test
    fun invalidAspectFallsBackToSixteenByNine() {
        val fallback = computeVideoBoxSize(maxWidth = 320f, maxHeight = 320f, videoAspect = Float.NaN, square = false)
        assertEquals(320f, fallback.width, 0.01f)
        assertEquals(180f, fallback.height, 0.01f)
    }
}
