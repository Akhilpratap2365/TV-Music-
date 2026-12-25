package com.music.bitchord.data

import android.content.SharedPreferences
import com.music.bitchord.data.model.Song
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlaylistMembershipIndexTest {

    private class InMemoryPrefs : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue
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
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) data.clear()
                removed.forEach { data.remove(it) }
                pending.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            }
        }
    }

    private fun onlineSong(videoId: String) = Song(
        videoId = videoId,
        title = "Track $videoId",
        artist = "Artist",
        thumbnailUrl = null,
    )

    private fun localSong(uri: String, clipStartMs: Long? = null, clipEndMs: Long? = null) = Song(
        videoId = "local:$uri",
        title = "Local $uri",
        artist = "Artist",
        thumbnailUrl = null,
        localUri = uri,
        clipStartMs = clipStartMs,
        clipEndMs = clipEndMs,
    )

    @Before
    fun setUp() {
        PlaylistMembershipIndex.resetForTesting()
    }

    @After
    fun tearDown() {
        PlaylistMembershipIndex.resetForTesting()
    }

    @Test
    fun excludesLikedListsAndAggregatesOnlineAndOfflineKeys() {
        val likedLocal = localSong("content://media/1")
        val userLocal = localSong("content://media/2")
        val cueTrackA = localSong("content://media/cue.flac", clipStartMs = 0L, clipEndMs = 120_000L)
        val cueTrackB = localSong("content://media/cue.flac", clipStartMs = 120_000L, clipEndMs = 240_000L)

        PlaylistMembershipIndex.setOfflinePlaylistsForTesting(
            listOf(
                OfflinePlaylist(OfflinePlaylists.LIKED_ID, "Liked songs", listOf(likedLocal)),
                OfflinePlaylist("p1", "Road Trip", listOf(userLocal, cueTrackA)),
            ),
        )
        PlaylistMembershipIndex.setOnlineSnapshotsForTesting(
            listener = "acct-1",
            browseIds = setOf(YtMusicRepository.LIKED_MUSIC, "VLPL_USER_1"),
            songsByBrowseId = mapOf(
                YtMusicRepository.LIKED_MUSIC to listOf(onlineSong("vid_liked_only")),
                "VLPL_USER_1" to listOf(onlineSong("vid_user_1")),
            ),
        )

        val keys = PlaylistMembershipIndex.memberKeys.value
        assertFalse("Offline Liked Songs must not mark songs as in a user playlist", "content://media/1" in keys)
        assertFalse("Online Liked Music (VLLM) must not mark songs as in a user playlist", "vid_liked_only" in keys)
        assertTrue("Offline user playlist track should be indexed", "content://media/2" in keys)
        assertTrue("Split .cue track A should be indexed by its clip key", OfflinePlaylists.likeKey(cueTrackA) in keys)
        assertFalse("Sibling split .cue track B must not match track A", OfflinePlaylists.likeKey(cueTrackB) in keys)
        assertTrue("Online user playlist track should be indexed", "vid_user_1" in keys)
    }

    @Test
    fun onlineUpdatesAddsDeletesAndSignOutStayConsistent() {
        PlaylistMembershipIndex.setOnlineSnapshotsForTesting(
            listener = "acct-1",
            browseIds = setOf("VLPL_1"),
            songsByBrowseId = mapOf("VLPL_1" to listOf(onlineSong("v1"))),
        )
        assertEquals(setOf("v1"), PlaylistMembershipIndex.memberKeys.value)

        PlaylistMembershipIndex.onOnlineSongsAdded("acct-1", "VLPL_1", listOf(onlineSong("v2")))
        assertEquals(setOf("v1", "v2"), PlaylistMembershipIndex.memberKeys.value)

        // Wrong listener must be ignored
        PlaylistMembershipIndex.onOnlinePlaylistSongsUpdated("acct-other", "VLPL_1", emptyList())
        assertEquals(setOf("v1", "v2"), PlaylistMembershipIndex.memberKeys.value)

        assertEquals(
            setOf("VLPL_1"),
            PlaylistMembershipIndex.onlinePlaylistsContainingAny(listOf("VLPL_1", "VLPL_2"), listOf("v2")),
        )

        PlaylistMembershipIndex.onOnlinePlaylistDeleted("VLPL_1")
        assertTrue(PlaylistMembershipIndex.memberKeys.value.isEmpty())

        // Re-populate and clear on sign-out
        PlaylistMembershipIndex.setOnlineSnapshotsForTesting(
            listener = "acct-1",
            browseIds = setOf("VLPL_1"),
            songsByBrowseId = mapOf("VLPL_1" to listOf(onlineSong("v3"))),
        )
        PlaylistMembershipIndex.clearOnline()
        assertTrue(PlaylistMembershipIndex.memberKeys.value.isEmpty())
    }

    @Test
    fun offlineDuplicatesAllowIntentionalRepeatAndRemoveOnlySingleCopy() {
        OfflinePlaylists.initForTesting(InMemoryPrefs(), asyncLoad = false)
        val song = localSong("content://media/dup_track")
        val playlist = OfflinePlaylists.create("Favorites", listOf(song))

        // Default add skips duplicates
        val skipped = OfflinePlaylists.add(listOf(playlist.id), listOf(song), allowDuplicates = false)
        assertEquals(0, skipped.added)
        assertEquals(1, skipped.alreadyThere)
        assertEquals(1, OfflinePlaylists.get(playlist.browseId)!!.songs.size)

        // Intentional duplicate add appends a second entry with distinct ordinal
        val allowed = OfflinePlaylists.add(listOf(playlist.id), listOf(song), allowDuplicates = true)
        assertEquals(1, allowed.added)
        assertEquals(0, allowed.alreadyThere)
        val withDup = OfflinePlaylists.get(playlist.browseId)!!.songs
        assertEquals(2, withDup.size)
        assertTrue(withDup[0].playlistAddedOrdinal != withDup[1].playlistAddedOrdinal)

        // Liked songs always stays deduplicated even when allowDuplicates = true
        OfflinePlaylists.add(listOf(OfflinePlaylists.LIKED_ID), listOf(song), allowDuplicates = false)
        val likedDup = OfflinePlaylists.add(listOf(OfflinePlaylists.LIKED_ID), listOf(song), allowDuplicates = true)
        assertEquals(0, likedDup.added)
        assertEquals(1, likedDup.alreadyThere)
        assertEquals(1, OfflinePlaylists.get(OfflinePlaylists.PREFIX + OfflinePlaylists.LIKED_ID)!!.songs.size)

        // Removing the second duplicate copy leaves the first copy intact
        OfflinePlaylists.remove(playlist.browseId, withDup[1])
        val remaining = OfflinePlaylists.get(playlist.browseId)!!.songs
        assertEquals(1, remaining.size)
        assertEquals(withDup[0].playlistAddedOrdinal, remaining[0].playlistAddedOrdinal)
    }

    @Test
    fun onOnlineSongRemovedUpdatesMembershipImmediately() {
        PlaylistMembershipIndex.setOnlineSnapshotsForTesting(
            listener = "acct-1",
            browseIds = setOf("VLPL_1"),
            songsByBrowseId = mapOf("VLPL_1" to listOf(onlineSong("v1"), onlineSong("v2"))),
        )
        PlaylistMembershipIndex.onOnlineSongRemoved("acct-1", "VLPL_1", "v1")
        assertEquals(setOf("v2"), PlaylistMembershipIndex.memberKeys.value)
    }
}
