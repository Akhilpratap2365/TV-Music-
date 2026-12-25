package com.music.bitchord.playback.smart

import android.content.Context
import android.util.Log
import com.music.bitchord.data.Http
import com.music.bitchord.data.settings.AppMode
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single-responsibility lifecycle owner for Automix's optional ONNX checkpoints.
 *
 * Keeping the 30.7 MiB of quantized weights out of `assets/` saves ~28 MB of
 * installed `base.apk` storage for every listener and avoids duplicating the
 * unpacked files in `filesDir`. When Automix is turned on (outside
 * [AppMode.LOCAL_ONLY]), the two immutable checkpoints are fetched once in the
 * background and verified against their pinned byte length and SHA-256 before
 * becoming visible to [BeatTracker] and [VocalTracker]. While offline or mid-
 * download, [TrackAnalyzer] continues mixing immediately with its built-in C++
 * DSP analyzer. Turning Automix off releases any open [ai.onnxruntime.OrtSession]
 * handles and deletes the downloaded weights so the 30.7 MiB of `User data` is
 * reclaimed immediately.
 */
object AutomixModelStore {

    internal data class ModelSpec(
        val assetName: String,
        val bytes: Long,
        val sha256: String,
    )

    private const val TAG = "ReChordAutomixModels"
    private const val AUTOMIX_SUBDIR = "automix"
    internal const val RETRY_COOLDOWN_MS = 60_000L
    internal const val DEFAULT_BASE_URL =
        "https://raw.githubusercontent.com/dabestakoh/ReChord/v1.30.0/app/src/main/assets"

    internal val SPECS: Map<String, ModelSpec> = listOf(
        ModelSpec(
            assetName = BeatTracker.MODEL_ASSET,
            bytes = 23_138_816L,
            sha256 = "7801f9c1adfd5ff193f37ececa3320bf1fda1ddee2bf7de341cea4c25ffd0acd",
        ),
        ModelSpec(
            assetName = VocalTracker.MODEL_ASSET,
            bytes = 9_054_206L,
            sha256 = "a2be987b55a29bc149d3a6ae99b08175d81f85ee292a8ea21f96c3a473bc94cb",
        ),
    ).associateBy { it.assetName }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initialized = AtomicBoolean(false)
    private val downloadMutex = Mutex()
    private val fileLock = Any()
    private val sessionReleasers = CopyOnWriteArraySet<() -> Unit>()

    @Volatile
    private var activeDownloadJob: Job? = null

    @Volatile
    private var lastFailureAtMs: Long = 0L

    internal fun isInFailureCooldown(nowMs: Long = System.currentTimeMillis()): Boolean {
        val failedAt = lastFailureAtMs
        return failedAt > 0L && (nowMs - failedAt) in 0L until RETRY_COOLDOWN_MS
    }

    internal fun recordDownloadOutcome(succeeded: Boolean, nowMs: Long = System.currentTimeMillis()) {
        lastFailureAtMs = if (succeeded) 0L else nowMs
    }

    internal fun clearFailureCooldown() {
        lastFailureAtMs = 0L
    }

    fun registerSessionReleaser(releaser: () -> Unit) {
        sessionReleasers += releaser
    }

    fun unregisterSessionReleaser(releaser: () -> Unit) {
        sessionReleasers -= releaser
    }

    /**
     * Starts observing [AppSettings.smartFadeEnabled] and [AppSettings.appMode],
     * migrating verified pre-existing weights when Automix is already enabled or
     * reclaiming stale unpacked files when Automix is disabled.
     */
    fun init(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        scope.launch {
            cleanStaleTempFiles(appContext.filesDir)
            combine(AppSettings.smartFadeEnabled, AppSettings.appMode) { enabled, mode ->
                enabled to mode
            }.collectLatest { (enabled, mode) ->
                clearFailureCooldown()
                if (!enabled) {
                    activeDownloadJob?.cancel()
                    reclaimAllModels(appContext.filesDir)
                } else {
                    migrateLegacyUnpackedModels(appContext.filesDir)
                    if (mode != AppMode.LOCAL_ONLY) {
                        ensureModelsAsync(appContext)
                    } else {
                        activeDownloadJob?.cancel()
                    }
                }
            }
        }
    }

    /**
     * Non-blocking lookup called from [TrackAnalyzer] before opening an ORT
     * session. Returns the verified file path when Automix is enabled and the
     * model is ready on disk; otherwise kicks off an idempotent background fetch
     * (if permitted) and returns `""` so the tracker skips ORT initialization
     * cleanly and never reopens a file being reclaimed.
     */
    fun resolveOrEnqueue(context: Context, assetName: String): String {
        if (!AppSettings.smartFadeEnabled.value) return ""
        val spec = SPECS[assetName] ?: return ""
        val filesDir = context.filesDir
        val target = File(File(filesDir, AUTOMIX_SUBDIR), assetName)

        val readyPath = synchronized(fileLock) {
            if (!AppSettings.smartFadeEnabled.value) return ""
            if (isReadyFile(target, spec)) {
                target.absolutePath
            } else {
                migrateSingleLegacyModel(filesDir, spec)
                if (isReadyFile(target, spec)) target.absolutePath else null
            }
        }
        if (readyPath != null) return readyPath

        if (AppSettings.smartFadeEnabled.value && AppSettings.appMode.value != AppMode.LOCAL_ONLY) {
            ensureModelsAsync(context.applicationContext)
        }
        return ""
    }

    fun ensureModelsAsync(context: Context) {
        val filesDir = context.filesDir
        if (SPECS.values.all { isReadyFile(File(File(filesDir, AUTOMIX_SUBDIR), it.assetName), it) }) {
            return
        }
        synchronized(fileLock) {
            if (activeDownloadJob?.isActive == true || isInFailureCooldown()) return
            activeDownloadJob = scope.launch {
                val shouldContinue = {
                    AppSettings.smartFadeEnabled.value &&
                        AppSettings.appMode.value != AppMode.LOCAL_ONLY
                }
                val ok = ensureAllModelsInternal(
                    filesDir = filesDir,
                    client = Http.client,
                    baseUrl = DEFAULT_BASE_URL,
                    shouldContinue = shouldContinue,
                )
                if (ok || (shouldContinue() && isActive)) {
                    recordDownloadOutcome(ok)
                }
            }
        }
    }

    internal suspend fun ensureAllModelsInternal(
        filesDir: File,
        client: OkHttpClient,
        baseUrl: String = DEFAULT_BASE_URL,
        specs: Collection<ModelSpec> = SPECS.values,
        shouldContinue: () -> Boolean = { true },
    ): Boolean = downloadMutex.withLock {
        withContext(Dispatchers.IO) {
            cleanStaleTempFiles(filesDir)
            migrateLegacyUnpackedModels(filesDir, specs)
            var allReady = true
            for (spec in specs) {
                if (!shouldContinue() || !isActive) return@withContext false
                val target = File(File(filesDir, AUTOMIX_SUBDIR), spec.assetName)
                if (isReadyFile(target, spec)) continue
                val ok = downloadSingleModel(
                    filesDir = filesDir,
                    spec = spec,
                    client = client,
                    baseUrl = baseUrl,
                    shouldContinue = shouldContinue,
                )
                if (!ok) allReady = false
            }
            allReady
        }
    }

    private fun downloadSingleModel(
        filesDir: File,
        spec: ModelSpec,
        client: OkHttpClient,
        baseUrl: String,
        shouldContinue: () -> Boolean,
    ): Boolean {
        if (!shouldContinue()) return false
        val dir = File(filesDir, AUTOMIX_SUBDIR).apply { mkdirs() }
        val target = File(dir, spec.assetName)
        val part = File(dir, "${spec.assetName}.part")
        part.delete()

        val url = "${baseUrl.trimEnd('/')}/${spec.assetName}"
        val request = Request.Builder().url(url).build()
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            var totalRead = 0L
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "Model fetch HTTP ${response.code} for ${spec.assetName}")
                    return false
                }
                val body = response.body ?: return false
                val contentLength = body.contentLength()
                if (contentLength > 0L && contentLength != spec.bytes) {
                    Log.w(TAG, "Unexpected Content-Length $contentLength for ${spec.assetName}")
                    return false
                }
                body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (!shouldContinue()) {
                                return false
                            }
                            val read = input.read(buffer)
                            if (read < 0) break
                            totalRead += read
                            if (totalRead > spec.bytes) {
                                Log.w(TAG, "Download exceeded expected ${spec.bytes} bytes for ${spec.assetName}")
                                return false
                            }
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                        }
                    }
                }
            }
            if (!shouldContinue()) return false
            val actualHash = digest.digest().toHexLower()
            if (totalRead != spec.bytes || actualHash != spec.sha256) {
                Log.w(
                    TAG,
                    "Verification failed for ${spec.assetName}: size=$totalRead/${spec.bytes}, sha256=$actualHash",
                )
                return false
            }
            synchronized(fileLock) {
                if (!shouldContinue()) return false
                target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Log.w(TAG, "Failed downloading ${spec.assetName}", error)
            false
        } finally {
            part.delete()
        }
    }

    internal fun migrateLegacyUnpackedModels(
        filesDir: File,
        specs: Collection<ModelSpec> = SPECS.values,
    ) {
        File(filesDir, BeatTracker.RETIRED_MODEL_ASSET).delete()
        for (spec in specs) {
            migrateSingleLegacyModel(filesDir, spec)
        }
    }

    private fun migrateSingleLegacyModel(filesDir: File, spec: ModelSpec) {
        synchronized(fileLock) {
            val legacy = File(filesDir, spec.assetName)
            if (!legacy.exists()) return
            val dir = File(filesDir, AUTOMIX_SUBDIR).apply { mkdirs() }
            val target = File(dir, spec.assetName)
            if (isReadyFile(target, spec)) {
                legacy.delete()
                return
            }
            if (legacy.isFile && legacy.length() == spec.bytes && sha256Of(legacy) == spec.sha256) {
                target.delete()
                if (!legacy.renameTo(target)) {
                    runCatching { legacy.copyTo(target, overwrite = true) }
                    legacy.delete()
                }
            } else {
                legacy.delete()
            }
        }
    }

    internal fun reclaimAllModels(
        filesDir: File,
        specs: Collection<ModelSpec> = SPECS.values,
    ) {
        sessionReleasers.forEach { releaser -> runCatching { releaser() } }
        synchronized(fileLock) {
            File(filesDir, BeatTracker.RETIRED_MODEL_ASSET).delete()
            for (spec in specs) {
                File(filesDir, spec.assetName).delete()
            }
            val dir = File(filesDir, AUTOMIX_SUBDIR)
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    private fun cleanStaleTempFiles(filesDir: File) {
        synchronized(fileLock) {
            File(filesDir, BeatTracker.RETIRED_MODEL_ASSET).delete()
            File(filesDir, AUTOMIX_SUBDIR).listFiles()
                ?.filter { it.name.endsWith(".part") }
                ?.forEach { it.delete() }
        }
    }

    private fun isReadyFile(file: File, spec: ModelSpec): Boolean =
        file.isFile && file.length() == spec.bytes

    internal fun sha256Of(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().toHexLower()
    }.getOrNull()

    private fun ByteArray.toHexLower(): String =
        joinToString("") { "%02x".format(Locale.ROOT, it) }
}
