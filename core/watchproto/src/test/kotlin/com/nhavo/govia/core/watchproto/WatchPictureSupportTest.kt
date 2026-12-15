package com.nhavo.govia.core.watchproto

import com.nhavo.govia.core.model.LatLon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WatchPictureSupportTest {
    private val geometry = WatchPicturePlan.Geometry.of(408, 480, 300.0)

    @Test fun placeFormat() {
        val s = WatchPictureSupport.place(408, 700, LatLon(16.5, 107.25), 89.6, geometry, 12.7, listOf(0, 1, 2, 3, 4, 5))
        assertTrue(s.startsWith("\"z\":2,\"c\":[16.500000,107.250000],\"h\":90,\"q\":625,\"w\":408,\"x\":700,\"s\":12,\"r\":[0,1,2,3,4,5]"), s)
        assertEquals(-1, s.indexOf("\"r\":[]"))
    }

    @Test fun metersRoundTrip() {
        val o = LatLon(16.5, 107.25)
        val p = WatchPictureSupport.meters(LatLon(16.501, 107.252), o)
        val c = WatchPictureSupport.coordinate(p, o)
        assertEquals(16.501, c.lat, 1e-9); assertEquals(107.252, c.lon, 1e-9)
    }

    @Test fun planForStraightRoute() {
        val route = WatchRoute(LatLon(16.5, 107.25), 1000, 100, (0..10).map { XY(0, it * 100) }, emptyList(), emptyList())
        val plan = assertNotNull(WatchPictureSupport.plan(route, geometry))
        val p = assertNotNull(plan.next(0.0, 10.0, 2.0))
        assertEquals(0.0, p.headingDeg, 0.5)
    }

    @Test fun screens() {
        assertEquals(466 to 466, WatchPictureSupport.screenSize(true))
        assertEquals(700.0, WatchPictureSupport.visibleHeightM(2))
    }
}
