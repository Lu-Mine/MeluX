package io.github.lumine.melux.windows.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.ContentRef
import io.github.lumine.melux.core.model.ContentRefKey
import io.github.lumine.melux.core.model.SourceFeedCard
import io.github.lumine.melux.core.model.SourceFeedTarget
import io.github.lumine.melux.core.model.SourceItem
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.core.model.TrackRef
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.windows.ui.ArtworkImage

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

fun Track.subtitle(): String {
    val artists = artists.joinToString(" / ") { it.name }
    val album = album.title
    return when {
        artists.isBlank() -> album
        album.isBlank() -> artists
        else -> "$artists · $album"
    }
}

/**
 * Phase 1 browses only: a track row has no playback action, so it is not clickable.
 */
@Composable
fun TrackRow(track: Track, modifier: Modifier = Modifier) {
    val colors = GlasmioTheme.colors
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ArtworkImage(url = track.artworkUrl, size = 44.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = GlasmioTheme.typography.bodyLarge,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.subtitle(),
                style = GlasmioTheme.typography.bodySmall,
                color = colors.secondaryContent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = formatDuration(track.durationMs),
            style = GlasmioTheme.typography.labelMedium,
            color = colors.tertiaryContent,
        )
    }
}

@Composable
fun MediaTile(
    title: String,
    subtitle: String,
    artworkUrl: String,
    size: Dp,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    circular: Boolean = false,
    titleMaxLines: Int = 2,
) {
    val colors = GlasmioTheme.colors
    Column(
        modifier = modifier
            .width(size)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        ArtworkImage(
            url = artworkUrl,
            size = size,
            corner = if (circular) size / 2 else 12.dp,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = title,
            style = GlasmioTheme.typography.titleSmall,
            color = colors.content,
            maxLines = titleMaxLines,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = GlasmioTheme.typography.bodySmall,
                color = colors.secondaryContent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun SourceItemTile(item: SourceItem, size: Dp, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    when (item) {
        is SourceItem.TrackItem -> TrackRow(item.track, modifier)
        is SourceItem.PlaylistItem -> MediaTile(
            title = item.playlist.title,
            subtitle = item.playlist.subtitle ?: item.playlist.creatorName,
            artworkUrl = item.playlist.artworkUrl,
            size = size,
            onClick = onClick,
            modifier = modifier,
        )
        is SourceItem.AlbumItem -> MediaTile(
            title = item.album.title,
            subtitle = item.album.artists.joinToString(" / ") { it.name },
            artworkUrl = item.album.artworkUrl,
            size = size,
            onClick = onClick,
            modifier = modifier,
        )
        is SourceItem.ArtistItem -> MediaTile(
            title = item.artist.name,
            subtitle = item.artist.alternateNames.firstOrNull().orEmpty(),
            artworkUrl = item.artist.artworkUrl,
            size = size,
            onClick = onClick,
            modifier = modifier,
            circular = true,
        )
    }
}

@Composable
fun FeedCardTile(card: SourceFeedCard, size: Dp, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    MediaTile(
        title = card.title,
        subtitle = card.subtitle.ifBlank { card.detail.orEmpty() },
        artworkUrl = card.artworkUrl,
        size = size,
        onClick = onClick,
        modifier = modifier,
        titleMaxLines = card.titleMaxLines.coerceIn(1, 3),
    )
}
