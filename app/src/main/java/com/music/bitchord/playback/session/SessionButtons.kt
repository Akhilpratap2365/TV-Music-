package com.music.bitchord.playback.session

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import com.music.bitchord.R
import com.music.bitchord.auth.SignedIn
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.OnlineLikeCoordinator
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.TrackMutationTarget
import com.music.bitchord.data.model.resolveMutationTarget
import com.music.bitchord.data.settings.AppMode
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.OriginalVersion
import com.music.bitchord.playback.QueueShuffle
import com.music.bitchord.playback.beginRadioQueue
import com.music.bitchord.playback.fromAutoplay
import com.music.bitchord.playback.hasYouTubeOriginal
import com.music.bitchord.playback.loadAutoplayTracks
import com.music.bitchord.playback.queue.SessionQueue
import com.music.bitchord.playback.queue.beginRadioQueue
import com.music.bitchord.playback.queue.saveQueueSnapshotImmediately
import com.music.bitchord.playback.toMediaItem
import com.music.bitchord.playback.toSong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.music.bitchord.data.model.Song

/** A full first page for an explicitly requested station. */
private const val INITIAL_STATION_TRACKS = 24

private fun Song.canStartStation(): Boolean =
    videoId.isNotBlank() &&
        !videoId.startsWith("content://") &&
        !videoId.startsWith("file://")

/** What [SessionButtons] needs from the player's owner, on the main thread. */
internal interface SessionButtonsHost {
        val context: Context
        val scope: CoroutineScope
        val player: ExoPlayer?
        val mediaSession: MediaLibrarySession?
        val queue: SessionQueue
}

/**
 * The buttons the notification, the car and other controllers show for the
 * playing track, and the two of them that act on it: Like and Station.
 */
internal class SessionButtons(host: SessionButtonsHost) : SessionButtonsHost by host {

    /**
     * Whether Like is offered for [item] — derived from [resolveMutationTarget]
     * so notification, car, widget, and watch match the phone UI and never offer
     * Like on unresolved Spotify placeholders or signed-out online tracks.
     */
    fun canLike(item: MediaItem?): Boolean {
        val song = item?.toSong() ?: return false
        val localOnly = AppSettings.appMode.value == AppMode.LOCAL_ONLY
        return song.resolveMutationTarget(SignedIn.state(context).value, localOnly) != TrackMutationTarget.NONE
    }

    /**
     * Known like status for [song] (`null` only when YouTube ratings have not been
     * seeded into this process yet and [MediaWidgetSnapshot] may hold a valid same-session fallback).
     */
    fun resolveLiked(song: Song?): Boolean? {
        if (song == null) return null
        val localOnly = AppSettings.appMode.value == AppMode.LOCAL_ONLY
        return when (song.resolveMutationTarget(SignedIn.state(context).value, localOnly)) {
            TrackMutationTarget.OFFLINE -> OfflinePlaylists.isLiked(song)
            TrackMutationTarget.YOUTUBE -> LikeState.overrides.value[song.videoId]?.let { it == LikeStatus.LIKE }
            TrackMutationTarget.NONE -> false
        }
    }

    /** Whether [item] is liked, by whichever of the two records owns it. */
    fun isLiked(item: MediaItem?): Boolean = resolveLiked(item?.toSong()) ?: false

    /** Favorite and Shuffle: the only actions shown on the phone notification. */
    private fun notificationButtons(): List<CommandButton> {
        val liked = isLiked(player?.currentMediaItem)
        // The icon constant tells controllers like Android Auto what the button
        // means; the custom drawable swaps Material's sharp star for the
        // player's rounded one on the notification itself.
        val favorite = if (!canLike(player?.currentMediaItem)) null else CommandButton.Builder(
            if (liked) CommandButton.ICON_STAR_FILLED else CommandButton.ICON_STAR_UNFILLED,
        )
            .setCustomIconResId(if (liked) R.drawable.ic_notification_star_filled else R.drawable.ic_notification_star)
            .setSessionCommand(SessionCommands.favoriteCommand)
            .setDisplayName("Favorite")
            .build()
        val shuffleEnabled = QueueShuffle.enabled.value
        val shuffle = CommandButton.Builder(
            if (shuffleEnabled) {
                CommandButton.ICON_SHUFFLE_ON
            } else {
                CommandButton.ICON_SHUFFLE_OFF
            },
        )
            // The player's own crossed strands, as with the star above; Previous
            // and Next follow it through res/drawable-anydpi-v4/media3_icon_*.
            .setCustomIconResId(
                if (shuffleEnabled) R.drawable.ic_notification_shuffle else R.drawable.ic_notification_shuffle_off,
            )
            .setSessionCommand(SessionCommands.shuffleCommand)
            .setDisplayName(if (shuffleEnabled) "Shuffle off" else "Shuffle on")
            .build()
        return listOfNotNull(favorite, shuffle)
    }

    /** Adds Radio/Revert for controllers with room for them, e.g. Android Auto. */
    private fun carButtons(): List<CommandButton> {
        val current = player?.currentMediaItem?.toSong()
        val station = current
            ?.takeIf { it.canStartStation() }
            ?.let {
                CommandButton.Builder(CommandButton.ICON_RADIO)
                    .setSessionCommand(SessionCommands.startStationCommand)
                    .setDisplayName(context.getString(R.string.start_radio))
                    .build()
            }
        val revert = current
            ?.takeIf {
                it.hasYouTubeOriginal() &&
                    !it.isDirectFilePlayback &&
                    !OriginalVersion.isPinned(it.videoId)
            }
            ?.let {
                CommandButton.Builder(CommandButton.ICON_SYNC)
                    .setSessionCommand(SessionCommands.revertToOriginalCommand)
                    .setDisplayName(context.getString(R.string.revert_to_original))
                    .build()
            }
        return notificationButtons() + listOfNotNull(station, revert)
    }

    /**
     * Pushes the current button state to every surface: Favorite/Shuffle on
     * the phone, plus Radio/Revert while a car is connected.
     *
     * The phone's media panel, Android Auto and a car's own media centre all
     * read the platform session's custom actions, and Media3 has one slot for
     * those that both the broadcast layout and the notification controller's
     * override write into: whichever lands last wins. So both get the same
     * list. A broadcast that always carried the car buttons put Start radio
     * and Revert on the phone's panel and made its buttons flicker between
     * two and four, depending on which write a playback update caught.
     */
    fun refreshCustomLayouts() {
        val session = mediaSession ?: return
        val buttons = if (carControllers.isEmpty()) notificationButtons() else carButtons()
        session.setCustomLayout(buttons)
        // The broadcast reaches the notification controller and the platform
        // session too, but only this per-controller call republishes the
        // platform playback state straight away.
        session.getMediaNotificationControllerInfo()?.let { session.setCustomLayout(it, buttons) }
    }

    /**
     * Replaces everything around the current track with its YouTube Music
     * radio. The playing item itself is retained, so asking from Android Auto
     * does not restart the song or lose the current position.
     */
    fun startStationFromSession() {
        val originalPlayer = player ?: return
        val currentItem = originalPlayer.currentMediaItem ?: return
        val seed = currentItem.toSong().takeIf { it.canStartStation() } ?: return
        val originalManualQueue = (0 until originalPlayer.mediaItemCount)
            .map { originalPlayer.getMediaItemAt(it) }
            .filterNot { it.fromAutoplay }
            .map { it.mediaId }

        stationActionJob?.cancel()
        stationActionJob = scope.launch {
            val radioSeed = seed.copy(radioName = seed.title)
            val related = loadAutoplayTracks(
                existing = listOf(radioSeed),
                seedSong = radioSeed,
                limit = INITIAL_STATION_TRACKS,
            ).getOrElse {
                TrackLog.w(
                    "BitChord",
                    "Android Auto station failed: ${it.message}",
                    about = seed.videoId,
                )
                return@launch
            }
            if (related.isEmpty()) return@launch

            val activePlayer = player ?: return@launch
            val activeManualQueue = (0 until activePlayer.mediaItemCount)
                .map { activePlayer.getMediaItemAt(it) }
                .filterNot { it.fromAutoplay }
                .map { it.mediaId }
            if (activePlayer.currentMediaItem?.mediaId != currentItem.mediaId ||
                activeManualQueue != originalManualQueue
            ) {
                return@launch
            }

            queue.beginRadioQueue()
            val currentIndex = activePlayer.currentMediaItemIndex
            // Station first, old tail after, so the current track is never
            // briefly last and AutoPlay does not append this radio again.
            activePlayer.addMediaItems(currentIndex + 1, related.map { it.toMediaItem() })
            val oldTail = currentIndex + 1 + related.size
            if (oldTail < activePlayer.mediaItemCount) {
                activePlayer.removeMediaItems(oldTail, activePlayer.mediaItemCount)
            }
            if (currentIndex > 0) activePlayer.removeMediaItems(0, currentIndex)
            queue.saveQueueSnapshotImmediately(activePlayer)
        }
    }

    fun toggleFavoriteFromNotification(videoId: String) {
        val previous = LikeState.overrides.value[videoId] ?: LikeStatus.INDIFFERENT
        val activePlayer = player
        val currentSong = activePlayer?.currentMediaItem?.toSong()
            ?.takeIf { it.videoId == videoId }
            ?: activePlayer?.let { p ->
                (0 until p.mediaItemCount).firstNotNullOfOrNull { idx ->
                    p.getMediaItemAt(idx).takeIf { it.mediaId == videoId }?.toSong()
                }
            }
        OnlineLikeCoordinator.toggleLike(
            context = context,
            videoId = videoId,
            currentStatus = previous,
            song = currentSong,
            onRollback = {
                scope.launch { refreshCustomLayouts() }
                TrackLog.w("BitChord", "notification favorite failed; rolled back", about = videoId)
            },
        )
        refreshCustomLayouts()
    }

    private var stationActionJob: Job? = null

    /** Android Auto / Automotive controllers currently connected to the session. */
    val carControllers = mutableSetOf<MediaSession.ControllerInfo>()

    /** Android Auto phone-projection companion controllers (`gearhead`) currently connected. */
    val autoCompanionControllers = mutableSetOf<MediaSession.ControllerInfo>()
}
