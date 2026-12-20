/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Apple Music progress rail: a thumb-less capsule that swells under the pointer, with the elapsed
 * time on the left, the quality badge in the centre and the negative remaining time on the right.
 */

package io.github.lumine.melux.windows.ui.player

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.glasmio.governance.LocalDesktopRenderGovernance
import kotlinx.coroutines.isActive

private const val FOCUSED_INTERVAL_NANOS = 1_000_000_000L / 60L
private const val UNFOCUSED_INTERVAL_NANOS = 1_000_000_000L / 15L

/**
 * Leaf-isolated transport rail. Position is read inside the leaf [Canvas] only, so 60fps progress
 * causes zero recomposition anywhere in the player.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun PlayerSeekBar(
    state: PlayerUiState,
    positionMsProvider: () -> Long,
    onSeekTo: (Long) -> Unit,
    onSelectQuality: () -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color = Color.White,
    trackColor: Color = Color.White.copy(alpha = 0.24f),
) {
    val governance = LocalDesktopRenderGovernance.current
    val latestPosition by rememberUpdatedState(positionMsProvider)
    val durationMs = if (state.durationMs > 0L) state.durationMs else (state.currentTrack?.durationMs ?: 0L)
    val latestDuration by rememberUpdatedState(durationMs)
    val latestSeek by rememberUpdatedState(onSeekTo)

    var hovered by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    val dragFraction = remember { mutableFloatStateOf(0f) }
    val drawTick = remember { mutableLongStateOf(0L) }
    val elapsedSecond = remember { mutableLongStateOf(positionMsProvider().coerceAtLeast(0L) / 1000L) }

    val swell by animateFloatAsState(
        targetValue = when {
            dragging -> 1f
            hovered -> 0.62f
            else -> 0f
        },
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
    )

    val sleeping = governance.isSleeping
    val throttled = governance.isThrottled

    LaunchedEffect(state.isPlaying, durationMs, sleeping, throttled) {
        if (sleeping) return@LaunchedEffect
        elapsedSecond.longValue = latestPosition().coerceAtLeast(0L) / 1000L
        drawTick.longValue++
        if (!state.isPlaying) return@LaunchedEffect
        val interval = if (throttled) UNFOCUSED_INTERVAL_NANOS else FOCUSED_INTERVAL_NANOS
        var last = 0L
        while (isActive) {
            val now = withFrameNanos { it }
            if (last != 0L && now - last < interval) continue
            last = now
            drawTick.longValue = now
            val second = latestPosition().coerceAtLeast(0L) / 1000L
            if (elapsedSecond.longValue != second) elapsedSecond.longValue = second
        }
    }

    Column(modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(24.dp)
                .onPointerEvent(PointerEventType.Enter) { hovered = true }
                .onPointerEvent(PointerEventType.Exit) { hovered = false }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val dur = latestDuration
                        if (dur > 0L && size.width > 0) {
                            val fraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            val target = (fraction * dur).toLong()
                            elapsedSecond.longValue = target / 1000L
                            drawTick.longValue++
                            latestSeek(target)
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (latestDuration > 0L && size.width > 0) {
                                dragging = true
                                dragFraction.floatValue = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            }
                        },
                        onDragEnd = {
                            if (dragging) {
                                dragging = false
                                val target = (dragFraction.floatValue * latestDuration).toLong()
                                elapsedSecond.longValue = target / 1000L
                                drawTick.longValue++
                                latestSeek(target)
                            }
                        },
                        onDragCancel = { dragging = false },
                        onHorizontalDrag = { change, _ ->
                            if (dragging && size.width > 0) {
                                change.consume()
                                dragFraction.floatValue = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxWidth().height(24.dp)) {
                drawTick.longValue
                val fraction = if (dragging) {
                    dragFraction.floatValue
                } else if (durationMs > 0L) {
                    (positionMsProvider().toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val height = (7.dp.toPx() + 5.dp.toPx() * swell).coerceAtMost(size.height)
                val radius = CornerRadius(height * 0.5f, height * 0.5f)
                val top = (size.height - height) * 0.5f
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(0f, top),
                    size = Size(size.width, height),
                    cornerRadius = radius,
                )
                val fillWidth = (size.width * fraction).coerceIn(0f, size.width)
                if (fillWidth > 0.5f) {
                    drawRoundRect(
                        color = activeColor.copy(alpha = 0.80f + 0.18f * swell),
                        topLeft = Offset(0f, top),
                        size = Size(fillWidth, height),
                        cornerRadius = radius,
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TimeLabel(
                textProvider = { formatPlayerTime(elapsedSecond.longValue * 1000L) },
                modifier = Modifier.weight(1f),
            )
            QualityBadge(
                label = if (state.autoMixProgress > 0f) "正在混音" else state.quality.label,
                onClick = onSelectQuality,
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                TimeLabel(
                    textProvider = {
                        val total = latestDuration
                        val remaining = (total - elapsedSecond.longValue * 1000L).coerceAtLeast(0L)
                        "-" + formatPlayerTime(remaining)
                    },
                )
            }
        }
    }
}

@Composable
private fun TimeLabel(textProvider: () -> String, modifier: Modifier = Modifier) {
    Text(
        text = textProvider(),
        style = IosTypography.caption1.copy(fontWeight = FontWeight.SemiBold),
        color = Color.White.copy(alpha = 0.58f),
        maxLines = 1,
        modifier = modifier,
    )
}

@Composable
private fun QualityBadge(label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.10f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = MeluXIconResolver.resolve("waveform"),
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.78f),
            modifier = Modifier.size(10.dp),
        )
        Text(
            text = label,
            style = IosTypography.caption2.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White.copy(alpha = 0.86f),
            maxLines = 1,
        )
    }
}
