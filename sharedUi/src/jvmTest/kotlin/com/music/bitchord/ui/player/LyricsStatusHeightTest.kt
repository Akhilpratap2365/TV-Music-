package com.music.bitchord.ui.player

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsStatusHeightTest {

    @Test
    fun lineHeightOrFallbackReturnsFallbackForUnspecifiedLineHeight() {
        val defaultDensity = Density(density = 3f, fontScale = 1f)
        val scaledDensity = Density(density = 3f, fontScale = 1.35f)

        assertEquals(24.dp, with(defaultDensity) { lineHeightOrFallback(TextUnit.Unspecified, 24.dp) })
        assertEquals(24.dp, with(scaledDensity) { lineHeightOrFallback(TextUnit.Unspecified, 24.dp) })
    }

    @Test
    fun lineHeightOrFallbackReturnsFallbackForEmLineHeight() {
        val density = Density(density = 2.75f, fontScale = 1.2f)

        assertEquals(24.dp, with(density) { lineHeightOrFallback(1.5.em, 24.dp) })
    }

    @Test
    fun lineHeightOrFallbackConvertsSpLineHeightWithFontScale() {
        val standard = Density(density = 2f, fontScale = 1f)
        val scaled = Density(density = 2f, fontScale = 1.3f)

        assertEquals(19f, with(standard) { lineHeightOrFallback(19.sp, 24.dp).value }, 0.01f)
        assertEquals(24.7f, with(scaled) { lineHeightOrFallback(19.sp, 24.dp).value }, 0.01f)
    }
}
