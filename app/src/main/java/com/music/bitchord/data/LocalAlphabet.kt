package com.music.bitchord.data

import com.music.bitchord.data.settings.LocalIgnoreArticles
import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** A single script-grouped alphabet for display ordering and jump labels. */
internal class LocalAlphabet(
    private val locale: Locale,
    private val ignoreThe: Boolean,
    private val ignoreAAndAn: Boolean = false,
) {
    /** Stable cache discriminator so changing locale or leading-article mode invalidates sort caches. */
    val cacheKey: String = "${locale.toLanguageTag()}|$ignoreThe|$ignoreAAndAn"
    /**
     * Contiguous script groups in display order. Separating scripts guarantees that
     * Hiragana (`あ`), Katakana (`ア`), Han (`漢`), Hangul (`한`), Cyrillic (`А`),
     * Greek (`Α`), etc. never interleave and each script sorts with its own locale rules.
     */
    internal enum class ScriptGroup(val railLabel: String?, val scriptLocale: Locale?) {
        SYMBOL("#", null),
        LATIN(null, null),
        GREEK("Α", Locale.forLanguageTag("el")),
        CYRILLIC("А", Locale.forLanguageTag("ru")),
        ARABIC("ع", Locale.forLanguageTag("ar")),
        HEBREW("א", Locale.forLanguageTag("he")),
        DEVANAGARI("अ", Locale.forLanguageTag("hi")),
        THAI("ก", Locale.forLanguageTag("th")),
        HANGUL("한", Locale.KOREAN),
        HIRAGANA("あ", Locale.JAPANESE),
        KATAKANA("ア", Locale.JAPANESE),
        HAN("漢", Locale.JAPANESE),
        OTHER("…", null),
    }

    private val latinPrimary = Collator.getInstance(locale).apply {
        strength = Collator.PRIMARY
        decomposition = Collator.CANONICAL_DECOMPOSITION
    }
    private val latinTertiary = Collator.getInstance(locale).apply {
        strength = Collator.TERTIARY
        decomposition = Collator.CANONICAL_DECOMPOSITION
    }
    private val scriptCollators = ConcurrentHashMap<ScriptGroup, Collator>()
    private val labelCache = ConcurrentHashMap<Int, String>()

    private fun collatorFor(group: ScriptGroup): Collator = scriptCollators.computeIfAbsent(group) { g ->
        Collator.getInstance(g.scriptLocale ?: locale).apply {
            strength = Collator.TERTIARY
            decomposition = Collator.CANONICAL_DECOMPOSITION
        }
    }

    fun key(name: String): String {
        val trimmed = name.trimStart()
        if (ignoreThe && trimmed.startsWith("The", ignoreCase = true) &&
            trimmed.getOrNull(3)?.isWhitespace() == true
        ) {
            return trimmed.drop(4).trimStart().ifEmpty { trimmed }
        }
        if (ignoreAAndAn) {
            if (trimmed.startsWith("An", ignoreCase = true) &&
                trimmed.getOrNull(2)?.isWhitespace() == true
            ) {
                return trimmed.drop(3).trimStart().ifEmpty { trimmed }
            }
            if (trimmed.startsWith("A", ignoreCase = true) &&
                trimmed.getOrNull(1)?.isWhitespace() == true
            ) {
                return trimmed.drop(2).trimStart().ifEmpty { trimmed }
            }
        }
        return trimmed
    }

    /**
     * Resolves the effective sort text: when an explicit embedded sort tag (`ALBUMSORT`,
     * `ARTISTSORT`, `TITLESORT`, etc.) is provided, use it verbatim without stripping
     * leading articles so tagger-authored keys (`"Beatles, The"`, `"Bach, Johann Sebastian"`)
     * sort exactly as intended.
     */
    fun effectiveKey(raw: String, explicitSortTag: String?): String {
        val explicit = explicitSortTag?.trim()?.takeIf { it.isNotEmpty() }
        return explicit ?: key(raw)
    }

    internal fun scriptGroup(keyText: String): ScriptGroup {
        if (keyText.isEmpty()) return ScriptGroup.SYMBOL
        val c0 = keyText[0]
        if (c0 in 'A'..'Z' || c0 in 'a'..'z') return ScriptGroup.LATIN
        if (c0.code < 128) return ScriptGroup.SYMBOL
        val first = Normalizer.normalize(keyText.take(4), Normalizer.Form.NFC).codePointAt(0)
        // U+3006 (〆, ideographic closing mark) is classified as OTHER_LETTER in Unicode
        // but belongs under `#` rather than creating its own rail bucket.
        if (!Character.isLetter(first) || first == 0x3006) return ScriptGroup.SYMBOL
        return when (Character.UnicodeScript.of(first)) {
            Character.UnicodeScript.LATIN -> ScriptGroup.LATIN
            Character.UnicodeScript.GREEK -> ScriptGroup.GREEK
            Character.UnicodeScript.CYRILLIC -> ScriptGroup.CYRILLIC
            Character.UnicodeScript.ARABIC -> ScriptGroup.ARABIC
            Character.UnicodeScript.HEBREW -> ScriptGroup.HEBREW
            Character.UnicodeScript.DEVANAGARI -> ScriptGroup.DEVANAGARI
            Character.UnicodeScript.THAI -> ScriptGroup.THAI
            Character.UnicodeScript.HANGUL -> ScriptGroup.HANGUL
            Character.UnicodeScript.HIRAGANA -> ScriptGroup.HIRAGANA
            Character.UnicodeScript.KATAKANA -> ScriptGroup.KATAKANA
            Character.UnicodeScript.HAN -> ScriptGroup.HAN
            else -> ScriptGroup.OTHER
        }
    }

    fun compare(left: String, right: String): Int =
        compareKeys(key(left), key(right))

    fun compareExplicit(
        leftRaw: String,
        leftSortTag: String?,
        rightRaw: String,
        rightSortTag: String?,
    ): Int = compareKeys(effectiveKey(leftRaw, leftSortTag), effectiveKey(rightRaw, rightSortTag))

    private fun compareKeys(lk: String, rk: String): Int {
        val lg = scriptGroup(lk)
        val rg = scriptGroup(rk)
        if (lg != rg) return lg.ordinal - rg.ordinal
        val ln = normalizeNaturalDigits(lk)
        val rn = normalizeNaturalDigits(rk)
        if (lg == ScriptGroup.LATIN) {
            val primary = synchronized(latinPrimary) { latinPrimary.compare(ln, rn) }
            if (primary != 0) return primary
            val tertiary = synchronized(latinTertiary) { latinTertiary.compare(ln, rn) }
            if (tertiary != 0) return tertiary
            return lk.compareTo(rk)
        }
        val c = collatorFor(lg)
        val cmp = synchronized(c) { c.compare(ln, rn) }
        return if (cmp != 0) cmp else lk.compareTo(rk)
    }

    fun label(name: String): String = labelKey(key(name))

    fun labelExplicit(raw: String, explicitSortTag: String?): String =
        labelKey(effectiveKey(raw, explicitSortTag))

    private fun labelKey(k: String): String {
        if (k.isEmpty()) return "#"
        val c0 = k[0]
        // Fast O(1) ASCII path for 95%+ of titles (zero Normalizer, Regex, or Collator overhead).
        if (c0 in 'A'..'Z' && (k.length == 1 || Character.getType(k[1]) != Character.NON_SPACING_MARK.toInt())) {
            return ASCII_LABELS[c0 - 'A']
        }
        if (c0 in 'a'..'z' && (k.length == 1 || Character.getType(k[1]) != Character.NON_SPACING_MARK.toInt())) {
            return ASCII_LABELS[c0 - 'a']
        }
        if (c0.code < 128 && !c0.isLetter()) return "#"

        val group = scriptGroup(k)
        group.railLabel?.let { return it }

        val text = Normalizer.normalize(k, Normalizer.Form.NFC)
        if (text.isEmpty()) return "#"
        val first = text.codePointAt(0)
        return labelCache.computeIfAbsent(first) { cp ->
            val original = String(Character.toChars(Character.toUpperCase(cp)))
            val base = Normalizer.normalize(original, Normalizer.Form.NFD)
                .replace(COMBINING_MARKS, "")
            val same = synchronized(latinPrimary) { latinPrimary.compare(original, base) == 0 }
            if (same) base else original
        }
    }

    internal companion object {
        val COMBINING_MARKS = Regex("\\p{M}+")
        val ASCII_LABELS = Array(26) { ('A' + it).toString() }

        fun forArticles(
            locale: Locale,
            articles: LocalIgnoreArticles,
            allowArticleStripping: Boolean = true,
        ): LocalAlphabet = when {
            !allowArticleStripping || articles == LocalIgnoreArticles.OFF ->
                LocalAlphabet(locale, ignoreThe = false, ignoreAAndAn = false)
            articles == LocalIgnoreArticles.THE ->
                LocalAlphabet(locale, ignoreThe = true, ignoreAAndAn = false)
            else ->
                LocalAlphabet(locale, ignoreThe = true, ignoreAAndAn = true)
        }

        private const val NATURAL_PAD_WIDTH = 12

        /**
         * Maps ASCII digit runs to fixed-width zero-padded form so a single Collator pass
         * gives natural numeric ordering (`2 < 10`) while mathematically guaranteeing strict
         * weak ordering (reflexivity, antisymmetry, transitivity) for TimSort across all
         * combinations of spaces, hyphens, accents, and digits. Zero allocations when no digits.
         */
        private fun normalizeNaturalDigits(text: String): String {
            var firstDigit = -1
            for (idx in 0 until text.length) {
                if (text[idx] in '0'..'9') {
                    firstDigit = idx
                    break
                }
            }
            if (firstDigit < 0) return text
            val sb = StringBuilder(text.length + 16)
            var i = 0
            while (i < text.length) {
                if (text[i] in '0'..'9') {
                    var end = i
                    while (end < text.length && text[end] in '0'..'9') end++
                    var sigStart = i
                    while (sigStart < end - 1 && text[sigStart] == '0') sigStart++
                    val sigLen = end - sigStart
                    if (sigLen < NATURAL_PAD_WIDTH) {
                        repeat(NATURAL_PAD_WIDTH - sigLen) { sb.append('0') }
                    }
                    sb.append(text, sigStart, end)
                    i = end
                } else {
                    sb.append(text[i])
                    i++
                }
            }
            return sb.toString()
        }

        private fun compareAsciiDigitRuns(
            a: String,
            aStart: Int,
            aEnd: Int,
            b: String,
            bStart: Int,
            bEnd: Int,
        ): Int {
            var ai = aStart
            while (ai < aEnd && a[ai] == '0') ai++
            var bi = bStart
            while (bi < bEnd && b[bi] == '0') bi++
            val aSig = aEnd - ai
            val bSig = bEnd - bi
            if (aSig != bSig) return aSig - bSig
            for (k in 0 until aSig) {
                val diff = a[ai + k] - b[bi + k]
                if (diff != 0) return diff
            }
            return 0
        }

        /**
         * Segment-wise natural path comparator so subfolders (`/Music/CD 1/Sub`) always stay
         * grouped with their parent directory instead of interleaving with siblings (`/Music/CD 1 Bonus`).
         */
        fun compareNaturalPathIgnoreCase(a: String, b: String): Int {
            if (a == b) return 0
            var aStart = 0
            var bStart = 0
            while (aStart <= a.length && bStart <= b.length) {
                val aSlash = a.indexOf('/', aStart).let { if (it < 0) a.length else it }
                val bSlash = b.indexOf('/', bStart).let { if (it < 0) b.length else it }
                val cmp = compareNaturalIgnoreCase(a.substring(aStart, aSlash), b.substring(bStart, bSlash))
                if (cmp != 0) return cmp
                val aDone = aSlash == a.length
                val bDone = bSlash == b.length
                if (aDone && bDone) return 0
                if (aDone) return -1
                if (bDone) return 1
                aStart = aSlash + 1
                bStart = bSlash + 1
            }
            return 0
        }

        /**
         * Fast case-insensitive natural numeric comparator (`1.flac < 2.flac < 10.flac`,
         * `CD 2 < CD 10`) used for filenames, directory paths, and folder names.
         */
        fun compareNaturalIgnoreCase(a: String, b: String): Int {
            var i = 0
            var j = 0
            var paddingTie = 0
            while (i < a.length && j < b.length) {
                val ca = a[i]
                val cb = b[j]
                if (ca in '0'..'9' && cb in '0'..'9') {
                    var iEnd = i
                    while (iEnd < a.length && a[iEnd] in '0'..'9') iEnd++
                    var jEnd = j
                    while (jEnd < b.length && b[jEnd] in '0'..'9') jEnd++
                    val cmp = compareAsciiDigitRuns(a, i, iEnd, b, j, jEnd)
                    if (cmp != 0) return cmp
                    if (paddingTie == 0) {
                        val lenDiff = (iEnd - i) - (jEnd - j)
                        if (lenDiff != 0) paddingTie = lenDiff
                    }
                    i = iEnd
                    j = jEnd
                } else {
                    val la = ca.lowercaseChar()
                    val lb = cb.lowercaseChar()
                    if (la != lb) return la - lb
                    i++
                    j++
                }
            }
            if (i < a.length || j < b.length) {
                return (a.length - i) - (b.length - j)
            }
            return paddingTie
        }
    }
}
