package com.nhavo.govia.core.watchproto

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.BreakIterator
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.floor

/*
 * Helpers that reproduce Swift/Foundation behaviour byte for byte, so the Kotlin packer writes
 * exactly what the iOS app writes (the watch crashes on malformed JSON).
 */

/** Swift `x.rounded()`: half away from zero (Kotlin's `round` is half-even, `Math.round` half-up). */
internal fun Double.swiftRounded(): Double {
    val a = abs(this)
    val f = floor(a)
    val r = if (a - f >= 0.5) f + 1 else f
    return if (this < 0) -r else r
}

/** Swift `Int(x.rounded())`. */
internal fun Double.roundInt(): Int = swiftRounded().toInt()

/** Swift `String(format: "%.Nf", d)`: rounds the exact binary value, ties to even, like printf. */
internal fun fixed(d: Double, decimals: Int): String {
    val s = BigDecimal(d).setScale(decimals, RoundingMode.HALF_EVEN).toPlainString()
    val negativeZero = (d < 0 || (d == 0.0 && 1.0 / d < 0)) && !s.startsWith("-")
    return if (negativeZero) "-$s" else s
}

/** Swift `JSONEncoder().encode(s)` for a String: escapes `/` as `\/`, control characters as `\u00xx`. */
internal fun json(s: String): String {
    val sb = StringBuilder(s.length + 2)
    sb.append('"')
    for (c in s) {
        when (c) {
            '"' -> sb.append("\\\"")
            '\\' -> sb.append("\\\\")
            '/' -> sb.append("\\/")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            '\b' -> sb.append("\\b")
            '\u000C' -> sb.append("\\f")
            else -> if (c < ' ') sb.append("\\u").append(c.code.toString(16).padStart(4, '0')) else sb.append(c)
        }
    }
    sb.append('"')
    return sb.toString()
}

/** Swift `s.count` (user-perceived characters). */
internal fun graphemeCount(s: String): Int {
    val it = BreakIterator.getCharacterInstance()
    it.setText(s)
    var n = 0
    while (it.next() != BreakIterator.DONE) n++
    return n
}

/** Swift `String(s.prefix(n))`: the first `n` user-perceived characters. */
internal fun prefixGraphemes(s: String, n: Int): String {
    if (n <= 0) return ""
    val it = BreakIterator.getCharacterInstance()
    it.setText(s)
    var end = 0
    for (i in 0 until n) {
        val next = it.next()
        if (next == BreakIterator.DONE) return s
        end = next
    }
    return s.substring(0, end)
}

/** Swift `String(s.dropFirst(n))` in user-perceived characters. */
internal fun dropGraphemes(s: String, n: Int): String {
    val head = prefixGraphemes(s, n)
    return s.substring(head.length)
}

/** Swift `trimmingCharacters(in: .whitespacesAndNewlines)`. */
internal fun trimWhitespaceAndNewlines(s: String): String = s.trim { it.isWhitespace() || Character.isSpaceChar(it) }

/** Swift `trimmingCharacters(in: .whitespaces)` (spaces and tabs, not newlines). */
internal fun trimWhitespace(s: String): String =
    s.trim { it == '\t' || Character.getType(it) == Character.SPACE_SEPARATOR.toInt() }

/** Swift `folding(options: [.diacriticInsensitive])`: drops combining marks. */
internal fun foldDiacritics(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").let {
        Normalizer.normalize(it, Normalizer.Form.NFC)
    }
