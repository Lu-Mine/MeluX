/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Catalog rows and tiles. Album pages use the numbered, cover-less treatment; playlists, search
 * results and library lists use the wide cover row with the album column when there is room.
 */

package io.github.lumine.melux.windows.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lumine.melux.core.db.LikeEntity
import io.github.lumine.melux.core.db.TrackKeys
import io.github.lumine.melux.core.model.ContentRef
import io.github.lumine.melux.core.model.ContentRefKey
import io.github.lumine.melux.core.model.SourceFeedCard
import io.github.lumine.melux.core.model.SourceFeedTarget
import io.github.lumine.melux.core.model.SourceItem
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.core.model.TrackRef
import io.github.lumine.melux.glasmio.components.GlasmioGroupedList
import io.github.lumine.melux.glasmio.components.GlasmioListRow
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.glasmio.overlay.LiquidMenuItem
import io.github.lumine.melux.glasmio.overlay.LocalGlasmioOverlayController
import io.github.lumine.melux.playback.PlaybackCoordinator
import io.github.lumine.melux.windows.data.toEntity
import io.github.lumine.melux.windows.ui.ArtworkImage
import io.github.lumine.melux.windows.ui.LocalLikeDao
import io.github.lumine.melux.windows.ui.LocalOpenContent
import io.github.lumine.melux.windows.ui.LocalPlaybackCoordinator
import io.github.lumine.melux.windows.ui.LocalTrackDao
import kotlinx.coroutines.launch

/**
 * Callback provided by the shell so any track row or list can start playback: a single track, or a
 * whole list starting at an index.
 */
val LocalPlayTracks = staticCompositionLocalOf<(tracks: List<Track>, startIndex: Int) -> Unit> {
    { _, _ -> }
}

/** Active playing track key (`ContentRefKey.encode`) for subtle highlight on matching rows. */
val LocalCurrentTrackKey = staticCompositionLocalOf<String?> { null }

/** True while playback is actually running, so rows can show the meter instead of static dots. */
val LocalIsPlaying = staticCompositionLocalOf { false }

/** Phase 1 browses catalog content only; route, radio and queue targets stay inert. */
internal fun SourceFeedTarget.browseTarget(): ContentRef? = (this as? SourceFeedTarget.Content)?.ref

internal fun ContentRef.browseTarget(): ContentRef? = takeUnless { it is TrackRef }

internal fun ContentRef.cacheKey(): String = ContentRefKey.encode(providerId, contentId)

fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "--:--"
    val totalSeconds = durationMs / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

fun Track.artistLine(): String = artists.joinToString(" / ") { it.name }

fun Track.subtitle(): String {
    val artistsText = artistLine()
    val albumTitle = album.title
    return when {
        artistsText.isBlank() -> albumTitle
        albumTitle.isBlank() -> artistsText
        else -> "$artistsText · $albumTitle"
    }
}

/** Observes whether [track] is in the locally liked set. */
@Composable
fun rememberIsLiked(track: Track): Boolean {
    val likeDao = LocalLikeDao.current ?: return false
    val key = remember(track.ref) { TrackKeys.of(track.ref.providerId, track.ref.trackId) }
    var liked by remember(key) { mutableStateOf(false) }
    LaunchedEffect(likeDao, key) {
        likeDao.observeIsLiked(key).collect { liked = it }
    }
    return liked
}


/**
 * The one song row used by playlists, search results and the library.
 *
 * With [showArtwork] the row leads with a cover and, when the pane is wide enough, splits artist and
 * album into their own optical columns. Without it the row is the album treatment: a centred track
 * number that becomes a playback meter for the current song.
 */
@Composable
fun DetailTrackRow(
    track: Track,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    trackNumber: Int? = null,
    showArtwork: Boolean = true,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    showDuration: Boolean = true,
    onMoreClick: (() -> Unit)? = null,
) {
    val colors = GlasmioTheme.colors
    val liked = rememberIsLiked(track)
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wide = showArtwork && maxWidth >= 760.dp
        Row(
            Modifier
                .fillMaxWidth()
                .height(if (showArtwork) 60.dp else 52.dp)
                .clip(ContinuousRoundedRectangle(8.dp))
                .background(
                    when {
                        isCurrent -> colors.accent.copy(alpha = if (colors.isDark) 0.14f else 0.10f)
                        hovered -> colors.content.copy(alpha = 0.045f)
                        else -> Color.Transparent
                    },
                )
                .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showArtwork) {
                if (liked) {
                    Icon(
                        imageVector = MeluXIconResolver.resolve("star.fill"),
                        contentDescription = "已喜欢",
                        tint = colors.secondaryContent,
                        modifier = Modifier.size(10.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                ArtworkImage(url = track.artworkUrl, size = 46.dp, corner = 5.dp)
                Spacer(Modifier.width(12.dp))
            } else {
                Box(Modifier.width(32.dp), contentAlignment = Alignment.Center) {
                    when {
                        isCurrent && isPlaying -> AnimatedSoundWave(
                            color = colors.accent,
                            modifier = Modifier.size(18.dp, 14.dp),
                        )

                        isCurrent -> Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            repeat(5) {
                                Box(Modifier.size(2.5.dp).clip(CircleShape).background(colors.accent))
                            }
                        }

                        else -> Text(
                            text = (trackNumber ?: 0).toString(),
                            style = IosTypography.body,
                            color = colors.secondaryContent,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
            }

            Column(Modifier.weight(if (wide) 1.4f else 1f)) {
                Text(
                    text = track.title,
                    style = IosTypography.callout,
                    color = if (isCurrent) colors.accent else colors.content,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.artistLine(),
                    style = IosTypography.footnote,
                    color = colors.secondaryContent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (wide) {
                val open = LocalOpenContent.current
                Text(
                    text = track.album.title,
                    style = IosTypography.footnote,
                    color = colors.secondaryContent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 16.dp)
                        .then(
                            track.album.ref?.let { ref ->
                                Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { open(ref) }
                            } ?: Modifier,
                        ),
                )
            }

            if (showDuration) {
                Text(
                    text = formatDuration(track.durationMs),
                    style = IosTypography.footnote,
                    color = colors.secondaryContent,
                    maxLines = 1,
                    modifier = Modifier.widthIn(min = 48.dp).padding(start = 12.dp),
                )
            }

            if (onMoreClick != null) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(if (hovered) colors.content.copy(alpha = 0.06f) else Color.Transparent)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onMoreClick,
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
}

/** Hairline between rows in a detail list. */
@Composable
fun DetailTrackDivider(showArtwork: Boolean = true, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(0.5.dp).padding(start = if (showArtwork) 74.dp else 58.dp)) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(GlasmioTheme.colors.separator))
    }
}

/**
 * Track action menu anchored to the overlay host. Returns a `(Track) -> Unit` the caller can hand to
 * any row's `ellipsis` button.
 */
@Composable
fun rememberTrackMenu(anchor: Dp, playback: PlaybackCoordinator?): (Track, androidx.compose.ui.geometry.Rect) -> Unit {
    val overlay = LocalGlasmioOverlayController.current
    val open = LocalOpenContent.current
    val likeDao = LocalLikeDao.current
    val trackDao = LocalTrackDao.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    return remember(overlay, open, likeDao, trackDao, clipboard, playback, anchor) {
        { track: Track, bounds: androidx.compose.ui.geometry.Rect ->
            val key = TrackKeys.of(track.ref.providerId, track.ref.trackId)
            overlay.showLiquidDropdown(
                anchorBoundsInRoot = bounds,
                width = 238.dp,
                items = buildList {
                    add(
                        LiquidMenuItem(title = "下一首播放", symbolName = "list.bullet") {
                            playback?.enqueueNext(track)
                        },
                    )
                    add(
                        LiquidMenuItem(title = "加入播放队列", symbolName = "line.3.horizontal") {
                            playback?.appendToQueue(track)
                        },
                    )
                    add(
                        LiquidMenuItem(title = "喜欢 / 取消喜欢", symbolName = "heart") {
                            scope.launch {
                                val dao = likeDao ?: return@launch
                                val alreadyLiked = runCatching { dao.byTrackKey(key) }.getOrNull() != null
                                if (alreadyLiked) {
                                    runCatching { dao.delete(key) }
                                } else {
                                    runCatching {
                                        trackDao?.upsert(listOf(track.toEntity()))
                                        dao.upsert(
                                            LikeEntity(
                                                trackKey = key,
                                                providerId = track.ref.providerId,
                                                trackId = track.ref.trackId,
                                                likedAt = System.currentTimeMillis(),
                                            ),
                                        )
                                    }
                                }
                            }
                        },
                    )
                    track.album.ref?.let { ref ->
                        add(
                            LiquidMenuItem(title = "查看专辑", symbolName = "music.note.square.stack.fill") {
                                open(ref)
                            },
                        )
                    }
                    track.artists.firstOrNull()?.ref?.let { ref ->
                        add(
                            LiquidMenuItem(title = "查看歌手", symbolName = "person.crop.circle") {
                                open(ref)
                            },
                        )
                    }
                    add(
                        LiquidMenuItem(title = "复制歌曲名称", symbolName = "rectangle.stack") {
                            clipboard.setText(AnnotatedString(track.title))
                        },
                    )
                },
            )
        }
    }
}


/** Grid tile for a playlist / album / artist item. */
@Composable
fun SourceItemTile(
    item: SourceItem,
    size: Dp = PlaylistCardSize,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    when (item) {
        is SourceItem.TrackItem -> DetailTrackRow(
            track = item.track,
            modifier = modifier,
            onClick = { onClick?.invoke() },
        )

        is SourceItem.PlaylistItem -> PlaylistCard(
            title = item.playlist.title,
            artworkUrl = item.playlist.artworkUrl,
            subtitle = item.playlist.creatorName.takeIf(String::isNotBlank),
            detail = item.playlist.playCount?.let(::formatPlayCount),
            onClick = { onClick?.invoke() },
            cardSize = size,
            modifier = modifier,
        )

        is SourceItem.AlbumItem -> PlaylistCard(
            title = item.album.title,
            artworkUrl = item.album.artworkUrl,
            subtitle = item.album.artists.joinToString(" / ") { it.name }.takeIf(String::isNotBlank),
            onClick = { onClick?.invoke() },
            cardSize = size,
            modifier = modifier,
        )

        is SourceItem.ArtistItem -> PlaylistCard(
            title = item.artist.name,
            artworkUrl = item.artist.artworkUrl,
            onClick = { onClick?.invoke() },
            cardSize = size,
            modifier = modifier,
            circular = true,
        )
    }
}

/** Feed card either renders as a poster (HERO) or as a square item tile. */
@Composable
fun FeedCardTile(
    card: SourceFeedCard,
    size: Dp,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    hero: Boolean = false,
) {
    if (hero) {
        RecommendCard(
            artworkUrl = card.artworkUrl,
            title = card.title,
            subtitle = card.subtitle.ifBlank { card.detail.orEmpty() },
            onClick = { onClick?.invoke() },
            modifier = modifier,
        )
    } else {
        PlaylistCard(
            title = card.title,
            artworkUrl = card.artworkUrl,
            subtitle = card.subtitle.takeIf(String::isNotBlank),
            detail = card.detail,
            coverCaptions = card.coverCaptions,
            titleMaxLines = card.titleMaxLines.coerceIn(1, 3),
            onClick = { onClick?.invoke() },
            cardSize = size,
            modifier = modifier,
        )
    }
}

/** Section caption above a feed row. */
@Composable
fun FeedSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = IosTypography.title2.copy(fontWeight = FontWeight.Bold),
        color = GlasmioTheme.colors.content,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(bottom = 10.dp),
    )
}

/** Grouped-list wrapped track row, for search results and library lists. */
@Composable
fun GroupedTrackRow(
    track: Track,
    showTopSeparator: Boolean,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    GlasmioListRow(
        title = track.title,
        subtitle = track.artistLine().takeIf(String::isNotBlank),
        showTopSeparator = showTopSeparator,
        leading = { ArtworkImage(url = track.artworkUrl, size = 44.dp, corner = 10.dp) },
        trailing = trailing,
        onClick = onClick,
    )
}
