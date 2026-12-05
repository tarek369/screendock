package com.cressu.screendock.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Transport commands a receiver can send back to an AirPlay sender (DACP). */
enum class RemoteCommand(val path: String) {
    PLAY_PAUSE("/ctrl-int/1/playpause"),
    PLAY("/ctrl-int/1/play"),
    PAUSE("/ctrl-int/1/pause"),
    NEXT("/ctrl-int/1/nextitem"),
    PREVIOUS("/ctrl-int/1/previtem"),
}

/**
 * Sends DACP (Digital Audio Control Protocol) commands to the sender: the sender advertises
 * `iTunes_Ctrl_<DACP-ID>._dacp._tcp` over mDNS; we resolve it and send HTTP GETs with the
 * session's `Active-Remote` header. Works with Music on macOS and iOS audio senders.
 * Adapted from jqssun/android-airplay-server DacpController (GPL-3.0).
 */
class DacpController(context: Context) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val exec: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "dacp").apply { isDaemon = true } }

    @Volatile private var dacpId = ""
    @Volatile private var activeRemote = ""
    @Volatile private var host = ""
    @Volatile private var port = 0
    @Volatile private var resolving = false
    @Volatile private var fallbackTries = 0
    private val main = Handler(Looper.getMainLooper())

    private val _ready = MutableStateFlow(false)
    /** True once the sender's control endpoint is known (controls can be shown). */
    val ready: StateFlow<Boolean> = _ready

    /** New session identity from the sender; resolves its endpoint when the id changed. */
    fun update(newDacpId: String, newActiveRemote: String) {
        if (!DacpIds.isValid(newDacpId) || newActiveRemote.isBlank()) return
        activeRemote = newActiveRemote
        if (newDacpId == dacpId && (host.isNotEmpty() || resolving)) return
        dacpId = newDacpId
        host = ""
        port = 0
        fallbackTries = 0
        _ready.value = false
        resolve()
    }

    fun send(command: RemoteCommand) = sendPath(command.name, command.path)

    /** Moves the sender's playhead (Music / iTunes DACP property). */
    fun seekTo(positionMs: Long) =
        sendPath("SEEK", "/ctrl-int/1/setproperty?dacp.playingtime=${positionMs.coerceAtLeast(0L)}")

    private fun sendPath(label: String, path: String) {
        if (host.isEmpty()) {
            // NSD may hang forever: ask ourselves too, so the next press works.
            if (!resolving) resolve() else { fallbackTries = 0; fallback(dacpId) }
            Log.w(TAG, "DACP $label: sender endpoint not resolved yet")
            return
        }
        val h = host
        val p = port
        val remote = activeRemote
        runCatching {
            exec.execute {
                try {
                    val status = DacpHttp.get(h, p, path, remote, TIMEOUT_MS)
                    if (status !in 200..299) Log.w(TAG, "DACP $label -> HTTP $status")
                    else Log.i(TAG, "DACP $label sent")
                } catch (e: Exception) {
                    Log.w(TAG, "DACP $label failed: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
        }
    }

    fun reset() {
        dacpId = ""
        activeRemote = ""
        host = ""
        port = 0
        _ready.value = false
    }

    fun release() {
        reset()
        main.removeCallbacksAndMessages(null)
        exec.shutdownNow()
    }

    @Suppress("DEPRECATION") // resolveService(info, listener): the callback API needs API 34
    private fun resolve() {
        val id = dacpId
        if (id.isEmpty()) return
        resolving = true
        val info = NsdServiceInfo().apply {
            serviceType = SERVICE_TYPE
            serviceName = DacpIds.serviceName(id)
        }
        try {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(si: NsdServiceInfo, code: Int) {
                    resolving = false
                    Log.w(TAG, "DACP resolve failed: $code")
                    main.post { fallback(id) }
                }

                override fun onServiceResolved(si: NsdServiceInfo) {
                    resolving = false
                    if (id != dacpId) return // a newer session took over
                    val addr = pickAddress(si) ?: return
                    host = addr
                    port = si.port
                    _ready.value = host.isNotEmpty() && port > 0
                    Log.i(TAG, "DACP resolved (port ${si.port})")
                }
            })
            main.postDelayed({ fallback(id) }, RESOLVE_TIMEOUT_MS)
        } catch (e: Exception) {
            resolving = false
            Log.w(TAG, "DACP resolve error: ${e.javaClass.simpleName}")
            main.post { fallback(id) }
        }
    }

    /** NSD failed or stays silent: one-shot mDNS query of our own, a few tries per session. */
    private fun fallback(id: String) {
        if (id.isEmpty() || id != dacpId || host.isNotEmpty() || fallbackTries >= MAX_FALLBACK_TRIES) return
        fallbackTries++
        runCatching {
            exec.execute {
                val found = runCatching {
                    DacpMdnsQuery.query("${DacpIds.serviceName(id)}.$SERVICE_TYPE.local", QUERY_TIMEOUT_MS)
                }.onFailure { Log.w(TAG, "DACP one-shot query error: ${it.javaClass.simpleName}") }.getOrNull()
                if (found != null && id == dacpId && host.isEmpty()) {
                    host = found.first
                    port = found.second
                    resolving = false
                    _ready.value = port > 0
                    Log.i(TAG, "DACP resolved by one-shot query (port $port)")
                } else if (found == null) {
                    Log.w(TAG, "DACP one-shot query: no answer")
                    main.post { fallback(id) }
                }
            }
        }
    }

    /** Prefer IPv4: Android's HTTP stack handles scoped (link-local) IPv6 literals poorly. */
    private fun pickAddress(si: NsdServiceInfo): String? {
        val all: List<InetAddress> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            si.hostAddresses
        } else {
            @Suppress("DEPRECATION") listOfNotNull(si.host)
        }
        val v4 = all.firstOrNull { it is Inet4Address }
        return (v4 ?: all.firstOrNull { !it.isLinkLocalAddress } ?: all.firstOrNull())?.hostAddress
    }

    private companion object {
        const val TAG = "AirplayDacp"
        const val SERVICE_TYPE = "_dacp._tcp"
        const val TIMEOUT_MS = 2000
        const val QUERY_TIMEOUT_MS = 2000
        const val RESOLVE_TIMEOUT_MS = 5_000L
        const val MAX_FALLBACK_TRIES = 3
    }
}

/**
 * Minimal HTTP/1.1 GET over a plain socket. The sender's DACP server is cleartext HTTP on the
 * LAN; Android's cleartext policy (network_security_config) blocks HttpURLConnection to it, and
 * opening that policy app-wide is not worth it for one request type.
 */
object DacpHttp {
    fun get(host: String, port: Int, path: String, activeRemote: String, timeoutMs: Int): Int {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            val out = socket.getOutputStream()
            out.write(request(host, port, path, activeRemote).toByteArray(Charsets.US_ASCII))
            out.flush()
            val statusLine = socket.getInputStream().bufferedReader(Charsets.US_ASCII).readLine()
                ?: throw IOException("no response")
            return parseStatus(statusLine) ?: throw IOException("bad status line")
        }
    }

    fun request(host: String, port: Int, path: String, activeRemote: String): String {
        val hostHeader = if (host.contains(':')) "[$host]:$port" else "$host:$port"
        return "GET $path HTTP/1.1\r\nHost: $hostHeader\r\nActive-Remote: $activeRemote\r\n" +
            "Connection: close\r\n\r\n"
    }

    /** "HTTP/1.1 204 No Content" -> 204; null when not an HTTP status line. */
    fun parseStatus(line: String): Int? {
        val parts = line.trim().split(' ')
        if (parts.size < 2 || !parts[0].startsWith("HTTP/")) return null
        return parts[1].toIntOrNull()
    }
}

/** Pure DACP id helpers (unit-tested). */
object DacpIds {
    /** DACP-ID is a 64-bit id in hex (16 digits; some senders drop leading zeros). */
    fun isValid(id: String): Boolean = id.length in 1..16 && id.all { it.isDigit() || it in 'A'..'F' || it in 'a'..'f' }

    fun serviceName(id: String): String = "iTunes_Ctrl_${id.uppercase()}"
}
