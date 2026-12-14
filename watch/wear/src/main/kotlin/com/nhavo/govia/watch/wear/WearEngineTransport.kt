package com.nhavo.govia.watch.wear

import com.nhavo.govia.watch.LinkState
import com.nhavo.govia.watch.SendReport
import com.nhavo.govia.watch.WatchEvent
import com.nhavo.govia.watch.WatchEvents
import com.nhavo.govia.watch.WatchTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Phone -> watch link over Huawei Wear Engine (port of iOS `HuaweiWatchLink`), written against [WearBridge]
 * so the logic is testable without the SDK. UNVERIFIED on a real watch until Huawei approves the Android app.
 */
class WearEngineTransport(
    private val bridge: WearBridge,
    private val config: WearConfig,
    private val scope: CoroutineScope,
    private val callTimeoutMs: Long = 8_000,
    private val pingWindowMs: Long = 10_000,
    private val pingStepMs: Long = 1_500,
    private val pacingMs: Long = 40,
) : WatchTransport {

    private val _state = MutableStateFlow<LinkState>(LinkState.NeedAuth)
    override val state: StateFlow<LinkState> = _state.asStateFlow()

    private val _incoming = MutableSharedFlow<WatchEvent>(extraBufferCapacity = 16)
    override val incoming: Flow<WatchEvent> = _incoming

    private val _log = MutableStateFlow<List<String>>(emptyList())
    /** Short connection log shown in the Watch tab. */
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private val sendLock = Mutex()
    private val connectLock = Mutex()
    private var fingerprint: String? = null
    private var receiverRegistered = false
    private val pending = arrayOfNulls<String>(3) // 0 cfg, 1 pos, 2 vp

    private fun note(s: String) { _log.value = (_log.value + s).takeLast(30) }

    private suspend fun <T> timed(onTimeout: T, block: suspend () -> T): T =
        withTimeoutOrNull(callTimeoutMs) { block() } ?: onTimeout

    /** auth -> find watch -> ping watch app (wait while it opens) -> register receiver. Safe to call repeatedly. */
    suspend fun connect(): LinkState = connectLock.withLock {
        if (!bridge.sdkAvailable) return fail(-1)
        if (config.missing.isNotEmpty()) {
            note("thiếu cấu hình: ${config.missing.joinToString()}")
            return fail(-2)
        }
        if (!timed(false) { bridge.isAuthorized() }) {
            val (ok, code) = timed(false to WearStatus.TIMEOUT) { bridge.authorize() }
            if (!ok) {
                note("quyền: ${WearStatus.describe(code, true)}")
                return if (WearStatus.isPermissionError(code) || code == 0) setState(LinkState.NeedAuth) else fail(code)
            }
        }
        val (name, fcode) = timed(null to WearStatus.TIMEOUT) { bridge.findWatch() }
        if (name == null) {
            note("tìm đồng hồ: ${WearStatus.describe(fcode, true)}")
            return if (fcode == 0 || fcode == 4 || fcode == 211) setState(LinkState.NoDevice) else fail(fcode)
        }
        note("đồng hồ: $name")
        val fp = fingerprint ?: config.fingerprintVariants.first().also { fingerprint = it }
        var waited = 0L
        var code: Int
        while (true) {
            code = timed(WearStatus.TIMEOUT) { bridge.pingWatchApp() }
            if (code != 201 || waited >= pingWindowMs) break
            delay(pingStepMs); waited += pingStepMs
        }
        if (code == 200) { note("chưa cài GoVia trên đồng hồ"); return fail(code) }
        // 201 after the window = app not open yet; 202/0/207 = fine. Sending works once the app opens.
        if (!receiverRegistered) {
            val rc = timed(WearStatus.TIMEOUT) {
                bridge.registerReceiver(fp) { text -> WatchEvents.parse(text)?.let { _incoming.tryEmit(it) } }
            }
            receiverRegistered = WearStatus.isOk(rc)
            note("nhận tin: ${if (receiverRegistered) "ok" else WearStatus.describe(rc, true)}")
        }
        return setState(LinkState.Connected)
    }

    private fun fail(code: Int): LinkState = setState(LinkState.Error(code, WearStatus.describe(code, true)))
    private fun setState(s: LinkState): LinkState { _state.value = s; return s }

    /** One message with a single retry. Returns the final code. */
    private suspend fun sendOne(text: String): Int {
        var fp = fingerprint ?: config.fingerprintVariants.first()
        var code = timed(WearStatus.TIMEOUT) { bridge.send(text, fp) }
        if (WearStatus.isOk(code)) return code
        if (WearStatus.isFingerprintError(code)) {
            for (v in config.fingerprintVariants.filter { it != fp }) {
                val c = timed(WearStatus.TIMEOUT) { bridge.send(text, v) }
                if (WearStatus.isOk(c)) { fingerprint = v; note("fingerprint ok"); return c }
                code = c
            }
        } else if (code == 16 || code == 17 || code == 4) {
            bridge.findWatch()
            fp = fingerprint ?: fp
            code = timed(WearStatus.TIMEOUT) { bridge.send(text, fp) }
        } else {
            delay(300)
            code = timed(WearStatus.TIMEOUT) { bridge.send(text, fp) }
        }
        return code
    }

    override suspend fun send(messages: List<String>): SendReport {
        if (messages.isEmpty()) return SendReport(0, 0, true, 0)
        if (_state.value !is LinkState.Connected && connect() !is LinkState.Connected) {
            return SendReport(0, messages.size, false, 0)
        }
        val coreCount = messages.indexOfFirst { it.startsWith("{\"t\":\"end\"") }.let { if (it < 0) messages.size else it + 1 }
        return sendLock.withLock {
            var sent = 0
            var coreOk = 0
            var extrasFailed = 0
            for ((i, m) in messages.withIndex()) {
                val code = sendOne(m)
                if (WearStatus.isOk(code)) {
                    sent++
                    if (i < coreCount) coreOk++
                } else {
                    note("gửi ${i + 1}/${messages.size}: ${WearStatus.describe(code, true)}")
                    if (i < coreCount) {
                        if (WearStatus.isPermissionError(code)) setState(LinkState.NeedAuth) else fail(code)
                        return@withLock SendReport(sent, messages.size, false, extrasFailed)
                    }
                    extrasFailed++
                }
                delay(pacingMs)
            }
            SendReport(sent, messages.size, coreOk == coreCount, extrasFailed)
        }.also { flushPending() }
    }

    /** cfg > pos > vp. A message that arrives while a send is running replaces a lower-or-equal pending one. */
    override fun sendLive(message: String): Boolean {
        if (_state.value !is LinkState.Connected) return false
        val kind = when {
            message.startsWith("{\"t\":\"cfg\"") -> 0
            message.startsWith("{\"t\":\"pos\"") -> 1
            else -> 2
        }
        if (!sendLock.tryLock()) {
            synchronized(pending) {
                if (kind == 2 && pending.any { it != null }) return false // vp never displaces anything
                pending[kind] = message
            }
            return true
        }
        scope.launch {
            try { sendOne(message) } finally { sendLock.unlock() }
            flushPending()
        }
        return true
    }

    private fun flushPending() {
        val m = synchronized(pending) {
            val i = pending.indexOfFirst { it != null }
            if (i < 0) return
            pending[i]!!.also { pending[i] = null }
        }
        if (sendLock.tryLock()) {
            scope.launch {
                try { sendOne(m) } finally { sendLock.unlock() }
                flushPending()
            }
        }
    }
}
