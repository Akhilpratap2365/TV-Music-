package com.music.bitchord.data

import java.util.Locale

/**
 * Pure, stateless splitter for local audio `GENRE` / `TCON` tags.
 *
 * Splits on unambiguous multi-value delimiters (`\u0000`, `;`, `|`, `,`, `//`, and
 * spaced ` / `) while keeping tight slash-based compound genre names intact
 * (e.g. `R&B/Soul`, `Hip-Hop/Rap`, `Singer/Songwriter`, or any custom `A/B` tag).
 */
internal object LocalGenreSplitter {

    private val GENRE_DELIM_REGEX = Regex(
        """(?:\u0000|\s*;\s*|\s*\|\s*|\s*,\s*|\s*//\s*|\s+/\s+)""",
    )

    /**
     * Splits [raw] into distinct genre display names, preserving first-seen order
     * and casing. Returns an empty list for null, blank, or delimiter-only input.
     */
    fun split(raw: String?): List<String> {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()

        // Fast path: single genre with no potential delimiter characters.
        if (',' !in trimmed && ';' !in trimmed && '|' !in trimmed &&
            '/' !in trimmed && '\u0000' !in trimmed
        ) {
            return listOf(trimmed)
        }

        val parts = GENRE_DELIM_REGEX.split(trimmed)
        val result = ArrayList<String>(parts.size)
        val seenLower = HashSet<String>(parts.size)

        for (part in parts) {
            val cleaned = part
                .trim()
                .trim(',', ';', '|', '/')
                .trim()
            if (cleaned.isEmpty()) continue
            if (seenLower.add(cleaned.lowercase(Locale.ROOT))) {
                result.add(cleaned)
            }
        }

        return result
    }
}

