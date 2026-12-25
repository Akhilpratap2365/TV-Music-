package com.music.bitchord.playback.audio.bitperfect

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock

/**
 * The volume, as the watch turns it.
 *
 * Android's own media volume wherever the phone lets an app move it. Some
 * phones (vivo) drop every such request without a word, so there ReChord plays
 * itself quieter instead, through the gain [BitPerfectRoutingSink] already puts
 * on its normal output. That can only take away: the phone's own level is the
 * loudest it goes. A bit-perfect stream is never scaled.
 */
internal object PhoneVolume {

    private val reduction = VolumeReduction()

    /** The share of the signal normal output lets through; 1 unless reducing. */
    val gain: Float get() = reduction.gain

    /** False while the stream being written is an exclusive one, which no gain reaches. */
    @Volatile var scalable = true

    /** What is heard, in the phone's own steps. */
    fun level(audio: AudioManager): Int = reduction.level(audio.read())

    /** Moves the volume by [steps]. Blocks briefly: never on the main thread. */
    @Synchronized
    fun nudge(context: Context, steps: Int) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val from = audio.read()
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val wanted = (reduction.level(from) + steps).coerceIn(0, max)
        // Back up to where the phone is: nothing left to take away.
        if (wanted == from) return reduction.release()
        // Asked every time, refused before or not: a phone that has changed its mind wins.
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, wanted, 0) }
        var waited = 0L
        while (!refuses && audio.read() == from && waited < TAKES_MS) {
            SystemClock.sleep(POLL_MS)
            waited += POLL_MS
        }
        val now = audio.read()
        refuses = now == from
        if (refuses && scalable) reduction.hold(wanted, now, max) else reduction.onVolume(now)
    }

    /** The phone's own keys or slider moved its level. */
    fun onPhoneVolume(level: Int) = reduction.onVolume(level)

    /** Playback is over: the next one starts at the phone's own level. */
    fun release() = reduction.release()

    @Volatile private var refuses = false

    private fun AudioManager.read() = getStreamVolume(AudioManager.STREAM_MUSIC)

    private const val TAKES_MS = 100L
    private const val POLL_MS = 10L
}

/** How far below the phone's level ReChord holds itself. Pure, so it can be tested. */
internal class VolumeReduction {
    private var target: Int? = null
    private var seen = 0
    private var max = 1

    @Volatile var gain = 1f
        private set

    @Synchronized
    fun level(phone: Int): Int = target?.coerceAtMost(phone) ?: phone

    /** Plays as though the phone were at [wanted], while it stays at [phone]. */
    @Synchronized
    fun hold(wanted: Int, phone: Int, max: Int) {
        if (wanted >= phone) return release()
        this.max = max
        seen = phone
        target = wanted.coerceAtLeast(0)
        gain = MediaVolumeGuard.gainFor(phone, wanted.coerceAtLeast(0), max, null, null)
    }

    /**
     * The phone's level moved. A key press carries the reduction along with it,
     * so louder is louder and quieter is quieter. Anything larger is a level
     * somebody chose, on the slider or by changing output, and is taken as is.
     */
    @Synchronized
    fun onVolume(phone: Int) {
        val held = target ?: return
        val moved = phone - seen
        if (moved == 0) return
        if (phone <= held || moved !in -KEY_STEPS..KEY_STEPS) return release()
        hold(held + moved, phone, max)
    }

    @Synchronized
    fun release() {
        target = null
        gain = 1f
    }

    private companion object {
        /** Two presses can land in one report. */
        const val KEY_STEPS = 2
    }
}
