package com.nhavo.govia.android.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** GoVia look (same as iOS `Theme`): the logo's teal as the only accent, soft white cards, big rounded corners. */
object GoViaColors {
    val Teal = Color(0xFF16B39A)
    val Deep = Color(0xFF0B6E8C)
    val Gradient = Brush.linearGradient(listOf(Teal, Deep))
    val Danger = Color(0xFFE5484D)
    val Warn = Color(0xFFF5A524)
}

private val LightScheme = lightColorScheme(
    primary = GoViaColors.Teal, onPrimary = Color.White,
    primaryContainer = Color(0xFFDDF6F1), onPrimaryContainer = Color(0xFF053D34),
    secondary = GoViaColors.Deep, onSecondary = Color.White,
    background = Color(0xFFF3F6F6), onBackground = Color(0xFF101A1C),
    surface = Color.White, onSurface = Color(0xFF101A1C),
    surfaceVariant = Color(0xFFEAF0F0), onSurfaceVariant = Color(0xFF5E6E71),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFF7FAFA), surfaceContainerHighest = Color(0xFFF1F5F5),
    outline = Color(0xFFB9C6C8), outlineVariant = Color(0xFFE3EAEA),
    error = GoViaColors.Danger,
)

private val DarkScheme = darkColorScheme(
    primary = GoViaColors.Teal, onPrimary = Color(0xFF00201B),
    primaryContainer = Color(0xFF0F4A41), onPrimaryContainer = Color(0xFFC4F2E9),
    secondary = Color(0xFF5CC3DF), onSecondary = Color(0xFF00232D),
    background = Color(0xFF0B1214), onBackground = Color(0xFFE6EEEF),
    surface = Color(0xFF151D1F), onSurface = Color(0xFFE6EEEF),
    surfaceVariant = Color(0xFF1F2A2C), onSurfaceVariant = Color(0xFF9DB0B3),
    surfaceContainerLowest = Color(0xFF0B1214), surfaceContainerLow = Color(0xFF151D1F), surfaceContainer = Color(0xFF151D1F),
    surfaceContainerHigh = Color(0xFF1B2527), surfaceContainerHighest = Color(0xFF222E30),
    outline = Color(0xFF5A6B6E), outlineVariant = Color(0xFF263336),
    error = Color(0xFFFF6B70),
)

private val GoViaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

private val Base = Typography()
private val GoViaTypography = Typography(
    headlineMedium = Base.headlineMedium.copy(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),
    titleLarge = Base.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    titleMedium = Base.titleMedium.copy(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = Base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = Base.bodyMedium.copy(fontSize = 15.sp, lineHeight = 20.sp),
    bodySmall = Base.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = Base.labelLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = Base.labelMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun GoViaTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        shapes = GoViaShapes, typography = GoViaTypography, content = content,
    )
}
