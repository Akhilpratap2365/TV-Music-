/*
 * Copyright (C) 2026 ReChord Project
 *
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 */
package com.music.bitchord.playback.audio.bitperfect.usb

import com.music.bitchord.playback.audio.bitperfect.DsdTransportMode
import com.music.bitchord.playback.audio.bitperfect.OutputDiagnostics
import com.music.bitchord.playback.audio.bitperfect.TransportVerification
import com.music.bitchord.playback.audio.bitperfect.VerificationTier
import dev.usbdac.BitPerfectBlocker
import dev.usbdac.BitPerfectState
import dev.usbdac.ClockChoice
import dev.usbdac.ClockResolution
import dev.usbdac.DacStreamStats
import dev.usbdac.Pacing
import dev.usbdac.StreamEncoding
import dev.usbdac.StreamFormat
import dev.usbdac.UacVersion

/**
 * Pure, JVM-testable mapper from `dev.usbdac` live runtime telemetry into
 * ReChord's [TransportVerification] model and compact UI/diagnostic strings.
 */
internal object UsbdacTelemetry {

    const val BLOCKER_NO_STREAM = "NO_STREAM"
    const val BLOCKER_LOST_FRAMES = "LOST_FRAMES"
    const val BLOCKER_FORMAT_CHANGED = "FORMAT_CHANGED"
    const val BLOCKER_CLOCK_UNVERIFIED = "CLOCK_UNVERIFIED"
    const val BLOCKER_SOFTWARE_GAIN = "SOFTWARE_GAIN"
    const val BLOCKER_UNSYNCHRONIZED_ASYNC = "UNSYNCHRONIZED_ASYNC"
    const val BLOCKER_FEEDBACK_UNLOCKED = "FEEDBACK_UNLOCKED"
    const val BLOCKER_PAYLOAD_UNVERIFIED = "PAYLOAD_UNVERIFIED"
    const val BLOCKER_UNKNOWN = "UNKNOWN"

    /** Initial digital-silence grace period where PAYLOAD_UNVERIFIED shows "Checking Output". */
    const val SILENT_INTRO_GRACE_MS = 1_500L

    fun fromStream(
        bitPerfectState: BitPerfectState,
        uacVersion: UacVersion,
        format: StreamFormat,
        stats: DacStreamStats?,
        dsdMode: DsdTransportMode,
    ): TransportVerification {
        val dsdRate = format.dsdBitRate ?: when (dsdMode) {
            DsdTransportMode.DOP -> format.sampleRate * 16
            else -> null
        }
        return buildVerification(
            bitPerfectState = bitPerfectState,
            uacVersion = uacVersion,
            clock = format.clock,
            pacing = format.pacing,
            stats = stats,
            dsdMode = dsdMode,
            dsdBitRate = dsdRate,
        )
    }

    internal fun buildVerification(
        bitPerfectState: BitPerfectState,
        uacVersion: UacVersion,
        clock: ClockChoice?,
        pacing: Pacing,
        stats: DacStreamStats?,
        dsdMode: DsdTransportMode,
        dsdBitRate: Int?,
    ): TransportVerification {
        val blocker = when (bitPerfectState) {
            is BitPerfectState.Verified -> null
            is BitPerfectState.NotVerified -> bitPerfectState.blocker ?: stats?.bitPerfectBlocker
            else -> stats?.bitPerfectBlocker
        }
        val tier = if (bitPerfectState.isVerified) {
            VerificationTier.VERIFIED
        } else {
            VerificationTier.DIRECT_UNVERIFIED
        }
        return TransportVerification(
            tier = tier,
            blockerCode = blocker?.let(::blockerCode),
            uacVersion = uacLabel(uacVersion),
            clockPath = clockLabel(clock, uacVersion),
            pacingMode = pacingLabel(pacing, stats?.feedbackLocked),
            feedbackLocked = stats?.feedbackLocked,
            feedbackRateHz = stats?.feedbackRateHz,
            lostFrames = stats?.lostFrames ?: 0L,
            underruns = stats?.underruns ?: 0L,
            dsdMode = dsdMode,
            dsdBitRate = dsdBitRate,
        )
    }

    fun blockerCode(blocker: BitPerfectBlocker): String = when (blocker) {
        BitPerfectBlocker.NO_STREAM -> BLOCKER_NO_STREAM
        BitPerfectBlocker.LOST_FRAMES -> BLOCKER_LOST_FRAMES
        BitPerfectBlocker.FORMAT_CHANGED -> BLOCKER_FORMAT_CHANGED
        BitPerfectBlocker.CLOCK_UNVERIFIED -> BLOCKER_CLOCK_UNVERIFIED
        BitPerfectBlocker.SOFTWARE_GAIN -> BLOCKER_SOFTWARE_GAIN
        BitPerfectBlocker.UNSYNCHRONIZED_ASYNC -> BLOCKER_UNSYNCHRONIZED_ASYNC
        BitPerfectBlocker.FEEDBACK_UNLOCKED -> BLOCKER_FEEDBACK_UNLOCKED
        BitPerfectBlocker.PAYLOAD_UNVERIFIED -> BLOCKER_PAYLOAD_UNVERIFIED
        BitPerfectBlocker.UNKNOWN -> BLOCKER_UNKNOWN
    }

    fun uacLabel(version: UacVersion): String? = when (version) {
        UacVersion.V1 -> "UAC 1.0"
        UacVersion.V2 -> "UAC 2.0"
        UacVersion.V3 -> "UAC 3.0"
        UacVersion.UNKNOWN -> null
    }

    fun clockLabel(clock: ClockChoice?, uacVersion: UacVersion): String? {
        if (clock == null) {
            return if (uacVersion == UacVersion.V1) "Endpoint clock" else null
        }
        val suffix = when (clock.resolution) {
            ClockResolution.FALLBACK_FIRST_SOURCE -> " (default)"
            else -> ""
        }
        return "Clock #${clock.sourceId}$suffix"
    }

    fun pacingLabel(pacing: Pacing, feedbackLocked: Boolean?): String = when (pacing) {
        is Pacing.ExplicitFeedback -> if (feedbackLocked == true) "Explicit (locked)" else "Explicit (syncing)"
        is Pacing.ImplicitFeedback -> if (feedbackLocked == true) "Implicit (locked)" else "Implicit (syncing)"
        Pacing.Adaptive -> "Adaptive"
        Pacing.Synchronous -> "Synchronous"
        Pacing.Unsynchronized -> "Host-paced"
        Pacing.Unknown -> "USB paced"
    }

    fun clockAndPacingSummary(verification: TransportVerification): String? {
        val parts = listOfNotNull(verification.clockPath, verification.pacingMode)
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    fun dsdRateShortLabel(dsdBitRate: Int?): String = when (dsdBitRate) {
        2_822_400, 3_072_000 -> "DSD64"
        5_644_800, 6_144_000 -> "DSD128"
        11_289_600, 12_288_000 -> "DSD256"
        22_579_200, 24_576_000 -> "DSD512"
        45_158_400, 49_152_000 -> "DSD1024"
        else -> "DSD"
    }

    fun setupSummary(uac: UacVersion, format: StreamFormat): String = setupSummary(
        uac = uac,
        encoding = format.encoding,
        sampleRate = format.sampleRate,
        validBits = format.validBits,
        subslotBytes = format.subslotBytes,
        channels = format.channels,
        altSetting = format.altSetting,
        endpointAddress = format.endpointAddress,
    )

    /** Extends [setupSummary] with sanitized clock topology and pacing descriptions for USB diagnostics. */
    fun openDiagnosticDetail(uac: UacVersion, format: StreamFormat): String = buildString {
        append(setupSummary(uac, format))
        val pacing = OutputDiagnostics.sanitize(format.pacing.description, 80)
        if (pacing.isNotEmpty()) append(" pacing=").append(pacing)
        val clock = format.clock?.description?.let { OutputDiagnostics.sanitize(it, 96) }.orEmpty()
        if (clock.isNotEmpty()) append(" clock=").append(clock)
    }

    /** Fixed-code feedback timing counters appended to stale/underrun/loss diagnostics. */
    fun feedbackDiagnosticsSuffix(pacing: Pacing, stats: DacStreamStats?): String {
        if (stats == null) return ""
        return buildString {
            stats.feedbackAgeMs?.let { append(" ageMs=").append(it) }
            append(" empty=").append(stats.feedbackEmpty)
            append(" rej=").append(stats.feedbackRejected)
            if (pacing is Pacing.ImplicitFeedback) {
                append(" ifbDepth=").append(stats.implicitFifoDepth)
                append(" ifbWaits=").append(stats.implicitWaits)
                append(" ifbInvalid=").append(stats.implicitInvalidPackets)
            }
        }
    }

    internal fun setupSummary(
        uac: UacVersion,
        encoding: StreamEncoding,
        sampleRate: Int,
        validBits: Int,
        subslotBytes: Int,
        channels: Int,
        altSetting: Int,
        endpointAddress: Int,
    ): String {
        val proto = when (uac) {
            UacVersion.V1 -> "uac1"
            UacVersion.V2 -> "uac2"
            UacVersion.V3 -> "uac3"
            UacVersion.UNKNOWN -> "uac?"
        }
        val enc = when (encoding) {
            StreamEncoding.PCM -> "pcm"
            StreamEncoding.PCM_U8 -> "pcm_u8"
            StreamEncoding.PCM_FLOAT32 -> "pcm_f32"
            StreamEncoding.DOP -> "dop"
            StreamEncoding.DSD_NATIVE -> "dsd"
        }
        return "$proto $enc ${sampleRate}Hz $validBits/${subslotBytes * 8}b ${channels}ch alt=$altSetting ep=0x${Integer.toHexString(endpointAddress)}"
    }

    fun hex4(value: Int): String = Integer.toHexString(value and 0xFFFF).padStart(4, '0')
}
