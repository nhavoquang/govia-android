package com.nhavo.govia.core.watchproto

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Decides which big map pictures the watch needs and when ("2D HD" mode), in metres on a local plane
 * (x east, y north). Port of govia-ios `WatchPicturePlan.swift` (6293e0e).
 *
 * The route is cut into stretches. One picture covers one stretch: it is drawn with the direction of travel up, and is
 * larger than the screen so the watch can slide it. A stretch ends where the rider would reach the picture's margin or
 * where the road turns, so the picture for the road after a turn is sent while the rider is still before the turn.
 */
class WatchPicturePlan private constructor(
    val line: List<Point>,
    /** Metres along the route at each point, in the same measure as the position packets. */
    val cum: DoubleArray,
    val geometry: Geometry,
    /** The angle the watch is worn at: pictures are drawn turned by it, so the road leads to the side instead of up. */
    val tiltDeg: Double,
    /** Watch rotation step in degrees (`9` on Watch 1000118+ / v>=4, `15` on older watches). */
    val rotStep: Double,
) {
    data class Point(val x: Double, val y: Double)

    /** Sizes in screen pixels. */
    class Geometry private constructor(
        val width: Int,
        val height: Int,
        val metersPerPixel: Double,
        /** Distance from the rider to the picture centre at the start of a stretch. */
        val centerAhead: Double,
    ) {
        companion object {
            const val SIDE_MARGIN = 84.0
            /** The picture can slide this far forward ... */
            const val FORWARD_ROOM = 168.0
            /** ... and this far back (deep coverage behind the arrow even when rotated on turns). */
            const val BACK_ROOM = 72.0
            /** The watch arrow sits at 63 % of the screen height; the bottom 138 px is covered by the opaque turn panel. */
            const val ARROW_AT = 0.63
            const val PANEL_HEIGHT = 138.0

            /** Width multiple of 64 so scale=2 (W/2) is a multiple of 32 pixels (64-byte GT 5 Pro GPU stride). */
            fun of(screenWidth: Int, screenHeight: Int, visibleHeightM: Double, tilted: Boolean = false): Geometry {
                val width = (screenWidth + (2 * SIDE_MARGIN).toInt() + 32) / 64 * 64
                val riderY = screenHeight * ARROW_AT + FORWARD_ROOM
                val visibleBehind = if (tilted) screenHeight * (1 - ARROW_AT)
                else max(60.0, screenHeight * (1 - ARROW_AT) - PANEL_HEIGHT + 16)
                val behind = visibleBehind + BACK_ROOM
                val height = (kotlin.math.ceil(riderY + behind).toInt() + 6) / 12 * 12
                return Geometry(width, height, visibleHeightM / screenHeight, riderY - height / 2.0)
            }

            /** The very first picture: hardly larger than the part of the screen above the text panel. */
            fun first(screenWidth: Int, screenHeight: Int, visibleHeightM: Double): Geometry {
                val ahead = screenHeight * ARROW_AT + 64
                val behind = 84.0
                return Geometry((screenWidth + 24 + 32) / 64 * 64, (ahead + behind + 6).toInt() / 12 * 12,
                    visibleHeightM / screenHeight, (ahead - behind) / 2)
            }
        }
    }

    class Picture(
        /** Metres along the route where this picture takes over, and where the next one does. */
        val start: Double,
        val end: Double,
        val center: Point,
        val headingDeg: Double,
        /** How far right of the middle of the picture the rider starts, in metres. */
        val side: Double,
    )

    /** What the watch holds or is about to get: the picture in use, then those for the road ahead. */
    private val _sent = mutableListOf<Picture>()
    val sent: List<Picture> get() = _sent
    /** Where the picture in use starts, also when that picture got lost. */
    private var base = 0.0

    /** True when the picture `next` returned last starts a new series. */
    val isFirst: Boolean get() = _sent.size == 1

    val total: Double get() = cum[cum.size - 1]

    fun point(at: Double): Point {
        var lo = 0
        var hi = cum.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (cum[mid] <= at) lo = mid else hi = mid
        }
        val d = cum[hi] - cum[lo]
        val t = if (d > 0) min(max((at - cum[lo]) / d, 0.0), 1.0) else 0.0
        return Point(line[lo].x + (line[hi].x - line[lo].x) * t, line[lo].y + (line[hi].y - line[lo].y) * t)
    }

    /** Direction of the road over the next 14 m, in degrees clockwise from north. */
    fun heading(at: Double): Double {
        val from = min(at, max(0.0, total - CHORD_M))
        val a = point(from)
        val b = point(min(from + CHORD_M, total))
        val deg = atan2(b.x - a.x, b.y - a.y) * 180 / Math.PI
        return if (deg < 0) deg + 360 else deg
    }

    fun picture(from: Double, keepPrevHeading: Double? = null): Picture {
        // If `from` sits inside a turn or roundabout S-curve exit that straightens out ahead,
        // align the picture with the straight road ahead so the map and arrow are upright.
        var h = heading(from)
        if (from > 0 && from + 36 < total) {
            val h1 = heading(from + 16)
            val h2 = heading(from + 36)
            if (difference(h1, h2) <= 8 && difference(h, h1) > 5) h = h1
        }
        // A multiple of the watch's turning step (`9°` on Watch 1000118+, `15°` on older watches), with hysteresis
        // against the previous strip so straight roads never flip back and forth between stitched strips.
        val rawUp = turned(h, tiltDeg)
        val keepTol = if (rotStep <= 9.0) 5.5 else 10.0
        val up = if (keepPrevHeading != null && difference(rawUp, keepPrevHeading) <= keepTol) {
            keepPrevHeading
        } else {
            turned(Math.round(rawUp / rotStep) * rotStep, 0.0)
        }
        val rad = up * Math.PI / 180
        val mpp = geometry.metersPerPixel
        // The road leads to one side of a turned picture: start near the other side, or it would soon run out.
        val room = Geometry.SIDE_MARGIN - 12
        val sinTilt = sin(tiltDeg * Math.PI / 180)
        val cosTilt = max(0.01, cos(tiltDeg * Math.PI / 180))
        val reach = min((Geometry.FORWARD_ROOM - 15) / cosTilt, 2 * room / max(0.01, abs(sinTilt)))
        val side = max(-room, min(room, sinTilt * reach / 2)) * mpp
        val p0 = point(from)
        val step = 4.0
        var s = from
        while (s < total) {
            s = min(s + step, total)
            val p = point(s)
            val dx = p.x - p0.x
            val dy = p.y - p0.y
            val forward = dx * sin(rad) + dy * cos(rad)
            val across = side + dx * cos(rad) - dy * sin(rad)
            // Leave a little room for the rider's own offset from the route line.
            if (forward > (Geometry.FORWARD_ROOM - 15) * mpp || abs(across) > room * mpp || forward < -(Geometry.BACK_ROOM - 5) * mpp) break
            if (s - from >= 10 && difference(heading(s), h) > TURN_DEG) {
                // Move on to where the new direction has settled, so the next picture is drawn with it.
                val limit = min(s + 22, total)
                while (s < limit && difference(heading(s), heading(min(s + step, total))) > 4) s = min(s + step, total)
                break
            }
        }
        val ahead = geometry.centerAhead * mpp
        return Picture(from, s, Point(p0.x + sin(rad) * ahead - cos(rad) * side, p0.y + cos(rad) * ahead + sin(rad) * side), up, side)
    }

    /**
     * The picture to send now, or null when the watch already holds enough.
     * @param transferS how long one picture takes to reach the watch (kept for the caller; the plan itself buffers [AHEAD]).
     */
    @Suppress("UNUSED_PARAMETER")
    fun next(traveled: Double, speed: Double, transferS: Double): Picture? {
        val s = traveled
        // Went back a long way (for example a restarted trip): start again.
        if (_sent.isNotEmpty() && s < base - 60) _sent.clear()
        while (_sent.size > 1 && _sent[1].start <= s) _sent.removeAt(0)
        if (_sent.isEmpty()) base = s else if (_sent[0].start <= s) base = _sent[0].start
        // Never skip future stretches ahead of the rider; only skip a stretch the rider has essentially already finished.
        val minEnd = s + max(10.0, min(22.0, max(0.0, speed) * 1.0))
        // The first stretch from the rider on that has no picture: after the last one, or where one got lost.
        var from = max(0.0, min(max(s, base), total))
        var pic: Picture
        do {
            for (p in _sent) if (p.start <= from + 2 && p.end > from) from = p.end
            if (from >= total - 1) return null
            if (_sent.count { it.start > s && it.start < from } >= AHEAD) return null
            val prevH = _sent.lastOrNull { abs(it.end - from) <= 2 }?.headingDeg
            pic = picture(from, prevH)
            from = pic.end
        } while (pic.end < minEnd && pic.end < total - 1)
        val at = _sent.indexOfFirst { it.start > pic.start }
        _sent.add(if (at < 0) _sent.size else at, pic)
        return pic
    }

    /** The picture that starts at [start] did not arrive: plan it again. */
    fun drop(start: Double) { _sent.removeAll { abs(it.start - start) < 0.01 } }

    /** The place on the route closest to [p], and how far away it is. */
    fun nearest(p: Point): Pair<Double, Double> {
        var bestS = 0.0
        var bestD = Double.POSITIVE_INFINITY
        for (i in 1 until line.size) {
            val a = line[i - 1]
            val dx = line[i].x - a.x
            val dy = line[i].y - a.y
            val l2 = dx * dx + dy * dy
            val t = if (l2 > 0) min(max(((p.x - a.x) * dx + (p.y - a.y) * dy) / l2, 0.0), 1.0) else 0.0
            val d = hypot(p.x - a.x - dx * t, p.y - a.y - dy * t)
            if (d < bestD) { bestD = d; bestS = cum[i - 1] + (cum[i] - cum[i - 1]) * t }
        }
        return bestS to bestD
    }

    companion object {
        /** How many pictures the watch holds for the road ahead of the one in use. */
        const val AHEAD = 3
        private const val TURN_DEG = 12.0
        private const val CHORD_M = 14.0

        fun create(line: List<Point>, cum: DoubleArray, geometry: Geometry, tiltDeg: Double = 0.0, rotStep: Double = 15.0): WatchPicturePlan? {
            if (line.size < 2 || line.size != cum.size || cum.last() <= 1) return null
            return WatchPicturePlan(line, cum, geometry, tiltDeg, rotStep)
        }

        fun turned(deg: Double, by: Double): Double {
            val d = (deg + by) % 360
            return if (d < 0) d + 360 else d
        }

        fun difference(a: Double, b: Double): Double {
            val d = abs(a - b) % 360
            return if (d > 180) 360 - d else d
        }
    }
}

/**
 * The road as the pictures show it: every point of the route, in metres from the route's origin. Positions are measured
 * along a slimmer line, which can lie several metres beside the road. Port of `WatchPictureLine`.
 */
private typealias PicPoint = WatchPicturePlan.Point

class WatchPictureLine private constructor(val points: List<WatchPicturePlan.Point>, private val cum: DoubleArray) {
    val total: Double get() = cum[cum.size - 1]

    /** How far along this line [p] lies. Only the part around [share] (0..1 of the way) counts. */
    fun locate(p: PicPoint, share: Double): Double {
        val guess = share * total
        val slack = 80 + 0.03 * total
        var best = guess
        var bestScore = Double.POSITIVE_INFINITY
        for (i in 1 until points.size) {
            if (!(cum[i] >= guess - slack && cum[i - 1] <= guess + slack)) continue
            val a = points[i - 1]
            val dx = points[i].x - a.x
            val dy = points[i].y - a.y
            val l2 = dx * dx + dy * dy
            val t = if (l2 > 0) min(max(((p.x - a.x) * dx + (p.y - a.y) * dy) / l2, 0.0), 1.0) else 0.0
            val along = cum[i - 1] + (cum[i] - cum[i - 1]) * t
            val score = hypot(p.x - a.x - dx * t, p.y - a.y - dy * t) + 0.02 * abs(along - guess)
            if (score < bestScore) { bestScore = score; best = along }
        }
        return best
    }

    class Stop(val s: Double, val p: PicPoint)

    /** The line from [a] to [b] metres along it. */
    fun slice(a: Double, b: Double): List<Stop> {
        if (b <= a) return emptyList()
        fun at(s: Double): PicPoint {
            val i = max(1, cum.indexOfFirst { it >= s }.let { if (it < 0) cum.size - 1 else it })
            val d = cum[i] - cum[i - 1]
            val t = if (d > 0) (s - cum[i - 1]) / d else 0.0
            return PicPoint(points[i - 1].x + (points[i].x - points[i - 1].x) * t, points[i - 1].y + (points[i].y - points[i - 1].y) * t)
        }
        val out = mutableListOf(Stop(a, at(a)))
        for (i in cum.indices) if (cum[i] > a && cum[i] < b) out += Stop(cum[i], points[i])
        out += Stop(b, at(b))
        return out
    }

    /**
     * The road in and around a picture for its `pic` message: [metres along the route, metres east and north of
     * [center], ...], so the watch keeps its arrow on the road drawn in the picture.
     */
    fun path(picture: WatchPicturePlan.Picture, plan: WatchPicturePlan, center: PicPoint): List<Int> {
        val from = max(0.0, picture.start - 130 * plan.geometry.metersPerPixel)
        val to = min(plan.total, picture.end + 150)
        val a = locate(plan.point(from), from / plan.total)
        val b = locate(plan.point(to), to / plan.total)
        if (!(b - a > 1 && to - from > 1)) return emptyList()
        val all = slice(a, b)
        // The message has room for about this many points.
        var kept: List<Stop>
        var tolerance = 1.5
        do {
            kept = simplified(all, tolerance)
            tolerance *= 1.5
        } while (kept.size > 28)
        val out = mutableListOf<Int>()
        var last = Int.MIN_VALUE
        for (k in kept) {
            val s = (from + (k.s - a) / (b - a) * (to - from)).roundInt()
            if (s <= last) continue
            last = s
            out += listOf(s, (k.p.x - center.x).roundInt(), (k.p.y - center.y).roundInt())
        }
        return if (out.size >= 6) out else emptyList()
    }

    private fun simplified(line: List<Stop>, tolerance: Double): List<Stop> {
        val keep = BooleanArray(line.size)
        keep[0] = true
        keep[line.size - 1] = true
        val open = ArrayDeque<Pair<Int, Int>>()
        open.add(0 to line.size - 1)
        while (open.isNotEmpty()) {
            val (i, j) = open.removeLast()
            if (j <= i + 1) continue
            val a = line[i].p
            val dx = line[j].p.x - a.x
            val dy = line[j].p.y - a.y
            val l2 = dx * dx + dy * dy
            var far = 0.0
            var at = i
            for (k in i + 1 until j) {
                val p = line[k].p
                val t = if (l2 > 0) min(max(((p.x - a.x) * dx + (p.y - a.y) * dy) / l2, 0.0), 1.0) else 0.0
                val d = hypot(p.x - a.x - dx * t, p.y - a.y - dy * t)
                if (d > far) { far = d; at = k }
            }
            if (far > tolerance) {
                keep[at] = true
                open.add(i to at)
                open.add(at to j)
            }
        }
        return line.indices.filter { keep[it] }.map { line[it] }
    }

    companion object {
        fun create(points: List<PicPoint>): WatchPictureLine? {
            if (points.size < 2) return null
            val cum = DoubleArray(points.size)
            for (i in 1 until points.size) cum[i] = cum[i - 1] + hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
            if (cum.last() <= 1) return null
            return WatchPictureLine(points, cum)
        }
    }
}
