package com.music.bitchord.ui.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.TapeDeckAppearance
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.data.settings.ReelColorMode
import com.music.bitchord.data.settings.ReelCover
import com.music.bitchord.data.settings.ReelFinish
import com.music.bitchord.data.settings.TapeColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class TapeDeckGeometryTest {

    @Test
    fun supplyReelUnwindsOntoTheTakeUpReel() {
        assertEquals(REEL_FULL_FRACTION, reelPackFraction(0f), 0.0001f)
        assertEquals(REEL_CORE_FRACTION, reelPackFraction(1f), 0.0001f)
        val g = ReelsGeometry(Size(393f, 851f), maxBottom = 560f)
        assertTrue(g.supplyPack(0.2f) > g.takeUpPack(0.2f))
        assertTrue(g.supplyPack(0.8f) < g.takeUpPack(0.8f))
        assertEquals(g.supplyPack(0.5f), g.takeUpPack(0.5f), 0.001f)
    }

    @Test
    fun tapeAreaChangesSteadily() {
        val core2 = REEL_CORE_FRACTION * REEL_CORE_FRACTION
        val full2 = REEL_FULL_FRACTION * REEL_FULL_FRACTION
        for (step in 0..10) {
            val p = step / 10f
            val r = reelPackFraction(p)
            assertEquals(full2 - (full2 - core2) * p, r * r, 0.0001f)
        }
    }

    @Test
    fun emptierReelSpinsFaster() {
        assertEquals(1f, reelSpinRatio(REEL_FULL_FRACTION), 0.0001f)
        assertTrue(reelSpinRatio(REEL_CORE_FRACTION) > reelSpinRatio(0.7f))
    }

    @Test
    fun portraitReelsSitOnADiagonalWithoutTouching() {
        for ((size, bottom) in listOf(Size(393f, 851f) to 560f, Size(360f, 640f) to 380f, Size(393f, 851f) to null)) {
            val g = ReelsGeometry(size, maxBottom = bottom)
            assertTrue("Reels must not overlap", (g.takeUp - g.supply).getDistance() >= g.radius * 2f)
            assertTrue("Supply reel runs off the right edge", g.supply.x + g.radius > size.width)
            assertTrue("Take-up reel runs off the left edge", g.takeUp.x - g.radius < 0f)
            assertTrue("Take-up reel leaves the lower right free for the side buttons", g.takeUp.x + g.radius < size.width * 0.84f)
            assertTrue("Take-up reel sits lower", g.takeUp.y > g.supply.y)
            val limit = bottom ?: (size.height * 0.62f)
            assertTrue("Reels stay above the controls", g.takeUp.y + g.radius <= limit + 0.5f)
            for (c in listOf(g.supply, g.takeUp)) {
                for (node in g.tapeNodes) {
                    assertTrue("Rollers clear both reels", (node.center - c).getDistance() - node.radius > g.radius)
                }
            }
            assertEquals("Two rollers and the guide", 3, g.tapeNodes.size)
            for (node in g.tapeNodes) {
                assertTrue("Rollers stay on screen", node.center.x - node.radius > 0f && node.center.y - node.radius > 0f)
            }
        }
    }

    @Test
    fun shortPortraitStageKeepsReelsAboveCredits() {
        val bottom = 180f
        val g = ReelsGeometry(Size(360f, 360f), maxBottom = bottom)
        for (center in listOf(g.supply, g.takeUp)) {
            assertTrue(center.y - g.radius >= 0f)
            assertTrue(center.y + g.radius <= bottom)
        }
        assertTrue((g.takeUp - g.supply).getDistance() >= g.radius * 2f)
    }

    @Test
    fun wholeReelsApplyOnlyInLandscape() {
        val portrait = ReelsGeometry(Size(393f, 851f), maxBottom = 560f, wholeReels = true, levelReels = true)
        assertEquals(ReelLayout.PORTRAIT, portrait.layout)
        assertTrue("Portrait keeps the original cropped reels", portrait.supply.x + portrait.radius > 393f)
        assertTrue("Portrait has no landscape transport", !portrait.hasTransport)
        assertEquals(ReelLayout.CROPPED, ReelsGeometry(Size(714f, 640f), landscape = true).layout)
        assertEquals(ReelLayout.STAGGERED, ReelsGeometry(Size(714f, 640f), landscape = true, wholeReels = true).layout)
        assertEquals(ReelLayout.LEVEL, ReelsGeometry(Size(714f, 640f), landscape = true, wholeReels = true, levelReels = true).layout)
    }

    @Test
    fun wholeLandscapeReelsFitTheirStage() {
        for (stage in listOf(Size(900f, 520f), Size(714f, 640f), Size(340f, 170f), Size(600f, 360f), Size(230f, 336f), Size(252f, 360f), Size(270f, 360f), Size(288f, 360f))) {
            for (level in listOf(false, true)) {
                val g = ReelsGeometry(stage, landscape = true, wholeReels = true, levelReels = level)
                assertTrue("Clear gap between the reels", (g.takeUp - g.supply).getDistance() >= g.radius * 2.3f)
                for (c in listOf(g.supply, g.takeUp)) {
                    assertTrue("Whole reels stay inside the stage", c.x - g.radius >= -0.01f && c.x + g.radius <= stage.width + 0.01f)
                    assertTrue("Whole reels stay inside the stage", c.y - g.radius >= -0.01f && c.y + g.radius <= stage.height + 0.01f)
                }
                if (level) assertEquals(g.supply.y, g.takeUp.y, 0.01f) else assertTrue("Staggered", g.takeUp.y > g.supply.y + g.radius * 0.5f)
            }
        }
    }

    @Test
    fun landscapeTransportClearsTheReelsAndStaysOnStage() {
        for (stage in listOf(Size(900f, 520f), Size(714f, 640f), Size(600f, 360f), Size(230f, 336f), Size(252f, 360f), Size(270f, 360f), Size(288f, 360f))) {
            for ((whole, level) in listOf(false to false, true to false, true to true)) {
                val g = ReelsGeometry(stage, landscape = true, wholeReels = whole, levelReels = level)
                assertTrue(g.hasTransport)
                val parts = g.rollers.map { it to g.rollerRadius } +
                    listOf(g.capstan!! to g.capstanRadius, g.pinch!! to g.pinchRadius)
                for ((c, r) in parts) {
                    for (reel in listOf(g.supply, g.takeUp)) {
                        assertTrue("${g.layout}: deck part clears the reels", (c - reel).getDistance() - r > g.radius)
                    }
                    assertTrue("${g.layout}: deck part inside the stage", c.x - r >= 0f && c.x + r <= stage.width && c.y + r <= stage.height)
                }
                assertEquals("The tape runs between capstan and pinch roller", g.capstan!!.y + g.capstanRadius, g.pinch!!.y - g.pinchRadius, 0.01f)
            }
        }
    }

    @Test
    fun headPadShieldAndSensorFitOnTheTapesRun() {
        val layouts = listOf(Size(393f, 851f) to 560f, Size(360f, 640f) to 380f, Size(393f, 851f) to null)
            .map { (size, bottom) -> size to ReelsGeometry(size, maxBottom = bottom) } +
            listOf(Size(900f, 520f), Size(714f, 640f), Size(600f, 360f), Size(230f, 336f), Size(252f, 360f), Size(270f, 360f), Size(288f, 360f)).flatMap { stage ->
                listOf(false to false, true to false, true to true).map { (whole, level) ->
                    stage to ReelsGeometry(stage, landscape = true, wholeReels = whole, levelReels = level)
                }
            }
        for ((stage, g) in layouts) {
            val length = (g.run.to - g.run.from).getDistance()
            val u = g.partUnit
            // Half width along the tape, reach on the head's side, reach on the pad's side.
            val parts = listOf(Triple(g.headAlong, 0.175f, 0.17f to 0.145f), Triple(g.sensorAlong, 0.07f, 0.14f to 0.1f))
            for ((along, half, reach) in parts) {
                for (end in listOf(-half, half)) for (across in listOf(-reach.first, reach.second)) {
                    val p = g.run.at(along + end * u / length, across * u)
                    for (reel in listOf(g.supply, g.takeUp)) {
                        assertTrue("${g.layout} $stage: part clears the reels", (p - reel).getDistance() > g.radius)
                    }
                    assertTrue("${g.layout} $stage: part on screen", p.x >= 0f && p.y >= 0f && p.x <= stage.width && p.y <= stage.height)
                }
            }
            val sensorEnd = g.sensorAlong * length + 0.07f * u
            assertTrue("Sensor clears the first roller", g.sensorAlong * length - 0.07f * u > g.rollerRadius * 0.9f)
            assertTrue("Sensor comes before the head", sensorEnd < g.headAlong * length - 0.175f * u)
            val next = if (g.hasTransport) g.pinchRadius else g.guideRadius
            assertTrue("Shield clears the next roller", g.headAlong * length + 0.175f * u < length - next)
            assertTrue(g.sensorShare > 0f && g.sensorShare < 1f)
        }
    }

    @Test
    fun landscapeTapeLeavesBothPacksOnTheOutside() {
        val g = ReelsGeometry(Size(900f, 520f), landscape = true, wholeReels = true, levelReels = true)
        val a = packTangent(g.supply, g.supplyPack(0.5f), g.tapeNodes.first().center, leaving = true)
        val b = packTangent(g.takeUp, g.takeUpPack(0.5f), g.tapeNodes.last().center, leaving = false)
        assertTrue("Tape leaves the supply reel on its far side", a.x < g.supply.x)
        assertTrue("Tape reaches the take-up reel on its far side", b.x > g.takeUp.x)
    }

    @Test
    fun croppedLandscapeReelsStayOutOfTheControls() {
        for (stage in listOf(Size(714f, 640f), Size(600f, 360f), Size(900f, 420f), Size(230f, 336f), Size(252f, 360f), Size(270f, 360f), Size(288f, 360f))) {
            val g = ReelsGeometry(stage, landscape = true)
            assertTrue("Reels must not overlap", (g.takeUp - g.supply).getDistance() >= g.radius * 2f)
            assertTrue("Supply reel runs off the left edge", g.supply.x - g.radius < 0f)
            assertTrue("Nothing crosses the stage's right edge", g.takeUp.x + g.radius <= stage.width)
        }
    }

    @Test
    fun everyFinishAndTapeHasItsOwnLook() {
        val looks = ReelFinish.entries.map { reelColors(TapeDeckAppearance(finish = it), Color.Red).mid }
        assertEquals(looks.size, looks.distinct().size)
        val brown = reelColors(TapeDeckAppearance(tape = TapeColor.BROWN), Color.Red).tapeMid
        val black = reelColors(TapeDeckAppearance(tape = TapeColor.BLACK), Color.Red).tapeMid
        assertTrue(brown != black)
        val natural = reelColors(TapeDeckAppearance(), Color.Red).mid
        val album = reelColors(TapeDeckAppearance(colorMode = ReelColorMode.ALBUM), Color.Red).mid
        assertTrue("Album colour tints the reels", natural != album)
    }

    @Test
    fun onlyTheRingsAroundTheHubsTurnTheReels() {
        val g = ReelsGeometry(Size(393f, 851f), maxBottom = 560f)
        assertNull("The album art itself is not a grab point", g.reelAt(g.supply, 0f))
        assertEquals(g.supply, g.reelAt(g.supply + Offset(g.radius * 0.7f, 0f), 0f))
        assertEquals(g.takeUp, g.reelAt(g.takeUp + Offset(0f, -g.radius * 0.7f), 0f))
    }

    @Test
    fun tapeMovesTheSameWayAsTheReelsItIsWoundOn() {
        val layouts = listOf(ReelsGeometry(Size(393f, 851f), maxBottom = 560f)) +
            listOf(false to false, true to false, true to true).map { (whole, level) ->
                ReelsGeometry(Size(714f, 640f), landscape = true, wholeReels = whole, levelReels = level)
            }
        for (g in layouts) for (p in listOf(0f, 0.5f, 1f)) {
            val first = g.tapeNodes.first().center
            val last = g.tapeNodes.last().center
            val a = packTangent(g.supply, g.supplyPack(p), first, leaving = true) - g.supply
            val b = packTangent(g.takeUp, g.takeUpPack(p), last, leaving = false) - g.takeUp
            assertEquals(g.supplyPack(p), a.getDistance(), 0.05f)
            assertEquals(g.takeUpPack(p), b.getDistance(), 0.05f)
            val leaving = first - g.supply - a
            val arriving = g.takeUp + b - last
            assertTrue("${g.layout}: leaves with the supply reel", a.y * leaving.x - a.x * leaving.y > 0f)
            assertTrue("${g.layout}: arrives with the take-up reel", b.y * arriving.x - b.x * arriving.y > 0f)
        }
    }

    @Test
    fun landscapeReloadLeavesTheFrameWithoutCrossingTheControls() {
        for (stage in listOf(Size(714f, 640f), Size(600f, 360f), Size(900f, 420f))) {
            for ((whole, level) in listOf(false to false, true to false, true to true)) {
                val g = ReelsGeometry(stage, landscape = true, wholeReels = whole, levelReels = level)
                for ((reel, out, into) in listOf(
                    Triple(g.supply, oldSupplyAway(g), newSupplyAway(g)),
                    Triple(g.takeUp, oldTakeUpAway(g), newTakeUpAway(g)),
                )) {
                    assertEquals("Never sideways into the controls", 0f, abs(out.x) + abs(into.x), 0f)
                    assertTrue("Old reels end above the frame", reel.y + out.y + g.radius < 0f)
                    assertTrue("New reels start below the frame", reel.y + into.y - g.radius > stage.height)
                }
            }
        }
    }

    @Test
    fun reloadBeatsPlayInOrder() {
        val start = ReloadBeats(0f)
        assertEquals(0f, start.out, 0.0001f)
        assertEquals(0f, start.into, 0.0001f)
        assertEquals(0f, start.thread, 0.0001f)
        val end = ReloadBeats(1f)
        assertEquals(1f, end.out, 0.0001f)
        assertEquals(1f, end.into, 0.0001f)
        assertEquals(1f, end.thread, 0.0001f)
        assertEquals(1f, end.unthread, 0.0001f)
        for (step in 0..100) {
            val b = ReloadBeats(step / 100f)
            if (b.out > 0.05f) assertEquals("Old tape is off before its reels leave", 1f, b.unthread, 0.01f)
            if (b.thread > 0.01f) assertEquals("New reels are seated before the tape is threaded", 1f, b.into, 0.02f)
        }
    }

    @Test
    fun bigCoversFillTheReelButLeaveItsRim() {
        val g = ReelsGeometry(Size(393f, 851f), maxBottom = 560f)
        assertEquals("The default is still the centre", ReelCover.CENTER, TapeDeckAppearance().cover)
        assertEquals(g.hubRadius, g.coverRadius(ReelCover.CENTER), 0f)
        for (cover in listOf(ReelCover.WHOLE_REEL, ReelCover.FULL)) {
            assertTrue("Covers a full pack of tape", g.coverRadius(cover) > g.supplyPack(0f))
            assertTrue("Leaves the metal rim", g.coverRadius(cover) < g.radius)
        }
    }

    @Test
    fun albumTintDyesTheFinishInsteadOfPaintingOverIt() {
        fun Color.brightness() = 0.299f * red + 0.587f * green + 0.114f * blue
        val tint = Color(0xFF8A2F55)
        for (finish in ReelFinish.entries) {
            val plain = reelColors(TapeDeckAppearance(finish = finish), tint)
            val dyed = reelColors(TapeDeckAppearance(finish = finish, colorMode = ReelColorMode.ALBUM), tint)
            assertTrue("$finish takes the colour", dyed.mid != plain.mid)
            assertEquals("$finish keeps its sheen", plain.mid.alpha, dyed.mid.alpha, 0.01f)
            assertTrue("$finish keeps its light and shade", dyed.light.brightness() > dyed.mid.brightness() && dyed.mid.brightness() > dyed.dark.brightness())
            assertTrue("$finish shows through a cover", dyed.coverInk in 0.5f..0.9f)
        }
        assertTrue("A black tint is safe", dyed(Color.White, Color.Black).red in 0f..1f)
    }

    @Test
    fun buttonsKeepTheOldInkUntilTheTitleSwaps() {
        val deck = TapeDeckReloadBackdrop
        val old = Song(videoId = "old", title = "Old", artist = "A", thumbnailUrl = null)
        val new = Song(videoId = "new", title = "New", artist = "B", thumbnailUrl = null)
        deck.reelsShown()
        try {
            deck.seat("old", old)
            assertEquals(Color.Red, deck.accent(Color.Red, "old", tapeDeck = true))
            assertEquals("Held while the new song loads", Color.Red, deck.accent(Color.Blue, "new", tapeDeck = true))
            deck.begin()
            deck.update(0.2f, 0f)
            assertEquals("Held while the old reels are there", Color.Red, deck.accent(Color.Blue, "new", tapeDeck = true))
            deck.update(0.5f, 0.5f)
            assertEquals("Changed with the title", Color.Blue, deck.accent(Color.Blue, "new", tapeDeck = true))
            deck.seat("new", new)
            deck.end()
            assertEquals(Color.Blue, deck.accent(Color.Blue, "new", tapeDeck = true))
            assertEquals("Other layouts never wait", Color.Green, deck.accent(Color.Green, "third", tapeDeck = false))
        } finally {
            deck.end()
            deck.reelsHidden()
        }
    }

    @Test
    fun theWholeTapeWindsOnBeforeTheReelsLeave() {
        for (from in listOf(0f, 0.3f, 0.95f)) {
            val start = WindOn(from, 0f)
            assertEquals("Starts as it was last seen", from, start.progress, 1e-4f)
            assertEquals(0f, start.supplyTurn, 1e-2f)
            assertEquals(0f, start.takeUpTurn, 1e-2f)
            val end = WindOn(from, 1f)
            assertEquals("Ends with all of it on the take-up reel", 1f, end.progress, 1e-4f)
            var last = start
            for (step in 1..50) {
                val w = WindOn(from, step / 50f)
                assertTrue("Never winds back", w.supplyTurn >= last.supplyTurn && w.takeUpTurn >= last.takeUpTurn && w.length >= last.length)
                last = w
            }
        }
        assertEquals("Nothing to wind at the end of a song", 0f, WindOn.millis(1f), 0f)
        assertTrue("More tape takes longer", WindOn.millis(0.1f) > WindOn.millis(0.8f))
    }

    @Test
    fun aBigCoverLeavesItsReelUnnoticed() {
        assertEquals("The real reel shows while the player is only pulled down a little", 0f, flyingReelCoverAlpha(0.8f), 0f)
        assertEquals("The flying cover is solid by the time it moves", 1f, flyingReelCoverAlpha(REEL_COVER_LANDS), 0f)
        assertEquals("It leaves cut like the reel's cover", 1f, flyingReelCoverHoles(1f), 0f)
        assertEquals("It reaches the mini player whole", 0f, flyingReelCoverHoles(0f), 0f)
    }

    @Test
    fun aTouchTurnsTheReelItLandsOn() {
        val g = ReelsGeometry(Size(393f, 851f), maxBottom = 560f)
        for (reel in listOf(g.supply, g.takeUp)) {
            val touch = reel + Offset(g.radius * 0.7f, 0f)
            assertEquals(reel, g.reelAt(touch, 23f))
            assertEquals("However far the finger may stray", reel, g.reelAt(touch, Float.MAX_VALUE))
        }
    }

    @Test
    fun theReelsOnlyTurnWhileTheSongIsHeard() {
        assertTrue(deckTurns(NowPlayingLayout.TAPE_DECK, wantsPlayback = true, isPlaying = true))
        assertFalse("Buffering, or past the last song", deckTurns(NowPlayingLayout.TAPE_DECK, wantsPlayback = true, isPlaying = false))
        assertTrue("A record keeps turning", deckTurns(NowPlayingLayout.VINYL, wantsPlayback = true, isPlaying = false))
    }

    @Test
    fun turningTakesTheShortWayRound() {
        assertEquals(20f, shortestTurn(170f, -170f), 0.001f)
        assertEquals(-20f, shortestTurn(-170f, 170f), 0.001f)
    }

    @Test
    fun reelScrubAccumulatesMultipleTurnsAndReversesAtTheStops() {
        val center = Offset(100f, 100f)
        fun point(degrees: Int): Offset {
            val angle = Math.toRadians(degrees.toDouble())
            return center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * 40f
        }
        val scrub = ReelScrubState()
        scrub.start(center, point(0), 0.5f)
        var previous = scrub.progress
        for (degrees in 1..720 step 30) {
            val current = scrub.update(point(-degrees))
            assertTrue("Clockwise turns never seek backward at a wrap", current >= previous)
            previous = current
        }
        assertEquals(1f, scrub.progress, 0.0001f)
        val reverse = scrub.update(point(-690))
        assertTrue("Reversal works immediately at the end", reverse < 1f)

        scrub.start(center, point(0), 0f)
        assertEquals(0f, scrub.update(point(30)), 0.0001f)
        assertTrue("Reversal works immediately at the start", scrub.update(point(0)) > 0f)
    }

    @Test
    fun aSupersededReloadCannotDismissTheNewSong() {
        val deck = TapeDeckReloadBackdrop
        val a = Song(videoId = "tape-deck-a", title = "A", artist = "A", thumbnailUrl = null)
        val b = Song(videoId = "tape-deck-b", title = "B", artist = "B", thumbnailUrl = null)
        val c = Song(videoId = "tape-deck-c", title = "C", artist = "C", thumbnailUrl = null)
        deck.reelsShown()
        try {
            deck.seat(a.swipeIdentity, a)
            val tokenB = deck.begin(b.swipeIdentity)
            deck.update(0.39f, 0f, tokenB)
            assertEquals(a, deck.captionSong(b, tapeDeck = true))
            deck.update(0.41f, 0f, tokenB)
            assertEquals(b, deck.captionSong(b, tapeDeck = true))
            deck.seat(b.swipeIdentity, b)

            val tokenC = deck.begin(c.swipeIdentity)
            deck.end(tokenB)
            deck.update(1f, 1f, tokenB)
            assertEquals("The promoted song stays on deck during a second skip", b, deck.captionSong(c, tapeDeck = true))
            assertEquals(0f, deck.lineAlpha(c.swipeIdentity, tapeDeck = true), 0f)
            deck.update(0.41f, 0f, tokenC)
            assertEquals(c, deck.captionSong(c, tapeDeck = true))
            deck.seat(c.swipeIdentity, c)
            deck.end(tokenC)
        } finally {
            deck.end()
            deck.reelsHidden()
        }
    }

    @Test
    fun sidewaysDragsSkipTheTrackWhereverTheyStart() {
        for (radial in listOf(Offset(0f, -90f), Offset(0f, 90f), Offset(60f, -60f), Offset(-90f, 0f))) {
            assertFalse("Swipe left from $radial", turnsReel(radial, Offset(-20f, 3f)))
            assertFalse("Swipe right from $radial", turnsReel(radial, Offset(20f, -3f)))
        }
        assertTrue("Turned from its side", turnsReel(Offset(90f, 0f), Offset(1f, -20f)))
        assertTrue("Turned from its other side", turnsReel(Offset(-90f, 0f), Offset(-1f, 20f)))
        assertTrue("Turned from a corner", turnsReel(Offset(60f, -60f), Offset(14f, 14f)))
        assertFalse("Pulled away from the hub", turnsReel(Offset(0f, 90f), Offset(1f, 20f)))
    }

    @Test
    fun anInterruptedReloadCarriesOnFromWhereItWas() {
        val fresh = ReloadStart.after(null, 0.4f)
        assertEquals(0f, fresh.t, 0f)
        assertEquals(0.4f, fresh.windFrom, 0f)
        assertTrue(fresh.threaded && fresh.windMillis > 0f)

        // Cut short while winding on, then while the old reels leave: the same ones carry on.
        for (cut in listOf(ReloadStart(0f, 0.4f, 0.6f, 1f), ReloadStart(0.3f, 0.4f, 1f, 1f))) {
            val next = ReloadStart.after(cut, 0.9f)
            assertEquals(cut.t, next.t, 0f)
            assertEquals(cut.windFrom, next.windFrom, 0f)
            assertEquals(cut.wound, next.wound, 0f)
        }

        // Cut short once the new reels have taken over: those leave from where they had got to.
        val from = Offset(300f, 40f)
        val to = Offset(-100f, -400f)
        for (t in listOf(0.41f, 0.5f, 0.62f, 0.8f, 0.97f)) {
            val next = ReloadStart.after(ReloadStart(t, 0.4f, 1f, 1f), 0.01f)
            val then = ReloadBeats(t)
            val now = ReloadBeats(next.t)
            assertEquals(0f, next.t, 0f)
            assertEquals("No jump at $t", 0f, (next.place(from, to, now) - from * (1f - then.into)).getDistance(), 0.01f)
            assertEquals(1f + 0.06f * (1f - then.into), next.scale(now), 1e-4f)
            assertEquals(then.thread, next.threadLeft(now), 1e-4f)
            assertEquals("They end up gone", 0f, (next.place(from, to, ReloadBeats(1f)) - to).getDistance(), 0.01f)
            if (!next.threaded) assertEquals("Nothing to wind on without a thread", 0f, next.windMillis, 0f)
        }
    }

    @Test
    fun aSecondSkipKeepsTheColourTitleAndButtonsOnScreen() {
        val deck = TapeDeckReloadBackdrop
        val a = Song(videoId = "skip-a", title = "A", artist = "A", thumbnailUrl = null)
        val b = Song(videoId = "skip-b", title = "B", artist = "B", thumbnailUrl = null)
        val c = Song(videoId = "skip-c", title = "C", artist = "C", thumbnailUrl = null)
        deck.reelsShown()
        try {
            for (cut in listOf(0f, 0.3f, 0.38f)) {
                deck.end()
                deck.seat(a.swipeIdentity, a)
                deck.aim(Color.Red, a.swipeIdentity)
                val tokenB = deck.begin(b.swipeIdentity)
                deck.aim(Color.Green, b.swipeIdentity)
                deck.update(cut, ReloadBeats(cut).into, tokenB)
                val tone = deck.displayedTone()
                val alpha = deck.captionAlpha(b.swipeIdentity, tapeDeck = true)
                // C is drawn once before B's reload is cancelled, and cancelled before C's begins.
                deck.aim(Color.Blue, c.swipeIdentity)
                assertEquals(tone, deck.displayedTone())
                deck.cancel(tokenB)
                assertEquals("Colour held at $cut", tone, deck.displayedTone())
                assertEquals(alpha, deck.captionAlpha(c.swipeIdentity, tapeDeck = true), 1e-4f)
                val tokenC = deck.begin(c.swipeIdentity, cut)
                deck.aim(Color.Blue, c.swipeIdentity)
                deck.update(cut, ReloadBeats(cut).into, tokenC)
                assertEquals("Colour carried on at $cut", tone, deck.displayedTone())
                assertEquals(alpha, deck.captionAlpha(c.swipeIdentity, tapeDeck = true), 1e-4f)
                assertEquals(a, deck.captionSong(c, tapeDeck = true))
                assertTrue("The buttons wait for C's title", deck.captionHeld(c.swipeIdentity, tapeDeck = true))
                deck.update(0.41f, 0.7f, tokenC)
                assertFalse(deck.captionHeld(c.swipeIdentity, tapeDeck = true))
                deck.seat(c.swipeIdentity, c)
                deck.update(1f, 1f, tokenC)
                deck.end(tokenC)
                assertEquals(Color.Blue, deck.displayedTone())
                assertEquals(1f, deck.captionAlpha(c.swipeIdentity, tapeDeck = true), 0f)
            }

            // Interrupted after B's title came in: B's title is held, at the opacity it had reached.
            deck.seat(a.swipeIdentity, a)
            val tokenB = deck.begin(b.swipeIdentity)
            deck.update(0.55f, 0.9f, tokenB)
            deck.seat(b.swipeIdentity, b)
            val alpha = deck.captionAlpha(b.swipeIdentity, tapeDeck = true)
            assertTrue(alpha in 0.1f..0.9f)
            assertEquals("C never shows under B's alpha", b, deck.captionSong(c, tapeDeck = true))
            deck.cancel(tokenB)
            val tokenC = deck.begin(c.swipeIdentity)
            assertEquals(alpha, deck.captionAlpha(c.swipeIdentity, tapeDeck = true), 1e-4f)
            assertEquals(b, deck.captionSong(c, tapeDeck = true))
            deck.end(tokenC)
            assertFalse("Other layouts never wait", deck.captionHeld(c.swipeIdentity, tapeDeck = false))
        } finally {
            deck.end()
            deck.reelsHidden()
        }
    }

    @Test
    fun landscapeReelsReachTheScreenEdgeButNotTheControls() {
        // A 2400x1080 phone whose stage starts after an 80px cutout and ends above a 45px gesture bar.
        val stage = Size(1160f, 1035f)
        val g = ReelsGeometry(stage, landscape = true)
        val ltr = landscapeReelBounds(stage, controlsOnLeft = false)
        assertTrue("Covers the cutout's strip", ltr.left <= -80f && ltr.top <= 0f)
        assertTrue("The lower reel is not cut short of the screen", ltr.bottom >= g.takeUp.y + g.radius)
        assertEquals("Stops at the controls", stage.width, ltr.right, 0f)
        val rtl = landscapeReelBounds(stage, controlsOnLeft = true)
        assertEquals("Stops at the controls", 0f, rtl.left, 0f)
        assertTrue(rtl.right >= stage.width + 80f)
    }

    @Test
    fun settlingAfterCancelledReloadResetsCaptionOpacityForNextSkip() {
        val deck = TapeDeckReloadBackdrop
        val a = Song(videoId = "seat-a", title = "A", artist = "A", thumbnailUrl = null)
        val b = Song(videoId = "seat-b", title = "B", artist = "B", thumbnailUrl = null)
        val c = Song(videoId = "seat-c", title = "C", artist = "C", thumbnailUrl = null)
        deck.reelsShown()
        try {
            deck.end()
            deck.seat(a.swipeIdentity, a)
            val tokenB = deck.begin(b.swipeIdentity)
            // Interrupt mid-fade-out (around t = 0.35f, where caption opacity is near 0).
            deck.update(0.35f, ReloadBeats(0.35f).into, tokenB)
            val midAlpha = deck.captionAlpha(b.swipeIdentity, tapeDeck = true)
            assertTrue("Mid-reload opacity should be dimmed", midAlpha < 0.5f)
            deck.cancel(tokenB)
            // Track B settles while inactive (e.g. sheet dismissed / backgrounded / reduce animation).
            deck.seat(b.swipeIdentity, b)
            // Next skip B -> C must fade out from full 1f, never from stale midAlpha.
            val tokenC = deck.begin(c.swipeIdentity, 0f)
            assertEquals(1f, deck.captionAlpha(c.swipeIdentity, tapeDeck = true), 1e-4f)
            deck.end(tokenC)
        } finally {
            deck.end()
            deck.reelsHidden()
        }
    }

    @Test
    fun zeroSizedStageHasFiniteGeometry() {
        val g = ReelsGeometry(Size.Zero, landscape = true)
        assertEquals(0f, g.radius, 0f)
        assertTrue(g.tapeLength.isFinite())
        assertTrue(g.run.from.x.isFinite() && g.run.to.y.isFinite())
        assertNull(g.reelAt(Offset.Zero, 0f))
    }
}
