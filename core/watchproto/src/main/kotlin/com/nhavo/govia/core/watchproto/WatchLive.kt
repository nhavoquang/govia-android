package com.nhavo.govia.core.watchproto

import com.nhavo.govia.core.model.Geo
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
    /** Text-only or picture mode on the watch: no `vp` map stream (iOS skips it there). */
    val noViewport: Boolean = false,
)

/**
 * Live phone -> watch stream while a route is active: `pos` packets (0.58 s riding / 1.12 s slow), `vp` map
 * windows every ~150 m, and the off-route / reroute state machine incl. Case A (rejoin old route) and
 * Case B (branch away). Port of the live part of govia-ios d02126e `NavModel`: `streamWatchLocation`,
 * `resetOffRouteState`, the reroute classification at the end of `prepare`, and what the watch reroute
 * message and a failed reroute change. `WatchLiveGoldenTest` checks it against that code line by line.
 * Pure logic with no clock or I/O: pass the time in, send the returned packets.
 *
 * Call order, as in iOS: [routePrepared] for every new route (a new trip or a reroute), [start] once the
 * watch took it, [onFix] for every GPS fix (and every 0.55 s with the last fix while a route is active),
 * [rerouteFailed] when a reroute found no route, [watchRerouteRequested] when the watch asks for one,
 * [stop] when the trip ends.
 */
class WatchLive(var options: LiveOptions = LiveOptions()) {
    /** What to send now; with [reroute], start a reroute from this fix, keeping [rerouteHeading] (degrees) if set. */
    data class Output(val packets: List<String>, val reroute: Boolean = false, val rerouteHeading: Double? = null)

    /** Map detail for `vp` windows: the last non-empty roads given to [routePrepared] (iOS `lastFeatures`). */
    var features: MapFeatures = MapFeatures()
        private set

    private var route: WatchRoute? = null
    private var routeId: Int? = null
    /** Points of the phone's current route (iOS `route?.coordinates`): the "old route" of the next reroute. */
    private var phoneRoute: List<LatLon> = emptyList()

    private var lastPosAtMs = Long.MIN_VALUE / 2
    private var lastViewportCenter: LatLon? = null
    /** Where the rider looks on the watch's 2D vector map (swipes), or null while it follows the rider. */
    private var lookCenter: LatLon? = null
    private var seq = 0
    private var lockedHeading: Int? = null
    private var offConsecutive = 0
    /** The rider has been on the route once (within 15 m) since it started (iOS `joinedRoute`). */
    private var joinedRoute = false
    private var offState = 0
    private var offSinceMs: Long? = null
    private var deviationOrigin: LatLon? = null
    private var anchor: XY? = null
    private var greyZ: String? = null
    private var sentGreyZ: String? = null
    private var rerouteCase: WatchPacker.RerouteCase? = null
    private var caseBStartedAtMs: Long? = null
    private var onNewRouteConsecutive = 0
    private var lastAutoRerouteAtMs = Long.MIN_VALUE / 2
    private var previousRouteCoords: List<LatLon> = emptyList()
    private var pendingRerouteClassification = false
    private var lastSentTurnStreet = ""

    /** True while the watch has a route to stream to. */
    val active: Boolean get() = route != null
    /** Metres along the route at the last fix that was handled while on the route; null when off route. For the 2D HD pictures. */
    var lastTraveledM: Int? = null
        private set
    /** Heading of the rider locked while moving (iOS `lockedHeading`). */
    val lockedHeadingDeg: Int? get() = lockedHeading

    /** 0 on the route, 1 off the route (watch shows the anchor), 2 reroute requested. */
    val offRouteState: Int get() = offState

    /**
     * A new route is shown and packed ([coordinates] = the phone route, [packed] = its watch form).
     * [features] = the map detail fetched for it (empty when there is none). [isReroute]: it replaces the
     * route mid-trip; if this stream (or the watch) asked for it, it is classified as Case A or Case B.
     */
    fun routePrepared(coordinates: List<LatLon>, packed: WatchRoute, features: MapFeatures, isReroute: Boolean, nowMs: Long) {
        phoneRoute = coordinates
        if (features.roads.isNotEmpty()) this.features = features
        if (isReroute && pendingRerouteClassification) {
            pendingRerouteClassification = false
            val dev = deviationOrigin ?: coordinates.firstOrNull() ?: packed.origin
            val classified = WatchPacker.classifyReroute(previousRouteCoords, coordinates, packed.origin, dev)
            rerouteCase = classified
            offConsecutive = 0
            offSinceMs = null
            onNewRouteConsecutive = 0
            sentGreyZ = null
            when (classified) {
                is WatchPacker.RerouteCase.RejoinOldRoute -> {
                    offState = 1
                    anchor = classified.anchor
                    greyZ = WatchPacker.encodeDeltaPath(classified.grey)
                    caseBStartedAtMs = null
                }
                is WatchPacker.RerouteCase.BranchNewDirection -> {
                    offState = 1
                    anchor = classified.anchor
                    greyZ = null
                    caseBStartedAtMs = nowMs
                }
            }
        } else if (!isReroute) {
            resetOffRouteState()
        }
    }

    /** The watch took [route] as route [routeId]: stream to it. */
    fun start(route: WatchRoute, routeId: Int) {
        this.route = route
        this.routeId = routeId
        lastViewportCenter = null
        lookCenter = null
    }

    /**
     * The watch map was swiped to [x], [y] metres east / north of the route origin (`look` with `c`): returns one
     * `vp` with the roads around there (radius 420 m); while looking, [onFix] sends no rider-centred `vp`.
     * Null [x] or [y] (`look` without `c`): the watch follows the rider again and the next fix sends a fresh `vp`.
     */
    fun look(x: Double?, y: Double?): String? {
        val wRoute = route ?: return null
        val id = routeId ?: return null
        if (x == null || y == null) {
            if (lookCenter != null) {
                lookCenter = null
                lastViewportCenter = null
            }
            return null
        }
        if (!x.isFinite() || !y.isFinite() || abs(x) >= 200_000 || abs(y) >= 200_000) return null
        val o = wRoute.origin
        val at = LatLon(o.lat + y / 110_540, o.lon + x / max(10_000.0, cos(o.lat * Math.PI / 180) * 111_320))
        lookCenter = at
        if (features.roads.isEmpty() || options.noViewport) return null
        return WatchPacker.viewportMessage(
            features = features, origin = o, center = at, heading = null, routeId = id, radius = 420.0,
            roadDetail = options.roadDetail, includeLabels = options.showStreetNames,
        )
    }

    /** Sends a fresh `vp` with the next fix (the watch opened its navigation page). */
    fun resetViewport() { lastViewportCenter = null }

    /** The watch reports it left the route at [at]; call only when that reroute really starts. */
    fun watchRerouteRequested(at: LatLon) {
        previousRouteCoords = phoneRoute
        deviationOrigin = at
        pendingRerouteClassification = true
    }

    /** A reroute found no route: the watch keeps guiding back to the old one and will ask again. */
    fun rerouteFailed() {
        if (offState == 2) offState = 1
        pendingRerouteClassification = false
    }

    /** The trip ended (arrived, stopped on the watch). */
    fun stop() {
        route = null
        routeId = null
        lastViewportCenter = null
        lookCenter = null
        resetOffRouteState()
    }

    private fun resetOffRouteState() {
        joinedRoute = false
        offConsecutive = 0
        offState = 0
        offSinceMs = null
        deviationOrigin = null
        anchor = null
        greyZ = null
        sentGreyZ = null
        rerouteCase = null
        caseBStartedAtMs = null
        onNewRouteConsecutive = 0
        pendingRerouteClassification = false
        lastSentTurnStreet = ""
    }

    /**
     * One GPS fix at [nowMs]. [canReroute] = a destination exists and no route calculation is running.
     * [force] sends even if the minimum interval has not passed.
     */
    fun onFix(fix: Fix, nowMs: Long, canReroute: Boolean, force: Boolean = false): Output {
        val none = Output(emptyList())
        if (fix.horizontalAccuracy < 0 || fix.horizontalAccuracy > 100) return none
        val routeId = routeId ?: return none
        val here = LatLon(fix.lat, fix.lon)

        val speedKmh = if (fix.speed > 0) fix.speed * 3.6 else 0.0
        val minIntervalMs = if (speedKmh >= 10) 580L else 1120L
        if (!force && nowMs - lastPosAtMs < minIntervalMs) return none

        // Lock heading below 7 km/h so the watch map does not spin at traffic lights.
        if (speedKmh >= 7 && fix.course >= 0) lockedHeading = fix.course.roundInt() % 360

        var triggerRerouteNow = false
        var sl = 0
        var nsl = 0
        var snappedTraveledM: Int? = null
        var nextTurnDistM: Int? = null
        var snappedCoord: LatLon? = null
        var upcomingStreet = ""
        val wRoute = route
        val snap = if (wRoute != null && wRoute.route.size >= 2) {
            WatchPacker.snapPoint(WatchPacker.project(here, wRoute.origin), wRoute.route)
        } else null
        if (wRoute != null && snap != null) {
            val latRad = wRoute.origin.lat * Math.PI / 180
            snappedCoord = LatLon(
                wRoute.origin.lat + snap.y / 110_540.0,
                wRoute.origin.lon + snap.x / max(10_000.0, cos(latRad) * 111_320.0),
            )
            val pts = wRoute.route
            val cum = DoubleArray(pts.size)
            for (i in 1 until pts.size) {
                cum[i] = cum[i - 1] + hypot((pts[i].x - pts[i - 1].x).toDouble(), (pts[i].y - pts[i - 1].y).toDouble())
            }
            val seg = min(snap.seg, cum.size - 1)
            val traveledM = cum[seg] + hypot(snap.x - pts[min(snap.seg, pts.size - 1)].x, snap.y - pts[min(snap.seg, pts.size - 1)].y)
            // Before the rider has been on the route once, they are on their way to its start: the routing can begin it
            // on a road next to theirs (a rider indoors, a car park). Shown at the start, never taken for a wrong turn.
            // More than 100 m away is off the route, as anywhere else (iOS 1.0.68).
            var approaching = false
            if (!joinedRoute) {
                if (snap.dist <= 15) joinedRoute = true else if (snap.dist <= 100 && traveledM < 150) approaching = true
            }
            snappedTraveledM = if (approaching) 0 else traveledM.roundInt()
            val nextTurn = wRoute.turns.firstOrNull { cum[min(max(0, it.at), cum.size - 1)] > traveledM + 2.0 } ?: wRoute.turns.lastOrNull()
            if (nextTurn != null) {
                val turnS = cum[min(max(0, nextTurn.at), cum.size - 1)]
                nextTurnDistM = max(0, (turnS - traveledM).roundInt())
                if (nextTurn.street.isNotEmpty()) upcomingStreet = nextTurn.street
            }
            if (wRoute.speeds.isNotEmpty()) {
                val info = WatchPacker.speedLimitInfo(traveledM, wRoute.speeds)
                sl = info.sl
                nsl = info.nsl
            }
            val acc = fix.horizontalAccuracy

            val rCase = rerouteCase
            if (rCase != null) {
                when (rCase) {
                    is WatchPacker.RerouteCase.RejoinOldRoute -> {
                        if (acc <= 30 && snap.dist <= 15) {
                            val aligned = if (speedKmh >= 7 && fix.course >= 0) angleDiffDeg(fix.course, snap.headingDeg) <= 35 else true
                            if (aligned) {
                                onNewRouteConsecutive += 1
                                if (onNewRouteConsecutive >= 2) {
                                    offState = 0
                                    anchor = null
                                    greyZ = ""
                                    rerouteCase = null
                                    onNewRouteConsecutive = 0
                                }
                            } else {
                                onNewRouteConsecutive = 0
                            }
                        } else {
                            onNewRouteConsecutive = 0
                        }
                    }
                    is WatchPacker.RerouteCase.BranchNewDirection -> {
                        val elapsed = caseBStartedAtMs?.let { (nowMs - it) / 1000.0 } ?: 99.0
                        val movedFromDev = deviationOrigin?.let { Geo.distanceMeters(here, it) } ?: 999.0
                        if (elapsed >= 3.8 || movedFromDev >= 120) {
                            offState = 0
                            anchor = null
                            greyZ = null
                            rerouteCase = null
                            caseBStartedAtMs = null
                        }
                    }
                }
            } else if (acc <= 35) {
                // Standing still near the route is GPS noise, not a wrong turn.
                val standing = approaching || (speedKmh < 6 && offState == 0 && snap.dist <= 80)
                if (standing) {
                    offConsecutive = 0
                } else if (acc <= 25 && snap.dist > 22) {
                    offConsecutive += 1
                    if (offConsecutive >= 2) {
                        if (offState == 0) {
                            offState = 1
                            offSinceMs = nowMs
                            deviationOrigin = here
                        }
                        anchor = XY(snap.x.roundInt(), snap.y.roundInt())
                    }
                    val offElapsed = offSinceMs?.let { (nowMs - it) / 1000.0 } ?: 0.0
                    if ((snap.dist > 55 || offElapsed >= 4.0) && offState != 2 && canReroute &&
                        (nowMs - lastAutoRerouteAtMs) / 1000.0 >= 8.0
                    ) {
                        offState = 2
                        lastAutoRerouteAtMs = nowMs
                        triggerRerouteNow = true
                    }
                } else if (snap.dist <= 15) {
                    offConsecutive = 0
                    if (offState == 1) {
                        val aligned = speedKmh < 7 || fix.course < 0 || angleDiffDeg(fix.course, snap.headingDeg) <= 40
                        if (aligned) {
                            onNewRouteConsecutive += 1
                            if (onNewRouteConsecutive >= 2) {
                                offState = 0
                                offSinceMs = null
                                anchor = null
                                onNewRouteConsecutive = 0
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
        lastTraveledM = if (offState == 0) snappedTraveledM else null
        var turnNameToSend: String? = null
        if (upcomingStreet.isNotEmpty() && upcomingStreet != lastSentTurnStreet) {
            lastSentTurnStreet = upcomingStreet
            turnNameToSend = upcomingStreet
        }
        val packets = arrayListOf(
            WatchPacker.positionMessage(
                location = fix, routeId = routeId, seq = seq, lockedHeading = lockedHeading, off = offState,
                anchor = if (offState == 1) anchor else null,
                sl = if (options.showSpeedLimit) sl else 0,
                nsl = if (options.showSpeedLimit) nsl else 0,
                mode = options.mapMode,
                traveledM = if (offState == 0) snappedTraveledM else null,
                turnDistM = if (offState == 0) nextTurnDistM else null,
                turnName = turnNameToSend,
            ),
        )

        // `vp` every ~150 m, centred on the snapped point (never raw jittery GPS), or when the grey overlay changes.
        val greyChanged = greyZ != sentGreyZ
        if (wRoute != null && !options.noViewport) {
            val lastCenter = lastViewportCenter
            // While the rider looks around on the watch, it keeps the roads sent for that spot.
            val needVp = features.roads.isNotEmpty() && lookCenter == null &&
                (force || lastCenter == null || Geo.distanceMeters(here, lastCenter) >= 150)
            if (needVp) {
                val heading = if (fix.course >= 0 && fix.speed > 0.8) fix.course else null
                val vpCenter = (if (offState == 0) snappedCoord else null) ?: here
                val isGT = options.roadDetail == 2
                val vp = WatchPacker.viewportMessage(
                    features = features, origin = wRoute.origin, center = vpCenter, heading = heading,
                    routeId = routeId, radius = 340.0, greyZ = if (greyChanged) greyZ else null,
                    nextTurnStreet = upcomingStreet.ifEmpty { null }, roadDetail = options.roadDetail,
                    includeLabels = options.showStreetNames, showBlocks = isGT && options.showBlocks,
                    showAlerts = isGT && options.showAlerts,
                )
                if (vp != null) {
                    packets.add(vp)
                    lastViewportCenter = here
                    if (greyChanged) sentGreyZ = greyZ
                }
            } else if (greyChanged && greyZ != null) {
                // Also an empty grey: that clears the overlay on the watch.
                packets.add(WatchPacker.greyOverlayMessage(greyZ!!, routeId))
                sentGreyZ = greyZ
            }
        }

        if (triggerRerouteNow) {
            previousRouteCoords = phoneRoute
            pendingRerouteClassification = true
            val heading = if (speedKmh >= 10 && fix.course >= 0) fix.course else null
            return Output(packets, reroute = true, rerouteHeading = heading)
        }
        return Output(packets)
    }

    internal companion object {
        /** iOS `NavModel.angleDiffDeg`. */
        fun angleDiffDeg(a: Double, b: Double): Double {
            var d = abs(a - b) % 360
            if (d > 180) d = 360 - d
            return d
        }
    }
}
