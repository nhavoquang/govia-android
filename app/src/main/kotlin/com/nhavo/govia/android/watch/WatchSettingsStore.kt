package com.nhavo.govia.android.watch

import android.content.Context
import com.nhavo.govia.core.watchproto.Frac
import com.nhavo.govia.core.watchproto.WatchConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the Settings screen edits: the watch `cfg` plus two phone-side switches that shape the live stream. */
data class WatchPrefs(
    val config: WatchConfig = WatchConfig(),
    val showStreetNames: Boolean = false,
    val showSpeedLimit: Boolean = true,
)

/** Persists [WatchPrefs] in SharedPreferences (iOS: UserDefaults keys `watch.*`). */
class WatchSettingsStore(context: Context) {
    private val sp = context.getSharedPreferences("govia-watch", Context.MODE_PRIVATE)
    private val _prefs = MutableStateFlow(load())
    val prefs: StateFlow<WatchPrefs> = _prefs.asStateFlow()

    /** True when something changed since the last time the settings reached the watch. */
    private val _needsSync = MutableStateFlow(sp.getBoolean("needsSync", false))
    val needsSync: StateFlow<Boolean> = _needsSync.asStateFlow()

    fun update(change: (WatchPrefs) -> WatchPrefs) {
        val next = change(_prefs.value)
        if (next == _prefs.value) return
        _prefs.value = next
        save(next)
        markNeedsSync()
    }

    fun markNeedsSync() { _needsSync.value = true; sp.edit().putBoolean("needsSync", true).apply() }
    fun markSynced() { _needsSync.value = false; sp.edit().putBoolean("needsSync", false).apply() }

    private fun frac(key: String, default: Frac): Frac {
        val x = sp.getFloat("$key.x", Float.NaN)
        val y = sp.getFloat("$key.y", Float.NaN)
        return if (x.isNaN() || y.isNaN()) default else Frac(x.toDouble(), y.toDouble())
    }

    private fun load(): WatchPrefs {
        val d = WatchConfig()
        val config = d.copy(
            showClock = sp.getBoolean("showClock", d.showClock),
            clockRect = frac("clockRect", d.clockRect),
            clockRound = frac("clockRound", d.clockRound),
            hudTripRect = frac("hudTripRect", d.hudTripRect),
            hudSlRect = frac("hudSlRect", d.hudSlRect),
            hudExt1Rect = frac("hudExt1Rect", d.hudExt1Rect),
            hudExt2Rect = frac("hudExt2Rect", d.hudExt2Rect),
            hudTripRound = frac("hudTripRound", d.hudTripRound),
            hudSlRound = frac("hudSlRound", d.hudSlRound),
            hudExt1Round = frac("hudExt1Round", d.hudExt1Round),
            hudExt2Round = frac("hudExt2Round", d.hudExt2Round),
            faceShape = runCatching { WatchConfig.FaceShape.valueOf(sp.getString("faceShape", "") ?: "") }.getOrDefault(d.faceShape),
            autoStart = sp.getBoolean("autoStart", d.autoStart),
            vibrate = sp.getBoolean("vibrate", d.vibrate),
            keepScreenOn = sp.getBoolean("keepScreenOn", d.keepScreenOn),
            zoom = sp.getInt("zoom", d.zoom).coerceIn(0, 2),
            theme = if (sp.getString("theme", d.theme) == "light") "light" else "dark",
            roadDetail = WatchConfig.RoadDetail.entries.firstOrNull { it.value == sp.getInt("roadDetail", 0) } ?: d.roadDetail,
            showBlocks = sp.getBoolean("showBlocks", d.showBlocks),
            showAlerts = sp.getBoolean("showAlerts", d.showAlerts),
            showZoomCtrl = sp.getBoolean("showZoomCtrl", d.showZoomCtrl),
            mapMode = sp.getInt("mapMode", d.mapMode),
            viewMode = when {
                sp.contains("viewMode") -> WatchConfig.ViewMode.entries.firstOrNull { it.raw == sp.getInt("viewMode", 3) } ?: d.viewMode
                sp.contains("gameMode25D") -> if (sp.getBoolean("gameMode25D", false)) WatchConfig.ViewMode.COCKPIT_25D else d.viewMode
                else -> d.viewMode
            },
            hdStyle = runCatching { WatchConfig.HdMapStyle.valueOf(sp.getString("hdStyle", "") ?: "") }.getOrDefault(d.hdStyle),
            vecDt = sp.getInt("vecDt", d.vecDt).coerceIn(0, WatchConfig.VEC_DT_TABLE.size - 1),
            connectedShape = runCatching { WatchConfig.FaceShape.valueOf(sp.getString("connectedShape", "") ?: "") }.getOrNull(),
            wristOffsetDeg = sp.getInt("wristOffsetDeg", d.wristOffsetDeg).coerceIn(-90, 90),
        )
        return WatchPrefs(config, sp.getBoolean("showStreetNames", false), sp.getBoolean("showSpeedLimit", true))
    }

    private fun save(p: WatchPrefs) {
        val c = p.config
        val e = sp.edit()
        fun put(key: String, f: Frac) { e.putFloat("$key.x", f.x.toFloat()).putFloat("$key.y", f.y.toFloat()) }
        put("clockRect", c.clockRect); put("clockRound", c.clockRound)
        put("hudTripRect", c.hudTripRect); put("hudSlRect", c.hudSlRect)
        put("hudExt1Rect", c.hudExt1Rect); put("hudExt2Rect", c.hudExt2Rect)
        put("hudTripRound", c.hudTripRound); put("hudSlRound", c.hudSlRound)
        put("hudExt1Round", c.hudExt1Round); put("hudExt2Round", c.hudExt2Round)
        e
            .putBoolean("showClock", c.showClock)
            .putString("faceShape", c.faceShape.name)
            .putBoolean("autoStart", c.autoStart).putBoolean("vibrate", c.vibrate).putBoolean("keepScreenOn", c.keepScreenOn)
            .putInt("zoom", c.zoom).putString("theme", c.theme).putInt("roadDetail", c.roadDetail.value)
            .putBoolean("showBlocks", c.showBlocks).putBoolean("showAlerts", c.showAlerts).putBoolean("showZoomCtrl", c.showZoomCtrl)
            .putInt("mapMode", c.mapMode).putInt("viewMode", c.viewMode.raw).putString("hdStyle", c.hdStyle.name).putInt("vecDt", c.vecDt)
            .putString("connectedShape", c.connectedShape?.name).putInt("wristOffsetDeg", c.wristOffsetDeg)
            .putBoolean("showStreetNames", p.showStreetNames).putBoolean("showSpeedLimit", p.showSpeedLimit)
            .apply()
    }
}
