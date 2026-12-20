package com.cressu.screendock.logs

import android.app.ApplicationExitInfo
import android.app.ActivityManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExitReasonsTest {
    private val fgService = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE

    @Test fun nothingRecordedGivesNoLine() {
        assertNull(ExitReasons.describe(null, 1_000L))
    }

    @Test fun nativeCrashLine() {
        val e = ExitReasons.Exit(ApplicationExitInfo.REASON_CRASH_NATIVE, "signal 11 (SIGSEGV)", 1_000_000L - 12 * 60_000L, fgService)
        assertEquals(
            "Last exit: native crash, signal 11 (SIGSEGV), 12 min ago, was foreground service",
            ExitReasons.describe(e, 1_000_000L),
        )
    }

    @Test fun killedWithoutDescription() {
        val e = ExitReasons.Exit(ApplicationExitInfo.REASON_LOW_MEMORY, null, 0L, ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED)
        assertEquals("Last exit: killed: low memory, 3 h ago, was cached", ExitReasons.describe(e, 3 * 3_600_000L))
    }

    @Test fun descriptionIsRedactedAndShortened() {
        val e = ExitReasons.Exit(ApplicationExitInfo.REASON_OTHER, "token=abcdef " + "x".repeat(500), 0L, fgService)
        val line = ExitReasons.describe(e, 5_000L)!!
        assertEquals(false, line.contains("abcdef"))
        assertEquals(true, line.length < 250)
    }
}
