package com.cressu.screendock.logs

/**
 * Bounded, thread-safe ring of the most recent log lines. Oldest lines are evicted once
 * [capacity] is reached. Readers get immutable snapshots; nothing hands out the live store.
 *
 * Three guards keep a log flood from erasing the evidence:
 *  - known pure-noise lines ([LogNoise.isDroppedNoise]) are dropped (and counted),
 *  - the same tag+message repeated within [collapseWindowMs] becomes one line ending
 *    "(repeated N×)",
 *  - ScreenDock's own INFO+ lines are also kept in a second, small ring ([keyEvents]) that no
 *    other tag can evict.
 *
 * [clock] is only for tests (milliseconds, any monotonic source).
 */
class LogBuffer(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val keyCapacity: Int = KEY_EVENTS_CAPACITY,
    private val collapseWindowMs: Long = COLLAPSE_WINDOW_MS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    init { require(capacity > 0 && keyCapacity > 0) { "capacity must be positive" } }

    private val lock = Any()
    private val main = Ring(capacity)
    private val key = Ring(keyCapacity)
    private var total = 0L
    private var noise = 0L

    /** Appends a line (redacting secrets). Blank/banner lines and known noise are ignored. */
    fun append(rawLine: String) {
        val parsed = LogLine.parse(LogRedactor.redact(rawLine)) ?: return
        synchronized(lock) {
            if (LogNoise.isDroppedNoise(parsed)) { noise++; return }
            val now = clock()
            val msg = LogNoise.message(parsed)
            main.add(parsed, msg, now)
            if (LogNoise.isKeyEvent(parsed)) key.add(parsed, msg, now)
            total++
        }
    }

    /** Immutable copy, oldest first, keeping only lines at or above [minLevel]. */
    fun snapshot(minLevel: LogLevel = LogLevel.VERBOSE): List<LogLine> = synchronized(lock) {
        main.lines().filter { it.level >= minLevel }
    }

    /** ScreenDock's own INFO+ lines, oldest first; survives floods from other tags. */
    fun keyEvents(): List<LogLine> = synchronized(lock) { key.lines() }

    /** How many known-noise lines were dropped so far (for the report header). */
    fun noiseDropped(): Long = synchronized(lock) { noise }

    /** Monotonic count of lines ever appended; lets the UI cheaply detect changes. */
    fun totalAppended(): Long = synchronized(lock) { total }

    fun clear() = synchronized(lock) { main.clear(); key.clear() }

    private inner class Ring(private val cap: Int) {
        private val entries = ArrayDeque<Entry>(cap)

        fun add(line: LogLine, msg: String, now: Long) {
            val last = entries.lastOrNull()
            if (last != null && last.line.tag == line.tag && last.line.level == line.level &&
                last.msg == msg && now - last.lastMs <= collapseWindowMs
            ) {
                last.repeats++
                last.lastMs = now
                return
            }
            if (entries.size == cap) entries.removeFirst()
            entries.addLast(Entry(line, msg, now, 1))
        }

        fun lines(): List<LogLine> = entries.map {
            if (it.repeats > 1) it.line.copy(raw = "${it.line.raw} (repeated ${it.repeats}×)") else it.line
        }

        fun clear() = entries.clear()
    }

    private class Entry(val line: LogLine, val msg: String, var lastMs: Long, var repeats: Int)

    companion object {
        const val DEFAULT_CAPACITY = 2000
        const val KEY_EVENTS_CAPACITY = 300
        const val COLLAPSE_WINDOW_MS = 2_000L
    }
}
