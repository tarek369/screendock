package com.cressu.screendock.logs

/**
 * Pure rules for the `logcat` child process behind [LogCapture] (unit-tested).
 *
 * Some ROMs (seen on vivo / Android 13) cut the app's logcat stream right away with
 * "logcat: Unexpected EOF!". logcat writes that to stderr, which [LogCapture] merges into
 * stdout, so without these rules the error text became the "log" sent to support, and each
 * Activity start relaunched logcat and added another copy.
 */
object LogcatPolicy {
    /** logcat runs that end on their own before capture stops relaunching it. */
    const val MAX_FAILED_RUNS = 3

    /** logcat's own error banner, line by line (never a threadtime line, which starts with a date). */
    private val NOISE_PREFIXES = listOf(
        "logcat:",
        "read: unexpected EOF", // ColorOS (OPPO, Android 10) variant of the same failure
        "This means that either the device shut down",
        "messages as quickly as they were being produced",
        "If you have enabled significant logging",
    )

    fun isLogcatNoise(raw: String): Boolean {
        val t = raw.trimStart()
        return NOISE_PREFIXES.any { t.startsWith(it) }
    }

    /** The message of a `logcat: ...` error line, or null for any other line. */
    fun errorMessage(raw: String): String? {
        val t = raw.trimStart()
        if (t.startsWith("read:")) return t.trim()
        if (!t.startsWith("logcat:")) return null
        return t.removePrefix("logcat:").trim().ifEmpty { null }
    }

    /**
     * logcat arguments for a run. The first run filters to our pid (`--pid`); after a failed run
     * we drop `--pid` (ColorOS/vivo kill that variant right away). Apps only ever see their own
     * uid's log lines, so the plain command captures the same app lines.
     */
    fun command(failedRuns: Int, pid: Int): List<String> =
        if (failedRuns == 0) listOf("logcat", "-v", "threadtime", "--pid=$pid")
        else listOf("logcat", "-v", "threadtime")

    /** A run that delivered at least this many lines worked; its exit is not held against logcat. */
    const val HEALTHY_RUN_LINES = 50L

    fun shouldRetry(failedRuns: Int): Boolean = failedRuns < MAX_FAILED_RUNS

    /**
     * Consecutive failed runs after a run that read [linesThisRun] lines. Only runs that die
     * almost at once count, so a long session where logcat exits now and then never gives up.
     */
    fun failedRunsAfter(previous: Int, linesThisRun: Long): Int =
        if (linesThisRun >= HEALTHY_RUN_LINES) 0 else previous + 1

    /**
     * Report header line describing capture health; null while logcat has never failed.
     * [appLines] counts real log lines read so far, across all runs.
     */
    fun statusLine(failedRuns: Int, gaveUp: Boolean, lastError: String?, appLines: Long): String? {
        if (failedRuns == 0) return null
        val reason = lastError?.let { " ($it)" }.orEmpty()
        return if (gaveUp && appLines == 0L) {
            "Logs: unavailable on this device, logcat stopped$reason"
        } else if (gaveUp) {
            "Logs: incomplete, logcat stopped$reason after $appLines lines"
        } else {
            "Logs: logcat restarted $failedRuns time(s)$reason"
        }
    }
}
