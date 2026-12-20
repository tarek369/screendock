package com.cressu.screendock.renderer

import com.cressu.screendock.renderer.DecoderSizing.Candidate
import com.cressu.screendock.renderer.DecoderSizing.Limits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecoderSizingTest {

    @Test fun `size within limits is unchanged`() {
        assertEquals(1920 to 1080, DecoderSizing.capToDecoder(1920, 1080, Limits(3840, 2160)))
    }

    @Test fun `width-bound size scales down keeping aspect`() {
        // 3392x2400 tablet panel on a 1920x1088 decoder
        val (w, h) = DecoderSizing.capToDecoder(3392, 2400, Limits(1920, 1088))
        assertTrue(w <= 1920 && h <= 1088)
        assertEquals(3392.0 / 2400.0, w.toDouble() / h, 0.01)
    }

    @Test fun `height-bound size scales by height`() {
        assertEquals(1440 to 1080, DecoderSizing.fit(2880, 2160, 4096, 1080))
    }

    @Test fun `results are even`() {
        val (w, h) = DecoderSizing.fit(2001, 1001, 1001, 1001)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
    }

    @Test fun `never upscales`() {
        assertEquals(1280 to 720, DecoderSizing.fit(1280, 720, 3840, 2160))
    }

    @Test fun `shrinks further until decoder accepts the size`() {
        val (w, h) = DecoderSizing.capToDecoder(3840, 2160, Limits(4096, 4096)) { a, b -> a * b <= 1920 * 1080 }
        assertTrue(w * h <= 1920 * 1080)
        assertEquals(16.0 / 9.0, w.toDouble() / h, 0.02)
    }

    @Test fun `shrink loop is bounded when nothing is accepted`() {
        val (w, h) = DecoderSizing.capToDecoder(3840, 2160, Limits(4096, 4096)) { _, _ -> false }
        assertTrue(w > 0 && h > 0)
    }

    @Test fun `non-positive input is returned unchanged`() {
        assertEquals(0 to 0, DecoderSizing.capToDecoder(0, 0, Limits(1920, 1080)))
    }

    @Test fun `combine takes the tightest limits and treats unknown as 1080p`() {
        assertEquals(Limits(1920, 1080), DecoderSizing.combine(listOf(Limits(4096, 2304), null)))
        assertEquals(Limits(3840, 2160), DecoderSizing.combine(listOf(Limits(4096, 2160), Limits(3840, 4096))))
        assertEquals(DecoderSizing.SAFE_DEFAULT, DecoderSizing.combine(emptyList()))
    }

    @Test fun `fallback order puts other hardware first, software last, skips failed`() {
        val order = DecoderSizing.fallbackOrder(
            listOf(
                Candidate("c2.qti.avc.decoder", false),
                Candidate("c2.android.avc.decoder", true),
                Candidate("c2.mtk.avc.decoder", false),
                Candidate("OMX.google.h264.decoder", false), // software by name on old APIs
            ),
            failedName = "c2.qti.avc.decoder",
        )
        assertEquals(listOf("c2.mtk.avc.decoder", "c2.android.avc.decoder", "OMX.google.h264.decoder"), order)
    }

    @Test fun `software name detection`() {
        assertTrue(DecoderSizing.isSoftwareName("OMX.google.h264.decoder"))
        assertTrue(DecoderSizing.isSoftwareName("c2.android.hevc.decoder"))
        assertFalse(DecoderSizing.isSoftwareName("OMX.qcom.video.decoder.avc"))
        assertFalse(DecoderSizing.isSoftwareName("c2.exynos.h264.decoder"))
    }

    // ---- chooseMode / advertiseH265 (issue #7) ------------------------------------------------

    private val noLimit = Limits(4096, 4096)

    @Test fun `decoder accepting the native size at the wanted rate is untouched`() {
        val m = DecoderSizing.chooseMode(1600, 720, 60, false, noLimit) { _, _, _ -> true }
        assertEquals(DecoderSizing.Mode(1600, 720, 60), m)
    }

    @Test fun `A03s case - 1600x720 at 60 is rejected so native size is kept at 30`() {
        // Helio P35: 1080p30 class decoder. Old behaviour shrank to 1048x468 at 60 fps.
        val m = DecoderSizing.chooseMode(1600, 720, 60, false, noLimit) { w, h, f -> w * h * f <= 1920 * 1080 * 30 }
        assertEquals(DecoderSizing.Mode(1600, 720, 30), m)
    }

    @Test fun `explicit fps is honoured and the size shrinks instead`() {
        val m = DecoderSizing.chooseMode(1600, 720, 60, true, noLimit) { w, h, f -> w * h * f <= 1920 * 1080 * 30 }
        assertEquals(60, m.fps)
        assertTrue(m.width < 1600)
        assertTrue(m.width * m.height * 60 <= 1920 * 1080 * 30)
    }

    @Test fun `shrunk sizes are 16-aligned and keep the aspect`() {
        val m = DecoderSizing.chooseMode(3392, 2400, 60, false, noLimit) { w, h, f -> w * h * f <= 1280 * 720 * 30 }
        assertEquals(0, m.width % 16)
        assertEquals(0, m.height % 16)
        assertEquals(3392.0 / 2400.0, m.width.toDouble() / m.height, 0.05)
        assertEquals(30, m.fps)
    }

    @Test fun `shrink honours a coarser decoder alignment`() {
        val m = DecoderSizing.chooseMode(2000, 1000, 30, true, noLimit, alignW = 32, alignH = 32) { w, h, _ -> w * h <= 1000 * 500 }
        assertEquals(0, m.width % 32)
        assertEquals(0, m.height % 32)
    }

    @Test fun `size over the decoder limit is fitted first`() {
        val m = DecoderSizing.chooseMode(3840, 2160, 60, false, Limits(1920, 1088)) { _, _, _ -> true }
        assertEquals(1920 to 1080, m.width to m.height)
    }

    @Test fun `shrinking stops at the minimum edge and terminates`() {
        val m = DecoderSizing.chooseMode(1920, 1080, 60, false, noLimit) { _, _, _ -> false }
        assertTrue(minOf(m.width, m.height) >= 16)
        assertEquals(30, m.fps)
    }

    @Test fun `h265 needs the user, a hardware decoder and a supported mode`() {
        assertTrue(DecoderSizing.advertiseH265(true, true, true))
        assertFalse(DecoderSizing.advertiseH265(false, true, true))
        assertFalse(DecoderSizing.advertiseH265(true, false, true)) // software-only HEVC
        assertFalse(DecoderSizing.advertiseH265(true, true, false)) // hardware rejects the final mode
    }
}
