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
