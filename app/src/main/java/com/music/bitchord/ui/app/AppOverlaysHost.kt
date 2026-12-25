package com.music.bitchord.ui.app

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.session.MediaController
import com.music.bitchord.R
import com.music.bitchord.auth.DiscordLoginScreen
import com.music.bitchord.auth.QobuzAuth
import com.music.bitchord.auth.QobuzLoginScreen
import com.music.bitchord.auth.SpotifyLoginScreen
import com.music.bitchord.data.sources.qobuz.QobuzClient
import com.music.bitchord.ui.screens.QobuzAccountDialog
import com.music.bitchord.auth.WebSessionMode
import com.music.bitchord.auth.YtMusicLoginScreen
import com.music.bitchord.data.AppUpdateChecker
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.model.Account
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.QueueEntryIdentity
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.data.settings.LibraryViewType
import com.music.bitchord.data.settings.LocalMusicScanMode
import com.music.bitchord.data.settings.LocalMusicSort
import com.music.bitchord.data.settings.SongSort
import com.music.bitchord.data.jellyfin.JellyfinRepository
import com.music.bitchord.data.smb.SmbRepository
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.webdav.WebDavRepository
import com.music.bitchord.data.webdav.WebDavUploads
import com.music.bitchord.playback.EXTRA_QUEUE_ENTRY_ID
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.removeQueueEntriesWithUndo
import com.music.bitchord.playback.syncEditedSongMetadataInPlayer
import com.music.bitchord.playback.syncEditedSongsMetadataInPlayer
import com.music.bitchord.ui.AddonBlockedAlert
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.components.AccountProfileSelector
import com.music.bitchord.ui.components.AppLanguageDialog
import com.music.bitchord.ui.components.AudioPipelineDialog
import com.music.bitchord.ui.components.ChoiceAlert
import com.music.bitchord.ui.components.ConfirmationAlert
import com.music.bitchord.ui.components.DacVolumeHud
import com.music.bitchord.ui.components.FieldConfig
import com.music.bitchord.ui.components.FixedVolumeAlert
import com.music.bitchord.ui.components.InfoAlert
import com.music.bitchord.ui.components.ListenBrainzTokenAlert
import com.music.bitchord.ui.components.LyricsSourcesDialog
import com.music.bitchord.ui.components.ServerEditorHost
import com.music.bitchord.ui.components.TranslationLanguageDialog
import com.music.bitchord.ui.components.UpdateAvailableDialog
import com.music.bitchord.ui.components.WebDavConflictAlert
import com.music.bitchord.ui.navigation.AppRoute
import com.music.bitchord.ui.onboarding.OnboardingScreen
import com.music.bitchord.ui.replay.ReplayShareSheet
import com.music.bitchord.ui.replay.ReplayState
import com.music.bitchord.ui.replay.ReplayStories
import com.music.bitchord.ui.replay.year.ReplayYear
import com.music.bitchord.ui.replay.year.ReplayYearHost
import com.music.bitchord.ui.screens.BulkSourceImportDialog
import com.music.bitchord.ui.screens.DiscordDialogHost
import com.music.bitchord.ui.screens.DriveBackupAlertsHost
import com.music.bitchord.ui.screens.LocalMusicEffectsAndDialogs
import com.music.bitchord.ui.screens.PartyServerEditor
import com.music.bitchord.ui.screens.SignatureApiEditor
import com.music.bitchord.ui.screens.SourceEditorAlert
import com.music.bitchord.ui.screens.SpotifyCanvasAuthScreen
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppReplayOverlays(
    shell: AppShellState,
    replay: ReplayState,
    replayYear: ReplayYear?,
    account: Account?,
) {
    shell.replayStory?.let { start ->
        replay.summary?.takeUnless { it.isEmpty }?.let { summary ->
            ReplayStories(
                summary = summary,
                start = start,
                onClose = { shell.replayStory = null },
                onShare = { card ->
                    shell.replaySharePage = card
                    shell.showReplayShare = true
                },
                paused = shell.showReplayShare,
            )
        }
    }

    if (shell.showReplayShare) {
        replay.summary?.takeUnless { it.isEmpty }?.let { summary ->
            ModalBottomSheet(
                onDismissRequest = { shell.showReplayShare = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = MaterialTheme.colorScheme.background,
            ) {
                ReplayShareSheet(
                    summary = summary,
                    holder = account?.name.orEmpty(),
                    memberSince = replay.memberSince,
                    page = shell.replaySharePage,
                    onDismiss = { shell.showReplayShare = false },
                )
            }
        }
    }

    ReplayYearHost(
        year = replayYear,
        open = shell.yearStoryOpen,
        onClose = { shell.yearStoryOpen = false },
    )
}

@Composable
internal fun AppOnboardingAndAuthOverlays(
    shell: AppShellState,
    viewModel: MainViewModel,
    onboardingShown: MutableTransitionState<Boolean>,
    signedIn: Boolean,
    account: Account?,
) {
    AnimatedVisibility(
        visibleState = onboardingShown,
        enter = EnterTransition.None,
        exit = slideOutVertically(
            tween<IntOffset>(durationMillis = 560, easing = OnboardingDismissEasing),
        ) { it },
    ) {
        OnboardingScreen(
            signedIn = signedIn,
            initialName = remember {
                ListenTogether.nickname().ifBlank { account?.name.orEmpty() }
            },
            onNameChosen = ListenTogether::setNickname,
            onSignIn = { shell.webSession = WebSessionMode.SIGN_IN },
            onFinish = AppSettings::setOnboardingComplete,
        )
    }

    shell.webSession?.let { mode ->
        YtMusicWebSessionOverlay(mode = mode, shell = shell, viewModel = viewModel)
    }
}

@Composable
private fun YtMusicWebSessionOverlay(
    mode: WebSessionMode,
    shell: AppShellState,
    viewModel: MainViewModel,
) {
    val googleAccounts by viewModel.googleAccounts.collectAsStateWithLifecycle()
    val activeAccountId by viewModel.activeAccountId.collectAsStateWithLifecycle()
    BackHandler { shell.webSession = null }
    var captureRequest by remember(mode) { mutableIntStateOf(0) }
    var captureFailed by remember(mode) { mutableStateOf(false) }
    var pageReady by remember(mode) { mutableStateOf(false) }
    var confirmingProfile by remember(mode) { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { shell.webSession = null }) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.close),
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = when (mode) {
                            WebSessionMode.SIGN_IN -> stringResource(R.string.sign_in_youtube_music)
                            WebSessionMode.SWITCH_CHANNEL -> stringResource(R.string.choose_profile)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    if (pageReady) {
                        Text(
                            text = if (captureFailed) {
                                stringResource(R.string.profile_unavailable)
                            } else {
                                stringResource(R.string.switch_profile_hint)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                        )
                    }
                }
                if (pageReady) {
                    TextButton(
                        onClick = {
                            captureFailed = false
                            confirmingProfile = true
                            captureRequest++
                        },
                        enabled = !confirmingProfile,
                    ) {
                        Text(
                            if (confirmingProfile) stringResource(R.string.checking)
                            else stringResource(R.string.use_this_profile),
                        )
                    }
                }
            }
            YtMusicLoginScreen(
                mode = mode,
                initialCookie = if (mode == WebSessionMode.SWITCH_CHANNEL) {
                    googleAccounts.firstOrNull { it.accountId == activeAccountId }?.cookie
                } else null,
                captureRequest = captureRequest,
                onPageReady = { pageReady = it },
                onCaptureUnavailable = {
                    confirmingProfile = false
                    captureFailed = true
                },
                onCaptured = { session ->
                    viewModel.onWebSession(session, mode) { accepted ->
                        confirmingProfile = false
                        if (accepted) {
                            shell.webSession = null
                            if (mode == WebSessionMode.SIGN_IN) {
                                viewModel.navigator.clear()
                                shell.selectedTab = TAB_LIBRARY
                            }
                        } else {
                            captureFailed = true
                        }
                    }
                },
            )
        }
    }
}

@Composable
internal fun AppChromeDialogsHost(
    shell: AppShellState,
    viewModel: MainViewModel,
    controller: MediaController?,
    onboardingComplete: Boolean,
    updateNotice: AppUpdateChecker.UpdateInfo?,
    detail: DetailPage?,
    activeLocalPage: DetailPage?,
    detailListState: LazyListState,
    isLocalArtistDetail: Boolean,
    songSort: SongSort,
    folderSortOf: (String) -> LocalMusicSort,
    folderViewTypeOf: (String) -> LibraryViewType,
    localMusicScanMode: LocalMusicScanMode,
    importLocalPlaylist: () -> Unit,
    launchMediaPermission: () -> Unit,
    playerRaised: Boolean,
) {
    AppUpdateAndSortDialogs(
        shell = shell,
        viewModel = viewModel,
        onboardingComplete = onboardingComplete,
        updateNotice = updateNotice,
        detail = detail,
        activeLocalPage = activeLocalPage,
        detailListState = detailListState,
        isLocalArtistDetail = isLocalArtistDetail,
        songSort = songSort,
        folderSortOf = folderSortOf,
        folderViewTypeOf = folderViewTypeOf,
        localMusicScanMode = localMusicScanMode,
        importLocalPlaylist = importLocalPlaylist,
    )
    AppLocalAndAccountDialogs(
        shell = shell,
        viewModel = viewModel,
        controller = controller,
        activeLocalPage = activeLocalPage,
        launchMediaPermission = launchMediaPermission,
    )
    AppServerAndUploadDialogs(shell = shell)
    AppThirdPartyWebAuthOverlays(shell = shell)
    AppSourceAndSystemDialogs(
        shell = shell,
        viewModel = viewModel,
        playerRaised = playerRaised,
        isPlaying = controller?.isPlaying == true,
    )
}

@Composable
private fun AppUpdateAndSortDialogs(
    shell: AppShellState,
    viewModel: MainViewModel,
    onboardingComplete: Boolean,
    updateNotice: AppUpdateChecker.UpdateInfo?,
    detail: DetailPage?,
    activeLocalPage: DetailPage?,
    detailListState: LazyListState,
    isLocalArtistDetail: Boolean,
    songSort: SongSort,
    folderSortOf: (String) -> LocalMusicSort,
    folderViewTypeOf: (String) -> LibraryViewType,
    localMusicScanMode: LocalMusicScanMode,
    importLocalPlaylist: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val modals = shell.chromeModals
    val librarySort by AppSettings.librarySort.collectAsStateWithLifecycle()
    val libraryShelfSorts by AppSettings.libraryShelfSorts.collectAsStateWithLifecycle()

    if (shell.showUpdateDialog && onboardingComplete) {
        updateNotice?.let { update ->
            UpdateAvailableDialog(
                version = update.version,
                notes = update.notes,
                hazeState = shell.hazeState,
                onDismiss = { shell.showUpdateDialog = false },
                onDownload = {
                    if (update.apkUrl != null) {
                        scope.launch { AppUpdateChecker.downloadApk(context) }
                    } else {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releaseUrl)))
                        shell.showUpdateDialog = false
                    }
                },
                onCancelDownload = { AppUpdateChecker.cancelDownload() },
                onInstall = {
                    val ready = AppUpdateChecker.download.value as? AppUpdateChecker.DownloadState.Ready
                    ready?.let { AppUpdateChecker.installApk(context, it.file) }
                },
                onOpenReleasePage = {
                    AppUpdateChecker.resetDownload()
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releaseUrl)))
                    shell.showUpdateDialog = false
                },
            )
        }
    }

    if (modals.showLyricsSources) {
        BackHandler { modals.showLyricsSources = false }
        LyricsSourcesDialog(
            hazeState = shell.hazeState,
            onDismiss = { modals.showLyricsSources = false },
        )
    }

    if (modals.librarySortMenuOpen) {
        val activeShelf = (viewModel.navigator.entries.lastOrNull()?.route as? AppRoute.LibraryShowAll)?.shelf
        val activeShelfTitle = activeShelf?.title?.trim()
        val effectiveLibrarySort = activeShelfTitle?.takeIf { it.isNotEmpty() }?.let { libraryShelfSorts[it] } ?: librarySort
        BackHandler { modals.librarySortMenuOpen = false }
        FrostedLibrarySortMenu(
            hazeState = shell.hazeState,
            shelf = activeShelf,
            selected = effectiveLibrarySort,
            onSelect = { option, dismiss ->
                AppSettings.setLibrarySortForShelf(activeShelfTitle, option)
                shell.libraryShowAllGridState.requestScrollToItem(0)
                if (dismiss) modals.librarySortMenuOpen = false
            },
            onDismiss = { modals.librarySortMenuOpen = false },
        )
    }

    if (shell.songSortMenuOpen) {
        val browseId = detail?.browseId
        val detailStack by viewModel.detailStack.collectAsStateWithLifecycle()
        val activeArtistShelf = (viewModel.navigator.visibleRoute(detailStack.size) as? AppRoute.ArtistShelf)?.shelf
        val detailSongs = (detail?.songs as? UiState.Success)?.data.orEmpty()
        val isCacheRelease = browseId == com.music.bitchord.ui.screens.CACHE_FOLDER_BROWSE_ID ||
            LocalGroups.folderOf(browseId) == com.music.bitchord.ui.screens.CACHE_FOLDER_BROWSE_ID
        val isDownloadRelease = browseId != null &&
            com.music.bitchord.download.Downloads.recordIdOf(browseId) != null
        val sortKey = browseId?.let {
            com.music.bitchord.ui.screens.detailSortKey(it, activeArtistShelf, isLocalArtistDetail)
        }
        val isAllArtistSongsShelf = activeArtistShelf?.moreBrowseId == com.music.bitchord.ui.screens.ARTIST_ALL_SONGS_SHELF_ID
        BackHandler { shell.songSortMenuOpen = false }
        FrostedSortMenu(
            hazeState = shell.hazeState,
            selected = songSort,
            songs = detailSongs,
            browseId = browseId,
            activeArtistShelf = activeArtistShelf.takeUnless { isAllArtistSongsShelf },
            isAlbum = detail?.type == BrowseType.ALBUM,
            isLocalArtist = isLocalArtistDetail,
            isLocalAlbumArtist = LocalGroups.isAlbumArtist(browseId),
            isLocalGenre = LocalGroups.isGenre(browseId),
            isLocalYear = LocalGroups.isYear(browseId),
            isLocalFolder = LocalGroups.isDirectory(browseId),
            isDownloadRelease = isDownloadRelease,
            offerTrackNumber = !isCacheRelease && activeArtistShelf == null &&
                detailSongs.any { it.trackNumber != null || it.localDiscNumber != null },
            onSelect = { option, dismiss ->
                sortKey?.let { AppSettings.setDetailSongSort(it, option) }
                detailListState.requestScrollToItem(0)
                if (dismiss) shell.songSortMenuOpen = false
            },
            onDismiss = { shell.songSortMenuOpen = false },
        )
    }

    val menuFolder = activeLocalPage?.browseId?.takeIf { it.isDeviceFolder() }
    if (shell.folderMenuOpen && menuFolder != null) {
        val folderSongs = (activeLocalPage?.songs as? UiState.Success)?.data.orEmpty()
        FolderMenuOverlay(
            menuFolder = menuFolder,
            hazeState = shell.hazeState,
            viewType = folderViewTypeOf(menuFolder),
            folderSort = folderSortOf(menuFolder),
            folderState = shell.localFolderStates[menuFolder],
            folderSongs = folderSongs,
            localMusicScanMode = localMusicScanMode,
            viewModel = viewModel,
            onOpenFolderPicker = { shell.showLocalFolderPicker = true },
            onOpenClearConfirm = { shell.showClearLocalConfirm = true },
            onCreatePlaylist = { shell.creatingOfflinePlaylist = true },
            onImportPlaylist = importLocalPlaylist,
            onSortApplied = {
                val activeList = if (detail == null && shell.selectedTab == TAB_LOCAL) {
                    shell.localTabListState
                } else {
                    detailListState
                }
                activeList.requestScrollToItem(0)
            },
            onDismiss = { shell.folderMenuOpen = false },
        )
    }
}

@Composable
private fun AppLocalAndAccountDialogs(
    shell: AppShellState,
    viewModel: MainViewModel,
    controller: MediaController?,
    activeLocalPage: DetailPage?,
    launchMediaPermission: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val modals = shell.chromeModals
    val googleAccounts by viewModel.googleAccounts.collectAsStateWithLifecycle()
    val activeAccountId by viewModel.activeAccountId.collectAsStateWithLifecycle()
    val activeProfileId by viewModel.activeProfileId.collectAsStateWithLifecycle()
    val listenBrainzToken by AppSettings.listenBrainzToken.collectAsStateWithLifecycle()

    LocalMusicEffectsAndDialogs(
        viewModel = viewModel,
        topDetailBrowseId = activeLocalPage?.browseId,
        showFolderPicker = shell.showLocalFolderPicker,
        showClearConfirm = shell.showClearLocalConfirm,
        onDismissFolderPicker = { shell.showLocalFolderPicker = false },
        onDismissClearConfirm = { shell.showClearLocalConfirm = false },
        onRequestStorageForScan = { mode, folders, excluded ->
            shell.pendingLocalScan = Triple(mode, folders, excluded)
            launchMediaPermission()
        },
        onSongsDeleted = { deleted ->
            val c = controller ?: return@LocalMusicEffectsAndDialogs
            val ids = deleted.flatMap { listOfNotNull(it.videoId, it.localUri) }.toSet()
            val identities = ArrayList<QueueEntryIdentity>()
            val occurrences = HashMap<Pair<String, String?>, Int>()
            for (i in 0 until c.mediaItemCount) {
                val item = c.getMediaItemAt(i)
                val entryId = item.mediaMetadata.extras?.getString(EXTRA_QUEUE_ENTRY_ID)
                val key = item.mediaId to entryId
                val occ = occurrences[key] ?: 0
                occurrences[key] = occ + 1
                if (item.mediaId in ids) {
                    identities += QueueEntryIdentity(item.mediaId, entryId, occ)
                }
            }
            if (identities.isNotEmpty()) {
                scope.launch {
                    if (!c.removeQueueEntriesWithUndo(identities, recordUndo = false)) {
                        for (i in (c.mediaItemCount - 1) downTo 0) {
                            if (c.getMediaItemAt(i).mediaId in ids) c.removeMediaItem(i)
                        }
                    }
                }
            }
        },
        onSongTagsUpdated = { updated ->
            viewModel.onLocalSongMetadataUpdated(updated)
            syncEditedSongMetadataInPlayer(controller, updated)
        },
        onArtworkUpdated = { updated ->
            viewModel.onLocalSongsMetadataUpdated(updated, includeArtwork = true)
            syncEditedSongsMetadataInPlayer(controller, updated, includeArtwork = true)
        },
        onNotice = shell::showQueueNotice,
    )

    if (modals.showAccountSelector) {
        BackHandler { modals.showAccountSelector = false }
        AccountProfileSelector(
            accounts = googleAccounts,
            activeAccountId = activeAccountId,
            activeProfileId = activeProfileId,
            hazeState = shell.hazeState,
            onSelect = { selected, profile -> viewModel.selectProfile(selected.accountId, profile.profileId) },
            onAddAccount = {
                modals.showAccountSelector = false
                shell.webSession = WebSessionMode.SIGN_IN
            },
            onRemoveAccount = { selected ->
                viewModel.removeAccount(selected.accountId)
                modals.showAccountSelector = false
            },
            onOpenSettings = {
                modals.showAccountSelector = false
                viewModel.navigator.push(AppRoute.Settings)
            },
            onDismiss = { modals.showAccountSelector = false },
        )
    }

    if (modals.showAppLanguage) {
        BackHandler { modals.showAppLanguage = false }
        AppLanguageDialog(
            hazeState = shell.hazeState,
            onDismiss = { modals.showAppLanguage = false },
        )
    }

    if (modals.showTranslationLanguage) {
        BackHandler { modals.showTranslationLanguage = false }
        TranslationLanguageDialog(
            hazeState = shell.hazeState,
            onDismiss = { modals.showTranslationLanguage = false },
        )
    }

    if (modals.showListenBrainzLogin) {
        var tokenInput by remember { mutableStateOf(listenBrainzToken) }
        ListenBrainzTokenAlert(
            hazeState = shell.hazeState,
            tokenInput = tokenInput,
            onTokenInputChange = { tokenInput = it },
            onSave = {
                AppSettings.setListenBrainzToken(tokenInput.trim())
                modals.showListenBrainzLogin = false
            },
            onDismiss = { modals.showListenBrainzLogin = false },
        )
    }
}

@Composable
private fun AppServerAndUploadDialogs(shell: AppShellState) {
    val modals = shell.chromeModals
    if (modals.showWebDavEditor) {
        BackHandler { modals.showWebDavEditor = false }
        ServerEditorHost(
            hazeState = shell.hazeState,
            title = stringResource(R.string.webdav),
            description = stringResource(R.string.webdav_description),
            fields = listOf(
                FieldConfig(
                    initial = AppSettings.webdavUrl.value,
                    placeholder = stringResource(R.string.webdav_server_url_hint),
                    keyboardType = KeyboardType.Uri,
                ),
                FieldConfig(
                    initial = AppSettings.webdavUsername.value,
                    placeholder = stringResource(R.string.username),
                ),
                FieldConfig(
                    initial = AppSettings.webdavPassword.value,
                    placeholder = stringResource(R.string.password),
                    keyboardType = KeyboardType.Password,
                    isPassword = true,
                ),
            ),
            canSubmit = { it[0].isNotBlank() },
            testFailedRes = R.string.webdav_test_failed,
            onTest = { (url, username, password) ->
                WebDavRepository.testConnection(url.trim(), username.trim(), password)
            },
            onSave = { (url, username, password) ->
                AppSettings.setWebDavUrl(url.trim())
                AppSettings.setWebDavUsername(username.trim())
                AppSettings.setWebDavPassword(password)
                modals.showWebDavEditor = false
            },
            onDismiss = { modals.showWebDavEditor = false },
        )
    }

    if (modals.showSmbEditor) {
        BackHandler { modals.showSmbEditor = false }
        ServerEditorHost(
            hazeState = shell.hazeState,
            title = stringResource(R.string.smb),
            description = stringResource(R.string.smb_description),
            fields = listOf(
                FieldConfig(
                    initial = AppSettings.smbHost.value,
                    placeholder = stringResource(R.string.smb_server_hint),
                    keyboardType = KeyboardType.Uri,
                ),
                FieldConfig(
                    initial = AppSettings.smbShare.value,
                    placeholder = stringResource(R.string.smb_share_hint),
                ),
                FieldConfig(
                    initial = AppSettings.smbBasePath.value,
                    placeholder = stringResource(R.string.smb_folder_hint),
                ),
                FieldConfig(
                    initial = AppSettings.smbUsername.value,
                    placeholder = stringResource(R.string.username),
                ),
                FieldConfig(
                    initial = AppSettings.smbPassword.value,
                    placeholder = stringResource(R.string.password),
                    keyboardType = KeyboardType.Password,
                    isPassword = true,
                ),
            ),
            canSubmit = { it[0].isNotBlank() && it[1].isNotBlank() },
            testFailedRes = R.string.smb_test_failed,
            onTest = { (host, share, folder, username, password) ->
                SmbRepository.testConnection(host.trim(), share.trim(), folder.trim(), username.trim(), password)
            },
            onSave = { (host, share, folder, username, password) ->
                AppSettings.setSmbHost(host.trim())
                AppSettings.setSmbShare(share.trim())
                AppSettings.setSmbBasePath(folder.trim())
                AppSettings.setSmbUsername(username.trim())
                AppSettings.setSmbPassword(password)
                modals.showSmbEditor = false
            },
            onDismiss = { modals.showSmbEditor = false },
        )
    }

    if (modals.showJellyfinEditor) {
        ServerEditorHost(
            hazeState = shell.hazeState,
            title = stringResource(R.string.jellyfin),
            description = stringResource(R.string.jellyfin_description),
            fields = listOf(
                FieldConfig(
                    initial = AppSettings.jellyfinUrl.value,
                    placeholder = stringResource(R.string.jellyfin_server_url_hint),
                    keyboardType = KeyboardType.Uri,
                ),
                FieldConfig(
                    initial = AppSettings.jellyfinUsername.value,
                    placeholder = stringResource(R.string.username),
                ),
                FieldConfig(
                    initial = "",
                    placeholder = stringResource(R.string.password),
                    keyboardType = KeyboardType.Password,
                    isPassword = true,
                ),
            ),
            canSubmit = { it[0].isNotBlank() && it[1].isNotBlank() },
            testFailedRes = R.string.jellyfin_test_failed,
            onTest = { (url, username, password) ->
                JellyfinRepository.testConnection(url.trim(), username.trim(), password)
            },
            onSaveSuspend = { (url, username, password) ->
                JellyfinRepository.signInAndSave(url.trim(), username.trim(), password)
            },
            onSave = { modals.showJellyfinEditor = false },
            onDismiss = { modals.showJellyfinEditor = false },
        )
    }

    val uploadConflict by WebDavUploads.conflict.collectAsStateWithLifecycle()
    uploadConflict?.let { req ->
        var applyToAll by remember(req) { mutableStateOf(false) }
        val answer: (WebDavUploads.Choice) -> Unit = { choice ->
            req.answer.complete(WebDavUploads.Resolution(choice, applyToAll))
        }
        BackHandler { answer(WebDavUploads.Choice.SKIP) }
        WebDavConflictAlert(
            hazeState = shell.hazeState,
            fileName = req.fileName,
            showApplyToAll = req.remaining > 0,
            applyToAll = applyToAll,
            onApplyToAllChange = { applyToAll = it },
            onOverwrite = { answer(WebDavUploads.Choice.OVERWRITE) },
            onKeepBoth = { answer(WebDavUploads.Choice.KEEP_BOTH) },
            onSkip = { answer(WebDavUploads.Choice.SKIP) },
            onDismiss = { answer(WebDavUploads.Choice.SKIP) },
        )
    }
}

@Composable
private fun AppThirdPartyWebAuthOverlays(shell: AppShellState) {
    val modals = shell.chromeModals
    val qobuzScope = rememberCoroutineScope()
    if (modals.showDiscordLogin) {
        BackHandler { modals.showDiscordLogin = false }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { modals.showDiscordLogin = false }) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.close),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Text(
                        "Sign in to Discord",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
                DiscordLoginScreen(
                    onTokenCaptured = { token ->
                        AppSettings.setDiscordToken(token)
                        AppSettings.setDiscordRpcEnabled(true)
                        modals.showDiscordLogin = false
                    },
                )
            }
        }
    }

    if (modals.showSpotifyLogin) {
        BackHandler { modals.showSpotifyLogin = false }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { modals.showSpotifyLogin = false }) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.close),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Text(
                        stringResource(R.string.spotify_sign_in),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
                SpotifyLoginScreen(
                    modifier = Modifier.navigationBarsPadding(),
                    onConnected = { token ->
                        AppSettings.setSpotifySpdcToken(token)
                        modals.showSpotifyLogin = false
                    },
                )
            }
        }
    }

    if (modals.showSpotifyCanvasAuth) {
        BackHandler { modals.showSpotifyCanvasAuth = false }
        SpotifyCanvasAuthScreen(onNavigateUp = { modals.showSpotifyCanvasAuth = false })
    }

    if (modals.showQobuzLogin) {
        BackHandler { modals.showQobuzLogin = false }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { modals.showQobuzLogin = false }) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.close),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Text(
                        stringResource(R.string.qobuz_sign_in_web),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
                QobuzLoginScreen(
                    modifier = Modifier
                        .weight(1f)
                        .navigationBarsPadding(),
                    onConnected = { rawToken, capturedAppId ->
                        modals.showQobuzLogin = false
                        val token = QobuzClient.normalizeAuthToken(rawToken) ?: return@QobuzLoginScreen
                        qobuzScope.launch {
                            val client = QobuzClient()
                            try {
                                val user = client.verifySession(
                                    userAuthToken = token,
                                    customAppId = capturedAppId,
                                )
                                QobuzAuth.saveSession(
                                    userAuthToken = token,
                                    userId = user.id.takeIf { it > 0L }?.toString(),
                                    displayName = user.bestName,
                                    subscriptionLabel = user.subscriptionLabel,
                                    canStream = user.canStreamFullTracks,
                                    appId = capturedAppId,
                                )
                                SourceRegistry.onQobuzAuthChanged(signedIn = true)
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: com.music.bitchord.data.sources.qobuz.QobuzAuthException) {
                                com.music.bitchord.data.TrackLog.w("BitChord", "Qobuz web login token rejected: ${e.message}")
                            } catch (e: Exception) {
                                com.music.bitchord.data.TrackLog.w("BitChord", "Qobuz web login verify deferred: ${e.message}")
                                QobuzAuth.saveSession(
                                    userAuthToken = token,
                                    userId = null,
                                    displayName = null,
                                    subscriptionLabel = null,
                                    canStream = true,
                                    appId = capturedAppId,
                                )
                                SourceRegistry.onQobuzAuthChanged(signedIn = true)
                            } finally {
                                client.release()
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun AppSourceAndSystemDialogs(
    shell: AppShellState,
    viewModel: MainViewModel,
    playerRaised: Boolean,
    isPlaying: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val modals = shell.chromeModals
    val pendingFixedVolumeApproval by BitPerfectOutput.fixedVolumeApprovalRequest.collectAsStateWithLifecycle()

    if (modals.showQobuzAccount) {
        QobuzAccountDialog(
            onDismiss = { modals.showQobuzAccount = false },
            onOpenWebLogin = { modals.showQobuzLogin = true },
        )
    }

    modals.discordDialog?.let { which ->
        DiscordDialogHost(
            which = which,
            hazeState = shell.hazeState,
            onDismiss = { modals.discordDialog = null },
        )
    }

    if (modals.editingPartyServer) {
        PartyServerEditor(
            hazeState = shell.hazeState,
            onDismiss = { modals.editingPartyServer = false },
        )
    }

    if (modals.editingSignatureApi) {
        SignatureApiEditor(
            hazeState = shell.hazeState,
            onDismiss = { modals.editingSignatureApi = false },
        )
    }

    if (modals.importingSources) {
        BulkSourceImportDialog(onDismiss = { modals.importingSources = false })
    }

    modals.editingSource?.let { config ->
        SourceEditorAlert(
            hazeState = shell.hazeState,
            config = config,
            onDismiss = { modals.editingSource = null },
            onSaved = { modals.editingSource = null },
            onDelete = {
                SourceRegistry.remove(config.id)
                modals.editingSource = null
            },
            scope = scope,
        )
    }

    modals.choosingSourceQuality?.let { config ->
        ChoiceAlert(
            hazeState = shell.hazeState,
            title = stringResource(R.string.audio_quality),
            message = null,
            options = config.qualityOptions,
            selected = config.activeQuality,
            label = { it?.label.orEmpty() },
            onSelect = { option ->
                SourceRegistry.config(config.id)?.let {
                    SourceRegistry.update(it.copy(pickedQuality = option?.value))
                }
                modals.choosingSourceQuality = null
            },
            onDismiss = { modals.choosingSourceQuality = null },
        )
    }

    if (modals.confirmJioSaavn) {
        ConfirmationAlert(
            hazeState = shell.hazeState,
            title = stringResource(R.string.enable_jiosaavn),
            description = stringResource(R.string.jiosaavn_mismatch_warning),
            confirmLabel = stringResource(R.string.enable_anyway),
            onConfirm = {
                SourceRegistry.configs.value
                    .firstOrNull { it.kind == SourceKind.JIOSAAVN }
                    ?.let { SourceRegistry.setEnabled(it.id, true) }
                modals.confirmJioSaavn = false
            },
            onDismiss = { modals.confirmJioSaavn = false },
        )
    }

    DriveBackupAlertsHost(
        alerts = modals.driveAlerts,
        hazeState = shell.hazeState,
        onRestoreStarted = { if (viewModel.navigator.visibleRoute() == AppRoute.DriveDevices) viewModel.navigator.pop() },
    )

    if (modals.showAudioPipeline) {
        BackHandler { modals.showAudioPipeline = false }
        AudioPipelineDialog(
            hazeState = shell.hazeState,
            onDismiss = { modals.showAudioPipeline = false },
            isPlaying = isPlaying,
            onOpenAudioSettings = null,
        )
    }

    if (pendingFixedVolumeApproval != null) {
        BackHandler { BitPerfectOutput.dismissFixedVolumeApproval() }
        FixedVolumeAlert(
            hazeState = shell.hazeState,
            deviceLabel = pendingFixedVolumeApproval?.label,
            onAllowFixedVolume = {
                BitPerfectOutput.approveFixedVolume(context)
            },
            onUseSoftwareVolume = {
                AppSettings.setUsbSoftwareVolume(true)
                BitPerfectOutput.dismissFixedVolumeApproval()
            },
            onDismiss = {
                BitPerfectOutput.dismissFixedVolumeApproval()
            },
        )
    }

    DacVolumeHud(shell.hazeState)

    modals.blockedAddonSong?.let { song ->
        AddonBlockedAlert(
            hazeState = shell.hazeState,
            song = song,
            onDismiss = { modals.blockedAddonSong = null },
        )
    }

    modals.addonLeftOutOfDownload?.let { (addon, why) ->
        InfoAlert(
            hazeState = shell.hazeState,
            title = stringResource(R.string.download_addon_left_out_title, addon),
            description = when (why) {
                SourceRegistry.DownloadExclusion.DOWNLOADS_NOT_ALLOWED ->
                    stringResource(R.string.download_addon_not_allowed, addon)
                SourceRegistry.DownloadExclusion.NEEDS_LOSSLESS_OUTPUT ->
                    stringResource(R.string.download_addon_needs_lossless_output, addon)
            },
            onDismiss = { modals.addonLeftOutOfDownload = null },
            inOwnWindow = playerRaised || modals.songActions != null || shell.browseActions != null,
        )
    }
}
