package com.cressu.screendock.billing

import android.app.Activity
import kotlinx.coroutines.flow.StateFlow

/** UI-facing state of the Pro purchase flow. */
sealed class PurchaseUiState {
    data object Idle : PurchaseUiState()
    /** A tap is being handled: waiting for the store's product data or its purchase window. */
    data object Connecting : PurchaseUiState()
    data object Pending : PurchaseUiState()
    data object Purchased : PurchaseUiState()
    data class Error(val message: String) : PurchaseUiState()
}

/**
 * Store-neutral contract for the one-time "ScreenDock Pro" unlock.
 *
 * Each store flavor provides `BillingManager` implementing this: `src/play` (Google Play
 * Billing) and `src/amazon` (Amazon Appstore IAP). Shared UI code only sees this interface,
 * so the two stores cannot drift apart.
 *
 * Entitlement is published to `AirPlayService.proUnlocked` and cached in DataStore by the
 * implementation; a failed or incomplete store query must never revoke Pro.
 */
interface ProBilling {
    /** Localized store price (e.g. "$9.99"), null until the store answers. */
    val formattedPrice: StateFlow<String?>
    /** Shown until [formattedPrice] is there; null = the button shows no price until then. */
    val fallbackPrice: String?
    val purchaseState: StateFlow<PurchaseUiState>

    /**
     * Call from Activity.onCreate, before the activity resumes. The Amazon SDK opens its purchase
     * window from the activity it saw resume after registration; registered later, a tap on Unlock
     * does nothing until the user leaves the app and comes back. Play needs nothing here.
     */
    fun onActivityCreate() = Unit

    /** Connects to the store and loads entitlement + price. Safe to call repeatedly. */
    fun start()

    /** Call on Activity ON_RESUME: re-syncs entitlement and price. */
    fun refresh()

    /** Releases the store connection; a later [start] or [refresh] reconnects. */
    fun endConnection()

    /** Starts the purchase flow; [onResult] fires once (true = Pro granted). */
    fun launchPurchase(activity: Activity, onResult: (Boolean) -> Unit)
}
