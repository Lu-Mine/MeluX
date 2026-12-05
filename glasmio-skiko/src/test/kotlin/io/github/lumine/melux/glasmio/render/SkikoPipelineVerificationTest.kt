/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.components.GlassSurface
import io.github.lumine.melux.glasmio.components.LiquidGlassSidebar
import io.github.lumine.melux.glasmio.components.LiquidMorphSurface
import io.github.lumine.melux.glasmio.components.defaultLiquidGlassStyle
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.governance.DesktopRenderGovernanceState
import io.github.lumine.melux.glasmio.governance.LocalDesktopRenderGovernance
import io.github.lumine.melux.glasmio.governance.RenderGovernanceConfig
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkikoPipelineVerificationTest {

    private fun rgbOf(argb: Int): Triple<Int, Int, Int> =
        Triple((argb ushr 16) and 0xFF, (argb ushr 8) and 0xFF, argb and 0xFF)

    private fun measureRegion(bmp: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int): Double {
        var minLum = 255.0
        var maxLum = 0.0
        for (y in y0 until y1 step 8) {
            for (x in x0 until x1) {
                val (r, g, b) = rgbOf(bmp.getColor(x, y))
                val lum = 0.2126 * r + 0.7152 * g + 0.0722 * b
                if (lum < minLum) minLum = lum
                if (lum > maxLum) maxLum = lum
            }
        }
        return maxLum - minLum
    }

    @Test
    fun fp16FieldTexturePreservesNegativeDistanceOnSrgbTaggedSurface() {
        val bytes = ByteArray(16)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(floatToHalfBits(-5.0f))
        buf.putShort(floatToHalfBits(0.5f))
        buf.putShort(floatToHalfBits(-0.5f))
        buf.putShort(floatToHalfBits(1.0f))

        val img = Image.makeRaster(
            ImageInfo(1, 1, ColorType.RGBA_F16, ColorAlphaType.UNPREMUL, colorSpace = null),
            bytes,
            8,
        )
        val sh = img.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR)
        val rt = SkikoRuntimeShader(
            """
            uniform shader f;
            half4 main(float2 p) {
                float4 v = float4(f.eval(float2(0.5, 0.5)));
                float rOut = v.r < -4.5 ? 1.0 : 0.0;
                float bOut = v.b < -0.45 ? 1.0 : 0.0;
                return half4(rOut, clamp(v.g, 0.0, 1.0), bOut, 1.0);
            }
            """.trimIndent(),
        )
        rt.setChildShader("f", sh)

        val surf = Surface.makeRaster(ImageInfo(4, 4, ColorType.N32, ColorAlphaType.PREMUL, ColorSpace.sRGB))
        surf.canvas.drawRect(SkiaRect.makeWH(4f, 4f), Paint().apply { shader = rt.makeShader() })
        val bmp = Bitmap().apply { allocN32Pixels(4, 4) }
        assertTrue(surf.makeImageSnapshot().readPixels(bmp, 0, 0))
        val (r, g, b) = rgbOf(bmp.getColor(2, 2))
        sh.close()
        img.close()
        assertEquals(255, r, "Negative FP16 SDF distance must not be clamped or gamma-encoded")
        assertTrue(g in 126..129, "Linear FP16 normal 0.5 must stay 128 on sRGB surface, got $g")
        assertEquals(255, b, "Negative FP16 normal -0.5 must not be clamped")
    }

    @Test
    fun endToEndComposeGlassSurfaceSidebarMorphAndControlLensRenderAndBlur() {
        val governance = DesktopRenderGovernanceState()
        val scene = ImageComposeScene(width = 800, height = 600, density = Density(1f)) {
            CompositionLocalProvider(LocalDesktopRenderGovernance provides governance) {
                GlasmioTheme(isDark = true) {
                    val backdrop = rememberLayerBackdrop()
                    Box(Modifier.fillMaxSize()) {
                        Canvas(Modifier.fillMaxSize().layerBackdrop(backdrop) { 1L }) {
                            drawRect(ComposeColor(0xFF0A0C12), Offset.Zero, size)
                            var x = 0f
                            var idx = 0
                            while (x < size.width) {
                                val c = when (idx % 3) {
                                    0 -> ComposeColor(0xFFFF2040)
                                    1 -> ComposeColor(0xFF1060FF)
                                    else -> ComposeColor.White
                                }
                                drawRect(c, Offset(x, 0f), Size(6f, size.height))
                                x += 6f
                                idx++
                            }
                        }

                        LiquidGlassSidebar(
                            backdrop = backdrop,
                            modifier = Modifier.offset { IntOffset(16, 16) }.size(180.dp, 560.dp),
                        ) {}

                        GlassSurface(
                            backdrop = backdrop,
                            shape = ContinuousRoundedRectangle(24.dp),
                            style = defaultLiquidGlassStyle(isDark = true, blurRadius = 12.dp),
                            modifier = Modifier.offset { IntOffset(240, 40) }.size(220.dp, 180.dp),
                        ) {}

                        GlassSurface(
                            backdrop = backdrop,
                            shape = ContinuousRoundedRectangle(24.dp),
                            style = defaultLiquidGlassStyle(isDark = true, clear = true, blurRadius = 6.dp),
                            modifier = Modifier.offset { IntOffset(500, 40) }.size(220.dp, 180.dp),
                        ) {}

                        LiquidMorphSurface(
                            backdrop = backdrop,
                            incomingRect = Rect(60f, 30f, 220f, 120f),
                            incomingCornerRadius = 20.dp,
                            outgoingRect = Rect(10f, 10f, 80f, 44f),
                            outgoingCornerRadius = 16.dp,
                            smoothing = 18.dp,
                            isDark = true,
                            modifier = Modifier.offset { IntOffset(240, 260) }.size(260.dp, 150.dp),
                        ) {}

                        Box(
                            modifier = Modifier
                                .offset { IntOffset(540, 280) }
                                .size(120.dp, 60.dp)
                                .controlLensBackdrop(
                                    backdrop = backdrop,
                                    shape = ContinuousRoundedRectangle(30.dp),
                                    lensStyle = ControlLensStyle.SegmentedIndicator,
                                    isDark = true,
                                ),
                        )
                    }
                }
            }
        }
        try {
            scene.render(1_000_000_000L)
            val img = scene.render(1_016_000_000L)
            val bmp = Bitmap().apply { allocN32Pixels(800, 600) }
            assertTrue(img.readPixels(bmp, 0, 0))

            val rawRange = measureRegion(bmp, 240, 500, 460, 580)
            val sidebarRange = measureRegion(bmp, 40, 80, 160, 480)
            val regularRange = measureRegion(bmp, 280, 80, 420, 180)
            val clearRange = measureRegion(bmp, 540, 80, 680, 180)
            val morphRange = measureRegion(bmp, 320, 310, 440, 360)
            val lensRange = measureRegion(bmp, 560, 295, 640, 325)

            assertTrue(rawRange > 150.0, "Raw backdrop should have high contrast ($rawRange)")
            assertTrue(sidebarRange < 20.0, "Sidebar interior should be smoothly frosted ($sidebarRange)")
            assertTrue(regularRange < 20.0, "Regular GlassSurface interior should be smoothly frosted ($regularRange)")
            assertTrue(clearRange < 50.0, "Clear GlassSurface interior should be frosted ($clearRange)")
            assertTrue(morphRange < 20.0, "LiquidMorphSurface interior should be smoothly frosted ($morphRange)")
            // ControlLens magnifies & refracts (unblurred), so it should show high-contrast refracted colors (not zeroed out)
            assertTrue(lensRange > 80.0, "ControlLens should render refracted backdrop pixels ($lensRange)")
        } finally {
            scene.close()
        }
    }

    @Test
    fun endToEndFallbackNonMipModeAlsoRendersAndBlurs() {
        val governance = DesktopRenderGovernanceState(
            RenderGovernanceConfig(mip13TapEnabled = false),
        )
        val scene = ImageComposeScene(width = 400, height = 300, density = Density(1f)) {
            CompositionLocalProvider(LocalDesktopRenderGovernance provides governance) {
                GlasmioTheme(isDark = false) {
                    val backdrop = rememberLayerBackdrop()
                    Box(Modifier.fillMaxSize()) {
                        Canvas(Modifier.fillMaxSize().layerBackdrop(backdrop) { 1L }) {
                            var x = 0f
                            var idx = 0
                            while (x < size.width) {
                                val c = if (idx % 2 == 0) ComposeColor.Red else ComposeColor.Blue
                                drawRect(c, Offset(x, 0f), Size(6f, size.height))
                                x += 6f
                                idx++
                            }
                        }
                        GlassSurface(
                            backdrop = backdrop,
                            shape = ContinuousRoundedRectangle(20.dp),
                            style = defaultLiquidGlassStyle(isDark = false, blurRadius = 12.dp)
                                .copy(dropShadowColor = ComposeColor.Transparent),
                            modifier = Modifier.offset { IntOffset(80, 60) }.size(240.dp, 160.dp),
                        ) {}
                    }
                }
            }
        }
        try {
            scene.render(1_000_000_000L)
            val img = scene.render(1_016_000_000L)
            val bmp = Bitmap().apply { allocN32Pixels(400, 300) }
            assertTrue(img.readPixels(bmp, 0, 0))
            val fallbackRange = measureRegion(bmp, 120, 90, 280, 190)
            assertTrue(fallbackRange < 20.0, "Fallback mode should blur red/blue stripes ($fallbackRange)")
        } finally {
            scene.close()
        }
    }
}
