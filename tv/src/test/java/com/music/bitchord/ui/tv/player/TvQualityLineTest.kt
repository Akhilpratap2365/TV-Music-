package com.music.bitchord.ui.tv.player

import com.music.bitchord.data.NerdStats
import com.music.bitchord.data.settings.ReplayGainMode
import com.music.bitchord.ui.tv.dialogs.buildVersionLabel
import com.music.bitchord.ui.tv.dialogs.replayGainSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class TvQualityLineTest {

    @Test
    fun matchingTvNerdStats_rejectsStaleSnapshotFromDifferentTrack() {
        val onlineStats = NerdStats.Snapshot(
            mimeType = "audio/flac",
            bitrateKbps = 920,
            sampleRateHz = 44100,
            channels = 2,
            bitDepth = 16,
            mediaId = "yt_online_123",
        )
        assertNull(matchingTvNerdStats(onlineStats, "content://media/external/audio/media/42"))
        assertSame(onlineStats, matchingTvNerdStats(onlineStats, "yt_online_123"))
    }

    @Test
    fun matchingTvNerdStats_allowsNullMediaIdAndHandlesNullSnapshot() {
        val legacyStats = NerdStats.Snapshot(
            mimeType = "audio/alac",
            bitrateKbps = 1100,
            sampleRateHz = 48000,
            channels = 2,
            bitDepth = 24,
            mediaId = null,
        )
        assertSame(legacyStats, matchingTvNerdStats(legacyStats, "any_track"))
        assertNull(matchingTvNerdStats(null, "any_track"))
    }

    @Test
    fun streamDetail_formatsAiffMkaAndLosslessCodecs() {
        val aiff = NerdStats.Snapshot(
            mimeType = "audio/x-aiff",
            bitrateKbps = 2304,
            sampleRateHz = 96000,
            channels = 2,
            bitDepth = 24,
            sourceName = "Local",
        )
        assertEquals("AIFF · 24-bit/96 kHz · 2304 kbps", streamDetail(aiff))
        assertEquals("AIFF · 24-bit/96 kHz · 2304 kbps", streamDetail(aiff, "YouTube Music"))
        assertEquals("AIFF · 24-bit/96 kHz · 2304 kbps", streamDetail(aiff, "Spotify"))
        assertEquals("AIFF · 24-bit/96 kHz · 2304 kbps", streamDetail(aiff, "Apple Music"))

        val mka = NerdStats.Snapshot(
            mimeType = "audio/x-matroska",
            bitrateKbps = 1411,
            sampleRateHz = 44100,
            channels = 2,
            bitDepth = 16,
        )
        assertEquals("MKA · 16-bit/44.1 kHz · 1411 kbps", streamDetail(mka))
    }

    @Test
    fun versionAndReplayGainLabels_formatCleanly() {
        assertEquals("1.21.3", buildVersionLabel("1.21.3", ""))
        assertEquals("1.21.3 (b42)", buildVersionLabel("1.21.3", "42"))
        assertEquals("Off", replayGainSummary(ReplayGainMode.OFF, 2f))
        assertEquals("Track", replayGainSummary(ReplayGainMode.TRACK, 0f))
        assertEquals("Album · +1.5 dB", replayGainSummary(ReplayGainMode.ALBUM, 1.5f))
        assertEquals("Smart · -2.0 dB", replayGainSummary(ReplayGainMode.SMART, -2f))
    }
}
