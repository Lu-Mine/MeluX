package io.github.lumine.melux.windows.ui.pages

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.*
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.CatalogRepository
import io.github.lumine.melux.windows.data.TrackPage
import io.github.lumine.melux.windows.ui.*
import io.github.lumine.melux.windows.ui.components.*
import kotlinx.coroutines.CancellationException

@Composable
internal fun ReleasePage(ref: ContentRef, source: ScriptMusicProvider, catalog: CatalogRepository, onOpen: (ContentRef) -> Unit) {
    var album by remember { mutableStateOf<SourceAlbumInfo?>(null) }
    var artist by remember { mutableStateOf<SourceArtistInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var albums by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        error = null
        try {
            when (ref) {
                is AlbumRef -> album = catalog.album(source, ref)
                is ArtistRef -> artist = catalog.artist(source, ref)
                else -> error("Not an album or artist")
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = describeFailure(failure) }
    }
    val insets = LocalContentInsets.current
    Column(Modifier.fillMaxSize().padding(start = insets.start, end = insets.end)) {
        if (error != null) { ErrorBlock(error.orEmpty(), onRetry = { retry++ }); return@Column }
        val a = album
        val b = artist
        if (a == null && b == null) { LoadingBlock(); return@Column }
        val pages = key(albums) {
            rememberPages<SourceItem> { page ->
                when (ref) {
                    is AlbumRef -> catalog.albumTracks(source, ref, page.offset, page.limit, page.cursor).asItems()
                    is ArtistRef -> if (!albums) catalog.artistTracks(source, ref, page.offset, page.limit, page.cursor).asItems()
                        else catalog.artistAlbums(source, ref, page.offset, page.limit, page.cursor).let {
                            SourcePage(it.items.map(SourceItem::AlbumItem), it.hasMore, it.nextCursor)
                        }
                    else -> error("Not an album or artist")
                }
            }
        }
        val list = rememberLazyListState()
        TrackBackdropScroll(list)
        LazyColumn(state = list, contentPadding = PaddingValues(vertical = 12.dp)) {
            item {
                if (a != null) DetailHeader(a.title, a.artists.joinToString(" / ") { it.name }, a.artworkUrl,
                    a.trackCount.takeIf { it > 0 }?.let { "$it 首" }.orEmpty(), a.description)
                if (b != null) DetailHeader(b.name, b.alternateNames.joinToString(" / "), b.artworkUrl,
                    listOfNotNull(b.trackCount?.let { "$it 首单曲" }, b.albumCount?.let { "$it 张专辑" }).joinToString(" · "), b.description, circular = true)
            }
            if (ref is ArtistRef && "artist.albums" in source.manifest.capabilities) item {
                Row { listOf("单曲", "专辑").forEachIndexed { index, text ->
                    Tab(selected = albums == (index == 1), onClick = { albums = index == 1 }, modifier = Modifier.width(80.dp), text = { Text(text) })
                } }
            }
            itemsIndexed(pages.items, key = { index, item -> "$index-${item.ref.cacheKey()}" }) { _, item ->
                SourceItemTile(item, 132.dp, item.ref.browseTarget()?.let { { onOpen(it) } })
            }
            item { PageFooter(pages, if (albums) "暂无专辑" else "暂无单曲") }
        }
    }
}

private fun TrackPage.asItems(): SourcePage<SourceItem> = SourcePage(tracks.map(SourceItem::TrackItem), hasMore, nextCursor)
