package com.music.bitchord.ui.player

import com.music.bitchord.playback.AudioRouting.Kind
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput.Status
import com.music.bitchord.playback.audio.bitperfect.DsdTransportMode
import com.music.bitchord.playback.audio.bitperfect.TransportVerification
import com.music.bitchord.playback.audio.bitperfect.UsbVolumeMode
import com.music.bitchord.playback.audio.bitperfect.VerificationTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputFormatStateTest {
    private val directUsb = Status(
        active = true,
        deviceName = "DAC",
        dacOutputVerified = true,
        verification = TransportVerification(VerificationTier.VERIFIED),
    )
    private val directUsbUnverified = Status(
        active = true,
        deviceName = "DAC",
        dacOutputVerified = true,
        verification = TransportVerification(VerificationTier.DIRECT_UNVERIFIED),
    )
    private val mixer = Status(
        active = true,
        deviceName = "DAC",
        androidMixerOutputVerified = true,
        verification = TransportVerification(VerificationTier.PLATFORM_REQUESTED),
    )
    private val directPcm = Status(
        active = true,
        deviceName = "DAC",
        exclusiveOutputVerified = true,
        verification = TransportVerification(VerificationTier.DIRECT_REQUESTED),
    )

    private fun ui(
        status: Status,
        kind: Kind = Kind.USB,
        dsd: Boolean = false,
        elsewhere: Boolean = false,
        name: String = "USB-Audio - DAC",
    ) = outputPathUi(kind, name, status, dsd, elsewhere)

    private fun path(status: Status, dsd: Boolean = false) = ui(status, dsd = dsd).usb?.path

    @Test
    fun matchedDedicatedTransportsEarnBitPerfectWhileUnverifiedDirectUsbStaysDirect() {
        assertEquals(UsbPath.BITPERFECT, path(directUsb))
        assertTrue(ui(directUsb).bitPerfect)
        assertEquals(UsbPath.DIRECT, path(directUsbUnverified))
        assertFalse(ui(directUsbUnverified).bitPerfect)
        assertEquals(UsbPath.BITPERFECT, path(mixer))
        assertTrue(ui(mixer).bitPerfect)
        assertEquals(UsbPath.BITPERFECT, path(directPcm))
        assertTrue(ui(directPcm).bitPerfect)

        // Rate mismatch, narrower bit depth, unproven open, or mediaGuard attenuation
        // disqualifies Bit-Perfect even on dedicated transports.
        val rateMismatch = directPcm.copy(sourceRateHz = 44_100, sampleRateHz = 48_000)
        assertEquals(UsbPath.DIRECT, path(rateMismatch))
        assertFalse(ui(rateMismatch).bitPerfect)
        val depthNarrowed = directPcm.copy(sourceBits = 24, outputBits = 16, validOutputBits = 16)
        assertEquals(UsbPath.DIRECT, path(depthNarrowed))
        assertFalse(ui(depthNarrowed).bitPerfect)
        val unprovenAtOpen = directPcm.copy(exclusiveOutputVerified = false)
        assertFalse(ui(unprovenAtOpen).bitPerfect)
        val mediaGuardAttenuated = directPcm.copy(selectedVolumeMode = null, appliedGain = 0.5f)
        assertEquals(UsbPath.DIRECT, path(mediaGuardAttenuated))
        assertFalse(ui(mediaGuardAttenuated).bitPerfect)
    }

    @Test
    fun verifiedNativeDsdAndDopEarnBitPerfectPath() {
        val nativeDsd = directUsb.copy(
            verification = TransportVerification(
                tier = VerificationTier.VERIFIED,
                dsdMode = DsdTransportMode.NATIVE_DSD,
                dsdBitRate = 2_822_400,
            ),
        )
        assertEquals(UsbPath.BITPERFECT, path(nativeDsd, dsd = true))
        assertTrue(ui(nativeDsd, dsd = true).bitPerfect)

        val dop = directUsb.copy(
            verification = TransportVerification(
                tier = VerificationTier.VERIFIED,
                dsdMode = DsdTransportMode.DOP,
                dsdBitRate = 2_822_400,
            ),
        )
        assertEquals(UsbPath.BITPERFECT, path(dop, dsd = true))
        assertTrue(ui(dop, dsd = true).bitPerfect)
    }

    @Test
    fun lesserDirectPathsAreDirect() {
        val converting = directUsb.copy(exact = false, dacLimited = true)
        assertEquals(UsbPath.DIRECT, path(converting))
        assertTrue(ui(converting).dacLimited)
        assertEquals(UsbPath.DIRECT, path(directUsb.copy(exact = false)))
        assertEquals(UsbPath.DIRECT, path(directPcm.copy(exact = false)))
        assertEquals(UsbPath.DIRECT, path(directUsb.copy(appliedGain = 0f)))
        // Attenuated USB software volume (<100%) drops from BITPERFECT to DIRECT, matching Fidelity/Pipeline.
        val swAttenuated = directUsb.copy(selectedVolumeMode = UsbVolumeMode.SOFTWARE, appliedGain = 0.5f)
        assertEquals(UsbPath.DIRECT, path(swAttenuated))
        assertFalse(ui(swAttenuated).bitPerfect)
    }

    @Test
    fun decimatedDsdIsNeverBitPerfectOrShining() {
        for (status in listOf(directUsb, mixer, directPcm)) {
            val result = ui(status.copy(dacLimited = true), dsd = true)
            assertEquals(UsbPath.DIRECT, result.usb?.path)
            assertFalse(result.bitPerfect)
            assertFalse(result.dacLimited)
        }
        assertEquals(UsbPath.AUDIO, path(Status(), dsd = true))
        assertFalse(ui(directPcm, kind = Kind.WIRED, dsd = true).bitPerfect)
    }

    @Test
    fun normalAndOpeningOutputsAreUsbAudio() {
        assertEquals(UsbPath.AUDIO, path(Status()))
        assertEquals(UsbPath.AUDIO, path(Status(openingUsb = true)))
    }

    @Test
    fun otherOutputsAndRemoteSpeakersHaveNoUsbLine() {
        for (kind in listOf(Kind.PHONE, Kind.WIRED, Kind.BLUETOOTH, Kind.HDMI)) {
            assertNull(ui(Status(), kind = kind).usb)
        }
        assertTrue(ui(directPcm, kind = Kind.WIRED).bitPerfect)
        assertNull(ui(directUsb, elsewhere = true).usb)
    }

    @Test
    fun namesDropAndroidsPrefix() {
        assertEquals("FiiO KA13", cleanUsbName("USB-Audio - FiiO KA13"))
        assertEquals("FiiO KA13", cleanUsbName("USB Audio - FiiO KA13"))
        assertEquals("FiiO KA13", cleanUsbName("FiiO KA13"))
        assertEquals("DAC", ui(Status()).usb?.deviceName)
        assertEquals("", ui(Status(), name = "System default").usb?.deviceName)
        assertEquals("", ui(directUsb.copy(deviceName = null), kind = Kind.PHONE).usb?.deviceName)
    }
}
