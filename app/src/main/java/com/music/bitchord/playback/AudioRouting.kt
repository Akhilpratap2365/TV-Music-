package com.music.bitchord.playback

import android.app.UiModeManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.content.Context
import android.content.res.Configuration
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.BuiltInDacMode
import com.music.bitchord.playback.audio.AudioPathPlanner
import com.music.bitchord.playback.audio.OutputArrivals
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.audio.bitperfect.OutputDiagnostics
import com.music.bitchord.playback.audio.bitperfect.route.DeviceProfiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which output the music is coming out of, and which one the listener asked for.
 *
 * Two halves that have to be kept apart, because the obvious API for each is
 * the wrong one.
 *
 * ## Showing where the audio is: not MediaRouter
 *
 * Reading [android.media.MediaRouter]'s selected route back gives an answer that
 * changes while a Bluetooth profile is connecting, so the name under the
 * transport flickered between the speaker and the headset that was plainly
 * playing. [outputs] works it out from the connected-device list instead, which
 * is a pure function and therefore steady.
 *
 * ## Changing where the audio goes: only the player can
 *
 * An unprivileged app cannot move the system's media routing. `MediaRouter`'s
 * `selectRoute` is ignored, and `MediaRouter2.transferTo` was measured doing
 * nothing at all here — STREAM_MUSIC stayed on `bt_a2dp` across the call.
 * Moving the system route needs MEDIA_ROUTING_CONTROL, which is privileged.
 *
 * What is left, and what works, is
 * [ExoPlayer.setPreferredAudioDevice][androidx.media3.exoplayer.ExoPlayer.setPreferredAudioDevice]:
 * it re-points our own AudioTrack. See `PlaybackService.applyOutputRoute`.
 *
 * **The sink handed to it has to be one that can play music**, and that is the
 * whole of the difficulty. A pair of Bluetooth earbuds publishes two devices
 * under one name — `TYPE_BLUETOOTH_A2DP` for media and `TYPE_BLUETOOTH_SCO` for
 * telephony — and pointing the track at the SCO one does not fail loudly. The
 * audio comes out of the phone speaker instead, at the *Bluetooth* volume index
 * (7/15 against the speaker's own 15/15, measured) because the system's own
 * route never moved, and the volume slider writes that same unreachable index.
 * It reads as "switching did nothing except break the volume". So SCO is not
 * offered at all, and A2DP wins any tie — see [kindOf] and [preferenceWithin].
 *
 * ## Why the selection is not persisted
 *
 * An [AudioDeviceInfo.getId] is valid for as long as that device stays connected
 * and no longer — the same headphones come back with a different id after a
 * reconnect, and a stored id would either match nothing or, eventually, match
 * something else entirely. So a choice lasts as long as the device does, and a
 * newly connected output takes over from it — see [sync].
 *
 * Direct USB removes the DAC from Android's outputs while it plays, so a choice
 * is also remembered by kind and name, and the held DAC stays in [outputs].
 */
object AudioRouting {

    /** Output kinds worth telling apart on screen, in the order they are listed. */
    enum class Kind { PHONE, WIRED, USB, BLUETOOTH, HDMI, OTHER }

    data class Device(
        val id: Int,
        /**
         * The framework's own [AudioDeviceInfo.getType]. Carried rather than
         * collapsed into [kind] because several entries can share a [kind] and
         * a name while only one of them can play music — see [preferenceWithin].
         */
        val type: Int,
        /**
         * What the device calls itself, and blank for the ones that have no
         * name of their own — see [nameOf]. The UI supplies the label for
         * those, because it is the half of the app that has a Context and a
         * translation of "This phone".
         */
        val name: String,
        val kind: Kind,
        /** Where the audio is going right now — see [activeOf]. */
        val isActive: Boolean = false,
        /** For a [Kind.BLUETOOTH] device, what it is you listen with — see [formOf]. */
        val form: Form = Form.UNKNOWN,
        /** True when this row is a speakerless DAP's built-in Hi-Res DAC promoted to [Kind.WIRED]. */
        val isBuiltInDap: Boolean = false,
    )

    /** What shape of thing a Bluetooth sink is, as far as can be told. */
    enum class Form { UNKNOWN, BUDS, HEADPHONES, SPEAKER, CAR }

    /** The picker's row for a DAC that Direct USB holds, which Android does not list. */
    const val HELD_USB_ID = -2

    private val _selectedId = MutableStateFlow<Int?>(null)
    @Volatile private var selectedKey: OutputArrivals.Key? = null
    /** What each id offered by [outputs] stands for. */
    private val listed = java.util.concurrent.ConcurrentHashMap<Int, OutputArrivals.Key>()
    private val arrivalOrder = OutputArrivals()
    private val _newest = MutableStateFlow<OutputArrivals.Key?>(null)

    /** The latest connected output, which plays unless another is picked. */
    internal val newest: StateFlow<OutputArrivals.Key?> = _newest.asStateFlow()

    internal val newestKind: Kind? get() = _newest.value?.kind
    internal val selectedKind: Kind? get() = selectedKey?.kind

    /** The device the listener chose, or null for "wherever Android would send it". */
    val selectedId: StateFlow<Int?> = _selectedId.asStateFlow()

    /** Send the music to this device. [PlaybackService] does the rest. */
    fun select(id: Int?) {
        selectedKey = id?.let(listed::get)
        _selectedId.value = id
    }

    /** Drops the remembered choice. */
    fun forget() {
        selectedKey = null
        _selectedId.value = null
    }

    /**
     * Drops a remembered Phone or Built-in DAC pick when the user changes
     * [AppSettings.builtInDacMode] so a stale `PHONE` pick never disables a
     * newly promoted Built-in DAC (and vice versa).
     */
    fun clearBuiltInOutputSelection() {
        val pick = selectedKey ?: return
        if (pick.kind == Kind.PHONE || pick.name == BUILT_IN_DAP_KEY_NAME) {
            forget()
        }
    }

    internal fun seedSelectionForTest(id: Int, kind: Kind, builtInDap: Boolean = false) {
        val key = if (builtInDap) OutputArrivals.Key(Kind.WIRED, BUILT_IN_DAP_KEY_NAME) else OutputArrivals.Key(kind, "test")
        listed[id] = key
        select(id)
    }

    /**
     * Records the outputs connected now. A newly connected one takes over from any
     * earlier choice, and a choice whose device has gone is dropped. [usbHeld]
     * keeps an attached DAC present while Direct USB hides it from Android, so
     * its return is not a new connection. True when something was connected.
     */
    @Synchronized
    fun sync(manager: AudioManager, usbHeld: Boolean): Boolean {
        val infos = runCatching { manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
            ?: return false
        val current = infos.mapNotNullTo(LinkedHashSet()) { info ->
            keyOf(info)?.takeIf { it.kind != Kind.PHONE }
        }
        if (usbHeld) current += USB_KEY
        val arrived = arrivalOrder.update(current)
        _newest.value = arrivalOrder.newest
        val pick = selectedKey
        if (arrived || (pick != null && pick.kind != Kind.PHONE && pick.name != BUILT_IN_DAP_KEY_NAME && pick !in current)) {
            forget()
        }
        return arrived
    }

    /** The device matching a chosen id, for handing to the player. */
    fun infoFor(manager: AudioManager, id: Int?): AudioDeviceInfo? {
        if (id == null) return null
        val infos = runCatching { manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }
            .getOrNull() ?: return null
        return infos.firstOrNull { it.id == id }
            ?: selectedKey?.takeIf { id == _selectedId.value }?.let { deviceFor(infos, it) }
    }

    /**
     * The device to force the player onto when nothing is picked. Null while
     * there is nothing to choose between: Android already routes to a lone
     * output, and some players stall when a lone USB DAC is forced.
     */
    fun takeover(infos: Array<AudioDeviceInfo>): AudioDeviceInfo? {
        if (isCarMode || remoteSpeakerActive) return null
        val external = infos.filter { kindOf(it.type).let { kind -> kind != null && kind != Kind.PHONE } }
        if (external.map(::keyOf).distinct().size < 2) return null
        _newest.value?.let { return deviceFor(infos, it) }
        // Order unknown: a USB DAC keeps priority over Bluetooth.
        if (external.none { kindOf(it.type) == Kind.BLUETOOTH }) return null
        return external.firstOrNull { kindOf(it.type) == Kind.USB }
    }

    private fun deviceFor(infos: Array<AudioDeviceInfo>, key: OutputArrivals.Key): AudioDeviceInfo? {
        if (key.name == BUILT_IN_DAP_KEY_NAME) {
            val allTypes = infos.map { it.type }
            return infos.firstOrNull { isBuiltInDapSink(it.type, allTypes) }
        }
        return infos.filter { keyOf(it) == key }.minByOrNull { preferenceWithin(it.type) }
    }

    /** A DAC is known by kind alone: Direct USB and Android name it differently. */
    private fun keyOf(info: AudioDeviceInfo): OutputArrivals.Key? {
        val kind = kindOf(info.type) ?: return null
        return if (kind == Kind.USB) USB_KEY else OutputArrivals.Key(kind, nameOf(info, kind))
    }

    private val USB_KEY = OutputArrivals.Key(Kind.USB, "")

    /** Every sink this device can play music through, in a stable order. */
    fun outputs(manager: AudioManager): List<Device> {
        val infos = runCatching { manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }
            .getOrNull()
            ?: return emptyList()
        val allTypes = infos.map { it.type }
        val active = activeOf(infos, _selectedId.value)
        val devices = infos
            .mapNotNull { info -> kindOfType(info.type, allTypes)?.let { info to it } }
            .map { (info, kind) ->
                val builtInDap = isBuiltInDapSink(info.type, allTypes)
                val name = nameOf(info, kind)
                if (!builtInDap) {
                    keyOf(info)?.let { listed[info.id] = it }
                } else {
                    listed[info.id] = OutputArrivals.Key(Kind.WIRED, BUILT_IN_DAP_KEY_NAME)
                }
                Device(
                    id = info.id,
                    type = info.type,
                    name = name,
                    kind = kind,
                    isActive = info.id == active?.id,
                    form = if (kind == Kind.BLUETOOTH) formOf(info, name) else Form.UNKNOWN,
                    isBuiltInDap = builtInDap,
                )
            }
            // One row per physical device. Several entries under one name is
            // normal, and which one survives matters: see [preferenceWithin],
            // and the class comment for what happens when it is the wrong one.
            .groupBy { Triple(it.name, it.kind, it.isBuiltInDap) }
            .map { (_, sameDevice) -> sameDevice.minByOrNull { preferenceWithin(it.type) }!! }
            .sortedBy { it.kind.ordinal }
        val held = BitPerfectOutput.heldUsbName
        if (held == null || devices.any { it.kind == Kind.USB }) return devices
        listed[HELD_USB_ID] = USB_KEY
        // The DAC is playing, so no other row is lit.
        val row = Device(HELD_USB_ID, AudioDeviceInfo.TYPE_USB_DEVICE, held, Kind.USB, isActive = true)
        return (devices.map { it.copy(isActive = false) } + row).sortedBy { it.kind.ordinal }
    }

    /**
     * Which device the audio is actually reaching.
     *
     * The chosen one when it is still connected, else the newest connection.
     * Otherwise Android's own order of preference, reproduced here rather than asked for, because there is no
     * API that answers it for a sink this app has not opened yet — and because a
     * pure function of the connected-device list is steady, where reading the
     * system's current route is a value that flickers while a Bluetooth profile
     * is negotiating.
     */
    fun activeOf(infos: Array<AudioDeviceInfo>, chosenId: Int?): AudioDeviceInfo? {
        if (chosenId != null) {
            infos.firstOrNull { it.id == chosenId }?.let { return it }
            selectedKey?.takeIf { chosenId == _selectedId.value }
                ?.let { deviceFor(infos, it) }?.let { return it }
        }
        return _newest.value?.let { deviceFor(infos, it) } ?: systemDefault(infos)
    }

    /**
     * Which of several entries for one device to offer, lowest first.
     *
     * A2DP is the Bluetooth media profile and the only one of a headset's
     * entries that can render music, so it wins outright wherever it appears.
     */
    private fun preferenceWithin(type: Int): Int = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> 0
        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> 1
        else -> 2
    }

    private const val BUILT_IN_DAP_KEY_NAME = "__builtin_dap__"

    private fun systemDefault(infos: Array<AudioDeviceInfo>): AudioDeviceInfo? {
        val allTypes = infos.map { it.type }
        return infos.firstOrNull { kindOf(it.type) == Kind.BLUETOOTH }
            ?: infos.firstOrNull { isExplicitWiredType(it.type) }
            ?: infos.firstOrNull { kindOf(it.type) == Kind.USB }
            ?: infos.firstOrNull { kindOf(it.type) == Kind.HDMI }
            ?: infos.firstOrNull { isBuiltInDapSink(it.type, allTypes) }
            ?: infos.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
    }

    /** True for explicitly wired headphone, headset, line, aux, or dock sinks. */
    internal fun isExplicitWiredType(type: Int): Boolean = when (type) {
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_LINE_ANALOG,
        AudioDeviceInfo.TYPE_LINE_DIGITAL,
        AudioDeviceInfo.TYPE_AUX_LINE,
        AudioDeviceInfo.TYPE_DOCK,
        AudioDeviceInfo.TYPE_DOCK_ANALOG,
        -> true
        else -> false
    }

    /** Updated on startup, device changes, and [BitPerfectOutput.isCarProjection] so all classifiers agree. */
    @Volatile internal var isCarMode: Boolean = false

    /** True while an Android Auto companion controller (`gearhead`) is bound to [PlaybackService]. */
    @Volatile internal var autoCompanionConnected: Boolean = false

    /** True while Chromecast or Wear OS Watch Speaker owns playback. */
    @Volatile internal var remoteSpeakerActive: Boolean = false

    internal fun setAutoCompanionConnected(connected: Boolean): Boolean {
        if (autoCompanionConnected == connected) return false
        autoCompanionConnected = connected
        return true
    }

    internal fun setRemoteSpeakerActive(active: Boolean): Boolean {
        if (remoteSpeakerActive == active) return false
        remoteSpeakerActive = active
        return true
    }

    internal fun refreshCarMode(
        context: Context,
        audioManager: AudioManager? = context.getSystemService(AudioManager::class.java),
    ): Boolean {
        val uiMode = runCatching {
            context.getSystemService(UiModeManager::class.java)?.currentModeType
        }.getOrNull() ?: Configuration.UI_MODE_TYPE_NORMAL
        val outTypes = runCatching {
            audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.map { it.type }
        }.getOrNull().orEmpty()
        return AudioPathPlanner.isCarProjectionRoute(
            uiModeType = uiMode,
            outputDeviceTypes = outTypes,
            autoCompanionConnected = autoCompanionConnected,
        ).also { isCarMode = it }
    }

    /**
     * True when [type] is the built-in Hi-Res DAC output of a speakerless DAP or
     * user-overridden device with no separate explicit wired output listed.
     */
    internal fun isBuiltInDapSink(
        type: Int,
        allTypes: Collection<Int>,
        speakerlessDap: Boolean = DeviceProfiles.isSpeakerlessDap(),
        isCarMode: Boolean = this.isCarMode,
        mode: BuiltInDacMode = AppSettings.builtInDacMode.value,
        hasTelephony: Boolean = DeviceProfiles.hasTelephony,
        isAutomotive: Boolean = DeviceProfiles.isAutomotive,
        isTv: Boolean = DeviceProfiles.isTv,
        isTablet: Boolean = DeviceProfiles.isTablet,
    ): Boolean = DeviceProfiles.isBuiltInDapSink(
        type = type,
        allTypes = allTypes,
        mode = mode,
        speakerlessDap = speakerlessDap,
        hasTelephony = hasTelephony,
        isAutomotive = isAutomotive,
        isTv = isTv,
        isTablet = isTablet,
        isCarMode = isCarMode,
    )

    /** Single-sink check for route verification callbacks where `allTypes` is unavailable. */
    internal fun isBuiltInDapCandidate(
        type: Int,
        speakerlessDap: Boolean = DeviceProfiles.isSpeakerlessDap(),
        isCarMode: Boolean = this.isCarMode,
        mode: BuiltInDacMode = AppSettings.builtInDacMode.value,
    ): Boolean = isBuiltInDapSink(
        type = type,
        allTypes = listOf(type),
        speakerlessDap = speakerlessDap,
        isCarMode = isCarMode,
        mode = mode,
    )

    /** Live status shown in Settings for Auto headphone jack detection. */
    enum class BuiltInAutoDetection { WIRED_JACK, BUILT_IN_JACK, SPEAKER }

    internal fun detectBuiltInAutoState(
        context: Context,
        manager: AudioManager? = context.getSystemService(AudioManager::class.java),
    ): BuiltInAutoDetection {
        refreshCarMode(context, manager)
        val types = runCatching {
            manager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.map { it.type }
        }.getOrNull().orEmpty()
        if (types.any(::isExplicitWiredType)) return BuiltInAutoDetection.WIRED_JACK
        val detectedBuiltIn = types.any { type ->
            isBuiltInDapSink(type = type, allTypes = types, mode = BuiltInDacMode.AUTO)
        }
        return if (detectedBuiltIn) BuiltInAutoDetection.BUILT_IN_JACK else BuiltInAutoDetection.SPEAKER
    }

    /**
     * Privacy-safe fixed-token summary of attached Android output sinks and jack detection
     * state for exported diagnostics. Never includes device product names or serial numbers.
     */
    internal fun diagnosticSinkSummary(
        context: Context,
        manager: AudioManager? = context.getSystemService(AudioManager::class.java),
    ): String {
        refreshCarMode(context, manager)
        val infos = runCatching {
            manager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.filter { it.isSink }
        }.getOrNull().orEmpty()
        val types = infos.map { it.type }
        val mode = AppSettings.builtInDacMode.value
        val sinks = infos.take(12).joinToString(", ") { info ->
            val enc = info.encodings.map(OutputDiagnostics::encodingName).distinct().joinToString(",")
            val maxRate = info.sampleRates.maxOrNull() ?: 0
            "${sinkTypeToken(info.type)}(enc=[$enc],maxRate=$maxRate)"
        }.ifEmpty { "none" }
        val promoted = types.any { isBuiltInDapSink(it, types, mode = mode) }
        return "sinks: $sinks\n" +
            "jackDetection: mode=${mode.name}, promoted=${if (promoted) "yes" else "no"}, " +
            "knownDap=${if (DeviceProfiles.isSpeakerlessDap()) "yes" else "no"}, " +
            "telephony=${if (DeviceProfiles.hasTelephony) "yes" else "no"}, " +
            "tablet=${if (DeviceProfiles.isTablet) "yes" else "no"}, " +
            "tv=${if (DeviceProfiles.isTv) "yes" else "no"}, " +
            "auto=${if (DeviceProfiles.isAutomotive) "yes" else "no"}, " +
            "car=${if (isCarMode) "yes" else "no"}, " +
            "aaController=${if (autoCompanionConnected) "yes" else "no"}, " +
            "remoteSpeaker=${if (remoteSpeakerActive) "yes" else "no"}"
    }

    private fun sinkTypeToken(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "wired_hp"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired_hs"
        AudioDeviceInfo.TYPE_LINE_ANALOG -> "line_analog"
        AudioDeviceInfo.TYPE_LINE_DIGITAL -> "line_digital"
        AudioDeviceInfo.TYPE_AUX_LINE -> "aux_line"
        AudioDeviceInfo.TYPE_DOCK -> "dock"
        AudioDeviceInfo.TYPE_DOCK_ANALOG -> "dock_analog"
        AudioDeviceInfo.TYPE_BUS -> "bus"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "usb_dev"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "usb_hs"
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> "usb_acc"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "bt_a2dp"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "bt_sco"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "ble_hs"
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> "ble_spk"
        AudioDeviceInfo.TYPE_HDMI -> "hdmi"
        AudioDeviceInfo.TYPE_HDMI_ARC -> "hdmi_arc"
        AudioDeviceInfo.TYPE_HDMI_EARC -> "hdmi_earc"
        AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "submix"
        else -> "t$type"
    }

    /** Route kind accounting for a speakerless DAP's built-in Hi-Res DAC when no explicit wired sink is listed. */
    internal fun kindOfType(
        type: Int,
        allTypes: Collection<Int>,
        speakerlessDap: Boolean = DeviceProfiles.isSpeakerlessDap(),
        isCarMode: Boolean = this.isCarMode,
        mode: BuiltInDacMode = AppSettings.builtInDacMode.value,
        hasTelephony: Boolean = DeviceProfiles.hasTelephony,
        isAutomotive: Boolean = DeviceProfiles.isAutomotive,
        isTv: Boolean = DeviceProfiles.isTv,
        isTablet: Boolean = DeviceProfiles.isTablet,
    ): Kind? = if (isBuiltInDapSink(
            type = type,
            allTypes = allTypes,
            speakerlessDap = speakerlessDap,
            isCarMode = isCarMode,
            mode = mode,
            hasTelephony = hasTelephony,
            isAutomotive = isAutomotive,
            isTv = isTv,
            isTablet = isTablet,
        )
    ) {
        Kind.WIRED
    } else {
        kindOf(type)
    }

    internal fun kindOf(
        info: AudioDeviceInfo,
        allInfos: Array<out AudioDeviceInfo>,
        speakerlessDap: Boolean = DeviceProfiles.isSpeakerlessDap(),
        isCarMode: Boolean = this.isCarMode,
    ): Kind? = kindOfType(info.type, allInfos.map { it.type }, speakerlessDap, isCarMode)

    /**
     * Null for the sinks that are not somewhere music is listened to — the
     * telephony earpiece, a remote submix, the virtual sink a screen recorder
     * opens. Offering those as a choice is offering silence.
     */
    internal fun kindOf(type: Int): Kind? = when {
        type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> Kind.PHONE
        isExplicitWiredType(type) -> Kind.WIRED
        type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET -> Kind.USB
        // Compile-time constants, so naming the newer ones costs nothing on an
        // older device — see [bitchord-minsdk-api-landmines]; the sinks they
        // name simply never appear there.
        // TYPE_BLUETOOTH_SCO is deliberately absent: it is the telephony
        // profile, it cannot play music, and offering it is what made
        // switching to headphones come out of the phone speaker instead.
        type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
            type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
            type == AudioDeviceInfo.TYPE_BLE_BROADCAST ||
            type == AudioDeviceInfo.TYPE_HEARING_AID -> Kind.BLUETOOTH
        type == AudioDeviceInfo.TYPE_HDMI ||
            type == AudioDeviceInfo.TYPE_HDMI_ARC ||
            type == AudioDeviceInfo.TYPE_HDMI_EARC -> Kind.HDMI
        else -> null
    }

    /**
     * What a Bluetooth sink is. Buds and speakers both arrive as
     * `TYPE_BLUETOOTH_A2DP`, so outside LE Audio — which has a type of its own
     * for speakers — it has to be inferred, from three things in turn:
     *
     *  1. The LE Audio type, where there is one.
     *  2. The name. It is what the owner sees in Android's own Bluetooth list,
     *     and the product lines are distinctive enough to read: an "EMBERTON
     *     III" is a speaker whatever the radio says.
     *  3. The paired device's class of device. Second, not first, because it
     *     is the less reliable of the two: it needs BLUETOOTH_CONNECT from
     *     Android 12, and the stack's stored copy can go stale — an Emberton
     *     here was measured reporting a loudspeaker in one place and
     *     "uncategorized" in another — and plenty of earbuds call themselves
     *     headphones.
     *
     * Nothing conclusive is [Form.UNKNOWN], which the UI draws as a generic
     * output rather than guessing buds at a speaker.
     */
    private fun formOf(info: AudioDeviceInfo, name: String): Form {
        when (info.type) {
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> return Form.SPEAKER
            AudioDeviceInfo.TYPE_HEARING_AID -> return Form.BUDS
        }
        return formFromName(name) ?: formFromClass(info) ?: Form.UNKNOWN
    }

    @Suppress("DEPRECATION", "MissingPermission")
    private fun formFromClass(info: AudioDeviceInfo): Form? {
        if (Build.VERSION.SDK_INT < 28) return null
        // From Android 14 an app without BLUETOOTH_CONNECT gets an anonymised
        // address here, which this check turns away.
        val address = info.address.takeIf { BluetoothAdapter.checkBluetoothAddress(it) } ?: return null
        val deviceClass = runCatching {
            BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(address)?.bluetoothClass?.deviceClass
        }.getOrNull() ?: return null
        return when (deviceClass) {
            BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET,
            BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE,
            -> Form.BUDS
            BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES -> Form.HEADPHONES
            BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER,
            BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER,
            -> Form.SPEAKER
            BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO -> Form.CAR
            else -> null
        }
    }

    /**
     * The name, matched against product lines whose shape is not in doubt.
     * Worn things are checked first, so "Echo Buds" or "SoundLink Flex
     * headphones" land on the head rather than the shelf.
     */
    internal fun formFromName(name: String): Form? {
        val lower = name.lowercase()
        if (lower.isBlank()) return null
        fun matches(words: List<String>) = words.any { it in lower }
        return when {
            matches(HEADPHONE_NAMES) -> Form.HEADPHONES
            matches(BUDS_NAMES) -> Form.BUDS
            matches(SPEAKER_NAMES) -> Form.SPEAKER
            else -> null
        }
    }

    private val HEADPHONE_NAMES = listOf(
        "headphone", "airpods max", "wh-", "qc35", "qc45",
        "quietcomfort ultra headphones", "momentum 4", "studio pro", "solo", "major iv",
        "major v", "monitor ii",
    )

    private val BUDS_NAMES = listOf(
        "buds", "airpods", "pods", "earbud", "earphone", "wf-", "tws", "liberty",
        "freebuds", "nothing ear", "jabra elite", "motif", "minor iv", "earfun",
    )

    private val SPEAKER_NAMES = listOf(
        "speaker", "soundbar", "sound bar",
        // Marshall
        "emberton", "kilburn", "stanmore", "acton", "woburn", "middleton", "willen", "tufton",
        "stockwell", "uxbridge",
        // JBL, UE, Bose, Sony, Anker, Tribit, Beats, Sonos and the rest
        "jbl flip", "jbl charge", "jbl go", "jbl clip", "jbl xtreme", "jbl boombox",
        "jbl pulse", "partybox", "wonderboom", "megaboom", "boom 3", "everboom", "hyperboom",
        "soundlink", "srs-", "ult field", "soundcore motion", "soundcore flare",
        "soundcore boom", "stormbox", "beats pill", "sonos", "homepod", "echo", "nest audio",
        "bose home", "beosound", "beoplay a", "boombox",
    )

    /**
     * `productName` is the phone's model for the built-in speaker and for wired
     * headphones — "SM-S911B" is not what anybody calls the thing in their ears
     * — so only the outputs that carry their own name keep it.
     */
    private fun nameOf(info: AudioDeviceInfo, kind: Kind): String = when (kind) {
        Kind.PHONE, Kind.WIRED -> ""
        else -> info.productName?.toString()?.trim().orEmpty()
    }
}
