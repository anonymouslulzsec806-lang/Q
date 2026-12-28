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
    primary = BioCyan,
    onPrimary = AbyssalNavy,
    primaryContainer = BioCyanContainer,
    onPrimaryContainer = BioCyan,
    secondary = CompassGold,
    onSecondary = AbyssalNavy,
    secondaryContainer = CompassGoldContainer,
    onSecondaryContainer = CompassGold,
    tertiary = BioCyanMuted,
    onTertiary = CrispIce,
    background = AbyssalNavy,
    onBackground = CrispIce,
    surface = HullSlate,
    onSurface = CrispIce,
    surfaceVariant = ChartElevated,
    onSurfaceVariant = MistSlate,
    surfaceContainerLow = HullSlate,
    surfaceContainer = ChartElevated,
    surfaceContainerHigh = ChartHigh,
    outline = GridBorder,
    outlineVariant = GridBorder,
    error = SignalCoral,
    onError = AbyssalNavy,
    errorContainer = SignalCoralContainer,
    onErrorContainer = SignalCoral,
)

private val LightColorScheme = lightColorScheme(
    primary = LightTealPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCCFBF1),
    onPrimaryContainer = Color(0xFF134E4A),
    secondary = Color(0xFFB45309),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFEF3C7),
    onSecondaryContainer = Color(0xFF78350F),
    background = LightOceanBg,
    onBackground = LightNavyText,
    surface = LightOceanSurface,
    onSurface = LightNavyText,
    surfaceVariant = LightOceanElevated,
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFCBD5E1),
    error = Color(0xFFBE123C),
    onError = Color.White,
    errorContainer = Color(0xFFFFE4E6),
    onErrorContainer = Color(0xFF881337),
)

val CayShieldShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun CayShieldTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = CayShieldShapes,
        content = content,
    )
}
