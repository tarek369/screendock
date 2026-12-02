package com.cressu.screendock.touch

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * ScreenDock Touch protocol v1 (tablet -> Mac helper), see mac-touch/PROTOCOL.md.
 * Pure crypto + framing; the Swift helper implements the same functions (shared test vectors).
 *
 * - Every connection: P-256 ECDH (fresh keys) -> `shared`.
 * - First pairing: both show [sas] (6 digits); after the user allows it on the Mac,
 *   `pairSecret = HMAC(shared, "screendock-touch pair")` is stored on both sides.
 * - Each session: `sessionKey = HMAC(pairSecret, "session" | nonceMac | pkTablet | pkMac)`;
 *   the tablet proves it holds pairSecret with [authProof]; every message line is
 *   `<json>\t<hex HMAC(sessionKey, json)>` with a strictly increasing "s" (sequence).
 */
object TouchProtocol {
    const val PORT = 47610
    const val VERSION = 1

    fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    /** X9.63 uncompressed point (0x04 | X | Y, 65 bytes), the format CryptoKit uses. */
    fun publicKeyBytes(kp: KeyPair): ByteArray {
        val w = (kp.public as ECPublicKey).w
        return byteArrayOf(4) + fixed32(w.affineX) + fixed32(w.affineY)
    }

    /** ECDH with the peer's X9.63 public key; returns the 32-byte shared secret (x coordinate). */
    fun sharedSecret(own: KeyPair, peerX963: ByteArray): ByteArray {
        require(peerX963.size == 65 && peerX963[0] == 4.toByte()) { "bad peer key" }
        val params = (own.public as ECPublicKey).params
        val point = ECPoint(BigInteger(1, peerX963.copyOfRange(1, 33)), BigInteger(1, peerX963.copyOfRange(33, 65)))
        val peer = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, params))
        return KeyAgreement.getInstance("ECDH").run {
            init(own.private)
            doPhase(peer, true)
            generateSecret()
        }
    }

    /** Short authentication string both screens show while pairing (000000-999999). */
    fun sas(shared: ByteArray, pkTablet: ByteArray, pkMac: ByteArray): String {
        val h = MessageDigest.getInstance("SHA-256").digest("screendock-touch sas".toByteArray() + shared + pkTablet + pkMac)
        val n = ((h[0].toLong() and 0xff) shl 24) or ((h[1].toLong() and 0xff) shl 16) or
            ((h[2].toLong() and 0xff) shl 8) or (h[3].toLong() and 0xff)
        return "%06d".format(n % 1_000_000L)
    }

    fun pairSecret(shared: ByteArray): ByteArray = hmac(shared, "screendock-touch pair".toByteArray())

    fun sessionKey(pairSecret: ByteArray, nonceMac: ByteArray, pkTablet: ByteArray, pkMac: ByteArray): ByteArray =
        hmac(pairSecret, "session".toByteArray() + nonceMac + pkTablet + pkMac)

    fun authProof(pairSecret: ByteArray, nonceMac: ByteArray, pkTablet: ByteArray, pkMac: ByteArray): ByteArray =
        hmac(pairSecret, "auth".toByteArray() + nonceMac + pkTablet + pkMac)

    /** One signed line (without the trailing newline). */
    fun signLine(sessionKey: ByteArray, json: String): String = json + "\t" + hex(hmac(sessionKey, json.toByteArray()))

    fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

    fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

    private fun fixed32(v: BigInteger): ByteArray {
        val b = v.toByteArray()
        return when {
            b.size == 32 -> b
            b.size > 32 -> b.copyOfRange(b.size - 32, b.size)
            else -> ByteArray(32 - b.size) + b
        }
    }
}

/** Touch messages (normalized 0..1 coordinates on the mirrored picture). */
sealed interface TouchEvent {
    fun json(seq: Long): String

    data class Down(val x: Double, val y: Double) : TouchEvent {
        override fun json(seq: Long) = """{"s":$seq,"t":"down","x":${f(x)},"y":${f(y)}}"""
    }
    data class Move(val x: Double, val y: Double) : TouchEvent {
        override fun json(seq: Long) = """{"s":$seq,"t":"move","x":${f(x)},"y":${f(y)}}"""
    }
    data class Up(val x: Double, val y: Double) : TouchEvent {
        override fun json(seq: Long) = """{"s":$seq,"t":"up","x":${f(x)},"y":${f(y)}}"""
    }
    /** Two-finger tap. */
    data class RightClick(val x: Double, val y: Double) : TouchEvent {
        override fun json(seq: Long) = """{"s":$seq,"t":"rclick","x":${f(x)},"y":${f(y)}}"""
    }
    /** Two-finger scroll; deltas as a fraction of the picture size (positive = content moves down/right). */
    data class Scroll(val x: Double, val y: Double, val dx: Double, val dy: Double) : TouchEvent {
        override fun json(seq: Long) = """{"s":$seq,"t":"scroll","x":${f(x)},"y":${f(y)},"dx":${f(dx)},"dy":${f(dy)}}"""
    }

    /** Typed characters (inserted as Unicode on the Mac, so accents and emoji work). */
    data class Text(val text: String) : TouchEvent {
        override fun json(seq: Long) = """{"s":$seq,"t":"text","text":${q(text)}}"""
    }
    /** A named key ("enter", "backspace", "left", ...) or "char:c" for a shortcut, with modifiers. */
    data class Key(val key: String, val mods: List<String> = emptyList()) : TouchEvent {
        override fun json(seq: Long) =
            """{"s":$seq,"t":"key","k":${q(key)},"m":[${mods.joinToString(",") { "\"$it\"" }}]}"""
    }

    private companion object {
        fun f(v: Double): String = "%.5f".format(java.util.Locale.ROOT, v.coerceIn(-1.0, 1.0))

        /** JSON string literal (quotes, backslashes and control characters escaped). */
        fun q(v: String): String = buildString {
            append('"')
            for (c in v) when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c < ' ' -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
            append('"')
        }
    }
}
