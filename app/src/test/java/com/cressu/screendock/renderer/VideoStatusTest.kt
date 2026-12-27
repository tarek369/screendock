package com.cressu.screendock.renderer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoStatusTest {
    private val adv = VideoSnapshot(advertisedWidth = 3840, advertisedHeight = 2160, advertisedFps = 60, h265Advertised = true)

    @Test fun `describe covers advertised, stream, decoder and counts`() {
        assertNull(VideoSnapshot().describe())
        assertEquals("Video: advertised 3840x2160@60 +H.265", adv.describe())
        val s = adv.copy(
            decoderName = "c2.qti.avc.decoder", streamWidth = 1920, streamHeight = 1080,
            framesReceived = 300, framesShown = 0, decoderErrors = 2,
        )
        assertEquals(
            "Video: advertised 3840x2160@60 +H.265, stream H.264 1920x1080, decoder c2.qti.avc.decoder, " +
                "300 frames received, 0 shown, 2 decoder error(s)",
            s.describe(),
        )
        assertTrue(adv.copy(framesReceived = 5, decoderStartFailed = true).describe()!!.endsWith("no decoder could start"))
    }

    @Test fun `no picture verdicts`() {
        val start = 1_000L
        assertEquals(NoPicturePolicy.Verdict.OK, NoPicturePolicy.evaluate(adv.copy(framesShown = 1), start, 99_000L))
        assertEquals(NoPicturePolicy.Verdict.WAIT, NoPicturePolicy.evaluate(adv, start, 4_000L))
        assertEquals(NoPicturePolicy.Verdict.HINT, NoPicturePolicy.evaluate(adv, start, 8_000L))
        assertEquals(NoPicturePolicy.Verdict.FALLBACK, NoPicturePolicy.evaluate(adv.copy(decoderStartFailed = true), start, 1_500L))
        // frames arriving but none shown: fall back after 5 s of them
        val stuck = adv.copy(framesReceived = 200, firstFrameAtMs = 2_000L)
        assertEquals(NoPicturePolicy.Verdict.WAIT, NoPicturePolicy.evaluate(stuck, start, 6_900L))
        assertEquals(NoPicturePolicy.Verdict.FALLBACK, NoPicturePolicy.evaluate(stuck, start, 7_000L))
        // too few frames (sender idle) never triggers the automatic fallback
        assertEquals(NoPicturePolicy.Verdict.HINT, NoPicturePolicy.evaluate(adv.copy(framesReceived = 10, firstFrameAtMs = 2_000L), start, 60_000L))
    }

    @Test fun `quality steps down h265, then 1080p, then 30 fps, then stops`() {
        val s1 = QualityFallback.next(3840, 2160, 60, true, 3840, 2160)!!
        assertEquals(QualityStep(1920, 1080, 60, false, "h265_off"), s1)
        val native4k = QualityFallback.next(0, 0, 60, false, 3392, 2400)!!
        assertEquals(QualityStep(1920, 1080, 60, false, "1080p"), native4k)
        val smallH265 = QualityFallback.next(0, 0, 60, true, 1600, 720)!!
        assertEquals(QualityStep(0, 0, 60, false, "h265_off"), smallH265)
        assertEquals(QualityStep(1920, 1080, 30, false, "30fps"), QualityFallback.next(1920, 1080, 60, false, 1920, 1080))
        assertEquals(QualityStep(1280, 720, 30, false, "720p"), QualityFallback.next(1920, 1080, 30, false, 1920, 1080))
        assertEquals(QualityStep(1280, 720, 30, false, "720p"), QualityFallback.next(0, 0, 30, false, 1600, 720))
        assertNull(QualityFallback.next(1280, 720, 30, false, 1280, 720))
    }

    @Test fun `fallback steps from what was advertised, not from the settings`() {
        // A03s: settings say Native + H.265 + 60 fps, but 1600x720@30 without H.265 was advertised.
        // "h265_off" and "30fps" would change nothing: the real step is 720p.
        assertEquals(
            QualityStep(1280, 720, 30, false, "720p"),
            QualityFallback.next(0, 0, 60, true, 1600, 720, advertisedFps = 30, h265Advertised = false),
        )
        // H.265 wanted but not advertised, 60 fps advertised: the effective step is the frame rate.
        assertEquals(
            QualityStep(0, 0, 30, false, "30fps"),
            QualityFallback.next(0, 0, 60, true, 1600, 720, advertisedFps = 60, h265Advertised = false),
        )
        // 4K requested, decoder capped it to 1080p: "1080p" would be a no-op, so lower the rate.
        assertEquals(
            QualityStep(3840, 2160, 30, false, "30fps"),
            QualityFallback.next(3840, 2160, 60, false, 1920, 1080, advertisedFps = 60, h265Advertised = false),
        )
        // Native 2400x1080 advertised at 30: "1080p" keeps 30, it must not save the settings' 60.
        assertEquals(
            QualityStep(1920, 1080, 30, false, "1080p"),
            QualityFallback.next(0, 0, 60, false, 2400, 1080, advertisedFps = 30, h265Advertised = false),
        )
        assertEquals(
            QualityStep(0, 0, 30, false, "h265_off"),
            QualityFallback.next(0, 0, 60, true, 1600, 720, advertisedFps = 30, h265Advertised = true),
        )
    }

    @Test fun describeMentionsOverflowsRestartsAndSlowFeeds() {
        val s = adv.copy(framesReceived = 10, framesShown = 10, overflows = 3, codecRestarts = 3, maxFeedMs = 850)
        assertTrue(s.describe()!!.endsWith("3 backlog overflow(s), 3 decoder restart(s), longest feed 850 ms"))
        // a quick feed is not worth a line
        assertEquals(false, adv.copy(framesReceived = 10, maxFeedMs = 3).describe()!!.contains("longest feed"))
    }
}

class SlowDecoderStatusTest {
    @org.junit.Test fun `describe mentions a slow decoder`() {
        val line = VideoSnapshot(advertisedWidth = 1600, advertisedHeight = 720, advertisedFps = 30, slowDecoder = true).describe()
        org.junit.Assert.assertTrue(line!!.contains("decoder too slow for this stream"))
    }
}
