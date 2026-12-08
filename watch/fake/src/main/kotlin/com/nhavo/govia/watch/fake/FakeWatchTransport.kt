package com.nhavo.govia.watch.fake

import com.nhavo.govia.watch.LinkState
import com.nhavo.govia.watch.SendReport
import com.nhavo.govia.watch.WatchEvent
import com.nhavo.govia.watch.WatchTransport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Records everything "sent" and lets tests/UI inject watch events. For emulator + unit tests. */
class FakeWatchTransport(initial: LinkState = LinkState.Connected) : WatchTransport {
    private val _state = MutableStateFlow(initial)
    private val _incoming = MutableSharedFlow<WatchEvent>(extraBufferCapacity = 16)
    private val _sent = mutableListOf<String>()
    private val _live = mutableListOf<String>()

    override val state: StateFlow<LinkState> = _state
    override val incoming: Flow<WatchEvent> = _incoming

    val sent: List<String> get() = _sent.toList()
    val live: List<String> get() = _live.toList()

    fun setState(s: LinkState) { _state.value = s }
    fun emit(e: WatchEvent) { _incoming.tryEmit(e) }

    override suspend fun send(messages: List<String>): SendReport {
        _sent += messages
        return SendReport(messages.size, messages.size, routeDelivered = true, extrasFailed = 0)
    }

    override fun sendLive(message: String): Boolean {
        _live += message
        return true
    }
}
