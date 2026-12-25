package com.music.bitchord.playback

import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.data.model.QueueTier
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.queue.PreparedInitialRestore
import com.music.bitchord.playback.queue.SessionQueue
import com.music.bitchord.playback.queue.prepareInitialRestore
import com.music.bitchord.playback.queue.saveQueueSnapshot
import com.music.bitchord.playback.queue.saveQueueSnapshotImmediately
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class InitialQueueRestoreTest {

    private lateinit var lastPlayedPrefs: FakePrefs
    private lateinit var boundedPrefs: FakePrefs
    private lateinit var stashPrefs: FakePrefs
    private lateinit var testScope: CoroutineScope

    @Before
    fun setUp() {
        lastPlayedPrefs = FakePrefs()
        boundedPrefs = FakePrefs()
        stashPrefs = FakePrefs()
        LastPlayed.initForTesting(lastPlayedPrefs)
        BoundedContextPersistence.initForTesting(boundedPrefs)
        PartyPersonalQueueStash.initForTesting(stashPrefs)
        QueueShuffle.clearCanonicalContext()
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        testScope.cancel()
        QueueShuffle.clearCanonicalContext()
    }

    private fun song(id: String, tier: QueueTier = QueueTier.CONTEXT, entryId: String = "e:$id") = Song(
        videoId = id,
        title = "Title $id",
        artist = "Artist",
        thumbnailUrl = null,
        queueTier = tier,
        queueEntryId = entryId,
        playbackSource = "Local Music",
        playbackSourceType = PlaybackSourceType.BROWSE,
        playbackSourceId = "local:all",
    )

    private fun boundedState(
        songs: List<Song>,
        entries: List<BoundedContextPersistence.Entry>,
        currentIndex: Int,
        positionMs: Long = 12_345L,
    ): BoundedContextPersistence.State {
        val window = QueueWindow.startAt(canonicalSize = songs.size, canonicalIndex = 0)
        return BoundedContextPersistence.State(
            context = ContextSnapshot(
                contextToken = "ctx-1",
                sourceKey = "BROWSE:local:all",
                browseId = "local:all",
                songs = songs,
                continuationToken = null,
                continuationState = ContinuationState.EXHAUSTED,
                seenContinuationTokens = emptyList(),
                version = 1L,
            ),
            source = QueueSource(
                title = "Local Music",
                type = PlaybackSourceType.BROWSE,
                id = "local:all",
            ),
            window = window.snapshot(),
            entries = entries,
            currentIndex = currentIndex,
            positionMs = positionMs,
        )
    }

    @Test
    fun `prepareInitialRestore builds lightweight canonical index and keeps physical items bounded`() {
        val songs = (0 until 500).map { i -> song("content://media/$i", QueueTier.CONTEXT, "context:ctx-1:$i") }
        val entries = listOf(
            BoundedContextPersistence.Entry(songs[0], canonicalIndex = 0, cycleId = 0L),
            BoundedContextPersistence.Entry(songs[1], canonicalIndex = 1, cycleId = 0L),
        )
        BoundedContextPersistence.saveImmediately(boundedState(songs, entries, currentIndex = 0, positionMs = 42_000L))

        val prepared = prepareInitialRestore(repeatAll = false, localOnly = false)
        assertTrue(prepared is PreparedInitialRestore.Bounded)
        val bounded = prepared as PreparedInitialRestore.Bounded
        assertEquals(500, bounded.canonicalCtx?.size)
        assertEquals(0, bounded.canonicalCtx?.byEntry?.get("context:ctx-1:0"))
        assertEquals(499, bounded.canonicalCtx?.byEntry?.get("context:ctx-1:499"))
        assertTrue("Physical items must stay bounded (<= 76), got ${bounded.items.size}", bounded.items.size <= 76)
        assertEquals(0, bounded.startIndex)
        assertEquals(42_000L, bounded.positionMs)
    }

    @Test
    fun `prepareInitialRestore preserves stashed personal queue without clearing it before commit`() {
        val stashedSongs = listOf(song("yt-1"), song("yt-2"))
        PartyPersonalQueueStash.stash(stashedSongs, index = 1, positionMs = 9_500L, wasPlaying = false)

        val prepared = prepareInitialRestore(repeatAll = false, localOnly = false)
        assertTrue(prepared is PreparedInitialRestore.Stashed)
        val stashed = prepared as PreparedInitialRestore.Stashed
        assertEquals(2, stashed.items.size)
        assertEquals(1, stashed.index)
        assertEquals(9_500L, stashed.positionMs)
        // Stash must survive until the main-thread commit succeeds so cancellation never loses it.
        assertTrue(PartyPersonalQueueStash.hasStash())
    }

    @Test
    fun `prepareInitialRestore in LOCAL_ONLY mode strips online tracks and flags bounded clear`() {
        val local0 = song("content://media/0", QueueTier.CONTEXT, "context:ctx-1:0")
        val online1 = song("yt-online-1", QueueTier.CONTEXT, "context:ctx-1:1")
        val auto2 = song("content://media/2", QueueTier.AUTOPLAY, "auto-2")
        val entries = listOf(
            BoundedContextPersistence.Entry(local0, canonicalIndex = 0, cycleId = 0L),
            BoundedContextPersistence.Entry(online1, canonicalIndex = 1, cycleId = 0L),
            BoundedContextPersistence.Entry(auto2, canonicalIndex = null, cycleId = null),
        )
        BoundedContextPersistence.saveImmediately(
            boundedState(listOf(local0, online1), entries, currentIndex = 0, positionMs = 7_000L),
        )

        val prepared = prepareInitialRestore(repeatAll = false, localOnly = true)
        assertTrue(prepared is PreparedInitialRestore.Last)
        val last = prepared as PreparedInitialRestore.Last
        assertEquals(listOf("content://media/0"), last.items.map { it.mediaId })
        assertEquals(0, last.index)
        assertEquals(7_000L, last.positionMs)
        assertTrue(last.clearBoundedContext)
        assertTrue(last.saveSnapshotAfterCommit)
    }

    @Test
    fun `early saveQueueSnapshot while initialRestorePending does not wipe persisted queues`() {
        val savedSongs = listOf(song("content://media/10", QueueTier.CONTEXT, "context:ctx-1:0"))
        LastPlayed.saveQueueImmediately(savedSongs, index = 0, positionMs = 5_000L)
        BoundedContextPersistence.saveImmediately(
            boundedState(
                savedSongs,
                listOf(BoundedContextPersistence.Entry(savedSongs[0], canonicalIndex = 0, cycleId = 0L)),
                currentIndex = 0,
            ),
        )

        val host = Proxy.newProxyInstance(
            SessionQueue.Host::class.java.classLoader,
            arrayOf(SessionQueue.Host::class.java),
        ) { _, _, _ -> null } as SessionQueue.Host
        val fakeContext = ContextWrapper(null)
        val queue = SessionQueue(fakeContext, testScope, host)
        val emptyPlayer = Proxy.newProxyInstance(
            ExoPlayer::class.java.classLoader,
            arrayOf(ExoPlayer::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getMediaItemCount" -> 0
                else -> null
            }
        } as ExoPlayer

        queue.initialRestorePending = true

        queue.saveQueueSnapshot(emptyPlayer)
        queue.saveQueueSnapshotImmediately(emptyPlayer)

        assertNotNull("LastPlayed must survive early onDestroy while restore is pending", LastPlayed.load())
        assertNotNull("BoundedContextPersistence must survive early onDestroy while restore is pending", BoundedContextPersistence.load())

        // Service-teardown cancel preserves PartyPersonalQueueStash; user preemption clears it.
        PartyPersonalQueueStash.stash(savedSongs, index = 0, positionMs = 1_000L, wasPlaying = false)
        queue.cancelInitialRestore(clearStashedPersonalQueue = false)
        assertFalse(queue.initialRestorePending)
        assertTrue("Teardown cancel must keep stashed personal queue", PartyPersonalQueueStash.hasStash())

        queue.initialRestorePending = true
        queue.cancelInitialRestore(clearStashedPersonalQueue = true)
        assertFalse("Preemption cancel must clear stale stashed personal queue", PartyPersonalQueueStash.hasStash())

        // Once initial restore has already completed, a later cancelInitialRestore(true)
        // (e.g. tapping a song after joining a listening party) must NEVER wipe a new stash.
        queue.finishInitialRestore()
        PartyPersonalQueueStash.stash(savedSongs, index = 0, positionMs = 2_000L, wasPlaying = false)
        queue.cancelInitialRestore(clearStashedPersonalQueue = true)
        assertTrue("Post-restore cancel must preserve a later party personal queue stash", PartyPersonalQueueStash.hasStash())
        PartyPersonalQueueStash.clear()

        queue.saveQueueSnapshotImmediately(emptyPlayer)
        assertEquals(null, LastPlayed.load())
        assertEquals(null, BoundedContextPersistence.load())
    }

    private class FakePrefs : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): Map<String, *> = HashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: Set<String>?): Set<String>? = data[key] as? Set<String> ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Number)?.toInt() ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Number)?.toLong() ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Number)?.toFloat() ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = Editor(this)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        private class Editor(private val prefs: FakePrefs) : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { key?.let { pending[it] = value } }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { key?.let { pending[it] = values } }
            override fun putInt(key: String?, value: Int) = apply { key?.let { pending[it] = value } }
            override fun putLong(key: String?, value: Long) = apply { key?.let { pending[it] = value } }
            override fun putFloat(key: String?, value: Float) = apply { key?.let { pending[it] = value } }
            override fun putBoolean(key: String?, value: Boolean) = apply { key?.let { pending[it] = value } }
            override fun remove(key: String?) = apply { key?.let { pending[it] = null } }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) prefs.data.clear()
                pending.forEach { (k, v) -> if (v == null) prefs.data.remove(k) else prefs.data[k] = v }
            }
        }
    }
}
