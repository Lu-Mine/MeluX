/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.jetbrains.skia.RuntimeEffect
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
}
