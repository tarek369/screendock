package com.cressu.screendock.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogFloodTest {
    private var now = 0L
    private fun buffer(capacity: Int = 2000, key: Int = 300) = LogBuffer(capacity, key, 2_000L) { now }
    private fun line(level: Char, tag: String, msg: String) =
        "10-30 12:00:01.123  4242  4243 $level $tag: $msg"

    @Test fun imgMapperHdrSpamIsDroppedAndCounted() {
        val b = buffer()
        b.append(line('I', "AirplayNative", "stream 1048x468"))
        repeat(10_000) {
            now += 5
            b.append(line('E', "IMGMapper", "SMPTE2086 metadata not supported #$it"))
            b.append(line('E', "IMGMapper", "CTA861_3 metadata not supported #$it"))
        }
        assertEquals(20_000L, b.noiseDropped())
        assertEquals(1, b.snapshot().size)
        assertTrue(b.snapshot().single().raw.contains("stream 1048x468"))
    }

    @Test fun otherImgMapperLinesAreKept() {
        val b = buffer()
        b.append(line('E', "IMGMapper", "allocation failed"))
        assertEquals(1, b.snapshot().size)
        assertEquals(0L, b.noiseDropped())
    }

    @Test fun identicalLinesWithinTwoSecondsCollapse() {
        val b = buffer()
        repeat(50) { now += 40; b.append(line('W', "Spammy", "same thing")) }
        val snap = b.snapshot()
        assertEquals(1, snap.size)
        assertTrue(snap.single().raw.endsWith("same thing (repeated 50×)"))
    }

    @Test fun linesFurtherApartThanTheWindowStaySeparate() {
        val b = buffer()
        b.append(line('W', "Spammy", "same thing"))
        now += 2_001
        b.append(line('W', "Spammy", "same thing"))
        assertEquals(2, b.snapshot().size)
    }

    @Test fun differentMessageOrLevelDoesNotCollapse() {
        val b = buffer()
        b.append(line('W', "T", "a")); b.append(line('W', "T", "b")); b.append(line('E', "T", "b"))
        assertEquals(3, b.snapshot().size)
    }

    @Test fun keyEventsSurviveAFloodFromOtherTags() {
        val b = buffer(capacity = 50, key = 10)
        b.append(line('I', "AirplayNative", "stream size 1048x468 h265"))
        b.append(line('I', "AirPlayService", "sender connected"))
        b.append(line('D', "AirplayNative", "debug is not a key event"))
        (1..5_000).forEach { b.append(line('I', "SomeVendor", "tick $it")) }
        assertTrue(b.snapshot().none { it.tag == "AirplayNative" }) // evicted from the main ring
        val key = b.keyEvents()
        assertEquals(2, key.size)
        assertTrue(key[0].raw.contains("stream size 1048x468"))
        assertTrue(key[1].raw.contains("sender connected"))
    }

    @Test fun clearEmptiesBothRings() {
        val b = buffer()
        b.append(line('I', "AirplayNative", "x"))
        b.clear()
        assertTrue(b.snapshot().isEmpty() && b.keyEvents().isEmpty())
    }
}
