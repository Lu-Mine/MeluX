/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.supercircleCornerSdf
import org.jetbrains.skia.Color
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SkikoShaderAndFieldTest {

    @Test
    fun allPortedSkslShadersCompileCleanly() {
        val shaders = mapOf(
            "NativeMip13TapDownsampleShader" to NativeMip13TapDownsampleShader,
            "NativeAtlasLiquidGlassShader" to NativeAtlasLiquidGlassShader,
            "GlassRefractionShader" to GlassRefractionShader,
            "VibrancyShader" to VibrancyShader,
            "NavigationShadowLiftShader" to NavigationShadowLiftShader,
            "NativeCasdfHighlightShader" to NativeCasdfHighlightShader,
            "NativeInnerShadowShader" to NativeInnerShadowShader,
            "SidebarExtensionBlurShader" to SidebarExtensionBlurShader,
            "SidebarFaceShader" to SidebarFaceShader,
            "NativeControlLensShader" to NativeControlLensShader,
            "LiquidMenuMorphGlassShader" to LiquidMenuMorphGlassShader,
        )

        shaders.forEach { (name, source) ->
            val effect = RuntimeEffect.makeForShader(source)
            assertNotNull(effect, "Shader $name failed to compile")
            effect.close()
        }
    }

    @Test
    fun fp16HalfFloatEncodingPreservesSignedValues() {
        assertEquals(0x0000.toShort(), floatToHalfBits(0.0f))
        assertEquals(0x3C00.toShort(), floatToHalfBits(1.0f))
        assertEquals(0xBC00.toShort(), floatToHalfBits(-1.0f))
        assertEquals(0x4000.toShort(), floatToHalfBits(2.0f))
        assertEquals(0xC000.toShort(), floatToHalfBits(-2.0f))
        assertEquals(0x3800.toShort(), floatToHalfBits(0.5f))
    }

    @Test
    fun liquidMenuContourBuildsAndUploadsFp16SkiaTexture() {
        val contour = LiquidMenuContour(
            incoming = Rect(40f, 80f, 260f, 260f),
            incomingRadii = Offset(22f, 22f),
            outgoing = Rect(40f, 20f, 150f, 64f),
            outgoingRadii = Offset(22f, 22f),
            smoothing = 22f,
        )
        val field = contour.sampledField()
        assertNotNull(field, "Gaussian SDF field should be generated when smoothing > 0")
        assertTrue(field.width >= 4 && field.height >= 4)

        val texture = SkikoLiquidMenuFieldTexture()
        try {
            texture.update(field)
            assertNotNull(texture.inputShader, "Skia RGBA_F16 shader should be created")
            // Bind to the real LiquidMenuMorphGlassShader to verify SkSL child compatibility
            val morphShader = SkikoRuntimeShader(LiquidMenuMorphGlassShader)
            bindLiquidMenuField(morphShader, texture)
        } finally {
            texture.close()
        }
    }

    @Test
    fun mip13TapMultiInputDagProducesBlurredPixelsUnderTightClip() {
        val w = 200
        val h = 200
        // High-contrast red/blue split base image
        val baseSurface = Surface.makeRasterN32Premul(w, h)
        val p = Paint()
        p.color = Color.makeARGB(255, 255, 20, 40)
        baseSurface.canvas.drawRect(SkiaRect.makeXYWH(0f, 0f, 100f, 200f), p)
        p.color = Color.makeARGB(255, 20, 80, 255)
        baseSurface.canvas.drawRect(SkiaRect.makeXYWH(100f, 0f, 100f, 200f), p)
        val baseImg = baseSurface.makeImageSnapshot()

        val cache = SkikoRuntimeShaderCacheImpl()
        val mipInputs = buildSkiko13TapMipInputs(cache, androidx.compose.ui.unit.IntSize(w, h))
        val glassShader = SkikoRuntimeShader(NativeAtlasLiquidGlassShader)
        glassShader.setFloatUniform("nativeAtlasBaseSize", w.toFloat(), h.toFloat())
        glassShader.setFloatUniform("nativeAtlasLastLevel", 5f)
        glassShader.setFloatUniform("size", 120f, 120f)
        glassShader.setFloatUniform("cornerRadii", floatArrayOf(24f, 24f, 24f, 24f))
        glassShader.setFloatUniform("captureOrigin", 40f, 40f)
        glassShader.setFloatUniform("pointScale", 1f)
        glassShader.setFloatUniform("nativeAtlasRadii", 14f, 22f)
        glassShader.setFloatUniform("nativeAtlasBlurParameters", -22f, 1f, 0.72f)
        glassShader.setFloatUniform("nativeAtlasLensParameters", 0.05f, -12f, 0.1f, 6f)
        glassShader.setFloatUniform("nativeAtlasFillWeights", 0f, 0.9f, 0.5f)
        glassShader.setFloatUniform("nativeAtlasOuterOpacity", 0.6f)
        glassShader.setFloatUniform("chromaticEnabled", 0f)
        val lightFace = NativeGlassFaceRecipe.regular(isDark = false, largeSurface = true)
        glassShader.setFloatUniform("faceCurve", lightFace.saturation, lightFace.black, lightFace.white, lightFace.luminanceRollOff)
        glassShader.setColorUniform("faceFill", lightFace.faceFill)
        glassShader.setColorUniform("surfaceTint", androidx.compose.ui.graphics.Color.Transparent)
        glassShader.setFloatUniform("hasProminentTint", 0f)
        glassShader.setFloatUniform("tintRow0", 1f, 0f, 0f, 0f)
        glassShader.setFloatUniform("tintRow1", 0f, 1f, 0f, 0f)
        glassShader.setFloatUniform("tintRow2", 0f, 0f, 1f, 0f)
        glassShader.setFloatUniform("clearFraction", 0f)
        glassShader.setFloatUniform("edgeAlpha", 1f)
        glassShader.setFloatUniform("keyThreshold", navigationGlassKeyThreshold(isDark = false, clearFraction = 0f))
        glassShader.setFloatUniform("topHighlight", 1f, 0f)
        glassShader.setFloatUniform("shadowParams", 0f, 0f, 8f, 0.30f)
        NativeVibrantColorMatrix.RegularHighlight.configure(glassShader)

        val filter = skikoMultiInputRuntimeShaderFilter(glassShader, NativeMipChildNames, mipInputs)

        // Draw under a tight clip (simulating Compose clipPath around the card!)
        val outSurface = Surface.makeRasterN32Premul(w, h)
        outSurface.canvas.save()
        outSurface.canvas.clipRect(SkiaRect.makeXYWH(40f, 40f, 120f, 120f))
        val glassPaint = Paint().apply { imageFilter = filter }
        outSurface.canvas.saveLayer(SkiaRect.makeWH(w.toFloat(), h.toFloat()), glassPaint)
        outSurface.canvas.drawImage(baseImg, 0f, 0f)
        outSurface.canvas.restore()
        outSurface.canvas.restore()

        val outBmp = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(w, h) }
        assertTrue(outSurface.makeImageSnapshot().readPixels(outBmp, 0, 0))
        // Check a pixel 12px left of the red/blue boundary (x=88, y=100): with 14px mip blur, blue MUST bleed strongly across!
        val nearBoundaryPx = outBmp.getColor(88, 100)
        val outR = (nearBoundaryPx ushr 16) and 0xFF
        val outG = (nearBoundaryPx ushr 8) and 0xFF
        val outB = nearBoundaryPx and 0xFF
        assertTrue(outR > 160 && outG > 110 && outB > 130, "13-tap Mip DAG should frost & blend red+blue with Light face lift, got RGB=($outR,$outG,$outB)")
    }

    @Test
    fun continuousRoundedRectangleOutlineMatchesSupercircleSdf() {
        val density = Density(2f)
        val cases = listOf(
            Triple(Size(220f, 80f), 20.dp, "pill-like button"),
            Triple(Size(400f, 220f), 24.dp, "regular large card"),
            Triple(Size(300f, 640f), 26.dp, "sidebar panel"),
        )
        for ((size, radiusDp, label) in cases) {
            val shape = ContinuousRoundedRectangle(radiusDp)
            val outline = shape.createOutline(size, LayoutDirection.Ltr, density)
            assertTrue(outline is Outline.Generic, "$label should produce generic continuous path")
            val bounds = outline.path.getBounds()
            assertTrue(kotlin.math.abs(bounds.left) < 0.2f && kotlin.math.abs(bounds.top) < 0.2f, "$label bounds origin mismatch: $bounds")
            assertTrue(kotlin.math.abs(bounds.right - size.width) < 0.2f && kotlin.math.abs(bounds.bottom - size.height) < 0.2f, "$label bounds size mismatch: $bounds")
            val rPx = with(density) { radiusDp.toPx() }.coerceAtMost(size.minDimension * 0.5f).toDouble()
            // Exact center of box must be deeply inside SDF, corner tip (w/2, h/2) strictly outside
            assertTrue(supercircleCornerSdf(0.0, 0.0, size.width * 0.5, size.height * 0.5, rPx) < -10.0)
            assertTrue(supercircleCornerSdf(size.width * 0.5, size.height * 0.5, size.width * 0.5, size.height * 0.5, rPx) > 1.0)
        }
    }
}
