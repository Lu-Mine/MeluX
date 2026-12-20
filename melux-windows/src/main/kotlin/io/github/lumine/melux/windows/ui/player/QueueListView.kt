/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Apple Music queue: mode pills on top, a collapsible played-history section, then the up-next list
 * with cover-first rows and hover reorder controls.
 */

package io.github.lumine.melux.windows.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.windows.ui.ArtworkImage
import io.github.lumine.melux.windows.ui.components.AnimatedSoundWave

@Composable
fun QueueListView(
    queue: List<PlayerTrackUi>,
    currentIndex: Int,
    isPlaying: Boolean,
    playMode: PlayModeUi,
    onJumpTo: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onClear: () -> Unit,
    onCyclePlayMode: () -> Unit,
    modifier: Modifier = Modifier,
    onMoveItem: (Int, Int) -> Unit = { _, _ -> },
    onDarkBackground: Boolean = true,
) {
    val primary = if (onDarkBackground) Color.White else GlasmioTheme.colors.content
    val secondary = if (onDarkBackground) Color.White.copy(alpha = 0.58f) else GlasmioTheme.colors.secondaryContent
    val listState = rememberLazyListState()
    var historyOpen by remember { mutableStateOf(false) }

    LaunchedEffect(currentIndex, queue.size) {
        if (currentIndex in queue.indices) {
            val visible = listState.layoutInfo.visibleItemsInfo.any { it.index == currentIndex }
            if (!visible) listState.animateScrollToItem((currentIndex - 2).coerceAtLeast(0))
        }
    }

    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModePill(
                symbol = "shuffle",
                label = "随机",
                active = playMode == PlayModeUi.Shuffle,
                onDarkBackground = onDarkBackground,
            ) { onCyclePlayMode() }
            ModePill(
                symbol = if (playMode == PlayModeUi.RepeatOne) "repeat.1" else "repeat",
                label = "循环",
                active = playMode == PlayModeUi.RepeatAll || playMode == PlayModeUi.RepeatOne,
                onDarkBackground = onDarkBackground,
            ) { onCyclePlayMode() }
            ModePill(
                symbol = "circlebadge.2",
                label = "混音",
                active = false,
                onDarkBackground = onDarkBackground,
            ) { }
            ModePill(
                symbol = "trash",
                label = "清空",
                active = false,
                onDarkBackground = onDarkBackground,
            ) { if (queue.isNotEmpty()) onClear() }
            Spacer(Modifier.weight(1f))
            Text(
                text = "${queue.size} 首",
                style = IosTypography.footnote,
                color = secondary,
            )
        }

        if (queue.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = MeluXIconResolver.resolve("list.bullet"),
                        contentDescription = null,
                        tint = secondary,
                        modifier = Modifier.size(26.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(text = "队列为空", style = IosTypography.subheadline, color = secondary)
                }
            }
            return@Column
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (currentIndex > 0) {
                    item(key = "queue-history-header") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(ContinuousRoundedRectangle(10.dp))
                                .clickable { historyOpen = !historyOpen }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "播放历史 · $currentIndex 首",
                                style = IosTypography.footnote.copy(fontWeight = FontWeight.SemiBold),
                                color = secondary,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = MeluXIconResolver.resolve(
                                    if (historyOpen) "chevron.up" else "chevron.down",
                                ),
                                contentDescription = null,
                                tint = secondary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                    if (!historyOpen) {
                        item(key = "queue-history-collapsed") {
                            Text(
                                text = "继续播放",
                                style = IosTypography.footnote.copy(fontWeight = FontWeight.SemiBold),
                                color = secondary,
                                modifier = Modifier.padding(start = 8.dp, top = 6.dp, bottom = 4.dp),
                            )
                        }
                    }
                }

                itemsIndexed(
                    items = queue,
                    key = { index, track -> "${track.id}#$index" },
                    contentType = { _, _ -> "queue_track" },
                ) { index, track ->
                    if (index < currentIndex && !historyOpen) return@itemsIndexed
                    QueueRow(
                        track = track,
                        index = index,
                        isCurrent = index == currentIndex,
                        isPlaying = isPlaying,
                        primary = primary,
                        secondary = secondary,
                        onJumpTo = { onJumpTo(index) },
                        onRemove = { onRemove(index) },
                        onMoveUp = if (index > 0) ({ onMoveItem(index, index - 1) }) else null,
                        onMoveDown = if (index < queue.lastIndex) ({ onMoveItem(index, index + 1) }) else null,
                    )
                }
            }
        }
    }
}

@Composable
private fun ModePill(
    symbol: String,
    label: String,
    active: Boolean,
    onDarkBackground: Boolean,
    onClick: () -> Unit,
) {
    val colors = GlasmioTheme.colors
    Row(
        Modifier
            .height(32.dp)
            .clip(ContinuousRoundedRectangle(10.dp))
            .background(
                if (active) {
                    Color.White
                } else if (onDarkBackground) {
                    Color.White.copy(alpha = 0.12f)
                } else {
                    colors.content.copy(alpha = 0.08f)
                },
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = MeluXIconResolver.resolve(symbol),
            contentDescription = null,
            tint = when {
                active -> Color(0xFF111216)
                onDarkBackground -> Color.White.copy(alpha = 0.86f)
                else -> colors.content
            },
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = IosTypography.caption1.copy(fontWeight = FontWeight.SemiBold),
            color = when {
                active -> Color(0xFF111216)
                onDarkBackground -> Color.White.copy(alpha = 0.86f)
                else -> colors.content
            },
            maxLines = 1,
        )
    }
}

@Composable
private fun QueueRow(
    track: PlayerTrackUi,
    index: Int,
    isCurrent: Boolean,
    isPlaying: Boolean,
    primary: Color,
    secondary: Color,
    onJumpTo: () -> Unit,
    onRemove: () -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(ContinuousRoundedRectangle(10.dp))
            .background(if (hovered) Color.White.copy(alpha = 0.06f) else Color.Transparent)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onJumpTo)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(ContinuousRoundedRectangle(5.dp))) {
            ArtworkImage(url = track.artworkUrl, size = 44.dp, corner = 5.dp)
            if (isCurrent) {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isPlaying) {
                        AnimatedSoundWave(color = Color.White, modifier = Modifier.size(16.dp, 12.dp))
                    }
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = IosTypography.callout.copy(fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal),
                color = if (isCurrent) Color(0xFFFF8A8F) else primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.artists,
                style = IosTypography.footnote,
                color = secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (hovered) {
            IconButton("chevron.up", "上移") { onMoveUp?.invoke() }
            IconButton("chevron.down", "下移") { onMoveDown?.invoke() }
            IconButton("xmark", "移除", secondary) { onRemove() }
        } else {
            Icon(
                imageVector = MeluXIconResolver.resolve("line.3.horizontal"),
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.34f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun IconButton(symbol: String, label: String, tint: Color = Color.White.copy(alpha = 0.7f), onClick: () -> Unit) {
    Box(
        Modifier
            .size(28.dp)
            .clip(ContinuousRoundedRectangle(8.dp))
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
            tint = tint,
            modifier = Modifier.size(14.dp),
        )
    }
}
