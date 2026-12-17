package com.nhavo.govia.core.model

/** A WGS84 coordinate (port of iOS `CLLocationCoordinate2D`). */
data class LatLon(val lat: Double, val lon: Double)

/** One road from OSM (port of iOS `RoadLine`). */
data class RoadLine(
    /** 0 service/minor, 1 residential, 2 secondary/tertiary, 3 primary/trunk/motorway. */
    val cls: Int,
    val name: String?,
    val points: List<LatLon>,
    /** Speed limit in km/h from the OSM `maxspeed` tag, when it is a plain number. */
    val maxspeed: Int? = null,
) {
    val major: Boolean get() = cls >= 2
}

/** A river or lake outline, or a park/grass/wood area (closed ring). Port of iOS `WaterArea`. */
data class WaterArea(val points: List<LatLon>)

/** A named point drawn as a small label (port of iOS `MapPlace`). */
data class MapPlace(
    /** "a" area, "h" hospital, "f" fuel, "s" school, "m" market, "p" park, "l" landmark. */
    val kind: String,
    val name: String,
    val location: LatLon,
)

/** A traffic light or speed camera from OSM (port of iOS `MapSignal`). */
data class MapSignal(val kind: Kind, val name: String, val location: LatLon) {
    enum class Kind { TRAFFIC_LIGHT, SPEED_CAMERA }
}

/** Map detail around a route (port of iOS `MapFeatures`, without traffic signals). */
data class MapFeatures(
    val roads: List<RoadLine> = emptyList(),
    val water: List<WaterArea> = emptyList(),
    /** Parks, grass and woods (closed rings). */
    val green: List<WaterArea> = emptyList(),
    val places: List<MapPlace> = emptyList(),
    /** Rivers, canals and streams (open polylines from MVT `waterway`). */
    val waterways: List<RoadLine> = emptyList(),
    /** Railway tracks (open polylines from MVT `transportation` class `rail`). */
    val railways: List<RoadLine> = emptyList(),
)

/** One maneuver: drive `distance` metres along the previous street, then do `direction` onto `street`. */
data class RouteTurn(
    /** left, right, sharp_left, sharp_right, straight, uturn, arrive */
    val direction: String,
    /** Metres from the previous maneuver to this one. */
    val distance: Double,
    /** Street name after the maneuver (destination name for "arrive"). */
    val street: String,
    val location: LatLon,
)

/**
 * Travel modes (port of iOS `TravelMode`). Both use the car profile of the free FOSSGIS OSRM server,
 * which has no motorbike profile; the watch uses the mode ([raw]) for its icon and ETA.
 */
enum class TravelMode(val raw: String) {
    MOTO("moto"),
    CAR("car");

    /** OSRM profile on routing.openstreetmap.de. */
    val osrmProfile: String get() = "car"
}

/** Where a route's path came from (port of iOS `RouteSource`; Android has no Apple Maps routes). */
enum class RouteSource { OSM, VALHALLA, VALHALLA_ONLINE }

/** A computed route (port of iOS `RouteResult`). */
data class RouteResult(
    val coordinates: List<LatLon>,
    /** Metres. */
    val distance: Double,
    /** Seconds. */
    val duration: Double,
    val turns: List<RouteTurn>,
    val source: RouteSource = RouteSource.OSM,
    /** Keeps the rider's choice when more routes are added to the list. */
    val id: String = java.util.UUID.randomUUID().toString(),
)
