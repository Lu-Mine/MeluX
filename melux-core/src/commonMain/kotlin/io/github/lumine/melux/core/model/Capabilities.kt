package io.github.lumine.melux.core.model

import kotlinx.coroutines.flow.Flow

/** One installed source instance. Capabilities are optional; unsupported reads fail loudly. */
interface MusicProvider {
    val id: String
    val instanceId: ProviderInstanceId
    val displayName: String
    val version: String
    val capabilities: Set<SourceCapability>
    val status: SourceStatus
}

interface CatalogCapability {
    suspend fun getTrack(ref: TrackRef): Track?
}

interface PlaybackCapability {
    suspend fun resolvePlayback(
        trackRef: TrackRef,
        preferredQuality: PlaybackQuality? = null,
    ): PlaybackResolution

    suspend fun listQualities(trackRef: TrackRef): List<PlaybackQuality>
}

interface LyricsCapability {
    suspend fun getLyrics(trackRef: TrackRef): SourceLyrics?
}

interface TypedSearchCapability {
    val searchTypes: Set<ContentType>
    suspend fun search(query: String, type: ContentType, page: PageRequest = PageRequest()): SourcePage<SourceItem>
}

interface AlbumCapability {
    suspend fun album(ref: AlbumRef): SourceAlbumInfo
    suspend fun albumTracks(ref: AlbumRef, page: PageRequest = PageRequest()): SourcePage<Track>
}

interface ArtistCapability {
    suspend fun artist(ref: ArtistRef): SourceArtistInfo
    suspend fun artistTracks(ref: ArtistRef, page: PageRequest = PageRequest()): SourcePage<Track>
    suspend fun artistAlbums(ref: ArtistRef, page: PageRequest = PageRequest()): SourcePage<SourceAlbumInfo>
}

interface PlaylistCapability {
    suspend fun playlist(ref: PlaylistRef): SourcePlaylist
    suspend fun playlistTracks(ref: PlaylistRef, page: PageRequest = PageRequest()): SourcePage<Track>
}

interface FeedCapability {
    val feedKinds: Set<FeedKind>
    suspend fun getFeed(kind: FeedKind, categoryId: String? = null, page: PageRequest = PageRequest()): SourceFeedPage
}

interface AccountCapability {
    /** The host-verified account of this instance, or null when the session is anonymous. */
    suspend fun account(): SourceAccount?

    /** Opaque revision that changes whenever the session identity changes. */
    val accountRevision: Flow<String?>
}

interface LibraryCapability {
    val collections: Set<LibraryCollection>
    suspend fun library(collection: LibraryCollection, page: PageRequest = PageRequest()): SourcePage<SourceItem>
}

interface LikeCapability {
    val canReadLikes: Boolean
    val canWriteLikes: Boolean
    suspend fun liked(ref: TrackRef): Boolean
    suspend fun setLiked(ref: TrackRef, liked: Boolean)
}

interface CollectionCapability {
    val collectionTypes: Set<ContentType>
    val canReadCollections: Boolean
    val canWriteCollections: Boolean
    suspend fun saved(ref: ContentRef): Boolean
    suspend fun setSaved(ref: ContentRef, saved: Boolean)
}
