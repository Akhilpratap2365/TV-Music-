package com.music.bitchord.playback

import com.music.bitchord.data.model.QueueTier
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyQueueTierTest {

    @Test
    fun aSongQueuedOnPurposeIsSharedWithTheParty() {
        assertTrue(QueueTier.USER_QUEUE.isSharedInParty(partyAutoplayEnabled = false))
        assertTrue(QueueTier.USER_QUEUE.isSharedInParty(partyAutoplayEnabled = true))
        assertTrue(QueueTier.APPEND_QUEUE.isSharedInParty(partyAutoplayEnabled = false))
        assertTrue(QueueTier.APPEND_QUEUE.isSharedInParty(partyAutoplayEnabled = true))
    }

    @Test
    fun theRestOfAPlaylistOrAlbumStaysOut() {
        assertFalse(QueueTier.CONTEXT.isSharedInParty(partyAutoplayEnabled = false))
        assertFalse(QueueTier.CONTEXT.isSharedInParty(partyAutoplayEnabled = true))
    }

    @Test
    fun suggestedSongsAreSharedOnlyWhenPartyAutoplayIsEnabled() {
        assertFalse(QueueTier.AUTOPLAY.isSharedInParty(partyAutoplayEnabled = false))
        assertTrue(QueueTier.AUTOPLAY.isSharedInParty(partyAutoplayEnabled = true))
    }
}
