package com.music.bitchord.ui.viewmodel

import android.util.Log
import com.music.bitchord.auth.AuthStore
import com.music.bitchord.auth.BrowserSession
import com.music.bitchord.auth.CapturedSession
import com.music.bitchord.auth.GoogleAccountSession
import com.music.bitchord.auth.WebSessionMode
import com.music.bitchord.auth.YouTubeProfile
import com.music.bitchord.auth.adjacentProfile
import com.music.bitchord.auth.profileId
import com.music.bitchord.auth.sessionId
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.OnlineLikeCoordinator
import com.music.bitchord.data.PlaylistSnapshotCache
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.innertube.StreamResolver
import com.music.bitchord.data.model.Account
import com.music.bitchord.data.model.AccountChannel
import com.music.bitchord.data.model.LibraryPage
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.SongMenu
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.UserPlaylist
import com.music.bitchord.ui.listenerCacheKey
import com.music.bitchord.ui.listenerCacheKeysOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns multi-account Google/YouTube session switching, channel discovery,
 * per-listener in-memory cache snapshots, transition recovery, and sign-out
 * for [com.music.bitchord.ui.MainViewModel].
 */
internal class AccountSessionViewModelDelegate(
    private val authStore: AuthStore,
    private val scope: CoroutineScope,
    private val signedInState: MutableStateFlow<Boolean>,
    private val libraryState: MutableStateFlow<UiState<LibraryPage>>,
    private val historyState: MutableStateFlow<UiState<List<Song>>>,
    private val playlistsState: MutableStateFlow<List<UserPlaylist>>,
    private val playlistsLoadingState: MutableStateFlow<Boolean>,
    private val playlistOwnedState: MutableStateFlow<Map<String, Boolean>>,
    private val songMenuState: MutableStateFlow<SongMenu?>,
    private val cancelLikedSync: () -> Unit,
    private val clearOwnershipInFlight: () -> Unit,
    private val resetFeedsForListenerChange: (clearExploreReleases: Boolean) -> Unit,
    private val reloadFeedsAndLibraryForAccount: () -> Unit,
    private val loadHomeAfterSignOut: () -> Unit,
) {
    private val _account = MutableStateFlow<Account?>(null)
    val account: StateFlow<Account?> = _account.asStateFlow()

    private val _channels = MutableStateFlow<List<AccountChannel>>(emptyList())
    val channels: StateFlow<List<AccountChannel>> = _channels.asStateFlow()

    private val _channelsLoading = MutableStateFlow(false)
    val channelsLoading: StateFlow<Boolean> = _channelsLoading.asStateFlow()
    private var channelsJob: Job? = null
    private var channelsGeneration = 0L

    private val _selectedChannelKey = MutableStateFlow(
        authStore.activeSession?.activeProfileId ?: authStore.channelPageId ?: authStore.channelDataSyncId,
    )
    val selectedChannelKey: StateFlow<String?> = _selectedChannelKey.asStateFlow()

    private val _selectedChannelName = MutableStateFlow(
        authStore.activeSession?.profiles?.firstOrNull { it.profileId == authStore.activeProfileId }?.name
            ?: authStore.channelName,
    )
    val selectedChannelName: StateFlow<String?> = _selectedChannelName.asStateFlow()

    private val _googleAccounts = MutableStateFlow(authStore.sessions)
    val googleAccounts: StateFlow<List<GoogleAccountSession>> = _googleAccounts.asStateFlow()

    private val _activeAccountId = MutableStateFlow(authStore.activeSession?.accountId)
    val activeAccountId: StateFlow<String?> = _activeAccountId.asStateFlow()

    private val _activeProfileId = MutableStateFlow(authStore.resolvedActiveProfileId)
    val activeProfileId: StateFlow<String?> = _activeProfileId.asStateFlow()

    private data class ListenerSnapshot(
        val account: Account?,
        val library: UiState<LibraryPage>,
        val history: UiState<List<Song>>,
        val playlists: List<UserPlaylist>,
        val owned: Map<String, Boolean>,
    )

    private val listenerCache = mutableMapOf<String, ListenerSnapshot>()

    private val _accountSwitching = MutableStateFlow(false)
    val accountSwitching: StateFlow<Boolean> = _accountSwitching.asStateFlow()

    fun playlistCacheListener(): String? =
        listenerKey() ?: if (!signedInState.value) "anonymous" else null

    fun listenerKey(): String? = _activeAccountId.value?.let { accountId ->
        _activeProfileId.value?.let { profileId -> listenerCacheKey(accountId, profileId) }
    }

    fun loadAccount() {
        val identity = listenerKey()
        scope.launch {
            val account = YtMusicRepository.account().getOrNull()
            if (identity != listenerKey()) return@launch
            _account.value = account
            if (account != null && _selectedChannelKey.value != null) {
                _selectedChannelName.value = account.name
                val accountId = _activeAccountId.value
                val profileId = _activeProfileId.value
                val session = accountId?.let { id -> authStore.sessions.firstOrNull { it.accountId == id } }
                val updated = session?.let { saved ->
                    saved.copy(
                        name = account.name,
                        email = account.email,
                        profiles = saved.profiles.map { profile ->
                            if (profile.profileId == profileId) profile.copy(
                                name = account.name,
                                handle = account.email,
                                avatar = account.thumbnailUrl,
                            ) else profile
                        },
                    )
                }
                if (updated != null) {
                    authStore.upsertSession(updated, activate = false)
                    _googleAccounts.value = authStore.sessions
                }
            }
        }
    }

    fun loadChannels(force: Boolean = false) {
        if (!signedInState.value) return
        if (!force && _channelsLoading.value) return
        if (!force && _channels.value.isNotEmpty()) return
        val identity = listenerKey()
        val generation = ++channelsGeneration
        channelsJob?.cancel()
        _channelsLoading.value = true
        channelsJob = scope.launch {
            try {
                YtMusicRepository.accountChannels()
                    .onSuccess {
                        if (generation == channelsGeneration && signedInState.value && identity == listenerKey()) {
                            _channels.value = it
                            persistDetectedProfiles(it)
                        }
                    }
            } finally {
                if (generation == channelsGeneration) {
                    _channelsLoading.value = false
                }
            }
        }
    }

    fun selectChannel(channel: AccountChannel) {
        val accountId = _activeAccountId.value ?: return
        val profile = YouTubeProfile(
            profileId = profileId(channel.pageId, channel.dataSyncId, channel.name),
            name = channel.name,
            handle = channel.subtitle,
            avatar = channel.thumbnailUrl,
            pageId = channel.pageId,
            dataSyncId = channel.dataSyncId,
            isBrandAccount = channel.pageId != null,
        )
        selectProfile(accountId, profile.profileId, profile)
    }

    fun onWebSession(
        session: CapturedSession,
        mode: WebSessionMode,
        onComplete: (Boolean) -> Unit = {},
    ) {
        if (!session.loggedIn) {
            onComplete(false)
            return
        }
        val oldAccountId = _activeAccountId.value
        val oldProfileId = _activeProfileId.value
        scope.launch {
            Innertube.cookie = session.cookie
            Innertube.adoptSessionScope(
                pageId = session.pageId,
                dataSyncId = session.dataSyncId,
                authUser = session.authUser,
                visitorData = session.visitorData,
                clientVersion = session.clientVersion,
                loggedIn = true,
            )
            Innertube.selectChannel(session.pageId, session.dataSyncId, session.authUser)

            val account = withTimeoutOrNull(20_000L) {
                var result = YtMusicRepository.account()
                if (result.isFailure) {
                    delay(750L)
                    result = YtMusicRepository.account()
                }
                result.getOrNull()
            }
            if (account == null) {
                restoreActiveSession(oldAccountId, oldProfileId)
                onComplete(false)
                return@launch
            }

            val accountId = when (mode) {
                WebSessionMode.SWITCH_CHANNEL -> oldAccountId
                WebSessionMode.SIGN_IN -> authStore.sessions.firstOrNull {
                    account.email.isNotBlank() && it.email.equals(account.email, ignoreCase = true)
                }?.accountId ?: sessionId(session.cookie, null)
            }
            if (accountId == null) {
                restoreActiveSession(oldAccountId, oldProfileId)
                onComplete(false)
                return@launch
            }
            val previous = authStore.sessions.firstOrNull { it.accountId == accountId }
            val selectedProfileId = profileId(session.pageId, session.dataSyncId, account.name)
            val profile = YouTubeProfile(
                profileId = selectedProfileId,
                name = account.name,
                handle = account.email,
                avatar = account.thumbnailUrl,
                pageId = session.pageId,
                dataSyncId = session.dataSyncId,
                authUser = session.authUser,
                isBrandAccount = session.pageId != null,
            )
            val hasRealIdentity = profile.pageId != null || profile.dataSyncId != null
            val profiles = previous?.profiles.orEmpty().filterNot { known ->
                known.profileId == profile.profileId ||
                    (hasRealIdentity && known.profileId.startsWith("profile:"))
            } + profile
            val stored = GoogleAccountSession(
                accountId = accountId,
                cookie = session.cookie,
                name = account.name,
                email = account.email,
                profiles = profiles,
                activeProfileId = profile.profileId,
            )

            val wasSignedIn = signedInState.value
            if (wasSignedIn) cacheCurrentListener()
            authStore.upsertSession(stored)
            authStore.cookie = session.cookie // legacy compatibility only
            _googleAccounts.value = authStore.sessions
            _activeAccountId.value = accountId
            _activeProfileId.value = profile.profileId
            _selectedChannelKey.value = profile.profileId
            _selectedChannelName.value = account.name
            _account.value = account
            _channels.value = emptyList()
            signedInState.value = true

            StreamResolver.onSessionChanged()
            YtMusicRepository.clearVersionCaches()
            if (wasSignedIn) clearListenerState()
            reloadForAccount()
            loadChannels(force = true)
            onComplete(true)
        }
    }

    private fun restoreActiveSession(accountId: String?, selectedProfileId: String?) {
        val account = authStore.sessions.firstOrNull { it.accountId == accountId }
        val profile = account?.profiles?.firstOrNull { it.profileId == selectedProfileId }
        Innertube.cookie = account?.cookie
        Innertube.selectChannel(profile?.pageId, profile?.dataSyncId, profile?.authUser)
    }

    fun selectProfile(accountId: String, selectedProfileId: String, supplied: YouTubeProfile? = null) {
        val source = _googleAccounts.value.firstOrNull { it.accountId == accountId } ?: return
        val profile = supplied ?: source.profiles.firstOrNull { it.profileId == selectedProfileId } ?: return
        if (accountId == _activeAccountId.value && profile.profileId == _activeProfileId.value) return
        cacheCurrentListener()
        val index = source.profiles.indexOfFirst { it.profileId == profile.profileId }
        val updatedProfiles = if (index >= 0) {
            source.profiles.toMutableList().apply { set(index, profile) }
        } else {
            source.profiles + profile
        }
        val updated = source.copy(
            profiles = updatedProfiles,
            activeProfileId = profile.profileId,
        )
        authStore.upsertSession(updated)
        authStore.select(accountId, profile.profileId)
        _googleAccounts.value = authStore.sessions
        _activeAccountId.value = accountId
        _activeProfileId.value = profile.profileId
        authStore.cookie = updated.cookie
        Innertube.cookie = updated.cookie
        Innertube.selectChannel(profile.pageId, profile.dataSyncId, profile.authUser)
        _selectedChannelKey.value = profile.profileId
        _selectedChannelName.value = profile.name
        StreamResolver.onSessionChanged()
        clearListenerState(restoreCached = true)
        reloadForAccount()
    }

    fun stepProfile(forward: Boolean): Boolean {
        val target = adjacentProfile(_googleAccounts.value, _activeAccountId.value, _activeProfileId.value, forward)
            ?: return false
        selectProfile(target.first, target.second)
        return true
    }

    fun removeAccount(accountId: String) {
        val fallback = authStore.removeAccount(accountId)
        forgetListenerCache(accountId)
        _googleAccounts.value = authStore.sessions
        if (fallback == null) {
            signOut()
            return
        }
        selectProfile(fallback.accountId, fallback.activeProfileId ?: fallback.profiles.firstOrNull()?.profileId ?: return)
    }

    fun switchAccount(targetAccountId: String) {
        if (targetAccountId.isBlank() || targetAccountId == _activeAccountId.value || _accountSwitching.value) return
        val target = authStore.sessions.firstOrNull { it.accountId == targetAccountId } ?: return
        if (target.profiles.isEmpty()) return
        scope.launch {
            _accountSwitching.value = true
            val from = _activeAccountId.value
            authStore.beginTransition(from, targetAccountId)
            try {
                if (from != null) {
                    runCatching { com.music.bitchord.data.listentogether.ListenTogether.leaveParty() }
                    cacheCurrentListener()
                    clearListenerState()
                    BrowserSession.clearGoogleCookies()
                }
                val session = authStore.sessions.first { it.accountId == targetAccountId }
                val profile = session.profiles.firstOrNull { it.profileId == session.activeProfileId }
                    ?: session.profiles.firstOrNull()
                if (profile == null) {
                    return@launch
                }
                authStore.upsertSession(session.copy(activeProfileId = profile.profileId), activate = false)
                authStore.select(targetAccountId, profile.profileId)
                _googleAccounts.value = authStore.sessions
                _activeAccountId.value = targetAccountId
                _activeProfileId.value = profile.profileId
                authStore.cookie = session.cookie
                Innertube.cookie = session.cookie
                Innertube.selectChannel(profile.pageId, profile.dataSyncId, profile.authUser)
                _selectedChannelKey.value = profile.profileId
                _selectedChannelName.value = profile.name
                signedInState.value = AuthStore.hasApiSid(session.cookie)
                StreamResolver.onSessionChanged()
                clearListenerState(restoreCached = true)
                reloadForAccount()
                authStore.clearTransition()
            } catch (e: Throwable) {
                Log.e("BitChord", "account switch to $targetAccountId failed: ${e.message}")
            } finally {
                _accountSwitching.value = false
            }
        }
    }

    fun recoverPendingAccountTransition() {
        val transition = authStore.pendingTransition() ?: return
        if (com.music.bitchord.auth.AccountTransitionRules.shouldClear(transition, _activeAccountId.value)) {
            authStore.clearTransition()
            return
        }
        val available = authStore.sessions.map { it.accountId }.toSet()
        scope.launch {
            when {
                com.music.bitchord.auth.AccountTransitionRules.isRecoverable(transition, available) -> {
                    if (authStore.sessions.firstOrNull { it.accountId == transition.to }?.profiles.isNullOrEmpty()) {
                        authStore.clearTransition()
                        return@launch
                    }
                    switchAccount(transition.to)
                }
                com.music.bitchord.auth.AccountTransitionRules.rollbackTarget(transition, available) != null -> {
                    val source = transition.from
                    authStore.clearTransition()
                    if (source != null && source in available) switchAccount(source)
                }
                else -> authStore.clearTransition()
            }
        }
    }

    private fun persistDetectedProfiles(channels: List<AccountChannel>) {
        val accountId = _activeAccountId.value ?: return
        val current = authStore.sessions.firstOrNull { it.accountId == accountId } ?: return
        val detected = channels.map { channel ->
            YouTubeProfile(
                profileId(channel.pageId, channel.dataSyncId, channel.name),
                channel.name,
                channel.subtitle,
                channel.thumbnailUrl,
                channel.pageId,
                channel.dataSyncId,
                isBrandAccount = channel.pageId != null,
            )
        }
        val stalePlaceholder = if (detected.isEmpty()) emptySet() else current.profiles
            .filter { it.profileId.startsWith("profile:") }
            .map { it.profileId }
            .toSet()
        val profiles = (current.profiles.filter { known ->
            known.profileId !in stalePlaceholder && detected.none { it.profileId == known.profileId }
        } + detected)
        val selected = when {
            current.activeProfileId != null && current.activeProfileId !in stalePlaceholder -> current.activeProfileId
            current.activeProfileId in stalePlaceholder -> detected.singleOrNull()?.profileId
            else -> null
        } ?: profiles.firstOrNull()?.profileId
        authStore.upsertSession(current.copy(profiles = profiles, activeProfileId = selected), activate = false)
        if (selected != null &&
            accountId == authStore.activeSession?.accountId &&
            (authStore.activeProfileId != selected || _activeProfileId.value != selected)
        ) {
            authStore.select(accountId, selected)
            _activeProfileId.value = selected
        }
        _googleAccounts.value = authStore.sessions
    }

    private fun cacheCurrentListener() {
        val key = listenerKey() ?: return
        listenerCache[key] = ListenerSnapshot(
            _account.value,
            libraryState.value,
            historyState.value,
            playlistsState.value,
            playlistOwnedState.value,
        )
    }

    private fun forgetListenerCache(accountId: String) {
        listenerCache.keys -= listenerCacheKeysOf(listenerCache.keys, accountId)
    }

    private fun clearListenerState(restoreCached: Boolean = false) {
        _account.value = null
        channelsGeneration += 1
        channelsJob?.cancel()
        channelsJob = null
        _channels.value = emptyList()
        _channelsLoading.value = false
        cancelLikedSync()
        OnlineLikeCoordinator.resetForListenerChange()
        YtMusicRepository.clearVersionCaches()
        LikeState.clear()
        playlistsLoadingState.value = false
        playlistsState.value = emptyList()
        playlistOwnedState.value = emptyMap()
        clearOwnershipInFlight()
        songMenuState.value = null
        libraryState.value = UiState.Loading
        historyState.value = UiState.Loading
        resetFeedsForListenerChange(true)
        if (restoreCached) listenerCache[listenerKey()]?.let { cached ->
            _account.value = cached.account
            libraryState.value = cached.library
            historyState.value = cached.history
            playlistsState.value = cached.playlists
            playlistOwnedState.value = cached.owned
            (cached.library as? UiState.Success)?.data?.likedSongs?.let { cachedLiked ->
                if (cachedLiked.isNotEmpty()) {
                    LikeState.seedLiked(cachedLiked.mapTo(HashSet()) { it.videoId })
                }
            }
        }
    }

    private fun reloadForAccount() {
        scope.launch {
            Innertube.ensureSessionScope()
            reloadFeedsAndLibraryForAccount()
            loadAccount()
        }
    }

    fun signOut() {
        val current = _activeAccountId.value
        if (current != null && authStore.sessions.size > 1) {
            removeAccount(current)
            return
        }
        scope.launch { runCatching { com.music.bitchord.data.listentogether.ListenTogether.leaveParty() } }
        authStore.signOut()
        listenerCache.clear()
        Innertube.cookie = null
        StreamResolver.onSessionChanged()
        YtMusicRepository.clearVersionCaches()
        signedInState.value = false
        _account.value = null
        Innertube.selectChannel(null, null)
        channelsGeneration += 1
        channelsJob?.cancel()
        channelsJob = null
        _channels.value = emptyList()
        _channelsLoading.value = false
        _selectedChannelKey.value = null
        _selectedChannelName.value = null
        _googleAccounts.value = emptyList()
        _activeAccountId.value = null
        _activeProfileId.value = null
        libraryState.value = UiState.Loading
        historyState.value = UiState.Loading
        resetFeedsForListenerChange(false)
        cancelLikedSync()
        OnlineLikeCoordinator.resetForListenerChange()
        PlaylistSnapshotCache.clearPendingMutations(null)
        LikeState.clear()
        playlistsLoadingState.value = false
        playlistsState.value = emptyList()
        playlistOwnedState.value = emptyMap()
        clearOwnershipInFlight()
        songMenuState.value = null
        loadHomeAfterSignOut()
    }
}
