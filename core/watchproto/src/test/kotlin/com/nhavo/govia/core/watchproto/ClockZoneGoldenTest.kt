package com.nhavo.govia.core.watchproto

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/** Compares [ClockZone] with the unmodified iOS `ClockZone` (d02126e) run by `tools/ios-golden/clock`. */
class ClockZoneGoldenTest {
    private fun b(d: Double): String = java.lang.Double.doubleToRawLongBits(d).toULong().toString(16)

    private fun kotlinLines(): List<String> {
        val out = ArrayList<String>()
        for (shape in listOf(WatchConfig.FaceShape.RECTANGLE, WatchConfig.FaceShape.ROUND)) {
            val d = ClockZone.defaultPoint(shape)
            out += "== ${shape.name.lowercase()} default ${b(d.x)} ${b(d.y)}"
            for (i in 0..20) for (j in 0..20) {
                val c = ClockZone.clamp(Frac(i / 20.0, j / 20.0), shape)
                out += "$i $j ${b(c.x)} ${b(c.y)}"
            }
            for (x in 200..466 step 13) {
                val sb = StringBuilder("fits x=$x")
                for (y in 0..480 step 16) sb.append(if (ClockZone.fits(x.toDouble(), y.toDouble(), shape)) "1" else "0")
                out += sb.toString()
            }
        }
        return out
    }

    @Test
    fun matchesIosClockZone() {
        val expected = (javaClass.classLoader.getResource("golden/ios-clockzone-d02126e.txt")?.readText() ?: fail("missing golden"))
            .replace("\r\n", "\n").trimEnd('\n').split('\n')
        val actual = kotlinLines()
        for (i in 0 until minOf(expected.size, actual.size)) assertEquals(expected[i], actual[i], "line ${i + 1}")
        assertEquals(expected.size, actual.size, "line count")
    }
}
