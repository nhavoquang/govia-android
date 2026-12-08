package com.nhavo.govia.core.nav

import com.nhavo.govia.core.model.RouteTurn
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.nav.GuidanceTracker.Event
import com.nhavo.govia.core.model.LatLon
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GuidanceTest {
    private val origin = LatLon(21.0245, 105.8412)

    /** x, y in metres east/north of [origin]. */
    private fun coord(x: Double, y: Double) = LatLon(
        origin.lat + y / 111_320,
        origin.lon + x / (111_320 * cos(Math.toRadians(origin.lat))),
    )

    /** 1000 m east, turn left, 500 m north, arrive. Points every 10 m. */
    private fun route(): RouteResult {
        val pts = ArrayList<LatLon>()
        for (i in 0..100) pts.add(coord(i * 10.0, 0.0))
        for (i in 1..50) pts.add(coord(1000.0, i * 10.0))
        val turns = listOf(
            RouteTurn("left", 1000.0, "Trần Phú", coord(1000.0, 0.0)),
            RouteTurn("arrive", 500.0, "Hồ Gươm", coord(1000.0, 500.0)),
        )
        return RouteResult(pts, 1500.0, 300.0, turns)
    }

    private fun drive(t: GuidanceTracker, pts: List<LatLon>) = pts.flatMap { t.update(it, 8.0) }

    private fun steps(from: Double, to: Double, by: Double): List<Double> {
        val out = ArrayList<Double>()
        var v = from
        while (v <= to + 1e-9) { out.add(v); v += by }
        return out
    }

    @Test fun announcesTurnOnceAtEachDistanceThenArrives() {
        val t = GuidanceTracker(route())
        assertEquals(1000.0, t.turnAlong[0], 1.0)
        assertEquals(1500.0, t.totalMeters, 1.0)

        // Drive east in 5 m steps with 3 m sideways jitter.
        val east = steps(0.0, 1000.0, 5.0).map { coord(it, if (it % 20 < 10) 3.0 else -3.0) }
        val north = steps(5.0, 500.0, 5.0).map { coord(1000.0 + 2, it) }
        val events = drive(t, east + north)

        assertEquals(Event.Approaching(0, 300), events.first())
        assertEquals(1, events.count { it is Event.Approaching && it.turn == 0 })
        assertEquals(1, events.count { it == Event.TurnNow(0) })
        assertFalse(Event.OffRoute in events)
        assertEquals(Event.Arrived, events.last())
        assertTrue(events.any { it is Event.Approaching && it.turn == 1 })
        // Nothing more after arriving.
        assertEquals(emptyList(), t.update(coord(1000.0, 500.0)))
    }

    @Test fun offRouteNeedsSeveralFixesAndIsReportedOnce() {
        val t = GuidanceTracker(route())
        drive(t, listOf(coord(0.0, 0.0), coord(100.0, 0.0), coord(200.0, 0.0)))
        assertEquals(emptyList(), t.update(coord(250.0, 120.0)))   // one bad fix is ignored
        assertEquals(emptyList(), t.update(coord(260.0, 0.0)))
        val off = drive(t, (0 until 6).map { coord(300.0 + it * 10.0, 150.0) })
        assertEquals(listOf<Event>(Event.OffRoute), off)
    }

    @Test fun offRouteCanBeRearmedAfterAFailedReroute() {
        val t = GuidanceTracker(route())
        drive(t, listOf(coord(0.0, 0.0), coord(100.0, 0.0)))
        val far = (0 until 3).map { coord(300.0 + it * 10.0, 150.0) }
        assertEquals(listOf<Event>(Event.OffRoute), drive(t, far))
        assertEquals(emptyList(), drive(t, far))
        t.rearmOffRoute()
        assertEquals(listOf<Event>(Event.OffRoute), drive(t, far))
    }

    @Test fun inaccurateFixesAreIgnored() {
        val t = GuidanceTracker(route())
        assertEquals(emptyList(), t.update(coord(800.0, 0.0), 120.0))
        assertEquals(0.0, t.progress)
    }

    @Test fun notificationText() {
        val t = GuidanceTracker(route())
        val far = t.text(Event.Approaching(0, 300), "Hồ Gươm", true)
        assertEquals("Sau 300 m: rẽ trái", far.first)
        assertEquals("vào Trần Phú", far.second)
        assertEquals("Rẽ trái ngay", t.text(Event.TurnNow(0), "", true).first)
        assertEquals("Hồ Gươm", t.text(Event.Arrived, "Hồ Gươm", true).second)
        assertEquals("Hồ Gươm", t.text(Event.Approaching(1, 300), "Hồ Gươm", true).second)
        assertEquals("In 300 m: turn left", t.text(Event.Approaching(0, 300), "", false).first)
        assertEquals("Turn left now", t.text(Event.TurnNow(0), "", false).first)
        assertEquals("onto Trần Phú", t.text(Event.TurnNow(0), "", false).second)
    }

    @Test fun distanceAndDurationTexts() {
        assertEquals("250 m", GuidanceTracker.distanceText(247.0))
        assertEquals("1,2 km", GuidanceTracker.distanceText(1234.0))
        assertEquals("10 phút", GuidanceTracker.durationText(600.0, true))
        assertEquals("1 giờ 5 phút", GuidanceTracker.durationText(3900.0, true))
        assertEquals("1 h 5 min", GuidanceTracker.durationText(3900.0, false))
        assertEquals("1 phút", GuidanceTracker.durationText(5.0, true))
        assertEquals(300, GuidanceTracker.round10(297.0))
        assertEquals(10, GuidanceTracker.round10(2.0))
    }

    @Test fun voiceSpeaksFarThenNowThenArrivalOnce() {
        val v = VoicePlanner(true)
        val left = RouteTurn("left", 0.0, "Trần Phú", LatLon(0.0, 0.0))
        assertNull(v.update(0, left, 500.0))
        assertEquals("Còn 300 mét nữa, rẽ trái vào Trần Phú.", v.update(0, left, 298.0))
        assertNull(v.update(0, left, 250.0))                 // not repeated
        assertNull(v.update(0, left, 100.0))                 // dead zone 70..110 stays quiet
        assertEquals("Rẽ trái vào Trần Phú.", v.update(0, left, 60.0))
        assertNull(v.update(0, left, 30.0))
        val arrive = RouteTurn("arrive", 0.0, "Hồ Gươm", LatLon(0.0, 0.0))
        assertEquals("Bạn đã đến nơi.", v.update(1, arrive, 30.0))
        assertNull(v.update(1, arrive, 10.0))
        v.reset()
        assertEquals("Rẽ trái vào Trần Phú.", v.update(0, left, 60.0))
        // English phrasing
        val en = VoicePlanner(false)
        assertEquals("In 150 meters, turn left onto Trần Phú.", en.update(0, left, 130.0))
        assertEquals("Turn left now.", VoicePlanner(false).update(0, left.copy(street = ""), 50.0))
    }

    @Test fun voiceOffRouteIsRateLimited() {
        val v = VoicePlanner(true)
        assertEquals("Bạn đang đi lệch đường, đang tìm đường mới.", v.offRoute(1_000_000))
        assertNull(v.offRoute(1_010_000))
        assertEquals("Off route, recalculating.", VoicePlanner(false).offRoute(5))
        assertTrue(v.offRoute(1_016_000) != null)
    }

    @Test fun simulatorDrivesTheRouteAndTheTrackerFollowsIt() {
        val r = route()
        val sim = RouteSimulatorCore(r)
        sim.speedKmh = 40.0
        assertTrue(sim.isValid)
        assertEquals(1500.0, sim.totalDist, 2.0)
        val tracker = GuidanceTracker(r)
        val events = ArrayList<Event>()
        var now = 0L
        repeat(400) {   // 400 * 0.5 s * 11 m/s = plenty to finish
            val fix = sim.tick(0.5, now)!!
            events += tracker.update(LatLon(fix.lat, fix.lon), fix.accuracyM)
            now += 500
        }
        assertEquals(Event.Arrived, events.last())
        assertFalse(Event.OffRoute in events)
        assertEquals(sim.totalDist, sim.simDist, 0.001)
    }

    @Test fun simulatorOffRouteMovesSideways() {
        val sim = RouteSimulatorCore(route())
        val normal = sim.current()!!
        sim.triggerOffRoute(nowMs = 0, seconds = 5.0)
        val off = sim.current()!!
        val dy = (off.lat - normal.lat) * 111_320
        assertEquals(55.0, Math.abs(dy), 1.0)               // route starts heading east: shift is north/south
        assertEquals(90.0, normal.courseDeg, 1.0)
        sim.tick(0.5, nowMs = 5_000)                          // expiry
        assertFalse(sim.offRouteActive)
    }

    @Test fun simulatorJumpsBeforeNextTurn() {
        val sim = RouteSimulatorCore(route())
        sim.jumpBeforeNextTurn()
        assertEquals(900.0, sim.simDist, 0.01)
        sim.reset()
        assertEquals(0.0, sim.simDist)
    }
}
