package com.music.bitchord.ui

import android.app.Application
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.music.bitchord.R
import com.music.bitchord.auth.AuthStore
import com.music.bitchord.auth.SignedIn
import com.music.bitchord.auth.GoogleAccountSession
import com.music.bitchord.auth.YouTubeProfile
import com.music.bitchord.auth.profileId
import com.music.bitchord.auth.sessionId
import com.music.bitchord.auth.adjacentProfile
import com.music.bitchord.data.AppUpdateChecker
import com.music.bitchord.data.LocalMediaRepository
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.LikedOrderStore
import com.music.bitchord.data.OnlineLikeCoordinator
import com.music.bitchord.data.PlaylistMembershipIndex
import com.music.bitchord.data.PlaylistMutationCoordinator
import com.music.bitchord.data.PlaylistSnapshotCache
import com.music.bitchord.data.model.hasYouTubeIdentity
import com.music.bitchord.data.model.isYouTubeVideoId
import com.music.bitchord.data.playlist.PlaylistInsertPosition
import com.music.bitchord.data.playlist.PlaylistMetadata
import com.music.bitchord.data.playlist.dedupeSongsByVideoId
import com.music.bitchord.data.playlist.isNewestFirstPlaylist
import com.music.bitchord.data.playlist.playlistEntryKey
import com.music.bitchord.data.playlist.preservePlaylistAddedOrder
import com.music.bitchord.data.playlist.removePlaylistEntry
import com.music.bitchord.playback.SessionTasteFeedback
import com.music.bitchord.data.TopPicks
import com.music.bitchord.data.stats.ArtistFacts
import com.music.bitchord.data.AppleArtistPhotos
import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.model.TopPick
import com.music.bitchord.data.model.TopPickKind
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.ReplayPeriod
import android.util.Log
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlin.coroutines.cancellation.CancellationException
import com.music.bitchord.data.model.SPOTIFY_MISSING_PREFIX
import com.music.bitchord.data.model.SPOTIFY_PENDING_PREFIX
import com.music.bitchord.data.spotify.SPOTIFY_PAGE_PREFIX
import com.music.bitchord.data.spotify.SpotifyImporter
import com.music.bitchord.data.spotify.SpotifyLibrary
import com.music.bitchord.data.spotify.SpotifyTrack
import com.music.bitchord.data.lyrics.EmbeddedLyrics
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.lyrics.LyricsRepository
import com.music.bitchord.data.lyrics.LyricsSource
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.navigation.AppNavigator
import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.innertube.PlaybackTracker
import com.music.bitchord.data.innertube.StreamResolver
import com.music.bitchord.auth.CapturedSession
import com.music.bitchord.auth.WebSessionMode
import com.music.bitchord.auth.BrowserSession
import com.music.bitchord.data.model.Account
import com.music.bitchord.data.model.AccountChannel
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.KeyedMix
import com.music.bitchord.data.model.withoutRepeatsOf
import com.music.bitchord.data.model.LibraryPage
import com.music.bitchord.data.model.LibraryState
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.MoodGenreSection
import com.music.bitchord.data.model.PlaylistPrivacy
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.SongMenu
import com.music.bitchord.data.model.SubscriptionState
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.UserPlaylist
import com.music.bitchord.data.model.SearchHistoryEntity
import com.music.bitchord.data.model.EntityType
import com.music.bitchord.data.settings.SearchHistory
import com.music.bitchord.download.Downloads
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import com.music.bitchord.data.sources.AddonSource
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.SourceResolver
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.playback.AudioCache
import com.music.bitchord.playback.BoundedContextRequests
import com.music.bitchord.playback.DirectSourceGate
import com.music.bitchord.playback.contextEntryKey
import com.music.bitchord.playback.StreamChoice
import com.music.bitchord.ui.screens.CACHE_FOLDER_BROWSE_ID
import com.music.bitchord.data.LocalGroup
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.OfflinePlaylists
import com.music.bitchord.data.matchesSearch
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import com.music.bitchord.ui.viewmodel.AccountSessionViewModelDelegate
import com.music.bitchord.ui.viewmodel.FeedViewModelDelegate
import com.music.bitchord.ui.viewmodel.LocalLibraryViewModelDelegate
import com.music.bitchord.ui.viewmodel.LyricsViewModelDelegate
import com.music.bitchord.ui.viewmodel.PlaylistManagementViewModelDelegate
import com.music.bitchord.ui.viewmodel.SearchViewModelDelegate

/** What the Search tab searches: YouTube Music, or the Local Music folder on this device. */
enum class SearchSource { YOUTUBE, LIBRARY, ADDONS }

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val authStore = AuthStore(app)

    // Process-wide, so the playback service offers Like on the same tracks.
    private val _signedIn = SignedIn.state(app)
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    // Shared state holders owned by MainViewModel and observed by internal delegates.
    // Declared ahead of all delegates so none receive an uninitialized reference.
    private val _history = MutableStateFlow<UiState<List<Song>>>(UiState.Loading)
    val history: StateFlow<UiState<List<Song>>> = _history.asStateFlow()

    private val _library = MutableStateFlow<UiState<LibraryPage>>(UiState.Loading)
    val library: StateFlow<UiState<LibraryPage>> = _library.asStateFlow()

    /**
     * Album / artist / playlist pages, as a stack — opening an artist from an
     * album page and pressing back returns to the album, not to search.
     */
    private val _detailStack = MutableStateFlow<List<DetailPage>>(emptyList())
    val detailStack: StateFlow<List<DetailPage>> = _detailStack.asStateFlow()

    /**
     * The open track menu's account state, or null while it is still being
     * fetched. Only one menu can be open at a time, so one slot is enough.
     */
    private val _songMenu = MutableStateFlow<SongMenu?>(null)
    val songMenu: StateFlow<SongMenu?> = _songMenu.asStateFlow()

    private var songMenuJob: Job? = null

    /** In-flight liked-library continuation sync — see [syncLikedMusic]. */
    private var likedSyncJob: Job? = null

    /** The account's own playlists, for the picker and the library tab. */
    private val _playlists = MutableStateFlow<List<UserPlaylist>>(emptyList())
    val playlists: StateFlow<List<UserPlaylist>> = _playlists.asStateFlow()

    private val _playlistsLoading = MutableStateFlow(false)
    val playlistsLoading: StateFlow<Boolean> = _playlistsLoading.asStateFlow()

    /**
     * Which playlists in this account's library the account actually made, by
     * browse id — see [com.music.bitchord.data.innertube.InnertubeParser.parsePlaylistOwned].
     */
    private val _playlistOwned = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val playlistOwned: StateFlow<Map<String, Boolean>> = _playlistOwned.asStateFlow()

    /**
     * Picker playlist list that hides playlists already confirmed non-owned
     * (`_playlistOwned[browseId] == false`), while keeping uninspected playlists
     * permissive so newly created or unvisited owned playlists are never hidden.
     */
    val editablePickerPlaylists: StateFlow<List<UserPlaylist>> =
        combine(_playlists, _playlistOwned) { list, owned ->
            list.filter { owned[it.browseId] != false }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // ---- Internal feature delegates -----------------------------------------

    private val accountDelegate: AccountSessionViewModelDelegate = AccountSessionViewModelDelegate(
        authStore = authStore,
        scope = viewModelScope,
        signedInState = _signedIn,
        libraryState = _library,
        historyState = _history,
        playlistsState = _playlists,
        playlistsLoadingState = _playlistsLoading,
        playlistOwnedState = _playlistOwned,
        songMenuState = _songMenu,
        cancelLikedSync = { likedSyncJob?.cancel() },
        clearOwnershipInFlight = { playlistManagementDelegate.clearOwnershipInFlight() },
        resetFeedsForListenerChange = { clearExplore -> feedDelegate.resetForListenerChange(clearExplore) },
        reloadFeedsAndLibraryForAccount = {
            feedDelegate.reloadExploreIfRequested()
            feedDelegate.loadHome()
            loadLibrary()
            loadPlaylists()
        },
        loadHomeAfterSignOut = { feedDelegate.loadHome() },
    )

    private val localDelegate: LocalLibraryViewModelDelegate = LocalLibraryViewModelDelegate(
        app = app,
        scope = viewModelScope,
        detailStack = _detailStack,
        onLibrarySongsCleared = { searchDelegate.clearLibrarySongs() },
        onIndexedLocalSongsUpdated = { songs -> searchDelegate.onIndexedLocalSongsUpdated(songs) },
        text = ::text,
    )

    private val searchDelegate: SearchViewModelDelegate = SearchViewModelDelegate(
        app = app,
        scope = viewModelScope,
        signedIn = signedIn,
        indexedOrFetchLocalMusic = localDelegate::indexedOrFetchLocalMusic,
        text = ::text,
        friendlyError = { it.friendly() },
    )

    private val lyricsDelegate: LyricsViewModelDelegate = LyricsViewModelDelegate(
        app = app,
        scope = viewModelScope,
    )

    private val feedDelegate: FeedViewModelDelegate = FeedViewModelDelegate(
        app = app,
        scope = viewModelScope,
        signedIn = signedIn,
        listenerKey = accountDelegate::listenerKey,
        playlistCacheListener = accountDelegate::playlistCacheListener,
        playlistsProvider = { _playlists.value },
        libraryProvider = { _library.value },
        fetchLibrary = ::fetchLibrary,
        text = ::text,
        friendlyError = { it.friendly() },
    )

    private val playlistManagementDelegate: PlaylistManagementViewModelDelegate = PlaylistManagementViewModelDelegate(
        app = app,
        scope = viewModelScope,
        signedIn = signedIn,
        libraryState = _library,
        detailStack = _detailStack,
        playlistsState = _playlists,
        playlistOwnedState = _playlistOwned,
        playlistCacheListener = accountDelegate::playlistCacheListener,
        requireSignIn = { requireSignIn() },
        markLibraryStale = { libraryStale = true },
        setPlaylistTitle = ::setPlaylistTitle,
        syncPlaylistPresentation = ::syncPlaylistPresentation,
        editPlaylistShelf = ::editPlaylistShelf,
        showPlaylistEditFailure = ::showPlaylistEditFailure,
        onDetailStackShrunk = { size -> navigator.onDetailStackShrunk(size) },
        applyLocalPlaylistAdds = ::applyLocalPlaylistAdds,
    )

    // ---- Delegated public StateFlows ----------------------------------------

    val home: StateFlow<UiState<List<HomeShelf>>> = feedDelegate.home
    val homeLoadingMore: StateFlow<Boolean> = feedDelegate.homeLoadingMore
    val homeRecentlyPlayedLoading: StateFlow<Boolean> = feedDelegate.homeRecentlyPlayedLoading
    val topPicks: StateFlow<List<TopPick>?> = feedDelegate.topPicks
    val topPicksLoading: StateFlow<Boolean> = feedDelegate.topPicksLoading
    val explore: StateFlow<UiState<List<MoodGenreSection>>> = feedDelegate.explore
    val exploreReleases: StateFlow<List<ShelfItem>> = feedDelegate.exploreReleases
    val mixes: StateFlow<UiState<List<KeyedMix>>> = feedDelegate.mixes
    val selectedMoodGenre: StateFlow<MoodGenre?> = feedDelegate.selectedMoodGenre
    val moodGenreShelves: StateFlow<UiState<List<HomeShelf>>> = feedDelegate.moodGenreShelves
    val refreshing: StateFlow<Set<Feed>> = feedDelegate.refreshing

    val query: StateFlow<String> = searchDelegate.query
    val results: StateFlow<UiState<List<SearchResult>>?> = searchDelegate.results
    val filter: StateFlow<SearchFilter> = searchDelegate.filter
    val searchLoadingMore: StateFlow<Boolean> = searchDelegate.searchLoadingMore
    val searchScrollReset: StateFlow<Int> = searchDelegate.searchScrollReset
    val suggestions: StateFlow<List<String>> = searchDelegate.suggestions
    val typeaheadResults: StateFlow<List<SearchResult>> = searchDelegate.typeaheadResults
    val searchSource: StateFlow<SearchSource> = searchDelegate.searchSource
    val addonResults: StateFlow<UiState<List<Song>>?> = searchDelegate.addonResults
    val addonSearchHistory: StateFlow<List<String>> = searchDelegate.addonSearchHistory
    val libraryResults: StateFlow<UiState<List<Song>>?> = searchDelegate.libraryResults
    val searchHistory: StateFlow<List<SearchHistoryEntity>> = searchDelegate.searchHistory

    fun removeAddonSearch(query: String) = searchDelegate.removeAddonSearch(query)
    fun clearAddonSearchHistory() = searchDelegate.clearAddonSearchHistory()

    val lyrics: StateFlow<List<LyricLine>?> = lyricsDelegate.lyrics
    val lyricsSource: StateFlow<LyricsSource?> = lyricsDelegate.lyricsSource
    val lyricsChecked: StateFlow<Boolean> = lyricsDelegate.lyricsChecked
    val lyricsProviderStates: StateFlow<Map<LyricsSource, LyricsProviderState>> = lyricsDelegate.lyricsProviderStates

    fun lyricsForVideoAlignment(videoId: String): List<LyricLine> =
        lyricsDelegate.lyricsForVideoAlignment(videoId)

    fun loadLyrics(
        videoId: String,
        title: String,
        artist: String,
        durationMs: Long,
        album: String? = null,
        localUri: String? = null,
    ) = lyricsDelegate.loadLyrics(videoId, title, artist, durationMs, album, localUri)

    fun selectLyricsProvider(source: LyricsSource) = lyricsDelegate.selectLyricsProvider(source)

    val account: StateFlow<Account?> = accountDelegate.account
    val channels: StateFlow<List<AccountChannel>> = accountDelegate.channels
    val channelsLoading: StateFlow<Boolean> = accountDelegate.channelsLoading
    val selectedChannelKey: StateFlow<String?> = accountDelegate.selectedChannelKey
    val selectedChannelName: StateFlow<String?> = accountDelegate.selectedChannelName
    val googleAccounts: StateFlow<List<GoogleAccountSession>> = accountDelegate.googleAccounts
    val activeAccountId: StateFlow<String?> = accountDelegate.activeAccountId
    val activeProfileId: StateFlow<String?> = accountDelegate.activeProfileId
    val accountSwitching: StateFlow<Boolean> = accountDelegate.accountSwitching

    val localRootPage: StateFlow<DetailPage> = localDelegate.localRootPage

    /**
     * The app's back stack: the routes pushed over the tabs, interleaved with
     * [detailStack]. Held here so it survives a configuration change along
     * with the release pages it is ordered against.
     */
    val navigator = AppNavigator(
        detailDepth = { _detailStack.value.size },
        popDetail = ::closeDetail,
        clearDetails = ::clearDetail,
    )

    /** UI-side continuation fetches that can be handed to the playback service. */
    private val fillInJobs = mutableMapOf<String, Job>()

    private val _releaseLibrary = MutableStateFlow<Map<String, LibraryState>>(emptyMap())

    /**
     * Library state of releases that are only a card on some page — the artist
     * page's top release — keyed by browse id. They have no page of their own on
     * the stack to carry it, so it is read off the release and kept here.
     */
    val releaseLibrary: StateFlow<Map<String, LibraryState>> = _releaseLibrary.asStateFlow()

    /** Reads whether the release [browseId] is saved, once; a no-op if already known. */
    fun loadReleaseLibrary(browseId: String) {
        if (browseId in _releaseLibrary.value) return
        viewModelScope.launch {
            YtMusicRepository.releaseLibraryState(browseId).getOrNull()?.let { state ->
                _releaseLibrary.value += (browseId to state)
            }
        }
    }

    /** Saves the release [browseId] to the library or takes it out, as [toggleLibrary] does for a page. */
    fun toggleReleaseLibrary(browseId: String) {
        if (!requireSignIn()) return
        viewModelScope.launch {
            val current = _releaseLibrary.value[browseId]
                ?: YtMusicRepository.releaseLibraryState(browseId).getOrNull()
                ?: return@launch
            val target = !current.saved
            _releaseLibrary.value += (browseId to current.copy(saved = target))
            if (YtMusicRepository.setSaved(current.playlistId, target).isSuccess) {
                libraryStale = true
            } else {
                _releaseLibrary.value += (browseId to current)
            }
        }
    }


    /** Set once per launch if GitHub has a release newer than this build. */
    val updateAvailable: StateFlow<AppUpdateChecker.UpdateInfo?> = AppUpdateChecker.available

    // ---- Ratings, library and playlists -------------------------------------

    /**
     * Ratings this session has set, which win over whatever the library feed
     * last said.
     *
     * Kept apart from the library rather than folded into it because the two
     * answer different questions: Liked Music is what YouTube knew when the
     * page was fetched, and this is what the user has done since. Layering
     * them ([likeStatuses]) means a tap shows immediately without the library
     * having to be re-fetched, and a later refresh can't undo it.
     */
    /** Every rating known for this account: the library's, then this session's. */
    val likeStatuses: StateFlow<Map<String, LikeStatus>> =
        combine(_library, LikeState.overrides) { library, overrides ->
            val liked = (library as? UiState.Success)?.data?.likedSongs
                ?.associate { it.videoId to LikeStatus.LIKE }
                .orEmpty()
            liked + overrides
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    fun likeStatusOf(videoId: String): LikeStatus =
        likeStatuses.value[videoId] ?: LikeStatus.INDIFFERENT

    /**
     * Sets (or clears) the thumbs rating on [videoId] via [OnlineLikeCoordinator]
     * so phone UI, TV, notification, widget, watch, and Android Auto share one
     * per-`videoId` serialized write owner.
     */
    fun setLike(videoId: String, status: LikeStatus, song: Song? = null) {
        if (!requireSignIn()) return
        if (!videoId.isYouTubeVideoId()) return
        if (song != null && !song.hasYouTubeIdentity()) return
        val previous = likeStatusOf(videoId)
        if (previous == status && !OnlineLikeCoordinator.hasPendingMutation(videoId)) return
        val listener = playlistCacheListener()
        val resolvedSong = (song ?: findKnownSong(videoId))?.copy(
            setVideoId = null,
            playlistAddedOrdinal = null,
        )
        if (status == LikeStatus.LIKE) {
            prependToLikedListsUi(videoId, resolvedSong)
            if (listener != null && resolvedSong != null) {
                PlaylistSnapshotCache.recordPendingOnly(
                    listener = listener,
                    browseId = YtMusicRepository.LIKED_MUSIC,
                    mutation = PlaylistSnapshotCache.pendingAdded(
                        resolvedSong,
                        com.music.bitchord.data.playlist.PlaylistInsertPosition.HEAD,
                    ),
                )
            }
        } else if (previous == LikeStatus.LIKE) {
            dropFromLikedListsUi(videoId)
            if (listener != null) {
                PlaylistSnapshotCache.recordPendingOnly(
                    listener = listener,
                    browseId = YtMusicRepository.LIKED_MUSIC,
                    mutation = PlaylistSnapshotCache.pendingRemoved(videoId),
                )
            }
        }
        OnlineLikeCoordinator.setLike(
            context = getApplication(),
            videoId = videoId,
            status = status,
            previousConfirmed = previous,
            song = song,
            listener = listener,
            songLookup = ::findKnownSong,
            onRollback = {
                // OnlineLikeCoordinator already restored LikeState to the true confirmed status.
                val rolledBackToLike = LikeState.overrides.value[videoId] == LikeStatus.LIKE
                if (listener != null) {
                    PlaylistSnapshotCache.clearPendingForVideo(listener, YtMusicRepository.LIKED_MUSIC, videoId)
                }
                viewModelScope.launch {
                    if (listener == null || listener == playlistCacheListener()) {
                        if (rolledBackToLike) {
                            prependToLikedListsUi(videoId, resolvedSong)
                        } else {
                            dropFromLikedListsUi(videoId)
                        }
                    }
                }
            },
        )
    }

    private fun applyConfirmedLikeEvent(event: OnlineLikeCoordinator.LikeMutationEvent) {
        if (event.listener != null && event.listener != playlistCacheListener()) return
        libraryStale = true
        feedDelegate.markFeaturedDirty()
        if (event.status == LikeStatus.LIKE) {
            (event.song ?: findKnownSong(event.videoId))?.let {
                SessionTasteFeedback.recordCompletedOrLiked(it, isLike = true)
            }
            prependToLikedListsUi(event.videoId, event.song)
        } else {
            if (event.status == LikeStatus.DISLIKE) {
                (event.song ?: findKnownSong(event.videoId))?.let(SessionTasteFeedback::recordDislike)
            }
            dropFromLikedListsUi(event.videoId)
        }
        if (event.removedFromLibrary) {
            _songMenu.value = _songMenu.value?.copy(inLibrary = false)
        }
    }

    private fun findKnownSong(videoId: String): Song? {
        _detailStack.value.forEach { page ->
            (page.songs as? UiState.Success)?.data?.firstOrNull { it.videoId == videoId }?.let { return it }
            page.suggestedSongs.firstOrNull { it.videoId == videoId }?.let { return it }
        }
        (_library.value as? UiState.Success)?.data?.let { lib ->
            lib.likedSongs.firstOrNull { it.videoId == videoId }?.let { return it }
            lib.librarySongs.firstOrNull { it.videoId == videoId }?.let { return it }
        }
        (_history.value as? UiState.Success)?.data?.firstOrNull { it.videoId == videoId }?.let { return it }
        return searchDelegate.findKnownSong(videoId)
    }

    /**
     * Prepends a newly liked track immediately into the Library Liked Music shelf
     * and any open Liked Music detail page. Snapshot cache writes are owned by
     * [OnlineLikeCoordinator].
     */
    private fun prependToLikedListsUi(videoId: String, song: Song?) {
        val resolved = (song ?: findKnownSong(videoId))?.copy(
            setVideoId = null,
            playlistAddedOrdinal = null,
        ) ?: return
        _library.update { state ->
            val library = (state as? UiState.Success)?.data
            if (library == null || library.likedSongs.any { it.videoId == videoId }) state
            else UiState.Success(library.copy(likedSongs = listOf(resolved) + library.likedSongs))
        }
        _detailStack.update { stack ->
            stack.map { page ->
                if (page.browseId != YtMusicRepository.LIKED_MUSIC) return@map page
                val songs = (page.songs as? UiState.Success)?.data ?: return@map page
                if (songs.any { it.videoId == videoId }) return@map page
                val newestRank = songs.mapIndexed { i, entry ->
                    entry.playlistAddedOrdinal ?: (songs.size - i).toLong()
                }.maxOrNull() ?: 0L
                page.copy(
                    songs = UiState.Success(
                        listOf(resolved.copy(playlistAddedOrdinal = newestRank + 1L)) + songs,
                    ),
                )
            }
        }
    }

    /**
     * Takes an un-liked or disliked track out of the Library Liked Music shelf
     * and any open Liked Music page. Snapshot cache writes are owned by
     * [OnlineLikeCoordinator].
     */
    private fun dropFromLikedListsUi(videoId: String) {
        _library.update { state ->
            val library = (state as? UiState.Success)?.data
            if (library == null || library.likedSongs.none { it.videoId == videoId }) state
            else UiState.Success(library.copy(likedSongs = library.likedSongs.filterNot { it.videoId == videoId }))
        }
        _detailStack.update { stack ->
            stack.map { page ->
                val songs = (page.songs as? UiState.Success)?.data
                if (page.browseId != YtMusicRepository.LIKED_MUSIC || songs == null) {
                    page
                } else {
                    page.copy(songs = UiState.Success(songs.filterNot { it.videoId == videoId }))
                }
            }
        }
    }

    /** The heart: liked becomes neutral, anything else becomes liked. */
    fun toggleLike(videoId: String, song: Song? = null) = setLike(
        videoId,
        if (likeStatusOf(videoId) == LikeStatus.LIKE) LikeStatus.INDIFFERENT else LikeStatus.LIKE,
        song = song,
    )

    /** As [toggleLike], for the thumb-down. */
    fun toggleDislike(videoId: String): LikeStatus? {
        if (!requireSignIn()) return null
        val previous = likeStatusOf(videoId)
        setLike(
            videoId,
            if (previous == LikeStatus.DISLIKE) {
                LikeStatus.INDIFFERENT
            } else {
                LikeStatus.DISLIKE
            },
        )
        return previous
    }

    /**
     * Saves the album or playlist [browseId] to the library, or takes it out.
     *
     * Written to the screen first and rolled back if YouTube refuses, for the
     * same reason [setLike] is: it is one tap on a page the user is looking at,
     * and a control that waits on a round trip before it changes reads as a tap
     * that missed.
     *
     * A page with no [DetailPage.library] is one YouTube never offered to save
     * — a local page, an auto-playlist, a generated mix — and the UI has no
     * control on it to have been tapped, so this is a no-op rather than a guess.
     */
    fun toggleLibrary(browseId: String) = playlistManagementDelegate.toggleLibrary(browseId)

    /**
     * Subscribes to the artist page [browseId]'s channel, or unsubscribes.
     *
     * The release equivalent is [toggleLibrary], and this behaves the same way:
     * optimistic, rolled back on refusal, and a no-op on a page whose header
     * never offered a subscribe button — a signed-out response among them.
     */
    fun toggleSubscription(browseId: String) {
        if (!requireSignIn()) return
        val current = _detailStack.value
            .firstOrNull { it.browseId == browseId }?.subscription ?: return
        val target = !current.subscribed
        setSubscribedOnPage(browseId, target)
        viewModelScope.launch {
            if (YtMusicRepository.setSubscribed(current.channelId, target).isSuccess) {
                // The Library tab's Subscriptions shelf is now out of date.
                libraryStale = true
            } else {
                setSubscribedOnPage(browseId, current.subscribed)
            }
        }
    }

    /** As [setSavedOnPage], for the artist header's subscribe button. */
    private fun setSubscribedOnPage(browseId: String, subscribed: Boolean) {
        _detailStack.value = _detailStack.value.map { page ->
            val subscription = page.subscription
            if (page.browseId != browseId || subscription == null) {
                page
            } else {
                page.copy(subscription = subscription.copy(subscribed = subscribed))
            }
        }
    }

    /**
     * Loads the account state behind an opening track menu — the library
     * tokens, and any rating the response happens to state.
     *
     * The rating is only ever taken when it *adds* something: a LIKE or a
     * DISLIKE the library couldn't have told us, such as a disliked track or
     * one liked past the tenth page of Liked Music. An INDIFFERENT is
     * discarded.
     *
     * That asymmetry is not fussiness. This lookup reads a watch queue, and a
     * watch queue routinely renders a liked track with no rating on it at all;
     * believing that silence downgraded songs sitting in Liked Music to
     * "not liked" a beat after their menu opened — the label changing under
     * the user, with no request sent and nothing removed.
     */
    fun loadSongMenu(videoId: String?) {
        songMenuJob?.cancel()
        _songMenu.value = null
        if (videoId == null || !_signedIn.value) return
        songMenuJob = viewModelScope.launch {
            val menu = YtMusicRepository.songMenu(videoId).getOrNull() ?: return@launch
            _songMenu.value = menu
            LikeState.rememberStated(videoId, menu.likeStatus)
        }
    }

    private fun songCountLabel(count: Int): String =
        getApplication<Application>().resources.getQuantityString(
            R.plurals.song_count_plural, count, count,
        )

    private fun existingPlaylistCount(browseId: String): Int? {
        val subtitle = _playlists.value.firstOrNull { it.browseId == browseId }?.subtitle
            ?: (_library.value as? UiState.Success)?.data?.shelves
                ?.firstOrNull { it.title == YtMusicRepository.PLAYLISTS_SHELF }
                ?.items?.firstOrNull { it.browseId == browseId }?.subtitle
        return PlaylistMetadata.fromHeader(subtitle).count
    }

    /** Re-fetched rather than cached for the session: playlists are edited here. */
    fun loadPlaylists() {
        if (!_signedIn.value || _playlistsLoading.value) return
        val identity = listenerKey()
        _playlistsLoading.value = true
        viewModelScope.launch {
            YtMusicRepository.userPlaylists().onSuccess { fetched ->
                if (identity == listenerKey()) {
                    val listener = playlistCacheListener()
                    val existingByBrowseId = _playlists.value.associateBy { it.browseId }
                    val reconciled = PlaylistSnapshotCache.reconcileUserPlaylists(listener, fetched)
                    _playlists.value = reconciled.map { pl ->
                        val local = existingByBrowseId[pl.browseId]
                        if (local != null && PlaylistSnapshotCache.hasPendingMutations(listener, pl.browseId)) {
                            pl.copy(
                                subtitle = local.subtitle.ifBlank { pl.subtitle },
                                thumbnailUrl = local.thumbnailUrl ?: pl.thumbnailUrl,
                            )
                        } else {
                            pl
                        }
                    }
                    if (listener != null && reconciled.isNotEmpty()) {
                        val cachedOwned = PlaylistSnapshotCache.cachedOwnershipMap(
                            getApplication(),
                            listener,
                            reconciled.map { it.browseId },
                        )
                        if (cachedOwned.isNotEmpty() && identity == listenerKey()) {
                            _playlistOwned.update { current ->
                                cachedOwned + current
                            }
                        }
                    }
                }
            }
            if (identity == listenerKey()) _playlistsLoading.value = false
        }
    }

    /**
     * The library feed's Playlists shelf, rewritten by [edit].
     *
     * Every playlist edit has to do this by hand, because the library tab reads
     * `_library` and nothing else — [playlists] is the picker's list, not the
     * tab's — so a rename that only updated that list left the card on screen
     * still bearing the old name.
     *
     * Re-fetching instead is what this replaces, and it did not work: YouTube's
     * `FEmusic_liked_playlists` is eventually consistent, and a fetch fired the
     * moment an edit returns reliably answers with the state from *before* it.
     * So the edit was applied, the feed denied it, and the denial is what
     * reached the screen — the bug this exists to fix. The re-fetch still
     * happens, via [libraryStale], once the tab is next opened and the feed has
     * caught up.
     *
     * A shelf that isn't there yet is created by [edit] returning rows for it
     * (a first playlist has no shelf to add to), and one left empty is dropped —
     * see [LibraryScreen], which draws the create tile with or without a shelf.
     */
    private fun editPlaylistShelf(edit: (List<ShelfItem>) -> List<ShelfItem>) {
        val page = (_library.value as? UiState.Success)?.data ?: return
        val existing = page.shelves.firstOrNull { it.title == YtMusicRepository.PLAYLISTS_SHELF }
        val items = edit(existing?.items.orEmpty())
        if (items == existing?.items) return
        val shelves = when {
            existing == null && items.isEmpty() -> return
            // No shelf yet: this is the account's first playlist, so the feed
            // has never had one to send. Leads the page, as the feed orders it.
            existing == null ->
                listOf(HomeShelf(YtMusicRepository.PLAYLISTS_SHELF, items)) + page.shelves
            // Emptied by deleting the last playlist. Dropped rather than left as
            // a heading over nothing; the create tile is drawn either way.
            items.isEmpty() -> page.shelves.filterNot { it === existing }
            else -> page.shelves.map { if (it === existing) existing.copy(items = items) else it }
        }
        _library.value = UiState.Success(page.copy(shelves = shelves))
    }

    /**
     * Restates a playlist's name everywhere it is currently drawn: its card in
     * the library, the picker's list, and its own open page — header and top
     * bar both, which read [DetailPage.title].
     */
    private fun setPlaylistTitle(playlist: UserPlaylist, title: String) {
        _playlists.value = _playlists.value.map {
            if (it.playlistId == playlist.playlistId) it.copy(title = title) else it
        }
        editPlaylistShelf { items ->
            items.map { if (it.browseId == playlist.browseId) it.copy(title = title) else it }
        }
        _detailStack.value = _detailStack.value.map {
            if (it.browseId == playlist.browseId) it.copy(title = title) else it
        }
    }

    /**
     * Propagates refreshed playlist cover art, title, or subtitle from a completed
     * cache update to the Library tab's Playlists shelf and the Add-to-Playlist picker.
     */
    private fun syncPlaylistPresentation(
        browseId: String,
        title: String?,
        subtitle: String?,
        thumbnailUrl: String?,
    ) {
        val nextTitle = title?.takeIf(String::isNotBlank)
        val nextSubtitle = subtitle?.takeIf(String::isNotBlank)
        val nextArt = thumbnailUrl?.takeIf(String::isNotBlank)
        if (nextTitle == null && nextSubtitle == null && nextArt == null) return
        val updatedPlaylists = _playlists.value.map { pl ->
            if (pl.browseId != browseId) pl
            else pl.copy(
                title = nextTitle ?: pl.title,
                subtitle = nextSubtitle ?: pl.subtitle,
                thumbnailUrl = nextArt ?: pl.thumbnailUrl,
            )
        }
        if (updatedPlaylists != _playlists.value) _playlists.value = updatedPlaylists
        editPlaylistShelf { items ->
            items.map { item ->
                if (item.browseId != browseId) item
                else item.copy(
                    title = nextTitle ?: item.title,
                    subtitle = nextSubtitle ?: item.subtitle,
                    thumbnailUrl = nextArt ?: item.thumbnailUrl,
                )
            }
        }
        _detailStack.value = _detailStack.value.map { page ->
            if (page.browseId != browseId || page.type != BrowseType.PLAYLIST) page
            else page.copy(
                title = nextTitle ?: page.title,
                subtitle = nextSubtitle ?: page.subtitle,
                thumbnailUrl = nextArt ?: page.thumbnailUrl,
            )
        }
    }

    /**
     * Adds [song] to every playlist in [playlists] — the picker's ticked rows —
     * and reports how each went, once, when they all have.
     *
     * Not optimistic, unlike a rating: the picker waits for an acknowledged
     * result, and a playlist that shows a track it turned out not to have taken
     * is worse than one that shows it a moment late.
     *
     * Known duplicates are checked against the open page or complete snapshot.
     * An uncached playlist is not scanned in full before the write: doing so
     * can make one tap wait through thousands of continuation rows.
     *
     * One at a time rather than all at once: a burst of parallel edits is
     * exactly what YouTube answers with a rate limit. The check is per playlist, so a track
     * already in one of them is skipped there and still added to the rest.
     */
    fun onlineDuplicatePlaylistIds(
        playlists: List<UserPlaylist>,
        songs: Collection<Song>,
    ): Set<String> = playlistManagementDelegate.onlineDuplicatePlaylistIds(playlists, songs)

    fun addToPlaylists(
        playlists: List<UserPlaylist>,
        song: Song,
        allowDuplicates: Boolean = false,
        onResult: (added: Int, alreadyThere: Int, failed: Int) -> Unit = { _, _, _ -> },
    ) {
        if (!requireSignIn() || playlists.isEmpty() || !song.hasYouTubeIdentity()) return onResult(0, 0, 1)
        viewModelScope.launch {
            val outcomes = playlists.map { addOne(it, song, allowDuplicates = allowDuplicates) }
            onResult(
                outcomes.count { it == PlaylistMutationCoordinator.AddOutcome.ADDED },
                outcomes.count { it == PlaylistMutationCoordinator.AddOutcome.ALREADY_THERE },
                outcomes.count {
                    it == PlaylistMutationCoordinator.AddOutcome.FAILED ||
                        it == PlaylistMutationCoordinator.AddOutcome.REFUSED_UNOWNED
                },
            )
        }
    }

    /** Adds [songs] to each selected playlist, serially, counting per-song outcomes rather than per-playlist multiples. */
    fun addSongsToPlaylists(
        playlists: List<UserPlaylist>,
        songs: List<Song>,
        allowDuplicates: Boolean = false,
        onResult: (added: Int, alreadyThere: Int, failed: Int) -> Unit = { _, _, _ -> },
    ) = playlistManagementDelegate.addSongsToPlaylists(playlists, songs, allowDuplicates, onResult)

    private suspend fun knownPlaylistSongs(browseId: String): List<Song> =
        playlistManagementDelegate.knownPlaylistSongs(browseId)

    private suspend fun addOne(
        playlist: UserPlaylist,
        song: Song,
        allowDuplicates: Boolean = false,
    ): PlaylistMutationCoordinator.AddOutcome {
        if (!PlaylistMutationCoordinator.tryBeginAdd(playlist.browseId, song.videoId)) {
            return PlaylistMutationCoordinator.AddOutcome.ALREADY_THERE
        }
        return try {
            PlaylistMutationCoordinator.withPlaylistLock(playlist.browseId) {
                if (!allowDuplicates && knownPlaylistSongs(playlist.browseId).any { it.videoId == song.videoId }) {
                    return@withPlaylistLock PlaylistMutationCoordinator.AddOutcome.ALREADY_THERE
                }
                val res = PlaylistMutationCoordinator.addSingleTrack(
                    playlistId = playlist.playlistId,
                    browseId = playlist.browseId,
                    song = song,
                    allowDuplicates = allowDuplicates,
                )
                when (res.outcome) {
                    PlaylistMutationCoordinator.AddOutcome.ADDED -> {
                        libraryStale = true
                        applyLocalPlaylistAdds(
                            browseId = playlist.browseId,
                            entries = listOf((res.song ?: song) to res.setVideoId),
                            allowDuplicates = allowDuplicates,
                        )
                    }
                    PlaylistMutationCoordinator.AddOutcome.REFUSED_UNOWNED -> {
                        resolvePlaylistOwnership(playlist.browseId, force = true)
                    }
                    else -> Unit
                }
                res.outcome
            }
        } finally {
            PlaylistMutationCoordinator.endAdd(playlist.browseId, song.videoId)
        }
    }

    /**
     * Creates a playlist, seeded with [song] when the flow started from a
     * track's menu — one request, so it can't half-succeed into an empty
     * playlist the user has to add to again.
     */
    /** A failed edit keeps local data unchanged and gives a retry hint. */
    private fun showPlaylistEditFailure() {
        Toast.makeText(getApplication(), R.string.playlist_edit_failed, Toast.LENGTH_SHORT).show()
    }

    fun createPlaylist(
        title: String,
        privacy: PlaylistPrivacy,
        song: Song? = null,
        onResult: (Boolean) -> Unit = {},
    ) {
        if (!requireSignIn()) {
            onResult(false)
            return
        }
        val validSong = song?.takeIf { it.hasYouTubeIdentity() }
        if (song != null && validSong == null) {
            showPlaylistEditFailure()
            onResult(false)
            return
        }
        val name = title.trim().ifBlank { text(R.string.new_playlist) }
        viewModelScope.launch {
            YtMusicRepository.createPlaylist(
                title = name,
                privacy = privacy,
                videoIds = listOfNotNull(validSong?.videoId),
            ).fold(
                onSuccess = { playlistId ->
                    val seedSongs = PlaylistMutationCoordinator.sanitizeForNewPlaylist(listOfNotNull(validSong))
                    publishCreatedPlaylist(
                        playlistId = playlistId,
                        title = name,
                        subtitle = if (seedSongs.isNotEmpty()) {
                            getApplication<Application>().resources.getQuantityString(
                                R.plurals.song_count_plural, seedSongs.size, seedSongs.size,
                            )
                        } else "",
                        thumbnailUrl = validSong?.thumbnailUrl,
                        songs = seedSongs,
                    )
                    onResult(true)
                },
                onFailure = {
                    showPlaylistEditFailure()
                    onResult(false)
                },
            )
        }
    }

    /** Account-only batch create; never falls back to a different destination. */
    fun createPlaylist(
        title: String,
        privacy: PlaylistPrivacy,
        songs: List<Song>,
        onResult: (added: Int, alreadyThere: Int, failed: Int) -> Unit,
    ) {
        if (songs.isEmpty()) {
            onResult(0, 0, 0)
            return
        }
        if (!requireSignIn()) {
            onResult(0, 0, songs.size)
            return
        }
        val validSongs = songs.filter { it.hasYouTubeIdentity() }
        if (validSongs.isEmpty()) {
            onResult(0, 0, songs.size)
            return
        }
        val name = title.trim().ifBlank { text(R.string.new_playlist) }
        val uniqueSongs = validSongs.distinctBy { it.videoId }
        viewModelScope.launch {
            val initial = uniqueSongs.take(50)
            val playlistId = YtMusicRepository.createPlaylist(
                title = name,
                privacy = privacy,
                videoIds = initial.map { it.videoId },
            ).getOrNull()
            if (playlistId == null) {
                onResult(0, 0, songs.size)
                return@launch
            }
            val browseId = "VL$playlistId"
            val accepted = initial.mapTo(HashSet()) { it.videoId }
            val mintedIds = HashMap<String, String>()
            // Each later chunk has its own acknowledgement and bounded timeout verification.
            uniqueSongs.drop(50).chunked(50).forEach { chunk ->
                val res = PlaylistMutationCoordinator.addTrackChunk(
                    playlistId = playlistId,
                    browseId = browseId,
                    chunk = chunk,
                )
                res.accepted.forEach { (song, setId) ->
                    accepted.add(song.videoId)
                    if (!setId.isNullOrBlank()) mintedIds[song.videoId] = setId
                }
            }
            val acceptedSongs = PlaylistMutationCoordinator.sanitizeForNewPlaylist(
                uniqueSongs.filter { it.videoId in accepted },
            ).map { s -> mintedIds[s.videoId]?.let { s.copy(setVideoId = it) } ?: s }
            publishCreatedPlaylist(
                playlistId = playlistId,
                title = name,
                subtitle = getApplication<Application>().resources.getQuantityString(
                    R.plurals.song_count_plural, accepted.size, accepted.size,
                ),
                thumbnailUrl = acceptedSongs.firstOrNull()?.thumbnailUrl,
                songs = acceptedSongs,
            )
            val counted = HashSet<String>()
            var added = 0
            var alreadyThere = 0
            var failed = 0
            songs.forEach { song ->
                when {
                    song.videoId !in accepted -> failed++
                    counted.add(song.videoId) -> added++
                    else -> alreadyThere++
                }
            }
            onResult(added, alreadyThere, failed)
        }
    }

    /** Publish only metadata established by an acknowledged account create. */
    private suspend fun publishCreatedPlaylist(
        playlistId: String,
        title: String,
        subtitle: String,
        thumbnailUrl: String?,
        songs: List<Song> = emptyList(),
    ) {
        // The account owns a playlist it has just created; no lookup needed.
        val rawId = playlistId.removePrefix("VL")
        val browseId = "VL$rawId"
        val created = UserPlaylist(
            playlistId = rawId,
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbnailUrl,
        )
        setPlaylistOwned(browseId, true)
        playlistCacheListener()?.let { listener ->
            PlaylistSnapshotCache.recordPlaylistCreated(listener, created)
            // Seed snapshot BEFORE updating `_playlists` so PlaylistMembershipIndex
            // sees the freshly seeded snapshot instead of racing with an uncached sync.
            PlaylistSnapshotCache.seed(
                context = getApplication(),
                listener = listener,
                browseId = browseId,
                songs = songs,
                title = title,
                subtitle = subtitle,
                thumbnailUrl = thumbnailUrl,
                owned = true,
            ).join()
        }
        libraryStale = true
        _playlists.value = listOf(created) +
            _playlists.value.filterNot { it.playlistId.removePrefix("VL") == rawId }
        editPlaylistShelf { items ->
            listOf(
                ShelfItem(
                    title = created.title,
                    subtitle = created.subtitle,
                    thumbnailUrl = created.thumbnailUrl,
                    videoId = null,
                    browseId = created.browseId,
                ),
            ) + items.filterNot { it.browseId == created.browseId }
        }
    }

    fun createPlaylistWithVideoIds(
        title: String,
        privacy: PlaylistPrivacy,
        videoIds: List<String>,
        songs: List<Song> = emptyList(),
        /** [savedLocally] is true when the playlist went to this device, not YouTube Music. */
        onResult: ((browseId: String?, title: String, savedLocally: Boolean) -> Unit)? = null,
    ) {
        val name = title.trim().ifBlank { text(R.string.new_playlist) }
        val cleanIds = videoIds.filter { it.isNotBlank() && !it.startsWith(SPOTIFY_PENDING_PREFIX) && !it.startsWith(SPOTIFY_MISSING_PREFIX) }.distinct()
        viewModelScope.launch {
            if (authStore.isSignedIn && cleanIds.isNotEmpty()) {
                val initialBatch = cleanIds.take(50)
                YtMusicRepository.createPlaylist(
                    title = name,
                    privacy = privacy,
                    videoIds = initialBatch,
                ).fold(
                    onSuccess = { playlistId ->
                        val rawId = playlistId.removePrefix("VL")
                        val browseId = "VL$rawId"
                        val songsById = songs.associateBy { it.videoId }
                        val acceptedIds = LinkedHashSet(initialBatch)
                        val mintedIds = HashMap<String, String>()
                        var partialFailure = false
                        cleanIds.drop(50).chunked(50).forEach { chunk ->
                            val chunkSongs = chunk.map { id ->
                                songsById[id] ?: Song(videoId = id, title = "", artist = "", thumbnailUrl = null)
                            }
                            val res = PlaylistMutationCoordinator.addTrackChunk(
                                playlistId = rawId,
                                browseId = browseId,
                                chunk = chunkSongs,
                            )
                            res.accepted.forEach { (s, setId) ->
                                acceptedIds.add(s.videoId)
                                if (!setId.isNullOrBlank()) mintedIds[s.videoId] = setId
                            }
                            if (res.failedCount > 0) partialFailure = true
                        }
                        val seedSongs = PlaylistMutationCoordinator.sanitizeForNewPlaylist(
                            acceptedIds.mapNotNull { songsById[it] },
                        ).map { s -> mintedIds[s.videoId]?.let { s.copy(setVideoId = it) } ?: s }
                        val count = acceptedIds.size
                        publishCreatedPlaylist(
                            playlistId = rawId,
                            title = name,
                            subtitle = getApplication<Application>().resources.getQuantityString(
                                R.plurals.song_count_plural, count, count,
                            ),
                            thumbnailUrl = seedSongs.firstOrNull()?.thumbnailUrl,
                            songs = seedSongs,
                        )
                        if (partialFailure) showPlaylistEditFailure()
                        onResult?.invoke(browseId, name, false)
                    },
                    onFailure = {
                        val local = com.music.bitchord.data.spotify.LocalPlaylistStore.savePlaylist(name, songs)
                        onResult?.invoke(local.browseId, local.title, true)
                    },
                )
            } else {
                val local = com.music.bitchord.data.spotify.LocalPlaylistStore.savePlaylist(name, songs)
                onResult?.invoke(local.browseId, local.title, true)
            }
        }
    }

    /**
     * Drops [song] from the playlist optimistically on screen and reconciles
     * with YouTube Music under the per-playlist mutation lock (rolling back on failure).
     */
    fun removeFromPlaylist(
        browseId: String,
        song: Song,
        onRemoved: (resolvedSetVideoId: String?) -> Unit = {},
    ) {
        if (!requireSignIn()) return
        val guardKey = song.setVideoId ?: song.videoId
        if (!PlaylistMutationCoordinator.tryBeginRemove(browseId, guardKey)) return
        val playlistId = browseId.removePrefix("VL")
        val listener = playlistCacheListener()
        val priorSubtitle = _playlists.value.firstOrNull { it.browseId == browseId }?.subtitle
            ?: _detailStack.value.firstOrNull { it.browseId == browseId }?.subtitle
        var removedIndexOnOpen = -1
        var optimisticCount: Int? = null
        var priorCopyCountOnOpen = 0
        _detailStack.value = _detailStack.value.map { page ->
            val songs = (page.songs as? UiState.Success)?.data
            if (page.browseId != browseId || songs == null) {
                page
            } else {
                val (next, idx) = removePlaylistEntry(songs, song.videoId, song.setVideoId)
                if (idx < 0) {
                    page
                } else {
                    removedIndexOnOpen = idx
                    priorCopyCountOnOpen = songs.count { it.videoId == song.videoId }
                    optimisticCount = next.size
                    page.copy(
                        songs = if (next.isEmpty()) UiState.Error(text(R.string.no_tracks_here))
                            else UiState.Success(next),
                        subtitle = songCountLabel(next.size),
                    )
                }
            }
        }
        val immediateCount = optimisticCount ?: existingPlaylistCount(browseId)?.let { (it - 1).coerceAtLeast(0) }
        immediateCount?.let { count ->
            syncPlaylistPresentation(browseId, title = null, subtitle = songCountLabel(count), thumbnailUrl = null)
        }
        val optimisticRemoval = PlaylistSnapshotCache.pendingRemoved(song.videoId, song.setVideoId)
        val displacedPending = if (listener != null) {
            PlaylistSnapshotCache.recordPendingOnly(
                listener = listener,
                browseId = browseId,
                mutation = optimisticRemoval,
            )
        } else {
            emptyList()
        }

        fun rollbackRemoval() {
            if (listener != null) {
                PlaylistSnapshotCache.rollbackPending(
                    listener = listener,
                    browseId = browseId,
                    mutation = optimisticRemoval,
                    displaced = displacedPending,
                )
            }
            var restoredCount: Int? = null
            if (removedIndexOnOpen >= 0) {
                _detailStack.value = _detailStack.value.map { page ->
                    if (page.browseId != browseId) return@map page
                    val current = when (val state = page.songs) {
                        is UiState.Success -> state.data
                        is UiState.Error -> if (state.message == text(R.string.no_tracks_here)) emptyList() else return@map page
                        UiState.Loading -> return@map page
                    }
                    val alreadyPresent = if (!song.setVideoId.isNullOrBlank()) {
                        current.any { it.setVideoId == song.setVideoId }
                    } else {
                        current.count { it.videoId == song.videoId } >= priorCopyCountOnOpen
                    }
                    if (alreadyPresent) return@map page
                    val insertAt = removedIndexOnOpen.coerceIn(0, current.size)
                    val restored = ArrayList<Song>(current.size + 1).apply {
                        addAll(current)
                        add(insertAt, song)
                    }
                    restoredCount = restored.size
                    page.copy(
                        songs = UiState.Success(restored),
                        subtitle = songCountLabel(restored.size),
                    )
                }
            }
            val rollbackSubtitle = restoredCount?.let(::songCountLabel)
                ?: priorSubtitle?.takeIf(String::isNotBlank)
            rollbackSubtitle?.let { sub ->
                syncPlaylistPresentation(browseId, title = null, subtitle = sub, thumbnailUrl = null)
            }
            showPlaylistEditFailure()
        }

        viewModelScope.launch {
            try {
                PlaylistMutationCoordinator.withPlaylistLock(browseId) {
                    val resolvedSetVideoId = song.setVideoId
                        ?: listener?.let { activeListener ->
                            // Bypass the optimistic removal overlay so a cached row's real setVideoId
                            // can still be looked up without falling back to a full network scan.
                            PlaylistSnapshotCache.read(
                                getApplication(),
                                activeListener,
                                browseId,
                                applyPending = false,
                            )?.songs?.firstOrNull { it.videoId == song.videoId }?.setVideoId
                        }
                        ?: kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                            YtMusicRepository.playlistEntries(browseId).getOrNull()
                                ?.firstOrNull { it.videoId == song.videoId }?.setVideoId
                        }
                    if (resolvedSetVideoId == null) {
                        rollbackRemoval()
                        return@withPlaylistLock
                    }
                    YtMusicRepository.removeFromPlaylist(
                        playlistId,
                        listOf(resolvedSetVideoId to song.videoId),
                    ).fold(
                        onSuccess = {
                            libraryStale = true
                            var updatedCount: Int? = null
                            val needsCollageRefresh = java.util.concurrent.atomic.AtomicBoolean(false)
                            if (listener != null) {
                                PlaylistSnapshotCache.recordLocalEdit(
                                    context = getApplication(),
                                    listener = listener,
                                    browseId = browseId,
                                    mutation = PlaylistSnapshotCache.pendingRemoved(song.videoId, resolvedSetVideoId),
                                    subtitleForSongs = { rows -> songCountLabel(rows.size) },
                                ) { rows ->
                                    val (next, removedIndex) = removePlaylistEntry(rows, song.videoId, resolvedSetVideoId)
                                    updatedCount = next.size
                                    needsCollageRefresh.set(
                                        PlaylistMutationCoordinator.shouldRefreshCollageAfterRemoval(
                                            removedIndex = if (removedIndex >= 0) removedIndex else removedIndexOnOpen,
                                            remainingCount = next.size,
                                        ),
                                    )
                                    next
                                }.join()
                                // If snapshot was uncached, keep PlaylistMembershipIndex in sync immediately
                                // when no other copy of this track remains on the open page.
                                if (updatedCount == null) {
                                    val stillHasCopyOpen = (_detailStack.value.firstOrNull { it.browseId == browseId }
                                        ?.songs as? UiState.Success)?.data?.any { it.videoId == song.videoId } == true
                                    if (!stillHasCopyOpen) {
                                        PlaylistMembershipIndex.onOnlineSongRemoved(listener, browseId, song.videoId)
                                    }
                                }
                                val finalCount = updatedCount ?: immediateCount
                                finalCount?.let { count ->
                                    syncPlaylistPresentation(
                                        browseId,
                                        title = null,
                                        subtitle = songCountLabel(count),
                                        thumbnailUrl = null,
                                    )
                                }
                                if (needsCollageRefresh.get() ||
                                    (updatedCount == null &&
                                        PlaylistMutationCoordinator.shouldRefreshCollageAfterRemoval(
                                            removedIndex = removedIndexOnOpen,
                                            remainingCount = optimisticCount ?: Int.MAX_VALUE,
                                        ))
                                ) {
                                    PlaylistSnapshotCache.requestSync(
                                        getApplication(), listener, browseId, force = true, bypassProbeCooldown = true,
                                    )
                                }
                            }
                            onRemoved(resolvedSetVideoId)
                        },
                        onFailure = { rollbackRemoval() },
                    )
                }
            } finally {
                PlaylistMutationCoordinator.endRemove(browseId, guardKey)
            }
        }
    }

    fun addSuggestedSong(browseId: String, song: Song) {
        if (!requireSignIn() || !song.hasYouTubeIdentity()) return
        if (!PlaylistMutationCoordinator.tryBeginAdd(browseId, song.videoId)) return
        val playlistId = browseId.removePrefix("VL")
        val openBefore = _detailStack.value.firstOrNull { it.browseId == browseId }
        val priorSubtitle = openBefore?.subtitle
            ?: _playlists.value.firstOrNull { it.browseId == browseId }?.subtitle
        val priorThumbnail = openBefore?.thumbnailUrl
        val newestFirst = isNewestFirstPlaylist(browseId)
        var optimisticallyInserted = false
        _detailStack.value = _detailStack.value.map { page ->
            if (page.browseId != browseId) return@map page
            val filteredSuggestions = page.suggestedSongs.filterNot { it.videoId == song.videoId }
            val existing = when (val state = page.songs) {
                is UiState.Success -> state.data
                is UiState.Error -> if (state.message == text(R.string.no_tracks_here)) emptyList() else null
                UiState.Loading -> null
            }
            if (existing == null || existing.any { it.videoId == song.videoId }) {
                page.copy(suggestedSongs = filteredSuggestions)
            } else {
                val newestRank = existing.mapIndexed { i, entry ->
                    entry.playlistAddedOrdinal ?: if (newestFirst) (existing.size - i).toLong() else (i + 1).toLong()
                }.maxOrNull() ?: 0L
                val optimistic = song.copy(
                    setVideoId = null,
                    playlistAddedOrdinal = newestRank + 1L,
                    thumbnailUrl = song.thumbnailUrl ?: page.thumbnailUrl,
                )
                val next = existing + optimistic
                optimisticallyInserted = true
                page.copy(
                    songs = UiState.Success(next),
                    subtitle = songCountLabel(next.size),
                    thumbnailUrl = page.thumbnailUrl ?: optimistic.thumbnailUrl,
                    suggestedSongs = filteredSuggestions,
                )
            }
        }
        viewModelScope.launch {
            try {
                PlaylistMutationCoordinator.withPlaylistLock(browseId) {
                    val res = PlaylistMutationCoordinator.addSingleTrack(
                        playlistId = playlistId,
                        browseId = browseId,
                        song = song,
                    )
                    if (res.outcome == PlaylistMutationCoordinator.AddOutcome.ADDED) {
                        libraryStale = true
                        applyLocalPlaylistAdds(browseId, listOf((res.song ?: song) to res.setVideoId))
                    } else {
                        if (optimisticallyInserted) {
                            var revertedCount: Int? = null
                            _detailStack.value = _detailStack.value.map { page ->
                                if (page.browseId != browseId) return@map page
                                val restoredSuggestions = if (page.suggestedSongs.any { it.videoId == song.videoId }) {
                                    page.suggestedSongs
                                } else {
                                    listOf(song) + page.suggestedSongs
                                }
                                val current = (page.songs as? UiState.Success)?.data
                                if (current == null) {
                                    page.copy(suggestedSongs = restoredSuggestions)
                                } else {
                                    val (reverted, _) = removePlaylistEntry(current, song.videoId, null)
                                    revertedCount = reverted.size
                                    page.copy(
                                        songs = if (reverted.isEmpty()) UiState.Error(text(R.string.no_tracks_here))
                                            else UiState.Success(reverted),
                                        subtitle = songCountLabel(reverted.size),
                                        thumbnailUrl = priorThumbnail,
                                        suggestedSongs = restoredSuggestions,
                                    )
                                }
                            }
                            val rollbackSubtitle = revertedCount?.let(::songCountLabel)
                                ?: priorSubtitle?.takeIf(String::isNotBlank)
                            rollbackSubtitle?.let { sub ->
                                syncPlaylistPresentation(browseId, title = null, subtitle = sub, thumbnailUrl = null)
                            }
                        }
                        if (res.outcome == PlaylistMutationCoordinator.AddOutcome.REFUSED_UNOWNED) {
                            resolvePlaylistOwnership(browseId, force = true)
                        }
                        showPlaylistEditFailure()
                    }
                }
            } finally {
                PlaylistMutationCoordinator.endAdd(browseId, song.videoId)
            }
        }
    }

    private suspend fun applyLocalPlaylistAdds(
        browseId: String,
        entries: List<Pair<Song, String?>>,
        allowDuplicates: Boolean = false,
    ) {
        if (entries.isEmpty()) return
        val newestFirst = isNewestFirstPlaylist(browseId)
        val cacheEntries = entries.map { (song, setVideoId) ->
            // Leave playlistAddedOrdinal null for cache/pending records so preservePlaylistAddedOrder
            // always assigns highest+1 on both cached and uncached first-load snapshots.
            song.copy(setVideoId = setVideoId, playlistAddedOrdinal = null)
        }
        PlaylistMembershipIndex.onOnlineSongsAdded(playlistCacheListener(), browseId, cacheEntries)
        var openCountAfter: Int? = null
        _detailStack.value = _detailStack.value.map { page ->
            if (page.browseId != browseId) return@map page
            val songs = when (val state = page.songs) {
                is UiState.Success -> state.data
                is UiState.Error -> if (state.message == text(R.string.no_tracks_here)) emptyList() else return@map page
                UiState.Loading -> return@map page
            }
            val next = playlistManagementDelegate.mergeOpenPlaylistAdds(
                songs = songs,
                entries = cacheEntries,
                newestFirst = newestFirst,
                fallbackThumbnail = page.thumbnailUrl,
                allowDuplicates = allowDuplicates,
            )
            openCountAfter = next.size
            val nextArt = page.thumbnailUrl?.takeIf(String::isNotBlank)
                ?: cacheEntries.firstNotNullOfOrNull { it.thumbnailUrl }
            page.copy(
                songs = UiState.Success(next),
                subtitle = songCountLabel(next.size),
                thumbnailUrl = nextArt,
            )
        }
        val listener = playlistCacheListener()
        val needsCollageRefresh = java.util.concurrent.atomic.AtomicBoolean(false)
        var cachedCountAfter: Int? = null
        if (listener != null) {
            PlaylistSnapshotCache.recordLocalEdits(
                context = getApplication(),
                listener = listener,
                browseId = browseId,
                mutations = cacheEntries.map { PlaylistSnapshotCache.pendingAdded(it, PlaylistInsertPosition.TAIL) },
                subtitleForSongs = { rows -> songCountLabel(rows.size) },
                thumbnailForSongs = { rows, existing ->
                    existing?.takeIf(String::isNotBlank) ?: rows.firstNotNullOfOrNull { it.thumbnailUrl }
                },
            ) { rows ->
                val next = playlistManagementDelegate.mergeCachedPlaylistAdds(rows, cacheEntries, allowDuplicates)
                cachedCountAfter = next.size
                needsCollageRefresh.set(next.size <= 4)
                next
            }.join()
        }
        val finalCount = cachedCountAfter
            ?: openCountAfter
            ?: existingPlaylistCount(browseId)?.let { it + cacheEntries.size }
        if (finalCount != null) {
            val fallbackArt = cacheEntries.firstNotNullOfOrNull { it.thumbnailUrl }
                .takeIf { finalCount <= cacheEntries.size }
            syncPlaylistPresentation(
                browseId,
                title = null,
                subtitle = songCountLabel(finalCount),
                thumbnailUrl = fallbackArt,
            )
        }
        if (listener != null && needsCollageRefresh.get()) {
            PlaylistSnapshotCache.requestSync(
                getApplication(), listener, browseId, force = true, bypassProbeCooldown = true,
            )
        }
    }

    fun renamePlaylist(playlist: UserPlaylist, title: String) =
        playlistManagementDelegate.renamePlaylist(playlist, title)

    fun setOnlinePlaylistCover(
        playlist: UserPlaylist,
        jpegBytes: ByteArray,
        onResult: (Result<String?>) -> Unit = {},
    ) = playlistManagementDelegate.setOnlinePlaylistCover(playlist, jpegBytes, onResult)

    private fun applyLikedOrderIfNeeded(
        browseId: String,
        listener: String?,
        songs: List<Song>,
    ): List<Song> = playlistManagementDelegate.applyLikedOrderIfNeeded(browseId, listener, songs)

    fun hasCustomLikedOrder(): Boolean = playlistManagementDelegate.hasCustomLikedOrder()

    fun loadPlaylistEntries(playlist: UserPlaylist, onResult: (Result<List<Song>>) -> Unit) =
        playlistManagementDelegate.loadPlaylistEntries(playlist, onResult)

    fun reorderPlaylist(
        playlist: UserPlaylist,
        original: List<Song>,
        reordered: List<Song>,
        onResult: (Boolean) -> Unit = {},
    ) = playlistManagementDelegate.reorderPlaylist(playlist, original, reordered, onResult)

    fun resetLikedOrder(
        onOrderRestored: (List<Song>) -> Unit = {},
        onResult: (Boolean) -> Unit = {},
    ) = playlistManagementDelegate.resetLikedOrder(onOrderRestored = onOrderRestored, onResult = onResult)

    fun updateOfflinePlaylistCoverInOpenPages(browseId: String, coverUrl: String?) =
        localDelegate.updateOfflinePlaylistCoverInOpenPages(browseId, coverUrl)

    /** Refreshes open detail pages (Downloads, Offline Playlists, Local pages) after a tag or artwork edit. */
    fun onLocalSongMetadataUpdated(updated: Song, includeArtwork: Boolean = false) =
        localDelegate.onLocalSongMetadataUpdated(updated, includeArtwork = includeArtwork)

    /** Batch-refreshes open detail pages after one or more local tag/artwork edits. */
    fun onLocalSongsMetadataUpdated(updatedSongs: Collection<Song>, includeArtwork: Boolean = false) =
        localDelegate.onLocalSongsMetadataUpdated(updatedSongs, includeArtwork = includeArtwork)

    fun deletePlaylist(playlist: UserPlaylist, onDeleted: () -> Unit = {}) =
        playlistManagementDelegate.deletePlaylist(playlist, onDeleted)

    fun removeSavedPlaylist(browseId: String, onRemoved: () -> Unit = {}) =
        playlistManagementDelegate.removeSavedPlaylist(browseId, onRemoved)

    fun editablePlaylist(browseId: String?): UserPlaylist? =
        playlistManagementDelegate.editablePlaylist(browseId)

    fun resolvePlaylistOwnership(browseId: String?, force: Boolean = false) =
        playlistManagementDelegate.resolvePlaylistOwnership(browseId, force)

    private fun setPlaylistOwned(browseId: String, owned: Boolean) =
        playlistManagementDelegate.setPlaylistOwned(browseId, owned)


    /**
     * Guards every account write. All of them are signed-in-only, and the UI
     * hides them for guests — this is the backstop for a session that expired
     * between the menu opening and the tap, surfacing a clear sign-in notice.
     */
    private fun requireSignIn(notify: Boolean = true): Boolean {
        if (_signedIn.value) return true
        if (notify) {
            Toast.makeText(getApplication(), R.string.sign_in_youtube_music, Toast.LENGTH_SHORT).show()
        }
        return false
    }

    /**
     * Whether the library needs re-fetching. Set by every write above and
     * acted on when the tab is next opened, for the same reason [homeStale]
     * exists: rearranging a page under whoever is reading it is worse than
     * showing it a moment out of date.
     */
    private var libraryStale = false

    /** Call when the library tab becomes visible. */
    fun onLibraryShown() {
        if (AppSettings.appMode.value == com.music.bitchord.data.settings.AppMode.LOCAL_ONLY) return
        loadPlaylists()
        if (!libraryStale) return
        libraryStale = false
        if (_library.value is UiState.Success) refresh(Feed.LIBRARY)
    }

    init {
        viewModelScope.launch {
            OnlineLikeCoordinator.events.collect { event ->
                applyConfirmedLikeEvent(event)
            }
        }
        viewModelScope.launch {
            com.music.bitchord.data.settings.AppMusicSourceStore.activeSource.drop(1).collect {
                loadHome()
                loadLibrary()
                searchDelegate.onMusicSourceChanged()
            }
        }
        viewModelScope.launch {
            com.music.bitchord.data.spotify.SpotifyAppRepository.syncEpoch.drop(1).collect {
                if (com.music.bitchord.data.settings.AppMusicSourceStore.activeSource.value == com.music.bitchord.data.settings.AppMusicSource.SPOTIFY) {
                    loadHome()
                    loadLibrary()
                }
            }
        }
        viewModelScope.launch {
            com.music.bitchord.data.apple.AppleMusicAppRepository.syncEpoch.drop(1).collect {
                if (com.music.bitchord.data.settings.AppMusicSourceStore.activeSource.value == com.music.bitchord.data.settings.AppMusicSource.APPLE_MUSIC) {
                    loadHome()
                    loadLibrary()
                }
            }
        }
        viewModelScope.launch {
            com.music.bitchord.data.spotify.SpotifySnapshotCache.updates.collect { update ->
                val cookie = AppSettings.spotifySpdcToken.value
                if (update.accountKey != com.music.bitchord.data.spotify.SpotifySnapshotCache.accountKey(cookie)) {
                    return@collect
                }
                _detailStack.value = _detailStack.value.map { page ->
                    if (page.browseId != update.browseId || page.type != BrowseType.PLAYLIST) {
                        page
                    } else {
                        val existing = (page.songs as? UiState.Success)?.data
                        val nextSongs = when {
                            update.error != null && existing.isNullOrEmpty() ->
                                UiState.Error(update.error)
                            update.complete && update.songs.isEmpty() && existing.isNullOrEmpty() ->
                                UiState.Error(text(R.string.spotify_empty_tracks))
                            update.songs.isNotEmpty() -> UiState.Success(update.songs)
                            else -> page.songs
                        }
                        val nextArt = update.coverUrl?.takeIf(String::isNotBlank) ?: page.thumbnailUrl
                        val nextTitle = update.title?.takeIf(String::isNotBlank) ?: page.title
                        val nextSub = update.subtitle?.takeIf(String::isNotBlank) ?: page.subtitle
                        if (nextSongs == page.songs && nextArt == page.thumbnailUrl &&
                            nextTitle == page.title && nextSub == page.subtitle
                        ) {
                            page
                        } else {
                            page.copy(
                                title = nextTitle,
                                subtitle = nextSub,
                                thumbnailUrl = nextArt,
                                songs = nextSongs,
                            )
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            combine(_playlists, AppSettings.appMode) { list, mode ->
                if (mode == com.music.bitchord.data.settings.AppMode.LOCAL_ONLY) {
                    Triple(mode, null as String?, emptyList<String>())
                } else {
                    Triple(mode, playlistCacheListener(), list.map { it.browseId })
                }
            }
                .distinctUntilChanged()
                .collect { (mode, listener, browseIds) ->
                    if (mode == com.music.bitchord.data.settings.AppMode.LOCAL_ONLY) {
                        PlaylistMembershipIndex.clearOnline()
                    } else {
                        PlaylistMembershipIndex.onOnlinePlaylistsChanged(getApplication(), listener, browseIds)
                    }
                }
        }
        viewModelScope.launch {
            PlaylistSnapshotCache.updates.collect { update ->
                if (update.listener != playlistCacheListener()) return@collect
                PlaylistMembershipIndex.onOnlinePlaylistSongsUpdated(
                    listener = update.listener,
                    browseId = update.browseId,
                    songs = update.songs,
                )
                update.owned?.let { setPlaylistOwned(update.browseId, it) }
                val presentedSongs = applyLikedOrderIfNeeded(update.browseId, update.listener, update.songs)
                if (update.browseId == YtMusicRepository.LIKED_MUSIC) {
                    if (update.isExternalSync &&
                        (update.addedVideoIds.isNotEmpty() || update.removedVideoIds.isNotEmpty())
                    ) {
                        val externalAdded = update.addedVideoIds.filterNot(OnlineLikeCoordinator::hasPendingMutation).toSet()
                        val externalRemoved = update.removedVideoIds.filterNot(OnlineLikeCoordinator::hasPendingMutation).toSet()
                        LikeState.applyExternalLikedDelta(externalAdded, externalRemoved)
                    }
                    if (update.complete) {
                        val library = (_library.value as? UiState.Success)?.data
                        if (library != null) {
                            val updatedLiked = presentedSongs.take(100)
                            if (library.likedSongs != updatedLiked) {
                                _library.value = UiState.Success(library.copy(likedSongs = updatedLiked))
                            }
                        }
                    }
                }
                if (update.complete) {
                    syncPlaylistPresentation(
                        browseId = update.browseId,
                        title = update.title,
                        subtitle = update.subtitle,
                        thumbnailUrl = update.thumbnailUrl,
                    )
                }
                _detailStack.value = _detailStack.value.map { page ->
                    if (page.browseId != update.browseId || page.type != BrowseType.PLAYLIST) {
                        page
                    } else {
                        val existing = (page.songs as? UiState.Success)?.data.orEmpty()
                        if (!update.complete && existing.size > presentedSongs.size) page
                        else {
                            // YouTube Music can change a playlist's collage
                            // after a song is removed. The snapshot already
                            // saves the new URL; it must also reach the page.
                            // Missing server metadata is never a reason to
                            // erase a valid cover or title.
                            val art = if (update.complete) {
                                update.thumbnailUrl?.takeIf(String::isNotBlank) ?: page.thumbnailUrl
                            } else page.thumbnailUrl
                            val title = if (update.complete) {
                                update.title?.takeIf(String::isNotBlank) ?: page.title
                            } else page.title
                            val subtitle = if (update.complete) {
                                update.subtitle?.takeIf(String::isNotBlank) ?: page.subtitle
                            } else page.subtitle
                            val library = if (update.complete) {
                                update.library ?: page.library
                            } else page.library
                            if (update.complete && page.continuation == null &&
                                existing == presentedSongs && art == page.thumbnailUrl &&
                                title == page.title && subtitle == page.subtitle &&
                                library == page.library) page
                            else page.copy(
                                songs = if (presentedSongs.isEmpty()) UiState.Error(text(R.string.no_tracks_here))
                                    else UiState.Success(presentedSongs.withArtwork(art)),
                                continuation = update.continuation,
                                thumbnailUrl = art,
                                title = title,
                                subtitle = subtitle,
                                library = library,
                            )
                        }
                    }
                }
            }
        }
        searchDelegate.startPipelines()
        loadHome()
        // Explore waits for its tab (see [onExploreShown]). Stagger secondary
        // launch loads slightly after frame 1 so Home gets uncontested CPU and
        // network sockets during cold start.
        if (_signedIn.value) {
            accountDelegate.loadAccount()
        }
        viewModelScope.launch {
            kotlinx.coroutines.delay(500)
            PlaylistSnapshotCache.schedule(app)
            if (_signedIn.value) {
                loadLibrary()
                loadPlaylists()
            }
        }
        // Resume or roll back an account switch that died mid-flight.
        accountDelegate.recoverPendingAccountTransition()
        viewModelScope.launch {
            AppSettings.appMode.drop(1).collect { mode ->
                if (mode == com.music.bitchord.data.settings.AppMode.ONLINE_AND_LOCAL) {
                    feedDelegate.loadHomeIfNotSuccess()
                    if (_signedIn.value) {
                        if (account.value == null) accountDelegate.loadAccount()
                        if (_library.value !is UiState.Success) loadLibrary()
                        loadPlaylists()
                    }
                }
            }
        }
        viewModelScope.launch {
            // drop(1): the current value is just the count so far, not a play.
            PlaybackTracker.registeredPlays.drop(1).collect {
                feedDelegate.onPlayRegistered()
            }
        }
        viewModelScope.launch {
            BoundedContextRequests.snapshot.collect { snapshot ->
                snapshot?.let(::applyBoundedContextSnapshot)
            }
        }
        localDelegate.startObservers()
        viewModelScope.launch {
            kotlinx.coroutines.delay(1000)
            // A leftover APK only means "Install Now" for the session that
            // downloaded it — see AppUpdateChecker.clearCache.
            AppUpdateChecker.clearCache(getApplication())
            AppUpdateChecker.check()
        }
    }

    /**
     * Whether a play has been registered since the home feed was last fetched.
     *
     * The feed leads with listening history, so it's out of date the moment a
     * track starts — but re-fetching there would rearrange the page under
     * whoever is reading it, and the tab is usually in the background anyway.
     * It's re-fetched when the tab is next opened instead.
     */
    /** Call when the home tab becomes visible. */
    fun onHomeShown() = feedDelegate.onHomeShown()

    /** Dismisses a Featured card ("Not interested") and cools down its seed/artist. */
    fun dismissTopPick(pick: TopPick) = feedDelegate.dismissTopPick(pick)

    /**
     * A feed that can be pulled down to refresh. Tracked per feed rather than
     * as one flag: a pull on Library while Home is still refreshing in the
     * background shouldn't leave the wrong tab showing a loader.
     */
    enum class Feed { HOME, EXPLORE, LIBRARY, MIXES }

    fun refresh(feed: Feed) = feedDelegate.refresh(feed)

    fun loadMixes() = feedDelegate.loadMixes()

    fun onMixesShown() = feedDelegate.onMixesShown()

    fun loadExplore() = feedDelegate.loadExplore()

    /** Call when the Explore tab becomes visible; loads it the first time. */
    fun onExploreShown() = feedDelegate.onExploreShown()

    fun openMoodGenre(item: MoodGenre) = feedDelegate.openMoodGenre(item)

    fun closeMoodGenre(): Boolean = feedDelegate.closeMoodGenre()

    /** Tapping a tab should leave any pushed page behind. */
    fun clearDetail() {
        artistDiscographyHydrator.cancelAll()
        if (_detailStack.value.isNotEmpty()) _detailStack.value = emptyList()
        navigator.onDetailStackShrunk(0)
    }

    fun loadHome() = feedDelegate.loadHome()

    fun refreshTopPicksIfStale() = feedDelegate.refreshTopPicksIfStale()

    suspend fun topPickQueue(pick: TopPick): Result<List<Song>> = feedDelegate.topPickQueue(pick)

    fun loadMoreHome() = feedDelegate.loadMoreHome()

    fun loadLibrary() {
        if (AppSettings.appMode.value == com.music.bitchord.data.settings.AppMode.LOCAL_ONLY) return
        val activeSource = com.music.bitchord.data.settings.AppMusicSourceStore.activeSource.value
        if (activeSource == com.music.bitchord.data.settings.AppMusicSource.YOUTUBE_MUSIC && !_signedIn.value) return
        val identity = listenerKey()
        _library.value = UiState.Loading
        viewModelScope.launch { fetchLibrary(identity) }
    }

    private suspend fun fetchLibrary(identity: String?) {
        val activeSource = com.music.bitchord.data.settings.AppMusicSourceStore.activeSource.value
        if (activeSource == com.music.bitchord.data.settings.AppMusicSource.SPOTIFY) {
            if (AppSettings.spotifySpdcToken.value.isBlank()) {
                _library.value = UiState.Error("Sign in to Spotify in Settings → Spotify to view your library")
                return
            }
            _library.value = com.music.bitchord.data.spotify.SpotifyAppRepository.loadLibrary().fold(
                onSuccess = { UiState.Success(it) },
                onFailure = { UiState.Error(friendlyError(it)) },
            )
            return
        }
        if (activeSource == com.music.bitchord.data.settings.AppMusicSource.APPLE_MUSIC) {
            if (AppSettings.appleMusicUserToken.value.isBlank()) {
                _library.value = UiState.Error("Sign in to Apple Music in Settings → Sources to view your library")
                return
            }
            _library.value = com.music.bitchord.data.apple.AppleMusicAppRepository.loadLibrary().fold(
                onSuccess = { UiState.Success(it) },
                onFailure = { UiState.Error(friendlyError(it)) },
            )
            return
        }
        val next = YtMusicRepository.library().fold(
            onSuccess = { page ->
                // Liked Music is published with just its first page on the tab;
                // the rest of the collection is synced into LikeState here, in
                // this ViewModel's scope, so it is cancelled with the screen and
                // a liked track past the first page still reads as liked.
                page.likedContinuation?.let { token -> syncLikedMusic(identity, token) }
                val listener = playlistCacheListener()
                val reconciledLiked = PlaylistSnapshotCache.reconcileSongs(
                    listener = listener,
                    browseId = YtMusicRepository.LIKED_MUSIC,
                    serverSongs = page.likedSongs,
                    serverIsComplete = page.likedContinuation == null,
                )
                val presentedLiked = applyLikedOrderIfNeeded(
                    YtMusicRepository.LIKED_MUSIC,
                    listener,
                    reconciledLiked,
                )
                val localPlaylistsById = _playlists.value.associateBy { it.browseId }
                val existingShelfById = (_library.value as? UiState.Success)?.data?.shelves
                    ?.firstOrNull { it.title == YtMusicRepository.PLAYLISTS_SHELF }
                    ?.items?.mapNotNull { item -> item.browseId?.let { it to item } }
                    ?.toMap().orEmpty()
                val hasPlaylistsShelf = page.shelves.any { it.title == YtMusicRepository.PLAYLISTS_SHELF }
                val baseShelves = page.shelves.mapNotNull { shelf ->
                    if (shelf.title != YtMusicRepository.PLAYLISTS_SHELF) {
                        shelf
                    } else {
                        val reconciledItems = PlaylistSnapshotCache.reconcileLibraryPlaylistsShelf(listener, shelf.items)
                            .map { item ->
                                val bid = item.browseId
                                if (bid != null && PlaylistSnapshotCache.hasPendingMutations(listener, bid)) {
                                    val localSub = localPlaylistsById[bid]?.subtitle?.takeIf(String::isNotBlank)
                                        ?: existingShelfById[bid]?.subtitle?.takeIf(String::isNotBlank)
                                    val localArt = localPlaylistsById[bid]?.thumbnailUrl?.takeIf(String::isNotBlank)
                                        ?: existingShelfById[bid]?.thumbnailUrl?.takeIf(String::isNotBlank)
                                    item.copy(
                                        subtitle = localSub ?: item.subtitle,
                                        thumbnailUrl = item.thumbnailUrl ?: localArt,
                                    )
                                } else {
                                    item
                                }
                            }
                        if (reconciledItems.isEmpty()) null else shelf.copy(items = reconciledItems)
                    }
                }
                val reconciledShelves = if (hasPlaylistsShelf) {
                    baseShelves
                } else {
                    val createdOnly = PlaylistSnapshotCache.reconcileLibraryPlaylistsShelf(listener, emptyList())
                    if (createdOnly.isEmpty()) baseShelves
                    else listOf(HomeShelf(YtMusicRepository.PLAYLISTS_SHELF, createdOnly)) + baseShelves
                }
                if (listener != null) {
                    val shelfBrowseIds = reconciledShelves
                        .firstOrNull { it.title == YtMusicRepository.PLAYLISTS_SHELF }
                        ?.items?.mapNotNull { it.browseId }.orEmpty()
                    if (shelfBrowseIds.isNotEmpty()) {
                        val cachedOwned = PlaylistSnapshotCache.cachedOwnershipMap(
                            getApplication(),
                            listener,
                            shelfBrowseIds,
                        )
                        if (cachedOwned.isNotEmpty() && identity == listenerKey()) {
                            _playlistOwned.update { current -> cachedOwned + current }
                        }
                    }
                }
                val adjusted = page.copy(
                    shelves = reconciledShelves,
                    likedSongs = presentedLiked,
                    likedContinuation = null,
                )
                if (adjusted.isEmpty) UiState.Error(text(R.string.library_empty))
                else UiState.Success(adjusted)
            },
            onFailure = { UiState.Error(it.friendly()) },
        )
        if (identity == listenerKey()) _library.value = next
    }

    /**
     * Follows Liked Music's continuation chain to exhaustion, seeding each
     * page's ids into [LikeState] so every liked track reads as liked.
     *
     * Scoped to [viewModelScope] — a re-fetch of the library cancels and
     * replaces it, and it dies with the screen. It only ever seeds ids, never
     * retaining the full songs for pages already behind the tab.
     *
     * [identity] is the listener this token belongs to, checked before every
     * page: [LikeState] is a single shared map, not scoped per account, so a
     * sync still in flight when the listener switches must stop rather than
     * go on seeding the old account's likes into the new one's session.
     */
    private fun syncLikedMusic(identity: String?, token: String) {
        likedSyncJob?.cancel()
        likedSyncJob = viewModelScope.launch {
            YtMusicRepository.syncLikedMusic(token) { next ->
                if (identity != listenerKey()) null else YtMusicRepository.moreSongs(next).getOrNull()
            }
        }
    }

    /**
     * The account's listening history.
     *
     * Loaded on each visit rather than cached: it is a page whose whole subject
     * is what happened most recently, and one that opened showing the state it
     * was in last time would be answering a different question. Guests get the
     * signed-out message straight away, since there is no account to have a
     * history on.
     */
    fun loadHistory() {
        if (!_signedIn.value) {
            _history.value = UiState.Error(text(R.string.history_sign_in_required))
            return
        }
        val identity = listenerKey()
        _history.value = UiState.Loading
        viewModelScope.launch {
            val next = YtMusicRepository.history().fold(
                onSuccess = { songs ->
                    if (songs.isEmpty()) UiState.Error(text(R.string.history_empty))
                    else UiState.Success(songs)
                },
                onFailure = { UiState.Error(it.friendly()) },
            )
            if (identity == listenerKey()) _history.value = next
        }
    }

    /** Removes a track from the account's listening history via its feedback token. Optimistically removes it from the in-memory list on success; leaves the list untouched on failure. */
    fun removeFromHistory(token: String, onSuccess: () -> Unit = {}, onFailure: (Throwable) -> Unit = {}) {
        viewModelScope.launch {
            YtMusicRepository.removeFromHistory(token).onSuccess {
                // Optimistically remove only the first entry whose feedbackToken matches, so the list updates immediately without a loading flash
                val current = _history.value
                if (current is UiState.Success) {
                    _history.value = current.copy(data = current.data.filterNot { it.feedbackToken == token })
                }
                // Invalidate the in-memory history cache so the next load fetches fresh data from YouTube
                YtMusicRepository.invalidateHistoryCache()
                onSuccess()
            }.onFailure {
                // Keep the existing history list untouched — do NOT replace it with an error
                Log.w("BitChord", "removeFromHistory failed: ${it.message}")
                onFailure(it)
            }
        }
    }

    fun recordEntity(entity: SearchHistoryEntity) = searchDelegate.recordEntity(entity)

    fun recordSearch() = searchDelegate.recordSearch()

    fun searchFor(term: String) = searchDelegate.searchFor(term)

    fun removeSearch(id: String) = searchDelegate.removeSearch(id)

    fun clearSearchHistory() = searchDelegate.clearSearchHistory()

    fun onQueryChange(newValue: String) = searchDelegate.onQueryChange(newValue)

    fun submitSearch() = searchDelegate.submitSearch()

    fun setSearchSource(source: SearchSource) = searchDelegate.setSearchSource(source)

    fun loadLibrarySongs() = searchDelegate.loadLibrarySongs()

    fun onFilterChange(value: SearchFilter) = searchDelegate.onFilterChange(value)

    fun loadMoreSearchResults() = searchDelegate.loadMoreSearchResults()

    companion object {
        /** How many Spotify tracks are looked up on YouTube Music at once. */
        private const val SPOTIFY_MATCH_PARALLELISM = 6

        /**
         * How long a keystroke waits before the typeahead is asked about it.
         *
         * Not the search's timer — searches aren't on a timer any more. This
         * one only stops a fast typist spending a round trip per letter, so it
         * wants to be as short as it can be while still collapsing a burst:
         * long enough that "cold" isn't four lookups, short enough that the
         * list is up by the time the thumb has left the key.
         */
        const val SUGGEST_DEBOUNCE_MS = 180L

        /**
         * Debounce for the parallel media-search pipeline. Slightly longer than
         * text suggestions so it doesn't fire on every single keystroke — a
         * full search is heavier than a suggestion request, and the UI only
         * needs a few results to fill the dropdown.
         */
        const val TYPEAHEAD_MEDIA_DEBOUNCE_MS = 350L

        /**
         * Maximum number of live media results shown in the typeahead dropdown.
         * Enough to give variety without making the list unscrollable.
         */
        const val TYPEAHEAD_MAX_RESULTS = 15

        const val SEARCH_CACHE_ENTRIES = 100

        /**
         * How long any one source gets to answer a search.
         *
         * Short on purpose: these run alongside the YouTube search, and their
         * only job is to be *there* when it lands. A home server reached over
         * a VPN that takes eight seconds has effectively not answered, and
         * holding the whole result list for it would make search feel worse
         * for the sake of results the user can still get by searching again.
         */
        const val SOURCE_SEARCH_TIMEOUT_MS = 4000L

        /** Enough to be worth scrolling, short enough not to bury YouTube's own rows. */
        const val SOURCE_SEARCH_LIMIT = 12

        /**
         * What a page with an empty listing says.
         *
         * Named because it is a state one can be got *out* of, not just a
         * message: an own playlist with nothing in it lands here, and adding the
         * first track to it has to be able to tell "this page is empty" apart
         * from "this page failed to load" — see [appendToOpenPlaylist].
         */

        /**
         * What a downloaded playlist's page says once the files under it are
         * gone.
         *
         * A record here outlives the folder it names — the user is expected to
         * manage Downloads with a file manager — so this is a state its page has
         * to be able to reach, not an error. Named because three places say it:
         * the page, its refresh, and the long-press menu that queues it without
         * opening it.
         */

        fun browseTypeOf(browseId: String, fallback: BrowseType = BrowseType.OTHER): BrowseType = when {
            // Built for playlists, but an album downloaded whole opens through
            // the same prefix, and its page should read as the album it is.
            browseId.startsWith(Downloads.PLAYLIST_PREFIX) ->
                Downloads.recordIdOf(browseId)
                    ?.let { Downloads.collections.value[it] }
                    ?.takeIf { !it.playlist }
                    ?.let { BrowseType.ALBUM }
                    ?: BrowseType.PLAYLIST
            browseId.startsWith(LocalGroups.PREFIX) -> LocalGroups.typeOf(browseId) ?: fallback
            browseId.startsWith(OfflinePlaylists.PREFIX) -> BrowseType.PLAYLIST
            browseId.startsWith(com.music.bitchord.data.spotify.LocalPlaylistStore.LOCAL_IMPORTED_PREFIX) -> BrowseType.PLAYLIST
            browseId.startsWith("UC") -> BrowseType.ARTIST
            browseId.startsWith("MPREb") || browseId.startsWith("VLOLAK") || browseId.startsWith("OLAK") -> BrowseType.ALBUM
            browseId.startsWith("VL") || browseId.startsWith("PL") -> BrowseType.PLAYLIST
            else -> fallback
        }
    }


    private val artistDiscographyHydrator = ArtistDiscographyHydrator(viewModelScope, _detailStack)
    val artistAllSongsLoading: StateFlow<Set<String>> = artistDiscographyHydrator.loading

    fun loadAllArtistSongs(browseId: String) = artistDiscographyHydrator.loadAll(browseId)

    fun openDetail(
        browseId: String,
        title: String,
        subtitle: String = "",
        thumbnailUrl: String? = null,
        type: BrowseType = BrowseType.OTHER,
    ) {
        // A fast double tap used to push two identical loading pages and launch
        // two identical browse requests. Besides wasting the connection, both
        // completions then raced to update every matching browse id in the
        // stack. The page is pushed synchronously, so this closes that window
        // without suppressing a deliberate revisit after the first page loads.
        if (_detailStack.value.lastOrNull()?.let {
                it.browseId == browseId && it.songs is UiState.Loading
            } == true
        ) return
        if (browseId.startsWith(SPOTIFY_PAGE_PREFIX)) {
            openSpotifyPage(browseId, title, subtitle, thumbnailUrl)
            return
        }
        if (com.music.bitchord.data.spotify.SpotifyAppRepository.isSpotifyBrowseId(browseId) ||
            com.music.bitchord.data.apple.AppleMusicAppRepository.isAppleBrowseId(browseId)
        ) {
            val resolvedType = when {
                browseId.contains(":artist:") -> BrowseType.ARTIST
                browseId.contains(":album:") -> BrowseType.ALBUM
                else -> BrowseType.PLAYLIST
            }
            _detailStack.value += DetailPage(
                browseId = browseId,
                title = title,
                subtitle = subtitle,
                thumbnailUrl = thumbnailUrl,
                songs = UiState.Loading,
                type = resolvedType,
            )
            viewModelScope.launch {
                val res = if (com.music.bitchord.data.spotify.SpotifyAppRepository.isSpotifyBrowseId(browseId)) {
                    com.music.bitchord.data.spotify.SpotifyAppRepository.loadDetail(
                        browseId = browseId,
                        fallbackTitle = title,
                        fallbackSubtitle = subtitle,
                        fallbackThumbnail = thumbnailUrl,
                        type = resolvedType,
                    )
                } else {
                    com.music.bitchord.data.apple.AppleMusicAppRepository.loadDetail(
                        browseId = browseId,
                        fallbackTitle = title,
                        fallbackSubtitle = subtitle,
                        fallbackThumbnail = thumbnailUrl,
                        type = resolvedType,
                    )
                }
                _detailStack.value = _detailStack.value.map { page ->
                    if (page.browseId != browseId) {
                        page
                    } else {
                        res.fold(
                            onSuccess = { loaded -> loaded },
                            onFailure = { err -> page.copy(songs = UiState.Error(friendlyError(err))) },
                        )
                    }
                }
            }
            return
        }
        val resolved = browseTypeOf(browseId, type)
        _detailStack.value += DetailPage(
            browseId = browseId,
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbnailUrl,
            songs = UiState.Loading,
            type = resolved,
        )
        viewModelScope.launch {
            var sections = emptyList<HomeShelf>()
            // Callers that open an artist from a track — the player, the
            // long-press menu — only have that track's cover art and its full
            // credit ("A, B & C") to hand, so the page swaps in the artist's
            // own picture and name once they arrive.
            var artwork: String? = null
            var name: String? = null
            /**
             * The credit line, when the page had to supply its own.
             *
             * Only a link tapped outside the app arrives with neither — see
             * [com.music.bitchord.playback.MusicLink]. Every other caller was
             * looking at a card that already said this.
             */
            var credit: String? = null
            /** Set when the track list carries on past its first response. */
            var more: String? = null
            /** Tracks YouTube offers to round the playlist out — see [DetailPage.suggestedSongs]. */
            var suggested: List<Song> = emptyList()
            /** Whether this release is already saved — see [DetailPage.library]. */
            var library: LibraryState? = null
            /** YouTube's own "About" blurb — see [DetailPage.description]. */
            var description: String? = null
            /** Artist header stats — see [DetailPage.subscriberCountText]. */
            var subscriberCountText: String? = null
            var monthlyListenerCount: String? = null
            /** Whether this artist is subscribed to — see [DetailPage.subscription]. */
            var subscription: SubscriptionState? = null
            val localPlaylist = com.music.bitchord.data.spotify.LocalPlaylistStore.getPlaylist(browseId)
            val isRemote = localDelegate.isRemoteLibrary(browseId)
            // A release downloaded whole and opened by its YouTube id — the
            // Playlists shelf, a search hit — used to wait on the network for
            // tracks already on the device, and showed an error with no
            // connection at all. Its downloaded copy goes up first; the
            // online listing replaces it if and when that arrives.
            val onDevice = if (localPlaylist == null && !isRemote && !browseId.startsWith("local:")) {
                localDelegate.downloadedCopyOf(browseId)
            } else {
                emptyList()
            }
            if (onDevice.isNotEmpty()) {
                _detailStack.value = _detailStack.value.map {
                    if (it.browseId == browseId && it.songs is UiState.Loading) it.copy(songs = UiState.Success(onDevice)) else it
                }
            }
            if (localPlaylist != null) {
                name = localPlaylist.title
                credit = getApplication<Application>().getString(R.string.local_playlist_subtitle, localPlaylist.songs.size)
                artwork = localPlaylist.songs.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl
            }
            // Named by the store rather than by whatever opened it, which
            // may be a "Playing from" label from before a rename.
            OfflinePlaylists.get(browseId)?.let { pl ->
                name = pl.title
                pl.customCoverUrl()?.let { artwork = it }
            }
            val local = localDelegate.localPageState(browseId)
            val playlistListener = playlistCacheListener()
                ?.takeIf { local == null && resolved == BrowseType.PLAYLIST && PlaylistSnapshotCache.isPlaylist(browseId) }
            val cachedPlaylist = playlistListener?.let {
                PlaylistSnapshotCache.read(getApplication(), it, browseId)
            }
            if (cachedPlaylist != null) {
                cachedPlaylist.owned?.let { setPlaylistOwned(browseId, it) }
                val orderedSongs = applyLikedOrderIfNeeded(browseId, playlistListener, cachedPlaylist.songs)
                _detailStack.value = _detailStack.value.map { current ->
                    if (current.browseId != browseId) current
                    else if (current.songs !is UiState.Loading && (onDevice.isEmpty() || orderedSongs.isEmpty())) {
                        val hydratedLibrary = cachedPlaylist.library ?: current.library
                        if (hydratedLibrary == current.library) current else current.copy(library = hydratedLibrary)
                    } else current.copy(
                        songs = if (orderedSongs.isEmpty()) UiState.Error(text(R.string.no_tracks_here))
                            else UiState.Success(orderedSongs.withArtwork(current.thumbnailUrl)),
                        title = if (current.title.isBlank()) cachedPlaylist.title ?: current.title else current.title,
                        subtitle = cachedPlaylist.subtitle?.takeIf(String::isNotBlank) ?: current.subtitle,
                        thumbnailUrl = cachedPlaylist.thumbnailUrl?.takeIf(String::isNotBlank) ?: current.thumbnailUrl,
                        library = cachedPlaylist.library ?: current.library,
                        continuation = null,
                    )
                }
                PlaylistSnapshotCache.requestSync(getApplication(), playlistListener, browseId)
                return@launch
            }
            var firstPlaylistPage: YtMusicRepository.SongPage? = null
            // Reopened by id alone — the player's "Playing from" — a page off
            // the device arrives with only its title, and offline nothing from
            // YouTube or Apple ever lends it a cover. It takes the cover and
            // credit its own card had instead.
            if (local is UiState.Success) {
                val record = Downloads.recordIdOf(browseId)?.let { Downloads.collections.value[it] }
                val group = LocalGroups.groupOf(
                    browseId, local.data,
                    if (LocalGroups.isDirectory(browseId)) {
                        com.music.bitchord.data.LocalStorageVolumes.externalDisplayLabels(getApplication())
                    } else emptyMap(),
                    text(R.string.local_storage_external),
                )
                if (thumbnailUrl == null) artwork = record?.thumbnailUrl ?: group?.thumbnailUrl
                if (subtitle.isBlank()) credit = (record?.subtitle ?: group?.subtitle)?.ifBlank { null }
            }
            val state = when {
                local != null -> local
                resolved == BrowseType.ARTIST -> {
                    YtMusicRepository.artistPage(browseId).fold(
                        onSuccess = { page ->
                            sections = page.sections
                            artwork = page.thumbnailUrl
                            name = page.name
                            description = page.description
                            subscriberCountText = page.subscriberCountText
                            monthlyListenerCount = page.monthlyListenerCount
                            subscription = page.subscription
                            if (page.songs.isEmpty()) {
                                UiState.Error(text(R.string.no_tracks_here))
                            } else {
                                UiState.Success(page.songs.withArtwork(thumbnailUrl ?: artwork))
                            }
                        },
                        onFailure = { UiState.Error(it.friendly()) },
                    )
                }
                else -> {
                    YtMusicRepository.browseSongs(browseId).fold(
                        onSuccess = { page ->
                            if (playlistListener != null) firstPlaylistPage = page
                            sections = page.sections
                            // Free here — the page that returned these rows is
                            // the one thing that states who made the playlist,
                            // so its own menu never has to go and ask. Recorded
                            // even when the listing came back empty.
                            page.owned?.let { setPlaylistOwned(browseId, it) }
                            // Only for the caller that had nothing: a card's own
                            // title is what the user just tapped, and must not
                            // be swapped for the header's wording underneath them.
                            page.header?.let { header ->
                                if (title.isBlank()) name = header.title
                                // Album cards often only carry the artist, while
                                // the page header also carries the release year.
                                // Prefer that richer line so the year appears
                                // directly below the artist on the album page.
                                if (resolved == BrowseType.ALBUM && header.subtitle.isNotBlank()) {
                                    credit = header.subtitle
                                } else if (subtitle.isBlank()) {
                                    credit = header.subtitle
                                }
                                if (thumbnailUrl == null) artwork = header.thumbnailUrl
                            }
                            description = page.description
                            more = page.continuation
                            suggested = page.suggested.withArtwork(thumbnailUrl ?: artwork)
                            library = page.library
                            val reconciled = if (playlistListener != null) {
                                val merged = PlaylistSnapshotCache.reconcileSongs(
                                    listener = playlistListener,
                                    browseId = browseId,
                                    serverSongs = page.songs,
                                    serverIsComplete = page.continuation == null,
                                )
                                preservePlaylistAddedOrder(
                                    null,
                                    merged,
                                    newestFirst = isNewestFirstPlaylist(browseId),
                                )
                            } else {
                                page.songs
                            }
                            if (reconciled.isEmpty()) {
                                UiState.Error(text(R.string.no_tracks_here))
                            } else {
                                val ordered = applyLikedOrderIfNeeded(browseId, playlistListener, reconciled)
                                UiState.Success(ordered.withArtwork(thumbnailUrl ?: artwork))
                            }
                        },
                        onFailure = { UiState.Error(it.friendly()) },
                    )
                }
            }
            // Update by id — the user may have pushed another page meanwhile.
            // A page showing its downloaded copy takes only a real listing: a
            // failed or empty fetch leaves the downloaded tracks up.
            _detailStack.value = _detailStack.value.map {
                if (it.browseId == browseId &&
                    (it.songs is UiState.Loading || (onDevice.isNotEmpty() && state is UiState.Success))
                ) {
                    it.copy(
                        songs = state,
                        sections = sections,
                        thumbnailUrl = artwork ?: it.thumbnailUrl,
                        title = name ?: it.title,
                        subtitle = credit ?: it.subtitle,
                        suggestedSongs = suggested,
                        continuation = more,
                        library = library,
                        description = description,
                        subscriberCountText = subscriberCountText,
                        monthlyListenerCount = monthlyListenerCount,
                        subscription = subscription,
                    )
                } else {
                    it
                }
            }
            // Only once the first page is on screen: [fillIn] appends to it,
            // and has nothing to append to before this.
            if (playlistListener != null && firstPlaylistPage != null) {
                PlaylistSnapshotCache.requestSync(
                    getApplication(), playlistListener, browseId, firstPage = firstPlaylistPage,
                )
            } else {
                more?.let { fillIn(browseId, it, thumbnailUrl ?: artwork) }
            }
        }
    }

    /** Check for external edits after returning to an already open playlist.
     * A failed check never replaces cached rows or modifies playback.
     */
    fun checkPlaylistAfterExternalReturn(browseId: String) {
        if (!PlaylistSnapshotCache.isPlaylist(browseId)) return
        val listener = playlistCacheListener() ?: return
        PlaylistSnapshotCache.requestSync(
            getApplication(), listener, browseId, checkOnReturn = true,
        )
    }

    /**
     * Clears probe cooldowns when returning from another app (e.g. YouTube Music)
     * so opening any cached playlist checks Page 1 immediately, and refreshes an
     * open playlist or the Library tab's Liked Songs preview in the background.
     */
    fun onAppForegroundReturn(openBrowseId: String?, onLibraryTab: Boolean) {
        PlaylistSnapshotCache.onAppForegroundReturn()
        com.music.bitchord.data.spotify.SpotifySnapshotCache.onAppForegroundReturn()
        if (openBrowseId != null && PlaylistSnapshotCache.isPlaylist(openBrowseId)) {
            checkPlaylistAfterExternalReturn(openBrowseId)
        } else if (openBrowseId != null &&
            com.music.bitchord.data.spotify.SpotifySnapshotCache.isSpotifyPlaylist(openBrowseId)
        ) {
            val cookie = AppSettings.spotifySpdcToken.value
            if (cookie.isNotBlank()) {
                com.music.bitchord.data.spotify.SpotifySnapshotCache.requestPlaylistSync(
                    getApplication(),
                    cookie,
                    openBrowseId.removePrefix(SPOTIFY_PAGE_PREFIX),
                    force = false,
                )
            }
        } else if (onLibraryTab) {
            val listener = playlistCacheListener() ?: return
            viewModelScope.launch {
                val cached = PlaylistSnapshotCache.read(getApplication(), listener, YtMusicRepository.LIKED_MUSIC)
                if (cached != null) {
                    PlaylistSnapshotCache.requestSync(
                        getApplication(), listener, YtMusicRepository.LIKED_MUSIC, force = false,
                    )
                }
            }
        }
    }

    /** Online playlist browseIds currently syncing in the background (YouTube Music + Spotify). */
    val syncingPlaylists: StateFlow<Set<String>> = combine(
        PlaylistSnapshotCache.syncingBrowseIds,
        com.music.bitchord.data.spotify.SpotifySnapshotCache.syncingBrowseIds,
    ) { yt, sp -> yt + sp }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** Force a fresh server comparison while retaining the current playable rows. */
    fun refreshPlaylist(browseId: String) {
        if (com.music.bitchord.data.spotify.SpotifySnapshotCache.isSpotifyPlaylist(browseId)) {
            val cookie = AppSettings.spotifySpdcToken.value
            if (cookie.isNotBlank()) {
                val page = _detailStack.value.lastOrNull { it.browseId == browseId }
                com.music.bitchord.data.spotify.SpotifySnapshotCache.requestPlaylistSync(
                    getApplication(),
                    cookie,
                    browseId.removePrefix(SPOTIFY_PAGE_PREFIX),
                    title = page?.title,
                    subtitle = page?.subtitle,
                    thumbnailUrl = page?.thumbnailUrl,
                    force = true,
                )
            }
            return
        }
        if (!PlaylistSnapshotCache.isPlaylist(browseId)) return
        val listener = playlistCacheListener() ?: return
        PlaylistSnapshotCache.requestSync(
            getApplication(), listener, browseId, force = true,
        )
    }

    /**
     * A Spotify playlist opened as an ordinary playlist page, backed by
     * [com.music.bitchord.data.spotify.SpotifySnapshotCache] for instant cached opens,
     * incremental YouTube match reuse, and flicker-free batched updates.
     */
    private fun openSpotifyPage(browseId: String, title: String, subtitle: String, thumbnailUrl: String?) {
        _detailStack.value += DetailPage(
            browseId = browseId,
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbnailUrl,
            songs = UiState.Loading,
            type = BrowseType.PLAYLIST,
        )
        viewModelScope.launch {
            val cookie = AppSettings.spotifySpdcToken.value
            if (cookie.isBlank()) {
                _detailStack.value = _detailStack.value.map { page ->
                    if (page.browseId == browseId && page.songs is UiState.Loading) {
                        page.copy(songs = UiState.Error(text(R.string.spotify_connect_subtitle)))
                    } else page
                }
                return@launch
            }
            val playlistId = browseId.removePrefix(SPOTIFY_PAGE_PREFIX)
            val cached = com.music.bitchord.data.spotify.SpotifySnapshotCache.readPlaylist(
                getApplication(),
                cookie,
                playlistId,
            )
            if (cached != null && cached.entries.isNotEmpty()) {
                val cachedSongs = cached.toSongs()
                val bestCover = cached.coverUrl?.takeIf(String::isNotBlank) ?: thumbnailUrl
                _detailStack.value = _detailStack.value.map { page ->
                    if (page.browseId == browseId && page.songs is UiState.Loading) {
                        page.copy(
                            title = cached.title?.takeIf(String::isNotBlank) ?: page.title,
                            subtitle = cached.subtitle?.takeIf(String::isNotBlank) ?: page.subtitle,
                            thumbnailUrl = bestCover,
                            songs = UiState.Success(cachedSongs),
                        )
                    } else page
                }
                com.music.bitchord.data.spotify.SpotifySnapshotCache.requestPlaylistSync(
                    getApplication(),
                    cookie,
                    playlistId,
                    title = title,
                    subtitle = subtitle,
                    thumbnailUrl = bestCover,
                    force = false,
                )
            } else {
                com.music.bitchord.data.spotify.SpotifySnapshotCache.requestPlaylistSync(
                    getApplication(),
                    cookie,
                    playlistId,
                    title = title,
                    subtitle = subtitle,
                    thumbnailUrl = thumbnailUrl,
                    force = true,
                )
            }
        }
    }

    private fun SpotifyTrack.asPendingSong() = Song(
        videoId = SPOTIFY_PENDING_PREFIX + id,
        title = title,
        artist = artist,
        thumbnailUrl = imageUrl,
        durationText = durationMs.takeIf { it > 0 }?.let { ms ->
            "%d:%02d".format(ms / 60000, ms / 1000 % 60)
        },
        albumName = album,
    )

    /**
     * Pushes one album, playlist or artist out of a device folder as a page of
     * its own, with the rows the folder already had in hand — so it opens on
     * its tracks rather than on a skeleton while the folder is read again.
     * [reloadLocalDetail] keeps it current from there, like any `local:` page.
     */
    fun openLocalGroup(group: LocalGroup) = localDelegate.openLocalGroup(group)

    /** Opens a Walkman Hub category (`local:cat:<TAB>`) on the navigation stack. */
    fun openLocalCategory(tab: com.music.bitchord.ui.screens.LocalFolderTab, title: String) =
        localDelegate.openLocalCategory(tab, title)

    /** Renames an open page in place — a device playlist, whose title is the store's. */
    fun retitleDetail(browseId: String, title: String) = localDelegate.retitleDetail(browseId, title)

    fun refreshLocalLibrary() = localDelegate.refreshLocalLibrary()

    fun refreshLocalLibraryIfConfigured() = localDelegate.refreshLocalLibraryIfConfigured()

    fun forceFullLocalRescan() = localDelegate.forceFullLocalRescan()

    fun startLocalScanAll() = localDelegate.startLocalScanAll()

    fun startLocalScanFolders(
        mode: com.music.bitchord.data.settings.LocalMusicScanMode,
        folders: List<com.music.bitchord.data.settings.LocalScanFolder>,
        excluded: List<com.music.bitchord.data.settings.LocalScanFolder>,
    ) = localDelegate.startLocalScanFolders(mode, folders, excluded)

    fun cancelLocalScan() = localDelegate.cancelLocalScan()

    fun clearLocalLibrary() = localDelegate.clearLocalLibrary()

    fun reloadLocalDetail(browseId: String) = localDelegate.reloadLocalDetail(browseId)

    /**
     * Follows a detail page's continuations in the background, appending each
     * page to what is already being read.
     *
     * A playlist of a few hundred tracks is several round trips, and taking
     * them before showing anything meant a spinner for all of them. Growing
     * the list underneath the reader is also what makes it safe to keep
     * following continuations however deep the playlist runs — nobody is
     * waiting on the last one — so a playlist past YouTube's ~1000-track,
     * ten-page shelf still loads to the end instead of stopping there.
     *
     * Stops the moment the page leaves the stack: there is no one to append
     * for. A page that adds nothing new (below) is the other exit, for a feed
     * that loops back on itself instead of running dry.
     */
    private fun fillIn(browseId: String, token: String, artworkFallback: String?) {
        fillInJobs[browseId]?.cancel()
        fillInJobs[browseId] = viewModelScope.launch {
            // Publish and draw the first response before spending the shared
            // connection on page two. On a long playlist the continuation can
            // otherwise start in the same main-loop turn as the state update,
            // making a ready first screen feel as if it were still loading.
            delay(150)
            var next: String? = token
            while (next != null) {
                val token = next
                // One dropped request used to end the walk for good, leaving a
                // long playlist cut short on screen and in its menu (#1178).
                val fetched = retryingOrNull(FILL_IN_RETRIES_MS) {
                    YtMusicRepository.moreSongs(token).getOrNull()
                } ?: return@launch
                // Repository calls may finish after cancellation. Do not let
                // an in-flight UI page append after the playback service has
                // taken the continuation over.
                currentCoroutineContext().ensureActive()
                // The same page can be on the stack twice (opened again from
                // inside itself). One walk per browseId grows every copy; a
                // second walk replaces the first, so each copy merges by key
                // and only takes a token from a page that taught it something.
                val stack = _detailStack.value
                if (stack.none { it.browseId == browseId }) return@launch
                var progressed = false
                val updated = stack.map { current ->
                    if (current.browseId != browseId) return@map current
                    val existing = (current.songs as? UiState.Success)?.data ?: return@map current
                    val known = existing.mapTo(HashSet()) { it.contextEntryKey() }
                    val added = fetched.songs
                        .filter { known.add(it.contextEntryKey()) }
                        .withArtwork(artworkFallback)
                    val knownVideoIds = (existing + added).mapTo(HashSet()) { it.videoId }
                    // Suggestions can arrive on a later page than the real
                    // tracks, once the playlist's own continuation runs dry —
                    // see parsePlaylistShelf — so they're tracked separately
                    // rather than folded into [known].
                    val knownSuggested = current.suggestedSongs.mapTo(HashSet()) { it.videoId }
                    val addedSuggested = fetched.suggested
                        .filter { it.videoId !in knownVideoIds && knownSuggested.add(it.videoId) }
                        .withArtwork(artworkFallback)
                    if (added.isEmpty() && addedSuggested.isEmpty()) return@map current
                    progressed = true
                    current.copy(
                        songs = UiState.Success(existing + added),
                        suggestedSongs = current.suggestedSongs + addedSuggested,
                        continuation = fetched.continuation,
                    )
                }
                // A page with nothing new for any copy means the feed has looped
                // back rather than run dry with a token still attached.
                if (!progressed) return@launch
                _detailStack.value = updated
                next = fetched.continuation
            }
        }.also { job ->
            job.invokeOnCompletion {
                if (fillInJobs[browseId] === job) fillInJobs.remove(browseId)
            }
        }
    }

    /**
     * Applies the service-owned canonical context to its matching open page.
     *
     * The service only materialises a small queue window, while its registry
     * keeps the complete canonical list. Mirroring that registry here avoids a
     * page that appears to stop growing as soon as playback starts.
     */
    private fun applyBoundedContextSnapshot(snapshot: BoundedContextRequests.Snapshot) {
        val browseId = snapshot.request.source.id ?: return
        val stack = _detailStack.value
        val index = stack.indexOfLast { it.browseId == browseId }
        if (index < 0) return
        val page = stack[index]
        if (page.type != BrowseType.ALBUM && page.type != BrowseType.PLAYLIST) return
        // Exactly one loader walks the continuation. While the service owns
        // it the page's own fill-in stops; when the service gives up (or never
        // took it — a party, a Cast race) the page resumes from the newest token.
        if (snapshot.serviceOwned) {
            if (snapshot.continuationToken != null) fillInJobs.remove(browseId)?.cancel()
        } else if (snapshot.released && snapshot.continuationToken != null &&
            fillInJobs[browseId]?.isActive != true
        ) {
            fillIn(browseId, snapshot.continuationToken, page.thumbnailUrl)
        }
        val existing = (page.songs as? UiState.Success)?.data ?: return
        val known = existing.mapTo(HashSet()) { it.contextEntryKey() }
        val added = snapshot.songs
            .filter { known.add(it.contextEntryKey()) }
            .withArtwork(page.thumbnailUrl)
        // Never move the page's token backwards: a page whose own fill-in is
        // ahead of the service would otherwise hand a later tap a token for
        // songs it already has, which the registry rejects as a duplicate page.
        val continuation = if (snapshot.songs.size >= existing.size) snapshot.continuationToken else page.continuation
        if (added.isEmpty() && page.continuation == continuation) return
        _detailStack.value = stack.toMutableList().also {
            it[index] = page.copy(
                songs = UiState.Success(existing + added),
                continuation = continuation,
            )
        }
    }

    /**
     * Returns the newest page snapshot for a bounded playback handoff. The
     * page's own fill-in keeps running until the service reports that it has
     * taken the continuation over (see [applyBoundedContextSnapshot]); the
     * tap may yet go down another path, and cancelling here left the page
     * permanently cut short whenever it did.
     */
    fun takePlaybackContext(browseId: String): DetailPage? {
        val stack = _detailStack.value
        val index = stack.indexOfLast { it.browseId == browseId }
        if (index < 0) return null
        val mirrored = BoundedContextRequests.snapshot.value
            ?.takeIf { it.request.source.id == browseId }
        if (mirrored != null) {
            applyBoundedContextSnapshot(mirrored)
            return _detailStack.value.getOrNull(index)
        }
        return stack[index]
    }

    /**
     * An album's track listing doesn't repeat the cover on every row — the
     * page carries it once — so rows arrive with no artwork and stay blank
     * through to the queue and the notification. Fall back to the page's.
     */
    private fun List<Song>.withArtwork(fallback: String?): List<Song> {
        if (fallback == null) return this
        return map { if (it.thumbnailUrl == null) it.copy(thumbnailUrl = fallback) else it }
    }

    /**
     * Home and Explore cards don't say what they point at, and an artist
     * fetched as an album only yields the five songs on its landing page.
     * YouTube's browse ids are prefixed by kind, so use that.
     *
     * Public because the long-press menus ask the same question of a card
     * before offering to queue what is behind it — an artist is not a running
     * order, so it gets no queue actions.
     */
    fun browseTypeOf(browseId: String, fallback: BrowseType = BrowseType.OTHER): BrowseType =
        Companion.browseTypeOf(browseId, fallback)

    /**
     * Every track behind an album or playlist, handed to [onResult] once it is
     * all in.
     *
     * What a long-press on a card is acting on. A card has nothing but a browse
     * id — its page was never opened, so there is no track list anywhere to
     * read — and "add this album to the queue" means the whole album, so this
     * follows continuations to the end rather than taking the first page.
     *
     * Runs in [viewModelScope], not the caller's: the sheet the tap came from
     * closes immediately, and a three-hundred-track playlist must not be
     * abandoned halfway because of it.
     */
    fun collectSongs(
        browseId: String,
        artworkFallback: String? = null,
        onResult: (Result<List<Song>>) -> Unit,
    ) {
        viewModelScope.launch {
            val result = when (val local = localDelegate.localPageState(browseId)) {
                is UiState.Success -> Result.success(local.data)
                is UiState.Error -> Result.failure(IllegalStateException(local.message))
                UiState.Loading -> Result.failure(IllegalStateException(text(R.string.no_tracks_here)))
                null -> {
                    val listener = playlistCacheListener()
                    val cached = if (listener != null && PlaylistSnapshotCache.isPlaylist(browseId)) {
                        PlaylistSnapshotCache.read(getApplication(), listener, browseId)
                    } else null
                    val raw = if (cached != null) Result.success(cached.songs)
                    else YtMusicRepository.allSongs(browseId).map { rows ->
                        if (listener != null && PlaylistSnapshotCache.isPlaylist(browseId)) {
                            PlaylistSnapshotCache.reconcileSongs(listener, browseId, rows, serverIsComplete = true)
                        } else rows
                    }
                    raw.map { applyLikedOrderIfNeeded(browseId, listener, it) }
                }
            }
            onResult(result.map { it.withArtwork(artworkFallback) })
        }
    }

    /** Pops one page; returns false when there was nothing to pop. */
    fun closeDetail(): Boolean {
        val stack = _detailStack.value
        if (stack.isEmpty()) return false
        val popped = stack.last()
        val next = stack.dropLast(1)
        _detailStack.value = next
        if (next.none { it.browseId == popped.browseId }) {
            artistDiscographyHydrator.cancel(popped.browseId)
        }
        navigator.onDetailStackShrunk(next.size)
        return true
    }

    /** Removes every open detail page for [browseId] from anywhere in the stack (e.g. after delete). */
    fun closeDetailsFor(browseId: String) {
        artistDiscographyHydrator.cancel(browseId)
        val next = _detailStack.value.filterNot { it.browseId == browseId }
        if (next.size == _detailStack.value.size) return
        _detailStack.value = next
        navigator.onDetailStackShrunk(next.size)
    }

    fun loadChannels(force: Boolean = false) = accountDelegate.loadChannels(force)

    fun selectChannel(channel: AccountChannel) = accountDelegate.selectChannel(channel)

    fun onWebSession(
        session: CapturedSession,
        mode: WebSessionMode,
        onComplete: (Boolean) -> Unit = {},
    ) = accountDelegate.onWebSession(session, mode, onComplete)

    fun selectProfile(accountId: String, selectedProfileId: String, supplied: YouTubeProfile? = null) =
        accountDelegate.selectProfile(accountId, selectedProfileId, supplied)

    fun stepProfile(forward: Boolean): Boolean = accountDelegate.stepProfile(forward)

    fun removeAccount(accountId: String) = accountDelegate.removeAccount(accountId)

    fun switchAccount(targetAccountId: String) = accountDelegate.switchAccount(targetAccountId)

    private fun playlistCacheListener(): String? = accountDelegate.playlistCacheListener()

    private fun listenerKey(): String? = accountDelegate.listenerKey()

    fun signOut() = accountDelegate.signOut()

    private fun Throwable.friendly(): String = when {
        message?.contains("resolve host", true) == true ||
            message?.contains("Unable to resolve", true) == true -> text(R.string.no_internet_connection)
        message?.contains("401") == true || message?.contains("403") == true ->
            text(R.string.youtube_request_rejected)
        else -> message ?: text(R.string.something_went_wrong)
    }

    private fun text(id: Int): String = getApplication<Application>().getString(id)
}

/** Waits before each retry of a page's fill-in, as the service's own loader waits. */
private val FILL_IN_RETRIES_MS = longArrayOf(2_000L, 5_000L, 15_000L)

/** [attempt], then again after each of [waitsMs] while it answers null; null if it never answers. */
internal suspend fun <T : Any> retryingOrNull(waitsMs: LongArray, attempt: suspend () -> T?): T? {
    attempt()?.let { return it }
    for (wait in waitsMs) {
        delay(wait)
        attempt()?.let { return it }
    }
    return null
}

/**
 * What one lyrics lookup for the playing track was made under. The order and
 * the syllable preference pick a different answer from the same providers, so
 * a change in either is a new lookup, as switching a source on or off is.
 */
/**
 * The in-memory listener cache is partitioned by identity.
 *
 * The account id comes first and the profile after it, so an account's entries are
 * exactly the keys carrying its `"<accountId>:"` prefix — which is what makes it
 * possible to drop one account's cached library without touching another's.
 */
internal fun listenerCacheKey(accountId: String, profileId: String): String = "$accountId:$profileId"

/** Every cache key still holding [accountId]'s listener data. */
internal fun listenerCacheKeysOf(keys: Collection<String>, accountId: String): List<String> =
    keys.filter { key -> key.startsWith("$accountId:") }

internal fun lyricsLookupKey(
    videoId: String,
    sources: Set<LyricsSource>,
    order: List<LyricsSource>,
): List<Any> = listOf(videoId, sources, order)
