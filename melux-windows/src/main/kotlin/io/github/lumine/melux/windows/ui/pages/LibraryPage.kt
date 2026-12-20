/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * 资料库: liked tracks, playlists, albums and recent plays behind one segmented control, with the
 * inline search field and quick "play all / shuffle" rows.
 */

package io.github.lumine.melux.windows.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.ContentRef
import io.github.lumine.melux.core.model.LibraryCollection
import io.github.lumine.melux.core.model.SourceAccount
import io.github.lumine.melux.core.model.SourceItem
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.glasmio.components.GlasmioGroupedList
import io.github.lumine.melux.glasmio.components.GlasmioListRow
import io.github.lumine.melux.glasmio.components.GlasmioSearchBar
import io.github.lumine.melux.glasmio.components.LiquidGlassSegmentedControl
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.CatalogRepository
import io.github.lumine.melux.windows.data.toTrack
import io.github.lumine.melux.windows.di.AppDependencies
import io.github.lumine.melux.windows.nav.LibraryCategory
import io.github.lumine.melux.windows.ui.LargePageTitle
import io.github.lumine.melux.windows.ui.LocalBackdrop
import io.github.lumine.melux.windows.ui.MeluXPinnedPage
import io.github.lumine.melux.windows.ui.components.DetailTrackDivider
import io.github.lumine.melux.windows.ui.components.DetailTrackRow
import io.github.lumine.melux.windows.ui.components.EmptyBlock
import io.github.lumine.melux.windows.ui.components.LoadingBlock
import io.github.lumine.melux.windows.ui.components.LocalCurrentTrackKey
import io.github.lumine.melux.windows.ui.components.LocalIsPlaying
import io.github.lumine.melux.windows.ui.components.LocalPlayTracks
import io.github.lumine.melux.windows.ui.components.PageFooter
import io.github.lumine.melux.windows.ui.components.SourceItemTile
import io.github.lumine.melux.windows.ui.components.artistLine
import io.github.lumine.melux.windows.ui.components.browseTarget
import io.github.lumine.melux.windows.ui.components.cacheKey
import io.github.lumine.melux.windows.ui.components.rememberPages
import kotlinx.coroutines.launch

@Composable
fun LibraryPage(
    source: ScriptMusicProvider,
    catalog: CatalogRepository,
    deps: AppDependencies,
    category: LibraryCategory,
    onOpen: (ContentRef) -> Unit,
    onOpenAccount: () -> Unit,
    account: SourceAccount?,
    modifier: Modifier = Modifier,
) {
    val backdrop = LocalBackdrop.current
    val tabs = LibraryCategory.entries
    var selected by rememberSaveable(source.instanceId) { mutableIntStateOf(tabs.indexOf(category).coerceAtLeast(0)) }
    var query by rememberSaveable { mutableStateOf("") }
    val active = tabs[selected.coerceIn(tabs.indices)]

    MeluXPinnedPage(
        title = "资料库",
        backdrop = backdrop,
        scrollOffsetPx = { 0f },
        modifier = modifier,
    ) { insets ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(start = insets.start, end = insets.end, top = insets.top),
        ) {
            LargePageTitle(title = "资料库", scrollOffsetPx = { 0f }, subtitle = source.displayName)
            Spacer(Modifier.height(12.dp))
            GlasmioSearchBar(
                backdrop = backdrop,
                query = query,
                onQueryChange = { query = it },
                placeholder = "在资料库中搜索",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            LiquidGlassSegmentedControl(
                backdrop = backdrop,
                options = tabs.map { it.label },
                selectedIndex = selected.coerceIn(tabs.indices),
                onSelect = { selected = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))

            key(active, query) {
                when (active) {
                    LibraryCategory.Songs -> LikedTracks(source, deps, query, insets.bottom)
                    LibraryCategory.Playlists -> LibraryCollectionGrid(
                        source = source,
                        catalog = catalog,
                        collection = LibraryCollection.CREATED_PLAYLISTS,
                        query = query,
                        bottom = insets.bottom,
                        onOpen = onOpen,
                        account = account,
                        onOpenAccount = onOpenAccount,
                    )

                    LibraryCategory.Albums -> LibraryCollectionGrid(
                        source = source,
                        catalog = catalog,
                        collection = LibraryCollection.SAVED_ALBUMS,
                        query = query,
                        bottom = insets.bottom,
                        onOpen = onOpen,
                        account = account,
                        onOpenAccount = onOpenAccount,
                    )

                    LibraryCategory.History -> RecentPlays(deps, query, insets.bottom)
                }
            }
        }
    }
}

@Composable
private fun LikedTracks(
    source: ScriptMusicProvider,
    deps: AppDependencies,
    query: String,
    bottom: androidx.compose.ui.unit.Dp,
) {
    val likedKeys by deps.likeDao.observeByProvider(source.id).collectAsState(emptyList())
    var localTracks by remember(source.id) { mutableStateOf<List<Track>>(emptyList()) }
    var loading by remember(source.id) { mutableStateOf(true) }
    val playTracks = LocalPlayTracks.current
    val currentKey = LocalCurrentTrackKey.current
    val isPlaying = LocalIsPlaying.current

    val supportsLiked = LibraryCollection.LIKED_TRACKS in source.collections
    val pages = if (supportsLiked) {
        rememberPages<SourceItem> { page -> deps.catalog.library(source, LibraryCollection.LIKED_TRACKS, page) }
    } else {
        null
    }

    LaunchedEffect(likedKeys) {
        if (likedKeys.isEmpty()) {
            localTracks = emptyList()
            loading = false
            return@LaunchedEffect
        }
        localTracks = deps.trackDao.byKeys(likedKeys.map { it.trackKey }).map { it.toTrack() }
        loading = false
    }

    val remoteTracks = remember(pages?.items) {
        pages?.items.orEmpty().mapNotNull { (it as? SourceItem.TrackItem)?.track }
    }
    val allTracks = if (remoteTracks.isNotEmpty()) remoteTracks else localTracks
    val filtered = remember(allTracks, query) {
        if (query.isBlank()) {
            allTracks
        } else {
            allTracks.filter {
                it.title.contains(query, ignoreCase = true) || it.artistLine().contains(query, ignoreCase = true)
            }
        }
    }

    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottom),
    ) {
        item(key = "liked-actions") {
            GlasmioGroupedList {
                GlasmioListRow(
                    title = "播放全部",
                    subtitle = if (filtered.isEmpty()) null else "${filtered.size} 首",
                    systemName = "play.fill",
                    showTopSeparator = false,
                    onClick = if (filtered.isEmpty()) null else ({ playTracks(filtered, 0) }),
                )
                GlasmioListRow(
                    title = "随机播放",
                    systemName = "shuffle",
                    onClick = if (filtered.isEmpty()) null else ({ playTracks(filtered.shuffled(), 0) }),
                )
            }
            Spacer(Modifier.height(12.dp))
        }
        when {
            loading && filtered.isEmpty() -> item(key = "liked-loading") { LoadingBlock() }
            filtered.isEmpty() -> item(key = "liked-empty") {
                EmptyBlock("还没有喜欢的歌曲，点歌曲右侧的 … 即可收藏")
            }

            else -> itemsIndexed(items = filtered, key = { index, track -> "$index-${track.ref.cacheKey()}" }) { index, track ->
                DetailTrackRow(
                    track = track,
                    onClick = { playTracks(filtered, index) },
                    isCurrent = currentKey != null && currentKey == track.ref.cacheKey(),
                    isPlaying = isPlaying,
                )
                if (index < filtered.lastIndex) DetailTrackDivider(showArtwork = true)
            }
        }
        if (pages != null) {
            item(key = "liked-footer") { PageFooter(pages, "音源未返回喜欢的歌曲") }
        }
    }
}

@Composable
private fun LibraryCollectionGrid(
    source: ScriptMusicProvider,
    catalog: CatalogRepository,
    collection: LibraryCollection,
    query: String,
    bottom: androidx.compose.ui.unit.Dp,
    onOpen: (ContentRef) -> Unit,
    account: SourceAccount?,
    onOpenAccount: () -> Unit,
) {
    if (collection !in source.collections) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyBlock("当前音源不支持这项资料库分类")
        }
        return
    }
    if (account == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyBlock(
                text = "登录后查看你的${if (collection == LibraryCollection.SAVED_ALBUMS) "收藏专辑" else "歌单"}",
                actionLabel = "登录",
                onAction = onOpenAccount,
            )
        }
        return
    }
    val pages = rememberPages<SourceItem> { page -> catalog.library(source, collection, page) }
    val filtered = remember(pages.items, query) {
        if (query.isBlank()) {
            pages.items
        } else {
            pages.items.filter { it.title.contains(query, ignoreCase = true) }
        }
    }
    val grid = rememberLazyGridState()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(176.dp),
        state = grid,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottom),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        items(filtered, key = { it.ref.cacheKey() }) { item ->
            SourceItemTile(item = item, size = 172.dp, onClick = item.ref.browseTarget()?.let { ref -> { onOpen(ref) } })
        }
        item(key = "collection-footer", span = { GridItemSpan(maxLineSpan) }) {
            PageFooter(pages, "这里还没有内容")
        }
    }
}

@Composable
private fun RecentPlays(deps: AppDependencies, query: String, bottom: androidx.compose.ui.unit.Dp) {
    val scope = rememberCoroutineScope()
    val recent by deps.historyDao.observeRecentDistinctTracks(120).collectAsState(emptyList())
    val tracks = remember(recent, query) {
        val mapped = recent.map { it.toTrack() }
        if (query.isBlank()) {
            mapped
        } else {
            mapped.filter {
                it.title.contains(query, ignoreCase = true) || it.artistLine().contains(query, ignoreCase = true)
            }
        }
    }
    val playTracks = LocalPlayTracks.current
    val currentKey = LocalCurrentTrackKey.current
    val isPlaying = LocalIsPlaying.current
    LazyColumn(
        state = rememberLazyListState(),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottom),
    ) {
        item(key = "recent-actions") {
            GlasmioGroupedList {
                GlasmioListRow(
                    title = "播放全部",
                    subtitle = if (tracks.isEmpty()) null else "${tracks.size} 首",
                    systemName = "play.fill",
                    showTopSeparator = false,
                    onClick = if (tracks.isEmpty()) null else ({ playTracks(tracks, 0) }),
                )
                GlasmioListRow(
                    title = "清空播放记录",
                    systemName = "trash",
                    onClick = { scope.launch { deps.historyDao.clearHistory() } },
                )
            }
            Spacer(Modifier.height(12.dp))
        }
        if (tracks.isEmpty()) {
            item(key = "recent-empty") { EmptyBlock("还没有播放记录") }
        } else {
            itemsIndexed(tracks, key = { index, track -> "$index-${track.ref.cacheKey()}" }) { index, track ->
                DetailTrackRow(
                    track = track,
                    onClick = { playTracks(tracks, index) },
                    isCurrent = currentKey != null && currentKey == track.ref.cacheKey(),
                    isPlaying = isPlaying,
                )
                if (index < tracks.lastIndex) DetailTrackDivider(showArtwork = true)
            }
        }
    }
}
