package com.music.bitchord.ui.player

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LandscapeFullBleedAlignmentTest {

    @Test
    fun centersSymmetricallyWithLeftCutoutOnPhone90() {
        val halfWidth = 457.dp
        val safeStart = 38.dp
        val gutter = 20.dp

        val (start, end) = landscapeFullBleedFooterHorizontalPadding(halfWidth, safeStart, gutter)

        assertEquals(38.dp, start)
        assertEquals(38.dp, end)
        val center = start + (halfWidth - start - end) / 2
        assertEquals(halfWidth.value / 2f, center.value, 0.01f)
    }

    @Test
    fun centersSymmetricallyWithRightCutoutOnPhone270() {
        val halfWidth = 457.dp
        val safeStart = 0.dp
        val gutter = 20.dp

        val (start, end) = landscapeFullBleedFooterHorizontalPadding(halfWidth, safeStart, gutter)

        assertEquals(20.dp, start)
        assertEquals(20.dp, end)
        val center = start + (halfWidth - start - end) / 2
        assertEquals(halfWidth.value / 2f, center.value, 0.01f)
    }

    @Test
    fun centersSymmetricallyOnTablet() {
        val halfWidth = 640.dp
        val safeStart = 0.dp
        val gutter = 30.dp

        val (start, end) = landscapeFullBleedFooterHorizontalPadding(halfWidth, safeStart, gutter)

        assertEquals(30.dp, start)
        assertEquals(30.dp, end)
        val center = start + (halfWidth - start - end) / 2
        assertEquals(halfWidth.value / 2f, center.value, 0.01f)
    }

    @Test
    fun preservesCutoutAndMinimumContentWidthOnNarrowFoldable() {
        val halfWidth = 280.dp
        val safeStart = 32.dp
        val gutter = 20.dp

        val (start, end) = landscapeFullBleedFooterHorizontalPadding(halfWidth, safeStart, gutter)

        assertTrue(start >= safeStart)
        assertTrue(halfWidth - start - end >= 224.dp)
    }

    @Test
    fun preservesCutoutAndMinimumContentWidthWithLargeCutoutOnNarrowWindow() {
        val halfWidth = 280.dp
        val safeStart = 48.dp
        val gutter = 20.dp

        val (start, end) = landscapeFullBleedFooterHorizontalPadding(halfWidth, safeStart, gutter)

        assertEquals(48.dp, start)
        assertEquals(8.dp, end)
        assertEquals(224.dp, halfWidth - start - end)
    }
}
