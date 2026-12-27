package com.music.bitchord.ui.viewmodel

import android.app.Application
import android.content.Context
import android.util.LruCache
import com.music.bitchord.R
import com.music.bitchord.data.LocalMediaRepository
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.StreamResolver
import com.music.bitchord.data.matchesSearch
import com.music.bitchord.data.model.EntityType
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchHistoryEntity
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.SearchHistory
import com.music.bitchord.data.sources.AddonSource
import com.music.bitchord.data.sources.QobuzSource
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.SourceResolver
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.playback.DirectSourceGate
import com.music.bitchord.playback.StreamChoice
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.SearchSource
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns YouTube search, debounced suggestions/typeahead media pipelines,
 * local library search, and addon search for [MainViewModel].
 */
internal class SearchViewModelDelegate(
    private val app: Application,
    private val scope: CoroutineScope,
    private val signedIn: StateFlow<Boolean>,
    private val indexedOrFetchLocalMusic: suspend (Context) -> List<Song>,
    private val text: (Int) -> String,
    private val friendlyError: (Throwable) -> String,
) {
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _results = MutableStateFlow<UiState<List<SearchResult>>?>(null)
    val results: StateFlow<UiState<List<SearchResult>>?> = _results.asStateFlow()

    /** The mixed YouTube Music result page is the fast, useful default. */
    private val _filter = MutableStateFlow(SearchFilter.ALL)
    val filter: StateFlow<SearchFilter> = _filter.asStateFlow()

    private val _searchLoadingMore = MutableStateFlow(false)
    val searchLoadingMore: StateFlow<Boolean> = _searchLoadingMore.asStateFlow()

    /** Increments once per first-page request so the UI can reset its list. */
    private val _searchScrollReset = MutableStateFlow(0)
    val searchScrollReset: StateFlow<Int> = _searchScrollReset.asStateFlow()

    /** True while a committed search is in flight — gates suggestion/media callbacks. */
    private var searchSubmitted = false

    private val _suggestions = MutableStateFlow<List<String>>(emptyList())
    val suggestions: StateFlow<List<String>> = _suggestions.asStateFlow()

    private val _typeaheadResults = MutableStateFlow<List<SearchResult>>(emptyList())
    val typeaheadResults: StateFlow<List<SearchResult>> = _typeaheadResults.asStateFlow()

    private val _searchSource = MutableStateFlow(SearchSource.YOUTUBE)
    val searchSource: StateFlow<SearchSource> = _searchSource.asStateFlow()

    private val _addonResults = MutableStateFlow<UiState<List<Song>>?>(null)
    val addonResults: StateFlow<UiState<List<Song>>?> = _addonResults.asStateFlow()
    private var addonSearchJob: Job? = null

    val addonSearchHistory: StateFlow<List<String>> = SearchHistory.addonRecent

    fun removeAddonSearch(query: String) = SearchHistory.removeAddonQuery(query)

    fun clearAddonSearchHistory() = SearchHistory.clearAddonQueries()

    /** Every track in the Local Music folder, read when the Library source is picked. */
    private val _librarySongs = MutableStateFlow<UiState<List<Song>>>(UiState.Loading)

    val libraryResults: StateFlow<UiState<List<Song>>?> = combine(_librarySongs, _query) { state, query ->
        val term = query.trim()
        when {
            term.isEmpty() -> null
            state is UiState.Success -> {
                val searchTerm = com.music.bitchord.data.SearchTerm(term)
                UiState.Success(state.data.filter { it.matchesSearch(searchTerm) })
            }
            else -> state
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    val searchHistory: StateFlow<List<SearchHistoryEntity>> = SearchHistory.recent

    private val searchRequests = MutableSharedFlow<SearchRequest>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private val suggestRequests = MutableSharedFlow<String>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private val newestRequestId = AtomicLong(0L)

    private data class SearchCacheEntry(
        val rows: List<SearchResult>,
        val continuation: String?,
    )

    private data class SearchSession(
        val key: String,
        val requestId: Long,
        val filter: SearchFilter,
        val continuation: String?,
    )

    private val searchCache = LruCache<String, SearchCacheEntry>(MainViewModel.SEARCH_CACHE_ENTRIES)
    private var searchSession: SearchSession? = null

    fun startPipelines() {
        startSearchPipeline()
        startSuggestPipeline()
        startTypeaheadMediaPipeline()
    }

    fun clearLibrarySongs() {
        _librarySongs.value = UiState.Error(text(R.string.local_not_scanned_yet))
    }

    fun onIndexedLocalSongsUpdated(songs: List<Song>) {
        val scanMode = AppSettings.localMusicScanMode.value
        if (scanMode != com.music.bitchord.data.settings.LocalMusicScanMode.NOT_CONFIGURED) {
            if (songs.isNotEmpty() || _librarySongs.value is UiState.Success) {
                _librarySongs.value = UiState.Success(songs)
            }
        }
    }

    fun findKnownSong(videoId: String): Song? {
        (_results.value as? UiState.Success)?.data?.forEach { hit ->
            when (hit) {
                is SearchResult.Track -> if (hit.song.videoId == videoId) return hit.song
                is SearchResult.TopTrack -> if (hit.song.videoId == videoId) return hit.song
                else -> Unit
            }
        }
        _typeaheadResults.value.forEach { hit ->
            when (hit) {
                is SearchResult.Track -> if (hit.song.videoId == videoId) return hit.song
                is SearchResult.TopTrack -> if (hit.song.videoId == videoId) return hit.song
                else -> Unit
            }
        }
        return null
    }

    fun recordEntity(entity: SearchHistoryEntity) = SearchHistory.record(entity)

    fun recordSearch() {
        val q = _query.value.trim()
        if (q.isEmpty()) return
        // Prefer typeahead results — they are live and always available while typing.
        val fromTypeahead = _typeaheadResults.value.firstOrNull {
            it is SearchResult.TopTrack || it is SearchResult.Track
        }
        if (fromTypeahead is SearchResult.Track) {
            recordEntity(SearchHistoryEntity(
                id = fromTypeahead.song.videoId,
                title = fromTypeahead.song.title,
                subtitle = listOfNotNull(fromTypeahead.song.artist).joinToString(" · "),
                artworkUrl = fromTypeahead.song.thumbnailUrl,
                entityType = EntityType.TRACK,
                isVideo = fromTypeahead.song.isVideo,
            ))
            return
        }
        if (fromTypeahead is SearchResult.TopTrack) {
            recordEntity(SearchHistoryEntity(
                id = fromTypeahead.song.videoId,
                title = fromTypeahead.song.title,
                subtitle = listOfNotNull(fromTypeahead.song.artist).joinToString(" · "),
                artworkUrl = fromTypeahead.song.thumbnailUrl,
                entityType = EntityType.TRACK,
                isVideo = fromTypeahead.song.isVideo,
            ))
            return
        }
        // Fall back to committed search results.
        val topResult = (_results.value as? UiState.Success)?.data?.firstOrNull {
            it is SearchResult.TopTrack || it is SearchResult.Track
        }
        if (topResult is SearchResult.Track) {
            recordEntity(SearchHistoryEntity(
                id = topResult.song.videoId,
                title = topResult.song.title,
                subtitle = listOfNotNull(topResult.song.artist).joinToString(" · "),
                artworkUrl = topResult.song.thumbnailUrl,
                entityType = EntityType.TRACK,
                isVideo = topResult.song.isVideo,
            ))
        } else if (topResult is SearchResult.TopTrack) {
            recordEntity(SearchHistoryEntity(
                id = topResult.song.videoId,
                title = topResult.song.title,
                subtitle = listOfNotNull(topResult.song.artist).joinToString(" · "),
                artworkUrl = topResult.song.thumbnailUrl,
                entityType = EntityType.TRACK,
                isVideo = topResult.song.isVideo,
            ))
        } else {
            // Fallback: record as a raw-text entity for backwards compatibility
            recordEntity(SearchHistoryEntity(
                id = "q:$q",
                title = q,
                subtitle = "",
                artworkUrl = null,
                entityType = EntityType.TRACK,
            ))
        }
    }

    fun searchFor(term: String) {
        _query.value = term
        searchSubmitted = true
        _suggestions.value = emptyList()
        _typeaheadResults.value = emptyList()
        if (AppSettings.appMode.value == com.music.bitchord.data.settings.AppMode.LOCAL_ONLY) {
            _searchSource.value = SearchSource.LIBRARY
            return
        }
        runSearch()
    }

    fun removeSearch(id: String) = SearchHistory.remove(id)

    fun clearSearchHistory() = SearchHistory.clear()

    fun onQueryChange(newValue: String) {
        _query.value = newValue
        if (newValue.isBlank()) {
            searchSubmitted = false
            _suggestions.value = emptyList()
            _typeaheadResults.value = emptyList()
            _results.value = null
            addonSearchJob?.cancel()
            _addonResults.value = null
            _searchScrollReset.value += 1
            return
        }
        searchSubmitted = false
        if (AppSettings.appMode.value == com.music.bitchord.data.settings.AppMode.LOCAL_ONLY) {
            if (_searchSource.value != SearchSource.LIBRARY) _searchSource.value = SearchSource.LIBRARY
            return
        }
        if (_searchSource.value != SearchSource.YOUTUBE) return
        suggestRequests.tryEmit(newValue)
    }

    fun submitSearch() {
        val q = _query.value.trim()
        if (q.isEmpty() || _searchSource.value == SearchSource.LIBRARY) return
        searchSubmitted = true
        _suggestions.value = emptyList()
        _typeaheadResults.value = emptyList()
        if (_searchSource.value == SearchSource.ADDONS) {
            runAddonSearch(q)
            return
        }
        runSearch(refresh = true)
    }

    private fun runAddonSearch(q: String) {
        SearchHistory.recordAddonQuery(q)
        addonSearchJob?.cancel()
        _searchScrollReset.value += 1
        val addons = SourceRegistry.active().filter { it is AddonSource || it is QobuzSource }
        if (addons.isEmpty()) {
            _addonResults.value = UiState.Error(text(R.string.search_addons_none))
            return
        }
        _addonResults.value = UiState.Loading
        addonSearchJob = scope.launch {
            val perAddon = coroutineScope {
                addons.map { addon ->
                    async {
                        withTimeoutOrNull(ADDON_SEARCH_TIMEOUT_MS) {
                            runCatching { addon.search(q, limit = ADDON_SEARCH_LIMIT) }.getOrDefault(emptyList())
                        } ?: emptyList()
                    }
                }.map { it.await() }
            }
            val merged = buildList {
                val longest = perAddon.maxOfOrNull { it.size } ?: 0
                for (i in 0 until longest) perAddon.forEach { rows -> rows.getOrNull(i)?.let(::add) }
            }
            _addonResults.value = UiState.Success(merged)
        }
    }

    fun setSearchSource(source: SearchSource) {
        if (_searchSource.value == source) return
        _searchSource.value = source
        _suggestions.value = emptyList()
        _typeaheadResults.value = emptyList()
        _searchScrollReset.value += 1
        when (source) {
            SearchSource.LIBRARY -> loadLibrarySongs()
            SearchSource.YOUTUBE -> submitSearch()
            SearchSource.ADDONS -> if (_query.value.isNotBlank()) submitSearch()
        }
    }

    fun loadLibrarySongs() {
        scope.launch {
            if (AppSettings.localMusicScanMode.value == com.music.bitchord.data.settings.LocalMusicScanMode.NOT_CONFIGURED) {
                _librarySongs.value = UiState.Error(text(R.string.local_not_scanned_yet))
                return@launch
            }
            val useLegacy = com.music.bitchord.data.LocalStorageVolumes.shouldUseLegacyScan(
                app,
                AppSettings.localLegacyScanMode.value,
            )
            val hasSaf = AppSettings.localMusicScanMode.value == com.music.bitchord.data.settings.LocalMusicScanMode.SPECIFIC_FOLDERS &&
                AppSettings.localMusicFolders.value.any { it.isTreeUri }
            _librarySongs.value = if (!LocalMediaRepository.hasStoragePermission(app) && !hasSaf && !useLegacy) {
                UiState.Error(text(R.string.storage_required_read))
            } else {
                runCatching { indexedOrFetchLocalMusic(app) }.fold(
                    onSuccess = { songs ->
                        if (songs.isEmpty()) UiState.Error(text(R.string.no_local_audio_found))
                        else UiState.Success(songs)
                    },
                    onFailure = { UiState.Error(text(R.string.no_local_audio_found)) },
                )
            }
        }
    }

    fun onFilterChange(value: SearchFilter) {
        if (_filter.value == value) return
        _filter.value = value
        searchSubmitted = true
        runSearch()
    }

    private data class SearchRequest(
        val query: String,
        val filter: SearchFilter,
        val requestId: Long,
        val refresh: Boolean = false,
    )

    fun onMusicSourceChanged() {
        searchCache.evictAll()
        searchSession = null
        val q = _query.value.trim()
        if (q.isNotEmpty()) {
            val id = newestRequestId.incrementAndGet()
            _searchScrollReset.value += 1
            searchRequests.tryEmit(SearchRequest(q, _filter.value, id, refresh = true))
        } else {
            _results.value = null
        }
    }

    private fun cacheKey(query: String, filter: SearchFilter): String {
        val src = com.music.bitchord.data.settings.AppMusicSourceStore.activeSource.value.id
        return "$src:${filter.name}:$query"
    }

    private fun prefixMatch(query: String, filter: SearchFilter): List<SearchResult>? {
        val src = com.music.bitchord.data.settings.AppMusicSourceStore.activeSource.value.id
        val prefix = "$src:${filter.name}:"
        return searchCache.snapshot()
            .filterKeys { it.startsWith(prefix) && query.startsWith(it.removePrefix(prefix), true) }
            .maxByOrNull { it.key.length }
            ?.value
            ?.rows
    }

    private fun runSearch(refresh: Boolean = false) {
        val query = _query.value
        if (query.isBlank()) {
            newestRequestId.incrementAndGet()
            searchSession = null
            _searchLoadingMore.value = false
            _results.value = null
            return
        }
        val id = newestRequestId.incrementAndGet()
        _searchScrollReset.value += 1
        searchSession = null
        _searchLoadingMore.value = false
        searchRequests.tryEmit(SearchRequest(query, _filter.value, id, refresh))
    }

    private fun startSearchPipeline() = scope.launch {
        searchRequests
            .collectLatest { request ->
                val key = cacheKey(request.query, request.filter)
                val exact = searchCache.get(key)
                val cached = exact?.rows ?: prefixMatch(request.query, request.filter)
                _results.value = cached?.let { UiState.Success(it) } ?: UiState.Loading
                if (exact != null && !request.refresh) {
                    searchSession = SearchSession(key, request.requestId, request.filter, exact.continuation)
                    return@collectLatest
                }

                if (request.filter.requiresAuth && !signedIn.value) {
                    _results.value = UiState.Error(text(R.string.library_sign_in_description))
                    return@collectLatest
                }

                val activeSource = com.music.bitchord.data.settings.AppMusicSourceStore.activeSource.value
                val result = when (activeSource) {
                    com.music.bitchord.data.settings.AppMusicSource.SPOTIFY ->
                        com.music.bitchord.data.spotify.SpotifyAppRepository.search(request.query, request.filter)
                            .map { rows -> YtMusicRepository.SearchPage(rows, continuation = null) }
                    com.music.bitchord.data.settings.AppMusicSource.APPLE_MUSIC ->
                        com.music.bitchord.data.apple.AppleMusicAppRepository.search(request.query, request.filter)
                            .map { rows -> YtMusicRepository.SearchPage(rows, continuation = null) }
                    com.music.bitchord.data.settings.AppMusicSource.YOUTUBE_MUSIC ->
                        YtMusicRepository.searchPage(request.query, request.filter, anonymous = false)
                }
                if (request.requestId != newestRequestId.get()) return@collectLatest
                _results.value = result.fold(
                    onSuccess = { page -> published(page, key, request.requestId) },
                    onFailure = { failure -> UiState.Error(friendlyError(failure)) },
                )
            }
    }

    fun loadMoreSearchResults() {
        val session = searchSession ?: return
        val token = session.continuation ?: return
        if (_searchLoadingMore.value) return
        _searchLoadingMore.value = true
        scope.launch {
            val next = YtMusicRepository.searchContinuation(token, session.filter)
            val stillCurrent = searchSession == session && session.requestId == newestRequestId.get()
            if (stillCurrent) {
                next.onSuccess { page ->
                    val current = (_results.value as? UiState.Success)?.data.orEmpty()
                    val merged = (current + page.rows).distinctBy(::searchResultKey)
                    searchCache.put(session.key, SearchCacheEntry(merged, page.continuation))
                    searchSession = session.copy(continuation = page.continuation)
                    _results.value = UiState.Success(merged)
                }
                _searchLoadingMore.value = false
            }
        }
    }

    @OptIn(FlowPreview::class)
    private fun startSuggestPipeline() = scope.launch {
        fun stillWanted(input: String) = _query.value == input && !searchSubmitted

        suggestRequests
            .debounce(MainViewModel.SUGGEST_DEBOUNCE_MS)
            .collectLatest { input ->
                if (!stillWanted(input)) return@collectLatest
                val fetched = YtMusicRepository.searchSuggestions(input).getOrNull()
                    ?: return@collectLatest
                if (!stillWanted(input)) return@collectLatest
                _suggestions.value = listOf(input) +
                    fetched.filterNot { it.equals(input, ignoreCase = true) }
            }
    }

    @OptIn(FlowPreview::class)
    private fun startTypeaheadMediaPipeline() = scope.launch {
        suggestRequests
            .debounce(MainViewModel.TYPEAHEAD_MEDIA_DEBOUNCE_MS)
            .collectLatest { input ->
                if (input.isBlank()) {
                    _typeaheadResults.value = emptyList()
                    return@collectLatest
                }
                if (searchSubmitted) {
                    _typeaheadResults.value = emptyList()
                    return@collectLatest
                }
                val result = YtMusicRepository.searchTypeahead(input).getOrNull()
                if (_query.value != input || searchSubmitted) {
                    _typeaheadResults.value = emptyList()
                    return@collectLatest
                }
                _typeaheadResults.value = result?.rows.orEmpty().take(MainViewModel.TYPEAHEAD_MAX_RESULTS)
            }
    }

    private fun published(
        page: YtMusicRepository.SearchPage,
        key: String,
        requestId: Long,
    ): UiState<List<SearchResult>> {
        val rows = page.rows
        if (rows.isEmpty()) return UiState.Error(text(R.string.no_results))
        searchCache.put(key, SearchCacheEntry(rows, page.continuation))
        searchSession = SearchSession(key, requestId, _filter.value, page.continuation)
        prefetchTopResult(rows)
        return UiState.Success(rows)
    }

    private fun searchResultKey(row: SearchResult): String = when (row) {
        is SearchResult.TopTrack -> "v:${row.song.videoId}"
        is SearchResult.Track -> "v:${row.song.videoId}"
        is SearchResult.Browse -> "b:${row.item.browseId}"
    }

    @Suppress("unused")
    private suspend fun sourceResults(
        query: String,
        filter: SearchFilter,
    ): Pair<List<SearchResult>, List<SearchResult>> = coroutineScope {
        if (filter != SearchFilter.SONGS) return@coroutineScope emptyList<SearchResult>() to emptyList()
        val active = SourceRegistry.activeForPlayback()
        val youtubeRank = active.indexOfFirst { it.kind == SourceKind.YOUTUBE }
            .let { if (it < 0) active.size else it }

        val answers = active
            .filter { it.kind != SourceKind.YOUTUBE }
            .map { source ->
                source to async {
                    runCatching {
                        withTimeout(MainViewModel.SOURCE_SEARCH_TIMEOUT_MS) {
                            source.search(query, MainViewModel.SOURCE_SEARCH_LIMIT)
                        }
                    }.getOrDefault(emptyList())
                }
            }

        val above = mutableListOf<SearchResult>()
        val below = mutableListOf<SearchResult>()
        answers.forEach { (source, job) ->
            val rows = job.await().map { SearchResult.Track(it) }
            val rank = active.indexOfFirst { it.configId == source.configId }
            if (rank in 0 until youtubeRank) above += rows else below += rows
        }
        above to below
    }

    private fun prefetchTopResult(rows: List<SearchResult>) {
        val song = rows.firstNotNullOfOrNull {
            when (it) {
                is SearchResult.TopTrack -> it.song
                is SearchResult.Track -> it.song
                is SearchResult.Browse -> null
            }
        } ?: return
        if (DirectSourceGate.isActive()) return
        scope.launch {
            runCatching {
                val audio = song
                if (SourceRegistry.parseTrackKey(audio.videoId) != null) return@runCatching
                val warmed = SourceResolver.prefetchSubstitute(
                    TrackMatcher.Target(
                        title = audio.title,
                        artist = audio.artist,
                        durationSec = TrackMatcher.secondsOf(audio.durationText),
                        album = audio.albumName,
                        isExplicit = audio.isExplicit,
                        isVideo = audio.isVideo,
                    ),
                )
                if (warmed != null) {
                    StreamChoice.remember(audio.videoId, warmed, substituted = true)
                    return@runCatching
                }
                StreamResolver.resolve(audio.videoId)
            }
        }
    }

    private companion object {
        const val ADDON_SEARCH_TIMEOUT_MS = 12_000L
        const val ADDON_SEARCH_LIMIT = 20
    }
}
