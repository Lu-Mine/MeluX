package io.github.lumine.melux.windows.data

import androidx.compose.runtime.Immutable
import io.github.lumine.melux.core.db.PlaylistDao
import io.github.lumine.melux.core.db.PlaylistKeys
import io.github.lumine.melux.core.db.PlaylistTrackDao
import io.github.lumine.melux.core.db.PlaylistTrackEntity
import io.github.lumine.melux.core.db.TrackDao
import io.github.lumine.melux.core.db.TrackKeys
import io.github.lumine.melux.core.model.AlbumRef
import io.github.lumine.melux.core.model.ArtistRef
import io.github.lumine.melux.core.model.ContentType
import io.github.lumine.melux.core.model.FeedKind
import io.github.lumine.melux.core.model.LibraryCollection
import io.github.lumine.melux.core.model.PageRequest
import io.github.lumine.melux.core.model.PlaylistRef
import io.github.lumine.melux.core.model.SourceAlbumInfo
import io.github.lumine.melux.core.model.SourceArtistInfo
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import io.github.lumine.melux.core.model.SourceFeedPage
import io.github.lumine.melux.core.model.SourceItem
import io.github.lumine.melux.core.model.SourcePage
import io.github.lumine.melux.core.model.SourcePlaylist
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.source.script.ScriptMusicProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Immutable
data class TrackPage(
    val tracks: List<Track>,
    val hasMore: Boolean,
    val nextCursor: String?,
    val fromCache: Boolean = false,
)

@Immutable
data class PlaylistHeader(val playlist: SourcePlaylist, val fromCache: Boolean)

/**
 * Reads the catalog through one source and keeps the Room cache in step. A failed source call falls
 * back to cached rows where the schema can answer it; nothing here ever blocks the UI thread.
 */
class CatalogRepository(
    private val trackDao: TrackDao,
    private val playlistDao: PlaylistDao,
    private val playlistTrackDao: PlaylistTrackDao,
) {
    suspend fun feed(
        provider: ScriptMusicProvider,
        kind: FeedKind,
        categoryId: String? = null,
        page: PageRequest = PageRequest(),
    ): SourceFeedPage = withContext(Dispatchers.IO) { provider.getFeed(kind, categoryId, page) }

    suspend fun search(
        provider: ScriptMusicProvider,
        query: String,
        type: ContentType,
        page: PageRequest,
    ): SourcePage<SourceItem> = withContext(Dispatchers.IO) { provider.search(query, type, page) }

    suspend fun library(
        provider: ScriptMusicProvider,
        collection: LibraryCollection,
        page: PageRequest,
    ): SourcePage<SourceItem> = withContext(Dispatchers.IO) { provider.library(collection, page) }

    suspend fun playlist(provider: ScriptMusicProvider, ref: PlaylistRef): PlaylistHeader =
        withContext(Dispatchers.IO) {
            try {
                val playlist = provider.playlist(ref)
                quietly { playlistDao.upsert(listOf(playlist.toEntity(accountScope = provider.cacheScope))) }
                PlaylistHeader(playlist, fromCache = false)
            } catch (error: SourceException) {
                if (!error.isCacheFallbackEligible()) throw error
                val cached = quietly { playlistDao.byKey(PlaylistKeys.of(ref.providerId, ref.playlistId, provider.cacheScope)) }
                    ?: throw error
                PlaylistHeader(cached.toPlaylist(), fromCache = true)
            }
        }

    suspend fun playlistTracks(
        provider: ScriptMusicProvider,
        ref: PlaylistRef,
        offset: Int,
        limit: Int,
        cursor: String?,
    ): TrackPage = withContext(Dispatchers.IO) {
        val key = PlaylistKeys.of(ref.providerId, ref.playlistId, provider.cacheScope)
        try {
            val page = provider.playlistTracks(ref, PageRequest(offset, limit, cursor))
            quietly {
                trackDao.upsert(page.items.map { it.toEntity() })
                playlistTrackDao.replacePage(
                    key,
                    offset,
                    page.items.mapIndexed { index, track ->
                        PlaylistTrackEntity(
                            playlistKey = key,
                            position = offset + index,
                            trackKey = TrackKeys.of(track.ref.providerId, track.ref.trackId),
                            addedAt = System.currentTimeMillis(),
                        )
                    },
                    endReached = !page.hasMore,
                )
            }
            TrackPage(page.items, page.hasMore, page.nextCursor)
        } catch (error: SourceException) {
            if (!error.isCacheFallbackEligible()) throw error
            val cached = quietly { playlistTrackDao.page(key, offset, limit) }.orEmpty()
            if (cached.isEmpty()) throw error
            val total = quietly { playlistTrackDao.count(key) } ?: cached.size
            TrackPage(
                tracks = cached.map { it.toTrack() },
                hasMore = total > offset + cached.size,
                nextCursor = null,
                fromCache = true,
            )
        }
    }

    suspend fun album(provider: ScriptMusicProvider, ref: AlbumRef): SourceAlbumInfo =
        withContext(Dispatchers.IO) { provider.album(ref) }

    suspend fun albumTracks(
        provider: ScriptMusicProvider,
        ref: AlbumRef,
        offset: Int,
        limit: Int,
        cursor: String?,
    ): TrackPage = withContext(Dispatchers.IO) {
        val page = provider.albumTracks(ref, PageRequest(offset, limit, cursor))
        quietly { trackDao.upsert(page.items.map { it.toEntity() }) }
        TrackPage(page.items, page.hasMore, page.nextCursor)
    }

    suspend fun artist(provider: ScriptMusicProvider, ref: ArtistRef): SourceArtistInfo =
        withContext(Dispatchers.IO) { provider.artist(ref) }

    suspend fun artistTracks(
        provider: ScriptMusicProvider,
        ref: ArtistRef,
        offset: Int,
        limit: Int,
        cursor: String?,
    ): TrackPage = withContext(Dispatchers.IO) {
        val page = provider.artistTracks(ref, PageRequest(offset, limit, cursor))
        quietly { trackDao.upsert(page.items.map { it.toEntity() }) }
        TrackPage(page.items, page.hasMore, page.nextCursor)
    }

    suspend fun artistAlbums(
        provider: ScriptMusicProvider,
        ref: ArtistRef,
        offset: Int,
        limit: Int,
        cursor: String?,
    ): SourcePage<SourceAlbumInfo> = withContext(Dispatchers.IO) {
        provider.artistAlbums(ref, PageRequest(offset, limit, cursor))
    }

    private fun SourceException.isCacheFallbackEligible(): Boolean = code in setOf(
        SourceErrorCode.NETWORK,
        SourceErrorCode.TIMEOUT,
        SourceErrorCode.INVALID_RESPONSE,
    )

    /** Cache writes and fallbacks are best-effort; a cancellation always wins. */
    private suspend inline fun <T> quietly(block: () -> T): T? = try {
        block()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }
}
