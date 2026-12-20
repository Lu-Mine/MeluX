package io.github.lumine.melux.playback.automix

import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.playback.AutoMixConfig
import io.github.lumine.melux.playback.AutoMixPhase
import io.github.lumine.melux.playback.AutoMixState
import io.github.lumine.melux.playback.DeckAudioEngine
import io.github.lumine.melux.playback.cache.ResolvedAudioTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

/** Computed transition timing for an outgoing -> incoming track pair. */
data class AutoMixCuePlan(
    val crossfadeStartMs: Long,
    val crossfadeDurationMs: Int,
    val beatNetAligned: Boolean = false,
)

/**
 * Optional cue-point analyzer hook (e.g., backed by native BeatNet downbeat activations).
 * Returning null falls back to deterministic tail crossfade planning.
 */
fun interface AutoMixCuePlanner {
    suspend fun planCue(
        outgoingTrack: Track,
        outgoingDurationMs: Long,
        incomingTrack: Track,
        config: AutoMixConfig,
    ): AutoMixCuePlan?
}

/**
 * Smart dual-deck AutoMix controller.
 *
 * Watches playback progress on the active deck:
 * 1. Enters [AutoMixPhase.PRELOADING] once remaining time drops inside [AutoMixConfig.preloadWindowMs].
 * 2. Resolves & preloads the upcoming track into the inactive deck (`1 - activeDeck`).
 * 3. Plans the crossfade start point & duration (via BeatNet cue planner if available, else
 *    deterministic tail fallback).
 * 4. Triggers `engine.crossfadeTo(inactiveDeck, durationMs, curve)` at `crossfadeStartMs` and
 *    transitions to [AutoMixPhase.CROSSFADING].
 * 5. Calls `onCrossfadeCompleted` once the engine promotes the incoming deck to active.
 */
class AutoMixController(
    private val engine: DeckAudioEngine,
    private val scope: CoroutineScope,
    private val resolveTargetForTrack: suspend (Track) -> ResolvedAudioTarget?,
    private val cuePlanner: AutoMixCuePlanner? = null,
) {
    private val _state = MutableStateFlow(AutoMixState.IDLE)
    val state: StateFlow<AutoMixState> = _state.asStateFlow()

    @Volatile private var config: AutoMixConfig = AutoMixConfig()
    private var preloadJob: Job? = null
    private var preparedForTrackUid: String? = null
    private var preparedIncomingTrack: Track? = null
    private var preparedTargetDeck: Int = -1
    private var plannedCue: AutoMixCuePlan? = null
    private var crossfadeTriggered: Boolean = false

    fun currentConfig(): AutoMixConfig = config

    fun updateConfig(newConfig: AutoMixConfig) {
        val changed = config != newConfig
        config = newConfig
        if (!newConfig.enabled || changed) {
            reset()
        }
    }

    /** Cancels any pending preload or active transition tracking (call on seek/skip/stop/queue edit). */
    fun reset() {
        preloadJob?.cancel()
        preloadJob = null
        preparedForTrackUid = null
        preparedIncomingTrack = null
        preparedTargetDeck = -1
        plannedCue = null
        crossfadeTriggered = false
        _state.value = AutoMixState.IDLE
    }

    /**
     * Evaluates current deck telemetry against AutoMix thresholds.
     *
     * @param activeTrackUid unique queue item id of the currently playing track
     * @param activeTrack currently playing track
     * @param nextTrack upcoming track to transition into (null disables transition)
     * @param activeDeck current active deck reported by engine telemetry (0 or 1)
     * @param positionMs current playback position in ms
     * @param durationMs current track duration in ms
     * @param isPlaying whether playback is actively advancing
     * @param onCrossfadeCompleted invoked once the engine promotes the preloaded deck to active
     */
    fun onTick(
        activeTrackUid: String?,
        activeTrack: Track?,
        nextTrack: Track?,
        activeDeck: Int,
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        onCrossfadeCompleted: (Track, Int) -> Unit,
    ) {
        val cfg = config
        if (!cfg.enabled || !isPlaying || activeTrackUid == null || activeTrack == null) {
            return
        }

        // Check if an in-flight crossfade finished (engine promoted targetDeck to activeDeck)
        if (crossfadeTriggered) {
            val targetDeck = preparedTargetDeck
            val incoming = preparedIncomingTrack
            if (targetDeck >= 0 && activeDeck == targetDeck && incoming != null) {
                reset()
                onCrossfadeCompleted(incoming, targetDeck)
            }
            return
        }

        if (nextTrack == null || durationMs <= MIN_AUTOMIX_TRACK_DURATION_MS) {
            return
        }

        val remainingMs = (durationMs - positionMs).coerceAtLeast(0L)

        // Stage 1: Trigger preload when entering the preload window
        if (preparedForTrackUid != activeTrackUid &&
            preloadJob == null &&
            remainingMs <= cfg.preloadWindowMs
        ) {
            val targetDeck = DeckAudioEngine.otherDeck(activeDeck)
            preparedForTrackUid = activeTrackUid
            preparedIncomingTrack = nextTrack
            preparedTargetDeck = targetDeck
            _state.value = AutoMixState(
                phase = AutoMixPhase.PRELOADING,
                nextTrack = nextTrack,
                targetDeckId = targetDeck,
                crossfadeStartMs = 0L,
                crossfadeDurationMs = cfg.crossfadeDurationMs,
            )

            preloadJob = scope.launch {
                try {
                    val target = resolveTargetForTrack(nextTrack)
                    if (target == null) {
                        reset()
                        return@launch
                    }
                    val loaded = engine.loadDeck(
                        deckId = targetDeck,
                        sourceUri = target.uri,
                        headers = target.headers,
                        durationMsHint = nextTrack.durationMs,
                    )
                    if (!loaded) {
                        reset()
                        return@launch
                    }

                    val cue = computeCuePlan(activeTrack, durationMs, nextTrack, cfg)
                    plannedCue = cue
                    _state.value = AutoMixState(
                        phase = AutoMixPhase.READY,
                        nextTrack = nextTrack,
                        targetDeckId = targetDeck,
                        crossfadeStartMs = cue.crossfadeStartMs,
                        crossfadeDurationMs = cue.crossfadeDurationMs,
                        beatNetAligned = cue.beatNetAligned,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    reset()
                } finally {
                    preloadJob = null
                }
            }
            return
        }

        // Stage 2: Trigger crossfade once preloaded and position reaches crossfadeStartMs
        val cue = plannedCue ?: return
        val targetDeck = preparedTargetDeck
        val incoming = preparedIncomingTrack ?: return
        if (preparedForTrackUid == activeTrackUid &&
            targetDeck >= 0 &&
            positionMs >= cue.crossfadeStartMs
        ) {
            crossfadeTriggered = true
            _state.value = AutoMixState(
                phase = AutoMixPhase.CROSSFADING,
                nextTrack = incoming,
                targetDeckId = targetDeck,
                crossfadeStartMs = cue.crossfadeStartMs,
                crossfadeDurationMs = cue.crossfadeDurationMs,
                beatNetAligned = cue.beatNetAligned,
            )
            engine.crossfadeTo(
                targetDeckId = targetDeck,
                durationMs = cue.crossfadeDurationMs,
                curve = cfg.curve,
            )
        }
    }

    private suspend fun computeCuePlan(
        outgoing: Track,
        outgoingDurationMs: Long,
        incoming: Track,
        cfg: AutoMixConfig,
    ): AutoMixCuePlan {
        val planner = cuePlanner
        if (cfg.useBeatNet && planner != null) {
            val smart = runCatching {
                planner.planCue(outgoing, outgoingDurationMs, incoming, cfg)
            }.getOrNull()
            if (smart != null && smart.crossfadeStartMs in 0L until outgoingDurationMs) {
                return smart
            }
        }
        return defaultTailCuePlan(outgoingDurationMs, cfg.crossfadeDurationMs)
    }

    companion object {
        const val MIN_AUTOMIX_TRACK_DURATION_MS = 10_000L

        /** Deterministic tail fallback when BeatNet cues are unavailable. */
        fun defaultTailCuePlan(
            outgoingDurationMs: Long,
            requestedCrossfadeMs: Int,
        ): AutoMixCuePlan {
            val maxAllowed = (outgoingDurationMs / 3L).toInt().coerceAtLeast(0)
            val effectiveDuration = min(requestedCrossfadeMs.coerceAtLeast(0), maxAllowed)
            val startMs = max(0L, outgoingDurationMs - effectiveDuration.toLong())
            return AutoMixCuePlan(
                crossfadeStartMs = startMs,
                crossfadeDurationMs = effectiveDuration,
                beatNetAligned = false,
            )
        }
    }
}
