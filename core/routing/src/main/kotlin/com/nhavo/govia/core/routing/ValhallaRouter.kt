package com.nhavo.govia.core.routing

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.model.RouteSource
import com.nhavo.govia.core.model.RouteTurn
import com.nhavo.govia.core.model.TravelMode
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * A map file for the on-device engine. [hasGaps]: made of packs that may not touch each other, so Valhalla's quick
 * check for that (loki `use_connectivity`) must be off (iOS `OfflineMap`).
 */
data class OfflineMap(val path: String, val hasGaps: Boolean)

/**
 * The on-device Valhalla engine (app side: valhalla-mobile on the downloaded province packs or a region `.tar`).
 * Kept behind an interface so the request/answer logic stays pure Kotlin and testable.
 */
interface OfflineEngine {
    /** True when offline routing is switched on and at least one map is downloaded. */
    val isAvailable: Boolean

    /**
     * The maps to ask for a trip, best first. `withGaps = false`: maps that know the main roads all the way, so their
     * route can be trusted. `withGaps = true`: province packs that hold both ends but not all main roads between
     * them; for when there is no connection.
     */
    fun maps(start: LatLon, end: LatLon, withGaps: Boolean): List<OfflineMap>

    /** Runs a Valhalla `/route` request (JSON) against [map] and returns the raw JSON answer. */
    suspend fun route(requestJson: String, map: OfflineMap): String
}

/**
 * Offline routes from the Valhalla engine (port of iOS `ValhallaRouter`, govia-ios 3481bee): request
 * builder (Vietnam motorbike profile), and the answer parser that turns Valhalla maneuvers into GoVia turns.
 * `ValhallaGoldenTest` compares the parser with the Swift code.
 */
class ValhallaRouter(private val engine: OfflineEngine, private val vietnamese: () -> Boolean) {
    val isAvailable: Boolean get() = engine.isAvailable

    /** True when the trip has only a map with missing main roads between its ends (see [OfflineEngine.maps]). */
    fun hasOnlyMapWithGaps(start: LatLon, end: LatLon): Boolean =
        isAvailable && engine.maps(start, end, false).isEmpty() && engine.maps(start, end, true).isNotEmpty()

    /** Primary + up to 2 alternative offline routes. */
    suspend fun routes(start: LatLon, end: LatLon, mode: TravelMode, withGaps: Boolean = false): List<RouteResult> {
        val req = buildRequestJson(start, end, emptyList(), mode, null, 2, vietnamese())
        return ask(listOf(req), start, end, withGaps)
    }

    /** A single offline route (fast reroutes, with the rider's heading when known). */
    suspend fun route(start: LatLon, end: LatLon, mode: TravelMode, heading: Double? = null, withGaps: Boolean = false): RouteResult {
        val requests = ArrayList<String>()
        if (heading != null && heading.isFinite()) requests.add(buildRequestJson(start, end, emptyList(), mode, heading, 0, vietnamese()))
        requests.add(buildRequestJson(start, end, emptyList(), mode, null, 0, vietnamese()))
        return ask(requests, start, end, withGaps)[0]
    }

    /** An offline route through intermediate [vias] (point, direction in degrees). */
    suspend fun route(start: LatLon, end: LatLon, vias: List<Pair<LatLon, Double>>, mode: TravelMode, withGaps: Boolean = false): RouteResult {
        val req = buildRequestJson(start, end, vias, mode, null, 0, vietnamese())
        return ask(listOf(req), start, end, withGaps)[0]
    }

    /** The first answer: every map in turn, and on each map every request in turn. Never empty. */
    private suspend fun ask(requests: List<String>, start: LatLon, end: LatLon, withGaps: Boolean): List<RouteResult> {
        var failure: Exception = RoutingException.NoRoute()
        for (map in engine.maps(start, end, withGaps)) {
            for (request in requests) {
                try {
                    val found = parseAll(engine.route(request, map))
                    if (found.isNotEmpty()) return found
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e
                }
            }
        }
        throw failure
    }

    companion object {
        /** Swift `Int(x.rounded())`: halves away from zero. */
        private fun roundedInt(x: Double): Int = (if (x >= 0) floor(x + 0.5) else -floor(-x + 0.5)).toInt()

        fun buildRequestJson(
            start: LatLon, end: LatLon, vias: List<Pair<LatLon, Double>>, mode: TravelMode,
            heading: Double?, alternates: Int, vietnamese: Boolean,
        ): String {
            val payload = buildJsonObject {
                put("locations", buildJsonArray {
                    add(buildJsonObject {
                        put("lat", start.lat); put("lon", start.lon); put("type", "break")
                        if (heading != null && heading.isFinite()) {
                            put("heading", (roundedInt(heading) % 360 + 360) % 360)
                            put("heading_tolerance", 60)
                        }
                    })
                    for ((coord, bearing) in vias) {
                        add(buildJsonObject {
                            put("lat", coord.lat); put("lon", coord.lon); put("type", "through")
                            if (bearing.isFinite()) {
                                put("heading", (roundedInt(bearing) % 360 + 360) % 360)
                                put("heading_tolerance", 50)
                            }
                        })
                    }
                    add(buildJsonObject { put("lat", end.lat); put("lon", end.lon); put("type", "break") })
                })
                when (mode) {
                    TravelMode.MOTO -> {
                        // Vietnam motorbike profile: "motorcycle" (not motor_scooter) so alleys tagged motorcycle-only are used;
                        // National Highways (trunk) allowed, expressways stay off (use_tolls 0).
                        put("costing", "motorcycle")
                        putJsonObject("costing_options") {
                            putJsonObject("motorcycle") {
                                put("use_highways", 0.8); put("use_tolls", 0.0); put("use_trails", 0.0); put("top_speed", 60); put("use_ferry", 0.5)
                            }
                        }
                    }
                    TravelMode.CAR -> {
                        put("costing", "auto")
                        putJsonObject("costing_options") { putJsonObject("auto") { put("use_ferry", 0.5) } }
                    }
                }
                put("units", "kilometers")
                putJsonObject("directions_options") { put("language", if (vietnamese) "vi-VN" else "en-US") }
                if (alternates > 0) put("alternates", alternates)
            }
            return payload.toString()
        }

        // MARK: Answer parser (Valhalla JSON -> RouteResult)

        private val json = Json { ignoreUnknownKeys = true }

        /** iOS `as? [String: Any]` / `as? Double` / `as? Int` / `as? String` on JSONSerialization values. */
        private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
        private fun JsonElement?.arr(): JsonArray? = this as? JsonArray
        private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun JsonElement?.dbl(): Double? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
        private fun JsonElement?.int(): Int? {
            val d = dbl() ?: return null
            return if (d == floor(d) && abs(d) <= Int.MAX_VALUE) d.toInt() else null
        }

        fun parseAll(body: String): List<RouteResult> {
            val root = try {
                json.parseToJsonElement(body)
            } catch (_: Exception) {
                throw RoutingException.NoRoute()
            }.obj() ?: throw RoutingException.NoRoute()
            val results = mutableListOf<RouteResult>()
            root["trip"].obj()?.let { trip -> parseTrip(trip)?.let { results += it } }
            root["alternates"].arr()?.let { alts ->
                for (alt in alts) {
                    alt.obj()?.get("trip").obj()?.let { trip -> parseTrip(trip)?.let { results += it } }
                }
            }
            if (results.isEmpty()) throw RoutingException.NoRoute()
            return results
        }

        private fun parseTrip(trip: JsonObject): RouteResult? {
            val legs = trip["legs"].arr()?.mapNotNull { it.obj() }?.takeIf { it.size == trip["legs"].arr()?.size } ?: return null
            if (legs.isEmpty()) return null
            val allCoords = mutableListOf<LatLon>()
            val turns = mutableListOf<RouteTurn>()
            var totalMeters = 0.0
            var totalSeconds = 0.0
            var pendingDistance = 0.0

            for (leg in legs) {
                val shape = leg["shape"].str() ?: continue
                val legCoords = decodePolyline6(shape)
                if (legCoords.isEmpty()) continue
                if (allCoords.isEmpty()) allCoords += legCoords else allCoords += legCoords.drop(1)

                leg["summary"].obj()?.let { summary ->
                    totalMeters += (summary["length"].dbl() ?: 0.0) * 1000.0
                    totalSeconds += summary["time"].dbl() ?: 0.0
                }

                val maneuvers = leg["maneuvers"].arr()?.let { a -> a.mapNotNull { it.obj() }.takeIf { it.size == a.size } } ?: emptyList()
                var prevStreet = ""
                var idx = 0
                while (idx < maneuvers.size) {
                    val m = maneuvers[idx]
                    val type = m["type"].int() ?: 0
                    val segMeters = (m["length"].dbl() ?: 0.0) * 1000.0
                    val names = m["street_names"].arr()?.let { a -> a.map { it.str() ?: return@let null } } ?: emptyList()
                    var street = names.firstOrNull() ?: ""
                    val beginIdx = min(max(0, m["begin_shape_index"].int() ?: 0), legCoords.size - 1)
                    val endIdx = min(max(beginIdx, m["end_shape_index"].int() ?: beginIdx), legCoords.size - 1)
                    val coord = legCoords[beginIdx]

                    // Skip the initial "Start" maneuver (type 1..3), carry its distance to the first real turn.
                    if (idx == 0 && (type == 1 || type == 2 || type == 3)) {
                        prevStreet = street
                        pendingDistance += segMeters
                        idx += 1
                        continue
                    }
                    // A standalone roundabout exit (type 27) never makes a turn of its own.
                    if (type == 27) {
                        if (street.isNotEmpty()) prevStreet = street
                        pendingDistance += segMeters
                        idx += 1
                        continue
                    }
                    // Roundabout enter (26) + exit (27): real entry->exit direction from the road geometry.
                    if (type == 26) {
                        var exitEndIdx = endIdx
                        var exitSegMeters = 0.0
                        var mergedExit = false
                        if (idx + 1 < maneuvers.size) {
                            val nextM = maneuvers[idx + 1]
                            if ((nextM["type"].int() ?: 0) == 27) {
                                val nextNames = nextM["street_names"].arr()?.let { a -> a.map { it.str() ?: return@let null } } ?: emptyList()
                                val exitStreet = nextNames.firstOrNull()
                                if (exitStreet != null && exitStreet.isNotEmpty()) street = exitStreet
                                exitEndIdx = min(max(0, nextM["begin_shape_index"].int() ?: endIdx), legCoords.size - 1)
                                exitSegMeters = (nextM["length"].dbl() ?: 0.0) * 1000.0
                                mergedExit = true
                            }
                        }
                        val geomDir = roundaboutDirection(legCoords, beginIdx, exitEndIdx)
                        val exitCount = m["roundabout_exit_count"].int()
                        val dir = if (geomDir != null) when (geomDir) {
                            "right", "sharp_right" -> "rb1"
                            "left", "sharp_left" -> "rb3"
                            "uturn" -> "rb4"
                            else -> "rb2"
                        } else if (exitCount != null && exitCount >= 1) "rb${min(exitCount, 4)}" else "rb2"
                        val dist = pendingDistance
                        pendingDistance = segMeters + exitSegMeters
                        turns += RouteTurn(dir, dist, street, coord)
                        if (street.isNotEmpty()) prevStreet = street
                        idx += if (mergedExit) 2 else 1
                        continue
                    }

                    val dir = mapDirection(type)
                    // No false right/left on small lane shifts (< 35°) that stay on the same street.
                    if ((type == 9 || type == 15 || type == 23 || type == 24) && street.isNotEmpty() && street == prevStreet) {
                        val bend = abs(localBendDeg(legCoords, beginIdx))
                        if (bend < 35) {
                            pendingDistance += segMeters
                            idx += 1
                            continue
                        }
                    }
                    // Fold straight "continue" maneuvers on the same street into the next real turn.
                    if (dir == "straight" && (type == 8 || type == 22) && street.isNotEmpty() && street == prevStreet) {
                        pendingDistance += segMeters
                        idx += 1
                        continue
                    }
                    val dist = pendingDistance
                    pendingDistance = segMeters
                    turns += RouteTurn(if (dir == "arrive") "arrive" else dir, dist, street, coord)
                    if (street.isNotEmpty()) prevStreet = street
                    idx += 1
                }
            }

            if (allCoords.size < 2) return null
            if (turns.lastOrNull()?.direction != "arrive") {
                turns += RouteTurn("arrive", pendingDistance, "", allCoords.last())
            }
            return RouteResult(allCoords, totalMeters, totalSeconds, turns, RouteSource.VALHALLA)
        }

        private fun roundaboutDirection(coords: List<LatLon>, enterIdx: Int, exitIdx: Int): String? {
            if (coords.size < 3 || enterIdx <= 0) return null
            // Skip ~15 m entry flare at the curb; measure the incoming road 55 m -> 15 m before entry.
            val enterPt = coords[enterIdx]
            var inEnd = enterIdx
            while (inEnd > 0 && approxMeters(coords[inEnd], enterPt) < 15) inEnd -= 1
            var inStart = max(0, inEnd - 1)
            while (inStart > 0 && approxMeters(coords[inStart], coords[inEnd]) < 40) inStart -= 1
            val inBearing = when {
                approxMeters(coords[inStart], coords[inEnd]) >= 6 -> bearingDeg(coords[inStart], coords[inEnd])
                approxMeters(coords[inStart], enterPt) >= 6 -> bearingDeg(coords[inStart], enterPt)
                else -> return null
            }

            // Skip ~15 m exit flare; measure the outgoing road 15 m -> 55 m after exit.
            val exitAnchor = min(max(enterIdx + 1, exitIdx), coords.size - 1)
            val exitAnchorPt = coords[exitAnchor]
            var outStart = exitAnchor
            while (outStart < coords.size - 1 && approxMeters(exitAnchorPt, coords[outStart]) < 15) outStart += 1
            var outEnd = min(coords.size - 1, outStart + 1)
            while (outEnd < coords.size - 1 && approxMeters(coords[outStart], coords[outEnd]) < 40) outEnd += 1
            val outBearing = when {
                outEnd > outStart && approxMeters(coords[outStart], coords[outEnd]) >= 6 ->
                    bearingDeg(coords[outStart], coords[outEnd])
                outEnd > exitAnchor && approxMeters(exitAnchorPt, coords[outEnd]) >= 6 ->
                    bearingDeg(exitAnchorPt, coords[outEnd])
                else -> return null
            }
            var delta = (outBearing - inBearing) % 360
            if (delta > 180) delta -= 360
            if (delta < -180) delta += 360
            return when {
                abs(delta) >= 155 -> "uturn"
                delta >= 125 -> "sharp_right"
                delta >= 50 -> "right"
                delta <= -125 -> "sharp_left"
                delta <= -50 -> "left"
                else -> "straight"
            }
        }

        private fun localBendDeg(coords: List<LatLon>, idx: Int): Double {
            if (coords.size < 3) return 0.0
            val pt = coords[idx]
            var inIdx = max(0, idx - 1)
            while (inIdx > 0 && approxMeters(coords[inIdx], pt) < 25) inIdx -= 1
            var outIdx = min(coords.size - 1, idx + 1)
            while (outIdx < coords.size - 1 && approxMeters(pt, coords[outIdx]) < 25) outIdx += 1
            var delta = (bearingDeg(pt, coords[outIdx]) - bearingDeg(coords[inIdx], pt)) % 360
            if (delta > 180) delta -= 360
            if (delta < -180) delta += 360
            return delta
        }

        private fun approxMeters(a: LatLon, b: LatLon): Double {
            val dy = (b.lat - a.lat) * 111_320.0
            val dx = (b.lon - a.lon) * 111_320.0 * cos(a.lat * Math.PI / 180.0)
            return hypot(dx, dy)
        }

        private fun bearingDeg(a: LatLon, b: LatLon): Double {
            val dy = (b.lat - a.lat) * 111_320.0
            val dx = (b.lon - a.lon) * 111_320.0 * cos(a.lat * Math.PI / 180.0)
            return atan2(dx, dy) * 180.0 / Math.PI
        }

        /** Valhalla maneuver type codes (1..37) to GoVia's 7 turn directions. */
        private fun mapDirection(type: Int): String = when (type) {
            4, 5, 6 -> "arrive"
            12 -> "uturn_right"
            13 -> "uturn_left"
            11, 21 -> "sharp_right"
            14, 17 -> "sharp_left"
            9, 10, 20, 23 -> "right"
            15, 16, 18, 24 -> "left"
            else -> "straight"
        }

        /** Decodes Valhalla's precision-6 encoded polyline. */
        fun decodePolyline6(encoded: String): List<LatLon> {
            val coords = mutableListOf<LatLon>()
            val bytes = encoded.toByteArray(Charsets.UTF_8)
            var i = 0
            var lat = 0L
            var lon = 0L
            fun next(): Long {
                var shift = 0
                var result = 0L
                var b = 0L
                do {
                    if (i >= bytes.size) break
                    b = (bytes[i].toLong() and 0xFF) - 63
                    i += 1
                    result = result or ((b and 0x1F) shl shift)
                    shift += 5
                } while (b >= 0x20)
                return if ((result and 1L) != 0L) (result shr 1).inv() else (result shr 1)
            }
            while (i < bytes.size) {
                lat += next()
                lon += next()
                coords += LatLon(lat.toDouble() / 1e6, lon.toDouble() / 1e6)
            }
            return coords
        }
    }
}
