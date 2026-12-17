package com.nhavo.govia.watch

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Link state shown in the Watch tab (port of iOS WatchLink status). */
sealed interface LinkState {
    data object NoHealth : LinkState          // HUAWEI Health missing
    data object NoDevice : LinkState          // no paired watch
    data object NeedAuth : LinkState          // user must authorize in Health
    data object Connected : LinkState
    data class Error(val code: Int, val message: String = "") : LinkState
}

/**
 * Events from the watch (see govia-ios docs/watch-protocol.md), read by [WatchEvents.parse].
 * Ids are route ids; null when the watch left them out (iOS accepts that too).
 */
sealed interface WatchEvent {
    data class Ack(val id: Int?) : WatchEvent
    data class Started(val id: Int?) : WatchEvent
    /** Off route at [lat], [lon]; [heading] in degrees when the watch sends `h`. */
    data class Reroute(val id: Int?, val lat: Double, val lon: Double, val heading: Double?) : WatchEvent
    data class Arrived(val id: Int?) : WatchEvent
    data class Ended(val id: Int?) : WatchEvent
    /** The 2D vector map was swiped to [x], [y] metres from the route origin; both null: it follows the rider again. */
    /** The watch's map page is open and can take pictures (`rdy`); [held] = number of the picture it already shows. */
    data class PictureReady(val id: Int?, val held: Int?, val version: Int = 2) : WatchEvent
    /** The watch's word about picture [id]: state 1 = ready, 0 = not yet ([missing] = pieces to send again, -1 = the first), -1 = does not have it. */
    data class PictureReport(val id: Int, val state: Int, val missing: List<Int>, val version: Int = 2) : WatchEvent
    data class Look(val id: Int?, val x: Double?, val y: Double?) : WatchEvent
    /** The rider tapped reload on the 2D HD map (`rd`): start the pictures over. */
    data class Redraw(val id: Int?) : WatchEvent
}

data class SendReport(val sent: Int, val total: Int, val routeDelivered: Boolean, val extrasFailed: Int)

/** Phone -> watch transport. Real impl (Wear Engine) comes in M5; `FakeWatchTransport` before that. */
interface WatchTransport {
    val state: StateFlow<LinkState>
    val incoming: Flow<WatchEvent>

    /** Send route messages in order (each JSON <= 900 bytes). */
    suspend fun send(messages: List<String>): SendReport

    /** Transient live message (pos/vp). Returns false (drops it) if the channel is busy. */
    fun sendLive(message: String): Boolean

    // Connection controls of the Watch tab (iOS HuaweiWatchLink). A transport without a real link keeps the defaults.

    /** Names of the paired watches; more than one: the user picks one with [selectWatch]. */
    val watches: StateFlow<List<String>> get() = NO_WATCHES
    /** The watch in use, when one was found. */
    val watchName: StateFlow<String?> get() = NO_NAME
    /** A connect started by the user is running (it may wait on Huawei Health's consent page). */
    val busy: StateFlow<Boolean> get() = NOT_BUSY
    /** Short connection log (permission, watch, error codes) for the Watch tab. */
    val log: StateFlow<List<String>> get() = NO_LOG
    /** Detailed lines for the connection log (app signature, Huawei apps, SDK errors). May block: call off the main thread. */
    fun details(): List<String> = emptyList()

    /** "Connect watch" button: asks Huawei Health for permission the first time, finds the watch, checks the watch app. */
    fun startConnect() {}
    fun cancelConnect() {}
    /** Uses the watch named [name] from now on and connects to it. */
    fun selectWatch(name: String) {}
    /** App in the foreground: keep checking the watch by itself (never opens Huawei Health). */
    fun setActive(on: Boolean) {}
}

private val NO_WATCHES = MutableStateFlow<List<String>>(emptyList())
private val NO_NAME = MutableStateFlow<String?>(null)
private val NOT_BUSY = MutableStateFlow(false)
private val NO_LOG = MutableStateFlow<List<String>>(emptyList())
