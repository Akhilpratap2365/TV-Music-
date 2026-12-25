package com.music.bitchord.data

import android.content.SharedPreferences
import com.music.bitchord.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflinePlaylistsRecoveryTest {

    private class FakeSharedPreferences(
        initial: Map<String, Any?> = emptyMap(),
        private val failCommitKeys: Set<String> = emptySet(),
    ) : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>(initial)

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            @Suppress("UNCHECKED_CAST") ((data[key] as? Set<String>)?.toMutableSet() ?: defValues)
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removed = HashSet<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) pending[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removed.add(key) }
            override fun clear() = apply { clearAll = true }

            override fun commit(): Boolean {
                if (pending.keys.any { it in failCommitKeys }) return false
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) data.clear()
                removed.forEach { data.remove(it) }
                pending.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            }
        }
    }

    @Test
    fun `malformed row preserves valid playlists and quarantines raw blob`() {
        val raw = """
            [
              {"id":"liked","title":"Liked songs","songs":[{"videoId":"v1","title":"Song 1","artist":"Artist","localUri":"file:///a.flac"}]},
              {"broken":true},
              {"id":"p1","title":"Keep Me","songs":[{"videoId":"v2","title":"Song 2","artist":"Artist","localUri":"file:///b.flac"}]}
            ]
        """.trimIndent()
        val prefs = FakeSharedPreferences(mapOf("playlists_json" to raw))

        OfflinePlaylists.initForTesting(prefs, asyncLoad = false)

        assertEquals(2, OfflinePlaylists.playlists.value.size)
        assertEquals("Keep Me", OfflinePlaylists.playlists.value[1].title)
        assertEquals(raw, prefs.getString("playlists_json_corrupt", null))
        assertTrue(
            OfflinePlaylists.isLiked(
                Song(
                    videoId = "v1",
                    title = "Song 1",
                    artist = "Artist",
                    thumbnailUrl = null,
                    fromAutoplay = false,
                    localUri = "file:///a.flac",
                ),
            ),
        )
    }

    @Test
    fun `unreadable blob locks writes when quarantine copy fails`() {
        val corruptRaw = "{not-a-json-array"
        val prefs = FakeSharedPreferences(
            initial = mapOf("playlists_json" to corruptRaw),
            failCommitKeys = setOf("playlists_json_corrupt"),
        )

        OfflinePlaylists.initForTesting(prefs, asyncLoad = false)
        OfflinePlaylists.toggleLike(
            Song(
                videoId = "v3",
                title = "New",
                artist = "Artist",
                thumbnailUrl = null,
                fromAutoplay = false,
                localUri = "file:///c.flac",
            ),
        )
        OfflinePlaylists.persistNowForTesting(prefs)

        assertEquals(corruptRaw, prefs.getString("playlists_json", null))
    }

    @Test
    fun `malformed row locks writes when quarantine copy fails`() {
        val raw = """
            [
              {"id":"liked","title":"Liked songs","songs":["not-an-object",{"videoId":"v1","title":"Song 1","artist":"Artist","localUri":"file:///a.flac"}]},
              {"broken":true}
            ]
        """.trimIndent()
        val prefs = FakeSharedPreferences(
            initial = mapOf("playlists_json" to raw),
            failCommitKeys = setOf("playlists_json_corrupt"),
        )

        OfflinePlaylists.initForTesting(prefs, asyncLoad = false)
        OfflinePlaylists.toggleLike(
            Song(
                videoId = "v4",
                title = "New",
                artist = "Artist",
                thumbnailUrl = null,
                fromAutoplay = false,
                localUri = "file:///d.flac",
            ),
        )
        OfflinePlaylists.persistNowForTesting(prefs)

        assertEquals(raw, prefs.getString("playlists_json", null))
    }

    @Test
    fun `null numeric fields in json decode cleanly and reorder preserves duplicates without resurrecting deletes`() {
        val raw = """
            [
              {"id":"liked","title":"Liked songs","songs":[]},
              {"id":"p1","title":"Mix","songs":[
                {"videoId":"v1","title":"Song 1","artist":"Artist","localUri":"file:///a.flac","addedOrd":null,"track":null,"clipStartMs":null}
              ]}
            ]
        """.trimIndent()
        val prefs = FakeSharedPreferences(mapOf("playlists_json" to raw))
        OfflinePlaylists.initForTesting(prefs, asyncLoad = false)
        assertEquals(1, OfflinePlaylists.get("local:offline:p1")?.songs?.size)

        // Blank title create falls back cleanly instead of producing an empty name.
        val created = OfflinePlaylists.create("   ")
        assertTrue(created.title.isNotBlank())

        // Reorder preserves intentional duplicates and never resurrects concurrently deleted songs.
        val sA = Song(videoId = "a", title = "A", artist = "X", thumbnailUrl = null, localUri = "file:///a.flac")
        val sB = Song(videoId = "b", title = "B", artist = "X", thumbnailUrl = null, localUri = "file:///b.flac")
        val dupPlaylist = OfflinePlaylists.create("DupTest", listOf(sA, sB))
        OfflinePlaylists.add(listOf(dupPlaylist.id), listOf(sA), allowDuplicates = true)
        val before = OfflinePlaylists.get(dupPlaylist.browseId)!!.songs
        assertEquals(3, before.size) // [A1, B, A2]

        // Delete B concurrently while drag reorder only knows about [A1, B, A2] -> [A2, B, A1]
        OfflinePlaylists.remove(dupPlaylist.browseId, before[1])
        OfflinePlaylists.reorder(dupPlaylist.browseId, listOf(before[2], before[1], before[0]), before)
        val after = OfflinePlaylists.get(dupPlaylist.browseId)!!.songs
        assertEquals(listOf(before[2].playlistAddedOrdinal, before[0].playlistAddedOrdinal), after.map { it.playlistAddedOrdinal })
    }
}
