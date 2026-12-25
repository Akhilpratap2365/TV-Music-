package com.music.bitchord

import android.content.Context
import android.content.ContextWrapper
import com.music.bitchord.data.LocalArtworkDecoration
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.data.remote.EmbeddedArt
import com.music.bitchord.data.remote.RemoteArtReader
import com.music.bitchord.data.remote.RemoteArtwork
import com.music.bitchord.data.remote.RemoteArtworkStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedArtworkFallbackTest {

    @After
    fun tearDown() {
        RemoteArtworkStore.resetForTesting()
    }

    // ── Pillar 1: RemoteArtwork & LocalArtworkDecoration fallback ────────

    @Test
    fun `RemoteArtwork pick deprioritizes back and booklet scans below regular images and prefers cover`() {
        val urls = listOf(
            "smb://nas/Music/Album/back.jpg",
            "smb://nas/Music/Album/booklet_01.jpg",
            "smb://nas/Music/Album/cd1.png",
            "smb://nas/Music/Album/00_sleeve.jpg",
        )
        assertEquals("smb://nas/Music/Album/00_sleeve.jpg", RemoteArtwork.pick(urls))

        val withPreferred = urls + "smb://nas/Music/Album/cover_back.jpg" + "smb://nas/Music/Album/front.jpg"
        assertEquals("smb://nas/Music/Album/front.jpg", RemoteArtwork.pick(withPreferred))

        // Only discouraged images present -> still returns one rather than nothing.
        assertEquals(
            "smb://nas/Music/Album/back.jpg",
            RemoteArtwork.pick(listOf("smb://nas/Music/Album/back.jpg")),
        )
    }

    @Test
    fun `RemoteArtwork pickForTrack inherits parent cover for multi-disc folders and artwork subfolders`() {
        val albumRoot = "music/bfmv/the poison (20th anniversary edition) (2024) [flac 24]"
        val artByDir = mapOf(
            albumRoot to listOf("smb://nas/$albumRoot/cover.jpg"),
            "music/other/album/artwork" to listOf("smb://nas/music/other/album/artwork/folder.jpg"),
            "music/artist/discography" to listOf("smb://nas/music/artist/discography/artist.jpg"),
        )

        // Multi-disc subfolders inherit parent cover.jpg (including URL-encoded WebDAV paths & variants).
        assertEquals(
            "smb://nas/$albumRoot/cover.jpg",
            RemoteArtwork.pickForTrack("$albumRoot/cd 01", artByDir),
        )
        assertEquals(
            "smb://nas/$albumRoot/cover.jpg",
            RemoteArtwork.pickForTrack("$albumRoot/CD%2002", artByDir),
        )
        assertEquals(
            "smb://nas/$albumRoot/cover.jpg",
            RemoteArtwork.pickForTrack("$albumRoot/Disc 3 - Bonus", artByDir),
        )
        assertEquals(
            "smb://nas/$albumRoot/cover.jpg",
            RemoteArtwork.pickForTrack("$albumRoot/Disk_01", artByDir),
        )

        // Direct artwork subfolder lookup (and parent artwork subfolder for multi-disc).
        assertEquals(
            "smb://nas/music/other/album/artwork/folder.jpg",
            RemoteArtwork.pickForTrack("music/other/album", artByDir),
        )
        assertEquals(
            "smb://nas/music/other/album/artwork/folder.jpg",
            RemoteArtwork.pickForTrack("music/other/album/CD 1", artByDir),
        )

        // Non-disc subfolder MUST NOT walk up into an unrelated parent folder.
        assertNull(RemoteArtwork.pickForTrack("music/artist/discography/SomeAlbum", artByDir))
        assertFalse(LocalArtworkDecoration.isDiscSubfolderName("Discography"))
        assertFalse(LocalArtworkDecoration.isDiscSubfolderName("CD100"))
        assertFalse(LocalArtworkDecoration.isDiscSubfolderName("Disc 1 Hits"))
        assertFalse(LocalArtworkDecoration.isDiscSubfolderName("CD 3 Doors Down"))
    }

    @Test
    fun `LocalArtworkDecoration scans artwork subfolders and parent covers for multi-disc local albums`() {
        val root = Files.createTempDirectory("rechord_multidisc_art").toFile()
        try {
            val albumDir = File(root, "The Poison").apply { mkdirs() }
            val cd1 = File(albumDir, "CD 01").apply { mkdirs() }
            val cd2 = File(albumDir, "CD 02").apply { mkdirs() }
            val cover = File(albumDir, "cover.jpg").apply { writeBytes(jpegSample) }

            val cd1Covers = LocalArtworkDecoration.scanDirectoryCoversWithFallback(cd1)
            val cd2Covers = LocalArtworkDecoration.scanDirectoryCoversWithFallback(cd2)
            assertEquals(1, cd1Covers.size)
            assertEquals("file:${cover.path}", cd1Covers.first().source)
            assertEquals("file:${cover.path}", cd2Covers.first().source)

            // Artwork subfolder inside a regular album.
            val subAlbum = File(root, "Another Album").apply { mkdirs() }
            val artSub = File(subAlbum, "Artwork").apply { mkdirs() }
            val subCover = File(artSub, "front.png").apply { writeBytes(pngSample) }
            val subCovers = LocalArtworkDecoration.scanDirectoryCoversWithFallback(subAlbum)
            assertEquals(1, subCovers.size)
            assertEquals("file:${subCover.path}", subCovers.first().source)

            // Storage root guard prevents walking up into /storage/emulated/0 or /storage/<uuid>.
            assertTrue(LocalArtworkDecoration.isStorageRootPath("/storage/emulated/0"))
            assertTrue(LocalArtworkDecoration.isStorageRootPath("/storage/1234-5678"))
            assertTrue(LocalArtworkDecoration.isStorageRootPath("/mnt/media_rw/ABCD-1234"))
            assertFalse(LocalArtworkDecoration.isStorageRootPath("/storage/emulated/0/Music/Album"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `artworkAt preserves localcover file content and smb paths containing wN-hN`() {
        val localCover = "localcover:r4:1:2|file%3A%2Fmusic%2Fcover_w1000-h1000.jpg"
        val smbCover = "smb://nas/share/Album/cover_w1200-h1200.jpg"
        assertEquals(localCover, localCover.artworkAt(160))
        assertEquals(smbCover, smbCover.artworkAt(160))
    }

    // ── Pillar 2: RemoteArtworkStore sibling-track fallback ──────────────

    @Test
    fun `RemoteArtworkStore resolveGroupArt falls back to sibling track and hits memory on repeat`(): Unit = runBlocking {
        RemoteArtworkStore.resetForTesting()
        val cacheDir = Files.createTempDirectory("rechord_remote_art_group").toFile()
        try {
            val fakeContext = fakeCacheContext(cacheDir)
            val calls = AtomicInteger(0)
            RemoteArtworkStore.pictureFetcher = { url, _ ->
                calls.incrementAndGet()
                when {
                    url.endsWith("01.flac") -> RemoteArtReader.PictureResult.Absent
                    url.endsWith("02.flac") -> RemoteArtReader.PictureResult.Failed
                    url.endsWith("03.flac") -> RemoteArtReader.PictureResult.Found(
                        EmbeddedArt.Picture(jpegSample, "image/jpeg"),
                    )
                    else -> RemoteArtReader.PictureResult.Absent
                }
            }

            val s1 = remoteSong("smb://nas/share/Album/CD 01/01.flac")
            val s2 = remoteSong("smb://nas/share/Album/CD 02/02.flac")
            val s3 = remoteSong("smb://nas/share/Album/CD 03/03.flac")
            val group = listOf(s1, s2, s3)

            val firstResult = RemoteArtworkStore.resolveGroupArt(fakeContext, group)
            assertNotNull(firstResult)
            assertTrue(firstResult!!.startsWith("file:"))
            assertEquals(3, calls.get())
            // Absent was cached for s1; Failed was NOT cached for s2.
            assertTrue(RemoteArtworkStore.isKnownAbsentForTesting("${s1.videoId}:1024"))
            assertFalse(RemoteArtworkStore.isKnownAbsentForTesting("${s2.videoId}:1024"))

            // Synchronous Frame-0 memory peek succeeds immediately with zero extra fetches.
            assertEquals(firstResult, RemoteArtworkStore.peekGroupArtMemory(group))
            val secondResult = RemoteArtworkStore.resolveGroupArt(fakeContext, group)
            assertEquals(firstResult, secondResult)
            assertEquals(3, calls.get())
        } finally {
            RemoteArtworkStore.resetForTesting()
            cacheDir.deleteRecursively()
        }
    }

    // ── Pillar 3: Expanded EmbeddedArt container formats ─────────────────

    @Test
    fun `EmbeddedArt extracts DSF trailing ID3v2 without reading audio payload`() {
        val id3Tag = id3v23Apic("image/jpeg", jpegSample)
        val audioOffset = 28L
        val audioSize = 2_000_000L
        val metadataOffset = audioOffset + audioSize
        val totalSize = metadataOffset + id3Tag.size

        val dsfHeader = "DSD ".toByteArray() +
            u64le(28L) +
            u64le(totalSize) +
            u64le(metadataOffset)

        val reader = SparseAudioGuardReader(
            size = totalSize,
            forbiddenRange = audioOffset until metadataOffset,
            segments = listOf(0L to dsfHeader, metadataOffset to id3Tag),
        )
        val pic = EmbeddedArt.extract(reader)
        assertNotNull(pic)
        assertEquals("image/jpeg", pic?.mime)
        assertTrue(pic?.bytes?.contentEquals(jpegSample) == true)
        assertFalse(reader.touchedForbiddenAudio)
    }

    @Test
    fun `EmbeddedArt extracts DFF ID3 chunk without reading DSD audio chunk`() {
        val id3Tag = id3v23Apic("image/png", pngSample)
        val dsdChunkOffset = 16L
        val dsdPayloadSize = 4_000_000L
        val dsdHeader = "DSD ".toByteArray() + u64be(dsdPayloadSize)
        val id3ChunkOffset = dsdChunkOffset + 12L + dsdPayloadSize
        val id3Chunk = "ID3 ".toByteArray() + u64be(id3Tag.size.toLong()) + id3Tag
        val totalSize = id3ChunkOffset + id3Chunk.size
        val frm8Header = "FRM8".toByteArray() + u64be(totalSize - 12L) + "DSD ".toByteArray()

        val reader = SparseAudioGuardReader(
            size = totalSize,
            forbiddenRange = (dsdChunkOffset + 12L) until id3ChunkOffset,
            segments = listOf(
                0L to frm8Header,
                dsdChunkOffset to dsdHeader,
                id3ChunkOffset to id3Chunk,
            ),
        )
        val pic = EmbeddedArt.extract(reader)
        assertNotNull(pic)
        assertEquals("image/png", pic?.mime)
        assertTrue(pic?.bytes?.contentEquals(pngSample) == true)
        assertFalse(reader.touchedForbiddenAudio)
    }

    @Test
    fun `EmbeddedArt extracts WAV trailing id3 chunk while skipping large data chunk`() {
        val id3Tag = id3v23Apic("image/jpeg", jpegSample)
        val fmtChunk = "fmt ".toByteArray() + u32le(16) + ByteArray(16)
        val dataChunkOffset = 12L + fmtChunk.size
        val dataPayloadSize = 5_000_001L // odd length verifies even-byte RIFF padding!
        val dataHeader = "data".toByteArray() + u32le(dataPayloadSize.toInt())
        val id3ChunkOffset = dataChunkOffset + 8L + dataPayloadSize + 1L
        val id3Chunk = "id3 ".toByteArray() + u32le(id3Tag.size) + id3Tag
        val totalSize = id3ChunkOffset + id3Chunk.size
        val riffHeader = "RIFF".toByteArray() + u32le((totalSize - 8L).toInt()) + "WAVE".toByteArray()

        val reader = SparseAudioGuardReader(
            size = totalSize,
            forbiddenRange = (dataChunkOffset + 8L) until id3ChunkOffset,
            segments = listOf(
                0L to (riffHeader + fmtChunk),
                dataChunkOffset to dataHeader,
                id3ChunkOffset to id3Chunk,
            ),
        )
        val pic = EmbeddedArt.extract(reader)
        assertNotNull(pic)
        assertEquals("image/jpeg", pic?.mime)
        assertTrue(pic?.bytes?.contentEquals(jpegSample) == true)
        assertFalse(reader.touchedForbiddenAudio)
    }

    @Test
    fun `EmbeddedArt extracts AIFF ID3 chunk while skipping SSND audio chunk`() {
        val id3Tag = id3v23Apic("image/png", pngSample)
        val commChunk = "COMM".toByteArray() + u32be(18) + ByteArray(18)
        val ssndOffset = 12L + commChunk.size
        val ssndSize = 3_000_000L
        val ssndHeader = "SSND".toByteArray() + u32be(ssndSize.toInt())
        val id3Offset = ssndOffset + 8L + ssndSize
        val id3Chunk = "ID3 ".toByteArray() + u32be(id3Tag.size) + id3Tag
        val totalSize = id3Offset + id3Chunk.size
        val formHeader = "FORM".toByteArray() + u32be((totalSize - 8L).toInt()) + "AIFF".toByteArray()

        val reader = SparseAudioGuardReader(
            size = totalSize,
            forbiddenRange = (ssndOffset + 8L) until id3Offset,
            segments = listOf(
                0L to (formHeader + commChunk),
                ssndOffset to ssndHeader,
                id3Offset to id3Chunk,
            ),
        )
        val pic = EmbeddedArt.extract(reader)
        assertNotNull(pic)
        assertEquals("image/png", pic?.mime)
        assertTrue(pic?.bytes?.contentEquals(pngSample) == true)
        assertFalse(reader.touchedForbiddenAudio)
    }

    @Test
    fun `EmbeddedArt extracts WavPack and Monkey Audio APEv2 binary cover art with trailing ID3v1`() {
        for (magic in listOf("wvpk", "MAC ")) {
            val apeBody = ByteArrayOutputStream().apply {
                // Text item first (flags = 0 -> UTF-8 text)
                val titleVal = "Track One".toByteArray()
                write(u32le(titleVal.size))
                write(u32le(0))
                write("Title\u0000".toByteArray())
                write(titleVal)
                // Binary cover art item (flags = 2 -> (flags ushr 1) and 3 == 1)
                val coverVal = "cover.png\u0000".toByteArray() + pngSample
                write(u32le(coverVal.size))
                write(u32le(2))
                write("Cover Art (Front)\u0000".toByteArray())
                write(coverVal)
            }.toByteArray()

            val tagSize = apeBody.size + 32
            val apeFooter = "APETAGEX".toByteArray() +
                u32le(2000) +
                u32le(tagSize) +
                u32le(2) +
                u32le(0) +
                ByteArray(8)
            val id3v1 = "TAG".toByteArray() + ByteArray(125)

            val header = magic.toByteArray() + ByteArray(28)
            val audioSize = 2_000_000L
            val apeStart = header.size.toLong() + audioSize
            val totalSize = apeStart + apeBody.size + apeFooter.size + id3v1.size

            val reader = SparseAudioGuardReader(
                size = totalSize,
                forbiddenRange = header.size.toLong() until apeStart,
                segments = listOf(
                    0L to header,
                    apeStart to (apeBody + apeFooter + id3v1),
                ),
            )
            val pic = EmbeddedArt.extract(reader)
            assertNotNull("Expected cover for $magic", pic)
            assertEquals("image/png", pic?.mime)
            assertTrue(pic?.bytes?.contentEquals(pngSample) == true)
            assertFalse("Audio bytes should not be read for $magic", reader.touchedForbiddenAudio)
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private val jpegSample = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
    private val pngSample = byteArrayOf(0x89.toByte(), 0x50.toByte(), 0x4E.toByte(), 0x47.toByte(), 5, 6, 7, 8)

    private fun remoteSong(url: String) = Song(
        videoId = "smb:$url",
        title = url.substringAfterLast('/'),
        artist = "Artist",
        albumName = "Album",
        thumbnailUrl = null,
        localUri = url,
        localFileSizeBytes = 1024L,
    )

    private fun fakeCacheContext(cacheDir: File): Context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getCacheDir(): File = cacheDir
    }

    private fun u32be(v: Int): ByteArray = byteArrayOf(
        (v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte(),
    )

    private fun u32le(v: Int): ByteArray = byteArrayOf(
        v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte(),
    )

    private fun u64be(v: Long): ByteArray = ByteArray(8) { i -> (v ushr ((7 - i) * 8)).toByte() }

    private fun u64le(v: Long): ByteArray = ByteArray(8) { i -> (v ushr (i * 8)).toByte() }

    private fun syncsafe(v: Int): ByteArray = byteArrayOf(
        ((v ushr 21) and 0x7F).toByte(),
        ((v ushr 14) and 0x7F).toByte(),
        ((v ushr 7) and 0x7F).toByte(),
        (v and 0x7F).toByte(),
    )

    private fun id3v23Apic(mime: String, art: ByteArray): ByteArray {
        val payload = byteArrayOf(0) + "$mime\u0000".toByteArray() + byteArrayOf(3) + "front\u0000".toByteArray() + art
        val frame = "APIC".toByteArray() + u32be(payload.size) + byteArrayOf(0, 0) + payload
        return "ID3".toByteArray() + byteArrayOf(3, 0, 0) + syncsafe(frame.size) + frame
    }

    private class SparseAudioGuardReader(
        override val size: Long,
        private val forbiddenRange: LongRange,
        private val segments: List<Pair<Long, ByteArray>>,
    ) : EmbeddedArt.Reader {
        var touchedForbiddenAudio: Boolean = false
            private set

        override fun read(offset: Long, length: Int): ByteArray {
            if (offset < 0L || offset >= size || length <= 0) return ByteArray(0)
            val end = minOf(offset + length.toLong(), size)
            if (offset <= forbiddenRange.last && (end - 1L) >= forbiddenRange.first) {
                touchedForbiddenAudio = true
            }
            val outLen = (end - offset).toInt()
            val out = ByteArray(outLen)
            for ((segStart, segBytes) in segments) {
                val copyStart = maxOf(offset, segStart)
                val copyEnd = minOf(end, segStart + segBytes.size)
                if (copyEnd > copyStart) {
                    System.arraycopy(
                        segBytes,
                        (copyStart - segStart).toInt(),
                        out,
                        (copyStart - offset).toInt(),
                        (copyEnd - copyStart).toInt(),
                    )
                }
            }
            return out
        }
    }
}
