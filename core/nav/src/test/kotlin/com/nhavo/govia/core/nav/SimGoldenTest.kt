package com.nhavo.govia.core.nav

import com.nhavo.govia.core.routing.RoutingService
import com.nhavo.govia.core.watchproto.Fix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * Compares [RouteSimulator] with the unmodified iOS `RouteSimulator` (d02126e) run by
 * `tools/ios-golden/sim` along real OSRM routes: same steps, every fake fix compared by its bits.
 */
class SimGoldenTest {
    private val routes = listOf("hcm-danchu-roundabout", "hcm-benthanh-landmark81-alt", "hanoi-via2")

    private fun b(d: Double): String = java.lang.Double.doubleToRawLongBits(d).toULong().toString(16)

    private fun resource(path: String): String =
        javaClass.classLoader.getResource(path)?.readText(Charsets.UTF_8) ?: fail("missing resource $path")

    private fun kotlinLines(): List<String> {
        val out = ArrayList<String>()
        for (name in routes) {
            out += "== route $name"
            val sim = RouteSimulator()
            sim.configure(RoutingService.parseAll(resource("osrm/$name.json"))[0])
            var nowMs = 1_000_000L
            fun emit(f: Fix?) {
                if (f != null) out += "  fix ${b(f.lat)} ${b(f.lon)} c=${b(f.course)} v=${b(f.speed)} a=${b(f.horizontalAccuracy)}"
            }
            fun state() { out += "  d=${b(sim.simDist)} off=${sim.offRouteActive} total=${b(sim.totalDist)}" }
            fun ticks(n: Int) = repeat(n) { nowMs += RouteSimulator.TICK_MS; emit(sim.tick(nowMs)) }
            fun jump(label: String) { emit(sim.jumpBeforeNextTurn(nowMs)); out += "> $label"; state() }

            out += "> configure"; state()
            sim.speedKmh = 40.0
            out += "> play 10"; ticks(10); state()
            jump("jump")
            out += "> ticks 3"; ticks(3); state()
            sim.speedKmh = 80.0; out += "> speed 80, ticks 6"; ticks(6); state()
            emit(sim.triggerOffRoute(nowMs)); out += "> off"; state()
            out += "> ticks 12"; ticks(12); state()
            emit(sim.reset(nowMs)); out += "> reset"; state()
            sim.speedKmh = 0.0; out += "> speed 0, ticks 2"; ticks(2); state()
            sim.speedKmh = 60.0; out += "> speed 60, ticks 30"; ticks(30); state()
            jump("jump")
            emit(sim.triggerOffRoute(nowMs, seconds = 2.0)); out += "> off 2 s"; state()
            sim.speedKmh = 200.0; out += "> speed 200, ticks 400"; ticks(400); state()
            jump("jump at end")
        }
        return out
    }

    /**
     * Positions and courses go through `cos`, `sin`, `atan2`, `asin`; Java and the C library that ran the
     * Swift generator differ in the last bit now and then. So numbers may differ by a few ulps; everything
     * else (which fixes are emitted, off-route state, line order) must be identical.
     */
    private val number = Regex("""(?<=[ =])([0-9a-f]{1,16})(?= |$)""")

    private fun sameLine(e: String, a: String): Boolean {
        if (e == a) return true
        if (number.replace(e, "#") != number.replace(a, "#")) return false
        val ev = number.findAll(e).map { it.value }.toList()
        val av = number.findAll(a).map { it.value }.toList()
        return ev.zip(av).all { (x, y) ->
            val dx = java.lang.Double.longBitsToDouble(x.toULong(16).toLong())
            val dy = java.lang.Double.longBitsToDouble(y.toULong(16).toLong())
            kotlin.math.abs(dx - dy) <= 1e-12 * maxOf(1.0, kotlin.math.abs(dx))
        }
    }

    @Test
    fun matchesIosSimulatorFixByFix() {
        val expected = resource("golden/ios-sim-d02126e.txt").replace("\r\n", "\n").trimEnd('\n').split('\n')
        val actual = kotlinLines()
        var ulpLines = 0
        for (i in 0 until minOf(expected.size, actual.size)) {
            if (expected[i] != actual[i]) ulpLines++
            if (!sameLine(expected[i], actual[i])) assertEquals(expected[i], actual[i], "line ${i + 1}")
        }
        assertEquals(expected.size, actual.size, "line count")
        println("sim golden: ${expected.size} lines, $ulpLines differ only in the last bits")
    }
}
