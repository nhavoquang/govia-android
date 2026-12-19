package com.nhavo.govia.core.watchproto

import com.nhavo.govia.core.model.LatLon
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

/** Small helpers of the 2D HD picture pipeline (ports of the helpers in iOS `NavModel` and `WatchMapSnapshotter`). */
object WatchPictureSupport {
    /** 2 gives 2x2 screen pixels per image pixel (universal); 1.5 gives crisp HD+ on Watch 1000108+. */
    const val FULL_SCALE = 2
    const val HI_RES_SCALE = 1.5
    const val METERS_PER_DEGREE = 111_320.0

    /** Screen of the watch in pixels: round (GT) 466 x 466, Fit 408 x 480. */
    fun screenSize(round: Boolean): Pair<Int, Int> = if (round) 466 to 466 else 408 to 480

    /** Visible ground height of the whole screen in metres; [zoom] 0 near, 1 medium, 2 far. */
    fun visibleHeightM(zoom: Int): Double = when (zoom) { 0 -> 300.0; 1 -> 450.0; else -> 700.0 }

    private fun lonMeters(originLat: Double) = max(10_000.0, cos(originLat * Math.PI / 180) * METERS_PER_DEGREE)

    fun meters(c: LatLon, origin: LatLon) =
        WatchPicturePlan.Point((c.lon - origin.lon) * lonMeters(origin.lat), (c.lat - origin.lat) * METERS_PER_DEGREE)

    fun coordinate(p: WatchPicturePlan.Point, origin: LatLon) =
        LatLon(origin.lat + p.y / METERS_PER_DEGREE, origin.lon + p.x / lonMeters(origin.lat))

    /** [c] moved [meters] towards [headingDeg]. */
    fun moved(c: LatLon, headingDeg: Double, meters: Double): LatLon {
        val rad = headingDeg * Math.PI / 180
        return LatLon(c.lat + cos(rad) * meters / METERS_PER_DEGREE,
            c.lon + kotlin.math.sin(rad) * meters / (cos(c.lat * Math.PI / 180) * METERS_PER_DEGREE))
    }

    /** The plan of pictures for the route as the watch has it. */
    fun plan(route: WatchRoute, geometry: WatchPicturePlan.Geometry, tiltDeg: Double = 0.0, rotStep: Double = 15.0): WatchPicturePlan? {
        if (route.route.size < 2) return null
        // `cum` keeps the route's own measure (110 540 m per degree), which the position packets use too.
        val cum = DoubleArray(route.route.size)
        for (i in 1 until route.route.size) {
            cum[i] = cum[i - 1] + hypot((route.route[i].x - route.route[i - 1].x).toDouble(), (route.route[i].y - route.route[i - 1].y).toDouble())
        }
        val line = route.route.map { WatchPicturePlan.Point(it.x.toDouble(), it.y * METERS_PER_DEGREE / 110_540) }
        return WatchPicturePlan.create(line, cum, geometry, tiltDeg, rotStep)
    }

    /** The place part of a `pic` message (`z c h q w x s r`). */
    fun place(width: Int, height: Int, center: LatLon, headingDeg: Double, geometry: WatchPicturePlan.Geometry,
              start: Double, path: List<Int>, zCode: Int = FULL_SCALE): String {
        val q = Math.round(geometry.metersPerPixel * 1000)
        val h = Math.round(headingDeg).toInt() % 360
        return String.format(java.util.Locale.ROOT, "\"z\":%d,\"c\":[%.6f,%.6f],\"h\":%d,\"q\":%d,\"w\":%d,\"x\":%d,\"s\":%d",
            zCode, center.lat, center.lon, h, q, width, height, start.toInt()) +
            (if (path.isEmpty()) "" else ",\"r\":[" + path.joinToString(",") + "]")
    }
}
