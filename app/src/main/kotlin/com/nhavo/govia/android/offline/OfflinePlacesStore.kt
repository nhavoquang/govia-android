package com.nhavo.govia.android.offline

import android.content.Context
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.nhavo.govia.android.offline.OfflineMapManager.Region
import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.Place
import com.nhavo.govia.core.search.GeoPoint
import com.nhavo.govia.core.routing.packs.VietnamProvinces
import com.nhavo.govia.core.search.OfflinePlaces
import com.nhavo.govia.core.search.PlaceDb
import com.nhavo.govia.core.search.PlaceFile
import com.nhavo.govia.android.L10n
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Searches the downloaded place files (one in each province pack, or `places-<region>.sqlite` of the region maps of
 * earlier versions; Overture Maps places): shops, cafés, restaurants, offices and schools that OpenStreetMap often
 * lacks in Vietnam. Works offline, in a few milliseconds (port of iOS `OfflinePlaces`). The SQL and the word handling
 * are in core `OfflinePlaces`.
 */
class OfflinePlacesStore private constructor(private val context: Context) {
    /** Open files by path. */
    private val dbs = HashMap<String, SQLiteConnection>()

    /**
     * Places whose name (or, when that finds too few, name or address) holds every word typed; the last word may be
     * unfinished. Nearest and most certain first; with province packs also streets, alleys and house numbers. Empty
     * when no place file covers [near] (or SQLite cannot open it). `guesses = false` leaves out streets and house
     * numbers that are only close to the one typed.
     */
    suspend fun search(text: String, near: GeoPoint?, limit: Int = 8, guesses: Boolean = true): List<Place> = withContext(Dispatchers.IO) {
        synchronized(this@OfflinePlacesStore) {
            val files = files(near).mapNotNull { (file, province) -> database(file)?.let { PlaceFile(Db(it), province) } }
            runCatching { OfflinePlaces.search(files, text, near, limit, guesses, L10n.vietnamese) }.getOrDefault(emptyList())
        }
    }

    /**
     * The files to search, the one that holds [near] first: those of the provinces within about 50 km of [near], and
     * the region map's if it covers it.
     */
    private fun files(near: GeoPoint?): List<Pair<File, String?>> {
        val here = near?.let { LatLon(it.lat, it.lon) }
        val provinces = OfflinePackManager.get(context).store.placeFiles.mapNotNull { (id, file) ->
            val province = VietnamProvinces.province(id)
            if (here != null && province != null && !province.isNear(here, 0.5)) null
            else Triple(if (here != null && province?.contains(here) == true) 0 else 1, file, province?.displayName(L10n.vietnamese))
        }.sortedBy { it.first }.map { it.second to it.third }
        val regions = Region.entries.filter { isInstalled(it) }
        val region = (if (here != null) regions.firstOrNull { it.contains(here) } else regions.firstOrNull())
        return provinces + listOfNotNull(region?.let { OfflineMapManager.get(context).placesFile(it) to null })
    }

    /** The SQLite file for the search in core. */
    private class Db(private val conn: SQLiteConnection) : PlaceDb {
        override fun rows(sql: String, args: List<Any>, each: (PlaceDb.Row) -> Unit) {
            val stmt = conn.prepare(sql)
            try {
                args.forEachIndexed { i, a ->
                    when (a) {
                        is String -> stmt.bindText(i + 1, a)
                        is Double -> stmt.bindDouble(i + 1, a)
                        is Long -> stmt.bindLong(i + 1, a)
                        is Int -> stmt.bindLong(i + 1, a.toLong())
                        else -> stmt.bindText(i + 1, a.toString())
                    }
                }
                val row = object : PlaceDb.Row {
                    override fun text(column: Int) = if (stmt.isNull(column)) "" else stmt.getText(column)
                    override fun long(column: Int) = stmt.getLong(column)
                    override fun double(column: Int) = stmt.getDouble(column)
                }
                while (stmt.step()) each(row)
            } finally {
                stmt.close()
            }
        }
    }

    private fun database(file: File): SQLiteConnection? {
        dbs[file.path]?.let { return it }
        if (!file.isFile) return null
        val db = BundledSQLiteDriver().open(file.path)
        dbs[file.path] = db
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
