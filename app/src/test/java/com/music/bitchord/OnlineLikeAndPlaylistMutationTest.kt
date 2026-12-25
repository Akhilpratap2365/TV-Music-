package com.music.bitchord

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.OnlineLikeCoordinator
import com.music.bitchord.data.PlaylistMutationCoordinator
import com.music.bitchord.data.PlaylistSnapshotCache
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.SPOTIFY_PENDING_PREFIX
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.playlist.PlaylistInsertPosition
import com.music.bitchord.data.spotify.LocalPlaylistStore
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OnlineLikeAndPlaylistMutationTest {

    private lateinit var tempDir: File
    private lateinit var testContext: Context

    private fun sampleSong(id: String, setVideoId: String? = null) = Song(
        videoId = id,
        title = "Song $id",
        artist = "Artist $id",
        thumbnailUrl = "https://example.invalid/$id.jpg",
        setVideoId = setVideoId,
        playlistAddedOrdinal = 42L,
    )

    @Before
    fun setUp() {
        tempDir = File(System.getProperty("java.io.tmpdir"), "rechord-phase1-test-${System.nanoTime()}").apply {
            mkdirs()
        }
        testContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = tempDir
            override fun getCacheDir(): File = tempDir
        }
        LikeState.clear()
        OnlineLikeCoordinator.resetDefaultsForTest()
        PlaylistSnapshotCache.diskIoEnabled = false
        PlaylistSnapshotCache.activeListenerProvider = { "acct:prof" }
    }

    @After
    fun tearDown() {
        OnlineLikeCoordinator.resetDefaultsForTest()
        PlaylistSnapshotCache.diskIoEnabled = true
        PlaylistSnapshotCache.clearPendingMutations()
        PlaylistSnapshotCache.trimMemory()
        tempDir.deleteRecursively()
    }

    @Test
    fun rapidLikeUnlikeLike_executesSeriallyInOrderAndNeverFlipsBack() = runBlocking {
        val firstCallEntered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val calls = CopyOnWriteArrayList<LikeStatus>()
        val snapshotWrites = CopyOnWriteArrayList<LikeStatus>()
        val forgetCalls = AtomicInteger(0)

        OnlineLikeCoordinator.scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        OnlineLikeCoordinator.listenerProvider = { "acct:prof" }
        OnlineLikeCoordinator.rateApi = { _, status ->
            calls.add(status)
            if (calls.size == 1) {
                firstCallEntered.complete(Unit)
                gate.await()
            }
            Result.success(Unit)
        }
        OnlineLikeCoordinator.snapshotLikeWriter = { _, _, _, status, _ ->
            snapshotWrites.add(status)
        }
        OnlineLikeCoordinator.forgetFromLibraryApi = {
            forgetCalls.incrementAndGet()
            true
        }

        val song = sampleSong("vid1")
        OnlineLikeCoordinator.setLike(testContext, "vid1", LikeStatus.LIKE, LikeStatus.INDIFFERENT, song)
        firstCallEntered.await()
        // Rapid taps while first request is still in flight: Unlike -> Like.
        OnlineLikeCoordinator.setLike(testContext, "vid1", LikeStatus.INDIFFERENT, LikeStatus.LIKE, song)
        OnlineLikeCoordinator.setLike(testContext, "vid1", LikeStatus.LIKE, LikeStatus.INDIFFERENT, song)
        assertEquals(LikeStatus.LIKE, LikeState.overrides.value["vid1"])

        gate.complete(Unit)
        var waited = 0
        while (OnlineLikeCoordinator.hasPendingMutation("vid1") && waited < 100) {
            delay(10)
            waited++
        }
        assertFalse(OnlineLikeCoordinator.hasPendingMutation("vid1"))
        assertEquals(LikeStatus.LIKE, LikeState.overrides.value["vid1"])
        assertEquals(listOf(LikeStatus.LIKE), calls)
        assertEquals(listOf(LikeStatus.LIKE), snapshotWrites)
        assertEquals(0, forgetCalls.get())
    }

    @Test
    fun unlikeAfterConfirmedLike_runsForgetFromLibraryAndRollsBackOnFailure() = runBlocking {
        val forgetCalls = AtomicInteger(0)
        val rolledBack = AtomicBoolean(false)
        OnlineLikeCoordinator.scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        OnlineLikeCoordinator.listenerProvider = { "acct:prof" }
        OnlineLikeCoordinator.snapshotLikeWriter = { _, _, _, _, _ -> }
        OnlineLikeCoordinator.forgetFromLibraryApi = {
            forgetCalls.incrementAndGet()
            true
        }
        OnlineLikeCoordinator.rateApi = { _, _ -> Result.success(Unit) }

        OnlineLikeCoordinator.setLike(testContext, "vid2", LikeStatus.INDIFFERENT, LikeStatus.LIKE, sampleSong("vid2"))
        var waited = 0
        while (OnlineLikeCoordinator.hasPendingMutation("vid2") && waited < 100) {
            delay(10)
            waited++
        }
        assertEquals(1, forgetCalls.get())
        assertEquals(LikeStatus.INDIFFERENT, LikeState.overrides.value["vid2"])

        // Failure rolls back optimistic status and triggers rollback callback.
        OnlineLikeCoordinator.rateApi = { _, _ -> Result.failure(IOException("offline")) }
        OnlineLikeCoordinator.setLike(
            testContext,
            "vid3",
            LikeStatus.LIKE,
            LikeStatus.INDIFFERENT,
            sampleSong("vid3"),
            onRollback = { rolledBack.set(true) },
        )
        waited = 0
        while (OnlineLikeCoordinator.hasPendingMutation("vid3") && waited < 100) {
            delay(10)
            waited++
        }
        assertTrue(rolledBack.get())
        assertEquals(LikeStatus.INDIFFERENT, LikeState.overrides.value["vid3"])
    }

    @Test
    fun unresolvedAndNonYouTubeIds_ignoredByOnlineLikeCoordinatorEvenWithoutSong() {
        val called = AtomicBoolean(false)
        OnlineLikeCoordinator.rateApi = { _, _ ->
            called.set(true)
            Result.success(Unit)
        }
        val unresolved = sampleSong(SPOTIFY_PENDING_PREFIX + "abc")
        val addonTrack = sampleSong("src:jiosaavn::999")
        OnlineLikeCoordinator.setLike(testContext, unresolved.videoId, LikeStatus.LIKE, LikeStatus.INDIFFERENT, unresolved)
        OnlineLikeCoordinator.setLike(testContext, addonTrack.videoId, LikeStatus.LIKE, LikeStatus.INDIFFERENT, addonTrack)
        OnlineLikeCoordinator.setLike(testContext, "smb:192.168.1.10/a.flac", LikeStatus.LIKE, LikeStatus.INDIFFERENT, song = null)
        OnlineLikeCoordinator.setLike(testContext, "content://media/external/audio/1", LikeStatus.LIKE, LikeStatus.INDIFFERENT, song = null)
        assertFalse(called.get())
        assertNull(LikeState.overrides.value[unresolved.videoId])
        assertNull(LikeState.overrides.value[addonTrack.videoId])
        assertNull(LikeState.overrides.value["smb:192.168.1.10/a.flac"])
    }

    @Test
    fun optimisticPendingLike_surfacesInUncachedVllmReconcileAndClearsOnRollback() {
        val browseId = YtMusicRepository.LIKED_MUSIC
        val liked = sampleSong("newLike1")
        val existing = sampleSong("oldLike1")
        PlaylistSnapshotCache.recordPendingOnly(
            listener = "acct:prof",
            browseId = browseId,
            mutation = PlaylistSnapshotCache.pendingAdded(liked, PlaylistInsertPosition.HEAD),
        )
        val merged = PlaylistSnapshotCache.reconcileSongs(
            listener = "acct:prof",
            browseId = browseId,
            serverSongs = listOf(existing),
            serverIsComplete = false,
        )
        assertEquals(listOf("newLike1", "oldLike1"), merged.map { it.videoId })

        PlaylistSnapshotCache.clearPendingForVideo("acct:prof", browseId, "newLike1")
        val afterRollback = PlaylistSnapshotCache.reconcileSongs(
            listener = "acct:prof",
            browseId = browseId,
            serverSongs = listOf(existing),
            serverIsComplete = false,
        )
        assertEquals(listOf("oldLike1"), afterRollback.map { it.videoId })
    }

    @Test
    fun followUpCallerRollbackIsInvokedWhenInFlightJobStartedWithoutRollback() = runBlocking {
        val firstEntered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val attempt = AtomicInteger(0)
        val secondRolledBack = AtomicBoolean(false)

        OnlineLikeCoordinator.scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        OnlineLikeCoordinator.listenerProvider = { "acct:prof" }
        OnlineLikeCoordinator.snapshotLikeWriter = { _, _, _, _, _ -> }
        OnlineLikeCoordinator.rateApi = { _, _ ->
            if (attempt.incrementAndGet() == 1) {
                firstEntered.complete(Unit)
                gate.await()
                Result.success(Unit)
            } else {
                Result.failure(IOException("network down"))
            }
        }

        val song = sampleSong("vidRaceRollback")
        // First caller (e.g., notification) starts job with null onRollback.
        OnlineLikeCoordinator.setLike(testContext, song.videoId, LikeStatus.LIKE, LikeStatus.INDIFFERENT, song, onRollback = null)
        firstEntered.await()
        // Second caller (e.g., MainViewModel) toggles while job is active and supplies onRollback.
        OnlineLikeCoordinator.setLike(
            testContext,
            song.videoId,
            LikeStatus.INDIFFERENT,
            LikeStatus.LIKE,
            song,
            onRollback = { secondRolledBack.set(true) },
        )
        gate.complete(Unit)

        var waited = 0
        while (OnlineLikeCoordinator.hasPendingMutation(song.videoId) && waited < 100) {
            delay(10)
            waited++
        }
        assertFalse(OnlineLikeCoordinator.hasPendingMutation(song.videoId))
        assertTrue(secondRolledBack.get())
        assertEquals(LikeStatus.LIKE, LikeState.overrides.value[song.videoId])
    }

    @Test
    fun listenerMismatchMidFlight_clearsPendingMutationCleanly() = runBlocking {
        var activeListener = "acct:one"
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        OnlineLikeCoordinator.scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        OnlineLikeCoordinator.listenerProvider = { activeListener }
        OnlineLikeCoordinator.rateApi = { _, _ ->
            entered.complete(Unit)
            gate.await()
            Result.success(Unit)
        }

        OnlineLikeCoordinator.setLike(testContext, "vidSwitch", LikeStatus.LIKE, LikeStatus.INDIFFERENT, sampleSong("vidSwitch"))
        entered.await()
        activeListener = "acct:two"
        gate.complete(Unit)

        var waited = 0
        while (OnlineLikeCoordinator.hasPendingMutation("vidSwitch") && waited < 100) {
            delay(10)
            waited++
        }
        assertFalse(OnlineLikeCoordinator.hasPendingMutation("vidSwitch"))
    }

    @Test
    fun playlistSnapshotCache_serializesPerKeyMutationsInFifoOrder() = runBlocking {
        val browseId = YtMusicRepository.LIKED_MUSIC
        val song = sampleSong("race1")
        val initialEpoch = PlaylistSnapshotCache.mutationEpoch
        PlaylistSnapshotCache.seed(
            context = testContext,
            listener = "acct:prof",
            browseId = browseId,
            songs = emptyList(),
            title = "Liked",
        ).join()
        assertTrue(PlaylistSnapshotCache.mutationEpoch > initialEpoch)

        val addJob = PlaylistSnapshotCache.recordLocalEdit(
            context = testContext,
            listener = "acct:prof",
            browseId = browseId,
            mutation = PlaylistSnapshotCache.pendingAdded(song, PlaylistInsertPosition.HEAD),
        ) { rows ->
            Thread.sleep(60)
            listOf(song) + rows
        }
        val removeJob = PlaylistSnapshotCache.recordLocalEdit(
            context = testContext,
            listener = "acct:prof",
            browseId = browseId,
            mutation = PlaylistSnapshotCache.pendingRemoved(song.videoId),
        ) { rows ->
            rows.filterNot { it.videoId == song.videoId }
        }
        addJob.join()
        removeJob.join()

        val finalSnap = PlaylistSnapshotCache.read(testContext, "acct:prof", browseId)
        assertEquals(emptyList<String>(), finalSnap?.songs?.map { it.videoId })
    }

    @Test
    fun playlistMutationCoordinator_refusalSkipsAllSongsWalk_whileTimeoutVerifies() = runBlocking {
        val verifyCalls = AtomicInteger(0)
        val song = sampleSong("v10")

        val refused = PlaylistMutationCoordinator.addSingleTrack(
            playlistId = "PLother",
            browseId = "VLPLother",
            song = song,
            addCall = { _, _ -> Result.failure(Innertube.PlaylistEditRefusedException("STATUS_FAILED")) },
            verifyListing = {
                verifyCalls.incrementAndGet()
                Result.success(listOf(song))
            },
        )
        assertEquals(PlaylistMutationCoordinator.AddOutcome.REFUSED_UNOWNED, refused.outcome)
        assertEquals(0, verifyCalls.get())

        val chunkRefused = PlaylistMutationCoordinator.addTrackChunk(
            playlistId = "PLother",
            browseId = "VLPLother",
            chunk = listOf(song),
            addCall = { _, _ -> Result.failure(Innertube.PlaylistEditRefusedException("STATUS_FAILED")) },
            verifyListing = {
                verifyCalls.incrementAndGet()
                Result.success(listOf(song))
            },
        )
        assertTrue(chunkRefused.refusedAsUnowned)
        assertEquals(0, verifyCalls.get())

        val confirmedAfterTimeout = PlaylistMutationCoordinator.addSingleTrack(
            playlistId = "PLmine",
            browseId = "VLPLmine",
            song = song,
            addCall = { _, _ -> Result.failure(IOException("timed out")) },
            verifyListing = {
                verifyCalls.incrementAndGet()
                Result.success(listOf(song.copy(setVideoId = "set-99")))
            },
        )
        assertEquals(PlaylistMutationCoordinator.AddOutcome.ADDED, confirmedAfterTimeout.outcome)
        assertEquals("set-99", confirmedAfterTimeout.setVideoId)
        assertEquals(1, verifyCalls.get())
    }

    @Test
    fun sanitizeForNewPlaylist_stripsForeignSetVideoIdAndOrdinal() {
        val cleaned = PlaylistMutationCoordinator.sanitizeForNewPlaylist(listOf(sampleSong("v1", setVideoId = "old-set")))
        assertNull(cleaned.single().setVideoId)
        assertNull(cleaned.single().playlistAddedOrdinal)
    }

    @Test
    fun likeStateClear_incrementsSessionGeneration() {
        val before = LikeState.sessionGeneration
        LikeState.clear()
        assertEquals(before + 1L, LikeState.sessionGeneration)
    }

    @Test
    fun localPlaylistStore_normalizesRemoveSongIdAndGeneratesUniqueRapidIds() {
        LocalPlaylistStore.initForTesting(InMemorySharedPrefs())
        val a = LocalPlaylistStore.savePlaylist("Mix A", listOf(sampleSong("s1")))
        val b = LocalPlaylistStore.savePlaylist("Mix B", listOf(sampleSong("s2")))
        assertNotEquals(a.id, b.id)

        // Remove using bare id (without "local:playlist:" prefix) must also work.
        LocalPlaylistStore.removeSong(a.id, sampleSong("s1"))
        assertEquals(emptyList<Song>(), LocalPlaylistStore.getPlaylist(a.browseId)?.songs)
    }

    @Test
    fun playlistMutationCoordinator_removalCollageAndDoubleTapGuards() {
        assertTrue(PlaylistMutationCoordinator.shouldRefreshCollageAfterRemoval(removedIndex = 0, remainingCount = 49))
        assertTrue(PlaylistMutationCoordinator.shouldRefreshCollageAfterRemoval(removedIndex = 3, remainingCount = 49))
        assertFalse(PlaylistMutationCoordinator.shouldRefreshCollageAfterRemoval(removedIndex = 4, remainingCount = 49))
        assertTrue(PlaylistMutationCoordinator.shouldRefreshCollageAfterRemoval(removedIndex = 10, remainingCount = 4))
        assertTrue(PlaylistMutationCoordinator.shouldRefreshCollageAfterRemoval(removedIndex = -1, remainingCount = 3))
        assertFalse(PlaylistMutationCoordinator.shouldRefreshCollageAfterRemoval(removedIndex = -1, remainingCount = 12))

        assertTrue(PlaylistMutationCoordinator.tryBeginRemove("VLPL1", "set-1"))
        assertFalse(PlaylistMutationCoordinator.tryBeginRemove("VLPL1", "set-1"))
        assertTrue(PlaylistMutationCoordinator.tryBeginRemove("VLPL1", "set-2"))
        PlaylistMutationCoordinator.endRemove("VLPL1", "set-1")
        PlaylistMutationCoordinator.endRemove("VLPL1", "set-2")
        assertTrue(PlaylistMutationCoordinator.tryBeginRemove("VLPL1", "set-1"))
        PlaylistMutationCoordinator.endRemove("VLPL1", "set-1")
    }

    @Test
    fun playlistSnapshotCache_updatesSubtitleAtomicallyAndOverlaysPendingReads() = runBlocking {
        val browseId = "VLPLimmediate1"
        PlaylistSnapshotCache.seed(
            context = testContext,
            listener = "acct:prof",
            browseId = browseId,
            songs = listOf(sampleSong("s1", setVideoId = "set-1")),
            title = "Mix",
            subtitle = "1 song",
            owned = true,
        ).join()

        val addedSong = sampleSong("s2", setVideoId = null)
        PlaylistSnapshotCache.recordLocalEdit(
            context = testContext,
            listener = "acct:prof",
            browseId = browseId,
            mutation = PlaylistSnapshotCache.pendingAdded(addedSong, PlaylistInsertPosition.TAIL),
            subtitleForSongs = { rows -> "${rows.size} songs" },
        ) { rows -> rows + addedSong }.join()

        val afterAdd = PlaylistSnapshotCache.read(testContext, "acct:prof", browseId)
        assertEquals(listOf("s1", "s2"), afterAdd?.songs?.map { it.videoId })
        assertEquals("2 songs", afterAdd?.subtitle)

        // Pending-only removal is immediately reflected by read() even before disk write runs,
        // while read(applyPending = false) still exposes the raw cached row for setVideoId lookup.
        val optimisticNullRemoval = PlaylistSnapshotCache.pendingRemoved("s1", null)
        val displaced = PlaylistSnapshotCache.recordPendingOnly(
            listener = "acct:prof",
            browseId = browseId,
            mutation = optimisticNullRemoval,
        )
        assertEquals(
            "set-1",
            PlaylistSnapshotCache.read(testContext, "acct:prof", browseId, applyPending = false)
                ?.songs?.firstOrNull { it.videoId == "s1" }?.setVideoId,
        )
        assertEquals(
            listOf("s2"),
            PlaylistSnapshotCache.read(testContext, "acct:prof", browseId)?.songs?.map { it.videoId },
        )
        // Rolling back the optimistic removal restores s1 cleanly without dropping s2's pending add.
        PlaylistSnapshotCache.rollbackPending("acct:prof", browseId, optimisticNullRemoval, displaced)
        assertEquals(
            listOf("s1", "s2"),
            PlaylistSnapshotCache.read(testContext, "acct:prof", browseId)?.songs?.map { it.videoId },
        )
        // Stale rollback of an already-replaced optimistic removal must NOT wipe a newer confirmed Added entry.
        val staleRemoval = PlaylistSnapshotCache.pendingRemoved("s3", null)
        PlaylistSnapshotCache.recordPendingOnly("acct:prof", browseId, staleRemoval)
        PlaylistSnapshotCache.recordPendingOnly(
            "acct:prof",
            browseId,
            PlaylistSnapshotCache.pendingAdded(sampleSong("s3", setVideoId = null), PlaylistInsertPosition.TAIL),
        )
        PlaylistSnapshotCache.rollbackPending("acct:prof", browseId, staleRemoval, emptyList())
        assertEquals(
            listOf("s1", "s2", "s3"),
            PlaylistSnapshotCache.read(testContext, "acct:prof", browseId)?.songs?.map { it.videoId },
        )

        // Upgrading an optimistic null-setVideoId removal to a resolved setVideoId replaces the video: key.
        PlaylistSnapshotCache.recordPendingOnly("acct:prof", browseId, PlaylistSnapshotCache.pendingRemoved("s1", null))
        PlaylistSnapshotCache.recordPendingOnly("acct:prof", browseId, PlaylistSnapshotCache.pendingRemoved("s1", "set-1"))
        val removedOverlay = PlaylistSnapshotCache.pendingOverlay("acct:prof", browseId).removed
        assertEquals(listOf("set-1"), removedOverlay.map { it.setVideoId })

        // Uncached playlist still exposes live pending adds via pendingOverlay().
        val uncachedId = "VLPLuncached99"
        PlaylistSnapshotCache.recordPendingOnly(
            listener = "acct:prof",
            browseId = uncachedId,
            mutation = PlaylistSnapshotCache.pendingAdded(sampleSong("u1"), PlaylistInsertPosition.TAIL),
        )
        assertTrue(PlaylistSnapshotCache.hasPendingMutations("acct:prof", uncachedId))
        assertEquals(
            listOf("u1"),
            PlaylistSnapshotCache.pendingOverlay("acct:prof", uncachedId).added.map { it.videoId },
        )
    }

    @Test
    fun playlistMutationCoordinator_withPlaylistLockSerializesSamePlaylistInFifoOrder() = runBlocking {
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        val firstEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val allowFirstFinish = kotlinx.coroutines.CompletableDeferred<Unit>()

        val job1 = launch(kotlinx.coroutines.Dispatchers.Default) {
            PlaylistMutationCoordinator.withPlaylistLock("VLPLserial") {
                order.add("add-start")
                firstEntered.complete(Unit)
                allowFirstFinish.await()
                order.add("add-end")
            }
        }
        firstEntered.await()
        val job2 = launch(kotlinx.coroutines.Dispatchers.Default) {
            PlaylistMutationCoordinator.withPlaylistLock("VLPLserial") {
                order.add("remove-start")
                order.add("remove-end")
            }
        }
        kotlinx.coroutines.delay(50)
        allowFirstFinish.complete(Unit)
        job1.join()
        job2.join()

        assertEquals(listOf("add-start", "add-end", "remove-start", "remove-end"), order)
    }

    private class InMemorySharedPrefs : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { if (key != null) data[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { if (key != null) data[key] = value }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { if (key != null) data[key] = value }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { if (key != null) data[key] = value }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply { if (key != null) data[key] = value }
            override fun remove(key: String?): SharedPreferences.Editor = apply { if (key != null) data.remove(key) }
            override fun clear(): SharedPreferences.Editor = apply { data.clear() }
            override fun commit(): Boolean = true
            override fun apply() {}
        }
    }
}
