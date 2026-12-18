package com.nhavo.govia.core.routing

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.TravelMode
import com.nhavo.govia.core.search.HttpFetcher
import com.nhavo.govia.core.search.HttpResponse
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Network flow of [RoutingService] (heading fallback, errors), with canned answers. */
class RoutingServiceTest {
    private class FakeHttp(val answer: (String) -> HttpResponse) : HttpFetcher {
        val requested = mutableListOf<String>()
        val timeouts = mutableListOf<Int>()
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxBytes: Int): HttpResponse {
            requested += url
            timeouts += timeoutMs
            return answer(url)
        }
    }

    private fun resource(path: String) = javaClass.classLoader.getResource(path)!!.readText()
    private val ok by lazy { resource("osrm/hcm-danchu-roundabout.json") }
    private val noSegment = """{"code":"NoSegment","message":"Could not find a matching segment for coordinate 0"}"""
    private val from = LatLon(10.78, 106.679)
    private val to = LatLon(10.776, 106.685)

    @Test fun headingIsTriedFirstThenDropped() = runTest {
        val http = FakeHttp { url -> HttpResponse(if ("bearings" in url) 400 else 200, null, if ("bearings" in url) noSegment else ok) }
        val r = RoutingService(http).route(from, to, TravelMode.MOTO, heading = 90.0)
        assertEquals(2, http.requested.size)
        assertTrue("bearings=90,60;&radiuses=40;unlimited" in http.requested[0])
        assertTrue("bearings" !in http.requested[1])
        assertTrue(r.turns.isNotEmpty())
        assertEquals(listOf(20_000, 20_000), http.timeouts)
    }

    @Test fun headingThatFitsIsKept() = runTest {
        val http = FakeHttp { HttpResponse(200, null, ok) }
        RoutingService(http).route(from, to, TravelMode.CAR, heading = 10.0)
        assertEquals(1, http.requested.size)
    }

    @Test fun networkErrorIsNotRetriedWithoutHeading() = runTest {
        val http = FakeHttp { throw IOException("offline") }
        assertFailsWith<IOException> { RoutingService(http).route(from, to, TravelMode.MOTO, heading = 90.0) }
        assertEquals(1, http.requested.size)
    }

    @Test fun serverErrorWithoutHeadingIsReported() = runTest {
        val http = FakeHttp { HttpResponse(400, null, noSegment) }
        val e = assertFailsWith<RoutingException.Server> { RoutingService(http).route(from, to, TravelMode.MOTO) }
        assertEquals("Could not find a matching segment for coordinate 0", e.detail)
    }

    @Test fun alternativesAreCalibratedAndFiltered() = runTest {
        val body = resource("osrm/hcm-benthanh-landmark81-alt.json")
        val http = FakeHttp { HttpResponse(200, null, body) }
        val routes = RoutingService(http).routes(from, to, TravelMode.MOTO)
        assertTrue(http.requested.single().endsWith("&alternatives=3"))
        val raw = RoutingService.parseAll(body)
        assertEquals(raw.size, routes.size)
        assertEquals(RoutingService.calibrateVietnamDuration(raw[0], TravelMode.MOTO).duration, routes[0].duration)
        assertTrue(routes[0].duration > raw[0].duration)
    }

    @Test fun viaRouteKeepsOneLegLengthAndNoViaArrive() = runTest {
        val body = resource("osrm/hanoi-via2.json")
        val http = FakeHttp { HttpResponse(200, null, body) }
        val r = RoutingService(http).route(from, to, listOf(LatLon(21.025, 105.84) to 270.0, LatLon(21.022, 105.82) to 265.0), TravelMode.CAR)
        assertTrue("continue_straight=true&bearings=;270,45;265,45;&radiuses=unlimited;30;30;unlimited" in http.requested.single())
        assertEquals(1, r.turns.count { it.direction == "arrive" })
        assertEquals("arrive", r.turns.last().direction)
        // The turn distances add up to the route length (OSRM rounds each step to 0.1 m).
        assertEquals(r.distance, r.turns.sumOf { it.distance }, 1.0)
    }

    @Test fun roundaboutUsesGeometryOverExitCount() {
        // Straight-through roundabout where a right slip-road leaves exit=1 as the straight exit (e.g. QL.1 x QL.9).
        val osrmStraightExit1 = """
            {"code":"Ok","routes":[{"distance":240,"duration":20,"geometry":{"coordinates":[
                [107.0900,16.8100],[107.0900,16.8104],[107.0900,16.8107],
                [107.09015,16.81085],[107.0900,16.8110],
                [107.0900,16.8114],[107.0900,16.8119]
            ]},"legs":[{"steps":[
                {"distance":80,"name":"QL.1","maneuver":{"type":"depart","location":[107.0900,16.8100]}},
                {"distance":35,"name":"QL.1","maneuver":{"type":"roundabout","modifier":"right","exit":1,"location":[107.0900,16.8107]}},
                {"distance":125,"name":"QL.1","maneuver":{"type":"exit roundabout","modifier":"right","location":[107.0900,16.8110]}},
                {"distance":0,"name":"QL.1","maneuver":{"type":"arrive","location":[107.0900,16.8119]}}
            ]}]}]}
        """.trimIndent()
        val straightRoute = RoutingService.parseAll(osrmStraightExit1).single()
        assertEquals("rb2", straightRoute.turns.first().direction)

        // Left-turn roundabout where exit=1 still turns 90 deg left.
        val osrmLeftExit1 = """
            {"code":"Ok","routes":[{"distance":240,"duration":20,"geometry":{"coordinates":[
                [107.0900,16.8100],[107.0900,16.8104],[107.0900,16.8107],
                [107.09015,16.81085],[107.08985,16.81095],
                [107.0894,16.81095],[107.0889,16.81095]
            ]},"legs":[{"steps":[
                {"distance":80,"name":"QL.1","maneuver":{"type":"depart","location":[107.0900,16.8100]}},
                {"distance":45,"name":"QL.9","maneuver":{"type":"roundabout","modifier":"left","exit":1,"location":[107.0900,16.8107]}},
                {"distance":115,"name":"QL.9","maneuver":{"type":"exit roundabout","modifier":"right","location":[107.08985,16.81095]}},
                {"distance":0,"name":"QL.9","maneuver":{"type":"arrive","location":[107.0889,16.81095]}}
            ]}]}]}
        """.trimIndent()
        val leftRoute = RoutingService.parseAll(osrmLeftExit1).single()
        assertEquals("rb3", leftRoute.turns.first().direction)
    }
}
