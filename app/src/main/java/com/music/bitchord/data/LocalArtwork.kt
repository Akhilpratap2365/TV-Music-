package com.music.bitchord.data

import android.content.Context
import coil3.ImageLoader
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.size.Dimension
import com.music.bitchord.data.model.CARD_ART_PX
import com.music.bitchord.data.model.Song
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

internal fun localArtworkRevisionToken(
    modifiedMs: Long,
    sizeBytes: Long,
    sidecarSignatures: List<String>,
): String = "r${LocalArtwork.REVISION_VERSION}:$modifiedMs:$sizeBytes:${sidecarSignatures.joinToString()}"

/**
 * Public facade for local album/track artwork. Delegates negative-cache state to
 * [LocalArtworkNegativeCache], sidecar/decoration rules to [LocalArtworkDecoration],
 * and thumbnail/3-tier decoding to [LocalArtworkDecoder].
 */
internal object LocalArtwork {
    internal const val REVISION_VERSION = 4
    internal const val PREFIX = "localcover:"
    internal const val THUMB_CACHE_DIR = "local-thumbnails"

    internal val coverBaseNames: List<String> get() = LocalArtworkDecoration.coverBaseNames
    internal val coverExtensions: Set<String> get() = LocalArtworkDecoration.coverExtensions

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val artworkDispatcher = Dispatchers.IO.limitedParallelism(2)
    /** Rows and cards use the cached thumbnail; headers and the player read the full cover. */
    private const val THUMB_FETCH_MAX_PX = CARD_ART_PX

    internal fun usesThumbnail(widthPx: Int?, heightPx: Int?): Boolean =
        widthPx != null && heightPx != null && widthPx <= THUMB_FETCH_MAX_PX && heightPx <= THUMB_FETCH_MAX_PX

    internal fun cacheKey(url: String, widthPx: Int?, heightPx: Int?): String? {
        if (!url.startsWith(PREFIX)) return null
        return if (usesThumbnail(widthPx, heightPx)) "$url#thumb" else "$url#full"
    }

    /**
     * Separates cached 256 px list thumbnails (`#thumb`) from full-resolution embedded/folder
     * covers (`#full`) in Coil's memory cache so opening an Album/Artist page never reuses a
     * blurry thumbnail previously decoded for a grid card.
     */
    class Keyer : coil3.key.Keyer<coil3.Uri> {
        override fun key(data: coil3.Uri, options: Options): String? {
            val width = (options.size.width as? Dimension.Pixels)?.px
            val height = (options.size.height as? Dimension.Pixels)?.px
            return cacheKey(data.toString(), width, height)
        }
    }

    data class SidecarCover(
        /** `"file:/path/to/cover.jpg"` or `"content://..."` */
        val source: String,
        /** Revision token combining mtime and byte length so replaced covers invalidate cache. */
        val signature: String,
    )

    data class FileRevisionToken(val modifiedMs: Long, val sizeBytes: Long)

    fun isCoverFileName(name: String): Boolean = LocalArtworkDecoration.isCoverFileName(name)

    fun coverSortOrder(name: String): Int = LocalArtworkDecoration.coverSortOrder(name)

    fun decorate(
        songs: List<Song>,
        prediscoveredCovers: Map<String, List<SidecarCover>> = emptyMap(),
    ): List<Song> = LocalArtworkDecoration.decorate(songs, prediscoveredCovers)

    fun decorateOne(song: Song, sidecars: List<SidecarCover>): Song =
        LocalArtworkDecoration.decorateOne(song, sidecars, mediaRevision = null)

    internal fun artworkRevisionToken(
        modifiedMs: Long,
        sizeBytes: Long,
        sidecars: List<SidecarCover>,
    ): String = LocalArtworkDecoration.artworkRevisionToken(modifiedMs, sizeBytes, sidecars)

    fun decorateOne(
        song: Song,
        sidecars: List<SidecarCover>,
        mediaRevision: FileRevisionToken?,
    ): Song = LocalArtworkDecoration.decorateOne(song, sidecars, mediaRevision)

    fun scanDirectoryCovers(directory: File): List<SidecarCover> =
        LocalArtworkDecoration.scanDirectoryCovers(directory)

    /**
     * Covers for a file opened on its own. Only images named as covers count: its
     * folder was never scanned, so any other picture there may be unrelated.
     */
    fun decorateSingle(song: Song): Song = LocalArtworkDecoration.decorateSingle(song)

    fun albumCover(tracks: List<Song>): String? = LocalArtworkDecoration.albumCover(tracks)

    /**
     * Reorders a `localcover:` source chain so the track's own `embedded:` artwork
     * takes priority over folder sidecar images (`folder.jpg`/`cover.jpg`).
     */
    internal fun promoteEmbeddedCover(url: String): String =
        LocalArtworkDecoration.promoteEmbeddedCover(url)

    /** Evicts Coil memory cache, disk thumbnail cache, and absent-cover flags for replaced covers. */
    fun invalidateCoversFor(context: Context, urls: Collection<String>) {
        if (urls.isEmpty()) return
        val appContext = context.applicationContext
        val unique = urls.filter { it.isNotBlank() }.toSet()
        if (unique.isEmpty()) return
        LocalArtworkNegativeCache.removeAll(appContext, unique)
        LocalArtworkDecoder.removeFromDiskCache(appContext, unique)
        runCatching {
            val mem = coil3.SingletonImageLoader.get(appContext).memoryCache ?: return@runCatching
            for (u in unique) {
                mem.remove(coil3.memory.MemoryCache.Key(u))
                mem.remove(coil3.memory.MemoryCache.Key("$u#thumb"))
                mem.remove(coil3.memory.MemoryCache.Key("$u#full"))
            }
        }
    }

    fun clearThumbnailCache(context: Context) {
        LocalArtworkNegativeCache.withWriteLock {
            LocalArtworkDecoder.clearDiskCache(context)
            LocalArtworkNegativeCache.clearLocked()
            EmbeddedArtDiskCache.clear(File(context.cacheDir, EmbeddedArtDiskCache.DIR_NAME))
        }
    }

    /**
     * Trims excess in-memory absent-cover entries under memory pressure without
     * doing disk I/O on the main thread, while retaining recent entries so returning
     * to the foreground does not re-trigger folder artwork flicker.
     */
    fun trimMemory() = LocalArtworkNegativeCache.trimMemory()

    /** Pre-loads persisted absent-cover URLs off the main thread at app startup. */
    fun warmAbsentCovers(context: Context) = LocalArtworkNegativeCache.ensureLoaded(context)

    /** Lock-free in-memory check (zero disk I/O) for URLs already known to have no decodable art. */
    fun isKnownMissing(url: String): Boolean = LocalArtworkNegativeCache.isKnownMissing(url)

    /** Reactive revision incremented whenever the negative cache loads, records, or clears entries. */
    val negativeCacheRevision: kotlinx.coroutines.flow.StateFlow<Int>
        get() = LocalArtworkNegativeCache.revision

    internal fun markKnownMissingForTest(url: String) = LocalArtworkNegativeCache.markForTest(url)

    internal fun clearKnownMissingForTest() = LocalArtworkNegativeCache.clearForTest()

    private const val PREWARM_BATCH = 12
    private const val PREWARM_CONCURRENCY_IDLE = 2
    private const val PREWARM_CONCURRENCY_PLAYING = 1
    private const val PREWARM_PLAYING_PACE_MS = 20L
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val prewarmDispatcher = Dispatchers.IO.limitedParallelism(PREWARM_CONCURRENCY_IDLE)
    private val thumbnailLocks = Array(32) { Mutex() }
    @Volatile private var userScrollingUntilMs: Long = 0L
    /** Set by PlaybackService so background thumbnail pre-warming throttles while audio plays. */
    @Volatile var playbackActive: Boolean = false

    private fun thumbnailLock(url: String): Mutex =
        thumbnailLocks[(url.hashCode() and Int.MAX_VALUE) % thumbnailLocks.size]

    internal fun warmKeys(songs: List<Song>): List<String> = songs.asSequence()
        .flatMap { sequenceOf(it.localAlbumArtwork, it.thumbnailUrl) }
        .filterNotNull()
        .filter { it.startsWith(PREFIX) }
        .distinct()
        .toList()

    /** Pauses background thumbnail pre-warming while the user is actively scrolling Local Music. */
    fun notifyUserScrolling(durationMs: Long = 350L) {
        userScrollingUntilMs = android.os.SystemClock.elapsedRealtime() + durationMs
    }

    private fun isLowBatteryOrPowerSave(context: Context): Boolean = runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        if (pm?.isPowerSaveMode == true) return@runCatching true
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
        val pct = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
        val charging = bm?.isCharging == true
        !charging && pct in 1..15
    }.getOrDefault(false)

    private fun canWarmArtwork(context: Context): Boolean {
        if (isLowBatteryOrPowerSave(context)) return false
        val runtime = Runtime.getRuntime()
        val limit = runtime.maxMemory()
        if (runtime.totalMemory() - runtime.freeMemory() >= limit - limit / 4) return false
        val power = context.getSystemService(android.os.PowerManager::class.java)
        return android.os.Build.VERSION.SDK_INT < 29 ||
            power == null || power.currentThermalStatus < android.os.PowerManager.THERMAL_STATUS_LIGHT
    }

    /** Warm every missing local thumbnail in bounded, scroll-friendly batches (continues screen-off). */
    suspend fun prewarmThumbnails(
        context: Context,
        keys: List<String>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Boolean = withContext(prewarmDispatcher) {
        if (keys.isEmpty()) return@withContext true
        if (!canWarmArtwork(context)) return@withContext false

        suspend fun awaitScrollIdle() {
            while (true) {
                val remaining = userScrollingUntilMs - android.os.SystemClock.elapsedRealtime()
                if (remaining <= 0L) break
                delay(remaining)
            }
        }

        awaitScrollIdle()
        LocalArtworkNegativeCache.ensureLoaded(context)
        val cache = runCatching { LocalArtworkDecoder.thumbnailCache(context) }.getOrNull() ?: return@withContext false
        val missing = keys.filter {
            !LocalArtworkNegativeCache.knownMissing(context, it) &&
                LocalArtworkDecoder.thumbnailIsMissing(cache, it)
        }
        if (missing.isEmpty()) return@withContext true
        onProgress(0, missing.size)
        val complete = AtomicBoolean(true)
        val aborted = AtomicBoolean(false)
        val doneCount = AtomicInteger(0)
        val nextIndex = AtomicInteger(0)
        val maxConcurrency = if (playbackActive) PREWARM_CONCURRENCY_PLAYING else PREWARM_CONCURRENCY_IDLE
        val workerCount = maxConcurrency.coerceAtMost(missing.size)
        try {
            coroutineScope {
                (0 until workerCount).map {
                    async {
                        while (true) {
                            if (aborted.get()) break
                            val index = nextIndex.getAndIncrement()
                            if (index >= missing.size) break
                            val url = missing[index]
                            yield()
                            awaitScrollIdle()
                            val checkStride = if (playbackActive) 4 else PREWARM_BATCH
                            if (index % checkStride == 0 && !canWarmArtwork(context)) {
                                aborted.set(true)
                                break
                            }
                            var decodedNow = false
                            thumbnailLock(url).withLock {
                                if (!LocalArtworkNegativeCache.knownMissing(context, url) &&
                                    LocalArtworkDecoder.thumbnailIsMissing(cache, url)
                                ) {
                                    // Lower priority only around the synchronous decode so it never
                                    // leaks onto shared Dispatchers.IO threads across suspension points.
                                    val prevPriority = runCatching {
                                        android.os.Process.getThreadPriority(android.os.Process.myTid())
                                    }.getOrNull()
                                    runCatching {
                                        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                                    }
                                    val bytes = try {
                                        LocalArtworkDecoder.decodeArtwork(context, url, cache)
                                    } finally {
                                        if (prevPriority != null) {
                                            runCatching { android.os.Process.setThreadPriority(prevPriority) }
                                        }
                                    }
                                    decodedNow = true
                                    val handled = if (bytes != null) {
                                        LocalArtworkDecoder.saveThumbnail(cache, url, bytes)
                                    } else {
                                        LocalArtworkNegativeCache.knownMissing(context, url)
                                    }
                                    if (!handled) complete.set(false)
                                }
                            }
                            if (decodedNow && playbackActive) {
                                delay(PREWARM_PLAYING_PACE_MS)
                            }
                            val done = doneCount.incrementAndGet()
                            if (done == missing.size || done % PREWARM_BATCH == 0) {
                                onProgress(done, missing.size)
                            }
                        }
                    }
                }.awaitAll()
            }
        } finally {
            LocalArtworkNegativeCache.flush(context)
        }
        !aborted.get() && complete.get()
    }

    class Factory(private val context: Context) : Fetcher.Factory<coil3.Uri> {
        override fun create(data: coil3.Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            val url = data.toString()
            if (!url.startsWith(PREFIX)) return null
            return object : Fetcher {
                override suspend fun fetch(): SourceFetchResult {
                    val thumbnails = LocalArtworkDecoder.thumbnailCache(context)
                    val width = options.size.width as? Dimension.Pixels
                    val height = options.size.height as? Dimension.Pixels
                    val small = usesThumbnail(width?.px, height?.px)
                    if (small) {
                        LocalArtworkDecoder.cachedThumbnail(thumbnails, url)?.let { return it }
                    }
                    return withContext(artworkDispatcher) {
                        if (small) {
                            thumbnailLock(url).withLock {
                                LocalArtworkDecoder.cachedThumbnail(thumbnails, url)
                                    ?: LocalArtworkDecoder.readArtwork(options.context, url, thumbnails)
                            }
                        } else {
                            LocalArtworkDecoder.readArtwork(options.context, url)
                        }
                    }
                }
            }
        }
    }
}
