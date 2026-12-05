package io.github.lumine.melux.windows.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.ContentRef
import io.github.lumine.melux.core.model.FeedKind
import io.github.lumine.melux.core.model.PageRequest
import io.github.lumine.melux.core.model.SourceFeedLayout
import io.github.lumine.melux.core.model.SourceFeedSection
import io.github.lumine.melux.core.model.SourceItem
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.CatalogRepository
import io.github.lumine.melux.windows.ui.LocalBackdropRevision
import io.github.lumine.melux.windows.ui.LocalContentInsets
import io.github.lumine.melux.windows.ui.TrackBackdropScroll
import io.github.lumine.melux.windows.ui.components.EmptyBlock
import io.github.lumine.melux.windows.ui.components.ErrorBlock
import io.github.lumine.melux.windows.ui.components.FeedCardTile
import io.github.lumine.melux.windows.ui.components.LoadingBlock
import io.github.lumine.melux.windows.ui.components.SectionTitle
import io.github.lumine.melux.windows.ui.components.SourceItemTile
import io.github.lumine.melux.windows.ui.components.TrackRow
import io.github.lumine.melux.windows.ui.components.browseTarget
import io.github.lumine.melux.windows.ui.components.cacheKey
import io.github.lumine.melux.windows.ui.describeFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Immutable
private data class HomeState(
    val sections: List<SourceFeedSection> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val hasMore: Boolean = false,
    val nextCursor: String? = null,
    val loadingMore: Boolean = false,
    val nextOffset: Int = 30,
    val supported: Boolean = true,
)

private val HERO_TILE = 200.dp
private val TILE = 152.dp

/** 首页: `feed.home` rendered by the layout every section declares. */
@Composable
fun HomePage(
    provider: ScriptMusicProvider?,
    catalog: CatalogRepository,
    onOpen: (ContentRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    val insets = LocalContentInsets.current
    val revision = LocalBackdropRevision.current
    var state by remember { mutableStateOf(HomeState()) }
    var reloadToken by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    TrackBackdropScroll(listState)

    LaunchedEffect(provider?.instanceId, reloadToken) {
        val source = provider
        if (source == null) {
            state = HomeState(loading = false)
            return@LaunchedEffect
        }
        if (FeedKind.HOME !in source.feedKinds) {
            state = HomeState(loading = false, supported = false)
            return@LaunchedEffect
        }
        state = state.copy(loading = true, error = null)
        state = try {
            val page = catalog.feed(source, FeedKind.HOME)
            HomeState(sections = page.sections, loading = false, hasMore = page.hasMore, nextCursor = page.nextCursor)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            HomeState(loading = false, error = describeFailure(error))
        }
    }

    LaunchedEffect(state) { revision.bump() }

    val loadMore: () -> Unit = {
        val source = provider
        if (source != null && state.hasMore && !state.loadingMore) {
            val previous = state
            state = previous.copy(loadingMore = true, error = null)
            scope.launch {
                try {
                    val page = catalog.feed(source, FeedKind.HOME, page = PageRequest(previous.nextOffset, 30, previous.nextCursor))
                    val mergedById = LinkedHashMap<String, SourceFeedSection>()
                    (previous.sections + page.sections).forEach { section ->
                        val existing = mergedById[section.id]
                        mergedById[section.id] = if (existing == null) section else existing.copy(
                            items = existing.items + section.items,
                            cards = existing.cards + section.cards,
                        )
                    }
                    state = previous.copy(sections = mergedById.values.toList(), hasMore = page.hasMore, nextCursor = page.nextCursor, loadingMore = false, nextOffset = previous.nextOffset + 30)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    state = previous.copy(error = describeFailure(error), loadingMore = false)
                }
            }
        }
    }

    val error = state.error
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = insets.start, end = insets.end, top = 12.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp),
    ) {
        when {
            state.loading -> item(key = "home-loading", contentType = "state") { LoadingBlock() }
            error != null && state.sections.isEmpty() -> item(key = "home-error", contentType = "state") {
                ErrorBlock(error, onRetry = { reloadToken++ })
            }
            !state.supported -> item(key = "home-unsupported", contentType = "state") {
                EmptyBlock("当前音源不提供首页推荐；可在侧边栏打开歌单或搜索")
            }
            state.sections.isEmpty() && !state.hasMore -> item(key = "home-empty", contentType = "state") {
                EmptyBlock("这个音源暂时没有首页内容")
            }
            else -> {
                state.sections.forEachIndexed { index, section ->
                    item(key = "section-$index-${section.id}", contentType = section.layout.name) {
                        HomeSection(section = section, onOpen = onOpen)
                    }
                }
                item(key = "home-more", contentType = "more") {
                    when {
                        error != null -> ErrorBlock(error, onRetry = if (state.sections.isEmpty()) ({ reloadToken++; Unit }) else loadMore)
                        state.hasMore || state.loadingMore -> io.github.lumine.melux.windows.ui.components.LoadMoreRow(state.hasMore, state.loadingMore, loadMore)
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeSection(section: SourceFeedSection, onOpen: (ContentRef) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (section.title.isNotBlank()) SectionTitle(section.title)
        when (section.layout) {
            SourceFeedLayout.TRACKS -> Column {
                section.items.forEach { item ->
                    val track = (item as? SourceItem.TrackItem)?.track ?: return@forEach
                    TrackRow(track)
                }
            }
            SourceFeedLayout.GRID -> TileGrid(section, onOpen)
            else -> TileShelf(section, onOpen)
        }
    }
}

@Composable
private fun TileShelf(section: SourceFeedSection, onOpen: (ContentRef) -> Unit) {
    val size = if (section.layout == SourceFeedLayout.HERO) HERO_TILE else TILE
    val rowState = rememberLazyListState()
    TrackBackdropScroll(rowState)
    LazyRow(
        state = rowState,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(end = 8.dp),
    ) {
        if (section.cards.isNotEmpty()) {
            itemsIndexed(
                items = section.cards,
                key = { index, card -> "$index-${card.id}" },
                contentType = { _, _ -> "feed-card" },
            ) { _, card ->
                FeedCardTile(card, size, card.target.browseTarget()?.let { ref -> { onOpen(ref) } })
            }
        } else {
            itemsIndexed(
                items = section.items,
                key = { index, item -> "$index-${item.ref.cacheKey()}" },
                contentType = { _, item -> item.ref::class.simpleName },
            ) { _, item ->
                SourceItemTile(item, size, item.ref.browseTarget()?.let { ref -> { onOpen(ref) } })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TileGrid(section: SourceFeedSection, onOpen: (ContentRef) -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (section.cards.isNotEmpty()) {
            section.cards.forEach { card ->
                FeedCardTile(card, TILE, card.target.browseTarget()?.let { ref -> { onOpen(ref) } })
            }
        } else {
            section.items.forEach { item ->
                SourceItemTile(item, TILE, item.ref.browseTarget()?.let { ref -> { onOpen(ref) } })
            }
        }
    }
}
