package com.music.bitchord.playback.output

import com.music.bitchord.playback.AudioRouting

/**
 * Physically disconnecting ANY external output (USB DAC, wired headphones, or
 * Bluetooth) pauses playback immediately instead of spilling onto the phone
 * speaker or next route. Switching routes while the prior device is still
 * attached continues playback normally.
 */
internal class BluetoothLossGuard(
    /** Whether Android or USB host still lists an output of [kind]. */
    private val outputListed: (AudioRouting.Kind) -> Boolean,
    private val pause: () -> Unit,
) {
    /** The external output last applied, which a removal replaces before it is noticed. */
    private var heardExternal: AudioRouting.Kind? = null

    fun onRoute(isBluetooth: Boolean) =
        onRouteKind(if (isBluetooth) AudioRouting.Kind.BLUETOOTH else AudioRouting.Kind.PHONE)

    fun onRouteKind(kind: AudioRouting.Kind) {
        val previous = heardExternal
        val nextExternal = kind.takeIf(::isExternal)
        if (previous != null && previous != nextExternal && !outputListed(previous)) {
            pause()
        }
        heardExternal = nextExternal
    }

    /** [onExternal] says whether the current output is external, asked only if needed. */
    fun onBecomingNoisy(
        usbClaimInFlight: Boolean = false,
        onExternal: () -> Boolean,
    ) {
        if (usbClaimInFlight && heardExternal == AudioRouting.Kind.USB) return
        if (heardExternal != null || onExternal()) {
            heardExternal = null
            pause()
        }
    }

    /** Clears the remembered external route without pausing (used for intentional settings overrides). */
    fun resetExternal() {
        heardExternal = null
    }

    /** Called when an active Direct USB DAC physically detaches (Android never sends BECOMING_NOISY). */
    fun onDirectUsbDetached() {
        heardExternal = null
        pause()
    }

    companion object {
        fun isExternal(kind: AudioRouting.Kind?): Boolean =
            kind == AudioRouting.Kind.BLUETOOTH ||
                kind == AudioRouting.Kind.USB ||
                kind == AudioRouting.Kind.WIRED
    }
}
