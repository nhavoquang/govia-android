package com.nhavo.govia.core.search

import com.nhavo.govia.core.model.Place
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale

/**
 * Address and place search (port of iOS `PlaceSearch`): Photon first (OpenStreetMap, free for fair use),
 * Nominatim as the fallback. Apple Maps search has no Android counterpart.
 * [unnamed] is the label for results without a name (language is the caller's).
 */
class PlaceSearch(
    private val http: HttpFetcher,
    private val unnamed: String = "Điểm không tên",
    private val photonUrl: String = "https://photon.komoot.io/api/",
    private val nominatimUrl: String = "https://nominatim.openstreetmap.org/search",
) {
    suspend fun search(text: String, near: GeoPoint?): List<Place> {
        val query = text.trim()
        if (query.isEmpty()) return emptyList()
        var url = "$photonUrl?q=${enc(query)}&limit=8"
        if (near != null) url += "&lat=${fmt5(near.lat)}&lon=${fmt5(near.lon)}"
        val r = http.get(url, timeoutMs = 15_000)
        if (r.code !in 200..299) throw IOException("Photon HTTP ${r.code}")
        return parsePhoton(r.body)
    }

    /** Slower, but finds some Vietnamese places Photon misses. */
    suspend fun searchNominatim(text: String, near: GeoPoint?): List<Place> {
        var url = "$nominatimUrl?q=${enc(text)}&format=jsonv2&limit=8&accept-language=vi"
        if (near != null) {
            // Prefer (not restrict to) an area of about 50 km around [near].
            val d = 0.25
            url += "&viewbox=" + String.format(Locale.ROOT, "%.4f,%.4f,%.4f,%.4f",
                near.lon - d, near.lat + d, near.lon + d, near.lat - d)
        }
        val r = http.get(url, timeoutMs = 15_000)
        if (r.code !in 200..299) throw IOException("Nominatim HTTP ${r.code}")
        return parseNominatim(r.body)
    }

    /**
     * Tries each query with the offline places ([local]), Photon and then Nominatim until something is found near [near].
     * Hits more than [maxKm] from [near] are ignored, nearest first.
     */
    suspend fun searchCascade(
        queries: List<String>, near: GeoPoint?, maxKm: Double = 60.0,
        local: (suspend (String, GeoPoint?) -> List<Place>)? = null,
    ): List<Place> {
        fun nearby(places: List<Place>): List<Place> {
            if (near == null) return places
            fun km(p: Place) = near.distanceKm(GeoPoint(p.lat, p.lon))
            return places.filter { km(it) <= maxKm }.sortedBy { km(it) }
        }
        for (query in queries) {
            // The downloaded place file first (shops and cafés that OpenStreetMap often lacks), when there is one.
            if (local != null) {
                val offline = nearby(runCatching { local(query, near) }.getOrDefault(emptyList()))
                if (offline.isNotEmpty()) return offline
            }
            val photon = nearby(runCatching { search(query, near) }.getOrDefault(emptyList()))
            if (photon.isNotEmpty()) return photon
            val nominatim = nearby(runCatching { searchNominatim(query, near) }.getOrDefault(emptyList()))
            if (nominatim.isNotEmpty()) return nominatim
        }
        return emptyList()
    }

    fun parsePhoton(body: String): List<Place> {
        val features = Json.parseToJsonElement(body).jsonObject["features"]?.jsonArray ?: return emptyList()
        return features.mapNotNull { f ->
            val obj = f as? JsonObject ?: return@mapNotNull null
            val coords = obj["geometry"]?.jsonObject?.get("coordinates") as? JsonArray ?: return@mapNotNull null
            if (coords.size < 2) return@mapNotNull null
            val lon = (coords[0] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val lat = (coords[1] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val p = obj["properties"] as? JsonObject
            fun prop(k: String) = (p?.get(k) as? JsonPrimitive)?.contentOrNull
            val street = listOfNotNull(prop("housenumber"), prop("street")).joinToString(" ")
            val name = prop("name") ?: if (street.isEmpty()) unnamed else street
            val detail = listOf(if (street == name) null else street, prop("district"), prop("city"), prop("country"))
                .filterNotNull().filter { it.isNotEmpty() }.joinToString(", ")
            Place(name, detail, lat, lon)
        }
    }

    fun parseNominatim(body: String): List<Place> {
        val hits = Json.parseToJsonElement(body) as? JsonArray ?: return emptyList()
        return hits.mapNotNull { h ->
            val o = h as? JsonObject ?: return@mapNotNull null
            val lat = (o["lat"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = (o["lon"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
            val display = (o["display_name"] as? JsonPrimitive)?.contentOrNull ?: ""
            val parts = display.split(", ")
            val given = (o["name"] as? JsonPrimitive)?.contentOrNull
            val name = if (!given.isNullOrEmpty()) given else parts.firstOrNull()?.takeIf { it.isNotEmpty() } ?: unnamed
            val detail = parts.drop(1).take(4).joinToString(", ")
            Place(name, detail, lat, lon)
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun fmt5(v: Double) = String.format(Locale.ROOT, "%.5f", v)
}
