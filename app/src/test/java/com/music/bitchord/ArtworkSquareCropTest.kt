package com.music.bitchord

import com.music.bitchord.data.SquareCropSpec
import com.music.bitchord.data.computeSquareCropRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkSquareCropTest {

    @Test
    fun `wide image defaults to exact center square`() {
        val rect = computeSquareCropRect(srcWidth = 1920, srcHeight = 1080, crop = SquareCropSpec())
        assertEquals(1080, rect.size)
        assertEquals(420, rect.left)
        assertEquals(0, rect.top)
    }

    @Test
    fun `wide image pans cleanly to left and right edges`() {
        val left = computeSquareCropRect(1920, 1080, SquareCropSpec(scale = 1f, panX = -1f, panY = 0f))
        val right = computeSquareCropRect(1920, 1080, SquareCropSpec(scale = 1f, panX = 1f, panY = 0f))
        assertEquals(0, left.left)
        assertEquals(840, right.left)
        assertEquals(1080, left.size)
        assertEquals(1080, right.size)
    }

    @Test
    fun `tall image pans cleanly to top and bottom edges`() {
        val top = computeSquareCropRect(1080, 1920, SquareCropSpec(scale = 1f, panX = 0f, panY = -1f))
        val bottom = computeSquareCropRect(1080, 1920, SquareCropSpec(scale = 1f, panX = 0f, panY = 1f))
        assertEquals(0, top.left)
        assertEquals(0, top.top)
        assertEquals(840, bottom.top)
        assertEquals(1080, bottom.size)
    }

    @Test
    fun `zoomed square image stays strictly inside bounds`() {
        val rect = computeSquareCropRect(1000, 1000, SquareCropSpec(scale = 2f, panX = 1f, panY = -1f))
        assertEquals(500, rect.size)
        assertEquals(500, rect.left)
        assertEquals(0, rect.top)
    }

    @Test
    fun `out of range pan and zoom are clamped safely`() {
        val rect = computeSquareCropRect(1200, 800, SquareCropSpec(scale = 10f, panX = -5f, panY = 5f))
        assertTrue(rect.size >= 1)
        assertTrue(rect.left >= 0)
        assertTrue(rect.top >= 0)
        assertTrue(rect.left + rect.size <= 1200)
        assertTrue(rect.top + rect.size <= 800)
    }

    @Test
    fun `non finite values default safely to centered square`() {
        val rect = computeSquareCropRect(1920, 1080, SquareCropSpec(scale = Float.NaN, panX = Float.POSITIVE_INFINITY, panY = Float.NEGATIVE_INFINITY))
        assertEquals(1080, rect.size)
        assertEquals(420, rect.left)
        assertEquals(0, rect.top)
    }
}
