/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Leaf-isolated FPS / redraw / static-cache / recomposition telemetry HUD.
 * Reads @Volatile counters on a 4Hz timer inside this leaf composable so parent
 * containers suffer zero recompositions.
 */

package io.github.lumine.melux.poc

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.components.GlassSurface
import io.github.lumine.melux.glasmio.components.defaultLiquidGlassStyle
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.LocalMeluXTextRoles
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.glasmio.governance.DesktopWindowState
import io.github.lumine.melux.glasmio.governance.LocalDesktopRenderGovernance
import io.github.lumine.melux.glasmio.render.LayerBackdrop
import io.github.lumine.melux.glasmio.render.SkikoRuntimeEffectCache
import kotlinx.coroutines.delay

@Composable
fun PerformanceHud(
    backdrop: LayerBackdrop,
    viewportLabel: String,
    modifier: Modifier = Modifier,
) {
    val governance = LocalDesktopRenderGovernance.current
    val colors = GlasmioTheme.colors
    val mono = LocalMeluXTextRoles.current.monoSmall

    // Leaf-local 4Hz refresh ticker (zero impact on surrounding containers)
    var hudTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(250L)
            hudTick++
        }
    }

    // Consume hudTick inside leaf only
    val telemetry = governance.telemetry
    val fps = if (hudTick >= 0) telemetry.currentFps else 0f
    val frameMs = telemetry.frameTimeMs
    val resamplesSec = telemetry.resamplesPerSecond
    val hitPct = (telemetry.cacheHitRatio * 100f).coerceIn(0f, 100f)
    val totalResamples = telemetry.totalResamples()
    val totalHits = telemetry.totalCacheHits()
    val containerRecompositions = telemetry.totalContainerRecompositions()
    val compiledShaders = SkikoRuntimeEffectCache.compiledCount()

    val (stateLabel, stateDotColor) = when {
        governance.isSleeping -> "Minimized · Sleep (0 Hz)" to Color(0xFF8E8E93)
        governance.isThrottled -> "Unfocused · ${governance.config.unfocusedTargetFps} Hz" to Color(0xFFFF9F0A)
        governance.windowState == DesktopWindowState.Focused -> "Focused · Live" to Color(0xFF30D158)
        else -> "${governance.windowState.name} · Full" to Color(0xFF0A84FF)
    }

    GlassSurface(
        backdrop = backdrop,
        shape = ContinuousRoundedRectangle(20.dp),
        style = defaultLiquidGlassStyle(
            isDark = colors.isDark,
            blurRadius = 14.dp,
            refractionHeight = 16.dp,
            refractionAmount = 10.dp,
        ),
        modifier = modifier.width(276.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = MeluXIconResolver.resolve("speedometer"),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Skiko Render HUD",
                    style = GlasmioTheme.typography.labelLarge,
                    color = colors.content,
                )
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(stateDotColor),
                )
            }

            Text(
                text = "$stateLabel  |  $viewportLabel",
                style = mono,
                color = colors.secondaryContent,
            )

            Spacer(Modifier.height(2.dp))

            HudMetricRow("FPS / Frame", "${"%.1f".format(fps)} fps  (${"%.2f".format(frameMs)} ms)", colors.content, colors.secondaryContent, mono)
            HudMetricRow("Mip Resamples/s", "${"%.1f".format(resamplesSec)} /s  (total $totalResamples)", colors.content, colors.secondaryContent, mono)
            HudMetricRow(
                "Static Cache",
                if (governance.config.staticFrameCacheEnabled) "${"%.0f".format(hitPct)}% hit ($totalHits)" else "DISABLED",
                if (governance.config.staticFrameCacheEnabled) Color(0xFF30D158) else Color(0xFFFF9F0A),
                colors.secondaryContent,
                mono,
            )
            HudMetricRow("SkSL Compiled", "$compiledShaders pipelines", colors.content, colors.secondaryContent, mono)
            HudMetricRow("Root Recomps", "$containerRecompositions (leaf-isolated)", colors.content, colors.secondaryContent, mono)
        }
    }
}

@Composable
private fun HudMetricRow(
    label: String,
    value: String,
    valueColor: Color,
    labelColor: Color,
    style: androidx.compose.ui.text.TextStyle,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = style,
            color = labelColor,
            modifier = Modifier.width(104.dp),
        )
        Text(
            text = value,
            style = style.copy(fontWeight = FontWeight.SemiBold),
            color = valueColor,
            maxLines = 1,
        )
    }
}
