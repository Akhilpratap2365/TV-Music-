package com.music.bitchord.data.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrackActionPolicyTest {

    private fun song(
        videoId: String,
        localUri: String? = null,
        clipStartMs: Long? = null,
        clipEndMs: Long? = null,
    ) = Song(
        videoId = videoId,
        title = "Title",
        artist = "Artist",
        thumbnailUrl = null,
        localUri = localUri,
        clipStartMs = clipStartMs,
        clipEndMs = clipEndMs,
    )

    @Test
    fun onlineYouTubeTrack_requiresSignedInAndNotLocalOnly() {
        val track = song("dQw4w9WgXcQ")
        assertTrue(track.hasYouTubeIdentity())
        assertEquals(TrackMutationTarget.YOUTUBE, track.resolveMutationTarget(signedIn = true, localOnlyMode = false))
        assertEquals(TrackMutationTarget.NONE, track.resolveMutationTarget(signedIn = false, localOnlyMode = false))
        assertEquals(TrackMutationTarget.NONE, track.resolveMutationTarget(signedIn = true, localOnlyMode = true))
    }

    @Test
    fun downloadedYouTubeTrack_syncsWithYouTubeWhenOnlineSignedIn_elseFallsBackOffline() {
        val downloaded = song("dQw4w9WgXcQ", localUri = "file:///storage/emulated/0/Music/ReChord/dQw4w9WgXcQ.m4a")
        assertTrue(downloaded.hasYouTubeIdentity())
        assertEquals(TrackMutationTarget.YOUTUBE, downloaded.resolveMutationTarget(signedIn = true, localOnlyMode = false))
        assertEquals(TrackMutationTarget.OFFLINE, downloaded.resolveMutationTarget(signedIn = false, localOnlyMode = false))
        assertEquals(TrackMutationTarget.OFFLINE, downloaded.resolveMutationTarget(signedIn = true, localOnlyMode = true))
        assertEquals(TrackMutationTarget.OFFLINE, downloaded.resolveMutationTarget(signedIn = false, localOnlyMode = true))
    }

    @Test
    fun deviceLocalAndSplitCueTracks_alwaysRouteOffline() {
        val local = song("content://media/external/audio/media/42", localUri = "content://media/external/audio/media/42")
        val cue = song("file:///Music/album.flac#0:180000", localUri = "file:///Music/album.flac", clipStartMs = 0L, clipEndMs = 180_000L)
        assertFalse(local.hasYouTubeIdentity())
        assertFalse(cue.hasYouTubeIdentity())
        assertEquals(TrackMutationTarget.OFFLINE, local.resolveMutationTarget(signedIn = true, localOnlyMode = false))
        assertEquals(TrackMutationTarget.OFFLINE, cue.resolveMutationTarget(signedIn = true, localOnlyMode = false))
    }

    @Test
    fun smbAndWebDavTracks_neverRouteToYouTube() {
        val smbWithUri = song("smb:192.168.1.10/music/a.flac", localUri = "smb://192.168.1.10/music/a.flac")
        val smbNoUri = song("smb:192.168.1.10/music/a.flac", localUri = null)
        val webdavWithUri = song("webdav:https://nas.local/a.flac", localUri = "https://nas.local/a.flac")
        assertFalse(smbWithUri.hasYouTubeIdentity())
        assertFalse(smbNoUri.hasYouTubeIdentity())
        assertFalse(webdavWithUri.hasYouTubeIdentity())
        assertEquals(TrackMutationTarget.OFFLINE, smbWithUri.resolveMutationTarget(signedIn = true, localOnlyMode = false))
        assertEquals(TrackMutationTarget.NONE, smbNoUri.resolveMutationTarget(signedIn = true, localOnlyMode = false))
        assertEquals(TrackMutationTarget.OFFLINE, webdavWithUri.resolveMutationTarget(signedIn = true, localOnlyMode = false))
    }

    @Test
    fun unresolvedSpotifyPlaceholders_alwaysBlocked() {
        val pending = song(SPOTIFY_PENDING_PREFIX + "4uLU6hMCjMI75M1A2tKUQC")
        val missing = song(SPOTIFY_MISSING_PREFIX + "4uLU6hMCjMI75M1A2tKUQC")
        assertFalse(pending.hasYouTubeIdentity())
        assertFalse(missing.hasYouTubeIdentity())
        assertEquals(TrackMutationTarget.NONE, pending.resolveMutationTarget(signedIn = true, localOnlyMode = false))
        assertEquals(TrackMutationTarget.NONE, missing.resolveMutationTarget(signedIn = true, localOnlyMode = false))
    }
}
