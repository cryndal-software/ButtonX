/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.example.data.model.ThemeMode

private val KeyForgeDarkColorScheme = darkColorScheme(
    primary = SignalEmerald,
    onPrimary = OnEmeraldDark,
    primaryContainer = SignalEmeraldDim,
    onPrimaryContainer = SignalEmerald,
    secondary = TactileAmber,
    onSecondary = OnAmberDark,
    secondaryContainer = TactileAmberDim,
    onSecondaryContainer = TactileAmber,
    tertiary = CircuitCyan,
    onTertiary = OnCyanDark,
    tertiaryContainer = CircuitCyanDim,
    onTertiaryContainer = CircuitCyan,
    error = SignalRed,
    onError = OnAmberDark,
    errorContainer = SignalRedDim,
    onErrorContainer = SignalRed,
    background = ObsidianCanvas,
    onBackground = TextPrimaryDark,
    surface = SurfaceLow,
    onSurface = TextPrimaryDark,
    surfaceVariant = SurfaceCard,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = ObsidianCanvas,
    surfaceContainerLow = SurfaceLow,
    surfaceContainer = SurfaceCard,
    surfaceContainerHigh = SurfaceHigh,
    surfaceContainerHighest = SurfaceHighest,
    outline = BorderStrong,
    outlineVariant = BorderSubtle,
)

private val KeyForgeLightColorScheme = lightColorScheme(
    primary = EmeraldDeep,
    onPrimary = LightSurface,
    primaryContainer = EmeraldSoftContainer,
    onPrimaryContainer = EmeraldDeep,
    secondary = AmberDeep,
    onSecondary = LightSurface,
    secondaryContainer = AmberSoftContainer,
    onSecondaryContainer = AmberDeep,
    tertiary = CyanDeep,
    onTertiary = LightSurface,
    tertiaryContainer = CyanSoftContainer,
    onTertiaryContainer = CyanDeep,
    error = RedDeep,
    onError = LightSurface,
    errorContainer = RedSoftContainer,
    onErrorContainer = RedDeep,
    background = LightCanvas,
    onBackground = TextPrimaryLight,
    surface = LightSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightCanvas,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurfaceVariant,
    surfaceContainerHighest = LightBorder,
    outline = LightBorder,
    outlineVariant = LightSurfaceVariant,
)

val KeyForgeShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun KeyForgeTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = if (useDark) KeyForgeDarkColorScheme else KeyForgeLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = KeyForgeTypography,
        shapes = KeyForgeShapes,
        content = content,
    )
}
