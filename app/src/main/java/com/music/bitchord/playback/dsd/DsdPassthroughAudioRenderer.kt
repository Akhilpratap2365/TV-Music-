/*
 * Copyright (C) 2026 ReChord Project
 *
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 */
package com.music.bitchord.playback.dsd

import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.MediaClock
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.SampleStream

/**
 * Lightweight Media3 audio renderer for raw interleaved MSB-first DSD
 * passthrough (`audio/x-rechord-dsd`) directly into [AudioSink]
 * (`BitPerfectRoutingSink` -> `BitPerfectAudioSink` -> `UsbdacDirectTransport`).
 *
 * Claims a track ONLY when [audioSink] reports direct support for the raw DSD
 * format; otherwise returns `FORMAT_UNSUPPORTED_TYPE` so PCM fallback works
 * cleanly. Emits [AudioRendererEventListener.EventDispatcher.inputFormatChanged]
 * so `ExoPlayer.audioFormat`, `NerdStatsPublisher`, Now Playing badges, and
 * Discord Rich Presence see the exact DSD64-DSD512 format.
 */
@OptIn(UnstableApi::class)
internal class DsdPassthroughAudioRenderer(
    eventHandler: Handler?,
    eventListener: AudioRendererEventListener?,
    private val audioSink: AudioSink,
) : BaseRenderer(C.TRACK_TYPE_AUDIO), MediaClock {

    private val eventDispatcher = AudioRendererEventListener.EventDispatcher(eventHandler, eventListener)
    private val inputBuffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
    private var decoderCounters = DecoderCounters()
    private var inputFormat: Format? = null
    private var sinkConfigured = false
    private var inputEnded = false
    private var outputEnded = false
    private var hasPendingBuffer = false
    private var allowPositionDiscontinuity = false
    private var currentPositionUs = 0L

    override fun getName(): String = "DsdPassthroughAudioRenderer"

    override fun getMediaClock(): MediaClock = this

    override fun supportsFormat(format: Format): Int {
        if (format.sampleMimeType != DsdFormat.RAW_DSD_MIME) {
            return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
        }
        return if (audioSink.supportsFormat(format)) {
            RendererCapabilities.create(C.FORMAT_HANDLED)
        } else {
            RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)
        }
    }

    override fun onEnabled(joining: Boolean, mayRenderStartOfStream: Boolean) {
        decoderCounters = DecoderCounters()
        eventDispatcher.enabled(decoderCounters)
        audioSink.setPlayerId(playerId)
        audioSink.setClock(clock)
    }

    override fun onPositionReset(positionUs: Long, joining: Boolean, sampleStreamIsReset: Boolean) {
        audioSink.flush()
        currentPositionUs = positionUs
        allowPositionDiscontinuity = true
        inputEnded = false
        outputEnded = false
        hasPendingBuffer = false
        inputBuffer.clear()
    }

    override fun onStarted() {
        audioSink.play()
    }

    override fun onStopped() {
        updateCurrentPosition()
        audioSink.pause()
    }

    override fun onDisabled() {
        inputFormat = null
        sinkConfigured = false
        hasPendingBuffer = false
        inputBuffer.clear()
        try {
            audioSink.reset()
        } finally {
            decoderCounters.ensureUpdated()
            eventDispatcher.disabled(decoderCounters)
        }
    }

    override fun onReset() {
        audioSink.reset()
    }

    override fun onRelease() {
        audioSink.release()
    }

    override fun isEnded(): Boolean = outputEnded && audioSink.isEnded

    override fun isReady(): Boolean = audioSink.hasPendingData() || (inputFormat != null && isSourceReady)

    override fun getPositionUs(): Long {
        if (state == STATE_STARTED) updateCurrentPosition()
        return currentPositionUs
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        // DSD bitstreams always play at 1.0x nominal speed.
        audioSink.playbackParameters = PlaybackParameters.DEFAULT
    }

    override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters.DEFAULT

    override fun handleMessage(messageType: Int, message: Any?) {
        when (messageType) {
            MSG_SET_VOLUME -> (message as? Float)?.let(audioSink::setVolume)
            MSG_SET_AUDIO_ATTRIBUTES -> (message as? AudioAttributes)?.let(audioSink::setAudioAttributes)
            MSG_SET_AUX_EFFECT_INFO -> (message as? AuxEffectInfo)?.let(audioSink::setAuxEffectInfo)
            MSG_SET_PREFERRED_AUDIO_DEVICE -> audioSink.setPreferredDevice(message as? android.media.AudioDeviceInfo)
            MSG_SET_AUDIO_SESSION_ID -> (message as? Int)?.let(audioSink::setAudioSessionId)
            else -> super.handleMessage(messageType, message)
        }
    }

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        if (outputEnded) {
            try {
                audioSink.playToEndOfStream()
            } catch (error: AudioSink.ConfigurationException) {
                throw createRendererException(error, error.format, PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED)
            } catch (error: AudioSink.InitializationException) {
                throw createRendererException(error, error.format, error.isRecoverable, PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED)
            } catch (error: AudioSink.WriteException) {
                throw createRendererException(error, error.format, error.isRecoverable, PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED)
            }
            return
        }

        if (inputFormat == null) {
            val holder = formatHolder
            holder.clear()
            val result = readSource(holder, inputBuffer, SampleStream.FLAG_REQUIRE_FORMAT)
            if (result == C.RESULT_FORMAT_READ) {
                onInputFormatChanged(requireNotNull(holder.format))
            } else {
                return
            }
        }

        if (!sinkConfigured) {
            val fmt = requireNotNull(inputFormat)
            try {
                audioSink.configure(AudioSink.AudioSinkConfig.Builder(fmt).build())
                sinkConfigured = true
            } catch (error: AudioSink.ConfigurationException) {
                throw createRendererException(error, fmt, PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED)
            }
        }

        try {
            while (true) {
                if (!hasPendingBuffer) {
                    if (inputEnded) {
                        audioSink.playToEndOfStream()
                        outputEnded = true
                        return
                    }
                    inputBuffer.clear()
                    val holder = formatHolder
                    holder.clear()
                    when (readSource(holder, inputBuffer, 0)) {
                        C.RESULT_FORMAT_READ -> {
                            onInputFormatChanged(requireNotNull(holder.format))
                            sinkConfigured = false
                            val fmt = requireNotNull(inputFormat)
                            audioSink.configure(AudioSink.AudioSinkConfig.Builder(fmt).build())
                            sinkConfigured = true
                            continue
                        }
                        C.RESULT_BUFFER_READ -> {
                            if (inputBuffer.isEndOfStream) {
                                inputEnded = true
                                continue
                            }
                            inputBuffer.flip()
                            hasPendingBuffer = true
                        }
                        else -> return
                    }
                }

                val data = inputBuffer.data
                if (data == null || !data.hasRemaining()) {
                    hasPendingBuffer = false
                    continue
                }
                val handled = audioSink.handleBuffer(data, inputBuffer.timeUs, /* encodedAccessUnitCount = */ 1)
                if (!handled) return
                hasPendingBuffer = false
                decoderCounters.renderedOutputBufferCount++
            }
        } catch (error: AudioSink.ConfigurationException) {
            throw createRendererException(error, inputFormat, PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED)
        } catch (error: AudioSink.InitializationException) {
            throw createRendererException(error, error.format, error.isRecoverable, PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED)
        } catch (error: AudioSink.WriteException) {
            throw createRendererException(error, error.format, error.isRecoverable, PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED)
        }
    }

    private fun onInputFormatChanged(format: Format) {
        inputFormat = format
        eventDispatcher.inputFormatChanged(format, /* decoderReuseEvaluation = */ null)
    }

    private fun updateCurrentPosition() {
        val newPositionUs = audioSink.getCurrentPositionUs(isEnded)
        if (newPositionUs != AudioSink.CURRENT_POSITION_NOT_SET) {
            currentPositionUs = if (allowPositionDiscontinuity) {
                newPositionUs
            } else {
                maxOf(currentPositionUs, newPositionUs)
            }
            allowPositionDiscontinuity = false
        }
    }
}
