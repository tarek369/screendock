package com.cressu.screendock.touch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureInterpreterTest {
    // 1000x1000 view; picture fills it except a 100 px bar on the left (x < 100 -> outside).
    private fun gi() = GestureInterpreter(slopPx = 10f) { x, y ->
        if (x < 100f) null else ((x - 100f) / 900.0) to (y / 1000.0)
    }

    @Test fun `tap is a click and reveals controls`() {
        val g = gi()
        assertTrue(g.down(550f, 500f, 0, 1, 550f, 500f).events.isEmpty())
        assertTrue(g.move(553f, 502f, 1, 553f, 502f).events.isEmpty()) // within slop
        val r = g.up(553f, 502f, 80, 0)
        assertTrue(r.tap)
        assertEquals(listOf(TouchEvent.Down(0.5, 0.5), TouchEvent.Up(0.5, 0.5)), r.events)
    }

    @Test fun `drag presses at the start and releases at the end`() {
        val g = gi()
        g.down(550f, 500f, 0, 1, 550f, 500f)
        val m = g.move(640f, 500f, 1, 640f, 500f).events
        assertEquals(TouchEvent.Down(0.5, 0.5), m[0])
        assertEquals(TouchEvent.Move(0.6, 0.5), m[1])
        assertEquals(listOf(TouchEvent.Move(0.7, 0.5)), g.move(730f, 500f, 1, 730f, 500f).events)
        val up = g.up(730f, 500f, 400, 0)
        assertEquals(listOf(TouchEvent.Up(0.7, 0.5)), up.events)
        assertEquals(false, up.tap)
    }

    @Test fun `two finger tap is a right click, two finger move scrolls`() {
        val g = gi()
        g.down(500f, 500f, 0, 1, 500f, 500f)
        g.down(600f, 500f, 20, 2, 550f, 500f)
        assertEquals(listOf(TouchEvent.RightClick(0.5, 0.5)), g.up(600f, 500f, 150, 1).events)
        assertTrue(g.up(500f, 500f, 160, 0).events.isEmpty())

        val s = gi()
        s.down(500f, 500f, 0, 1, 500f, 500f)
        s.down(600f, 500f, 10, 2, 550f, 500f)
        assertTrue(s.move(0f, 0f, 2, 550f, 505f).events.isEmpty()) // within slop
        val ev = s.move(0f, 0f, 2, 550f, 600f).events.single() as TouchEvent.Scroll
        assertEquals(0.095, ev.dy, 1e-9)
        assertTrue(s.up(0f, 0f, 900, 1).events.isEmpty()) // moved: no right click
    }

    @Test fun `gestures starting on the letterbox bar are ignored`() {
        val g = gi()
        g.down(50f, 500f, 0, 1, 50f, 500f)
        assertTrue(g.move(300f, 500f, 1, 300f, 500f).events.isEmpty())
        assertTrue(g.up(300f, 500f, 100, 0).events.isEmpty())
    }

    @Test fun `cancel during a drag releases the button`() {
        val g = gi()
        g.down(550f, 500f, 0, 1, 550f, 500f)
        g.move(640f, 500f, 1, 640f, 500f)
        assertEquals(listOf(TouchEvent.Up(0.6, 0.5)), g.cancel().events)
    }
}
