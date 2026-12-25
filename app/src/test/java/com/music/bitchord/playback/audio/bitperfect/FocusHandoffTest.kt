package com.music.bitchord.playback.audio.bitperfect

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusHandoffTest {
    private val focus = FocusHandoff()

    @Test
    fun aShortLossIsTakenUntilItEnds() {
        focus.onSuppression(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        assertTrue(focus.taken)
        focus.onSuppression(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        assertFalse(focus.taken)
        assertEquals(0, focus.listenerActions)
    }

    @Test
    fun aLastingLossIsTakenUntilTheListenerActs() {
        focus.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        assertTrue(focus.taken)
        focus.onPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        assertFalse(focus.taken)
        assertEquals(1, focus.listenerActions)
    }

    @Test
    fun aShortLossThatTurnsLastingStaysTaken() {
        focus.onSuppression(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        focus.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        focus.onSuppression(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        assertTrue(focus.taken)
    }

    @Test
    fun theListenersOwnPauseIsNotALoss() {
        focus.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        assertFalse(focus.taken)
        assertTrue(focus.playerPaused)
        focus.onPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        assertFalse(focus.playerPaused)
    }

    @Test
    fun onTakenCallbackFiresOncePerFocusLossTransition() {
        var callbacks = 0
        val tracked = FocusHandoff(onTaken = { callbacks++ })
        tracked.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        assertEquals(0, callbacks)

        tracked.onSuppression(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        assertEquals(1, callbacks)

        // Turning into lasting loss while already taken must not double-fire.
        tracked.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        assertEquals(1, callbacks)

        // Listener resumes, then another lasting loss fires again.
        tracked.onPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        assertFalse(tracked.taken)
        tracked.onPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        assertEquals(2, callbacks)
    }
}
