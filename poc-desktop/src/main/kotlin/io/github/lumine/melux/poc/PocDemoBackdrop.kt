/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Rich audio-client-inspired backdrop scene for Phase 0 Liquid Glass optical verification.
 * High-frequency background animation lives in a leaf Canvas drawing scope so container
 * recompositions remain strictly zero.
 */

package io.github.lumine.melux.poc

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.governance.LocalDesktopRenderGovernance
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Immutable
private data class DemoAlbum(
    val title: String,
    val artist: String,
    val formatTag: String,
    val colors: List<Color>,
)

private val SampleAlbums = listOf(
    DemoAlbum("Midnight Resonance", "Klangwerk", "FLAC 96kHz/24-bit", listOf(Color(0xFFFF3B5C), Color(0xFF6B2CF5), Color(0xFF0E1B4D))),
    DemoAlbum("Glass Architecture", "Aurelia", "ALAC 48kHz", listOf(Color(0xFF00D2FF), Color(0xFF3A7BD5), Color(0xFF102247))),
    DemoAlbum("Solar Drift", "Nocturne Lab", "Hi-Res 192kHz", listOf(Color(0xFFFF9F0A), Color(0xFFFF375F), Color(0xFF42123A))),
    DemoAlbum("Emerald Acoustics", "Vespera", "FLAC 44.1kHz", listOf(Color(0xFF30D158), Color(0xFF00A896), Color(0xFF092A2E))),
    DemoAlbum("Cobalt Horizon", "Sora & Co.", "DSD64", listOf(Color(0xFF5E5CE6), Color(0xFF0A84FF), Color(0xFF0B132B))),
    DemoAlbum("Velvet Static", "Lumen Ensemble", "FLAC 96kHz", listOf(Color(0xFFFF2D55), Color(0xFFFF6B35), Color(0xFF2D142C))),
)

/**
 * Leaf-isolated animation driver that respects [LocalDesktopRenderGovernance]:
 * - Focused: smooth frame-synced clock
 * - Unfocused + throttle enabled: stepped at configured target FPS (~18fps)
 * - Minimized + sleep enabled: suspended completely (0 Hz)
 */
@Composable
fun rememberBackdropClockState(
    animateBackdrop: Boolean,
): BackdropClockState {
    val governance = LocalDesktopRenderGovernance.current
    val clock = remember { BackdropClockState() }

    LaunchedEffect(animateBackdrop, governance.windowState, governance.config) {
        if (!animateBackdrop) return@LaunchedEffect
        var lastTickNs = System.nanoTime()
        while (true) {
            if (governance.isSleeping) {
                delay(200L)
                continue
            }
            val interval = governance.animationIntervalMs
            if (interval > 0L) {
                delay(interval)
                val nowNs = System.nanoTime()
                val dt = ((nowNs - lastTickNs) / 1_000_000_000f).coerceIn(0f, 0.25f)
                lastTickNs = nowNs
                clock.advance(dt)
                governance.telemetry.recordFrame()
            } else {
                withFrameNanos {
                    val nowNs = System.nanoTime()
                    val dt = ((nowNs - lastTickNs) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    lastTickNs = nowNs
                    clock.advance(dt)
                    governance.telemetry.recordFrame()
                }
            }
        }
    }

    return clock
}

class BackdropClockState {
    var phase by mutableFloatStateOf(0.45f)
        private set
    var revision by mutableLongStateOf(1L)
        private set

    fun advance(dtSeconds: Float) {
        phase = (phase + dtSeconds * 0.55f) % (2f * PI.toFloat())
        revision++
    }

    fun bumpRevision() {
        revision++
    }
}

/**
 * High-contrast music library + fluid gradient canvas behind all Liquid Glass surfaces.
 * Designed specifically so 13-tap blur, CASDF rim bending, chromatic aberration, and
 * sidebar mirror-edge reflection are unmistakably visible.
 */
@Composable
fun PocDemoBackdropContent(
    clock: BackdropClockState,
    scrollState: ScrollState,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val baseBg = if (isDark) Color(0xFF0A0C12) else Color(0xFFECEFF6)
    val gridColor = if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.06f)
    val titleColor = if (isDark) Color.White else Color(0xFF14161F)
    val subColor = if (isDark) Color.White.copy(alpha = 0.66f) else Color(0xFF42485B)

    Box(modifier = modifier.fillMaxSize().background(baseBg)) {
        // Leaf-isolated fluid mesh + geometric optical calibration grid
        Canvas(modifier = Modifier.fillMaxSize()) {
            val t = clock.phase
            val w = size.width
            val h = size.height

            // Three large fluid color orbs simulating album-driven mesh gradient
            val orb1 = Offset(w * (0.24f + 0.12f * cos(t)), h * (0.28f + 0.10f * sin(t * 1.1f)))
            val orb2 = Offset(w * (0.76f + 0.10f * sin(t * 0.8f)), h * (0.34f + 0.12f * cos(t * 0.9f)))
            val orb3 = Offset(w * (0.50f + 0.14f * cos(t * 0.7f + 1.4f)), h * (0.76f + 0.08f * sin(t * 1.2f)))

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFF2D55).copy(alpha = if (isDark) 0.52f else 0.40f),
                        Color.Transparent,
                    ),
                    center = orb1,
                    radius = w * 0.42f,
                ),
                radius = w * 0.42f,
                center = orb1,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF0A84FF).copy(alpha = if (isDark) 0.56f else 0.44f),
                        Color.Transparent,
                    ),
                    center = orb2,
                    radius = w * 0.46f,
                ),
                radius = w * 0.46f,
                center = orb2,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF30D158).copy(alpha = if (isDark) 0.40f else 0.32f),
                        Color(0xFFFF9F0A).copy(alpha = if (isDark) 0.24f else 0.20f),
                        Color.Transparent,
                    ),
                    center = orb3,
                    radius = w * 0.48f,
                ),
                radius = w * 0.48f,
                center = orb3,
            )

            // Crisp optical calibration grid lines for immediate refraction & lens distortion visibility
            val step = 56.dp.toPx()
            var x = 0f
            while (x < w) {
                drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                x += step
            }
            var y = 0f
            while (y < h) {
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                y += step
            }
        }

        // Scrollable album art & track rows behind the floating sidebar & glass showcase
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(start = 268.dp, end = 32.dp, top = 28.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // High-contrast color ribbon near sidebar edge to demonstrate Sidebar mirror-edge blur clearly
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SampleAlbums.take(3).forEach { album ->
                    AlbumTile(album, titleColor, subColor, Modifier.weight(1f))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SampleAlbums.drop(3).forEach { album ->
                    AlbumTile(album, titleColor, subColor, Modifier.weight(1f))
                }
            }

            Spacer(Modifier.height(8.dp))

            // High-contrast typographic track rows for refraction/lens legibility tests
            repeat(12) { idx ->
                val album = SampleAlbums[idx % SampleAlbums.size]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ContinuousRoundedRectangle(16.dp))
                        .background(
                            if (isDark) Color.White.copy(alpha = 0.055f) else Color.White.copy(alpha = 0.65f),
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Canvas(modifier = Modifier.size(44.dp).clip(ContinuousRoundedRectangle(10.dp))) {
                        drawRect(Brush.linearGradient(album.colors))
                        drawCircle(
                            color = Color.White.copy(alpha = 0.35f),
                            radius = size.minDimension * 0.24f,
                            style = Stroke(width = 2.5f),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${idx + 1}. ${album.title} — Movement ${(idx % 4) + 1}",
                            style = GlasmioTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = titleColor,
                        )
                        Text(
                            text = "${album.artist}  •  ${album.formatTag}",
                            style = GlasmioTheme.typography.bodySmall,
                            color = subColor,
                        )
                    }
                    Text(
                        text = "${3 + idx % 3}:${(14 + idx * 7) % 60}".padEnd(4, '0'),
                        style = GlasmioTheme.typography.labelMedium,
                        color = subColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun AlbumTile(
    album: DemoAlbum,
    titleColor: Color,
    subColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(ContinuousRoundedRectangle(22.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(12.dp),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(144.dp)
                .clip(ContinuousRoundedRectangle(16.dp)),
        ) {
            drawRect(Brush.linearGradient(album.colors, Offset.Zero, Offset(size.width, size.height)))
            // High-contrast diagonal geometric bands & vinyl rings for unmistakable CASDF bending
            drawRoundRect(
                color = Color.White.copy(alpha = 0.22f),
                topLeft = Offset(size.width * 0.12f, size.height * 0.18f),
                size = Size(size.width * 0.76f, size.height * 0.18f),
                cornerRadius = CornerRadius(12f, 12f),
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.50f),
                radius = size.minDimension * 0.28f,
                center = Offset(size.width * 0.72f, size.height * 0.68f),
                style = Stroke(width = 4f),
            )
            drawCircle(
                color = Color.Black.copy(alpha = 0.30f),
                radius = size.minDimension * 0.11f,
                center = Offset(size.width * 0.72f, size.height * 0.68f),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = album.title,
            style = GlasmioTheme.typography.titleSmall,
            color = titleColor,
            maxLines = 1,
        )
        Text(
            text = "${album.artist} · ${album.formatTag}",
            style = GlasmioTheme.typography.labelSmall,
            color = subColor,
            maxLines = 1,
        )
    }
}
