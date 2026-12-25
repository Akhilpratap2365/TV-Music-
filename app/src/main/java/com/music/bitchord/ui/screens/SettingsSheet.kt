package com.music.bitchord.ui.screens

import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.wear.WatchInstaller
import android.content.Context
import androidx.annotation.StringRes
import android.content.Intent
import android.media.AudioFormat
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LightMode
import com.music.bitchord.data.settings.KeepScreenOnMode
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurOff
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Brightness4
import androidx.compose.material.icons.rounded.Cached
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Gradient
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.MusicOff
import androidx.compose.material.icons.rounded.MotionPhotosOff
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.WebAssetOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material.icons.rounded.Wifi
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import com.music.bitchord.data.lyrics.translationLanguageName
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import com.music.bitchord.ui.components.IosSwitch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.music.bitchord.data.model.HomeSections
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.abs
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import com.music.bitchord.ui.components.PillSegmentedControl
import com.music.bitchord.ui.components.isGlassSupported
import com.music.bitchord.ui.components.languageDisplayNameRes
import com.music.bitchord.ui.components.MessageState
import com.music.bitchord.ui.components.SearchField
import com.music.bitchord.ui.components.thumbnailBorder
import com.music.bitchord.ui.performance.resolvePerformanceRefreshRate
import com.music.bitchord.ui.performance.supportedPerformanceRefreshRates
import com.music.bitchord.data.model.Account
import com.music.bitchord.data.LocalMediaRepository
import com.music.bitchord.data.NerdStats
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.OutputPcmMode
import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.playback.AudioOutputStatus
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.audio.bitperfect.DacMemory
import com.music.bitchord.data.settings.AutomixPerformanceMode
import com.music.bitchord.R
import com.music.bitchord.data.sources.DeviceCodecs
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.settings.AudioQuality
import com.music.bitchord.data.settings.DownloadQuality
import com.music.bitchord.data.settings.ThemeMode
import com.music.bitchord.data.settings.AppFont
import com.music.bitchord.data.settings.LyricsStyle
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.data.settings.PlayerTheme
import com.music.bitchord.data.stats.Backup
import com.music.bitchord.playback.AudioCache
import com.music.bitchord.ui.player.LyricsStyleSample
import com.music.bitchord.ui.player.NowPlayingLayoutPicker
import com.music.bitchord.ui.player.lyricsStyleLabel
import com.music.bitchord.ui.player.nowPlayingLayoutLabel
import com.music.bitchord.ui.player.VinylAppearanceEditor
import com.music.bitchord.ui.player.fullBleedArtworkAvailable
import com.music.bitchord.data.AppDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import java.util.Locale

/**
 * Grouped settings, in the shape phones have taught people to expect: inset
 * cards of rows, a leading glyph per row, the current value on the right, and a
 * plain-language footer under any group whose effect isn't obvious from its
 * title. Anything with more than two choices opens a sheet rather than pushing
 * a row of chips into the layout.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    /** The window's width, for the gates that depend on it. */
    windowWidth: Dp,
    signedIn: Boolean,
    account: Account?,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onAccountScrobbling: () -> Unit,
    onEqualizer: () -> Unit,
    onOpenReplay: () -> Unit,
    /** Opens [DriveBackupScreen], under Backup and Restore. */
    onDriveBackup: () -> Unit,
    onLyricsSources: () -> Unit,
    onTranslationLanguage: () -> Unit,
    onSources: () -> Unit,
    onListenTogether: () -> Unit,
    onWearOs: () -> Unit,
    onSpotifyCanvasAuth: () -> Unit,
    onAppLanguage: () -> Unit,
    onEditSignatureApi: () -> Unit,
    /** Opens the full Audio Pipeline dialog from Settings -> Playback. */
    onOpenAudioPipeline: () -> Unit = {},
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    /**
     * The category this page is, or null for the main page — which lists the
     * categories rather than their rows, until something is typed into its
     * search field.
     */
    section: SettingsCategory? = null,
    /** Opens one category as a page of its own. */
    onOpenSection: (SettingsCategory) -> Unit = {},
    /** Opens a choice with more options than its row can show, as a page. */
    onOpenChoice: (SettingsChoiceKind) -> Unit = {},
    /** Opens the full-window warning before JioSaavn is opted into from Settings search. */
    onConfirmJioSaavn: () -> Unit = {},
) {
    val context = LocalContext.current
    val prefs = rememberSettingsPrefs()
    with(prefs) {
    val liquidGlassSupported = isGlassSupported()
    val playingDolbyAtmos = playingFormat?.isDolbyAtmos == true
    val localOnly = appMode == com.music.bitchord.data.settings.AppMode.LOCAL_ONLY
    var showLocalFolderPicker by remember { mutableStateOf(false) }
    var confirmClearLocalLibrary by remember { mutableStateOf(false) }
    val currentDisplay = LocalView.current.display
    val supportedRefreshRates = remember(currentDisplay) {
        currentDisplay.supportedPerformanceRefreshRates()
    }
    val selectedPerformanceRefreshRate = remember(currentDisplay, performanceRefreshRate) {
        currentDisplay.resolvePerformanceRefreshRate(performanceRefreshRate)
    }

    LaunchedEffect(selectedPerformanceRefreshRate, performanceRefreshRate) {
        if (selectedPerformanceRefreshRate != performanceRefreshRate) {
            AppSettings.setPerformanceRefreshRate(selectedPerformanceRefreshRate)
        }
    }

    // Filters the rows below — see [SettingsSearch]. Blank shows everything,
    // exactly as if the field weren't there.
    // Saveable so a search survives a trip into one of the pages it found.
    var searchQuery by rememberSaveable { mutableStateOf("") }
    // What the last export or import did, shown on the row that did it rather
    // than as a toast: a backup is the one action here whose outcome nobody can
    // check by looking at the app afterwards. Held per direction, or an import's
    // result reports itself under the word "Export".
    var exportStatus by remember { mutableStateOf<String?>(null) }
    var importStatus by remember { mutableStateOf<String?>(null) }
    var resetStatsStatus by remember { mutableStateOf<String?>(null) }
    var confirmImport by remember { mutableStateOf(false) }
    var confirmResetStats by remember { mutableStateOf(false) }
    var resetLocalHistoryChecked by remember { mutableStateOf(false) }
    var confirmClearSongCache by remember { mutableStateOf(false) }
    var confirmResetDacSettings by remember { mutableStateOf(false) }
    val dacAttached by BitPerfectOutput.dacAttached.collectAsStateWithLifecycle()
    val leadInChoice by BitPerfectOutput.leadInChoice.collectAsStateWithLifecycle()
    val reconnectOnRateChange by BitPerfectOutput.reconnectOnRateChange.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { BitPerfectOutput.refreshDacAttached(context) }
    // An unplug closes the question for good: it must not come back with the next DAC.
    LaunchedEffect(dacAttached) { if (!dacAttached) confirmResetDacSettings = false }
    var showPerformanceWarning by remember { mutableStateOf(false) }
    var showPerformanceConfirmation by remember { mutableStateOf(false) }
    val backupScope = rememberCoroutineScope()

    val batterySettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        showPerformanceConfirmation = true
    }

    /**
     * Both halves go through the system document picker rather than a path of
     * this app's own choosing. That is what puts the file somewhere the user can
     * actually find it — Drive, Files, a folder they already back up — and it
     * means neither direction needs a storage permission, since the grant
     * arrives with the document they picked.
     */
    val exportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { target ->
        if (target == null) return@rememberLauncherForActivityResult
        backupScope.launch {
            exportStatus = Backup.exportTo(context, target).fold(
                onSuccess = { months ->
                    context.getString(R.string.export_succeeded, context.countOfMonths(months))
                },
                onFailure = {
                    context.getString(R.string.export_failed, it.message ?: context.getString(R.string.unknown_error))
                },
            )
        }
    }
    val importPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { source ->
        if (source == null) return@rememberLauncherForActivityResult
        backupScope.launch {
            importStatus = Backup.importFrom(context, source).fold(
                onSuccess = {
                    context.getString(R.string.import_succeeded, context.countOfMonths(it.months), it.from)
                },
                onFailure = {
                    context.getString(R.string.import_failed, it.message ?: context.getString(R.string.unknown_error))
                },
            )
        }
    }
    var showListenBrainzTokenDialog by remember { mutableStateOf(false) }
    val scrobbleScope = rememberCoroutineScope()

    val version = remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "1.0"
    }

    // Made fresh on every pass rather than remembered: it tallies the rows
    // that answered to the query, and that tally has to start from zero each
    // time the query changes.
    //
    // A category page shows all of its rows, so it searches for nothing. The
    // main page searches every category at once: typed into, it lays out the
    // rows that answer from all of them, as the single page Settings once was.
    val search = SettingsSearch(if (section == null) searchQuery else "", inPage = section != null)
    val searching = section == null && searchQuery.isNotBlank()
    val hiddenLocalOnlyCategories = setOf(
        SettingsCategory.DOWNLOADS,
        SettingsCategory.CONTENT_PREFERENCES,
    )
    fun shows(category: SettingsCategory) =
        (!localOnly || category !in hiddenLocalOnlyCategories) && (section == category || searching)
    val watchAvailable = remember { WatchInstaller.available(context) }

    // What is left after a keystroke is a different list, and the offset the
    // last one was scrolled to means nothing in it.
    val scrollState = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
    var isFirstSearchComposition by remember { mutableStateOf(true) }
    LaunchedEffect(searchQuery) {
        if (isFirstSearchComposition) {
            // Skip the initial composition — on Activity recreation, and on
            // coming back from a page opened here: rememberSaveable already
            // restored the scroll position and the query it belongs to.
            isFirstSearchComposition = false
        } else {
            isFirstSearchComposition = false
            scrollState.scrollTo(0)
        }
    }

    val isAudioFidelityPage = section == SettingsCategory.PLAYBACK || section == SettingsCategory.USB_DAC_AUDIO
    val settingsBody: @Composable (Boolean) -> Unit = { pinnedFidelity ->
        if (!pinnedFidelity) {
            SettingsPageTitle(stringResource(section?.title ?: R.string.settings))
        }
        if (section == null) {
            SearchField(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                onSubmit = {},
                placeholder = stringResource(R.string.settings_search_hint),
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 4.dp),
            )

            SearchableSettingsGroup(search) {
                val appModeTitle = stringResource(R.string.app_mode_title)
                row(appModeTitle, "offline", "local", "online", "mode", "streaming") {
                    Column {
                        SettingsRow(
                            icon = SfIcons.Tune,
                            title = appModeTitle,
                            subtitle = stringResource(R.string.app_mode_subtitle),
                        )
                        val modes = listOf(
                            com.music.bitchord.data.settings.AppMode.ONLINE_AND_LOCAL,
                            com.music.bitchord.data.settings.AppMode.LOCAL_ONLY,
                        )
                        SegmentedControl(
                            options = listOf(
                                stringResource(R.string.app_mode_online_local),
                                stringResource(R.string.app_mode_local_only),
                            ),
                            selectedIndex = modes.indexOf(appMode).coerceAtLeast(0),
                            onSelect = { AppSettings.setAppMode(modes[it]) },
                            modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                        )
                    }
                }
            }

            SearchableSettingsGroup(search) {
                val accountTitle = stringResource(R.string.account_integrations)
                // What the row opens is the scrobbling screen, so the services it
                // signs into are worth typing at this field even though none of
                // them is named on the row itself.
                row(accountTitle, "discord", "scrobbling", "last.fm", "listenbrainz") {
                    val avatarUrl = account?.thumbnailUrl?.takeIf { signedIn && !localOnly }
                    SettingsRow(
                        icon = SfIcons.Person,
                        iconContent = avatarUrl?.let { url ->
                            {
                                AsyncImage(
                                    model = url,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(ICON_SIZE).clip(CircleShape),
                                )
                            }
                        },
                        title = accountTitle,
                        subtitle = if (localOnly) {
                            if (AppSettings.scrobblingAvailable) {
                                "${stringResource(R.string.discord)} · ListenBrainz"
                            } else {
                                stringResource(R.string.discord)
                            }
                        } else {
                            account?.email?.takeIf { it.isNotBlank() }
                                ?: stringResource(if (signedIn) R.string.signed_in else R.string.not_signed_in)
                        },
                        onClick = onAccountScrobbling,
                    )
                }
                if (!localOnly) {
                    // Sits with the account rather than with Playback: a party is up to
                    // five signed-in people, and being signed in is the whole of what
                    // the row needs before it will do anything.
                    val listenTogetherTitle = stringResource(R.string.listen_together)
                    row(listenTogetherTitle, "jam", "party", "sync", "friends") {
                        SettingsRow(
                            icon = SfIcons.Groups,
                            title = listenTogetherTitle,
                            subtitle = party.code?.let {
                                stringResource(R.string.listen_together_in_party, it)
                            } ?: stringResource(R.string.listen_together_subtitle),
                            badge = party.members.size.takeIf { party.inParty && it > 1 }?.toString(),
                            onClick = onListenTogether,
                        )
                    }
                }
            }

            // The row that used to sit at the top of this group was called
            // "Lossless / HQ Audio" and toggled `SourceRegistry.setModuleEnabled` —
            // it switched the *module source* on and off, not lossless. Sources
            // above lists that as the module's own row now. Lossless itself is no
            // longer a setting at all — see
            // [SourceResolver.requestForNow][com.music.bitchord.data.sources.SourceResolver.requestForNow].
            SearchableSettingsGroup(
                search,
                header = stringResource(if (localOnly) R.string.source else R.string.audio_quality),
            ) {
                val sourceTitle = stringResource(R.string.source)
                val sourceSubtitle = if (localOnly) {
                    "${stringResource(R.string.webdav)} · ${stringResource(R.string.smb)} · ${stringResource(R.string.jellyfin)}"
                } else {
                    stringResource(R.string.sources_subtitle)
                }
                row(
                    sourceTitle,
                    sourceSubtitle,
                    "webdav",
                    "smb",
                    "jellyfin",
                    if (localOnly) null else "addon",
                    if (localOnly) null else "lossless",
                    key = "source",
                ) {
                    SettingsRow(
                        icon = SfIcons.Extension,
                        title = sourceTitle,
                        subtitle = sourceSubtitle,
                        onClick = onSources,
                    )
                }
                // One line on purpose: it qualifies the row above rather than
                // being a setting of its own, so it reads as part of Sources.
                if (!localOnly) {
                val directSourceTitle = stringResource(R.string.direct_source_stream)
                // Drawn like the animated-cover cellular line: no icon, no divider.
                row(directSourceTitle, "addon", "direct", "prefetch", "read-ahead", divided = false) {
                    // Off for the length of a party: holding every fetch until a
                    // track is about to play would leave this phone behind the
                    // others at each sync — see [DirectSourceGate.isActive].
                    SettingsSubRow(
                        icon = SfIcons.Cloud,
                        title = directSourceTitle,
                        checked = directSourceStream && !party.inParty,
                        onCheckedChange = AppSettings::setDirectSourceStream,
                        subtitle = stringResource(R.string.direct_source_stream_in_party).takeIf { party.inParty },
                        enabled = !party.inParty,
                    )
                }
                row("Seamless Quality Upgrade", "quality", "upgrade", "crossfade", "gapless", divided = false) {
                    SettingsSubRow(
                        icon = SfIcons.Upgrade,
                        title = "Seamless Quality Upgrade",
                        checked = seamlessQualityUpgrade,
                        onCheckedChange = AppSettings::setSeamlessQualityUpgrade,
                        subtitle = "Keep music playing while a better addon stream is prepared. Exclusive DAC output stays Bit-Perfect.",
                    )
                }
                val onWifiTitle = stringResource(R.string.on_wifi)
                row(onWifiTitle, "wi-fi", "streaming quality") {
                    SettingsRow(
                        icon = SfIcons.Wifi,
                        title = onWifiTitle,
                        badge = stringResource(R.string.in_use).takeIf { metered == false },
                        value = wifiQuality.settingsLocalizedLabel(),
                        onClick = { onOpenChoice(SettingsChoiceKind.AUDIO_QUALITY_WIFI) },
                    )
                }
                val onMobileDataTitle = stringResource(R.string.on_mobile_data)
                row(onMobileDataTitle, "cellular", "streaming quality") {
                    SettingsRow(
                        icon = SfIcons.SignalCellularAlt,
                        title = onMobileDataTitle,
                        badge = stringResource(R.string.in_use).takeIf { metered == true },
                        value = cellularQuality.settingsLocalizedLabel(),
                        onClick = { onOpenChoice(SettingsChoiceKind.AUDIO_QUALITY_CELLULAR) },
                    )
                }
                // Sits with the quality ceilings rather than with Playback: it
                // decides which version of a track gets fetched, the same question
                // the two rows above answer, and not how one is played back.
                //
                // Greyed rather than hidden where the device can't decode E-AC-3.
                // A missing row reads as a feature the app doesn't have; a disabled
                // one with a reason under it is the difference between "BitChord
                // has no Atmos" and "this phone has no Dolby decoder", and only the
                // second is true. The stored preference is left untouched either
                // way — see [AppSettings.dolbyAtmos].
                val dolbyAtmosTitle = stringResource(R.string.dolby_atmos)
                row(dolbyAtmosTitle, "dolby", "atmos", "surround", "e-ac-3", "usb", "bitperfect", "addon", divided = false) {
                    SettingsRow(
                        iconPainter = painterResource(R.drawable.ic_dolby_atmos),
                        title = dolbyAtmosTitle,
                        subtitle = stringResource(R.string.dolby_atmos_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = dolbyAtmos,
                                onCheckedChange = AppSettings::setDolbyAtmos,
                            )
                        },
                        onClick = { AppSettings.setDolbyAtmos(!dolbyAtmos) },
                    )
                }
                JioSaavnSearchRow(onConfirmJioSaavn = onConfirmJioSaavn)
                }
            }

            // The categories, each a page of its own — until there is a query,
            // when their rows answer here instead (below).
            if (!searching) {
                SettingsCategoryList(localOnly = localOnly, onOpen = onOpenSection)
                if (watchAvailable) {
                    SettingsGroup {
                        WearOsSettingsRow(onClick = onWearOs)
                    }
                }
            }
            SupportDeveloperGroup(search)
        }

        if (shows(SettingsCategory.DOWNLOADS)) {
            SettingsDownloadsSection(
                prefs = prefs,
                search = search,
                onOpenChoice = onOpenChoice,
            )
        }

        if (shows(SettingsCategory.PLAYBACK)) {
            SettingsPlaybackSection(
                prefs = prefs,
                search = search,
                searching = searching,
                playingDolbyAtmos = playingDolbyAtmos,
                dacAttached = dacAttached,
                pinFidelityHeader = pinnedFidelity,
                onOpenChoice = onOpenChoice,
                onEqualizer = onEqualizer,
                onOpenUsbDacAudio = { onOpenSection(SettingsCategory.USB_DAC_AUDIO) },
                onOpenAudioPipeline = onOpenAudioPipeline,
            )
        }

        if (shows(SettingsCategory.USB_DAC_AUDIO)) {
            SettingsUsbDacAudioSection(
                prefs = prefs,
                search = search,
                dacAttached = dacAttached,
                leadInChoice = leadInChoice,
                reconnectOnRateChange = reconnectOnRateChange,
                pinFidelityHeader = pinnedFidelity,
                onRequestResetDacSettings = { confirmResetDacSettings = true },
                onOpenAudioPipeline = onOpenAudioPipeline,
            )
        }

        if (shows(SettingsCategory.CONTENT_PREFERENCES)) {
            SettingsContentPreferencesSection(
                prefs = prefs,
                search = search,
            )
        }

        if (shows(SettingsCategory.APPEARANCE)) {
            SettingsAppearanceSection(
                prefs = prefs,
                search = search,
                searching = searching,
                localOnly = localOnly,
                liquidGlassSupported = liquidGlassSupported,
                onOpenChoice = onOpenChoice,
                onEditSignatureApi = onEditSignatureApi,
                onSpotifyCanvasAuth = onSpotifyCanvasAuth,
                onLyricsSources = onLyricsSources,
                onTranslationLanguage = onTranslationLanguage,
            )
        }

        if (shows(SettingsCategory.PERFORMANCE)) {
            SettingsPerformanceSection(
                prefs = prefs,
                search = search,
                supportedRefreshRates = supportedRefreshRates,
                selectedPerformanceRefreshRate = selectedPerformanceRefreshRate,
                onRequestPerformanceWarning = { showPerformanceWarning = true },
            )
        }

        if (shows(SettingsCategory.LOCAL_MUSIC)) {
            SettingsLocalMusicSection(
                prefs = prefs,
                search = search,
                onOpenLocalFolderPicker = { showLocalFolderPicker = true },
                onRequestClearLocalLibrary = { confirmClearLocalLibrary = true },
            )
        }

        if (shows(SettingsCategory.STORAGE)) {
            StorageSettingsSection(
                search = search,
                localOnly = localOnly,
                cacheLimitBytes = cacheLimitBytes,
                showCacheFolder = showCacheFolder,
                onRequestClearSongCache = { confirmClearSongCache = true },
            )
        }

        if (searching && watchAvailable) {
            SearchableSettingsGroup(search) {
                row(stringResource(R.string.wear_os_section), "watch", "wear os", "galaxy watch", "pixel watch", "install") {
                    WearOsSettingsRow(onClick = onWearOs)
                }
            }
        }

        if (shows(SettingsCategory.YOUR_DATA)) {
            SettingsYourDataSection(
                prefs = prefs,
                search = search,
                exportStatus = exportStatus,
                importStatus = importStatus,
                resetStatsStatus = resetStatsStatus,
                onOpenReplay = onOpenReplay,
                onDriveBackup = onDriveBackup,
                onLaunchExport = { exportPicker.launch(Backup.suggestedName()) },
                onRequestImport = { confirmImport = true },
                onRequestResetStats = {
                    resetLocalHistoryChecked = false
                    confirmResetStats = true
                },
            )
        }

        if (shows(SettingsCategory.DIAGNOSTICS)) {
            SettingsDiagnosticsSection(search = search)
        }

        if (shows(SettingsCategory.MISCELLANEOUS)) {
            SettingsMiscSection(
                prefs = prefs,
                search = search,
                localOnly = localOnly,
                onOpenChoice = onOpenChoice,
            )
        }

        if (shows(SettingsCategory.LANGUAGE)) {
            SettingsLanguageSection(
                search = search,
                onAppLanguage = onAppLanguage,
            )
        }

        if (section == SettingsCategory.CREDITS) {
            CreditsSection()
        } else if (searching) {
            CreditsSearchGroup(search = search, onOpenSection = onOpenSection)
        }

        if (searching && !search.anyMatch) {
            MessageState(stringResource(R.string.settings_search_empty, searchQuery))
        }

        if (section == null && searchQuery.isBlank()) {
            SettingsColophon(
                version = version,
                onOpenCredits = { onOpenSection(SettingsCategory.CREDITS) },
            )
        }
    }

    if (isAudioFidelityPage) {
        PinnedAudioFidelityScaffold(
            title = stringResource(section.title),
            scrollState = scrollState,
            contentPadding = contentPadding,
            reduceAnimation = reduceAnimation,
            onOpenAudioPipeline = onOpenAudioPipeline,
            modifier = modifier,
        ) { pinned ->
            settingsBody(pinned)
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(contentPadding),
        ) {
            settingsBody(false)
        }
    }

    SettingsDialogsHost(
        prefs = prefs,
        dacAttached = dacAttached,
        showLocalFolderPicker = showLocalFolderPicker,
        onDismissLocalFolderPicker = { showLocalFolderPicker = false },
        confirmClearLocalLibrary = confirmClearLocalLibrary,
        onDismissClearLocalLibrary = { confirmClearLocalLibrary = false },
        confirmClearSongCache = confirmClearSongCache,
        onDismissClearSongCache = { confirmClearSongCache = false },
        confirmResetDacSettings = confirmResetDacSettings,
        onDismissResetDacSettings = { confirmResetDacSettings = false },
        confirmImport = confirmImport,
        onDismissImport = { confirmImport = false },
        onLaunchImportPicker = { importPicker.launch(arrayOf("application/json", "text/plain", "*/*")) },
        confirmResetStats = confirmResetStats,
        onDismissResetStats = { confirmResetStats = false },
        resetLocalHistoryChecked = resetLocalHistoryChecked,
        onResetLocalHistoryCheckedChange = { resetLocalHistoryChecked = it },
        onResetStatsDone = { resetStatsStatus = it },
        showPerformanceWarning = showPerformanceWarning,
        onDismissPerformanceWarning = { showPerformanceWarning = false },
        onLaunchBatterySettings = { batterySettingsLauncher.launch(it) },
        showPerformanceConfirmation = showPerformanceConfirmation,
        onDismissPerformanceConfirmation = { showPerformanceConfirmation = false },
        showListenBrainzTokenDialog = showListenBrainzTokenDialog,
        onDismissListenBrainzTokenDialog = { showListenBrainzTokenDialog = false },
    )
    }
}

private fun SettingsGroupScope.JioSaavnSearchRow(onConfirmJioSaavn: () -> Unit) {
    row(SourceKind.JIOSAAVN.label, "saavn", key = "jiosaavn", searchOnly = true) {
        JioSaavnToggleRow(onConfirmJioSaavn = onConfirmJioSaavn)
    }
}

@Composable
private fun JioSaavnToggleRow(onConfirmJioSaavn: () -> Unit) {
    val configs by SourceRegistry.configs.collectAsStateWithLifecycle()
    val jio = configs.firstOrNull { it.kind == SourceKind.JIOSAAVN } ?: return
    val toggle: (Boolean) -> Unit = { enabled ->
        if (enabled && !jio.enabled) {
            onConfirmJioSaavn()
        } else {
            SourceRegistry.setEnabled(jio.id, enabled)
        }
    }
    SettingsRow(
        icon = SfIcons.GraphicEq,
        title = SourceKind.JIOSAAVN.label,
        subtitle = stringResource(R.string.jiosaavn_mismatch_warning),
        trailing = {
            IosSwitch(
                checked = jio.enabled,
                onCheckedChange = toggle,
            )
        },
        onClick = { toggle(!jio.enabled) },
    )
}
