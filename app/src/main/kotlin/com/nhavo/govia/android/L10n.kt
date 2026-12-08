package com.nhavo.govia.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * Vietnamese/English texts, like iOS `L(vi, en)`. [vietnamese] is Compose state, so switching the language
 * in Settings redraws every screen that calls [L].
 */
object L10n {
    var vietnamese: Boolean by mutableStateOf(Locale.getDefault().language == "vi")
    val code: String get() = if (vietnamese) "vi" else "en"

    /** Applies the saved choice ("vi" / "en"); null keeps the phone language. */
    fun apply(saved: String?) {
        if (saved == "vi") vietnamese = true else if (saved == "en") vietnamese = false
    }
}

fun L(vi: String, en: String): String = if (L10n.vietnamese) vi else en
