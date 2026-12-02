package com.cressu.screendock.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NowPlayingReducerTest {
    @Test fun `first metadata creates entry`() {
        val n = NowPlayingReducer.withMetadata(null, "T", "A", "Al")
        assertEquals("T", n.title); assertEquals(0f, n.durationSec)
    }
    @Test fun `identical metadata keeps instance`() {
        val a = NowPlayingReducer.withMetadata(null, "T", "A", "Al")
        assertSame(a, NowPlayingReducer.withMetadata(a, "T", "A", "Al"))
    }
    @Test fun `new track resets progress`() {
        val a = NowPlayingReducer.withProgress(NowPlayingReducer.withMetadata(null, "T", "A", "Al"), 50f, 200f, 1_000L)
        val b = NowPlayingReducer.withMetadata(a, "T2", "A", "Al")
        assertEquals(0f, b.positionSec); assertEquals(0f, b.durationSec)
    }
    @Test fun `degenerate progress ignored`() {
        val a = NowPlayingReducer.withProgress(null, 10f, 100f, 1_000L)
        val b = NowPlayingReducer.withProgress(a, 0f, 0f, 1_000L)
        assertEquals(10f, b.positionSec); assertEquals(100f, b.durationSec)
    }
    @Test fun `progress without metadata still tracks`() {
        val a = NowPlayingReducer.withProgress(null, 5f, 60f, 1_000L)
        assertEquals(60f, a.durationSec)
    }

    @Test fun `position advances while playing and stops at the duration`() {
        val a = NowPlayingReducer.withProgress(null, 10f, 100f, 1_000L)
        assertEquals(10f, a.positionAt(1_000L))
        assertEquals(15f, a.positionAt(6_000L))
        assertEquals(100f, a.positionAt(500_000L))
        assertEquals(10f, a.positionAt(500L)) // clock never runs backwards
    }

    @Test fun `pause freezes the position and resume continues from it`() {
        val a = NowPlayingReducer.withProgress(null, 10f, 100f, 1_000L)
        val p = NowPlayingReducer.paused(a, 4_000L)!!
        assertEquals(false, p.playing)
        assertEquals(13f, p.positionAt(60_000L))
        val r = NowPlayingReducer.resumed(p, 60_000L)!!
        assertEquals(15f, r.positionAt(62_000L))
        assertEquals(null, NowPlayingReducer.paused(null, 1L))
        assertEquals(r, NowPlayingReducer.resumed(r, 70_000L)) // already playing: unchanged
    }

    @Test fun `a fresh progress report resumes counting`() {
        val p = NowPlayingReducer.paused(NowPlayingReducer.withProgress(null, 10f, 100f, 1_000L), 2_000L)
        val r = NowPlayingReducer.withProgress(p, 42f, 100f, 9_000L)
        assertEquals(true, r.playing)
        assertEquals(43f, r.positionAt(10_000L))
    }
}
