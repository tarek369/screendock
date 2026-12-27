package com.cressu.screendock.service

import org.junit.Assert.assertEquals
import org.junit.Test

/** Timings recorded from the iPhone YouTube app (AirPlay/1015.8.1), 2026-12-24. */
class SeekGestureTest {

    /** Replays sender commands on a player that is playing; returns whether it plays at the end. */
    private fun playsAfter(vararg commands: Pair<Long, String>): Boolean {
        var gesture = SeekGesture()
        var playing = true
        for ((atMs, command) in commands) {
            when (command) {
                "jump" -> gesture = gesture.jumped(playing, atMs)
                "play" -> { gesture = SeekGesture(); playing = true }
                "pause" -> {
                    val resume = gesture.resumesOnPause(atMs)
                    gesture = if (resume) SeekGesture() else gesture.paused(playing, atMs)
                    playing = resume
                }
            }
        }
        return playing
    }

    @Test fun `first recorded jump continues playing`() =
        assertEquals(true, playsAfter(6_541L to "pause", 6_692L to "jump", 6_713L to "pause"))

    @Test fun `second recorded jump continues playing`() =
        assertEquals(true, playsAfter(18_229L to "pause", 18_331L to "jump", 18_345L to "pause"))

    @Test fun `a second jump right after the first continues playing`() =
        assertEquals(
            true,
            playsAfter(0L to "pause", 100L to "jump", 120L to "pause", 900L to "jump", 920L to "pause"),
        )

    @Test fun `a plain pause pauses`() = assertEquals(false, playsAfter(0L to "pause"))

    @Test fun `a pause soon after a jump pauses`() =
        assertEquals(
            false,
            playsAfter(0L to "pause", 100L to "jump", 120L to "pause", 700L to "pause"),
        )

    @Test fun `a jump in a video paused earlier stays paused`() =
        assertEquals(false, playsAfter(0L to "pause", 10_000L to "jump", 10_020L to "pause"))

    @Test fun `dragging without the closing pause waits for the sender's play`() {
        val drag = arrayOf(0L to "pause", 100L to "jump", 400L to "jump")
        assertEquals(false, playsAfter(*drag))
        assertEquals(true, playsAfter(*drag, 800L to "play"))
    }

    @Test fun `a pause after a jump the sender ended with play pauses`() =
        assertEquals(false, playsAfter(0L to "pause", 100L to "jump", 200L to "play", 300L to "pause"))
}
