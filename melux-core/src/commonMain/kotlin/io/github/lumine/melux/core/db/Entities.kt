package io.github.lumine.melux.core.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.lumine.melux.core.model.ContentRefKey

/**
 * Cached catalog metadata. `key` is the reversible [ContentRefKey] of the source identity, so
 * opaque provider IDs survive round-trips without being coerced into numbers.
 */
@Entity(tableName = "tracks")
data class TrackEntity(
    @PrimaryKey val key: String,
    val providerId: String,
    val trackId: String,
    val title: String,
    val artists: List<String>,
    val albumTitle: String,
    val artworkUrl: String,
    val durationMs: Long,
    val isrc: String?,
    val version: String?,
    val explicit: Boolean,
    val updatedAt: Long,
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey val key: String,
    val providerId: String,
    val playlistId: String,
    val title: String,
    val artworkUrl: String,
    val creatorName: String,
    val description: String?,
    val trackCount: Int,
    val playCount: Long?,
    val updatedAt: Long,
)

/** Playlist positions keep repeated recordings, so the primary key is the position, not the track. */
@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistKey", "position"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["key"],
            childColumns = ["playlistKey"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("trackKey")],
)
data class PlaylistTrackEntity(
    val playlistKey: String,
    val position: Int,
    val trackKey: String,
    val addedAt: Long,
)

object TrackKeys {
    fun of(providerId: String, trackId: String): String = ContentRefKey.encode(providerId, trackId)
}

object PlaylistKeys {
    fun of(providerId: String, playlistId: String, accountScope: String? = null): String {
        val contentKey = ContentRefKey.encode(providerId, playlistId)
        return if (accountScope == null) contentKey else "$contentKey:${ContentRefKey.encode(providerId, accountScope)}"
    }
}
