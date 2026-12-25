package com.music.bitchord.playback.audio

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

@androidx.annotation.OptIn(UnstableApi::class)
class HeardSpectrumTest {

    @After
    fun tearDown() {
        PosterSpectrumTap.active = false
        PosterSpectrumTap.audible = null
    }

    /** A kick drum every half second: 60 Hz, dying away, under a steady 1 kHz tone. */
    private fun kicks(frame: Long, rate: Int): Float {
        val seconds = frame.toDouble() / rate
        val into = seconds % 0.5
        return (0.7 * sin(2 * PI * 60 * into) * exp(-into / 0.06) + 0.1 * sin(2 * PI * 1000 * seconds)).toFloat()
    }

    /** The stream times (ms) at which the bass read back jumps, for an output holding [delayMs] of audio. */
    private fun beatsHeard(rate: Int, delayMs: Long, blockMs: Int = 20): List<Long> {
        val heard = HeardSpectrum()
        val block = FloatArray(rate * blockMs / 1000 * 2)
        val frames = block.size / 2
        var written = 0L
        var previous = 0f
        val beats = mutableListOf<Long>()
        for (ms in 0L until 4_000L) {
            // The output is kept full: it always holds [delayMs] more than has been heard.
            while (written * 1000 / rate <= ms + delayMs) {
                for (i in 0 until frames) {
                    val sample = kicks(written + i, rate)
                    block[2 * i] = sample
                    block[2 * i + 1] = sample
                }
                heard.observe(block, 2, frames, rate, written * 1_000_000 / rate)
                written += frames
            }
            // The player learns the position every 10 ms and is drawn in between.
            if (ms % 10 == 0L) heard.heardAt(ms * 1000, ms * 1_000_000)
            val bass = heard.readBass(ms * 1_000_000)
            if (bass - previous > 0.2f && (beats.isEmpty() || ms - beats.last() > 110)) beats += ms
            if (bass >= 0f) previous = bass
        }
        return beats
    }

    @Test
    fun `beats are read back when they are heard, whatever the output holds back`() {
        for (delayMs in listOf(0L, 40L, 120L, 592L, 1_500L)) {
            val beats = beatsHeard(48_000, delayMs)
            assertEquals("$delayMs ms output: $beats", 8, beats.size)
            beats.forEachIndexed { i, at ->
                assertTrue("$delayMs ms output, beat $i at $at ms", abs(at - i * 500L) <= 25)
            }
        }
    }

    @Test
    fun `beats are found at every sample rate and block size`() {
        for (rate in listOf(22_050, 44_100, 48_000, 96_000, 192_000)) {
            for (blockMs in listOf(5, 20, 85)) {
                val beats = beatsHeard(rate, 592L, blockMs)
                assertEquals("$rate Hz, $blockMs ms blocks: $beats", 8, beats.size)
                beats.forEachIndexed { i, at ->
                    assertTrue("$rate Hz, beat $i at $at ms", abs(at - i * 500L) <= 25)
                }
            }
        }
    }

    /** One second of a [hz] tone, half of it heard. */
    private fun bassOf(hz: Double, rate: Int = 48_000): List<Float> {
        val heard = HeardSpectrum()
        val samples = FloatArray(rate) { (0.5 * sin(2 * PI * hz * it / rate)).toFloat() }
        heard.observe(samples, 1, rate, rate, 0L)
        return (300..900 step 7).map {
            heard.heardAt(it * 1000L, 0L)
            heard.readBass(0L)
        }
    }

    @Test
    fun `a held bass note is steady and a high one is no bass`() {
        for (hz in listOf(41.0, 60.0, 90.0)) {
            val levels = bassOf(hz)
            assertTrue("$hz Hz: ${levels.min()}..${levels.max()}", levels.min() > 0.6f && levels.max() - levels.min() < 0.05f)
        }
        assertTrue(bassOf(2_000.0).max() < 0.05f)
    }

    @Test
    fun `nothing is known before playback starts, after a flush, or once the position goes stale`() {
        val heard = HeardSpectrum()
        val bands = FloatArray(HeardSpectrum.BAND_COUNT)
        val second = FloatArray(48_000) { kicks(it.toLong(), 48_000) }
        heard.observe(second, 1, 48_000, 48_000, 10_000_000L)
        assertFalse("Queued but not playing", heard.read(bands, 0L))
        heard.heardAt(10_500_000L, 0L)
        assertTrue(heard.read(bands, 0L))
        assertTrue(bands.any { it > 0f })
        assertFalse("Playback stopped reporting", heard.read(bands, 1_000_000_000L))
        heard.heardAt(9_000_000L, 0L)
        assertFalse("Before anything analysed", heard.read(bands, 0L))
        heard.heardAt(12_000_000L, 0L)
        assertFalse("After everything analysed", heard.read(bands, 0L))
        heard.heardAt(10_500_000L, 0L)
        heard.clear()
        assertEquals(-1f, heard.readBass(0L), 0f)
        heard.heardAt(10_500_000L, 0L)
        assertEquals("The queue was dropped", -1f, heard.readBass(0L), 0f)
    }

    // ---- Through the normal output ----------------------------------------------------------

    private fun outputWith(heard: HeardSpectrum, delegate: AudioSink, audible: Boolean) = PrecisionAudioSink(
        delegate = delegate,
        dspChain = DspChain(),
        enableFloatOutput = false,
        isAudible = { audible },
        heard = heard,
    ).apply {
        configure(
            AudioSink.AudioSinkConfig.Builder(
                Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(C.ENCODING_PCM_16BIT)
                    .setChannelCount(2).setSampleRate(48_000).build(),
            ).build(),
        )
    }

    private fun PrecisionAudioSink.playKicks(startUs: Long) {
        for (block in 0 until 50) {
            val buffer = ByteBuffer.allocate(960 * 4).order(ByteOrder.nativeOrder())
            for (i in 0 until 960) {
                val sample = (kicks(block * 960L + i, 48_000) * 32767).toInt().toShort()
                buffer.putShort(sample).putShort(sample)
            }
            buffer.flip()
            assertTrue(handleBuffer(buffer, startUs + block * 20_000L, 1))
        }
    }

    @Test
    fun `the normal output reports what its position says is audible`() {
        PosterSpectrumTap.active = true
        val heard = HeardSpectrum()
        val delegate = PrecisionAudioSinkTest.FakeAudioSink()
        val sink = outputWith(heard, delegate, audible = true)
        sink.playKicks(startUs = 1_000_000L)
        assertEquals(-1f, PosterSpectrumTap.readBass(), 0f)

        delegate.positionUs = 1_020_000L
        sink.getCurrentPositionUs(false)
        assertSame(heard, PosterSpectrumTap.audible)
        val onTheBeat = PosterSpectrumTap.readBass()
        delegate.positionUs = 1_400_000L
        sink.getCurrentPositionUs(false)
        val between = PosterSpectrumTap.readBass()
        assertTrue("On the beat $onTheBeat, between beats $between", onTheBeat > between + 0.4f && between >= 0f)

        sink.flush()
        assertEquals(-1f, PosterSpectrumTap.readBass(), 0f)
    }

    @Test
    fun `an output nobody hears stays out of the way, and nothing is analysed unobserved`() {
        PosterSpectrumTap.active = true
        val delegate = PrecisionAudioSinkTest.FakeAudioSink().apply { positionUs = 1_020_000L }
        outputWith(HeardSpectrum(), delegate, audible = false).apply { playKicks(1_000_000L) }.getCurrentPositionUs(false)
        assertNull(PosterSpectrumTap.audible)

        PosterSpectrumTap.active = false
        val heard = HeardSpectrum()
        outputWith(heard, delegate, audible = true).apply { playKicks(1_000_000L) }.getCurrentPositionUs(false)
        assertEquals(-1f, heard.readBass(), 0f)
    }
}
