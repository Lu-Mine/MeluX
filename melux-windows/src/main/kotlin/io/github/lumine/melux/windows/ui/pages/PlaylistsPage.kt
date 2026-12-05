package io.github.lumine.melux.windows.ui.pages

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.*
import io.github.lumine.melux.glasmio.components.LiquidGlassSegmentedControl
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.CatalogRepository
import io.github.lumine.melux.windows.ui.*
import io.github.lumine.melux.windows.ui.components.*

private sealed interface DiscoverItem {
    data class Source(val item: SourceItem) : DiscoverItem
    data class Card(val card: SourceFeedCard) : DiscoverItem
}

@Composable
internal fun PlaylistsPage(source: ScriptMusicProvider, catalog: CatalogRepository, signedIn: Boolean, onLogin: (() -> Unit)?, onOpen: (ContentRef) -> Unit) {
    val insets = LocalContentInsets.current
    val tabs = buildList<Pair<String, LibraryCollection?>> {
        if (FeedKind.DISCOVER in source.feedKinds) add("发现" to null)
        if (LibraryCollection.CREATED_PLAYLISTS in source.collections) add("我创建的" to LibraryCollection.CREATED_PLAYLISTS)
        if (LibraryCollection.SAVED_PLAYLISTS in source.collections) add("我收藏的" to LibraryCollection.SAVED_PLAYLISTS)
    }
    if (tabs.isEmpty()) { EmptyBlock("当前音源不支持歌单浏览"); return }
    var index by rememberSaveable(source.instanceId) { mutableIntStateOf(0) }
    val selected = index.coerceIn(tabs.indices)
    val collection = tabs[selected].second
    var categoryIndex by rememberSaveable(source.instanceId) { mutableIntStateOf(0) }
    val categories = remember(source.instanceId) { mutableStateListOf<SourceCategory>() }
    Column(Modifier.fillMaxSize().padding(start = insets.start, end = insets.end, top = 12.dp)) {
        SectionTitle("歌单")
        if (tabs.size > 1) LiquidGlassSegmentedControl(LocalBackdrop.current, tabs.map { it.first }, selected, { index = it })
        Spacer(Modifier.height(16.dp))
        if (collection != null && !signedIn && onLogin != null) {
            EmptyBlock("登录后查看你的歌单", actionLabel = "登录", onAction = onLogin)
            return@Column
        }
        key(collection, categoryIndex) {
            val categoryId = categories.getOrNull(categoryIndex - 1)?.id
            val pages = rememberPages<DiscoverItem> { page ->
                if (collection != null) {
                    val result = catalog.library(source, collection, page)
                    SourcePage(result.items.map { DiscoverItem.Source(it) }, result.hasMore, result.nextCursor)
                } else {
                    val feed = catalog.feed(source, FeedKind.DISCOVER, categoryId, page)
                    if (page.offset == 0) {
                        categories.clear()
                        categories.addAll(feed.categories)
                        if (categoryIndex > categories.size) categoryIndex = 0
                    }
                    SourcePage(
                        feed.sections.flatMap { section ->
                            section.items.map { DiscoverItem.Source(it) } + section.cards.map { DiscoverItem.Card(it) }
                        },
                        feed.hasMore,
                        feed.nextCursor,
                    )
                }
            }
            if (collection == null && categories.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                LiquidGlassSegmentedControl(
                    LocalBackdrop.current,
                    listOf("全部") + categories.map { it.title },
                    categoryIndex.coerceIn(0, categories.size),
                    { categoryIndex = it },
                )
                Spacer(Modifier.height(12.dp))
            }
            val grid = rememberLazyGridState()
            TrackBackdropScroll(grid)
            LazyVerticalGrid(GridCells.Adaptive(152.dp), state = grid, horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(bottom = 36.dp)) {
                itemsIndexed(pages.items, key = { i, item ->
                    when (item) {
                        is DiscoverItem.Source -> "$i-${item.item.ref.cacheKey()}"
                        is DiscoverItem.Card -> "$i-card-${item.card.id}"
                    }
                }) { _, entry ->
                    when (entry) {
                        is DiscoverItem.Source -> {
                            val item = entry.item
                            SourceItemTile(item, 152.dp, item.ref.browseTarget()?.let { ref -> { onOpen(ref) } })
                        }
                        is DiscoverItem.Card -> {
                            val card = entry.card
                            FeedCardTile(card, 152.dp, card.target.browseTarget()?.let { ref -> { onOpen(ref) } })
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) { PageFooter(pages, "暂无可浏览内容") }
            }
        }
    }
}
