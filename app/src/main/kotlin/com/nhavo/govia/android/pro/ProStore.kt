package com.nhavo.govia.android.pro

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.nhavo.govia.android.L
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.ceil
import kotlin.math.max

/**
 * GoVia Pro (port of iOS `ProStore`): a one-time "lifetime" purchase, here through Google Play Billing, and a
 * 7-day free trial with a clock-rollback guard (the trial start is the only thing in Auto Backup; iOS uses the
 * Keychain). Sending routes to the watch needs [hasProAccess].
 */
class ProStore private constructor(private val context: Context) : PurchasesUpdatedListener {
    private val sp = context.getSharedPreferences("govia-pro", Context.MODE_PRIVATE)

    /** Only the trial start lives here: this file alone is in Auto Backup (res/xml/backup_rules), so reinstalling
     *  with the same Google account restores the trial instead of resetting it. */
    private val trialSp = context.getSharedPreferences("govia-trial", Context.MODE_PRIVATE)

    private fun readTrialStart(): Long? {
        val v = trialSp.getLong(KEY_TRIAL, -1).takeIf { it > 0 }
        if (v != null) return v
        val old = sp.getLong(KEY_TRIAL, -1).takeIf { it > 0 } ?: return null // installs before this change
        trialSp.edit().putLong(KEY_TRIAL, old).apply()
        return old
    }

    data class State(
        val isLifetime: Boolean = false,
        val trialStartMs: Long? = null,
        val clockTampered: Boolean = false,
        val isPurchasing: Boolean = false,
        val price: String? = null,
        val statusMessage: String? = null,
        val showPaywall: Boolean = false,
    ) {
        val trialEndMs: Long? get() = trialStartMs?.plus(TRIAL_MS)

        fun trialDaysLeft(now: Long = System.currentTimeMillis()): Int {
            val end = trialEndMs ?: return 0
            if (clockTampered) return 0
            val rem = end - now
            if (rem <= 0) return 0
            return max(1, ceil(rem / 86_400_000.0).toInt())
        }

        val isTrialActive: Boolean get() = trialDaysLeft() > 0 && !clockTampered
        val canStartTrial: Boolean get() = !isLifetime && trialStartMs == null && !clockTampered
        val priceText: String get() = price ?: "59.000₫"
    }

    private val _state = MutableStateFlow(
        State(isLifetime = sp.getBoolean(KEY_LIFETIME, false), trialStartMs = readTrialStart()),
    )
    val state: StateFlow<State> = _state.asStateFlow()

    private var product: ProductDetails? = null
    private val billing: BillingClient = BillingClient.newBuilder(context)
        .setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .build()

    init {
        refreshClockGuard()
        connect { loadProducts(); refreshEntitlements() }
    }

    /** True if the user owns Lifetime Pro or is inside the 7-day trial. */
    val hasProAccess: Boolean
        get() {
            refreshClockGuard()
            val s = _state.value
            return s.isLifetime || s.isTrialActive
        }

    fun showPaywall(show: Boolean = true) = _state.update { it.copy(showPaywall = show, statusMessage = if (show) it.statusMessage else null) }

    fun startFreeTrial() {
        refreshClockGuard()
        if (!_state.value.canStartTrial) return
        val now = System.currentTimeMillis()
        trialSp.edit().putLong(KEY_TRIAL, now).apply()
        sp.edit().putLong(KEY_HWM, now).apply()
        _state.update { it.copy(trialStartMs = now, statusMessage = null, showPaywall = false) }
    }

    // MARK: Google Play Billing

    private fun connect(then: () -> Unit) {
        if (billing.isReady) { then(); return }
        billing.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) then()
            }
            override fun onBillingServiceDisconnected() {}
        })
    }

    private fun loadProducts(then: (() -> Unit)? = null) {
        val params = QueryProductDetailsParams.newBuilder().setProductList(
            listOf(
                QueryProductDetailsParams.Product.newBuilder()
                    .setProductId(PRODUCT_ID).setProductType(BillingClient.ProductType.INAPP).build(),
            ),
        ).build()
        billing.queryProductDetailsAsync(params) { _, result ->
            result.productDetailsList.firstOrNull()?.let { p ->
                product = p
                _state.update { it.copy(price = p.oneTimePurchaseOfferDetails?.formattedPrice) }
            }
            then?.invoke()
        }
    }

    /** Asks Google Play which purchases this account owns (also "Restore purchases"). */
    private fun refreshEntitlements(then: (() -> Unit)? = null) {
        billing.queryPurchasesAsync(
            QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build(),
        ) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                val owned = purchases.any { PRODUCT_ID in it.products && it.purchaseState == Purchase.PurchaseState.PURCHASED }
                purchases.forEach(::acknowledge)
                setLifetime(owned)
            }
            then?.invoke()
        }
    }

    private fun setLifetime(owned: Boolean) {
        sp.edit().putBoolean(KEY_LIFETIME, owned).apply()
        _state.update { it.copy(isLifetime = owned, showPaywall = if (owned) false else it.showPaywall) }
    }

    fun purchaseLifetime(activity: Activity) {
        if (_state.value.isPurchasing) return
        _state.update { it.copy(isPurchasing = true, statusMessage = null) }
        connect {
            val launch = {
                val p = product
                if (p == null) {
                    _state.update {
                        it.copy(
                            isPurchasing = false,
                            statusMessage = L(
                                "Chưa tải được gói mua từ Google Play. Vui lòng kiểm tra mạng và thử lại.",
                                "Could not load the product from Google Play. Check your connection and try again.",
                            ),
                        )
                    }
                } else {
                    val flow = BillingFlowParams.newBuilder().setProductDetailsParamsList(
                        listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(p).build()),
                    ).build()
                    activity.runOnUiThread {
                        val r = billing.launchBillingFlow(activity, flow)
                        if (r.responseCode != BillingClient.BillingResponseCode.OK) failPurchase()
                    }
                }
            }
            if (product == null) loadProducts { launch() } else launch()
        }
        // Not connected (no Google Play on this phone): give up after a moment instead of spinning.
        if (!billing.isReady) {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (_state.value.isPurchasing && !billing.isReady) failPurchase()
            }, 8_000)
        }
    }

    private fun failPurchase() = _state.update {
        it.copy(isPurchasing = false, statusMessage = L("Không thể hoàn tất giao dịch. Vui lòng thử lại.", "Could not complete the purchase. Please try again."))
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val mine = purchases.orEmpty().filter { PRODUCT_ID in it.products }
                mine.forEach(::acknowledge)
                when {
                    mine.any { it.purchaseState == Purchase.PurchaseState.PURCHASED } -> {
                        setLifetime(true)
                        _state.update { it.copy(isPurchasing = false, statusMessage = null) }
                    }
                    mine.any { it.purchaseState == Purchase.PurchaseState.PENDING } -> _state.update {
                        it.copy(
                            isPurchasing = false,
                            statusMessage = L("Giao dịch đang chờ thanh toán xong.", "The purchase is waiting for the payment to complete."),
                        )
                    }
                    else -> _state.update { it.copy(isPurchasing = false) }
                }
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                setLifetime(true)
                _state.update { it.copy(isPurchasing = false, statusMessage = null) }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> _state.update { it.copy(isPurchasing = false) }
            else -> failPurchase()
        }
    }

    /** A one-time purchase that is not acknowledged within 3 days is refunded by Google Play. */
    private fun acknowledge(p: Purchase) {
        if (p.purchaseState != Purchase.PurchaseState.PURCHASED || p.isAcknowledged) return
        billing.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) {}
    }

    fun restorePurchases() {
        if (_state.value.isPurchasing) return
        _state.update { it.copy(isPurchasing = true, statusMessage = null) }
        val done = {
            _state.update {
                it.copy(
                    isPurchasing = false,
                    showPaywall = if (it.isLifetime) false else it.showPaywall,
                    statusMessage = if (it.isLifetime) null else L(
                        "Tài khoản Google hiện tại chưa mua GoVia Pro.",
                        "The signed-in Google account doesn't have GoVia Pro.",
                    ),
                )
            }
        }
        connect { refreshEntitlements { done() } }
        if (!billing.isReady) {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (_state.value.isPurchasing && !billing.isReady) _state.update {
                    it.copy(isPurchasing = false, statusMessage = L("Không thể khôi phục giao dịch lúc này.", "Could not restore purchases right now."))
                }
            }, 8_000)
        }
    }

    /** iOS: a clock rolled back by more than 5 minutes stops the trial until the time is right again. */
    private fun refreshClockGuard() {
        val now = System.currentTimeMillis()
        val hwm = sp.getLong(KEY_HWM, -1)
        if (hwm > 0) {
            if (now < hwm - 300_000) {
                if (!_state.value.clockTampered) _state.update { it.copy(clockTampered = true) }
            } else {
                if (_state.value.clockTampered) _state.update { it.copy(clockTampered = false) }
                if (now > hwm + 60_000) sp.edit().putLong(KEY_HWM, now).apply()
            }
        } else {
            sp.edit().putLong(KEY_HWM, now).apply()
        }
    }

    private inline fun MutableStateFlow<State>.update(f: (State) -> State) {
        while (true) {
            val prev = value
            if (compareAndSet(prev, f(prev))) return
        }
    }

    companion object {
        /** Same product id as the App Store one; it must be created as an in-app product in Google Play Console. */
        const val PRODUCT_ID = "com.nhavo.govia.pro.lifetime"
        private const val TRIAL_MS = 7L * 24 * 60 * 60 * 1000
        private const val KEY_TRIAL = "trial_start_ms"
        private const val KEY_HWM = "clock_hwm_ms"
        private const val KEY_LIFETIME = "lifetime"

        @Volatile private var instance: ProStore? = null
        fun get(context: Context): ProStore =
            instance ?: synchronized(this) { instance ?: ProStore(context.applicationContext).also { instance = it } }
    }
}
