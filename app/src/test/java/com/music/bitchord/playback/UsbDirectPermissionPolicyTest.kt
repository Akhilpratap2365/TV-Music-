package com.music.bitchord.playback

import com.music.bitchord.playback.audio.bitperfect.usb.UsbDirectDevices
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbDirectPermissionPolicyTest {

    @Test
    fun shouldRequestPermission_suppressesDuplicateFromSameSurfaceWithinWindow() {
        assertFalse(
            UsbDirectDevices.shouldRequestPermission(
                deviceId = 10,
                hasPermission = false,
                declinedIds = emptySet(),
                requestedDeviceId = 10,
                requestedAtMs = 1_000L,
                requestedFromForeground = true,
                callerIsForeground = true,
                nowMs = 5_000L,
                force = false,
            ),
        )
    }

    @Test
    fun shouldRequestPermission_allowsForegroundToSupersedeStalledBackgroundRequest() {
        assertTrue(
            UsbDirectDevices.shouldRequestPermission(
                deviceId = 10,
                hasPermission = false,
                declinedIds = emptySet(),
                requestedDeviceId = 10,
                requestedAtMs = 1_000L,
                requestedFromForeground = false,
                callerIsForeground = true,
                nowMs = 2_000L,
                force = false,
            ),
        )
    }

    @Test
    fun shouldRequestPermission_expiresStaleBackgroundRequestButNotActiveForegroundDialog() {
        assertTrue(
            UsbDirectDevices.shouldRequestPermission(
                deviceId = 10,
                hasPermission = false,
                declinedIds = emptySet(),
                requestedDeviceId = 10,
                requestedAtMs = 1_000L,
                requestedFromForeground = false,
                callerIsForeground = false,
                nowMs = 1_000L + UsbDirectDevices.REQUEST_STALE_MS,
                force = false,
            ),
        )
        assertFalse(
            UsbDirectDevices.shouldRequestPermission(
                deviceId = 10,
                hasPermission = false,
                declinedIds = emptySet(),
                requestedDeviceId = 10,
                requestedAtMs = 1_000L,
                requestedFromForeground = true,
                callerIsForeground = true,
                nowMs = 1_000L + UsbDirectDevices.REQUEST_STALE_MS + 60_000L,
                force = false,
            ),
        )
    }

    @Test
    fun shouldRequestPermission_forceOverridesDeclinedAndInFlight() {
        assertTrue(
            UsbDirectDevices.shouldRequestPermission(
                deviceId = 10,
                hasPermission = false,
                declinedIds = setOf(10),
                requestedDeviceId = 10,
                requestedAtMs = 1_000L,
                requestedFromForeground = true,
                callerIsForeground = true,
                nowMs = 1_500L,
                force = true,
            ),
        )
    }

    @Test
    fun shouldRequestPermission_newDeviceIdPromptsImmediatelyOnHotSwap() {
        assertTrue(
            UsbDirectDevices.shouldRequestPermission(
                deviceId = 22,
                hasPermission = false,
                declinedIds = setOf(10),
                requestedDeviceId = 10,
                requestedAtMs = 1_000L,
                requestedFromForeground = true,
                callerIsForeground = false,
                nowMs = 1_500L,
                force = false,
            ),
        )
    }

    @Test
    fun shouldRequestPermission_returnsFalseWhenAlreadyGranted() {
        assertFalse(
            UsbDirectDevices.shouldRequestPermission(
                deviceId = 10,
                hasPermission = true,
                declinedIds = emptySet(),
                requestedDeviceId = null,
                requestedAtMs = 0L,
                requestedFromForeground = false,
                callerIsForeground = true,
                nowMs = 5_000L,
                force = true,
            ),
        )
    }
}
