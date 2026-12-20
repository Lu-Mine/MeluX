package io.github.lumine.melux.playback

import io.github.lumine.melux.core.db.PlaybackCountEntity
import io.github.lumine.melux.core.db.PlaybackHistoryDao
import io.github.lumine.melux.core.db.PlaybackHistoryEntity
import io.github.lumine.melux.core.db.PlaybackHistoryItem
import io.github.lumine.melux.core.db.TrackEntity
import io.github.lumine.melux.core.model.AudioResource
import io.github.lumine.melux.core.model.CachePolicy
import io.github.lumine.melux.core.model.LyricsCapability
import io.github.lumine.melux.core.model.PlaybackCapability
import io.github.lumine.melux.core.model.PlaybackQuality
import io.github.lumine.melux.core.model.PlaybackResolution
import io.github.lumine.melux.core.model.SourceArtist
import io.github.lumine.melux.core.model.SourceLyrics
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.core.model.TrackRef
import io.github.lumine.melux.playback.cache.HttpRangeAudioCache
import io.github.lumine.melux.playback.engine.FfmpegJvmDeckAudioEngine
import io.github.lumine.melux.playback.engine.NativeDeckAudioEngine
import io.github.lumine.melux.playback.lyrics.LyricsRepository
import io.github.lumine.melux.playback.queue.RepeatMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackCoordinatorTest {

    private class FakeDeckAudioEngine : DeckAudioEngine {
        data class LoadCall(val deckId: Int, val uri: String, val headers: Map<String, String>, val durationMsHint: Long)
        data class CrossfadeCall(val targetDeckId: Int, val durationMs: Int, val curve: CrossfadeCurve)

        val loads = mutableListOf<LoadCall>()
        val crossfades = mutableListOf<CrossfadeCall>()
        val seeks = mutableListOf<Long>()
        var lastEqGains: FloatArray? = null
        var lastEqEnabled: Boolean = false
        var wasapiExclusive: Boolean = false

        var activeDeck: Int = DeckAudioEngine.DECK_A
        var isPlaying: Boolean = false
        var positionMs: Long = 0L
        var durationMs: Long = 0L
        var currentVolume: Float = 1f
        var bass: Float = 0.25f
        var mid: Float = 0.50f
        var treble: Float = 0.15f
        var closed: Boolean = false

        override fun loadDeck(
            deckId: Int,
            sourceUri: String,
            headers: Map<String, String>,
            durationMsHint: Long,
        ): Boolean {
            loads += LoadCall(deckId, sourceUri, headers, durationMsHint)
            if (deckId == activeDeck) {
                durationMs = durationMsHint
                positionMs = 0L
            }
            return true
        }

        override fun play() {
            isPlaying = true
        }

        override fun pause() {
            isPlaying = false
        }

        override fun stop() {
            isPlaying = false
            positionMs = 0L
        }

        override fun seek(positionMs: Long) {
            this.positionMs = positionMs
            seeks += positionMs
        }

        override fun setVolume(volume: Float) {
            this.currentVolume = volume
        }

        override fun crossfadeTo(targetDeckId: Int, durationMs: Int, curve: CrossfadeCurve) {
            crossfades += CrossfadeCall(targetDeckId, durationMs, curve)
        }

        fun simulateCrossfadeFinished(targetDeckId: Int, newDurationMs: Long) {
            activeDeck = targetDeckId
            positionMs = 500L
            durationMs = newDurationMs
            isPlaying = true
        }

        override fun setEqBands(gainsDb: FloatArray, enabled: Boolean, preampDb: Float) {
            lastEqGains = gainsDb.copyOf()
            lastEqEnabled = enabled
        }

        override fun setWasapiMode(mode: WasapiMode, deviceId: String?): Boolean {
            wasapiExclusive = (mode == WasapiMode.EXCLUSIVE)
            return true
        }

        override fun listAudioDevices(): List<AudioDeviceInfo> = listOf(
            AudioDeviceInfo("dev-1", "Speakers (WASAPI)", isDefault = true),
        )

        override fun readTelemetry(out: MutableAudioTelemetry) {
            out.positionMs = positionMs
            out.durationMs = durationMs
            out.activeDeck = activeDeck
            out.isPlaying = isPlaying
            out.bass = bass
            out.mid = mid
            out.treble = treble
            out.peakL = 0.8f
            out.peakR = 0.75f
        }

        override fun close() {
            closed = true
        }
    }

    private class FakePlaybackCapability : PlaybackCapability {
        val resolvedCalls = mutableListOf<Pair<TrackRef, PlaybackQuality?>>()

        override suspend fun resolvePlayback(
            trackRef: TrackRef,
            preferredQuality: PlaybackQuality?,
        ): PlaybackResolution {
            resolvedCalls += trackRef to preferredQuality
            val quality = preferredQuality ?: PlaybackQuality.EXHIGH
            return PlaybackResolution(
                trackRef = trackRef,
                resource = AudioResource(
                    url = "file:///fake/${trackRef.trackId}_${quality.id}.flac",
                    quality = quality,
                    durationMs = 180_000L,
                    cachePolicy = CachePolicy.NO_STORE,
                ),
                availableQualities = listOf(PlaybackQuality.STANDARD, PlaybackQuality.EXHIGH, PlaybackQuality.LOSSLESS),
                selectedQuality = quality,
            )
        }

        override suspend fun listQualities(trackRef: TrackRef): List<PlaybackQuality> =
            listOf(PlaybackQuality.STANDARD, PlaybackQuality.EXHIGH, PlaybackQuality.LOSSLESS)
    }

    private class FakeLyricsCapability : LyricsCapability {
        override suspend fun getLyrics(trackRef: TrackRef): SourceLyrics = SourceLyrics(
            lrc = "[00:00.00]Lyrics for ${trackRef.trackId}\n[00:10.00]Second line",
        )
    }

    private class RecordingHistoryDao : PlaybackHistoryDao {
        val recorded = mutableListOf<Triple<TrackEntity, Long, Long>>()

        override suspend fun upsertTrack(track: TrackEntity) {}
        override suspend fun insertHistory(entry: PlaybackHistoryEntity): Long = 1L
        override suspend fun upsertCount(count: PlaybackCountEntity) {}
        override suspend fun countByTrackKey(trackKey: String): PlaybackCountEntity? = null
        override suspend fun incrementExistingCount(trackKey: String, playedAt: Long, durationMs: Long): Int = 0
        override suspend fun recordPlay(track: TrackEntity, playedAt: Long, playedDurationMs: Long) {
            recorded += Triple(track, playedAt, playedDurationMs)
        }

        override suspend fun recent(limit: Int, offset: Int): List<PlaybackHistoryItem> = emptyList()
        override fun observeRecent(limit: Int): Flow<List<PlaybackHistoryItem>> = emptyFlow()
        override fun observeRecentDistinctTracks(limit: Int): Flow<List<TrackEntity>> = emptyFlow()
        override fun observeMostPlayed(limit: Int): Flow<List<PlaybackCountEntity>> = emptyFlow()
        override suspend fun deleteHistoryByTrack(trackKey: String) {}
        override suspend fun clearHistory() {}
        override suspend fun clearCounts() {}
    }

    private fun track(id: String, durationMs: Long = 180_000L): Track = Track(
        ref = TrackRef("netease", id),
        title = "Song $id",
        artists = listOf(SourceArtist("Artist $id")),
        durationMs = durationMs,
    )

    @Test
    fun `play pause seek next prev quality switch lyrics and history recording work end to end`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val engine = FakeDeckAudioEngine()
        val playbackCap = FakePlaybackCapability()
        val lyricsRepo = LyricsRepository(cachedLyricDao = null, capability = FakeLyricsCapability())
        val historyDao = RecordingHistoryDao()
        val cacheDir = createTempDirectory("melux-coord-test-")
        var now = 10_000L

        try {
            HttpRangeAudioCache(cacheDir).use { cache ->
                val coordinator = PlaybackCoordinator(
                    engine = engine,
                    playbackCapability = playbackCap,
                    audioCache = cache,
                    scope = scope,
                    lyricsRepository = lyricsRepo,
                    historyDao = historyDao,
                    clock = { now },
                    startMonitorLoop = false,
                )

                val t1 = track("101")
                val t2 = track("102")
                coordinator.playTracks(listOf(t1, t2), startIndex = 0)
                scope.advanceUntilIdle()

                assertEquals(PlaybackState.PLAYING, coordinator.status.value.state)
                assertEquals(t1, coordinator.status.value.currentTrack)
                assertTrue(engine.isPlaying)
                assertEquals(1, engine.loads.size)
                assertEquals(1, historyDao.recorded.size)
                assertEquals("101", historyDao.recorded.first().first.trackId)

                // Lyrics loaded asynchronously for t1
                val loadedLyrics = coordinator.lyrics.value
                assertNotNull(loadedLyrics)
                assertEquals("Lyrics for 101", loadedLyrics.lines.first().text)

                // Zero-alloc leaf telemetry polling works without StateFlow
                val telemetry = MutableAudioTelemetry()
                engine.positionMs = 42_500L
                coordinator.readTelemetry(telemetry)
                assertEquals(42_500L, telemetry.positionMs)
                assertEquals(42_500L, coordinator.currentPositionMs())
                assertEquals(0.25f, coordinator.currentSpectrum().bass)

                // Pause & resume
                coordinator.pause()
                assertEquals(PlaybackState.PAUSED, coordinator.status.value.state)
                assertFalse(engine.isPlaying)
                coordinator.play()
                assertEquals(PlaybackState.PLAYING, coordinator.status.value.state)
                assertTrue(engine.isPlaying)

                // Seek
                coordinator.seekTo(60_000L)
                assertEquals(60_000L, engine.positionMs)

                // Quality switch re-resolves current track and resumes at same position (60_000 ms)
                coordinator.selectQuality(PlaybackQuality.LOSSLESS)
                scope.advanceUntilIdle()
                assertEquals(PlaybackQuality.LOSSLESS, coordinator.selectedQuality.value)
                assertEquals(60_000L, engine.positionMs)
                assertTrue(engine.loads.last().uri.contains("lossless"))
                assertTrue(coordinator.status.value.isPlaying)

                // Skip next -> loads t2
                coordinator.skipNext()
                scope.advanceUntilIdle()
                assertEquals(t2, coordinator.status.value.currentTrack)
                assertEquals(1, coordinator.queue.value.currentIndex)
                assertEquals("Lyrics for 102", coordinator.lyrics.value?.lines?.first()?.text)

                // Skip previous when position <= 3s goes back to t1
                engine.positionMs = 1_000L
                coordinator.skipPrevious()
                scope.advanceUntilIdle()
                assertEquals(t1, coordinator.status.value.currentTrack)
                assertEquals(0, coordinator.queue.value.currentIndex)

                // EQ & WASAPI controls forward cleanly
                coordinator.setEqPreset(EqualizerPreset.ROCK)
                coordinator.setEqEnabled(true)
                assertTrue(engine.lastEqEnabled)
                assertEquals(EqualizerPreset.ROCK.gainsDb, engine.lastEqGains?.toList())
                assertTrue(coordinator.setWasapiMode(WasapiMode.EXCLUSIVE))
                assertEquals(WasapiMode.EXCLUSIVE, coordinator.wasapiMode.value)

                coordinator.close()
                assertTrue(engine.closed)
            }
        } finally {
            Files.walk(cacheDir).use { w -> w.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
        }
    }

    @Test
    fun `AutoMix preloads inactive deck triggers crossfade and promotes queue seamlessly`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val engine = FakeDeckAudioEngine()
        val playbackCap = FakePlaybackCapability()
        val historyDao = RecordingHistoryDao()
        val cacheDir = createTempDirectory("melux-automix-test-")

        try {
            HttpRangeAudioCache(cacheDir).use { cache ->
                val coordinator = PlaybackCoordinator(
                    engine = engine,
                    playbackCapability = playbackCap,
                    audioCache = cache,
                    scope = scope,
                    historyDao = historyDao,
                    startMonitorLoop = false,
                )

                val t1 = track("201", durationMs = 180_000L)
                val t2 = track("202", durationMs = 180_000L)
                coordinator.setAutoMixConfig(
                    AutoMixConfig(
                        enabled = true,
                        preloadWindowMs = 15_000L,
                        crossfadeDurationMs = 6_000,
                        curve = CrossfadeCurve.EQUAL_POWER,
                        useBeatNet = false,
                    ),
                )

                coordinator.playTracks(listOf(t1, t2), startIndex = 0)
                scope.advanceUntilIdle()
                assertEquals(DeckAudioEngine.DECK_A, engine.activeDeck)
                assertEquals(AutoMixPhase.IDLE, coordinator.autoMixState.value.phase)

                // Enter 15s preload window (at 166s of 180s -> 14s left)
                engine.positionMs = 166_000L
                coordinator.tickMonitor()
                scope.advanceUntilIdle()

                assertEquals(AutoMixPhase.READY, coordinator.autoMixState.value.phase)
                assertEquals(DeckAudioEngine.DECK_B, coordinator.autoMixState.value.targetDeckId)
                assertEquals(2, engine.loads.size)
                assertEquals(DeckAudioEngine.DECK_B, engine.loads.last().deckId)
                assertTrue(engine.loads.last().uri.contains("202"))

                // Reach crossfade start point (180s - 6s = 174s)
                engine.positionMs = 174_500L
                coordinator.tickMonitor()
                assertEquals(AutoMixPhase.CROSSFADING, coordinator.autoMixState.value.phase)
                assertEquals(1, engine.crossfades.size)
                assertEquals(DeckAudioEngine.DECK_B, engine.crossfades.first().targetDeckId)
                assertEquals(6_000, engine.crossfades.first().durationMs)
                assertEquals(CrossfadeCurve.EQUAL_POWER, engine.crossfades.first().curve)

                // Engine promotes Deck B after overlap completes
                engine.simulateCrossfadeFinished(DeckAudioEngine.DECK_B, 180_000L)
                coordinator.tickMonitor()
                scope.advanceUntilIdle()

                assertEquals(AutoMixPhase.IDLE, coordinator.autoMixState.value.phase)
                assertEquals(1, coordinator.queue.value.currentIndex)
                assertEquals(t2, coordinator.status.value.currentTrack)
                assertEquals(DeckAudioEngine.DECK_B, coordinator.status.value.activeDeck)
                // Crucially, Deck B was NOT reloaded after promotion (load count remains 2)
                assertEquals(2, engine.loads.size)

                coordinator.close()
            }
        } finally {
            Files.walk(cacheDir).use { w -> w.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
        }
    }

    @Test
    fun `natural track completion honors RepeatMode ONE and SleepTimer stopAfterCurrentTrack`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val engine = FakeDeckAudioEngine()
        val playbackCap = FakePlaybackCapability()
        val cacheDir = createTempDirectory("melux-complete-test-")

        try {
            HttpRangeAudioCache(cacheDir).use { cache ->
                val coordinator = PlaybackCoordinator(
                    engine = engine,
                    playbackCapability = playbackCap,
                    audioCache = cache,
                    scope = scope,
                    startMonitorLoop = false,
                )

                val t1 = track("301", durationMs = 180_000L)
                val t2 = track("302", durationMs = 180_000L)
                coordinator.playTracks(listOf(t1, t2), startIndex = 0)
                scope.advanceUntilIdle()

                // RepeatMode.ONE restarts current track at 0ms when it ends
                coordinator.setRepeatMode(RepeatMode.ONE)
                engine.positionMs = 180_000L
                engine.isPlaying = false
                coordinator.tickMonitor()
                assertEquals(0L, engine.positionMs)
                assertTrue(engine.isPlaying)
                assertEquals(t1, coordinator.status.value.currentTrack)

                // SleepTimer stopAfterCurrentTrack intercepts track end and pauses
                coordinator.setRepeatMode(RepeatMode.OFF)
                coordinator.startSleepTimer(durationMs = 0L, stopAfterCurrentTrack = true)
                assertTrue(coordinator.sleepTimer.value.active)
                engine.positionMs = 180_000L
                engine.isPlaying = false
                coordinator.tickMonitor()
                assertEquals(PlaybackState.PAUSED, coordinator.status.value.state)
                assertFalse(coordinator.sleepTimer.value.active)

                coordinator.close()
            }
        } finally {
            Files.walk(cacheDir).use { w -> w.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
        }
    }

    @Test
    fun `engine helpers compute exact crossfade gains ring buffer wraparound and device parsing`() {
        val gains = FloatArray(2)
        FfmpegJvmDeckAudioEngine.computeCrossfadeGains(0f, CrossfadeCurve.EQUAL_POWER, gains)
        assertEquals(1f, gains[0], 1e-5f)
        assertEquals(0f, gains[1], 1e-5f)

        FfmpegJvmDeckAudioEngine.computeCrossfadeGains(0.5f, CrossfadeCurve.EQUAL_POWER, gains)
        // Equal power midpoint: cos^2(pi/4) + sin^2(pi/4) == 1.0
        assertEquals(1f, gains[0] * gains[0] + gains[1] * gains[1], 1e-4f)

        FfmpegJvmDeckAudioEngine.computeCrossfadeGains(1f, CrossfadeCurve.EXPONENTIAL, gains)
        assertEquals(0f, gains[0], 1e-5f)
        assertEquals(1f, gains[1], 1e-5f)

        // Ring buffer wraparound integrity
        val ring = FfmpegJvmDeckAudioEngine.StereoFloatRingBuffer(capacityFrames = 8)
        val first = FloatArray(12) { it.toFloat() } // 6 stereo frames
        assertEquals(6, ring.write(first, 0, 6))
        val out1 = FloatArray(8)
        assertEquals(4, ring.read(out1, 4)) // 2 frames left, readPos=4, writePos=6
        assertEquals(0f, out1[0])
        assertEquals(7f, out1[7])

        val second = FloatArray(12) { (100 + it).toFloat() } // 6 stereo frames wraps past 8
        assertEquals(6, ring.write(second, 0, 6))
        val out2 = FloatArray(16)
        assertEquals(8, ring.read(out2, 8))
        assertEquals(8f, out2[0])
        assertEquals(11f, out2[3])
        assertEquals(100f, out2[4])
        assertEquals(111f, out2[15])

        // Native bridge helpers
        val flat = NativeDeckAudioEngine.flattenHeaders(linkedMapOf("Referer" to "https://a", "Cookie" to "k=v"))
        assertEquals(listOf("Referer", "https://a", "Cookie", "k=v"), flat.toList())
        val dev = NativeDeckAudioEngine.parseDeviceEntry("{id-1}\tHeadphones\t1")
        assertEquals(AudioDeviceInfo("{id-1}", "Headphones", isDefault = true), dev)
    }
}
