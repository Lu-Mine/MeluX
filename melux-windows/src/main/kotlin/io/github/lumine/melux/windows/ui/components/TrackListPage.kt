package io.github.lumine.melux.windows.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.windows.ui.LocalContentInsets
import io.github.lumine.melux.windows.ui.TrackBackdropScroll

/**
 * The one paged track list every detail page uses: header first, then stable-keyed rows and a
 * single load-more footer.
 */
@Composable
fun TrackListPage(
    tracks: List<Track>,
    hasMore: Boolean,
    loadingMore: Boolean,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit,
) {
    val insets = LocalContentInsets.current
    val listState = rememberLazyListState()
    TrackBackdropScroll(listState)
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = insets.start, end = insets.end, top = 12.dp, bottom = 36.dp),
    ) {
        item(key = "detail-header", contentType = "detail-header") { header() }
        itemsIndexed(
            items = tracks,
            key = { index, track -> "$index-${track.ref.cacheKey()}" },
            contentType = { _, _ -> "track" },
        ) { _, track ->
            TrackRow(track)
        }
        item(key = "detail-more", contentType = "more") {
            LoadMoreRow(hasMore = hasMore, loading = loadingMore, onLoadMore = onLoadMore)
        }
    }
}
