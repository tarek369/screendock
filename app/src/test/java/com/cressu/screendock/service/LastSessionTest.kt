package com.cressu.screendock.service

import com.cressu.screendock.renderer.VideoSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LastSessionTest {
    private val video = VideoSnapshot(
        advertisedWidth = 1048, advertisedHeight = 468, advertisedFps = 60, h265Advertised = true,
        decoderName = "c2.mtk.hevc.decoder", h265Stream = true, streamWidth = 1048, streamHeight = 468,
        framesReceived = 2400, framesShown = 0, decoderErrors = 1, overflows = 3, codecRestarts = 3, maxFeedMs = 850,
    )

    @Test fun neverClosedSessionReadsEndNone() {
        val s = LastSession.from(video, startedAtMs = 0L, nowMs = 41_000L, endReason = null)
        assertEquals(
            "Last session: started 41 s ago, lasted 41 s, H.265 1048x468, decoder c2.mtk.hevc.decoder, " +
                "2400 frames received, 0 shown, 1 decoder error(s), 3 overflow(s), 3 decoder restart(s), " +
                "longest feed 850 ms, end=none",
            s.describe(nowMs = 41_000L),
        )
    }

    @Test fun closedSessionShowsReason() {
        val s = LastSession.from(video, 0L, 90_000L, EndReason.connReset(2))
        assertTrue(s.describe(10 * 60_000L).endsWith("end=conn_reset:2"))
        assertTrue(s.describe(10 * 60_000L).startsWith("Last session: started 10 min ago, lasted 1 min"))
    }

    @Test fun sessionWithoutFramesOmitsCodecAndDecoder() {
        val s = LastSession.from(VideoSnapshot(advertisedWidth = 1920, advertisedHeight = 1080), 0L, 1_000L, EndReason.SENDER_DISCONNECTED)
        assertEquals(
            "Last session: started 5 s ago, lasted 1 s, 0 frames received, 0 shown, end=sender_disconnected",
            s.describe(5_000L),
        )
    }

    @Test fun roundTripsThroughMap() {
        val s = LastSession.from(video, 1L, 2L, EndReason.FREE_LIMIT)
        assertEquals(s, LastSession.fromMap(s.toMap()))
        val open = LastSession.from(video, 1L, 2L, null)
        assertNull(LastSession.fromMap(open.toMap())!!.endReason)
    }

    @Test fun garbageMapGivesNull() {
        assertNull(LastSession.fromMap(emptyMap()))
        assertNull(LastSession.fromMap(mapOf("startedAtMs" to "nope")))
    }
}
