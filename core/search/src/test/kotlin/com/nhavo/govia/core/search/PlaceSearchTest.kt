package com.nhavo.govia.core.search

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaceSearchTest {
    private val photonBody = """{"features":[
        {"geometry":{"coordinates":[105.8522,21.0287]},"properties":{"name":"Hồ Hoàn Kiếm","district":"Hoàn Kiếm","city":"Hà Nội","country":"Việt Nam"}},
        {"geometry":{"coordinates":[105.85,21.02]},"properties":{"street":"Hàng Bạc","housenumber":"12","city":"Hà Nội"}},
        {"geometry":{"coordinates":[105.8]},"properties":{"name":"Bad"}}
    ]}"""

    @Test fun parsesPhoton() {
        val r = PlaceSearch(FakeHttp(emptyMap())).parsePhoton(photonBody)
        assertEquals(2, r.size)
        assertEquals("Hồ Hoàn Kiếm", r[0].name)
        assertEquals("Hoàn Kiếm, Hà Nội, Việt Nam", r[0].detail)
        assertEquals(21.0287, r[0].lat)   // GeoJSON order is [lon, lat]
        assertEquals(105.8522, r[0].lon)
        assertEquals("12 Hàng Bạc", r[1].name)  // no name: street line
        assertEquals("Hà Nội", r[1].detail)
    }

    @Test fun parsesNominatim() {
        val body = """[{"lat":"21.0287","lon":"105.8522","name":"","display_name":"Hồ Hoàn Kiếm, Hoàn Kiếm, Hà Nội, Việt Nam"},
            {"lat":"x","lon":"1","display_name":"bad"}]"""
        val r = PlaceSearch(FakeHttp(emptyMap())).parseNominatim(body)
        assertEquals(1, r.size)
        assertEquals("Hồ Hoàn Kiếm", r[0].name)
        assertEquals("Hoàn Kiếm, Hà Nội, Việt Nam", r[0].detail)
    }

    @Test fun searchBuildsPhotonUrl() = runTest {
        val http = FakeHttp(mapOf("https://photon.komoot.io/api/?q=h%E1%BB%93+g%C6%B0%C6%A1m&limit=8&lat=21.02850&lon=105.85420" to HttpResponse(200, null, photonBody)))
        val r = PlaceSearch(http).search("hồ gươm", GeoPoint(21.0285, 105.8542))
        assertEquals(2, r.size)
        assertEquals(1, http.requested.size)
    }

    @Test fun cascadeFallsBackAndFiltersFar() = runTest {
        val far = """{"features":[{"geometry":{"coordinates":[108.2,16.05]},"properties":{"name":"Đà Nẵng cafe"}}]}"""
        val nom = """[{"lat":"21.03","lon":"105.85","display_name":"Quán A, Hà Nội"}]"""
        val http = FakeHttp(mapOf(
            "https://photon.komoot.io/api/?q=cafe&limit=8&lat=21.02850&lon=105.85420" to HttpResponse(200, null, far),
            "https://nominatim.openstreetmap.org/search?q=cafe&format=jsonv2&limit=8&accept-language=vi&viewbox=105.6042,21.2785,106.1042,20.7785" to HttpResponse(200, null, nom),
        ))
        val r = PlaceSearch(http).searchCascade(listOf("cafe"), GeoPoint(21.0285, 105.8542))
        assertEquals(listOf("Quán A"), r.map { it.name })
    }

    @Test fun cascadeSurvivesHttpErrors() = runTest {
        val r = PlaceSearch(FakeHttp(emptyMap())).searchCascade(listOf("x"), null)
        assertTrue(r.isEmpty())
    }

    @Test fun distance() {
        val d = GeoPoint(21.0285, 105.8542).distanceKm(GeoPoint(16.0544, 108.2022))
        assertTrue(d in 595.0..620.0, "Hà Nội - Đà Nẵng is about 608 km, got $d")
    }
}
