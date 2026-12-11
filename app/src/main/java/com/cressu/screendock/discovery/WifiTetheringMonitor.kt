package com.cressu.screendock.discovery

import android.content.Context
import android.net.TetheringInterface
import android.net.TetheringManager
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi

/** Tracks the downstream interfaces of Wi-Fi hotspots started in Android Settings. */
@RequiresApi(Build.VERSION_CODES.BAKLAVA)
internal class WifiTetheringMonitor(context: Context) {
    private val manager = context.getSystemService(TetheringManager::class.java)
    private val executor = context.mainExecutor
    private var registered = false

    @Volatile
    var interfaces: Set<String> = emptySet()
        private set

    private val callback = object : TetheringManager.TetheringEventCallback {
        override fun onTetheredInterfacesChanged(interfaces: Set<TetheringInterface>) {
            this@WifiTetheringMonitor.interfaces = interfaces.asSequence()
                .filter { it.type == TetheringManager.TETHERING_WIFI }
                .map { it.`interface` }
                .toSet()
        }
    }

    fun start() {
        if (manager == null) {
            Log.w(TAG, "Tethering service unavailable")
            return
        }
        try {
            manager.registerTetheringEventCallback(executor, callback)
            registered = true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Cannot monitor Wi-Fi tethering", e)
        }
    }

    fun stop() {
        if (!registered) return
        registered = false
        try {
            manager?.unregisterTetheringEventCallback(callback)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Cannot stop monitoring Wi-Fi tethering", e)
        }
    }

    private companion object {
        const val TAG = "WifiTetheringMonitor"
    }
}
