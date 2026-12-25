package com.music.bitchord.data.remote

import android.content.Context
import android.net.Uri
import com.music.bitchord.data.model.Song
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Embedded covers for remote tracks, extracted lazily and cached.
 *
 * Listings never touch audio bytes, so a track whose art lives inside the
 * file arrives with no thumbnail. The first surface that wants to draw it —
 * a row, an album card, the player — asks here instead: memory first, then
 * a disk cache of extracted pictures, and only then the bounded ranged
 * reads that pull the picture out of the file. Concurrent asks for one
 * track share a single extraction.
 *
 * Disk names are content-blind hashes of the track id: ids embed full URLs
 * with slashes and escapes that must never reach the filesystem. A
 * server-side overwrite keeps serving the stale copy — accepted, since
 * revalidating would cost a request per row per list.
 */
object RemoteArtworkStore {

    private const val MAX_DIR_BYTES = 100L * 1024 * 1024
    private const val MAX_MEMORY_ENTRIES = 1_024
    private const val MAX_ABSENT_ENTRIES = 4_096

    @Volatile
    internal var pictureFetcher: suspend (url: String, isSmb: Boolean) -> RemoteArtReader.PictureResult =
        RemoteArtReader::fetchPicture

    private data class DiskEntry(
        val stem: String,
        val file: File,
        val sizeBytes: Long,
    )

    private val memoryLock = Any()
    private val memory = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_MEMORY_ENTRIES
    }
    private val absentArt = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > MAX_ABSENT_ENTRIES
    }

    private val diskLock = Any()
    private var diskIndexDir: File? = null
    private val diskIndex = LinkedHashMap<String, DiskEntry>(64, 0.75f, true)
    private var totalDiskBytes: Long = 0L

    internal data class GroupMemorySnapshot(
        val hasRemote: Boolean,
        val coverUrl: String?,
    )

    internal fun isRemoteSong(song: Song): Boolean =
        song.videoId.startsWith("smb:") || song.videoId.startsWith("webdav:")

    /**
     * Lock-minimal main-thread-safe memory lookup (never computes SHA-1 and never
     * acquires [diskLock], preventing contention with IO disk indexing during composition).
     */
    internal fun peekMemory(videoId: String): String? =
        synchronized(memoryLock) { memory[videoId] }

    /**
     * Single-pass zero-I/O check for remote presence and any already-available cover
     * across [songs] (either an existing `thumbnailUrl` or an already-extracted cover
     * in memory), letting album/artist/folder cards render on Frame 0 with zero flicker.
     */
    internal fun inspectGroupMemory(songs: List<Song>): GroupMemorySnapshot {
        var hasRemote = false
        var firstThumb: String? = null
        for (song in songs) {
            if (firstThumb == null) {
                song.thumbnailUrl?.takeIf(String::isNotBlank)?.let { firstThumb = it }
            }
            if (!hasRemote && isRemoteSong(song)) {
                hasRemote = true
            }
            if (firstThumb != null && hasRemote) {
                return GroupMemorySnapshot(hasRemote = true, coverUrl = firstThumb)
            }
        }
        if (firstThumb != null) {
            return GroupMemorySnapshot(hasRemote = hasRemote, coverUrl = firstThumb)
        }
        if (!hasRemote) {
            return GroupMemorySnapshot(hasRemote = false, coverUrl = null)
        }
        val memHit = synchronized(memoryLock) {
            var found: String? = null
            for (song in songs) {
                if (!isRemoteSong(song)) continue
                val hit = memory[song.videoId]
                if (hit != null) {
                    found = hit
                    break
                }
            }
            found
        }
        return GroupMemorySnapshot(hasRemote = true, coverUrl = memHit)
    }

    internal fun peekGroupArtMemory(songs: List<Song>): String? =
        inspectGroupMemory(songs).coverUrl

    private fun absentKey(song: Song): String =
        "${song.videoId}:${song.localFileSizeBytes ?: 0L}"

    private fun rememberPath(key: String, path: String) {
        synchronized(memoryLock) {
            absentArt.entries.removeIf { it.key == key || it.key.startsWith("$key:") }
            memory[key] = path
        }
    }

    private fun isKnownAbsent(absentCacheKey: String): Boolean = synchronized(memoryLock) {
        absentArt[absentCacheKey] == true
    }

    private fun markAbsent(absentCacheKey: String) {
        synchronized(memoryLock) {
            absentArt[absentCacheKey] = true
        }
    }

    /** Clears in-memory path and absent-art caches under memory pressure; disk files remain intact. */
    internal fun trimMemory() {
        synchronized(memoryLock) {
            memory.clear()
            absentArt.clear()
        }
    }

    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<String?>>()
    private val claimed = ConcurrentHashMap.newKeySet<String>()
    private val inFlightLock = Mutex()
    /** Caps concurrent group fallback probes when scrolling many artless SMB/WebDAV cards. */
    private val groupResolveSemaphore = Semaphore(permits = 3)

    /**
     * A drawable art URI for [song]: its own thumbnail when it has one, else
     * the extracted embedded picture, else null. Never throws.
     */
    suspend fun resolveArt(context: Context, song: Song): String? {
        song.thumbnailUrl?.takeIf(String::isNotBlank)?.let { return it }
        val key = song.videoId
        val negKey = absentKey(song)
        peekMemory(key)?.let { return it }
        if (isKnownAbsent(negKey)) return null
        val appContext = context.applicationContext
        val cachedOnDisk = withContext(Dispatchers.IO) { diskHit(appContext, key) }
        cachedOnDisk?.let {
            rememberPath(key, it)
            return it
        }
        val job = inFlightLock.withLock {
            inFlight.getOrPut(key) { CompletableDeferred() }
        }
        if (claimed.add(key)) {
            try {
                job.complete(extractAndStore(appContext, song, key))
            } catch (e: Throwable) {
                job.completeExceptionally(e)
                throw e
            } finally {
                claimed.remove(key)
                inFlightLock.withLock {
                    inFlight.remove(key, job)
                }
            }
        }
        return runCatching { job.await() }.getOrNull()?.also { rememberPath(key, it) }
    }

    /**
     * Resolves a cover for a group of [songs] (album, artist, folder, playlist) with
     * sibling-track fallback:
     * 1. Any existing `thumbnailUrl` on a track (instant).
     * 2. Any already-extracted cover in memory across all tracks (instant).
     * 3. Any already-extracted cover on disk across all remote tracks (zero network).
     * 4. Bounded lazy extraction across up to [maxCandidates] remote tracks, prioritizing
     *    one track per distinct folder/disc first before trying additional tracks.
     */
    suspend fun resolveGroupArt(
        context: Context,
        songs: List<Song>,
        maxCandidates: Int = 6,
    ): String? {
        if (songs.isEmpty()) return null
        peekGroupArtMemory(songs)?.let { return it }
        val remotes = songs.filter(::isRemoteSong)
        if (remotes.isEmpty()) return null
        val appContext = context.applicationContext
        val limit = maxCandidates.coerceAtLeast(1)
        val diskProbeLimit = maxOf(limit * 4, 24)
        // Pick one representative per distinct folder/disc first so multi-disc albums
        // probe Disc 1, Disc 2, ... before spending attempts on repeated tracks of Disc 1.
        val prioritized = prioritizeRemoteCandidates(remotes, diskProbeLimit)
        val cachedOnDisk = withContext(Dispatchers.IO) {
            diskHitFirst(appContext, prioritized)
        }
        if (cachedOnDisk != null) return cachedOnDisk
        val candidates = ArrayList<Song>(minOf(limit, prioritized.size))
        for (song in prioritized) {
            if (isKnownAbsent(absentKey(song))) continue
            candidates.add(song)
            if (candidates.size >= limit) break
        }
        if (candidates.isEmpty()) return null
        return groupResolveSemaphore.withPermit {
            // Re-check memory after waiting for a permit in case another card resolved a track.
            peekGroupArtMemory(songs)?.let { return@withPermit it }
            for (candidate in candidates) {
                resolveArt(appContext, candidate)?.let { return@withPermit it }
            }
            null
        }
    }

    private fun prioritizeRemoteCandidates(remotes: List<Song>, maxCount: Int): List<Song> {
        val seenIds = HashSet<String>(minOf(remotes.size, maxCount * 2))
        val seenDirs = HashSet<String>()
        val primary = ArrayList<Song>(minOf(maxCount, remotes.size))
        val overflow = ArrayList<Song>()
        for (song in remotes) {
            if (!seenIds.add(song.videoId)) continue
            val dir = (song.localUri ?: song.videoId).substringBeforeLast('/')
            if (seenDirs.add(dir)) {
                primary.add(song)
                if (primary.size >= maxCount) return primary
            } else if (overflow.size < maxCount) {
                overflow.add(song)
            }
        }
        for (song in overflow) {
            primary.add(song)
            if (primary.size >= maxCount) break
        }
        return primary
    }

    private fun diskHitFirst(context: Context, candidates: List<Song>): String? {
        if (candidates.isEmpty()) return null
        val dir = File(context.cacheDir, "remote_art")
        if (!dir.isDirectory) return null
        val stems = candidates.map { it.videoId to cacheKey(it.videoId) }
        val matched: Pair<String, File>? = synchronized(diskLock) {
            ensureDiskIndexLocked(dir)
            var found: Pair<String, File>? = null
            for ((videoId, stem) in stems) {
                val entry = diskIndex[stem] ?: continue
                if (!entry.file.isFile || entry.file.length() <= 0L) {
                    diskIndex.remove(stem)
                    totalDiskBytes = (totalDiskBytes - entry.sizeBytes).coerceAtLeast(0L)
                } else {
                    found = videoId to entry.file
                    break
                }
            }
            found
        }
        return matched?.let { (videoId, file) ->
            fileUri(file).also { rememberPath(videoId, it) }
        }
    }

    private suspend fun extractAndStore(context: Context, song: Song, key: String): String? =
        withContext(Dispatchers.IO) {
            val url = song.localUri?.takeIf { it.startsWith("http") || it.startsWith("smb://") }
                ?: return@withContext null
            val picture = when (val fetched = pictureFetcher(url, url.startsWith("smb://"))) {
                is RemoteArtReader.PictureResult.Found -> fetched.picture
                RemoteArtReader.PictureResult.Absent -> {
                    markAbsent(absentKey(song))
                    return@withContext null
                }
                RemoteArtReader.PictureResult.Failed -> return@withContext null
            }
            val dir = File(context.cacheDir, "remote_art").apply { mkdirs() }
            val stem = cacheKey(key)
            val file = File(dir, "$stem.${extensionFor(picture.mime)}")
            val tmp = File(dir, "$stem.${System.nanoTime()}.tmp")
            val written = runCatching {
                tmp.outputStream().use { it.write(picture.bytes) }
                if (!tmp.renameTo(file)) {
                    // Fallback copy if rename across mount/existing file fails; delete tmp either way.
                    file.outputStream().use { out -> tmp.inputStream().use { it.copyTo(out) } }
                    tmp.delete()
                }
                recordDiskWrite(dir, stem, file, picture.bytes.size.toLong(), MAX_DIR_BYTES)
                true
            }.onFailure {
                runCatching { tmp.delete() }
            }.getOrDefault(false)
            if (!written) return@withContext null
            fileUri(file)
        }

    private fun diskHit(context: Context, key: String): String? {
        val dir = File(context.cacheDir, "remote_art")
        if (!dir.isDirectory) return null
        val stem = cacheKey(key)
        val entry = synchronized(diskLock) {
            ensureDiskIndexLocked(dir)
            val found = diskIndex[stem]
            if (found != null && (!found.file.isFile || found.file.length() <= 0L)) {
                diskIndex.remove(stem)
                totalDiskBytes = (totalDiskBytes - found.sizeBytes).coerceAtLeast(0L)
                null
            } else {
                found
            }
        }
        return entry?.let { fileUri(it.file) }
    }

    private fun ensureDiskIndexLocked(dir: File) {
        if (diskIndexDir == dir) return
        diskIndex.clear()
        totalDiskBytes = 0L
        diskIndexDir = dir
        val allFiles = dir.listFiles().orEmpty()
        val files = allFiles.filter { f ->
            if (!f.isFile) return@filter false
            if (f.name.endsWith(".tmp")) {
                runCatching { f.delete() }
                return@filter false
            }
            f.length() > 0L
        }.sortedBy { it.lastModified() }
        for (file in files) {
            val stem = file.name.substringBefore('.')
            if (stem.isBlank()) continue
            val len = file.length()
            val prev = diskIndex.put(stem, DiskEntry(stem, file, len))
            if (prev != null) {
                totalDiskBytes = (totalDiskBytes - prev.sizeBytes).coerceAtLeast(0L)
                if (prev.file != file) runCatching { prev.file.delete() }
            }
            totalDiskBytes += len
        }
    }

    private fun fileUri(file: File): String =
        runCatching { Uri.fromFile(file)?.toString() }.getOrNull() ?: "file://${file.absolutePath}"

    internal fun recordDiskWrite(
        dir: File,
        stem: String,
        file: File,
        sizeBytes: Long,
        maxBytes: Long = MAX_DIR_BYTES,
    ) {
        val toDelete = ArrayList<File>()
        val evictedUris = ArrayList<String>()
        synchronized(diskLock) {
            ensureDiskIndexLocked(dir)
            val prev = diskIndex.remove(stem)
            if (prev != null) {
                totalDiskBytes = (totalDiskBytes - prev.sizeBytes).coerceAtLeast(0L)
                if (prev.file != file) {
                    toDelete.add(prev.file)
                    evictedUris.add(fileUri(prev.file))
                }
            }
            diskIndex[stem] = DiskEntry(stem, file, sizeBytes)
            totalDiskBytes += sizeBytes
            val iter = diskIndex.entries.iterator()
            while (totalDiskBytes > maxBytes && iter.hasNext()) {
                val eldest = iter.next().value
                if (eldest.stem == stem) continue
                iter.remove()
                totalDiskBytes = (totalDiskBytes - eldest.sizeBytes).coerceAtLeast(0L)
                toDelete.add(eldest.file)
                evictedUris.add(fileUri(eldest.file))
            }
        }
        if (evictedUris.isNotEmpty()) {
            val evictedSet = evictedUris.toHashSet()
            synchronized(memoryLock) {
                val memIter = memory.entries.iterator()
                while (memIter.hasNext()) {
                    if (memIter.next().value in evictedSet) memIter.remove()
                }
            }
        }
        toDelete.forEach { runCatching { it.delete() } }
    }

    internal fun resetForTesting() {
        pictureFetcher = RemoteArtReader::fetchPicture
        synchronized(memoryLock) {
            memory.clear()
            absentArt.clear()
        }
        synchronized(diskLock) {
            diskIndexDir = null
            diskIndex.clear()
            totalDiskBytes = 0L
        }
    }

    internal fun memorySizeForTesting(): Int = synchronized(memoryLock) { memory.size }

    internal fun absentSizeForTesting(): Int = synchronized(memoryLock) { absentArt.size }

    internal fun isKnownAbsentForTesting(key: String): Boolean = isKnownAbsent(key)

    internal fun markAbsentForTesting(key: String) = markAbsent(key)

    internal fun rememberPathForTesting(key: String, path: String) = rememberPath(key, path)

    private fun extensionFor(mime: String): String = when (mime.lowercase()) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/bmp" -> "bmp"
        else -> "bin"
    }

    private fun cacheKey(videoId: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
        return digest.digest(videoId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
