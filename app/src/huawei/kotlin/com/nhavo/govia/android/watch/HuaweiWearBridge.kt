package com.nhavo.govia.android.watch

import android.content.Context
import com.nhavo.govia.watch.wear.WearBridge

/**
 * Adapter between [WearBridge] and the Huawei Wear Engine SDK. SKELETON: the SDK is not linked yet, because the
 * Android app is still "To be reviewed" at Huawei and the SDK API could not be checked offline. Until then the
 * link reports "app has no Wear Engine SDK" (code -1). Steps to finish are in docs/WEAR-ENGINE.md.
 */
class HuaweiWearBridge(@Suppress("unused") private val context: Context) : WearBridge {
    override val sdkAvailable = false
    override suspend fun isAuthorized() = false
    override suspend fun authorize(): Pair<Boolean, Int> = false to -1
    override suspend fun findWatch(): Pair<String?, Int> = null to -1
    override suspend fun pingWatchApp() = -1
    override suspend fun send(text: String, watchFingerprint: String) = -1
    override suspend fun registerReceiver(watchFingerprint: String, onMessage: (String) -> Unit) = -1
}
