package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val ColorTokensOutlineSubtle = androidx.compose.ui.graphics.Color(0xFF1E2B24)

private val Java2BedrockDarkScheme = darkColorScheme(
    primary = EmeraldPrimary,
    onPrimary = EmeraldDark,
    primaryContainer = EmeraldContainer,
    onPrimaryContainer = EmeraldBright,
    secondary = CyanScript,
    onSecondary = ObsidianBg,
    secondaryContainer = CyanContainer,
    onSecondaryContainer = CyanScript,
    tertiary = AmberWarning,
    onTertiary = ObsidianBg,
    tertiaryContainer = AmberContainer,
    onTertiaryContainer = AmberWarning,
    error = CrimsonError,
    onError = TextPrimary,
    errorContainer = CrimsonContainer,
    onErrorContainer = CrimsonError,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = BasaltSurface,
    onSurface = TextPrimary,
    surfaceVariant = SlateCard,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = BasaltSurface,
    surfaceContainer = SlateCard,
    surfaceContainerHigh = ElevatedCard,
    surfaceContainerHighest = ElevatedCard,
    outline = GridStroke,
    outlineVariant = ColorTokensOutlineSubtle,
)

val Java2BedrockShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun Java2BedrockTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = Java2BedrockDarkScheme,
        typography = Java2BedrockTypography,
        shapes = Java2BedrockShapes,
        content = content,
    )
}
