/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio NativeControlLensOptics.kt & NativeControlLens.kt (main@64b2d00).
 * Implements interactive magnifying control lenses (Switch thumb, Slider thumb, Segmented/Tab indicator)
 * with exact CASDF displacement, 7-band spectral chromatic dispersion, analytical AA coverage,
 * exterior 0.533pt optical rim, and NativeVibrantColorMatrix.ClearHighlight on Skiko Desktop.
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.governance.LocalDesktopRenderGovernance
import kotlin.math.ceil

enum class ControlLensStyle {
    SwitchThumb,
    SliderThumb,
    SegmentedIndicator,
    TabBarIndicator,
}

/**
 * AIR UberShader::sdf_glass_displacement + 7-band spectral foreground dispersion
 * + NativeVibrantColorMatrix specular rim for interactive control lenses.
 */
const val NativeControlLensShader =
    GlassSdfShader +
    NativeGlassEdgeFunctions +
    NativeCasdfHighlightMaskFunctions +
    NativeGlassStrokeAndTintMaskFunctions +
    NativeVibrantColorMatrixFunctions + """
uniform shader content;
uniform float2 captureOrigin;
uniform float2 sampleExtent;
uniform float pointScale;
uniform float lensHeight;
uniform float lensMagnify;
uniform float lensRefraction;
uniform float lensAberration;
uniform float lensCurvature;
uniform float4 lensTint;
uniform float keyThreshold;
uniform float highlightAlpha;

float3 lensStraight(float4 s) {
    return s.rgb / max(s.a, 0.00001);
}

float4 sampleLensClamped(float2 c) {
    return float4(content.eval(clamp(c, float2(0.5), max(sampleExtent - float2(0.5), float2(0.5)))));
}

half4 main(float2 coord) {
    float2 p = coord - captureOrigin;
    float3 field = glassField(p, 0.0);
    float coverage = nativeGlassShapeCoverage(field, 1.0);
    float key = coverage < 1.0 ? nativeGlassStrokeKeyFill(field, pointScale, 1.0, keyThreshold) : 0.0;
    if (coverage <= 0.001 && key <= 0.001) return half4(0.0);

    float depth = -field.x;
    float h = max(lensHeight, 0.001);
    float u = clamp(depth / h, 0.0, 1.0);
    float flatProfile = 1.0 - (u < 1.0 ? 0.2929 : 0.0);
    float rounded = sqrt(max(1.0 - (1.0 - u) * (1.0 - u), 0.0));
    float profile = mix(flatProfile, rounded, lensCurvature);

    float2 centerOffset = p - size * 0.5;
    float2 magCoord = coord - centerOffset * lensMagnify * smoothstep(0.0, h * 1.4, max(depth, 0.0));
    float2 refracted = magCoord + field.yz * (1.0 - profile) * lensRefraction;

    float2 dispDir = float2(
        dot(float2(-0.25881905, 0.96592583), field.yz),
        dot(float2( 0.96592583, 0.25881905), field.yz)
    );
    float rimWeight = 1.0 - clamp(sqrt(u * (2.0 - u)), 0.0, 1.0);
    float2 delta = dispDir * lensAberration * rimWeight;

    float4 s0 = sampleLensClamped(refracted + delta);
    float4 s1 = sampleLensClamped(refracted + delta * (2.0 / 3.0));
    float4 s2 = sampleLensClamped(refracted + delta * (1.0 / 3.0));
    float4 s3 = sampleLensClamped(refracted);
    float4 s4 = sampleLensClamped(refracted - delta * (1.0 / 3.0));
    float4 s5 = sampleLensClamped(refracted - delta * (2.0 / 3.0));
    float4 s6 = sampleLensClamped(refracted - delta);

    float3 r = lensStraight(s0);
    float3 o = lensStraight(s1);
    float3 y = lensStraight(s2);
    float3 g = lensStraight(s3);
    float3 c = lensStraight(s4);
    float3 b = lensStraight(s5);
    float3 v = lensStraight(s6);

    float3 spectral = float3(
        (r.r + o.r * (2.0 / 3.0) + y.r * (1.0 / 3.0)) * 0.5,
        (o.g * (1.0 / 3.0) + y.g * (2.0 / 3.0) + g.g + c.g * (2.0 / 3.0) + b.g * (1.0 / 3.0)) / 3.0,
        (c.b * (1.0 / 3.0) + b.b * (2.0 / 3.0) + v.b) * 0.5
    );
    float3 rgb = mix(spectral, lensTint.rgb, lensTint.a);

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

/**
 * Applies Glasmio's interactive control lens optics (magnification + SDF rim refraction +
 * 7-band spectral dispersion + vibrant specular rim) over [backdrop].
 */
fun Modifier.controlLensBackdrop(
    backdrop: LayerBackdrop,
    shape: Shape,
    lensStyle: ControlLensStyle = ControlLensStyle.SegmentedIndicator,
    activeProgress: () -> Float = { 1f },
    isDark: Boolean = true,
): Modifier = composed {
    val graphicsContext = LocalGraphicsContext.current
    val governance = LocalDesktopRenderGovernance.current
    val cache = remember(graphicsContext) { ControlLensDrawCache(graphicsContext) }

    DisposableEffect(cache) {
        onDispose { cache.release() }
    }

    this
        .onGloballyPositioned { coords ->
            cache.coordinates = coords
        }
        .drawWithContent {
            if (size.minDimension <= 0f) {
                drawContent()
                return@drawWithContent
            }
            val progress = activeProgress().coerceIn(0f, 1f)
            if (progress <= 0.01f) {
                // A resting UIKit control is a solid capsule, not a refracting lens.
                val solid = when (lensStyle) {
                    ControlLensStyle.SwitchThumb, ControlLensStyle.SliderThumb -> Color.White
                    ControlLensStyle.SegmentedIndicator,
                    ControlLensStyle.TabBarIndicator,
                    -> if (isDark) Color(0xFF636366) else Color.White
                }
                updateClipPath(cache.clipPath, shape, this)
                drawPath(cache.clipPath, solid)
                drawContent()
                return@drawWithContent
            }
            val padPx = 22.dp.toPx()
            val coords = cache.coordinates

            cache.dropShadow.drawDropShadow(
                scope = this,
                shape = shape,
                radius = (6f + 6f * progress).dp,
                offsetY = (2f + 2f * progress).dp,
                color = Color.Black.copy(alpha = if (isDark) 0.28f else 0.14f),
            )

            val baseSize = IntSize(
                ceil(size.width + padPx * 2f).toInt().coerceAtLeast(2),
                ceil(size.height + padPx * 2f).toInt().coerceAtLeast(2),
            )
            val lensShader = cache.shaderCache.obtainRuntimeShader("MeluX.ControlLensV2", NativeControlLensShader)
            lensShader.setFloatUniform("size", size.width, size.height)
            lensShader.setFloatUniform("cornerRadii", glassCornerRadii(shape, size, layoutDirection, this))
            lensShader.setFloatUniform("captureOrigin", padPx, padPx)
            lensShader.setFloatUniform("sampleExtent", baseSize.width.toFloat(), baseSize.height.toFloat())
            lensShader.setFloatUniform("pointScale", density)

            val (heightDp, magnify, refractDp, aberrDp, tint) = when (lensStyle) {
                ControlLensStyle.SwitchThumb -> LensParams(
                    11f, 0.10f * progress, -11.5f * progress, 3.2f * progress,
                    Color.White.copy(alpha = (0.96f - 0.80f * progress).coerceIn(0.14f, 0.96f)),
                )
                ControlLensStyle.SliderThumb -> LensParams(
                    12f, 0.12f * progress, -12.5f * progress, 3.8f * progress,
                    Color.White.copy(alpha = (0.96f - 0.82f * progress).coerceIn(0.12f, 0.96f)),
                )
                ControlLensStyle.SegmentedIndicator -> LensParams(
                    14f, 0.08f * progress, -12.0f * progress, 3.5f * progress,
                    if (isDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.36f),
                )
                ControlLensStyle.TabBarIndicator -> LensParams(
                    16f, 0.09f * progress, -13.5f * progress, 4.0f * progress,
                    if (isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.30f),
                )
            }

            lensShader.setFloatUniform("lensHeight", heightDp * density)
            lensShader.setFloatUniform("lensMagnify", if (governance.config.refractionEnabled) magnify else 0f)
            lensShader.setFloatUniform("lensRefraction", if (governance.config.refractionEnabled) refractDp * density else 0f)
            lensShader.setFloatUniform("lensAberration", if (governance.config.refractionEnabled) aberrDp * density else 0f)
            lensShader.setFloatUniform("lensCurvature", 0.85f)
            lensShader.setColorUniform("lensTint", tint)
            lensShader.setFloatUniform("keyThreshold", navigationGlassKeyThreshold(isDark, 1f))
            lensShader.setFloatUniform(
                "highlightAlpha",
                if (governance.config.specularHighlightEnabled) (0.75f + 0.25f * progress) else 0f,
            )
            NativeVibrantColorMatrix.ClearHighlight.configure(lensShader)

            val layer = cache.ensureLayer()
            layer.prepareOffscreenLayer(
                baseSize,
                renderEffect = skikoRuntimeShaderFilter(lensShader, "content").toComposeRenderEffect(),
                clip = true,
            )
            layer.record(this, layoutDirection, baseSize) {
                backdrop.drawIntoConsumer(this, coords, padPx)
            }

            translate(-padPx, -padPx) {
                drawLayer(layer)
            }

            drawContent()
        }
}

private data class LensParams(
    val heightDp: Float,
    val magnify: Float,
    val refractDp: Float,
    val aberrationDp: Float,
    val tint: Color,
)

private class ControlLensDrawCache(
    private val graphicsContext: GraphicsContext,
) {
    val shaderCache = SkikoRuntimeShaderCacheImpl()
    val dropShadow = SkikoDropShadowRenderer(graphicsContext)
    val clipPath = androidx.compose.ui.graphics.Path()
    var coordinates: LayoutCoordinates? = null
    private var layer: GraphicsLayer? = null

    fun ensureLayer(): GraphicsLayer =
        layer ?: graphicsContext.createGraphicsLayer().also { layer = it }

    fun release() {
        dropShadow.release()
        layer?.let(graphicsContext::releaseGraphicsLayer)
        layer = null
        shaderCache.clear()
    }
}
