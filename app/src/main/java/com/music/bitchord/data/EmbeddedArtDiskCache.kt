package com.music.bitchord.data

import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Bounded, atomic LRU disk cache for extracted embedded artwork blobs stored
 * under `cacheDir/embedded_art`. Prevents unbounded cache growth and avoids
 * leaving truncated `.img` files on process death.
 */
internal object EmbeddedArtDiskCache {
    const val DIR_NAME = "embedded_art"
    const val DEFAULT_MAX_TOTAL_BYTES = 32L * 1024L * 1024L
    const val DEFAULT_MAX_FILES = 256
    const val DEFAULT_MAX_ENTRY_BYTES = 4 * 1024 * 1024

    private val writeLock = Any()
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val trimScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO.limitedParallelism(1),
    )

    fun putOrGet(
        dir: File,
        key: String,
        picture: ByteArray?,
        maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
        maxFiles: Int = DEFAULT_MAX_FILES,
        maxEntryBytes: Int = DEFAULT_MAX_ENTRY_BYTES,
    ): String? {
        if (picture == null || picture.isEmpty() || picture.size > maxEntryBytes) return null
        return runCatching {
            val fileName = "${keyDigest(key)}-${picture.size}.img"
            val target = File(dir, fileName)
            if (target.isFile && target.length() == picture.size.toLong()) {
                runCatching { target.setLastModified(System.currentTimeMillis()) }
                return@runCatching "file://${target.absolutePath}"
            }
            synchronized(writeLock) {
                if (target.isFile && target.length() == picture.size.toLong()) {
                    runCatching { target.setLastModified(System.currentTimeMillis()) }
                    return@synchronized "file://${target.absolutePath}"
                }
                dir.mkdirs()
                val tmp = File(dir, "$fileName.${UUID.randomUUID().toString().take(8)}.tmp")
                try {
                    tmp.writeBytes(picture)
                    if (!tmp.renameTo(target)) {
                        if (target.exists()) target.delete()
                        if (!tmp.renameTo(target)) {
                            tmp.delete()
                            return@synchronized null
                        }
                    }
                    runCatching { target.setLastModified(System.currentTimeMillis()) }
                } catch (t: Throwable) {
                    runCatching { tmp.delete() }
                    throw t
                }
                trimToBudgetLocked(
                    dir = dir,
                    maxTotalBytes = maxTotalBytes,
                    maxFiles = maxFiles,
                    protectedName = target.name,
                )
                "file://${target.absolutePath}"
            }
        }.getOrNull()
    }

    fun trimToBudget(
        dir: File,
        maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
        maxFiles: Int = DEFAULT_MAX_FILES,
    ) {
        synchronized(writeLock) {
            trimToBudgetLocked(dir, maxTotalBytes, maxFiles, protectedName = null)
        }
    }

    fun trimToBudgetAsync(
        dir: File,
        maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
        maxFiles: Int = DEFAULT_MAX_FILES,
    ) {
        trimScope.launch {
            runCatching { trimToBudget(dir, maxTotalBytes, maxFiles) }
        }
    }

    fun clear(dir: File) {
        synchronized(writeLock) {
            runCatching { dir.deleteRecursively() }
        }
    }

    private fun keyDigest(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val hex = CharArray(16)
        val digits = "0123456789abcdef"
        for (i in 0 until 8) {
            val b = digest[i].toInt() and 0xFF
            hex[i * 2] = digits[b ushr 4]
            hex[i * 2 + 1] = digits[b and 0x0F]
        }
        return String(hex)
    }

    private fun trimToBudgetLocked(
        dir: File,
        maxTotalBytes: Long,
        maxFiles: Int,
        protectedName: String?,
    ) {
        val entries = dir.listFiles() ?: return
        val images = ArrayList<File>(entries.size)
        var totalBytes = 0L
        for (entry in entries) {
            if (!entry.isFile) continue
            if (entry.name.endsWith(".tmp")) {
                runCatching { entry.delete() }
                continue
            }
            if (entry.name.endsWith(".img")) {
                images.add(entry)
                totalBytes += entry.length().coerceAtLeast(0L)
            }
        }
        if (images.size <= maxFiles && totalBytes <= maxTotalBytes) return
        images.sortWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
        var remainingCount = images.size
        for (candidate in images) {
            if (remainingCount <= maxFiles && totalBytes <= maxTotalBytes) break
            if (candidate.name == protectedName) continue
            val size = candidate.length().coerceAtLeast(0L)
            if (runCatching { candidate.delete() }.getOrDefault(false)) {
                totalBytes = (totalBytes - size).coerceAtLeast(0L)
                remainingCount--
            }
        }
    }
}
