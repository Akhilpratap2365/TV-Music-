package com.music.bitchord.wear.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/*
 * Where everything goes, worked out from the screen's outline by one spacing
 * rule: the same gap between any two controls and all the way round the cover.
 *
 * Plain numbers in dp, no Compose runtime, so it is tested off the watch
 * (WatchGeometryTest). Angles are in degrees clockwise from twelve o'clock.
 */

/** Between any two controls, and round the cover. */
const val GAP = 5f

/** Screen edge to the player's controls; the progress line runs in between. */
const val PLAYER_MARGIN = 12f

/** Screen edge to the controls of a page without that line. */
const val PAGE_MARGIN = 7f

/** Screen edge to the middle of the progress line. */
const val EDGE_LINE = 5f

const val COVER_CORNER = 10f
const val TILE_CORNER = 10f

/** The smallest cover still worth showing; past it the artist makes way. */
const val MIN_COVER = 30f

/** The thinnest a control may be, to be hit with a thumb. */
const val MIN_CONTROL = 36f

/** The button at the middle of the Controls page. */
const val CENTRE_BUTTON = 25f

private const val EDGE_TO_TEXT = 8.5f

/** A control's outline. */
@Immutable
sealed interface Form {
    /** Part of a ring. Its sides run parallel to the rays at [start] and [end], half a gap inside them. */
    data class Sector(val centre: Offset, val inner: Float, val outer: Float, val start: Float, val end: Float) : Form

    /** A rounded rectangle, less a circle of [cut] round [centre] when there is one. */
    data class Tile(
        val box: Rect,
        val topLeft: Float,
        val topRight: Float,
        val bottomRight: Float,
        val bottomLeft: Float,
        val centre: Offset = Offset.Zero,
        val cut: Float = 0f,
    ) : Form

    /** The band of a circle between two heights. */
    data class Slab(val centre: Offset, val radius: Float, val top: Float, val bottom: Float) : Form
}

/** A control: its outline, the box that holds it, and where its icon goes. */
@Immutable
data class ControlSlot(val form: Form, val bounds: Rect, val icon: Offset)

@Immutable
data class PlayerLayout(
    val cover: Offset,
    val coverRadius: Float,
    val round: Boolean,
    val titleTop: Float,
    val titleWidth: Float,
    val artistWidth: Float,
    val showArtist: Boolean,
    val previous: ControlSlot,
    val next: ControlSlot,
    /** Left to right. */
    val actions: List<ControlSlot>,
)

/**
 * The player. The text at the top is fitted first; whatever it takes, the cover
 * gives up evenly all round and the buttons grow into.
 */
fun playerLayout(
    width: Float,
    height: Float,
    shape: WatchShape,
    clock: Float,
    title: Float,
    artist: Float,
    actionCount: Int,
): PlayerLayout {
    val titleTop = EDGE_TO_TEXT + clock
    fun build(withArtist: Boolean) = when (shape) {
        WatchShape.Round -> roundPlayer(min(width, height), titleTop, title, artist, withArtist, actionCount)
        is WatchShape.Rect -> rectPlayer(width, height, shape.corner, titleTop, title, artist, withArtist, actionCount)
    }
    return build(true).takeIf { it.coverRadius >= MIN_COVER } ?: build(false)
}

private const val SIDE_FROM = 56f
private const val SIDE_TO = 124f

private fun roundPlayer(
    s: Float, titleTop: Float, title: Float, artist: Float, withArtist: Boolean, actionCount: Int,
): PlayerLayout {
    val r = s / 2f
    val centre = Offset(r, r)
    val outer = r - PLAYER_MARGIN
    val textBottom = titleTop + title + if (withArtist) artist else 0f
    val cover = min(outer - max(0.187f * s, MIN_CONTROL) - GAP, r - textBottom)
    val inner = cover + GAP
    fun ring(from: Float, to: Float) = sector(centre, inner, outer, from, to)

    // Clear of the progress line at the top of a line of text, and of the side
    // buttons, which lean outwards from the centre, at the foot of it.
    fun textWidth(top: Float, bottom: Float): Float {
        val chord = halfChord(r - EDGE_LINE - 4f, r - top - 5f)
        val arm = (r - bottom) * tan(SIDE_FROM.rad()) - GAP / 2f / cos(SIDE_FROM.rad())
        return 2f * min(chord, arm)
    }

    val step = (360f - 2f * SIDE_TO) / actionCount
    return PlayerLayout(
        cover = centre,
        coverRadius = cover,
        round = true,
        titleTop = titleTop,
        titleWidth = textWidth(titleTop, titleTop + title),
        artistWidth = textWidth(titleTop + title, titleTop + title + artist),
        showArtist = withArtist,
        previous = ring(360f - SIDE_TO, 360f - SIDE_FROM),
        next = ring(SIDE_FROM, SIDE_TO),
        // Clockwise runs right to left along the foot of the screen.
        actions = List(actionCount) { i -> ring(360f - SIDE_TO - (i + 1) * step, 360f - SIDE_TO - i * step) },
    )
}

private fun rectPlayer(
    w: Float, h: Float, corner: Float, titleTop: Float, title: Float, artist: Float, withArtist: Boolean, actionCount: Int,
): PlayerLayout {
    val textBottom = titleTop + title + if (withArtist) artist else 0f
    val foot = h - PLAYER_MARGIN
    val widest = (w - 2f * PLAYER_MARGIN - 2f * GAP - 2f * MIN_CONTROL) / 2f
    fun coverFor(bar: Float) = (foot - bar - GAP - textBottom - GAP) / 2f
    // A tall screen has height to spare once the cover is as wide as it can be:
    // the buttons under it take what they can of it.
    val least = max(0.19f * h, MIN_CONTROL)
    val bar = max(least, min(0.26f * h, foot - 2f * GAP - textBottom - 2f * widest))
    val cover = min(widest, coverFor(bar))
    val barTop = foot - bar
    val centre = Offset(w / 2f, barTop - GAP - cover)
    val outerCorner = (corner - PLAYER_MARGIN).coerceAtLeast(TILE_CORNER)

    val sideWidth = w / 2f - cover - GAP - PLAYER_MARGIN
    fun side(left: Float) = tile(Rect(left, centre.y - cover, left + sideWidth, centre.y + cover))
    val cell = (w - 2f * PLAYER_MARGIN - (actionCount - 1) * GAP) / actionCount
    return PlayerLayout(
        cover = centre,
        coverRadius = cover,
        round = false,
        titleTop = titleTop,
        titleWidth = w - 2f * (PLAYER_MARGIN + 6f),
        artistWidth = w - 2f * (PLAYER_MARGIN + 6f),
        showArtist = withArtist,
        previous = side(PLAYER_MARGIN),
        next = side(w - PLAYER_MARGIN - sideWidth),
        actions = List(actionCount) { i ->
            val left = PLAYER_MARGIN + i * (cell + GAP)
            tile(
                Rect(left, barTop, left + cell, foot),
                bottomLeft = if (i == 0) outerCorner else TILE_CORNER,
                bottomRight = if (i == actionCount - 1) outerCorner else TILE_CORNER,
            )
        },
    )
}

/** The Controls page: [count] (3 or 4) equal pieces round a button at the centre, in reading order. */
fun controlsLayout(width: Float, height: Float, shape: WatchShape, count: Int): List<ControlSlot> {
    val centre = Offset(width / 2f, height / 2f)
    val inner = CENTRE_BUTTON + GAP
    if (shape is WatchShape.Rect) {
        val midX = width / 2f
        val midY = height / 2f
        val outerCorner = (shape.corner - PAGE_MARGIN).coerceAtLeast(TILE_CORNER)
        val rows = if (count == 3) listOf(1, 2) else listOf(2, 2)
        return rows.flatMapIndexed { row, columns ->
            List(columns) { column ->
                val box = Rect(
                    left = if (column == 0) PAGE_MARGIN else midX + GAP / 2f,
                    top = if (row == 0) PAGE_MARGIN else midY + GAP / 2f,
                    right = if (column == columns - 1) width - PAGE_MARGIN else midX - GAP / 2f,
                    bottom = if (row == 0) midY - GAP / 2f else height - PAGE_MARGIN,
                )
                fun corner(outer: Boolean) = if (outer) outerCorner else TILE_CORNER
                val first = column == 0
                val last = column == columns - 1
                val slot = tile(
                    box,
                    topLeft = corner(row == 0 && first),
                    topRight = corner(row == 0 && last),
                    bottomRight = corner(row == 1 && last),
                    bottomLeft = corner(row == 1 && first),
                    centre = centre,
                    cut = inner,
                )
                // The wide one has the notch right under its middle.
                if (columns == 1) slot.copy(icon = Offset(midX, (PAGE_MARGIN + midY - inner) / 2f + 2f)) else slot
            }
        }
    }
    val r = min(width, height) / 2f
    val outer = r - PAGE_MARGIN
    val step = 360f / count
    // Four: top left, top right, bottom left, bottom right. Three: top, bottom left, bottom right.
    val starts = if (count == 3) listOf(300f, 180f, 60f) else listOf(270f, 0f, 180f, 90f)
    return starts.map { from ->
        val slot = sector(centre, inner, outer, from, from + step)
        slot.copy(icon = centre.towards(from + step / 2f, (inner + outer) / 2f + 1f))
    }
}

@Immutable
data class ListLayout(
    val top: Float,
    val bottom: Float,
    val rowHeight: Float,
    /** Wide enough for a row's content wherever the row comes to rest. */
    val contentWidth: Float,
    /** Back to the player, along the foot of the screen. */
    val button: ControlSlot?,
)

/** A list under a title [titleHeight] tall, in whole rows no shorter than [minRow]. */
fun listLayout(
    width: Float, height: Float, shape: WatchShape, titleHeight: Float, minRow: Float, withButton: Boolean,
): ListLayout {
    val round = shape == WatchShape.Round
    val r = min(width, height) / 2f
    val top = max(EDGE_TO_TEXT + titleHeight + GAP - 1f, if (round) 0.195f * height else 0f)
    val foot = height - PAGE_MARGIN
    val button = when {
        !withButton -> null
        round -> {
            val centre = Offset(r, r)
            val buttonTop = foot - 0.15f * height
            val half = halfChord(r - PAGE_MARGIN, buttonTop - r)
            ControlSlot(
                // Stopped just short of the circle's foot, where a slab has no width left.
                Form.Slab(centre, r - PAGE_MARGIN, buttonTop, foot - 0.5f),
                Rect(r - half, buttonTop, r + half, foot),
                Offset(r, buttonTop + (foot - buttonTop) * 0.44f),
            )
        }
        else -> {
            val corner = ((shape as WatchShape.Rect).corner - PAGE_MARGIN).coerceAtLeast(TILE_CORNER)
            tile(
                Rect(PAGE_MARGIN, foot - MIN_CONTROL, width - PAGE_MARGIN, foot),
                bottomRight = min(corner, MIN_CONTROL - TILE_CORNER),
                bottomLeft = min(corner, MIN_CONTROL - TILE_CORNER),
            )
        }
    }
    val bottom = when {
        button != null -> button.bounds.top - GAP
        round -> height - top
        // Short of where the corners would squeeze the last row.
        else -> foot - TILE_CORNER
    }
    val rows = floor((bottom - top + GAP) / (minRow + GAP)).toInt().coerceAtLeast(1)
    val rowHeight = (bottom - top + GAP) / rows - GAP
    val inset = (0 until rows).maxOf { i ->
        val y = top + i * (rowHeight + GAP)
        rowInset(width, height, shape, y, y + rowHeight)
    }
    return ListLayout(top, bottom, rowHeight, width - 2f * (inset + ROW_PADDING), button)
}

/** From the end of a row to what is in it. */
const val ROW_PADDING = 10f

/** How far in from the side of the screen a row between these heights has to start. */
fun rowInset(width: Float, height: Float, shape: WatchShape, top: Float, bottom: Float): Float {
    val corner = when (shape) {
        WatchShape.Round -> min(width, height) / 2f
        is WatchShape.Rect -> shape.corner
    } - PAGE_MARGIN
    if (corner <= 0f) return PAGE_MARGIN
    val above = PAGE_MARGIN + corner - top
    val below = bottom - (height - PAGE_MARGIN - corner)
    val into = max(0f, max(above, below))
    return PAGE_MARGIN + corner - halfChord(corner, into)
}

private fun sector(centre: Offset, inner: Float, outer: Float, from: Float, to: Float): ControlSlot {
    val form = Form.Sector(centre, inner, outer, from, to)
    val points = buildList {
        for (radius in listOf(inner, outer)) {
            val lean = form.lean(radius, GAP / 2f)
            add(centre.towards(from + lean, radius))
            add(centre.towards(to - lean, radius))
            // Where the arc itself reaches furthest up, right, down or left.
            for (k in 0..7) (k * 90f).let { if (it > from + lean && it < to - lean) add(centre.towards(it, radius)) }
        }
    }
    val bounds = Rect(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
    return ControlSlot(form, bounds, centre.towards((from + to) / 2f, (inner + outer) / 2f))
}

private fun tile(
    box: Rect,
    topLeft: Float = TILE_CORNER,
    topRight: Float = TILE_CORNER,
    bottomRight: Float = TILE_CORNER,
    bottomLeft: Float = TILE_CORNER,
    centre: Offset = Offset.Zero,
    cut: Float = 0f,
) = ControlSlot(Form.Tile(box, topLeft, topRight, bottomRight, bottomLeft, centre, cut), box, box.center)

/** How many degrees inside its ray a side held [offset] away from it crosses [radius]. */
fun Form.Sector.lean(radius: Float, offset: Float): Float =
    (asin((offset / radius).coerceIn(0f, 1f)) * 180f / PI.toFloat())

fun Offset.towards(angle: Float, distance: Float) =
    Offset(x + distance * sin(angle.rad()), y - distance * cos(angle.rad()))

/** Half the width of a circle of [radius] at [distance] from its centre. */
fun halfChord(radius: Float, distance: Float): Float =
    sqrt(max(0f, radius * radius - abs(distance) * abs(distance)))

private fun Float.rad() = this * PI.toFloat() / 180f
