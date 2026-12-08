package com.cressu.screendock.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log

private const val APPSTORE_URI = "amzn://apps/android?p="
private const val APPSTORE_WEB = "https://www.amazon.com/gp/mas/dl/android?p="

/** Opens this app's Amazon Appstore listing (Appstore app first, browser as fallback). */
fun openStoreListing(context: Context) {
    val pkg = context.packageName
    val uris = listOf(APPSTORE_URI + pkg, APPSTORE_WEB + pkg)
    for (uri in uris) {
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        } catch (e: ActivityNotFoundException) {
            Log.w("AirplayMainActivity", "cannot open $uri: ${e.message}")
        }
    }
}
