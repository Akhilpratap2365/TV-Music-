package com.music.bitchord.data

import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YtMusicVersionResolutionTest {

    private fun panel(videoId: String, title: String, type: String, byline: String): String = """
        {
          "playlistPanelVideoRenderer": {
            "videoId": "$videoId",
            "title": { "runs": [ { "text": "$title" } ] },
            "longBylineText": { "runs": [ { "text": "$byline" } ] },
            "navigationEndpoint": { "watchEndpoint": {
              "videoId": "$videoId",
              "watchEndpointMusicSupportedConfigs": { "watchEndpointMusicConfig": { "musicVideoType": "$type" } }
            } }
          }
        }"""

    private fun pairedResponse(videoId: String, audioId: String) = Json.parseToJsonElement(
        """
        { "contents": [ { "playlistPanelVideoWrapperRenderer": {
            "primaryRenderer": ${panel(videoId, "Song (Official Video)", "MUSIC_VIDEO_TYPE_OMV", "Artist • 10M views")},
            "counterpart": [ {
                "counterpartRenderer": ${panel(audioId, "Song", "MUSIC_VIDEO_TYPE_ATV", "Artist • Album • 2024")},
                "segmentMap": { "segment": [
                  { "primaryVideoStartTimeMilliseconds": "12000",
                    "counterpartVideoStartTimeMilliseconds": "0",
                    "durationMilliseconds": "180000" }
                ] }
            } ]
        } } ] }""",
    )

    private fun unpairedResponse(videoId: String) = Json.parseToJsonElement(
        """{ "contents": [ ${panel(videoId, "User Upload", "MUSIC_VIDEO_TYPE_UGC", "Uploader • 100 views")} ] }""",
    )

    @BeforeTest
    fun setUp() {
        YtMusicRepository.clearVersionCaches()
        YtMusicRepository.isSignedInForVersionPairs = { true }
        YtMusicRepository.versionPairFetcher = { unpairedResponse(it) }
        YtMusicRepository.videoSearchFetcher = { Result.success(emptyList()) }
    }

    @AfterTest
    fun tearDown() {
        YtMusicRepository.clearVersionCaches()
        YtMusicRepository.isSignedInForVersionPairs = { Innertube.cookie != null }
        YtMusicRepository.versionPairFetcher = { Innertube.next(it) }
        YtMusicRepository.videoSearchFetcher = { YtMusicRepository.search(it, SearchFilter.VIDEOS) }
    }

    @Test
    fun resolveAudio_returnsOfficialCounterpartAndCachesTimeMap(): Unit = runBlocking {
        var calls = 0
        YtMusicRepository.versionPairFetcher = { id ->
            calls++
            pairedResponse(id, "atv1")
        }
        val video = Song("omv1", "Song (Official Video)", "Artist", null, isVideo = true)

        val resolved = YtMusicRepository.resolveAudio(video)
        val cached = YtMusicRepository.resolveAudio(video)

        assertEquals("atv1", resolved.videoId)
        assertFalse(resolved.isVideo)
        assertEquals(resolved, cached)
        assertEquals(1, calls)
        assertNotNull(YtMusicRepository.versionTimeMap("omv1", "atv1"))
        assertNotNull(YtMusicRepository.versionTimeMap("atv1", "omv1"))
    }

    @Test
    fun resolveAudio_keepsExactVideoIdWithoutSearchingWhenUnpaired(): Unit = runBlocking {
        var pairCalls = 0
        YtMusicRepository.versionPairFetcher = { id ->
            pairCalls++
            unpairedResponse(id)
        }
        val video = Song("ugc1", "Rare Cover", "Artist", null, isVideo = true)

        val first = YtMusicRepository.resolveAudio(video)
        val second = YtMusicRepository.resolveAudio(video)

        assertEquals(video, first)
        assertEquals(video, second)
        assertEquals(1, pairCalls)
        assertEquals(video, YtMusicRepository.cachedAudioVersion("ugc1"))
    }

    @Test
    fun resolveAudio_doesNotCacheSignedOutOrTransientFailure(): Unit = runBlocking {
        val video = Song("omv2", "Song (Official Video)", "Artist", null, isVideo = true)

        // Signed out: never caches, retries after sign-in.
        YtMusicRepository.isSignedInForVersionPairs = { false }
        assertEquals(video, YtMusicRepository.resolveAudio(video))
        assertNull(YtMusicRepository.cachedAudioVersion("omv2"))

        // Transient network error: never caches, retries once network recovers.
        YtMusicRepository.isSignedInForVersionPairs = { true }
        YtMusicRepository.versionPairFetcher = { throw IOException("offline") }
        assertEquals(video, YtMusicRepository.resolveAudio(video))
        assertNull(YtMusicRepository.cachedAudioVersion("omv2"))

        // Recovered: returns and caches official pair.
        YtMusicRepository.versionPairFetcher = { id -> pairedResponse(id, "atv2") }
        val resolved = YtMusicRepository.resolveAudio(video)
        assertEquals("atv2", resolved.videoId)
        assertEquals(resolved, YtMusicRepository.cachedAudioVersion("omv2"))
    }

    @Test
    fun resolveVideo_usesOfficialCounterpartFirstEvenForDownloadedYouTubeSong(): Unit = runBlocking {
        var searchCalls = 0
        YtMusicRepository.versionPairFetcher = { pairedResponse("omv3", "atv3") }
        YtMusicRepository.videoSearchFetcher = {
            searchCalls++
            Result.success(emptyList())
        }
        val downloadedAudio = Song(
            videoId = "atv3",
            title = "Song",
            artist = "Artist",
            thumbnailUrl = null,
            localUri = "content://media/external/audio/media/42",
        )

        val video = YtMusicRepository.resolveVideo(downloadedAudio)

        assertNotNull(video)
        assertEquals("omv3", video.videoId)
        assertTrue(video.isVideo)
        assertEquals(0, searchCalls)
    }

    @Test
    fun resolveVideo_cachesCleanMissWithoutNpeAndSkipsBlankArtistSearch(): Unit = runBlocking {
        var searchCalls = 0
        YtMusicRepository.versionPairFetcher = { unpairedResponse(it) }
        YtMusicRepository.videoSearchFetcher = {
            searchCalls++
            Result.success(emptyList())
        }

        // Blank artist: skips video search and does not cache (hydrating artist later can match).
        val blankArtist = Song("atv4", "Unknown Song", "", null)
        assertNull(YtMusicRepository.resolveVideo(blankArtist))
        assertEquals(0, searchCalls)
        val matchedAfterHydration = Song(
            videoId = "omv4",
            title = "Unknown Song (Official Video)",
            artist = "Hydrated Artist",
            thumbnailUrl = null,
            durationText = "3:20",
            isVideo = true,
        )
        YtMusicRepository.videoSearchFetcher = {
            searchCalls++
            Result.success(listOf(SearchResult.Track(matchedAfterHydration)))
        }
        assertEquals(
            matchedAfterHydration,
            YtMusicRepository.resolveVideo(blankArtist.copy(artist = "Hydrated Artist", durationText = "3:20")),
        )

        // Reset search fetcher to empty for clean-miss caching test.
        searchCalls = 0
        YtMusicRepository.videoSearchFetcher = {
            searchCalls++
            Result.success(emptyList())
        }

        // Known artist with no match: caches null inside wrapper (no ConcurrentHashMap NPE)
        // and does not search again on the second call.
        val knownArtist = Song("atv5", "Unique Track", "Real Artist", null, durationText = "3:20")
        assertNull(YtMusicRepository.resolveVideo(knownArtist))
        val callsAfterFirst = searchCalls
        assertTrue(callsAfterFirst > 0)
        assertNull(YtMusicRepository.resolveVideo(knownArtist))
        assertEquals(callsAfterFirst, searchCalls)
    }

    @Test
    fun resolveAudioAndVideo_handleNonYouTubeIdsAndSelfPair(): Unit = runBlocking {
        var pairCalls = 0
        var searchCalls = 0
        YtMusicRepository.versionPairFetcher = { id ->
            pairCalls++
            // Self-referencing counterpart must be ignored as None.
            pairedResponse(id, id)
        }
        val expectedLocalVideo = Song(
            videoId = "omv_local",
            title = "Local Song (Official Video)",
            artist = "Local Artist",
            thumbnailUrl = null,
            durationText = "3:10",
            isVideo = true,
        )
        YtMusicRepository.videoSearchFetcher = {
            searchCalls++
            Result.success(listOf(SearchResult.Track(expectedLocalVideo)))
        }

        // Non-YouTube IDs skip versionPairFetcher in both resolveAudio and resolveVideo.
        for (prefix in listOf("local:42", "source:tidal:1", "webdav:/a.flac")) {
            val localVideo = Song(prefix, "Local Clip", "Local Artist", null, isVideo = true)
            assertEquals(localVideo, YtMusicRepository.resolveAudio(localVideo))
            val localAudio = Song(prefix, "Local Song", "Local Artist", null, durationText = "3:10")
            assertEquals(expectedLocalVideo, YtMusicRepository.resolveVideo(localAudio))
        }
        assertEquals(0, pairCalls)
        assertTrue(searchCalls > 0)

        // Self-pair is rejected as None and cached as original video.
        val selfPairVideo = Song("self1", "Song (Official Video)", "Artist", null, isVideo = true)
        assertEquals(selfPairVideo, YtMusicRepository.resolveAudio(selfPairVideo))
        assertEquals(1, pairCalls)
        assertEquals(selfPairVideo, YtMusicRepository.cachedAudioVersion("self1"))
    }

    @Test
    fun resolveVideo_handlesTransientErrorsFailedSearchAndSignedOutMissCaching(): Unit = runBlocking {
        val expected = Song(
            videoId = "omv8",
            title = "Track Eight (Official Video)",
            artist = "Artist Eight",
            thumbnailUrl = null,
            durationText = "4:00",
            isVideo = true,
        )
        val audio8 = Song("atv8", "Track Eight", "Artist Eight", null, durationText = "4:00")

        // Transient versionPairFetcher exception followed by successful search caches match.
        YtMusicRepository.versionPairFetcher = { throw IOException("timeout") }
        YtMusicRepository.videoSearchFetcher = { Result.success(listOf(SearchResult.Track(expected))) }
        assertEquals(expected, YtMusicRepository.resolveVideo(audio8))
        assertEquals(expected, YtMusicRepository.cachedVideoVersion("atv8"))

        // Failed video search leaves miss uncached so next call retries.
        var failedSearchCalls = 0
        val audio9 = Song("atv9", "Track Nine", "Artist Nine", null, durationText = "3:30")
        YtMusicRepository.versionPairFetcher = { unpairedResponse(it) }
        YtMusicRepository.videoSearchFetcher = {
            failedSearchCalls++
            Result.failure(IOException("search offline"))
        }
        assertNull(YtMusicRepository.resolveVideo(audio9))
        val callsAfterFail = failedSearchCalls
        assertNull(YtMusicRepository.resolveVideo(audio9))
        assertTrue(failedSearchCalls > callsAfterFail)

        // Signed-out clean miss caches null until clearVersionCaches() (called on sign-in).
        var signedOutCalls = 0
        val audio10 = Song("atv10", "Track Ten", "Artist Ten", null, durationText = "3:30")
        YtMusicRepository.isSignedInForVersionPairs = { false }
        YtMusicRepository.videoSearchFetcher = {
            signedOutCalls++
            Result.success(emptyList())
        }
        assertNull(YtMusicRepository.resolveVideo(audio10))
        val callsAfterSignedOut = signedOutCalls
        assertNull(YtMusicRepository.resolveVideo(audio10))
        assertEquals(callsAfterSignedOut, signedOutCalls)
        YtMusicRepository.clearVersionCaches()
        assertNull(YtMusicRepository.resolveVideo(audio10))
        assertTrue(signedOutCalls > callsAfterSignedOut)
        // Signed-in transient official error + empty successful search must NOT cache a miss.
        var transientPairSearchCalls = 0
        val audio11 = Song("atv11", "Track Eleven", "Artist Eleven", null, durationText = "3:30")
        YtMusicRepository.isSignedInForVersionPairs = { true }
        YtMusicRepository.versionPairFetcher = { throw IOException("pair timeout") }
        YtMusicRepository.videoSearchFetcher = {
            transientPairSearchCalls++
            Result.success(emptyList())
        }
        assertNull(YtMusicRepository.resolveVideo(audio11))
        val callsAfterTransientPair = transientPairSearchCalls
        assertNull(YtMusicRepository.resolveVideo(audio11))
        assertTrue(transientPairSearchCalls > callsAfterTransientPair)
    }

    @Test
    fun clearVersionCaches_preventsStaleWriteFromInFlightLookup(): Unit = runBlocking {
        YtMusicRepository.versionPairFetcher = { id ->
            // Simulate account switch / sign-out occurring mid-request.
            YtMusicRepository.clearVersionCaches()
            pairedResponse(id, "atv_stale")
        }
        val video = Song("omv_race", "Song (Official Video)", "Artist", null, isVideo = true)

        val resolved = YtMusicRepository.resolveAudio(video)
        assertEquals("atv_stale", resolved.videoId)
        assertNull(YtMusicRepository.cachedAudioVersion("omv_race"))
        assertNull(YtMusicRepository.versionTimeMap("omv_race", "atv_stale"))

        // Also verify resolveVideo does not write a stale search result when cleared mid-search.
        val staleVideo = Song(
            videoId = "omv_search_stale",
            title = "Race Track (Official Video)",
            artist = "Race Artist",
            thumbnailUrl = null,
            durationText = "3:15",
            isVideo = true,
        )
        YtMusicRepository.versionPairFetcher = { unpairedResponse(it) }
        YtMusicRepository.videoSearchFetcher = {
            YtMusicRepository.clearVersionCaches()
            Result.success(listOf(SearchResult.Track(staleVideo)))
        }
        val raceAudio = Song("atv_race", "Race Track", "Race Artist", null, durationText = "3:15")
        assertEquals(staleVideo, YtMusicRepository.resolveVideo(raceAudio))
        assertNull(YtMusicRepository.cachedVideoVersion("atv_race"))
    }

    @Test
    fun resolveVideo_fallsBackToStrictVideoSearchWhenSignedOutWithKnownArtist(): Unit = runBlocking {
        YtMusicRepository.isSignedInForVersionPairs = { false }
        val expected = Song(
            videoId = "omv6",
            title = "Big Dawgs (Official Video)",
            artist = "Hanumankind, Kalmi",
            thumbnailUrl = null,
            durationText = "6:31",
            isVideo = true,
        )
        val unrelated = Song(
            videoId = "bad6",
            title = "Big Dawgs",
            artist = "Random Cover Band",
            thumbnailUrl = null,
            durationText = "3:11",
            isVideo = true,
        )
        YtMusicRepository.videoSearchFetcher = {
            Result.success(listOf(SearchResult.Track(unrelated), SearchResult.Track(expected)))
        }

        val audio = Song("atv6", "Big Dawgs", "Hanumankind, Kalmi", null, durationText = "3:11")
        val video = YtMusicRepository.resolveVideo(audio)

        assertEquals(expected, video)
        assertEquals(expected, YtMusicRepository.cachedVideoVersion("atv6"))
    }

    @Test
    fun clearVersionCaches_clearsAudioVideoAndTimeMaps(): Unit = runBlocking {
        YtMusicRepository.versionPairFetcher = { id -> pairedResponse(id, "atv7") }
        val video = Song("omv7", "Song (Official Video)", "Artist", null, isVideo = true)
        val audio = YtMusicRepository.resolveAudio(video)
        YtMusicRepository.rememberVideoVersion(audio.videoId, video)

        assertNotNull(YtMusicRepository.cachedAudioVersion("omv7"))
        assertNotNull(YtMusicRepository.cachedVideoVersion("atv7"))
        assertNotNull(YtMusicRepository.versionTimeMap("omv7", "atv7"))

        YtMusicRepository.clearVersionCaches()

        assertNull(YtMusicRepository.cachedAudioVersion("omv7"))
        assertNull(YtMusicRepository.cachedVideoVersion("atv7"))
        assertNull(YtMusicRepository.versionTimeMap("omv7", "atv7"))
    }
}
