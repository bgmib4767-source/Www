package com.jarvis.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import com.jarvis.assistant.data.JarvisThemeMode

private val PureObsidianScheme = darkColorScheme(
    primary = JarvisColors.PureWhite,
    onPrimary = JarvisColors.PureBlack,
    primaryContainer = JarvisColors.ObsidianElevated,
    onPrimaryContainer = JarvisColors.PureWhite,
    secondary = JarvisColors.Silver,
    onSecondary = JarvisColors.PureBlack,
    secondaryContainer = JarvisColors.ObsidianSurface,
    onSecondaryContainer = JarvisColors.SoftWhite,
    tertiary = JarvisColors.MutedGray,
    onTertiary = JarvisColors.PureWhite,
    background = JarvisColors.PureBlack,
    onBackground = JarvisColors.PureWhite,
    surface = JarvisColors.ObsidianSurface,
    onSurface = JarvisColors.SoftWhite,
    surfaceVariant = JarvisColors.ObsidianElevated,
    onSurfaceVariant = JarvisColors.Silver,
    outline = JarvisColors.HairlineBorder,
    outlineVariant = JarvisColors.HairlineBorder,
    error = JarvisColors.ErrorRed,
    onError = JarvisColors.PureBlack,
    errorContainer = JarvisColors.ErrorContainer,
    onErrorContainer = JarvisColors.ErrorRed
)

private val TitaniumSlateScheme = darkColorScheme(
    primary = JarvisColors.SoftWhite,
    onPrimary = JarvisColors.PureBlack,
    primaryContainer = JarvisColors.TitaniumElevated,
    onPrimaryContainer = JarvisColors.PureWhite,
    secondary = JarvisColors.Silver,
    onSecondary = JarvisColors.PureBlack,
    secondaryContainer = JarvisColors.TitaniumSurface,
    onSecondaryContainer = JarvisColors.SoftWhite,
    tertiary = JarvisColors.MutedGray,
    onTertiary = JarvisColors.PureWhite,
    background = JarvisColors.PureBlack,
    onBackground = JarvisColors.PureWhite,
    surface = JarvisColors.TitaniumSurface,
    onSurface = JarvisColors.SoftWhite,
    surfaceVariant = JarvisColors.TitaniumElevated,
    onSurfaceVariant = JarvisColors.Silver,
    outline = JarvisColors.HairlineBorder,
    outlineVariant = JarvisColors.HairlineBorder,
    error = JarvisColors.ErrorRed,
    onError = JarvisColors.PureBlack,
    errorContainer = JarvisColors.ErrorContainer,
    onErrorContainer = JarvisColors.ErrorRed
)

private val HighContrastMonoScheme = darkColorScheme(
    primary = JarvisColors.PureWhite,
    onPrimary = JarvisColors.PureBlack,
    primaryContainer = JarvisColors.TitaniumElevated,
    onPrimaryContainer = JarvisColors.PureWhite,
    secondary = JarvisColors.PureWhite,
    onSecondary = JarvisColors.PureBlack,
    secondaryContainer = JarvisColors.ObsidianSurface,
    onSecondaryContainer = JarvisColors.PureWhite,
    tertiary = JarvisColors.Silver,
    onTertiary = JarvisColors.PureBlack,
    background = JarvisColors.PureBlack,
    onBackground = JarvisColors.PureWhite,
    surface = JarvisColors.PureBlack,
    onSurface = JarvisColors.PureWhite,
    surfaceVariant = JarvisColors.ObsidianElevated,
    onSurfaceVariant = JarvisColors.PureWhite,
    outline = JarvisColors.HighContrastBorder,
    outlineVariant = JarvisColors.HighContrastBorder,
    error = JarvisColors.ErrorRed,
    onError = JarvisColors.PureBlack,
    errorContainer = JarvisColors.ErrorContainer,
    onErrorContainer = JarvisColors.PureWhite
)

@Composable
fun JarvisTheme(
    themeMode: JarvisThemeMode = JarvisThemeMode.PURE_OBSIDIAN,
    content: @Composable () -> Unit
) {
    val scheme = when (themeMode) {
        JarvisThemeMode.PURE_OBSIDIAN -> PureObsidianScheme
        JarvisThemeMode.TITANIUM_SLATE -> TitaniumSlateScheme
        JarvisThemeMode.HIGH_CONTRAST_MONO -> HighContrastMonoScheme
    }

    MaterialTheme(
        colorScheme = scheme,
        typography = JarvisTypography,
        content = content
    )
}
