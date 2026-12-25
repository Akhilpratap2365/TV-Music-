package com.music.bitchord.ui.player

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PortraitExpandedLayoutTest {

    @Test
    fun artworkUsesTheWholeBoxWhenCreditsLiveInDeck() {
        val layout = computePortraitExpandedLayout(
            maxHeight = 406.dp,
            roomy = 406.dp,
            maxArtWidth = 387.dp,
            artTitleGap = 12.dp,
            expandedHeaderHeight = 0.dp,
            topLift = 36.dp,
        )

        assertEquals(406.dp, layout.titleTop)
        assertEquals(387.dp, layout.fullArt)
        assertTrue(layout.artTop >= (-36).dp)
        assertTrue(layout.artTop + layout.fullArt <= layout.titleTop - 12.dp)
    }

    @Test
    fun anchorsCreditsAtBottomAndExtendsFramedCoverToCameraCutoutWithStatsOn() {
        val layout = computePortraitExpandedLayout(
            maxHeight = 484.dp,
            roomy = 532.dp,
            maxArtWidth = 387.dp,
            artTitleGap = 48.dp,
            expandedHeaderHeight = 80.dp,
            topLift = 36.dp,
        )

        assertEquals(387.dp, layout.wantArt)
        assertEquals(387.dp, layout.fullArt)
        assertEquals(404.dp, layout.titleTop)
        assertTrue("Cover should extend upward into topLift", layout.artTop < -30.dp)
        assertTrue(
            "Cover bottom must stay clear of NerdAndAutomixStats above title",
            layout.artTop + layout.fullArt <= layout.titleTop - 48.dp,
        )
    }

    @Test
    fun keepsCreditsPinnedAndCoverFullSizeWhenStatsOff() {
        val layout = computePortraitExpandedLayout(
            maxHeight = 484.dp,
            roomy = 532.dp,
            maxArtWidth = 387.dp,
            artTitleGap = 20.dp,
            expandedHeaderHeight = 80.dp,
            topLift = 36.dp,
        )

        assertEquals(387.dp, layout.fullArt)
        assertEquals(404.dp, layout.titleTop)
        assertTrue(layout.artTop + layout.fullArt <= layout.titleTop - 20.dp)
    }

    @Test
    fun fullScreenModeMatchesFramedTitleTopSoTogglingDoesNotJumpCredits() {
        val framed = computePortraitExpandedLayout(
            maxHeight = 484.dp,
            roomy = 532.dp,
            maxArtWidth = 387.dp,
            artTitleGap = 48.dp,
            expandedHeaderHeight = 80.dp,
            topLift = 36.dp,
        )
        val fullScreen = computePortraitExpandedLayout(
            maxHeight = 484.dp,
            roomy = 532.dp,
            maxArtWidth = 351.dp,
            artTitleGap = 48.dp,
            expandedHeaderHeight = 80.dp,
            topLift = 0.dp,
        )

        assertEquals(framed.titleTop, fullScreen.titleTop)
        assertTrue(fullScreen.artTop >= 0.dp)
    }

    @Test
    fun compactPortraitPreviewNeverClipsAboveBoxTop() {
        val compact = computePortraitExpandedLayout(
            maxHeight = 320.dp,
            roomy = 320.dp,
            maxArtWidth = 300.dp,
            artTitleGap = 8.dp,
            expandedHeaderHeight = 78.dp,
            topLift = 0.dp,
        )

        assertEquals(234.dp, compact.fullArt)
        assertEquals(0.dp, compact.artTop)
        assertEquals(242.dp, compact.titleTop)
    }

    @Test
    fun portraitDapLiftsFramedCoverAndGrowsArtWithoutOverlap() {
        val dap360x640 = computePortraitExpandedLayout(
            maxHeight = 292.dp,
            roomy = 292.dp,
            maxArtWidth = 336.dp,
            artTitleGap = 38.dp,
            expandedHeaderHeight = 78.dp,
            topLift = 36.dp,
        )

        assertEquals(212.dp, dap360x640.fullArt)
        assertEquals((-36).dp, dap360x640.artTop)
        assertEquals(214.dp, dap360x640.titleTop)
        assertTrue(dap360x640.artTop + dap360x640.fullArt <= dap360x640.titleTop - 38.dp)

        val smallDap320x568 = computePortraitExpandedLayout(
            maxHeight = 220.dp,
            roomy = 220.dp,
            maxArtWidth = 296.dp,
            artTitleGap = 38.dp,
            expandedHeaderHeight = 78.dp,
            topLift = 36.dp,
        )

        assertEquals(140.dp, smallDap320x568.fullArt)
        assertEquals((-36).dp, smallDap320x568.artTop)
        assertEquals(142.dp, smallDap320x568.titleTop)
        assertTrue(smallDap320x568.artTop + smallDap320x568.fullArt <= smallDap320x568.titleTop - 38.dp)
    }

    @Test
    fun portraitTabletCapsCoverWidthCleanlyWithoutOverlappingCredits() {
        val tablet = computePortraitExpandedLayout(
            maxHeight = 620.dp,
            roomy = 668.dp,
            maxArtWidth = 480.dp,
            artTitleGap = 48.dp,
            expandedHeaderHeight = 80.dp,
            topLift = 36.dp,
        )

        assertEquals(480.dp, tablet.fullArt)
        assertEquals(540.dp, tablet.titleTop)
        assertTrue(tablet.artTop + tablet.fullArt <= tablet.titleTop - 48.dp)
    }

    @Test
    fun portraitLayoutPreviewStageUsesFullFramedArtworkWidth() {
        // 408.dp x 776.dp preview stage with 30.dp horizontal gutter -> maxWidth = 348.dp,
        // preview framedLift = 14.dp (clears centered drag handle pill), maxArtWidth = 384.dp.
        val preview = computePortraitExpandedLayout(
            maxHeight = 456.dp,
            roomy = 456.dp,
            maxArtWidth = 384.dp,
            artTitleGap = 18.dp,
            expandedHeaderHeight = 76.dp,
            topLift = 14.dp,
        )

        assertEquals(376.dp, preview.wantArt)
        assertEquals(376.dp, preview.fullArt)
        assertTrue("Preview framed art should clear credits", preview.artTop + preview.fullArt <= preview.titleTop - 18.dp)
        assertTrue("Preview framed art should stay clear of drag handle pill", preview.artTop >= (-14).dp)
    }
}
