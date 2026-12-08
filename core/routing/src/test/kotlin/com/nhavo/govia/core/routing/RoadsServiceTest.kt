package com.nhavo.govia.core.routing

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.MapSignal
import com.nhavo.govia.core.search.HttpFetcher
import com.nhavo.govia.core.search.HttpResponse
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.atan
import kotlin.math.sinh
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Hand-made vector tile and Overpass answers (no network). */
class RoadsServiceTest {
    // --- tiny protobuf writer -------------------------------------------------
    private fun varint(v: Long): ByteArray {
        val o = ByteArrayOutputStream()
        var x = v
        while (x >= 0x80) { o.write(((x and 0x7F) or 0x80).toInt()); x = x ushr 7 }
        o.write(x.toInt())
        return o.toByteArray()
    }
    private fun tag(field: Int, wire: Int) = varint(((field shl 3) or wire).toLong())
    private fun len(field: Int, payload: ByteArray) = tag(field, 2) + varint(payload.size.toLong()) + payload
    private fun str(field: Int, s: String) = len(field, s.toByteArray())
    private fun zig(n: Int) = ((n shl 1) xor (n shr 31)).toLong() and 0xFFFFFFFFL
    private fun value(s: String) = len(4, str(1, s))

    private fun lineTile(layer: String, cls: String, name: String?): ByteArray {
        val keys = if (name != null) listOf("class", "name") else listOf("class")
        val vals = if (name != null) listOf(cls, name) else listOf(cls)
        val tagPairs = if (name != null) listOf(0L, 0L, 1L, 1L) else listOf(0L, 0L)
        val geom = listOf(9L, zig(100), zig(500), 10L, zig(800), zig(0))      // move (100,500), line +800,0
        val feature = len(2, tagPairs.fold(ByteArray(0)) { a, v -> a + varint(v) }) +
            tag(3, 0) + varint(2) +
            len(4, geom.fold(ByteArray(0)) { a, v -> a + varint(v) })
        val layerBytes = str(1, layer) + len(2, feature) + keys.fold(ByteArray(0)) { a, k -> a + str(3, k) } +
            vals.fold(ByteArray(0)) { a, v -> a + value(v) } + tag(5, 0) + varint(4096)
        return len(3, layerBytes)
    }

    private fun gzip(b: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    private fun pixelToLatLon(zoom: Int, tx: Int, ty: Int, px: Int, py: Int): LatLon {
        val n = (1 shl zoom).toDouble()
        val lon = (tx + px / 4096.0) / n * 360.0 - 180.0
        val lat = atan(sinh(Math.PI * (1.0 - 2.0 * (ty + py / 4096.0) / n))) * 180.0 / Math.PI
        return LatLon(lat, lon)
    }

    @Test fun decodesANamedRoadFromATile() {
        val tile = lineTile("transportation_name", "primary", "Phố Test")
        val out = MvtTile.decode(tile, 14, 100, 200)
        assertEquals(1, out.namedRoads.size)
        val road = out.namedRoads.single()
        assertEquals("Phố Test", road.name)
        assertEquals(3, road.cls)
        assertEquals(2, road.points.size)
        val a = pixelToLatLon(14, 100, 200, 100, 500)
        val b = pixelToLatLon(14, 100, 200, 900, 500)
        assertEquals(a.lat, road.points[0].lat, 1e-9); assertEquals(a.lon, road.points[0].lon, 1e-9)
        assertEquals(b.lat, road.points[1].lat, 1e-9); assertEquals(b.lon, road.points[1].lon, 1e-9)
    }

    @Test fun unnamedRoadAndServiceTunnelRules() {
        val unnamed = MvtTile.decode(lineTile("transportation", "residential", null), 14, 1, 1)
        assertEquals(1, unnamed.unnamedRoads.size)
        assertEquals(1, unnamed.unnamedRoads.single().cls)
        assertTrue(MvtTile.decode(lineTile("building", "x", null), 14, 1, 1).namedRoads.isEmpty())
        // truncated tile never throws
        val tile = lineTile("transportation_name", "primary", "A")
        for (cut in listOf(1, 5, tile.size / 2, tile.size - 1)) MvtTile.decode(tile.copyOf(cut), 14, 1, 1)
    }

    @Test fun exteriorRingsKeepOnlyClockwiseOnes() {
        // square wound positive (exterior) then a negative one (hole): only the first is kept
        val cmds = listOf(9L, zig(0), zig(0), 26L, zig(10), zig(0), zig(0), zig(10), zig(-10), zig(0), 15L,
            9L, zig(2), zig(2), 26L, zig(0), zig(4), zig(4), zig(0), zig(0), zig(-4), 15L)
        val rings = MvtTile.decodeExteriorRings(cmds)
        assertEquals(1, rings.size)
        assertEquals(listOf(0 to 0, 10 to 0, 10 to 10, 0 to 10), rings.single().take(4))
    }

    private class FakeTiles(val tile: ByteArray) : HttpFetcher {
        val requested = mutableListOf<String>()
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxBytes: Int): HttpResponse {
            requested += url
            return if (url.endsWith("/planet")) HttpResponse(200, null, "{\"tiles\":[\"https://t.example/{z}/{x}/{y}.pbf\"]}") else HttpResponse(404, null, "")
        }
        override suspend fun getBytes(url: String, headers: Map<String, String>, timeoutMs: Int, maxBytes: Int): ByteArray? {
            requested += url
            return tile
        }
    }

    @Test fun featuresFromVectorTilesKeepRoadsNearTheRoute() = runBlocking {
        val start = LatLon(21.0245, 105.8412)
        val (tx, ty) = RoadsService.tilesAlong(listOf(start), 350.0, 14, 14).first()
        val near = pixelToLatLon(14, tx, ty, 500, 500)    // on the road of the tile
        val route = listOf(near, LatLon(near.lat + 0.0003, near.lon))
        val http = FakeTiles(gzip(lineTile("transportation_name", "primary", "Phố Test")))
        val f = RoadsService(http).features(route)
        assertTrue(f.roads.any { it.name == "Phố Test" && it.cls == 3 }, f.toString())
        assertTrue(http.requested.first().endsWith("/planet"))
        assertTrue(http.requested.any { it == "https://t.example/14/$tx/$ty.pbf" })
    }

    @Test fun overpassAnswerIsSortedIntoRoadsWaterGreenPlacesAndSignals() {
        val json = """{"elements":[
          {"type":"way","tags":{"highway":"primary","name":"Phố A","maxspeed":"50"},"geometry":[{"lat":21.0,"lon":105.0},{"lat":21.001,"lon":105.0}]},
          {"type":"way","tags":{"highway":"residential","maxspeed":"30 mph"},"geometry":[{"lat":21.0,"lon":105.1},{"lat":21.001,"lon":105.1}]},
          {"type":"way","tags":{"natural":"water"},"geometry":[{"lat":21.0,"lon":105.2},{"lat":21.0,"lon":105.21},{"lat":21.01,"lon":105.21},{"lat":21.0,"lon":105.2}]},
          {"type":"way","tags":{"leisure":"park","name":"Công viên"},"bounds":{"minlat":21.0,"maxlat":21.002,"minlon":105.3,"maxlon":105.302},"geometry":[{"lat":21.0,"lon":105.3},{"lat":21.0,"lon":105.301},{"lat":21.001,"lon":105.301},{"lat":21.0,"lon":105.3}]},
          {"type":"node","lat":21.5,"lon":105.5,"tags":{"place":"suburb","name":"Phường X"}},
          {"type":"node","lat":21.6,"lon":105.6,"tags":{"highway":"traffic_signals"}},
          {"type":"node","lat":21.7,"lon":105.7,"tags":{"highway":"speed_camera","name":"Cam 1"}},
          {"type":"relation","tags":{"natural":"water"},"members":[
            {"role":"outer","geometry":[{"lat":1.0,"lon":1.0},{"lat":1.0,"lon":2.0},{"lat":2.0,"lon":2.0}]},
            {"role":"outer","geometry":[{"lat":2.0,"lon":2.0},{"lat":2.0,"lon":1.0},{"lat":1.0,"lon":1.0}]},
            {"role":"inner","geometry":[{"lat":1.4,"lon":1.4},{"lat":1.6,"lon":1.6}]}]}
        ]}"""
        val (f, signals) = RoadsService.parseOverpass(json)
        assertEquals(2, f.roads.size)
        assertEquals(50, f.roads[0].maxspeed); assertEquals(3, f.roads[0].cls)
        assertEquals(48, f.roads[1].maxspeed); assertEquals(1, f.roads[1].cls)     // 30 mph
        assertEquals(2, f.water.size)                                              // way + joined relation ring
        assertEquals(1, f.green.size)
        assertEquals(listOf("a", "p"), f.places.map { it.kind }.sorted())
        assertEquals(listOf(MapSignal.Kind.TRAFFIC_LIGHT, MapSignal.Kind.SPEED_CAMERA), signals.map { it.kind })
        assertEquals("Cam 1", signals[1].name)
        assertNotNull(f.places.firstOrNull { it.name == "Công viên" })
    }

    @Test fun smallHelpers() {
        assertEquals(50, RoadsService.parseMaxspeed("50;60"))
        assertEquals(null, RoadsService.parseMaxspeed("VN:urban"))
        assertEquals(null, RoadsService.parseMaxspeed("3"))
        assertEquals("a%20b%26c-._*", RoadsService.formEncode("a b&c-._*"))
        assertEquals("%C3%A1", RoadsService.formEncode("á"))
        val pts = List(100) { LatLon(it.toDouble(), 0.0) }
        val t = RoadsService.thin(pts, 45)
        assertEquals(45, t.size); assertEquals(0.0, t.first().lat); assertEquals(99.0, t.last().lat)
        val dup = RoadsService.deduplicateSignals(listOf(
            MapSignal(MapSignal.Kind.TRAFFIC_LIGHT, "", LatLon(21.0, 105.0)),
            MapSignal(MapSignal.Kind.TRAFFIC_LIGHT, "", LatLon(21.0001, 105.0)),   // 11 m away
            MapSignal(MapSignal.Kind.SPEED_CAMERA, "", LatLon(21.0001, 105.0)),
        ))
        assertEquals(2, dup.size)
    }
}
