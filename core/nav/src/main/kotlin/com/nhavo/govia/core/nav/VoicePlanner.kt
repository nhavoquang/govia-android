package com.nhavo.govia.core.nav

import com.nhavo.govia.core.model.RouteTurn
/**
 * Decides WHAT to say and WHEN (port of the logic in iOS `VoiceGuidance`); the speech engine
 * (Android TextToSpeech) lives in the app. Returns the text to speak, or null for nothing.
 */
class VoicePlanner(var vietnamese: Boolean = true) {
    private val announcedFar = HashSet<Int>()
    private val announcedNear = HashSet<Int>()
    private var announcedArrival = false
    private var lastOffRouteMs = Long.MIN_VALUE / 2

    fun reset() {
        announcedFar.clear()
        announcedNear.clear()
        announcedArrival = false
        lastOffRouteMs = Long.MIN_VALUE / 2
    }

    /** Evaluates current turn progress: speaks at ~300 m and ~60 m without repeating. */
    fun update(turnIndex: Int, turn: RouteTurn, distanceMeters: Double): String? {
        if (turn.direction == "arrive") {
            if (distanceMeters <= 35 && !announcedArrival) {
                announcedArrival = true
                return if (vietnamese) "Bạn đã đến nơi." else "You have arrived at your destination."
            }
            return null
        }
        if (distanceMeters <= 70 && turnIndex !in announcedNear) {
            announcedNear.add(turnIndex)
            announcedFar.add(turnIndex)
            return phraseNow(turn)
        }
        if (distanceMeters <= 320 && distanceMeters > 110 && turnIndex !in announcedFar) {
            announcedFar.add(turnIndex)
            return phraseFar(turn, maxOf(100, roundHalfAway(distanceMeters / 50.0) * 50))
        }
        return null
    }

    /** At most once every 15 s. */
    fun offRoute(nowMs: Long): String? {
        if (nowMs - lastOffRouteMs <= 15_000) return null
        lastOffRouteMs = nowMs
        return if (vietnamese) "Bạn đang đi lệch đường, đang tìm đường mới." else "Off route, recalculating."
    }

    private fun phraseFar(turn: RouteTurn, meters: Int): String {
        val action = actionText(turn.direction)
        return if (vietnamese) {
            if (turn.street.isEmpty()) "Còn $meters mét nữa, $action." else "Còn $meters mét nữa, $action vào ${turn.street}."
        } else {
            if (turn.street.isEmpty()) "In $meters meters, $action." else "In $meters meters, $action onto ${turn.street}."
        }
    }

    private fun phraseNow(turn: RouteTurn): String {
        val action = GuidanceTracker.capitalized(actionText(turn.direction))
        return if (vietnamese) {
            if (turn.street.isEmpty()) "$action." else "$action vào ${turn.street}."
        } else {
            if (turn.street.isEmpty()) "$action now." else "$action onto ${turn.street}."
        }
    }

    private fun actionText(dir: String): String = when (dir) {
        "left" -> if (vietnamese) "rẽ trái" else "turn left"
        "right" -> if (vietnamese) "rẽ phải" else "turn right"
        "sharp_left" -> if (vietnamese) "rẽ ngoặt trái" else "make a sharp left"
        "sharp_right" -> if (vietnamese) "rẽ ngoặt phải" else "make a sharp right"
        "uturn" -> if (vietnamese) "quay đầu xe" else "make a U-turn"
        else -> if (vietnamese) "đi thẳng" else "continue straight"
    }
}
