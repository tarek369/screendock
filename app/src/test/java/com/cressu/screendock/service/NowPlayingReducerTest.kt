package com.cressu.screendock.service

import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NowPlayingReducerTest {
    @Test fun `first metadata creates entry`() {
        val n = NowPlayingReducer.withMetadata(null, "T", "A", "Al", 0L)
        assertEquals("T", n.title); assertEquals(0f, n.durationSec)
    }
    @Test fun `identical metadata keeps instance`() {
        val a = NowPlayingReducer.withMetadata(null, "T", "A", "Al", 0L)
        assertSame(a, NowPlayingReducer.withMetadata(a, "T", "A", "Al", 0L))
    }
    @Test fun `new track resets progress`() {
        val a = NowPlayingReducer.withProgress(NowPlayingReducer.withMetadata(null, "T", "A", "Al", 0L), 50f, 200f, 1_000L)
        val b = NowPlayingReducer.withMetadata(a, "T2", "A", "Al", 60_000L)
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

    // iPhone order, recorded from iOS AirPlay/1015.8.1: cover, then progress, then the title, ~20 ms in all.

    @Test fun `cover and progress sent just before the title belong to the new track`() {
        val c = NowPlayingReducer.withCover(null, cover, 1_000L, KEY)
        val p = NowPlayingReducer.withProgress(c, 21f, 171f, 1_006L)
        val n = NowPlayingReducer.withMetadata(p, "T", "A", "Al", 1_013L)
        assertEquals("T", n.title)
        assertSame(cover, n.cover)
        assertEquals(171f, n.durationSec)
        assertEquals(23f, n.positionAt(3_006L))
    }

    @Test fun `iPhone skipping to another album shows the new cover and position`() {
        val first = NowPlayingReducer.withProgress(
            NowPlayingReducer.withMetadata(NowPlayingReducer.withCover(null, cover, 1_000L, KEY), "T", "A", "Al", 1_010L), 21f, 171f, 1_010L)
        val paused = NowPlayingReducer.paused(first, 60_000L)
        val c = NowPlayingReducer.withCover(paused, cover2, 60_010L, KEY + 1)
        val p = NowPlayingReducer.withProgress(c, 0.2f, 200f, 60_016L)
        val n = NowPlayingReducer.withMetadata(p, "T2", "B", "Other", 60_022L)
        assertSame(cover2, n.cover)
        assertEquals(200f, n.durationSec)
        assertEquals(0.2f, n.positionSec)
    }

    @Test fun `an older cover is dropped with its track, kept within the album`() {
        val a = NowPlayingReducer.withCover(NowPlayingReducer.withMetadata(null, "T", "A", "Al", 1_000L), cover, 1_020L, KEY)
        assertEquals(null, NowPlayingReducer.withMetadata(a, "T2", "B", "Other", 60_000L).cover)
        assertSame(cover, NowPlayingReducer.withMetadata(a, "T2", "A", "Al", 60_000L).cover)
    }

    @Test fun `the old cover re-sent right before a new album without artwork does not stick`() {
        val a = NowPlayingReducer.withMetadata(NowPlayingReducer.withCover(null, cover, 1_000L, KEY), "T", "A", "Al", 1_010L)
        assertEquals(true, NowPlayingReducer.isShown(a, KEY)) // so the service ignores the re-send at 60_000
        assertEquals(false, NowPlayingReducer.isShown(a, KEY + 1))
        val b = NowPlayingReducer.withMetadata(a, "T2", "B", "Other", 60_030L)
        assertEquals(null, b.cover)
        assertEquals(false, NowPlayingReducer.isShown(b, KEY)) // the same picture is accepted again for the new track
    }

    @Test fun `a skip never carries the old position to the next track`() {
        val a = NowPlayingReducer.withProgress(NowPlayingReducer.withMetadata(null, "T", "A", "Al", 1_000L), 50f, 200f, 1_000L)
        val flushed = NowPlayingReducer.paused(a, 60_000L) // FLUSH right before the title: not a progress report
        val b = NowPlayingReducer.withMetadata(flushed, "T2", "A", "Al", 60_010L)
        assertEquals(0f, b.positionSec); assertEquals(0f, b.durationSec)
    }

    @Test fun `same burst is a short time after the item`() {
        assertEquals(true, NowPlayingReducer.sameBurst(1_000L, 1_020L))
        assertEquals(false, NowPlayingReducer.sameBurst(1_000L, 1_000L + NowPlayingReducer.BURST_MS + 1))
        assertEquals(false, NowPlayingReducer.sameBurst(0L, 10L)) // 0 = never received
    }

    private companion object {
        const val KEY = 7
        /** android.graphics.Bitmap has no usable constructor in host tests; only its identity matters here. */
        private fun bitmap(): Bitmap {
            val type = Class.forName("sun.misc.Unsafe")
            val unsafe = type.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
            return type.getMethod("allocateInstance", Class::class.java).invoke(unsafe, Bitmap::class.java) as Bitmap
        }
        val cover = bitmap()
        val cover2 = bitmap()
    }
}
