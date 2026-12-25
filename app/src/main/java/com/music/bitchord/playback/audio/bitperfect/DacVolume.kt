/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.playback.audio.bitperfect

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Immutable snapshot of a USB DAC's hardware Feature Unit volume control. */
internal data class HardwareVolumeSnapshot(
    val available: Boolean = false,
    val minDb: Double = 0.0,
    val maxDb: Double = 0.0,
    val stepDb: Double = 0.0,
    val currentDb: Double = 0.0,
    val restoreLimitDb: Double = 0.0,
    val hasMute: Boolean = false,
    val muted: Boolean = false,
)

/**
 * The DAC's hardware volume as one 0..1 level, for everything that is not a
 * settings slider in dB: the player's volume bar, the volume keys, the
 * system's remote-volume panel and the volume HUD.
 *
 * While direct USB output is open this *is* the app's volume: Android's
 * music stream no longer reaches the DAC, and nothing upstream may scale a
 * sample. [level] is null whenever there is no such DAC, and every caller
 * falls back to the system volume then.
 *
 * Mornye maps its slider linearly across the DAC's whole dB range. Many DACs
 * reach -127 dB, which leaves the bottom half of that travel inaudible, so
 * here the travel starts at [FLOOR_DB] and only its very bottom is the DAC's
 * minimum. dB is already logarithmic, so the rest stays linear in dB.
 *
 * The level moves the moment it is asked to, and is corrected to what the
 * DAC actually settled on (it rounds down to its own steps) once the control
 * transfer has been read back.
 */
internal object DacVolume {

    /** Key presses from silent to full (5% per step). */
    const val STEPS = 20

    private const val STEP = 0.05f
    private const val FLOOR_DB = -80.0

    private val _level = MutableStateFlow<Float?>(null)
    val level: StateFlow<Float?> = _level.asStateFlow()

    private val _softwareLevel = MutableStateFlow<Float?>(null)
    val softwareLevel = _softwareLevel.asStateFlow()

    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()

    @Synchronized
    internal fun onSoftwareLevel(value: Float?) {
        _softwareLevel.value = value
        if (value != null) _muted.value = false
        if (value != null || snapshot == null) _level.value = value
    }

    private var snapshot: HardwareVolumeSnapshot? = null

    /** Called by [BitPerfectOutput] whenever the DAC reports its volume, or stops having one. */
    @Synchronized
    internal fun onSnapshot(value: HardwareVolumeSnapshot?) {
        snapshot = value
        _level.value = value?.takeIf { it.available }?.let(::fractionOf)
        _muted.value = value?.takeIf { it.available && it.hasMute }?.muted == true
    }

    /** True when an open Direct USB DAC exposes a writable hardware mute control. */
    @Synchronized
    fun canMute(): Boolean =
        _softwareLevel.value == null && snapshot?.let { it.available && it.hasMute } == true

    /** Mutes or unmutes the active Direct USB DAC hardware Feature Unit when supported. */
    @Synchronized
    fun setMuted(muted: Boolean) {
        if (!canMute()) return
        _muted.value = muted
        BitPerfectOutput.setHardwareMute(muted)
    }

    /** Sets the DAC to [fraction] of its travel. */
    @Synchronized
    fun set(fraction: Float) = applyLevel(fraction, unmuteIfPositive = true)

    @Synchronized
    private fun applyLevel(fraction: Float, unmuteIfPositive: Boolean) {
        val target = fraction.coerceIn(0f, 1f)
        if (_softwareLevel.value != null) {
            BitPerfectOutput.setSoftwareVolume(target)
            onSoftwareLevel(target)
            return
        }
        val volume = snapshot?.takeIf { it.available } ?: return
        _level.value = target
        // Queue the target level before unmuting so a muted DAC never bursts briefly at a louder old level.
        BitPerfectOutput.setHardwareVolume(dbOf(volume, target))
        if (unmuteIfPositive && target > 0f && _muted.value && canMute()) {
            setMuted(false)
        }
    }

    /**
     * One key press up (+1) or down (-1). Returns false when the level was
     * already at that end, which is what the HUD stretches against.
     */
    @Synchronized
    fun step(direction: Int): Boolean {
        val current = _level.value ?: return false
        val rawNext = (current + direction * STEP).coerceIn(0f, 1f)
        var next = (Math.round(rawNext * 100f) / 100f).coerceIn(0f, 1f)
        if (_softwareLevel.value == null) {
            val volume = snapshot?.takeIf { it.available } ?: return false
            if (direction > 0 && volume.stepDb > 0.0) {
                val targetDb = dbOf(volume, next)
                val minStepDb = minOf(volume.maxDb, volume.currentDb + volume.stepDb)
                if (targetDb < minStepDb) {
                    next = fractionOf(volume.copy(currentDb = minStepDb))
                }
            }
        }
        if (next == current) {
            if (direction > 0 && _softwareLevel.value == null && _muted.value && canMute()) {
                setMuted(false)
                return true
            }
            return false
        }
        applyLevel(next, unmuteIfPositive = direction > 0)
        return true
    }

    internal fun fractionOf(volume: HardwareVolumeSnapshot): Float {
        val floor = maxOf(volume.minDb, FLOOR_DB)
        if (volume.maxDb <= floor || volume.currentDb <= floor) return 0f
        return ((volume.currentDb - floor) / (volume.maxDb - floor)).toFloat().coerceIn(0f, 1f)
    }

    internal fun dbOf(volume: HardwareVolumeSnapshot, fraction: Float): Double {
        if (fraction <= 0f) return volume.minDb
        val floor = maxOf(volume.minDb, FLOOR_DB)
        return floor + fraction * (volume.maxDb - floor)
    }
}
