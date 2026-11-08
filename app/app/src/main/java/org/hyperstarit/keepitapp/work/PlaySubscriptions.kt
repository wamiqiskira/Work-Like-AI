package org.hyperstarit.keepitapp.work

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.*
import com.android.billingclient.api.BillingFlowParams.ProductDetailsParams.SubscriptionProductReplacementParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Store prices come from Google Play; paid access is granted only by backend verification. */
class PlaySubscriptions(context: Context, private val cloud: PlanningClient, private val scope: CoroutineScope) {
    private val _products = MutableStateFlow<List<ProductDetails>>(emptyList())
    val products: StateFlow<List<ProductDetails>> = _products
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    private var owned: List<Purchase> = emptyList()
    private val billing = BillingClient.newBuilder(context.applicationContext)
        .setListener { result, purchases ->
            when (result.responseCode) {
                BillingClient.BillingResponseCode.OK -> verify(purchases.orEmpty())
                BillingClient.BillingResponseCode.USER_CANCELED -> Unit
                else -> _message.value = "The purchase could not be completed. Please try again."
            }
        }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    fun connect() {
        if (!cloud.config.value.billingEnabled) return
        if (billing.isReady) { queryProducts(); restore(); return }
        billing.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) { queryProducts(); restore() }
                else _message.value = "Google Play purchases are unavailable on this device."
            }
            override fun onBillingServiceDisconnected() = Unit
        })
    }
    private fun queryProducts() {
        val params = QueryProductDetailsParams.newBuilder().setProductList(
            cloud.config.value.plans.map { it.productId }.filter { it.isNotBlank() }.map { QueryProductDetailsParams.Product.newBuilder().setProductId(it).setProductType(BillingClient.ProductType.SUBS).build() },
        ).build()
        billing.queryProductDetailsAsync(params) { result, details ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) _products.value = details.productDetailsList
        }
    }
    fun restore() {
        if (!billing.isReady) { connect(); return }
        billing.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                owned = purchases
                if (purchases.isEmpty()) _message.value = "No active subscription was found for this Play account."
                verify(purchases)
            }
        }
    }
    private fun verify(purchases: List<Purchase>) {
        for (purchase in purchases) {
            if (purchase.purchaseState == Purchase.PurchaseState.PENDING) { _message.value = "Your payment is pending. Credits unlock after confirmation."; continue }
            if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) continue
            scope.launch {
                try { cloud.verifyPurchase(purchase.purchaseToken); _message.value = "Your plan is up to date." }
                catch (error: Exception) { if (error is kotlinx.coroutines.CancellationException) throw error; _message.value = error.message ?: "Restore your purchase again shortly." }
            }
        }
    }
    fun purchase(activity: Activity, product: ProductDetails) {
        val account = cloud.account.value ?: run { _message.value = "Sign in before choosing a plan."; return }
        val offer = product.subscriptionOfferDetails?.firstOrNull { it.offerId == null && it.pricingPhases.pricingPhaseList.lastOrNull()?.billingPeriod == "P1M" }
            ?: run { _message.value = "This monthly plan is not available yet."; return }
        if (owned.any { product.productId in it.products }) { _message.value = "You already have this plan. Use Manage subscription to make changes."; return }
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(product).setOfferToken(offer.offerToken)
        val params = BillingFlowParams.newBuilder().setObfuscatedAccountId(account.billingAccountId)
        val existing = owned.firstOrNull { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        if (existing != null) {
            val oldProduct = existing.products.firstOrNull() ?: return
            val mode = if (product.productId == cloud.config.value.plans.firstOrNull { it.id == "pro" }?.productId) SubscriptionProductReplacementParams.ReplacementMode.CHARGE_PRORATED_PRICE
                else SubscriptionProductReplacementParams.ReplacementMode.DEFERRED
            productParams.setSubscriptionProductReplacementParams(SubscriptionProductReplacementParams.newBuilder().setOldProductId(oldProduct).setReplacementMode(mode).build())
            params.setSubscriptionUpdateParams(BillingFlowParams.SubscriptionUpdateParams.newBuilder().setOldPurchaseToken(existing.purchaseToken).build())
        }
        val result = billing.launchBillingFlow(activity, params.setProductDetailsParamsList(listOf(productParams.build())).build())
        if (result.responseCode != BillingClient.BillingResponseCode.OK) _message.value = "Google Play could not open the purchase. Please try again."
    }
    fun clearMessage() { _message.value = null }
}
