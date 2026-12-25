package com.music.bitchord.data.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.Locale
import kotlin.math.abs

/**
 * lrc.red — Apple Music TTML, per-syllable, filed by ISRC.
 *
 * Every document lives at `https://lrc.red/s/{ISRC}.ttml`, so a track whose
 * recording is already known costs one request and cannot come back as the
 * wrong edit. That is the usual case: [BiniLyrics] answers its searches out
 * of this same catalogue — its `lyricsUrl` points here — and
 * [LyricsRepository] hands the ISRC it finds to every source that can use one.
 *
 * Without one, lrc.red's own search (`/search.json?q=`) is asked with the
 * title and artist, and the hits are matched here rather than trusted in
 * order: the search is a free-text one and ranks "Bohemian Rhapsody
 * (Operatic Section / 2011 A Cappella Mix)" above the song itself. See [best].
 *
 * Line-synced entries are TTML too (`lrc:timing="Line"`), which [TtmlLyrics]
 * already reads, so one parser covers both. The document's own
 * `<audio lyricOffset>` is ignored, as it is for every Apple TTML here — the
 * stamps are written against the release audio, which is what is playing.
 */
object LrcRed {

    private const val BASE = "https://lrc.red/"

    /**
     * How far a hit's length may be from the playing track's. YouTube reports
     * whole seconds, and lrc.red lists the 2011 remaster of "Bohemian Rhapsody"
     * at 356.5 s against 352.0 s for the live cut — close enough that the
     * version words in [best] have to do most of the work, not this.
     */
    private const val DURATION_TOLERANCE_SECONDS = 3.0

    /** `CC-XXX-YY-NNNNN` without the dashes — and nothing else goes into a path. */
    private val ISRC = Regex("""[A-Z]{2}[A-Z0-9]{3}\d{7}""")

    fun documentUrl(isrc: String): String? =
        isrc.trim().uppercase(Locale.ROOT).takeIf { ISRC.matches(it) }?.let { "${BASE}s/$it.ttml" }

    /**
     * [get] is how the document is fetched; [LyricsRepository] passes one that
     * shares the download with [BiniLyrics], which wants the very same file.
     */
    suspend fun lyrics(
        title: String,
        artist: String,
        durationMs: Long,
        isrc: String? = null,
        get: suspend (String) -> String? = { lyricsGet(it) },
    ): List<LyricLine>? = withContext(Dispatchers.IO) {
        val known = isrc?.let(::documentUrl)
        if (known != null) document(known, get)?.let { return@withContext it }

        // A known recording lrc.red doesn't have — a local file's tag naming a
        // release it never indexed — still gets a search: the same song is
        // often catalogued under a sibling release's code.
        val hit = search(title, artist, durationMs) ?: return@withContext null
        val found = hit.isrc?.let(::documentUrl)?.takeIf { it != known } ?: return@withContext null
        document(found, get)
    }

    private suspend fun document(url: String, get: suspend (String) -> String?): List<LyricLine>? =
        get(url)?.let(TtmlLyrics::parse)?.takeIf { it.isNotEmpty() }

    private fun search(title: String, artist: String, durationMs: Long): Hit? {
        val url = "${BASE}search.json".toHttpUrl().newBuilder()
            .addQueryParameter("q", "$title $artist".trim())
            .build()
        val body = lyricsGet(url.toString()) ?: return null
        val hits = runCatching { lyricsJson.decodeFromString<Response>(body) }.getOrNull()?.hits
            ?: return null
        return best(hits, title, artist, durationMs)
    }

    /**
     * The hit that is this recording, or null if none of them is sure to be.
     *
     * A miss here is recoverable — the sources behind this one get their turn —
     * and the wrong words scrolling in time with the right song is not, so
     * every test is a requirement rather than a score:
     *
     *  - the title, outside its brackets and any " - " suffix, is the same;
     *  - the words in those brackets that name a different recording
     *    ([VERSION_WORDS]: live, remix, acoustic…) are the same on both
     *    sides — "Remastered" and "From 'Aashiqui 2'" don't count;
     *  - at least one credited artist is shared;
     *  - the length is within [DURATION_TOLERANCE_SECONDS], when both are known.
     *
     * Of the hits that pass, the closest in length wins, and the search's own
     * rank breaks a tie.
     */
    fun best(hits: List<Hit>, title: String, artist: String, durationMs: Long): Hit? {
        val seconds = durationMs / 1000.0

        fun distance(hit: Hit): Double? = when {
            durationMs <= 0L -> 0.0
            hit.duration == null -> null
            else -> abs(hit.duration - seconds)
        }

        return hits
            .mapNotNull { hit ->
                val name = hit.title ?: return@mapNotNull null
                if (hit.isrc?.let(::documentUrl) == null) return@mapNotNull null
                if (!LyricsMatcher.titlesMatch(title, name)) return@mapNotNull null
                if (artist.isNotBlank() &&
                    !LyricsMatcher.artistsShareCredit(artist, listOf(hit.artist.orEmpty()))
                ) {
                    return@mapNotNull null
                }
                val dist = distance(hit) ?: return@mapNotNull null
                if (dist > DURATION_TOLERANCE_SECONDS) return@mapNotNull null
                hit to dist
            }
            .minByOrNull { it.second }
            ?.first
    }

    @Serializable
    data class Response(
        val hits: List<Hit>? = null,
        /** Paging cursor. The first page is all a match is looked for in. */
        val next: String? = null,
    )

    @Serializable
    data class Hit(
        val isrc: String? = null,
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val year: Int? = null,
        /** Seconds, fractional. */
        val duration: Double? = null,
    )
}
