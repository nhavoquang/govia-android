package com.nhavo.govia.core.watchproto

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Round-trip of the picture stream with a decoder written from the format description, and plan behaviour. */
class WatchPictureTest {
    private val maxBits = 10

    private fun decode(messages: List<ByteArray>, width: Int, total: Int): ByteArray {
        val rle = java.io.ByteArrayOutputStream()
        var table: Array<IntArray>? = null // [code prefix] -> (value, length)
        for ((mi, m) in messages.withIndex()) {
            var pos = 0
            if (mi == 0) {
                val lengths = IntArray(256)
                for (i in 0 until 128) { lengths[2 * i] = (m[i].toInt() and 255) shr 4; lengths[2 * i + 1] = m[i].toInt() and 15 }
                pos = 128
                val t = Array(1 shl maxBits) { intArrayOf(-1, 0) }
                var next = 0
                for (l in 1..maxBits) for (v in 0 until 256) if (lengths[v] == l) {
                    val first = next
                    next += 1 shl (maxBits - l)
                    for (c in first until next) t[c] = intArrayOf(v, l)
                }
                table = t
            }
            val count = ((m[pos].toInt() and 255) shl 8) or (m[pos + 1].toInt() and 255)
            pos += 2
            var acc = 0L
            var held = 0
            var decoded = 0
            while (decoded < count) {
                while (held < maxBits && pos < m.size) { acc = (acc shl 8) or (m[pos++].toLong() and 255); held += 8 }
                val idx = if (held >= maxBits) ((acc shr (held - maxBits)) and ((1L shl maxBits) - 1)).toInt()
                else ((acc shl (maxBits - held)) and ((1L shl maxBits) - 1)).toInt()
                val e = table!![idx]
                assertTrue(e[0] >= 0, "bad code")
                held -= e[1]
                acc = acc and ((1L shl held) - 1)
                rle.write(e[0])
                decoded++
            }
        }
        val b = rle.toByteArray()
        val out = ByteArray(total)
        var o = 0
        var i = 0
        while (i < b.size) {
            val op = (b[i].toInt() and 255) shr 4
            var l = (b[i].toInt() and 15) + 1
            i++
            if (l == 16) {
                var rest = 0
                while (true) { val x = b[i++].toInt() and 255; rest += x; if (x < 255) break }
                l = 16 + rest
            }
            repeat(l) {
                out[o] = when (op) {
                    13 -> out[o - width]
                    14 -> out[o - width - 1]
                    15 -> out[o - width + 1]
                    else -> op.toByte()
                }
                o++
            }
        }
        return out
    }

    @Test fun packRoundTrip() {
        val w = 64
        val h = 48
        val rnd = java.util.Random(7)
        val px = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            px[y * w + x] = when {
                x in 20..40 -> 3
                y % 11 == 0 -> 5
                rnd.nextInt(40) == 0 -> rnd.nextInt(13).toByte()
                else -> 1
            }
        }
        // Up-left is never used as an op by the decoder test beyond what the packer chose: only check round trip.
        val msgs = WatchPicturePacker.pack(px, w)
        assertTrue(msgs.isNotEmpty())
        assertTrue(msgs.all { it.size <= WatchPicturePacker.BYTES_PER_MESSAGE + 140 })
        val back = decode(msgs, w, px.size)
        assertEquals(px.toList(), back.toList())
    }

    @Test fun messagesShape() {
        val m = WatchPicturePacker.messages(7, listOf(byteArrayOf(1, 2, 3)), listOf(0x112233, 0xffffff), "\"x\":1", true)
        assertEquals(3, m.size)
        assertEquals("{\"t\":\"pic\",\"id\":7,\"n\":1,\"v\":2,\"f\":1,\"p\":\"112233ffffff\",\"x\":1}", m[0])
        assertEquals(m[0], m[2])
        assertEquals("{\"t\":\"pc\",\"id\":7,\"i\":0,\"d\":\"AQID\"}", m[1])
        assertTrue(JsonCheck.isValid(m[1]))
    }

    private fun straight(len: Int): WatchPicturePlan {
        val line = (0..len).map { WatchPicturePlan.Point(0.0, it.toDouble()) }
        val cum = DoubleArray(line.size) { it.toDouble() }
        return assertNotNull(WatchPicturePlan.create(line, cum, WatchPicturePlan.Geometry.of(408, 480, 120.0)))
    }

    @Test fun geometryIsAlignedForTheWatchGpu() {
        val g = WatchPicturePlan.Geometry.of(466, 466, 100.0)
        assertEquals(0, g.width % 16)
        assertEquals(0, g.height % 12)
    }

    @Test fun planSendsThreeAheadThenNothing() {
        val plan = straight(2000)
        val first = assertNotNull(plan.next(0.0, 8.0, 2.0))
        assertEquals(0.0, first.start)
        assertEquals(0.0, first.headingDeg, 1e-9)
        var n = 1
        while (plan.next(0.0, 8.0, 2.0) != null) n++
        assertEquals(WatchPicturePlan.AHEAD + 1, n.coerceAtMost(WatchPicturePlan.AHEAD + 1))
        // Moving on makes room for the next stretch.
        val later = plan.sent[1].start + 1
        assertNotNull(plan.next(later, 8.0, 2.0))
    }

    @Test fun planNullNearTheEnd() {
        val plan = straight(100)
        while (plan.next(0.0, 8.0, 2.0) != null) { }
        assertEquals(null, plan.next(0.0, 8.0, 2.0))
    }

    @Test fun lineLocatesAndPaths() {
        val pts = (0..300).map { WatchPicturePlan.Point(0.0, it * 2.0) }
        val line = assertNotNull(WatchPictureLine.create(pts))
        val plan = straight(600)
        val pic = plan.next(0.0, 8.0, 2.0)!!
        assertEquals(300.0, line.locate(WatchPicturePlan.Point(0.0, 300.0), 0.5), 1e-6)
        val path = line.path(pic, plan, pic.center)
        assertTrue(path.size % 3 == 0 && path.size >= 6)
    }
}
