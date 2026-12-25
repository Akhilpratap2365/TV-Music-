package com.music.bitchord.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkContentProviderTest {

    @Test
    fun acceptsOnlyLowercase64CharSha256Keys() {
        val valid = ArtworkContentProvider.sha256Hex("https://lh3.googleusercontent.com/cover=w544-h544")
        assertEquals(64, valid.length)
        assertTrue(ArtworkContentProvider.isValidKey(valid))

        assertFalse(ArtworkContentProvider.isValidKey(null))
        assertFalse(ArtworkContentProvider.isValidKey(""))
        assertFalse(ArtworkContentProvider.isValidKey("../etc/passwd"))
        assertFalse(ArtworkContentProvider.isValidKey(valid.uppercase()))
        assertFalse(ArtworkContentProvider.isValidKey(valid.dropLast(1)))
        assertFalse(ArtworkContentProvider.isValidKey(valid + "0"))
    }

    @Test
    fun resolveOriginalReturnsNullWhenArtworkCleared() {
        val raw = "https://lh3.googleusercontent.com/original=w544-h544"
        assertEquals(null, ArtworkContentProvider.resolveOriginal(null, raw))
    }
}
