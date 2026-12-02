package com.cressu.screendock.touch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HelperVersionTest {
    @Test fun `numeric compare`() {
        assertTrue(HelperVersion.compare("0.10.0", "0.9.3") > 0)
        assertEquals(0, HelperVersion.compare("0.1", "0.1.0"))
        assertTrue(HelperVersion.compare("1.0.0-beta", "0.9") > 0)
        assertTrue(HelperVersion.compare("dev", "0.1.0") < 0)
    }

    @Test fun `minimum is supported, older is not`() {
        assertTrue(HelperVersion.isSupported(HelperVersion.MINIMUM))
        assertTrue(HelperVersion.isSupported("0.2.0"))
        assertFalse(HelperVersion.isSupported("0.0.9"))
        assertFalse(HelperVersion.isSupported("0"))
    }
}
