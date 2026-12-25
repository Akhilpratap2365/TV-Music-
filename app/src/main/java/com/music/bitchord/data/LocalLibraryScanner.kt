package com.music.bitchord.data

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.LocalMusicScanMode
import com.music.bitchord.download.Downloads
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Core Local Music scan engine: MediaStore/SAF/legacy discovery, fast-path signature
 * verification, bounded parallel tag/artwork enrichment, periodic checkpoints, CUE
 * expansion, and discovered playlist auto-import.
 */
internal object LocalLibraryScanner {
    private const val TAG_SCHEMA_VERSION = FastAudioTagReader.SCHEMA_VERSION
    private const val FIRST_EMIT_COUNT = 10
    private const val FIRST_EMIT_MS = 120L
    private const val PROGRESS_BATCH_SIZE = 25
    private const val FIRST_SCAN_INITIAL_COUNT = 60
    private const val FIRST_SCAN_BATCH_SIZE = 500
    private const val FIRST_SCAN_UPDATE_MS = 1_500L
    private const val EMIT_INTERVAL_MS = 200L
    private const val CHECKPOINT_EVERY_NEW = 2_000
    private const val CHECKPOINT_INTERVAL_MS = 10_000L

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val indexWorkers = Dispatchers.IO.limitedParallelism(
        Runtime.getRuntime().availableProcessors().coerceIn(2, 6),
    )

    private val LocalMediaRepository.DiscoveredAudioFile.revision: LocalIndexFileRevision
        get() = LocalIndexFileRevision(lastModifiedMs, sizeBytes)

    private fun cueSignatureOf(cues: List<LocalMediaRepository.DiscoveredPlaylistFile>): String {
        if (cues.isEmpty()) return ""
        return cues.asSequence()
            .map { "${it.path ?: it.uri}|${it.lastModifiedMs}" }
            .sorted()
            .joinToString("\n")
    }

    internal fun isPathOnUnmountedExternalVolume(path: String?): Boolean =
        LocalStorageVolumes.isPathOnUnmountedExternalVolume(path)

    suspend fun runScan(
        context: Context,
        forceFull: Boolean,
        silent: Boolean,
        gen: Long,
        reasons: Map<LocalLibraryIndex.RefreshReason, Uri?>,
    ) {
        fun isCancelledNow(): Boolean = LocalLibraryIndex.isScanCancelled(gen)
        fun ensureGeneration() {
            if (isCancelledNow()) throw CancellationException()
        }
        ensureGeneration()
        val imageUri = reasons[LocalLibraryIndex.RefreshReason.IMAGE_CHANGED]
        if (reasons.keys == setOf(LocalLibraryIndex.RefreshReason.IMAGE_CHANGED) && imageUri != null &&
            imageUri.lastPathSegment?.toLongOrNull() != null
        ) {
            // Deleted rows or inaccessible metadata require a conservative cover check.
            val name = runCatching {
                context.contentResolver.query(imageUri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()
            if (name != null && !LocalArtwork.isCoverFileName(name)) return
        }
        val mode = AppSettings.localMusicScanMode.value
        if (mode == LocalMusicScanMode.NOT_CONFIGURED) {
            LocalLibraryIndex.updateScanProgress(gen, LocalLibraryIndex.ScanProgress())
            return
        }

        val key = LocalLibraryIndex.sourceKey()
        val previous = LocalLibraryIndex.readCachedIndex(context)
        val sameSource = previous != null && previous.source == key
        val oldEntries = if (sameSource) previous!!.entries else emptyList()
        val isSilentCheck = silent && !forceFull

        // Seed live list immediately from cache so returning users never see a blank screen.
        // When the folder set was edited, keep every cached song still in scope on screen and
        // drop the songs of removed folders instantly instead of blanking the list.
        if (sameSource) {
            if (LocalLibraryIndex.songs.value.isEmpty() && oldEntries.isNotEmpty() && !isCancelledNow()) {
                LocalLibraryIndex.publishSongs(gen, LocalLibraryIndex.filterIgnored(previous!!.publishedSongs()))
            }
        } else if (previous != null) {
            val folders = AppSettings.localMusicFolders.value
            val excluded = AppSettings.localMusicExcludedFolders.value
            val kept = previous.publishedSongs().filter {
                LocalMediaRepository.isSongInScope(it, mode, folders, excluded)
            }
            val visibleKept = LocalLibraryIndex.filterIgnored(kept)
            if ((visibleKept.isNotEmpty() || LocalLibraryIndex.songs.value.isNotEmpty()) && !isCancelledNow()) {
                LocalLibraryIndex.publishSongs(gen, visibleKept)
            }
        }

        val useLegacy = LocalStorageVolumes.shouldUseLegacyScan(context, AppSettings.localLegacyScanMode.value)
        val hasStoragePerm = LocalMediaRepository.hasStoragePermission(context)
        val hasSafFolders = mode == LocalMusicScanMode.SPECIFIC_FOLDERS &&
            AppSettings.localMusicFolders.value.any { it.isTreeUri }

        if (!hasStoragePerm && !hasSafFolders && !useLegacy) {
            LocalLibraryIndex.updateScanProgress(gen, LocalLibraryIndex.ScanProgress(phase = LocalLibraryIndex.ScanPhase.UNAVAILABLE))
            return
        }

        // Fast-path: pure MediaStore ALL_FOLDERS with unchanged COUNT/MAX(date_modified)/MAX(_id)
        // AND unchanged sibling .cue sheets (so newly added, edited, or removed .cue files still trigger expansion).
        if (isSilentCheck && reasons.keys == setOf(LocalLibraryIndex.RefreshReason.SETTINGS_OR_PERMISSION) &&
            sameSource && mode == LocalMusicScanMode.ALL_FOLDERS && !useLegacy
        ) {
            val currentSig = LocalMediaRepository.mediaStoreSignature(context)
            ensureGeneration()
            if (currentSig != null &&
                currentSig == previous?.mediaStoreSignature &&
                oldEntries.isNotEmpty() &&
                oldEntries.all {
                    it.tagSchemaVersion == TAG_SCHEMA_VERSION &&
                        it.artworkRevisionVersion == LocalArtwork.REVISION_VERSION
                }
            ) {
                val probedCueSig = cueSignatureOf(
                    LocalMediaRepository.probeSiblingCueFilesForPaths(
                        paths = oldEntries.map { it.song.localPath },
                        filterNonMusic = AppSettings.filterNonMusicAudio.value,
                        isCancelled = ::isCancelledNow,
                    ),
                )
                ensureGeneration()
                if (probedCueSig == previous.cueSignature) {
                    LocalLibraryIndex.markScanCompletedNow()
                    LocalLibraryIndex.warmArtwork(context, LocalLibraryIndex.filterIgnored(previous.publishedSongs()), gen)
                    return
                }
            }
        }

        ensureGeneration()
        if (!isSilentCheck) {
            LocalLibraryIndex.updateScanProgress(
                gen,
                LocalLibraryIndex.ScanProgress(phase = LocalLibraryIndex.ScanPhase.DISCOVERING, discovered = 0),
            )
        }

        val discovery = try {
            LocalMediaRepository.discoverLocalMusic(
                context = context,
                isCancelled = ::isCancelledNow,
            ) { count ->
                ensureGeneration()
                if (!isSilentCheck && !isCancelledNow()) {
                    LocalLibraryIndex.updateScanProgress(
                        gen,
                        LocalLibraryIndex.ScanProgress(phase = LocalLibraryIndex.ScanPhase.DISCOVERING, discovered = count),
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            LocalLibraryIndex.updateScanProgress(gen, LocalLibraryIndex.ScanProgress())
            throw cancelled
        } catch (_: Exception) {
            if (!isSilentCheck && !isCancelledNow()) {
                LocalLibraryIndex.updateScanProgress(
                    gen,
                    LocalLibraryIndex.ScanProgress(phase = LocalLibraryIndex.ScanPhase.UNAVAILABLE),
                )
            }
            return
        }

        ensureGeneration()
        if (LocalLibraryIndex.sourceKey() != key) {
            LocalLibraryIndex.updateScanProgress(gen, LocalLibraryIndex.ScanProgress())
            return
        }

        // Unmount protection: if a previously indexed external volume/folder is currently
        // unreadable, keep cached tracks and report UNAVAILABLE instead of wiping the library.
        val discoveredUris = discovery.files.mapTo(HashSet(discovery.files.size)) { it.uri }
        val unmountedPreviouslyIndexed = discovery.unavailableVolumes || oldEntries.any { entry ->
            entry.song.localUri !in discoveredUris && isPathOnUnmountedExternalVolume(entry.song.localPath)
        }
        if (unmountedPreviouslyIndexed && discovery.files.size < oldEntries.size) {
            if (!isCancelledNow()) {
                LocalLibraryIndex.updateScanProgress(
                    gen,
                    LocalLibraryIndex.ScanProgress(
                        phase = LocalLibraryIndex.ScanPhase.UNAVAILABLE,
                        revokedFolders = discovery.revokedSafFolders,
                    ),
                )
            }
            return
        }

        val total = discovery.files.size
        val currentCueSignature = cueSignatureOf(discovery.cueFiles)
        val previousKeys = previous?.publishedSongs().orEmpty().mapTo(HashSet()) { LocalLibraryIndex.songStableKey(it) }
        if (total == 0) {
            ensureGeneration()
            val emptySaved = LocalIndexSavedV2(key, discovery.mediaStoreSignature, emptyList())
            if (emptySaved != previous || LocalLibraryIndex.hasPendingSave()) {
                LocalLibraryIndex.persistIndex(context, emptySaved) { !isCancelledNow() }
            }
            LocalLibraryIndex.publishSongs(gen, emptyList())
            LocalLibraryIndex.updateScanProgress(gen, LocalLibraryIndex.ScanProgress(revokedFolders = discovery.revokedSafFolders))
            LocalLibraryIndex.markScanCompletedNow()
            if (!isSilentCheck) {
                LocalLibraryIndex.emitScanCompletion(
                    LocalLibraryIndex.ScanCompletion(total = 0, added = 0, removed = previousKeys.size),
                )
            }
            return
        }

        val priorByUri = previous?.entries.orEmpty().associateBy { it.song.localUri }

        val previouslyRejected = if (sameSource) previous?.rejectedFiles.orEmpty() else emptyMap()
        val rejected = ConcurrentHashMap<String, LocalIndexFileRevision>()
        val newUris = if (isSilentCheck) discovery.files.asSequence()
            .filter { it.uri !in priorByUri && previouslyRejected[it.uri] != it.revision }
            .mapTo(HashSet()) { it.uri }
        else emptySet()
        val checkExistingCovers = !isSilentCheck || LocalLibraryIndex.RefreshReason.AUDIO_CHANGED !in reasons ||
            LocalLibraryIndex.RefreshReason.IMAGE_CHANGED in reasons ||
            LocalLibraryIndex.RefreshReason.SETTINGS_OR_PERMISSION in reasons
        val dirCovers = ConcurrentHashMap<String, List<LocalArtwork.SidecarCover>>(discovery.directoryCovers)
        fun sidecarsFor(item: LocalMediaRepository.DiscoveredAudioFile): List<LocalArtwork.SidecarCover> {
            if (!item.isMediaStore) return item.sidecarCovers
            val path = item.path?.let { File(it).parentFile?.path } ?: return emptyList()
            return dirCovers.computeIfAbsent(path) { LocalArtwork.scanDirectoryCovers(File(it)) }
        }

        if (isSilentCheck && sameSource &&
            currentCueSignature == previous?.cueSignature &&
            total == oldEntries.size + previouslyRejected.size &&
            discovery.files.all { item ->
                ensureGeneration()
                val prior = priorByUri[item.uri]
                if (prior == null) previouslyRejected[item.uri] == item.revision
                else prior.lastModifiedMs == item.lastModifiedMs &&
                    prior.tagSchemaVersion == TAG_SCHEMA_VERSION &&
                    prior.artworkRevisionVersion == LocalArtwork.REVISION_VERSION &&
                    (item.isMediaStore || prior.sizeBytes == item.sizeBytes) &&
                    (!checkExistingCovers || prior.coverSignature == sidecarsFor(item).joinToString(",") { it.signature })
            }
        ) {
            val unchanged = checkNotNull(previous).copy(mediaStoreSignature = discovery.mediaStoreSignature)
            if (unchanged != previous || LocalLibraryIndex.hasPendingSave()) {
                LocalLibraryIndex.persistIndex(context, unchanged) { !isCancelledNow() }
            }
            LocalLibraryIndex.markScanCompletedNow()
            LocalLibraryIndex.updateScanProgress(gen, LocalLibraryIndex.ScanProgress(revokedFolders = discovery.revokedSafFolders))
            LocalLibraryIndex.warmArtwork(context, LocalLibraryIndex.filterIgnored(unchanged.publishedSongs()), gen)
            return
        }

        var showIndexProgress = !isSilentCheck

        if (showIndexProgress) {
            LocalLibraryIndex.updateScanProgress(
                gen,
                LocalLibraryIndex.ScanProgress(
                    phase = LocalLibraryIndex.ScanPhase.INDEXING,
                    total = total,
                    discovered = total,
                    revokedFolders = discovery.revokedSafFolders,
                ),
            )
        }

        val firstLibraryScan = LocalLibraryIndex.songs.value.isEmpty()
        val videoIdByUri = Downloads.videoIdByUri()
        val filterNonMusic = AppSettings.filterNonMusicAudio.value
        val minDurationMs = if (filterNonMusic) AppSettings.localMusicMinDurationSec.value * 1_000L else 0L
        val nowSec = System.currentTimeMillis() / 1_000L

        val processedCounter = AtomicInteger(0)
        val newlyParsedCounter = AtomicInteger(0)
        val resultsLock = Any()
        val orderedResults = arrayOfNulls<LocalIndexCachedEntry>(total)
        val priorEntryAt = Array(total) { priorByUri[discovery.files[it].uri] }
        val scanScope = CoroutineScope(currentCoroutineContext())
        val checkpointWriting = AtomicBoolean(false)
        var checkpointJob: Job? = null
        var lastEmitTime = android.os.SystemClock.elapsedRealtime()
        var lastEmitCount = 0
        var lastBrowseUpdateTime = lastEmitTime
        var lastBrowseUpdateCount = 0
        var lastCheckpointNew = 0
        var emittedFirstBatch = false

        fun snapshotSongsLocked(): List<Song> {
            val out = ArrayList<Song>(total)
            for (i in 0 until total) {
                val song = (orderedResults[i] ?: priorEntryAt[i])?.song
                if (song != null) out.add(song)
            }
            return out
        }

        fun snapshotEntriesLocked(): List<LocalIndexCachedEntry> {
            val out = ArrayList<LocalIndexCachedEntry>(total)
            for (i in 0 until total) {
                val entry = orderedResults[i] ?: priorEntryAt[i]
                if (entry != null) out.add(entry)
            }
            return out
        }

        fun emitProgressLocked(processed: Int) {
            if (isCancelledNow() || !showIndexProgress) return
            val now = android.os.SystemClock.elapsedRealtime()
            val first = lastEmitCount == 0 &&
                (processed >= FIRST_EMIT_COUNT || now - lastEmitTime >= FIRST_EMIT_MS)
            if (first || processed - lastEmitCount >= PROGRESS_BATCH_SIZE || now - lastEmitTime >= EMIT_INTERVAL_MS) {
                lastEmitTime = now
                lastEmitCount = processed
                LocalLibraryIndex.updateScanProgress(
                    gen,
                    LocalLibraryIndex.ScanProgress(
                        phase = LocalLibraryIndex.ScanPhase.INDEXING,
                        processed = processed,
                        total = total,
                        discovered = total,
                        revokedFolders = discovery.revokedSafFolders,
                    ),
                )
            }
            if (firstLibraryScan && (
                    (!emittedFirstBatch && processed >= FIRST_SCAN_INITIAL_COUNT) ||
                        processed - lastBrowseUpdateCount >= FIRST_SCAN_BATCH_SIZE ||
                        now - lastBrowseUpdateTime >= FIRST_SCAN_UPDATE_MS
                    )
            ) {
                if (isCancelledNow()) return
                val songs = LocalLibraryIndex.filterIgnored(snapshotSongsLocked())
                emittedFirstBatch = true
                lastBrowseUpdateTime = now
                lastBrowseUpdateCount = processed
                if (songs.isNotEmpty()) LocalLibraryIndex.publishSongs(gen, songs)
            }
        }

        var lastCheckpointTime = android.os.SystemClock.elapsedRealtime()
        fun maybeCheckpointLocked(newlyParsed: Int) {
            if (isCancelledNow()) return
            val now = android.os.SystemClock.elapsedRealtime()
            if (newlyParsed - lastCheckpointNew < CHECKPOINT_EVERY_NEW ||
                now - lastCheckpointTime < CHECKPOINT_INTERVAL_MS
            ) return
            if (!checkpointWriting.compareAndSet(false, true)) return
            lastCheckpointNew = newlyParsed
            lastCheckpointTime = now
            val partialEntries = snapshotEntriesLocked()
            if (partialEntries.isEmpty()) {
                checkpointWriting.set(false)
                return
            }
            checkpointJob = scanScope.launch {
                try {
                    LocalLibraryIndex.writeDiskSnapshot(
                        context = context,
                        saved = LocalIndexSavedV2(key, null, partialEntries, rejected.toMap()),
                        canCommit = { !isCancelledNow() },
                    )
                } finally {
                    checkpointWriting.set(false)
                }
            }
        }

        try {
            val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
            val nextIndex = AtomicInteger(0)
            coroutineScope {
                List(workerCount) {
                    async(indexWorkers) {
                        while (true) {
                            ensureGeneration()
                            coroutineContext.ensureActive()
                            val idx = nextIndex.getAndIncrement()
                            if (idx >= total) break
                            val item = discovery.files[idx]
                            val prior = priorByUri[item.uri]
                            val sizeBytes = if (item.sizeBytes >= 0L) {
                                item.sizeBytes
                            } else {
                                item.path?.let { path ->
                                    runCatching { File(path).length() }.getOrDefault(0L).takeIf { it > 0L }
                                } ?: prior?.sizeBytes ?: 0L
                            }
                            val revisionUnchanged = prior != null &&
                                prior.lastModifiedMs == item.lastModifiedMs &&
                                prior.sizeBytes == sizeBytes
                            val reuseCover = !checkExistingCovers && revisionUnchanged &&
                                prior?.artworkRevisionVersion == LocalArtwork.REVISION_VERSION
                            val sidecars = if (reuseCover) emptyList() else sidecarsFor(item)
                            val coverSig = if (reuseCover) checkNotNull(prior).coverSignature
                            else sidecars.joinToString(",") { it.signature }
                            var confidentlyRejected = false

                            val entry: LocalIndexCachedEntry? = if (prior == null && !forceFull &&
                                previouslyRejected[item.uri] == item.revision
                            ) {
                                confidentlyRejected = true
                                null
                            } else if (
                                !forceFull &&
                                prior != null &&
                                revisionUnchanged &&
                                prior.tagSchemaVersion == TAG_SCHEMA_VERSION
                            ) {
                                if (prior.coverSignature == coverSig &&
                                    prior.artworkRevisionVersion == LocalArtwork.REVISION_VERSION
                                ) {
                                    prior
                                } else {
                                    LocalIndexCachedEntry(
                                        song = LocalArtwork.decorateOne(
                                            song = checkNotNull(prior).song,
                                            sidecars = sidecars,
                                            mediaRevision = LocalArtwork.FileRevisionToken(item.lastModifiedMs, sizeBytes),
                                        ),
                                        lastModifiedMs = item.lastModifiedMs,
                                        sizeBytes = sizeBytes,
                                        coverSignature = coverSig,
                                        artworkRevisionVersion = LocalArtwork.REVISION_VERSION,
                                        tagSchemaVersion = TAG_SCHEMA_VERSION,
                                    )
                                }
                            } else {
                                val parsed = if (item.isMediaStore && item.mediaStoreSong != null) {
                                    val enriched = LocalMediaRepository.enrichMediaStoreSpecs(item.mediaStoreSong, sizeBytes, context)
                                    LocalArtwork.decorateOne(
                                        song = enriched,
                                        sidecars = sidecars,
                                        mediaRevision = LocalArtwork.FileRevisionToken(item.lastModifiedMs, sizeBytes),
                                    )
                                } else {
                                    newlyParsedCounter.incrementAndGet()
                                    LocalMediaRepository.indexDiscoveredFile(
                                        context = context,
                                        item = item.copy(sizeBytes = sizeBytes),
                                        videoIdByUri = videoIdByUri,
                                        filterNonMusic = filterNonMusic,
                                        minDurationMs = minDurationMs,
                                        onRejected = { confidentlyRejected = true },
                                    )
                                }
                                parsed?.let { song ->
                                    val preservedAdded = when {
                                        prior?.song?.localDateAddedSeconds?.let { it > 0L } == true ->
                                            prior.song.localDateAddedSeconds
                                        item.isMediaStore -> song.localDateAddedSeconds?.takeIf { it > 0L } ?: nowSec
                                        else -> nowSec
                                    }
                                    LocalIndexCachedEntry(
                                        song = song.copy(localDateAddedSeconds = preservedAdded),
                                        lastModifiedMs = item.lastModifiedMs,
                                        sizeBytes = sizeBytes,
                                        coverSignature = coverSig,
                                        artworkRevisionVersion = LocalArtwork.REVISION_VERSION,
                                        tagSchemaVersion = TAG_SCHEMA_VERSION,
                                    )
                                }
                            }

                            ensureGeneration()
                            val newCount = newlyParsedCounter.get()
                            synchronized(resultsLock) {
                                if (entry != null) {
                                    orderedResults[idx] = entry
                                    if (item.uri in newUris) showIndexProgress = true
                                } else if (confidentlyRejected) {
                                    rejected[item.uri] = item.revision
                                } else if (prior != null) {
                                    orderedResults[idx] = prior
                                }
                                emitProgressLocked(processedCounter.incrementAndGet())
                                maybeCheckpointLocked(newCount)
                            }
                        }
                    }
                }.awaitAll()
            }
        } catch (cancelled: CancellationException) {
            val cancelGeneration = gen + 1
            fun canKeepPartial(): Boolean = LocalLibraryIndex.canKeepCancelledPartial(cancelGeneration, key)
            withContext(NonCancellable) {
                checkpointJob?.join()
                if (canKeepPartial()) {
                    val partial = synchronized(resultsLock) { snapshotEntriesLocked() }
                    if (partial.isNotEmpty()) {
                        LocalLibraryIndex.persistIndex(
                            context,
                            LocalIndexSavedV2(key, null, partial, rejected.toMap()),
                            ::canKeepPartial,
                        )
                        if (canKeepPartial()) {
                            LocalLibraryIndex.publishSongs(
                                cancelGeneration,
                                LocalLibraryIndex.filterIgnored(partial.map { it.song }),
                            )
                        }
                    }
                }
            }
            throw cancelled
        }

        ensureGeneration()
        if (LocalLibraryIndex.sourceKey() != key) {
            LocalLibraryIndex.updateScanProgress(gen, LocalLibraryIndex.ScanProgress())
            return
        }

        val finalEntries = orderedResults.filterNotNull()
        val rawSongs = finalEntries.map { it.song }
        val cueExpansion = if (discovery.cueFiles.isNotEmpty() && rawSongs.isNotEmpty()) {
            PlaylistFileParser.planCueExpansionsForLibrary(context, discovery.cueFiles, rawSongs)
        } else {
            null
        }
        val expandedRaw = cueExpansion?.applyTo(rawSongs) ?: rawSongs
        val finalSongs = LocalLibraryIndex.filterIgnored(expandedRaw)
        val saved = LocalIndexSavedV2(
            source = key,
            mediaStoreSignature = discovery.mediaStoreSignature,
            entries = finalEntries,
            rejectedFiles = rejected.toMap(),
            cueSignature = currentCueSignature,
            cueExpansion = cueExpansion,
        )
        checkpointJob?.join()
        ensureGeneration()
        if (saved != previous || LocalLibraryIndex.hasPendingSave() || checkpointJob != null) {
            LocalLibraryIndex.publishSongs(gen, finalSongs)
            if (showIndexProgress) {
                LocalLibraryIndex.updateScanProgress(
                    gen,
                    LocalLibraryIndex.ScanProgress(
                        phase = LocalLibraryIndex.ScanPhase.BUILDING_INDEX,
                        processed = total,
                        total = total,
                        discovered = total,
                        revokedFolders = discovery.revokedSafFolders,
                    ),
                )
            }
            LocalLibraryIndex.persistIndex(context, saved) { !isCancelledNow() && LocalLibraryIndex.sourceKey() == key }
        }
        LocalLibraryIndex.markScanCompletedNow()
        LocalLibraryIndex.updateScanProgress(gen, LocalLibraryIndex.ScanProgress(revokedFolders = discovery.revokedSafFolders))
        if (!isSilentCheck) {
            val newKeysSet = finalSongs.mapTo(HashSet(finalSongs.size)) { LocalLibraryIndex.songStableKey(it) }
            val added = newKeysSet.count { it !in previousKeys }
            val removed = previousKeys.count { it !in newKeysSet }
            LocalLibraryIndex.emitScanCompletion(
                LocalLibraryIndex.ScanCompletion(total = finalSongs.size, added = added, removed = removed),
            )
        }
        LocalLibraryIndex.warmArtwork(context, finalSongs, gen)
        if (discovery.playlistFiles.isNotEmpty() && rawSongs.isNotEmpty()) {
            try {
                PlaylistFileParser.autoImportDiscovered(context, discovery.playlistFiles, LocalLibraryIndex.filterIgnored(rawSongs))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
            }
        }
    }
}
