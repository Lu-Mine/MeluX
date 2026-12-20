package io.github.lumine.melux.playback

import io.github.lumine.melux.core.model.Track

/** Windows audio output routing mode. */
enum class WasapiMode {
    SHARED,
    EXCLUSIVE,
}

/**
 * Sample-accurate dual-deck crossfade curve.
 * [nativeCode] matches `melux::audio::CrossfadeCurve` in `deck_mixer.hpp`.
 */
enum class CrossfadeCurve(val nativeCode: Int) {
    LINEAR(0),
    EQUAL_POWER(1),
    EXPONENTIAL(2),
}

/** One audio output endpoint reported by WASAPI or JVM AudioSystem. */
data class AudioDeviceInfo(
    val id: String,
    val name: String,
    val isDefault: Boolean = false,
)

/** Immutable snapshot of 3-band spectrum power and stereo peaks. */
data class SpectrumSnapshot(
    val bass: Float = 0f,
    val mid: Float = 0f,
    val treble: Float = 0f,
    val peakL: Float = 0f,
    val peakR: Float = 0f,
) {
    companion object {
        val ZERO = SpectrumSnapshot()
    }
}

/**
 * Reusable zero-allocation telemetry carrier for 30/60 Hz leaf polling.
 * Callers keep one instance per poll loop and pass it to [DeckAudioEngine.readTelemetry].
 */
class MutableAudioTelemetry(
    var positionMs: Long = 0L,
    var durationMs: Long = 0L,
    var activeDeck: Int = 0,
    var isPlaying: Boolean = false,
    var bass: Float = 0f,
    var mid: Float = 0f,
    var treble: Float = 0f,
    var peakL: Float = 0f,
    var peakR: Float = 0f,
) {
    fun reset() {
        positionMs = 0L
        durationMs = 0L
        activeDeck = 0
        isPlaying = false
        bass = 0f
        mid = 0f
        treble = 0f
        peakL = 0f
        peakR = 0f
    }

    fun copyFrom(other: MutableAudioTelemetry) {
        positionMs = other.positionMs
        durationMs = other.durationMs
        activeDeck = other.activeDeck
        isPlaying = other.isPlaying
        bass = other.bass
        mid = other.mid
        treble = other.treble
        peakL = other.peakL
        peakR = other.peakR
    }

    fun toSpectrumSnapshot(): SpectrumSnapshot = SpectrumSnapshot(
        bass = bass,
        mid = mid,
        treble = treble,
        peakL = peakL,
        peakR = peakR,
    )
}

/** 10-band graphic EQ center frequencies matching upstream MeiloX TenBandEqualizer. */
enum class EqualizerBand(
    val nominalHz: Int,
    val centerFrequencyHz: Double,
    val label: String,
) {
    HZ_31(31, 31.25, "31 Hz"),
    HZ_62(62, 62.5, "62 Hz"),
    HZ_125(125, 125.0, "125 Hz"),
    HZ_250(250, 250.0, "250 Hz"),
    HZ_500(500, 500.0, "500 Hz"),
    KHZ_1(1_000, 1_000.0, "1 kHz"),
    KHZ_2(2_000, 2_000.0, "2 kHz"),
    KHZ_4(4_000, 4_000.0, "4 kHz"),
    KHZ_8(8_000, 8_000.0, "8 kHz"),
    KHZ_16(16_000, 16_000.0, "16 kHz"),
}

/** Standard 10-band EQ presets with matched preamp headroom. */
enum class EqualizerPreset(
    val displayName: String,
    val preampDb: Float,
    val gainsDb: List<Float>,
) {
    FLAT("Flat", 0f, listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
    POP("Pop", -5f, listOf(-1f, 2f, 4f, 5f, 2f, -2f, -2f, -2f, -1f, -1f)),
    ROCK("Rock", -5f, listOf(5f, 3f, -1f, -3f, -2f, 1f, 3f, 5f, 5f, 5f)),
    JAZZ("Jazz", -4f, listOf(4f, 3f, 2f, 2f, -2f, -2f, 0f, 2f, 3f, 4f)),
    CLASSICAL("Classical", -4f, listOf(5f, 4f, 3f, 0f, -2f, -2f, 0f, 3f, 4f, 5f)),
    VOCAL("Vocal", -4f, listOf(-2f, -3f, -3f, 1f, 4f, 5f, 4f, 2f, 0f, -2f)),
    BASS_BOOST("Bass Boost", -6f, listOf(7f, 6f, 5f, 3f, 1f, 0f, 0f, 0f, 0f, 0f)),
    ACOUSTIC("Acoustic", -4f, listOf(4f, 3f, 2f, 1f, 0f, 1f, 2f, 3f, 4f, 3f)),
    ELECTRONIC("Electronic", -5f, listOf(5f, 4f, 1f, 0f, -2f, 2f, 1f, 2f, 5f, 6f)),
    TREBLE_BOOST("Treble Boost", -6f, listOf(0f, 0f, 0f, 0f, 0f, 1f, 3f, 5f, 6f, 7f)),
    CUSTOM("Custom", 0f, listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
}

/** Immutable 10-band equalizer state exposed to UI and applied to [DeckAudioEngine]. */
data class TenBandEqConfig(
    val enabled: Boolean = false,
    val gainsDb: List<Float> = EqualizerPreset.FLAT.gainsDb,
    val preampDb: Float = 0f,
    val preset: EqualizerPreset = EqualizerPreset.FLAT,
) {
    init {
        require(gainsDb.size == BAND_COUNT) { "Expected $BAND_COUNT EQ bands, got ${gainsDb.size}" }
    }

    fun normalized(): TenBandEqConfig = copy(
        gainsDb = gainsDb.map { if (it.isFinite()) it.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB) else 0f },
        preampDb = if (preampDb.isFinite()) preampDb.coerceIn(MIN_PREAMP_DB, MAX_PREAMP_DB) else 0f,
    )

    fun toFloatArray(): FloatArray = FloatArray(BAND_COUNT) { idx ->
        gainsDb[idx].let { if (it.isFinite()) it.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB) else 0f }
    }

    companion object {
        const val BAND_COUNT = 10
        const val MIN_GAIN_DB = -12f
        const val MAX_GAIN_DB = 12f
        const val MIN_PREAMP_DB = -12f
        const val MAX_PREAMP_DB = 6f

        val CENTER_FREQUENCIES_HZ: IntArray = EqualizerBand.entries.map { it.nominalHz }.toIntArray()
        val EXACT_CENTER_FREQUENCIES_HZ: DoubleArray =
            EqualizerBand.entries.map { it.centerFrequencyHz }.toDoubleArray()

        fun fromPreset(preset: EqualizerPreset, enabled: Boolean = true): TenBandEqConfig =
            TenBandEqConfig(
                enabled = enabled,
                gainsDb = preset.gainsDb,
                preampDb = preset.preampDb,
                preset = preset,
            )
    }
}

typealias EqState = TenBandEqConfig

/** Coarse lifecycle state of the playback coordinator. */
enum class PlaybackState {
    IDLE,
    LOADING,
    PLAYING,
    PAUSED,
    ENDED,
    ERROR,
}

/** Low-frequency playback status snapshot (intentionally excludes positionMs and spectrum). */
data class PlaybackStatus(
    val state: PlaybackState = PlaybackState.IDLE,
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val durationMs: Long = 0L,
    val volume: Float = 1f,
    val activeDeck: Int = 0,
    val errorMessage: String? = null,
)

/** Smart AutoMix runtime configuration. */
data class AutoMixConfig(
    val enabled: Boolean = false,
    val preloadWindowMs: Long = 14_000L,
    val crossfadeDurationMs: Int = 6_000,
    val curve: CrossfadeCurve = CrossfadeCurve.EQUAL_POWER,
    val useBeatNet: Boolean = true,
) {
    init {
        require(preloadWindowMs >= 1_000L) { "preloadWindowMs must be >= 1000" }
        require(crossfadeDurationMs >= 0) { "crossfadeDurationMs must be non-negative" }
    }
}

/** Discrete phase of the dual-deck AutoMix controller. */
enum class AutoMixPhase {
    IDLE,
    PRELOADING,
    READY,
    CROSSFADING,
}

/** Observable state of AutoMix transitions. */
data class AutoMixState(
    val phase: AutoMixPhase = AutoMixPhase.IDLE,
    val nextTrack: Track? = null,
    val targetDeckId: Int? = null,
    val crossfadeStartMs: Long = 0L,
    val crossfadeDurationMs: Int = 0,
    val beatNetAligned: Boolean = false,
) {
    companion object {
        val IDLE = AutoMixState()
    }
}
