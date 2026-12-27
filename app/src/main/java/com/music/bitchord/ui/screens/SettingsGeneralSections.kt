package com.music.bitchord.ui.screens

import com.music.bitchord.AppIcon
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
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.requiredSize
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
import androidx.compose.runtime.key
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
import androidx.compose.ui.draw.clipToBounds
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
internal fun SettingsAppearanceSection(
    prefs: SettingsPrefs,
    search: SettingsSearch,
    searching: Boolean,
    localOnly: Boolean,
    liquidGlassSupported: Boolean,
    onOpenChoice: (SettingsChoiceKind) -> Unit,
    onEditSignatureApi: () -> Unit,
    onSpotifyCanvasAuth: () -> Unit,
    onLyricsSources: () -> Unit,
    onTranslationLanguage: () -> Unit,
) {
    with(prefs) {
            SearchableSettingsGroup(search, header = stringResource(R.string.appearance)) {
                val themeTitle = stringResource(R.string.theme)
                row(themeTitle, "dark mode", "light mode") {
                    SettingsRow(icon = Icons.Rounded.Brightness4, title = themeTitle)
                    SegmentedControl(
                        options = ThemeMode.entries.map { it.localizedLabel() },
                        selectedIndex = ThemeMode.entries.indexOf(theme),
                        onSelect = { AppSettings.setThemeMode(ThemeMode.entries[it]) },
                        modifier = Modifier.padding(start = ROW_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
                val keepScreenOnTitle = stringResource(R.string.keep_screen_on)
                row(keepScreenOnTitle, "awake", "sleep", "timeout", "display", "now playing", "screen") {
                    KeepScreenOnSettingsRow(keepScreenOnTitle)
                }
                val fontTitle = stringResource(R.string.font)
                row(fontTitle, "typeface", "sf pro", "legacy") {
                    SettingsRow(
                        icon = SfIcons.Font,
                        title = fontTitle,
                        subtitle = appFont.description(),
                        value = appFont.localizedLabel(),
                        onClick = { onOpenChoice(SettingsChoiceKind.FONT) },
                    )
                }
                val reduceAnimationTitle = stringResource(R.string.reduce_animation)
                row(reduceAnimationTitle, "motion") {
                    SettingsRow(
                        icon = SfIcons.MotionPhotosOff,
                        title = reduceAnimationTitle,
                        subtitle = stringResource(R.string.reduce_animation_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = reduceAnimation,
                                onCheckedChange = AppSettings::setReduceAnimation,
                            )
                        },
                        onClick = { AppSettings.setReduceAnimation(!reduceAnimation) },
                    )
                }
                val reduceDynamicBlurTitle = stringResource(R.string.reduce_dynamic_blur)
                row(reduceDynamicBlurTitle, "blur", "performance") {
                    SettingsRow(
                        icon = SfIcons.BlurOff,
                        title = reduceDynamicBlurTitle,
                        subtitle = stringResource(R.string.reduce_dynamic_blur_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = reduceDynamicBlur,
                                onCheckedChange = AppSettings::setReduceDynamicBlur,
                            )
                        },
                        onClick = { AppSettings.setReduceDynamicBlur(!reduceDynamicBlur) },
                    )
                }
                val disableBlendEffectsTitle = stringResource(R.string.disable_blend_effects)
                row(disableBlendEffectsTitle, "blend", "blending", "colour", "color", "tint", "player", "menu") {
                    SettingsRow(
                        icon = SfIcons.Gradient,
                        title = disableBlendEffectsTitle,
                        subtitle = stringResource(R.string.disable_blend_effects_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = disableBlendEffects,
                                onCheckedChange = AppSettings::setDisableBlendEffects,
                            )
                        },
                        onClick = { AppSettings.setDisableBlendEffects(!disableBlendEffects) },
                    )
                }
                val liquidGlassTitle = stringResource(R.string.liquid_glass)
                row(liquidGlassTitle, "glass", "blur") {
                    SettingsRow(
                        icon = SfIcons.AutoAwesome,
                        title = liquidGlassTitle,
                        subtitle = stringResource(
                            if (liquidGlassSupported) {
                                R.string.liquid_glass_subtitle
                            } else {
                                R.string.liquid_glass_unavailable
                            },
                        ),
                        enabled = liquidGlassSupported,
                        trailing = {
                            IosSwitch(
                                checked = liquidGlass,
                                onCheckedChange = AppSettings::setLiquidGlass,
                                enabled = liquidGlassSupported,
                            )
                        },
                        onClick = { AppSettings.setLiquidGlass(!liquidGlass) },
                    )
                }
                // One line each, like Direct Source Stream under Sources, and only
                // while Liquid Glass is on: they qualify the glass rather than standing
                // on their own. Progressive Blur has its own switch because it costs
                // frames of its own. Reduce dynamic blur turns it off.
                if (liquidGlass && liquidGlassSupported) {
                    val glassPerformanceTitle = stringResource(R.string.glass_performance)
                    row(glassPerformanceTitle, "glass", "performance", "refraction", "frosted", "lag", divided = false) {
                        SettingsSubRow(
                            icon = SfIcons.Performance,
                            title = glassPerformanceTitle,
                            checked = glassPerformance,
                            onCheckedChange = AppSettings::setGlassPerformance,
                        )
                    }
                    val progressiveBlurTitle = stringResource(R.string.progressive_blur)
                    row(progressiveBlurTitle, "blur", "status bar", "top", divided = false) {
                        SettingsSubRow(
                            icon = SfIcons.BlurOn,
                            title = progressiveBlurTitle,
                            checked = progressiveBlur,
                            onCheckedChange = AppSettings::setProgressiveBlur,
                        )
                    }
                }
                // Listed at every width: the page itself keeps the framed sleeve
                // wherever a square the window's width wouldn't fit — see
                // [ReleaseHeader].
                val fullScreenDetailCoverTitle = stringResource(R.string.full_screen_detail_cover)
                row(fullScreenDetailCoverTitle, "artwork", "album", "playlist", "cover") {
                    SettingsRow(
                        icon = SfIcons.Fullscreen,
                        title = fullScreenDetailCoverTitle,
                        subtitle = stringResource(R.string.full_screen_detail_cover_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = fullBleedDetailArtwork,
                                onCheckedChange = AppSettings::setFullBleedDetailArtwork,
                            )
                        },
                        onClick = { AppSettings.setFullBleedDetailArtwork(!fullBleedDetailArtwork) },
                    )
                }
                val detailMeshBackgroundTitle = stringResource(R.string.detail_mesh_background)
                row(detailMeshBackgroundTitle, "mesh", "artwork", "album", "artist", "gradient", "blend") {
                    SettingsRow(
                        icon = SfIcons.Gradient,
                        title = detailMeshBackgroundTitle,
                        subtitle = stringResource(R.string.detail_mesh_background_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = detailMeshBackground,
                                onCheckedChange = AppSettings::setDetailMeshBackground,
                            )
                        },
                        onClick = { AppSettings.setDetailMeshBackground(!detailMeshBackground) },
                    )
                }
                if (!localOnly) {
                    val artistSignaturesTitle = stringResource(R.string.artist_signatures)
                    row(artistSignaturesTitle, "signature", "artist", "logo") {
                        SettingsRow(
                            icon = SfIcons.Draw,
                            title = artistSignaturesTitle,
                            subtitle = stringResource(R.string.artist_signatures_subtitle),
                            trailing = {
                                IosSwitch(
                                    checked = signatureApiEnabled,
                                    onCheckedChange = AppSettings::setSignatureApiEnabled,
                                )
                            },
                            onClick = { AppSettings.setSignatureApiEnabled(!signatureApiEnabled) },
                        )
                    }
                    if (signatureApiEnabled) {
                        val signatureUrlTitle = stringResource(R.string.artist_signatures_url)
                        row(signatureUrlTitle, "signature", "api", "url", divided = false) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(onClick = onEditSignatureApi)
                                    .padding(start = TEXT_INSET, end = ROW_INSET, top = 4.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = signatureApiUrl.ifBlank {
                                        stringResource(R.string.artist_signatures_unconfigured)
                                    },
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.width(16.dp))
                                Chevron()
                            }
                        }
                    }
                    val homeTitle = stringResource(R.string.home)
                    row(homeTitle, "carousel", "recommendations", "shelves", "home", "trending", "quick picks") {
                        SettingsRow(
                            icon = SfIcons.AutoAwesome,
                            title = homeTitle,
                            onClick = { onOpenChoice(SettingsChoiceKind.HOME) },
                        )
                    }
                }
                val layoutTitle = stringResource(R.string.now_playing_layout)
                row(layoutTitle, "player", "skin", "vinyl", "poster", "tape deck", "tape", "reel", "default") {
                    SettingsRow(
                        icon = SfIcons.Appearance,
                        title = layoutTitle,
                        subtitle = nowPlayingLayoutLabel(nowPlayingLayout),
                        onClick = { onOpenChoice(SettingsChoiceKind.NOW_PLAYING_LAYOUT) },
                    )
                }
                if (searching) {
                    DefaultLayoutSearchRows(
                        localOnly = localOnly,
                        onSpotifyCanvasAuth = onSpotifyCanvasAuth,
                        onOpenChoice = onOpenChoice,
                    )
                    val vinylTitle = stringResource(R.string.vinyl_appearance)
                    row(vinylTitle, "vinyl", "record", "color", "finish", "disc", "pinwheel", "gold") {
                        SettingsRow(
                            icon = SfIcons.Appearance,
                            title = vinylTitle,
                            subtitle = nowPlayingLayoutLabel(NowPlayingLayout.VINYL),
                            onClick = { onOpenChoice(SettingsChoiceKind.VINYL_APPEARANCE) },
                        )
                    }
                    val vinylFullDiscTitle = stringResource(R.string.vinyl_landscape_full_disc)
                    row(vinylFullDiscTitle, "vinyl", "landscape", "full disc", "record", "centered", "rotate") {
                        SettingsRow(
                            icon = SfIcons.Album,
                            title = vinylFullDiscTitle,
                            subtitle = nowPlayingLayoutLabel(NowPlayingLayout.VINYL),
                            onClick = { onOpenChoice(SettingsChoiceKind.VINYL_LAYOUT_SETTINGS) },
                        )
                    }
                    val posterVisTitle = stringResource(R.string.poster_visualizer)
                    row(posterVisTitle, "poster", "visualizer", "bars", "equalizer", "spectrum") {
                        SettingsRow(
                            icon = SfIcons.Appearance,
                            title = posterVisTitle,
                            subtitle = nowPlayingLayoutLabel(NowPlayingLayout.POSTER),
                            onClick = { onOpenChoice(SettingsChoiceKind.POSTER_LAYOUT_SETTINGS) },
                        )
                    }
                    TapeDeckSearchRows(onOpenChoice)
                    SpeakerSearchRows(onOpenChoice)
                    val posterInteractiveLyricsTitle = stringResource(R.string.poster_interactive_lyrics)
                    row(posterInteractiveLyricsTitle, "poster", "interactive", "lyrics", "animated", "spotlight") {
                        SettingsRow(
                            icon = SfIcons.AutoAwesome,
                            title = posterInteractiveLyricsTitle,
                            subtitle = nowPlayingLayoutLabel(NowPlayingLayout.POSTER),
                            onClick = { onOpenChoice(SettingsChoiceKind.POSTER_LAYOUT_SETTINGS) },
                        )
                    }
                    if (!localOnly) {
                        val posterAnimatedArtworkTitle = stringResource(R.string.poster_animated_artwork)
                        row(posterAnimatedArtworkTitle, "poster", "animated", "motion", "artwork", "canvas", "spotify") {
                            SettingsRow(
                                icon = SfIcons.AutoAwesome,
                                title = posterAnimatedArtworkTitle,
                                subtitle = nowPlayingLayoutLabel(NowPlayingLayout.POSTER),
                                onClick = { onOpenChoice(SettingsChoiceKind.POSTER_LAYOUT_SETTINGS) },
                            )
                        }
                    }
                    HideVolumeBarSearchRows(onOpenChoice)
                }
                val showTotalDurationTitle = stringResource(R.string.show_total_duration)
                row(showTotalDurationTitle, "seek bar", "remaining time", "duration", "song length") {
                    SettingsRow(
                        icon = SfIcons.Clock,
                        title = showTotalDurationTitle,
                        subtitle = stringResource(R.string.show_total_duration_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = showTotalDuration,
                                onCheckedChange = AppSettings::setShowTotalDuration,
                            )
                        },
                        onClick = { AppSettings.setShowTotalDuration(!showTotalDuration) },
                    )
                }
                val syncedLyricsTitle = stringResource(R.string.synced_lyrics)
                // Carries the keywords of the rows that only appear once it is on,
                // so searching "lrclib" or "translation" while off still finds the toggle.
                row(syncedLyricsTitle, "lyrics", "translation", "lrclib", "poster") {
                    SettingsRow(
                        icon = SfIcons.Notes,
                        title = syncedLyricsTitle,
                        subtitle = stringResource(R.string.synced_lyrics_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = syncedLyrics,
                                onCheckedChange = AppSettings::setSyncedLyrics,
                            )
                        },
                        onClick = { AppSettings.setSyncedLyrics(!syncedLyrics) },
                    )
                }
                if (syncedLyrics) {
                    val hideLyricsTitle = stringResource(R.string.hide_lyrics_preview)
                    row(hideLyricsTitle, "lyrics", "hide", "preview") {
                        SettingsRow(
                            icon = SfIcons.VisibilityOff,
                            title = hideLyricsTitle,
                            subtitle = stringResource(R.string.hide_lyrics_preview_subtitle),
                            trailing = {
                                IosSwitch(
                                    checked = hideLyricsPreview,
                                    onCheckedChange = AppSettings::setHideLyricsPreview,
                                )
                            },
                            onClick = { AppSettings.setHideLyricsPreview(!hideLyricsPreview) },
                        )
                    }
                }
                val lyricsStyleTitle = stringResource(R.string.lyrics_style)
                row(lyricsStyleTitle, "lyrics", "motion", "karaoke") {
                    SettingsRow(
                        icon = SfIcons.MusicNote,
                        title = lyricsStyleTitle,
                        subtitle = lyricsStyleLabel(lyricsStyle),
                        onClick = { onOpenChoice(SettingsChoiceKind.LYRICS_STYLE) },
                    )
                }
                // Nothing to choose between while the feature is off, and the
                // sources are third-party services being reached on the user's
                // connection — which is the part worth being able to narrow.
                if (syncedLyrics) {
                    val lyricsBlurTitle = stringResource(R.string.blur_unfocused_lyrics)
                    row(lyricsBlurTitle, "lyrics", "blur") {
                        SettingsRow(
                            icon = SfIcons.BlurOn,
                            title = lyricsBlurTitle,
                            subtitle = stringResource(R.string.blur_unfocused_lyrics_subtitle),
                            trailing = {
                                IosSwitch(
                                    checked = lyricsBlur,
                                    onCheckedChange = AppSettings::setLyricsBlur,
                                )
                            },
                            onClick = { AppSettings.setLyricsBlur(!lyricsBlur) },
                        )
                    }
                    val lyricsSourcesTitle = stringResource(R.string.lyrics_sources)
                    row(lyricsSourcesTitle, "lyrics", "lrclib") {
                        SettingsRow(
                            icon = SfIcons.Language,
                            title = lyricsSourcesTitle,
                            subtitle = lyricsSources
                                .sortedBy { it.ordinal }
                                .joinToString(", ") { it.label }
                                .ifEmpty { stringResource(R.string.no_lyrics_sources_enabled) },
                            trailing = { Chevron() },
                            onClick = onLyricsSources,
                        )
                    }
                    val translationLanguageTitle = stringResource(R.string.translation_language)
                    row(translationLanguageTitle, "lyrics", "translate") {
                        SettingsRow(
                            icon = SfIcons.Translate,
                            title = translationLanguageTitle,
                            subtitle = if (translationLanguage.isBlank()) {
                                stringResource(R.string.translation_language_subtitle)
                            } else {
                                translationLanguageName(
                                    translationLanguage,
                                    AppCompatDelegate.getApplicationLocales().get(0) ?: Locale.getDefault(),
                                )
                            },
                            trailing = { Chevron() },
                            onClick = onTranslationLanguage,
                        )
                    }
                    val autoTranslateTitle = stringResource(R.string.auto_translate_lyrics)
                    row(autoTranslateTitle, "lyrics", "translate", "translation", "auto") {
                        SettingsRow(
                            icon = SfIcons.Language,
                            title = autoTranslateTitle,
                            subtitle = stringResource(R.string.auto_translate_lyrics_subtitle),
                            trailing = {
                                IosSwitch(
                                    checked = autoTranslateLyrics,
                                    onCheckedChange = AppSettings::setAutoTranslateLyrics,
                                )
                            },
                            onClick = { AppSettings.setAutoTranslateLyrics(!autoTranslateLyrics) },
                        )
                    }
                    val autoRomanizeTitle = stringResource(R.string.auto_romanize_lyrics)
                    row(autoRomanizeTitle, "lyrics", "romanize", "pronunciation") {
                        SettingsRow(
                            icon = SfIcons.Language,
                            title = autoRomanizeTitle,
                            subtitle = stringResource(R.string.auto_romanize_lyrics_subtitle),
                            trailing = {
                                IosSwitch(
                                    checked = autoRomanizeLyrics,
                                    onCheckedChange = AppSettings::setAutoRomanizeLyrics,
                                )
                            },
                            onClick = { AppSettings.setAutoRomanizeLyrics(!autoRomanizeLyrics) },
                        )
                    }
                    val swapTranslatedTitle = stringResource(R.string.swap_translated_lyrics)
                    row(swapTranslatedTitle, "lyrics", "swap", "translated", "romanized", "original", "primary") {
                        SettingsRow(
                            icon = SfIcons.Language,
                            title = swapTranslatedTitle,
                            subtitle = stringResource(R.string.swap_translated_lyrics_subtitle),
                            trailing = {
                                IosSwitch(
                                    checked = swapTranslatedLyrics,
                                    onCheckedChange = AppSettings::setSwapTranslatedLyrics,
                                )
                            },
                            onClick = { AppSettings.setSwapTranslatedLyrics(!swapTranslatedLyrics) },
                        )
                    }
                }
                val appIconTitle = stringResource(R.string.app_icon)
                row(appIconTitle, "icon", "launcher", "logo") {
                    val context = LocalContext.current
                    var selectedIcon by remember { mutableStateOf(AppIcon.current(context)) }
                    SettingsRow(icon = SfIcons.Apps, title = appIconTitle)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(start = ROW_INSET, end = ROW_INSET, bottom = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AppIcon.entries.forEach { option ->
                            val selected = option == selectedIcon
                            Column(
                                modifier = Modifier
                                    .width(84.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .then(
                                        if (selected) {
                                            Modifier
                                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                                .border(
                                                    1.5.dp,
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                                                    RoundedCornerShape(16.dp),
                                                )
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .clickable {
                                        if (selectedIcon != option) {
                                            selectedIcon = option
                                            AppIcon.apply(context, option)
                                        }
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                // A glass/neon foreground holds the finished icon in its own shape on the
                                // central 72 of 108 dp: drawing natively at 96 dp inside a clipped 64 dp box
                                // keeps full bitmap sharpness without downscaling then stretching 1.5x.
                                val preview = option.previewRes
                                if (preview == null) {
                                    AndroidView(
                                        factory = { ctx ->
                                            android.widget.ImageView(ctx).apply {
                                                setImageResource(option.iconRes)
                                            }
                                        },
                                        update = { it.setImageResource(option.iconRes) },
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(RoundedCornerShape(18.dp)),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clipToBounds(),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Image(
                                            painter = painterResource(preview),
                                            contentDescription = null,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.requiredSize(96.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = stringResource(option.labelRes),
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                        }
                    }
                }
            }

    }
}

@Composable
private fun SettingsGroupScope.DefaultLayoutSearchRows(
    localOnly: Boolean,
    onSpotifyCanvasAuth: () -> Unit,
    onOpenChoice: (SettingsChoiceKind) -> Unit,
) {
    val defaultLabel = nowPlayingLayoutLabel(NowPlayingLayout.DEFAULT)
    val defaultOptions = buildList {
        add(R.string.full_screen_cover_art to listOf("artwork", "cover", "player", "default"))
        add(R.string.native_aspect_cover_art to listOf("artwork", "cover", "aspect", "ratio", "native", "scale", "square", "player", "default"))
        add(R.string.player_theme to listOf("theme", "player", "default"))
        if (!localOnly) {
            add(R.string.animated_cover_art to listOf("canvas", "video", "spotify", "default"))
            add(R.string.integrate_spotify_canvas to listOf("spotify", "canvas", "default"))
            add(R.string.animated_cover_cellular to listOf("canvas", "cellular", "mobile data", "default"))
            add(R.string.spotify_canvas_auto_hide to listOf("spotify", "canvas", "auto hide", "default"))
        }
    }
    for ((option, keywords) in defaultOptions) {
        key(option) {
            val label = stringResource(option)
            row(
                label,
                *keywords.toTypedArray(),
                key = "default_layout_opt_$option",
            ) {
                SettingsRow(
                    icon = SfIcons.Appearance,
                    title = label,
                    subtitle = defaultLabel,
                    onClick = {
                        if (option == R.string.integrate_spotify_canvas) {
                            onSpotifyCanvasAuth()
                        } else {
                            onOpenChoice(SettingsChoiceKind.DEFAULT_LAYOUT_SETTINGS)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SettingsGroupScope.HideVolumeBarSearchRows(
    onOpenChoice: (SettingsChoiceKind) -> Unit,
) {
    val label = stringResource(R.string.hide_volume_bar)
    for ((layout, page) in listOf(
        NowPlayingLayout.DEFAULT to SettingsChoiceKind.DEFAULT_LAYOUT_SETTINGS,
        NowPlayingLayout.VINYL to SettingsChoiceKind.VINYL_LAYOUT_SETTINGS,
        NowPlayingLayout.POSTER to SettingsChoiceKind.POSTER_LAYOUT_SETTINGS,
        NowPlayingLayout.TAPE_DECK to SettingsChoiceKind.TAPE_DECK_LAYOUT_SETTINGS,
        NowPlayingLayout.SPEAKER to SettingsChoiceKind.SPEAKER_LAYOUT_SETTINGS,
    )) {
        key(layout) {
            val skin = nowPlayingLayoutLabel(layout)
            row(
                label,
                skin,
                "$label $skin",
                "$skin $label",
                "volume",
                key = "hide_volume_bar_${layout.name}",
            ) {
                SettingsRow(
                    icon = SfIcons.VolumeOff,
                    title = label,
                    subtitle = skin,
                    onClick = { onOpenChoice(page) },
                )
            }
        }
    }
}

@Composable
private fun SettingsGroupScope.SpeakerSearchRows(onOpenChoice: (SettingsChoiceKind) -> Unit) {
    val speakerLabel = nowPlayingLayoutLabel(NowPlayingLayout.SPEAKER)
    for (titleRes in listOf(R.string.speaker_appearance, R.string.speaker_show_whole, R.string.speaker_move_with_music)) {
        key(titleRes) {
            val title = stringResource(titleRes)
            row(
                title, "speaker", "cone", "woofer", "bass", "beat", "driver", "whole", "full", "screen",
                key = "speaker_opt_$titleRes",
            ) {
                SettingsRow(
                    icon = SfIcons.Appearance,
                    title = title,
                    subtitle = speakerLabel,
                    onClick = { onOpenChoice(SettingsChoiceKind.SPEAKER_APPEARANCE) },
                )
            }
        }
    }
}

@Composable
private fun SettingsGroupScope.TapeDeckSearchRows(onOpenChoice: (SettingsChoiceKind) -> Unit) {
    val wholeReels by AppSettings.tapeDeckWholeReels.collectAsStateWithLifecycle()
    val tapeDeckLabel = nowPlayingLayoutLabel(NowPlayingLayout.TAPE_DECK)
    val items = buildList {
        add(R.string.tape_deck_appearance to SettingsChoiceKind.TAPE_DECK_APPEARANCE)
        add(R.string.tape_deck_whole_reels to SettingsChoiceKind.TAPE_DECK_LAYOUT_SETTINGS)
        if (wholeReels) {
            add(R.string.tape_deck_reels_level to SettingsChoiceKind.TAPE_DECK_LAYOUT_SETTINGS)
        }
    }
    for ((titleRes, page) in items) {
        key(titleRes) {
            val title = stringResource(titleRes)
            row(
                title,
                "tape deck",
                "tape",
                "reel",
                "reels",
                "finish",
                "whole",
                "cover",
                key = "tape_deck_opt_$titleRes",
            ) {
                SettingsRow(
                    icon = SfIcons.Appearance,
                    title = title,
                    subtitle = tapeDeckLabel,
                    onClick = { onOpenChoice(page) },
                )
            }
        }
    }
}

@Composable
internal fun SettingsPerformanceSection(
    prefs: SettingsPrefs,
    search: SettingsSearch,
    supportedRefreshRates: List<Int>,
    selectedPerformanceRefreshRate: Int,
    onRequestPerformanceWarning: () -> Unit,
) {
    with(prefs) {
        SearchableSettingsGroup(search, header = stringResource(R.string.performance)) {
            val highPerformanceModeTitle = stringResource(R.string.high_performance_mode)
            row(highPerformanceModeTitle, "frame rate", "refresh rate", "hz", "battery", "smooth") {
                SettingsRow(
                    icon = SfIcons.Performance,
                    title = highPerformanceModeTitle,
                    subtitle = if (highPerformanceMode) {
                        stringResource(R.string.high_performance_active, selectedPerformanceRefreshRate)
                    } else {
                        stringResource(R.string.high_performance_subtitle)
                    },
                    trailing = {
                        IosSwitch(
                            checked = highPerformanceMode,
                            onCheckedChange = { enabled ->
                                if (enabled) {
                                    onRequestPerformanceWarning()
                                } else {
                                    AppSettings.setHighPerformanceMode(false)
                                }
                            },
                        )
                    },
                    onClick = {
                        if (highPerformanceMode) {
                            AppSettings.setHighPerformanceMode(false)
                        } else {
                            onRequestPerformanceWarning()
                        }
                    },
                )
            }
            if (highPerformanceMode) {
                val refreshRateTitle = stringResource(R.string.refresh_rate)
                row(refreshRateTitle, "hz", "frame rate") {
                    SettingsRow(
                        icon = SfIcons.FrameRate,
                        title = refreshRateTitle,
                    )
                    SegmentedControl(
                        options = supportedRefreshRates.map { "$it Hz" },
                        selectedIndex = supportedRefreshRates.indexOf(selectedPerformanceRefreshRate),
                        onSelect = { index ->
                            AppSettings.setPerformanceRefreshRate(supportedRefreshRates[index])
                        },
                        modifier = Modifier.padding(
                            start = TEXT_INSET,
                            end = ROW_INSET,
                            bottom = 14.dp,
                        ),
                    )
                }
            }
        }

    }
}

@Composable
internal fun SettingsLocalMusicSection(
    prefs: SettingsPrefs,
    search: SettingsSearch,
    onOpenLocalFolderPicker: () -> Unit,
    onRequestClearLocalLibrary: () -> Unit,
) {
    val context = LocalContext.current
    val backupScope = rememberCoroutineScope()
    with(prefs) {
        SearchableSettingsGroup(search, header = stringResource(R.string.local_music)) {
            val localMusicFolderTitle = stringResource(R.string.local_music_folder)
            val folderSummary = when (localMusicScanMode) {
                com.music.bitchord.data.settings.LocalMusicScanMode.NOT_CONFIGURED ->
                    stringResource(R.string.local_not_scanned_yet)
                com.music.bitchord.data.settings.LocalMusicScanMode.ALL_FOLDERS ->
                    stringResource(R.string.all_audio_folders)
                com.music.bitchord.data.settings.LocalMusicScanMode.SPECIFIC_FOLDERS -> when (localMusicFolders.size) {
                    0 -> stringResource(R.string.local_no_folders_selected)
                    1 -> localMusicFolders.first().label
                    else -> stringResource(R.string.local_start_scan_folders, localMusicFolders.size)
                }
            }
            row(localMusicFolderTitle, "folder", "offline", "files", "sd", "usb", "ssd") {
                SettingsRow(
                    icon = SfIcons.Folder,
                    title = localMusicFolderTitle,
                    subtitle = folderSummary,
                    onClick = { onOpenLocalFolderPicker() },
                )
            }
            val legacyScanTitle = stringResource(R.string.local_legacy_scan_title)
            val internalLabel = stringResource(R.string.local_storage_internal)
            val legacyModeLabel = when (localLegacyScanMode) {
                com.music.bitchord.data.settings.LocalLegacyScanMode.AUTO -> stringResource(R.string.local_legacy_scan_auto)
                com.music.bitchord.data.settings.LocalLegacyScanMode.ENABLED -> stringResource(R.string.local_legacy_scan_enabled)
                com.music.bitchord.data.settings.LocalLegacyScanMode.DISABLED -> stringResource(R.string.local_legacy_scan_disabled)
            }
            val detectedSummary = remember(localLegacyScanMode, internalLabel) {
                com.music.bitchord.data.LocalStorageVolumes.readableVolumeSummary(context, internalLabel)
            }
            val legacyActive = remember(localLegacyScanMode) {
                com.music.bitchord.data.LocalStorageVolumes.shouldUseLegacyScan(context, localLegacyScanMode)
            }
            val legacySubtitle = if (legacyActive && detectedSummary != null) {
                stringResource(R.string.local_legacy_scan_subtitle_detected, legacyModeLabel, detectedSummary)
            } else {
                stringResource(R.string.local_legacy_scan_subtitle_standard, legacyModeLabel)
            }
            row(legacyScanTitle, "legacy", "external", "ssd", "sd", "usb", "car", "storage") {
                SettingsRow(
                    icon = SfIcons.Storage,
                    title = legacyScanTitle,
                    subtitle = legacySubtitle,
                    onClick = {
                        val next = when (localLegacyScanMode) {
                            com.music.bitchord.data.settings.LocalLegacyScanMode.AUTO ->
                                com.music.bitchord.data.settings.LocalLegacyScanMode.ENABLED
                            com.music.bitchord.data.settings.LocalLegacyScanMode.ENABLED ->
                                com.music.bitchord.data.settings.LocalLegacyScanMode.DISABLED
                            com.music.bitchord.data.settings.LocalLegacyScanMode.DISABLED ->
                                com.music.bitchord.data.settings.LocalLegacyScanMode.AUTO
                        }
                        AppSettings.setLocalLegacyScanMode(next)
                    },
                )
            }
            val localLayoutTitle = stringResource(R.string.local_music_layout)
            row(localLayoutTitle, "local", "menu", "tabs", "pills", "hub", "layout") {
                Column {
                    SettingsRow(
                        icon = SfIcons.Tune,
                        title = localLayoutTitle,
                        subtitle = stringResource(R.string.local_music_layout_subtitle),
                    )
                    val layouts = listOf(
                        com.music.bitchord.data.settings.LocalMusicLayout.HUB,
                        com.music.bitchord.data.settings.LocalMusicLayout.TABS,
                    )
                    SegmentedControl(
                        options = listOf(
                            stringResource(R.string.local_music_layout_hub),
                            stringResource(R.string.local_music_layout_tabs),
                        ),
                        selectedIndex = layouts.indexOf(localMusicLayout).coerceAtLeast(0),
                        onSelect = { AppSettings.setLocalMusicLayout(layouts[it]) },
                        modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
            }
            val filterNonMusicAudioTitle = stringResource(R.string.filter_non_music_audio)
            val scrollStyleTitle = stringResource(R.string.library_scroll_style_title)
            row(scrollStyleTitle, "scroll", "bar", "alphabet", "index", "fast", "a-z") {
                Column {
                    SettingsRow(
                        icon = SfIcons.Tune,
                        title = scrollStyleTitle,
                        subtitle = stringResource(R.string.library_scroll_style_subtitle),
                    )
                    val styles = listOf(
                        com.music.bitchord.data.settings.LibraryScrollStyle.ALPHABET,
                        com.music.bitchord.data.settings.LibraryScrollStyle.SCROLL_BAR,
                    )
                    SegmentedControl(
                        options = listOf(
                            stringResource(R.string.library_scroll_style_alphabet),
                            stringResource(R.string.library_scroll_style_bar),
                        ),
                        selectedIndex = styles.indexOf(libraryScrollStyle).coerceAtLeast(0),
                        onSelect = { AppSettings.setLibraryScrollStyle(styles[it]) },
                        modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
            }
            val localIgnoreArticles by AppSettings.localIgnoreArticles.collectAsStateWithLifecycle()
            val ignoreArticlesTitle = stringResource(R.string.local_ignore_articles_title)
            row(ignoreArticlesTitle, "articles", "the", "a", "an", "sort", "alphabet", "local") {
                Column {
                    SettingsRow(
                        icon = SfIcons.Tune,
                        title = ignoreArticlesTitle,
                        subtitle = stringResource(R.string.local_ignore_articles_subtitle),
                    )
                    val modes = listOf(
                        com.music.bitchord.data.settings.LocalIgnoreArticles.OFF,
                        com.music.bitchord.data.settings.LocalIgnoreArticles.THE,
                        com.music.bitchord.data.settings.LocalIgnoreArticles.THE_A_AN,
                    )
                    SegmentedControl(
                        options = listOf(
                            stringResource(R.string.local_ignore_articles_off),
                            stringResource(R.string.local_ignore_articles_the),
                            stringResource(R.string.local_ignore_articles_all),
                        ),
                        selectedIndex = modes.indexOf(localIgnoreArticles).coerceAtLeast(0),
                        onSelect = { AppSettings.setLocalIgnoreArticles(modes[it]) },
                        modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
                    )
                }
            }
            row(filterNonMusicAudioTitle, "podcast", "recording", "voice") {
                SettingsRow(
                    icon = SfIcons.FilterAlt,
                    title = filterNonMusicAudioTitle,
                    subtitle = stringResource(R.string.filter_non_music_audio_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = filterNonMusicAudio,
                            onCheckedChange = AppSettings::setFilterNonMusicAudio,
                        )
                    },
                    onClick = { AppSettings.setFilterNonMusicAudio(!filterNonMusicAudio) },
                )
            }
            if (filterNonMusicAudio) {
                val minDurTitle = stringResource(R.string.local_min_duration_title)
                val minDurLabel = if (localMusicMinDurationSec == 0) {
                    stringResource(R.string.local_min_duration_off)
                } else {
                    stringResource(R.string.local_min_duration_seconds, localMusicMinDurationSec)
                }
                row(minDurTitle, "duration", "short", "tolerance", "seconds", "recording") {
                    SliderRow(
                        icon = SfIcons.Clock,
                        title = minDurTitle,
                        subtitle = minDurLabel,
                        value = if (localMusicMinDurationSec == 0) {
                            stringResource(R.string.local_min_duration_off)
                        } else {
                            "${localMusicMinDurationSec}s"
                        },
                        sliderValue = localMusicMinDurationSec.toFloat(),
                        onSliderValue = { AppSettings.setLocalMusicMinDurationSec(it.roundToInt()) },
                        valueRange = 0f..AppSettings.MAX_LOCAL_MIN_DURATION_SEC.toFloat(),
                        steps = (AppSettings.MAX_LOCAL_MIN_DURATION_SEC / AppSettings.LOCAL_MIN_DURATION_STEP_SEC) - 1,
                    )
                }
            }
            val respectNomediaTitle = stringResource(R.string.local_respect_nomedia_title)
            row(respectNomediaTitle, "nomedia", "hidden", "scan", "folder", "skip") {
                SettingsRow(
                    icon = SfIcons.Folder,
                    title = respectNomediaTitle,
                    subtitle = stringResource(R.string.local_respect_nomedia_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = localMusicRespectNomedia,
                            onCheckedChange = AppSettings::setLocalMusicRespectNomedia,
                        )
                    },
                    onClick = { AppSettings.setLocalMusicRespectNomedia(!localMusicRespectNomedia) },
                )
            }
            if (localMusicScanMode != com.music.bitchord.data.settings.LocalMusicScanMode.NOT_CONFIGURED) {
                val fullRescanTitle = stringResource(R.string.local_full_rescan)
                row(fullRescanTitle, "rescan", "refresh", "index", "local") {
                    SettingsRow(
                        icon = SfIcons.Cached,
                        title = fullRescanTitle,
                        subtitle = stringResource(R.string.local_refresh_index),
                        onClick = {
                            com.music.bitchord.data.LocalLibraryIndex.startScan(context, forceFull = true)
                        },
                    )
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    val allFilesIntent = remember(context) {
                        android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            android.net.Uri.parse("package:${context.packageName}"),
                        )
                    }
                    val canOpenAllFiles = remember(context) {
                        allFilesIntent.resolveActivity(context.packageManager) != null
                    }
                    if (canOpenAllFiles) {
                        val allFilesGranted = android.os.Environment.isExternalStorageManager()
                        val allFilesTitle = stringResource(R.string.local_all_files_access_title)
                        row(allFilesTitle, "all files", "storage", "permission", "tags", "local") {
                            SettingsRow(
                                icon = SfIcons.Folder,
                                title = allFilesTitle,
                                subtitle = stringResource(
                                    if (allFilesGranted) R.string.local_all_files_access_granted
                                    else R.string.local_all_files_access_not_granted,
                                ),
                                onClick = { runCatching { context.startActivity(allFilesIntent) } },
                            )
                        }
                    }
                }
                val ignoredLocalUris by AppSettings.localMusicIgnoredUris.collectAsStateWithLifecycle()
                if (ignoredLocalUris.isNotEmpty()) {
                    val restoreTitle = stringResource(R.string.local_restore_hidden_songs)
                    row(restoreTitle, "hidden", "ignored", "restore", "local") {
                        SettingsRow(
                            icon = SfIcons.Cached,
                            title = restoreTitle,
                            subtitle = stringResource(R.string.local_restore_hidden_subtitle, ignoredLocalUris.size),
                            onClick = {
                                backupScope.launch {
                                    com.music.bitchord.data.LocalLibraryIndex.restoreHiddenSongs(context)
                                    android.widget.Toast.makeText(
                                        context,
                                        R.string.local_hidden_songs_restored,
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                        )
                    }
                }
                val clearLocalTitle = stringResource(R.string.local_clear_library)
                val isClearingLocal by com.music.bitchord.data.LocalLibraryIndex.clearing.collectAsStateWithLifecycle()
                row(clearLocalTitle, "clear", "reset", "local", "library") {
                    SettingsRow(
                        icon = SfIcons.DeleteSweep,
                        title = if (isClearingLocal) stringResource(R.string.local_clearing_library) else clearLocalTitle,
                        subtitle = stringResource(R.string.local_clear_library_confirm_message),
                        onClick = { if (!isClearingLocal) onRequestClearLocalLibrary() },
                    )
                }
            }
        }

    }
}

@Composable
internal fun SettingsYourDataSection(
    prefs: SettingsPrefs,
    search: SettingsSearch,
    exportStatus: String?,
    importStatus: String?,
    resetStatsStatus: String?,
    onOpenReplay: () -> Unit,
    onDriveBackup: () -> Unit,
    onLaunchExport: () -> Unit,
    onRequestImport: () -> Unit,
    onRequestResetStats: () -> Unit,
) {
    with(prefs) {
        SearchableSettingsGroup(search, header = stringResource(R.string.your_data)) {
            val replayTitle = stringResource(R.string.replay)
            row(replayTitle, "stats", "history", "wrapped") {
                SettingsRow(
                    icon = SfIcons.BarChart,
                    title = replayTitle,
                    subtitle = stringResource(R.string.replay_subtitle),
                    onClick = onOpenReplay,
                )
            }
            val workOutGenresTitle = stringResource(R.string.work_out_genres)
            row(workOutGenresTitle, "genre", "replay") {
                SettingsRow(
                    icon = SfIcons.LocalOffer,
                    title = workOutGenresTitle,
                    subtitle = if (replayGenres) {
                        stringResource(R.string.replay_genres_enabled_subtitle)
                    } else {
                        stringResource(R.string.replay_genres_disabled_subtitle)
                    },
                    trailing = {
                        IosSwitch(
                            checked = replayGenres,
                            onCheckedChange = AppSettings::setReplayGenres,
                        )
                    },
                    onClick = { AppSettings.setReplayGenres(!replayGenres) },
                )
            }
            val exportDataTitle = stringResource(R.string.export_data)
            row(exportDataTitle, "backup") {
                SettingsRow(
                    icon = SfIcons.FileUpload,
                    title = exportDataTitle,
                    subtitle = exportStatus ?: stringResource(R.string.export_data_subtitle),
                    onClick = { onLaunchExport() },
                )
            }
            val importDataTitle = stringResource(R.string.import_data)
            row(importDataTitle, "backup", "restore") {
                SettingsRow(
                    icon = SfIcons.FileDownload,
                    title = importDataTitle,
                    subtitle = importStatus ?: stringResource(R.string.import_data_subtitle),
                    onClick = { onRequestImport() },
                )
            }
            val driveBackupTitle = stringResource(R.string.drive_backup_title)
            row(driveBackupTitle, "backup", "restore", "google", "drive", "cloud", "sync") {
                DriveBackupSettingsRow(title = driveBackupTitle, onClick = onDriveBackup)
            }
            val resetStatsTitle = stringResource(R.string.reset_listening_stats)
            row(resetStatsTitle, "reset", "clear", "delete", "replay", "stats", "history") {
                SettingsRow(
                    icon = SfIcons.DeleteSweep,
                    title = resetStatsTitle,
                    subtitle = resetStatsStatus ?: stringResource(R.string.reset_listening_stats_subtitle),
                    onClick = {
                        onRequestResetStats()
                    },
                )
            }
        }

    }
}

@Composable
internal fun SettingsDiagnosticsSection(
    search: SettingsSearch,
) {
    val context = LocalContext.current
    val exportTitle = stringResource(R.string.export_diagnostic_log)
    val reportError = stringResource(R.string.diagnostic_report_error)
    val diagnosticsScope = rememberCoroutineScope()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) diagnosticsScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use {
                        it.write(AppDiagnostics.report(context))
                    }
                }
            }
            if (result.isFailure) Toast.makeText(context, reportError, Toast.LENGTH_SHORT).show()
        }
    }
    SearchableSettingsGroup(search, header = stringResource(R.string.diagnostics)) {
        row(exportTitle, "crash", "logs", "usb", "dac", "feedback", "trace", "diagnostics") {
            SettingsRow(
                icon = SfIcons.Download,
                title = exportTitle,
                onClick = {
                    runCatching { export.launch("music-plus-diagnostics.txt") }
                        .onFailure { Toast.makeText(context, reportError, Toast.LENGTH_SHORT).show() }
                },
            )
        }
    }
}

@Composable
internal fun SettingsMiscSection(
    prefs: SettingsPrefs,
    search: SettingsSearch,
    localOnly: Boolean,
    onOpenChoice: (SettingsChoiceKind) -> Unit,
) {
    with(prefs) {
        SearchableSettingsGroup(search, header = stringResource(R.string.miscellaneous)) {
            val playNextOnSwipeTitle = stringResource(R.string.play_next_on_swipe)
            row(playNextOnSwipeTitle, "swipe", "queue") {
                SettingsRow(
                    icon = SfIcons.PlaylistPlay,
                    title = playNextOnSwipeTitle,
                    subtitle = if (swipeToPlayNext) {
                        stringResource(R.string.swipe_plays_next)
                    } else {
                        stringResource(R.string.swipe_adds_to_queue)
                    },
                    trailing = {
                        IosSwitch(
                            checked = swipeToPlayNext,
                            onCheckedChange = AppSettings::setSwipeToPlayNext,
                        )
                    },
                    onClick = { AppSettings.setSwipeToPlayNext(!swipeToPlayNext) },
                )
            }
            if (!localOnly) {
                val dontRepeatSongsTitle = stringResource(R.string.dont_repeat_songs)
                row(dontRepeatSongsTitle, "radio", "suggestions") {
                    SettingsRow(
                        icon = SfIcons.History,
                        title = dontRepeatSongsTitle,
                        subtitle = stringResource(R.string.dont_repeat_songs_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = dontRepeatSuggestions,
                                onCheckedChange = AppSettings::setDontRepeatSuggestions,
                            )
                        },
                        onClick = { AppSettings.setDontRepeatSuggestions(!dontRepeatSuggestions) },
                    )
                }
            }
            val stopMusicOnCloseTitle = stringResource(R.string.stop_music_on_close)
            row(stopMusicOnCloseTitle, "notification", "background") {
                SettingsRow(
                    icon = SfIcons.MusicOff,
                    title = stopMusicOnCloseTitle,
                    subtitle = stringResource(R.string.stop_music_on_close_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = stopOnTaskRemoved,
                            onCheckedChange = AppSettings::setStopOnTaskRemoved,
                        )
                    },
                    onClick = { AppSettings.setStopOnTaskRemoved(!stopOnTaskRemoved) },
                )
            }
            val hideStatusBarTitle = stringResource(R.string.hide_status_bar_in_player)
            row(hideStatusBarTitle, "status bar", "immersive", "fullscreen", "player") {
                SettingsRow(
                    icon = SfIcons.WebAssetOff,
                    title = hideStatusBarTitle,
                    subtitle = stringResource(R.string.hide_status_bar_in_player_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = hideStatusBarInPlayer,
                            onCheckedChange = AppSettings::setHideStatusBarInPlayer,
                        )
                    },
                    onClick = { AppSettings.setHideStatusBarInPlayer(!hideStatusBarInPlayer) },
                )
            }
            val showQueueHistoryTitle = stringResource(R.string.show_queue_history)
            row(showQueueHistoryTitle, "player", "queue", "history", "previously played") {
                SettingsRow(
                    icon = SfIcons.History,
                    title = showQueueHistoryTitle,
                    subtitle = stringResource(R.string.show_queue_history_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = showQueueHistory,
                            onCheckedChange = AppSettings::setShowQueueHistory,
                        )
                    },
                    onClick = { AppSettings.setShowQueueHistory(!showQueueHistory) },
                )
            }
            val hideSongStatusTitle = stringResource(R.string.hide_song_status)
            row(hideSongStatusTitle, "player", "playing from", "played by") {
                SettingsRow(
                    icon = SfIcons.VisibilityOff,
                    title = hideSongStatusTitle,
                    subtitle = stringResource(R.string.hide_song_status_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = hideSongStatus,
                            onCheckedChange = AppSettings::setHideSongStatus,
                        )
                    },
                    onClick = { AppSettings.setHideSongStatus(!hideSongStatus) },
                )
            }
            if (!localOnly) {
                val smartAlignmentTitle = stringResource(R.string.smart_version_alignment)
                row(smartAlignmentTitle, "alignment", "sync", "waveform", "video", "audio", "skit", "intro") {
                    SettingsRow(
                        icon = SfIcons.GraphicEq,
                        title = smartAlignmentTitle,
                        subtitle = stringResource(R.string.smart_version_alignment_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = smartVersionAlignment,
                                onCheckedChange = AppSettings::setSmartVersionAlignment,
                            )
                        },
                        onClick = { AppSettings.setSmartVersionAlignment(!smartVersionAlignment) },
                    )
                }
                val bestPartTitle = stringResource(R.string.show_best_part)
                row(bestPartTitle, "best part", "chorus", "skip", "replayed", "highlight") {
                    SettingsRow(
                        icon = SfIcons.MusicNote,
                        title = bestPartTitle,
                        subtitle = stringResource(R.string.show_best_part_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = bestPart,
                                onCheckedChange = AppSettings::setShowBestPart,
                            )
                        },
                        onClick = { AppSettings.setShowBestPart(!bestPart) },
                    )
                }
            }
            if (!localOnly) {
                val secureDnsTitle = stringResource(R.string.secure_dns)
                row(
                    secureDnsTitle,
                    "dns",
                    "doh",
                    "dns over https",
                    "secure dns",
                    "cloudflare",
                    "google",
                    "quad9",
                    "adguard",
                    "privacy",
                    "https",
                ) {
                    SettingsRow(
                        icon = SfIcons.Dns,
                        title = secureDnsTitle,
                        subtitle = secureDnsSummary(secureDnsMode, secureDnsCustomUrl),
                        trailing = { Chevron() },
                        onClick = { onOpenChoice(SettingsChoiceKind.SECURE_DNS) },
                    )
                }
            }
            val showNerdStatsTitle = stringResource(R.string.show_nerd_stats)
            row(showNerdStatsTitle, "debug", "bitrate", "codec") {
                SettingsRow(
                    icon = SfIcons.BarChart,
                    title = showNerdStatsTitle,
                    subtitle = stringResource(R.string.show_nerd_stats_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = nerdStats,
                            onCheckedChange = AppSettings::setShowNerdStats,
                        )
                    },
                    onClick = { AppSettings.setShowNerdStats(!nerdStats) },
                )
            }
        }

    }
}

@Composable
internal fun SettingsLanguageSection(
    search: SettingsSearch,
    onAppLanguage: () -> Unit,
) {
        SearchableSettingsGroup(search, header = stringResource(R.string.language)) {
            val appLanguageTitle = stringResource(R.string.app_language)
            row(appLanguageTitle, "locale", "translate") {
                val selectedLanguage = AppCompatDelegate.getApplicationLocales().get(0)?.toLanguageTag()
                    ?: Locale.getDefault().toLanguageTag()
                SettingsRow(
                    icon = SfIcons.Language,
                    title = appLanguageTitle,
                    subtitle = stringResource(languageDisplayNameRes(selectedLanguage)),
                    onClick = onAppLanguage,
                )
            }
        }

}

@Composable
internal fun SettingsDialogsHost(
    prefs: SettingsPrefs,
    dacAttached: Boolean,
    showLocalFolderPicker: Boolean,
    onDismissLocalFolderPicker: () -> Unit,
    confirmClearLocalLibrary: Boolean,
    onDismissClearLocalLibrary: () -> Unit,
    confirmClearSongCache: Boolean,
    onDismissClearSongCache: () -> Unit,
    confirmResetDacSettings: Boolean,
    onDismissResetDacSettings: () -> Unit,
    confirmImport: Boolean,
    onDismissImport: () -> Unit,
    onLaunchImportPicker: () -> Unit,
    confirmResetStats: Boolean,
    onDismissResetStats: () -> Unit,
    resetLocalHistoryChecked: Boolean,
    onResetLocalHistoryCheckedChange: (Boolean) -> Unit,
    onResetStatsDone: (String) -> Unit,
    showPerformanceWarning: Boolean,
    onDismissPerformanceWarning: () -> Unit,
    onLaunchBatterySettings: (Intent) -> Unit,
    showPerformanceConfirmation: Boolean,
    onDismissPerformanceConfirmation: () -> Unit,
    showListenBrainzTokenDialog: Boolean,
    onDismissListenBrainzTokenDialog: () -> Unit,
) {
    val context = LocalContext.current
    val backupScope = rememberCoroutineScope()
    with(prefs) {
        if (showLocalFolderPicker) {
            LocalFolderPickerDialog(
                initialMode = localMusicScanMode,
                initialFolders = localMusicFolders,
                initialExcludedFolders = localMusicExcludedFolders,
                onConfirm = { mode, folders, excluded ->
                    onDismissLocalFolderPicker()
                    AppSettings.setLocalMusicFolders(folders)
                    AppSettings.setLocalMusicExcludedFolders(excluded)
                    AppSettings.setLocalMusicScanMode(mode)
                    com.music.bitchord.data.LocalLibraryIndex.startScan(context, forceFull = false, restart = true)
                },
                onDismiss = { onDismissLocalFolderPicker() },
            )
        }

        if (confirmClearLocalLibrary) {
            val scheme = MaterialTheme.colorScheme
            AlertDialog(
                onDismissRequest = { onDismissClearLocalLibrary() },
                containerColor = scheme.surface,
                titleContentColor = scheme.onSurface,
                textContentColor = scheme.onSurfaceVariant,
                tonalElevation = 0.dp,
                title = { Text(stringResource(R.string.local_clear_library_confirm_title)) },
                text = { Text(stringResource(R.string.local_clear_library_confirm_message)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            onDismissClearLocalLibrary()
                            backupScope.launch {
                                com.music.bitchord.data.LocalLibraryIndex.clearLibrary(context)
                            }
                        },
                        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                            contentColor = com.music.bitchord.ui.theme.AccentRed,
                        ),
                    ) {
                        Text(stringResource(R.string.local_clear_library))
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { onDismissClearLocalLibrary() },
                        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                            contentColor = scheme.onSurface,
                        ),
                    ) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }

    // Everything in the Cached songs folder goes with it, so say so first.
    if (confirmClearSongCache) {
        AlertDialog(
            onDismissRequest = { onDismissClearSongCache() },
            title = { Text(stringResource(R.string.clear_song_cache_title)) },
            text = { Text(stringResource(R.string.clear_song_cache_warning)) },
            confirmButton = {
                TextButton(onClick = {
                    onDismissClearSongCache()
                    AudioCache.clear {
                        Toast.makeText(context, context.getString(R.string.song_cache_cleared), Toast.LENGTH_SHORT).show()
                    }
                }) {
                    Text(stringResource(R.string.clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { onDismissClearSongCache() }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (confirmResetDacSettings && dacAttached) {
        AlertDialog(
            onDismissRequest = { onDismissResetDacSettings() },
            title = { Text(stringResource(R.string.reset_dac_settings)) },
            text = { Text(stringResource(R.string.reset_dac_settings_warning)) },
            confirmButton = {
                TextButton(onClick = {
                    onDismissResetDacSettings()
                    BitPerfectOutput.resetSavedDacSettings(context)
                }) {
                    Text(stringResource(R.string.reset_dac_settings_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { onDismissResetDacSettings() }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    // Deleting also turns Automix off: left on, its next analysis pass would
    // simply download the model again.
    // Asked before the picker opens rather than after a file is chosen: the
    // thing being confirmed is that this device's own history is about to be
    // thrown away, and that is true whichever file gets picked.
    if (confirmImport) {
        AlertDialog(
            onDismissRequest = { onDismissImport() },
            title = { Text(stringResource(R.string.import_backup_title)) },
            text = {
                Text(stringResource(R.string.import_backup_warning))
            },
            confirmButton = {
                TextButton(onClick = {
                    onDismissImport()
                    onLaunchImportPicker()
                }) {
                    Text(stringResource(R.string.choose_file))
                }
            },
            dismissButton = {
                TextButton(onClick = { onDismissImport() }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (confirmResetStats) {
        val resetDoneMessage = stringResource(R.string.reset_listening_stats_done)
        AlertDialog(
            onDismissRequest = { onDismissResetStats() },
            title = { Text(stringResource(R.string.reset_listening_stats_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.reset_listening_stats_warning))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onResetLocalHistoryCheckedChange(!resetLocalHistoryChecked) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = resetLocalHistoryChecked,
                            onCheckedChange = { onResetLocalHistoryCheckedChange(it) },
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.reset_listening_stats_include_local),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val includeLocal = resetLocalHistoryChecked
                    onDismissResetStats()
                    backupScope.launch {
                        com.music.bitchord.data.stats.ListeningRecorder.resetSession()
                        com.music.bitchord.data.stats.ListeningStats.clearAll()
                        withContext(Dispatchers.IO) {
                            com.music.bitchord.data.backup.ReplaySync.clearSynced(context)
                            com.music.bitchord.data.stats.TimeOfDayTasteStore.clear(context)
                        }
                        if (includeLocal) {
                            com.music.bitchord.data.LocalPlayHistory.clear()
                        }
                        onResetStatsDone(resetDoneMessage)
                    }
                }) {
                    Text(
                        text = stringResource(R.string.reset_listening_stats_confirm),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { onDismissResetStats() }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showPerformanceWarning) {
        AlertDialog(
            onDismissRequest = { onDismissPerformanceWarning() },
            title = { Text(stringResource(R.string.high_performance_before_enabling)) },
            text = { Text(stringResource(R.string.high_performance_battery_warning)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDismissPerformanceWarning()
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        val settingsIntent = intent.takeIf {
                            it.resolveActivity(context.packageManager) != null
                        } ?: Intent(Settings.ACTION_SETTINGS)
                        onLaunchBatterySettings(settingsIntent)
                    },
                ) {
                    Text(stringResource(R.string.open_battery_settings))
                }
            },
            dismissButton = {
                TextButton(onClick = { onDismissPerformanceWarning() }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showPerformanceConfirmation) {
        AlertDialog(
            onDismissRequest = { onDismissPerformanceConfirmation() },
            title = { Text(stringResource(R.string.enable_high_performance_title)) },
            text = { Text(stringResource(R.string.enable_high_performance_confirmation)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDismissPerformanceConfirmation()
                        AppSettings.setHighPerformanceMode(true)
                    },
                ) {
                    Text(stringResource(R.string.enable))
                }
            },
            dismissButton = {
                TextButton(onClick = { onDismissPerformanceConfirmation() }) {
                    Text(stringResource(R.string.not_yet))
                }
            },
        )
    }

    if (showListenBrainzTokenDialog) {
        var tokenInput by remember { mutableStateOf(listenBrainzToken) }
        AlertDialog(
            onDismissRequest = { onDismissListenBrainzTokenDialog() },
            title = { Text(stringResource(R.string.listenbrainz_token)) },
            text = {
                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it },
                    label = { Text(stringResource(R.string.api_token)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    AppSettings.setListenBrainzToken(tokenInput.trim())
                    onDismissListenBrainzTokenDialog()
                }) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = { onDismissListenBrainzTokenDialog() }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    }
}

@Composable
private fun KeepScreenOnSettingsRow(title: String) {
    val mode by AppSettings.keepScreenOn.collectAsStateWithLifecycle()
    SettingsRow(
        icon = Icons.Rounded.LightMode,
        title = title,
        subtitle = stringResource(R.string.keep_screen_on_subtitle),
    )
    SegmentedControl(
        options = KeepScreenOnMode.entries.map { it.localizedLabel() },
        selectedIndex = KeepScreenOnMode.entries.indexOf(mode),
        onSelect = { AppSettings.setKeepScreenOn(KeepScreenOnMode.entries[it]) },
        modifier = Modifier.padding(start = ROW_INSET, end = ROW_INSET, bottom = 14.dp),
    )
}

@Composable
private fun KeepScreenOnMode.localizedLabel(): String = stringResource(
    when (this) {
        KeepScreenOnMode.OFF -> R.string.keep_screen_on_off
        KeepScreenOnMode.NOW_PLAYING -> R.string.keep_screen_on_now_playing
        KeepScreenOnMode.ALWAYS -> R.string.keep_screen_on_always
    },
)

