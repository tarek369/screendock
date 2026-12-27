package com.cressu.screendock.renderer

import com.cressu.screendock.renderer.SlowDecoderDetector.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SlowDecoderDetectorTest {
    @Test fun `healthy stream gets no verdict`() {
        val d = SlowDecoderDetector()
        repeat(10) { assertNull(d.onTick(58.0, 57.0, 0)) }
        assertNull(d.verdict)
    }

    @Test fun `output under half of input for two ticks is a verdict`() {
        val d = SlowDecoderDetector()
        assertNull(d.onTick(59.0, 20.0, 0))
        assertEquals(Reason.OUTPUT_BEHIND, d.onTick(59.0, 22.0, 0))
        assertEquals(Reason.OUTPUT_BEHIND, d.verdict)
    }

    @Test fun `one slow tick followed by a recovery is forgiven`() {
        val d = SlowDecoderDetector()
        assertNull(d.onTick(59.0, 10.0, 0))
        assertNull(d.onTick(59.0, 58.0, 0))
        assertNull(d.onTick(59.0, 10.0, 0))
    }

    @Test fun `a sender that is idle or sends few frames is never slow`() {
        val d = SlowDecoderDetector()
        repeat(10) { assertNull(d.onTick(4.0, 0.0, 0)) } // still desktop page on a Mac
    }

    @Test fun `an idle tick breaks the run`() {
        val d = SlowDecoderDetector()
        assertNull(d.onTick(59.0, 5.0, 0))
        assertNull(d.onTick(1.0, 0.0, 0))
        assertNull(d.onTick(59.0, 5.0, 0))
    }

    @Test fun `three backlog overflows are a verdict even with fine rates`() {
        val d = SlowDecoderDetector()
        assertNull(d.onTick(59.0, 58.0, 2))
        assertEquals(Reason.BACKLOG_OVERFLOWS, d.onTick(59.0, 58.0, 3))
    }

    @Test fun `verdict is reported once and latched`() {
        val d = SlowDecoderDetector()
        d.onTick(59.0, 1.0, 0)
        assertEquals(Reason.OUTPUT_BEHIND, d.onTick(59.0, 1.0, 0))
        assertNull(d.onTick(59.0, 1.0, 0))
        assertEquals(Reason.OUTPUT_BEHIND, d.verdict)
    }

    @Test fun `reset clears the verdict`() {
        val d = SlowDecoderDetector()
        d.onTick(59.0, 1.0, 5)
        d.reset()
        assertNull(d.verdict)
        assertNull(d.onTick(59.0, 58.0, 0))
    }

    @Test fun `no frame shown yet is the no-picture case, not a slow decoder`() {
        val d = SlowDecoderDetector()
        repeat(5) { assertNull(d.onTick(59.0, 0.0, 5, anyFrameShown = false)) }
        assertNull(d.verdict)
    }

    @Test fun `frames shown then frozen is a slow decoder`() {
        val d = SlowDecoderDetector()
        assertNull(d.onTick(59.0, 58.0, 0))
        assertNull(d.onTick(59.0, 0.0, 0))
        assertEquals(Reason.OUTPUT_BEHIND, d.onTick(59.0, 0.0, 0))
    }
}
