package com.music.bitchord.data.lyrics

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Shared recording-identity matcher for name-based online lyrics providers.
 *
 * A provider miss is recoverable (other sources still answer), while displaying
 * a completely different song's lyrics is not. Every check therefore fails closed
 * when title core, version qualifier, artist credit, or runtime disagree.
 */
internal object LyricsMatcher {

    /** "Song (Live) - 2011 Remaster" -> "song". */
    fun coreTitle(title: String): String =
        normalized(title.replace(BRACKETED, " ").substringBefore(" - "))
            .ifEmpty { normalized(title) }

    /** Recording-changing qualifiers carried in brackets or after " - ". */
    fun versionWords(title: String): Set<String> {
        val extras = BRACKETED.findAll(title).joinToString(" ") { it.value } +
            " " + title.substringAfter(" - ", "")
        return normalized(extras).split(' ').filter { it in VERSION_WORDS }.toSet()
    }

    /** Exact core title and matching version words (no loose substring containment). */
    fun titlesMatch(wantedTitle: String, candidateTitle: String): Boolean {
        val wantedCore = coreTitle(wantedTitle)
        val candidateCore = coreTitle(candidateTitle)
        if (wantedCore.isEmpty() || candidateCore.isEmpty()) return false
        return wantedCore == candidateCore && versionWords(wantedTitle) == versionWords(candidateTitle)
    }

    /**
     * Normalized credited artist tokens. Preserves tight `&` names such as
     * `"Ben&Ben"` as a single unit while splitting spaced collaborations like
     * `"Ed Sheeran & Justin Bieber"`, `"A, B"`, `"A feat. B"`, or `"A、B"`.
     */
    fun artistsOf(artist: String): Set<String> {
        if (artist.isBlank()) return emptySet()
        val result = LinkedHashSet<String>()
        val full = normalized(artist)
        if (full.isNotEmpty()) result.add(full)
        // Extract bracketed native/romanized aliases such as "Sunmi (선미)" -> {"sunmi 선미", "sunmi", "선미"}.
        BRACKETED.findAll(artist).forEach { match ->
            val inner = normalized(match.value)
            if (inner.isNotEmpty()) result.add(inner)
        }
        val stripped = artist.replace(BRACKETED, " ")
        stripped.split(ARTIST_SEPARATORS)
            .map(::normalized)
            .filterTo(result) { it.isNotEmpty() }
        return result
    }

    /** Whether [candidateArtists] shares at least one normalized artist credit with [wantedArtist]. */
    fun artistsShareCredit(wantedArtist: String, candidateArtists: Collection<String>): Boolean {
        val wanted = artistsOf(wantedArtist)
        if (wanted.isEmpty()) return true
        val candidates = candidateArtists.flatMap(::artistsOf).toSet()
        if (candidates.isEmpty()) return false
        return candidates.any { it in wanted }
    }

    /**
     * When [wantedDurationMs] is known (> 0), requires a known candidate duration
     * within [toleranceMs] (default ±5 s).
     */
    fun durationMatches(
        wantedDurationMs: Long,
        candidateDurationMs: Long?,
        toleranceMs: Long = 5_000L,
    ): Boolean {
        if (wantedDurationMs <= 0L) return true
        if (candidateDurationMs == null || candidateDurationMs <= 0L) return false
        return abs(candidateDurationMs - wantedDurationMs) <= toleranceMs
    }

    /**
     * First sung line's positive start timestamp (ms), skipping `[00:00.00]`
     * title/credit headers when later lines carry positive timestamps.
     */
    fun firstTimestampMs(lines: List<LyricLine>): Long {
        if (lastTimestampMs(lines) <= 0L) return 0L
        return lines.asSequence()
            .filterNot { it.isGap }
            .map { it.timeMs }
            .filter { it > 0L }
            .minOrNull()
            ?: 0L
    }

    /** Last sung line's end/start timestamp (ms), or 0L if plain/empty. */
    fun lastTimestampMs(lines: List<LyricLine>): Long =
        lines.asSequence()
            .filterNot { it.isGap }
            .maxOfOrNull { it.sungUntilMs ?: it.timeMs }
            ?: 0L

    /**
     * Rejects timed lyrics whose last sung line extends far beyond the playing
     * track's length (catching wrong cuts or wrong songs from opaque endpoints).
     */
    fun timestampsFitDuration(
        lines: List<LyricLine>,
        durationMs: Long,
        maxOverrunMs: Long = 15_000L,
    ): Boolean {
        if (durationMs <= 0L) return true
        val maxTime = lines.asSequence().filterNot { it.isGap }.maxOfOrNull { it.timeMs } ?: return true
        if (maxTime <= 0L) return true
        return maxTime <= durationMs + maxOverrunMs
    }

    /**
     * True when timed lyrics fit [durationMs] and span to within [maxEndGapMs]
     * of the track's end (matching the full timeline, e.g. including an intro).
     */
    fun isSpanAligned(
        lines: List<LyricLine>,
        durationMs: Long,
        maxEndGapMs: Long = 20_000L,
    ): Boolean {
        if (durationMs <= 0L) return false
        val last = lastTimestampMs(lines)
        if (last <= 0L) return false
        return timestampsFitDuration(lines, durationMs) && (durationMs - last) <= maxEndGapMs
    }

    /**
     * True when timed lyrics end more than [minShortfallMs] before [durationMs]
     * (the signature of studio-cut timing on a track/video with a long intro).
     */
    fun isEarlyShifted(
        lines: List<LyricLine>,
        durationMs: Long,
        minShortfallMs: Long = 25_000L,
    ): Boolean {
        if (durationMs <= 0L) return false
        val last = lastTimestampMs(lines)
        if (last <= 0L) return false
        return (durationMs - last) > minShortfallMs
    }

    /**
     * True when [candidate] is uniformly shifted by at least [minShiftMs] on BOTH
     * its first and last lines in the same direction relative to [reference]
     * (e.g. studio lyrics shifted 30s earlier than a music video's exact-video lyrics).
     */
    fun isShiftedFromReference(
        candidate: List<LyricLine>,
        reference: List<LyricLine>,
        minShiftMs: Long = 10_000L,
    ): Boolean {
        val candLast = lastTimestampMs(candidate)
        val refLast = lastTimestampMs(reference)
        if (candLast <= 0L || refLast <= 0L) return false
        val startDelta = firstTimestampMs(candidate) - firstTimestampMs(reference)
        val endDelta = candLast - refLast
        return (startDelta >= minShiftMs && endDelta >= minShiftMs) ||
            (startDelta <= -minShiftMs && endDelta <= -minShiftMs)
    }

    /**
     * Lower case, NFKC-normalized, Latin diacritics folded ("ROSÉ" -> "rose"),
     * apostrophes collapsed ("Don't" == "Dont"), keeping all Unicode letters,
     * digits, and non-Latin combining marks (so Indic vowel signs stay attached to their words).
     */
    fun normalized(value: String): String {
        val canonical = Normalizer.normalize(value, Normalizer.Form.NFKC)
        val sb = StringBuilder(canonical.length)
        for (ch in canonical) {
            if (ch == '\'' || ch == '\u2019' || ch == '\u2018') continue
            if (ch.code in 0x00C0..0x024F || ch.code in 0x1E00..0x1EFF) {
                val folded = Normalizer.normalize(ch.toString(), Normalizer.Form.NFKD)
                for (f in folded) {
                    if (Character.getType(f) != Character.NON_SPACING_MARK.toInt() && Character.isLetterOrDigit(f)) {
                        sb.append(f.lowercaseChar())
                    }
                }
            } else {
                val type = Character.getType(ch).toByte()
                when {
                    Character.isLetterOrDigit(ch) -> sb.append(ch.lowercaseChar())
                    type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK -> {
                        // Drop combining diacritics attached to Latin letters (e.g. e + U+0301);
                        // preserve combining marks for non-Latin scripts (Devanagari, Thai, Arabic, etc.).
                        val prev = sb.lastOrNull()
                        if (prev != null && prev.code > 0x024F) sb.append(ch)
                    }
                    else -> sb.append(' ')
                }
            }
        }
        return sb.toString().replace(WHITESPACE, " ").trim()
    }

    private val BRACKETED = Regex("""[(\[（][^)\]）]*[)\]）]""")
    private val WHITESPACE = Regex("""\s+""")
    private val ARTIST_SEPARATORS = Regex(
        """\s*(?:,|;|/|、|・)\s*|\s+(?:&|and|x|with|feat\.?|ft\.?|featuring)\s+""",
        RegexOption.IGNORE_CASE,
    )

    private val VERSION_WORDS = setOf(
        "live", "remix", "remixed", "mix", "mixed", "acoustic", "unplugged", "instrumental",
        "karaoke", "cappella", "acapella", "demo", "edit", "version", "cover",
        "sped", "slowed", "reverb", "nightcore", "lofi", "orchestral", "extended",
        "reimagined",
    )
}
