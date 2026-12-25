/*
 * Copyright (C) 2026 ReChord Project
 *
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 */
package com.music.bitchord.playback.dsd

import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import com.music.bitchord.playback.audio.bitperfect.BitPerfectAudioSink
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutputs
import com.music.bitchord.playback.audio.bitperfect.BitPerfectRoutingSink
import com.music.bitchord.playback.audio.bitperfect.BitPerfectTransport
import com.music.bitchord.playback.audio.bitperfect.BitPerfectTransportException
import com.music.bitchord.playback.audio.bitperfect.DsdTransportMode
import com.music.bitchord.playback.audio.bitperfect.FailureKind
import com.music.bitchord.playback.audio.bitperfect.HealthSnapshot
import com.music.bitchord.playback.audio.bitperfect.RawDsdFallbackException
import com.music.bitchord.playback.audio.bitperfect.TransportFailure
import com.music.bitchord.playback.audio.bitperfect.TransportState
import com.music.bitchord.playback.audio.bitperfect.TransportVerification
import com.music.bitchord.playback.audio.bitperfect.VerificationTier
import com.music.bitchord.playback.audio.bitperfect.WriteResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer

@androidx.annotation.OptIn(UnstableApi::class)
class DsdPassthroughTest {

    @Test
    fun rawDsdBitRateParsesFormatMimeAndSampleRate() {
        val rawDsd64 = Format.Builder()
            .setSampleMimeType(DsdFormat.RAW_DSD_MIME)
            .setCodecs("dsd64")
            .setChannelCount(2)
            .setSampleRate(2_822_400 / 8)
            .build()
        assertEquals(2_822_400, DsdFormat.rawDsdBitRate(rawDsd64.sampleMimeType, rawDsd64.codecs, rawDsd64.sampleRate))

        val pcm = Format.Builder()
            .setSampleMimeType("audio/raw")
            .setSampleRate(176_400)
            .build()
        assertNull(DsdFormat.rawDsdBitRate(pcm.sampleMimeType, pcm.codecs, pcm.sampleRate))
    }

    @Test
    fun bitPerfectAudioSinkFillsDsdLeadInWith0x69IdleBytesAndSkipsPcmGain() {
        val written = mutableListOf<Byte>()
        val transport = object : BitPerfectTransport {
            override val driver = BitPerfectDriver.USB_DIRECT
            override val deviceName = "Test DSD DAC"
            override val sampleRate = 2_822_400 / 8
            override val channelCount = 2
            override val outputBits = 8
            override val validBits = 1
            override val dsdMode = DsdTransportMode.NATIVE_DSD
            override val verification = TransportVerification(
                tier = VerificationTier.VERIFIED,
                dsdMode = DsdTransportMode.NATIVE_DSD,
                dsdBitRate = 2_822_400,
            )
            override val bufferSizeFrames = 4096L
            override val generation = 1L
            private var confirmed = 0L

            override fun write(buffer: ByteBuffer, generation: Long, startFrame: Long): WriteResult {
                val slice = buffer.duplicate()
                val bytes = ByteArray(slice.remaining())
                slice.get(bytes)
                for (b in bytes) written += b
                val frames = bytes.size / channelCount
                confirmed = startFrame + frames
                return WriteResult.Accepted(frames)
            }

            override fun play() = Unit
            override fun pause() = Unit
            override fun flush() = Unit
            override fun requestDrain(finalFrame: Long) = Unit
            override fun healthCheck() = HealthSnapshot(generation, TransportState.RUNNING, confirmed, verification = verification)
            override fun close() = Unit
        }

        val outputs = object : BitPerfectOutputs {
            override fun canOpen(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) = true
            override fun canOpenRawDsd(dsdBitRate: Int, channels: Int, requester: Any) = true
            override fun open(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) = transport
            override fun openRawDsd(dsdBitRate: Int, channels: Int, requester: Any) = transport
            override fun release(requester: Any) = Unit
            override fun publish(status: BitPerfectOutput.Status, requester: Any) = Unit
            override fun publishIdle(requester: Any) = Unit
            override fun normalOutputPending() = false
            override fun leadInMs(transport: BitPerfectTransport) = 1 // 352 frames of lead-in
            override fun softwareLevel(transport: BitPerfectTransport) = 0.25f // Must be ignored for raw DSD!
        }

        val sink = BitPerfectAudioSink(outputs) { 10_000L }
        val rawDsdFormat = Format.Builder()
            .setSampleMimeType(DsdFormat.RAW_DSD_MIME)
            .setCodecs("dsd64")
            .setChannelCount(2)
            .setSampleRate(2_822_400 / 8)
            .build()
        assertTrue(sink.supportsFormat(rawDsdFormat))
        sink.configure(AudioSink.AudioSinkConfig.Builder(rawDsdFormat).build())
        sink.play()

        // Send 16 stereo DSD byte-frames of recognizable non-0x69 payload (0xAA).
        val payload = ByteBuffer.wrap(ByteArray(32) { 0xAA.toByte() })
        assertTrue(sink.handleBuffer(payload, 0L, 1))

        val leadInFrames = (transport.sampleRate * 1L / 1000L).toInt()
        val leadInBytes = leadInFrames * 2
        assertTrue("expected lead-in + payload bytes", written.size >= leadInBytes + 32)
        // Every lead-in byte must be 0x69 (DSD idle), never 0x00 (DC rail)!
        for (i in 0 until leadInBytes) {
            assertEquals("lead-in byte $i must be 0x69", 0x69.toByte(), written[i])
        }
        // Payload bytes must arrive intact (no PCM gain scaling applied).
        for (i in leadInBytes until leadInBytes + 32) {
            assertEquals("payload byte $i must remain 0xAA", 0xAA.toByte(), written[i])
        }
    }

    @Test
    fun extractorProbeAllowsRawDsdWhileCurrentSinkOwnsDac() {
        // Extractor probes pass requester = null so gapless queued DSD tracks stay raw DSD.
        assertTrue(BitPerfectOutput.allowsRawDsdForOwnership(requester = null))
        assertTrue(BitPerfectOutput.allowsRawDsdForOwnership(requester = Any()))
    }

    @Test
    fun routingSinkWrapsRawDsdFailuresWithTypedFallbackCauseAndDisconnectFlag() {
        val rawDsdFormat = Format.Builder()
            .setSampleMimeType(DsdFormat.RAW_DSD_MIME)
            .setCodecs("dsd64")
            .setChannelCount(2)
            .setSampleRate(2_822_400 / 8)
            .build()

        // 1. Format rejection on open fails fast with RawDsdFallbackException(disconnected = false).
        var rawDsdFailures = 0
        val rejectOutputs = object : BitPerfectOutputs {
            override fun canOpen(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) = true
            override fun canOpenRawDsd(dsdBitRate: Int, channels: Int, requester: Any) = true
            override fun open(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any): BitPerfectTransport =
                error("unexpected pcm open")
            override fun openRawDsd(dsdBitRate: Int, channels: Int, requester: Any): BitPerfectTransport =
                throw BitPerfectTransportException("rate_not_offered", kind = FailureKind.FORMAT_REJECTED)
            override fun noteRawDsdFailed() { rawDsdFailures++ }
            override fun release(requester: Any) = Unit
            override fun publish(status: BitPerfectOutput.Status, requester: Any) = Unit
            override fun publishIdle(requester: Any) = Unit
            override fun normalOutputPending() = false
        }
        val rejectRouter = BitPerfectRoutingSink(
            normal = DummyAudioSink(),
            bitPerfect = BitPerfectAudioSink(rejectOutputs) { 1_000L },
        )
        rejectRouter.configure(AudioSink.AudioSinkConfig.Builder(rawDsdFormat).build())
        rejectRouter.play()
        try {
            rejectRouter.handleBuffer(ByteBuffer.wrap(ByteArray(32) { 0x69 }), 0L, 1)
            fail("expected WriteException with RawDsdFallbackException cause")
        } catch (error: AudioSink.WriteException) {
            val fallback = error.cause as? RawDsdFallbackException
            assertNotNull(fallback)
            assertFalse(fallback!!.disconnected)
        }
        assertTrue(rawDsdFailures >= 1)

        // 2. Physical USB unplug during raw DSD sets disconnected = true so service stays paused.
        val unplugTransport = object : BitPerfectTransport {
            override val driver = BitPerfectDriver.USB_DIRECT
            override val deviceName = "Chord DAC"
            override val sampleRate = 2_822_400 / 8
            override val channelCount = 2
            override val outputBits = 8
            override val validBits = 1
            override val dsdMode = DsdTransportMode.DOP
            override val bufferSizeFrames = 4096L
            override val generation = 2L
            override fun write(buffer: ByteBuffer, generation: Long, startFrame: Long) =
                WriteResult.Failed(TransportFailure(FailureKind.ROUTE_CHANGED, "USB DAC disconnected", disconnected = true))
            override fun play() = Unit
            override fun pause() = Unit
            override fun flush() = Unit
            override fun requestDrain(finalFrame: Long) = Unit
            override fun healthCheck() = HealthSnapshot(generation, TransportState.READY, 0L)
            override fun close() = Unit
        }
        val unplugOutputs = object : BitPerfectOutputs {
            private var openCalls = 0
            override fun canOpen(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) = true
            override fun canOpenRawDsd(dsdBitRate: Int, channels: Int, requester: Any) = true
            override fun open(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) = unplugTransport
            override fun openRawDsd(dsdBitRate: Int, channels: Int, requester: Any): BitPerfectTransport {
                if (openCalls++ == 0) return unplugTransport
                throw BitPerfectTransportException("no_usb", kind = FailureKind.ROUTE_CHANGED)
            }
            override fun recover(transport: BitPerfectTransport, reason: TransportFailure, requester: Any) = true
            override fun release(requester: Any) = Unit
            override fun publish(status: BitPerfectOutput.Status, requester: Any) = Unit
            override fun publishIdle(requester: Any) = Unit
            override fun normalOutputPending() = false
        }
        val unplugRouter = BitPerfectRoutingSink(
            normal = DummyAudioSink(),
            bitPerfect = BitPerfectAudioSink(unplugOutputs) { 2_000L },
        )
        unplugRouter.configure(AudioSink.AudioSinkConfig.Builder(rawDsdFormat).build())
        unplugRouter.play()
        // First buffer stages bytes, hits unplug -> recover(); second buffer runs reopen() -> fails with disconnected = true.
        assertTrue(unplugRouter.handleBuffer(ByteBuffer.wrap(ByteArray(32) { 0x69 }), 0L, 1))
        try {
            unplugRouter.handleBuffer(ByteBuffer.wrap(ByteArray(32) { 0x69 }), 0L, 1)
            fail("expected WriteException with disconnected RawDsdFallbackException cause")
        } catch (error: AudioSink.WriteException) {
            val fallback = error.cause as? RawDsdFallbackException
            assertNotNull(fallback)
            assertTrue(fallback!!.disconnected)
        }
        // Subsequent call after rawDsdFailed (even across flush) still preserves disconnected = true.
        unplugRouter.flush()
        try {
            unplugRouter.handleBuffer(ByteBuffer.wrap(ByteArray(32) { 0x69 }), 0L, 1)
            fail("expected repeat WriteException with disconnected = true")
        } catch (error: AudioSink.WriteException) {
            val fallback = error.cause as? RawDsdFallbackException
            assertNotNull(fallback)
            assertTrue(fallback!!.disconnected)
        }

        // 3. Physical USB unplug during initial open ("usb_detached" / "no_usb") also marks disconnected = true.
        for (code in listOf("usb_detached", "no_usb")) {
            val openUnplugOutputs = object : BitPerfectOutputs {
                override fun canOpen(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) = true
                override fun canOpenRawDsd(dsdBitRate: Int, channels: Int, requester: Any) = true
                override fun open(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any): BitPerfectTransport =
                    error("unexpected pcm open")
                override fun openRawDsd(dsdBitRate: Int, channels: Int, requester: Any): BitPerfectTransport =
                    throw BitPerfectTransportException(code, kind = FailureKind.ROUTE_CHANGED)
                override fun release(requester: Any) = Unit
                override fun publish(status: BitPerfectOutput.Status, requester: Any) = Unit
                override fun publishIdle(requester: Any) = Unit
                override fun normalOutputPending() = false
            }
            val openUnplugRouter = BitPerfectRoutingSink(
                normal = DummyAudioSink(),
                bitPerfect = BitPerfectAudioSink(openUnplugOutputs) { 3_000L },
            )
            openUnplugRouter.configure(AudioSink.AudioSinkConfig.Builder(rawDsdFormat).build())
            openUnplugRouter.play()
            try {
                openUnplugRouter.handleBuffer(ByteBuffer.wrap(ByteArray(32) { 0x69 }), 0L, 1)
                fail("expected WriteException for $code with disconnected = true")
            } catch (error: AudioSink.WriteException) {
                val fallback = error.cause as? RawDsdFallbackException
                assertNotNull(fallback)
                assertTrue("expected disconnected = true for $code", fallback!!.disconnected)
            }
        }
    }

    @Test
    fun policyReopenTreatsUnknownCapabilitiesAsAllowedSoCompatChangeDoesNotDropToPcm() {
        val direct = com.music.bitchord.data.settings.BitPerfectMode.USB_DIRECT
        val android = com.music.bitchord.data.settings.BitPerfectMode.USB_ANDROID
        val auto = com.music.bitchord.data.settings.UsbDsdMode.AUTO
        val pcm = com.music.bitchord.data.settings.UsbDsdMode.PCM
        // Unknown capabilities (e.g. just cleared by compatibility mode change) stay allowed.
        assertTrue(BitPerfectOutput.rawDsdAllowedAfterPolicyChange(direct, auto, knownCapabilities = false, DsdTransportMode.NONE))
        // Known capabilities resolving to DoP/Native stay allowed; resolving to NONE fails fast.
        assertTrue(BitPerfectOutput.rawDsdAllowedAfterPolicyChange(direct, auto, knownCapabilities = true, DsdTransportMode.DOP))
        assertFalse(BitPerfectOutput.rawDsdAllowedAfterPolicyChange(direct, auto, knownCapabilities = true, DsdTransportMode.NONE))
        // Explicit PCM mode or leaving Direct USB always fails fast even when capabilities are unknown.
        assertFalse(BitPerfectOutput.rawDsdAllowedAfterPolicyChange(direct, pcm, knownCapabilities = false, DsdTransportMode.NONE))
        assertFalse(BitPerfectOutput.rawDsdAllowedAfterPolicyChange(android, auto, knownCapabilities = false, DsdTransportMode.DOP))
    }

    private class DummyAudioSink : AudioSink {
        override fun setListener(listener: AudioSink.Listener) = Unit
        override fun supportsFormat(format: Format) = false
        override fun getFormatSupport(format: Format) = AudioSink.SINK_FORMAT_UNSUPPORTED
        override fun getCurrentPositionUs(sourceEnded: Boolean) = AudioSink.CURRENT_POSITION_NOT_SET
        override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) = Unit
        override fun play() = Unit
        override fun handleDiscontinuity() = Unit
        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int) = true
        override fun playToEndOfStream() = Unit
        override fun isEnded() = true
        override fun hasPendingData() = false
        override fun setPlaybackParameters(playbackParameters: androidx.media3.common.PlaybackParameters) = Unit
        override fun getPlaybackParameters() = androidx.media3.common.PlaybackParameters.DEFAULT
        override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) = Unit
        override fun getSkipSilenceEnabled() = false
        override fun setAudioAttributes(audioAttributes: androidx.media3.common.AudioAttributes) = Unit
        override fun getAudioAttributes() = androidx.media3.common.AudioAttributes.DEFAULT
        override fun setAudioSessionId(audioSessionId: Int) = Unit
        override fun setAuxEffectInfo(auxEffectInfo: androidx.media3.common.AuxEffectInfo) = Unit
        override fun getAudioTrackBufferSizeUs() = androidx.media3.common.C.TIME_UNSET
        override fun enableTunnelingV21() = Unit
        override fun disableTunneling() = Unit
        override fun setVolume(volume: Float) = Unit
        override fun pause() = Unit
        override fun flush() = Unit
        override fun reset() = Unit
    }
}
