package com.music.bitchord.data

import com.music.bitchord.data.model.LibraryState
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UserPlaylist
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistSnapshotCacheTest {

    @After
    fun tearDown() {
        PlaylistSnapshotCache.clearPendingMutations(null)
    }

    private val sampleSong = Song(
        videoId = "abc123",
        title = "Track One",
        artist = "Artist One",
        thumbnailUrl = "https://example.invalid/art.jpg",
    )

    @Test
    fun libraryState_roundTripsThroughSnapshotJson() {
        val snapshot = PlaylistSnapshotCache.Snapshot(
            songs = listOf(sampleSong),
            checkedAt = 123456L,
            title = "Public Playlist",
            subtitle = "Curator",
            thumbnailUrl = "https://example.invalid/cover.jpg",
            owned = false,
            library = LibraryState(playlistId = "PL12345", saved = true),
        )
        val raw = PlaylistSnapshotCache.encodeSnapshotJson("acct:prof", "VLPL12345", snapshot)
        val decoded = PlaylistSnapshotCache.decodeSnapshotJson(raw, "acct:prof", "VLPL12345")

        assertNotNull(decoded)
        assertEquals(LibraryState("PL12345", true), decoded?.library)
        assertEquals(false, decoded?.owned)
        assertEquals("Public Playlist", decoded?.title)
        assertEquals(1, decoded?.songs?.size)
    }

    @Test
    fun legacySchema1SnapshotWithoutLibraryFields_decodesCleanlyWithNullLibrary() {
        val legacyJson = """
            {
              "schema": 1,
              "listener": "acct:prof",
              "browseId": "VLPLlegacy",
              "checkedAt": 999,
              "title": "Old Playlist",
              "owned": false,
              "songs": [
                {
                  "videoId": "v1",
                  "title": "Song 1",
                  "artist": "Artist 1"
                }
              ]
            }
        """.trimIndent()

        val decoded = PlaylistSnapshotCache.decodeSnapshotJson(legacyJson, "acct:prof", "VLPLlegacy")
        assertNotNull(decoded)
        assertNull(decoded?.library)
        assertEquals("Old Playlist", decoded?.title)
        assertEquals(listOf("v1"), decoded?.songs?.map { it.videoId })
    }

    @Test
    fun libraryState_handlesUnsavedFalseRoundTrip() {
        val snapshot = PlaylistSnapshotCache.Snapshot(
            songs = listOf(sampleSong),
            checkedAt = 500L,
            library = LibraryState(playlistId = "PLunsaved", saved = false),
        )
        val raw = PlaylistSnapshotCache.encodeSnapshotJson("acct:prof", "VLPLunsaved", snapshot)
        val decoded = PlaylistSnapshotCache.decodeSnapshotJson(raw, "acct:prof", "VLPLunsaved")

        assertEquals(LibraryState("PLunsaved", false), decoded?.library)
    }

    @Test
    fun pendingLibraryOverride_takesPrecedenceOverStaleServerStateUntilCleared() {
        val optimistic = LibraryState("PLsync", saved = true)
        val staleServer = LibraryState("PLsync", saved = false)
        PlaylistSnapshotCache.setPendingLibraryState("acct:prof", "VLPLsync", optimistic)
        assertEquals(
            optimistic,
            PlaylistSnapshotCache.effectiveLibraryState("acct:prof", "VLPLsync", staleServer, null),
        )
        PlaylistSnapshotCache.clearPendingLibraryState("acct:prof", "VLPLsync", optimistic)
        assertEquals(
            staleServer,
            PlaylistSnapshotCache.effectiveLibraryState("acct:prof", "VLPLsync", staleServer, null),
        )
    }

    @Test
    fun unifiedLifecycleLedger_reconcilesCreateDeleteRenameAcrossStaleFeeds() {
        val listener = "acct:lifecycle"
        val created = UserPlaylist(playlistId = "PLnew1", title = "Road Trip", subtitle = "0 songs", thumbnailUrl = null)
        val existing = UserPlaylist(playlistId = "PLold1", title = "Old Name", subtitle = "5 songs", thumbnailUrl = null)
        val doomed = UserPlaylist(playlistId = "PLdel1", title = "Delete Me", subtitle = "2 songs", thumbnailUrl = null)

        PlaylistSnapshotCache.recordPlaylistCreated(listener, created)
        PlaylistSnapshotCache.recordPlaylistRenamed(listener, "VLPLold1", "Renamed Mix")
        PlaylistSnapshotCache.recordPlaylistDeleted(listener, "PLdel1")

        // Stale server feed omits PLnew1, still has Old Name, and still includes PLdel1.
        val reconciledLists = PlaylistSnapshotCache.reconcileUserPlaylists(listener, listOf(existing, doomed))
        assertEquals(listOf("PLnew1", "PLold1"), reconciledLists.map { it.playlistId })
        assertEquals("Renamed Mix", reconciledLists.first { it.playlistId == "PLold1" }.title)
        assertTrue(PlaylistSnapshotCache.isPlaylistPendingDeleted(listener, "VLPLdel1"))

        val staleShelf = listOf(
            ShelfItem("Old Name", "5 songs", null, null, "VLPLold1"),
            ShelfItem("Delete Me", "2 songs", null, null, "VLPLdel1"),
        )
        val reconciledShelf = PlaylistSnapshotCache.reconcileLibraryPlaylistsShelf(listener, staleShelf)
        assertEquals(listOf("VLPLnew1", "VLPLold1"), reconciledShelf.map { it.browseId })
        assertEquals("Renamed Mix", reconciledShelf.first { it.browseId == "VLPLold1" }.title)
        assertEquals("Renamed Mix", PlaylistSnapshotCache.effectiveTitle(listener, "VLPLold1", "Old Name"))

        // Removing a non-owned saved playlist from library hides it from shelves WITHOUT blocking syncs.
        val savedOther = UserPlaylist(playlistId = "PLsaved1", title = "Someone Else Mix", subtitle = "10 songs", thumbnailUrl = null)
        PlaylistSnapshotCache.recordPlaylistRemovedFromLibrary(listener, "VLPLsaved1")
        assertFalse(PlaylistSnapshotCache.isPlaylistPendingDeleted(listener, "VLPLsaved1"))
        assertTrue(PlaylistSnapshotCache.reconcileUserPlaylists(listener, listOf(savedOther)).none { it.playlistId == "PLsaved1" })

        // Account switch / clear wipes lifecycle ledger cleanly.
        PlaylistSnapshotCache.clearLifecycleForListener(listener)
        assertFalse(PlaylistSnapshotCache.isPlaylistPendingDeleted(listener, "VLPLdel1"))
        assertEquals("Old Name", PlaylistSnapshotCache.effectiveTitle(listener, "VLPLold1", "Old Name"))
    }
}
