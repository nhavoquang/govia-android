package com.nhavo.govia.android.watch

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.routing.RoadsService
import com.nhavo.govia.core.watchproto.WatchConfig
import com.nhavo.govia.core.watchproto.WatchPicturePacker
import com.nhavo.govia.core.watchproto.WatchPictureSupport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Draws one big map picture for the watch ("2D HD"): direction of travel up, street names along the roads and the route
 * on top. Port of iOS `WatchPictureRenderer` (android.graphics instead of CoreGraphics), from OpenFreeMap vector data.
 */
/** [detail]: the "Road detail" setting, 0 light (as iOS), 1 medium, 2 full. */
class PictureRenderer(private val roads: RoadsService, private val detail: () -> Int = { 0 }) {
    class Output(
        /** Packed pixels, one item per message, and the colours (0xRRGGBB) they refer to. */
        val stream: List<ByteArray>,
        val palette: List<Int>,
        /** Size on the watch, in screen pixels. */
        val width: Int,
        val height: Int,
        /** Scale code for `pic` JSON: 2 = 2x upscale, 15 = 1.5x upscale (Watch 1000108+). */
        val zCode: Int,
        /** False when some street data was missing. */
        val complete: Boolean,
    ) {
        val byteCount: Int get() = stream.sumOf { it.size }
    }

    private class Road(val cls: Int, val name: String, val pts: List<PointF2>, val world: List<LatLon>)
    private class PointF2(val x: Float, val y: Float)

    private class Colors(style: WatchConfig.HdMapStyle) {
        private fun ui(hex: Int): Int = 0xFF000000.toInt() or hex
        val light = style.isLight
        private val modern = style != WatchConfig.HdMapStyle.DARK_SIMPLE && style != WatchConfig.HdMapStyle.LIGHT_SIMPLE
        val landHex = if (light) 0xECEEF2 else 0x11161C
        val waterHex = if (light) 0x9BC8EC else 0x0D2545
        val greenHex = if (light) 0xCBE6BE else 0x193024
        val roadEdgeHex = if (light) 0xC8D0DC else 0x26303D
        val minorHex = if (light) 0xFFFFFF else 0x465261
        val majorHex = if (modern) (if (light) 0xF7C600 else 0xE5A93C) else (if (light) 0xD1D5DB else 0x677586)
        val railHex = if (light) 0x6B7280 else 0x8A96A8
        val textHex = if (light) 0x111827 else 0xFFFFFF
        val haloHex = if (light) 0xFFFFFF else 0x0B0F14
        val routeHex = if (light) 0x1A6BFF else 0x1E88FF
        val routeEdgeHex = if (light) 0x0D47A1 else 0xFFFFFF
        val pinHex = 0xE53935
        val land = ui(landHex); val water = ui(waterHex); val green = ui(greenHex)
        val roadEdge = ui(roadEdgeHex); val minor = ui(minorHex); val major = ui(majorHex)
        val rail = ui(railHex); val railDash = if (light) minor else land
        val text = ui(textHex); val halo = ui(haloHex)
        val route = ui(routeHex); val routeEdge = ui(routeEdgeHex); val pin = ui(pinHex)
        val white = 0xFFFFFFFF.toInt()

        fun dynamicPalette(hasWater: Boolean, hasGreen: Boolean, hasRail: Boolean, hasPin: Boolean): List<Int> {
            val out = ArrayList<Int>(13)
            fun add(hex: Int) { if (out.size < 13 && !out.contains(hex)) out.add(hex) }
            fun blend(a: Int, b: Int): Int {
                val r = (((a ushr 16) and 255) + ((b ushr 16) and 255)) ushr 1
                val g = (((a ushr 8) and 255) + ((b ushr 8) and 255)) ushr 1
                val bl = ((a and 255) + (b and 255)) ushr 1
                return (r shl 16) or (g shl 8) or bl
            }
            add(landHex)
            if (hasWater) add(waterHex)
            if (hasGreen) add(greenHex)
            add(roadEdgeHex); add(minorHex); add(majorHex)
            if (hasRail) add(railHex)
            add(textHex); add(haloHex); add(routeHex); add(routeEdgeHex)
            if (hasPin) add(pinHex)
            add(blend(routeHex, routeEdgeHex))
            add(blend(routeEdgeHex, minorHex))
            add(blend(textHex, haloHex))
            add(blend(majorHex, roadEdgeHex))
            add(blend(roadEdgeHex, landHex))
            add(blend(routeEdgeHex, majorHex))
            add(blend(minorHex, roadEdgeHex))
            if (hasWater) add(blend(waterHex, landHex))
            return out
        }
    }

    /**
     * @param metersPerPixel metres per *screen* pixel; [width] and [height] are screen pixels too.
     * @param scale the picture has 1/[scale] of the screen's pixels and the watch enlarges it (`2.0` or `1.5`).
     * @param waitMs how long to wait for street data; with [partial] the picture is then drawn with what is there.
     */
    suspend fun render(
        center: LatLon, headingDeg: Double, metersPerPixel: Double, width: Int, height: Int, style: WatchConfig.HdMapStyle,
        route: List<LatLon>, scale: Double = WatchPictureSupport.FULL_SCALE.toDouble(), waitMs: Long = 10_000, partial: Boolean = false,
    ): Output? {
        // Width multiple of 32 pixels (64-byte RGB565 row stride) so Huawei GT 5 Pro GPU never pads/shears rows
        // at either scale=2 (w=288/320) or scale=1.5 (w=384/416, outW = w*3/2 exact multiple of 48).
        val hiRes = abs(scale - WatchPictureSupport.HI_RES_SCALE) < 0.05
        val effScale = if (hiRes) WatchPictureSupport.HI_RES_SCALE else max(1.0, Math.round(scale).toDouble())
        val w = max(32, (((width / effScale) + 16) / 32).toInt() * 32)
        val h = max(2, (((height / effScale) + 1) / 2).toInt() * 2)
        val outW = Math.round(w * effScale).toInt()
        val outH = Math.round(h * effScale).toInt()
        val zCode = if (hiRes) 15 else Math.round(effScale).toInt()
        val mpp = metersPerPixel * effScale
        val halfDiagonalM = hypot(w.toDouble(), h.toDouble()) / 2 * mpp
        val (map, complete) = roads.areaFeatures(center, halfDiagonalM + 30, waitMs)
        if (!complete && !partial) return null
        val level = detail()
        return withContext(Dispatchers.Default) { draw(center, headingDeg, mpp, w, h, outW, outH, zCode, effScale, style, route, map, complete, level) }
    }

    private fun draw(
        center: LatLon, headingDeg: Double, mpp: Double, w: Int, h: Int, outW: Int, outH: Int, zCode: Int, scale: Double, style: WatchConfig.HdMapStyle,
        route: List<LatLon>, map: com.nhavo.govia.core.model.MapFeatures, complete: Boolean, level: Int,
    ): Output? {
        val unit = (1.0 / scale).toFloat()
        val colors = Colors(style)
        val m = WatchPictureSupport.METERS_PER_DEGREE
        val cosLat = cos(center.lat * Math.PI / 180)
        val sinH = sin(headingDeg * Math.PI / 180)
        val cosH = cos(headingDeg * Math.PI / 180)
        fun project(c: LatLon): PointF2 {
            val e = (c.lon - center.lon) * cosLat * m / mpp
            val n = (c.lat - center.lat) * m / mpp
            return PointF2((w / 2 + e * cosH - n * sinH).toFloat(), (h / 2 - (e * sinH + n * cosH)).toFloat())
        }
        val visible = RectF(-10f, -10f, w + 10f, h + 10f)
        fun path(pts: List<PointF2>, closed: Boolean): Path? {
            if (pts.size < 2) return null
            var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
            val p = Path()
            pts.forEachIndexed { i, q ->
                if (i == 0) p.moveTo(q.x, q.y) else p.lineTo(q.x, q.y)
                x0 = min(x0, q.x); y0 = min(y0, q.y); x1 = max(x1, q.x); y1 = max(y1, q.y)
            }
            if (closed) p.close()
            return if (RectF(x0 - 1, y0 - 1, x1 + 1, y1 + 1).let { RectF.intersects(it, visible) }) p else null
        }
        // Light: no service roads and alleys, like iOS. Medium and full: every street.
        val roadList = map.roads.filter { level >= 1 || it.cls >= 1 }.map { Road(it.cls.coerceIn(0, 3), it.name.orEmpty(), it.points.map(::project), it.points) }
        // Only the segments of a long route that pass near the picture.
        val nearby = RectF(visible).also { it.inset(-w.toFloat(), -h.toFloat()) }
        val routeParts = ArrayList<MutableList<PointF2>>()
        var joined = false
        for (i in 1 until route.size) {
            val a = project(route[i - 1]); val b = project(route[i])
            if (clip(a, b, nearby) == null) { joined = false; continue }
            if (joined) routeParts.last().add(b) else routeParts.add(mutableListOf(a, b))
            joined = true
        }

        var hasDrawnWater = false; var hasDrawnGreen = false; var hasDrawnRail = false; var hasDrawnPin = false
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bitmap)
        // Anti-aliased rendering quantized onto the dynamic 13-colour palette (with midpoint AA blends).
        val paint = Paint().apply { isAntiAlias = true; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        cv.drawColor(colors.land)
        paint.style = Paint.Style.FILL
        paint.color = colors.green
        for (a in map.green) path(a.points.map(::project), true)?.let { cv.drawPath(it, paint); hasDrawnGreen = true }
        paint.color = colors.water
        for (a in map.water) path(a.points.map(::project), true)?.let { cv.drawPath(it, paint); hasDrawnWater = true }

        paint.style = Paint.Style.STROKE
        // Rivers, canals and streams (open lines from OpenFreeMap `waterway`).
        paint.color = colors.water
        for (wLine in map.waterways) {
            paint.strokeWidth = max(1.5f, (if (wLine.cls >= 1) 7.0f else 3.5f) * unit)
            path(wLine.points.map(::project), false)?.let { cv.drawPath(it, paint); hasDrawnWater = true }
        }
        // Railway tracks: dark rail bed + crisp dashed ties.
        if (map.railways.isNotEmpty()) {
            val railPaths = map.railways.mapNotNull { path(it.points.map(::project), false) }
            if (railPaths.isNotEmpty()) {
                hasDrawnRail = true
                paint.color = colors.rail
                paint.strokeWidth = max(2.0f, 3.4f * unit)
                for (p in railPaths) cv.drawPath(p, paint)
                val dashPaint = Paint(paint).apply {
                    strokeCap = Paint.Cap.BUTT
                    color = colors.railDash
                    strokeWidth = max(1.0f, 1.6f * unit)
                    pathEffect = DashPathEffect(floatArrayOf(5f * unit, 5f * unit), 0f)
                }
                for (p in railPaths) cv.drawPath(p, dashPaint)
            }
        }
        val widths = floatArrayOf(4f, 7f, 11f, 15f)
        // Crisp subtle road casings first so streets pop sharply against land and parks.
        paint.color = colors.roadEdge
        for (cls in 1..3) {
            paint.strokeWidth = max(2.5f, (widths[cls] + 2.6f) * unit)
            for (r in roadList) if (r.cls == cls) path(r.pts, false)?.let { cv.drawPath(it, paint) }
        }
        for (cls in 0..3) {
            paint.color = if (cls >= 2) colors.major else colors.minor
            // Thinner than a pixel and with hard edges, small streets would break up.
            paint.strokeWidth = max(1.5f, widths[cls] * unit)
            for (r in roadList) if (r.cls == cls) path(r.pts, false)?.let { cv.drawPath(it, paint) }
        }
        fun strokeRoute(color: Int, lineWidth: Float) {
            paint.color = color
            paint.strokeWidth = lineWidth * unit
            for (part in routeParts) path(part, false)?.let { cv.drawPath(it, paint) }
        }
        strokeRoute(colors.routeEdge, 12f)
        strokeRoute(colors.route, 8.5f)
        var pinPt: PointF2? = null
        route.lastOrNull()?.let { dest ->
            val pt = project(dest)
            if (RectF(visible).also { it.inset(-20 * unit, -34 * unit) }.contains(pt.x, pt.y)) {
                drawPin(cv, pt, unit, colors)
                pinPt = pt
                hasDrawnPin = true
            }
        }
        drawNames(cv, roadList, routeParts, pinPt, w, h, unit, mpp, cosLat, colors, maxNames = 8 + level, ::project)

        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        bitmap.recycle()
        val dynPalette = colors.dynamicPalette(hasDrawnWater, hasDrawnGreen, hasDrawnRail, hasDrawnPin)
        val pixels = paletteNumbers(px, dynPalette)
        return Output(WatchPicturePacker.pack(pixels, w), dynPalette, outW, outH, zCode, complete)
    }

    private fun drawPin(cv: Canvas, tip: PointF2, unit: Float, colors: Colors) {
        val r = 13 * unit
        val hx = tip.x; val hy = tip.y - 25 * unit
        val pin = Path().apply {
            moveTo(tip.x, tip.y)
            quadTo(hx - r * 0.95f, hy + r * 0.95f, hx - r, hy)
            arcTo(RectF(hx - r, hy - r, hx + r, hy + r), 180f, 180f)
            quadTo(hx + r * 0.95f, hy + r * 0.95f, tip.x, tip.y)
            close()
        }
        val p = Paint().apply { isAntiAlias = true }
        p.style = Paint.Style.FILL; p.color = colors.pin; cv.drawPath(pin, p)
        p.style = Paint.Style.STROKE; p.color = colors.white; p.strokeWidth = max(1.5f, 2.5f * unit); cv.drawPath(pin, p)
        p.style = Paint.Style.FILL; p.color = colors.white; cv.drawCircle(hx, hy, 4.8f * unit, p)
    }

    // MARK: Street names

    private class Place(val name: String, val cls: Int, val mx: Float, val my: Float, val angle: Float, val length: Float, val tw: Float, val th: Float)

    private fun shortStreetName(raw: String) = when {
        raw.startsWith("Đường ") -> raw.drop(6)
        raw.startsWith("Phố ") -> raw.drop(4)
        else -> raw
    }

    private fun drawNames(
        cv: Canvas, roads: List<Road>, routeParts: List<List<PointF2>>, pinPt: PointF2?,
        w: Int, h: Int, unit: Float, mpp: Double, cosLat: Double, colors: Colors, maxNames: Int,
        project: (LatLon) -> PointF2,
    ) {
        val fill = Paint().apply { isAntiAlias = true; textSize = max(11.0f, 22f * unit); typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); color = colors.text }
        val halo = Paint(fill).apply { style = Paint.Style.STROKE; strokeWidth = max(2.2f, 3.6f * unit); strokeJoin = Paint.Join.ROUND; color = colors.halo }
        val area = RectF(0f, 0f, w.toFloat(), h.toFloat()).also { it.inset(8 * unit, 8 * unit) }
        val th = fill.fontMetrics.let { it.descent - it.ascent }
        val invCos = 1.0 / max(0.1, cosLat)
        val stepM = 135.0 * invCos
        val places = ArrayList<Place>()
        val widths = HashMap<String, Float>()
        for (r in roads) {
            if (r.name.isEmpty()) continue
            val label = shortStreetName(r.name)
            val tw = widths.getOrPut(label) { fill.measureText(label) }
            val minWidthM = (tw + 6 * unit) * mpp * invCos
            val padM = (tw / 2 + 4 * unit) * mpp * invCos
            for (run in worldAnchors(r.world, minWidthM, padM, stepM, project)) {
                if (area.contains(run.mx, run.my)) {
                    places.add(Place(label, r.cls, run.mx, run.my, run.angle, run.length, tw, th))
                }
            }
        }
        // Deterministic world-space order across stitched pictures: road class, unclipped world length, then name.
        places.sortWith(
            compareByDescending<Place> { it.cls }
                .thenByDescending { (it.length / 10f).toInt() }
                .thenBy { it.name },
        )

        class Disc(val x: Float, val y: Float, val r: Float)
        val taken = ArrayList<Disc>()
        // Keep street labels strictly off the blue route line and destination pin.
        val routeStep = 10 * unit
        val routeR = 14 * unit
        val routeBox = RectF(0f, 0f, w.toFloat(), h.toFloat()).also { it.inset(-routeR, -routeR) }
        for (part in routeParts) {
            for (i in 1 until part.size) {
                val seg = clip(part[i - 1], part[i], routeBox) ?: continue
                val d = hypot(seg.second.x - seg.first.x, seg.second.y - seg.first.y)
                val steps = max(1, ceil((d / routeStep).toDouble()).toInt())
                for (s in 0..steps) {
                    val f = s.toFloat() / steps
                    taken.add(Disc(seg.first.x + (seg.second.x - seg.first.x) * f, seg.first.y + (seg.second.y - seg.first.y) * f, routeR))
                }
            }
        }
        if (pinPt != null) {
            taken.add(Disc(pinPt.x, pinPt.y - 22 * unit, 20 * unit))
            taken.add(Disc(pinPt.x, pinPt.y, 12 * unit))
        }

        val used = HashMap<String, MutableList<PointF2>>()
        var drawn = 0
        val offsets = floatArrayOf(0f, 17f * unit, -17f * unit)
        for (p in places) {
            if (drawn >= maxNames) break
            if (used[p.name]?.any { hypot(it.x - p.mx, it.y - p.my) < 155 * unit } == true) continue
            val r = p.th / 2
            val dx = cos(p.angle); val dy = sin(p.angle)
            val nx = -dy; val ny = dx
            val n = max(1, ceil((p.tw / r).toDouble()).toInt())
            var chosenMid: PointF2? = null
            var chosenCircles: List<Disc> = emptyList()
            for (off in offsets) {
                val cx = p.mx + nx * off
                val cy = p.my + ny * off
                val circles = (0..n).map { i ->
                    val t = (i.toFloat() / n - 0.5f) * (p.tw - r)
                    Disc(cx + dx * t, cy + dy * t, r)
                }
                if (circles.any { c -> c.x - r < area.left || c.x + r > area.right || c.y - r < area.top || c.y + r > area.bottom }) continue
                if (circles.any { c -> taken.any { hypot(it.x - c.x, it.y - c.y) < it.r + r } }) continue
                chosenMid = PointF2(cx, cy)
                chosenCircles = circles
                break
            }
            val midPt = chosenMid ?: continue
            taken.addAll(chosenCircles)
            used.getOrPut(p.name) { ArrayList() }.add(midPt)
            drawn++
            cv.save()
            cv.translate(midPt.x, midPt.y)
            cv.rotate(Math.toDegrees(p.angle.toDouble()).toFloat())
            val x = -p.tw / 2
            val y = -p.th / 2 - fill.fontMetrics.ascent
            cv.drawText(p.name, x, y, halo)
            cv.drawText(p.name, x, y, fill)
            cv.restore()
        }
    }

    private class Run(val mx: Float, val my: Float, val angle: Float, val length: Float)
    private class Merc(val x: Double, val y: Double)

    private fun mercator(c: LatLon): Merc {
        val x = c.lon * 111_319.490793
        val latRad = c.lat.coerceIn(-85.0, 85.0) * Math.PI / 180.0
        val y = ln(tan(Math.PI / 4.0 + latRad / 2.0)) * 6_378_137.0
        return Merc(x, y)
    }

    /**
     * World-anchored label positions along unclipped straight runs so adjacent stitched pictures place every street name
     * at the exact same world coordinate instead of shifting with each picture's clip rectangle.
     */
    private fun worldAnchors(
        world: List<LatLon>, minWidthM: Double, padM: Double, stepM: Double, project: (LatLon) -> PointF2,
    ): List<Run> {
        if (world.size < 2) return emptyList()
        val w = world.map(::mercator)
        val out = ArrayList<Run>()
        var s0 = 0
        var dir = 0.0
        var hasRun = false
        fun close(s1: Int) {
            if (!hasRun || s1 <= s0) { hasRun = false; return }
            hasRun = false
            val dx = w[s1].x - w[s0].x; val dy = w[s1].y - w[s0].y
            val len = hypot(dx, dy)
            if (len < minWidthM) return
            var ux = dx / len; var uy = dy / len
            if (ux < 0 || (ux == 0.0 && uy < 0)) { ux = -ux; uy = -uy }
            val count = s1 - s0 + 1
            val ts = DoubleArray(count) { j -> w[s0 + j].x * ux + w[s0 + j].y * uy }
            val tMin = min(ts[0], ts[count - 1]); val tMax = max(ts[0], ts[count - 1])
            val lo = tMin + padM; val hi = tMax - padM
            if (lo > hi) return
            val targets = ArrayList<Double>()
            var k = ceil(lo / stepM).toInt()
            val kMax = floor(hi / stepM).toInt()
            while (k <= kMax) { targets.add(k * stepM); k++ }
            if (targets.isEmpty()) targets.add((tMin + tMax) / 2.0)
            val pA = project(world[s0]); val pB = project(world[s1])
            var angle = atan2(pB.y - pA.y, pB.x - pA.x)
            if (angle > Math.PI / 2) angle -= Math.PI.toFloat() else if (angle <= -Math.PI / 2) angle += Math.PI.toFloat()
            if (abs(angle) < 0.35f) angle = 0f
            for (target in targets) {
                for (j in 1 until count) {
                    val t0 = ts[j - 1]; val t1 = ts[j]
                    if ((t0 <= target && target <= t1) || (t1 <= target && target <= t0)) {
                        val denom = t1 - t0
                        val f = if (abs(denom) > 1e-6) (target - t0) / denom else 0.5
                        val a = world[s0 + j - 1]; val b = world[s0 + j]
                        val coord = LatLon(a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f)
                        val mid = project(coord)
                        out.add(Run(mid.x, mid.y, angle, len.toFloat()))
                        break
                    }
                }
            }
        }
        for (i in 1 until w.size) {
            val sx = w[i].x - w[i - 1].x; val sy = w[i].y - w[i - 1].y
            if (hypot(sx, sy) < 0.5) continue
            val d = atan2(sy, sx)
            if (hasRun) {
                val turn = abs(atan2(sin(d - dir), cos(d - dir)))
                if (turn > 0.44) close(i - 1)
            }
            if (!hasRun) { s0 = i - 1; dir = d; hasRun = true }
        }
        close(w.size - 1)
        return out
    }

    /** The part of a segment inside [r] (Liang-Barsky). */
    private fun clip(a: PointF2, b: PointF2, r: RectF): Pair<PointF2, PointF2>? {
        var t0 = 0f; var t1 = 1f
        val dx = b.x - a.x; val dy = b.y - a.y
        val sides = arrayOf(-dx to a.x - r.left, dx to r.right - a.x, -dy to a.y - r.top, dy to r.bottom - a.y)
        for ((p, q) in sides) {
            if (p == 0f) { if (q < 0) return null; continue }
            val t = q / p
            if (p < 0) { if (t > t1) return null; t0 = max(t0, t) } else { if (t < t0) return null; t1 = min(t1, t) }
        }
        if (t1 <= t0) return null
        return PointF2(a.x + t0 * dx, a.y + t0 * dy) to PointF2(a.x + t1 * dx, a.y + t1 * dy)
    }

    /** The number of the nearest palette colour for every pixel, row by row. */
    private fun paletteNumbers(px: IntArray, palette: List<Int>): ByteArray {
        val known = HashMap<Int, Byte>()
        val out = ByteArray(px.size)
        for (i in px.indices) {
            val key = px[i] and 0xFFFFFF
            out[i] = known.getOrPut(key) {
                val r = key shr 16; val g = (key shr 8) and 255; val b = key and 255
                var best = 0; var bestD = Int.MAX_VALUE
                palette.forEachIndexed { k, c ->
                    val dr = r - (c shr 16); val dg = g - ((c shr 8) and 255); val db = b - (c and 255)
                    val d = dr * dr + dg * dg + db * db
                    if (d < bestD) { bestD = d; best = k }
                }
                best.toByte()
            }
        }
        return out
    }
}
