package com.cressu.screendock.remote

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * One-shot mDNS query (RFC 6762 §6.7) for the sender's DACP endpoint, used when NsdManager's
 * resolve never answers (pre-Android 14 NsdService keeps one pending resolve forever, and some
 * devices' mdnsd never sees the reply). Sent from an ephemeral port, so the sender answers by
 * unicast. Adapted from jqssun/android-airplay-server PR #108 (GPL-3.0).
 */
object DacpMdnsQuery {
    private const val TYPE_SRV = 33
    private const val CLASS_IN = 1
    private const val HEADER_SIZE = 12
    private const val MDNS_GROUP = "224.0.0.251"
    private const val MDNS_PORT = 5353
    private const val MAX_PACKET = 9000

    /** DNS query with one SRV question for [fqdn]. */
    fun build(fqdn: String): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf(0x12, 0x34, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        for (label in fqdn.split('.')) {
            val b = label.toByteArray(Charsets.UTF_8)
            write(b.size)
            write(b)
        }
        write(0)
        write(byteArrayOf(0, TYPE_SRV.toByte(), 0, CLASS_IN.toByte()))
    }.toByteArray()

    /** Port of the first SRV record in the answer section, or null (bounds-checked). */
    fun srvPort(b: ByteArray, len: Int): Int? {
        if (len < HEADER_SIZE || len > b.size) return null
        fun u16(i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
        fun skipName(start: Int): Int {
            var i = start
            while (i < len) {
                val l = b[i].toInt() and 0xFF
                if (l and 0xC0 == 0xC0) return i + 2
                if (l == 0) return i + 1
                i += 1 + l
            }
            return len
        }
        var i = HEADER_SIZE
        repeat(u16(4)) { i = skipName(i) + 4 }
        repeat(u16(6)) {
            i = skipName(i)
            if (i + 10 > len) return null
            val type = u16(i)
            val rdLen = u16(i + 8)
            i += 10
            if (type == TYPE_SRV && i + 6 <= len) return u16(i + 4)
            i += rdLen
        }
        return null
    }

    /** Asks once and waits up to [timeoutMs]; returns (sender address, port) or null. Blocking. */
    fun query(fqdn: String, timeoutMs: Int): Pair<String, Int>? {
        val out = build(fqdn)
        DatagramSocket().use { sock ->
            sock.soTimeout = timeoutMs
            sock.send(DatagramPacket(out, out.size, InetAddress.getByName(MDNS_GROUP), MDNS_PORT))
            val buf = ByteArray(MAX_PACKET)
            val pkt = DatagramPacket(buf, buf.size)
            return try {
                sock.receive(pkt)
                val port = srvPort(buf, pkt.length) ?: return null
                val host = pkt.address?.hostAddress ?: return null
                host to port
            } catch (_: SocketTimeoutException) {
                null
            }
        }
    }
}
