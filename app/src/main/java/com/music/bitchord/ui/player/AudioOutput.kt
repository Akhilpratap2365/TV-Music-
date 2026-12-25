package com.music.bitchord.ui.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.AudioOutputStatus
import com.music.bitchord.playback.AudioRouting
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The outputs this phone can play music through, kept current while on screen.
 *
 * Several sources, because no one of them is both early and correct:
 *
 *  - `AudioDeviceCallback` sees everything the framework knows about, but it
 *    can arrive after the fact.
 *  - `ACTION_AUDIO_BECOMING_NOISY` is the *earliest* notice that an output has
 *    gone — the system sends it precisely so players can react before the sound
 *    lands on the speaker — which is what makes a disconnect show up at once
 *    rather than whenever the next callback happens to fire.
 *  - The headset and HDMI plug broadcasts land sooner than the callback on some
 *    devices, and ACL announces a Bluetooth connection before the audio device
 *    behind it exists at all.
 *
 * Every one of them is followed by [SETTLE_MS] re-reads as well as an immediate
 * one, because the event and the truth are not simultaneous: a headset is
 * announced while its A2DP profile is still negotiating and is not in
 * `getDevices` yet, and on the way out it lingers for a moment after the
 * broadcast. Reading once, on the event, is what made a disconnect take so long
 * to show — the read happened, saw the device still listed, and believed it.
 *
 * Which row is *active*, though, is not decided here a second time. It comes
 * from [AudioOutputStatus.activeDeviceId] — the exact device
 * `PlaybackService.resolveActiveOutputDevice` just handed the player — because
 * this function's own [AudioRouting.activeOf] and that resolution can name two
 * different devices: `activeOf` falls back through Bluetooth-then-wired-then-USB
 * on its own, while the player also weighs which output connected last.
 * Two independent guesses is exactly what let the picker mark one output active
 * while the caption under the transport kept naming another. The picker still
 * decides *which devices exist to choose between*; only which one is lit comes
 * from the pipeline.
 */
@Composable
internal fun rememberAndroidAudioOutputs(): List<AudioOutputDevice> {
    val context = LocalContext.current
    val manager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    // Read here as well as observed, so a device that comes back with a new id
    // while this is on screen re-marks the active row without waiting for a
    // broadcast that has already been and gone.
    val selectedId by AudioRouting.selectedId.collectAsStateWithLifecycle()
    var outputs by remember(manager) { mutableStateOf(AudioRouting.outputs(manager)) }

    val pipelineActiveId by remember {
        AudioOutputStatus.current.map { it.activeDeviceId }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = AudioOutputStatus.current.value.activeDeviceId)

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val newest by AudioRouting.newest.collectAsStateWithLifecycle()
    val builtInDacMode by AppSettings.builtInDacMode.collectAsStateWithLifecycle()
    // Direct USB taking or leaving the DAC changes which rows exist.
    val directUsb by remember {
        BitPerfectOutput.status.map { it.dacOutputVerified || it.openingUsb }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = BitPerfectOutput.status.value.dacOutputVerified)

    DisposableEffect(manager, selectedId, newest, builtInDacMode, directUsb, lifecycle) {
        fun refresh() {
            outputs = AudioRouting.outputs(manager)
        }
        refresh()

        // Back from the Bluetooth permission prompt (or from Android's own
        // settings) the same devices can suddenly say what they are — see
        // [AudioRouting.formOf] — with no device event to announce it.
        val resumeObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycle.addObserver(resumeObserver)

        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        // Now, and again once the framework has caught up with itself.
        fun refreshSoon() {
            refresh()
            SETTLE_MS.forEach { delay -> handler.postDelayed(::refresh, delay) }
        }

        val deviceCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = refreshSoon()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = refreshSoon()
        }
        manager.registerAudioDeviceCallback(deviceCallback, handler)

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refreshSoon()
        }
        val filter = IntentFilter().apply {
            // First out of the gate when an output disappears.
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            addAction(AudioManager.ACTION_HEADSET_PLUG)
            addAction(AudioManager.ACTION_HDMI_AUDIO_PLUG)
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }

        onDispose {
            lifecycle.removeObserver(resumeObserver)
            manager.unregisterAudioDeviceCallback(deviceCallback)
            runCatching { context.unregisterReceiver(receiver) }
            handler.removeCallbacksAndMessages(null)
        }
    }

    val builtInDacLabel = stringResource(R.string.audio_output_builtin_dac)
    // Only overridden once the pipeline has named a device this list actually
    // has a row for — early in the service's life, before anything has been
    // resolved once, [pipelineActiveId] is null and the list keeps the answer
    // [AudioRouting.outputs] already marked.
    return remember(outputs, pipelineActiveId, builtInDacLabel) {
        val holdsDac = outputs.any { it.id == AudioRouting.HELD_USB_ID }
        if (!holdsDac && pipelineActiveId != null && outputs.any { it.id == pipelineActiveId }) {
            outputs.map { it.copy(isActive = it.id == pipelineActiveId) }
        } else {
            outputs
        }.map { it.toOutputDevice(builtInDacLabel) }
    }
}

private fun AudioRouting.Device.toOutputDevice(builtInDacLabel: String) = AudioOutputDevice(
    id = id,
    name = if (isBuiltInDap && name.isBlank()) builtInDacLabel else name,
    kind = when (kind) {
        AudioRouting.Kind.PHONE -> AudioOutputKind.PHONE
        AudioRouting.Kind.WIRED -> AudioOutputKind.WIRED
        AudioRouting.Kind.USB -> AudioOutputKind.USB
        AudioRouting.Kind.BLUETOOTH -> AudioOutputKind.BLUETOOTH
        AudioRouting.Kind.HDMI -> AudioOutputKind.HDMI
        AudioRouting.Kind.OTHER -> AudioOutputKind.OTHER
    },
    isActive = isActive,
    form = when (form) {
        AudioRouting.Form.UNKNOWN -> BluetoothForm.UNKNOWN
        AudioRouting.Form.BUDS -> BluetoothForm.BUDS
        AudioRouting.Form.HEADPHONES -> BluetoothForm.HEADPHONES
        AudioRouting.Form.SPEAKER -> BluetoothForm.SPEAKER
        AudioRouting.Form.CAR -> BluetoothForm.CAR
    },
)

/**
 * When to look again after something changed, in milliseconds.
 *
 * Three reads rather than one: the first catches the common case immediately,
 * and the later two cover a Bluetooth profile that is still negotiating — a
 * headset is announced before it can be played to and is listed for a moment
 * after it is gone.
 */
private val SETTLE_MS = longArrayOf(350L, 1_200L, 2_500L)

/**
 * Opens the output picker, asking once on Android 12+ for `BLUETOOTH_CONNECT`
 * so paired Bluetooth headsets can show their friendly names.
 *
 * The permission is only for reading friendly Bluetooth device names/icons —
 * Phone Speaker, Wired Headphones, USB DACs, Cast, Audio Pipeline, and Listen
 * Together all work without it (and `AudioRouting` falls back safely to a
 * generic "Bluetooth" label). Whether the user allows or denies the one-time
 * prompt, the picker still opens immediately so the button is never dead.
 */
@Composable
internal fun rememberAndroidOutputPicker(onOpen: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val latestOnOpen by rememberUpdatedState(onOpen)
    val ask = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> latestOnOpen() }
    return {
        val prefs = context.getSharedPreferences(PERMISSION_PROMPTS_PREFS, Context.MODE_PRIVATE)
        val alreadyAsked = prefs.getBoolean(KEY_BLUETOOTH_CONNECT_ASKED, false)
        if (shouldPromptBluetoothConnect(Build.VERSION.SDK_INT, bluetoothNamesAllowed(context), alreadyAsked)) {
            prefs.edit().putBoolean(KEY_BLUETOOTH_CONNECT_ASKED, true).apply()
            ask.launch(BLUETOOTH_CONNECT)
        } else {
            latestOnOpen()
        }
    }
}

internal fun shouldPromptBluetoothConnect(
    sdkInt: Int,
    hasPermission: Boolean,
    alreadyAsked: Boolean,
): Boolean = sdkInt >= Build.VERSION_CODES.S && !hasPermission && !alreadyAsked

private fun bluetoothNamesAllowed(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(context, BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

private const val BLUETOOTH_CONNECT = "android.permission.BLUETOOTH_CONNECT"
private const val PERMISSION_PROMPTS_PREFS = "bitchord_permission_prompts"
private const val KEY_BLUETOOTH_CONNECT_ASKED = "bluetooth_connect_asked"
