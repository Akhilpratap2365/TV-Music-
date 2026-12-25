package com.music.bitchord.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.artworkAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import kotlin.math.max
import kotlin.math.roundToInt

enum class ArtworkSource {
    ITUNES,
    DEEZER,
    YOUTUBE_MUSIC,
}

data class ArtworkCandidate(
    val id: String,
    val title: String,
    val subtitle: String,
    val previewUrl: String,
    val fullUrl: String,
    val width: Int?,
    val height: Int?,
    val source: ArtworkSource,
)

data class NormalizedJpeg(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
)

/** Normalized square crop window inside an image (after EXIF orientation is applied). */
data class SquareCropSpec(
    val scale: Float = 1f,  // 1f = shortest side fills square, clamped to 1f..4f
    val panX: Float = 0f,   // -1f = left edge, 0f = centered, +1f = right edge
    val panY: Float = 0f,   // -1f = top edge, 0f = centered, +1f = bottom edge
)

/** Pixel rectangle describing a square crop region within a source bitmap. */
data class SquareCropRect(
    val left: Int,
    val top: Int,
    val size: Int,
)

/** Computes a guaranteed in-bounds 1:1 crop rectangle matching the interactive preview math. */
internal fun computeSquareCropRect(
    srcWidth: Int,
    srcHeight: Int,
    crop: SquareCropSpec,
): SquareCropRect {
    val safeW = srcWidth.coerceAtLeast(1)
    val safeH = srcHeight.coerceAtLeast(1)
    val minSide = minOf(safeW, safeH)
    val rawScale = if (crop.scale.isFinite()) crop.scale else 1f
    val rawPanX = if (crop.panX.isFinite()) crop.panX else 0f
    val rawPanY = if (crop.panY.isFinite()) crop.panY else 0f
    val clampedScale = rawScale.coerceIn(1f, MAX_CROP_ZOOM)
    val cropSide = (minSide / clampedScale).roundToInt().coerceIn(1, minSide)
    val maxLeft = (safeW - cropSide).coerceAtLeast(0)
    val maxTop = (safeH - cropSide).coerceAtLeast(0)
    val left = ((maxLeft / 2f) * (1f + rawPanX.coerceIn(-1f, 1f))).roundToInt().coerceIn(0, maxLeft)
    val top = ((maxTop / 2f) * (1f + rawPanY.coerceIn(-1f, 1f))).roundToInt().coerceIn(0, maxTop)
    return SquareCropRect(left = left, top = top, size = cropSide)
}

internal const val MAX_CROP_ZOOM = 4f

/**
 * Multi-source online album art search (iTunes, Deezer, YouTube Music) plus OOM-safe
 * JPEG normalization for both remote URLs and local Photo Picker URIs.
 */
object ArtworkSearchRepository {

    private const val MAX_COVER_SIDE = 1200
    private const val MAX_DECODE_SIDE = 2400
    private const val JPEG_QUALITY = 90
    private const val SOURCE_TIMEOUT_MS = 6_000L
    private const val MAX_IMAGE_DOWNLOAD_BYTES = 16 * 1024 * 1024
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val ITUNES_SIZE_REGEX = Regex("""/\d+x\d+(bb|sr|cc|bf)?\.(jpg|jpeg|png|webp)$""", RegexOption.IGNORE_CASE)

    suspend fun search(query: String, albumMode: Boolean): List<ArtworkCandidate> = coroutineScope {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@coroutineScope emptyList()

        val itunesJob = async(Dispatchers.IO) {
            withTimeoutOrNull(SOURCE_TIMEOUT_MS) {
                runCatching { searchItunes(trimmed, albumMode) }.getOrDefault(emptyList())
            }.orEmpty()
        }
        val deezerJob = async(Dispatchers.IO) {
            withTimeoutOrNull(SOURCE_TIMEOUT_MS) {
                runCatching { searchDeezer(trimmed, albumMode) }.getOrDefault(emptyList())
            }.orEmpty()
        }
        val ytmJob = async(Dispatchers.IO) {
            withTimeoutOrNull(SOURCE_TIMEOUT_MS) {
                runCatching { searchYouTubeMusic(trimmed, albumMode) }.getOrDefault(emptyList())
            }.orEmpty()
        }

        val itunes = itunesJob.await()
        val deezer = deezerJob.await()
        val ytm = ytmJob.await()

        val seenUrls = HashSet<String>()
        val seenIds = HashSet<String>()
        val combined = ArrayList<ArtworkCandidate>(itunes.size + deezer.size + ytm.size)
        // Interleave sources so "All" shows variety right at the top.
        val maxLen = maxOf(itunes.size, deezer.size, ytm.size)
        for (i in 0 until maxLen) {
            for (list in listOf(itunes, deezer, ytm)) {
                val item = list.getOrNull(i) ?: continue
                if (seenUrls.add(item.fullUrl) && seenIds.add(item.id)) combined.add(item)
            }
        }
        combined
    }

    private fun searchItunes(query: String, albumMode: Boolean): List<ArtworkCandidate> {
        val entity = if (albumMode) "album" else "song"
        val encoded = URLEncoder.encode(query, "UTF-8")
        val body = httpGetText("https://itunes.apple.com/search?term=$encoded&entity=$entity&limit=12")
            ?: return emptyList()
        val arr = JSONObject(body).optJSONArray("results") ?: JSONArray()
        val out = ArrayList<ArtworkCandidate>(arr.length())
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val rawUrl = obj.optString("artworkUrl100").takeIf { it.isNotBlank() }
                ?: obj.optString("artworkUrl60").takeIf { it.isNotBlank() }
                ?: continue
            val full = upgradeItunesUrl(rawUrl, 1200)
            if (!seen.add(full)) continue
            val preview = upgradeItunesUrl(rawUrl, 300)
            val title = if (albumMode) {
                obj.optString("collectionName").ifBlank { obj.optString("trackName") }
            } else {
                obj.optString("trackName").ifBlank { obj.optString("collectionName") }
            }
            val artist = obj.optString("artistName")
            val id = "itunes:${obj.optLong("collectionId")}:${obj.optLong("trackId")}:$i"
            out.add(
                ArtworkCandidate(
                    id = id,
                    title = title,
                    subtitle = artist,
                    previewUrl = preview,
                    fullUrl = full,
                    width = 1200,
                    height = 1200,
                    source = ArtworkSource.ITUNES,
                ),
            )
        }
        return out
    }

    private fun searchDeezer(query: String, albumMode: Boolean): List<ArtworkCandidate> {
        val endpoint = if (albumMode) "album" else "track"
        val encoded = URLEncoder.encode(query, "UTF-8")
        val body = httpGetText("https://api.deezer.com/search/$endpoint?q=$encoded&limit=12")
            ?: return emptyList()
        val arr = JSONObject(body).optJSONArray("data") ?: JSONArray()
        val out = ArrayList<ArtworkCandidate>(arr.length())
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val albumObj = if (albumMode) obj else obj.optJSONObject("album")
            val full = albumObj?.optString("cover_xl")?.takeIf { it.isNotBlank() }
                ?: albumObj?.optString("cover_big")?.takeIf { it.isNotBlank() }
                ?: continue
            if (!seen.add(full)) continue
            val preview = albumObj.optString("cover_medium").takeIf { it.isNotBlank() } ?: full
            val title = obj.optString("title")
            val artist = obj.optJSONObject("artist")?.optString("name").orEmpty()
            val id = "deezer:$endpoint:${obj.optLong("id")}:$i"
            out.add(
                ArtworkCandidate(
                    id = id,
                    title = title,
                    subtitle = artist,
                    previewUrl = preview,
                    fullUrl = full,
                    width = 1000,
                    height = 1000,
                    source = ArtworkSource.DEEZER,
                ),
            )
        }
        return out
    }

    private suspend fun searchYouTubeMusic(query: String, albumMode: Boolean): List<ArtworkCandidate> {
        val allResults = YtMusicRepository.search(query, SearchFilter.ALL).getOrNull().orEmpty()
        val extraResults = if (albumMode) {
            YtMusicRepository.search(query, SearchFilter.ALBUMS).getOrNull().orEmpty() +
                YtMusicRepository.search(query, SearchFilter.PLAYLISTS).getOrNull().orEmpty().take(4)
        } else {
            YtMusicRepository.search(query, SearchFilter.PLAYLISTS).getOrNull().orEmpty().take(4)
        }
        val merged = allResults + extraResults
        val out = ArrayList<ArtworkCandidate>()
        val seenUrls = HashSet<String>()
        val seenIds = HashSet<String>()
        for (result in merged) {
            when (result) {
                is SearchResult.Browse -> {
                    val item = result.item
                    if (item.type != BrowseType.ALBUM && item.type != BrowseType.PLAYLIST) continue
                    val raw = item.thumbnailUrl?.takeIf { it.isNotBlank() } ?: continue
                    val full = upgradeYtmUrl(raw, 1200)
                    val id = "ytm:${item.browseId}"
                    if (!seenUrls.add(full) || !seenIds.add(id)) continue
                    out.add(
                        ArtworkCandidate(
                            id = id,
                            title = item.title,
                            subtitle = item.subtitle,
                            previewUrl = upgradeYtmUrl(raw, 300),
                            fullUrl = full,
                            width = 1200,
                            height = 1200,
                            source = ArtworkSource.YOUTUBE_MUSIC,
                        ),
                    )
                }
                is SearchResult.Track, is SearchResult.TopTrack -> {
                    val song = when (result) {
                        is SearchResult.Track -> result.song
                        is SearchResult.TopTrack -> result.song
                        else -> continue
                    }
                    val raw = song.thumbnailUrl?.takeIf { it.isNotBlank() } ?: continue
                    val full = upgradeYtmUrl(raw, 1200)
                    val id = "ytm:song:${song.videoId}"
                    if (!seenUrls.add(full) || !seenIds.add(id)) continue
                    out.add(
                        ArtworkCandidate(
                            id = id,
                            title = song.title,
                            subtitle = song.artist,
                            previewUrl = upgradeYtmUrl(raw, 300),
                            fullUrl = full,
                            width = 1200,
                            height = 1200,
                            source = ArtworkSource.YOUTUBE_MUSIC,
                        ),
                    )
                }
                else -> Unit
            }
            if (out.size >= 16) break
        }
        return out
    }

    internal fun upgradeItunesUrl(raw: String, sizePx: Int): String =
        if (ITUNES_SIZE_REGEX.containsMatchIn(raw)) {
            raw.replace(ITUNES_SIZE_REGEX, "/${sizePx}x${sizePx}bb.jpg")
        } else {
            raw
        }

    internal fun upgradeYtmUrl(raw: String, sizePx: Int): String =
        raw.artworkAt(sizePx) ?: raw

    suspend fun fetchAndNormalizeJpeg(
        url: String,
        crop: SquareCropSpec? = null,
    ): NormalizedJpeg? = withContext(Dispatchers.IO) {
        val raw = runCatching { httpGetBytes(url) }.getOrNull() ?: return@withContext null
        normalizeJpegBytes(raw, crop = crop)
    }

    suspend fun decodeAndNormalizeJpeg(
        context: Context,
        uri: Uri,
        crop: SquareCropSpec? = null,
    ): NormalizedJpeg? = withContext(Dispatchers.IO) {
        val targetMax = if (crop != null) MAX_DECODE_SIDE else MAX_COVER_SIDE
        runCatching {
            val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val w = info.size.width
                    val h = info.size.height
                    val longest = max(w, h)
                    if (longest > targetMax) {
                        val scale = targetMax.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (w * scale).roundToInt().coerceAtLeast(1),
                            (h * scale).roundToInt().coerceAtLeast(1),
                        )
                    }
                }
            } else {
                val resolver = context.contentResolver
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                val probeStream = resolver.openInputStream(uri) ?: return@runCatching null
                probeStream.use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                val opts = buildBoundedDecodeOptions(bounds.outWidth, bounds.outHeight, targetMax)
                val decodeStream = resolver.openInputStream(uri) ?: return@runCatching null
                decodeStream.use { BitmapFactory.decodeStream(it, null, opts) }
            } ?: return@runCatching null
            bitmapToNormalizedJpeg(decoded, crop = crop)
        }.getOrNull()
    }

    private fun normalizeJpegBytes(
        raw: ByteArray,
        crop: SquareCropSpec? = null,
    ): NormalizedJpeg? = runCatching {
        val targetMax = if (crop != null) MAX_DECODE_SIDE else MAX_COVER_SIDE
        val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(java.nio.ByteBuffer.wrap(raw))
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
                val w = info.size.width
                val h = info.size.height
                val longest = max(w, h)
                if (longest > targetMax) {
                    val scale = targetMax.toFloat() / longest.toFloat()
                    decoder.setTargetSize(
                        (w * scale).roundToInt().coerceAtLeast(1),
                        (h * scale).roundToInt().coerceAtLeast(1),
                    )
                }
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val opts = buildBoundedDecodeOptions(bounds.outWidth, bounds.outHeight, targetMax)
            BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
        } ?: return@runCatching null
        bitmapToNormalizedJpeg(decoded, crop = crop)
    }.getOrNull()

    private fun bitmapToNormalizedJpeg(
        source: Bitmap,
        crop: SquareCropSpec? = null,
    ): NormalizedJpeg? {
        var current = source
        return try {
            val w = current.width
            val h = current.height
            if (w <= 0 || h <= 0) return null
            if (crop != null) {
                val rect = computeSquareCropRect(w, h, crop)
                if (!(rect.left == 0 && rect.top == 0 && rect.size == w && rect.size == h)) {
                    val cropped = Bitmap.createBitmap(current, rect.left, rect.top, rect.size, rect.size)
                    if (cropped !== current) {
                        current.recycle()
                        current = cropped
                    }
                }
            }
            val ww = current.width
            val wh = current.height
            val longest = max(ww, wh)
            if (longest > MAX_COVER_SIDE) {
                val scale = MAX_COVER_SIDE.toFloat() / longest.toFloat()
                val nw = (ww * scale).roundToInt().coerceAtLeast(1)
                val nh = (wh * scale).roundToInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(current, nw, nh, true)
                if (scaled !== current) {
                    current.recycle()
                    current = scaled
                }
            }
            val out = ByteArrayOutputStream()
            if (!current.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) return null
            NormalizedJpeg(bytes = out.toByteArray(), width = current.width, height = current.height)
        } finally {
            if (!current.isRecycled) {
                current.recycle()
            }
        }
    }

    private fun buildBoundedDecodeOptions(
        width: Int,
        height: Int,
        targetMax: Int,
    ): BitmapFactory.Options {
        val sample = computeInSampleSize(width, height, targetMax)
        val sampledLongest = max(width, height) / sample
        return BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            // On API 26–27 where ImageDecoder isn't available, exact density scaling keeps
            // decoded bitmaps strictly <= targetMax without losing cover resolution on
            // 1201–2399 px sources (e.g. 1400 px -> 1200 px instead of 700 px).
            if (targetMax > 0 && sampledLongest > targetMax) {
                inScaled = true
                inDensity = sampledLongest
                inTargetDensity = targetMax
            }
        }
    }

    internal fun computeInSampleSize(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        val longest = max(width, height)
        if (maxSide <= 0) return 1
        while (longest / (sample * 2) >= maxSide) {
            sample *= 2
        }
        return sample
    }

    private fun httpGetText(url: String): String? {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        Http.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            return response.body?.string()
        }
    }

    private fun httpGetBytes(url: String): ByteArray? {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        Http.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            val len = body.contentLength()
            if (len > MAX_IMAGE_DOWNLOAD_BYTES) return null
            val out = ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_IMAGE_DOWNLOAD_BYTES) return null
                    out.write(buf, 0, n)
                }
            }
            return out.toByteArray()
        }
    }
}
