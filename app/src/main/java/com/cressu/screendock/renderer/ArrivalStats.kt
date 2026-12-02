package com.cressu.screendock.renderer

/**
 * How early packets arrive relative to their sender timestamp (already mapped to this device's
 * clock by the NTP exchange): `lead = ptsLocal - now`. Negative = arrived after its own stamp.
 * Collected per window and summarised, to size the lip-sync latency from real numbers.
 * Not thread-safe: one instance per producer thread.
 */
class ArrivalStats(private val windowNs: Long = DEFAULT_WINDOW_NS) {
    private var windowStartNs = 0L
    private var started = false
    private var count = 0
    private var minLeadNs = Long.MAX_VALUE
    private var maxLeadNs = Long.MIN_VALUE
    private var sumLeadNs = 0L

    data class Summary(val count: Int, val minMs: Long, val avgMs: Long, val maxMs: Long)

    /** Records one arrival; returns a summary when a window just closed, else null. */
    fun record(ptsLocalNs: Long, nowRealtimeNs: Long, nowMonoNs: Long): Summary? {
        if (ptsLocalNs <= 0L) return null
        if (!started) { windowStartNs = nowMonoNs; started = true }
        val lead = ptsLocalNs - nowRealtimeNs
        count++
        sumLeadNs += lead
        if (lead < minLeadNs) minLeadNs = lead
        if (lead > maxLeadNs) maxLeadNs = lead
        if (nowMonoNs - windowStartNs < windowNs) return null
        val s = Summary(count, minLeadNs / MS, sumLeadNs / count / MS, maxLeadNs / MS)
        windowStartNs = nowMonoNs
        count = 0
        sumLeadNs = 0L
        minLeadNs = Long.MAX_VALUE
        maxLeadNs = Long.MIN_VALUE
        return s
    }

    companion object {
        const val DEFAULT_WINDOW_NS = 5_000_000_000L
        private const val MS = 1_000_000L
    }
}
