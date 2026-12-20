/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Landscape mini player: one 64dp Liquid Glass capsule with the transport cluster on the left, the
 * cover and marquee metadata in the middle, and three circular actions on the right.
 */

package io.github.lumine.melux.windows.ui.player

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.components.GlassSurface
import io.github.lumine.melux.glasmio.components.defaultLiquidGlassStyle
import io.github.lumine.melux.glasmio.core.CapsuleShape
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.glasmio.overlay.LiquidMenuItem
import io.github.lumine.melux.glasmio.overlay.LocalGlasmioOverlayController
import io.github.lumine.melux.glasmio.render.LayerBackdrop
import io.github.lumine.melux.glasmio.render.NavigationGlassMaterial
import io.github.lumine.melux.windows.ui.ArtworkImage

/**
 * Floating Liquid Glass capsule. Playback progress never recomposes this bar: the position provider
 * is only read inside leaf animations.
 */
@Composable
fun MiniPlayerBar(
    state: PlayerUiState,
    positionMsProvider: () -> Long,
    backdrop: LayerBackdrop,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
) {
    val colors = GlasmioTheme.colors
    val track = state.currentTrack
    val compact = true

    GlassSurface(
        backdrop = backdrop,
        shape = CapsuleShape(),
        style = defaultLiquidGlassStyle(
            isDark = colors.isDark,
            material = NavigationGlassMaterial.RegularLarge,
        ),
        contentColor = colors.content,
        modifier = modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(64.dp)) {
            val wide = maxWidth >= 640.dp
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(start = 12.dp, end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (wide) {
                    ModeButton(
                        symbol = "shuffle",
                        active = state.shuffleEnabled,
                        onClick = actions.onToggleShuffle,
                    )
                    Spacer(Modifier.width(2.dp))
                }

                TransportButton(
                    enabled = true,
                    onClick = actions.onPrevious,
                    label = "上一首",
                ) {
                    AppleMusicSkipIcon(forward = false, clickCount = skipClickCount(state), size = 26.dp, tint = colors.content)
                }

                TransportButton(
                    enabled = track != null,
                    onClick = actions.onTogglePlayPause,
                    label = if (state.isPlaying) "暂停" else "播放",
                ) {
                    AppleMusicPlayPauseIcon(
                        isPlaying = state.isPlaying,
                        size = 30.dp,
                        tint = if (track == null) colors.tertiaryContent else colors.content,
                    )
                }

                TransportButton(
                    enabled = true,
                    onClick = actions.onNext,
                    label = "下一首",
                ) {
                    AppleMusicSkipIcon(forward = true, clickCount = skipClickCount(state), size = 26.dp, tint = colors.content)
                }

                if (wide) {
                    Spacer(Modifier.width(2.dp))
                    ModeButton(
                        symbol = if (state.playMode == PlayModeUi.RepeatOne) "repeat.1" else "repeat",
                        active = state.playMode != PlayModeUi.Order,
                        onClick = actions.onCycleRepeat,
                    )
                }

                Spacer(Modifier.width(10.dp))

                Row(
                    Modifier
                        .weight(1f)
                        .height(64.dp)
                        .clip(ContinuousRoundedRectangle(14.dp))
                        .clickable(enabled = track != null, onClick = actions.onOpenFullScreen),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArtworkImage(url = track?.artworkUrl.orEmpty(), size = 46.dp, corner = 6.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        AppleMusicMarqueeText(
                            text = track?.title ?: "未在播放",
                            style = IosTypography.subheadline.copy(fontWeight = FontWeight.Medium),
                            color = if (track != null) colors.content else colors.secondaryContent,
                            edgeFadeWidth = 8.dp,
                        )
                        AppleMusicMarqueeText(
                            text = track?.artists.orEmpty(),
                            style = IosTypography.footnote,
                            color = colors.secondaryContent,
                            edgeFadeWidth = 8.dp,
                        )
                    }
                }

                Spacer(Modifier.width(8.dp))

                val overlay = LocalGlasmioOverlayController.current
                ActionButton(
                    symbol = "ellipsis",
                    label = "更多操作",
                    onClick = {
                        overlay.showLiquidDropdown(
                            anchorBoundsInRoot = androidx.compose.ui.geometry.Rect.Zero,
                            width = 238.dp,
                            items = listOf(
                                LiquidMenuItem(
                                    title = if (state.isMuted) "取消静音" else "静音",
                                    symbolName = if (state.isMuted) "speaker.wave.3.fill" else "speaker.slash.fill",
                                ) { actions.onToggleMute() },
                                LiquidMenuItem(title = "歌词", symbolName = "quote.bubble") { actions.onOpenLyrics() },
                                LiquidMenuItem(title = "播放队列", symbolName = "list.bullet") { actions.onOpenQueue() },
                                state.quality.let { quality ->
                                    LiquidMenuItem(title = "音质：${quality.label}", symbolName = "waveform") {
                                        val all = AudioQualityUi.entries
                                        actions.onSelectQuality(all[(all.indexOf(quality) + 1) % all.size])
                                    }
                                },
                                LiquidMenuItem(
                                    title = if (state.autoMixEnabled) "关闭无缝混音" else "开启无缝混音",
                                    symbolName = "circlebadge.2",
                                ) { actions.onToggleAutoMix() },
                            ),
                        )
                    },
                )
                ActionButton(
                    symbol = "quote.bubble",
                    label = "歌词",
                    onClick = actions.onOpenLyrics,
                )
                ActionButton(
                    symbol = "list.bullet",
                    label = "队列",
                    onClick = actions.onOpenQueue,
                )
            }
        }
    }
}

/** Monotonic counter used to drive the skip animation once per track change. */
private fun skipClickCount(state: PlayerUiState): Int =
    (state.currentIndex + 1) * 97 + state.queue.size

@Composable
private fun ModeButton(symbol: String, active: Boolean, onClick: () -> Unit) {
    val colors = GlasmioTheme.colors
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(if (active) colors.accent.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = MeluXIconResolver.resolve(symbol),
            contentDescription = null,
            tint = if (active) colors.accent else colors.secondaryContent,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun TransportButton(
    enabled: Boolean,
    onClick: () -> Unit,
    label: String,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
    )
    Box(
        Modifier
            .size(42.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.42f }
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun ActionButton(symbol: String, label: String, onClick: () -> Unit) {
    val colors = GlasmioTheme.colors
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = MeluXIconResolver.resolve(symbol),
            contentDescription = label,
            tint = colors.content.copy(alpha = 0.82f),
            modifier = Modifier.size(18.dp),
        )
    }
}
