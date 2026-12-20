package com.cressu.screendock.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import com.cressu.screendock.service.AirPlayService
import com.cressu.screendock.service.DebugOverride

/**
 * Debug-build-only QA hooks (not in release builds; see src/debug/AndroidManifest.xml).
 *
 *  - Force a mode (restarts the receiver so it is advertised):
 *    `adb shell am broadcast -n com.cressu.screendock/.debug.QaReceiver -a com.cressu.screendock.debug.FORCE_MODE --ei w 1048 --ei h 468 --ei fps 60 --ez h265 true`
 *  - Back to the normal mode: `... -a com.cressu.screendock.debug.CLEAR_MODE`
 *  - Kill while a session runs (a plain `am kill` does nothing while the foreground service runs):
 *    `adb shell run-as com.cressu.screendock kill -9 $(adb shell pidof com.cressu.screendock)`
 *  - Crashes for the "Last exit" lines: `... -a com.cressu.screendock.debug.CRASH_JAVA` / `CRASH_NATIVE`
 *  - Log flood (about 30 IMGMapper-style lines/s for 20 s): `... -a com.cressu.screendock.debug.FLOOD_LOGS`
 */
class QaReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            FORCE_MODE -> {
                val forced = DebugOverride.Forced(
                    intent.getIntExtra("w", 1048), intent.getIntExtra("h", 468),
                    intent.getIntExtra("fps", 60), intent.getBooleanExtra("h265", true),
                )
                DebugOverride.set(app, forced)
                Log.i(TAG, "QA: forced mode $forced")
                restartReceiver(app)
            }
            CLEAR_MODE -> {
                DebugOverride.clear(app)
                Log.i(TAG, "QA: forced mode cleared")
                restartReceiver(app)
            }
            CRASH_JAVA -> Handler(Looper.getMainLooper()).post { throw IllegalStateException("QA forced Java crash") }
            CRASH_NATIVE -> {
                Log.w(TAG, "QA: forcing a native crash (SIGSEGV)")
                Process.sendSignal(Process.myPid(), 11)
            }
            FLOOD_LOGS -> Thread({ flood() }, "qa-log-flood").start()
        }
    }

    private fun restartReceiver(app: Context) {
        AirPlayService.restart(app)
    }

    private fun flood() {
        // Same shape as the real noise: HDR metadata lines from a system tag, many per second.
        // Only DEBUG lines from a non-app tag: no INFO app lines, which are key events and would
        // themselves fill the support tail and push out the connect lines QA wants to see.
        repeat(600) { i ->
            Log.d("IMGMapper", "SMPTE2086 Metadata: $i")
            Log.d("IMGMapper", "CTA861_3 Metadata: $i")
            Thread.sleep(33)
        }
    }

    private companion object {
        const val TAG = "AirplayQa"
        const val P = "com.cressu.screendock.debug."
        const val FORCE_MODE = P + "FORCE_MODE"
        const val CLEAR_MODE = P + "CLEAR_MODE"
        const val CRASH_JAVA = P + "CRASH_JAVA"
        const val CRASH_NATIVE = P + "CRASH_NATIVE"
        const val FLOOD_LOGS = P + "FLOOD_LOGS"
    }
}
