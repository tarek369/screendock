package com.cressu.screendock.renderer

import java.util.concurrent.atomic.AtomicReference

/**
 * What the mirroring video path did this session, for support emails and for the
 * no-picture help / automatic quality fallback. Holds no addresses or identifiers.
 */
data class VideoSnapshot(
    val advertisedWidth: Int = 0,
    val advertisedHeight: Int = 0,
    val advertisedFps: Int = 0,
    val h265Advertised: Boolean = false,
    val decoderName: String? = null,
    val h265Stream: Boolean = false,
    val streamWidth: Int = 0,
    val streamHeight: Int = 0,
    val framesReceived: Long = 0L,
    val framesShown: Long = 0L,
    val decoderErrors: Int = 0,
    /** Times the decoder backlog overflowed (frames dropped, decoder restarted) this session. */
    val overflows: Int = 0,
    /** Times the decoder was stopped and created again this session (overflow, error, new SPS). */
    val codecRestarts: Int = 0,
    /** Longest time one [VideoRenderer.feedFrame] call kept the native network thread, in ms. */
    val maxFeedMs: Long = 0L,
    /** The decoder could not keep up with the stream this session (see [SlowDecoderDetector]). */
    val slowDecoder: Boolean = false,
    /** No decoder at all could be started for the stream. */
    val decoderStartFailed: Boolean = false,
    /** SystemClock.elapsedRealtime of the session's first received frame; 0 = none yet. */
    val firstFrameAtMs: Long = 0L,
) {
    /** English "Video: ..." line for the support email / log report header; null if never used. */
    fun describe(): String? {
        if (advertisedWidth <= 0 && framesReceived == 0L) return null
        val parts = mutableListOf(
            "advertised ${advertisedWidth}x$advertisedHeight@$advertisedFps" +
                if (h265Advertised) " +H.265" else "",
        )
        if (framesReceived > 0) {
            parts += "stream ${if (h265Stream) "H.265" else "H.264"}" +
                if (streamWidth > 0) " ${streamWidth}x$streamHeight" else ""
            parts += "decoder ${decoderName ?: "none"}"
            parts += "$framesReceived frames received, $framesShown shown"
        }
        if (decoderErrors > 0) parts += "$decoderErrors decoder error(s)"
        if (overflows > 0) parts += "$overflows backlog overflow(s)"
        if (codecRestarts > 0) parts += "$codecRestarts decoder restart(s)"
        if (maxFeedMs >= SLOW_FEED_MS) parts += "longest feed ${maxFeedMs} ms"
        if (slowDecoder) parts += "decoder too slow for this stream"
        if (decoderStartFailed) parts += "no decoder could start"
        return "Video: " + parts.joinToString(", ")
    }
}

/** A feed call that held the network thread this long (ms) is worth mentioning in a report. */
const val SLOW_FEED_MS = 50L

/** Process-wide holder; every write replaces the snapshot. */
object VideoStatus {
    private val ref = AtomicReference(VideoSnapshot())

    fun current(): VideoSnapshot = ref.get()

    fun update(transform: (VideoSnapshot) -> VideoSnapshot) {
        while (true) {
            val old = ref.get()
            if (ref.compareAndSet(old, transform(old))) return
        }
    }

    /** New sender session: keep what is advertised, forget the previous session's counters. */
    fun newSession() = update {
        VideoSnapshot(
            advertisedWidth = it.advertisedWidth,
            advertisedHeight = it.advertisedHeight,
            advertisedFps = it.advertisedFps,
            h265Advertised = it.h265Advertised,
        )
    }
}

/** What to do about a mirroring session that shows no picture (pure, unit-tested). */
object NoPicturePolicy {
    enum class Verdict { OK, WAIT, HINT, FALLBACK }

    /** Show the "No picture?" help after this long without a shown frame. */
    const val HINT_AFTER_MS = 6_000L
    /** Lower quality automatically when this many frames arrived and none could be shown... */
    const val FALLBACK_MIN_FRAMES = 60L
    /** ...for at least this long since the first frame arrived. */
    const val FALLBACK_AFTER_MS = 5_000L

    fun evaluate(s: VideoSnapshot, sessionStartMs: Long, nowMs: Long): Verdict {
        if (s.framesShown > 0) return Verdict.OK
        if (s.decoderStartFailed) return Verdict.FALLBACK
        if (s.framesReceived >= FALLBACK_MIN_FRAMES && s.firstFrameAtMs > 0 &&
            nowMs - s.firstFrameAtMs >= FALLBACK_AFTER_MS
        ) {
            return Verdict.FALLBACK
        }
        return if (nowMs - sessionStartMs >= HINT_AFTER_MS) Verdict.HINT else Verdict.WAIT
    }
}

/** One step down in requested quality, or null when there is nothing left to lower. */
data class QualityStep(val maxWidth: Int, val maxHeight: Int, val maxFps: Int, val h265: Boolean, val reason: String)

object QualityFallback {
    private const val SAFE_W = 1920
    private const val SAFE_H = 1080
    private const val SAFE_FPS = 30
    private const val LOW_W = 1280
    private const val LOW_H = 720

    /**
     * Next safer request: H.265 off (H.264 is the most robust) -> at most 1080p -> 30 fps -> at most 720p.
     *
     * Each step is judged against what was really ADVERTISED, not against the settings: the
     * mode chooser may already have dropped H.265, capped the size or lowered the rate, and a
     * step that changes only the stored setting changes nothing for the sender (issue #7: on the
     * A03s "h265_off" and "30fps" were both no-ops). [advertisedW]/[advertisedH]/[advertisedFps]
     * 0 = unknown (the settings decide); [maxWidth]/[maxHeight] 0 = "Native".
     */
    fun next(
        maxWidth: Int,
        maxHeight: Int,
        maxFps: Int,
        h265: Boolean,
        advertisedW: Int,
        advertisedH: Int,
        advertisedFps: Int = 0,
        h265Advertised: Boolean = h265,
    ): QualityStep? {
        val w = if (advertisedW > 0) advertisedW else maxWidth
        val h = if (advertisedH > 0) advertisedH else maxHeight
        val fps = if (advertisedFps > 0) advertisedFps else maxFps
        val big = maxOf(w, h) > SAFE_W || minOf(w, h) > SAFE_H
        if (h265Advertised) {
            return QualityStep(if (big) SAFE_W else maxWidth, if (big) SAFE_H else maxHeight, fps, false, "h265_off")
        }
        // The effective rate is kept: saving the settings' 60 here would raise the load when 30 was advertised.
        if (big) return QualityStep(SAFE_W, SAFE_H, fps, false, "1080p")
        if (fps > SAFE_FPS) return QualityStep(maxWidth, maxHeight, SAFE_FPS, false, "30fps")
        // A 1280x720 box: the sender fits its own screen inside (a 1600x720 phone gets ~1280x576).
        if (maxOf(w, h) > LOW_W || minOf(w, h) > LOW_H) return QualityStep(LOW_W, LOW_H, fps, false, "720p")
        return null
    }
}
