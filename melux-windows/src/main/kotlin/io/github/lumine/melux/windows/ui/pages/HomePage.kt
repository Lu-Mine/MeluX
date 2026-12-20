/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Home feed: hero posters, three-row song shelves and playlist card rows, under a collapsing large
 * title with a time-of-day greeting.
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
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
import io.github.lumine.melux.core.model.FeedKind
import io.github.lumine.melux.core.model.PageRequest
import io.github.lumine.melux.core.model.SourceFeedLayout
import io.github.lumine.melux.core.model.SourceFeedPage
import io.github.lumine.melux.core.model.SourceFeedSection
import io.github.lumine.melux.core.model.SourceItem
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.CatalogRepository
import io.github.lumine.melux.windows.ui.LargePageTitle
import io.github.lumine.melux.windows.ui.LocalBackdrop
import io.github.lumine.melux.windows.ui.LocalBackdropRevision
import io.github.lumine.melux.windows.ui.MeluXPinnedPage
import io.github.lumine.melux.windows.ui.components.EmptyBlock
import io.github.lumine.melux.windows.ui.components.ErrorBlock
import io.github.lumine.melux.windows.ui.components.FeedSectionTitle
import io.github.lumine.melux.windows.ui.components.HomeShimmer
import io.github.lumine.melux.windows.ui.components.LoadMoreRow
import io.github.lumine.melux.windows.ui.components.LocalCurrentTrackKey
import io.github.lumine.melux.windows.ui.components.LocalIsPlaying
import io.github.lumine.melux.windows.ui.components.LocalPlayTracks
import io.github.lumine.melux.windows.ui.components.PlaylistCard
import io.github.lumine.melux.windows.ui.components.RecommendCard
import io.github.lumine.melux.windows.ui.components.SourceItemTile
import io.github.lumine.melux.windows.ui.components.ThreeRowSongList
import io.github.lumine.melux.windows.ui.components.artistLine
import io.github.lumine.melux.windows.ui.components.browseTarget
import io.github.lumine.melux.windows.ui.components.cacheKey
import io.github.lumine.melux.windows.ui.describeFailure
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val PAGE_SIZE = 30

@Immutable
private data class HomeState(
    val sections: List<SourceFeedSection> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val hasMore: Boolean = false,
    val nextCursor: String? = null,
    val loadingMore: Boolean = false,
    val nextOffset: Int = PAGE_SIZE,
    val supported: Boolean = true,
)

private fun greeting(): String = when (LocalTime.now().hour) {
    in 5..11 -> "早上好"
    in 12..17 -> "下午好"
    else -> "晚上好"
}

/** 首页: `feed.home` rendered by the layout every section declares. */
@Composable
fun HomePage(
    source: ScriptMusicProvider,
    catalog: CatalogRepository,
    onOpen: (ContentRef) -> Unit,
    onRegisterSearch: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val backdrop = LocalBackdrop.current
    val revision = LocalBackdropRevision.current
    var state by remember { mutableStateOf(HomeState()) }
    var reloadToken by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val playTracks = LocalPlayTracks.current
    val currentKey = LocalCurrentTrackKey.current
    val isPlaying = LocalIsPlaying.current

    LaunchedEffect(source.instanceId, reloadToken) {
        if (FeedKind.HOME !in source.feedKinds) {
            state = HomeState(loading = false, supported = false)
            return@LaunchedEffect
        }
        state = state.copy(loading = true, error = null)
        state = try {
            val page = catalog.feed(source, FeedKind.HOME)
            HomeState(sections = page.sections, loading = false, hasMore = page.hasMore, nextCursor = page.nextCursor)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            HomeState(loading = false, error = describeFailure(error))
        }
    }
    LaunchedEffect(state) { revision.bump() }

    val loadMore: () -> Unit = {
        if (state.hasMore && !state.loadingMore) {
            val previous = state
            state = previous.copy(loadingMore = true, error = null)
            scope.launch {
                try {
                    val page: SourceFeedPage = catalog.feed(
                        source,
                        FeedKind.HOME,
                        page = PageRequest(previous.nextOffset, PAGE_SIZE, previous.nextCursor),
                    )
                    val merged = LinkedHashMap<String, SourceFeedSection>()
                    (previous.sections + page.sections).forEach { section ->
                        val existing = merged[section.id]
                        merged[section.id] = if (existing == null) {
                            section
                        } else {
                            existing.copy(items = existing.items + section.items, cards = existing.cards + section.cards)
                        }
                    }
                    state = previous.copy(
                        sections = merged.values.toList(),
                        hasMore = page.hasMore,
                        nextCursor = page.nextCursor,
                        loadingMore = false,
                        nextOffset = previous.nextOffset + PAGE_SIZE,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    state = previous.copy(error = describeFailure(error), loadingMore = false)
                }
            }
        }
    }

    MeluXPinnedPage(
        title = "首页",
        backdrop = backdrop,
        scrollOffsetPx = {
            val info = listState.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull()
            when {
                first == null -> 0f
                first.index > 0 -> 999f
                else -> -first.offset.toFloat()
            }
        },
        modifier = modifier,
    ) { insets ->
        val contentPadding = PaddingValues(
            start = insets.start,
            end = insets.end,
            top = insets.top,
            bottom = insets.bottom,
        )
        val stateError = state.error
        when {
            state.loading -> HomeShimmer(contentPadding)

            stateError != null && state.sections.isEmpty() -> Box(Modifier.fillMaxSize().padding(contentPadding)) {
                ErrorBlock(stateError, onRetry = { reloadToken++ })
            }

            !state.supported -> Box(Modifier.fillMaxSize().padding(contentPadding)) {
                EmptyBlock("当前音源不提供首页推荐；可在侧栏打开资料库或浏览")
            }

            state.sections.isEmpty() -> Box(Modifier.fillMaxSize().padding(contentPadding)) {
                EmptyBlock("这个音源暂时没有首页内容")
            }

            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(26.dp),
            ) {
                item(key = "home-greeting", contentType = "title") {
                    LargePageTitle(
                        title = greeting(),
                        scrollOffsetPx = { 0f },
                        subtitle = "为你准备的新鲜推荐",
                    )
                }
                state.sections.forEachIndexed { index, section ->
                    item(key = "section-${section.id}", contentType = section.layout.name) {
                        HomeSection(
                            section = section,
                            playHeading = index == 0,
                            onOpen = onOpen,
                            onPlay = { tracks, startIndex -> playTracks(tracks, startIndex) },
                            currentKey = currentKey,
                            isPlaying = isPlaying,
                        )
                    }
                }
                item(key = "home-more", contentType = "more") {
                    val error = state.error
                    if (error != null) {
                        ErrorBlock(error, onRetry = loadMore)
                    } else if (state.hasMore || state.loadingMore) {
                        LoadMoreRow(state.hasMore, state.loadingMore, loadMore)
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeSection(
    section: SourceFeedSection,
    onOpen: (ContentRef) -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
    currentKey: String?,
    isPlaying: Boolean,
    playHeading: Boolean = false,
) {
    val tracks = remember(section.items) {
        section.items.filterIsInstance<SourceItem.TrackItem>().map { it.track }
    }
    Column(Modifier.fillMaxWidth()) {
        if (section.title.isNotBlank()) {
            FeedSectionTitle(text = section.title, modifier = Modifier.padding(horizontal = 2.dp))
        }
        when (section.layout) {
            SourceFeedLayout.HERO -> if (section.cards.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(end = 8.dp),
                ) {
                    items(section.cards, key = { it.id }) { card ->
                        RecommendCard(
                            artworkUrl = card.artworkUrl,
                            title = card.title,
                            subtitle = card.subtitle.ifBlank { card.detail.orEmpty() },
                            onClick = { card.target.browseTarget()?.let(onOpen) },
                        )
                    }
                }
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(end = 8.dp),
                ) {
                    items(section.items, key = { it.ref.cacheKey() }) { item ->
                        val subtitle = when (item) {
                            is SourceItem.TrackItem -> item.track.artistLine()
                            is SourceItem.PlaylistItem -> item.playlist.creatorName
                            is SourceItem.AlbumItem -> item.album.artists.joinToString(" / ") { it.name }
                            is SourceItem.ArtistItem -> ""
                        }
                        RecommendCard(
                            artworkUrl = item.artworkUrl,
                            title = item.title,
                            subtitle = subtitle,
                            showPlayIcon = item is SourceItem.TrackItem,
                            onClick = {
                                if (item is SourceItem.TrackItem) {
                                    val index = tracks.indexOfFirst { it.ref == item.ref }.coerceAtLeast(0)
                                    onPlay(tracks, index)
                                } else {
                                    onOpen(item.ref)
                                }
                            },
                        )
                    }
                }
            }

            SourceFeedLayout.TRACKS -> if (tracks.isNotEmpty()) {
                ThreeRowSongList(
                    tracks = tracks,
                    onPlay = { index -> onPlay(tracks, index) },
                    currentTrackKey = currentKey,
                    isPlaying = isPlaying,
                    contentPadding = PaddingValues(horizontal = 2.dp),
                )
            }

            else -> LazyRow(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(end = 8.dp),
            ) {
                if (section.cards.isNotEmpty()) {
                    items(section.cards, key = { it.id }) { card ->
                        PlaylistCard(
                            title = card.title,
                            artworkUrl = card.artworkUrl,
                            subtitle = card.subtitle.takeIf(String::isNotBlank),
                            detail = card.detail,
                            coverCaptions = card.coverCaptions,
                            titleMaxLines = card.titleMaxLines.coerceIn(1, 3),
                            onClick = { card.target.browseTarget()?.let(onOpen) },
                        )
                    }
                } else {
                    items(section.items, key = { it.ref.cacheKey() }) { item ->
                        SourceItemTile(item = item, onClick = { onOpen(item.ref) })
                    }
                }
            }
        }
    }
}


