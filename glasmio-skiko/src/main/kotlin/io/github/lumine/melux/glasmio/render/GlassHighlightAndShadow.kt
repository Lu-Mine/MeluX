/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio NativeGlassEdges.kt, HighlightStyle.kt, InnerShadowModifier.kt & NavigationDropShadow.kt (main@64b2d00).
 * Replaces Android RenderNode with Compose GraphicsLayer + Skiko SkSL RuntimeEffect shaders.
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect as SkiaRect
import kotlin.math.PI
import kotlin.math.ceil

const val NativeGlassEdgeFunctions = """
float nativeGaussianTail(float value) {
    float x = clamp(value, -2.0, 2.0);
    float q = x * x;
    return (((0.00295448 * q - 0.03445430) * q + 0.168213) * q - 0.560546) * x + 0.5;
}
float nativeHighlightStrip(float depth, float height, float curvature, float aa) {
    float u = clamp(depth / max(height, 0.000001), 0.0, 1.0);
    float profile = mix(u < 1.0 ? 1.0 : 0.0, 1.0 - u, curvature);
    return profile * clamp(depth / aa + 0.5, 0.0, 1.0)
        * clamp((height - depth) / aa + 0.5, 0.0, 1.0);
}
float nativeHighlightAngular(float alignment, float threshold) {
    return clamp((alignment - threshold) / max(1.0 - threshold, 0.000001), 0.0, 1.0);
}
float nativeHighlightBias(float coverage, float bias) {
    return coverage / max(1.0 + bias * (1.0 - coverage), 0.000001);
}
float nativeGlassShapeCoverage(float3 field, float shapeAlpha) {
    float aa = max(abs(field.y) + abs(field.z), 0.0001);
    return clamp(0.5 - field.x / aa, 0.0, 1.0) * shapeAlpha;
}
float nativeGlassRingCoverage(float shiftedDistance, float coverage, float density, float clear) {
    float a = shiftedDistance / (5.0 * density) * 0.7071067811865476;
    float b = (shiftedDistance + 4.0 * density) / (5.0 * density) * 0.7071067811865476;
    return clamp(nativeGaussianTail(a) - nativeGaussianTail(b), 0.0, 1.0)
        * 0.06 * (1.0 - clear) * coverage;
}
"""

const val NativeCasdfHighlightMaskFunctions = """
float nativeCasdfHighlightCoverage(float signedDistance, float2 gradient,
    float height, float angle, float curvature) {
    float depth = -signedDistance;
    if (depth < -5.0) return 0.0;
    float2 normal = normalize(gradient);
    float aa = max(abs(normal.x) + abs(normal.y), 0.0001);
    float alignment = dot(normal, float2(sin(angle), -cos(angle)));
    float direct = nativeHighlightStrip(depth, height, curvature, aa);
    float diffuse = nativeHighlightStrip(depth, height * 8.0, 1.0, aa);
    float spread = cos(1.3962634015954636);
    float diffuseSpread = cos(1.3962634015954636 * 0.65);
    float key = direct * nativeHighlightAngular(alignment, spread);
    float fill = direct * nativeHighlightAngular(-alignment, spread);
    float diffuseKey = diffuse * nativeHighlightAngular(alignment, diffuseSpread);
    float diffuseFill = diffuse * nativeHighlightAngular(-alignment, diffuseSpread);
    return key + fill + nativeHighlightBias(diffuseKey, 11.333333333333334)
        + nativeHighlightBias(diffuseFill, 11.333333333333334);
}
"""

const val NativeCasdfHighlightShader = GlassSdfShader + NativeGlassEdgeFunctions + NativeCasdfHighlightMaskFunctions + """
uniform float4 color;
uniform float angle;
uniform float curvature;
uniform float height;
uniform float colorGain;
half4 main(float2 p) {
    float3 field = glassField(p, 0.0);
    float cov = nativeCasdfHighlightCoverage(field.x, field.yz, height, angle, curvature);
    float a = clamp(cov * color.a, 0.0, 1.0);
    float3 rgb = color.rgb * colorGain * a;
    return half4(rgb, a);
}
"""

const val NativeInnerShadowShader = GlassSdfShader + NativeGlassEdgeFunctions + """
uniform float2 innerOffset;
uniform float innerSigma;
uniform float innerWidth;
uniform float innerOpacity;
half4 main(float2 p) {
    float d = glassDistance(p);
    if (d > 1.0) return half4(0.0);
    float shifted = glassDistance(p - innerOffset);
    float invDenom = 0.7071067811865476 / max(innerSigma, 0.001);
    float a = shifted * invDenom;
    float b = (shifted + innerWidth) * invDenom;
    float ring = clamp(nativeGaussianTail(a) - nativeGaussianTail(b), 0.0, 1.0) * innerOpacity;
    return half4(0.0, 0.0, 0.0, ring);
}
"""

/**
 * Draws Glasmio's CASDF directional specular key/fill highlight directly onto the Skia canvas
 * without requiring Android RenderNode or RuntimeXfermode.
 */
class SkikoHighlightRenderer(
    private val shaderCache: SkikoRuntimeShaderCache = SkikoRuntimeShaderCacheImpl(),
) {
    private val skiaPaint = Paint().apply { isAntiAlias = true }
    private val clipPath = Path()

    fun drawHighlight(
        scope: DrawScope,
        shape: Shape,
        color: Color = Color.White,
        angleDegrees: Float = 38f,
        falloff: Float = 1f,
        alpha: Float = 0.72f,
        clear: Boolean = false,
    ) {
        if (scope.size.minDimension <= 0f || alpha <= 0.001f) return
        val shader = shaderCache.obtainRuntimeShader("MeluX.CasdfHighlight", NativeCasdfHighlightShader)
        shader.setFloatUniform("size", scope.size.width, scope.size.height)
        shader.setFloatUniform("cornerRadii", glassCornerRadii(shape, scope.size, scope.layoutDirection, scope))
        shader.setColorUniform("color", color.copy(alpha = (color.alpha * alpha).coerceIn(0f, 1f)))
        shader.setFloatUniform("angle", angleDegrees * (PI / 180.0).toFloat())
        shader.setFloatUniform("curvature", 0.75f * falloff.coerceAtLeast(0.05f))
        shader.setFloatUniform("height", (1.25f * scope.density).coerceAtLeast(1f))
        shader.setFloatUniform("colorGain", if (clear) 1.24f else 1.08f)

        updateClipPath(clipPath, shape, scope)
        scope.clipPath(clipPath) {
            drawIntoCanvas { canvas ->
                val skShader = shader.makeShader()
                try {
                    skiaPaint.shader = skShader
                    canvas.skiaCanvas.drawRect(
                        SkiaRect.makeWH(size.width, size.height),
                        skiaPaint,
                    )
                } finally {
                    skiaPaint.shader = null
                    skShader.close()
                }
            }
        }
    }

    fun drawInnerShadow(
        scope: DrawScope,
        shape: Shape,
        offset: Offset = Offset(0f, 8f),
        radius: Dp = 5.dp,
        alpha: Float = 1f,
    ) {
        if (scope.size.minDimension <= 0f || alpha <= 0.001f) return
        val shader = shaderCache.obtainRuntimeShader("MeluX.InnerShadow", NativeInnerShadowShader)
        shader.setFloatUniform("size", scope.size.width, scope.size.height)
        shader.setFloatUniform("cornerRadii", glassCornerRadii(shape, scope.size, scope.layoutDirection, scope))
        shader.setFloatUniform("innerOffset", offset.x * scope.density, offset.y * scope.density)
        shader.setFloatUniform("innerSigma", with(scope) { radius.toPx() })
        shader.setFloatUniform("innerWidth", 4f * scope.density)
        shader.setFloatUniform("innerOpacity", 0.09f * alpha.coerceIn(0f, 1f))

        updateClipPath(clipPath, shape, scope)
        scope.clipPath(clipPath) {
            drawIntoCanvas { canvas ->
                val skShader = shader.makeShader()
                try {
                    skiaPaint.shader = skShader
                    canvas.skiaCanvas.drawRect(
                        SkiaRect.makeWH(size.width, size.height),
                        skiaPaint,
                    )
                } finally {
                    skiaPaint.shader = null
                    skShader.close()
                }
            }
        }
    }
}

/**
 * Clean Compose [GraphicsLayer]-based exterior drop shadow replacing Android's RenderNode
 * in Glasmio's NavigationDropShadow.kt.
 * Caches its blurred offscreen layer until shape, size, radius, or color changes.
 */
class SkikoDropShadowRenderer(
    private val graphicsContext: GraphicsContext,
) {
    private var shadowLayer: GraphicsLayer? = null
    private var lastSize = Size.Zero
    private var lastShape: Shape? = null
    private var lastRadiusPx = Float.NaN
    private var lastColor = Color.Unspecified
    private var cachedPad = 0f

    fun drawDropShadow(
        scope: DrawScope,
        shape: Shape,
        radius: Dp = 18.dp,
        offsetY: Dp = 8.dp,
        color: Color = Color.Black.copy(alpha = 0.24f),
    ) {
        if (scope.size.minDimension <= 0f || color.alpha <= 0.001f) return
        val sigma = with(scope) { radius.toPx() }.coerceAtLeast(0.5f)
        val dy = with(scope) { offsetY.toPx() }
        val pad = ceil(sigma * 3f + 4f)
        val needsRecord = shadowLayer == null ||
            lastSize != scope.size ||
            lastShape != shape ||
            lastRadiusPx != sigma ||
            lastColor != color

        val layer = shadowLayer ?: graphicsContext.createGraphicsLayer().also { shadowLayer = it }
        if (needsRecord) {
            cachedPad = pad
            lastSize = scope.size
            lastShape = shape
            lastRadiusPx = sigma
            lastColor = color

            val totalW = ceil(scope.size.width + pad * 2f).toInt().coerceAtLeast(1)
            val totalH = ceil(scope.size.height + pad * 2f).toInt().coerceAtLeast(1)
            layer.compositingStrategy = CompositingStrategy.Offscreen
            layer.clip = false
            layer.renderEffect = skikoBlurFilter(sigma, sigma).toComposeRenderEffect()

            val outlinePath = Path()
            updateClipPath(outlinePath, shape, scope)
            layer.record(
                density = scope,
                layoutDirection = scope.layoutDirection,
                size = IntSize(totalW, totalH),
            ) {
                translate(pad, pad) {
                    drawPath(outlinePath, color = color)
                }
            }
        }

        scope.translate(-cachedPad, -cachedPad + dy) {
            drawLayer(layer)
        }
    }

    fun release() {
        shadowLayer?.let { graphicsContext.releaseGraphicsLayer(it) }
        shadowLayer = null
    }
}

internal fun updateClipPath(target: Path, shape: Shape, scope: DrawScope) {
    target.rewind()
    when (val outline = shape.createOutline(scope.size, scope.layoutDirection, scope)) {
        is Outline.Rectangle -> target.addRect(outline.rect)
        is Outline.Rounded -> target.addRoundRect(outline.roundRect)
        is Outline.Generic -> target.addPath(outline.path)
    }
}
