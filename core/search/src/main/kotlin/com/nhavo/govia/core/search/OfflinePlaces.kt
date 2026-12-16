package com.nhavo.govia.core.search

import com.nhavo.govia.core.model.Place
import java.text.Normalizer

/**
 * The offline place search (port of iOS `OfflinePlaces`, govia-ios 3481bee). The place files (one in each province
 * pack, or `places-<region>.sqlite` of earlier versions; Overture Maps places built in govia-tiles) hold a table `p`
 * and a contentless FTS5 table `f(n, a)` with the folded name and address; files of province packs also have streets,
 * alleys and house numbers ([OfflineAddresses]). The app opens the files ([PlaceDb]).
 */
object OfflinePlaces {
    /**
     * Places whose name (or, when that finds too few, name or street address) holds every word typed; the last word
     * may be unfinished. Nearest and most certain first; streets and house numbers of that name with them.
     * `guesses = false` leaves out streets and house numbers that are only close to the one typed.
     */
    fun search(
        files: List<PlaceFile>, text: String, near: GeoPoint?, limit: Int = 8, guesses: Boolean = true, vietnamese: Boolean = true,
    ): List<Place> {
        val words = fold(text).split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty() || words.joinToString("").length < 2 || files.isEmpty()) return emptyList()
        val terms = terms(text) ?: return emptyList()
        val out = ArrayList<Place>()
        val seen = HashSet<String>()
        fun key(p: Place) = "${p.name}|${p.lat}|${p.lon}"
        // What is called exactly that comes first, also when it is farther away than names that contain it.
        val exact = files.flatMap { named(words, it.db, near) }.sortedBy { it.first }.take(2)
        for ((_, place) in exact) if (seen.add(key(place))) out.add(place)
        for (match in matches(terms)) {
            if (out.size >= limit) break
            val found = files.flatMap { query(it.db, match, near, limit) }.sortedBy { it.first }
            // A region map and a province pack can hold the same place.
            for ((_, place) in found) if (seen.add(key(place))) out.add(place)
        }
        return combine(text, out, files, near, limit, guesses, vietnamese)
    }

    /**
     * House numbers first when one was typed. Otherwise places first, after at most two streets called exactly what
     * was typed; one place in the list is kept for a street.
     */
    private fun combine(
        text: String, places: List<Place>, files: List<PlaceFile>, near: GeoPoint?, limit: Int, guesses: Boolean, vietnamese: Boolean,
    ): List<Place> {
        val streets = if (guesses) OfflineAddresses.streets(AddressQuery.streetOnly(text), files, near) else emptyList()
        val exact = streets.filter { it.exact }.take(2).map { it.place }
        // "2 tháng 9" and "Hẻm 796 Sư Vạn Hạnh" are streets themselves, not a number on one.
        val houses = if (exact.isEmpty()) AddressQuery.withNumber(text)?.let { OfflineAddresses.houses(it, files, near, vietnamese) } ?: emptyList()
        else emptyList()
        val others = streets.filter { !it.exact }.map { it.place }
        val first = houses.filter { guesses || it.exact }.map { it.place } + exact
        val kept = if (first.isEmpty() && others.isNotEmpty()) 1 else 0
        val room = maxOf(0, limit - first.size - kept)
        return (first + places.take(room) + others + places.drop(room)).take(limit)
    }

    /** Places, wards and communes whose whole name is what was typed ("Hội An" is also "Phường Hội An"). */
    private fun named(words: List<String>, db: PlaceDb, near: GeoPoint?): List<Pair<Double, Place>> {
        val key = words.joinToString(" ")
        val match = "{n} : \"$key\""
        val wards = query(db, match, near, 5, filter = "AND p.cat = 'ward'")
            .filter { fold(it.second.name.split(" ", limit = 2).last()) == key || fold(it.second.name) == key }
        // Shortest names first: the exact ones are among them.
        val places = query(db, match, near, 5, order = "length(p.name), score").filter { fold(it.second.name) == key }
        return wards + places
    }

    /** Score (squared distance, east-west shrunk by the latitude, made larger for less certain places) and place. */
    private fun query(
        db: PlaceDb, match: String, near: GeoPoint?, limit: Int, filter: String = "", order: String = "score",
    ): List<Pair<Double, Place>> {
        val sql = """
            SELECT ((p.lat - ?2) * (p.lat - ?2) + ((p.lon - ?3) * ?4) * ((p.lon - ?3) * ?4)) * (1.6 - p.conf) * (1.6 - p.conf) AS score,
                   p.name, p.addr, p.lat, p.lon FROM f JOIN p ON p.id = f.rowid WHERE f MATCH ?1 $filter
            ORDER BY $order LIMIT ?5
        """
        val lat = near?.lat ?: 16.0
        val out = ArrayList<Pair<Double, Place>>()
        OfflineAddresses.rows(db, sql, listOf(match, lat, near?.lon ?: 107.0, kotlin.math.cos(Math.toRadians(lat)), limit.toLong())) { row ->
            out.add(row.double(0) to Place(row.text(1), row.text(2), row.double(3), row.double(4)))
        }
        return out
    }

    /** Lower case without Vietnamese accents, words split by anything else: the same as `fold` in build_places.py. */
    fun fold(s: String): String {
        val decomposed = Normalizer.normalize(s.lowercase().replace("đ", "d"), Normalizer.Form.NFD)
        val out = StringBuilder()
        var i = 0
        while (i < decomposed.length) {
            val cp = decomposed.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.getType(cp) == Character.NON_SPACING_MARK.toInt()) continue
            if (Character.isLetterOrDigit(cp) || cp == '_'.code) {
                out.appendCodePoint(cp)
            } else if (out.isNotEmpty() && out.last() != ' ') {
                out.append(' ')
            }
        }
        return out.toString().trim()
    }

    /** FTS5 words of what was typed (the last one may be unfinished), or null when it is too short to search. */
    fun terms(text: String): String? {
        val words = fold(text).split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty() || words.joinToString("").length < 2) return null
        return (words.dropLast(1).map { "\"$it\"" } + "\"${words.last()}\"*").joinToString(" ")
    }

    /** The MATCH expressions to try in order: name only, then name or address. */
    fun matches(terms: String): List<String> = listOf("{n} : ($terms)", terms)

    /**
     * Joins place lists, taking one from each in turn so a long list does not push the others out, and dropping a
     * place already listed under the same name within 150 m.
     */
    fun merge(lists: List<List<Place>>, limit: Int = 10): List<Place> {
        val out = ArrayList<Place>()
        val inTurn = (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
        for (place in inTurn) {
            val key = fold(place.name)
            val here = GeoPoint(place.lat, place.lon)
            val dup = out.any { o -> fold(o.name) == key && GeoPoint(o.lat, o.lon).distanceKm(here) < 0.15 }
            if (!dup) out.add(place)
            if (out.size == limit) break
        }
        return out
    }
}
