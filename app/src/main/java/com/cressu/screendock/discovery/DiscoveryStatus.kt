package com.cressu.screendock.discovery

import java.util.concurrent.atomic.AtomicReference

/** Registration state of one NsdManager service. */
enum class NsdState(val label: String) {
    IDLE("not registered"),
    REGISTERING("registering"),
    REGISTERED("registered"),
    FAILED("failed"),
}

/**
 * What the receiver's discovery looked like, for support emails: lets a "device doesn't appear"
 * report be read even when the phone gives us no logs. Holds no names, IPs or identifiers.
 */
data class DiscoverySnapshot(
    val airplay: NsdState = NsdState.IDLE,
    val raop: NsdState = NsdState.IDLE,
    val lastErrorCode: Int? = null,
    val failures: Int = 0,
    val renamedBySystem: Boolean = false,
    val multicastLockHeld: Boolean = false,
    val wifiFallbackResponder: Boolean = false,
    /** The fallback responder is answering (the system's own mDNS answers were missing). */
    val wifiFallbackAnswering: Boolean = false,
    val senderConnections: Int = 0,
) {
    fun withService(label: String, state: NsdState): DiscoverySnapshot = when (label) {
        LABEL_AIRPLAY -> copy(airplay = state)
        LABEL_RAOP -> copy(raop = state)
        else -> this
    }

    /** English "Key: value" lines for the support email / log report header. */
    fun describe(): List<String> {
        val parts = mutableListOf(
            "airplay ${airplay.label}",
            "raop ${raop.label}",
            "multicast lock ${if (multicastLockHeld) "held" else "not held"}",
        )
        lastErrorCode?.let {
            parts += "last error ${NsdServiceManager.describeNsdError(it)} ($failures failure(s))"
        }
        if (renamedBySystem) parts += "renamed by system (name conflict)"
        if (wifiFallbackResponder) {
            parts += "Wi-Fi fallback responder " + if (wifiFallbackAnswering) "answering" else "standing by"
        }
        return listOf(
            "Discovery: " + parts.joinToString(", "),
            "Sender connections since start: $senderConnections",
        )
    }

    companion object {
        const val LABEL_AIRPLAY = "airplay"
        const val LABEL_RAOP = "raop"
    }
}

/** Process-wide holder; every write replaces the snapshot (no shared mutable state). */
object DiscoveryStatus {
    private val ref = AtomicReference(DiscoverySnapshot())

    fun current(): DiscoverySnapshot = ref.get()

    fun update(transform: (DiscoverySnapshot) -> DiscoverySnapshot) {
        while (true) {
            val old = ref.get()
            if (ref.compareAndSet(old, transform(old))) return
        }
    }

    /** Called when a receiver starts: forget the previous run. */
    fun reset() = ref.set(DiscoverySnapshot())
}
