/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Compliant Windows-native typography provider.
 * Strictly excludes Apple proprietary fonts (sf_pro.ttf / SF Symbols).
 */

package io.github.lumine.melux.glasmio.core

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.sp
import java.io.File

/**
 * Resolves compliant Windows system fonts (Segoe UI Variable / Segoe UI + Microsoft YaHei UI)
 * with graceful fallback to [FontFamily.SansSerif]. Never loads or redistributes Apple fonts.
 */
object MeluXTypographyProvider {

    private val windowsFontsDir = File(System.getenv("WINDIR") ?: "C:\\Windows", "Fonts")

    private fun existingSystemFont(vararg candidates: String): File? =
        candidates.asSequence()
            .map { File(windowsFontsDir, it) }
            .firstOrNull { it.isFile && it.canRead() }

    /**
     * Resolves a clean desktop sans-serif family using local OS-installed Windows fonts.
     * Falls back cleanly to [FontFamily.SansSerif] on any configuration where direct files are absent.
     */
    val defaultUiFontFamily: FontFamily by lazy {
        runCatching {
            val regular = existingSystemFont("SegUIVar.ttf", "segoeui.ttf")
            val medium = existingSystemFont("seguisb.ttf", "SegUIVar.ttf", "segoeui.ttf")
            val bold = existingSystemFont("segoeuib.ttf", "SegUIVar.ttf", "segoeui.ttf")
            if (regular != null && medium != null && bold != null) {
                FontFamily(
                    Font(file = regular, weight = FontWeight.Normal),
                    Font(file = medium, weight = FontWeight.Medium),
                    Font(file = medium, weight = FontWeight.SemiBold),
                    Font(file = bold, weight = FontWeight.Bold),
                )
            } else {
                FontFamily.SansSerif
            }
        }.getOrDefault(FontFamily.SansSerif)
    }

    val defaultMonoFontFamily: FontFamily by lazy {
        runCatching {
            val mono = existingSystemFont("CascadiaMono.ttf", "consola.ttf")
            if (mono != null) {
                FontFamily(Font(file = mono, weight = FontWeight.Normal))
            } else {
                FontFamily.Monospace
            }
        }.getOrDefault(FontFamily.Monospace)
    }

    fun typography(fontFamily: FontFamily = defaultUiFontFamily): Typography = Typography(
        displayLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 34.sp,
            lineHeight = 40.sp,
            letterSpacing = (-0.4).sp,
        ),
        headlineLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 28.sp,
            lineHeight = 34.sp,
            letterSpacing = (-0.3).sp,
        ),
        headlineMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 22.sp,
            lineHeight = 28.sp,
            letterSpacing = (-0.2).sp,
        ),
        headlineSmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 19.sp,
            lineHeight = 24.sp,
        ),
        titleLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            lineHeight = 22.sp,
        ),
        titleMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            lineHeight = 20.sp,
        ),
        titleSmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        ),
        bodyLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 15.sp,
            lineHeight = 21.sp,
        ),
        bodyMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        ),
        bodySmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        ),
        labelLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            lineHeight = 18.sp,
        ),
        labelMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        ),
        labelSmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            lineHeight = 14.sp,
        ),
    )
}

@Immutable
data class MeluXTextRoles(
    val monoSmall: TextStyle = TextStyle(
        fontFamily = MeluXTypographyProvider.defaultMonoFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    ),
)
