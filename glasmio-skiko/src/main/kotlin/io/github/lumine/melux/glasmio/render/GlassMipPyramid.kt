/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio NativeGlassMipPyramid.kt & NavigationGlassFilter.kt (main@64b2d00).
 * Implements the 13-tap Compute13Tap Mip Pyramid downsampler and single-pass packed mip atlas
 * optical material shader (trilinear LOD + CASDF inner/outer refraction + dark/light fill + vibrancy)
 * using Compose GraphicsLayer offscreen barriers on Skiko/Skia.
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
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

/** CPU radius packing matching iOS 27 QuartzCore explicit-LOD transform. */
fun nativeGlassLod(radiusPx: Float): Float {
    val packed = radiusPx.coerceAtLeast(0f) * 1.6f
    return log2(if (packed < 2f) 1f + packed * 0.5f else packed).coerceAtLeast(0f)
}

/** Required capture padding for the 13-tap recursive mip stencil + outer refraction ray. */
fun mipCapturePadding(radiusPx: Float, outerAmountPx: Float): Float {
    val maxLod = nativeGlassLod(radiusPx * (8f / 5f))
    val mipSupport = 4.5f * (2f.pow(ceil(maxLod)) - 1f)
    return (mipSupport + outerAmountPx).coerceIn(16f, 180f)
}

/**
 * 13-tap Compute13Tap downsampler SkSL shader.
 * Samples 1 center + 4 inner axial + 4 inner diagonal + 4 outer axial taps with
 * exact recovered QuartzCore weights.
 */
const val NativeMip13TapDownsampleShader = """
uniform shader content;
uniform float2 inputSize;
uniform float2 outputSize;
uniform float2 kernelOffsets;
uniform float4 kernelWeights;

float4 sampleClamped(float2 coord) {
    float2 clamped = clamp(coord, float2(0.5), inputSize - float2(0.5));
    return float4(content.eval(clamped));
}

half4 main(float2 p) {
    if (p.x < 0.0 || p.y < 0.0 || p.x >= outputSize.x || p.y >= outputSize.y) {
        return half4(0.0);
    }
    float2 index = floor(p);
    float2 center = (index + 0.5) * inputSize / outputSize;
    float2 inner = kernelOffsets.x * inputSize / outputSize;
    float2 outer = kernelOffsets.y * inputSize / outputSize;

    half4 t0 = half4(sampleClamped(center));
    half4 t1 = half4(sampleClamped(center + float2(-inner.x, 0.0)));
    half4 t2 = half4(sampleClamped(center + float2( inner.x, 0.0)));
    half4 t3 = half4(sampleClamped(center + float2(0.0, -inner.y)));
    half4 t4 = half4(sampleClamped(center + float2(0.0,  inner.y)));

    half4 t5 = half4(sampleClamped(center - inner));
    half4 t6 = half4(sampleClamped(center + inner));
    half4 t7 = half4(sampleClamped(center + float2(-inner.x,  inner.y)));
    half4 t8 = half4(sampleClamped(center + float2( inner.x, -inner.y)));

    half4 t9  = half4(sampleClamped(center + float2(-outer.x, 0.0)));
    half4 t10 = half4(sampleClamped(center + float2( outer.x, 0.0)));
    half4 t11 = half4(sampleClamped(center + float2(0.0, -outer.y)));
    half4 t12 = half4(sampleClamped(center + float2(0.0,  outer.y)));

    half4 axisInner = (t3 + t1) + t4 + t2;
    half4 diagonal  = (t5 + t7) + t8 + t6;
    half4 axisOuter = (t9 + t11) + t12 + t10;

    half4 value = axisInner * half(kernelWeights.y) + t0 * half(kernelWeights.x);
    value = value + diagonal * half(kernelWeights.z);
    value = value + axisOuter * half(kernelWeights.w);
    return value;
}
"""

/**
 * Packed mip-atlas trilinear sampling helpers shared by Liquid Glass surfaces & Sidebar face shader.
 */
const val NativeAtlasSamplingFunctions = """
uniform shader content;
uniform float2 nativeAtlasBaseSize;
uniform float4 nativeAtlasRects[10];
uniform float nativeAtlasLastLevel;

float4 nativeAtlasRect(int level) {
    if (level <= 0) return nativeAtlasRects[0];
    if (level == 1) return nativeAtlasRects[1];
    if (level == 2) return nativeAtlasRects[2];
    if (level == 3) return nativeAtlasRects[3];
    if (level == 4) return nativeAtlasRects[4];
    if (level == 5) return nativeAtlasRects[5];
    if (level == 6) return nativeAtlasRects[6];
    if (level == 7) return nativeAtlasRects[7];
    if (level == 8) return nativeAtlasRects[8];
    return nativeAtlasRects[9];
}

float4 nativeAtlasBilinear(float2 coordinate, int level) {
    float4 rect = nativeAtlasRect(level);
    float2 pixel = clamp(coordinate / nativeAtlasBaseSize * rect.zw - 0.5, float2(0.0), rect.zw - 1.0);
    return float4(content.eval(rect.xy + pixel + 0.5));
}

float4 nativeAtlasSample(float2 coordinate, float lod) {
    float bounded = clamp(lod, 0.0, nativeAtlasLastLevel);
    int lower = int(floor(bounded));
    int upper = int(min(float(lower + 1), nativeAtlasLastLevel));
    return mix(nativeAtlasBilinear(coordinate, lower), nativeAtlasBilinear(coordinate, upper), fract(bounded));
}

float nativeGlassLod(float radius) {
    float packedRadius = max(radius, 0.0) * 1.6;
    return max(log2(packedRadius < 2.0 ? 1.0 + packedRadius * 0.5 : packedRadius), 0.0);
}
"""

/**
 * Full Liquid Glass optical material shader operating on a packed 13-tap Mip Atlas:
 * - CASDF inner & outer optical refraction rays
 * - Optional 7-band spectral chromatic aberration
 * - Trilinear mip LOD blur modulated by CASDF depth
 * - Dark/Light fill mixing + Rec.709 vibrancy + tint + subtle shadow lift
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
uniform float vibrancySaturation;
uniform float4 surfaceTint;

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
    if (coordinate.x < 0.0 || coordinate.y < 0.0 ||
        coordinate.x >= nativeAtlasBaseSize.x || coordinate.y >= nativeAtlasBaseSize.y) {
        return half4(0.0);
    }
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

    // Shadow lift in linear sRGB so very dark backdrops keep glass legibility
    float3 lin = glassToLinearSrgb(color);
    float linLuma = dot(lin, float3(0.2126, 0.7152, 0.0722));
    if (linLuma < 0.18) {
        float lift = 0.055 * (1.0 - smoothstep(0.0, 0.18, linLuma));
        color = glassFromLinearSrgb(min(lin + float3(lift), float3(1.0)));
    }

    // Rec.709 vibrancy chroma boost
    float luma = dot(color, float3(0.2126, 0.7152, 0.0722));
    color = clamp(float3(luma) + vibrancySaturation * (color - float3(luma)), 0.0, 1.0);

    // Surface tint compositing
    color = mix(color, surfaceTint.rgb, surfaceTint.a);
    return half4(color, 1.0);
}
"""

/**
 * Manages offscreen Compose [GraphicsLayer] barriers to build a true 13-tap Mip Pyramid
 * and pack Levels 0..N into a single contiguous Skia atlas layer.
 */
class SkikoMipPyramidSession(
    private val graphicsContext: GraphicsContext,
    private val shaderCache: SkikoRuntimeShaderCache = SkikoRuntimeShaderCacheImpl(),
) {
    private val levelLayers = ArrayList<GraphicsLayer>()
    private var atlasLayer: GraphicsLayer? = null
    private var outputLayer: GraphicsLayer? = null

    val lastAtlasRects = ArrayList<IntRect>()
    var lastAtlasSize: IntSize = IntSize.Zero
        private set
    var lastBaseSize: IntSize = IntSize.Zero
        private set
    val packedRectsUniform = FloatArray(10 * 4)

    /**
     * Records [drawBaseBackdrop] into level 0, builds levels 1..N with the 13-tap Compute13Tap
     * SkSL downsampler, and packs all levels into [atlasLayer].
     */
    fun buildAtlas(
        scope: DrawScope,
        baseSize: IntSize,
        maxLod: Float,
        kernel: GlassMipKernel = GlassMipKernel.Compute13Tap,
        drawBaseBackdrop: DrawScope.() -> Unit,
    ): GraphicsLayer {
        val extent = IntSize(baseSize.width.coerceAtLeast(2), baseSize.height.coerceAtLeast(2))
        val requestedLevels = ceil(maxLod.coerceIn(0f, 8f)).toInt().coerceAtMost(9)

        lastAtlasRects.clear()
        lastAtlasRects += IntRect(0, 0, extent.width, extent.height)
        var prev = extent
        var cursorX = 0
        while (lastAtlasRects.size <= requestedLevels && (prev.width > 2 || prev.height > 2)) {
            prev = IntSize((prev.width / 2).coerceAtLeast(1), (prev.height / 2).coerceAtLeast(1))
            lastAtlasRects += IntRect(
                left = cursorX,
                top = extent.height,
                right = cursorX + prev.width,
                bottom = extent.height + prev.height,
            )
            cursorX += prev.width
        }

        val atlasW = max(extent.width, lastAtlasRects.maxOf { it.right })
        val atlasH = lastAtlasRects.maxOf { it.bottom }
        lastBaseSize = extent
        lastAtlasSize = IntSize(atlasW, atlasH)

        packedRectsUniform.fill(0f)
        lastAtlasRects.forEachIndexed { idx, rect ->
            val base = idx * 4
            packedRectsUniform[base] = rect.left.toFloat()
            packedRectsUniform[base + 1] = rect.top.toFloat()
            packedRectsUniform[base + 2] = rect.width.toFloat()
            packedRectsUniform[base + 3] = rect.height.toFloat()
        }

        val count = lastAtlasRects.size
        while (levelLayers.size < count) {
            levelLayers += graphicsContext.createGraphicsLayer()
        }
        while (levelLayers.size > count) {
            graphicsContext.releaseGraphicsLayer(levelLayers.removeAt(levelLayers.lastIndex))
        }

        // Level 0: raw captured backdrop
        val level0 = levelLayers[0]
        level0.compositingStrategy = CompositingStrategy.Offscreen
        level0.clip = true
        level0.renderEffect = null
        level0.record(
            density = scope,
            layoutDirection = scope.layoutDirection,
            size = extent,
            block = drawBaseBackdrop,
        )

        // Levels 1..N: 13-tap Compute13Tap downsample from level i-1
        for (i in 1 until count) {
            val prevRect = lastAtlasRects[i - 1]
            val currRect = lastAtlasRects[i]
            val dstSize = IntSize(currRect.width, currRect.height)
            val downsampleShader = shaderCache.obtainRuntimeShader(
                "MeluX.Mip13Tap.$i",
                NativeMip13TapDownsampleShader,
            )
            downsampleShader.setFloatUniform("inputSize", prevRect.width.toFloat(), prevRect.height.toFloat())
            downsampleShader.setFloatUniform("outputSize", currRect.width.toFloat(), currRect.height.toFloat())
            downsampleShader.setFloatUniform("kernelOffsets", kernel.innerOffset, kernel.outerOffset)
            downsampleShader.setFloatUniform(
                "kernelWeights",
                kernel.centerWeight,
                kernel.innerWeight,
                kernel.diagonalWeight,
                kernel.outerWeight,
            )
            val layer = levelLayers[i]
            layer.compositingStrategy = CompositingStrategy.Offscreen
            layer.clip = true
            layer.renderEffect = skikoRuntimeShaderFilter(downsampleShader, "content").toComposeRenderEffect()
            val prevLayer = levelLayers[i - 1]
            layer.record(
                density = scope,
                layoutDirection = scope.layoutDirection,
                size = dstSize,
            ) {
                drawLayer(prevLayer)
            }
        }

        // Pack all levels into a single contiguous Skia texture atlas
        val packed = atlasLayer ?: graphicsContext.createGraphicsLayer().also { atlasLayer = it }
        packed.compositingStrategy = CompositingStrategy.Offscreen
        packed.clip = true
        packed.renderEffect = null
        packed.record(
            density = scope,
            layoutDirection = scope.layoutDirection,
            size = lastAtlasSize,
        ) {
            for (i in 0 until count) {
                val r = lastAtlasRects[i]
                translate(r.left.toFloat(), r.top.toFloat()) {
                    drawLayer(levelLayers[i])
                }
            }
        }
        return packed
    }

    /**
     * Applies [NativeAtlasLiquidGlassShader] to the packed [atlas] and caches the final
     * surface-sized offscreen [GraphicsLayer] for O(1) static-frame replay.
     */
    fun materializeLiquidGlassOutput(
        scope: DrawScope,
        atlas: GraphicsLayer,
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
    ): GraphicsLayer {
        val shader = shaderCache.obtainRuntimeShader("MeluX.AtlasLiquidGlass", NativeAtlasLiquidGlassShader)
        shader.setFloatUniform("nativeAtlasBaseSize", lastBaseSize.width.toFloat(), lastBaseSize.height.toFloat())
        shader.setFloatUniform("nativeAtlasRects", packedRectsUniform)
        shader.setFloatUniform("nativeAtlasLastLevel", (lastAtlasRects.size - 1).coerceAtLeast(0).toFloat())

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
            0.48f * fillOpacity,
        )
        shader.setFloatUniform(
            "nativeAtlasOuterOpacity",
            if (clearMaterial || !refractionEnabled) 0f else 0.6f,
        )
        shader.setFloatUniform("chromaticEnabled", if (chromaticAberration && refractionEnabled) 1f else 0f)
        shader.setFloatUniform("vibrancySaturation", vibrancySaturation)
        shader.setColorUniform("surfaceTint", tint)

        val out = outputLayer ?: graphicsContext.createGraphicsLayer().also { outputLayer = it }
        out.compositingStrategy = CompositingStrategy.Offscreen
        out.clip = true
        out.renderEffect = skikoRuntimeShaderFilter(shader, "content").toComposeRenderEffect()
        out.record(
            density = scope,
            layoutDirection = scope.layoutDirection,
            size = lastBaseSize,
        ) {
            drawLayer(atlas)
        }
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
        levelLayers.forEach { graphicsContext.releaseGraphicsLayer(it) }
        levelLayers.clear()
        atlasLayer?.let { graphicsContext.releaseGraphicsLayer(it) }
        atlasLayer = null
        outputLayer?.let { graphicsContext.releaseGraphicsLayer(it) }
        outputLayer = null
    }
}
