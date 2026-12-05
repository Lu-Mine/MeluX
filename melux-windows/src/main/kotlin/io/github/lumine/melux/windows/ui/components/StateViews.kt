package io.github.lumine.melux.windows.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.windows.ui.WindowsIcons

@Composable
fun LoadingBlock(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            modifier = Modifier.size(22.dp),
            strokeWidth = 2.dp,
            color = GlasmioTheme.colors.secondaryContent,
        )
    }
}

@Composable
fun EmptyBlock(
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = GlasmioTheme.colors
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = text,
            style = GlasmioTheme.typography.bodyMedium,
            color = colors.secondaryContent,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            ActionButton(text = actionLabel, icon = WindowsIcons.person, onClick = onAction, prominent = true)
        }
    }
}

@Composable
fun ErrorBlock(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
) {
    val colors = GlasmioTheme.colors
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = io.github.lumine.melux.glasmio.core.MeluXIconResolver.resolve("exclamationmark.triangle"),
                contentDescription = null,
                tint = colors.destructive,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = message,
                style = GlasmioTheme.typography.bodyMedium,
                color = colors.secondaryContent,
                textAlign = TextAlign.Center,
            )
        }
        if (onRetry != null) {
            ActionButton(text = "重试", icon = WindowsIcons.retry, onClick = onRetry)
        }
    }
}

/** Footer of a paged list. Renders nothing when the list is complete. */
@Composable
fun LoadMoreRow(
    hasMore: Boolean,
    loading: Boolean,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!hasMore && !loading) return
    Box(
        modifier = modifier.fillMaxWidth().padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = GlasmioTheme.colors.secondaryContent,
            )
        } else {
            ActionButton(text = "加载更多", onClick = onLoadMore)
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = GlasmioTheme.typography.titleLarge,
        color = GlasmioTheme.colors.content,
        modifier = modifier.padding(bottom = 10.dp),
    )
}

@Composable
fun VerticalGap(height: Int) {
    Spacer(Modifier.height(height.dp))
}
