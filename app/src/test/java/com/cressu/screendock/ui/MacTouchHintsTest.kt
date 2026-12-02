package com.cressu.screendock.ui

import com.cressu.screendock.touch.TouchLinkState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MacTouchHintsTest {
    private fun k(mac: Boolean, pro: Boolean, link: TouchLinkState) = MacTouchHints.kind(mac, pro, link)

    @Test fun `only Mac senders get touch hints`() {
        assertNull(k(false, false, TouchLinkState.Off))
        assertNull(k(false, true, TouchLinkState.NoHelper))
    }

    @Test fun `free users see the Pro hint whatever the link`() {
        assertEquals(MacTouchHints.Kind.PRO, k(true, false, TouchLinkState.Off))
        assertEquals(MacTouchHints.Kind.PRO, k(true, false, TouchLinkState.NoHelper))
    }

    @Test fun `pro users see the link state`() {
        assertEquals(MacTouchHints.Kind.INSTALL, k(true, true, TouchLinkState.NoHelper))
        assertEquals(MacTouchHints.Kind.PAIRING, k(true, true, TouchLinkState.Pairing("123456")))
        assertEquals(MacTouchHints.Kind.ACCESSIBILITY, k(true, true, TouchLinkState.Ready("Mac", accessibilityOk = false)))
        assertEquals(MacTouchHints.Kind.READY, k(true, true, TouchLinkState.Ready("Mac", accessibilityOk = true)))
        assertEquals(MacTouchHints.Kind.DENIED, k(true, true, TouchLinkState.Denied))
        assertNull(k(true, true, TouchLinkState.Connecting))
    }

    @Test fun `outdated helper asks for an update`() {
        assertEquals(MacTouchHints.Kind.UPDATE, k(true, true, TouchLinkState.HelperOutdated("0.0.9")))
        assertEquals(true, MacTouchHints.Kind.UPDATE in MacTouchHints.persistent)
    }
}
