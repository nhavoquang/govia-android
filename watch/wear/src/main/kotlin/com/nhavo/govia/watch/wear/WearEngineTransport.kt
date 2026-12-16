package com.nhavo.govia.watch.wear

import com.nhavo.govia.watch.LinkState
import com.nhavo.govia.watch.SendReport
import com.nhavo.govia.watch.WatchEvent
import com.nhavo.govia.watch.WatchEvents
import com.nhavo.govia.watch.WatchTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
    /** authorize() waits for the user to read and accept Huawei Health's consent page, so it gets its own limit. */
    private val authorizeTimeoutMs: Long = 120_000,
    private val pingWindowMs: Long = 10_000,
    private val pingStepMs: Long = 1_500,
    private val pacingMs: Long = 40,
    /** Background check while the app is open: how often when connected / when not. */
    private val keepConnectedMs: Long = 15_000,
    private val lookAgainMs: Long = 4_000,
    /**
     * The watch app listens to one phone at a time (iPhone first, then each Android key in turn, about every 4.5 s,
     * until one sends). Until it reaches this phone a send says 206/201: keep trying the first message this long.
     */
    private val peerWaitMs: Long = 20_000,
    private val peerStepMs: Long = 1_500,
) : WatchTransport {

    private val _state = MutableStateFlow<LinkState>(LinkState.NeedAuth)
    override val state: StateFlow<LinkState> = _state.asStateFlow()

    private val _incoming = MutableSharedFlow<WatchEvent>(extraBufferCapacity = 16)
    override val incoming: Flow<WatchEvent> = _incoming

    private val _log = MutableStateFlow<List<String>>(emptyList())
    /** Short connection log shown in the Watch tab. */
    override val log: StateFlow<List<String>> = _log.asStateFlow()

    private val _watches = MutableStateFlow<List<String>>(emptyList())
    override val watches: StateFlow<List<String>> = _watches.asStateFlow()
    private val _watchName = MutableStateFlow<String?>(null)
    override val watchName: StateFlow<String?> = _watchName.asStateFlow()
    private val _busy = MutableStateFlow(false)
    override val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val sendLock = Mutex()
    private val connectLock = Mutex()
    @Volatile private var fingerprint: String? = null
    @Volatile private var receiverRegistered = false
    /** Fingerprint variant the (single) receiver is registered with. */
    @Volatile private var receiverFingerprint: String? = null
    @Volatile private var reregisterQueued = false
    /** A connect that may open Huawei Health is running (others join it instead of opening it again). */
    private val interactiveRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    private var connectJob: Job? = null
    private var keeper: Job? = null
    private val pending = arrayOfNulls<String>(4) // 0 cfg, 1 ask (2D HD picture check), 2 pos, 3 vp

    private fun note(s: String) { _log.value = (_log.value + s).takeLast(100) }

    override fun details(): List<String> = bridge.details()

    private suspend fun <T> timed(onTimeout: T, limitMs: Long = callTimeoutMs, block: suspend () -> T): T =
        withTimeoutOrNull(limitMs) { block() } ?: onTimeout

    /**
     * auth -> find watch -> ping watch app (wait while it opens) -> register receiver. Safe to call repeatedly.
     * A call made while another connect is running (it may wait up to [authorizeTimeoutMs] on the consent page)
     * waits for that one and returns its result instead of opening the consent page a second time.
     */
    suspend fun connect(): LinkState {
        if (!interactiveRunning.compareAndSet(false, true)) return connectLock.withLock { _state.value }
        _busy.value = true
        try {
            return connectLock.withLock { connectLocked(interactive = true) }
        } finally {
            interactiveRunning.set(false)
            _busy.value = false
        }
    }

    override fun startConnect() {
        if (interactiveRunning.get()) return
        connectJob = scope.launch { connect() }
    }

    override fun cancelConnect() {
        connectJob?.cancel()
        connectJob = null
        note("đã hủy kết nối")
    }

    override fun selectWatch(name: String) {
        bridge.setPreferredWatch(name)
        _watchName.value = name
        receiverRegistered = false // the receiver belongs to the old watch
        receiverFingerprint = null
        connectJob?.cancel()
        connectJob = scope.launch { connect() }
    }

    /**
     * iOS `setActive`: while the app is open, looks for the watch by itself (every [lookAgainMs] while it is not there,
     * every [keepConnectedMs] once connected). Never opens Huawei Health: only [startConnect] or a send does that.
     */
    override fun setActive(on: Boolean) {
        if (!on) { keeper?.cancel(); keeper = null; return }
        if (keeper?.isActive == true) return
        keeper = scope.launch {
            while (true) {
                checkQuietly()
                delay(if (_state.value is LinkState.Connected) keepConnectedMs else lookAgainMs)
            }
        }
    }

    /** One background check; skipped while a connect or a send is running, so the link stays one call at a time. */
    internal suspend fun checkQuietly() {
        if (!connectLock.tryLock()) return
        try {
            if (!sendLock.tryLock()) return
            try { connectLocked(interactive = false) } finally { sendLock.unlock() }
        } finally {
            connectLock.unlock()
        }
        flushPending()
    }

    private suspend fun connectLocked(interactive: Boolean): LinkState {
        if (!bridge.sdkAvailable) return fail(-1)
        if (config.missing.isNotEmpty()) {
            if (interactive || _state.value !is LinkState.Error) note("thiếu cấu hình: ${config.missing.joinToString()}")
            return fail(-2)
        }
        if (!timed(false) { bridge.isAuthorized() }) {
            if (!interactive) return setState(LinkState.NeedAuth)
            val (ok, code) = timed(false to WearStatus.TIMEOUT, authorizeTimeoutMs) { bridge.authorize() }
            if (!ok) {
                note("quyền: ${WearStatus.describe(code, true)} (mã $code)")
                return if (WearStatus.isPermissionError(code) || code == 0) setState(LinkState.NeedAuth) else fail(code)
            }
        }
        val before = _state.value
        val (name, fcode) = timed(null to WearStatus.TIMEOUT) { bridge.findWatch() }
        _watches.value = bridge.watchNames()
        if (name == null) {
            _watchName.value = null
            if (interactive || before !is LinkState.NoDevice) note("tìm đồng hồ: ${WearStatus.describe(fcode, true)} (mã $fcode)")
            return if (fcode == 0 || fcode == 4 || fcode == 211) setState(LinkState.NoDevice) else fail(fcode)
        }
        val newWatch = _watchName.value != name
        if (newWatch) { receiverRegistered = false; receiverFingerprint = null }
        _watchName.value = name
        if (interactive || newWatch) note("đồng hồ: $name")
        val fp = fingerprint ?: config.fingerprintVariants.first().also { fingerprint = it }
        var waited = 0L
        var code: Int
        while (true) {
            code = timed(WearStatus.TIMEOUT) { bridge.pingWatchApp() }
            if (code != 201 || waited >= pingWindowMs || !interactive) break
            delay(pingStepMs); waited += pingStepMs
        }
        if (code == 200) {
            if (interactive || (before as? LinkState.Error)?.code != 200) note("chưa cài GoVia trên đồng hồ")
            return fail(code)
        }
        if (!interactive && !WearStatus.isOk(code) && code != 201 && code != 202) {
            // The watch went away or does not answer: say so once, try again on the next check.
            if (before is LinkState.Connected) note("đồng hồ: ${WearStatus.describe(code, true)} (mã $code)")
            return if (WearStatus.isPermissionError(code)) setState(LinkState.NeedAuth) else fail(code)
        }
        // 201 after the window = app not open yet; 202/0/207 = fine. Sending works once the app opens.
        if (!receiverRegistered) {
            val rc = timed(WearStatus.TIMEOUT) {
                bridge.registerReceiver(fp) { text -> WatchEvents.parse(text)?.let { _incoming.tryEmit(it) } }
            }
            receiverRegistered = WearStatus.isOk(rc)
            receiverFingerprint = if (receiverRegistered) fp else null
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
                if (WearStatus.isOk(c)) { fingerprint = v; note("fingerprint ok"); queueReregister(); return c }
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

    /**
     * The receiver was registered with another fingerprint variant than the one that works: register it again,
     * once, in the background. It takes [sendLock] so it never runs while a bridge send is in flight, and its
     * result never changes a send's result. The bridge replaces the old receiver, so only one stays active.
     */
    private fun queueReregister() {
        if (!receiverRegistered || receiverFingerprint == fingerprint || reregisterQueued) return
        reregisterQueued = true
        scope.launch {
            try {
                sendLock.withLock {
                    val fp = fingerprint ?: return@withLock
                    if (fp == receiverFingerprint) return@withLock
                    val rc = timed(WearStatus.TIMEOUT) {
                        bridge.registerReceiver(fp) { text -> WatchEvents.parse(text)?.let { _incoming.tryEmit(it) } }
                    }
                    receiverRegistered = WearStatus.isOk(rc)
                    receiverFingerprint = if (receiverRegistered) fp else null
                    note("nhận tin (fingerprint mới): ${if (receiverRegistered) "ok" else WearStatus.describe(rc, true)}")
                }
            } finally {
                reregisterQueued = false
            }
            flushPending()
        }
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
                var code = sendOne(m)
                if (i == 0 && (code == 206 || code == 201)) code = waitForWatchToListen(m, code)
                if (WearStatus.isOk(code)) {
                    sent++
                    if (i < coreCount) coreOk++
                } else {
                    note("gửi ${i + 1}/${messages.size}: ${WearStatus.describe(code, true)} (mã $code)")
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

    /** Repeats the first message while the watch app still listens to another phone (see [peerWaitMs]). */
    private suspend fun waitForWatchToListen(message: String, first: Int): Int {
        note("chờ GoVia trên đồng hồ nhận điện thoại này (giữ GoVia mở ở màn hình chính)...")
        var code = first
        var waited = 0L
        while ((code == 206 || code == 201) && waited < peerWaitMs) {
            delay(peerStepMs); waited += peerStepMs
            code = sendOne(message)
        }
        if (WearStatus.isOk(code)) note("đồng hồ đã nhận sau ${waited / 1000} s")
        return code
    }

    /**
     * cfg > ask > pos > vp. A message that arrives while a send is running replaces a lower-or-equal pending one.
     * `ask` (is picture N there?) must not be dropped: without the answer the phone takes silence for "fast mode" and
     * never sends the missing pieces again.
     */
    override fun sendLive(message: String): Boolean {
        if (_state.value !is LinkState.Connected) return false
        val kind = when {
            message.startsWith("{\"t\":\"cfg\"") -> 0
            message.startsWith("{\"t\":\"ask\"") -> 1
            message.startsWith("{\"t\":\"pos\"") -> 2
            else -> 3
        }
        if (!sendLock.tryLock()) {
            synchronized(pending) {
                if (kind == 3 && pending.any { it != null }) return false // vp never displaces anything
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
