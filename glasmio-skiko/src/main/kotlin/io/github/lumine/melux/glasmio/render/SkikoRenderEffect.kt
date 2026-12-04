/*
 * Copyright 2025 Kyant
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Skia ImageFilter -> Compose RenderEffect helpers replacing android.graphics.RenderEffect.
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter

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
