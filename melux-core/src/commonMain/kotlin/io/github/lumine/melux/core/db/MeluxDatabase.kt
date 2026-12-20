package io.github.lumine.melux.core.db

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

@Database(
    entities = [
        TrackEntity::class,
        PlaylistEntity::class,
        PlaylistTrackEntity::class,
        LikeEntity::class,
        PlaybackHistoryEntity::class,
        PlaybackCountEntity::class,
        CachedLyricEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
@TypeConverters(Converters::class)
@ConstructedBy(MeluxDatabaseConstructor::class)
abstract class MeluxDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun playlistTrackDao(): PlaylistTrackDao
    abstract fun likeDao(): LikeDao
    abstract fun playbackHistoryDao(): PlaybackHistoryDao
    abstract fun cachedLyricDao(): CachedLyricDao

    companion object {
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `likes` (
                        `trackKey` TEXT NOT NULL,
                        `providerId` TEXT NOT NULL,
                        `trackId` TEXT NOT NULL,
                        `likedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`trackKey`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_likes_providerId` ON `likes` (`providerId`)")
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_likes_likedAt` ON `likes` (`likedAt`)")

                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `playback_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `trackKey` TEXT NOT NULL,
                        `playedAt` INTEGER NOT NULL,
                        `playedDurationMs` INTEGER NOT NULL,
                        FOREIGN KEY(`trackKey`) REFERENCES `tracks`(`key`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_playback_history_trackKey` ON `playback_history` (`trackKey`)")
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_playback_history_playedAt` ON `playback_history` (`playedAt`)")

                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `playback_count` (
                        `trackKey` TEXT NOT NULL,
                        `playCount` INTEGER NOT NULL,
                        `totalDurationMs` INTEGER NOT NULL,
                        `lastPlayedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`trackKey`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_playback_count_playCount` ON `playback_count` (`playCount`)")
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_playback_count_lastPlayedAt` ON `playback_count` (`lastPlayedAt`)")

                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cached_lyrics` (
                        `trackKey` TEXT NOT NULL,
                        `lrc` TEXT,
                        `translatedLrc` TEXT,
                        `romanizedLrc` TEXT,
                        `verbatimText` TEXT,
                        `format` TEXT NOT NULL,
                        `offsetMs` INTEGER NOT NULL,
                        `isPureMusic` INTEGER NOT NULL,
                        `sourceName` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`trackKey`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_lyrics_updatedAt` ON `cached_lyrics` (`updatedAt`)")
            }
        }

        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)
    }
}
