/*
 * Fidelity scoring adapted from Auris by OreoMuncher45 (auris-2.3).
 * Copyright (C) 2026 BitChord Project and Auris contributors.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.music.bitchord.playback.audio

import com.music.bitchord.playback.AudioRouting
import com.music.bitchord.playback.audio.bitperfect.DsdTransportMode
import com.music.bitchord.playback.audio.bitperfect.TransportVerification
import com.music.bitchord.playback.audio.bitperfect.UsbVolumeMode
import com.music.bitchord.playback.audio.bitperfect.VerificationTier
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacTelemetry

/**
 * Diagnostic estimate of modifications between decoded audio and the DAC.
 *
 * Codec, source compression bitrate and original recording quality never
 * affect this score. Standard Android-managed outputs stay positive and honest at
 * Original Quality, while mint Bit-Perfect is awarded to dedicated mixer-bypassing
 * transports (verified Direct USB, Android 14+ USB, AAudio Exclusive, and Direct PCM)
 * matching source sample rate and lossless bit depth with DSP bypassed.
 */
object AudioFidelity {

    /** Everything the score is allowed to look at. No inferred values. */
    data class Inputs(
        val routeKind: AudioRouting.Kind,
        /** A dedicated exclusive transport (Direct USB, Android USB mixer, Direct PCM or AAudio) owns playback. */
        val verifiedTransportActive: Boolean = false,
        /** Transport's own verdict, not a possibly stale normal AudioTrack snapshot. */
        val verifiedTransportExact: Boolean = false,
        val transportDescription: String? = null,
        val dacLimited: Boolean = false,
        val sourceBits: Int? = null,
        val outputBits: Int? = null,
        val directPlaybackActual: Boolean = false,

        /** Whether the output encoding carries the decoder's samples intact. */
        val outputExact: Boolean = false,
        /** Whether the sink has actually reported a result for the current PCM conversion. */
        val outputExactKnown: Boolean = true,
        /** False when the stream is a compressed bitstream the DSP never sees. */
        val dspAvailable: Boolean = true,
        /** True when the listener deliberately took every DSP stage out. */
        val dspBypassed: Boolean = false,
        val loudnessActive: Boolean = false,
        val equalizerActive: Boolean = false,
        val spatialActive: Boolean = false,
        val vocalCutActive: Boolean = false,
        val jamesDspActive: Boolean = false,
        val simAtmosActive: Boolean = false,
        /** True when the source track is DSD (decimated to PCM unless raw DSD/DoP transport is active). */
        val dsd: Boolean = false,
        /** True when a DoP-capable USB DAC is in Auto DSD mode and fell back to PCM decimation. */
        val usbDsdDopHint: Boolean = false,
        val sourceRateHz: Int? = null,
        val outputRateHz: Int? = null,
        val usbOpening: Boolean = false,
        val selectedVolumeMode: UsbVolumeMode? = null,
        val appliedGain: Float = 1f,
        /** Runtime hardware/platform verification snapshot reported by the active transport. */
        val verification: TransportVerification? = null,
        /** Elapsed playback time on the active stream for silent-intro grace handling. */
        val streamElapsedMs: Long = 0L,
    )

    data class Deduction(val label: String, val points: Int)

    data class Assessment(
        val score: Int,
        val grade: String,
        /** Names of the DSP stages genuinely running, in chain order. */
        val activeEffects: List<String>,
        /** False for a bitstream the DSP chain never sees. */
        val effectsAvailable: Boolean,
        /** True when effects are out of the path by request, not by being off. */
        val effectsBypassed: Boolean,
        val deductions: List<Deduction>,
        /** True when a dedicated mixer-bypassing transport passes bit-exact format and zero-processing checks. */
        val bitPerfectVerified: Boolean,
        val verification: Verification,
        val verificationDetail: String,
        /** Compact user-facing pill badge (<= 16 chars). */
        val outputLabel: String,
    )

    enum class Verification { VERIFIED, UNVERIFIED, MODIFIED }

    private const val BLUETOOTH_CODEC_POINTS = 12
    private const val NARROW_ENCODING_POINTS = 12
    private const val RESAMPLE_POINTS = 8
    private const val LOST_FRAMES_POINTS = 8
    private const val DSD_CONVERSION_POINTS = 6
    private const val SOFTWARE_VOLUME_POINTS = 4

    const val GRADE_BIT_PERFECT = "Bit-Perfect"
    const val GRADE_DIRECT = "Direct Output"
    const val GRADE_ORIGINAL = "Original Quality"
    const val GRADE_CHECKING = "Checking Output"

    const val LABEL_DIRECT_USB = "Direct USB"
    const val LABEL_NATIVE_DSD = "Native DSD"
    const val LABEL_USB_DOP = "USB DoP"
    const val LABEL_ANDROID_USB = "Android 14+ USB"
    const val LABEL_AAUDIO_EXCLUSIVE = "AAudio Exclusive"
    const val LABEL_DIRECT_PCM = "Direct PCM"
    const val LABEL_USB_AUDIO = "USB Audio"
    const val LABEL_WIRED_HIRES = "Wired Hi-Res"
    const val LABEL_HDMI_HIRES = "HDMI Hi-Res"
    const val LABEL_BLUETOOTH = "Bluetooth"
    const val LABEL_CONVERTED = "Converted"
    const val LABEL_STANDARD = "Standard Output"

    private const val HANDLED_BY_ANDROID_DETAIL = "Handled by Android"

    private const val LOUDNESS_POINTS = 4
    private const val EQUALIZER_POINTS = 8
    private const val SPATIAL_POINTS = 8
    private const val VOCAL_CUT_POINTS = 8
    private const val JAMES_DSP_POINTS = 8

    fun assess(inputs: Inputs): Assessment {
        if (inputs.usbOpening) {
            return Assessment(
                score = 100,
                grade = GRADE_CHECKING,
                activeEffects = emptyList(),
                effectsAvailable = inputs.dspAvailable,
                effectsBypassed = inputs.dspBypassed,
                deductions = emptyList(),
                bitPerfectVerified = false,
                verification = Verification.UNVERIFIED,
                verificationDetail = "Matching DAC output…",
                outputLabel = LABEL_DIRECT_USB,
            )
        }
        val deductions = mutableListOf<Deduction>()
        val transportVerification = inputs.verification
        val rawDsdMode = transportVerification?.dsdMode
            ?.takeIf { inputs.verifiedTransportActive && it != DsdTransportMode.NONE }
        val rawDsdActive = rawDsdMode != null

        val verifiedPath = inputs.verifiedTransportActive &&
            inputs.verifiedTransportExact && !inputs.dacLimited

        val softwareMuted = (inputs.verifiedTransportActive || inputs.selectedVolumeMode == UsbVolumeMode.SOFTWARE) &&
            inputs.appliedGain <= 0f
        // Applies whenever an active dedicated transport scales samples in software below
        // unity gain (USB software volume OR mediaGuard attenuation on Direct PCM / AAudio).
        val softwareAttenuated = !softwareMuted && (
            ((inputs.verifiedTransportActive || inputs.selectedVolumeMode == UsbVolumeMode.SOFTWARE) &&
                inputs.appliedGain < 1f) ||
                transportVerification?.blockerCode == UsbdacTelemetry.BLOCKER_SOFTWARE_GAIN
            )
        val isUsbSoftwareVolume = inputs.selectedVolumeMode == UsbVolumeMode.SOFTWARE ||
            transportVerification?.blockerCode == UsbdacTelemetry.BLOCKER_SOFTWARE_GAIN
        if (softwareMuted) {
            deductions += Deduction(
                if (isUsbSoftwareVolume) "USB software volume muted" else "Software volume muted",
                100,
            )
        } else if (softwareAttenuated) {
            deductions += Deduction(
                if (isUsbSoftwareVolume) "USB software volume" else "Software volume scaling",
                SOFTWARE_VOLUME_POINTS,
            )
        }

        val lostFrames = transportVerification?.lostFrames ?: 0L
        if (inputs.verifiedTransportActive &&
            (transportVerification?.blockerCode == UsbdacTelemetry.BLOCKER_LOST_FRAMES || lostFrames > 0L)
        ) {
            deductions += Deduction("USB frames lost (${lostFrames.coerceAtLeast(1L)})", LOST_FRAMES_POINTS)
        }

        if (inputs.verifiedTransportActive) {
            val inputBits = inputs.sourceBits?.takeIf { it > 0 }
            val sinkBits = inputs.outputBits?.takeIf { it > 0 }
            val rateChanged = !rawDsdActive &&
                inputs.sourceRateHz?.let { it > 0 } == true &&
                inputs.outputRateHz?.let { it > 0 } == true &&
                inputs.sourceRateHz != inputs.outputRateHz
            val depthReduced = !rawDsdActive && inputBits != null && sinkBits != null && sinkBits < inputBits
            if (!verifiedPath) {
                if (inputs.dacLimited) {
                    // When a DAC only required sample-rate conversion (e.g. 44.1 -> 48 kHz
                    // while preserving 24-bit depth), the resampling deduction below already
                    // accounts for it; avoid double-penalizing as a bit-depth reduction.
                    if (depthReduced || !rateChanged) {
                        deductions += Deduction("DAC required format conversion", NARROW_ENCODING_POINTS)
                    }
                } else {
                    deductions += Deduction("Transport reports altered PCM samples", NARROW_ENCODING_POINTS)
                }
            }
            if (!rawDsdActive && depthReduced && !inputs.dacLimited) {
                deductions += Deduction("DAC output precision is narrower than decoded PCM", NARROW_ENCODING_POINTS)
            }
        } else {
            val inputBits = inputs.sourceBits?.takeIf { it > 0 }
            val sinkBits = inputs.outputBits?.takeIf { it > 0 }
            val decoderOrSinkTruncated = !inputs.dsd &&
                inputBits != null &&
                sinkBits != null &&
                sinkBits < inputBits
            if (inputs.dspAvailable && inputs.outputExactKnown && (!inputs.outputExact || decoderOrSinkTruncated)) {
                deductions += Deduction("Output cannot preserve decoded PCM precision", NARROW_ENCODING_POINTS)
            }
            if (inputs.routeKind == AudioRouting.Kind.BLUETOOTH) {
                deductions += Deduction("Bluetooth re-encodes PCM", BLUETOOTH_CODEC_POINTS)
            }
        }

        // Only decimated DSD->PCM counts as conversion; Native DSD and DoP carry raw DSD intact.
        if (inputs.dsd && !rawDsdActive) {
            val label = if (inputs.usbDsdDopHint) {
                "DSD converted to PCM — switch to DoP in USB & DAC Audio if your DAC supports it"
            } else {
                "DSD converted to PCM"
            }
            deductions += Deduction(label, DSD_CONVERSION_POINTS)
        }
        if (!rawDsdActive) {
            val source = inputs.sourceRateHz?.takeIf { it > 0 }
            val output = inputs.outputRateHz?.takeIf { it > 0 }
            if (source != null && output != null && source != output) {
                deductions += Deduction("Resampled ${rateText(source)} → ${rateText(output)}", RESAMPLE_POINTS)
            }
        }

        // A bypassed chain runs nothing, whatever the switches still say.
        val running = if (!inputs.dspAvailable || inputs.dspBypassed) {
            emptyList()
        } else {
            buildList {
                if (inputs.loudnessActive) {
                    add("Loudness normalization" to LOUDNESS_POINTS)
                }
                if (inputs.equalizerActive) {
                    add("Equalizer" to EQUALIZER_POINTS)
                }
                if (inputs.spatialActive) {
                    add("Spatial audio" to SPATIAL_POINTS)
                }
                if (inputs.vocalCutActive) {
                    add("Vocal cut" to VOCAL_CUT_POINTS)
                }
                if (inputs.jamesDspActive) {
                    add("JamesDSP" to JAMES_DSP_POINTS)
                }
                if (inputs.simAtmosActive) {
                    add("Simulated Dolby Atmos" to SPATIAL_POINTS)
                }
            }
        }
        running.forEach { (label, points) -> deductions += Deduction(label, points) }

        val score = (100 - deductions.sumOf { it.points }).coerceIn(0, 100)
        val knownFormat = if (rawDsdActive) {
            (transportVerification?.dsdBitRate ?: inputs.sourceRateHz ?: 0) > 0
        } else {
            inputs.sourceRateHz?.let { it > 0 } == true &&
                inputs.outputRateHz?.let { it > 0 } == true &&
                inputs.sourceBits?.let { it > 0 } == true &&
                inputs.outputBits?.let { it > 0 } == true
        }

        val effectiveTier = transportVerification?.tier ?: if (inputs.verifiedTransportActive) {
            when (inputs.transportDescription) {
                "Android 14+ USB" -> VerificationTier.PLATFORM_REQUESTED
                "AAudio exclusive" -> VerificationTier.EXCLUSIVE_REQUESTED
                "Direct PCM" -> VerificationTier.DIRECT_REQUESTED
                else -> VerificationTier.VERIFIED
            }
        } else {
            null
        }

        val exactFormatMatched = knownFormat && (
            rawDsdActive || (
                inputs.sourceRateHz == inputs.outputRateHz &&
                    (inputs.outputBits ?: 0) >= (inputs.sourceBits ?: 0)
                )
            )
        val dedicatedBitExactTier = effectiveTier == VerificationTier.VERIFIED ||
            effectiveTier == VerificationTier.PLATFORM_REQUESTED ||
            effectiveTier == VerificationTier.EXCLUSIVE_REQUESTED ||
            effectiveTier == VerificationTier.DIRECT_REQUESTED

        val verified = verifiedPath &&
            dedicatedBitExactTier &&
            exactFormatMatched &&
            deductions.isEmpty() &&
            (!inputs.dspAvailable || inputs.dspBypassed || running.isEmpty())

        val verification = when {
            deductions.isNotEmpty() -> Verification.MODIFIED
            verified -> Verification.VERIFIED
            else -> Verification.UNVERIFIED
        }

        val silentIntroChecking = effectiveTier == VerificationTier.DIRECT_UNVERIFIED &&
            deductions.isEmpty() &&
            (
                transportVerification?.blockerCode == UsbdacTelemetry.BLOCKER_NO_STREAM ||
                    (
                        transportVerification?.blockerCode == UsbdacTelemetry.BLOCKER_PAYLOAD_UNVERIFIED &&
                            inputs.streamElapsedMs < UsbdacTelemetry.SILENT_INTRO_GRACE_MS
                        )
                )

        val pcmPreserved = deductions.isEmpty() &&
            (
                verified ||
                    effectiveTier == VerificationTier.PLATFORM_REQUESTED ||
                    effectiveTier == VerificationTier.DIRECT_REQUESTED ||
                    effectiveTier == VerificationTier.EXCLUSIVE_REQUESTED ||
                    (inputs.outputExactKnown && inputs.outputExact)
                ) &&
            (rawDsdActive || inputs.sourceRateHz == null || inputs.outputRateHz == null ||
                inputs.sourceRateHz == inputs.outputRateHz)

        val detail = when (verification) {
            Verification.MODIFIED -> "Audio adjusted in playback path"
            Verification.VERIFIED -> when {
                rawDsdMode == DsdTransportMode.NATIVE_DSD ->
                    "Native ${UsbdacTelemetry.dsdRateShortLabel(transportVerification?.dsdBitRate)} sent to DAC"
                rawDsdMode == DsdTransportMode.DOP ->
                    "DoP ${UsbdacTelemetry.dsdRateShortLabel(transportVerification?.dsdBitRate)} sent to DAC"
                effectiveTier == VerificationTier.PLATFORM_REQUESTED ->
                    "Android bit-perfect · Matched rate & depth"
                effectiveTier == VerificationTier.EXCLUSIVE_REQUESTED ->
                    "Exclusive mixer-free path · Matched rate & depth"
                effectiveTier == VerificationTier.DIRECT_REQUESTED ->
                    "Direct path to DAC · Matched rate & depth"
                else -> "Exact audio sent to DAC"
            }
            Verification.UNVERIFIED -> when {
                silentIntroChecking -> "Matching DAC output…"
                effectiveTier == VerificationTier.DIRECT_UNVERIFIED -> when (transportVerification?.blockerCode) {
                    UsbdacTelemetry.BLOCKER_FEEDBACK_UNLOCKED -> "Direct USB · Syncing clock"
                    UsbdacTelemetry.BLOCKER_CLOCK_UNVERIFIED -> "Direct USB · Rate requested"
                    UsbdacTelemetry.BLOCKER_UNSYNCHRONIZED_ASYNC -> "Direct USB · Host-paced"
                    UsbdacTelemetry.BLOCKER_PAYLOAD_UNVERIFIED -> "Direct USB · Awaiting signal"
                    else -> "Direct USB · Direct path"
                }
                effectiveTier == VerificationTier.PLATFORM_REQUESTED -> "Android bit-perfect requested"
                effectiveTier == VerificationTier.EXCLUSIVE_REQUESTED -> "Exclusive mixer-free path"
                effectiveTier == VerificationTier.DIRECT_REQUESTED -> "Direct path to DAC"
                inputs.verifiedTransportActive && !knownFormat -> "Matching DAC output…"
                pcmPreserved -> HANDLED_BY_ANDROID_DETAIL
                else -> "Matching DAC output…"
            }
        }

        val btOnlyModification = deductions.size == 1 && inputs.routeKind == AudioRouting.Kind.BLUETOOTH
        val usbMinorDeductionOnly = inputs.verifiedTransportActive &&
            !inputs.dacLimited &&
            !softwareMuted &&
            deductions.isNotEmpty() &&
            deductions.all {
                it.label.startsWith("USB frames lost") || it.label == "USB software volume"
            }

        val directUsbPill = when (rawDsdMode) {
            DsdTransportMode.NATIVE_DSD -> LABEL_NATIVE_DSD
            DsdTransportMode.DOP -> LABEL_USB_DOP
            else -> LABEL_DIRECT_USB
        }

        val outputLabel = when {
            btOnlyModification -> LABEL_BLUETOOTH
            inputs.verifiedTransportActive && inputs.dacLimited && deductions.isNotEmpty() -> LABEL_CONVERTED
            usbMinorDeductionOnly && effectiveTier == VerificationTier.PLATFORM_REQUESTED -> LABEL_ANDROID_USB
            usbMinorDeductionOnly && (effectiveTier == VerificationTier.DIRECT_UNVERIFIED || effectiveTier == VerificationTier.VERIFIED) ->
                directUsbPill
            deductions.isNotEmpty() -> "Modified"
            effectiveTier == VerificationTier.PLATFORM_REQUESTED -> LABEL_ANDROID_USB
            effectiveTier == VerificationTier.EXCLUSIVE_REQUESTED -> LABEL_AAUDIO_EXCLUSIVE
            effectiveTier == VerificationTier.DIRECT_REQUESTED -> LABEL_DIRECT_PCM
            verified -> directUsbPill
            effectiveTier == VerificationTier.DIRECT_UNVERIFIED -> directUsbPill
            inputs.routeKind == AudioRouting.Kind.USB ->
                if (inputs.verifiedTransportActive) LABEL_DIRECT_USB else LABEL_USB_AUDIO
            inputs.directPlaybackActual -> LABEL_DIRECT_PCM
            pcmPreserved && inputs.routeKind == AudioRouting.Kind.WIRED -> LABEL_WIRED_HIRES
            pcmPreserved && inputs.routeKind == AudioRouting.Kind.HDMI -> LABEL_HDMI_HIRES
            else -> LABEL_STANDARD
        }

        val grade = when {
            verified -> GRADE_BIT_PERFECT
            silentIntroChecking -> GRADE_CHECKING
            effectiveTier == VerificationTier.DIRECT_UNVERIFIED && deductions.isEmpty() -> GRADE_DIRECT
            pcmPreserved -> GRADE_ORIGINAL
            score == 100 -> GRADE_CHECKING
            else -> gradeOf(score)
        }

        return Assessment(
            score = score,
            grade = grade,
            activeEffects = running.map { it.first },
            effectsAvailable = inputs.dspAvailable,
            effectsBypassed = inputs.dspBypassed,
            deductions = deductions,
            bitPerfectVerified = verified,
            verification = verification,
            verificationDetail = detail,
            outputLabel = outputLabel,
        )
    }

    private fun gradeOf(score: Int): String = when {
        score >= 90 -> "Reference"
        score >= 72 -> "High fidelity"
        score >= 55 -> "Mixed path"
        score >= 35 -> "Processed"
        else -> "Heavily processed"
    }

    private fun rateText(hz: Int): String = when {
        hz % 1000 == 0 -> "${hz / 1000} kHz"
        else -> "%.1f kHz".format(java.util.Locale.ROOT, hz / 1000.0)
    }
}
