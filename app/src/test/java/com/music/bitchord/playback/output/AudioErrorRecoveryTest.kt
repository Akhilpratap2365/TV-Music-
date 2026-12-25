package com.music.bitchord.playback.output

import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.audio.AudioSink
import com.music.bitchord.playback.audio.bitperfect.RawDsdFallbackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioErrorRecoveryTest {
    private var now = 0L
    private val recovery = AudioErrorRecovery { now }

    @Test
    fun repeatedFailuresClimbTheLadderAndStop() {
        assertEquals(AudioErrorRecovery.Step.RETRY, recovery.next())
        assertEquals(AudioErrorRecovery.Step.SYSTEM_DEFAULT, recovery.next())
        repeat(5) { assertEquals(AudioErrorRecovery.Step.STOP, recovery.next()) }
    }

    @Test
    fun aQuietSpellOrANewOutputStartsOver() {
        repeat(3) { recovery.next() }
        now += AudioErrorRecovery.QUIET_MS + 1
        assertEquals(AudioErrorRecovery.Step.RETRY, recovery.next())
        recovery.next()
        recovery.reset()
        assertEquals(AudioErrorRecovery.Step.RETRY, recovery.next())
    }

    @Test
    fun onlyAudioOutputErrorsAreTheOutputs() {
        assertTrue(AudioErrorRecovery.isOutputError(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))
        assertTrue(AudioErrorRecovery.isOutputError(PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED))
        assertFalse(AudioErrorRecovery.isOutputError(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        assertFalse(AudioErrorRecovery.isOutputError(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertFalse(AudioErrorRecovery.isOutputError(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED))
    }

    @Test
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun stuckPlayingTimeoutRoutesToOutputRecoveryButBufferingTimeoutDoesNot() {
        val stuckPlaying = androidx.media3.common.util.StuckPlayerException(
            androidx.media3.common.util.StuckPlayerException.STUCK_PLAYING_NO_PROGRESS,
            10_000,
        )
        val stuckNotEnding = androidx.media3.common.util.StuckPlayerException(
            androidx.media3.common.util.StuckPlayerException.STUCK_PLAYING_NOT_ENDING,
            10_000,
        )
        val stuckBuffering = androidx.media3.common.util.StuckPlayerException(
            androidx.media3.common.util.StuckPlayerException.STUCK_BUFFERING_NO_PROGRESS,
            10_000,
        )
        assertTrue(AudioErrorRecovery.isStuckPlayingError(PlaybackException.ERROR_CODE_TIMEOUT, stuckPlaying))
        assertFalse(AudioErrorRecovery.isStuckPlayingError(PlaybackException.ERROR_CODE_TIMEOUT, stuckNotEnding))
        assertTrue(
            AudioErrorRecovery.isStuckPlayingError(
                PlaybackException.ERROR_CODE_TIMEOUT,
                RuntimeException("wrapped", stuckPlaying),
            ),
        )
        assertTrue(
            AudioErrorRecovery.isOutputError(
                PlaybackException("stuck playing", stuckPlaying, PlaybackException.ERROR_CODE_TIMEOUT),
            ),
        )
        assertFalse(
            AudioErrorRecovery.isOutputError(
                PlaybackException("stuck buffering", stuckBuffering, PlaybackException.ERROR_CODE_TIMEOUT),
            ),
        )
        assertFalse(AudioErrorRecovery.isStuckPlayingError(PlaybackException.ERROR_CODE_TIMEOUT, stuckBuffering))
        assertFalse(
            AudioErrorRecovery.isStuckPlayingError(
                PlaybackException.ERROR_CODE_TIMEOUT,
                java.net.SocketTimeoutException("read timed out"),
            ),
        )
        assertFalse(AudioErrorRecovery.isStuckPlayingError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, stuckPlaying))
    }

    @Test
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun rawDsdFallbackRecoveryIsStrikeFreeOncePerWindowAndEscalatesOnRepeat() {
        val writeErr = AudioSink.WriteException(
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
            Format.Builder().setSampleMimeType("audio/x-rechord-dsd").build(),
            false,
        ).apply { initCause(RawDsdFallbackException("rate_not_offered", disconnected = false)) }
        val playbackErr = PlaybackException("raw dsd fallback", writeErr, PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED)
        val found = AudioErrorRecovery.findRawDsdFallback(playbackErr)
        assertNotNull(found)
        assertEquals("rate_not_offered", found!!.message)
        assertFalse(found.disconnected)

        val plainErr = PlaybackException("plain error", RuntimeException("io"), PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED)
        assertNull(AudioErrorRecovery.findRawDsdFallback(plainErr))

        now = 1_000L
        assertTrue(recovery.allowRawDsdFallback())
        assertTrue(recovery.retryPending)
        // A repeat inside the cooldown window must return false so normal escalation takes over.
        now += 500L
        assertFalse(recovery.allowRawDsdFallback())
        // Strike-free fallback must not have burned the RETRY step of next().
        assertEquals(AudioErrorRecovery.Step.RETRY, recovery.next())

        // After the window passes (or reset()), another strike-free fallback is allowed.
        now += AudioErrorRecovery.RAW_DSD_FALLBACK_WINDOW_MS + 1L
        assertTrue(recovery.allowRawDsdFallback())
        recovery.reset()
        assertTrue(recovery.allowRawDsdFallback())
    }
}
