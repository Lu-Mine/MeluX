/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio SidebarBackgroundExtensionBackdrop.kt & SidebarGlassFilter.kt (main@64b2d00).
 * Implements mirrored adjoining-edge reflection, materialized 13-tap separable variable Gaussian
 * extension blur, 6-level 13-tap mip pyramid, SidebarFaceShader, exterior 0.533pt optical rim,
 * analytical Gaussian drop shadow, and NativeVibrantColorMatrix specular highlight.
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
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

private val SidebarReflectionFalloff = Array(65) { index ->
    val d = index / 64f
    val alpha = (1f - d) / (1f + 3f * d)
    d to Color.White.copy(alpha = alpha.coerceIn(0f, 1f))
}

/**
 * Separable 13-tap variable Gaussian blur used by CABackgroundExtensionView / Glasmio Sidebar.
 * Blurs progressively across the reflected edge region while keeping interior content sharp.
 */
const val SidebarExtensionBlurShader = """
uniform shader content;
uniform float2 bounds;
uniform float edge;
uniform float maskWidth;
uniform float maximumSigma;
uniform float outsideDirection;
uniform float2 axis;

half4 sampleExt(float2 c) {
    return content.eval(clamp(c, float2(0.5), max(bounds - float2(0.5), float2(0.5))));
}

half4 main(float2 coord) {
    float outside = (edge - coord.x) * outsideDirection;
    if (outside <= 0.0) return sampleExt(coord);
    float sigma = maximumSigma * clamp(outside / max(maskWidth, 0.001), 0.0, 1.0);
    if (sigma <= 0.01) return sampleExt(coord);
    float2 step = axis * (sigma * 0.5);
    float4 color = float4(sampleExt(coord)) * 0.1996756275;
    color += (float4(sampleExt(coord + step)) + float4(sampleExt(coord - step))) * 0.1762131228;
    color += (float4(sampleExt(coord + step * 2.0)) + float4(sampleExt(coord - step * 2.0))) * 0.1211093901;
    color += (float4(sampleExt(coord + step * 3.0)) + float4(sampleExt(coord - step * 3.0))) * 0.0648251851;
    color += (float4(sampleExt(coord + step * 4.0)) + float4(sampleExt(coord - step * 4.0))) * 0.0270231576;
    color += (float4(sampleExt(coord + step * 5.0)) + float4(sampleExt(coord - step * 5.0))) * 0.0087731348;
    color += (float4(sampleExt(coord + step * 6.0)) + float4(sampleExt(coord - step * 6.0))) * 0.0022181959;
    return half4(color);
}
"""

/**
 * Planar SidebarRecipe.FaceEffect operating over the 6-level 13-tap Mip Pyramid,
 * completed with exact CASDF AA coverage, exterior 0.533pt optical rim, inner Gaussian ring,
 * analytical drop shadow, and NativeVibrantColorMatrix specular edge highlight.
 */
const val SidebarFaceShader =
    GlassSdfShader +
    NativeAtlasSamplingFunctions +
    NativeGlassEdgeFunctions +
    NativeCasdfHighlightMaskFunctions +
    NativeGlassStrokeAndTintMaskFunctions +
    NativeVibrantColorMatrixFunctions + """
uniform float2 captureOrigin;
uniform float pointScale;
uniform float2 sidebarRadii;
uniform float3 sidebarFillWeights;
uniform float4 sidebarFace;
uniform float sidebarWhiteFill;
uniform float keyThreshold;
uniform float highlightAlpha;
uniform float4 shadowParams;
// 1.0 selects the planar (UIKit docked column) face: no exterior optical rim, no inner ring,
// no drop shadow, no specular highlight. Only the materialised extension blur remains.
uniform float planarFace;

float3 applySidebarFace(float3 color) {
    float luma = dot(color, float3(0.2126, 0.7152, 0.0722));
    float gain = clamp(1.0 - luma * (1.0 - sidebarFace.w), 0.0, 1.0);
    color = mix(float3(luma * gain), color * gain, 1.0 + 0.3 * (1.0 - gain));
    luma = dot(color, float3(0.2126, 0.7152, 0.0722));
    color = (luma * (sidebarFace.z - sidebarFace.y) + sidebarFace.y)
        + (color - luma) * sidebarFace.x;
    color = mix(color, float3(1.0), sidebarWhiteFill);
    return color;
}

half4 main(float2 coordinate) {
    if (coordinate.x < 0.0 || coordinate.y < 0.0 ||
        coordinate.x >= nativeAtlasBaseSize.x || coordinate.y >= nativeAtlasBaseSize.y) {
        return half4(0.0);
    }

    float2 localP = coordinate - captureOrigin;
    float3 field = glassField(localP, 0.0);
    float coverage = nativeGlassShapeCoverage(field, 1.0);
    float key = coverage < 1.0 ? nativeGlassStrokeKeyFill(field, pointScale, 1.0, keyThreshold) : 0.0;

    key *= (1.0 - planarFace);

    float shiftedDist = glassDistance(localP - float2(0.0, shadowParams.z));
    float ring = coverage > 0.0 ? nativeGlassRingCoverage(shiftedDist, coverage, pointScale, 0.0) : 0.0;
    ring *= (1.0 - planarFace);
    float shadow = (shadowParams.x > 0.0 && shadowParams.y > 0.0)
        ? nativeGaussianTail(shiftedDist / shadowParams.x) * shadowParams.y
        : 0.0;

    if (coverage <= 0.0001 && key <= 0.0001 && shadow <= 0.0001) {
        return half4(0.0);
    }

    float shadowAlpha = clamp(shadow * shadowParams.w, 0.0, 1.0);
    if (coverage <= 0.0001 && key <= 0.0001) {
        return half4(0.0, 0.0, 0.0, shadowAlpha);
    }

    float4 origSample = nativeMipLevelSample(coordinate, 0);
    float3 original = origSample.rgb / max(origSample.a, 0.000001);

    float3 faceRgb = original;
    if (coverage > 0.0001) {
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
        faceRgb = applySidebarFace(color);
    }

    float3 shadowedOrig = original * (1.0 - shadowAlpha);
    float3 screenRgb = mix(shadowedOrig, faceRgb, coverage);
    screenRgb *= (1.0 - ring);

    float surfaceAlpha = coverage;
    if (key > 0.0001) {
        if (coverage < 1.0) {
            float3 origFace = applySidebarFace(original);
            float3 completion = mix(original, min(origFace, original), key);
            screenRgb = mix(completion, screenRgb, coverage);
        }
        screenRgb *= 1.0 + (-0.3) * key * (3.0 - 2.0 * clamp(screenRgb, 0.0, 1.0));
        surfaceAlpha = coverage + (1.0 - coverage) * key;
    }

    float highlightMask = (highlightAlpha > 0.0 && -field.x < 8.0 * pointScale + 1.0)
        ? nativeCasdfHighlightCoverage(field.x, field.yz, pointScale, 0.0, 0.75) * highlightAlpha
        : 0.0;
    if (highlightMask > 0.0001) {
        float4 actual = float4(clamp(screenRgb, 0.0, 1.5), 1.0);
        float4 light = nativeVibrantColorMatrix(float4(0.0, 0.0, 0.0, highlightMask), actual);
        screenRgb = light.rgb + screenRgb * (1.0 - light.a);
        surfaceAlpha = light.a + surfaceAlpha * (1.0 - light.a);
    }

    float outAlpha = surfaceAlpha + shadowAlpha * (1.0 - surfaceAlpha);
    return half4(clamp(screenRgb, 0.0, 1.0) * surfaceAlpha, clamp(outAlpha, 0.0, 1.0));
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
    planar: Boolean = false,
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

            val dimensionDp = min(size.width, size.height) / density

            if (planar) {
                // A docked UIKit column is plain frost: one blurred sample plus a material tint.
                // Keeping it off the CASDF pipeline also keeps it off the refracting shader path.
                val planarPad = 24.dp.toPx()
                val planarSize = IntSize(
                    ceil(size.width + planarPad * 2f).toInt().coerceAtLeast(2),
                    ceil(size.height + planarPad * 2f).toInt().coerceAtLeast(2),
                )
                val frost = cache.ensureMirroredLayer()
                frost.prepareOffscreenLayer(
                    planarSize,
                    renderEffect = skikoBlurFilter(26.dp.toPx(), 26.dp.toPx()).toComposeRenderEffect(),
                    clip = true,
                )
                frost.record(this, layoutDirection, planarSize) {
                    backdrop.drawIntoConsumer(this, coords, planarPad)
                }
                translate(-planarPad, -planarPad) {
                    drawLayer(frost)
                }
                drawRect(
                    if (isDark) {
                        Color(0xFF0E1016).copy(alpha = 0.62f)
                    } else {
                        Color(0xFFFFFFFF).copy(alpha = 0.72f)
                    },
                )
                drawContent()
                val hairline = if (isDark) Color(0x2BFFFFFF) else Color(0x1F000000)
                drawLine(
                    color = hairline,
                    start = Offset(size.width - 0.5f, 0f),
                    end = Offset(size.width - 0.5f, size.height),
                    strokeWidth = 1f,
                )
                return@drawWithContent
            }

            val primaryRadiusPx = ((dimensionDp - 64f) / 96f).coerceIn(0f, 1f) * 8.dp.toPx()
            val fillRadiusPx = 16.dp.toPx()
            val maxLod = nativeGlassLod(max(primaryRadiusPx, fillRadiusPx)).coerceAtMost(5f)
            val mipSupport = 4.5f * (2f.pow(ceil(maxLod)) - 1f)
            val shadowProfile = navigationNativeShadowProfile(dimensionDp, clear = false)
            val shadowSupport = navigationShadowSupportPx(shadowProfile.radiusDp, density)
            val padPx = max(mipSupport + 30.dp.toPx(), shadowSupport + 4f).coerceIn(28f, 160f)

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
                useHighlight = !planar && cfg.specularHighlightEnabled,
                planar = planar,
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
                val reflectionExtent = min(size.width * 0.48f, 130.dp.toPx())

                // Step A: Record raw backdrop + horizontal mirror portal + materialized separable extension blur
                val extFilter = if (mirrorEdgeEnabled) {
                    val sigma = 10.dp.toPx()
                    val maskW = max(size.width * 0.28f, 16f)
                    val sideDir = if (isLeftSidebar) 1f else -1f

                    val hShader = cache.shaderCache.obtainRuntimeShader("MeluX.SidebarExt.H2", SidebarExtensionBlurShader)
                    hShader.setFloatUniform("bounds", baseSize.width.toFloat(), baseSize.height.toFloat())
                    hShader.setFloatUniform("edge", edgeX)
                    hShader.setFloatUniform("maskWidth", maskW)
                    hShader.setFloatUniform("maximumSigma", sigma)
                    hShader.setFloatUniform("outsideDirection", sideDir)
                    hShader.setFloatUniform("axis", 1f, 0f)

                    val vShader = cache.shaderCache.obtainRuntimeShader("MeluX.SidebarExt.V2", SidebarExtensionBlurShader)
                    vShader.setFloatUniform("bounds", baseSize.width.toFloat(), baseSize.height.toFloat())
                    vShader.setFloatUniform("edge", edgeX)
                    vShader.setFloatUniform("maskWidth", maskW)
                    vShader.setFloatUniform("maximumSigma", sigma)
                    vShader.setFloatUniform("outsideDirection", sideDir)
                    vShader.setFloatUniform("axis", 0f, 1f)

                    val hFilter = skikoRuntimeShaderFilter(hShader, "content")
                    skikoRuntimeShaderFilter(vShader, "content", input = hFilter).toComposeRenderEffect()
                } else {
                    null
                }

                val mirroredLayer = cache.ensureMirroredLayer()
                mirroredLayer.prepareOffscreenLayer(baseSize, renderEffect = extFilter, clip = true)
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

                // Step B: 6-level clamped 13-tap Mip Pyramid -> unified SidebarFaceShader
                val mipInputs = buildSkiko13TapMipInputs(cache.shaderCache, baseSize)

                val faceShader = cache.shaderCache.obtainRuntimeShader("MeluX.SidebarFaceV2", SidebarFaceShader)
                faceShader.setFloatUniform("nativeAtlasBaseSize", baseSize.width.toFloat(), baseSize.height.toFloat())
                faceShader.setFloatUniform("nativeAtlasLastLevel", 5f)
                faceShader.setFloatUniform("size", size.width, size.height)
                faceShader.setFloatUniform("cornerRadii", glassCornerRadii(shape, size, layoutDirection, this))
                faceShader.setFloatUniform("captureOrigin", padPx, padPx)
                faceShader.setFloatUniform("pointScale", density)
                faceShader.setFloatUniform("sidebarRadii", primaryRadiusPx, fillRadiusPx)
                faceShader.setFloatUniform(
                    "sidebarFillWeights",
                    if (isDark) 0.9f else 0f,
                    if (isDark) 0f else 0.9f,
                    0.5f,
                )
                // Exact upstream SidebarGlassFilter.kt SidebarRecipe.FaceEffect parameters
                faceShader.setFloatUniform(
                    "sidebarFace",
                    if (isDark) 0.6f else 1.2f,
                    if (isDark) 0.1f else 0.4f,
                    if (isDark) 0.5f else 1.03f,
                    if (isDark) 1.0f else 0.85f,
                )
                faceShader.setFloatUniform("sidebarWhiteFill", if (isDark) 0f else 0.2f)
                faceShader.setFloatUniform("keyThreshold", navigationGlassKeyThreshold(isDark, 0f))
                faceShader.setFloatUniform(
                    "highlightAlpha",
                    if (!planar && cfg.specularHighlightEnabled) 1.0f else 0f,
                )
                faceShader.setFloatUniform("planarFace", if (planar) 1f else 0f)
                faceShader.setFloatUniform(
                    "shadowParams",
                    if (planar) 0f else shadowProfile.radiusDp * density,
                    if (planar) 0f else shadowProfile.opacity,
                    8.dp.toPx(),
                    0.30f,
                )
                NativeVibrantColorMatrix.RegularHighlight.configure(faceShader)

                val out = cache.ensureOutputLayer()
                out.prepareOffscreenLayer(
                    baseSize,
                    renderEffect = skikoMultiInputRuntimeShaderFilter(faceShader, NativeMipChildNames, mipInputs)
                        .toComposeRenderEffect(),
                    clip = true,
                )
                out.record(this, layoutDirection, baseSize) {
                    drawLayer(mirroredLayer)
                }
                cache.cachedOutput = out
                cache.cachedPadPx = padPx
                if (coords?.isAttached == true && backdrop.layerCoordinates?.isAttached == true) {
                    cache.lastKey = key
                }
                out
            }

            translate(-cache.cachedPadPx, -cache.cachedPadPx) {
                drawLayer(faceLayer)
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
    val useHighlight: Boolean,
    val planar: Boolean,
    val shape: Shape,
)

private class SidebarGlassDrawCache(
    private val graphicsContext: GraphicsContext,
) {
    val shaderCache = SkikoRuntimeShaderCacheImpl()
    val layerPaint = Paint()
    var coordinates: LayoutCoordinates? = null

    private var mirroredLayer: GraphicsLayer? = null
    private var outputLayer: GraphicsLayer? = null

    var cachedOutput: GraphicsLayer? = null
    var cachedPadPx: Float = 0f
    var lastKey: SidebarCacheKey? = null

    fun ensureMirroredLayer(): GraphicsLayer =
        mirroredLayer ?: graphicsContext.createGraphicsLayer().also { mirroredLayer = it }

    fun ensureOutputLayer(): GraphicsLayer =
        outputLayer ?: graphicsContext.createGraphicsLayer().also { outputLayer = it }

    fun release() {
        mirroredLayer?.let(graphicsContext::releaseGraphicsLayer)
        outputLayer?.let(graphicsContext::releaseGraphicsLayer)
        mirroredLayer = null
        outputLayer = null
        cachedOutput = null
        shaderCache.clear()
    }
}
