package com.cressu.screendock.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityUiLogicTest {
    @Test fun `native at 60 on a device that tested 30 is a warning`() {
        assertTrue(QualityUiLogic.customExceedsTested(1600, 720, 0, 0, 60, 1600, 720, 30))
    }

    @Test fun `720p box at 30 on the same device is fine`() {
        assertFalse(QualityUiLogic.customExceedsTested(1600, 720, 1280, 720, 30, 1600, 720, 30))
    }

    @Test fun `a 4K box on a 1600x720 panel is just the panel`() {
        assertFalse(QualityUiLogic.customExceedsTested(1600, 720, 3840, 2160, 30, 1600, 720, 30))
    }

    @Test fun `no test result means no warning`() {
        assertFalse(QualityUiLogic.customExceedsTested(1600, 720, 0, 0, 60, 0, 0, 0))
    }

    @Test fun `mode label`() {
        assertEquals("1600 × 720 · 30 fps", QualityUiLogic.modeLabel(1600, 720, 30))
        assertNull(QualityUiLogic.modeLabel(0, 0, 0))
    }
}
