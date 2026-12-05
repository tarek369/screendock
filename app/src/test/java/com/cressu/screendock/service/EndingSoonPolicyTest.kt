package com.cressu.screendock.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EndingSoonPolicyTest {
    private val warn = EndingSoonPolicy.WARN_BEFORE_MS
    private val tick = 10_000L

    @Test fun `warns once inside the last minute`() {
        assertTrue(EndingSoonPolicy.shouldWarn(remainingMs = warn, warned = false))
        assertTrue(EndingSoonPolicy.shouldWarn(remainingMs = 1_000, warned = false))
        assertFalse(EndingSoonPolicy.shouldWarn(remainingMs = 1_000, warned = true))
    }

    @Test fun `does not warn early or after the end`() {
        assertFalse(EndingSoonPolicy.shouldWarn(remainingMs = warn + 1, warned = false))
        assertFalse(EndingSoonPolicy.shouldWarn(remainingMs = 0, warned = false))
    }

    @Test fun `wakes exactly at the warning point instead of a full tick later`() {
        assertEquals(5_000L, EndingSoonPolicy.nextCheckDelayMs(remainingMs = warn + 5_000, warned = false, tickMs = tick))
    }

    @Test fun `uses the normal tick far from the end and after warning`() {
        assertEquals(tick, EndingSoonPolicy.nextCheckDelayMs(remainingMs = 5 * 60_000L, warned = false, tickMs = tick))
        assertEquals(tick, EndingSoonPolicy.nextCheckDelayMs(remainingMs = 50_000, warned = true, tickMs = tick))
    }

    @Test fun `never sleeps past the end or below the floor`() {
        assertEquals(3_000L, EndingSoonPolicy.nextCheckDelayMs(remainingMs = 3_000, warned = true, tickMs = tick))
        assertEquals(250L, EndingSoonPolicy.nextCheckDelayMs(remainingMs = 10, warned = true, tickMs = tick))
        assertEquals(250L, EndingSoonPolicy.nextCheckDelayMs(remainingMs = warn + 10, warned = false, tickMs = tick))
    }

    @Test fun `countdown text is minutes and seconds, rounded up`() {
        assertEquals("1:00", EndingSoonPolicy.countdown(60_000))
        assertEquals("0:45", EndingSoonPolicy.countdown(44_200))
        assertEquals("0:00", EndingSoonPolicy.countdown(-5))
    }
}
