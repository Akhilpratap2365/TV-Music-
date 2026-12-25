/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.playback.audio

import android.content.res.Configuration
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.os.Build
import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.data.settings.OutputPcmMode
import com.music.bitchord.data.settings.WiredHiResDriver
import com.music.bitchord.playback.AudioOutputPolicy
import com.music.bitchord.playback.AudioRouting

/**
 * Single source of truth for resolving the active audio output path across all
 * supported hardware endpoints (Android 14+ USB, Direct USB, DAP built-in Hi-Res,
 * standard wired headphones, Bluetooth LDAC/AAC, HDMI, and phone speaker).
 *
 * Pure and stateless by design so every hardware combination is directly unit-testable.
 */
internal object AudioPathPlanner {

    /**
     * True when Android Auto projection is active (car UI mode paired with an
     * Android Auto companion controller, a remote-submix capture output, or a
     * wired USB Accessory connection) and should keep the standard 16-bit mixer
     * path. Gating on [Configuration.UI_MODE_TYPE_CAR] guarantees a lingering
     * background `gearhead` controller never locks out home USB DACs after
     * leaving the car, and preserves USB DAC playback on standalone car head
     * units without phone projection.
     */
    fun isCarProjectionRoute(
        uiModeType: Int,
        outputDeviceTypes: Collection<Int>,
        autoCompanionConnected: Boolean = false,
    ): Boolean =
        uiModeType == Configuration.UI_MODE_TYPE_CAR &&
            (autoCompanionConnected ||
                AudioDeviceInfo.TYPE_REMOTE_SUBMIX in outputDeviceTypes ||
                AudioDeviceInfo.TYPE_USB_ACCESSORY in outputDeviceTypes)

    /**
     * Resolves the effective [BitPerfectMode] for the active hardware and user settings.
     *
     * Rules:
     * - On Android 14+, selecting [BitPerfectMode.USB_ANDROID] never silently hijacks
     *   exclusive [BitPerfectMode.USB_DIRECT], preserving browsing and other-app audio.
     * - On wired / DAP headphone jacks, automatically engages [BitPerfectMode.DAP_EXCLUSIVE]
     *   when [wiredHiResDriver] is [WiredHiResDriver.AUTO] and no USB DAC is routed.
     * - Selecting [WiredHiResDriver.STANDARD_AUDIO_TRACK] bypasses exclusive/direct
     *   and stays on the standard AudioTrack route with full 32-bit float precision.
     */
    fun resolveEffectiveBitPerfectMode(
        configuredMode: BitPerfectMode,
        wiredHiResDriver: WiredHiResDriver,
        selectedOutputKind: AudioRouting.Kind?,
        hasUsbDirectDevice: Boolean,
        hasAndroidUsbDevice: Boolean,
        hasWiredHiResDevice: Boolean,
        hasBluetoothOutput: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT,
        newestOutputKind: AudioRouting.Kind? = null,
        isCarProjection: Boolean = false,
        remoteSpeakerActive: Boolean = false,
    ): BitPerfectMode {
        if (configuredMode == BitPerfectMode.OFF || isCarProjection || remoteSpeakerActive) {
            return BitPerfectMode.OFF
        }
        val usbDriver = if (configuredMode == BitPerfectMode.USB_ANDROID && sdkInt >= 34) {
            BitPerfectMode.USB_ANDROID
        } else {
            BitPerfectMode.USB_DIRECT
        }
        val usbAttached = when (usbDriver) {
            BitPerfectMode.USB_DIRECT -> hasUsbDirectDevice
            BitPerfectMode.USB_ANDROID -> hasAndroidUsbDevice
            else -> false
        }
        val wiredBitPerfectAllowed = hasWiredHiResDevice && when (wiredHiResDriver) {
            WiredHiResDriver.AUTO -> sdkInt >= 27
            WiredHiResDriver.DIRECT_PCM -> sdkInt >= 29
            WiredHiResDriver.STANDARD_AUDIO_TRACK -> false
        }

        // A picked output wins, then the newest connection.
        val targetKind = selectedOutputKind ?: newestOutputKind
        if (targetKind != null) {
            return when (targetKind) {
                AudioRouting.Kind.USB -> if (usbAttached) usbDriver else BitPerfectMode.OFF
                AudioRouting.Kind.WIRED ->
                    if (wiredBitPerfectAllowed) BitPerfectMode.DAP_EXCLUSIVE else BitPerfectMode.OFF
                else -> BitPerfectMode.OFF
            }
        }
        // Connection order unknown: a USB DAC keeps priority.
        if (usbAttached) {
            return usbDriver
        }
        if (wiredBitPerfectAllowed && !hasBluetoothOutput) {
            return BitPerfectMode.DAP_EXCLUSIVE
        }
        return BitPerfectMode.OFF
    }

    /**
     * Resolves whether the standard AudioTrack + DSP route should open a 32-bit float
     * track (preserving 24-bit / 32-bit float audio up to 384 kHz end-to-end).
     */
    fun shouldEnableFloatOutput(
        requestedMode: OutputPcmMode,
        routeKind: AudioRouting.Kind,
        advertisedEncodings: IntArray,
        directFloatSupported: Boolean,
        directPcm24Or32Supported: Boolean,
        bluetoothCodecBitDepth: Int?,
        isDedicatedDap: Boolean = false,
        usbHiddenFallback: Boolean = false,
    ): Boolean {
        val isExternalWiredOrUsb = routeKind == AudioRouting.Kind.USB ||
            routeKind == AudioRouting.Kind.WIRED ||
            routeKind == AudioRouting.Kind.HDMI
        val wildcardHiRes = advertisedEncodings.isEmpty() &&
            (isDedicatedDap || routeKind == AudioRouting.Kind.USB)
        val advertisesHiRes = AudioFormat.ENCODING_PCM_FLOAT in advertisedEncodings ||
            usbHiddenFallback ||
            wildcardHiRes ||
            (isExternalWiredOrUsb &&
                (AudioFormat.ENCODING_PCM_24BIT_PACKED in advertisedEncodings ||
                    AudioFormat.ENCODING_PCM_32BIT in advertisedEncodings)) ||
            (isDedicatedDap && routeKind == AudioRouting.Kind.WIRED) ||
            (requestedMode == OutputPcmMode.FLOAT_32 && routeKind == AudioRouting.Kind.WIRED)
        val directHiResSupported = directFloatSupported ||
            (isExternalWiredOrUsb && directPcm24Or32Supported)
        return AudioOutputPolicy.shouldUseFloatOutput(
            requestedMode = requestedMode,
            routeKind = routeKind,
            advertisesPcmFloat = advertisesHiRes || directHiResSupported,
            bluetoothCodecBitDepth = bluetoothCodecBitDepth,
        )
    }
}
