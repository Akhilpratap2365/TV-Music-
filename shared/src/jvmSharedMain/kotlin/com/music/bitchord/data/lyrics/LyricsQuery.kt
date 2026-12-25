package com.music.bitchord.data.lyrics

import com.music.bitchord.data.model.Song

fun Song.lyricsArtist(): String =
    artists.map { it.name }.filter(String::isNotBlank).distinct().joinToString().ifBlank { artist }

/**
 * A YouTube title, as a lyrics database would have indexed it.
 *
 * Every source here but [SimpMusicLyrics] is asked for a name, and the name
 * this app has is YouTube's, which is not the name anyone catalogued. "Dracula
 * (feat. JENNIE)" is filed by Apple, LRCLIB and everyone else as "Dracula", and
 * asked for verbatim it misses all of them — which is exactly how a track ends
 * up answered by whichever source happened to clean the title on its own
 * regardless of the order the user put their sources in.
 *
 * ### What is taken off, and what is deliberately left on
 *
 * Only credits and packaging: who else is on the record, and how the upload was
 * labelled. Those are not part of the recording's name anywhere.
 *
 * Anything that names a *different recording* stays — "(Remix)", "(Acoustic)",
 * "(Live)", "(Remastered 2011)", "(Sped Up)". Those look like the same kind of
 * bracket and are the opposite: stripping them turns a search for one recording
 * into a search for another, and the lyrics that come back are confidently
 * wrong rather than merely missing. A miss is recoverable; the wrong words
 * scrolling in time with the right song is not.
 */
fun String.forLyricsSearch(): String {
    var name = this
    CREDITS.forEach { pattern -> name = pattern.replace(name, " ") }
    return name.replace(WHITESPACE, " ").trim().trimEnd(',', '-', '–', '—').trim()
        // A title that was *only* packaging is no title at all; better to ask
        // with what we were given than with nothing.
        .ifBlank { trim() }
}

/**
 * Trims " - Topic" off an auto-generated channel name.
 *
 * YouTube's own artist channels for licensed music are named this way, and it
 * reaches the player as the artist on anything played from one.
 */
fun String.artistForLyricsSearch(): String =
    removeSuffix(" - Topic").trim().ifBlank { trim() }

/**
 * True when a YouTube upload title explicitly identifies a karaoke / backing
 * track (e.g. `"Song (Karaoke Version)"`, `"Artist - Song - Karaoke"`,
 * `"[Minus One]"`). Used only as a secondary lyrics fallback when exact-title
 * lookup returns nothing.
 */
fun isKaraokeTitle(title: String): Boolean = KARAOKE_INDICATOR.containsMatchIn(title)

/**
 * Fallback `(title, artist)` pairs for YouTube karaoke uploads whose channel
 * name is a karaoke producer (e.g. Sing King, KaraFun, CoversPH) and whose
 * title carries karaoke packaging that strict recording matching rejects.
 *
 * Returns an empty list for non-karaoke titles so regular tracks never loosen
 * matching.
 */
fun karaokeFallbackQueries(title: String, artist: String): List<Pair<String, String>> {
    if (!isKaraokeTitle(title)) return emptyList()

    val styleArtist = STYLE_OF_ARTIST.find(title)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
    var stripped = title
    KARAOKE_STRIP.forEach { pattern -> stripped = pattern.replace(stripped, " ") }
    stripped = stripped.forLyricsSearch()
        .replace(TRAILING_SEPARATORS, "")
        .replace(WHITESPACE, " ")
        .trim()
    if (stripped.isBlank()) return emptyList()

    val cleanArtist = artist.artistForLyricsSearch()
    val uploaderIsKaraoke = cleanArtist.isBlank() || KARAOKE_UPLOADER.containsMatchIn(cleanArtist)
    val results = LinkedHashSet<Pair<String, String>>()

    if (styleArtist != null) {
        results += stripped to styleArtist
    }

    val split = stripped.split(TITLE_ARTIST_DASH, limit = 2).map(String::trim).filter(String::isNotEmpty)
    if (split.size == 2 && uploaderIsKaraoke) {
        // Covers both "Artist - Song (Karaoke)" (Sing King / KaraFun) and
        // "Song - Artist (Karaoke)" (CoversPH / regional karaoke channels).
        results += split[1] to split[0]
        results += split[0] to split[1]
    }

    if (!uploaderIsKaraoke && cleanArtist.isNotBlank()) {
        results += stripped to cleanArtist
    } else if (results.isEmpty()) {
        results += stripped to ""
    }

    return results.toList()
}

private val WHITESPACE = Regex("""\s+""")
private val TRAILING_SEPARATORS = Regex("""[\s,|/\-–—]+$""")
private val TITLE_ARTIST_DASH = Regex("""\s+[-–—|]\s+""")

private val KARAOKE_INDICATOR = Regex(
    """(?i)\b(karaoke|minus\s*one|off\s*vocal|no\s*vocals?|sing\s*along|backing\s*track)\b""",
)

private val STYLE_OF_ARTIST = Regex(
    """(?i)[(\[]\s*(?:in\s+the\s+style\s+of|originally\s+performed\s+by|as\s+made\s+famous\s+by)\s+([^)\]]+?)\s*[)\]]""",
)

private val KARAOKE_UPLOADER = Regex(
    """(?i)\b(karaoke|sing\s*king|karafun|coversph|minus\s*one|backing\s*tracks?|instrumental|piano\s*version|acoustic\s*karaoke|cc\s*karaoke)\b""",
)

private val KARAOKE_STRIP = listOf(
    STYLE_OF_ARTIST,
    // Bracketed karaoke/instrumental tags, e.g. "(Karaoke Version)", "[Lower Key Karaoke]", "(Off Vocal)".
    Regex(
        """(?i)\s*[(\[（][^)\]）]*\b(?:karaoke|minus\s*one|off\s*vocal|no\s*vocals?|sing\s*along|backing\s*track|instrumental)\b[^)\]）]*[)\]）]""",
    ),
    // Trailing unbracketed karaoke suffix after a separator, e.g. " - Karaoke Version", " | Karaoke".
    Regex(
        """(?i)\s*[-–—|]\s*(?:[^-–—|]*\b)?(?:karaoke|minus\s*one|off\s*vocal|no\s*vocals?|sing\s*along|backing\s*track)(?:\s+version)?\s*$""",
    ),
    // Bare trailing "Karaoke" / "Karaoke Version" / "Minus One" at end of title.
    Regex(
        """(?i)\s+\b(?:karaoke(?:\s+version)?|minus\s*one|off\s*vocal|no\s*vocals?|sing\s*along|backing\s*track)\s*$""",
    ),
)

private val CREDITS = listOf(
    // Bracketed credits: (feat. X), [ft. X], (with X).
    Regex("""\s*[(\[]\s*(feat|ft|featuring|with)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE),
    // The same, unbracketed and running to the end of the title.
    Regex("""\s+(feat|ft|featuring)\.?\s+.*$""", RegexOption.IGNORE_CASE),
    // How the upload was labelled, not what was recorded.
    Regex(
        """\s*[(\[]\s*(official\s*)?(music\s*)?""" +
            """(video|audio|visuali[sz]er|lyrics?\s*video|lyrics?|m/?v|hd|hq|4k|full\s*song)""" +
            """\s*[)\]]""",
        RegexOption.IGNORE_CASE,
    ),
    Regex("""\s*[(\[]\s*official\s*[)\]]""", RegexOption.IGNORE_CASE),
)
