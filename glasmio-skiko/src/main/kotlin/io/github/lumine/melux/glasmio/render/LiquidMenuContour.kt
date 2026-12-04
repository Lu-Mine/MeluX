/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio LiquidMenuContour.kt (main@64b2d00).
 * Pure JVM/Kotlin CASDF polynomial union, 96-sample secant root contour solver,
 * and separable Gaussian SDF field builder (no JNI required in Phase 0).
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Immutable CASDF polynomial-union contour between an [incoming] menu surface and
 * an optional [outgoing] trigger pill/orb, smoothed by a separable Gaussian SDF kernel.
 */
data class LiquidMenuContour(
    val incoming: Rect,
    val incomingRadii: Offset,
    val outgoing: Rect?,
    val outgoingRadii: Offset,
    val smoothing: Float,
    private val workspace: LiquidMenuContourWorkspace? = null,
) : Shape {
    private val incomingField = RoundedMenuField(incoming, incomingRadii)
    private val outgoingField = outgoing?.let { RoundedMenuField(it, outgoingRadii) }
    private val blendRadius = smoothing.coerceAtLeast(0f)
    private val localWorkspace by lazy(LazyThreadSafetyMode.NONE) { LiquidMenuContourWorkspace() }

    fun path(size: Size): Path = (workspace ?: localWorkspace).path(this, size)

    fun sampledField(): LiquidMenuGaussianField? =
        (workspace ?: localWorkspace).gaussianField(this)

    fun distance(x: Float, y: Float): Float {
        val field = sampledField()
        return field?.distance(x, y) ?: rawDistance(x, y)
    }

    fun rawDistance(x: Float, y: Float): Float {
        val a = incomingField.distance(x, y)
        val source = outgoingField ?: return a
        val b = source.distance(x, y)
        if (abs(a - b) >= blendRadius) return min(a, b)
        val normalA = incomingField.gradient(x, y)
        val normalB = source.gradient(x, y)
        val alignment = normalA.x * normalB.x + normalA.y * normalB.y
        val radius = blendRadius * (0.5f - 0.5f * alignment).coerceIn(0f, 1f)
        if (radius <= 0.000001f || abs(a - b) >= radius) return min(a, b)
        val weight = (0.5f + 0.5f * (a - b) / radius).coerceIn(0f, 1f)
        return a + (b - a) * weight - radius * weight * (1f - weight)
    }

    fun rawSample(x: Float, y: Float, output: FloatArray, index: Int) {
        val a = incomingField.distance(x, y)
        val source = outgoingField
        val b = source?.distance(x, y) ?: Float.POSITIVE_INFINITY
        if (source == null || abs(a - b) >= blendRadius) {
            val normal = if (source == null || a <= b) incomingField.gradient(x, y) else source.gradient(x, y)
            output[index] = min(a, b)
            output[index + 1] = normal.x
            output[index + 2] = normal.y
            return
        }
        val normalA = incomingField.gradient(x, y)
        val normalB = source.gradient(x, y)
        val alignment = normalA.x * normalB.x + normalA.y * normalB.y
        val radius = blendRadius * (0.5f - 0.5f * alignment).coerceIn(0f, 1f)
        val weight = if (radius <= 0.000001f) {
            if (a <= b) 0f else 1f
        } else {
            (0.5f + 0.5f * (a - b) / radius).coerceIn(0f, 1f)
        }
        output[index] = a + (b - a) * weight - radius * weight * (1f - weight)
        output[index + 1] = normalA.x + (normalB.x - normalA.x) * weight
        output[index + 2] = normalA.y + (normalB.y - normalA.y) * weight
    }

    fun exteriorBounds(): Rect {
        val source = outgoing
        val base = if (source == null) incoming else Rect(
            min(incoming.left, source.left),
            min(incoming.top, source.top),
            max(incoming.right, source.right),
            max(incoming.bottom, source.bottom),
        )
        val aspect = max(incomingField.cornerAspect, outgoingField?.cornerAspect ?: 1f)
        return base.inflate(if (source == null) 0.001f else blendRadius * 0.25f * aspect + 0.001f)
    }

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(path(size))
}

class LiquidMenuContourWorkspace {
    private val blurredField = LiquidMenuGaussianField()
    private var geometry: LiquidMenuContour? = null
    private var size: Size? = null
    private var pathGeometry: LiquidMenuContour? = null
    private var pathSize: Size? = null
    private var reusablePath: Path? = null
    private val points = FloatArray(SampleCount * 2)
    private val tangents = FloatArray(SampleCount * 2)
    private val controls = FloatArray(SampleCount * 4)
    private val radii = FloatArray(SampleCount)
    private var hasSeeds = false

    fun gaussianField(contour: LiquidMenuContour): LiquidMenuGaussianField? =
        blurredField.update(contour)

    fun vertices(contour: LiquidMenuContour, size: Size): FloatArray {
        if (geometry == contour && this.size == size) return points
        val source = contour.outgoing
        val sourceArea = source?.let { it.width * it.height } ?: 0f
        val destArea = contour.incoming.width * contour.incoming.height
        val weight = if (sourceArea + destArea > 0f) sourceArea / (sourceArea + destArea) else 0f
        val centerX = if (source != null) contour.incoming.center.x * (1f - weight) + source.center.x * weight else contour.incoming.center.x
        val centerY = if (source != null) contour.incoming.center.y * (1f - weight) + source.center.y * weight else contour.incoming.center.y
        val exterior = contour.exteriorBounds()
        val centerDistance = contour.distance(centerX, centerY)
        repeat(SampleCount) { index ->
            val dx = Directions[index * 2]
            val dy = Directions[index * 2 + 1]
            val horizontal = when {
                dx > 0.000001f -> (exterior.right - centerX) / dx
                dx < -0.000001f -> (exterior.left - centerX) / dx
                else -> Float.POSITIVE_INFINITY
            }
            val vertical = when {
                dy > 0.000001f -> (exterior.bottom - centerY) / dy
                dy < -0.000001f -> (exterior.top - centerY) / dy
                else -> Float.POSITIVE_INFINITY
            }
            val radius = solveRadius(
                contour, centerX, centerY, dx, dy,
                min(horizontal, vertical).coerceAtLeast(RootTolerance),
                centerDistance,
                if (hasSeeds) radii[index] else Float.NaN,
            )
            radii[index] = radius
            points[index * 2] = centerX + dx * radius
            points[index * 2 + 1] = centerY + dy * radius
        }
        hasSeeds = true
        geometry = contour
        this.size = size
        return points
    }

    fun path(contour: LiquidMenuContour, size: Size): Path {
        if (pathGeometry == contour && pathSize == size) return requireNotNull(reusablePath)
        vertices(contour, size)
        computeControls(contour)
        val path = reusablePath ?: Path().also { reusablePath = it }
        path.rewind()
        path.moveTo(points[0], points[1])
        repeat(SampleCount) { index ->
            val c = ((index + 1) % SampleCount) * 2
            val ctrl = index * 4
            path.cubicTo(
                controls[ctrl], controls[ctrl + 1],
                controls[ctrl + 2], controls[ctrl + 3],
                points[c], points[c + 1],
            )
        }
        path.close()
        pathGeometry = contour
        pathSize = size
        return path
    }

    private fun computeControls(contour: LiquidMenuContour) {
        repeat(SampleCount) { index ->
            val offset = index * 2
            val x = points[offset]
            val y = points[offset + 1]
            val nx = contour.distance(x + TangentProbe, y) - contour.distance(x - TangentProbe, y)
            val ny = contour.distance(x, y + TangentProbe) - contour.distance(x, y - TangentProbe)
            val length = sqrt(nx * nx + ny * ny)
            if (length > 0.000001f) {
                tangents[offset] = -ny / length
                tangents[offset + 1] = nx / length
            } else {
                val before = ((index + SampleCount - 1) % SampleCount) * 2
                val after = ((index + 1) % SampleCount) * 2
                val dx = points[after] - points[before]
                val dy = points[after + 1] - points[before + 1]
                val span = sqrt(dx * dx + dy * dy).coerceAtLeast(0.000001f)
                tangents[offset] = dx / span
                tangents[offset + 1] = dy / span
            }
        }
        repeat(SampleCount) { index ->
            val a = index * 2
            val b = ((index + 1) % SampleCount) * 2
            val dx = points[b] - points[a]
            val dy = points[b + 1] - points[a + 1]
            val chord = sqrt(dx * dx + dy * dy)
            val dot = (tangents[a] * tangents[b] + tangents[a + 1] * tangents[b + 1]).coerceIn(-1f, 1f)
            val handle = 2f * chord / (3f * (1f + sqrt((1f + dot) / 2f)))
            val offset = index * 4
            controls[offset] = points[a] + tangents[a] * handle
            controls[offset + 1] = points[a + 1] + tangents[a + 1] * handle
            controls[offset + 2] = points[b] - tangents[b] * handle
            controls[offset + 3] = points[b + 1] - tangents[b + 1] * handle
        }
    }

    private fun solveRadius(
        contour: LiquidMenuContour,
        cx: Float, cy: Float, dx: Float, dy: Float,
        limit: Float, centerDistance: Float, seed: Float,
    ): Float {
        var low = 0f
        var high = limit
        var below = centerDistance
        var above = contour.distance(cx + dx * high, cy + dy * high)
        repeat(4) {
            if (above < 0f) {
                high *= 1.5f
                above = contour.distance(cx + dx * high, cy + dy * high)
            }
        }
        if (abs(above) < 0.000001f) return high
        if (seed > low && seed < high) {
            val value = contour.distance(cx + dx * seed, cy + dy * seed)
            if (value <= 0f) { low = seed; below = value } else { high = seed; above = value }
        }
        repeat(18) { iteration ->
            if (high - low <= RootTolerance * 2f) return (low + high) / 2f
            val denom = above - below
            val secant = if (abs(denom) > 0.000001f) (low * above - high * below) / denom else Float.NaN
            val radius = if (iteration % 3 == 2 || !secant.isFinite() || secant <= low || secant >= high) {
                (low + high) / 2f
            } else secant
            val value = contour.distance(cx + dx * radius, cy + dy * radius)
            if (value <= 0f) { low = radius; below = value } else { high = radius; above = value }
        }
        return (low + high) / 2f
    }

    private companion object {
        const val SampleCount = 96
        const val RootTolerance = 1f / 32f
        const val TangentProbe = RootTolerance * 4f
        val Directions = FloatArray(SampleCount * 2).apply {
            repeat(SampleCount) { index ->
                val angle = index * (2.0 * PI / SampleCount)
                this[index * 2] = cos(angle).toFloat()
                this[index * 2 + 1] = sin(angle).toFloat()
            }
        }
    }
}

/**
 * Separable Gaussian discretization of CASDFGaussian's exp(-x^2 / (2*sigma^2)) kernel.
 * Produces signed RGBA float samples [distance, normal.x, normal.y, 1.0] for FP16 GPU upload.
 */
class LiquidMenuGaussianField {
    var origin: Offset = Offset.Zero
        private set
    var step: Float = 1f
        private set
    var width: Int = 0
        private set
    var height: Int = 0
        private set
    var rgba: FloatArray = FloatArray(0)
        private set
    var generation: Long = 0L
        private set

    private var geometry: LiquidMenuContour? = null
    private var active = false
    private var raw = FloatArray(0)
    private var horizontal = FloatArray(0)
    private val weights = FloatArray(17)

    fun update(contour: LiquidMenuContour): LiquidMenuGaussianField? {
        if (geometry == contour) return if (active) this else null
        geometry = contour
        val sigma = contour.smoothing.coerceAtLeast(0f)
        if (sigma <= 0.000001f) {
            active = false
            return null
        }
        step = max(2f, sigma / 4f)
        val localSigma = sigma / step
        val maximumRadius = ceil(localSigma * 4f).toInt().coerceAtMost(weights.lastIndex)
        var sum = 0f
        for (i in 0..maximumRadius) {
            val v = exp(-i * i / (2f * localSigma * localSigma))
            weights[i] = v
            sum += if (i == 0) v else v * 2f
        }
        for (i in 0..maximumRadius) weights[i] /= sum
        var radius = maximumRadius
        while (radius > 0 && weights[radius] < 0.002f) radius--
        if (radius == 0) {
            active = false
            return null
        }
        sum = weights[0]
        for (i in 1..radius) sum += weights[i] * 2f
        for (i in 0..radius) weights[i] /= sum

        val bounds = contour.exteriorBounds()
        origin = bounds.topLeft - Offset(step, step)
        width = max(2, ceil(bounds.width / step).toInt() + 1) + 2
        height = max(2, ceil(bounds.height / step).toInt() + 1) + 2
        val paddedW = width + radius * 2
        val paddedH = height + radius * 2

        val rawSize = paddedW * paddedH * 3
        val horizSize = width * paddedH * 3
        val outSize = width * height * 4
        if (raw.size < rawSize) raw = FloatArray(rawSize)
        if (horizontal.size < horizSize) horizontal = FloatArray(horizSize)
        if (rgba.size < outSize) rgba = FloatArray(outSize)

        for (row in 0 until paddedH) {
            val y = origin.y + (row - radius) * step
            for (col in 0 until paddedW) {
                contour.rawSample(origin.x + (col - radius) * step, y, raw, (row * paddedW + col) * 3)
            }
        }
        for (row in 0 until paddedH) {
            for (col in 0 until width) {
                val center = (row * paddedW + col + radius) * 3
                var dist = raw[center] * weights[0]
                var nx = raw[center + 1] * weights[0]
                var ny = raw[center + 2] * weights[0]
                for (off in 1..radius) {
                    val l = center - off * 3
                    val r = center + off * 3
                    val w = weights[off]
                    dist += (raw[l] + raw[r]) * w
                    nx += (raw[l + 1] + raw[r + 1]) * w
                    ny += (raw[l + 2] + raw[r + 2]) * w
                }
                val out = (row * width + col) * 3
                horizontal[out] = dist
                horizontal[out + 1] = nx
                horizontal[out + 2] = ny
            }
        }
        for (row in 0 until height) {
            for (col in 0 until width) {
                val center = ((row + radius) * width + col) * 3
                var dist = horizontal[center] * weights[0]
                var nx = horizontal[center + 1] * weights[0]
                var ny = horizontal[center + 2] * weights[0]
                for (off in 1..radius) {
                    val up = center - off * width * 3
                    val dn = center + off * width * 3
                    val w = weights[off]
                    dist += (horizontal[up] + horizontal[dn]) * w
                    nx += (horizontal[up + 1] + horizontal[dn + 1]) * w
                    ny += (horizontal[up + 2] + horizontal[dn + 2]) * w
                }
                val len = sqrt(nx * nx + ny * ny)
                val out = (row * width + col) * 4
                rgba[out] = dist
                rgba[out + 1] = if (len > 0.000001f) nx / len else 0f
                rgba[out + 2] = if (len > 0.000001f) ny / len else 0f
                rgba[out + 3] = 1f
            }
        }
        active = true
        generation++
        return this
    }

    fun distance(x: Float, y: Float): Float {
        if (!active || width < 2 || height < 2) return 0f
        val fx = ((x - origin.x) / step).coerceIn(0f, (width - 1).toFloat())
        val fy = ((y - origin.y) / step).coerceIn(0f, (height - 1).toFloat())
        val col = fx.toInt().coerceAtMost(width - 2)
        val row = fy.toInt().coerceAtMost(height - 2)
        val tx = fx - col
        val ty = fy - row
        val idx = (row * width + col) * 4
        val a = rgba[idx]
        val b = rgba[idx + 4]
        val c = rgba[idx + width * 4]
        val d = rgba[idx + width * 4 + 4]
        return (a + (b - a) * tx) * (1f - ty) + (c + (d - c) * tx) * ty
    }
}

internal class RoundedMenuField(bounds: Rect, radii: Offset, private val normalMix: Float = 0.5f) {
    private val centerX = bounds.center.x
    private val centerY = bounds.center.y
    private val radiusX = radii.x.coerceAtLeast(0.01f)
    private val radiusY = radii.y.coerceAtLeast(0.01f)
    private val radius = min(radiusX, radiusY)
    private val inverseAxisX = radius / radiusX
    private val inverseAxisY = radius / radiusY
    private val halfWidth = bounds.width * 0.5f * inverseAxisX
    private val halfHeight = bounds.height * 0.5f * inverseAxisY
    private val expandedRadius = radius * CornerExpansion
    private val curvatureX = (2.8915570351735034f - 1.4457785175867517f * (halfWidth * 2f) / expandedRadius).coerceIn(0f, 1f)
    private val curvatureY = (2.8915570351735034f - 1.4457785175867517f * (halfHeight * 2f) / expandedRadius).coerceIn(0f, 1f)
    private val baseRadius = radius * (CornerExpansion - CornerAdjustment * max(curvatureX, curvatureY))
    private val circular = curvatureX == 1f && curvatureY == 1f
    val cornerAspect = max(radiusX, radiusY) / radius

    fun distance(x: Float, y: Float): Float {
        val qx = abs((x - centerX) * inverseAxisX) - halfWidth
        val qy = abs((y - centerY) * inverseAxisY) - halfHeight
        val circularX = qx + baseRadius
        val circularY = qy + baseRadius
        val interior = min(max(circularX, circularY), 0f)
        if (circular) {
            val dx = max(circularX, 0f)
            val dy = max(circularY, 0f)
            return interior + sqrt(dx * dx + dy * dy) - radius
        }
        val ux = (qx + expandedRadius) / expandedRadius
        val uy = (qy + expandedRadius) / expandedRadius
        val zx = max(ux, 0f)
        val zy = max(uy, 0f)
        val maximum = max(zx, zy)
        val t = if (maximum > 0f) min(zx, zy) / maximum else 0f
        val length = sqrt(zx * zx + zy * zy)
        val polynomial = ((((-0.9260540008544922f * t + 3.1560099124908447f) * t -
            3.6412200927734375f) * t + 1.268030047416687f) * t + 0.2685309946537018f) * t * t
        val continuous = length + 1f - 1f / (1f - polynomial * min(length, 1f))
        val ax = max(CornerExpansion * ux - CornerAdjustment, 0f)
        val ay = max(CornerExpansion * uy - CornerAdjustment, 0f)
        val correction = 0.3458344340324402f - continuous + 0.6541655659675598f * sqrt(ax * ax + ay * ay)
        val weight = ((if (zx < zy) 1f else -1f) * (t - 1f) + 0.5f).coerceIn(0f, 1f)
        val corner = continuous - 1f + correction * (curvatureX + (curvatureY - curvatureX) * weight)
        return interior + expandedRadius * corner
    }

    fun gradient(x: Float, y: Float): Offset {
        val localX = (x - centerX) * inverseAxisX
        val localY = (y - centerY) * inverseAxisY
        val qx = abs(localX) - halfWidth + baseRadius
        val qy = abs(localY) - halfHeight + baseRadius
        var nx = max(qx, 0f)
        var ny = max(qy, 0f)
        val cornerLength = sqrt(nx * nx + ny * ny)
        if (cornerLength > 0.000001f) {
            nx /= cornerLength
            ny /= cornerLength
        } else if (qx > qy) {
            nx = 1f; ny = 0f
        } else {
            nx = 0f; ny = 1f
        }
        if (localX < 0f) nx = -nx
        if (localY < 0f) ny = -ny
        var ovalX = localX
        var ovalY = localY * halfWidth / halfHeight.coerceAtLeast(0.000001f)
        val ovalLength = sqrt(ovalX * ovalX + ovalY * ovalY)
        if (ovalLength > 0.000001f) {
            ovalX /= ovalLength
            ovalY /= ovalLength
        } else {
            ovalX = nx; ovalY = ny
        }
        if (normalMix == 0.5f) {
            nx += ovalX; ny += ovalY
        } else {
            nx += (ovalX - nx) * normalMix
            ny += (ovalY - ny) * normalMix
        }
        val length = sqrt(nx * nx + ny * ny)
        if (length <= 0.000001f) return Offset.Zero
        return Offset(nx / length * inverseAxisX, ny / length * inverseAxisY)
    }

    private companion object {
        const val CornerExpansion = 1.5286649465560913f
        const val CornerAdjustment = 0.5286649465560913f
    }
}
