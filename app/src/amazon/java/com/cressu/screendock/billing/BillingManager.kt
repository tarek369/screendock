package com.cressu.screendock.billing

import android.app.Activity
import android.content.Context
import android.util.Log
import com.amazon.device.iap.PurchasingListener
import com.amazon.device.iap.PurchasingService
import com.amazon.device.iap.model.FulfillmentResult
import com.amazon.device.iap.model.ProductDataResponse
import com.amazon.device.iap.model.PurchaseResponse
import com.amazon.device.iap.model.PurchaseUpdatesResponse
import com.amazon.device.iap.model.Receipt
import com.amazon.device.iap.model.UserDataResponse
import com.cressu.screendock.service.AirPlayService
import com.cressu.screendock.service.FreeLimitTest
import com.cressu.screendock.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

/**
 * Amazon Appstore IAP (Appstore SDK 3.x) for the one-time "unlock_pro" entitlement
 * (ScreenDock Pro on Fire TV / Fire tablets).
 *
 * Entitlement rules (same as the Play build):
 *  - Source of truth is the Appstore's full purchase history (`getPurchaseUpdates(true)`, all
 *    pages); the DataStore flag is a cache so the service can enforce limits offline.
 *  - Only a complete, successful history query can revoke Pro (a canceled receipt = refund).
 *  - Pending purchases (Amazon Kids parental approval) are enabled; every owned receipt gets
 *    `notifyFulfillment(FULFILLED)` once per process, as Amazon requires for that mode.
 *  - Without the Appstore (sideloaded on a non-Amazon device) requests get NOT_SUPPORTED or no
 *    answer and the app stays on the free tier.
 *
 * Threading: the SDK invokes [PurchasingListener] callbacks on the main thread; all state here
 * is touched only there. Persistence runs on IO.
 */
class BillingManager(
    private val context: Context,
    private val repository: SettingsRepository,
) : ProBilling, PurchasingListener {

    companion object {
        const val TAG = "ScreenDockBilling"
        const val PRODUCT_ID = "unlock_pro"

        /** How long Amazon may take to open its purchase window before we say it did not. */
        private const val WINDOW_TIMEOUT_MS = 10_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var registered = false

    /** Receipts gathered so far by the running full-history sync; null when no sync runs. */
    private var syncReceipts: List<ReceiptSnapshot>? = null
    private var resyncWanted = false
    private var afterSync: ((Boolean?) -> Unit)? = null
    private var fulfilledIds: Set<String> = emptySet()

    /** Last Amazon user id from getUserData; a change means another account (full resync). */
    private var userId: String? = null

    /** Whether getProductData validated the SKU (null = not answered yet). */
    private var productAvailable: Boolean? = null

    /** Consumed exactly once per purchase attempt, so the callback never fires twice. */
    private val purchaseCallback = AtomicReference<((Boolean) -> Unit)?>(null)

    private val _formattedPrice = MutableStateFlow<String?>(null)
    override val formattedPrice: StateFlow<String?> = _formattedPrice.asStateFlow()

    private val _purchaseState = MutableStateFlow<PurchaseUiState>(PurchaseUiState.Idle)
    override val purchaseState: StateFlow<PurchaseUiState> = _purchaseState.asStateFlow()

    override fun onActivityCreate() {
        register()
    }

    override fun start() {
        if (register()) refresh()
    }

    private fun register(): Boolean {
        if (registered) return true
        try {
            PurchasingService.registerListener(context, this)
            PurchasingService.enablePendingPurchases()
            registered = true
            Log.i(TAG, "Appstore IAP registered (SDK ${PurchasingService.SDK_VERSION})")
        } catch (e: RuntimeException) {
            Log.w(TAG, "Appstore IAP unavailable: ${e.message}")
        }
        return registered
    }

    override fun refresh() {
        if (!registered) {
            start()
            return
        }
        // Amazon's guide: getUserData, getPurchaseUpdates and getProductData in onResume.
        PurchasingService.getUserData()
        syncEntitlement(null)
        PurchasingService.getProductData(setOf(PRODUCT_ID))
    }

    /** The Appstore SDK keeps no connection and its listener is process-wide: nothing to release. */
    override fun endConnection() = Unit

    override fun launchPurchase(activity: Activity, onResult: (Boolean) -> Unit) {
        purchaseCallback.set(onResult)
        if (AirPlayService.proUnlocked.value) {
            finishPurchase(true, PurchaseUiState.Purchased)
            return
        }
        if (!registered) {
            finishPurchase(false, PurchaseUiState.Error(AmazonBillingPolicy.userMessage(AmazonPurchaseStatus.NOT_SUPPORTED)))
            return
        }
        if (productAvailable != true) {
            // Sell only what getProductData validated; ask again so a later tap can work.
            Log.w(TAG, "purchase blocked: product data says $PRODUCT_ID is not available ($productAvailable)")
            PurchasingService.getProductData(setOf(PRODUCT_ID))
            finishPurchase(false, PurchaseUiState.Error(AmazonBillingPolicy.UNAVAILABLE_MESSAGE))
            return
        }
        _purchaseState.value = PurchaseUiState.Idle
        Log.i(TAG, "purchase requested: ${PurchasingService.purchase(PRODUCT_ID)}")
        // The SDK only logs when it cannot open the purchase window; never leave a tap unanswered.
        activity.window.decorView.postDelayed({
            val unanswered = purchaseCallback.get() != null && _purchaseState.value is PurchaseUiState.Idle
            if (unanswered && activity.hasWindowFocus()) {
                Log.w(TAG, "no purchase window and no answer after $WINDOW_TIMEOUT_MS ms")
                finishPurchase(false, PurchaseUiState.Error(AmazonBillingPolicy.userMessage(AmazonPurchaseStatus.FAILED)))
            }
        }, WINDOW_TIMEOUT_MS)
    }

    // --- Entitlement sync: full history, every page, before deciding ---

    /** Starts (or queues) a full purchase-history sync; [then] gets the resolved entitlement. */
    private fun syncEntitlement(then: ((Boolean?) -> Unit)?) {
        if (then != null) {
            val previous = afterSync
            afterSync = { owned -> previous?.invoke(owned); then(owned) }
        }
        if (syncReceipts != null) {
            resyncWanted = true
            return
        }
        syncReceipts = emptyList()
        PurchasingService.getPurchaseUpdates(true)
    }

    override fun onPurchaseUpdatesResponse(response: PurchaseUpdatesResponse) {
        val gathered = syncReceipts ?: emptyList()
        when (response.requestStatus) {
            PurchaseUpdatesResponse.RequestStatus.SUCCESSFUL -> {
                val all = gathered + response.receipts.orEmpty().map { it.toSnapshot() }
                if (response.hasMore()) {
                    syncReceipts = all
                    PurchasingService.getPurchaseUpdates(false)
                    return
                }
                fulfill(all)
                finishSync(AmazonBillingPolicy.resolveEntitlement(true, all, PRODUCT_ID))
            }
            else -> {
                Log.w(TAG, "purchase history query: ${response.requestStatus}")
                finishSync(null)
            }
        }
    }

    private fun finishSync(owned: Boolean?) {
        syncReceipts = null
        owned?.let { setEntitlement(it) }
        val callback = afterSync
        afterSync = null
        callback?.invoke(owned)
        if (resyncWanted) {
            resyncWanted = false
            syncEntitlement(null)
        }
    }

    private fun fulfill(receipts: List<ReceiptSnapshot>) {
        val ids = AmazonBillingPolicy.toFulfill(receipts, PRODUCT_ID, fulfilledIds)
        ids.forEach { PurchasingService.notifyFulfillment(it, FulfillmentResult.FULFILLED) }
        fulfilledIds = fulfilledIds + ids
    }

    // --- Purchase + product responses ---

    override fun onPurchaseResponse(response: PurchaseResponse) {
        val status = response.requestStatus.toStatus()
        val receipt = response.receipt?.toSnapshot()
        when (AmazonBillingPolicy.classifyPurchase(status, receipt, PRODUCT_ID)) {
            PurchaseAction.GRANT -> {
                receipt?.let { fulfill(listOf(it)) }
                setEntitlement(true)
                finishPurchase(true, PurchaseUiState.Purchased)
            }
            PurchaseAction.PENDING -> {
                // Kept: the approved purchase shows up in a later purchase-history sync.
                Log.i(TAG, "purchase pending approval")
                _purchaseState.value = PurchaseUiState.Pending
            }
            PurchaseAction.CANCELED -> {
                // FAILED = customer left the purchase screen, or Amazon could not open it: always say so.
                Log.i(TAG, "purchase not completed")
                finishPurchase(false, PurchaseUiState.Error(AmazonBillingPolicy.userMessage(status)))
            }
            PurchaseAction.REFRESH_OWNED -> syncEntitlement { owned ->
                if (owned == true) {
                    finishPurchase(true, PurchaseUiState.Purchased)
                } else {
                    finishPurchase(false, PurchaseUiState.Error("We couldn't confirm your purchase. Try again in a moment."))
                }
            }
            PurchaseAction.FAILED -> {
                Log.w(TAG, "purchase failed: $status")
                if (status == AmazonPurchaseStatus.INVALID_SKU) productAvailable = false
                finishPurchase(false, PurchaseUiState.Error(AmazonBillingPolicy.userMessage(status)))
            }
        }
    }

    override fun onProductDataResponse(response: ProductDataResponse) {
        val succeeded = response.requestStatus == ProductDataResponse.RequestStatus.SUCCESSFUL
        val price = if (succeeded) response.productData?.get(PRODUCT_ID)?.price else null
        productAvailable = AmazonBillingPolicy.productAvailable(succeeded, price != null)
        if (!succeeded) {
            Log.w(TAG, "product query: ${response.requestStatus}")
            return
        }
        if (price != null) {
            _formattedPrice.value = price
            Log.i(TAG, "product $PRODUCT_ID available")
        } else {
            Log.w(TAG, "product $PRODUCT_ID unavailable: ${response.unavailableSkus}")
        }
    }

    override fun onUserDataResponse(response: UserDataResponse) {
        if (response.requestStatus != UserDataResponse.RequestStatus.SUCCESSFUL) {
            Log.w(TAG, "user data: ${response.requestStatus}")
            return
        }
        val current = response.userData?.userId
        Log.i(TAG, "Appstore user data: marketplace=${response.userData?.marketplace}")
        if (AmazonBillingPolicy.userChanged(userId, current)) {
            Log.i(TAG, "Amazon account changed: full purchase-history resync")
            fulfilledIds = emptySet()
            syncEntitlement(null)
        }
        if (current != null) userId = current
    }

    // --- Helpers ---

    private fun finishPurchase(granted: Boolean, state: PurchaseUiState) {
        _purchaseState.value = state
        purchaseCallback.getAndSet(null)?.invoke(granted)
    }

    private fun setEntitlement(owned: Boolean) {
        AirPlayService.proUnlocked.value = FreeLimitTest.pro(owned)
        scope.launch {
            runCatching { repository.updateProUnlocked(owned) }
                .onFailure { Log.w(TAG, "persist entitlement failed: ${it.message}") }
        }
    }

    private fun Receipt.toSnapshot() = ReceiptSnapshot(
        receiptId = receiptId.orEmpty(),
        sku = sku.orEmpty(),
        canceled = isCanceled,
    )

    private fun PurchaseResponse.RequestStatus?.toStatus(): AmazonPurchaseStatus =
        this?.let { s -> AmazonPurchaseStatus.entries.firstOrNull { it.name == s.name } }
            ?: AmazonPurchaseStatus.FAILED
}
