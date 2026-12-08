package com.nhavo.govia.core.search

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedLinkTest {
    private val long = "https://www.google.com/maps/place/H%E1%BB%93+Ho%C3%A0n+Ki%E1%BA%BFm/@21.0285,105.8542,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x1!8m2!3d21.0287!4d105.8522"

    @Test fun parsesPinViewportAndName() {
        val p = SharedLink.parse(long)
        assertEquals(GeoPoint(21.0287, 105.8522), p.place)
        assertEquals(GeoPoint(21.0285, 105.8542), p.viewport)
        assertEquals("Hồ Hoàn Kiếm", p.name)
    }

    @Test fun parsesQueryParams() {
        assertEquals(GeoPoint(21.0287, 105.8522), SharedLink.parse("https://maps.google.com/?q=21.0287,105.8522").place)
        assertEquals("quán cà phê", SharedLink.parse("https://www.google.com/maps?q=qu%C3%A1n+c%C3%A0+ph%C3%AA").query)
        assertEquals("Highlands", SharedLink.parse("https://maps.apple.com/?ll=21.0,105.8&name=Highlands").name)
    }

    @Test fun coordinatePairs() {
        assertEquals(GeoPoint(21.0287, 105.8522), SharedLink.coordinatePair(" 21.0287, 105.8522 "))
        assertNull(SharedLink.coordinatePair("0.0,0.0"))
        assertNull(SharedLink.coordinatePair("95.0,10.0"))
        assertNull(SharedLink.coordinatePair("hello"))
    }

    @Test fun looksShared() {
        assertTrue(SharedLink.looksShared("Quán\nhttps://maps.app.goo.gl/AbCd"))
        assertTrue(SharedLink.looksShared("21.0287, 105.8522"))
        assertFalse(SharedLink.looksShared("hồ gươm"))
        assertEquals("https://maps.app.goo.gl/AbCd", SharedLink.firstUrl("Xem (https://maps.app.goo.gl/AbCd)."))
    }

    @Test fun queriesShortFirst() {
        val q = SharedLink.queries("", listOf("Highlands Coffee, 62-63 Trần Văn Trứ, Hải Châu, Đà Nẵng 550000, Việt Nam"), null)
        assertEquals("Highlands Coffee", q[0])
        assertEquals("Highlands Coffee, Đà Nẵng", q[1])
        assertTrue("Trần Văn Trứ, Đà Nẵng" in q)
        assertTrue(q.none { it.contains("550000") || it.lowercase().contains("việt nam") })
    }

    @Test fun resolvesShortLinkViaRedirect() = runTest {
        val http = FakeHttp(mapOf("https://maps.app.goo.gl/AbCd" to HttpResponse(302, long, "")))
        val r = SharedLink.resolve("Hồ Hoàn Kiếm\nHàng Trống, Hà Nội\nhttps://maps.app.goo.gl/AbCd", http)
        assertEquals(SharedLink.Result.Place("Hồ Hoàn Kiếm", GeoPoint(21.0287, 105.8522)), r)
        assertEquals(1, http.requested.size)   // stopped as soon as coordinates were found
    }

    @Test fun resolvesPlainCoordinates() = runTest {
        val r = SharedLink.resolve("21.0287, 105.8522", FakeHttp(emptyMap()), "Shared place")
        assertEquals(SharedLink.Result.Place("Shared place", GeoPoint(21.0287, 105.8522)), r)
    }

    @Test fun fallsBackToSearchWithoutCoordinates() = runTest {
        val http = FakeHttp(mapOf("https://maps.app.goo.gl/x" to HttpResponse(200, null, "<html>nothing</html>")))
        val r = SharedLink.resolve("Quán Ngon, 5 Lê Lợi, Huế\nhttps://maps.app.goo.gl/x", http)
        val s = r as SharedLink.Result.Search
        assertEquals("Quán Ngon", s.queries.first())
    }

    @Test fun readsCoordinatesFromPageBody() = runTest {
        val page = """<meta property="og:image" content="https://maps.google.com/staticmap?center=21.0287%2C105.8522&zoom=15"><meta content="Cà phê A · Google Maps" itemprop="name">"""
        val http = FakeHttp(mapOf("https://goo.gl/maps/q" to HttpResponse(200, null, page)))
        val r = SharedLink.resolve("https://goo.gl/maps/q", http)
        assertNotNull(r)
        assertEquals(SharedLink.Result.Place("Cà phê A", GeoPoint(21.0287, 105.8522)), r)
    }

    @Test fun textOnlyIsSearch() = runTest {
        val r = SharedLink.resolve("Hồ Gươm\nHà Nội", FakeHttp(emptyMap()))
        assertTrue(r is SharedLink.Result.Search)
        assertNull(SharedLink.resolve("   ", FakeHttp(emptyMap())))
    }
}
