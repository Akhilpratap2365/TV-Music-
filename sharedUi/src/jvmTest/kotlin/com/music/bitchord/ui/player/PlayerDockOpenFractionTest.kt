package com.music.bitchord.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerDockOpenFractionTest {

    @Test
    fun returnsZeroWhenSheetTravelOrOffsetUnavailable() {
        val dock = PlayerDock()
        assertEquals(0f, dock.openFraction(), 0.0001f)

        dock.sheetTravel = 1000f
        assertEquals(0f, dock.openFraction(), 0.0001f)

        dock.sheetOffset = { Float.NaN }
        assertEquals(0f, dock.openFraction(), 0.0001f)
    }

    @Test
    fun snapsSubPixelResidualOffsetsToFullyOpen() {
        val dock = PlayerDock()
        dock.sheetTravel = 2400f

        dock.sheetOffset = { 0f }
        assertEquals(1f, dock.openFraction(), 0.0001f)

        dock.sheetOffset = { 0.4f }
        assertEquals(1f, dock.openFraction(), 0.0001f)

        dock.sheetOffset = { 1f }
        assertEquals(1f, dock.openFraction(), 0.0001f)
    }

    @Test
    fun computesIntermediateTravelAccurately() {
        val dock = PlayerDock()
        dock.sheetTravel = 1000f

        dock.sheetOffset = { 500f }
        assertEquals(0.5f, dock.openFraction(), 0.0001f)

        dock.sheetOffset = { 1000f }
        assertEquals(0f, dock.openFraction(), 0.0001f)

        dock.sheetOffset = { 2f }
        assertTrue(dock.openFraction() < 1f)
        assertEquals(0.998f, dock.openFraction(), 0.0001f)
    }

    @Test
    fun openSettledIsImmediateWithoutDockAndLatchesOnceFullyOpen() {
        assertTrue(isPlayerOpenSettled(hasDock = false, openFraction = 0f, alreadySettled = false))
        assertFalse(isPlayerOpenSettled(hasDock = true, openFraction = 0f, alreadySettled = false))
        assertFalse(isPlayerOpenSettled(hasDock = true, openFraction = 0.99f, alreadySettled = false))
        assertTrue(isPlayerOpenSettled(hasDock = true, openFraction = 1f, alreadySettled = false))
        // Once latched, starting to close must not flip back to false.
        assertTrue(isPlayerOpenSettled(hasDock = true, openFraction = 0.4f, alreadySettled = true))
    }
}
