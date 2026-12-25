package com.music.bitchord

import android.content.SharedPreferences
import com.music.bitchord.data.LocalLibraryCoordinator
import com.music.bitchord.data.LocalPlayHistory
import com.music.bitchord.data.OfflinePlaylist
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.remote.RemoteArtworkStore
import com.music.bitchord.data.spotify.LocalPlaylist
import com.music.bitchord.data.spotify.LocalPlaylistStore
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AsyncLocalStoresAndRemoteArtTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class BlockingPrefs(
        private val initial: Map<String, String> = emptyMap(),
        private val readGate: CountDownLatch? = null,
        private val readEntered: CountDownLatch? = null,
    ) : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>(initial)
        override fun getAll(): MutableMap<String, *> = synchronized(data) { LinkedHashMap(data) }
        override fun getString(key: String?, defValue: String?): String? {
            readEntered?.countDown()
            readGate?.await(3, TimeUnit.SECONDS)
            return synchronized(data) { data[key] as? String ?: defValue }
        }
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            synchronized(data) { (data[key] as? Set<String>)?.toMutableSet() ?: defValues }
        override fun getInt(key: String?, defValue: Int): Int = synchronized(data) { data[key] as? Int ?: defValue }
        override fun getLong(key: String?, defValue: Long): Long = synchronized(data) { data[key] as? Long ?: defValue }
        override fun getFloat(key: String?, defValue: Float): Float = synchronized(data) { data[key] as? Float ?: defValue }
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = synchronized(data) { data[key] as? Boolean ?: defValue }
        override fun contains(key: String?): Boolean = synchronized(data) { data.containsKey(key) }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values?.toSet() }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                synchronized(data) {
                    if (clearAll) data.clear()
                    pending.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
                }
            }
        }
    }

    @Test
    fun `LocalPlayHistory clear during async cold-start load aborts stale disk merge and wipes disk`() = runBlocking {
        val entered = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val prefs = BlockingPrefs(
            initial = mapOf(
                "recent_v1" to """["file:///old.flac"]""",
                "counts_v1" to """{"file:///old.flac":5}""",
            ),
        )

        val job = LocalPlayHistory.initForTesting(prefs) {
            entered.countDown()
            gate.await(3, TimeUnit.SECONDS)
            listOf("file:///old.flac") to mapOf("file:///old.flac" to 5)
        }
        assertTrue(entered.await(3, TimeUnit.SECONDS))
        LocalPlayHistory.clear()
        gate.countDown()
        job.join()
        // Wait briefly for the serialized single-lane IO flush worker to drain.
        var waited = 0
        while (prefs.contains("recent_v1") && waited < 50) {
            Thread.sleep(10)
            waited++
        }

        assertTrue(LocalPlayHistory.recentKeys.value.isEmpty())
        assertTrue(LocalPlayHistory.playCounts.value.isEmpty())
        assertFalse("Disk recent key must be wiped after clear() during load", prefs.contains("recent_v1"))
        assertFalse("Disk counts key must be wiped after clear() during load", prefs.contains("counts_v1"))
    }

    @Test
    fun `LocalPlayHistory preserves post-clear play recorded during cold-start load`() = runBlocking {
        val entered = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val prefs = BlockingPrefs(
            initial = mapOf(
                "recent_v1" to """["file:///old.flac"]""",
                "counts_v1" to """{"file:///old.flac":5}""",
            ),
        )
        val songB = Song(
            videoId = "file:///new.flac",
            title = "New",
            artist = "B",
            thumbnailUrl = null,
            localUri = "file:///new.flac",
        )

        val job = LocalPlayHistory.initForTesting(prefs) {
            entered.countDown()
            gate.await(3, TimeUnit.SECONDS)
            listOf("file:///old.flac") to mapOf("file:///old.flac" to 5)
        }
        assertTrue(entered.await(3, TimeUnit.SECONDS))
        LocalPlayHistory.clear()
        LocalPlayHistory.recordStart(songB)
        gate.countDown()
        job.join()

        var waited = 0
        while (prefs.contains("counts_v1") && waited < 50) {
            Thread.sleep(10)
            waited++
        }
        assertEquals(listOf("file:///new.flac"), LocalPlayHistory.recentKeys.value)
        assertTrue(LocalPlayHistory.playCounts.value.isEmpty())
        assertFalse("Cleared counts key must be wiped", prefs.contains("counts_v1"))
    }

    @Test
    fun `LocalLibraryCoordinator expands percent-encoded file URIs to decoded filesystem paths`() {
        val expanded = LocalLibraryCoordinator.expandRawUriKeys(listOf("file:///music/My%20Song%20%231.flac"))
        assertTrue("file:///music/My%20Song%20%231.flac" in expanded)
        assertTrue("/music/My Song #1.flac" in expanded)
        assertTrue("file:///music/My Song #1.flac" in expanded)
    }

    @Test
    fun `LocalPlaylistStore replays pre-load mutations on top of async disk load`() = runBlocking {
        val entered = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val prefs = BlockingPrefs()
        val diskPlaylist = LocalPlaylist(
            id = "sp_local_1",
            title = "From Disk",
            songs = listOf(Song(videoId = "v1", title = "One", artist = "A", thumbnailUrl = null)),
        )

        val job = LocalPlaylistStore.initForTesting(prefs, asyncLoad = true) {
            entered.countDown()
            gate.await(3, TimeUnit.SECONDS)
            listOf(diskPlaylist)
        }!!
        assertTrue(entered.await(3, TimeUnit.SECONDS))
        val created = LocalPlaylistStore.savePlaylist(
            "Before Load",
            listOf(Song(videoId = "v2", title = "Two", artist = "B", thumbnailUrl = null)),
        )
        gate.countDown()
        job.join()

        val titles = LocalPlaylistStore.playlists.value.map { it.title }
        assertTrue("Expected disk playlist to survive pre-load mutation: $titles", "From Disk" in titles)
        assertTrue("Expected pre-load mutation to survive disk load: $titles", "Before Load" in titles)

        // Restore clean state for sibling tests.
        LocalPlaylistStore.initForTesting(BlockingPrefs(), asyncLoad = false)
        assertTrue(created.id.isNotBlank())
    }

    @Test
    fun `OfflinePlaylists replays pre-load likes idempotently on top of async disk load`() = runBlocking {
        val entered = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val prefs = BlockingPrefs()
        val diskSong = Song(
            videoId = "file:///disk.flac",
            title = "Disk",
            artist = "A",
            thumbnailUrl = null,
            localUri = "file:///disk.flac",
        )
        val early = Song(
            videoId = "file:///early.flac",
            title = "Early",
            artist = "B",
            thumbnailUrl = null,
            localUri = "file:///early.flac",
        )

        val job = OfflinePlaylists.initForTesting(prefs, asyncLoad = true) {
            entered.countDown()
            gate.await(3, TimeUnit.SECONDS)
            listOf(OfflinePlaylist(OfflinePlaylists.LIKED_ID, "Liked songs", listOf(diskSong)))
        }!!
        assertTrue(entered.await(3, TimeUnit.SECONDS))
        // Liking a track already liked on disk before load finishes must stay liked (not flip off).
        assertTrue(OfflinePlaylists.toggleLike(diskSong))
        assertTrue(OfflinePlaylists.toggleLike(early))
        gate.countDown()
        job.join()

        assertTrue("file:///disk.flac" in OfflinePlaylists.liked.value)
        assertTrue("file:///early.flac" in OfflinePlaylists.liked.value)
    }

    @Test
    fun `RemoteArtworkStore enforces bounded LRU memory and disk limits`() {
        RemoteArtworkStore.resetForTesting()
        for (i in 0 until 1_100) {
            RemoteArtworkStore.rememberPathForTesting("k$i", "file:///art/$i.jpg")
        }
        assertEquals(1_024, RemoteArtworkStore.memorySizeForTesting())
        RemoteArtworkStore.trimMemory()
        assertEquals(0, RemoteArtworkStore.memorySizeForTesting())

        val dir = tempFolder.newFolder("remote_art")
        val f1 = File(dir, "a.jpg").apply { writeBytes(ByteArray(60)) }
        RemoteArtworkStore.recordDiskWrite(dir, "a", f1, 60L, maxBytes = 100L)
        assertTrue(f1.exists())

        val f2 = File(dir, "b.jpg").apply { writeBytes(ByteArray(60)) }
        RemoteArtworkStore.recordDiskWrite(dir, "b", f2, 60L, maxBytes = 100L)
        assertFalse("Oldest file should be evicted once cap is exceeded", f1.exists())
        assertTrue(f2.exists())

        val f3 = File(dir, "c.jpg").apply { writeBytes(ByteArray(60)) }
        RemoteArtworkStore.recordDiskWrite(dir, "c", f3, 60L, maxBytes = 100L)
        assertFalse(f2.exists())
        assertTrue(f3.exists())
    }
}
