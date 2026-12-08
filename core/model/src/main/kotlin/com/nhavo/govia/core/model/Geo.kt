package com.nhavo.govia.core.model

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    /**
     * Great-circle distance in metres (haversine, mean Earth radius). Stands in for iOS
     * `CLLocation.distance(from:)`, whose formula Apple does not publish; the golden generators in
     * `tools/ios-golden` use this same formula so the Kotlin ports compare bit for bit.
     */
    fun distanceMeters(a: LatLon, b: LatLon): Double {
        val r = 6_371_000.0
        val p1 = a.lat * Math.PI / 180
        val p2 = b.lat * Math.PI / 180
        val dLat = (b.lat - a.lat) * Math.PI / 180
        val dLon = (b.lon - a.lon) * Math.PI / 180
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(p1) * cos(p2) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * asin(min(1.0, sqrt(h)))
    }
}
