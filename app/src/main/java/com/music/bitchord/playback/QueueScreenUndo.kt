package com.music.bitchord.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

const val ACTION_QUEUE_REMOVE_WITH_UNDO = "com.music.bitchord.action.QUEUE_REMOVE_WITH_UNDO"
const val ACTION_QUEUE_REMOVE_ENTRIES_WITH_UNDO = "com.music.bitchord.action.QUEUE_REMOVE_ENTRIES_WITH_UNDO"
const val ACTION_QUEUE_CLEAR_WITH_UNDO = "com.music.bitchord.action.QUEUE_CLEAR_WITH_UNDO"
const val ACTION_QUEUE_UNDO = "com.music.bitchord.action.QUEUE_UNDO"
const val ACTION_QUEUE_MOVE_ITEM = "com.music.bitchord.action.QUEUE_MOVE_ITEM"
const val ACTION_SYNC_PLAYLIST_QUEUE_EDIT = "com.music.bitchord.action.SYNC_PLAYLIST_QUEUE_EDIT"
const val EXTRA_QUEUE_UNDO_TOKEN = "bitchord.queueUndo.token"
const val EXTRA_QUEUE_CLEAR_TIER = "bitchord.queueClear.tier"
const val EXTRA_QUEUE_MOVE_FROM = "bitchord.queueMove.from"
const val EXTRA_QUEUE_MOVE_TO = "bitchord.queueMove.to"
const val EXTRA_PLAYLIST_SYNC_BROWSE_ID = "bitchord.playlistSync.browseId"
const val EXTRA_PLAYLIST_SYNC_KIND = "bitchord.playlistSync.kind"
const val EXTRA_PLAYLIST_SYNC_REMOVED_VIDEO_ID = "bitchord.playlistSync.removedVideoId"
const val EXTRA_PLAYLIST_SYNC_REMOVED_SET_ID = "bitchord.playlistSync.removedSetId"
const val EXTRA_PLAYLIST_SYNC_ORDERED_IDS = "bitchord.playlistSync.orderedIds"
const val EXTRA_QUEUE_BULK_MEDIA_IDS = "bitchord.queueBulk.mediaIds"
const val EXTRA_QUEUE_BULK_ENTRY_IDS = "bitchord.queueBulk.entryIds"
const val EXTRA_QUEUE_BULK_ENTRY_ID_PRESENT = "bitchord.queueBulk.entryIdPresent"
const val EXTRA_QUEUE_BULK_OCCURRENCES = "bitchord.queueBulk.occurrences"
const val EXTRA_QUEUE_NO_UNDO = "bitchord.queueBulk.noUndo"

/** Process-local, latest-only UI feedback; never persisted or sent to a party. */
data class QueueUndoNotice(val token: String, val message: String)

object QueueScreenUndo {
    private val mutableNotice = MutableStateFlow<QueueUndoNotice?>(null)
    val notice: StateFlow<QueueUndoNotice?> = mutableNotice.asStateFlow()

    internal fun publish(notice: QueueUndoNotice) {
        mutableNotice.value = notice
    }

    internal fun clear() {
        mutableNotice.value = null
    }
}
