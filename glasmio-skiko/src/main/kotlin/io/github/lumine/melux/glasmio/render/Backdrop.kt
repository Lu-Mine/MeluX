/*
 * Copyright 2025 Kyant
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Skiko Desktop LayerBackdrop & Liquid Glass draw modifier with Day-1 static-frame blur caching
 * and single-window live Skia DirectContext backdrop sharing.
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.governance.LocalDesktopRenderGovernance
import kotlin.math.ceil

/**
 * Shared backdrop source recorded once in the main window's Skia context and sampled by
 * glass surfaces, sidebars, control lenses, and [GlasmioOverlayHost] overlays.
 */
@Stable
class LayerBackdrop(
    val graphicsLayer: GraphicsLayer,
) {
    internal var layerCoordinates: LayoutCoordinates? = null

    /**
     * Incremented whenever the backdrop source actually re-records new pixels.
     * Consumers compare this against their cached generation to skip GPU blur/mip passes on static frames.
     */
    @Volatile
    var sourceGeneration: Long = 0L
        private set

    private val sourceToConsumer = Matrix()

    fun markDirty() {
        sourceGeneration++
    }

    internal fun notifyRecorded() {
        sourceGeneration++
    }

    fun drawIntoConsumer(
        scope: DrawScope,
        consumerCoordinates: LayoutCoordinates?,
        paddingPx: Float = 0f,
    ): Boolean {
        val src = layerCoordinates?.takeIf { it.isAttached } ?: return false
        val dst = consumerCoordinates?.takeIf { it.isAttached } ?: return false
        sourceToConsumer.reset()
        try {
            dst.transformFrom(src, sourceToConsumer)
        } catch (_: Exception) {
            return false
        }
        if (!sourceToConsumer.values.all { it.isFinite() }) return false
        with(scope) {
            withTransform({
                translate(paddingPx, paddingPx)
                transform(sourceToConsumer)
            }) {
                drawLayer(graphicsLayer)
            }
        }
        return true
    }
}

@Composable
fun rememberLayerBackdrop(
    graphicsLayer: GraphicsLayer = rememberGraphicsLayer(),
): LayerBackdrop = remember(graphicsLayer) { LayerBackdrop(graphicsLayer) }

/**
 * Captures the decorated subtree into [backdrop] so downstream glass surfaces and
 * single-window overlays can refract and blur it in real time.
 *
 * Supports optional [staticCaptureKey]: when [staticCaptureKey] is provided and unchanged while
 * static-frame caching is enabled, the backing capture skips redundant display-list re-recording.
 */
fun Modifier.layerBackdrop(
    backdrop: LayerBackdrop,
    contentRevision: () -> Long = { -1L },
): Modifier = composed {
    val governance = LocalDesktopRenderGovernance.current
    val state = remember(backdrop) { LayerBackdropCaptureState() }
    this
        .onGloballyPositioned { coords ->
            if (coords.isAttached) {
                backdrop.layerCoordinates = coords
            }
        }
        .drawWithContent {
            val rev = contentRevision()
            val cacheAllowed = governance.config.staticFrameCacheEnabled && rev >= 0L
            val sizeChanged = state.lastSize != size
            val needsRecord = !state.hasRecorded || sizeChanged || !cacheAllowed || state.lastRevision != rev

            if (needsRecord) {
                backdrop.graphicsLayer.record {
                    this@drawWithContent.drawContent()
                }
                backdrop.notifyRecorded()
                governance.telemetry.recordBackdropCapture()
                state.hasRecorded = true
                state.lastSize = size
                state.lastRevision = rev
            }
            drawLayer(backdrop.graphicsLayer)
        }
}

private class LayerBackdropCaptureState {
    var hasRecorded: Boolean = false
    var lastSize: Size = Size.Zero
    var lastRevision: Long = Long.MIN_VALUE
}

@Immutable
data class LiquidGlassStyle(
    val blurRadius: Dp = 12.dp,
    val refractionHeight: Dp = 20.dp,
    val refractionAmount: Dp = 14.dp,
    val outerRefractionHeight: Dp = 9.dp,
    val outerRefractionAmount: Dp = 7.dp,
    val vibrancySaturation: Float = 1.28f,
    val tint: Color = Color.White.copy(alpha = 0.14f),
    val highlightColor: Color = Color.White,
    val highlightAngleDegrees: Float = 38f,
    val highlightAlpha: Float = 0.80f,
    val innerShadowAlpha: Float = 1.0f,
    val dropShadowRadius: Dp = 18.dp,
    val dropShadowOffsetY: Dp = 8.dp,
    val dropShadowColor: Color = Color.Black.copy(alpha = 0.24f),
    val clearMaterial: Boolean = false,
    val chromaticAberration: Boolean = false,
)

/**
 * Renders a full Glasmio Liquid Glass surface backed by [backdrop]:
 * 1. Exterior GraphicsLayer drop shadow (replaces Android RenderNode)
 * 2. 13-tap Mip Pyramid + CASDF optical refraction + vibrancy + tint (with static-frame cache)
 * 3. CASDF directional key/fill specular highlight & Gaussian ring inner shadow
 * 4. Clipped foreground content
 */
fun Modifier.liquidGlassBackdrop(
    backdrop: LayerBackdrop,
    shape: Shape,
    style: LiquidGlassStyle,
    isDark: Boolean,
): Modifier = composed {
    val graphicsContext = LocalGraphicsContext.current
    val governance = LocalDesktopRenderGovernance.current
    val cache = remember(graphicsContext) { LiquidGlassDrawCache(graphicsContext) }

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
            val blurPx = style.blurRadius.toPx()
            val outerAmtPx = style.outerRefractionAmount.toPx()
            val padPx = mipCapturePadding(blurPx, outerAmtPx)
            val coords = cache.coordinates
            val posInRoot = coords?.takeIf { it.isAttached }?.localToRoot(Offset.Zero) ?: Offset.Zero

            // 1. Exterior drop shadow outside clip
            if (style.dropShadowColor.alpha > 0.001f && style.dropShadowRadius > 0.dp) {
                cache.dropShadow.drawDropShadow(
                    scope = this,
                    shape = shape,
                    radius = style.dropShadowRadius,
                    offsetY = style.dropShadowOffsetY,
                    color = style.dropShadowColor,
                )
            }

            // 2. Backdrop 13-tap Mip Pyramid + CASDF refraction (with static-frame cache check)
            val useMip = cfg.mip13TapEnabled
            val useRefraction = cfg.refractionEnabled
            val useChromatic = style.chromaticAberration || cfg.chromaticAberrationEnabled
            val signature = LiquidGlassCacheKey(
                sourceGeneration = backdrop.sourceGeneration,
                size = size,
                posX = posInRoot.x,
                posY = posInRoot.y,
                density = density,
                isDark = isDark,
                style = style,
                useMip = useMip,
                useRefraction = useRefraction,
                useChromatic = useChromatic,
                shape = shape,
            )

            val canReuse = cfg.staticFrameCacheEnabled &&
                cache.cachedOutput != null &&
                cache.lastKey == signature

            val renderedLayer = if (canReuse) {
                governance.telemetry.recordStaticCacheHit()
                requireNotNull(cache.cachedOutput)
            } else {
                governance.telemetry.recordMipResample()
                val baseSize = IntSize(
                    ceil(size.width + padPx * 2f).toInt().coerceAtLeast(2),
                    ceil(size.height + padPx * 2f).toInt().coerceAtLeast(2),
                )
                val layer = if (useMip) {
                    val maxLod = nativeGlassLod(
                        maxOf(blurPx, if (style.clearMaterial) 0f else blurPx * (8f / 5f)),
                    )
                    val atlas = cache.mipPyramid.buildAtlas(
                        scope = this,
                        baseSize = baseSize,
                        maxLod = maxLod,
                    ) {
                        backdrop.drawIntoConsumer(this, coords, padPx)
                    }
                    cache.mipPyramid.materializeLiquidGlassOutput(
                        scope = this,
                        atlas = atlas,
                        shape = shape,
                        paddingPx = padPx,
                        blurRadiusPx = blurPx,
                        isDark = isDark,
                        refractionEnabled = useRefraction,
                        refractionHeightDp = style.refractionHeight.value,
                        refractionAmountDp = style.refractionAmount.value,
                        outerRefractionHeightDp = style.outerRefractionHeight.value,
                        outerRefractionAmountDp = style.outerRefractionAmount.value,
                        chromaticAberration = useChromatic,
                        vibrancySaturation = style.vibrancySaturation,
                        tint = style.tint,
                        clearMaterial = style.clearMaterial,
                    )
                } else {
                    cache.mipPyramid.materializeFallbackOutput(
                        scope = this,
                        baseSize = baseSize,
                        shape = shape,
                        paddingPx = padPx,
                        blurRadiusPx = blurPx,
                        refractionEnabled = useRefraction,
                        refractionHeightDp = style.refractionHeight.value,
                        refractionAmountDp = style.refractionAmount.value,
                        chromaticAberration = useChromatic,
                        tint = style.tint,
                    ) {
                        backdrop.drawIntoConsumer(this, coords, padPx)
                    }
                }
                cache.cachedOutput = layer
                cache.cachedPadPx = padPx
                cache.lastKey = signature
                layer
            }

            // Clip glass face to continuous squircle path
            updateClipPath(cache.clipPath, shape, this)
            clipPath(cache.clipPath) {
                translate(-cache.cachedPadPx, -cache.cachedPadPx) {
                    drawLayer(renderedLayer)
                }
            }

            // 3. Gaussian ring inner shadow + CASDF directional specular highlight
            if (style.innerShadowAlpha > 0.001f) {
                cache.highlight.drawInnerShadow(
                    scope = this,
                    shape = shape,
                    alpha = style.innerShadowAlpha,
                )
            }
            if (cfg.specularHighlightEnabled && style.highlightAlpha > 0.001f) {
                cache.highlight.drawHighlight(
                    scope = this,
                    shape = shape,
                    color = style.highlightColor,
                    angleDegrees = style.highlightAngleDegrees,
                    alpha = style.highlightAlpha,
                    clear = style.clearMaterial,
                )
            }

            // 4. Foreground content
            drawContent()
        }
}

private data class LiquidGlassCacheKey(
    val sourceGeneration: Long,
    val size: Size,
    val posX: Float,
    val posY: Float,
    val density: Float,
    val isDark: Boolean,
    val style: LiquidGlassStyle,
    val useMip: Boolean,
    val useRefraction: Boolean,
    val useChromatic: Boolean,
    val shape: Shape,
)

private class LiquidGlassDrawCache(
    graphicsContext: GraphicsContext,
) {
    val shaderCache = SkikoRuntimeShaderCacheImpl()
    val mipPyramid = SkikoMipPyramidSession(graphicsContext, shaderCache)
    val highlight = SkikoHighlightRenderer(shaderCache)
    val dropShadow = SkikoDropShadowRenderer(graphicsContext)
    val clipPath = Path()
    var coordinates: LayoutCoordinates? = null
    var cachedOutput: GraphicsLayer? = null
    var cachedPadPx: Float = 0f
    var lastKey: LiquidGlassCacheKey? = null

    fun release() {
        mipPyramid.release()
        dropShadow.release()
        shaderCache.clear()
        cachedOutput = null
    }
}
