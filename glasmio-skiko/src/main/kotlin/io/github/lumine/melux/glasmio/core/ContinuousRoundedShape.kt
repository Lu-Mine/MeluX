/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Continuous-curvature rounded rectangle matching the iOS 27 CASDF 1.5286649465560913
 * supercircle corner expansion used by Glasmio's SkSL shaders.
 */

package io.github.lumine.melux.glasmio.core

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.min

/**
 * Pure Compose G2-continuous rounded rectangle (squircle) that aligns visually with
 * [io.github.lumine.melux.glasmio.render.NativeGlassSdfFunctions].
 *
 * Avoids Android-only third-party shape artifacts while keeping [CornerBasedShape] compatibility.
 */
class ContinuousRoundedRectangle(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
) : CornerBasedShape(topStart, topEnd, bottomEnd, bottomStart) {

    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        if (topStart + topEnd + bottomEnd + bottomStart == 0f) {
            return Outline.Rectangle(Rect(0f, 0f, size.width, size.height))
        }
        val ltr = layoutDirection == LayoutDirection.Ltr
        val tl = if (ltr) topStart else topEnd
        val tr = if (ltr) topEnd else topStart
        val br = if (ltr) bottomEnd else bottomStart
        val bl = if (ltr) bottomStart else bottomEnd
        return Outline.Generic(buildContinuousRoundedRectPath(size.width, size.height, tl, tr, br, bl))
    }

    override fun copy(
        topStart: CornerSize,
        topEnd: CornerSize,
        bottomEnd: CornerSize,
        bottomStart: CornerSize,
    ): ContinuousRoundedRectangle = ContinuousRoundedRectangle(topStart, topEnd, bottomEnd, bottomStart)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ContinuousRoundedRectangle) return false
        return topStart == other.topStart &&
            topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd &&
            bottomStart == other.bottomStart
    }

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        return result
    }
}

fun ContinuousRoundedRectangle(corner: CornerSize): ContinuousRoundedRectangle =
    ContinuousRoundedRectangle(corner, corner, corner, corner)

fun ContinuousRoundedRectangle(size: Dp): ContinuousRoundedRectangle =
    ContinuousRoundedRectangle(CornerSize(size))

fun ContinuousRoundedRectangle(percent: Int): ContinuousRoundedRectangle =
    ContinuousRoundedRectangle(CornerSize(percent))

fun ContinuousRoundedRectangle(
    topStart: Dp = Dp(0f),
    topEnd: Dp = Dp(0f),
    bottomEnd: Dp = Dp(0f),
    bottomStart: Dp = Dp(0f),
): ContinuousRoundedRectangle = ContinuousRoundedRectangle(
    topStart = CornerSize(topStart),
    topEnd = CornerSize(topEnd),
    bottomEnd = CornerSize(bottomEnd),
    bottomStart = CornerSize(bottomStart),
)

/**
 * Builds an Apple-style smooth squircle path using cubic Bezier segments with
 * continuous tangent & curvature transitions (1.5286649465560913 corner expansion).
 */
private fun buildContinuousRoundedRectPath(
    w: Float,
    h: Float,
    tlIn: Float,
    trIn: Float,
    brIn: Float,
    blIn: Float,
): Path {
    val path = Path()
    if (w <= 0f || h <= 0f) return path

    val halfMin = min(w, h) * 0.5f
    val tl = tlIn.coerceIn(0f, halfMin)
    val tr = trIn.coerceIn(0f, halfMin)
    val br = brIn.coerceIn(0f, halfMin)
    val bl = blIn.coerceIn(0f, halfMin)

    fun smoothOffset(r: Float, availA: Float, availB: Float): Float {
        if (r <= 0f) return 0f
        val maxSpan = min(availA, availB)
        return min(r * 1.528665f, maxSpan)
    }

    // Smooth Bezier handle ratios matching continuous supercircle corner profile
    val c1 = 0.04641f // lead-in control point fraction of smooth span
    val c2 = 0.34890f // shoulder control point fraction of smooth span
    val mid = 0.62500f // corner inflection anchor fraction

    val tlX = smoothOffset(tl, w * 0.5f, h * 0.5f)
    val trX = smoothOffset(tr, w * 0.5f, h * 0.5f)
    val brX = smoothOffset(br, w * 0.5f, h * 0.5f)
    val blX = smoothOffset(bl, w * 0.5f, h * 0.5f)

    // Start on top edge after top-left corner
    path.moveTo(tlX, 0f)
    path.lineTo(w - trX, 0f)

    // Top-right continuous corner
    if (trX > 0f) {
        val k = trX - tr * 0.528665f
        path.cubicTo(
            w - trX + trX * c2, 0f,
            w - k * (1f - c1), 0f,
            w - k * (1f - mid), k * (1f - mid),
        )
        path.cubicTo(
            w, k * (1f - c1),
            w, trX - trX * c2,
            w, trX,
        )
    }

    // Right edge
    path.lineTo(w, h - brX)

    // Bottom-right continuous corner
    if (brX > 0f) {
        val k = brX - br * 0.528665f
        path.cubicTo(
            w, h - brX + brX * c2,
            w, h - k * (1f - c1),
            w - k * (1f - mid), h - k * (1f - mid),
        )
        path.cubicTo(
            w - k * (1f - c1), h,
            w - brX + brX * c2, h,
            w - brX, h,
        )
    }

    // Bottom edge
    path.lineTo(blX, h)

    // Bottom-left continuous corner
    if (blX > 0f) {
        val k = blX - bl * 0.528665f
        path.cubicTo(
            blX - blX * c2, h,
            k * (1f - c1), h,
            k * (1f - mid), h - k * (1f - mid),
        )
        path.cubicTo(
            0f, h - k * (1f - c1),
            0f, h - blX + blX * c2,
            0f, h - blX,
        )
    }

    // Left edge
    path.lineTo(0f, tlX)

    // Top-left continuous corner
    if (tlX > 0f) {
        val k = tlX - tl * 0.528665f
        path.cubicTo(
            0f, tlX - tlX * c2,
            0f, k * (1f - c1),
            k * (1f - mid), k * (1f - mid),
        )
        path.cubicTo(
            k * (1f - c1), 0f,
            tlX - tlX * c2, 0f,
            tlX, 0f,
        )
    }

    path.close()
    return path
}
