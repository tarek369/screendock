package com.cressu.screendock.billing

/** Store-free view of an Amazon `Receipt`, so the decision logic stays pure JVM code. */
data class ReceiptSnapshot(
    val receiptId: String,
    val sku: String,
    val canceled: Boolean,
)

/** Mirrors `PurchaseResponse.RequestStatus` (kept separate so tests need no SDK). */
enum class AmazonPurchaseStatus { SUCCESSFUL, FAILED, INVALID_SKU, ALREADY_PURCHASED, PENDING, NOT_SUPPORTED }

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
        AmazonPurchaseStatus.INVALID_SKU ->
            "ScreenDock Pro isn't available in your region yet."
        else -> "The purchase didn't complete. Please try again."
    }
}

/** What to do with a purchase response. */
enum class PurchaseAction { GRANT, PENDING, CANCELED, REFRESH_OWNED, FAILED }
