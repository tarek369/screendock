package com.cressu.screendock.touch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors shared with mac-touch (Swift) — computed independently with Python hashlib/hmac. */
class TouchProtocolTest {
    private val shared = ByteArray(32) { 1 }
    private val pkT = byteArrayOf(4) + ByteArray(64) { 2 }
    private val pkM = byteArrayOf(4) + ByteArray(64) { 3 }
    private val nonce = ByteArray(16) { 9 }

    @Test fun `derivations match the shared vectors`() {
        assertEquals("980145", TouchProtocol.sas(shared, pkT, pkM))
        val pair = TouchProtocol.pairSecret(shared)
        assertEquals("56efec2ae8fae151619afbcac4ec2bcbcb1041ca3859ffc77690371310eec166", TouchProtocol.hex(pair))
        val session = TouchProtocol.sessionKey(pair, nonce, pkT, pkM)
        assertEquals("654e0142592bddb138849e9ab31ef0492fd309fead26cc83f91b5924e21b2bc3", TouchProtocol.hex(session))
        assertEquals(
            "f0b9410d56c3032646fbbfcd7ef7ffb81543e06c320c0cc0119428bbbba77a7b",
            TouchProtocol.hex(TouchProtocol.authProof(pair, nonce, pkT, pkM)),
        )
        val json = TouchEvent.Down(0.5, 0.25).json(1)
        assertEquals("""{"s":1,"t":"down","x":0.50000,"y":0.25000}""", json)
        assertEquals(
            json + "\tbcaceeb4bf118f74bdd340d958072e1267298a7ed441417c8c1d523318e3f959",
            TouchProtocol.signLine(session, json),
        )
    }

    @Test fun `ecdh agrees both ways and keys are X9_63`() {
        val a = TouchProtocol.newKeyPair()
        val b = TouchProtocol.newKeyPair()
        val pa = TouchProtocol.publicKeyBytes(a)
        val pb = TouchProtocol.publicKeyBytes(b)
        assertEquals(65, pa.size)
        assertEquals(4.toByte(), pa[0])
        assertArrayEquals(TouchProtocol.sharedSecret(a, pb), TouchProtocol.sharedSecret(b, pa))
        assertEquals(32, TouchProtocol.sharedSecret(a, pb).size)
    }

    @Test fun `messages clamp and use dot decimals`() {
        assertEquals("""{"s":7,"t":"scroll","x":0.10000,"y":0.20000,"dx":0.00000,"dy":-0.05000}""",
            TouchEvent.Scroll(0.1, 0.2, 0.0, -0.05).json(7))
        assertTrue(TouchEvent.Move(5.0, -3.0).json(2).contains("\"x\":1.00000,\"y\":-1.00000"))
        assertArrayEquals(byteArrayOf(0x0a, -1), TouchProtocol.unhex("0aff"))
    }

    @Test fun `keyboard messages`() {
        assertEquals("""{"s":3,"t":"text","text":"h\u00e9llo \"x\""}""".replace("\\u00e9", "é"),
            TouchEvent.Text("héllo \"x\"").json(3))
        assertEquals("""{"s":4,"t":"key","k":"char:c","m":["cmd","shift"]}""", TouchEvent.Key("char:c", listOf("cmd", "shift")).json(4))
        assertEquals("""{"s":5,"t":"key","k":"enter","m":[]}""", TouchEvent.Key("enter").json(5))
    }
}
