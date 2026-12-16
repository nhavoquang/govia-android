package com.nhavo.govia.core.routing.packs

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.search.OfflinePlaces
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.Normalizer

/**
 * One of Vietnam's 34 provinces and cities (since 1 July 2025), port of iOS `Province`. The list
 * (`govia/provinces.json`, made by govia-tiles/scripts/make_boundaries.py, the same file as iOS) is in the app,
 * so it shows without a connection.
 */
class Province(
    val id: String,
    /** "north", "central" or "south". */
    val region: String,
    val name: String,
    val nameEn: String,
    /** Former provinces joined into this one. */
    val was: List<String>,
    /** Rough outer borders (about 1 km), each [lon, lat, lon, lat, ...]. Only to tell where a point is; never drawn. */
    val rings: List<DoubleArray>,
) {
    fun displayName(vietnamese: Boolean) = if (vietnamese) name else nameEn

    /** "Gồm Hải Dương cũ": people still look for the old names. Null when nothing was joined. */
    fun formerNote(vietnamese: Boolean): String? {
        if (was.isEmpty()) return null
        val old = was.joinToString(", ")
        return if (vietnamese) "Gồm $old cũ" else "Includes former ${withoutAccents(old)}"
    }

    fun contains(c: LatLon): Boolean = rings.any { ringContains(it, c) }

    /** Whether [c] is in the province's box made wider by [margin] degrees on every side. */
    fun isNear(c: LatLon, margin: Double): Boolean = rings.any { ring ->
        var west = 180.0; var east = -180.0; var south = 90.0; var north = -90.0
        var i = 0
        while (i < ring.size - 1) {
            west = minOf(west, ring[i]); east = maxOf(east, ring[i])
            south = minOf(south, ring[i + 1]); north = maxOf(north, ring[i + 1])
            i += 2
        }
        c.lon >= west - margin && c.lon <= east + margin && c.lat >= south - margin && c.lat <= north + margin
    }

    /** For search: lower case, no accents ("ha noi" finds Hà Nội, "kon tum" finds Quảng Ngãi). */
    fun matches(text: String): Boolean {
        val key = OfflinePlaces.fold(text)
        return key.isEmpty() || (listOf(name, nameEn) + was).any { OfflinePlaces.fold(it).contains(key) }
    }

    companion object {
        private fun withoutAccents(s: String): String =
            Normalizer.normalize(s.replace("đ", "d").replace("Đ", "D"), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

        private fun ringContains(r: DoubleArray, c: LatLon): Boolean {
            val n = r.size / 2
            if (n < 3) return false
            var inside = false
            var j = n - 1
            for (i in 0 until n) {
                val xi = r[2 * i]; val yi = r[2 * i + 1]; val xj = r[2 * j]; val yj = r[2 * j + 1]
                if ((yi > c.lat) != (yj > c.lat) && c.lon < (xj - xi) * (c.lat - yi) / (yj - yi) + xi) inside = !inside
                j = i
            }
            return inside
        }
    }
}

object VietnamProvinces {
    class Region(val id: String, val name: String, val nameEn: String) {
        fun displayName(vietnamese: Boolean) = if (vietnamese) name else nameEn
    }

    private class List2(val regions: List<Region>, val provinces: List<Province>)

    private val list: List2 by lazy {
        runCatching {
            val text = VietnamProvinces::class.java.getResourceAsStream("/govia/provinces.json")!!.use { it.readBytes().decodeToString() }
            parse(text)
        }.getOrElse { List2(emptyList(), emptyList()) }
    }

    private fun parse(text: String): List2 {
        val root = Json.parseToJsonElement(text).jsonObject
        val regions = root.getValue("regions").jsonArray.map {
            val o = it.jsonObject
            Region(o.getValue("id").jsonPrimitive.content, o.getValue("name").jsonPrimitive.content, o.getValue("nameEn").jsonPrimitive.content)
        }
        val provinces = root.getValue("provinces").jsonArray.map {
            val o = it.jsonObject
            Province(
                id = o.getValue("id").jsonPrimitive.content,
                region = o.getValue("region").jsonPrimitive.content,
                name = o.getValue("name").jsonPrimitive.content,
                nameEn = o.getValue("nameEn").jsonPrimitive.content,
                was = o["was"]?.jsonArray?.map { w -> w.jsonPrimitive.content } ?: emptyList(),
                rings = o.getValue("rings").jsonArray.map { ring -> ring.jsonArray.map { v -> v.jsonPrimitive.double }.toDoubleArray() },
            )
        }
        return List2(regions, provinces)
    }

    val regions: List<Region> get() = list.regions
    val all: List<Province> get() = list.provinces

    fun province(id: String): Province? = all.firstOrNull { it.id == id }

    fun provinceAt(c: LatLon): Province? = all.firstOrNull { it.contains(c) }
}
