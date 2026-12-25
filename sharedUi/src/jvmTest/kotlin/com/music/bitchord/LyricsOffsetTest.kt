package com.music.bitchord

import com.music.bitchord.ui.player.MAX_LYRICS_OFFSET_MS
import com.music.bitchord.ui.player.MIN_LYRICS_OFFSET_MS
import com.music.bitchord.ui.player.adjustedLyricsPosition
import com.music.bitchord.ui.player.adjustedLyricsSeekTarget
import com.music.bitchord.ui.player.effectiveLyricsOffsetMs
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsOffsetTest {
    @Test
    fun `positive offset delays lyrics`() {
        assertEquals(8_500L, adjustedLyricsPosition(positionMs = 10_000L, offsetMs = 1_500))
    }

    @Test
    fun `negative offset advances lyrics`() {
        assertEquals(11_500L, adjustedLyricsPosition(positionMs = 10_000L, offsetMs = -1_500))
    }

    @Test
    fun `offset never produces a negative lyric clock`() {
        assertEquals(0L, adjustedLyricsPosition(positionMs = 500L, offsetMs = 1_500))
    }

    @Test
    fun `seeking a lyric includes its offset`() {
        assertEquals(11_500L, adjustedLyricsSeekTarget(lineTimeMs = 10_000L, offsetMs = 1_500))
        assertEquals(8_500L, adjustedLyricsSeekTarget(lineTimeMs = 10_000L, offsetMs = -1_500))
    }

    @Test
    fun `effective offset combines global and per-song offsets additively`() {
        assertEquals(300, effectiveLyricsOffsetMs(globalOffsetMs = 300, perSongOffsetMs = 0))
        assertEquals(-500, effectiveLyricsOffsetMs(globalOffsetMs = 0, perSongOffsetMs = -500))
        assertEquals(-200, effectiveLyricsOffsetMs(globalOffsetMs = 300, perSongOffsetMs = -500))
        assertEquals(700, effectiveLyricsOffsetMs(globalOffsetMs = 300, perSongOffsetMs = 400))
    }

    @Test
    fun `effective offset clamps combined result to valid bounds`() {
        assertEquals(MAX_LYRICS_OFFSET_MS, effectiveLyricsOffsetMs(globalOffsetMs = 4_000, perSongOffsetMs = 2_500))
        assertEquals(MIN_LYRICS_OFFSET_MS, effectiveLyricsOffsetMs(globalOffsetMs = -4_000, perSongOffsetMs = -2_500))
    }
}
