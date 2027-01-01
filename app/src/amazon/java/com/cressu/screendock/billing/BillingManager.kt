package com.cressu.screendock.billing

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.amazon.device.iap.PurchasingListener
import com.amazon.device.iap.PurchasingService
import com.amazon.device.iap.model.FulfillmentResult
import com.amazon.device.iap.model.ProductDataResponse
import com.amazon.device.iap.model.PurchaseResponse
import com.amazon.device.iap.model.PurchaseUpdatesResponse
import com.amazon.device.iap.model.Receipt
import com.amazon.device.iap.model.RequestId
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

        /**
         * How long Amazon may take to open its purchase window before we say it did not. Generous,
         * because the SDK runs its requests one after another: a purchase waits for earlier ones.
         */
        private const val WINDOW_TIMEOUT_MS = 30_000L
        private const val WINDOW_RECHECK_MS = 5_000L

        /** How long a tap waits for product data before it tries the purchase anyway. */
        private const val LOOKUP_TIMEOUT_MS = 15_000L

        /** After this long an unanswered request no longer stops us from asking again. */
        private const val REQUEST_EXPIRY_MS = 60_000L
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

    private val mainHandler = Handler(Looper.getMainLooper())

    private var productLookup = ProductLookup.UNKNOWN

    /** The unanswered getProductData request, so taps and resumes never queue a second one. */
    private var productRequest: SentRequest? = null
    private var userDataRequest: SentRequest? = null

    /** A tap waiting for product data; null when none waits. */
    private var waitingTap: WaitingTap? = null

    private class SentRequest(val id: RequestId) {
        private val sentAt = SystemClock.elapsedRealtime()
        val pending: Boolean get() = SystemClock.elapsedRealtime() - sentAt < REQUEST_EXPIRY_MS
    }

    private class WaitingTap(val activity: Activity, val askedAgain: Boolean)

    /** Consumed exactly once per purchase attempt, so the callback never fires twice. */
    private val purchaseCallback = AtomicReference<((Boolean) -> Unit)?>(null)

    private val _formattedPrice = MutableStateFlow<String?>(null)
    override val formattedPrice: StateFlow<String?> = _formattedPrice.asStateFlow()
    /** Never a price Amazon did not send: in review it hid that product data was missing. */
    override val fallbackPrice: String? = null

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
        // Amazon's guide asks for all three on resume. The SDK runs them strictly one after
        // another, so product data goes first (a tap on Unlock waits for it) and nothing is
        // queued twice: start() and ON_RESUME both land here on a fresh start.
        requestProductData()
        if (userDataRequest?.pending != true) userDataRequest = SentRequest(PurchasingService.getUserData())
        if (syncReceipts == null) syncEntitlement(null)
    }

    private fun requestProductData() {
        if (productRequest?.pending != true) {
            productRequest = SentRequest(PurchasingService.getProductData(setOf(PRODUCT_ID)))
        }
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
            finishPurchase(false, purchaseError(AmazonPurchaseStatus.NOT_SUPPORTED))
            return
        }
        if (productLookup == ProductLookup.AVAILABLE) {
            purchase(activity)
            return
        }
        // Not validated yet: this same tap continues once the answer is there.
        Log.i(TAG, "purchase waits for product data ($productLookup)")
        _purchaseState.value = PurchaseUiState.Connecting
        waitForProduct(WaitingTap(activity, askedAgain = false))
    }

    private fun waitForProduct(tap: WaitingTap) {
        waitingTap = tap
        requestProductData()
        mainHandler.postDelayed({
            if (waitingTap === tap) {
                Log.w(TAG, "no product data after $LOOKUP_TIMEOUT_MS ms")
                continueTap(tap)
            }
        }, LOOKUP_TIMEOUT_MS)
    }

    private fun continueTap(tap: WaitingTap) {
        waitingTap = null
        when (AmazonBillingPolicy.afterLookup(productLookup)) {
            TapAction.PURCHASE -> purchase(tap.activity)
            TapAction.SHOW_UNAVAILABLE -> finishPurchase(
                false,
                errorWithCode(AmazonBillingPolicy.UNAVAILABLE_MESSAGE, "NOT_RETURNED"),
            )
        }
    }

    private fun purchase(activity: Activity) {
        _purchaseState.value = PurchaseUiState.Connecting
        Log.i(TAG, "purchase requested: ${PurchasingService.purchase(PRODUCT_ID)}")
        val callback = purchaseCallback.get()
        mainHandler.postDelayed({ checkWindow(activity, callback) }, WINDOW_TIMEOUT_MS)
    }

    /** The SDK only logs when it cannot open the purchase window; never leave a tap unanswered. */
    private fun checkWindow(activity: Activity, callback: ((Boolean) -> Unit)?) {
        val unanswered = callback != null && purchaseCallback.get() === callback &&
            _purchaseState.value is PurchaseUiState.Connecting
        if (!unanswered) return
        if (!activity.isDestroyed && !activity.hasWindowFocus()) {
            // Amazon's window (or another app) is in front: look again once the customer is back.
            mainHandler.postDelayed({ checkWindow(activity, callback) }, WINDOW_RECHECK_MS)
            return
        }
        Log.w(TAG, "no purchase window and no answer after $WINDOW_TIMEOUT_MS ms")
        finishPurchase(
            false,
            errorWithCode(AmazonBillingPolicy.userMessage(AmazonPurchaseStatus.FAILED), "NO_WINDOW"),
        )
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
                finishPurchase(false, purchaseError(status))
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
                val error = purchaseError(status)
                if (status == AmazonPurchaseStatus.INVALID_SKU) productLookup = ProductLookup.UNKNOWN
                finishPurchase(false, error)
            }
        }
    }

    override fun onProductDataResponse(response: ProductDataResponse) {
        val succeeded = response.requestStatus == ProductDataResponse.RequestStatus.SUCCESSFUL
        val product = if (succeeded) response.productData?.get(PRODUCT_ID) else null
        productLookup = AmazonBillingPolicy.lookup(productLookup, succeeded, product != null)
        product?.price?.takeIf { it.isNotBlank() }?.let { _formattedPrice.value = it }
        Log.i(
            TAG,
            "product query: ${response.requestStatus}, lookup=$productLookup, price=${product?.price}, " +
                "unavailable=${response.unavailableSkus}",
        )
        if (productRequest?.id == response.requestId) productRequest = null
        val tap = waitingTap ?: return
        if (productLookup == ProductLookup.UNAVAILABLE && !tap.askedAgain) {
            // Possibly an answer from before the tap: ask once more before telling the customer.
            waitForProduct(WaitingTap(tap.activity, askedAgain = true))
        } else {
            continueTap(tap)
        }
    }

    override fun onUserDataResponse(response: UserDataResponse) {
        userDataRequest = null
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

    private fun purchaseError(status: AmazonPurchaseStatus) =
        errorWithCode(AmazonBillingPolicy.userMessage(status), status.name)

    private fun errorWithCode(message: String, reason: String) =
        PurchaseUiState.Error(AmazonBillingPolicy.withCode(message, reason, productLookup))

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
