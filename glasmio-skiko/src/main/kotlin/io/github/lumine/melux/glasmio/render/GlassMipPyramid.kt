/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio NativeGlassMipPyramid.kt, NavigationGlassFilter.kt & NavigationMaterialRenderer.kt (main@64b2d00).
 *
 * Uses Skia's native multi-input ImageFilter DAG (makeMatrixTransform + makeRuntimeShader) so every
 * 13-tap Compute13Tap mip level (1/2, 1/4, 1/8, 1/16) runs at reduced resolution AND stays in aligned
 * base coordinates — completely immune to Skia SkPicture clip-bounds truncation.
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.ImageFilter
import kotlin.math.ceil
import kotlin.math.log2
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

/** Required capture padding for the 13-tap recursive mip stencil + outer refraction ray. */
fun mipCapturePadding(radiusPx: Float, outerAmountPx: Float): Float {
    val maxLod = nativeGlassLod(radiusPx * (8f / 5f)).coerceAtMost(4f)
    val mipSupport = 4.5f * (2f.pow(ceil(maxLod)) - 1f)
    return (mipSupport + outerAmountPx).coerceIn(24f, 160f)
}

/**
 * 13-tap Compute13Tap kernel evaluated on a 0.5x downscaled Skia ImageFilter branch.
 * Preserves exact QuartzCore weights (.10546875 / .09020996 / .07708740 / .05633545)
 * at ±1 and ±2 texel strides.
 */
const val NativeMip13TapDownsampleShader = """
uniform shader content;
uniform float2 kernelOffsets;
uniform float4 kernelWeights;

half4 main(float2 p) {
    float2 inner = float2(kernelOffsets.x);
    float2 outer = float2(kernelOffsets.y);

    half4 t0 = content.eval(p);
    half4 t1 = content.eval(p + float2(-inner.x, 0.0));
    half4 t2 = content.eval(p + float2( inner.x, 0.0));
    half4 t3 = content.eval(p + float2(0.0, -inner.y));
    half4 t4 = content.eval(p + float2(0.0,  inner.y));

    half4 t5 = content.eval(p - inner);
    half4 t6 = content.eval(p + inner);
    half4 t7 = content.eval(p + float2(-inner.x,  inner.y));
    half4 t8 = content.eval(p + float2( inner.x, -inner.y));

    half4 t9  = content.eval(p + float2(-outer.x, 0.0));
    half4 t10 = content.eval(p + float2( outer.x, 0.0));
    half4 t11 = content.eval(p + float2(0.0, -outer.y));
    half4 t12 = content.eval(p + float2(0.0,  outer.y));

    half4 axisInner = (t3 + t1) + t4 + t2;
    half4 diagonal  = (t5 + t7) + t8 + t6;
    half4 axisOuter = (t9 + t11) + t12 + t10;

    half4 value = axisInner * half(kernelWeights.y) + t0 * half(kernelWeights.x);
    value = value + diagonal * half(kernelWeights.z);
    value = value + axisOuter * half(kernelWeights.w);
    return value;
}
"""

val NativeMipChildNames: Array<String> = arrayOf("mip0", "mip1", "mip2", "mip3", "mip4")

/**
 * Multi-input trilinear mip-pyramid sampling helpers (mip0 = 1x, mip1 = 1/2x, mip2 = 1/4x,
 * mip3 = 1/8x, mip4 = 1/16x) all aligned to base capture coordinates.
 */
const val NativeAtlasSamplingFunctions = """
uniform shader mip0;
uniform shader mip1;
uniform shader mip2;
uniform shader mip3;
uniform shader mip4;
uniform float2 nativeAtlasBaseSize;
uniform float nativeAtlasLastLevel;

float4 nativeMipLevelSample(float2 coord, int level) {
    float2 c = clamp(coord, float2(0.5), nativeAtlasBaseSize - float2(0.5));
    if (level <= 0) return float4(mip0.eval(c));
    if (level == 1) return float4(mip1.eval(c));
    if (level == 2) return float4(mip2.eval(c));
    if (level == 3) return float4(mip3.eval(c));
    return float4(mip4.eval(c));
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
 * Full Liquid Glass optical material shader operating on the 5-level Skia 13-tap Mip Pyramid:
 * - CASDF inner & outer optical refraction rays
 * - Optional 7-band spectral chromatic aberration
 * - Trilinear mip LOD blur modulated by CASDF depth
 * - Dark/Light fill mixing (min/max + 50% fill)
 * - Exact upstream iOS 27 QuartzCore Native Face Curve (luminanceRollOff + black/white remap + saturation + faceFill)
 * - Optional surface overlay tint
 */
const val NativeAtlasLiquidGlassShader =
    GlassColorSpaceShaderFunctions +
    GlassSdfShader +
    NativeGlassRefractionFunctions +
    NativeAtlasSamplingFunctions +
    CustomGlassChromaticFunctions + """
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

half4 main(float2 coordinate) {
    float2 localP = coordinate - captureOrigin;
    float3 field = glassField(localP, 0.35);

    bool hasFill = nativeAtlasRadii.y > 0.0 && nativeAtlasFillWeights.z > 0.0;
    float outerOpacity = nativeAtlasOuterOpacity > 0.0
        ? nativeGlassRefractionWeight(field.x, -pointScale * 1.2, 0.0, nativeAtlasOuterOpacity)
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

    // Exact upstream QuartzCore AIR Native Face Curve (NavigationMaterialRenderer.kt):
    float luminance = dot(color, float3(0.2126, 0.7152, 0.0722));
    if (faceCurve.w > 0.0) {
        float gain = clamp(1.0 - luminance * faceCurve.w, 0.0, 1.0);
        color = mix(float3(luminance * gain), color * gain, 1.0 + 0.3 * (1.0 - gain));
        luminance = dot(color, float3(0.2126, 0.7152, 0.0722));
    }
    color = (luminance * (faceCurve.z - faceCurve.y) + faceCurve.y)
        + (color - float3(luminance)) * faceCurve.x;
    color = mix(color, faceFill.rgb, faceFill.a);
    color = mix(color, surfaceTint.rgb, surfaceTint.a);

    return half4(clamp(color, 0.0, 1.0), 1.0);
}
"""

/**
 * Builds the 5-level Skia 13-tap Compute13Tap Mip Pyramid ImageFilter inputs
 * (`[mip0, mip1, mip2, mip3, mip4]`) chained on top of [baseInput].
 *
 * Each level downscales by 0.5x (reducing pixel work by 4x per level), applies the exact
 * 13-tap Compute13Tap kernel, and scales back by 2^level with GPU bilinear sampling.
 */
fun buildSkiko13TapMipInputs(
    shaderCache: SkikoRuntimeShaderCache,
    baseInput: ImageFilter? = null,
    kernel: GlassMipKernel = GlassMipKernel.Compute13Tap,
): Array<ImageFilter?> {
    val mipShader = shaderCache.obtainRuntimeShader("MeluX.Mip13TapKernel", NativeMip13TapDownsampleShader)
    mipShader.setFloatUniform("kernelOffsets", kernel.innerOffset, kernel.outerOffset)
    mipShader.setFloatUniform(
        "kernelWeights",
        kernel.centerWeight,
        kernel.innerWeight,
        kernel.diagonalWeight,
        kernel.outerWeight,
    )

    var prevDown = baseInput
    val outputs = arrayOfNulls<ImageFilter>(5)
    outputs[0] = baseInput

    var upscale = 1f
    for (level in 1..4) {
        upscale *= 2f
        val half = skikoScaleFilter(0.5f, 0.5f, input = prevDown)
        val filtered = skikoRuntimeShaderFilter(mipShader, "content", input = half)
        prevDown = filtered
        outputs[level] = skikoScaleFilter(upscale, upscale, input = filtered)
    }
    return outputs
}

/**
 * Single-layer Skiko Mip Pyramid materializer.
 * Replaces multi-layer atlas packing with Skia's native multi-input ImageFilter DAG so
 * clip bounds never truncate mip levels and static-frame caching retains a single GraphicsLayer.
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
        chromaticAberration: Boolean,
        vibrancySaturation: Float,
        tint: Color,
        clearMaterial: Boolean,
        drawBaseBackdrop: DrawScope.() -> Unit,
    ): GraphicsLayer {
        val extent = IntSize(baseSize.width.coerceAtLeast(2), baseSize.height.coerceAtLeast(2))
        val mipInputs = buildSkiko13TapMipInputs(shaderCache)

        val shader = shaderCache.obtainRuntimeShader("MeluX.MipLiquidGlass", NativeAtlasLiquidGlassShader)
        shader.setFloatUniform("nativeAtlasBaseSize", extent.width.toFloat(), extent.height.toFloat())
        shader.setFloatUniform("nativeAtlasLastLevel", 4f)

        shader.setFloatUniform("size", scope.size.width, scope.size.height)
        shader.setFloatUniform("cornerRadii", glassCornerRadii(shape, scope.size, scope.layoutDirection, scope))
        shader.setFloatUniform("captureOrigin", paddingPx, paddingPx)
        shader.setFloatUniform("pointScale", scope.density)

        val fillRadius = if (clearMaterial || blurRadiusPx <= 0f) 0f else blurRadiusPx * (8f / 5f)
        shader.setFloatUniform("nativeAtlasRadii", blurRadiusPx, fillRadius)
        shader.setFloatUniform("nativeAtlasBlurParameters", -22f, 1.0f, 0.72f)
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

        val largeSurface = scope.size.minDimension / scope.density >= 72f
        val face = if (clearMaterial) NativeGlassFaceRecipe.clear()
        else NativeGlassFaceRecipe.regular(isDark = isDark, largeSurface = largeSurface)
        val sat = if (vibrancySaturation > 0f) vibrancySaturation else face.saturation
        shader.setFloatUniform("faceCurve", sat, face.black, face.white, face.luminanceRollOff)
        shader.setColorUniform("faceFill", face.faceFill)
        shader.setColorUniform("surfaceTint", tint)

        val effect = skikoMultiInputRuntimeShaderFilter(shader, NativeMipChildNames, mipInputs)
            .toComposeRenderEffect()

        val out = outputLayer ?: graphicsContext.createGraphicsLayer().also { outputLayer = it }
        out.compositingStrategy = CompositingStrategy.Offscreen
        out.clip = true
        out.renderEffect = effect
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
            refrShader.setFloatUniform("outerHeight", 8f * scope.density)
            refrShader.setFloatUniform("outerAmount", 6f * scope.density)
            refrShader.setFloatUniform("refractionOpacity", 0.55f)
            refrShader.setFloatUniform("refractionEdgeWidth", scope.density)
            refrShader.setFloatUniform("depthEffect", 0.7f)
            refrShader.setFloatUniform("chromatic", if (chromaticAberration) 1f else 0f)
            skikoRuntimeShaderFilter(refrShader, "content", input = blurFilter)
        } else {
            blurFilter
        }

        val out = outputLayer ?: graphicsContext.createGraphicsLayer().also { outputLayer = it }
        out.compositingStrategy = CompositingStrategy.Offscreen
        out.clip = true
        out.renderEffect = combinedFilter?.toComposeRenderEffect()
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
