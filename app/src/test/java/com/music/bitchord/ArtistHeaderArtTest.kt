package com.music.bitchord

import com.music.bitchord.data.canvas.AppleArtistArt
import com.music.bitchord.data.canvas.ArtistSignature
import com.music.bitchord.ui.screens.artistHeaderArtUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArtistHeaderArtTest {

    private val signature = ArtistSignature("https://example.invalid/signature.svg", 2.5f, "svg")
    private val appleLogo = AppleArtistArt(
        heroUrl = "https://example.invalid/hero.jpg",
        logoUrl = "https://example.invalid/logo.png",
        logoAspect = 2f,
        videoUrl = null,
        background = 0,
        accent = 0,
        keyColor = null,
    )
    private val appleWithoutLogo = appleLogo.copy(logoUrl = null)

    @Test
    fun appleTitleLogoAlwaysWinsOverSignature() {
        assertEquals("https://example.invalid/logo.png", artistHeaderArtUrl(appleLogo, signature, appleChecked = true))
        assertEquals("https://example.invalid/logo.png", artistHeaderArtUrl(appleLogo, signature, appleChecked = false))
    }

    @Test
    fun signatureWaitsForAppleLookupToSettle() {
        assertNull(artistHeaderArtUrl(appleWithoutLogo, signature, appleChecked = false))
    }

    @Test
    fun signatureIsUsedWhenAppleHasNoTitleLogo() {
        assertEquals("https://example.invalid/signature.svg", artistHeaderArtUrl(appleWithoutLogo, signature, appleChecked = true))
        assertEquals("https://example.invalid/signature.svg", artistHeaderArtUrl(null, signature, appleChecked = true))
    }

    @Test
    fun noArtWhenNeitherProviderHasAnything() {
        assertNull(artistHeaderArtUrl(null, null, appleChecked = true))
        assertNull(artistHeaderArtUrl(appleWithoutLogo, null, appleChecked = true))
    }
}
