package com.nhavo.govia.core.routing

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.MapPlace
import com.nhavo.govia.core.model.RoadLine
import com.nhavo.govia.core.model.WaterArea
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
import kotlin.math.atan
import kotlin.math.sinh

/** Features of one OpenFreeMap vector tile (port of iOS `TileDecoded`). */
data class TileDecoded(
    val namedRoads: MutableList<RoadLine> = mutableListOf(),
    val unnamedRoads: MutableList<RoadLine> = mutableListOf(),
    val water: MutableList<WaterArea> = mutableListOf(),
    val green: MutableList<WaterArea> = mutableListOf(),
    val places: MutableList<MapPlace> = mutableListOf(),
    val waterways: MutableList<RoadLine> = mutableListOf(),
    val railways: MutableList<RoadLine> = mutableListOf(),
)

/**
 * Minimal Mapbox Vector Tile (protobuf) reader for the layers the watch map needs
 * (port of `RoadsService.decodeMVTTile` and helpers in govia-ios d02126e). Malformed input never throws:
 * decoding just stops and returns what was read.
 */
object MvtTile {
    private val WANTED = setOf("transportation", "transportation_name", "water", "waterway", "park", "landuse", "landcover", "place", "poi")
    private val WATERWAYS = setOf("river", "canal", "stream", "drain")
    private val GREEN = setOf("park", "garden", "pitch", "grass", "wood", "forest", "cemetery", "stadium", "playground")

    fun tileRoadClass(cls: String): Int? = when (cls) {
        "motorway", "trunk", "primary" -> 3
        "secondary", "tertiary" -> 2
        "minor", "street", "street_limited", "residential", "unclassified", "living_street" -> 1
        "service" -> 0
        else -> null
    }

    /** Un-gzips tiles that came compressed; anything else is returned as it is. */
    fun gunzipIfNeeded(data: ByteArray): ByteArray {
        if (data.size < 18 || data[0] != 0x1F.toByte() || data[1] != 0x8B.toByte()) return data
        return runCatching { GZIPInputStream(ByteArrayInputStream(data)).use { it.readBytes() } }.getOrDefault(data)
    }

    private class Reader(val b: ByteArray) {
        var i = 0
        fun varint(): Long? {
            var result = 0L
            var shift = 0
            while (i < b.size && shift < 64) {
                val v = b[i++].toInt() and 0xFF
                result = result or ((v and 0x7F).toLong() shl shift)
                if (v and 0x80 == 0) return result
                shift += 7
            }
            return null
        }
        fun skip(wire: Int): Boolean = when (wire) {
            0 -> varint() != null
            1 -> if (i + 8 <= b.size) { i += 8; true } else false
            2 -> { val len = varint(); if (len != null && i + len <= b.size) { i += len.toInt(); true } else false }
            5 -> if (i + 4 <= b.size) { i += 4; true } else false
            else -> false
        }
    }

    private fun unzigzag(n: Long): Int {
        val v = n.toInt()
        return (v ushr 1) xor -(v and 1)
    }

    fun decode(data: ByteArray, zoom: Int, tx: Int, ty: Int): TileDecoded {
        val out = TileDecoded()
        val n = (1 shl zoom).toDouble()
        val r = Reader(data)
        while (r.i < r.b.size) {
            val tag = r.varint() ?: break
            val wire = (tag and 7).toInt()
            val field = (tag shr 3).toInt()
            if (field == 3 && wire == 2) {
                val len = r.varint() ?: break
                if (r.i + len > r.b.size) break
                val end = r.i + len.toInt()
                parseLayer(r.b, r.i, end, zoom, tx, ty, n, out)
                r.i = end
            } else if (!r.skip(wire)) break
        }
        return out
    }

    private fun parseLayer(b: ByteArray, start: Int, end: Int, zoom: Int, tx: Int, ty: Int, n: Double, out: TileDecoded) {
        val r = Reader(b).also { it.i = start }
        var layerName = ""
        var extent = 4096.0
        val keys = ArrayList<String>()
        val values = ArrayList<String>()
        val features = ArrayList<IntArray>()
        while (r.i < end) {
            val tag = r.varint() ?: return
            val wire = (tag and 7).toInt()
            val field = (tag shr 3).toInt()
            if (wire == 0) {
                val v = r.varint() ?: return
                if (field == 5 && v > 0) extent = v.toDouble()
            } else if (wire == 2) {
                val len = r.varint() ?: return
                if (r.i + len > end) return
                val s = r.i
                val e = r.i + len.toInt()
                r.i = e
                when (field) {
                    1 -> {
                        layerName = String(b, s, e - s, Charsets.UTF_8)
                        if (layerName !in WANTED && s > start) return
                    }
                    2 -> features.add(intArrayOf(s, e))
                    3 -> keys.add(String(b, s, e - s, Charsets.UTF_8))
                    4 -> values.add(parseValue(b, s, e))
                }
            } else if (!r.skip(wire)) return
        }
        if (layerName !in WANTED) return

        fun toCoord(px: Int, py: Int): LatLon {
            val lon = (tx + px / extent) / n * 360.0 - 180.0
            val yNorm = Math.PI * (1.0 - 2.0 * (ty + py / extent) / n)
            return LatLon(atan(sinh(yNorm)) * 180.0 / Math.PI, lon)
        }

        for ((fs, fe) in features.map { it[0] to it[1] }) {
            val fr = Reader(b).also { it.i = fs }
            var gType = 0
            val tagPairs = ArrayList<Int>()
            val geom = ArrayList<Long>()
            while (fr.i < fe) {
                val ft = fr.varint() ?: break
                val fw = (ft and 7).toInt()
                val ff = (ft shr 3).toInt()
                if (fw == 0) {
                    val fv = fr.varint() ?: break
                    if (ff == 3) gType = fv.toInt()
                } else if (fw == 2) {
                    val fl = fr.varint() ?: break
                    if (fr.i + fl > fe) break
                    val pEnd = fr.i + fl.toInt()
                    if (ff == 2) {
                        while (fr.i < pEnd) tagPairs.add((fr.varint() ?: break).toInt())
                        fr.i = pEnd
                    } else if (ff == 4) {
                        while (fr.i < pEnd) geom.add(fr.varint() ?: break)
                        fr.i = pEnd
                    } else fr.i = pEnd
                } else if (!fr.skip(fw)) break
            }
            val tags = HashMap<String, String>()
            var ti = 0
            while (ti + 1 < tagPairs.size) {
                val ki = tagPairs[ti]
                val vi = tagPairs[ti + 1]
                if (ki in keys.indices && vi in values.indices) tags[keys[ki]] = values[vi]
                ti += 2
            }
            fun name() = (tags["name:vi"] ?: tags["name"] ?: "").trim()

            when (layerName) {
                "transportation_name" -> {
                    val cls = (if (gType == 2) tileRoadClass(tags["class"] ?: "") else null) ?: continue
                    val nm = name()
                    if (nm.isEmpty()) continue
                    for (line in decodeLines(geom)) if (line.size >= 2) out.namedRoads.add(RoadLine(cls, nm, line.map { toCoord(it.first, it.second) }))
                }
                "transportation" -> {
                    if (gType != 2) continue
                    val tCls = tags["class"] ?: ""
                    if (tCls == "rail") {
                        for (line in decodeLines(geom)) if (line.size >= 2) out.railways.add(RoadLine(0, null, line.map { toCoord(it.first, it.second) }))
                        continue
                    }
                    val cls = tileRoadClass(tCls) ?: continue
                    if (tags["brunnel"] == "tunnel" && cls == 0) continue
                    val raw = name()
                    for (line in decodeLines(geom)) {
                        if (line.size < 2) continue
                        val coords = line.map { toCoord(it.first, it.second) }
                        if (raw.isNotEmpty()) out.namedRoads.add(RoadLine(cls, raw, coords)) else out.unnamedRoads.add(RoadLine(cls, null, coords))
                    }
                }
                "water" -> if (gType == 3) for (ring in decodeExteriorRings(geom)) if (ring.size >= 3) out.water.add(WaterArea(ring.map { toCoord(it.first, it.second) }))
                "waterway" -> {
                    if (gType != 2) continue
                    val wCls = tags["class"] ?: ""
                    if (wCls !in WATERWAYS) continue
                    val majorW = if (wCls == "river" || wCls == "canal") 1 else 0
                    for (line in decodeLines(geom)) if (line.size >= 2) out.waterways.add(RoadLine(majorW, null, line.map { toCoord(it.first, it.second) }))
                }
                "park" -> if (gType == 3) for (ring in decodeExteriorRings(geom)) if (ring.size >= 3) out.green.add(WaterArea(ring.map { toCoord(it.first, it.second) }))
                "landuse", "landcover" -> {
                    if (gType != 3 || (tags["class"] ?: "") !in GREEN) continue
                    for (ring in decodeExteriorRings(geom)) if (ring.size >= 3) out.green.add(WaterArea(ring.map { toCoord(it.first, it.second) }))
                }
                "place" -> {
                    if (gType != 1 || (tags["class"] ?: "") !in setOf("suburb", "quarter", "neighbourhood")) continue
                    val nm = name()
                    val pt = firstPoint(geom) ?: continue
                    if (nm.isNotEmpty()) out.places.add(MapPlace("a", nm, toCoord(pt.first, pt.second)))
                }
                "poi" -> {
                    if (gType != 1) continue
                    val kind = when (tags["class"] ?: "") {
                        "hospital" -> "h"
                        "fuel" -> "f"
                        "school", "college" -> "s"
                        "grocery", "marketplace" -> "m"
                        "park", "garden" -> "p"
                        "attraction", "museum" -> "l"
                        else -> continue
                    }
                    val nm = name()
                    val pt = firstPoint(geom) ?: continue
                    if (nm.isNotEmpty()) out.places.add(MapPlace(kind, nm, toCoord(pt.first, pt.second)))
                }
            }
        }
    }

    private fun parseValue(b: ByteArray, start: Int, end: Int): String {
        val r = Reader(b).also { it.i = start }
        while (r.i < end) {
            val tag = r.varint() ?: break
            val w = (tag and 7).toInt()
            val f = (tag shr 3).toInt()
            if (w == 2) {
                val len = r.varint() ?: break
                if (r.i + len > end) break
                val s = String(b, r.i, len.toInt(), Charsets.UTF_8)
                r.i += len.toInt()
                if (f == 1) return s
            } else if (w == 0) {
                val v = r.varint() ?: break
                if (f == 4 || f == 5) return v.toString()
            } else if (!r.skip(w)) break
        }
        return ""
    }

    private fun firstPoint(cmds: List<Long>): Pair<Int, Int>? {
        if (cmds.size < 3) return null
        val cmd = (cmds[0] and 7).toInt()
        val count = (cmds[0] shr 3).toInt()
        if (cmd != 1 || count < 1) return null
        return unzigzag(cmds[1]) to unzigzag(cmds[2])
    }

    fun decodeLines(cmds: List<Long>): List<List<Pair<Int, Int>>> {
        val lines = ArrayList<List<Pair<Int, Int>>>()
        var cur = ArrayList<Pair<Int, Int>>()
        var x = 0
        var y = 0
        var i = 0
        while (i < cmds.size) {
            val hdr = cmds[i++]
            val cmd = (hdr and 7).toInt()
            val count = (hdr shr 3).toInt()
            if (cmd == 1) {
                if (cur.size >= 2) lines.add(cur)
                cur = ArrayList()
                repeat(count) {
                    if (i + 1 >= cmds.size) return lines
                    x += unzigzag(cmds[i]); y += unzigzag(cmds[i + 1]); i += 2
                    cur = arrayListOf(x to y)
                }
            } else if (cmd == 2) {
                for (k in 0 until count) {
                    if (i + 1 >= cmds.size) break
                    x += unzigzag(cmds[i]); y += unzigzag(cmds[i + 1]); i += 2
                    cur.add(x to y)
                }
            } else if (cmd == 7) {
                if (cur.size >= 2) cur.add(cur.first())
            } else break
        }
        if (cur.size >= 2) lines.add(cur)
        return lines
    }

    /** MVT polygons: exterior rings wind clockwise in tile coordinates (positive shoelace sum). */
    fun decodeExteriorRings(cmds: List<Long>): List<List<Pair<Int, Int>>> {
        val rings = ArrayList<List<Pair<Int, Int>>>()
        var cur = ArrayList<Pair<Int, Int>>()
        var x = 0
        var y = 0
        var i = 0
        fun flush() {
            if (cur.size < 3) { cur = ArrayList(); return }
            var area = 0L
            for (idx in cur.indices) {
                val a = cur[idx]
                val c = cur[(idx + 1) % cur.size]
                area += a.first.toLong() * c.second - c.first.toLong() * a.second
            }
            if (area > 0) rings.add(cur)
            cur = ArrayList()
        }
        while (i < cmds.size) {
            val hdr = cmds[i++]
            val cmd = (hdr and 7).toInt()
            val count = (hdr shr 3).toInt()
            if (cmd == 1) {
                flush()
                repeat(count) {
                    if (i + 1 >= cmds.size) return rings
                    x += unzigzag(cmds[i]); y += unzigzag(cmds[i + 1]); i += 2
                    cur = arrayListOf(x to y)
                }
            } else if (cmd == 2) {
                for (k in 0 until count) {
                    if (i + 1 >= cmds.size) break
                    x += unzigzag(cmds[i]); y += unzigzag(cmds[i + 1]); i += 2
                    cur.add(x to y)
                }
            } else if (cmd == 7) flush()
            else break
        }
        flush()
        return rings
    }
}
