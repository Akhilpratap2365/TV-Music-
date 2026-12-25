package com.music.bitchord.playback.audio.bitperfect.route

import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.playback.audio.AudioPathPlanner
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver
import com.music.bitchord.playback.audio.bitperfect.UsbVolumeMode

/**
 * One output worth trying. [sampleRate] and [bits] are the wire format for
 * Direct PCM; the other drivers negotiate their own from the stream's.
 */
internal data class RouteCandidate(
    val driver: BitPerfectDriver,
    val attachment: String,
    val sampleRate: Int,
    val channels: Int,
    val bits: Int,
    val convert: Boolean,
)

internal enum class SkipReason { PERMISSION_NEEDED, VOLUME_APPROVAL_NEEDED, UNSUPPORTED, STALLED, FAILED }

/** Why a preferred output is not the one playing. [bits] is set when only that depth was skipped. */
internal data class RouteSkip(val driver: BitPerfectDriver, val reason: SkipReason, val bits: Int? = null)

internal sealed interface RouteStep {
    data class Try(val candidate: RouteCandidate) : RouteStep
    data class Skip(val skip: RouteSkip) : RouteStep
}

/** Steps in priority order. Normal output is the implicit last resort after all of them. */
internal data class RoutePlan(
    val mode: BitPerfectMode,
    val steps: List<RouteStep>,
    /** Planned with the passing blocks ignored (the one try per stream); see [RouteMemory.blocked]. */
    val ignoredTransient: Boolean = false,
) {
    val candidates: List<RouteCandidate> = steps.mapNotNull { (it as? RouteStep.Try)?.candidate }
    val skipped: List<RouteSkip> = steps.mapNotNull { (it as? RouteStep.Skip)?.skip }
}

/**
 * The single place that decides which outputs a stream may use, and in what
 * order. See `docs/BITPERFECT-ROUTING.md` for the matrix it implements.
 */
internal object OutputRoutePlanner {

    fun plan(
        inputs: RoutingInputs,
        blocked: (RouteCandidate) -> SkipReason? = { null },
    ): RoutePlan {
        val (settings, device, format) = inputs
        val mode = AudioPathPlanner.resolveEffectiveBitPerfectMode(
            configuredMode = settings.mode,
            wiredHiResDriver = settings.wiredDriver,
            selectedOutputKind = device.selectedOutputKind,
            newestOutputKind = device.newestKind,
            hasUsbDirectDevice = device.usbDirect != null,
            hasAndroidUsbDevice = device.androidUsb != null && device.sdkInt >= ANDROID_MIXER_SDK,
            hasWiredHiResDevice = device.wired != null,
            hasBluetoothOutput = device.hasBluetooth,
            sdkInt = device.sdkInt,
            isCarProjection = device.isCarProjection,
            remoteSpeakerActive = device.remoteSpeakerActive,
        )
        val steps = Steps(blocked)
        if (format.channels in 1..2 && format.sampleRate > 0 && format.sourceBits > 0) {
            if (format.dsdBitRate != null) {
                // Raw DSD can only run on Direct USB exact mode — never on Android mixer,
                // Direct PCM, AAudio Exclusive, or converted PCM fallback.
                if (mode == BitPerfectMode.USB_DIRECT) {
                    device.usbDirect?.let { steps.usbDirect(it, format) }
                }
            } else {
                // Every output that keeps the track's rate and depth, then, only if
                // allowed, the ones that have to convert it.
                when (mode) {
                    BitPerfectMode.OFF -> Unit
                    BitPerfectMode.USB_DIRECT -> {
                        device.usbDirect?.let { steps.usbDirect(it, format) }
                        device.androidUsb?.let { steps.androidUsb(it, device.sdkInt, format) }
                        // A fallback from the user's chosen driver never converts.
                        if (settings.convert) device.usbDirect?.let { steps.usbDirectConverted(it, format) }
                    }
                    BitPerfectMode.USB_ANDROID -> device.androidUsb?.let {
                        steps.androidUsb(it, device.sdkInt, format)
                        if (settings.convert) steps.mixerConverted(it, device.sdkInt, format)
                    }
                    BitPerfectMode.DAP_EXCLUSIVE -> device.wired?.let {
                        val skipAaudio = settings.wiredDriver == com.music.bitchord.data.settings.WiredHiResDriver.DIRECT_PCM
                        steps.wired(it, device.sdkInt, format, skipAaudio = skipAaudio)
                        if (settings.convert) steps.wiredConverted(it, device.sdkInt, format, skipAaudio = skipAaudio)
                    }
                }
            }
        }
        return RoutePlan(mode, steps.list)
    }

    /**
     * Whether [plan] shows that nothing exclusive is left for this device. Only
     * a stereo stream says anything about that; any other keeps [previous].
     */
    fun exhausted(plan: RoutePlan, channels: Int, previous: Boolean): Boolean =
        if (channels != 2) previous else plan.mode != BitPerfectMode.OFF && plan.candidates.isEmpty()

    fun volumeMode(
        hardwareAvailable: Boolean,
        softwareEnabled: Boolean,
        fixedApproved: Boolean,
    ): UsbVolumeMode? = when {
        hardwareAvailable -> UsbVolumeMode.HARDWARE
        softwareEnabled -> UsbVolumeMode.SOFTWARE
        fixedApproved -> UsbVolumeMode.FIXED
        else -> null
    }

    /**
     * Every supported depth that holds the source, narrowest first, then (only
     * with [convert]) the narrower ones, widest first. [preferred] reorders.
     */
    fun directDepthLadder(
        sourceBits: Int,
        supported: Set<Int>,
        convert: Boolean,
        preferred: List<Int>? = null,
        native: Set<Int> = emptySet(),
    ): List<Int> {
        val sorted = supported.filter { it >= sourceBits }.sorted()
        // The output's own containers first, so a 32-bit-only DAC is never fed 24-bit packed.
        val lossless = if (preferred == null && native.isNotEmpty()) {
            sorted.filter { it in native } + sorted.filterNot { it in native }
        } else {
            sorted
        }
        val narrower = if (convert) supported.filter { it < sourceBits }.sortedDescending() else emptyList()
        val ladder = lossless + narrower
        if (preferred == null) return ladder
        return ladder.sortedBy { bits -> preferred.indexOf(bits).takeIf { it >= 0 } ?: preferred.size }
    }

    private class Steps(private val blocked: (RouteCandidate) -> SkipReason?) {
        val list = mutableListOf<RouteStep>()

        fun skip(driver: BitPerfectDriver, reason: SkipReason, bits: Int? = null) {
            list += RouteStep.Skip(RouteSkip(driver, reason, bits))
        }

        fun offer(candidate: RouteCandidate) {
            val reason = blocked(candidate)
            if (reason == null) {
                list += RouteStep.Try(candidate)
            } else {
                skip(candidate.driver, reason, candidate.bits.takeIf { candidate.driver == BitPerfectDriver.DIRECT_PCM })
            }
        }

        fun usbDirect(usb: UsbDirectSnapshot, format: StreamFormat) {
            val driver = BitPerfectDriver.USB_DIRECT
            when {
                !usb.permitted -> skip(driver, SkipReason.PERMISSION_NEEDED)
                !usb.formatSupported -> skip(driver, SkipReason.UNSUPPORTED)
                usb.volumeMode == null -> skip(driver, SkipReason.VOLUME_APPROVAL_NEEDED)
                else -> offer(candidate(driver, usb.attachment, format, convert = false))
            }
        }

        /**
         * Only for a DAC without the exact format, or when exact support is uncertain
         * (e.g. untried UAC3 legacy fallback or dynamic rate tables) so a rejected exact
         * open still falls back cleanly to Direct USB conversion instead of AudioTrack.
         */
        fun usbDirectConverted(usb: UsbDirectSnapshot, format: StreamFormat) {
            val driver = BitPerfectDriver.USB_DIRECT
            if (!usb.permitted || (usb.formatSupported && !usb.exactUncertain) || !usb.convertedSupported) return
            if (usb.convertedVolumeMode == null) {
                skip(driver, SkipReason.VOLUME_APPROVAL_NEEDED)
            } else {
                offer(candidate(driver, usb.attachment, format, convert = true))
            }
        }

        fun androidUsb(usb: AndroidUsbSnapshot, sdkInt: Int, format: StreamFormat) {
            if (sdkInt >= ANDROID_MIXER_SDK) {
                val driver = BitPerfectDriver.ANDROID_MIXER
                if (usb.mixerExact) {
                    offer(candidate(driver, usb.attachment, format, convert = false))
                } else {
                    skip(driver, SkipReason.UNSUPPORTED)
                }
            }
            if (sdkInt >= DIRECT_PCM_SDK) {
                directPcm(usb.attachment, usb.directDepths, usb.profile, format, usb.nativeDepths)
            }
        }

        fun mixerConverted(usb: AndroidUsbSnapshot, sdkInt: Int, format: StreamFormat) {
            if (sdkInt >= ANDROID_MIXER_SDK && !usb.mixerExact && usb.mixerConverted) {
                offer(candidate(BitPerfectDriver.ANDROID_MIXER, usb.attachment, format, convert = true))
            }
        }

        fun wired(wired: WiredSnapshot, sdkInt: Int, format: StreamFormat, skipAaudio: Boolean = false) {
            val preferDirect = !skipAaudio && wired.profile.preferDirectPcm && sdkInt >= DIRECT_PCM_SDK
            if (preferDirect) {
                directPcm(wired.attachment, wired.directDepths, wired.profile, format)
            }
            if (!skipAaudio && sdkInt >= AAUDIO_SDK) {
                val driver = BitPerfectDriver.AAUDIO_EXCLUSIVE
                if (wired.aaudioExclusive == false) {
                    skip(driver, SkipReason.UNSUPPORTED)
                } else {
                    offer(candidate(driver, wired.attachment, format, convert = false))
                }
            }
            if (!preferDirect && sdkInt >= DIRECT_PCM_SDK) {
                directPcm(wired.attachment, wired.directDepths, wired.profile, format)
            }
        }

        fun wiredConverted(wired: WiredSnapshot, sdkInt: Int, format: StreamFormat, skipAaudio: Boolean = false) {
            // A runtime stall on an exact wired format (e.g. Direct PCM timeout) must not
            // cascade into upsampling or bit-depth reduction; only genuine format rejection
            // falls through to converted wired candidates.
            val exactWiredStalled = list.any { step ->
                step is RouteStep.Skip &&
                    step.skip.reason == SkipReason.STALLED &&
                    (step.skip.driver == BitPerfectDriver.DIRECT_PCM ||
                        step.skip.driver == BitPerfectDriver.AAUDIO_EXCLUSIVE)
            }
            if (exactWiredStalled) return
            val preferDirect = !skipAaudio && wired.profile.preferDirectPcm && sdkInt >= DIRECT_PCM_SDK
            fun offerDirectConverted() {
                if (sdkInt < DIRECT_PCM_SDK) return
                for ((rate, supported) in wired.directDepths) {
                    directDepthLadder(format.sourceBits, supported, convert = true, wired.profile.depthOrder)
                        .filterNot { rate == format.sampleRate && it >= format.sourceBits }
                        .forEach { offer(directCandidate(wired.attachment, rate, it, format, convert = true)) }
                }
            }
            if (preferDirect) offerDirectConverted()
            if (!skipAaudio && sdkInt >= AAUDIO_SDK && wired.aaudioExclusive != false) {
                offer(candidate(BitPerfectDriver.AAUDIO_EXCLUSIVE, wired.attachment, format, convert = true))
            }
            if (!preferDirect) offerDirectConverted()
        }

        /** Direct PCM at the track's own rate, in a depth that holds it. */
        private fun directPcm(
            attachment: String,
            depthsByRate: Map<Int, Set<Int>>,
            profile: DeviceProfile,
            format: StreamFormat,
            native: Set<Int> = emptySet(),
        ) {
            val ladder = directDepthLadder(
                format.sourceBits, depthsByRate[format.sampleRate].orEmpty(), convert = false, profile.depthOrder,
                native,
            )
            if (ladder.isEmpty()) skip(BitPerfectDriver.DIRECT_PCM, SkipReason.UNSUPPORTED)
            ladder.forEach {
                offer(directCandidate(attachment, format.sampleRate, it, format, convert = false))
            }
        }

        private fun directCandidate(
            attachment: String,
            rate: Int,
            bits: Int,
            format: StreamFormat,
            convert: Boolean,
        ) = RouteCandidate(BitPerfectDriver.DIRECT_PCM, attachment, rate, format.channels, bits, convert)

        private fun candidate(driver: BitPerfectDriver, attachment: String, format: StreamFormat, convert: Boolean) =
            RouteCandidate(driver, attachment, format.sampleRate, format.channels, format.sourceBits, convert)
    }

    private const val AAUDIO_SDK = 27
    private const val DIRECT_PCM_SDK = 29
    private const val ANDROID_MIXER_SDK = 34
}
