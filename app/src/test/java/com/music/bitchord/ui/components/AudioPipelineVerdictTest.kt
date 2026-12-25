package com.music.bitchord.ui.components

import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.audio.bitperfect.DsdTransportMode
import com.music.bitchord.playback.audio.bitperfect.TransportVerification
import com.music.bitchord.playback.audio.bitperfect.UsbVolumeMode
import com.music.bitchord.playback.audio.bitperfect.VerificationTier
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AudioPipelineVerdictTest {

    private fun verdict(
        outputExact: Boolean,
        outputExactDetail: String?,
        bluetooth: Boolean = false,
        bluetoothCodec: String? = null,
        dsd: Boolean = false,
        bitPerfect: BitPerfectOutput.Status = BitPerfectOutput.Status(),
    ) = bitExactVerdict(
        dsd = dsd,
        bitPerfect = bitPerfect,
        outputExact = outputExact,
        outputExactDetail = outputExactDetail,
        decodedRateHz = null,
        outputRateHz = null,
        channelChanged = false,
        loudnessActive = false,
        eqActive = false,
        spatialActive = false,
        bluetooth = bluetooth,
        bluetoothCodec = bluetoothCodec,
    )

    @Test
    fun lossyBluetoothCodecIsNeverReportedAsBitExact() {
        assertEquals(
            "No — lossy Bluetooth (LDAC) re-encode",
            verdict(true, "24-bit PCM to Float32", bluetooth = true, bluetoothCodec = "LDAC"),
        )
    }

    @Test
    fun bluetoothWithoutAKnownCodecIsStillLossy() {
        assertEquals(
            "No — lossy Bluetooth re-encode",
            verdict(true, "16-bit PCM", bluetooth = true, bluetoothCodec = null),
        )
    }

    @Test
    fun directAudioTrackUsesPositiveRequestedWording() {
        val text = directStatusText(
            bitPerfectDriver = null,
            directPlaybackActual = true,
            directPlaybackRejected = false,
            directPlaybackSupported = true,
        )
        assertEquals("Requested (Direct AudioTrack path)", text)
        assertFalse(text.lowercase().contains("unverified"))
    }

    @Test
    fun wiredIntegerExactOutputKeepsThePositiveVerdict() {
        assertEquals("Yes (16-bit PCM)", verdict(true, "16-bit PCM"))
    }

    @Test
    fun verificationTiersProducePositiveHonestVerdicts() {
        val verifiedPcm = BitPerfectOutput.Status(
            active = true,
            deviceName = "KA13",
            exact = true,
            verification = TransportVerification(VerificationTier.VERIFIED),
        )
        assertEquals("Yes — exact audio to KA13", verdict(false, null, bitPerfect = verifiedPcm))

        val verifiedDsd = verifiedPcm.copy(
            verification = TransportVerification(
                tier = VerificationTier.VERIFIED,
                dsdMode = DsdTransportMode.NATIVE_DSD,
                dsdBitRate = 2_822_400,
            ),
        )
        assertEquals("Yes — Native DSD64 to KA13", verdict(false, null, dsd = true, bitPerfect = verifiedDsd))

        val platform = verifiedPcm.copy(verification = TransportVerification(VerificationTier.PLATFORM_REQUESTED))
        assertEquals("Requested — Android 14+ bit-perfect", verdict(false, null, bitPerfect = platform))

        val directPcm = verifiedPcm.copy(verification = TransportVerification(VerificationTier.DIRECT_REQUESTED))
        assertEquals("Requested — direct PCM path", verdict(false, null, bitPerfect = directPcm))

        val rateRequested = verifiedPcm.copy(
            verification = TransportVerification(
                tier = VerificationTier.DIRECT_UNVERIFIED,
                blockerCode = UsbdacTelemetry.BLOCKER_CLOCK_UNVERIFIED,
            ),
        )
        assertEquals("Direct USB — rate requested", verdict(false, null, bitPerfect = rateRequested))

        val swVol = verifiedPcm.copy(
            selectedVolumeMode = UsbVolumeMode.SOFTWARE,
            appliedGain = 0.5f,
            verification = TransportVerification(
                tier = VerificationTier.DIRECT_UNVERIFIED,
                blockerCode = UsbdacTelemetry.BLOCKER_SOFTWARE_GAIN,
            ),
        )
        assertEquals("No — USB software volume", verdict(false, null, bitPerfect = swVol))

        val lost = verifiedPcm.copy(
            verification = TransportVerification(
                tier = VerificationTier.DIRECT_UNVERIFIED,
                blockerCode = UsbdacTelemetry.BLOCKER_LOST_FRAMES,
                lostFrames = 3L,
            ),
        )
        assertEquals("No — 3 frames lost on USB", verdict(false, null, bitPerfect = lost))

        // Altered audio (`exact = false`) must never report "Requested" on any tier.
        for (tier in VerificationTier.entries) {
            val altered = verifiedPcm.copy(exact = false, verification = TransportVerification(tier))
            assertEquals("No — transport altered decoded PCM", verdict(false, null, bitPerfect = altered))
        }

        // Verified matched platform/direct/exclusive paths report "Yes", while mediaGuard
        // attenuation (`selectedVolumeMode = null, appliedGain < 1`) reports software scaling.
        val matchedDirectPcm = directPcm.copy(
            exclusiveOutputVerified = true,
            sourceRateHz = 44_100,
            sampleRateHz = 44_100,
            sourceBits = 24,
            outputBits = 24,
            validOutputBits = 24,
        )
        assertEquals("Yes — Direct PCM to KA13", verdict(false, null, bitPerfect = matchedDirectPcm))

        val narrowedDirectPcm = matchedDirectPcm.copy(outputBits = 16, validOutputBits = 16)
        assertEquals("Requested — direct PCM path", verdict(false, null, bitPerfect = narrowedDirectPcm))

        val matchedPlatform = platform.copy(
            androidMixerOutputVerified = true,
            sourceRateHz = 96_000,
            sampleRateHz = 96_000,
            sourceBits = 24,
            outputBits = 32,
            validOutputBits = 24,
        )
        assertEquals("Yes — Android 14+ bit-perfect to KA13", verdict(false, null, bitPerfect = matchedPlatform))

        val matchedExclusive = verifiedPcm.copy(
            exclusiveOutputVerified = true,
            verification = TransportVerification(VerificationTier.EXCLUSIVE_REQUESTED),
        )
        assertEquals("Yes — AAudio Exclusive to KA13", verdict(false, null, bitPerfect = matchedExclusive))

        val mediaGuarded = matchedDirectPcm.copy(selectedVolumeMode = null, appliedGain = 0.5f)
        assertEquals("No — software volume scaling", verdict(false, null, bitPerfect = mediaGuarded))
    }
}
