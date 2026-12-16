package com.nhavo.govia.core.routing.packs

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull

/**
 * The catalogue of offline packs (`provinces.json` in govia-tiles): one pack per province, and the main roads of the
 * whole country. All packs of one catalogue are cut from one Valhalla build (port of iOS `PackCatalog`).
 * [raw] is the JSON as downloaded; it is stored next to the installed packs as it is.
 */
class PackCatalog(
    val schema: Int,
    val version: String,
    val mainRoads: Pack,
    val provinces: List<Pack>,
    val raw: String,
) {
    class Pack(
        /** Province id; null for the main roads. */
        val id: String?,
        val url: String,
        /** Bytes to download. */
        val sizeBytes: Long,
        /** Bytes of its road tiles and its place file once unpacked. */
        val tilesBytes: Long,
        val placesBytes: Long?,
        /** Road tiles in the pack: level + (tile << 3). */
        val tiles: List<Long>,
    ) {
        val unpackedBytes: Long get() = tilesBytes + (placesBytes ?: 0)
    }

    fun pack(id: String): Pack? = if (id == MAIN_ROADS_ID) mainRoads else provinces.firstOrNull { it.id == id }

    companion object {
        const val MAIN_ROADS_ID = "main-roads"

        /** Throws on a file that is not a catalogue. */
        fun parse(text: String): PackCatalog {
            val root = Json.parseToJsonElement(text).jsonObject
            fun pack(o: JsonObject) = Pack(
                id = o["id"]?.jsonPrimitive?.content,
                url = o.getValue("url").jsonPrimitive.content,
                sizeBytes = o.getValue("sizeBytes").jsonPrimitive.long,
                tilesBytes = o.getValue("tilesBytes").jsonPrimitive.long,
                placesBytes = o["placesBytes"]?.jsonPrimitive?.longOrNull,
                tiles = o.getValue("tiles").jsonArray.map { it.jsonPrimitive.long },
            )
            return PackCatalog(
                schema = root["schema"]?.jsonPrimitive?.intOrNull ?: 0,
                version = root.getValue("version").jsonPrimitive.content,
                mainRoads = pack(root.getValue("mainRoads").jsonObject),
                provinces = root.getValue("provinces").jsonArray.map { pack(it.jsonObject) },
                raw = text,
            )
        }

        /** Whether [a] is a later version than [b] ("2026.12.16.8" > "2026.12.16.7"). */
        fun isNewer(a: String, than: String): Boolean {
            val x = a.split(".").map { it.toIntOrNull() ?: 0 }
            val y = than.split(".").map { it.toIntOrNull() ?: 0 }
            for (i in 0 until minOf(x.size, y.size)) if (x[i] != y[i]) return x[i] > y[i]
            return x.size > y.size
        }
    }
}
