package com.cressu.screendock.touch

import android.content.Context
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** What the tablet's link to the ScreenDock Touch helper on the Mac is doing. */
sealed interface TouchLinkState {
    data object Off : TouchLinkState
    data object Connecting : TouchLinkState
    /** Nothing listens on the Mac: the helper is not installed / not running / turned off. */
    data object NoHelper : TouchLinkState
    /** First pairing: the Mac asks the user; both screens show [code]. */
    data class Pairing(val code: String) : TouchLinkState
    data class Ready(val macName: String, val accessibilityOk: Boolean) : TouchLinkState
    /** The user said "Don't Allow" on the Mac (or too many prompts). */
    data object Denied : TouchLinkState
    /** The Mac helper is older than [HelperVersion.MINIMUM]: it must update first. */
    data class HelperOutdated(val version: String) : TouchLinkState
}

/**
 * Tablet side of ScreenDock Touch (see mac-touch/PROTOCOL.md): connects to the Mac that is
 * mirroring (its address comes from the AirPlay connection), pairs once with a 6-digit code,
 * then streams signed touch messages. Retries every [RETRY_MS] while [start]ed.
 */
class MacTouchLink(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow<TouchLinkState>(TouchLinkState.Off)
    val state: StateFlow<TouchLinkState> = _state

    private val outbox = LinkedBlockingQueue<TouchEvent>(OUTBOX_MAX)
    @Volatile private var running = false
    @Volatile private var socket: Socket? = null
    private var worker: Thread? = null

    private val deviceId: String by lazy {
        prefs.getString(KEY_DEVICE_ID, null) ?: TouchProtocol.hex(ByteArray(16).also { SecureRandom().nextBytes(it) })
            .also { prefs.edit().putString(KEY_DEVICE_ID, it).apply() }
    }

    /** Connect (and keep reconnecting) to [host]; [streamSize] is read at each connect. */
    @Synchronized
    fun start(host: String, tabletName: String, streamSize: () -> Pair<Int, Int>) {
        if (running) return
        running = true
        worker = Thread({ loop(host, tabletName, streamSize) }, "mac-touch").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        running = false
        runCatching { socket?.close() }
        worker?.interrupt()
        worker = null
        outbox.clear()
        _state.value = TouchLinkState.Off
    }

    /** Queue a touch; dropped unless the link is ready. Never blocks. */
    fun send(event: TouchEvent) {
        if (_state.value !is TouchLinkState.Ready) return
        if (!outbox.offer(event)) { outbox.poll(); outbox.offer(event) }
    }

    private fun loop(host: String, tabletName: String, streamSize: () -> Pair<Int, Int>) {
        var deniedOnce = false
        while (running) {
            try {
                _state.value = TouchLinkState.Connecting
                runSession(host, tabletName, streamSize())
            } catch (e: ConnectException) {
                _state.value = TouchLinkState.NoHelper
            } catch (e: OutdatedException) {
                _state.value = TouchLinkState.HelperOutdated(e.version)
            } catch (e: DeniedException) {
                _state.value = TouchLinkState.Denied
                deniedOnce = true
            } catch (e: Exception) {
                if (running) Log.w(TAG, "touch link: ${e.javaClass.simpleName}: ${e.message}")
                if (_state.value !is TouchLinkState.Denied && _state.value !is TouchLinkState.HelperOutdated) {
                    _state.value = TouchLinkState.NoHelper
                }
            } finally {
                runCatching { socket?.close() }
                socket = null
            }
            if (deniedOnce) return // do not keep prompting the Mac this session
            try { Thread.sleep(RETRY_MS) } catch (_: InterruptedException) { return }
        }
    }

    private class DeniedException : Exception()
    private class OutdatedException(val version: String) : Exception()

    private fun runSession(host: String, tabletName: String, size: Pair<Int, Int>) {
        val s = Socket()
        socket = s
        s.tcpNoDelay = true
        s.connect(InetSocketAddress(InetAddress.getByName(host), TouchProtocol.PORT), CONNECT_TIMEOUT_MS)
        s.soTimeout = HANDSHAKE_TIMEOUT_MS
        val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
        val out = s.getOutputStream()

        val hello = JSONObject(reader.readLine() ?: throw java.io.EOFException("no hello"))
        require(hello.optString("t") == "hello") { "unexpected ${hello.optString("t")}" }
        val macId = hello.getString("mid")
        val macName = hello.optString("name", "Mac")
        val helperVersion = hello.optString("app", "0")
        if (!HelperVersion.isSupported(helperVersion)) throw OutdatedException(helperVersion)
        val pkM = Base64.decode(hello.getString("pk"), Base64.NO_WRAP)
        val nonce = Base64.decode(hello.getString("nonce"), Base64.NO_WRAP)
        val kp = TouchProtocol.newKeyPair()
        val pkT = TouchProtocol.publicKeyBytes(kp)

        val stored = prefs.getString(KEY_SECRET + macId, null)?.let { Base64.decode(it, Base64.NO_WRAP) }
        val base = JSONObject()
            .put("id", deviceId).put("name", tabletName)
            .put("pk", Base64.encodeToString(pkT, Base64.NO_WRAP))
            .put("w", size.first).put("h", size.second)
        val secret: ByteArray
        if (stored != null) {
            base.put("t", "auth").put("proof", TouchProtocol.hex(TouchProtocol.authProof(stored, nonce, pkT, pkM)))
            writeLine(out, base.toString())
            secret = stored
        } else {
            base.put("t", "pair")
            writeLine(out, base.toString())
            val shared = TouchProtocol.sharedSecret(kp, pkM)
            _state.value = TouchLinkState.Pairing(TouchProtocol.sas(shared, pkT, pkM))
            s.soTimeout = PAIRING_TIMEOUT_MS
            secret = TouchProtocol.pairSecret(shared)
        }

        // Wait for "ready" (or an error); "confirm" just means the Mac is asking the user.
        var ready: JSONObject? = null
        while (ready == null) {
            val msg = JSONObject(reader.readLine() ?: throw java.io.EOFException("closed"))
            when (msg.optString("t")) {
                "confirm" -> {}
                "ready" -> ready = msg
                "error" -> when (msg.optString("code")) {
                    "denied" -> throw DeniedException()
                    "unpaired" -> { prefs.edit().remove(KEY_SECRET + macId).apply(); throw IllegalStateException("unpaired, will pair") }
                    else -> throw IllegalStateException("mac error ${msg.optString("code")}")
                }
            }
        }
        if (stored == null) prefs.edit().putString(KEY_SECRET + macId, Base64.encodeToString(secret, Base64.NO_WRAP)).apply()
        val sessionKey = TouchProtocol.sessionKey(secret, nonce, pkT, pkM)
        _state.value = TouchLinkState.Ready(macName, ready.optBoolean("accessibility", true))
        Log.i(TAG, "touch link ready with $macName")

        // Writer loop; a reader thread notices the Mac closing the connection.
        s.soTimeout = 0
        val readerThread = Thread({ runCatching { while (reader.readLine() != null) Unit }; runCatching { s.close() } }, "mac-touch-read")
            .apply { isDaemon = true; start() }
        var seq = 0L
        outbox.clear()
        try {
            while (running && !s.isClosed) {
                val ev = outbox.poll(KEEPALIVE_MS, TimeUnit.MILLISECONDS) ?: continue
                writeLine(out, TouchProtocol.signLine(sessionKey, ev.json(++seq)))
            }
        } finally {
            readerThread.interrupt()
        }
        throw java.io.EOFException("link closed")
    }

    private fun writeLine(out: OutputStream, line: String) {
        out.write((line + "\n").toByteArray(Charsets.UTF_8))
        out.flush()
    }

    companion object {
        private const val TAG = "AirplayTouch"
        const val PREFS = "touch_link"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_SECRET = "secret_"
        private const val RETRY_MS = 5_000L
        private const val CONNECT_TIMEOUT_MS = 2_000
        private const val HANDSHAKE_TIMEOUT_MS = 5_000
        private const val PAIRING_TIMEOUT_MS = 75_000
        private const val KEEPALIVE_MS = 1_000L
        private const val OUTBOX_MAX = 256
    }
}

/** Mac helper versions this app works with (pure, unit-tested). */
object HelperVersion {
    /** Oldest ScreenDock Touch that speaks everything this app sends (keyboard included). */
    const val MINIMUM = "0.1.0"

    fun isSupported(version: String): Boolean = compare(version, MINIMUM) >= 0

    /** Numeric dotted compare: "0.10.0" > "0.9.3"; missing parts count as 0; junk counts as 0. */
    fun compare(a: String, b: String): Int {
        val pa = a.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = (pa.getOrElse(i) { 0 }).compareTo(pb.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }
}
