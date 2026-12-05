/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio NativeControlLensOptics.kt & NativeControlLens.kt (main@64b2d00).
 * Implements interactive magnifying control lenses (Switch thumb, Slider thumb, Segmented/Tab indicator)
 * with SDF displacement and 7-band spectral chromatic dispersion on Skiko Desktop.
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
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
 * for interactive control lenses.
 */
const val NativeControlLensShader = GlassSdfShader + """
uniform shader content;
uniform float2 captureOrigin;
uniform float lensHeight;
uniform float lensMagnify;
uniform float lensRefraction;
uniform float lensAberration;
uniform float lensCurvature;
uniform float4 lensTint;

float3 lensStraight(float4 s) {
    return s.rgb / max(s.a, 0.00001);
}

half4 main(float2 coord) {
    float2 p = coord - captureOrigin;
    float3 field = glassField(p, 0.45);
    float sd = field.x;
    float depth = -sd;
    if (depth < -2.0) return half4(0.0);

    float h = max(lensHeight, 0.001);
    float u = clamp(depth / h, 0.0, 1.0);
    float flatProfile = 1.0 - (u < 1.0 ? 0.2929 : 0.0);
    float rounded = sqrt(max(1.0 - (1.0 - u) * (1.0 - u), 0.0));
    float profile = mix(flatProfile, rounded, lensCurvature);

    // Subtle interior magnification toward lens center + rim refraction along normal
    float2 centerOffset = p - size * 0.5;
    float2 magCoord = coord - centerOffset * lensMagnify * smoothstep(0.0, h * 1.4, depth);
    float2 refracted = magCoord + field.yz * (1.0 - profile) * lensRefraction;

    // 7-band spectral chromatic aberration concentrated near lens rim
    float2 dispDir = float2(
        dot(float2(-0.25881905, 0.96592583), field.yz),
        dot(float2( 0.96592583, 0.25881905), field.yz)
    );
    float rimWeight = 1.0 - clamp(sqrt(u * (2.0 - u)), 0.0, 1.0);
    float2 delta = dispDir * lensAberration * rimWeight;

    float4 s0 = float4(content.eval(refracted + delta));
    float4 s1 = float4(content.eval(refracted + delta * (2.0 / 3.0)));
    float4 s2 = float4(content.eval(refracted + delta * (1.0 / 3.0)));
    float4 s3 = float4(content.eval(refracted));
    float4 s4 = float4(content.eval(refracted - delta * (1.0 / 3.0)));
    float4 s5 = float4(content.eval(refracted - delta * (2.0 / 3.0)));
    float4 s6 = float4(content.eval(refracted - delta));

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
    float alpha = (s0.a + s1.a + s2.a + s3.a + s4.a + s5.a + s6.a) / 7.0;
    float3 rgb = mix(spectral, lensTint.rgb, lensTint.a);
    return half4(clamp(rgb, 0.0, 1.0) * alpha, alpha);
}
"""

/**
 * Applies Glasmio's interactive control lens optics (magnification + SDF rim refraction +
 * 7-band spectral dispersion + crisp specular rim) over [backdrop].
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
            val padPx = 22.dp.toPx()
            val coords = cache.coordinates

            cache.dropShadow.drawDropShadow(
                scope = this,
                shape = shape,
                radius = (8f + 6f * progress).dp,
                offsetY = (3f + 2f * progress).dp,
                color = Color.Black.copy(alpha = if (isDark) 0.34f else 0.18f),
            )

            val lensShader = cache.shaderCache.obtainRuntimeShader("MeluX.ControlLens", NativeControlLensShader)
            lensShader.setFloatUniform("size", size.width, size.height)
            lensShader.setFloatUniform("cornerRadii", glassCornerRadii(shape, size, layoutDirection, this))
            lensShader.setFloatUniform("captureOrigin", padPx, padPx)

            val (heightDp, magnify, refractDp, aberrDp, tint) = when (lensStyle) {
                ControlLensStyle.SwitchThumb -> LensParams(
                    11f, 0.09f * progress, -9.5f * progress, 3.2f * progress,
                    Color.White.copy(alpha = if (isDark) 0.16f else 0.32f),
                )
                ControlLensStyle.SliderThumb -> LensParams(
                    12f, 0.12f * progress, -11f * progress, 3.8f * progress,
                    Color.White.copy(alpha = if (isDark) 0.14f else 0.28f),
                )
                ControlLensStyle.SegmentedIndicator -> LensParams(
                    14f, 0.07f * progress, -10.5f * progress, 3.5f * progress,
                    if (isDark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.44f),
                )
                ControlLensStyle.TabBarIndicator -> LensParams(
                    16f, 0.08f * progress, -12f * progress, 4.0f * progress,
                    if (isDark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.38f),
                )
            }

            lensShader.setFloatUniform("lensHeight", heightDp * density)
            lensShader.setFloatUniform("lensMagnify", if (governance.config.refractionEnabled) magnify else 0f)
            lensShader.setFloatUniform("lensRefraction", if (governance.config.refractionEnabled) refractDp * density else 0f)
            lensShader.setFloatUniform("lensAberration", if (governance.config.refractionEnabled) aberrDp * density else 0f)
            lensShader.setFloatUniform("lensCurvature", 0.85f)
            lensShader.setColorUniform("lensTint", tint)

            val baseSize = IntSize(
                ceil(size.width + padPx * 2f).toInt().coerceAtLeast(2),
                ceil(size.height + padPx * 2f).toInt().coerceAtLeast(2),
            )
            val layer = cache.ensureLayer()
            layer.prepareOffscreenLayer(
                baseSize,
                renderEffect = skikoRuntimeShaderFilter(lensShader, "content").toComposeRenderEffect(),
                clip = true,
            )
            layer.record(this, layoutDirection, baseSize) {
                backdrop.drawIntoConsumer(this, coords, padPx)
            }

            updateClipPath(cache.clipPath, shape, this)
            clipPath(cache.clipPath) {
                translate(-padPx, -padPx) {
                    drawLayer(layer)
                }
            }

            if (governance.config.specularHighlightEnabled) {
                cache.highlight.drawHighlight(
                    scope = this,
                    shape = shape,
                    color = Color.White,
                    angleDegrees = 32f,
                    alpha = (0.72f + 0.24f * progress).coerceIn(0f, 1f),
                    clear = true,
                )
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
    val highlight = SkikoHighlightRenderer(shaderCache)
    val dropShadow = SkikoDropShadowRenderer(graphicsContext)
    val clipPath = Path()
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
