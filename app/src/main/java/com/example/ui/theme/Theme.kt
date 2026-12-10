package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = LuminousTeal,
    onPrimary = ObsidianNight,
    primaryContainer = DeepTealContainer,
    onPrimaryContainer = LuminousTeal,
    secondary = SoftIndigo,
    onSecondary = ObsidianNight,
    secondaryContainer = DeepIndigoContainer,
    onSecondaryContainer = SoftIndigo,
    tertiary = WarmCoral,
    onTertiary = ObsidianNight,
    background = ObsidianNight,
    onBackground = CrispSnow,
    surface = MidnightSlate,
    onSurface = CrispSnow,
    surfaceVariant = ElevatedSlate,
    onSurfaceVariant = MutedSlate,
    outline = GlassBorderDark,
    error = ErrorRose,
    onError = ObsidianNight,
    errorContainer = ErrorContainerDark,
    onErrorContainer = Color(0xFFFFD9DF)
)

private val LightColorScheme = lightColorScheme(
    primary = DeepEmerald,
    onPrimary = Color.White,
    primaryContainer = LightTealContainer,
    onPrimaryContainer = Color(0xFF042F2E),
    secondary = IndigoAccent,
    onSecondary = Color.White,
    secondaryContainer = LightIndigoContainer,
    onSecondaryContainer = Color(0xFF1E1B4B),
    tertiary = WarmCoral,
    onTertiary = Color.White,
    background = DaylightCanvas,
    onBackground = InkCharcoal,
    surface = DaylightCard,
    onSurface = InkCharcoal,
    surfaceVariant = DaylightElevated,
    onSurfaceVariant = SlateBody,
    outline = GlassBorderLight,
    error = ErrorCrimson,
    onError = Color.White,
    errorContainer = ErrorContainerLight,
    onErrorContainer = Color(0xFF881337)
)

val AppShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun RSPlacideAITheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
