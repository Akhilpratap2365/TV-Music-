/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.playback.audio.bitperfect

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioManager
import android.os.Build
import android.os.Looper
import android.util.Log
import com.music.bitchord.BuildConfig
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.data.settings.BuiltInDacMode
import com.music.bitchord.data.settings.UsbBufferProfile
import com.music.bitchord.data.settings.UsbCompatibilityMode
import com.music.bitchord.data.settings.UsbDsdMode
import com.music.bitchord.playback.AudioRouting
import com.music.bitchord.playback.audio.bitperfect.route.AndroidUsbSnapshot
import com.music.bitchord.playback.audio.bitperfect.route.AndroidWarmup
import com.music.bitchord.playback.audio.bitperfect.route.DeviceProfiles
import com.music.bitchord.playback.audio.bitperfect.route.DeviceSnapshot
import com.music.bitchord.playback.audio.bitperfect.route.OutputRoutePlanner
import com.music.bitchord.playback.audio.bitperfect.route.OutputSupervisor
import com.music.bitchord.playback.audio.bitperfect.route.RouteCandidate
import com.music.bitchord.playback.audio.bitperfect.route.RouteMemory
import com.music.bitchord.playback.audio.bitperfect.route.RoutePlan
import com.music.bitchord.playback.audio.bitperfect.route.RoutingInputs
import com.music.bitchord.playback.audio.bitperfect.route.SettingsSnapshot
import com.music.bitchord.playback.audio.bitperfect.route.SkipReason
import com.music.bitchord.playback.audio.bitperfect.route.StreamFormat
import com.music.bitchord.playback.audio.bitperfect.route.UsbArrival
import com.music.bitchord.playback.audio.bitperfect.route.UsbDirectSnapshot
import com.music.bitchord.playback.audio.bitperfect.route.WiredSnapshot
import com.music.bitchord.playback.audio.bitperfect.usb.ExactPcmSupport
import com.music.bitchord.playback.audio.bitperfect.usb.PersistedDsdCapabilities
import com.music.bitchord.playback.audio.bitperfect.usb.UsbDirectDevices
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacDirectTransport
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacNativeGuard
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacSessionHost
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacSessionOptions
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacSilentKeepAlive
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacTelemetry
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Why Bit-Perfect / Direct USB is currently paused or waiting rather than streaming exclusively. */
enum class DirectUsbBlockReason {
    DOLBY_ATMOS,
    PERMISSION_NEEDED,
    VOLUME_APPROVAL_NEEDED,
    USB_HOST_UNAVAILABLE,
    CAR_PROJECTION,
    NON_USB_OUTPUT,
    MULTICHANNEL,
    UNSUPPORTED_FORMAT,
    TEMPORARY_HOLD,
    WIRED_STANDARD_SELECTED,
    NATIVE_UNAVAILABLE,
}

/** What a [BitPerfectAudioSink] asks of [BitPerfectOutput], kept narrow so a test can stand in for it. */
internal interface BitPerfectOutputs {
    fun canOpen(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any): Boolean

    fun canOpenRawDsd(dsdBitRate: Int, channels: Int, requester: Any): Boolean = false

    fun open(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any): BitPerfectTransport

    fun openRawDsd(dsdBitRate: Int, channels: Int, requester: Any): BitPerfectTransport =
        throw BitPerfectTransportException("unsupported", kind = FailureKind.FORMAT_REJECTED)

    fun noteRawDsdFailed() = Unit

    fun release(requester: Any)

    fun publish(status: BitPerfectOutput.Status, requester: Any)

    fun publishIdle(requester: Any)

    fun isPolicyCurrent(transport: BitPerfectTransport): Boolean = true

    /** What changed under [transport], for the log; null while its policy still holds. */
    fun policyChange(transport: BitPerfectTransport): String? =
        if (isPolicyCurrent(transport)) null else "unknown"

    /** A new stream may try every candidate again. */
    fun newStream() = Unit

    /**
     * Records that [transport] failed. True when another candidate remains, so
     * the sink should release this one and [open] again.
     */
    fun recover(transport: BitPerfectTransport, reason: TransportFailure, requester: Any): Boolean = false

    fun reportAndroidMixerFallback(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) = Unit

    /** See [BitPerfectOutput.normalOutputPending]. */
    fun normalOutputPending(): Boolean

    /**
     * Whether the reopen after a failure must still wait. Direct USB tried again
     * on the same DAC waits only a short settle; anything else waits for
     * [normalOutputPending].
     */
    fun reopenPending(): Boolean = normalOutputPending()

    /** Called when [BitPerfectAudioSink] stops waiting to reopen at the failover time limit. */
    fun onFailoverTimeout(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) = Unit

    /** The volume the sink must apply to [transport]'s samples; null when it applies none. */
    fun softwareLevel(transport: BitPerfectTransport): Float? = null

    /** Linear gain the sink must apply to [transport]'s samples; null when it applies none. */
    fun softwareGain(transport: BitPerfectTransport): Double? =
        softwareLevel(transport)?.let(BitPerfectPcm::softwareGain)

    /** The share of the signal let through on [transport] while Android's volume cannot be lowered. */
    fun reductionGain(transport: BitPerfectTransport): Float = 1f

    /** The same for normal output. */
    fun normalReductionGain(): Float = 1f

    /** Silence to play on [transport] before the music; 0 when none is due. */
    fun leadInMs(transport: BitPerfectTransport): Int = 0

    /** The silence asked for on [transport] has been played through. */
    fun leadInPlayed(transport: BitPerfectTransport) = Unit

    /** Called once when [transport] confirms advancing audio on its verified route. */
    fun onTransportAdvancing(transport: BitPerfectTransport) = Unit

    /** The DAC may have switched away, so the next open is due its silence again. */
    fun forgetLeadIn() = Unit

    /**
     * Stops [requester]'s output but keeps the DAC claimed for its next open. True
     * when kept; otherwise the transport is still open, to be closed and released.
     */
    fun park(requester: Any): Boolean = false

    /** Gives back whatever [requester] left parked. */
    fun discardParked(requester: Any) = Unit

    /** Another app holds the audio, so an idle DAC is given up quickly. */
    fun audioTakenByAnotherApp(): Boolean = false

    /** Counts the listener's play and pause presses; see [FocusHandoff]. */
    fun listenerActions(): Int = 0
}

/**
 * Process-wide owner of the one exclusive output. [OutputRoutePlanner] decides
 * which outputs a stream may use and an [OutputSupervisor] per sink walks them;
 * this object gathers the device facts for the first and opens what the second
 * picks.
 *
 * Both crossfade players build a [BitPerfectAudioSink], but a DAC opened
 * bit-perfect has room for a single stream: Android's bit-perfect mixer
 * mutes everything else, and a claimed USB interface belongs to one handle.
 * Whichever sink opens first holds it until it releases; the other is told
 * no and stays on the ordinary path.
 *
 * A candidate that failed is remembered in [RouteMemory], so a track that keeps
 * failing is not retried on every buffer.
 */
internal object BitPerfectOutput {

    private const val TAG = "BitPerfectOutput"
    const val NO_ANDROID_MIXER_PROFILE = "no_android_mixer_profile"
    const val ANDROID_MIXER_FORMAT_MISMATCH = "android_mixer_format_mismatch"
    const val ANDROID_MIXER_REJECTED = "android_mixer_rejected"
    const val DIRECT_ROUTED_TO_MIXER = "direct_routed_to_mixer"
    private const val MAX_RATE_ATTEMPTS = 3
    /** How long a stopped Direct USB stream may wait for the next one. */
    private const val PARK_MS = 1_500L
    private const val WIRED_ATTACHMENT = "wired:"
    private const val ANDROID_USB_ATTACHMENT = RouteMemory.ANDROID_ATTACHMENT

    data class Status(
        val active: Boolean = false,
        val driver: String? = null,
        val deviceName: String? = null,
        val sampleRateHz: Int = 0,
        val outputBits: Int = 0,
        val channelCount: Int = 0,
        val validOutputBits: Int = 0,
        val dacOutputVerified: Boolean = false,
        val sourceBits: Int = 0,
        val sourceRateHz: Int = 0,
        /** False once any sample of the current track had to be rounded. */
        val exact: Boolean = true,
        /**
         * The DAC can't take this track as it is, so it is being converted to
         * the best format the DAC has. Never [exact]: check this one first.
         */
        val dacLimited: Boolean = false,
        /** Why the last attempt fell back to normal output, if it did. */
        val fallbackReason: String? = null,
        val openingUsb: Boolean = false,
        val androidMixerOutputVerified: Boolean = false,
        val exclusiveOutputVerified: Boolean = false,
        val generation: Long? = null,
        val selectedVolumeMode: UsbVolumeMode? = null,
        val appliedGain: Float = 1f,
        val verification: TransportVerification? = null,
        val streamElapsedMs: Long = 0L,
        val wireIsFloat: Boolean = false,
    )

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _ready = MutableStateFlow(false)

    /**
     * Whether the selected mode has its device attached, so lossless tracks
     * will be going to the exclusive output: a USB DAC for either USB mode,
     * wired headphones for the built-in DAC. What settings fade and what
     * stops asking for Dolby Atmos follow this, not the bare mode — with the
     * mode on and nothing plugged in, everything plays as normal and should
     * look it.
     */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _dacAttached = MutableStateFlow(false)

    /** Whether a USB DAC or a wired output that ReChord keeps settings for is plugged in. */
    val dacAttached: StateFlow<Boolean> = _dacAttached.asStateFlow()

    private val _directUsbBlockReason = MutableStateFlow<DirectUsbBlockReason?>(null)

    /** Active reason Bit-Perfect / Direct USB is paused or waiting; null when OFF or actively streaming. */
    val directUsbBlockReason: StateFlow<DirectUsbBlockReason?> = _directUsbBlockReason.asStateFlow()

    /** Called when an active or parked Direct USB DAC physically detaches (Android sends no BECOMING_NOISY). */
    @Volatile var onDirectUsbDetached: (() -> Unit)? = null

    /**
     * Called outside [BitPerfectOutput]'s monitor when an explicit retry or a bounded
     * post-hold reclaim needs [OutputTriggers] to rebuild players onto Direct USB.
     */
    @Volatile var onRebuildRequested: (() -> Unit)? = null

    /** True while Android's UsbManager still lists an attached USB audio device. */
    fun isUsbAttached(context: Context): Boolean =
        UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) != null

    /** Only looks: safe to call from a screen, before playback has started anything. */
    fun refreshDacAttached(context: Context) {
        val app = context.applicationContext
        val audio = app.getSystemService(AudioManager::class.java)
        _dacAttached.value = UsbDirectDevices.manager(app)?.let(UsbDirectDevices::audioDevice) != null ||
            audio?.let(MixerTransport::usbDevice) != null ||
            audio?.let(ExclusiveTransport::wiredHiResDevice) != null
        synchronized(this) {
            appContextForApprovals = app
            recomputeBlockReasonLocked()
        }
    }

    /** Detaches and closes any parked USB DAC claim (used when entering Android Auto, Cast, or Wear OS). */
    fun releaseParked() {
        val held = synchronized(this) { detachParkedLocked() }
        closeParkedAsync(held)
    }

    /** Fed by the session player; read by the sinks. Releases parked USB claims immediately on focus loss. */
    val focus = FocusHandoff(onTaken = {
        val held = synchronized(this) { detachParkedLocked() }
        closeParkedAsync(held)
    })

    private var watching = false

    /** Starts following the attached devices; [refreshReady] covers the mode and USB. */
    @Synchronized
    fun watch(context: Context) {
        if (watching) return
        watching = true
        val app = context.applicationContext
        DeviceProfiles.init(app)
        app.contentResolver.registerContentObserver(
            android.provider.Settings.System.CONTENT_URI,
            true,
            object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = onMediaVolumeChanged(app)
            },
        )
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                app,
                object : android.content.BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: android.content.Intent) {
                        if (intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) == AudioManager.STREAM_MUSIC) {
                            onMediaVolumeChanged(app)
                        }
                    }
                },
                android.content.IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
                androidx.core.content.ContextCompat.RECEIVER_EXPORTED,
            )
        }
        // Device changes are the playback service's to report, once it has noted
        // which output arrived: [refreshReady] depends on that order.
        refreshReady(app)
    }

    private var lastOutputMode: BitPerfectMode? = null
    private var lastAndroidUsbId: Int? = null
    @Volatile private var effectiveMode: BitPerfectMode = BitPerfectMode.OFF

    private const val ROUTE_CHECK_INTERVAL_MS = 1_000L
    private const val CAPABILITY_PREFS = "rechord_dac_capabilities"
    private const val WIRED_CAP_PREFIX = "wired_v2_"
    private const val LEGACY_WIRED_CAP_PREFIX = "wired_"
    private const val MEMORY_PREFS = "rechord_dac_memory"
    private const val LEGACY_VOLUME_PREFIX = "usb_sw_vol_"
    private const val USB_DSD_CAP_PREFIX = "usb_dsd_"
    private val probeExecutor = Executors.newSingleThreadExecutor { Thread(it, "ReChord-DAC-probe") }

    internal data class WiredCapabilities(
        val key: String,
        val aaudioExclusiveSupported: Boolean,
        val directRatesByDepth: Map<Int, Set<Int>>,
    )

    @Volatile private var wiredCapabilities: WiredCapabilities? = null
    @Volatile private var probingWiredKey: String? = null
    private var wiredProbeGeneration: Long = 0L

    /** Clears wired route-memory entries so a mode change re-evaluates without wiping probed capabilities. */
    @Synchronized
    fun invalidateWiredRouteMemory() {
        routeMemory.invalidate { it.attachment.startsWith(WIRED_ATTACHMENT) }
        routeExhausted = false
    }

    /** Clears cached wired capabilities and wired route-memory entries so a reset re-probes cleanly. */
    @Synchronized
    fun invalidateWiredCapabilities(context: Context) {
        wiredProbeGeneration++
        wiredCapabilities = null
        probingWiredKey = null
        routeMemory.invalidate { it.attachment.startsWith(WIRED_ATTACHMENT) }
        routeExhausted = false
        val prefs = context.applicationContext.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE)
        val staleKeys = prefs.all.keys.filter {
            it.startsWith(WIRED_CAP_PREFIX) || it.startsWith(LEGACY_WIRED_CAP_PREFIX)
        }
        if (staleKeys.isNotEmpty()) {
            prefs.edit().apply { staleKeys.forEach(::remove) }.apply()
        }
    }

    /** Applies a Built-in DAC / headphone jack override immediately, even when PlaybackService is stopped. */
    fun onBuiltInDacModeChanged(context: Context) {
        val app = context.applicationContext
        AudioRouting.clearBuiltInOutputSelection()
        invalidateWiredRouteMemory()
        refreshReady(app)
        refreshDacAttached(app)
    }

    private val _usbHasHardwareVolume = MutableStateFlow(false)
    val usbHasHardwareVolume: StateFlow<Boolean> = _usbHasHardwareVolume.asStateFlow()

    private fun wiredKey(device: android.media.AudioDeviceInfo): String {
        val addr = if (Build.VERSION.SDK_INT >= 28) device.address.orEmpty() else ""
        return "${Build.FINGERPRINT}|${device.type}|$addr|${device.productName}"
    }

    private fun loadWiredCapabilities(context: Context, key: String): WiredCapabilities? {
        val encoded = context.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE)
            .getString("$WIRED_CAP_PREFIX$key", null) ?: return null
        var aaudio = false
        val rates = LinkedHashMap<Int, Set<Int>>()
        for (part in encoded.split(';')) {
            if (part.startsWith("ex=")) {
                aaudio = part.substringAfter("ex=") == "1"
            } else if (':' in part) {
                val rate = part.substringBefore(':').toIntOrNull() ?: continue
                val depths = part.substringAfter(':').split(',').mapNotNullTo(LinkedHashSet()) { it.toIntOrNull() }
                if (depths.isNotEmpty()) rates[rate] = depths
            }
        }
        return WiredCapabilities(key, aaudio, rates)
    }

    private fun saveWiredCapabilities(context: Context, caps: WiredCapabilities) {
        val encoded = buildString {
            append("ex=").append(if (caps.aaudioExclusiveSupported) '1' else '0')
            for ((rate, depths) in caps.directRatesByDepth) {
                append(';').append(rate).append(':').append(depths.joinToString(","))
            }
        }
        context.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE).edit()
            .putString("$WIRED_CAP_PREFIX${caps.key}", encoded)
            .remove("$LEGACY_WIRED_CAP_PREFIX${caps.key}")
            .apply()
    }

    private fun ensureWiredCapabilities(context: Context, audio: AudioManager?) {
        val wired = audio?.let(ExclusiveTransport::wiredHiResDevice)
        if (wired == null) {
            wiredCapabilities = null
            probingWiredKey = null
            return
        }
        val key = wiredKey(wired)
        if (wiredCapabilities?.key == key) return
        val cached = loadWiredCapabilities(context, key)
        if (cached != null) {
            wiredCapabilities = cached
            return
        }
        // AudioManager.getDirectPlaybackSupport queries the current active route;
        // do not probe or persist wired capabilities while Bluetooth or USB is active.
        val allOutputs = runCatching { audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
        val activeKind = allOutputs
            ?.let { AudioRouting.activeOf(it, null) }
            ?.let { AudioRouting.kindOf(it, allOutputs) }
        if (activeKind != AudioRouting.Kind.WIRED) return
        // Never open a competing AAudio Exclusive probe while an ExclusiveTransport is active:
        // Android either denies exclusive sharing (permanently recording ex=0) or disconnects live playback.
        if (active is ExclusiveTransport) return
        if (probingWiredKey == key) return
        probingWiredKey = key
        val probeGen = wiredProbeGeneration
        val isPromotedBuiltIn = AudioRouting.isBuiltInDapSink(wired.type, allOutputs.map { it.type })
        val app = context.applicationContext
        probeExecutor.execute {
            val profile = DeviceProfiles.forWiredJack(
                productName = wired.productName?.toString().orEmpty(),
                isPromotedBuiltInSink = isPromotedBuiltIn,
            )
            val directMap = if (Build.VERSION.SDK_INT >= 29) {
                DirectAudioTrackTransport.probeCapabilities(allowFloat = profile.allowFloatDirectPcm)
            } else {
                emptyMap()
            }
            val aborted = synchronized(this@BitPerfectOutput) {
                val shouldAbort = active is ExclusiveTransport || wiredProbeGeneration != probeGen
                if (shouldAbort && probingWiredKey == key && wiredProbeGeneration == probeGen) {
                    probingWiredKey = null
                }
                shouldAbort
            }
            if (aborted) return@execute
            val aaudioOk = if (Build.VERSION.SDK_INT >= 27) {
                runCatching {
                    ExclusiveTransport.open(audio, 48_000, 2, 16, convert = true).close()
                    true
                }.getOrDefault(false)
            } else {
                false
            }
            val probed = WiredCapabilities(key, aaudioOk, directMap)
            var persisted = false
            synchronized(this@BitPerfectOutput) {
                if (probingWiredKey == key && wiredProbeGeneration == probeGen) {
                    probingWiredKey = null
                    if (active !is ExclusiveTransport) {
                        wiredCapabilities = probed
                        saveWiredCapabilities(app, probed)
                        persisted = true
                        recomputeReady()
                    }
                }
            }
            if (persisted) {
                Log.i(
                    TAG,
                    "Probed & persisted wired DAC (${wired.productName}): aaudioExclusive=$aaudioOk, directRates=${directMap.keys}",
                )
            }
        }
    }

    private fun selectedOutputKind(audio: AudioManager?): AudioRouting.Kind? {
        // Remembered with the pick: Direct USB hides the picked DAC from Android.
        AudioRouting.selectedKind?.let { return it }
        val selectedId = AudioRouting.selectedId.value ?: return null
        val allOutputs = audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) ?: return null
        val device = allOutputs.firstOrNull { it.id == selectedId } ?: return null
        return AudioRouting.kindOf(device, allOutputs)
    }

    private fun hasBluetoothOutput(audio: AudioManager?): Boolean =
        audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.any {
            AudioRouting.kindOf(it.type) == AudioRouting.Kind.BLUETOOTH
        } == true

    internal fun isCarProjectionNow(context: Context, audio: AudioManager?): Boolean =
        isCarProjection(context, audio)

    private fun isCarProjection(context: Context, audio: AudioManager?): Boolean =
        AudioRouting.refreshCarMode(context, audio)

    /**
     * Resolves the active bit-perfect driver for the user's configured mode,
     * automatically engaging built-in Hi-Res (AAudio Exclusive) on wired/DAP
     * outputs when no USB DAC is routed, following the Audio Output
     * Picker and then the newest connection.
     */
    internal fun resolveEffectiveMode(
        configuredMode: BitPerfectMode,
        selectedOutputKind: AudioRouting.Kind?,
        hasUsbDirectDevice: Boolean,
        hasAndroidUsbDevice: Boolean,
        hasWiredHiResDevice: Boolean,
        hasBluetoothOutput: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT,
        wiredHiResDriver: com.music.bitchord.data.settings.WiredHiResDriver = AppSettings.wiredHiResDriver.value,
        newestOutputKind: AudioRouting.Kind? = null,
        isCarProjection: Boolean = false,
        remoteSpeakerActive: Boolean = false,
    ): BitPerfectMode = com.music.bitchord.playback.audio.AudioPathPlanner.resolveEffectiveBitPerfectMode(
        configuredMode = configuredMode,
        wiredHiResDriver = wiredHiResDriver,
        selectedOutputKind = selectedOutputKind,
        newestOutputKind = newestOutputKind,
        hasUsbDirectDevice = hasUsbDirectDevice,
        hasAndroidUsbDevice = hasAndroidUsbDevice,
        hasWiredHiResDevice = hasWiredHiResDevice,
        hasBluetoothOutput = hasBluetoothOutput,
        sdkInt = sdkInt,
        isCarProjection = isCarProjection,
        remoteSpeakerActive = remoteSpeakerActive,
    )

    private fun effectiveConfiguredMode(): BitPerfectMode = AppSettings.effectiveBitPerfectMode()

    private fun resolveEffectiveMode(context: Context, audio: AudioManager?): BitPerfectMode {
        val carProjection = isCarProjection(context, audio)
        val configuredMode = effectiveConfiguredMode()
        if (configuredMode == BitPerfectMode.OFF || AudioRouting.remoteSpeakerActive) return BitPerfectMode.OFF
        val hasDirect = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) != null
        val hasAndroidUsb = Build.VERSION.SDK_INT >= 34 && audio?.let(MixerTransport::usbDevice) != null
        val hasWired = audio?.let(ExclusiveTransport::wiredHiResDevice) != null
        return resolveEffectiveMode(
            configuredMode = configuredMode,
            selectedOutputKind = selectedOutputKind(audio),
            newestOutputKind = AudioRouting.newestKind,
            hasUsbDirectDevice = hasDirect,
            hasAndroidUsbDevice = hasAndroidUsb,
            hasWiredHiResDevice = hasWired,
            hasBluetoothOutput = hasBluetoothOutput(audio),
            isCarProjection = carProjection,
            remoteSpeakerActive = AudioRouting.remoteSpeakerActive,
        )
    }

    @Synchronized
    fun refreshReady(context: Context) {
        appContextForApprovals = context.applicationContext
        val audio = context.getSystemService(AudioManager::class.java)
        val mode = resolveEffectiveMode(context, audio)
        effectiveMode = mode
        val usbSettings = syncRouteMemory(context, audio)
        ensureWiredCapabilities(context, audio)
        val androidUsb = if (mode == BitPerfectMode.USB_ANDROID && Build.VERSION.SDK_INT >= 34) {
            audio?.let(MixerTransport::usbDevice)
        } else null
        if (mode != lastOutputMode || androidUsb?.id != lastAndroidUsbId) {
            if (active == null) _status.value = Status()
            lastOutputMode = mode
            lastAndroidUsbId = androidUsb?.id
        }
        val attached = when (mode) {
            BitPerfectMode.OFF -> false
            BitPerfectMode.USB_ANDROID -> Build.VERSION.SDK_INT >= 34 && audio != null && androidUsb != null && (
                !MixerTransport.bitPerfectProfiles(audio, androidUsb).isNullOrEmpty() ||
                    (mediaTargetsUsb(audio) && run {
                        val allowFloat = DeviceProfiles.forUsbOutput(
                            androidUsb.productName?.toString().orEmpty(),
                        ).allowFloatDirectPcm
                        DirectAudioTrackTransport.candidateDepths(allowFloat = allowFloat).any {
                            DirectAudioTrackTransport.supports(48_000, 2, it, allowFloat = allowFloat) ||
                                DirectAudioTrackTransport.supports(44_100, 2, it, allowFloat = allowFloat)
                        }
                    }) ||
                    (androidWarmupSince()?.let { it in 0 until AndroidWarmup.WINDOW_MS } == true)
                )
            // Android's own driver lets go of the DAC while this one streams,
            // so it is looked for as a USB device, not an audio output.
            BitPerfectMode.USB_DIRECT ->
                UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) != null
            BitPerfectMode.DAP_EXCLUSIVE -> Build.VERSION.SDK_INT >= 27 &&
                audio?.let(ExclusiveTransport::wiredHiResDevice) != null
        }
        this.attached = attached
        refreshDacAttached(context)
        val directDevice = if (mode == BitPerfectMode.USB_DIRECT) {
            UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
        } else null
        applySavedDriver(context, audio)
        refreshLeadIn(context, audio)
        refreshRateSwitching(context)
        refreshUsbOptions(context)
        // A parked claim lasts only while Direct USB would still open it the same way.
        val staleParked = parkedStream?.let { held ->
            if (!isParkedPolicyCurrent(held)) detachParkedLocked { it === held } else null
        }
        closeParkedAsync(staleParked)
        // A DAC that has left owes nothing. One still here is asked again only when
        // Direct USB or the mixer gives it back, not as the driver is being settled.
        if (!usbDacPresent(context)) forgetMediaVolume()
        leaveMediaIfOffDac(context)
        armMediaVolume(context)
        applyMediaVolume(context)
        refreshFixedVolumeDevice(context, directDevice)
        val direct = active as? UsbdacDirectTransport
        val attachment = usbSettings.attachment
        if (directDevice != null && direct != null && direct.usbDeviceId == directDevice.deviceId &&
            attachment != null && attachment.matches(directDevice) && attachment.permitted &&
            OutputRoutePlanner.volumeMode(
                direct.volume != null, usbSettings.softwareVolume, attachment.fixedApproved,
            ) == null
        ) {
            offerFixedVolumeApproval()
        }
        recomputeReady()
    }

    @Volatile private var appContextForApprovals: Context? = null
    @Volatile private var attached = false

    /**
     * Re-derived whenever any of its inputs moves — the mode, the attached
     * device, or the output opening and closing — rather than only on device
     * events. Computed once at the moment the mode went off, it caught the
     * stream that was still closing and stayed true with the mode off.
     */
    private fun recomputeReady() {
        _ready.value = effectiveMode != BitPerfectMode.OFF && !routeExhausted &&
            (attached || _status.value.active)
        recomputeBlockReasonLocked()
    }

    private var lastPlannedChannels: Int? = null
    private var lastDirectPlanSkips: List<SkipReason> = emptyList()

    /** Pure JVM-testable resolver for all 11 Bit-Perfect / Direct USB gates. */
    internal fun resolveBlockReason(
        configuredMode: BitPerfectMode,
        dolbyAtmos: Boolean,
        effectiveMode: BitPerfectMode,
        statusActive: Boolean,
        activeDriver: String?,
        nativeAvailable: Boolean,
        isCarProjection: Boolean,
        selectedOutputKind: AudioRouting.Kind?,
        newestOutputKind: AudioRouting.Kind?,
        hasUsbDirectDevice: Boolean,
        hasAndroidUsbDevice: Boolean,
        hasWiredHiResDevice: Boolean,
        wiredHiResDriver: com.music.bitchord.data.settings.WiredHiResDriver,
        directPermitted: Boolean,
        volumeApprovalNeeded: Boolean,
        systemOutputHold: Boolean,
        lastChannels: Int?,
        lastPlanSkips: List<SkipReason>,
        remoteSpeakerActive: Boolean = false,
        statusExact: Boolean = false,
        statusDacLimited: Boolean = false,
    ): DirectUsbBlockReason? {
        if (configuredMode == BitPerfectMode.OFF || remoteSpeakerActive) return null
        if (dolbyAtmos) return DirectUsbBlockReason.DOLBY_ATMOS
        if (statusActive) {
            if (configuredMode != BitPerfectMode.USB_DIRECT ||
                activeDriver == BitPerfectDriver.USB_DIRECT.label ||
                (statusExact && !statusDacLimited)
            ) {
                return null
            }
        }
        if (isCarProjection) return DirectUsbBlockReason.CAR_PROJECTION
        if (configuredMode == BitPerfectMode.USB_DIRECT) {
            if (!nativeAvailable) return DirectUsbBlockReason.NATIVE_UNAVAILABLE
            val activeKind = selectedOutputKind ?: newestOutputKind
            if (activeKind != null && activeKind != AudioRouting.Kind.USB && (hasUsbDirectDevice || hasAndroidUsbDevice)) {
                return DirectUsbBlockReason.NON_USB_OUTPUT
            }
            if (!hasUsbDirectDevice && hasAndroidUsbDevice) {
                return DirectUsbBlockReason.USB_HOST_UNAVAILABLE
            }
            if (hasUsbDirectDevice) {
                if (!directPermitted) return DirectUsbBlockReason.PERMISSION_NEEDED
                if (volumeApprovalNeeded) return DirectUsbBlockReason.VOLUME_APPROVAL_NEEDED
            }
        }
        if (hasWiredHiResDevice && !hasUsbDirectDevice && !hasAndroidUsbDevice &&
            wiredHiResDriver == com.music.bitchord.data.settings.WiredHiResDriver.STANDARD_AUDIO_TRACK
        ) {
            return DirectUsbBlockReason.WIRED_STANDARD_SELECTED
        }
        val routeKind = selectedOutputKind ?: newestOutputKind
        if (effectiveMode == BitPerfectMode.OFF && routeKind != null &&
            routeKind != AudioRouting.Kind.USB &&
            !(routeKind == AudioRouting.Kind.WIRED && hasWiredHiResDevice)
        ) {
            return DirectUsbBlockReason.NON_USB_OUTPUT
        }
        if (hasUsbDirectDevice || hasAndroidUsbDevice) {
            if (lastChannels != null && lastChannels > 2) return DirectUsbBlockReason.MULTICHANNEL
            if (systemOutputHold) return DirectUsbBlockReason.TEMPORARY_HOLD
            if (SkipReason.VOLUME_APPROVAL_NEEDED in lastPlanSkips) return DirectUsbBlockReason.VOLUME_APPROVAL_NEEDED
            if (SkipReason.PERMISSION_NEEDED in lastPlanSkips) return DirectUsbBlockReason.PERMISSION_NEEDED
            if (SkipReason.UNSUPPORTED in lastPlanSkips) return DirectUsbBlockReason.UNSUPPORTED_FORMAT
            if (SkipReason.FAILED in lastPlanSkips || SkipReason.STALLED in lastPlanSkips) {
                return DirectUsbBlockReason.TEMPORARY_HOLD
            }
        }
        return null
    }

    private fun recomputeBlockReasonLocked() {
        val configuredMode = AppSettings.bitPerfectMode.value
        val dolbyAtmos = AppSettings.dolbyAtmos.value
        if (configuredMode == BitPerfectMode.OFF) {
            _directUsbBlockReason.value = null
            return
        }
        if (dolbyAtmos) {
            _directUsbBlockReason.value = DirectUsbBlockReason.DOLBY_ATMOS
            return
        }
        val status = _status.value
        if (status.active &&
            (configuredMode != BitPerfectMode.USB_DIRECT ||
                status.driver == BitPerfectDriver.USB_DIRECT.label ||
                (status.exact && !status.dacLimited))
        ) {
            _directUsbBlockReason.value = null
            return
        }
        val ctx = appContextForApprovals
        val audio = ctx?.getSystemService(AudioManager::class.java)
        val usbManager = ctx?.let(UsbDirectDevices::manager)
        val directDevice = usbManager?.let(UsbDirectDevices::audioDevice)
        val hasDirect = directDevice != null
        val hasAndroidUsb = audio?.let(MixerTransport::usbDevice) != null
        val hasWired = audio?.let(ExclusiveTransport::wiredHiResDevice) != null
        val directPermitted = directDevice != null && usbManager.hasPermission(directDevice)
        val hardwareKnownMissing = if (ctx != null && directDevice != null) {
            val caps = UsbdacSessionHost.cachedCapabilities(directDevice.deviceId)
            val prefs = ctx.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE)
            val prefKey = "usb_hw_vol_${deviceKey(directDevice)}"
            when {
                caps != null -> !caps.hasHardwareVolume
                prefs.contains(prefKey) -> !prefs.getBoolean(prefKey, false)
                else -> false
            }
        } else {
            false
        }
        val volumeApprovalNeeded = ctx != null && directDevice != null &&
            hardwareKnownMissing &&
            !AppSettings.usbSoftwareVolume.value &&
            !isFixedVolumeApproved(ctx, directDevice)
        _directUsbBlockReason.value = resolveBlockReason(
            configuredMode = configuredMode,
            dolbyAtmos = false,
            effectiveMode = effectiveMode,
            statusActive = status.active,
            activeDriver = status.driver,
            nativeAvailable = UsbdacNativeGuard.available,
            isCarProjection = ctx != null && isCarProjection(ctx, audio),
            selectedOutputKind = selectedOutputKind(audio),
            newestOutputKind = AudioRouting.newestKind,
            hasUsbDirectDevice = hasDirect,
            hasAndroidUsbDevice = hasAndroidUsb,
            hasWiredHiResDevice = hasWired,
            wiredHiResDriver = AppSettings.wiredHiResDriver.value,
            directPermitted = directPermitted,
            volumeApprovalNeeded = volumeApprovalNeeded,
            systemOutputHold = systemOutputOnly,
            lastChannels = lastPlannedChannels,
            lastPlanSkips = lastDirectPlanSkips,
            remoteSpeakerActive = AudioRouting.remoteSpeakerActive,
            statusExact = status.exact,
            statusDacLimited = status.dacLimited,
        )
    }

    /** The last stereo plan offered nothing exclusive. */
    private var routeExhausted = false

    /** Per-sink reopen/warmup timers so a spare crossfade sink cannot clobber the active sink. */
    private class ReopenState {
        @Volatile var directRetryAtMs = 0L
        @Volatile var policyReopenDirect = false
        @Volatile var androidPollAtMs = 0L
        @Volatile var androidWaitStartedAtMs: Long? = null
        @Volatile var directMixerRetries = 0
        @Volatile var seenDetachGen = 0L

        fun syncDetach(gen: Long) {
            if (seenDetachGen != gen) {
                seenDetachGen = gen
                androidPollAtMs = 0L
                androidWaitStartedAtMs = null
                directMixerRetries = 0
            }
        }

        fun reset(gen: Long) {
            seenDetachGen = gen
            policyReopenDirect = false
            androidPollAtMs = 0L
            androidWaitStartedAtMs = null
            directMixerRetries = 0
        }
    }

    @Volatile private var detachGeneration = 0L

    fun forContext(context: Context, playerToken: Any? = null): BitPerfectOutputs {
        val app = context.applicationContext
        val supervisor = OutputSupervisor(routeMemory)
        val reopen = ReopenState().apply { seenDetachGen = detachGeneration }
        return object : BitPerfectOutputs {
            override fun canOpen(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) =
                canOpen(app, sampleRate, channels, sourceBits, requester)

            override fun canOpenRawDsd(dsdBitRate: Int, channels: Int, requester: Any) =
                canOpenRawDsd(app, dsdBitRate, channels, requester)

            override fun open(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) =
                open(app, supervisor, reopen, StreamFormat(sampleRate, channels, sourceBits), requester)

            override fun openRawDsd(dsdBitRate: Int, channels: Int, requester: Any) =
                try {
                    open(
                        app,
                        supervisor,
                        reopen,
                        StreamFormat(sampleRate = dsdBitRate / 8, channels = channels, sourceBits = 1, dsdBitRate = dsdBitRate),
                        requester,
                    )
                } catch (error: BitPerfectTransportException) {
                    if (!error.retrySame) {
                        this@BitPerfectOutput.noteRawDsdFailed()
                        if (error.awaitsHandback) {
                            throw BitPerfectTransportException(
                                error.message.orEmpty(), error, error.kind, awaitsHandback = false,
                            )
                        }
                    }
                    throw error
                }

            override fun noteRawDsdFailed() = this@BitPerfectOutput.noteRawDsdFailed()

            override fun newStream() {
                reopen.reset(detachGeneration)
                supervisor.newStream()
            }

            override fun recover(transport: BitPerfectTransport, reason: TransportFailure, requester: Any) =
                this@BitPerfectOutput.recover(supervisor, reopen, transport, reason, requester)

            override fun release(requester: Any) = this@BitPerfectOutput.release(requester)

            override fun publish(status: Status, requester: Any) =
                publishScoped(status, requester, playerToken)

            override fun publishIdle(requester: Any) = clearScoped(requester, playerToken)

            override fun isPolicyCurrent(transport: BitPerfectTransport) =
                this@BitPerfectOutput.policyChange(transport) == null

            override fun policyChange(transport: BitPerfectTransport) =
                this@BitPerfectOutput.policyChange(transport)

            override fun reportAndroidMixerFallback(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) {
                reportForPlayer(app, StreamFormat(sampleRate, channels, sourceBits), playerToken)
            }

            override fun normalOutputPending(): Boolean {
                // Normal output cannot start while the DAC is still claimed.
                closeParked()
                val pending = normalOutputPending(app)
                // Android has the DAC back: set its volume before sound arrives.
                if (!pending) {
                    followMediaRoute(app)
                    applyMediaVolume(app)
                }
                return pending
            }

            override fun reopenPending(): Boolean {
                reopen.syncDetach(detachGeneration)
                return if (android.os.SystemClock.elapsedRealtime() < reopen.androidPollAtMs) {
                    true
                } else if (supervisor.retrying || reopen.policyReopenDirect) {
                    android.os.SystemClock.elapsedRealtime() < reopen.directRetryAtMs
                } else {
                    normalOutputPending()
                }
            }

            override fun onFailoverTimeout(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) {
                this@BitPerfectOutput.onFailoverTimeout(
                    app, reopen, StreamFormat(sampleRate, channels, sourceBits),
                )
            }

            override fun softwareLevel(transport: BitPerfectTransport) = sinkLevel(transport)

            override fun softwareGain(transport: BitPerfectTransport) = sinkGain(transport)

            override fun reductionGain(transport: BitPerfectTransport) = reductionOn(transport)

            override fun normalReductionGain() = mediaGuard.gain

            override fun leadInMs(transport: BitPerfectTransport) =
                this@BitPerfectOutput.leadInMs(transport)

            override fun leadInPlayed(transport: BitPerfectTransport) =
                this@BitPerfectOutput.leadInPlayed(transport)

            override fun onTransportAdvancing(transport: BitPerfectTransport) =
                this@BitPerfectOutput.onTransportAdvancing(app, transport)

            override fun forgetLeadIn() = this@BitPerfectOutput.forgetLeadIn()

            override fun park(requester: Any) = this@BitPerfectOutput.park(requester)

            override fun discardParked(requester: Any) = this@BitPerfectOutput.discardParked(requester)

            override fun audioTakenByAnotherApp() = focus.taken || isAnotherAppPlayingMedia(app)

            override fun listenerActions() = focus.listenerActions
        }
    }

    /**
     * Detects another app playing media while ReChord is genuinely paused (`playWhenReady == false`,
     * not a mid-track network rebuffer) so the USB DAC is handed back quickly instead of waiting
     * for the 60 s idle timer. Ignores [AudioManager.isMusicActive] while our own silent keep-alive
     * track is active or within its 500 ms post-pause settle window.
     */
    private fun isAnotherAppPlayingMedia(context: Context): Boolean {
        if (!focus.playerPaused) return false
        if (UsbdacSilentKeepAlive.isActiveOrRecentlyStopped()) return false
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        return runCatching { audio.isMusicActive }.getOrDefault(false)
    }

    /** Fixed-volume approval belongs to a DAC, never to a global setting. */
    data class FixedVolumeDevice(val key: String, val label: String, val approved: Boolean)
    private const val FIXED_VOLUME_PREFS = "rechord_usb_fixed_volume_approvals"
    private val _fixedVolumeDevice = MutableStateFlow<FixedVolumeDevice?>(null)
    val fixedVolumeDevice: StateFlow<FixedVolumeDevice?> = _fixedVolumeDevice.asStateFlow()
    private val _fixedVolumeApprovalRequest = MutableStateFlow<FixedVolumeDevice?>(null)
    val fixedVolumeApprovalRequest: StateFlow<FixedVolumeDevice?> = _fixedVolumeApprovalRequest.asStateFlow()
    private var declinedDuringAttachment: String? = null

    private fun deviceKey(device: UsbDevice): String {
        // A serial distinguishes two identical models when Android exposes it.
        // Otherwise permission is remembered per USB model, not transient deviceId.
        val serial = runCatching { device.serialNumber }.getOrNull().orEmpty()
        return "${device.vendorId}:${device.productId}:${device.manufacturerName.orEmpty()}:" +
            "${device.productName.orEmpty()}:$serial"
    }

    private fun isFixedVolumeApproved(context: Context, device: UsbDevice): Boolean =
        context.getSharedPreferences(FIXED_VOLUME_PREFS, Context.MODE_PRIVATE)
            .getBoolean(deviceKey(device), false)

    private fun refreshFixedVolumeDevice(context: Context, device: UsbDevice?) {
        if (device == null) {
            _fixedVolumeDevice.value = null
            _fixedVolumeApprovalRequest.value = null
            _usbHasHardwareVolume.value = false
            declinedDuringAttachment = null
            return
        }
        val key = deviceKey(device)
        val approved = isFixedVolumeApproved(context, device)
        val info = FixedVolumeDevice(key, device.productName?.takeIf(String::isNotBlank) ?: "USB DAC", approved)
        _fixedVolumeDevice.value = info
        if (approved || _fixedVolumeApprovalRequest.value?.key != key) {
            _fixedVolumeApprovalRequest.value = null
        }
        val prefs = context.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE)
        val prefKey = "usb_hw_vol_$key"
        val cachedCaps = UsbdacSessionHost.cachedCapabilities(device.deviceId)
        if (cachedCaps != null) {
            prefs.edit().putBoolean(prefKey, cachedCaps.hasHardwareVolume).apply()
            _usbHasHardwareVolume.value = cachedCaps.hasHardwareVolume
        } else if (prefs.contains(prefKey)) {
            _usbHasHardwareVolume.value = prefs.getBoolean(prefKey, false)
        } else {
            _usbHasHardwareVolume.value = false
        }
    }

    private fun requestFixedVolumeApproval(context: Context, device: UsbDevice) {
        refreshFixedVolumeDevice(context, device)
        offerFixedVolumeApproval()
    }

    private fun offerFixedVolumeApproval() {
        val info = _fixedVolumeDevice.value ?: return
        if (!info.approved && declinedDuringAttachment != info.key) {
            _fixedVolumeApprovalRequest.value = info
        }
    }

    /** Changes whenever the attached DAC, or what Direct USB is allowed to do with it, does. */
    fun usbAccessSignature(context: Context): String? {
        val manager = UsbDirectDevices.manager(context) ?: return null
        val device = UsbDirectDevices.audioDevice(manager) ?: return null
        return "${device.deviceId}:${manager.hasPermission(device)}:${isFixedVolumeApproved(context, device)}"
    }

    /** Explicit approval, once per connected DAC, after a warning dialog. */
    fun approveFixedVolume(context: Context) {
        val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) ?: return
        val key = deviceKey(device)
        val request = _fixedVolumeApprovalRequest.value
        if (request != null && request.key != key) return
        context.getSharedPreferences(FIXED_VOLUME_PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(key, true).apply()
        declinedDuringAttachment = null
        _fixedVolumeApprovalRequest.value = null
        refreshReady(context)
        UsbDirectDevices.onChanged?.invoke()
    }

    /** Called by Settings or Audio Pipeline to request fixed-volume approval for the attached DAC. */
    fun requestCurrentFixedVolumeApproval(context: Context? = null) {
        if (_fixedVolumeDevice.value == null && context != null) {
            val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
            if (device != null) synchronized(this) { refreshFixedVolumeDevice(context, device) }
        }
        _fixedVolumeDevice.value?.takeIf { !it.approved }?.let {
            declinedDuringAttachment = null
            _fixedVolumeApprovalRequest.value = it
        }
    }

    fun dismissFixedVolumeApproval() {
        declinedDuringAttachment = _fixedVolumeApprovalRequest.value?.key
        _fixedVolumeApprovalRequest.value = null
    }

    fun revokeFixedVolume(context: Context) {
        val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) ?: return
        context.getSharedPreferences(FIXED_VOLUME_PREFS, Context.MODE_PRIVATE).edit()
            .remove(deviceKey(device)).apply()
        refreshReady(context)
        UsbDirectDevices.onChanged?.invoke()
    }

    /** The DAC's Feature Unit volume while direct USB output is open; null otherwise. */
    private val _hardwareVolume = MutableStateFlow<HardwareVolumeSnapshot?>(null)
    val hardwareVolume: StateFlow<HardwareVolumeSnapshot?> = _hardwareVolume.asStateFlow()
    private data class PendingVolume(val transport: UsbdacDirectTransport, val db: Double)
    private val pendingVolume = AtomicReference<PendingVolume?>(null)
    private data class PendingMute(val transport: UsbdacDirectTransport, val muted: Boolean)
    private val pendingMute = AtomicReference<PendingMute?>(null)
    private val volumeExecutor = Executors.newSingleThreadExecutor { Thread(it, "BitChord-USB-volume") }

    /** Called by [UsbdacDirectTransport] when a hardware knob/button changes DAC volume. */
    internal fun onDirectUsbVolumeChanged(transport: UsbdacDirectTransport, snapshot: HardwareVolumeSnapshot?) {
        synchronized(this) {
            if (active !== transport && parked !== transport) return
            synchronized(DacVolume) {
                if (pendingVolume.get() != null || pendingMute.get() != null) {
                    _hardwareVolume.value = snapshot
                } else {
                    publishVolume(snapshot)
                }
            }
        }
    }

    private var lastDetachNotifiedDeviceId: Int? = null

    /** Called by [UsbdacDirectTransport] on [DacEvent.DeviceLost] to pause immediately on physical unplug. */
    internal fun onDirectUsbDeviceLost(deviceId: Int) {
        val shouldNotify = synchronized(this) {
            val activeDirect = (active as? UsbdacDirectTransport)?.usbDeviceId == deviceId
            val parkedDirect = parked?.usbDeviceId == deviceId
            val statusDirect = _status.value.active && _status.value.driver == BitPerfectDriver.USB_DIRECT.label
            if ((activeDirect || parkedDirect || statusDirect) && lastDetachNotifiedDeviceId != deviceId) {
                lastDetachNotifiedDeviceId = deviceId
                true
            } else {
                false
            }
        }
        if (shouldNotify) onDirectUsbDetached?.invoke()
    }

    init {
        com.music.bitchord.data.AppDiagnostics.setLiveFeedbackTraceProvider(::captureLiveFeedbackTrace)
        // A detached DAC stops its stream at once rather than at the next write.
        UsbDirectDevices.onDetached = { deviceId ->
            UsbdacSessionHost.onDetached(deviceId)
            rawDsdSuppressedUntilMs = 0L
            var detachedParked: Parked? = null
            var notifyDetachPause = false
            synchronized(this) {
                val activeDirect = (active as? UsbdacDirectTransport)?.takeIf { it.usbDeviceId == deviceId }
                activeDirect?.let {
                    it.markDetached()
                    publishVolume(null)
                    DacVolume.onSoftwareLevel(null)
                }
                val parkedDirect = parked?.takeIf { it.usbDeviceId == deviceId }
                val statusDirect = _status.value.active && _status.value.driver == BitPerfectDriver.USB_DIRECT.label
                if ((activeDirect != null || parkedDirect != null || statusDirect) &&
                    lastDetachNotifiedDeviceId != deviceId
                ) {
                    lastDetachNotifiedDeviceId = deviceId
                    notifyDetachPause = true
                }
                routeMemory.invalidateUsb()
                // A DAC that is really gone has nothing to wait for.
                handback.clear()
                usbArrival.onDetached(deviceId)
                detachGeneration++
                leadHeard = null
                lastPlannedChannels = null
                lastDirectPlanSkips = emptyList()
                if (autoReclaimedHoldDeviceId == deviceId) autoReclaimedHoldDeviceId = null
                parkedDirect?.let {
                    it.markDetached()
                    detachedParked = detachParkedLocked { cur -> cur.transport === it }
                }
                recomputeBlockReasonLocked()
            }
            closeParkedAsync(detachedParked)
            if (notifyDetachPause) onDirectUsbDetached?.invoke()
        }
    }

    /**
     * Serializes blocking transport open/retune I/O on ExoPlayer's audio thread.
     * Lock order: openLock -> BitPerfectOutput (this) -> OutputSupervisor -> RouteMemory -> memoryLock / DacVolume.
     * Main-thread methods must never acquire openLock.
     */
    private val openLock = Any()
    private var owner: Any? = null
    private var openingRequester: Any? = null
    private var openCancelledByRelease = false
    @Volatile private var active: BitPerfectTransport? = null

    private val handback = UsbHandback { android.os.SystemClock.elapsedRealtime() }.apply {
        onLimit = { waitedMs ->
            com.music.bitchord.data.AppDiagnostics.recordUsb(
                "handback limit reached after $waitedMs ms: Android never listed the DAC's output again",
            )
        }
    }

    val hasActiveDirectUsb: Boolean get() = active is UsbdacDirectTransport || parked != null

    /** The mode the current devices and picks resolve to. */
    val currentMode: BitPerfectMode get() = effectiveMode

    /** Whether the current devices and picks still call for Direct USB. */
    val targetsDirectUsb: Boolean get() = effectiveMode == BitPerfectMode.USB_DIRECT

    /** The DAC Direct USB holds, which Android does not list meanwhile. */
    val heldUsbName: String? get() = ((active as? UsbdacDirectTransport) ?: parked)?.deviceName

    val directHandbackRecent: Boolean get() = handback.recent

    /**
     * Whether a track meant for Android's side of the DAC should wait: the
     * direct driver has just let go of it, and Android's own USB audio driver
     * has not re-attached yet. Until it does the DAC is not an audio output at
     * all, and a track started now would play from the phone's speaker — a local
     * Dolby or multichannel file following a lossless one, say. See [UsbHandback].
     */
    fun normalOutputPending(context: Context): Boolean = handback.pending {
        context.getSystemService(AudioManager::class.java)?.let(MixerTransport::usbDevice) != null
    }

    private val routeMemory = RouteMemory(
        clock = { android.os.SystemClock.elapsedRealtime() },
        onLasting = { candidate, reason -> saveLastingFailure(candidate, reason) },
    )
    private var routedSettings: SettingsSnapshot? = null
    private var routedWiredId: Int? = null
    private var lastUsbSettings: RouteMemory.UsbSettings? = null
    @Volatile private var activeUsbPolicy: ActiveUsbPolicy? = null
    private data class ActiveUsbPolicy(
        val revision: Long,
        val softwareVolume: Boolean,
        val convert: Boolean,
        val options: UsbdacSessionOptions,
    )

    private fun settingsSnapshot() = SettingsSnapshot(
        mode = effectiveConfiguredMode(),
        wiredDriver = AppSettings.wiredHiResDriver.value,
        convert = AppSettings.convertForLimitedDac.value,
    )

    /** Forgets whatever a changed setting or re-attached device has made stale. */
    @Synchronized
    private fun syncRouteMemory(context: Context, audio: AudioManager?): RouteMemory.UsbSettings {
        val settings = settingsSnapshot()
        if (routedSettings != settings) {
            if (routedSettings != null) routeMemory.clear()
            routedSettings = settings
            routeExhausted = false
        }
        val wiredId = audio?.let(ExclusiveTransport::wiredHiResDevice)?.id
        if (routedWiredId != wiredId) {
            // A replugged jack keeps its attachment key, so its history is dropped here.
            routeMemory.invalidate { it.attachment.startsWith(WIRED_ATTACHMENT) }
            routedWiredId = wiredId
            routeExhausted = false
        }
        val manager = UsbDirectDevices.manager(context)
        val usb = manager?.let(UsbDirectDevices::audioDevice)
        val attachment = if (manager != null && usb != null) {
            RouteMemory.UsbAttachment(
                usb.deviceId, usb.deviceName, manager.hasPermission(usb), isFixedVolumeApproved(context, usb),
            )
        } else null
        // A DAC newly attached starts the window in which Android may not yet offer its outputs.
        // The first look only records what is already there.
        usbArrival.look(attachment?.deviceId, android.os.SystemClock.elapsedRealtime())
        val usbSettings = RouteMemory.UsbSettings(attachment, AppSettings.usbSoftwareVolume.value)
        val previous = lastUsbSettings
        lastUsbSettings = usbSettings
        if (routeMemory.updateUsb(usbSettings)) {
            routeExhausted = false
            // Clear the repeated-error hold only on an explicit user-level access change,
            // never on a bare deviceId re-enumeration (which preserves the rebuild-loop guard).
            val userAccessChange = previous != null && (
                (previous.attachment?.permitted != true && attachment?.permitted == true) ||
                    (previous.attachment?.fixedApproved != true && attachment?.fixedApproved == true) ||
                    previous.softwareVolume != usbSettings.softwareVolume
                )
            if (userAccessChange) systemOutputHold.clear()
        }
        return usbSettings
    }

    private fun RouteMemory.UsbAttachment.matches(device: UsbDevice): Boolean =
        deviceId == device.deviceId && deviceName == device.deviceName

    /** Null while [transport] still matches the mode and settings it opened under; otherwise what changed. */
    private fun policyChange(transport: BitPerfectTransport): String? {
        if (active !== transport) return "output replaced"
        if (transport !is UsbdacDirectTransport) return null
        val policy = activeUsbPolicy ?: return "no policy recorded"
        val currentOptions = appContextForApprovals?.let { resolveUsbOptions(it) } ?: policy.options
        return when {
            effectiveMode != BitPerfectMode.USB_DIRECT -> "mode now ${effectiveMode.name}, opened as USB_DIRECT"
            policy.revision != routeMemory.usbRevision ->
                "usb settings changed (${routeMemory.lastUsbChange.ifEmpty { "unknown" }})"
            policy.softwareVolume != AppSettings.usbSoftwareVolume.value ->
                "software volume ${policy.softwareVolume}->${AppSettings.usbSoftwareVolume.value}"
            policy.convert != AppSettings.convertForLimitedDac.value ->
                "convert ${policy.convert}->${AppSettings.convertForLimitedDac.value}"
            policy.options != currentOptions -> "usb dac options changed"
            else -> null
        }
    }

    /** Gathers the facts the planner needs; details only for the outputs the mode can use. */
    private fun routingInputs(context: Context, audio: AudioManager, format: StreamFormat): RoutingInputs {
        val usbSettings = syncRouteMemory(context, audio)
        val settings = settingsSnapshot()
        val mode = resolveEffectiveMode(context, audio)
        effectiveMode = mode
        val manager = UsbDirectDevices.manager(context)
        val usb = manager?.let(UsbDirectDevices::audioDevice)
        val usbDirect = if (manager != null && usb != null) {
            usbDirectSnapshot(context, usb, usbSettings, settings, format, mode == BitPerfectMode.USB_DIRECT)
        } else null
        val usbMode = mode == BitPerfectMode.USB_DIRECT || mode == BitPerfectMode.USB_ANDROID
        val androidUsbDevice = MixerTransport.usbDevice(audio)
        return RoutingInputs(
            settings = settings,
            device = DeviceSnapshot(
                sdkInt = Build.VERSION.SDK_INT,
                selectedOutputKind = selectedOutputKind(audio),
                newestKind = AudioRouting.newestKind,
                hasBluetooth = hasBluetoothOutput(audio),
                usbDirect = usbDirect,
                androidUsb = androidUsbDevice?.let { androidUsbSnapshot(audio, it, format, usbMode) },
                wired = ExclusiveTransport.wiredHiResDevice(audio)?.let {
                    wiredSnapshot(context, it, settings, format, mode == BitPerfectMode.DAP_EXCLUSIVE)
                },
                isCarProjection = isCarProjection(context, audio),
                remoteSpeakerActive = AudioRouting.remoteSpeakerActive,
            ),
            format = format,
        )
    }

    private fun usbDirectSnapshot(
        context: Context,
        device: UsbDevice,
        usbSettings: RouteMemory.UsbSettings,
        settings: SettingsSnapshot,
        format: StreamFormat,
        inUse: Boolean,
    ): UsbDirectSnapshot {
        val attachment = usbSettings.attachment?.takeIf { it.matches(device) }
        val base = UsbDirectSnapshot(device.deviceName, permitted = attachment?.permitted == true)
        if (!inUse || !base.permitted || !UsbdacNativeGuard.available) return base
        val dsdBitRate = format.dsdBitRate
        val caps = UsbdacSessionHost.cachedCapabilities(device.deviceId)
        val prefs = context.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE)
        val prefKey = "usb_hw_vol_${deviceKey(device)}"
        // On a brand-new unseen DAC before DacSession opens, optimistically assume hardware
        // volume so UsbdacSessionHost.openSession probes it; if absent, openStream throws
        // VOLUME_UNAVAILABLE, caches false, and shows the Fixed Volume approval dialog.
        val hardwareAvailable = caps?.hasHardwareVolume
            ?: if (prefs.contains(prefKey)) prefs.getBoolean(prefKey, false) else true
        if (dsdBitRate != null) {
            val options = resolveUsbOptions(context, device)
            val (known, resolved) = resolveDsdStateForDevice(context, device, dsdBitRate, format.channels, options)
            // Software volume is forbidden for DSD/DoP.
            val volMode = OutputRoutePlanner.volumeMode(
                hardwareAvailable = hardwareAvailable,
                softwareEnabled = false,
                fixedApproved = attachment?.fixedApproved == true,
            )
            // When capabilities were cleared (e.g. compatibility-mode switch), stay optimistic
            // so UsbdacDirectTransport.open() resolves DSD from the freshly opened session.
            val supported = rawDsdAllowedAfterPolicyChange(BitPerfectMode.USB_DIRECT, options.dsdMode, known, resolved) &&
                (known || UsbdacSessionHost.describe(device) != null)
            return base.copy(
                formatSupported = supported,
                volumeMode = volMode,
                convertedSupported = false,
                convertedVolumeMode = null,
            )
        }
        val exactState = if (caps != null) {
            val allowUac3Legacy = !UsbdacSessionHost.isUac3LegacyRejected(
                device.deviceId,
                format.sampleRate,
                format.channels,
                format.sourceBits,
            )
            UsbdacSessionHost.supportsExactPcmState(
                caps,
                format.sampleRate,
                format.channels,
                format.sourceBits,
                allowUac3LegacyFallback = allowUac3Legacy,
            )
        } else {
            if (UsbdacSessionHost.describe(device) != null) ExactPcmSupport.UNCERTAIN else ExactPcmSupport.UNSUPPORTED
        }
        val exact = exactState != ExactPcmSupport.UNSUPPORTED
        val exactUncertain = exactState == ExactPcmSupport.UNCERTAIN
        val uac3LegacyUntried = caps != null &&
            caps.uacVersion == dev.usbdac.UacVersion.V3 &&
            !UsbdacSessionHost.isUac3LegacyRejected(
                device.deviceId,
                format.sampleRate,
                format.channels,
                format.sourceBits,
            )
        val converted = settings.convert && (
            caps?.supportsPcm ?: (UsbdacSessionHost.describe(device) != null) || uac3LegacyUntried
            )
        val volMode = OutputRoutePlanner.volumeMode(
            hardwareAvailable = hardwareAvailable,
            softwareEnabled = usbSettings.softwareVolume,
            fixedApproved = attachment?.fixedApproved == true,
        )
        return base.copy(
            formatSupported = exact,
            exactUncertain = exactUncertain,
            volumeMode = volMode,
            convertedSupported = converted,
            convertedVolumeMode = if (converted) volMode else null,
        )
    }

    private fun androidUsbSnapshot(
        audio: AudioManager,
        device: android.media.AudioDeviceInfo,
        format: StreamFormat,
        inUse: Boolean,
    ): AndroidUsbSnapshot {
        val profile = DeviceProfiles.forUsbOutput(device.productName?.toString().orEmpty())
        val base = AndroidUsbSnapshot(ANDROID_USB_ATTACHMENT + device.id, profile = profile)
        if (!inUse) return base
        val mixer = if (Build.VERSION.SDK_INT >= 34) {
            val profiles = MixerTransport.bitPerfectProfiles(audio, device).orEmpty()
            listOf(false, true).map { convert ->
                MixerTransport.bestFormat(
                    profiles, format.sampleRate, format.channels, format.sourceBits, convert,
                ) != null
            }
        } else {
            listOf(false, false)
        }
        return base.copy(
            mixerExact = mixer[0],
            mixerConverted = mixer[1],
            directDepths = directDepths(
                listOf(format.sampleRate),
                format.channels,
                cached = null,
                allowFloat = base.profile.allowFloatDirectPcm,
            ),
            nativeDepths = nativeDepths(device),
        )
    }

    private fun wiredSnapshot(
        context: Context,
        device: android.media.AudioDeviceInfo,
        settings: SettingsSnapshot,
        format: StreamFormat,
        inUse: Boolean,
    ): WiredSnapshot {
        val key = wiredKey(device)
        val profile = DeviceProfiles.forWiredJack(
            productName = device.productName?.toString().orEmpty(),
            isPromotedBuiltInSink = !AudioRouting.isExplicitWiredType(device.type),
        )
        val base = WiredSnapshot(WIRED_ATTACHMENT + key, profile = profile)
        if (!inUse) return base
        val caps = wiredCapabilities?.takeIf { it.key == key }
            ?: loadWiredCapabilities(context, key)?.also { wiredCapabilities = it }
        // Capabilities are probed for stereo only.
        val cached = caps?.directRatesByDepth?.takeIf { format.channels == 2 }
        val rates = if (settings.convert) {
            val offered = cached?.keys?.takeIf { it.isNotEmpty() }?.toList()
                ?: device.sampleRates.takeIf { it.isNotEmpty() }?.toList()
                ?: BitPerfectPcm.STANDARD_RATES
            BitPerfectPcm.rankRates(format.sampleRate, offered + format.sampleRate).take(MAX_RATE_ATTEMPTS)
        } else {
            listOf(format.sampleRate)
        }
        return base.copy(
            aaudioExclusive = caps?.aaudioExclusiveSupported,
            directDepths = directDepths(rates, format.channels, cached, allowFloat = profile.allowFloatDirectPcm),
        )
    }

    /** The depths the output itself reports; empty when it reports none Direct PCM can use. */
    private fun nativeDepths(device: android.media.AudioDeviceInfo): Set<Int> {
        if (Build.VERSION.SDK_INT < 31) return emptySet()
        return device.encodings.map(MixerTransport::bits).filterTo(LinkedHashSet()) { it > 0 }
    }

    /** What Android offered for the USB output, for the log; numbers only. */
    private fun androidUsbDetail(
        context: Context,
        audio: AudioManager,
        format: StreamFormat,
        transport: BitPerfectTransport,
    ): String {
        val device = MixerTransport.usbDevice(audio)
        val usb = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
        val mixer = if (device != null && Build.VERSION.SDK_INT >= 34) {
            MixerTransport.bitPerfectProfiles(audio, device)
                ?.map { "${it.format.sampleRate}/${MixerTransport.bits(it.format.encoding)}" }
        } else {
            null
        }
        val profiles = if (device != null && Build.VERSION.SDK_INT >= 31) {
            device.audioProfiles.map { profile ->
                "${OutputDiagnostics.encodingName(profile.format)}@${profile.sampleRates.sorted().joinToString(",")}"
            }
        } else {
            emptyList()
        }
        // An empty list means Android lists no limit; otherwise Android resamples a rate that is not in it.
        val rates = device?.sampleRates?.toSet().orEmpty()
        val rateListed = when {
            device == null -> "unknown"
            rates.isEmpty() -> "any"
            transport.sampleRate in rates -> "yes"
            else -> "no"
        }
        return OutputDiagnostics.androidUsbDetail(
            usbIds = usb?.let { "${UsbdacTelemetry.hex4(it.vendorId)}:${UsbdacTelemetry.hex4(it.productId)}" },
            mixerStatus = device?.let { MixerTransport.mixerStatus(audio, it) } ?: "no usb output",
            mixer = mixer,
            encodings = device?.encodings?.map(OutputDiagnostics::encodingName).orEmpty(),
            profiles = profiles,
            directDepths = directDepths(
                listOf(format.sampleRate),
                format.channels,
                cached = null,
                allowFloat = DeviceProfiles.forUsbOutput(
                    device?.productName?.toString().orEmpty(),
                ).allowFloatDirectPcm,
            )[format.sampleRate].orEmpty(),
            opened = transport.outputBits.takeIf { transport.driver == BitPerfectDriver.DIRECT_PCM },
            rateListed = rateListed,
            volume = "${audio.getStreamVolume(AudioManager.STREAM_MUSIC)}/${audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}",
            guardEngaged = synchronized(this) { mediaGuard.engaged },
        )
    }

    /** What Direct PCM offers at each of [rates]; a probed capability is trusted over a new query. */
    private fun directDepths(
        rates: List<Int>,
        channels: Int,
        cached: Map<Int, Set<Int>>?,
        allowFloat: Boolean = true,
    ): Map<Int, Set<Int>> {
        if (Build.VERSION.SDK_INT < 29) return emptyMap()
        return rates.associateWith { rate ->
            DirectAudioTrackTransport.candidateDepths(allowFloat = allowFloat).filterTo(LinkedHashSet()) { bits ->
                cached?.get(rate)?.contains(bits) == true ||
                    DirectAudioTrackTransport.supports(rate, channels, bits, allowFloat = allowFloat)
            }
        }
    }

    private fun plan(context: Context, inputs: RoutingInputs): RoutePlan {
        val memory = dacMemory(context)
        val audio = context.getSystemService(AudioManager::class.java)
        val ids = HashMap<String, DacId?>()
        fun planWith(ignoreTransient: Boolean) = OutputRoutePlanner.plan(inputs) { candidate ->
            routeMemory.blocked(candidate, ignoreTransient) ?: if (!shouldPersistFailure(candidate)) {
                // USB Direct and USB Direct PCM failures stay in-process only so route-settle
                // hiccups, setting changes, or replugs never poison a USB DAC on disk.
                null
            } else {
                ids.getOrPut(candidate.attachment) {
                    dacId(context, audio, candidate.attachment)
                }?.let { memory.failure(it, candidate) }
            }
        }.copy(ignoredTransient = ignoreTransient)
        var plan = planWith(false)
        // Every output is held back only for a while: the best one gets its try on each stream
        // before normal output is chosen.
        if (plan.candidates.isEmpty() && plan.mode != BitPerfectMode.OFF &&
            plan.skipped.any { it.reason == SkipReason.FAILED || it.reason == SkipReason.STALLED }
        ) {
            val retry = planWith(true)
            if (retry.candidates.isNotEmpty()) plan = retry
        }
        // While the DAC is between drivers, or Android has not offered its outputs yet, absence proves nothing.
        lastPlannedChannels = inputs.format.channels
        lastDirectPlanSkips = when {
            plan.mode == BitPerfectMode.USB_DIRECT ->
                plan.skipped.filter { it.driver == BitPerfectDriver.USB_DIRECT }.map { it.reason }
            plan.mode == BitPerfectMode.USB_ANDROID && plan.candidates.isEmpty() ->
                plan.skipped.map { it.reason }
            else -> emptyList()
        }
        val warming = androidWarming(context, plan)
        if (!normalOutputPending(context) && !warming) {
            recordAndroidSupportFact(context, audio, plan)
            routeExhausted = OutputRoutePlanner.exhausted(plan, inputs.format.channels, routeExhausted)
            recomputeReady()
        } else {
            recomputeBlockReasonLocked()
        }
        return plan
    }

    /** Asks for the one thing only the listener can grant, when it is what blocks Direct USB. */
    private fun offerBlockedApproval(context: Context, plan: RoutePlan) {
        if (plan.skipped.none { it.reason == SkipReason.VOLUME_APPROVAL_NEEDED }) return
        val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) ?: return
        requestFixedVolumeApproval(context, device)
    }

    /** Triggers a debounced USB permission request when Direct USB is skipped for missing permission. */
    private fun offerBlockedPermission(context: Context, plan: RoutePlan) {
        if (plan.skipped.none { it.driver == BitPerfectDriver.USB_DIRECT && it.reason == SkipReason.PERMISSION_NEEDED }) {
            return
        }
        UsbDirectDevices.schedulePermissionRequest(context)
    }

    private val systemOutputHold = SystemOutputHold { android.os.SystemClock.elapsedRealtime() }
    private var holdExpiryTask: ScheduledFuture<*>? = null
    private var autoReclaimedHoldDeviceId: Int? = null

    /** Set while a failing output is passed over: no sink takes an exclusive one, until it lapses. */
    var systemOutputOnly: Boolean
        get() = systemOutputHold.active
        set(value) {
            if (!value) {
                systemOutputHold.clear()
                synchronized(this) {
                    holdExpiryTask?.cancel(false)
                    holdExpiryTask = null
                    lastDirectPlanSkips = emptyList()
                    recomputeBlockReasonLocked()
                }
            } else {
                if (systemOutputHold.engage()) {
                    com.music.bitchord.data.AppDiagnostics.recordUsb(
                        "exclusive outputs passed over for Android's own choice after repeated output errors; " +
                            "retried after ${SystemOutputHold.HOLD_MS / 1000} s",
                    )
                }
                synchronized(this) {
                    holdExpiryTask?.cancel(false)
                    holdExpiryTask = parkTimer.schedule(
                        {
                            val shouldAutoReclaim = synchronized(this) {
                                lastDirectPlanSkips = emptyList()
                                recomputeBlockReasonLocked()
                                val ctx = appContextForApprovals
                                val audio = ctx?.getSystemService(AudioManager::class.java)
                                val mgr = ctx?.let(UsbDirectDevices::manager)
                                val dev = mgr?.let(UsbDirectDevices::audioDevice)
                                val canReclaim = dev != null &&
                                    mgr.hasPermission(dev) &&
                                    effectiveConfiguredMode() == BitPerfectMode.USB_DIRECT &&
                                    targetsDirectUsb &&
                                    !hasActiveDirectUsb &&
                                    !_status.value.active &&
                                    audio?.isMusicActive == true &&
                                    autoReclaimedHoldDeviceId != dev.deviceId
                                if (canReclaim) {
                                    autoReclaimedHoldDeviceId = dev.deviceId
                                    routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
                                }
                                canReclaim
                            }
                            if (shouldAutoReclaim) onRebuildRequested?.invoke()
                        },
                        SystemOutputHold.HOLD_MS + 50L,
                        TimeUnit.MILLISECONDS,
                    )
                    recomputeBlockReasonLocked()
                }
            }
        }

    /** Clears a temporary Direct USB hold and immediately triggers a single player rebuild. */
    fun retryDirectUsb(context: Context) {
        synchronized(this) {
            appContextForApprovals = context.applicationContext
            systemOutputHold.clear()
            holdExpiryTask?.cancel(false)
            holdExpiryTask = null
            autoReclaimedHoldDeviceId = null
            rawDsdSuppressedUntilMs = 0L
            routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
            routeExhausted = false
            lastDirectPlanSkips = emptyList()
            recomputeBlockReasonLocked()
        }
        onRebuildRequested?.invoke()
    }

    /** Enables DAC sample-rate matching for limited-clock DACs (e.g. 48 kHz-only dongles). */
    fun enableFormatMatching(context: Context) {
        synchronized(this) {
            appContextForApprovals = context.applicationContext
            routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
            routeExhausted = false
            lastDirectPlanSkips = emptyList()
            recomputeBlockReasonLocked()
        }
        // OutputTriggers.observe() collects convertForLimitedDac and requests the single rebuild.
        AppSettings.setConvertForLimitedDac(true)
    }

    /**
     * Whether an attached Direct USB DAC can accept raw DSD ([dsdBitRate], [channels])
     * directly without PCM decimation. Side-effect-free: inspects only cached
     * capabilities from an open/seen [DacSession] (or opens nothing), so a track
     * never stalls when no DSD-capable DAC is active.
     */
    /** Brief cooldown after a raw-DSD failure so re-prepare switches to 176.4 kHz PCM cleanly. */
    @Volatile private var rawDsdSuppressedUntilMs = 0L
    private const val RAW_DSD_SUPPRESS_MS = 15_000L

    fun noteRawDsdFailed() {
        rawDsdSuppressedUntilMs = android.os.SystemClock.elapsedRealtime() + RAW_DSD_SUPPRESS_MS
    }

    fun canStreamRawDsd(dsdBitRate: Int, channels: Int): Boolean {
        val context = appContextForApprovals ?: return false
        probeColdStartDsdCapabilitiesIfNeeded(context, dsdBitRate, channels)
        return canOpenRawDsd(context, dsdBitRate, channels, requester = null)
    }

    /**
     * Whether the currently connected USB DAC advertises PCM carrier capacity for DoP at
     * [dsdBitRate] and [channels] while Auto mode did not already select Native DSD or
     * explicit DoP (used to surface a volume-safety DoP prompt for DoP-only DACs).
     */
    fun connectedUsbSupportsDop(context: Context, dsdBitRate: Int, channels: Int = 2): Boolean {
        if (dsdBitRate <= 0 || channels !in 1..2) return false
        val manager = UsbDirectDevices.manager(context) ?: return false
        val device = UsbDirectDevices.audioDevice(manager) ?: return false
        val autoMode = resolveDsdModeForDevice(context, device, dsdBitRate, channels, UsbDsdMode.AUTO)
        if (autoMode != DsdTransportMode.NONE) return false
        return resolveDsdModeForDevice(context, device, dsdBitRate, channels, UsbDsdMode.DOP) ==
            DsdTransportMode.DOP
    }

    private fun probeColdStartDsdCapabilitiesIfNeeded(context: Context, dsdBitRate: Int, channels: Int) {
        if (!UsbdacNativeGuard.available || dsdBitRate <= 0 || channels !in 1..2) return
        if (Looper.myLooper() == Looper.getMainLooper()) return
        synchronized(openLock) {
            val probeTarget = synchronized(this) {
                if (systemOutputOnly || owner != null || openingRequester != null) return@synchronized null
                if (android.os.SystemClock.elapsedRealtime() < rawDsdSuppressedUntilMs) return@synchronized null
                val audio = context.getSystemService(AudioManager::class.java) ?: return@synchronized null
                // Never claim a newly attached DAC while another app or Android mixer is playing audio.
                if (audio.isMusicActive) return@synchronized null
                if (resolveEffectiveMode(context, audio) != BitPerfectMode.USB_DIRECT) return@synchronized null
                val manager = UsbDirectDevices.manager(context) ?: return@synchronized null
                val device = UsbDirectDevices.audioDevice(manager) ?: return@synchronized null
                if (!manager.hasPermission(device)) return@synchronized null
                val options = resolveUsbOptions(context, device)
                if (options.dsdMode == UsbDsdMode.PCM) return@synchronized null
                if (UsbdacSessionHost.cachedCapabilities(device.deviceId) != null) return@synchronized null
                if (UsbdacSessionHost.isProbeCoolingDown(device.deviceId)) return@synchronized null
                val devKey = deviceKey(device)
                val persisted = context.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE)
                    .getString("$USB_DSD_CAP_PREFIX$devKey", null)
                    ?.let(PersistedDsdCapabilities::decode)
                if (persisted != null && persisted.compatibilityMode == options.compatibilityMode) {
                    return@synchronized null
                }
                Triple(device, devKey, options)
            } ?: return
            val (device, devKey, options) = probeTarget
            val probed = UsbdacSessionHost.probeCapabilitiesOnce(context, device, options)
            // Probe opened and closed the USB interface: arm handback so any fallback normal
            // AudioTrack waits for Android to re-attach the DAC instead of playing on speaker.
            handback.start(UsbHandback.FAILED_CLAIM_SETTLE_MS)
            if (probed == null) return
            context.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean("usb_hw_vol_$devKey", probed.hasHardwareVolume)
                .putString(
                    "$USB_DSD_CAP_PREFIX$devKey",
                    PersistedDsdCapabilities.from(probed, options.compatibilityMode).encode(),
                )
                .apply()
        }
    }

    @Synchronized
    internal fun allowsRawDsdForOwnership(requester: Any?): Boolean =
        requester == null ||
            ((owner == null || owner === requester) && (openingRequester == null || openingRequester === requester))

    private fun resolveDsdModeForDevice(
        context: Context,
        device: UsbDevice,
        dsdBitRate: Int,
        channels: Int,
        dsdMode: UsbDsdMode,
    ): DsdTransportMode {
        val live = UsbdacSessionHost.cachedCapabilities(device.deviceId)
        if (live != null) {
            return UsbdacSessionHost.resolveDsdMode(live, dsdBitRate, channels, dsdMode)
        }
        val compat = resolveUsbOptions(context, device).compatibilityMode
        val persisted = context.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE)
            .getString("$USB_DSD_CAP_PREFIX${deviceKey(device)}", null)
            ?.let(PersistedDsdCapabilities::decode)
            ?.takeIf { it.compatibilityMode == compat }
        return UsbdacSessionHost.resolveDsdMode(persisted, dsdBitRate, channels, dsdMode)
    }

    @Synchronized
    private fun canOpenRawDsd(context: Context, dsdBitRate: Int, channels: Int, requester: Any?): Boolean {
        if (!UsbdacNativeGuard.available || dsdBitRate <= 0 || channels !in 1..2) return false
        if (systemOutputOnly) return false
        if (android.os.SystemClock.elapsedRealtime() < rawDsdSuppressedUntilMs) return false
        // Crossfade bails while bit-perfect is ready/active (CrossfadeController), so an
        // extractor probe (`requester == null`) is allowed while the current sink owns the
        // DAC — keeping gapless DSD album transitions and PCM -> DSD transitions in raw DSD.
        if (!allowsRawDsdForOwnership(requester)) return false
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        val mode = resolveEffectiveMode(context, audio)
        if (mode != BitPerfectMode.USB_DIRECT) return false
        val manager = UsbDirectDevices.manager(context) ?: return false
        val device = UsbDirectDevices.audioDevice(manager) ?: return false
        if (!manager.hasPermission(device)) return false
        val options = resolveUsbOptions(context, device)
        if (options.dsdMode == UsbDsdMode.PCM) return false
        val resolved = resolveDsdModeForDevice(context, device, dsdBitRate, channels, options.dsdMode)
        if (resolved == DsdTransportMode.NONE) return false
        val liveCaps = UsbdacSessionHost.cachedCapabilities(device.deviceId)
        val prefs = context.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE)
        val prefKey = "usb_hw_vol_${deviceKey(device)}"
        val hardwareAvailable = liveCaps?.hasHardwareVolume
            ?: if (prefs.contains(prefKey)) prefs.getBoolean(prefKey, false) else true
        val volMode = OutputRoutePlanner.volumeMode(
            hardwareAvailable = hardwareAvailable,
            softwareEnabled = false,
            fixedApproved = isFixedVolumeApproved(context, device),
        )
        return volMode != null
    }

    /** Whether a sink asking for this stream now could get the exclusive output. */
    @Synchronized
    fun canOpen(context: Context, sampleRate: Int, channels: Int, sourceBits: Int, requester: Any): Boolean {
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        val held = systemOutputOnly
        val format = StreamFormat(sampleRate, channels, sourceBits)
        if (held) recordNormalWithDac(context, audio, "system output only", null, format)
        // Another player holding or opening the output is a crossfade or pre-buffer probe, not a fault.
        if (held || (owner != null && owner !== requester) ||
            (openingRequester != null && openingRequester !== requester)
        ) return false
        if (effectiveConfiguredMode() == BitPerfectMode.OFF) {
            effectiveMode = BitPerfectMode.OFF
            return false
        }
        val plan = plan(context, routingInputs(context, audio, format))
        offerBlockedApproval(context, plan)
        offerBlockedPermission(context, plan)
        if (plan.candidates.isNotEmpty()) return true
        // The DAC's Android outputs are only missing for a moment: [open] waits for them. The same
        // just after a release or a plug, when an empty plan is not yet an answer (see [AndroidWarmup]).
        val waits = channels in 1..2 &&
            (((plan.mode == BitPerfectMode.USB_DIRECT || plan.mode == BitPerfectMode.USB_ANDROID) &&
                normalOutputPending(context)) || androidWarming(context, plan))
        // Mode OFF (a picked speaker, Bluetooth, HDMI) and more than two channels are choices, not faults.
        if (!waits && plan.mode != BitPerfectMode.OFF && channels in 1..2) {
            recordNormalWithDac(context, audio, "no output of the plan can open", plan, format)
        }
        return waits
    }

    /** What Android answered for the Android USB steps, for the log; see [OutputDiagnostics.androidSkipDetail]. */
    private fun androidSkipDetail(audio: AudioManager, format: StreamFormat): String {
        val device = MixerTransport.usbDevice(audio)
        val mixerStatus = device?.let { MixerTransport.mixerStatus(audio, it) } ?: "no usb output"
        val mixerHasFormat = if (device != null && Build.VERSION.SDK_INT >= 34) {
            MixerTransport.bitPerfectProfiles(audio, device)?.any {
                it.format.sampleRate == format.sampleRate &&
                    MixerTransport.bits(it.format.encoding) >= format.sourceBits
            }
        } else {
            null
        }
        val probe = if (Build.VERSION.SDK_INT >= 29) {
            val allowFloat = DeviceProfiles.forUsbOutput(
                device?.productName?.toString().orEmpty(),
            ).allowFloatDirectPcm
            DirectAudioTrackTransport.candidateDepths(allowFloat = allowFloat).associateWith {
                DirectAudioTrackTransport.supports(format.sampleRate, format.channels, it, allowFloat = allowFloat)
            }
        } else {
            emptyMap()
        }
        val allOutputs = runCatching { audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
        val route = allOutputs
            ?.let { AudioRouting.activeOf(it, null) }
            ?.let { AudioRouting.kindOf(it, allOutputs)?.name } ?: "none"
        return OutputDiagnostics.androidSkipDetail(mixerStatus, mixerHasFormat, probe, route)
    }

    /** One line when a stream goes to normal output while a USB DAC is attached; see [OutputDiagnostics]. */
    private fun recordNormalWithDac(
        context: Context,
        audio: AudioManager,
        reason: String,
        plan: RoutePlan?,
        format: StreamFormat,
    ) {
        runCatching {
            val manager = UsbDirectDevices.manager(context)
            val direct = manager?.let(UsbDirectDevices::audioDevice)
            val listed = MixerTransport.usbDevice(audio) != null
            if (direct == null && !listed) return
            OutputDiagnostics.recordOnce(
                OutputDiagnostics.normalWithDacLine(
                    reason = reason,
                    configured = effectiveConfiguredMode().name,
                    effective = (plan?.mode ?: effectiveMode).name,
                    picked = AudioRouting.selectedKind?.name ?: "none",
                    newest = AudioRouting.newestKind?.name ?: "none",
                    sdk = Build.VERSION.SDK_INT,
                    androidListed = listed,
                    directPermission = direct?.let { manager.hasPermission(it) },
                    ladder = plan?.let(OutputDiagnostics::ladder).orEmpty(),
                    android = androidSkipDetail(audio, format),
                ),
            )
        }
    }

    private data class OpenPrep(
        val inputs: RoutingInputs,
        val plan: RoutePlan,
        val warming: Boolean,
        val usbRevision: Long,
        val softwareVolume: Boolean,
        val detachGen: Long,
    )

    /** Opens the first output of the plan that will, for [requester], or throws with the reason. */
    private fun open(
        context: Context,
        supervisor: OutputSupervisor,
        reopen: ReopenState,
        format: StreamFormat,
        requester: Any,
    ): BitPerfectTransport {
        val audio = context.getSystemService(AudioManager::class.java)
            ?: throw BitPerfectTransportException("no_audio_manager")
        val prep = synchronized(this) {
            if ((owner != null && owner !== requester) ||
                (openingRequester != null && openingRequester !== requester)
            ) {
                throw BitPerfectTransportException("busy")
            }
            val detachGen = detachGeneration
            reopen.syncDetach(detachGen)
            val inputs = routingInputs(context, audio, format)
            val plan = plan(context, inputs)
            offerBlockedApproval(context, plan)
            offerBlockedPermission(context, plan)
            val warming = androidWarming(context, plan, format)
            if (format.dsdBitRate == null) noteWarmupEnd(context, audio, reopen, plan, warming)
            if (plan.ignoredTransient) {
                OutputDiagnostics.recordOnce(
                    "retrying outputs held back after an earlier fault: ${OutputDiagnostics.ladder(plan).joinToString(",")}",
                )
            }
            val prepared = OpenPrep(
                inputs = inputs,
                plan = plan,
                warming = warming,
                usbRevision = routeMemory.usbRevision,
                softwareVolume = AppSettings.usbSoftwareVolume.value,
                detachGen = detachGen,
            )
            // Claim the open slot last so an exception during prep can never strand openingRequester.
            openingRequester = requester
            openCancelledByRelease = false
            prepared
        }
        var chosen: RouteCandidate? = null
        var directDacId: DacId? = null
        val transport: BitPerfectTransport
        val androidUsb: Boolean
        try {
            synchronized(openLock) {
                val opened = try {
                    supervisor.open(prep.plan) { candidate ->
                        directDacId = null
                        try {
                            openCandidate(
                                context, audio, prep.inputs, reopen, candidate, supervisor.retrying,
                            ) { directDacId = it }.also { chosen = candidate }
                        } catch (error: BitPerfectTransportException) {
                            val (logRate, logBits) = openFailureDimensions(candidate, format)
                            OutputDiagnostics.recordOpenFailure(
                                OutputDiagnostics.openFailureLine(
                                    candidate.driver, logRate, logBits, candidate.convert, error,
                                ),
                                error,
                                candidate.driver,
                            )
                            val usbDirectMixerWarmup = !error.awaitsHandback &&
                                candidate.driver == BitPerfectDriver.DIRECT_PCM &&
                                !candidate.attachment.startsWith(WIRED_ATTACHMENT) &&
                                error.message == DIRECT_ROUTED_TO_MIXER &&
                                reopen.directMixerRetries < MAX_DIRECT_MIXER_WARMUP_RETRIES &&
                                androidWarmupSince()?.let { it in 0L..AndroidWarmup.WINDOW_MS } == true &&
                                usbAttachedNow(context)
                            if (usbDirectMixerWarmup) {
                                reopen.directMixerRetries++
                                val now = android.os.SystemClock.elapsedRealtime()
                                reopen.androidPollAtMs = now + AndroidWarmup.POLL_MS
                                throw BitPerfectTransportException(
                                    error.message.orEmpty(), error, error.kind, awaitsHandback = true, retrySame = true,
                                )
                            }
                            if (!error.awaitsHandback &&
                                (prep.plan.mode == BitPerfectMode.USB_DIRECT || prep.plan.mode == BitPerfectMode.USB_ANDROID) &&
                                error.kind == FailureKind.ROUTE_CHANGED &&
                                usbAttachedNow(context)
                            ) {
                                reopen.androidPollAtMs = android.os.SystemClock.elapsedRealtime() + AndroidWarmup.POLL_MS
                                throw BitPerfectTransportException(
                                    error.message.orEmpty(), error, error.kind, awaitsHandback = true, retrySame = true,
                                )
                            }
                            throw error
                        }
                    }
                } catch (error: BitPerfectTransportException) {
                    // Only a claim still waiting for the previous release keeps the short settle.
                    if (!(error.awaitsHandback && error.message == UsbdacDirectTransport.CLOSING_MESSAGE)) {
                        reopen.policyReopenDirect = false
                    }
                    val rawDsd = format.dsdBitRate != null
                    if (!rawDsd && !error.awaitsHandback && prep.warming) {
                        // Android may not offer the DAC's outputs yet: ask again shortly, until the window ends.
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (reopen.androidWaitStartedAtMs == null) reopen.androidWaitStartedAtMs = now
                        reopen.androidPollAtMs = now + AndroidWarmup.POLL_MS
                        throw BitPerfectTransportException(
                            error.message.orEmpty(), error, error.kind, awaitsHandback = true,
                        )
                    }
                    if (!rawDsd && !error.awaitsHandback &&
                        (prep.plan.mode == BitPerfectMode.USB_DIRECT || prep.plan.mode == BitPerfectMode.USB_ANDROID) &&
                        normalOutputPending(context)
                    ) {
                        throw BitPerfectTransportException(
                            error.message.orEmpty(), error, error.kind, awaitsHandback = true,
                        )
                    }
                    throw error
                }
                reopen.policyReopenDirect = false
                reopen.directMixerRetries = 0
                androidUsb = opened !is UsbdacDirectTransport &&
                    opened.driver != BitPerfectDriver.ANDROID_MIXER &&
                    chosen?.attachment?.startsWith(WIRED_ATTACHMENT) == false
                val direct = opened as? UsbdacDirectTransport
                val abortReason = synchronized(this) {
                    val detachedDuringOpen = direct != null && detachGeneration != prep.detachGen
                    val wasCancelled = (openingRequester === requester && openCancelledByRelease) ||
                        (owner != null && owner !== requester)
                    when {
                        detachedDuringOpen -> "usb_detached"
                        wasCancelled -> "released"
                        else -> {
                            openingRequester = null
                            openCancelledByRelease = false
                            if (androidUsb) {
                                // The DAC's media volume is in place before any audio.
                                armMediaVolume(context, androidDrives = true)
                                applyMediaVolume(context)
                            }
                            owner = requester
                            leadTarget = chosen?.attachment
                                ?.takeIf { !it.startsWith(WIRED_ATTACHMENT) }
                                ?.let { dacId(context, audio, it) }
                                ?.let { opened to it }
                            if (direct != null) {
                                _usbHasHardwareVolume.value = direct.volume != null
                                directDacId?.let { id ->
                                    val kind = directKind(direct)
                                    volumeTarget = VolumeTarget(direct, id, kind)
                                    useVolumeMemory(id, kind)
                                }
                            }
                            activeUsbPolicy = direct?.let {
                                ActiveUsbPolicy(
                                    prep.usbRevision,
                                    prep.softwareVolume,
                                    prep.inputs.settings.convert,
                                    resolveUsbOptions(context),
                                )
                            }
                            active = opened
                            if (direct != null) {
                                lastDetachNotifiedDeviceId = null
                            }
                            if (direct == null) {
                                val id = chosen?.let { dacId(context, audio, it.attachment) }
                                // Android passes a bit-perfect mixer's samples past its media volume,
                                // so the sink scales them using the DAC's shared Android media level and dB curve.
                                if (opened.driver == BitPerfectDriver.ANDROID_MIXER) {
                                    val saved = id?.let { dacMemory(context).mediaVolume(it) }
                                    val level = saved ?: currentMediaLevelOnDac(context, audio) ?: DacMemory.MEDIA_DEFAULT
                                    val dbSteps = mixerVolumeDbSteps(audio)
                                    sinkVolume = SinkVolume.of(opened, level, dbSteps)
                                    volumeTarget = id?.let { VolumeTarget(opened, it, VolumeKind.ANDROID_MEDIA) }
                                    id?.let { useVolumeMemory(it, VolumeKind.ANDROID_MEDIA) }
                                }
                            }
                            publishVolume(direct?.volume)
                            DacVolume.onSoftwareLevel(
                                if (direct == null) sinkVolume?.level else direct.takeIf { it.softwareVolume }?.softwareLevel,
                            )
                            null
                        }
                    }
                }
                if (abortReason != null) {
                    if (abortReason == "usb_detached") direct?.markDetached()
                    runCatching { opened.close() }.onFailure { Log.w(TAG, "Could not close aborted transport", it) }
                    if (direct != null) {
                        synchronized(this) {
                            if (active !is UsbdacDirectTransport && parked == null) letGoOfUsb()
                        }
                    }
                    throw BitPerfectTransportException(abortReason, kind = FailureKind.ROUTE_CHANGED)
                }
                transport = opened
            }
        } finally {
            synchronized(this) {
                if (openingRequester === requester) {
                    openingRequester = null
                    openCancelledByRelease = false
                }
            }
        }
        // Why a preferred output was passed over is for the logs, not the screen.
        supervisor.note?.let {
            Log.i(TAG, "Using ${transport.driver.label} for $format; passed over $it")
            OutputDiagnostics.recordPassedOver(transport.driver, it, transport.sampleRate, transport.validBits) {
                // Android's side of a USB DAC: what it offered, when the mixer was passed over or Direct PCM plays.
                if (it.driver == BitPerfectDriver.ANDROID_MIXER ||
                    (transport.driver == BitPerfectDriver.DIRECT_PCM && androidUsb)
                ) {
                    androidUsbDetail(context, audio, format, transport)
                } else {
                    ""
                }
            }
        }
        OutputDiagnostics.noteOpened(
            transport.driver,
            OutputDiagnostics.openSummary(
                driver = transport.driver,
                usbIds = (transport as? UsbdacDirectTransport)?.usbIds,
                sourceRate = format.sampleRate,
                sourceBits = format.sourceBits,
                outRate = transport.sampleRate,
                container = transport.outputBits,
                validBits = transport.validBits,
                converted = chosen?.convert == true,
                volume = transport.selectedVolumeMode,
            ),
        )
        return transport
    }

    @Synchronized
    private fun recover(
        supervisor: OutputSupervisor,
        reopen: ReopenState,
        transport: BitPerfectTransport,
        reason: TransportFailure,
        requester: Any,
    ): Boolean {
        if (owner !== requester || active !== transport) return false
        if (reason.policy) {
            // Not a fault: nothing is blocked, counted or waited on beyond the DAC's own settle.
            if (transport.isRawDsd && !rawDsdStillAllowedForPolicy(transport)) {
                return false
            }
            val direct = effectiveMode == BitPerfectMode.USB_DIRECT
            // The settle time is in place before the flag that waits on it.
            if (direct) reopen.directRetryAtMs = android.os.SystemClock.elapsedRealtime() + UsbHandback.FAILED_CLAIM_SETTLE_MS
            reopen.policyReopenDirect = direct
            return true
        }
        if (reason.kind == FailureKind.ROUTE_CHANGED) {
            val usbStillAttached = appContextForApprovals
                ?.let(UsbDirectDevices::manager)
                ?.let(UsbDirectDevices::audioDevice) != null
            // A DAC that is re-enumerating comes back as an Android output shortly.
            // Only for the DAC's own outputs: a wired jack's route loss has no wait.
            if (usbStillAttached && leadTarget?.first === transport) {
                val now = android.os.SystemClock.elapsedRealtime()
                handback.start(UsbHandback.FAILED_CLAIM_SETTLE_MS)
                reopen.androidPollAtMs = now + AndroidWarmup.POLL_MS
                if (transport is UsbdacDirectTransport) {
                    reopen.directRetryAtMs = now + UsbHandback.FAILED_CLAIM_SETTLE_MS
                }
            }
        }
        // Without the DAC there is nothing to retry: the ladder moves on as before.
        val more = supervisor.recordFailure(reason.kind, mayRetry = transport is UsbdacDirectTransport && usbDirectAttached())
        com.music.bitchord.data.AppDiagnostics.recordUsb(
            "output failed while playing: ${transport.driver.name} kind=${reason.kind.name}, " +
                "code=${OutputDiagnostics.sanitize(reason.message, 64)}, retry=${if (supervisor.retrying) "yes" else "no"}, " +
                "more=${if (more) "yes" else "no"}",
        )
        if (supervisor.retrying) {
            // The claim is given up and taken again after a short settle.
            reopen.directRetryAtMs = android.os.SystemClock.elapsedRealtime() + UsbHandback.FAILED_CLAIM_SETTLE_MS
        }
        return more
    }

    /** When a USB DAC was last seen newly attached (not at the first look); see [AndroidWarmup]. */
    private val usbArrival = UsbArrival()

    /** Time since the DAC was released by Direct USB or attached, whichever is the more recent. */
    private fun androidWarmupSince(): Long? {
        val now = android.os.SystemClock.elapsedRealtime()
        return AndroidWarmup.sinceChange(handback.sinceReleaseMs, usbArrival.seenAtMs?.let { now - it })
    }

    private fun usbAttachedNow(context: Context) =
        UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) != null

    private fun attachedUsbDeviceId(context: Context): Int? =
        UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)?.deviceId

    /** True when Android routes media to the listed USB DAC but exposes zero bit-perfect mixer and Direct PCM profiles. */
    private fun androidUsbLacksExclusiveOutput(audio: AudioManager?): Boolean {
        if (audio == null || Build.VERSION.SDK_INT < 29 || hasActiveDirectUsb) return false
        val usbAudio = MixerTransport.usbDevice(audio) ?: return false
        if (!mediaTargetsUsb(audio)) return false
        val hasMixer = Build.VERSION.SDK_INT >= 34 &&
            !MixerTransport.bitPerfectProfiles(audio, usbAudio).isNullOrEmpty()
        if (hasMixer) return false
        val allowFloat = DeviceProfiles.forUsbOutput(
            usbAudio.productName?.toString().orEmpty(),
        ).allowFloatDirectPcm
        val hasDirect = DirectAudioTrackTransport.candidateDepths(allowFloat = allowFloat).any { depth ->
            DirectAudioTrackTransport.supports(48_000, 2, depth, allowFloat = allowFloat) ||
                DirectAudioTrackTransport.supports(44_100, 2, depth, allowFloat = allowFloat)
        }
        return !hasDirect
    }

    private fun recordAndroidSupportFact(context: Context, audio: AudioManager?, plan: RoutePlan) {
        val deviceId = attachedUsbDeviceId(context) ?: return
        val hasAndroidExclusive = plan.candidates.any {
            it.driver == BitPerfectDriver.ANDROID_MIXER || it.driver == BitPerfectDriver.DIRECT_PCM
        }
        if (hasAndroidExclusive) {
            usbArrival.clearAndroidUnsupported(deviceId)
        } else if (plan.candidates.isEmpty() &&
            (plan.mode == BitPerfectMode.USB_ANDROID || plan.mode == BitPerfectMode.USB_DIRECT) &&
            androidUsbLacksExclusiveOutput(audio)
        ) {
            usbArrival.markAndroidUnsupported(deviceId)
        }
    }

    internal fun openFailureDimensions(candidate: RouteCandidate, format: StreamFormat): Pair<Int, Int> =
        if (candidate.driver == BitPerfectDriver.DIRECT_PCM) {
            candidate.sampleRate to candidate.bits
        } else {
            format.sampleRate to format.sourceBits
        }

    internal fun rawDsdAllowedAfterPolicyChange(
        effectiveMode: BitPerfectMode,
        dsdMode: UsbDsdMode,
        knownCapabilities: Boolean,
        resolvedMode: DsdTransportMode,
    ): Boolean {
        if (effectiveMode != BitPerfectMode.USB_DIRECT || dsdMode == UsbDsdMode.PCM) return false
        if (!knownCapabilities) return true
        return resolvedMode != DsdTransportMode.NONE
    }

    /** Returns `(knownCapabilities, resolvedDsdMode)` for [device] under [options]. */
    private fun resolveDsdStateForDevice(
        context: Context,
        device: UsbDevice,
        dsdBitRate: Int,
        channels: Int,
        options: UsbdacSessionOptions,
    ): Pair<Boolean, DsdTransportMode> {
        val live = UsbdacSessionHost.cachedCapabilities(device.deviceId)
        if (live != null) {
            return true to UsbdacSessionHost.resolveDsdMode(live, dsdBitRate, channels, options.dsdMode)
        }
        val persisted = context.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE)
            .getString("$USB_DSD_CAP_PREFIX${deviceKey(device)}", null)
            ?.let(PersistedDsdCapabilities::decode)
            ?.takeIf { it.compatibilityMode == options.compatibilityMode }
        if (persisted != null) {
            return true to UsbdacSessionHost.resolveDsdMode(persisted, dsdBitRate, channels, options.dsdMode)
        }
        return false to DsdTransportMode.NONE
    }

    /** Whether an active raw-DSD stream can still reopen as raw DSD under the updated policy. */
    private fun rawDsdStillAllowedForPolicy(transport: BitPerfectTransport): Boolean {
        val ctx = appContextForApprovals ?: return false
        val device = UsbDirectDevices.manager(ctx)?.let(UsbDirectDevices::audioDevice) ?: return false
        val options = resolveUsbOptions(ctx, device)
        val bitRate = transport.verification?.dsdBitRate ?: (transport.sampleRate * 8)
        val (known, resolved) = resolveDsdStateForDevice(ctx, device, bitRate, transport.channelCount, options)
        return rawDsdAllowedAfterPolicyChange(effectiveMode, options.dsdMode, known, resolved)
    }

    /** Whether [plan] is empty only because Android may not offer the DAC's outputs yet. */
    private fun androidWarming(context: Context, plan: RoutePlan, format: StreamFormat? = null): Boolean {
        if (format?.dsdBitRate != null) return false
        val deviceId = attachedUsbDeviceId(context)
        return AndroidWarmup.waits(
            mode = plan.mode,
            usbAttached = deviceId != null,
            planHasOutput = plan.candidates.isNotEmpty(),
            sinceChangeMs = androidWarmupSince(),
            knownUnsupported = usbArrival.isAndroidUnsupported(deviceId),
        )
    }

    /** One line when a wait for Android's outputs ends, so a log shows whether it was worth it. */
    private fun noteWarmupEnd(
        context: Context,
        audio: AudioManager,
        reopen: ReopenState,
        plan: RoutePlan,
        warming: Boolean,
    ) {
        val began = reopen.androidWaitStartedAtMs ?: return
        if (warming && plan.candidates.isEmpty()) return
        reopen.androidWaitStartedAtMs = null
        recordAndroidSupportFact(context, audio, plan)
        val waited = android.os.SystemClock.elapsedRealtime() - began
        com.music.bitchord.data.AppDiagnostics.recordUsb(
            if (plan.candidates.isNotEmpty()) {
                "Android offered the DAC's outputs after waiting $waited ms"
            } else {
                "Android offered no output for the DAC after waiting $waited ms"
            },
        )
    }

    /** Flush warmup expiry diagnostics when the sink's failover cap cuts off the wait before another [open]. */
    @Synchronized
    private fun onFailoverTimeout(context: Context, reopen: ReopenState, format: StreamFormat) {
        val began = reopen.androidWaitStartedAtMs ?: return
        reopen.androidWaitStartedAtMs = null
        reopen.androidPollAtMs = 0L
        val waited = android.os.SystemClock.elapsedRealtime() - began
        com.music.bitchord.data.AppDiagnostics.recordUsb(
            "Android offered no output for the DAC after waiting $waited ms",
        )
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val plan = plan(context, routingInputs(context, audio, format))
        if (plan.candidates.isEmpty() && plan.mode != BitPerfectMode.OFF) {
            recordNormalWithDac(context, audio, "no output of the plan can open", plan, format)
        }
    }

    private fun usbDirectAttached() =
        appContextForApprovals?.let(UsbDirectDevices::manager)?.let(UsbDirectDevices::audioDevice) != null

    /** Opens exactly [candidate]. Trying anything else is the supervisor's business. */
    private fun openCandidate(
        context: Context,
        audio: AudioManager,
        inputs: RoutingInputs,
        reopen: ReopenState,
        candidate: RouteCandidate,
        retrying: Boolean,
        onDirectDac: (DacId) -> Unit,
    ): BitPerfectTransport {
        val format = inputs.format
        if (candidate.driver != BitPerfectDriver.USB_DIRECT) closeParked()
        return when (candidate.driver) {
            BitPerfectDriver.USB_DIRECT -> openUsbDirect(context, format, reopen, candidate.convert, retrying, onDirectDac)
            BitPerfectDriver.ANDROID_MIXER -> {
                if (Build.VERSION.SDK_INT < 34) throw BitPerfectTransportException("android_version")
                MixerTransport.open(
                    audio, format.sampleRate, format.channels, format.sourceBits, candidate.convert,
                )
            }
            BitPerfectDriver.AAUDIO_EXCLUSIVE -> {
                if (Build.VERSION.SDK_INT < 27) throw BitPerfectTransportException("android_version")
                ExclusiveTransport.open(
                    audio, format.sampleRate, format.channels, format.sourceBits, candidate.convert,
                    // The exact candidate has already answered for the track's own format.
                    skipExact = candidate.convert,
                )
            }
            BitPerfectDriver.DIRECT_PCM -> {
                if (Build.VERSION.SDK_INT < 29) throw BitPerfectTransportException("android_version")
                val wired = candidate.attachment.startsWith(WIRED_ATTACHMENT)
                val device = if (wired) {
                    ExclusiveTransport.wiredHiResDevice(audio)
                } else {
                    MixerTransport.usbDevice(audio)
                } ?: throw BitPerfectTransportException("exclusive_unavailable", kind = FailureKind.ROUTE_CHANGED)
                val resolvedProfile = requireNotNull(
                    if (wired) inputs.device.wired?.profile else inputs.device.androidUsb?.profile,
                )
                val routing = DirectRouting.of(
                    wired,
                    usbAttached = MixerTransport.usbDevice(audio) != null ||
                        UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) != null,
                    competing = inputs.device.hasBluetooth || inputs.device.selectedOutputKind != null,
                )
                val cachedWiredDepth = wired &&
                    candidate.channels == 2 &&
                    wiredCapabilities?.takeIf { it.key == wiredKey(device) }
                        ?.directRatesByDepth?.get(candidate.sampleRate)?.contains(candidate.bits) == true
                DirectAudioTrackTransport.open(
                    device = device,
                    rate = candidate.sampleRate,
                    channels = candidate.channels,
                    bits = candidate.bits,
                    routing = routing,
                    progressTimeoutMs = resolvedProfile.progressTimeoutMs,
                    allowFloat = resolvedProfile.allowFloatDirectPcm,
                    allowCachedFallback = cachedWiredDepth && routing == DirectRouting.REQUESTED,
                    unresolvedKind = DirectAudioTrackTransport.unresolvedFailureKind(cachedWiredDepth),
                )
            }
        }
    }

    /** Opens Direct USB via `dev.usbdac` ([UsbdacDirectTransport]). */
    private fun openUsbDirect(
        context: Context,
        format: StreamFormat,
        reopen: ReopenState,
        convert: Boolean,
        retrying: Boolean,
        onDirectDac: (DacId) -> Unit,
    ): BitPerfectTransport {
        val usb = UsbDirectDevices.manager(context)
        val device = usb?.let(UsbDirectDevices::audioDevice)
        if (usb == null || device == null) {
            throw BitPerfectTransportException("no_usb", kind = FailureKind.ROUTE_CHANGED)
        }
        val devKey = deviceKey(device)
        val prefs = context.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE)
        val id = usbDacId(device)
        val memory = dacMemory(context)
        val options = resolveUsbOptions(context, device)
        val (knownDsdCaps, requestedDsdMode) = format.dsdBitRate?.let { bitRate ->
            resolveDsdStateForDevice(context, device, bitRate, format.channels, options)
        } ?: (true to DsdTransportMode.NONE)
        if (format.dsdBitRate != null &&
            !rawDsdAllowedAfterPolicyChange(BitPerfectMode.USB_DIRECT, options.dsdMode, knownDsdCaps, requestedDsdMode)
        ) {
            noteRawDsdFailed()
            throw BitPerfectTransportException("dsd_unavailable", kind = FailureKind.FORMAT_REJECTED)
        }
        if (format.dsdBitRate == null || requestedDsdMode != DsdTransportMode.NONE) {
            retuneParked(context, format, reopen, convert, requestedDsdMode)?.let { (retuned, retunedId) ->
                retunedId?.let(onDirectDac)
                return retuned
            }
        }
        // A level saved by an earlier version counts only up to the starting cap.
        val legacy = prefs.getFloat("$LEGACY_VOLUME_PREFIX$devKey", -1f)
            .takeIf { it > 0f && it <= 1f }?.coerceAtMost(DacMemory.START_CAP)
        var asked: VolumeKind? = null
        try {
            return UsbdacDirectTransport.open(
                context = context,
                device = device,
                rate = format.sampleRate,
                channels = format.channels,
                sourceBits = format.sourceBits,
                convert = convert,
                allowFixedVolume = isFixedVolumeApproved(context, device),
                savedLevel = { kind ->
                    asked = kind
                    memory.volume(id, kind) ?: memory.oldDirectVolume(id, legacy)
                },
                softwareVolume = AppSettings.usbSoftwareVolume.value,
                options = options,
                keepAliveSpeaker = context.getSystemService(AudioManager::class.java)
                    ?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    ?.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER },
                dsdBitRate = format.dsdBitRate,
                requestedDsdMode = requestedDsdMode,
                preferWiderContainer = retrying,
            ).also { direct ->
                com.music.bitchord.data.AppDiagnostics.updateUsbOpen(
                    "path=${if (retrying) "retry" else "fresh"} usb=${direct.usbIds} ${direct.setupLabel}",
                )
                prefs.edit()
                    .putBoolean("usb_hw_vol_$devKey", direct.volume != null)
                    .putString(
                        "$USB_DSD_CAP_PREFIX$devKey",
                        PersistedDsdCapabilities.from(direct.capabilities, options.compatibilityMode).encode(),
                    )
                    .apply()
                val kind = directKind(direct)
                // Restore DAC hardware volume to original on Direct USB close so Android's
                // mixer / media paths are never double-attenuated — unless Android refused
                // to control media volume on this DAC, in which case release at a safe
                // MEDIA_DEFAULT level instead.
                direct.releaseLevel = DacMemory.MEDIA_DEFAULT.takeIf { memory.volumeRefused(id) }
                // An old level moves only to a control that actually took it.
                if (kind == asked) {
                    memory.adoptOldVolume(id, kind, legacy)
                    prefs.edit().remove("$LEGACY_VOLUME_PREFIX$devKey").apply()
                }
                onDirectDac(id)
            }
        } catch (error: BitPerfectTransportException) {
            if (error.awaitsHandback &&
                (error.message == UsbdacDirectTransport.CLOSING_MESSAGE ||
                    error.message == UsbdacDirectTransport.CANNOT_OPEN_MESSAGE)
            ) {
                val retryMs = UsbHandback.CLOSING_RETRY_MS
                handback.start(retryMs)
                val now = android.os.SystemClock.elapsedRealtime()
                reopen.androidPollAtMs = now + retryMs
                if (retrying || reopen.policyReopenDirect) {
                    reopen.directRetryAtMs = now + retryMs
                }
            } else if (error.awaitsHandback) {
                handback.start(UsbHandback.FAILED_CLAIM_SETTLE_MS)
                synchronized(this) { forgetMediaVolume() }
            }
            if (error.message == "volume_unavailable") {
                prefs.edit().putBoolean("usb_hw_vol_$devKey", false).apply()
                _usbHasHardwareVolume.value = false
                synchronized(this) { requestFixedVolumeApproval(context, device) }
            }
            throw error
        }
    }

    /** Where a change on [transport] is saved: its own memory, however late it arrives. */
    private data class VolumeTarget(val transport: BitPerfectTransport, val dac: DacId, val kind: VolumeKind)
    @Volatile private var volumeTarget: VolumeTarget? = null

    private val volumeState = VolumeState()

    private fun useVolumeMemory(dac: DacId, kind: VolumeKind) {
        if (volumeState.use(VolumeState.Memory(dac, kind))) {
            Log.i(TAG, "Volume memory: $kind (was ${volumeState.last?.kind ?: "none"})")
        }
    }

    private fun directKind(transport: UsbdacDirectTransport) =
        if (transport.volume != null) VolumeKind.DIRECT_HARDWARE else VolumeKind.DIRECT_SOFTWARE

    /** The app's own volume and pre-computed gain for an open bit-perfect mixer output. */
    private data class SinkVolume(
        val transport: BitPerfectTransport,
        val level: Float,
        val gain: Double,
        val dbSteps: FloatArray?,
    ) {
        fun withLevel(next: Float): SinkVolume = of(transport, next, dbSteps)

        companion object {
            fun of(transport: BitPerfectTransport, level: Float, dbSteps: FloatArray?): SinkVolume {
                val gain = MediaVolumeCurve.gainForTable(level, dbSteps)
                return SinkVolume(transport, level, gain, dbSteps)
            }
        }
    }
    @Volatile private var sinkVolume: SinkVolume? = null

    /** Cached validated `STREAM_MUSIC` dB tables keyed by (deviceType, maxIndex); empty array = invalid. */
    private val mixerDbTableCache = java.util.concurrent.ConcurrentHashMap<Pair<Int, Int>, FloatArray>()

    private fun sinkLevel(transport: BitPerfectTransport): Float? {
        if (transport.driver != BitPerfectDriver.ANDROID_MIXER) return null
        return sinkVolume?.takeIf { it.transport === transport }?.level ?: DacMemory.MEDIA_DEFAULT
    }

    private fun sinkGain(transport: BitPerfectTransport): Double? {
        if (transport.driver != BitPerfectDriver.ANDROID_MIXER) return null
        return sinkVolume?.takeIf { it.transport === transport }?.gain
            ?: BitPerfectPcm.softwareGain(DacMemory.MEDIA_DEFAULT)
    }

    private fun currentMediaLevelOnDac(context: Context, audio: AudioManager?): Float? {
        if (mediaGuard.engaged) {
            return mediaGuard.targetIndex
                ?.let { it.toFloat() / mediaMax.coerceAtLeast(1) }
                ?.takeIf { it > 0f && it <= 1f }
                ?: DacMemory.MEDIA_DEFAULT
        }
        if (audio == null || !mediaOnDac(audio) || !mediaDacCertain(context, audio)) return null
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return null
        val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        return (current.toFloat() / max).takeIf { it > 0f && it <= 1f }
    }

    private fun mixerVolumeDbSteps(audio: AudioManager?): FloatArray? {
        if (audio == null || Build.VERSION.SDK_INT < 28) return null
        val usb = MixerTransport.usbDevice(audio) ?: return null
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return null
        val cached = mixerDbTableCache.computeIfAbsent(usb.type to max) {
            val raw = FloatArray(max + 1) { index ->
                runCatching { audio.getStreamVolumeDb(AudioManager.STREAM_MUSIC, index, usb.type) }
                    .getOrDefault(Float.NaN)
            }
            MediaVolumeCurve.validate(raw) ?: FloatArray(0)
        }
        return cached.takeIf { it.size >= 2 }
    }

    private val mediaVolume = MediaVolumeRequest()

    private val _guardedLevel = MutableStateFlow<Float?>(null)

    /** The loudness held while Android will not lower its volume, as a share of its range; null when not reducing. */
    val guardedMediaLevel: StateFlow<Float?> = _guardedLevel.asStateFlow()

    private val _volumeEvents = MutableStateFlow(0)

    /** Counts every change of a volume in force, so a screen reads Android's again. */
    val volumeEvents: StateFlow<Int> = _volumeEvents.asStateFlow()
    private var mediaMax = 15

    private fun publishMediaVolume() {
        _guardedLevel.value = mediaGuard.targetIndex?.let { it.toFloat() / mediaMax.coerceAtLeast(1) }
        _volumeEvents.value += 1
    }

    /** What the bound [MediaVolumeGuard] needs to know about Android's volume steps. */
    @Volatile private var volumeSteps: ((Int, Int) -> Float)? = null
    private val mediaGuard = MediaVolumeGuard { current, target -> volumeSteps?.invoke(current, target) ?: 1f }

    /** Outcome of stepping [mediaGuard] via hardware volume keys. */
    enum class GuardedStepResult { NOT_ENGAGED, MOVED, AT_LIMIT }

    /** Pure index-space step helper so 15-step (and any <20-step) streams always advance by >= 1 step. */
    internal fun nextGuardedStepIndex(currentIndex: Int, direction: Int, max: Int): Int {
        val safeMax = max.coerceAtLeast(1)
        val delta = maxOf(1, Math.round(safeMax * GUARD_KEY_STEP))
        return (currentIndex + direction * delta).coerceIn(0, safeMax)
    }

    /** The last media volume step seen on the DAC, so only a change counts as the listener's. */
    private var seenMediaIndex: Int? = null
    private var routeCheckedAtMs = 0L
    private var mediaGuardRetriedAttachment: Int? = null
    private var mediaGuardUserAdjusted = false

    /**
     * Whether USB still lists the DAC. Android drops its output a moment after
     * USB does, and in between the DAC cannot be told apart from a new one.
     */
    private fun usbDacPresent(context: Context): Boolean =
        UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) != null

    /** A USB DAC that Android drives is due its media volume, bit-perfect on or off. */
    private fun armMediaVolume(context: Context, androidDrives: Boolean = false) {
        val manager = UsbDirectDevices.manager(context) ?: return
        val device = UsbDirectDevices.audioDevice(manager) ?: return
        // Direct USB is about to take this one over and set its own volume.
        if (!androidDrives && effectiveMode == BitPerfectMode.USB_DIRECT && manager.hasPermission(device)) return
        mediaVolume.arm(device.deviceId)
    }

    private fun forgetMediaVolume() {
        mediaVolume.clear()
        mediaGuard.release()
        seenMediaIndex = null
        mediaGuardRetriedAttachment = null
        mediaGuardUserAdjusted = false
        volumeState.leave(VolumeKind.ANDROID_MEDIA)
        publishMediaVolume()
    }

    /**
     * Re-tries setting Android media volume once playback is actively routed to USB:
     * a refusal right before `AudioTrack.play()` often clears once the stream is live.
     */
    @Synchronized
    private fun onTransportAdvancing(context: Context, transport: BitPerfectTransport) {
        if (active !== transport || transport.driver != BitPerfectDriver.DIRECT_PCM ||
            !mediaGuard.engaged || mediaGuardUserAdjusted
        ) return
        val attached = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) ?: return
        if (mediaGuardRetriedAttachment == attached.deviceId) return
        mediaGuardRetriedAttachment = attached.deviceId
        mediaVolume.rearmIfSettled(attached.deviceId)
        applyMediaVolume(context)
    }

    /**
     * Lets the listener adjust or release [mediaGuard] directly via the ReChord volume slider
     * when Android refuses `STREAM_MUSIC` changes on a USB DAC. Raising to Android's active
     * level (or Android accepting the requested volume) releases [mediaGuard] immediately back
     * to unity bit-exact gain.
     */
    @Synchronized
    fun adjustGuardedMediaLevel(level: Float): Boolean {
        if (!mediaGuard.engaged) return false
        val context = appContextForApprovals ?: return false
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        if (!mediaOnDac(audio)) {
            forgetMediaVolume()
            return false
        }
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val clamped = level.coerceIn(0f, 1f)
        val wanted = DacMemory.mediaIndex(clamped, max)
        return applyGuardedMediaIndexLocked(context, audio, wanted, clamped, max)
    }

    /** Steps [mediaGuard] up or down in index space for hardware volume keys. */
    @Synchronized
    fun stepGuardedMediaLevel(direction: Int): GuardedStepResult {
        val currentTarget = mediaGuard.targetIndex ?: return GuardedStepResult.NOT_ENGAGED
        val context = appContextForApprovals ?: return GuardedStepResult.NOT_ENGAGED
        val audio = context.getSystemService(AudioManager::class.java) ?: return GuardedStepResult.NOT_ENGAGED
        if (!mediaOnDac(audio)) {
            forgetMediaVolume()
            return GuardedStepResult.NOT_ENGAGED
        }
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val nextIndex = nextGuardedStepIndex(currentTarget, direction, max)
        if (nextIndex == currentTarget) return GuardedStepResult.AT_LIMIT
        val fraction = nextIndex.toFloat() / max
        applyGuardedMediaIndexLocked(context, audio, nextIndex, fraction, max)
        return if (mediaGuard.engaged && mediaGuard.targetIndex == currentTarget) {
            GuardedStepResult.AT_LIMIT
        } else {
            GuardedStepResult.MOVED
        }
    }

    private fun applyGuardedMediaIndexLocked(
        context: Context,
        audio: AudioManager,
        wanted: Int,
        clampedFraction: Float,
        max: Int,
    ): Boolean {
        mediaMax = max
        mediaGuardUserAdjusted = true
        val before = runCatching { audio.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(max)
        if (before != wanted) {
            runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, wanted, 0) }
        }
        val current = runCatching { audio.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(before)
        val usb = MixerTransport.usbDevice(audio)
        val certain = usb != null && mediaDacCertain(context, audio)
        val id = usb?.let { dacId(context, audio, ANDROID_USB_ATTACHMENT + it.id) }
        // Only a volume that actually moved proves Android accepts changes; a no-op (wanted == before)
        // must not clear volumeRefused or release the guard before Android moves.
        if (current == wanted && current != before) {
            mediaGuard.release()
            seenMediaIndex = current
            if (certain && id != null) {
                dacMemory(context).saveVolumeRefused(id, false)
                if (wanted > 0) dacMemory(context).saveMediaVolume(id, wanted.toFloat() / max)
            }
        } else {
            if (usb != null) {
                volumeSteps = { cur, goal -> reductionGain(audio, usb.type, cur, goal, max) }
            }
            val effectiveTarget = if (clampedFraction >= GUARD_RELEASE_THRESHOLD || wanted >= current) {
                current
            } else {
                wanted
            }
            mediaGuard.setTarget(current, effectiveTarget)
            if (certain && id != null) {
                // Save the actual playing loudness (effectiveTarget/max, never blindly 1.0
                // when Android is below max) so next attach never blasts louder than heard now.
                val saved = effectiveTarget.toFloat() / max
                if (saved > 0f) dacMemory(context).saveMediaVolume(id, saved)
            }
        }
        publishMediaVolume()
        return true
    }

    /**
     * Puts the listener's media volume, else [DacMemory.MEDIA_DEFAULT], in place
     * before sound reaches a USB DAC through Android. Android keeps that volume
     * per output, only sets the active one and may ignore the request: playback
     * carries on, and where it shows more than the default ReChord plays quieter.
     * A bit-perfect mixer ignores the volume and Direct USB bypasses it.
     */
    @Synchronized
    private fun applyMediaVolume(context: Context) {
        val open = active
        if (open is UsbdacDirectTransport || open?.driver == BitPerfectDriver.ANDROID_MIXER) {
            // ReChord's volume applies here; the next Android path asks afresh.
            forgetMediaVolume()
            return
        }
        if (!mediaVolume.pending) return
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val usb = MixerTransport.usbDevice(audio) ?: return
        // Playback is going elsewhere: the request waits.
        if (!mediaOnDac(audio)) return
        val attached = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) ?: return
        // Fixed-volume Android endpoints intentionally pass unity PCM to external volume gear;
        // settle the attachment without software attenuation or marking it volume-refused.
        if (audio.isVolumeFixed) {
            mediaVolume.settle(attached.deviceId)
            mediaGuard.release()
            publishMediaVolume()
            return
        }
        val id = dacId(context, audio, ANDROID_USB_ATTACHMENT + usb.id) ?: return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        mediaMax = max
        val fallback = DacMemory.mediaIndex(DacMemory.MEDIA_DEFAULT, max)
        val certain = mediaDacCertain(context, audio)
        val saved = if (certain) dacMemory(context).mediaVolume(id) else null
        val target = saved?.let { DacMemory.mediaIndex(it, max) } ?: fallback
        val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val outcome = mediaVolume.attempt(
            attachment = attached.deviceId,
            targetsDac = true,
            target = target,
            fallback = fallback,
            read = { audio.getStreamVolume(AudioManager.STREAM_MUSIC) },
            set = { audio.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0) },
            mayRaise = certain,
        )
        if (outcome != MediaVolumeRequest.Outcome.Applied && outcome !is MediaVolumeRequest.Outcome.Refused) return
        seenMediaIndex = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        // The level is in place: changes from here are saved as Android's.
        useVolumeMemory(id, VolumeKind.ANDROID_MEDIA)
        val refused = outcome is MediaVolumeRequest.Outcome.Refused
        if (refused) Log.w(TAG, "Android did not set the media volume")
        // Only a volume that moved clears a refusal: one already in place proves nothing.
        if (certain && (refused || seenMediaIndex != before)) dacMemory(context).saveVolumeRefused(id, refused)
        // This request supersedes any earlier reduction, another DAC's included.
        val guardTarget = if (certain) target else fallback
        if (outcome is MediaVolumeRequest.Outcome.Refused && outcome.current > guardTarget) {
            volumeSteps = { current, goal -> reductionGain(audio, usb.type, current, goal, max) }
            mediaGuard.engage(outcome.current, guardTarget)
        } else {
            mediaGuard.release()
        }
        publishMediaVolume()
    }

    private fun reductionGain(audio: AudioManager, type: Int, current: Int, target: Int, max: Int): Float {
        fun decibels(index: Int) = if (Build.VERSION.SDK_INT >= 28) {
            runCatching { audio.getStreamVolumeDb(AudioManager.STREAM_MUSIC, index, type) }.getOrNull()
        } else {
            null
        }
        return MediaVolumeGuard.gainFor(current, target, max, decibels(current), decibels(target))
    }

    /** A system setting changed: save the DAC's media volume if the listener moved it. */
    @Synchronized
    private fun onMediaVolumeChanged(context: Context) {
        try {
            handleMediaVolumeChanged(context)
        } finally {
            publishMediaVolume()
        }
    }

    private fun handleMediaVolumeChanged(context: Context) {
        applyMediaVolume(context)
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val attached = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) ?: return
        val open = active
        if (open is UsbdacDirectTransport || open?.driver == BitPerfectDriver.ANDROID_MIXER) return
        if (!mediaVolume.isSettled(attached.deviceId)) return
        if (volumeState.current?.kind != VolumeKind.ANDROID_MEDIA) return
        val usb = MixerTransport.usbDevice(audio) ?: return
        if (!mediaOnDac(audio)) {
            forgetMediaVolume()
            return
        }
        if (!mediaDacCertain(context, audio)) {
            mediaGuard.onVolume(audio.getStreamVolume(AudioManager.STREAM_MUSIC))
            return
        }
        val index = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (index == seenMediaIndex) return
        seenMediaIndex = index
        // A level above the default reached while still reducing is not a choice of one.
        if (mediaGuard.engaged && !mediaGuard.onVolume(index)) return
        val id = dacId(context, audio, ANDROID_USB_ATTACHMENT + usb.id) ?: return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        dacMemory(context).saveMediaVolume(id, index.toFloat() / max)
    }

    /**
     * Follows media on and off the DAC, which no device callback reports: a
     * reduction ends once media has left, never before, and the DAC is asked
     * again when media returns. Looked up at most once a second.
     */
    @Synchronized
    private fun followMediaRoute(context: Context) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - routeCheckedAtMs < ROUTE_CHECK_INTERVAL_MS) return
        routeCheckedAtMs = now
        leaveMediaIfOffDac(context)
        armMediaVolume(context, androidDrives = true)
    }

    @Synchronized
    private fun leaveMediaIfOffDac(context: Context) {
        val attached = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
        if (!mediaGuard.engaged && (attached == null || !mediaVolume.isSettled(attached.deviceId))) return
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        if (!mediaOnDac(audio)) forgetMediaVolume()
    }

    /**
     * Whether ReChord's media is on the USB DAC: Android routes media there and
     * the listener's pick, or the newest connection, does not send it elsewhere.
     */
    private fun mediaOnDac(audio: AudioManager): Boolean {
        val wanted = selectedOutputKind(audio) ?: AudioRouting.newestKind
        return (wanted == null || wanted == AudioRouting.Kind.USB) && mediaTargetsUsb(audio)
    }

    /** The reduction for [transport]: only an exclusive output on a USB DAC that follows media volume. */
    private fun reductionOn(transport: BitPerfectTransport): Float {
        if (transport.driver == BitPerfectDriver.USB_DIRECT || transport.driver == BitPerfectDriver.ANDROID_MIXER) {
            return 1f
        }
        return if (leadTarget?.first === transport) mediaGuard.gain else 1f
    }

    /**
     * Whether the DAC whose volume would be read or set is known: Android must
     * say where media plays, which it only does from Android 13, and one USB DAC
     * must be attached.
     */
    private fun mediaDacCertain(context: Context, audio: AudioManager): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val usbOutputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { AudioRouting.kindOf(it.type) == AudioRouting.Kind.USB }
            .map { it.address }
            .distinct()
        val attached = UsbDirectDevices.manager(context)?.deviceList?.values.orEmpty()
            .count(UsbDirectDevices::isAudioPlaybackDevice)
        return usbOutputs.size == 1 && attached == 1
    }

    private fun mediaTargetsUsb(audio: AudioManager): Boolean {
        val target = if (Build.VERSION.SDK_INT >= 33) {
            val media = android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .build()
            audio.getAudioDevicesForAttributes(media).firstOrNull()?.type
        } else {
            AudioRouting.activeOf(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS), null)?.type
        }
        return target != null && AudioRouting.kindOf(target) == AudioRouting.Kind.USB
    }

    private val memoryLock = Any()
    @Volatile private var memoryInstance: DacMemory? = null

    private fun dacMemory(context: Context): DacMemory = memoryInstance ?: synchronized(memoryLock) {
        memoryInstance ?: DacMemory(
            object : DacMemory.Store {
                private val prefs = context.applicationContext
                    .getSharedPreferences(MEMORY_PREFS, Context.MODE_PRIVATE)

                override fun get(key: String): String? = prefs.getString(key, null)
                override fun put(key: String, value: String) = prefs.edit().putString(key, value).apply()
                override fun clear() = prefs.edit().clear().apply()
            },
            stamp = "${BuildConfig.VERSION_CODE}|${Build.FINGERPRINT}",
        ).also { memoryInstance = it }
    }

    private fun usbDacId(device: UsbDevice): DacId = DacId.usb(
        model = "${device.vendorId}:${device.productId}:${device.manufacturerName.orEmpty()}:" +
            device.productName.orEmpty(),
        serial = runCatching { device.serialNumber }.getOrNull().orEmpty(),
    )

    /** Which DAC a candidate's attachment stands for, the same one whichever path reaches it. */
    private fun dacId(context: Context, audio: AudioManager?, attachment: String): DacId? {
        val wired = attachment.startsWith(WIRED_ATTACHMENT)
        val device = audio?.let {
            if (wired) ExclusiveTransport.wiredHiResDevice(it) else MixerTransport.usbDevice(it)
        }
        if (!wired) {
            val manager = UsbDirectDevices.manager(context)
            val direct = manager?.let(UsbDirectDevices::audioDevice)
            // With several USB devices attached, the USB identity must belong to
            // the output Android names; Direct USB has no Android output.
            val matches = direct != null && (device == null || manager.deviceList.size == 1 ||
                direct.productName?.let { device.productName?.toString()?.contains(it) } == true)
            if (matches) return usbDacId(requireNotNull(direct))
        }
        if (device == null) return null
        val address = if (Build.VERSION.SDK_INT >= 28) device.address.orEmpty() else ""
        return DacId.output(device.type, device.productName?.toString().orEmpty(), address)
    }

    internal fun shouldPersistFailure(candidate: RouteCandidate): Boolean =
        candidate.driver != BitPerfectDriver.USB_DIRECT &&
            !(candidate.driver == BitPerfectDriver.DIRECT_PCM &&
                candidate.attachment.startsWith(RouteMemory.ANDROID_ATTACHMENT))

    private fun saveLastingFailure(candidate: RouteCandidate, reason: SkipReason) {
        // Direct USB and USB Direct PCM failures stay in-process (RouteMemory) and are
        // never saved to disk so attach/handback races, setting changes, or replugs start clean.
        if (!shouldPersistFailure(candidate)) return
        val context = appContextForApprovals ?: return
        val audio = context.getSystemService(AudioManager::class.java)
        val id = dacId(context, audio, candidate.attachment) ?: return
        dacMemory(context).saveFailure(id, candidate, reason)
    }

    private const val MAX_DIRECT_MIXER_WARMUP_RETRIES = 3
    private const val GUARD_RELEASE_THRESHOLD = 0.99f
    private const val GUARD_KEY_STEP = 0.05f

    /**
     * What a USB DAC was last given its lead-in silence for: the format on the
     * wire, which is what the DAC switches on. A 16-bit track kept on a 24-bit
     * setup is no switch.
     */
    private data class LeadFormat(
        val dac: String,
        val driver: BitPerfectDriver,
        val sampleRate: Int,
        val outputBits: Int,
        val validBits: Int,
    )

    /** The DAC behind the open transport; null on an output that gets no lead-in. */
    @Volatile private var leadTarget: Pair<BitPerfectTransport, DacId>? = null
    private var leadDue: Pair<BitPerfectTransport, LeadFormat>? = null
    private var leadHeard: LeadFormat? = null

    private val _leadInChoice = MutableStateFlow<Int?>(null)

    /** The attached USB DAC's lead-in silence in milliseconds; null without one. */
    val leadInChoice: StateFlow<Int?> = _leadInChoice.asStateFlow()

    @Synchronized
    private fun leadInMs(transport: BitPerfectTransport): Int {
        val (_, id) = leadTarget?.takeIf { it.first === transport } ?: return 0
        val format = LeadFormat(
            id.read.first(), transport.driver, transport.sampleRate, transport.outputBits, transport.validBits,
        )
        if (format == leadHeard) return 0
        // Not heard until played through: a reopen during the silence gets it again.
        leadHeard = null
        leadDue = transport to format
        val context = appContextForApprovals ?: return 0
        return dacMemory(context).leadInMs(id)
    }

    @Synchronized
    private fun leadInPlayed(transport: BitPerfectTransport) {
        leadDue?.takeIf { it.first === transport }?.let { leadHeard = it.second }
    }

    @Synchronized
    private fun forgetLeadIn() {
        leadHeard = null
    }

    /** The USB DAC whose settings apply: the attached one, held or listed. */
    private fun attachedUsbDac(context: Context, audio: AudioManager?): DacId? {
        val listed = audio?.let(MixerTransport::usbDevice)
        return dacId(context, audio, ANDROID_USB_ATTACHMENT + listed?.id)
    }

    private fun refreshLeadIn(context: Context, audio: AudioManager?) {
        val id = attachedUsbDac(context, audio)
        if (id == null) leadHeard = null
        _leadInChoice.value = id?.let(dacMemory(context)::leadInMs)
    }

    /** Takes effect the next time an output opens; playback is left alone. */
    @Synchronized
    fun chooseLeadIn(context: Context, millis: Int) {
        val id = attachedUsbDac(context, context.getSystemService(AudioManager::class.java)) ?: return
        dacMemory(context).saveLeadInMs(id, millis)
        leadHeard = null
        _leadInChoice.value = millis
    }

    /** A stopped Direct USB stream whose DAC is still claimed, waiting to be retuned. */
    private class Parked(
        val transport: UsbdacDirectTransport,
        val requester: Any,
        val policy: ActiveUsbPolicy?,
        val expiry: ScheduledFuture<*>,
    )

    @Volatile private var parkedStream: Parked? = null
    private val parked: UsbdacDirectTransport? get() = parkedStream?.transport
    private val parkTimer by lazy {
        Executors.newSingleThreadScheduledExecutor { Thread(it, "ReChord-DAC-park").apply { isDaemon = true } }
    }

    private val _reconnectOnRateChange = MutableStateFlow<Boolean?>(null)

    /** Whether the attached USB DAC is released between formats; null without one. */
    val reconnectOnRateChange: StateFlow<Boolean?> = _reconnectOnRateChange.asStateFlow()

    private val _usbDsdModeChoice = MutableStateFlow(AppSettings.usbDsdMode.value)
    val usbDsdModeChoice: StateFlow<UsbDsdMode> = _usbDsdModeChoice.asStateFlow()

    private val _usbCompatibilityChoice = MutableStateFlow(AppSettings.usbCompatibilityMode.value)
    val usbCompatibilityChoice: StateFlow<UsbCompatibilityMode> = _usbCompatibilityChoice.asStateFlow()

    private val _usbStrictClockChoice = MutableStateFlow(AppSettings.usbStrictClockVerification.value)
    val usbStrictClockChoice: StateFlow<Boolean> = _usbStrictClockChoice.asStateFlow()

    private val _usbBufferProfileChoice = MutableStateFlow(AppSettings.usbBufferProfile.value)
    val usbBufferProfileChoice: StateFlow<UsbBufferProfile> = _usbBufferProfileChoice.asStateFlow()

    internal fun captureLiveFeedbackTrace(): String? {
        val transport = synchronized(this) { (active as? UsbdacDirectTransport) ?: parked } ?: return null
        return transport.captureFeedbackTraceJson()
    }

    private fun attachedDirectDac(context: Context): DacId? =
        UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)?.let(::usbDacId)

    private fun resolveUsbOptions(context: Context, device: UsbDevice? = null): UsbdacSessionOptions {
        val id = device?.let(::usbDacId) ?: attachedDirectDac(context)
        val memory = dacMemory(context)
        return UsbdacSessionOptions(
            dsdMode = id?.let { memory.dsdMode(it, AppSettings.usbDsdMode.value) } ?: AppSettings.usbDsdMode.value,
            compatibilityMode = id?.let { memory.compatibilityMode(it, AppSettings.usbCompatibilityMode.value) }
                ?: AppSettings.usbCompatibilityMode.value,
            strictClockVerification = id?.let { memory.strictClockVerification(it, AppSettings.usbStrictClockVerification.value) }
                ?: AppSettings.usbStrictClockVerification.value,
            bufferProfile = id?.let { memory.bufferProfile(it, AppSettings.usbBufferProfile.value) }
                ?: AppSettings.usbBufferProfile.value,
            captureFeedbackTrace = true,
        )
    }

    private fun refreshUsbOptions(context: Context) {
        val resolved = resolveUsbOptions(context)
        _usbDsdModeChoice.value = resolved.dsdMode
        _usbCompatibilityChoice.value = resolved.compatibilityMode
        _usbStrictClockChoice.value = resolved.strictClockVerification
        _usbBufferProfileChoice.value = resolved.bufferProfile
    }

    @Synchronized
    fun chooseUsbDsdMode(context: Context, mode: UsbDsdMode) {
        val dac = attachedDirectDac(context)
        if (dac != null) dacMemory(context).saveDsdMode(dac, mode) else AppSettings.setUsbDsdMode(mode)
        rawDsdSuppressedUntilMs = 0L
        _usbDsdModeChoice.value = mode
        routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
        closeParkedAsync(detachParkedLocked())
        UsbDirectDevices.onChanged?.invoke()
    }

    private fun clearAttachedUsbCapabilityCacheLocked(context: Context) {
        val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) ?: return
        UsbdacSessionHost.forgetCapabilities(device.deviceId)
        context.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove("$USB_DSD_CAP_PREFIX${deviceKey(device)}")
            .apply()
    }

    @Synchronized
    fun chooseUsbCompatibilityMode(context: Context, mode: UsbCompatibilityMode) {
        val changed = mode != _usbCompatibilityChoice.value
        val dac = attachedDirectDac(context)
        if (dac != null) dacMemory(context).saveCompatibilityMode(dac, mode) else AppSettings.setUsbCompatibilityMode(mode)
        rawDsdSuppressedUntilMs = 0L
        _usbCompatibilityChoice.value = mode
        if (changed) clearAttachedUsbCapabilityCacheLocked(context)
        routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
        closeParkedAsync(detachParkedLocked())
        UsbDirectDevices.onChanged?.invoke()
    }

    @Synchronized
    fun chooseUsbStrictClockVerification(context: Context, strict: Boolean) {
        val dac = attachedDirectDac(context)
        if (dac != null) dacMemory(context).saveStrictClockVerification(dac, strict) else AppSettings.setUsbStrictClockVerification(strict)
        rawDsdSuppressedUntilMs = 0L
        _usbStrictClockChoice.value = strict
        routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
        closeParkedAsync(detachParkedLocked())
        UsbDirectDevices.onChanged?.invoke()
    }

    @Synchronized
    fun chooseUsbBufferProfile(context: Context, profile: UsbBufferProfile) {
        val dac = attachedDirectDac(context)
        if (dac != null) dacMemory(context).saveBufferProfile(dac, profile) else AppSettings.setUsbBufferProfile(profile)
        rawDsdSuppressedUntilMs = 0L
        _usbBufferProfileChoice.value = profile
        routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
        closeParkedAsync(detachParkedLocked())
        UsbDirectDevices.onChanged?.invoke()
    }

    private fun refreshRateSwitching(context: Context) {
        _reconnectOnRateChange.value =
            attachedDirectDac(context)?.let(dacMemory(context)::reconnectsOnRateChange)
    }

    /** Playback is left alone; the choice applies at the next change of format. */
    @Synchronized
    fun chooseRateSwitching(context: Context, reconnect: Boolean) {
        val id = attachedDirectDac(context) ?: return
        dacMemory(context).saveReconnectOnRateChange(id, reconnect)
        _reconnectOnRateChange.value = reconnect
        // What failed under the other choice may work under this one. The open
        // stream's policy is untouched, so playback carries on.
        routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
        if (reconnect) closeParkedAsync(detachParkedLocked())
    }

    @Synchronized
    private fun park(requester: Any): Boolean {
        if (owner !== requester) return false
        val transport = active as? UsbdacDirectTransport ?: return false
        val context = appContextForApprovals ?: return false
        val dac = attachedDirectDac(context) ?: return false
        if (policyChange(transport) != null || dacMemory(context).reconnectsOnRateChange(dac)) return false
        if (!transport.park()) return false
        val expiry = parkTimer.schedule({ expireParked(transport) }, PARK_MS, TimeUnit.MILLISECONDS)
        parkedStream = Parked(transport, requester, activeUsbPolicy, expiry)
        leasedStatus = null
        owner = null
        active = null
        // The volume control stays on the parked DAC, so a change made now is kept.
        activeUsbPolicy = null
        return true
    }

    private fun expireParked(transport: UsbdacDirectTransport) {
        closeParked { it.transport === transport }
    }

    private fun discardParked(requester: Any) {
        closeParked { it.requester === requester }
    }

    /** Detaches a parked DAC under this monitor without running blocking USB close I/O. */
    private fun detachParkedLocked(predicate: (Parked) -> Boolean = { true }): Parked? {
        val held = parkedStream ?: return null
        if (!predicate(held)) return null
        parkedStream = null
        held.expiry.cancel(false)
        if (volumeTarget?.transport === held.transport) volumeTarget = null
        leadHeard = null
        letGoOfUsb()
        publishIdle()
        return held
    }

    /** Closes a detached parked DAC outside this monitor and refreshes handback on completion. */
    private fun closeDetachedParked(held: Parked) {
        runCatching { held.transport.close() }.onFailure { Log.w(TAG, "Could not close the parked DAC", it) }
        synchronized(this) {
            if (active !is UsbdacDirectTransport && parked == null) {
                if (usbDirectAttached()) handback.start() else handback.clear()
            }
        }
    }

    private fun closeParkedAsync(held: Parked?) {
        if (held != null) parkTimer.execute { closeDetachedParked(held) }
    }

    /** Gives a parked DAC back to Android, closing USB I/O outside this monitor. */
    private fun closeParked(predicate: (Parked) -> Boolean = { true }) {
        val held = synchronized(this) { detachParkedLocked(predicate) } ?: return
        closeDetachedParked(held)
    }

    /** Whether Direct USB would still open the parked DAC the way it was opened. */
    private fun isParkedPolicyCurrent(held: Parked): Boolean {
        val policy = held.policy ?: return false
        val currentOptions = appContextForApprovals?.let { resolveUsbOptions(it) } ?: policy.options
        return effectiveMode == BitPerfectMode.USB_DIRECT && policy.revision == routeMemory.usbRevision &&
            policy.softwareVolume == AppSettings.usbSoftwareVolume.value &&
            policy.convert == AppSettings.convertForLimitedDac.value &&
            policy.options == currentOptions
    }

    /** Starts the handback once Direct USB has closed. */
    private fun letGoOfUsb() {
        val usbStillAttached = appContextForApprovals
            ?.let(UsbDirectDevices::manager)
            ?.let(UsbDirectDevices::audioDevice) != null
        if (usbStillAttached) handback.start() else handback.clear()
        volumeState.leave(VolumeKind.DIRECT_HARDWARE, VolumeKind.DIRECT_SOFTWARE)
        // Direct USB drove the DAC: Android's volume is due again.
        forgetMediaVolume()
        // Android drives the released DAC at full hardware volume, whichever
        // driver stays selected.
        if (usbStillAttached) appContextForApprovals?.let { armMediaVolume(it, androidDrives = true) }
        publishVolume(null)
        DacVolume.onSoftwareLevel(null)
    }

    /** Moves the parked DAC to [format]; null with none parked. A failure closes it for a fresh claim. */
    private fun retuneParked(
        context: Context,
        format: StreamFormat,
        reopen: ReopenState,
        convert: Boolean,
        requestedDsdMode: DsdTransportMode = DsdTransportMode.NONE,
    ): Pair<BitPerfectTransport, DacId?>? {
        val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
        val (held, policyOk) = synchronized(this) {
            val h = parkedStream ?: return null
            parkedStream = null
            h.expiry.cancel(false)
            h to isParkedPolicyCurrent(h)
        }
        val retuned = runCatching {
            check(policyOk) { "USB settings changed" }
            check(device != null && device.deviceId == held.transport.usbDeviceId) { "Another DAC" }
            val id = usbDacId(device)
            val memory = dacMemory(context)
            held.transport.retune(
                rate = format.sampleRate,
                channels = format.channels,
                sourceBits = format.sourceBits,
                convert = convert,
                dsdBitRate = format.dsdBitRate,
                requestedDsdMode = requestedDsdMode,
                savedLevel = { kind -> memory.volume(id, kind) },
            )
        }.getOrElse { error ->
            Log.w(TAG, "Could not retune; claiming the DAC again", error)
            com.music.bitchord.data.AppDiagnostics.recordUsb(
                "USB retune failed: ${OutputDiagnostics.sanitize(error.message.orEmpty(), 120)}",
            )
            synchronized(this) {
                if (volumeTarget?.transport === held.transport) volumeTarget = null
                leadHeard = null
                letGoOfUsb()
                publishIdle()
            }
            closeDetachedParked(held)
            val canTryUac3Fallback = requestedDsdMode == DsdTransportMode.NONE &&
                held.transport.capabilities.uacVersion == dev.usbdac.UacVersion.V3 &&
                device != null &&
                !UsbdacSessionHost.isUac3LegacyRejected(device.deviceId, format.sampleRate, format.channels, format.sourceBits)
            if (!canTryUac3Fallback &&
                OutputDiagnostics.splitNative(error.message).first == UsbdacDirectTransport.RATE_NOT_OFFERED
            ) {
                // The DAC said it lacks the rate: no retry, the ladder moves on once Android has it back.
                throw BitPerfectTransportException(
                    "format", error, FailureKind.FORMAT_REJECTED, awaitsHandback = device != null,
                )
            }
            // The fresh claim is the retry: it waits a short settle, not Android taking the DAC back.
            if (device != null) {
                reopen.directRetryAtMs = android.os.SystemClock.elapsedRealtime() + UsbHandback.FAILED_CLAIM_SETTLE_MS
            }
            throw BitPerfectTransportException(
                UsbdacDirectTransport.RETUNE_FAILED, error, awaitsHandback = true, retrySame = true,
            )
        }
        device?.let { dev ->
            val devKey = deviceKey(dev)
            val compat = resolveUsbOptions(context, dev).compatibilityMode
            context.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("usb_hw_vol_$devKey", retuned.volume != null)
                .putString(
                    "$USB_DSD_CAP_PREFIX$devKey",
                    PersistedDsdCapabilities.from(retuned.capabilities, compat).encode(),
                )
                .apply()
        }
        com.music.bitchord.data.AppDiagnostics.updateUsbOpen("path=retune usb=${retuned.usbIds} ${retuned.setupLabel}")
        return retuned to device?.let(::usbDacId)
    }

    private var driverDac: String? = null

    /** Applies the USB driver saved for a newly connected DAC, or the default without one. */
    private fun applySavedDriver(context: Context, audio: AudioManager?) {
        val id = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)?.let(::usbDacId)
        if (id == null && audio != null && MixerTransport.usbDevice(audio) != null) {
            // Android still lists the USB DAC (e.g. brief USB reset or re-enumeration):
            // do not treat a transient UsbManager absence as an unplug and revert the mode.
            return
        }
        val name = id?.read?.first()
        if (name == driverDac) return
        driverDac = name
        val memory = dacMemory(context)
        val current = AppSettings.usbBitPerfectDriver.value
        val saved = id?.let(memory::driver)
        if (saved != null && memory.defaultDriver == null) memory.defaultDriver = current
        val wanted = saved ?: memory.defaultDriver ?: return
        if (wanted != current) AppSettings.setUsbBitPerfectDriver(wanted)
    }

    /** The listener chose a USB driver: it belongs to the connected DAC, or is the default. */
    @Synchronized
    fun chooseUsbDriver(context: Context, driver: BitPerfectMode) {
        val memory = dacMemory(context)
        val id = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)?.let(::usbDacId)
        if (id == null) {
            memory.defaultDriver = driver
        } else {
            if (memory.defaultDriver == null) memory.defaultDriver = AppSettings.usbBitPerfectDriver.value
            memory.saveDriver(id, driver)
        }
        AppSettings.setUsbBitPerfectDriver(driver)
    }

    /** Forgets every DAC. A connected one goes to the starting level at once. */
    fun resetSavedDacSettings(context: Context) {
        var clearedParked: Parked? = null
        synchronized(this) {
            clearedParked = detachParkedLocked()
            val memory = dacMemory(context)
            val defaultDriver = memory.defaultDriver
            memory.clear()
            defaultDriver?.let(AppSettings::setUsbBitPerfectDriver)
            val prefs = context.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE)
            val staleKeys = prefs.all.keys.filter {
                it.startsWith(LEGACY_VOLUME_PREFIX) || it.startsWith(USB_DSD_CAP_PREFIX)
            }
            prefs.edit().apply { staleKeys.forEach(::remove) }.apply()
            routeMemory.clear()
            routeExhausted = false
            leadHeard = null
            lastPlannedChannels = null
            lastDirectPlanSkips = emptyList()
            lastDetachNotifiedDeviceId = null
            autoReclaimedHoldDeviceId = null
            forgetMediaVolume()
            UsbdacSessionHost.clearCapabilities()
            AppSettings.setUsbDsdMode(UsbDsdMode.AUTO)
            AppSettings.setUsbCompatibilityMode(UsbCompatibilityMode.STANDARD)
            AppSettings.setUsbStrictClockVerification(false)
            AppSettings.setUsbBufferProfile(UsbBufferProfile.BALANCED)
            AppSettings.setBuiltInDacMode(BuiltInDacMode.AUTO)
            AudioRouting.clearBuiltInOutputSelection()
            invalidateWiredCapabilities(context)
            rawDsdSuppressedUntilMs = 0L
            refreshUsbOptions(context)
            recomputeReady()
        }
        closeParkedAsync(clearedParked)
        // Outside the lock: DacVolume calls back into this object while holding its own.
        val open = volumeTarget
        val resetLevel = if (open?.kind == VolumeKind.ANDROID_MEDIA) DacMemory.MEDIA_DEFAULT else DacMemory.START_CAP
        if (DacVolume.level.value != null) DacVolume.set(resetLevel)
        // The starting level is not the listener's choice. Queued behind the
        // hardware request above, which saves once the DAC confirms it.
        open?.let { target ->
            volumeExecutor.execute { dacMemory(context).forgetVolume(target.dac, target.kind) }
        }
        refreshReady(context)
        UsbDirectDevices.onChanged?.invoke()
    }

    fun setSoftwareVolume(level: Float) {
        val (transport, dac, kind) = volumeTarget ?: run {
            // An output with no name to save under still follows the control.
            sinkVolume?.takeIf { it.transport === active }?.let { sinkVolume = it.withLevel(level) }
            return
        }
        if (active !== transport && parked !== transport) return
        if (transport is UsbdacDirectTransport) {
            if (!transport.softwareVolume) return
            transport.softwareLevel = level
        } else {
            sinkVolume = sinkVolume?.takeIf { it.transport === transport }?.withLevel(level)
                ?: SinkVolume.of(transport, level, dbSteps = null)
        }
        appContextForApprovals?.let { context ->
            val memory = dacMemory(context)
            if (kind == VolumeKind.ANDROID_MEDIA) {
                memory.saveMediaVolume(dac, level)
            } else {
                memory.saveVolume(dac, kind, level)
            }
        }
    }

    private fun publishVolume(snapshot: HardwareVolumeSnapshot?) {
        _hardwareVolume.value = snapshot
        _volumeEvents.value += 1
        DacVolume.onSnapshot(snapshot)
    }

    @Synchronized
    fun release(requester: Any) {
        if (openingRequester === requester) {
            openCancelledByRelease = true
        }
        if (owner !== requester) return
        if (active is UsbdacDirectTransport) letGoOfUsb()
        val leftMixer = active?.driver == BitPerfectDriver.ANDROID_MIXER
        leasedStatus = null
        owner = null
        active = null
        volumeTarget = null
        sinkVolume = null
        activeUsbPolicy = null
        if (leftMixer) {
            volumeState.leave(VolumeKind.ANDROID_MEDIA)
            // Media volume counts again: it is due before the next audio.
            forgetMediaVolume()
            appContextForApprovals?.let { armMediaVolume(it, androidDrives = true) }
        }
        publishVolume(null)
        DacVolume.onSoftwareLevel(null)
    }

    /**
     * Sets the DAC's own volume while direct USB output is open. Requests
     * arrive as fast as a slider moves; only the latest pending one is sent.
     */
    fun setHardwareVolume(db: Double) {
        val targetTransport = (active as? UsbdacDirectTransport) ?: parked ?: return
        if (pendingVolume.getAndSet(PendingVolume(targetTransport, db)) != null) return
        volumeExecutor.execute {
            val pending = pendingVolume.getAndSet(null) ?: return@execute
            // A retune hands the same DAC to a new transport; the change follows it.
            val transport = ((active as? UsbdacDirectTransport) ?: parked)
                ?.takeIf { it.usbDeviceId == pending.transport.usbDeviceId } ?: return@execute
            runCatching { transport.setVolume(pending.db) }
                .onSuccess { snapshot ->
                    val level = DacVolume.fractionOf(
                        snapshot.copy(currentDb = pending.db.coerceAtMost(snapshot.maxDb)),
                    )
                    volumeTarget?.takeIf { it.transport === transport }?.let { target ->
                        appContextForApprovals?.let { dacMemory(it).saveVolume(target.dac, target.kind, level) }
                    }
                    synchronized(this) {
                        if (active !== transport && parked !== transport) return@onSuccess
                        synchronized(DacVolume) {
                            if (pendingVolume.get() == null && pendingMute.get() == null) {
                                publishVolume(snapshot)
                            } else {
                                _hardwareVolume.value = snapshot
                            }
                        }
                    }
                }
                .onFailure { Log.w(TAG, "USB volume change failed", it) }
        }
    }

    /** Mutes or unmutes the active Direct USB DAC's hardware Feature Unit when supported. */
    fun setHardwareMute(muted: Boolean) {
        val targetTransport = (active as? UsbdacDirectTransport) ?: parked ?: return
        if (pendingMute.getAndSet(PendingMute(targetTransport, muted)) != null) return
        volumeExecutor.execute {
            val pending = pendingMute.getAndSet(null) ?: return@execute
            val transport = ((active as? UsbdacDirectTransport) ?: parked)
                ?.takeIf { it.usbDeviceId == pending.transport.usbDeviceId } ?: return@execute
            val snapshot = runCatching { transport.setMute(pending.muted) }
                .onFailure { Log.w(TAG, "USB mute change failed", it) }
                .getOrNull()
                ?: transport.volume
            synchronized(this) {
                if (active !== transport && parked !== transport) return@execute
                synchronized(DacVolume) {
                    if (pendingMute.get() == null && pendingVolume.get() == null) {
                        publishVolume(snapshot)
                    } else {
                        _hardwareVolume.value = snapshot
                    }
                }
            }
        }
    }

    /** Explains why a stream that is starting on normal output is not on the exclusive one. */
    @Synchronized
    private fun reportNormalOutput(context: Context, format: StreamFormat) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        if (effectiveConfiguredMode() == BitPerfectMode.OFF || owner != null || _status.value.active) return
        val inputs = routingInputs(context, audio, format)
        val plan = plan(context, inputs)
        if (plan.mode == BitPerfectMode.OFF) return
        if (plan.skipped.isNotEmpty()) Log.i(TAG, "Normal output for $format: ${plan.skipped}")
        if (plan.mode == BitPerfectMode.USB_ANDROID && Build.VERSION.SDK_INT >= 34) {
            val device = MixerTransport.usbDevice(audio) ?: return
            val profiles = MixerTransport.bitPerfectProfiles(audio, device)
            val mixerMatches = inputs.device.androidUsb?.let {
                if (inputs.settings.convert) it.mixerConverted else it.mixerExact
            } == true
            val reason = when {
                profiles == null -> ANDROID_MIXER_REJECTED
                profiles.isEmpty() -> NO_ANDROID_MIXER_PROFILE
                !mixerMatches -> ANDROID_MIXER_FORMAT_MISMATCH
                else -> null
            }
            if (reason != null) {
                Log.i(TAG, "Android USB fallback ($reason) for $format on ${device.productName}; profiles=$profiles")
                publish(Status(fallbackReason = reason))
            }
        }
    }

    private var statusOwner: Any? = null
    private var audiblePlayerToken: Any? = null
    private var leasedStatus: LeasedStatus? = null

    private data class LeasedStatus(val requester: Any, val player: Any?, val status: Status)

    @Synchronized
    fun setAudiblePlayer(token: Any?) {
        if (audiblePlayerToken === token) return
        audiblePlayerToken = token
        val current = leasedStatus?.takeIf {
            it.player === token && it.requester === owner && it.status.generation == active?.generation
        }
        statusOwner = current?.requester
        publish(current?.status ?: Status())
    }

    @Synchronized
    private fun publishScoped(status: Status, requester: Any, playerToken: Any?) {
        if (owner != null && owner !== requester) return
        if (status.generation != null && active?.generation != status.generation) return
        if (owner === requester) leasedStatus = LeasedStatus(requester, playerToken, status)
        if (playerToken !== audiblePlayerToken) return
        statusOwner = requester
        publish(status)
    }

    @Synchronized
    private fun clearScoped(requester: Any, playerToken: Any?) {
        if (playerToken !== audiblePlayerToken || statusOwner !== requester) return
        publishIdle()
    }

    @Synchronized
    private fun reportForPlayer(context: Context, format: StreamFormat, playerToken: Any?) {
        if (playerToken === audiblePlayerToken) reportNormalOutput(context, format)
    }

    private fun publish(status: Status) {
        _status.value = status
        recomputeReady()
    }

    /** Clears an active status, leaving a fallback reason in place for the settings row. */
    private fun publishIdle() {
        val current = _status.value
        if ((current.active || current.openingUsb) && current.fallbackReason == null) _status.value = Status()
        recomputeReady()
    }

}
