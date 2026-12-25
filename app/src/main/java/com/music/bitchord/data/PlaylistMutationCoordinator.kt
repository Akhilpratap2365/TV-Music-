package com.music.bitchord.data

import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.model.Song
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Shared mutation coordinator for YouTube Music playlist edits.
 *
 * Centralizes:
 * - Definitive server refusal vs transient timeout classification so adding to a
 *   non-owned saved playlist fails fast instead of walking 200 pages while locking
 *   the picker sheet.
 * - Bounded timeout verification (`8s` cap) when an edit request actually times out.
 * - Per-(playlist, videoId) and per-playlist delete in-flight deduplication guards.
 * - Seed song sanitization so foreign `setVideoId`s never leak into newly created playlists.
 */
object PlaylistMutationCoordinator {

    private const val TIMEOUT_VERIFY_MS = 8_000L

    enum class AddOutcome { ADDED, ALREADY_THERE, FAILED, REFUSED_UNOWNED }

    data class SingleAddResult(
        val outcome: AddOutcome,
        val song: Song? = null,
        val setVideoId: String? = null,
    )

    data class ChunkAddResult(
        val accepted: List<Pair<Song, String?>>,
        val failedCount: Int,
        val refusedAsUnowned: Boolean,
    )

    private val inFlightAdds = ConcurrentHashMap.newKeySet<Pair<String, String>>()
    private val inFlightRemoves = ConcurrentHashMap.newKeySet<Pair<String, String>>()
    private val inFlightDeletes = ConcurrentHashMap.newKeySet<String>()
    private val playlistLocks = ConcurrentHashMap<String, Mutex>()

    /**
     * Serializes network mutations targeting the same [browseId] in FIFO order so
     * rapid Add -> Remove -> Add edits never race on YouTube, while edits to
     * different playlists remain concurrent.
     */
    suspend fun <T> withPlaylistLock(browseId: String, block: suspend () -> T): T =
        playlistLocks.computeIfAbsent(browseId) { Mutex() }.withLock { block() }

    /** True when [this] (or any cause) is an explicit YouTube Music edit refusal. */
    fun Throwable.isDefinitivePlaylistRefusal(): Boolean {
        var cur: Throwable? = this
        while (cur != null) {
            if (cur is Innertube.PlaylistEditRefusedException) return true
            cur = cur.cause
        }
        return false
    }

    /** True when [this] represents a transient transport/timeout error where YouTube may still have accepted the edit. */
    fun Throwable.isAmbiguousNetworkTimeout(): Boolean {
        if (isDefinitivePlaylistRefusal()) return false
        var cur: Throwable? = this
        while (cur != null) {
            if (cur is IOException || cur is TimeoutCancellationException) return true
            cur = cur.cause
        }
        return false
    }

    /** Strips source-playlist `setVideoId` / ordinal metadata before seeding a newly created playlist. */
    fun sanitizeForNewPlaylist(songs: List<Song>): List<Song> =
        songs.map { it.copy(setVideoId = null, playlistAddedOrdinal = null) }

    fun tryBeginAdd(browseId: String, videoId: String): Boolean =
        inFlightAdds.add(browseId to videoId)

    fun endAdd(browseId: String, videoId: String) {
        inFlightAdds.remove(browseId to videoId)
    }

    fun tryBeginRemove(browseId: String, entryKey: String): Boolean =
        inFlightRemoves.add(browseId to entryKey)

    fun endRemove(browseId: String, entryKey: String) {
        inFlightRemoves.remove(browseId to entryKey)
    }

    /** True when removing the track at [removedIndex] can change the 2x2 playlist collage. */
    fun shouldRefreshCollageAfterRemoval(removedIndex: Int, remainingCount: Int): Boolean =
        removedIndex in 0..3 || remainingCount <= 4

    fun tryBeginDelete(browseId: String): Boolean = inFlightDeletes.add(browseId)

    fun endDelete(browseId: String) {
        inFlightDeletes.remove(browseId)
    }

    suspend fun addSingleTrack(
        playlistId: String,
        browseId: String,
        song: Song,
        allowDuplicates: Boolean = false,
        addCall: suspend (String, List<String>) -> Result<Map<String, String>> = { pid, vids ->
            YtMusicRepository.addToPlaylist(pid, vids, allowDuplicates)
        },
        verifyListing: suspend (String) -> Result<List<Song>> = YtMusicRepository::allSongs,
    ): SingleAddResult {
        return addCall(playlistId, listOf(song.videoId)).fold(
            onSuccess = { returned ->
                SingleAddResult(
                    outcome = AddOutcome.ADDED,
                    song = song,
                    setVideoId = returned[song.videoId],
                )
            },
            onFailure = { error ->
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                if (error.isDefinitivePlaylistRefusal()) {
                    return@fold SingleAddResult(AddOutcome.REFUSED_UNOWNED)
                }
                if (!allowDuplicates && error.isAmbiguousNetworkTimeout()) {
                    val confirmed = withTimeoutOrNull(TIMEOUT_VERIFY_MS) {
                        verifyListing(browseId).getOrNull()
                    }?.firstOrNull { it.videoId == song.videoId }
                    if (confirmed != null) {
                        return@fold SingleAddResult(
                            outcome = AddOutcome.ADDED,
                            song = confirmed,
                            setVideoId = confirmed.setVideoId,
                        )
                    }
                }
                SingleAddResult(AddOutcome.FAILED)
            },
        )
    }

    suspend fun addTrackChunk(
        playlistId: String,
        browseId: String,
        chunk: List<Song>,
        allowDuplicates: Boolean = false,
        addCall: suspend (String, List<String>) -> Result<Map<String, String>> = { pid, vids ->
            YtMusicRepository.addToPlaylist(pid, vids, allowDuplicates)
        },
        verifyListing: suspend (String) -> Result<List<Song>> = YtMusicRepository::allSongs,
    ): ChunkAddResult {
        if (chunk.isEmpty()) return ChunkAddResult(emptyList(), 0, refusedAsUnowned = false)
        return addCall(playlistId, chunk.map { it.videoId }).fold(
            onSuccess = { returned ->
                ChunkAddResult(
                    accepted = chunk.map { it to returned[it.videoId] },
                    failedCount = 0,
                    refusedAsUnowned = false,
                )
            },
            onFailure = { error ->
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                if (error.isDefinitivePlaylistRefusal()) {
                    return@fold ChunkAddResult(
                        accepted = emptyList(),
                        failedCount = chunk.size,
                        refusedAsUnowned = true,
                    )
                }
                if (!allowDuplicates && error.isAmbiguousNetworkTimeout()) {
                    val confirmed = withTimeoutOrNull(TIMEOUT_VERIFY_MS) {
                        verifyListing(browseId).getOrNull()
                    }?.associateBy { it.videoId }.orEmpty()
                    val accepted = ArrayList<Pair<Song, String?>>()
                    var failed = 0
                    for (song in chunk) {
                        val entry = confirmed[song.videoId]
                        if (entry != null) accepted.add(entry to entry.setVideoId)
                        else failed++
                    }
                    return@fold ChunkAddResult(accepted, failed, refusedAsUnowned = false)
                }
                ChunkAddResult(emptyList(), chunk.size, refusedAsUnowned = false)
            },
        )
    }
}
