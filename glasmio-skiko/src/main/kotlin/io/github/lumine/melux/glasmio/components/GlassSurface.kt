/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Clean public Liquid Glass surface & FP16 Liquid Morph surface components.
 * Zero @Suppress("INVISIBLE_MEMBER") or internal reflection hacks.
 */

package io.github.lumine.melux.glasmio.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.LocalGlassContentColor
import io.github.lumine.melux.glasmio.governance.LocalDesktopRenderGovernance
import io.github.lumine.melux.glasmio.render.LayerBackdrop
import io.github.lumine.melux.glasmio.render.LiquidGlassStyle
import io.github.lumine.melux.glasmio.render.LiquidMenuContour
import io.github.lumine.melux.glasmio.render.LiquidMenuContourWorkspace
import io.github.lumine.melux.glasmio.render.LiquidMenuMorphGlassShader
import io.github.lumine.melux.glasmio.render.NativeGlassFaceRecipe
import io.github.lumine.melux.glasmio.render.NativeVibrantColorMatrix
import io.github.lumine.melux.glasmio.render.NavigationGlassMaterial
import io.github.lumine.melux.glasmio.render.SkikoDropShadowRenderer
import io.github.lumine.melux.glasmio.render.SkikoLiquidMenuFieldTexture
import io.github.lumine.melux.glasmio.render.SkikoRuntimeShaderCacheImpl
import io.github.lumine.melux.glasmio.render.bindLiquidMenuField
import io.github.lumine.melux.glasmio.render.liquidGlassBackdrop
import io.github.lumine.melux.glasmio.render.navigationGlassKeyThreshold
import io.github.lumine.melux.glasmio.render.prepareOffscreenLayer
import io.github.lumine.melux.glasmio.render.skikoBlurFilter
import io.github.lumine.melux.glasmio.render.skikoRuntimeShaderFilter
import io.github.lumine.melux.glasmio.render.toComposeRenderEffect
import kotlin.math.ceil

/**
 * Primary public Liquid Glass container backed by a single-window [LayerBackdrop].
 */
@Composable
fun GlassSurface(
    backdrop: LayerBackdrop,
    modifier: Modifier = Modifier,
    shape: Shape = GlasmioTheme.shapes.medium,
    style: LiquidGlassStyle = defaultLiquidGlassStyle(GlasmioTheme.colors.isDark),
    contentColor: Color = GlasmioTheme.colors.content,
    content: @Composable BoxScope.() -> Unit,
) {
    val isDark = GlasmioTheme.colors.isDark
    CompositionLocalProvider(LocalGlassContentColor provides contentColor) {
        Box(
            modifier = modifier.liquidGlassBackdrop(
                backdrop = backdrop,
                shape = shape,
                style = style,
                isDark = isDark,
            ),
            content = content,
        )
    }
}

/**
 * Upstream Glasmio adaptive Liquid Glass style.
 *
 * Leaving [blurRadius], [refractionHeight], or [refractionAmount] as [Dp.Unspecified] selects
 * upstream's exact size-calibrated `NavigationGlassGeometryProfile` (5dp Regular / 0.75dp Clear,
 * up to 60dp inner refraction lens, adaptive drop shadow, zero muddy dark tint overlay).
 */
fun defaultLiquidGlassStyle(
    isDark: Boolean,
    clear: Boolean = false,
    blurRadius: Dp = Dp.Unspecified,
    refractionHeight: Dp = Dp.Unspecified,
    refractionAmount: Dp = Dp.Unspecified,
    chromaticAberration: Boolean = false,
    prominentTint: Color? = null,
    tint: Color = Color.Transparent,
    material: NavigationGlassMaterial = NavigationGlassMaterial.Adaptive,
): LiquidGlassStyle = LiquidGlassStyle(
    blurRadius = blurRadius,
    refractionHeight = refractionHeight,
    refractionAmount = refractionAmount,
    outerRefractionHeight = Dp.Unspecified,
    outerRefractionAmount = Dp.Unspecified,
    vibrancySaturation = 0f, // Use exact NativeGlassFaceRecipe saturation
    tint = tint,
    prominentTint = prominentTint,
    highlightColor = Color.White,
    highlightAngleDegrees = 0f,
    highlightAlpha = 1.0f,
    innerShadowAlpha = if (clear) 0.85f else 1.0f,
    dropShadowRadius = Dp.Unspecified,
    dropShadowOffsetY = 8.dp,
    dropShadowColor = Color.Unspecified,
    clearMaterial = clear,
    chromaticAberration = chromaticAberration,
    material = material,
)

/**
 * Renders a real-time CASDF polynomial-union morphing Liquid Glass surface driven by an
 * uploaded FP16 (`RGBA_F16`, `sRGBLinear`) SDF texture in Skia.
 *
 * Ideal for liquid dropdown menus and pill-to-panel transitions without any internal API hacks.
 */
@Composable
fun LiquidMorphSurface(
    backdrop: LayerBackdrop,
    incomingRect: Rect,
    incomingCornerRadius: Dp,
    outgoingRect: Rect?,
    outgoingCornerRadius: Dp,
    smoothing: Dp,
    modifier: Modifier = Modifier,
    blurRadius: Dp = 10.dp,
    refractionHeight: Dp = 20.dp,
    refractionAmount: Dp = 32.dp,
    isDark: Boolean = GlasmioTheme.colors.isDark,
    content: @Composable BoxScope.() -> Unit,
) {
    val graphicsContext = LocalGraphicsContext.current
    val governance = LocalDesktopRenderGovernance.current
    val state = remember(graphicsContext) { LiquidMorphDrawState(graphicsContext) }

    DisposableEffect(state) {
        onDispose { state.release() }
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { state.coordinates = it }
            .drawWithContent {
                if (size.minDimension <= 0f || incomingRect.width <= 1f || incomingRect.height <= 1f) {
                    return@drawWithContent
                }
                val inR = incomingCornerRadius.toPx().coerceAtMost(incomingRect.minDimension * 0.5f)
                val outR = outgoingRect?.let {
                    outgoingCornerRadius.toPx().coerceAtMost(it.minDimension * 0.5f)
                } ?: inR
                val smoothPx = smoothing.toPx()

                val contour = LiquidMenuContour(
                    incoming = incomingRect,
                    incomingRadii = Offset(inR, inR),
                    outgoing = outgoingRect,
                    outgoingRadii = Offset(outR, outR),
                    smoothing = smoothPx,
                    workspace = state.workspace,
                )

                // Build Gaussian SDF field on CPU & upload as signed RGBA_F16 Skia texture
                val gaussianField = contour.sampledField()
                state.fieldTexture.update(gaussianField, Offset.Zero)

                val padPx = 32.dp.toPx()
                val baseSize = IntSize(
                    ceil(size.width + padPx * 2f).toInt().coerceAtLeast(2),
                    ceil(size.height + padPx * 2f).toInt().coerceAtLeast(2),
                )

                // Exterior drop shadow following the exact morphed CASDF contour
                state.dropShadow.drawDropShadow(
                    scope = this,
                    shape = contour,
                    radius = 20.dp,
                    offsetY = 8.dp,
                    color = Color.Black.copy(alpha = if (isDark) 0.30f else 0.16f),
                )

                // Stage 1: Capture & blur backdrop in offscreen layer
                val blurPx = blurRadius.toPx()
                val blurredBackdrop = state.ensureBlurLayer()
                blurredBackdrop.prepareOffscreenLayer(
                    baseSize,
                    renderEffect = if (blurPx > 0.5f) {
                        skikoBlurFilter(blurPx, blurPx).toComposeRenderEffect()
                    } else null,
                    clip = true,
                )
                blurredBackdrop.record(this, layoutDirection, baseSize) {
                    backdrop.drawIntoConsumer(this, state.coordinates, padPx)
                }

                // Stage 2: Apply FP16 SDF-driven LiquidMenuMorphGlassShader with NativeVibrantColorMatrix
                val shader = state.shaderCache.obtainRuntimeShader(
                    "MeluX.LiquidMorphGlassV2",
                    LiquidMenuMorphGlassShader,
                )
                shader.setFloatUniform("captureOrigin", padPx, padPx)
                shader.setFloatUniform("sampleExtent", baseSize.width.toFloat(), baseSize.height.toFloat())
                shader.setFloatUniform("center", incomingRect.center.x, incomingRect.center.y)
                shader.setFloatUniform("halfSize", incomingRect.width * 0.5f, incomingRect.height * 0.5f)
                shader.setFloatUniform("cornerRadii", inR, inR)

                val sec = outgoingRect ?: incomingRect
                shader.setFloatUniform("secondaryEnabled", if (outgoingRect != null) 1f else 0f)
                shader.setFloatUniform("secondaryCenter", sec.center.x, sec.center.y)
                shader.setFloatUniform("secondaryHalfSize", sec.width * 0.5f, sec.height * 0.5f)
                shader.setFloatUniform("secondaryRadii", outR, outR)
                shader.setFloatUniform("smoothing", smoothPx)
                shader.setFloatUniform("height", refractionHeight.toPx())
                shader.setFloatUniform(
                    "amount",
                    if (governance.config.refractionEnabled) refractionAmount.toPx() else 0f,
                )
                shader.setFloatUniform("pointScale", density)
                val face = NativeGlassFaceRecipe.regular(isDark = isDark, largeSurface = true)
                shader.setFloatUniform("faceCurve", face.saturation, face.black, face.white, face.luminanceRollOff)
                shader.setColorUniform("faceFill", face.faceFill)
                shader.setColorUniform("surfaceTint", Color.Transparent)
                shader.setFloatUniform("highlightAlpha", if (governance.config.specularHighlightEnabled) 1.0f else 0f)
                shader.setFloatUniform("keyThreshold", navigationGlassKeyThreshold(isDark, 0f))
                NativeVibrantColorMatrix.RegularHighlight.configure(shader)

                bindLiquidMenuField(shader, state.fieldTexture)

                val morphLayer = state.ensureMorphLayer()
                morphLayer.prepareOffscreenLayer(
                    baseSize,
                    renderEffect = skikoRuntimeShaderFilter(shader, "content").toComposeRenderEffect(),
                    clip = true,
                )
                morphLayer.record(this, layoutDirection, baseSize) {
                    drawLayer(blurredBackdrop)
                }

                translate(-padPx, -padPx) {
                    drawLayer(morphLayer)
                }

                // Clip foreground content to the exact morphed CASDF contour
                clipPath(contour.path(size)) {
                    this@drawWithContent.drawContent()
                }
            },
        content = content,
    )
}

private class LiquidMorphDrawState(
    private val graphicsContext: GraphicsContext,
) {
    val workspace = LiquidMenuContourWorkspace()
    val fieldTexture = SkikoLiquidMenuFieldTexture()
    val shaderCache = SkikoRuntimeShaderCacheImpl()
    val dropShadow = SkikoDropShadowRenderer(graphicsContext)
    var coordinates: LayoutCoordinates? = null
    private var blurLayer: GraphicsLayer? = null
    private var morphLayer: GraphicsLayer? = null

    fun ensureBlurLayer(): GraphicsLayer =
        blurLayer ?: graphicsContext.createGraphicsLayer().also { blurLayer = it }

    fun ensureMorphLayer(): GraphicsLayer =
        morphLayer ?: graphicsContext.createGraphicsLayer().also { morphLayer = it }

    fun release() {
        fieldTexture.close()
        dropShadow.release()
        blurLayer?.let(graphicsContext::releaseGraphicsLayer)
        morphLayer?.let(graphicsContext::releaseGraphicsLayer)
        blurLayer = null
        morphLayer = null
        shaderCache.clear()
    }
}
