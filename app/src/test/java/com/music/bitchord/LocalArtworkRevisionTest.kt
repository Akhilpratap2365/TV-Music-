package com.music.bitchord

import com.music.bitchord.data.LocalArtwork
import com.music.bitchord.data.LocalArtworkDecoder
import com.music.bitchord.data.localArtworkRevisionToken
import java.io.FileNotFoundException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalArtworkRevisionTest {

    @Test
    fun embeddedArtworkRevisionIncludesMillisecondsAndFileSize() {
        val original = localArtworkRevisionToken(
            modifiedMs = 1_700_000_000_001L,
            sizeBytes = 4_096L,
            sidecarSignatures = emptyList(),
        )

        assertNotEquals(
            original,
            localArtworkRevisionToken(1_700_000_000_002L, 4_096L, emptyList()),
        )
        assertNotEquals(
            original,
            localArtworkRevisionToken(1_700_000_000_001L, 4_097L, emptyList()),
        )
    }

    @Test
    fun sidecarRevisionChangesTheArtworkKeyWithoutChangingAudio() {
        val original = localArtworkRevisionToken(1_000L, 8_000L, listOf("cover.jpg:10:20"))
        val replaced = localArtworkRevisionToken(1_000L, 8_000L, listOf("cover.jpg:11:21"))

        assertNotEquals(original, replaced)
        assertEquals(original, localArtworkRevisionToken(1_000L, 8_000L, listOf("cover.jpg:10:20")))
        assertEquals("r${LocalArtwork.REVISION_VERSION}:", original.substring(0, 3))
    }

    @Test
    fun fileNotFoundCountsAsAbsentWhileTransientIoErrorsDoNot() {
        assertTrue(LocalArtworkDecoder.isAbsentArtworkFailure(FileNotFoundException("No album art")))
        assertFalse(LocalArtworkDecoder.isAbsentArtworkFailure(IOException("Storage busy")))
        assertFalse(LocalArtworkDecoder.isAbsentArtworkFailure(SecurityException("Permission denied")))
    }

    @Test
    fun negativeCacheRevisionIncrementsWhenMissingCoverRecordedAndCleared() {
        LocalArtwork.clearKnownMissingForTest()
        val before = LocalArtwork.negativeCacheRevision.value
        val fakeUrl = "localcover:r4:1:2|content%3A%2F%2Fmedia%2Fexternal%2Faudio%2Falbumart%2F999"
        LocalArtwork.markKnownMissingForTest(fakeUrl)
        assertTrue(LocalArtwork.isKnownMissing(fakeUrl))
        assertTrue(LocalArtwork.negativeCacheRevision.value > before)

        val afterMark = LocalArtwork.negativeCacheRevision.value
        LocalArtwork.clearKnownMissingForTest()
        assertFalse(LocalArtwork.isKnownMissing(fakeUrl))
        assertTrue(LocalArtwork.negativeCacheRevision.value > afterMark)
    }
}
