/*
 * Copyright (C) 2026 ReChord Project
 *
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 */
package com.music.bitchord.playback.audio.bitperfect.usb

import android.content.Context
import android.hardware.usb.UsbDevice
import android.media.AudioDeviceInfo
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.music.bitchord.data.AppDiagnostics
import com.music.bitchord.data.settings.UsbDsdMode
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.audio.bitperfect.BitPerfectPcm
import com.music.bitchord.playback.audio.bitperfect.BitPerfectTransport
import com.music.bitchord.playback.audio.bitperfect.BitPerfectTransportException
import com.music.bitchord.playback.audio.bitperfect.DacMemory
import com.music.bitchord.playback.audio.bitperfect.DacVolume
import com.music.bitchord.playback.audio.bitperfect.DsdTransportMode
import com.music.bitchord.playback.audio.bitperfect.FailureKind
import com.music.bitchord.playback.audio.bitperfect.HardwareVolumeSnapshot
import com.music.bitchord.playback.audio.bitperfect.HealthSnapshot
import com.music.bitchord.playback.audio.bitperfect.OutputDiagnostics
import com.music.bitchord.playback.audio.bitperfect.TransportFailure
import com.music.bitchord.playback.audio.bitperfect.TransportState
import com.music.bitchord.playback.audio.bitperfect.TransportVerification
import com.music.bitchord.playback.audio.bitperfect.UsbVolumeMode
import com.music.bitchord.playback.audio.bitperfect.VolumeKind
import com.music.bitchord.playback.audio.bitperfect.WriteResult
import com.music.bitchord.playback.audio.bitperfect.nextTransportGeneration
import dev.usbdac.DacCapabilities
import dev.usbdac.DacErrorCode
import dev.usbdac.DacEvent
import dev.usbdac.DacException
import dev.usbdac.DacSession
import dev.usbdac.DacState
import dev.usbdac.DacStream
import dev.usbdac.DacStreamStats
import dev.usbdac.DsdDopOutput
import dev.usbdac.HandBack
import dev.usbdac.PcmOutput
import dev.usbdac.RatePolicy
import dev.usbdac.StreamEncoding
import dev.usbdac.StreamFormat
import dev.usbdac.StreamRequest
import dev.usbdac.StreamState
import dev.usbdac.UacVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Direct USB transport powered by `dev.usbdac` (Rust `usbdac-core` v0.2.6).
 *
 * Supports UAC 1.0/2.0/3.0/BADD, explicit & implicit feedback, multi-path
 * hardware Feature Unit volume, 222 ALSA quirks, PCM (16/24/32-bit), Native DSD
 * (DSD64-DSD512), and DoP (DSD64-DSD256), while preserving ReChord's
 * [BitPerfectTransport] contract, `Keep DAC` session parking, safe startup
 * attenuation, and honest 8-check runtime verification.
 */
internal class UsbdacDirectTransport private constructor(
    private val session: DacSession,
    private val stream: DacStream,
    private val output: PcmOutput,
    private val format: StreamFormat,
    val usbDeviceId: Int,
    override val deviceName: String,
    val usbIds: String,
    override val dsdMode: DsdTransportMode,
    private val softwareVolumePreference: Boolean,
    initialSoftwareLevel: Float,
    private val dsdBitRate: Int?,
    private val options: UsbdacSessionOptions,
    private val keepAliveSpeaker: AudioDeviceInfo?,
    private val sessionWorkerTids: IntArray = intArrayOf(),
    streamWorkerTids: IntArray = intArrayOf(),
) : BitPerfectTransport {

    private val workerTids: IntArray = (sessionWorkerTids + streamWorkerTids).filter { it > 0 }.distinct().toIntArray()

    val softwareVolume: Boolean =
        softwareVolumePreference && dsdMode == DsdTransportMode.NONE && session.volume?.available != true

    val capabilities: DacCapabilities get() = session.capabilities
    val setupLabel: String get() = UsbdacTelemetry.openDiagnosticDetail(session.capabilities.uacVersion, format)

    override val driver = BitPerfectDriver.USB_DIRECT
    override val sampleRate: Int = when (dsdMode) {
        DsdTransportMode.NONE -> format.sampleRate
        DsdTransportMode.NATIVE_DSD, DsdTransportMode.DOP -> requireNotNull(dsdBitRate) / 8
    }
    override val channelCount: Int = format.channels
    override val outputBits: Int = when (dsdMode) {
        DsdTransportMode.NONE -> format.subslotBytes * 8
        DsdTransportMode.NATIVE_DSD, DsdTransportMode.DOP -> 8
    }
    override val validBits: Int = when (dsdMode) {
        DsdTransportMode.NONE -> format.validBits
        DsdTransportMode.NATIVE_DSD, DsdTransportMode.DOP -> 1
    }
    override val wireIsFloat: Boolean =
        dsdMode == DsdTransportMode.NONE && format.encoding == StreamEncoding.PCM_FLOAT32
    override val bufferSizeFrames: Long =
        maxOf(1L, (sampleRate.toLong() * UsbdacSessionHost.ringTargetMs(options.bufferProfile)) / 1_000L)
    override val generation: Long = nextTransportGeneration()

    val volume: HardwareVolumeSnapshot?
        get() = UsbdacSessionHost.snapshotOf(session.volume)

    override val selectedVolumeMode: UsbVolumeMode = when {
        session.volume?.available == true -> UsbVolumeMode.HARDWARE
        softwareVolume && dsdMode == DsdTransportMode.NONE -> UsbVolumeMode.SOFTWARE
        else -> UsbVolumeMode.FIXED
    }

    @Volatile
    var softwareLevel: Float = initialSoftwareLevel
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            field = clamped
            if (softwareVolume && dsdMode == DsdTransportMode.NONE) {
                val gain = BitPerfectPcm.softwareGain(clamped).toFloat()
                runCatching { stream.setSoftwareGain(gain) }
            }
        }

    override val appliedGain: Float
        get() = if (softwareVolume && dsdMode == DsdTransportMode.NONE) {
            BitPerfectPcm.softwareGain(softwareLevel).toFloat()
        } else {
            1f
        }

    /** If non-null, override DAC volume to this fraction before closing with HandBack.KEEP. */
    @Volatile
    var releaseLevel: Float? = null

    private val openedAtMs: Long = SystemClock.elapsedRealtime()
    override val streamElapsedMs: Long
        get() = (SystemClock.elapsedRealtime() - openedAtMs).coerceAtLeast(0L)

    @Volatile
    private var lastVerification: TransportVerification = UsbdacTelemetry.fromStream(
        bitPerfectState = output.bitPerfect.value,
        uacVersion = session.capabilities.uacVersion,
        format = format,
        stats = runCatching { stream.stats() }.getOrNull(),
        dsdMode = dsdMode,
    )
    override val verification: TransportVerification get() = lastVerification

    @Volatile private var failure: TransportFailure? = null
    @Volatile private var detached = false
    @Volatile private var closed = false
    @Volatile private var parked = false
    private val streamClosed = AtomicBoolean(false)

    private var playing = false
    private var acceptedFrames = 0L
    private var finalFrame: Long? = null
    private var pendingNativeDrain = false
    private var lastStatsAtMs = 0L
    private var lastReportedUnderruns = 0L
    private var lastReportedLost = 0L
    private var lastReportedStalls = 0L

    // Native DSD wire-word accumulator: DacStream.write expects multiples of channels * subslotBytes.
    private val nativeDsdWordBytes = if (dsdMode == DsdTransportMode.NATIVE_DSD) {
        maxOf(format.channels, format.bytesPerFrame)
    } else {
        0
    }
    private val nativeDsdStaging: ByteBuffer? = if (nativeDsdWordBytes > format.channels) {
        ByteBuffer.allocateDirect(maxOf(nativeDsdWordBytes, (64 * 1024 / nativeDsdWordBytes) * nativeDsdWordBytes))
    } else {
        null
    }

    private val eventScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val eventJob: Job
    private val volumeStateJob: Job?
    @Volatile private var optimisticDb: Double? = null
    @Volatile private var optimisticMuted: Boolean? = null

    init {
        if (softwareVolume && dsdMode == DsdTransportMode.NONE) {
            val gain = BitPerfectPcm.softwareGain(initialSoftwareLevel).toFloat()
            runCatching { stream.setSoftwareGain(gain) }
        }
        eventJob = eventScope.launch {
            session.events.collect { event -> handleEvent(event) }
        }
        // DacVolume.setDb / setMute queue asynchronously onto usbdac's VolumeWriteQueue;
        // observe knownState so confirmed read-backs reconcile UI state once each write completes.
        volumeStateJob = session.volume?.let { vol ->
            eventScope.launch {
                vol.knownState.drop(1).collect {
                    if (!closed) {
                        optimisticDb = null
                        optimisticMuted = null
                        BitPerfectOutput.onDirectUsbVolumeChanged(
                            this@UsbdacDirectTransport,
                            UsbdacSessionHost.snapshotOf(vol),
                        )
                    }
                }
            }
        }
    }

    fun accepts(rate: Int, channels: Int, sourceBits: Int): Boolean =
        !detached && !closed && !parked && failure == null && dsdMode == DsdTransportMode.NONE &&
            sampleRate == rate &&
            (channelCount == channels || (channels == 1 && channelCount == 2)) &&
            validBits >= sourceBits

    fun setVolume(db: Double): HardwareVolumeSnapshot {
        val vol = session.volume ?: throw IllegalStateException("DAC has no hardware volume")
        vol.setDb(db)
        UsbdacSessionHost.noteUserConfirmedVolumeDb(usbDeviceId, db)
        val clamped = db.coerceIn(vol.range.minDb, vol.range.maxDb)
        optimisticDb = clamped
        val snap = UsbdacSessionHost.snapshotOf(vol)
        return snap?.copy(currentDb = clamped, muted = optimisticMuted ?: snap.muted)
            ?: HardwareVolumeSnapshot(
                available = true,
                minDb = vol.range.minDb,
                maxDb = vol.range.maxDb,
                stepDb = vol.range.resDb,
                currentDb = clamped,
                hasMute = vol.hasMute,
                muted = optimisticMuted ?: (vol.knownState.value?.muted == true),
            )
    }

    fun setMute(muted: Boolean): HardwareVolumeSnapshot? {
        val vol = session.volume?.takeIf { it.available && it.hasMute } ?: return null
        vol.setMute(muted)
        optimisticMuted = muted
        val snap = UsbdacSessionHost.snapshotOf(vol) ?: return null
        return snap.copy(currentDb = optimisticDb ?: snap.currentDb, muted = muted)
    }

    fun captureFeedbackTraceJson(): String? =
        runCatching { session.feedbackTraceJson() }.getOrNull()?.takeIf(String::isNotBlank)

    fun markDetached() {
        detached = true
        latch(FailureKind.ROUTE_CHANGED, "USB DAC disconnected", disconnected = true)
    }

    override fun write(buffer: ByteBuffer, generation: Long, startFrame: Long): WriteResult {
        if (generation != this.generation || startFrame != acceptedFrames || finalFrame != null) {
            return WriteResult.Failed(TransportFailure(FailureKind.PROTOCOL, "Invalid USB write range"))
        }
        failure?.let { return WriteResult.Failed(it) }
        if (closed || parked) return WriteResult.Failed(TransportFailure(FailureKind.IO, "USB stream closed"))
        if (detached) return WriteResult.Failed(latch(FailureKind.ROUTE_CHANGED, "USB DAC disconnected", disconnected = true))

        val frameBytes = channelCount * (outputBits / 8)
        if (frameBytes <= 0 || buffer.remaining() % frameBytes != 0) {
            return WriteResult.Failed(TransportFailure(FailureKind.PROTOCOL, "Unaligned USB audio write"))
        }
        val toOffer = minOf(buffer.remaining(), MAX_WRITE_BYTES)
            .let { (it / frameBytes) * frameBytes }
        if (toOffer == 0) return WriteResult.Backpressure

        val slice = buffer.duplicate()
        slice.limit(slice.position() + toOffer)
        val writtenBytes = try {
            val staging = nativeDsdStaging
            if (staging != null) {
                writeNativeDsdWordAligned(slice, staging)
            } else {
                output.write(slice)
            }
        } catch (error: DacException) {
            val mapped = mapStreamFailure(error)
            val latched = latch(mapped.kind, mapped.message, disconnected = mapped.disconnected)
            if (mapped.disconnected) {
                detached = true
                BitPerfectOutput.onDirectUsbDeviceLost(usbDeviceId)
            }
            return WriteResult.Failed(latched)
        } catch (error: Throwable) {
            return WriteResult.Failed(latch(FailureKind.IO, error.message ?: "USB write failed"))
        }

        if (writtenBytes <= 0) return WriteResult.Backpressure
        if (writtenBytes % frameBytes != 0) {
            return WriteResult.Failed(latch(FailureKind.PROTOCOL, "Partial USB frame write"))
        }
        val frames = writtenBytes / frameBytes
        if (frames <= 0) return WriteResult.Backpressure
        acceptedFrames += frames
        return WriteResult.Accepted(frames)
    }

    private fun writeNativeDsdWordAligned(input: ByteBuffer, staging: ByteBuffer): Int {
        // First flush any previously staged complete words.
        flushNativeDsdWords(staging)
        val room = (staging.remaining() / channelCount) * channelCount
        val take = minOf(input.remaining(), room)
        if (take <= 0) return 0
        val part = input.duplicate()
        part.limit(part.position() + take)
        staging.put(part)
        input.position(input.position() + take)
        flushNativeDsdWords(staging)
        return take
    }

    private fun flushNativeDsdWords(staging: ByteBuffer) {
        val completeBytes = (staging.position() / nativeDsdWordBytes) * nativeDsdWordBytes
        if (completeBytes <= 0) return
        val total = staging.position()
        val view = staging.duplicate()
        view.position(0)
        view.limit(completeBytes)
        val written = output.write(view)
        if (written > 0) {
            staging.position(written)
            staging.limit(total)
            staging.compact()
        }
    }

    override fun play() {
        if (closed || parked || failure != null || playing) return
        playing = true
        runCatching { output.play() }
            .onSuccess {
                UsbdacWakeLock.acquire(generation)
                UsbdacSilentKeepAlive.start(generation, keepAliveSpeaker)
                UsbdacHintSession.start(generation, Process.myTid(), workerTids)
            }
            .onFailure { error ->
                playing = false
                latchStreamThrowable(error)
            }
    }

    override fun pause() {
        if (closed || parked) return
        playing = false
        UsbdacWakeLock.release(generation)
        UsbdacSilentKeepAlive.pause(generation)
        UsbdacHintSession.stop(generation)
        runCatching { output.pause() }.onFailure { error ->
            latchStreamThrowable(error)
        }
    }

    override fun flush() {
        if (closed || parked) return
        playing = false
        UsbdacWakeLock.release(generation)
        UsbdacSilentKeepAlive.pause(generation)
        UsbdacHintSession.stop(generation)
        acceptedFrames = 0L
        finalFrame = null
        pendingNativeDrain = false
        nativeDsdStaging?.clear()
        runCatching {
            output.flush()
            output.pause()
        }.onFailure { error ->
            latchStreamThrowable(error)
        }
    }

    override fun requestDrain(finalFrame: Long) {
        if (closed || parked || failure != null || this.finalFrame != null) return
        if (finalFrame != acceptedFrames) {
            latch(FailureKind.PROTOCOL, "Invalid USB drain range")
            return
        }
        this.finalFrame = finalFrame
        runCatching {
            val staging = nativeDsdStaging
            if (staging != null && staging.position() > 0) {
                while (staging.position() % nativeDsdWordBytes != 0) {
                    staging.put(DSD_IDLE_BYTE)
                }
                flushNativeDsdWords(staging)
                if (staging.position() > 0) {
                    // usbdac ring is currently full; keep pumping from healthCheck() before drain().
                    pendingNativeDrain = true
                    return@runCatching
                }
            }
            output.drain()
        }.onFailure { error ->
            latchStreamThrowable(error)
        }
    }

    override fun healthCheck(): HealthSnapshot {
        val latched = failure
        if (latched != null) {
            return HealthSnapshot(generation, TransportState.FAILED, confirmedFrames(), latched, lastVerification)
        }
        if (closed || parked) {
            return HealthSnapshot(generation, TransportState.CLOSED, confirmedFrames(), null, lastVerification)
        }
        if (detached || session.state.value == DacState.LOST) {
            val lost = latch(FailureKind.ROUTE_CHANGED, "USB DAC disconnected", disconnected = true)
            return HealthSnapshot(generation, TransportState.FAILED, confirmedFrames(), lost, lastVerification)
        }

        if (pendingNativeDrain) {
            val staging = nativeDsdStaging
            runCatching {
                if (staging != null && staging.position() > 0) {
                    flushNativeDsdWords(staging)
                }
                if (staging == null || staging.position() == 0) {
                    pendingNativeDrain = false
                    output.drain()
                }
            }.onFailure { error ->
                latchStreamThrowable(error)
            }
            failure?.let {
                return HealthSnapshot(generation, TransportState.FAILED, confirmedFrames(), it, lastVerification)
            }
        }

        val now = SystemClock.elapsedRealtime()
        var stats: DacStreamStats? = null
        if (now - lastStatsAtMs >= STATS_POLL_MS) {
            lastStatsAtMs = now
            if (playing) {
                UsbdacWakeLock.refresh(generation, now)
            }
            stats = runCatching { stream.stats() }.getOrNull()
            if (stats != null) {
                recordDiagnosticsFromStats(stats)
            }
            lastVerification = UsbdacTelemetry.fromStream(
                bitPerfectState = output.bitPerfect.value,
                uacVersion = session.capabilities.uacVersion,
                format = format,
                stats = stats,
                dsdMode = dsdMode,
            )
        }

        val streamState = stream.state.value
        val mappedState = when (streamState) {
            StreamState.BUFFERING -> if (playing) TransportState.RUNNING else TransportState.READY
            StreamState.PLAYING -> TransportState.RUNNING
            StreamState.PAUSED -> TransportState.PAUSED
            StreamState.DRAINING -> TransportState.DRAINING
            StreamState.DRAINED -> TransportState.DRAINED
            StreamState.CLOSED -> TransportState.CLOSED
            StreamState.FAILED -> {
                val err = latch(FailureKind.IO, "USB worker failed")
                return HealthSnapshot(generation, TransportState.FAILED, confirmedFrames(), err, lastVerification)
            }
        }
        val drained = !pendingNativeDrain && finalFrame != null &&
            (mappedState == TransportState.DRAINED || runCatching { output.isDrained }.getOrDefault(false))
        val effectiveState = when {
            pendingNativeDrain -> TransportState.DRAINING
            drained -> TransportState.DRAINED
            else -> mappedState
        }
        val confirmed = if (effectiveState == TransportState.DRAINED) {
            finalFrame ?: confirmedFrames()
        } else {
            confirmedFrames().coerceAtMost(acceptedFrames)
        }
        return HealthSnapshot(generation, effectiveState, confirmed, null, lastVerification)
    }

    private fun confirmedFrames(): Long {
        val played = runCatching { output.playedFrames }.getOrDefault(0L).coerceAtLeast(0L)
        // DsdDopOutput.playedFrames already scales carrier frames x2 to DSD byte-frames.
        // For NATIVE_DSD, scale via format.counterRateHz if usbdac ever counts wire words
        // instead of DSD byte-frames (`sampleRate = dsdBitRate / 8`).
        if (dsdMode == DsdTransportMode.NATIVE_DSD && format.counterRateHz > 0 && format.counterRateHz != sampleRate) {
            return (played * sampleRate.toLong()) / format.counterRateHz.toLong()
        }
        return played
    }

    /**
     * Parks the stream for `Keep DAC` sample-rate switching: closes only [DacStream],
     * keeping [DacSession] (USB connection, claimed interfaces, hardware volume) open.
     */
    fun park(): Boolean {
        if (closed || detached || failure != null || session.state.value == DacState.LOST) return false
        parked = true
        playing = false
        // Keep UsbdacWakeLock and UsbdacSilentKeepAlive continuously active across
        // park() -> retune() so screen-off track/rate changes never let Doze or App
        // Freezer stall the process; close() or failed retune() releases both.
        UsbdacHintSession.stop(generation)
        eventJob.cancel()
        closeStreamOnly()
        return true
    }

    /** Re-negotiates and opens a fresh [DacStream] on the parked [DacSession]. */
    fun retune(
        rate: Int,
        channels: Int,
        sourceBits: Int,
        convert: Boolean,
        dsdBitRate: Int? = null,
        requestedDsdMode: DsdTransportMode = DsdTransportMode.NONE,
        savedLevel: ((VolumeKind) -> Float?)? = null,
    ): UsbdacDirectTransport {
        check(parked && !closed && !detached) { "USB DAC is not parked" }
        val hadHwVolBefore = session.volume?.available == true
        val opened = try {
            openStreamOnSession(
                session = session,
                rate = rate,
                channels = channels,
                sourceBits = sourceBits,
                convert = convert,
                dsdBitRate = dsdBitRate,
                requestedDsdMode = requestedDsdMode,
                softwareVolumePreference = softwareVolumePreference,
                initialSoftwareLevel = softwareLevel,
                usbDeviceId = usbDeviceId,
                deviceName = deviceName,
                usbIds = usbIds,
                options = options,
                keepAliveSpeaker = keepAliveSpeaker,
                preNegotiatedFormat = null,
                preferWiderContainer = false,
                sessionWorkerTids = sessionWorkerTids,
                restoreLateHardwareVolume = if (!hadHwVolBefore && savedLevel != null) {
                    { restoreHardwareVolumeIfAvailable(session, usbDeviceId, savedLevel) }
                } else {
                    null
                },
            )
        } catch (error: Throwable) {
            UsbdacWakeLock.release(generation)
            UsbdacSilentKeepAlive.release(generation)
            UsbdacHintSession.stop(generation)
            eventScope.cancel()
            throw error
        }
        opened.releaseLevel = releaseLevel
        // Ownership of `session` transferred to the new transport instance.
        closed = true
        parked = false
        eventScope.cancel()
        return opened
    }

    override fun close() {
        if (closed) return
        closed = true
        parked = false
        playing = false
        UsbdacWakeLock.release(generation)
        UsbdacSilentKeepAlive.release(generation)
        UsbdacHintSession.stop(generation)
        eventJob.cancel()
        volumeStateJob?.cancel()
        eventScope.cancel()
        closeStreamOnly()
        val handBack = if (detached || session.state.value == DacState.LOST) {
            HandBack.KEEP
        } else {
            val safeRelease = releaseLevel
            val vol = session.volume
            if (safeRelease != null && vol != null && vol.available) {
                runCatching {
                    val targetDb = DacVolume.dbOf(
                        UsbdacSessionHost.snapshotOf(vol) ?: return@runCatching,
                        safeRelease,
                    )
                    vol.applyInitialHandoff(targetDb, muted = false)
                }
                HandBack.KEEP
            } else {
                HandBack.RESTORE_ORIGINAL
            }
        }
        runCatching { session.close(handBack) }
            .onFailure { Log.w(TAG, "USB session close failed", it) }
        // Per usbdac support-diagnostics contract, read feedbackTraceJson() after close() completes.
        val faulted = failure != null || detached || session.state.value == DacState.LOST
        captureFeedbackTraceJson()?.let { AppDiagnostics.retainUsbFeedbackTrace(it, isFailure = faulted) }
    }

    private fun closeStreamOnly() {
        if (!streamClosed.compareAndSet(false, true)) return
        runCatching { output.close() }
            .onFailure { Log.w(TAG, "USB stream close failed", it) }
    }

    private fun handleEvent(event: DacEvent) {
        when (event) {
            is DacEvent.DeviceLost -> {
                detached = true
                latch(FailureKind.ROUTE_CHANGED, "USB DAC disconnected", disconnected = true)
                captureFeedbackTraceJson()?.let { AppDiagnostics.retainUsbFeedbackTrace(it, isFailure = true) }
                AppDiagnostics.recordUsb("USB device lost: usb=$usbIds")
                BitPerfectOutput.onDirectUsbDeviceLost(usbDeviceId)
            }
            is DacEvent.StreamFailed -> {
                val mapped = mapStreamFailure(event.error)
                latch(mapped.kind, mapped.message, disconnected = mapped.disconnected)
                captureFeedbackTraceJson()?.let { AppDiagnostics.retainUsbFeedbackTrace(it, isFailure = true) }
                AppDiagnostics.recordUsb(
                    "USB stream failed: usb=$usbIds code=${event.error.code.name} detail=${OutputDiagnostics.sanitize(event.error.detail, 80)}",
                )
                if (mapped.disconnected) {
                    detached = true
                    BitPerfectOutput.onDirectUsbDeviceLost(usbDeviceId)
                }
            }
            is DacEvent.LostFrames -> {
                val fb = UsbdacTelemetry.feedbackDiagnosticsSuffix(format.pacing, runCatching { stream.stats() }.getOrNull())
                AppDiagnostics.recordUsb("USB lost frames: usb=$usbIds frames=${event.frames}$fb")
            }
            is DacEvent.FeedbackStale -> {
                val fb = UsbdacTelemetry.feedbackDiagnosticsSuffix(format.pacing, runCatching { stream.stats() }.getOrNull())
                AppDiagnostics.recordUsb("USB feedback stale: usb=$usbIds$fb")
            }
            is DacEvent.CompatibilityFallback -> {
                AppDiagnostics.recordUsb(
                    "USB compatibility fallback: usb=$usbIds tier=${event.tier.wireName} reason=${OutputDiagnostics.sanitize(event.reason, 80)}",
                )
            }
            is DacEvent.VolumeChanged -> {
                if (!closed) {
                    optimisticDb = null
                    optimisticMuted = null
                    val snap = UsbdacSessionHost.snapshotOf(session.volume)
                    BitPerfectOutput.onDirectUsbVolumeChanged(this, snap)
                }
            }
            is DacEvent.VolumeWriteFailed -> {
                AppDiagnostics.recordUsb(
                    "USB volume write failed: usb=$usbIds code=${event.error.code.name}",
                )
                if (!closed) {
                    optimisticDb = null
                    optimisticMuted = null
                    BitPerfectOutput.onDirectUsbVolumeChanged(this, UsbdacSessionHost.snapshotOf(session.volume))
                }
            }
            is DacEvent.Unknown -> {
                AppDiagnostics.recordUsb(
                    "USB unknown event: usb=$usbIds detail=${OutputDiagnostics.sanitize(event.description, 80)}",
                )
            }
            is DacEvent.BitPerfectChanged -> {
                if (!closed && !parked) {
                    val stats = runCatching { stream.stats() }.getOrNull()
                    lastVerification = UsbdacTelemetry.fromStream(
                        bitPerfectState = output.bitPerfect.value,
                        uacVersion = session.capabilities.uacVersion,
                        format = format,
                        stats = stats,
                        dsdMode = dsdMode,
                    )
                }
            }
            else -> Unit
        }
    }

    private fun recordDiagnosticsFromStats(stats: DacStreamStats) {
        if (playing) {
            UsbdacHintSession.pulse(
                generation = generation,
                nowNs = System.nanoTime(),
                lastTurnaroundUs = stats.lastTurnaroundUs,
                underruns = stats.underruns,
                lostFrames = stats.lostFrames,
                workerGapOver50ms = stats.workerGapOver50ms,
            )
        }
        if (stats.workerGapOver50ms > lastReportedStalls) {
            lastReportedStalls = stats.workerGapOver50ms
            if (playing) {
                UsbdacSilentKeepAlive.enableOnSchedulerStall(generation, keepAliveSpeaker)
            }
            AppDiagnostics.recordUsb(
                "USB scheduler stall: usb=$usbIds gapsOver50ms=${stats.workerGapOver50ms} maxGapMs=${stats.maxWorkerGapUs / 1_000L}",
            )
        }
        if (shouldReportUsbUnderruns(stats.underruns, lastReportedUnderruns)) {
            lastReportedUnderruns = stats.underruns
            val fb = UsbdacTelemetry.feedbackDiagnosticsSuffix(format.pacing, stats)
            AppDiagnostics.recordUsb(
                "USB underruns: usb=$usbIds count=${stats.underruns} lost=${stats.lostFrames} fbLocked=${stats.feedbackLocked}$fb",
            )
        }
        if (stats.lostFrames > lastReportedLost) {
            lastReportedLost = stats.lostFrames
            AppDiagnostics.recordUsb(
                "USB frames lost total: usb=$usbIds lost=${stats.lostFrames} timeouts=${stats.urbTimeouts} short=${stats.shortPackets}",
            )
        }
    }

    private fun latchStreamThrowable(error: Throwable) {
        if (error is DacException) {
            val mapped = mapStreamFailure(error)
            latch(mapped.kind, mapped.message, disconnected = mapped.disconnected)
            if (mapped.disconnected) {
                detached = true
                BitPerfectOutput.onDirectUsbDeviceLost(usbDeviceId)
            }
        } else {
            latch(FailureKind.IO, error.message ?: "USB error")
        }
    }

    private fun latch(kind: FailureKind, message: String, disconnected: Boolean = false): TransportFailure {
        val existing = failure
        if (existing != null) return existing
        return TransportFailure(kind, message, disconnected = disconnected).also { failure = it }
    }

    companion object {
        private const val TAG = "UsbdacDirectTransport"
        private const val MAX_WRITE_BYTES = 64 * 1024
        private const val STATS_POLL_MS = 250L
        private const val DSD_IDLE_BYTE: Byte = 0x69

        const val CLOSING_MESSAGE = "usb_closing"
        const val CANNOT_OPEN_MESSAGE = "usb_open_failed"
        const val RATE_NOT_OFFERED = "rate_not_offered"
        const val RETUNE_FAILED = "usb_retune_failed"

        internal fun shouldReportUsbUnderruns(count: Long, lastReported: Long): Boolean {
            if (count < 3L) return false
            if (lastReported <= 0L) return true
            val step = when {
                lastReported < 20L -> 20L
                lastReported < 200L -> 100L
                lastReported < 1_000L -> 500L
                else -> 2_000L
            }
            return count - lastReported >= step
        }

        internal fun isSupportedPcmEncoding(encoding: StreamEncoding): Boolean =
            encoding == StreamEncoding.PCM || encoding == StreamEncoding.PCM_FLOAT32

        internal fun safeRestoreDb(
            snap: HardwareVolumeSnapshot,
            targetFraction: Float,
            userConfirmedDb: Double? = null,
        ): Double {
            val rawCeiling = userConfirmedDb
                ?.takeIf(Double::isFinite)
                ?.let { maxOf(snap.restoreLimitDb, it) }
                ?: snap.restoreLimitDb
            val ceiling = minOf(snap.maxDb, rawCeiling).coerceAtLeast(snap.minDb)
            return DacVolume.dbOf(snap, targetFraction).coerceIn(snap.minDb, ceiling)
        }

        private fun restoreHardwareVolumeIfAvailable(
            session: DacSession,
            deviceId: Int,
            savedLevel: (VolumeKind) -> Float?,
        ): Boolean {
            val hwVol = session.volume?.takeIf { it.available } ?: return false
            val saved = savedLevel(VolumeKind.DIRECT_HARDWARE)
            val targetFraction = DacMemory.startLevel(saved)
            UsbdacSessionHost.snapshotOf(hwVol)?.let { snap ->
                val targetDb = safeRestoreDb(
                    snap = snap,
                    targetFraction = targetFraction,
                    userConfirmedDb = UsbdacSessionHost.userConfirmedVolumeDb(deviceId),
                )
                runCatching { hwVol.applyInitialHandoff(targetDb, muted = false) }
                    .onFailure { hwVol.setDb(targetDb) }
            }
            return true
        }

        fun open(
            context: Context,
            device: UsbDevice,
            rate: Int,
            channels: Int,
            sourceBits: Int,
            convert: Boolean,
            allowFixedVolume: Boolean,
            savedLevel: (VolumeKind) -> Float?,
            softwareVolume: Boolean,
            options: UsbdacSessionOptions,
            keepAliveSpeaker: AudioDeviceInfo? = null,
            dsdBitRate: Int? = null,
            requestedDsdMode: DsdTransportMode = DsdTransportMode.NONE,
            preferWiderContainer: Boolean = false,
        ): UsbdacDirectTransport {
            val isDsd = dsdBitRate != null && options.dsdMode != UsbDsdMode.PCM
            val effectiveSoftwareVol = softwareVolume && !isDsd
            val sessionOptions = options.copy(
                requireHardwareVolume = !(allowFixedVolume || effectiveSoftwareVol),
            )
            val beforeSessionTasks = UsbdacHintSession.snapshotTaskIds()
            var session = UsbdacSessionHost.openSession(context, device, sessionOptions)
            var sessionWorkerTids = UsbdacHintSession.discoverNativeWorkerTids(
                beforeSessionTasks,
                UsbdacHintSession.snapshotTaskIds(),
            )
            val usbIds = "${UsbdacTelemetry.hex4(device.vendorId)}:${UsbdacTelemetry.hex4(device.productId)}"
            var preNegotiatedFormat: StreamFormat? = null
            try {
                val effectiveDsdMode = if (dsdBitRate != null) {
                    if (requestedDsdMode != DsdTransportMode.NONE) {
                        requestedDsdMode
                    } else {
                        UsbdacSessionHost.resolveDsdMode(session.capabilities, dsdBitRate, channels, options.dsdMode)
                    }
                } else {
                    DsdTransportMode.NONE
                }
                if (dsdBitRate != null && effectiveDsdMode == DsdTransportMode.NONE) {
                    throw BitPerfectTransportException(
                        "dsd_unavailable",
                        kind = FailureKind.FORMAT_REJECTED,
                        awaitsHandback = true,
                    )
                }
                // On UAC3 BADD devices stuck in fixed-48 kHz or mic-only active config,
                // probe negotiation first and fall back to legacy configuration index 0 only if UNSUPPORTED
                // and not already rejected for this attachment/format.
                if (effectiveDsdMode == DsdTransportMode.NONE &&
                    session.capabilities.uacVersion == UacVersion.V3 &&
                    !UsbdacSessionHost.isUac3LegacyRejected(device.deviceId, rate, channels, sourceBits)
                ) {
                    val initialFormat = runCatching {
                        negotiateBestFormat(
                            session = session,
                            rate = rate,
                            channels = channels,
                            sourceBits = sourceBits,
                            convert = false,
                            dsdBitRate = null,
                            dsdMode = DsdTransportMode.NONE,
                            preferWiderContainer = preferWiderContainer,
                        )
                    }
                    if (initialFormat.isSuccess) {
                        preNegotiatedFormat = initialFormat.getOrNull()
                    } else {
                        val initialError = initialFormat.exceptionOrNull()
                        val unsupportedExact = (initialError as? BitPerfectTransportException)?.kind == FailureKind.FORMAT_REJECTED &&
                            initialError.message == RATE_NOT_OFFERED
                        if (unsupportedExact) {
                            runCatching { session.close(HandBack.RESTORE_ORIGINAL) }
                            val beforeFallbackTasks = UsbdacHintSession.snapshotTaskIds()
                            val fallbackPrep = tryOpenUac3LegacyFallback(
                                context = context,
                                device = device,
                                rate = rate,
                                channels = channels,
                                sourceBits = sourceBits,
                                options = sessionOptions,
                            )
                            if (fallbackPrep != null) {
                                session = fallbackPrep.session
                                sessionWorkerTids = UsbdacHintSession.discoverNativeWorkerTids(
                                    beforeFallbackTasks,
                                    UsbdacHintSession.snapshotTaskIds(),
                                )
                                preNegotiatedFormat = fallbackPrep.format
                                AppDiagnostics.recordUsb(
                                    "USB UAC3 legacy-config fallback opened: usb=$usbIds ${UsbdacTelemetry.setupSummary(session.capabilities.uacVersion, fallbackPrep.format)}",
                                )
                            } else {
                                UsbdacSessionHost.noteUac3LegacyRejected(device.deviceId, rate, channels, sourceBits)
                                if (!UsbdacSessionHost.awaitPendingCleanup(device.deviceId)) {
                                    throw BitPerfectTransportException(
                                        CLOSING_MESSAGE,
                                        kind = FailureKind.IO,
                                        awaitsHandback = true,
                                        retrySame = true,
                                    )
                                }
                                // Reopen original session so convert=true or clean FORMAT_REJECTED runs normally.
                                val beforeReopenTasks = UsbdacHintSession.snapshotTaskIds()
                                session = UsbdacSessionHost.openSession(context, device, sessionOptions)
                                sessionWorkerTids = UsbdacHintSession.discoverNativeWorkerTids(
                                    beforeReopenTasks,
                                    UsbdacHintSession.snapshotTaskIds(),
                                )
                            }
                        } else if (initialError != null && !convert) {
                            throw initialError
                        }
                    }
                }
                val name = session.info.productName.ifBlank { device.productName?.takeIf(String::isNotBlank) ?: "USB DAC" }
                // Apply saved listener level (hardware or software) before opening the stream.
                val restoredBeforeStream = restoreHardwareVolumeIfAvailable(session, device.deviceId, savedLevel)
                val initialSwLevel = if (restoredBeforeStream) {
                    DacMemory.START_CAP
                } else {
                    DacMemory.startLevel(savedLevel(VolumeKind.DIRECT_SOFTWARE))
                }
                return openStreamOnSession(
                    session = session,
                    rate = rate,
                    channels = channels,
                    sourceBits = sourceBits,
                    convert = convert,
                    dsdBitRate = dsdBitRate,
                    requestedDsdMode = effectiveDsdMode,
                    softwareVolumePreference = softwareVolume,
                    initialSoftwareLevel = initialSwLevel,
                    usbDeviceId = device.deviceId,
                    deviceName = name,
                    usbIds = usbIds,
                    options = sessionOptions,
                    keepAliveSpeaker = keepAliveSpeaker,
                    preNegotiatedFormat = preNegotiatedFormat,
                    preferWiderContainer = preferWiderContainer,
                    sessionWorkerTids = sessionWorkerTids,
                    restoreLateHardwareVolume = if (!restoredBeforeStream) {
                        { restoreHardwareVolumeIfAvailable(session, device.deviceId, savedLevel) }
                    } else {
                        null
                    },
                )
            } catch (error: Throwable) {
                runCatching { session.close(HandBack.RESTORE_ORIGINAL) }
                if (error is BitPerfectTransportException) throw error
                if (error is DacException) throw UsbdacSessionHost.mapException(error, claimed = true)
                throw BitPerfectTransportException(
                    error.message ?: "usb_open_failed",
                    error,
                    kind = FailureKind.IO,
                    awaitsHandback = true,
                )
            }
        }

        private fun tryOpenUac3LegacyFallback(
            context: Context,
            device: UsbDevice,
            rate: Int,
            channels: Int,
            sourceBits: Int,
            options: UsbdacSessionOptions,
        ): dev.usbdac.DacPlaybackPreparation? {
            val channelCandidates = if (channels == 1) listOf(1, 2) else listOf(channels)
            val depthCandidates = listOf(16, 24, 32).filter { it >= sourceBits }.ifEmpty { listOf(sourceBits) }
            for (ch in channelCandidates) {
                for (bits in depthCandidates) {
                    val req = StreamRequest.pcm(rate, ch, bits, RatePolicy.EXACT)
                    val prep = try {
                        UsbdacSessionHost.openPlaybackWithLegacyFallback(context, device, req, options)
                    } catch (error: BitPerfectTransportException) {
                        if (error.kind == FailureKind.FORMAT_REJECTED && error.message == RATE_NOT_OFFERED) {
                            // A failed fallback may leave an async PendingUsbConfigurationRestore;
                            // wait off-thread and finish it before probing the next depth candidate.
                            if (!UsbdacSessionHost.awaitPendingCleanup(device.deviceId)) {
                                throw BitPerfectTransportException(
                                    CLOSING_MESSAGE,
                                    error,
                                    kind = FailureKind.IO,
                                    awaitsHandback = true,
                                    retrySame = true,
                                )
                            }
                            continue
                        }
                        throw error
                    }
                    if (isSupportedPcmEncoding(prep.format.encoding)) return prep
                    runCatching { prep.close() }
                }
            }
            return null
        }

        private fun openStreamOnSession(
            session: DacSession,
            rate: Int,
            channels: Int,
            sourceBits: Int,
            convert: Boolean,
            dsdBitRate: Int?,
            requestedDsdMode: DsdTransportMode,
            softwareVolumePreference: Boolean,
            initialSoftwareLevel: Float,
            usbDeviceId: Int,
            deviceName: String,
            usbIds: String,
            options: UsbdacSessionOptions,
            keepAliveSpeaker: AudioDeviceInfo?,
            preNegotiatedFormat: StreamFormat?,
            preferWiderContainer: Boolean = false,
            sessionWorkerTids: IntArray = intArrayOf(),
            restoreLateHardwareVolume: (() -> Boolean)?,
        ): UsbdacDirectTransport {
            val resolvedFormat = preNegotiatedFormat ?: negotiateBestFormat(
                session = session,
                rate = rate,
                channels = channels,
                sourceBits = sourceBits,
                convert = convert,
                dsdBitRate = dsdBitRate,
                dsdMode = requestedDsdMode,
                preferWiderContainer = preferWiderContainer,
            )
            val beforeStreamTasks = UsbdacHintSession.snapshotTaskIds()
            val stream = try {
                session.openStream(resolvedFormat)
            } catch (error: DacException) {
                throw UsbdacSessionHost.mapException(error, claimed = true)
            }
            val streamWorkerTids = UsbdacHintSession.discoverNativeWorkerTids(
                beforeStreamTasks,
                UsbdacHintSession.snapshotTaskIds(),
            )
            val output: PcmOutput = if (requestedDsdMode == DsdTransportMode.DOP) {
                DsdDopOutput(
                    target = stream,
                    channels = resolvedFormat.channels,
                    slotBytes = resolvedFormat.subslotBytes,
                    confirmedDop = true,
                )
            } else {
                stream
            }
            // Hold stream paused until BitPerfectAudioSink explicitly calls play(), so
            // pre-buffered writes while the player is paused never auto-start audio.
            runCatching { output.pause() }
            // Per usbdac controls contract, some DACs only discover their Feature Unit once
            // openStream resolves the stream terminal; restore saved volume now while paused.
            restoreLateHardwareVolume?.invoke()
            return UsbdacDirectTransport(
                session = session,
                stream = stream,
                output = output,
                format = resolvedFormat,
                usbDeviceId = usbDeviceId,
                deviceName = deviceName,
                usbIds = usbIds,
                dsdMode = requestedDsdMode,
                softwareVolumePreference = softwareVolumePreference,
                initialSoftwareLevel = initialSoftwareLevel,
                dsdBitRate = dsdBitRate,
                options = options,
                keepAliveSpeaker = keepAliveSpeaker,
                sessionWorkerTids = sessionWorkerTids,
                streamWorkerTids = streamWorkerTids,
            )
        }

        private fun negotiateBestFormat(
            session: DacSession,
            rate: Int,
            channels: Int,
            sourceBits: Int,
            convert: Boolean,
            dsdBitRate: Int?,
            dsdMode: DsdTransportMode,
            preferWiderContainer: Boolean = false,
        ): StreamFormat {
            if (dsdMode == DsdTransportMode.NATIVE_DSD && dsdBitRate != null) {
                return try {
                    session.negotiate(StreamRequest.dsdNative(dsdBitRate, channels))
                } catch (error: DacException) {
                    throw UsbdacSessionHost.mapException(error, claimed = true)
                }
            }
            if (dsdMode == DsdTransportMode.DOP && dsdBitRate != null) {
                return try {
                    session.negotiate(StreamRequest.dop(dsdBitRate, channels))
                } catch (error: DacException) {
                    throw UsbdacSessionHost.mapException(error, claimed = true)
                }
            }
            val caps = session.capabilities
            val channelCandidates = buildList {
                add(channels)
                if (channels == 1 && 2 in caps.channelCounts) add(2)
            }
            val availableDepths = caps.pcmBitDepths.ifEmpty { listOf(16, 24, 32) }.distinct()
            val exactDepths = availableDepths.filter { it >= sourceBits }.let {
                if (preferWiderContainer) it.sortedDescending() else it.sorted()
            }
            val narrowerDepths = if (convert) availableDepths.filter { it < sourceBits }.sortedDescending() else emptyList()
            val depthOrder = (exactDepths + narrowerDepths).ifEmpty { listOf(sourceBits) }

            var lastError: DacException? = null
            // First try exact rate across lossless (then narrower if convert) depths and channel counts.
            for (ch in channelCandidates) {
                for (bits in depthOrder) {
                    if (!convert && bits < sourceBits) continue
                    try {
                        val candidate = session.negotiate(StreamRequest.pcm(rate, ch, bits, RatePolicy.EXACT))
                        if (isSupportedPcmEncoding(candidate.encoding)) return candidate
                        lastError = DacException(DacErrorCode.UNSUPPORTED, "Unsupported PCM encoding ${candidate.encoding}")
                    } catch (error: DacException) {
                        lastError = error
                        if (error.code == DacErrorCode.DEVICE_LOST || error.code == DacErrorCode.VOLUME_UNAVAILABLE) {
                            throw UsbdacSessionHost.mapException(error, claimed = true)
                        }
                    }
                }
            }
            // With conversion allowed, ask usbdac for nearest supported rate.
            if (convert) {
                for (ch in channelCandidates) {
                    for (bits in depthOrder) {
                        try {
                            val candidate = session.negotiate(StreamRequest.pcm(rate, ch, bits, RatePolicy.NEAREST_SUPPORTED))
                            if (isSupportedPcmEncoding(candidate.encoding)) return candidate
                            lastError = DacException(DacErrorCode.UNSUPPORTED, "Unsupported PCM encoding ${candidate.encoding}")
                        } catch (error: DacException) {
                            lastError = error
                            if (error.code == DacErrorCode.DEVICE_LOST || error.code == DacErrorCode.VOLUME_UNAVAILABLE) {
                                throw UsbdacSessionHost.mapException(error, claimed = true)
                            }
                        }
                    }
                }
            }
            throw lastError?.let { UsbdacSessionHost.mapException(it, claimed = true) }
                ?: BitPerfectTransportException(RATE_NOT_OFFERED, kind = FailureKind.FORMAT_REJECTED, awaitsHandback = true)
        }

        internal fun mapStreamFailure(error: DacException): TransportFailure = TransportFailure(
            kind = UsbdacSessionHost.failureKindFor(error.code),
            message = OutputDiagnostics.sanitize(error.detail.ifBlank { error.code.name }, 96),
            disconnected = error.code == DacErrorCode.DEVICE_LOST,
        )
    }
}
