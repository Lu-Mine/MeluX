package io.github.lumine.melux.core.db

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.lumine.melux.core.model.ContentRefKey
import io.github.lumine.melux.core.model.LyricFormat
import io.github.lumine.melux.core.model.SourceLyrics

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

@Entity(
    tableName = "likes",
    indices = [Index("providerId"), Index("likedAt")],
)
data class LikeEntity(
    @PrimaryKey val trackKey: String,
    val providerId: String,
    val trackId: String,
    val likedAt: Long,
)

@Entity(
    tableName = "playback_history",
    foreignKeys = [
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["key"],
            childColumns = ["trackKey"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("trackKey"), Index("playedAt")],
)
data class PlaybackHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackKey: String,
    val playedAt: Long,
    val playedDurationMs: Long = 0,
)

data class PlaybackHistoryItem(
    @Embedded val track: TrackEntity,
    val historyId: Long,
    val playedAt: Long,
    val playedDurationMs: Long,
)

@Entity(
    tableName = "playback_count",
    indices = [Index("playCount"), Index("lastPlayedAt")],
)
data class PlaybackCountEntity(
    @PrimaryKey val trackKey: String,
    val playCount: Int = 0,
    val totalDurationMs: Long = 0,
    val lastPlayedAt: Long = 0,
)

@Entity(
    tableName = "cached_lyrics",
    indices = [Index("updatedAt")],
)
data class CachedLyricEntity(
    @PrimaryKey val trackKey: String,
    val lrc: String?,
    val translatedLrc: String?,
    val romanizedLrc: String?,
    val verbatimText: String?,
    val format: String,
    val offsetMs: Long = 0,
    val isPureMusic: Boolean = false,
    val sourceName: String,
    val updatedAt: Long,
)

fun CachedLyricEntity.toSourceLyrics(): SourceLyrics = SourceLyrics(
    lrc = lrc,
    translatedLrc = translatedLrc,
    romanizedLrc = romanizedLrc,
    verbatimText = verbatimText,
    format = LyricFormat.entries.firstOrNull { it.name == format } ?: SourceLyrics.inferFormat(lrc, verbatimText),
    offsetMs = offsetMs,
    isPureMusic = isPureMusic,
    sourceName = sourceName.takeIf(String::isNotBlank),
)

fun SourceLyrics.toCachedEntity(
    trackKey: String,
    sourceName: String = this.sourceName.orEmpty(),
    updatedAt: Long,
): CachedLyricEntity = CachedLyricEntity(
    trackKey = trackKey,
    lrc = lrc,
    translatedLrc = translatedLrc,
    romanizedLrc = romanizedLrc,
    verbatimText = verbatimText,
    format = format.name,
    offsetMs = offsetMs,
    isPureMusic = isPureMusic,
    sourceName = sourceName,
    updatedAt = updatedAt,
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
