package com.nhavo.govia.core.search

import com.nhavo.govia.core.model.Place
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.util.UUID
import kotlin.math.cos
import kotlin.math.hypot

/** Home, Work or a favourite place stored on the phone (port of iOS `SavedPlace`). */
data class SavedPlace(
    val kind: Kind,
    val name: String,
    val subtitle: String = "",
    val lat: Double,
    val lon: Double,
    val id: String = UUID.randomUUID().toString(),
) {
    enum class Kind { HOME, WORK, FAVORITE }

    /** [homeLabel]/[workLabel] are the localized "Nhà"/"Công ty". */
    fun displayLabel(homeLabel: String, workLabel: String): String = when (kind) {
        Kind.HOME -> homeLabel
        Kind.WORK -> workLabel
        Kind.FAVORITE -> name
    }

    fun toPlace(homeLabel: String, workLabel: String): Place = Place(
        name = if (kind == Kind.FAVORITE) name else "${displayLabel(homeLabel, workLabel)} · $name",
        detail = subtitle, lat = lat, lon = lon,
    )
}

/** Immutable list of saved places with the rules of iOS `FavoriteStore`. Persist via [toJson]/[fromJson]. */
data class SavedPlaces(val items: List<SavedPlace> = emptyList()) {
    val home: SavedPlace? get() = items.firstOrNull { it.kind == SavedPlace.Kind.HOME }
    val work: SavedPlace? get() = items.firstOrNull { it.kind == SavedPlace.Kind.WORK }
    val favorites: List<SavedPlace> get() = items.filter { it.kind == SavedPlace.Kind.FAVORITE }

    fun isSavedFavorite(lat: Double, lon: Double): Boolean =
        favorites.any { distMeters(it.lat, it.lon, lat, lon) < 60 }

    /** Replaces the Home or Work entry. An empty [name] falls back to [defaultName]. */
    fun setPreset(kind: SavedPlace.Kind, name: String, defaultName: String, subtitle: String, lat: Double, lon: Double): SavedPlaces {
        require(kind != SavedPlace.Kind.FAVORITE)
        val entry = SavedPlace(kind, name.ifEmpty { defaultName }, subtitle, lat, lon)
        return SavedPlaces(listOf(entry) + items.filter { it.kind != kind })
    }

    /** Adds the place as a favourite, or removes it when one already lies within 60 m. */
    fun toggleFavorite(name: String, defaultName: String, subtitle: String, lat: Double, lon: Double): SavedPlaces {
        val idx = items.indexOfFirst { it.kind == SavedPlace.Kind.FAVORITE && distMeters(it.lat, it.lon, lat, lon) < 60 }
        return if (idx >= 0) {
            SavedPlaces(items.filterIndexed { i, _ -> i != idx })
        } else {
            SavedPlaces(items + SavedPlace(SavedPlace.Kind.FAVORITE, name.ifEmpty { defaultName }, subtitle, lat, lon))
        }
    }

    fun remove(id: String) = SavedPlaces(items.filter { it.id != id })

    fun toJson(): String = buildJsonArray {
        for (i in items) add(buildJsonObject {
            put("id", i.id); put("kind", i.kind.name.lowercase()); put("name", i.name)
            put("subtitle", i.subtitle); put("latitude", i.lat); put("longitude", i.lon)
        })
    }.toString()

    companion object {
        /** Bad or missing text gives an empty list; single bad entries are skipped. */
        fun fromJson(text: String?): SavedPlaces {
            if (text.isNullOrBlank()) return SavedPlaces()
            val arr = runCatching { Json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: return SavedPlaces()
            return SavedPlaces(arr.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
                val kind = SavedPlace.Kind.entries.firstOrNull { it.name.equals(s("kind"), true) } ?: return@mapNotNull null
                val lat = (o["latitude"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
                val lon = (o["longitude"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
                SavedPlace(kind, s("name") ?: "", s("subtitle") ?: "", lat, lon, s("id") ?: UUID.randomUUID().toString())
            })
        }

        /** Flat-earth distance as in iOS (good enough for 60 m). */
        internal fun distMeters(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
            val dy = (bLat - aLat) * 111_320.0
            val dx = (bLon - aLon) * 111_320.0 * cos(Math.toRadians(aLat))
            return hypot(dx, dy)
        }
    }
}

/** The last 10 places picked, stored only on the phone (port of iOS `RecentPlaces`). */
data class RecentPlaces(val items: List<Item> = emptyList()) {
    data class Item(val name: String, val detail: String, val lat: Double, val lon: Double) {
        val id: String get() = "$name|" + String.format(java.util.Locale.ROOT, "%.5f,%.5f", lat, lon)
        fun toPlace() = Place(name, detail, lat, lon)
    }

    fun add(place: Place): RecentPlaces {
        val item = Item(place.name, place.detail, place.lat, place.lon)
        val kept = items.filterNot {
            it.id == item.id || (it.name == item.name && Math.abs(it.lat - item.lat) < 0.0005 && Math.abs(it.lon - item.lon) < 0.0005)
        }
        return RecentPlaces((listOf(item) + kept).take(LIMIT))
    }

    fun remove(id: String) = RecentPlaces(items.filter { it.id != id })

    fun toJson(): String = buildJsonArray {
        for (i in items) add(buildJsonObject {
            put("name", i.name); put("detail", i.detail); put("lat", i.lat); put("lon", i.lon)
        })
    }.toString()

    companion object {
        const val LIMIT = 10

        fun fromJson(text: String?): RecentPlaces {
            if (text.isNullOrBlank()) return RecentPlaces()
            val arr = runCatching { Json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: return RecentPlaces()
            return RecentPlaces(arr.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
                val lat = (o["lat"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
                val lon = (o["lon"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
                Item(s("name") ?: return@mapNotNull null, s("detail") ?: "", lat, lon)
            }.take(LIMIT))
        }
    }
}
