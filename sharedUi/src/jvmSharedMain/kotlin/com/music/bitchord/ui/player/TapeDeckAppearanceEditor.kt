package com.music.bitchord.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.TapeDeckAppearance
import com.music.bitchord.data.settings.ReelColorMode
import com.music.bitchord.data.settings.ReelCover
import com.music.bitchord.data.settings.ReelFinish
import com.music.bitchord.data.settings.TapeColor
import com.music.bitchord.sharedui.resources.*
import com.music.bitchord.ui.theme.rememberArtworkPlayerAnalysis
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The Tape Deck layout's appearance page: a live pair of reels on top, then the reel finish, what colours
 * the reels, and the tape colour. Laid out like [VinylAppearanceEditor].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TapeDeckAppearanceEditor(
    value: TapeDeckAppearance,
    onChange: (TapeDeckAppearance) -> Unit,
    artwork: String?,
    modifier: Modifier = Modifier,
    availableHeight: Dp? = null,
    bottomContentPadding: Dp = 0.dp,
) {
    val palette = rememberArtworkPlayerAnalysis(artwork).accent
    val activePalette = palette ?: MaterialTheme.colorScheme.primary
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    val backdropBase = Color(0xFF141417)
    val backdropTint = lerp(backdropBase, activePalette, 0.34f)
    val sample = remember(artwork) { Song("tape-deck-appearance-preview", "", "", artwork) }

    val showcase: @Composable (Modifier) -> Unit = { cardModifier ->
        Box(
            cardModifier
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(backdropTint, backdropBase)))
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(22.dp)),
        ) {
            TapeDeck(
                song = sample, artwork = artwork, trackKey = sample.videoId, palette = activePalette,
                spin = !reduceAnimation, shown = { 0.36f }, seeking = { false },
                modifier = Modifier.fillMaxSize().padding(10.dp), labelPlacement = null,
                coastOnPause = false, coverAlpha = { 1f }, mountTopInset = 0, maxDiscBottom = null,
                landscape = true, dropElevation = { 0f }, wholeTape = true, current = false,
                appearance = value, wholeOverride = true,
            )
        }
    }

    val section: @Composable (StringResource, @Composable () -> Unit) -> Unit = { title, content ->
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                stringResource(title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            content()
        }
    }

    val controls: @Composable (Int) -> Unit = { columns ->
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            section(Res.string.tape_deck_reel_finish) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ReelFinish.entries.chunked(columns).forEach { rowItems ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            rowItems.forEach { finish ->
                                FinishTile(
                                    label = stringResource(reelFinishLabel(finish)),
                                    selected = value.finish == finish,
                                    onClick = { onChange(value.copy(finish = finish)) },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    ReelFinishSwatch(value.copy(finish = finish), activePalette, Modifier.size(52.dp))
                                }
                            }
                            repeat(columns - rowItems.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            section(Res.string.tape_deck_album_cover) {
                VinylSegmentedBar(
                    options = ReelCover.entries.map { cover ->
                        stringResource(
                            when (cover) {
                                ReelCover.CENTER -> Res.string.tape_deck_cover_center
                                ReelCover.WHOLE_REEL -> Res.string.tape_deck_cover_whole_reel
                                ReelCover.FULL -> Res.string.tape_deck_cover_full
                            },
                        )
                    },
                    selectedIndex = value.cover.ordinal,
                    onSelect = { onChange(value.copy(cover = ReelCover.entries[it])) },
                )
            }
            section(Res.string.tape_deck_reel_color) {
                VinylSegmentedBar(
                    options = ReelColorMode.entries.map { mode ->
                        stringResource(
                            when (mode) {
                                ReelColorMode.NATURAL -> Res.string.tape_deck_color_natural
                                ReelColorMode.ALBUM -> Res.string.vinyl_album
                                ReelColorMode.CUSTOM -> Res.string.vinyl_custom
                            },
                        )
                    },
                    selectedIndex = value.colorMode.ordinal,
                    onSelect = { onChange(value.copy(colorMode = ReelColorMode.entries[it])) },
                )
                if (value.colorMode == ReelColorMode.CUSTOM) {
                    val swatches = remember(palette) {
                        listOfNotNull(
                            palette?.toArgb(),
                            0xFFC53C54.toInt(), 0xFFD39433.toInt(), 0xFF278170.toInt(),
                            0xFF33668D.toInt(), 0xFF704D99.toInt(), 0xFFE3D8BE.toInt(), 0xFF14161A.toInt(),
                        ).distinct()
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        swatches.forEach { color ->
                            VinylColorDot(
                                color = Color(color),
                                label = "#" + (color and 0xFFFFFF).toString(16).uppercase().padStart(6, '0'),
                                selected = value.customColor == color,
                                onClick = { onChange(value.copy(customColor = color)) },
                            )
                        }
                    }
                }
            }
            section(Res.string.tape_deck_tape_color) {
                VinylSegmentedBar(
                    options = TapeColor.entries.map { tape ->
                        stringResource(
                            when (tape) {
                                TapeColor.BROWN -> Res.string.tape_deck_tape_brown
                                TapeColor.BLACK -> Res.string.tape_deck_tape_black
                            },
                        )
                    },
                    selectedIndex = value.tape.ordinal,
                    onSelect = { onChange(value.copy(tape = TapeColor.entries[it])) },
                )
            }
        }
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val bounded = maxHeight != Dp.Infinity
        val height = if (bounded) maxHeight else availableHeight ?: 520.dp
        val width = maxWidth
        if (width >= 440.dp && width > height) {
            // Wide landscape: the preview stays put on the left; only the options scroll.
            Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                showcase(Modifier.weight(0.44f).fillMaxHeight())
                Column(Modifier.weight(0.56f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    controls(((width * 0.56f) / 98.dp).toInt().coerceIn(2, 5))
                    if (bottomContentPadding > 0.dp) Spacer(Modifier.height(bottomContentPadding))
                }
            }
        } else {
            val previewHeight = minOf(200.dp, (height * 0.34f).coerceAtLeast(130.dp), (height - 110.dp).coerceAtLeast(0.dp))
            Column(Modifier.fillMaxWidth().height(height), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                showcase(Modifier.fillMaxWidth().height(previewHeight))
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                    controls((width / 104.dp).toInt().coerceIn(3, 5))
                    if (bottomContentPadding > 0.dp) Spacer(Modifier.height(bottomContentPadding))
                }
            }
        }
    }
}

/** A selectable finish: a swatch over its name. Shared by the Tape Deck and Speaker appearance pages. */
@Composable
internal fun FinishTile(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    swatch: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            )
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                shape,
            )
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        swatch()
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

private fun reelFinishLabel(finish: ReelFinish): StringResource = when (finish) {
    ReelFinish.ALUMINUM -> Res.string.tape_deck_finish_aluminum
    ReelFinish.BLACK -> Res.string.tape_deck_finish_black
    ReelFinish.GOLD -> Res.string.tape_deck_finish_gold
    ReelFinish.CHROME -> Res.string.tape_deck_finish_chrome
    ReelFinish.SMOKED -> Res.string.tape_deck_finish_smoked
}
