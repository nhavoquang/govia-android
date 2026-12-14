package com.nhavo.govia.core.nav

import com.nhavo.govia.core.model.RouteTurn

/**
 * What to say and when (port of the logic of iOS `VoiceGuidance`, d02126e): about 300 m and 60 m before
 * each turn, once each, plus arrival and off route. The app speaks the returned text with TextToSpeech
 * (vi-VN / en-US) and owns the on/off setting.
 */
class VoicePrompts {
    private val announcedFar = HashSet<Int>()
    private val announcedNear = HashSet<Int>()
    private var announcedArrival = false
    private var lastOffRouteMs = Long.MIN_VALUE

    fun reset() {
        announcedFar.clear()
        announcedNear.clear()
        announcedArrival = false
        lastOffRouteMs = Long.MIN_VALUE
    }

    /** Text to speak now for this turn progress, or null. */
    fun update(turnIndex: Int, turn: RouteTurn, distanceMeters: Double, vietnamese: Boolean): String? {
        if (turn.direction == "arrive") {
            if (distanceMeters <= 35 && !announcedArrival) {
                announcedArrival = true
                return pick(vietnamese, "Bạn đã đến nơi.", "You have arrived at your destination.")
            }
            return null
        }
        if (distanceMeters <= 70 && turnIndex !in announcedNear) {
            announcedNear += turnIndex
            announcedFar += turnIndex
            return phraseNow(turn, vietnamese)
        } else if (distanceMeters <= 320 && distanceMeters > 110 && turnIndex !in announcedFar) {
            announcedFar += turnIndex
            val rounded = maxOf(100, (distanceMeters / 50.0).roundInt() * 50)
            return phraseFar(turn, rounded, vietnamese)
        }
        return null
    }

    /** "Off route" at most every 15 s. */
    fun offRoute(nowMs: Long, vietnamese: Boolean): String? {
        if (lastOffRouteMs != Long.MIN_VALUE && nowMs - lastOffRouteMs <= 15_000) return null
        lastOffRouteMs = nowMs
        return pick(vietnamese, "Bạn đang đi lệch đường, đang tìm đường mới.", "Off route, recalculating.")
    }

    companion object {
        fun phraseFar(turn: RouteTurn, meters: Int, vietnamese: Boolean): String {
            val action = actionText(turn.direction, vietnamese)
            return if (vietnamese) {
                if (turn.street.isEmpty()) "Còn $meters mét nữa, $action." else "Còn $meters mét nữa, $action vào ${turn.street}."
            } else {
                if (turn.street.isEmpty()) "In $meters meters, $action." else "In $meters meters, $action onto ${turn.street}."
            }
        }

        fun phraseNow(turn: RouteTurn, vietnamese: Boolean): String {
            val action = capitalizedFirst(actionText(turn.direction, vietnamese))
            return if (vietnamese) {
                if (turn.street.isEmpty()) "$action." else "$action vào ${turn.street}."
            } else {
                if (turn.street.isEmpty()) "$action now." else "$action onto ${turn.street}."
            }
        }

        fun actionText(dir: String, vietnamese: Boolean): String = when (dir) {
            "left" -> pick(vietnamese, "rẽ trái", "turn left")
            "right" -> pick(vietnamese, "rẽ phải", "turn right")
            "sharp_left" -> pick(vietnamese, "rẽ ngoặt trái", "make a sharp left")
            "sharp_right" -> pick(vietnamese, "rẽ ngoặt phải", "make a sharp right")
            "uturn", "uturn_left" -> pick(vietnamese, "quay đầu sang trái", "make a left U-turn")
            "uturn_right" -> pick(vietnamese, "quay đầu sang phải", "make a right U-turn")
            "rb1" -> pick(vietnamese, "vào vòng xuyến, rẽ ra lối thứ nhất", "enter the roundabout and take the first exit")
            "rb2" -> pick(vietnamese, "vào vòng xuyến, rẽ ra lối thứ hai", "enter the roundabout and take the second exit")
            "rb3" -> pick(vietnamese, "vào vòng xuyến, rẽ ra lối thứ ba", "enter the roundabout and take the third exit")
            "rb4" -> pick(vietnamese, "vào vòng xuyến, rẽ ra lối thứ tư", "enter the roundabout and take the fourth exit")
            else -> pick(vietnamese, "đi thẳng", "continue straight")
        }
    }
}
