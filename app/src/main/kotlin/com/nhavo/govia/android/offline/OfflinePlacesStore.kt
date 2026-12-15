package com.nhavo.govia.android.offline

import android.content.Context
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.nhavo.govia.android.offline.OfflineMapManager.Region
import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.Place
import com.nhavo.govia.core.search.GeoPoint
import com.nhavo.govia.core.search.OfflinePlaces
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.cos

/**
 * Searches the downloaded place files (`places-<region>.sqlite`, Overture Maps places): shops, cafés, restaurants,
 * offices and schools that OpenStreetMap often lacks in Vietnam. Works offline, in a few milliseconds (port of iOS
 * `OfflinePlaces`). The SQL and the word handling are in core `OfflinePlaces`.
 */
class OfflinePlacesStore private constructor(private val context: Context) {
    private val dbs = HashMap<Region, SQLiteConnection>()

    /**
     * Places whose name (or, when that finds too few, name or address) holds every word typed; the last word may be
     * unfinished. Nearest and most certain first. Empty when no place file covers [near] (or SQLite cannot open it).
     */
    suspend fun search(text: String, near: GeoPoint?, limit: Int = 8): List<Place> = withContext(Dispatchers.IO) {
        val terms = OfflinePlaces.terms(text) ?: return@withContext emptyList()
        synchronized(this@OfflinePlacesStore) {
            // The file that covers [near] first; the others only when it finds nothing (a trip across regions).
            val installed = Region.entries.filter { isInstalled(it) }
            val ordered = installed.sortedBy { r -> if (near != null && r.contains(LatLon(near.lat, near.lon))) 0 else 1 }
            for (region in ordered) {
                val found = runCatching { query(region, terms, near, limit) }.getOrDefault(emptyList())
                if (found.isNotEmpty()) return@synchronized found
            }
            emptyList()
        }
    }

    private fun query(region: Region, terms: String, near: GeoPoint?, limit: Int): List<Place> {
        val db = database(region) ?: return emptyList()
        val out = ArrayList<Place>()
        val seen = HashSet<Long>()
        for (match in OfflinePlaces.matches(terms)) {
            if (out.size >= limit) break
            val lat = near?.lat ?: 16.0
            val lon = near?.lon ?: 107.0
            val stmt = db.prepare(OfflinePlaces.SQL)
            try {
                stmt.bindText(1, match)
                stmt.bindDouble(2, lat)
                stmt.bindDouble(3, lon)
                stmt.bindDouble(4, cos(Math.toRadians(lat)))
                stmt.bindLong(5, limit.toLong())
                while (stmt.step()) {
                    val id = stmt.getLong(0)
                    if (!seen.add(id)) continue
                    val name = if (stmt.isNull(1)) "" else stmt.getText(1)
                    val addr = if (stmt.isNull(2)) "" else stmt.getText(2)
                    out.add(Place(name, addr, stmt.getDouble(3), stmt.getDouble(4)))
                }
            } finally {
                stmt.close()
            }
        }
        return out.take(limit)
    }

    private fun database(region: Region): SQLiteConnection? {
        dbs[region]?.let { return it }
        val file = OfflineMapManager.get(context).placesFile(region)
        if (!file.isFile) return null
        val db = BundledSQLiteDriver().open(file.path)
        dbs[region] = db
        return db
    }

    fun isInstalled(region: Region): Boolean = OfflineMapManager.get(context).placesFile(region).let { it.isFile && it.length() > 1_000_000 }

    /** Closes the files (before one is replaced or deleted). */
    fun close() = synchronized(this) {
        dbs.values.forEach { runCatching { it.close() } }
        dbs.clear()
    }

    companion object {
        @Volatile private var instance: OfflinePlacesStore? = null
        fun get(context: Context): OfflinePlacesStore =
            instance ?: synchronized(this) { instance ?: OfflinePlacesStore(context.applicationContext).also { instance = it } }
    }
}
