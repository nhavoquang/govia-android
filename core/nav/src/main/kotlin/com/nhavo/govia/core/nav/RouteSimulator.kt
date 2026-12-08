package com.nhavo.govia.core.nav

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.watchproto.Fix
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Drives a fake GPS along a route for desk / emulator testing (port of the logic of iOS `RouteSimulator`).
 * The app calls [tick] every [TICK_MS] while playing and feeds each returned [Fix] to navigation,
 * exactly like a real GPS fix.
 */
class RouteSimulator {
    var speedKmh = 40.0
    /** Metres driven along the route. */
    var simDist = 0.0
        private set
    var offRouteActive = false
        private set

    private var coords: List<LatLon> = emptyList()
    private var cumDist: List<Double> = emptyList()
    private var turnDistances: List<Double> = emptyList()
    private var offRouteUntilMs: Long? = null

    val totalDist: Double get() = cumDist.lastOrNull() ?: 0.0
    val isConfigured: Boolean get() = coords.isNotEmpty()

    fun configure(route: RouteResult?) {
        offRouteActive = false
        offRouteUntilMs = null
        if (route == null || route.coordinates.size < 2) {
            coords = emptyList(); cumDist = emptyList(); turnDistances = emptyList()
            return
        }
        coords = route.coordinates
        val cd = ArrayList<Double>(coords.size)
        cd += 0.0
        for (i in 1 until coords.size) cd += cd[i - 1] + geoDistance(coords[i - 1], coords[i])
        cumDist = cd
        var acc = 0.0
        turnDistances = route.turns.map { acc += it.distance; acc }
        simDist = 0.0
    }

    /** Back to the start (also ends a simulated off-route). */
    fun reset(nowMs: Long): Fix? {
        simDist = 0.0
        offRouteActive = false
        offRouteUntilMs = null
        return current(nowMs)
    }

    /** Jumps to 100 m before the next turn that is more than 110 m ahead. */
    fun jumpBeforeNextTurn(nowMs: Long): Fix? {
        val next = turnDistances.firstOrNull { it > simDist + 110 } ?: return null
        simDist = max(0.0, next - 100)
        return current(nowMs)
    }

    /** Moves the fake GPS 55 m to the right of the route for [seconds]. */
    fun triggerOffRoute(nowMs: Long, seconds: Double = 5.0): Fix? {
        offRouteActive = true
        offRouteUntilMs = nowMs + (seconds * 1000).toLong()
        return current(nowMs)
    }

    /** One step of the play loop ([TICK_MS] of driving at [speedKmh]). */
    fun tick(nowMs: Long): Fix? {
        val total = totalDist
        if (simDist < total) simDist = min(total, simDist + (speedKmh / 3.6) * (TICK_MS / 1000.0))
        val until = offRouteUntilMs
        if (until != null && nowMs >= until) {
            offRouteActive = false
            offRouteUntilMs = null
        }
        return current(nowMs)
    }

    /** The fix at [simDist]: accuracy 8 m, course along the route, speed [speedKmh]. */
    fun current(nowMs: Long): Fix? {
        val total = cumDist.lastOrNull() ?: return null
        if (coords.size < 2 || total <= 0) return null
        val d = min(total, max(0.0, simDist))
        var seg = 0
        while (seg < cumDist.size - 2 && cumDist[seg + 1] < d) seg += 1
        val segLen = max(0.1, cumDist[seg + 1] - cumDist[seg])
        val f = (d - cumDist[seg]) / segLen
        var lat = coords[seg].lat + (coords[seg + 1].lat - coords[seg].lat) * f
        var lon = coords[seg].lon + (coords[seg + 1].lon - coords[seg].lon) * f

        val dLat = (coords[seg + 1].lat - coords[seg].lat) * 110_540
        val dLon = (coords[seg + 1].lon - coords[seg].lon) * cos(lat * Math.PI / 180) * 111_320
        var course = atan2(dLon, dLat) * 180 / Math.PI
        if (course < 0) course += 360

        if (offRouteActive) {
            val perpRad = (course + 90) * Math.PI / 180
            lat += cos(perpRad) * 55 / 110_540
            lon += sin(perpRad) * 55 / (cos(lat * Math.PI / 180) * 111_320)
        }
        return Fix(lat, lon, horizontalAccuracy = 8.0, course = course, speed = speedKmh / 3.6, timestamp = nowMs / 1000.0)
    }

    companion object {
        const val TICK_MS = 500L

        /**
         * Great-circle distance in metres (iOS uses `CLLocation.distance(from:)`, whose exact formula
         * Apple does not publish; both agree to well under a metre per route segment).
         */
        fun geoDistance(a: LatLon, b: LatLon): Double {
            val r = 6_371_008.8
            val dLat = Math.toRadians(b.lat - a.lat)
            val dLon = Math.toRadians(b.lon - a.lon)
            val h = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2) * sin(dLon / 2)
            return 2 * r * asin(min(1.0, sqrt(h)))
        }
    }
}
