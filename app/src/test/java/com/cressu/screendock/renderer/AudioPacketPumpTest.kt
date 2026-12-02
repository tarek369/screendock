package com.cressu.screendock.renderer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AudioPacketPumpTest {

    private fun pkt(i: Int) = ByteArray(1) { i.toByte() }

    @Test
    fun deliversPacketsInOrderOnAnotherThread() {
        val seen = Collections.synchronizedList(mutableListOf<Int>())
        val threads = Collections.synchronizedSet(mutableSetOf<String>())
        val done = CountDownLatch(5)
        val pump = AudioPacketPump { p -> seen += p.seqNum; threads += Thread.currentThread().name; done.countDown() }
        pump.start()
        repeat(5) { pump.offer(pkt(it), 2, it.toLong(), it) }
        assertTrue(done.await(2, TimeUnit.SECONDS))
        assertEquals(listOf(0, 1, 2, 3, 4), seen.toList())
        assertEquals(setOf("audio-playback"), threads.toSet())
        pump.stop()
    }

    @Test
    fun offerNeverBlocksWhileConsumerIsStuck() {
        val gate = CountDownLatch(1)
        val pump = AudioPacketPump(capacity = 4) { gate.await() }
        pump.start()
        val start = System.nanoTime()
        repeat(100) { pump.offer(pkt(it), 2, 0L, it) }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("offer blocked for $ms ms", ms < 500)
        assertTrue(pump.size <= 4)
        assertTrue(pump.droppedForOverflow >= 95)
        gate.countDown()
        pump.stop()
    }

    @Test
    fun clearDropsQueuedAndMarksTakenPacketsStale() {
        val gate = CountDownLatch(1)
        val taken = CountDownLatch(1)
        var inFlight: AudioPacket? = null
        val pump = AudioPacketPump { p -> if (inFlight == null) { inFlight = p; taken.countDown(); gate.await() } }
        pump.start()
        repeat(3) { pump.offer(pkt(it), 2, 0L, it) }
        assertTrue(taken.await(2, TimeUnit.SECONDS))
        assertTrue(pump.isCurrent(inFlight!!))
        pump.clear()
        assertEquals(0, pump.size)
        assertFalse(pump.isCurrent(inFlight!!))
        gate.countDown()
        pump.stop()
    }

    @Test
    fun offerBeforeStartOrAfterStopIsIgnored() {
        val pump = AudioPacketPump { }
        pump.offer(pkt(0), 2, 0L, 0)
        assertEquals(0, pump.size)
        pump.start()
        pump.stop()
        pump.offer(pkt(1), 2, 0L, 1)
        assertEquals(0, pump.size)
    }
}
