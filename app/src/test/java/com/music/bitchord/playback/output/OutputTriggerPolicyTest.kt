package com.music.bitchord.playback.output

import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.playback.AudioRouting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputTriggerPolicyTest {
    private val modes = BitPerfectMode.entries

    @Test
    fun onlyADirectUsbHandoffOfUsbOutputsIsFolded() {
        for (mode in modes) {
            assertFalse(OutputTriggerPolicy.foldsUsbHandoff(onlyUsb = false, mode, handbackRecent = true))
            assertTrue(OutputTriggerPolicy.foldsUsbHandoff(onlyUsb = true, mode, handbackRecent = true))
            assertEquals(
                mode == BitPerfectMode.USB_DIRECT,
                OutputTriggerPolicy.foldsUsbHandoff(onlyUsb = true, mode, handbackRecent = false),
            )
        }
    }

    @Test
    fun aDacListedWhileNothingExclusivePlaysIsAnArrivalNotAHandoff() {
        for (mode in modes) {
            assertFalse(
                OutputTriggerPolicy.foldsUsbHandoff(
                    onlyUsb = true, mode, handbackRecent = false, exclusivePlaying = false,
                ),
            )
            // Right after Direct USB let go, Android listing the DAC is still the handoff.
            assertTrue(
                OutputTriggerPolicy.foldsUsbHandoff(
                    onlyUsb = true, mode, handbackRecent = true, exclusivePlaying = false,
                ),
            )
        }
    }

    @Test
    fun playersAreRebuiltOnlyWithBitPerfectOn() {
        for (mode in modes) {
            val on = mode != BitPerfectMode.OFF
            assertEquals(on, OutputTriggerPolicy.rebuildsForDevices(mode, anyExclusiveCapable = true))
            assertFalse(OutputTriggerPolicy.rebuildsForDevices(mode, anyExclusiveCapable = false))
            assertEquals(on, OutputTriggerPolicy.rebuildsForSelection(mode))
        }
    }

    @Test
    fun aHeldDacIgnoresItsOwnRemovalAndAPickThatKeepsIt() {
        assertTrue(OutputTriggerPolicy.ignoresRemoval(directHeld = true, onlyUsb = true))
        assertFalse(OutputTriggerPolicy.ignoresRemoval(directHeld = true, onlyUsb = false))
        assertFalse(OutputTriggerPolicy.ignoresRemoval(directHeld = false, onlyUsb = true))
        assertFalse(OutputTriggerPolicy.appliesPick(directHeld = true, targetsDirect = true))
        assertTrue(OutputTriggerPolicy.appliesPick(directHeld = true, targetsDirect = false))
        assertTrue(OutputTriggerPolicy.appliesPick(directHeld = false, targetsDirect = true))
    }

    @Test
    fun removingAnOutputThatPlayedNoPartKeepsThePlayers() {
        fun leaves(
            removed: Int = 9, removedUsb: Boolean = false, applied: Int? = 4, active: Int? = 4,
            held: Boolean = false, targets: Boolean = false, modeChanged: Boolean = false,
        ) = OutputTriggerPolicy.removalLeavesOutput(
            listOf(removed), removedUsb, applied, active, held, targets, modeChanged,
        )

        assertTrue(leaves())
        assertFalse(leaves(removed = 4))
        assertFalse(leaves(active = 2))
        assertFalse(leaves(applied = null, active = null))
        assertFalse(leaves(modeChanged = true))
        // A held DAC is not listed by Android, so only its own choice matters.
        assertTrue(leaves(applied = 9, active = 2, held = true, targets = true))
        assertFalse(leaves(held = true, targets = false))
        assertFalse(leaves(removedUsb = true, held = true, targets = true))
    }

    private var listed = true
    private var pauses = 0
    private val guard = BluetoothLossGuard(
        outputListed = { it == AudioRouting.Kind.BLUETOOTH && listed },
    ) { pauses++ }

    @Test
    fun losingTheHeardBluetoothOutputPausesOnce() {
        guard.onRoute(isBluetooth = true)
        listed = false
        guard.onRoute(isBluetooth = false)
        guard.onRoute(isBluetooth = false)
        assertEquals(1, pauses)
    }

    @Test
    fun movingOffBluetoothThatIsStillThereDoesNotPause() {
        guard.onRoute(isBluetooth = true)
        guard.onRoute(isBluetooth = false)
        guard.onBecomingNoisy { false }
        assertEquals(0, pauses)
    }

    @Test
    fun theNoisyNoticePausesOnlyOnBluetooth() {
        guard.onBecomingNoisy { false }
        assertEquals(0, pauses)
        guard.onBecomingNoisy { true }
        guard.onRoute(isBluetooth = true)
        guard.onBecomingNoisy { false }
        assertEquals(2, pauses)
    }

    @Test
    fun unpluggingUsbDacOrWiredHeadphonesPausesOnceWithoutFalsePauseOnClaimOrManualSwitch() {
        val listedKinds = mutableSetOf(AudioRouting.Kind.USB, AudioRouting.Kind.WIRED)
        var externalPauses = 0
        val externalGuard = BluetoothLossGuard(
            outputListed = { it in listedKinds },
            pause = { externalPauses++ },
        )

        // Direct USB claim handoff: USB stays attached in UsbManager -> must NOT pause
        externalGuard.onRouteKind(AudioRouting.Kind.USB)
        externalGuard.onRouteKind(AudioRouting.Kind.PHONE)
        assertEquals(0, externalPauses)

        // Manual switch back to USB, then physical USB unplug -> pauses once
        externalGuard.onRouteKind(AudioRouting.Kind.USB)
        listedKinds.remove(AudioRouting.Kind.USB)
        externalGuard.onRouteKind(AudioRouting.Kind.PHONE)
        externalGuard.onRouteKind(AudioRouting.Kind.PHONE)
        assertEquals(1, externalPauses)

        // Wired 3.5mm headphone unplug -> pauses once
        externalGuard.onRouteKind(AudioRouting.Kind.WIRED)
        listedKinds.remove(AudioRouting.Kind.WIRED)
        externalGuard.onRouteKind(AudioRouting.Kind.PHONE)
        assertEquals(2, externalPauses)

        // Direct USB physical detach callback -> pauses immediately
        externalGuard.onDirectUsbDetached()
        assertEquals(3, externalPauses)

        // ACTION_AUDIO_BECOMING_NOISY during Direct USB kernel-driver claim (USB still attached) -> ignored!
        listedKinds.add(AudioRouting.Kind.USB)
        externalGuard.onRouteKind(AudioRouting.Kind.USB)
        externalGuard.onBecomingNoisy(usbClaimInFlight = true) { false }
        assertEquals(3, externalPauses)

        // ACTION_AUDIO_BECOMING_NOISY on Bluetooth unplug even while USB DAC is attached -> pauses!
        externalGuard.onRouteKind(AudioRouting.Kind.BLUETOOTH)
        externalGuard.onBecomingNoisy(usbClaimInFlight = true) { true }
        assertEquals(4, externalPauses)
    }
}
