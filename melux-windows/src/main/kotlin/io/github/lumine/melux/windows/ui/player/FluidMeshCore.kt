package io.github.lumine.melux.windows.ui.player

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Pure SkSL fluid mesh fragment shader ported from upstream MeiloX ShaderSource.kt.
 * Evaluated across bicubic Hermite mesh UVs inside a fixed 360x200 offscreen Skia Surface.
 */
internal const val FLUID_MESH_SKSL = """
uniform shader albumTexture;
uniform float2 textureSize;
uniform float time;
// Precomputed once per frame: scale, contrast, saturation.
uniform float3 audioResponse;

float gradientNoise(float2 position) {
    return fract(52.9829189 * fract(dot(position, float2(0.06711056, 0.00583715))));
}

float2 rotate2d(float2 value, float angle) {
    float s = sin(angle);
    float c = cos(angle);
    return float2(c * value.x - s * value.y, s * value.x + c * value.y);
}

half4 main(float2 uv) {
    float dither = gradientNoise(uv * 1440.0) / 255.0 - 0.5 / 255.0;
    float2 centered = uv - float2(0.2);
    float2 rotated = rotate2d(centered, time * 2.0);
    float2 finalUV = rotated / audioResponse.x + float2(0.5);
    half4 result = albumTexture.eval(finalUV * textureSize);
    result.rgb = (result.rgb - half3(0.5)) * audioResponse.y + half3(0.5);
    float luminance = dot(result.rgb, half3(0.2126, 0.7152, 0.0722));
    result.rgb = mix(half3(luminance), result.rgb, audioResponse.z);
    result.rgb += half3(dither);
    float dist = distance(uv, float2(0.5));
    float vignette = 1.0 - smoothstep(0.3, 0.8, dist);
    result.rgb *= 0.6 + vignette * 0.4;
    result.rgb = clamp(result.rgb, half3(0.0), half3(1.0)) * result.a;
    return result;
}
"""

@Immutable
data class CoverPalette(
    val primary: Color,
    val secondary: Color,
    val accent: Color,
) {
    companion object {
        val Default = CoverPalette(
            primary = Color(0xFF1A2233),
            secondary = Color(0xFF121622),
            accent = Color(0xFF5B8CFF),
        )
    }
}

/**
 * Extracts dominant and accent colors from a Compose [ImageBitmap] without Android Palette APIs.
 */
fun extractCoverPalette(bitmap: ImageBitmap?): CoverPalette {
    if (bitmap == null || bitmap.width <= 0 || bitmap.height <= 0) return CoverPalette.Default
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    runCatching { bitmap.readPixels(pixels) }.onFailure { return CoverPalette.Default }

    val stepX = (w / 16).coerceAtLeast(1)
    val stepY = (h / 16).coerceAtLeast(1)
    var sumR = 0f
    var sumG = 0f
    var sumB = 0f
    var count = 0
    var bestAccent = CoverPalette.Default.accent
    var bestAccentScore = -1f
    var bestSecondary = CoverPalette.Default.secondary
    var bestSecondaryScore = -1f
    val hsl = FloatArray(3)

    var y = 0
    while (y < h) {
        var x = 0
        while (x < w) {
            val px = pixels[y * w + x]
            val a = (px ushr 24) and 0xFF
            if (a >= 128) {
                val r = ((px ushr 16) and 0xFF) / 255f
                val g = ((px ushr 8) and 0xFF) / 255f
                val b = (px and 0xFF) / 255f
                sumR += r; sumG += g; sumB += b; count++
                rgbToHsl(r, g, b, hsl)
                val sat = hsl[1]
                val lig = hsl[2]
                val accentScore = sat * (1f - abs(lig - 0.52f) * 1.4f)
                if (accentScore > bestAccentScore) {
                    bestAccentScore = accentScore
                    bestAccent = Color(r, g, b, 1f)
                }
                val darkScore = (1f - abs(lig - 0.24f) * 2f) + sat * 0.45f
                if (darkScore > bestSecondaryScore) {
                    bestSecondaryScore = darkScore
                    bestSecondary = Color(r, g, b, 1f)
                }
            }
            x += stepX
        }
        y += stepY
    }
    if (count == 0) return CoverPalette.Default
    val primary = Color(
        (sumR / count).coerceIn(0f, 1f),
        (sumG / count).coerceIn(0f, 1f),
        (sumB / count).coerceIn(0f, 1f),
        1f,
    )
    return CoverPalette(primary = primary, secondary = bestSecondary, accent = bestAccent)
}

internal data class FluidControlPoint(
    var x: Float,
    var y: Float,
    var ur: Float = 0f,
    var vr: Float = 0f,
    var up: Float = 1f,
    var vp: Float = 1f,
) {
    val uTangentX: Float get() = up * cos(ur)
    val uTangentY: Float get() = up * sin(ur)
    val vTangentX: Float get() = -vp * sin(vr)
    val vTangentY: Float get() = vp * cos(vr)
}

internal data class FluidControlPointConf(
    val cx: Int,
    val cy: Int,
    val x: Float,
    val y: Float,
    val ur: Float = 0f,
    val vr: Float = 0f,
    val up: Float = 1f,
    val vp: Float = 1f,
)

internal data class FluidControlPointPreset(
    val width: Int,
    val height: Int,
    val conf: List<FluidControlPointConf>,
)

/**
 * Pure Kotlin port of upstream MeiloX BHPMesh bicubic Hermite surface subdivision.
 */
internal class FluidBhpMesh(
    private var cpWidth: Int = 5,
    private var cpHeight: Int = 5,
    subdivision: Int = 20,
) {
    private val subdivisionLevel: Int = subdivision.coerceIn(4, 36)
    private var controlPoints: Array<Array<FluidControlPoint>> = createGrid(cpWidth, cpHeight)

    var positions: FloatArray = FloatArray(0)
        private set
    var textureCoordinates: FloatArray = FloatArray(0)
        private set
    var triangleIndices: ShortArray = ShortArray(0)
        private set

    fun configureFromPreset(preset: FluidControlPointPreset) {
        cpWidth = preset.width
        cpHeight = preset.height
        controlPoints = createGrid(cpWidth, cpHeight)
        val uPower = 2f / (preset.width - 1)
        val vPower = 2f / (preset.height - 1)
        for (c in preset.conf) {
            val cp = controlPoint(c.cx, c.cy)
            cp.x = c.x
            cp.y = c.y
            cp.ur = c.ur
            cp.vr = c.vr
            cp.up = uPower * c.up
            cp.vp = vPower * c.vp
        }
        rebuild()
    }

    private fun controlPoint(i: Int, j: Int): FluidControlPoint =
        controlPoints[j.coerceIn(0, cpHeight - 1)][i.coerceIn(0, cpWidth - 1)]

    private fun rebuild() {
        val n = subdivisionLevel
        val gridW = (cpWidth - 1) * n
        val gridH = (cpHeight - 1) * n
        val total = gridW * gridH
        val posArr = FloatArray(total * 2)
        val uvArr = FloatArray(total * 2)

        val subDivM1 = (n - 1).coerceAtLeast(1)
        val invTH = 1f / (subDivM1 * (cpWidth - 1))
        val invTW = 1f / (subDivM1 * (cpHeight - 1))

        val tempM = FloatArray(16)
        val mT = FloatArray(16)
        val mulTemp = FloatArray(16)
        val accX = FloatArray(16)
        val accY = FloatArray(16)
        val uPow = FloatArray(4)
        val vPow = FloatArray(4)
        val ux = FloatArray(4)
        val uy = FloatArray(4)

        for (patchY in 0 until (cpHeight - 1)) {
            for (patchX in 0 until (cpWidth - 1)) {
                val p00 = controlPoint(patchX, patchY)
                val p10 = controlPoint(patchX + 1, patchY)
                val p01 = controlPoint(patchX, patchY + 1)
                val p11 = controlPoint(patchX + 1, patchY + 1)

                fillCoeffs(p00, p01, p10, p11, isY = false, out = tempM)
                precomputeMatrix(tempM, mT, mulTemp, accX)
                fillCoeffs(p00, p01, p10, p11, isY = true, out = tempM)
                precomputeMatrix(tempM, mT, mulTemp, accY)

                val sX = patchX.toFloat() / (cpWidth - 1)
                val sY = patchY.toFloat() / (cpHeight - 1)

                for (u in 0 until n) {
                    val uNorm = if (n > 1) u.toFloat() / subDivM1 else 0f
                    val u2 = uNorm * uNorm
                    uPow[0] = u2 * uNorm; uPow[1] = u2; uPow[2] = uNorm; uPow[3] = 1f
                    transformVec4(ux, uPow, accX)
                    transformVec4(uy, uPow, accY)

                    val rowOffset = (patchY * n + u) * gridW + patchX * n
                    val uvV = (1f - sY - u * invTW).coerceIn(0f, 1f)

                    for (v in 0 until n) {
                        val vNorm = if (n > 1) v.toFloat() / subDivM1 else 0f
                        val v2 = vNorm * vNorm
                        vPow[0] = v2 * vNorm; vPow[1] = v2; vPow[2] = vNorm; vPow[3] = 1f
                        val outIdx = (rowOffset + v) * 2
                        posArr[outIdx] = dot4(vPow, ux)
                        posArr[outIdx + 1] = dot4(vPow, uy)
                        uvArr[outIdx] = (sX + v * invTH).coerceIn(0f, 1f)
                        uvArr[outIdx + 1] = uvV
                    }
                }
            }
        }

        val idxArr = ShortArray((gridW - 1) * (gridH - 1) * 6)
        var ii = 0
        for (j in 0 until (gridH - 1)) {
            for (i in 0 until (gridW - 1)) {
                val tl = (j * gridW + i).toShort()
                val tr = (j * gridW + i + 1).toShort()
                val bl = ((j + 1) * gridW + i).toShort()
                val br = ((j + 1) * gridW + i + 1).toShort()
                idxArr[ii++] = tl; idxArr[ii++] = tr; idxArr[ii++] = bl
                idxArr[ii++] = tr; idxArr[ii++] = br; idxArr[ii++] = bl
            }
        }

        positions = posArr
        textureCoordinates = uvArr
        triangleIndices = idxArr
    }

    private companion object {
        val H = floatArrayOf(
            2f, -2f, 1f, 1f,
            -3f, 3f, -2f, -1f,
            0f, 0f, 1f, 0f,
            1f, 0f, 0f, 0f,
        )
        val H_T = FloatArray(16).also { out ->
            for (i in 0 until 4) for (j in 0 until 4) out[i * 4 + j] = H[j * 4 + i]
        }

        fun createGrid(w: Int, h: Int): Array<Array<FluidControlPoint>> = Array(h) { row ->
            Array(w) { col ->
                val bx = if (w == 1) 0f else col.toFloat() / (w - 1) * 2f - 1f
                val by = if (h == 1) 0f else row.toFloat() / (h - 1) * 2f - 1f
                FluidControlPoint(bx, by)
            }
        }

        fun fillCoeffs(
            p00: FluidControlPoint, p01: FluidControlPoint,
            p10: FluidControlPoint, p11: FluidControlPoint,
            isY: Boolean, out: FloatArray,
        ) {
            if (!isY) {
                out[0] = p00.x; out[1] = p01.x; out[4] = p10.x; out[5] = p11.x
                out[2] = p00.vTangentX; out[3] = p01.vTangentX
                out[6] = p10.vTangentX; out[7] = p11.vTangentX
                out[8] = p00.uTangentX; out[9] = p01.uTangentX
                out[12] = p10.uTangentX; out[13] = p11.uTangentX
            } else {
                out[0] = p00.y; out[1] = p01.y; out[4] = p10.y; out[5] = p11.y
                out[2] = p00.vTangentY; out[3] = p01.vTangentY
                out[6] = p10.vTangentY; out[7] = p11.vTangentY
                out[8] = p00.uTangentY; out[9] = p01.uTangentY
                out[12] = p10.uTangentY; out[13] = p11.uTangentY
            }
            out[10] = 0f; out[11] = 0f; out[14] = 0f; out[15] = 0f
        }

        fun precomputeMatrix(m: FloatArray, mT: FloatArray, temp: FloatArray, out: FloatArray) {
            for (i in 0 until 4) for (j in 0 until 4) mT[i * 4 + j] = m[j * 4 + i]
            mat4Mul(temp, mT, H)
            mat4Mul(out, H_T, temp)
        }

        fun mat4Mul(out: FloatArray, a: FloatArray, b: FloatArray) {
            for (i in 0 until 4) {
                for (j in 0 until 4) {
                    var sum = 0f
                    for (k in 0 until 4) sum += a[i + k * 4] * b[k + j * 4]
                    out[i + j * 4] = sum
                }
            }
        }

        fun transformVec4(out: FloatArray, a: FloatArray, m: FloatArray) {
            for (i in 0 until 4) {
                out[i] = a[0] * m[i] + a[1] * m[4 + i] + a[2] * m[8 + i] + a[3] * m[12 + i]
            }
        }

        fun dot4(a: FloatArray, b: FloatArray): Float =
            a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3]
    }
}

/**
 * Pure Kotlin + Skia port of upstream AlbumTextureProcessor:
 * 32x32 downsample, AMLL vibrancy/contrast curve with vivid-red headroom protection,
 * and 4-pass float stack blur.
 */
internal object SkiaAlbumTextureProcessor {
    private const val SIZE = 32
    private const val MAX_RED_SATURATION = 0.6f
    private const val MAX_RED_LUMINANCE = 0.16f

    fun processImageBitmap(bitmap: ImageBitmap?): Image {
        val pixels = if (bitmap == null || bitmap.width <= 0 || bitmap.height <= 0) {
            defaultAmbientPixels()
        } else {
            downsampleTo32(bitmap)
        }
        return processPixels(pixels)
    }

    fun processSolidColor(color: Color): Image {
        val r = (color.red * 255f).toInt().coerceIn(0, 255)
        val g = (color.green * 255f).toInt().coerceIn(0, 255)
        val b = (color.blue * 255f).toInt().coerceIn(0, 255)
        val argb = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        return processPixels(IntArray(SIZE * SIZE) { argb })
    }

    private fun defaultAmbientPixels(): IntArray {
        val out = IntArray(SIZE * SIZE)
        for (y in 0 until SIZE) {
            for (x in 0 until SIZE) {
                val fx = x.toFloat() / (SIZE - 1)
                val fy = y.toFloat() / (SIZE - 1)
                val r = (24f + fx * 38f + (1f - fy) * 18f).toInt().coerceIn(0, 255)
                val g = (30f + fy * 42f + fx * 24f).toInt().coerceIn(0, 255)
                val b = (56f + (1f - fx) * 58f + fy * 30f).toInt().coerceIn(0, 255)
                out[y * SIZE + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }

    private fun downsampleTo32(bitmap: ImageBitmap): IntArray {
        val srcW = bitmap.width
        val srcH = bitmap.height
        val src = IntArray(srcW * srcH)
        runCatching { bitmap.readPixels(src) }.onFailure { return defaultAmbientPixels() }
        val dst = IntArray(SIZE * SIZE)
        for (y in 0 until SIZE) {
            val sy = ((y + 0.5f) * srcH / SIZE).toInt().coerceIn(0, srcH - 1)
            for (x in 0 until SIZE) {
                val sx = ((x + 0.5f) * srcW / SIZE).toInt().coerceIn(0, srcW - 1)
                dst[y * SIZE + x] = src[sy * srcW + sx]
            }
        }
        return dst
    }

    private fun processPixels(pixels: IntArray): Image {
        val hsl = FloatArray(3)
        for (i in pixels.indices) {
            val source = pixels[i]
            val original = applyCurve(source, saturation = 3f)
            rgbToHsl(
                ((source ushr 16) and 0xFF) / 255f,
                ((source ushr 8) and 0xFF) / 255f,
                (source and 0xFF) / 255f,
                hsl,
            )
            val strength = redCorrectionStrength(hsl[0], hsl[1])
            if (strength <= 0f) {
                pixels[i] = original
                continue
            }
            val softSource = applyCurve(source, saturation = 1.25f)
            rgbToHsl(
                ((softSource ushr 16) and 0xFF) / 255f,
                ((softSource ushr 8) and 0xFF) / 255f,
                (softSource and 0xFF) / 255f,
                hsl,
            )
            hsl[1] = hsl[1].coerceAtMost(MAX_RED_SATURATION)
            val softened = hslToArgb(255, hsl[0], hsl[1], hsl[2])
            var scale = 1f
            if (relativeLuminance(softened) > MAX_RED_LUMINANCE) {
                var lo = 0f
                var hi = 1f
                repeat(10) {
                    val mid = (lo + hi) * 0.5f
                    val cand = packArgb(
                        255,
                        (((softened ushr 16) and 0xFF) * mid).toInt(),
                        (((softened ushr 8) and 0xFF) * mid).toInt(),
                        ((softened and 0xFF) * mid).toInt(),
                    )
                    if (relativeLuminance(cand) <= MAX_RED_LUMINANCE) lo = mid else hi = mid
                }
                scale = lo
            }
            val or = (original ushr 16) and 0xFF
            val og = (original ushr 8) and 0xFF
            val ob = original and 0xFF
            val sr = ((softened ushr 16) and 0xFF) * scale
            val sg = ((softened ushr 8) and 0xFF) * scale
            val sb = (softened and 0xFF) * scale
            pixels[i] = packArgb(
                (source ushr 24) and 0xFF,
                (or + (sr - or) * strength).toInt(),
                (og + (sg - og) * strength).toInt(),
                (ob + (sb - ob) * strength).toInt(),
            )
        }

        var blurred = pixels
        repeat(4) { blurred = stackBlur32(blurred, radius = 2) }

        val bytes = ByteArray(SIZE * SIZE * 4)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (argb in blurred) {
            val a = (argb ushr 24) and 0xFF
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            // RGBA_8888 little-endian byte order: R, G, B, A
            buf.put(r.toByte())
            buf.put(g.toByte())
            buf.put(b.toByte())
            buf.put(a.toByte())
        }
        return Image.makeRaster(
            ImageInfo(SIZE, SIZE, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL),
            bytes,
            SIZE * 4,
        )
    }

    private fun applyCurve(argb: Int, saturation: Float): Int {
        var r = (((argb ushr 16) and 0xFF) - 128f) * 0.4f + 128f
        var g = (((argb ushr 8) and 0xFF) - 128f) * 0.4f + 128f
        var b = ((argb and 0xFF) - 128f) * 0.4f + 128f
        val gray = r * 0.3f + g * 0.59f + b * 0.11f
        r = ((gray * (1f - saturation) + r * saturation - 128f) * 1.7f + 128f) * 0.75f
        g = ((gray * (1f - saturation) + g * saturation - 128f) * 1.7f + 128f) * 0.75f
        b = ((gray * (1f - saturation) + b * saturation - 128f) * 1.7f + 128f) * 0.75f
        return packArgb((argb ushr 24) and 0xFF, r.toInt(), g.toInt(), b.toInt())
    }

    private fun stackBlur32(src: IntArray, radius: Int): IntArray {
        val window = radius * 2 + 1
        val inv = 1f / window
        val hR = FloatArray(SIZE * SIZE)
        val hG = FloatArray(SIZE * SIZE)
        val hB = FloatArray(SIZE * SIZE)
        val hA = FloatArray(SIZE * SIZE)

        for (y in 0 until SIZE) {
            for (x in 0 until SIZE) {
                var rr = 0f; var gg = 0f; var bb = 0f; var aa = 0f
                for (kx in -radius..radius) {
                    val sx = (x + kx).coerceIn(0, SIZE - 1)
                    val p = src[y * SIZE + sx]
                    rr += ((p ushr 16) and 0xFF)
                    gg += ((p ushr 8) and 0xFF)
                    bb += (p and 0xFF)
                    aa += ((p ushr 24) and 0xFF)
                }
                val idx = y * SIZE + x
                hR[idx] = rr * inv; hG[idx] = gg * inv; hB[idx] = bb * inv; hA[idx] = aa * inv
            }
        }
        val dst = IntArray(SIZE * SIZE)
        for (x in 0 until SIZE) {
            for (y in 0 until SIZE) {
                var rr = 0f; var gg = 0f; var bb = 0f; var aa = 0f
                for (ky in -radius..radius) {
                    val sy = (y + ky).coerceIn(0, SIZE - 1)
                    val idx = sy * SIZE + x
                    rr += hR[idx]; gg += hG[idx]; bb += hB[idx]; aa += hA[idx]
                }
                dst[y * SIZE + x] = packArgb(
                    (aa * inv + 0.5f).toInt(),
                    (rr * inv + 0.5f).toInt(),
                    (gg * inv + 0.5f).toInt(),
                    (bb * inv + 0.5f).toInt(),
                )
            }
        }
        return dst
    }

    private fun redCorrectionStrength(hue: Float, sat: Float): Float {
        val hueWeight = when {
            hue <= 10f || hue >= 320f -> 1f
            hue < 25f -> smoothStep((25f - hue) / 15f)
            hue > 300f -> smoothStep((hue - 300f) / 20f)
            else -> 0f
        }
        return hueWeight * smoothStep((sat - 0.35f) / 0.3f)
    }

    private fun smoothStep(v: Float): Float {
        val t = v.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

internal fun selectFluidPreset(seed: Int): FluidControlPointPreset {
    val random = Random(seed)
    return if (random.nextFloat() < 0.78f) {
        FluidMeshPresets[random.nextInt(FluidMeshPresets.size)]
    } else {
        generateFluidControlPoints(random)
    }
}

private const val D2R = PI.toFloat() / 180f

private fun cp(
    cx: Int, cy: Int, x: Float, y: Float,
    ur: Float = 0f, vr: Float = 0f, up: Float = 1f, vp: Float = 1f,
) = FluidControlPointConf(cx, cy, x, y, ur, vr, up, vp)

private val FluidMeshPresets: List<FluidControlPointPreset> = listOf(
    FluidControlPointPreset(
        4, 4,
        listOf(
            cp(0, 0, -1f, -1f), cp(1, 0, -0.333f, -1f), cp(2, 0, 0.333f, -1f), cp(3, 0, 1f, -1f),
            cp(0, 1, -1f, -0.045f), cp(1, 1, -0.241f, -0.225f), cp(2, 1, 0.335f, -0.005f),
            cp(3, 1, 0.999f, -0.338f, 8f * D2R, 0f, 0.566f, 1.792f),
            cp(0, 2, -1f, 0.333f), cp(1, 2, -0.343f, 0f), cp(2, 2, 0.332f, 0.198f), cp(3, 2, 1f, 0.077f),
            cp(0, 3, -1f, 1f), cp(1, 3, -0.333f, 1f), cp(2, 3, 0.333f, 1f), cp(3, 3, 1f, 1f),
        ),
    ),
    FluidControlPointPreset(
        4, 4,
        listOf(
            cp(0, 0, -1f, -1f, 0f, 0f, 1f, 2.075f), cp(1, 0, -0.333f, -1f), cp(2, 0, 0.333f, -1f), cp(3, 0, 1f, -1f),
            cp(0, 1, -1f, -0.455f), cp(1, 1, -0.333f, -0.333f),
            cp(2, 1, 0.089f, -0.603f, -32f * D2R, 45f * D2R, 1f, 1f), cp(3, 1, 1f, -0.333f),
            cp(0, 2, -1f, -0.074f, 1f * D2R, 0f, 1f, 0.094f),
            cp(1, 2, -0.272f, 0.098f, 25f * D2R, -18f * D2R, 1.321f, 0f),
            cp(2, 2, 0.199f, 0.431f, 48f * D2R, -40f * D2R, 0.755f, 0.975f),
            cp(3, 2, 1f, 0.333f, -37f * D2R, 0f, 1f, 1f),
            cp(0, 3, -1f, 1f), cp(1, 3, -0.333f, 1f),
            cp(2, 3, 0.513f, 1f, -20f * D2R, -18f * D2R, 0f, 1.604f), cp(3, 3, 1f, 1f),
        ),
    ),
    FluidControlPointPreset(
        5, 5,
        listOf(
            cp(0, 0, -1f, -1f), cp(1, 0, -0.5f, -1f), cp(2, 0, 0f, -1f), cp(3, 0, 0.5f, -1f), cp(4, 0, 1f, -1f),
            cp(0, 1, -1f, -0.5f), cp(1, 1, -0.5f, -0.5f), cp(2, 1, -0.005f, -0.613f), cp(3, 1, 0.588f, -0.399f), cp(4, 1, 1f, -0.5f),
            cp(0, 2, -1f, 0f), cp(1, 2, -0.421f, -0.119f),
            cp(2, 2, -0.102f, -0.024f, 0f, -47f * D2R, 0.629f, 0.849f),
            cp(3, 2, 0.403f, -0.063f), cp(4, 2, 1f, 0f),
            cp(0, 3, -1f, 0.5f),
            cp(1, 3, 0.068f, 0.521f, -31f * D2R, -45f * D2R, 1f, 1f),
            cp(2, 3, 0.214f, 0.293f, 6f * D2R, -56f * D2R, 0.566f, 1.321f),
            cp(3, 3, 0.5f, 0.5f), cp(4, 3, 1f, 0.5f),
            cp(0, 4, -1f, 1f), cp(1, 4, -0.314f, 1f), cp(2, 4, 0.262f, 1f), cp(3, 4, 0.5f, 1f), cp(4, 4, 1f, 1f),
        ),
    ),
)

private fun generateFluidControlPoints(random: Random, w: Int = 5, h: Int = 5): FluidControlPointPreset {
    val dx = 2f / (w - 1)
    val dy = 2f / (h - 1)
    val variation = 0.4f + random.nextFloat() * 0.2f
    val list = ArrayList<FluidControlPointConf>(w * h)
    for (j in 0 until h) {
        for (i in 0 until w) {
            val bx = i.toFloat() / (w - 1) * 2f - 1f
            val by = j.toFloat() / (h - 1) * 2f - 1f
            val border = i == 0 || i == w - 1 || j == 0 || j == h - 1
            val x = if (border) bx else bx + (random.nextFloat() * 2f - 1f) * variation * dx
            val y = if (border) by else by + (random.nextFloat() * 2f - 1f) * variation * dy
            val ur = if (border) 0f else (random.nextFloat() * 120f - 60f) * D2R
            val vr = if (border) 0f else (random.nextFloat() * 120f - 60f) * D2R
            val up = if (border) 1f else 0.8f + random.nextFloat() * 0.4f
            val vp = if (border) 1f else 0.8f + random.nextFloat() * 0.4f
            list.add(FluidControlPointConf(i, j, x, y, ur, vr, up, vp))
        }
    }
    return FluidControlPointPreset(w, h, list)
}

private fun packArgb(a: Int, r: Int, g: Int, b: Int): Int =
    (a.coerceIn(0, 255) shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

private fun rgbToHsl(r: Float, g: Float, b: Float, out: FloatArray) {
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val d = maxC - minC
    val l = (maxC + minC) * 0.5f
    val s = if (d == 0f) 0f else d / (1f - abs(2f * l - 1f)).coerceAtLeast(0.0001f)
    val h = when {
        d == 0f -> 0f
        maxC == r -> 60f * (((g - b) / d) % 6f)
        maxC == g -> 60f * ((b - r) / d + 2f)
        else -> 60f * ((r - g) / d + 4f)
    }
    out[0] = (h + 360f) % 360f
    out[1] = s.coerceIn(0f, 1f)
    out[2] = l.coerceIn(0f, 1f)
}

private fun hslToArgb(a: Int, h: Float, s: Float, l: Float): Int {
    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = l - c * 0.5f
    val (r1, g1, b1) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return packArgb(a, ((r1 + m) * 255f).toInt(), ((g1 + m) * 255f).toInt(), ((b1 + m) * 255f).toInt())
}

private fun relativeLuminance(argb: Int): Float {
    fun linear(channel: Int): Float {
        val c = channel / 255f
        return if (c <= 0.03928f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }
    return 0.2126f * linear((argb ushr 16) and 0xFF) +
        0.7152f * linear((argb ushr 8) and 0xFF) +
        0.0722f * linear(argb and 0xFF)
}
