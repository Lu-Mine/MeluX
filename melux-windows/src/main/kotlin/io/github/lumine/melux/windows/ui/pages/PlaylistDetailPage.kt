/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Playlist page: on a wide window the cover hero and the track list sit side by side in two
 * independent scroll columns; a narrow window stacks them.
 */

package io.github.lumine.melux.windows.ui.pages

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.PlaylistRef
import io.github.lumine.melux.core.model.SourcePlaylist
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.glasmio.components.GlasmioButton
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.CatalogRepository
import io.github.lumine.melux.windows.ui.ArtworkImage
import io.github.lumine.melux.windows.ui.LocalBackdrop
import io.github.lumine.melux.windows.ui.LocalBackdropRevision
import io.github.lumine.melux.windows.ui.MeluXPinnedPage
import io.github.lumine.melux.windows.ui.components.CoverBackground
import io.github.lumine.melux.windows.ui.components.DetailTrackDivider
import io.github.lumine.melux.windows.ui.components.DetailTrackRow
import io.github.lumine.melux.windows.ui.components.ErrorBlock
import io.github.lumine.melux.windows.ui.components.LoadingBlock
import io.github.lumine.melux.windows.ui.components.LocalCurrentTrackKey
import io.github.lumine.melux.windows.ui.components.LocalIsPlaying
import io.github.lumine.melux.windows.ui.components.LocalPlayTracks
import io.github.lumine.melux.windows.ui.components.LoadMoreRow
import io.github.lumine.melux.windows.ui.components.cacheKey
import io.github.lumine.melux.windows.ui.components.formatPlayCount
import io.github.lumine.melux.windows.ui.components.rememberTrackMenu
import io.github.lumine.melux.windows.ui.describeFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val PAGE_SIZE = 50

@Immutable
private data class PlaylistState(
    val playlist: SourcePlaylist? = null,
    val tracks: List<Track> = emptyList(),
    val hasMore: Boolean = false,
    val nextCursor: String? = null,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val tracksError: String? = null,
    val cached: Boolean = false,
    val failedOffset: Int? = null,
)

@Composable
fun PlaylistDetailPage(
    provider: ScriptMusicProvider?,
    catalog: CatalogRepository,
    ref: PlaylistRef,
    canGoBack: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val backdrop = LocalBackdrop.current
    val revision = LocalBackdropRevision.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(PlaylistState()) }
    var reloadToken by remember { mutableIntStateOf(0) }
    val playTracks = LocalPlayTracks.current
    val currentKey = LocalCurrentTrackKey.current
    val isPlaying = LocalIsPlaying.current
    val listState = rememberLazyListState()

    LaunchedEffect(provider?.instanceId, ref, reloadToken) {
        val source = provider ?: run {
            state = PlaylistState(loading = false)
            return@LaunchedEffect
        }
        state = PlaylistState(loading = true)
        val headerResult = runCatching { catalog.playlist(source, ref) }
        val pageResult = runCatching {
            catalog.playlistTracks(source, ref, offset = 0, limit = PAGE_SIZE, cursor = null)
        }
        headerResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        pageResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        val header = headerResult.getOrNull()
        val page = pageResult.getOrNull()
        state = PlaylistState(
            playlist = header?.playlist,
            tracks = page?.tracks.orEmpty(),
            hasMore = page?.hasMore ?: false,
            nextCursor = page?.nextCursor,
            loading = false,
            error = headerResult.exceptionOrNull()?.let(::describeFailure),
            tracksError = pageResult.exceptionOrNull()?.let(::describeFailure),
            failedOffset = if (pageResult.isFailure) 0 else null,
            cached = header?.fromCache == true || page?.fromCache == true,
        )
    }
    LaunchedEffect(state) { revision.bump() }

    val loadMore: () -> Unit = {
        val source = provider
        if (source != null && !state.loadingMore && (state.hasMore || state.failedOffset != null)) {
            scope.launch {
                state = state.copy(loadingMore = true)
                state = try {
                    val page = catalog.playlistTracks(
                        source,
                        ref,
                        offset = state.failedOffset ?: state.tracks.size,
                        limit = PAGE_SIZE,
                        cursor = state.nextCursor,
                    )
                    state.copy(
                        tracks = if (state.failedOffset == 0) page.tracks else state.tracks + page.tracks,
                        hasMore = page.hasMore,
                        nextCursor = page.nextCursor,
                        loadingMore = false,
                        tracksError = null,
                        failedOffset = null,
                        cached = state.cached || page.fromCache,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    state.copy(loadingMore = false, tracksError = describeFailure(error), failedOffset = state.tracks.size)
                }
            }
        }
    }

    val playlist = state.playlist
    val menu = rememberTrackMenu(0.dp, null)

    MeluXPinnedPage(
        title = playlist?.title ?: "歌单",
        backdrop = backdrop,
        scrollOffsetPx = {
            val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            when {
                first == null -> 0f
                first.index > 0 -> 999f
                else -> -first.offset.toFloat()
            }
        },
        canGoBack = canGoBack,
        onBack = onBack,
        modifier = modifier,
        background = { CoverBackground(artworkUrl = playlist?.artworkUrl, modifier = Modifier.fillMaxSize()) },
    ) { insets ->
        when {
            state.loading -> LoadingBlock(Modifier.fillMaxSize())
            playlist == null && state.tracks.isEmpty() -> Box(Modifier.fillMaxSize()) {
                ErrorBlock(state.error ?: state.tracksError ?: "没有找到这个歌单", onRetry = { reloadToken++ })
            }

            else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                val split = maxWidth >= 860.dp
                val heroWidth = if (split) 320.dp else 0.dp
                if (split) {
                    Row(Modifier.fillMaxSize()) {
                        PlaylistHero(
                            playlist = playlist,
                            onPlayAll = {
                                if (state.tracks.isNotEmpty()) playTracks(state.tracks, 0)
                            },
                            onShuffle = {
                                if (state.tracks.isNotEmpty()) playTracks(state.tracks.shuffled(), 0)
                            },
                            modifier = Modifier
                                .width(heroWidth)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(start = insets.start, top = insets.top + 8.dp, end = 24.dp, bottom = insets.bottom),
                        )
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            contentPadding = PaddingValues(end = insets.end, top = insets.top, bottom = insets.bottom),
                        ) {
                            playlistTracks(
                                state = state,
                                currentKey = currentKey,
                                isPlaying = isPlaying,
                                onPlay = { index -> playTracks(state.tracks, index) },
                                onMore = { track -> menu(track, androidx.compose.ui.geometry.Rect.Zero) },
                                loadMore = loadMore,
                                onRetry = { reloadToken++ },
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = insets.start, end = insets.end, top = insets.top, bottom = insets.bottom),
                    ) {
                        item(key = "hero") {
                            PlaylistHero(
                                playlist = playlist,
                                onPlayAll = { if (state.tracks.isNotEmpty()) playTracks(state.tracks, 0) },
                                onShuffle = { if (state.tracks.isNotEmpty()) playTracks(state.tracks.shuffled(), 0) },
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        playlistTracks(
                            state = state,
                            currentKey = currentKey,
                            isPlaying = isPlaying,
                            onPlay = { index -> playTracks(state.tracks, index) },
                            onMore = { track -> menu(track, androidx.compose.ui.geometry.Rect.Zero) },
                            loadMore = loadMore,
                            onRetry = { reloadToken++ },
                        )
                    }
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.playlistTracks(
    state: PlaylistState,
    currentKey: String?,
    isPlaying: Boolean,
    onPlay: (Int) -> Unit,
    onMore: (Track) -> Unit,
    loadMore: () -> Unit,
    onRetry: () -> Unit,
) {
    val error = state.tracksError
    if (error != null && state.tracks.isEmpty()) {
        item(key = "tracks-error") { ErrorBlock(error, onRetry = onRetry) }
        return
    }
    itemsIndexed(state.tracks, key = { index, track -> "$index-${track.ref.cacheKey()}" }) { index, track ->
        DetailTrackRow(
            track = track,
            onClick = { onPlay(index) },
            isCurrent = currentKey != null && currentKey == track.ref.cacheKey(),
            isPlaying = isPlaying,
            onMoreClick = { onMore(track) },
        )
        if (index < state.tracks.lastIndex) DetailTrackDivider(showArtwork = true)
    }
    if (error != null) {
        item(key = "tracks-more-error") { ErrorBlock(error, onRetry = loadMore) }
    } else if (state.hasMore || state.loadingMore) {
        item(key = "tracks-more") { LoadMoreRow(state.hasMore, state.loadingMore, loadMore) }
    }
}

@Composable
private fun PlaylistHero(
    playlist: SourcePlaylist?,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = GlasmioTheme.colors
    val shape = ContinuousRoundedRectangle(14.dp)
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(236.dp)
                .shadow(18.dp, shape, ambientColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.4f)),
        ) {
            ArtworkImage(url = playlist?.artworkUrl.orEmpty(), size = 236.dp, corner = 14.dp)
        }
        Spacer(Modifier.height(18.dp))
        Text(
            text = playlist?.title.orEmpty(),
            style = IosTypography.title2.copy(fontWeight = FontWeight.Bold),
            color = colors.content,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!playlist?.creatorName.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = playlist?.creatorName.orEmpty(),
                style = IosTypography.subheadline,
                color = colors.secondaryContent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val meta = buildList {
            playlist?.trackCount?.takeIf { it > 0 }?.let { add("$it 首") }
            playlist?.playCount?.takeIf { it > 0 }?.let { add(formatPlayCount(it)) }
        }.joinToString(" · ")
        if (meta.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = meta,
                style = IosTypography.footnote,
                color = colors.tertiaryContent,
            )
        }
        Spacer(Modifier.height(20.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(ContinuousRoundedRectangle(24.dp))
                    .clickable(onClick = onShuffle),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MeluXIconResolver.resolve("shuffle"),
                    contentDescription = "随机播放",
                    tint = colors.content,
                    modifier = Modifier.size(19.dp),
                )
            }
            GlasmioButton(
                backdrop = LocalBackdrop.current,
                text = "播放全部",
                symbolName = "play.fill",
                prominent = true,
                onClick = onPlayAll,
            )
        }
        if (!playlist?.description.isNullOrBlank()) {
            Spacer(Modifier.height(18.dp))
            Text(
                text = playlist?.description.orEmpty(),
                style = IosTypography.footnote,
                color = colors.secondaryContent,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}


