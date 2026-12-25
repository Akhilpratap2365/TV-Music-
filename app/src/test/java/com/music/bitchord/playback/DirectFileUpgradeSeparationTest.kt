package com.music.bitchord.playback

import com.music.bitchord.data.model.Song
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectFileUpgradeSeparationTest {

    @Test
    fun onlyBitchordVirtualSchemeIsEligibleForQualityUpgrades() {
        assertTrue(QualityUpgrade.isUpgradableScheme("bitchord"))
        assertTrue(QualityUpgrade.isUpgradableScheme("BITCHORD"))
        assertFalse(QualityUpgrade.isUpgradableScheme("file"))
        assertFalse(QualityUpgrade.isUpgradableScheme("content"))
        assertFalse(QualityUpgrade.isUpgradableScheme("smb"))
        assertFalse(QualityUpgrade.isUpgradableScheme("http"))
        assertFalse(QualityUpgrade.isUpgradableScheme("https"))
        assertFalse(QualityUpgrade.isUpgradableScheme(null))
    }

    @Test
    fun hasYouTubeOriginalExcludesLocalSmbAndWebDavButPreservesYouTubeDownloadsForFallback() {
        val local = Song(videoId = "content://media/audio/1", title = "A", artist = "B", thumbnailUrl = null)
        val file = Song(videoId = "file:///music/a.flac", title = "A", artist = "B", thumbnailUrl = null)
        val path = Song(videoId = "/storage/emulated/0/a.flac", title = "A", artist = "B", thumbnailUrl = null)
        val smb = Song(videoId = "smb:nas/share/a.flac", title = "A", artist = "B", thumbnailUrl = null)
        val webdav = Song(videoId = "webdav:https://nas/a.flac", title = "A", artist = "B", thumbnailUrl = null)
        val ytDownloaded = Song(
            videoId = "dQw4w9WgXcQ",
            title = "A",
            artist = "B",
            thumbnailUrl = null,
            localUri = "file:///cache/dl.flac",
        )

        assertFalse(local.hasYouTubeOriginal())
        assertFalse(file.hasYouTubeOriginal())
        assertFalse(path.hasYouTubeOriginal())
        assertFalse(smb.hasYouTubeOriginal())
        assertFalse(webdav.hasYouTubeOriginal())
        assertTrue(ytDownloaded.hasYouTubeOriginal())
        assertTrue(ytDownloaded.isDirectFilePlayback)
    }
}
