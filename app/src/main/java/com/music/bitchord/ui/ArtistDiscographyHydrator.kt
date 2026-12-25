package com.music.bitchord.ui

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.UiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Hydrates an online YouTube Music artist's full song discography into the open
 * [DetailPage] stack, with per-artist deduplication and cancellation on pop/clear.
 */
internal class ArtistDiscographyHydrator(
    private val scope: CoroutineScope,
    private val detailStack: MutableStateFlow<List<DetailPage>>,
) {
    private val _loading = MutableStateFlow<Set<String>>(emptySet())
    val loading: StateFlow<Set<String>> = _loading.asStateFlow()
    private val jobs = HashMap<String, Job>()

    fun cancel(browseId: String) {
        jobs.remove(browseId)?.cancel()
        _loading.update { it - browseId }
    }

    fun cancelAll() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        _loading.value = emptySet()
    }

    fun loadAll(browseId: String) {
        if (jobs[browseId]?.isActive == true) return
        val page = detailStack.value.lastOrNull { it.browseId == browseId } ?: return
        if (page.type != BrowseType.ARTIST) return
        val baseSongs = (page.songs as? UiState.Success)?.data ?: return
        val hasReleases = page.sections.any { shelf ->
            shelf.items.any { it.browseId?.startsWith("MPREb") == true }
        }
        if (!hasReleases) return

        _loading.update { it + browseId }
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val hydrated = YtMusicRepository.artistAllSongs(
                    browseId = browseId,
                    baseSongs = baseSongs,
                    sections = page.sections,
                ) { batch ->
                    detailStack.update { stack ->
                        stack.map { current ->
                            if (current.browseId == browseId && current.songs is UiState.Success) {
                                current.copy(songs = UiState.Success(batch))
                            } else {
                                current
                            }
                        }
                    }
                }
                if (hydrated.size > baseSongs.size) {
                    detailStack.update { stack ->
                        stack.map { current ->
                            if (current.browseId == browseId && current.songs is UiState.Success) {
                                current.copy(songs = UiState.Success(hydrated))
                            } else {
                                current
                            }
                        }
                    }
                }
            } finally {
                if (jobs[browseId] === job) {
                    jobs.remove(browseId)
                    _loading.update { it - browseId }
                }
            }
        }
        jobs[browseId] = job
        job.start()
    }
}
