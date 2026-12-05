package io.github.lumine.melux.core.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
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
