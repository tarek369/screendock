package com.cressu.screendock.service

import android.content.Context
import android.util.Log
import com.cressu.screendock.renderer.VideoSnapshot
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * What the last mirroring session looked like and how it ended, kept across process death so a
 * support email can say "the app was killed 41 s into a session" instead of nothing.
 *
 * Written when a session starts, every 5 s while it runs, and when it ends. A session
 * that was never closed (`endReason == null`) means the process died under it: `end=none`.
 * Holds no addresses, names or identifiers.
 */
data class LastSession(
    val startedAtMs: Long,
    val updatedAtMs: Long,
    val codec: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val decoder: String = "",
    val framesReceived: Long = 0L,
    val framesShown: Long = 0L,
    val decoderErrors: Int = 0,
    val overflows: Int = 0,
    val codecRestarts: Int = 0,
    val maxFeedMs: Long = 0L,
    /** Why the session ended (see [EndReason]); null = never closed, the process most likely died. */
    val endReason: String? = null,
) {
    /** English "Last session: ..." line for the support email; [nowMs] is wall-clock time. */
    fun describe(nowMs: Long): String {
        val parts = mutableListOf("started ${ago(nowMs - startedAtMs)} ago")
        parts += "lasted ${duration(updatedAtMs - startedAtMs)}"
        if (codec.isNotEmpty()) parts += codec + if (width > 0) " ${width}x$height" else ""
        if (decoder.isNotEmpty()) parts += "decoder $decoder"
        parts += "$framesReceived frames received, $framesShown shown"
        if (decoderErrors > 0) parts += "$decoderErrors decoder error(s)"
        if (overflows > 0) parts += "$overflows overflow(s)"
        if (codecRestarts > 0) parts += "$codecRestarts decoder restart(s)"
        if (maxFeedMs >= 50L) parts += "longest feed $maxFeedMs ms"
        parts += "end=${endReason ?: "none"}"
        return "Last session: " + parts.joinToString(", ")
    }

    fun toMap(): Map<String, String> = mapOf(
        "startedAtMs" to startedAtMs.toString(), "updatedAtMs" to updatedAtMs.toString(),
        "codec" to codec, "width" to width.toString(), "height" to height.toString(),
        "decoder" to decoder, "framesReceived" to framesReceived.toString(),
        "framesShown" to framesShown.toString(), "decoderErrors" to decoderErrors.toString(),
        "overflows" to overflows.toString(), "codecRestarts" to codecRestarts.toString(),
        "maxFeedMs" to maxFeedMs.toString(), "endReason" to (endReason ?: ""),
    )

    companion object {
        fun fromMap(m: Map<String, String>): LastSession? {
            val started = m["startedAtMs"]?.toLongOrNull() ?: return null
            return LastSession(
                startedAtMs = started,
                updatedAtMs = m["updatedAtMs"]?.toLongOrNull() ?: started,
                codec = m["codec"].orEmpty(),
                width = m["width"]?.toIntOrNull() ?: 0,
                height = m["height"]?.toIntOrNull() ?: 0,
                decoder = m["decoder"].orEmpty(),
                framesReceived = m["framesReceived"]?.toLongOrNull() ?: 0L,
                framesShown = m["framesShown"]?.toLongOrNull() ?: 0L,
                decoderErrors = m["decoderErrors"]?.toIntOrNull() ?: 0,
                overflows = m["overflows"]?.toIntOrNull() ?: 0,
                codecRestarts = m["codecRestarts"]?.toIntOrNull() ?: 0,
                maxFeedMs = m["maxFeedMs"]?.toLongOrNull() ?: 0L,
                endReason = m["endReason"]?.takeIf { it.isNotEmpty() },
            )
        }

        /** Builds a record from the live video status. [width]/[height]: stream size once known, else advertised. */
        fun from(v: VideoSnapshot, startedAtMs: Long, nowMs: Long, endReason: String?): LastSession {
            val streaming = v.framesReceived > 0
            val w = if (v.streamWidth > 0) v.streamWidth else v.advertisedWidth
            val h = if (v.streamWidth > 0) v.streamHeight else v.advertisedHeight
            return LastSession(
                startedAtMs = startedAtMs,
                updatedAtMs = nowMs,
                codec = if (streaming) (if (v.h265Stream) "H.265" else "H.264") else "",
                width = if (streaming) w else 0,
                height = if (streaming) h else 0,
                decoder = v.decoderName.orEmpty(),
                framesReceived = v.framesReceived,
                framesShown = v.framesShown,
                decoderErrors = v.decoderErrors,
                overflows = v.overflows,
                codecRestarts = v.codecRestarts,
                maxFeedMs = v.maxFeedMs,
                endReason = endReason,
            )
        }

        fun ago(ms: Long): String {
            val s = (ms / 1000L).coerceAtLeast(0L)
            return when {
                s < 60 -> "${s} s"
                s < 3600 -> "${s / 60} min"
                s < 86_400 -> "${s / 3600} h"
                else -> "${s / 86_400} d"
            }
        }

        fun duration(ms: Long): String = ago(ms)
    }
}

/** Why a session ended, as recorded in [LastSession.endReason]. Short, fixed vocabulary. */
object EndReason {
    const val SENDER_DISCONNECTED = "sender_disconnected"
    fun connReset(reason: Int) = "conn_reset:$reason"
    const val FREE_LIMIT = "receiver_restart:free_limit"
    const val STOP_STREAMING = "receiver_restart:stop_streaming"
    const val SETTINGS = "receiver_restart:settings"
    const val RECEIVER_STOPPED = "receiver_stopped"
    fun lowerQuality(step: String) = "receiver_restart:lower_quality:$step"
}

/** SharedPreferences-backed holder for the single [LastSession] record. */
class LastSessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun read(): LastSession? = LastSession.fromMap(prefs.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap())

    /** Synchronous write (commit) so it survives a process kill right after; call off the main thread. */
    fun write(s: LastSession) {
        val e = prefs.edit().clear()
        s.toMap().forEach { (k, v) -> e.putString(k, v) }
        e.commit()
    }

    /**
     * Queues [write] on one background thread and returns at once. Writes run in call order.
     * Safe to call from the native connection thread: a commit (fsync) on a low-end phone's
     * storage can take tens of ms, which must never stall the AirPlay connection (issue #7).
     */
    fun writeAsync(s: LastSession) {
        writer.execute {
            runCatching { write(s) }.onFailure { Log.w(TAG, "could not save last session", it) }
        }
    }

    private companion object {
        const val FILE = "last_session"
        const val TAG = "AirPlayService"
        /** Shared by every store instance so all writes to the one file stay in order. */
        val writer: ExecutorService = Executors.newSingleThreadExecutor { r ->
            Thread(r, "LastSessionWriter").apply { isDaemon = true }
        }
    }
}
