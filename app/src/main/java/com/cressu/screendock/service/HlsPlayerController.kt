package com.cressu.screendock.service

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import com.cressu.screendock.bridge.NativeBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Owns the ExoPlayer used for AirPlay video (YouTube etc.). All player access happens on the
 * main looper; the public methods may be called from any thread (native httpd thread) and only
 * post work, so [play] returns immediately as the native contract requires.
 *
 * Playback info is PUSHED to native every [TICK_MS] ms and on each state change via
 * [NativeBridge.updateHlsPlaybackInfo]; duration -1 signals a fatal error to the sender.
 *
 * A clip that plays to its END is NOT reported as finished: it pauses on the last frame and keeps
 * reporting its real duration/position, so the sender decides what comes next (the next Short, or
 * /stop). Sending the -1 sentinel there made iOS tear down the WHOLE AirPlay session after every
 * short video. (Adapted from jqssun/android-airplay-server PR #95, GPL-3.0.)
 */
class HlsPlayerController(
    context: Context,
    private val handleProvider: () -> Long,
    /** Invoked on the main thread when playback failed for good (a natural END does not finish). */
    private val onFinished: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private val _player = MutableStateFlow<Player?>(null)
    /** Non-null while a video is loaded; the UI renders it with a PlayerView. */
    val player: StateFlow<Player?> = _player
    private var volume = 1f // main thread only

    // Main-thread only.
    private var exo: ExoPlayer? = null
    private var generation = 0
    private var retriedWithH264 = false
    private var seekGesture = SeekGesture()

    private val tick = object : Runnable {
        override fun run() {
            val p = exo ?: return
            push(p)
            main.postDelayed(this, TICK_MS)
        }
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            val p = exo ?: return
            if (state == Player.STATE_ENDED) {
                // Paused at the end; the sender sees rate 0 at position == duration and decides.
                p.playWhenReady = false
                Log.i(TAG, "HLS clip ended; paused at end, waiting for the sender")
            }
            push(p)
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) { exo?.let(::push) }
        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) { exo?.let(::push) }
        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "HLS playback error: ${error.errorCodeName}", error)
            val p = exo ?: return
            if (HlsRetryPolicy.shouldRetryWithH264(error.errorCode, retriedWithH264)) {
                // Many streams offer HEVC variants that weak (TV box) decoders reject next to
                // H.264 variants they play fine: retry once preferring H.264 before giving up.
                // (Adapted from jqssun/android-airplay-server PR #68, GPL-3.0.)
                retriedWithH264 = true
                Log.i(TAG, "decoder error; retrying once with H.264 preferred")
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .setPreferredVideoMimeType(MimeTypes.VIDEO_H264)
                    .build()
                p.prepare()
                return
            }
            finish(p)
        }
    }

    @OptIn(UnstableApi::class)
    fun play(location: String, startPositionSec: Float) {
        main.post {
            releaseOnMain()
            val gen = ++generation
            retriedWithH264 = false
            seekGesture = SeekGesture()
            // Decoder fallback: if the preferred decoder fails to init, try the next one for the
            // format. (Adapted from jqssun/android-airplay-server PR #68, GPL-3.0.)
            val renderers = DefaultRenderersFactory(appContext).setEnableDecoderFallback(true)
            val p = ExoPlayer.Builder(appContext, renderers)
                .setHandleAudioBecomingNoisy(true)
                .build()
            p.setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                /* handleAudioFocus = */ true,
            )
            p.addListener(listener)
            p.volume = volume
            exo = p
            p.setMediaItem(MediaItem.fromUri(location), (startPositionSec.coerceAtLeast(0f) * 1000f).toLong())
            p.playWhenReady = true
            p.prepare()
            _player.value = p
            main.post(tick)
            Log.i(TAG, "HLS play gen=$gen start=${startPositionSec}s")
        }
    }

    fun stop() { main.post { releaseOnMain() } }

    /** Sender volume as a linear gain (0..1); remembered for the next video. */
    fun setVolume(linear: Float) {
        main.post {
            volume = linear.coerceIn(0f, 1f)
            exo?.volume = volume
        }
    }

    /** Release on the main thread and wait (bounded) so no push can follow. Never call from main. */
    fun stopAndWait(timeoutMs: Long = 2000L) {
        if (Looper.myLooper() == Looper.getMainLooper()) { releaseOnMain(); return }
        val latch = java.util.concurrent.CountDownLatch(1)
        main.post { try { releaseOnMain() } finally { latch.countDown() } }
        latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    fun scrub(positionSec: Float) {
        val now = SystemClock.elapsedRealtime()
        main.post {
            val p = exo ?: return@post
            seekGesture = seekGesture.jumped(p.playWhenReady, now)
            p.seekTo((positionSec.coerceAtLeast(0f) * 1000f).toLong())
        }
    }

    /** rate 1.0 = play, 0.0 = pause (sender may send other positive rates). */
    fun setRate(rate: Float) {
        val now = SystemClock.elapsedRealtime()
        main.post {
            val p = exo ?: return@post
            if (rate > 0f) {
                seekGesture = SeekGesture()
                // Paused at the end (see STATE_ENDED): "play" from the sender means replay.
                if (p.playbackState == Player.STATE_ENDED) p.seekTo(0L)
                p.setPlaybackSpeed(rate.coerceIn(0.25f, 4f))
                p.playWhenReady = true
            } else if (seekGesture.resumesOnPause(now)) {
                Log.i(TAG, "pause right after a jump: continuing to play")
                seekGesture = SeekGesture()
                p.playWhenReady = true
            } else {
                seekGesture = seekGesture.paused(p.playWhenReady, now)
                p.playWhenReady = false
            }
            push(p)
        }
    }

    /** Release everything; safe from any thread, does not block. */
    fun release() { main.post { releaseOnMain() } }

    // ---- main thread ----

    private fun finish(p: ExoPlayer) {
        val h = handleProvider()
        NativeBridge.updateHlsPlaybackInfo(h, -1.0, 0.0, 0f, false)
        if (exo === p) {
            releaseOnMain()
            onFinished()
        }
    }

    private fun releaseOnMain() {
        main.removeCallbacks(tick)
        val p = exo ?: return
        exo = null
        _player.value = null
        try {
            p.removeListener(listener)
            p.stop()
            p.release()
        } catch (t: Throwable) {
            Log.w(TAG, "player release failed", t)
        }
    }

    private fun push(p: ExoPlayer) {
        val h = handleProvider()
        val state = p.playbackState
        val live = p.isCurrentMediaItemLive
        val durMs = p.duration
        val durationSec = if (live || durMs == C.TIME_UNSET || durMs < 0) 0.0 else durMs / 1000.0
        val positionSec = (p.currentPosition.coerceAtLeast(0L)) / 1000.0
        val ready = HlsRetryPolicy.reportReady(state, live, durationSec)
        val rate = if (p.playWhenReady && state == Player.STATE_READY) p.playbackParameters.speed else 0f
        NativeBridge.updateHlsPlaybackInfo(h, durationSec, positionSec, rate, ready)
    }

    private companion object {
        const val TAG = "AirPlayHls"
        const val TICK_MS = 250L
    }
}

/**
 * The iPhone YouTube app sends a jump as rate=0, /scrub, rate=0 and never a rate=1: the receiver is
 * expected to continue by itself. Obeying that closing rate=0 left the video paused until the user
 * pressed play. Only a jump in a video that was playing counts, and only the rate=0 right behind it.
 * (Idea from serezhka/java-airplay, MIT, which also holds the pause open for a following jump.)
 */
internal data class SeekGesture(private val pausedAtMs: Long? = null, private val jumpedAtMs: Long? = null) {

    fun paused(wasPlaying: Boolean, nowMs: Long): SeekGesture =
        if (wasPlaying) SeekGesture(pausedAtMs = nowMs) else copy(jumpedAtMs = null)

    fun jumped(playing: Boolean, nowMs: Long): SeekGesture {
        val wasPlaying = playing || (pausedAtMs != null && nowMs - pausedAtMs <= PAUSE_TO_JUMP_MS)
        return copy(jumpedAtMs = if (wasPlaying) nowMs else null)
    }

    /** True when a rate=0 arriving now only closes a jump. */
    fun resumesOnPause(nowMs: Long): Boolean = jumpedAtMs != null && nowMs - jumpedAtMs <= JUMP_TO_PAUSE_MS

    private companion object {
        /** Recorded here: 100-150 ms; java-airplay saw up to 1.8 s. */
        const val PAUSE_TO_JUMP_MS = 2_500L
        /** Recorded: 14-21 ms. */
        const val JUMP_TO_PAUSE_MS = 500L
    }
}

/** Pure decisions for [HlsPlayerController] (unit-tested). */
internal object HlsRetryPolicy {
    /** Media3 decoder error codes (ERROR_CODE_DECODER_*, ERROR_CODE_DECODING_*) live in 4000..4999. */
    private val DECODER_ERRORS = 4000..4999

    fun shouldRetryWithH264(errorCode: Int, alreadyRetried: Boolean): Boolean =
        !alreadyRetried && errorCode in DECODER_ERRORS

    /**
     * readyToPlay for the sender. A clip paused at its END still counts as ready (with its real
     * duration) so the sender does not read it as a failed load.
     */
    fun reportReady(state: Int, live: Boolean, durationSec: Double): Boolean = when {
        live -> state == Player.STATE_READY
        else -> (state == Player.STATE_READY || state == Player.STATE_ENDED) && durationSec > 0.0
    }
}
