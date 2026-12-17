package com.nhavo.govia.android.watch

import android.app.Application
import android.content.Context
import com.nhavo.govia.android.L
import com.nhavo.govia.android.L10n
import com.nhavo.govia.android.nav.NavEngine
import com.nhavo.govia.android.nav.NavFix
import com.nhavo.govia.android.nav.NavPhase
import com.nhavo.govia.android.pro.ProStore
import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.MapFeatures
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.watchproto.Fix
import com.nhavo.govia.core.watchproto.LiveOptions
import com.nhavo.govia.core.watchproto.WatchConfig
import com.nhavo.govia.core.watchproto.WatchLive
import com.nhavo.govia.core.watchproto.WatchPacker
import com.nhavo.govia.core.watchproto.WatchRoute
import com.nhavo.govia.watch.WatchEvent
import com.nhavo.govia.watch.WatchTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.nhavo.govia.core.routing.RoadsService
import com.nhavo.govia.core.search.JavaHttpFetcher
import java.io.IOException
import kotlin.math.max

/**
 * Connects navigation to the watch: sends the route (settings + slim route + done) when guidance starts or
 * the route changes after a reroute, then streams `pos` / `vp` from every fix. The packing and the
 * off-route logic live in `core:watchproto` (golden-tested against iOS); this class only wires them,
 * in the order of iOS `NavModel`: prepare (pack + classify a reroute), send, then stream.
 */
class WatchSession private constructor(app: Application, private val engine: NavEngine) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val transport: WatchTransport = WatchTransports.create(app)
    val settings = WatchSettingsStore(app)
    private val live = WatchLive()
    private val pro = ProStore.get(app)
    private val roadsService = RoadsService(JavaHttpFetcher())
    /** Map detail of the last route; a reroute reuses it when the tile server is slow, so the new route is not delayed. */
    private var lastFeatures = MapFeatures()

    private var routeCounter = 0
    private var activeRouteId: String? = null
    private var sending = false
    /** A new route came while another send was running: sent as soon as that one ends (iOS `pendingSend`). */
    private var pendingSend = false
    private var beacon: Job? = null
    private val picturePrefs = app.getSharedPreferences("govia-watch-pictures", Context.MODE_PRIVATE)
    private val pictures = PicturePipeline(
        scope, transport, PictureRenderer(roadsService) { settings.prefs.value.config.roadDetail.value }, { settings.prefs.value.config }, { _watchRoute.value },
        { engine.state.value.route?.coordinates ?: emptyList() },
        { val n = picturePrefs.getInt("number", 0) + 1; picturePrefs.edit().putInt("number", n).apply(); n },
        { note(it) },
    )

    private val _status = MutableStateFlow<String?>(null)
    /** Last result of a send, for the Watch tab. */
    val status: StateFlow<String?> = _status.asStateFlow()
    private val _log = MutableStateFlow<List<String>>(emptyList())
    /** Last 40 link messages with time, for the Watch tab "Connection log". */
    val log: StateFlow<List<String>> = _log.asStateFlow()
    private fun note(text: String) {
        _status.value = text
        val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        _log.value = (listOf("$t  $text") + _log.value).take(40)
    }
    private val _isSending = MutableStateFlow(false)
    val isSending: StateFlow<Boolean> = _isSending.asStateFlow()
    private val _watchRoute = MutableStateFlow<WatchRoute?>(null)
    /** The last route packed for the watch, for the preview in the Watch tab. */
    val watchRoute: StateFlow<WatchRoute?> = _watchRoute.asStateFlow()

    init {
        scope.launch {
            engine.state.map { Triple(it.phase, it.route?.id, it.arrived) }.distinctUntilChanged().collect { (phase, id, arrived) ->
                val route = engine.state.value.route
                if (phase == NavPhase.NAVIGATING && !arrived && route != null && id != activeRouteId) {
                    sendRoute(route, isReroute = engine.state.value.rerouted)
                } else if (phase != NavPhase.NAVIGATING || arrived) {
                    endTrip(); activeRouteId = null
                }
            }
        }
        scope.launch {
            // A reroute found nothing: the watch goes back from "searching" to "way back to the route".
            engine.state.map { it.rerouteFailures }.distinctUntilChanged().collect { if (it > 0) live.rerouteFailed() }
        }
        scope.launch { engine.fix.collect { it?.let(::onFix) } }
        scope.launch { transport.incoming.collect(::onEvent) }
        scope.launch { settings.prefs.collect { live.options = liveOptions(it) } }
        scope.launch {
            // iOS `syncWatchSettingsNow` after each change in Settings: the watch shows it at once (a short pause groups
            // quick changes, like dragging through options).
            settings.prefs.drop(1).collectLatest { delay(300); syncSettingsNow() }
        }
        scope.launch {
            // Pictures drawn with other settings are no longer valid.
            settings.prefs.map { listOf(it.config.hdStyle, it.config.zoom, it.config.wristOffsetDeg, it.config.watchShape, it.config.viewMode, it.config.roadDetail) }
                .distinctUntilChanged().collect { pictures.reset() }
        }
    }

    private fun liveOptions(p: WatchPrefs) = LiveOptions(
        showSpeedLimit = p.showSpeedLimit, mapMode = p.config.mapMode, roadDetail = p.config.roadDetail.value,
        showStreetNames = p.showStreetNames, showBlocks = p.config.showBlocks, showAlerts = p.config.showAlerts,
        noViewport = p.config.textOnly || p.config.bigPictureMode,
    )

    /** Navigation state, for the Watch tab. */
    fun engineState() = engine.state

    /** iOS `syncWatchSettingsNow`: sends the settings message at once (language change), then refreshes the live view. */
    fun syncSettingsNow() {
        if (transport.state.value != com.nhavo.govia.watch.LinkState.Connected || sending) return
        scope.launch {
            val cfg = WatchConfig.withPlatform(settings.prefs.value.config.message(L10n.code))
            transport.sendLive(cfg)
            settings.markSynced()
            if (live.active) engine.fix.value?.let { onFix(it, force = true) }
        }
    }

    /** "Send again" button of the Watch tab. */
    fun resend() {
        val route = engine.state.value.route ?: return
        if (engine.state.value.phase == NavPhase.NAVIGATING) scope.launch { sendRoute(route, isReroute = false, newRoute = false) }
    }

    /**
     * iOS `prepare` + `sendToWatch`: packs the route with the map around it, updates the off-route state
     * for a [newRoute] (not for "send again"), sends it.
     */
    private suspend fun sendRoute(route: RouteResult, isReroute: Boolean, newRoute: Boolean = true) {
        if (sending) {
            if (newRoute) pendingSend = true
            return
        }
        sending = true   // held from the start (also while the map loads) so two sends never overlap
        _isSending.value = true
        try {
            sendRouteLocked(route, isReroute, newRoute)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            note(L("Gửi sang đồng hồ bị lỗi: ${e.message}", "Sending to the watch failed: ${e.message}"))
        } finally {
            sending = false
            _isSending.value = false
        }
        if (pendingSend) {
            pendingSend = false
            val s = engine.state.value
            val next = s.route
            if (s.phase == NavPhase.NAVIGATING && !s.arrived && next != null && next.id != activeRouteId) {
                sendRoute(next, isReroute = s.rerouted)
            }
        }
    }

    private suspend fun sendRouteLocked(route: RouteResult, isReroute: Boolean, newRoute: Boolean = true) {
        val nav = engine.state.value
        val prefs = settings.prefs.value
        val features = loadFeatures(route, quick = isReroute)
        val built = WatchPacker.build(route, features) ?: return
        var wr: WatchRoute = built.copy(
            destinationName = nav.destination?.name.orEmpty(), mode = nav.mode.raw, wristOffsetDeg = prefs.config.wristOffsetDeg,
        )
        if (wr.speeds.isEmpty() && features.roads.isNotEmpty()) {
            wr = wr.copy(speeds = WatchPacker.inferredSpeedLimits(wr.route, features.roads, wr.origin))
        }
        engine.hudWatchRoute = wr
        _watchRoute.value = wr
        engine.hudPlaces = features.places.filter { it.kind in setOf("m", "s", "h", "p", "a") }
        scope.launch {   // traffic lights and cameras arrive later, like iOS: they only feed the HUD alerts
            val signals = runCatching { roadsService.trafficSignals(route.coordinates) }.getOrDefault(emptyList())
            if (signals.isNotEmpty() && engine.state.value.route?.id == route.id) engine.hudSignals = signals
        }
        if (newRoute) pictures.reset()
        if (newRoute) live.routePrepared(route.coordinates, wr, features, isReroute, System.currentTimeMillis())
        // iOS: the route is prepared (phone HUD, preview) for everyone; sending it to the watch needs Pro or the trial.
        if (!pro.hasProAccess) {
            if (transport.state.value == com.nhavo.govia.watch.LinkState.Connected) pro.showPaywall()   // phone-only users are not nagged
            note(L("Cần GoVia Pro (hoặc dùng thử) để gửi lộ trình sang đồng hồ.", "GoVia Pro (or the free trial) is needed to send routes to the watch."))
            return
        }
        routeCounter += 1
        val id = routeCounter
        val cfg = WatchConfig.withPlatform(prefs.config.message(L10n.code))
        val messages = listOf(cfg) + WatchPacker.slimMessages(wr, id, prefs.config.roadDetail.value, lineOnly = prefs.config.textOnly || prefs.config.bigPictureMode) + WatchPacker.doneMessage(id)
        val bytes = messages.sumOf { it.toByteArray().size }
        run {
            val report = transport.send(messages)
            if (report.sent > 0) settings.markSynced()
            activeRouteId = route.id
            if (report.routeDelivered) {
                live.start(wr, id)
                startBeacon()
                val kb = max(1, bytes / 1024)
                note(L(
                    "Đã chuyển lộ trình sang đồng hồ (${messages.size} gói, $kb KB).",
                    "Route delivered to the watch (${messages.size} packets, $kb KB).",
                ))
                delay(600)   // let the watch open its navigation page before the live stream starts
                engine.fix.value?.let { onFix(it, force = true) }
            } else {
                note(L("Chưa gửi được sang đồng hồ.", "Could not send to the watch."))
            }
        }
    }

    /** Roads, water and names for the watch map. A rider waiting off route gets at most 1.8 s of waiting (iOS `featuresQuickly`). */
    private suspend fun loadFeatures(route: RouteResult, quick: Boolean): MapFeatures {
        note(L("Đang tải bản đồ cho đồng hồ...", "Loading the watch map..."))
        val found = try {
            withTimeoutOrNull(if (quick) 1_800L else 15_000L) { roadsService.features(route.coordinates) }
        } catch (e: IOException) {
            null
        }
        if (found != null && found.roads.isNotEmpty()) { lastFeatures = found; return found }
        return if (quick) lastFeatures else found ?: MapFeatures()
    }

    /** iOS live beacon: re-sends the last fix every 0.55 s, so `pos` keeps flowing between GPS fixes. */
    private fun startBeacon() {
        beacon?.cancel()
        beacon = scope.launch {
            var seen: NavFix? = null
            var seenAt = System.currentTimeMillis()
            while (live.active) {
                delay(550)
                val f = engine.fix.value ?: continue
                if (f !== seen) { seen = f; seenAt = System.currentTimeMillis() }
                // iOS `standingIfStale`: a fix GPS has not renewed for 2.5 s means standing, so it goes with speed 0
                // (with the old speed the watch kept gliding ahead and then jumped back).
                val stale = f.speed > 0 && System.currentTimeMillis() - seenAt > 2_500
                onFix(if (stale) f.copy(speed = 0.0) else f)
            }
        }
    }

    private fun endTrip() {
        beacon?.cancel(); beacon = null
        pictures.reset()
        live.stop()
    }

    private fun onFix(fix: NavFix, force: Boolean = false) {
        if (!live.active || (sending && !force)) return
        val now = System.currentTimeMillis()
        val s = engine.state.value
        val out = live.onFix(
            Fix(fix.lat, fix.lon, fix.accuracy, fix.bearing ?: -1.0, fix.speed, now / 1000.0),
            now, canReroute = !s.rerouting && s.destination != null, force = force,
        )
        out.packets.forEach { transport.sendLive(it) }
        if (settings.prefs.value.config.bigPictureMode) {
            val heading = if (fix.speed * 3.6 >= 7 && fix.bearing != null && fix.bearing >= 0) fix.bearing else (live.lockedHeadingDeg?.toDouble() ?: 0.0)
            pictures.onFix(LatLon(fix.lat, fix.lon), live.lastTraveledM?.toDouble(), max(0.0, fix.speed), heading)
        }
        if (out.reroute && !engine.requestReroute(NavFix(fix.lat, fix.lon, out.rerouteHeading, fix.accuracy, fix.speed))) {
            live.rerouteFailed()
        }
    }

    private fun onEvent(e: WatchEvent) {
        when (e) {
            is WatchEvent.Ack -> note(L("Đồng hồ đã nhận lộ trình.", "The watch received the route."))
            is WatchEvent.Started -> {
                note(L("Đồng hồ đang dẫn đường.", "The watch is navigating."))
                live.resetViewport()
                engine.fix.value?.let { onFix(it, force = true) }
            }
            is WatchEvent.Reroute -> {
                // A reroute asked on an older route than the last one sent is stale (iOS RerouteGate).
                val onRoute = e.id
                if (onRoute != null && onRoute < routeCounter) return
                if (engine.requestReroute(NavFix(e.lat, e.lon, e.heading, 10.0))) {
                    live.watchRerouteRequested(LatLon(e.lat, e.lon))
                }
            }
            is WatchEvent.PictureReady -> {
                pictures.onReady(e.held, e.version)
                engine.fix.value?.let { onFix(it, force = true) }
            }
            is WatchEvent.PictureReport -> pictures.onReport(e.id, e.state, e.missing, e.version)
            is WatchEvent.Redraw -> {
                if (!settings.prefs.value.config.bigPictureMode) return
                pictures.redraw()
                engine.fix.value?.let { onFix(it, force = true) }
            }
            is WatchEvent.Look -> {
                val onRoute = e.id
                if (onRoute != null && onRoute < routeCounter) return
                live.look(e.x, e.y)?.let { transport.sendLive(it) }
                if (e.x == null) engine.fix.value?.let { onFix(it, force = true) }
            }
            is WatchEvent.Arrived -> {
                note(L("Đồng hồ báo đã đến nơi.", "The watch reports arrival."))
                endTrip()
            }
            is WatchEvent.Ended -> {
                note(L("Đồng hồ đã kết thúc dẫn đường.", "The watch ended navigation."))
                endTrip()
            }
        }
    }

    companion object {
        @Volatile private var instance: WatchSession? = null
        fun get(context: Context): WatchSession = instance ?: synchronized(this) {
            val app = context.applicationContext as Application
            instance ?: WatchSession(app, NavEngine.get(app)).also { instance = it }
        }
    }
}
