package com.music.bitchord.playback.audio.bitperfect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneVolumeTest {
    private val reduction = VolumeReduction()

    @Test
    fun nothingIsScaledUntilAskedFor() {
        assertEquals(1f, reduction.gain)
        assertEquals(9, reduction.level(9))
        reduction.onVolume(4)
        assertEquals(1f, reduction.gain)
    }

    @Test
    fun eachStepDownIsQuieterAndZeroIsSilent() {
        var last = 1f
        for (wanted in 14 downTo 0) {
            reduction.hold(wanted, 15, 15)
            assertEquals(wanted, reduction.level(15))
            assertTrue("step $wanted", reduction.gain < last)
            last = reduction.gain
        }
        assertEquals(0f, last)
    }

    @Test
    fun thePhonesOwnLevelIsTheLoudest() {
        reduction.hold(5, 10, 15)
        reduction.hold(11, 10, 15)
        assertEquals(10, reduction.level(10))
        assertEquals(1f, reduction.gain)
    }

    @Test
    fun aKeyPressOnThePhoneMovesWhatIsHeard() {
        reduction.hold(5, 10, 15)
        reduction.onVolume(11)
        assertEquals(6, reduction.level(11))
        reduction.onVolume(10)
        assertEquals(5, reduction.level(10))
    }

    @Test
    fun aLevelChosenOnThePhoneEndsTheReduction() {
        reduction.hold(5, 10, 15)
        reduction.onVolume(15)
        assertEquals(15, reduction.level(15))
        reduction.hold(5, 10, 15)
        reduction.onVolume(4)
        assertEquals(1f, reduction.gain)
    }
}
