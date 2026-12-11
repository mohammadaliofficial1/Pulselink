package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = MintEmerald,
    onPrimary = Color(0xFF042218),
    primaryContainer = MintContainerDark,
    onPrimaryContainer = MintEmerald,
    secondary = ElectricCyan,
    onSecondary = Color(0xFF042336),
    secondaryContainer = CyanContainerDark,
    onSecondaryContainer = ElectricCyan,
    tertiary = SignalAmber,
    onTertiary = Color(0xFF281800),
    tertiaryContainer = SignalAmberContainerDark,
    onTertiaryContainer = SignalAmber,
    error = CoralAlert,
    onError = Color(0xFF3A0909),
    errorContainer = CoralAlertDark,
    onErrorContainer = CoralAlert,
    background = ObsidianBg,
    onBackground = TextPrimaryDark,
    surface = ObsidianSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerHigh = ObsidianSurfaceHigh,
    surfaceContainerHighest = ObsidianSurfaceHighest,
    outline = ObsidianOutline
)

private val LightColorScheme = lightColorScheme(
    primary = MintEmeraldDeep,
    onPrimary = Color.White,
    primaryContainer = MintContainerLight,
    onPrimaryContainer = MintEmeraldDeep,
    secondary = ElectricCyanDeep,
    onSecondary = Color.White,
    secondaryContainer = CyanContainerLight,
    onSecondaryContainer = ElectricCyanDeep,
    tertiary = Color(0xFFB45309),
    onTertiary = Color.White,
    error = Color(0xFFDC2626),
    onError = Color.White,
    background = PorcelainBg,
    onBackground = TextPrimaryLight,
    surface = PorcelainSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = PorcelainSurfaceHigh,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerHigh = PorcelainSurfaceHigh,
    outline = PorcelainOutline
)

val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp)
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = AppShapes,
        content = content
    )
}
