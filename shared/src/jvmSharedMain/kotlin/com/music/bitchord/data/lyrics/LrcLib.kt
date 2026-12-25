package com.music.bitchord.data.lyrics

import com.music.bitchord.data.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import kotlin.math.abs

/**
 * Lyrics from LRCLIB — a free, key-less, community lyrics database.
 *
 * Two calls: an exact `get` keyed on artist + title + duration, and a fuzzy
 * `search` when that misses (YouTube Music titles carry "(From ...)" and
 * "| Official Video" noise that the exact endpoint won't match). Results are
 * line-synced `[mm:ss.xx]` LRC — LRCLIB has no word-level timing, so
 * highlighting is per line.
 */
object LrcLib {

    private const val BASE = "https://lrclib.net/api"
    private const val AGENT = "ReChord (https://github.com/dabestakoh/ReChord)"

    private val json = Json { ignoreUnknownKeys = true }

    /** Synced lyrics for a track, or null when nothing usable is published. */
    suspend fun lyrics(title: String, artist: String, durationMs: Long, album: String? = null): List<LyricLine>? =
        withContext(Dispatchers.IO) {
            val cleanTitle = title.clean()
            val cleanArtist = artist.clean()
            val seconds = (durationMs / 1000).toInt()

            val exact = runCatching { exactMatch(cleanTitle, cleanArtist, seconds, album) }.getOrNull()
            val exactTimed = exact?.takeIf { it.isWordOrLineTimed() }
            if (exactTimed != null && !LyricsMatcher.isEarlyShifted(exactTimed, durationMs)) {
                return@withContext exactTimed
            }
            val searched = runCatching { bestSearchHit(cleanTitle, cleanArtist, seconds, album) }.getOrNull()
            if (exactTimed != null && searched != null && searched.isWordOrLineTimed()) {
                val exactLast = LyricsMatcher.lastTimestampMs(exactTimed)
                val searchLast = LyricsMatcher.lastTimestampMs(searched)
                if (searchLast - exactLast >= 20_000L && LyricsMatcher.timestampsFitDuration(searched, durationMs)) {
                    return@withContext searched
                }
                return@withContext exactTimed
            }
            exactTimed ?: searched ?: exact
        }

    private fun exactMatch(title: String, artist: String, seconds: Int, album: String?): List<LyricLine>? {
        val url = "$BASE/get".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", title)
            .addQueryParameter("artist_name", artist)
            .addQueryParameter("duration", seconds.toString())
            .apply { album?.takeIf(String::isNotBlank)?.let { addQueryParameter("album_name", it) } }
            .build()
        val body = get(url.toString()) ?: return null
        val hit = json.parseToJsonElement(body) as? JsonObject ?: return null
        val trackName = hit["trackName"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val artistName = hit["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (trackName.isNotBlank() && !LyricsMatcher.titlesMatch(title, trackName)) return null
        if (artist.isNotBlank() && artistName.isNotBlank() &&
            !LyricsMatcher.artistsShareCredit(artist, listOf(artistName))
        ) {
            return null
        }
        val durationMs = if (seconds > 0) seconds * 1_000L else 0L
        return hit.lyricLines()?.takeIf { LyricsMatcher.timestampsFitDuration(it, durationMs) }
    }

    /**
     * Fuzzy fallback. Prefers whichever hit is closest in length to what we're
     * actually playing — same song, different edit, would drift otherwise.
     */
    private fun bestSearchHit(title: String, artist: String, seconds: Int, album: String?): List<LyricLine>? {
        var bestTimed: List<LyricLine>? = null
        var plain: List<LyricLine>? = null
        val durationMs = if (seconds > 0) seconds * 1_000L else 0L
        for (query in listOfNotNull(album?.takeIf(String::isNotBlank)?.let {
            listOf("track_name" to title, "artist_name" to artist, "album_name" to it)
        }, listOf("track_name" to title, "artist_name" to artist), listOf("q" to "$title $artist"))) {
            val url = "$BASE/search".toHttpUrl().newBuilder().apply {
                query.forEach { (key, value) -> addQueryParameter(key, value) }
            }.build()
            val body = get(url.toString()) ?: continue
            val hits = json.parseToJsonElement(body) as? JsonArray ?: continue
            val lines = bestSearchCandidate(hits.filterIsInstance<JsonObject>(), title, artist, seconds)
                ?: continue
            if (lines.isWordOrLineTimed()) {
                if (!LyricsMatcher.isEarlyShifted(lines, durationMs)) return lines
                if (bestTimed == null ||
                    LyricsMatcher.lastTimestampMs(lines) > LyricsMatcher.lastTimestampMs(bestTimed)
                ) {
                    bestTimed = lines
                }
            } else if (plain == null) {
                plain = lines
            }
        }
        return bestTimed ?: plain
    }

    /**
     * Picks the best verified hit from an LRCLIB `/api/search` result array.
     * Enforces title core + version parity, artist credit overlap, ±5 s duration,
     * and prefers full-span timed hits over early-shifted duplicates.
     */
    internal fun bestSearchCandidate(
        hits: List<JsonObject>,
        title: String,
        artist: String,
        seconds: Int,
    ): List<LyricLine>? {
        val durationMs = if (seconds > 0) seconds * 1_000L else 0L
        var plain: List<LyricLine>? = null
        val timedCandidates = mutableListOf<Triple<List<LyricLine>, Double, Long>>()
        for (hit in hits) {
            val trackName = hit["trackName"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val artistName = hit["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val durationSec = hit["duration"]?.jsonPrimitive?.doubleOrNull
            val candidateMs = durationSec?.let { (it * 1_000.0).toLong() }
            if (!LyricsMatcher.titlesMatch(title, trackName)) continue
            if (artist.isNotBlank() && !LyricsMatcher.artistsShareCredit(artist, listOf(artistName))) continue
            if (!LyricsMatcher.durationMatches(durationMs, candidateMs, toleranceMs = 5_000L)) continue
            val lines = hit.lyricLines() ?: continue
            if (!LyricsMatcher.timestampsFitDuration(lines, durationMs)) continue
            if (lines.isWordOrLineTimed()) {
                val durDiff = if (seconds > 0 && durationSec != null) abs(durationSec - seconds) else 0.0
                timedCandidates += Triple(lines, durDiff, LyricsMatcher.lastTimestampMs(lines))
            } else if (plain == null) {
                plain = lines
            }
        }
        if (timedCandidates.isEmpty()) return plain
        val hasFullSpan = durationMs > 0L && timedCandidates.any {
            LyricsMatcher.isSpanAligned(it.first, durationMs)
        }
        return timedCandidates.maxWithOrNull(
            compareBy<Triple<List<LyricLine>, Double, Long>> { (lines, _, _) ->
                if (hasFullSpan && LyricsMatcher.isEarlyShifted(lines, durationMs)) 0 else 1
            }.thenBy { (lines, _, _) ->
                if (durationMs > 0L && LyricsMatcher.isSpanAligned(lines, durationMs)) 1 else 0
            }.thenBy { (_, durDiff, _) -> -durDiff }
                .thenBy { (_, _, lastMs) -> if (durationMs > 0L) lastMs / 20_000L else 0L },
        )?.first
    }

    private fun JsonObject.lyricLines(): List<LyricLine>? =
        this["syncedLyrics"]?.jsonPrimitive?.contentOrNull?.let(::parseTimedLyrics)
            ?: this["plainLyrics"]?.jsonPrimitive?.contentOrNull?.let(::plainLyricLines)

    private fun List<LyricLine>.isWordOrLineTimed(): Boolean =
        any { it.timeMs > 0 || it.sungUntilMs != null || it.isWordSynced }

    private fun get(url: String): String? {
        val request = Request.Builder().url(url).header("User-Agent", AGENT).build()
        Http.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            return response.body?.string()
        }
    }

    /**
     * `[mm:ss.xx] words`. Metadata tags carry no timestamp and fall out on
     * their own. A stamp with no words marks an instrumental break; those are
     * kept, but only where the silence is long enough to be worth showing —
     * otherwise the line would blink out between two sung phrases. A stamp
     * with nothing after it closes the final line, so it always survives.
     */
    fun parseLrc(lrc: String): List<LyricLine> {
        val all = lrc.lineSequence().flatMap { line ->
            // `[00:12.00][00:45.00]Chorus` is one line sung at each stamp: the
            // compressed form many LRC files use for a repeated chorus.
            // Some writers put a space between the stamps; only words end the run.
            val stamps = generateSequence(STAMP.find(line)) { previous ->
                STAMP.find(line, previous.range.last + 1)?.takeIf {
                    line.substring(previous.range.last + 1, it.range.first).isBlank()
                }
            }.toList()
            if (stamps.isEmpty()) return@flatMap emptySequence()
            val body = line.substring(stamps.last().range.last + 1)
            // Detect the RTL marker that was written by [toEnhancedLrc].
            val (text, alignment) = stripAlignmentMarker(body)
            stamps.asSequence().map { match ->
                val (minutes, seconds, fraction) = match.destructured
                // Two digits mean centiseconds, three mean milliseconds.
                val fractionMs = when (fraction.length) {
                    2 -> fraction.toLong() * 10
                    3 -> fraction.toLong()
                    else -> 0L
                }
                LyricLine(
                    timeMs = minutes.toLong() * 60_000 + seconds.toLong() * 1_000 + fractionMs,
                    // Stripped rather than rebuilt from the runs below: the spacing
                    // and punctuation between two words belong to the line, and
                    // re-joining the words with single spaces would quietly rewrite
                    // a line that never had them.
                    text = text.replace(WORD_STAMP, "").trim(),
                    words = parseWordRuns(text),
                    alignment = alignment,
                )
            }
        }.sortedBy { it.timeMs }.toList()

        val kept = all.filterIndexed { index, line ->
            if (!line.isGap) return@filterIndexed true
            // A trailing stamp closes off the last line — that's the outro.
            val next = all.getOrNull(index + 1) ?: return@filterIndexed true
            next.timeMs - line.timeMs >= MIN_GAP_MS
        }

        // Nothing stands for the intro — LRC files start at the first sung
        // word — so give the run-up its own break when it's long enough.
        val cleaned = kept.stripVoiceAgentPrefixes()
        val first = cleaned.firstOrNull() ?: return cleaned
        return if (!first.isGap && first.timeMs >= MIN_GAP_MS) {
            listOf(LyricLine(0L, "")) + cleaned
        } else {
            cleaned
        }
    }

    /**
     * Strip the alignment marker written by [toEnhancedLrc] and return the
     * clean body along with the recovered alignment.
     *
     * The marker is `<R>` — a word-stamp-looking token that never appears in
     * genuine A2 output (word stamps use `<mm:ss.xx>`, not bare `<R>`). It sits
     * at the very start of the body, before the first real stamp.
     */
    private fun stripAlignmentMarker(body: String): Pair<String, LyricAlignment> {
        if (body.startsWith(ALIGNMENT_MARKER)) {
            return body.substringAfter(ALIGNMENT_MARKER) to LyricAlignment.End
        }
        return body to LyricAlignment.Start
    }

    private const val ALIGNMENT_MARKER = "<R>"

    /**
     * YouTube Music titles are noisy — "(From "Raees")", "| Official Video",
     * "(Lyrical)" — and LRCLIB matches on the plain song name.
     */
    private fun String.clean(): String = this
        .replace(NOISE, " ")
        .substringBefore(" | ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .ifBlank { this }

    /**
     * The `<mm:ss.xx>` runs of an "enhanced" A2 line, as words.
     *
     * Each run ends where the next one starts, which is why a line written by
     * [toEnhancedLrc] closes with a bare stamp: that last one names no word, it
     * just states where the previous one stopped. A run with no text is
     * therefore a terminator rather than a word, here and in the files other
     * A2 writers produce.
     *
     * Empty for a plain line, which is what keeps [LyricLine.isWordSynced]
     * honest — a line-synced source stays line-synced through this.
     */
    private fun parseWordRuns(body: String): List<LyricWord> {
        val marks = WORD_STAMP.findAll(body).toList()
        if (marks.isEmpty()) return emptyList()
        val runs = marks.mapIndexed { index, mark ->
            val until = marks.getOrNull(index + 1)?.range?.first ?: body.length
            msOf(mark) to body.substring(mark.range.last + 1, until)
        }
        // The next run's stamp is this one's end — including when that run is
        // the closing terminator, which is the only thing that gives the last
        // word of a line an end at all. A run with no space after it is one
        // syllable of a word that carries on, which is how [toEnhancedLrc]
        // writes a word whose syllables were timed apart.
        return wordsFromRuns(
            runs.mapIndexed { index, (startMs, text) ->
                TimedRun(startMs, runs.getOrNull(index + 1)?.first ?: startMs, text)
            },
        )
    }

    private fun msOf(mark: MatchResult): Long {
        val (minutes, seconds, fraction) = mark.destructured
        val fractionMs = when (fraction.length) {
            2 -> fraction.toLong() * 10
            3 -> fraction.toLong()
            else -> 0L
        }
        return minutes.toLong() * 60_000 + seconds.toLong() * 1_000 + fractionMs
    }

    private val STAMP = Regex("""\[(\d{1,2}):(\d{2})[.:](\d{2,3})]""")
    private val WORD_STAMP = Regex("""<(\d{1,3}):(\d{2})[.:](\d{2,3})>""")
    private val NOISE = Regex(
        """[(\[]\s*(?:from|feat\.?|ft\.?|featuring|official|lyrical|video|audio|music video|visualizer|mv|hd|4k|hq|full song)[^)\]]*[)\]]|""" +
            """\b(?:official (?:video|audio|music video)|lyrical|full song|4k video)\b""",
        RegexOption.IGNORE_CASE,
    )
}
