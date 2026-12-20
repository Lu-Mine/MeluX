/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio NativeGlassMipPyramid.kt, NavigationGlassFilter.kt,
 * NavigationMaterialRenderer.kt & NativeGlassCompletion.kt (main@64b2d00).
 *
 * Uses Skia's native multi-input ImageFilter DAG (makeMatrixTransform + makeRuntimeShader) so every
 * 13-tap Compute13Tap mip level (1/2, 1/4, 1/8, 1/16, 1/32) runs at reduced resolution with explicit
 * level-bounds clamping (zero black-border bleed) and feeds a single unified NativeGlassCompletion
 * pass: CASDF optical refraction, 7-band spectral dispersion, min/max+50% fill, outer ray,
 * QuartzCore Native Face Curve, prominent tint matrix, exterior 0.533pt stroke_mode rim completion,
 * inner Gaussian ring, analytical exterior drop shadow, and NativeVibrantColorMatrix highlight.
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.ImageFilter
import kotlin.math.ceil
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow

/** Recovered Glasmio Compute13Tap kernel weights & offsets. */
data class GlassMipKernel(
    val innerOffset: Float = 1f,
    val outerOffset: Float = 2f,
    val centerWeight: Float = 0.10546875f,
    val innerWeight: Float = 0.0902099609375f,
    val diagonalWeight: Float = 0.07708740234375f,
    val outerWeight: Float = 0.05633544921875f,
) {
    companion object {
        val Compute13Tap = GlassMipKernel()
    }
}

/**
 * Exact upstream Glasmio NavigationMaterialRecipe face parameters (iOS 27 QuartzCore AIR).
 */
data class NativeGlassFaceRecipe(
    val saturation: Float,
    val black: Float,
    val white: Float,
    val luminanceRollOff: Float,
    val faceFill: Color,
) {
    companion object {
        fun regular(isDark: Boolean, largeSurface: Boolean = true): NativeGlassFaceRecipe =
            if (isDark) {
                NativeGlassFaceRecipe(
                    saturation = 1.30f,
                    black = 0.125f,
                    white = 1.125f,
                    luminanceRollOff = if (largeSurface) 0.65f else 0.40f,
                    faceFill = Color.Transparent,
                )
            } else {
                NativeGlassFaceRecipe(
                    saturation = 1.20f,
                    black = 0.40f,
                    white = 1.03f,
                    luminanceRollOff = 0.0f,
                    faceFill = Color.White.copy(alpha = 0.20f),
                )
            }

        fun clear(): NativeGlassFaceRecipe = NativeGlassFaceRecipe(
            saturation = 1.06f,
            black = 0.125f,
            white = 1.08f,
            luminanceRollOff = 0.0f,
            faceFill = Color.Transparent,
        )
    }
}

/** CPU radius packing matching iOS 27 QuartzCore explicit-LOD transform. */
fun nativeGlassLod(radiusPx: Float): Float {
    val packed = radiusPx.coerceAtLeast(0f) * 1.6f
    return log2(if (packed < 2f) 1f + packed * 0.5f else packed).coerceAtLeast(0f)
}

/** Required capture padding for the 13-tap recursive mip stencil, outer refraction ray, and exterior shadow. */
fun mipCapturePadding(
    radiusPx: Float,
    outerAmountPx: Float,
    shadowSupportPx: Float = 0f,
): Float {
    val maxLod = nativeGlassLod(radiusPx * (8f / 5f)).coerceAtMost(5f)
    val mipSupport = 4.5f * (2f.pow(ceil(maxLod)) - 1f)
    return max(mipSupport + outerAmountPx, shadowSupportPx + 4f).coerceIn(24f, 180f)
}

/**
 * 13-tap Compute13Tap kernel evaluated on a 0.5x downscaled Skia ImageFilter branch with explicit
 * clamp-to-edge level bounds so exterior transparent pixels never darken mip levels.
 */
const val NativeMip13TapDownsampleShader = """
uniform shader content;
uniform float2 levelBounds;
uniform float2 kernelOffsets;
uniform float4 kernelWeights;

half4 sampleClamped(float2 coord) {
    return content.eval(clamp(coord, float2(0.5), max(levelBounds - float2(0.5), float2(0.5))));
}

half4 main(float2 p) {
    float2 inner = float2(kernelOffsets.x);
    float2 outer = float2(kernelOffsets.y);

    half4 t0 = sampleClamped(p);
    half4 t1 = sampleClamped(p + float2(-inner.x, 0.0));
    half4 t2 = sampleClamped(p + float2( inner.x, 0.0));
    half4 t3 = sampleClamped(p + float2(0.0, -inner.y));
    half4 t4 = sampleClamped(p + float2(0.0,  inner.y));

    half4 t5 = sampleClamped(p - inner);
    half4 t6 = sampleClamped(p + inner);
    half4 t7 = sampleClamped(p + float2(-inner.x,  inner.y));
    half4 t8 = sampleClamped(p + float2( inner.x, -inner.y));

    half4 t9  = sampleClamped(p + float2(-outer.x, 0.0));
    half4 t10 = sampleClamped(p + float2( outer.x, 0.0));
    half4 t11 = sampleClamped(p + float2(0.0, -outer.y));
    half4 t12 = sampleClamped(p + float2(0.0,  outer.y));

    half4 axisInner = (t3 + t1) + t4 + t2;
    half4 diagonal  = (t5 + t7) + t8 + t6;
    half4 axisOuter = (t9 + t11) + t12 + t10;

    half4 value = axisInner * half(kernelWeights.y) + t0 * half(kernelWeights.x);
    value = value + diagonal * half(kernelWeights.z);
    value = value + axisOuter * half(kernelWeights.w);
    return value;
}
"""

val NativeMipChildNames: Array<String> = arrayOf("mip0", "mip1", "mip2", "mip3", "mip4", "mip5")

/**
 * Multi-input trilinear mip-pyramid sampling helpers (mip0 = 1x through mip5 = 1/32x)
 * all aligned to base capture coordinates.
 */
const val NativeAtlasSamplingFunctions = """
uniform shader mip0;
uniform shader mip1;
uniform shader mip2;
uniform shader mip3;
uniform shader mip4;
uniform shader mip5;
uniform float2 nativeAtlasBaseSize;
uniform float nativeAtlasLastLevel;

float4 nativeMipLevelSample(float2 coord, int level) {
    float2 c = clamp(coord, float2(0.5), nativeAtlasBaseSize - float2(0.5));
    if (level <= 0) return float4(mip0.eval(c));
    if (level == 1) return float4(mip1.eval(c));
    if (level == 2) return float4(mip2.eval(c));
    if (level == 3) return float4(mip3.eval(c));
    if (level == 4) return float4(mip4.eval(c));
    return float4(mip5.eval(c));
}

float4 nativeAtlasSample(float2 coordinate, float lod) {
    float bounded = clamp(lod, 0.0, nativeAtlasLastLevel);
    int lower = int(floor(bounded));
    int upper = int(min(float(lower + 1), nativeAtlasLastLevel));
    return mix(nativeMipLevelSample(coordinate, lower), nativeMipLevelSample(coordinate, upper), fract(bounded));
}

float nativeGlassLod(float radius) {
    float packedRadius = max(radius, 0.0) * 1.6;
    return max(log2(packedRadius < 2.0 ? 1.0 + packedRadius * 0.5 : packedRadius), 0.0);
}
"""

/**
 * Unified iOS 27 QuartzCore AIR Liquid Glass optical + material + completion shader:
 * 1. Exact CASDF `glassField(localP, 0.0)` with analytical AA coverage (no hard clipPath seam)
 * 2. Inner & outer optical refraction rays with adaptive geometry & optional 7-band dispersion
 * 3. Trilinear 6-level 13-tap Compute13Tap Mip Pyramid + dual-offset min/max/50% frosted fill
 * 4. QuartzCore AIR Native Face Curve (luminanceRollOff + black/white remap + saturation + faceFill)
 * 5. Exterior 0.533pt `stroke_mode` key/fill rim completion (`colorBias = -0.3`)
 * 6. Inner Gaussian ring shadow (`nativeGlassRingCoverage`) & analytical exterior Gaussian drop shadow
 * 7. Prominent tint 3x4 color matrix with cubic Bezier exterior tint ramp
 * 8. `NativeVibrantColorMatrix` specular key/fill edge highlight colorized by refracted backdrop
 */
const val NativeAtlasLiquidGlassShader =
    GlassColorSpaceShaderFunctions +
    GlassSdfShader +
    NativeGlassRefractionFunctions +
    NativeAtlasSamplingFunctions +
    CustomGlassChromaticFunctions +
    NativeGlassEdgeFunctions +
    NativeCasdfHighlightMaskFunctions +
    NativeGlassStrokeAndTintMaskFunctions +
    NativeVibrantColorMatrixFunctions + """
uniform float2 captureOrigin;
uniform float pointScale;
uniform float2 nativeAtlasRadii;
uniform float3 nativeAtlasBlurParameters;
uniform float4 nativeAtlasLensParameters;
uniform float3 nativeAtlasFillWeights;
uniform float nativeAtlasOuterOpacity;
uniform float chromaticEnabled;
uniform float4 faceCurve;       // (saturation, black, white, luminanceRollOff)
uniform float4 faceFill;        // (r, g, b, a)
uniform float4 surfaceTint;     // extra caller tint overlay (r, g, b, a)
uniform float hasProminentTint;
uniform float4 tintRow0;
uniform float4 tintRow1;
uniform float4 tintRow2;
uniform float clearFraction;
uniform float edgeAlpha;
uniform float keyThreshold;
uniform float2 topHighlight;    // (alpha, angleRad)
uniform float4 shadowParams;    // (radiusPx, opacity, offsetYPx, strength)

float nativeAtlasBlurOpacity(float distance) {
    float d = distance / max(pointScale, 0.00001);
    return d < -1.0 ? mix(nativeAtlasBlurParameters.y, nativeAtlasBlurParameters.z,
        clamp((d - nativeAtlasBlurParameters.x) / max(-1.0 - nativeAtlasBlurParameters.x, 0.00001), 0.0, 1.0))
        : (d < 0.0 ? mix(nativeAtlasBlurParameters.z, 0.5, d + 1.0) : 1.0);
}

float3 nativeAtlasRayAddress(float2 coordinate, float3 field, bool outer) {
    float inverseHeight = outer ? nativeAtlasLensParameters.z : nativeAtlasLensParameters.x;
    float amount = outer ? nativeAtlasLensParameters.w : nativeAtlasLensParameters.y;
    float displacement = nativeGlassDisplacement(field.x, inverseHeight, amount);
    float lod = nativeGlassLod(nativeAtlasRadii.x * nativeAtlasBlurOpacity(field.x + displacement));
    return float3(coordinate + field.yz * displacement, lod);
}

float3 nativeAtlasChromaticSample(float2 coord, float lod, float2 delta) {
    float3 r = nativeAtlasSample(coord + delta, lod).rgb;
    float3 o = nativeAtlasSample(coord + delta * (2.0 / 3.0), lod).rgb;
    float3 y = nativeAtlasSample(coord + delta * (1.0 / 3.0), lod).rgb;
    float3 g = nativeAtlasSample(coord, lod).rgb;
    float3 c = nativeAtlasSample(coord - delta * (1.0 / 3.0), lod).rgb;
    float3 b = nativeAtlasSample(coord - delta * (2.0 / 3.0), lod).rgb;
    float3 p = nativeAtlasSample(coord - delta, lod).rgb;
    return float3(
        (r.r + o.r * (2.0 / 3.0) + y.r * (1.0 / 3.0)) * 0.5,
        (o.g * (1.0 / 3.0) + y.g * (2.0 / 3.0) + g.g + c.g * (2.0 / 3.0) + b.g * (1.0 / 3.0)) / 3.0,
        (c.b * (1.0 / 3.0) + b.b * (2.0 / 3.0) + p.b) * 0.5
    );
}

float3 applyNativeFaceCurve(float3 color) {
    float luminance = dot(color, float3(0.2126, 0.7152, 0.0722));
    if (faceCurve.w > 0.0) {
        float gain = clamp(1.0 - luminance * faceCurve.w, 0.0, 1.0);
        color = mix(float3(luminance * gain), color * gain, 1.0 + 0.3 * (1.0 - gain));
        luminance = dot(color, float3(0.2126, 0.7152, 0.0722));
    }
    color = (luminance * (faceCurve.z - faceCurve.y) + faceCurve.y)
        + (color - float3(luminance)) * faceCurve.x;
    color = mix(color, faceFill.rgb, faceFill.a);
    return color;
}

half4 main(float2 coordinate) {
    float2 localP = coordinate - captureOrigin;
    float3 field = glassField(localP, 0.0);

    float coverage = nativeGlassShapeCoverage(field, 1.0);
    float key = (coverage < 1.0 && edgeAlpha > 0.0)
        ? nativeGlassStrokeKeyFill(field, pointScale, 1.0, keyThreshold) * edgeAlpha
        : 0.0;

    bool needsRing = coverage > 0.0 && clearFraction < 1.0 && edgeAlpha > 0.0;
    bool needsShadow = shadowParams.x > 0.0 && shadowParams.y > 0.0;
    float ring = 0.0;
    float shadow = 0.0;
    if (needsRing || needsShadow) {
        float shiftedDist = glassDistance(localP - float2(0.0, shadowParams.z));
        if (needsRing) {
            ring = nativeGlassRingCoverage(shiftedDist, coverage, pointScale, clearFraction) * edgeAlpha;
        }
        if (needsShadow) {
            shadow = nativeGaussianTail(shiftedDist / shadowParams.x) * shadowParams.y;
        }
    }

    float tintMask = hasProminentTint > 0.5
        ? (coverage >= 1.0 ? 1.0 : nativeCompletionTintMask(field, pointScale))
        : 0.0;

    if (coverage <= 0.0001 && key <= 0.0001 && shadow <= 0.0001 && tintMask <= 0.0001) {
        return half4(0.0);
    }

    // Pure exterior drop shadow fast-path (exact algebraic equivalent of upstream shadowResult over original)
    float shadowAlpha = clamp(shadow * shadowParams.w, 0.0, 1.0);
    if (coverage <= 0.0001 && key <= 0.0001 && tintMask <= 0.0001) {
        return half4(0.0, 0.0, 0.0, shadowAlpha);
    }

    float4 origSample = nativeMipLevelSample(coordinate, 0);
    float3 original = origSample.rgb / max(origSample.a, 0.00001);

    float3 faceRgb = original;
    if (coverage > 0.0001) {
        bool hasFill = nativeAtlasRadii.y > 0.0 && nativeAtlasFillWeights.z > 0.0;
        float outerOpacity = nativeAtlasOuterOpacity > 0.0
            ? nativeGlassRefractionWeight(field.x, -pointScale, 0.0, nativeAtlasOuterOpacity)
            : 0.0;

        float3 innerAddr = nativeAtlasRayAddress(coordinate, field, false);
        float4 innerSample = nativeAtlasSample(innerAddr.xy, innerAddr.z);
        float3 color = innerSample.rgb / max(innerSample.a, 0.00001);

        if (chromaticEnabled > 0.5 && field.x <= 0.0) {
            float2 disp = innerAddr.xy - coordinate;
            float2 chromaDelta = customGlassChromaticVector(disp, localP - size * 0.5, size * 0.5) * 1.15;
            if (dot(chromaDelta, chromaDelta) > 0.04) {
                color = nativeAtlasChromaticSample(innerAddr.xy, innerAddr.z, chromaDelta);
            }
        }

        if (hasFill) {
            float fillLod = nativeGlassLod(nativeAtlasRadii.y);
            float offset = fillLod * 0.25;
            float4 fillSample = (nativeAtlasSample(coordinate - offset, fillLod)
                + nativeAtlasSample(coordinate + offset, fillLod)) * 0.5;
            float3 fill = fillSample.rgb / max(fillSample.a, 0.00001);
            color = nativeAtlasFillWeights.x * min(color, fill)
                + nativeAtlasFillWeights.y * max(color, fill)
                + (1.0 - nativeAtlasFillWeights.x - nativeAtlasFillWeights.y) * color;
            color = mix(color, fill, nativeAtlasFillWeights.z);
        }

        if (outerOpacity > 0.0) {
            float3 outerAddr = nativeAtlasRayAddress(coordinate, field, true);
            float4 outerSample = nativeAtlasSample(outerAddr.xy, outerAddr.z);
            float3 outerRgb = outerSample.rgb / max(outerSample.a, 0.00001);
            color = mix(color, outerRgb, outerOpacity);
        }

        faceRgb = applyNativeFaceCurve(color);
        if (surfaceTint.a > 0.0001) {
            faceRgb = mix(faceRgb, surfaceTint.rgb, surfaceTint.a);
        }
    }

    // Reconstruct shadowed backdrop -> glass face -> inner ring -> exterior 0.533pt stroke_mode completion
    float3 shadowedOrig = original * (1.0 - shadowAlpha);
    float3 screenRgb = mix(shadowedOrig, faceRgb, coverage);
    screenRgb *= (1.0 - ring);

    float surfaceAlpha = coverage;
    if (key > 0.0001) {
        if (coverage < 1.0) {
            float3 origFace = applyNativeFaceCurve(original);
            float3 corrected = min(origFace, original);
            float3 completion = mix(original, corrected, key);
            screenRgb = mix(completion, screenRgb, coverage);
        }
        screenRgb *= 1.0 + (-0.3) * key * (3.0 - 2.0 * clamp(screenRgb, 0.0, 1.0));
        surfaceAlpha = coverage + (1.0 - coverage) * key;
    }

    // Prominent tint color matrix with smooth exterior Bezier mask
    if (hasProminentTint > 0.5 && tintMask > 0.0001) {
        float4 tintIn = float4(screenRgb, 1.0);
        float3 tinted = float3(
            dot(tintRow0, tintIn),
            dot(tintRow1, tintIn),
            dot(tintRow2, tintIn)
        );
        screenRgb = mix(screenRgb, tinted, tintMask);
        surfaceAlpha = max(surfaceAlpha, tintMask);
    }

    // NativeVibrantColorMatrix directional specular highlight (colorized by refracted glass!)
    float highlightMask = (topHighlight.x > 0.0 && -field.x < 8.0 * pointScale + 1.0)
        ? nativeCasdfHighlightCoverage(field.x, field.yz, pointScale, topHighlight.y, 0.75) * topHighlight.x
        : 0.0;
    if (highlightMask > 0.0001) {
        float4 actual = float4(clamp(screenRgb, 0.0, 1.5), 1.0);
        float4 light = nativeVibrantColorMatrix(float4(0.0, 0.0, 0.0, highlightMask), actual);
        screenRgb = light.rgb + screenRgb * (1.0 - light.a);
        surfaceAlpha = light.a + surfaceAlpha * (1.0 - light.a);
    }

    // Composite surface result over exterior shadow in premultiplied N32-safe range
    float outAlpha = surfaceAlpha + shadowAlpha * (1.0 - surfaceAlpha);
    float3 clampedRgb = clamp(screenRgb, 0.0, 1.0);
    // Where only surfaceAlpha > 0, weight color by surfaceAlpha so shadow regions stay true black
    float3 premulRgb = clampedRgb * surfaceAlpha;
    return half4(premulRgb, clamp(outAlpha, 0.0, 1.0));
}
"""

/**
 * Builds the 6-level Skia 13-tap Compute13Tap Mip Pyramid ImageFilter inputs
 * (`[mip0, mip1, mip2, mip3, mip4, mip5]`) chained on top of [baseInput], with per-level
 * bounds clamping so zero exterior transparent pixels bleed into the mip levels.
 */
fun buildSkiko13TapMipInputs(
    shaderCache: SkikoRuntimeShaderCache,
    baseExtent: IntSize,
    baseInput: ImageFilter? = null,
    kernel: GlassMipKernel = GlassMipKernel.Compute13Tap,
): Array<ImageFilter?> {
    var prevDown = baseInput
    val outputs = arrayOfNulls<ImageFilter>(6)
    outputs[0] = baseInput

    var upscale = 1f
    var levelW = baseExtent.width.toFloat()
    var levelH = baseExtent.height.toFloat()
    for (level in 1..5) {
        upscale *= 2f
        levelW = (levelW * 0.5f).coerceAtLeast(1f)
        levelH = (levelH * 0.5f).coerceAtLeast(1f)

        val mipShader = shaderCache.obtainRuntimeShader(
            "MeluX.Mip13TapKernel.$level",
            NativeMip13TapDownsampleShader,
        )
        mipShader.setFloatUniform("levelBounds", levelW, levelH)
        mipShader.setFloatUniform("kernelOffsets", kernel.innerOffset, kernel.outerOffset)
        mipShader.setFloatUniform(
            "kernelWeights",
            kernel.centerWeight,
            kernel.innerWeight,
            kernel.diagonalWeight,
            kernel.outerWeight,
        )

        val half = skikoScaleFilter(0.5f, 0.5f, input = prevDown)
        val filtered = skikoRuntimeShaderFilter(mipShader, "content", input = half)
        prevDown = filtered
        outputs[level] = skikoScaleFilter(upscale, upscale, input = filtered)
    }
    return outputs
}

/**
 * Single-layer Skiko Mip Pyramid + NativeGlassCompletion materializer.
 */
class SkikoMipPyramidSession(
    private val graphicsContext: GraphicsContext,
    private val shaderCache: SkikoRuntimeShaderCache = SkikoRuntimeShaderCacheImpl(),
) {
    private var outputLayer: GraphicsLayer? = null

    fun materializeLiquidGlassOutput(
        scope: DrawScope,
        baseSize: IntSize,
        shape: Shape,
        paddingPx: Float,
        blurRadiusPx: Float,
        isDark: Boolean,
        refractionEnabled: Boolean,
        refractionHeightDp: Float,
        refractionAmountDp: Float,
        outerRefractionHeightDp: Float,
        outerRefractionAmountDp: Float,
        mainBlurDistance0: Float,
        mainBlurAlpha0: Float,
        mainBlurAlpha1: Float,
        chromaticAberration: Boolean,
        vibrancySaturation: Float,
        tint: Color,
        prominentTint: Color?,
        clearMaterial: Boolean,
        highlightAlpha: Float,
        highlightAngleRad: Float,
        edgeAlpha: Float,
        shadowRadiusPx: Float,
        shadowOpacity: Float,
        shadowOffsetYPx: Float,
        shadowStrength: Float = 0.30f,
        drawBaseBackdrop: DrawScope.() -> Unit,
    ): GraphicsLayer {
        val extent = IntSize(baseSize.width.coerceAtLeast(2), baseSize.height.coerceAtLeast(2))
        val mipInputs = buildSkiko13TapMipInputs(shaderCache, extent)

        val shader = shaderCache.obtainRuntimeShader("MeluX.MipLiquidGlassV2", NativeAtlasLiquidGlassShader)
        shader.setFloatUniform("nativeAtlasBaseSize", extent.width.toFloat(), extent.height.toFloat())
        shader.setFloatUniform("nativeAtlasLastLevel", 5f)

        shader.setFloatUniform("size", scope.size.width, scope.size.height)
        shader.setFloatUniform("cornerRadii", glassCornerRadii(shape, scope.size, scope.layoutDirection, scope))
        shader.setFloatUniform("captureOrigin", paddingPx, paddingPx)
        shader.setFloatUniform("pointScale", scope.density)

        val fillRadius = if (clearMaterial || blurRadiusPx <= 0f) 0f else blurRadiusPx * (8f / 5f)
        shader.setFloatUniform("nativeAtlasRadii", blurRadiusPx, fillRadius)
        shader.setFloatUniform("nativeAtlasBlurParameters", mainBlurDistance0, mainBlurAlpha0, mainBlurAlpha1)
        shader.setFloatUniform(
            "nativeAtlasLensParameters",
            if (refractionEnabled && refractionHeightDp > 0f) 1f / (refractionHeightDp * scope.density) else 0f,
            if (refractionEnabled) -refractionAmountDp * scope.density else 0f,
            if (refractionEnabled && outerRefractionHeightDp > 0f) 1f / (outerRefractionHeightDp * scope.density) else 0f,
            if (refractionEnabled) outerRefractionAmountDp * scope.density else 0f,
        )
        val darkF = if (isDark) 1f else 0f
        val fillOpacity = if (clearMaterial) 0f else 1f
        shader.setFloatUniform(
            "nativeAtlasFillWeights",
            0.9f * fillOpacity * darkF,
            0.9f * fillOpacity * (1f - darkF),
            0.50f * fillOpacity,
        )
        shader.setFloatUniform(
            "nativeAtlasOuterOpacity",
            if (clearMaterial || !refractionEnabled) 0f else 0.6f,
        )
        shader.setFloatUniform("chromaticEnabled", if (chromaticAberration && refractionEnabled) 1f else 0f)

        val extentDp = scope.size.minDimension / scope.density
        val largeSurface = navigationGlassUsesLargeFace(extentDp)
        val face = if (clearMaterial) NativeGlassFaceRecipe.clear()
        else NativeGlassFaceRecipe.regular(isDark = isDark, largeSurface = largeSurface)
        val sat = if (vibrancySaturation > 0f) vibrancySaturation else face.saturation
        shader.setFloatUniform("faceCurve", sat, face.black, face.white, face.luminanceRollOff)
        shader.setColorUniform("faceFill", face.faceFill)
        shader.setColorUniform("surfaceTint", tint)

        // Prominent tint color matrix
        if (prominentTint != null) {
            val m = navigationTintMatrix(prominentTint, isDark)
            shader.setFloatUniform("hasProminentTint", 1f)
            shader.setFloatUniform("tintRow0", m[0], m[1], m[2], m[3])
            shader.setFloatUniform("tintRow1", m[4], m[5], m[6], m[7])
            shader.setFloatUniform("tintRow2", m[8], m[9], m[10], m[11])
        } else {
            shader.setFloatUniform("hasProminentTint", 0f)
            shader.setFloatUniform("tintRow0", 1f, 0f, 0f, 0f)
            shader.setFloatUniform("tintRow1", 0f, 1f, 0f, 0f)
            shader.setFloatUniform("tintRow2", 0f, 0f, 1f, 0f)
        }

        val clearFrac = if (clearMaterial) 1f else 0f
        shader.setFloatUniform("clearFraction", clearFrac)
        shader.setFloatUniform("edgeAlpha", edgeAlpha.coerceIn(0f, 1f))
        shader.setFloatUniform("keyThreshold", navigationGlassKeyThreshold(isDark, clearFrac))
        shader.setFloatUniform("topHighlight", highlightAlpha.coerceIn(0f, 1f), highlightAngleRad)
        shader.setFloatUniform("shadowParams", shadowRadiusPx, shadowOpacity, shadowOffsetYPx, shadowStrength)

        val vibrantMatrix = if (clearMaterial && prominentTint == null) {
            NativeVibrantColorMatrix.ClearHighlight
        } else {
            NativeVibrantColorMatrix.RegularHighlight
        }
        vibrantMatrix.configure(shader)

        val effect = skikoMultiInputRuntimeShaderFilter(shader, NativeMipChildNames, mipInputs)
            .toComposeRenderEffect()

        val out = outputLayer ?: graphicsContext.createGraphicsLayer().also { outputLayer = it }
        out.prepareOffscreenLayer(extent, renderEffect = effect, clip = true)
        out.record(
            density = scope,
            layoutDirection = scope.layoutDirection,
            size = extent,
            block = drawBaseBackdrop,
        )
        return out
    }

    /**
     * Fallback non-mip path (Skia Gaussian blur + CASDF refraction shader) for A/B comparison
     * when the user toggles 13-tap Mip Pyramid OFF in the PoC HUD.
     */
    fun materializeFallbackOutput(
        scope: DrawScope,
        baseSize: IntSize,
        shape: Shape,
        paddingPx: Float,
        blurRadiusPx: Float,
        refractionEnabled: Boolean,
        refractionHeightDp: Float,
        refractionAmountDp: Float,
        chromaticAberration: Boolean,
        tint: Color,
        drawBaseBackdrop: DrawScope.() -> Unit,
    ): GraphicsLayer {
        val extent = IntSize(baseSize.width.coerceAtLeast(2), baseSize.height.coerceAtLeast(2))
        val blurFilter = if (blurRadiusPx > 0.5f) skikoBlurFilter(blurRadiusPx, blurRadiusPx) else null
        val combinedFilter = if (refractionEnabled) {
            val refrShader = shaderCache.obtainRuntimeShader("MeluX.FallbackRefraction", GlassRefractionShader)
            refrShader.setFloatUniform("size", scope.size.width, scope.size.height)
            refrShader.setFloatUniform("cornerRadii", glassCornerRadii(shape, scope.size, scope.layoutDirection, scope))
            refrShader.setFloatUniform("capturePadding", paddingPx)
            refrShader.setFloatUniform("height", refractionHeightDp * scope.density)
            refrShader.setFloatUniform("amount", refractionAmountDp * scope.density)
            refrShader.setFloatUniform("outerHeight", 16f * scope.density)
            refrShader.setFloatUniform("outerAmount", 16f * scope.density)
            refrShader.setFloatUniform("refractionOpacity", 0.60f)
            refrShader.setFloatUniform("refractionEdgeWidth", scope.density)
            refrShader.setFloatUniform("depthEffect", 0f)
            refrShader.setFloatUniform("chromatic", if (chromaticAberration) 1f else 0f)
            skikoRuntimeShaderFilter(refrShader, "content", input = blurFilter)
        } else {
            blurFilter
        }

        val out = outputLayer ?: graphicsContext.createGraphicsLayer().also { outputLayer = it }
        out.prepareOffscreenLayer(extent, renderEffect = combinedFilter?.toComposeRenderEffect(), clip = true)
        out.record(
            density = scope,
            layoutDirection = scope.layoutDirection,
            size = extent,
        ) {
            drawBaseBackdrop()
            if (tint.alpha > 0.001f) {
                drawRect(tint)
            }
        }
        return out
    }

    fun release() {
        outputLayer?.let { graphicsContext.releaseGraphicsLayer(it) }
        outputLayer = null
    }
}
