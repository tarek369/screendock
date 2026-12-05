package com.cressu.screendock.service

/**
 * Pure rules for the "free time ends soon" warning shown over a free mirroring/video session
 * (unit-tested). The warning fires once per counted session, inside the last [WARN_BEFORE_MS].
 */
object EndingSoonPolicy {
    const val WARN_BEFORE_MS = 60_000L
    private const val MIN_DELAY_MS = 250L

    fun shouldWarn(remainingMs: Long, warned: Boolean): Boolean =
        !warned && remainingMs in 1..WARN_BEFORE_MS

    /** How long the counting loop sleeps: wake at the warning point, never past the end. */
    fun nextCheckDelayMs(remainingMs: Long, warned: Boolean, tickMs: Long): Long {
        val untilWarn = remainingMs - WARN_BEFORE_MS
        val wake = if (!warned && untilWarn > 0L) minOf(untilWarn, tickMs) else tickMs
        return minOf(wake, remainingMs).coerceAtLeast(MIN_DELAY_MS)
    }

    /** "m:ss", rounded up so the count reaches 0:00 only at the end. */
    fun countdown(remainingMs: Long): String {
        val secs = ((remainingMs.coerceAtLeast(0L) + 999L) / 1000L)
        return "%d:%02d".format(secs / 60, secs % 60)
    }
}
