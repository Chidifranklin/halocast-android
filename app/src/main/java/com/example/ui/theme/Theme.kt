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

private val StudioDarkColorScheme = darkColorScheme(
    primary = SignalVermilion,
    onPrimary = Color.White,
    primaryContainer = SignalVermilionContainer,
    onPrimaryContainer = OnSignalVermilionContainer,
    secondary = ElectricCobalt,
    onSecondary = Color.White,
    secondaryContainer = ElectricCobaltContainer,
    onSecondaryContainer = OnElectricCobaltContainer,
    tertiary = MintLive,
    onTertiary = Color(0xFF042216),
    tertiaryContainer = MintLiveContainer,
    onTertiaryContainer = OnMintLiveContainer,
    background = ObsidianCanvas,
    onBackground = StudioTextPrimary,
    surface = ObsidianSurface,
    onSurface = StudioTextPrimary,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = StudioTextSecondary,
    surfaceContainerLowest = ObsidianCanvas,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurfaceHigh,
    surfaceContainerHigh = ObsidianSurfaceHighest,
    surfaceContainerHighest = Color(0xFF2F364B),
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutlineSubtle,
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF2B0000),
    errorContainer = Color(0xFF471418),
    onErrorContainer = Color(0xFFFFDADA)
)

private val StudioLightColorScheme = lightColorScheme(
    primary = SignalVermilionDark,
    onPrimary = Color.White,
    primaryContainer = DaylightVermilionContainer,
    onPrimaryContainer = DaylightOnVermilionContainer,
    secondary = ElectricCobaltDark,
    onSecondary = Color.White,
    secondaryContainer = DaylightCobaltContainer,
    onSecondaryContainer = DaylightOnCobaltContainer,
    tertiary = MintLiveDark,
    onTertiary = Color.White,
    tertiaryContainer = DaylightMintContainer,
    onTertiaryContainer = DaylightOnMintContainer,
    background = DaylightCanvas,
    onBackground = DaylightTextPrimary,
    surface = DaylightSurface,
    onSurface = DaylightTextPrimary,
    surfaceVariant = DaylightSurfaceHigh,
    onSurfaceVariant = DaylightTextSecondary,
    surfaceContainerLowest = DaylightSurface,
    surfaceContainerLow = DaylightCanvas,
    surfaceContainer = DaylightSurfaceHigh,
    surfaceContainerHigh = DaylightSurfaceHighest,
    surfaceContainerHighest = Color(0xFFD6DCEB),
    outline = DaylightOutline,
    outlineVariant = Color(0xFFE5E9F3),
    error = Color(0xFFC82829),
    onError = Color.White,
    errorContainer = Color(0xFFFFE5E5),
    onErrorContainer = Color(0xFF5A0B0B)
)

val HaloCastShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun HaloCastTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) StudioDarkColorScheme else StudioLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = HaloCastShapes,
        content = content
    )
}
