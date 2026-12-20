package io.github.lumine.melux.core.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackDao {
    @Upsert
    suspend fun upsert(tracks: List<TrackEntity>)

    @Query("SELECT * FROM tracks WHERE key = :key")
    suspend fun byKey(key: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE key IN (:keys)")
    suspend fun byKeys(keys: List<String>): List<TrackEntity>
}

@Dao
interface PlaylistDao {
    @Upsert
    suspend fun upsert(playlists: List<PlaylistEntity>)

    @Query("SELECT * FROM playlists WHERE key = :key")
    suspend fun byKey(key: String): PlaylistEntity?

    @Query("SELECT * FROM playlists WHERE providerId = :providerId ORDER BY updatedAt DESC")
    fun observeByProvider(providerId: String): Flow<List<PlaylistEntity>>

    @Query("DELETE FROM playlists WHERE key = :key")
    suspend fun delete(key: String)
}

@Dao
interface PlaylistTrackDao {
    @Query(
        """
        SELECT tracks.* FROM playlist_tracks
        JOIN tracks ON tracks.key = playlist_tracks.trackKey
        WHERE playlist_tracks.playlistKey = :playlistKey
        ORDER BY playlist_tracks.position
        LIMIT :limit OFFSET :offset
        """,
    )
    suspend fun page(playlistKey: String, offset: Int, limit: Int): List<TrackEntity>

    @Query("SELECT COUNT(*) FROM playlist_tracks WHERE playlistKey = :playlistKey")
    suspend fun count(playlistKey: String): Int

    @Query("DELETE FROM playlist_tracks WHERE playlistKey = :playlistKey")
    suspend fun clear(playlistKey: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(rows: List<PlaylistTrackEntity>)

    /** Replaces one playlist page while keeping the cached order of the other positions. */
    @Transaction
    suspend fun replacePage(
        playlistKey: String,
        offset: Int,
        rows: List<PlaylistTrackEntity>,
        endReached: Boolean = false,
    ) {
        clearRange(playlistKey, offset, offset + rows.size)
        if (endReached) clearFrom(playlistKey, offset + rows.size)
        insert(rows)
    }

    @Query("DELETE FROM playlist_tracks WHERE playlistKey = :playlistKey AND position >= :from AND position < :to")
    suspend fun clearRange(playlistKey: String, from: Int, to: Int)

    @Query("DELETE FROM playlist_tracks WHERE playlistKey = :playlistKey AND position >= :from")
    suspend fun clearFrom(playlistKey: String, from: Int)
}

@Dao
interface LikeDao {
    @Upsert
    suspend fun upsert(like: LikeEntity)

    @Upsert
    suspend fun upsertAll(likes: List<LikeEntity>)

    @Query("SELECT * FROM likes WHERE trackKey = :trackKey")
    suspend fun byTrackKey(trackKey: String): LikeEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM likes WHERE trackKey = :trackKey)")
    fun observeIsLiked(trackKey: String): Flow<Boolean>

    @Query("SELECT * FROM likes ORDER BY likedAt DESC")
    fun observeAll(): Flow<List<LikeEntity>>

    @Query("SELECT * FROM likes WHERE providerId = :providerId ORDER BY likedAt DESC")
    fun observeByProvider(providerId: String): Flow<List<LikeEntity>>

    @Query("SELECT trackKey FROM likes WHERE providerId = :providerId")
    suspend fun trackKeysByProvider(providerId: String): List<String>

    @Query("DELETE FROM likes WHERE trackKey = :trackKey")
    suspend fun delete(trackKey: String)

    @Query("DELETE FROM likes WHERE providerId = :providerId")
    suspend fun deleteByProvider(providerId: String)
}

@Dao
interface PlaybackHistoryDao {
    @Upsert
    suspend fun upsertTrack(track: TrackEntity)

    @Insert
    suspend fun insertHistory(entry: PlaybackHistoryEntity): Long

    @Upsert
    suspend fun upsertCount(count: PlaybackCountEntity)

    @Query("SELECT * FROM playback_count WHERE trackKey = :trackKey")
    suspend fun countByTrackKey(trackKey: String): PlaybackCountEntity?

    @Query(
        """
        UPDATE playback_count
        SET playCount = playCount + 1,
            totalDurationMs = totalDurationMs + :durationMs,
            lastPlayedAt = CASE WHEN :playedAt > lastPlayedAt THEN :playedAt ELSE lastPlayedAt END
        WHERE trackKey = :trackKey
        """,
    )
    suspend fun incrementExistingCount(trackKey: String, playedAt: Long, durationMs: Long): Int

    /** Persists track metadata, appends one history event, and increments the play counter atomically. */
    @Transaction
    suspend fun recordPlay(track: TrackEntity, playedAt: Long, playedDurationMs: Long = 0) {
        upsertTrack(track)
        insertHistory(PlaybackHistoryEntity(trackKey = track.key, playedAt = playedAt, playedDurationMs = playedDurationMs))
        val updated = incrementExistingCount(track.key, playedAt, playedDurationMs)
        if (updated == 0) {
            upsertCount(
                PlaybackCountEntity(
                    trackKey = track.key,
                    playCount = 1,
                    totalDurationMs = playedDurationMs,
                    lastPlayedAt = playedAt,
                ),
            )
        }
    }

    @Query(
        """
        SELECT tracks.*, h.id AS historyId, h.playedAt, h.playedDurationMs
        FROM playback_history AS h
        INNER JOIN tracks ON tracks.key = h.trackKey
        ORDER BY h.playedAt DESC, h.id DESC
        LIMIT :limit OFFSET :offset
        """,
    )
    suspend fun recent(limit: Int = 50, offset: Int = 0): List<PlaybackHistoryItem>

    @Query(
        """
        SELECT tracks.*, h.id AS historyId, h.playedAt, h.playedDurationMs
        FROM playback_history AS h
        INNER JOIN tracks ON tracks.key = h.trackKey
        ORDER BY h.playedAt DESC, h.id DESC
        LIMIT :limit
        """,
    )
    fun observeRecent(limit: Int = 50): Flow<List<PlaybackHistoryItem>>

    @Query(
        """
        SELECT tracks.*
        FROM (
            SELECT trackKey, MAX(playedAt) AS latest
            FROM playback_history
            GROUP BY trackKey
            ORDER BY latest DESC, trackKey
            LIMIT :limit
        ) AS recent
        INNER JOIN tracks ON tracks.key = recent.trackKey
        ORDER BY recent.latest DESC, recent.trackKey
        """,
    )
    fun observeRecentDistinctTracks(limit: Int = 50): Flow<List<TrackEntity>>

    @Query("SELECT * FROM playback_count ORDER BY playCount DESC, lastPlayedAt DESC LIMIT :limit")
    fun observeMostPlayed(limit: Int = 50): Flow<List<PlaybackCountEntity>>

    @Query("DELETE FROM playback_history WHERE trackKey = :trackKey")
    suspend fun deleteHistoryByTrack(trackKey: String)

    @Query("DELETE FROM playback_history")
    suspend fun clearHistory()

    @Query("DELETE FROM playback_count")
    suspend fun clearCounts()
}

@Dao
interface CachedLyricDao {
    @Upsert
    suspend fun upsert(lyric: CachedLyricEntity)

    @Query("SELECT * FROM cached_lyrics WHERE trackKey = :trackKey")
    suspend fun byTrackKey(trackKey: String): CachedLyricEntity?

    @Query("SELECT * FROM cached_lyrics WHERE trackKey = :trackKey")
    fun observeByTrackKey(trackKey: String): Flow<CachedLyricEntity?>

    @Query("DELETE FROM cached_lyrics WHERE trackKey = :trackKey")
    suspend fun delete(trackKey: String)

    @Query("DELETE FROM cached_lyrics WHERE updatedAt < :beforeEpochMs")
    suspend fun deleteOlderThan(beforeEpochMs: Long)

    @Query("DELETE FROM cached_lyrics")
    suspend fun clear()
}
