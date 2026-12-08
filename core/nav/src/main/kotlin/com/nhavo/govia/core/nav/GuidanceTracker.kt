package com.nhavo.govia.core.nav

import com.nhavo.govia.core.model.RouteResult
import com.nhavo.govia.core.model.LatLon
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Swift `Double.rounded()`: half away from zero. */
internal fun roundHalfAway(v: Double): Int = if (v >= 0) floor(v + 0.5).toInt() else -floor(-v + 0.5).toInt()

/**
 * Progress along a route and what to announce (port of iOS `GuidanceTracker`). Pure logic: feed GPS fixes
 * to [update]; the app turns the returned [Event]s into notifications and voice.
 */
class GuidanceTracker(
    val route: RouteResult,
    private val farMeters: Double = 300.0,
    private val nearMeters: Double = 60.0,
    /** Distance from the route that counts as off route, after [offRouteFixes] fixes in a row. */
    private val offRouteMeters: Double = 50.0,
    private val offRouteFixes: Int = 3,
) {
    sealed interface Event {
        /** [meters] before turn [turn] (rounded to 10 m). */
        data class Approaching(val turn: Int, val meters: Int) : Event
        /** The turn is right ahead. */
        data class TurnNow(val turn: Int) : Event
        data object OffRoute : Event
        data object Arrived : Event
    }

    /** Distance along the route of each coordinate, and of each turn. */
    val along: DoubleArray
    val turnAlong: DoubleArray

    /** Metres travelled along the route so far. */
    var progress: Double = 0.0
        private set
    var nextTurn: Int? = null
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
        along = DoubleArray(c.size) { i ->
            if (i > 0) total += meters(c[i - 1], c[i])
            total
        }
        // Each turn sits at the closest route point, searching forward so turns stay in order.
        var from = 0
        turnAlong = DoubleArray(route.turns.size) { k ->
            if (c.isEmpty()) return@DoubleArray 0.0
            var best = from
            var bestDistance = Double.MAX_VALUE
            for (i in from until c.size) {
                val d = meters(c[i], route.turns[k].location)
                if (d < bestDistance) { bestDistance = d; best = i }
            }
            from = best
            along[best]
        }
        nextTurn = if (route.turns.isEmpty()) null else 0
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
                events.add(Event.OffRoute)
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
            events.add(Event.Arrived)
            return events
        }
        val turn = nextTurn ?: return events
        val distance = turnAlong[turn] - progress
        if (route.turns[turn].direction == "arrive") {
            // "Arriving" is announced once, at the far distance; arrival itself comes above.
            if (distance <= farMeters && turn !in announcedFar) {
                announcedFar.add(turn)
                events.add(Event.Approaching(turn, round10(distance)))
            }
            return events
        }
        if (distance <= nearMeters) {
            if (turn !in announcedNear) {
                announcedNear.add(turn)
                announcedFar.add(turn)
                events.add(Event.TurnNow(turn))
            }
        } else if (distance <= farMeters && turn !in announcedFar) {
            announcedFar.add(turn)
            events.add(Event.Approaching(turn, round10(distance)))
        }
        return events
    }

    /** Lets off-route be reported again (e.g. after a failed reroute while still off the route). */
    fun rearmOffRoute() {
        offReported = false
        offCount = 0
    }

    /** Title and body of the notification for an event. */
    fun text(event: Event, destinationName: String, vietnamese: Boolean): Pair<String, String> {
        fun l(vi: String, en: String) = if (vietnamese) vi else en
        fun street(turn: Int): String {
            val name = route.turns[turn].street
            return if (name.isEmpty()) "" else l("vào $name", "onto $name")
        }
        return when (event) {
            is Event.Approaching -> {
                val action = action(route.turns[event.turn].direction, vietnamese)
                val title = l("Sau ${event.meters} m: $action", "In ${event.meters} m: $action")
                if (route.turns[event.turn].direction == "arrive") title to destinationName else title to street(event.turn)
            }
            is Event.TurnNow -> {
                val action = action(route.turns[event.turn].direction, vietnamese)
                (capitalized(action) + l(" ngay", " now")) to street(event.turn)
            }
            Event.OffRoute -> l("Lệch đường", "Off route") to l("Đang tìm đường mới...", "Finding a new route...")
            Event.Arrived -> l("Đã đến nơi", "Arrived") to destinationName
        }
    }

    companion object {
        fun action(direction: String, vietnamese: Boolean): String = when (direction) {
            "left" -> if (vietnamese) "rẽ trái" else "turn left"
            "right" -> if (vietnamese) "rẽ phải" else "turn right"
            "sharp_left" -> if (vietnamese) "rẽ gắt trái" else "sharp left"
            "sharp_right" -> if (vietnamese) "rẽ gắt phải" else "sharp right"
            "uturn" -> if (vietnamese) "quay đầu" else "make a U-turn"
            "arrive" -> if (vietnamese) "tới nơi" else "arrive"
            else -> if (vietnamese) "đi thẳng" else "go straight"
        }

        fun capitalized(text: String): String =
            if (text.isEmpty()) text else text.substring(0, text.offsetByCodePoints(0, 1)).uppercase() + text.substring(text.offsetByCodePoints(0, 1))

        fun round10(meters: Double): Int = max(10, roundHalfAway(meters / 10) * 10)

        // Local flat-earth metres; fine at city scale.
        fun meters(a: LatLon, b: LatLon): Double {
            val k = 111_320.0
            val dx = (b.lon - a.lon) * k * cos(Math.toRadians(a.lat))
            val dy = (b.lat - a.lat) * k
            return hypot(dx, dy)
        }

        /** Distance from [p] to segment a-b, and how far along it (0..1) the closest point is. */
        fun project(p: LatLon, a: LatLon, b: LatLon): Pair<Double, Double> {
            val k = 111_320.0
            val c = cos(Math.toRadians(a.lat))
            val bx = (b.lon - a.lon) * k * c
            val by = (b.lat - a.lat) * k
            val px = (p.lon - a.lon) * k * c
            val py = (p.lat - a.lat) * k
            val len2 = bx * bx + by * by
            val t = if (len2 > 0) max(0.0, min(1.0, (px * bx + py * by) / len2)) else 0.0
            return hypot(px - t * bx, py - t * by) to t
        }

        /** "250 m" / "1,2 km". */
        fun distanceText(meters: Double): String =
            if (meters < 1000) "${roundHalfAway(meters / 10) * 10} m"
            else String.format(java.util.Locale.ROOT, "%.1f km", meters / 1000).replace('.', ',')

        fun durationText(seconds: Double, vietnamese: Boolean): String {
            val minutes = max(1, roundHalfAway(seconds / 60))
            if (minutes < 60) return if (vietnamese) "$minutes phút" else "$minutes min"
            return if (vietnamese) "${minutes / 60} giờ ${minutes % 60} phút" else "${minutes / 60} h ${minutes % 60} min"
        }
    }
}
