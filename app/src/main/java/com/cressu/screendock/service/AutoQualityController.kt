package com.cressu.screendock.service

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.cressu.screendock.BuildConfig
import com.cressu.screendock.renderer.AutoQuality
import com.cressu.screendock.renderer.DecoderCaps
import com.cressu.screendock.renderer.DecoderProbe
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "Auto" video quality for [AirPlayService]: runs the decoder test while no sender is connected,
 * keeps its result, turns it into the mode to advertise, and lowers it after bad playback.
 *
 * The test never runs during a session. A sender connecting mid-test calls [cancelProbe], which
 * returns at once; the test thread lets the decoder go within one loop turn (a few ms) and the
 * partial result is thrown away (it runs again after the session).
 */
class AutoQualityController(context: Context, private val scope: CoroutineScope) {

    private val store = AutoQualityStore(context)
    private val key = deviceKey()
    /** A limit outlives app updates (only a system update clears it): bad playback is about the hardware. */
    private val limitKey = Build.FINGERPRINT
    private val cancelled = AtomicBoolean(false)
    private var job: Job? = null

    /** The mode "Auto" advertises; null = no result and no limit yet (the mode chooser decides alone). */
    data class Resolved(val candidate: AutoQuality.Candidate, val h265Allowed: Boolean)

    fun resolve(panelW: Int, panelH: Int): Resolved? {
        val profile = store.profile(key)
        val limit = store.limit(limitKey)
        if (profile == null && !limit.active) return null
        val cands = AutoQuality.candidates(panelW, panelH)
        // No result but a limit: the limit alone decides (tier 0 = "no limit from a test").
        val best = if (profile != null) profile.bestTier else 0
        val c = AutoQuality.pick(cands, best, limit.ceilingTier) ?: return null
        return Resolved(c, (profile?.h265Ok ?: true) && !limit.h265Blocked)
    }

    fun hasResult(): Boolean = store.profile(key) != null

    /**
     * Starts the test after [delayMs] if there is no result yet and none is running. [isIdle] is
     * checked before it starts; [onDone] runs (on a background thread) when a new result was saved.
     */
    @Synchronized
    fun maybeProbe(panelW: Int, panelH: Int, delayMs: Long, isIdle: () -> Boolean, onDone: () -> Unit) {
        if (job?.isActive == true || hasResult()) return
        cancelled.set(false)
        job = scope.launch {
            delay(delayMs)
            if (!isIdle() || cancelled.get()) return@launch
            AutoQualityStatus.update { it.copy(testing = true) }
            try {
                val profile = runProbe(panelW, panelH)
                if (profile == null) {
                    Log.i(TAG, "auto quality test stopped (a sender connected); it runs again later")
                } else {
                    store.saveProfile(profile)
                    onDone()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "auto quality test failed", t)
            } finally {
                AutoQualityStatus.update { it.copy(testing = false) }
                publish(panelW, panelH)
            }
        }
    }

    /** A sender is connecting: stop the test now (never blocks). */
    fun cancelProbe() {
        cancelled.set(true)
        synchronized(this) { job?.takeIf { it.isActive }?.cancel() }
    }

    /** "Test again": forget the result and any limit. The caller starts a new test when idle. */
    fun retest() {
        cancelProbe()
        store.clear()
        Log.i(TAG, "auto quality: result cleared, testing again")
    }

    /**
     * One automatic step down after bad playback ("Auto" only). Returns false when there is
     * nothing lower. The step is saved as a limit; the test result itself is kept.
     */
    fun lower(panelW: Int, panelH: Int, advertisedW: Int, advertisedH: Int, advertisedFps: Int, h265Advertised: Boolean): Boolean {
        val cands = AutoQuality.candidates(panelW, panelH)
        val current = resolve(panelW, panelH)?.candidate?.tier
            ?: AutoQuality.tierOf(cands, advertisedW, advertisedH, advertisedFps)
        val limit = store.limit(limitKey)
        val step = AutoQuality.nextStep(cands, current, h265Advertised) ?: return false
        val next = when (step) {
            AutoQuality.Step.H265Off -> limit.copy(h265Blocked = true)
            is AutoQuality.Step.Lower -> limit.copy(ceilingTier = step.tier)
        }
        store.saveLimit(limitKey, next)
        Log.w(TAG, "auto quality lowered: $step (was tier $current)")
        publish(panelW, panelH)
        return true
    }

    /** Refreshes the test-related part of [AutoQualityStatus]. */
    fun publish(panelW: Int, panelH: Int) {
        val profile = store.profile(key)
        val best = profile?.bestTier?.let { t -> AutoQuality.candidates(panelW, panelH).firstOrNull { it.tier >= t } }
        AutoQualityStatus.update {
            it.copy(
                tested = profile != null,
                measured = profile?.measured == true,
                limited = store.limit(limitKey).active,
                bestWidth = best?.width ?: 0,
                bestHeight = best?.height ?: 0,
                bestFps = best?.fps ?: 0,
                panelWidth = panelW,
                panelHeight = panelH,
            )
        }
    }

    /** One line for support emails. */
    fun describe(): String = describe(store, key)

    // ---- the test ---------------------------------------------------------------------------

    /** Best candidate first, stop at the first pass. Null when cancelled. Blocks (IO thread). */
    private fun runProbe(panelW: Int, panelH: Int): AutoQualityProfile? {
        val probe = DecoderProbe { cancelled.get() }
        val cands = AutoQuality.candidates(panelW, panelH)
        val details = ArrayList<String>()
        val deadline = SystemClock.elapsedRealtime() + TOTAL_BUDGET_MS
        var best: AutoQuality.Candidate? = null
        var measured = false
        val started = SystemClock.elapsedRealtime()
        for (c in cands) {
            val allowMeasure = SystemClock.elapsedRealtime() < deadline
            val v = probe.check(c.width, c.height, c.fps, DecoderCaps.MIME_AVC, allowMeasure) ?: return null
            details += v.describe(c.width, c.height, c.fps, DecoderCaps.MIME_AVC)
            if (v.source == DecoderProbe.Source.MEASURED) measured = true
            if (v.pass) { best = c; measured = v.source == DecoderProbe.Source.MEASURED; break }
        }
        var h265Ok = false
        val b = best
        if (b != null && DecoderCaps.hevcHardware()) {
            val allowMeasure = SystemClock.elapsedRealtime() < deadline
            val v = probe.check(b.width, b.height, b.fps, DecoderCaps.MIME_HEVC, allowMeasure) ?: return null
            details += v.describe(b.width, b.height, b.fps, DecoderCaps.MIME_HEVC)
            h265Ok = v.pass
        }
        val took = SystemClock.elapsedRealtime() - started
        Log.i(TAG, "auto quality test (${took} ms): ${details.joinToString("; ")} -> " +
            (b?.let { "${it.width}x${it.height}@${it.fps}" } ?: "nothing passed") + " h265=$h265Ok")
        return AutoQualityProfile(key, b?.tier, measured, h265Ok, System.currentTimeMillis(), details.joinToString("; "))
    }

    companion object {
        private const val TAG = "AirplayQuality"
        /** After this, remaining modes are judged by published numbers only (no more encoding). */
        private const val TOTAL_BUDGET_MS = 30_000L

        /** Ties a result to this app build and this exact system build (firmware updates test again). */
        private fun deviceKey() = "${BuildConfig.VERSION_CODE}|${Build.FINGERPRINT}"

        /** Support-email line, readable without a running service. */
        fun describe(context: Context): String = describe(AutoQualityStore(context), deviceKey())

        private fun describe(store: AutoQualityStore, key: String): String {
            val p = store.profile(key) ?: return "Auto quality: not tested yet"
            val limit = store.limit(Build.FINGERPRINT)
            val how = if (p.measured) "measured" else "specs"
            val lim = if (limit.active) ", limited (tier ${limit.ceilingTier ?: "-"}, h265 blocked=${limit.h265Blocked})" else ""
            return "Auto quality: best tier ${p.bestTier ?: "none"} ($how), h265=${p.h265Ok}$lim; ${p.detail}"
        }
    }
}
