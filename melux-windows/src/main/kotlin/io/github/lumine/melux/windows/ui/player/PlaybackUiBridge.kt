package io.github.lumine.melux.windows.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import io.github.lumine.melux.windows.data.toEntity
import io.github.lumine.melux.core.model.ContentRefKey
import io.github.lumine.melux.core.model.PlaybackQuality
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.playback.AutoMixConfig
import io.github.lumine.melux.playback.AutoMixPhase
import io.github.lumine.melux.playback.PlaybackCoordinator
import io.github.lumine.melux.playback.TenBandEqConfig
import io.github.lumine.melux.playback.WasapiMode
import io.github.lumine.melux.playback.lyrics.ParsedLyrics
import io.github.lumine.melux.playback.queue.RepeatMode

internal data class PlayerBridgeState(
    val uiState: PlayerUiState,
    val actions: PlayerActions,
    val positionMsProvider: () -> Long,
    val spectrumProvider: () -> SpectrumTelemetryUi,
    val fullScreenOpen: Boolean,
    val initialRightTab: FullScreenRightTab,
)

/**
 * Maps [PlaybackCoordinator]'s low-frequency state flows to immutable [PlayerUiState],
 * while keeping high-frequency `positionMs` and 3-band spectrum strictly as leaf lambdas.
 */
@Composable
internal fun rememberPlayerBridge(playback: PlaybackCoordinator): PlayerBridgeState {
    val queue by playback.queue.collectAsState()
    val status by playback.status.collectAsState()
    val eq by playback.eqState.collectAsState()
    val wasapi by playback.wasapiMode.collectAsState()
    val autoMix by playback.autoMixState.collectAsState()
    val parsedLyrics by playback.lyrics.collectAsState()
    val selectedQuality by playback.selectedQuality.collectAsState()

    var fullScreenOpen by remember { mutableStateOf(false) }
    var initialTab by remember { mutableStateOf(FullScreenRightTab.Lyrics) }
    var showTranslation by remember { mutableStateOf(true) }
    var autoMixEnabled by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var volumeBeforeMute by remember { mutableFloatStateOf(0.85f) }
    var customPresetName by remember { mutableStateOf("平坦") }

    val qualityUi = remember(selectedQuality) { selectedQuality.toAudioQualityUi() }
    val likeDao = io.github.lumine.melux.windows.ui.LocalLikeDao.current
    val trackDao = io.github.lumine.melux.windows.ui.LocalTrackDao.current
    val openContent = io.github.lumine.melux.windows.ui.LocalOpenContent.current
    val trackKey = status.currentTrack?.ref?.let {
        io.github.lumine.melux.core.db.TrackKeys.of(it.providerId, it.trackId)
    }
    var isLiked by remember(trackKey) { mutableStateOf(false) }
    LaunchedEffect(likeDao, trackKey) {
        val key = trackKey
        if (likeDao == null || key == null) {
            isLiked = false
        } else {
            likeDao.observeIsLiked(key).collect { isLiked = it }
        }
    }

    val currentTrackUi = remember(status.currentTrack, qualityUi) {
        status.currentTrack?.toPlayerTrackUi(qualityUi)
    }
    val queueUi = remember(queue.items, qualityUi) {
        queue.items.map { it.track.toPlayerTrackUi(qualityUi) }
    }
    val playModeUi = remember(queue.shuffleEnabled, queue.repeatMode) {
        when {
            queue.shuffleEnabled -> PlayModeUi.Shuffle
            queue.repeatMode == RepeatMode.ONE -> PlayModeUi.RepeatOne
            queue.repeatMode == RepeatMode.ALL -> PlayModeUi.RepeatAll
            else -> PlayModeUi.Order
        }
    }
    val lyricsUi = remember(parsedLyrics, status.currentTrack?.ref, showTranslation) {
        parsedLyrics.toLyricsUiState(
            trackId = status.currentTrack?.ref?.let { ContentRefKey.encode(it.providerId, it.contentId) },
            showTranslation = showTranslation,
        )
    }
    val eqUi = remember(eq, wasapi, customPresetName) {
        EqStateUi(
            enabled = eq.enabled,
            presetName = customPresetName,
            bands = defaultEqBands(eq.gainsDb),
            wasapiMode = if (wasapi == WasapiMode.EXCLUSIVE) WasapiModeUi.Exclusive else WasapiModeUi.Shared,
            wasapiExclusiveSupported = true,
        )
    }

    val uiState = remember(
        currentTrackUi,
        status,
        isMuted,
        playModeUi,
        qualityUi,
        isLiked,
        autoMixEnabled,
        autoMix,
        queueUi,
        queue.currentIndex,
        lyricsUi,
        eqUi,
        fullScreenOpen,
    ) {
        PlayerUiState(
            currentTrack = currentTrackUi,
            isPlaying = status.isPlaying,
            isBuffering = status.isBuffering,
            durationMs = status.durationMs,
            volume = if (isMuted) 0f else status.volume,
            isMuted = isMuted,
            playMode = playModeUi,
            quality = qualityUi,
            autoMixEnabled = autoMixEnabled,
            upcomingArtworkUrl = autoMix.nextTrack?.artworkUrl,
            autoMixProgress = if (autoMix.phase == AutoMixPhase.CROSSFADING) 0.5f else 0f,
            queue = queueUi,
            currentIndex = queue.currentIndex,
            lyrics = lyricsUi,
            eq = eqUi,
            isFullScreenOpen = fullScreenOpen,
            isLiked = isLiked,
            shuffleEnabled = queue.shuffleEnabled,
        )
    }

    val scope = rememberCoroutineScope()
    val actions = remember(playback) {
        PlayerActions(
            onTogglePlayPause = { playback.togglePlayPause() },
            onPrevious = { playback.skipPrevious() },
            onNext = { playback.skipNext() },
            onSeekTo = { playback.seekTo(it) },
            onVolumeChange = { v ->
                val clamped = v.coerceIn(0f, 1f)
                isMuted = clamped <= 0.001f
                if (clamped > 0.001f) volumeBeforeMute = clamped
                playback.setVolume(clamped)
            },
            onToggleMute = {
                if (isMuted) {
                    isMuted = false
                    playback.setVolume(volumeBeforeMute.coerceIn(0.05f, 1f))
                } else {
                    volumeBeforeMute = playback.status.value.volume.coerceAtLeast(0.1f)
                    isMuted = true
                    playback.setVolume(0f)
                }
            },
            onCyclePlayMode = {
                val q = playback.queue.value
                when {
                    !q.shuffleEnabled && q.repeatMode == RepeatMode.OFF -> playback.setRepeatMode(RepeatMode.ALL)
                    !q.shuffleEnabled && q.repeatMode == RepeatMode.ALL -> playback.setRepeatMode(RepeatMode.ONE)
                    !q.shuffleEnabled && q.repeatMode == RepeatMode.ONE -> {
                        playback.setRepeatMode(RepeatMode.ALL)
                        playback.toggleShuffle()
                    }
                    else -> {
                        playback.toggleShuffle()
                        playback.setRepeatMode(RepeatMode.OFF)
                    }
                }
            },
            onSelectQuality = { q -> playback.selectQuality(q.toPlaybackQuality()) },
            onToggleAutoMix = {
                autoMixEnabled = !autoMixEnabled
                playback.setAutoMixConfig(AutoMixConfig(enabled = autoMixEnabled))
            },
            onJumpToQueueIndex = { playback.jumpToQueueIndex(it) },
            onRemoveQueueIndex = { playback.removeFromQueue(it) },
            onClearQueue = { playback.clearQueue() },
            onToggleEqEnabled = { playback.setEqEnabled(it) },
            onEqBandChange = { index, gainDb ->
                customPresetName = "自定义"
                playback.setEqBand(index, gainDb)
            },
            onSelectEqPreset = { name, gains ->
                customPresetName = name
                playback.setEqConfig(
                    TenBandEqConfig(
                        enabled = playback.eqState.value.enabled,
                        gainsDb = gains,
                    ),
                )
            },
            onSelectWasapiMode = { mode ->
                playback.setWasapiMode(
                    if (mode == WasapiModeUi.Exclusive) WasapiMode.EXCLUSIVE else WasapiMode.SHARED,
                )
            },
            onToggleTranslation = { showTranslation = !showTranslation },
            onOpenFullScreen = {
                initialTab = FullScreenRightTab.Lyrics
                fullScreenOpen = true
            },
            onDismissFullScreen = { fullScreenOpen = false },
            onToggleShuffle = { playback.toggleShuffle() },
            onCycleRepeat = { playback.cycleRepeatMode() },
            onToggleLike = {
                val track = status.currentTrack
                val key = trackKey
                val dao = likeDao
                if (track != null && key != null && dao != null) {
                    scope.launch {
                        val existing = runCatching { dao.byTrackKey(key) }.getOrNull()
                        if (existing != null) {
                            runCatching { dao.delete(key) }
                        } else {
                            runCatching {
                                trackDao?.upsert(listOf(track.toEntity()))
                                dao.upsert(
                                    io.github.lumine.melux.core.db.LikeEntity(
                                        trackKey = key,
                                        providerId = track.ref.providerId,
                                        trackId = track.ref.trackId,
                                        likedAt = System.currentTimeMillis(),
                                    ),
                                )
                            }
                        }
                    }
                }
            },
            onMoveQueueItem = { from, to -> playback.moveQueueItem(from, to) },
            onOpenLyrics = {
                initialTab = FullScreenRightTab.Lyrics
                fullScreenOpen = true
            },
            onOpenQueue = {
                initialTab = FullScreenRightTab.Queue
                fullScreenOpen = true
            },
            onToggleQueueDrawer = {
                if (fullScreenOpen && initialTab == FullScreenRightTab.Queue) {
                    fullScreenOpen = false
                } else {
                    initialTab = FullScreenRightTab.Queue
                    fullScreenOpen = true
                }
            },
        )
    }

    val positionMsProvider = remember(playback) { { playback.currentPositionMs() } }
    val spectrumProvider = remember(playback) {
        {
            val snap = playback.currentSpectrum()
            SpectrumTelemetryUi(
                low = snap.bass,
                mid = snap.mid,
                high = snap.treble,
                pulse = maxOf(snap.peakL, snap.peakR),
            )
        }
    }

    return PlayerBridgeState(
        uiState = uiState,
        actions = actions,
        positionMsProvider = positionMsProvider,
        spectrumProvider = spectrumProvider,
        fullScreenOpen = fullScreenOpen,
        initialRightTab = initialTab,
    )
}

private fun Track.toPlayerTrackUi(quality: AudioQualityUi): PlayerTrackUi = PlayerTrackUi(
    id = ContentRefKey.encode(ref.providerId, ref.contentId),
    title = title,
    artists = artists.joinToString(" / ") { it.name },
    album = album.title,
    artworkUrl = artworkUrl,
    durationMs = durationMs,
    quality = quality,
)

private fun PlaybackQuality.toAudioQualityUi(): AudioQualityUi = when {
    hiRes || id.equals("hires", ignoreCase = true) || id.equals("jymaster", ignoreCase = true) -> AudioQualityUi.HiRes
    lossless || id.equals("lossless", ignoreCase = true) -> AudioQualityUi.Lossless
    id.equals("exhigh", ignoreCase = true) -> AudioQualityUi.ExHigh
    id.equals("higher", ignoreCase = true) -> AudioQualityUi.Higher
    else -> AudioQualityUi.Standard
}

private fun AudioQualityUi.toPlaybackQuality(): PlaybackQuality = when (this) {
    AudioQualityUi.Standard -> PlaybackQuality.STANDARD
    AudioQualityUi.Higher -> PlaybackQuality.fromId("higher")
    AudioQualityUi.ExHigh -> PlaybackQuality.EXHIGH
    AudioQualityUi.Lossless -> PlaybackQuality.LOSSLESS
    AudioQualityUi.HiRes -> PlaybackQuality.HIRES
}

private fun ParsedLyrics?.toLyricsUiState(
    trackId: String?,
    showTranslation: Boolean,
): LyricsUiState {
    if (this == null) {
        return LyricsUiState(trackId = trackId, showTranslation = showTranslation)
    }
    return LyricsUiState(
        trackId = trackId,
        lines = lines.mapIndexed { idx, line ->
            LyricLineUi(
                id = "${trackId.orEmpty()}#$idx@${line.startMs}",
                startMs = line.startMs,
                endMs = line.endMs,
                text = line.text,
                translation = line.translation,
                romanization = line.romanization,
                words = line.words.map { w -> LyricWordUi(w.text, w.startMs, w.endMs) },
                isAccompaniment = line.isBackground,
            )
        },
        isLoading = false,
        isInstrumental = isPureMusic,
        showTranslation = showTranslation,
    )
}
