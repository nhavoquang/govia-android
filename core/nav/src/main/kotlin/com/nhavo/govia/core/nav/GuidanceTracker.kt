package com.nhavo.govia.core.nav

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.model.RouteResult
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Turn-by-turn progress on the phone (port of iOS `GuidanceTracker` in PhoneGuidance.swift, d02126e).
 * Pure logic: the app feeds GPS fixes and shows / speaks the returned events
 * (Huawei Health mirrors phone notifications to the watch, so this also works without the GoVia watch app).
 */
class GuidanceTracker(val route: RouteResult) {
    sealed interface Event {
        /** [meters] before turn [turn] (rounded to 10 m). */
        data class Approaching(val turn: Int, val meters: Int) : Event
        /** The turn is right ahead. */
        data class TurnNow(val turn: Int) : Event
        data object OffRoute : Event
        data object Arrived : Event
    }

    var farMeters = 300.0
    var nearMeters = 60.0
    /** Distance from the route that counts as off route, after [offRouteFixes] fixes in a row. */
    var offRouteMeters = 50.0
    var offRouteFixes = 3

    /** Distance along the route of each coordinate, and of each turn. */
    val along: List<Double>
    val turnAlong: List<Double>

    /** Metres travelled along the route so far. */
    var progress = 0.0
        private set
    var nextTurn: Int? = if (route.turns.isEmpty()) null else 0
        private set

    private var segment = 0
    private val announcedFar = HashSet<Int>()
    private val announcedNear = HashSet<Int>()
    private var offCount = 0
    private var offReported = false
    private var arrivedReported = false

    init {
        val c = route.coordinates
        var total = 0.0
        along = c.indices.map { i ->
            if (i > 0) total += meters(c[i - 1], c[i])
            total
        }
        // Each turn sits at the closest route point, searching forward so turns stay in order.
        var from = 0
        turnAlong = route.turns.map { turn ->
            if (c.isEmpty()) return@map 0.0
            var best = from
            var bestDistance = Double.MAX_VALUE
            for (i in from until c.size) {
                val d = meters(c[i], turn.location)
                if (d < bestDistance) { bestDistance = d; best = i }
            }
            from = best
            along[best]
        }
    }

    val totalMeters: Double get() = along.lastOrNull() ?: 0.0
    val remainingMeters: Double get() = max(0.0, totalMeters - progress)

    /** Metres to the next turn, if any. */
    val metersToNextTurn: Double? get() = nextTurn?.let { max(0.0, turnAlong[it] - progress) }

    /** Feeds one GPS fix; returns what should be announced. */
    fun update(position: LatLon, accuracy: Double = 10.0): List<Event> {
        val c = route.coordinates
        if (c.size < 2 || accuracy > 50 || arrivedReported) return emptyList()
        val events = ArrayList<Event>()

        // Project onto the route near where we were (look a little back, further ahead).
        val lo = max(0, segment - 5)
        val hi = min(c.size - 2, segment + 300)
        var bestDistance = Double.MAX_VALUE
        var bestAlong = progress
        var bestSegment = segment
        for (i in lo..hi) {
            val (d, t) = project(position, c[i], c[i + 1])
            if (d < bestDistance) {
                bestDistance = d
                bestSegment = i
                bestAlong = along[i] + t * (along[i + 1] - along[i])
            }
        }

        if (bestDistance > offRouteMeters) {
            offCount += 1
            if (offCount >= offRouteFixes && !offReported) {
                offReported = true
                events += Event.OffRoute
            }
            return events
        }
        offCount = 0
        offReported = false
        segment = bestSegment
        // GPS jitter must not move us backwards much.
        if (bestAlong > progress - 30) progress = max(progress, bestAlong)

        // Next turn = first one still ahead.
        nextTurn = turnAlong.indices.firstOrNull { turnAlong[it] > progress + 5 }

        if (remainingMeters <= 30) {
            arrivedReported = true
            events += Event.Arrived
            return events
        }
        val turn = nextTurn ?: return events
        val distance = turnAlong[turn] - progress
        if (route.turns[turn].direction == "arrive") {
            // "Arriving" is announced once, at the far distance; arrival itself comes above.
            if (distance <= farMeters && turn !in announcedFar) {
                announcedFar += turn
                events += Event.Approaching(turn, round10(distance))
            }
            return events
        }
        if (distance <= nearMeters) {
            if (turn !in announcedNear) {
                announcedNear += turn
                announcedFar += turn
                events += Event.TurnNow(turn)
            }
        } else if (distance <= farMeters && turn !in announcedFar) {
            announcedFar += turn
            events += Event.Approaching(turn, round10(distance))
        }
        return events
    }

    /** Lets off route be reported again (e.g. after a failed reroute while still off the route). */
    fun rearmOffRoute() {
        offReported = false
        offCount = 0
    }

    /** Title and body of the notification for an event. */
    fun text(event: Event, destinationName: String, vietnamese: Boolean): Pair<String, String> {
        fun street(turn: Int): String {
            val name = route.turns[turn].street
            return if (name.isEmpty()) "" else pick(vietnamese, "vào $name", "onto $name")
        }
        return when (event) {
            is Event.Approaching -> {
                val action = action(route.turns[event.turn].direction, vietnamese)
                val title = pick(vietnamese, "Sau ${event.meters} m: $action", "In ${event.meters} m: $action")
                if (route.turns[event.turn].direction == "arrive") title to destinationName else title to street(event.turn)
            }
            is Event.TurnNow -> {
                val action = action(route.turns[event.turn].direction, vietnamese)
                (capitalized(action) + pick(vietnamese, " ngay", " now")) to street(event.turn)
            }
            Event.OffRoute -> pick(vietnamese, "Lệch đường", "Off route") to pick(vietnamese, "Đang tìm đường mới...", "Finding a new route...")
            Event.Arrived -> pick(vietnamese, "Đã đến nơi", "Arrived") to destinationName
        }
    }

    /** One line for the app, e.g. "Rẽ phải sau 250 m · Trần Phú" (iOS `PhoneGuidance.statusLine`). */
    fun statusLine(vietnamese: Boolean): String? {
        val meters = metersToNextTurn ?: return null
        val t = route.turns[nextTurn ?: return null]
        val street = if (t.street.isEmpty()) "" else " · ${t.street}"
        return capitalized(action(t.direction, vietnamese)) + pick(vietnamese, " sau ", " in ") + NavText.distance(meters) + street
    }

    companion object {
        fun action(direction: String, vietnamese: Boolean): String = when (direction) {
            "left" -> pick(vietnamese, "rẽ trái", "turn left")
            "right" -> pick(vietnamese, "rẽ phải", "turn right")
            "sharp_left" -> pick(vietnamese, "rẽ gắt trái", "sharp left")
            "sharp_right" -> pick(vietnamese, "rẽ gắt phải", "sharp right")
            "uturn", "uturn_left" -> pick(vietnamese, "quay đầu trái", "make a left U-turn")
            "uturn_right" -> pick(vietnamese, "quay đầu phải", "make a right U-turn")
            "rb1" -> pick(vietnamese, "vào vòng xuyến, ra lối thứ nhất", "take the 1st roundabout exit")
            "rb2" -> pick(vietnamese, "vào vòng xuyến, ra lối thứ hai", "take the 2nd roundabout exit")
            "rb3" -> pick(vietnamese, "vào vòng xuyến, ra lối thứ ba", "take the 3rd roundabout exit")
            "rb4" -> pick(vietnamese, "vào vòng xuyến, ra lối thứ tư", "take the 4th roundabout exit")
            "arrive" -> pick(vietnamese, "tới nơi", "arrive")
            else -> pick(vietnamese, "đi thẳng", "go straight")
        }

        // Geometry: local flat-earth metres; fine at city scale.
        fun meters(a: LatLon, b: LatLon): Double {
            val k = 111_320.0
            val dx = (b.lon - a.lon) * k * cos(a.lat * Math.PI / 180)
            val dy = (b.lat - a.lat) * k
            return sqrt(dx * dx + dy * dy)
        }

        /** Distance from [p] to segment a–b, and how far along it (0…1) the closest point is. */
        fun project(p: LatLon, a: LatLon, b: LatLon): Pair<Double, Double> {
            val k = 111_320.0
            val c = cos(a.lat * Math.PI / 180)
            val bx = (b.lon - a.lon) * k * c
            val by = (b.lat - a.lat) * k
            val px = (p.lon - a.lon) * k * c
            val py = (p.lat - a.lat) * k
            val len2 = bx * bx + by * by
            val t = if (len2 > 0) max(0.0, min(1.0, (px * bx + py * by) / len2)) else 0.0
            val dx = px - t * bx
            val dy = py - t * by
            return sqrt(dx * dx + dy * dy) to t
        }

        fun capitalized(text: String): String = capitalizedFirst(text)

        fun round10(meters: Double): Int = max(10, (meters / 10).roundInt() * 10)
    }
}
