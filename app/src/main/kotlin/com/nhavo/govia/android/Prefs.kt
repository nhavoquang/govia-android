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
}
