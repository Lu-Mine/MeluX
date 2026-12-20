/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Immersive Apple Music player: an unscrimmed fluid mesh, a centred grabber, a floating playback
 * deck that re-centres when no side panel is open, and a right column for lyrics, queue or EQ.
 */

package io.github.lumine.melux.windows.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.core.CapsuleShape
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.glasmio.overlay.LiquidMenuItem
import io.github.lumine.melux.glasmio.overlay.LocalGlasmioOverlayController
import io.github.lumine.melux.glasmio.render.LayerBackdrop
import io.github.lumine.melux.glasmio.render.rememberLayerBackdrop
import io.github.lumine.melux.windows.ui.ArtworkImage

enum class FullScreenRightTab(val label: String) {
    Lyrics("歌词"),
    Queue("队列"),
    Equalizer("均衡器"),
}

/**
 * Full-screen player. Closed state unmounts the mesh entirely so the background costs nothing.
 */
@Composable
fun FullScreenPlayerOverlay(
    visible: Boolean,
    state: PlayerUiState,
    positionMsProvider: () -> Long,
    spectrumProvider: () -> SpectrumTelemetryUi,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
    initialTab: FullScreenRightTab = FullScreenRightTab.Lyrics,
) {
    val openProgress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
    )
    if (!visible && openProgress <= 0.005f) return

    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var panelOpen by remember(initialTab) { mutableStateOf(true) }
    val overlayBackdrop = rememberLayerBackdrop()
    val focusRequester = remember { FocusRequester() }
    val slideOffsetPx = with(LocalDensity.current) { 44.dp.toPx() }

    LaunchedEffect(visible) {
        if (visible) runCatching { focusRequester.requestFocus() }
    }

    Box(
        modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    actions.onDismissFullScreen()
                    true
                } else {
                    false
                }
            }
            .graphicsLayer {
                alpha = openProgress.coerceIn(0f, 1f)
                translationY = (1f - openProgress) * slideOffsetPx
                val s = 0.975f + 0.025f * openProgress
                scaleX = s
                scaleY = s
            },
    ) {
        MeshGradientFluidBackground(
            artworkUrl = state.currentTrack?.artworkUrl,
            isPlaying = state.isPlaying && visible,
            spectrumProvider = spectrumProvider,
            upcomingArtworkUrl = if (state.autoMixEnabled) state.upcomingArtworkUrl else null,
            autoMixProgress = if (state.autoMixEnabled) state.autoMixProgress else 0f,
            backdrop = overlayBackdrop,
            modifier = Modifier.fillMaxSize(),
        )

        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 16.dp)) {
            val sidesBoth = maxWidth >= 900.dp && panelOpen
            Column(Modifier.fillMaxSize()) {
                GrabberBar(
                    onDismiss = actions.onDismissFullScreen,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))

                if (sidesBoth) {
                    Row(
                        Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(44.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlaybackDeck(
                            state = state,
                            positionMsProvider = positionMsProvider,
                            actions = actions,
                            activeTab = activeTab,
                            panelOpen = panelOpen,
                            onTogglePanel = { tab ->
                                if (panelOpen && activeTab == tab) {
                                    panelOpen = false
                                } else {
                                    activeTab = tab
                                    panelOpen = true
                                }
                            },
                            modifier = Modifier.weight(0.46f).widthIn(max = 440.dp).fillMaxHeight(),
                        )
                        RightPanel(
                            activeTab = activeTab,
                            state = state,
                            positionMsProvider = positionMsProvider,
                            overlayBackdrop = overlayBackdrop,
                            actions = actions,
                            modifier = Modifier.weight(0.54f).fillMaxHeight(),
                        )
                    }
                } else {
                    Box(Modifier.fillMaxSize().weight(1f)) {
                        PlaybackDeck(
                            state = state,
                            positionMsProvider = positionMsProvider,
                            actions = actions,
                            activeTab = if (panelOpen) activeTab else null,
                            panelOpen = panelOpen,
                            onTogglePanel = { tab ->
                                if (panelOpen && activeTab == tab) {
                                    panelOpen = false
                                } else {
                                    activeTab = tab
                                    panelOpen = true
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.Center)
                                .fillMaxHeight()
                                .widthIn(max = if (panelOpen) 400.dp else 460.dp),
                        )
                    }
                    if (panelOpen) {
                        RightPanel(
                            activeTab = activeTab,
                            state = state,
                            positionMsProvider = positionMsProvider,
                            overlayBackdrop = overlayBackdrop,
                            actions = actions,
                            modifier = Modifier.fillMaxWidth().height(280.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Centred Apple Music drag handle; clicking it also dismisses. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun GrabberBar(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    var hovered by remember { mutableStateOf(false) }
    Box(modifier.height(22.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .width(if (hovered) 68.dp else 58.dp)
                .height(4.5.dp)
                .clip(CapsuleShape())
                .background(Color.White.copy(alpha = if (hovered) 0.55f else 0.30f))
                .onPointerEvent(PointerEventType.Enter) { hovered = true }
                .onPointerEvent(PointerEventType.Exit) { hovered = false }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
    }
}

@Composable
private fun PlaybackDeck(
    state: PlayerUiState,
    positionMsProvider: () -> Long,
    actions: PlayerActions,
    activeTab: FullScreenRightTab?,
    panelOpen: Boolean,
    onTogglePanel: (FullScreenRightTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val track = state.currentTrack
    val coverScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1f else 0.78f,
        animationSpec = if (state.isPlaying) {
            spring(dampingRatio = 0.65f, stiffness = 150f)
        } else {
            tween(460)
        },
        label = "coverScale",
    )
    val overlay = LocalGlasmioOverlayController.current

    Column(
        modifier.padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        BoxWithConstraints {
            val coverSize = minOf(maxWidth.coerceAtMost(380.dp), 340.dp)
            Box(
                Modifier
                    .size(coverSize)
                    .graphicsLayer { scaleX = coverScale; scaleY = coverScale }
                    .shadow(26.dp, ContinuousRoundedRectangle(14.dp), ambientColor = Color.Black.copy(alpha = 0.5f)),
            ) {
                ArtworkImage(url = track?.artworkUrl.orEmpty(), size = coverSize, corner = 14.dp)
            }
        }

        Spacer(Modifier.height(22.dp))

        Row(
            Modifier.fillMaxWidth().widthIn(max = 400.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                AppleMusicMarqueeText(
                    text = track?.title ?: "未在播放",
                    style = IosTypography.title3.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    edgeFadeWidth = 10.dp,
                )
                AppleMusicMarqueeText(
                    text = track?.artists.orEmpty(),
                    style = IosTypography.subheadline,
                    color = Color.White.copy(alpha = 0.50f),
                    edgeFadeWidth = 10.dp,
                )
            }
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = actions.onToggleLike,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MeluXIconResolver.resolve(if (state.isLiked) "star.fill" else "star"),
                    contentDescription = if (state.isLiked) "取消收藏" else "收藏",
                    tint = if (state.isLiked) Color(0xFFFFD25F) else Color.White.copy(alpha = 0.78f),
                    modifier = Modifier.size(21.dp),
                )
            }
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        overlay.showLiquidDropdown(
                            anchorBoundsInRoot = androidx.compose.ui.geometry.Rect.Zero,
                            width = 238.dp,
                            items = buildList {
                                AudioQualityUi.entries.forEach { quality ->
                                    add(
                                        LiquidMenuItem(
                                            title = quality.label,
                                            symbolName = "waveform",
                                            selected = quality == state.quality,
                                            onClick = { actions.onSelectQuality(quality) },
                                        ),
                                    )
                                }
                                add(
                                    LiquidMenuItem(
                                        title = if (state.autoMixEnabled) "关闭无缝混音" else "开启无缝混音",
                                        symbolName = "circlebadge.2",
                                        selected = state.autoMixEnabled,
                                    ) { actions.onToggleAutoMix() },
                                )
                                track?.albumRef?.let { ref ->
                                    add(LiquidMenuItem(title = "查看专辑", symbolName = "music.note.square.stack.fill") { })
                                }
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MeluXIconResolver.resolve("ellipsis"),
                    contentDescription = "更多操作",
                    tint = Color.White.copy(alpha = 0.82f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        PlayerSeekBar(
            state = state,
            positionMsProvider = positionMsProvider,
            onSeekTo = actions.onSeekTo,
            onSelectQuality = {
                val all = AudioQualityUi.entries
                actions.onSelectQuality(all[(all.indexOf(state.quality) + 1) % all.size])
            },
            modifier = Modifier.widthIn(max = 400.dp),
        )

        Spacer(Modifier.height(14.dp))

        Row(
            Modifier.fillMaxWidth().widthIn(max = 400.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            TransportSlot("上一首", onClick = actions.onPrevious) {
                AppleMusicSkipIcon(forward = false, clickCount = transportTicks(state), size = 34.dp)
            }
            TransportSlot(if (state.isPlaying) "暂停" else "播放", onClick = actions.onTogglePlayPause) {
                AppleMusicPlayPauseIcon(isPlaying = state.isPlaying, size = 46.dp)
            }
            TransportSlot("下一首", onClick = actions.onNext) {
                AppleMusicSkipIcon(forward = true, clickCount = transportTicks(state), size = 34.dp)
            }
        }

        Spacer(Modifier.height(16.dp))

        VolumeRail(
            volume = state.volume,
            isMuted = state.isMuted,
            onVolumeChange = actions.onVolumeChange,
            onToggleMute = actions.onToggleMute,
            modifier = Modifier.widthIn(max = 400.dp),
        )

        Spacer(Modifier.height(18.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PanelToggle("quote.bubble", "歌词", activeTab == FullScreenRightTab.Lyrics && panelOpen) {
                onTogglePanel(FullScreenRightTab.Lyrics)
            }
            PanelToggle("slider.horizontal.3", "均衡器", activeTab == FullScreenRightTab.Equalizer && panelOpen) {
                onTogglePanel(FullScreenRightTab.Equalizer)
            }
            PanelToggle("list.bullet", "队列", activeTab == FullScreenRightTab.Queue && panelOpen) {
                onTogglePanel(FullScreenRightTab.Queue)
            }
        }
    }
}

private fun transportTicks(state: PlayerUiState): Int = (state.currentIndex + 1) * 31 + state.queue.size

@Composable
private fun TransportSlot(
    label: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    Box(
        Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = if (pressed) 0.10f else 0f))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** Active panel toggle: a solid white capsule with a knocked-out glyph. */
@Composable
private fun PanelToggle(symbol: String, label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(34.dp)
            .width(52.dp)
            .clip(ContinuousRoundedRectangle(10.dp))
            .background(if (active) Color.White else Color.White.copy(alpha = 0.10f))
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
            tint = if (active) Color(0xFF111216) else Color.White.copy(alpha = 0.62f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun VolumeRail(
    volume: Float,
    isMuted: Boolean,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var hovered by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    val swell by animateFloatAsState(
        targetValue = if (dragging) 1f else if (hovered) 0.6f else 0f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
    )
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(30.dp).clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggleMute,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = MeluXIconResolver.resolve(
                    when {
                        isMuted -> "speaker.slash.fill"
                        volume < 0.5f -> "speaker.wave.2.fill"
                        else -> "speaker.wave.3.fill"
                    },
                ),
                contentDescription = if (isMuted) "取消静音" else "静音",
                tint = Color.White.copy(alpha = 0.62f),
                modifier = Modifier.size(14.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .weight(1f)
                .height(20.dp)
                .onPointerEvent(PointerEventType.Enter) { hovered = true }
                .onPointerEvent(PointerEventType.Exit) { hovered = false }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        onVolumeChange((offset.x / size.width.toFloat()).coerceIn(0f, 1f))
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragging = true },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            onVolumeChange((change.position.x / size.width.toFloat()).coerceIn(0f, 1f))
                        },
                    )
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val height = (6.dp.toPx() + 4.dp.toPx() * swell).coerceAtMost(size.height)
                val radius = CornerRadius(height * 0.5f, height * 0.5f)
                val top = (size.height - height) * 0.5f
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.20f),
                    topLeft = Offset(0f, top),
                    size = Size(size.width, height),
                    cornerRadius = radius,
                )
                val fill = (size.width * volume.coerceIn(0f, 1f))
                if (fill > 0.5f) {
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.78f),
                        topLeft = Offset(0f, top),
                        size = Size(fill, height),
                        cornerRadius = radius,
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = MeluXIconResolver.resolve("speaker.wave.3.fill"),
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.40f),
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun RightPanel(
    activeTab: FullScreenRightTab,
    state: PlayerUiState,
    positionMsProvider: () -> Long,
    overlayBackdrop: LayerBackdrop,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = activeTab,
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
        modifier = modifier,
    ) { tab ->
        when (tab) {
            FullScreenRightTab.Lyrics -> KaraokeLyricsView(
                state = state.lyrics,
                positionMsProvider = positionMsProvider,
                isPlaying = state.isPlaying,
                onSeekTo = actions.onSeekTo,
                onToggleTranslation = actions.onToggleTranslation,
                textColor = Color.White,
                modifier = Modifier.fillMaxSize(),
            )

            FullScreenRightTab.Queue -> QueueListView(
                queue = state.queue,
                currentIndex = state.currentIndex,
                isPlaying = state.isPlaying,
                playMode = state.playMode,
                onJumpTo = actions.onJumpToQueueIndex,
                onRemove = actions.onRemoveQueueIndex,
                onClear = actions.onClearQueue,
                onCyclePlayMode = actions.onCyclePlayMode,
                onMoveItem = actions.onMoveQueueItem,
                onDarkBackground = true,
                modifier = Modifier.fillMaxSize().padding(top = 6.dp),
            )

            FullScreenRightTab.Equalizer -> EqualizerPanel(
                state = state.eq,
                onToggleEnabled = actions.onToggleEqEnabled,
                onBandChange = actions.onEqBandChange,
                onSelectPreset = actions.onSelectEqPreset,
                onSelectWasapiMode = actions.onSelectWasapiMode,
                onDarkBackground = true,
                modifier = Modifier.fillMaxSize().padding(top = 6.dp),
            )
        }
    }
}
