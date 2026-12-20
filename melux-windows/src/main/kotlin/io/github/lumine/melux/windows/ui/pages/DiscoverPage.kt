/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * 浏览: category capsule chips above an adaptive cover grid.
 */

package io.github.lumine.melux.windows.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.ContentRef
import io.github.lumine.melux.core.model.FeedKind
import io.github.lumine.melux.core.model.SourceCategory
import io.github.lumine.melux.core.model.SourceFeedPage
import io.github.lumine.melux.core.model.SourceItem
import io.github.lumine.melux.core.model.SourcePage
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.CatalogRepository
import io.github.lumine.melux.windows.ui.LargePageTitle
import io.github.lumine.melux.windows.ui.LocalBackdrop
import io.github.lumine.melux.windows.ui.LocalBackdropRevision
import io.github.lumine.melux.windows.ui.MeluXPinnedPage
import io.github.lumine.melux.windows.ui.components.EmptyBlock
import io.github.lumine.melux.windows.ui.components.PageFooter
import io.github.lumine.melux.windows.ui.components.PlaylistCard
import io.github.lumine.melux.windows.ui.components.SourceItemTile
import io.github.lumine.melux.windows.ui.components.browseTarget
import io.github.lumine.melux.windows.ui.components.cacheKey
import io.github.lumine.melux.windows.ui.components.rememberPages

private sealed interface DiscoverItem {
    data class Source(val item: SourceItem) : DiscoverItem
    data class Card(val card: io.github.lumine.melux.core.model.SourceFeedCard) : DiscoverItem
}

@Composable
fun DiscoverPage(
    source: ScriptMusicProvider,
    catalog: CatalogRepository,
    onOpen: (ContentRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    val backdrop = LocalBackdrop.current
    val revision = LocalBackdropRevision.current
    if (FeedKind.DISCOVER !in source.feedKinds) {
        MeluXPinnedPage(
            title = "浏览",
            backdrop = backdrop,
            scrollOffsetPx = { 0f },
            modifier = modifier,
        ) { insets ->
            Box(Modifier.fillMaxSize().padding(start = insets.start, end = insets.end, top = insets.top, bottom = insets.bottom)) {
                EmptyBlock("当前音源不提供浏览推荐")
            }
        }
        return
    }

    var categoryIndex by rememberSaveable(source.instanceId) { mutableIntStateOf(0) }
    val categories = remember(source.instanceId) { mutableStateListOf<SourceCategory>() }

    key(source.instanceId) {
        val categoryId = categories.getOrNull(categoryIndex - 1)?.id
        val pages = rememberPages<DiscoverItem> { page ->
            val feed: SourceFeedPage = catalog.feed(source, FeedKind.DISCOVER, categoryId, page)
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
        val grid = rememberLazyGridState()
        androidx.compose.runtime.LaunchedEffect(pages.items.size) { revision.bump() }

        MeluXPinnedPage(
            title = "浏览",
            backdrop = backdrop,
            scrollOffsetPx = {
                val first = grid.layoutInfo.visibleItemsInfo.firstOrNull()
                when {
                    first == null -> 0f
                    first.index > 0 -> 999f
                    else -> -first.offset.y.toFloat()
                }
            },
            modifier = modifier,
        ) { insets ->
            LazyVerticalGrid(
                columns = GridCells.Adaptive(172.dp),
                state = grid,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = insets.start, end = insets.end, top = insets.top, bottom = insets.bottom),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item(key = "discover-title", span = { GridItemSpan(maxLineSpan) }) {
                    LargePageTitle(title = "浏览", scrollOffsetPx = { 0f }, subtitle = "按分类发现歌单与专辑")
                }
                if (categories.isNotEmpty()) {
                    item(key = "discover-chips", span = { GridItemSpan(maxLineSpan) }) {
                        LazyRow(
                            state = rememberLazyListState(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 2.dp),
                        ) {
                            val chips = listOf(SourceCategory("", "全部")) + categories
                            items(chips, key = { it.id.ifBlank { "all" } }) { chip ->
                                val selectedIndex = chips.indexOf(chip)
                                CategoryChip(
                                    label = chip.title,
                                    selected = selectedIndex == categoryIndex.coerceIn(0, categories.size),
                                    onClick = { categoryIndex = selectedIndex },
                                )
                            }
                        }
                    }
                }
                itemsIndexed(
                    items = pages.items,
                    key = { index, item ->
                        when (item) {
                            is DiscoverItem.Source -> "$index-${item.item.ref.cacheKey()}"
                            is DiscoverItem.Card -> "$index-card-${item.card.id}"
                        }
                    },
                ) { _, entry ->
                    when (entry) {
                        is DiscoverItem.Source -> {
                            val item = entry.item
                            SourceItemTile(
                                item = item,
                                size = 168.dp,
                                onClick = item.ref.browseTarget()?.let { ref -> { onOpen(ref) } },
                            )
                        }

                        is DiscoverItem.Card -> {
                            val card = entry.card
                            PlaylistCard(
                                title = card.title,
                                artworkUrl = card.artworkUrl,
                                subtitle = card.subtitle.takeIf(String::isNotBlank),
                                detail = card.detail,
                                coverCaptions = card.coverCaptions,
                                titleMaxLines = card.titleMaxLines.coerceIn(1, 3),
                                cardSize = 168.dp,
                                onClick = { card.target.browseTarget()?.let(onOpen) },
                            )
                        }
                    }
                }
                item(key = "discover-footer", span = { GridItemSpan(maxLineSpan) }) {
                    PageFooter(pages, "暂无可浏览内容")
                }
            }
        }
    }
}

@Composable
private fun CategoryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = GlasmioTheme.colors
    Text(
        text = label,
        style = IosTypography.subheadline.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
        color = if (selected) Color.White else colors.content,
        maxLines = 1,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) colors.accent else colors.elevatedBackground)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 15.dp, vertical = 7.dp),
    )
}
