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
    /** When [cover] arrived and when the sender last reported progress (elapsedRealtime, 0 = never). */
    val coverAtMs: Long = 0L,
    val reportAtMs: Long = 0L,
    /** Hash of the bytes [cover] was decoded from: recognises a cover the sender sends again. */
    val coverKey: Int = 0,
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
    /**
     * iPhones announce a track as cover, progress, title within ~20 ms (recorded, AirPlay/1015.8.1).
     * So a cover or progress report this fresh when the title arrives belongs to the NEW track.
     */
    const val BURST_MS = 1_000L

    fun sameBurst(itemAtMs: Long, nowMs: Long): Boolean = itemAtMs > 0L && nowMs - itemAtMs <= BURST_MS

    /** New metadata. The cover stays when the album is unchanged; otherwise only what [sameBurst] brought is kept. */
    fun withMetadata(old: NowPlaying?, title: String?, artist: String?, album: String?, nowMs: Long): NowPlaying {
        if (old == null) return NowPlaying(title, artist, album)
        if (old.title == title && old.artist == artist && old.album == album) return old
        val keepCover = (album != null && old.album == album) || sameBurst(old.coverAtMs, nowMs)
        val base = if (sameBurst(old.reportAtMs, nowMs)) old else NowPlaying()
        return base.copy(
            title = title, artist = artist, album = album,
            cover = if (keepCover) old.cover else null,
            coverAtMs = if (keepCover) old.coverAtMs else 0L,
            coverKey = if (keepCover) old.coverKey else 0,
        )
    }

    /** Degenerate progress (duration <= 0, sent on pause) is ignored. A report means playing. */
    fun withProgress(old: NowPlaying?, positionSec: Float, durationSec: Float, nowMs: Long): NowPlaying {
        val base = old ?: NowPlaying()
        if (durationSec <= 0f || positionSec < 0f) return base
        return base.copy(
            positionSec = positionSec, durationSec = durationSec, playing = true,
            progressAtMs = nowMs, reportAtMs = nowMs,
        )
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

    /** [arrivedAtMs] is when the bytes came in, not when decoding finished. */
    fun withCover(old: NowPlaying?, cover: Bitmap?, arrivedAtMs: Long, key: Int): NowPlaying =
        (old ?: NowPlaying()).copy(cover = cover, coverAtMs = arrivedAtMs, coverKey = key)

    /**
     * The picture on screen is already this one. On a skip an iPhone may send the OLD cover again right
     * before the new title: counting that as fresh would leave it on a next track without artwork.
     */
    fun isShown(now: NowPlaying?, key: Int): Boolean = now?.cover != null && now.coverKey == key
}

/** What kind of device a sender is, from its AirPlay model string (unit-tested). */
object SenderKind {
    /** "MacBookAir10,1", "Mac14,2", "iMac21,1", "Macmini9,1", "MacPro7,1"; "Music" = macOS Music (AirPlay 1). */
    fun isMac(model: String): Boolean {
        val m = model.trim()
        return m.startsWith("Mac") || m.startsWith("iMac") || m == "Music"
    }
}
