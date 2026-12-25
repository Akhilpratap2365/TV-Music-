package com.music.bitchord.playback.smart

import com.music.bitchord.data.EmbeddedArtDiskCache
import com.music.bitchord.data.LocalTagWriter
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale

class AutomixModelStoreTest {

    private lateinit var tempDir: File
    private lateinit var server: MockWebServer
    private val client = OkHttpClient()

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("rechord-automix-test").toFile()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        AutomixModelStore.clearFailureCooldown()
        runCatching { server.shutdown() }
        tempDir.deleteRecursively()
    }

    private fun specFor(name: String, content: ByteArray): AutomixModelStore.ModelSpec {
        val hash = MessageDigest.getInstance("SHA-256").digest(content)
            .joinToString("") { "%02x".format(Locale.ROOT, it) }
        return AutomixModelStore.ModelSpec(
            assetName = name,
            bytes = content.size.toLong(),
            sha256 = hash,
        )
    }

    @Test
    fun `verified download writes model atomically and leaves no part file`() = runBlocking {
        val beatBytes = ByteArray(4096) { (it * 31).toByte() }
        val vocalBytes = ByteArray(2048) { (it * 17).toByte() }
        val specs = listOf(
            specFor("beat_test.onnx", beatBytes),
            specFor("vocal_test.onnx", vocalBytes),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(beatBytes)))
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(vocalBytes)))

        val ok = AutomixModelStore.ensureAllModelsInternal(
            filesDir = tempDir,
            client = client,
            baseUrl = server.url("/assets").toString(),
            specs = specs,
        )

        assertTrue(ok)
        val automixDir = File(tempDir, "automix")
        assertArrayEquals(beatBytes, File(automixDir, "beat_test.onnx").readBytes())
        assertArrayEquals(vocalBytes, File(automixDir, "vocal_test.onnx").readBytes())
        assertTrue(automixDir.listFiles().orEmpty().none { it.name.endsWith(".part") })
    }

    @Test
    fun `sha256 mismatch rejects file and cleans temporary part`() = runBlocking {
        val expected = "expected-weights".toByteArray()
        val tampered = "tampered-weights".toByteArray()
        val spec = specFor("beat_test.onnx", expected)
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(tampered)))

        val ok = AutomixModelStore.ensureAllModelsInternal(
            filesDir = tempDir,
            client = client,
            baseUrl = server.url("/assets").toString(),
            specs = listOf(spec),
        )

        assertFalse(ok)
        val automixDir = File(tempDir, "automix")
        assertFalse(File(automixDir, "beat_test.onnx").exists())
        assertTrue(automixDir.listFiles().orEmpty().none { it.name.endsWith(".part") })
    }

    @Test
    fun `http error is never cached and recovers cleanly on retry`() = runBlocking {
        val payload = ByteArray(1024) { (it xor 0x5A).toByte() }
        val spec = specFor("vocal_test.onnx", payload)
        server.enqueue(MockResponse().setResponseCode(503).setBody("unavailable"))
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(payload)))

        val first = AutomixModelStore.ensureAllModelsInternal(
            filesDir = tempDir,
            client = client,
            baseUrl = server.url("/assets").toString(),
            specs = listOf(spec),
        )
        assertFalse(first)
        assertFalse(File(File(tempDir, "automix"), "vocal_test.onnx").exists())

        val second = AutomixModelStore.ensureAllModelsInternal(
            filesDir = tempDir,
            client = client,
            baseUrl = server.url("/assets").toString(),
            specs = listOf(spec),
        )
        assertTrue(second)
        assertArrayEquals(payload, File(File(tempDir, "automix"), "vocal_test.onnx").readBytes())
    }

    @Test
    fun `failure cooldown throttles rapid offline retries and clears on success or reset`() {
        AutomixModelStore.clearFailureCooldown()
        assertFalse(AutomixModelStore.isInFailureCooldown(nowMs = 10_000L))

        AutomixModelStore.recordDownloadOutcome(succeeded = false, nowMs = 10_000L)
        assertTrue(AutomixModelStore.isInFailureCooldown(nowMs = 10_000L))
        assertTrue(AutomixModelStore.isInFailureCooldown(nowMs = 10_000L + AutomixModelStore.RETRY_COOLDOWN_MS - 1L))
        assertFalse(AutomixModelStore.isInFailureCooldown(nowMs = 10_000L + AutomixModelStore.RETRY_COOLDOWN_MS))

        AutomixModelStore.recordDownloadOutcome(succeeded = true, nowMs = 15_000L)
        assertFalse(AutomixModelStore.isInFailureCooldown(nowMs = 15_001L))

        AutomixModelStore.recordDownloadOutcome(succeeded = false, nowMs = 20_000L)
        assertTrue(AutomixModelStore.isInFailureCooldown(nowMs = 20_001L))
        AutomixModelStore.clearFailureCooldown()
        assertFalse(AutomixModelStore.isInFailureCooldown(nowMs = 20_002L))
    }

    @Test
    fun `pre-existing unpacked model migrates without hitting network`() = runBlocking {
        val payload = ByteArray(3000) { it.toByte() }
        val spec = specFor("beat_legacy_ok.onnx", payload)
        File(tempDir, "beat_legacy_ok.onnx").writeBytes(payload)
        File(tempDir, BeatTracker.RETIRED_MODEL_ASSET).writeBytes(byteArrayOf(1, 2, 3))

        val ok = AutomixModelStore.ensureAllModelsInternal(
            filesDir = tempDir,
            client = client,
            baseUrl = server.url("/assets").toString(),
            specs = listOf(spec),
        )

        assertTrue(ok)
        assertEquals(0, server.requestCount)
        assertFalse(File(tempDir, "beat_legacy_ok.onnx").exists())
        assertFalse(File(tempDir, BeatTracker.RETIRED_MODEL_ASSET).exists())
        assertArrayEquals(payload, File(File(tempDir, "automix"), "beat_legacy_ok.onnx").readBytes())
    }

    @Test
    fun `reclaimAllModels releases sessions before deleting model files`() {
        val automixDir = File(tempDir, "automix").apply { mkdirs() }
        val modelFile = File(automixDir, "beat_test.onnx").apply { writeBytes(ByteArray(64)) }
        val legacyFile = File(tempDir, "vocal_test.onnx").apply { writeBytes(ByteArray(64)) }
        val specs = listOf(
            AutomixModelStore.ModelSpec("beat_test.onnx", 64, "0".repeat(64)),
            AutomixModelStore.ModelSpec("vocal_test.onnx", 64, "0".repeat(64)),
        )

        var fileExistedDuringRelease = false
        val releaser = {
            fileExistedDuringRelease = modelFile.exists()
        }
        AutomixModelStore.registerSessionReleaser(releaser)
        try {
            AutomixModelStore.reclaimAllModels(tempDir, specs)
        } finally {
            AutomixModelStore.unregisterSessionReleaser(releaser)
        }

        assertTrue(fileExistedDuringRelease)
        assertFalse(modelFile.exists())
        assertFalse(legacyFile.exists())
        assertFalse(automixDir.exists())
    }

    @Test
    fun `embedded art cache trims oldest entries down to byte budget`() {
        val artDir = File(tempDir, "embedded_art").apply { mkdirs() }
        val oldest = File(artDir, "oldest.img").apply {
            writeBytes(ByteArray(600))
            setLastModified(1_000L)
        }
        val middle = File(artDir, "middle.img").apply {
            writeBytes(ByteArray(600))
            setLastModified(2_000L)
        }
        val newest = File(artDir, "newest.img").apply {
            writeBytes(ByteArray(600))
            setLastModified(3_000L)
        }

        EmbeddedArtDiskCache.trimToBudget(artDir, maxTotalBytes = 1_200L)

        assertFalse(oldest.exists())
        assertTrue(middle.exists())
        assertTrue(newest.exists())
    }

    @Test
    fun `custom art cleanup removes only unreferenced stale song art and keeps playlist covers`() {
        val customDir = File(tempDir, "custom_art").apply { mkdirs() }
        val now = 1_700_000_000_000L
        val oldTime = now - 48L * 60L * 60L * 1000L
        val recentTime = now - 1_000L

        val orphanOld = File(customDir, "art_deadbeef_1.jpg").apply {
            writeBytes(byteArrayOf(1))
            setLastModified(oldTime)
        }
        val referencedOld = File(customDir, "art_deadbeef_2.jpg").apply {
            writeBytes(byteArrayOf(2))
            setLastModified(oldTime)
        }
        val unreferencedRecent = File(customDir, "art_deadbeef_3.jpg").apply {
            writeBytes(byteArrayOf(3))
            setLastModified(recentTime)
        }
        val playlistCoverOld = File(customDir, "playlist_abc_1.jpg").apply {
            writeBytes(byteArrayOf(4))
            setLastModified(oldTime)
        }

        LocalTagWriter.reclaimOrphanedCustomArtInDir(
            dir = customDir,
            referencedPaths = setOf(referencedOld.absolutePath),
            nowMs = now,
        )

        assertFalse(orphanOld.exists())
        assertTrue(referencedOld.exists())
        assertTrue(unreferencedRecent.exists())
        assertTrue(playlistCoverOld.exists())
    }
}
