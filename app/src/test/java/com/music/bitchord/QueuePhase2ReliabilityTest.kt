package com.music.bitchord

import android.content.SharedPreferences
import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.data.model.QueueTier
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.BoundedQueuePlanner
import com.music.bitchord.playback.ContextSnapshot
import com.music.bitchord.playback.ContinuationState
import com.music.bitchord.playback.PartyPersonalQueueStash
import com.music.bitchord.playback.QueueCoordinator
import com.music.bitchord.playback.QueueSource
import com.music.bitchord.playback.QueueTimeline
import com.music.bitchord.playback.QueueWindow
import com.music.bitchord.playback.QueueWindowEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies Phase 2 4-tier queue invariants, bounded window drag persistence,
 * and party stash index/metadata preservation.
 */
class QueuePhase2ReliabilityTest {

    private fun song(
        id: String,
        tier: QueueTier = QueueTier.CONTEXT,
        entryId: String = "e-$id",
        localUri: String? = null,
    ) = Song(
        videoId = id,
        title = "Title $id",
        artist = "Artist $id",
        thumbnailUrl = null,
        queueTier = tier,
        queueEntryId = entryId,
        localUri = localUri,
    )

    @Test
    fun `user queue insertion places Play Next at head and Add to Queue at tail of USER_QUEUE ahead of context`() {
        val timeline = listOf(
            song("c0", QueueTier.CONTEXT),
            song("u1", QueueTier.USER_QUEUE),
            song("c1", QueueTier.CONTEXT),
            song("c2", QueueTier.CONTEXT),
            song("p1", QueueTier.APPEND_QUEUE),
            song("a1", QueueTier.AUTOPLAY),
        )
        assertEquals(1, QueueCoordinator.findUserQueueInsertionIndex(timeline, currentIndex = 0, isNext = true))
        assertEquals(2, QueueCoordinator.findUserQueueInsertionIndex(timeline, currentIndex = 0, isNext = false))

        val withoutAutoplay = timeline.dropLast(1)
        assertEquals(2, QueueCoordinator.findUserQueueInsertionIndex(withoutAutoplay, currentIndex = 0, isNext = false))
    }

    @Test
    fun `buildContextQueue preserves USER_QUEUE ahead of context and APPEND_QUEUE behind context`() {
        val current = listOf(
            song("old0", QueueTier.CONTEXT),
            song("u1", QueueTier.USER_QUEUE),
            song("p1", QueueTier.APPEND_QUEUE),
            song("a1", QueueTier.AUTOPLAY),
        )
        val playlist = listOf(song("t0"), song("t1"), song("t2"))
        val built = QueueTimeline.buildContextQueue(
            currentTimeline = current,
            currentIndex = 0,
            newContextSongs = playlist,
            selectedIndex = 1,
            contextSource = QueueSource("Mix", PlaybackSourceType.BROWSE, "VLmix"),
        )

        assertEquals(1, built.startIndex)
        assertEquals(listOf("t0", "t1", "u1", "t2", "p1"), built.timeline.map { it.videoId })
        assertEquals(
            listOf(
                QueueTier.CONTEXT,
                QueueTier.CONTEXT,
                QueueTier.USER_QUEUE,
                QueueTier.CONTEXT,
                QueueTier.APPEND_QUEUE,
            ),
            built.timeline.map { it.queueTier },
        )
    }

    @Test
    fun `computeJumpOrder into APPEND_QUEUE preserves repeat-all next-cycle context behind append`() {
        val tiers = listOf(
            QueueTier.CONTEXT,      // 0 current
            QueueTier.USER_QUEUE,   // 1 crossed manual -> pruned
            QueueTier.CONTEXT,      // 2 bypassed active-cycle context -> stays in history
            QueueTier.APPEND_QUEUE, // 3 crossed append -> pruned
            QueueTier.APPEND_QUEUE, // 4 target
            QueueTier.APPEND_QUEUE, // 5 subsequent append
            QueueTier.CONTEXT,      // 6 repeat-all next-cycle context
            QueueTier.AUTOPLAY,     // 7 autoplay
        )
        val plan = QueueTimeline.computeJumpOrder(tiers, currentIndex = 0, targetIndex = 4)
        assertNotNull(plan)
        assertEquals(false, plan!!.isPureSeek)
        assertEquals(listOf(0, 2, 4, 5, 6, 7), plan.newOrderIndices)
        assertEquals(2, plan.newTargetIndex)
    }

    @Test
    fun `upcomingUserQueueIndices can scope clears to USER_QUEUE or APPEND_QUEUE independently`() {
        val tiers = listOf(
            QueueTier.CONTEXT,
            QueueTier.USER_QUEUE,
            QueueTier.CONTEXT,
            QueueTier.APPEND_QUEUE,
            QueueTier.AUTOPLAY,
        )
        assertEquals(listOf(1), QueueTimeline.upcomingUserQueueIndices(tiers, 0, QueueTier.USER_QUEUE))
        assertEquals(listOf(3), QueueTimeline.upcomingUserQueueIndices(tiers, 0, QueueTier.APPEND_QUEUE))
        assertEquals(listOf(1, 3), QueueTimeline.upcomingUserQueueIndices(tiers, 0))
    }

    @Test
    fun `playedUserQueueIndices prunes both USER_QUEUE and APPEND_QUEUE once back in context`() {
        val tiers = listOf(
            QueueTier.CONTEXT,
            QueueTier.USER_QUEUE,
            QueueTier.CONTEXT,
            QueueTier.APPEND_QUEUE,
            QueueTier.CONTEXT,
        )
        assertEquals(listOf(1, 3), QueueTimeline.playedUserQueueIndices(tiers, currentIndex = 4))
        assertTrue(QueueTimeline.playedUserQueueIndices(tiers, currentIndex = 3).isEmpty())
    }

    @Test
    fun `shuffle preserves USER_QUEUE before context and APPEND_QUEUE after context unshuffled`() {
        val upcoming = listOf(
            QueueTier.USER_QUEUE,
            QueueTier.USER_QUEUE,
            QueueTier.CONTEXT,
            QueueTier.CONTEXT,
            QueueTier.CONTEXT,
            QueueTier.APPEND_QUEUE,
            QueueTier.APPEND_QUEUE,
            QueueTier.AUTOPLAY,
        )
        val permuted = QueueTimeline.shuffledUpcomingOrder(upcoming)
        assertEquals(listOf(0, 1), permuted.take(2))
        assertEquals(setOf(2, 3, 4), permuted.subList(2, 5).toSet())
        assertEquals(listOf(5, 6), permuted.subList(5, 7))
        assertEquals(listOf(7), permuted.subList(7, 8))
    }

    @Test
    fun `QueueWindow moveUpcoming persists drag reorder across snapshot restore in shuffle-off mode`() {
        val window = QueueWindow(6).startAt(0)
        assertTrue(window.moveUpcoming(QueueWindowEntry(1, 0L), QueueWindowEntry(3, 0L)))
        assertEquals(listOf(2, 3, 1, 4, 5), window.upcoming(5, repeatAll = false).map { it.canonicalIndex })

        val restored = QueueWindow.restore(window.snapshot())
        assertNotNull(restored)
        assertEquals(listOf(2, 3, 1, 4, 5), restored!!.upcoming(5, repeatAll = false).map { it.canonicalIndex })

        // Reorder all upcoming entries by full playlist rank (reversing d,c,b,a -> a,b,c,d).
        val reversedWindow = QueueWindow(5).startAt(0)
        val ranks = mapOf(4 to 0, 3 to 1, 2 to 2, 1 to 3)
        assertTrue(reversedWindow.reorderUpcomingByRank(ranks))
        assertEquals(listOf(4, 3, 2, 1), reversedWindow.upcoming(4, repeatAll = false).map { it.canonicalIndex })
    }

    @Test
    fun `BoundedQueuePlanner places appendQueue after contextUpcoming and before autoplay`() {
        val context = List(10) { song("c$it") }
        val plan = BoundedQueuePlanner.buildInitialPlan(
            contextSnapshot = ContextSnapshot(
                contextToken = "ctx",
                sourceKey = "src",
                browseId = null,
                songs = context,
                version = 1L,
                continuationToken = null,
                continuationState = ContinuationState.EXHAUSTED,
            ),
            selectedIndex = 1,
            queueWindow = QueueWindow(context.size).startAt(1),
            preservedUserQueue = listOf(song("u1", QueueTier.USER_QUEUE)),
            preservedAppendQueue = listOf(song("p1", QueueTier.APPEND_QUEUE)),
            existingAutoplay = listOf(song("a1", QueueTier.AUTOPLAY)),
        )
        val materialized = plan.materializedSongs()
        val uIdx = materialized.indexOfFirst { it.videoId == "u1" }
        val lastContextIdx = materialized.indexOfLast { it.queueTier == QueueTier.CONTEXT }
        val pIdx = materialized.indexOfFirst { it.videoId == "p1" }
        val aIdx = materialized.indexOfFirst { it.videoId == "a1" }

        assertTrue(uIdx < lastContextIdx)
        assertTrue(lastContextIdx < pIdx)
        assertTrue(pIdx < aIdx)
    }

    @Test
    fun `PartyPersonalQueueStash maps index before filtering device files and round-trips rich metadata`() {
        val prefs = InMemoryPrefs()
        PartyPersonalQueueStash.initForTesting(prefs)

        val local0 = song("content://media/0", localUri = "content://media/0")
        val online1 = Song(
            videoId = "yt1",
            title = "Online 1",
            artist = "Artist 1",
            thumbnailUrl = "https://img/1",
            artistId = "UC1",
            albumId = "MPREb1",
            albumName = "Album 1",
            setVideoId = "SET1",
            sourceQuality = "LOSSLESS",
            sourceHiRes = true,
            isVideoOrigin = true,
            downloadFormat = "FLAC",
            queueTier = QueueTier.APPEND_QUEUE,
            queueEntryId = "entry-yt1",
        )
        val local2 = song("file:///music/2.flac", localUri = "file:///music/2.flac")
        val online3 = song("yt3", QueueTier.CONTEXT)

        val (filtered, mappedIndex) = PartyPersonalQueueStash.filterStashableSongs(
            rawSongs = listOf(local0, online1, local2, online3),
            currentIndex = 3, // pointing at online3; two local tracks precede it
        )
        PartyPersonalQueueStash.stash(
            songs = filtered,
            index = mappedIndex,
            positionMs = 12_345L,
            wasPlaying = true,
        )

        val restored = PartyPersonalQueueStash.load()
        assertNotNull(restored)
        assertEquals(listOf("yt1", "yt3"), restored!!.songs.map { it.videoId })
        assertEquals(1, restored.index) // mapped to online3!

        val first = restored.songs[0]
        assertEquals("UC1", first.artistId)
        assertEquals("MPREb1", first.albumId)
        assertEquals("SET1", first.setVideoId)
        assertEquals("LOSSLESS", first.sourceQuality)
        assertTrue(first.sourceHiRes)
        assertTrue(first.isVideoOrigin)
        assertEquals("FLAC", first.downloadFormat)
        assertEquals(QueueTier.APPEND_QUEUE, first.queueTier)
    }

    private class InMemoryPrefs : SharedPreferences {
        private val map = mutableMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = map
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removed = mutableSetOf<String>()
            override fun putString(k: String?, v: String?) = apply { if (k != null) pending[k] = v }
            override fun putStringSet(k: String?, v: MutableSet<String>?) = this
            override fun putInt(k: String?, v: Int) = apply { if (k != null) pending[k] = v }
            override fun putLong(k: String?, v: Long) = apply { if (k != null) pending[k] = v }
            override fun putFloat(k: String?, v: Float) = apply { if (k != null) pending[k] = v }
            override fun putBoolean(k: String?, v: Boolean) = apply { if (k != null) pending[k] = v }
            override fun remove(k: String?) = apply { if (k != null) removed += k }
            override fun clear() = apply { map.clear() }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() { removed.forEach { map.remove(it) }; map.putAll(pending) }
        }
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }
}
