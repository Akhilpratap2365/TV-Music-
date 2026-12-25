package com.music.bitchord.data

import android.content.Context
import android.net.Uri
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.LocalMusicScanMode
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Public facade and state owner for the Local Music library index.
 * Delegates disk JSON streaming to [LocalLibraryStore], storage/MediaStore
 * observers to [LocalLibraryWatcher], and scan/enrichment work to
 * [LocalLibraryScanner].
 */
internal object LocalLibraryIndex {

    enum class RefreshReason { AUDIO_CHANGED, IMAGE_CHANGED, SETTINGS_OR_PERMISSION }

    data class MediaChange(val reason: RefreshReason, val uri: Uri?)

    enum class ScanPhase { IDLE, DISCOVERING, INDEXING, BUILDING_INDEX, UNAVAILABLE }

    data class ScanProgress(
        val phase: ScanPhase = ScanPhase.IDLE,
        val processed: Int = 0,
        val total: Int = 0,
        val discovered: Int = 0,
        val revokedFolders: List<String> = emptyList(),
    ) {
        val isActive: Boolean get() = phase == ScanPhase.DISCOVERING || phase == ScanPhase.INDEXING ||
            phase == ScanPhase.BUILDING_INDEX
    }

    data class ScanCompletion(val total: Int, val added: Int, val removed: Int)

    private const val AUTO_REFRESH_COOLDOWN_MS = 15_000L
    private const val MEDIA_CHANGE_DEBOUNCE_MS = 2_000L
    private const val MUTATION_PERSIST_DEBOUNCE_MS = 250L
    private const val LARGE_LIBRARY_RAM_THRESHOLD = 5_000

    /** Application-scoped coroutine scope so scans survive navigating out of Local Music. */
    private val indexScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val lock = Mutex()
    private val jobsLock = Any()
    private val artworkLock = Any()

    @Volatile private var cachedStrong: LocalIndexSavedV2? = null
    @Volatile private var cachedSoft: java.lang.ref.SoftReference<LocalIndexSavedV2>? = null
    private var cached: LocalIndexSavedV2?
        get() = cachedStrong ?: cachedSoft?.get()
        set(value) {
            if (value == null) {
                cachedStrong = null
                cachedSoft = null
            } else if (value.entries.size >= LARGE_LIBRARY_RAM_THRESHOLD) {
                // Large (5k+) libraries use SoftReference so GC reclaims the duplicate
                // index before OutOfMemoryError without re-parsing JSON while RAM is free.
                cachedStrong = null
                cachedSoft = java.lang.ref.SoftReference(value)
            } else {
                cachedStrong = value
                cachedSoft = null
            }
        }
    @Volatile private var pendingSave: LocalIndexSavedV2? = null
    private var saveRetry: Job? = null
    private var debouncedPersistJob: Job? = null
    private var automaticRefresh: Job? = null
    private val pendingReasons = mutableMapOf<RefreshReason, Uri?>()
    @Volatile private var activeJob: Job? = null
    private val activeJobs = ConcurrentHashMap.newKeySet<Job>()
    private val scanGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var cancelledSourceKey: String? = null
    private var prewarmJob: Job? = null
    private var artworkKeys: List<String> = emptyList()
    private var completedArtworkKeys: Set<String> = emptySet()
    @Volatile private var lastCompletedScanMs: Long = 0L

    private val mutableProgress = MutableStateFlow(ScanProgress())
    val progress: StateFlow<ScanProgress> = mutableProgress.asStateFlow()

    private val mutableScanCompletions = MutableSharedFlow<ScanCompletion>(extraBufferCapacity = 4)
    /** Emits once per manual (non-silent) scan completion so the UI can show a brief status notice. */
    val scanCompletions: SharedFlow<ScanCompletion> = mutableScanCompletions.asSharedFlow()

    private val mutableArtworkProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    /** Non-null (`done to total`) while background thumbnail pre-caching is active. */
    val artworkProgress: StateFlow<Pair<Int, Int>?> = mutableArtworkProgress.asStateFlow()

    private val mutableSongs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = mutableSongs.asStateFlow()

    private val mutableClearing = MutableStateFlow(false)
    /** True while [clearLibrary] is resetting state, so UI can ignore repeat taps. */
    val clearing: StateFlow<Boolean> = mutableClearing.asStateFlow()

    init {
        // Single StateFlow collector (natively conflated) keeps ReplayGainStore synced across scans,
        // tag edits, ignores, removals, and clear() without holding index locks.
        indexScope.launch(Dispatchers.Default) {
            songs.collect { snapshot ->
                com.music.bitchord.playback.audio.ReplayGainStore.syncFromLibrary(snapshot)
            }
        }
    }

    internal fun sourceKey(): String = buildString {
        append(AppSettings.localMusicScanMode.value.name)
        append('|')
        append(AppSettings.filterNonMusicAudio.value)
        append('|')
        append(AppSettings.localMusicMinDurationSec.value)
        append('|')
        append(AppSettings.localLegacyScanMode.value.name)
        append('|')
        append(AppSettings.localMusicRespectNomedia.value)
        append('|')
        AppSettings.localMusicFolders.value.forEach { f ->
            append(f.isTreeUri).append(':').append(f.id).append(':').append(f.includeSubfolders).append(';')
        }
        append('|')
        AppSettings.localMusicExcludedFolders.value.forEach { f ->
            append(f.isTreeUri).append(':').append(f.id).append(':').append(f.includeSubfolders).append(';')
        }
    }

    internal fun songStableKey(song: Song): String =
        if (song.clipStartMs != null) song.videoId else (song.localUri ?: song.videoId)

    internal fun applyTagOverrides(
        songs: List<Song>,
        overrides: Map<String, com.music.bitchord.data.settings.LocalTagOverride> = AppSettings.localMusicTagOverrides.value,
    ): List<Song> {
        if (overrides.isEmpty()) return songs
        return songs.map { song ->
            val key = songStableKey(song)
            val ov = overrides[key] ?: overrides[song.videoId] ?: return@map song
            val customUrl = ov.customArtworkPath
                ?.takeIf { it.isNotBlank() && File(it).isFile }
                ?.let { "file://$it" }
            val nextThumb = customUrl ?: song.thumbnailUrl
            val nextAlbumArt = when {
                customUrl != null -> customUrl
                ov.preferEmbeddedCover && song.localAlbumArtwork != null ->
                    LocalArtwork.promoteEmbeddedCover(song.localAlbumArtwork!!)
                else -> song.localAlbumArtwork
            }
            val cleared = ov.clearedFields
            song.copy(
                title = ov.title?.takeIf { it.isNotBlank() } ?: song.title,
                artist = ov.artist?.takeIf { it.isNotBlank() } ?: song.artist,
                albumName = if (com.music.bitchord.data.settings.LocalTagOverride.FIELD_ALBUM in cleared) null else (ov.albumName ?: song.albumName),
                localAlbumArtist = if (com.music.bitchord.data.settings.LocalTagOverride.FIELD_ALBUM_ARTIST in cleared) null else (ov.albumArtist ?: song.localAlbumArtist),
                trackNumber = if (com.music.bitchord.data.settings.LocalTagOverride.FIELD_TRACK_NUMBER in cleared) null else (ov.trackNumber ?: song.trackNumber),
                localDiscNumber = if (com.music.bitchord.data.settings.LocalTagOverride.FIELD_DISC_NUMBER in cleared) null else (ov.discNumber ?: song.localDiscNumber),
                localGenre = if (com.music.bitchord.data.settings.LocalTagOverride.FIELD_GENRE in cleared) null else (ov.genre ?: song.localGenre),
                localYear = if (com.music.bitchord.data.settings.LocalTagOverride.FIELD_YEAR in cleared) null else (ov.year ?: song.localYear),
                thumbnailUrl = nextThumb,
                localAlbumArtwork = nextAlbumArt,
            )
        }
    }

    internal fun filterIgnored(
        songs: List<Song>,
        ignored: Set<String> = AppSettings.localMusicIgnoredUris.value,
    ): List<Song> {
        val visible = if (ignored.isEmpty()) songs else songs.filter { song ->
            val uri = song.localUri
            (uri == null || uri !in ignored) && song.videoId !in ignored
        }
        return applyTagOverrides(visible)
    }

    /** Updates a single edited song immediately in memory and disk index without rescanning. */
    suspend fun updateSongInPlace(
        context: Context,
        updated: Song,
        newLastModifiedMs: Long? = null,
        newSizeBytes: Long? = null,
    ) {
        val key = songStableKey(updated)
        val modMap = if (newLastModifiedMs != null) mapOf(key to newLastModifiedMs) else emptyMap()
        val sizeMap = if (newSizeBytes != null && newSizeBytes > 0L) mapOf(key to newSizeBytes) else emptyMap()
        updateSongsInPlace(context, listOf(updated), modMap, sizeMap)
    }

    /** Updates one or more edited songs in a single memory update and disk index write. */
    suspend fun updateSongsInPlace(
        context: Context,
        updatedSongs: List<Song>,
        modifiedMsByKey: Map<String, Long> = emptyMap(),
        sizeBytesByKey: Map<String, Long> = emptyMap(),
    ) = withContext(Dispatchers.IO) {
        if (updatedSongs.isEmpty()) return@withContext
        val appContext = context.applicationContext
        val byVideoId = HashMap<String, Song>(updatedSongs.size)
        val byStableKey = HashMap<String, Song>(updatedSongs.size)
        for (song in updatedSongs) {
            byVideoId[song.videoId] = song
            if (song.clipStartMs == null) {
                byStableKey[songStableKey(song)] = song
            }
        }
        fun findReplacement(s: Song): Song? =
            byVideoId[s.videoId] ?: if (s.clipStartMs == null) byStableKey[songStableKey(s)] else null

        lock.withLock {
            if (mutableClearing.value) return@withLock
            var changed = false
            mutableSongs.value = mutableSongs.value.map { s ->
                val repl = findReplacement(s)
                if (repl != null) {
                    if (repl != s) changed = true
                    repl
                } else {
                    s
                }
            }
            if (changed) LocalGroups.clearCaches()
            val saved = readCachedIndex(appContext) ?: return@withLock
            val nextEntries = saved.entries.map { entry ->
                val repl = findReplacement(entry.song)
                if (repl != null && repl.clipStartMs == null) {
                    val key = songStableKey(repl)
                    entry.copy(
                        song = repl,
                        lastModifiedMs = modifiedMsByKey[key] ?: entry.lastModifiedMs,
                        sizeBytes = sizeBytesByKey[key] ?: entry.sizeBytes,
                    )
                } else {
                    entry
                }
            }
            val nextExpansion = saved.cueExpansion?.let { plan ->
                plan.copy(
                    replacementsByAnchor = plan.replacementsByAnchor.mapValues { (_, list) ->
                        list.map { s -> findReplacement(s) ?: s }
                    },
                )
            }
            val nextSaved = saved.copy(entries = nextEntries, cueExpansion = nextExpansion)
            schedulePersistIndex(appContext, nextSaved)
        }
    }

    /** Removes permanently deleted songs from memory, disk index, ignore list, and tag overrides. */
    suspend fun removeSongs(context: Context, deletedSongs: Collection<Song>) = withContext(Dispatchers.IO) {
        if (deletedSongs.isEmpty()) return@withContext
        val appContext = context.applicationContext
        val keys = deletedSongs.flatMap { listOfNotNull(it.localUri, it.videoId) }.toSet()
        AppSettings.removeLocalTagOverrides(keys)
        keys.forEach { AppSettings.removeIgnoredLocalSongUri(it) }
        lock.withLock {
            if (mutableClearing.value) return@withLock
            val before = mutableSongs.value
            val after = before.filterNot { s ->
                (s.localUri != null && s.localUri in keys) || s.videoId in keys
            }
            mutableSongs.value = after
            if (after.size != before.size) LocalGroups.clearCaches()
            val saved = readCachedIndex(appContext) ?: return@withLock
            val nextEntries = saved.entries.filterNot { entry ->
                (entry.song.localUri != null && entry.song.localUri in keys) || entry.song.videoId in keys
            }
            val nextExpansion = saved.cueExpansion?.let { plan ->
                val filteredMap = plan.replacementsByAnchor.mapValues { (_, list) ->
                    list.filterNot { s -> (s.localUri != null && s.localUri in keys) || s.videoId in keys }
                }.filterValues { it.isNotEmpty() }
                if (filteredMap.isEmpty()) null else plan.copy(
                    consumedContainerKeys = plan.consumedContainerKeys - keys,
                    replacementsByAnchor = filteredMap,
                )
            }
            schedulePersistIndex(appContext, saved.copy(entries = nextEntries, cueExpansion = nextExpansion))
        }
    }

    /**
     * Removes any indexed tracks matching [uris] (used when a download is deleted from Downloads)
     * and returns removed artwork URLs so callers can invalidate cover caches.
     */
    suspend fun removeSongsByUris(context: Context, uris: Set<String>): List<String> = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext emptyList()
        val appContext = context.applicationContext
        val removedCovers = LinkedHashSet<String>()
        val removedSettingsKeys = LinkedHashSet<String>(uris)
        lock.withLock {
            if (mutableClearing.value) return@withLock
            val before = mutableSongs.value
            val after = ArrayList<Song>(before.size)
            for (s in before) {
                val hit = (s.localUri != null && s.localUri in uris) ||
                    (s.localPath != null && s.localPath in uris) ||
                    s.videoId in uris
                if (hit) {
                    s.thumbnailUrl?.takeIf(String::isNotBlank)?.let(removedCovers::add)
                    s.localUri?.takeIf(String::isNotBlank)?.let(removedSettingsKeys::add)
                    s.videoId.takeIf(String::isNotBlank)?.let(removedSettingsKeys::add)
                } else {
                    after.add(s)
                }
            }
            if (after.size != before.size) {
                mutableSongs.value = after
                LocalGroups.clearCaches()
            }
            val saved = readCachedIndex(appContext) ?: return@withLock
            val nextEntries = ArrayList<LocalIndexCachedEntry>(saved.entries.size)
            for (entry in saved.entries) {
                val s = entry.song
                val hit = (s.localUri != null && s.localUri in uris) ||
                    (s.localPath != null && s.localPath in uris) ||
                    s.videoId in uris
                if (hit) {
                    s.thumbnailUrl?.takeIf(String::isNotBlank)?.let(removedCovers::add)
                    s.localUri?.takeIf(String::isNotBlank)?.let(removedSettingsKeys::add)
                    s.videoId.takeIf(String::isNotBlank)?.let(removedSettingsKeys::add)
                } else {
                    nextEntries.add(entry)
                }
            }
            if (nextEntries.size == saved.entries.size) return@withLock
            val nextExpansion = saved.cueExpansion?.let { plan ->
                val filteredMap = plan.replacementsByAnchor.mapValues { (_, list) ->
                    list.filterNot { s ->
                        (s.localUri != null && s.localUri in uris) ||
                            (s.localPath != null && s.localPath in uris) ||
                            s.videoId in uris
                    }
                }.filterValues { it.isNotEmpty() }
                if (filteredMap.isEmpty()) null else plan.copy(
                    consumedContainerKeys = plan.consumedContainerKeys - uris,
                    replacementsByAnchor = filteredMap,
                )
            }
            schedulePersistIndex(appContext, saved.copy(entries = nextEntries, cueExpansion = nextExpansion))
        }
        AppSettings.removeLocalTagOverrides(removedSettingsKeys)
        removedSettingsKeys.forEach { AppSettings.removeIgnoredLocalSongUri(it) }
        removedCovers.toList()
    }

    /** Hides [songs] from Local Music without deleting audio files; survives rescans. */
    fun hideSongs(songs: Collection<Song>) {
        val uris = songs.mapNotNull { songStableKey(it).takeIf { id -> id.isNotBlank() } }
        if (uris.isEmpty()) return
        AppSettings.addIgnoredLocalSongUris(uris)
        val before = mutableSongs.value
        val after = filterIgnored(before)
        mutableSongs.value = after
        if (after.size != before.size) LocalGroups.clearCaches()
    }

    /** Restores all hidden Local Music tracks immediately from the cached index. */
    suspend fun restoreHiddenSongs(context: Context) = withContext(Dispatchers.IO) {
        AppSettings.clearIgnoredLocalSongUris()
        val saved = readCachedIndex(context.applicationContext)
        if (saved != null && saved.entries.isNotEmpty()) {
            mutableSongs.value = filterIgnored(saved.publishedSongs())
        }
    }

    /** Returns raw unsplit physical library songs for playlist/CUE matching so paths never bind to clips. */
    internal suspend fun rawPhysicalSongs(context: Context): List<Song> = withContext(Dispatchers.IO) {
        val saved = readCachedIndex(context.applicationContext)
        if (saved != null && saved.entries.isNotEmpty()) {
            filterIgnored(saved.entries.map { it.song })
        } else {
            mutableSongs.value.filter { it.clipStartMs == null }
        }
    }

    /**
     * Non-blocking cache read safe for all callers (including Android Auto /
     * `PlaybackService` and Search -> Library). Returns empty immediately when
     * Local Music has not been configured yet -- never triggers an unsolicited scan.
     */
    suspend fun get(context: Context): List<Song> {
        if (mutableClearing.value || AppSettings.localMusicScanMode.value == LocalMusicScanMode.NOT_CONFIGURED) {
            return emptyList()
        }
        val live = mutableSongs.value
        if (live.isNotEmpty()) return live

        return withContext(Dispatchers.IO) {
            val secondCheck = mutableSongs.value
            if (secondCheck.isNotEmpty() || activeJob?.isActive == true || mutableClearing.value) {
                return@withContext secondCheck
            }
            val gen = scanGeneration.get()
            val saved = readCachedIndex(context)
            if (saved != null && saved.entries.isNotEmpty()) {
                val loaded = filterIgnored(saved.publishedSongs())
                synchronized(jobsLock) {
                    if (scanGeneration.get() == gen && !mutableClearing.value && mutableSongs.value.isEmpty()) {
                        mutableSongs.value = loaded
                    }
                    return@withContext mutableSongs.value
                }
            }
            emptyList()
        }
    }

    /** Coalesce media notifications and preserve requests that arrive during a scan. */
    fun refreshIfConfigured(
        context: Context,
        reason: RefreshReason = RefreshReason.SETTINGS_OR_PERMISSION,
        uri: Uri? = null,
    ) {
        if (AppSettings.localMusicScanMode.value == LocalMusicScanMode.NOT_CONFIGURED) return
        val appContext = context.applicationContext
        synchronized(jobsLock) {
            if (mutableClearing.value || cancelledSourceKey == sourceKey()) return
            if (reason !in pendingReasons) pendingReasons[reason] = uri
            else if (pendingReasons[reason] != uri) pendingReasons[reason] = null
            if (automaticRefresh?.isActive == true) return
            automaticRefresh = indexScope.launch {
                while (true) {
                    delay(MEDIA_CHANGE_DEBOUNCE_MS)
                    var cooldownWaitMs = 0L
                    val job = synchronized(jobsLock) {
                        val running = activeJob?.takeIf { it.isActive }
                        if (running != null) {
                            running
                        } else {
                            val reasons = pendingReasons.toMap()
                            if (mutableClearing.value || reasons.isEmpty()) {
                                pendingReasons.clear()
                                automaticRefresh = null
                                return@launch
                            }
                            val elapsed = System.currentTimeMillis() - lastCompletedScanMs
                            val canThrottle = reasons.keys.all {
                                it == RefreshReason.SETTINGS_OR_PERMISSION || it == RefreshReason.IMAGE_CHANGED
                            }
                            if (canThrottle && elapsed < AUTO_REFRESH_COOLDOWN_MS) {
                                cooldownWaitMs = (AUTO_REFRESH_COOLDOWN_MS - elapsed).coerceAtLeast(250L)
                                null
                            } else {
                                pendingReasons.clear()
                                startScan(appContext, silent = true, reasons = reasons)
                            }
                        }
                    }
                    if (cooldownWaitMs > 0L) {
                        delay(cooldownWaitMs)
                        continue
                    }
                    job?.join()
                    synchronized(jobsLock) {
                        if (pendingReasons.isEmpty()) {
                            automaticRefresh = null
                            return@launch
                        }
                    }
                }
            }
        }
    }

    /** Starts (or restarts if [forceFull]) a background scan in the app-scoped coroutine. */
    fun startScan(
        context: Context,
        forceFull: Boolean = false,
        silent: Boolean = false,
        restart: Boolean = false,
        reasons: Map<RefreshReason, Uri?> = emptyMap(),
    ): Job = synchronized(jobsLock) {
        if (mutableClearing.value) return@synchronized Job().apply { complete() }
        val appContext = context.applicationContext
        if (!silent || forceFull || restart) {
            cancelledSourceKey = null
        }
        if (forceFull || restart) {
            scanGeneration.incrementAndGet()
            activeJobs.forEach { it.cancel() }
            activeJobs.clear()
            activeJob?.cancel()
            activeJob = null
        } else {
            val current = activeJob
            if (current?.isActive == true) return@synchronized current
        }
        val gen = scanGeneration.incrementAndGet()
        val job = indexScope.launch(start = CoroutineStart.LAZY) {
            lock.withLock {
                if (scanGeneration.get() == gen) {
                    try {
                        LocalLibraryScanner.runScan(
                            context = appContext,
                            forceFull = forceFull,
                            silent = silent,
                            gen = gen,
                            reasons = reasons,
                        )
                    } finally {
                        if (progress.value.isActive) updateScanProgress(gen, ScanProgress())
                    }
                }
            }
        }
        activeJobs.add(job)
        activeJob = job
        job.invokeOnCompletion { cause ->
            activeJobs.remove(job)
            synchronized(jobsLock) {
                if (activeJob === job) activeJob = null
                if (cause is CancellationException && scanGeneration.get() == gen + 1 &&
                    cancelledSourceKey == sourceKey() && !mutableClearing.value &&
                    mutableSongs.value.isEmpty() && cached?.entries.isNullOrEmpty() && pendingSave?.entries.isNullOrEmpty()
                ) {
                    AppSettings.setLocalMusicScanMode(LocalMusicScanMode.NOT_CONFIGURED)
                }
            }
        }
        job.start()
        job
    }

    /** Suspends until a refresh completes; used by explicit pull/menu refresh callers. */
    suspend fun refresh(context: Context, forceFull: Boolean = false): List<Song> {
        if (AppSettings.localMusicScanMode.value == LocalMusicScanMode.NOT_CONFIGURED) {
            return emptyList()
        }
        startScan(context.applicationContext, forceFull = forceFull, silent = false).join()
        return mutableSongs.value
    }

    /** Cancels an active scan while keeping any tracks already checkpointed. */
    fun cancelScan() = synchronized(jobsLock) {
        scanGeneration.incrementAndGet()
        cancelledSourceKey = sourceKey()
        pendingReasons.clear()
        automaticRefresh?.cancel()
        automaticRefresh = null
        activeJobs.forEach { it.cancel() }
        activeJobs.clear()
        activeJob?.cancel()
        activeJob = null
        synchronized(artworkLock) {
            val oldJob = prewarmJob
            prewarmJob = null
            artworkKeys = emptyList()
            completedArtworkKeys = emptySet()
            oldJob?.cancel()
            mutableArtworkProgress.value = null
        }
        mutableProgress.value = ScanProgress(phase = ScanPhase.IDLE)
    }

    /**
     * Clears the Local Music index, thumbnail cache, persisted SAF URI grants,
     * and scan configuration, resetting back to the first-time opt-in screen.
     * Does NOT delete user audio files or interrupt active playback.
     */
    suspend fun clearLibrary(context: Context) {
        if (!mutableClearing.compareAndSet(false, true)) return
        try {
            withContext(Dispatchers.IO + NonCancellable) {
                val appContext = context.applicationContext
                val safUris = (AppSettings.localMusicFolders.value + AppSettings.localMusicExcludedFolders.value)
                    .filter { it.isTreeUri }
                    .map { it.id } + listOfNotNull(AppSettings.localMusicFolderUri.value.takeIf { it.isNotBlank() })
                cancelScan()
                AppSettings.resetLocalMusicConfig()
                mutableSongs.value = emptyList()
                lock.withLock {
                    debouncedPersistJob?.cancel()
                    debouncedPersistJob = null
                    saveRetry?.cancel()
                    saveRetry = null
                    pendingSave = null
                    cached = null
                    cancelledSourceKey = null
                    lastCompletedScanMs = 0L
                    LocalLibraryStore.deleteFiles(appContext)
                    LocalArtwork.clearThumbnailCache(appContext)
                    LocalStorageVolumes.releaseSafPermissions(appContext, safUris)
                }
            }
        } finally {
            mutableClearing.value = false
        }
    }

    fun changes(context: Context) = LocalLibraryWatcher.changes(context, songs)

    internal fun readCachedIndex(context: Context): LocalIndexSavedV2? {
        pendingSave?.let { return it }
        cached?.let { return it }
        val now = scanGeneration.get()
        val disk = LocalLibraryStore.readFromDisk(context, ::sourceKey) ?: return null
        return synchronized(jobsLock) {
            if (!mutableClearing.value && scanGeneration.get() == now && cached == null) cached = disk
            pendingSave ?: cached ?: disk
        }
    }

    internal fun writeDiskSnapshot(
        context: Context,
        saved: LocalIndexSavedV2,
        canCommit: () -> Boolean = { !mutableClearing.value },
    ): Boolean = LocalLibraryStore.writeToDisk(
        context = context,
        saved = saved,
        canCommit = canCommit,
        commitUnderLock = { commit ->
            synchronized(jobsLock) {
                if (!canCommit()) {
                    false
                } else {
                    commit()
                    cached = saved
                    true
                }
            }
        },
    )

    private fun schedulePersistIndex(context: Context, saved: LocalIndexSavedV2) {
        if (mutableClearing.value) return
        val appContext = context.applicationContext
        synchronized(jobsLock) {
            cached = saved
        }
        pendingSave = saved
        saveRetry?.cancel()
        debouncedPersistJob?.cancel()
        debouncedPersistJob = indexScope.launch {
            delay(MUTATION_PERSIST_DEBOUNCE_MS)
            lock.withLock {
                if (pendingSave !== saved || mutableClearing.value) return@withLock
                debouncedPersistJob = null
                persistIndexInternal(appContext, saved, cancelDebounced = false) { !mutableClearing.value }
            }
        }
    }

    /** Immediately flushes any debounced index mutation to disk (used in tests and background transitions). */
    internal suspend fun flushPendingPersist(context: Context) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        lock.withLock {
            debouncedPersistJob?.cancel()
            debouncedPersistJob = null
            val pending = pendingSave ?: return@withLock
            if (!mutableClearing.value) {
                persistIndexInternal(appContext, pending, cancelDebounced = false) { !mutableClearing.value }
            }
        }
    }

    /** Non-blocking flush trigger for `Application.onTrimMemory` when the app is backgrounded. */
    internal fun flushPendingPersistAsync(context: Context) {
        if (pendingSave == null) return
        val appContext = context.applicationContext
        indexScope.launch { flushPendingPersist(appContext) }
    }

    /** Called while holding [lock]. Keep the prepared view and retry the write without rescanning. */
    internal fun persistIndex(
        context: Context,
        saved: LocalIndexSavedV2,
        canCommit: () -> Boolean = { !mutableClearing.value },
    ) {
        persistIndexInternal(context, saved, cancelDebounced = true, canCommit = canCommit)
    }

    private fun persistIndexInternal(
        context: Context,
        saved: LocalIndexSavedV2,
        cancelDebounced: Boolean,
        canCommit: () -> Boolean,
    ) {
        if (!canCommit()) return
        if (cancelDebounced) {
            debouncedPersistJob?.cancel()
            debouncedPersistJob = null
        }
        saveRetry?.cancel()
        pendingSave = saved
        if (writeDiskSnapshot(context, saved, canCommit = canCommit)) {
            pendingSave = null
            return
        }
        saveRetry = indexScope.launch {
            for (waitMs in listOf(1_000L, 5_000L, 20_000L)) {
                delay(waitMs)
                val stop = lock.withLock {
                    if (pendingSave !== saved || mutableClearing.value || sourceKey() != saved.source) return@withLock true
                    val written = writeDiskSnapshot(context, saved, canCommit = {
                        pendingSave === saved && !mutableClearing.value && sourceKey() == saved.source
                    })
                    if (written) pendingSave = null
                    written
                }
                if (stop) break
            }
        }
    }

    /** Drops the in-memory disk-index mirror when no write is pending; reloaded lazily on next scan. */
    internal fun trimMemory() {
        synchronized(jobsLock) {
            if (pendingSave == null && activeJob?.isActive != true) {
                cached = null
            }
        }
    }

    internal fun warmArtwork(context: Context, songs: List<Song>, gen: Long) {
        val keys = LocalArtwork.warmKeys(songs)
        if (keys.isEmpty()) return
        synchronized(artworkLock) {
            if (scanGeneration.get() != gen || mutableClearing.value) return
            if (keys.all { it in completedArtworkKeys }) return
            if (keys == artworkKeys && prewarmJob?.isActive == true) return
            val oldJob = prewarmJob
            val newJob = indexScope.launch(start = CoroutineStart.LAZY) {
                val owner = currentCoroutineContext()[Job]
                try {
                    val finished = LocalArtwork.prewarmThumbnails(context, keys) { done, totalArt ->
                        synchronized(artworkLock) {
                            if (prewarmJob === owner) {
                                mutableArtworkProgress.value = if (done < totalArt) done to totalArt else null
                            }
                        }
                    }
                    if (finished) {
                        synchronized(artworkLock) {
                            if (prewarmJob === owner) {
                                completedArtworkKeys = keys.toSet()
                            }
                        }
                    }
                } finally {
                    synchronized(artworkLock) {
                        if (prewarmJob === owner) {
                            prewarmJob = null
                            mutableArtworkProgress.value = null
                        }
                    }
                }
            }
            artworkKeys = keys
            prewarmJob = newJob
            oldJob?.cancel()
            mutableArtworkProgress.value = null
            newJob.start()
        }
    }

    internal fun isScanCancelled(gen: Long): Boolean = scanGeneration.get() != gen || mutableClearing.value

    internal fun canKeepCancelledPartial(cancelGeneration: Long, key: String): Boolean =
        !mutableClearing.value &&
            scanGeneration.get() == cancelGeneration &&
            cancelledSourceKey == key &&
            sourceKey() == key

    internal fun hasPendingSave(): Boolean = pendingSave != null

    internal fun markScanCompletedNow() {
        lastCompletedScanMs = System.currentTimeMillis()
    }

    internal fun emitScanCompletion(completion: ScanCompletion) {
        mutableScanCompletions.tryEmit(completion)
    }

    internal fun publishSongs(gen: Long, songs: List<Song>) = synchronized(jobsLock) {
        if (scanGeneration.get() == gen && !mutableClearing.value) {
            if (mutableSongs.value !== songs) LocalGroups.evictStaleListCaches(songs)
            mutableSongs.value = songs
        }
    }

    internal fun updateScanProgress(gen: Long, next: ScanProgress) = synchronized(jobsLock) {
        if (scanGeneration.get() == gen && !mutableClearing.value) mutableProgress.value = next
    }
}
