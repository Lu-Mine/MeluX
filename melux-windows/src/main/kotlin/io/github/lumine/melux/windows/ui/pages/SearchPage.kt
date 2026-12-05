package io.github.lumine.melux.windows.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import io.github.lumine.melux.windows.ui.components.Pages
import io.github.lumine.melux.windows.ui.components.PageFooter
import io.github.lumine.melux.windows.ui.components.rememberPages
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.ContentRef
import io.github.lumine.melux.core.model.ContentType
import io.github.lumine.melux.core.model.PageRequest
import io.github.lumine.melux.core.model.SourceItem
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.CatalogRepository
import io.github.lumine.melux.windows.ui.LocalBackdrop
import io.github.lumine.melux.windows.ui.LocalBackdropRevision
import io.github.lumine.melux.windows.ui.LocalContentInsets
import io.github.lumine.melux.windows.ui.TrackBackdropScroll
import io.github.lumine.melux.windows.ui.WindowsIcons
import io.github.lumine.melux.windows.ui.components.EmptyBlock
import io.github.lumine.melux.windows.ui.components.ErrorBlock
import io.github.lumine.melux.windows.ui.components.LoadMoreRow
import io.github.lumine.melux.windows.ui.components.LoadingBlock
import io.github.lumine.melux.windows.ui.components.SourceItemTile
import io.github.lumine.melux.windows.ui.components.TextField
import io.github.lumine.melux.windows.ui.components.TrackRow
import io.github.lumine.melux.windows.ui.components.browseTarget
import io.github.lumine.melux.windows.ui.components.cacheKey
import io.github.lumine.melux.windows.ui.describeFailure
import io.github.lumine.melux.glasmio.components.LiquidGlassSegmentedControl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val PAGE_SIZE = 30
private const val DEBOUNCE_MS = 350L

private fun ContentType.label(): String = when (this) {
    ContentType.TRACK -> "单曲"
    ContentType.ALBUM -> "专辑"
    ContentType.ARTIST -> "歌手"
    ContentType.PLAYLIST -> "歌单"
}

/** 搜索: typed search limited to what the source declares, paged through `PageRequest`. */
@Composable
fun SearchPage(
    provider: ScriptMusicProvider?,
    catalog: CatalogRepository,
    onOpen: (ContentRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    val insets = LocalContentInsets.current
    val backdrop = LocalBackdrop.current
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var selectedType by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<ContentType?>(null) }

    val types = remember(provider?.instanceId, provider?.status) {
        provider?.takeIf { io.github.lumine.melux.core.model.SourceCapability.SEARCH in it.capabilities }
            ?.searchTypes?.sortedBy { it.ordinal }.orEmpty()
    }
    val activeType = selectedType?.takeIf { it in types } ?: types.firstOrNull()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(start = insets.start, end = insets.end, top = 12.dp),
    ) {
        TextField(
            value = query,
            onValueChange = { query = it },
            placeholder = if (types.isEmpty()) "当前音源不支持搜索" else "搜索歌曲、专辑、歌手或歌单",
            leadingIcon = WindowsIcons.search,
            modifier = Modifier.fillMaxWidth(),
        )
        if (types.size > 1 && activeType != null) {
            Spacer(Modifier.height(12.dp))
            LiquidGlassSegmentedControl(
                backdrop = backdrop,
                options = types.map { it.label() },
                selectedIndex = types.indexOf(activeType),
                onSelect = { selectedType = types[it] },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(16.dp))

        when {
            activeType == null || provider == null -> EmptyBlock("当前音源不支持搜索")
            query.isBlank() -> EmptyBlock("输入关键词开始搜索")
            else -> key(provider, query.trim(), activeType) {
                val state = rememberPages { page ->
                    if (page.offset == 0) delay(DEBOUNCE_MS)
                    catalog.search(provider, query.trim(), activeType, page)
                }
                if (activeType == ContentType.TRACK) TrackResults(state) else TileResults(state, onOpen)
            }
        }
    }
}

@Composable
private fun TrackResults(state: Pages<SourceItem>) {
    val listState = rememberLazyListState()
    TrackBackdropScroll(listState)
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 36.dp),
    ) {
        itemsIndexed(
            items = state.items,
            key = { index, item -> "$index-${item.ref.cacheKey()}" },
            contentType = { _, _ -> "search-track" },
        ) { _, item ->
            val track = (item as? SourceItem.TrackItem)?.track
            if (track != null) TrackRow(track)
        }
        item(key = "search-more", contentType = "more") {
            PageFooter(state, "没有找到相关内容")
        }
    }
}

@Composable
private fun TileResults(state: Pages<SourceItem>, onOpen: (ContentRef) -> Unit) {
    val gridState = rememberLazyGridState()
    TrackBackdropScroll(gridState)
    LazyVerticalGrid(
        columns = GridCells.Adaptive(152.dp),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        contentPadding = PaddingValues(bottom = 36.dp),
    ) {
        itemsIndexed(
            items = state.items,
            key = { index, item -> "$index-${item.ref.cacheKey()}" },
            contentType = { _, _ -> "search-tile" },
        ) { _, item ->
            SourceItemTile(item, 152.dp, item.ref.browseTarget()?.let { ref -> { onOpen(ref) } })
        }
        item(key = "search-more", contentType = "more", span = { GridItemSpan(maxLineSpan) }) {
            PageFooter(state, "没有找到相关内容")
        }
    }
}
