package com.nhavo.govia.android.watch

import android.graphics.Bitmap
import android.graphics.Canvas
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
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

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
        /** False when some street data was missing. */
        val complete: Boolean,
    ) {
        val byteCount: Int get() = stream.sumOf { it.size }
    }

    private class Road(val cls: Int, val name: String, val pts: List<PointF2>)
    private class PointF2(val x: Float, val y: Float)

    private class Colors(style: WatchConfig.HdMapStyle) {
        val all = ArrayList<Int>()
        private fun c(hex: Int): Int { if (!all.contains(hex)) all.add(hex); return 0xFF000000.toInt() or hex }
        val light = style.isLight
        private val modern = style != WatchConfig.HdMapStyle.DARK_SIMPLE && style != WatchConfig.HdMapStyle.LIGHT_SIMPLE
        val land = if (light) c(0xE5E7EB) else c(0x11161C)
        val water = if (light) c(0xA5CCEB) else c(0x0A1830)
        val green = if (light) c(0xCFE6C4) else c(0x1C2F24)
        val minor = if (light) c(0xFFFFFF) else c(0x45505E)
        val major = if (modern) (if (light) c(0xF7C600) else c(0xE5A93C)) else (if (light) c(0xD1D5DB) else c(0x677586))
        val text = if (light) c(0x111827) else c(0xFFFFFF)
        val halo = if (light) c(0xFFFFFF) else c(0x0B0F14)
        val route = if (light) c(0x1A6BFF) else c(0x1E88FF)
        val routeEdge = if (light) c(0x0D47A1) else c(0xFFFFFF)
        val passed = c(0x9AA3AF)
        val pin = c(0xE53935)
        val white = 0xFFFFFFFF.toInt()
    }

    /**
     * @param metersPerPixel metres per *screen* pixel; [width] and [height] are screen pixels too.
     * @param scale the picture has 1/[scale] of the screen's pixels and the watch enlarges it.
     * @param waitMs how long to wait for street data; with [partial] the picture is then drawn with what is there.
     */
    suspend fun render(
        center: LatLon, headingDeg: Double, metersPerPixel: Double, width: Int, height: Int, style: WatchConfig.HdMapStyle,
        route: List<LatLon>, scale: Int = WatchPictureSupport.FULL_SCALE, waitMs: Long = 10_000, partial: Boolean = false,
    ): Output? {
        // Width multiple of 8 pixels (16-byte RGB565 row stride) so the GPU never pads rows.
        val w = max(8, (width / scale + 4) / 8 * 8)
        val h = (height / scale + 1) / 2 * 2
        val mpp = metersPerPixel * scale
        val halfDiagonalM = hypot(w.toDouble(), h.toDouble()) / 2 * mpp
        val (map, complete) = roads.areaFeatures(center, halfDiagonalM + 30, waitMs)
        if (!complete && !partial) return null
        val level = detail()
        return withContext(Dispatchers.Default) { draw(center, headingDeg, mpp, w, h, scale, style, route, map, complete, level) }
    }

    private fun draw(
        center: LatLon, headingDeg: Double, mpp: Double, w: Int, h: Int, scale: Int, style: WatchConfig.HdMapStyle,
        route: List<LatLon>, map: com.nhavo.govia.core.model.MapFeatures, complete: Boolean, level: Int,
    ): Output? {
        val unit = 1f / scale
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
        val roadList = map.roads.filter { level >= 1 || it.cls >= 1 }.map { Road(it.cls.coerceIn(0, 3), it.name.orEmpty(), it.points.map(::project)) }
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

        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bitmap)
        // Hard edges: the picture is cut down to a few colours anyway. Names keep their anti-aliasing.
        val paint = Paint().apply { isAntiAlias = false; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        cv.drawColor(colors.land)
        paint.style = Paint.Style.FILL
        if (level >= 1) {   // parks from medium up
            paint.color = colors.green
            for (a in map.green) path(a.points.map(::project), true)?.let { cv.drawPath(it, paint) }
        }
        paint.color = colors.water
        for (a in map.water) path(a.points.map(::project), true)?.let { cv.drawPath(it, paint) }

        paint.style = Paint.Style.STROKE
        val widths = floatArrayOf(4f, 7f, 11f, 15f)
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
        route.lastOrNull()?.let { dest ->
            val pt = project(dest)
            if (RectF(visible).also { it.inset(-20 * unit, -34 * unit) }.contains(pt.x, pt.y)) drawPin(cv, pt, unit, colors)
        }
        drawNames(cv, roadList, w, h, unit, colors, maxNames = 3 + level)

        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        bitmap.recycle()
        val pixels = paletteNumbers(px, colors.all)
        return Output(WatchPicturePacker.pack(pixels, w), colors.all, w * scale, h * scale, complete)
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
        val p = Paint().apply { isAntiAlias = false }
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

    private fun drawNames(cv: Canvas, roads: List<Road>, w: Int, h: Int, unit: Float, colors: Colors, maxNames: Int) {
        val fill = Paint().apply { isAntiAlias = true; textSize = 10.5f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); color = colors.text }
        val halo = Paint(fill).apply { style = Paint.Style.STROKE; strokeWidth = 2.4f; strokeJoin = Paint.Join.ROUND; color = colors.halo }
        val area = RectF(0f, 0f, w.toFloat(), h.toFloat()).also { it.inset(10 * unit, 10 * unit) }
        val th = fill.fontMetrics.let { it.descent - it.ascent }
        val places = ArrayList<Place>()
        val widths = HashMap<String, Float>()
        for (r in roads) {
            if (r.name.isEmpty()) continue
            val label = shortStreetName(r.name)
            val tw = widths.getOrPut(label) { fill.measureText(label) }
            val run = longestStraightRun(r.pts, area) ?: continue
            if (run.length >= tw + 6 * unit) {
                // Keep labels horizontal when the road is nearly horizontal, otherwise neatly aligned.
                val ang = if (abs(run.angle) < 0.35f) 0f else run.angle
                places.add(Place(label, r.cls, run.mx, run.my, ang, run.length, tw, th))
            }
        }
        // Biggest roads first, then the ones with most room.
        places.sortWith(compareByDescending<Place> { it.cls }.thenByDescending { it.length })

        class Disc(val x: Float, val y: Float, val r: Float)
        val taken = ArrayList<Disc>()
        val used = HashMap<String, MutableList<PointF2>>()
        var drawn = 0
        // 3 street names when light (as iOS), 4 medium, 5 full.
        for (p in places) {
            if (drawn >= maxNames) break
            if (used[p.name]?.any { hypot(it.x - p.mx, it.y - p.my) < 320 * unit } == true) continue
            // The text as a row of circles: cheap to test against other rotated texts.
            val r = p.th / 2
            val dx = cos(p.angle); val dy = sin(p.angle)
            val n = max(1, kotlin.math.ceil(p.tw / r).toInt())
            val circles = (0..n).map { i ->
                val t = (i.toFloat() / n - 0.5f) * (p.tw - r)
                Disc(p.mx + dx * t, p.my + dy * t, r)
            }
            if (circles.any { c -> taken.any { hypot(it.x - c.x, it.y - c.y) < it.r + r } }) continue
            taken.addAll(circles)
            used.getOrPut(p.name) { ArrayList() }.add(PointF2(p.mx, p.my))
            drawn++
            cv.save()
            cv.translate(p.mx, p.my)
            cv.rotate(Math.toDegrees(p.angle.toDouble()).toFloat())
            val x = -p.tw / 2
            val y = -p.th / 2 - fill.fontMetrics.ascent
            cv.drawText(p.name, x, y, halo)
            cv.drawText(p.name, x, y, fill)
            cv.restore()
        }
    }

    private class Run(val mx: Float, val my: Float, val angle: Float, val length: Float)

    /** The longest nearly straight part of a road inside [area]; the angle keeps the text upright. */
    private fun longestStraightRun(pts: List<PointF2>, area: RectF): Run? {
        var bestA: PointF2? = null; var bestB: PointF2? = null; var bestLen = 0f
        var start: PointF2? = null
        var end = PointF2(0f, 0f)
        var dir = 0f
        fun close() {
            val s = start ?: return
            val l = hypot(end.x - s.x, end.y - s.y)
            if (l > bestLen) { bestLen = l; bestA = s; bestB = end }
            start = null
        }
        for (i in 1 until pts.size) {
            val seg = clip(pts[i - 1], pts[i], area)
            if (seg == null) { close(); continue }
            val d = atan2(seg.second.y - seg.first.y, seg.second.x - seg.first.x)
            if (start != null) {
                val turn = abs(atan2(sin(d - dir), cos(d - dir)))
                if (turn > 0.28 || hypot(seg.first.x - end.x, seg.first.y - end.y) > 1) close()
            }
            if (start == null) { start = seg.first; dir = d }
            end = seg.second
        }
        close()
        val a = bestA ?: return null
        val b = bestB ?: return null
        if (bestLen <= 1f) return null
        var angle = atan2(b.y - a.y, b.x - a.x)
        if (angle > Math.PI / 2) angle -= Math.PI.toFloat() else if (angle <= -Math.PI / 2) angle += Math.PI.toFloat()
        return Run((a.x + b.x) / 2, (a.y + b.y) / 2, angle, bestLen)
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
