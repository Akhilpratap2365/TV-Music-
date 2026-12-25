package com.music.bitchord.ui.player

import com.music.bitchord.data.NerdStats
import com.music.bitchord.data.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DirectFileQualityBadgeTest {

    @Test
    fun directFileClassificationCoversLocalDownloadedSmbAndWebDav() {
        val localContent = Song(
            videoId = "content://media/external/audio/media/42",
            title = "Local",
            artist = "Artist",
            thumbnailUrl = null,
            localUri = "content://media/external/audio/media/42",
        )
        val localPathOnly = Song(
            videoId = "/storage/emulated/0/Music/track.flac",
            title = "Path",
            artist = "Artist",
            thumbnailUrl = null,
            localPath = "/storage/emulated/0/Music/track.flac",
        )
        val downloadedYouTube = Song(
            videoId = "dQw4w9WgXcQ",
            title = "Downloaded",
            artist = "Artist",
            thumbnailUrl = null,
            localUri = "file:///data/user/0/app/files/dl.flac",
        )
        val smbTrack = Song(
            videoId = "smb:nas/music/track.flac",
            title = "SMB",
            artist = "Artist",
            thumbnailUrl = null,
            localUri = "smb://nas/music/track.flac",
        )
        val webDavTrack = Song(
            videoId = "webdav:https://nas.local/track.flac",
            title = "WebDAV",
            artist = "Artist",
            thumbnailUrl = null,
            localUri = "https://nas.local/track.flac",
        )
        val onlineYouTube = Song(
            videoId = "dQw4w9WgXcQ",
            title = "Online",
            artist = "Artist",
            thumbnailUrl = null,
        )
        val onlineAddon = Song(
            videoId = "src:tidal::12345",
            title = "Addon",
            artist = "Artist",
            thumbnailUrl = null,
        )

        assertTrue(localContent.isDirectFilePlayback)
        assertTrue(localPathOnly.isDirectFilePlayback)
        assertTrue(downloadedYouTube.isDirectFilePlayback)
        assertTrue(smbTrack.isDirectFilePlayback)
        assertTrue(webDavTrack.isDirectFilePlayback)
        assertFalse(onlineYouTube.isDirectFilePlayback)
        assertFalse(onlineAddon.isDirectFilePlayback)
    }

    @Test
    fun upgradingQualityBadgeNeverShowsForDirectFiles() {
        // Local / downloaded / SMB / WebDAV buffering with Lossless quality setting must NEVER show "Upgrading quality".
        assertFalse(
            shouldShowUpgradingQualityBadge(
                isDirectFilePlayback = true,
                isLoading = true,
                stillRacing = true,
                losslessRequested = true,
                nerdStats = null,
            ),
        )
        // Online track buffering before decoder reports stats SHOULD show "Upgrading quality".
        assertTrue(
            shouldShowUpgradingQualityBadge(
                isDirectFilePlayback = false,
                isLoading = true,
                stillRacing = false,
                losslessRequested = true,
                nerdStats = null,
            ),
        )
        // Online track already decoded as lossy while module race is active SHOULD show "Upgrading quality".
        val opusSnapshot = NerdStats.Snapshot(
            mimeType = "audio/opus",
            bitrateKbps = 160,
            sampleRateHz = 48_000,
            channels = 2,
        )
        assertTrue(
            shouldShowUpgradingQualityBadge(
                isDirectFilePlayback = false,
                isLoading = false,
                stillRacing = true,
                losslessRequested = false,
                nerdStats = opusSnapshot,
            ),
        )
        // Online track already decoded as lossless stops showing "Upgrading quality".
        val flacSnapshot = NerdStats.Snapshot(
            mimeType = "audio/flac",
            bitrateKbps = 950,
            sampleRateHz = 44_100,
            channels = 2,
            bitDepth = 16,
        )
        assertFalse(
            shouldShowUpgradingQualityBadge(
                isDirectFilePlayback = false,
                isLoading = false,
                stillRacing = true,
                losslessRequested = true,
                nerdStats = flacSnapshot,
            ),
        )
    }

    @Test
    fun unconfirmedNullMimeNeverReportsHighQualityAndMismatchedMediaIdIsIgnored() {
        // Simulates resolveLocalBitrate finishing before ExoPlayer reports the FLAC/WAV codec.
        val unconfirmedLocalFlac = NerdStats.Snapshot(
            mimeType = null,
            bitrateKbps = 1411,
            sampleRateHz = null,
            channels = null,
            mediaId = "content://media/external/audio/media/99",
        )
        assertFalse(unconfirmedLocalFlac.isLossless)
        assertFalse(unconfirmedLocalFlac.isHiQuality)
        assertFalse(unconfirmedLocalFlac.isMediumQuality)
        assertFalse(unconfirmedLocalFlac.isLowQuality)

        // Confirmed 320 kbps MP3 still reports High Quality.
        val confirmedMp3 = NerdStats.Snapshot(
            mimeType = "audio/mpeg",
            bitrateKbps = 320,
            sampleRateHz = 44_100,
            channels = 2,
            mediaId = "content://media/external/audio/media/10",
        )
        assertFalse(confirmedMp3.isLossless)
        assertTrue(confirmedMp3.isHiQuality)

        // Outgoing track's stats must not leak onto the incoming song during a track switch.
        assertNull(matchingNerdStatsForSong(confirmedMp3, "content://media/external/audio/media/99"))
        assertEquals(confirmedMp3, matchingNerdStatsForSong(confirmedMp3, "content://media/external/audio/media/10"))
        val untagged = NerdStats.Snapshot(mimeType = "audio/flac", bitrateKbps = 950, sampleRateHz = 44_100, channels = 2)
        assertEquals(untagged, matchingNerdStatsForSong(untagged, "any-song"))
    }
}
