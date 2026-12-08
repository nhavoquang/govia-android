package com.nhavo.govia.android.watch

import android.content.Context
import com.nhavo.govia.watch.LinkState
import com.nhavo.govia.watch.SendReport
import com.nhavo.govia.watch.WatchEvent
import com.nhavo.govia.watch.WatchTransport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/** Flavor "huawei": placeholder until the Wear Engine transport arrives (M5, after Huawei approves the app). */
object WatchTransports {
    const val isReal = true
    fun create(@Suppress("UNUSED_PARAMETER") context: Context): WatchTransport = object : WatchTransport {
        override val state: StateFlow<LinkState> = MutableStateFlow(LinkState.NoDevice)
        override val incoming: Flow<WatchEvent> = emptyFlow()
        override suspend fun send(messages: List<String>) = SendReport(0, messages.size, routeDelivered = false, extrasFailed = 0)
        override fun sendLive(message: String) = false
    }
}
