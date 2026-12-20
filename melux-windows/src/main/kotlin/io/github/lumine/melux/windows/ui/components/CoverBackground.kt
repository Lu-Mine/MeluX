/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Cover-derived ambient page background: a two-stop vertical gradient animated from the
 * artwork's dominant hue, matching upstream MeiloX `rememberCoverBackground`.
 */

package io.github.lumine.melux.windows.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.windows.ui.LocalArtworkLoader
import io.github.lumine.melux.windows.ui.LocalColorfulPageBackgrounds
import kotlin.math.abs

private const val SAMPLE_EDGE = 24

/** Dominant colour plus a darker stop derived from it, clamped for readable text on top. */
data class CoverPaletteColors(val primary: Color, val end: Color)

private fun extractAmbientColor(bitmap: ImageBitmap?): Color? {
    if (bitmap == null || bitmap.width <= 0 || bitmap.height <= 0) return null
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    if (!runCatching { bitmap.readPixels(pixels) }.isSuccess) return null

    val stepX = (w / SAMPLE_EDGE).coerceAtLeast(1)
    val stepY = (h / SAMPLE_EDGE).coerceAtLeast(1)
    var sumR = 0f
    var sumG = 0f
    var sumB = 0f
    var count = 0
    var best: Color? = null
    var bestScore = -1f
    val hsl = FloatArray(3)

    var y = 0
    while (y < h) {
        var x = 0
        while (x < w) {
            val px = pixels[y * w + x]
            val alpha = (px ushr 24) and 0xFF
            if (alpha >= 128) {
                val r = ((px ushr 16) and 0xFF) / 255f
                val g = ((px ushr 8) and 0xFF) / 255f
                val b = (px and 0xFF) / 255f
                sumR += r; sumG += g; sumB += b; count++
                rgbToHsl(r, g, b, hsl)
                val score = hsl[1] * (1f - abs(hsl[2] - 0.5f) * 1.2f)
                if (score > bestScore) {
                    bestScore = score
                    best = Color(r, g, b, 1f)
                }
            }
            x += stepX
        }
        y += stepY
    }
    if (count == 0) return null
    return best ?: Color(sumR / count, sumG / count, sumB / count, 1f)
}

private fun rgbToHsl(r: Float, g: Float, b: Float, out: FloatArray) {
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val l = (max + min) * 0.5f
    if (max == min) {
        out[0] = 0f; out[1] = 0f; out[2] = l
        return
    }
    val d = max - min
    val s = if (l > 0.5f) d / (2f - max - min) else d / (max + min)
    val hue = when (max) {
        r -> ((g - b) / d + if (g < b) 6f else 0f)
        g -> ((b - r) / d + 2f)
        else -> ((r - g) / d + 4f)
    } / 6f
    out[0] = hue; out[1] = s; out[2] = l
}

/** Adjusts the extracted hue to a page background that keeps body text legible. */
private fun toPageColor(color: Color, isDark: Boolean): Color {
    val hsl = FloatArray(3)
    rgbToHsl(color.red, color.green, color.blue, hsl)
    val target = if (isDark) 0.16f else 0.88f
    val saturation = (hsl[1] * (if (isDark) 0.72f else 0.42f)).coerceIn(0.05f, 0.55f)
    return hslToColor(hsl[0], saturation, target)
}

private fun endStopFor(color: Color, isDark: Boolean): Color {
    val hsl = FloatArray(3)
    rgbToHsl(color.red, color.green, color.blue, hsl)
    val target = if (isDark) 0.06f else 0.97f
    return hslToColor(hsl[0], (hsl[1] * 0.9f).coerceIn(0.03f, 0.5f), target)
}

private fun hslToColor(h: Float, s: Float, l: Float): Color {    if (s <= 0.0001f) return Color(l, l, l, 1f)
    val q = if (l < 0.5f) l * (1f + s) else l + s - l * s
    val p = 2f * l - q
    fun hue(t0: Float): Float {
        var t = t0
        if (t < 0f) t += 1f
        if (t > 1f) t -= 1f
        return when {
            t < 1f / 6f -> p + (q - p) * 6f * t
            t < 1f / 2f -> q
            t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
            else -> p
        }
    }
    return Color(hue(h + 1f / 3f), hue(h), hue(h - 1f / 3f), 1f)
}

/**
 * Full-bleed gradient behind a detail page. Falls back to the plain grouped background when the
 * preference is off or the artwork cannot be decoded.
 */
@Composable
fun CoverBackground(
    artworkUrl: String?,
    modifier: Modifier = Modifier,
) {
    val colors = GlasmioTheme.colors
    val enabled = LocalColorfulPageBackgrounds.current
    val loader = LocalArtworkLoader.current
    val url = artworkUrl.orEmpty()

    var extracted by remember(url, colors.isDark) { mutableStateOf<CoverPaletteColors?>(null) }

    LaunchedEffect(url, enabled, colors.isDark) {
        if (!enabled || url.isBlank()) {
            extracted = null
            return@LaunchedEffect
        }
        val bitmap = runCatching { loader.load(url, 96) }.getOrNull()
        val base = extractAmbientColor(bitmap)
        extracted = base?.let {
            val start = toPageColor(it, colors.isDark)
            CoverPaletteColors(start, endStopFor(start, colors.isDark))
        }
    }

    val fallback = colors.groupedBackground
    val startColor by animateColorAsState(
        targetValue = extracted?.primary ?: fallback,
        animationSpec = tween(600),
        label = "coverStart",
    )
    val targetEnd = extracted?.end ?: fallback
    val animatedEnd by animateColorAsState(
        targetValue = targetEnd,
        animationSpec = tween(600),
        label = "coverEnd",
    )
    val endColor = if (abs(animatedEnd.luminance() - startColor.luminance()) <= startColor.luminance() * 0.12f + 0.02f) {
        startColor
    } else {
        animatedEnd
    }

    Box(
        modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(startColor, endColor))),
    )
}

/**
 * Cover-derived accent colour for the whole app chrome. Returns `null` while disabled, loading or on
 * undecodable artwork so the caller keeps the brand accent instead of flashing a guess.
 */
@Composable
fun rememberDynamicAccent(
    artworkUrl: String?,
    enabled: Boolean,
    isDark: Boolean,
): Color? {
    val loader = LocalArtworkLoader.current
    val url = artworkUrl.orEmpty()
    var accent by remember(url, enabled, isDark) { mutableStateOf<Color?>(null) }
    LaunchedEffect(url, enabled, isDark) {
        if (!enabled || url.isBlank()) {
            accent = null
            return@LaunchedEffect
        }
        val bitmap = runCatching { loader.load(url, 96) }.getOrNull()
        val base = extractAmbientColor(bitmap) ?: return@LaunchedEffect run { accent = null }
        accent = toPageColor(base, isDark).let { page ->
            val hsl = FloatArray(3)
            rgbToHsl(page.red, page.green, page.blue, hsl)
            hslToColor(hsl[0], (hsl[1] * 2.4f).coerceIn(0.35f, 0.9f), if (isDark) 0.62f else 0.52f)
        }
    }
    return accent
}
