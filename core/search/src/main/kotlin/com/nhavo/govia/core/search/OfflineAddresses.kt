package com.nhavo.govia.core.search

import com.nhavo.govia.core.model.Place
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/** One opened place file (SQLite), read by the app (Android SQLite driver) or by tests (JDBC). */
interface PlaceDb {
    interface Row {
        fun text(column: Int): String
        fun long(column: Int): Long
        fun double(column: Int): Double
    }

    /** Runs [sql] with [args] (String, Long, Int or Double) and calls [each] for every row. Throws when the SQL fails. */
    fun rows(sql: String, args: List<Any>, each: (Row) -> Unit)
}

/** A place file to search, and the province it belongs to (null for a region file of earlier versions). */
class PlaceFile(val db: PlaceDb, val province: String?)

/** What was typed, read as an address: "Số 49/25B Đường Trường Chinh, Phường Tân Thành" (port of iOS `AddressQuery`). */
data class AddressQuery(
    /** House number as typed ("49/25B"), and its first part (49). */
    val number: String? = null,
    val mainNumber: Int? = null,
    /** "Hẻm", "Ngõ"... as typed, when the number is that of an alley. */
    val alley: String? = null,
    /** Street name: folded, without a leading "đường" / "phố". */
    val street: String,
    /** Words after the first comma, without "phường", "quận"... */
    val area: List<String>,
) {
    companion object {
        private val areaWords = setOf("phuong", "quan", "huyen", "xa", "thanh", "pho", "tp", "tinh", "p", "q", "viet", "nam")
        private val alleyWords = setOf("ngo", "hem", "kiet", "ngach")

        /** The whole text as a street name: "30/4", "Hẻm 123 Lê Lợi", "Nguyễn Trãi". */
        fun streetOnly(text: String): AddressQuery {
            val (head, area) = split(text)
            return AddressQuery(street = streetKey(head), area = area)
        }

        /**
         * A house number and a street, or null when there is no number first. "Hẻm 796 Sư Vạn Hạnh" counts too: the
         * alley starts at about number 796.
         */
        fun withNumber(text: String): AddressQuery? {
            val (head, area) = split(text)
            val words = head.split(Regex("\\s+")).filter { it.isNotEmpty() }.toMutableList()
            while (words.size > 2 && OfflinePlaces.fold(words[0]) in setOf("so", "nha")) words.removeAt(0)
            var alley: String? = null
            if (words.size > 2 && OfflinePlaces.fold(words[0]) in alleyWords) {
                alley = words.removeAt(0).lowercase().replaceFirstChar { it.uppercase() }
            }
            if (words.size < 2) return null
            val typed = words.removeAt(0)
            val digits = typed.takeWhile { it in '0'..'9' }
            val main = digits.toIntOrNull() ?: return null
            val rest = typed.drop(digits.length)
            if (digits.length > 4 || !rest.all { it.isLetter() || it.isDigit() || it == '/' || it == '-' } ||
                rest.takeWhile { it.isLetter() }.length > 1
            ) return null
            val street = streetKey(words.joinToString(" "))
            if (street.length < 2) return null
            return AddressQuery(typed, main, alley, street, area)
        }

        private fun split(text: String): Pair<String, List<String>> {
            val parts = text.split(",", limit = 2)
            val area = if (parts.size > 1) OfflinePlaces.fold(parts[1]).split(" ").filter { it.isNotEmpty() } else emptyList()
            return parts[0].trim() to area.filter { it !in areaWords }
        }

        /** The same as `street_key` in govia-tiles/scripts/build_addresses.py. */
        fun streetKey(name: String): String {
            var key = OfflinePlaces.fold(name)
            key = key.replace(Regex("^(ql|qlo|quoc lo) ?(?=[0-9])"), "quoc lo ")
            key = key.replace(Regex("^(tl|dt|tinh lo|duong tinh) ?(?=[0-9])"), "tinh lo ")
            key = key.replace(Regex("^(duong|pho|dai lo|dl|d) (?=[^ ])"), "")
            key = key.replace(Regex("^([0-9]{1,2}) ([0-9]{1,2})$"), "$1 thang $2")
            return key.replace("cach mang thang tam", "cach mang thang 8")
        }

        /** "49/25B" -> "49/25b", as in the `h` table. */
        fun foldNumber(s: String): String =
            s.lowercase().replace("đ", "d").split("-").first().trimStart('0')
    }
}

/**
 * Finds streets, alleys and house numbers in the search files of the province packs (tables w, s, g and h; see
 * govia-tiles build_addresses.py). Port of iOS `OfflineAddresses`. Region files of earlier versions do not have them:
 * then nothing is found.
 */
object OfflineAddresses {
    class Hit(
        val place: Place,
        val km: Double,
        /** The street is called exactly what was typed, or the house number is the one typed. */
        val exact: Boolean,
    )

    private class Street(
        val file: PlaceFile, val name: String, val ward: String,
        /** The whole street (one name can have a row for every ward it crosses). */
        val whole: Long,
        val at: GeoPoint, val km: Double, val exact: Boolean,
    ) {
        val detail: String get() = listOf(ward, file.province ?: "").filter { it.isNotEmpty() }.joinToString(", ")
    }

    /** Streets and alleys by name, the nearest first; one that crosses several wards is listed once. */
    fun streets(query: AddressQuery, files: List<PlaceFile>, near: GeoPoint?): List<Hit> {
        val seen = HashSet<String>()
        return find(query, files, near).mapNotNull { s ->
            if (!seen.add("${s.file.province ?: ""}${s.whole}")) null
            else Hit(Place(s.name, s.detail, s.at.lat, s.at.lon), s.km, s.exact)
        }
    }

    /**
     * The house number on every street of that name, the nearest first. When the number is not known, the closest
     * known one (at most 20 away, on the same side of the street if possible), and the detail says so; for a street
     * farther away than one that has the number, that is left out. Nothing known: the street itself.
     */
    fun houses(query: AddressQuery, files: List<PlaceFile>, near: GeoPoint?, vietnamese: Boolean, limit: Int = 3): List<Hit> {
        val typed = query.number ?: return emptyList()
        val main = query.mainNumber ?: return emptyList()
        val number = AddressQuery.foldNumber(typed)
        var all = find(query, files, near)
        // "Trường Chinh" typed in full: not the alleys called "Ngõ 120 Trường Chinh".
        if (all.any { it.exact }) all = all.filter { it.exact }
        val seen = HashSet<String>()
        val out = ArrayList<Hit>()
        for (street in all) {
            if (!seen.add("${street.file.province ?: ""}${street.whole}")) continue
            if (seen.size > 25) break
            var bestText: String? = null
            var bestAt: GeoPoint? = null
            var bestOff = Int.MAX_VALUE
            rows(street.file.db, "SELECT n, t, lat, lon FROM h WHERE c = ?1 AND n BETWEEN ?2 AND ?3",
                listOf(street.whole, (main - 20).toLong(), (main + 20).toLong())) { row ->
                val n = row.long(0).toInt()
                val text = row.text(1)
                // Same number: 0. Same alley or building (123/45 for 123/47): 1. Else by distance, the other side last.
                val off = when {
                    text == number -> 0
                    n == main -> if (text == main.toString()) 1 else 2
                    else -> 2 + abs(n - main) + (if ((n - main) % 2 == 0) 0 else 5)
                }
                if (off < bestOff) {
                    bestText = text
                    bestAt = GeoPoint(row.long(2) / 1e5, row.long(3) / 1e5)
                    bestOff = off
                }
            }
            val at = bestAt ?: continue
            val part = all.filter { it.whole == street.whole && it.file === street.file }.minByOrNull { km(it.at, at) } ?: street
            // Number 796 of the street is only where the alley begins.
            val exact = bestOff == 0 && query.alley == null
            val shown = bestText!!.uppercase()
            val detail = if (exact) part.detail
            else if (vietnamese) "Gần số $shown · ${part.detail}" else "Near no. $shown · ${part.detail}"
            val name = listOfNotNull(query.alley, typed.uppercase(), part.name).joinToString(" ")
            out.add(Hit(Place(name, detail, at.lat, at.lon), near?.let { km(it, at) } ?: 0.0, exact))
        }
        if (out.isEmpty()) {
            return all.firstOrNull()?.let { listOf(Hit(Place(it.name, it.detail, it.at.lat, it.at.lon), it.km, false)) } ?: emptyList()
        }
        // While the street name is still being typed, a known number says more than a street close by.
        val list = if (all.none { it.exact } && out.any { it.exact }) out.filter { it.exact } else out
        val found = list.filter { it.exact }.minOfOrNull { it.km } ?: Double.POSITIVE_INFINITY
        return list.filter { it.exact || it.km < found }.sortedBy { it.km }.take(limit)
    }

    /**
     * Rows whose street name has all words typed (the last may be unfinished); if none, the first word in the name and
     * the others in the name, ward or province ("nguyen trai thanh xuan").
     */
    private fun find(query: AddressQuery, files: List<PlaceFile>, near: GeoPoint?): List<Street> {
        val words = query.street.split(" ").filter { it.isNotEmpty() }
        val first = words.firstOrNull() ?: return emptyList()
        if (query.street.length < 2) return emptyList()
        fun terms(list: List<String>) = (list.dropLast(1).map { "\"$it\"" } + "\"${list.last()}\"*").joinToString(" ")
        val inName = "{n} : (${terms(words)})"
        val matches = mutableListOf(inName)
        if (query.area.isNotEmpty()) matches.add(0, "($inName) AND (${query.area.joinToString(" ") { "\"$it\"" }})")
        if (words.size > 1) matches.add("({n} : \"$first\") AND (${terms(words.drop(1))})")
        for (match in matches) {
            val found = files.flatMap { streets(match, query.street, it, near) }
            if (found.isNotEmpty()) return found.sortedWith(compareBy<Street>({ if (it.exact) 0 else 1 }, { it.km }))
        }
        return emptyList()
    }

    private fun streets(match: String, key: String, file: PlaceFile, near: GeoPoint?): List<Street> {
        val sql = """
            SELECT s.name, w.name, s.c, s.lat, s.lon FROM g JOIN s ON s.id = g.rowid LEFT JOIN w ON w.id = s.w WHERE g MATCH ?1
            ORDER BY (s.lat - ?2) * (s.lat - ?2) + (s.lon - ?3) * (s.lon - ?3) LIMIT 150
        """
        val out = ArrayList<Street>()
        rows(file.db, sql, listOf(match, near?.lat ?: 16.0, near?.lon ?: 107.0)) { row ->
            val name = row.text(0)
            val at = GeoPoint(row.double(3), row.double(4))
            out.add(Street(file, name, row.text(1), row.long(2), at, near?.let { km(it, at) } ?: 0.0, AddressQuery.streetKey(name) == key))
        }
        return out
    }

    /** Like iOS: a file without these tables (or a bad query) finds nothing. */
    internal fun rows(db: PlaceDb, sql: String, args: List<Any>, each: (PlaceDb.Row) -> Unit) {
        try {
            db.rows(sql, args, each)
        } catch (e: Exception) {
            // nothing found
        }
    }

    internal fun km(a: GeoPoint, b: GeoPoint): Double {
        val dy = (a.lat - b.lat) * 111.3
        val dx = (a.lon - b.lon) * 111.3 * cos(Math.toRadians(a.lat))
        return sqrt(dx * dx + dy * dy)
    }
}
