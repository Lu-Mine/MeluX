package io.github.lumine.melux.windows.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.windows.ui.ArtworkImage

/** Header of a playlist, album or artist page. Stacks vertically when the window gets narrow. */
@Composable
fun DetailHeader(
    title: String,
    subtitle: String,
    artworkUrl: String,
    meta: String,
    description: String?,
    modifier: Modifier = Modifier,
    circular: Boolean = false,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val wide = maxWidth >= 560.dp
        val coverSize = if (wide) 168.dp else 132.dp
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                ArtworkImage(url = artworkUrl, size = coverSize, corner = if (circular) coverSize / 2 else 14.dp)
                HeaderText(
                    title = title,
                    subtitle = subtitle,
                    meta = meta,
                    description = description,
                    modifier = Modifier.weight(1f).align(Alignment.CenterVertically),
                )
            }
        } else {
            Column {
                ArtworkImage(url = artworkUrl, size = coverSize, corner = if (circular) coverSize / 2 else 14.dp)
                Spacer(Modifier.height(14.dp))
                HeaderText(title = title, subtitle = subtitle, meta = meta, description = description)
            }
        }
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun HeaderText(
    title: String,
    subtitle: String,
    meta: String,
    description: String?,
    modifier: Modifier = Modifier,
) {
    val colors = GlasmioTheme.colors
    Column(modifier = modifier) {
        Text(
            text = title,
            style = GlasmioTheme.typography.headlineMedium,
            color = colors.content,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = GlasmioTheme.typography.bodyMedium,
                color = colors.secondaryContent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (meta.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(text = meta, style = GlasmioTheme.typography.labelMedium, color = colors.tertiaryContent)
        }
        if (!description.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = description,
                style = GlasmioTheme.typography.bodySmall,
                color = colors.secondaryContent,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** One quiet line that explains where the rows on screen came from. */
@Composable
fun NoticeLine(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = GlasmioTheme.typography.labelMedium,
        color = GlasmioTheme.colors.tertiaryContent,
        modifier = modifier.padding(bottom = 10.dp),
    )
}
