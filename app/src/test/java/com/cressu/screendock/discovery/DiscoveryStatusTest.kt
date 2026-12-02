package com.cressu.screendock.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

class DiscoveryStatusTest {
    @Test fun idleSnapshotDescribesNothingRegistered() {
        assertEquals(
            listOf(
                "Discovery: airplay not registered, raop not registered, multicast lock not held",
                "Sender connections since start: 0",
            ),
            DiscoverySnapshot().describe(),
        )
    }

    @Test fun describesFailureRenameAndFallback() {
        val s = DiscoverySnapshot(
            airplay = NsdState.REGISTERED, raop = NsdState.FAILED,
            lastErrorCode = 3, failures = 2, renamedBySystem = true,
            multicastLockHeld = true, wifiFallbackResponder = true, senderConnections = 4,
        )
        assertEquals(
            listOf(
                "Discovery: airplay registered, raop failed, multicast lock held, " +
                    "last error FAILURE_ALREADY_ACTIVE(3) (2 failure(s)), renamed by system (name conflict), " +
                    "Wi-Fi fallback responder standing by",
                "Sender connections since start: 4",
            ),
            s.describe(),
        )
    }

    @Test fun withServiceTouchesOnlyThatService() {
        val s = DiscoverySnapshot().withService(DiscoverySnapshot.LABEL_RAOP, NsdState.REGISTERED)
        assertEquals(NsdState.IDLE, s.airplay)
        assertEquals(NsdState.REGISTERED, s.raop)
        assertEquals(s, s.withService("other", NsdState.FAILED))
    }

    @Test fun updateReplacesSnapshotAndResetClears() {
        DiscoveryStatus.reset()
        val before = DiscoveryStatus.current()
        DiscoveryStatus.update { it.copy(senderConnections = it.senderConnections + 1) }
        assertNotSame(before, DiscoveryStatus.current())
        assertEquals(0, before.senderConnections)
        assertEquals(1, DiscoveryStatus.current().senderConnections)
        DiscoveryStatus.reset()
        assertEquals(DiscoverySnapshot(), DiscoveryStatus.current())
    }
}
