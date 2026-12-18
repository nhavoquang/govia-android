package com.nhavo.govia.core.routing

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.model.RouteSource
import com.nhavo.govia.core.model.RouteTurn
import com.nhavo.govia.core.model.TravelMode
import com.nhavo.govia.core.search.HttpFetcher
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Routing failures (port of iOS `RoutingError`). Network problems stay [IOException]s. */
sealed class RoutingException(message: String) : Exception(message) {
    /** No route to this place. */
    class NoRoute : RoutingException("no route")

    /** The router answered with an error code; [detail] is its message (or the code). */
    class Server(val detail: String) : RoutingException("routing server: $detail")

    /** The answer was not a valid OSRM response (iOS: `DecodingError`). */
    class BadAnswer(reason: String) : RoutingException("bad routing answer: $reason")
}

/**
 * Calls the open-source OSRM router (port of iOS `RoutingService`, govia-ios d02126e).
 * The FOSSGIS servers are free for fair use. When an offline Vietnam region is downloaded, [offline]
 * (on-device Valhalla) is tried first, like iOS; any failure there falls back to OSRM.
 */
class RoutingService(
    private val http: HttpFetcher,
    private val baseUrl: String = "https://routing.openstreetmap.de",
    private val offline: ValhallaRouter? = null,
    /** FOSSGIS Valhalla server, asked before OSRM: it has a real motorbike profile ("motorcycle"). */
    private val valhallaUrl: String = "https://valhalla1.openstreetmap.de/route",
    private val vietnamese: () -> Boolean = { true },
) {
    /** Routes from the online Valhalla server; null when it is down, busy or finds nothing (then OSRM is asked). */
    private suspend fun onlineValhalla(
        from: LatLon, to: LatLon, vias: List<Pair<LatLon, Double>> = emptyList(), mode: TravelMode, heading: Double?, alternates: Int,
    ): List<RouteResult>? {
        return try {
            val body = ValhallaRouter.buildRequestJson(from, to, vias, mode, heading, alternates, vietnamese())
            // Not long: OSRM is still there, or even a map on the phone.
            val hasFallback = offline?.hasOnlyMapWithGaps(from, to) == true
            val r = http.postJson(valhallaUrl, body, timeoutMs = if (hasFallback) 4_000 else 8_000, maxBytes = MAX_BYTES)
            if (r.code != 200) return null
            ValhallaRouter.parseAll(r.body).map { it.copy(source = RouteSource.VALHALLA_ONLINE) }.takeIf { it.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** iOS `try? await ValhallaRouter...`: any offline failure means "ask OSRM". */
    private suspend fun <T> tryOffline(block: suspend (ValhallaRouter) -> T): T? {
        val router = offline?.takeIf { it.isAvailable } ?: return null
        return try {
            block(router)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Asks the downloaded province packs for a trip whose main roads they do not all have. Only after the online
     * Valhalla failed: that one knows every road. Before OSRM, which routes motorbikes as cars (iOS `offlineWithGaps`).
     */
    private suspend fun <T> offlineWithGaps(block: suspend (ValhallaRouter) -> T): T? = tryOffline(block)

    /**
     * [heading] (degrees, 0 = north) is the direction the rider is moving. When given, OSRM must
     * start on a road going that way, so a reroute continues ahead instead of asking for a U-turn.
     * If no road fits that heading, the route is asked again without it.
     */
    suspend fun route(from: LatLon, to: LatLon, mode: TravelMode, heading: Double? = null): RouteResult {
        tryOffline { it.route(from, to, mode, heading) }?.let { return calibrateVietnamDuration(it, mode) }
        if (heading != null) onlineValhalla(from, to, mode = mode, heading = heading, alternates = 0)?.firstOrNull()
            ?.let { return calibrateVietnamDuration(it, mode) }
        onlineValhalla(from, to, mode = mode, heading = null, alternates = 0)?.firstOrNull()
            ?.let { return calibrateVietnamDuration(it, mode) }
        offlineWithGaps { it.route(from, to, mode, heading, withGaps = true) }?.let { return calibrateVietnamDuration(it, mode) }
        if (heading != null) {
            try {
                return calibrateVietnamDuration(parse(download(url(baseUrl, from, to, mode, heading))), mode)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw e // network problem: asking again without heading will not help
            } catch (_: RoutingException) {
                // NoSegment / NoRoute with that heading: fall through.
            }
        }
        return calibrateVietnamDuration(parse(download(url(baseUrl, from, to, mode, null))), mode)
    }

    /**
     * Up to [MAX_ALTERNATIVES] different routes, the fastest first, so the rider can pick one.
     * OSRM often finds only one or two in a small area; the list is never empty.
     */
    suspend fun routes(from: LatLon, to: LatLon, mode: TravelMode): List<RouteResult> {
        tryOffline { it.routes(from, to, mode) }?.takeIf { it.isNotEmpty() }?.let { offline ->
            return filterReasonableAlternatives(offline.map { calibrateVietnamDuration(it, mode) })
        }
        onlineValhalla(from, to, mode = mode, heading = null, alternates = 2)?.let { online ->
            return filterReasonableAlternatives(online.map { calibrateVietnamDuration(it, mode) })
        }
        offlineWithGaps { it.routes(from, to, mode, withGaps = true) }?.takeIf { it.isNotEmpty() }?.let { offline ->
            return filterReasonableAlternatives(offline.map { calibrateVietnamDuration(it, mode) })
        }
        val raw = parseAll(download(url(baseUrl, from, to, mode, null, alternatives = true)))
        return filterReasonableAlternatives(raw.map { calibrateVietnamDuration(it, mode) })
    }

    /**
     * A route that passes [vias] (each with the direction to pass it in, degrees), in order.
     * Used to follow another router's path on OpenStreetMap roads.
     */
    suspend fun route(from: LatLon, to: LatLon, vias: List<Pair<LatLon, Double>>, mode: TravelMode): RouteResult {
        tryOffline { it.route(from, to, vias, mode) }?.let { return calibrateVietnamDuration(it, mode) }
        onlineValhalla(from, to, vias, mode, heading = null, alternates = 0)?.firstOrNull()?.let { return calibrateVietnamDuration(it, mode) }
        offlineWithGaps { it.route(from, to, vias, mode, withGaps = true) }?.let { return calibrateVietnamDuration(it, mode) }
        return calibrateVietnamDuration(parse(download(viaUrl(baseUrl, from, to, vias, mode))), mode)
    }

    /** iOS does not look at the HTTP status: OSRM errors come as JSON bodies with a `code`. */
    private suspend fun download(url: String): String =
        http.get(url, timeoutMs = TIMEOUT_MS, maxBytes = MAX_BYTES).body

    companion object {
        /**
         * When the router began the route away from the rider (on a road it does not know or may not use), the route
         * starts at the rider: a straight piece to where the router began it, so the phone, the watch and the
         * off-route check agree that the rider is on the route (iOS `NavModel.joined`).
         */
        fun joined(r: RouteResult, start: LatLon): RouteResult {
            val first = r.coordinates.firstOrNull() ?: return r
            val dLat = (first.lat - start.lat) * 111_320.0
            val dLon = (first.lon - start.lon) * 111_320.0 * kotlin.math.cos(start.lat * Math.PI / 180)
            val gap = kotlin.math.sqrt(dLat * dLat + dLon * dLon)
            if (gap <= 25 || gap >= 300) return r
            val turns = if (r.turns.isEmpty()) r.turns else listOf(r.turns[0].copy(distance = r.turns[0].distance + gap)) + r.turns.drop(1)
            return r.copy(coordinates = listOf(start) + r.coordinates, distance = r.distance + gap, duration = r.duration + gap / 4, turns = turns)
        }

        const val MAX_ALTERNATIVES = 3
        const val TIMEOUT_MS = 20_000

        /** Long routes with full geometry and steps reach a few MB; iOS has no limit. */
        const val MAX_BYTES = 32_000_000

        /**
         * Adjusts raw router ETA (OSRM assumes free-flow maxspeed) to realistic Vietnam urban/suburban
         * riding and driving times (traffic lights, intersections, turns and urban average speeds).
         */
        fun calibrateVietnamDuration(route: RouteResult, mode: TravelMode): RouteResult {
            val distM = max(1.0, route.distance)
            // Smooth blend between urban factor (<= 12 km) and highway factor (> 25 km).
            val urbanRatio = max(0.0, min(1.0, (25_000.0 - distM) / 13_000.0))
            val urbanFactor = if (mode == TravelMode.MOTO) 1.48 else 1.42
            val highwayFactor = if (mode == TravelMode.MOTO) 1.24 else 1.18
            val factor = highwayFactor + (urbanFactor - highwayFactor) * urbanRatio

            val realTurns = route.turns.count { it.direction != "arrive" && it.direction != "straight" }
            val intersectionPenalty = realTurns.toDouble() * 12.0

            // Cap unrealistic urban average speed (<= 30 km/h motorbike, <= 33 km/h car inside cities).
            val maxAvgMps = if (mode == TravelMode.MOTO) {
                30.0 / 3.6 + (1.0 - urbanRatio) * (20.0 / 3.6)
            } else {
                33.0 / 3.6 + (1.0 - urbanRatio) * (27.0 / 3.6)
            }
            val minRealisticSec = distM / maxAvgMps

            val scaled = route.duration * factor + intersectionPenalty
            return route.copy(duration = max(scaled, minRealisticSec))
        }

        /**
         * Same as iOS: shortest first, at most 3, and only routes within ~10% (+250 m for very short trips)
         * of the shortest one, dropping big detours (e.g. 10 km vs 16 km).
         */
        fun filterReasonableAlternatives(routes: List<RouteResult>): List<RouteResult> {
            if (routes.size <= 1) return routes
            val sorted = routes.sortedBy { it.distance }
            val maxAllowedDist = sorted[0].distance * 1.10 + 250.0
            return sorted.filter { it.distance <= maxAllowedDist }.take(MAX_ALTERNATIVES)
        }

        fun viaUrl(base: String, from: LatLon, to: LatLon, vias: List<Pair<LatLon, Double>>, mode: TravelMode): String {
            val points = listOf(from) + vias.map { it.first } + listOf(to)
            val coords = points.joinToString(";") { "${fixed6(it.lon)},${fixed6(it.lat)}" }
            // Each via point is passed in the given direction (±45°) and snapped within 30 m;
            // continue_straight stops OSRM from turning around at a via point.
            val bearings = (listOf("") + vias.map { "${normDeg(it.second)},45" } + listOf("")).joinToString(";")
            val radiuses = (listOf("unlimited") + vias.map { "30" } + listOf("unlimited")).joinToString(";")
            val query = "?overview=full&geometries=geojson&steps=true&continue_straight=true" +
                "&bearings=$bearings&radiuses=$radiuses"
            return "$base/routed-${mode.osrmProfile}/route/v1/driving/$coords$query"
        }

        fun url(base: String, from: LatLon, to: LatLon, mode: TravelMode, heading: Double?, alternatives: Boolean = false): String {
            val coords = "${fixed6(from.lon)},${fixed6(from.lat)};${fixed6(to.lon)},${fixed6(to.lat)}"
            var query = "?overview=full&geometries=geojson&steps=true"
            if (heading != null && heading.isFinite()) {
                // ±60° around the heading for the start, any direction at the destination;
                // snap the start within 40 m so a GPS fix beside the road still finds it.
                query += "&bearings=${normDeg(heading)},60;&radiuses=40;unlimited"
            }
            if (alternatives) query += "&alternatives=$MAX_ALTERNATIVES"
            return "$base/routed-${mode.osrmProfile}/route/v1/driving/$coords$query"
        }

        fun parse(body: String): RouteResult = parseAll(body)[0]

        /** Every route in the answer, in OSRM's order (fastest first), at most [MAX_ALTERNATIVES]. */
        fun parseAll(body: String): List<RouteResult> {
            val response = OsrmJson.decode(body)
            if (response.code != "Ok") throw RoutingException.Server(response.message ?: response.code)
            val routes = (response.routes ?: emptyList()).take(MAX_ALTERNATIVES).map(::convert)
            if (routes.isEmpty()) throw RoutingException.NoRoute()
            return routes
        }

        fun direction(type: String, modifier: String?): String {
            if (type == "arrive") return "arrive"
            return when (modifier ?: "straight") {
                "left", "slight left" -> "left"
                "right", "slight right" -> "right"
                "sharp left" -> "sharp_left"
                "sharp right" -> "sharp_right"
                "uturn" -> "uturn_left"
                else -> "straight"
            }
        }

        private fun convert(route: OsrmJson.Route): RouteResult {
            val coordinates = route.coordinates.mapNotNull { pair -> if (pair.size >= 2) LatLon(pair[1], pair[0]) else null }

            // OSRM step k: maneuver at its start, then `distance` metres along `name`.
            // Watch turn k: travel steps[k].distance, then steps[k+1].maneuver onto steps[k+1].name.
            // A route through via points has one leg per stretch. A via point is not a real stop:
            // drop its "arrive" and turn its "depart" into "keep going" so its length is kept.
            val steps = ArrayList<OsrmJson.Step>()
            val lastLeg = route.legs.size - 1
            for ((index, leg) in route.legs.withIndex()) {
                for (step in leg) {
                    if (index < lastLeg && step.type == "arrive") continue
                    if (index > 0 && step.type == "depart") {
                        steps += OsrmJson.Step(step.distance, step.name, "continue", "straight", step.location)
                        continue
                    }
                    steps += step
                }
            }
            val turns = ArrayList<RouteTurn>()
            var pending = 0.0
            if (steps.size >= 2) {
                for (k in 0 until steps.size - 1) {
                    pending += steps[k].distance
                    val next = steps[k + 1]
                    val mType = next.type
                    val mMod = next.modifier

                    // Roundabout exit is always a right-hand bend onto the exit road; the entry maneuver
                    // already emitted the true entry->exit direction, so never emit a duplicate turn here.
                    if (mType == "exit roundabout" || mType == "exit rotary") continue

                    var dir = direction(mType, mMod)
                    var streetName = next.name
                    val loc = next.location
                    val turnCoord = LatLon(if (loc.size > 1) loc[1] else 0.0, loc.firstOrNull() ?: 0.0)

                    if (mType == "roundabout" || mType == "rotary" || mType == "roundabout turn") {
                        // Always infer the true entry->exit turn direction from road geometry; router exit
                        // counts do not map to compass directions (e.g. slip-road right turns make straight
                        // exit #1, and 5/6-way roundabouts push straight/left to exit #3/#4).
                        // Watch 2.5D/text/icons encode rb1=right, rb2=straight, rb3=left, rb4=uturn.
                        var exitCoord: LatLon? = null
                        if (k + 2 < steps.size) {
                            val after = steps[k + 2]
                            if (after.type == "exit roundabout" || after.type == "exit rotary") {
                                if (after.location.size > 1) exitCoord = LatLon(after.location[1], after.location[0])
                                if (streetName.isEmpty() && after.name.isNotEmpty()) streetName = after.name
                            }
                        }
                        val geomDir = if (loc.size > 1) inferRoundaboutDirection(coordinates, turnCoord, exitCoord) else null
                        val ex = next.exit
                        dir = if (geomDir != null) when (geomDir) {
                            "right", "sharp_right" -> "rb1"
                            "left", "sharp_left" -> "rb3"
                            "uturn" -> "rb4"
                            else -> "rb2"
                        } else if (ex != null && ex >= 1) "rb${min(ex, 4)}" else "rb2"
                    } else if ((mMod == "slight right" || mMod == "slight left") &&
                        ((streetName.isNotEmpty() && streetName == steps[k].name) || mType == "continue" || mType == "new name") &&
                        loc.size > 1
                    ) {
                        // Ignore minor lane shifts / underpass bypass bends (< 35 deg) on the same street.
                        val bend = abs(localTurnDelta(coordinates, turnCoord))
                        if (bend < 35) dir = "straight"
                    }

                    val isNoise = (mType == "new name" || mType == "continue") && dir == "straight"
                    if (isNoise) continue // same road keeps going: fold its length into the next real turn
                    // Suppress redundant "straight" turn when staying on the exact same street (non-roundabout).
                    if (dir == "straight" && mType != "roundabout" && mType != "rotary" && mType != "roundabout turn" &&
                        streetName.isNotEmpty() && streetName == steps[k].name
                    ) continue
                    turns += RouteTurn(dir, pending, streetName, turnCoord)
                    pending = 0.0
                }
            }
            return RouteResult(coordinates, route.distance, route.duration, turns)
        }

        private fun distM(a: LatLon, b: LatLon): Double =
            hypot((b.lat - a.lat) * 111_320.0, (b.lon - a.lon) * 111_320.0 * cos(a.lat * Math.PI / 180.0))

        private fun brg(a: LatLon, b: LatLon): Double {
            val dy = (b.lat - a.lat) * 111_320.0
            val dx = (b.lon - a.lon) * 111_320.0 * cos(a.lat * Math.PI / 180.0)
            return atan2(dx, dy) * 180.0 / Math.PI
        }

        /** Distance from [target] to [c], measured with the cosine at the target (as iOS does). */
        private fun distFrom(target: LatLon, c: LatLon): Double =
            hypot((c.lat - target.lat) * 111_320.0, (c.lon - target.lon) * 111_320.0 * cos(target.lat * Math.PI / 180.0))

        private fun wrap180(d: Double): Double {
            var delta = d % 360 // Swift truncatingRemainder
            if (delta > 180) delta -= 360
            if (delta < -180) delta += 360
            return delta
        }

        private fun localTurnDelta(coordinates: List<LatLon>, target: LatLon): Double {
            if (coordinates.size < 4) return 0.0
            var bestIdx = 0
            var bestDist = Double.MAX_VALUE
            for ((i, c) in coordinates.withIndex()) {
                val d = distFrom(target, c)
                if (d < bestDist) { bestDist = d; bestIdx = i }
            }
            var inIdx = max(0, bestIdx - 1)
            while (inIdx > 0 && distM(coordinates[inIdx], coordinates[bestIdx]) < 25) inIdx -= 1
            var outIdx = min(coordinates.size - 1, bestIdx + 1)
            while (outIdx < coordinates.size - 1 && distM(coordinates[bestIdx], coordinates[outIdx]) < 25) outIdx += 1
            return wrap180(brg(coordinates[bestIdx], coordinates[outIdx]) - brg(coordinates[inIdx], coordinates[bestIdx]))
        }

        private fun inferRoundaboutDirection(coordinates: List<LatLon>, target: LatLon, exitAt: LatLon?): String? {
            if (coordinates.size < 4) return null
            fun nearestIdx(pt: LatLon, startIdx: Int = 0): Int {
                var best = startIdx
                var bestD = Double.MAX_VALUE
                for (i in startIdx until coordinates.size) {
                    val d = distFrom(pt, coordinates[i])
                    if (d < bestD) { bestD = d; best = i }
                }
                return best
            }
            val bestIdx = nearestIdx(target)
            if (bestIdx <= 0) return null
            // Skip ~15 m entry flare right at the roundabout curb; measure the incoming road 55 m -> 15 m before entry.
            var inEnd = bestIdx
            while (inEnd > 0 && distM(coordinates[inEnd], coordinates[bestIdx]) < 15) inEnd -= 1
            var inStart = max(0, inEnd - 1)
            while (inStart > 0 && distM(coordinates[inStart], coordinates[inEnd]) < 40) inStart -= 1
            val inBearing = when {
                distM(coordinates[inStart], coordinates[inEnd]) >= 6 -> brg(coordinates[inStart], coordinates[inEnd])
                distM(coordinates[inStart], coordinates[bestIdx]) >= 6 -> brg(coordinates[inStart], coordinates[bestIdx])
                else -> return null
            }

            var exitAnchor: Int
            if (exitAt != null) {
                exitAnchor = min(coordinates.size - 1, max(bestIdx + 1, nearestIdx(exitAt, bestIdx)))
            } else {
                exitAnchor = min(coordinates.size - 1, bestIdx + 1)
                while (exitAnchor < coordinates.size - 1 && distM(coordinates[bestIdx], coordinates[exitAnchor]) < 45) exitAnchor += 1
            }
            // Skip ~15 m exit flare; measure the outgoing road 15 m -> 55 m after the exit.
            var outStart = exitAnchor
            while (outStart < coordinates.size - 1 && distM(coordinates[exitAnchor], coordinates[outStart]) < 15) outStart += 1
            var outEnd = min(coordinates.size - 1, outStart + 1)
            while (outEnd < coordinates.size - 1 && distM(coordinates[outStart], coordinates[outEnd]) < 40) outEnd += 1
            val outBearing = when {
                distM(coordinates[outStart], coordinates[outEnd]) >= 6 -> brg(coordinates[outStart], coordinates[outEnd])
                distM(coordinates[exitAnchor], coordinates[outEnd]) >= 6 -> brg(coordinates[exitAnchor], coordinates[outEnd])
                else -> return null
            }

            val delta = wrap180(outBearing - inBearing)
            return when {
                abs(delta) >= 155 -> "uturn"
                delta >= 125 -> "sharp_right"
                delta >= 50 -> "right"
                delta <= -125 -> "sharp_left"
                delta <= -50 -> "left"
                else -> "straight"
            }
        }

        /** Swift `(Int(h.rounded()) % 360 + 360) % 360`: rounds half away from zero. */
        private fun normDeg(h: Double): Int {
            val a = abs(h)
            val f = floor(a)
            val r = if (a - f >= 0.5) f + 1 else f
            val i = (if (h < 0) -r else r).toInt()
            return (i % 360 + 360) % 360
        }

        /** Swift `String(format: "%.6f", d)`: exact binary value, ties to even, keeps "-0.000000". */
        private fun fixed6(d: Double): String {
            val s = BigDecimal(d).setScale(6, RoundingMode.HALF_EVEN).toPlainString()
            val negative = d < 0 || (d == 0.0 && 1.0 / d < 0)
            return if (negative && !s.startsWith("-")) "-$s" else s
        }
    }
}
