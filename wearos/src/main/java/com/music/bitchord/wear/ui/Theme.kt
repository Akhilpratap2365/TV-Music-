package com.music.bitchord.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Typography
import com.music.bitchord.wear.R

/**
 * SF Pro Display, as on the phone — subset to Latin for the watch (the phone's
 * files are 2.3 MB a weight; these are ~50 KB). Anything outside the subset, a
 * Hindi or Japanese title, falls back to the system face glyph by glyph.
 */
val SFPro = FontFamily(
    Font(R.font.sf_pro_display_regular, FontWeight.W400),
    Font(R.font.sf_pro_display_medium, FontWeight.W500),
    Font(R.font.sf_pro_display_semibold, FontWeight.W600),
    Font(R.font.sf_pro_display_bold, FontWeight.W700),
)

/**
 * What the player and its lists are drawn in: the phone player's ink, taken from
 * the cover (its LocalPlayerAccent) and sent over. White without one.
 */
val LocalInk = compositionLocalOf { Color.White }

/** How far [LocalInk] is let down for each job, as the phone's player does it. */
object InkAlpha {
    /** The artist under the title. */
    const val SECONDARY = 0.74f
    const val DISABLED = 0.32f

    /** The fill of a round button or a cell. */
    const val FILL = 0.13f
    const val FILL_PRESSED = 0.24f

    /** The unfilled part of a ring or bar. */
    const val TRACK = 0.22f
}

/** A list row's text over the mesh, as the phone's queue sets it. */
val RowText = Color.White.copy(alpha = 0.92f)
val RowSubText = Color.White.copy(alpha = 0.55f)

/** Secondary text on black: the phone's onSurfaceVariant. */
val Secondary = Color(0xFF8E8E93)

/** Spaced as the phone's scale is: open at the small sizes, closing as they grow. */
object WearType {
    /** A line is exactly its line height, so the layout can be worked out before any text is. */
    private val exact = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

    val clock = TextStyle(
        fontFamily = SFPro, fontWeight = FontWeight.W500, fontSize = 12.sp, letterSpacing = 0.2.sp,
        lineHeight = 13.sp, lineHeightStyle = exact,
    )
    val title = TextStyle(
        fontFamily = SFPro, fontWeight = FontWeight.W600, fontSize = 15.sp, letterSpacing = 0.05.sp,
        lineHeight = 18.sp, lineHeightStyle = exact,
    )
    val subtitle = TextStyle(
        fontFamily = SFPro, fontWeight = FontWeight.W400, fontSize = 12.sp, letterSpacing = 0.25.sp,
        lineHeight = 15.sp, lineHeightStyle = exact,
    )
    /** On the screens that are only text: always-on, connecting, an empty list. */
    val body = TextStyle(fontFamily = SFPro, fontWeight = FontWeight.W400, fontSize = 13.sp, letterSpacing = 0.3.sp)
    val header = TextStyle(fontFamily = SFPro, fontWeight = FontWeight.W600, fontSize = 17.sp, letterSpacing = (-0.1).sp)
    /** The name of a page, where the clock would be. */
    val page = TextStyle(
        fontFamily = SFPro, fontWeight = FontWeight.W600, fontSize = 14.sp, letterSpacing = 0.1.sp,
        lineHeight = 16.sp, lineHeightStyle = exact,
    )
    val row = TextStyle(fontFamily = SFPro, fontWeight = FontWeight.W500, fontSize = 13.sp, letterSpacing = 0.1.sp, lineHeight = 16.sp, lineHeightStyle = exact)
    val rowSub = TextStyle(fontFamily = SFPro, fontWeight = FontWeight.W400, fontSize = 11.sp, letterSpacing = 0.25.sp, lineHeight = 14.sp, lineHeightStyle = exact)
    val button = TextStyle(fontFamily = SFPro, fontWeight = FontWeight.W600, fontSize = 14.sp, letterSpacing = 0.1.sp)
    val caption = TextStyle(fontFamily = SFPro, fontWeight = FontWeight.W500, fontSize = 11.sp, letterSpacing = 0.3.sp)
}

@Composable
fun BitChordWearTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ColorScheme(
            primary = Color.White,
            onPrimary = Color.Black,
            background = Color.Black,
            onBackground = Color.White,
            onSurface = Color.White,
            onSurfaceVariant = Secondary,
            surfaceContainer = Color(0xFF141416),
        ),
        typography = Typography(defaultFontFamily = SFPro),
    ) {
        CompositionLocalProvider(LocalWatchShape provides rememberWatchShape(), content = content)
    }
}
