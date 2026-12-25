package com.music.bitchord.playback.output

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.data.NerdStats
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.AudioOutputStatus
import com.music.bitchord.playback.AudioRouting
import com.music.bitchord.playback.audio.AudioPathPlanner
import com.music.bitchord.playback.audio.DirectAudioProbe
import com.music.bitchord.playback.audio.OutputNegotiator
import com.music.bitchord.playback.audio.PcmEncoding
import com.music.bitchord.playback.audio.SourceDescriptor
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.audio.bitperfect.route.DeviceProfiles
import com.music.bitchord.playback.audio.bitperfect.usb.UsbDirectDevices
import com.music.bitchord.playback.audio.bluetooth.BluetoothAudioTracker

/** What a stream's samples were measured to be; any part may be unknown. */
internal data class MeasuredStream(val sampleRateHz: Int?, val channels: Int?, val bitDepth: Int?)

/**
 * Where the audio goes: points the players at the picked or newest output,
 * publishes what that output is, and negotiates the encoding for it.
 */
internal class OutputRouter(
    private val context: Context,
    private val audioManager: AudioManager?,
    private val bluetooth: BluetoothAudioTracker,
    private val players: () -> List<ExoPlayer>,
    private val inputFormat: () -> Format?,
    private val measure: (Format) -> MeasuredStream,
    /** Told the kind of the route each time it is applied. */
    private val onRouteKind: (AudioRouting.Kind) -> Unit,
) {
    /** Set while a failing output is passed over for Android's own choice and normal output. */
    var useSystemOutput: Boolean
        get() = BitPerfectOutput.systemOutputOnly
        set(value) {
            BitPerfectOutput.systemOutputOnly = value
        }

    /** The output the route was last applied to. */
    var appliedDeviceId: Int? = null
        private set

    /**
     * What the pipeline last reported, for when the live [Format] carries no
     * usable rate or channel count of its own. Guessing 48 kHz here is what made
     * a 176.4 kHz stream negotiate itself down, so the real last-known value is
     * worth reaching for before giving up.
     */
    private fun lastReportedSampleRateHz(): Int? {
        val status = AudioOutputStatus.current.value
        return NerdStats.current.value?.sampleRateHz?.takeIf { it > 0 }
            ?: status.actualSampleRateHz?.takeIf { it > 0 }
            ?: status.negotiationResult?.output?.sampleRateHz?.takeIf { it > 0 }
    }

    private fun lastReportedChannelCount(): Int? {
        val status = AudioOutputStatus.current.value
        return NerdStats.current.value?.channels?.takeIf { it > 0 }
            ?: status.negotiationResult?.output?.channelCount?.takeIf { it > 0 }
    }

    /**
     * Applies the picked or newest output through the public Android routing
     * API. This does not bypass the system USB driver: it intentionally lets
     * Android negotiate only formats the connected DAC actually advertises.
     */
    fun apply() {
        val manager = audioManager ?: return
        val carProjection = BitPerfectOutput.isCarProjectionNow(context, manager)
        if (carProjection) {
            players().forEach { it.setPreferredAudioDevice(null) }
            appliedDeviceId = null
            onRouteKind(AudioRouting.Kind.OTHER)
            AudioOutputStatus.publish(
                manager = manager,
                requestedPcmMode = AppSettings.outputPcmMode.value,
                preferred = null,
                floatEnabled = false,
                routeKind = AudioRouting.Kind.OTHER,
                directSupport = DirectAudioProbe.DirectSupport.NONE,
                bluetoothTelemetry = null,
            )
            return
        }
        val chosen = AudioRouting.infoFor(manager, AudioRouting.selectedId.value)
        val preferred = chosen ?: AudioRouting.takeover(manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
        players().forEach { it.setPreferredAudioDevice(preferred.takeUnless { useSystemOutput }) }

        val activeDevice = activeDevice()
        appliedDeviceId = activeDevice?.id
        val routeKind = routeKind(activeDevice)
        onRouteKind(routeKind)

        val format = inputFormat()
        val measured by lazy(LazyThreadSafetyMode.NONE) { format?.let(measure) }
        val sampleRate = format?.sampleRate?.takeIf { it > 0 }
            ?: measured?.sampleRateHz?.takeIf { it > 0 }
            ?: lastReportedSampleRateHz()
        val channels = format?.channelCount?.takeIf { it > 0 }
            ?: measured?.channels?.takeIf { it > 0 }
            ?: lastReportedChannelCount()
            ?: 2
        val directSupport = if (sampleRate != null) {
            DirectAudioProbe.probeDirectSupport(
                audioManager = manager,
                sampleRateHz = sampleRate,
                channelCount = channels,
                activeDevice = activeDevice,
            )
        } else {
            DirectAudioProbe.DirectSupport.NONE
        }
        val btTelemetry = if (routeKind == AudioRouting.Kind.BLUETOOTH) bluetooth.telemetry.value else null

        AudioOutputStatus.publish(
            manager = manager,
            requestedPcmMode = AppSettings.outputPcmMode.value,
            preferred = activeDevice,
            floatEnabled = floatOutput(),
            routeKind = routeKind,
            directSupport = directSupport,
            bluetoothTelemetry = btTelemetry,
        )

        if (format != null) {
            preferredEncoding(format)
        }
    }

    fun preferredEncoding(
        format: Format,
        sourceFormat: Format? = inputFormat(),
        publishTelemetry: Boolean = true,
    ): PcmEncoding? {
        val manager = audioManager ?: return null
        if (BitPerfectOutput.isCarProjectionNow(context, manager)) {
            return PcmEncoding.PCM_16BIT
        }
        val activeDevice = activeDevice()
        val routeKind = routeKind(activeDevice)

        if (routeKind == AudioRouting.Kind.PHONE) {
            return PcmEncoding.PCM_16BIT
        }

        val inputFormat = sourceFormat ?: format
        val measuredFormat = measure(format)
        val measuredInput by lazy(LazyThreadSafetyMode.NONE) {
            if (inputFormat === format) measuredFormat else measure(inputFormat)
        }

        // No rate from the stream and none ever reported means nothing is known
        // yet: negotiating against a guessed rate would publish that guess as
        // fact. Leave the encoding to the sink's own fallback instead.
        val sampleRate = format.sampleRate.takeIf { it > 0 }
            ?: inputFormat.sampleRate.takeIf { it > 0 }
            ?: measuredFormat.sampleRateHz?.takeIf { it > 0 }
            ?: measuredInput.sampleRateHz?.takeIf { it > 0 }
            ?: lastReportedSampleRateHz()
            ?: return null

        val channels = format.channelCount.takeIf { it > 0 }
            ?: inputFormat.channelCount.takeIf { it > 0 }
            ?: measuredFormat.channels?.takeIf { it > 0 }
            ?: measuredInput.channels?.takeIf { it > 0 }
            ?: lastReportedChannelCount()
            ?: 2
        val bitDepth = measuredInput.bitDepth
            ?: measuredFormat.bitDepth
            ?: when (inputFormat.pcmEncoding) {
            C.ENCODING_PCM_32BIT -> 32
            C.ENCODING_PCM_24BIT -> 24
            C.ENCODING_PCM_FLOAT -> 32
            else -> when (format.pcmEncoding) {
                C.ENCODING_PCM_32BIT -> 32
                C.ENCODING_PCM_24BIT -> 24
                C.ENCODING_PCM_FLOAT -> 32
                else -> 16
            }
        }

        val inputMime = inputFormat.sampleMimeType
        val sourceEncoding = if (inputMime != null && inputMime != "audio/raw") {
            inputMime
        } else {
            format.sampleMimeType ?: "audio/raw"
        }

        val source = SourceDescriptor(
            encoding = sourceEncoding,
            sampleRateHz = sampleRate,
            channelCount = channels,
            bitDepth = bitDepth,
        )

        val directSupport = DirectAudioProbe.probeDirectSupport(
            audioManager = manager,
            sampleRateHz = sampleRate,
            channelCount = channels,
            activeDevice = activeDevice,
        )
        val btTelemetry = if (routeKind == AudioRouting.Kind.BLUETOOTH) bluetooth.telemetry.value else null

        val advertisedEncodings = activeDevice?.encodings?.toList() ?: emptyList()
        val advertisedSampleRates = activeDevice?.sampleRates?.toList() ?: emptyList()

        val negotiation = OutputNegotiator.negotiate(
            source = source,
            decoderName = AudioOutputStatus.current.value.decoderName,
            sampleRateHz = sampleRate,
            channelCount = channels,
            routeKind = routeKind,
            deviceName = activeDevice?.productName?.toString()?.ifBlank { null } ?: "System default",
            advertisedEncodings = advertisedEncodings,
            advertisedSampleRates = advertisedSampleRates,
            requestedMode = AppSettings.outputPcmMode.value,
            directSupport = directSupport,
            bluetoothTelemetry = btTelemetry,
            delegateSupportsFloat = floatOutput(),
            // Never, on any route. `DefaultAudioSink.configure` inserts either
            // `ToFloatPcmAudioProcessor` or `ToInt16PcmAudioProcessor` for every
            // linear-PCM input encoding, so there is no packed-24-bit AudioTrack
            // to be had through it however loudly the device advertises one.
            // Claiming otherwise here selected a 24-bit path that Media3 then
            // silently re-converted, costing an extra quantization and leaving
            // this readout naming a bit depth that was never written.
            delegateSupportsPcm24 = false,
            processingEnabled = AppSettings.equalizerEnabled.value ||
                AppSettings.loudnessNormalization.value ||
                AppSettings.replayGainMode.value != com.music.bitchord.data.settings.ReplayGainMode.OFF ||
                AppSettings.spatialAudio.value,
        )

        if (publishTelemetry) AudioOutputStatus.publishNegotiation(negotiation)

        return negotiation.output.encoding
    }

    fun activeDevice(): AudioDeviceInfo? {
        val manager = audioManager ?: return null
        if (BitPerfectOutput.isCarProjectionNow(context, manager)) return null
        val infos = runCatching { manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() ?: return null
        val chosen = AudioRouting.infoFor(manager, AudioRouting.selectedId.value)
        return chosen ?: AudioRouting.takeover(infos) ?: AudioRouting.activeOf(infos, null)
    }

    /** True when an output has been connected since the last look. */
    fun syncArrivals(): Boolean {
        val manager = audioManager ?: return false
        val usbAttached = UsbDirectDevices.manager(context)
            ?.let(UsbDirectDevices::audioDevice) != null
        return AudioRouting.sync(manager, usbHeld = usbAttached)
    }

    fun routeKind(device: AudioDeviceInfo?): AudioRouting.Kind {
        val allInfos = runCatching { audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull().orEmpty()
        return effectiveRouteKind(device, allInfos).first
    }

    /**
     * Resolves the effective route kind and whether a hidden/handing-back USB DAC
     * promoted a fallback `PHONE` readout back to `Kind.USB`. Shared by [apply],
     * [preferredEncoding], and [floatOutput] so normal fallback keeps Float32 when
     * Direct USB owns or just released the DAC, while never overriding an explicit
     * Phone selection or Android Auto car projection.
     */
    private fun effectiveRouteKind(
        device: AudioDeviceInfo?,
        allInfos: Array<out AudioDeviceInfo>,
    ): Pair<AudioRouting.Kind, Boolean> {
        val rawKind = device?.let { AudioRouting.kindOf(it, allInfos) } ?: AudioRouting.Kind.PHONE
        if (rawKind != AudioRouting.Kind.PHONE) return rawKind to false
        val picked = AudioRouting.selectedKind
        val usbAllowed = picked == null || picked == AudioRouting.Kind.USB
        val usbOwnsOrHandingBack = BitPerfectOutput.hasActiveDirectUsb ||
            BitPerfectOutput.directHandbackRecent ||
            BitPerfectOutput.targetsDirectUsb
        if (usbAllowed && usbOwnsOrHandingBack &&
            !BitPerfectOutput.isCarProjectionNow(context, audioManager)
        ) {
            return AudioRouting.Kind.USB to true
        }
        return AudioRouting.Kind.PHONE to false
    }

    fun floatOutput(): Boolean {
        if (BitPerfectOutput.isCarProjectionNow(context, audioManager)) return false
        val activeDevice = activeDevice()
        val allInfos = runCatching { audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull().orEmpty()
        val (routeKind, usbHiddenFallback) = effectiveRouteKind(activeDevice, allInfos)
        val encodings = activeDevice?.encodings ?: intArrayOf()
        val directSupport = audioManager?.let { mgr ->
            DirectAudioProbe.probeDirectSupport(mgr, 48000, 2, activeDevice)
        }
        val isBuiltInPromoted = activeDevice != null &&
            AudioRouting.isBuiltInDapSink(activeDevice.type, allInfos.map { it.type })
        return AudioPathPlanner.shouldEnableFloatOutput(
            requestedMode = AppSettings.outputPcmMode.value,
            routeKind = routeKind,
            advertisedEncodings = encodings,
            directFloatSupported = directSupport?.supportsFloat == true,
            directPcm24Or32Supported = directSupport?.supportsPcm24 == true,
            bluetoothCodecBitDepth = bluetoothCodecBitDepth(routeKind),
            isDedicatedDap = routeKind == AudioRouting.Kind.WIRED &&
                (isBuiltInPromoted || DeviceProfiles.isDedicatedDap()),
            usbHiddenFallback = usbHiddenFallback,
        )
    }

    /** The negotiated A2DP bit depth, only when Android actually reported it. */
    private fun bluetoothCodecBitDepth(routeKind: AudioRouting.Kind): Int? {
        if (routeKind != AudioRouting.Kind.BLUETOOTH) return null
        val telemetry = bluetooth.telemetry.value
        return telemetry.bitDepth.takeIf { telemetry.isConnected && telemetry.isAuthoritative }
    }
}
