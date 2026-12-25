package com.music.bitchord.data

import com.music.bitchord.data.model.Song
import java.util.Locale

/**
 * Pure, deterministic multi-artist splitter matching Poweramp / UAPP / HiBy behavior:
 *
 * - Protects known atomic artists containing commas or slashes (`Tyler, The Creator`,
 *   `Earth, Wind & Fire`, `AC/DC`, `K/DA`, etc.) AND any exact `ALBUMARTIST` string
 *   present in the user's library.
 * - Protects name suffixes after commas (`, Jr.`, `, Sr.`, `, Inc.`, `, II`, `, III`, `, The`).
 * - Splits collaboration credits on `;`, ` / `, `//`, `\u0000`, `/`, `feat.`/`ft.`/`featuring`,
 *   and smart `, ` while deduplicating case-insensitively and preserving display order.
 */
internal object LocalArtistSplitter {

    private val BUILT_IN_ATOMIC_ARTISTS = listOf(
        "Crosby, Stills, Nash & Young",
        "Crosby, Stills & Nash",
        "Tyler, The Creator",
        "Earth, Wind & Fire",
        "Blood, Sweat & Tears",
        "Emerson, Lake & Palmer",
        "Peter, Paul & Mary",
        "Black Country, New Road",
        "Daryl Hall & John Oates",
        "Booker T. & the M.G.'s",
        "Sly & the Family Stone",
        "Tom Petty and the Heartbreakers",
        "Huey Lewis & the News",
        "Gladys Knight & the Pips",
        "Bob Marley & the Wailers",
        "King Gizzard & the Lizard Wizard",
        "Nick Cave & the Bad Seeds",
        "Me First and the Gimme Gimmes",
        "KC and the Sunshine Band",
        "Florence + The Machine",
        "Florence and the Machine",
        "The Mamas & the Papas",
        "Hootie & the Blowfish",
        "Siouxsie and the Banshees",
        "Echo & the Bunnymen",
        "Simon & Garfunkel",
        "Kool & The Gang",
        "Mike + The Mechanics",
        "Tears for Fears",
        "Mumford & Sons",
        "Belle and Sebastian",
        "Above & Beyond",
        "Chase & Status",
        "Hall & Oates",
        "Iron & Wine",
        "Tegan and Sara",
        "Portugal. The Man",
        "Now, Now",
        "Yoko Shimomura, ACE",
        "M/A/R/R/S",
        "AC/DC",
        "D/A/D",
        "K/DA",
        "B/W",
        "P/A",
        "24/7",
        "9/11",
        "N/A",
    )

    private val HARD_DELIM_REGEX = Regex(
        """(?i)(?:\u0000|\s*;\s*|\s*//\s*|\s+/\s+|\s*\(\s*(?:feat\.?|ft\.?|featuring)\s+|\s*\[\s*(?:feat\.?|ft\.?|featuring)\s+|\s+\b(?:feat(?:\.|\b)|ft(?:\.|\b)|featuring\b)\s+)""",
    )

    private val COMMA_SUFFIX_REGEX = Regex(
        """(?i)^(?:the|jr\.?|sr\.?|inc\.?|ltd\.?|llc|ii|iii|iv|esq\.?)$""",
    )

    private val PLACEHOLDER_START = '\uE000'
    private val PLACEHOLDER_END = '\uE001'

    /**
     * Learns additional atomic artist names from the library's explicit `ALBUMARTIST` tags
     * so obscure comma/slash-containing artists are automatically protected once tagged.
     */
    fun protectedNamesFromLibrary(songs: List<Song>): Set<String> {
        if (songs.isEmpty()) return emptySet()
        val out = LinkedHashSet<String>()
        for (song in songs) {
            val raw = LocalGroups.normalizeAlbumArtist(song.localAlbumArtist) ?: continue
            if (raw.equals(LocalGroups.VARIOUS_ARTISTS, ignoreCase = true)) continue
            // Only learn names that actually contain `,` or `/` and are not already multi-value `;`/`feat.`.
            if ((',' in raw || '/' in raw) && ';' !in raw &&
                !raw.contains("feat.", ignoreCase = true) &&
                !raw.contains("ft.", ignoreCase = true) &&
                !raw.contains("featuring", ignoreCase = true)
            ) {
                out.add(raw)
            }
        }
        return out
    }

    /**
     * Splits [raw] into individual credited artists while protecting atomic names and suffixes.
     * Always returns at least one non-blank entry when [raw] is non-blank.
     */
    fun split(raw: String?, libraryProtected: Set<String> = emptySet()): List<String> {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()

        // Fast path: no potential delimiter characters at all.
        if (',' !in trimmed && ';' !in trimmed && '/' !in trimmed && '\u0000' !in trimmed &&
            !trimmed.contains("feat", ignoreCase = true) &&
            !trimmed.contains("ft.", ignoreCase = true) &&
            !trimmed.contains(" ft ", ignoreCase = true)
        ) {
            return listOf(trimmed)
        }

        // 1. Mask protected atomic names (longest first) at token boundaries.
        val placeholders = ArrayList<String>()
        var masked = trimmed
        val candidates = buildProtectionList(masked, libraryProtected)
        for (atomic in candidates) {
            masked = maskAtomicAtBoundary(masked, atomic, placeholders)
        }

        // 2. Split on unambiguous delimiters (`;`, `//`, ` / `, `\u0000`, `feat.` / `ft.` / `featuring`).
        val primaryParts = HARD_DELIM_REGEX.split(masked)

        // 3. Split remaining unprotected segments on `/` and `, ` (preserving suffixes like `, Jr.`).
        val result = ArrayList<String>(primaryParts.size + 1)
        val seenLower = HashSet<String>(primaryParts.size + 1)

        fun trimUnbalancedBrackets(text: String): String {
            var s = text.trim()
            while (s.isNotEmpty()) {
                val next = when {
                    s.endsWith(')') && '(' !in s -> s.dropLast(1).trimEnd()
                    s.endsWith(']') && '[' !in s -> s.dropLast(1).trimEnd()
                    s.startsWith('(') && ')' !in s -> s.drop(1).trimStart()
                    s.startsWith('[') && ']' !in s -> s.drop(1).trimStart()
                    else -> break
                }
                s = next
            }
            return s
        }

        fun emit(token: String) {
            val restored = trimUnbalancedBrackets(
                restorePlaceholders(token, placeholders)
                    .trim()
                    .trimStart(',', ';', '/', '&', '-')
                    .trimEnd(',', ';', '/', '&', '-'),
            )
            if (restored.isEmpty()) return
            if (seenLower.add(restored.lowercase(Locale.ROOT))) {
                result.add(restored)
            }
        }

        for (rawPart in primaryParts) {
            val cleanedPart = trimUnbalancedBrackets(rawPart)
            if (cleanedPart.isEmpty()) continue
            val slashParts = if ('/' in cleanedPart) cleanedPart.split('/') else listOf(cleanedPart)
            for (slashPart in slashParts) {
                val seg = slashPart.trim()
                if (seg.isEmpty()) continue
                if (',' !in seg) {
                    emit(seg)
                } else {
                    val commaTokens = splitCommaRespectingSuffixes(seg)
                    for (tok in commaTokens) {
                        emit(tok)
                    }
                }
            }
        }

        return if (result.isEmpty()) listOf(trimmed) else result
    }

    private fun buildProtectionList(text: String, libraryProtected: Set<String>): List<String> {
        val matches = ArrayList<String>()
        for (name in BUILT_IN_ATOMIC_ARTISTS) {
            if (text.contains(name, ignoreCase = true)) matches.add(name)
        }
        for (name in libraryProtected) {
            if (text.contains(name, ignoreCase = true)) matches.add(name)
        }
        if (matches.size > 1) {
            matches.sortByDescending { it.length }
        }
        return matches
    }

    private fun isBoundaryBefore(text: String, index: Int): Boolean {
        if (index <= 0) return true
        val c = text[index - 1]
        return c.isWhitespace() || c == ',' || c == ';' || c == '/' || c == '(' || c == '[' || c == '\u0000'
    }

    private fun isBoundaryAfter(text: String, endIndex: Int): Boolean {
        if (endIndex >= text.length) return true
        val c = text[endIndex]
        return c.isWhitespace() || c == ',' || c == ';' || c == '/' || c == ')' || c == ']' || c == '(' || c == '[' || c == '\u0000'
    }

    private fun maskAtomicAtBoundary(
        input: String,
        atomic: String,
        placeholders: MutableList<String>,
    ): String {
        var idx = input.indexOf(atomic, startIndex = 0, ignoreCase = true)
        if (idx < 0) return input
        val sb = StringBuilder(input.length)
        var cursor = 0
        while (idx >= 0) {
            val end = idx + atomic.length
            if (isBoundaryBefore(input, idx) && isBoundaryAfter(input, end)) {
                sb.append(input, cursor, idx)
                val tokenIndex = placeholders.size
                // Preserve the original casing from the input tag.
                placeholders.add(input.substring(idx, end))
                sb.append(PLACEHOLDER_START).append(tokenIndex).append(PLACEHOLDER_END)
                cursor = end
                idx = input.indexOf(atomic, startIndex = end, ignoreCase = true)
            } else {
                idx = input.indexOf(atomic, startIndex = idx + 1, ignoreCase = true)
            }
        }
        if (cursor == 0) return input
        sb.append(input, cursor, input.length)
        return sb.toString()
    }

    private fun splitCommaRespectingSuffixes(segment: String): List<String> {
        val rawPieces = segment.split(',')
        if (rawPieces.size <= 1) return rawPieces
        val merged = ArrayList<String>(rawPieces.size)
        for (piece in rawPieces) {
            val trimmed = piece.trim()
            if (trimmed.isEmpty()) continue
            val isSuffix = merged.isNotEmpty() && COMMA_SUFFIX_REGEX.matches(trimmed)
            if (isSuffix) {
                merged[merged.lastIndex] = "${merged.last()}, $trimmed"
            } else {
                merged.add(trimmed)
            }
        }
        return merged
    }

    private fun restorePlaceholders(text: String, placeholders: List<String>): String {
        if (placeholders.isEmpty() || PLACEHOLDER_START !in text) return text
        val sb = StringBuilder(text.length + 16)
        var i = 0
        while (i < text.length) {
            if (text[i] == PLACEHOLDER_START) {
                val end = text.indexOf(PLACEHOLDER_END, i + 1)
                if (end > i + 1) {
                    val idx = text.substring(i + 1, end).toIntOrNull()
                    if (idx != null && idx in placeholders.indices) {
                        sb.append(placeholders[idx])
                        i = end + 1
                        continue
                    }
                }
            }
            sb.append(text[i])
            i++
        }
        return sb.toString()
    }
}
