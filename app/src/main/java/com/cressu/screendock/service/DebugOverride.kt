package com.cressu.screendock.service

import android.content.Context
import android.util.Log
import com.cressu.screendock.renderer.DecoderCaps

/**
 * QA-only override of the advertised mode (e.g. force 1048x468@60 + H.265 to reproduce #7 on any
 * device). It is set by the debug-build receiver and read by [AirPlayService] only when
 * `BuildConfig.DEBUG` is true, so a release build never consults it.
 */
object DebugOverride {
    private const val PREFS = "debug_override"
    private const val TAG = "AirPlayService"

    data class Forced(val width: Int, val height: Int, val fps: Int, val h265: Boolean)

    fun set(context: Context, forced: Forced) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("w", forced.width).putInt("h", forced.height)
            .putInt("fps", forced.fps).putBoolean("h265", forced.h265).commit()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    fun get(context: Context): Forced? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.contains("w")) return null
        return Forced(p.getInt("w", 0), p.getInt("h", 0), p.getInt("fps", 60), p.getBoolean("h265", true))
    }

    /** Returns [chosen], or the forced mode when one is set (logged at INFO so reports show it). */
    fun apply(context: Context, chosen: DecoderCaps.Advertised): DecoderCaps.Advertised {
        val f = get(context) ?: return chosen
        if (f.width <= 0 || f.height <= 0) return chosen
        Log.i(TAG, "DEBUG OVERRIDE: advertising ${f.width}x${f.height}@${f.fps} h265=${f.h265} " +
            "instead of ${chosen.width}x${chosen.height}@${chosen.fps} h265=${chosen.h265}")
        return DecoderCaps.Advertised(f.width, f.height, f.fps, f.h265)
    }
}
