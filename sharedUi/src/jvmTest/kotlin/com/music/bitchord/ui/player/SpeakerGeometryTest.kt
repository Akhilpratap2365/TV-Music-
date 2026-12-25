package com.music.bitchord.ui.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.data.settings.SpeakerAppearance
import com.music.bitchord.data.settings.SpeakerColorMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerGeometryTest {

    @Test
    fun theArcMapsProgressBothWays() {
        for (arc in listOf(SPEAKER_CROPPED_ARC, SPEAKER_FULL_ARC)) {
            for (step in 0..20) {
                val p = step / 20f
                assertEquals(p, arc.progress(arc.angle(p)), 0.0001f)
            }
        }
        for (full in listOf(false, true)) {
            val g = SpeakerGeometry(Size(393f, 600f), maxDiscBottom = 520f, full = full)
            for (step in 0..10) {
                val p = step / 10f
                assertEquals(p, g.progressAt(g.knob(p)), 0.001f)
                assertTrue("The knob is on the arc", g.onArc(g.knob(p), 1f))
            }
        }
    }

    @Test
    fun touchesOffTheArcHoldToItsEnds() {
        val arc = SPEAKER_CROPPED_ARC
        assertEquals(0f, arc.progress(0f), 0f)
        assertEquals(0f, arc.progress(-60f), 0f)
        assertEquals(1f, arc.progress(179f), 0f)
        assertEquals("Past the bottom, on the hidden side", 1f, arc.progress(-150f), 0f)
        val knob = SPEAKER_FULL_ARC
        assertEquals("In the gap, nearer the start", 0f, knob.progress(-170f), 0f)
        assertEquals("In the gap, nearer the end", 1f, knob.progress(170f), 0f)
        assertEquals(0.5f, knob.progress(0f), 0.0001f)
    }

    @Test
    fun theCloseUpArcStaysOnTheVisibleSide() {
        val g = SpeakerGeometry(Size(393f, 600f), maxDiscBottom = 520f)
        for (step in 0..10) {
            val knob = g.knob(step / 10f)
            assertTrue("Right of the centre", knob.x > g.center.x)
            assertTrue("Inside the screen", knob.x in 0f..393f)
        }
        assertFalse("Far from the arc", g.onArc(g.center, 23f))
        assertTrue(g.onArc(g.knob(0.5f), 23f))
    }

    @Test
    fun theCloseUpArcStaysClearOfThePullHandle() {
        // Width, height, status bar and controls top in dp: phones, a small player, a tablet, a near-square window.
        for ((w, h, inset, bottom) in listOf(
            listOf(427f, 952f, 52f, 640f), listOf(393f, 800f, 24f, 520f), listOf(360f, 640f, 24f, 400f),
            listOf(320f, 480f, 0f, 260f), listOf(800f, 1280f, 24f, 900f), listOf(600f, 640f, 24f, 380f),
        )) {
            val g = SpeakerGeometry(Size(w, h), mountTopInset = inset.toInt(), maxDiscBottom = bottom)
            // The handle is 38 by 5 dp, centred 7.5 dp under the status bar.
            val left = w / 2f - 19f
            val right = w / 2f + 19f
            val bar = inset + 7.5f
            for (step in 0..200) {
                val knob = g.knob(step / 200f)
                val dx = maxOf(left - knob.x, knob.x - right, 0f)
                val dy = maxOf(kotlin.math.abs(knob.y - bar) - 2.5f, 0f)
                assertTrue("The knob touches the handle on $w x $h at $step", kotlin.math.hypot(dx, dy) > 9f)
            }
            val whole = SpeakerGeometry(Size(w, h), mountTopInset = inset.toInt(), maxDiscBottom = bottom, full = true)
            for (x in listOf(left, w / 2f, right)) {
                val touch = androidx.compose.ui.geometry.Offset(x, bar)
                assertFalse("A drag on the handle seeks on $w x $h", g.onArc(touch, 29f) || whole.onArc(touch, 29f))
            }
            for (screw in SPEAKER_SCREWS) {
                val at = g.pointAt(screw + g.screwTurn, g.radius * SPEAKER_SCREW_FRACTION)
                val dx = maxOf(left - at.x, at.x - right, 0f)
                val dy = maxOf(kotlin.math.abs(at.y - bar) - 2.5f, 0f)
                assertTrue("A screw is under the handle on $w x $h", kotlin.math.hypot(dx, dy) > g.radius * 0.03f)
            }
            assertTrue("Most of the arc is left: ${g.arc.sweep}", g.arc.sweep > 90f)
            for (step in 0..20) assertTrue("All of it can be touched", g.onArc(g.knob(step / 20f), 1f) && whole.onArc(whole.knob(step / 20f), 1f))
        }
    }

    @Test
    fun theWholeSpeakerFitsOnScreen() {
        val g = SpeakerGeometry(Size(393f, 800f), mountTopInset = 40, maxDiscBottom = 520f, full = true)
        assertTrue(g.center.x - g.radius >= 0f)
        assertTrue(g.center.x + g.radius <= 393f)
        assertTrue(g.center.y - g.radius >= 40f)
        assertTrue(g.center.y + g.radius <= 520f)
        val wide = SpeakerGeometry(Size(900f, 400f), landscape = true, full = true)
        assertTrue(wide.center.y - wide.radius >= 0f && wide.center.y + wide.radius <= 400f)
        assertTrue(wide.center.x - wide.radius >= 0f)
    }

    @Test
    fun aTapHitsHardestOnTheScreen() {
        val g = SpeakerGeometry(Size(393f, 600f), maxDiscBottom = 520f, full = true)
        assertEquals(1f, g.punchAt(g.center), 0f)
        val rim = g.punchAt(g.center + Offset(g.coneRadius * 0.99f, 0f))
        assertTrue(rim in 0.5f..0.6f)
        assertEquals("The arc and frame are not the cone", 0f, g.punchAt(g.center + Offset(g.arcRadius, 0f)), 0f)
    }

    @Test
    fun aKickThrowsTheConeOutFastAndLetsItBackSlowly() {
        val spring = SpeakerSpring()
        spring.kick(1f)
        val dt = 1f / 240f
        var peak = 0f
        var peakAt = 0f
        var halfAt = 0f
        var trough = 0f
        var t = 0f
        while (t < 1f) {
            spring.step(dt, 0f)
            t += dt
            if (spring.pos > peak) {
                peak = spring.pos
                peakAt = t
            }
            if (halfAt == 0f && spring.pos < peak / 2f) halfAt = t
            trough = minOf(trough, spring.pos)
        }
        assertTrue("A full kick throws the cone right out: $peak", peak in 0.8f..1.2f)
        assertTrue("At once: $peakAt", peakAt < 0.06f)
        assertTrue("It takes longer to come back: $peakAt out, $halfAt half way back", halfAt > 1.8f * peakAt)
        assertTrue("It dips past rest: $trough", trough < -0.05f)
        assertTrue("And settles: ${spring.pos}", kotlin.math.abs(spring.pos) < 0.03f)
    }

    @Test
    fun theScreenFollowsTheConeAMomentLate() {
        val spring = SpeakerSpring()
        val screen = SpeakerFollower()
        spring.kick(1f)
        var conePeak = 0f
        var conePeakAt = 0
        var screenPeak = 0f
        var screenPeakAt = 0
        for (frame in 1..240) {
            spring.step(1f / 240f, 0f)
            screen.step(1f / 240f, spring.pos)
            if (spring.pos > conePeak) { conePeak = spring.pos; conePeakAt = frame }
            if (screen.pos > screenPeak) { screenPeak = screen.pos; screenPeakAt = frame }
        }
        assertTrue("$conePeakAt then $screenPeakAt", screenPeakAt > conePeakAt)
        assertTrue("It still goes most of the way: $screenPeak of $conePeak", screenPeak > 0.6f * conePeak)
    }

    @Test
    fun theConeRidesTheBassBetweenBeats() {
        val beat = SpeakerBeat()
        val dt = 1f / 60f
        repeat(20) { beat.feed(0.95f, dt) }
        repeat(60) { beat.feed(0.5f, dt) }
        val steady = beat.sway
        repeat(20) { beat.feed(0.9f, dt) }
        val swell = beat.sway
        repeat(45) { beat.feed(0.2f, dt) }
        assertTrue("A swell pushes it out: $steady to $swell", swell > steady + 0.1f)
        assertTrue("A drop draws it in: ${beat.sway}", beat.sway < 0f)
    }

    @Test
    fun aHeavyBeatKicksMuchHarderThanALightOne() {
        fun kick(from: Float, to: Float): Float {
            val beat = SpeakerBeat()
            repeat(20) { beat.feed(0.95f, 1f / 60f) }
            repeat(60) { beat.feed(from, 1f / 60f) }
            return beat.feed(to, 1f / 60f)
        }
        val light = kick(0.35f, 0.5f)
        val heavy = kick(0.2f, 0.95f)
        assertTrue("$light against $heavy", light > 0f && heavy > 2f * light)
    }

    @Test
    fun aQuietSongStillMovesTheConeButSilenceDoesNot() {
        fun strongest(quiet: Float, hit: Float): Float {
            val beat = SpeakerBeat()
            var kick = 0f
            repeat(4) {
                repeat(27) { beat.feed(quiet, 1f / 60f) }
                kick = maxOf(kick, beat.feed(hit, 1f / 60f))
            }
            return kick
        }
        assertTrue(strongest(0.03f, 0.15f) > 0.5f)
        assertEquals("Hiss is no beat", 0f, strongest(0.002f, 0.01f), 0f)
    }

    @Test
    fun theSurroundStretchesWithTheConeButNeverPastItself() {
        for (push in listOf(SpeakerSpring.MIN, 0f, 1f, SpeakerSpring.MAX)) {
            val rim = SPEAKER_CONE_FRACTION * (1f + CONE_TRAVEL * push)
            assertTrue("The cone stays inside the frame at $push", SPEAKER_SURROUND_OUTER - rim > 0.05f)
            assertTrue(surroundCrest(push) in 0.2f..0.8f)
        }
        assertTrue("The crest leans toward the cone on a push", surroundCrest(1f) < surroundCrest(0f))
    }

    @Test
    fun beatsComeFromSharpRisesNotSteadyLoudness() {
        val beat = SpeakerBeat()
        val dt = 1f / 60f
        var kicks = 0
        repeat(120) { if (beat.feed(0.8f, dt) > 0f) kicks++ }
        assertEquals("Only the first moment of a steady tone", 1, kicks)
        kicks = 0
        // A kick drum: quiet, then a sharp hit, every half second.
        for (bar in 0 until 4) {
            repeat(27) { if (beat.feed(0.15f, dt) > 0f) kicks++ }
            repeat(3) { if (beat.feed(0.95f, dt) > 0f) kicks++ }
        }
        assertEquals(4, kicks)
        val fresh = SpeakerBeat()
        assertTrue(fresh.feed(0.9f, dt) > 0f)
        assertEquals("No second kick within 110 ms", 0f, fresh.feed(1f, dt), 0f)
    }

    @Test
    fun theSteadyBeatFallsOnTime() {
        val period = 60f / SPEAKER_FALLBACK_BPM
        var beats = 0
        var t = 0.001f
        while (t < period * 4f) {
            if (speakerFallbackBeat(t, t + 0.002f)) beats++
            t += 0.002f
        }
        assertEquals(4, beats)
    }

    @Test
    fun theSongChangeSwitchesTheScreenOffThenOn() {
        for (step in 0..100) {
            val swap = SpeakerSwap(step / 100f)
            assertTrue(swap.glow in 0.39f..1f)
            assertTrue(swap.screenOld in 0f..1f)
            assertTrue(swap.screenNew in 0f..1f)
            assertTrue(swap.anticipation in -0.46f..0f)
        }
        assertEquals("The old screen is dark by 260 ms", 0f, SpeakerSwap(SpeakerSwap.OFF).screenOld, 0.0001f)
        assertEquals("Black in between", 0f, SpeakerSwap(SpeakerSwap.ON_FROM).screenNew, 0f)
        assertEquals(0f, SpeakerSwap(0.4f).screenOld + SpeakerSwap(0.4f).screenNew, 0f)
        assertEquals("Lit as the cone lands", 1f, SpeakerSwap(SpeakerSwap.LANDS).screenNew, 0f)
        assertEquals(0f, SpeakerSwap(SpeakerSwap.PULL_FROM).anticipation, 0f)
        assertTrue("Drawn in just before the kick", SpeakerSwap(SpeakerSwap.LANDS - 0.01f).anticipation < -0.3f)
        assertEquals(0f, SpeakerSwap(SpeakerSwap.LANDS).anticipation, 0f)
        val seated = SpeakerSwap(1f)
        assertEquals(1f, seated.glow, 0.0001f)
        assertEquals(1f, seated.powerDown, 0f)
        assertEquals("Fully powered down before the swap", 0f, SpeakerSwap(0.35f).powerDown, 0.0001f)
    }

    @Test
    fun speakerColoursFollowTheChoice() {
        val graphite = speakerColors(SpeakerAppearance(), Color.Red)
        val album = speakerColors(SpeakerAppearance(colorMode = SpeakerColorMode.ALBUM), Color.Red)
        assertNotEquals(graphite.cone, album.cone)
        assertEquals(graphite.cone, speakerColors(SpeakerAppearance(), Color.Blue).cone)
    }

    @Test
    fun theSpeakerIsADeckThatHoldsStill() {
        assertTrue(isDeck(NowPlayingLayout.SPEAKER))
        assertTrue(isDeck(NowPlayingLayout.VINYL))
        assertTrue(isDeck(NowPlayingLayout.TAPE_DECK))
        assertFalse(isDeck(NowPlayingLayout.POSTER))
        assertFalse(isDeck(NowPlayingLayout.DEFAULT))
        assertTrue(deckHoldsStill(NowPlayingLayout.SPEAKER))
        assertTrue(deckHoldsStill(NowPlayingLayout.TAPE_DECK))
        assertFalse(deckHoldsStill(NowPlayingLayout.VINYL))
        assertTrue("Plays while play is pressed", deckTurns(NowPlayingLayout.SPEAKER, wantsPlayback = true, isPlaying = false))
    }

    @Test
    fun coloursWaitForTheScreenAndThenChangeTogether() {
        val red = androidx.compose.ui.graphics.Color.Red
        val blue = androidx.compose.ui.graphics.Color.Blue
        val hold = SpeakerColorHold()
        hold.enter()
        hold.show("a")
        assertEquals(red, hold.tone(red, "a"))
        assertEquals(red, hold.ink(red, "a"))
        // The song has changed but its screen is still off: nothing takes the new colour.
        assertEquals(red, hold.tone(blue, "b"))
        assertEquals(red, hold.ink(blue, "b"))
        hold.show("b")
        assertEquals(blue, hold.tone(blue, "b"))
        assertEquals(blue, hold.ink(blue, "b"))
        // With no speaker on screen there is nothing to wait for.
        hold.leave()
        assertEquals(red, hold.tone(red, "c"))
        assertEquals(red, hold.ink(red, "c"))
    }

    @Test
    fun patternTilesMeetThemselves() {
        for (density in listOf(0.5f, 1f, 1.5f, 2.625f, 3f, 3.5f, 4f)) {
            for (step in listOf(2f * density, 4f * density)) {
                val side = tileSide(step)
                assertTrue("At least a pixel a cell", side >= 8)
                if (step >= 2f) assertEquals("The pattern keeps its spacing", step, side / 8f, 0.07f)
            }
        }
    }

    @Test
    fun theConeSkipsMovesTooSmallToSeeButNeverDrifts() {
        assertTrue("Not laid out yet", coneMoved(0f, 0.0001f, 0f))
        assertFalse(coneMoved(0.5f, 0.501f, 42f))
        assertTrue(coneMoved(0.5f, 0.45f, 42f))
        var shown = 0f
        var pos = 0f
        repeat(1000) {
            pos += 0.001f
            if (coneMoved(shown, pos, 42f)) shown = pos
            assertTrue("Always within a quarter pixel", (pos - shown) * 42f < 0.25f)
        }
        assertTrue("A slow drift still shows", shown > 0.99f)
    }
}
