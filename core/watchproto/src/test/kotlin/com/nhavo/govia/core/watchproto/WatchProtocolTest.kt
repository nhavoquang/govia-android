package com.nhavo.govia.core.watchproto

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.MapFeatures
import com.nhavo.govia.core.model.RoadLine
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.model.RouteTurn
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Property checks from govia-ios `WatchProtocolTests`: every message is valid JSON, fits in 900 bytes,
 * comes in the right order, and the route decodes back to exactly what was packed.
 */
class WatchProtocolTest {

    private val alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz-_"

    /** Mirror of the watch's decoder (wire_decode.js). */
    private fun decodeInts(z: String): List<Int> {
        val out = ArrayList<Int>()
        var value = 0L
        var shift = 1L
        for (ch in z) {
            val i = alphabet.indexOf(ch)
            if (i < 0) fail("bad char $ch")
            if (i >= 32) {
                value += (i - 32) * shift
                shift *= 32
            } else {
                value += i * shift
                out.add((if (value % 2 == 0L) value / 2 else -(value + 1) / 2).toInt())
                value = 0
                shift = 1
            }
        }
        assertEquals(1L, shift, "unterminated varint")
        return out
    }

    private val origin = LatLon(21.0245, 105.8412)
    private fun coord(x: Double, y: Double) =
        LatLon(origin.lat + y / 110_540, origin.lon + x / (cos(origin.lat * Math.PI / 180) * 111_320))

    private fun route(): RouteResult {
        val pts = (0 until 400).map { i -> coord(i * 23.0, (if (i % 2 == 0) 0.0 else 35.0) + (i / 50) * 120.0) }
        val turns = (40 until 400 step 40).map { RouteTurn("right", 900.0, "Phố \"Hàng\" \\ $it", pts[it]) } +
            RouteTurn("arrive", 120.0, "Hồ Hoàn Kiếm", pts.last())
        return RouteResult(pts, 9_800.0, 1_500.0, turns)
    }

    private fun features() = MapFeatures(roads = (0 until 60).map { i ->
        RoadLine(i % 4, if (i % 2 == 0) "Đường $i" else null, (0 until 25).map { coord(i * 150.0 + it * 30.0, (i % 10) * 40.0 - 100 + (it % 3) * 8.0) })
    })

    private fun stringField(json: String, key: String): String? =
        Regex("\"$key\":\"([^\"]*)\"").find(json)?.groupValues?.get(1)

    private fun intField(json: String, key: String): Int? =
        Regex("\"$key\":(-?\\d+)").find(json)?.groupValues?.get(1)?.toInt()

    @Test
    fun specExamples() {
        assertEquals(listOf("0", "2", "1", "U", "V", "W1", "m-1", "r2"),
            listOf(0, 1, -1, 15, -16, 16, 1000, -43).map { WatchPacker.encodeInt(it) })
        assertEquals(listOf("{\"t\":\"route\",\"k\":0,\"z\":\"301r2f46\"}"),
            WatchPacker.encodeRoute(listOf(XY(-2, 0), XY(-3, -43), XY(-72, -40))))
    }

    @Test
    fun everyMessageIsValidSmallAndOrdered() {
        val packed = WatchPacker.build(route(), features())!!.copy(destinationName = "Hồ \"Gươm\" / Hà Nội")
        val cases = listOf(WatchPacker.messages(packed, 7) to packed.route, WatchPacker.slimMessages(packed, 7, 2) to null)
        for ((msgs, expectedRoute) in cases) {
            val kinds = ArrayList<String>()
            val routePoints = ArrayList<XY>()
            var startN = -1
            for ((i, m) in msgs.withIndex()) {
                assertTrue(WatchPacker.utf8Size(m) <= WatchPacker.MAX_MESSAGE_BYTES, "message $i too big")
                assertTrue(JsonCheck.isValid(m), "message $i is not valid JSON: $m")
                val t = stringField(m, "t")!!
                kinds.add(t)
                when (t) {
                    "start" -> startN = intField(m, "n")!!
                    "route" -> {
                        val ints = decodeInts(stringField(m, "z")!!)
                        assertEquals(0, ints.size % 2)
                        var x = 0
                        var y = 0
                        for (j in ints.indices step 2) {
                            x += ints[j]; y += ints[j + 1]
                            routePoints.add(XY(x, y))
                        }
                    }
                    "roads" -> {
                        val ints = decodeInts(stringField(m, "z")!!)
                        var k = 0
                        while (k < ints.size) {
                            assertTrue(ints[k] in 0..3)
                            assertTrue(ints[k + 1] >= 2)
                            k += 2 + ints[k + 1] * 2
                        }
                        assertEquals(ints.size, k, "roads message $i has trailing data")
                    }
                }
            }
            assertEquals("start", kinds.first())
            val end = kinds.indexOf("end")
            assertEquals(end - 1, startN, "start.n counts turns + route messages")
            assertTrue(kinds.subList(1, end).all { it == "turns" || it == "route" })
            if (expectedRoute != null) assertEquals(expectedRoute, routePoints, "route must decode to exactly what was packed")
            assertTrue(routePoints.size <= packed.route.size)
        }
    }

    @Test
    fun livePacketsStayCompact() {
        val c = coord(120.0, 80.0)
        val pos = WatchPacker.positionMessage(
            Fix(c.lat, c.lon, 8.0, 90.0, 12.0, 1.7e9), 7, seq = 42, lockedHeading = 88, off = 1, anchor = XY(140, 60),
            turnName = "Một tên đường rất rất rất dài ở Việt Nam",
        )
        assertTrue(WatchPacker.utf8Size(pos) <= 135)
        assertTrue(JsonCheck.isValid(pos))
        val vp = WatchPacker.viewportMessage(features(), origin, c, 90.0, 12)!!
        assertTrue(WatchPacker.utf8Size(vp) <= WatchPacker.MAX_MESSAGE_BYTES)
        assertTrue(JsonCheck.isValid(vp))
        assertTrue(JsonCheck.isValid(WatchConfig().message("vi")))
    }

    @Test
    fun jsonEscapingMatchesFoundation() {
        assertEquals("\"a\\/b\\\\c\\\"d\\n\\u0001é\"", json("a/b\\c\"d\n\u0001é"))
        assertTrue(JsonCheck.isValid("[" + json("\u0000\u001f\u007f 😀") + "]"))
    }

    @Test
    fun swiftRounding() {
        assertEquals(listOf(3, -3, 2, -2, 0, 1), listOf(2.5, -2.5, 2.4999, -2.4999, 0.0, 0.5).map { it.roundInt() })
        assertEquals("21.024500", fixed(21.0245, 6))
        assertEquals("-0.00000", fixed(-0.000001, 5))
    }

    @Test
    fun platformDeclarationOnCfg() {
        val cfg = WatchConfig().message("vi")
        val out = WatchConfig.withPlatform(cfg)
        assertEquals(cfg.dropLast(1) + ",\"pf\":\"android\",\"pv\":2}", out)
        assertTrue(JsonCheck.isValid(out))
        assertTrue(out.toByteArray(Charsets.UTF_8).size <= 900)
        // The plain cfg stays exactly the iOS one (golden test); only withPlatform adds keys.
        assertTrue(!cfg.contains("\"pf\""))
        assertEquals(cfg.dropLast(1) + ",\"pf\":\"ios\",\"pv\":2}", WatchConfig.withPlatform(cfg, pf = "ios"))
        for (bad in listOf({ WatchConfig.withPlatform("{\"t\":\"pos\"}") },
                           { WatchConfig.withPlatform(cfg, pf = "an\"droid") },
                           { WatchConfig.withPlatform(out) })) {
            try { bad(); fail("expected IllegalArgumentException") } catch (_: IllegalArgumentException) {}
        }
    }
}

/** Strict RFC 8259 validator (no library on the JVM side of core). */
internal object JsonCheck {
    fun isValid(s: String): Boolean = try {
        val p = Parser(s)
        p.value()
        p.ws()
        p.i == s.length
    } catch (e: IllegalStateException) {
        false
    }

    private class Parser(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i] in " \t\n\r") i++ }
        fun fail(): Nothing = throw IllegalStateException("bad json at $i")
        fun value() {
            ws()
            if (i >= s.length) fail()
            when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true")
                'f' -> lit("false")
                'n' -> lit("null")
                else -> num()
            }
        }
        fun lit(w: String) { if (!s.startsWith(w, i)) fail(); i += w.length }
        fun obj() {
            i++; ws()
            if (i < s.length && s[i] == '}') { i++; return }
            while (true) {
                ws(); if (i >= s.length || s[i] != '"') fail(); str(); ws()
                if (i >= s.length || s[i] != ':') fail(); i++
                value(); ws()
                if (i >= s.length) fail()
                if (s[i] == ',') { i++; continue }
                if (s[i] == '}') { i++; return }
                fail()
            }
        }
        fun arr() {
            i++; ws()
            if (i < s.length && s[i] == ']') { i++; return }
            while (true) {
                value(); ws()
                if (i >= s.length) fail()
                if (s[i] == ',') { i++; continue }
                if (s[i] == ']') { i++; return }
                fail()
            }
        }
        fun str() {
            i++
            while (true) {
                if (i >= s.length) fail()
                val c = s[i++]
                when {
                    c == '"' -> return
                    c < ' ' -> fail()
                    c == '\\' -> {
                        if (i >= s.length) fail()
                        when (s[i++]) {
                            '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> {}
                            'u' -> { repeat(4) { if (i >= s.length || s[i++].lowercaseChar() !in "0123456789abcdef") fail() } }
                            else -> fail()
                        }
                    }
                }
            }
        }
        fun num() {
            val m = Regex("-?(0|[1-9]\\d*)(\\.\\d+)?([eE][+-]?\\d+)?").matchAt(s, i) ?: fail()
            i += m.value.length
        }
    }
}
