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

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import com.music.bitchord.playback.AudioRouting
import java.nio.ByteBuffer

/** How a Direct PCM track is steered to its device. */
internal enum class DirectRouting(val requiresReportedRoute: Boolean) {
    /**
     * USB while another output competes: the DAC must accept being the
     * preferred device and be reported as the route.
     */
    PINNED(requiresReportedRoute = true),

    /**
     * USB on its own: Android routes there unasked. Forcing it leaves some DAP
     * HALs with a track that never plays, so only the reported route is checked.
     */
    USB(requiresReportedRoute = true),

    /**
     * A wired jack while a USB DAC competes for the audio: asked for, tolerated
     * if refused, and accepted only once Android reports a wired route.
     */
    REQUESTED(requiresReportedRoute = true),

    /**
     * A wired jack on its own: no preferred device, which some DAP HALs reject
     * once the track is built. Several never report a routed device either, so
     * the advancing playback head is the proof.
     */
    SYSTEM(requiresReportedRoute = false);

    companion object {
        fun of(wired: Boolean, usbAttached: Boolean, competing: Boolean = false): DirectRouting = when {
            !wired -> if (competing) PINNED else USB
            usbAttached -> REQUESTED
            else -> SYSTEM
        }
    }
}

/**
 * Exact-rate, mixer-free PCM through Android's Direct AudioTrack path
 * (`AUDIO_OUTPUT_FLAG_DIRECT`), used on Android 10+ DAPs (HiBy DTA, FiiO,
 * Shanling, iBasso, etc.) whose HAL exposes `direct_pcm` up to 384 kHz /
 * 24- or 32-bit but does not implement AAudio MMAP `SharingMode::Exclusive`.
 *
 * Regular phones without a `direct_pcm` HAL profile return false from
 * [isDirectSupported] and cleanly fall back to standard output with all
 * effects unlocked.
 */
@RequiresApi(29)
internal class DirectAudioTrackTransport private constructor(
    private val device: AudioDeviceInfo,
    track: AudioTrack,
    override val sampleRate: Int,
    override val channelCount: Int,
    override val outputBits: Int,
    override val validBits: Int,
    override val wireIsFloat: Boolean,
    override val bufferSizeFrames: Long,
    routing: DirectRouting,
    progressTimeoutMs: Long,
) : BitPerfectTransport {

    override val driver = BitPerfectDriver.DIRECT_PCM
    override val verification = TransportVerification(tier = VerificationTier.DIRECT_REQUESTED)
    override val startHeadroomFrames: Int get() = bufferSizeFrames.toInt()
    override val deviceName: String =
        device.productName?.toString().orEmpty().ifBlank { "Wired Hi-Res DAC" }

    private val session = AudioTrackTransportSession(
        track, device, sampleRate, channelCount, outputBits,
        requireReportedRoute = routing.requiresReportedRoute,
        acceptsRoute = { routed ->
            when (routing) {
                DirectRouting.PINNED -> routed.id == device.id
                DirectRouting.USB -> routed.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                    routed.type == AudioDeviceInfo.TYPE_USB_HEADSET
                DirectRouting.REQUESTED, DirectRouting.SYSTEM ->
                    if (AudioRouting.isExplicitWiredType(device.type)) {
                        AudioRouting.isExplicitWiredType(routed.type)
                    } else {
                        routed.id == device.id || AudioRouting.isBuiltInDapCandidate(routed.type)
                    }
            }
        },
        progressTimeoutMs = progressTimeoutMs,
        driverName = BitPerfectDriver.DIRECT_PCM.name,
        bits = outputBits,
    )
    override val generation: Long get() = session.generation
    val routeVerified: Boolean get() = session.routeVerified

    override fun write(buffer: ByteBuffer, generation: Long, startFrame: Long) =
        session.write(buffer, generation, startFrame)

    override fun play() = session.play()
    override fun pause() = session.pause()
    override fun flush() = session.flush()
    override fun requestDrain(finalFrame: Long) = session.requestDrain(finalFrame)
    override fun healthCheck() = session.healthCheck()
    override fun close() = session.close()

    companion object {
        private const val TAG = "DirectAudioTrack"

        val ATTRIBUTES: AudioAttributes by lazy {
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        }

        /**
         * Probes every standard PCM rate up to 384 kHz for Direct AudioTrack support
         * without opening any hardware stream. Called once per wired device and persisted.
         */
        fun probeCapabilities(channels: Int = 2, allowFloat: Boolean = true): Map<Int, Set<Int>> {
            val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val candidateDepths = candidateDepths(allowFloat = allowFloat)
            val result = LinkedHashMap<Int, Set<Int>>()
            for (rate in BitPerfectPcm.STANDARD_RATES.filter { it <= 384_000 }) {
                val supported = candidateDepths.filterTo(LinkedHashSet()) { bits ->
                    resolveSupportedAudioFormat(rate, mask, bits, allowFloat = allowFloat) != null
                }
                if (supported.isNotEmpty()) result[rate] = supported
            }
            return result
        }

        /**
         * Depths this build of Android can express for Direct PCM capability queries.
         *
         * On Android 12+ (API 31+), integer 24-bit packed and 32-bit encodings are used.
         * On Android 10-11 (API 29-30), 24-bit integer encodings do not exist in the SDK,
         * so `24` maps to `ENCODING_PCM_FLOAT` only when [allowFloat] is true (devices whose
         * `direct_pcm` HAL accepts float, e.g. Android 10-11 DAPs; disabled on LG Quad DAC).
         */
        fun candidateDepths(sdkInt: Int = Build.VERSION.SDK_INT, allowFloat: Boolean = true): List<Int> = when {
            sdkInt >= 31 -> listOf(16, 24, 32)
            allowFloat -> listOf(16, 24)
            else -> listOf(16)
        }

        fun supports(rate: Int, channels: Int, bits: Int, allowFloat: Boolean = true): Boolean =
            resolveSupportedAudioFormat(rate, channelMask(channels), bits, allowFloat = allowFloat) != null

        /**
         * Opens exactly [rate] and [bits] on [device], or throws; the route
         * planner owns every retry. [routing] says how hard to steer the track
         * there and what proves it arrived.
         */
        fun open(
            device: AudioDeviceInfo,
            rate: Int,
            channels: Int,
            bits: Int,
            routing: DirectRouting,
            progressTimeoutMs: Long,
            allowFloat: Boolean = true,
            allowCachedFallback: Boolean = false,
            unresolvedKind: FailureKind = FailureKind.FORMAT_REJECTED,
        ): DirectAudioTrackTransport {
            val mask = channelMask(channels)
            val (encoding, audioFormat) = resolveOpenEncoding(
                bits = bits,
                allowFloat = allowFloat,
                allowCachedFallback = allowCachedFallback,
                resolveLive = { resolveSupportedAudioFormat(rate, mask, bits, allowFloat = allowFloat) },
                buildFormat = { enc -> buildAudioFormatForEncoding(rate, mask, enc) },
            ) ?: throw BitPerfectTransportException("exclusive_unavailable", kind = unresolvedKind)
            var track: AudioTrack? = null
            try {
                val isFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT
                val containerBits = if (isFloat) 32 else bits
                val minimum = AudioTrack.getMinBufferSize(rate, mask, encoding)
                if (minimum <= 0) throw rejected()
                val frameBytes = channels * (containerBits / 8)
                val bufferBytes = directBufferBytes(rate, frameBytes, minimum)
                val built = AudioTrack.Builder()
                    .setAudioAttributes(ATTRIBUTES)
                    .setAudioFormat(audioFormat)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE)
                    .setBufferSizeInBytes(bufferBytes)
                    .build()
                track = built
                val forced = routing == DirectRouting.PINNED || routing == DirectRouting.REQUESTED
                val preferredAccepted = !forced || built.setPreferredDevice(device)
                if (!preferredAccepted && routing == DirectRouting.PINNED) {
                    throw BitPerfectTransportException("exclusive_unavailable")
                }
                // A preferred device can make Android replace the track underneath.
                // Reading the position completes that now: left to the first writes,
                // the replacement discards them and a HiBy never starts.
                if (forced) built.playbackHeadPosition
                if (built.state != AudioTrack.STATE_INITIALIZED ||
                    built.sampleRate != rate ||
                    built.audioFormat != encoding ||
                    built.channelCount != channels
                ) {
                    throw rejected()
                }
                val grantedPerfMode = built.performanceMode
                if (isMixerDowngraded(grantedPerfMode)) {
                    Log.w(
                        TAG,
                        "Rejecting Direct PCM on ${device.productName} (${rate}Hz/$bits-bit, enc=$encoding): " +
                            "Android routed track to mixer (performanceMode=$grantedPerfMode, " +
                            "preferredAccepted=$preferredAccepted)",
                    )
                    throw BitPerfectTransportException(
                        BitPerfectOutput.DIRECT_ROUTED_TO_MIXER,
                        kind = mixerDowngradeFailureKind(
                            preferredAccepted = preferredAccepted,
                            usb = routing == DirectRouting.USB || routing == DirectRouting.PINNED,
                        ),
                    )
                }
                built.setVolume(1f)
                val transport = DirectAudioTrackTransport(
                    device = device,
                    track = built,
                    sampleRate = rate,
                    channelCount = channels,
                    outputBits = containerBits,
                    validBits = bits,
                    wireIsFloat = isFloat,
                    bufferSizeFrames = built.bufferSizeInFrames.toLong(),
                    routing = routing,
                    progressTimeoutMs = progressTimeoutMs,
                )
                Log.i(
                    TAG,
                    "Opened Direct PCM on ${device.productName}: ${rate}Hz/" +
                        if (isFloat) "32-bit float (24-bit)" else "$bits-bit",
                )
                track = null
                return transport
            } catch (error: BitPerfectTransportException) {
                throw error
            } catch (error: UnsupportedOperationException) {
                throw BitPerfectTransportException("exclusive_unavailable", error, FailureKind.FORMAT_REJECTED)
            } catch (error: Exception) {
                throw BitPerfectTransportException("exclusive_unavailable", error)
            } finally {
                track?.let { unused -> runCatching { unused.release() } }
            }
        }

        private fun rejected() =
            BitPerfectTransportException("exclusive_unavailable", kind = FailureKind.FORMAT_REJECTED)

        private fun channelMask(channels: Int): Int =
            if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO

        /**
         * When the wired capability cache proved a depth is supported while wired was active,
         * a negative live query (e.g., while Bluetooth is temporarily the active route) must
         * fail transiently (`IO`), never as a permanent persisted `FORMAT_REJECTED`.
         */
        internal fun unresolvedFailureKind(cachedWiredDepth: Boolean): FailureKind =
            if (cachedWiredDepth) FailureKind.IO else FailureKind.FORMAT_REJECTED

        /**
         * If `setPreferredDevice` was refused under `DirectRouting.REQUESTED`, or if the
         * track was opened on USB (where route handoff / attach settle can momentarily route
         * an unpinned or newly attached track to a mixer thread), keep the rejection transient
         * (`IO`) instead of permanently blacklisting the DAC.
         */
        internal fun mixerDowngradeFailureKind(
            preferredAccepted: Boolean,
            usb: Boolean = false,
        ): FailureKind = if (preferredAccepted && !usb) FailureKind.FORMAT_REJECTED else FailureKind.IO

        /**
         * Resolves the `(encoding, format)` pair to open for Direct PCM.
         *
         * Prefers live platform direct-support approval; falls back to the first allowed
         * candidate encoding only when [allowCachedFallback] is true (a wired jack explicitly
         * requested while a USB DAC is currently the active route queried by
         * `AudioManager.getDirectPlaybackSupport`, and the depth came from the wired cache).
         */
        internal fun <T> resolveOpenEncoding(
            bits: Int,
            sdkInt: Int = Build.VERSION.SDK_INT,
            allowFloat: Boolean = true,
            allowCachedFallback: Boolean = false,
            resolveLive: () -> Pair<Int, T>?,
            buildFormat: (Int) -> T?,
        ): Pair<Int, T>? {
            resolveLive()?.let { return it }
            if (!allowCachedFallback) return null
            val fallbackEncoding = candidateEncodingsForBits(bits, sdkInt = sdkInt, allowFloat = allowFloat)
                .firstOrNull() ?: return null
            return buildFormat(fallbackEncoding)?.let { fallbackEncoding to it }
        }

        /**
         * Picks a streaming buffer size below AOSP's 100 ms `AudioTrack.shouldEnablePowerSaving`
         * threshold so Android does not auto-inject `FLAG_DEEP_BUFFER` (which steers linear PCM
         * onto the `deep_buffer` mixer instead of `direct_pcm`), while still respecting [minimumBytes]
         * and frame alignment.
         *
         * When a DAP HAL's own minimum already exceeds 100 ms (e.g. HiBy R4 `direct_pcm` at
         * 200-284 ms), staying at `1x minAligned` gives no deep-buffer benefit and starves
         * DMA double-buffering, so this branch uses `maxOf(2x minAligned, 500 ms)` instead.
         */
        internal fun directBufferBytes(rate: Int, frameBytes: Int, minimumBytes: Int): Int {
            val frame = frameBytes.toLong().coerceAtLeast(1L)
            val deepBufferThreshold = (rate.toLong() * DEEP_BUFFER_THRESHOLD_MS / 1_000L) * frame
            val maxBelowDeepBuffer = ((deepBufferThreshold - frame) / frame).coerceAtLeast(1L) * frame
            val targetBytes = (rate.toLong() * DIRECT_BUFFER_TARGET_MS / 1_000L) * frame
            val minAligned = ((minimumBytes.toLong().coerceAtLeast(frame) + frame - 1L) / frame) * frame
            return if (minAligned <= maxBelowDeepBuffer) {
                minOf(maxOf(minAligned * 2L, targetBytes), maxBelowDeepBuffer).toInt()
            } else {
                val comfortableBytes = ((rate.toLong() * LARGE_MIN_BUFFER_TARGET_MS / 1_000L) * frame)
                val doubled = maxOf(minAligned * 2L, comfortableBytes)
                val maxAligned = (Int.MAX_VALUE.toLong() / frame) * frame
                minOf(doubled, maxAligned).toInt()
            }
        }

        private const val DEEP_BUFFER_THRESHOLD_MS = 100L
        private const val DIRECT_BUFFER_TARGET_MS = 90L
        private const val LARGE_MIN_BUFFER_TARGET_MS = 500L

        /**
         * `AudioTrack.getPerformanceMode()` reads the granted native output flags (`mFlags = output.flags`
         * in AOSP `AudioTrack.cpp`). A genuine `AUDIO_OUTPUT_FLAG_DIRECT` thread never carries
         * `DEEP_BUFFER` (`PERFORMANCE_MODE_POWER_SAVING`) or `FAST` (`PERFORMANCE_MODE_LOW_LATENCY`),
         * so any non-`NONE` performance mode proves Android routed the track to a mixer thread.
         * (Note: an unflagged `PRIMARY` mixer also reports `NONE`, so format/profile gating stays required.)
         */
        internal fun isMixerDowngraded(performanceMode: Int): Boolean =
            performanceMode != AudioTrack.PERFORMANCE_MODE_NONE

        internal fun candidateEncodingsForBits(
            bits: Int,
            sdkInt: Int = Build.VERSION.SDK_INT,
            allowFloat: Boolean = true,
        ): List<Int> = when (bits) {
            16 -> listOf(AudioFormat.ENCODING_PCM_16BIT)
            24 -> if (sdkInt >= 31) {
                if (allowFloat) {
                    listOf(AudioFormat.ENCODING_PCM_24BIT_PACKED, AudioFormat.ENCODING_PCM_FLOAT)
                } else {
                    listOf(AudioFormat.ENCODING_PCM_24BIT_PACKED)
                }
            } else {
                if (allowFloat) listOf(AudioFormat.ENCODING_PCM_FLOAT) else emptyList()
            }
            32 -> if (sdkInt >= 31) listOf(AudioFormat.ENCODING_PCM_32BIT) else emptyList()
            else -> emptyList()
        }

        private fun buildAudioFormatForEncoding(rate: Int, mask: Int, encoding: Int): AudioFormat? =
            runCatching {
                AudioFormat.Builder()
                    .setEncoding(encoding)
                    .setSampleRate(rate)
                    .setChannelMask(mask)
                    .build()
            }.getOrNull()

        private fun resolveSupportedAudioFormat(
            rate: Int,
            mask: Int,
            bits: Int,
            allowFloat: Boolean = true,
        ): Pair<Int, AudioFormat>? {
            for (encoding in candidateEncodingsForBits(bits, allowFloat = allowFloat)) {
                val format = buildAudioFormatForEncoding(rate, mask, encoding) ?: continue
                if (isDirectSupported(format)) return encoding to format
            }
            return null
        }

        private fun isDirectSupported(format: AudioFormat): Boolean =
            runCatching { queryDirectSupport(format) }.getOrDefault(false)

        internal fun isDirectSupportFlagGranted(supportFlags: Int): Boolean =
            (supportFlags and AudioManager.DIRECT_PLAYBACK_BITSTREAM_SUPPORTED) != 0

        private fun queryDirectSupport(format: AudioFormat): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                isDirectSupportFlagGranted(AudioManager.getDirectPlaybackSupport(format, ATTRIBUTES))
            } else {
                @Suppress("DEPRECATION")
                AudioTrack.isDirectPlaybackSupported(format, ATTRIBUTES)
            }
    }
}
