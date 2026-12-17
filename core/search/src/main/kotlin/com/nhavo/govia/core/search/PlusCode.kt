package com.nhavo.govia.core.search

import kotlin.math.pow

/**
 * Google Plus Codes (Open Location Code), decoded offline (port of iOS `PlusCode`).
 *
 * Full code: "7P89W3FH+5R" -> a point. Short code: "W3FH+5R Gio Linh, Quang Tri" drops the first
 * 4 characters, so it needs a nearby reference point (the town after it, or where you are).
 */
object PlusCode {
    private const val ALPHABET = "23456789CFGHJMPQRVWX"
    /** Degrees per digit of the first 10 characters (lat/lng pairs). */
    private val pairResolutions = doubleArrayOf(20.0, 1.0, 0.05, 0.0025, 0.000125)
    private val findRe =
        Regex("""(?<![0-9A-Za-z+])([23456789CFGHJMPQRVWXcfghjmpqrvwx]{4,8}\+[23456789CFGHJMPQRVWXcfghjmpqrvwx]{2,7})(?![0-9A-Za-z+])""")

    /** A code found in the text, and the words after it (usually the town). */
    data class Found(val code: String, val locality: String?) {
        val isFull: Boolean get() = code.indexOf('+') == 8
    }

    /** First Plus Code in the text, e.g. "W3FH+5R Gio Linh, Quang Tri" or "7P89W3FH+5R". */
    fun find(text: String): Found? {
        for (m in findRe.findAll(text)) {
            val code = m.groupValues[1].uppercase()
            if (!isValid(code)) continue
            // Words after the code on the same line: "Gio Linh, Quang Tri".
            val rest = text.substring(m.range.last + 1).substringBefore('\n').trim { it.isWhitespace() || it == ',' }
            return Found(code, rest.ifEmpty { null })
        }
        return null
    }

    fun isValid(code: String): Boolean {
        val sep = code.indexOf('+')
        if (sep < 2 || sep > 8 || sep % 2 != 0 || code.lastIndexOf('+') != sep) return false
        val after = code.length - sep - 1
        if (after == 1) return false
        if (code.withIndex().any { (i, c) -> i != sep && c !in ALPHABET }) return false
        if (sep == 8) {
            // Full code: the first two characters must stay within ±90° / ±180°.
            if (ALPHABET.indexOf(code[0]) >= 9 || ALPHABET.indexOf(code[1]) >= 18) return false
        } else if (after < 2) {
            return false
        }
        return true
    }

    /** Centre of a full code. */
    fun decode(code: String): GeoPoint? {
        if (!isValid(code) || code.indexOf('+') != 8) return null
        val digits = code.replace("+", "").map { ALPHABET.indexOf(it) }
        var lat = -90.0
        var lng = -180.0
        var latRes = 20.0
        var lngRes = 20.0
        for ((i, d) in digits.take(10).withIndex()) {
            val res = pairResolutions[i / 2]
            if (i % 2 == 0) { lat += d * res; latRes = res } else { lng += d * res; lngRes = res }
        }
        // Characters after the 10th refine a 4 x 5 grid.
        for (d in digits.drop(10).take(5)) {
            latRes /= 5
            lngRes /= 4
            lat += (d / 4) * latRes
            lng += (d % 4) * lngRes
        }
        return GeoPoint(minOf(lat + latRes / 2, 90.0), minOf(lng + lngRes / 2, 180.0))
    }

    /** Short code + nearby point -> the nearest matching place (Open Location Code "recoverNearest"). */
    fun recover(code: String, near: GeoPoint): GeoPoint? {
        if (!isValid(code)) return null
        val sep = code.indexOf('+')
        if (sep == 8) return decode(code)
        val missing = 8 - sep
        val refLat = near.lat.coerceIn(-90.0, 90.0)
        val refLng = ((near.lon + 180) % 360 + 360) % 360 - 180
        val center = decode(encodePrefix(refLat, refLng).take(missing) + code) ?: return null
        // The code repeats every `resolution` degrees: take the copy closest to the reference.
        val resolution = 20.0.pow(2 - missing / 2)
        val half = resolution / 2
        var lat = center.lat
        var lng = center.lon
        if (refLat + half < lat && lat - resolution >= -90) lat -= resolution
        else if (refLat - half > lat && lat + resolution <= 90) lat += resolution
        if (refLng + half < lng) lng -= resolution
        else if (refLng - half > lng) lng += resolution
        return GeoPoint(lat, lng)
    }

    /** First 8 characters of the full code for a point. */
    private fun encodePrefix(lat: Double, lng: Double): String {
        var la = minOf(lat + 90, 179.999999)
        var lo = minOf(lng + 180, 359.999999)
        val out = StringBuilder()
        for (res in pairResolutions.take(4)) {
            val dl = (la / res).toInt().coerceIn(0, 19)
            val dg = (lo / res).toInt().coerceIn(0, 19)
            la -= dl * res
            lo -= dg * res
            out.append(ALPHABET[dl]).append(ALPHABET[dg])
        }
        return out.toString()
    }
}
