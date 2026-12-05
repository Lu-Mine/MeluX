package io.github.lumine.melux.windows.data

import io.github.lumine.melux.core.db.PlaylistEntity
import io.github.lumine.melux.core.db.PlaylistKeys
import io.github.lumine.melux.core.db.TrackEntity
import io.github.lumine.melux.core.db.TrackKeys
import io.github.lumine.melux.core.model.SourceAlbum
import io.github.lumine.melux.core.model.SourceArtist
import io.github.lumine.melux.core.model.SourcePlaylist
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.core.model.TrackRef

/** Room cache mappers. Cached rows are a fallback for a failed source call, never the truth. */
internal fun Track.toEntity(now: Long = System.currentTimeMillis()): TrackEntity = TrackEntity(
    key = TrackKeys.of(ref.providerId, ref.trackId),
    providerId = ref.providerId,
    trackId = ref.trackId,
    title = title,
    artists = artists.map { it.name },
    albumTitle = album.title,
    artworkUrl = artworkUrl,
    durationMs = durationMs,
    isrc = isrc,
    version = version,
    explicit = explicit,
    updatedAt = now,
)

internal fun TrackEntity.toTrack(): Track = Track(
    ref = TrackRef(providerId, trackId),
    title = title,
    artists = artists.map { SourceArtist(it) },
    album = SourceAlbum(albumTitle),
    durationMs = durationMs,
    artworkUrl = artworkUrl,
    isrc = isrc,
    version = version,
    explicit = explicit,
)

internal fun SourcePlaylist.toEntity(
    now: Long = System.currentTimeMillis(),
    accountScope: String? = null,
): PlaylistEntity = PlaylistEntity(
    key = PlaylistKeys.of(ref.providerId, ref.playlistId, accountScope),
    providerId = ref.providerId,
    playlistId = ref.playlistId,
    title = title,
    artworkUrl = artworkUrl,
    creatorName = creatorName,
    description = description,
    trackCount = trackCount,
    playCount = playCount,
    updatedAt = now,
)

internal fun PlaylistEntity.toPlaylist(): SourcePlaylist = SourcePlaylist(
    ref = io.github.lumine.melux.core.model.PlaylistRef(providerId, playlistId),
    title = title,
    artworkUrl = artworkUrl,
    creatorName = creatorName,
    trackCount = trackCount,
    description = description,
    playCount = playCount,
)
