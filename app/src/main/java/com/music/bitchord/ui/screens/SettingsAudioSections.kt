package com.music.bitchord.ui.screens

import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.wear.WatchInstaller
import android.content.Context
import androidx.annotation.StringRes
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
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
import androidx.compose.ui.platform.LocalDensity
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
import com.music.bitchord.data.settings.BuiltInDacMode
import com.music.bitchord.data.settings.UsbBufferProfile
import com.music.bitchord.data.settings.UsbCompatibilityMode
import com.music.bitchord.data.settings.UsbDsdMode
import com.music.bitchord.data.settings.WiredHiResDriver
import com.music.bitchord.playback.AudioOutputStatus
import com.music.bitchord.playback.AudioRouting
import com.music.bitchord.playback.audio.AudioFidelity
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.audio.bitperfect.DacMemory
import com.music.bitchord.playback.audio.bitperfect.DirectUsbBlockReason
import com.music.bitchord.playback.audio.bitperfect.DsdTransportMode
import com.music.bitchord.playback.audio.bitperfect.usb.UsbDirectDevices
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacTelemetry
import com.music.bitchord.ui.components.BLUE_PATH_LABELS
import com.music.bitchord.ui.components.directUsbBlockReasonText
import com.music.bitchord.ui.components.rememberLiveAudioFidelity
import com.music.bitchord.data.settings.AutomixPerformanceMode
import com.music.bitchord.R
import com.music.bitchord.data.sources.DeviceCodecs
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


@Composable
internal fun SettingsDownloadsSection(
    prefs: SettingsPrefs,
    search: SettingsSearch,
    onOpenChoice: (SettingsChoiceKind) -> Unit,
) {
    with(prefs) {
        SearchableSettingsGroup(search, header = stringResource(R.string.downloads)) {
            val downloadQualityTitle = stringResource(R.string.download_quality)
            row(downloadQualityTitle, "offline", "lossless") {
                SettingsRow(
                    icon = SfIcons.Download,
                    title = downloadQualityTitle,
                    subtitle = stringResource(R.string.download_quality_subtitle, downloadQuality.perTrack),
                    value = downloadQuality.localizedLabel(),
                    onClick = { onOpenChoice(SettingsChoiceKind.DOWNLOAD_QUALITY) },
                )
            }
            // Reads as part of Download quality above it, not as a setting
            // of its own — same treatment as Play animated cover over
            // cellular gets under Animated cover art.
            val downloadWifiOnlyTitle = stringResource(R.string.download_wifi_only)
            row(downloadWifiOnlyTitle, "wi-fi", "cellular", divided = false) {
                SettingsSubRow(
                    icon = SfIcons.Wifi,
                    title = downloadWifiOnlyTitle,
                    checked = wifiOnlyDownloads,
                    onCheckedChange = AppSettings::setWifiOnlyDownloads,
                    badge = stringResource(R.string.blocking).takeIf { wifiOnlyDownloads && metered == true },
                )
            }
            val saveToTitle = stringResource(R.string.download_save_to)
            row(saveToTitle, "music folder", "storage", "sd card", "folder", "private") {
                SettingsRow(
                    icon = SfIcons.Folder,
                    title = saveToTitle,
                    subtitle = stringResource(R.string.download_save_to_subtitle),
                    value = downloadSaveModeValueLabel(downloadSaveMode, downloadFolderUri),
                    onClick = { onOpenChoice(SettingsChoiceKind.DOWNLOAD_SAVE_TO) },
                )
            }
            val songTemplateTitle = stringResource(R.string.download_template_title)
            row(songTemplateTitle, "template", "folder", "naming", "album", "artist") {
                SettingsRow(
                    icon = SfIcons.FileUpload,
                    title = songTemplateTitle,
                    subtitle = downloadTemplate,
                    onClick = { onOpenChoice(SettingsChoiceKind.DOWNLOAD_TEMPLATE) },
                )
            }
            val playlistTemplateTitle = stringResource(R.string.download_playlist_template_title)
            row(playlistTemplateTitle, "playlist", "template", "folder", "naming") {
                SettingsRow(
                    icon = SfIcons.PlaylistPlay,
                    title = playlistTemplateTitle,
                    subtitle = downloadPlaylistTemplate,
                    onClick = { onOpenChoice(SettingsChoiceKind.DOWNLOAD_PLAYLIST_TEMPLATE) },
                )
            }
            val syncPlaylistsTitle = stringResource(R.string.sync_downloaded_playlists)
            row(syncPlaylistsTitle, "playlist", "new songs", "background", "automatic") {
                SettingsSubRow(
                    icon = SfIcons.PlaylistPlay,
                    title = syncPlaylistsTitle,
                    checked = syncDownloadedPlaylists,
                    onCheckedChange = AppSettings::setSyncDownloadedPlaylists,
                    subtitle = stringResource(R.string.sync_downloaded_playlists_subtitle),
                )
            }
            val downloadLikedTitle = stringResource(R.string.download_liked_songs)
            row(downloadLikedTitle, "liked", "favorites", "offline", "automatic") {
                SettingsSubRow(
                    icon = SfIcons.Heart,
                    title = downloadLikedTitle,
                    checked = downloadLikedSongs,
                    onCheckedChange = AppSettings::setDownloadLikedSongs,
                    subtitle = stringResource(R.string.download_liked_songs_subtitle),
                )
            }
        }

    }
}

@Composable
internal fun PinnedAudioFidelityScaffold(
    title: String,
    scrollState: ScrollState,
    contentPadding: PaddingValues,
    reduceAnimation: Boolean,
    onOpenAudioPipeline: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.(pinned: Boolean) -> Unit,
) {
    val layoutDirection = LocalLayoutDirection.current
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // Pin on portrait phones and tablets (>= 460dp tall). On short landscape / DAP / Car
        // screens (< 460dp), let the whole page scroll cleanly so floating top/bottom bars
        // never squeeze the settings viewport.
        val pinFidelity = maxHeight >= 460.dp
        if (pinFidelity) {
            val startPad = contentPadding.calculateStartPadding(layoutDirection)
            val endPad = contentPadding.calculateEndPadding(layoutDirection)
            val isScrolled by remember(scrollState) { derivedStateOf { scrollState.value > 0 } }
            val dividerAlpha by animateFloatAsState(
                targetValue = if (isScrolled) 1f else 0f,
                animationSpec = tween(durationMillis = if (reduceAnimation) 0 else 160),
                label = "pinnedFidelityDividerAlpha",
            )
            Column(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(
                            top = contentPadding.calculateTopPadding() + 4.dp,
                            start = startPad,
                            end = endPad,
                        ),
                ) {
                    Text(
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(
                            start = GROUP_INSET + 4.dp,
                            end = GROUP_INSET,
                            bottom = 10.dp,
                        ),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = GROUP_INSET)
                            .clip(GroupShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        LiveAudioFidelitySettingsCard(
                            reduceAnimation = reduceAnimation,
                            onOpenPipeline = onOpenAudioPipeline,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.graphicsLayer { alpha = dividerAlpha },
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(
                            start = startPad,
                            end = endPad,
                            bottom = contentPadding.calculateBottomPadding(),
                        ),
                ) {
                    content(true)
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(contentPadding),
            ) {
                content(false)
            }
        }
    }
}

@Composable
private fun BitPerfectOutputRow(
    prefs: SettingsPrefs,
    blockReason: DirectUsbBlockReason?,
) {
    with(prefs) {
        val bitPerfectEnabled = bitPerfectMode != BitPerfectMode.OFF
        SettingsRow(
            icon = SfIcons.Usb,
            title = stringResource(R.string.bit_perfect_output),
            subtitle = when {
                !bitPerfectEnabled -> stringResource(R.string.bit_perfect_off_summary)
                blockReason != null -> directUsbBlockReasonText(blockReason)
                softwareVolume != null && bitPerfectStatus.driver == BitPerfectDriver.USB_DIRECT.label ->
                    stringResource(R.string.usb_volume_software_inexact)
                bitPerfectStatus.dacOutputVerified || bitPerfectStatus.exclusiveOutputVerified ||
                    bitPerfectStatus.androidMixerOutputVerified ->
                    bitPerfectSubtitle(bitPerfectMode, bitPerfectStatus)
                bitPerfectStatus.fallbackReason != null ->
                    bitPerfectSubtitle(bitPerfectMode, bitPerfectStatus)
                outputStatus.deviceName.isNotBlank() ->
                    "${stringResource(R.string.bit_perfect_standard_output)} · ${outputStatus.deviceName}"
                else -> bitPerfectSubtitle(bitPerfectMode, bitPerfectStatus)
            },
            trailing = {
                IosSwitch(
                    checked = bitPerfectEnabled,
                    onCheckedChange = AppSettings::setBitPerfectEnabled,
                )
            },
            onClick = { AppSettings.setBitPerfectEnabled(!bitPerfectEnabled) },
        )
    }
}

@Composable
internal fun SettingsPlaybackSection(
    prefs: SettingsPrefs,
    search: SettingsSearch,
    searching: Boolean,
    playingDolbyAtmos: Boolean,
    dacAttached: Boolean,
    pinFidelityHeader: Boolean,
    onOpenChoice: (SettingsChoiceKind) -> Unit,
    onEqualizer: () -> Unit,
    onOpenUsbDacAudio: () -> Unit,
    onOpenAudioPipeline: () -> Unit = {},
) {
    val context = LocalContext.current
    val rawBlockReason by BitPerfectOutput.directUsbBlockReason.collectAsStateWithLifecycle()
    with(prefs) {
        LaunchedEffect(bitPerfectMode, dolbyAtmos, wiredHiResDriver, builtInDacMode, softwareVolumeEnabled) {
            BitPerfectOutput.refreshDacAttached(context)
        }
        val blockReason = rawBlockReason.takeIf { bitPerfectMode != BitPerfectMode.OFF }
        val firstHeaderTop = if (pinFidelityHeader) 12.dp else 16.dp
        val playbackAlias = stringResource(R.string.playback)

        // Group 1: Audio Output
        SearchableSettingsGroup(
            search,
            header = stringResource(R.string.playback_group_audio_output),
            alwaysShowHeader = true,
            headerTopPadding = firstHeaderTop,
            searchAlias = playbackAlias,
        ) {
            if (!pinFidelityHeader) {
                val fidelityTitle = stringResource(R.string.live_audio_fidelity_title)
                row(fidelityTitle, "fidelity", "score", "pipeline", "bitperfect", "usb", "dac") {
                    LiveAudioFidelitySettingsCard(
                        reduceAnimation = reduceAnimation,
                        onOpenPipeline = onOpenAudioPipeline,
                    )
                }
            }
            val bitPerfectTitle = stringResource(R.string.bit_perfect_output)
            row(bitPerfectTitle, "usb", "dac", "exclusive", "hi-res", "bitperfect") {
                BitPerfectOutputRow(prefs = prefs, blockReason = blockReason)
            }
            val usbDacAudioTitle = stringResource(R.string.usb_dac_audio)
            row(usbDacAudioTitle, "usb", "dac", "driver", "dsd", "wired", "quad dac", "volume", "advanced") {
                val driverSummary = when {
                    bitPerfectMode == BitPerfectMode.USB_DIRECT -> stringResource(R.string.usb_dac_driver_direct)
                    bitPerfectMode == BitPerfectMode.USB_ANDROID -> stringResource(R.string.usb_dac_driver_android_14)
                    dacAttached -> outputStatus.deviceName.takeIf { it.isNotBlank() }
                    else -> null
                }
                SettingsRow(
                    icon = SfIcons.Usb,
                    title = usbDacAudioTitle,
                    subtitle = driverSummary?.let { "$it · ${stringResource(R.string.usb_dac_audio_subtitle)}" }
                        ?: stringResource(R.string.usb_dac_audio_subtitle),
                    onClick = onOpenUsbDacAudio,
                )
            }
        }

        // Group 2: Sound & Effects (all bypassed when Bit-Perfect is active)
        SearchableSettingsGroup(
            search,
            header = stringResource(R.string.playback_group_sound_effects),
            footer = stringResource(R.string.bit_perfect_bypassed_footer).takeIf { bitPerfectReady && !dolbyAtmos },
            alwaysShowHeader = true,
            searchAlias = playbackAlias,
        ) {
            // The system panel is not listed here as well. A device with a
            // Dolby or Dirac panel has something BitChord cannot reproduce and
            // keeps its row — but one level in, at the foot of the equaliser
            // screen, rather than as a second equaliser entry alongside ours.
            val equalizerTitle = stringResource(R.string.equalizer)
            row(equalizerTitle, "eq", "bass", "treble") {
                BypassedByBitPerfect(bitPerfectReady) {
                    SettingsRow(
                        icon = SfIcons.Tune,
                        title = equalizerTitle,
                        subtitle = stringResource(R.string.equalizer_subtitle),
                        onClick = onEqualizer,
                    )
                }
            }
            val spatialAudioTitle = stringResource(R.string.spatial_audio)
            row(spatialAudioTitle, "surround", "3d") {
                BypassedByBitPerfect(bitPerfectReady) {
                    SettingsRow(
                        icon = SfIcons.SurroundSound,
                        title = spatialAudioTitle,
                        subtitle = if (playingDolbyAtmos) {
                            stringResource(R.string.spatial_audio_atmos_subtitle)
                        } else {
                            stringResource(R.string.spatial_audio_subtitle)
                        },
                        trailing = {
                            IosSwitch(
                                checked = spatialAudio,
                                onCheckedChange = AppSettings::setSpatialAudio,
                            )
                        },
                        onClick = { AppSettings.setSpatialAudio(!spatialAudio) },
                    )
                }
            }
            val loudnessTitle = stringResource(R.string.loudness_normalization)
            row(loudnessTitle, "loudness", "volume", "normalize", "replaygain", "lufs") {
                BypassedByBitPerfect(bitPerfectReady) {
                    SettingsRow(
                        icon = SfIcons.VolumeUp,
                        title = loudnessTitle,
                        subtitle = stringResource(R.string.loudness_normalization_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = loudnessNormalization,
                                onCheckedChange = AppSettings::setLoudnessNormalization,
                            )
                        },
                        onClick = { AppSettings.setLoudnessNormalization(!loudnessNormalization) },
                    )
                }
            }
            if (loudnessNormalization) {
                val loudnessSpeakerTitle = stringResource(R.string.loudness_off_on_speaker)
                row(loudnessSpeakerTitle, "loudness", "speaker", "normalize", divided = false) {
                    BypassedByBitPerfect(bitPerfectReady) {
                        SettingsSubRow(
                            icon = SfIcons.VolumeOff,
                            title = loudnessSpeakerTitle,
                            subtitle = stringResource(R.string.loudness_off_on_speaker_subtitle),
                            checked = loudnessOffOnSpeaker,
                            onCheckedChange = AppSettings::setLoudnessOffOnSpeaker,
                            titleMaxLines = 2,
                        )
                    }
                }
            }
            val replayGainTitle = stringResource(R.string.replaygain_title)
            row(replayGainTitle, "replaygain", "gain", "preamp", "clipping", "local", "album", "track", "volume") {
                ReplayGainSettingsControls(bitPerfectReady = bitPerfectReady)
            }
        }

        // Group 3: Transitions & Mixing
        SearchableSettingsGroup(
            search,
            header = stringResource(R.string.playback_group_transitions),
            alwaysShowHeader = true,
            searchAlias = playbackAlias,
        ) {
            val automixTitle = stringResource(R.string.automix)
            val artTransitionTitle = stringResource(R.string.automix_art_transition)
            val miniArtTransitionTitle = stringResource(R.string.automix_mini_art_transition)
            row(
                automixTitle, "crossfade", "smart fade", "mix",
                artTransitionTitle.takeIf { smartFade }, miniArtTransitionTitle.takeIf { smartFade },
                key = "automix",
            ) {
                BypassedByBitPerfect(bitPerfectReady) {
                    SettingsRow(
                        icon = SfIcons.AutoAwesome,
                        title = automixTitle,
                        subtitle = stringResource(
                            if (smartFade) R.string.automix_enabled_subtitle else R.string.automix_disabled_subtitle,
                        ),
                        trailing = {
                            IosSwitch(
                                checked = smartFade,
                                onCheckedChange = AppSettings::setSmartFadeEnabled,
                            )
                        },
                        onClick = { AppSettings.setSmartFadeEnabled(!smartFade) },
                    )
                    if (smartFade) {
                        val artwork by AppSettings.autoMixArtwork.collectAsStateWithLifecycle()
                        SettingsSubRow(
                            icon = SfIcons.Animation,
                            title = artTransitionTitle,
                            subtitle = stringResource(R.string.automix_art_transition_subtitle),
                            checked = artwork.artTransition,
                            onCheckedChange = AppSettings::setAutoMixArtTransition,
                            enabled = !bitPerfectReady,
                            subtitleEndPadding = 12.dp,
                        )
                        SettingsSubRow(
                            icon = SfIcons.Animation,
                            title = miniArtTransitionTitle,
                            subtitle = stringResource(R.string.automix_mini_art_transition_subtitle),
                            checked = artwork.miniPlayerTransition,
                            onCheckedChange = AppSettings::setAutoMixMiniPlayerTransition,
                            enabled = !bitPerfectReady,
                            titleMaxLines = 2,
                            subtitleEndPadding = 12.dp,
                        )
                    }
                }
            }
            if (smartFade || searching) {
                val automixPerformanceTitle = stringResource(R.string.automix_performance)
                row(automixPerformanceTitle, "automix", "cpu", "battery", divided = !smartFade) {
                    BypassedByBitPerfect(bitPerfectReady) {
                        SettingsRow(
                            icon = SfIcons.Tune,
                            title = automixPerformanceTitle,
                            subtitle = stringResource(R.string.automix_performance_subtitle),
                            value = automixPerformance.localizedLabel(),
                            onClick = { onOpenChoice(SettingsChoiceKind.AUTOMIX_PERFORMANCE) },
                        )
                    }
                }
            }
            if (!smartFade) {
                val crossfadeTitle = stringResource(R.string.crossfade)
                row(crossfadeTitle, "fade", "gapless") {
                    BypassedByBitPerfect(bitPerfectReady) {
                        SliderRow(
                            icon = SfIcons.Waves,
                            title = crossfadeTitle,
                            subtitle = stringResource(R.string.crossfade_subtitle),
                            value = if (crossfade == 0) stringResource(R.string.off) else "${crossfade}s",
                            sliderValue = crossfade.toFloat(),
                            onSliderValue = { AppSettings.setCrossfadeSeconds(it.roundToInt()) },
                            valueRange = 0f..12f,
                            steps = 11,
                        )
                    }
                }
            }
            val playbackFadeTitle = stringResource(R.string.playback_fade)
            row(playbackFadeTitle, "fade", "play", "pause", "skip", "next", "previous") {
                BypassedByBitPerfect(bitPerfectReady) {
                    SliderRow(
                        icon = SfIcons.Waves,
                        title = playbackFadeTitle,
                        subtitle = stringResource(R.string.playback_fade_subtitle),
                        value = if (playbackFadeMs == 0) stringResource(R.string.off) else "${playbackFadeMs} ms",
                        sliderValue = (playbackFadeMs / 100).toFloat(),
                        onSliderValue = { AppSettings.setPlaybackFadeMs(it.roundToInt() * 100) },
                        valueRange = 0f..10f,
                        steps = 9,
                    )
                }
            }
            val skipSilenceTitle = stringResource(R.string.skip_silence)
            row(skipSilenceTitle, "silence") {
                BypassedByBitPerfect(bitPerfectReady) {
                    SettingsRow(
                        icon = SfIcons.VolumeOff,
                        title = skipSilenceTitle,
                        subtitle = if (outputStatus.actualEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                            stringResource(R.string.skip_silence_float_subtitle)
                        } else {
                            stringResource(R.string.skip_silence_subtitle)
                        },
                        trailing = {
                            IosSwitch(
                                checked = skipSilence,
                                onCheckedChange = AppSettings::setSkipSilence,
                            )
                        },
                        onClick = { AppSettings.setSkipSilence(!skipSilence) },
                    )
                }
            }
        }

        // Group 4: Queue & Behavior
        SearchableSettingsGroup(
            search,
            header = stringResource(R.string.playback_group_queue_behavior),
            alwaysShowHeader = true,
            searchAlias = playbackAlias,
        ) {
            val playResetsShuffleTitle = stringResource(R.string.play_resets_shuffle)
            row(playResetsShuffleTitle, "shuffle", "play", "album", "playlist", "order", "reset") {
                SettingsRow(
                    icon = SfIcons.Tune,
                    title = playResetsShuffleTitle,
                    subtitle = stringResource(R.string.play_resets_shuffle_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = playResetsShuffle,
                            onCheckedChange = AppSettings::setPlayResetsShuffle,
                        )
                    },
                    onClick = { AppSettings.setPlayResetsShuffle(!playResetsShuffle) },
                    titleMaxLines = 2,
                )
            }
            val continueNextAlbumTitle = stringResource(R.string.continue_next_album)
            row(continueNextAlbumTitle, "album", "next", "continue", "autoplay", "queue", "advance") {
                SettingsRow(
                    icon = SfIcons.Album,
                    title = continueNextAlbumTitle,
                    subtitle = stringResource(R.string.continue_next_album_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = continueNextAlbum,
                            onCheckedChange = AppSettings::setContinueNextAlbum,
                        )
                    },
                    onClick = { AppSettings.setContinueNextAlbum(!continueNextAlbum) },
                    titleMaxLines = 2,
                )
            }
            val sleepTimerFadeOutTitle = stringResource(R.string.sleep_timer_fade_out)
            row(sleepTimerFadeOutTitle, "sleep", "timer", "fade") {
                SettingsRow(
                    icon = SfIcons.SleepTimer,
                    title = sleepTimerFadeOutTitle,
                    subtitle = stringResource(R.string.sleep_timer_fade_out_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = sleepTimerFadeOut,
                            onCheckedChange = AppSettings::setSleepTimerFadeOut,
                        )
                    },
                    onClick = { AppSettings.setSleepTimerFadeOut(!sleepTimerFadeOut) },
                )
            }
        }
    }
}

@Composable
internal fun SettingsUsbDacAudioSection(
    prefs: SettingsPrefs,
    search: SettingsSearch,
    dacAttached: Boolean,
    leadInChoice: Int?,
    reconnectOnRateChange: Boolean?,
    pinFidelityHeader: Boolean,
    onRequestResetDacSettings: () -> Unit,
    onOpenAudioPipeline: () -> Unit = {},
) {
    val context = LocalContext.current
    val rawBlockReason by BitPerfectOutput.directUsbBlockReason.collectAsStateWithLifecycle()
    with(prefs) {
        LaunchedEffect(bitPerfectMode, dolbyAtmos, wiredHiResDriver, builtInDacMode, softwareVolumeEnabled) {
            BitPerfectOutput.refreshDacAttached(context)
        }
        val blockReason = rawBlockReason.takeIf { bitPerfectMode != BitPerfectMode.OFF }
        val bitPerfectEnabled = bitPerfectMode != BitPerfectMode.OFF
        val hasVerifiedUsbHardwareVolume = dacVolume != null || usbHasHardwareVolume
        val firstHeaderTop = if (pinFidelityHeader) 12.dp else 16.dp
        val usbSearchAlias = "${stringResource(R.string.playback)} ${stringResource(R.string.usb_dac_audio)}"

        // Group 1: Output & Volume (everyday DAC & ear-safety controls right at top)
        SearchableSettingsGroup(
            search,
            header = stringResource(R.string.usb_group_output_volume),
            alwaysShowHeader = true,
            headerTopPadding = firstHeaderTop,
            searchAlias = usbSearchAlias,
        ) {
            if (!pinFidelityHeader && search.inPage) {
                val fidelityTitle = stringResource(R.string.live_audio_fidelity_title)
                row(fidelityTitle, "fidelity", "score", "pipeline", "bitperfect", "usb", "dac") {
                    LiveAudioFidelitySettingsCard(
                        reduceAnimation = reduceAnimation,
                        onOpenPipeline = onOpenAudioPipeline,
                    )
                }
            }
            if (search.inPage) {
                val bitPerfectTitle = stringResource(R.string.bit_perfect_output)
                row(bitPerfectTitle, "usb", "dac", "exclusive", "hi-res", "bitperfect") {
                    BitPerfectOutputRow(prefs = prefs, blockReason = blockReason)
                }
            }
            if (bitPerfectMode == BitPerfectMode.USB_DIRECT && blockReason == DirectUsbBlockReason.PERMISSION_NEEDED) {
                val grantTitle = stringResource(R.string.grant_usb_access)
                row(grantTitle, "usb", "permission", "dac", divided = false) {
                    SettingsRow(
                        icon = SfIcons.Usb,
                        title = grantTitle,
                        subtitle = stringResource(R.string.grant_usb_access_subtitle),
                        onClick = { UsbDirectDevices.requestPermission(context, force = true) },
                    )
                }
            }
            if (bitPerfectMode == BitPerfectMode.USB_DIRECT && blockReason == DirectUsbBlockReason.VOLUME_APPROVAL_NEEDED) {
                val fixedTitle = stringResource(R.string.allow_fixed_volume_dac)
                row(fixedTitle, "usb", "volume", "fixed", "dac", divided = false) {
                    SettingsRow(
                        icon = SfIcons.VolumeUp,
                        title = fixedTitle,
                        subtitle = stringResource(R.string.allow_fixed_volume_dac_subtitle),
                        onClick = { BitPerfectOutput.requestCurrentFixedVolumeApproval(context) },
                    )
                }
            }
            if ((fixedVolumeDevice != null || outputStatus.isUsb) && !hasVerifiedUsbHardwareVolume) {
                val level = softwareVolume
                val title = stringResource(R.string.dac_volume)
                row(title, "volume", "usb", "dac") {
                    if (level != null) {
                        SliderRow(
                            icon = SfIcons.VolumeUp,
                            title = title,
                            subtitle = stringResource(
                                if (bitPerfectStatus.driver == BitPerfectDriver.USB_DIRECT.label) {
                                    R.string.usb_volume_software_active
                                } else {
                                    R.string.dac_volume_software
                                },
                            ),
                            value = "${(level * 100).toInt()}%",
                            sliderValue = level,
                            onSliderValue = { com.music.bitchord.playback.audio.bitperfect.DacVolume.set(it) },
                            valueRange = 0f..1f,
                            steps = 0,
                        )
                    } else {
                        SettingsRow(
                            icon = SfIcons.VolumeUp,
                            title = title,
                            subtitle = stringResource(
                                when {
                                    bitPerfectStatus.driver == BitPerfectDriver.USB_DIRECT.label &&
                                        bitPerfectStatus.active -> R.string.usb_volume_fixed
                                    bitPerfectStatus.active -> R.string.usb_volume_android
                                    bitPerfectMode == BitPerfectMode.USB_DIRECT -> R.string.usb_volume_waiting
                                    else -> R.string.usb_volume_android
                                },
                            ),
                        )
                    }
                }
            }
            if (bitPerfectMode == BitPerfectMode.USB_DIRECT && fixedVolumeDevice != null && !hasVerifiedUsbHardwareVolume) {
                val title = stringResource(R.string.usb_software_volume)
                row(title, "volume", "usb", "dac", "software", divided = false) {
                    SettingsSubRow(
                        icon = SfIcons.VolumeUp,
                        title = title,
                        subtitle = stringResource(R.string.usb_software_volume_subtitle),
                        checked = softwareVolumeEnabled,
                        onCheckedChange = AppSettings::setUsbSoftwareVolume,
                    )
                }
            }
        }

        // Group 2: Driver & Precision
        SearchableSettingsGroup(
            search,
            header = stringResource(R.string.usb_group_driver_precision),
            footer = stringResource(R.string.bit_perfect_bypassed_footer).takeIf { bitPerfectReady && !dolbyAtmos },
            alwaysShowHeader = true,
            searchAlias = usbSearchAlias,
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val usbDriverTitle = stringResource(R.string.usb_dac_driver)
                row(usbDriverTitle, "usb", "driver", "android 14", "direct", "dac") {
                    SettingsRow(
                        icon = SfIcons.Usb,
                        title = usbDriverTitle,
                        subtitle = stringResource(
                            if (dacAttached) R.string.usb_dac_driver_subtitle else R.string.usb_dac_driver_default_subtitle,
                        ),
                    )
                    val usbDrivers = listOf(BitPerfectMode.USB_ANDROID, BitPerfectMode.USB_DIRECT)
                    val usbDriverLabels = listOf(
                        stringResource(R.string.usb_dac_driver_android_14),
                        stringResource(R.string.usb_dac_driver_direct),
                    )
                    SegmentedControl(
                        options = usbDriverLabels,
                        selectedIndex = usbDrivers.indexOf(usbBitPerfectDriver).coerceAtLeast(0),
                        onSelect = { BitPerfectOutput.chooseUsbDriver(context, usbDrivers[it]) },
                        modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
            }
            val wiredHiResTitle = stringResource(R.string.wired_hires_output)
            row(wiredHiResTitle, "wired", "headphone", "jack", "dap", "hi-res", "direct pcm", "quad dac", "fiio") {
                SettingsRow(
                    icon = SfIcons.VolumeUp,
                    title = wiredHiResTitle,
                    subtitle = stringResource(R.string.wired_hires_output_subtitle),
                )
                val supportsDirectPcmOption = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                val wiredModes = if (supportsDirectPcmOption) {
                    listOf(
                        WiredHiResDriver.AUTO,
                        WiredHiResDriver.DIRECT_PCM,
                        WiredHiResDriver.STANDARD_AUDIO_TRACK,
                    )
                } else {
                    listOf(
                        WiredHiResDriver.AUTO,
                        WiredHiResDriver.STANDARD_AUDIO_TRACK,
                    )
                }
                val wiredLabels = if (supportsDirectPcmOption) {
                    listOf(
                        stringResource(R.string.wired_hires_auto),
                        stringResource(R.string.wired_hires_direct_pcm),
                        stringResource(R.string.wired_hires_standard),
                    )
                } else {
                    listOf(
                        stringResource(R.string.wired_hires_auto),
                        stringResource(R.string.wired_hires_standard),
                    )
                }
                SegmentedControl(
                    options = wiredLabels,
                    selectedIndex = wiredModes.indexOf(wiredHiResDriver).coerceAtLeast(0),
                    onSelect = { AppSettings.setWiredHiResDriver(wiredModes[it]) },
                    modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                )
            }
            val builtInDacTitle = stringResource(R.string.built_in_dac_mode_title)
            row(
                builtInDacTitle,
                "jack", "headphone", "built-in", "dac", "dap", "speaker", "detection", "override", "fiio", "hiby",
            ) {
                var outputDevicesRevision by remember { mutableStateOf(0) }
                DisposableEffect(context) {
                    val audio = context.getSystemService(AudioManager::class.java)
                    val cb = object : AudioDeviceCallback() {
                        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                            outputDevicesRevision++
                        }

                        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                            outputDevicesRevision++
                        }
                    }
                    audio?.registerAudioDeviceCallback(cb, Handler(Looper.getMainLooper()))
                    onDispose { audio?.unregisterAudioDeviceCallback(cb) }
                }
                val autoDetection = remember(
                    builtInDacMode,
                    outputDevicesRevision,
                    outputStatus.routeKind,
                    outputStatus.activeDeviceId,
                    dacAttached,
                ) {
                    AudioRouting.detectBuiltInAutoState(context)
                }
                val builtInDacSubtitle = when (builtInDacMode) {
                    BuiltInDacMode.AUTO -> when (autoDetection) {
                        AudioRouting.BuiltInAutoDetection.WIRED_JACK ->
                            stringResource(R.string.built_in_dac_mode_subtitle_auto_wired)
                        AudioRouting.BuiltInAutoDetection.BUILT_IN_JACK ->
                            stringResource(R.string.built_in_dac_mode_subtitle_auto_builtin)
                        AudioRouting.BuiltInAutoDetection.SPEAKER ->
                            stringResource(R.string.built_in_dac_mode_subtitle_auto_speaker)
                    }
                    BuiltInDacMode.BUILT_IN_DAC -> stringResource(R.string.built_in_dac_mode_subtitle_jack)
                    BuiltInDacMode.PHONE_SPEAKER -> stringResource(R.string.built_in_dac_mode_subtitle_speaker)
                }
                SettingsRow(
                    icon = SfIcons.Tune,
                    title = builtInDacTitle,
                    subtitle = builtInDacSubtitle,
                )
                val modes = listOf(
                    BuiltInDacMode.AUTO,
                    BuiltInDacMode.BUILT_IN_DAC,
                    BuiltInDacMode.PHONE_SPEAKER,
                )
                SegmentedControl(
                    options = listOf(
                        stringResource(R.string.built_in_dac_mode_auto),
                        stringResource(R.string.built_in_dac_mode_jack),
                        stringResource(R.string.built_in_dac_mode_speaker),
                    ),
                    selectedIndex = modes.indexOf(builtInDacMode).coerceAtLeast(0),
                    onSelect = { index ->
                        val next = modes[index]
                        if (next != builtInDacMode) {
                            AppSettings.setBuiltInDacMode(next)
                            BitPerfectOutput.onBuiltInDacModeChanged(context)
                        }
                    },
                    modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                )
            }
            val outputPrecisionTitle = stringResource(R.string.output_precision)
            row(outputPrecisionTitle, "precision", "pcm", "bit depth", "float", "audiotrack") {
                BypassedByBitPerfect(bitPerfectReady) {
                    SettingsRow(
                        icon = SfIcons.GraphicEq,
                        title = outputPrecisionTitle,
                        subtitle = when {
                            bitPerfectStatus.dacOutputVerified || bitPerfectStatus.exclusiveOutputVerified ||
                                bitPerfectStatus.androidMixerOutputVerified -> {
                                val activeDsd = bitPerfectStatus.verification?.dsdMode
                                    ?.takeIf { bitPerfectStatus.active && it != DsdTransportMode.NONE }
                                when {
                                    activeDsd != null -> {
                                        val dsdShort = UsbdacTelemetry.dsdRateShortLabel(
                                            bitPerfectStatus.verification?.dsdBitRate ?: bitPerfectStatus.sourceRateHz,
                                        )
                                        val label = if (activeDsd == DsdTransportMode.NATIVE_DSD) "Native $dsdShort" else "DoP $dsdShort"
                                        "$label · ${bitPerfectStatus.driver}"
                                    }
                                    bitPerfectStatus.wireIsFloat ->
                                        "Float32 (${bitPerfectStatus.validOutputBits}-bit) · " +
                                            "${bitPerfectStatus.sampleRateHz / 1000.0} kHz · ${bitPerfectStatus.driver}"
                                    else ->
                                        "${bitPerfectStatus.outputBits}-bit PCM · " +
                                            "${bitPerfectStatus.sampleRateHz / 1000.0} kHz · ${bitPerfectStatus.driver}"
                                }
                            }
                            !bitPerfectStatus.active && outputStatus.actualEncoding != null ->
                                listOfNotNull(
                                    AudioOutputStatus.encodingLabel(outputStatus),
                                    outputStatus.actualSampleRateHz?.let { "${it / 1000.0} kHz" },
                                    outputStatus.deviceName,
                                ).joinToString(" · ")
                            else -> stringResource(R.string.output_precision_subtitle)
                        },
                    )
                    SegmentedControl(
                        options = OutputPcmMode.entries.map(OutputPcmMode::label),
                        selectedIndex = OutputPcmMode.entries.indexOf(outputPcmMode),
                        onSelect = { AppSettings.setOutputPcmMode(OutputPcmMode.entries[it]) },
                        modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
            }
            if (bitPerfectEnabled && bitPerfectMode.isSupported) {
                val convertTitle = stringResource(R.string.convert_for_limited_dac)
                row(convertTitle, "convert", "resample", "sample rate", "dac", "limit") {
                    SettingsSubRow(
                        icon = SfIcons.Tune,
                        title = convertTitle,
                        subtitle = stringResource(R.string.convert_for_limited_dac_subtitle),
                        checked = convertForLimitedDac,
                        onCheckedChange = AppSettings::setConvertForLimitedDac,
                    )
                }
            }
            val leadIn = leadInChoice
            if (bitPerfectEnabled && leadIn != null) {
                val leadInTitle = stringResource(R.string.lead_in_silence)
                row(leadInTitle, "lead-in", "silence", "delay", "start", "pop", "usb", "dac") {
                    SettingsRow(
                        icon = SfIcons.Usb,
                        title = leadInTitle,
                        subtitle = stringResource(R.string.lead_in_silence_subtitle),
                    )
                    val offLabel = stringResource(R.string.off)
                    SegmentedControl(
                        options = DacMemory.LEAD_IN_CHOICES_MS.map { millis ->
                            when {
                                millis == 0 -> offLabel
                                millis % 1_000 == 0 -> "${millis / 1_000} s"
                                else -> "%.1f s".format(millis / 1_000f)
                            }
                        },
                        selectedIndex = DacMemory.LEAD_IN_CHOICES_MS.indexOf(leadIn).coerceAtLeast(0),
                        onSelect = {
                            BitPerfectOutput.chooseLeadIn(context, DacMemory.LEAD_IN_CHOICES_MS[it])
                        },
                        modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
            }
        }

        // Group 3: Direct USB Tuning (only when Direct USB is active)
        if (bitPerfectEnabled && bitPerfectMode == BitPerfectMode.USB_DIRECT) {
            val usbDsdMode by BitPerfectOutput.usbDsdModeChoice.collectAsStateWithLifecycle()
            val usbCompatibility by BitPerfectOutput.usbCompatibilityChoice.collectAsStateWithLifecycle()
            val usbBufferProfile by BitPerfectOutput.usbBufferProfileChoice.collectAsStateWithLifecycle()
            val usbStrictClock by BitPerfectOutput.usbStrictClockChoice.collectAsStateWithLifecycle()

            SearchableSettingsGroup(
                search,
                header = stringResource(R.string.usb_group_direct_tuning),
                alwaysShowHeader = true,
                searchAlias = usbSearchAlias,
            ) {
                val dsdTitle = stringResource(R.string.usb_dsd_mode)
                row(dsdTitle, "dsd", "dop", "native", "usb", "dac") {
                    SettingsRow(
                        icon = SfIcons.Usb,
                        title = dsdTitle,
                        subtitle = stringResource(R.string.usb_dsd_mode_subtitle),
                    )
                    val dsdModes = listOf(
                        UsbDsdMode.AUTO,
                        UsbDsdMode.NATIVE,
                        UsbDsdMode.DOP,
                        UsbDsdMode.PCM,
                    )
                    SegmentedControl(
                        options = listOf(
                            stringResource(R.string.usb_dsd_auto),
                            stringResource(R.string.usb_dsd_native),
                            stringResource(R.string.usb_dsd_dop),
                            stringResource(R.string.usb_dsd_pcm),
                        ),
                        selectedIndex = dsdModes.indexOf(usbDsdMode).coerceAtLeast(0),
                        onSelect = { BitPerfectOutput.chooseUsbDsdMode(context, dsdModes[it]) },
                        modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
                val compatTitle = stringResource(R.string.usb_compatibility_mode)
                row(compatTitle, "usb", "compatibility", "quirk", "alsa", "dac") {
                    SettingsRow(
                        icon = SfIcons.Usb,
                        title = compatTitle,
                        subtitle = stringResource(R.string.usb_compatibility_mode_subtitle),
                    )
                    val compatModes = listOf(
                        UsbCompatibilityMode.STANDARD,
                        UsbCompatibilityMode.EXTENDED,
                    )
                    SegmentedControl(
                        options = listOf(
                            stringResource(R.string.usb_compatibility_standard),
                            stringResource(R.string.usb_compatibility_extended),
                        ),
                        selectedIndex = compatModes.indexOf(usbCompatibility).coerceAtLeast(0),
                        onSelect = { BitPerfectOutput.chooseUsbCompatibilityMode(context, compatModes[it]) },
                        modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
                val bufferTitle = stringResource(R.string.usb_buffer_profile)
                row(bufferTitle, "usb", "buffer", "latency", "cpu", "stutter", "dac") {
                    SettingsRow(
                        icon = SfIcons.Usb,
                        title = bufferTitle,
                        subtitle = stringResource(R.string.usb_buffer_profile_subtitle),
                    )
                    val bufferProfiles = listOf(
                        UsbBufferProfile.BALANCED,
                        UsbBufferProfile.LOW_LATENCY,
                        UsbBufferProfile.LOW_CPU,
                    )
                    SegmentedControl(
                        options = listOf(
                            stringResource(R.string.usb_buffer_balanced),
                            stringResource(R.string.usb_buffer_low_latency),
                            stringResource(R.string.usb_buffer_low_cpu),
                        ),
                        selectedIndex = bufferProfiles.indexOf(usbBufferProfile).coerceAtLeast(0),
                        onSelect = { BitPerfectOutput.chooseUsbBufferProfile(context, bufferProfiles[it]) },
                        modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
                val strictClockTitle = stringResource(R.string.usb_strict_clock_verification)
                row(strictClockTitle, "usb", "clock", "feedback", "strict", "verification", "dac") {
                    SettingsSubRow(
                        icon = SfIcons.Usb,
                        title = strictClockTitle,
                        subtitle = stringResource(R.string.usb_strict_clock_verification_subtitle),
                        checked = usbStrictClock,
                        onCheckedChange = {
                            BitPerfectOutput.chooseUsbStrictClockVerification(context, it)
                        },
                    )
                }
                val reconnect = reconnectOnRateChange
                if (reconnect != null) {
                    val rateSwitchTitle = stringResource(R.string.sample_rate_switching)
                    row(rateSwitchTitle, "rate", "switch", "reconnect", "pop", "usb", "dac") {
                        SettingsRow(
                            icon = SfIcons.Usb,
                            title = rateSwitchTitle,
                            subtitle = stringResource(R.string.sample_rate_switching_subtitle),
                        )
                        SegmentedControl(
                            options = listOf(
                                stringResource(R.string.sample_rate_keep_dac),
                                stringResource(R.string.sample_rate_reconnect),
                            ),
                            selectedIndex = if (reconnect) 1 else 0,
                            onSelect = { BitPerfectOutput.chooseRateSwitching(context, it == 1) },
                            modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                        )
                    }
                }
            }
        }

        // Bottom Reset Card (safely separated at the foot when any DAC is attached)
        if (dacAttached) {
            SearchableSettingsGroup(search, searchAlias = usbSearchAlias) {
                val resetDacTitle = stringResource(R.string.reset_dac_settings)
                row(resetDacTitle, "usb", "dac", "volume", "reset") {
                    SettingsRow(
                        icon = SfIcons.Usb,
                        title = resetDacTitle,
                        subtitle = stringResource(R.string.reset_dac_settings_subtitle),
                        onClick = onRequestResetDacSettings,
                        titleMaxLines = 2,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SettingsContentPreferencesSection(
    prefs: SettingsPrefs,
    search: SettingsSearch,
) {
    with(prefs) {
        SearchableSettingsGroup(search, header = stringResource(R.string.content_preferences)) {
            val preferMusicOnlyTitle = stringResource(R.string.prefer_music_only)
            row(preferMusicOnlyTitle, "video", "audio", "music video", "convert", "song") {
                SettingsRow(
                    icon = SfIcons.Video,
                    title = preferMusicOnlyTitle,
                    subtitle = stringResource(R.string.prefer_music_only_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = preferMusicOnly,
                            onCheckedChange = AppSettings::setPreferMusicOnly,
                        )
                    },
                    onClick = { AppSettings.setPreferMusicOnly(!preferMusicOnly) },
                )
            }
            val hideHomeVideosTitle = stringResource(R.string.hide_home_videos)
            row(hideHomeVideosTitle, "video", "music video", "feed", "home") {
                SettingsRow(
                    icon = SfIcons.VisibilityOff,
                    title = hideHomeVideosTitle,
                    subtitle = stringResource(R.string.hide_home_videos_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = hideHomeVideos,
                            onCheckedChange = AppSettings::setHideHomeVideos,
                        )
                    },
                    onClick = { AppSettings.setHideHomeVideos(!hideHomeVideos) },
                )
            }
            val squareVideoThumbnailsTitle = stringResource(R.string.square_video_thumbnails)
            row(squareVideoThumbnailsTitle, "video", "thumbnail", "cover", "artwork", "player") {
                SettingsRow(
                    icon = SfIcons.Apps,
                    title = squareVideoThumbnailsTitle,
                    subtitle = stringResource(R.string.square_video_thumbnails_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = squareVideoThumbnails,
                            onCheckedChange = AppSettings::setSquareVideoThumbnails,
                        )
                    },
                    onClick = { AppSettings.setSquareVideoThumbnails(!squareVideoThumbnails) },
                )
            }
        }

    }
}

@Composable
private fun ReplayGainSettingsControls(bitPerfectReady: Boolean) {
    val mode by AppSettings.replayGainMode.collectAsStateWithLifecycle()
    val preampDb by AppSettings.replayGainPreampDb.collectAsStateWithLifecycle()
    val preventClipping by AppSettings.replayGainPreventClipping.collectAsStateWithLifecycle()
    val outputStatus by AudioOutputStatus.current.collectAsStateWithLifecycle()
    val activeRgGainLabel = outputStatus.loudnessGainDb
        ?.takeIf {
            !bitPerfectReady &&
                mode != com.music.bitchord.data.settings.ReplayGainMode.OFF &&
                outputStatus.loudnessKind.isReplayGain
        }
        ?.let { gain ->
            stringResource(R.string.loudness_gain_db, "%+.1f".format(Locale.ROOT, gain))
        }
    val modes = listOf(
        com.music.bitchord.data.settings.ReplayGainMode.OFF,
        com.music.bitchord.data.settings.ReplayGainMode.TRACK,
        com.music.bitchord.data.settings.ReplayGainMode.ALBUM,
        com.music.bitchord.data.settings.ReplayGainMode.SMART,
    )
    val labels = listOf(
        stringResource(R.string.replaygain_mode_off),
        stringResource(R.string.replaygain_mode_track),
        stringResource(R.string.replaygain_mode_album),
        stringResource(R.string.replaygain_mode_smart),
    )
    BypassedByBitPerfect(bitPerfectReady) {
        Column(Modifier.fillMaxWidth()) {
            SettingsRow(
                icon = SfIcons.GraphicEq,
                title = stringResource(R.string.replaygain_title),
                subtitle = stringResource(R.string.replaygain_subtitle),
                trailing = activeRgGainLabel?.let { label ->
                    {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                },
            )
            SegmentedControl(
                options = labels,
                selectedIndex = modes.indexOf(mode).coerceAtLeast(0),
                onSelect = { AppSettings.setReplayGainMode(modes[it]) },
                modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
            )
            if (mode != com.music.bitchord.data.settings.ReplayGainMode.OFF) {
                val formattedPreamp = if (preampDb >= 0f) {
                    String.format(java.util.Locale.US, "+%.1f dB", preampDb)
                } else {
                    String.format(java.util.Locale.US, "%.1f dB", preampDb)
                }
                SliderRow(
                    icon = SfIcons.Tune,
                    title = stringResource(R.string.replaygain_preamp),
                    subtitle = stringResource(R.string.replaygain_preamp_subtitle),
                    value = formattedPreamp,
                    sliderValue = preampDb,
                    onSliderValue = AppSettings::setReplayGainPreampDb,
                    valueRange = -6f..6f,
                    steps = 23,
                )
                SettingsSubRow(
                    icon = SfIcons.VolumeUp,
                    title = stringResource(R.string.replaygain_prevent_clipping),
                    subtitle = stringResource(R.string.replaygain_prevent_clipping_subtitle),
                    checked = preventClipping,
                    onCheckedChange = AppSettings::setReplayGainPreventClipping,
                    titleMaxLines = 2,
                )
            }
        }
    }
}

/**
 * Hands the device's own effect panel this app's audio session.
 *
 * Shared with [EqualizerScreen], which offers the same escape hatch a second
 * time next to the equaliser it might be an alternative to.
 */
internal fun openEqualizer(context: Context, sessionId: Int) {
    val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
        putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
        putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
        putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
    }
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, context.getString(R.string.no_equalizer), Toast.LENGTH_SHORT).show()
    }
}

/**
 * A setting the bit-perfect output bypasses, faded and closed to touch while
 * that output is ready. With the mode on but its DAC unplugged the setting
 * works, and looks it.
 *
 * Only the touches that would change something are taken, so the page still
 * scrolls when a swipe starts on one of these rows: the press and the
 * release (no ripple, no click, no switch flip) and a sideways drag (no
 * slider). A vertical drag is left alone, and the list's scrolling still
 * starts from a press that was taken, so it scrolls as from any other row.
 */
@Composable
internal fun LiveAudioFidelitySettingsCard(
    reduceAnimation: Boolean,
    onOpenPipeline: () -> Unit,
    compact: Boolean = false,
) {
    val live = rememberLiveAudioFidelity()
    val context = LocalContext.current
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val assessment = live.assessment
    val isBluePath = assessment.outputLabel in BLUE_PATH_LABELS
    val accent = when {
        assessment.verification == AudioFidelity.Verification.VERIFIED ->
            if (darkTheme) Color(0xFF84D9AE) else Color(0xFF0B7A4B)
        assessment.outputLabel == AudioFidelity.LABEL_BLUETOOTH ->
            if (darkTheme) Color(0xFF9DB4FF) else Color(0xFF3B5CCC)
        assessment.verification == AudioFidelity.Verification.MODIFIED ->
            if (darkTheme) Color(0xFFFFB86B) else Color(0xFF9A4D00)
        isBluePath ->
            if (darkTheme) Color(0xFF74C7FF) else Color(0xFF0E63B8)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val warnAccent = if (darkTheme) Color(0xFFFFB86B) else Color(0xFF9A4D00)
    val trackRing = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    val animatedTarget by animateFloatAsState(
        targetValue = assessment.score.toFloat(),
        animationSpec = tween(durationMillis = 500),
        label = "settingsFidelityScore",
    )
    val animatedScore = if (reduceAnimation) assessment.score.toFloat() else animatedTarget
    val blockReason = live.blockReason
    if (compact) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(onClick = onOpenPipeline)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (live.hasActiveTrack) {
                Box(
                    modifier = Modifier
                        .widthIn(min = 34.dp)
                        .background(accent.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
                        .border(0.5.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = animatedScore.roundToInt().toString(),
                        maxLines = 1,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.W700,
                        ),
                        color = accent,
                    )
                }
                Text(
                    text = blockReason?.let { directUsbBlockReasonText(it) }
                        ?: live.formatLine
                        ?: "${assessment.outputLabel} · ${assessment.grade}",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.sp,
                        fontWeight = if (blockReason != null) FontWeight.Medium else FontWeight.Normal,
                    ),
                    color = if (blockReason != null) warnAccent else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Icon(
                    imageVector = SfIcons.GraphicEq,
                    contentDescription = null,
                    tint = if (blockReason != null) warnAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = blockReason?.let { directUsbBlockReasonText(it) }
                        ?: "${stringResource(R.string.live_audio_fidelity_title)} · ${stringResource(R.string.live_audio_fidelity_idle)}",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.sp,
                        fontWeight = if (blockReason != null) FontWeight.Medium else FontWeight.Normal,
                    ),
                    color = if (blockReason != null) warnAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = stringResource(R.string.live_audio_fidelity_tap_details),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(18.dp),
            )
        }
        return
    }
    val fixLabel = when (blockReason) {
        DirectUsbBlockReason.DOLBY_ATMOS -> stringResource(R.string.turn_off_dolby_atmos)
        DirectUsbBlockReason.PERMISSION_NEEDED -> stringResource(R.string.grant_usb_access)
        DirectUsbBlockReason.VOLUME_APPROVAL_NEEDED -> stringResource(R.string.usb_allow_fixed_volume_action)
        else -> null
    }
    val onFix: (() -> Unit)? = when (blockReason) {
        DirectUsbBlockReason.DOLBY_ATMOS -> ({ AppSettings.setDolbyAtmos(false) })
        DirectUsbBlockReason.PERMISSION_NEEDED -> ({ UsbDirectDevices.requestPermission(context, force = true) })
        DirectUsbBlockReason.VOLUME_APPROVAL_NEEDED -> ({ BitPerfectOutput.requestCurrentFixedVolumeApproval(context) })
        else -> null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenPipeline)
            .padding(horizontal = 16.dp, vertical = if (live.hasActiveTrack) 12.dp else 10.dp),
    ) {
        if (live.hasActiveTrack) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(54.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.matchParentSize()) {
                        val stroke = 4.dp.toPx()
                        val inset = stroke / 2f
                        val arcSize = Size(size.width - stroke, size.height - stroke)
                        val topLeft = Offset(inset, inset)
                        drawArc(
                            color = trackRing,
                            startAngle = 135f,
                            sweepAngle = 270f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                        val sweep = 270f * (animatedScore / 100f).coerceIn(0f, 1f)
                        if (sweep > 0f) {
                            drawArc(
                                color = accent,
                                startAngle = 135f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = stroke, cap = StrokeCap.Round),
                            )
                        }
                    }
                    Text(
                        text = animatedScore.roundToInt().toString(),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 18.sp,
                            fontWeight = FontWeight.W700,
                        ),
                        color = accent,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .background(accent.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
                                .border(0.5.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = assessment.outputLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = accent,
                            )
                        }
                        Text(
                            text = assessment.grade,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    live.formatLine?.let { line ->
                        Text(
                            text = line,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = stringResource(R.string.live_audio_fidelity_tap_details),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = SfIcons.GraphicEq,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.live_audio_fidelity_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.live_audio_fidelity_idle),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = stringResource(R.string.live_audio_fidelity_tap_details),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        if (blockReason != null) {
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(warnAccent.copy(alpha = if (darkTheme) 0.12f else 0.10f), RoundedCornerShape(10.dp))
                    .border(0.5.dp, warnAccent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                    .then(
                        if (onFix != null) {
                            Modifier
                                .heightIn(min = 48.dp)
                                .clickable(onClick = onFix)
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = directUsbBlockReasonText(blockReason),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = warnAccent,
                )
                if (fixLabel != null && onFix != null) {
                    Text(
                        text = fixLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun BypassedByBitPerfect(bypassed: Boolean, content: @Composable () -> Unit) {
    val alpha by animateFloatAsState(if (bypassed) 0.38f else 1f, label = "bypassed")
    // A Column, not a Box: a row can be several stacked pieces (a title row
    // and its control), and a Box would draw them over one another.
    Column(
        Modifier
            .alpha(alpha)
            .then(
                if (bypassed) {
                    Modifier.pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).consume()
                            var sideways: Boolean? = null
                            var travel = Offset.Zero
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                event.changes.forEach { change ->
                                    when {
                                        change.changedToUpIgnoreConsumed() -> change.consume()
                                        change.positionChanged() -> {
                                            travel += change.positionChange()
                                            if (sideways == null && travel.getDistance() > viewConfiguration.touchSlop / 2) {
                                                sideways = abs(travel.x) > abs(travel.y)
                                            }
                                            if (sideways == true) change.consume()
                                        }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        content()
    }
}

/**
 * What the exclusive output is doing now, rather than what was asked of it:
 * a mode can be on while the playing track still goes through the mixer.
 */
@Composable
internal fun bitPerfectSubtitle(mode: BitPerfectMode, status: BitPerfectOutput.Status): String {
    val dsdMode = status.verification?.dsdMode?.takeIf { status.active && it != DsdTransportMode.NONE }
    return when {
        mode == BitPerfectMode.OFF || !mode.isSupported -> mode.description()
        dsdMode != null -> {
            val dsdShort = UsbdacTelemetry.dsdRateShortLabel(status.verification?.dsdBitRate ?: status.sourceRateHz)
            val prefix = if (dsdMode == DsdTransportMode.NATIVE_DSD) "Native $dsdShort" else "DoP $dsdShort"
            "${status.deviceName.orEmpty()} · $prefix"
        }
        status.active && status.dacLimited -> stringResource(
            R.string.bit_perfect_status_dac_limited,
            status.deviceName.orEmpty(),
            "%.1f".format(status.sampleRateHz / 1000.0),
            status.outputBits,
        )
        status.active && !status.exact -> stringResource(
            if (mode == BitPerfectMode.USB_ANDROID) R.string.bit_perfect_status_usb_pcm_changed
            else R.string.bit_perfect_status_inexact,
            status.deviceName.orEmpty(),
        )
        status.active && status.wireIsFloat ->
            "${status.deviceName.orEmpty()} · ${"%.1f".format(status.sampleRateHz / 1000.0)} kHz · Float32"
        status.active -> stringResource(
            R.string.bit_perfect_status_active,
            status.deviceName.orEmpty(),
            "%.1f".format(status.sampleRateHz / 1000.0),
            status.outputBits,
        )
        mode == BitPerfectMode.USB_ANDROID && status.fallbackReason == BitPerfectOutput.NO_ANDROID_MIXER_PROFILE ->
            stringResource(R.string.bit_perfect_usb_no_profiles)
        mode == BitPerfectMode.USB_ANDROID && status.fallbackReason == BitPerfectOutput.ANDROID_MIXER_FORMAT_MISMATCH ->
            stringResource(R.string.bit_perfect_usb_format_mismatch)
        mode == BitPerfectMode.USB_ANDROID && status.fallbackReason == BitPerfectOutput.ANDROID_MIXER_REJECTED ->
            stringResource(R.string.bit_perfect_usb_request_failed)
        status.fallbackReason == "exclusive_unavailable" ||
            status.fallbackReason == BitPerfectOutput.DIRECT_ROUTED_TO_MIXER ->
            stringResource(R.string.bit_perfect_standard_output)
        status.fallbackReason != null -> stringResource(R.string.bit_perfect_status_unavailable, status.fallbackReason)
        mode == BitPerfectMode.USB_ANDROID -> stringResource(R.string.bit_perfect_status_usb_waiting)
        else -> stringResource(R.string.bit_perfect_status_waiting)
    }
}

