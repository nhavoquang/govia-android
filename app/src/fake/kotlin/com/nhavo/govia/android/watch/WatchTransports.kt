package com.nhavo.govia.android.watch

import android.content.Context
import com.nhavo.govia.watch.LinkState
import com.nhavo.govia.watch.WatchTransport
import com.nhavo.govia.watch.fake.FakeWatchTransport

/** Flavor "fake": no Huawei SDK. Everything "sent" is only recorded, so the UI and the packing can be tried anywhere. */
object WatchTransports {
    const val isReal = false
    fun create(@Suppress("UNUSED_PARAMETER") context: Context): WatchTransport = FakeWatchTransport(LinkState.Connected)
}
