package com.cressu.screendock.remote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream

class DacpMdnsQueryTest {

    private fun name(out: ByteArrayOutputStream, fqdn: String) {
        for (label in fqdn.split('.')) {
            val b = label.toByteArray()
            out.write(b.size); out.write(b)
        }
        out.write(0)
    }

    private fun u16(out: ByteArrayOutputStream, v: Int) { out.write(v shr 8 and 0xFF); out.write(v and 0xFF) }

    @Test fun queryAsksOneSrvQuestion() {
        val q = DacpMdnsQuery.build("iTunes_Ctrl_AB._dacp._tcp.local")
        val expected = ByteArrayOutputStream().apply {
            write(byteArrayOf(0x12, 0x34, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
            name(this, "iTunes_Ctrl_AB._dacp._tcp.local")
            u16(this, 33); u16(this, 1)
        }.toByteArray()
        assertArrayEquals(expected, q)
    }

    @Test fun readsPortOfFirstSrvAnswerAfterQuestionAndOtherRecords() {
        val msg = ByteArrayOutputStream().apply {
            write(byteArrayOf(0x12, 0x34, 0x84.toByte(), 0, 0, 1, 0, 2, 0, 0, 0, 0)) // 1 question, 2 answers
            name(this, "iTunes_Ctrl_AB._dacp._tcp.local"); u16(this, 33); u16(this, 1)
            // answer 1: TXT pointing back at the question name (compressed)
            write(0xC0); write(12); u16(this, 16); u16(this, 1); write(byteArrayOf(0, 0, 0, 120)); u16(this, 1); write(0)
            // answer 2: SRV priority 0, weight 0, port 3689, target "mac.local"
            write(0xC0); write(12); u16(this, 33); u16(this, 0x8001); write(byteArrayOf(0, 0, 0, 120))
            val target = ByteArrayOutputStream().also { name(it, "mac.local") }.toByteArray()
            u16(this, 6 + target.size); u16(this, 0); u16(this, 0); u16(this, 3689); write(target)
        }.toByteArray()
        assertEquals(3689, DacpMdnsQuery.srvPort(msg, msg.size))
    }

    @Test fun noSrvOrTruncatedGivesNull() {
        assertNull(DacpMdnsQuery.srvPort(ByteArray(5), 5))
        val noAnswers = byteArrayOf(0x12, 0x34, 0x84.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0)
        assertNull(DacpMdnsQuery.srvPort(noAnswers, noAnswers.size))
        val claimsAnswer = byteArrayOf(0x12, 0x34, 0x84.toByte(), 0, 0, 0, 0, 1, 0, 0, 0, 0, 0xC0.toByte(), 12)
        assertNull(DacpMdnsQuery.srvPort(claimsAnswer, claimsAnswer.size))
    }
}
