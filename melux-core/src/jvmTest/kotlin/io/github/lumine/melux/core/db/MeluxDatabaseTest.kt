package io.github.lumine.melux.core.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import io.github.lumine.melux.core.model.LyricFormat
import io.github.lumine.melux.core.model.SourceLyrics
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class MeluxDatabaseTest {
    @Test
    fun `playlist pages keep order and duplicate recordings`() = runBlocking {
        val file = Files.createTempDirectory("melux-db").resolve("melux.db")
        val database = Room.databaseBuilder<MeluxDatabase>(name = file.toAbsolutePath().toString())
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        try {
            val tracks = database.trackDao()
            val playlists = database.playlistDao()
            val rows = database.playlistTrackDao()
            val playlistKey = PlaylistKeys.of("netease", "3778678")

            tracks.upsert(
                listOf(
                    track("netease", "1", "First"),
                    track("netease", "2", "Second"),
                ),
            )
            playlists.upsert(listOf(playlist(playlistKey)))
            rows.replacePage(
                playlistKey,
                offset = 0,
                rows = listOf(
                    PlaylistTrackEntity(playlistKey, 0, TrackKeys.of("netease", "1"), 1),
                    PlaylistTrackEntity(playlistKey, 1, TrackKeys.of("netease", "2"), 1),
                    PlaylistTrackEntity(playlistKey, 2, TrackKeys.of("netease", "1"), 1),
                ),
            )

            assertEquals(3, rows.count(playlistKey))
            assertEquals(
                listOf("First", "Second", "First"),
                rows.page(playlistKey, offset = 0, limit = 10).map { it.title },
            )
            assertEquals(listOf("Second"), rows.page(playlistKey, offset = 1, limit = 1).map { it.title })

            rows.replacePage(
                playlistKey,
                offset = 1,
                rows = listOf(PlaylistTrackEntity(playlistKey, 1, TrackKeys.of("netease", "1"), 2)),
                endReached = true,
            )
            assertEquals(2, rows.count(playlistKey))
            assertEquals(
                listOf("First", "First"),
                rows.page(playlistKey, offset = 0, limit = 10).map { it.title },
            )
            assertEquals(listOf("First", "Second"), tracks.byKeys(listOf(TrackKeys.of("netease", "1"), TrackKeys.of("netease", "2"))).map { it.title }.sorted())
            assertTrue(playlists.byKey(playlistKey) != null)
        } finally {
            database.close()
        }
    }

    @Test
    fun `likes, playback history, playback counts, and cached lyrics persist cleanly`() = runBlocking {
        val file = Files.createTempDirectory("melux-db-v2").resolve("melux.db")
        val database = Room.databaseBuilder<MeluxDatabase>(name = file.toAbsolutePath().toString())
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(*MeluxDatabase.MIGRATIONS)
            .build()
        try {
            val likes = database.likeDao()
            val history = database.playbackHistoryDao()
            val lyrics = database.cachedLyricDao()

            val t1 = track("netease", "101", "Song One")
            val t2 = track("netease", "202", "Song Two")

            // Likes CRUD
            likes.upsert(LikeEntity(t1.key, "netease", "101", likedAt = 1_000L))
            likes.upsertAll(listOf(LikeEntity(t2.key, "netease", "202", likedAt = 2_000L)))
            assertTrue(likes.observeIsLiked(t1.key).first())
            assertEquals(listOf(t2.key, t1.key), likes.observeByProvider("netease").first().map { it.trackKey })
            assertEquals(setOf(t1.key, t2.key), likes.trackKeysByProvider("netease").toSet())
            likes.delete(t1.key)
            assertFalse(likes.observeIsLiked(t1.key).first())
            assertNull(likes.byTrackKey(t1.key))

            // Playback history + counts
            history.recordPlay(t1, playedAt = 10_000L, playedDurationMs = 120_000L)
            history.recordPlay(t2, playedAt = 20_000L, playedDurationMs = 180_000L)
            history.recordPlay(t1, playedAt = 30_000L, playedDurationMs = 150_000L)

            val recentItems = history.recent(limit = 10, offset = 0)
            assertEquals(listOf("Song One", "Song Two", "Song One"), recentItems.map { it.track.title })
            assertEquals(listOf(30_000L, 20_000L, 10_000L), recentItems.map { it.playedAt })

            val distinctRecent = history.observeRecentDistinctTracks(limit = 10).first()
            assertEquals(listOf("Song One", "Song Two"), distinctRecent.map { it.title })

            val t1Count = history.countByTrackKey(t1.key)
            assertNotNull(t1Count)
            assertEquals(2, t1Count.playCount)
            assertEquals(270_000L, t1Count.totalDurationMs)
            assertEquals(30_000L, t1Count.lastPlayedAt)

            val mostPlayed = history.observeMostPlayed(limit = 10).first()
            assertEquals(listOf(t1.key, t2.key), mostPlayed.map { it.trackKey })

            history.deleteHistoryByTrack(t1.key)
            assertEquals(listOf("Song Two"), history.recent(limit = 10).map { it.track.title })
            history.clearHistory()
            assertTrue(history.recent(limit = 10).isEmpty())

            // Cached lyrics CRUD + round-trip
            val sourceLyric = SourceLyrics(
                lrc = "[00:00.00]Line 1",
                translatedLrc = "[00:00.00]第一行",
                romanizedLrc = "[00:00.00]di yi hang",
                verbatimText = "[0,1000](0,500,0)Line(500,500,0) 1",
                format = LyricFormat.YRC,
                offsetMs = -150L,
                isPureMusic = false,
                sourceName = "网易云音乐",
            )
            lyrics.upsert(sourceLyric.toCachedEntity(t1.key, updatedAt = 50_000L))
            lyrics.upsert(
                SourceLyrics(lrc = "[00:00.00]Old").toCachedEntity(t2.key, sourceName = "Mock", updatedAt = 10_000L),
            )
            val loaded = lyrics.byTrackKey(t1.key)
            assertNotNull(loaded)
            assertEquals(sourceLyric, loaded.toSourceLyrics())
            assertEquals(sourceLyric, lyrics.observeByTrackKey(t1.key).first()?.toSourceLyrics())

            lyrics.deleteOlderThan(20_000L)
            assertNull(lyrics.byTrackKey(t2.key))
            assertNotNull(lyrics.byTrackKey(t1.key))
            lyrics.clear()
            assertNull(lyrics.byTrackKey(t1.key))
        } finally {
            database.close()
        }
    }

    @Test
    fun `migration from version 1 to version 2 preserves catalog data and enables v2 tables`() = runBlocking {
        val file = Files.createTempDirectory("melux-db-migrate").resolve("melux.db")
        val path = file.toAbsolutePath().toString()
        val trackKey = TrackKeys.of("netease", "33894312")
        val playlistKey = PlaylistKeys.of("netease", "3778678")

        // Seed an exact version-1 database using the exported v1 schema DDL.
        val driver = BundledSQLiteDriver()
        val v1Connection = driver.open(path)
        try {
            v1Connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `tracks` (`key` TEXT NOT NULL, `providerId` TEXT NOT NULL, `trackId` TEXT NOT NULL, `title` TEXT NOT NULL, `artists` TEXT NOT NULL, `albumTitle` TEXT NOT NULL, `artworkUrl` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `isrc` TEXT, `version` TEXT, `explicit` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`key`))",
            )
            v1Connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `playlists` (`key` TEXT NOT NULL, `providerId` TEXT NOT NULL, `playlistId` TEXT NOT NULL, `title` TEXT NOT NULL, `artworkUrl` TEXT NOT NULL, `creatorName` TEXT NOT NULL, `description` TEXT, `trackCount` INTEGER NOT NULL, `playCount` INTEGER, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`key`))",
            )
            v1Connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `playlist_tracks` (`playlistKey` TEXT NOT NULL, `position` INTEGER NOT NULL, `trackKey` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`playlistKey`, `position`), FOREIGN KEY(`playlistKey`) REFERENCES `playlists`(`key`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            v1Connection.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_playlist_tracks_trackKey` ON `playlist_tracks` (`trackKey`)",
            )
            v1Connection.execSQL(
                "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
            )
            v1Connection.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'f6e659e2d1ac38108140c9334f3b77d0')",
            )
            v1Connection.execSQL(
                "INSERT INTO tracks VALUES ('$trackKey', 'netease', '33894312', 'Migrated Song', 'Artist A', 'Album A', '', 210000, NULL, NULL, 0, 100)",
            )
            v1Connection.execSQL(
                "INSERT INTO playlists VALUES ('$playlistKey', 'netease', '3778678', 'Hot List', '', 'Owner', NULL, 1, NULL, 100)",
            )
            v1Connection.execSQL(
                "INSERT INTO playlist_tracks VALUES ('$playlistKey', 0, '$trackKey', 100)",
            )
            v1Connection.execSQL("PRAGMA user_version = 1")
        } finally {
            v1Connection.close()
        }

        // Open with Room v2 + MIGRATION_1_2 and verify both preserved v1 rows and new v2 tables.
        val migrated = Room.databaseBuilder<MeluxDatabase>(name = path)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(*MeluxDatabase.MIGRATIONS)
            .build()
        try {
            val existingTrack = migrated.trackDao().byKey(trackKey)
            assertNotNull(existingTrack)
            assertEquals("Migrated Song", existingTrack.title)
            assertEquals(listOf("Migrated Song"), migrated.playlistTrackDao().page(playlistKey, 0, 10).map { it.title })

            migrated.likeDao().upsert(LikeEntity(trackKey, "netease", "33894312", likedAt = 5_000L))
            assertTrue(migrated.likeDao().observeIsLiked(trackKey).first())

            migrated.playbackHistoryDao().recordPlay(existingTrack, playedAt = 6_000L, playedDurationMs = 90_000L)
            assertEquals(1, migrated.playbackHistoryDao().countByTrackKey(trackKey)?.playCount)
            assertEquals(1, migrated.playbackHistoryDao().recent(limit = 5).size)

            migrated.cachedLyricDao().upsert(
                SourceLyrics(lrc = "[00:00.00]Migrated").toCachedEntity(trackKey, sourceName = "netease", updatedAt = 7_000L),
            )
            assertEquals("[00:00.00]Migrated", migrated.cachedLyricDao().byTrackKey(trackKey)?.lrc)
        } finally {
            migrated.close()
        }
    }

    private fun track(providerId: String, trackId: String, title: String) = TrackEntity(
        key = TrackKeys.of(providerId, trackId),
        providerId = providerId,
        trackId = trackId,
        title = title,
        artists = listOf("Artist", "Featuring"),
        albumTitle = "Album",
        artworkUrl = "",
        durationMs = 1_000,
        isrc = null,
        version = null,
        explicit = false,
        updatedAt = 0,
    )

    private fun playlist(key: String) = PlaylistEntity(
        key = key,
        providerId = "netease",
        playlistId = "3778678",
        title = "Playlist",
        artworkUrl = "",
        creatorName = "Creator",
        description = null,
        trackCount = 3,
        playCount = null,
        updatedAt = 0,
    )
}
