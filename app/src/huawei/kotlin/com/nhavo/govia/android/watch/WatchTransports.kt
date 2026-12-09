package com.nhavo.govia.android.watch

import android.content.Context
import com.nhavo.govia.android.BuildConfig
import com.nhavo.govia.watch.WatchTransport
import com.nhavo.govia.watch.wear.WearConfig
import com.nhavo.govia.watch.wear.WearEngineTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Flavor "huawei": Wear Engine link. Needs [HuaweiWearBridge] filled in after Huawei approves the app (docs/WEAR-ENGINE.md). */
object WatchTransports {
    const val isReal = true
    fun create(@Suppress("UNUSED_PARAMETER") context: Context): WatchTransport =
        WearEngineTransport(
            bridge = HuaweiWearBridge(context.applicationContext),
            config = WearConfig(watchFingerprint = BuildConfig.WATCH_FINGERPRINT),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
}
