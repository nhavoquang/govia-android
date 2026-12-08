package com.nhavo.govia.core.nav

import com.nhavo.govia.core.model.TravelMode
import com.nhavo.govia.core.model.LatLon
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Decides whether a reroute request starts a new route calculation (port of iOS `RerouteGate`). */
class RerouteGate(private val busyIntervalMs: Long = 20_000) {
    private var lastStartMs: Long? = null

    /** [routeId] is the route the watch is on; an older id than the last one sent is stale. */
    fun shouldStart(routeId: Int?, currentId: Int, busy: Boolean, nowMs: Long): Boolean {
        if (routeId != null && routeId < currentId) return false
        val last = lastStartMs
        if (busy && last != null && nowMs - last < busyIntervalMs) return false
        lastStartMs = nowMs
        return true
    }
}

/**
 * The trip the watch is navigating, saved so a reroute can still be answered after the app was restarted
 * (port of iOS `ActiveTrip`). Persist [toJson] in SharedPreferences; [fromJson] returns null when expired.
 */
data class ActiveTrip(val destination: LatLon, val name: String, val mode: TravelMode, val savedAtMs: Long) {
    fun toJson(): String = buildJsonObject {
        put("lat", destination.lat); put("lon", destination.lon); put("name", name)
        put("mode", mode.raw); put("at", savedAtMs)
    }.toString()

    companion object {
        /** Older than this, the trip is surely over. */
        const val MAX_AGE_MS = 6L * 3600 * 1000

        fun fromJson(text: String?, nowMs: Long): ActiveTrip? {
            if (text.isNullOrBlank()) return null
            val o: JsonObject = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
            val lat = (o["lat"] as? JsonPrimitive)?.doubleOrNull ?: return null
            val lon = (o["lon"] as? JsonPrimitive)?.doubleOrNull ?: return null
            val at = (o["at"] as? JsonPrimitive)?.doubleOrNull?.toLong() ?: return null
            if (nowMs - at >= MAX_AGE_MS) return null
            return ActiveTrip(
                LatLon(lat, lon),
                (o["name"] as? JsonPrimitive)?.contentOrNull ?: "",
                TravelMode.entries.firstOrNull { it.raw == (o["mode"] as? JsonPrimitive)?.contentOrNull } ?: TravelMode.MOTO,
                at,
            )
        }
    }
}
