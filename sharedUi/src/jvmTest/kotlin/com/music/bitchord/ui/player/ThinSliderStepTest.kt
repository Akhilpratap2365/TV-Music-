package com.music.bitchord.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinSliderStepTest {

    @Test
    fun `stepRelativeSlider advances proportionally and clamps without reversal dead-zone`() {
        assertEquals(0.75f, stepRelativeSlider(0.5f, dragDeltaPx = 50f, widthPx = 200f), 0.0001f)
        assertEquals(0.25f, stepRelativeSlider(0.5f, dragDeltaPx = -50f, widthPx = 200f), 0.0001f)

        // Dragging past 100% clamps at 1f; immediate reverse drops smoothly with zero dead-zone.
        val peaked = stepRelativeSlider(0.9f, dragDeltaPx = 100f, widthPx = 200f)
        assertEquals(1f, peaked, 0.0001f)
        val reversed = stepRelativeSlider(peaked, dragDeltaPx = -20f, widthPx = 200f)
        assertEquals(0.9f, reversed, 0.0001f)

        // Dragging past 0% clamps at 0f; immediate reverse rises smoothly.
        val floored = stepRelativeSlider(0.1f, dragDeltaPx = -100f, widthPx = 200f)
        assertEquals(0f, floored, 0.0001f)
        val lifted = stepRelativeSlider(floored, dragDeltaPx = 20f, widthPx = 200f)
        assertEquals(0.1f, lifted, 0.0001f)
    }

    @Test
    fun `stepRelativeSlider guards zero width and non-finite inputs`() {
        assertEquals(0.4f, stepRelativeSlider(0.4f, dragDeltaPx = 30f, widthPx = 0f), 0.0001f)
        assertEquals(0.4f, stepRelativeSlider(0.4f, dragDeltaPx = 30f, widthPx = -10f), 0.0001f)
        assertEquals(0.4f, stepRelativeSlider(0.4f, dragDeltaPx = Float.NaN, widthPx = 200f), 0.0001f)
        assertEquals(0.05f, stepRelativeSlider(Float.NaN, dragDeltaPx = 10f, widthPx = 200f), 0.0001f)
    }

    @Test
    fun `fitNativeAspectBox fits portrait, square, and landscape covers inside bounds without overflow`() {
        // 3:4 portrait cover inside 360x440 container -> height-limited to 330x440
        val portrait34 = fitNativeAspectBox(maxWidth = 360f, maxHeight = 440f, aspect = 3f / 4f)
        assertEquals(330f, portrait34.width, 0.01f)
        assertEquals(440f, portrait34.height, 0.01f)
        assertTrue(portrait34.width <= 360f && portrait34.height <= 440f)

        // 16:9 wide cover inside 360x440 container -> width-limited to 360x202.5
        val wide169 = fitNativeAspectBox(maxWidth = 360f, maxHeight = 440f, aspect = 16f / 9f)
        assertEquals(360f, wide169.width, 0.01f)
        assertEquals(202.5f, wide169.height, 0.01f)
        assertTrue(wide169.width <= 360f && wide169.height <= 440f)

        // 1:1 square cover inside 400x300 landscape box -> 300x300
        val square = fitNativeAspectBox(maxWidth = 400f, maxHeight = 300f, aspect = 1f)
        assertEquals(300f, square.width, 0.01f)
        assertEquals(300f, square.height, 0.01f)

        // Zero/invalid bounds return Zero; extreme aspect clamps cleanly within container.
        val zero = fitNativeAspectBox(maxWidth = 0f, maxHeight = 300f, aspect = 0.75f)
        assertEquals(0f, zero.width, 0.01f)
        assertEquals(0f, zero.height, 0.01f)

        val extremeTall = fitNativeAspectBox(maxWidth = 360f, maxHeight = 400f, aspect = 0.1f)
        assertTrue(extremeTall.width <= 360f && extremeTall.height <= 400f)
        assertEquals(0.45f, extremeTall.width / extremeTall.height, 0.01f)
    }
}
