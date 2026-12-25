package com.music.bitchord.wear.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.CurvedLayout
import androidx.wear.compose.foundation.CurvedTextStyle
import androidx.wear.compose.foundation.basicCurvedText
import androidx.wear.compose.foundation.requestFocusOnHierarchyActive
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.foundation.rotary.rotaryScrollable
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.music.bitchord.wear.R
import com.music.bitchord.wear.data.PhoneOutput
import com.music.bitchord.wear.data.Queue
import com.music.bitchord.wear.data.QueueRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filter
import kotlin.math.max
import kotlin.math.min

/** Where a list's rows are and how they follow the screen, for the rows to draw themselves by. */
@Stable
private class RowFrame(
    val list: LazyListState,
    val layout: ListLayout,
    val width: Float,
    val height: Float,
    val shape: WatchShape,
    val density: Float,
) {
    /** The top of the row [key] on the screen, in dp, or null when it is not laid out. */
    fun topOf(key: Any): Float? =
        list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.let { layout.top + it.offset / density }

    /**
     * The part of the row [key] that shows, top and bottom on the screen in dp,
     * or null when none does. Read while drawing, so that scrolling rebuilds
     * nothing.
     */
    fun visible(key: Any): ClosedFloatingPointRange<Float>? {
        val y = topOf(key) ?: return null
        val top = max(y, layout.top)
        val bottom = min(y + layout.rowHeight, layout.bottom)
        return if (bottom - top > 1f) top..bottom else null
    }

    /** How much of the row shows, 0 to 1: its content fades as it slides under the title or the button. */
    fun shown(key: Any): Float {
        val band = visible(key) ?: return 0f
        val part = (band.endInclusive - band.start) / layout.rowHeight
        return ((part - 0.4f) / 0.6f).coerceIn(0f, 1f)
    }

    fun inset(band: ClosedFloatingPointRange<Float>) =
        rowInset(width, height, shape, band.start, band.endInclusive)

    fun form(band: ClosedFloatingPointRange<Float>): Form = when (shape) {
        WatchShape.Round ->
            Form.Slab(Offset(width / 2f, height / 2f), width / 2f - PAGE_MARGIN, band.start, band.endInclusive)
        is WatchShape.Rect -> {
            val inset = inset(band)
            Form.Tile(
                Rect(inset, band.start, width - inset, band.endInclusive),
                TILE_CORNER, TILE_CORNER, TILE_CORNER, TILE_CORNER,
            )
        }
    }
}

/**
 * A title along the top, whole rows that reach out to the curve of the screen
 * under it, and, with [onPlayer], a button back to the player along the foot.
 */
@Composable
private fun ListPage(
    title: String,
    list: LazyListState,
    onPlayer: (() -> Unit)?,
    hint: String? = null,
    content: LazyListScope.(RowFrame) -> Unit,
) {
    val shape = LocalWatchShape.current
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val titleHeight = with(density) { WearType.page.lineHeight.toDp() }
        val minRow = with(density) { WearType.row.lineHeight.toDp() + WearType.rowSub.lineHeight.toDp() } + 3.dp
        val layout = remember(maxWidth, maxHeight, shape, titleHeight, minRow, onPlayer != null) {
            listLayout(maxWidth.value, maxHeight.value, shape, titleHeight.value, minRow.value, onPlayer != null)
        }
        val frame = remember(list, layout, density) {
            RowFrame(list, layout, maxWidth.value, maxHeight.value, shape, density.density)
        }
        PageTitle(title)

        val area = Modifier
            .offset(y = layout.top.dp)
            .fillMaxWidth()
            .height((layout.bottom - layout.top).dp)
        if (hint != null) {
            Box(area, contentAlignment = Alignment.Center) {
                Text(hint, style = WearType.body, color = RowSubText, textAlign = TextAlign.Center)
            }
        } else {
            val settle = rememberSnapFlingBehavior(list, SnapPosition.Start)
            val focus = remember { FocusRequester() }
            SettleOnRow(list)
            LazyColumn(
                state = list,
                modifier = area
                    .requestFocusOnHierarchyActive()
                    .rotaryScrollable(RotaryScrollableDefaults.behavior(list, settle), focus),
                verticalArrangement = Arrangement.spacedBy(GAP.dp),
                flingBehavior = settle,
            ) { content(frame) }
        }

        if (layout.button != null && onPlayer != null) {
            CurvedButton(
                slot = layout.button,
                icon = R.drawable.ic_music_note,
                label = stringResource(R.string.back_to_player),
                iconSize = 18.dp,
                onClick = onPlayer,
            )
        }
    }
}

/** A finger's fling settles by itself; the crown stops wherever it is let go, so this finishes for it. */
@Composable
private fun SettleOnRow(list: LazyListState) {
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.filter { !it }.collect {
            delay(SETTLE_MS)
            val offset = list.firstVisibleItemScrollOffset
            val row = list.layoutInfo.visibleItemsInfo.firstOrNull() ?: return@collect
            if (offset == 0 || list.isScrollInProgress) return@collect
            try {
                list.animateScrollToItem(row.index + if (offset > row.size / 2) 1 else 0)
            } catch (taken: CancellationException) {
                // Scrolled again meanwhile, which is fine; leaving the page is not ours to stop.
                currentCoroutineContext().ensureActive()
            }
        }
    }
}

private const val SETTLE_MS = 150L

@Composable
private fun BoxScope.PageTitle(text: String) {
    val style = WearType.page.copy(color = Color.White)
    if (LocalWatchShape.current == WatchShape.Round) {
        CurvedLayout(Modifier.fillMaxSize().padding(8.dp)) { basicCurvedText(text, CurvedTextStyle(style)) }
    } else {
        Text(
            text,
            style = style,
            maxLines = 1,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp)
                .semantics { heading() },
        )
    }
}

/**
 * The queue. Text first, thumbnails a beat later — see PhoneLink.applyQueue —
 * and asked for again whenever the playing track changes, so the list is never
 * the one from two songs ago.
 *
 * It opens on the song that is playing, with what has been played after what is
 * still to come: nothing sits above the first row, so a swipe down there goes
 * back to the player.
 */
@Composable
fun QueueScreen(
    queue: Queue?,
    playingId: String?,
    onRequest: () -> Unit,
    onPlay: (Int) -> Unit,
    onPlayer: () -> Unit,
) {
    LaunchedEffect(playingId) { onRequest() }
    // Another song: back to the top, where it now is.
    val list = remember(queue?.mediaId, queue?.currentIndex) { LazyListState() }
    val (past, ahead) = remember(queue) {
        queue?.rows.orEmpty().partition { it.index < (queue?.currentIndex ?: 0) }
    }

    ListPage(
        title = stringResource(R.string.up_next),
        list = list,
        onPlayer = onPlayer,
        hint = when {
            queue == null -> stringResource(R.string.loading)
            queue.rows.isEmpty() -> stringResource(R.string.queue_empty)
            else -> null
        },
    ) { frame ->
        items(ahead, key = { it.index }) { row ->
            QueueCell(frame, row, isCurrent = row.index == queue?.currentIndex, isPast = false) { onPlay(row.index) }
        }
        if (past.isNotEmpty()) {
            item(key = PLAYED) {
                Box(Modifier.fillMaxWidth().height(frame.layout.rowHeight.dp), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.played),
                        style = WearType.row,
                        color = RowSubText,
                        modifier = Modifier
                            .graphicsLayer { alpha = frame.shown(PLAYED) }
                            .semantics { heading() },
                    )
                }
            }
            items(past, key = { it.index }) { row ->
                QueueCell(frame, row, isCurrent = false, isPast = true) { onPlay(row.index) }
            }
        }
    }
}

private const val PLAYED = "played"

@Composable
private fun QueueCell(frame: RowFrame, row: QueueRow, isCurrent: Boolean, isPast: Boolean, onClick: () -> Unit) {
    val ink = LocalInk.current
    Cell(frame, key = row.index, onClick = onClick, dimmed = isPast, chosen = isCurrent) {
        Box(
            Modifier
                .size(ART)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.White.copy(alpha = 0.08f)),
        ) {
            row.art?.let {
                Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(ART))
            }
        }
        Spacer(Modifier.width(7.dp))
        Lines(
            title = row.title,
            detail = row.artist,
            titleColor = if (isCurrent) ink else RowText,
            detailColor = if (isCurrent) ink.copy(alpha = InkAlpha.SECONDARY) else RowSubText,
        )
    }
}

private val ART = 26.dp

@Composable
private fun RowScope.Lines(title: String, detail: String, titleColor: Color, detailColor: Color) {
    Column(Modifier.weight(1f)) {
        Text(title, style = WearType.row, color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(detail, style = WearType.rowSub, color = detailColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A row, its ends cut to the screen wherever it is: its outline is redrawn for
 * the height it has reached and its content slid across to match, neither of
 * which lays anything out again. [chosen] is the one that is playing.
 */
@Composable
private fun Cell(
    frame: RowFrame,
    key: Any,
    onClick: () -> Unit,
    dimmed: Boolean = false,
    chosen: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val ink = LocalInk.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val painter = remember { FormPainter() }
    val path = remember { Path() }
    Box(
        Modifier
            .fillMaxWidth()
            .height(frame.layout.rowHeight.dp)
            .drawBehind {
                val y = frame.topOf(key) ?: return@drawBehind
                val band = frame.visible(key) ?: return@drawBehind
                painter.path(frame.form(band), frame.density, Offset(0f, y), path)
                val alpha = when {
                    pressed -> 0.32f
                    chosen -> InkAlpha.FILL_PRESSED
                    dimmed -> 0.05f
                    else -> 0.09f
                }
                drawPath(path, ink, alpha = alpha)
            }
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics { if (chosen) selected = true },
    ) {
        Row(
            Modifier
                .width(frame.layout.contentWidth.dp)
                .fillMaxHeight()
                .graphicsLayer {
                    val band = frame.visible(key)
                    translationX = if (band == null) 0f else (frame.inset(band) + ROW_PADDING) * frame.density
                    alpha = frame.shown(key) * if (dimmed) 0.5f else 1f
                },
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/**
 * Where the music plays: this watch, or any output the phone has. Picking the
 * watch hands the queue over from the phone; picking a phone output while the
 * watch plays hands it back, through that output.
 */
@Composable
fun OutputScreen(
    outputs: List<PhoneOutput>?,
    onWatch: Boolean,
    colors: List<Color>,
    onRequest: () -> Unit,
    onPlayOnWatch: () -> Unit,
    onPlayOnPhone: (PhoneOutput) -> Unit,
) {
    LaunchedEffect(Unit) { onRequest() }
    val list = rememberLazyListState()
    ScreenScaffold {
        MeshBackground(colors, dim = { LIST_DIM })
        ListPage(stringResource(R.string.output), list, onPlayer = null) { frame ->
            item(key = WATCH) {
                OutputCell(
                    frame = frame,
                    key = WATCH,
                    icon = R.drawable.ic_watch,
                    label = stringResource(R.string.this_watch),
                    detail = stringResource(R.string.watch_speaker),
                    chosen = onWatch,
                    onClick = onPlayOnWatch,
                )
            }
            if (outputs == null) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().height(frame.layout.rowHeight.dp), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.loading), style = WearType.body, color = RowSubText)
                    }
                }
            } else {
                items(outputs, key = { "out-${it.id}" }) { output ->
                    OutputCell(
                        frame = frame,
                        key = "out-${output.id}",
                        icon = when (output.kind) {
                            "PHONE" -> R.drawable.ic_speaker
                            "WIRED", "BLUETOOTH", "USB" -> R.drawable.ic_headphones
                            else -> R.drawable.ic_phone
                        },
                        label = outputLabel(output),
                        detail = stringResource(R.string.on_phone_output),
                        chosen = output.active && !onWatch,
                        onClick = { onPlayOnPhone(output) },
                    )
                }
            }
        }
    }
}

private const val WATCH = "watch"

@Composable
private fun outputLabel(output: PhoneOutput): String = output.name.takeIf(String::isNotBlank) ?: stringResource(
    when (output.kind) {
        "PHONE" -> R.string.phone_speaker
        "WIRED" -> R.string.wired_headphones
        "USB" -> R.string.usb_audio
        "HDMI" -> R.string.hdmi
        else -> R.string.other_output
    },
)

@Composable
private fun OutputCell(
    frame: RowFrame,
    key: Any,
    @DrawableRes icon: Int,
    label: String,
    detail: String,
    chosen: Boolean,
    onClick: () -> Unit,
) {
    val ink = LocalInk.current
    Cell(frame, key, onClick = onClick, chosen = chosen) {
        Box(
            Modifier
                .size(ART)
                .clip(CircleShape)
                .background(if (chosen) ink else ink.copy(alpha = InkAlpha.FILL)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(if (chosen) R.drawable.ic_check else icon),
                contentDescription = null,
                tint = if (chosen) Color.Black else ink,
                modifier = Modifier.size(15.dp),
            )
        }
        Spacer(Modifier.width(7.dp))
        Lines(label, detail, titleColor = if (chosen) ink else RowText, detailColor = RowSubText)
    }
}
