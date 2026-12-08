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
    val showSpeedLimit: Boolean = false,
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
            gameMode25D = sp.getBoolean("gameMode25D", d.gameMode25D),
            wristOffsetDeg = sp.getInt("wristOffsetDeg", d.wristOffsetDeg).coerceIn(-90, 90),
        )
        return WatchPrefs(config, sp.getBoolean("showStreetNames", false), sp.getBoolean("showSpeedLimit", false))
    }

    private fun save(p: WatchPrefs) {
        val c = p.config
        sp.edit()
            .putBoolean("showClock", c.showClock)
            .putFloat("clockRect.x", c.clockRect.x.toFloat()).putFloat("clockRect.y", c.clockRect.y.toFloat())
            .putFloat("clockRound.x", c.clockRound.x.toFloat()).putFloat("clockRound.y", c.clockRound.y.toFloat())
            .putString("faceShape", c.faceShape.name)
            .putBoolean("autoStart", c.autoStart).putBoolean("vibrate", c.vibrate).putBoolean("keepScreenOn", c.keepScreenOn)
            .putInt("zoom", c.zoom).putString("theme", c.theme).putInt("roadDetail", c.roadDetail.value)
            .putBoolean("showBlocks", c.showBlocks).putBoolean("showAlerts", c.showAlerts).putBoolean("showZoomCtrl", c.showZoomCtrl)
            .putInt("mapMode", c.mapMode).putBoolean("gameMode25D", c.gameMode25D).putInt("wristOffsetDeg", c.wristOffsetDeg)
            .putBoolean("showStreetNames", p.showStreetNames).putBoolean("showSpeedLimit", p.showSpeedLimit)
            .apply()
    }
}
