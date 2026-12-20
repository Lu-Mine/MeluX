package io.github.lumine.melux.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Observable state of the playback sleep timer. */
data class SleepTimerState(
    val active: Boolean = false,
    val remainingMs: Long = 0L,
    val stopAfterCurrentTrack: Boolean = false,
) {
    companion object {
        val INACTIVE = SleepTimerState()
    }
}

/**
 * Lightweight sleep timer supporting fixed countdowns and "stop after current track" mode.
 */
class SleepTimerController(
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onExpired: () -> Unit,
) {
    private val _state = MutableStateFlow(SleepTimerState.INACTIVE)
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    private var timerJob: Job? = null

    fun start(durationMs: Long, stopAfterCurrentTrack: Boolean = false) {
        cancel()
        if (stopAfterCurrentTrack && durationMs <= 0L) {
            _state.value = SleepTimerState(
                active = true,
                remainingMs = 0L,
                stopAfterCurrentTrack = true,
            )
            return
        }
        val clampedMs = durationMs.coerceAtLeast(1_000L)
        val deadlineMs = clock() + clampedMs
        _state.value = SleepTimerState(
            active = true,
            remainingMs = clampedMs,
            stopAfterCurrentTrack = stopAfterCurrentTrack,
        )
        timerJob = scope.launch {
            while (isActive) {
                val left = (deadlineMs - clock()).coerceAtLeast(0L)
                if (left <= 0L) {
                    if (stopAfterCurrentTrack) {
                        _state.value = SleepTimerState(
                            active = true,
                            remainingMs = 0L,
                            stopAfterCurrentTrack = true,
                        )
                    } else {
                        _state.value = SleepTimerState.INACTIVE
                        onExpired()
                    }
                    return@launch
                }
                _state.value = SleepTimerState(
                    active = true,
                    remainingMs = left,
                    stopAfterCurrentTrack = stopAfterCurrentTrack,
                )
                delay(minOf(1_000L, left))
            }
        }
    }

    /**
     * Called when the current track naturally ends. Returns `true` if the sleep timer
     * intercepted track completion and paused playback.
     */
    fun consumeTrackCompletionIfArmed(): Boolean {
        val current = _state.value
        if (current.active && current.stopAfterCurrentTrack && current.remainingMs <= 0L) {
            cancel()
            onExpired()
            return true
        }
        return false
    }

    fun cancel() {
        timerJob?.cancel()
        timerJob = null
        _state.value = SleepTimerState.INACTIVE
    }
}
