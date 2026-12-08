package com.nhavo.govia.core.watchproto

import com.nhavo.govia.core.model.LatLon
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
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

    private fun live() = WatchLive().also { it.start(route(), routeId = 7) }

    @Test fun onRouteSendsPosWithDistances() {
        val l = live()
        val out = l.onFix(fixAt(300.0, 2.0), nowMs = 10_000, canReroute = true)
        assertEquals(1, out.packets.size)
        val pos = out.packets.single()
        assertTrue(pos.startsWith("{\"t\":\"pos\",\"id\":7,\"seq\":1,"), pos)
        assertTrue(pos.contains("\"off\":0"), pos)
        assertTrue(pos.contains("\"s\":300"), pos)
        assertTrue(pos.contains("\"td\":700"), pos)
        assertFalse(out.rerouteNow)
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

    @Test fun leavingTheRouteGoesOffThenRequestsOneReroute() {
        val l = live()
        // 30 m off: first fix only counts, second fix switches to off=1 with an anchor.
        assertTrue(l.onFix(fixAt(200.0, 30.0), 10_000, true).packets.single().contains("\"off\":0"))
        val second = l.onFix(fixAt(210.0, 30.0), 11_000, true)
        assertTrue(second.packets.single().contains("\"off\":1"))
        assertTrue(second.packets.single().contains("\"an\":["))
        assertFalse(second.rerouteNow)
        assertNotNull(l.deviationOrigin)
        // 70 m off (> 55 m): reroute requested once.
        val far = l.onFix(fixAt(230.0, 70.0), 12_000, true)
        assertTrue(far.rerouteNow)
        assertEquals(2, l.offRouteState)
        assertFalse(l.onFix(fixAt(250.0, 80.0), 13_000, true).rerouteNow)
    }

    @Test fun offRouteLongerThanFourSecondsAlsoReroutesButNotWhileBusy() {
        val l = live()
        l.onFix(fixAt(200.0, 30.0), 10_000, true)
        l.onFix(fixAt(210.0, 30.0), 11_000, true)          // off since 11 s
        assertFalse(l.onFix(fixAt(220.0, 30.0), 14_000, false).rerouteNow)   // busy routing
        assertTrue(l.onFix(fixAt(230.0, 30.0), 15_500, true).rerouteNow)     // >= 4 s off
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

    @Test fun rejoinCaseShowsGreyThenEndsOnTheNewRoute() {
        val l = WatchLive()
        val grey = listOf(XY(100, 0), XY(200, 0))
        l.start(route(), 8, WatchPacker.RerouteCase.RejoinOldRoute(XY(100, 0), grey), nowMs = 1_000)
        assertEquals(1, l.offRouteState)
        val out = l.onFix(fixAt(300.0, 2.0, acc = 10.0), 2_000, true)
        assertTrue(out.packets.any { it.contains("\"g\":\"") }, out.packets.toString())   // grey overlay sent once
        assertEquals(1, l.offRouteState)
        l.onFix(fixAt(320.0, 2.0), 3_000, true)
        assertEquals(0, l.offRouteState)
    }

    @Test fun branchCaseEndsAfterAboutFourSeconds() {
        val l = live()
        l.onFix(fixAt(200.0, 30.0), 100, true)
        l.onFix(fixAt(210.0, 30.0), 1_200, true)           // deviation starts here
        l.start(route(), 9, WatchPacker.RerouteCase.BranchNewDirection(XY(210, 0)), nowMs = 1_000)
        l.onFix(fixAt(220.0, 30.0), 2_000, true)
        assertEquals(1, l.offRouteState)
        l.onFix(fixAt(230.0, 30.0), 5_000, true)    // 4 s since start, still < 120 m from the deviation
        assertEquals(0, l.offRouteState)
    }
}
