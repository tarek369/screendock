package com.cressu.screendock.service

import com.cressu.screendock.BuildConfig

/** Test-build switch (`-PfreeLimitTestSeconds=N`): short free session, Pro ignored. Off in normal builds. */
object FreeLimitTest {
    val active: Boolean get() = BuildConfig.FREE_LIMIT_TEST_SECONDS > 0L

    fun limiter(): SessionLimiter =
        if (!active) SessionLimiter()
        else SessionLimiter(
            budgetMs = BuildConfig.FREE_LIMIT_TEST_SECONDS * 1000L,
            cooldownMs = TEST_COOLDOWN_MS,
            idleResetMs = TEST_COOLDOWN_MS,
        )

    /** The Pro entitlement as the app should see it. */
    fun pro(owned: Boolean): Boolean = owned && !active

    private const val TEST_COOLDOWN_MS = 2L * 60_000L
}
