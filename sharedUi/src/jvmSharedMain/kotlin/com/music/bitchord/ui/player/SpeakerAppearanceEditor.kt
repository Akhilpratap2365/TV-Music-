package com.music.bitchord.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.settings.SpeakerAppearance
import com.music.bitchord.data.settings.SpeakerColorMode
import com.music.bitchord.data.settings.SpeakerConeFinish
import com.music.bitchord.sharedui.resources.*
import com.music.bitchord.ui.theme.rememberArtworkPlayerAnalysis
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The Speaker layout's appearance page: a live speaker on top, then the cone finish and what colours the speaker.
 * Laid out like [TapeDeckAppearanceEditor]; [extra] is shown after the options
 * (the host's "Show the whole speaker" and "Move with the music" switches).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeakerAppearanceEditor(
    value: SpeakerAppearance,
    onChange: (SpeakerAppearance) -> Unit,
    artwork: String?,
    modifier: Modifier = Modifier,
    availableHeight: Dp? = null,
    bottomContentPadding: Dp = 0.dp,
    extra: @Composable () -> Unit = {},
) {
    val palette = rememberArtworkPlayerAnalysis(artwork).accent
    val activePalette = palette ?: MaterialTheme.colorScheme.primary
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    val backdropBase = Color(0xFF141417)
    val backdropTint = lerp(backdropBase, activePalette, 0.30f)

    val showcase: @Composable (Modifier) -> Unit = { cardModifier ->
        Box(
            cardModifier
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(backdropTint, backdropBase)))
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(22.dp)),
        ) {
            SpeakerDriver(
                artwork = artwork, trackKey = "speaker-appearance-preview", palette = activePalette,
                spin = !reduceAnimation, modifier = Modifier.fillMaxSize().padding(10.dp), labelPlacement = null,
                coverAlpha = { 1f }, mountTopInset = 0, maxDiscBottom = null, landscape = false,
                dropElevation = { 0f }, whole = true, current = false, appearance = value, centered = true,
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

    val controls: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            section(Res.string.speaker_cone_finish) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SpeakerConeFinish.entries.forEach { finish ->
                        FinishTile(
                            label = stringResource(speakerFinishLabel(finish)),
                            selected = value.finish == finish,
                            onClick = { onChange(value.copy(finish = finish)) },
                            modifier = Modifier.weight(1f),
                        ) {
                            SpeakerFinishSwatch(value.copy(finish = finish), activePalette, Modifier.size(52.dp))
                        }
                    }
                }
            }
            section(Res.string.speaker_color) {
                VinylSegmentedBar(
                    options = SpeakerColorMode.entries.map { mode ->
                        stringResource(
                            when (mode) {
                                SpeakerColorMode.GRAPHITE -> Res.string.speaker_color_graphite
                                SpeakerColorMode.ALBUM -> Res.string.vinyl_album
                                SpeakerColorMode.CUSTOM -> Res.string.vinyl_custom
                            },
                        )
                    },
                    selectedIndex = value.colorMode.ordinal,
                    onSelect = { onChange(value.copy(colorMode = SpeakerColorMode.entries[it])) },
                )
                if (value.colorMode == SpeakerColorMode.CUSTOM) {
                    val swatches = remember(palette) {
                        listOfNotNull(
                            palette?.toArgb(),
                            0xFF4B4E6D.toInt(), 0xFF2E3A4F.toInt(), 0xFF5B3A4A.toInt(),
                            0xFF2F4A3E.toInt(), 0xFF6B5B3A.toInt(), 0xFFB9BBC6.toInt(), 0xFF14161A.toInt(),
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
            extra()
        }
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val bounded = maxHeight != Dp.Infinity
        val height = if (bounded) maxHeight else availableHeight ?: 520.dp
        val width = maxWidth
        if (width >= 520.dp && width > height) {
            // Wide landscape: the preview stays put on the left; only the options scroll.
            Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                showcase(Modifier.weight(0.44f).fillMaxHeight())
                Column(Modifier.weight(0.56f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    controls()
                    if (bottomContentPadding > 0.dp) Spacer(Modifier.height(bottomContentPadding))
                }
            }
        } else {
            val previewHeight = minOf(220.dp, (height * 0.36f).coerceAtLeast(140.dp))
            Column(Modifier.fillMaxWidth().height(height), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                showcase(Modifier.fillMaxWidth().height(previewHeight))
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                    controls()
                    if (bottomContentPadding > 0.dp) Spacer(Modifier.height(bottomContentPadding))
                }
            }
        }
    }
}

private fun speakerFinishLabel(finish: SpeakerConeFinish): StringResource = when (finish) {
    SpeakerConeFinish.PAPER -> Res.string.speaker_finish_paper
    SpeakerConeFinish.WOVEN -> Res.string.speaker_finish_woven
    SpeakerConeFinish.ALUMINUM -> Res.string.tape_deck_finish_aluminum
}
