package com.cressu.screendock.logs

import android.os.Process
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Process-wide log store. Reads this app's OWN logcat stream (`logcat --pid=<self>`), which
 * needs no permission, so Kotlin `Log.*` calls AND native lines forwarded by
 * `android_log_forward` (tag AirplayNative) are captured without touching the frozen JNI
 * callback contracts. The first read replays whatever the system log buffer still holds,
 * so lines from before the UI opened are included.
 * (Approach adapted from jqssun/android-airplay-server, GPL-3.0.)
 *
 * logcat's own error output is kept out of the buffer, and after [LogcatPolicy.MAX_FAILED_RUNS]
 * runs that end on their own, capture stops relaunching it; [statusLine] then says so.
 */
object LogCapture {
    private const val TAG = "AirplayLogCapture"

    val buffer = LogBuffer()
    private val started = AtomicBoolean(false)
    private val failedRuns = AtomicInteger(0)
    private val appLines = AtomicLong(0)
    private val runLines = AtomicLong(0)
    @Volatile private var gaveUp = false
    @Volatile private var lastError: String? = null

    /** Idempotent; safe to call from every Activity start. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        Thread({ readLoop() }, "log-capture").apply { isDaemon = true }.start()
    }

    /** Header line for log reports and support emails; null while capture is healthy. */
    fun statusLine(): String? =
        LogcatPolicy.statusLine(failedRuns.get(), gaveUp, lastError, appLines.get())

    private fun readLoop() {
        runLines.set(0)
        val process = try {
            ProcessBuilder("logcat", "-v", "threadtime", "--pid=${Process.myPid()}")
                .redirectErrorStream(true)
                .start()
        } catch (e: Exception) {
            Log.w(TAG, "logcat unavailable; in-app log viewer will be empty", e)
            onRunEnded("cannot start: ${e.javaClass.simpleName}")
            return
        }
        try {
            process.inputStream.bufferedReader().useLines { seq ->
                seq.forEach(::consume)
            }
        } catch (e: Exception) {
            Log.w(TAG, "log capture stopped", e)
        } finally {
            process.destroy()
            onRunEnded(null)
        }
    }

    private fun consume(raw: String) {
        if (LogcatPolicy.isLogcatNoise(raw)) {
            LogcatPolicy.errorMessage(raw)?.let { lastError = it }
            return
        }
        appLines.incrementAndGet()
        runLines.incrementAndGet()
        buffer.append(raw)
    }

    /** logcat streams forever, so any exit is abnormal; only near-empty runs count as failures. */
    private fun onRunEnded(reason: String?) {
        reason?.let { lastError = it }
        val runs = failedRuns.updateAndGet { LogcatPolicy.failedRunsAfter(it, runLines.get()) }
        if (LogcatPolicy.shouldRetry(runs)) {
            Log.w(TAG, "logcat exited (${lastError ?: "no reason"}); will restart on next start()")
            started.set(false)
        } else {
            gaveUp = true // started stays true: no more relaunches this process
            Log.w(TAG, "logcat exited $runs times (${lastError ?: "no reason"}); giving up")
        }
    }
}
