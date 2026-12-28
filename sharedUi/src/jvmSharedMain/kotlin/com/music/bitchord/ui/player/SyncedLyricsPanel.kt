package com.music.bitchord.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.playback.PlaybackPosition

/**
 * [LyricsPanel] for a screen in another module — the Android TV app's — that
 * only holds a [PlaybackPosition]: builds the lyric playhead from it, so the
 * internal playhead type never has to leave this module.
 */
@Composable
fun SyncedLyricsPanel(
    lines: List<LyricLine>,
    trackKey: String,
    position: PlaybackPosition,
    looking: Boolean,
    isPlaying: Boolean,
    onSeekToLine: (Long) -> Unit,
    /** Romanized or translated lines drawn small underneath each primary line. */
    subLines: List<LyricLine>? = null,
    /** See [LyricsPanel]'s own: the sung line held mid-panel, not at its top. */
    centerFocus: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val perSongOffsets by PlayerSettings.perSongLyricsOffsets.collectAsStateWithLifecycle()
    val globalOffset by PlayerSettings.lyricsOffsetMs.collectAsStateWithLifecycle()
    val effectiveOffset = effectiveLyricsOffsetMs(globalOffset, perSongOffsets[trackKey] ?: 0)
    LyricsPanel(
        lines = lines,
        subLines = subLines,
        trackKey = trackKey,
        playhead = rememberLyricPlayhead(position, trackKey),
        looking = looking,
        isPlaying = isPlaying,
        onSeekToLine = { lineTimeMs -> onSeekToLine(adjustedLyricsSeekTarget(lineTimeMs, effectiveOffset)) },
        controlsOpen = true,
        onRevealControls = {},
        onHideControls = {},
        centerFocus = centerFocus,
        tvOptimized = true,
        modifier = modifier,
    )
}
