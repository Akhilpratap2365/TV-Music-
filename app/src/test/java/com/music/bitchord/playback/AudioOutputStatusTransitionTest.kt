package com.music.bitchord.playback

import android.media.AudioFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AudioOutputStatusTransitionTest {

    @Before
    fun setUp() {
        AudioOutputStatus.reset()
    }

    @After
    fun tearDown() {
        AudioOutputStatus.reset()
    }

    @Test
    fun gaplessPreBufferedTrackIsPreservedAcrossTrackTransition() {
        AudioOutputStatus.publishDecoder("c2.android.flac.decoder", mediaId = "track-2")
        AudioOutputStatus.publishDsp(decoderOutputEncoding = "Float32")
        AudioOutputStatus.publishOutputExactness(exact = true, detail = "24-bit PCM → Float32")
        AudioOutputStatus.publishAudioTrack(
            encoding = AudioFormat.ENCODING_PCM_FLOAT,
            sampleRateHz = 96_000,
            channelCount = 2,
            mediaId = "track-2",
        )

        AudioOutputStatus.onTrackTransition("track-2")

        val snap = AudioOutputStatus.current.value
        assertEquals("c2.android.flac.decoder", snap.decoderName)
        assertEquals("Float32", snap.decoderOutputEncoding)
        assertTrue(snap.outputExact)
        assertEquals("24-bit PCM → Float32", snap.outputExactDetail)
        assertEquals("track-2", snap.audioTrackMediaId)
    }

    @Test
    fun sameFormatDecoderReuseRestoresTelemetryAndAdoptsAudioTrackAfterTransition() {
        AudioOutputStatus.publishDecoder("c2.android.flac.decoder", mediaId = "track-1")
        AudioOutputStatus.publishDsp(decoderOutputEncoding = "Float32")
        AudioOutputStatus.publishOutputExactness(exact = true, detail = "24-bit PCM → Float32")
        AudioOutputStatus.publishAudioTrack(
            encoding = AudioFormat.ENCODING_PCM_FLOAT,
            sampleRateHz = 96_000,
            channelCount = 2,
            mediaId = "track-1",
        )

        AudioOutputStatus.onTrackTransition("track-2")
        assertNull(AudioOutputStatus.current.value.decoderName)
        assertFalse(AudioOutputStatus.current.value.outputExact)

        AudioOutputStatus.onAudioInputFormat(
            mediaId = "track-2",
            decoderName = "c2.android.flac.decoder",
            decoderReused = true,
            sampleRateHz = 96_000,
            channelCount = 2,
        )

        val snap = AudioOutputStatus.current.value
        assertEquals("c2.android.flac.decoder", snap.decoderName)
        assertEquals("Float32", snap.decoderOutputEncoding)
        assertTrue(snap.outputExact)
        assertEquals("24-bit PCM → Float32", snap.outputExactDetail)
        assertEquals("track-2", snap.audioTrackMediaId)
    }

    @Test
    fun preTransitionDecoderReuseSurvivesSubsequentTrackTransition() {
        AudioOutputStatus.publishDecoder("c2.android.flac.decoder", mediaId = "track-1")
        AudioOutputStatus.publishDsp(decoderOutputEncoding = "Float32")
        AudioOutputStatus.publishOutputExactness(exact = true, detail = "24-bit PCM → Float32")
        AudioOutputStatus.publishAudioTrack(
            encoding = AudioFormat.ENCODING_PCM_FLOAT,
            sampleRateHz = 96_000,
            channelCount = 2,
            mediaId = "track-1",
        )

        AudioOutputStatus.onAudioInputFormat(
            mediaId = "track-2",
            decoderName = "c2.android.flac.decoder",
            decoderReused = true,
            sampleRateHz = 96_000,
            channelCount = 2,
        )
        AudioOutputStatus.onTrackTransition("track-2")

        val snap = AudioOutputStatus.current.value
        assertEquals("c2.android.flac.decoder", snap.decoderName)
        assertTrue(snap.outputExact)
        assertEquals("track-2", snap.audioTrackMediaId)
    }

    @Test
    fun differentSampleRateDoesNotAdoptStaleAudioTrackOrExactness() {
        AudioOutputStatus.publishDecoder("c2.android.flac.decoder", mediaId = "track-1")
        AudioOutputStatus.publishDsp(decoderOutputEncoding = "Float32")
        AudioOutputStatus.publishOutputExactness(exact = true, detail = "16-bit PCM → Float32")
        AudioOutputStatus.publishAudioTrack(
            encoding = AudioFormat.ENCODING_PCM_FLOAT,
            sampleRateHz = 44_100,
            channelCount = 2,
            mediaId = "track-1",
        )

        AudioOutputStatus.onTrackTransition("track-2")
        AudioOutputStatus.onAudioInputFormat(
            mediaId = "track-2",
            decoderName = "c2.android.flac.decoder",
            decoderReused = true,
            sampleRateHz = 96_000,
            channelCount = 2,
        )

        val snap = AudioOutputStatus.current.value
        assertEquals("c2.android.flac.decoder", snap.decoderName)
        assertEquals("track-1", snap.audioTrackMediaId)
        assertFalse(snap.outputExact)
        assertNull(snap.outputExactDetail)
    }
}
