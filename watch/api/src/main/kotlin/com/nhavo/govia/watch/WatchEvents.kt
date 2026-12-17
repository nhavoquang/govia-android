package com.nhavo.govia.watch

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs

/**
 * Reads a message from the watch (port of iOS `NavModel.handleWatchMessage`, d02126e):
 * `{"t":"ack","id":N}`, `{"t":"started","id":N}`, `{"t":"reroute","id":N,"at":[lat,lon],"h":deg}`,
 * `{"t":"arrived","id":N}`, `{"t":"ended","id":N}`, `{"t":"look","id":N,"c":[x,y]}` (or without `c`),
 * `{"t":"rd","id":N}` (reload button on the 2D HD map).
 * Ids are optional, as on iOS. Returns null for broken JSON, an unknown type or a bad reroute point.
 */
object WatchEvents {
    fun parse(text: String): WatchEvent? {
        val obj = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
        val kind = (obj["t"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val id = intOrNull(obj["id"])
        return when (kind) {
            "ack" -> WatchEvent.Ack(id)
            "started" -> WatchEvent.Started(id)
            "arrived" -> WatchEvent.Arrived(id)
            "ended" -> WatchEvent.Ended(id)
            "rdy" -> WatchEvent.PictureReady(id, intOrNull(obj["p"]), intOrNull(obj["v"]) ?: 2)
            "rd" -> WatchEvent.Redraw(id)
            "pok" -> id?.let { WatchEvent.PictureReport(it, if ((intOrNull(obj["e"]) ?: 0) == 0) 1 else -1, emptyList()) }
            "pre" -> id?.let { i -> (obj["m"] as? JsonArray)?.let { WatchEvent.PictureReport(i, 0, it.mapNotNull(::intOrNull)) } }
            "st" -> id?.let { WatchEvent.PictureReport(it, intOrNull(obj["e"]) ?: -1, (obj["m"] as? JsonArray)?.mapNotNull(::intOrNull) ?: emptyList(), intOrNull(obj["v"]) ?: 2) }
            "look" -> {
                val c = obj["c"] as? JsonArray
                val x = c?.takeIf { it.size == 2 }?.let { numberOrNull(it[0]) }?.takeIf { it.isFinite() }
                val y = c?.takeIf { it.size == 2 }?.let { numberOrNull(it[1]) }?.takeIf { it.isFinite() }
                if (c != null && (x == null || y == null)) return null
                WatchEvent.Look(id, x, y)
            }
            "reroute" -> {
                val at = obj["at"] as? JsonArray ?: return null
                if (at.size != 2) return null
                val lat = numberOrNull(at[0]) ?: return null
                val lon = numberOrNull(at[1]) ?: return null
                if (!lat.isFinite() || !lon.isFinite() || abs(lat) > 90 || abs(lon) > 180) return null
                val heading = numberOrNull(obj["h"])?.takeIf { it.isFinite() }
                WatchEvent.Reroute(id, lat, lon, heading)
            }
            else -> null
        }
    }

    /** A JSON number (not a string or boolean). */
    private fun numberOrNull(e: JsonElement?): Double? {
        val p = e as? JsonPrimitive ?: return null
        if (p.isString || p.content == "true" || p.content == "false" || p.content == "null") return null
        return p.doubleOrNull
    }

    /** A whole JSON number that fits an Int (Swift `as? Int` on a JSON number). */
    private fun intOrNull(e: JsonElement?): Int? {
        val d = numberOrNull(e) ?: return null
        if (!d.isFinite() || d != Math.floor(d) || d < Int.MIN_VALUE || d > Int.MAX_VALUE) return null
        return d.toInt()
    }
}
