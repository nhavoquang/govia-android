package com.nhavo.govia.core.watchproto

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.MapFeatures
import com.nhavo.govia.core.model.RoadLine
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.model.RouteTurn
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * Compares [WatchLive] with the unmodified iOS live stream (`NavModel.streamWatchLocation` and the reroute
 * classification of `prepare`, d02126e) run by `tools/ios-golden/live` on the same script
 * (`live/script.txt`): every packet sent to the watch, every reroute started, the off-route state.
 */
class WatchLiveGoldenTest {
    private val o = LatLon(10.7769, 106.7009)

    private fun coord(x: Double, y: Double) = LatLon(o.lat + y / 110_540, o.lon + x / (cos(o.lat * Math.PI / 180) * 111_320))

    private fun resource(path: String): String =
        javaClass.classLoader.getResource(path)?.readText(Charsets.UTF_8) ?: fail("missing resource $path")

    /** Same as main.swift `mk`. */
    private fun mk(v: List<Pair<Double, Double>>, turns: List<Triple<String, Int, String>>): RouteResult {
        val pts = ArrayList<LatLon>()
        var total = 0.0
        for (i in 0 until v.size - 1) {
            val dx = v[i + 1].first - v[i].first
            val dy = v[i + 1].second - v[i].second
            val len = sqrt(dx * dx + dy * dy)
            total += len
            val n = max(1, (len / 50).toInt())
            for (k in 0 until n) {
                val f = k.toDouble() / n.toDouble()
                pts += coord(v[i].first + dx * f, v[i].second + dy * f)
            }
        }
        pts += coord(v.last().first, v.last().second)
        val rt = turns.map { RouteTurn(it.first, 0.0, it.third, coord(v[it.second].first, v[it.second].second)) }
        return RouteResult(pts, total, total / 10, rt)
    }

    private val routes = mapOf(
        "A" to mk(
            listOf(0.0 to 0.0, 1200.0 to 0.0, 1200.0 to 900.0, 2000.0 to 900.0),
            listOf(Triple("left", 1, "Đinh Tiên Hoàng"), Triple("right", 2, "Tràng Tiền"), Triple("arrive", 3, "Nhà hát Lớn")),
        ),
        "B" to mk(
            listOf(600.0 to 60.0, 650.0 to 60.0, 700.0 to 0.0, 1200.0 to 0.0, 1200.0 to 900.0, 2000.0 to 900.0),
            listOf(
                Triple("right", 2, "Lê Thái Tổ"), Triple("left", 3, "Đinh Tiên Hoàng"),
                Triple("right", 4, "Tràng Tiền"), Triple("arrive", 5, "Nhà hát Lớn"),
            ),
        ),
        "C" to mk(
            listOf(1300.0 to 300.0, 2600.0 to 300.0, 2600.0 to 900.0, 2000.0 to 900.0),
            listOf(Triple("left", 1, "Hai Bà Trưng"), Triple("left", 2, "Lý Thường Kiệt"), Triple("arrive", 3, "Nhà hát Lớn")),
        ),
        "D" to mk(
            listOf(2000.0 to 900.0, 2000.0 to 0.0, 300.0 to 0.0),
            listOf(Triple("right", 1, "Trần Hưng Đạo"), Triple("arrive", 2, "Ga Hà Nội")),
        ),
    )

    private fun steps(from: Double, through: Double, by: Double): List<Double> {
        val out = ArrayList<Double>()
        var i = 0
        while (from + i * by <= through) { out += from + i * by; i++ }
        return out
    }

    private fun features(): MapFeatures {
        val roads = ArrayList<RoadLine>()
        roads += RoadLine(3, "Lê Thái Tổ", steps(0.0, 1200.0, 100.0).map { coord(it, 0.0) }, 50)
        roads += RoadLine(2, "Đinh Tiên Hoàng", steps(0.0, 900.0, 100.0).map { coord(1200.0, it) }, 40)
        for (k in 1 until 10) {
            val x = k * 250.0
            roads += RoadLine(k % 3, if (k % 2 == 0) "Phố Huế $k" else null, steps(-300.0, 1200.0, 150.0).map { coord(x, it) })
        }
        return MapFeatures(roads = roads)
    }

    private fun bits(d: Double) = java.lang.Double.doubleToRawLongBits(d).toULong().toString(16)

    private fun kotlinLines(): List<String> {
        val out = ArrayList<String>()
        val live = WatchLive()
        var opts = LiveOptions()
        var useFeatures = false
        var destination = false
        var isRouting = false
        var routeCounter = 0
        var nowMs = 0L
        var packed: WatchRoute? = null
        for (raw in resource("live/script.txt").replace("\r\n", "\n").split('\n')) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            out += "> $line"
            val w = line.split(' ')
            when (w[0]) {
                "opts" -> {
                    for (kv in w.drop(1)) {
                        val (k, s) = kv.split('=')
                        val v = s.toInt()
                        opts = when (k) {
                            "sl" -> opts.copy(showSpeedLimit = v == 1)
                            "mode" -> opts.copy(mapMode = v)
                            "rd" -> opts.copy(roadDetail = v)
                            "sn" -> opts.copy(showStreetNames = v == 1)
                            "blk" -> opts.copy(showBlocks = v == 1)
                            "al" -> opts.copy(showAlerts = v == 1)
                            else -> fail(kv)
                        }
                    }
                    live.options = opts
                }
                "features" -> useFeatures = w[1] == "1"
                "dest" -> destination = w[1] == "1"
                "prepare" -> {
                    isRouting = false
                    val result = routes.getValue(w[1])
                    val f = if (useFeatures) features() else MapFeatures()
                    var p = WatchPacker.build(result, f)!!
                    if (p.speeds.isEmpty() && f.roads.isNotEmpty()) {
                        p = p.copy(speeds = WatchPacker.inferredSpeedLimits(p.route, f.roads, p.origin))
                    }
                    packed = p
                    live.routePrepared(result.coordinates, p, f, isReroute = w[2] == "1", nowMs = nowMs)
                }
                "deliver" -> {
                    routeCounter += 1
                    live.start(packed!!, routeCounter)
                }
                "fix" -> {
                    val t = w[1].toDouble()
                    nowMs = (t * 1000).roundToLong()
                    val c = coord(w[2].toDouble(), w[3].toDouble())
                    val fix = Fix(c.lat, c.lon, w[4].toDouble(), w[5].toDouble(), w[6].toDouble(), t)
                    val r = live.onFix(fix, nowMs, canReroute = !isRouting && destination, force = w.size > 7 && w[7] == "force")
                    r.packets.forEach { out += "  $it" }
                    if (r.reroute) {
                        isRouting = true
                        out += "  recalc h=${r.rerouteHeading?.let(::bits) ?: "nil"} reroute=true"
                    }
                }
                "wreroute" -> {
                    nowMs = (w[1].toDouble() * 1000).roundToLong()
                    live.watchRerouteRequested(coord(w[2].toDouble(), w[3].toDouble()))
                    isRouting = true
                    out += "  recalc h=nil reroute=true"
                }
                "fail" -> { isRouting = false; live.rerouteFailed() }
                "started" -> live.resetViewport()
                "end" -> live.stop()
                else -> fail(line)
            }
            out += "  off=${live.offRouteState}"
        }
        return out
    }

    @Test
    fun matchesIosLiveStreamLineByLine() {
        val expected = resource("golden/ios-live-d02126e.txt").replace("\r\n", "\n").trimEnd('\n').split('\n')
        val actual = kotlinLines()
        for (i in 0 until minOf(expected.size, actual.size)) assertEquals(expected[i], actual[i], "line ${i + 1}")
        assertEquals(expected.size, actual.size, "line count")
    }
}
