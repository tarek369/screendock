package com.cressu.screendock.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class QualityModeTest {
    @Test fun `fresh install is Auto`() = assertEquals(true, QualityMode.isAuto(null, 0, false))
    @Test fun `a chosen size stays Custom`() = assertEquals(false, QualityMode.isAuto(null, 1920, false))
    @Test fun `a chosen frame rate stays Custom`() = assertEquals(false, QualityMode.isAuto(null, 0, true))
    @Test fun `30 fps chosen before fpsExplicit existed stays Custom`() =
        assertEquals(false, QualityMode.isAuto(null, 0, false, storedFps = 30))
    @Test fun `a stored 60 on Native is Auto`() = assertEquals(true, QualityMode.isAuto(null, 0, false, storedFps = 60))
    @Test fun `a saved choice wins`() {
        assertEquals(true, QualityMode.isAuto(true, 1920, true))
        assertEquals(false, QualityMode.isAuto(false, 0, false))
    }
}
