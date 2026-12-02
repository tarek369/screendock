package com.cressu.screendock.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogcatPolicyTest {
    // Verbatim from a vivo V2058 (Android 13) support email.
    private val vivoBanner = listOf(
        "logcat: Unexpected EOF!",
        "This means that either the device shut down, logd crashed, or this instance of logcat was unable to read log",
        "messages as quickly as they were being produced.",
        "If you have enabled significant logging, look into using the -G option to increase log buffer sizes.",
    )

    @Test fun logcatErrorBannerIsNoise() {
        vivoBanner.forEach { assertTrue(it, LogcatPolicy.isLogcatNoise(it)) }
    }

    @Test fun realLogLinesAreNotNoise() {
        assertFalse(LogcatPolicy.isLogcatNoise("10-30 12:00:01.123  4242  4243 I AirplayNsd: logcat: hi"))
        assertFalse(LogcatPolicy.isLogcatNoise("garbage"))
    }

    @Test fun errorMessageOnlyFromLogcatLine() {
        assertEquals("Unexpected EOF!", LogcatPolicy.errorMessage(vivoBanner[0]))
        assertNull(LogcatPolicy.errorMessage(vivoBanner[1]))
        assertNull(LogcatPolicy.errorMessage("logcat:"))
    }

    @Test fun retriesOnceThenGivesUp() {
        assertTrue(LogcatPolicy.shouldRetry(1))
        assertFalse(LogcatPolicy.shouldRetry(LogcatPolicy.MAX_FAILED_RUNS))
    }

    @Test fun onlyNearEmptyRunsCountAsFailures() {
        assertEquals(1, LogcatPolicy.failedRunsAfter(0, 0))
        assertEquals(2, LogcatPolicy.failedRunsAfter(1, LogcatPolicy.HEALTHY_RUN_LINES - 1))
        assertEquals(0, LogcatPolicy.failedRunsAfter(1, LogcatPolicy.HEALTHY_RUN_LINES))
    }

    @Test fun statusLineDescribesCaptureHealth() {
        assertNull(LogcatPolicy.statusLine(0, false, null, 10))
        assertEquals(
            "Logs: unavailable on this device, logcat stopped (Unexpected EOF!)",
            LogcatPolicy.statusLine(2, true, "Unexpected EOF!", 0),
        )
        assertEquals(
            "Logs: incomplete, logcat stopped after 5 lines",
            LogcatPolicy.statusLine(2, true, null, 5),
        )
        assertEquals("Logs: logcat restarted 1 time(s)", LogcatPolicy.statusLine(1, false, null, 5))
    }

    @Test fun `ColorOS read EOF line is noise and reported`() {
        assertTrue(LogcatPolicy.isLogcatNoise("read: unexpected EOF!"))
        assertEquals("read: unexpected EOF!", LogcatPolicy.errorMessage("read: unexpected EOF!"))
        assertFalse(LogcatPolicy.isLogcatNoise("12-02 09:10:45.887   979   979 I AirplayNative: read: x"))
    }

    @Test fun `first run filters by pid, retries drop it`() {
        assertEquals(listOf("logcat", "-v", "threadtime", "--pid=42"), LogcatPolicy.command(0, 42))
        assertEquals(listOf("logcat", "-v", "threadtime"), LogcatPolicy.command(1, 42))
    }
}
