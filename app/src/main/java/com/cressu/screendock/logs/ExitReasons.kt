package com.cressu.screendock.logs

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build

/**
 * "Why did the app process last die?" from the system's own record (API 30+): crash, native
 * crash, ANR, killed for memory, user swipe... A support case where an iPhone "connects, then
 * drops" cannot be told apart from the app being killed without it.
 */
object ExitReasons {
    /** One historical exit, reduced to what the report needs. Pure; unit-tested. */
    data class Exit(
        val reason: Int,
        val description: String?,
        val timestampMs: Long,
        val importance: Int,
    )

    /** English "Last exit: ..." line; null when the system has no record. [nowMs] is wall-clock. */
    fun describe(e: Exit?, nowMs: Long): String? {
        e ?: return null
        val parts = mutableListOf(reasonLabel(e.reason))
        e.description?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += LogRedactor.redact(it.take(MAX_DESCRIPTION)) }
        parts += "${ago(nowMs - e.timestampMs)} ago"
        parts += importanceLabel(e.importance)
        return "Last exit: " + parts.joinToString(", ")
    }

    fun reasonLabel(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_EXIT_SELF -> "exited itself"
        ApplicationExitInfo.REASON_SIGNALED -> "killed by signal"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "killed: low memory"
        ApplicationExitInfo.REASON_CRASH -> "crash (Java exception)"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
        ApplicationExitInfo.REASON_ANR -> "ANR (app not responding)"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "initialization failure"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission change"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive resource usage"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "stopped by user"
        ApplicationExitInfo.REASON_USER_STOPPED -> "user stopped (force stop)"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency died"
        ApplicationExitInfo.REASON_OTHER -> "killed by system (other)"
        else -> "unknown ($reason)"
    }

    fun importanceLabel(importance: Int): String = when {
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "was foreground"
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "was foreground service"
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "was visible"
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "was background service"
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> "was cached"
        else -> "importance $importance"
    }

    private fun ago(ms: Long): String {
        val s = (ms / 1000L).coerceAtLeast(0L)
        return when {
            s < 60 -> "$s s"
            s < 3600 -> "${s / 60} min"
            s < 86_400 -> "${s / 3600} h"
            else -> "${s / 86_400} d"
        }
    }

    /** Newest exit of this app's previous processes; null below API 30 or when none is recorded. */
    fun latest(context: Context): ApplicationExitInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
        }.getOrNull()
    }

    /** "Last exit:" line for the support email; null when unavailable. */
    fun line(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val info = latest(context) ?: return null
        return describe(Exit(info.reason, info.description, info.timestamp, info.importance), System.currentTimeMillis())
    }

    /**
     * First [MAX_TRACE_LINES] redacted lines of an ANR trace (API 31+; plain text). Native
     * crash traces are protobuf tombstones, unreadable here, so only ANRs are expanded.
     */
    fun anrTrace(context: Context): List<String> {
        val info = latest(context) ?: return emptyList()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || info.reason != ApplicationExitInfo.REASON_ANR) return emptyList()
        return runCatching {
            info.traceInputStream?.bufferedReader()?.useLines { seq ->
                seq.take(MAX_TRACE_LINES).map { "ANR trace: " + LogRedactor.redact(it) }.toList()
            }.orEmpty()
        }.getOrDefault(emptyList())
    }

    private const val MAX_DESCRIPTION = 120
    const val MAX_TRACE_LINES = 20
}
