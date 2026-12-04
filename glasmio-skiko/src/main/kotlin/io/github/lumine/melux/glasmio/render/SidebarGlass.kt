/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio SidebarBackgroundExtensionBackdrop.kt & SidebarGlassFilter.kt (main@64b2d00).
 * Implements mirrored adjoining-edge reflection, 13-tap separable variable Gaussian extension blur,
 * 13-tap mip pyramid, and SidebarFaceShader on Skiko Desktop.
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

private val SidebarReflectionFalloff = Array(33) { index ->
    val d = index / 32f
    val alpha = (1f - d) / (1f + 3f * d)
    d to Color.White.copy(alpha = alpha.coerceIn(0f, 1f))
}

/**
 * Separable 13-tap variable Gaussian blur used by CABackgroundExtensionView / Glasmio Sidebar.
 * Blurs progressively across the reflected edge region while keeping interior content sharp.
 */
const val SidebarExtensionBlurShader = """
uniform shader content;
uniform float edge;
uniform float maskWidth;
uniform float maximumSigma;
uniform float outsideDirection;
uniform float2 axis;

half4 main(float2 coord) {
    float outside = (edge - coord.x) * outsideDirection;
    if (outside <= 0.0) return content.eval(coord);
    float sigma = maximumSigma * clamp(outside / max(maskWidth, 0.001), 0.0, 1.0);
    if (sigma <= 0.01) return content.eval(coord);
    float2 step = axis * (sigma * 0.5);
    float4 color = float4(content.eval(coord)) * 0.1996756275;
    color += (float4(content.eval(coord + step)) + float4(content.eval(coord - step))) * 0.1762131228;
    color += (float4(content.eval(coord + step * 2.0)) + float4(content.eval(coord - step * 2.0))) * 0.1211093901;
    color += (float4(content.eval(coord + step * 3.0)) + float4(content.eval(coord - step * 3.0))) * 0.0648251851;
    color += (float4(content.eval(coord + step * 4.0)) + float4(content.eval(coord - step * 4.0))) * 0.0270231576;
    color += (float4(content.eval(coord + step * 5.0)) + float4(content.eval(coord - step * 5.0))) * 0.0087731348;
    color += (float4(content.eval(coord + step * 6.0)) + float4(content.eval(coord - step * 6.0))) * 0.0022181959;
    return half4(color);
}
"""

/**
 * Planar SidebarRecipe.FaceEffect operating over the packed 13-tap Mip Atlas.
 */
const val SidebarFaceShader = NativeAtlasSamplingFunctions + """
uniform float2 sidebarRadii;
uniform float3 sidebarFillWeights;
uniform float4 sidebarFace;
uniform float sidebarWhiteFill;

half4 main(float2 coordinate) {
    if (coordinate.x < 0.0 || coordinate.y < 0.0 ||
        coordinate.x >= nativeAtlasBaseSize.x || coordinate.y >= nativeAtlasBaseSize.y) {
        return half4(0.0);
    }
    float4 primary = nativeAtlasSample(coordinate, nativeGlassLod(sidebarRadii.x));
    float3 color = primary.rgb / max(primary.a, 0.000001);
    float lod = nativeGlassLod(sidebarRadii.y);
    float offset = lod * 0.25;
    float4 sampledFill = (nativeAtlasSample(coordinate - offset, lod)
        + nativeAtlasSample(coordinate + offset, lod)) * 0.5;
    float3 fill = sampledFill.rgb / max(sampledFill.a, 0.000001);
    color = sidebarFillWeights.x * min(color, fill)
        + sidebarFillWeights.y * max(color, fill)
        + (1.0 - sidebarFillWeights.x - sidebarFillWeights.y) * color;
    color = mix(color, fill, sidebarFillWeights.z);
    float luma = dot(color, float3(0.2126, 0.7152, 0.0722));
    float gain = clamp(1.0 - luma * (1.0 - sidebarFace.w), 0.0, 1.0);
    color = mix(float3(luma * gain), color * gain, 1.0 + 0.3 * (1.0 - gain));
    luma = dot(color, float3(0.2126, 0.7152, 0.0722));
    color = (luma * (sidebarFace.z - sidebarFace.y) + sidebarFace.y)
        + (color - luma) * sidebarFace.x;
    color = mix(color, float3(1.0), sidebarWhiteFill);
    return half4(clamp(color, 0.0, 1.0), 1.0);
}
"""

/**
 * Renders Glasmio's Sidebar Liquid Glass with horizontal mirrored background extension blur
 * along the edge adjoining the main content pane.
 */
fun Modifier.sidebarGlassBackdrop(
    backdrop: LayerBackdrop,
    shape: Shape,
    isDark: Boolean,
    mirrorEdgeEnabled: Boolean = true,
    isLeftSidebar: Boolean = true,
): Modifier = composed {
    val graphicsContext = LocalGraphicsContext.current
    val governance = LocalDesktopRenderGovernance.current
    val cache = remember(graphicsContext) { SidebarGlassDrawCache(graphicsContext) }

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
            val cfg = governance.config
            val coords = cache.coordinates
            val posInRoot = coords?.takeIf { it.isAttached }?.localToRoot(Offset.Zero) ?: Offset.Zero

            cache.dropShadow.drawDropShadow(
                scope = this,
                shape = shape,
                radius = 20.dp,
                offsetY = 6.dp,
                color = Color.Black.copy(alpha = if (isDark) 0.32f else 0.14f),
            )

            val dimensionDp = min(size.width, size.height) / density
            val primaryRadiusPx = ((dimensionDp - 64f) / 96f).coerceIn(0.35f, 1f) * 8.dp.toPx()
            val fillRadiusPx = 16.dp.toPx()
            val maxLod = nativeGlassLod(max(primaryRadiusPx, fillRadiusPx))
            val mipSupport = 4.5f * (2f.pow(ceil(maxLod)) - 1f)
            val padPx = (mipSupport + 26.dp.toPx()).coerceIn(24f, 120f)

            val key = SidebarCacheKey(
                sourceGeneration = backdrop.sourceGeneration,
                size = size,
                posX = posInRoot.x,
                posY = posInRoot.y,
                density = density,
                isDark = isDark,
                mirrorEdgeEnabled = mirrorEdgeEnabled,
                isLeftSidebar = isLeftSidebar,
                useMip = cfg.mip13TapEnabled,
                shape = shape,
            )

            val canReuse = cfg.staticFrameCacheEnabled &&
                cache.cachedOutput != null &&
                cache.lastKey == key

            val faceLayer = if (canReuse) {
                governance.telemetry.recordStaticCacheHit()
                requireNotNull(cache.cachedOutput)
            } else {
                governance.telemetry.recordMipResample()
                val baseSize = IntSize(
                    ceil(size.width + padPx * 2f).toInt().coerceAtLeast(2),
                    ceil(size.height + padPx * 2f).toInt().coerceAtLeast(2),
                )
                val edgeX = if (isLeftSidebar) padPx + size.width else padPx
                val reflectionExtent = min(size.width * 0.42f, 120.dp.toPx())

                // Step A: Record raw backdrop + horizontal mirror portal along adjoining content edge
                val mirroredLayer = cache.ensureMirroredLayer()
                mirroredLayer.compositingStrategy = CompositingStrategy.Offscreen
                mirroredLayer.clip = true
                mirroredLayer.renderEffect = null
                mirroredLayer.record(
                    density = this,
                    layoutDirection = layoutDirection,
                    size = baseSize,
                ) {
                    backdrop.drawIntoConsumer(this, coords, padPx)
                    if (mirrorEdgeEnabled && reflectionExtent > 2f) {
                        val left = if (isLeftSidebar) (edgeX - reflectionExtent).coerceAtLeast(0f) else edgeX
                        val right = if (isLeftSidebar) edgeX else (edgeX + reflectionExtent).coerceAtMost(baseSize.width.toFloat())
                        if (right > left) {
                            val mask = Brush.linearGradient(
                                *SidebarReflectionFalloff,
                                start = Offset(edgeX, 0f),
                                end = Offset(if (isLeftSidebar) edgeX - reflectionExtent else edgeX + reflectionExtent, 0f),
                            )
                            val canvas = drawContext.canvas
                            canvas.saveLayer(Rect(left, 0f, right, baseSize.height.toFloat()), cache.layerPaint)
                            try {
                                clipRect(left, 0f, right, baseSize.height.toFloat()) {
                                    withTransform({ scale(-1f, 1f, Offset(edgeX, 0f)) }) {
                                        backdrop.drawIntoConsumer(this, coords, padPx)
                                    }
                                    drawRect(
                                        brush = mask,
                                        topLeft = Offset(left, 0f),
                                        size = Size(right - left, baseSize.height.toFloat()),
                                        blendMode = BlendMode.DstIn,
                                    )
                                }
                            } finally {
                                canvas.restore()
                            }
                        }
                    }
                }

                // Step B: Separable 13-tap variable Gaussian extension blur (H then V)
                val blurInputLayer = if (mirrorEdgeEnabled) {
                    val sigma = 10.dp.toPx()
                    val maskW = max(size.width * 0.28f, 16f)
                    val sideDir = if (isLeftSidebar) 1f else -1f

                    val hShader = cache.shaderCache.obtainRuntimeShader("MeluX.SidebarExt.H", SidebarExtensionBlurShader)
                    hShader.setFloatUniform("edge", edgeX)
                    hShader.setFloatUniform("maskWidth", maskW)
                    hShader.setFloatUniform("maximumSigma", sigma)
                    hShader.setFloatUniform("outsideDirection", sideDir)
                    hShader.setFloatUniform("axis", 1f, 0f)

                    val vShader = cache.shaderCache.obtainRuntimeShader("MeluX.SidebarExt.V", SidebarExtensionBlurShader)
                    vShader.setFloatUniform("edge", edgeX)
                    vShader.setFloatUniform("maskWidth", maskW)
                    vShader.setFloatUniform("maximumSigma", sigma)
                    vShader.setFloatUniform("outsideDirection", sideDir)
                    vShader.setFloatUniform("axis", 0f, 1f)

                    val hLayer = cache.ensureExtHLayer()
                    hLayer.compositingStrategy = CompositingStrategy.Offscreen
                    hLayer.clip = true
                    hLayer.renderEffect = skikoRuntimeShaderFilter(hShader, "content").toComposeRenderEffect()
                    hLayer.record(this, layoutDirection, baseSize) { drawLayer(mirroredLayer) }

                    val vLayer = cache.ensureExtVLayer()
                    vLayer.compositingStrategy = CompositingStrategy.Offscreen
                    vLayer.clip = true
                    vLayer.renderEffect = skikoRuntimeShaderFilter(vShader, "content").toComposeRenderEffect()
                    vLayer.record(this, layoutDirection, baseSize) { drawLayer(hLayer) }
                    vLayer
                } else {
                    mirroredLayer
                }

                // Step C: 13-tap Mip Pyramid + SidebarFaceShader
                val atlas = cache.mipPyramid.buildAtlas(
                    scope = this,
                    baseSize = baseSize,
                    maxLod = maxLod,
                ) {
                    drawLayer(blurInputLayer)
                }

                val faceShader = cache.shaderCache.obtainRuntimeShader("MeluX.SidebarFace", SidebarFaceShader)
                faceShader.setFloatUniform(
                    "nativeAtlasBaseSize",
                    cache.mipPyramid.lastBaseSize.width.toFloat(),
                    cache.mipPyramid.lastBaseSize.height.toFloat(),
                )
                faceShader.setFloatUniform("nativeAtlasRects", cache.mipPyramid.packedRectsUniform)
                faceShader.setFloatUniform(
                    "nativeAtlasLastLevel",
                    (cache.mipPyramid.lastAtlasRects.size - 1).coerceAtLeast(0).toFloat(),
                )
                faceShader.setFloatUniform("sidebarRadii", primaryRadiusPx, fillRadiusPx)
                faceShader.setFloatUniform(
                    "sidebarFillWeights",
                    if (isDark) 0.9f else 0f,
                    if (isDark) 0f else 0.9f,
                    0.5f,
                )
                faceShader.setFloatUniform(
                    "sidebarFace",
                    if (isDark) 0.65f else 1.2f,
                    if (isDark) 0.10f else 0.40f,
                    if (isDark) 0.52f else 1.03f,
                    if (isDark) 1.0f else 0.85f,
                )
                faceShader.setFloatUniform("sidebarWhiteFill", if (isDark) 0f else 0.22f)

                val out = cache.ensureOutputLayer()
                out.compositingStrategy = CompositingStrategy.Offscreen
                out.clip = true
                out.renderEffect = skikoRuntimeShaderFilter(faceShader, "content").toComposeRenderEffect()
                out.record(this, layoutDirection, cache.mipPyramid.lastBaseSize) {
                    drawLayer(atlas)
                }
                cache.cachedOutput = out
                cache.cachedPadPx = padPx
                cache.lastKey = key
                out
            }

            updateClipPath(cache.clipPath, shape, this)
            clipPath(cache.clipPath) {
                translate(-cache.cachedPadPx, -cache.cachedPadPx) {
                    drawLayer(faceLayer)
                }
            }

            if (cfg.specularHighlightEnabled) {
                cache.highlight.drawHighlight(
                    scope = this,
                    shape = shape,
                    color = Color.White,
                    angleDegrees = 28f,
                    alpha = if (isDark) 0.55f else 0.85f,
                )
            }

            drawContent()
        }
}

private data class SidebarCacheKey(
    val sourceGeneration: Long,
    val size: Size,
    val posX: Float,
    val posY: Float,
    val density: Float,
    val isDark: Boolean,
    val mirrorEdgeEnabled: Boolean,
    val isLeftSidebar: Boolean,
    val useMip: Boolean,
    val shape: Shape,
)

private class SidebarGlassDrawCache(
    private val graphicsContext: GraphicsContext,
) {
    val shaderCache = SkikoRuntimeShaderCacheImpl()
    val mipPyramid = SkikoMipPyramidSession(graphicsContext, shaderCache)
    val highlight = SkikoHighlightRenderer(shaderCache)
    val dropShadow = SkikoDropShadowRenderer(graphicsContext)
    val clipPath = Path()
    val layerPaint = Paint()
    var coordinates: LayoutCoordinates? = null

    private var mirroredLayer: GraphicsLayer? = null
    private var extHLayer: GraphicsLayer? = null
    private var extVLayer: GraphicsLayer? = null
    private var outputLayer: GraphicsLayer? = null

    var cachedOutput: GraphicsLayer? = null
    var cachedPadPx: Float = 0f
    var lastKey: SidebarCacheKey? = null

    fun ensureMirroredLayer(): GraphicsLayer =
        mirroredLayer ?: graphicsContext.createGraphicsLayer().also { mirroredLayer = it }

    fun ensureExtHLayer(): GraphicsLayer =
        extHLayer ?: graphicsContext.createGraphicsLayer().also { extHLayer = it }

    fun ensureExtVLayer(): GraphicsLayer =
        extVLayer ?: graphicsContext.createGraphicsLayer().also { extVLayer = it }

    fun ensureOutputLayer(): GraphicsLayer =
        outputLayer ?: graphicsContext.createGraphicsLayer().also { outputLayer = it }

    fun release() {
        mipPyramid.release()
        dropShadow.release()
        mirroredLayer?.let(graphicsContext::releaseGraphicsLayer)
        extHLayer?.let(graphicsContext::releaseGraphicsLayer)
        extVLayer?.let(graphicsContext::releaseGraphicsLayer)
        outputLayer?.let(graphicsContext::releaseGraphicsLayer)
        mirroredLayer = null
        extHLayer = null
        extVLayer = null
        outputLayer = null
        cachedOutput = null
        shaderCache.clear()
    }
}
