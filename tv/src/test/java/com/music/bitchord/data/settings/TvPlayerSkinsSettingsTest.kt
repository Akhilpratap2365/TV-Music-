package com.music.bitchord.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TvPlayerSkinsSettingsTest {

    private lateinit var fakePrefs: FakeSharedPreferences

    @Before
    fun setUp() {
        fakePrefs = FakeSharedPreferences()
        TvSettings.init(fakePrefs)
    }

    @Test
    fun defaultsAreSafeAndSmartLyricsModeAppliesPerSkin() {
        assertEquals(NowPlayingLayout.DEFAULT, TvSettings.tvPlayerLayout.value)
        assertNull(TvSettings.tvLyricsMode.value)
        assertTrue(TvSettings.tvVinylFullDisc.value)
        assertEquals(VinylColorMode.BLACK, TvSettings.tvVinylColorMode.value)
        assertEquals(VinylFinish.PLAIN, TvSettings.tvVinylFinish.value)
        assertTrue(TvSettings.tvPosterVisualizer.value)
        assertTrue(TvSettings.tvPosterAnimatedArtwork.value)
        assertTrue(TvSettings.tvTapeDeckWholeReels.value)
        assertFalse(TvSettings.tvTapeDeckReelsLevel.value)
        assertEquals(ReelFinish.ALUMINUM, TvSettings.tvTapeDeckReelFinish.value)
        assertEquals(ReelColorMode.NATURAL, TvSettings.tvTapeDeckColorMode.value)
        assertEquals(TapeColor.BROWN, TvSettings.tvTapeDeckTapeColor.value)
        assertEquals(ReelCover.CENTER, TvSettings.tvTapeDeckReelCover.value)

        assertTrue(TvSettings.tvSpeakerFull.value)
        assertEquals(SpeakerConeFinish.PAPER, TvSettings.tvSpeakerConeFinish.value)
        assertEquals(SpeakerColorMode.GRAPHITE, TvSettings.tvSpeakerColorMode.value)
        assertTrue(TvSettings.tvSpeakerMoveWithMusic.value)

        // Interactive Lyrics is the default across all layouts when explicit mode is null
        assertEquals(TvLyricsMode.INTERACTIVE, effectiveTvLyricsMode(NowPlayingLayout.DEFAULT, null))
        assertEquals(TvLyricsMode.INTERACTIVE, effectiveTvLyricsMode(NowPlayingLayout.VINYL, null))
        assertEquals(TvLyricsMode.INTERACTIVE, effectiveTvLyricsMode(NowPlayingLayout.POSTER, null))
        assertEquals(TvLyricsMode.INTERACTIVE, effectiveTvLyricsMode(NowPlayingLayout.TAPE_DECK, null))
        assertEquals(TvLyricsMode.INTERACTIVE, effectiveTvLyricsMode(NowPlayingLayout.SPEAKER, null))

        // Explicit selection overrides across all 5 skins
        assertEquals(TvLyricsMode.INTERACTIVE, effectiveTvLyricsMode(NowPlayingLayout.DEFAULT, TvLyricsMode.INTERACTIVE))
        assertEquals(TvLyricsMode.INTERACTIVE, effectiveTvLyricsMode(NowPlayingLayout.VINYL, TvLyricsMode.INTERACTIVE))
        assertEquals(TvLyricsMode.NORMAL, effectiveTvLyricsMode(NowPlayingLayout.POSTER, TvLyricsMode.NORMAL))
        assertEquals(TvLyricsMode.INTERACTIVE, effectiveTvLyricsMode(NowPlayingLayout.TAPE_DECK, TvLyricsMode.INTERACTIVE))
        assertEquals(TvLyricsMode.INTERACTIVE, effectiveTvLyricsMode(NowPlayingLayout.SPEAKER, TvLyricsMode.INTERACTIVE))
    }

    @Test
    fun preferencesPersistAcrossReinit() {
        TvSettings.setTvPlayerLayout(NowPlayingLayout.VINYL)
        TvSettings.setTvLyricsMode(TvLyricsMode.INTERACTIVE)
        TvSettings.setTvVinylFullDisc(false)
        TvSettings.setTvVinylColorMode(VinylColorMode.ALBUM)
        TvSettings.setTvVinylFinish(VinylFinish.GOLD_RECORD)
        TvSettings.setTvPosterVisualizer(false)
        TvSettings.setTvPosterAnimatedArtwork(false)
        TvSettings.setTvTapeDeckWholeReels(false)
        TvSettings.setTvTapeDeckReelsLevel(true)
        TvSettings.setTvTapeDeckReelFinish(ReelFinish.GOLD)
        TvSettings.setTvTapeDeckColorMode(ReelColorMode.ALBUM)
        TvSettings.setTvTapeDeckTapeColor(TapeColor.BLACK)
        TvSettings.setTvTapeDeckReelCover(ReelCover.FULL)

        // Reset in-memory values by loading a fresh empty prefs first, then reload fakePrefs
        TvSettings.init(FakeSharedPreferences())
        assertEquals(NowPlayingLayout.DEFAULT, TvSettings.tvPlayerLayout.value)

        TvSettings.init(fakePrefs)
        assertEquals(NowPlayingLayout.VINYL, TvSettings.tvPlayerLayout.value)
        assertEquals(TvLyricsMode.INTERACTIVE, TvSettings.tvLyricsMode.value)
        assertFalse(TvSettings.tvVinylFullDisc.value)
        assertEquals(VinylColorMode.ALBUM, TvSettings.tvVinylColorMode.value)
        assertEquals(VinylFinish.GOLD_RECORD, TvSettings.tvVinylFinish.value)
        assertFalse(TvSettings.tvPosterVisualizer.value)
        assertFalse(TvSettings.tvPosterAnimatedArtwork.value)
        assertFalse(TvSettings.tvTapeDeckWholeReels.value)
        assertTrue(TvSettings.tvTapeDeckReelsLevel.value)
        assertEquals(ReelFinish.GOLD, TvSettings.tvTapeDeckReelFinish.value)
        assertEquals(ReelColorMode.ALBUM, TvSettings.tvTapeDeckColorMode.value)
        assertEquals(TapeColor.BLACK, TvSettings.tvTapeDeckTapeColor.value)
        assertEquals(ReelCover.FULL, TvSettings.tvTapeDeckReelCover.value)
    }

    @Test
    fun speakerChoicesPersistAcrossReinit() {
        TvSettings.setTvPlayerLayout(NowPlayingLayout.SPEAKER)
        TvSettings.setTvSpeakerFull(false)
        TvSettings.setTvSpeakerConeFinish(SpeakerConeFinish.ALUMINUM)
        TvSettings.setTvSpeakerColorMode(SpeakerColorMode.ALBUM)
        TvSettings.setTvSpeakerMoveWithMusic(false)

        TvSettings.init(FakeSharedPreferences())
        assertEquals(NowPlayingLayout.DEFAULT, TvSettings.tvPlayerLayout.value)
        assertTrue(TvSettings.tvSpeakerFull.value)

        TvSettings.init(fakePrefs)
        assertEquals(NowPlayingLayout.SPEAKER, TvSettings.tvPlayerLayout.value)
        assertFalse(TvSettings.tvSpeakerFull.value)
        assertEquals(SpeakerConeFinish.ALUMINUM, TvSettings.tvSpeakerConeFinish.value)
        assertEquals(SpeakerColorMode.ALBUM, TvSettings.tvSpeakerColorMode.value)
        assertFalse(TvSettings.tvSpeakerMoveWithMusic.value)
    }

    @Test
    fun corruptStoredEnumStringsFallBackSafely() {
        fakePrefs.edit()
            .putString("tv_player_layout", "BOGUS_SKIN")
            .putString("tv_lyrics_mode", "UNKNOWN_MODE")
            .putString("tv_vinyl_color_mode", "CUSTOM")
            .putString("tv_vinyl_finish", "NOT_A_FINISH")
            .putString("tv_tape_deck_reel_finish", "PLASTIC")
            .putString("tv_tape_deck_color_mode", "CUSTOM")
            .putString("tv_tape_deck_tape_color", "NEON")
            .putString("tv_tape_deck_reel_cover", "INVALID")
            .putString("tv_speaker_cone_finish", "WOOD")
            .putString("tv_speaker_color_mode", "CUSTOM")
            .apply()

        TvSettings.init(fakePrefs)

        assertEquals(NowPlayingLayout.DEFAULT, TvSettings.tvPlayerLayout.value)
        assertNull(TvSettings.tvLyricsMode.value)
        assertEquals(VinylColorMode.BLACK, TvSettings.tvVinylColorMode.value)
        assertEquals(VinylFinish.PLAIN, TvSettings.tvVinylFinish.value)
        assertEquals(ReelFinish.ALUMINUM, TvSettings.tvTapeDeckReelFinish.value)
        assertEquals(ReelColorMode.NATURAL, TvSettings.tvTapeDeckColorMode.value)
        assertEquals(TapeColor.BROWN, TvSettings.tvTapeDeckTapeColor.value)
        assertEquals(ReelCover.CENTER, TvSettings.tvTapeDeckReelCover.value)
        assertEquals(SpeakerConeFinish.PAPER, TvSettings.tvSpeakerConeFinish.value)
        assertEquals(SpeakerColorMode.GRAPHITE, TvSettings.tvSpeakerColorMode.value)
    }

    @Test
    fun allSixteenVinylFinishesHaveReadableLabelsAndLayoutSummaries() {
        assertEquals(16, VinylFinish.entries.size)
        val labels = VinylFinish.entries.map(::vinylFinishLabel)
        assertTrue(labels.all { it.isNotBlank() })
        assertEquals(16, labels.toSet().size)

        assertEquals("Default", tvPlayerLayoutSummary(NowPlayingLayout.DEFAULT, true))
        assertEquals("Vinyl · Full Disc", tvPlayerLayoutSummary(NowPlayingLayout.VINYL, true))
        assertEquals("Vinyl · Cropped", tvPlayerLayoutSummary(NowPlayingLayout.VINYL, false))
        assertEquals("Poster", tvPlayerLayoutSummary(NowPlayingLayout.POSTER, true))
        assertEquals("Tape deck · Whole", tvPlayerLayoutSummary(NowPlayingLayout.TAPE_DECK, true, tapeDeckWholeReels = true, tapeDeckReelsLevel = false))
        assertEquals("Tape deck · Level", tvPlayerLayoutSummary(NowPlayingLayout.TAPE_DECK, true, tapeDeckWholeReels = true, tapeDeckReelsLevel = true))
        assertEquals("Tape deck · Cropped", tvPlayerLayoutSummary(NowPlayingLayout.TAPE_DECK, true, tapeDeckWholeReels = false, tapeDeckReelsLevel = true))

        assertEquals("Speaker · Whole", tvPlayerLayoutSummary(NowPlayingLayout.SPEAKER, true, speakerFull = true))
        assertEquals("Speaker · Cropped", tvPlayerLayoutSummary(NowPlayingLayout.SPEAKER, true, speakerFull = false))

        assertEquals(3, SpeakerConeFinish.entries.map(::speakerConeFinishLabel).toSet().size)
        assertEquals("Graphite", speakerColorModeLabel(SpeakerColorMode.CUSTOM))
        assertEquals("Album Color", speakerColorModeLabel(SpeakerColorMode.ALBUM))
        val speaker = tvSpeakerAppearance(SpeakerConeFinish.WOVEN, SpeakerColorMode.CUSTOM, fullSpeaker = true, moveWithMusic = false)
        assertEquals(SpeakerConeFinish.WOVEN, speaker.finish)
        assertEquals(SpeakerColorMode.GRAPHITE, speaker.colorMode)
        assertTrue(speaker.fullSpeaker)
        assertFalse(speaker.moveWithMusic)

        assertEquals(5, ReelFinish.entries.map(::reelFinishLabel).toSet().size)
        assertEquals("Natural", reelColorModeLabel(ReelColorMode.NATURAL))
        assertEquals("Natural", reelColorModeLabel(ReelColorMode.CUSTOM))
        assertEquals("Album Color", reelColorModeLabel(ReelColorMode.ALBUM))
        assertEquals(2, TapeColor.entries.map(::tapeColorLabel).toSet().size)
        assertEquals(3, ReelCover.entries.map(::reelCoverLabel).toSet().size)

        val tapeAppearance = tvTapeDeckAppearance(ReelFinish.CHROME, ReelColorMode.CUSTOM, TapeColor.BLACK, ReelCover.WHOLE_REEL)
        assertEquals(ReelFinish.CHROME, tapeAppearance.finish)
        assertEquals(ReelColorMode.NATURAL, tapeAppearance.colorMode)
        assertEquals(TapeColor.BLACK, tapeAppearance.tape)
        assertEquals(ReelCover.WHOLE_REEL, tapeAppearance.cover)

        val appearance = tvVinylAppearance(VinylColorMode.ALBUM, VinylFinish.MARBLED)
        assertEquals(VinylColorMode.ALBUM, appearance.colorMode)
        assertEquals(VinylFinish.MARBLED, appearance.finish)
    }

    @Test
    fun tvLyricsStyleLabelsAndCyclingWorkCleanly() {
        assertEquals("Rise & Glow", tvLyricsStyleLabel(LyricsStyle.DEFAULT))
        assertEquals("Rise & Glow", tvLyricsStyleLabel(LyricsStyle.MOTION))
        assertEquals("Wave", tvLyricsStyleLabel(LyricsStyle.WAVE))
        assertEquals("Word Lift", tvLyricsStyleLabel(LyricsStyle.LIFT))
        assertEquals("Plain", tvLyricsStyleLabel(LyricsStyle.PLAIN))

        assertEquals(LyricsStyle.WAVE, nextTvLyricsStyle(LyricsStyle.DEFAULT, 1))
        assertEquals(LyricsStyle.WAVE, nextTvLyricsStyle(LyricsStyle.MOTION, 1))
        assertEquals(LyricsStyle.LIFT, nextTvLyricsStyle(LyricsStyle.WAVE, 1))
        assertEquals(LyricsStyle.PLAIN, nextTvLyricsStyle(LyricsStyle.LIFT, 1))
        assertEquals(LyricsStyle.MOTION, nextTvLyricsStyle(LyricsStyle.PLAIN, 1))
        assertEquals(LyricsStyle.PLAIN, nextTvLyricsStyle(LyricsStyle.MOTION, -1))
    }
}
