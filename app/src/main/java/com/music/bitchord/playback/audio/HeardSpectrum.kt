package com.music.bitchord.playback.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The spectrum of what one audio output is playing, kept by its place in the stream so it can be read back at the
 * moment the listener hears it.
 *
 * Audio is analysed as it is handed to the output, which is well before it is heard: half a second of it waits in the
 * AudioTrack alone, and the speaker, DAC or Bluetooth link adds its own delay. So [observe] files a reading for every
 * [HOP_SECONDS] of audio under its stream time, [heardAt] notes the position the output reports as audible (the clock
 * the lyrics follow, which already counts the device's delay), and [read] answers with the reading for that position.
 *
 * [observe], [heardAt] and [clear] belong to the playback thread; the reads may come from any thread. Never changes a
 * sample and allocates nothing after construction.
 */
class HeardSpectrum {
    // ---- Analysis, playback thread only ----------------------------------------------------

    private val ring = FloatArray(FFT_SIZE)
    private var ringPos = 0
    private val real = FloatArray(FFT_SIZE)
    private val imag = FloatArray(FFT_SIZE)
    private var framesInHop = 0
    private var bassPeak = 0f

    private var configuredRate = 0
    private var hopFrames = 0
    private val loBins = IntArray(BAND_COUNT)
    private val hiBins = IntArray(BAND_COUNT)

    // The bass low-pass (a Butterworth biquad): its coefficients and state.
    private var b0 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var z1 = 0.0
    private var z2 = 0.0

    // ---- Readings by stream time, guarded by [lock] ----------------------------------------

    private val lock = Any()
    private val times = LongArray(HISTORY)
    private val bass = FloatArray(HISTORY)
    private val bands = FloatArray(HISTORY * BAND_COUNT)
    private var next = 0
    private var count = 0
    private var positionUs = 0L
    private var positionNs = NO_POSITION

    /** Analyses [frames] interleaved frames whose first one plays at [timeUs]. */
    fun observe(samples: FloatArray, channelCount: Int, frames: Int, sampleRate: Int, timeUs: Long) {
        if (frames <= 0 || channelCount <= 0 || sampleRate <= 0) return
        if (sampleRate != configuredRate) configure(sampleRate)
        var index = 0
        for (frame in 0 until frames) {
            var sum = 0f
            for (channel in 0 until channelCount) sum += samples[index++]
            val mono = sum / channelCount
            ring[ringPos] = mono
            ringPos = (ringPos + 1) and (FFT_SIZE - 1)

            val low = b0 * mono + z1
            z1 = 2.0 * b0 * mono - a1 * low + z2
            z2 = b0 * mono - a2 * low
            val level = abs(low).toFloat()
            if (level > bassPeak) bassPeak = level

            if (++framesInHop >= hopFrames) {
                // Filed under where the hop starts: drawing the frame takes about as long as the hop lasts.
                file(timeUs + (frame + 1L - hopFrames) * 1_000_000L / sampleRate)
                framesInHop = 0
                bassPeak = 0f
            }
        }
    }

    /** The output is playing [streamUs] right now, on [observe]'s timeline. */
    fun heardAt(streamUs: Long, nowNs: Long = System.nanoTime()) = synchronized(lock) {
        positionUs = streamUs
        positionNs = nowNs
    }

    /** Drops everything: the stream was flushed, so what was queued will never be heard. */
    fun clear() {
        ring.fill(0f)
        framesInHop = 0
        bassPeak = 0f
        z1 = 0.0
        z2 = 0.0
        synchronized(lock) {
            next = 0
            count = 0
            positionNs = NO_POSITION
        }
    }

    /** Copies the bands being heard into [out]; false when nothing is known about this moment. */
    fun read(out: FloatArray, nowNs: Long = System.nanoTime()): Boolean = synchronized(lock) {
        val slot = heardSlot(nowNs)
        if (slot < 0) return false
        System.arraycopy(bands, slot * BAND_COUNT, out, 0, minOf(out.size, BAND_COUNT))
        true
    }

    /** The bass being heard, 0..1, or -1 when nothing is known about this moment. */
    fun readBass(nowNs: Long = System.nanoTime()): Float = synchronized(lock) {
        val slot = heardSlot(nowNs)
        if (slot < 0) -1f else bass[slot]
    }

    /** The mean level of bands [from]..[to] being heard, or -1 when nothing is known about this moment. */
    fun readMean(from: Int, to: Int, nowNs: Long = System.nanoTime()): Float = synchronized(lock) {
        val slot = heardSlot(nowNs)
        if (slot < 0) return -1f
        var sum = 0f
        for (band in from..to) sum += bands[slot * BAND_COUNT + band]
        (sum / (to - from + 1)).coerceIn(0f, 1f)
    }

    /** The slot holding the reading for the moment being heard, or -1. */
    private fun heardSlot(nowNs: Long): Int {
        if (positionNs == NO_POSITION) return -1
        val sinceUs = (nowNs - positionNs) / 1_000
        if (sinceUs > POSITION_STALE_US) return -1
        // The position arrives every few milliseconds; between two of them playback simply runs on.
        val heardUs = positionUs + sinceUs.coerceIn(0L, MAX_RUN_ON_US)
        for (back in 1..count) {
            val slot = (next - back + HISTORY) % HISTORY
            if (times[slot] <= heardUs) return if (heardUs - times[slot] <= READING_LASTS_US) slot else -1
        }
        return -1
    }

    private fun file(timeUs: Long) {
        for (i in 0 until FFT_SIZE) {
            real[i] = ring[(ringPos + i) and (FFT_SIZE - 1)] * HANN[i]
            imag[i] = 0f
        }
        fft512(real, imag)
        synchronized(lock) {
            // A timeline that steps back (audio replayed on another output) makes the later readings void.
            if (count > 0 && timeUs <= times[(next - 1 + HISTORY) % HISTORY]) count = 0
            times[next] = timeUs
            bass[next] = loudness(bassPeak)
            for (band in 0 until BAND_COUNT) {
                var peak = 0f
                for (bin in loBins[band]..hiBins[band]) {
                    val magnitude = sqrt(real[bin] * real[bin] + imag[bin] * imag[bin]) * FFT_NORM
                    if (magnitude > peak) peak = magnitude
                }
                bands[next * BAND_COUNT + band] = loudness(peak * BAND_LIFTS[band])
            }
            next = (next + 1) % HISTORY
            if (count < HISTORY) count++
        }
    }

    private fun configure(sampleRate: Int) {
        configuredRate = sampleRate
        hopFrames = (sampleRate * HOP_SECONDS).toInt().coerceAtLeast(1)
        framesInHop = 0
        bassPeak = 0f
        z1 = 0.0
        z2 = 0.0
        val w = 2.0 * PI * BASS_HZ / sampleRate
        val alpha = sin(w) / sqrt(2.0)
        b0 = (1.0 - cos(w)) / 2.0 / (1.0 + alpha)
        a1 = -2.0 * cos(w) / (1.0 + alpha)
        a2 = (1.0 - alpha) / (1.0 + alpha)

        val nyquist = sampleRate * 0.5f
        val minHz = 45f
        val maxHz = minOf(14_000f, nyquist * 0.92f).coerceAtLeast(minHz * 2f)
        val ratio = (maxHz / minHz).toDouble()
        val half = FFT_SIZE / 2
        for (band in 0 until BAND_COUNT) {
            val loHz = minHz * ratio.pow(band.toDouble() / BAND_COUNT).toFloat()
            val hiHz = minHz * ratio.pow((band + 1).toDouble() / BAND_COUNT).toFloat()
            loBins[band] = ((loHz / nyquist) * half).toInt().coerceIn(1, half - 1)
            hiBins[band] = ((hiHz / nyquist) * half).toInt().coerceIn(loBins[band], half - 1)
        }
    }

    private fun fft512(re: FloatArray, im: FloatArray) {
        val n = FFT_SIZE
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val halfLen = len shr 1
            val ang = (-2.0 * PI / len)
            val wLenR = cos(ang).toFloat()
            val wLenI = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var wR = 1f
                var wI = 0f
                for (k in 0 until halfLen) {
                    val uR = re[i + k]
                    val uI = im[i + k]
                    val vR = re[i + k + halfLen] * wR - im[i + k + halfLen] * wI
                    val vI = re[i + k + halfLen] * wI + im[i + k + halfLen] * wR
                    re[i + k] = uR + vR
                    im[i + k] = uI + vI
                    re[i + k + halfLen] = uR - vR
                    im[i + k + halfLen] = uI - vI
                    val nextWR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextWR
                }
                i += len
            }
            len = len shl 1
        }
    }

    companion object {
        const val BAND_COUNT = 24
        private const val FFT_SIZE = 512
        private const val FFT_NORM = 1f / (FFT_SIZE * 0.25f)

        /** How much audio one reading covers. At least one swing of any audible bass note peaks within it. */
        private const val HOP_SECONDS = 0.02

        /** Over five seconds of readings: more than any output holds back. */
        private const val HISTORY = 256

        private const val BASS_HZ = 120.0
        private const val NO_POSITION = Long.MIN_VALUE
        private const val MAX_RUN_ON_US = 200_000L
        private const val POSITION_STALE_US = 400_000L

        /** A reading further back than this belongs to another passage: the readings since are missing. */
        private const val READING_LASTS_US = 100_000L

        private val HANN = FloatArray(FFT_SIZE) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))).toFloat()
        }

        // A slight treble lift, so the upper bands stay lively.
        private val BAND_LIFTS = FloatArray(BAND_COUNT) { band -> 1f + (band.toFloat() / BAND_COUNT) * 0.85f }
        private val INV_LN_19 = 1f / ln(19f)

        /** Perceptual, dB-like compression of a sample peak into 0..1. */
        private fun loudness(peak: Float): Float = (ln(1f + peak * 18f) * INV_LN_19).coerceIn(0f, 1f)
    }
}
