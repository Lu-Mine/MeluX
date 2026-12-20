/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Album and artist pages. Albums list numbered, cover-less tracks; artists show a circular hero, a
 * segmented switch between hot songs and albums, and a proper multi-column album grid.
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.AlbumRef
import io.github.lumine.melux.core.model.ArtistRef
import io.github.lumine.melux.core.model.ContentRef
import io.github.lumine.melux.core.model.SourceAlbumInfo
import io.github.lumine.melux.core.model.SourceArtistInfo
import io.github.lumine.melux.core.model.SourceItem
import io.github.lumine.melux.core.model.SourcePage
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.glasmio.components.GlasmioButton
import io.github.lumine.melux.glasmio.components.LiquidGlassSegmentedControl
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.CatalogRepository
import io.github.lumine.melux.windows.data.TrackPage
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
import io.github.lumine.melux.windows.ui.components.PageFooter
import io.github.lumine.melux.windows.ui.components.PlaylistCard
import io.github.lumine.melux.windows.ui.components.SourceItemTile
import io.github.lumine.melux.windows.ui.components.browseTarget
import io.github.lumine.melux.windows.ui.components.cacheKey
import io.github.lumine.melux.windows.ui.components.rememberPages
import io.github.lumine.melux.windows.ui.components.rememberTrackMenu
import io.github.lumine.melux.windows.ui.describeFailure
import kotlinx.coroutines.CancellationException

@Composable
fun ReleasePage(
    ref: ContentRef,
    source: ScriptMusicProvider,
    catalog: CatalogRepository,
    onOpen: (ContentRef) -> Unit,
    canGoBack: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (ref) {
        is AlbumRef -> AlbumPage(ref, source, catalog, onOpen, canGoBack, onBack, modifier)
        is ArtistRef -> ArtistPage(ref, source, catalog, onOpen, canGoBack, onBack, modifier)
        else -> Unit
    }
}

@Composable
private fun AlbumPage(
    ref: AlbumRef,
    source: ScriptMusicProvider,
    catalog: CatalogRepository,
    onOpen: (ContentRef) -> Unit,
    canGoBack: Boolean,
    onBack: () -> Unit,
    modifier: Modifier,
) {
    val backdrop = LocalBackdrop.current
    val revision = LocalBackdropRevision.current
    var album by remember(ref) { mutableStateOf<SourceAlbumInfo?>(null) }
    var error by remember(ref) { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(ref, retry) {
        error = null
        try {
            album = catalog.album(source, ref)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = describeFailure(failure)
        }
    }
    LaunchedEffect(album) { revision.bump() }

    val pages = rememberPages<SourceItem> { page ->
        catalog.albumTracks(source, ref, page.offset, page.limit, page.cursor).asItems()
    }
    val tracks = remember(pages.items) {
        pages.items.mapNotNull { (it as? SourceItem.TrackItem)?.track }
    }
    val playTracks = LocalPlayTracks.current
    val currentKey = LocalCurrentTrackKey.current
    val isPlaying = LocalIsPlaying.current
    val listState = rememberLazyListState()
    val menu = rememberTrackMenu(0.dp, null)

    MeluXPinnedPage(
        title = album?.title ?: "专辑",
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
        background = { CoverBackground(artworkUrl = album?.artworkUrl, modifier = Modifier.fillMaxSize()) },
    ) { insets ->
        val albumInfo = album
        when {
            error != null -> Box(Modifier.fillMaxSize()) {
                ErrorBlock(error.orEmpty(), onRetry = { retry++ })
            }

            albumInfo == null -> LoadingBlock(Modifier.fillMaxSize())

            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = insets.start, end = insets.end, top = insets.top, bottom = insets.bottom),
            ) {
                item(key = "album-hero") {
                    AlbumHero(
                        album = albumInfo,
                        onPlayAll = { if (tracks.isNotEmpty()) playTracks(tracks, 0) },
                        onShuffle = { if (tracks.isNotEmpty()) playTracks(tracks.shuffled(), 0) },
                        onOpenArtist = onOpen,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                itemsIndexed(tracks, key = { index, track -> "$index-${track.ref.cacheKey()}" }) { index, track ->
                    DetailTrackRow(
                        track = track,
                        onClick = { playTracks(tracks, index) },
                        trackNumber = index + 1,
                        showArtwork = false,
                        isCurrent = currentKey != null && currentKey == track.ref.cacheKey(),
                        isPlaying = isPlaying,
                        onMoreClick = { menu(track, androidx.compose.ui.geometry.Rect.Zero) },
                    )
                    if (index < tracks.lastIndex) DetailTrackDivider(showArtwork = false)
                }
                item(key = "album-footer") { PageFooter(pages, "这张专辑暂时没有曲目") }
            }
        }
    }
}

@Composable
private fun AlbumHero(
    album: SourceAlbumInfo,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onOpenArtist: (ContentRef) -> Unit,
) {
    val colors = GlasmioTheme.colors
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val horizontal = maxWidth >= 720.dp
        val coverSize = if (horizontal) 208.dp else 168.dp
        if (horizontal) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                ArtworkImage(
                    url = album.artworkUrl,
                    size = coverSize,
                    corner = 12.dp,
                    modifier = Modifier.shadow(18.dp, androidx.compose.foundation.shape.CircleShape, ambientColor = Color.Black.copy(alpha = 0.35f)),
                )
                AlbumInfo(album, onPlayAll, onShuffle, onOpenArtist, Modifier.weight(1f))
            }
        } else {
            Column {
                ArtworkImage(url = album.artworkUrl, size = coverSize, corner = 12.dp)
                Spacer(Modifier.height(14.dp))
                AlbumInfo(album, onPlayAll, onShuffle, onOpenArtist)
            }
        }
    }
}

@Composable
private fun AlbumInfo(
    album: SourceAlbumInfo,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onOpenArtist: (ContentRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = GlasmioTheme.colors
    Column(modifier) {
        Text(
            text = album.title,
            style = IosTypography.title2.copy(fontWeight = FontWeight.Bold),
            color = colors.content,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (album.artists.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                album.artists.forEachIndexed { index, artist ->
                    val ref = artist.ref
                    Text(
                        text = artist.name + if (index < album.artists.lastIndex) " / " else "",
                        style = IosTypography.subheadline,
                        color = if (ref != null) colors.accent else colors.secondaryContent,
                        maxLines = 1,
                        modifier = if (ref != null) {
                            Modifier.androidClickable { onOpenArtist(ref) }
                        } else {
                            Modifier
                        },
                    )
                }
            }
        }
        if (album.trackCount > 0) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${album.trackCount} 首",
                style = IosTypography.footnote,
                color = colors.tertiaryContent,
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .androidClickable(onShuffle),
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
        val description = album.description
        if (!description.isNullOrBlank()) {
            Spacer(Modifier.height(14.dp))
            Text(
                text = description,
                style = IosTypography.footnote,
                color = colors.secondaryContent,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun Modifier.androidClickable(onClick: () -> Unit): Modifier =
    this.then(
        Modifier.clickable(
            interactionSource = null,
            indication = null,
            onClick = onClick,
        ),
    )

@Composable
private fun ArtistPage(
    ref: ArtistRef,
    source: ScriptMusicProvider,
    catalog: CatalogRepository,
    onOpen: (ContentRef) -> Unit,
    canGoBack: Boolean,
    onBack: () -> Unit,
    modifier: Modifier,
) {
    val backdrop = LocalBackdrop.current
    val revision = LocalBackdropRevision.current
    var artist by remember(ref) { mutableStateOf<SourceArtistInfo?>(null) }
    var error by remember(ref) { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var tab by remember(ref) { mutableIntStateOf(0) }
    val backdropLocal = LocalBackdrop.current

    LaunchedEffect(ref, retry) {
        error = null
        try {
            artist = catalog.artist(source, ref)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = describeFailure(failure)
        }
    }
    LaunchedEffect(artist) { revision.bump() }

    val supportsAlbums = "artist.albums" in source.manifest.capabilities
    val tabs = if (supportsAlbums) listOf("热门单曲", "专辑") else listOf("热门单曲")

    MeluXPinnedPage(
        title = artist?.name ?: "歌手",
        backdrop = backdrop,
        scrollOffsetPx = { 0f },
        canGoBack = canGoBack,
        onBack = onBack,
        modifier = modifier,
        background = { CoverBackground(artworkUrl = artist?.artworkUrl, modifier = Modifier.fillMaxSize()) },
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(start = insets.start, end = insets.end, top = insets.top)) {
            when {
                error != null -> Box(Modifier.fillMaxSize()) { ErrorBlock(error.orEmpty(), onRetry = { retry++ }) }
                artist == null -> LoadingBlock(Modifier.fillMaxSize())
                else -> {
                    ArtistHero(artist!!)
                    Spacer(Modifier.height(16.dp))
                    if (tabs.size > 1) {
                        LiquidGlassSegmentedControl(
                            backdrop = backdropLocal,
                            options = tabs,
                            selectedIndex = tab.coerceIn(tabs.indices),
                            onSelect = { tab = it },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(14.dp))
                    }
                    if (tab == 1 && supportsAlbums) {
                        ArtistAlbums(source, catalog, ref, onOpen, insets.bottom)
                    } else {
                        ArtistTracks(source, catalog, ref, insets.bottom)
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistHero(artist: SourceArtistInfo) {
    val colors = GlasmioTheme.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        ArtworkImage(url = artist.artworkUrl, size = 176.dp, corner = 88.dp)
        Spacer(Modifier.height(14.dp))
        Text(
            text = artist.name,
            style = IosTypography.title1.copy(fontWeight = FontWeight.Bold),
            color = colors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = buildList {
            artist.trackCount?.let { add("$it 首单曲") }
            artist.albumCount?.let { add("$it 张专辑") }
        }.joinToString(" · ")
        if (meta.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(text = meta, style = IosTypography.footnote, color = colors.tertiaryContent)
        }
    }
}

@Composable
private fun ArtistTracks(
    source: ScriptMusicProvider,
    catalog: CatalogRepository,
    ref: ArtistRef,
    bottom: androidx.compose.ui.unit.Dp,
) {
    val pages = rememberPages<SourceItem> { page ->
        catalog.artistTracks(source, ref, page.offset, page.limit, page.cursor).asItems()
    }
    val tracks = remember(pages.items) { pages.items.mapNotNull { (it as? SourceItem.TrackItem)?.track } }
    val playTracks = LocalPlayTracks.current
    val currentKey = LocalCurrentTrackKey.current
    val isPlaying = LocalIsPlaying.current
    LazyColumn(
        state = rememberLazyListState(),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottom),
    ) {
        itemsIndexed(tracks, key = { index, track -> "$index-${track.ref.cacheKey()}" }) { index, track ->
            DetailTrackRow(
                track = track,
                onClick = { playTracks(tracks, index) },
                isCurrent = currentKey != null && currentKey == track.ref.cacheKey(),
                isPlaying = isPlaying,
            )
            if (index < tracks.lastIndex) DetailTrackDivider(showArtwork = true)
        }
        item(key = "artist-tracks-footer") { PageFooter(pages, "暂无单曲") }
    }
}

@Composable
private fun ArtistAlbums(
    source: ScriptMusicProvider,
    catalog: CatalogRepository,
    ref: ArtistRef,
    onOpen: (ContentRef) -> Unit,
    bottom: androidx.compose.ui.unit.Dp,
) {
    val pages = rememberPages<SourceItem> { page ->
        catalog.artistAlbums(source, ref, page.offset, page.limit, page.cursor).let {
            SourcePage(it.items.map(SourceItem::AlbumItem), it.hasMore, it.nextCursor)
        }
    }
    val grid = rememberLazyGridState()
    // Multi-column grid: the previous single-column 132dp stack was a layout bug.
    LazyVerticalGrid(
        columns = GridCells.Adaptive(168.dp),
        state = grid,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottom),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        itemsIndexed(pages.items, key = { index, item -> "$index-${item.ref.cacheKey()}" }) { _, item ->
            when (item) {
                is SourceItem.AlbumItem -> PlaylistCard(
                    title = item.album.title,
                    artworkUrl = item.album.artworkUrl,
                    subtitle = item.album.artists.joinToString(" / ") { it.name }.takeIf(String::isNotBlank),
                    cardSize = 164.dp,
                    onClick = { onOpen(item.ref) },
                )

                else -> SourceItemTile(item = item, size = 164.dp, onClick = item.ref.browseTarget()?.let { r -> { onOpen(r) } })
            }
        }
        item(key = "artist-albums-footer", span = { GridItemSpan(maxLineSpan) }) {
            PageFooter(pages, "暂无专辑")
        }
    }
}

private fun TrackPage.asItems(): SourcePage<SourceItem> =
    SourcePage(tracks.map(SourceItem::TrackItem), hasMore, nextCursor)
