package com.cressu.screendock.settings

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.cressu.screendock.renderer.NativeAudioConfig
import com.cressu.screendock.service.LimiterState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** DataStore-backed persisted settings (FR-7). Survives app restarts. */
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "airplay_settings")

/**
 * Device-local state that must NOT be restored by Android backup (see res/xml backup rules):
 * the cached Pro entitlement, the free-tier limiter state and the approved-sender list.
 */
private val Context.localStore: DataStore<Preferences> by preferencesDataStore(name = "airplay_local_state")

/** How the receiver asks senders for a PIN. */
enum class PinMode { OFF, RANDOM, FIXED }

data class AirPlaySettings(
    /**
     * Receiver name advertised over mDNS. The data-class default is the generic
     * fallback; [SettingsRepository] substitutes "ScreenDock (<model>)" for
     * fresh installs where the user never set a name.
     */
    val displayName: String = DisplayNames.FALLBACK,
    /** 0×0 = "Native": advertise the device's real panel resolution. */
    val maxWidth: Int = 0,
    val maxHeight: Int = 0,
    val maxFps: Int = 60,
    /** True once the user changed the frame rate themselves; see [FpsPolicy]. */
    val fpsExplicit: Boolean = false,
    /** "Auto" quality (default): the app picks what this device decodes smoothly; see [QualityMode]. */
    val qualityAuto: Boolean = true,
    val h265Enabled: Boolean = true,
    /** ScreenDock Pro entitlement (cached; source of truth is Play Billing). */
    val proUnlocked: Boolean = false,
    // ---- phase 2 ----
    val pinMode: PinMode = PinMode.OFF,
    /** 4 digits, used when [pinMode] == FIXED. */
    val fixedPin: String = "",
    val askBeforeAllow: Boolean = false,
    val autoStartOnBoot: Boolean = false,
    /** ScaleMode name: FIT / FILL / STRETCH. */
    val scaleMode: String = "FIT",
    val hlsEnabled: Boolean = true,
    val keepScreenOnAudio: Boolean = false,
    /** Experimental Oboe/AAudio low-latency audio output (falls back to AudioTrack on failure). */
    val lowLatencyAudio: Boolean = false,
    /** Jitter cushion for the low-latency engine in ms; 0 = adaptive (auto). */
    val audioCushionMs: Int = 0,
    /** Sender volume slider controls our gain (true) or is ignored -> full gain (false). */
    val syncSenderVolume: Boolean = true,
    /** Mirroring: show frames as soon as they are decoded instead of waiting for lip sync. */
    val responsiveMirroring: Boolean = false,
    val autoOpenOnConnect: Boolean = true,
    /** Step aside (moveTaskToBack) when the last sender leaves, if a connection opened the UI. */
    val returnToPreviousApp: Boolean = true,
    val onboardingDone: Boolean = false,
    /** Sessions of at least 2 min that ended normally (drives the review prompt). */
    val successfulSessions: Int = 0,
    val reviewAskCount: Int = 0,
    val reviewLastAskedMs: Long = 0L,
    val reviewSessionsAtLastAsk: Int = 0,
)

/** Pure helpers for the default receiver name. */
object DisplayNames {
    const val FALLBACK = "ScreenDock"
    private const val MAX_MODEL_LEN = 28

    /** "ScreenDock (Pixel 8)"; falls back to plain "ScreenDock" for blank models. */
    fun defaultFor(model: String?): String {
        val clean = model.orEmpty()
            .filter { !it.isISOControl() && it != '@' && it != '(' && it != ')' }
            .trim()
            .take(MAX_MODEL_LEN)
            .trim()
        return if (clean.isEmpty()) FALLBACK else "$FALLBACK ($clean)"
    }
}

class SettingsRepository(private val context: Context) {

    /** The user-facing name ("OnePlus Pad") when the OS exposes one; raw model id otherwise. */
    private fun userDeviceName(): String? =
        runCatching {
            android.provider.Settings.Global.getString(context.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL

    private object Keys {
        val DISPLAY_NAME = stringPreferencesKey("display_name")
        val MAX_WIDTH    = intPreferencesKey("max_width")
        val MAX_HEIGHT   = intPreferencesKey("max_height")
        val MAX_FPS      = intPreferencesKey("max_fps")
        val FPS_EXPLICIT = booleanPreferencesKey("fps_explicit")
        val QUALITY_AUTO = booleanPreferencesKey("quality_auto")
        val H265_ENABLED = intPreferencesKey("h265_enabled") // legacy int-encoded boolean
        val PRO_UNLOCKED = intPreferencesKey("pro_unlocked")

        val PIN_MODE = stringPreferencesKey("pin_mode")
        val FIXED_PIN = stringPreferencesKey("fixed_pin")
        val ASK_BEFORE_ALLOW = booleanPreferencesKey("ask_before_allow")
        val AUTO_START_BOOT = booleanPreferencesKey("auto_start_on_boot")
        val SCALE_MODE = stringPreferencesKey("scale_mode")
        val HLS_ENABLED = booleanPreferencesKey("hls_enabled")
        val KEEP_SCREEN_ON_AUDIO = booleanPreferencesKey("keep_screen_on_audio")
        val LOW_LATENCY_AUDIO = booleanPreferencesKey("low_latency_audio")
        val AUDIO_CUSHION_MS = intPreferencesKey("audio_cushion_ms")
        val SYNC_SENDER_VOLUME = booleanPreferencesKey("sync_sender_volume")
        val RESPONSIVE_MIRRORING = booleanPreferencesKey("responsive_mirroring")
        val AUTO_OPEN = booleanPreferencesKey("auto_open_on_connect")
        val RETURN_TO_PREVIOUS = booleanPreferencesKey("return_to_previous_app")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val SUCCESSFUL_SESSIONS = intPreferencesKey("successful_sessions")
        /** Legacy once-ever flag (≤ 0.3.7 vc12); read only to migrate into REVIEW_ASK_COUNT. */
        val REVIEW_PROMPTED = booleanPreferencesKey("review_prompted")
        val REVIEW_ASK_COUNT = intPreferencesKey("review_ask_count")
        val REVIEW_LAST_ASKED = longPreferencesKey("review_last_asked_ms")
        val REVIEW_SESSIONS_AT_ASK = intPreferencesKey("review_sessions_at_ask")
        val ALLOWED_DEVICES = stringSetPreferencesKey("allowed_devices")

        val LIM_USED = longPreferencesKey("limiter_used_ms")
        val LIM_LAST_END_WALL = longPreferencesKey("limiter_last_usage_end_wall")
        val LIM_CD_START_WALL = longPreferencesKey("limiter_cooldown_start_wall")
        val LIM_CD_START_ELAPSED = longPreferencesKey("limiter_cooldown_start_elapsed")
        val LIM_CD_DURATION = longPreferencesKey("limiter_cooldown_duration")
    }

    val settings: Flow<AirPlaySettings> = combine(context.dataStore.data, context.localStore.data) { p, local ->
        AirPlaySettings(
            displayName = p[Keys.DISPLAY_NAME]?.takeIf { it.isNotBlank() }
                ?: DisplayNames.defaultFor(userDeviceName()),
            maxWidth    = p[Keys.MAX_WIDTH]    ?: 0,
            maxHeight   = p[Keys.MAX_HEIGHT]   ?: 0,
            // Apple senders cap mirroring at 60 fps; clamp legacy 120 selections.
            maxFps      = (p[Keys.MAX_FPS] ?: 60).coerceAtMost(60),
            fpsExplicit = p[Keys.FPS_EXPLICIT] ?: false,
            qualityAuto = QualityMode.isAuto(p[Keys.QUALITY_AUTO], p[Keys.MAX_WIDTH] ?: 0, p[Keys.FPS_EXPLICIT] ?: false, p[Keys.MAX_FPS]),
            h265Enabled = (p[Keys.H265_ENABLED] ?: 1) == 1,
            // Falls back to the pre-split key so upgrading Pro users stay Pro while offline.
            proUnlocked = ((local[Keys.PRO_UNLOCKED] ?: p[Keys.PRO_UNLOCKED]) ?: 0) == 1,
            pinMode = p[Keys.PIN_MODE]?.let { n -> PinMode.values().firstOrNull { it.name == n } } ?: PinMode.OFF,
            fixedPin = p[Keys.FIXED_PIN] ?: "",
            askBeforeAllow = p[Keys.ASK_BEFORE_ALLOW] ?: false,
            autoStartOnBoot = p[Keys.AUTO_START_BOOT] ?: false,
            scaleMode = p[Keys.SCALE_MODE] ?: "FIT",
            hlsEnabled = p[Keys.HLS_ENABLED] ?: true,
            keepScreenOnAudio = p[Keys.KEEP_SCREEN_ON_AUDIO] ?: false,
            lowLatencyAudio = p[Keys.LOW_LATENCY_AUDIO] ?: false,
            audioCushionMs = NativeAudioConfig.sanitizeCushion(p[Keys.AUDIO_CUSHION_MS] ?: 0),
            syncSenderVolume = p[Keys.SYNC_SENDER_VOLUME] ?: true,
            responsiveMirroring = p[Keys.RESPONSIVE_MIRRORING] ?: false,
            autoOpenOnConnect = p[Keys.AUTO_OPEN] ?: true,
            returnToPreviousApp = p[Keys.RETURN_TO_PREVIOUS] ?: true,
            onboardingDone = p[Keys.ONBOARDING_DONE] ?: false,
            successfulSessions = p[Keys.SUCCESSFUL_SESSIONS] ?: 0,
            // An old "prompted" flag counts as one ask with no timestamp, so it is retried right away
            // (Play's quota probably showed nothing that first time).
            reviewAskCount = p[Keys.REVIEW_ASK_COUNT] ?: if (p[Keys.REVIEW_PROMPTED] == true) 1 else 0,
            reviewLastAskedMs = p[Keys.REVIEW_LAST_ASKED] ?: 0L,
            reviewSessionsAtLastAsk = p[Keys.REVIEW_SESSIONS_AT_ASK] ?: 0,
        )
    }

    suspend fun current(): AirPlaySettings = settings.first()

    suspend fun updateDisplayName(name: String) {
        context.dataStore.edit { it[Keys.DISPLAY_NAME] = name }
    }

    suspend fun updateResolution(w: Int, h: Int) {
        context.dataStore.edit {
            it[Keys.MAX_WIDTH] = w
            it[Keys.MAX_HEIGHT] = h
        }
    }

    /** [byUser] = false for changes the app makes itself (automatic quality fallback). */
    suspend fun updateFps(fps: Int, byUser: Boolean = true) {
        context.dataStore.edit {
            val explicit = FpsPolicy.explicitAfterWrite(it[Keys.FPS_EXPLICIT] ?: false, it[Keys.MAX_FPS], fps, byUser)
            it[Keys.MAX_FPS] = fps
            if (explicit) it[Keys.FPS_EXPLICIT] = true
        }
    }

    suspend fun updateProUnlocked(owned: Boolean) {
        context.localStore.edit { it[Keys.PRO_UNLOCKED] = if (owned) 1 else 0 }
        context.dataStore.edit { it.remove(Keys.PRO_UNLOCKED) } // drop the legacy (backed-up) copy
    }

    suspend fun updateQualityAuto(auto: Boolean) {
        context.dataStore.edit { it[Keys.QUALITY_AUTO] = auto }
    }

    suspend fun updateH265(enabled: Boolean) {
        context.dataStore.edit { it[Keys.H265_ENABLED] = if (enabled) 1 else 0 }
    }

    // ---- phase 2 ----

    suspend fun updatePinMode(mode: PinMode) {
        context.dataStore.edit { it[Keys.PIN_MODE] = mode.name }
    }

    /** Stores digits only, at most 4 (invalid input is sanitized, never throws). */
    suspend fun updateFixedPin(pin: String) {
        val clean = pin.filter { it in '0'..'9' }.take(4)
        context.dataStore.edit { it[Keys.FIXED_PIN] = clean }
    }

    suspend fun updateAskBeforeAllow(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ASK_BEFORE_ALLOW] = enabled }
    }

    suspend fun updateAutoStartOnBoot(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_START_BOOT] = enabled }
    }

    suspend fun updateScaleMode(mode: String) {
        context.dataStore.edit { it[Keys.SCALE_MODE] = mode }
    }

    suspend fun updateHlsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.HLS_ENABLED] = enabled }
    }

    suspend fun updateKeepScreenOnAudio(enabled: Boolean) {
        context.dataStore.edit { it[Keys.KEEP_SCREEN_ON_AUDIO] = enabled }
    }

    suspend fun updateLowLatencyAudio(enabled: Boolean) {
        context.dataStore.edit { it[Keys.LOW_LATENCY_AUDIO] = enabled }
    }

    suspend fun updateAudioCushionMs(ms: Int) {
        context.dataStore.edit { it[Keys.AUDIO_CUSHION_MS] = NativeAudioConfig.sanitizeCushion(ms) }
    }

    suspend fun updateSyncSenderVolume(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SYNC_SENDER_VOLUME] = enabled }
    }

    suspend fun updateResponsiveMirroring(enabled: Boolean) {
        context.dataStore.edit { it[Keys.RESPONSIVE_MIRRORING] = enabled }
    }

    suspend fun updateAutoOpenOnConnect(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_OPEN] = enabled }
    }

    suspend fun updateReturnToPreviousApp(enabled: Boolean) {
        context.dataStore.edit { it[Keys.RETURN_TO_PREVIOUS] = enabled }
    }

    suspend fun updateOnboardingDone(done: Boolean) {
        context.dataStore.edit { it[Keys.ONBOARDING_DONE] = done }
    }

    /** Records one in-app review request (whether or not Play actually showed the dialog). */
    suspend fun recordReviewAsk(successfulSessions: Int, nowMs: Long) {
        context.dataStore.edit {
            val previous = it[Keys.REVIEW_ASK_COUNT] ?: if (it[Keys.REVIEW_PROMPTED] == true) 1 else 0
            it[Keys.REVIEW_ASK_COUNT] = previous + 1
            it[Keys.REVIEW_LAST_ASKED] = nowMs
            it[Keys.REVIEW_SESSIONS_AT_ASK] = successfulSessions
        }
    }

    suspend fun incrementSuccessfulSessions() {
        context.dataStore.edit { it[Keys.SUCCESSFUL_SESSIONS] = (it[Keys.SUCCESSFUL_SESSIONS] ?: 0) + 1 }
    }

    // ---- remembered senders ("ask before allowing") ----

    suspend fun allowedDevices(): Set<String> =
        context.localStore.data.first()[Keys.ALLOWED_DEVICES] ?: emptySet()

    suspend fun addAllowedDevice(deviceId: String) {
        if (deviceId.isBlank()) return
        context.localStore.edit { it[Keys.ALLOWED_DEVICES] = (it[Keys.ALLOWED_DEVICES] ?: emptySet()) + deviceId }
    }

    suspend fun clearAllowedDevices() {
        context.localStore.edit { it.remove(Keys.ALLOWED_DEVICES) }
    }

    // ---- free-tier limiter persistence (see SessionLimiter) ----

    suspend fun loadLimiterState(): LimiterState {
        val p = context.localStore.data.first()
        return LimiterState(
            usedMs = p[Keys.LIM_USED] ?: 0L,
            lastUsageEndWallMs = p[Keys.LIM_LAST_END_WALL] ?: 0L,
            cooldownStartWallMs = p[Keys.LIM_CD_START_WALL] ?: 0L,
            cooldownStartElapsedMs = p[Keys.LIM_CD_START_ELAPSED] ?: 0L,
            cooldownDurationMs = p[Keys.LIM_CD_DURATION] ?: 0L,
        )
    }

    suspend fun saveLimiterState(s: LimiterState) {
        context.localStore.edit {
            it[Keys.LIM_USED] = s.usedMs
            it[Keys.LIM_LAST_END_WALL] = s.lastUsageEndWallMs
            it[Keys.LIM_CD_START_WALL] = s.cooldownStartWallMs
            it[Keys.LIM_CD_START_ELAPSED] = s.cooldownStartElapsedMs
            it[Keys.LIM_CD_DURATION] = s.cooldownDurationMs
        }
    }
}
