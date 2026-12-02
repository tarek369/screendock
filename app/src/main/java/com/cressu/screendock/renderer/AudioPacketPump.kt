package com.cressu.screendock.renderer

import android.util.Log
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** One undecoded RAOP audio packet plus the [generation] it was queued in. */
class AudioPacket(
    val data: ByteArray,
    val ct: Int,
    val ptsNs: Long,
    val seqNum: Int,
    val generation: Int,
)

/**
 * Hands audio packets from UxPlay's network thread to a playback thread.
 *
 * The network thread must never block: pacing sleeps and blocking AudioTrack writes used to run
 * on it, so while it waited the kernel UDP buffer overflowed and about half the packets of a
 * Mac audio stream (sent ~2 s ahead) were lost, heard as regular dropouts. [offer] only queues;
 * [consume] runs on a dedicated thread.
 *
 * [clear] (flush / reset) bumps the generation: packets queued before it are dropped, and a
 * packet already taken is still identified as stale through [isCurrent].
 */
class AudioPacketPump(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val consume: (AudioPacket) -> Unit,
) {
    private val queue = LinkedBlockingDeque<AudioPacket>()
    private val generation = AtomicInteger(0)
    @Volatile private var running = false
    private var worker: Thread? = null
    private var overflowDrops = 0L

    /** Packets dropped because the playback thread fell [capacity] packets behind. */
    val droppedForOverflow: Long get() = overflowDrops

    fun start() {
        synchronized(this) {
            if (running) return
            running = true
            worker = Thread({ loop() }, "audio-playback").apply {
                isDaemon = true
                priority = Thread.MAX_PRIORITY
                start()
            }
        }
    }

    /** Called on the network thread: never blocks. Drops the oldest packet when full. */
    fun offer(data: ByteArray, ct: Int, ptsNs: Long, seqNum: Int) {
        if (!running) return
        while (queue.size >= capacity) {
            if (queue.pollFirst() != null) overflowDrops++
        }
        queue.offerLast(AudioPacket(data, ct, ptsNs, seqNum, generation.get()))
    }

    /** Drops every queued packet; packets already taken become stale. */
    fun clear() {
        generation.incrementAndGet()
        queue.clear()
    }

    fun isCurrent(packet: AudioPacket): Boolean = packet.generation == generation.get()

    val size: Int get() = queue.size

    fun stop() {
        val t = synchronized(this) {
            running = false
            worker.also { worker = null }
        }
        clear()
        t?.interrupt()
    }

    private fun loop() {
        while (running) {
            val packet = try {
                queue.pollFirst(POLL_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                null
            } ?: continue
            if (!isCurrent(packet)) continue
            try {
                consume(packet)
            } catch (t: Throwable) {
                Log.e(TAG, "audio packet consumer failed", t)
            }
        }
    }

    companion object {
        private const val TAG = "AirplayAudio"
        /** ~16 s of ALAC (352 samples / 44.1 kHz); far more than any sender leads by. */
        const val DEFAULT_CAPACITY = 2048
        private const val POLL_MS = 200L
    }
}
