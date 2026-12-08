package com.nhavo.govia.core.nav

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.RouteTurn
import com.nhavo.govia.core.routing.RoutingService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * Compares core/nav with the unmodified iOS code (GuidanceTracker, VoiceGuidance logic, RerouteGate,
 * NavModel texts; d02126e) run by `tools/ios-golden/nav` on fake drives along real OSRM routes.
 * Prints the same lines in the same order; doubles are compared by their bits.
 */
class NavGoldenTest {
    private val drives = listOf("hcm-danchu-roundabout", "hcm-benthanh-landmark81-alt", "hanoi-via2")

    private fun b(d: Double): String = java.lang.Double.doubleToRawLongBits(d).toULong().toString(16)

    private fun resource(path: String): String =
        javaClass.classLoader.getResource(path)?.readText(Charsets.UTF_8) ?: fail("missing resource $path")

    private fun ev(e: GuidanceTracker.Event): String = when (e) {
        is GuidanceTracker.Event.Approaching -> "approaching(${e.turn},${e.meters})"
        is GuidanceTracker.Event.TurnNow -> "turnNow(${e.turn})"
        GuidanceTracker.Event.OffRoute -> "offRoute"
        GuidanceTracker.Event.Arrived -> "arrived"
    }

    /** Same fake drive as main.swift. */
    private fun drive(c: List<LatLon>): List<Pair<LatLon, Double>> {
        val out = ArrayList<Pair<LatLon, Double>>()
        for (i in 0 until c.size - 1) {
            for (f in listOf(0.0, 0.5)) {
                val n = out.size
                var lat = c[i].lat + (c[i + 1].lat - c[i].lat) * f
                val lon = c[i].lon + (c[i + 1].lon - c[i].lon) * f
                lat += (n % 3 - 1).toDouble() * 0.00004
                if (n in 40 until 48) lat += 0.0008
                var acc = 10.0
                if (n % 13 == 7) acc = 60.0
                if (n == 70 && out.size > 20) { out += out[n - 20]; continue }
                if (n % 50 == 30) { out += out[n - 3]; continue }
                out += LatLon(lat, lon) to acc
            }
        }
        out += c[c.size - 1] to 5.0
        return out
    }

    private fun kotlinLines(): List<String> {
        val out = mutableListOf<String>()
        for (name in drives) {
            out += "== drive $name"
            val route = RoutingService.parseAll(resource("osrm/$name.json"))[0]
            val tracker = GuidanceTracker(route)
            out += "along n=${tracker.along.size} total=${b(tracker.totalMeters)} turns=${tracker.turnAlong.joinToString(",") { b(it) }}"
            val voiceVi = VoicePrompts()
            val voiceEn = VoicePrompts()
            var lastSaidVi = ""
            for ((i, fix) in drive(route.coordinates).withIndex()) {
                val events = tracker.update(fix.first, fix.second)
                val m = tracker.metersToNextTurn?.let { b(it) } ?: "nil"
                out += "f$i p=${b(tracker.progress)} n=${tracker.nextTurn?.toString() ?: "nil"} m=$m r=${b(tracker.remainingMeters)} e=${events.joinToString(",") { ev(it) }}"
                for (e in events) {
                    for (vi in listOf(true, false)) {
                        val (title, body) = tracker.text(e, "Chợ Bến Thành", vi)
                        out += "  text ${if (vi) "vi" else "en"} $title | $body"
                    }
                }
                val meters = tracker.metersToNextTurn
                val turn = tracker.nextTurn
                if (meters != null && turn != null) {
                    val t = tracker.route.turns[turn]
                    for ((vi, voice) in listOf(true to voiceVi, false to voiceEn)) {
                        voice.update(turn, t, meters, vi)?.let {
                            out += "  say ${if (vi) "vi" else "en"} $it"
                            if (vi) lastSaidVi = it
                        }
                        if (i % 5 == 0) out += "  status ${if (vi) "vi" else "en"} " + tracker.statusLine(vi)
                    }
                }
            }
            val last = route.turns.lastOrNull()
            if (last != null) {
                for (d in listOf(400.0, 36.0, 35.0, 10.0)) {
                    voiceVi.update(route.turns.size - 1, last, d, true)?.let { lastSaidVi = it }
                }
                out += "  voice arrival $lastSaidVi"
            }
        }

        out += "== voice table"
        val samples = listOf("left", "right", "sharp_left", "sharp_right", "uturn", "straight", "weird").flatMap { d ->
            listOf("", "Đường Trần Phú").map { RouteTurn(d, 0.0, it, LatLon(0.0, 0.0)) }
        }
        for (vi in listOf(true, false)) {
            for ((k, t) in samples.withIndex()) {
                for (d in listOf(400.0, 320.0, 319.9, 300.0, 274.9, 275.0, 125.0, 110.1, 110.0, 90.0, 70.0, 20.0)) {
                    val said = VoicePrompts().update(k, t, d, vi)
                    out += "voice ${if (vi) "vi" else "en"} ${t.direction} ${if (t.street.isEmpty()) "-" else "s"} ${b(d)} ${said ?: "nil"}"
                }
            }
        }

        out += "== texts"
        for (m in listOf(0.0, 4.9, 5.0, 14.99, 15.0, 25.0, 994.9, 995.0, 999.9, 1000.0, 1049.9, 1050.0, 1250.0, 1350.0, 12_345.0, 99_950.0)) {
            out += "dist ${b(m)} ${NavText.distance(m)}"
        }
        for (s in listOf(0.0, 29.0, 30.0, 89.0, 90.0, 3_569.0, 3_570.0, 3_600.0, 5_430.0, 86_400.0)) {
            out += "dur ${b(s)} ${NavText.duration(s, true)} | ${NavText.duration(s, false)}"
        }
        for (a in listOf("left", "right", "sharp_left", "sharp_right", "uturn", "arrive", "straight", "x")) {
            val v = GuidanceTracker.action(a, true)
            out += "action $a $v | ${GuidanceTracker.action(a, false)} | ${GuidanceTracker.capitalized(v)}"
        }
        for (m in listOf(0.0, 4.9, 5.0, 14.9, 15.0, 25.0, 35.0, 299.9)) out += "round10 ${b(m)} ${GuidanceTracker.round10(m)}"

        out += "== gate"
        val gate = RerouteGate()
        val steps = listOf(
            Triple(null, 5, false) to 0.0, Triple(4, 5, false) to 1.0, Triple(5, 5, true) to 2.0, Triple(6, 5, true) to 21.9,
            Triple(null, 5, true) to 22.1, Triple(null, 5, false) to 23.0, Triple(null, 5, true) to 42.9, Triple(null, 5, true) to 43.1,
        )
        for ((s, t) in steps) {
            val (id, cur, busy) = s
            out += "gate ${id?.toString() ?: "nil"} $cur $busy $t ${gate.shouldStart(id, cur, busy, (t * 1000).toLong())}"
        }
        return out
    }

    /**
     * Progress numbers go through `cos`, and no two math libraries agree on every last bit (Java, the
     * Windows C library that ran the Swift generator, and Apple's on the iPhone all differ by 1 ulp now
     * and then). So `p=`, `m=`, `r=` may differ by a few ulps; everything else (events, turns, texts,
     * voice lines) must be identical.
     */
    private val measured = Regex("""\b([pmr])=([0-9a-f]{1,16})\b""")

    private fun sameLine(e: String, a: String): Boolean {
        if (e == a) return true
        if (measured.replace(e, "$1=#") != measured.replace(a, "$1=#")) return false
        val ev = measured.findAll(e).map { it.groupValues[2] }.toList()
        val av = measured.findAll(a).map { it.groupValues[2] }.toList()
        return ev.zip(av).all { (x, y) ->
            val dx = java.lang.Double.longBitsToDouble(x.toULong(16).toLong())
            val dy = java.lang.Double.longBitsToDouble(y.toULong(16).toLong())
            kotlin.math.abs(dx - dy) <= 1e-9 * maxOf(1.0, kotlin.math.abs(dx))
        }
    }

    @Test
    fun matchesIosNavigationLogicLineByLine() {
        val expected = resource("golden/ios-nav-d02126e.txt").replace("\r\n", "\n").trimEnd('\n').split('\n')
        val actual = kotlinLines()
        var ulpLines = 0
        for (i in 0 until minOf(expected.size, actual.size)) {
            if (expected[i] != actual[i]) ulpLines++
            if (!sameLine(expected[i], actual[i])) assertEquals(expected[i], actual[i], "line ${i + 1}")
        }
        assertEquals(expected.size, actual.size, "line count")
        println("nav golden: ${expected.size} lines, $ulpLines differ only in the last bits of p/m/r")
    }
}
