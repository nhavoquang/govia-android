package com.nhavo.govia.core.routing

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.model.TravelMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * Compares [ValhallaRouter]'s request builder and answer parser with the unmodified iOS `ValhallaRouter.swift`
 * (d02126e), run by `tools/ios-golden/valhalla/main.swift` on real Valhalla answers (`resources/valhalla`,
 * fetched from valhalla1.openstreetmap.de). Same lines in the same order; doubles compared by bits.
 */
class ValhallaGoldenTest {
    private fun b(d: Double): String = java.lang.Double.doubleToRawLongBits(d).toULong().toString(16)

    private fun resource(path: String): String =
        javaClass.classLoader.getResource(path)?.readText(Charsets.UTF_8) ?: fail("missing resource $path")

    private fun MutableList<String>.dumpRoute(r: RouteResult) {
        var sum = 0uL
        for (c in r.coordinates) {
            sum += java.lang.Double.doubleToRawLongBits(c.lat).toULong() + java.lang.Double.doubleToRawLongBits(c.lon).toULong() * 3uL
        }
        val first = r.coordinates.firstOrNull()?.let { b(it.lat) + "," + b(it.lon) } ?: "-"
        val last = r.coordinates.lastOrNull()?.let { b(it.lat) + "," + b(it.lon) } ?: "-"
        add("route ${r.source.name.lowercase()} d=${b(r.distance)} t=${b(r.duration)} n=${r.coordinates.size} first=$first last=$last sum=${sum.toString(16)}")
        for (t in r.turns) add("turn ${t.direction}|${b(t.distance)}|${t.street}|${b(t.location.lat)},${b(t.location.lon)}")
    }

    private fun MutableList<String>.parse(name: String, text: String) {
        add("== $name")
        try {
            for (r in ValhallaRouter.parseAll(text)) dumpRoute(r)
        } catch (_: RoutingException) {
            add("error")
        }
    }

    /** JSON with numbers compared as doubles (Swift prints 0.0 as 0). */
    private fun norm(e: JsonElement): Any? = when (e) {
        is JsonObject -> e.mapValues { norm(it.value) }.toSortedMap()
        is JsonArray -> e.map { norm(it) }
        is JsonPrimitive -> if (e.isString) e.content else e.doubleOrNull
    }

    @Test
    fun matchesIos() {
        val golden = resource("golden/ios-valhalla-6293e0e.txt").replace("\r\n", "\n").trimEnd('\n').split("\n")
        val out = mutableListOf<String>()
        val fixtures = listOf(
            "danang-dragonbridge-airport-moto-heading", "hanoi-hoankiem-mydinh-moto-alt", "hanoi-via2-moto",
            "hcm-benthanh-landmark81-car-alt", "hcm-danchu-moto-alt", "hcm-hangxanh-moto",
        )
        for (f in fixtures) out.parse(f, resource("valhalla/$f.json"))
        val odd = listOf(
            "empty" to "{}",
            "not-json" to "<html>502</html>",
            "no-legs" to """{"trip":{"legs":[]}}""",
            "one-point" to """{"trip":{"legs":[{"shape":"_c`|@_c`|@","maneuvers":[{"type":1,"length":0.1}]}]}}""",
            "no-arrive" to """{"trip":{"legs":[{"shape":"_c`|@_c`|@_ibE_ibE","summary":{"length":1.5,"time":90},"maneuvers":[{"type":1,"length":0.5,"street_names":["A"]},{"type":10,"length":1.0,"begin_shape_index":1,"street_names":["B"]}]}]}}""",
        )
        for ((n, t) in odd) out.parse(n, t)

        val routeLines = golden.filter { !it.startsWith("req ") }
        assertEquals(routeLines.size, out.size, "line count")
        for (i in out.indices) assertEquals(routeLines[i], out[i], "line ${i + 1}")

        // Requests: same JSON as iOS (key order and number spelling aside).
        val a = LatLon(10.779918, 106.679091)
        val z = LatLon(10.775999, 106.685)
        val reqs = mapOf(
            "moto-alt" to ValhallaRouter.buildRequestJson(a, z, emptyList(), TravelMode.MOTO, null, 2, true),
            "moto-heading" to ValhallaRouter.buildRequestJson(a, z, emptyList(), TravelMode.MOTO, 359.5, 0, true),
            "moto-heading-neg" to ValhallaRouter.buildRequestJson(a, z, emptyList(), TravelMode.MOTO, -90.5, 0, true),
            "car-via" to ValhallaRouter.buildRequestJson(a, z, listOf(a to 12.5, z to Double.NaN), TravelMode.CAR, Double.POSITIVE_INFINITY, 0, true),
            "car-en" to ValhallaRouter.buildRequestJson(a, z, emptyList(), TravelMode.CAR, 45.0, 2, false),
        )
        val iosReqs = golden.filter { it.startsWith("req ") }
        assertEquals(reqs.size, iosReqs.size)
        for (line in iosReqs) {
            val name = line.removePrefix("req ").substringBefore(' ')
            val ios = Json.parseToJsonElement(line.substringAfter("req $name "))
            val mine = Json.parseToJsonElement(reqs[name] ?: fail("no request $name"))
            assertEquals(norm(ios), norm(mine), "request $name")
        }
    }

    @Test
    fun polyline6() {
        val pts = ValhallaRouter.decodePolyline6("_c`|@_c`|@_ibE_ibE")
        assertEquals(listOf(LatLon(1.0, 1.0), LatLon(1.1, 1.1)), pts)
    }
}
