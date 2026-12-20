package com.cressu.screendock.ui

import com.cressu.screendock.logs.LogLevel
import com.cressu.screendock.logs.LogLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportLogicTest {

    private val diag = SupportDiagnostics(
        appVersion = "0.3.6",
        versionCode = 11,
        pro = false,
        manufacturer = "OnePlus",
        model = "OPD2415",
        androidRelease = "16",
        sdkInt = 36,
        network = "Wi-Fi 5 GHz",
        vpnOn = true,
        receiverRunning = true,
        resolution = "3392x2400",
        fps = 60,
        successfulSessions = 0,
    )

    @Test fun connectHelpShowsAfterTwoMinutesForFirstTimers() {
        val wait = ConnectHelpPolicy.DELAY_MS
        assertTrue(ConnectHelpPolicy.shouldShow(ready = true, waitedMs = wait, successfulSessions = 0, dismissed = false))
        assertFalse(ConnectHelpPolicy.shouldShow(ready = true, waitedMs = wait - 1, successfulSessions = 0, dismissed = false))
    }

    @Test fun connectHelpHiddenWhenNotReadyDismissedOrAlreadyConnectedBefore() {
        val wait = ConnectHelpPolicy.DELAY_MS
        assertFalse(ConnectHelpPolicy.shouldShow(ready = false, waitedMs = wait, successfulSessions = 0, dismissed = false))
        assertFalse(ConnectHelpPolicy.shouldShow(ready = true, waitedMs = wait, successfulSessions = 0, dismissed = true))
        assertFalse(ConnectHelpPolicy.shouldShow(ready = true, waitedMs = wait, successfulSessions = 1, dismissed = false))
    }

    @Test fun subjectNamesProblemAndSender() {
        assertEquals(
            "ScreenDock: device doesn't appear (Mac)",
            SupportEmail.subject(SupportProblem.NOT_FOUND, SenderKind.MAC),
        )
        assertEquals(
            "ScreenDock: no sound (iPhone)",
            SupportEmail.subject(SupportProblem.NO_SOUND, SenderKind.IPHONE),
        )
    }

    @Test fun bodyCarriesPromptAndEveryDiagnostic() {
        val body = SupportEmail.body("Tell us what happened:", SupportProblem.BLACK_SCREEN, SenderKind.IPAD, diag)
        assertTrue(body.startsWith("Tell us what happened:\n\n\n"))
        listOf(
            "Problem: black screen",
            "Sender: iPad",
            "App: ScreenDock 0.3.6 (11), Free",
            "Device: OnePlus OPD2415",
            "Android: 16 (API 36)",
            "Network: Wi-Fi 5 GHz, VPN on",
            "Receiver: running, 3392x2400 @ 60 fps",
            "Successful sessions: 0",
        ).forEach { assertTrue("missing: $it", body.contains(it)) }
    }

    @Test fun bodyReportsProAndStoppedReceiverAndVpnOff() {
        val body = SupportEmail.body("", SupportProblem.OTHER, SenderKind.MAC,
            diag.copy(pro = true, receiverRunning = false, vpnOn = false))
        assertTrue(body.contains("App: ScreenDock 0.3.6 (11), Pro"))
        assertTrue(body.contains("Network: Wi-Fi 5 GHz, VPN off"))
        assertTrue(body.contains("Receiver: stopped"))
    }

    @Test fun appLineNamesTheStoreBuild() {
        val body = SupportEmail.body("", SupportProblem.OTHER, SenderKind.MAC, diag.copy(store = "amazon"))
        assertTrue(body.contains("App: ScreenDock 0.3.6 (11), Free, amazon\n"))
    }

    @Test fun logTailAppendsOnlyLastLines() {
        val lines = (1..100).map { "line $it" }
        val out = SupportEmail.withLogTail("body", lines)
        assertTrue(out.startsWith("body\n\n--- Last ${SupportEmail.LOG_TAIL_LINES} log lines ---\n"))
        assertTrue(out.endsWith("line 100"))
        assertFalse(out.contains("line 40\n"))
        assertTrue(out.contains("line 41\n"))
    }

    @Test fun diagnosticLinesAppendDiscoveryAndLogStatus() {
        val d = diag.copy(discovery = listOf("Discovery: x", "Sender connections since start: 0"), logStatus = "Logs: y")
        val lines = SupportEmail.diagnosticLines(SupportProblem.NOT_FOUND, SenderKind.IPHONE, d)
        assertEquals(listOf("Discovery: x", "Sender connections since start: 0", "Logs: y"), lines.takeLast(3))
        assertEquals("Successful sessions: 0", SupportEmail.diagnosticLines(SupportProblem.NOT_FOUND, SenderKind.IPHONE, diag).last())
    }

    @Test fun tailLinesKeepOwnTagsAndErrorsDropNoise() {
        val own = LogLine(LogLevel.INFO, "AirplayNsd", "own1")
        val svc = LogLine(LogLevel.DEBUG, "AirPlayService", "own2")
        val billing = LogLine(LogLevel.INFO, "ScreenDockBilling", "own3")
        val usb = LogLine(LogLevel.INFO, "UsbMdnsAdvertiser", "own4")
        val crash = LogLine(LogLevel.ERROR, "AndroidRuntime", "crash")
        val touch = LogLine(LogLevel.INFO, "VRI[MainActivity]@c55eaf9", "touch")
        val back = LogLine(LogLevel.WARN, "WindowOnBackDispatcher", "back")
        val out = SupportEmail.tailLines(listOf(own, touch, svc, back, billing, crash, usb))
        assertEquals(listOf("own1", "own2", "own3", "crash", "own4"), out.map { it.raw })
    }

    @Test fun tailLinesFallBackToEverythingWhenNoAppLines() {
        val touch = LogLine(LogLevel.INFO, "VRI[MainActivity]", "touch")
        assertEquals(listOf(touch), SupportEmail.tailLines(listOf(touch)))
    }

    @Test fun tailLinesKeepOnlyTheLastLimit() {
        val lines = (1..100).map { LogLine(LogLevel.INFO, "AirplayNative", "l$it") }
        val out = SupportEmail.tailLines(lines)
        assertEquals(SupportEmail.LOG_TAIL_LINES, out.size)
        assertEquals("l100", out.last().raw)
    }

    @Test fun logTailLeavesBodyAloneWithoutLogs() {
        assertEquals("body", SupportEmail.withLogTail("body", emptyList()))
    }

    @Test fun diagnosticLinesMatchBodyBlock() {
        val lines = SupportEmail.diagnosticLines(SupportProblem.NOT_FOUND, SenderKind.IPHONE, diag)
        val body = SupportEmail.body("prompt", SupportProblem.NOT_FOUND, SenderKind.IPHONE, diag)
        assertTrue(body.endsWith(lines.joinToString("\n")))
        assertTrue(lines.none { it.contains("PIN", ignoreCase = true) })
    }

    @Test fun wifiBandFromFrequency() {
        assertEquals("2.4", WifiBand.fromMhz(2437))
        assertEquals("5", WifiBand.fromMhz(5180))
        assertEquals("6", WifiBand.fromMhz(5955))
        assertEquals(null, WifiBand.fromMhz(-1))
        assertEquals(null, WifiBand.fromMhz(0))
    }

    @Test fun mailtoEncodesSpacesNewlinesAndAmpersands() {
        val uri = SupportEmail.mailtoUri("a b&c", "x\ny")
        assertEquals("mailto:${SupportEmail.ADDRESS}?subject=a%20b%26c&body=x%0Ay", uri)
    }

    @Test fun emailBodyCarriesLastExitAndLastSessionAfterTheBasics() {
        val d = diag.copy(
            lastExit = "Last exit: native crash, signal 11 (SIGSEGV), 2 min ago, was foreground service",
            lastSession = "Last session: started 3 min ago, lasted 41 s, end=none",
            logNoise = "Log filter: 4 repetitive IMGMapper HDR-metadata lines hidden",
            exitTrace = listOf("ANR trace: main thread blocked"),
        )
        val lines = SupportEmail.diagnosticLines(SupportProblem.DROPS, SenderKind.IPHONE, d)
        val sessions = lines.indexOfFirst { it.startsWith("Successful sessions:") }
        assertEquals(d.lastExit, lines[sessions + 1])
        assertEquals(d.lastSession, lines[sessions + 2])
        assertEquals(d.logNoise, lines.last())
        // the long trace goes to the attached report only, never into the mailto body
        assertFalse(lines.any { it.startsWith("ANR trace") })
        assertTrue(SupportEmail.reportHeader(SupportProblem.DROPS, SenderKind.IPHONE, d).contains("ANR trace: main thread blocked"))
    }

    @Test fun missingExitAndSessionAddNoLines() {
        val base = SupportEmail.diagnosticLines(SupportProblem.DROPS, SenderKind.IPHONE, diag)
        assertFalse(base.any { it.startsWith("Last exit") || it.startsWith("Last session") })
    }

    @Test fun tailUsesFloodProofKeyEventsAndKeepsOtherTagErrors() {
        fun l(ts: String, level: LogLevel, tag: String, msg: String) =
            LogLine(level, tag, "10-30 12:00:$ts  1  2 ${level.letter} $tag: $msg")
        val key = listOf(
            l("01.000", LogLevel.INFO, "AirplayNative", "stream size 1048x468"),
            l("05.000", LogLevel.INFO, "AirPlayService", "session ended: conn_reset:2"),
        )
        val main = listOf(
            l("03.000", LogLevel.ERROR, "AndroidRuntime", "FATAL EXCEPTION"),
            l("04.000", LogLevel.INFO, "IMGMapper", "noise"),
        )
        val out = SupportEmail.tailLines(main, key)
        assertEquals(listOf("AirplayNative", "AndroidRuntime", "AirPlayService"), out.map { it.tag })
    }
}
