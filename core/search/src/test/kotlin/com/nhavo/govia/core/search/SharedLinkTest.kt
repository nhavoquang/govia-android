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

    @Test fun plusCodes() {
        // Open Location Code reference values.
        val zurich = PlusCode.decode("8FVC9G8F+6W")!!
        assertEquals(47.3655625, zurich.lat, 1e-6)
        assertEquals(8.5248125, zurich.lon, 1e-6)
        assertEquals(47.3655625, PlusCode.recover("9G8F+6W", GeoPoint(47.4, 8.6))!!.lat, 1e-6)
        // Google Maps "W3FH+5R Gio Linh, Quang Tri" = Bách hoá Xanh Gio Linh (16.9229933, 107.0795127).
        val found = PlusCode.find("W3FH+5R Gio Linh, Quang Tri")!!
        assertEquals("W3FH+5R", found.code)
        assertEquals("Gio Linh, Quang Tri", found.locality)
        val p = PlusCode.recover(found.code, GeoPoint(16.85, 107.0))!!
        assertEquals(16.92299, p.lat, 0.0002)
        assertEquals(107.07951, p.lon, 0.0002)
        assertEquals(16.92299, PlusCode.decode("7P89W3FH+5R")!!.lat, 0.0002)
        assertNull(PlusCode.find("Hồ Hoàn Kiếm"))
        assertNull(PlusCode.find("22+33"))
        assertTrue(SharedLink.looksShared("w3fh+5r Gio Linh"))
    }

    @Test fun shortPlusCodeInSearchBox() = runTest {
        val r = SharedLink.resolve("W3FH+5R Gio Linh, Quang Tri", FakeHttp(emptyMap()))
        assertEquals(SharedLink.Result.ShortPlusCode("W3FH+5R", "Gio Linh, Quang Tri", "W3FH+5R Gio Linh, Quang Tri"), r)
        assertEquals(GeoPoint(16.9229933, 107.0795127), SharedLink.coordinatePair("16.9229933 107.0795127"))
    }

    /** 2026-12 Google: the short link goes to "?q=name&ftid=..." whose zoom-13 image is an IP guess. */
    @Test fun readsPlaceDataBehindSearchPage() = runTest {
        val q = "https://maps.google.com/?q=B%C3%A1ch+ho%C3%A1+Xanh+Gio+Linh,+43+Hai+Th%C3%A1ng+T%C6%B0&ftid=0x3140e90003e0ed37:0x90abd692a49cd728"
        val page = """<html><head><link href="/maps/preview/place?authuser=0&amp;hl=vi&amp;pb=!1m14!1s0x3140e9" as="fetch">""" +
            """<meta content="https://maps.google.com/maps/api/staticmap?center=16.9021493%2C107.0657665&amp;zoom=13&amp;size=900x900" property="og:image">"""
        val answer = """)]}'
[null,[],null,null,[[3817.0,107.0795127,16.9229933]],["Bách hoá Xanh Gio Linh",[null,null,16.9229933,107.0795127],"7P89W3FH+5R"]]"""
        val http = FakeHttp(mapOf(
            "https://maps.app.goo.gl/g" to HttpResponse(302, q, ""),
            q to HttpResponse(200, null, page),
            "https://maps.google.com/maps/preview/place?authuser=0&hl=vi&pb=!1m14!1s0x3140e9" to HttpResponse(200, null, answer),
        ))
        val r = SharedLink.resolve("Bách hoá Xanh Gio Linh\nhttps://maps.app.goo.gl/g", http)
        assertEquals(SharedLink.Result.Place("Bách hoá Xanh Gio Linh", GeoPoint(16.9229933, 107.0795127)), r)
        assertNull(SharedLink.parseBody(page).place)
    }

    /** Android share link: /maps/place/NAME/data=...!1s<ftid> and pages without the place-data link: ask by the place id. */
    @Test fun asksByPlaceIdWhenPagesLackIt() = runTest {
        val place = "https://www.google.com/maps/place/B%C3%A1ch+ho%C3%A1+Xanh/data=!4m2!3m1!1s0x3140e90003e0ed37:0x90abd692a49cd728!18m1!1e1?entry=gps"
        val byId = "https://www.google.com/maps?ftid=0x3140e90003e0ed37:0x90abd692a49cd728&hl=vi"
        val http = FakeHttp(mapOf(
            "https://maps.app.goo.gl/5o5r" to HttpResponse(302, place, ""),
            place to HttpResponse(200, null, "<html>phone page</html>"),
            byId to HttpResponse(200, null, """<link href="/maps/preview/place?pb=!1s0x3140" as="fetch">"""),
            "https://www.google.com/maps/preview/place?pb=!1s0x3140" to HttpResponse(200, null, "[null,null,16.9229933,107.0795127]"),
        ))
        val r = SharedLink.resolve("https://maps.app.goo.gl/5o5r", http)
        assertEquals(SharedLink.Result.Place("Bách hoá Xanh", GeoPoint(16.9229933, 107.0795127)), r)
        assertTrue(SharedLink.lastTrace.last() == "place found")
    }
}
