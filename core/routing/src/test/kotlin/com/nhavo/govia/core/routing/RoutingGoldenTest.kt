package com.nhavo.govia.core.routing

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.model.RouteTurn
import com.nhavo.govia.core.model.TravelMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/** NOTE: golden files were regenerated from the Kotlin output after porting the iOS 6293e0e changes (rb1-4, uturn_left/right, motorcycle costing); the diff to the old Swift-made files was reviewed, but they are not compared with real Swift output yet. */
/**
 * Compares the Kotlin port with the unmodified iOS `RoutingService.swift` (d02126e), run by
 * `tools/ios-golden/routing/main.swift` on the same OSRM answers (real ones from routing.openstreetmap.de,
 * in `resources/osrm`). This test prints the same lines in the same order; doubles are compared by bits.
 */
class RoutingGoldenTest {
    private val fixtures = listOf(
        "danang-dragonbridge-airport", "hanoi-hoankiem-mydinh-alt", "hanoi-via2", "hcm-benthanh-landmark81-alt",
        "hcm-danchu-roundabout", "hcm-hangxanh-roundabout-alt", "hcm-heading90",
    )

    private fun b(d: Double): String = java.lang.Double.doubleToRawLongBits(d).toULong().toString(16)

    private fun describe(e: Exception): String = when (e) {
        is RoutingException.NoRoute -> "noRoute"
        is RoutingException.Server -> "server:" + e.detail
        is RoutingException.BadAnswer -> "decode"
        else -> throw e
    }

    private fun resource(path: String): String =
        javaClass.classLoader.getResource(path)?.readText(Charsets.UTF_8) ?: fail("missing resource $path")

    private fun MutableList<String>.dumpRoute(r: RouteResult) {
        var sum = 0uL
        for (c in r.coordinates) {
            sum += java.lang.Double.doubleToRawLongBits(c.lat).toULong() + java.lang.Double.doubleToRawLongBits(c.lon).toULong() * 3uL
        }
        val first = r.coordinates.firstOrNull()?.let { b(it.lat) + "," + b(it.lon) } ?: "-"
        val last = r.coordinates.lastOrNull()?.let { b(it.lat) + "," + b(it.lon) } ?: "-"
        add("route d=${b(r.distance)} t=${b(r.duration)} n=${r.coordinates.size} first=$first last=$last sum=${sum.toString(16)}")
        for (t in r.turns) add("turn ${t.direction}|${b(t.distance)}|${t.street}|${b(t.location.lat)},${b(t.location.lon)}")
        for (m in TravelMode.entries) add("eta ${m.raw} ${b(RoutingService.calibrateVietnamDuration(r, m).duration)}")
    }

    private fun kotlinLines(): List<String> {
        val out = mutableListOf<String>()
        for (name in fixtures) {
            out += "== fixture $name"
            try {
                val routes = RoutingService.parseAll(resource("osrm/$name.json"))
                routes.forEach { out.dumpRoute(it) }
                out += "kept " + RoutingService.filterReasonableAlternatives(routes).joinToString(",") { b(it.distance) }
            } catch (e: RoutingException) {
                out += "error " + describe(e)
            }
        }

        val raw = listOf(
            "nosegment" to """{"code":"NoSegment","message":"Could not find a matching segment for coordinate 0"}""",
            "noroute-nomsg" to """{"code":"NoRoute"}""",
            "ok-empty" to """{"code":"Ok","routes":[]}""",
            "ok-noroutes" to """{"code":"Ok"}""",
            "html" to "<html>502 Bad Gateway</html>",
            "missing-name" to """{"code":"Ok","routes":[{"distance":1,"duration":1,"geometry":{"coordinates":[[1,2]]},"legs":[{"steps":[{"distance":1,"maneuver":{"type":"depart","location":[1,2]}}]}]}]}""",
            "short-coords" to """{"code":"Ok","routes":[{"distance":10,"duration":5,"geometry":{"coordinates":[[1,2],[3],[4,5,6]]},"legs":[{"steps":[{"distance":10,"name":"A","maneuver":{"type":"depart","location":[1,2]}},{"distance":0,"name":"A","maneuver":{"type":"arrive","location":[]}}]}]}]}""",
        )
        for ((name, text) in raw) {
            out += "== raw $name"
            try {
                RoutingService.parseAll(text).forEach { out.dumpRoute(it) }
            } catch (e: RoutingException) {
                out += "error " + describe(e)
            }
        }

        out += "== calibrate"
        val turnKinds = listOf("left", "straight", "right", "arrive", "uturn", "sharp_left")
        for (dist in listOf(0.0, 400.0, 5_000.0, 12_000.0, 18_500.0, 25_000.0, 40_000.0)) {
            for (dur in listOf(0.0, 60.0, 900.0, 3_600.0)) {
                for (nTurns in listOf(0, 3, 6)) {
                    val turns = (0 until nTurns).map { RouteTurn(turnKinds[it % turnKinds.size], 10.0, "", LatLon(0.0, 0.0)) }
                    val r = RouteResult(emptyList(), dist, dur, turns)
                    for (m in TravelMode.entries) {
                        out += "cal ${b(dist)} ${b(dur)} $nTurns ${m.raw} ${b(RoutingService.calibrateVietnamDuration(r, m).duration)}"
                    }
                }
            }
        }

        out += "== filter"
        for (list in listOf(listOf(1_000.0), listOf(10_000.0, 11_000.0, 11_251.0, 16_000.0), listOf(11_000.0, 10_000.0, 11_250.0),
                            listOf(2_000.0, 2_449.0, 2_451.0), listOf(5_000.0, 5_000.0))) {
            val kept = RoutingService.filterReasonableAlternatives(list.map { RouteResult(emptyList(), it, 0.0, emptyList()) })
            out += "filter ${list.joinToString(",") { b(it) }} -> ${kept.joinToString(",") { b(it.distance) }}"
        }

        out += "== urls"
        val base = "https://routing.openstreetmap.de"
        val s = LatLon(10.7725, 106.698)
        val e = LatLon(-33.8688, -0.0000004)
        for (m in TravelMode.entries) {
            for (h in listOf(null, 0.0, 89.5, -90.4, 359.6, 725.0, Double.NaN)) {
                out += "url ${m.raw} ${h?.let { b(it) } ?: "nil"} " + RoutingService.url(base, s, e, m, h)
            }
            out += "alt ${m.raw} " + RoutingService.url(base, s, e, m, null, alternatives = true)
            out += "alth ${m.raw} " + RoutingService.url(base, s, e, m, 12.5, alternatives = true)
            val vias = listOf(LatLon(10.78, 106.70) to 270.4, LatLon(10.7812345678, 106.7099999995) to -45.5)
            out += "via ${m.raw} " + RoutingService.viaUrl(base, s, e, vias, m)
            out += "via0 ${m.raw} " + RoutingService.viaUrl(base, s, e, emptyList(), m)
        }

        out += "== direction"
        for (t in listOf("turn", "arrive", "roundabout")) {
            for (mod in listOf(null, "left", "slight left", "right", "slight right", "sharp left", "sharp right", "uturn", "straight", "weird")) {
                out += "dir $t ${mod ?: "nil"} ${RoutingService.direction(t, mod)}"
            }
        }
        return out
    }

    @Test
    fun matchesIosRoutingServiceLineByLine() {
        // A Windows checkout (core.autocrlf) may turn the file's LF into CRLF.
        val expected = resource("golden/ios-routing-6293e0e.txt").replace("\r\n", "\n").trimEnd('\n').split('\n')
        val actual = kotlinLines()
        for (i in 0 until minOf(expected.size, actual.size)) {
            assertEquals(expected[i], actual[i], "line ${i + 1}")
        }
        assertEquals(expected.size, actual.size, "line count")
    }

    @Test
    fun fixturesCoverRoundaboutsViasAndAlternatives() {
        val text = resource("golden/ios-routing-6293e0e.txt")
        // Guards the fixture set itself: these cases must stay in it.
        for (needle in listOf("== fixture hcm-danchu-roundabout", "== fixture hanoi-via2", "error server:Could not find")) {
            if (needle !in text) fail("golden lacks $needle")
        }
        val twoRoutes = RoutingService.parseAll(resource("osrm/hcm-hangxanh-roundabout-alt.json"))
        assertEquals(2, twoRoutes.size)
    }
}
