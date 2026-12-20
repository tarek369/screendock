package com.cressu.screendock.renderer

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Bundle
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Decoder bench for issue #7: does this device's decoder keep up with a mode, and does feeding
 * it ever hold the (simulated) network thread?
 *
 * Self-contained: a synthetic moving picture is encoded on the device at the target size and
 * codec, converted to Annex-B bundles the way the native receiver delivers them (parameter sets
 * in front of the IDR), and fed through [VideoRenderer] at the target frame rate. There is no
 * recording of a real iPhone stream; real-sender behaviour is covered by the QA steps in the PR.
 *
 * Run: `./gradlew :app:connectedPlayDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.cressu.screendock.renderer.DecoderBenchTest`
 * Results go to logcat (tag DecoderBench) and the instrumentation status. Optional runner arguments:
 * `bench_w`, `bench_h`, `bench_fps`, `bench_codec` (avc|hevc) run one extra custom case.
 */
@RunWith(AndroidJUnit4::class)
class DecoderBenchTest {

    private data class Case(val width: Int, val height: Int, val fps: Int, val mime: String)

    private data class Result(
        val case: Case,
        val framesFed: Int,
        val framesShown: Long,
        val outFps: Double,
        val feedP99Ms: Double,
        val feedMaxMs: Double,
        val restarts: Int,
        val overflows: Int,
        val slow: Boolean,
        val decoder: String?,
    ) {
        fun line() = "bench ${case.width}x${case.height}@${case.fps} ${case.mime.substringAfter('/')} decoder=$decoder: " +
            "fed=$framesFed shown=$framesShown out=${"%.1f".format(outFps)}fps feedP99=${"%.2f".format(feedP99Ms)}ms " +
            "feedMax=${"%.2f".format(feedMaxMs)}ms restarts=$restarts overflows=$overflows slow=$slow"
    }

    /** The mode that broke the Galaxy A03s (Helio P35) in #7, as forced by the debug override. */
    @Test fun forcedModeH265_1048x468_at60() = runCase(Case(1048, 468, 60, MediaFormat.MIMETYPE_VIDEO_HEVC))

    /** What the receiver advertises first now: the native size at 30 fps, H.264. */
    @Test fun nativeSizeH264_1600x720_at30() = runCase(Case(1600, 720, 30, MediaFormat.MIMETYPE_VIDEO_AVC))

    @Test fun customCaseFromRunnerArguments() {
        val args = InstrumentationRegistry.getArguments()
        val w = args.getString("bench_w")?.toIntOrNull()
        val h = args.getString("bench_h")?.toIntOrNull()
        assumeTrue("no bench_w/bench_h given", w != null && h != null)
        val codec = if (args.getString("bench_codec") == "hevc") MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        runCase(Case(w!!, h!!, args.getString("bench_fps")?.toIntOrNull() ?: 30, codec))
    }

    private fun runCase(case: Case) {
        assumeTrue("no ${case.mime} encoder on this device", findEncoder(case) != null)
        val frames = encode(case, FRAME_COUNT)
        assertTrue("encoder produced no keyframe", frames.firstOrNull()?.key == true)
        val result = feed(case, frames)
        Log.i(TAG, result.line())
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("bench", result.line()) })

        // The point of #7: a codec start/stop must never be paid for on the network thread.
        assertTrue("feedFrame held the network thread for ${result.feedMaxMs} ms", result.feedMaxMs < MAX_FEED_MS)
        assertTrue("decoder showed no frame at all", result.framesShown > 0)
        assertEquals("decoder restarted during a clean stream", 0, result.restarts)
    }

    // ---- feed through the real renderer -----------------------------------------------------

    private fun feed(case: Case, frames: List<Annexb>): Result {
        VideoStatus.newSession()
        val renderer = VideoRenderer()
        val isH265 = case.mime == MediaFormat.MIMETYPE_VIDEO_HEVC
        val feedMs = ArrayList<Double>(frames.size)
        try {
            val periodNs = 1_000_000_000L / case.fps
            val t0 = System.nanoTime()
            frames.forEachIndexed { i, f ->
                val due = t0 + i * periodNs
                while (System.nanoTime() < due) Thread.sleep(0, 200_000)
                val s = System.nanoTime()
                renderer.feedFrame(f.data, i * periodNs, isH265)
                feedMs += (System.nanoTime() - s) / 1e6
            }
            val fedSeconds = (System.nanoTime() - t0) / 1e9
            Thread.sleep(SETTLE_MS)
            val status = VideoStatus.current()
            val sorted = feedMs.sorted()
            return Result(
                case = case,
                framesFed = frames.size,
                framesShown = renderer.frameCount,
                outFps = renderer.frameCount / (fedSeconds + SETTLE_MS / 1000.0),
                feedP99Ms = sorted[((sorted.size - 1) * 0.99).toInt()],
                feedMaxMs = sorted.last(),
                restarts = status.codecRestarts,
                overflows = status.overflows,
                slow = status.slowDecoder,
                decoder = status.decoderName,
            )
        } finally {
            renderer.release()
        }
    }

    // ---- synthetic stream -----------------------------------------------------------------------

    /** One access unit in Annex-B (parameter sets already in front of the IDR). */
    private class Annexb(val data: ByteArray, val key: Boolean)

    private fun findEncoder(case: Case): String? = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .firstOrNull { it.isEncoder && it.supportedTypes.any { t -> t.equals(case.mime, true) } }?.name

    private fun encode(case: Case, count: Int): List<Annexb> {
        val format = MediaFormat.createVideoFormat(case.mime, case.width, case.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, (case.width * case.height * case.fps * 0.12).toInt())
            setInteger(MediaFormat.KEY_FRAME_RATE, case.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 4) // like a phone: one IDR, then P-frames
        }
        val enc = MediaCodec.createByCodecName(findEncoder(case)!!)
        val out = ArrayList<Annexb>(count)
        var config = ByteArray(0)
        try {
            enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
            val info = MediaCodec.BufferInfo()
            var submitted = 0
            var inputDone = false
            var guard = 0
            while (out.size < count && guard++ < 20_000) {
                if (!inputDone) {
                    val idx = enc.dequeueInputBuffer(10_000)
                    if (idx >= 0) {
                        fillFrame(enc, idx, case, submitted)
                        val flags = if (submitted + 1 == count) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                        enc.queueInputBuffer(idx, 0, case.width * case.height * 3 / 2, submitted * 1_000_000L / case.fps, flags)
                        submitted++
                        inputDone = submitted == count
                    }
                }
                val o = enc.dequeueOutputBuffer(info, 10_000)
                if (o < 0) continue
                val buf = enc.getOutputBuffer(o)!!
                val bytes = ByteArray(info.size).also { buf.position(info.offset); buf.get(it) }
                enc.releaseOutputBuffer(o, false)
                when {
                    info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0 -> config = bytes
                    info.size > 0 -> {
                        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        val data = if (key) ByteArrayOutputStream().apply { write(config); write(bytes) }.toByteArray() else bytes
                        out += Annexb(data, key)
                    }
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally {
            runCatching { enc.stop() }
            enc.release()
        }
        return out
    }

    private fun fillFrame(enc: MediaCodec, index: Int, case: Case, n: Int) {
        val image = enc.getInputImage(index)!!
        val (y, u, v) = image.planes
        val yb = y.buffer
        for (row in 0 until case.height) {
            for (col in 0 until case.width) {
                // A diagonal gradient that scrolls, so every frame differs.
                yb.put(row * y.rowStride + col * y.pixelStride, (((col + row) * 3 + n * 7) and 0xFF).toByte())
            }
        }
        for (plane in listOf(u, v)) {
            val b = plane.buffer
            for (row in 0 until case.height / 2) for (col in 0 until case.width / 2) {
                b.put(row * plane.rowStride + col * plane.pixelStride, 128.toByte())
            }
        }
    }

    private companion object {
        const val TAG = "DecoderBench"
        const val FRAME_COUNT = 300
        const val SETTLE_MS = 1500L
        /** A feed call is microseconds of work; 100 ms would already stall a TCP stream. */
        const val MAX_FEED_MS = 100.0
    }
}
