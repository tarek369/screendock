package com.cressu.screendock.service

import android.graphics.Bitmap

/** Receiver states surfaced to the UI. */
enum class ReceiverState { IDLE, WAITING, CONNECTED }

/** What the connected sender is currently streaming. VIDEO = AirPlay video (HLS URL) playback. */
enum class MediaMode { NONE, MIRROR, AUDIO, VIDEO }

/**
 * Now-playing info for music/video casts. [cover] is downscaled to at most 512 px.
 * Senders report the position only now and then (track start, resume, seek), so
 * [positionSec] was measured at [progressAtMs] (SystemClock.elapsedRealtime) and, while
 * [playing], advances in real time: see [positionAt].
 */
data class NowPlaying(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val cover: Bitmap? = null,
    val positionSec: Float = 0f,
    val durationSec: Float = 0f,
    val playing: Boolean = true,
    val progressAtMs: Long = 0L,
) {
    /** Position at [nowMs], clamped to the duration. */
    fun positionAt(nowMs: Long): Float {
        if (!playing || progressAtMs <= 0L || durationSec <= 0f) return positionSec
        val elapsed = (nowMs - progressAtMs).coerceAtLeast(0L) / 1000f
        return (positionSec + elapsed).coerceAtMost(durationSec)
    }
}

/** Pure reducers for [NowPlaying] (unit-tested). */
object NowPlayingReducer {
    /** New metadata. The old cover is kept only when the album is unchanged; progress resets on a new track. */
    fun withMetadata(old: NowPlaying?, title: String?, artist: String?, album: String?): NowPlaying {
        if (old != null && old.title == title && old.artist == artist && old.album == album) return old
        val keepCover = old != null && album != null && old.album == album
        return NowPlaying(title, artist, album, if (keepCover) old?.cover else null, 0f, 0f)
    }

    /** Degenerate progress (duration <= 0, sent on pause) is ignored. A report means playing. */
    fun withProgress(old: NowPlaying?, positionSec: Float, durationSec: Float, nowMs: Long): NowPlaying {
        val base = old ?: NowPlaying()
        if (durationSec <= 0f || positionSec < 0f) return base
        return base.copy(positionSec = positionSec, durationSec = durationSec, playing = true, progressAtMs = nowMs)
    }

    /** Sender FLUSH (pause / seek / skip): freeze the position where it is. */
    fun paused(old: NowPlaying?, nowMs: Long): NowPlaying? {
        if (old == null || !old.playing) return old
        return old.copy(positionSec = old.positionAt(nowMs), playing = false, progressAtMs = nowMs)
    }

    /** Audio flowing again after a pause without a fresh progress report: resume counting. */
    fun resumed(old: NowPlaying?, nowMs: Long): NowPlaying? {
        if (old == null || old.playing) return old
        return old.copy(playing = true, progressAtMs = nowMs)
    }

    fun withCover(old: NowPlaying?, cover: Bitmap?): NowPlaying = (old ?: NowPlaying()).copy(cover = cover)
}

/** What kind of device a sender is, from its AirPlay model string (unit-tested). */
object SenderKind {
    /** "MacBookAir10,1", "Mac14,2", "iMac21,1", "Macmini9,1", "MacPro7,1"; "Music" = macOS Music (AirPlay 1). */
    fun isMac(model: String): Boolean {
        val m = model.trim()
        return m.startsWith("Mac") || m.startsWith("iMac") || m == "Music"
    }
}
