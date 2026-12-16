package com.nhavo.govia.android.nav

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import com.nhavo.govia.android.L
import com.nhavo.govia.android.L10n
import com.nhavo.govia.android.Prefs
import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.Place
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.model.RouteTurn
import com.nhavo.govia.core.model.TravelMode
import com.nhavo.govia.core.nav.GuidanceTracker
import com.nhavo.govia.core.nav.PhoneHud
import com.nhavo.govia.core.nav.RerouteGate
import com.nhavo.govia.core.nav.UpcomingRoadAlert
import com.nhavo.govia.core.model.MapPlace
import com.nhavo.govia.core.model.MapSignal
import com.nhavo.govia.core.watchproto.WatchRoute
import com.nhavo.govia.core.nav.RouteSimulator
import com.nhavo.govia.core.nav.VoicePrompts
import com.nhavo.govia.core.watchproto.Fix
import com.nhavo.govia.core.routing.RoutingException
import com.nhavo.govia.core.routing.RoutingService
import com.nhavo.govia.core.routing.ValhallaRouter
import com.nhavo.govia.android.offline.ValhallaEngine
import com.nhavo.govia.core.search.JavaHttpFetcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException

enum class NavPhase { IDLE, ROUTING, CHOOSING, NAVIGATING }

/** Where the rider is (real GPS or the simulator). [bearing] is null when not moving. */
data class NavFix(val lat: Double, val lon: Double, val bearing: Double?, val accuracy: Double, val speed: Double = -1.0)

data class NavState(
    val phase: NavPhase = NavPhase.IDLE,
    val destination: Place? = null,
    val mode: TravelMode = TravelMode.MOTO,
    val routes: List<RouteResult> = emptyList(),
    val selected: Int = 0,
    val error: String? = null,
    val rerouting: Boolean = false,
    /** The current [routes] came from a reroute mid-trip (not from planning). */
    val rerouted: Boolean = false,
    /** Counts reroutes that found no route, so the watch stream can step back from "searching". */
    val rerouteFailures: Int = 0,
    val arrived: Boolean = false,
    val muted: Boolean = false,
    val remainingMeters: Double = 0.0,
    val remainingSeconds: Double = 0.0,
    val nextTurn: RouteTurn? = null,
    val metersToTurn: Double? = null,
    val simulating: Boolean = false,
    val simSpeedKmh: Double = 40.0,
    /** Simulator progress for its panel (iOS `simDist` / `totalDist` / `offRouteActive`). */
    val simDistM: Int = 0,
    val simTotalM: Int = 0,
    val simOffRoute: Boolean = false,
    /** Settings switch "Route Simulator (Test)": shows the Simulate button. */
    val simEnabled: Boolean = false,
    /** Phone HUD numbers (iOS `NavModel.updatePhoneHud`). */
    val speedKmh: Int = 0,
    val speedLimit: Int = 0,
    val alert: UpcomingRoadAlert? = null,
) {
    val route: RouteResult? get() = routes.getOrNull(selected)
}

/**
 * Plans routes and runs turn-by-turn guidance (the phone side of iOS `NavModel`). One instance for the
 * whole app so the foreground service and the UI share it. The logic is in `core:nav` and `core:routing`
 * (JVM-tested); this class only connects it to GPS, speech and notifications.
 */
class NavEngine private constructor(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = Prefs(app)
    /** Offline Valhalla first when a region is downloaded (like iOS), else OSRM. */
    private val router = RoutingService(
        JavaHttpFetcher(), offline = ValhallaRouter(ValhallaEngine.get(app)) { L10n.vietnamese },
        vietnamese = { L10n.vietnamese },
    )
    private val speaker = Speaker(app)
    private val voice = VoicePrompts()
    private val gate = RerouteGate()
    private val hud = PhoneHud()

    /** Map extras for the HUD alerts; set by the watch session once the roads are loaded. */
    @Volatile var hudWatchRoute: WatchRoute? = null
    @Volatile var hudPlaces: List<MapPlace> = emptyList()
    @Volatile var hudSignals: List<MapSignal> = emptyList()

    private var tracker: GuidanceTracker? = null
    private var sim: RouteSimulator? = null
    private var simJob: Job? = null
    private var planJob: Job? = null
    private var locationListening = false

    private val _state = MutableStateFlow(
        NavState(
            mode = TravelMode.entries.firstOrNull { it.raw == prefs.travelMode } ?: TravelMode.MOTO,
            muted = prefs.voiceMuted,
            simEnabled = prefs.routeSimEnabled,
        ),
    )
    val state: StateFlow<NavState> = _state.asStateFlow()

    private val _fix = MutableStateFlow<NavFix?>(null)
    val fix: StateFlow<NavFix?> = _fix.asStateFlow()

    init { speaker.muted = prefs.voiceMuted }

    private val vi: Boolean get() = L10n.vietnamese

    // MARK: Planning

    /** Asks OSRM for up to three routes from [from] to [place]. */
    fun plan(place: Place, from: LatLon, mode: TravelMode) {
        stopNavigation()
        prefs.travelMode = mode.raw
        _state.value = _state.value.copy(
            phase = NavPhase.ROUTING, destination = place, mode = mode, routes = emptyList(), selected = 0,
            error = null, arrived = false, simulating = false, rerouted = false,
        )
        planJob?.cancel()
        planJob = scope.launch {
            try {
                val found = router.routes(from, LatLon(place.lat, place.lon), mode).map { RoutingService.joined(it, from) }
                _state.value = _state.value.copy(phase = NavPhase.CHOOSING, routes = found, selected = 0)
            } catch (e: RoutingException.NoRoute) {
                fail(L("Không tìm thấy đường đi tới đây.", "No route to this place."))
            } catch (e: RoutingException) {
                fail(L("Máy chủ chỉ đường đang lỗi, thử lại sau.", "The routing server has a problem, try again later."))
            } catch (e: IOException) {
                fail(L("Không kết nối được máy chủ chỉ đường. Kiểm tra mạng.", "Could not reach the routing server. Check your connection."))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(L("Có lỗi khi tìm đường, thử lại.", "Something went wrong finding the route, try again."))
            }
        }
    }

    private fun fail(message: String) {
        _state.value = _state.value.copy(phase = NavPhase.IDLE, error = message)
    }

    fun dismissError() { _state.value = _state.value.copy(error = null) }

    fun selectRoute(index: Int) {
        if (index in _state.value.routes.indices) _state.value = _state.value.copy(selected = index)
    }

    /** Back to the map: cancels planning, choosing or navigating. */
    fun cancel() {
        planJob?.cancel()
        stopNavigation()
        _state.value = _state.value.copy(
            phase = NavPhase.IDLE, routes = emptyList(), selected = 0, destination = null, error = null, rerouted = false,
            arrived = false, rerouting = false, simulating = false, nextTurn = null, metersToTurn = null,
        )
    }

    // MARK: Navigating

    /** Starts guidance on the selected route; [simulate] drives a fake GPS along it (no location permission needed). */
    fun start(simulate: Boolean) {
        val route = _state.value.route ?: return
        if (!simulate && !hasLocationPermission()) {
            // Only "approximate location" was allowed: GPS guidance cannot work with it.
            fail(L(
                "Cần quyền vị trí chính xác để dẫn đường. Bật trong Cài đặt của ứng dụng.",
                "Precise location is needed for guidance. Turn it on in the app settings.",
            ))
            return
        }
        stopNavigation()
        begin(route)
        _state.value = _state.value.copy(phase = NavPhase.NAVIGATING, arrived = false, simulating = simulate)
        if (simulate) startSimulator(route) else startLocation()
        if (hasLocationPermission()) startService()
        publish(null)
    }

    private fun begin(route: RouteResult) {
        tracker = GuidanceTracker(route)
        voice.reset()
        _fix.value = null
    }

    private fun stopNavigation() {
        hud.clear()
        hudWatchRoute = null; hudPlaces = emptyList(); hudSignals = emptyList()
        simJob?.cancel(); simJob = null
        sim = null
        stopLocation()
        speaker.stop()
        tracker = null
        _fix.value = null
        app.stopService(Intent(app, NavService::class.java))
        NavNotifications.cancel(app)
    }

    /** Settings "Default vehicle" (iOS sets `nav.mode`). */
    fun setDefaultMode(mode: TravelMode) {
        prefs.travelMode = mode.raw
        _state.value = _state.value.copy(mode = mode)
    }

    fun setSimEnabled(on: Boolean) {
        prefs.routeSimEnabled = on
        _state.value = _state.value.copy(simEnabled = on)
    }

    fun toggleMute() {
        val muted = !_state.value.muted
        prefs.voiceMuted = muted
        speaker.muted = muted
        if (muted) speaker.stop()
        _state.value = _state.value.copy(muted = muted)
    }

    // MARK: Fixes

    private fun onFix(fix: NavFix) {
        val t = tracker ?: return
        val s = _state.value
        val dest = s.destination ?: return
        _fix.value = fix
        val events = t.update(LatLon(fix.lat, fix.lon), fix.accuracy)
        hud.update(
            Fix(fix.lat, fix.lon, fix.accuracy, fix.bearing ?: -1.0, fix.speed, System.currentTimeMillis() / 1000.0),
            t.route, hudWatchRoute, hudSignals, hudPlaces, vi,
        )
        val turns = t.route.turns
        val now = System.currentTimeMillis()
        for (e in events) {
            val (title, body) = t.text(e, dest.name, vi)
            NavNotifications.update(app, title, body)
            when (e) {
                GuidanceTracker.Event.OffRoute -> {
                    voice.offRoute(now, vi)?.let { speaker.speak(it, vi) }
                    // iOS guidance.onReroute keeps the heading only when moving (> 1 m/s).
                    reroute(if (fix.speed > 1) fix else fix.copy(bearing = null))
                }
                GuidanceTracker.Event.Arrived -> {
                    if (turns.isNotEmpty()) voice.update(turns.lastIndex, turns.last(), 0.0, vi)?.let { speaker.speak(it, vi) }
                    finishArrival()
                }
                else -> {}
            }
        }
        if (_state.value.arrived) return
        t.nextTurn?.let { i ->
            t.metersToNextTurn?.let { d -> voice.update(i, turns[i], d, vi)?.let { speaker.speak(it, vi) } }
        }
        publish(t)
    }

    private fun finishArrival() {
        simJob?.cancel(); simJob = null
        stopLocation()
        app.stopService(Intent(app, NavService::class.java))
        NavNotifications.cancel(app)
        _state.value = _state.value.copy(arrived = true, remainingMeters = 0.0, remainingSeconds = 0.0, nextTurn = null, metersToTurn = null)
    }

    private fun publish(t: GuidanceTracker?) {
        val tr = t ?: tracker
        val s = _state.value
        val route = s.route ?: return
        if (tr == null) return
        val remaining = tr.remainingMeters
        val share = if (tr.totalMeters > 0) remaining / tr.totalMeters else 0.0
        _state.value = s.copy(
            remainingMeters = remaining,
            remainingSeconds = route.duration * share,
            nextTurn = tr.nextTurn?.let { route.turns.getOrNull(it) },
            metersToTurn = tr.metersToNextTurn,
            speedKmh = hud.currentSpeedKmh,
            speedLimit = hud.currentSpeedLimit,
            alert = hud.upcomingAlert,
        )
    }

    /** Off route: ask OSRM for a new route from here, continuing in the direction we are heading. */
    private fun reroute(fix: NavFix): Boolean {
        val s = _state.value
        val dest = s.destination ?: return false
        if (!gate.shouldStart(null, 0, s.rerouting, System.currentTimeMillis())) return false
        _state.value = s.copy(rerouting = true)
        planJob?.cancel()
        planJob = scope.launch {
            try {
                // Like the first route: a straight piece from the rider to where the router began it.
                val r = RoutingService.joined(router.route(LatLon(fix.lat, fix.lon), LatLon(dest.lat, dest.lon), s.mode, fix.bearing), LatLon(fix.lat, fix.lon))
                _state.value = _state.value.copy(routes = listOf(r), selected = 0, rerouted = true)
                begin(r)
                sim?.let { old -> sim = RouteSimulator().also { it.configure(r); it.speedKmh = old.speedKmh } }
                _fix.value = fix
            } catch (e: RoutingException) {
                tracker?.rearmOffRoute()
                _state.value = _state.value.copy(rerouteFailures = _state.value.rerouteFailures + 1)
            } catch (e: IOException) {
                tracker?.rearmOffRoute()
                _state.value = _state.value.copy(rerouteFailures = _state.value.rerouteFailures + 1)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                tracker?.rearmOffRoute()
                _state.value = _state.value.copy(rerouteFailures = _state.value.rerouteFailures + 1)
            } finally {
                _state.value = _state.value.copy(rerouting = false)
                publish(null)
            }
        }
        return true
    }

    /**
     * The watch (or the live stream) says we left the route: calculate a new one from there.
     * Returns false when no reroute starts (not navigating, or one started moments ago).
     */
    fun requestReroute(fix: NavFix): Boolean =
        _state.value.phase == NavPhase.NAVIGATING && !_state.value.arrived && reroute(fix)

    // MARK: Real GPS

    fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Last position known to the phone (to start planning from), or null. */
    @SuppressLint("MissingPermission")
    fun lastKnown(): LatLon? {
        if (!hasLocationPermission()) return null
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val best = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time } ?: return null
        return LatLon(best.latitude, best.longitude)
    }

    private val listener = object : LocationListenerCompat {
        private var lastGpsAt = 0L

        override fun onLocationChanged(location: Location) {
            // A coarse network fix is ignored while GPS is delivering (it would make the position jump).
            if (location.provider == LocationManager.GPS_PROVIDER) lastGpsAt = System.currentTimeMillis()
            else if (System.currentTimeMillis() - lastGpsAt < 5_000L) return
            val moving = location.hasBearing() && location.hasSpeed() && location.speed > 1.0f
            onFix(
                NavFix(
                    location.latitude, location.longitude,
                    if (moving) location.bearing.toDouble() else null,
                    if (location.hasAccuracy()) location.accuracy.toDouble() else 10.0,
                    if (location.hasSpeed()) location.speed.toDouble() else -1.0,
                ),
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (locationListening || !hasLocationPermission()) return
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper()) }
            .onSuccess { locationListening = true }
        // Network position as a fallback for the first seconds / indoors; GPS fixes win, see [listener].
        runCatching { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 0f, listener, Looper.getMainLooper()) }
            .onSuccess { locationListening = true }
    }

    private fun stopLocation() {
        if (!locationListening) return
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        runCatching { lm.removeUpdates(listener) }
        locationListening = false
    }

    private fun startService() {
        runCatching { ContextCompat.startForegroundService(app, Intent(app, NavService::class.java)) }
    }

    // MARK: Simulator (iOS RouteSimulator)

    private fun startSimulator(route: RouteResult) {
        val core = RouteSimulator().also { it.configure(route); it.speedKmh = _state.value.simSpeedKmh }
        sim = core
        simJob?.cancel()
        simJob = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                val c = sim ?: break
                val f = c.tick(System.currentTimeMillis()) ?: break
                onFix(fromSim(f, c.speedKmh))
                simProgress(c)
            }
        }
    }

    /** iOS sends the simulator's course even at 0 km/h. */
    @Suppress("UNUSED_PARAMETER")
    private fun fromSim(f: Fix, speedKmh: Double) =
        NavFix(f.lat, f.lon, if (f.course >= 0) f.course else null, f.horizontalAccuracy, f.speed)

    private fun simProgress(c: RouteSimulator) {
        _state.value = _state.value.copy(simDistM = c.simDist.toInt(), simTotalM = c.totalDist.toInt(), simOffRoute = c.offRouteActive)
    }

    /** Speed before pausing, for the play button (iOS `togglePlay`). */
    private var simResumeKmh = 40.0

    fun simTogglePlay() {
        if (!_state.value.simulating) {
            // iOS: with the Test switch on, play takes over from GPS on the route being guided.
            val route = _state.value.route ?: return
            if (_state.value.phase != NavPhase.NAVIGATING) return
            stopLocation()
            if (_state.value.simSpeedKmh <= 0) _state.value = _state.value.copy(simSpeedKmh = if (simResumeKmh > 0) simResumeKmh else 40.0)
            _state.value = _state.value.copy(simulating = true)
            startSimulator(route)
            return
        }
        val now = _state.value.simSpeedKmh
        if (now > 0) { simResumeKmh = now; setSimSpeed(0.0) } else setSimSpeed(if (simResumeKmh > 0) simResumeKmh else 40.0)
    }

    /** Back to the start of the route (iOS `reset`). */
    fun simReset() {
        val c = sim ?: return
        c.reset(System.currentTimeMillis())?.let { onFix(fromSim(it, c.speedKmh)) }
        simProgress(c)
    }

    fun setSimSpeed(kmh: Double) {
        sim?.speedKmh = kmh
        _state.value = _state.value.copy(simSpeedKmh = kmh)
    }

    fun simJumpBeforeTurn() {
        val c = sim ?: return
        c.jumpBeforeNextTurn(System.currentTimeMillis())?.let { onFix(fromSim(it, c.speedKmh)) }
        simProgress(c)
    }

    /** Like iOS, the shifted fix is used at once, not at the next tick. */
    fun simOffRoute() {
        val c = sim ?: return
        c.triggerOffRoute(System.currentTimeMillis())?.let { onFix(fromSim(it, c.speedKmh)) }
        simProgress(c)
    }

    companion object {
        private const val TICK_MS = 500L
        val SIM_SPEEDS = listOf(0.0, 20.0, 40.0, 60.0, 80.0)

        @Volatile private var instance: NavEngine? = null
        fun get(context: Context): NavEngine =
            instance ?: synchronized(this) {
                instance ?: NavEngine(context.applicationContext as Application).also { instance = it }
            }
    }
}
