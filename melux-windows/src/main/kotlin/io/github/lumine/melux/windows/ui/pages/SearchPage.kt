/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Search: a glass search field with type filters, a landing page of recent searches and colourful
 * category cards, and results presented in iOS grouped cards with automatic paging.
 */

package io.github.lumine.melux.windows.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lumine.melux.core.model.ContentRef
import io.github.lumine.melux.core.model.ContentType
import io.github.lumine.melux.core.model.SourceItem
import io.github.lumine.melux.core.prefs.AppPreferences
import io.github.lumine.melux.glasmio.components.GlasmioGroupedList
import io.github.lumine.melux.glasmio.components.GlasmioListRow
import io.github.lumine.melux.glasmio.components.GlasmioSearchBar
import io.github.lumine.melux.glasmio.components.LiquidGlassSegmentedControl
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.CatalogRepository
import io.github.lumine.melux.windows.ui.ArtworkImage
import io.github.lumine.melux.windows.ui.LargePageTitle
import io.github.lumine.melux.windows.ui.LocalBackdrop
import io.github.lumine.melux.windows.ui.MeluXPinnedPage
import io.github.lumine.melux.windows.ui.components.GroupedTrackRow
import io.github.lumine.melux.windows.ui.components.PageFooter
import io.github.lumine.melux.windows.ui.components.PlaylistCard
import io.github.lumine.melux.windows.ui.components.SourceItemTile
import io.github.lumine.melux.windows.ui.components.browseTarget
import io.github.lumine.melux.windows.ui.components.cacheKey
import io.github.lumine.melux.windows.ui.components.formatDuration
import io.github.lumine.melux.windows.ui.components.rememberPages
import io.github.lumine.melux.windows.ui.components.rememberTrackMenu
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class SearchCategory(val label: String, val start: Color, val end: Color, val symbol: String)

private val categories = listOf(
    SearchCategory("华语流行", Color(0xFFFF5E62), Color(0xFFFF9966), "music.note"),
    SearchCategory("摇滚", Color(0xFF8E2DE2), Color(0xFF4A00E0), "waveform"),
    SearchCategory("电子", Color(0xFF00B4DB), Color(0xFF0083B0), "circlebadge.2"),
    SearchCategory("ACG", Color(0xFFEC008C), Color(0xFFFC6767), "sparkles"),
    SearchCategory("民谣", Color(0xFF11998E), Color(0xFF38EF7D), "safari"),
    SearchCategory("说唱", Color(0xFFF7971E), Color(0xFFFFD200), "waveform"),
    SearchCategory("R&B", Color(0xFF654EA3), Color(0xFFEAAFC8), "heart"),
    SearchCategory("轻音乐", Color(0xFF4CA1AF), Color(0xFFC4E0E5), "quote.bubble"),
    SearchCategory("古典", Color(0xFFB79891), Color(0xFF94716B), "music.note.list"),
    SearchCategory("爵士", Color(0xFF1F1C2C), Color(0xFF928DAB), "layers"),
    SearchCategory("影视原声", Color(0xFFC33764), Color(0xFF1D2671), "square.grid.2x2"),
    SearchCategory("排行榜", Color(0xFFFF416C), Color(0xFFFF4B2B), "headphones"),
)

private fun ContentType.label(): String = when (this) {
    ContentType.TRACK -> "单曲"
    ContentType.ALBUM -> "专辑"
    ContentType.ARTIST -> "歌手"
    ContentType.PLAYLIST -> "歌单"
}

@Composable
fun SearchPage(
    source: ScriptMusicProvider,
    catalog: CatalogRepository,
    preferences: AppPreferences,
    initialQuery: String,
    onOpen: (ContentRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    val backdrop = LocalBackdrop.current
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var committed by rememberSaveable { mutableStateOf(initialQuery) }
    var typeIndex by rememberSaveable { mutableIntStateOf(0) }
    val history by preferences.searchHistory.collectAsState(emptyList())
    val scope = rememberCoroutineScope()

    val types = remember(source.instanceId) {
        source.searchTypes.sortedBy { it.ordinal }.ifEmpty { listOf(ContentType.TRACK) }
    }
    val activeType = types.getOrElse(typeIndex.coerceIn(types.indices)) { ContentType.TRACK }

    MeluXPinnedPage(
        title = "搜索",
        backdrop = backdrop,
        scrollOffsetPx = { 0f },
        modifier = modifier,
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(start = insets.start, end = insets.end, top = insets.top)) {
            LargePageTitle(title = "搜索", scrollOffsetPx = { 0f }, subtitle = source.displayName)
            Spacer(Modifier.height(10.dp))
            GlasmioSearchBar(
                backdrop = backdrop,
                query = query,
                onQueryChange = { query = it },
                placeholder = "搜索歌曲、歌手、专辑或歌单",
                active = committed.isNotBlank() || query.isNotBlank(),
                onSearch = { value ->
                    committed = value.trim()
                    if (committed.isNotBlank()) {
                        scope.launch { preferences.addSearchHistory(committed) }
                    }
                },
                onClear = {
                    query = ""
                    committed = ""
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            LiquidGlassSegmentedControl(
                backdrop = backdrop,
                options = types.map { it.label() },
                selectedIndex = typeIndex.coerceIn(types.indices),
                onSelect = { typeIndex = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))

            if (committed.isBlank()) {
                SearchLanding(
                    history = history,
                    onPick = { value ->
                        query = value
                        committed = value
                        scope.launch { preferences.addSearchHistory(value) }
                    },
                    onRemove = { value -> scope.launch { preferences.removeSearchHistory(value) } },
                    onClearHistory = { scope.launch { preferences.clearSearchHistory() } },
                    bottom = insets.bottom,
                )
            } else {
                key(source.instanceId, committed, activeType) {
                    val pages = rememberPages<SourceItem> { page ->
                        if (page.offset == 0) delay(280)
                        catalog.search(source, committed, activeType, page)
                    }
                    SearchResults(pages, activeType, onOpen, insets.bottom)
                }
            }
        }
    }
}

@Composable
private fun SearchLanding(
    history: List<String>,
    onPick: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearHistory: () -> Unit,
    bottom: androidx.compose.ui.unit.Dp,
) {
    val colors = GlasmioTheme.colors
    val grid = rememberLazyGridState()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(176.dp),
        state = grid,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottom),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (history.isNotEmpty()) {
            item(key = "history-header", span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "最近搜索",
                        style = IosTypography.subheadline.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.secondaryContent,
                    )
                    Text(
                        text = "清空",
                        style = IosTypography.subheadline,
                        color = colors.accent,
                        modifier = Modifier.clickable(onClick = onClearHistory).padding(4.dp),
                    )
                }
            }
            item(key = "history-list", span = { GridItemSpan(maxLineSpan) }) {
                GlasmioGroupedList {
                    history.forEachIndexed { index, entry ->
                        GlasmioListRow(
                            title = entry,
                            systemName = "magnifyingglass",
                            showTopSeparator = index > 0,
                            showDisclosure = false,
                            trailing = {
                                Icon(
                                    imageVector = MeluXIconResolver.resolve("xmark"),
                                    contentDescription = "删除这条记录",
                                    tint = colors.tertiaryContent,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clickable { onRemove(entry) },
                                )
                            },
                            onClick = { onPick(entry) },
                        )
                    }
                }
            }
        }
        item(key = "category-header", span = { GridItemSpan(maxLineSpan) }) {
            Text(
                text = "浏览分类",
                style = IosTypography.subheadline.copy(fontWeight = FontWeight.SemiBold),
                color = colors.secondaryContent,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        items(categories, key = { it.label }) { category ->
            CategoryCard(category, onPick)
        }
    }
}

@Composable
private fun CategoryCard(category: SearchCategory, onPick: (String) -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1.72f)
            .clip(ContinuousRoundedRectangle(14.dp))
            .background(Brush.linearGradient(listOf(category.start, category.end)))
            .clickable { onPick(category.label) },
    ) {
        Icon(
            imageVector = MeluXIconResolver.resolve(category.symbol),
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.22f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(6.dp)
                .size(58.dp)
                .graphicsLayer {
                    rotationZ = -8f
                    translationX = 8f
                    translationY = 10f
                },
        )
        Text(
            text = category.label,
            style = IosTypography.headline.copy(fontWeight = FontWeight.Bold),
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 10.dp, end = 12.dp),
        )
    }
}

@Composable
private fun SearchResults(
    pages: io.github.lumine.melux.windows.ui.components.Pages<SourceItem>,
    type: ContentType,
    onOpen: (ContentRef) -> Unit,
    bottom: androidx.compose.ui.unit.Dp,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(pages.items.size, pages.hasMore) {
        if (pages.hasMore && pages.items.isNotEmpty()) pages.next()
    }
    if (type == ContentType.TRACK) {
        val tracks = remember(pages.items) {
            pages.items.mapNotNull { (it as? SourceItem.TrackItem)?.track }
        }
        val playTracks = io.github.lumine.melux.windows.ui.components.LocalPlayTracks.current
        val menu = rememberTrackMenu(0.dp, null)
        androidx.compose.foundation.lazy.LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottom),
        ) {
            item(key = "track-results-group") {
                GlasmioGroupedList {
                    tracks.forEachIndexed { index, track ->
                        GroupedTrackRow(
                            track = track,
                            showTopSeparator = index > 0,
                            onClick = { playTracks(tracks, index) },
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = formatDuration(track.durationMs),
                                        style = IosTypography.footnote,
                                        color = GlasmioTheme.colors.secondaryContent,
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Icon(
                                        imageVector = MeluXIconResolver.resolve("ellipsis"),
                                        contentDescription = "更多操作",
                                        tint = GlasmioTheme.colors.secondaryContent,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clickable { menu(track, androidx.compose.ui.geometry.Rect.Zero) },
                                    )
                                }
                            },
                        )
                    }
                }
            }
            item(key = "track-results-footer") { PageFooter(pages, "没有找到相关内容") }
        }
    } else {
        val gridState = rememberLazyGridState()
        LazyVerticalGrid(
            columns = GridCells.Adaptive(168.dp),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottom),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items(pages.items, key = { it.ref.cacheKey() }) { item ->
                when (item) {
                    is SourceItem.ArtistItem -> PlaylistCard(
                        title = item.artist.name,
                        artworkUrl = item.artist.artworkUrl,
                        cardSize = 164.dp,
                        circular = true,
                        onClick = { onOpen(item.ref) },
                    )

                    is SourceItem.AlbumItem -> PlaylistCard(
                        title = item.album.title,
                        artworkUrl = item.album.artworkUrl,
                        subtitle = item.album.artists.joinToString(" / ") { it.name }.takeIf(String::isNotBlank),
                        cardSize = 164.dp,
                        onClick = { onOpen(item.ref) },
                    )

                    else -> SourceItemTile(
                        item = item,
                        size = 164.dp,
                        onClick = item.ref.browseTarget()?.let { ref -> { onOpen(ref) } },
                    )
                }
            }
            item(key = "results-footer", span = { GridItemSpan(maxLineSpan) }) {
                PageFooter(pages, "没有找到相关内容")
            }
        }
    }
}
