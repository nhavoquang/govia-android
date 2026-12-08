package com.nhavo.govia.android

import java.util.Locale

/** Vietnamese/English texts, like iOS `L(vi, en)`. Language toggle in Settings comes in M4. */
object L10n {
    @Volatile var vietnamese: Boolean = Locale.getDefault().language == "vi"
    val code: String get() = if (vietnamese) "vi" else "en"
}

fun L(vi: String, en: String): String = if (L10n.vietnamese) vi else en
