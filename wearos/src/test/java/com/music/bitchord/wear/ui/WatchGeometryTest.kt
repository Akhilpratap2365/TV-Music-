package com.music.bitchord.wear.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class WatchGeometryTest {

    private data class Screen(val name: String, val w: Float, val h: Float, val shape: WatchShape)

    private val screens = listOf(
        Screen("round 192", 192f, 192f, WatchShape.Round),
        Screen("round 203", 203f, 203f, WatchShape.Round),
        Screen("round 225", 225f, 225f, WatchShape.Round),
        Screen("square", 192f, 192f, WatchShape.Rect(35f)),
        Screen("tall", 195f, 235f, WatchShape.Rect(38f)),
    )

    private fun eachPlayer(check: (String, Screen, Float, PlayerLayout) -> Unit) {
        for (screen in screens) for (font in listOf(1f, 1.24f)) for (actions in 2..3) {
            val layout = playerLayout(screen.w, screen.h, screen.shape, 12f * font, 18f * font, 15f * font, actions)
            val text = layout.titleTop + (18f + if (layout.showArtist) 15f else 0f) * font
            check("${screen.name} x$font, $actions actions", screen, text, layout)
        }
    }

    @Test
    fun `the gap round the cover is the same on every side`() = eachPlayer { name, _, _, p ->
        if (p.round) {
            (p.actions + p.previous + p.next).forEach {
                val ring = it.form as Form.Sector
                assertEquals(name, p.cover, ring.centre)
                assertEquals(name, GAP, ring.inner - p.coverRadius, 0.5f)
            }
        } else {
            assertEquals(name, GAP, p.cover.x - p.coverRadius - p.previous.bounds.right, 0.5f)
            assertEquals(name, GAP, p.next.bounds.left - p.cover.x - p.coverRadius, 0.5f)
            p.actions.forEach { assertEquals(name, GAP, it.bounds.top - p.cover.y - p.coverRadius, 0.5f) }
        }
    }

    @Test
    fun `controls keep one gap between them`() = eachPlayer { name, _, _, p ->
        if (p.round) {
            val ring = (listOf(p.next) + p.actions.reversed() + p.previous).map { it.form as Form.Sector }
            ring.zipWithNext { a, b ->
                assertEquals(name, a.end, b.start, 0.01f)
                // Both sides run half a gap from the same ray, at either end of it.
                for (radius in listOf(a.inner, a.outer)) {
                    val from = a.centre.towards(a.end - a.lean(radius, GAP / 2f), radius)
                    val to = b.centre.towards(b.start + b.lean(radius, GAP / 2f), radius)
                    assertEquals(name, GAP, (from - to).getDistance(), 0.05f)
                }
            }
        } else {
            p.actions.zipWithNext { a, b -> assertEquals(name, GAP, b.bounds.left - a.bounds.right, 0.5f) }
        }
    }

    @Test
    fun `nothing crosses the edge of the screen or reaches the text`() = eachPlayer { name, screen, textBottom, p ->
        assertTrue("$name: cover ${p.coverRadius}", p.coverRadius >= MIN_COVER)
        assertTrue("$name: cover under text", p.cover.y - p.coverRadius >= textBottom - 0.5f)
        (p.actions + p.previous + p.next).forEach { slot ->
            assertInside(name, screen, slot, PLAYER_MARGIN)
            if (!p.round) assertTrue("$name: control under text", slot.bounds.top >= textBottom)
        }
        assertTrue("$name: room for a title", p.titleWidth >= 80f && p.artistWidth >= 80f)
    }

    @Test
    fun `every player button is thick enough to hit`() = eachPlayer { name, _, _, p ->
        (p.actions + p.previous + p.next).forEach { slot ->
            val thickness = when (val form = slot.form) {
                is Form.Sector -> form.outer - form.inner
                else -> minOf(slot.bounds.width, slot.bounds.height)
            }
            assertTrue("$name: $thickness", thickness >= MIN_CONTROL - 0.1f)
        }
    }

    @Test
    fun `controls page pieces are inside the screen and clear of the middle`() {
        for (screen in screens) for (count in 3..4) {
            val slots = controlsLayout(screen.w, screen.h, screen.shape, count)
            assertEquals(count, slots.size)
            val centre = Offset(screen.w / 2f, screen.h / 2f)
            slots.forEach { slot ->
                assertInside(screen.name, screen, slot, PAGE_MARGIN)
                val free = when (val form = slot.form) {
                    is Form.Sector -> form.inner
                    is Form.Tile -> form.cut
                    is Form.Slab -> 0f
                }
                assertEquals(screen.name, CENTRE_BUTTON + GAP, free, 0.01f)
                assertTrue(screen.name, (slot.icon - centre).getDistance() > free + 12f)
            }
            for (a in slots) for (b in slots) if (a !== b && a.form is Form.Tile) {
                assertTrue("${screen.name}: overlap", !a.bounds.overlaps(b.bounds))
            }
        }
    }

    @Test
    fun `a row is cut in evenly above and below the middle`() {
        for (screen in screens) {
            val h = screen.h
            for (y in listOf(10f, 25f, 40f, 60f)) {
                val above = rowInset(screen.w, h, screen.shape, y, y + 30f)
                val below = rowInset(screen.w, h, screen.shape, h - y - 30f, h - y)
                assertEquals(screen.name, above, below, 0.01f)
                assertTrue(screen.name, above >= PAGE_MARGIN - 0.01f)
            }
        }
    }

    @Test
    fun `lists show whole rows between the title and the button`() {
        for (screen in screens) for (font in listOf(1f, 1.24f)) for (button in listOf(true, false)) {
            val name = "${screen.name} x$font"
            val list = listLayout(screen.w, screen.h, screen.shape, 15f * font, 32f * font, button)
            assertTrue("$name: ${list.rowHeight}", list.rowHeight >= 32f * font - 0.01f)
            val rows = (list.bottom - list.top + GAP) / (list.rowHeight + GAP)
            assertEquals(name, Math.round(rows).toFloat(), rows, 0.01f)
            assertTrue("$name: $rows rows", rows >= 2f)
            assertTrue("$name: content ${list.contentWidth}", list.contentWidth >= 105f)
            list.button?.let {
                assertEquals(name, GAP, it.bounds.top - list.bottom, 0.01f)
                assertTrue("$name: button ${it.bounds.height}", it.bounds.height >= 28f)
            }
        }
    }

    private fun assertInside(name: String, screen: Screen, slot: ControlSlot, margin: Float) {
        when (val form = slot.form) {
            is Form.Sector -> assertEquals(name, screen.w / 2f - margin, form.outer, 0.01f)
            else -> {
                val limit = Rect(margin, margin, screen.w - margin, screen.h - margin)
                val b = slot.bounds
                assertTrue(
                    "$name: $b",
                    b.left >= limit.left - 0.01f && b.top >= limit.top - 0.01f &&
                        b.right <= limit.right + 0.01f && b.bottom <= limit.bottom + 0.01f,
                )
            }
        }
        assertTrue("$name: icon", slot.bounds.contains(slot.icon))
        // The icon's own corners, not just its middle, are on the screen.
        if (screen.shape == WatchShape.Round) {
            val r = screen.w / 2f
            assertTrue(name, hypot(slot.icon.x - r, slot.icon.y - r) + 12f <= r)
        }
    }
}
