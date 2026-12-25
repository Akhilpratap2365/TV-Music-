package com.music.bitchord.playback.audio.bitperfect

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DacVolumeTest {

    private fun snapshot(current: Double, min: Double = -127.0, max: Double = 0.0) =
        HardwareVolumeSnapshot(available = true, minDb = min, maxDb = max, currentDb = current, restoreLimitDb = current)

    @After
    fun clear() = DacVolume.onSnapshot(null)

    @Test
    fun travelStartsAtMinus80SoTheLowerHalfIsAudible() {
        val volume = snapshot(-40.0)
        assertEquals(0.5f, DacVolume.fractionOf(volume), 1e-6f)
        assertEquals(-40.0, DacVolume.dbOf(volume, 0.5f), 1e-9)
        assertEquals(0f, DacVolume.fractionOf(snapshot(-100.0)), 0f)
        // Only the very bottom is the DAC's own minimum.
        assertEquals(-127.0, DacVolume.dbOf(volume, 0f), 0.0)
    }

    @Test
    fun narrowRangesUseTheirOwnMinimum() {
        val volume = snapshot(-30.0, min = -60.0)
        assertEquals(0.5f, DacVolume.fractionOf(volume), 1e-6f)
        assertEquals(-60.0, DacVolume.dbOf(volume, 0f), 0.0)
    }

    @Test
    fun stepsInFivePercentIncrementsAndReportsTheEnds() {
        DacVolume.onSnapshot(snapshot(0.0))
        assertEquals(1f, DacVolume.level.value!!, 0f)
        assertFalse("already at the top", DacVolume.step(+1))
        assertTrue(DacVolume.step(-1))
        assertEquals(0.95f, DacVolume.level.value!!, 1e-6f)
    }

    @Test
    fun noDacMeansNoLevel() {
        DacVolume.onSnapshot(HardwareVolumeSnapshot(available = false))
        assertNull(DacVolume.level.value)
        assertFalse(DacVolume.step(+1))
        assertFalse(DacVolume.canMute())
        assertFalse(DacVolume.muted.value)
    }

    @Test
    fun hardwareMuteTracksSnapshotAndIgnoresWhenUnsupported() {
        DacVolume.onSnapshot(
            HardwareVolumeSnapshot(
                available = true,
                minDb = -60.0,
                maxDb = 0.0,
                currentDb = -20.0,
                restoreLimitDb = -20.0,
                hasMute = false,
                muted = false,
            ),
        )
        assertFalse(DacVolume.canMute())
        DacVolume.setMuted(true)
        assertFalse(DacVolume.muted.value)

        DacVolume.onSnapshot(
            HardwareVolumeSnapshot(
                available = true,
                minDb = -60.0,
                maxDb = 0.0,
                currentDb = -20.0,
                restoreLimitDb = -20.0,
                hasMute = true,
                muted = false,
            ),
        )
        assertTrue(DacVolume.canMute())
        DacVolume.setMuted(true)
        assertTrue(DacVolume.muted.value)

        // External hardware knob/button snapshot updates both level and muted state.
        DacVolume.onSnapshot(
            HardwareVolumeSnapshot(
                available = true,
                minDb = -60.0,
                maxDb = 0.0,
                currentDb = -30.0,
                restoreLimitDb = -20.0,
                hasMute = true,
                muted = false,
            ),
        )
        assertFalse(DacVolume.muted.value)
        assertEquals(0.5f, DacVolume.level.value!!, 1e-6f)

        // Stepping volume down while muted lowers the level without unmuting.
        DacVolume.setMuted(true)
        assertTrue(DacVolume.muted.value)
        assertTrue(DacVolume.step(-1))
        assertTrue("step down must keep muted", DacVolume.muted.value)

        // Setting volume > 0 or stepping volume up (even at 100%) automatically unmutes.
        DacVolume.set(0.6f)
        assertFalse(DacVolume.muted.value)

        DacVolume.onSnapshot(
            HardwareVolumeSnapshot(
                available = true,
                minDb = -60.0,
                maxDb = 0.0,
                currentDb = 0.0,
                restoreLimitDb = 0.0,
                hasMute = true,
                muted = true,
            ),
        )
        assertTrue(DacVolume.muted.value)
        assertTrue("step up at max unmutes", DacVolume.step(+1))
        assertFalse(DacVolume.muted.value)
    }
}
