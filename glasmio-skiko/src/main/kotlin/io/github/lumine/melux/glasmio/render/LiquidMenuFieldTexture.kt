/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio LiquidMenuMorphSurface.kt & GlassMorphRenderer.kt (main@64b2d00).
 * Uploads signed FP16 (IEEE-754 binary16) SDF textures directly to Skia via
 * ColorType.RGBA_F16 / ColorAlphaType.UNPREMUL / ColorSpace.sRGBLinear.
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.ui.geometry.Offset
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure Kotlin IEEE-754 binary16 (FP16) bit encoder replacing Android's android.util.Half.toHalf.
 * Preserves signed distance values and unit gradients without RGBA8 quantization or premultiplication.
 */
fun floatToHalfBits(value: Float): Short {
    val bits = value.toRawBits()
    val sign = (bits ushr 16) and 0x8000
    val exp = (bits ushr 23) and 0xFF
    val mantissa = bits and 0x7FFFFF

    if (exp == 0xFF) {
        // Inf or NaN
        val halfMantissa = if (mantissa != 0) 0x0200 or (mantissa ushr 13) else 0
        return (sign or 0x7C00 or halfMantissa).toShort()
    }

    val adjustedExp = exp - 127 + 15
    if (adjustedExp >= 0x1F) {
        // Overflow -> Inf
        return (sign or 0x7C00).toShort()
    }
    if (adjustedExp <= 0) {
        if (adjustedExp < -10) return sign.toShort()
        val m = (mantissa or 0x800000) ushr (1 - adjustedExp)
        val rounded = (m + 0x1000 + ((m ushr 13) and 1)) ushr 13
        return (sign or rounded).toShort()
    }
    val rounded = mantissa + 0x1000 + ((mantissa ushr 13) and 1)
    if (rounded >= 0x800000) {
        val nextExp = adjustedExp + 1
        return if (nextExp >= 0x1F) (sign or 0x7C00).toShort() else (sign or (nextExp shl 10)).toShort()
    }
    return (sign or (adjustedExp shl 10) or (rounded ushr 13)).toShort()
}

/**
 * Skia FP16 (RGBA_F16, linear, unpremultiplied) SDF texture manager for [LiquidMenuContour].
 */
class SkikoLiquidMenuFieldTexture {
    private var image: Image? = null
    private var shader: Shader? = null
    private var generation = Long.MIN_VALUE
    private var sampled: LiquidMenuGaussianField? = null
    private var stagingBytes: ByteArray = ByteArray(0)

    var origin: Offset = Offset.Zero
        private set
    val step: Float get() = sampled?.step ?: 1f
    val width: Int get() = sampled?.width ?: 1
    val height: Int get() = sampled?.height ?: 1
    val inputShader: Shader? get() = if (sampled != null) shader else null

    fun update(field: LiquidMenuGaussianField?, offset: Offset = Offset.Zero) {
        val prev = sampled
        sampled = field
        if (field == null || field.width < 2 || field.height < 2) {
            releaseCurrent()
            generation = Long.MIN_VALUE
            return
        }
        origin = field.origin + offset
        if (prev === field && generation == field.generation && shader != null) return
        generation = field.generation

        val rowBytes = field.width * 8 // 4 channels * 2 bytes (FP16)
        val totalBytes = rowBytes * field.height
        if (stagingBytes.size < totalBytes) {
            stagingBytes = ByteArray(totalBytes)
        }
        val buf = ByteBuffer.wrap(stagingBytes, 0, totalBytes).order(ByteOrder.LITTLE_ENDIAN)
        val rgba = field.rgba
        val floatsCount = field.width * field.height * 4
        for (i in 0 until floatsCount) {
            buf.putShort(floatToHalfBits(rgba[i]))
        }

        val info = ImageInfo(
            width = field.width,
            height = field.height,
            colorType = ColorType.RGBA_F16,
            alphaType = ColorAlphaType.UNPREMUL,
            colorSpace = null,
        )
        val newImage = Image.makeRaster(info, stagingBytes, rowBytes)
        val newShader = newImage.makeShader(
            tmx = FilterTileMode.CLAMP,
            tmy = FilterTileMode.CLAMP,
            sampling = SamplingMode.LINEAR,
        )
        releaseCurrent()
        image = newImage
        shader = newShader
    }

    private fun releaseCurrent() {
        shader?.close()
        shader = null
        image?.close()
        image = null
    }

    fun close() {
        releaseCurrent()
        sampled = null
    }
}

private val EmptyFieldShader: Shader by lazy {
    val bytes = ByteArray(4) { 0 }
    val img = Image.makeRaster(
        ImageInfo(1, 1, ColorType.RGBA_8888, ColorAlphaType.PREMUL),
        bytes,
        4,
    )
    img.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.DEFAULT)
}

fun bindLiquidMenuField(
    shader: SkikoRuntimeShader,
    field: SkikoLiquidMenuFieldTexture?,
    coordinateScale: Offset = Offset(1f, 1f),
    coordinateOffset: Offset = Offset.Zero,
) {
    val input = field?.inputShader
    shader.setChildShader("smoothedField", input ?: EmptyFieldShader)
    shader.setFloatUniform("smoothedFieldEnabled", if (input != null) 1f else 0f)
    val step = field?.step ?: 1f
    val origin = field?.origin ?: Offset.Zero
    shader.setFloatUniform(
        "fieldCoordinateScale",
        1f / (coordinateScale.x * step),
        1f / (coordinateScale.y * step),
    )
    shader.setFloatUniform(
        "fieldCoordinateOffset",
        (-coordinateOffset.x / coordinateScale.x - origin.x) / step + 0.5f,
        (-coordinateOffset.y / coordinateScale.y - origin.y) / step + 0.5f,
    )
    val distanceScale = minOf(coordinateScale.x, coordinateScale.y)
    shader.setFloatUniform("fieldDistanceScale", distanceScale)
    shader.setFloatUniform(
        "fieldGradientScale",
        distanceScale / coordinateScale.x,
        distanceScale / coordinateScale.y,
    )
    shader.setFloatUniform(
        "fieldExtent",
        field?.width?.toFloat() ?: 1f,
        field?.height?.toFloat() ?: 1f,
    )
}

const val LiquidMorphFieldShader = NativeGlassSdfFunctions + """
uniform shader smoothedField;
uniform float smoothedFieldEnabled;
uniform float2 fieldCoordinateScale;
uniform float2 fieldCoordinateOffset;
uniform float fieldDistanceScale;
uniform float2 fieldGradientScale;
uniform float2 fieldExtent;

float3 roundedFieldGradient(float2 point, float2 origin, float2 extent, float2 radii) {
    return nativeGlassRoundedField(point - origin, extent, radii, 0.5);
}

float3 liquidAnalyticFieldGradient(float2 point) {
    float3 a = roundedFieldGradient(point, center, halfSize, cornerRadii);
    if (secondaryEnabled < 0.5) return a;
    float3 b = roundedFieldGradient(point, secondaryCenter, secondaryHalfSize, secondaryRadii);
    float k = smoothing * clamp(0.5 - 0.5 * dot(a.yz, b.yz), 0.0, 1.0);
    if (k <= 0.000001) return a.x < b.x ? a : b;
    float h = clamp(0.5 + 0.5 * (a.x - b.x) / k, 0.0, 1.0);
    return float3(mix(a.x, b.x, h) - k * h * (1.0 - h), mix(a.yz, b.yz, h));
}

float3 liquidFieldGradient(float2 point) {
    if (smoothedFieldEnabled > 0.5) {
        float2 pixel = point * fieldCoordinateScale + fieldCoordinateOffset;
        if (pixel.x >= 0.5 && pixel.y >= 0.5 &&
            pixel.x <= fieldExtent.x - 0.5 && pixel.y <= fieldExtent.y - 0.5) {
            float3 field = smoothedField.eval(pixel).rgb;
            return field * float3(fieldDistanceScale, fieldGradientScale);
        }
    }
    return liquidAnalyticFieldGradient(point);
}
"""

/**
 * Combined Liquid Menu Morph backdrop + CASDF refraction + specular highlight shader
 * driven by the FP16 smoothed SDF texture.
 */
const val LiquidMenuMorphGlassShader = """
uniform shader content;
uniform float2 captureOrigin;
uniform float2 sampleExtent;
uniform float2 center;
uniform float2 halfSize;
uniform float2 cornerRadii;
uniform float secondaryEnabled;
uniform float2 secondaryCenter;
uniform float2 secondaryHalfSize;
uniform float2 secondaryRadii;
uniform float smoothing;
uniform float height;
uniform float amount;
uniform float pointScale;
uniform float4 faceCurve;
uniform float4 faceFill;
uniform float4 surfaceTint;
uniform float highlightAlpha;
uniform float keyThreshold;
""" + LiquidMorphFieldShader + NativeGlassRefractionFunctions + NativeGlassEdgeFunctions + NativeCasdfHighlightMaskFunctions + NativeGlassStrokeAndTintMaskFunctions + NativeVibrantColorMatrixFunctions + """
half4 sampleClamped(float2 c) {
    return content.eval(clamp(c, float2(0.5), sampleExtent - float2(0.5)));
}

float3 morphApplyFace(float3 rgb) {
    float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
    if (faceCurve.w > 0.0) {
        float gain = clamp(1.0 - luma * faceCurve.w, 0.0, 1.0);
        rgb = mix(float3(luma * gain), rgb * gain, 1.0 + 0.3 * (1.0 - gain));
        luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
    }
    rgb = (luma * (faceCurve.z - faceCurve.y) + faceCurve.y) + (rgb - float3(luma)) * faceCurve.x;
    rgb = mix(rgb, faceFill.rgb, faceFill.a);
    return rgb;
}

half4 main(float2 coord) {
    float2 localP = coord - captureOrigin;
    float3 field = liquidFieldGradient(localP);
    float coverage = nativeGlassShapeCoverage(field, 1.0);
    float key = coverage < 1.0 ? nativeGlassStrokeKeyFill(field, pointScale, 1.0, keyThreshold) : 0.0;
    if (coverage <= 0.001 && key <= 0.001) return half4(0.0);

    float disp = nativeGlassDisplacement(field.x, 1.0 / max(height, 0.001), -amount);
    float2 refracted = coord + field.yz * disp;
    half4 base = sampleClamped(refracted);
    float3 rgb = morphApplyFace(float3(base.rgb) / max(float(base.a), 0.0001));
    if (surfaceTint.a > 0.0001) {
        rgb = mix(rgb, surfaceTint.rgb, surfaceTint.a);
    }

    float surfaceAlpha = coverage;
    if (key > 0.0001) {
        rgb *= 1.0 + (-0.3) * key * (3.0 - 2.0 * clamp(rgb, 0.0, 1.0));
        surfaceAlpha = coverage + (1.0 - coverage) * key;
    }

    float specMask = (highlightAlpha > 0.0 && -field.x < 8.0 * pointScale + 1.0)
        ? nativeCasdfHighlightCoverage(field.x, field.yz, pointScale, 0.0, 0.75) * highlightAlpha
        : 0.0;
    if (specMask > 0.0001) {
        float4 actual = float4(clamp(rgb, 0.0, 1.5), 1.0);
        float4 light = nativeVibrantColorMatrix(float4(0.0, 0.0, 0.0, specMask), actual);
        rgb = light.rgb + rgb * (1.0 - light.a);
        surfaceAlpha = light.a + surfaceAlpha * (1.0 - light.a);
    }

    return half4(clamp(rgb, 0.0, 1.0) * surfaceAlpha, clamp(surfaceAlpha, 0.0, 1.0));
}
"""
