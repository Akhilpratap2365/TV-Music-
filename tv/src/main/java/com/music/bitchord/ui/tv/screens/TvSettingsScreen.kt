package com.music.bitchord.ui.tv.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import com.music.bitchord.playback.AudioCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.media3.session.MediaController
import com.music.bitchord.BuildConfig
import com.music.bitchord.data.AppUpdateChecker
import com.music.bitchord.data.model.AutoplayMode
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.AudioQuality
import com.music.bitchord.data.settings.AutomixPerformanceMode
import com.music.bitchord.data.settings.OutputPcmMode
import com.music.bitchord.playback.AudioOutputStatus
import com.music.bitchord.data.settings.ReplayGainMode
import com.music.bitchord.data.settings.TvLyricsMode
import com.music.bitchord.data.settings.TvMusicSource
import com.music.bitchord.data.settings.TvSettings
import com.music.bitchord.data.settings.effectiveTvLyricsMode
import com.music.bitchord.data.settings.nextTvLyricsStyle
import com.music.bitchord.data.settings.tvLyricsStyleLabel
import com.music.bitchord.data.settings.tvPlayerLayoutSummary
import com.music.bitchord.playback.refreshAutoplayMode
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.tv.TvAppMark
import com.music.bitchord.ui.tv.components.ProvideTvComfortScrolling
import com.music.bitchord.ui.tv.components.TvChromePinned
import com.music.bitchord.ui.tv.components.TvListHeader
import com.music.bitchord.ui.tv.components.TvListRow
import com.music.bitchord.ui.tv.dialogs.TvAboutDialog
import com.music.bitchord.ui.tv.dialogs.TvEqualizerDialog
import com.music.bitchord.ui.tv.dialogs.TvLyricsSourcesDialog
import com.music.bitchord.ui.tv.dialogs.TvPlayerLayoutDialog
import com.music.bitchord.ui.tv.dialogs.TvRefreshRateDialog
import com.music.bitchord.ui.tv.dialogs.TvReplayGainDialog
import com.music.bitchord.ui.tv.dialogs.TvPhoneRemoteDialog
import com.music.bitchord.ui.tv.dialogs.TvScrobbleDialog
import com.music.bitchord.ui.tv.dialogs.buildVersionLabel
import com.music.bitchord.ui.tv.dialogs.replayGainSummary
import com.music.bitchord.data.settings.TvPlayerStyle
import com.music.bitchord.ui.tv.dialogs.TvThemeDialog
import com.music.bitchord.ui.tv.dialogs.TvUpdateDialog
import com.music.bitchord.ui.tv.display.TvRefreshRateController
import com.music.bitchord.ui.tv.personalization.AppThemeOption
import com.music.bitchord.ui.tv.theme.TvDimensions
import com.music.bitchord.ui.tv.theme.TvGlass
import com.music.bitchord.ui.tv.theme.TvType

// Discord Rich Presence is hidden on TV for now; TvDiscordDialog is kept for when it returns.
private enum class SettingsSheet { Theme, RefreshRate, Equalizer, ReplayGain, PlayerLayout, PhoneRemote, Scrobbling, LyricsSources, Update, About }

private const val DefaultBlurb = "Personal Edition — playback, sound and display preferences for TV Music+ on this TV."

/**
 * Settings, as tvOS lays it out: the app on the left with a plain description of
 * whatever row has focus, the grouped rows on the right. Values are written out
 * ("On", "6 s") and change in place on select; rows that need a choice open one.
 */
@Composable
fun TvSettingsScreen(
    viewModel: MainViewModel,
    mediaController: MediaController? = null,
    onOpenAccount: () -> Unit,
    onOpenAppleMusicAccount: () -> Unit = {},
    onOpenSpotifyAccount: () -> Unit = {},
    onRunSetupAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TvChromePinned()
    val signedIn by viewModel.signedIn.collectAsState()
    val account by viewModel.account.collectAsState()
    val musicSource by TvSettings.tvMusicSource.collectAsState()
    val appleToken by TvSettings.appleMusicUserToken.collectAsState()
    val spotifyToken by AppSettings.spotifySpdcToken.collectAsState()

    val automix by AppSettings.smartFadeEnabled.collectAsState()
    val automixMode by AppSettings.automixPerformanceMode.collectAsState()
    val crossfade by AppSettings.crossfadeSeconds.collectAsState()
    val autoplay by AppSettings.autoplay.collectAsState()
    val autoplayMode by AppSettings.autoplayMode.collectAsState()
    val skipSilence by AppSettings.skipSilence.collectAsState()
    val audioQuality by AppSettings.audioQualityWifi.collectAsState()
    val outputPcmMode by AppSettings.outputPcmMode.collectAsState()
    val outputStatus by AudioOutputStatus.current.collectAsState()
    val dolbyAtmos by AppSettings.dolbyAtmos.collectAsState()
    val eqEnabled by AppSettings.equalizerEnabled.collectAsState()
    val spatial by AppSettings.spatialAudio.collectAsState()
    val loudness by AppSettings.loudnessNormalization.collectAsState()
    val replayGainMode by AppSettings.replayGainMode.collectAsState()
    val replayGainPreamp by AppSettings.replayGainPreampDb.collectAsState()
    val syncedLyrics by AppSettings.syncedLyrics.collectAsState()
    val lyricsStyle by AppSettings.lyricsStyle.collectAsState()
    val autoTranslateLyrics by AppSettings.autoTranslateLyrics.collectAsState()
    val autoRomanizeLyrics by AppSettings.autoRomanizeLyrics.collectAsState()
    val swapTranslatedLyrics by AppSettings.swapTranslatedLyrics.collectAsState()
    val lyricsSources by AppSettings.lyricsSources.collectAsState()
    val canvas by AppSettings.animatedCanvas.collectAsState()
    val lyricsCanvas by TvSettings.tvLyricsCanvasEnabled.collectAsState()
    val nerdStats by AppSettings.showNerdStats.collectAsState()
    val themeId by TvSettings.tvTheme.collectAsState()
    val playerStyle by TvSettings.tvPlayerStyle.collectAsState()
    val playerLayout by TvSettings.tvPlayerLayout.collectAsState()
    val playerLayoutRandom by TvSettings.tvPlayerLayoutRandom.collectAsState()
    val explicitLyricsMode by TvSettings.tvLyricsMode.collectAsState()
    val vinylFullDisc by TvSettings.tvVinylFullDisc.collectAsState()
    val tapeDeckWholeReels by TvSettings.tvTapeDeckWholeReels.collectAsState()
    val tapeDeckReelsLevel by TvSettings.tvTapeDeckReelsLevel.collectAsState()
    val speakerFull by TvSettings.tvSpeakerFull.collectAsState()
    val uiScale by TvSettings.tvUiScale.collectAsState()
    val refreshRate by TvRefreshRateController.preference.collectAsState()
    val reduceMotion by AppSettings.reduceAnimation.collectAsState()
    val reduceTransparency by AppSettings.reduceDynamicBlur.collectAsState()

    var blurb by remember { mutableStateOf(DefaultBlurb) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cacheStatus by remember { mutableStateOf("Tap to clear") }
    var sheet by remember { mutableStateOf<SettingsSheet?>(null) }
    val update by AppUpdateChecker.available.collectAsState()

    Row(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(top = TvDimensions.ContentTop),
    ) {
        Column(
            modifier = Modifier
                .weight(0.42f)
                .fillMaxHeight()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            TvAppMark(size = 120.dp)
            Spacer(modifier = Modifier.height(22.dp))
            AnimatedContent(
                targetState = blurb,
                transitionSpec = { fadeIn().togetherWith(fadeOut()) },
                label = "settingsBlurb",
            ) { text ->
                Text(
                    text = text,
                    style = TvType.Callout,
                    color = TvGlass.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 272.dp),
                )
            }
        }

        val settingsListState = rememberLazyListState()
        val fadeSettingsTop by remember { derivedStateOf { settingsListState.canScrollBackward } }
        ProvideTvComfortScrolling(top = 24.dp, bottom = 52.dp) {
        LazyColumn(
            state = settingsListState,
            modifier = Modifier
                .weight(0.58f)
                .fillMaxHeight()
                .graphicsLayer {
                    compositingStrategy = if (fadeSettingsTop) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                }
                .drawWithContent {
                    drawContent()
                    if (fadeSettingsTop) {
                        val frac = (22.dp.toPx() / size.height.coerceAtLeast(1f)).coerceAtMost(0.10f)
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Transparent,
                                frac to Color.Black,
                                1f to Color.Black,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    }
                },
            contentPadding = PaddingValues(end = TvDimensions.SafeMarginHorizontal, bottom = 38.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            item { TvListHeader("Music Source & Accounts") }
            item {
                TvListRow(
                    title = "Active Music Service",
                    value = musicSource.label,
                    onFocused = { blurb = "Switch exclusively between YouTube Music, Apple Music, and Spotify. Only one service is active at a time." },
                    onClick = { TvSettings.toggleTvMusicSource() },
                )
            }
            item {
                TvListRow(
                    title = "YouTube Music",
                    value = if (signedIn) account?.name ?: "Signed In" else "Sign In",
                    onFocused = { blurb = "Your YouTube Music library, playlists and recommendations come from this account." },
                    onClick = onOpenAccount,
                )
            }
            item {
                TvListRow(
                    title = "Apple Music",
                    value = if (appleToken.isNotBlank()) "Connected" else "Sign In",
                    onFocused = { blurb = "Connect your Apple Music account to load your personal playlists, favorites, and library." },
                    onClick = onOpenAppleMusicAccount,
                )
            }
            item {
                TvListRow(
                    title = "Spotify",
                    value = if (spotifyToken.isNotBlank()) "Connected" else "Sign In",
                    onFocused = { blurb = "Connect your Spotify account to load your playlists, Liked Songs, recently played, and suggestions." },
                    onClick = onOpenSpotifyAccount,
                )
            }

            item { TvListHeader("Playback") }
            item {
                TvListRow(
                    title = "Automix",
                    value = onOff(automix),
                    onFocused = { blurb = "Blends one song into the next, matched to their tempo." },
                    onClick = { AppSettings.setSmartFadeEnabled(!automix) },
                )
            }
            item {
                TvListRow(
                    title = "Crossfade",
                    value = if (crossfade > 0) "$crossfade s" else "Off",
                    onFocused = { blurb = "Fades each song out as the next one fades in. Select to change the length." },
                    onClick = {
                        AppSettings.setCrossfadeSeconds(
                            when (crossfade) {
                                0 -> 3
                                3 -> 6
                                6 -> 10
                                else -> 0
                            },
                        )
                    },
                )
            }
            item {
                TvListRow(
                    title = "Automix Engine",
                    value = when (automixMode) {
                        AutomixPerformanceMode.EFFICIENT -> "Efficient"
                        AutomixPerformanceMode.BALANCED -> "Balanced"
                        AutomixPerformanceMode.PERFORMANCE -> "Performance"
                    },
                    onFocused = { blurb = "Controls CPU threads for Automix beat and vocal analysis. Automatically syncs with your phone when connected." },
                    onClick = {
                        val entries = AutomixPerformanceMode.entries
                        val next = entries[(entries.indexOf(automixMode) + 1) % entries.size]
                        AppSettings.setAutomixPerformanceMode(next)
                    },
                )
            }
            item {
                TvListRow(
                    title = "Autoplay",
                    value = onOff(autoplay),
                    onFocused = { blurb = "When the queue ends, keeps playing music similar to what you were listening to." },
                    onClick = { AppSettings.setAutoplay(!autoplay) },
                )
            }
            item {
                TvListRow(
                    title = "Autoplay Algorithm",
                    value = if (autoplayMode == AutoplayMode.FAMILIAR) "Familiar" else "Discovery",
                    onFocused = { blurb = "Familiar favors artists and tracks you already love. Discovery branches out to fresh similar music." },
                    onClick = {
                        val next = if (autoplayMode == AutoplayMode.FAMILIAR) {
                            AutoplayMode.DISCOVERY
                        } else {
                            AutoplayMode.FAMILIAR
                        }
                        AppSettings.setAutoplayMode(next)
                        mediaController?.refreshAutoplayMode()
                    },
                )
            }
            item {
                TvListRow(
                    title = "Skip Silence",
                    value = onOff(skipSilence),
                    onFocused = { blurb = "Skips over silent stretches at the start and end of songs." },
                    onClick = { AppSettings.setSkipSilence(!skipSilence) },
                )
            }

            item { TvListHeader("Sound") }
            item {
                TvListRow(
                    title = "Audio Quality",
                    value = if (audioQuality == AudioQuality.LOSSLESS) "Hi-Res Lossless" else audioQuality.label,
                    onFocused = { blurb = "${audioQuality.detail}. Select to cycle Low, Medium, High, or Lossless (Hi-Res when supported by the active source)." },
                    onClick = {
                        val entries = AudioQuality.entries
                        val next = entries[(entries.indexOf(audioQuality) + 1) % entries.size]
                        AppSettings.setAudioQualityWifi(next)
                        AppSettings.setAudioQualityCellular(next)
                    },
                )
            }
            item {
                val activePcm = outputStatus.actualEncoding?.let { AudioOutputStatus.encodingLabel(outputStatus) }
                TvListRow(
                    title = "Output Engine",
                    value = outputPcmMode.label,
                    onFocused = {
                        blurb = buildString {
                            append("Matches phone's PCM output engine (Auto, 16-bit PCM, or 32-bit float).")
                            if (!activePcm.isNullOrBlank()) {
                                append(" Active output: ")
                                append(activePcm)
                                outputStatus.actualSampleRateHz?.let { append(" · ${it / 1000.0} kHz") }
                                append(".")
                            }
                        }
                    },
                    onClick = {
                        val entries = OutputPcmMode.entries
                        val next = entries[(entries.indexOf(outputPcmMode) + 1) % entries.size]
                        AppSettings.setOutputPcmMode(next)
                    },
                )
            }
            item {
                TvListRow(
                    title = "Dolby Atmos",
                    value = onOff(dolbyAtmos),
                    onFocused = { blurb = "Requests Dolby Atmos (E-AC-3 JOC) streams when available from a compatible source. Standard YouTube Music streams remain stereo." },
                    onClick = { AppSettings.setDolbyAtmos(!dolbyAtmos) },
                )
            }
            item {
                TvListRow(
                    title = "Equalizer",
                    value = onOff(eqEnabled),
                    onFocused = { blurb = "Shape the sound with presets or seven bands of your own." },
                    onClick = { sheet = SettingsSheet.Equalizer },
                )
            }
            item {
                TvListRow(
                    title = "Spatial Audio",
                    value = onOff(spatial),
                    onFocused = { blurb = "Expands stereo music into a wider soundstage. Automatically bypassed for Dolby Atmos." },
                    onClick = { AppSettings.setSpatialAudio(!spatial) },
                )
            }
            item {
                TvListRow(
                    title = "Sound Check",
                    value = onOff(loudness),
                    onFocused = { blurb = "Plays every song at the same perceived loudness." },
                    onClick = { AppSettings.setLoudnessNormalization(!loudness) },
                )
            }
            item {
                TvListRow(
                    title = "ReplayGain",
                    value = replayGainSummary(replayGainMode, replayGainPreamp),
                    onFocused = { blurb = "Balances track or album loudness using embedded ReplayGain tags and preamp." },
                    onClick = { sheet = SettingsSheet.ReplayGain },
                )
            }

            item { TvListHeader("Now Playing") }
            item {
                TvListRow(
                    title = "Player Layout",
                    value = tvPlayerLayoutSummary(
                        playerLayout,
                        vinylFullDisc,
                        tapeDeckWholeReels,
                        tapeDeckReelsLevel,
                        speakerFull,
                        isRandom = playerLayoutRandom,
                    ),
                    onFocused = { blurb = "Choose Default, Vinyl, Poster, Tape deck, Speaker, or Random (changes every song) for Now Playing." },
                    onClick = { sheet = SettingsSheet.PlayerLayout },
                )
            }
            item {
                val effectiveLyrics = effectiveTvLyricsMode(playerLayout, explicitLyricsMode)
                TvListRow(
                    title = "Lyrics Display",
                    value = effectiveLyrics.label,
                    onFocused = { blurb = "Switch right-side lyrics between Normal scrolling and large Interactive lyrics on any layout." },
                    onClick = {
                        TvSettings.setTvLyricsMode(
                            if (effectiveLyrics == TvLyricsMode.NORMAL) TvLyricsMode.INTERACTIVE else TvLyricsMode.NORMAL,
                        )
                    },
                )
            }
            item {
                TvListRow(
                    title = "Lyrics Style",
                    value = tvLyricsStyleLabel(lyricsStyle),
                    onFocused = { blurb = "Choose the highlight effect for Normal scrolling lyrics: Rise & Glow, Wave, Word Lift, or Plain." },
                    onClick = { AppSettings.setLyricsStyle(nextTvLyricsStyle(lyricsStyle, 1)) },
                )
            }
            item {
                TvListRow(
                    title = "Auto-Translate Lyrics",
                    value = onOff(autoTranslateLyrics),
                    onFocused = { blurb = "Automatically translates foreign-language lyrics when a song loads." },
                    onClick = { AppSettings.setAutoTranslateLyrics(!autoTranslateLyrics) },
                )
            }
            item {
                TvListRow(
                    title = "Auto-Romanize Lyrics",
                    value = onOff(autoRomanizeLyrics),
                    onFocused = { blurb = "Automatically shows romanized pronunciation for non-Latin lyrics." },
                    onClick = { AppSettings.setAutoRomanizeLyrics(!autoRomanizeLyrics) },
                )
            }
            item {
                TvListRow(
                    title = "Swap Translated Lyrics",
                    value = onOff(swapTranslatedLyrics),
                    onFocused = { blurb = "Shows translated or romanized lyrics large as the main text with the original smaller underneath." },
                    onClick = { AppSettings.setSwapTranslatedLyrics(!swapTranslatedLyrics) },
                )
            }
            item {
                TvListRow(
                    title = "Synced Lyrics",
                    value = onOff(syncedLyrics),
                    onFocused = { blurb = "Lyrics that follow along with the song, line by line." },
                    onClick = { AppSettings.setSyncedLyrics(!syncedLyrics) },
                )
            }
            item {
                TvListRow(
                    title = "Lyrics Sources",
                    value = "${lyricsSources.size} On",
                    onFocused = { blurb = "Choose which lyric databases to ask, and in what order." },
                    onClick = { sheet = SettingsSheet.LyricsSources },
                )
            }
            item {
                TvListRow(
                    title = "Motion Artwork",
                    value = onOff(canvas),
                    onFocused = { blurb = "Plays a song's looping video artwork behind the player, when it has one." },
                    onClick = { AppSettings.setAnimatedCanvas(!canvas) },
                )
            }
            item {
                TvListRow(
                    title = "Motion Artwork in Lyrics",
                    value = onOff(lyricsCanvas),
                    onFocused = { blurb = "Keeps the video artwork playing behind full-screen lyrics." },
                    onClick = { TvSettings.setTvLyricsCanvasEnabled(!lyricsCanvas) },
                )
            }
            item {
                TvListRow(
                    title = "Stats for Nerds",
                    value = onOff(nerdStats),
                    onFocused = { blurb = "Shows the codec, bitrate and sample rate of what's playing." },
                    onClick = { AppSettings.setShowNerdStats(!nerdStats) },
                )
            }

            item { TvListHeader("Display") }
            item {
                TvListRow(
                    title = "Appearance",
                    value = AppThemeOption.fromId(themeId).title,
                    onFocused = { blurb = "The background behind TV Music+'s pages." },
                    onClick = { sheet = SettingsSheet.Theme },
                )
            }
            item {
                TvListRow(
                    title = "Player Background",
                    value = playerStyle.label,
                    onFocused = { blurb = "What Now Playing shows behind the song: the artwork's colours, or AMOLED's pure black." },
                    onClick = {
                        val styles = TvPlayerStyle.entries
                        TvSettings.setTvPlayerStyle(styles[(playerStyle.ordinal + 1) % styles.size])
                    },
                )
            }
            item {
                TvListRow(
                    title = "Interface Size",
                    value = "${(uiScale * 100).toInt()}%",
                    onFocused = { blurb = "Makes everything larger or smaller. Select to step through sizes." },
                    onClick = {
                        val steps = listOf(0.8f, 0.9f, 1f, 1.1f, 1.2f, 1.3f)
                        val next = steps.firstOrNull { it > uiScale + 0.01f } ?: steps.first()
                        TvSettings.setTvUiScale(next)
                    },
                )
            }
            item {
                TvListRow(
                    title = "Refresh Rate",
                    value = refreshRate.label.substringBefore(" ("),
                    onFocused = { blurb = "How often the screen redraws while you browse." },
                    onClick = { sheet = SettingsSheet.RefreshRate },
                )
            }
            item {
                TvListRow(
                    title = "Reduce Motion",
                    value = onOff(reduceMotion),
                    onFocused = { blurb = "Calms the moving background and other decorative animation." },
                    onClick = { AppSettings.setReduceAnimation(!reduceMotion) },
                )
            }
            item {
                TvListRow(
                    title = "Reduce Transparency",
                    value = onOff(reduceTransparency),
                    onFocused = { blurb = "Replaces blurred backgrounds with solid ones. Helps on slower TVs." },
                    onClick = { AppSettings.setReduceDynamicBlur(!reduceTransparency) },
                )
            }

            item { TvListHeader("Connections") }
            item {
                TvListRow(
                    title = "Phone Remote (Pair Phone)",
                    value = "QR Code",
                    onFocused = { blurb = "Scan a QR code with your phone camera (no app needed) to control playback and search on this TV." },
                    onClick = { sheet = SettingsSheet.PhoneRemote },
                )
            }
            item {
                TvListRow(
                    title = "ListenBrainz",
                    onFocused = { blurb = "Connect your ListenBrainz account directly with a User Token or phone QR code." },
                    onClick = { sheet = SettingsSheet.Scrobbling },
                )
            }

            item { TvListHeader("General") }
            item {
                TvListRow(
                    title = "Clear Cache",
                    value = cacheStatus,
                    onFocused = { blurb = "Clears cached audio streams, artwork thumbnails, and temporary files to free up storage on your TV." },
                    onClick = {
                        if (cacheStatus == "Clearing…") return@TvListRow
                        cacheStatus = "Clearing…"
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                runCatching { AudioCache.clear() }
                                runCatching {
                                    val loader = SingletonImageLoader.get(context)
                                    loader.memoryCache?.clear()
                                    loader.diskCache?.clear()
                                }
                                runCatching {
                                    context.cacheDir?.listFiles()?.forEach { it.deleteRecursively() }
                                }
                                runCatching {
                                    context.externalCacheDir?.listFiles()?.forEach { it.deleteRecursively() }
                                }
                            }
                            cacheStatus = "Cleared"
                        }
                    },
                )
            }
            if (update != null) {
                item {
                    TvListRow(
                        title = "Software Update",
                        value = "${update?.version.orEmpty()} Available",
                        onFocused = { blurb = "Download and install the new version of TV Music+ for TV." },
                        onClick = { sheet = SettingsSheet.Update },
                    )
                }
            }
            item {
                TvListRow(
                    title = "Set Up Again",
                    onFocused = { blurb = "Go through the first-time setup again." },
                    onClick = onRunSetupAgain,
                )
            }
            item {
                TvListRow(
                    title = "About",
                    value = buildVersionLabel(BuildConfig.VERSION_NAME, BuildConfig.BUILD_NUMBER),
                    onFocused = { blurb = DefaultBlurb },
                    onClick = { sheet = SettingsSheet.About },
                )
            }
        }
        }
    }

    when (sheet) {
        SettingsSheet.Theme -> TvThemeDialog(onDismiss = { sheet = null })
        SettingsSheet.RefreshRate -> TvRefreshRateDialog(onDismiss = { sheet = null })
        SettingsSheet.Equalizer -> TvEqualizerDialog(onDismiss = { sheet = null })
        SettingsSheet.ReplayGain -> TvReplayGainDialog(onDismiss = { sheet = null })
        SettingsSheet.PlayerLayout -> TvPlayerLayoutDialog(onDismiss = { sheet = null })
        SettingsSheet.PhoneRemote -> TvPhoneRemoteDialog(onDismiss = { sheet = null })
        SettingsSheet.Scrobbling -> TvScrobbleDialog(onDismiss = { sheet = null })
        SettingsSheet.LyricsSources -> TvLyricsSourcesDialog(onDismiss = { sheet = null })
        SettingsSheet.Update -> update?.let { TvUpdateDialog(update = it, onDismiss = { sheet = null }) }
        SettingsSheet.About -> TvAboutDialog(onDismiss = { sheet = null })
        null -> Unit
    }
}

private fun onOff(value: Boolean) = if (value) "On" else "Off"
