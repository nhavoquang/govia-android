package com.nhavo.govia.core.watchproto

import kotlin.math.max
import kotlin.math.min

/** A point as fractions of the watch screen (0..1), like iOS `CGPoint` in `WatchSettings`. */
data class Frac(val x: Double, val y: Double)

/**
 * Watch app settings, edited on the phone and sent to the watch as `{"t":"cfg",...}` before every route.
 * Port of the values and `message` of govia-ios `WatchSettings.swift` (d02126e); defaults are the iOS defaults.
 * Storage (DataStore) and the settings screen come in M4.
 */
data class WatchConfig(
    val showClock: Boolean = true,
    val clockRect: Frac = Frac(0.775, 0.046),
    val clockRound: Frac = Frac(0.70, 0.20),
    val hudTripRect: Frac = Frac(0.16, 0.42),
    val hudSlRect: Frac = Frac(0.17, 0.75),
    val hudExt1Rect: Frac = Frac(0.85, 0.22),
    val hudExt2Rect: Frac = Frac(0.85, 0.40),
    val hudTripRound: Frac = Frac(0.20, 0.42),
    val hudSlRound: Frac = Frac(0.22, 0.72),
    val hudExt1Round: Frac = Frac(0.80, 0.28),
    val hudExt2Round: Frac = Frac(0.80, 0.46),
    /** Shape used for the HUD layout and the preview: rectangle (Fit) or round (GT). */
    val faceShape: FaceShape = FaceShape.RECTANGLE,
    /** Shape of the watch that is (or was last) connected, null when its name does not tell ([FaceShape.ofWatchNamed]). */
    val connectedShape: FaceShape? = null,
    val autoStart: Boolean = true,
    val vibrate: Boolean = true,
    val keepScreenOn: Boolean = true,
    /** 0 near, 1 medium, 2 far. */
    val zoom: Int = 0,
    /** "dark" or "light". */
    val theme: String = "light",
    val roadDetail: RoadDetail = RoadDetail.LIGHT,
    /** GT-only options; ignored unless roadDetail is FULL. */
    val showBlocks: Boolean = false,
    val showAlerts: Boolean = true,
    val showZoomCtrl: Boolean = false,
    /** 0 = live stream `vp` (default), 1 = offline city tiles + auto fallback. */
    val mapMode: Int = 0,
    /**
     * What the watch shows while navigating (iOS `WatchViewMode`). iOS defaults to 2D HD; Android stays on 2D Vector
     * until the picture pipeline is finished ([PICTURE_MODE_READY]).
     */
    val viewMode: ViewMode = ViewMode.VECTOR_2D,
    /** Map style of the 2D HD pictures. */
    val hdStyle: HdMapStyle = HdMapStyle.LIGHT_MODERN,
    /** 2D vector frame interval: index into [VEC_DT_TABLE] (0 auto, 1 = 10 FPS, 2 = 3-4 FPS). */
    val vecDt: Int = 0,
    /** Wrist angle offset in degrees, -90..90. */
    val wristOffsetDeg: Int = 0,
) {
    enum class FaceShape {
        RECTANGLE, ROUND;

        companion object {
            /** Shape of a Huawei watch by its name in Huawei Health ("HUAWEI WATCH GT 5-1A2"); null if unknown. */
            fun ofWatchNamed(name: String): FaceShape? {
                fun has(p: String) = Regex(p, RegexOption.IGNORE_CASE).containsMatchIn(name)
                if (has("\\b(fit|band|watch d[0-9]?)\\b|\\bfit ?[0-9]")) return RECTANGLE
                if (has("\\bgt\\b|\\bgt ?[0-9]|\\bultimate\\b|\\bwatch [3-9]\\b")) return ROUND
                return null
            }
        }
    }

    enum class RoadDetail(val value: Int) { LIGHT(0), MEDIUM(1), FULL(2) }

    /** Raw value = what iOS stores and the watch page numbers use (0 nav, 1 nav25, 3 navpic). */
    enum class ViewMode(val raw: Int) { VECTOR_2D(0), COCKPIT_25D(1), TEXT_ONLY(2), BIG_PICTURE(3) }

    enum class HdMapStyle(val isLight: Boolean) {
        DARK_SIMPLE(false), DARK_MODERN(false), LIGHT_MODERN(true), LIGHT_SIMPLE(true), SATELLITE(false)
    }

    /** The watch that is connected, else the shape picked in settings. */
    val watchShape: FaceShape get() = connectedShape ?: faceShape

    val gameMode25D: Boolean get() = viewMode == ViewMode.COCKPIT_25D

    /** Modes offered in settings: round (GT) watches hide 2D Vector (LiteOS canvas runs out of memory). */
    val availableModes: List<ViewMode>
        get() = (if (watchShape == FaceShape.ROUND) listOf(ViewMode.COCKPIT_25D, ViewMode.BIG_PICTURE, ViewMode.TEXT_ONLY)
        else listOf(ViewMode.VECTOR_2D, ViewMode.COCKPIT_25D, ViewMode.BIG_PICTURE)).filter { PICTURE_MODE_READY || it != ViewMode.BIG_PICTURE }

    /** Text-only page on round watches when Text (or the legacy 2D Vector) is chosen. */
    val textOnly: Boolean get() = watchShape == FaceShape.ROUND && (viewMode == ViewMode.TEXT_ONLY || viewMode == ViewMode.VECTOR_2D)

    /** Which page the watch opens: 0 nav 2D Vector, 1 nav25 2.5D, 2 navtx Text, 3 navpic 2D HD. */
    val modeOnWatch: Int get() = if (textOnly) 2 else if (viewMode == ViewMode.TEXT_ONLY) 0 else viewMode.raw

    /** The map comes as pictures drawn by the phone. */
    val bigPictureMode: Boolean get() = viewMode == ViewMode.BIG_PICTURE

    /** Minimum time between two map redraws on the watch; 0 = the watch picks it. */
    val dynamicFrameIntervalMs: Int get() = VEC_DT_TABLE[max(0, min(vecDt, VEC_DT_TABLE.size - 1))]
    val dynamicSmoothRadiusM: Int get() = if (roadDetail == RoadDetail.FULL) 240 else 160
    val dynamicMaxLabels: Int get() = if (roadDetail == RoadDetail.FULL) 6 else 3

    /** `{"t":"cfg",...}`; `lang` is the app language code, "vi" or "en". */
    fun message(lang: String): String {
        fun permille(p: Frac) = "[${(p.x * 1000).roundInt()},${(p.y * 1000).roundInt()}]"
        fun pm(v: Double) = max(0, min(1000, (v * 1000).roundInt()))
        val round = watchShape == FaceShape.ROUND
        val trip = if (round) hudTripRound else hudTripRect
        val sl = if (round) hudSlRound else hudSlRect
        val e1 = if (round) hudExt1Round else hudExt1Rect
        val e2 = if (round) hudExt2Round else hudExt2Rect
        val hud = "[${pm(trip.x)},${pm(trip.y)},${pm(sl.x)},${pm(sl.y)},${pm(e1.x)},${pm(e1.y)},${pm(e2.x)},${pm(e2.y)}]"
        val isGT = roadDetail == RoadDetail.FULL
        fun b(v: Boolean) = if (v) 1 else 0
        val wo = max(-90, min(90, wristOffsetDeg))
        // The same settings as the watch stores them (persist.js).
        fun pair(p: Frac) = "${(p.x * 1000).roundInt()};${(p.y * 1000).roundInt()}"
        val stored = listOf(
            listOf(b(vibrate), b(keepScreenOn), zoom, lang, b(autoStart), if (theme == "light") 1 else 0).joinToString(","),
            "${b(showClock)};${pair(clockRect)};${pair(clockRound)}", "0", "$wo",
            hud.drop(1).dropLast(1).replace(",", ";"), "$modeOnWatch",
        ).joinToString(",")
        return "{\"t\":\"cfg\",\"as\":${b(autoStart)},\"vb\":${b(vibrate)},\"ks\":${b(keepScreenOn)},\"zm\":$zoom," +
            "\"th\":\"$theme\",\"lg\":\"$lang\",\"ck\":${b(showClock)},\"cr\":${permille(clockRect)},\"cc\":${permille(clockRound)}," +
            "\"wo\":$wo,\"m\":$mapMode,\"g25\":$modeOnWatch,\"dt\":$dynamicFrameIntervalMs,\"smR\":$dynamicSmoothRadiusM," +
            "\"ml\":$dynamicMaxLabels,\"sb\":${b(isGT && showBlocks)},\"sa\":${b(isGT && showAlerts)},\"sz\":${b(isGT && showZoomCtrl)}," +
            "\"hud\":$hud,\"sv\":\"$stored\"}"
    }

    companion object {
        val VEC_DT_TABLE = listOf(0, 100, 280)

        /** 2D HD needs the phone to draw and send map pictures: the phone app draws (PictureRenderer) and sends (PicturePipeline) them; unverified on a real watch. */
        const val PICTURE_MODE_READY = true

        /** Route protocol version (`start.v`) this app speaks. */
        const val PROTOCOL_VERSION = 2

        /** Value of `cfg.pf` sent by this app. */
        const val PLATFORM_ANDROID = "android"

        /**
         * Adds the phone's platform declaration to a `cfg` message: `...,"pf":"android","pv":2}`.
         * The watch has one Wear Engine peer and cannot tell which app sent a message, so the phone
         * says who it is (PLAN M6). Watch 1.0.12 ignores keys it does not know, so this is safe today.
         * Only [pf] values made of letters are accepted, so the result stays valid JSON.
         */
        fun withPlatform(cfg: String, pf: String = PLATFORM_ANDROID, pv: Int = PROTOCOL_VERSION): String {
            require(cfg.startsWith("{\"t\":\"cfg\"") && cfg.endsWith("}")) { "not a cfg message" }
            require(pf.isNotEmpty() && pf.all { it in 'a'..'z' }) { "pf must be lower-case letters" }
            require(!cfg.contains("\"pf\":")) { "cfg already has pf" }
            return cfg.dropLast(1) + ",\"pf\":\"$pf\",\"pv\":$pv}"
        }
    }
}
