package com.cressu.screendock.service

import android.content.Context

/**
 * What the "Auto" quality test found on this device, and any limit set after playback stuttered.
 *
 * [bestTier] is the best [com.cressu.screendock.renderer.AutoQuality.LADDER] index that passed,
 * null when nothing passed. [measured] = the deciding result came from the decode test (false =
 * from the decoder's published numbers). [key] ties the result to this app build and this exact
 * system build, so a firmware update or a new app version tests again.
 */
data class AutoQualityProfile(
    val key: String,
    val bestTier: Int?,
    val measured: Boolean,
    val h265Ok: Boolean,
    val testedAtMs: Long,
    val detail: String,
)

/** A lower limit set after playback stuttered or showed nothing ("Auto" only). Cleared by "Test again". */
data class AutoQualityLimit(val ceilingTier: Int?, val h265Blocked: Boolean) {
    val active: Boolean get() = ceilingTier != null || h265Blocked
    companion object { val NONE = AutoQualityLimit(null, false) }
}

/** SharedPreferences holder for the profile (per app + system build) and the limit (per system build). */
class AutoQualityStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun profile(key: String): AutoQualityProfile? {
        if (prefs.getString(K_KEY, null) != key || !prefs.contains(K_TESTED)) return null
        return AutoQualityProfile(
            key = key,
            bestTier = prefs.getInt(K_BEST, -1).takeIf { it >= 0 },
            measured = prefs.getBoolean(K_MEASURED, false),
            h265Ok = prefs.getBoolean(K_H265, false),
            testedAtMs = prefs.getLong(K_TESTED, 0L),
            detail = prefs.getString(K_DETAIL, "") ?: "",
        )
    }

    fun saveProfile(p: AutoQualityProfile) {
        prefs.edit()
            .putString(K_KEY, p.key)
            .putInt(K_BEST, p.bestTier ?: -1)
            .putBoolean(K_MEASURED, p.measured)
            .putBoolean(K_H265, p.h265Ok)
            .putLong(K_TESTED, p.testedAtMs)
            .putString(K_DETAIL, p.detail)
            .apply()
    }

    fun limit(key: String): AutoQualityLimit {
        if (prefs.getString(K_LIMIT_KEY, null) != key) return AutoQualityLimit.NONE
        return AutoQualityLimit(
            ceilingTier = prefs.getInt(K_CEILING, -1).takeIf { it >= 0 },
            h265Blocked = prefs.getBoolean(K_H265_BLOCKED, false),
        )
    }

    fun saveLimit(key: String, limit: AutoQualityLimit) {
        prefs.edit()
            .putString(K_LIMIT_KEY, key)
            .putInt(K_CEILING, limit.ceilingTier ?: -1)
            .putBoolean(K_H265_BLOCKED, limit.h265Blocked)
            .apply()
    }

    /** "Test again": forget the result and the limit. */
    fun clear() { prefs.edit().clear().apply() }

    private companion object {
        const val FILE = "auto_quality"
        const val K_KEY = "key"
        const val K_BEST = "best_tier"
        const val K_MEASURED = "measured"
        const val K_H265 = "h265_ok"
        const val K_TESTED = "tested_at"
        const val K_DETAIL = "detail"
        const val K_LIMIT_KEY = "limit_key"
        const val K_CEILING = "ceiling_tier"
        const val K_H265_BLOCKED = "h265_blocked"
    }
}
