package com.cressu.screendock.renderer

import com.cressu.screendock.renderer.AutoQuality.Candidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoQualityTest {

    @Test fun `a 1600x720 phone has three modes, each lighter than the last`() {
        val c = AutoQuality.candidates(1600, 720)
        // 1280x576@60 is left out: it is heavier than 1600x720@30.
        assertEquals(
            listOf(
                Candidate(0, 1600, 720, 60),
                Candidate(1, 1600, 720, 30),
                Candidate(5, 1280, 576, 30),
            ),
            c,
        )
    }

    @Test fun `a 2400x1080 phone keeps 1080p-box and 720p-box modes that are lighter`() {
        val c = AutoQuality.candidates(2400, 1080)
        assertEquals(listOf(0, 1, 3, 4, 5), c.map { it.tier })
        assertTrue(c.zipWithNext().all { (a, b) -> a.pixelRate > b.pixelRate })
    }

    @Test fun `portrait panels are treated as landscape`() {
        assertEquals(AutoQuality.candidates(1600, 720), AutoQuality.candidates(720, 1600))
    }

    @Test fun `a 4K TV gets the whole ladder`() {
        val c = AutoQuality.candidates(3840, 2160)
        assertEquals(6, c.size)
        assertEquals(Candidate(0, 3840, 2160, 60), c.first())
        assertEquals(Candidate(5, 1280, 720, 30), c.last())
        assertTrue(c.zipWithNext().all { (a, b) -> a.pixelRate >= b.pixelRate })
    }

    @Test fun `passing needs headroom`() {
        assertTrue(AutoQuality.passes(75.0, 60))
        assertEquals(false, AutoQuality.passes(70.0, 60))
    }

    @Test fun `pick takes the best passed tier`() {
        val c = AutoQuality.candidates(3840, 2160)
        assertEquals(Candidate(3, 1920, 1080, 30), AutoQuality.pick(c, bestPassedTier = 3, ceilingTier = null))
    }

    @Test fun `a ceiling below the test result wins`() {
        val c = AutoQuality.candidates(3840, 2160)
        assertEquals(4, AutoQuality.pick(c, bestPassedTier = 1, ceilingTier = 4)!!.tier)
    }

    @Test fun `a passed tier that this panel merged into a better candidate maps to the next candidate`() {
        // 1600x720: tier 2 (1080p60) is the same mode as tier 0, so it is not a candidate.
        val c = AutoQuality.candidates(1600, 720)
        assertEquals(Candidate(5, 1280, 576, 30), AutoQuality.pick(c, bestPassedTier = 2, ceilingTier = null))
    }

    @Test fun `nothing passed means the lowest candidate`() {
        val c = AutoQuality.candidates(1600, 720)
        assertEquals(c.last(), AutoQuality.pick(c, bestPassedTier = null, ceilingTier = null))
        assertNull(AutoQuality.pick(emptyList(), 0, null))
    }

    @Test fun `lowerTier steps one candidate down and stops at the bottom`() {
        val c = AutoQuality.candidates(1600, 720)
        assertEquals(1, AutoQuality.lowerTier(c, 0))
        assertEquals(5, AutoQuality.lowerTier(c, 1))
        assertNull(AutoQuality.lowerTier(c, 5))
    }

    @Test fun `tierOf maps an advertised mode to the candidate not above it`() {
        val c = AutoQuality.candidates(1600, 720)
        assertEquals(1, AutoQuality.tierOf(c, 1600, 720, 30))
        assertEquals(0, AutoQuality.tierOf(c, 1600, 720, 60))
        assertEquals(5, AutoQuality.tierOf(c, 640, 288, 30))
    }

    @Test fun `auto steps down H265 first, then one tier, then stops`() {
        val c = AutoQuality.candidates(1600, 720)
        assertEquals(AutoQuality.Step.H265Off, AutoQuality.nextStep(c, 0, h265Advertised = true))
        assertEquals(AutoQuality.Step.Lower(1), AutoQuality.nextStep(c, 0, h265Advertised = false))
        assertEquals(AutoQuality.Step.Lower(5), AutoQuality.nextStep(c, 1, h265Advertised = false))
        assertNull(AutoQuality.nextStep(c, 5, h265Advertised = false))
    }

    @Test fun `a panel wider than the encoder is tested smaller, same shape`() {
        val (w, h) = AutoQuality.testSize(2424, 1080, 2048, 2048)!!
        assertTrue(w <= 2048 && w % 16 == 0 && h % 16 == 0)
        assertEquals(2424.0 / 1080.0, w.toDouble() / h, 0.03)
    }

    @Test fun `4K on a 1080p encoder is too small to stand in`() {
        assertNull(AutoQuality.testSize(3840, 2160, 1920, 1088))
    }

    @Test fun `scaled rate follows the pixel count`() {
        assertEquals(50.0, AutoQuality.scaledFps(100.0, 1920, 540, 1920, 1080), 0.001)
        assertEquals(100.0, AutoQuality.scaledFps(100.0, 1920, 1080, 1920, 1080), 0.001)
    }

    @Test fun `near misses get a second run, clear fails and passes do not`() {
        assertTrue(AutoQuality.isNearMiss(60.0, 60))   // needs 75
        assertEquals(false, AutoQuality.isNearMiss(30.0, 60))
        assertEquals(false, AutoQuality.isNearMiss(80.0, 60))
    }
}
