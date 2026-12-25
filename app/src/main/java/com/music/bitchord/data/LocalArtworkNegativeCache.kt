package com.music.bitchord.data

import android.content.Context
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Bounded, disk-persisted negative cache tracking `localcover:` URLs confirmed
 * to have no decodable embedded or sidecar artwork, eliminating repeat folder
 * artwork flicker without blocking the main thread.
 */
internal object LocalArtworkNegativeCache {
    private const val ABSENT_COVERS_FILE = "absent-covers.txt"
    private const val MAX_ABSENT_COVERS = 50_000
    private const val TRIM_KEEP_ABSENT_COVERS = 10_000

    @Volatile private var absentLoaded = false
    @Volatile private var absentDirty = false
    @Volatile private var absentAppContext: Context? = null

    private val lock = Any()
    private val writeLock = Any()
    private val absentCovers = ConcurrentHashMap.newKeySet<String>()
    private val absentOrder = ArrayDeque<String>()
    private val flushScheduled = AtomicBoolean(false)
    private val reloadScheduled = AtomicBoolean(false)
    private val revisionCounter = AtomicInteger(0)
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()
    private val flushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun bumpRevision() {
        _revision.value = revisionCounter.incrementAndGet()
    }

    private fun absentCoversFile(context: Context): File =
        File(File(context.applicationContext.cacheDir, LocalArtwork.THUMB_CACHE_DIR), ABSENT_COVERS_FILE)

    fun ensureLoaded(context: Context) {
        absentAppContext = context.applicationContext
        if (absentLoaded) return
        val file = absentCoversFile(context)
        var loadedAny = false
        synchronized(lock) {
            if (!absentLoaded) {
                if (file.isFile) {
                    runCatching {
                        file.bufferedReader().useLines { lines ->
                            for (line in lines) {
                                if (line.isBlank()) continue
                                if (absentCovers.size >= MAX_ABSENT_COVERS) {
                                    absentDirty = true
                                    break
                                }
                                if (absentCovers.add(line)) {
                                    absentOrder.addLast(line)
                                    loadedAny = true
                                }
                            }
                        }
                    }
                }
                absentLoaded = true
            }
        }
        if (loadedAny) bumpRevision()
    }

    fun record(context: Context, url: String) {
        ensureLoaded(context)
        var added = false
        synchronized(lock) {
            if (absentCovers.add(url)) {
                absentOrder.addLast(url)
                while (absentCovers.size > MAX_ABSENT_COVERS) {
                    val oldest = absentOrder.removeFirstOrNull()
                    if (oldest != null) {
                        absentCovers.remove(oldest)
                    } else {
                        val it = absentCovers.iterator()
                        if (it.hasNext()) {
                            it.next()
                            it.remove()
                        } else break
                    }
                }
                absentDirty = true
                added = true
            }
        }
        if (added) {
            bumpRevision()
            scheduleFlush(context)
        }
    }

    fun removeAll(context: Context, urls: Set<String>) {
        val appContext = context.applicationContext
        ensureLoaded(appContext)
        val removed = synchronized(lock) {
            val hit = absentCovers.removeAll(urls)
            if (hit) {
                absentOrder.removeAll(urls)
                absentDirty = true
            }
            hit
        }
        if (removed) {
            bumpRevision()
            scheduleFlush(appContext)
        }
    }

    fun withWriteLock(block: () -> Unit) {
        synchronized(writeLock) {
            synchronized(lock) {
                block()
            }
        }
    }

    fun clearLocked() {
        val hadEntries = absentCovers.isNotEmpty()
        absentCovers.clear()
        absentOrder.clear()
        absentLoaded = false
        absentDirty = false
        if (hadEntries) bumpRevision()
    }

    fun trimMemory() {
        var evicted = false
        synchronized(lock) {
            if (absentDirty || absentCovers.size <= TRIM_KEEP_ABSENT_COVERS) return
            while (absentCovers.size > TRIM_KEEP_ABSENT_COVERS) {
                val oldest = absentOrder.removeFirstOrNull()
                if (oldest != null) {
                    if (absentCovers.remove(oldest)) evicted = true
                } else {
                    val it = absentCovers.iterator()
                    if (it.hasNext()) {
                        it.next()
                        it.remove()
                        evicted = true
                    } else break
                }
            }
            if (evicted) absentLoaded = false
        }
    }

    /** Lock-free in-memory check (zero disk I/O) for URLs already known to have no decodable art. */
    fun isKnownMissing(url: String): Boolean {
        if (!absentLoaded) {
            val ctx = absentAppContext
            if (ctx != null && reloadScheduled.compareAndSet(false, true)) {
                flushScope.launch {
                    try {
                        ensureLoaded(ctx)
                    } finally {
                        reloadScheduled.set(false)
                    }
                }
            }
        }
        return url in absentCovers
    }

    fun knownMissing(context: Context, url: String): Boolean {
        ensureLoaded(context)
        return url in absentCovers
    }

    fun markForTest(url: String) {
        var added = false
        synchronized(lock) {
            if (absentCovers.add(url)) {
                absentOrder.addLast(url)
                added = true
            }
        }
        if (added) bumpRevision()
    }

    fun clearForTest() {
        synchronized(lock) {
            clearLocked()
        }
    }

    fun scheduleFlush(context: Context) {
        val appContext = context.applicationContext
        if (!flushScheduled.compareAndSet(false, true)) return
        flushScope.launch {
            var flushed = false
            try {
                delay(1_500L)
                flushed = flush(appContext)
            } finally {
                flushScheduled.set(false)
                if (flushed && absentDirty) {
                    scheduleFlush(appContext)
                }
            }
        }
    }

    fun flush(context: Context): Boolean {
        synchronized(writeLock) {
            val snapshot = synchronized(lock) {
                if (!absentDirty) return true
                absentDirty = false
                ArrayList(absentCovers)
            }
            val written = runCatching {
                val file = absentCoversFile(context)
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.bufferedWriter().use { writer ->
                    var first = true
                    for (url in snapshot) {
                        if (!first) writer.newLine()
                        first = false
                        writer.write(url)
                    }
                }
                if (!tmp.renameTo(file)) {
                    file.bufferedWriter().use { writer ->
                        var first = true
                        for (url in snapshot) {
                            if (!first) writer.newLine()
                            first = false
                            writer.write(url)
                        }
                    }
                    tmp.delete()
                }
            }.isSuccess
            if (!written) {
                synchronized(lock) { absentDirty = true }
            }
            return written
        }
    }
}
