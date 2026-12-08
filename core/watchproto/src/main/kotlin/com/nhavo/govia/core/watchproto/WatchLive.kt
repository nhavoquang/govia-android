package com.nhavo.govia.core.watchproto

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.MapFeatures
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Options of the live stream that come from the watch settings (iOS `WatchSettings`). */
data class LiveOptions(
    val showSpeedLimit: Boolean = false,
    /** 0 = live `vp` stream, 1 = offline city tiles (sent as `m` in pos). */
    val mapMode: Int = 0,
    /** 0 light, 1 medium, 2 full. */
    val roadDetail: Int = 0,
    val showStreetNames: Boolean = false,
    val showBlocks: Boolean = false,
    val showAlerts: Boolean = false,
)

/**
 * Live phone -> watch stream while a route is active: `pos` packets (0.6 s riding / 1.1 s slow), `vp` map
 * windows every ~160 m, and the off-route / reroute state machine incl. Case A (rejoin old route) and
 * Case B (branch away). Port of `NavModel.streamWatchLocation` and the reroute handling of govia-ios d02126e.
 * Pure logic with no clock or I/O: pass the time in, send the returned packets.
 */
class WatchLive(var options: LiveOptions = LiveOptions()) {
    /** What to send now, and whether the caller must start a reroute from this fix. */
    data class Output(val packets: List<String>, val rerouteNow: Boolean)

    /** Where the rider was when leaving the route (start of the deviation); for [WatchPacker.classifyReroute]. */
    var deviationOrigin: LatLon? = null
        private set

    /** Map detail of the active route for `vp` windows; set when the roads arrive. */
    var features: MapFeatures = MapFeatures()

    private var route: WatchRoute? = null
    private var cum: DoubleArray = DoubleArray(0)
    private var routeId = 0
    private var seq = 0
    private var lastPosAtMs = Long.MIN_VALUE / 2
    private var lastVpCenter: Fix? = null
    private var lockedHeading: Int? = null
    private var offConsecutive = 0
    private var offState = 0
    private var offSinceMs: Long? = null
    private var anchor: XY? = null
    private var greyZ: String? = null
    private var sentGreyZ: String? = null
    private var rerouteCase: WatchPacker.RerouteCase? = null
    private var caseBStartedAtMs: Long? = null
    private var onNewRouteConsecutive = 0
    private var lastAutoRerouteAtMs = Long.MIN_VALUE / 2
    private var lastSentTurnStreet = ""

    val active: Boolean get() = route != null

    /** 0 on the route, 1 off the route (watch shows the anchor), 2 reroute requested. */
    val offRouteState: Int get() = offState

    /** Begins streaming for a route that was just sent. With [classified] the new route replaces one rerouted after leaving it. */
    fun start(route: WatchRoute, routeId: Int, classified: WatchPacker.RerouteCase? = null, nowMs: Long = 0L) {
        this.route = route
        this.routeId = routeId
        cum = DoubleArray(route.route.size).also { c ->
            for (i in 1 until route.route.size) {
                c[i] = c[i - 1] + hypot((route.route[i].x - route.route[i - 1].x).toDouble(), (route.route[i].y - route.route[i - 1].y).toDouble())
            }
        }
        lastVpCenter = null
        sentGreyZ = null
        lastSentTurnStreet = ""
        offConsecutive = 0
        offSinceMs = null
        onNewRouteConsecutive = 0
        rerouteCase = classified
        when (classified) {
            is WatchPacker.RerouteCase.RejoinOldRoute -> {
                offState = 1; anchor = classified.anchor; greyZ = WatchPacker.encodeDeltaPath(classified.grey); caseBStartedAtMs = null
            }
            is WatchPacker.RerouteCase.BranchNewDirection -> {
                offState = 1; anchor = classified.anchor; greyZ = null; caseBStartedAtMs = nowMs
            }
            null -> { offState = 0; anchor = null; greyZ = ""; caseBStartedAtMs = null; deviationOrigin = null }
        }
        lastPosAtMs = Long.MIN_VALUE / 2
    }

    fun stop() { route = null }

    /**
     * One GPS fix. [canReroute] = a destination exists and no route calculation is running.
     * [force] sends even if the minimum interval has not passed.
     */
    fun onFix(fix: Fix, nowMs: Long, canReroute: Boolean, force: Boolean = false): Output {
        val none = Output(emptyList(), false)
        val wRoute = route ?: return none
        if (fix.horizontalAccuracy < 0 || fix.horizontalAccuracy > 100) return none
        val speedKmh = if (fix.speed > 0) fix.speed * 3.6 else 0.0
        val minIntervalMs = if (speedKmh >= 10) 580L else 1120L
        if (!force && nowMs - lastPosAtMs < minIntervalMs) return none

        if (speedKmh >= 7 && fix.course >= 0) lockedHeading = fix.course.roundInt() % 360

        var triggerReroute = false
        var sl = 0
        var nsl = 0
        var traveled: Int? = null
        var nextTurnDist: Int? = null
        var snappedCoord: LatLon? = null
        var upcomingStreet = ""
        val here = LatLon(fix.lat, fix.lon)
        val snap = if (wRoute.route.size >= 2) WatchPacker.snapPoint(WatchPacker.project(here, wRoute.origin), wRoute.route) else null
        if (snap != null) {
            val latRad = wRoute.origin.lat * Math.PI / 180
            snappedCoord = LatLon(
                wRoute.origin.lat + snap.y / 110_540.0,
                wRoute.origin.lon + snap.x / max(10_000.0, cos(latRad) * 111_320.0),
            )
            val seg = min(snap.seg, cum.size - 1)
            val t = cum[seg] + hypot(snap.x - wRoute.route[seg].x, snap.y - wRoute.route[seg].y)
            traveled = t.swiftRound()
            val next = wRoute.turns.firstOrNull { cum[min(max(0, it.at), cum.size - 1)] > t + 2.0 } ?: wRoute.turns.lastOrNull()
            if (next != null) {
                nextTurnDist = max(0, (cum[min(max(0, next.at), cum.size - 1)] - t).swiftRound())
                if (next.street.isNotEmpty()) upcomingStreet = next.street
            }
            if (wRoute.speeds.isNotEmpty()) {
                val info = WatchPacker.speedLimitInfo(t, wRoute.speeds)
                sl = info.sl; nsl = info.nsl
            }
            val acc = fix.horizontalAccuracy

            val rCase = rerouteCase
            if (rCase != null) {
                when (rCase) {
                    is WatchPacker.RerouteCase.RejoinOldRoute -> {
                        if (acc <= 30 && snap.dist <= 15) {
                            val aligned = if (speedKmh >= 7 && fix.course >= 0) angleDiff(fix.course, snap.headingDeg) <= 35 else true
                            if (aligned) {
                                onNewRouteConsecutive += 1
                                if (onNewRouteConsecutive >= 2) {
                                    offState = 0; anchor = null; greyZ = ""; rerouteCase = null; onNewRouteConsecutive = 0
                                }
                            } else onNewRouteConsecutive = 0
                        } else onNewRouteConsecutive = 0
                    }
                    is WatchPacker.RerouteCase.BranchNewDirection -> {
                        val startedAt = caseBStartedAtMs ?: nowMs.also { caseBStartedAtMs = it }
                        val elapsed = (nowMs - startedAt) / 1000.0
                        val moved = deviationOrigin?.let { meters(here, it) } ?: 999.0
                        if (elapsed >= 3.8 || moved >= 120) {
                            offState = 0; anchor = null; greyZ = null; rerouteCase = null; caseBStartedAtMs = null
                        }
                    }
                }
            } else if (acc <= 35) {
                if (acc <= 25 && snap.dist > 22) {
                    offConsecutive += 1
                    if (offConsecutive >= 2) {
                        if (offState == 0) {
                            offState = 1
                            offSinceMs = nowMs
                            deviationOrigin = here
                        }
                        anchor = XY(snap.x.swiftRound(), snap.y.swiftRound())
                    }
                    val offElapsed = offSinceMs?.let { (nowMs - it) / 1000.0 } ?: 0.0
                    if ((snap.dist > 55 || offElapsed >= 4.0) && offState != 2 && canReroute &&
                        nowMs - lastAutoRerouteAtMs >= 8000
                    ) {
                        offState = 2
                        lastAutoRerouteAtMs = nowMs
                        triggerReroute = true
                    }
                } else if (snap.dist <= 15) {
                    offConsecutive = 0
                    if (offState == 1) {
                        val aligned = speedKmh < 7 || fix.course < 0 || angleDiff(fix.course, snap.headingDeg) <= 40
                        if (aligned) {
                            onNewRouteConsecutive += 1
                            if (onNewRouteConsecutive >= 2) {
                                offState = 0; offSinceMs = null; anchor = null; onNewRouteConsecutive = 0
                            }
                        }
                    }
                } else {
                    offConsecutive = 0
                }
            }
        }

        lastPosAtMs = nowMs
        seq += 1
        var turnName: String? = null
        if (upcomingStreet.isNotEmpty() && upcomingStreet != lastSentTurnStreet) {
            lastSentTurnStreet = upcomingStreet
            turnName = upcomingStreet
        }
        val pos = WatchPacker.positionMessage(
            location = fix, routeId = routeId, seq = seq, lockedHeading = lockedHeading, off = offState,
            anchor = if (offState == 1) anchor else null,
            sl = if (options.showSpeedLimit) sl else 0,
            nsl = if (options.showSpeedLimit) nsl else 0,
            mode = options.mapMode,
            traveledM = if (offState == 0) traveled else null,
            turnDistM = if (offState == 0) nextTurnDist else null,
            turnName = turnName,
        )
        val packets = arrayListOf(pos)

        val greyChanged = greyZ != sentGreyZ
        val needVp = features.roads.isNotEmpty() &&
            (force || lastVpCenter == null || meters(here, LatLon(lastVpCenter!!.lat, lastVpCenter!!.lon)) >= 150)
        if (needVp) {
            val heading = if (fix.course >= 0 && fix.speed > 0.8) fix.course else null
            val center = (if (offState == 0) snappedCoord else null) ?: here
            val isGT = options.roadDetail == 2
            val vp = WatchPacker.viewportMessage(
                features = features, origin = wRoute.origin, center = center, heading = heading, routeId = routeId,
                radius = 340.0, greyZ = if (greyChanged) greyZ else null,
                nextTurnStreet = upcomingStreet.ifEmpty { null }, roadDetail = options.roadDetail,
                includeLabels = options.showStreetNames, showBlocks = isGT && options.showBlocks, showAlerts = isGT && options.showAlerts,
            )
            if (vp != null) {
                packets.add(vp)
                lastVpCenter = fix
                if (greyChanged) sentGreyZ = greyZ
            }
        } else if (greyChanged && !greyZ.isNullOrEmpty()) {
            packets.add(WatchPacker.greyOverlayMessage(greyZ!!, routeId))
            sentGreyZ = greyZ
        }
        return Output(packets, triggerReroute)
    }

    private fun angleDiff(a: Double, b: Double): Double = abs(((a - b + 540.0) % 360.0 + 360.0) % 360.0 - 180.0)

    private fun meters(a: LatLon, b: LatLon): Double {
        val dx = (b.lon - a.lon) * 111_320.0 * cos(Math.toRadians(a.lat))
        val dy = (b.lat - a.lat) * 110_540.0
        return hypot(dx, dy)
    }

    private fun Double.swiftRound(): Int = if (this >= 0) kotlin.math.floor(this + 0.5).toInt() else -kotlin.math.floor(-this + 0.5).toInt()
}
