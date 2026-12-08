package com.nhavo.govia.core.watchproto

import com.nhavo.govia.core.model.LatLon

/** A point in integer metres relative to the route origin: x east, y north. */
data class XY(val x: Int, val y: Int)

/** The route as the watch draws it (port of iOS `WatchRoute`). */
data class WatchRoute(
    val origin: LatLon,
    val totalMeters: Int,
    val durationSeconds: Int,
    val route: List<XY>,
    val turns: List<Turn>,
    val roads: List<Road>,
    val names: List<Label> = emptyList(),
    /** River and lake outlines, clipped to the area around the route. */
    val water: List<List<XY>> = emptyList(),
    /** Parks, grass and woods, same format as water. */
    val green: List<List<XY>> = emptyList(),
    val places: List<Place> = emptyList(),
    /** Speed limits along the route; only changes are listed. */
    val speeds: List<SpeedAt> = emptyList(),
    val destinationName: String = "",
    /** Travel mode for the watch ETA: "moto" or "car". */
    val mode: String = "moto",
    /** Wrist angle offset in degrees. */
    val wristOffsetDeg: Int = 0,
) {
    data class Turn(val direction: String, val distance: Int, val street: String, /** index into `route` */ val at: Int)

    data class Road(/** 0 minor ... 3 primary */ val cls: Int, val points: List<XY>) {
        val major: Boolean get() = cls >= 2
    }

    /** A street name drawn along a stretch of its road (about 400 m). */
    data class Label(val name: String, val cls: Int, val path: List<XY>)

    /** kind: "a" area, "h" hospital, "f" fuel, "s" school, "m" market, "p" park, "l" landmark. */
    data class Place(val kind: String, val name: String, val x: Int, val y: Int)
}

/** A speed limit that starts `meters` along the route; `kmh` 0 = unknown. */
data class SpeedAt(val meters: Int, val kmh: Int)

/** A GPS fix, the fields of iOS `CLLocation` the packer reads. */
data class Fix(
    val lat: Double,
    val lon: Double,
    /** metres; <= 0 when unknown */
    val horizontalAccuracy: Double,
    /** degrees 0..360; < 0 when unknown */
    val course: Double,
    /** m/s; < 0 when unknown */
    val speed: Double,
    /** seconds since 1970 */
    val timestamp: Double,
)
