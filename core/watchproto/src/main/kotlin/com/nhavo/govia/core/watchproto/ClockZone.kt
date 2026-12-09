package com.nhavo.govia.core.watchproto

import kotlin.math.max
import kotlin.math.min

/**
 * Where the watch's time pill may sit: the right-hand strip of the screen, kept fully inside the visible face
 * (rounded corners on the Fit, the circle on round watches). Port of iOS `ClockZone` (ClockPositionPicker.swift,
 * d02126e); `ClockZoneGoldenTest` compares it with the Swift code.
 */
object ClockZone {
    /** Screen size in watch pixels used for the geometry (Fit 4 is 408 × 480; round faces are square). */
    fun screen(shape: WatchConfig.FaceShape): Pair<Double, Double> =
        if (shape == WatchConfig.FaceShape.RECTANGLE) 408.0 to 480.0 else 466.0 to 466.0

    /** Gap kept between the pill and the screen edge. */
    const val MARGIN = 6.0
    /** The strip starts at this fraction of the width. */
    const val STRIP_START = 0.66

    fun defaultPoint(shape: WatchConfig.FaceShape): Frac =
        if (shape == WatchConfig.FaceShape.RECTANGLE) Frac(0.775, 0.046) else Frac(0.70, 0.20)

    /**
     * Moves a wanted centre (fractions of the screen) to where the watch will really draw it: keep it in the
     * right-hand strip above the bottom panel, slide left then towards the middle until the whole pill is
     * inside the face, and drop it below the status label if it would cover it.
     */
    fun clamp(wanted: Frac, shape: WatchConfig.FaceShape): Frac {
        val (w, h) = screen(shape)
        val minX = (STRIP_START * w).swiftRounded() + 38
        val maxX = w - 44
        val minY = 21.0
        val maxY = h - (0.3 * h).swiftRounded() - 19
        var x = min(max((wanted.x * w).swiftRounded(), minX), maxX)
        var y = min(max((wanted.y * h).swiftRounded(), minY), maxY)
        val mid = (h / 2).swiftRounded()
        repeat(2) {
            while (!fits(x, y, shape) && x > minX) x = max(minX, x - 2)
            while (!fits(x, y, shape) && y != mid) y = if (y < mid) min(mid, y + 2) else max(mid, y - 2)
            // Status label ("Lệch đường…") band: y 38–66, up to W/2 + 135.
            if (y - 15 < 66 && y + 15 > 38 && x - 38 < w / 2 + 135) y = 85.0
        }
        return Frac(x / w, y / h)
    }

    private val offsets = listOf(
        38.0 to 0.0, -38.0 to 0.0, 34.0 to 11.0, 34.0 to -11.0, -34.0 to 11.0, -34.0 to -11.0,
        23.0 to 15.0, 23.0 to -15.0, -23.0 to 15.0, -23.0 to -15.0, 0.0 to 15.0, 0.0 to -15.0,
    )

    /** iOS `hypot` of CoreGraphics values. */
    private fun hyp(a: Double, b: Double) = kotlin.math.hypot(a, b)

    /** True when the pill's rounded outline centred at ([cx], [cy]) (watch pixels) is inside the face. */
    fun fits(cx: Double, cy: Double, shape: WatchConfig.FaceShape): Boolean {
        val (w, h) = screen(shape)
        val points = offsets.map { (dx, dy) -> (cx + dx) to (cy + dy) }
        return when (shape) {
            WatchConfig.FaceShape.ROUND -> {
                val r = w / 2 - MARGIN
                points.all { (px, py) -> hyp(px - w / 2, py - h / 2) <= r }
            }
            WatchConfig.FaceShape.RECTANGLE -> {
                val r = w * 0.18   // corner radius of the Fit screen
                points.all { (px, py) ->
                    if (px < MARGIN || px > w - MARGIN || py < MARGIN || py > h - MARGIN) return@all false
                    val qx = if (px < r) r else if (px > w - r) w - r else px
                    val qy = if (py < r) r else if (py > h - r) h - r else py
                    hyp(px - qx, py - qy) <= r - MARGIN
                }
            }
        }
    }
}
