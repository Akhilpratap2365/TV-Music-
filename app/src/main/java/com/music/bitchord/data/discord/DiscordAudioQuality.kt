package com.music.bitchord.data.discord

import com.music.bitchord.data.NerdStats
import com.music.bitchord.playback.AudioOutputStatus
import com.music.bitchord.playback.AudioRouting
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import java.util.Locale

/**
 * Compact audio quality segment for ReChord's Discord Rich Presence card.
 *
 * Only premium formats earn a quality tag (`Hi-Res`, `Lossless`, `Dolby Atmos`).
 * Values come strictly from the decoder's measured [NerdStats] snapshot, kept
 * short so the combined quality + output-device line stays legible on Discord
 * mobile without mid-word clipping.
 */
fun discordAudioQualityLine(stats: NerdStats.Snapshot?): String? {
    stats ?: return null

    if (stats.isDolbyAtmos) {
        val channels = nonStereoChannelLabel(stats.channels)
        val codec = NerdStats.codecLabel(stats.mimeType)
        return buildList {
            add("◗◖ Dolby Atmos")
            if (channels != null) {
                add(channels)
            } else {
                codec?.let(::add)
            }
        }.joinToString(" · ").take(DISCORD_TEXT_LIMIT).trimEnd()
    }

    val quality = when {
        stats.isHiRes -> "Hi-Res"
        stats.isLossless -> "Lossless"
        else -> return null
    }

    val codec = NerdStats.codecLabel(stats.mimeType)
    val sampleRateHz = stats.sampleRateHz?.takeIf { it > 0 }
    val mhz = sampleRateHz?.let(NerdStats::megahertzLabel)
    val ratePart = when {
        mhz != null -> mhz
        else -> {
            val khz = sampleRateHz?.let {
                String.format(Locale.ROOT, "%.1f", it / 1000f).removeSuffix(".0") + "k"
            }
            val depth = stats.bitDepth?.takeIf { it > 0 }
            when {
                depth != null && khz != null -> "$depth/$khz"
                depth != null -> "$depth-bit"
                khz != null -> khz
                else -> null
            }
        }
    }
    val codecAndRate = listOfNotNull(codec, ratePart).joinToString(" ").ifBlank { null }
    val nonStereo = nonStereoChannelLabel(stats.channels)

    return buildList {
        add(quality)
        codecAndRate?.let(::add)
        nonStereo?.let(::add)
    }.joinToString(" · ").take(DISCORD_TEXT_LIMIT).trimEnd()
}

/**
 * Compact label for an active USB DAC or Bluetooth output device, or `null`
 * when playing on phone speakers, wired headphones, or HDMI.
 */
internal fun discordOutputDeviceLabel(
    outputStatus: AudioOutputStatus.Snapshot?,
    bitPerfectStatus: BitPerfectOutput.Status?,
): String? {
    val bitPerfectIsUsb = bitPerfectStatus?.active == true && (
        bitPerfectStatus.driver == BitPerfectDriver.USB_DIRECT.label ||
            bitPerfectStatus.driver == BitPerfectDriver.ANDROID_MIXER.label ||
            bitPerfectStatus.dacOutputVerified ||
            bitPerfectStatus.androidMixerOutputVerified ||
            bitPerfectStatus.openingUsb
        )
    val isUsb = bitPerfectIsUsb ||
        outputStatus?.isUsb == true ||
        outputStatus?.routeKind == AudioRouting.Kind.USB
    if (isUsb) {
        val cleanName = sanitizeOutputDeviceName(
            bitPerfectStatus?.takeIf { bitPerfectIsUsb }?.deviceName,
            GENERIC_USB_NAMES,
        ) ?: sanitizeOutputDeviceName(outputStatus?.deviceName, GENERIC_USB_NAMES)
        return if (cleanName != null) "USB DAC: $cleanName" else "USB DAC"
    }

    if (outputStatus?.routeKind == AudioRouting.Kind.BLUETOOTH) {
        val isLeAudio = outputStatus.bluetoothProfile == "LE Audio"
        val telemetry = if (isLeAudio) null else outputStatus.bluetoothTelemetry
        val cleanName = sanitizeOutputDeviceName(telemetry?.deviceName, GENERIC_BLUETOOTH_NAMES)
            ?: sanitizeOutputDeviceName(outputStatus.deviceName, GENERIC_BLUETOOTH_NAMES)
        val codec = if (isLeAudio) {
            "LE Audio"
        } else {
            telemetry?.takeIf { it.hasNamedCodec }
                ?.codecName
                ?.trim()
                ?.takeIf { it.isNotBlank() && it.lowercase(Locale.ROOT) !in PLACEHOLDER_BT_CODECS }
        }
        return when {
            cleanName != null && codec != null -> "BT: $cleanName ($codec)"
            cleanName != null -> "BT: $cleanName"
            codec != null -> "BT ($codec)"
            else -> "Bluetooth"
        }
    }

    return null
}

/**
 * Combines the optional audio quality line and active USB/Bluetooth device
 * label into the single bottom line (`assets.large_text`) rendered on Discord.
 */
internal fun discordPresenceBottomLine(
    stats: NerdStats.Snapshot?,
    showAudioQuality: Boolean,
    outputStatus: AudioOutputStatus.Snapshot?,
    bitPerfectStatus: BitPerfectOutput.Status?,
    showOutputDevice: Boolean,
): String? {
    val quality = if (showAudioQuality) discordAudioQualityLine(stats) else null
    val device = if (showOutputDevice) discordOutputDeviceLabel(outputStatus, bitPerfectStatus) else null
    if (quality != null && device != null) {
        val combined = "$quality · $device"
        return if (combined.length <= DISCORD_TEXT_LIMIT) combined else quality
    }
    return (quality ?: device)?.takeIf { it.isNotBlank() }?.take(DISCORD_TEXT_LIMIT)?.trimEnd()
}

private fun nonStereoChannelLabel(channels: Int?): String? = when {
    channels == null || channels <= 0 || channels == 2 -> null
    channels == 1 -> "Mono"
    else -> "$channels ch"
}

private fun sanitizeOutputDeviceName(raw: String?, genericNames: Set<String>): String? {
    val collapsed = raw?.trim()?.replace(MULTI_SPACE_REGEX, " ")?.takeIf { it.isNotBlank() }
        ?: return null
    if (collapsed.lowercase(Locale.ROOT) in genericNames) return null
    return if (collapsed.length > MAX_DEVICE_NAME_CHARS) {
        collapsed.take(MAX_DEVICE_NAME_CHARS - 1).trimEnd() + "…"
    } else {
        collapsed
    }
}

/** Discord caps each activity text field at 128 characters. */
private const val DISCORD_TEXT_LIMIT = 128
private const val MAX_DEVICE_NAME_CHARS = 28
private val MULTI_SPACE_REGEX = Regex("\\s+")
private val GENERIC_USB_NAMES = setOf("system default", "usb", "usb audio", "usb dac", "usb headset", "usb device")
private val GENERIC_BLUETOOTH_NAMES = setOf("system default", "bluetooth", "bluetooth audio", "bt")
private val PLACEHOLDER_BT_CODECS = setOf("unknown", "system managed")
