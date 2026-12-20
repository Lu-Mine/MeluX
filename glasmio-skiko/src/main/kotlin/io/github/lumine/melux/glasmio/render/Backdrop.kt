/*
 * Copyright 2025 Kyant
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Skiko Desktop LayerBackdrop & Liquid Glass draw modifier with Day-1 static-frame blur caching,
 * single-window live Skia DirectContext backdrop sharing, and unified upstream NativeGlassCompletion.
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
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import io.github.lumine.melux.glasmio.governance.LocalDesktopRenderGovernance
import kotlin.math.PI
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
 * When [contentRevision] returns a non-negative value and static-frame caching is enabled,
 * unchanged revisions reuse the previously recorded display list and keep [LayerBackdrop.sourceGeneration]
 * stable so downstream glass surfaces hit their static-frame cache.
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

/**
 * Liquid Glass surface style.
 *
 * Geometric & shadow parameters default to [Dp.Unspecified] so they automatically adapt via
 * upstream Glasmio's [navigationGlassGeometryProfile] and [navigationNativeShadowProfile]
 * (measured across 50 / 150 / 200 pt specimens). Explicit values override the adaptive defaults.
 */
@Immutable
data class LiquidGlassStyle(
    val blurRadius: Dp = Dp.Unspecified,
    val refractionHeight: Dp = Dp.Unspecified,
    val refractionAmount: Dp = Dp.Unspecified,
    val outerRefractionHeight: Dp = Dp.Unspecified,
    val outerRefractionAmount: Dp = Dp.Unspecified,
    val vibrancySaturation: Float = 0f,
    val tint: Color = Color.Transparent,
    val prominentTint: Color? = null,
    val highlightColor: Color = Color.White,
    val highlightAngleDegrees: Float = 0f,
    val highlightAlpha: Float = 1.0f,
    val innerShadowAlpha: Float = 1.0f,
    val dropShadowRadius: Dp = Dp.Unspecified,
    val dropShadowOffsetY: Dp = 8.dp,
    val dropShadowColor: Color = Color.Unspecified,
    val clearMaterial: Boolean = false,
    val chromaticAberration: Boolean = false,
    val material: NavigationGlassMaterial = NavigationGlassMaterial.Adaptive,
)

/**
 * Renders a full Glasmio Liquid Glass surface backed by [backdrop]:
 * - Unified 6-level 13-tap Compute13Tap Mip Pyramid + CASDF optical refraction (`normalMix = 0`)
 * - QuartzCore AIR Native Face Curve + Prominent Tint Color Matrix
 * - Exterior 0.533pt `stroke_mode` optical rim + Gaussian inner ring + analytical drop shadow
 * - `NativeVibrantColorMatrix` specular key/fill highlight colorized by the refracted backdrop
 * - Day-1 static-frame caching keyed on [LayerBackdrop.sourceGeneration]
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
            val extentDp = size.minDimension / density
            val profile = navigationGlassGeometryProfile(extentDp, clear = style.clearMaterial)
            val shadowProfile = navigationNativeShadowProfile(
                minimumDimensionDp = extentDp,
                clear = style.clearMaterial,
                material = style.material,
            )

            val effectiveBlurDp = if (style.blurRadius.isSpecified) style.blurRadius.value else profile.blurRadiusDp
            val effectiveInnerHeightDp = if (style.refractionHeight.isSpecified) style.refractionHeight.value else profile.innerHeightDp
            val effectiveInnerAmountDp = if (style.refractionAmount.isSpecified) style.refractionAmount.value else profile.innerAmountDp
            val effectiveOuterHeightDp = if (style.outerRefractionHeight.isSpecified) style.outerRefractionHeight.value else profile.outerHeightDp
            val effectiveOuterAmountDp = if (style.outerRefractionAmount.isSpecified) style.outerRefractionAmount.value else profile.outerAmountDp

            val shadowDisabled = style.dropShadowColor.isSpecified && style.dropShadowColor.alpha <= 0.001f
            val effectiveShadowRadiusDp = when {
                shadowDisabled -> 0f
                style.dropShadowRadius.isSpecified -> style.dropShadowRadius.value
                else -> shadowProfile.radiusDp
            }
            val effectiveShadowOpacity = when {
                shadowDisabled -> 0f
                style.dropShadowColor.isSpecified -> (style.dropShadowColor.alpha / 0.30f).coerceIn(0f, 1f)
                else -> shadowProfile.opacity
            }

            val blurPx = effectiveBlurDp * density
            val outerAmtPx = effectiveOuterAmountDp * density
            val shadowSupportPx = navigationShadowSupportPx(effectiveShadowRadiusDp, density)
            val padPx = mipCapturePadding(blurPx, outerAmtPx, shadowSupportPx)
            val coords = cache.coordinates
            val posInRoot = coords?.takeIf { it.isAttached }?.localToRoot(Offset.Zero) ?: Offset.Zero

            val useMip = cfg.mip13TapEnabled
            val useRefraction = cfg.refractionEnabled
            val useChromatic = style.chromaticAberration || cfg.chromaticAberrationEnabled
            val useHighlight = cfg.specularHighlightEnabled

            if (!useMip && effectiveShadowRadiusDp > 0f && effectiveShadowOpacity > 0.001f) {
                cache.dropShadow.drawDropShadow(
                    scope = this,
                    shape = shape,
                    radius = effectiveShadowRadiusDp.dp,
                    offsetY = style.dropShadowOffsetY,
                    color = Color.Black.copy(alpha = (effectiveShadowOpacity * 0.30f).coerceIn(0f, 1f)),
                )
            }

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
                useHighlight = useHighlight,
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
                    cache.mipPyramid.materializeLiquidGlassOutput(
                        scope = this,
                        baseSize = baseSize,
                        shape = shape,
                        paddingPx = padPx,
                        blurRadiusPx = blurPx,
                        isDark = isDark,
                        refractionEnabled = useRefraction,
                        refractionHeightDp = effectiveInnerHeightDp,
                        refractionAmountDp = effectiveInnerAmountDp,
                        outerRefractionHeightDp = effectiveOuterHeightDp,
                        outerRefractionAmountDp = effectiveOuterAmountDp,
                        mainBlurDistance0 = profile.mainBlurDistance0,
                        mainBlurAlpha0 = profile.mainBlurAlpha0,
                        mainBlurAlpha1 = profile.mainBlurAlpha1,
                        chromaticAberration = useChromatic,
                        vibrancySaturation = style.vibrancySaturation,
                        tint = style.tint,
                        prominentTint = style.prominentTint,
                        clearMaterial = style.clearMaterial,
                        highlightAlpha = if (useHighlight) style.highlightAlpha else 0f,
                        highlightAngleRad = style.highlightAngleDegrees * (PI / 180.0).toFloat(),
                        edgeAlpha = style.innerShadowAlpha,
                        shadowRadiusPx = effectiveShadowRadiusDp * density,
                        shadowOpacity = effectiveShadowOpacity,
                        shadowOffsetYPx = style.dropShadowOffsetY.toPx(),
                    ) {
                        backdrop.drawIntoConsumer(this, coords, padPx)
                    }
                } else {
                    cache.mipPyramid.materializeFallbackOutput(
                        scope = this,
                        baseSize = baseSize,
                        shape = shape,
                        paddingPx = padPx,
                        blurRadiusPx = blurPx,
                        refractionEnabled = useRefraction,
                        refractionHeightDp = effectiveInnerHeightDp,
                        refractionAmountDp = effectiveInnerAmountDp,
                        chromaticAberration = useChromatic,
                        tint = style.prominentTint?.copy(alpha = 0.72f) ?: style.tint,
                    ) {
                        backdrop.drawIntoConsumer(this, coords, padPx)
                    }
                }
                cache.cachedOutput = layer
                cache.cachedPadPx = padPx
                if (coords?.isAttached == true && backdrop.layerCoordinates?.isAttached == true) {
                    cache.lastKey = signature
                }
                layer
            }

            if (useMip) {
                // Unified NativeGlassCompletion already applies analytical AA coverage,
                // exterior 0.533pt optical rim, Gaussian shadow, and NativeVibrantColorMatrix highlight.
                translate(-cache.cachedPadPx, -cache.cachedPadPx) {
                    drawLayer(renderedLayer)
                }
            } else {
                updateClipPath(cache.clipPath, shape, this)
                clipPath(cache.clipPath) {
                    translate(-cache.cachedPadPx, -cache.cachedPadPx) {
                        drawLayer(renderedLayer)
                    }
                }
                if (style.innerShadowAlpha > 0.001f) {
                    cache.highlight.drawInnerShadow(
                        scope = this,
                        shape = shape,
                        alpha = style.innerShadowAlpha,
                    )
                }
                if (useHighlight && style.highlightAlpha > 0.001f) {
                    cache.highlight.drawHighlight(
                        scope = this,
                        shape = shape,
                        color = style.highlightColor,
                        angleDegrees = style.highlightAngleDegrees,
                        alpha = style.highlightAlpha,
                        clear = style.clearMaterial,
                    )
                }
            }

            // Foreground content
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
    val useHighlight: Boolean,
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
