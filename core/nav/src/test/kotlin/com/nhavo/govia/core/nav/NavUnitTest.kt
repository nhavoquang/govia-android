package com.nhavo.govia.core.nav

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.MapPlace
import com.nhavo.govia.core.model.MapSignal
import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.model.RouteTurn
import com.nhavo.govia.core.model.TravelMode
import com.nhavo.govia.core.routing.RoutingService
import com.nhavo.govia.core.watchproto.Fix
import com.nhavo.govia.core.watchproto.SpeedAt
import com.nhavo.govia.core.watchproto.WatchPacker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Parts with no pure-Swift twin to compare against (storage format, timers, HUD on a WatchRoute). */
class NavUnitTest {
    private fun resource(path: String) = javaClass.classLoader.getResource(path)!!.readText()
    private val route: RouteResult by lazy { RoutingService.parseAll(resource("osrm/hcm-benthanh-landmark81-alt.json"))[0] }

    @Test fun activeTripRoundTripAndExpiry() {
        val now = 1_765_000_000_000L
        val trip = ActiveTrip(LatLon(10.7725, 106.698), "Chợ \"Bến\" Thành", TravelMode.CAR, now)
        val back = assertNotNull(ActiveTrip.fromJson(trip.toJson(), now + 1000))
        assertEquals(trip.destination, back.destination)
        assertEquals(trip.name, back.name)
        assertEquals(TravelMode.CAR, back.mode)
        assertNull(ActiveTrip.fromJson(trip.toJson(), now + ActiveTrip.MAX_AGE_MS))
        assertNull(ActiveTrip.fromJson("{broken", now))
        assertNull(ActiveTrip.fromJson("""{"lat":"1","lon":2,"at":3}""", 3000))
        // Unknown mode and missing name read like iOS: motorbike, "".
        val old = assertNotNull(ActiveTrip.fromJson("""{"lat":1,"lon":2,"at":3,"mode":"bike"}""", 4000))
        assertEquals(TravelMode.MOTO, old.mode)
        assertEquals("", old.name)
    }

    @Test fun offRouteVoiceAtMostEvery15Seconds() {
        val v = VoicePrompts()
        assertEquals("Bạn đang đi lệch đường, đang tìm đường mới.", v.offRoute(0, true))
        assertNull(v.offRoute(15_000, true))
        assertEquals("Off route, recalculating.", v.offRoute(15_001, false))
        v.reset()
        assertNotNull(v.offRoute(15_002, true))
    }

    @Test fun simulatorDrivesTheRouteAndCanLeaveIt() {
        val sim = RouteSimulator()
        sim.configure(route)
        val start = assertNotNull(sim.current(0))
        assertEquals(route.coordinates[0].lat, start.lat, 1e-9)
        assertEquals(8.0, start.horizontalAccuracy)
        // 40 km/h for 10 ticks = 111 m.
        repeat(10) { sim.tick(it * 500L) }
        assertEquals(40 / 3.6 * 0.5 * 10, sim.simDist, 1e-9)
        val tracker = GuidanceTracker(route)
        val onRoute = assertNotNull(sim.current(5_000))
        assertTrue(tracker.update(LatLon(onRoute.lat, onRoute.lon)).none { it == GuidanceTracker.Event.OffRoute })
        // Off route: 55 m to the side for 5 s, then back.
        sim.triggerOffRoute(5_000)
        val off = assertNotNull(sim.current(5_000))
        val (d, _) = nearest(off)
        assertTrue(d in 45.0..65.0, "off-route distance $d")
        sim.tick(10_000)
        assertTrue(!sim.offRouteActive)
        // Jump lands 100 m before the next turn more than 110 m ahead.
        sim.jumpBeforeNextTurn(10_000)
        var acc = 0.0
        val next = route.turns.map { acc += it.distance; acc }.first { it > 111.0 + 110 }
        assertEquals(next - 100, sim.simDist, 1e-9)
        // Never runs past the end.
        repeat(10_000) { sim.tick(20_000L + it) }
        assertEquals(sim.totalDist, sim.simDist)
    }

    private fun nearest(f: Fix): Pair<Double, Double> = route.coordinates.zipWithNext()
        .map { (a, b) -> GuidanceTracker.project(LatLon(f.lat, f.lon), a, b) }.minBy { it.first }

    @Test fun hudOnTheWatchRoute() {
        val wr = assertNotNull(WatchPacker.build(route, com.nhavo.govia.core.model.MapFeatures()))
            .copy(speeds = listOf(SpeedAt(0, 50), SpeedAt(800, 60)))
        val hud = PhoneHud()
        val p = route.coordinates[30]
        val fix = Fix(p.lat, p.lon, 8.0, 45.0, 10.0, 0.0)
        val camAhead = MapSignal(MapSignal.Kind.SPEED_CAMERA, "", LatLon(p.lat + 0.001, p.lon + 0.001)) // ~150 m NE
        val lightBehind = MapSignal(MapSignal.Kind.TRAFFIC_LIGHT, "", LatLon(p.lat - 0.0005, p.lon - 0.0005))
        val school = MapPlace("s", "Trường Lê Quý Đôn", LatLon(p.lat + 0.0008, p.lon + 0.0008))
        hud.update(fix, route, wr, listOf(camAhead, lightBehind), listOf(school), vietnamese = true)
        assertEquals(36, hud.currentSpeedKmh)
        assertTrue(hud.remainingDistance > 0 && hud.remainingDistance < route.distance)
        assertEquals(route.duration * (hud.remainingDistance / maxOf(1.0, hud.remainingDistance + traveled(wr, p))), hud.remainingDuration, 1e-6)
        val active = assertNotNull(hud.activeTurn)
        assertTrue(active in route.turns)
        assertNotNull(hud.voiceTurnIndex(route))
        // The camera wins over the school (priority), the light behind is ignored (heading).
        assertEquals(UpcomingRoadAlert.Kind.SPEED_CAMERA, hud.upcomingAlert?.kind)
        assertEquals("Camera giao thông", hud.upcomingAlert?.title)
        // Without a watch route the HUD shows the whole route.
        val plain = PhoneHud()
        plain.update(fix, route, null, emptyList(), emptyList(), vietnamese = false)
        assertEquals(route.distance, plain.remainingDistance)
        assertEquals(route.turns[0], plain.activeTurn)
        assertEquals(0, plain.currentSpeedLimit)
    }

    private fun traveled(wr: com.nhavo.govia.core.watchproto.WatchRoute, p: LatLon): Double {
        val r = wr.route
        var total = 0.0
        for (i in 1 until r.size) total += kotlin.math.hypot((r[i].x - r[i - 1].x).toDouble(), (r[i].y - r[i - 1].y).toDouble())
        val snap = WatchPacker.snapPoint(WatchPacker.project(p, wr.origin), r)!!
        var cum = 0.0
        for (i in 1..snap.seg) cum += kotlin.math.hypot((r[i].x - r[i - 1].x).toDouble(), (r[i].y - r[i - 1].y).toDouble())
        return cum + kotlin.math.hypot(snap.x - r[snap.seg].x, snap.y - r[snap.seg].y)
    }

    @Test fun bearingAndAngleHelpers() {
        assertEquals(0.0, PhoneHud.bearingDeg(LatLon(10.0, 106.0), LatLon(10.1, 106.0)), 1e-9)
        assertEquals(90.0, PhoneHud.bearingDeg(LatLon(0.0, 106.0), LatLon(0.0, 106.1)), 1e-9)
        assertEquals(10.0, PhoneHud.angleDiffDeg(355.0, 5.0), 1e-9)
        assertEquals(180.0, PhoneHud.angleDiffDeg(0.0, 180.0), 1e-9)
    }

    @Test fun trackerArrivesOnceAndIgnoresBadFixes() {
        val t = GuidanceTracker(route)
        assertTrue(t.update(route.coordinates[5], accuracy = 51.0).isEmpty())
        val end = route.coordinates.last()
        // Walk to the end so progress can reach it (the search window looks 300 segments ahead).
        for (c in route.coordinates) t.update(c)
        assertEquals(0.0, t.remainingMeters, 30.0)
        assertTrue(t.update(end).isEmpty(), "arrived only once")
        assertEquals(RouteTurn::class, route.turns.last()::class)
    }
}
