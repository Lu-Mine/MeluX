package io.github.lumine.melux.core.model

enum class SourceCapability {
    SEARCH,
    TRACK,
    PLAYBACK_RESOLVE,
    PLAYBACK_QUALITIES,
    LYRICS_GET,
    ALBUM,
    ARTIST,
    PLAYLIST,
    ACCOUNT,
    LIBRARY,
    FEED,
    LIKE,
    COLLECTIONS,
    FEATURES,
}

enum class SourceStatus { READY, DISABLED, NEEDS_CONFIGURATION, INCOMPATIBLE, FAILED }

enum class SourceErrorCode {
    AUTH_REQUIRED, AUTH_EXPIRED, UNAVAILABLE, NOT_FOUND, NETWORK, TIMEOUT, INVALID_RESPONSE,
    PLUGIN, UNSUPPORTED, MISSING_PROVIDER, AMBIGUOUS_MATCH, CANCELLED, PERMISSION_DENIED, VERIFICATION_REQUIRED,
}

/** Messages carry host-owned descriptions only, never remote bodies or credentials. */
open class SourceException(
    val code: SourceErrorCode,
    message: String = code.name,
    val outcomeUnknown: Boolean = false,
) : Exception(message)

data class SourceArtist(val name: String, val ref: ArtistRef? = null)

data class SourceAlbum(val title: String, val ref: AlbumRef? = null)

data class Track(
    val ref: TrackRef,
    val title: String,
    val artists: List<SourceArtist>,
    val album: SourceAlbum = SourceAlbum(""),
    val durationMs: Long = 0,
    val artworkUrl: String = "",
    val isrc: String? = null,
    val version: String? = null,
    val explicit: Boolean = false,
)

data class PageRequest(
    val offset: Int = 0,
    val limit: Int = 30,
    val cursor: String? = null,
    val refresh: Boolean = false,
) {
    init {
        require(offset >= 0 && limit in 1..100) { "Page request out of bounds" }
        require(cursor == null || cursor.length <= 4096) { "Page cursor too long" }
    }
}

data class SourcePage<T>(
    val items: List<T>,
    val hasMore: Boolean = false,
    val nextCursor: String? = null,
)

data class SourcePlaylist(
    val ref: PlaylistRef,
    val title: String,
    val artworkUrl: String = "",
    val creatorName: String = "",
    val trackCount: Int = 0,
    val description: String? = null,
    val editableActions: Set<PlaylistEditAction> = emptySet(),
    val playCount: Long? = null,
    val subtitle: String? = null,
)

data class SourceAlbumInfo(
    val ref: AlbumRef,
    val title: String,
    val artworkUrl: String = "",
    val artists: List<SourceArtist> = emptyList(),
    val trackCount: Int = 0,
    val description: String? = null,
    val publishedAtMs: Long? = null,
)

data class SourceArtistInfo(
    val ref: ArtistRef,
    val name: String,
    val artworkUrl: String = "",
    val description: String? = null,
    val alternateNames: List<String> = emptyList(),
    val trackCount: Int? = null,
    val albumCount: Int? = null,
    val musicVideoCount: Int? = null,
    val identities: List<String> = emptyList(),
    val expertise: List<SourceArtistExpertise> = emptyList(),
    val translatedNames: List<String> = emptyList(),
    val aliases: List<String> = emptyList(),
)

data class SourceArtistExpertise(val name: String, val count: Int? = null)

enum class PlaylistEditAction(val wireName: String, val operation: String) {
    CREATE("create", "playlist.create"),
    UPDATE("update", "playlist.update"),
    DELETE("delete", "playlist.delete"),
    ADD_TRACKS("addTracks", "playlist.addTracks"),
    REMOVE_TRACKS("removeTracks", "playlist.removeTracks"),
    REORDER_TRACKS("reorderTracks", "playlist.reorderTracks"),
}

sealed interface SourceItem {
    val ref: ContentRef
    val title: String
    val artworkUrl: String

    data class TrackItem(val track: Track) : SourceItem {
        override val ref: TrackRef get() = track.ref
        override val title: String get() = track.title
        override val artworkUrl: String get() = track.artworkUrl
    }

    data class PlaylistItem(val playlist: SourcePlaylist) : SourceItem {
        override val ref: PlaylistRef get() = playlist.ref
        override val title: String get() = playlist.title
        override val artworkUrl: String get() = playlist.artworkUrl
    }

    data class AlbumItem(val album: SourceAlbumInfo) : SourceItem {
        override val ref: AlbumRef get() = album.ref
        override val title: String get() = album.title
        override val artworkUrl: String get() = album.artworkUrl
    }

    data class ArtistItem(val artist: SourceArtistInfo) : SourceItem {
        override val ref: ArtistRef get() = artist.ref
        override val title: String get() = artist.name
        override val artworkUrl: String get() = artist.artworkUrl
    }
}

enum class FeedKind(val operation: String) { HOME("feed.home"), DISCOVER("feed.discover") }

enum class SourceFeedLayout { HERO, PLAYLISTS, TRACKS, ALBUMS, ARTISTS, GRID }

data class SourceCategory(val id: String, val title: String)

/** Source-owned card actions use shared navigation and playback, never platform resource codes. */
sealed interface SourceFeedTarget {
    data class Content(val ref: ContentRef) : SourceFeedTarget
    data class Route(val route: String, val parameters: Map<String, String> = emptyMap()) : SourceFeedTarget
    data class Radio(val seedIds: List<String>, val similar: Boolean = false) : SourceFeedTarget
    data class Queue(val feature: String, val action: String, val parameters: Map<String, String> = emptyMap()) : SourceFeedTarget
}

data class SourceFeedCard(
    val id: String,
    val title: String,
    val artworkUrl: String,
    val subtitle: String = "",
    val iconUrl: String = "",
    val target: SourceFeedTarget,
    val coverCaptions: List<String> = emptyList(),
    val detail: String? = null,
    val titleMaxLines: Int = 2,
)

data class SourceFeedSection(
    val id: String,
    val title: String,
    val layout: SourceFeedLayout,
    val items: List<SourceItem>,
    val cards: List<SourceFeedCard> = emptyList(),
)

data class SourceFeedPage(
    val sections: List<SourceFeedSection>,
    val categories: List<SourceCategory> = emptyList(),
    val hasMore: Boolean = false,
    val nextCursor: String? = null,
)

data class SourceAccountRef(val instanceId: ProviderInstanceId, val accountId: ProviderAccountId)

data class SourceAccount(
    val ref: SourceAccountRef,
    val displayName: String,
    val avatarUrl: String = "",
    val sessionRevision: String = "",
)

enum class LibraryCollection(val operation: String, val type: ContentType) {
    LIKED_TRACKS("library.likedTracks", ContentType.TRACK),
    CREATED_PLAYLISTS("library.createdPlaylists", ContentType.PLAYLIST),
    SAVED_PLAYLISTS("library.savedPlaylists", ContentType.PLAYLIST),
    SAVED_ALBUMS("library.savedAlbums", ContentType.ALBUM),
    FOLLOWED_ARTISTS("library.followedArtists", ContentType.ARTIST),
}
