package com.cressu.screendock.renderer

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Measures whether this device's video decoder keeps up with a mirroring mode ("Auto" quality).
 *
 * A short synthetic clip (one IDR + [GOP_FRAMES] - 1 P-frames) is encoded on the device at the
 * mode's size, then decoded [LOOPS] times as fast as the decoder goes, into an offscreen surface
 * that is never drawn. The steady decode rate is compared with the target rate plus
 * [AutoQuality.HEADROOM].
 *
 * Standalone on purpose: it does not use [VideoRenderer] or [VideoStatus] (both are global and
 * would trip the slow-decoder and last-session logic). It runs on the caller's thread, blocks,
 * and checks [cancelled] on every loop turn so a connecting sender gets the decoder back within
 * a few milliseconds.
 *
 * When the mode cannot be tested (no encoder for that size, which is common on TV boxes for 4K),
 * the decoder's own published numbers decide: performance points (Android 10+), then measured
 * achievable frame rates (Android 6+), then the declared size-and-rate support.
 */
class DecoderProbe(private val cancelled: () -> Boolean) {

    /** Best decode rate per size and codec in this run (60 and 30 fps reuse it). */
    private val measuredRates = HashMap<String, Double>()
    /** Encoded test clip per size and codec (a second run only decodes). */
    private val clips = HashMap<String, Clip>()
    /** Sizes already measured twice. */
    private val retried = HashSet<String>()

    enum class Source { MEASURED, SPECS }

    /** [fps] is the measured decode rate (MEASURED only). */
    data class Verdict(val pass: Boolean, val source: Source, val fps: Double?, val decoder: String?) {
        fun describe(w: Int, h: Int, target: Int, mime: String): String {
            val codec = if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC) "hevc" else "avc"
            val how = if (source == Source.MEASURED) "measured ${"%.0f".format(fps ?: 0.0)} fps" else "specs"
            return "${w}x$h@$target $codec ${if (pass) "ok" else "too slow"} ($how)"
        }
    }

    /** Null when [cancelled] fired. Never throws. [allowMeasure] false = published numbers only (time is up). */
    fun check(width: Int, height: Int, fps: Int, mime: String, allowMeasure: Boolean = true): Verdict? {
        val decoder = runCatching { defaultDecoder(mime) }.getOrNull() ?: return Verdict(false, Source.SPECS, null, null)
        val caps = runCatching { decoder.getCapabilitiesForType(mime).videoCapabilities }.getOrNull()
        // The decoder itself says no: no point testing (and some decoders crash on configure).
        if (caps != null && !declared(caps, width, height, fps)) return Verdict(false, Source.SPECS, null, decoder.name)
        val cacheKey = "${width}x$height/$mime"
        var measured = measuredRates[cacheKey] ?: if (!allowMeasure) null else safeMeasure(width, height, fps, mime)
        // A near miss for THIS rate is measured once more and the faster run kept: background
        // work only ever makes a decoder look slower, never faster.
        if (measured != null && allowMeasure && cacheKey !in retried && AutoQuality.isNearMiss(measured, fps) && !cancelled()) {
            retried += cacheKey
            val again = safeMeasure(width, height, fps, mime)
            Log.i(TAG, "probe ${width}x$height near miss for $fps fps: ${"%.0f".format(measured)} then ${again?.let { "%.0f".format(it) }} fps")
            if (again != null) measured = maxOf(measured, again)
        }
        if (measured != null) measuredRates[cacheKey] = measured
        if (cancelled()) return null
        if (measured != null) return Verdict(AutoQuality.passes(measured, fps), Source.MEASURED, measured, decoder.name)
        return Verdict(specs(caps, width, height, fps), Source.SPECS, null, decoder.name)
    }

    // ---- published numbers ------------------------------------------------------------------

    private fun specs(caps: MediaCodecInfo.VideoCapabilities?, w: Int, h: Int, fps: Int): Boolean {
        if (caps == null) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val points = runCatching { caps.supportedPerformancePoints }.getOrNull()
            if (!points.isNullOrEmpty()) {
                val want = MediaCodecInfo.VideoCapabilities.PerformancePoint(w, h, fps)
                return points.any { it.covers(want) }
            }
        }
        runCatching { caps.getAchievableFrameRatesFor(w, h) }.getOrNull()?.let { return it.upper >= fps }
        return declared(caps, w, h, fps)
    }

    private fun declared(caps: MediaCodecInfo.VideoCapabilities, w: Int, h: Int, fps: Int): Boolean =
        runCatching { caps.areSizeAndRateSupported(w, h, fps.toDouble()) }.getOrDefault(false)

    private fun defaultDecoder(mime: String): MediaCodecInfo? =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .firstOrNull { !it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, true) } }

    // ---- measurement -------------------------------------------------------------------------

    /**
     * Steady decode rate, or null when the mode cannot be tested here. When no encoder makes the
     * full size (phone panels are often wider than the encoder's 1920/2048 limit), the clip is
     * made at the largest size it can with the same shape and the rate is scaled by the pixel
     * count ([AutoQuality.scaledFps]); below [AutoQuality.MIN_TEST_PIXEL_SHARE] it is not tested.
     */
    private fun measure(w: Int, h: Int, fps: Int, mime: String): Double? {
        val key = "${w}x$h/$mime"
        val clip = clips[key] ?: run {
            val (encoder, tw, th) = findEncoder(mime, w, h) ?: return null
            encode(encoder, mime, tw, th, fps)?.also { clips[key] = it } ?: return null
        }
        if (cancelled()) return null
        val rate = decode(mime, clip.width, clip.height, fps, clip) ?: return null
        if (clip.width != w || clip.height != h) Log.i(TAG, "probe ${w}x$h tested at ${clip.width}x${clip.height}, scaled")
        return AutoQuality.scaledFps(rate, clip.width, clip.height, w, h)
    }

    private fun safeMeasure(w: Int, h: Int, fps: Int, mime: String): Double? =
        runCatching { measure(w, h, fps, mime) }
            .onFailure { Log.w(TAG, "probe ${w}x$h@$fps $mime failed", it) }
            .getOrNull()


    private class Clip(val width: Int, val height: Int, val config: ByteArray, val frames: List<ByteArray>)

    /** An encoder and the size it makes: [w]x[h] itself, or the largest same-shape size it supports. */
    private fun findEncoder(mime: String, w: Int, h: Int): Triple<String, Int, Int>? {
        val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, true) } }
        for (info in encoders) {
            val caps = runCatching { info.getCapabilitiesForType(mime).videoCapabilities }.getOrNull() ?: continue
            if (runCatching { caps.isSizeSupported(w, h) }.getOrDefault(false)) return Triple(info.name, w, h)
        }
        for (info in encoders) {
            val caps = runCatching { info.getCapabilitiesForType(mime).videoCapabilities }.getOrNull() ?: continue
            val size = AutoQuality.testSize(w, h, caps.supportedWidths.upper, caps.supportedHeights.upper) ?: continue
            if (runCatching { caps.isSizeSupported(size.first, size.second) }.getOrDefault(false)) {
                return Triple(info.name, size.first, size.second)
            }
        }
        return null
    }

    private fun encode(name: String, mime: String, w: Int, h: Int, fps: Int): Clip? {
        val format = MediaFormat.createVideoFormat(mime, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, (w.toLong() * h * fps * BITS_PER_PIXEL).toInt().coerceAtLeast(MIN_BITRATE))
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, IFRAME_INTERVAL_S) // one IDR, then P-frames
        }
        val enc = MediaCodec.createByCodecName(name)
        val frames = ArrayList<ByteArray>(GOP_FRAMES)
        var config = ByteArray(0)
        val deadline = SystemClock.elapsedRealtime() + ENCODE_BUDGET_MS
        try {
            enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
            val info = MediaCodec.BufferInfo()
            var submitted = 0
            val fill = PlaneFiller(w, h)
            while (frames.size < GOP_FRAMES) {
                if (cancelled() || SystemClock.elapsedRealtime() > deadline) return null
                if (submitted < GOP_FRAMES) {
                    val idx = enc.dequeueInputBuffer(TIMEOUT_US)
                    if (idx >= 0) {
                        val image = enc.getInputImage(idx) ?: return null
                        fill.fill(image, submitted)
                        val eos = if (submitted + 1 == GOP_FRAMES) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                        enc.queueInputBuffer(idx, 0, w * h * 3 / 2, submitted * 1_000_000L / fps, eos)
                        submitted++
                    }
                }
                val o = enc.dequeueOutputBuffer(info, TIMEOUT_US)
                if (o < 0) continue
                val buf = enc.getOutputBuffer(o)
                val bytes = ByteArray(info.size)
                if (buf != null) { buf.position(info.offset); buf.get(bytes) }
                enc.releaseOutputBuffer(o, false)
                when {
                    info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0 -> config = bytes
                    info.size > 0 -> frames += bytes
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally {
            runCatching { enc.stop() }
            runCatching { enc.release() }
        }
        return if (frames.size >= GOP_FRAMES / 2) Clip(w, h, config, frames) else null
    }

    /** Decodes the clip [LOOPS] times without drawing; returns the steady output rate. */
    private fun decode(mime: String, w: Int, h: Int, fps: Int, clip: Clip): Double? {
        val format = {
            MediaFormat.createVideoFormat(mime, w, h).apply {
                if (clip.config.isNotEmpty()) setByteBuffer("csd-0", ByteBuffer.wrap(clip.config))
            }
        }
        val texture = SurfaceTexture(0).apply { setDefaultBufferSize(w, h) }
        val surface = Surface(texture)
        val codec = MediaCodec.createDecoderByType(mime)
        val total = clip.frames.size * LOOPS
        val minSeconds = total / (fps * AutoQuality.HEADROOM)
        val deadline = SystemClock.elapsedRealtime() + maxOf(MIN_DECODE_BUDGET_MS, (minSeconds * 2_500).toLong())
        try {
            configureFast(codec, format, surface)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var fed = 0
            var out = 0
            var firstOutNs = 0L
            var lastOutNs = 0L
            val startNs = System.nanoTime()
            while (out < total) {
                if (cancelled()) return null
                if (SystemClock.elapsedRealtime() > deadline) break
                if (fed < total) {
                    val idx = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (idx >= 0) {
                        val data = clip.frames[fed % clip.frames.size]
                        val buf = codec.getInputBuffer(idx)
                        if (buf == null || buf.capacity() < data.size) return null
                        buf.clear(); buf.put(data)
                        codec.queueInputBuffer(idx, 0, data.size, fed * 1_000_000L / fps, 0)
                        fed++
                    }
                }
                val o = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                if (o >= 0) {
                    codec.releaseOutputBuffer(o, false)
                    val now = System.nanoTime()
                    if (out == 0) firstOutNs = now
                    lastOutNs = now
                    out++
                }
            }
            if (out < 2) return 0.0
            val steady = (out - 1) / ((lastOutNs - firstOutNs) / 1e9).coerceAtLeast(1e-3)
            // Ran out of time: the overall rate is the honest number (it is below target anyway).
            return if (out < total) out / ((System.nanoTime() - startNs) / 1e9) else steady
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            surface.release()
            texture.release()
        }
    }

    /**
     * Asks the decoder to clock up (operating rate hint), since the test feeds it faster than real
     * time and a decoder left at its idle clock would look slower than it is. Some decoders reject
     * the hint; then it is configured without it.
     */
    private fun configureFast(codec: MediaCodec, format: () -> MediaFormat, surface: Surface) {
        val fast = format().apply { setInteger(MediaFormat.KEY_OPERATING_RATE, OPERATING_RATE_HINT) }
        try {
            codec.configure(fast, surface, null, 0)
        } catch (e: Exception) {
            Log.i(TAG, "decoder rejected the operating-rate hint; testing without it (${e.javaClass.simpleName})")
            codec.reset()
            codec.configure(format(), surface, null, 0)
        }
    }

    /** Fills YUV planes in bulk (one row copy at a time): a moving diagonal gradient, grey chroma. */
    private class PlaneFiller(private val w: Int, private val h: Int) {
        private val ramp = ByteArray(w + h + GOP_FRAMES * 8) { ((it * 3) and 0xFF).toByte() }
        private val grey = ByteArray(w) { 128.toByte() }

        fun fill(image: android.media.Image, n: Int) {
            val (y, u, v) = image.planes
            val yb = y.buffer
            for (row in 0 until h) {
                val base = row * y.rowStride
                if (y.pixelStride == 1) {
                    yb.position(base)
                    yb.put(ramp, row + n * 8, minOf(w, yb.remaining()))
                } else {
                    for (col in 0 until w) yb.put(base + col * y.pixelStride, ramp[row + n * 8 + col])
                }
            }
            for (plane in listOf(u, v)) {
                val b = plane.buffer
                val span = (w / 2 - 1) * plane.pixelStride + 1
                for (row in 0 until h / 2) {
                    val base = row * plane.rowStride
                    if (base >= b.limit()) break
                    b.position(base)
                    b.put(grey, 0, minOf(span, grey.size, b.remaining()))
                }
            }
        }
    }

    private companion object {
        const val TAG = "AirplayQuality"
        const val GOP_FRAMES = 30
        const val LOOPS = 4
        const val IFRAME_INTERVAL_S = 60
        const val BITS_PER_PIXEL = 0.1
        const val MIN_BITRATE = 2_000_000
        const val TIMEOUT_US = 5_000L
        const val ENCODE_BUDGET_MS = 8_000L
        const val MIN_DECODE_BUDGET_MS = 2_500L
        /** Frames per second the decoder is asked to be ready for (well above any mirroring rate). */
        const val OPERATING_RATE_HINT = 240
    }
}
