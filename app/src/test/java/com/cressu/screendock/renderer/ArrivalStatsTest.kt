package com.cressu.screendock.renderer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArrivalStatsTest {
    private val ms = 1_000_000L

    @Test fun `summarises lead per window`() {
        val s = ArrivalStats(windowNs = 1_000 * ms)
        assertNull(s.record(1_100 * ms, 1_000 * ms, 0L))        // lead 100
        assertNull(s.record(1_250 * ms, 1_100 * ms, 500 * ms))  // lead 150
        val sum = s.record(1_150 * ms, 1_200 * ms, 1_000 * ms)!! // lead -50, window closes
        assertEquals(3, sum.count)
        assertEquals(-50L, sum.minMs)
        assertEquals(66L, sum.avgMs)
        assertEquals(150L, sum.maxMs)
        assertNull(s.record(2_000 * ms, 1_900 * ms, 1_100 * ms)) // new window starts fresh
    }

    @Test fun `unknown timestamps are ignored`() {
        val s = ArrivalStats(windowNs = 1L)
        assertNull(s.record(0L, 5L, 5L))
    }
}
