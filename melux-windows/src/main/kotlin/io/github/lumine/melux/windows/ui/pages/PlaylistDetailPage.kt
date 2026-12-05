package io.github.lumine.melux.windows.ui.pages

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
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
import io.github.lumine.melux.core.model.PlaylistRef
import io.github.lumine.melux.core.model.SourcePlaylist
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.CatalogRepository
import io.github.lumine.melux.windows.ui.LocalBackdropRevision
import io.github.lumine.melux.windows.ui.WindowsIcons
import io.github.lumine.melux.windows.ui.components.DetailHeader
import io.github.lumine.melux.windows.ui.components.ErrorBlock
import io.github.lumine.melux.windows.ui.components.IconAction
import io.github.lumine.melux.windows.ui.components.LoadingBlock
import io.github.lumine.melux.windows.ui.components.NoticeLine
import io.github.lumine.melux.windows.ui.components.TrackListPage
import io.github.lumine.melux.windows.ui.describeFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val PAGE_SIZE = 50

@Immutable
private data class PlaylistDetailState(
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

/** 歌单详情: header plus paged tracks, backed by the Room cache when the source call fails. */
@Composable
fun PlaylistDetailPage(
    provider: ScriptMusicProvider?,
    catalog: CatalogRepository,
    ref: PlaylistRef,
    canGoBack: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val revision = LocalBackdropRevision.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(PlaylistDetailState()) }
    var reloadToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(provider?.instanceId, ref, reloadToken) {
        val source = provider ?: run {
            state = PlaylistDetailState(loading = false)
            return@LaunchedEffect
        }
        state = PlaylistDetailState(loading = true)
        val headerResult = runCatching { catalog.playlist(source, ref) }
        val pageResult = runCatching { catalog.playlistTracks(source, ref, offset = 0, limit = PAGE_SIZE, cursor = null) }
        headerResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        pageResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        val header = headerResult.getOrNull()
        val page = pageResult.getOrNull()
        state = PlaylistDetailState(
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
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    state.copy(loadingMore = false, tracksError = describeFailure(error), failedOffset = state.tracks.size)
                }
            }
        }
    }

    val playlist = state.playlist
    when {
        state.loading -> LoadingBlock(modifier)
        playlist == null && state.tracks.isEmpty() -> ErrorBlock(
            message = state.error ?: state.tracksError ?: "没有找到这个歌单",
            modifier = modifier,
            onRetry = { reloadToken++ },
        )
        else -> TrackListPage(
            tracks = state.tracks,
            hasMore = state.hasMore,
            loadingMore = state.loadingMore,
            onLoadMore = loadMore,
            modifier = modifier,
        ) {
            Column {
                if (playlist == null || state.tracksError != null) {
                    ErrorBlock(
                        state.error ?: state.tracksError ?: "歌单信息暂不可用",
                        onRetry = { if (playlist == null || state.error != null) reloadToken++ else loadMore() },
                    )
                }
                if (canGoBack) {
                    Row { IconAction(WindowsIcons.back, "返回", onBack) }
                    Spacer(Modifier.height(8.dp))
                }
                if (state.cached) NoticeLine("显示的是本地缓存")
                if (playlist != null) DetailHeader(
                    title = playlist.title,
                    subtitle = playlist.creatorName,
                    artworkUrl = playlist.artworkUrl,
                    meta = listOfNotNull(
                        playlist.trackCount.takeIf { it > 0 }?.let { "$it 首" },
                        playlist.subtitle,
                    ).joinToString(" · "),
                    description = playlist.description,
                )
            }
        }
    }
}
