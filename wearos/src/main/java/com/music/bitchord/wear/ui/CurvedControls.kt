package com.music.bitchord.wear.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Icon
import kotlin.math.max

/** How far the corners of a curved control are rounded. */
private const val SOFT = 4f

/**
 * Draws a [Form]'s outline with its corners rounded: the shape is built [SOFT]
 * smaller all round, then grown back by a round-cornered stroke. Holds its
 * scratch objects, so a list can redraw its rows while it scrolls.
 */
class FormPainter {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL_AND_STROKE
        strokeJoin = android.graphics.Paint.Join.ROUND
    }
    private val sharp = Path()

    /** [form] in pixels, into [into], moved so that [origin] (in dp) is at zero. */
    fun path(form: Form, density: Float, origin: Offset, into: Path = Path()): Path {
        sharp.reset()
        into.reset()
        fun x(v: Float) = (v - origin.x) * density
        fun y(v: Float) = (v - origin.y) * density
        fun circle(c: Offset, r: Float) = Rect(x(c.x - r), y(c.y - r), x(c.x + r), y(c.y + r))
        when (form) {
            is Form.Sector -> {
                val inner = form.inner + SOFT
                val outer = form.outer - SOFT
                val leanIn = form.lean(inner, GAP / 2f + SOFT)
                val leanOut = form.lean(outer, GAP / 2f + SOFT)
                val sweep = form.end - form.start
                // Path angles start at three o'clock, these at twelve.
                sharp.arcTo(circle(form.centre, outer), form.start + leanOut - 90f, sweep - 2 * leanOut, true)
                sharp.arcTo(circle(form.centre, inner), form.end - leanIn - 90f, -(sweep - 2 * leanIn), false)
                sharp.close()
            }
            is Form.Tile -> {
                fun corner(r: Float) = androidx.compose.ui.geometry.CornerRadius(max(0f, r - SOFT) * density)
                sharp.addRoundRect(
                    RoundRect(
                        Rect(
                            x(form.box.left + SOFT), y(form.box.top + SOFT),
                            x(form.box.right - SOFT), y(form.box.bottom - SOFT),
                        ),
                        corner(form.topLeft), corner(form.topRight), corner(form.bottomRight), corner(form.bottomLeft),
                    ),
                )
                if (form.cut > 0f) {
                    val hole = Path().apply { addOval(circle(form.centre, form.cut + SOFT)) }
                    sharp.op(sharp, hole, PathOperation.Difference)
                }
            }
            is Form.Slab -> {
                val soft = minOf(SOFT, (form.bottom - form.top) / 2f - 0.1f)
                if (soft <= 0f) return into
                val r = form.radius - soft
                val top = form.top + soft
                val bottom = form.bottom - soft
                val c = form.centre
                fun angle(height: Float) =
                    Math.toDegrees(kotlin.math.asin(((height - c.y) / r).coerceIn(-1f, 1f)).toDouble()).toFloat()
                val from = angle(top)
                val to = angle(bottom)
                val oval = circle(c, r)
                sharp.arcTo(oval, from, to - from, true)
                sharp.arcTo(oval, 180f - to, to - from, false)
                sharp.close()
                paint.strokeWidth = 2f * soft * density
                paint.getFillPath(sharp.asAndroidPath(), into.asAndroidPath())
                return into
            }
        }
        paint.strokeWidth = 2f * SOFT * density
        paint.getFillPath(sharp.asAndroidPath(), into.asAndroidPath())
        return into
    }
}

private class SlotShape(private val slot: ControlSlot) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(FormPainter().path(slot.form, density.density, slot.bounds.topLeft))
}

/**
 * A button in the shape of its [slot]. Placed at its own bounds rather than
 * over the whole screen, so a screen reader outlines the right place, and
 * clipped to the shape, so only what can be seen takes the tap. [active] is
 * solid ink, as the phone's player shows shuffle and repeat when they are on.
 */
@Composable
fun CurvedButton(
    slot: ControlSlot,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    state: String? = null,
    content: @Composable (tint: Color) -> Unit,
) {
    val ink = LocalInk.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, label = "curvedPress")
    val shape = remember(slot) { SlotShape(slot) }
    Box(
        modifier
            .offset(slot.bounds.left.dp, slot.bounds.top.dp)
            .size(slot.bounds.width.dp, slot.bounds.height.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(
                when {
                    active -> ink.copy(alpha = if (pressed) 0.8f else 1f)
                    pressed -> ink.copy(alpha = InkAlpha.FILL_PRESSED)
                    else -> ink.copy(alpha = InkAlpha.FILL)
                },
                shape,
            )
            .clip(shape)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                contentDescription = label
                if (state != null) stateDescription = state
            },
    ) {
        Box(Modifier.centredAt((slot.icon.x - slot.bounds.left).dp, (slot.icon.y - slot.bounds.top).dp)) {
            content(
                when {
                    active -> Color.Black
                    enabled -> ink
                    else -> ink.copy(alpha = InkAlpha.DISABLED)
                },
            )
        }
    }
}

@Composable
fun CurvedButton(
    slot: ControlSlot,
    @DrawableRes icon: Int,
    label: String,
    iconSize: Dp,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    CurvedButton(slot = slot, label = label, onClick = onClick, enabled = enabled) { tint ->
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/** Puts the middle of the content at ([x], [y]), whatever size it is. */
fun Modifier.centredAt(x: Dp, y: Dp) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(placeable.width, placeable.height) {
        placeable.place(x.roundToPx() - placeable.width / 2, y.roundToPx() - placeable.height / 2)
    }
}
