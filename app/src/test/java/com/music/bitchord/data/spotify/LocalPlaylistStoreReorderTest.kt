package com.music.bitchord.data.spotify

import android.content.SharedPreferences
import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.components.buildReorderEntries
import com.music.bitchord.ui.components.moveVisibleEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LocalPlaylistStoreReorderTest {

    private lateinit var prefs: FakeSharedPreferences

    @Before
    fun setUp() {
        prefs = FakeSharedPreferences()
        LocalPlaylistStore.initForTesting(prefs)
    }

    private fun song(id: String, title: String = "Track $id") = Song(
        videoId = id,
        title = title,
        artist = "Artist",
        thumbnailUrl = null,
        fromAutoplay = false,
    )

    @Test
    fun reorderUpdatesOrderAndPersists() {
        val a = song("a")
        val b = song("b")
        val c = song("c")
        val created = LocalPlaylistStore.savePlaylist("Imported", listOf(a, b, c))
        val writesBefore = prefs.applyCount

        val reordered = listOf(c, a, b)
        assertTrue(LocalPlaylistStore.reorder(created.browseId, reordered, originalSnapshot = listOf(a, b, c)))
        assertEquals(listOf("c", "a", "b"), LocalPlaylistStore.getPlaylist(created.browseId)?.songs?.map { it.videoId })
        assertTrue("Expected reorder to persist to SharedPreferences", prefs.applyCount > writesBefore)
    }

    @Test
    fun reorderPreservesDuplicateVideoIds() {
        val a1 = song("a", "Track A")
        val b = song("b", "Track B")
        val a2 = song("a", "Track A")
        val created = LocalPlaylistStore.savePlaylist("Dupes", listOf(a1, b, a2))

        val reordered = listOf(b, a1, a2)
        assertTrue(LocalPlaylistStore.reorder(created.browseId, reordered, originalSnapshot = listOf(a1, b, a2)))
        assertEquals(listOf("b", "a", "a"), LocalPlaylistStore.getPlaylist(created.browseId)?.songs?.map { it.videoId })

        // Dropping a duplicate row must be rejected.
        assertFalse(LocalPlaylistStore.reorder(created.browseId, listOf(b, a1), originalSnapshot = reordered))
        assertEquals(listOf("b", "a", "a"), LocalPlaylistStore.getPlaylist(created.browseId)?.songs?.map { it.videoId })
    }

    @Test
    fun reorderRejectsStaleOriginalSnapshot() {
        val a = song("a")
        val b = song("b")
        val c = song("c")
        val created = LocalPlaylistStore.savePlaylist("Concurrent", listOf(a, b, c))

        // Simulate a concurrent removal while the reorder screen was open.
        LocalPlaylistStore.removeSong(created.browseId, b)
        assertEquals(listOf("a", "c"), LocalPlaylistStore.getPlaylist(created.browseId)?.songs?.map { it.videoId })

        // Attempting to save using the stale 3-song snapshot must fail without clobbering.
        assertFalse(LocalPlaylistStore.reorder(created.browseId, listOf(c, b, a), originalSnapshot = listOf(a, b, c)))
        assertEquals(listOf("a", "c"), LocalPlaylistStore.getPlaylist(created.browseId)?.songs?.map { it.videoId })
    }

    @Test
    fun reorderReturnsFalseForDeletedOrUnknownPlaylist() {
        val a = song("a")
        val b = song("b")
        val created = LocalPlaylistStore.savePlaylist("Temp", listOf(a, b))
        assertTrue(LocalPlaylistStore.isImportedPlaylist(created.browseId))

        LocalPlaylistStore.deletePlaylist(created.browseId)
        assertTrue(LocalPlaylistStore.isImportedPlaylist(created.browseId))
        assertFalse(LocalPlaylistStore.reorder(created.browseId, listOf(b, a), originalSnapshot = listOf(a, b)))
    }

    @Test
    fun buildReorderEntriesAssignsUniqueKeysForDuplicateTracks() {
        val a1 = song("a", "Track A")
        val b = song("b", "Track B")
        val a2 = song("a", "Track A")
        val entries = buildReorderEntries(listOf(a1, b, a2))

        assertEquals(listOf("a", "b", "a#2"), entries.map { it.key })
        assertEquals(listOf(a1, b, a2), entries.map { it.song })
    }

    @Test
    fun addSongsRespectsDedupeAndAllowDuplicates() {
        val a = song("a")
        val b = song("b")
        val created = LocalPlaylistStore.savePlaylist("Imported", listOf(a))

        assertEquals(1, LocalPlaylistStore.addSongs(created.browseId, listOf(a, b), allowDuplicates = false))
        assertEquals(listOf("a", "b"), LocalPlaylistStore.getPlaylist(created.browseId)?.songs?.map { it.videoId })

        assertEquals(1, LocalPlaylistStore.addSongs(created.browseId, listOf(a), allowDuplicates = true))
        assertEquals(listOf("a", "b", "a"), LocalPlaylistStore.getPlaylist(created.browseId)?.songs?.map { it.videoId })
    }

    @Test
    fun rapidUpwardDragWaitsForTheNewPositionsOfDuplicateTracks() {
        val entries = buildReorderEntries(listOf(song("a"), song("b"), song("c"), song("a"))).toMutableList()

        assertTrue(entries.moveVisibleEntry(3, "a#2", 2, "c"))
        assertFalse(entries.moveVisibleEntry(3, "a#2", 1, "b"))
        assertFalse(entries.moveVisibleEntry(2, "a#2", 3, "a#2"))
        assertEquals(listOf("a", "b", "a#2", "c"), entries.map { it.key })

        assertTrue(entries.moveVisibleEntry(2, "a#2", 1, "b"))
        assertTrue(entries.moveVisibleEntry(1, "a#2", 0, "a"))
        assertEquals(listOf("a#2", "a", "b", "c"), entries.map { it.key })
    }

    @Test
    fun corruptTopLevelBlobIsBackedUpBeforeNewSavesPersist() {
        val corrupt = "{\"playlists\": [not valid json"
        prefs.edit().putString("playlists_json", corrupt).commit()
        LocalPlaylistStore.initForTesting(prefs)

        assertTrue(LocalPlaylistStore.playlists.value.isEmpty())
        assertEquals(listOf(corrupt), corruptBackups().values.toList())

        val saved = LocalPlaylistStore.savePlaylist("New", listOf(song("n")))
        assertEquals("The rescue copy must survive new saves", listOf(corrupt), corruptBackups().values.toList())

        LocalPlaylistStore.initForTesting(prefs)
        assertEquals(listOf(saved.id), LocalPlaylistStore.playlists.value.map { it.id })
        assertEquals(listOf(corrupt), corruptBackups().values.toList())
    }

    @Test
    fun distinctCorruptBlobsKeepSeparateBackups() {
        val first = "first corrupt {"
        val second = "[{"
        prefs.edit().putString("playlists_json", first).commit()
        LocalPlaylistStore.initForTesting(prefs)
        assertEquals(listOf(first), corruptBackups().values.toList())

        val saved = LocalPlaylistStore.savePlaylist("Valid", listOf(song("v")))
        LocalPlaylistStore.initForTesting(prefs)
        assertEquals(saved.id, LocalPlaylistStore.playlists.value.single().id)

        prefs.edit().putString("playlists_json", second).commit()
        LocalPlaylistStore.initForTesting(prefs)
        assertEquals(setOf(first, second), corruptBackups().values.toSet())
    }

    @Test
    fun failedBackupLocksWritesUntilAReachableCopyExists() {
        val corrupt = "not valid json {"
        prefs.edit().putString("playlists_json", corrupt).commit()
        prefs.failCommits = true
        LocalPlaylistStore.initForTesting(prefs)

        assertTrue(corruptBackups().isEmpty())
        val writesAfterLoad = prefs.applyCount

        val saved = LocalPlaylistStore.savePlaylist("New", listOf(song("n")))
        LocalPlaylistStore.renamePlaylist(saved.browseId, "Renamed")
        LocalPlaylistStore.deletePlaylist(saved.browseId)

        assertEquals("Writes must be refused while the rescue copy is unsaved", corrupt, prefs.getString("playlists_json", null))
        assertEquals(writesAfterLoad, prefs.applyCount)

        prefs.failCommits = false
        LocalPlaylistStore.initForTesting(prefs)
        assertEquals(listOf(corrupt), corruptBackups().values.toList())

        val recovered = LocalPlaylistStore.savePlaylist("Recovered", listOf(song("r")))
        LocalPlaylistStore.initForTesting(prefs)
        assertEquals(listOf(recovered.id), LocalPlaylistStore.playlists.value.map { it.id })
    }

    @Test
    fun malformedPlaylistRowKeepsValidRowsAndQuarantinesRaw() {
        val raw = """
            [
              {"id":"keep","title":"Keep","songs":[{"videoId":"v1","title":"One","artist":"A"}]},
              {"id":"bad","title":"Bad","songs":"not-an-array"}
            ]
        """.trimIndent()
        prefs.edit().putString("playlists_json", raw).commit()
        LocalPlaylistStore.initForTesting(prefs)

        assertEquals(listOf("keep"), LocalPlaylistStore.playlists.value.map { it.id })
        assertEquals(listOf("v1"), LocalPlaylistStore.getPlaylist("keep")?.songs?.map { it.videoId })
        assertEquals(listOf(raw), corruptBackups().values.toList())

        // The raw rescue copy makes later writes safe even though one row was lost.
        val added = LocalPlaylistStore.savePlaylist("Added", listOf(song("n")))
        LocalPlaylistStore.initForTesting(prefs)
        assertEquals(setOf("keep", added.id), LocalPlaylistStore.playlists.value.map { it.id }.toSet())
        assertEquals(listOf(raw), corruptBackups().values.toList())
    }

    @Test
    fun backToBackSavesGetUniqueIds() {
        val ids = (1..50).map { index ->
            LocalPlaylistStore.savePlaylist("Playlist $index", listOf(song("s$index"))).id
        }

        assertEquals(50, ids.toSet().size)
        assertTrue(ids.all { it.startsWith("sp_local_") })
        LocalPlaylistStore.initForTesting(prefs)
        assertEquals(ids.toSet(), LocalPlaylistStore.playlists.value.map { it.id }.toSet())
    }

    @Test
    fun localPlaybackFieldsSurviveSaveAndReload() {
        val original = Song(
            videoId = "local-video",
            title = "Local Track",
            artist = "Local Artist",
            thumbnailUrl = "https://example.invalid/art.jpg",
            durationText = "4:01",
            artistId = "UC_lead",
            artists = listOf(
                ArtistRef("Local Artist", "UC_lead"),
                ArtistRef("Featured Artist", null),
            ),
            albumId = "MPREb_album",
            albumName = "Local Album",
            isVideo = true,
            isVideoOrigin = true,
            setVideoId = "set-video-1",
            localUri = "file:///storage/music/track.flac",
            localPath = "/storage/music/track.flac",
            trackNumber = 7,
            sourceQuality = "LOSSLESS",
            sourceHiRes = true,
            clipStartMs = 12_345L,
            clipEndMs = 98_765L,
        )

        val created = LocalPlaylistStore.savePlaylist("Local", listOf(original))
        LocalPlaylistStore.initForTesting(prefs)

        assertEquals(listOf(original), LocalPlaylistStore.getPlaylist(created.browseId)?.songs)
    }

    @Test
    fun legacyStoredSongsLoadWithSafeDefaults() {
        val raw = """
            [
              {
                "id":"legacy",
                "title":"Legacy",
                "songs":[
                  {"videoId":"v1","title":"Legacy Video","artist":"Legacy Artist","thumbnailUrl":"https://example.invalid/a.jpg","durationText":"3:00","artistId":"artist","albumId":"album","albumName":"Album","isVideo":true},
                  {"videoId":"v2","title":"Legacy Audio","artist":"Legacy Artist","thumbnailUrl":null}
                ]
              }
            ]
        """.trimIndent()
        prefs.edit().putString("playlists_json", raw).commit()
        LocalPlaylistStore.initForTesting(prefs)

        val songs = LocalPlaylistStore.getPlaylist("legacy")?.songs
        assertNotNull(songs)
        assertEquals(listOf("v1", "v2"), songs?.map { it.videoId })

        val loaded = songs!!
        val video = loaded.first()
        assertTrue(video.isVideo)
        assertTrue("Legacy video rows default to video origin", video.isVideoOrigin)
        assertTrue(video.artists.isEmpty())
        assertFalse(video.sourceHiRes)
        assertNull(video.setVideoId)
        assertNull(video.localUri)
        assertNull(video.localPath)
        assertNull(video.trackNumber)
        assertNull(video.sourceQuality)
        assertNull(video.clipStartMs)
        assertNull(video.clipEndMs)

        val audio = loaded.last()
        assertFalse(audio.isVideo)
        assertFalse(audio.isVideoOrigin)
        assertNull(audio.thumbnailUrl)
    }

    private fun corruptBackups(): Map<String, String> =
        prefs.getAll().entries.mapNotNull { (key, value) ->
            if (key.startsWith("playlists_json_corrupt_") && value is String) key to value else null
        }.toMap()

    private class FakeSharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()
        var applyCount: Int = 0
            private set
        var failCommits: Boolean = false

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = key in data
        override fun edit(): SharedPreferences.Editor = Editor(this)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        private class Editor(private val prefs: FakeSharedPreferences) : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removed = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
                if (key != null) pending[key] = values?.toSet()
                return this
            }

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }

            override fun remove(key: String?): SharedPreferences.Editor {
                if (key != null) removed += key
                return this
            }

            override fun clear(): SharedPreferences.Editor {
                clearAll = true
                return this
            }

            override fun commit(): Boolean {
                if (prefs.failCommits) return false
                apply()
                return true
            }

            override fun apply() {
                prefs.applyCount++
                if (clearAll) prefs.data.clear()
                removed.forEach { prefs.data.remove(it) }
                prefs.data.putAll(pending)
            }
        }
    }
}
