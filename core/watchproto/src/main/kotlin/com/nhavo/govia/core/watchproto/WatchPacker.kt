package com.nhavo.govia.core.watchproto

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.MapFeatures
import com.nhavo.govia.core.model.MapPlace
import com.nhavo.govia.core.model.RoadLine
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.model.WaterArea
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A projected point in metres (doubles), x east, y north. */
data class P(val x: Double, val y: Double)

/**
 * Converts a route into the watch format and splits it into small JSON messages.
 *
 * Line-for-line port of govia-ios `WatchPacker.swift` (commit d02126e). The output must stay
 * byte-identical to iOS: `WatchPackerGoldenTest` checks it against vectors produced by the Swift code.
 * Do not "improve" anything here without changing iOS and the watch the same way.
 */
object WatchPacker {
    const val MAX_MESSAGE_BYTES = 900
    const val FORMAT_VERSION = 2
    /** Budget for road coordinates sent to the watch (the lite JS heap is small). */
    const val MAX_ROAD_POINTS = 2500
    const val MAX_WATER_POINTS = 600
    const val MAX_GREEN_POINTS = 500
    const val MAX_LABELS = 60
    const val MAX_PLACES = 8
    /** Area names (phường, khu) are only a hint; street names matter more. */
    const val MAX_AREAS = 3

    // MARK: Projection

    fun project(c: LatLon, origin: LatLon): P {
        val x = (c.lon - origin.lon) * cos(origin.lat * Math.PI / 180) * 111_320
        val y = (c.lat - origin.lat) * 110_540
        return P(x, y)
    }

    private fun P.toXY() = XY(x.roundInt(), y.roundInt())

    // MARK: Building

    fun build(route: RouteResult, features: MapFeatures): WatchRoute? {
        val roads = features.roads
        val origin = route.coordinates.firstOrNull() ?: return null
        val projected = route.coordinates.map { project(it, origin) }
        val keep = simplifyIndices(projected, 4.0)
        val simple = keep.map { projected[it] }
        val routeInts = simple.map { it.toXY() }

        // Attach each turn to the nearest simplified vertex, never going backwards.
        val turns = ArrayList<WatchRoute.Turn>()
        var searchFrom = 0
        for (turn in route.turns) {
            val p = project(turn.location, origin)
            var best = searchFrom
            var bestD = Double.MAX_VALUE
            for (i in searchFrom until simple.size) {
                val dx = simple[i].x - p.x
                val dy = simple[i].y - p.y
                val d = dx * dx + dy * dy
                if (d < bestD) {
                    bestD = d
                    best = i
                }
            }
            searchFrom = best
            turns.add(WatchRoute.Turn(turn.direction, turn.distance.roundInt(), turn.street, best))
        }
        if (turns.isNotEmpty() && turns.last().direction == "arrive") {
            turns[turns.size - 1] = turns.last().copy(at = max(0, routeInts.size - 1))
        }

        val (watchRoads, keptRoads) = fitRoads(roads, origin)

        return WatchRoute(
            origin = origin,
            totalMeters = route.distance.roundInt(),
            durationSeconds = route.duration.roundInt(),
            route = routeInts,
            turns = turns,
            roads = watchRoads,
            // Names only for roads the watch will draw, so no name floats over an empty spot.
            names = labels(keptRoads, origin, simple),
            water = water(features.water, origin, simple),
            green = water(features.green, origin, simple, margin = 250.0, maxPoints = MAX_GREEN_POINTS),
            places = places(features.places, origin, simple),
            speeds = speedLimits(simple, roads, origin),
        )
    }

    // MARK: Speed limits

    /**
     * Walks the route every 20 m and takes the limit of the nearest parallel road (within 12 m)
     * that has one. A new value must hold for two samples in a row, so crossings do not flicker.
     */
    fun speedLimits(route: List<P>, roads: List<RoadLine>, origin: LatLon): List<SpeedAt> {
        val limited = roads.mapNotNull { road ->
            val limit = road.maxspeed
            if (limit == null || road.points.size < 2) null
            else Pair(road.points.map { project(it, origin) }, limit)
        }
        if (route.size < 2 || limited.isEmpty()) return emptyList()

        val samples = ArrayList<Pair<Double, Int>>()   // (metres along, km/h or 0)
        var along = 0.0
        for (i in 1 until route.size) {
            val a = route[i - 1]
            val b = route[i]
            val len = hypot(b.x - a.x, b.y - a.y)
            if (len <= 0.5) continue
            val ux = (b.x - a.x) / len
            val uy = (b.y - a.y) / len
            var d = 0.0
            while (d < len) {
                val p = P(a.x + ux * d, a.y + uy * d)
                var best = 12.0
                var value = 0
                for ((pts, limit) in limited) {
                    for (j in 1 until pts.size) {
                        val dist = segmentDistance(p, pts[j - 1], pts[j])
                        if (dist >= best) continue
                        val sx = pts[j].x - pts[j - 1].x
                        val sy = pts[j].y - pts[j - 1].y
                        val sl = hypot(sx, sy)
                        if (!(sl > 0.5 && abs((sx * ux + sy * uy) / sl) > 0.8)) continue
                        best = dist
                        value = limit
                    }
                }
                samples.add(Pair(along + d, value))
                d += 20
            }
            along += len
        }

        val out = ArrayList<SpeedAt>()
        var current = -1
        for (k in samples.indices) {
            val v = samples[k].second
            if (v == current) continue
            val holds = k + 1 >= samples.size || samples[k + 1].second == v
            if (!(holds || current == -1)) continue
            current = v
            out.add(SpeedAt(samples[k].first.roundInt(), v))
        }
        if (out.size == 1 && out[0].kmh == 0) return emptyList()
        return out
    }

    // MARK: Places

    /** Places within 600 m (areas) or 200 m (landmarks) of the route, nearest first, one per name. */
    fun places(all: List<MapPlace>, origin: LatLon, route: List<P>): List<WatchRoute.Place> {
        if (route.isEmpty()) return emptyList()
        val seen = HashSet<String>()
        val scored = ArrayList<Pair<WatchRoute.Place, Double>>()
        for (place in all) {
            val name = prefixGraphemes(place.name, 24)
            if (name.isEmpty() || !seen.add(place.kind + name)) continue
            val p = project(place.location, origin)
            var best = hypot(p.x - route[0].x, p.y - route[0].y)
            for (i in 1 until route.size) best = min(best, segmentDistance(p, route[i - 1], route[i]))
            if (best > (if (place.kind == "a") 600.0 else 200.0)) continue
            // Areas give the most orientation, so they get a 150 m head start.
            scored.add(
                Pair(
                    WatchRoute.Place(place.kind, name, p.x.roundInt(), p.y.roundInt()),
                    best - (if (place.kind == "a") 150 else 0),
                ),
            )
        }
        var areas = 0
        val out = ArrayList<WatchRoute.Place>()
        for ((place, _) in scored.sortedBy { it.second }) {
            if (out.size >= MAX_PLACES) continue
            if (place.kind == "a") {
                if (areas >= MAX_AREAS) continue
                areas += 1
            }
            out.add(place)
        }
        return out
    }

    /**
     * Bigger roads first, until the point budget is used. Returns the packed roads and the source
     * roads that made it in (labels must only use these).
     */
    fun fitRoads(
        roads: List<RoadLine>,
        origin: LatLon,
        maxPoints: Int = MAX_ROAD_POINTS,
    ): Pair<List<WatchRoute.Road>, List<RoadLine>> {
        val packed = ArrayList<WatchRoute.Road>()
        val kept = ArrayList<RoadLine>()
        var budget = maxPoints
        for (road in roads.sortedByDescending { it.cls }) {
            val pts = road.points.map { project(it, origin) }
            val idx = simplifyIndices(pts, 8.0)
            if (idx.size < 2 || idx.size > budget) continue
            budget -= idx.size
            packed.add(WatchRoute.Road(road.cls, idx.map { pts[it].toXY() }))
            kept.add(road)
        }
        return Pair(packed, kept)
    }

    /**
     * Street-name stretches: every ~450 m along each named street (ways with the same name joined), a ~400 m
     * piece of its line (at least 300 m from another label with the same name). Bigger roads win when over budget.
     */
    fun labels(roads: List<RoadLine>, origin: LatLon, route: List<P>): List<WatchRoute.Label> {
        val out = ArrayList<WatchRoute.Label>()
        data class Centre(val name: String, val x: Double, val y: Double)
        val centres = ArrayList<Centre>()
        // OSM splits one street into many short ways; join them first so long names have room.
        for (road in joinNamed(roads)) {
            val raw = road.name
            if (raw.isNullOrEmpty()) continue
            val name = prefixGraphemes(raw, 28)
            val pts = road.points.map { project(it, origin) }
            val cumulative = ArrayList<Double>(pts.size).apply { add(0.0) }
            for (i in 1 until pts.size) {
                cumulative.add(cumulative[i - 1] + hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y))
            }
            val total = cumulative.lastOrNull() ?: 0.0
            if (total < 35) continue
            val window = min(400.0, total)
            // Centre the first stretch where the street comes closest to the route (that is where the
            // watch looks), then repeat every 450 m both ways.
            var nearest = 0.0
            var nearestD = Double.MAX_VALUE
            for ((i, p) in pts.withIndex()) {
                var d = Double.MAX_VALUE
                for (j in 1 until max(2, route.size)) {
                    if (j < route.size) d = min(d, segmentDistance(p, route[j - 1], route[j]))
                }
                if (d < nearestD) {
                    nearestD = d
                    nearest = cumulative[i]
                }
            }
            val first = min(max(0.0, nearest - window / 2), total - window)
            val starts = arrayListOf(first)
            var a = first - 450
            while (a >= -window / 2) { starts.add(max(0.0, a)); a -= 450 }
            a = first + 450
            while (a + window / 2 <= total) { starts.add(min(a, total - window)); a += 450 }
            for (start in starts) {
                val piece = slice(pts, cumulative, start, start + window)
                if (piece.size < 2) continue
                val mid = piece[piece.size / 2]
                if (centres.any { it.name == name && hypot(it.x - mid.x, it.y - mid.y) < 300 }) continue
                centres.add(Centre(name, mid.x, mid.y))
                // At most 10 points, but always the WHOLE stretch: loosen the simplification instead of cutting it short.
                var idx = simplifyIndices(piece, 4.0)
                var tolerance = 8.0
                while (idx.size > 10 && tolerance <= 64) {
                    idx = simplifyIndices(piece, tolerance)
                    tolerance *= 2
                }
                if (idx.size > 10) {
                    val all = idx
                    idx = (0 until 10).map { all[it * (all.size - 1) / 9] }
                }
                out.add(WatchRoute.Label(name, road.cls, idx.map { piece[it].toXY() }))
            }
        }
        // Closest to the route first (that is where the watch looks), bigger roads break ties:
        // each class step counts like 40 m.
        fun score(label: WatchRoute.Label): Double {
            val mid = label.path[label.path.size / 2]
            val p = P(mid.x.toDouble(), mid.y.toDouble())
            var best = Double.MAX_VALUE
            for (i in 1 until max(2, route.size)) {
                if (i < route.size) best = min(best, segmentDistance(p, route[i - 1], route[i]))
            }
            if (route.size == 1) best = hypot(p.x - route[0].x, p.y - route[0].y)
            return best - label.cls.toDouble() * 40
        }
        return out.map { Pair(it, score(it)) }.sortedBy { it.second }.take(MAX_LABELS).map { it.first }
    }

    /**
     * Chains named ways that share an end point (within 2 m) into one line per stretch of street.
     * The joined line keeps the biggest class of its parts. Unnamed roads are dropped.
     */
    fun joinNamed(roads: List<RoadLine>): List<RoadLine> {
        fun near(a: LatLon, b: LatLon) = abs(a.lat - b.lat) < 0.000018 && abs(a.lon - b.lon) < 0.000019
        val byName = HashMap<String, MutableList<RoadLine>>()
        val order = ArrayList<String>()
        for (road in roads) {
            val name = road.name
            if (name.isNullOrEmpty() || road.points.size < 2) continue
            if (byName[name] == null) order.add(name)
            byName.getOrPut(name) { ArrayList() }.add(road)
        }
        val out = ArrayList<RoadLine>()
        for (name in order) {
            val pool = ArrayList(byName[name] ?: emptyList())
            while (pool.isNotEmpty()) {
                var line = pool.removeAt(0)
                var grew = true
                while (grew) {
                    grew = false
                    for (i in pool.indices) {
                        val other = pool[i]
                        val a = line.points
                        val b = other.points
                        val joined: List<LatLon>? = when {
                            near(a.last(), b.first()) -> a + b.drop(1)
                            near(a.last(), b.last()) -> a + b.reversed().drop(1)
                            near(a.first(), b.last()) -> b + a.drop(1)
                            near(a.first(), b.first()) -> b.reversed() + a.drop(1)
                            else -> null
                        }
                        if (joined != null) {
                            line = line.copy(points = joined, cls = max(line.cls, other.cls))
                            pool.removeAt(i)
                            grew = true
                            break
                        }
                    }
                }
                out.add(line)
            }
        }
        // Keep the original "bigger roads first" order.
        return out.sortedByDescending { it.cls }
    }

    /** The part of a polyline between two distances along it. */
    fun slice(pts: List<P>, cumulative: List<Double>, from: Double, to: Double): List<P> {
        fun at(d: Double): P {
            for (i in 1 until pts.size) {
                if (cumulative[i] >= d) {
                    val seg = cumulative[i] - cumulative[i - 1]
                    val f = if (seg > 0) (d - cumulative[i - 1]) / seg else 0.0
                    return P(pts[i - 1].x + (pts[i].x - pts[i - 1].x) * f, pts[i - 1].y + (pts[i].y - pts[i - 1].y) * f)
                }
            }
            return pts[pts.size - 1]
        }
        val out = arrayListOf(at(from))
        for (i in pts.indices) if (cumulative[i] > from && cumulative[i] < to) out.add(pts[i])
        out.add(at(to))
        return out
    }

    /** Water rings clipped to the route's bounding box (+400 m) and simplified at 10 m (more if a ring is too big). */
    fun water(
        areas: List<WaterArea>,
        origin: LatLon,
        around: List<P>,
        margin: Double = 400.0,
        maxPoints: Int = MAX_WATER_POINTS,
    ): List<List<XY>> {
        if (around.isEmpty()) return emptyList()
        val minX = around.minOf { it.x } - margin
        val maxX = around.maxOf { it.x } + margin
        val minY = around.minOf { it.y } - margin
        val maxY = around.maxOf { it.y } + margin
        val out = ArrayList<List<XY>>()
        var budget = maxPoints
        for (area in areas) {
            var ring = area.points.map { project(it, origin) }
            // Swift compares the tuples with ==, so 0.0 == -0.0 (Kotlin data-class equals would not).
            if (ring.isNotEmpty() && ring.first().x == ring.last().x && ring.first().y == ring.last().y) {
                ring = ring.dropLast(1)
            }
            ring = clip(ring, minX, maxX, minY, maxY)
            if (ring.size < 3) continue
            // Each ring must fit in one message: simplify harder until it has at most 140 points.
            val closed = ring + ring[0]
            var tolerance = 10.0
            var idx = simplifyIndices(closed, tolerance).filter { it < ring.size }
            while (idx.size > 140 && tolerance < 400) {
                tolerance *= 1.6
                idx = simplifyIndices(closed, tolerance).filter { it < ring.size }
            }
            if (idx.size < 3 || idx.size > budget) continue
            budget -= idx.size
            val r = ring
            out.add(idx.map { r[it].toXY() })
        }
        return out
    }

    /** Sutherland-Hodgman clipping of a polygon against an axis-aligned rectangle. */
    fun clip(poly: List<P>, minX: Double, maxX: Double, minY: Double, maxY: Double): List<P> {
        fun clipEdge(pts: List<P>, inside: (P) -> Boolean, cross: (P, P) -> P): List<P> {
            if (pts.isEmpty()) return emptyList()
            val out = ArrayList<P>()
            var prev = pts.last()
            for (cur in pts) {
                if (inside(cur)) {
                    if (!inside(prev)) out.add(cross(prev, cur))
                    out.add(cur)
                } else if (inside(prev)) {
                    out.add(cross(prev, cur))
                }
                prev = cur
            }
            return out
        }
        fun atX(x: Double): (P, P) -> P = { a, b -> val t = (x - a.x) / (b.x - a.x); P(x, a.y + (b.y - a.y) * t) }
        fun atY(y: Double): (P, P) -> P = { a, b -> val t = (y - a.y) / (b.y - a.y); P(a.x + (b.x - a.x) * t, y) }
        var p = clipEdge(poly, { it.x >= minX }, atX(minX))
        p = clipEdge(p, { it.x <= maxX }, atX(maxX))
        p = clipEdge(p, { it.y >= minY }, atY(minY))
        p = clipEdge(p, { it.y <= maxY }, atY(maxY))
        return p
    }

    /** Douglas-Peucker; returns the indices to keep (always the first and last point). */
    fun simplifyIndices(pts: List<P>, tolerance: Double): List<Int> {
        if (pts.size <= 2) return pts.indices.toList()
        val keep = BooleanArray(pts.size)
        keep[0] = true
        keep[pts.size - 1] = true
        val stack = ArrayList<IntArray>()
        stack.add(intArrayOf(0, pts.size - 1))
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeAt(stack.size - 1)
            if (b <= a + 1) continue
            var maxD = 0.0
            var maxI = a
            for (i in (a + 1) until b) {
                val d = segmentDistance(pts[i], pts[a], pts[b])
                if (d > maxD) {
                    maxD = d
                    maxI = i
                }
            }
            if (maxD > tolerance) {
                keep[maxI] = true
                stack.add(intArrayOf(a, maxI))
                stack.add(intArrayOf(maxI, b))
            }
        }
        return keep.indices.filter { keep[it] }
    }

    fun segmentDistance(p: P, a: P, b: P): Double {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len2 = dx * dx + dy * dy
        var t = if (len2 > 0) ((p.x - a.x) * dx + (p.y - a.y) * dy) / len2 else 0.0
        t = max(0.0, min(1.0, t))
        val ex = a.x + t * dx - p.x
        val ey = a.y + t * dy - p.y
        return sqrt(ex * ex + ey * ey)
    }

    // MARK: Messages

    /**
     * Format v2 (docs/watch-protocol.md). Order: start, turns, route, end, then map detail.
     * The watch can show the preview and start as soon as "end" arrives; the rest only adds map detail.
     * `start.n` counts turns + route messages.
     */
    fun messages(route: WatchRoute, routeId: Int): List<String> {
        val turnMessages = chunk("turns", "d", route.turns.map { t ->
            "[${json(t.direction)},${t.distance},${t.at},${json(t.street)}]"
        })
        val routeMessages = encodeRoute(route.route)
        val roadMessages = encodeRoads(route.roads, routeId)

        val lat = fixed(route.origin.lat, 6)
        val lon = fixed(route.origin.lon, 6)
        val header = StringBuilder("{\"t\":\"start\",\"v\":$FORMAT_VERSION,\"id\":$routeId")
        header.append(",\"o\":[$lat,$lon]")
        header.append(",\"m\":${route.totalMeters},\"s\":${route.durationSeconds}")
        header.append(",\"n\":${turnMessages.size + routeMessages.size}")
        if (route.destinationName.isNotEmpty()) {
            header.append(",\"dst\":").append(json(prefixGraphemes(route.destinationName, 40)))
        }
        header.append(",\"md\":\"${route.mode}\"")
        if (route.wristOffsetDeg != 0) header.append(",\"wo\":${route.wristOffsetDeg}")
        header.append("}")
        val nameMessages = chunk("names", "d", route.names.map { label ->
            val z = StringBuilder()
            var prev = XY(0, 0)
            for (p in label.path) {
                z.append(encodeInt(p.x - prev.x)).append(encodeInt(p.y - prev.y))
                prev = p
            }
            "[${json(label.name)},${label.cls},\"$z\"]"
        }, routeId)
        val waterMessages = encodeWater(route.water, routeId)
        val greenMessages = encodeWater(route.green, routeId, kind = "green")
        val speedMessages = chunk("spd", "d", route.speeds.map { "[${it.meters},${it.kmh}]" }, routeId)
        val placeMessages = chunk("places", "d", route.places.map { p ->
            "[${json(p.kind)},${p.x},${p.y},${json(p.name)}]"
        }, routeId)
        val end = "{\"t\":\"end\",\"id\":$routeId}"
        val all = ArrayList<String>()
        all.add(header.toString())
        all.addAll(turnMessages)
        all.addAll(routeMessages)
        all.add(end)
        // Speed limits first: they matter while driving; the rest only adds map detail.
        all.addAll(speedMessages)
        all.addAll(roadMessages)
        all.addAll(nameMessages)
        all.addAll(waterMessages)
        all.addAll(greenMessages)
        all.addAll(placeMessages)
        return all
    }

    /**
     * Ultra-compact initial payload for real LiteOS watches (64 KB JS heap): respects `roadDetail`
     * (0 = Light: <= 45 main road pts, 0 water; 1 = Medium: <= 90 pts, 0 water; 2 = Full: <= 160 pts,
     * <= 50 water pts) and caps the route at <= 120 vertices.
     */
    /** [lineOnly]: no roads or water, because the map comes as pictures or the watch shows text only (iOS `lineOnly`). */
    fun slimMessages(route: WatchRoute, routeId: Int, roadDetail: Int = 0, lineOnly: Boolean = false): List<String> {
        var slimRoute = route.route
        var slimTurns = route.turns

        // Cap route polyline at ~120 vertices so watch JSON + JS heap stays tiny even during mid-ride reroutes.
        val maxRoutePts = 120
        if (slimRoute.size > maxRoutePts) {
            val pts = slimRoute.map { P(it.x.toDouble(), it.y.toDouble()) }
            var tol = 10.0
            var keep = simplifyIndices(pts, tol)
            while (keep.size > maxRoutePts && tol < 350) {
                tol *= 1.6
                keep = simplifyIndices(pts, tol)
            }
            if (keep.size > maxRoutePts) {
                val all = keep
                keep = (0 until maxRoutePts).map { all[it * (all.size - 1) / (maxRoutePts - 1)] }
            }
            // Ensure every turn vertex index is preserved or snapped forward monotonically.
            var searchFrom = 0
            slimTurns = slimTurns.map { turn ->
                val origIdx = min(max(0, turn.at), slimRoute.size - 1)
                var best = searchFrom
                var bestDist = Int.MAX_VALUE
                for ((k, keptIdx) in keep.withIndex()) {
                    if (k < searchFrom) continue
                    val d = abs(keptIdx - origIdx)
                    if (d < bestDist) {
                        bestDist = d
                        best = k
                    }
                }
                searchFrom = best
                turn.copy(at = best)
            }
            if (slimTurns.isNotEmpty() && slimTurns.last().direction == "arrive") {
                slimTurns = slimTurns.dropLast(1) + slimTurns.last().copy(at = max(0, keep.size - 1))
            }
            val old = slimRoute
            slimRoute = keep.map { old[it] }
        }

        // Respect roadDetail on initial route payload (no water polygons in Light/Medium to avoid heavy fillStrips).
        val minCls = if (roadDetail == 0) 1 else 0
        var roadBudget = if (roadDetail == 0) 80 else if (roadDetail == 1) 130 else 200
        val startPt = route.route.firstOrNull() ?: XY(0, 0)
        val sx = startPt.x.toDouble()
        val sy = startPt.y.toDouble()
        fun score(r: WatchRoute.Road): Double {
            var d = Double.MAX_VALUE
            for (p in r.points) d = min(d, hypot(p.x.toDouble() - sx, p.y.toDouble() - sy))
            val nearBonus = if (d < 400) -1000.0 else 0.0
            return nearBonus + d - r.cls.toDouble() * 180
        }
        val rankedRoads = (if (lineOnly) emptyList() else route.roads).filter { it.cls >= minCls }.sortedBy { score(it) }
        val keptRoads = ArrayList<WatchRoute.Road>()
        for (r in rankedRoads) {
            if (r.points.size >= 2 && r.points.size <= roadBudget) {
                roadBudget -= r.points.size
                keptRoads.add(r)
            }
        }

        val keptWater = ArrayList<List<XY>>()
        if (roadDetail >= 2) {
            var waterBudget = 50
            for (w in (if (lineOnly) emptyList() else route.water)) {
                if (w.size >= 3 && w.size <= waterBudget) {
                    waterBudget -= w.size
                    keptWater.add(w)
                }
            }
        }
        val slim = route.copy(
            route = slimRoute,
            turns = slimTurns,
            roads = keptRoads,
            water = keptWater,
            names = emptyList(),
            green = emptyList(),
            speeds = emptyList(),
            places = emptyList(),
        )
        return messages(slim, routeId)
    }

    /** `{"t":"done","id":N}`: sent after the slim payload; the watch starts right away. */
    fun doneMessage(routeId: Int): String = "{\"t\":\"done\",\"id\":$routeId}"

    // MARK: Live streaming (`pos` & `vp`) & off-route / reroute geometry

    /**
     * Compact <= ~135-byte live GPS packet
     * (`{"t":"pos","id":N,"seq":S,"ts":T,"ll":[lat,lon],"v":kmh,"h":deg,"a":acc,"off":0}`).
     * Includes a 300 ms forward lookahead when accuracy <= 15 m and speed >= 15 km/h,
     * and locks heading below 7 km/h so the map never jitters at traffic lights.
     */
    fun positionMessage(
        location: Fix,
        routeId: Int,
        seq: Int = 1,
        lockedHeading: Int? = null,
        off: Int = 0,
        anchor: XY? = null,
        tsMs: Long? = null,
        sl: Int = 0,
        nsl: Int = 0,
        mode: Int = 0,
        traveledM: Int? = null,
        turnDistM: Int? = null,
        turnName: String? = null,
        ext1: String? = null,
        ext1Color: Int = 0,
        ext2: String? = null,
        ext2Color: Int = 0,
    ): String {
        val kmhRaw = if (location.speed >= 0) location.speed * 3.6 else 0.0
        val kmh = kmhRaw.roundInt()
        val acc = max(1, location.horizontalAccuracy.roundInt())
        var latVal = location.lat
        var lonVal = location.lon

        val heading: Int = if (kmhRaw < 7.0) {
            lockedHeading ?: (if (location.course >= 0) location.course.roundInt() % 360 else -1)
        } else if (location.course >= 0) {
            location.course.roundInt() % 360
        } else {
            lockedHeading ?: -1
        }

        // Lookahead ~300 ms along course at >= 15 km/h when GPS is sharp (<= 15 m).
        if (location.horizontalAccuracy > 0 && location.horizontalAccuracy <= 15 && kmhRaw >= 15.0 && heading >= 0) {
            val aheadMeters = location.speed * 0.30
            val rad = heading.toDouble() * Math.PI / 180
            val dx = sin(rad) * aheadMeters
            val dy = cos(rad) * aheadMeters
            latVal += dy / 110_540
            lonVal += dx / (cos(latVal * Math.PI / 180) * 111_320)
        }

        // 5 decimals = 1.1 m precision.
        val lat = fixed(latVal, 5)
        val lon = fixed(lonVal, 5)
        val ts = tsMs ?: location.timestamp.swiftRounded().toLong()
        var msg = "{\"t\":\"pos\",\"id\":$routeId,\"seq\":$seq,\"ts\":$ts,\"ll\":[$lat,$lon],\"v\":$kmh,\"h\":$heading,\"a\":$acc,\"off\":$off"
        if (traveledM != null && off == 0) msg += ",\"s\":$traveledM"
        if (turnDistM != null && off == 0) msg += ",\"td\":${max(0, turnDistM)}"
        if (anchor != null) msg += ",\"an\":[${anchor.x},${anchor.y}]"
        if (sl > 0) msg += ",\"sl\":$sl"
        if (nsl > 0 && nsl != sl) msg += ",\"nsl\":$nsl"
        if (mode != 0) msg += ",\"m\":$mode"
        if (!ext1.isNullOrEmpty()) {
            val s1 = trimWholeWords(ext1, 18)
            val c = msg + ",\"e1\":" + json(s1) + (if (ext1Color > 0) ",\"c1\":${min(3, ext1Color)}" else "")
            if (utf8Size(c) < 134) msg = c
        }
        if (!ext2.isNullOrEmpty()) {
            val s2 = trimWholeWords(ext2, 18)
            val c = msg + ",\"e2\":" + json(s2) + (if (ext2Color > 0) ",\"c2\":${min(3, ext2Color)}" else "")
            if (utf8Size(c) < 134) msg = c
        }
        if (!turnName.isNullOrEmpty()) {
            val shortTn = trimWholeWords(turnName, 28)
            val candidate = msg + ",\"tn\":" + json(shortTn) + "}"
            if (utf8Size(candidate) <= 135) return candidate
        }
        msg += "}"
        return msg
    }

    /** Current speed limit `sl`, the upcoming one `nsl` (within 150 m), and the distance to that change. */
    data class SpeedInfo(val sl: Int, val nsl: Int, val distToChange: Double)

    fun speedLimitInfo(traveled: Double, speeds: List<SpeedAt>): SpeedInfo {
        if (speeds.isEmpty()) return SpeedInfo(0, 0, Double.MAX_VALUE)
        var cur = 0
        var next = 0
        var dist = Double.MAX_VALUE
        for (entry in speeds) {
            val s = entry.meters.toDouble()
            if (s <= traveled) {
                cur = entry.kmh
            } else {
                next = entry.kmh
                dist = s - traveled
                break
            }
        }
        // Before the first entry (e.g. at traveled == 0 when the first sample is at 20-40 m), use its limit.
        if (cur == 0) {
            val first = speeds.firstOrNull { it.kmh > 0 }
            if (first != null) cur = first.kmh
        }
        return SpeedInfo(cur, if (dist <= 150) next else 0, dist)
    }

    /**
     * Fallback speed-limit profile along `route` inferred from road class when OSM has no `maxspeed` tag:
     * primary/trunk (cls 3) -> 60 km/h, secondary/tertiary (cls 2) -> 50 km/h, residential (cls 1) -> 40 km/h.
     */
    fun inferredSpeedLimits(route: List<XY>, roads: List<RoadLine>, origin: LatLon): List<SpeedAt> {
        if (route.size < 2) return emptyList()
        val fallbackRoads = roads.mapNotNull { r ->
            if (r.points.size < 2 || r.cls < 1) null
            else {
                val lim = r.maxspeed ?: (if (r.cls >= 3) 60 else if (r.cls == 2) 50 else 40)
                RoadLine(r.cls, r.name, r.points, lim)
            }
        }
        val pts = route.map { P(it.x.toDouble(), it.y.toDouble()) }
        val computed = speedLimits(pts, fallbackRoads, origin)
        return computed.ifEmpty { listOf(SpeedAt(0, 50)) }
    }

    /** Encodes a short polyline (<= 35 points, relative to the origin) as a delta `z` string for `grey`. */
    fun encodeDeltaPath(points: List<XY>): String {
        val z = StringBuilder()
        var prev = XY(0, 0)
        for (p in points.take(35)) {
            z.append(encodeInt(p.x - prev.x)).append(encodeInt(p.y - prev.y))
            prev = p
        }
        return z.toString()
    }

    data class Snap(val x: Double, val y: Double, val dist: Double, val seg: Int, val headingDeg: Double)

    /** Projects `p` onto `route` (metres from the origin). */
    fun snapPoint(p: P, route: List<XY>): Snap? {
        if (route.size < 2) return null
        var bestDist = Double.MAX_VALUE
        var bx = route[0].x.toDouble()
        var by = route[0].y.toDouble()
        var bestSeg = 0
        for (i in 0 until route.size - 1) {
            val ax = route[i].x.toDouble()
            val ay = route[i].y.toDouble()
            val cx = route[i + 1].x.toDouble()
            val cy = route[i + 1].y.toDouble()
            val dx = cx - ax
            val dy = cy - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 > 0) max(0.0, min(1.0, ((p.x - ax) * dx + (p.y - ay) * dy) / len2)) else 0.0
            val qx = ax + dx * t
            val qy = ay + dy * t
            val d = hypot(p.x - qx, p.y - qy)
            if (d < bestDist) {
                bestDist = d
                bx = qx
                by = qy
                bestSeg = i
            }
        }
        val s0 = route[bestSeg]
        val s1 = route[bestSeg + 1]
        val hRad = atan2((s1.x - s0.x).toDouble(), (s1.y - s0.y).toDouble())
        var hDeg = hRad * 180 / Math.PI
        if (hDeg < 0) hDeg += 360
        return Snap(bx, by, bestDist, bestSeg, hDeg)
    }

    sealed class RerouteCase {
        /** Case A: the new route intersects or rejoins the old route, or loops back near the deviation start. */
        data class RejoinOldRoute(val anchor: XY, val grey: List<XY>) : RerouteCase()
        /** Case B: the new route branches cleanly away without intersecting or returning to the old route. */
        data class BranchNewDirection(val anchor: XY) : RerouteCase()
    }

    /** Classifies a newly calculated route against the previous route and the deviation point (see iOS). */
    fun classifyReroute(
        oldCoords: List<LatLon>,
        newCoords: List<LatLon>,
        newOrigin: LatLon,
        deviationOrigin: LatLon,
    ): RerouteCase {
        val oldPts = oldCoords.map { project(it, newOrigin) }
        val newPts = newCoords.map { project(it, newOrigin) }
        val devPt = project(deviationOrigin, newOrigin)

        if (oldPts.size < 2 || newPts.size < 2) return RerouteCase.BranchNewDirection(devPt.toXY())

        // Nearest point on the old route to where the deviation started.
        var devOldIdx = 0
        var devOldBest = Double.MAX_VALUE
        var devAnchor = devPt
        for (i in 0 until oldPts.size - 1) {
            val ax = oldPts[i].x
            val ay = oldPts[i].y
            val bx = oldPts[i + 1].x
            val by = oldPts[i + 1].y
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 > 0) max(0.0, min(1.0, ((devPt.x - ax) * dx + (devPt.y - ay) * dy) / len2)) else 0.0
            val qx = ax + dx * t
            val qy = ay + dy * t
            val d = hypot(devPt.x - qx, devPt.y - qy)
            if (d < devOldBest) {
                devOldBest = d
                devOldIdx = i
                devAnchor = P(qx, qy)
            }
        }

        // Walk the new route (skipping the first 35 m) to find the earliest intersection/rejoin with the
        // old route, or a return near devAnchor; only the first 1500 m count.
        var walked = 0.0
        var matchOldIdx: Int? = null
        var matchPoint: P? = null

        for (i in 1 until newPts.size) {
            val step = hypot(newPts[i].x - newPts[i - 1].x, newPts[i].y - newPts[i - 1].y)
            walked += step
            if (walked < 35) continue
            if (walked > 1500) break
            val np = newPts[i]

            if (hypot(np.x - devAnchor.x, np.y - devAnchor.y) <= 45) {
                matchOldIdx = devOldIdx
                matchPoint = devAnchor
                break
            }

            for (j in 0 until oldPts.size - 1) {
                val cross = segmentIntersection(newPts[i - 1], np, oldPts[j], oldPts[j + 1])
                if (cross != null) {
                    matchOldIdx = j
                    matchPoint = cross
                    break
                }
                val d = segmentDistance(np, oldPts[j], oldPts[j + 1])
                if (d <= 22) {
                    matchOldIdx = j
                    matchPoint = np
                    break
                }
            }
            if (matchOldIdx != null) break
        }

        if (matchOldIdx != null && matchPoint != null) {
            val centerIdx: Int = matchOldIdx
            // Extract the local old-route slice (~250 m before and after centerIdx), simplified to <= 35 vertices.
            var lo = centerIdx
            var backDist = 0.0
            while (lo > 0 && backDist < 260) {
                backDist += hypot(oldPts[lo].x - oldPts[lo - 1].x, oldPts[lo].y - oldPts[lo - 1].y)
                lo -= 1
            }
            var hi = min(oldPts.size - 1, centerIdx + 1)
            var fwdDist = 0.0
            while (hi < oldPts.size - 1 && fwdDist < 260) {
                fwdDist += hypot(oldPts[hi + 1].x - oldPts[hi].x, oldPts[hi + 1].y - oldPts[hi].y)
                hi += 1
            }
            val slice = oldPts.subList(lo, hi + 1)
            var tol = 5.0
            var keep = simplifyIndices(slice, tol)
            while (keep.size > 35 && tol < 120) {
                tol *= 1.5
                keep = simplifyIndices(slice, tol)
            }
            val greyInts = keep.take(35).map { slice[it].toXY() }
            val anchorInt = matchPoint.toXY()
            if (greyInts.size >= 2) return RerouteCase.RejoinOldRoute(anchorInt, greyInts)
        }

        return RerouteCase.BranchNewDirection(devAnchor.toXY())
    }

    private fun segmentIntersection(a1: P, a2: P, b1: P, b2: P): P? {
        val dax = a2.x - a1.x
        val day = a2.y - a1.y
        val dbx = b2.x - b1.x
        val dby = b2.y - b1.y
        val denom = dax * dby - day * dbx
        if (abs(denom) <= 1e-6) return null
        val ox = b1.x - a1.x
        val oy = b1.y - a1.y
        val t = (ox * dby - oy * dbx) / denom
        val u = (ox * day - oy * dax) / denom
        if (t >= 0 && t <= 1 && u >= 0 && u <= 1) return P(a1.x + t * dax, a1.y + t * day)
        return null
    }

    private data class LabelCandidate(
        val isMain: Boolean,
        val prio: Int,
        val dist: Double,
        val len: Double,
        val name: String,
        val a: P,
        val b: P,
    )

    private data class RoadCandidate(val cls: Int, val dist: Double, val pts: List<XY>)

    /**
     * Clips `features` to a compact sliding window (~320 m radius, biased 80 m ahead along `heading`)
     * and packs it into one `{"t":"vp","id":N,"r":"...","w":"...","g":"..."}` packet, so the watch replaces
     * its roads / water / grey overlay in place without keeping whole-trip geometry in RAM.
     */
    fun viewportMessage(
        features: MapFeatures,
        origin: LatLon,
        center: LatLon,
        heading: Double?,
        routeId: Int,
        radius: Double = 340.0,
        greyZ: String? = null,
        nextTurnStreet: String? = null,
        roadDetail: Int = 1,
        includeLabels: Boolean = true,
        showBlocks: Boolean = false,
        showAlerts: Boolean = false,
    ): String? {
        val c0 = project(center, origin)
        var cx = c0.x
        var cy = c0.y
        if (heading != null && heading >= 0) {
            val rad = heading * Math.PI / 180
            cx += sin(rad) * 80
            cy += cos(rad) * 80
        }
        val effRadius = max(320.0, radius)
        val r2 = effRadius * effRadius
        val minX = cx - effRadius
        val maxX = cx + effRadius
        val minY = cy - effRadius
        val maxY = cy + effRadius

        // Fast lat/lon bounding-box pre-filter before projecting roads.
        val latMargin = (effRadius + 140) / 110_540
        val lonMargin = (effRadius + 140) / max(10_000.0, cos(center.lat * Math.PI / 180) * 111_320)
        val minLat = center.lat - latMargin
        val maxLat = center.lat + latMargin
        val minLon = center.lon - lonMargin
        val maxLon = center.lon + lonMargin

        val minRoadCls = if (roadDetail == 0) 1 else 0
        val maxRoadPts = if (roadDetail == 0) 110 else if (roadDetail == 1) 180 else 280
        val vpByteBudget = if (roadDetail >= 2) 1450 else MAX_MESSAGE_BYTES

        // Single pass: clip nearby roads to the circle AND collect main + side label candidates.
        val candidates = ArrayList<RoadCandidate>()
        val lblCandidates = ArrayList<LabelCandidate>()
        for (road in features.roads) {
            if (road.points.size < 2 || road.cls < minRoadCls) continue
            var rMinLat = Double.MAX_VALUE
            var rMaxLat = -Double.MAX_VALUE
            var rMinLon = Double.MAX_VALUE
            var rMaxLon = -Double.MAX_VALUE
            for (pt in road.points) {
                if (pt.lat < rMinLat) rMinLat = pt.lat
                if (pt.lat > rMaxLat) rMaxLat = pt.lat
                if (pt.lon < rMinLon) rMinLon = pt.lon
                if (pt.lon > rMaxLon) rMaxLon = pt.lon
            }
            if (!(rMaxLat >= minLat && rMinLat <= maxLat && rMaxLon >= minLon && rMinLon <= maxLon)) continue

            val projected = road.points.map { project(it, origin) }
            val raw = road.name
            if (includeLabels && !raw.isNullOrEmpty()) {
                // The straight segment inside the viewport closest to the rider, so the label sits on the road.
                var bestA: P? = null
                var bestB: P? = null
                var bestLen = 0.0
                var bestDist = 0.0
                for (i in 0 until projected.size - 1) {
                    val p0 = projected[i]
                    val p1 = projected[i + 1]
                    val mx = (p0.x + p1.x) * 0.5
                    val my = (p0.y + p1.y) * 0.5
                    val dc2 = (mx - cx) * (mx - cx) + (my - cy) * (my - cy)
                    if (dc2 > r2) continue
                    val segLen = hypot(p1.x - p0.x, p1.y - p0.y)
                    if (segLen < 16.0) continue
                    val dc = sqrt(dc2)
                    if (bestA != null) {
                        if (dc < bestDist - 15 || (abs(dc - bestDist) <= 15 && segLen > bestLen)) {
                            bestA = p0; bestB = p1; bestLen = segLen; bestDist = dc
                        }
                    } else {
                        bestA = p0; bestB = p1; bestLen = segLen; bestDist = dc
                    }
                }
                if (bestA != null && bestB != null) {
                    val clean = vietnameseStreetLabel(raw)
                    if (clean.isNotEmpty()) {
                        val isTurnRoad = nextTurnStreet?.let { it.isNotEmpty() && localizedCaseInsensitiveContains(raw, it) } ?: false
                        val isCurrentRoad = bestDist <= 38.0
                        val prio = (if (isTurnRoad) 12 else 0) + road.cls * 2
                        lblCandidates.add(LabelCandidate(isCurrentRoad, prio, bestDist, bestLen, clean, bestA, bestB))
                    }
                }
            }
            val current = ArrayList<P>()
            fun flush() {
                if (current.size < 2) { current.clear(); return }
                val idx = simplifyIndices(current, 6.0)
                if (idx.size < 2) { current.clear(); return }
                val simplified = idx.map { current[it] }
                var best = Double.MAX_VALUE
                for (p in simplified) best = min(best, hypot(p.x - cx, p.y - cy))
                val ints = simplified.take(24).map { it.toXY() }
                if (ints.size >= 2) {
                    candidates.add(RoadCandidate(min(3, max(0, road.cls)), best - road.cls.toDouble() * 60, ints))
                }
                current.clear()
            }
            for (i in projected.indices) {
                val p = projected[i]
                val inside = (p.x - cx) * (p.x - cx) + (p.y - cy) * (p.y - cy) <= r2
                if (inside) {
                    if (current.isEmpty() && i > 0) current.add(projected[i - 1])
                    current.add(p)
                } else if (current.isNotEmpty()) {
                    current.add(p)
                    flush()
                }
            }
            flush()
        }
        candidates.sortBy { it.dist }

        // Clip water polygons only at Full detail (roadDetail == 2) to keep Fit 3/4 ultra-light.
        var waterZ = ""
        if (roadDetail >= 2) {
            val boxCorners = listOf(P(minX, minY), P(maxX, maxY))
            val clippedWater = water(features.water, origin, boxCorners, margin = 0.0, maxPoints = 70)
            val firstWater = encodeWater(clippedWater, routeId).firstOrNull()
            if (firstWater != null) {
                val key = "\"z\":\""
                val zStart = firstWater.indexOf(key)
                if (zStart >= 0) {
                    val from = zStart + key.length
                    val endQuote = firstWater.indexOf('"', from)
                    if (endQuote >= 0) {
                        val candidateZ = firstWater.substring(from, endQuote)
                        if (candidateZ.length <= 220) waterZ = candidateZ
                    }
                }
            }
        }

        // Hard label quota: 1 slot for the main/current road + up to 3 side roads (5 on GT Full).
        val lblItems = ArrayList<String>()
        if (includeLabels) {
            val seenNames = HashSet<String>()
            val mainLimit = 1
            val sideLimit = if (roadDetail >= 2) 5 else 3
            var mainCount = 0
            var sideCount = 0
            for (item in lblCandidates.filter { it.isMain }.sortedBy { it.dist }) {
                if (mainCount >= mainLimit) break
                if (!seenNames.add(item.name)) continue
                lblItems.add("[${item.a.x.roundInt()},${item.a.y.roundInt()},${item.b.x.roundInt()},${item.b.y.roundInt()},${json(item.name)},1]")
                mainCount += 1
            }
            val sidePool = lblCandidates.filter { !it.isMain }
                .sortedWith(compareByDescending<LabelCandidate> { it.prio }.thenBy { it.dist })
            for (item in sidePool) {
                if (sideCount >= sideLimit) break
                if (!seenNames.add(item.name)) continue
                lblItems.add("[${item.a.x.roundInt()},${item.a.y.roundInt()},${item.b.x.roundInt()},${item.b.y.roundInt()},${json(item.name)},0]")
                sideCount += 1
            }
        }
        val lblExtra = if (includeLabels) {
            if (lblItems.isEmpty()) "" else ",\"lbl\":[${lblItems.joinToString(",")}]"
        } else {
            ",\"lbl\":[]"
        }

        // GT-only optional flat green/block polygons & alert markers (never sent on Light/Medium).
        var gtExtra = ""
        if (roadDetail >= 2 && showBlocks && features.green.isNotEmpty()) {
            val boxCorners = listOf(P(minX, minY), P(maxX, maxY))
            val clipped = water(features.green, origin, boxCorners, margin = 0.0, maxPoints = 48)
            if (clipped.isNotEmpty()) {
                val polys = clipped.take(8).map { ring ->
                    "[" + ring.flatMap { listOf(it.x, it.y) }.joinToString(",") + "]"
                }
                gtExtra += ",\"blk\":[${polys.joinToString(",")}]"
            }
        }
        if (roadDetail >= 2 && showAlerts && features.places.isNotEmpty()) {
            data class Alert(val d: Double, val x: Int, val y: Int, val kind: Int)
            val alerts = features.places.mapNotNull { pl ->
                val p = project(pl.location, origin)
                val d = hypot(p.x - cx, p.y - cy)
                if (d > min(effRadius, 500.0)) null
                else Alert(d, p.x.roundInt(), p.y.roundInt(), if (pl.kind == "f" || pl.kind == "h") 2 else 1)
            }.sortedBy { it.d }.take(2)
            if (alerts.isNotEmpty()) {
                val list = alerts.joinToString(",") { "[${it.x},${it.y},${it.kind},${it.d.roundInt()}]" }
                gtExtra += ",\"poi\":[$list]"
            }
        }

        // Lightweight 1-stroke waterways (cls 0 stream, 1 river/canal) & railways (cls 2) in `"rv"` for 2D Vector Level A.
        val rvZ = StringBuilder()
        if (features.waterways.isNotEmpty() || features.railways.isNotEmpty()) {
            val rvCands = ArrayList<RoadCandidate>()
            fun collectExtra(lines: List<RoadLine>, clsFor: (RoadLine) -> Int) {
                for (line in lines) {
                    if (line.points.size < 2) continue
                    var eMinLat = Double.MAX_VALUE; var eMaxLat = -Double.MAX_VALUE
                    var eMinLon = Double.MAX_VALUE; var eMaxLon = -Double.MAX_VALUE
                    for (pt in line.points) {
                        if (pt.lat < eMinLat) eMinLat = pt.lat
                        if (pt.lat > eMaxLat) eMaxLat = pt.lat
                        if (pt.lon < eMinLon) eMinLon = pt.lon
                        if (pt.lon > eMaxLon) eMaxLon = pt.lon
                    }
                    if (!(eMaxLat >= minLat && eMinLat <= maxLat && eMaxLon >= minLon && eMinLon <= maxLon)) continue
                    val proj = line.points.map { project(it, origin) }
                    val cur = ArrayList<P>()
                    fun flushExtra() {
                        if (cur.size < 2) { cur.clear(); return }
                        val idx = simplifyIndices(cur, 10.0)
                        if (idx.size < 2) { cur.clear(); return }
                        val simp = idx.map { cur[it] }
                        var best = Double.MAX_VALUE
                        for (p in simp) best = min(best, hypot(p.x - cx, p.y - cy))
                        val ints = simp.take(18).map { it.toXY() }
                        if (ints.size >= 2) rvCands.add(RoadCandidate(clsFor(line), best, ints))
                        cur.clear()
                    }
                    for (i in proj.indices) {
                        val p = proj[i]
                        if ((p.x - cx) * (p.x - cx) + (p.y - cy) * (p.y - cy) <= r2) {
                            if (cur.isEmpty() && i > 0) cur.add(proj[i - 1])
                            cur.add(p)
                        } else if (cur.isNotEmpty()) {
                            cur.add(p)
                            flushExtra()
                        }
                    }
                    flushExtra()
                }
            }
            collectExtra(features.waterways) { if (it.cls >= 1) 1 else 0 }
            collectExtra(features.railways) { 2 }
            rvCands.sortBy { it.dist }
            var rp = XY(0, 0)
            var rPts = 0
            for (item in rvCands) {
                if (rPts >= 48) continue
                val piece = StringBuilder(encodeInt(item.cls) + encodeInt(item.pts.size))
                var p = rp
                for (pt in item.pts) {
                    piece.append(encodeInt(pt.x - p.x)).append(encodeInt(pt.y - p.y))
                    p = pt
                }
                if (rvZ.length + piece.length > 160) break
                rvZ.append(piece)
                rp = p
                rPts += item.pts.size
            }
        }
        val rvExtra = if (rvZ.isEmpty()) "" else ",\"rv\":\"$rvZ\""

        val greyExtra = if (greyZ != null) ",\"g\":\"$greyZ\"" else ""
        val roadCharBudget = max(
            0,
            vpByteBudget - 64 - graphemeCount(waterZ) - graphemeCount(greyExtra) - graphemeCount(lblExtra) - graphemeCount(gtExtra) - rvExtra.length,
        )
        val roadZ = StringBuilder()
        var prev = XY(0, 0)
        var usedPoints = 0
        for (item in candidates) {
            if (usedPoints >= maxRoadPts) continue
            val piece = StringBuilder(encodeInt(item.cls) + encodeInt(item.pts.size))
            var p = prev
            for (pt in item.pts) {
                piece.append(encodeInt(pt.x - p.x)).append(encodeInt(pt.y - p.y))
                p = pt
            }
            if (roadZ.length + piece.length > roadCharBudget) break
            roadZ.append(piece)
            prev = p
            usedPoints += item.pts.size
        }
        if (roadZ.isEmpty() && waterZ.isEmpty() && rvZ.isEmpty() && greyZ == null && lblExtra.isEmpty() && gtExtra.isEmpty()) return null
        val out = StringBuilder("{\"t\":\"vp\",\"id\":$routeId")
        if (roadZ.isNotEmpty()) out.append(",\"r\":\"").append(roadZ).append('"')
        if (waterZ.isNotEmpty()) out.append(",\"w\":\"").append(waterZ).append('"')
        if (rvExtra.isNotEmpty()) out.append(rvExtra)
        if (greyZ != null) out.append(",\"g\":\"").append(greyZ).append('"')
        if (lblExtra.isNotEmpty()) out.append(lblExtra)
        if (gtExtra.isNotEmpty()) out.append(gtExtra)
        out.append('}')
        return out.toString()
    }

    /** Lightweight `vp` update that only sets or clears the Case A old-route grey overlay. */
    fun greyOverlayMessage(greyZ: String, routeId: Int): String = "{\"t\":\"vp\",\"id\":$routeId,\"g\":\"$greyZ\"}"

    /** Trims to `maxChars` without chopping the last letter off the final word. */
    fun trimWholeWords(raw: String, maxChars: Int): String {
        val s = trimWhitespaceAndNewlines(raw)
        if (graphemeCount(s) <= maxChars) return s
        val cut = prefixGraphemes(s, maxChars)
        val space = cut.lastIndexOf(' ')
        if (space > 0) return trimWhitespace(cut.substring(0, space))
        return trimWhitespace(cut)
    }

    private val STREET_PREFIXES = listOf(
        "Đường ", "Phố ", "Đại lộ ", "Quốc lộ ", "Ngõ ", "Hẻm ", "Kiệt ", "Duong ", "Pho ", "Dai lo ",
    )

    /** Keeps Vietnamese diacritics, strips only redundant prefixes, trims at a whole word (<= 22 chars). */
    fun vietnameseStreetLabel(raw: String): String {
        var s = trimWhitespaceAndNewlines(raw)
        for (prefix in STREET_PREFIXES) {
            if (s.lowercase().startsWith(prefix.lowercase())) {
                s = trimWhitespace(dropGraphemes(s, graphemeCount(prefix)))
                break
            }
        }
        return trimWholeWords(s, 22)
    }

    /** Strips Vietnamese prefixes/diacritics to clean uppercase ASCII (<= 22 chars, never chopping mid-word). */
    fun asciiStreetLabel(raw: String): String {
        var s = trimWhitespaceAndNewlines(raw)
        for (prefix in STREET_PREFIXES) {
            if (s.lowercase().startsWith(prefix.lowercase())) {
                s = dropGraphemes(s, graphemeCount(prefix))
                break
            }
        }
        s = s.replace("đ", "d").replace("Đ", "D")
        s = foldDiacritics(s)
        val allowed = s.uppercase().filter { (it in 'A'..'Z') || (it in '0'..'9') || it == ' ' }
        return trimWholeWords(allowed, 22)
    }

    // MARK: Compact integers (zigzag + 5-bit varint, 64-char alphabet)

    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz-_"
    /** Room left for "z" content after the JSON wrapper of a message. */
    private const val ENCODED_BUDGET = MAX_MESSAGE_BYTES - 64

    fun encodeInt(value: Int): String {
        var z = if (value >= 0) 2L * value else -2L * value - 1
        val out = StringBuilder()
        while (z >= 32) {
            out.append(ALPHABET[(z % 32).toInt() + 32])
            z /= 32
        }
        out.append(ALPHABET[z.toInt()])
        return out.toString()
    }

    /** Route points as deltas; the running position restarts at (0,0) in every message. */
    fun encodeRoute(points: List<XY>): List<String> {
        val messages = ArrayList<String>()
        val z = StringBuilder()
        var prev = XY(0, 0)
        fun emit() {
            if (z.isEmpty()) return
            messages.add("{\"t\":\"route\",\"k\":${messages.size},\"z\":\"$z\"}")
            z.setLength(0)
            prev = XY(0, 0)
        }
        for (p in points) {
            var piece = encodeInt(p.x - prev.x) + encodeInt(p.y - prev.y)
            if (z.length + piece.length > ENCODED_BUDGET) {
                emit()
                piece = encodeInt(p.x) + encodeInt(p.y)
            }
            z.append(piece)
            prev = p
        }
        emit()
        return messages
    }

    /**
     * Roads as class, count, then deltas. One running position per message, carried across roads.
     * Long roads are split into pieces of at most 30 points that overlap by one point.
     */
    fun encodeRoads(roads: List<WatchRoute.Road>, routeId: Int): List<String> {
        val pieces = ArrayList<Pair<Int, List<XY>>>()
        for (road in roads) {
            if (road.points.size < 2) continue
            var start = 0
            while (start < road.points.size - 1) {
                val end = min(road.points.size, start + 30)
                pieces.add(Pair(min(3, max(0, road.cls)), road.points.subList(start, end)))
                start = end - 1
            }
        }

        val messages = ArrayList<String>()
        val z = StringBuilder()
        var prev = XY(0, 0)
        fun encode(piece: Pair<Int, List<XY>>, start: XY): Pair<String, XY> {
            val out = StringBuilder(encodeInt(piece.first) + encodeInt(piece.second.size))
            var p = start
            for (point in piece.second) {
                out.append(encodeInt(point.x - p.x)).append(encodeInt(point.y - p.y))
                p = point
            }
            return Pair(out.toString(), p)
        }
        fun emit() {
            if (z.isEmpty()) return
            messages.add("{\"t\":\"roads\",\"id\":$routeId,\"k\":${messages.size},\"z\":\"$z\"}")
            z.setLength(0)
            prev = XY(0, 0)
        }
        for (piece in pieces) {
            var (text, last) = encode(piece, prev)
            if (z.length + text.length > ENCODED_BUDGET) {
                emit()
                val again = encode(piece, XY(0, 0))
                text = again.first
                last = again.second
            }
            z.append(text)
            prev = last
        }
        emit()
        return messages
    }

    /** Water rings: enc(count) then count x (dx, dy); running position per message, as for roads. */
    fun encodeWater(rings: List<List<XY>>, routeId: Int, kind: String = "water"): List<String> {
        val messages = ArrayList<String>()
        val z = StringBuilder()
        var prev = XY(0, 0)
        fun encode(ring: List<XY>, start: XY): Pair<String, XY> {
            val out = StringBuilder(encodeInt(ring.size))
            var p = start
            for (point in ring) {
                out.append(encodeInt(point.x - p.x)).append(encodeInt(point.y - p.y))
                p = point
            }
            return Pair(out.toString(), p)
        }
        fun emit() {
            if (z.isEmpty()) return
            messages.add("{\"t\":\"$kind\",\"id\":$routeId,\"k\":${messages.size},\"z\":\"$z\"}")
            z.setLength(0)
            prev = XY(0, 0)
        }
        for (ring in rings) {
            var (text, last) = encode(ring, prev)
            if (z.length + text.length > ENCODED_BUDGET) {
                emit()
                val again = encode(ring, XY(0, 0))
                text = again.first
                last = again.second
            }
            // A single ring larger than one message is skipped (rings are capped well below this).
            if (text.length > ENCODED_BUDGET) continue
            z.append(text)
            prev = last
        }
        emit()
        return messages
    }

    /** Greedily packs items into `{"t":kind,"k":i,key:[items]}` messages under the size limit. */
    fun chunk(kind: String, key: String, items: List<String>, routeId: Int? = null): List<String> {
        val idPart = if (routeId != null) ",\"id\":$routeId" else ""
        val result = ArrayList<String>()
        val current = ArrayList<String>()
        fun emit() {
            if (current.isEmpty()) return
            result.add("{\"t\":\"$kind\"$idPart,\"k\":${result.size},\"$key\":[${current.joinToString(",")}]}")
            current.clear()
        }
        for (item in items) {
            val overhead = 56 + utf8Size(kind)
            val size = current.sumOf { utf8Size(it) + 1 } + utf8Size(item) + overhead
            if (size > MAX_MESSAGE_BYTES && current.isNotEmpty()) emit()
            current.add(item)
        }
        emit()
        return result
    }

    internal fun utf8Size(s: String): Int = s.toByteArray(Charsets.UTF_8).size

    /** Foundation `localizedCaseInsensitiveContains` (case only; good enough for street names). */
    private fun localizedCaseInsensitiveContains(haystack: String, needle: String): Boolean =
        haystack.lowercase().contains(needle.lowercase())
}
