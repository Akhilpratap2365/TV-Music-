package com.music.bitchord

import android.content.SharedPreferences
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LocalLibraryCoordinatorAndCueLikesTest {

    private lateinit var prefs: InMemoryPrefs

    @Before
    fun setUp() {
        prefs = InMemoryPrefs()
        OfflinePlaylists.initForTesting(prefs, title = "Liked songs", asyncLoad = false)
    }

    private fun cueTrack(index: Int, startMs: Long, endMs: Long): Song = Song(
        videoId = "cue:/music/album.flac#$index",
        title = "Track $index",
        artist = "Artist",
        thumbnailUrl = null,
        localUri = "file:///music/album.flac",
        localPath = "/music/album.flac",
        clipStartMs = startMs,
        clipEndMs = endMs,
    )

    private fun wholeTrack(name: String): Song = Song(
        videoId = "file:///music/$name.flac",
        title = name,
        artist = "Artist",
        thumbnailUrl = null,
        localUri = "file:///music/$name.flac",
        localPath = "/music/$name.flac",
    )

    @Test
    fun `split cue likes stay isolated per track even when sharing one container file`() {
        val t1 = cueTrack(1, 0L, 180_000L)
        val t2 = cueTrack(2, 180_000L, 360_000L)

        assertTrue(OfflinePlaylists.toggleLike(t1))
        assertTrue(OfflinePlaylists.isLiked(t1))
        assertFalse(OfflinePlaylists.isLiked(t2))
        assertEquals(1, OfflinePlaylists.liked.value.size)

        assertTrue(OfflinePlaylists.toggleLike(t2))
        assertTrue(OfflinePlaylists.isLiked(t1))
        assertTrue(OfflinePlaylists.isLiked(t2))
        assertEquals(2, OfflinePlaylists.liked.value.size)

        assertFalse(OfflinePlaylists.toggleLike(t1))
        assertFalse(OfflinePlaylists.isLiked(t1))
        assertTrue(OfflinePlaylists.isLiked(t2))
    }

    @Test
    fun `whole file likeKey matches legacy localUri losslessly`() {
        val whole = wholeTrack("solo")
        assertEquals("file:///music/solo.flac", OfflinePlaylists.likeKey(whole))
        assertTrue(OfflinePlaylists.toggleLike(whole))
        assertTrue("file:///music/solo.flac" in OfflinePlaylists.liked.value)
        assertTrue(OfflinePlaylists.isLiked(whole))
    }

    @Test
    fun `removeSongsEverywhere and removeUrisEverywhere clean playlists in one atomic batch`() {
        val a = wholeTrack("a")
        val b = wholeTrack("b")
        val c1 = cueTrack(1, 0L, 100_000L)
        val c2 = cueTrack(2, 100_000L, 200_000L)

        OfflinePlaylists.toggleLike(a)
        OfflinePlaylists.toggleLike(b)
        OfflinePlaylists.toggleLike(c1)
        OfflinePlaylists.toggleLike(c2)
        val userPl = OfflinePlaylists.create("Mix", listOf(a, b, c1, c2))

        // Removing only split cue track c1 leaves c2 intact.
        OfflinePlaylists.removeSongsEverywhere(listOf(a, c1))
        assertFalse(OfflinePlaylists.isLiked(a))
        assertFalse(OfflinePlaylists.isLiked(c1))
        assertTrue(OfflinePlaylists.isLiked(b))
        assertTrue(OfflinePlaylists.isLiked(c2))
        assertEquals(listOf(b.videoId, c2.videoId), OfflinePlaylists.get(userPl.browseId)!!.songs.map { it.videoId })

        // Removing the physical URI via download delete cleans b and remaining cue tracks on that container.
        OfflinePlaylists.removeUrisEverywhere(setOf("file:///music/b.flac"))
        assertFalse(OfflinePlaylists.isLiked(b))
        assertEquals(listOf(c2.videoId), OfflinePlaylists.get(userPl.browseId)!!.songs.map { it.videoId })
    }

    private class InMemoryPrefs : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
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
                if (clearAll) data.clear()
                pending.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            }
        }
    }
}
