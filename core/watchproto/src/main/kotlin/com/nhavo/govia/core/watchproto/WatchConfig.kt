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
    val showClock: Boolean = false,
    val clockRect: Frac = Frac(0.775, 0.046),
    val clockRound: Frac = Frac(0.70, 0.20),
    val hudTripRect: Frac = Frac(0.16, 0.42),
    val hudSlRect: Frac = Frac(0.17, 0.75),
    val hudExt1Rect: Frac = Frac(0.16, 0.17),
    val hudExt2Rect: Frac = Frac(0.16, 0.62),
    val hudTripRound: Frac = Frac(0.20, 0.42),
    val hudSlRound: Frac = Frac(0.22, 0.72),
    val hudExt1Round: Frac = Frac(0.22, 0.22),
    val hudExt2Round: Frac = Frac(0.22, 0.58),
    /** Shape used for the HUD layout and the preview: rectangle (Fit) or round (GT). */
    val faceShape: FaceShape = FaceShape.RECTANGLE,
    val autoStart: Boolean = true,
    val vibrate: Boolean = true,
    val keepScreenOn: Boolean = true,
    /** 0 near, 1 medium, 2 far. */
    val zoom: Int = 0,
    /** "dark" or "light". */
    val theme: String = "dark",
    val roadDetail: RoadDetail = RoadDetail.LIGHT,
    /** GT-only options; ignored unless roadDetail is FULL. */
    val showBlocks: Boolean = false,
    val showAlerts: Boolean = false,
    val showZoomCtrl: Boolean = false,
    /** 0 = live stream `vp` (default), 1 = offline city tiles + auto fallback. */
    val mapMode: Int = 0,
    /** 2.5D cockpit perspective on the watch. */
    val gameMode25D: Boolean = false,
    /** Wrist angle offset in degrees, -90..90. */
    val wristOffsetDeg: Int = 0,
) {
    enum class FaceShape { RECTANGLE, ROUND }

    enum class RoadDetail(val value: Int) { LIGHT(0), MEDIUM(1), FULL(2) }

    /** Frame interval the watch should use (ms); lighter maps on Fit 3/4. */
    val dynamicFrameIntervalMs: Int
        get() = when (roadDetail) {
            RoadDetail.LIGHT -> 280
            RoadDetail.MEDIUM -> 240
            RoadDetail.FULL -> 180
        }
    val dynamicSmoothRadiusM: Int get() = if (roadDetail == RoadDetail.FULL) 240 else 160
    val dynamicMaxLabels: Int get() = if (roadDetail == RoadDetail.FULL) 6 else 3

    /** `{"t":"cfg",...}`; `lang` is the app language code, "vi" or "en". */
    fun message(lang: String): String {
        fun permille(p: Frac) = "[${(p.x * 1000).roundInt()},${(p.y * 1000).roundInt()}]"
        fun pm(v: Double) = max(0, min(1000, (v * 1000).roundInt()))
        val round = faceShape == FaceShape.ROUND
        val trip = if (round) hudTripRound else hudTripRect
        val sl = if (round) hudSlRound else hudSlRect
        val e1 = if (round) hudExt1Round else hudExt1Rect
        val e2 = if (round) hudExt2Round else hudExt2Rect
        val hud = "[${pm(trip.x)},${pm(trip.y)},${pm(sl.x)},${pm(sl.y)},${pm(e1.x)},${pm(e1.y)},${pm(e2.x)},${pm(e2.y)}]"
        val isGT = roadDetail == RoadDetail.FULL
        fun b(v: Boolean) = if (v) 1 else 0
        val wo = max(-90, min(90, wristOffsetDeg))
        return "{\"t\":\"cfg\",\"as\":${b(autoStart)},\"vb\":${b(vibrate)},\"ks\":${b(keepScreenOn)},\"zm\":$zoom," +
            "\"th\":\"$theme\",\"lg\":\"$lang\",\"ck\":${b(showClock)},\"cr\":${permille(clockRect)},\"cc\":${permille(clockRound)}," +
            "\"wo\":$wo,\"m\":$mapMode,\"g25\":${b(gameMode25D)},\"dt\":$dynamicFrameIntervalMs,\"smR\":$dynamicSmoothRadiusM," +
            "\"ml\":$dynamicMaxLabels,\"sb\":${b(isGT && showBlocks)},\"sa\":${b(isGT && showAlerts)},\"sz\":${b(isGT && showZoomCtrl)}," +
            "\"hud\":$hud}"
    }

    companion object {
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
