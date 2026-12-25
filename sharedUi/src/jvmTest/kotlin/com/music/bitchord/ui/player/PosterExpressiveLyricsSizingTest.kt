package com.music.bitchord.ui.player

import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.lyrics.LyricWord
import com.music.bitchord.data.settings.LyricsStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PosterExpressiveLyricsSizingTest {

    @Test
    fun posterMaxBaseSpScalesAboveLegacyCapsAcrossFormFactors() {
        val phonePortrait = posterMaxBaseSp(widthDp = 310f, heightDp = 150f, landscape = false)
        assertTrue("Phone portrait should exceed legacy 56sp cap: $phonePortrait", phonePortrait > 56f)
        assertTrue("Phone portrait should stay within display ceiling: $phonePortrait", phonePortrait <= 116f)

        val phoneLandscape = posterMaxBaseSp(widthDp = 380f, heightDp = 140f, landscape = true)
        assertTrue("Phone landscape should exceed legacy 44sp cap: $phoneLandscape", phoneLandscape > 44f)

        val tvLandscape = posterMaxBaseSp(widthDp = 500f, heightDp = 380f, landscape = true)
        assertEquals(116f, tvLandscape, 0.01f)
    }

    @Test
    fun posterMaxBaseSpRespectsCompactDapFloor() {
        val tinyDap = posterMaxBaseSp(widthDp = 120f, heightDp = 64f, landscape = false)
        assertTrue("Tiny DAP should stay >= 14sp floor: $tinyDap", tinyDap >= 14f)
        assertTrue("Tiny DAP should not explode past height budget: $tinyDap", tinyDap <= 44f)
    }

    @Test
    fun binarySearchMaxFitMaximizesSizeWithoutOverflow() {
        val targetLimit = 63.4f
        val found = binarySearchMaxFit(minValue = 12f, maxValue = 112f, iterations = 8) { candidate ->
            candidate <= targetLimit
        }
        assertTrue("Fitted size must not overflow limit ($found <= $targetLimit)", found <= targetLimit)
        assertTrue("Fitted size should approach limit closely ($found >= 62.5)", found >= 62.5f)
    }

    @Test
    fun binarySearchMaxFitReturnsCeilingImmediatelyWhenShortLineFits() {
        var calls = 0
        val found = binarySearchMaxFit(minValue = 12f, maxValue = 112f, iterations = 8) {
            calls++
            true
        }
        assertEquals(112f, found, 0.001f)
        assertEquals(1, calls)
    }

    @Test
    fun posterSeekbarConstantsMatchThickerTouchableSpec() {
        assertEquals(4.2f, POSTER_RIM_REST_DP, 0.001f)
        assertEquals(7.0f, POSTER_RIM_REST_DP + POSTER_RIM_EXPAND_DP, 0.001f)
        assertEquals(30f, POSTER_RIM_TOUCH_TOLERANCE_DP, 0.001f)
        assertEquals(6.5f, POSTER_RIM_VISUALIZER_OFFSET_DP, 0.001f)
    }

    @Test
    fun lyricsStyleVisualSpecClearlyDifferentiatesRiseGlowWordLiftWaveAndPlain() {
        val motion = lyricsStyleVisualSpec(LyricsStyle.MOTION, subtle = false, effects = true, blur = true)
        val lift = lyricsStyleVisualSpec(LyricsStyle.LIFT, subtle = false, effects = true, blur = true)
        val wave = lyricsStyleVisualSpec(LyricsStyle.WAVE, subtle = false, effects = true, blur = true)
        val plain = lyricsStyleVisualSpec(LyricsStyle.PLAIN, subtle = false, effects = true, blur = true)

        // Rise & Glow: luminous continuous + held glow, gentle float, feathered sweep
        assertTrue(motion.continuousGlowAlpha > 0.4f)
        assertTrue(motion.heldGlowAlpha > motion.continuousGlowAlpha)
        assertTrue(motion.rise)
        assertTrue(motion.feather)
        assertFalse(motion.shimmer)

        // Word Lift: zero glow (even with blur on), crisp unfeathered sweep, much taller lift + word pop
        assertEquals(0f, lift.continuousGlowAlpha, 0.001f)
        assertEquals(0f, lift.heldGlowAlpha, 0.001f)
        assertTrue(lift.rise)
        assertTrue("Word Lift rise (${lift.riseAmountDp}) must clearly exceed Rise & Glow (${motion.riseAmountDp})", lift.riseAmountDp >= motion.riseAmountDp * 2f)
        assertTrue(lift.wordPopScale > 1.02f)
        assertFalse(lift.feather)
        assertFalse(lift.shimmer)

        // Wave: horizontal shimmer, zero vertical word lift
        assertTrue(wave.shimmer)
        assertFalse(wave.rise)

        // Plain: all effects off
        assertFalse(plain.rise)
        assertFalse(plain.shimmer)
        assertFalse(plain.feather)
        assertEquals(0f, plain.continuousGlowAlpha, 0.001f)
        assertEquals(0f, plain.heldGlowAlpha, 0.001f)

        // Subtle strip mode (Default / Vinyl) scales down cleanly while preserving distinction
        val stripMotion = lyricsStyleVisualSpec(LyricsStyle.MOTION, subtle = true, effects = true, blur = true)
        val stripLift = lyricsStyleVisualSpec(LyricsStyle.LIFT, subtle = true, effects = true, blur = true)
        assertTrue(stripMotion.continuousGlowAlpha > 0f && stripMotion.continuousGlowAlpha < motion.continuousGlowAlpha)
        assertEquals(0f, stripLift.continuousGlowAlpha, 0.001f)
        assertTrue(stripLift.riseAmountDp > stripMotion.riseAmountDp)
        assertTrue(stripLift.riseAmountDp < lift.riseAmountDp)
    }

    @Test
    fun posterOverlapsIgnoresSequentialBackToBackLinesAndDetectsTrueVocalOverlap() {
        val entries = listOf(
            PosterLineEntry(
                LyricLine(
                    timeMs = 1_000L,
                    text = "Sequential first line",
                    words = listOf(LyricWord(1_000L, 3_000L, "Sequential")),
                ),
            ),
            PosterLineEntry(
                LyricLine(
                    timeMs = 3_000L,
                    text = "Sequential second line",
                    words = listOf(LyricWord(3_000L, 6_000L, "Second")),
                ),
            ),
            PosterLineEntry(
                LyricLine(
                    timeMs = 5_400L,
                    text = "(Backing vocal mid-line)",
                    words = listOf(LyricWord(5_400L, 6_500L, "(Backing)")),
                ),
                isBackground = true,
            ),
        )
        val enterAts = posterEnterTimes(entries)
        val ends = longArrayOf(3_000L, 6_000L, 6_500L)
        val overlaps = posterOverlapsOf(entries, ends, enterAts)

        assertFalse("Back-to-back sequential lines must not stack/shrink", overlaps[0])
        assertTrue("True overlapping 2nd voice must be flagged as overlap", overlaps[1])
        assertFalse(overlaps[2])
    }

    @Test
    fun balancedPosterWrapAvoidsOrphanLastWordAndRespectsFitWidth() {
        // 6 words of width 60 each + space 10 in fitWidth 280:
        // Greedy would put 4 words (270) on row 0 and 2 words (130) on row 1, or with 5 words -> 4 + 1 orphan!
        val fiveWords = floatArrayOf(60f, 60f, 60f, 60f, 60f)
        val rows = balancedPosterWrap(fiveWords, space = 10f, fitWidth = 280f)
        assertEquals(5, rows.size)
        val row0Count = rows.count { it == 0 }
        val row1Count = rows.count { it == 1 }
        assertTrue("Balanced wrap should split 5 words into 3+2 or 2+3, not 4+1 orphan (got $row0Count+$row1Count)", row0Count in 2..3 && row1Count in 2..3)
    }

    @Test
    fun posterStackFitScaleShrinksSmoothlyForMidLineSecondVoiceWithoutClipping() {
        // Solo line fits container -> scale 1f
        assertEquals(1f, posterStackFitScale(floatArrayOf(140f), floatArrayOf(1f), gapPx = 12f, containerHeightPx = 160f), 0.001f)

        // 2nd voice enters mid-line (hold = 1f): total = 140 + 12 + 60 = 212 > 160
        val scale = posterStackFitScale(floatArrayOf(140f, 60f), floatArrayOf(1f, 1f), gapPx = 12f, containerHeightPx = 160f)
        assertTrue("Scale must shrink below 1f when stacked voices exceed height ($scale)", scale < 1f)
        assertTrue("Scaled stack height must stay <= container height", (140f + 12f + 60f) * scale <= 160.01f)
    }

    @Test
    fun resolveLyricsLinesSwapsPrimaryAndSecondaryCleanly() {
        val original = listOf(LyricLine(timeMs = 1_000L, text = "사랑해"))
        val romanized = listOf(LyricLine(timeMs = 1_000L, text = "Saranghae"))

        val (noSecPrimary, noSecSub) = resolveLyricsLines(original, activeSecondary = null, swap = true)
        assertEquals(original, noSecPrimary)
        assertNull(noSecSub)

        val (defaultPrimary, defaultSub) = resolveLyricsLines(original, activeSecondary = romanized, swap = false)
        assertEquals(original, defaultPrimary)
        assertEquals(romanized, defaultSub)

        val (swappedPrimary, swappedSub) = resolveLyricsLines(original, activeSecondary = romanized, swap = true)
        assertEquals(romanized, swappedPrimary)
        assertEquals(original, swappedSub)
    }

    @Test
    fun posterTimedWordsSplitsTranslatedSingleWordTokensForMultiRowWrap() {
        val translatedLine = LyricLine(
            timeMs = 10_000L,
            text = "pug ppajyeossdan ge jung-yohan geoji",
            words = listOf(LyricWord(10_000L, 13_500L, "pug ppajyeossdan ge jung-yohan geoji")),
        )
        val words = posterTimedWords(translatedLine, nextStartMs = 14_000L)
        assertEquals(listOf("pug", "ppajyeossdan", "ge", "jung-yohan", "geoji"), words.map { it.text })
        assertEquals(10_000L, words.first().startMs)
        assertEquals(13_500L, words.last().endMs)
        for (i in 0 until words.lastIndex) {
            assertTrue("Sub-word end must be > start", words[i].endMs > words[i].startMs)
            assertTrue("Sub-words must be monotonically ordered", words[i + 1].startMs >= words[i].startMs)
        }
    }

    @Test
    fun posterTimedWordsSplitsLongUnspacedCjkSingleWordTokenAndKeepsPunctuationAttached() {
        val cjkLine = LyricLine(
            timeMs = 2_000L,
            text = "そんな噂の中のプロブレムだよ。",
            words = listOf(LyricWord(2_000L, 5_000L, "そんな噂の中のプロブレムだよ。")),
        )
        val words = posterTimedWords(cjkLine, nextStartMs = 6_000L)
        assertTrue("Unspaced CJK translated token should split into multiple wrappable segments (got ${words.size})", words.size > 1)
        assertTrue("Trailing Japanese punctuation must remain attached to final segment", words.last().text.endsWith("。"))
        assertEquals(2_000L, words.first().startMs)
        assertEquals(5_000L, words.last().endMs)

        val punctuatedLatin = LyricLine(
            timeMs = 1_000L,
            text = "wonderful! mother-in-law",
            words = listOf(
                LyricWord(1_000L, 2_000L, "wonderful!"),
                LyricWord(2_000L, 3_000L, "mother-in-law"),
            ),
        )
        val latinWords = posterTimedWords(punctuatedLatin, nextStartMs = 4_000L)
        assertEquals(listOf("wonderful!", "mother-in-law"), latinWords.map { it.text })
    }

    @Test
    fun posterOverlapsOfIgnoresBriefSameVoiceTailButStacksCrossVoiceOverlap() {
        val entries = listOf(
            PosterLineEntry(
                LyricLine(
                    timeMs = 1_000L,
                    text = "Lead line one",
                    words = listOf(LyricWord(1_000L, 3_200L, "Lead line one")),
                ),
            ),
            PosterLineEntry(
                LyricLine(
                    timeMs = 3_000L,
                    text = "Lead line two",
                    words = listOf(LyricWord(3_000L, 5_200L, "Lead line two")),
                ),
            ),
            PosterLineEntry(
                LyricLine(
                    timeMs = 5_000L,
                    text = "(Backing vocal)",
                    words = listOf(LyricWord(5_000L, 6_000L, "(Backing vocal)")),
                ),
                isBackground = true,
            ),
        )
        val enterAts = posterEnterTimes(entries)
        val ends = longArrayOf(3_200L, 5_200L, 6_000L)
        val overlaps = posterOverlapsOf(entries, ends, enterAts)

        assertFalse("Brief 200ms same-voice tail must crossfade solo instead of stacking", overlaps[0])
        assertTrue("200ms overlapping backing vocal must stack and auto-shrink", overlaps[1])
    }
}
