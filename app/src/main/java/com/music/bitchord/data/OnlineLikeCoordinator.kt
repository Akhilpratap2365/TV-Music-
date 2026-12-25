package com.music.bitchord.data

import android.content.Context
import com.music.bitchord.auth.AuthStore
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.hasYouTubeIdentity
import com.music.bitchord.data.model.isYouTubeVideoId
import com.music.bitchord.data.playlist.PlaylistInsertPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * Single process-wide write owner for YouTube Music likes and dislikes.
 *
 * Shared by Phone UI ([com.music.bitchord.ui.MainViewModel]), Android TV, and
 * Notification / Android Auto / Home Widget / Wear OS
 * ([com.music.bitchord.playback.session.SessionButtons]).
 *
 * Writes are serialized strictly per `videoId` so rapid Like -> Unlike -> Like
 * sequences never race or cancel unrelated songs, and every surface gets the
 * same cache update, library cleanup (`forgetFromLibrary`), and live UI sync.
 */
object OnlineLikeCoordinator {

    data class LikeMutationEvent(
        val listener: String?,
        val videoId: String,
        val status: LikeStatus,
        val previousConfirmed: LikeStatus,
        val song: Song?,
        val removedFromLibrary: Boolean,
    )

    private val defaultScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile internal var scope: CoroutineScope = defaultScope
    @Volatile internal var rateApi: suspend (String, LikeStatus) -> Result<Unit> =
        { videoId, status -> YtMusicRepository.rate(videoId, status) }
    @Volatile internal var forgetFromLibraryApi: suspend (String) -> Boolean =
        ::defaultForgetFromLibrary
    @Volatile internal var listenerProvider: (Context) -> String? = ::defaultListener
    @Volatile internal var snapshotLikeWriter: suspend (Context, String, String, LikeStatus, Song?) -> Unit =
        ::defaultWriteLikedSnapshot

    private val stateLock = Any()
    private var resetEpoch = 0L
    private val desiredStatuses = HashMap<String, LikeStatus>()
    private val inFlightJobs = HashMap<String, Job>()
    private val pendingSongs = HashMap<String, Song>()
    private val pendingRollbacks = HashMap<String, MutableList<() -> Unit>>()

    private val _events = MutableSharedFlow<LikeMutationEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<LikeMutationEvent> = _events.asSharedFlow()

    /** True while an explicit local tap for [videoId] is still reconciling with YouTube. */
    fun hasPendingMutation(videoId: String): Boolean = synchronized(stateLock) {
        desiredStatuses.containsKey(videoId) || inFlightJobs[videoId]?.isActive == true
    }

    /** Cancels all in-flight writes when switching accounts/profiles or signing out. */
    fun resetForListenerChange() {
        val jobs = synchronized(stateLock) {
            resetEpoch++
            val active = inFlightJobs.values.toList()
            inFlightJobs.clear()
            desiredStatuses.clear()
            pendingSongs.clear()
            pendingRollbacks.clear()
            active
        }
        jobs.forEach { it.cancel() }
    }

    /**
     * Applies [status] to [videoId] optimistically in [LikeState] and reconciles
     * serially per [videoId].
     */
    fun setLike(
        context: Context,
        videoId: String,
        status: LikeStatus,
        previousConfirmed: LikeStatus,
        song: Song? = null,
        listener: String? = null,
        songLookup: ((String) -> Song?)? = null,
        onRollback: (() -> Unit)? = null,
    ) {
        if (!videoId.isYouTubeVideoId()) return
        if (song != null && !song.hasYouTubeIdentity()) return

        val appContext = context.applicationContext ?: context
        val jobToStart: Job? = synchronized(stateLock) {
            val active = inFlightJobs[videoId]?.isActive == true
            if (previousConfirmed == status && !active && videoId !in desiredStatuses) {
                return@synchronized null
            }
            desiredStatuses[videoId] = status
            if (song != null) pendingSongs[videoId] = song
            if (onRollback != null) {
                pendingRollbacks.getOrPut(videoId) { mutableListOf() }.add(onRollback)
            }
            LikeState.set(videoId, status)
            if (active) return@synchronized null

            val myEpoch = resetEpoch
            lateinit var createdJob: Job
            createdJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                // Resolve active listener off the caller (main) thread and outside stateLock.
                val identity = listener ?: listenerProvider(appContext)
                var confirmedStatus = previousConfirmed
                try {
                    while (true) {
                        val (target, targetSong) = synchronized(stateLock) {
                            if (myEpoch != resetEpoch) return@launch
                            val next = desiredStatuses[videoId]
                            if (next == null || next == confirmedStatus) {
                                if (next == confirmedStatus) desiredStatuses.remove(videoId)
                                if (inFlightJobs[videoId] === createdJob) inFlightJobs.remove(videoId)
                                if (videoId !in desiredStatuses) {
                                    pendingSongs.remove(videoId)
                                    pendingRollbacks.remove(videoId)
                                }
                                return@launch
                            }
                            next to pendingSongs[videoId]
                        }
                        val resolvedSong = targetSong ?: songLookup?.invoke(videoId)
                        val result = try {
                            rateApi(videoId, target)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (err: Exception) {
                            Result.failure(err)
                        }
                        if (identity != listenerProvider(appContext)) break
                        if (result.isSuccess) {
                            val prevConfirmed = confirmedStatus
                            confirmedStatus = target
                            val sanitizedSong = resolvedSong?.copy(
                                setVideoId = null,
                                playlistAddedOrdinal = null,
                            )
                            if (identity != null) {
                                try {
                                    snapshotLikeWriter(appContext, identity, videoId, target, sanitizedSong)
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (_: Exception) {
                                    // Snapshot write failure must not undo a confirmed YouTube rating.
                                }
                            } else {
                                PlaylistSnapshotCache.notifyExternalPlaylistChange()
                            }
                            val unliked = prevConfirmed == LikeStatus.LIKE && target == LikeStatus.INDIFFERENT
                            val removedFromLibrary = if (unliked) {
                                try {
                                    forgetFromLibraryApi(videoId)
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (_: Exception) {
                                    false
                                }
                            } else {
                                false
                            }
                            if (identity != listenerProvider(appContext)) break
                            _events.emit(
                                LikeMutationEvent(
                                    listener = identity,
                                    videoId = videoId,
                                    status = target,
                                    previousConfirmed = prevConfirmed,
                                    song = sanitizedSong,
                                    removedFromLibrary = removedFromLibrary,
                                ),
                            )
                            val done = synchronized(stateLock) {
                                if (myEpoch != resetEpoch) {
                                    true
                                } else if (desiredStatuses[videoId] == target) {
                                    desiredStatuses.remove(videoId)
                                    if (inFlightJobs[videoId] === createdJob) inFlightJobs.remove(videoId)
                                    pendingSongs.remove(videoId)
                                    pendingRollbacks.remove(videoId)
                                    true
                                } else {
                                    false
                                }
                            }
                            if (done) break
                        } else {
                            val rollbacksToRun: List<() -> Unit>? = synchronized(stateLock) {
                                if (myEpoch != resetEpoch) {
                                    null
                                } else if (desiredStatuses[videoId] == target) {
                                    desiredStatuses.remove(videoId)
                                    if (inFlightJobs[videoId] === createdJob) inFlightJobs.remove(videoId)
                                    pendingSongs.remove(videoId)
                                    val callbacks = pendingRollbacks.remove(videoId).orEmpty()
                                    LikeState.set(videoId, confirmedStatus)
                                    callbacks
                                } else {
                                    null
                                }
                            }
                            if (rollbacksToRun != null) {
                                rollbacksToRun.forEach { it.invoke() }
                                break
                            }
                        }
                    }
                } finally {
                    val listenerMismatch = identity != listenerProvider(appContext)
                    synchronized(stateLock) {
                        if (myEpoch == resetEpoch && inFlightJobs[videoId] === createdJob) {
                            inFlightJobs.remove(videoId)
                            if (listenerMismatch) {
                                // Clear stale pending entry on listener mismatch so external deltas are never masked.
                                desiredStatuses.remove(videoId)
                            }
                            if (videoId !in desiredStatuses) {
                                pendingSongs.remove(videoId)
                                pendingRollbacks.remove(videoId)
                            }
                        }
                    }
                }
            }
            inFlightJobs[videoId] = createdJob
            createdJob
        }
        jobToStart?.start()
    }

    fun toggleLike(
        context: Context,
        videoId: String,
        currentStatus: LikeStatus,
        song: Song? = null,
        listener: String? = null,
        songLookup: ((String) -> Song?)? = null,
        onRollback: (() -> Unit)? = null,
    ) {
        val next = if (currentStatus == LikeStatus.LIKE) LikeStatus.INDIFFERENT else LikeStatus.LIKE
        setLike(
            context = context,
            videoId = videoId,
            status = next,
            previousConfirmed = currentStatus,
            song = song,
            listener = listener,
            songLookup = songLookup,
            onRollback = onRollback,
        )
    }

    internal fun resetDefaultsForTest() {
        resetForListenerChange()
        scope = defaultScope
        rateApi = { videoId, status -> YtMusicRepository.rate(videoId, status) }
        forgetFromLibraryApi = ::defaultForgetFromLibrary
        listenerProvider = ::defaultListener
        snapshotLikeWriter = ::defaultWriteLikedSnapshot
    }

    private suspend fun defaultForgetFromLibrary(videoId: String): Boolean {
        val menu = YtMusicRepository.songMenu(videoId).getOrNull() ?: return false
        val token = menu.removeFromLibraryToken?.takeIf { menu.inLibrary } ?: return false
        return YtMusicRepository.setLibraryStatus(token).isSuccess
    }

    private fun defaultListener(context: Context): String? {
        val auth = AuthStore(context.applicationContext ?: context)
        val account = auth.activeSession?.accountId ?: return null
        val profile = auth.resolvedActiveProfileId ?: return null
        return "$account:$profile"
    }

    private suspend fun defaultWriteLikedSnapshot(
        context: Context,
        listener: String,
        videoId: String,
        target: LikeStatus,
        sanitizedSong: Song?,
    ) {
        if (target == LikeStatus.LIKE) {
            if (sanitizedSong != null) {
                PlaylistSnapshotCache.recordLocalEdit(
                    context = context,
                    listener = listener,
                    browseId = YtMusicRepository.LIKED_MUSIC,
                    mutation = PlaylistSnapshotCache.pendingAdded(sanitizedSong, PlaylistInsertPosition.HEAD),
                ) { rows ->
                    if (rows.any { it.videoId == videoId }) rows
                    else listOf(sanitizedSong) + rows
                }.join()
            } else {
                PlaylistSnapshotCache.notifyExternalPlaylistChange()
                PlaylistSnapshotCache.requestSync(
                    context,
                    listener,
                    YtMusicRepository.LIKED_MUSIC,
                    force = false,
                )
            }
        } else {
            PlaylistSnapshotCache.recordLocalEdit(
                context = context,
                listener = listener,
                browseId = YtMusicRepository.LIKED_MUSIC,
                mutation = PlaylistSnapshotCache.pendingRemoved(videoId),
            ) { rows ->
                rows.filterNot { it.videoId == videoId }
            }.join()
        }
    }
}
