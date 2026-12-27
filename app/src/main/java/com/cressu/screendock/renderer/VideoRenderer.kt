package com.cressu.screendock.renderer

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "AirplayVideo"

private const val FPS_WINDOW_NS = 1_000_000_000L
// Generous: macOS delivers a burst of ~30 frames that piled up while the decoder was
// starting (~350 ms). A 16-frame cap overflowed on that burst, discarded the only
// keyframe, and left the screen black (macOS rarely re-sends an IDR for a static screen).
private const val MAX_QUEUED_FRAMES = 240
private const val MAX_QUEUED_BYTES = 24L * 1024 * 1024
private const val RESTART_BACKOFF_NS = 500_000_000L
private const val STATS_WINDOW_MS = 5_000L

/** A codec start waiting for (or running on) the "VideoDecoder" thread. */
private class PendingStart(val mime: String, val seed: ByteArray, val isH265: Boolean)

/**
 * Decodes decrypted Annex-B NAL bundles (H.264 or H.265) with an **asynchronous**
 * [MediaCodec] into the [VideoPipeline]'s input surface.
 *
 * **Latency model**: input is queued on the codec's `onInputBufferAvailable`
 * callback and output is released the instant `onOutputBufferAvailable` fires,
 * with `releaseOutputBuffer(idx, true)` (render immediately). Mirroring is
 * interactive, so we deliberately do NOT pace frames against their PTS: macOS only
 * sends frames when the screen changes, and PTS pacing (or draining output only
 * when the next input arrives) would hold the last update back.
 *
 * **Overflow**: incoming frames go through a [BoundedFrameQueue]; if the decoder
 * falls behind, the backlog is dropped and the decoder restarts from the last keyframe
 * rather than feeding a gapped P-frame chain.
 *
 * **Recovery**: the last keyframe bundle is refreshed on every IDR. A codec error
 * (or a parameter-set change, e.g. rotation) restarts the decoder from it.
 *
 * **Threading** (support case #7: starting/stopping a codec on the network thread stalled the
 * TCP stream and the iPhone dropped the connection):
 *  - [feedFrame] runs on a native pthread and only takes [queueLock] for a few field updates:
 *    it queues the frame and, when the decoder must (re)start, posts a start request. It never
 *    touches the codec and never waits for it.
 *  - Every codec start/stop/restart, the input pump and the stats tick run on the "VideoDecoder"
 *    [HandlerThread], with codec state guarded by [codecLock].
 *  - Lock order is always [codecLock] then [queueLock]; neither is held across the other thread's work.
 * No exception is ever propagated to native (NFR-6).
 */
class VideoRenderer {

    private val pipeline = VideoPipeline()

    /** Guards codec objects and input buffers. Held on the decoder thread (and by [release]). */
    private val codecLock = Any()
    /** Guards the hand-off from the network thread: frame queue, keyframe seed and start requests. */
    private val queueLock = Any()
    private val callbackThread = HandlerThread("VideoDecoder").apply { start() }
    private val callbackHandler = Handler(callbackThread.looper)

    // ---- guarded by codecLock ----------------------------------------------
    private var codec: MediaCodec? = null
    @Volatile private var released = false
    private val freeInputs = ArrayDeque<Int>()
    /** Decoder that worked after the default one failed to start; tried first next time (per MIME). */
    private val fallbackDecoder = HashMap<String, String>()
    private var lastFpsTimeNs = 0L
    private var framesSinceLastFps = 0
    private var codecStartsThisSession = 0
    private var pumpScheduled = false
    // Audio measurably lands ~40-60 ms after its slot (AudioTrack + output path), so
    // video targets the same slot shifted by that much to line up with what is heard.
    private val playoutClock = PlayoutClock(PlayoutClock.DEFAULT_LATENCY_NS + AUDIO_PATH_LAG_NS)
    private var syncDbgCount = 0

    // ---- written under codecLock, read lock-free by the network thread ---------
    @Volatile private var codecReady = false
    @Volatile private var activeMime: String? = null
    @Volatile private var activeParams: ByteArray? = null

    // ---- guarded by queueLock ------------------------------------------------
    private val frameQueue = BoundedFrameQueue(MAX_QUEUED_FRAMES, MAX_QUEUED_BYTES)
    private var lastKeyframe: ByteArray? = null
    private var lastKeyframeMime: String? = null
    private var lastStartFailNs = 0L
    private var pendingStart: PendingStart? = null
    /** Start requests posted and not finished yet (queued or running on the decoder thread). */
    private var startsOutstanding = 0

    // ---- network thread only ----------------------------------------------------
    private var frameDbgCount = 0L
    private val arrivalStats = ArrivalStats()

    // ---- diagnostics ---------------------------------------------------------------
    private val statsInFrames = AtomicInteger()
    private val overflowCount = AtomicInteger()
    private val restartCount = AtomicInteger()
    @Volatile private var maxFeedNs = 0L
    private val tickStarted = AtomicBoolean(false)
    private val pumpPosted = AtomicBoolean(false)
    private var statsOutAtWindowStart = 0L
    private var statsWindowStartNs = 0L
    private val slowDetector = SlowDecoderDetector()

    /**
     * True while the sender is streaming audio. Only then is video held back to the
     * shared playout clock (lip sync); a silent desktop mirror stays at minimum latency.
     */
    @Volatile var audioActive: () -> Boolean = { false }

    @Volatile var frameCount: Long = 0L
        private set
    @Volatile var fps: Float = 0f
        private set

    private val _videoSize = MutableStateFlow(VideoSize.UNKNOWN)

    /** Visible (crop-corrected) size of the decoded picture; [VideoSize.UNKNOWN] until known. */
    val videoSize: StateFlow<VideoSize> = _videoSize.asStateFlow()

    /** How the picture maps to the display. Settable at runtime from any thread. */
    var scaleMode: ScaleMode
        get() = pipeline.scaleMode
        set(value) { pipeline.scaleMode = value }

    init {
        // Bring the EGL pipeline up eagerly so the codec's input surface exists
        // before the first frame lands on the native thread.
        pipeline.start()
    }

    /** Set the display surface (UI thread). `null` blanks output without touching the codec. */
    fun setSurface(surface: Surface?) = pipeline.setDisplaySurface(surface)

    /** Source aspect (width/height) of the visible picture; 0 until the codec reports it. */
    fun videoAspect(): Float = pipeline.videoAspect

    /**
     * Feed one decrypted Annex-B NAL bundle (possibly SPS/PPS/IDR together).
     * Called on a NATIVE thread. Never blocks on the decoder.
     */
    fun feedFrame(data: ByteArray, ptsNs: Long, isH265: Boolean) {
        if (data.isEmpty() || released) return
        VideoStatus.update {
            it.copy(
                framesReceived = it.framesReceived + 1,
                h265Stream = isH265,
                firstFrameAtMs = if (it.firstFrameAtMs == 0L) SystemClock.elapsedRealtime() else it.firstFrameAtMs,
            )
        }
        val startNs = System.nanoTime()
        try {
            enqueue(data, ptsNs / 1000L, isH265)
        } catch (t: Throwable) {
            Log.e(TAG, "feedFrame error; restarting decoder from last keyframe", t)
            runCatching { requestRestart() }
        }
        statsInFrames.incrementAndGet()
        recordFeed(System.nanoTime() - startNs)
        ensureStatsTick()
    }

    /** Longest feed duration (a call that holds the network thread is what #7 was about). */
    private fun recordFeed(feedNs: Long) {
        if (feedNs <= maxFeedNs) return
        maxFeedNs = feedNs
        val ms = feedNs / 1_000_000L
        if (ms >= SLOW_FEED_MS) {
            VideoStatus.update { it.copy(maxFeedMs = maxOf(it.maxFeedMs, ms)) }
            Log.w(TAG, "feedFrame held the network thread for $ms ms")
        }
    }

    /** Reset codec on session boundaries (drops the decoder and cached keyframe). Returns at once. */
    fun reset() {
        synchronized(queueLock) {
            frameQueue.clear()
            lastKeyframe = null
            lastKeyframeMime = null
            pendingStart = null
            lastStartFailNs = 0L
            // Posted while holding queueLock so it runs before any start the next session requests.
            callbackHandler.post(resetTask)
        }
    }

    /** Runs on the decoder thread. */
    private val resetTask = Runnable {
        callbackHandler.removeCallbacks(statsTick)
        tickStarted.set(false)
        synchronized(codecLock) {
            if (released) return@Runnable
            invalidateCodecLocked()
            lastFpsTimeNs = 0L
            framesSinceLastFps = 0
            codecStartsThisSession = 0
        }
        statsInFrames.set(0)
        overflowCount.set(0)
        restartCount.set(0)
        maxFeedNs = 0L
        slowDetector.reset()
    }

    /** Release the codec, callback thread and EGL pipeline. Idempotent. */
    fun release() {
        synchronized(codecLock) {
            if (released) return
            released = true
            invalidateCodecLocked()
        }
        synchronized(queueLock) {
            frameQueue.clear()
            pendingStart = null
        }
        callbackHandler.removeCallbacksAndMessages(null)
        callbackThread.quitSafely()
        pipeline.release()
    }

    // ---- feed path (network thread; never touches the codec) ------------------------

    private fun enqueue(data: ByteArray, ptsUs: Long, isH265: Boolean) {
        arrivalStats.record(ptsUs * 1000L, System.currentTimeMillis() * 1_000_000L, System.nanoTime())?.let {
            Log.i(TAG, "video arrival lead: min=${it.minMs}ms avg=${it.avgMs}ms max=${it.maxMs}ms (${it.count} frames)")
        }
        val mime = if (isH265) MIME_HEVC else MIME_AVC
        val key = AnnexB.isKeyframe(data, isH265)
        val newParams = if (key) AnnexB.paramSets(data, isH265) else null
        val frame = VideoFrame(data, ptsUs, key)

        if (frameDbgCount < 30 || frameDbgCount % 256 == 0L) {
            Log.d(TAG, "frame dbg #$frameDbgCount len=${data.size} h265=$isH265 key=$key " +
                "codec=$codecReady q=${frameQueue.size()}")
        }
        frameDbgCount++

        var postStart = false
        synchronized(queueLock) {
            // Refresh the recovery seed on EVERY keyframe (rotation changes the SPS).
            if (key) {
                lastKeyframe = data
                lastKeyframeMime = mime
            }
            val paramsChanged = key && codecReady && activeMime == mime &&
                newParams?.let { !it.contentEquals(activeParams) } == true
            val needsStart = !codecReady || activeMime != mime || paramsChanged
            if (needsStart) {
                if (startsOutstanding > 0) {
                    // A start is already queued or running. A newer keyframe makes a better seed.
                    if (key && pendingStart != null) {
                        pendingStart = PendingStart(mime, data, isH265)
                        frameQueue.clear()
                    }
                    frameQueue.offer(frame)
                    return
                }
                val seed = if (key) data else lastKeyframe?.takeIf { lastKeyframeMime == mime }
                if (seed == null) return // never saw a keyframe; wait for one
                val now = System.nanoTime()
                if (!key && now - lastStartFailNs < RESTART_BACKOFF_NS) return
                frameQueue.clear()
                if (!key) {
                    // Re-prime the decoder with the stale keyframe so it has a reference.
                    Log.w(TAG, "codec restarting from stale keyframe; picture may glitch until next IDR")
                    frameQueue.offer(VideoFrame(seed, ptsUs, true))
                } else if (paramsChanged) {
                    Log.i(TAG, "parameter sets changed; decoder restarting")
                }
                frameQueue.offer(frame)
                postStartLocked(PendingStart(mime, seed, isH265))
                return
            }
            if (frameQueue.offer(frame) == OfferResult.OVERFLOWED) {
                // Don't wait for a fresh IDR (macOS may never send one): restart from the
                // last keyframe. A brief glitch beats a black screen.
                val n = overflowCount.incrementAndGet()
                VideoStatus.update { it.copy(overflows = it.overflows + 1) }
                Log.w(TAG, "decoder backlog overflow #$n; restarting from last keyframe")
                postStart = restartFromLastKeyframeLocked()
                if (postStart) return
            }
        }
        requestPump()
    }

    /** Queue a start request for the decoder thread. Caller holds [queueLock]. */
    private fun postStartLocked(p: PendingStart) {
        pendingStart = p
        startsOutstanding++
        callbackHandler.post(startTask)
    }

    /**
     * Drop the backlog and restart the decoder from the last keyframe (overflow, codec error).
     * Caller holds [queueLock]. Returns true when a start was posted.
     */
    private fun restartFromLastKeyframeLocked(): Boolean {
        frameQueue.clear()
        val seed = lastKeyframe ?: return false
        val mime = lastKeyframeMime ?: return false
        frameQueue.offer(VideoFrame(seed, 0L, true))
        if (startsOutstanding > 0 && pendingStart != null) return true // the queued start uses a seed already
        if (startsOutstanding > 0) return false // running now; it will pump the re-queued keyframe
        postStartLocked(PendingStart(mime, seed, mime == MIME_HEVC))
        return true
    }

    private fun requestRestart() {
        synchronized(queueLock) { restartFromLastKeyframeLocked() }
    }

    private fun requestPump() {
        if (pumpPosted.compareAndSet(false, true)) callbackHandler.post(pumpTask)
    }

    // ---- decoder thread tasks --------------------------------------------------------

    private val startTask = Runnable {
        var ok = false
        try {
            synchronized(codecLock) {
                val p = synchronized(queueLock) { pendingStart.also { pendingStart = null } }
                if (p != null && !released) {
                    try {
                        invalidateCodecLocked()
                        ok = startCodecLocked(p.mime, p.seed, p.isH265)
                    } catch (t: Throwable) {
                        Log.e(TAG, "decoder start failed", t)
                        runCatching { invalidateCodecLocked() }
                    }
                } else {
                    ok = true // nothing to do: superseded by reset/release
                }
            }
        } finally {
            synchronized(queueLock) {
                startsOutstanding = (startsOutstanding - 1).coerceAtLeast(0)
                if (!ok) lastStartFailNs = System.nanoTime()
            }
        }
        if (ok) pumpTask.run()
    }

    private val pumpTask = Runnable {
        pumpPosted.set(false)
        synchronized(codecLock) {
            if (!released) runCatching { pumpInputLocked() }.onFailure { Log.e(TAG, "pump failed", it) }
        }
    }

    /** Every [STATS_WINDOW_MS]: the "video: in/out fps" line and the slow-decoder check. */
    private val statsTick = object : Runnable {
        override fun run() {
            if (released || !tickStarted.get()) return
            val now = System.nanoTime()
            val secs = ((now - statsWindowStartNs) / 1e9).coerceAtLeast(0.001)
            val inFps = statsInFrames.getAndSet(0) / secs
            val shown = frameCount
            val outFps = (shown - statsOutAtWindowStart) / secs
            statsOutAtWindowStart = shown
            statsWindowStartNs = now
            val queued = frameQueue.size()
            Log.i(TAG, "video: in ${"%.1f".format(inFps)} fps, out ${"%.1f".format(outFps)} fps, " +
                "queue $queued, overflows ${overflowCount.get()}, restarts ${restartCount.get()}")
            slowDetector.onTick(inFps, outFps, overflowCount.get(), anyFrameShown = VideoStatus.current().framesShown > 0)?.let { reason ->
                Log.w(TAG, "decoder cannot keep up ($reason): in ${"%.1f".format(inFps)} fps, " +
                    "out ${"%.1f".format(outFps)} fps, overflows ${overflowCount.get()}")
                VideoStatus.update { it.copy(slowDecoder = true) }
            }
            callbackHandler.postDelayed(this, STATS_WINDOW_MS)
        }
    }

    private fun ensureStatsTick() {
        if (!tickStarted.compareAndSet(false, true)) return
        statsWindowStartNs = System.nanoTime()
        statsOutAtWindowStart = frameCount
        callbackHandler.postDelayed(statsTick, STATS_WINDOW_MS)
    }

    /** Move queued frames into free codec input buffers. Caller holds [codecLock]. */
    private fun pumpInputLocked() {
        val c = codec ?: return
        while (freeInputs.isNotEmpty()) {
            // A queued start will clear the backlog and replace this codec: don't feed the old one.
            val head = synchronized(queueLock) { if (pendingStart != null) return; frameQueue.peek() } ?: return
            // Lip sync: feed the decoder just before the frame's slot on the shared
            // playout clock (holding compressed input never starves output buffers).
            val delayNs = playoutClock.delayNs(head.ptsUs * 1000L)
            val holdMs = AvSyncPolicy.videoHoldMs(delayNs?.minus(DECODE_LEAD_NS), audioActive())
            if (syncDbgCount < 40 || syncDbgCount % 600 == 0) {
                Log.d(TAG, "av sync: video delay=${delayNs?.div(1_000_000L)}ms hold=${holdMs}ms audio=${audioActive()}")
            }
            syncDbgCount++
            if (holdMs > 0L) {
                schedulePumpLocked(holdMs)
                return
            }
            val frame = synchronized(queueLock) { if (pendingStart != null) return; frameQueue.poll() } ?: return
            val idx = freeInputs.removeFirst()
            val buf = c.getInputBuffer(idx)
            if (buf == null || buf.capacity() < frame.data.size) {
                // Return the slot empty and avoid feeding a gapped chain.
                Log.w(TAG, "input buffer too small (${buf?.capacity()} < ${frame.data.size}); dropping to next IDR")
                c.queueInputBuffer(idx, 0, 0, frame.ptsUs, 0)
                frameQueue.markCorrupt()
                continue
            }
            buf.clear()
            buf.put(frame.data)
            c.queueInputBuffer(idx, 0, frame.data.size, frame.ptsUs, 0)
        }
    }

    private fun schedulePumpLocked(delayMs: Long) {
        if (pumpScheduled) return
        pumpScheduled = true
        callbackHandler.postDelayed({
            synchronized(codecLock) {
                pumpScheduled = false
                if (!released) runCatching { pumpInputLocked() }.onFailure { Log.e(TAG, "scheduled pump failed", it) }
            }
        }, delayMs)
    }

    // ---- codec lifecycle -----------------------------------------------------

    private fun startCodecLocked(mime: String, keyData: ByteArray, isH265: Boolean): Boolean {
        val surface = pipeline.inputSurface
        if (surface == null) {
            Log.w(TAG, "startCodec: pipeline input surface not ready")
            return false
        }
        val dec = createWithFallback(mime, keyData, isH265, surface) ?: return false
        val decName = runCatching { dec.name }.getOrNull()
        val isRestart = codecStartsThisSession++ > 0
        if (isRestart) restartCount.incrementAndGet()
        VideoStatus.update {
            it.copy(decoderName = decName, codecRestarts = if (isRestart) it.codecRestarts + 1 else it.codecRestarts)
        }
        freeInputs.clear()
        codec = dec
        activeMime = mime
        activeParams = AnnexB.paramSets(keyData, isH265)
        codecReady = true // last: the network thread reads these without a lock
        Log.i(TAG, "Created $mime decoder (async, render-immediately)")
        return true
    }

    /**
     * Default decoder (low-latency, then plain); if it cannot start, other decoders for the
     * MIME type incl. software ones (c2.android.* / OMX.google.*). Strict hardware decoders
     * reject configs beyond their real limits. (Adapted from jqssun/android-airplay-server
     * PR #31, GPL-3.0.) Returns null when nothing starts.
     */
    private fun createWithFallback(mime: String, keyData: ByteArray, isH265: Boolean, surface: Surface): MediaCodec? {
        fallbackDecoder[mime]?.let { name ->
            runCatching { return createConfigured(mime, keyData, isH265, surface, lowLatency = false, codecName = name) }
                .onFailure { Log.w(TAG, "remembered decoder $name failed ($it)"); fallbackDecoder.remove(mime) }
        }
        try {
            return createConfigured(mime, keyData, isH265, surface, lowLatency = true)
        } catch (e: Exception) {
            Log.w(TAG, "low-latency decoder start failed ($e); retrying without")
        }
        try {
            return createConfigured(mime, keyData, isH265, surface, lowLatency = false)
        } catch (e: Exception) {
            Log.w(TAG, "default $mime decoder failed ($e); trying fallback decoders")
        }
        for (name in DecoderCaps.fallbackDecoders(mime, DecoderCaps.defaultDecoderName(mime))) {
            try {
                val dec = createConfigured(mime, keyData, isH265, surface, lowLatency = false, codecName = name)
                Log.i(TAG, "using fallback decoder $name for $mime")
                fallbackDecoder[mime] = name
                return dec
            } catch (e: Exception) {
                Log.w(TAG, "fallback decoder $name failed ($e)")
            }
        }
        Log.e(TAG, "Failed to create any $mime decoder")
        VideoStatus.update { it.copy(decoderStartFailed = true) }
        return null
    }

    /** Create, configure and start a decoder; releases it on ANY failure before rethrowing. */
    private fun createConfigured(
        mime: String, keyData: ByteArray, isH265: Boolean, surface: Surface, lowLatency: Boolean,
        codecName: String? = null,
    ): MediaCodec {
        val dec = if (codecName != null) MediaCodec.createByCodecName(codecName) else MediaCodec.createDecoderByType(mime)
        try {
            dec.setCallback(DecoderCallback(), callbackHandler)
            dec.configure(buildFormat(mime, lowLatency, keyData, isH265), surface, null, 0)
            dec.start()
            return dec
        } catch (t: Throwable) {
            runCatching { dec.release() }
            throw t
        }
    }

    private fun buildFormat(mime: String, lowLatency: Boolean, keyData: ByteArray, isH265: Boolean): MediaFormat =
        MediaFormat().apply {
            setString(MediaFormat.KEY_MIME, mime)
            // Hints only: surface-mode configure needs nonzero dims; real size comes from csd.
            setInteger(MediaFormat.KEY_WIDTH, 1920)
            setInteger(MediaFormat.KEY_HEIGHT, 1080)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            // No KEY_OPERATING_RATE: a max-throughput hint wedges some Qualcomm decoders
            // (c2.qti.hevc) before their first output frame -> permanent black screen.
            // (Adapted from jqssun/android-airplay-server PR #40, GPL-3.0.)
            setInteger(MediaFormat.KEY_ALLOW_FRAME_DROP, 1)
            if (lowLatency) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            if (isH265) {
                AnnexB.extractNals(keyData, AnnexB.HEVC_PARAM_TYPES, true)
                    ?.let { setByteBuffer("csd-0", ByteBuffer.wrap(it)) }
            } else {
                AnnexB.extractNals(keyData, AnnexB.AVC_SPS, false)
                    ?.let { setByteBuffer("csd-0", ByteBuffer.wrap(it)) }
                AnnexB.extractNals(keyData, AnnexB.AVC_PPS, false)
                    ?.let { setByteBuffer("csd-1", ByteBuffer.wrap(it)) }
            }
        }

    /** Stop + release the current codec. Safe to call repeatedly. Caller holds [codecLock]. */
    private fun invalidateCodecLocked() {
        codecReady = false
        val c = codec
        codec = null
        activeMime = null
        activeParams = null
        freeInputs.clear()
        if (c != null) {
            runCatching { c.stop() }.onFailure { Log.w(TAG, "codec.stop failed", it) }
            runCatching { c.release() }.onFailure { Log.w(TAG, "codec.release failed", it) }
        }
    }

    // ---- callbacks (callbackThread) -------------------------------------------

    private inner class DecoderCallback : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) = guarded(c) {
            freeInputs.addLast(index)
            pumpInputLocked()
        }

        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) = guarded(c) {
            val render = info.size > 0
            c.releaseOutputBuffer(index, render) // render immediately: lowest mirroring latency
            if (render) bumpStatsLocked()
        }

        override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) = guarded(c) {
            val size = VideoGeometry.visibleSize(
                format.intOrNull(MediaFormat.KEY_WIDTH) ?: 0,
                format.intOrNull(MediaFormat.KEY_HEIGHT) ?: 0,
                format.intOrNull("crop-left") ?: -1,
                format.intOrNull("crop-right") ?: -1,
                format.intOrNull("crop-top") ?: -1,
                format.intOrNull("crop-bottom") ?: -1,
            )
            Log.i(TAG, "decoder output format: $format -> visible ${size.width}x${size.height}")
            if (size.width > 0) {
                pipeline.videoAspect = size.aspect
                _videoSize.value = size
                VideoStatus.update { it.copy(streamWidth = size.width, streamHeight = size.height) }
            }
        }

        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
            Log.e(TAG, "MediaCodec error (recoverable=${e.isRecoverable} transient=${e.isTransient})", e)
            VideoStatus.update { it.copy(decoderErrors = it.decoderErrors + 1) }
            synchronized(codecLock) { if (released || c !== codec) return }
            // Queued as a separate task: don't tear the codec down inside its own callback.
            runCatching { requestRestart() }.onFailure { Log.e(TAG, "codec recovery failed", it) }
        }

        private inline fun guarded(c: MediaCodec, block: () -> Unit) {
            synchronized(codecLock) {
                if (released || c !== codec) return
                try {
                    block()
                } catch (t: Throwable) {
                    Log.e(TAG, "decoder callback failed; invalidating codec", t)
                    invalidateCodecLocked()
                }
            }
        }
    }

    private fun MediaFormat.intOrNull(key: String): Int? =
        if (containsKey(key)) getInteger(key) else null

    private fun bumpStatsLocked() {
        frameCount++
        VideoStatus.update { it.copy(framesShown = it.framesShown + 1) }
        framesSinceLastFps++
        val now = System.nanoTime()
        if (lastFpsTimeNs == 0L) {
            lastFpsTimeNs = now
            framesSinceLastFps = 0
            return
        }
        val elapsedNs = now - lastFpsTimeNs
        if (elapsedNs >= FPS_WINDOW_NS) {
            fps = framesSinceLastFps * 1_000_000_000f / elapsedNs.toFloat()
            lastFpsTimeNs = now
            framesSinceLastFps = 0
        }
    }

    private companion object {
        const val MIME_AVC = "video/avc"
        const val MIME_HEVC = "video/hevc"
        /** Typical hardware decode time: queue input this early so output lands on time. */
        const val DECODE_LEAD_NS = 30_000_000L
        /** Measured on OnePlus Pad 3 (2026-10-23): audio delay−queued ≈ −45 ms. */
        const val AUDIO_PATH_LAG_NS = 50_000_000L
    }
}
