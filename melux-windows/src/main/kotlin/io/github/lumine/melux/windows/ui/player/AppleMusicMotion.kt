/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Apple Music transport motion: the three-triangle skip animation, the shrink-swap play/pause glyph,
 * and the edge-faded marquee text used by both the mini player and the immersive player.
 */

package io.github.lumine.melux.windows.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private const val SkipDurationMillis = 460

/** Discrete poses sampled across one skip click; mirrors Apple Music's triangle exchange. */
private data class SkipPose(val entering: Pose, val moving: Pose, val exiting: Pose)
private data class Pose(val position: Float, val scale: Float, val alpha: Float)

private val skipFrames = listOf(
    0 to SkipPose(
        Pose(-0.55f, 0f, 0f),
        Pose(0f, 1f, 1f),
        Pose(1f, 1f, 1f),
    ),
    60 to SkipPose(
        Pose(-0.28f, 0.38f, 0.66f),
        Pose(0.39f, 0.93f, 1f),
        Pose(1.27f, 0.23f, 0.21f),
    ),
    160 to SkipPose(
        Pose(-0.03f, 0.72f, 0.95f),
        Pose(0.77f, 0.88f, 1f),
        Pose(1.36f, 0f, 0f),
    ),
    260 to SkipPose(
        Pose(0.07f, 1f, 1f),
        Pose(1.03f, 0.95f, 1f),
        Pose(1.36f, 0f, 0f),
    ),
    340 to SkipPose(
        Pose(0.05f, 1f, 1f),
        Pose(1.04f, 0.98f, 1f),
        Pose(1.36f, 0f, 0f),
    ),
    SkipDurationMillis to SkipPose(
        Pose(0f, 1f, 1f),
        Pose(1f, 1f, 1f),
        Pose(1.36f, 0f, 0f),
    ),
)

private fun poseAt(fraction: Float): SkipPose {
    val millis = fraction.coerceIn(0f, 1f) * SkipDurationMillis
    val nextIndex = skipFrames.indexOfFirst { it.first >= millis }.let { if (it <= 0) 1 else it }
    val (startTime, start) = skipFrames[nextIndex - 1]
    val (endTime, end) = skipFrames[nextIndex]
    val t = ((millis - startTime) / (endTime - startTime).toFloat()).coerceIn(0f, 1f)
    fun lerp(a: Float, b: Float) = a + (b - a) * t
    fun mix(a: Pose, b: Pose) = Pose(
        position = lerp(a.position, b.position),
        scale = lerp(a.scale, b.scale),
        alpha = lerp(a.alpha, b.alpha),
    )
    return SkipPose(
        entering = mix(start.entering, end.entering),
        moving = mix(start.moving, end.moving),
        exiting = mix(start.exiting, end.exiting),
    )
}

/**
 * Apple Music's skip glyph: three chevron-like triangles that slide through each other on every
 * press. [clickCount] drives one exchange per increment.
 */
@Composable
fun AppleMusicSkipIcon(
    forward: Boolean,
    clickCount: Int,
    size: Dp = 30.dp,
    tint: Color = Color.White,
) {
    val travel = remember { Animatable(clickCount.toFloat()) }
    LaunchedEffect(clickCount) {
        val remaining = clickCount - travel.value
        if (remaining > 0f) {
            travel.animateTo(
                targetValue = clickCount.toFloat(),
                animationSpec = tween(
                    durationMillis = (remaining * SkipDurationMillis).roundToInt().coerceAtLeast(1),
                    easing = LinearEasing,
                ),
            )
        }
    }
    val pose by remember { derivedStateOf { poseAt(travel.value % 1f) } }

    Box(
        Modifier
            .size(size)
            .graphicsLayer { scaleX = if (forward) 1f else -1f },
    ) {
        listOf(pose.entering, pose.moving, pose.exiting).forEachIndexed { index, triangle ->
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(size)
                    .graphicsLayer {
                        scaleX = triangle.scale
                        scaleY = triangle.scale
                        alpha = triangle.alpha
                        translationX = (triangle.position - 0.5f) * size.toPx() * 0.44f
                    },
            ) {
                SkipTriangle(tint, alpha = if (index == 0) 0.9f else 1f)
            }
        }
    }
}

@Composable
private fun SkipTriangle(tint: Color, alpha: Float) {
    androidx.compose.foundation.Canvas(Modifier.size(11.dp)) {
        val w = size.width
        val h = size.height
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.12f, h * 0.06f)
            lineTo(w * 0.96f, h * 0.5f)
            lineTo(w * 0.12f, h * 0.94f)
            close()
        }
        drawPath(path, tint.copy(alpha = alpha))
    }
}

/** Frameless play/pause glyph that contracts before swapping, so both shapes read as one object. */
@Composable
fun AppleMusicPlayPauseIcon(
    isPlaying: Boolean,
    size: Dp = 46.dp,
    tint: Color = Color.White,
) {
    val scale = remember { Animatable(1f) }
    LaunchedEffect(isPlaying) {
        scale.animateTo(0.34f, tween(60))
        scale.animateTo(1f, tween(220, easing = LinearEasing))
    }
    Box(Modifier.size(size).graphicsLayer { scaleX = scale.value; scaleY = scale.value }, contentAlignment = Alignment.Center) {
        androidx.compose.material3.Icon(
            imageVector = io.github.lumine.melux.glasmio.core.MeluXIconResolver.resolve(
                if (isPlaying) "pause.fill" else "play.fill",
            ),
            contentDescription = if (isPlaying) "暂停" else "播放",
            tint = tint,
            modifier = Modifier
                .size(size * 0.82f)
                .graphicsLayer { translationX = if (isPlaying) 0f else size.toPx() * 0.04f },
        )
    }
}

/**
 * Single-line marquee. Text that fits stays still; overflowing text waits, then scrolls and repeats.
 * Both edges fade so glyphs never clip against neighbouring controls.
 */
@Composable
fun AppleMusicMarqueeText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    edgeFadeWidth: Dp = 12.dp,
    enabled: Boolean = true,
) {
    if (text.isBlank()) return
    val measurer = rememberTextMeasurer()
    val layout = remember(text, style, measurer) {
        measurer.measure(text, style, maxLines = 1, softWrap = false)
    }
    val widthPx = layout.size.width.toFloat()
    val offset = remember { Animatable(0f) }

    Box(modifier.fillMaxWidth().clipToBounds()) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val available = constraints.maxWidth.toFloat()
            val overflow = widthPx - available
            if (overflow > 1f && enabled) {
                LaunchedEffect(text, overflow) {
                    offset.snapTo(0f)
                    while (true) {
                        kotlinx.coroutines.delay(2000)
                        offset.animateTo(-overflow, tween((overflow * 9f).roundToInt().coerceAtLeast(1200), easing = LinearEasing))
                        kotlinx.coroutines.delay(700)
                        offset.snapTo(0f)
                    }
                }
            } else {
                LaunchedEffect(text) { offset.snapTo(0f) }
            }
            BasicText(
                text = text,
                style = style.copy(color = color),
                maxLines = 1,
                overflow = TextOverflow.Visible,
                modifier = Modifier
                    .graphicsLayer { translationX = offset.value }
                    .drawWithContent {
                        drawContent()
                        val fade = edgeFadeWidth.toPx()
                        if (fade > 0.5f && size.width > fade * 2f) {
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    0f to Color.Transparent,
                                    0.5f to Color.Black,
                                    1f to Color.Transparent,
                                    startX = 0f,
                                    endX = size.width,
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                    },
            )
        }
    }
}
