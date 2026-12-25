package com.music.bitchord.data

import com.music.bitchord.data.model.LikeStatus
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Ratings changed during this app session, shared by the UI and playback service.
 *
 * The library remains the source for ratings that were already known at load time;
 * these overrides win over it so a notification tap and a player-screen tap paint
 * the same result immediately.
 */
object LikeState {
    private val _overrides = MutableStateFlow<Map<String, LikeStatus>>(emptyMap())
    val overrides: StateFlow<Map<String, LikeStatus>> = _overrides.asStateFlow()

    /**
     * Incremented whenever [clear] resets the session (sign-out / account switch)
     * so surfaces like the home widget never fall back to a previous account's
     * persisted heart state.
     */
    private val _sessionGeneration = AtomicLong(0L)
    val sessionGeneration: Long get() = _sessionGeneration.get()

    fun set(videoId: String, status: LikeStatus) {
        _overrides.update { current ->
            if (current[videoId] == status) current else current + (videoId to status)
        }
    }

    /**
     * Records a rating read off a track's own menu, but only when the menu
     * actually states one. A missing like button or an absent rating (null)
     * must never overwrite what this session already knows — kept null
     * rather than INDIFFERENT so the two stay distinct — and an explicit
     * override already made this session always wins.
     */
    fun rememberStated(videoId: String, stated: LikeStatus?) {
        if (stated == null || stated == LikeStatus.INDIFFERENT) return
        _overrides.update { current ->
            if (videoId in current) current else current + (videoId to stated)
        }
    }

    /** Seeds only ratings not already changed explicitly during this session. */
    fun seedLiked(videoIds: Set<String>) {
        if (videoIds.isEmpty()) return
        _overrides.update { current ->
            var next: MutableMap<String, LikeStatus>? = null
            for (id in videoIds) {
                if (id !in current) {
                    if (next == null) next = LinkedHashMap(current)
                    next[id] = LikeStatus.LIKE
                }
            }
            next ?: current
        }
    }

    /** Applies externally discovered Liked Songs additions/removals so heart icons stay live. */
    fun applyExternalLikedDelta(added: Set<String>, removed: Set<String>) {
        if (added.isEmpty() && removed.isEmpty()) return
        _overrides.update { current ->
            var next: MutableMap<String, LikeStatus>? = null
            for (id in added) {
                if (current[id] != LikeStatus.LIKE) {
                    if (next == null) next = LinkedHashMap(current)
                    next[id] = LikeStatus.LIKE
                }
            }
            for (id in removed) {
                val existing = (next ?: current)[id]
                if (existing == LikeStatus.LIKE) {
                    if (next == null) next = LinkedHashMap(current)
                    next[id] = LikeStatus.INDIFFERENT
                }
            }
            next ?: current
        }
    }

    fun dislikedIds(): Set<String> =
        _overrides.value.filterValues { it == LikeStatus.DISLIKE }.keys

    fun clear() {
        _sessionGeneration.incrementAndGet()
        _overrides.value = emptyMap()
    }
}
