package com.nhavo.govia.android

import android.content.Context
import android.content.SharedPreferences

/** Everything stays on the phone (SharedPreferences), like iOS UserDefaults. */
class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("govia", Context.MODE_PRIVATE)

    var favoritesJson: String?
        get() = sp.getString("govia.favorites.v1", null)
        set(v) = sp.edit().putString("govia.favorites.v1", v).apply()

    var recentsJson: String?
        get() = sp.getString("recentPlaces.v1", null)
        set(v) = sp.edit().putString("recentPlaces.v1", v).apply()

    var voiceMuted: Boolean
        get() = sp.getBoolean("govia.voiceMuted", false)
        set(v) = sp.edit().putBoolean("govia.voiceMuted", v).apply()

    var travelMode: String
        get() = sp.getString("govia.travelMode", "moto") ?: "moto"
        set(v) = sp.edit().putString("govia.travelMode", v).apply()

    /** Shows the route simulator button (iOS `routeSimEnabled`, off by default). */
    var routeSimEnabled: Boolean
        get() = sp.getBoolean("routeSimEnabled", false)
        set(v) = sp.edit().putBoolean("routeSimEnabled", v).apply()

    /** "vi", "en" or null = follow the phone language. */
    var language: String?
        get() = sp.getString("govia.language", null)
        set(v) = sp.edit().putString("govia.language", v).apply()

    /** True after the first-launch privacy + watch steps. */
    var onboardingDone: Boolean
        get() = sp.getBoolean("govia.onboardingDone", false)
        set(v) = sp.edit().putBoolean("govia.onboardingDone", v).apply()
}
