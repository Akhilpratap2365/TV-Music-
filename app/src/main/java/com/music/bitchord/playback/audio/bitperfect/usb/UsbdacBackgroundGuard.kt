/*
 * Copyright (C) 2026 ReChord Project
 *
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 */
package com.music.bitchord.playback.audio.bitperfect.usb

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.PerformanceHintManager
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import com.music.bitchord.data.AppDiagnostics
import com.music.bitchord.playback.audio.bitperfect.OutputDiagnostics
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Holds a generation-scoped [PowerManager.PARTIAL_WAKE_LOCK] on all Android versions
 * (API 26+) while Direct USB is playing or transitioning across `park() -> retune()`.
 *
 * Uses a bounded timeout refreshed periodically during playback so locked multi-hour
 * listening never sleeps and an unexpected process death can never leak a wake lock.
 */
internal object UsbdacWakeLock {
    private const val TAG = "UsbdacWakeLock"
    private const val WAKE_LOCK_TAG = "ReChord:UsbDirectAudio"
    internal const val WAKE_LOCK_TIMEOUT_MS = 10 * 60 * 1_000L
    internal const val REFRESH_INTERVAL_MS = 5 * 60 * 1_000L

    private val lock = Any()
    private var wakeLock: PowerManager.WakeLock? = null
    private var ownerGeneration: Long = 0L
    private var held: Boolean = false
    private var lastAcquiredAtMs: Long = 0L

    internal fun isGenerationAllowed(ownerGeneration: Long, requestGeneration: Long): Boolean =
        ownerGeneration <= requestGeneration

    internal fun shouldRefresh(held: Boolean, lastAcquiredAtMs: Long, nowMs: Long): Boolean =
        held && (lastAcquiredAtMs <= 0L || nowMs < lastAcquiredAtMs || nowMs - lastAcquiredAtMs >= REFRESH_INTERVAL_MS)

    fun acquire(generation: Long, nowMs: Long = SystemClock.elapsedRealtime()) {
        val context = UsbDirectDevices.applicationContext() ?: return
        synchronized(lock) {
            if (!isGenerationAllowed(ownerGeneration, generation)) return
            val wl = ensureWakeLockLocked(context) ?: return
            ownerGeneration = generation
            val currentlyHeld = held && runCatching { wl.isHeld }.getOrDefault(false)
            if (!currentlyHeld || shouldRefresh(held, lastAcquiredAtMs, nowMs)) {
                runCatching {
                    wl.acquire(WAKE_LOCK_TIMEOUT_MS)
                    held = true
                    lastAcquiredAtMs = nowMs
                }.onFailure { error ->
                    Log.w(TAG, "USB wake lock acquire failed", error)
                }
            }
        }
    }

    fun refresh(generation: Long, nowMs: Long = SystemClock.elapsedRealtime()) {
        val context = UsbDirectDevices.applicationContext() ?: return
        synchronized(lock) {
            if (ownerGeneration != generation || !held) return
            val wl = ensureWakeLockLocked(context) ?: return
            val currentlyHeld = runCatching { wl.isHeld }.getOrDefault(false)
            if (currentlyHeld && !shouldRefresh(held, lastAcquiredAtMs, nowMs)) return
            runCatching {
                wl.acquire(WAKE_LOCK_TIMEOUT_MS)
                lastAcquiredAtMs = nowMs
            }.onFailure { error ->
                Log.w(TAG, "USB wake lock refresh failed", error)
            }
        }
    }

    fun release(generation: Long) {
        synchronized(lock) {
            if (!isGenerationAllowed(ownerGeneration, generation)) return
            held = false
            lastAcquiredAtMs = 0L
            ownerGeneration = 0L
            val current = wakeLock ?: return
            runCatching {
                if (current.isHeld) current.release()
            }.onFailure { error ->
                Log.w(TAG, "USB wake lock release failed", error)
            }
        }
    }

    private fun ensureWakeLockLocked(context: Context): PowerManager.WakeLock? {
        wakeLock?.let { return it }
        val pm = context.getSystemService(PowerManager::class.java) ?: return null
        return runCatching {
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
            }
        }.onFailure { error ->
            Log.w(TAG, "USB wake lock creation failed", error)
        }.getOrNull()?.also { wakeLock = it }
    }
}

/**
 * Keeps Android App Freezer, Doze, and OEM background cgroup schedulers (API 26+)
 * aware that media playback is active while Direct USB bypasses AudioFlinger.
 *
 * Plays an all-zero static looping [AudioTrack] pinned strictly to the built-in
 * speaker at [KEEP_ALIVE_GAIN] (`-80 dB` on digital zeros) so it never contends
 * with the USB DAC, never emits audible sound, and avoids AudioFlinger's `0.0f`
 * silent-standby shortcut. Scoped by transport [ownerGeneration] so a closing
 * or pausing transport never tears down a newly retuned stream's keep-alive.
 */
internal object UsbdacSilentKeepAlive {
    private const val TAG = "UsbdacKeepAlive"
    internal const val STOP_GRACE_MS = 500L
    internal const val KEEP_ALIVE_GAIN = 0.0001f

    private val executor = Executors.newSingleThreadExecutor {
        Thread(it, "ReChord-usb-keepalive").apply { isDaemon = true }
    }

    private val commandSeq = AtomicLong(0L)
    @Volatile private var ownerGeneration: Long = 0L
    @Volatile private var active: Boolean = false
    @Volatile private var lastStoppedAtMs: Long = 0L
    @Volatile private var unsupported: Boolean = false
    @Volatile private var stallDetected: Boolean = false
    private var track: AudioTrack? = null

    /**
     * Direct USB bypasses AudioFlinger on all Android versions (API 26+), so without
     * an active AudioTrack Android App Freezer (API 30+), Doze, and OEM battery
     * managers can sleep or throttle the USB worker while locked or multitasking.
     */
    internal fun shouldStartProactively(sdkInt: Int, @Suppress("UNUSED_PARAMETER") manufacturer: String): Boolean =
        sdkInt >= Build.VERSION_CODES.O

    internal fun isActiveOrRecentlyStopped(
        active: Boolean,
        lastStoppedAtMs: Long,
        nowMs: Long,
        graceMs: Long = STOP_GRACE_MS,
    ): Boolean = active || (lastStoppedAtMs > 0L && nowMs >= lastStoppedAtMs && nowMs - lastStoppedAtMs < graceMs)

    /** True while keep-alive is playing or paused recently enough that AudioFlinger may still report it active. */
    fun isActiveOrRecentlyStopped(nowMs: Long = SystemClock.elapsedRealtime()): Boolean =
        isActiveOrRecentlyStopped(active, lastStoppedAtMs, nowMs)

    fun enableOnSchedulerStall(generation: Long, speaker: AudioDeviceInfo?) {
        if (stallDetected) return
        stallDetected = true
        start(generation, speaker)
    }

    fun start(generation: Long, speaker: AudioDeviceInfo?) {
        if (!shouldStartProactively(Build.VERSION.SDK_INT, Build.MANUFACTURER.orEmpty()) && !stallDetected) return
        if (unsupported || speaker == null || ownerGeneration > generation) return
        val seq = commandSeq.incrementAndGet()
        ownerGeneration = generation
        active = true
        executor.execute {
            runCatching {
                if (unsupported || commandSeq.get() != seq) return@execute
                val t = track ?: createTrack(speaker)?.also { track = it } ?: run {
                    unsupported = true
                    if (commandSeq.get() == seq) markStopped()
                    return@execute
                }
                if (t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    t.play()
                    if (t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                        runCatching { t.release() }
                        track = null
                        unsupported = true
                        if (commandSeq.get() == seq) markStopped()
                        AppDiagnostics.recordUsb("USB keep-alive track did not enter PLAYING state; disabling")
                    }
                }
            }.onFailure { error ->
                runCatching { track?.release() }
                track = null
                unsupported = true
                if (commandSeq.get() == seq) markStopped()
                Log.w(TAG, "SilentKeepAlive start failed; disabling", error)
                AppDiagnostics.recordUsb(
                    "USB keep-alive start failed: ${OutputDiagnostics.sanitize(error.message ?: error.javaClass.simpleName, 120)}",
                )
            }
        }
    }

    fun pause(generation: Long) {
        if (ownerGeneration > generation) return
        val seq = commandSeq.incrementAndGet()
        executor.execute {
            if (commandSeq.get() != seq) return@execute
            runCatching {
                track?.takeIf { it.playState == AudioTrack.PLAYSTATE_PLAYING }?.pause()
            }
            markStopped()
        }
    }

    /** Releases the native AudioTrack when Direct USB closes so no AudioFlinger slot stays pinned. */
    fun release(generation: Long) {
        if (ownerGeneration > generation) return
        val seq = commandSeq.incrementAndGet()
        executor.execute {
            if (commandSeq.get() != seq) return@execute
            val current = track
            track = null
            if (current != null) {
                runCatching {
                    if (current.playState == AudioTrack.PLAYSTATE_PLAYING) current.pause()
                }
                runCatching { current.release() }
            }
            markStopped()
        }
    }

    private fun markStopped() {
        lastStoppedAtMs = SystemClock.elapsedRealtime()
        active = false
    }

    private fun createTrack(speaker: AudioDeviceInfo): AudioTrack? {
        val sampleRate = 48_000
        val minBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(0)
        val rawBytes = maxOf(minBytes, (sampleRate / 5) * 2)
        val bytes = (rawBytes + 1) and 1.inv()
        val frames = bytes / 2
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(bytes)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        return try {
            if (t.state == AudioTrack.STATE_UNINITIALIZED) {
                Log.w(TAG, "SilentKeepAlive track uninitialized (bytes=$bytes)")
                t.release()
                return null
            }
            val written = t.write(ByteArray(bytes), 0, bytes)
            if (written != bytes || t.state != AudioTrack.STATE_INITIALIZED) {
                Log.w(TAG, "SilentKeepAlive track failed after write (written=$written/$bytes, state=${t.state})")
                t.release()
                return null
            }
            if (!t.setPreferredDevice(speaker)) {
                Log.w(TAG, "SilentKeepAlive failed to pin built-in speaker; skipping")
                t.release()
                return null
            }
            val loopStatus = t.setLoopPoints(0, frames, -1)
            if (loopStatus != AudioTrack.SUCCESS) {
                Log.w(TAG, "SilentKeepAlive setLoopPoints failed: $loopStatus")
                t.release()
                return null
            }
            t.setVolume(KEEP_ALIVE_GAIN)
            Log.i(TAG, "SilentKeepAlive pinned to built-in speaker (frames=$frames, bytes=$bytes)")
            t
        } catch (error: Throwable) {
            runCatching { t.release() }
            throw error
        }
    }
}

/**
 * Best-effort Android ADPF (API 31+) [PerformanceHintManager.Session] for the
 * Direct USB audio feeder thread. Helps Android 14-17 schedulers keep the feeder
 * thread out of starved background CPU quotas while multitasking.
 *
 * All API 31+ `PerformanceHintManager` references are isolated inside [Api31Delegate]
 * so ART never verifies or loads them on Android 8-11 (API 26-30).
 */
internal object UsbdacHintSession {
    internal const val TARGET_WORK_NS = 4_000_000L
    private const val PULSE_INTERVAL_NS = 200_000_000L
    private const val MIN_REPORT_NS = 1_000_000L
    private const val STEADY_DEFAULT_NS = 3_500_000L
    internal const val BOOST_REPORT_NS = TARGET_WORK_NS + 1_500_000L
    private const val MAX_WORKER_TIDS = 4

    private val delegate: Api31Delegate? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Api31Delegate() else null

    /** Captures current `/proc/self/task` thread IDs to diff newly spawned native USB worker TIDs. */
    internal fun snapshotTaskIds(): Set<Int> =
        runCatching {
            File("/proc/self/task")
                .list()
                ?.mapNotNullTo(HashSet()) { it.toIntOrNull() }
                ?: emptySet()
        }.getOrDefault(emptySet())

    internal fun isLikelyNativeAudioWorkerComm(comm: String): Boolean {
        val normalized = comm.trim()
        if (normalized.isEmpty()) return false
        val lower = normalized.lowercase(Locale.ROOT)
        val ignoredPrefixes = arrayOf(
            "binder:",
            "hwbinder:",
            "vndbinder:",
            "jit",
            "heap",
            "finalizer",
            "reference",
            "signal",
            "profile",
            "renderthread",
            "hwui",
            "mali",
            "adreno",
            "glthread",
            "rechord-usb-kee",
            "okhttp",
            "defaultdispatch",
            "kotlinx",
            "pool-",
            "thread-",
            "exoplayer:loade",
            "chromium",
            "chrome_",
            "webview",
            "gc",
            "jdwp",
            "adb",
            "studio",
        )
        return ignoredPrefixes.none { lower.startsWith(it) }
    }

    internal fun discoverNativeWorkerTids(
        before: Set<Int>,
        after: Set<Int>,
        currentTid: Int = Process.myTid(),
        commLookup: (Int) -> String? = ::readTaskComm,
    ): IntArray {
        if (after.isEmpty()) return intArrayOf()
        val result = ArrayList<Int>(MAX_WORKER_TIDS)
        for (tid in after.sorted()) {
            if (tid <= 0 || tid == currentTid || tid in before) continue
            val comm = commLookup(tid) ?: continue
            if (isLikelyNativeAudioWorkerComm(comm)) {
                result.add(tid)
                if (result.size >= MAX_WORKER_TIDS) break
            }
        }
        return result.toIntArray()
    }

    internal fun collectSessionTids(feederTid: Int, extraTids: IntArray = intArrayOf()): IntArray {
        val seen = LinkedHashSet<Int>(1 + extraTids.size)
        if (feederTid > 0) seen.add(feederTid)
        for (tid in extraTids) {
            if (tid > 0 && seen.size < 1 + MAX_WORKER_TIDS) seen.add(tid)
        }
        return seen.toIntArray()
    }

    private fun readTaskComm(tid: Int): String? =
        runCatching { File("/proc/self/task/$tid/comm").readText().trim() }.getOrNull()

    /**
     * Computes ADPF actual work duration without pinning CPU clocks on a lifetime peak:
     * reports over-target only when underruns, lost frames, or >50 ms stalls actually grew,
     * and stays at or below [TARGET_WORK_NS] during healthy steady streaming.
     */
    internal fun computeReportWorkNs(faultGrew: Boolean, lastTurnaroundUs: Long): Long =
        if (faultGrew) {
            BOOST_REPORT_NS
        } else if (lastTurnaroundUs > 0L) {
            (lastTurnaroundUs * 1_000L).coerceIn(MIN_REPORT_NS, TARGET_WORK_NS)
        } else {
            STEADY_DEFAULT_NS
        }

    fun start(generation: Long, feederTid: Int, extraTids: IntArray = intArrayOf()) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || feederTid <= 0) return
        delegate?.start(generation, feederTid, extraTids)
    }

    fun pulse(
        generation: Long,
        nowNs: Long,
        lastTurnaroundUs: Long,
        underruns: Long,
        lostFrames: Long,
        workerGapOver50ms: Long,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        delegate?.pulse(generation, nowNs, lastTurnaroundUs, underruns, lostFrames, workerGapOver50ms)
    }

    fun stop(generation: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        delegate?.stop(generation)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class Api31Delegate {
        private val lock = Any()
        private var session: PerformanceHintManager.Session? = null
        private var ownerGeneration: Long = 0L
        private var activeTids: IntArray = intArrayOf()
        private var lastPulseNs: Long = 0L
        private var lastUnderruns: Long = 0L
        private var lastLostFrames: Long = 0L
        private var lastStalls: Long = 0L

        fun start(generation: Long, feederTid: Int, extraTids: IntArray) {
            val context = UsbDirectDevices.applicationContext() ?: return
            val tids = collectSessionTids(feederTid, extraTids)
            if (tids.isEmpty()) return
            synchronized(lock) {
                if (ownerGeneration > generation) return
                if (session != null && ownerGeneration == generation && activeTids.contentEquals(tids)) return
                closeLocked()
                runCatching {
                    val mgr = context.getSystemService(PerformanceHintManager::class.java) ?: return@runCatching
                    val created = runCatching { mgr.createHintSession(tids, TARGET_WORK_NS) }.getOrNull()
                        ?: if (tids.size > 1) {
                            runCatching { mgr.createHintSession(intArrayOf(feederTid), TARGET_WORK_NS) }.getOrNull()
                        } else {
                            null
                        }
                    if (created != null) {
                        session = created
                        ownerGeneration = generation
                        activeTids = if (tids.size > 1) tids else intArrayOf(feederTid)
                        lastPulseNs = 0L
                        lastUnderruns = 0L
                        lastLostFrames = 0L
                        lastStalls = 0L
                    }
                }
            }
        }

        fun pulse(
            generation: Long,
            nowNs: Long,
            lastTurnaroundUs: Long,
            underruns: Long,
            lostFrames: Long,
            workerGapOver50ms: Long,
        ) {
            synchronized(lock) {
                val active = session ?: return
                if (ownerGeneration != generation) return
                val faultGrew = underruns > lastUnderruns ||
                    lostFrames > lastLostFrames ||
                    workerGapOver50ms > lastStalls
                if (!faultGrew && nowNs - lastPulseNs < PULSE_INTERVAL_NS) return
                lastPulseNs = nowNs
                lastUnderruns = underruns
                lastLostFrames = lostFrames
                lastStalls = workerGapOver50ms
                val reportNs = computeReportWorkNs(faultGrew, lastTurnaroundUs)
                runCatching { active.reportActualWorkDuration(reportNs) }
            }
        }

        fun stop(generation: Long) {
            synchronized(lock) {
                if (ownerGeneration <= generation) closeLocked()
            }
        }

        private fun closeLocked() {
            val current = session ?: return
            session = null
            ownerGeneration = 0L
            activeTids = intArrayOf()
            runCatching { current.close() }
        }
    }
}
