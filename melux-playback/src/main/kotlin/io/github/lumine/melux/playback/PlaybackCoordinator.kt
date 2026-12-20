package io.github.lumine.melux.playback

import io.github.lumine.melux.core.db.PlaybackHistoryDao
import io.github.lumine.melux.core.db.TrackEntity
import io.github.lumine.melux.core.db.TrackKeys
import io.github.lumine.melux.core.model.LyricsCapability
import io.github.lumine.melux.core.model.PlaybackCapability
import io.github.lumine.melux.core.model.PlaybackQuality
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.core.model.TrackRef
import io.github.lumine.melux.playback.automix.AutoMixController
import io.github.lumine.melux.playback.automix.AutoMixCuePlanner
import io.github.lumine.melux.playback.cache.HttpRangeAudioCache
import io.github.lumine.melux.playback.cache.ResolvedAudioTarget
import io.github.lumine.melux.playback.lyrics.LyricsRepository
import io.github.lumine.melux.playback.lyrics.ParsedLyrics
import io.github.lumine.melux.playback.queue.QueueSnapshot
import io.github.lumine.melux.playback.queue.RepeatMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Single-responsibility playback orchestrator replacing upstream's monolithic `MusicService`.
 *
 * State policy:
 * - Discrete, low-frequency state is exposed via [StateFlow]s (`queue`, `status`, `eqState`,
 *   `wasapiMode`, `autoMixState`, `lyrics`, `selectedQuality`, `availableQualities`, `sleepTimer`).
 * - High-frequency telemetry (`positionMs`, 3-band spectrum, stereo peaks) is NEVER emitted
 *   through StateFlow; UI leaves poll [readTelemetry], [currentPositionMs], or [currentSpectrum].
 */
class PlaybackCoordinator(
    private val engine: DeckAudioEngine,
    private val playbackCapability: PlaybackCapability,
    private val audioCache: HttpRangeAudioCache,
    private val scope: CoroutineScope,
    private val lyricsRepository: LyricsRepository? = null,
    private val historyDao: PlaybackHistoryDao? = null,
    private val cuePlanner: AutoMixCuePlanner? = null,
    private val initialQuality: PlaybackQuality = PlaybackQuality.EXHIGH,
    private val clock: () -> Long = System::currentTimeMillis,
    private val startMonitorLoop: Boolean = true,
) : AutoCloseable {

    private val _queue = MutableStateFlow(QueueSnapshot.EMPTY)
    val queue: StateFlow<QueueSnapshot> = _queue.asStateFlow()

    private val _status = MutableStateFlow(PlaybackStatus())
    val status: StateFlow<PlaybackStatus> = _status.asStateFlow()

    private val _eqState = MutableStateFlow(TenBandEqConfig())
    val eqState: StateFlow<EqState> = _eqState.asStateFlow()

    private val _wasapiMode = MutableStateFlow(WasapiMode.SHARED)
    val wasapiMode: StateFlow<WasapiMode> = _wasapiMode.asStateFlow()

    private val _lyrics = MutableStateFlow<ParsedLyrics?>(null)
    val lyrics: StateFlow<ParsedLyrics?> = _lyrics.asStateFlow()

    private val _selectedQuality = MutableStateFlow(initialQuality)
    val selectedQuality: StateFlow<PlaybackQuality> = _selectedQuality.asStateFlow()

    private val _availableQualities = MutableStateFlow<List<PlaybackQuality>>(emptyList())
    val availableQualities: StateFlow<List<PlaybackQuality>> = _availableQualities.asStateFlow()

    private val autoMixController = AutoMixController(
        engine = engine,
        scope = scope,
        resolveTargetForTrack = ::resolveTargetForPreload,
        cuePlanner = cuePlanner,
    )
    val autoMixState: StateFlow<AutoMixState> = autoMixController.state

    private val sleepTimerController = SleepTimerController(
        scope = scope,
        clock = clock,
        onExpired = { pause() },
    )
    val sleepTimer: StateFlow<SleepTimerState> = sleepTimerController.state

    private val pollScratch = MutableAudioTelemetry()
    private val monitorScratch = MutableAudioTelemetry()
    private var loadJob: Job? = null
    private var lyricsJob: Job? = null
    private var monitorJob: Job? = null
    private var activeTrackUid: String? = null
    private var activeTrackStartedAtMs: Long = 0L
    private var lastObservedPlaying: Boolean = false

    init {
        if (startMonitorLoop) {
            monitorJob = scope.launch {
                while (isActive) {
                    delay(MONITOR_POLL_INTERVAL_MS)
                    tickMonitor()
                }
            }
        }
    }

    // ---- Zero-alloc leaf telemetry polling ----

    fun readTelemetry(out: MutableAudioTelemetry) {
        engine.readTelemetry(out)
    }

    fun currentPositionMs(): Long {
        synchronized(pollScratch) {
            engine.readTelemetry(pollScratch)
            return pollScratch.positionMs
        }
    }

    fun currentSpectrum(): SpectrumSnapshot {
        synchronized(pollScratch) {
            engine.readTelemetry(pollScratch)
            return pollScratch.toSpectrumSnapshot()
        }
    }

    // ---- Queue & transport controls ----

    fun playTrack(track: Track) {
        playTracks(listOf(track), startIndex = 0)
    }

    fun playTracks(
        tracks: List<Track>,
        startIndex: Int = 0,
        shuffle: Boolean = _queue.value.shuffleEnabled,
        random: Random = Random.Default,
    ) {
        val nextQueue = _queue.value.setQueue(
            tracks = tracks,
            startIndex = startIndex,
            shuffle = shuffle,
            random = random,
        )
        _queue.value = nextQueue
        autoMixController.reset()
        val item = nextQueue.currentItem
        if (item == null) {
            stop()
        } else {
            loadAndStartItem(item.uid, item.track, seekToMs = 0L, autoPlay = true)
        }
    }

    fun play() {
        val currentStatus = _status.value
        if (currentStatus.currentTrack == null) {
            val item = _queue.value.currentItem ?: return
            loadAndStartItem(item.uid, item.track, seekToMs = 0L, autoPlay = true)
            return
        }
        if (currentStatus.state == PlaybackState.ENDED) {
            engine.seek(0L)
        }
        engine.play()
        lastObservedPlaying = true
        _status.value = currentStatus.copy(
            state = PlaybackState.PLAYING,
            isPlaying = true,
            isBuffering = false,
            errorMessage = null,
        )
    }

    fun pause() {
        engine.pause()
        lastObservedPlaying = false
        val current = _status.value
        if (current.currentTrack != null) {
            _status.value = current.copy(
                state = PlaybackState.PAUSED,
                isPlaying = false,
                isBuffering = false,
            )
        }
    }

    fun togglePlayPause() {
        if (_status.value.isPlaying) pause() else play()
    }

    fun stop() {
        loadJob?.cancel()
        lyricsJob?.cancel()
        autoMixController.reset()
        engine.stop()
        lastObservedPlaying = false
        activeTrackUid = null
        _lyrics.value = null
        _status.value = PlaybackStatus(
            state = PlaybackState.IDLE,
            currentTrack = null,
            isPlaying = false,
            isBuffering = false,
            durationMs = 0L,
            volume = _status.value.volume,
            activeDeck = DeckAudioEngine.DECK_A,
            errorMessage = null,
        )
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        autoMixController.reset()
        engine.seek(clamped)
    }

    fun skipNext() {
        val currentQueue = _queue.value
        val nextIndex = currentQueue.peekNextItemIndex(manual = true) ?: return
        val updated = currentQueue.jumpTo(nextIndex)
        _queue.value = updated
        autoMixController.reset()
        val item = updated.currentItem ?: return
        loadAndStartItem(item.uid, item.track, seekToMs = 0L, autoPlay = true)
    }

    fun skipPrevious(restartThresholdMs: Long = PREVIOUS_RESTART_THRESHOLD_MS) {
        if (currentPositionMs() > restartThresholdMs && _status.value.currentTrack != null) {
            seekTo(0L)
            return
        }
        val currentQueue = _queue.value
        val prevIndex = currentQueue.peekPreviousItemIndex()
        if (prevIndex == null) {
            if (_status.value.currentTrack != null) seekTo(0L)
            return
        }
        val updated = currentQueue.jumpTo(prevIndex)
        _queue.value = updated
        autoMixController.reset()
        val item = updated.currentItem ?: return
        loadAndStartItem(item.uid, item.track, seekToMs = 0L, autoPlay = true)
    }

    fun jumpToQueueIndex(index: Int) {
        val currentQueue = _queue.value
        if (index !in currentQueue.items.indices) return
        val updated = currentQueue.jumpTo(index)
        _queue.value = updated
        autoMixController.reset()
        val item = updated.currentItem ?: return
        loadAndStartItem(item.uid, item.track, seekToMs = 0L, autoPlay = true)
    }

    fun enqueueNext(track: Track) {
        val wasEmpty = _queue.value.isEmpty
        val updated = _queue.value.enqueueNext(track)
        _queue.value = updated
        autoMixController.reset()
        if (wasEmpty) {
            updated.currentItem?.let { loadAndStartItem(it.uid, it.track, 0L, autoPlay = true) }
        }
    }

    fun appendToQueue(track: Track) {
        val wasEmpty = _queue.value.isEmpty
        val updated = _queue.value.append(track)
        _queue.value = updated
        if (wasEmpty) {
            updated.currentItem?.let { loadAndStartItem(it.uid, it.track, 0L, autoPlay = true) }
        }
    }

    fun removeFromQueue(index: Int) {
        val previous = _queue.value
        if (index !in previous.items.indices) return
        val removedCurrent = index == previous.currentIndex
        val updated = previous.removeAt(index)
        _queue.value = updated
        autoMixController.reset()
        if (updated.isEmpty) {
            stop()
        } else if (removedCurrent) {
            updated.currentItem?.let {
                loadAndStartItem(it.uid, it.track, seekToMs = 0L, autoPlay = _status.value.isPlaying)
            }
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val updated = _queue.value.move(fromIndex, toIndex)
        if (updated != _queue.value) {
            _queue.value = updated
            autoMixController.reset()
        }
    }

    fun clearQueue() {
        _queue.value = _queue.value.clear()
        stop()
    }

    fun toggleShuffle(random: Random = Random.Default) {
        _queue.value = _queue.value.toggleShuffle(random)
        autoMixController.reset()
    }

    fun cycleRepeatMode() {
        _queue.value = _queue.value.cycleRepeat()
        autoMixController.reset()
    }

    fun setRepeatMode(mode: RepeatMode) {
        _queue.value = _queue.value.setRepeatMode(mode)
        autoMixController.reset()
    }

    // ---- Volume, Quality, EQ, WASAPI, AutoMix, Sleep Timer ----

    fun setVolume(volume: Float) {
        val clamped = if (volume.isFinite()) volume.coerceIn(0f, 1f) else 1f
        engine.setVolume(clamped)
        _status.value = _status.value.copy(volume = clamped)
    }

    fun selectQuality(quality: PlaybackQuality) {
        _selectedQuality.value = quality
        val currentItem = _queue.value.currentItem ?: return
        val resumePos = currentPositionMs()
        val wasPlaying = _status.value.isPlaying
        autoMixController.reset()
        loadAndStartItem(
            uid = currentItem.uid,
            track = currentItem.track,
            seekToMs = resumePos,
            autoPlay = wasPlaying,
            recordHistory = false,
        )
    }

    fun setEqConfig(config: TenBandEqConfig) {
        val normalized = config.normalized()
        _eqState.value = normalized
        engine.setEqBands(normalized.toFloatArray(), normalized.enabled, normalized.preampDb)
    }

    fun setEqEnabled(enabled: Boolean) {
        setEqConfig(_eqState.value.copy(enabled = enabled))
    }

    fun setEqPreset(preset: EqualizerPreset) {
        setEqConfig(TenBandEqConfig.fromPreset(preset, enabled = _eqState.value.enabled))
    }

    fun setEqBand(bandIndex: Int, gainDb: Float) {
        if (bandIndex !in 0 until TenBandEqConfig.BAND_COUNT) return
        val current = _eqState.value
        val updatedGains = current.gainsDb.toMutableList().apply {
            this[bandIndex] = if (gainDb.isFinite()) {
                gainDb.coerceIn(TenBandEqConfig.MIN_GAIN_DB, TenBandEqConfig.MAX_GAIN_DB)
            } else {
                0f
            }
        }
        setEqConfig(current.copy(gainsDb = updatedGains, preset = EqualizerPreset.CUSTOM))
    }

    fun setWasapiMode(mode: WasapiMode, deviceId: String? = null): Boolean {
        val accepted = engine.setWasapiMode(mode, deviceId)
        _wasapiMode.value = if (accepted) mode else WasapiMode.SHARED
        return accepted
    }

    fun listAudioDevices(): List<AudioDeviceInfo> = engine.listAudioDevices()

    fun setAutoMixConfig(config: AutoMixConfig) {
        autoMixController.updateConfig(config)
    }

    fun startSleepTimer(durationMs: Long, stopAfterCurrentTrack: Boolean = false) {
        sleepTimerController.start(durationMs, stopAfterCurrentTrack)
    }

    fun cancelSleepTimer() {
        sleepTimerController.cancel()
    }

    // ---- Monitor tick (called periodically by monitorLoop or explicitly by tests) ----

    fun tickMonitor() {
        synchronized(monitorScratch) {
            engine.readTelemetry(monitorScratch)
            val posMs = monitorScratch.positionMs
            val durMs = monitorScratch.durationMs.takeIf { it > 0L } ?: _status.value.durationMs
            val activeDeck = monitorScratch.activeDeck
            val enginePlaying = monitorScratch.isPlaying

            val currentQueue = _queue.value
            val currentItem = currentQueue.currentItem

            // 1. Drive AutoMix preload & crossfade
            if (currentItem != null) {
                val nextTrack = currentQueue.peekNextItem(manual = false)?.track
                autoMixController.onTick(
                    activeTrackUid = currentItem.uid,
                    activeTrack = currentItem.track,
                    nextTrack = nextTrack,
                    activeDeck = activeDeck,
                    positionMs = posMs,
                    durationMs = durMs,
                    isPlaying = enginePlaying,
                    onCrossfadeCompleted = { incomingTrack, promotedDeck ->
                        handleAutoMixPromoted(incomingTrack, promotedDeck)
                    },
                )
            }

            // 2. Detect natural track completion
            if (lastObservedPlaying && !enginePlaying && _status.value.state == PlaybackState.PLAYING) {
                val nearEnd = durMs > 0L && posMs >= (durMs - TRACK_END_TOLERANCE_MS).coerceAtLeast(0L)
                if (nearEnd) {
                    lastObservedPlaying = false
                    handleNaturalTrackEnded()
                }
            }
        }
    }

    override fun close() {
        monitorJob?.cancel()
        loadJob?.cancel()
        lyricsJob?.cancel()
        autoMixController.reset()
        sleepTimerController.cancel()
        engine.close()
    }

    private fun handleAutoMixPromoted(incomingTrack: Track, promotedDeck: Int) {
        val previousTrack = _status.value.currentTrack
        val currentQueue = _queue.value
        val nextIdx = currentQueue.peekNextItemIndex(manual = false)
        if (nextIdx != null) {
            val updatedQueue = currentQueue.jumpTo(nextIdx)
            _queue.value = updatedQueue
            activeTrackUid = updatedQueue.currentItem?.uid
        }
        val now = clock()
        if (previousTrack != null) {
            recordPlayHistoryAsync(previousTrack, activeTrackStartedAtMs, (now - activeTrackStartedAtMs).coerceAtLeast(0L))
        }
        activeTrackStartedAtMs = now
        lastObservedPlaying = true
        _status.value = _status.value.copy(
            state = PlaybackState.PLAYING,
            currentTrack = incomingTrack,
            isPlaying = true,
            isBuffering = false,
            durationMs = incomingTrack.durationMs,
            activeDeck = promotedDeck,
            errorMessage = null,
        )
        fetchLyricsAsync(incomingTrack.ref)
        refreshQualitiesAsync(incomingTrack.ref)
    }

    private fun handleNaturalTrackEnded() {
        val finishedTrack = _status.value.currentTrack
        if (finishedTrack != null) {
            val playedMs = (clock() - activeTrackStartedAtMs).coerceAtLeast(0L)
            recordPlayHistoryAsync(finishedTrack, activeTrackStartedAtMs, playedMs)
        }

        if (sleepTimerController.consumeTrackCompletionIfArmed()) {
            _status.value = _status.value.copy(
                state = PlaybackState.PAUSED,
                isPlaying = false,
            )
            return
        }

        val currentQueue = _queue.value
        if (currentQueue.repeatMode == RepeatMode.ONE) {
            engine.seek(0L)
            engine.play()
            activeTrackStartedAtMs = clock()
            lastObservedPlaying = true
            _status.value = _status.value.copy(
                state = PlaybackState.PLAYING,
                isPlaying = true,
            )
            return
        }

        val nextIdx = currentQueue.peekNextItemIndex(manual = false)
        if (nextIdx != null) {
            val updated = currentQueue.jumpTo(nextIdx)
            _queue.value = updated
            val nextItem = updated.currentItem
            if (nextItem != null) {
                loadAndStartItem(nextItem.uid, nextItem.track, seekToMs = 0L, autoPlay = true)
                return
            }
        }

        _status.value = _status.value.copy(
            state = PlaybackState.ENDED,
            isPlaying = false,
            isBuffering = false,
        )
    }

    private fun loadAndStartItem(
        uid: String,
        track: Track,
        seekToMs: Long,
        autoPlay: Boolean,
        recordHistory: Boolean = true,
    ) {
        loadJob?.cancel()
        activeTrackUid = uid
        lastObservedPlaying = false

        val currentDeck = _status.value.activeDeck
        _status.value = _status.value.copy(
            state = PlaybackState.LOADING,
            currentTrack = track,
            isPlaying = false,
            isBuffering = true,
            durationMs = track.durationMs,
            errorMessage = null,
        )

        fetchLyricsAsync(track.ref)

        loadJob = scope.launch {
            try {
                val resolution = playbackCapability.resolvePlayback(track.ref, _selectedQuality.value)
                if (activeTrackUid != uid) return@launch

                _selectedQuality.value = resolution.selectedQuality
                if (resolution.availableQualities.isNotEmpty()) {
                    _availableQualities.value = resolution.availableQualities
                } else {
                    refreshQualitiesAsync(track.ref)
                }

                val target = audioCache.preparePlaybackTarget(resolution.resource)
                val durationHint = resolution.resource.durationMs ?: track.durationMs
                val loaded = engine.loadDeck(
                    deckId = currentDeck,
                    sourceUri = target.uri,
                    headers = target.headers,
                    durationMsHint = durationHint,
                )
                if (activeTrackUid != uid) return@launch
                if (!loaded) {
                    _status.value = _status.value.copy(
                        state = PlaybackState.ERROR,
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = "Failed to open audio stream",
                    )
                    return@launch
                }

                if (seekToMs > 0L) {
                    engine.seek(seekToMs)
                }

                val now = clock()
                activeTrackStartedAtMs = now
                if (recordHistory) {
                    recordPlayHistoryAsync(track, now, 0L)
                }

                if (autoPlay) {
                    engine.play()
                    lastObservedPlaying = true
                    _status.value = _status.value.copy(
                        state = PlaybackState.PLAYING,
                        currentTrack = track,
                        isPlaying = true,
                        isBuffering = false,
                        durationMs = durationHint,
                        activeDeck = currentDeck,
                        errorMessage = null,
                    )
                } else {
                    engine.pause()
                    lastObservedPlaying = false
                    _status.value = _status.value.copy(
                        state = PlaybackState.PAUSED,
                        currentTrack = track,
                        isPlaying = false,
                        isBuffering = false,
                        durationMs = durationHint,
                        activeDeck = currentDeck,
                        errorMessage = null,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (activeTrackUid != uid) return@launch
                _status.value = _status.value.copy(
                    state = PlaybackState.ERROR,
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = t.message ?: "Playback error",
                )
            }
        }
    }

    private suspend fun resolveTargetForPreload(track: Track): ResolvedAudioTarget? {
        val resolution = runCatching {
            playbackCapability.resolvePlayback(track.ref, _selectedQuality.value)
        }.getOrNull() ?: return null
        return audioCache.preparePlaybackTarget(resolution.resource)
    }

    private fun fetchLyricsAsync(trackRef: TrackRef) {
        lyricsJob?.cancel()
        val repo = lyricsRepository ?: run {
            _lyrics.value = null
            return
        }
        lyricsJob = scope.launch {
            _lyrics.value = null
            val parsed = runCatching { repo.getLyrics(trackRef) }.getOrNull()
            if (_queue.value.currentTrack?.ref == trackRef) {
                _lyrics.value = parsed
            }
        }
    }

    private fun refreshQualitiesAsync(trackRef: TrackRef) {
        scope.launch {
            val qualities = runCatching { playbackCapability.listQualities(trackRef) }
                .getOrDefault(emptyList())
            if (_queue.value.currentTrack?.ref == trackRef && qualities.isNotEmpty()) {
                _availableQualities.value = qualities
            }
        }
    }

    private fun recordPlayHistoryAsync(track: Track, playedAt: Long, playedDurationMs: Long) {
        val dao = historyDao ?: return
        scope.launch {
            runCatching {
                dao.recordPlay(
                    track = track.toTrackEntity(playedAt),
                    playedAt = playedAt,
                    playedDurationMs = playedDurationMs,
                )
            }
        }
    }

    private fun Track.toTrackEntity(updatedAt: Long): TrackEntity = TrackEntity(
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
        updatedAt = updatedAt,
    )

    companion object {
        const val MONITOR_POLL_INTERVAL_MS = 250L
        const val PREVIOUS_RESTART_THRESHOLD_MS = 3_000L
        private const val TRACK_END_TOLERANCE_MS = 250L
    }
}

/**
 * Convenience adapter that routes [PlaybackCapability] and [LyricsCapability] calls by
 * `trackRef.providerId` across a dynamic map/lookup of installed providers.
 */
class RoutingPlaybackGateway(
    private val lookupPlayback: (providerId: String) -> PlaybackCapability?,
    private val lookupLyrics: (providerId: String) -> LyricsCapability?,
) : PlaybackCapability, LyricsCapability {

    override suspend fun resolvePlayback(
        trackRef: TrackRef,
        preferredQuality: PlaybackQuality?,
    ) = (lookupPlayback(trackRef.providerId)
        ?: throw SourceException(SourceErrorCode.MISSING_PROVIDER, "No playback provider for ${trackRef.providerId}"))
        .resolvePlayback(trackRef, preferredQuality)

    override suspend fun listQualities(trackRef: TrackRef): List<PlaybackQuality> =
        lookupPlayback(trackRef.providerId)?.listQualities(trackRef).orEmpty()

    override suspend fun getLyrics(trackRef: TrackRef) =
        lookupLyrics(trackRef.providerId)?.getLyrics(trackRef)
}
