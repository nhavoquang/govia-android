package com.nhavo.govia.core.nav

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.TravelMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/** Decides whether a reroute request starts a new route calculation (port of iOS `RerouteGate`). */
class RerouteGate(
    /** While a reroute is still running, new requests are ignored for this long (ms). */
    private val busyIntervalMs: Long = 20_000,
) {
    var lastStartMs: Long? = null
        private set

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
 * The trip the watch is navigating, saved so a reroute can still be answered after Android stopped the app
 * (port of iOS `ActiveTrip`). The app keeps [toJson] in its preferences under [KEY].
 */
data class ActiveTrip(val destination: LatLon, val name: String, val mode: TravelMode, val savedAtMs: Long) {
    fun toJson(): String = buildJsonObject {
        put("lat", destination.lat)
        put("lon", destination.lon)
        put("name", name)
        put("mode", mode.raw)
        put("at", savedAtMs / 1000.0)
    }.toString()

    companion object {
        const val KEY = "activeTrip"

        /** Older than this, the trip is surely over. */
        const val MAX_AGE_MS = 6L * 3600 * 1000

        /** Null when missing, broken, or older than [MAX_AGE_MS]; an unknown mode reads as motorbike, like iOS. */
        fun fromJson(text: String?, nowMs: Long): ActiveTrip? {
            if (text == null) return null
            val o = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
            fun num(k: String) = (o[k] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
            fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val lat = num("lat") ?: return null
            val lon = num("lon") ?: return null
            val at = num("at") ?: return null
            if (nowMs / 1000.0 - at >= MAX_AGE_MS / 1000.0) return null
            val mode = TravelMode.entries.firstOrNull { it.raw == str("mode") } ?: TravelMode.MOTO
            return ActiveTrip(LatLon(lat, lon), str("name") ?: "", mode, (at * 1000).toLong())
        }
    }
}
