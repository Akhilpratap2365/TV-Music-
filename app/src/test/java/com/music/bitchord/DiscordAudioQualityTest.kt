package com.music.bitchord

import com.music.bitchord.data.NerdStats
import com.music.bitchord.data.discord.discordAudioQualityLine
import com.music.bitchord.data.discord.discordOutputDeviceLabel
import com.music.bitchord.data.discord.discordPresenceBottomLine
import com.music.bitchord.playback.AudioOutputStatus
import com.music.bitchord.playback.AudioRouting
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.audio.bluetooth.BluetoothTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscordAudioQualityTest {

    @Test
    fun `hi-res line uses compact bit and sample rate`() {
        val stats = NerdStats.Snapshot(
            mimeType = "audio/flac",
            bitrateKbps = 4608,
            sampleRateHz = 96000,
            channels = 2,
            bitDepth = 24,
        )

        assertEquals(
            "Hi-Res · FLAC 24/96k",
            discordAudioQualityLine(stats),
        )
    }

    @Test
    fun `cd-quality lossless line keeps compact specs`() {
        val stats = NerdStats.Snapshot(
            mimeType = "audio/alac",
            bitrateKbps = 1411,
            sampleRateHz = 44100,
            channels = null,
            bitDepth = 16,
        )

        assertEquals(
            "Lossless · ALAC 16/44.1k",
            discordAudioQualityLine(stats),
        )
    }

    @Test
    fun `dolby line includes channel count compactly`() {
        val stats = NerdStats.Snapshot(
            mimeType = "audio/eac3-joc",
            bitrateKbps = 768,
            sampleRateHz = 48000,
            channels = 6,
        )

        assertEquals(
            "◗◖ Dolby Atmos · 6 ch",
            discordAudioQualityLine(stats),
        )
    }

    @Test
    fun `ordinary lossy audio has no quality line`() {
        val stats = NerdStats.Snapshot(
            mimeType = "audio/opus",
            bitrateKbps = 160,
            sampleRateHz = 48000,
            channels = 2,
        )

        assertNull(discordAudioQualityLine(stats))
        assertNull(discordAudioQualityLine(null))
    }

    @Test
    fun `dsd line names the dsd rate in megahertz`() {
        val stats = NerdStats.Snapshot(
            mimeType = "audio/dsd64",
            bitrateKbps = 5644,
            sampleRateHz = 2_822_400,
            channels = 2,
        )

        assertEquals(
            "Hi-Res · DSD64 2.8224 MHz",
            discordAudioQualityLine(stats),
        )
        assertEquals("45.1584 MHz", NerdStats.megahertzLabel(45_158_400))
        assertNull(NerdStats.megahertzLabel(192_000))
    }

    @Test
    fun `output device prefers direct usb bit-perfect dac name and ignores wired bit-perfect`() {
        val directUsb = BitPerfectOutput.Status(
            active = true,
            driver = BitPerfectDriver.USB_DIRECT.label,
            deviceName = "FiiO KA13",
        )
        val phoneOutput = AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.PHONE, deviceName = "System default")
        assertEquals("USB DAC: FiiO KA13", discordOutputDeviceLabel(phoneOutput, directUsb))

        val wiredBitPerfect = BitPerfectOutput.Status(
            active = true,
            driver = BitPerfectDriver.AAUDIO_EXCLUSIVE.label,
            deviceName = "Wired Hi-Res",
        )
        val wiredOutput = AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.WIRED, deviceName = "Wired Headset")
        assertNull(discordOutputDeviceLabel(wiredOutput, wiredBitPerfect))

        val androidUsb = AudioOutputStatus.Snapshot(
            routeKind = AudioRouting.Kind.USB,
            isUsb = true,
            deviceName = "Moondrop Dawn Pro",
        )
        assertEquals("USB DAC: Moondrop Dawn Pro", discordOutputDeviceLabel(androidUsb, null))

        val genericUsb = AudioOutputStatus.Snapshot(
            routeKind = AudioRouting.Kind.USB,
            isUsb = true,
            deviceName = "System default",
        )
        assertEquals("USB DAC", discordOutputDeviceLabel(genericUsb, null))
    }

    @Test
    fun `output device formats bluetooth with authoritative codec or le audio and hides placeholders`() {
        val ldacBt = AudioOutputStatus.Snapshot(
            routeKind = AudioRouting.Kind.BLUETOOTH,
            deviceName = "WH-1000XM5",
            bluetoothTelemetry = BluetoothTelemetry(
                isConnected = true,
                deviceName = "WH-1000XM5",
                codecName = "LDAC",
                isAuthoritative = true,
            ),
        )
        assertEquals("BT: WH-1000XM5 (LDAC)", discordOutputDeviceLabel(ldacBt, null))

        val systemManagedBt = AudioOutputStatus.Snapshot(
            routeKind = AudioRouting.Kind.BLUETOOTH,
            deviceName = "AirPods Pro",
            bluetoothTelemetry = BluetoothTelemetry(
                isConnected = true,
                deviceName = "AirPods Pro",
                codecName = "System Managed",
                isAuthoritative = true,
            ),
        )
        assertEquals("BT: AirPods Pro", discordOutputDeviceLabel(systemManagedBt, null))

        val leAudioBt = AudioOutputStatus.Snapshot(
            routeKind = AudioRouting.Kind.BLUETOOTH,
            deviceName = "Galaxy Buds3 Pro",
            bluetoothProfile = "LE Audio",
            bluetoothTelemetry = BluetoothTelemetry(
                isConnected = true,
                deviceName = "Other A2DP Headset",
                codecName = "LDAC",
                isAuthoritative = true,
            ),
        )
        assertEquals("BT: Galaxy Buds3 Pro (LE Audio)", discordOutputDeviceLabel(leAudioBt, null))

        val unnamedWithCodec = AudioOutputStatus.Snapshot(
            routeKind = AudioRouting.Kind.BLUETOOTH,
            deviceName = "System default",
            bluetoothTelemetry = BluetoothTelemetry(
                isConnected = true,
                deviceName = null,
                codecName = "AAC",
                isAuthoritative = true,
            ),
        )
        assertEquals("BT (AAC)", discordOutputDeviceLabel(unnamedWithCodec, null))

        val plainBt = AudioOutputStatus.Snapshot(
            routeKind = AudioRouting.Kind.BLUETOOTH,
            deviceName = "Bluetooth",
        )
        assertEquals("Bluetooth", discordOutputDeviceLabel(plainBt, null))
    }

    @Test
    fun `quality line handles missing bit depth and stereo dolby codec fallback`() {
        val losslessNoDepth = NerdStats.Snapshot(
            mimeType = "audio/flac",
            bitrateKbps = null,
            sampleRateHz = 44100,
            channels = 2,
            bitDepth = null,
        )
        assertEquals("Lossless · FLAC 44.1k", discordAudioQualityLine(losslessNoDepth))

        val stereoDolby = NerdStats.Snapshot(
            mimeType = "audio/eac3-joc",
            bitrateKbps = 768,
            sampleRateHz = 48000,
            channels = 2,
        )
        assertEquals("◗◖ Dolby Atmos · E-AC-3 JOC", discordAudioQualityLine(stereoDolby))
    }

    @Test
    fun `output device omits phone wired and hdmi routes and clamps long names`() {
        val phone = AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.PHONE, deviceName = "Speaker")
        val wired = AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.WIRED, deviceName = "Wired Headset")
        val hdmi = AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.HDMI, deviceName = "HDMI")
        assertNull(discordOutputDeviceLabel(phone, null))
        assertNull(discordOutputDeviceLabel(wired, null))
        assertNull(discordOutputDeviceLabel(hdmi, null))

        val longUsb = AudioOutputStatus.Snapshot(
            routeKind = AudioRouting.Kind.USB,
            isUsb = true,
            deviceName = "FiiO Electronics Technology Co. Ltd. KA17",
        )
        assertEquals("USB DAC: FiiO Electronics Technology…", discordOutputDeviceLabel(longUsb, null))
    }

    @Test
    fun `bottom line combines quality and output device per toggles`() {
        val lossless = NerdStats.Snapshot(
            mimeType = "audio/flac",
            bitrateKbps = 1040,
            sampleRateHz = 44100,
            channels = 2,
            bitDepth = 16,
        )
        val lossy = NerdStats.Snapshot(
            mimeType = "audio/opus",
            bitrateKbps = 128,
            sampleRateHz = 48000,
            channels = 2,
        )
        val usb = AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.USB, isUsb = true, deviceName = "FiiO KA13")

        assertEquals(
            "Lossless · FLAC 16/44.1k · USB DAC: FiiO KA13",
            discordPresenceBottomLine(lossless, true, usb, null, true),
        )
        assertEquals(
            "Lossless · FLAC 16/44.1k",
            discordPresenceBottomLine(lossless, true, usb, null, false),
        )
        assertEquals(
            "USB DAC: FiiO KA13",
            discordPresenceBottomLine(lossless, false, usb, null, true),
        )
        assertEquals(
            "USB DAC: FiiO KA13",
            discordPresenceBottomLine(lossy, true, usb, null, true),
        )
        assertNull(discordPresenceBottomLine(lossy, true, null, null, true))
    }
}
