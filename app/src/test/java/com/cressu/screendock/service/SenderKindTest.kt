package com.cressu.screendock.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SenderKindTest {
    @Test fun `mac models`() {
        listOf("MacBookAir10,1", "Mac14,2", "iMac21,1", "Macmini9,1", "MacPro7,1", "MacBookPro18,3", "Music").forEach {
            assertTrue(it, SenderKind.isMac(it))
        }
        listOf("iPhone15,2", "iPad13,4", "AppleTV11,1", "", "AirPlay").forEach { assertFalse(it, SenderKind.isMac(it)) }
    }
}
