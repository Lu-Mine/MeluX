/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Compliant Windows-native typography provider with exact upstream Glasmio / Apple Large
 * semantic text scale, weights, line heights, and tracking.
 * Strictly excludes Apple proprietary fonts (sf_pro.ttf / SF Symbols).
 */

package io.github.lumine.melux.glasmio.core

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import java.io.File

private val DefaultLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Proportional,
    trim = LineHeightStyle.Trim.None,
)

/**
 * Resolves compliant Windows system fonts (Segoe UI Variable / Segoe UI + system CJK fallback)
 * with distinct Normal(400), Medium(500), SemiBold(600), and Bold(700) weights.
 * Never loads or redistributes Apple proprietary fonts.
 */
object MeluXTypographyProvider {

    private val windowsFontsDir = File(System.getenv("WINDIR") ?: "C:\\Windows", "Fonts")

    private fun existingSystemFont(vararg candidates: String): File? =
        candidates.asSequence()
            .map { File(windowsFontsDir, it) }
            .firstOrNull { it.isFile && it.canRead() }

    /**
     * Uses `FontFamily.SansSerif` when only variable single-file fonts exist so Skia's DirectWrite
     * font manager resolves both exact Variable axis weights (400/500/600/700) AND full Windows CJK
     * fallback (Microsoft YaHei UI) without missing glyphs!
     */
    val defaultUiFontFamily: FontFamily by lazy {
        FontFamily.SansSerif
    }

    val defaultMonoFontFamily: FontFamily by lazy {
        runCatching {
            val mono = existingSystemFont("CascadiaMono.ttf", "consola.ttf")
            if (mono != null) {
                FontFamily(
                    Font(file = mono, weight = FontWeight.Normal),
                    Font(file = mono, weight = FontWeight.Medium),
                    Font(file = mono, weight = FontWeight.SemiBold),
                )
            } else {
                FontFamily.Monospace
            }
        }.getOrDefault(FontFamily.Monospace)
    }

    fun textRoles(fontFamily: FontFamily = defaultUiFontFamily): MeluXTextRoles = MeluXTextRoles(
        largeTitle = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 34.sp,
            lineHeight = 41.sp,
            letterSpacing = 0.40.sp,
            lineHeightStyle = DefaultLineHeightStyle,
        ),
        title1 = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 28.sp,
            lineHeight = 34.sp,
            letterSpacing = 0.38.sp,
            lineHeightStyle = DefaultLineHeightStyle,
        ),
        title2 = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 22.sp,
            lineHeight = 28.sp,
            letterSpacing = (-0.26).sp,
            lineHeightStyle = DefaultLineHeightStyle,
        ),
        title3 = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 20.sp,
            lineHeight = 25.sp,
            letterSpacing = (-0.45).sp,
            lineHeightStyle = DefaultLineHeightStyle,
        ),
        headline = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            lineHeight = 22.sp,
            letterSpacing = (-0.43).sp,
            lineHeightStyle = DefaultLineHeightStyle,
        ),
        body = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 17.sp,
            lineHeight = 22.sp,
            letterSpacing = (-0.43).sp,
            lineHeightStyle = DefaultLineHeightStyle,
        ),
        callout = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 16.sp,
            lineHeight = 21.sp,
            letterSpacing = (-0.31).sp,
            lineHeightStyle = DefaultLineHeightStyle,
        ),
        subheadline = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            letterSpacing = (-0.23).sp,
            lineHeightStyle = DefaultLineHeightStyle,
        ),
        footnote = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            letterSpacing = (-0.08).sp,
            lineHeightStyle = DefaultLineHeightStyle,
        ),
        caption1 = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.sp,
            lineHeightStyle = DefaultLineHeightStyle,
        ),
        caption2 = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 11.sp,
            lineHeight = 13.sp,
            letterSpacing = 0.06.sp,
            lineHeightStyle = DefaultLineHeightStyle,
        ),
        monoSmall = TextStyle(
            fontFamily = defaultMonoFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            lineHeightStyle = DefaultLineHeightStyle,
        ),
    )

    /**
     * Exact upstream `glasmioTypography` mapping (GlasmioTheme.kt:56-75).
     */
    fun typography(fontFamily: FontFamily = defaultUiFontFamily): Typography {
        val roles = textRoles(fontFamily)
        return Typography(
            displayLarge = roles.largeTitle,
            displayMedium = roles.title1.copy(fontWeight = FontWeight.Bold),
            displaySmall = roles.title2,
            headlineLarge = roles.largeTitle,
            headlineMedium = roles.title1.copy(fontWeight = FontWeight.Bold),
            headlineSmall = roles.title2,
            titleLarge = roles.title3.copy(fontWeight = FontWeight.SemiBold),
            titleMedium = roles.headline,
            titleSmall = roles.subheadline.copy(fontWeight = FontWeight.SemiBold),
            bodyLarge = roles.body,
            bodyMedium = roles.subheadline,
            bodySmall = roles.footnote,
            labelLarge = roles.body.copy(fontWeight = FontWeight.SemiBold),
            labelMedium = roles.caption1,
            labelSmall = roles.caption2,
        )
    }
}

@Immutable
data class MeluXTextRoles(
    val largeTitle: TextStyle = TextStyle(fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.40.sp),
    val title1: TextStyle = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.38.sp),
    val title2: TextStyle = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.26).sp),
    val title3: TextStyle = TextStyle(fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.45).sp),
    val headline: TextStyle = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.43).sp),
    val body: TextStyle = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.43).sp),
    val callout: TextStyle = TextStyle(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.31).sp),
    val subheadline: TextStyle = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.23).sp),
    val footnote: TextStyle = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.08).sp),
    val caption1: TextStyle = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp),
    val caption2: TextStyle = TextStyle(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.06.sp),
    val monoSmall: TextStyle = TextStyle(
        fontFamily = MeluXTypographyProvider.defaultMonoFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    ),
)

/**
 * Semantic iOS / Glasmio typography roles matching upstream `IosTypography` (GlassTokens.kt:76-129).
 */
object IosTypography {
    val fontFamily: FontFamily
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.bodyLarge.fontFamily ?: FontFamily.Default
    val largeTitle: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.headlineLarge
    val title1: TextStyle
        @Composable @ReadOnlyComposable
        get() = LocalMeluXTextRoles.current.title1
    val title2: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.headlineSmall
    val title3: TextStyle
        @Composable @ReadOnlyComposable
        get() = LocalMeluXTextRoles.current.title3
    val headline: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.titleMedium
    val body: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.bodyLarge
    val callout: TextStyle
        @Composable @ReadOnlyComposable
        get() = LocalMeluXTextRoles.current.callout
    val subheadline: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.bodyMedium
    val footnote: TextStyle
        @Composable @ReadOnlyComposable
        get() = LocalMeluXTextRoles.current.footnote
    val caption1: TextStyle
        @Composable @ReadOnlyComposable
        get() = LocalMeluXTextRoles.current.caption1
    val caption2: TextStyle
        @Composable @ReadOnlyComposable
        get() = LocalMeluXTextRoles.current.caption2
    val caption: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.labelMedium
}
