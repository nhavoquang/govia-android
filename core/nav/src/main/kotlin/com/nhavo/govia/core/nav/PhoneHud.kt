package com.nhavo.govia.core.nav

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.MapPlace
import com.nhavo.govia.core.model.MapSignal
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.model.RouteTurn
import com.nhavo.govia.core.watchproto.Fix
import com.nhavo.govia.core.watchproto.WatchPacker
import com.nhavo.govia.core.watchproto.WatchRoute
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The closest traffic light, camera or zone ahead (port of iOS `UpcomingRoadAlert`). */
data class UpcomingRoadAlert(val kind: Kind, val title: String, val distanceMeters: Int) {
    enum class Kind { SPEED_CAMERA, TRAFFIC_LIGHT, SCHOOL, HOSPITAL, MARKET, RESIDENTIAL }
}

/**
 * Live phone navigation HUD metrics (port of iOS `NavModel.updatePhoneHud`, d02126e): speed, speed limit,
 * the next two turns, remaining distance / time, and the closest alert ahead. Progress is measured on the
 * route the watch draws ([WatchRoute]) so phone and watch show the same numbers.
 */
class PhoneHud {
    var currentSpeedKmh = 0
        private set
    /** Kept from the last route with speed data, like iOS. */
    var currentSpeedLimit = 0
        private set
    var activeTurn: RouteTurn? = null
        private set
    var nextTurn: RouteTurn? = null
        private set
    var distanceToTurn = 0.0
        private set
    var remainingDistance = 0.0
        private set
    var remainingDuration = 0.0
        private set
    var upcomingAlert: UpcomingRoadAlert? = null
        private set

    /** Back to the empty state (iOS `NavModel.clear`). */
    fun clear() {
        activeTurn = null; nextTurn = null; upcomingAlert = null
        currentSpeedLimit = 0; distanceToTurn = 0.0; remainingDistance = 0.0; remainingDuration = 0.0
    }

    /** Feeds one fix. [signals] / [places] are the map extras along the route. */
    fun update(
        fix: Fix,
        route: RouteResult?,
        watchRoute: WatchRoute?,
        signals: List<MapSignal>,
        places: List<MapPlace>,
        vietnamese: Boolean,
    ) {
        currentSpeedKmh = max(0, (if (fix.speed > 0) fix.speed * 3.6 else 0.0).roundInt())
        if (route == null || route.coordinates.size < 2) return
        val here = LatLon(fix.lat, fix.lon)

        val total = max(1.0, route.distance)
        val snap = if (watchRoute != null && watchRoute.route.size >= 2) {
            WatchPacker.snapPoint(WatchPacker.project(here, watchRoute.origin), watchRoute.route)
        } else {
            null
        }
        if (watchRoute != null && snap != null) {
            val wr = watchRoute.route
            val cum = DoubleArray(wr.size)
            for (i in 1 until wr.size) {
                cum[i] = cum[i - 1] + hypot((wr[i].x - wr[i - 1].x).toDouble(), (wr[i].y - wr[i - 1].y).toDouble())
            }
            val segI = min(snap.seg, wr.size - 1)
            val traveledM = cum[min(snap.seg, cum.size - 1)] + hypot(snap.x - wr[segI].x.toDouble(), snap.y - wr[segI].y.toDouble())
            val routeLen = max(1.0, cum.lastOrNull() ?: total)
            remainingDistance = max(0.0, routeLen - traveledM)
            remainingDuration = route.duration * (remainingDistance / routeLen)

            if (watchRoute.speeds.isNotEmpty()) {
                currentSpeedLimit = WatchPacker.speedLimitInfo(traveledM, watchRoute.speeds).sl
            }
            fun at(t: WatchRoute.Turn) = cum[min(max(0, t.at), cum.size - 1)]
            val idx = watchRoute.turns.indexOfFirst { at(it) > traveledM + 5.0 }
            if (idx >= 0) {
                val wt = watchRoute.turns[idx]
                distanceToTurn = max(0.0, at(wt) - traveledM)
                activeTurn = if (idx < route.turns.size) route.turns[idx] else RouteTurn(wt.direction, distanceToTurn, wt.street, here)
                nextTurn = if (idx + 1 < watchRoute.turns.size) {
                    val wt2 = watchRoute.turns[idx + 1]
                    if (idx + 1 < route.turns.size) route.turns[idx + 1] else RouteTurn(wt2.direction, 0.0, wt2.street, here)
                } else {
                    null
                }
            } else if (route.turns.isNotEmpty()) {
                activeTurn = route.turns.last()
                nextTurn = null
                distanceToTurn = remainingDistance
            }
        } else {
            remainingDistance = route.distance
            remainingDuration = route.duration
            activeTurn = route.turns.firstOrNull()
            nextTurn = if (route.turns.size > 1) route.turns[1] else null
            distanceToTurn = route.turns.firstOrNull()?.distance ?: route.distance
        }

        // The closest upcoming traffic light, speed camera, or key zone (school/market/hospital).
        val heading = if (fix.course >= 0) fix.course else null
        var bestPriority = 0
        var bestDist = 0.0
        var best: UpcomingRoadAlert? = null
        fun consider(kind: UpcomingRoadAlert.Kind, priority: Int, title: String, coord: LatLon, maxDist: Double) {
            val d = RouteSimulator.geoDistance(here, coord)
            if (d < 12 || d > maxDist) return
            if (heading != null && angleDiffDeg(heading, bearingDeg(here, coord)) > 75) return
            val cand = UpcomingRoadAlert(kind, title, d.roundInt())
            if (best == null || priority < bestPriority || (priority == bestPriority && d < bestDist)) {
                bestPriority = priority; bestDist = d; best = cand
            }
        }
        for (sig in signals) {
            if (sig.kind == MapSignal.Kind.SPEED_CAMERA) {
                consider(UpcomingRoadAlert.Kind.SPEED_CAMERA, 0, pick(vietnamese, "Camera giao thông", "Speed camera"), sig.location, 380.0)
            } else {
                consider(UpcomingRoadAlert.Kind.TRAFFIC_LIGHT, 1, pick(vietnamese, "Đèn giao thông", "Traffic light"), sig.location, 280.0)
            }
        }
        for (pl in places) {
            when (pl.kind) {
                "s" -> consider(UpcomingRoadAlert.Kind.SCHOOL, 2, pl.name, pl.location, 220.0)
                "m" -> consider(UpcomingRoadAlert.Kind.MARKET, 2, pl.name, pl.location, 220.0)
                "h" -> consider(UpcomingRoadAlert.Kind.HOSPITAL, 2, pl.name, pl.location, 240.0)
                "a" -> consider(UpcomingRoadAlert.Kind.RESIDENTIAL, 3, pick(vietnamese, "Khu vực ${pl.name}", "${pl.name} area"), pl.location, 260.0)
            }
        }
        upcomingAlert = best
    }

    /**
     * Index of [activeTurn] in [route] for [VoicePrompts.update] (iOS matches by location; 0 when not found),
     * or null when there is no active turn.
     */
    fun voiceTurnIndex(route: RouteResult): Int? {
        val turn = activeTurn ?: return null
        val i = route.turns.indexOfFirst { it.location.lat == turn.location.lat && it.location.lon == turn.location.lon }
        return if (i >= 0) i else 0
    }

    companion object {
        fun bearingDeg(a: LatLon, b: LatLon): Double {
            val lat1 = a.lat * Math.PI / 180
            val lat2 = b.lat * Math.PI / 180
            val dLon = (b.lon - a.lon) * Math.PI / 180
            val y = sin(dLon) * cos(lat2)
            val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
            val deg = atan2(y, x) * 180 / Math.PI
            return (deg + 360) % 360
        }

        fun angleDiffDeg(a: Double, b: Double): Double {
            var d = abs(a - b) % 360
            if (d > 180) d = 360 - d
            return d
        }
    }
}
