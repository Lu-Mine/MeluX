/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio glasmio-core (main@64b2d00) for Skiko Desktop.
 * Exact upstream color, dimension, spacing, shape, and semantic gray tokens.
 */

package io.github.lumine.melux.glasmio.core

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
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

/** Shared outer edge for top-toolbar buttons and aligned page content (upstream GlassTokens.kt). */
val IosPageHorizontalPadding: Dp = 16.dp

/** Continuous capsule alias used across upstream Glasmio pills, buttons, search bars, and sidebars. */
fun CapsuleShape(): CornerBasedShape = ContinuousRoundedRectangle(percent = 50)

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

/** UIKit & Glasmio segmented-control and search track fill. */
val GlassColors.segmentedControlBackground: Color
    get() = if (isDark) Color.White.copy(alpha = 0.12f) else Color(0x1F767680)

/** UIKit's resolved semantic grays for nested filled controls. */
val GlassColors.systemGray4: Color
    get() = if (isDark) Color(0xFF3A3A3C) else Color(0xFFD1D1D6)

val GlassColors.systemGray5: Color
    get() = if (isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)

const val SheetGroupedListBackgroundAlpha: Float = 0.55f

@Immutable
data class GlassDimensions(
    val compactCornerRadius: Dp = 16.dp,
    val regularCornerRadius: Dp = 26.dp,
    val sheetCornerRadius: Dp = 38.dp,
    val controlHeight: Dp = 48.dp,
    val iconButtonSize: Dp = 44.dp,
    val bottomBarHeight: Dp = 64.dp,
)

@Immutable
data class GlasmioShapes(
    val extraSmall: CornerBasedShape = ContinuousRoundedRectangle(8.dp),
    val small: CornerBasedShape = ContinuousRoundedRectangle(16.dp),
    val medium: CornerBasedShape = ContinuousRoundedRectangle(26.dp),
    val large: CornerBasedShape = ContinuousRoundedRectangle(38.dp),
    val extraLarge: CornerBasedShape = ContinuousRoundedRectangle(44.dp),
) {
    fun materialShapes() = Shapes(extraSmall, small, medium, large, extraLarge)
}

@Immutable
data class GlasmioSpacing(
    val compact: Dp = 8.dp,
    val regular: Dp = 16.dp,
    val section: Dp = 32.dp,
)

object GlasmioMotion {
    fun <T> spring() = spring<T>(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow)
    fun <T> snappySpring() = spring<T>(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)
}

val LocalGlassAppearance = staticCompositionLocalOf { GlassAppearance() }
val LocalGlassColors = compositionLocalOf { defaultGlassColors(isDark = false) }
val LocalGlassContentColor = compositionLocalOf<Color?> { null }
val LocalGroupedListIconColor = staticCompositionLocalOf<Color?> { null }
val LocalGroupedListBackgroundAlpha = staticCompositionLocalOf { 1f }
val LocalGlassDimensions = staticCompositionLocalOf { GlassDimensions() }
val LocalGlasmioShapes = staticCompositionLocalOf { GlasmioShapes() }
val LocalGlasmioSpacing = staticCompositionLocalOf { GlasmioSpacing() }
val LocalMeluXTextRoles = staticCompositionLocalOf { MeluXTextRoles() }

/**
 * Exact upstream `defaultGlassColors` (Glasmio GlassTokens.kt:160-189).
 */
fun defaultGlassColors(
    isDark: Boolean,
    accent: Color = if (isDark) Color(0xFFFF4245) else Color(0xFFFF3B30),
): GlassColors = GlassColors(
    isDark = isDark,
    accent = accent,
    content = if (isDark) Color.White else Color.Black,
    secondaryContent = if (isDark) Color(0xB2EBEBF5) else Color.Black.copy(alpha = 0.58f),
    container = if (isDark) Color(0xFF1C1C1E).copy(alpha = 0.54f) else Color(0xFFF8F8FA).copy(alpha = 0.64f),
    prominentContainer = accent.copy(alpha = if (isDark) 0.76f else 0.84f),
    subtleStroke = if (isDark) Color(0x2BFFFFFF) else Color.White.copy(alpha = 0.64f),
    groupedBackground = if (isDark) Color.Black else Color(0xFFF2F2F7),
    elevatedBackground = if (isDark) Color(0xFF1C1C1E) else Color.White,
    separator = if (isDark) Color(0x2BFFFFFF) else Color(0xFFE6E6E6),
    tertiaryContent = if (isDark) Color(0x4DEBEBF5) else Color(0x4D3C3C43),
    destructive = if (isDark) Color(0xFFFF4245) else Color(0xFFFF383C),
)

/**
 * Exact upstream `glasmioColorScheme` (GlasmioTheme.kt:77-93).
 * Host apps such as MeluX pass their own `accent` (Apple Music Red `#FF3B30` / `#FF4245`).
 */
fun glasmioColorScheme(
    isDark: Boolean,
    accent: Color = if (isDark) Color(0xFF0091FF) else Color(0xFF0088FF),
): ColorScheme {
    val colors = defaultGlassColors(isDark, accent)
    return if (isDark) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color.White,
            primaryContainer = accent.copy(alpha = 0.26f),
            background = colors.groupedBackground,
            onBackground = colors.content,
            surface = colors.groupedBackground,
            onSurface = colors.content,
            surfaceVariant = colors.elevatedBackground,
            onSurfaceVariant = colors.secondaryContent,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF1C1C1E),
            surfaceContainer = Color(0xFF1C1C1E),
            surfaceContainerHigh = Color(0xFF2C2C2E),
            surfaceContainerHighest = Color(0xFF3A3A3C),
            outline = Color(0xFF8E8E93),
            outlineVariant = colors.separator,
            error = colors.destructive,
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            primaryContainer = accent.copy(alpha = 0.16f),
            background = colors.groupedBackground,
            onBackground = colors.content,
            surface = colors.elevatedBackground,
            onSurface = colors.content,
            surfaceVariant = colors.groupedBackground,
            onSurfaceVariant = Color(0x993C3C43),
            outline = Color(0xFF8E8E93),
            outlineVariant = colors.separator,
            error = colors.destructive,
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
    val textRoles = MeluXTypographyProvider.textRoles()
    CompositionLocalProvider(
        LocalGlassColors provides colors,
        LocalGlassAppearance provides appearance,
        LocalGlassDimensions provides dimensions,
        LocalGlasmioShapes provides shapes,
        LocalGlasmioSpacing provides spacing,
        LocalMeluXTextRoles provides textRoles,
        LocalContentColor provides colors.content,
        LocalTextStyle provides typography.bodyLarge,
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

@Suppress("UnusedReceiverParameter")
val GlasmioShapes.capsule: CornerBasedShape
    get() = CircleShape
