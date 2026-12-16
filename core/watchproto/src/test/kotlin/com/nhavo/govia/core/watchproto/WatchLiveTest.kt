package com.nhavo.govia.core.watchproto

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.MapFeatures
import com.nhavo.govia.core.model.RoadLine
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatchLiveTest {
    private val origin = LatLon(21.0245, 105.8412)

    private fun fixAt(x: Double, y: Double, acc: Double = 8.0, speedMps: Double = 8.0, course: Double = 90.0) = Fix(
        lat = origin.lat + y / 110_540.0,
        lon = origin.lon + x / (cos(Math.toRadians(origin.lat)) * 111_320.0),
        horizontalAccuracy = acc, course = course, speed = speedMps, timestamp = 1_000.0,
    )

    /** 1000 m east in three points, a turn at the end. */
    private fun route() = WatchRoute(
        origin = origin, totalMeters = 1000, durationSeconds = 120,
        route = listOf(XY(0, 0), XY(500, 0), XY(1000, 0)),
        turns = listOf(WatchRoute.Turn("arrive", 1000, "Hồ Gươm", 2)),
        roads = emptyList(),
    )

    private fun live() = WatchLive().also {
        it.routePrepared(emptyList(), route(), MapFeatures(), isReroute = false, nowMs = 0)
        it.start(route(), routeId = 7)
    }

    @Test fun onRouteSendsPosWithDistances() {
        val l = live()
        val out = l.onFix(fixAt(300.0, 2.0), nowMs = 10_000, canReroute = true)
        assertEquals(1, out.packets.size)
        val pos = out.packets.single()
        assertTrue(pos.startsWith("{\"t\":\"pos\",\"id\":7,\"seq\":1,"), pos)
        assertTrue(pos.contains("\"off\":0"), pos)
        assertTrue(pos.contains("\"s\":300"), pos)
        assertTrue(pos.contains("\"td\":700"), pos)
        assertFalse(out.reroute)
        assertTrue(pos.toByteArray().size <= 135, pos)
    }

    @Test fun packetsAreRateLimitedByAbility() {
        val l = live()
        assertEquals(1, l.onFix(fixAt(10.0, 0.0), 10_000, true).packets.size)
        assertEquals(0, l.onFix(fixAt(15.0, 0.0), 10_300, true).packets.size)   // < 0.58 s riding
        assertEquals(1, l.onFix(fixAt(20.0, 0.0), 10_600, true).packets.size)
        // Slow: 1.12 s
        val slow = live()
        assertEquals(1, slow.onFix(fixAt(10.0, 0.0, speedMps = 1.0), 20_000, true).packets.size)
        assertEquals(0, slow.onFix(fixAt(11.0, 0.0, speedMps = 1.0), 20_700, true).packets.size)
        assertEquals(1, slow.onFix(fixAt(12.0, 0.0, speedMps = 1.0), 21_200, true).packets.size)
        // force overrides
        assertEquals(1, slow.onFix(fixAt(12.0, 0.0, speedMps = 1.0), 21_250, true, force = true).packets.size)
    }

    @Test fun inaccurateFixesAreDropped() {
        val l = live()
        assertEquals(0, l.onFix(fixAt(10.0, 0.0, acc = 150.0), 10_000, true).packets.size)
        assertEquals(0, l.onFix(fixAt(10.0, 0.0, acc = -1.0), 10_000, true).packets.size)
    }

    @Test fun riderIndoorsNearTheStartIsNotOffRoute() {
        val l = live()
        // 40 m beside the start of the route (still inside a house), walking about: on the way to the route.
        for (i in 0 until 6) {
            val out = l.onFix(fixAt(5.0 + i, 40.0, speedMps = 2.0), 10_000L + i * 1_500, true)
            assertTrue(out.packets.single().contains("\"off\":0"), out.packets.single())
            assertFalse(out.reroute)
        }
        assertEquals(0, l.offRouteState)
        // On the route once: from then on leaving it counts again.
        l.onFix(fixAt(30.0, 2.0), 20_000, true)
        l.onFix(fixAt(60.0, 40.0), 21_500, true)
        assertTrue(l.onFix(fixAt(70.0, 40.0), 23_000, true).packets.single().contains("\"off\":1"))
    }

    @Test fun farFromTheStartIsStillOffRoute() {
        val l = live()
        val first = l.onFix(fixAt(5.0, 150.0), 10_000, true).reroute
        val second = l.onFix(fixAt(6.0, 150.0), 11_500, true).reroute
        assertTrue(first || second)
    }

    @Test fun leavingTheRouteGoesOffThenRequestsOneReroute() {
        val l = live()
        // 30 m off: first fix only counts, second fix switches to off=1 with an anchor.
        assertTrue(l.onFix(fixAt(200.0, 30.0), 10_000, true).packets.single().contains("\"off\":0"))
        val second = l.onFix(fixAt(210.0, 30.0), 11_000, true)
        assertTrue(second.packets.single().contains("\"off\":1"))
        assertTrue(second.packets.single().contains("\"an\":["))
        assertFalse(second.reroute)
        // 70 m off (> 55 m): reroute requested once.
        val far = l.onFix(fixAt(230.0, 70.0), 12_000, true)
        assertTrue(far.reroute)
        assertEquals(2, l.offRouteState)
        assertFalse(l.onFix(fixAt(250.0, 80.0), 13_000, true).reroute)
    }

    @Test fun offRouteLongerThanFourSecondsAlsoReroutesButNotWhileBusy() {
        val l = live()
        l.onFix(fixAt(200.0, 30.0), 10_000, true)
        l.onFix(fixAt(210.0, 30.0), 11_000, true)          // off since 11 s
        assertFalse(l.onFix(fixAt(220.0, 30.0), 14_000, false).reroute)   // busy routing
        assertTrue(l.onFix(fixAt(230.0, 30.0), 15_500, true).reroute)     // >= 4 s off
    }

    @Test fun cameBackOnRouteReturnsToNormalAfterTwoAlignedFixes() {
        val l = live()
        l.onFix(fixAt(200.0, 30.0), 10_000, true)
        l.onFix(fixAt(210.0, 30.0), 11_000, true)
        assertEquals(1, l.offRouteState)
        l.onFix(fixAt(250.0, 3.0), 12_000, true)
        assertEquals(1, l.offRouteState)
        l.onFix(fixAt(260.0, 3.0), 13_000, true)
        assertEquals(0, l.offRouteState)
    }

    // Case A / Case B after a reroute: WatchLiveGoldenTest (against the iOS code).

    @Test fun lookingAroundSendsRoadsThereAndHoldsTheRiderWindow() {
        fun at(x: Double, y: Double) = LatLon(origin.lat + y / 110_540.0, origin.lon + x / (cos(Math.toRadians(origin.lat)) * 111_320.0))
        // One road by the route, one 2 km north of it.
        val f = MapFeatures(roads = listOf(
            RoadLine(2, "Near", listOf(at(0.0, 20.0), at(900.0, 20.0))),
            RoadLine(2, "Far", listOf(at(-300.0, 2000.0), at(300.0, 2000.0))),
        ))
        val l = WatchLive()
        l.routePrepared(emptyList(), route(), f, isReroute = false, nowMs = 0)
        l.start(route(), routeId = 7)
        assertEquals(2, l.onFix(fixAt(100.0, 0.0), 10_000, true).packets.size)   // pos + vp
        val vp = l.look(0.0, 2000.0)!!
        assertTrue(vp.startsWith("{\"t\":\"vp\",\"id\":7,\"r\":"), vp)
        assertTrue(vp.toByteArray().size <= 900, vp)
        // While looking: no rider vp even after moving 200 m.
        assertEquals(1, l.onFix(fixAt(300.0, 0.0), 20_000, true).packets.size)
        // Following again: a fresh rider vp at the next fix.
        assertNull(l.look(null, null))
        assertEquals(2, l.onFix(fixAt(310.0, 0.0), 30_000, true).packets.size)
        assertNull(l.look(Double.NaN, 1.0))
    }
}
