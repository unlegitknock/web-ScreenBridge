package com.screenbridge.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object Brand {
    val Indigo = Color(0xFF5B5BF7)
    val Teal = Color(0xFF14B8A6)
    val Good = Color(0xFF22C55E)
    val Warn = Color(0xFFF59E0B)
    val Bad = Color(0xFFEF4444)
    val gradient = Brush.linearGradient(listOf(Indigo, Teal))
}

private val Light = lightColorScheme(
    primary = Color(0xFF4F46E5),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE2E1FF),
    onPrimaryContainer = Color(0xFF17175E),
    secondary = Color(0xFF0D9488),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCF5EF),
    onSecondaryContainer = Color(0xFF053B35),
    background = Color(0xFFF6F7FB),
    onBackground = Color(0xFF14162B),
    surface = Color.White,
    onSurface = Color(0xFF14162B),
    surfaceVariant = Color(0xFFECEEF6),
    onSurfaceVariant = Color(0xFF555A75),
    outline = Color(0xFFC9CCDD),
    error = Color(0xFFDC2626),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF9D9BFF),
    onPrimary = Color(0xFF16165C),
    primaryContainer = Color(0xFF2C2B7E),
    onPrimaryContainer = Color(0xFFE2E1FF),
    secondary = Color(0xFF2DD4BF),
    onSecondary = Color(0xFF032B26),
    secondaryContainer = Color(0xFF0B4A43),
    onSecondaryContainer = Color(0xFFCCF5EF),
    background = Color(0xFF0E1020),
    onBackground = Color(0xFFE7E8F6),
    surface = Color(0xFF171A2E),
    onSurface = Color(0xFFE7E8F6),
    surfaceVariant = Color(0xFF232741),
    onSurfaceVariant = Color(0xFFA9ADC8),
    outline = Color(0xFF3A3F60),
    error = Color(0xFFF87171),
)

private val AppTypography = Typography().let { t ->
    t.copy(
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.Bold),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun ScreenBridgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = AppTypography,
        content = content,
    )
}
