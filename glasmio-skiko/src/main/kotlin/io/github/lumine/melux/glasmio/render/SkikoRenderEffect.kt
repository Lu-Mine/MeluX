/*
 * Copyright 2025 Kyant
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Skia ImageFilter -> Compose RenderEffect helpers replacing android.graphics.RenderEffect.
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.SamplingMode

/**
 * Converts a [SkikoRuntimeShader] into a Skia [ImageFilter] whose [inputUniformName]
 * shader uniform receives the layer's backdrop or [input] filter output.
 */
fun skikoRuntimeShaderFilter(
    shader: SkikoRuntimeShader,
    inputUniformName: String = "content",
    input: ImageFilter? = null,
): ImageFilter = ImageFilter.makeRuntimeShader(
    runtimeShaderBuilder = shader.builder,
    shaderName = inputUniformName,
    input = input,
)

/**
 * Converts a multi-input [SkikoRuntimeShader] into a Skia [ImageFilter] binding multiple
 * child [ImageFilter] branches (such as a 5-level 13-tap Mip Pyramid) directly in base coordinates.
 */
fun skikoMultiInputRuntimeShaderFilter(
    shader: SkikoRuntimeShader,
    childShaderNames: Array<String>,
    inputs: Array<ImageFilter?>,
): ImageFilter = ImageFilter.makeRuntimeShader(
    runtimeShaderBuilder = shader.builder,
    shaderNames = childShaderNames,
    inputs = inputs,
)

/**
 * Scales an [ImageFilter] branch using hardware bilinear sampling.
 * Properly propagates Skia `onFilterBounds` so downsampled mip levels are never clipped.
 */
fun skikoScaleFilter(
    scaleX: Float,
    scaleY: Float = scaleX,
    input: ImageFilter? = null,
    samplingMode: SamplingMode = SamplingMode.LINEAR,
): ImageFilter = ImageFilter.makeMatrixTransform(
    matrix = Matrix33.makeScale(scaleX, scaleY),
    mode = samplingMode,
    input = input,
)

fun skikoBlurFilter(
    radiusX: Float,
    radiusY: Float = radiusX,
    tileMode: FilterTileMode = FilterTileMode.CLAMP,
    input: ImageFilter? = null,
): ImageFilter = ImageFilter.makeBlur(
    sigmaX = radiusX.coerceAtLeast(0.001f),
    sigmaY = radiusY.coerceAtLeast(0.001f),
    mode = tileMode,
    input = input,
)

fun skikoChainFilter(outer: ImageFilter, inner: ImageFilter?): ImageFilter =
    if (inner != null) ImageFilter.makeCompose(outer, inner) else outer

fun skikoBlendFilter(
    mode: BlendMode,
    background: ImageFilter?,
    foreground: ImageFilter?,
): ImageFilter = ImageFilter.makeBlend(mode, background, foreground, crop = null)

fun skikoColorFilter(
    colorFilter: ColorFilter,
    input: ImageFilter? = null,
): ImageFilter = ImageFilter.makeColorFilter(colorFilter, input, crop = null)

fun ImageFilter.toComposeRenderEffect(): RenderEffect = this.asComposeRenderEffect()

/**
 * Configures an offscreen [GraphicsLayer] with an explicit rectangular outline matching [size].
 *
 * Workaround for Compose Desktop [GraphicsLayer]: setting `clip = true` before `record(..., size)`
 * causes `getOutline()` to cache a permanent `0x0` `internalOutline` from `IntSize.Zero`, clipping
 * the entire layer away. Calling `setRectOutline` resets `internalOutline` on every size change.
 */
internal fun GraphicsLayer.prepareOffscreenLayer(
    size: IntSize,
    renderEffect: RenderEffect? = null,
    clip: Boolean = true,
) {
    compositingStrategy = CompositingStrategy.Offscreen
    setRectOutline(Offset.Zero, Size(size.width.toFloat(), size.height.toFloat()))
    this.clip = clip
    this.renderEffect = renderEffect
}
