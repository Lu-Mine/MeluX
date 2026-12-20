/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio NavigationGlassGeometry.kt, NavigationMaterialRenderer.kt,
 * NavigationDropShadow.kt, NativeGlassCompletion.kt & NativeVibrantColorMatrix.kt (main@64b2d00).
 * Pure SkSL + Kotlin desktop port of iOS 27 QuartzCore AIR Liquid Glass optical parameters,
 * prominent tint matrices, and vibrant specular highlight color matrices.
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Upstream Glasmio adaptive optical geometry measured across 50, 150, and 200 pt specimens
 * (in logical dp before density scaling).
 */
data class NavigationGlassGeometryProfile(
    val blurRadiusDp: Float,
    val innerHeightDp: Float,
    val innerAmountDp: Float,
    val outerHeightDp: Float,
    val outerAmountDp: Float,
    val mainBlurDistance0: Float,
    val mainBlurAlpha0: Float,
    val mainBlurAlpha1: Float,
)

enum class NavigationGlassMaterial { Adaptive, RegularSmall, RegularMedium, RegularLarge }

data class NativeNavigationShadowProfile(
    val radiusDp: Float,
    val opacity: Float,
)

fun navigationGlassSizeProgress(minimumDimensionDp: Float): Float =
    (((minimumDimensionDp.takeIf { it.isFinite() } ?: 50f) - 64f) / 96f).coerceIn(0f, 1f)

fun navigationGlassUsesLargeFace(minimumDimensionDp: Float): Boolean =
    minimumDimensionDp.isFinite() && minimumDimensionDp > 128f

fun navigationGlassGeometryProfile(
    minimumDimensionDp: Float,
    clear: Boolean = false,
): NavigationGlassGeometryProfile {
    val extent = minimumDimensionDp.takeIf { it.isFinite() && it > 0f } ?: 50f
    return if (clear) {
        NavigationGlassGeometryProfile(
            blurRadiusDp = 0.75f,
            innerHeightDp = 18f,
            innerAmountDp = 32.5f,
            outerHeightDp = 6.25f,
            outerAmountDp = 10f,
            mainBlurDistance0 = -extent * 0.5f,
            mainBlurAlpha0 = 1.0f,
            mainBlurAlpha1 = 0.5f,
        )
    } else {
        val sizeProgress = navigationGlassSizeProgress(extent)
        NavigationGlassGeometryProfile(
            blurRadiusDp = 5f,
            innerHeightDp = min(extent * 0.25f, 20f),
            innerAmountDp = min(extent * 0.50f, 60f),
            outerHeightDp = max(16f, extent * 0.20f),
            outerAmountDp = max(16f, extent * 0.25f),
            mainBlurDistance0 = -extent * 0.5f,
            mainBlurAlpha0 = 0.8f * sizeProgress,
            mainBlurAlpha1 = 0.4f * sizeProgress,
        )
    }
}

fun navigationNativeShadowProfile(
    minimumDimensionDp: Float,
    clear: Boolean = false,
    material: NavigationGlassMaterial = NavigationGlassMaterial.Adaptive,
): NativeNavigationShadowProfile {
    if (clear) return NativeNavigationShadowProfile(0f, 0f)
    return when (material) {
        NavigationGlassMaterial.RegularSmall -> NativeNavigationShadowProfile(
            radiusDp = 4f,
            opacity = 0.04f,
        )
        NavigationGlassMaterial.RegularMedium,
        NavigationGlassMaterial.RegularLarge,
        -> NativeNavigationShadowProfile(
            radiusDp = 24f,
            opacity = 0.60f,
        )
        NavigationGlassMaterial.Adaptive -> {
            val t = navigationGlassSizeProgress(minimumDimensionDp)
            NativeNavigationShadowProfile(
                radiusDp = 4f + 20f * t,
                opacity = 0.04f + 0.56f * t,
            )
        }
    }
}

fun navigationShadowSupportPx(radiusDp: Float, density: Float): Float =
    if (radiusDp > 0f) radiusDp * density * 2f + 8f * density + 1f else 0f

/** Exact upstream key/fill exterior stroke alignment threshold. */
fun navigationGlassKeyThreshold(
    isDark: Boolean,
    clearFraction: Float,
    headroom: Float = 1.0f,
    maximumHeadroom: Float = 1.2f,
): Float {
    val progress = if (maximumHeadroom > 1f) {
        ((minOf(headroom.takeIf { it.isFinite() } ?: 1f, maximumHeadroom) - 1f)
            .coerceAtLeast(0f) / (maximumHeadroom - 1f))
    } else 1f
    val regular = if (isDark) {
        1.3089969389957472f
    } else {
        1.8500490071139892f + (1.6755160819145563f - 1.8500490071139892f) * progress
    }
    return cos(regular + (1.3089969389957472f - regular) * clearFraction.coerceIn(0f, 1f))
}

/**
 * Exact upstream Glasmio prominent tint 3x4 color matrix (NavigationMaterialRenderer.kt).
 * Maps backdrop luminance onto a lush HSL-calibrated tint ramp while preserving glass refraction.
 */
fun navigationTintMatrix(tint: Color, isDark: Boolean): FloatArray {
    val rgb = tint.convert(ColorSpaces.Srgb)
    val color = floatArrayOf(rgb.red, rgb.green, rgb.blue)
    val highest = max(color[0], max(color[1], color[2]))
    val lowest = min(color[0], min(color[1], color[2]))
    val chroma = highest - lowest
    val lightness = (highest + lowest) * 0.5f
    val saturation = if (chroma == 0f) 0f else chroma / (1f - abs(2f * lightness - 1f))
    val hue = if (chroma == 0f) 0f else when (highest) {
        color[0] -> ((color[1] - color[2]) / chroma + 6f) % 6f
        color[1] -> (color[2] - color[0]) / chroma + 2f
        else -> (color[0] - color[1]) / chroma + 4f
    }
    val mappedLightness = (if (isDark) 1.1f else 0.6f) * lightness
    val mappedChroma = (1f - abs(2f * mappedLightness - 1f)) * ((if (isDark) 0.95f else 1.2f) * saturation)
    val secondary = mappedChroma * (1f - abs(hue % 2f - 1f))
    val base = mappedLightness - mappedChroma * 0.5f
    val endpoint = when {
        hue < 1f -> floatArrayOf(mappedChroma, secondary, 0f)
        hue < 2f -> floatArrayOf(secondary, mappedChroma, 0f)
        hue < 3f -> floatArrayOf(0f, mappedChroma, secondary)
        hue < 4f -> floatArrayOf(0f, secondary, mappedChroma)
        hue < 5f -> floatArrayOf(secondary, 0f, mappedChroma)
        else -> floatArrayOf(mappedChroma, 0f, secondary)
    }.map { (it + base).coerceIn(0f, 1f) }
    val result = FloatArray(12)
    repeat(3) { row ->
        val scale = if (isDark) (endpoint[row] - color[row]) / 0.6f
        else (color[row] - endpoint[row]) / 0.85f
        result[row * 4] = scale * 0.2126f
        result[row * 4 + 1] = scale * 0.7152f
        result[row * 4 + 2] = scale * 0.0722f
        result[row * 4 + 3] = (if (isDark) color[row] else endpoint[row]) - 0.15f * scale
    }
    return result
}

/**
 * Upstream CAColorMatrix highlight colorization matrices (NativeVibrantColorMatrix.kt).
 * Evaluates specular edge highlights against the refracted glass pixels underneath instead
 * of overlaying flat white strokes.
 */
class NativeVibrantColorMatrix(
    values: FloatArray,
    val clampLimit: Float = 1.2f,
    val preserveHue: Boolean = false,
) {
    init {
        require(values.size == 20)
    }

    val row0: FloatArray = floatArrayOf(values[0], values[1], values[2], values[3])
    val row1: FloatArray = floatArrayOf(values[5], values[6], values[7], values[8])
    val row2: FloatArray = floatArrayOf(values[10], values[11], values[12], values[13])
    val row3: FloatArray = floatArrayOf(values[15], values[16], values[17], values[18])
    val bias: FloatArray = floatArrayOf(values[4], values[9], values[14], values[19])
    val clamp: FloatArray = floatArrayOf(clampLimit, if (preserveHue) 1f else 0f)

    fun configure(shader: SkikoRuntimeShader) {
        shader.setFloatUniform("nativeVibrantRow0", row0)
        shader.setFloatUniform("nativeVibrantRow1", row1)
        shader.setFloatUniform("nativeVibrantRow2", row2)
        shader.setFloatUniform("nativeVibrantRow3", row3)
        shader.setFloatUniform("nativeVibrantBias", bias)
        shader.setFloatUniform("nativeVibrantClamp", clamp)
    }

    companion object {
        val RegularHighlight = NativeVibrantColorMatrix(
            floatArrayOf(
                1.1201999187f, -0.1894000024f, -0.0189999994f, 0f, 0.1471000016f,
                -0.0562999994f, 0.9870999455f, -0.0190999992f, 0f, 0.1471000016f,
                -0.0562999994f, -0.1893000007f, 1.1574000120f, 0f, 0.1471000016f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )

        val ClearHighlight = NativeVibrantColorMatrix(
            floatArrayOf(
                1.3191999197f, -0.0477999970f, -0.0046999999f, 0f, 0.1999999881f,
                -0.0142000001f, 1.2855999470f, -0.0047999998f, 0f, 0.1999999881f,
                -0.0142000001f, -0.0475999974f, 1.3284999132f, 0f, 0.1999999881f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
    }
}

const val NativeVibrantColorMatrixFunctions = """
uniform float4 nativeVibrantRow0;
uniform float4 nativeVibrantRow1;
uniform float4 nativeVibrantRow2;
uniform float4 nativeVibrantRow3;
uniform float4 nativeVibrantBias;
uniform float2 nativeVibrantClamp;

float4 nativeVibrantColorMatrix(float4 mask, float4 sampledBackdrop) {
    float4 inputColor = float4(sampledBackdrop.rgb / max(sampledBackdrop.a, 0.000001), sampledBackdrop.a);
    float4 transformed = float4(
        dot(nativeVibrantRow0, inputColor),
        dot(nativeVibrantRow1, inputColor),
        dot(nativeVibrantRow2, inputColor),
        dot(nativeVibrantRow3, inputColor)
    ) + nativeVibrantBias;
    float matrixAlpha = clamp(transformed.a, 0.0, 1.0);
    float4 result = float4(transformed.rgb * matrixAlpha, matrixAlpha) * mask.a;
    if (nativeVibrantClamp.x > 0.0) {
        float3 straight = result.rgb / max(result.a, 0.000001);
        if (nativeVibrantClamp.y > 0.0) {
            float maximum = max(max(straight.r, straight.g), straight.b);
            if (maximum > nativeVibrantClamp.x) straight *= nativeVibrantClamp.x / maximum;
        } else {
            straight = clamp(straight, float3(-0.75), float3(nativeVibrantClamp.x));
        }
        result.rgb = straight * result.a;
    }
    return result;
}
"""

const val NativeGlassStrokeAndTintMaskFunctions = """
float nativeGlassStrokeKeyFill(float3 field, float density, float shapeAlpha, float threshold) {
    float aa = max(abs(field.y) + abs(field.z), 0.0001);
    float coverage = nativeGlassShapeCoverage(field, shapeAlpha);
    float height = 0.5333333333333333 * density;
    float strip = (1.0 - coverage) * clamp((height - field.x) / aa + 0.5, 0.0, 1.0) * shapeAlpha;
    float key = strip * nativeHighlightAngular(field.y, threshold);
    float fill = strip * nativeHighlightAngular(-field.y, threshold);
    return nativeHighlightBias(key, 0.5) + nativeHighlightBias(fill, 0.5);
}

float nativeCompletionTintMask(float3 field, float density) {
    float aa = clamp(abs(field.y) + abs(field.z), 0.0001, 1.0);
    float mask = clamp(0.5 - (field.x - 0.5333333333333333 * density) / aa, 0.0, 1.0);
    if (field.x <= 0.0 || mask <= 0.0) return mask;
    float x = clamp(field.x / (10.0 * density), 0.0, 1.0);
    float t = x;
    for (int i = 0; i < 4; i++) {
        float s = 1.0 - t;
        float q = 3.0 * s * s * t * 0.60938 + 3.0 * s * t * t * 0.47124 + t * t * t;
        float derivative = 3.0 * s * s * 0.60938 + 6.0 * s * t * (0.47124 - 0.60938)
            + 3.0 * t * t * (1.0 - 0.47124);
        t = clamp(t - (q - x) / derivative, 0.0, 1.0);
    }
    float s = 1.0 - t;
    float eased = 3.0 * s * s * t * 0.00663 + 3.0 * s * t * t * 0.99115 + t * t * t;
    return mask * (1.0 - eased);
}
"""
