package com.music.bitchord

import com.music.bitchord.data.FastAudioTagReader
import com.music.bitchord.data.LocalArtwork
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.LocalMediaRepository
import com.music.bitchord.data.LocalSafSupport
import com.music.bitchord.data.LocalStorageVolumes
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.remote.RemoteArtReader
import com.music.bitchord.data.remote.RemoteArtworkStore
import com.music.bitchord.data.settings.LocalScanFolder
import com.music.bitchord.data.smb.SmbConfig
import com.music.bitchord.data.webdav.WebDavClient
import com.music.bitchord.data.webdav.WebDavConfig
import com.music.bitchord.data.webdav.WebDavRepository
import com.music.bitchord.data.webdav.WebDavTagCache
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LocalMusicPhaseCParityTest {

    // ── Pillar C1: SAF Non-POSIX Parity ───────────────────────────────────

    @Test
    fun `LocalSafSupport classifies any non-MediaStore content URI as SAF`() {
        assertTrue(LocalSafSupport.isSafDocumentUri("content://com.android.externalstorage.documents/tree/ABCD-1234%3AMusic/document/1"))
        assertTrue(LocalSafSupport.isSafDocumentUri("content://com.vendor.usb.documents/tree/usb0/document/track.flac"))
        assertFalse(LocalSafSupport.isSafDocumentUri("content://media/external/audio/media/42"))
        assertFalse(LocalSafSupport.isSafDocumentUri("content://0@media/external/audio/media/42"))
        assertFalse(LocalSafSupport.isSafDocumentUri("content://downloads/public_downloads/99"))
        assertFalse(LocalSafSupport.isSafDocumentUri("file:///storage/emulated/0/Music/song.flac"))
        assertFalse(LocalSafSupport.isSafDocumentUri("https://cloud.example.com/song.flac"))
        assertFalse(LocalSafSupport.isSafDocumentUri(""))
        assertFalse(LocalSafSupport.isSafDocumentUri(null))
    }

    @Test
    fun `LocalSafSupport preserves SAF sidecar covers from localcover URLs`() {
        val coverUri = "content://com.vendor.usb.documents/tree/usb0/document/cover.jpg"
        val encodedRev = encodePart("r3:1700000000:123456:cover.jpg:1700000000:8192")
        val encodedCover = encodePart(coverUri)
        val encodedEmbedded = encodePart("embedded:content://com.vendor.usb.documents/tree/usb0/document/track.flac|path:/saf/USB/Album/track.flac")
        val url = "${LocalArtwork.PREFIX}$encodedRev|$encodedCover|$encodedEmbedded"

        val extracted = LocalSafSupport.extractSidecarCoversFromUrl(url)
        assertEquals(1, extracted.size)
        assertEquals(coverUri, extracted[0].source)
        assertEquals("cover.jpg:1700000000:8192", extracted[0].signature)
    }

    @Test
    fun `LocalStorageVolumes detects unmounted OEM USB and SD roots without flagging internal storage`() {
        assertFalse(LocalStorageVolumes.isPathOnUnmountedExternalVolume("/storage/emulated/0/Music/track.flac"))
        assertFalse(LocalStorageVolumes.isPathOnUnmountedExternalVolume("/storage/self/primary/track.flac"))
        assertFalse(LocalStorageVolumes.isPathOnUnmountedExternalVolume(null))
        // Non-existent OEM external mount paths are unreadable and treated as unmounted external volumes.
        assertTrue(LocalStorageVolumes.isPathOnUnmountedExternalVolume("/storage/DEAD-BEEF/Music/track.flac"))
        assertTrue(LocalStorageVolumes.isPathOnUnmountedExternalVolume("/mnt/usb/drive0/Music/track.flac"))
        assertTrue(LocalStorageVolumes.isPathOnUnmountedExternalVolume("/udisk0/Music/track.flac"))
        assertTrue(LocalStorageVolumes.isPathOnUnmountedExternalVolume("/mnt/usbhost1/Music/track.flac"))
    }

    @Test
    fun `LocalGroups keeps non-POSIX SAF virtual roots intact in folder tree and breadcrumbs`() {
        val songA = Song(
            videoId = "saf-1",
            title = "Track One",
            thumbnailUrl = null,
            artist = "Artist A",
            albumName = "Album A",
            localUri = "content://com.vendor.usb.documents/tree/usb0/document/1",
            localPath = "/saf/MyUSB/Artist A/Album A/01.flac",
            fromAutoplay = false,
        )
        val songB = Song(
            videoId = "saf-2",
            title = "Track Two",
            thumbnailUrl = null,
            artist = "Artist B",
            albumName = "Album B",
            localUri = "content://com.vendor.usb.documents/tree/usb0/document/2",
            localPath = "/saf/MyUSB/Artist B/Album B/02.flac",
            fromAutoplay = false,
        )

        val roots = LocalGroups.folderRootsOf("local:all", listOf(songA, songB))
        assertEquals(2, roots.size)
        assertEquals(listOf("Artist A", "Artist B"), roots.map { it.title })

        val tree = LocalGroups.folderTreeOf("local:all", "/saf/MyUSB/Artist A/Album A", listOf(songA, songB))
        assertEquals(
            listOf(
                "/saf/MyUSB" to "MyUSB",
                "/saf/MyUSB/Artist A" to "Artist A",
                "/saf/MyUSB/Artist A/Album A" to "Album A",
            ),
            tree.breadcrumbs,
        )
        assertEquals(1, tree.directSongs.size)
    }

    @Test
    fun `LocalMediaRepository supports non-POSIX SAF folder normalization and exclusion`() {
        val parentSaf = LocalScanFolder(
            id = "content://com.vendor.usb.documents/tree/usb_root",
            label = "MyUSB",
            isTreeUri = true,
            includeSubfolders = true,
        )
        val childExcluded = LocalScanFolder(
            id = "/saf/MyUSB/Podcasts",
            label = "Podcasts",
            isTreeUri = false,
            includeSubfolders = true,
        )

        assertTrue(LocalMediaRepository.isPathInFolder("/saf/MyUSB/Jazz/track.flac", parentSaf))
        assertTrue(LocalMediaRepository.isPathExcluded("/saf/MyUSB/Podcasts/ep1.mp3", listOf(childExcluded)))
        assertFalse(LocalMediaRepository.isPathExcluded("/saf/MyUSB/Jazz/track.flac", listOf(childExcluded)))
        assertEquals(1, LocalMediaRepository.normalizeScanFolders(listOf(parentSaf, childExcluded)).size)
    }

    // ── Pillar C3: WebDAV Tag Reading, Caching & Remote Art Parity ────────

    @Test
    fun `WebDavConfig audioExtensions matches SmbConfig lossless parity`() {
        assertEquals(SmbConfig.audioExtensions, WebDavConfig.audioExtensions)
        for (ext in listOf("oga", "dsf", "dff", "wv", "ape", "alac")) {
            assertTrue("Expected WebDavConfig to support .$ext", WebDavConfig.isAudioFile("track.$ext"))
        }
    }

    @Test
    fun `WebDavClient parseMultistatus extracts content length, last modified, and etag`() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:">
              <d:response>
                <d:href>/Music/01%20-%20Demo.flac</d:href>
                <d:propstat>
                  <d:prop>
                    <d:displayname>01 - Demo.flac</d:displayname>
                    <d:resourcetype/>
                    <d:getcontenttype>audio/flac</d:getcontenttype>
                    <d:getcontentlength>34567890</d:getcontentlength>
                    <d:getlastmodified>Tue, 15 Nov 2022 12:45:26 GMT</d:getlastmodified>
                    <d:getetag>"abc-123"</d:getetag>
                  </d:prop>
                </d:propstat>
              </d:response>
            </d:multistatus>
        """.trimIndent()

        val entries = WebDavClient.parseMultistatus(xml, "https://cloud.example.com/Music")
        assertEquals(1, entries.size)
        val entry = entries.first()
        assertEquals(34567890L, entry.sizeBytes)
        assertTrue(entry.lastModifiedMs > 0L)
        assertEquals("\"abc-123\"", entry.etag)
    }

    @Test
    fun `WebDavClient readHeader supports 206, truncates 200 to maxBytes, and throws on error`(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val fileUrl = server.url("/Music/track.flac").toString()

            // 1. 206 Partial Content
            server.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .setBody(Buffer().write(ByteArray(256) { (it % 127).toByte() })),
            )
            val part = WebDavClient.readHeader(fileUrl, "", "", maxBytes = 256)
            assertEquals(256, part.size)
            assertEquals("bytes=0-255", server.takeRequest().getHeader("Range"))

            // 2. 200 OK fallback (server ignores Range and streams 4096 bytes) -> capped to maxBytes
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(Buffer().write(ByteArray(4096) { 0x5A })),
            )
            val capped = WebDavClient.readHeader(fileUrl, "", "", maxBytes = 128)
            assertEquals(128, capped.size)
            server.takeRequest()

            // 3. HTTP 500 throws (never silently returns empty bytes to poison cache)
            server.enqueue(MockResponse().setResponseCode(500))
            val failed = runCatching { WebDavClient.readHeader(fileUrl, "", "", maxBytes = 128) }
            assertTrue(failed.isFailure)
            server.takeRequest()

            // 4. HTTP 200 text/html captive portal throws (never cached as untagged)
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody("<html><body>Login required</body></html>"),
            )
            val htmlFailed = runCatching { WebDavClient.readHeader(fileUrl, "", "", maxBytes = 128) }
            assertTrue(htmlFailed.isFailure)
            server.takeRequest()

            // 5. HTTP 416 on empty file returns empty ByteArray cleanly
            server.enqueue(MockResponse().setResponseCode(416))
            assertEquals(0, WebDavClient.readHeader(fileUrl, "", "", maxBytes = 128).size)
            server.takeRequest()
            Unit
        }
    }

    @Test
    fun `WebDavRepository parses FLAC headers, caches by etag, invalidates on change, and never caches 503`(): Unit = runBlocking {
        val tempCache = File.createTempFile("webdav-tag-cache-test-", ".json")
        tempCache.delete()
        WebDavTagCache.resetForTest(tempCache)
        try {
            val flacBytes = buildSyntheticHiResFlac(
                title = "Neon Skyline",
                artist = "Synth Pilot",
                album = "Midnight Drive",
                albumArtist = "Synth Pilot",
                trackNumber = 3,
                genre = "Electronic",
                year = "2024",
                replayGainTrack = "-6.5 dB",
            )
            MockWebServer().use { server ->
                server.start()
                val baseUrl = server.url("/Music").toString().trimEnd('/')

                fun propfindResponse(etag: String): MockResponse = MockResponse()
                    .setResponseCode(207)
                    .setBody(
                        """
                        <?xml version="1.0" encoding="utf-8"?>
                        <d:multistatus xmlns:d="DAV:">
                          <d:response>
                            <d:href>/Music/</d:href>
                            <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
                          </d:response>
                          <d:response>
                            <d:href>/Music/03%20-%20RawFile.flac</d:href>
                            <d:propstat>
                              <d:prop>
                                <d:displayname>03 - RawFile.flac</d:displayname>
                                <d:resourcetype/>
                                <d:getcontentlength>${flacBytes.size}</d:getcontentlength>
                                <d:getlastmodified>Tue, 15 Nov 2022 12:45:26 GMT</d:getlastmodified>
                                <d:getetag>$etag</d:getetag>
                              </d:prop>
                            </d:propstat>
                          </d:response>
                        </d:multistatus>
                        """.trimIndent(),
                    )

                // Pass 1: Transient 503 during header GET -> falls back to path metadata and does NOT cache.
                server.enqueue(propfindResponse("\"v1\""))
                server.enqueue(MockResponse().setResponseCode(503))
                val fallbackSongs = WebDavRepository.getSongsFrom(baseUrl, "", "")
                assertEquals(1, fallbackSongs.size)
                assertEquals("RawFile", fallbackSongs[0].title)
                assertNull(fallbackSongs[0].localSampleRateHz)
                assertEquals(2, server.requestCount)

                // Pass 2: Server recovers -> header read runs (not poisoned by 503), parses Hi-Res FLAC tags & caches.
                server.enqueue(propfindResponse("\"v1\""))
                server.enqueue(MockResponse().setResponseCode(206).setBody(Buffer().write(flacBytes)))
                val parsedSongs = WebDavRepository.getSongsFrom(baseUrl, "", "")
                assertEquals(1, parsedSongs.size)
                val song = parsedSongs[0]
                assertEquals("Neon Skyline", song.title)
                assertEquals("Synth Pilot", song.artist)
                assertEquals("Midnight Drive", song.albumName)
                assertEquals(3, song.trackNumber)
                assertEquals("Electronic", song.localGenre)
                assertEquals(2024, song.localYear)
                assertEquals(96_000, song.localSampleRateHz)
                assertEquals(24, song.localBitsPerSample)
                assertEquals(2, song.localChannels)
                assertTrue(song.sourceHiRes)
                assertEquals(-6.5f, song.localReplayGainTrackDb ?: 0f, 0.01f)
                assertEquals(4, server.requestCount)

                // Pass 3: Same ETag after trimMemory() -> reloads from disk cache with ZERO GET requests (only PROPFIND).
                WebDavTagCache.trimMemory()
                server.enqueue(propfindResponse("\"v1\""))
                val cachedSongs = WebDavRepository.getSongsFrom(baseUrl, "", "")
                assertEquals(1, cachedSongs.size)
                assertEquals("Neon Skyline", cachedSongs[0].title)
                assertEquals(5, server.requestCount)

                // Pass 4: New ETag -> cache invalidated -> performs fresh GET.
                val updatedFlac = buildSyntheticHiResFlac(
                    title = "Neon Skyline (Remaster)",
                    artist = "Synth Pilot",
                    album = "Midnight Drive",
                    albumArtist = "Synth Pilot",
                    trackNumber = 3,
                    genre = "Electronic",
                    year = "2025",
                    replayGainTrack = "-5.0 dB",
                )
                server.enqueue(propfindResponse("\"v2\""))
                server.enqueue(MockResponse().setResponseCode(206).setBody(Buffer().write(updatedFlac)))
                val updatedSongs = WebDavRepository.getSongsFrom(baseUrl, "", "")
                assertEquals("Neon Skyline (Remaster)", updatedSongs[0].title)
                assertEquals(2025, updatedSongs[0].localYear)
                assertEquals(7, server.requestCount)
            }
        } finally {
            WebDavTagCache.resetForTest(null)
            tempCache.delete()
        }
    }

    @Test
    fun `RemoteArtReader distinguishes Absent from Failed and RemoteArtworkStore never caches Failed`(): Unit = runBlocking {
        RemoteArtworkStore.resetForTesting()
        try {
            MockWebServer().use { server ->
                server.start()
                val flacUrl = server.url("/no-art.flac").toString()
                val errUrl = server.url("/offline.flac").toString()

                val flacWithoutArt = buildSyntheticHiResFlac(
                    title = "No Art",
                    artist = "Artist",
                    album = "Album",
                    albumArtist = "Artist",
                    trackNumber = 1,
                    genre = "Rock",
                    year = "2023",
                    replayGainTrack = null,
                )
                server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                    override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                        if (request.path == "/offline.flac") return MockResponse().setResponseCode(500)
                        if (request.path == "/no-range.flac") {
                            // Server ignores Range and answers 200 OK on every request.
                            return MockResponse().setResponseCode(200).setBody(Buffer().write(flacWithoutArt))
                        }
                        val range = request.getHeader("Range")?.removePrefix("bytes=").orEmpty()
                        val start = range.substringBefore('-').toIntOrNull() ?: 0
                        val end = (range.substringAfter('-', "").toIntOrNull() ?: (flacWithoutArt.size - 1))
                            .coerceAtMost(flacWithoutArt.size - 1)
                        val slice = if (start in 0..end) flacWithoutArt.copyOfRange(start, end + 1) else ByteArray(0)
                        return MockResponse()
                            .setResponseCode(206)
                            .addHeader("Content-Range", "bytes $start-$end/${flacWithoutArt.size}")
                            .setBody(Buffer().write(slice))
                    }
                }
                assertEquals(RemoteArtReader.PictureResult.Absent, RemoteArtReader.fetchPicture(flacUrl, isSmb = false))
                assertEquals(RemoteArtReader.PictureResult.Failed, RemoteArtReader.fetchPicture(errUrl, isSmb = false))
                val noRangeUrl = server.url("/no-range.flac").toString()
                assertEquals(RemoteArtReader.PictureResult.Failed, RemoteArtReader.fetchPicture(noRangeUrl, isSmb = false))
            }

            // Bounded negative cache records Absent and clears on trimMemory()
            RemoteArtworkStore.markAbsentForTesting("webdav:https://cloud.example.com/no-art.flac")
            assertTrue(RemoteArtworkStore.isKnownAbsentForTesting("webdav:https://cloud.example.com/no-art.flac"))
            assertEquals(1, RemoteArtworkStore.absentSizeForTesting())
            RemoteArtworkStore.trimMemory()
            assertFalse(RemoteArtworkStore.isKnownAbsentForTesting("webdav:https://cloud.example.com/no-art.flac"))
            assertEquals(0, RemoteArtworkStore.absentSizeForTesting())
        } finally {
            RemoteArtworkStore.resetForTesting()
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private fun encodePart(raw: String): String =
        URLEncoder.encode(raw, "UTF-8").replace("+", "%20")

    /** Builds a minimal valid 24-bit/96kHz stereo FLAC header with Vorbis comments and zero picture blocks. */
    private fun buildSyntheticHiResFlac(
        title: String,
        artist: String,
        album: String,
        albumArtist: String,
        trackNumber: Int,
        genre: String,
        year: String,
        replayGainTrack: String?,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.US_ASCII))

        // STREAMINFO (type 0, not last, 34 bytes)
        val streamInfo = ByteArray(34)
        // Bytes 10..17 pack: sampleRate (20 bits) | (channels-1) (3 bits) | (bps-1) (5 bits) | totalSamples (36 bits)
        val sampleRate = 96_000L
        val channels = 2L
        val bps = 24L
        val totalSamples = 96_000L * 180L // 3:00
        val packed = (sampleRate shl 44) or ((channels - 1L) shl 41) or ((bps - 1L) shl 36) or totalSamples
        val bb = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(packed).array()
        System.arraycopy(bb, 0, streamInfo, 10, 8)
        out.write(0x00) // isLast=0, type=0
        out.write((streamInfo.size ushr 16) and 0xFF)
        out.write((streamInfo.size ushr 8) and 0xFF)
        out.write(streamInfo.size and 0xFF)
        out.write(streamInfo)

        // VORBIS_COMMENT (type 4, last=1)
        val comments = mutableListOf(
            "TITLE=$title",
            "ARTIST=$artist",
            "ALBUM=$album",
            "ALBUMARTIST=$albumArtist",
            "TRACKNUMBER=$trackNumber",
            "GENRE=$genre",
            "DATE=$year",
        )
        if (replayGainTrack != null) comments += "REPLAYGAIN_TRACK_GAIN=$replayGainTrack"
        val vc = ByteArrayOutputStream()
        fun writeLe32(v: Int) {
            vc.write(v and 0xFF)
            vc.write((v ushr 8) and 0xFF)
            vc.write((v ushr 16) and 0xFF)
            vc.write((v ushr 24) and 0xFF)
        }
        val vendor = "rechord-test".toByteArray(Charsets.UTF_8)
        writeLe32(vendor.size)
        vc.write(vendor)
        writeLe32(comments.size)
        for (c in comments) {
            val bytes = c.toByteArray(Charsets.UTF_8)
            writeLe32(bytes.size)
            vc.write(bytes)
        }
        val vcBytes = vc.toByteArray()
        out.write(0x84) // isLast=1, type=4
        out.write((vcBytes.size ushr 16) and 0xFF)
        out.write((vcBytes.size ushr 8) and 0xFF)
        out.write(vcBytes.size and 0xFF)
        out.write(vcBytes)
        return out.toByteArray()
    }
}
