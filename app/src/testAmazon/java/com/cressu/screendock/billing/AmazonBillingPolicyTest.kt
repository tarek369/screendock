package com.cressu.screendock.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AmazonBillingPolicyTest {
    private val sku = "unlock_pro"
    private val owned = ReceiptSnapshot("r1", sku, canceled = false)
    private val refunded = ReceiptSnapshot("r2", sku, canceled = true)
    private val other = ReceiptSnapshot("r3", "something_else", canceled = false)

    @Test fun ownsOnlyANotCanceledReceiptForTheSku() {
        assertTrue(AmazonBillingPolicy.owns(listOf(owned), sku))
        assertTrue(AmazonBillingPolicy.owns(listOf(refunded, owned), sku))
        assertFalse(AmazonBillingPolicy.owns(listOf(refunded), sku))
        assertFalse(AmazonBillingPolicy.owns(listOf(other), sku))
        assertFalse(AmazonBillingPolicy.owns(emptyList(), sku))
    }

    @Test fun incompleteQueryNeverDecides() {
        assertNull(AmazonBillingPolicy.resolveEntitlement(false, listOf(owned), sku))
        assertNull(AmazonBillingPolicy.resolveEntitlement(false, emptyList(), sku))
    }

    @Test fun completeQueryGrantsOrRevokes() {
        assertEquals(true, AmazonBillingPolicy.resolveEntitlement(true, listOf(owned), sku))
        assertEquals(false, AmazonBillingPolicy.resolveEntitlement(true, listOf(refunded), sku))
        assertEquals(false, AmazonBillingPolicy.resolveEntitlement(true, emptyList(), sku))
    }

    @Test fun fulfillsEachOwnedReceiptOnce() {
        val dup = owned.copy()
        assertEquals(listOf("r1"), AmazonBillingPolicy.toFulfill(listOf(owned, dup, refunded, other), sku, emptySet()))
        assertEquals(emptyList<String>(), AmazonBillingPolicy.toFulfill(listOf(owned), sku, setOf("r1")))
    }

    @Test fun classifiesPurchaseResponses() {
        assertEquals(PurchaseAction.GRANT, AmazonBillingPolicy.classifyPurchase(AmazonPurchaseStatus.SUCCESSFUL, owned, sku))
        assertEquals(PurchaseAction.FAILED, AmazonBillingPolicy.classifyPurchase(AmazonPurchaseStatus.SUCCESSFUL, null, sku))
        assertEquals(PurchaseAction.FAILED, AmazonBillingPolicy.classifyPurchase(AmazonPurchaseStatus.SUCCESSFUL, refunded, sku))
        assertEquals(PurchaseAction.FAILED, AmazonBillingPolicy.classifyPurchase(AmazonPurchaseStatus.SUCCESSFUL, other, sku))
        assertEquals(PurchaseAction.PENDING, AmazonBillingPolicy.classifyPurchase(AmazonPurchaseStatus.PENDING, null, sku))
        assertEquals(PurchaseAction.CANCELED, AmazonBillingPolicy.classifyPurchase(AmazonPurchaseStatus.FAILED, null, sku))
        assertEquals(PurchaseAction.REFRESH_OWNED, AmazonBillingPolicy.classifyPurchase(AmazonPurchaseStatus.ALREADY_PURCHASED, null, sku))
        assertEquals(PurchaseAction.FAILED, AmazonBillingPolicy.classifyPurchase(AmazonPurchaseStatus.INVALID_SKU, null, sku))
        assertEquals(PurchaseAction.FAILED, AmazonBillingPolicy.classifyPurchase(AmazonPurchaseStatus.NOT_SUPPORTED, null, sku))
    }

    @Test fun statusNamesMatchTheSdkEnum() {
        // PurchaseResponse.RequestStatus of Appstore SDK 3.0.8 (read with javap; the SDK class
        // cannot be loaded in a JVM unit test). BillingManager maps by name, so keep these equal.
        val sdk = setOf("SUCCESSFUL", "FAILED", "INVALID_SKU", "ALREADY_PURCHASED", "PENDING", "NOT_SUPPORTED")
        assertEquals(sdk, AmazonPurchaseStatus.entries.map { it.name }.toSet())
    }

    @Test fun userMessagesNameTheProblem() {
        assertTrue(AmazonBillingPolicy.userMessage(AmazonPurchaseStatus.NOT_SUPPORTED).contains("aren't available"))
        assertTrue(AmazonBillingPolicy.userMessage(AmazonPurchaseStatus.INVALID_SKU).contains("right now"))
        // A tap must never end without a visible answer (Amazon review: "button not responding").
        assertTrue(AmazonBillingPolicy.userMessage(AmazonPurchaseStatus.FAILED).contains("didn't complete"))
    }

    @Test fun lookupFollowsWhetherAmazonReturnedTheProduct() {
        ProductLookup.entries.forEach { before ->
            assertEquals(ProductLookup.AVAILABLE, AmazonBillingPolicy.lookup(before, requestSucceeded = true, returned = true))
            assertEquals(ProductLookup.UNAVAILABLE, AmazonBillingPolicy.lookup(before, requestSucceeded = true, returned = false))
            // A failed request says nothing about the SKU.
            assertEquals(before, AmazonBillingPolicy.lookup(before, requestSucceeded = false, returned = false))
        }
    }

    @Test fun onlyAClearUnavailableBlocksThePurchase() {
        assertEquals(TapAction.PURCHASE, AmazonBillingPolicy.afterLookup(ProductLookup.AVAILABLE))
        assertEquals(TapAction.PURCHASE, AmazonBillingPolicy.afterLookup(ProductLookup.UNKNOWN))
        assertEquals(TapAction.SHOW_UNAVAILABLE, AmazonBillingPolicy.afterLookup(ProductLookup.UNAVAILABLE))
    }

    @Test fun errorsCarryWhatAmazonAnswered() {
        assertEquals(
            "Sorry. (Code: FAILED, product UNKNOWN)",
            AmazonBillingPolicy.withCode("Sorry.", "FAILED", ProductLookup.UNKNOWN),
        )
    }

    @Test fun accountSwitchTriggersAFullResync() {
        assertFalse(AmazonBillingPolicy.userChanged(previous = null, current = "u1"))
        assertFalse(AmazonBillingPolicy.userChanged(previous = "u1", current = "u1"))
        assertTrue(AmazonBillingPolicy.userChanged(previous = "u1", current = "u2"))
        assertFalse(AmazonBillingPolicy.userChanged(previous = "u1", current = null))
    }
}
