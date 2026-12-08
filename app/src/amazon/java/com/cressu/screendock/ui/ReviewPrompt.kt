package com.cressu.screendock.ui

import android.app.Activity

/**
 * The Amazon Appstore has no in-app review API, so review asks are skipped (and not recorded).
 * Users can still rate from Settings, which opens the Amazon listing ([openStoreListing]).
 */
const val IN_APP_REVIEW_SUPPORTED = false

@Suppress("UNUSED_PARAMETER", "RedundantSuspendModifier")
suspend fun requestInAppReview(activity: Activity) = Unit
