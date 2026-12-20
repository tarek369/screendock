package com.cressu.screendock.ui

import com.cressu.screendock.logs.LogLevel
import com.cressu.screendock.logs.LogNoise
import com.cressu.screendock.logs.LogLine
import java.net.URLEncoder

/** Pure, Android-free logic for the "nothing connected" help card and the support email (unit-tested). */

object ConnectHelpPolicy {
    /** How long the receiver sits ready with no sender before the help card replaces the guide. */
    const val DELAY_MS = 120_000L

    /**
     * Only first-timers get the card: anyone with a successful session already
     * knows how to connect, and the card would nag them every time they idle.
     */
    fun shouldShow(ready: Boolean, waitedMs: Long, successfulSessions: Int, dismissed: Boolean): Boolean =
        ready && !dismissed && successfulSessions == 0 && waitedMs >= DELAY_MS
}

object WifiBand {
    /** "2.4" / "5" / "6" GHz for a channel frequency in MHz; null when unknown. */
    fun fromMhz(mhz: Int): String? = when (mhz) {
        in 2400..2500 -> "2.4"
        in 4900..5899 -> "5"
        in 5925..7125 -> "6"
        else -> null
    }
}

enum class SupportProblem(val summary: String) {
    NOT_FOUND("device doesn't appear"),
    DROPS("connects, then drops"),
    BLACK_SCREEN("black screen"),
    NO_SOUND("no sound"),
    OTHER("other problem"),
}

enum class SenderKind(val label: String) {
    IPHONE("iPhone"),
    IPAD("iPad"),
    MAC("Mac"),
}

/** Everything the support email reports about this install. No IPs, names or identifiers. */
data class SupportDiagnostics(
    val appVersion: String,
    val versionCode: Long,
    val pro: Boolean,
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdkInt: Int,
    val network: String,
    val vpnOn: Boolean,
    val receiverRunning: Boolean,
    val resolution: String,
    val fps: Int,
    val successfulSessions: Int,
    /** [com.cressu.screendock.discovery.DiscoverySnapshot.describe] lines; empty when unknown. */
    val discovery: List<String> = emptyList(),
    /** [com.cressu.screendock.renderer.VideoSnapshot.describe]; null when no mirroring happened. */
    val video: String? = null,
    /** [com.cressu.screendock.logs.LogCapture.statusLine]; null while log capture is healthy. */
    val logStatus: String? = null,
    /** [com.cressu.screendock.logs.LogCapture.noiseLine]; null when no noise lines were hidden. */
    val logNoise: String? = null,
    /** [com.cressu.screendock.logs.ExitReasons.line]: why the app's previous process ended; null if unknown. */
    val lastExit: String? = null,
    /** [com.cressu.screendock.service.LastSession.describe]; null before any session. */
    val lastSession: String? = null,
    /** "Auto quality: …" (test result, limit); null in Custom. */
    val quality: String? = null,
    /** First lines of an ANR trace; only added to the attached log report, not the email body. */
    val exitTrace: List<String> = emptyList(),
    /** Store build: "play" or "amazon" (BuildConfig.FLAVOR); empty in tests. */
    val store: String = "",
)

object SupportEmail {
    const val ADDRESS = "tarek@cressu.com"

    fun subject(problem: SupportProblem, sender: SenderKind): String =
        "ScreenDock: ${problem.summary} (${sender.label})"

    /**
     * [prompt] is the localized "tell us what happened" line; the diagnostics
     * block stays English so every report reads the same on our side.
     */
    fun body(prompt: String, problem: SupportProblem, sender: SenderKind, d: SupportDiagnostics): String =
        (listOf(prompt, "", "", "--- Please keep the details below ---") + diagnosticLines(problem, sender, d))
            .joinToString("\n")

    /** English "Key: value" lines describing this install; also used as the attached log file's header. */
    fun diagnosticLines(problem: SupportProblem, sender: SenderKind, d: SupportDiagnostics): List<String> {
        val receiver = if (d.receiverRunning) "running, ${d.resolution} @ ${d.fps} fps" else "stopped"
        return listOf(
            "Problem: ${problem.summary}",
            "Sender: ${sender.label}",
            "App: ScreenDock ${d.appVersion} (${d.versionCode}), ${if (d.pro) "Pro" else "Free"}" +
                if (d.store.isEmpty()) "" else ", ${d.store}",
            "Device: ${d.manufacturer} ${d.model}",
            "Android: ${d.androidRelease} (API ${d.sdkInt})",
            "Network: ${d.network}, VPN ${if (d.vpnOn) "on" else "off"}",
            "Receiver: $receiver",
            "Successful sessions: ${d.successfulSessions}",
        ) + listOfNotNull(d.lastExit, d.lastSession, d.quality) + d.discovery + listOfNotNull(d.video, d.logStatus, d.logNoise)
    }

    /** Header of the attached log report: the email lines plus the (longer) exit trace. */
    fun reportHeader(problem: SupportProblem, sender: SenderKind, d: SupportDiagnostics): List<String> =
        diagnosticLines(problem, sender, d) + d.exitTrace

    /** Lines inlined into the email body when no email app accepts an attachment. */
    const val LOG_TAIL_LINES = 60

    /**
     * The lines worth inlining: ScreenDock's own tags plus any error (crashes come from other
     * tags), so UI touch noise can't push receiver lines out. Falls back to all lines when the
     * app logged nothing. At most [LOG_TAIL_LINES], newest last.
     *
     * [keyEvents] is the log buffer's flood-proof ring of ScreenDock's own INFO+ lines. When it
     * has lines they replace the app-tag lines of [lines] (the ring survives floods that evict
     * them from the main buffer); errors from other tags (crashes) still come from [lines], and
     * the two are merged by timestamp.
     */
    fun tailLines(lines: List<LogLine>, keyEvents: List<LogLine> = emptyList()): List<LogLine> {
        if (keyEvents.isNotEmpty()) {
            val errors = lines.filter { it.level == LogLevel.ERROR && !LogNoise.isAppTag(it.tag) }
            // threadtime lines start with "MM-DD HH:MM:SS.mmm", which sorts chronologically.
            return (keyEvents + errors).sortedBy { it.raw.take(TIMESTAMP_CHARS) }.takeLast(LOG_TAIL_LINES)
        }
        val useful = lines.filter { line -> line.level == LogLevel.ERROR || LogNoise.isAppTag(line.tag) }
        return useful.ifEmpty { lines }.takeLast(LOG_TAIL_LINES)
    }

    private const val TIMESTAMP_CHARS = 18

    /** Appends the last [LOG_TAIL_LINES] (already redacted) log lines to [body]; unchanged when there are none. */
    fun withLogTail(body: String, redactedLines: List<String>): String {
        if (redactedLines.isEmpty()) return body
        val tail = redactedLines.takeLast(LOG_TAIL_LINES)
        return body + "\n\n--- Last ${tail.size} log lines ---\n" + tail.joinToString("\n")
    }

    /** RFC 6068 mailto: spaces as %20 (not '+', which mail apps show literally). */
    fun mailtoUri(subject: String, body: String): String =
        "mailto:$ADDRESS?subject=${encode(subject)}&body=${encode(body)}"

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
