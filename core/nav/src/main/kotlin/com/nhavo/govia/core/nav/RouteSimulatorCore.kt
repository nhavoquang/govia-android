package com.nhavo.govia.core.nav

import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.model.LatLon
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** A fake GPS fix from the simulator. */
data class SimFix(val lat: Double, val lon: Double, val courseDeg: Double, val speedMps: Double, val accuracyM: Double = 8.0)

/**
 * Drives along a route at a chosen speed (port of iOS `RouteSimulator`, logic only) so the whole flow
 * can be tested at a desk or on the emulator. The app calls [tick] twice a second.
 */
class RouteSimulatorCore(route: RouteResult) {
    var speedKmh = 40.0
    var simDist = 0.0
        private set
    var offRouteActive = false
        private set

    private val coords: List<LatLon> = route.coordinates
    private val cumDist: DoubleArray
    private val turnDistances: List<Double>
    private var offRouteUntilMs: Long? = null

    init {
        cumDist = DoubleArray(coords.size)
        for (i in 1 until coords.size) cumDist[i] = cumDist[i - 1] + GuidanceTracker.meters(coords[i - 1], coords[i])
        var acc = 0.0
        turnDistances = route.turns.map { acc += it.distance; acc }
    }

    val totalDist: Double get() = cumDist.lastOrNull() ?: 0.0
    val isValid: Boolean get() = coords.size >= 2 && totalDist > 0

    fun reset() {
        simDist = 0.0
        offRouteActive = false
        offRouteUntilMs = null
    }

    /** Jumps to 100 m before the next turn that is more than 110 m ahead. */
    fun jumpBeforeNextTurn() {
        turnDistances.firstOrNull { it > simDist + 110 }?.let { simDist = max(0.0, it - 100) }
    }

    fun triggerOffRoute(nowMs: Long, seconds: Double = 5.0) {
        offRouteActive = true
        offRouteUntilMs = nowMs + (seconds * 1000).toLong()
    }

    /** Moves [dtSeconds] along the route and returns where the "phone" is now. */
    fun tick(dtSeconds: Double, nowMs: Long): SimFix? {
        if (simDist < totalDist) simDist = min(totalDist, simDist + (speedKmh / 3.6) * dtSeconds)
        val until = offRouteUntilMs
        if (until != null && nowMs >= until) { offRouteActive = false; offRouteUntilMs = null }
        return current()
    }

    fun current(): SimFix? {
        if (!isValid) return null
        val d = min(totalDist, max(0.0, simDist))
        var seg = 0
        while (seg < cumDist.size - 2 && cumDist[seg + 1] < d) seg += 1
        val segLen = max(0.1, cumDist[seg + 1] - cumDist[seg])
        val f = (d - cumDist[seg]) / segLen
        var lat = coords[seg].lat + (coords[seg + 1].lat - coords[seg].lat) * f
        var lon = coords[seg].lon + (coords[seg + 1].lon - coords[seg].lon) * f

        val dLat = (coords[seg + 1].lat - coords[seg].lat) * 110_540
        val dLon = (coords[seg + 1].lon - coords[seg].lon) * cos(Math.toRadians(lat)) * 111_320
        var course = Math.toDegrees(atan2(dLon, dLat))
        if (course < 0) course += 360

        if (offRouteActive) {
            val perp = Math.toRadians(course + 90)
            lat += cos(perp) * 55 / 110_540
            lon += sin(perp) * 55 / (cos(Math.toRadians(lat)) * 111_320)
        }
        return SimFix(lat, lon, course, speedKmh / 3.6)
    }
}
