/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lumine.melux.glasmio.components.GlassSurface
import io.github.lumine.melux.glasmio.components.LiquidGlassButton
import io.github.lumine.melux.glasmio.components.LiquidGlassSegmentedControl
import io.github.lumine.melux.glasmio.components.LiquidGlassSidebar
import io.github.lumine.melux.glasmio.components.LiquidGlassSlider
import io.github.lumine.melux.glasmio.components.LiquidGlassSwitch
import io.github.lumine.melux.glasmio.components.LiquidMorphSurface
import io.github.lumine.melux.glasmio.components.defaultLiquidGlassStyle
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.governance.DesktopRenderGovernanceState
import io.github.lumine.melux.glasmio.governance.LocalDesktopRenderGovernance
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class LiquidGlassVisualBenchmarkTest {

    @Test
    fun renderMaterialsShowcaseDarkAndLight() {
        val dumpDir = (System.getProperty("melux.dumpVisuals") ?: System.getenv("MELUX_DUMP_VISUALS"))
            ?.takeIf { it.isNotBlank() }?.let(::File)
        dumpDir?.mkdirs()

        for (isDark in listOf(true, false)) {
            val img = renderMaterialsCard(isDark = isDark)
            val bmp = Bitmap().apply { allocN32Pixels(img.width, img.height) }
            assertTrue(img.readPixels(bmp, 0, 0), "Should read rendered showcase pixels")

            val png = img.encodeToData(EncodedImageFormat.PNG)?.bytes
            assertTrue(png != null && png.isNotEmpty(), "Rendered PNG should not be empty")
            if (dumpDir != null) {
                val tag = if (isDark) "dark" else "light"
                File(dumpDir, "materials-$tag.png").writeBytes(png)
            }

            // Sanity-check prominent blue button carries dominant blue channel via navigationTintMatrix
            val promPx = bmp.getColor(1015, 556)
            val promR = (promPx ushr 16) and 0xFF
            val promB = promPx and 0xFF
            assertTrue(promB > promR + 50, "Prominent glass button should render lush blue tint (R=$promR, B=$promB)")
            img.close()
        }
    }

    private fun renderMaterialsCard(isDark: Boolean): org.jetbrains.skia.Image {
        val governance = DesktopRenderGovernanceState()
        val scene = ImageComposeScene(width = 1080, height = 960, density = Density(2f)) {
            CompositionLocalProvider(LocalDesktopRenderGovernance provides governance) {
                GlasmioTheme(isDark = isDark) {
                    val backdrop = rememberLayerBackdrop()
                    Box(Modifier.fillMaxSize()) {
                        RibbonBackdrop(
                            isDark = isDark,
                            modifier = Modifier.fillMaxSize().layerBackdrop(backdrop) { 1L },
                        )

                        Row(
                            modifier = Modifier.fillMaxSize().padding(18.dp),
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            LiquidGlassSidebar(
                                backdrop = backdrop,
                                modifier = Modifier.width(148.dp).fillMaxHeight(),
                            ) {
                                Text(
                                    "MeluX",
                                    color = GlasmioTheme.colors.content,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                )
                                Spacer(Modifier.height(14.dp))
                                listOf("首页", "搜索", "歌单", "设置").forEach { item ->
                                    Text(
                                        item,
                                        color = GlasmioTheme.colors.secondaryContent,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(vertical = 6.dp),
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                GlassSurface(
                                    backdrop = backdrop,
                                    shape = ContinuousRoundedRectangle(24.dp),
                                    style = defaultLiquidGlassStyle(isDark = isDark),
                                    modifier = Modifier.fillMaxWidth().height(106.dp),
                                ) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text(
                                            "Regular Large",
                                            color = GlasmioTheme.colors.content,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 18.sp,
                                        )
                                    }
                                }

                                GlassSurface(
                                    backdrop = backdrop,
                                    shape = ContinuousRoundedRectangle(24.dp),
                                    style = defaultLiquidGlassStyle(isDark = isDark, clear = true),
                                    modifier = Modifier.fillMaxWidth().height(106.dp),
                                ) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text(
                                            "Clear",
                                            color = GlasmioTheme.colors.content,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 18.sp,
                                        )
                                    }
                                }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    LiquidGlassButton(
                                        backdrop = backdrop,
                                        text = "Glass",
                                        onClick = {},
                                        modifier = Modifier.weight(1f),
                                    )
                                    LiquidGlassButton(
                                        backdrop = backdrop,
                                        text = "Glass Prominent",
                                        prominent = true,
                                        onClick = {},
                                        modifier = Modifier.weight(1f),
                                    )
                                }

                                LiquidGlassSegmentedControl(
                                    backdrop = backdrop,
                                    options = listOf("单曲", "专辑", "歌手", "歌单"),
                                    selectedIndex = 1,
                                    onSelect = {},
                                    modifier = Modifier.fillMaxWidth(),
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    LiquidGlassSwitch(
                                        backdrop = backdrop,
                                        checked = true,
                                        onCheckedChange = {},
                                    )
                                    LiquidGlassSlider(
                                        backdrop = backdrop,
                                        value = 0.52f,
                                        onValueChange = {},
                                        modifier = Modifier.weight(1f),
                                    )
                                }

                                LiquidMorphSurface(
                                    backdrop = backdrop,
                                    incomingRect = Rect(120f, 12f, 360f, 92f),
                                    incomingCornerRadius = 20.dp,
                                    outgoingRect = Rect(24f, 16f, 124f, 64f),
                                    outgoingCornerRadius = 18.dp,
                                    smoothing = 20.dp,
                                    isDark = isDark,
                                    modifier = Modifier.fillMaxWidth().height(54.dp),
                                ) {}
                            }
                        }
                    }
                }
            }
        }
        return try {
            scene.render(1_000_000_000L)
            scene.render(1_016_000_000L)
        } finally {
            scene.close()
        }
    }
}

@Composable
private fun RibbonBackdrop(isDark: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val bgColors = if (isDark) {
            listOf(Color(0xFF0A0B18), Color(0xFF1A1E3A), Color(0xFF0D0E16))
        } else {
            listOf(Color(0xFFE9E2D4), Color(0xFFD5C8B8), Color(0xFF8C7E74))
        }
        drawRect(Brush.linearGradient(bgColors, Offset.Zero, Offset(size.width, size.height)))

        val wavePalette = if (isDark) {
            listOf(Color(0xFF6B7CFF), Color(0xFFE6ECFF), Color(0xFF3E4588), Color(0xFFC490FF))
        } else {
            listOf(Color(0xFFFFFFFF), Color(0xFF2B221C), Color(0xFFDFB887), Color(0xFF473C35))
        }
        for (i in 0..8) {
            val yBase = size.height * (0.07f + i * 0.115f)
            val path = Path().apply {
                moveTo(-40f, yBase)
                cubicTo(
                    size.width * 0.28f, yBase - 120f + (i % 3) * 65f,
                    size.width * 0.68f, yBase + 130f - (i % 2) * 80f,
                    size.width + 40f, yBase - 40f,
                )
            }
            drawPath(
                path = path,
                color = wavePalette[i % wavePalette.size].copy(alpha = if (i % 2 == 0) 0.85f else 0.55f),
                style = Stroke(width = if (i % 2 == 0) 24f else 8f),
            )
        }

        val tileColors = listOf(Color(0xFFFF4D6D), Color(0xFF38B6FF), Color(0xFFFFB703), Color(0xFF8338EC))
        tileColors.forEachIndexed { idx, col ->
            drawRect(
                color = col.copy(alpha = 0.85f),
                topLeft = Offset(size.width * 0.14f + idx * 36f, size.height * (0.12f + idx * 0.20f)),
                size = Size(88f, 88f),
            )
        }
    }
}
