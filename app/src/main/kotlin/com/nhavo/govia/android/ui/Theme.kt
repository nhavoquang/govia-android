package com.nhavo.govia.android.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** GoVia look: one teal accent (the logo's), calm neutrals. */
object GoViaColors {
    val Teal = Color(0xFF16B39A)
    val Deep = Color(0xFF0B6E8C)
}

@Composable
fun GoViaTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val scheme = if (dark) {
        darkColorScheme(primary = GoViaColors.Teal, secondary = GoViaColors.Deep)
    } else {
        lightColorScheme(primary = GoViaColors.Teal, secondary = GoViaColors.Deep)
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
