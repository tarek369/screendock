package com.cressu.screendock.billing

/** Store-free view of an Amazon `Receipt`, so the decision logic stays pure JVM code. */
data class ReceiptSnapshot(
    val receiptId: String,
    val sku: String,
    val canceled: Boolean,
)

/** Mirrors `PurchaseResponse.RequestStatus` (kept separate so tests need no SDK). */
enum class AmazonPurchaseStatus { SUCCESSFUL, FAILED, INVALID_SKU, ALREADY_PURCHASED, PENDING, NOT_SUPPORTED }

/** What `getProductData` last told us about the SKU. UNKNOWN = no answer yet, or the request failed. */
enum class ProductLookup { UNKNOWN, AVAILABLE, UNAVAILABLE }

/** What a tap on Unlock does once the product lookup for it has ended. */
enum class TapAction { PURCHASE, SHOW_UNAVAILABLE }

/** Pure decision logic for [BillingManager] (Amazon), unit tested in `src/testAmazon`. */
internal object AmazonBillingPolicy {

    /** Owned = at least one receipt for [sku] that is not canceled (refunds cancel the receipt). */
    fun owns(receipts: List<ReceiptSnapshot>, sku: String): Boolean =
        receipts.any { it.sku == sku && !it.canceled }

    /**
     * Entitlement from a full purchase-history query. Returns null ("unknown, keep the cached
     * state") unless every page arrived successfully: a failed or partial query never revokes Pro.
     */
    fun resolveEntitlement(complete: Boolean, receipts: List<ReceiptSnapshot>, sku: String): Boolean? =
        if (complete) owns(receipts, sku) else null

    /** Receipts Amazon still needs a FULFILLED notification for (not canceled, not yet sent). */
    fun toFulfill(receipts: List<ReceiptSnapshot>, sku: String, alreadySent: Set<String>): List<String> =
        receipts.filter { it.sku == sku && !it.canceled && it.receiptId !in alreadySent }
            .map { it.receiptId }
            .distinct()

    fun classifyPurchase(status: AmazonPurchaseStatus, receipt: ReceiptSnapshot?, sku: String): PurchaseAction =
        when (status) {
            AmazonPurchaseStatus.SUCCESSFUL ->
                if (receipt != null && receipt.sku == sku && !receipt.canceled) PurchaseAction.GRANT
                else PurchaseAction.FAILED
            AmazonPurchaseStatus.PENDING -> PurchaseAction.PENDING
            // Amazon reports FAILED when the customer leaves the purchase screen.
            AmazonPurchaseStatus.FAILED -> PurchaseAction.CANCELED
            AmazonPurchaseStatus.ALREADY_PURCHASED -> PurchaseAction.REFRESH_OWNED
            AmazonPurchaseStatus.INVALID_SKU, AmazonPurchaseStatus.NOT_SUPPORTED -> PurchaseAction.FAILED
        }

    fun userMessage(status: AmazonPurchaseStatus): String = when (status) {
        AmazonPurchaseStatus.NOT_SUPPORTED ->
            "In-app purchases aren't available on this device."
        AmazonPurchaseStatus.INVALID_SKU -> UNAVAILABLE_MESSAGE
        else -> "The purchase didn't complete. Please try again."
    }

    const val UNAVAILABLE_MESSAGE = "ScreenDock Pro can't be bought right now. Please try again later."

    /**
     * New lookup state after a `getProductData` response. Only Amazon leaving the SKU out of its
     * product data makes it unavailable. The price plays no part: the SDK can return a valid
     * product with a null price. A failed request says nothing about the SKU, so it keeps
     * what an earlier answer said.
     */
    fun lookup(previous: ProductLookup, requestSucceeded: Boolean, returned: Boolean): ProductLookup = when {
        !requestSucceeded -> previous
        returned -> ProductLookup.AVAILABLE
        else -> ProductLookup.UNAVAILABLE
    }

    /** Without a clear "unavailable" the purchase is attempted, so Amazon itself gives the answer. */
    fun afterLookup(lookup: ProductLookup): TapAction =
        if (lookup == ProductLookup.UNAVAILABLE) TapAction.SHOW_UNAVAILABLE else TapAction.PURCHASE

    /** [message] plus a short code, so a screenshot or review video shows what Amazon answered. */
    fun withCode(message: String, reason: String, lookup: ProductLookup): String =
        "$message (Code: $reason, product ${lookup.name})"

    /** A different Amazon user on the device (account switch) needs a full purchase-history resync. */
    fun userChanged(previous: String?, current: String?): Boolean =
        previous != null && current != null && previous != current
}

/** What to do with a purchase response. */
enum class PurchaseAction { GRANT, PENDING, CANCELED, REFRESH_OWNED, FAILED }
