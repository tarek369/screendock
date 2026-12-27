package com.cressu.screendock.service

import android.content.pm.PackageManager
import com.cressu.screendock.BuildConfig
import kotlinx.coroutines.isActive
import com.cressu.screendock.renderer.QualityFallback
import com.cressu.screendock.renderer.NoPicturePolicy
import com.cressu.screendock.renderer.VideoSnapshot
import com.cressu.screendock.renderer.VideoStatus
import android.app.ActivityManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.core.app.ServiceCompat
import androidx.media3.common.Player
import com.cressu.screendock.R
import com.cressu.screendock.bridge.NativeBridge
import com.cressu.screendock.bridge.RaopCallbackHandler
import com.cressu.screendock.discovery.NsdServiceManager
import com.cressu.screendock.discovery.DiscoveryStatus
import com.cressu.screendock.discovery.UsbMdnsAdvertiser
import com.cressu.screendock.discovery.WifiTetheringMonitor
import com.cressu.screendock.remote.DacpController
import com.cressu.screendock.touch.MacTouchLink
import com.cressu.screendock.touch.TouchEvent
import com.cressu.screendock.touch.TouchLinkState
import com.cressu.screendock.remote.RemoteCommand
import com.cressu.screendock.discovery.isLegacyWifiFallbackNeeded
import com.cressu.screendock.model.HwAddressProvider
import com.cressu.screendock.renderer.AudioRenderer
import com.cressu.screendock.renderer.DecoderCaps
import com.cressu.screendock.renderer.NativeAudioConfig
import com.cressu.screendock.renderer.queryDeviceAudioOutput
import com.cressu.screendock.renderer.ScaleMode
import com.cressu.screendock.renderer.VideoRenderer
import com.cressu.screendock.settings.AirPlaySettings
import com.cressu.screendock.settings.FpsPolicy
import com.cressu.screendock.settings.PinMode
import com.cressu.screendock.settings.SettingsRepository
import com.cressu.screendock.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "AirPlayService"

/**
 * Foreground service hosting the UxPlay native server (FR-8).
 *
 * **Threading model.** Every lifecycle operation (start / stop / restart / re-advertise /
 * shutdown) is a message on [ops], consumed by ONE coroutine, so they are strictly serialized
 * and a newer RESTART supersedes queued ones. Native teardown (which joins native threads) and
 * renderer release therefore never run on the main thread. Native callbacks arrive on UxPlay
 * pthreads and only touch thread-safe state.
 *
 * Start with [ACTION_START]/[ACTION_USER_START]; the service foregrounds itself on every
 * `onStartCommand` (required, or the OS kills the app) and stays until [ACTION_STOP].
 */
class AirPlayService : Service(), RaopCallbackHandler {

    private sealed interface Op {
        object Start : Op
        object Restart : Op
        object Readvertise : Op
        class Stop(val startId: Int, val showStoppedCard: Boolean) : Op
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private val ops = Channel<Op>(Channel.UNLIMITED)
    private lateinit var lifecycleJob: Job

    private lateinit var settingsRepo: SettingsRepository
    private lateinit var notifier: ReceiverNotification
    private lateinit var hls: HlsPlayerController
    private lateinit var limiter: LimiterCoordinator
    private lateinit var audioFocus: AudioFocusController
    private val gate = ApprovalGate()

    @Volatile private var handle: Long = 0L
    @Volatile private var settingsNow = AirPlaySettings()
    @Volatile private var allowedDevices: Set<String> = emptySet()
    @Volatile private var admittedSender: String = ""
    @Volatile private var destroyed = false
    @Volatile private var fgActive = false
    @Volatile private var mdnsError = false

    private var nsdManager: NsdServiceManager? = null
    private var networkWatcher: NetworkWatcher? = null
    private var usbMdns: UsbMdnsAdvertiser? = null
    private var wifiMdns: UsbMdnsAdvertiser? = null
    private var hotspotMdns: UsbMdnsAdvertiser? = null
    private var wifiTethering: WifiTetheringMonitor? = null
    private var audioRenderer: AudioRenderer? = null
    private var mediaSession: MediaSessionController? = null
    /** Play/pause/next back to the sender (DACP); one per service. */
    private val dacp by lazy { DacpController(applicationContext) }
    private var pictureWatch: Job? = null
    private var slowWatch: Job? = null
    /** "Auto" quality: device test, result and limits. */
    private val autoQuality by lazy { AutoQualityController(applicationContext, scope) }
    /** A lower quality was saved during the session: restart once it ends so senders get it. */
    @Volatile private var reAdvertiseAfterSession = false
    /** At most ONE automatic quality step per session (slow decoder and no-picture could both fire). */
    private val autoLoweredThisSession = AtomicBoolean(false)
    /** Touch control of a mirroring Mac via the ScreenDock Touch helper (Pro). */
    private val touchLink by lazy { MacTouchLink(applicationContext) }
    /** After "Stop streaming": refuse senders until this elapsedRealtime (they auto-reconnect). */
    @Volatile private var refuseUntilMs = 0L
    private var wifiLock: WifiManager.WifiLock? = null
    private val wifiLockMutex = Any()
    private val sessionLock = Any()

    private val stateLock = Any()
    private val connCount = AtomicInteger(0)
    private val activity = AtomicLong(0)   // bumps on conn_init and first media; reset-watchdog input
    /** Bumped whenever a cover still being decoded is no longer wanted. */
    private val coverGen = AtomicInteger(0)
    @Volatile private var coverArrivedAtMs = 0L
    @Volatile private var sessionStartElapsed = 0L
    // Last-session record (survives process death; see [LastSession]).
    private val lastSessionStore by lazy { LastSessionStore(applicationContext) }
    @Volatile private var sessionStartWall = 0L
    private var sessionRecorder: Job? = null
    private val recordLock = Any()
    /** Why the next [teardown] ends a running session; set by whoever queues [Op.Restart]. */
    @Volatile private var restartReason: String? = null
    @Volatile private var sessionAlerted = false
    @Volatile private var lastNotifKey: Any? = null

    // ---- Service lifecycle (main thread) ------------------------------------------------

    override fun onCreate() {
        super.onCreate()
        serviceAlive = true
        settingsRepo = SettingsRepository(applicationContext)
        notifier = ReceiverNotification(applicationContext).also { it.createChannels() }
        activeGate = gate
        audioFocus = AudioFocusController(applicationContext)
        hls = HlsPlayerController(applicationContext, { activeHandle }, { onHlsFinished() })
        limiter = LimiterCoordinator(
            scope = scope, repo = settingsRepo, limiter = FreeLimitTest.limiter(),
            onCooldownChanged = { until -> _cooldownUntilMs.value = if (proUnlocked.value) 0L else until },
            onExhausted = ::onLimitExhausted,
            onEndingSoon = { endsAt -> _freeEndsAtMs.value = if (proUnlocked.value) 0L else endsAt },
        )
        scope.launch { hls.player.collect { _hlsPlayer.value = it } }
        scope.launch {
            settingsRepo.settings.collect { s ->
                settingsNow = s
                videoRenderer?.scaleMode = parseScale(s.scaleMode)
                audioRenderer?.followSenderVolume = s.syncSenderVolume
                applyAudioPacing()
            }
        }
        scope.launch { proUnlocked.collect { limiter.publishCooldown(); updateLimiterCounting(); updateTouchLink() } }
        activeTouchLink = touchLink
        scope.launch { touchLink.state.collect { _touchLinkState.value = it } }
        activeDacp = dacp
        scope.launch { dacp.ready.collect { ready -> _remoteControlsReady.value = ready; refreshMediaSessionPlayback() } }
        lifecycleJob = scope.launch { runLifecycle() }
        _receiverEnabled.value = ReceiverPrefs.isEnabled(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every start delivery must be matched by startForeground() or the OS throws
        // ForegroundServiceDidNotStartInTimeException (even for STOP / sticky null-intent restarts).
        if (!enterForeground()) {
            if (intent?.action == ACTION_STOP) {
                setEnabled(false) // stopSelf below tears the receiver down
            }
            if (intent?.getBooleanExtra(EXTRA_FROM_BOOT, false) == true) {
                runCatching { notifier.notifyBootPrompt() }
            }
            stopSelf(startId)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> {
                setEnabled(false)
                ops.trySend(Op.Stop(startId, showStoppedCard = true))
            }
            ACTION_USER_START -> {
                setEnabled(true)
                notifier.cancelStopped()
                ops.trySend(Op.Start)
            }
            ACTION_RESTART -> { restartReason = EndReason.SETTINGS; ops.trySend(Op.Restart) }
            ACTION_LOWER_QUALITY -> scope.launch { lowerQuality(automatic = false) }
            ACTION_RETEST_QUALITY -> scope.launch { retestQuality() }
            ACTION_STOP_STREAMING -> {
                Log.i(TAG, "user stopped streaming")
                refuseUntilMs = SystemClock.elapsedRealtime() + STOP_REFUSE_MS
                restartReason = EndReason.STOP_STREAMING
                ops.trySend(Op.Restart)
            }
            ACTION_APPROVE -> gate.answer(true)
            ACTION_DENY -> gate.answer(false)
            else -> { // ACTION_START and the null-intent sticky restart
                if (_receiverEnabled.value) ops.trySend(Op.Start)
                else ops.trySend(Op.Stop(startId, showStoppedCard = false))
            }
        }
        return START_STICKY
    }

    /** The product is a persistent receiver: swiping the task away keeps it running while enabled. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "task removed; enabled=${_receiverEnabled.value}")
        if (!_receiverEnabled.value) stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        destroyed = true
        serviceAlive = false
        fgActive = false
        ops.close() // consumer drains, then tears everything down off the main thread
        previousShutdown = lifecycleJob
        if (activeGate === gate) activeGate = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun setEnabled(enabled: Boolean) {
        ReceiverPrefs.setEnabled(applicationContext, enabled)
        _receiverEnabled.value = enabled
    }

    private fun enterForeground(): Boolean {
        val n = notifier.buildForeground(currentModel(starting = true), settingsNow.displayName, null, null, null)
        return try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else 0
            ServiceCompat.startForeground(this, ReceiverNotification.NOTIF_FOREGROUND, n, type)
            fgActive = true
            true
        } catch (t: Throwable) {
            // e.g. ForegroundServiceStartNotAllowedException / missing FGS permission: never crash.
            Log.e(TAG, "startForeground failed", t)
            _errorMessage.value = getString(R.string.error_start_failed, t.javaClass.simpleName)
            false
        }
    }

    // ---- Serialized lifecycle ---------------------------------------------------------

    private suspend fun runLifecycle() {
        try {
            for (first in ops) {
                val batch = mutableListOf(first)
                while (true) batch += ops.tryReceive().getOrNull() ?: break
                batch.forEachIndexed { i, op ->
                    // A later Start/Restart/Stop makes earlier start-ish ops redundant (latest wins).
                    val superseded = op !is Op.Stop && batch.drop(i + 1).any { it !is Op.Readvertise }
                    if (!superseded && !destroyed) runOp(op)
                }
            }
        } finally {
            withContext(NonCancellable) {
                teardown()
                hls.release()
                mediaSession?.release(); mediaSession = null
                if (activeDacp === dacp) activeDacp = null
                if (activeTouchLink === touchLink) activeTouchLink = null
                touchLink.stop()
                dacp.release()
                scope.cancel()
            }
        }
    }

    private suspend fun runOp(op: Op) {
        try {
            when (op) {
                Op.Start -> doStart()
                Op.Restart -> { teardown(); doStart() }
                Op.Readvertise -> doReadvertise()
                is Op.Stop -> {
                    teardown()
                    main.post { finishStop(op) }
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "lifecycle op failed: $op", t)
            surfaceError(t)
            runCatching { teardown() }
        }
    }

    private fun finishStop(op: Op.Stop) {
        if (_receiverEnabled.value) return // user pressed Start again while we were stopping
        fgActive = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (op.showStoppedCard) notifier.notifyStopped()
        stopSelf(op.startId) // no-op if a newer start command was delivered
    }

    private suspend fun doStart() {
        previousShutdown?.takeIf { it !== lifecycleJob }?.join()
        if (handle != 0L) return
        if (!NativeBridge.isLoaded()) {
            _errorMessage.value = getString(R.string.error_native_not_loaded)
            refreshAll(); return
        }
        val settings = settingsRepo.current()
        settingsNow = settings
        proUnlocked.value = FreeLimitTest.pro(proUnlocked.value || settings.proUnlocked)
        limiter.load()
        allowedDevices = settingsRepo.allowedDevices()

        videoRenderer = VideoRenderer().also { it.scaleMode = parseScale(settings.scaleMode) }
        audioRenderer = AudioRenderer(NativeAudioConfig(settings.lowLatencyAudio, settings.audioCushionMs), queryDeviceAudioOutput(this))
        audioRenderer?.followSenderVolume = settings.syncSenderVolume
        // Responsive mirroring: never hold frames for lip sync (lowest latency for desktop use).
        videoRenderer?.audioActive = { !settingsNow.responsiveMirroring && audioRenderer?.isActive == true }
        applyAudioPacing()

        val hwAddr = HwAddressProvider.getHardwareAddress(applicationContext)
        val keyFile = File(filesDir, "airplay_key.pem").absolutePath
        val h = NativeBridge.init(this, hwAddr, settings.displayName, keyFile, settings.pinMode != PinMode.OFF)
        if (h == 0L) throw IllegalStateException("native init failed")
        handle = h
        configureNative(h, settings)
        val port = NativeBridge.start(h, 0 /* OS-assigned */)
        if (port <= 0) throw IllegalStateException("native start failed (port=$port)")
        activeHandle = h
        Log.i(TAG, "native server bound on port $port")

        DiscoveryStatus.reset()
        val airplayTxt = NativeBridge.getAirplayTxtRecords(h)
        val raopTxt = NativeBridge.getRaopTxtRecords(h)
        val raopName = NativeBridge.getRaopServiceName(h)
        val mdnsServices = UsbMdnsAdvertiser.servicesFor(settings.displayName, port, airplayTxt, raopTxt, raopName)
        nsdManager = NsdServiceManager(applicationContext, ::onNsdStatus).also {
            it.start(settings.displayName, port, airplayTxt, raopTxt, raopName)
        }
        networkWatcher = NetworkWatcher(applicationContext) { ops.trySend(Op.Readvertise) }.also { it.start() }
        val isHotspotInterface: (String) -> Boolean
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            val monitor = WifiTetheringMonitor(applicationContext).also { it.start() }
            wifiTethering = monitor
            isHotspotInterface = { name -> name in monitor.interfaces }
            hotspotMdns = UsbMdnsAdvertiser(mdnsServices, isHotspotInterface, label = "hotspot") { iface, _ ->
                Log.i(TAG, "Wi-Fi hotspot link " + (iface?.let { "up on $it" } ?: "down"))
                ops.trySend(Op.Readvertise)
            }.also { it.start() }
        } else {
            isHotspotInterface = { false }
        }
        if (UsbMdnsAdvertiser.isNeeded()) {
            usbMdns = UsbMdnsAdvertiser(mdnsServices) { iface, addr ->
                Log.i(TAG, "USB link " + (iface?.let { "up on $it (${addr?.hostAddress})" } ?: "down"))
            }.also { it.start() }
        }
        if (isLegacyWifiFallbackNeeded(Build.VERSION.SDK_INT, Build.MANUFACTURER, Build.BRAND)) {
            // Android 7.x, 14+ and Huawei/Honor: our own responder beside NsdManager; yields while the system answers.
            wifiMdns = UsbMdnsAdvertiser.forLegacyWifi(
                onAnswering = { answering -> DiscoveryStatus.update { it.copy(wifiFallbackAnswering = answering) } },
                services = mdnsServices,
                isHotspotInterface = isHotspotInterface,
            ) { iface, addr ->
                Log.i(TAG, "Wi-Fi fallback mDNS " + (iface?.let { "on $it (${addr?.hostAddress})" } ?: "down"))
                DiscoveryStatus.update { it.copy(wifiFallbackResponder = iface != null) }
            }.also { it.start() }
        }

        _errorMessage.value = null
        mdnsError = false
        _state.value = ReceiverState.WAITING
        refreshAll()
        Log.i(TAG, "Receiver advertising as \"${settings.displayName}\"")
        maybeProbeQuality(PROBE_AFTER_START_MS)
    }

    private fun configureNative(h: Long, s: AirPlaySettings) {
        var adv = chooseAdvertised(s)
        if (BuildConfig.DEBUG) adv = DebugOverride.apply(applicationContext, adv)
        NativeBridge.setH265Enabled(h, adv.h265)
        NativeBridge.setDisplaySize(h, adv.width, adv.height, adv.fps)
        VideoStatus.update {
            it.copy(advertisedWidth = adv.width, advertisedHeight = adv.height, advertisedFps = adv.fps, h265Advertised = adv.h265)
        }
        AutoQualityStatus.update {
            it.copy(advertisedWidth = adv.width, advertisedHeight = adv.height, advertisedFps = adv.fps, h265 = adv.h265)
        }
        NativeBridge.setHlsEnabled(h, s.hlsEnabled)
        val pin = when (s.pinMode) {
            PinMode.FIXED -> s.fixedPin.takeIf { it.length == 4 && it.all(Char::isDigit) }
            else -> null // RANDOM (or FIXED with an invalid value): native generates one per pairing
        }
        NativeBridge.setPin(h, pin)
    }

    /**
     * The mode to advertise. Custom: the user's size and rate, fitted to the decoder. Auto: the
     * decoder-test result for this panel (or, before the first test, the native size at 60 fps
     * fitted to the decoder, as before), with H.265 only where the test allowed it.
     */
    private fun chooseAdvertised(s: AirPlaySettings): DecoderCaps.Advertised {
        if (!s.qualityAuto) {
            val (wantW, wantH) = wantedAdvertisedSize(s)
            return DecoderCaps.chooseAdvertised(wantW, wantH, s.maxFps, s.fpsExplicit, s.h265Enabled)
        }
        val (pw, ph) = panelSize()
        autoQuality.publish(pw, ph)
        val r = autoQuality.resolve(pw, ph)
            ?: return DecoderCaps.chooseAdvertised(pw, ph, FpsPolicy.DEFAULT_FPS, false, s.h265Enabled)
        Log.i(TAG, "auto quality: ${r.candidate.width}x${r.candidate.height}@${r.candidate.fps} (tier ${r.candidate.tier})")
        return DecoderCaps.chooseAdvertised(
            r.candidate.width, r.candidate.height, r.candidate.fps, false, s.h265Enabled && r.h265Allowed,
        )
    }

    private fun panelSize(): Pair<Int, Int> = wantedAdvertisedSize(settingsNow.copy(maxWidth = 0, maxHeight = 0))

    /** Runs the "Auto" decoder test while nobody is connected; re-advertises if the mode changes. */
    private fun maybeProbeQuality(delayMs: Long) {
        if (!settingsNow.qualityAuto || handle == 0L) return
        val (pw, ph) = panelSize()
        autoQuality.maybeProbe(pw, ph, delayMs, isIdle = { connCount.get() == 0 && handle != 0L }) {
            val v = VideoStatus.current()
            val r = autoQuality.resolve(pw, ph) ?: return@maybeProbe
            val newAdv = DecoderCaps.chooseAdvertised(
                r.candidate.width, r.candidate.height, r.candidate.fps, false, settingsNow.h265Enabled && r.h265Allowed,
            )
            val changed = newAdv.width != v.advertisedWidth || newAdv.height != v.advertisedHeight ||
                newAdv.fps != v.advertisedFps || newAdv.h265 != v.h265Advertised
            if (changed && connCount.get() == 0 && handle != 0L && _receiverEnabled.value) {
                Log.i(TAG, "auto quality test done: re-advertising ${newAdv.width}x${newAdv.height}@${newAdv.fps} h265=${newAdv.h265}")
                ops.trySend(Op.Restart)
            }
        }
    }

    private suspend fun doReadvertise() {
        if (handle == 0L) return
        val onLan = hasLan()
        if (!onLan && hotspotMdns?.hasLink != true) {
            _errorMessage.value = getString(R.string.error_no_network)
            refreshAll(); return
        }
        if (_errorMessage.value == getString(R.string.error_no_network)) _errorMessage.value = null
        if (onLan) nsdManager?.readvertise()
        refreshAll()
    }

    /** Stops native first (joins its threads), THEN releases renderers. Idempotent; IO thread only. */
    private fun teardown() {
        Log.i(TAG, "teardown")
        finishSessionRecorder(restartReason ?: EndReason.RECEIVER_STOPPED)
        restartReason = null
        autoQuality.cancelProbe()
        gate.cancelAll()
        networkWatcher?.stop(); networkWatcher = null
        nsdManager?.stop(); nsdManager = null
        usbMdns?.stop(); usbMdns = null
        wifiMdns?.stop(); wifiMdns = null
        hotspotMdns?.stop(); hotspotMdns = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            wifiTethering?.stop(); wifiTethering = null
        }
        val h = handle
        activeHandle = 0L
        hls.stopAndWait() // no HLS push may reach native after this point
        if (h != 0L) {
            try { NativeBridge.stop(h) } catch (t: Throwable) { Log.e(TAG, "native stop", t) }
            try { NativeBridge.destroy(h) } catch (t: Throwable) { Log.e(TAG, "native destroy", t) }
            handle = 0L
        }
        val vr = videoRenderer
        videoRenderer = null
        vr?.release()
        audioRenderer?.release(); audioRenderer = null
        connCount.set(0)
        resetSessionState(countSuccess = false)
        synchronized(stateLock) { _state.value = ReceiverState.IDLE }
        releaseWifiLock()
        limiter.setCounting(false)
        refreshAll()
    }

    private fun surfaceError(t: Throwable) {
        _errorMessage.value = getString(R.string.error_start_failed, t.message ?: t.javaClass.simpleName)
        refreshAll()
    }

    private fun onNsdStatus(code: Int?) {
        if (code == null) {
            if (mdnsError) { mdnsError = false; _errorMessage.value = null }
        } else {
            mdnsError = true
            _errorMessage.value = getString(R.string.error_mdns_failed, code)
        }
        refreshAll()
    }

    private fun hasLan(): Boolean {
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        return cm.allNetworks.any { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                    it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
            } == true
        }
    }

    private fun onLimitExhausted() {
        Log.i(TAG, "free session limit reached; ending session")
        _sessionLimitHit.value = true
        restartReason = EndReason.FREE_LIMIT
        ops.trySend(Op.Restart) // internal: no startForegroundService from the background
    }

    /**
     * The size the user asked for. The 0x0 "Native" sentinel maps to the real panel resolution
     * (landscape-oriented), capped at 4K; [DecoderCaps.chooseAdvertised] then fits it to what the
     * decoders can really do (strict decoders stay black on streams beyond their limits;
     * adapted from jqssun/android-airplay-server PR #31, GPL-3.0).
     */
    private fun wantedAdvertisedSize(settings: AirPlaySettings): Pair<Int, Int> {
        if (settings.maxWidth > 0 && settings.maxHeight > 0) return settings.maxWidth to settings.maxHeight
        val (w, h) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            @Suppress("DEPRECATION")
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
        var pw = maxOf(w, h)
        var ph = minOf(w, h)
        if (pw > 3840) { ph = ph * 3840 / pw; pw = 3840 }
        Log.i(TAG, "Native resolution advertised: ${pw}x${ph}")
        return pw to ph
    }

    private fun parseScale(name: String): ScaleMode =
        runCatching { ScaleMode.valueOf(name) }.getOrDefault(ScaleMode.FIT)

    // ---- derived state: notification, locks, limiter, media session -----------------------

    private fun currentModel(starting: Boolean = false) = NotificationModel(
        enabled = _receiverEnabled.value,
        state = _state.value,
        mode = _mediaMode.value,
        sender = _connectedSender.value,
        trackTitle = _nowPlaying.value?.title,
        pin = _currentPin.value,
        error = _errorMessage.value,
        starting = starting,
    )

    private fun refreshAll() {
        updateWifiLock()
        updateLimiterCounting()
        updateMediaSession()
        refreshNotification()
    }

    private fun refreshNotification() {
        if (!fgActive) return
        val np = _nowPlaying.value
        val m = currentModel()
        val key = listOf(m, np?.cover, np?.artist)
        if (key == lastNotifKey) return
        lastNotifKey = key
        val n = notifier.buildForeground(m, settingsNow.displayName, np?.cover, mediaSession?.token, np?.artist)
        notifier.notifyForeground(n)
    }

    private fun updateLimiterCounting() {
        val mode = _mediaMode.value
        val count = !proUnlocked.value && connCount.get() > 0 &&
            (mode == MediaMode.MIRROR || mode == MediaMode.VIDEO)
        if (::limiter.isInitialized) limiter.setCounting(count)
    }

    private fun updateWifiLock() {
        if (connCount.get() > 0) acquireWifiLock() else releaseWifiLock()
    }

    @Suppress("DEPRECATION")
    private fun acquireWifiLock() {
        synchronized(wifiLockMutex) {
            if (wifiLock?.isHeld == true) return
            try {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                else WifiManager.WIFI_MODE_FULL_HIGH_PERF
                wifiLock = wm.createWifiLock(mode, "screendock:session").apply { setReferenceCounted(false); acquire() }
            } catch (t: Throwable) { Log.w(TAG, "wifi lock failed", t) }
        }
    }

    private fun releaseWifiLock() {
        synchronized(wifiLockMutex) {
            try { wifiLock?.takeIf { it.isHeld }?.release() } catch (t: Throwable) { Log.w(TAG, "wifi unlock", t) }
            wifiLock = null
        }
    }

    private fun updateMediaSession() {
        synchronized(sessionLock) {
            val audio = _mediaMode.value == MediaMode.AUDIO && connCount.get() > 0
            if (audio && mediaSession == null) {
                mediaSession = MediaSessionController(applicationContext) { cmd -> dacp.send(cmd) }
            }
            val ms = mediaSession ?: return
            val np = _nowPlaying.value
            if (audio && np != null) { ms.updateMetadata(np); ms.setActive(true) } else ms.setActive(false)
        }
    }

    private fun isUiForeground(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    /**
     * Auto-open on connect: bring MainActivity to the front, marked as summoned so it can step
     * aside again when the session ends (adapted from jqssun/android-airplay-server PR #64/#88,
     * GPL-3.0). Android 10+ blocks most background activity starts (a foreground service alone
     * is not an exemption; TVs and some OEMs allow it), so if the UI is still not on screen after
     * [SUMMON_CONFIRM_MS] a heads-up notification is posted for the user to tap. No
     * SYSTEM_ALERT_WINDOW / USE_FULL_SCREEN_INTENT (Play restricts the latter).
     */
    private fun maybeSummonUi() {
        if (sessionAlerted || !settingsNow.autoOpenOnConnect) return
        sessionAlerted = true
        if (MainActivity.isOnScreen) return // already on screen (or in PiP): nothing to do
        val who = admittedSender.ifBlank { getString(R.string.sender_unknown) }
        main.post {
            try {
                startActivity(MainActivity.summonIntent(this))
            } catch (t: Throwable) {
                Log.w(TAG, "summon start failed", t)
            }
            main.postDelayed({
                if (!MainActivity.isOnScreen && connCount.get() > 0 && !destroyed) {
                    Log.i(TAG, "summon not shown (background start blocked?); posting alert")
                    notifier.notifySessionStarted(who)
                }
            }, SUMMON_CONFIRM_MS)
        }
    }

    private fun setMode(mode: MediaMode) {
        synchronized(stateLock) {
            if (_mediaMode.value == mode) return
            _mediaMode.value = mode
            if (mode == MediaMode.NONE || mode == MediaMode.MIRROR) _nowPlaying.value = null
        }
        applyAudioPacing()
        if (mode == MediaMode.MIRROR) { watchPicture(); watchDecoderSpeed() } else { _noPictureHint.value = false; slowWatch?.cancel() }
        updateTouchLink()
        if (mode != MediaMode.NONE) { activity.incrementAndGet(); _currentPin.value = null }
        if (mode == MediaMode.MIRROR || mode == MediaMode.VIDEO) maybeSummonUi()
        refreshAll()
    }

    /**
     * Mirroring with no picture: after [NoPicturePolicy.HINT_AFTER_MS] the render screen offers
     * "Lower quality"; when frames arrive but the decoder shows none (or no decoder starts), the
     * quality is lowered automatically once per session (support case: OPPO A5 2020 at 4K60).
     */
    private fun watchPicture() {
        pictureWatch?.cancel()
        val sessionStart = sessionStartElapsed.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
        pictureWatch = scope.launch {
            var fellBack = false
            while (isActive && _mediaMode.value == MediaMode.MIRROR && connCount.get() > 0) {
                when (NoPicturePolicy.evaluate(VideoStatus.current(), sessionStart, SystemClock.elapsedRealtime())) {
                    NoPicturePolicy.Verdict.OK -> { _noPictureHint.value = false; return@launch }
                    NoPicturePolicy.Verdict.WAIT -> {}
                    NoPicturePolicy.Verdict.HINT -> _noPictureHint.value = true
                    NoPicturePolicy.Verdict.FALLBACK -> {
                        _noPictureHint.value = true
                        if (!fellBack) { fellBack = true; lowerQuality(automatic = true) }
                    }
                }
                delay(PICTURE_WATCH_MS)
            }
            _noPictureHint.value = false
        }
    }

    /**
     * A decoder that cannot keep up with the stream (support case #7) gets ONE lower quality step
     * saved for the NEXT connection. The running session is left alone: restarting the receiver
     * mid-session would drop the sender, which is exactly what the user complained about.
     */
    private fun watchDecoderSpeed() {
        slowWatch?.cancel()
        slowWatch = scope.launch {
            while (isActive && _mediaMode.value == MediaMode.MIRROR && connCount.get() > 0) {
                if (VideoStatus.current().slowDecoder) {
                    // Custom quality is the user's choice: it is never lowered for slow playback.
                    if (settingsNow.qualityAuto) lowerQuality(automatic = true, restart = false)
                    else Log.i(TAG, "decoder cannot keep up, but quality is Custom: not changed")
                    return@launch
                }
                delay(PICTURE_WATCH_MS)
            }
        }
    }

    /** Run the touch link only while a Mac mirrors to us and Pro is unlocked. */
    private fun updateTouchLink() {
        val pro = proUnlocked.value || BuildConfig.TOUCH_DEV_UNLOCK
        // TVs and other devices without a touchscreen never run it (nothing to touch).
        val touchscreen = packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
        val want = touchscreen && _mediaMode.value == MediaMode.MIRROR && _senderIsMac.value && pro && connCount.get() > 0
        if (!want) { touchLink.stop(); return }
        val host = NativeBridge.senderAddress(activeHandle)
        if (host.isBlank()) return
        touchLink.start(host, settingsNow.displayName) {
            val v = VideoStatus.current()
            if (v.streamWidth > 0) v.streamWidth to v.streamHeight else v.advertisedWidth to v.advertisedHeight
        }
    }

    /** Persist one quality step down and restart the receiver so senders get the new caps. */
    private suspend fun lowerQuality(automatic: Boolean, restart: Boolean = true) {
        if (automatic && !autoLoweredThisSession.compareAndSet(false, true)) {
            Log.i(TAG, "quality already lowered automatically this session; not lowering again")
            return
        }
        val s = settingsNow
        val v = VideoStatus.current()
        if (s.qualityAuto) { lowerAutoQuality(v, automatic, restart); return }
        val step = QualityFallback.next(
            s.maxWidth, s.maxHeight, s.maxFps, s.h265Enabled,
            v.advertisedWidth, v.advertisedHeight, v.advertisedFps, v.h265Advertised,
        )
        if (step == null) {
            Log.w(TAG, "quality is already at the lowest step (${v.advertisedWidth}x${v.advertisedHeight}@${v.advertisedFps})")
            // The slow-decoder path (restart = false) stays silent; only the no-picture and user paths say so.
            if (restart) _qualityNotice.value = QUALITY_NOTICE_LOWEST
            return
        }
        Log.w(TAG, "lowering quality (${if (automatic) "automatic" else "user"}" +
            "${if (restart) "" else ", for the next connection only"}): ${step.reason} -> " +
            "${step.maxWidth}x${step.maxHeight}@${step.maxFps} h265=${step.h265}")
        runCatching {
            settingsRepo.updateResolution(step.maxWidth, step.maxHeight)
            settingsRepo.updateFps(step.maxFps, byUser = false)
            settingsRepo.updateH265(step.h265)
        }.onFailure { Log.e(TAG, "saving lower quality failed", it); return }
        if (!restart) return // takes effect on the next connection; no mid-session restart
        _qualityNotice.value = step.reason
        _noPictureHint.value = false
        restartReason = EndReason.lowerQuality(step.reason)
        ops.trySend(Op.Restart)
    }

    /** "Auto": save a lower limit for this device instead of changing the user's settings. */
    private fun lowerAutoQuality(v: VideoSnapshot, automatic: Boolean, restart: Boolean) {
        val (pw, ph) = panelSize()
        val lowered = autoQuality.lower(pw, ph, v.advertisedWidth, v.advertisedHeight, v.advertisedFps, v.h265Advertised)
        if (!lowered) {
            Log.w(TAG, "auto quality is already at the lowest step (${v.advertisedWidth}x${v.advertisedHeight}@${v.advertisedFps})")
            if (restart) _qualityNotice.value = QUALITY_NOTICE_LOWEST
            return
        }
        Log.w(TAG, "auto quality lowered (${if (automatic) "automatic" else "user"}" +
            "${if (restart) "" else ", for the next connection only"})")
        if (!restart) { reAdvertiseAfterSession = true; return }
        _qualityNotice.value = QUALITY_NOTICE_AUTO
        _noPictureHint.value = false
        restartReason = EndReason.lowerQuality("auto")
        ops.trySend(Op.Restart)
    }

    /** Settings "Test again": forget the result and the limit, then test as soon as nobody is connected. */
    private fun retestQuality() {
        autoQuality.retest()
        val (pw, ph) = panelSize()
        autoQuality.publish(pw, ph)
        maybeProbeQuality(0L)
    }

    /**
     * Audio follows the sender clock only when it must line up with video: mirroring with lip
     * sync on. Audio-only and responsive mirroring play packets as they arrive.
     */
    private fun applyAudioPacing() {
        audioRenderer?.paceToSenderClock = _mediaMode.value != MediaMode.AUDIO && !settingsNow.responsiveMirroring
        audioRenderer?.shortSink = _mediaMode.value != MediaMode.AUDIO
    }

    /** Clear everything session-scoped. Does not touch [state]. */
    private fun resetSessionState(countSuccess: Boolean) {
        val started = sessionStartElapsed
        sessionStartElapsed = 0L
        sessionAlerted = false
        coverGen.incrementAndGet()
        audioFocus.release()
        if (countSuccess && started > 0L && SystemClock.elapsedRealtime() - started >= MIN_SUCCESS_SESSION_MS) {
            scope.launch { runCatching { settingsRepo.incrementSuccessfulSessions() } }
        }
        synchronized(stateLock) {
            _mediaMode.value = MediaMode.NONE
            _nowPlaying.value = null
            _currentPin.value = null
            _connectedSender.value = null
            _pendingApproval.value = null
        }
        admittedSender = ""
        _senderIsMac.value = false
        updateTouchLink()
        dacp.reset()
        if (::notifier.isInitialized) notifier.cancelAlerts()
    }

    // ---- RaopCallbackHandler (called on native pthreads) -------------------

    /* Senders open multiple RTSP connections (a probe + the real session);
     * conn_init/conn_destroy fire per connection. State must track the LAST connection. */

    override fun onClientRequest(deviceId: String, model: String, name: String): Boolean = try {
        val label = name.ifBlank { model }.ifBlank { getString(R.string.sender_unknown) }
        if (SystemClock.elapsedRealtime() < refuseUntilMs) {
            // The user just chose "Stop streaming": senders reconnect on their own after the
            // receiver restart, so turn them away for a moment.
            Log.i(TAG, "refusing sender: streaming was just stopped")
            false
        } else if (!proUnlocked.value && !limiter.canAdmit()) {
            Log.i(TAG, "refusing sender: free-tier cooldown")
            false
        } else {
            val ok = gate.request(
                deviceId, label, settingsNow.askBeforeAllow, allowedDevices,
                onPending = ::onApprovalPending, onAllowed = ::rememberDevice,
            )
            if (ok) {
                admittedSender = label
                _senderIsMac.value = SenderKind.isMac(model)
            }
            ok
        }
    } catch (t: Throwable) {
        Log.e(TAG, "onClientRequest failed; admitting", t)
        true
    }

    private fun onApprovalPending(label: String?) {
        _pendingApproval.value = label
        if (label != null) { if (!isUiForeground()) notifier.notifyApproval(label) } else notifier.cancelApproval()
    }

    private fun rememberDevice(deviceId: String) {
        if (deviceId.isBlank()) return
        allowedDevices = allowedDevices + deviceId
        scope.launch { runCatching { settingsRepo.addAllowedDevice(deviceId) } }
    }

    override fun onConnectionInit() {
        val n = connCount.incrementAndGet()
        activity.incrementAndGet()
        DiscoveryStatus.update { it.copy(senderConnections = it.senderConnections + 1) }
        Log.i(TAG, "sender connected (conns=$n)")
        if (n == 1) {
            autoQuality.cancelProbe() // the decoder belongs to the sender now
            sessionStartElapsed = SystemClock.elapsedRealtime()
            VideoStatus.newSession()
            autoLoweredThisSession.set(false)
            startSessionRecorder()
            _noPictureHint.value = false
            synchronized(stateLock) {
                _state.value = ReceiverState.CONNECTED
                _connectedSender.value = admittedSender.ifBlank { getString(R.string.sender_unknown) }
            }
            // The UI is opened once mirroring/video starts (setMode) or a PIN must be shown.
            refreshAll()
        }
    }

    override fun onConnectionDestroy() {
        val n = connCount.updateAndGet { (it - 1).coerceAtLeast(0) }
        Log.i(TAG, "sender disconnected (conns=$n)")
        if (n == 0) endSession(countSuccess = true, EndReason.SENDER_DISCONNECTED)
    }

    private fun endSession(countSuccess: Boolean, reason: String) {
        finishSessionRecorder(reason)
        maybeProbeQuality(PROBE_AFTER_SESSION_MS)
        hls.stop()
        videoRenderer?.reset()
        audioRenderer?.reset()
        resetSessionState(countSuccess)
        synchronized(stateLock) { if (handle != 0L) _state.value = ReceiverState.WAITING }
        refreshAll()
        if (reAdvertiseAfterSession && connCount.get() == 0 && handle != 0L) {
            reAdvertiseAfterSession = false
            Log.i(TAG, "session over: restarting so senders get the lower quality saved during it")
            ops.trySend(Op.Restart)
        }
    }

    /**
     * conn_reset = the media connection died (network problem / unsupported source). UxPlay then
     * tears the HTTP connections down, so we consider the session over NOW (connCount=0) instead
     * of leaving the counter and state out of sync; a late conn_destroy is clamped at 0.
     */
    override fun onConnectionReset(reason: Int) {
        Log.w(TAG, "connection reset reason=$reason")
        connCount.set(0)
        endSession(countSuccess = false, EndReason.connReset(reason))
    }

    /** Writes the "last session" record at start and every [SESSION_RECORD_MS] while it runs. */
    private fun startSessionRecorder() {
        sessionStartWall = System.currentTimeMillis()
        sessionRecorder?.cancel()
        sessionRecorder = scope.launch {
            while (isActive) {
                writeLastSession(null)
                delay(SESSION_RECORD_MS)
            }
        }
    }

    /** Closes the record with [reason]; a no-op when no session is being recorded (first reason wins). */
    private fun finishSessionRecorder(reason: String) {
        synchronized(recordLock) {
            if (sessionStartWall == 0L) return
            sessionRecorder?.cancel()
            sessionRecorder = null
            writeLastSession(reason)
            Log.i(TAG, "session ended: $reason")
            sessionStartWall = 0L
        }
    }

    private fun writeLastSession(endReason: String?) {
        synchronized(recordLock) {
            val started = sessionStartWall.takeIf { it > 0L } ?: return
            val rec = LastSession.from(VideoStatus.current(), started, System.currentTimeMillis(), endReason)
            // Queued under recordLock, so records reach the disk in the order they were made (a late
            // periodic tick can never overwrite the final one). The disk write itself runs on the
            // store's own thread: endSession is called on the native connection thread.
            lastSessionStore.writeAsync(rec)
        }
    }

    override fun onVideoData(data: ByteArray, ntpTimeNs: Long, isH265: Boolean) {
        val m = _mediaMode.value
        if (m != MediaMode.MIRROR && m != MediaMode.VIDEO) setMode(MediaMode.MIRROR)
        videoRenderer?.feedFrame(data, ntpTimeNs, isH265)
    }

    override fun onVideoSize(w: Float, h: Float, par: Float, rotation: Float) {
        Log.d(TAG, "video size: ${w}x${h} par=$par rot=$rotation")
        val m = _mediaMode.value
        if (m != MediaMode.MIRROR && m != MediaMode.VIDEO) setMode(MediaMode.MIRROR)
    }

    override fun onAudioData(data: ByteArray, ct: Int, ntpTimeNs: Long, seqNum: Int) {
        // connCount guard: a packet in flight after endSession must not re-grab focus while idle.
        if (connCount.get() > 0) audioFocus.acquire(movie = _mediaMode.value == MediaMode.MIRROR)
        audioRenderer?.feedAudio(data, ct, ntpTimeNs, seqNum)
        if (_nowPlaying.value?.playing == false) updateNowPlaying { NowPlayingReducer.resumed(it, SystemClock.elapsedRealtime()) }
    }

    override fun onAudioFlush() {
        audioRenderer?.flush()
        // FLUSH = pause / seek / skip: stop the progress clock until audio or a progress report returns.
        updateNowPlaying { NowPlayingReducer.paused(it, SystemClock.elapsedRealtime()) }
    }

    override fun onDacpId(dacpId: String, activeRemote: String) {
        dacp.update(dacpId, activeRemote)
    }

    private fun updateNowPlaying(transform: (NowPlaying?) -> NowPlaying?) {
        synchronized(stateLock) { _nowPlaying.value = transform(_nowPlaying.value) }
        refreshMediaSessionPlayback()
    }

    private fun refreshMediaSessionPlayback() {
        val np = _nowPlaying.value ?: return
        mediaSession?.updatePlayback(np, _remoteControlsReady.value)
    }

    override fun onAudioFormat(ct: Int, samplesPerFrame: Int, usingScreen: Boolean) {
        Log.i(TAG, "audio format: ct=$ct spf=$samplesPerFrame usingScreen=$usingScreen")
        audioRenderer?.onFormat(ct, samplesPerFrame)
        val m = _mediaMode.value
        if (m == MediaMode.NONE) setMode(if (usingScreen) MediaMode.MIRROR else MediaMode.AUDIO)
    }

    override fun onVolumeChange(volume: Float) {
        Log.i(TAG, "sender volume: $volume dB" + if (settingsNow.syncSenderVolume) "" else " (ignored: sync off)")
        audioRenderer?.setVolume(volume)
        // AirPlay video (YouTube app, Safari) has no RTP stream: the volume goes to the player.
        hls.setVolume(com.cressu.screendock.renderer.AudioGain.effectiveGain(volume, settingsNow.syncSenderVolume))
    }

    override fun onDisplayPin(pin: String) {
        _currentPin.value = pin // never logged
        maybeSummonUi()
        refreshAll()
    }

    // ---- music metadata -------------------------------------------------------------------

    override fun onAudioMetadata(title: String?, artist: String?, album: String?) {
        val now = SystemClock.elapsedRealtime()
        // A cover that came just before the title is this track's own: let its decoding finish.
        if (!NowPlayingReducer.sameBurst(coverArrivedAtMs, now)) coverGen.incrementAndGet()
        synchronized(stateLock) {
            _nowPlaying.value = NowPlayingReducer.withMetadata(_nowPlaying.value, title, artist, album, now)
        }
        refreshAll()
    }

    override fun onCoverArt(data: ByteArray) {
        val gen = coverGen.incrementAndGet()
        val key = data.contentHashCode()
        if (NowPlayingReducer.isShown(_nowPlaying.value, key)) return
        val arrivedAt = SystemClock.elapsedRealtime()
        coverArrivedAtMs = arrivedAt
        scope.launch {
            val bmp = CoverArtDecoder.decode(data) ?: return@launch
            synchronized(stateLock) {
                if (coverGen.get() != gen) return@launch // a newer cover or track arrived while decoding
                _nowPlaying.value = NowPlayingReducer.withCover(_nowPlaying.value, bmp, arrivedAt, key)
            }
            refreshAll()
        }
    }

    override fun onAudioProgress(positionSec: Float, durationSec: Float) {
        updateNowPlaying { NowPlayingReducer.withProgress(it, positionSec, durationSec, SystemClock.elapsedRealtime()) }
    }

    // ---- AirPlay video (HLS) ------------------------------------------------------------------

    override fun onHlsPlay(location: String, startPositionSec: Float) {
        Log.i(TAG, "HLS play")
        if (!proUnlocked.value && !limiter.canAdmit()) {
            Log.i(TAG, "refusing HLS play: free-tier cooldown")
            NativeBridge.updateHlsPlaybackInfo(activeHandle, -1.0, 0.0, 0f, false)
            return
        }
        hls.play(location, startPositionSec)
        setMode(MediaMode.VIDEO)
    }

    override fun onHlsStop() {
        hls.stop()
        if (_mediaMode.value == MediaMode.VIDEO) setMode(MediaMode.NONE)
    }

    override fun onHlsScrub(positionSec: Float) = hls.scrub(positionSec)
    override fun onHlsRate(rate: Float) = hls.setRate(rate)

    private fun onHlsFinished() {
        if (_mediaMode.value == MediaMode.VIDEO) setMode(MediaMode.NONE)
    }

    companion object {
        const val ACTION_START = "com.cressu.screendock.START"
        const val ACTION_STOP = "com.cressu.screendock.STOP"
        const val ACTION_RESTART = "com.cressu.screendock.RESTART"
        const val ACTION_LOWER_QUALITY = "com.cressu.screendock.LOWER_QUALITY"
        const val ACTION_RETEST_QUALITY = "com.cressu.screendock.RETEST_QUALITY"
        const val ACTION_STOP_STREAMING = "com.cressu.screendock.STOP_STREAMING"
        /** User-initiated Start (re-enables the receiver after a Stop). */
        const val ACTION_USER_START = "com.cressu.screendock.USER_START"
        const val ACTION_APPROVE = "com.cressu.screendock.APPROVE"
        const val ACTION_DENY = "com.cressu.screendock.DENY"
        const val EXTRA_FROM_BOOT = "from_boot"

        /** Free-tier mirroring/video minutes per usage window (Pro = unlimited). */
        const val FREE_SESSION_MINUTES = SessionLimiter.DEFAULT_BUDGET_MS / 60_000L

        private const val MIN_SUCCESS_SESSION_MS = 120_000L
        /** How long a summon may take to show the UI before the tap-to-open alert is posted. */
        private const val SUMMON_CONFIRM_MS = 1_500L

        private val _state = MutableStateFlow(ReceiverState.IDLE)
        val state: StateFlow<ReceiverState> = _state

        private val _mediaMode = MutableStateFlow(MediaMode.NONE)
        val mediaMode: StateFlow<MediaMode> = _mediaMode

        private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
        val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying

        private val _cooldownUntilMs = MutableStateFlow(0L)
        /** Free tier: new connections are refused until this wall-clock time (0 = not cooling down). */
        val cooldownUntilMs: StateFlow<Long> = _cooldownUntilMs

        private val _touchLinkState = MutableStateFlow<TouchLinkState>(TouchLinkState.Off)
        /** Link to the ScreenDock Touch helper on the mirroring Mac. */
        val touchLinkState: StateFlow<TouchLinkState> = _touchLinkState
        @Volatile private var activeTouchLink: MacTouchLink? = null

        /** Mirroring screen gestures -> the Mac (dropped unless the link is ready). */
        fun sendMacTouch(event: TouchEvent) { activeTouchLink?.send(event) }

        private val _senderIsMac = MutableStateFlow(false)
        /** The connected sender is a Mac (touch control via the Mac helper is possible). */
        val senderIsMac: StateFlow<Boolean> = _senderIsMac

        /** "Stop streaming?" -> Yes: end the session and keep the sender away for a moment. */
        fun stopStreaming(context: Context) = launch(context.applicationContext, ACTION_STOP_STREAMING)

        private const val STOP_REFUSE_MS = 10_000L

        private val _noPictureHint = MutableStateFlow(false)
        /** Mirroring has shown no picture for a while: the render screen offers "Lower quality". */
        val noPictureHint: StateFlow<Boolean> = _noPictureHint

        private val _qualityNotice = MutableStateFlow<String?>(null)
        /** Why quality was just lowered (QualityStep.reason or [QUALITY_NOTICE_LOWEST]); idle card. */
        val qualityNotice: StateFlow<String?> = _qualityNotice
        fun clearQualityNotice() { _qualityNotice.value = null }

        /** "Lower quality" from the no-picture hint. */
        fun lowerQuality(context: Context) = launch(context.applicationContext, ACTION_LOWER_QUALITY)
        fun retestQuality(context: Context) = launch(context.applicationContext, ACTION_RETEST_QUALITY)

        const val QUALITY_NOTICE_LOWEST = "lowest"
        const val QUALITY_NOTICE_AUTO = "auto"
        private const val PROBE_AFTER_START_MS = 15_000L
        private const val PROBE_AFTER_SESSION_MS = 5_000L
        private const val PICTURE_WATCH_MS = 1_000L
        private const val SESSION_RECORD_MS = 5_000L

        private val _remoteControlsReady = MutableStateFlow(false)
        /** True when play/pause/next can be sent back to the sender (DACP endpoint resolved). */
        val remoteControlsReady: StateFlow<Boolean> = _remoteControlsReady

        @Volatile private var activeDacp: DacpController? = null

        /** Now Playing buttons: send a transport command to the current sender. */
        fun sendRemote(command: RemoteCommand) { activeDacp?.send(command) }

        /** Now Playing progress bar: move the sender's playhead. */
        fun seekRemote(positionSec: Float) { activeDacp?.seekTo((positionSec * 1000).toLong()) }

        private val _connectedSender = MutableStateFlow<String?>(null)
        val connectedSender: StateFlow<String?> = _connectedSender

        private val _pendingApproval = MutableStateFlow<String?>(null)
        /** Sender awaiting an "ask before allowing" answer; reply with [answerApproval]. */
        val pendingApproval: StateFlow<String?> = _pendingApproval

        private val _hlsPlayer = MutableStateFlow<Player?>(null)
        /** Non-null while [MediaMode.VIDEO]; render with media3 PlayerView. The service owns its lifecycle. */
        val hlsPlayer: StateFlow<Player?> = _hlsPlayer

        private val _receiverEnabled = MutableStateFlow(true)
        /** User intent: false after Stop until Start. Refreshed from storage by [start]. */
        val receiverEnabled: StateFlow<Boolean> = _receiverEnabled

        private val _currentPin = MutableStateFlow<String?>(null)
        /** PIN to display while a sender is pairing. */
        val currentPin: StateFlow<String?> = _currentPin

        private val _errorMessage = MutableStateFlow<String?>(null)
        /** User-presentable start/mDNS/network error, null when healthy. */
        val errorMessage: StateFlow<String?> = _errorMessage

        /** ScreenDock Pro entitlement — set from Billing/DataStore, read by the session limiter. */
        val proUnlocked = MutableStateFlow(false)

        private val _sessionLimitHit = MutableStateFlow(false)
        /** True right after a session is ended by the free-tier limit. */
        val sessionLimitHit: StateFlow<Boolean> = _sessionLimitHit
        fun clearSessionLimitHit() { _sessionLimitHit.value = false }

        private val _freeEndsAtMs = MutableStateFlow(0L)
        /** Wall-clock ms the current free session ends at, set in its last minute (0 = no warning). */
        val freeEndsAtMs: StateFlow<Long> = _freeEndsAtMs

        /** Exposed for the Activity to forward the display Surface to the decoder pipeline. */
        @Volatile var videoRenderer: VideoRenderer? = null

        @Volatile private var activeHandle: Long = 0L
        @Volatile private var serviceAlive = false
        @Volatile private var activeGate: ApprovalGate? = null
        @Volatile private var previousShutdown: Job? = null

        /** Inject a touch event into the connected sender (no-op when idle). */
        fun sendTouch(phase: Int, xNorm: Double, yNorm: Double) {
            val h = activeHandle
            if (h != 0L) NativeBridge.sendTouchEvent(h, phase, xNorm, yNorm)
        }

        /** Answer the pending "ask before allowing" prompt. */
        fun answerApproval(allow: Boolean) { activeGate?.answer(allow) }

        /** Start (from the Activity). Respects an explicit user Stop. Never throws. */
        fun start(context: Context) {
            val app = context.applicationContext
            val enabled = ReceiverPrefs.isEnabled(app)
            _receiverEnabled.value = enabled
            if (!enabled) return
            launch(app, ACTION_START)
        }

        /** User tapped Start: re-enables the receiver. */
        fun requestStart(context: Context) {
            val app = context.applicationContext
            ReceiverPrefs.setEnabled(app, true)
            _receiverEnabled.value = true
            launch(app, ACTION_USER_START)
        }

        /** User tapped Stop: stops the service and advertising; stays stopped across launches/boots. */
        fun requestStop(context: Context) {
            val app = context.applicationContext
            ReceiverPrefs.setEnabled(app, false)
            _receiverEnabled.value = false
            if (serviceAlive) {
                runCatching { app.startService(Intent(app, AirPlayService::class.java).setAction(ACTION_STOP)) }
                    .onFailure { Log.w(TAG, "stop delivery failed", it) }
            }
        }

        @Deprecated("Use requestStop", ReplaceWith("requestStop(context)"))
        fun stop(context: Context) = requestStop(context)

        /** Restart with fresh settings (Settings → Apply). No-op while the user has stopped the receiver. */
        fun restart(context: Context) {
            val app = context.applicationContext
            if (!ReceiverPrefs.isEnabled(app)) return
            launch(app, ACTION_RESTART)
        }

        /** Boot autostart (see [BootReceiver] for the Android 15 policy). */
        internal fun startFromBoot(context: Context) {
            val app = context.applicationContext
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                // Android 15+ bars mediaPlayback FGS starts from BOOT_COMPLETED: ask the user to tap.
                ReceiverNotification(app).apply { createChannels() }.notifyBootPrompt()
                return
            }
            val i = Intent(app, AirPlayService::class.java).setAction(ACTION_START).putExtra(EXTRA_FROM_BOOT, true)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) app.startForegroundService(i) else app.startService(i)
            } catch (t: Throwable) {
                Log.w(TAG, "boot start rejected; posting prompt", t)
                ReceiverNotification(app).apply { createChannels() }.notifyBootPrompt()
            }
        }

        private fun launch(app: Context, action: String) {
            val i = Intent(app, AirPlayService::class.java).setAction(action)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) app.startForegroundService(i) else app.startService(i)
            } catch (t: Throwable) { // e.g. ForegroundServiceStartNotAllowedException from the background
                Log.e(TAG, "cannot start service ($action)", t)
                _errorMessage.value = app.getString(R.string.error_start_failed, t.javaClass.simpleName)
            }
        }
    }
}
