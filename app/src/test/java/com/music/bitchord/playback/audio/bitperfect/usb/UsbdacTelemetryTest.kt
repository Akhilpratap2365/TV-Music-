/*
 * Copyright (C) 2026 ReChord Project
 *
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 */
package com.music.bitchord.playback.audio.bitperfect.usb

import com.music.bitchord.playback.audio.bitperfect.DsdTransportMode
import com.music.bitchord.playback.audio.bitperfect.VerificationTier
import dev.usbdac.BitPerfectBlocker
import dev.usbdac.BitPerfectState
import dev.usbdac.ClockChoice
import dev.usbdac.ClockResolution
import dev.usbdac.DacStreamStats
import dev.usbdac.Pacing
import dev.usbdac.StreamEncoding
import dev.usbdac.StreamState
import dev.usbdac.UacVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsbdacTelemetryTest {

    private val defaultClock = ClockChoice(0, 41, emptyList(), ClockResolution.RESOLVED)

    private fun streamStats(
        bitPerfect: Boolean = true,
        blocker: BitPerfectBlocker? = null,
        underruns: Long = 0L,
        lostFrames: Long = 0L,
        feedbackLocked: Boolean = true,
        feedbackRateHz: Double? = 96_000.1,
    ) = DacStreamStats(
        state = StreamState.PLAYING,
        bitPerfect = bitPerfect,
        bitPerfectBlocker = blocker,
        softwareGain = 1f,
        underruns = underruns,
        lostFrames = lostFrames,
        shortPackets = 0L,
        zeroPackets = 0L,
        urbTimeouts = 0L,
        completedTransfers = 100L,
        framesWritten = 96_000L,
        framesCompleted = 96_000L,
        playedFrames = 96_000L,
        latencyFrames = 1024L,
        latencyMs = 10.0,
        queuedFrames = 2048L,
        bufferMs = 20L,
        bufferTargetMs = 20L,
        bufferCapacityMs = 250L,
        transferQueueDepth = 8,
        lastTurnaroundUs = 500L,
        maxTurnaroundUs = 1000L,
        lastSubmitGapUs = 500L,
        maxSubmitGapUs = 1000L,
        effectiveRateHz = 96_000.0,
        feedbackActive = true,
        feedbackReports = 100L,
        feedbackTimeouts = 0L,
        feedbackErrors = 0L,
        feedbackRejected = 0L,
        feedbackAgeMs = 4L,
        feedbackRateHz = feedbackRateHz,
        feedbackStale = false,
        feedbackLocked = feedbackLocked,
    )

    @Test
    fun mapsVerifiedPcmStreamWithClockAndFeedback() {
        val stats = streamStats(bitPerfect = true, feedbackLocked = true, feedbackRateHz = 96_000.1)
        val v = UsbdacTelemetry.buildVerification(
            bitPerfectState = BitPerfectState.Verified,
            uacVersion = UacVersion.V2,
            clock = defaultClock,
            pacing = Pacing.ExplicitFeedback(0x81),
            stats = stats,
            dsdMode = DsdTransportMode.NONE,
            dsdBitRate = null,
        )
        assertEquals(VerificationTier.VERIFIED, v.tier)
        assertNull(v.blockerCode)
        assertEquals("UAC 2.0", v.uacVersion)
        assertEquals("Clock #41", v.clockPath)
        assertEquals("Explicit (locked)", v.pacingMode)
        assertEquals("Clock #41 · Explicit (locked)", UsbdacTelemetry.clockAndPacingSummary(v))
    }

    @Test
    fun mapsNotVerifiedBlockerAndLostFrames() {
        val stats = streamStats(
            bitPerfect = false,
            blocker = BitPerfectBlocker.LOST_FRAMES,
            lostFrames = 7L,
            underruns = 2L,
            feedbackLocked = false,
        )
        val v = UsbdacTelemetry.buildVerification(
            bitPerfectState = BitPerfectState.NotVerified(BitPerfectBlocker.LOST_FRAMES, "lost"),
            uacVersion = UacVersion.V2,
            clock = defaultClock,
            pacing = Pacing.ImplicitFeedback(1, 1, 0x82),
            stats = stats,
            dsdMode = DsdTransportMode.NONE,
            dsdBitRate = null,
        )
        assertEquals(VerificationTier.DIRECT_UNVERIFIED, v.tier)
        assertEquals(UsbdacTelemetry.BLOCKER_LOST_FRAMES, v.blockerCode)
        assertEquals(7L, v.lostFrames)
        assertEquals(2L, v.underruns)
        assertEquals("Implicit (syncing)", v.pacingMode)
    }

    @Test
    fun mapsDopAndNativeDsdRatesAndSetupSummaries() {
        val dop = UsbdacTelemetry.buildVerification(
            bitPerfectState = BitPerfectState.Verified,
            uacVersion = UacVersion.V2,
            clock = defaultClock,
            pacing = Pacing.ExplicitFeedback(0x81),
            stats = null,
            dsdMode = DsdTransportMode.DOP,
            dsdBitRate = 2_822_400,
        )
        assertEquals(DsdTransportMode.DOP, dop.dsdMode)
        assertEquals(2_822_400, dop.dsdBitRate)
        assertEquals("DSD64", UsbdacTelemetry.dsdRateShortLabel(dop.dsdBitRate))
        assertEquals("DSD128", UsbdacTelemetry.dsdRateShortLabel(5_644_800))
        assertEquals("DSD256", UsbdacTelemetry.dsdRateShortLabel(11_289_600))
        assertEquals("DSD512", UsbdacTelemetry.dsdRateShortLabel(22_579_200))
        assertEquals(
            "uac2 dop 176400Hz 24/32b 2ch alt=1 ep=0x1",
            UsbdacTelemetry.setupSummary(
                uac = UacVersion.V2,
                encoding = StreamEncoding.DOP,
                sampleRate = 176_400,
                validBits = 24,
                subslotBytes = 4,
                channels = 2,
                altSetting = 1,
                endpointAddress = 0x01,
            ),
        )
    }

    @Test
    fun mapsAllBlockersAndUac1EndpointClock() {
        assertEquals(
            "Endpoint clock",
            UsbdacTelemetry.clockLabel(clock = null, uacVersion = UacVersion.V1),
        )
        assertEquals("Host-paced", UsbdacTelemetry.pacingLabel(Pacing.Unsynchronized, null))
        assertEquals("Adaptive", UsbdacTelemetry.pacingLabel(Pacing.Adaptive, null))
        assertEquals("Synchronous", UsbdacTelemetry.pacingLabel(Pacing.Synchronous, null))
        for (blocker in BitPerfectBlocker.entries) {
            assertEquals(blocker.name, UsbdacTelemetry.blockerCode(blocker))
        }
    }

    @Test
    fun formatsFeedbackDiagnosticsForExplicitAndImplicitPacing() {
        val explicitStats = streamStats().copy(feedbackAgeMs = 12L, feedbackEmpty = 3L, feedbackRejected = 1L)
        val explicit = UsbdacTelemetry.feedbackDiagnosticsSuffix(Pacing.ExplicitFeedback(0x81), explicitStats)
        assertEquals(" ageMs=12 empty=3 rej=1", explicit)

        val implicitStats = explicitStats.copy(implicitFifoDepth = 4, implicitWaits = 2L, implicitInvalidPackets = 1L)
        val implicit = UsbdacTelemetry.feedbackDiagnosticsSuffix(Pacing.ImplicitFeedback(1, 1, 0x82), implicitStats)
        assertEquals(" ageMs=12 empty=3 rej=1 ifbDepth=4 ifbWaits=2 ifbInvalid=1", implicit)

        assertEquals("", UsbdacTelemetry.feedbackDiagnosticsSuffix(Pacing.Adaptive, null))
    }
}
