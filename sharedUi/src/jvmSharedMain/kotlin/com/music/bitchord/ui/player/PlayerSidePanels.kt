package com.music.bitchord.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.lyrics.LyricsSource
import com.music.bitchord.data.model.QueueEntryIdentity
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.PlaybackPosition
import com.music.bitchord.sharedui.resources.*
import com.music.bitchord.ui.LyricsProviderState
import com.music.bitchord.ui.haptics.rememberHaptics
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import org.jetbrains.compose.resources.stringResource

// The player's lyrics and queue, standing on their own outside it: what a
// window shows in a column beside the page, the way Apple Music's sidebar
// does, while the player itself stays closed. The same pieces the landscape
// player lays out in its right-hand pane, so a line lights, a row drags and a
// translation arrives exactly as they do in there.

/**
 * The lyric sheet with its provider line and its romanization and translation
 * toggles — the landscape player's lyrics pane, without the player around it.
 *
 * [position] is read only by the panel itself, for the same reason the player
 * passes it down as an object: a tick recomposes the lines, not this.
 */
@Composable
fun LyricsSidePanel(
    song: Song,
    isPlaying: Boolean,
    position: PlaybackPosition,
    lyrics: List<LyricLine>?,
    lyricsSource: LyricsSource?,
    lyricsProviderStates: Map<LyricsSource, LyricsProviderState>,
    onSelectLyricsProvider: (LyricsSource) -> Unit,
    lyricsUnavailable: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    val perSongOffsets by PlayerSettings.perSongLyricsOffsets.collectAsStateWithLifecycle()
    val globalLyricsOffset by PlayerSettings.lyricsOffsetMs.collectAsStateWithLifecycle()
    val lyricsOffsetMs = effectiveLyricsOffsetMs(globalLyricsOffset, perSongOffsets[song.videoId] ?: 0)
    val lyricsPlayhead = rememberLyricPlayhead(position, song.videoId)
    val seekToLyric: (Long) -> Unit = { lineTimeMs ->
        onSeek(adjustedLyricsSeekTarget(lineTimeMs, lyricsOffsetMs))
    }
    val lyricsLoadingText = LYRICS_LOADING_SENTINEL
    val lyricsTranslation = rememberLyricsTranslation(
        trackId = song.videoId,
        lyrics = lyrics,
        lyricsSource = lyricsSource,
        lyricsUnavailable = lyricsUnavailable,
        loadingText = lyricsLoadingText,
        haptics = haptics,
    )
    // The provider drawer frosts this column, not the page beside it.
    val haze = remember { HazeState() }
    var showLyricsProviders by remember { mutableStateOf(false) }

    Box(modifier) {
        Box(Modifier.fillMaxSize().hazeSource(haze)) {
            LandscapeLyricsPane(
                hasLyrics = lyricsTranslation.displayedLyrics.isNotEmpty(),
                placeholder = if (lyricsUnavailable) {
                    stringResource(Res.string.lyrics_not_available)
                } else {
                    lyricsLoadingText
                },
                status = lyricsTranslation.status,
                onStatusClick = { showLyricsProviders = true },
                romanizationToggle = {
                    RomanizationToggleButton(
                        state = lyricsTranslation.romanizationState,
                        showingRomanization = lyricsTranslation.showingRomanization,
                        enabled = !lyrics.isNullOrEmpty(),
                        onClick = lyricsTranslation.toggleRomanization,
                    )
                },
                translationToggle = {
                    TranslationToggleButton(
                        state = lyricsTranslation.translationState,
                        showingTranslation = lyricsTranslation.showingTranslation,
                        enabled = !lyrics.isNullOrEmpty(),
                        onClick = lyricsTranslation.toggleTranslation,
                    )
                },
            ) { panelModifier ->
                LyricsTranslationMotion(
                    trigger = lyricsTranslation.transition,
                    reduceMotion = lyricsTranslation.reduceMotion,
                    modifier = panelModifier,
                ) { particleProgress ->
                    // Controls always open, as in the landscape player: there
                    // is no transport hidden behind these lines for a tap to
                    // bring back.
                    LyricsPanel(
                        lines = lyricsTranslation.primaryLines,
                        subLines = lyricsTranslation.subLines,
                        trackKey = song.videoId,
                        playhead = lyricsPlayhead,
                        looking = !lyricsUnavailable,
                        isPlaying = isPlaying && position.advancing,
                        onSeekToLine = seekToLyric,
                        controlsOpen = true,
                        onRevealControls = {},
                        onHideControls = {},
                        translationProgress = particleProgress,
                        centerFocus = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        if (showLyricsProviders) {
            LyricsProviderSheet(
                hazeState = haze,
                currentSource = lyricsSource,
                states = lyricsProviderStates,
                onSelect = onSelectLyricsProvider,
                onDismiss = { showLyricsProviders = false },
            )
        }
    }
}

/** The live queue — the player's own, rows, drag and all — without the player. */
@Composable
fun QueueSidePanel(
    queue: List<Song>,
    queueIndex: Int,
    autoplayEnabled: Boolean,
    onJumpTo: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    onClearAppend: (() -> Unit)? = null,
    onSongMenu: (Int, Song) -> Unit = { _, _ -> },
    onSwipeToQueue: (suspend (Int, Song) -> Boolean)? = null,
    undoNotice: @Composable (HazeState) -> Unit = {},
    onBulkAction: (suspend (List<Song>, QueueBulkAction) -> Boolean)? = null,
    onRemoveEntries: (suspend (List<QueueEntryIdentity>) -> Boolean)? = null,
    onAddAllToPlaylist: ((List<Song>) -> Unit)? = null,
    queueSelectTarget: Pair<Int, Song>? = null,
    onConsumeQueueSelect: () -> Unit = {},
    onDragActiveChange: (Boolean) -> Unit = {},
    autoplayMode: com.music.bitchord.data.model.AutoplayMode = com.music.bitchord.data.model.AutoplayMode.FAMILIAR,
    onAutoplayModeChange: ((com.music.bitchord.data.model.AutoplayMode) -> Unit)? = null,
) {
    val selectionEnabled = onBulkAction != null || onRemoveEntries != null
    val selection = if (selectionEnabled) remember { QueueSelectionState() } else null
    val showHistory by PlayerSettings.showQueueHistory.collectAsStateWithLifecycle()
    LaunchedEffect(queueSelectTarget, selectionEnabled) {
        val target = queueSelectTarget ?: return@LaunchedEffect
        if (selection != null) {
            val rows = splitQueue(queue, queueIndex, showHistory).rows
            selection.startWithEntry(rows, target.first, target.second)
        }
        onConsumeQueueSelect()
    }
    InlineQueue(
        queue = queue,
        currentIndex = queueIndex,
        autoplayEnabled = autoplayEnabled,
        autoplayMode = autoplayMode,
        onAutoplayModeChange = onAutoplayModeChange,
        controlsLocked = rememberControlsLocked(),
        hazeState = remember { HazeState() },
        onJumpTo = onJumpTo,
        onRemove = onRemove,
        onMove = onMove,
        onClear = onClear,
        onClearAppend = onClearAppend,
        onSongMenu = onSongMenu,
        onSwipeToQueue = onSwipeToQueue,
        undoNotice = undoNotice,
        selection = selection,
        onBulkAction = onBulkAction ?: { _, _ -> false },
        onRemoveSelected = onRemoveEntries ?: { false },
        onAddAllToPlaylist = onAddAllToPlaylist,
        onDragActiveChange = onDragActiveChange,
        modifier = modifier,
    )
}
