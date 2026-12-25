package com.music.bitchord.data.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.Base64
import kotlin.math.abs
import kotlin.math.min

/**
 * Line-synced lyrics from KuGou's public mobile/lyrics endpoints — a Chinese
 * catalogue, but one that also carries a great many English and Hindi tracks
 * that the other four sources simply don't have.
 *
 * Three unauthenticated calls, chained: search the song to get its audio
 * fingerprint (`hash`), search lyrics candidates against that hash, then
 * download the winning candidate. A search by keyword alone (skipping the
 * hash) is kept as the fallback that catches everything the first two miss.
 */
object KuGou {

    private const val DURATION_TOLERANCE_MS = 5_000L

    suspend fun lyrics(
        title: String,
        artist: String,
        durationMs: Long,
        album: String? = null,
    ): List<LyricLine>? = withContext(Dispatchers.IO) {
        val keyword = keyword(title, artist, album)
        val seconds = (durationMs / 1000).toInt()

        val hashCandidates = searchSongs(keyword, title, artist, durationMs)?.firstNotNullOfOrNull { hash ->
            searchLyrics(hash = hash)
                ?.let { matchingLyricsCandidates(it, title, artist, durationMs, strictMetadata = false) }
                ?.takeIf { it.isNotEmpty() }
        }
        val candidates = hashCandidates ?: searchLyrics(keyword = keyword, seconds = seconds)
            ?.let { matchingLyricsCandidates(it, title, artist, durationMs, strictMetadata = true) }
            ?.takeIf { it.isNotEmpty() }
            ?: return@withContext null

        downloadBest(candidates, durationMs)
    }

    private fun downloadBest(candidates: List<LyricsCandidate>, durationMs: Long): List<LyricLine>? {
        val first = candidates.firstNotNullOfOrNull { c ->
            download(c.id, c.accesskey)?.let(LrcLib::parseLrc)?.takeIf { it.isNotEmpty() }?.let { c to it }
        } ?: return null
        val (firstCand, firstLines) = first
        if (!LyricsMatcher.isEarlyShifted(firstLines, durationMs)) return firstLines
        val firstLast = LyricsMatcher.lastTimestampMs(firstLines)
        // Only try one backup verified candidate when the first LRC ends >25s early.
        val backup = candidates.asSequence()
            .filter { it !== firstCand }
            .take(1)
            .mapNotNull { c -> download(c.id, c.accesskey)?.let(LrcLib::parseLrc)?.takeIf { it.isNotEmpty() } }
            .firstOrNull { lines ->
                LyricsMatcher.timestampsFitDuration(lines, durationMs) &&
                    LyricsMatcher.lastTimestampMs(lines) - firstLast >= 20_000L
            }
        return backup ?: firstLines
    }

    /**
     * Song hashes worth trying, restricted to verified title/artist matches within
     * [DURATION_TOLERANCE_MS] of the track being played — otherwise the first result
     * for a common title can be an unrelated song or cover.
     */
    private fun searchSongs(keyword: Keyword, title: String, artist: String, durationMs: Long): List<String>? {
        val url = "https://mobileservice.kugou.com/api/v3/search/song".toHttpUrl().newBuilder()
            .addQueryParameter("version", "9108")
            .addQueryParameter("plat", "0")
            .addQueryParameter("pagesize", "8")
            .addQueryParameter("showtype", "0")
            .addQueryParameter("keyword", keyword.query)
            .build()
        val body = lyricsGet(url.toString()) ?: return null
        val response = runCatching { lyricsJson.decodeFromString<SearchSongResponse>(body) }.getOrNull()
        return matchingSongHashes(response?.data?.info.orEmpty(), title, artist, durationMs)
    }

    internal fun matchingSongHashes(
        info: List<SongInfo>,
        title: String,
        artist: String,
        durationMs: Long,
    ): List<String> = info
        .filter { item ->
            val candidateDurationMs = item.duration.takeIf { it > 0 }?.times(1_000L)
            val candidateTitle = item.songname.ifBlank { item.songnameOriginal }
            LyricsMatcher.titlesMatch(title, candidateTitle) &&
                (artist.isBlank() || LyricsMatcher.artistsShareCredit(artist, listOf(item.singername))) &&
                LyricsMatcher.durationMatches(durationMs, candidateDurationMs, DURATION_TOLERANCE_MS)
        }
        .sortedBy { item ->
            if (durationMs > 0L && item.duration > 0) abs(item.duration * 1_000L - durationMs) else 0L
        }
        .map { it.hash }

    internal fun matchingLyricsCandidates(
        candidates: List<LyricsCandidate>,
        title: String,
        artist: String,
        durationMs: Long,
        strictMetadata: Boolean,
    ): List<LyricsCandidate> = candidates
        .filter { candidate ->
            val candidateDurationMs = candidate.duration.takeIf { it > 0L }
            val titleOk = when {
                candidate.song.isNotBlank() -> LyricsMatcher.titlesMatch(title, candidate.song)
                else -> !strictMetadata
            }
            val artistOk = when {
                artist.isBlank() -> true
                candidate.singer.isNotBlank() -> LyricsMatcher.artistsShareCredit(artist, listOf(candidate.singer))
                else -> !strictMetadata
            }
            val durationOk = if (strictMetadata || candidateDurationMs != null) {
                LyricsMatcher.durationMatches(durationMs, candidateDurationMs, DURATION_TOLERANCE_MS)
            } else {
                true
            }
            titleOk && artistOk && durationOk
        }
        .sortedBy { candidate ->
            if (durationMs > 0L && candidate.duration > 0L) abs(candidate.duration - durationMs) else 0L
        }

    private fun searchLyrics(hash: String? = null, keyword: Keyword? = null, seconds: Int = -1): List<LyricsCandidate>? {
        val builder = "https://lyrics.kugou.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("ver", "1")
            .addQueryParameter("man", "yes")
            .addQueryParameter("client", "pc")
        when {
            hash != null -> builder.addQueryParameter("hash", hash)
            keyword != null -> {
                builder.addQueryParameter("keyword", keyword.query)
                if (seconds > 0) builder.addQueryParameter("duration", (seconds * 1000).toString())
            }
            else -> return null
        }
        val body = lyricsGet(builder.build().toString()) ?: return null
        val response = runCatching { lyricsJson.decodeFromString<SearchLyricsResponse>(body) }.getOrNull()
        return response?.candidates
    }

    private fun download(id: String, accessKey: String): String? {
        val url = "https://lyrics.kugou.com/download".toHttpUrl().newBuilder()
            .addQueryParameter("fmt", "lrc")
            .addQueryParameter("charset", "utf8")
            .addQueryParameter("client", "pc")
            .addQueryParameter("ver", "1")
            .addQueryParameter("id", id)
            .addQueryParameter("accesskey", accessKey)
            .build()
        val body = lyricsGet(url.toString()) ?: return null
        val response = runCatching { lyricsJson.decodeFromString<DownloadResponse>(body) }.getOrNull()
            ?: return null
        val decoded = runCatching {
            Base64.getDecoder().decode(response.content).toString(Charsets.UTF_8)
        }.getOrNull() ?: return null
        return decoded.stripCredits().takeUnless { it.isInstrumentalNotice() }
    }

    private fun keyword(title: String, artist: String, album: String?) = Keyword(
        buildString {
            append(title.stripParenthetical())
            append(" - ")
            append(artist.stripParenthetical())
            if (!album.isNullOrBlank()) {
                append(' ')
                append(album)
            }
        },
    )

    private fun String.stripParenthetical(): String =
        replace(Regex("""[(（].*?[)）]"""), "").trim().ifBlank { this }

    /**
     * KuGou's lyric files open and close with uncredited lines — songwriter,
     * composer, arranger — that carry a real timestamp and would otherwise be
     * sung as the first and last lines of the song. Cut the same way the
     * source client does: from either end, up to the first/last line matching
     * "label: value", and only within the first and last 30 lines so a legit
     * lyric that happens to contain a colon deep in the song is left alone.
     */
    fun String.stripCredits(): String {
        val lines = lineSequence().filter { STAMPED.matches(it) }.toList()
        if (lines.isEmpty()) return ""
        val headLimit = min(30, lines.lastIndex)
        val headCut = (headLimit downTo 0).firstOrNull { CREDIT.matches(lines[it]) }?.let { it + 1 } ?: 0
        val body = lines.drop(headCut)
        val tailLimit = min(30, body.lastIndex)
        val tailCut = (0..tailLimit).firstOrNull { CREDIT.matches(body[body.lastIndex - it]) }?.let { it + 1 } ?: 0
        return body.dropLast(tailCut).joinToString("\n")
    }

    /**
     * For a song it has no words for, KuGou still hands back a "lyric" — a
     * single stamped "纯音乐，请欣赏" ("pure music, please enjoy") or a longer
     * variant of it. Treat a file made of nothing but that notice as no lyrics
     * at all, so the next source gets a turn instead of the notice being sung.
     */
    fun String.isInstrumentalNotice(): Boolean {
        val lines = lineSequence().map { it.replace(STAMP, "").trim() }.filter { it.isNotEmpty() }.toList()
        return lines.isNotEmpty() && lines.all { INSTRUMENTAL.containsMatchIn(it) }
    }

    /**
     * The same notice once parsed, from whichever source relays KuGou's or
     * QQ's catalogue (BetterLyrics Portato is QQ's): [LyricsRepository] asks
     * this of every answer, so none of them sings it.
     */
    fun isInstrumentalNotice(lines: List<LyricLine>): Boolean {
        val sung = lines.map { it.text.trim() }.filter { it.isNotEmpty() }
        return sung.isNotEmpty() && sung.all { INSTRUMENTAL.containsMatchIn(it) }
    }

    private val STAMP = Regex("""\[\d{2}:\d{2}\.\d{2,3}]""")
    private val INSTRUMENTAL = Regex("""纯音乐.*欣赏""")
    private val STAMPED = Regex("""\[\d{2}:\d{2}\.\d{2,3}].*""")
    private val CREDIT = Regex(""".+][^\[]+[:：].+""")

    private class Keyword(val query: String)

    @Serializable
    private data class SearchSongResponse(val data: Data? = null) {
        @Serializable
        data class Data(val info: List<SongInfo> = emptyList())
    }

    @Serializable
    internal data class SongInfo(
        val hash: String,
        val duration: Int = -1,
        val songname: String = "",
        @SerialName("songname_original") val songnameOriginal: String = "",
        val singername: String = "",
    )

    @Serializable
    private data class SearchLyricsResponse(val candidates: List<LyricsCandidate> = emptyList())

    @Serializable
    internal data class LyricsCandidate(
        val id: String,
        val accesskey: String,
        val song: String = "",
        val singer: String = "",
        val duration: Long = -1L,
    )

    @Serializable
    private data class DownloadResponse(val content: String = "")
}
