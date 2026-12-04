/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio glasmio-core (main@64b2d00) for Skiko Desktop.
 * Removed Android SDK checks, DisplayCutout, and Apple proprietary font dependencies.
 */

package io.github.lumine.melux.glasmio.core

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Skiko Desktop always supports SkSL RuntimeEffect shaders. */
fun supportsLiquidGlassShaders(): Boolean = true

@Immutable
data class GlassAppearance(
    val liquidGlassEnabled: Boolean = true,
    val reduceTransparency: Boolean = false,
    val adaptiveColorScheme: Boolean = false,
) {
    val usesRefraction: Boolean
        get() = liquidGlassEnabled && !reduceTransparency && supportsLiquidGlassShaders()

    val usesBackdrop: Boolean
        get() = !reduceTransparency
}

@Immutable
data class GlassColors(
    val isDark: Boolean,
    val accent: Color,
    val content: Color,
    val secondaryContent: Color,
    val container: Color,
    val prominentContainer: Color,
    val subtleStroke: Color,
    val groupedBackground: Color,
    val elevatedBackground: Color,
    val separator: Color,
    val tertiaryContent: Color,
    val destructive: Color,
)

@Immutable
data class GlassDimensions(
    val compactCornerRadius: Dp = 16.dp,
    val regularCornerRadius: Dp = 26.dp,
    val sheetCornerRadius: Dp = 32.dp,
    val controlHeight: Dp = 44.dp,
    val iconButtonSize: Dp = 40.dp,
    val bottomBarHeight: Dp = 64.dp,
)

@Immutable
data class GlasmioShapes(
    val extraSmall: CornerBasedShape = ContinuousRoundedRectangle(8.dp),
    val small: CornerBasedShape = ContinuousRoundedRectangle(16.dp),
    val medium: CornerBasedShape = ContinuousRoundedRectangle(24.dp),
    val large: CornerBasedShape = ContinuousRoundedRectangle(32.dp),
    val extraLarge: CornerBasedShape = ContinuousRoundedRectangle(40.dp),
) {
    fun materialShapes() = Shapes(extraSmall, small, medium, large, extraLarge)
}

@Immutable
data class GlasmioSpacing(
    val compact: Dp = 8.dp,
    val regular: Dp = 16.dp,
    val section: Dp = 28.dp,
)

object GlasmioMotion {
    fun <T> spring() = spring<T>(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow)
    fun <T> snappySpring() = spring<T>(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)
}

val LocalGlassAppearance = staticCompositionLocalOf { GlassAppearance() }
val LocalGlassColors = compositionLocalOf { defaultGlassColors(isDark = true) }
val LocalGlassContentColor = compositionLocalOf<Color?> { null }
val LocalGlassDimensions = staticCompositionLocalOf { GlassDimensions() }
val LocalGlasmioShapes = staticCompositionLocalOf { GlasmioShapes() }
val LocalGlasmioSpacing = staticCompositionLocalOf { GlasmioSpacing() }
val LocalMeluXTextRoles = staticCompositionLocalOf { MeluXTextRoles() }

fun defaultGlassColors(
    isDark: Boolean,
    accent: Color = if (isDark) Color(0xFF0A84FF) else Color(0xFF007AFF),
): GlassColors = GlassColors(
    isDark = isDark,
    accent = accent,
    content = if (isDark) Color(0xFFF5F5F7) else Color(0xFF111114),
    secondaryContent = if (isDark) Color(0xB8EBEBF5) else Color(0xA61D1D22),
    container = if (isDark) Color(0xFF1C1C1E).copy(alpha = 0.52f) else Color(0xFFF8F8FA).copy(alpha = 0.62f),
    prominentContainer = accent.copy(alpha = if (isDark) 0.76f else 0.84f),
    subtleStroke = if (isDark) Color(0x30FFFFFF) else Color(0xB8FFFFFF),
    groupedBackground = if (isDark) Color(0xFF0D0E12) else Color(0xFFF2F2F7),
    elevatedBackground = if (isDark) Color(0xFF1C1C22) else Color.White,
    separator = if (isDark) Color(0x2BFFFFFF) else Color(0x26000000),
    tertiaryContent = if (isDark) Color(0x5CEBEBF5) else Color(0x5C3C3C43),
    destructive = if (isDark) Color(0xFFFF453A) else Color(0xFFFF3B30),
)

fun glasmioColorScheme(
    isDark: Boolean,
    accent: Color = if (isDark) Color(0xFF0A84FF) else Color(0xFF007AFF),
): ColorScheme {
    val colors = defaultGlassColors(isDark, accent)
    return if (isDark) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color.White,
            background = colors.groupedBackground,
            onBackground = colors.content,
            surface = colors.elevatedBackground,
            onSurface = colors.content,
            onSurfaceVariant = colors.secondaryContent,
            error = colors.destructive,
            outlineVariant = colors.separator,
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            background = colors.groupedBackground,
            onBackground = colors.content,
            surface = colors.elevatedBackground,
            onSurface = colors.content,
            onSurfaceVariant = colors.secondaryContent,
            error = colors.destructive,
            outlineVariant = colors.separator,
        )
    }
}

@Composable
fun GlasmioTheme(
    isDark: Boolean = isSystemInDarkTheme(),
    colorScheme: ColorScheme = glasmioColorScheme(isDark),
    typography: Typography = MeluXTypographyProvider.typography(),
    colors: GlassColors = defaultGlassColors(isDark, colorScheme.primary),
    appearance: GlassAppearance = GlassAppearance(),
    dimensions: GlassDimensions = GlassDimensions(),
    shapes: GlasmioShapes = GlasmioShapes(),
    spacing: GlasmioSpacing = GlasmioSpacing(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalGlassColors provides colors,
        LocalGlassAppearance provides appearance,
        LocalGlassDimensions provides dimensions,
        LocalGlasmioShapes provides shapes,
        LocalGlasmioSpacing provides spacing,
        LocalContentColor provides colors.content,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = shapes.materialShapes(),
            typography = typography,
            content = content,
        )
    }
}

object GlasmioTheme {
    val colors: GlassColors
        @Composable @ReadOnlyComposable get() = LocalGlassColors.current
    val appearance: GlassAppearance
        @Composable @ReadOnlyComposable get() = LocalGlassAppearance.current
    val dimensions: GlassDimensions
        @Composable @ReadOnlyComposable get() = LocalGlassDimensions.current
    val shapes: GlasmioShapes
        @Composable @ReadOnlyComposable get() = LocalGlasmioShapes.current
    val spacing: GlasmioSpacing
        @Composable @ReadOnlyComposable get() = LocalGlasmioSpacing.current
    val typography: Typography
        @Composable @ReadOnlyComposable get() = MaterialTheme.typography
}
