/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Upstream MeiloX home card primitives: the 3:4 poster with its blurred artwork extension,
 * the bordered square playlist card, and the three-row horizontal song shelf.
 */

package io.github.lumine.melux.windows.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue

import androidx.compose.runtime.remember

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.MeluXIconResolver

import io.github.lumine.melux.windows.ui.ArtworkImage


import androidx.compose.foundation.lazy.items

val RecommendCardWidth: Dp = 240.dp
val RecommendCardHeight: Dp = 320.dp
val RecommendCardCornerRadius: Dp = 12.dp
val PlaylistCardSize: Dp = 180.dp
val PlaylistCardCornerRadius: Dp = 8.dp

/** One hairline that keeps bright covers from bleeding into the page background. */
@Composable
fun Modifier.homeArtworkBorder(shape: Shape): Modifier {
    val isDark = GlasmioTheme.colors.isDark
    return border(
        width = 0.5.dp,
        color = Color(0xFF8E8E93).copy(alpha = if (isDark) 0.30f else 0.12f),
        shape = shape,
    )
}

/** Play-count capsule overlaid on a cover, matching upstream's `Black@0.42` pill. */
@Composable
fun PlayCountBadge(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.42f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = MeluXIconResolver.resolve("play.fill"),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(9.dp),
        )
        Text(
            text = text,
            style = IosTypography.caption2.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
            maxLines = 1,
        )
    }
}

fun formatPlayCount(count: Long): String = when {
    count >= 100_000_000L -> "%.1f 亿".format(count / 100_000_000.0)
    count >= 10_000L -> "%.1f 万".format(count / 10_000.0)
    count > 0L -> count.toString()
    else -> ""
}

/**
 * Upstream [RecommendCard]: a 3:4 poster whose lower third continues the cover as a blurred,
 * darkened extension with the caption printed over it.
 */
@Composable
fun RecommendCard(
    artworkUrl: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
    showPlayIcon: Boolean = false,
    cardWidth: Dp = RecommendCardWidth,
    cardHeight: Dp = RecommendCardHeight,
) {
    val shape = ContinuousRoundedRectangle(RecommendCardCornerRadius)
    val clearHeight = cardWidth
    val bandHeight = (cardHeight - clearHeight).coerceAtLeast(56.dp)

    Box(
        modifier
            .size(cardWidth, cardHeight)
            .clip(shape)
            .homeArtworkBorder(shape)
            .background(Color(0xFF23242A))
            .clickable(enabled = !isLoading, onClick = onClick),
    ) {
        ArtworkImage(url = artworkUrl, size = clearHeight, corner = 0.dp)
        // Blurred continuation of the cover's bottom edge, then a readability scrim.
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(bandHeight).clipToBounds()) {
            ArtworkImage(
                url = artworkUrl,
                size = clearHeight,
                corner = 0.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .blur(22.dp, BlurredEdgeTreatment.Unbounded),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.10f), Color.Black.copy(alpha = 0.52f)),
                        ),
                    ),
            )
        }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = 14.dp, end = if (isLoading || showPlayIcon) 46.dp else 14.dp, bottom = 12.dp),
        ) {
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = IosTypography.footnote,
                    color = Color.White.copy(alpha = 0.82f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
            }
            Text(
                text = title,
                style = IosTypography.subheadline.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isLoading) {
            androidx.compose.material3.CircularProgressIndicator(
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 14.dp).size(22.dp),
                color = Color.White,
                strokeWidth = 2.dp,
            )
        } else if (showPlayIcon) {
            Box(
                Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MeluXIconResolver.resolve("play.fill"),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/** Upstream [PlaylistCard]: a bordered square cover with caption rows underneath. */
@Composable
fun PlaylistCard(
    title: String,
    artworkUrl: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    detail: String? = null,
    coverCaptions: List<String> = emptyList(),
    titleMaxLines: Int = 2,
    cardSize: Dp = PlaylistCardSize,
    circular: Boolean = false,
) {
    val colors = GlasmioTheme.colors
    val shape = if (circular) CircleShape else ContinuousRoundedRectangle(PlaylistCardCornerRadius)
    val captionShadow = remember {
        Shadow(color = Color.Black.copy(alpha = 0.70f), offset = Offset(1.5f, 1.5f), blurRadius = 4f)
    }
    Column(
        modifier
            .width(cardSize)
            .clip(ContinuousRoundedRectangle(PlaylistCardCornerRadius))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
    ) {
        Box(Modifier.size(cardSize).then(if (circular) Modifier else Modifier.homeArtworkBorder(shape))) {
            ArtworkImage(url = artworkUrl, size = cardSize, corner = if (circular) cardSize / 2 else PlaylistCardCornerRadius)
            if (coverCaptions.isNotEmpty() && !circular) {
                Column(Modifier.align(Alignment.BottomStart).padding(6.dp)) {
                    coverCaptions.forEach { caption ->
                        Text(
                            text = caption,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            style = IosTypography.caption2.copy(shadow = captionShadow),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (circular && subtitle.isNullOrBlank()) {
                // Artist tiles carry no caption; the cover is the whole mark.
            }
        }
        if (!circular) {
            Spacer(Modifier.height(7.dp))
            Text(
                text = title,
                style = IosTypography.footnote.copy(lineHeight = 18.sp, fontWeight = FontWeight.Medium),
                color = colors.content,
                maxLines = titleMaxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = IosTypography.footnote.copy(lineHeight = 18.sp),
                    color = colors.secondaryContent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (!detail.isNullOrBlank()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = MeluXIconResolver.resolve("headphones"),
                        contentDescription = null,
                        tint = colors.secondaryContent,
                        modifier = Modifier.size(12.dp),
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = detail,
                        style = IosTypography.caption2.copy(fontWeight = FontWeight.Bold),
                        color = colors.secondaryContent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(7.dp))
            Text(
                text = title,
                style = IosTypography.footnote.copy(lineHeight = 18.sp, fontWeight = FontWeight.Medium),
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Upstream [ThreeRowSongList]: a pager of columns, each holding up to three song rows separated by
 * inset hairlines. The next column peeks in so the row reads as horizontally scrollable.
 */
@Composable
fun ThreeRowSongList(
    tracks: List<Track>,
    onPlay: (index: Int) -> Unit,
    onMore: ((Track) -> Unit)? = null,
    modifier: Modifier = Modifier,
    columnWidth: Dp = 356.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 24.dp),
    currentTrackKey: String? = null,
    isPlaying: Boolean = false,
) {
    val columns = tracks.chunked(3)
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(columns) { column ->
            val columnIndex = columns.indexOf(column)
            Column(Modifier.width(columnWidth)) {
                column.forEachIndexed { rowIndex, track ->
                    HomeSongListRow(
                        track = track,
                        isCurrent = currentTrackKey != null && currentTrackKey == track.ref.cacheKey(),
                        isPlaying = isPlaying,
                        onPlay = { onPlay(columnIndex * 3 + rowIndex) },
                        onMore = onMore?.let { callback -> { callback(track) } },
                    )
                    if (rowIndex < column.lastIndex) {
                        Box(Modifier.fillMaxWidth().height(6.dp)) {
                            Box(
                                Modifier
                                    .align(Alignment.Center)
                                    .padding(start = 60.dp)
                                    .fillMaxWidth()
                                    .height(0.5.dp)
                                    .background(GlasmioTheme.colors.separator),
                            )
                        }
                    }
                }
            }
        }
    }
}


/** One song line inside a [ThreeRowSongList] column. */
@Composable
fun HomeSongListRow(
    track: Track,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onMore: (() -> Unit)? = null,
    coverSize: Dp = 48.dp,
) {
    val colors = GlasmioTheme.colors
    val shape = ContinuousRoundedRectangle(5.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(ContinuousRoundedRectangle(8.dp))
            .clickable(interactionSource = interactionSource, indication = null, onClick = onPlay),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(coverSize).clip(shape).homeArtworkBorder(shape)) {
            ArtworkImage(url = track.artworkUrl, size = coverSize, corner = 5.dp)
            if (isCurrent) {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isPlaying) {
                        AnimatedSoundWave(color = Color.White, bars = 5, modifier = Modifier.size(18.dp, 12.dp))
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            repeat(5) {
                                Box(Modifier.size(2.dp).clip(CircleShape).background(Color.White))
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = IosTypography.callout,
                color = if (isCurrent) colors.accent else colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.artists.joinToString(" / ") { it.name },
                style = IosTypography.footnote,
                color = colors.secondaryContent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onMore != null) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (hovered) colors.content.copy(alpha = 0.06f) else Color.Transparent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onMore,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MeluXIconResolver.resolve("ellipsis"),
                    contentDescription = "更多操作",
                    tint = colors.secondaryContent,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** Five-bar playback meter used on playing covers and queue rows. */
@Composable
fun AnimatedSoundWave(
    color: Color,
    modifier: Modifier = Modifier,
    bars: Int = 5,
) {
    val transition = rememberInfiniteTransition(label = "soundWave")
    Row(
        modifier,
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(1.5.dp, Alignment.CenterHorizontally),
    ) {
        repeat(bars) { index ->
            val phase by transition.animateFloat(
                initialValue = 0.28f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 520 + index * 90),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "bar$index",
            )
            Box(
                Modifier
                    .width(2.dp)
                    .fillMaxHeight(phase.coerceIn(0.2f, 1f))
                    .clip(CircleShape)
                    .background(color),
            )
        }
    }
}

/** Shimmer skeleton shown while a feed's first page loads. */
@Composable
fun HomeShimmer(contentPadding: PaddingValues = PaddingValues(24.dp)) {
    val colors = GlasmioTheme.colors
    val transition = rememberInfiniteTransition(label = "homeShimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.06f,
        targetValue = 0.16f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "shimmerAlpha",
    )
    val block = colors.content.copy(alpha = alpha)
    Column(
        Modifier.fillMaxWidth().padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        repeat(2) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.width(120.dp).height(18.dp).clip(ContinuousRoundedRectangle(6.dp)).background(block))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    repeat(3) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                Modifier
                                    .size(RecommendCardWidth, RecommendCardHeight)
                                    .clip(ContinuousRoundedRectangle(RecommendCardCornerRadius))
                                    .background(block),
                            )
                            Box(Modifier.width(140.dp).height(12.dp).clip(ContinuousRoundedRectangle(4.dp)).background(block))
                        }
                    }
                }
            }
        }
    }
}
