package com.nhavo.govia.core.watchproto

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.MapFeatures
import com.nhavo.govia.core.model.MapPlace
import com.nhavo.govia.core.model.RoadLine
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.model.RouteTurn
import com.nhavo.govia.core.model.WaterArea
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.fail

/**
 * Byte-for-byte comparison with the iOS app. The golden file is the output of the unmodified
 * govia-ios `WatchPacker.swift` (and the `WatchSettings.message` getter) for the fixtures below;
 * see tools/ios-golden. This test mirrors tools/ios-golden/main.swift case by case.
 */
class WatchPackerGoldenTest {

    private val golden: Map<String, List<String>> by lazy {
        val text = assertNotNull(javaClass.getResource("/golden/ios-watchpacker-d02126e.txt")).readText(Charsets.UTF_8)
        val cases = LinkedHashMap<String, MutableList<String>>()
        var current: MutableList<String>? = null
        for (line in text.replace("\r\n", "\n").split("\n")) {
            if (line.startsWith("== ")) {
                current = ArrayList()
                cases[line.removePrefix("== ")] = current
            } else if (current != null && line.isNotEmpty()) {
                current.add(line)
            }
        }
        cases
    }

    private fun check(name: String, actual: List<String>) {
        val expected = golden[name] ?: fail("golden case '$name' missing")
        for (i in 0 until maxOf(expected.size, actual.size)) {
            val e = expected.getOrNull(i)
            val a = actual.getOrNull(i)
            if (e != a) fail("case '$name' line $i differs\n  iOS:    $e\n  Kotlin: $a")
        }
    }

    // ---- Fixtures (same as tools/ios-golden/main.swift and GoViaTests/WatchProtocolTests.swift) ----

    private val origin = LatLon(21.0245, 105.8412)

    private fun coord(x: Double, y: Double) = LatLon(
        origin.lat + y / 110_540,
        origin.lon + x / (cos(origin.lat * Math.PI / 180) * 111_320),
    )

    private fun fixtureRoute(): RouteResult {
        val pts = (0 until 400).map { i ->
            val x = i.toDouble() * 23.0
            val y = (if (i % 2 == 0) 0.0 else 35.0) + (i / 50).toDouble() * 120
            coord(x, y)
        }
        val turns = ArrayList<RouteTurn>()
        for (k in 40 until 400 step 40) {
            turns.add(RouteTurn(if (k % 80 == 0) "left" else "right", 900.0, "Phố \"Hàng\" Trống \\ $k", pts[k]))
        }
        turns.add(RouteTurn("arrive", 120.0, "Hồ Hoàn Kiếm", pts.last()))
        return RouteResult(pts, 9_800.0, 1_500.0, turns)
    }

    private fun routePoint(i: Int): LatLon {
        val zig = if (i % 2 == 0) 0.0 else 35.0
        val step = (i / 50).toDouble() * 120
        return coord(i.toDouble() * 23, zig + step)
    }

    private fun fixtureFeatures(): MapFeatures {
        val roads = ArrayList<RoadLine>()
        for (i in 0 until 60) {
            val y = (i % 10).toDouble() * 40 - 100
            val name = if (i % 3 == 0) "Đường Trần Hưng Đạo $i" else if (i % 3 == 1) "Kiệt 152 Lý Tự Trọng" else null
            roads.add(RoadLine(i % 4, name, (0 until 25).map { coord(i.toDouble() * 150 + it.toDouble() * 30, y + (it % 3).toDouble() * 8) }))
        }
        roads.add(RoadLine(3, null, (0 until 88).map { routePoint(it) }, maxspeed = 50))
        roads.add(RoadLine(3, null, (87 until 150).map { routePoint(it) }, maxspeed = 60))
        val green = listOf(WaterArea((0 until 40).map { k ->
            val a = k.toDouble() / 40 * 2 * Math.PI
            coord(600 + 120 * cos(a), -200 + 80 * sin(a))
        }))
        val places = ArrayList<MapPlace>()
        for (k in 0 until 30) {
            places.add(MapPlace(if (k % 2 == 0) "a" else "h", "Phường \"Hàng\" Bạc $k", coord(k.toDouble() * 300, 150.0)))
        }
        places.add(MapPlace("a", "Quá xa", coord(0.0, 5000.0)))
        val water = listOf(WaterArea((0 until 200).map { k ->
            val a = k.toDouble() / 200 * 2 * Math.PI
            coord(2000 + 300 * cos(a), 300 + 180 * sin(a))
        }))
        return MapFeatures(roads = roads, water = water, green = green, places = places)
    }

    private fun packed(): WatchRoute =
        assertNotNull(WatchPacker.build(fixtureRoute(), fixtureFeatures())).copy(
            destinationName = "Hồ \"Gươm\" – Hoàn Kiếm, Hà Nội, Việt Nam rất dài rất dài",
            mode = "moto",
        )

    // ---- Cases ----

    @Test
    fun encodeInt() {
        check("encodeInt", listOf(0, 1, -1, 15, -16, 16, 1000, -43, 31, 32, -32, 1023, 1024, -1025, 123456789, -987654321)
            .map { WatchPacker.encodeInt(it) })
        check("encodeRoute.spec", WatchPacker.encodeRoute(listOf(XY(-2, 0), XY(-3, -43), XY(-72, -40))))
    }

    @Test
    fun fullMessages() {
        val p = packed()
        check("messages.full", WatchPacker.messages(p, 7))
        val car = p.copy(mode = "car", wristOffsetDeg = -35, destinationName = "A/B \\ C\tD\u0001")
        check("messages.car", WatchPacker.messages(car, 8))
        val bare = assertNotNull(WatchPacker.build(fixtureRoute(), MapFeatures()))
        check("messages.bare", WatchPacker.messages(bare, 1))
    }

    @Test
    fun slimMessages() {
        val p = packed()
        for (rd in 0..2) check("slim.rd$rd", WatchPacker.slimMessages(p, 11, rd))
        val longPts = (0 until 1200).map { coord(it.toDouble() * 20, ((it % 3) * 18).toDouble()) }
        val longRoute = RouteResult(
            longPts, 25_000.0, 2_400.0,
            listOf(RouteTurn("right", 9_000.0, "Giữa", longPts[450]), RouteTurn("arrive", 16_000.0, "Đích", longPts.last())),
        )
        val builtLong = assertNotNull(WatchPacker.build(longRoute, fixtureFeatures()))
        check("slim.long", WatchPacker.slimMessages(builtLong, 15))
    }

    @Test
    fun positionMessages() {
        val ts = 1_765_000_000.0
        fun loc(x: Double, y: Double, acc: Double, course: Double, speed: Double): Fix {
            val c = coord(x, y)
            return Fix(c.lat, c.lon, acc, course, speed, ts)
        }
        check("pos", listOf(
            WatchPacker.positionMessage(loc(120.0, 80.0, 8.0, 90.0, 9.5), 12),
            WatchPacker.positionMessage(loc(120.0, 80.0, 8.0, 90.0, 12.0), 7, seq = 42, lockedHeading = 88, off = 1, anchor = XY(140, 60)),
            WatchPacker.positionMessage(loc(120.0, 80.0, 8.0, 270.0, 0.8), 7, seq = 43, lockedHeading = 182, off = 0, anchor = null),
            WatchPacker.positionMessage(loc(-50.0, 300.0, 25.0, -1.0, -1.0), 3, seq = 1),
            WatchPacker.positionMessage(
                loc(500.0, 900.0, 5.0, 359.6, 15.0), 9, seq = 77, tsMs = 1_765_000_000_123L, sl = 50, nsl = 60, mode = 1,
                traveledM = 1234, turnDistM = 56, turnName = "Phố Trần Xuân Soạn kéo dài thêm nữa",
                ext1 = "Đèn đỏ phía trước rất gần", ext1Color = 2, ext2 = "Camera", ext2Color = 5,
            ),
            WatchPacker.positionMessage(loc(10.0, 10.0, 3.0, 45.0, 20.0), 9, seq = 78, off = 2, traveledM = 10, turnDistM = -5, turnName = "Ngắn"),
        ))
    }

    @Test
    fun viewportMessages() {
        val feats = fixtureFeatures()
        val center = coord(120.0, 80.0)
        check("vp", listOf(
            WatchPacker.viewportMessage(feats, origin, center, 90.0, 12) ?: "nil",
            WatchPacker.viewportMessage(feats, origin, center, null, 12, roadDetail = 0) ?: "nil",
            WatchPacker.viewportMessage(
                feats, origin, coord(2000.0, 200.0), 180.0, 12, greyZ = "0011", nextTurnStreet = "Trần Hưng Đạo",
                roadDetail = 2, showBlocks = true, showAlerts = true,
            ) ?: "nil",
            WatchPacker.viewportMessage(feats, origin, center, 10.0, 12, includeLabels = false) ?: "nil",
            WatchPacker.viewportMessage(MapFeatures(), origin, center, 10.0, 12, includeLabels = false) ?: "nil",
            WatchPacker.greyOverlayMessage(WatchPacker.encodeDeltaPath(listOf(XY(0, 0), XY(10, -5), XY(40, 20))), 12),
        ))
    }

    @Test
    fun rerouteClassification() {
        val oldCoords = (0..20).map { coord(it.toDouble() * 40, 0.0) }
        val newA = listOf(coord(120.0, 60.0), coord(220.0, 45.0), coord(320.0, 0.0), coord(440.0, 0.0), coord(600.0, 0.0))
        val newB = (0..10).map { coord(120.0, 60 + it.toDouble() * 50) }
        fun describe(c: WatchPacker.RerouteCase) = when (c) {
            is WatchPacker.RerouteCase.RejoinOldRoute ->
                "A ${c.anchor.x},${c.anchor.y} " + c.grey.joinToString(" ") { "${it.x}:${it.y}" }
            is WatchPacker.RerouteCase.BranchNewDirection -> "B ${c.anchor.x},${c.anchor.y}"
        }
        check("reroute", listOf(
            describe(WatchPacker.classifyReroute(oldCoords, newA, newA[0], coord(120.0, 60.0))),
            describe(WatchPacker.classifyReroute(oldCoords, newB, newB[0], coord(120.0, 60.0))),
        ))
    }

    @Test
    fun streetLabels() {
        val names = listOf("Đường Trần Hưng Đạo", "phố huế", "Quốc lộ 1A đoạn qua thành phố Đà Nẵng dài", "Hẻm 51", "Kim Mã")
        check("labels", names.flatMap { listOf(WatchPacker.vietnameseStreetLabel(it), WatchPacker.asciiStreetLabel(it)) } + listOf(
            WatchPacker.trimWholeWords("  Nguyễn Văn Linh nối dài  ", 12),
            WatchPacker.trimWholeWords("Supercalifragilistic", 8),
        ))
    }

    @Test
    fun speedLimitHelpers() {
        val spd = listOf(SpeedAt(0, 50), SpeedAt(820, 60), SpeedAt(2400, 0))
        val lines = listOf(0.0, 700.0, 820.0, 2300.0, 5000.0).map { t ->
            val r = WatchPacker.speedLimitInfo(t, spd)
            "${r.sl} ${r.nsl} ${if (r.distToChange == Double.MAX_VALUE) "inf" else r.distToChange.toInt().toString()}"
        }
        val single = WatchPacker.speedLimitInfo(10.0, listOf(SpeedAt(30, 40)))
        check("speedInfo", lines + "${single.sl} ${single.nsl} ${single.distToChange.toInt()}")

        val p = packed()
        fun fmt(s: List<SpeedAt>) = s.joinToString(" ") { "${it.meters}:${it.kmh}" }
        check("inferredSpeeds", listOf(
            fmt(WatchPacker.inferredSpeedLimits(p.route, fixtureFeatures().roads, origin)),
            fmt(WatchPacker.inferredSpeedLimits(listOf(XY(0, 0), XY(5000, 5000)), emptyList(), origin)),
        ))
    }

    @Test
    fun builtStructure() {
        val p = packed()
        check("build", listOf(
            "route ${p.route.size} turns ${p.turns.joinToString(",") { it.at.toString() }}",
            "roads ${p.roads.size} pts ${p.roads.sumOf { it.points.size }} names ${p.names.size} water ${p.water.size} " +
                "green ${p.green.size} places ${p.places.size} speeds ${p.speeds.size}",
            "json " + json("Phố \"Huế\" / \\ \n\t\b\u000C\r\u001Fé😀"),
        ))
    }

    @Test
    fun watchSettings() {
        val round = WatchConfig(
            faceShape = WatchConfig.FaceShape.ROUND, roadDetail = WatchConfig.RoadDetail.FULL, showBlocks = true,
            showZoomCtrl = true, showClock = true, clockRound = Frac(0.6666, 0.12345), hudSlRound = Frac(-0.2, 1.4),
            zoom = 2, theme = "light", wristOffsetDeg = -45, mapMode = 1, gameMode25D = true,
            autoStart = false, vibrate = false, keepScreenOn = false,
        )
        val medium = WatchConfig(roadDetail = WatchConfig.RoadDetail.MEDIUM, showBlocks = true, showAlerts = true)
        check("cfg", listOf(WatchConfig().message("vi"), round.message("en"), medium.message("en")))
    }
}
