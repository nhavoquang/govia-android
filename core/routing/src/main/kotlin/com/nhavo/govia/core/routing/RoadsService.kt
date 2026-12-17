package com.nhavo.govia.core.routing

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.MapFeatures
import com.nhavo.govia.core.model.MapPlace
import com.nhavo.govia.core.model.MapSignal
import com.nhavo.govia.core.model.RoadLine
import com.nhavo.govia.core.model.WaterArea
import com.nhavo.govia.core.search.HttpFetcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/**
 * Roads, water, parks and landmarks around a route for the watch map (port of iOS `RoadsService`, d02126e).
 * Primary source: OpenFreeMap zoom-14 vector tiles; fallback: OpenStreetMap Overpass mirrors.
 * Data (c) OpenStreetMap contributors, ODbL.
 */
class RoadsService(
    private val http: HttpFetcher,
    private val endpoints: List<String> = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
    ),
    private val tileInfoUrl: String = "https://tiles.openfreemap.org/planet",
) {
    private var tileTemplate: String? = null

    /** Roads within [radius] metres of the route line, plus rivers, parks and places near it. */
    suspend fun features(route: List<LatLon>, radius: Int = 80): MapFeatures {
        if (route.isEmpty()) return MapFeatures()
        val fast = vectorTileFeatures(route, max(radius, 100).toDouble())
        if (fast != null && fast.roads.isNotEmpty()) return fast
        return overpassFeatures(route, radius).first
    }

    /** Traffic lights and speed cameras along the route; empty when every mirror fails. */
    suspend fun trafficSignals(route: List<LatLon>): List<MapSignal> {
        if (route.size < 2) return emptyList()
        val line = thin(route, 45).joinToString(",") { String.format(Locale.ROOT, "%.5f,%.5f", it.lat, it.lon) }
        val query = """
            [out:json][timeout:12];
            (
              node["highway"="traffic_signals"](around:40,$line);
              node["highway"="speed_camera"](around:50,$line);
              node["enforcement"~"^(maxspeed|traffic_signals)${'$'}"](around:50,$line);
            );
            out body;
        """.trimIndent()
        for (endpoint in endpoints) {
            try {
                val r = http.postForm(endpoint, "data=" + formEncode(query), timeoutMs = 14_000)
                if (r.code != 200) continue
                return deduplicateSignals(parseOverpass(r.body).second)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
        return emptyList()
    }

    // MARK: Area features for the watch pictures (iOS `areaFeatures` + `TileStore`)

    private val tileLock = Any()
    private val rawTiles = LinkedHashMap<Pair<Int, Int>, ByteArray>()
    private val decodedTiles = LinkedHashMap<Pair<Int, Int>, TileDecoded>()
    private val loadingTiles = HashMap<Pair<Int, Int>, kotlinx.coroutines.Deferred<ByteArray?>>()
    private val tileScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /**
     * What is at hand after [waitMs] at most for a square around [center], and whether it is everything. Tiles still on
     * their way go on loading for the next picture. z14 tiles (about 2.4 km wide) are kept, so neighbouring pictures
     * need no new download.
     */
    suspend fun areaFeatures(center: LatLon, halfMeters: Double, waitMs: Long = 15_000): Pair<MapFeatures, Boolean> {
        val tiles = tilesAlong(listOf(center), halfMeters, 14, 4)
        for (t in tiles) tileScope.launch { tile(t) }
        val deadline = System.currentTimeMillis() + waitMs
        var ready = readyTiles(tiles)
        while (ready.size < tiles.size && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(30)
            ready = readyTiles(tiles)
        }
        val out = MapFeatures(
            roads = ready.flatMap { it.unnamedRoads + it.namedRoads },
            water = ready.flatMap { it.water },
            green = ready.flatMap { it.green },
            waterways = ready.flatMap { it.waterways },
            railways = ready.flatMap { it.railways },
        )
        return out to (ready.size == tiles.size)
    }

    private fun readyTiles(wanted: List<Pair<Int, Int>>): List<TileDecoded> =
        synchronized(tileLock) { wanted.mapNotNull { decodedTiles[it] } }

    private suspend fun tile(c: Pair<Int, Int>): TileDecoded? {
        synchronized(tileLock) { decodedTiles[c] }?.let { return it }
        val data = tileData(c) ?: return null
        synchronized(tileLock) { decodedTiles[c] }?.let { return it }
        val t = MvtTile.decode(data, 14, c.first, c.second)
        synchronized(tileLock) {
            decodedTiles[c] = t
            while (decodedTiles.size > 9) decodedTiles.remove(decodedTiles.keys.first())
        }
        return t
    }

    private suspend fun tileData(c: Pair<Int, Int>): ByteArray? {
        val running = synchronized(tileLock) {
            rawTiles[c]?.let { return it }
            loadingTiles.getOrPut(c) { tileScope.async { downloadTile(c) } }
        }
        val d = running.await()
        synchronized(tileLock) {
            loadingTiles.remove(c)
            if (d != null && rawTiles[c] == null) {
                rawTiles[c] = d
                while (rawTiles.size > 24) rawTiles.remove(rawTiles.keys.first())
            }
        }
        return d
    }

    /** A connection can hang without an error: after 2.5 s the tile is asked for again over a second request. */
    private suspend fun downloadTile(c: Pair<Int, Int>): ByteArray? = coroutineScope {
        val template = template() ?: return@coroutineScope null
        val url = template.replace("{z}", "14").replace("{x}", "${c.first}").replace("{y}", "${c.second}")
        suspend fun fetch(): ByteArray? {
            val raw = runCatching { http.getBytes(url, timeoutMs = 7_000) }.getOrNull()
            return if (raw == null || raw.isEmpty()) null else MvtTile.gunzipIfNeeded(raw)
        }
        val first = async { fetch() }
        val second = async { kotlinx.coroutines.delay(2_500); fetch() }
        val got = kotlinx.coroutines.selects.select<ByteArray?> { first.onAwait { it }; second.onAwait { it } }
        val result = got ?: (if (first.isCompleted) second.await() else first.await())
        first.cancel(); second.cancel()
        result
    }

    // MARK: Vector tiles

    private suspend fun template(): String? {
        tileTemplate?.let { return it }
        val r = runCatching { http.get(tileInfoUrl, timeoutMs = 6_000) }.getOrNull() ?: return null
        if (r.code != 200) return null
        val t = runCatching {
            (Json.parseToJsonElement(r.body).jsonObject["tiles"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }
        }.getOrNull() ?: return null
        tileTemplate = t
        return t
    }

    private suspend fun vectorTileFeatures(route: List<LatLon>, roadRadius: Double): MapFeatures? {
        val origin = route.first()
        val template = template() ?: return null
        val zoom = 14
        val tiles = tilesAlong(route, 350.0, zoom, 14)
        if (tiles.isEmpty()) return null

        val cosLat = cos(origin.lat * Math.PI / 180.0)
        fun toMeters(c: LatLon) = ((c.lon - origin.lon) * cosLat * 111_320.0) to ((c.lat - origin.lat) * 110_540.0)
        val routeM = thin(route, 200).map(::toMeters)
        var minX = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        for (p in routeM) { minX = min(minX, p.first); maxX = max(maxX, p.first); minY = min(minY, p.second); maxY = max(maxY, p.second) }

        val fetched = coroutineScope {
            tiles.map { t ->
                async {
                    val url = template.replace("{z}", "$zoom").replace("{x}", "${t.first}").replace("{y}", "${t.second}")
                    val raw = runCatching { http.getBytes(url, timeoutMs = 7_000) }.getOrNull()
                    if (raw == null || raw.isEmpty()) null else t to MvtTile.gunzipIfNeeded(raw)
                }
            }.awaitAll().filterNotNull()
        }
        if (fetched.isEmpty()) return null

        fun distToRoute(p: Pair<Double, Double>): Double {
            if (routeM.size < 2) return routeM.firstOrNull()?.let { hypot(p.first - it.first, p.second - it.second) } ?: Double.MAX_VALUE
            var best = Double.MAX_VALUE
            for (i in 1 until routeM.size) best = min(best, segDist(p, routeM[i - 1], routeM[i]))
            return best
        }

        fun lineNearRoute(pts: List<Pair<Double, Double>>, limit: Double): Boolean {
            var pMinX = Double.MAX_VALUE; var pMaxX = -Double.MAX_VALUE
            var pMinY = Double.MAX_VALUE; var pMaxY = -Double.MAX_VALUE
            for (p in pts) { pMinX = min(pMinX, p.first); pMaxX = max(pMaxX, p.first); pMinY = min(pMinY, p.second); pMaxY = max(pMaxY, p.second) }
            if (pMaxX < minX - limit || pMinX > maxX + limit || pMaxY < minY - limit || pMinY > maxY + limit) return false
            for (p in pts) if (distToRoute(p) <= limit) return true
            if (pts.size >= 2) {
                val mid = ((pts.first().first + pts.last().first) * 0.5) to ((pts.first().second + pts.last().second) * 0.5)
                if (distToRoute(mid) <= limit) return true
            }
            return false
        }

        val namedRoads = ArrayList<Pair<RoadLine, List<Pair<Double, Double>>>>()
        val unnamed = ArrayList<Pair<RoadLine, List<Pair<Double, Double>>>>()
        val water = ArrayList<WaterArea>()
        val green = ArrayList<WaterArea>()
        val waterways = ArrayList<RoadLine>()
        val railways = ArrayList<RoadLine>()
        val places = ArrayList<MapPlace>()
        val seenPlaces = HashSet<String>()

        for ((tile, raw) in fetched) {
            val parsed = MvtTile.decode(raw, zoom, tile.first, tile.second)
            for (r in parsed.namedRoads) { val m = r.points.map(::toMeters); if (lineNearRoute(m, roadRadius)) namedRoads.add(r to m) }
            for (r in parsed.unnamedRoads) { val m = r.points.map(::toMeters); if (lineNearRoute(m, roadRadius)) unnamed.add(r to m) }
            for (w in parsed.water) {
                if (w.points.map(::toMeters).any { it.first >= minX - 450 && it.first <= maxX + 450 && it.second >= minY - 450 && it.second <= maxY + 450 }) water.add(w)
            }
            for (g in parsed.green) {
                if (g.points.map(::toMeters).any { it.first >= minX - 280 && it.first <= maxX + 280 && it.second >= minY - 280 && it.second <= maxY + 280 }) green.add(g)
            }
            for (w in parsed.waterways) {
                if (lineNearRoute(w.points.map(::toMeters), max(roadRadius, 300.0))) waterways.add(w)
            }
            for (rl in parsed.railways) {
                if (lineNearRoute(rl.points.map(::toMeters), max(roadRadius, 260.0))) railways.add(rl)
            }
            for (p in parsed.places) {
                if (!seenPlaces.add(p.kind + ":" + p.name)) continue
                if (distToRoute(toMeters(p.location)) <= (if (p.kind == "a") 650 else 220)) places.add(p)
            }
        }

        // Named road geometries first, then unnamed segments that are not duplicates of a kept named stretch.
        val roads = ArrayList<RoadLine>(namedRoads.size + unnamed.size)
        namedRoads.forEach { roads.add(it.first) }
        for ((road, m) in unnamed) {
            val mid = m[m.size / 2]
            var covered = false
            for ((_, nm) in namedRoads) {
                if (nm.size < 2) continue
                for (j in 1 until nm.size) if (segDist(mid, nm[j - 1], nm[j]) < 7.0) { covered = true; break }
                if (covered) break
            }
            if (!covered) roads.add(road)
        }
        return MapFeatures(roads, water, green, places, waterways, railways)
    }

    // MARK: Overpass

    private suspend fun overpassFeatures(route: List<LatLon>, radius: Int): Pair<MapFeatures, List<MapSignal>> {
        val line = thin(route, 45).joinToString(",") { String.format(Locale.ROOT, "%.5f,%.5f", it.lat, it.lon) }
        val types = "motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|service|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link"
        val query = """
            [out:json][timeout:10];
            (
              way["highway"~"^($types)${'$'}"](around:$radius,$line);
              way["natural"="water"](around:250,$line);
              way["waterway"="riverbank"](around:250,$line);
              relation["natural"="water"](around:250,$line);
              way["leisure"~"^(park|garden|pitch)${'$'}"](around:200,$line);
              node["place"~"^(suburb|quarter|neighbourhood)${'$'}"]["name"](around:700,$line);
              nwr["amenity"~"^(hospital|fuel|school|university|marketplace)${'$'}"]["name"](around:150,$line);
              node["highway"~"^(traffic_signals|speed_camera)${'$'}"](around:35,$line);
            );
            out geom;
        """.trimIndent()
        var last: Exception = IOException("no Overpass server answered")
        for (endpoint in endpoints) {
            try {
                val r = http.postForm(endpoint, "data=" + formEncode(query))
                // A busy server answers 429/504 with an HTML page: try the next one.
                if (r.code != 200) throw IOException("$endpoint HTTP ${r.code}")
                return parseOverpass(r.body)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        throw last
    }

    companion object {
        /** Percent-encoding like iOS (`alphanumerics` + `-._*` stay as they are). */
        fun formEncode(s: String): String {
            val sb = StringBuilder()
            for (b in s.toByteArray(Charsets.UTF_8)) {
                val c = b.toInt() and 0xFF
                val ch = c.toChar()
                if ((ch in 'a'..'z') || (ch in 'A'..'Z') || (ch in '0'..'9') || ch == '-' || ch == '.' || ch == '_' || ch == '*') sb.append(ch)
                else sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
            }
            return sb.toString()
        }

        fun roadClass(highway: String): Int = when (highway) {
            "motorway", "trunk", "primary", "motorway_link", "trunk_link", "primary_link" -> 3
            "secondary", "tertiary", "secondary_link", "tertiary_link" -> 2
            "residential", "unclassified", "living_street", "minor", "street", "street_limited" -> 1
            else -> 0
        }

        /** "50" -> 50, "50 mph" -> 80; "VN:urban", "none", "signals" -> null. */
        fun parseMaxspeed(raw: String?): Int? {
            val t = raw?.trim().orEmpty()
            if (t.isEmpty()) return null
            val first = t.split(';').firstOrNull() ?: t
            val digits = first.takeWhile { it.isDigit() }
            val value = digits.toIntOrNull() ?: return null
            if (value < 5 || value > 150) return null
            return if (first.lowercase().contains("mph")) Math.round(value * 1.609).toInt() else value
        }

        fun placeKind(tags: Map<String, String>): String? {
            if (tags["place"] != null) return "a"
            when (tags["amenity"]) {
                "hospital" -> return "h"
                "fuel" -> return "f"
                "school", "university" -> return "s"
                "marketplace" -> return "m"
            }
            if (tags["tourism"] != null) return "l"
            return null
        }

        fun isGreen(tags: Map<String, String>) = tags["leisure"] != null || tags["landuse"] != null || tags["natural"] == "wood"

        /** Keeps at most [maxPoints] evenly spaced points so queries stay short. */
        fun thin(points: List<LatLon>, maxPoints: Int): List<LatLon> {
            if (points.size <= maxPoints || maxPoints < 2) return points
            val step = (points.size - 1).toDouble() / (maxPoints - 1)
            return List(maxPoints) { i -> points[swiftRound(i * step)] }
        }

        private fun swiftRound(v: Double): Int = floor(v + 0.5).toInt()

        fun segDist(p: Pair<Double, Double>, a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
            val dx = b.first - a.first
            val dy = b.second - a.second
            val len2 = dx * dx + dy * dy
            var t = if (len2 > 0) ((p.first - a.first) * dx + (p.second - a.second) * dy) / len2 else 0.0
            t = max(0.0, min(1.0, t))
            return hypot(p.first - (a.first + t * dx), p.second - (a.second + t * dy))
        }

        /** Tiles (x, y) the route and a margin around it touch, route order, at most [maxTiles]. */
        fun tilesAlong(route: List<LatLon>, marginMeters: Double, zoom: Int, maxTiles: Int): List<Pair<Int, Int>> {
            val sample = thin(route, 120)
            val n = (1 shl zoom).toDouble()
            val maxIdx = (1 shl zoom) - 1
            val seen = HashSet<Pair<Int, Int>>()
            val ordered = ArrayList<Pair<Int, Int>>()
            fun tileFor(lat: Double, lon: Double): Pair<Int, Int> {
                val rad = max(-85.05, min(85.05, lat)) * Math.PI / 180.0
                val tx = max(0, min(maxIdx, floor((lon + 180.0) / 360.0 * n).toInt()))
                val ty = max(0, min(maxIdx, floor((1.0 - ln(tan(rad) + 1.0 / cos(rad)) / Math.PI) / 2.0 * n).toInt()))
                return tx to ty
            }
            for (c in sample) {
                val dLat = marginMeters / 110_540.0
                val dLon = marginMeters / max(10_000.0, cos(c.lat * Math.PI / 180.0) * 111_320.0)
                for ((la, lo) in listOf(c.lat to c.lon, (c.lat - dLat) to (c.lon - dLon), (c.lat - dLat) to (c.lon + dLon),
                    (c.lat + dLat) to (c.lon - dLon), (c.lat + dLat) to (c.lon + dLon))) {
                    val t = tileFor(la, lo)
                    if (seen.add(t)) {
                        ordered.add(t)
                        if (ordered.size >= maxTiles) return ordered
                    }
                }
            }
            return ordered
        }

        private fun meters(a: LatLon, b: LatLon): Double {
            val dx = (b.lon - a.lon) * 111_320.0 * cos(Math.toRadians(a.lat))
            val dy = (b.lat - a.lat) * 110_540.0
            return hypot(dx, dy)
        }

        fun deduplicateSignals(raw: List<MapSignal>): List<MapSignal> {
            val kept = ArrayList<MapSignal>()
            for (s in raw) {
                if (kept.none { it.kind == s.kind && meters(s.location, it.location) < 35 }) kept.add(s)
            }
            return kept
        }

        /** Greedily chains way segments that share end points into rings. */
        fun joinRings(segments: List<List<LatLon>>): List<List<LatLon>> {
            fun same(a: LatLon, b: LatLon) = abs(a.lat - b.lat) < 1e-7 && abs(a.lon - b.lon) < 1e-7
            val pool = segments.toMutableList()
            val rings = ArrayList<List<LatLon>>()
            while (pool.isNotEmpty()) {
                var ring: List<LatLon> = pool.removeAt(0)
                var extended = true
                while (extended && (!same(ring.first(), ring.last()) || ring.size < 3)) {
                    extended = false
                    val last = ring.last()
                    for (i in pool.indices) {
                        val seg = pool[i]
                        if (same(seg.first(), last)) { ring = ring + seg.drop(1); pool.removeAt(i); extended = true; break }
                        else if (same(seg.last(), last)) { ring = ring + seg.reversed().drop(1); pool.removeAt(i); extended = true; break }
                    }
                }
                rings.add(ring)
            }
            return rings
        }

        private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
        private fun points(a: JsonElement?): List<LatLon> =
            (a as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { o -> val la = o.num("lat"); val lo = o.num("lon"); if (la != null && lo != null) LatLon(la, lo) else null } }
        private fun centre(o: JsonObject): LatLon? {
            val b = o["bounds"] as? JsonObject ?: return null
            val a = b.num("minlat"); val c = b.num("maxlat"); val d = b.num("minlon"); val e = b.num("maxlon")
            return if (a != null && c != null && d != null && e != null) LatLon((a + c) / 2, (d + e) / 2) else null
        }

        /** Features and traffic signals out of an Overpass `out geom` answer (port of iOS `RoadsService.parse`). */
        fun parseOverpass(body: String): Pair<MapFeatures, List<MapSignal>> {
            val elements = try {
                Json.parseToJsonElement(body).jsonObject["elements"]?.jsonArray ?: throw IOException("not an Overpass answer")
            } catch (e: IOException) { throw e } catch (e: Exception) { throw IOException("bad Overpass answer", e) }
            val roads = ArrayList<RoadLine>(); val water = ArrayList<WaterArea>(); val green = ArrayList<WaterArea>()
            val places = ArrayList<MapPlace>(); val signals = ArrayList<MapSignal>()
            for (el in elements) {
                val e = el as? JsonObject ?: continue
                val type = e.str("type") ?: continue
                val tags = (e["tags"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap() ?: emptyMap()
                val lat = e.num("lat"); val lon = e.num("lon")
                if (type == "node" && lat != null && lon != null) {
                    val hw = tags["highway"]; val enf = tags["enforcement"]
                    if (hw == "traffic_signals" || hw == "speed_camera" || enf == "maxspeed" || enf == "traffic_signals") {
                        val isCam = hw == "speed_camera" || enf == "maxspeed"
                        val label = tags["name"] ?: (if (isCam) "Camera phạt nguội" else "Đèn giao thông")
                        signals.add(MapSignal(if (isCam) MapSignal.Kind.SPEED_CAMERA else MapSignal.Kind.TRAFFIC_LIGHT, label, LatLon(lat, lon)))
                        continue
                    }
                }
                val kind = placeKind(tags)
                val name = tags["name"]
                if (kind != null && !name.isNullOrEmpty()) {
                    val point = if (lat != null && lon != null) LatLon(lat, lon) else centre(e)
                    if (point != null) places.add(MapPlace(kind, name, point))
                    if (type == "node") continue
                }
                val geometry = points(e["geometry"])
                val highway = tags["highway"]
                if (highway != null && type == "way") {
                    if (geometry.size < 2) continue
                    roads.add(RoadLine(roadClass(highway), tags["name"], geometry, parseMaxspeed(tags["maxspeed"])))
                } else if (type == "way" && isGreen(tags)) {
                    if (geometry.size < 4) continue
                    green.add(WaterArea(geometry))
                    val c = centre(e)
                    if (tags["leisure"] == "park" && !name.isNullOrEmpty() && c != null) places.add(MapPlace("p", name, c))
                } else if (type == "way" && (tags["natural"] == "water" || tags["waterway"] == "riverbank")) {
                    if (geometry.size < 4) continue
                    water.add(WaterArea(geometry))
                } else if (type == "relation" && tags["natural"] == "water") {
                    val outers = (e["members"] as? JsonArray).orEmpty().mapNotNull { m ->
                        val mo = m as? JsonObject ?: return@mapNotNull null
                        if (mo.str("role") == "inner") return@mapNotNull null
                        points(mo["geometry"]).takeIf { it.size >= 2 }
                    }
                    for (ring in joinRings(outers)) if (ring.size >= 4) water.add(WaterArea(ring))
                }
            }
            return MapFeatures(roads, water, green, places) to signals
        }
    }
}
