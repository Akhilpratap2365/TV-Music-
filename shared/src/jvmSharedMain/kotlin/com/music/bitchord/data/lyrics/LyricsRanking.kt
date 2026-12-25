package com.music.bitchord.data.lyrics

import java.lang.Character.UnicodeScript
import java.util.Locale

private val referenceSources = setOf(LyricsSource.YOUTUBE_MUSIC, LyricsSource.YOUTUBE_TRANSCRIPT)
internal val EXACT_VIDEO_LYRICS_SOURCES = setOf(
    LyricsSource.YOUTUBE_MUSIC,
    LyricsSource.YOUTUBE_TRANSCRIPT,
    LyricsSource.SIMP_MUSIC,
)
private val unspacedScripts = setOf(
    UnicodeScript.HAN,
    UnicodeScript.KATAKANA,
    UnicodeScript.HIRAGANA,
    UnicodeScript.THAI,
)
private val chineseCatalogues = setOf(LyricsSource.NETEASE, LyricsSource.QQ_MUSIC, LyricsSource.KUGOU)
private val ignoredScripts = setOf(UnicodeScript.LATIN, UnicodeScript.COMMON, UnicodeScript.INHERITED, UnicodeScript.UNKNOWN)
private val latinEvidence = mapOf(
    "en" to setOf("the", "you", "your", "and", "don't", "with", "my", "myself", "you're"),
    "es" to setOf("que", "por", "para", "cuando", "donde", "contigo", "eres", "quiero"),
    "fr" to setOf("avec", "pour", "dans", "vous", "nous", "toujours", "suis", "comme"),
    "pt" to setOf("você", "não", "meu", "minha", "quando", "coração", "saudade", "pela"),
    "it" to setOf("che", "sono", "della", "nella", "perché", "questo", "quando", "anche"),
    "de" to setOf("und", "nicht", "ich", "dein", "weil", "für", "dich", "mein"),
    "id" to setOf("yang", "dengan", "untuk", "aku", "engkau", "kenapa", "tidak", "selalu"),
    "tl" to setOf("ang", "ay", "mga", "iyong", "ikaw", "kaya", "hindi", "bakit", "naman"),
    "hi-Latn" to setOf("mera", "meri", "tera", "teri", "tum", "hai", "hain", "dil", "kya"),
)
private val latinTokens = Regex("""[\p{L}']+""")
private val wordSpace = Regex("""\s+""")
private val contentWordSplit = Regex("""[^\p{L}\p{M}\p{N}]+""")
private const val MIN_CROSS_CHECK_UNITS = 8
private const val MIN_LATIN_OVERLAP = 0.30
private const val MIN_OTHER_SCRIPT_OVERLAP = 0.15
private val latinCommonWords = setOf(
    "the", "and", "you", "your", "youre", "for", "that", "this", "with", "have", "from",
    "they", "will", "what", "when", "where", "who", "how", "why", "all", "can", "cant",
    "dont", "didnt", "wont", "aint", "not", "but", "are", "was", "were", "been", "being",
    "has", "had", "out", "our", "her", "his", "him", "she", "them", "then", "than", "now",
    "just", "like", "know", "make", "take", "come", "into", "over", "back", "only", "one",
    "two", "more", "some", "could", "would", "should", "gonna", "wanna", "gotta", "yeah",
    "ooh", "ohh", "hey", "baby", "love", "got", "get", "let", "say", "said", "see", "way",
    "day", "time", "feel", "want", "need", "never", "ever", "here", "there", "down", "still",
    "que", "por", "para", "con", "los", "las", "una", "del", "pero", "como", "mas", "sin",
    "ang", "mga", "nang", "lang", "hindi", "ikaw", "ako", "ito", "kasi", "pero",
    "yang", "dan", "aku", "kamu", "tidak", "untuk", "dengan", "dari", "ini", "itu",
)

private data class Candidate(
    val result: LyricsRepository.Result,
    val script: UnicodeScript?,
    val language: String?,
    val timing: Int,
    val voices: Int,
    val contentUnits: Set<String>,
) {
    val native: UnicodeScript? get() = script?.takeUnless { it in ignoredScripts }
    val fromChineseCatalogue: Boolean get() = result.source in chineseCatalogues
    val languageKey: String? get() = language ?: script?.name
}

/** Evidence from the recording and its lyric candidates, with input order as the final tiebreaker. */
internal fun chooseLyrics(
    title: String,
    artist: String,
    album: String?,
    results: List<LyricsRepository.Result>,
    durationMs: Long = 0L,
): LyricsRepository.Result? {
    val rawCandidates = results.mapNotNull { result ->
        val rows = result.lines.filterNot { it.isGap }
        if (rows.isEmpty()) return@mapNotNull null
        if (durationMs > 0L && result.source !in EXACT_VIDEO_LYRICS_SOURCES &&
            !LyricsMatcher.timestampsFitDuration(result.lines, durationMs)
        ) {
            return@mapNotNull null
        }
        val sample = rows.joinToString(" ") { it.text }
        val script = lyricScript(sample)
        // Prefer independently timed backing vocals (Apple TTML x-bg or word-synced
        // splits); ignore untimed same-timestamp parenthetical splits in line-synced LRC
        // so lower providers cannot hijack higher-ranked Apple Music providers.
        val hasTimedBackground = rows.any { line ->
            val bg = line.background ?: return@any false
            bg.isWordSynced || bg.timeMs != line.timeMs
        }
        Candidate(
            result, script, if (script == UnicodeScript.LATIN) latinLanguage(sample) else null,
            when {
                rows.any { it.isWordSynced } -> if (looksSyllableSplit(rows)) 1 else 2
                rows.any { it.timeMs > 0L || it.sungUntilMs != null } -> 1
                else -> 0
            },
            when {
                rows.any { it.alignment == LyricAlignment.End } && rows.any { it.alignment != LyricAlignment.End } -> 2
                rows.any { it.alignment == LyricAlignment.End } || hasTimedBackground -> 1
                else -> 0
            },
            contentUnits = lyricContentUnits(sample, script),
        )
    }

    // Cross-check non-videoId candidates against exact-video lyrics in the same script
    // so a wrong-song word-synced result can never beat the exact playing track's lyrics.
    val exactWithText = rawCandidates.filter {
        it.result.source in EXACT_VIDEO_LYRICS_SOURCES && it.contentUnits.size >= MIN_CROSS_CHECK_UNITS
    }
    val candidates = if (exactWithText.isEmpty()) {
        rawCandidates
    } else {
        rawCandidates.filter { cand ->
            if (cand.result.source in EXACT_VIDEO_LYRICS_SOURCES ||
                cand.contentUnits.size < MIN_CROSS_CHECK_UNITS ||
                cand.script == null
            ) {
                return@filter true
            }
            val sameScriptRefs = exactWithText.filter { ref ->
                ref.script == cand.script &&
                    (cand.script != UnicodeScript.LATIN ||
                        ref.language == null ||
                        cand.language == null ||
                        ref.language == cand.language)
            }
            if (sameScriptRefs.isEmpty()) return@filter true
            val minOverlap = if (cand.script == UnicodeScript.LATIN) MIN_LATIN_OVERLAP else MIN_OTHER_SCRIPT_OVERLAP
            sameScriptRefs.any { ref ->
                val denom = minOf(ref.contentUnits.size, cand.contentUnits.size)
                val shared = ref.contentUnits.count { it in cand.contentUnits }
                shared.toDouble() / denom >= minOverlap
            }
        }
    }
    val exact = candidates.filter { it.result.source in referenceSources }
    val catalogue = candidates.filterNot { it.fromChineseCatalogue }
    val metadataScript = lyricScript(listOfNotNull(title, artist, album).joinToString(" "))
    var reference = metadataScript?.takeUnless { it in ignoredScripts }
        ?: exact.firstNotNullOfOrNull { it.native }
    if (reference == UnicodeScript.HAN && candidates.any { it.script == UnicodeScript.KATAKANA }) {
        reference = UnicodeScript.KATAKANA
    }

    val expected = reference?.name ?: majority(catalogue.mapNotNull { it.languageKey })
    val chinese = expected == UnicodeScript.HAN.name
    val pool = candidates.filter { candidate ->
        !candidate.fromChineseCatalogue || chinese ||
            (candidate.timing == 2 && candidate.script != UnicodeScript.HAN &&
                expected != null && candidate.languageKey == expected)
    }.ifEmpty { candidates.filter { it.fromChineseCatalogue && it.script != UnicodeScript.HAN } }

    val majority = reference?.name ?: majority(pool.mapNotNull { it.languageKey }, minVotes = 2)
    val nativeVotes = pool.mapNotNull { it.native }.groupingBy { it }.eachCount()
    val hindi = candidates.any { it.script == UnicodeScript.DEVANAGARI || it.language == "hi-Latn" } ||
        reference == UnicodeScript.DEVANAGARI
    fun Candidate.matchesHindi() = hindi && (
        script == UnicodeScript.DEVANAGARI || language == "hi-Latn" ||
            (script == UnicodeScript.LATIN && language == null)
        )
    val exactTimedRefs = pool.filter { it.result.source in EXACT_VIDEO_LYRICS_SOURCES && it.timing > 0 }
    val fullSpanTimedRefs = if (durationMs > 0L) {
        pool.filter { it.timing > 0 && LyricsMatcher.isSpanAligned(it.result.lines, durationMs) }
    } else {
        emptyList()
    }
    fun Candidate.timingAligned(): Int {
        if (timing == 0) return 0
        if (exactTimedRefs.isNotEmpty() && result.source !in EXACT_VIDEO_LYRICS_SOURCES) {
            val shifted = exactTimedRefs.all { ref ->
                LyricsMatcher.isShiftedFromReference(result.lines, ref.result.lines)
            }
            if (shifted) return 0
        }
        // Only demote an early-ending candidate when a full-span candidate is ALSO
        // uniformly shifted on BOTH start and end — so a single trailing "[06:25] End"
        // credit line on a real instrumental outro never demotes aligned lyrics.
        if (fullSpanTimedRefs.isNotEmpty() && LyricsMatcher.isEarlyShifted(result.lines, durationMs)) {
            val uniformlyShifted = fullSpanTimedRefs.any { ref ->
                LyricsMatcher.isShiftedFromReference(result.lines, ref.result.lines)
            }
            if (uniformlyShifted) return 0
        }
        return 1
    }

    val byLanguage = compareBy<Candidate> { candidate ->
        when {
            candidate.matchesHindi() -> 3
            majority == null -> when (candidate.native) {
                null -> 1
                UnicodeScript.KATAKANA, UnicodeScript.HANGUL -> 2
                else -> if ((nativeVotes[candidate.native] ?: 0) >= 2) 2 else 0
            }
            candidate.languageKey == majority -> 3
            reference == UnicodeScript.KATAKANA && candidate.script == UnicodeScript.HAN -> 2
            candidate.script == UnicodeScript.LATIN && candidate.language == null && majority in latinEvidence -> 2
            candidate.script == null -> 1
            else -> 0
        }
    }.thenBy {
        if (it.matchesHindi() && it.result.source in setOf(LyricsSource.BETTER_LYRICS, LyricsSource.LYRICS_PLUS)) 1 else 0
    }.thenBy {
        if (it.timing > 0) 1 else 0
    }.thenBy {
        it.timingAligned()
    }.thenBy { it.timing }.thenBy { it.voices }.thenBy {
        if (chinese && it.fromChineseCatalogue) 1 else 0
    }
    return pool.maxWithOrNull(byLanguage)?.result
}

private fun looksSyllableSplit(lines: List<LyricLine>): Boolean {
    var checked = 0
    var flagged = 0
    for (line in lines) {
        val letters = line.text.filter(Char::isLetter)
        if (letters.isEmpty() || letters.count { it.code < 0x250 } < letters.length * 0.9) continue
        val lengths = line.text.split(wordSpace).map { token -> token.count(Char::isLetter) }.filter { it > 0 }
        if (lengths.size < 4) continue
        checked++
        if (lengths.count { it <= 3 } >= lengths.size * 0.8 && lengths.average() < 2.8) flagged++
    }
    return checked >= 4 && flagged >= checked * 0.65
}

private fun majority(values: List<String>, minVotes: Int = 1): String? {
    val counts = values.groupingBy { it }.eachCount()
    val highest = counts.values.maxOrNull() ?: return null
    return counts.entries.singleOrNull { it.value == highest && it.value >= minVotes }?.key
}

private fun lyricScript(text: String): UnicodeScript? {
    val counts = mutableMapOf<UnicodeScript, Int>()
    text.codePoints().forEach { point ->
        if (Character.isLetter(point)) {
            val script = when (val value = UnicodeScript.of(point)) {
                UnicodeScript.HIRAGANA -> UnicodeScript.KATAKANA
                else -> value
            }
            if (script != UnicodeScript.COMMON && script != UnicodeScript.INHERITED) {
                counts[script] = (counts[script] ?: 0) + 1
            }
        }
    }
    if (UnicodeScript.KATAKANA in counts) return UnicodeScript.KATAKANA
    if ((counts[UnicodeScript.HANGUL] ?: 0) * 4 >= counts.values.sum() && counts.isNotEmpty()) {
        return UnicodeScript.HANGUL
    }
    return counts.maxByOrNull { it.value }?.key
}

/**
 * Extracts comparable content units for exact-video cross-checking:
 * - Unspaced scripts (Han, Kana, Thai): character bigrams over normalized letters so
 *   differing line breaks never break same-song overlap.
 * - Latin script: distinctive content words (length >= 3, excluding high-frequency
 *   function words so two unrelated English songs don't pass on "the/you/and/love").
 * - Other spaced scripts (Hangul, Devanagari, Cyrillic, Arabic, etc.): normalized words.
 */
private fun lyricContentUnits(sample: String, script: UnicodeScript?): Set<String> {
    val norm = LyricsMatcher.normalized(sample)
    if (script in unspacedScripts) {
        val compact = norm.filter { Character.isLetter(it) }
        if (compact.length < 2) return emptySet()
        val bigrams = HashSet<String>(compact.length)
        for (i in 0 until compact.length - 1) {
            bigrams.add(compact.substring(i, i + 2))
        }
        return bigrams
    }
    val tokens = norm.split(contentWordSplit)
    return if (script == UnicodeScript.LATIN) {
        tokens.filter { it.length >= 3 && it !in latinCommonWords }.toSet()
    } else {
        tokens.filter { token -> token.length >= 2 || token.any { it.code > 127 && Character.isLetter(it) } }.toSet()
    }
}

private fun latinLanguage(text: String): String? {
    val tokens = latinTokens.findAll(text.lowercase(Locale.ROOT)).map { it.value }.toSet()
    val scores = latinEvidence.mapValues { (_, evidence) -> evidence.count { it in tokens } }
    val best = scores.values.maxOrNull()?.takeIf { it >= 2 } ?: return null
    return scores.entries.singleOrNull { it.value == best }?.key
}
