package com.nhavo.govia.core.search

import com.nhavo.govia.core.model.Place
import java.text.Normalizer

/**
 * Logic of the offline place search (port of the pure parts of iOS `OfflinePlaces`). The place files
 * (`places-<region>.sqlite`, Overture Maps places built in govia-tiles) hold a table `p` and a contentless FTS5
 * table `f(n, a)` with the folded name and address; reading them is done by the app (SQLite).
 */
object OfflinePlaces {
    /** Squared distance (east-west shrunk by latitude), made larger for less certain places (`conf`). */
    const val SQL = """
        SELECT p.id, p.name, p.addr, p.lat, p.lon FROM f JOIN p ON p.id = f.rowid WHERE f MATCH ?1
        ORDER BY ((p.lat - ?2) * (p.lat - ?2) + ((p.lon - ?3) * ?4) * ((p.lon - ?3) * ?4)) * (1.6 - p.conf) * (1.6 - p.conf)
        LIMIT ?5
    """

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

    /** Joins place lists, dropping a place already listed under the same name within 150 m. */
    fun merge(lists: List<List<Place>>, limit: Int = 10): List<Place> {
        val out = ArrayList<Place>()
        for (place in lists.flatten()) {
            val key = fold(place.name)
            val here = GeoPoint(place.lat, place.lon)
            val dup = out.any { o -> fold(o.name) == key && GeoPoint(o.lat, o.lon).distanceKm(here) < 0.15 }
            if (!dup) out.add(place)
            if (out.size == limit) break
        }
        return out
    }
}
