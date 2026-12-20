/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Variable-radius progressive backdrop blur and scroll-edge content fade for desktop chrome,
 * ported from upstream Glasmio ProgressiveBackdropBlur.kt onto Skiko/Skia.
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/**
 * 13-tap variable-sigma vertical Gaussian. Local sigma is derived from the fragment's position
 * inside [topHeight], so the top edge is fully blurred and the bottom edge is untouched — the
 * same optical ramp UIKit uses under a pinned navigation bar.
 */
const val ProgressiveBackdropBlurShader = """
uniform shader content;
uniform float2 bounds;
uniform float topHeight;
uniform float maxSigma;
uniform float progress;

half4 sampleAt(float2 c) {
    return content.eval(clamp(c, float2(0.5), max(bounds - float2(0.5), float2(0.5))));
}

half4 main(float2 coord) {
    float raw = clamp(coord.y / max(topHeight, 1.0), 0.0, 1.0);
    float sigma = maxSigma * progress * (1.0 - raw) * (1.0 - raw);
    if (sigma <= 0.35) return half4(0.0);
    float y = sigma * 0.5;
    float4 color = float4(sampleAt(coord)) * 0.1996756275;
    color += (float4(sampleAt(coord + float2(0.0,  y))) + float4(sampleAt(coord - float2(0.0,  y)))) * 0.1762131228;
    color += (float4(sampleAt(coord + float2(0.0,  y * 2.0))) + float4(sampleAt(coord - float2(0.0,  y * 2.0)))) * 0.1211093901;
    color += (float4(sampleAt(coord + float2(0.0,  y * 3.0))) + float4(sampleAt(coord - float2(0.0,  y * 3.0)))) * 0.0648251851;
    color += (float4(sampleAt(coord + float2(0.0,  y * 4.0))) + float4(sampleAt(coord - float2(0.0,  y * 4.0)))) * 0.0270231576;
    color += (float4(sampleAt(coord + float2(0.0,  y * 5.0))) + float4(sampleAt(coord - float2(0.0,  y * 5.0)))) * 0.0087731348;
    color += (float4(sampleAt(coord + float2(0.0,  y * 6.0))) + float4(sampleAt(coord - float2(0.0,  y * 6.0)))) * 0.0022181959;
    float fade = 1.0 - smoothstep(0.72, 1.0, raw);
    return half4(color.rgb * fade, color.a * fade);
}
"""

/**
 * Progressive blur of [backdrop] inside the top [topBlurHeight] of this element.
 * Zero GPU work while [progress] is 0, so a page that never scrolls pays nothing.
 */
fun Modifier.progressiveBlurBackdrop(
    backdrop: LayerBackdrop,
    topBlurHeight: Dp = 96.dp,
    maxRadius: Dp = 10.dp,
    progress: () -> Float = { 1f },
): Modifier = composed {
    val graphicsContext = LocalGraphicsContext.current
    val cache = remember(graphicsContext) { ProgressiveBlurCache(graphicsContext) }

    DisposableEffect(cache) {
        onDispose { cache.release() }
    }

    this
        .onGloballyPositioned { coords -> cache.coordinates = coords }
        .drawWithContent {
            drawContent()
            val strength = progress().coerceIn(0f, 1f)
            val regionPx = topBlurHeight.toPx()
            if (strength <= 0.01f || regionPx <= 1f || size.width <= 1f) return@drawWithContent
            val coords = cache.coordinates ?: return@drawWithContent

            val baseSize = IntSize(
                ceil(size.width).toInt().coerceAtLeast(2),
                ceil(regionPx).toInt().coerceAtLeast(2),
            )
            val shader = cache.shaderCache.obtainRuntimeShader("MeluX.ProgressiveBlur", ProgressiveBackdropBlurShader)
            shader.setFloatUniform("bounds", size.width, regionPx)
            shader.setFloatUniform("topHeight", regionPx)
            shader.setFloatUniform("maxSigma", maxRadius.toPx())
            shader.setFloatUniform("progress", strength)

            val layer = cache.ensureLayer()
            layer.prepareOffscreenLayer(
                baseSize,
                renderEffect = skikoRuntimeShaderFilter(shader, "content").toComposeRenderEffect(),
                clip = true,
            )
            layer.record(this, layoutDirection, baseSize) {
                backdrop.drawIntoConsumer(this, coords, 0f)
            }
            drawLayer(layer)
        }
}

/**
 * Feathers the top and/or bottom of scrolling foreground content into the chrome above it,
 * exactly like `scrollEdgeContentFade` in upstream Glasmio.
 */
fun Modifier.scrollEdgeContentFade(
    topFadeHeight: Dp = 64.dp,
    bottomFadeHeight: Dp = 0.dp,
    topProgress: () -> Float = { 1f },
    bottomProgress: () -> Float = { 0f },
): Modifier = composed {
    this.drawWithContent {
        val top = topFadeHeight.toPx() * topProgress().coerceIn(0f, 1f)
        val bottom = bottomFadeHeight.toPx() * bottomProgress().coerceIn(0f, 1f)
        if (top <= 0.5f && bottom <= 0.5f) {
            drawContent()
            return@drawWithContent
        }
        val mask = Brush.verticalGradient(
            0f to Color.Transparent,
            (top / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f) to Color.Black,
            (1f - (bottom / size.height.coerceAtLeast(1f))).coerceIn(0f, 1f) to Color.Black,
            1f to if (bottom > 0.5f) Color.Transparent else Color.Black,
        )
        drawContent()
        drawRect(brush = mask, blendMode = BlendMode.DstIn)
    }
}

private class ProgressiveBlurCache(
    private val graphicsContext: GraphicsContext,
) {
    val shaderCache = SkikoRuntimeShaderCacheImpl()
    var coordinates: LayoutCoordinates? = null
    private var layer: GraphicsLayer? = null

    fun ensureLayer(): GraphicsLayer =
        layer ?: graphicsContext.createGraphicsLayer().also { layer = it }

    fun release() {
        layer?.let(graphicsContext::releaseGraphicsLayer)
        layer = null
        shaderCache.clear()
    }
}
