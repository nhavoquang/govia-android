package com.nhavo.govia.core.nav

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.floor

/** Vietnamese or English text, like iOS `L(vi, en)`; the app passes its language. */
internal fun pick(vi: Boolean, viText: String, enText: String) = if (vi) viText else enText

/** Swift `x.rounded()`: half away from zero. */
internal fun Double.swiftRounded(): Double {
    val a = abs(this)
    val f = floor(a)
    val r = if (a - f >= 0.5) f + 1 else f
    return if (this < 0) -r else r
}

/** Swift `Int(x.rounded())`. */
internal fun Double.roundInt(): Int = swiftRounded().toInt()

/** Swift `String(format: "%.Nf", d)`: exact binary value, ties to even, keeps the sign of -0. */
internal fun fixed(d: Double, decimals: Int): String {
    val s = BigDecimal(d).setScale(decimals, RoundingMode.HALF_EVEN).toPlainString()
    val negative = d < 0 || (d == 0.0 && 1.0 / d < 0)
    return if (negative && !s.startsWith("-")) "-$s" else s
}

/** Swift `String.prefix(1).uppercased() + dropFirst()` for the short action texts used here. */
internal fun capitalizedFirst(text: String): String {
    if (text.isEmpty()) return text
    val end = text.offsetByCodePoints(0, 1)
    return text.substring(0, end).uppercase() + text.substring(end)
}

/** Distance and duration texts of the phone app (port of iOS `NavModel.distanceText` / `durationText`). */
object NavText {
    fun distance(meters: Double): String {
        if (meters < 1000) return "${(meters / 10).roundInt() * 10} m"
        return fixed(meters / 1000, 1).replace(".", ",") + " km"
    }

    fun duration(seconds: Double, vietnamese: Boolean): String {
        val minutes = maxOf(1, (seconds / 60).roundInt())
        if (minutes < 60) return pick(vietnamese, "$minutes phút", "$minutes min")
        return pick(vietnamese, "${minutes / 60} giờ ${minutes % 60} phút", "${minutes / 60} h ${minutes % 60} min")
    }
}
