package com.cressu.screendock.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FpsPolicyTest {
    @Test fun `first apply of the default rate is not a choice`() {
        assertFalse(FpsPolicy.explicitAfterWrite(false, null, 60, byUser = true))
    }

    @Test fun `re-applying the stored rate is not a choice`() {
        assertFalse(FpsPolicy.explicitAfterWrite(false, 30, 30, byUser = true))
    }

    @Test fun `changing the rate by hand is a choice, to 30 or back to 60`() {
        assertTrue(FpsPolicy.explicitAfterWrite(false, 60, 30, byUser = true))
        assertTrue(FpsPolicy.explicitAfterWrite(false, 30, 60, byUser = true))
    }

    @Test fun `automatic changes never mark a choice`() {
        assertFalse(FpsPolicy.explicitAfterWrite(false, 60, 30, byUser = false))
    }

    @Test fun `once chosen it stays chosen`() {
        assertTrue(FpsPolicy.explicitAfterWrite(true, 30, 30, byUser = true))
        assertTrue(FpsPolicy.explicitAfterWrite(true, 60, 30, byUser = false))
    }
}
