package io.github.lumine.melux.windows.ui.player

import androidx.compose.runtime.Immutable
import io.github.lumine.melux.core.model.ContentRef

enum class PlayModeUi(val label: String) {
    Order("顺序播放"),
    RepeatAll("列表循环"),
    RepeatOne("单曲循环"),
    Shuffle("随机播放"),
}

enum class AudioQualityUi(val label: String) {
    Standard("标准"),
    Higher("较高"),
    ExHigh("极高"),
    Lossless("无损"),
    HiRes("Hi-Res"),
}

enum class WasapiModeUi(val label: String) {
    Shared("共享模式"),
    Exclusive("独占模式"),
}

@Immutable
data class PlayerTrackUi(
    val id: String,
    val title: String,
    val artists: String,
    val album: String = "",
    val artworkUrl: String = "",
    val durationMs: Long = 0L,
    val quality: AudioQualityUi = AudioQualityUi.Lossless,
    val sampleRateHz: Int = 44100,
    val bitDepth: Int = 16,
    val albumRef: ContentRef? = null,
    val artistRef: ContentRef? = null,
) {
    val subtitle: String
        get() = when {
            artists.isBlank() -> album
            album.isBlank() -> artists
            else -> "$artists · $album"
        }
}

@Immutable
data class EqBandUi(
    val index: Int,
    val frequencyHz: Int,
    val label: String,
    val gainDb: Float = 0f,
)

@Immutable
data class EqPresetDefinition(
    val name: String,
    val gainsDb: List<Float>,
)

val DefaultEqFrequenciesHz: List<Pair<Int, String>> = listOf(
    31 to "31",
    62 to "62",
    125 to "125",
    250 to "250",
    500 to "500",
    1000 to "1K",
    2000 to "2K",
    4000 to "4K",
    8000 to "8K",
    16000 to "16K",
)

val BuiltinEqPresets: List<EqPresetDefinition> = listOf(
    EqPresetDefinition("平坦", listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
    EqPresetDefinition("流行", listOf(-1.5f, 1.5f, 3.5f, 4.0f, 2.0f, -0.5f, -1.5f, 1.0f, 2.5f, 3.0f)),
    EqPresetDefinition("摇滚", listOf(4.5f, 3.0f, -2.0f, -3.5f, -1.0f, 2.0f, 4.5f, 5.5f, 5.0f, 4.5f)),
    EqPresetDefinition("爵士", listOf(3.0f, 2.0f, 1.0f, 2.0f, -1.5f, -1.5f, 0f, 1.5f, 3.0f, 3.5f)),
    EqPresetDefinition("古典", listOf(4.0f, 3.0f, 2.0f, 1.0f, -1.0f, -1.0f, 0f, 2.0f, 3.5f, 4.0f)),
    EqPresetDefinition("人声", listOf(-2.5f, -2.0f, -0.5f, 2.5f, 4.5f, 4.5f, 3.0f, 1.0f, -0.5f, -1.5f)),
    EqPresetDefinition("重低音", listOf(6.5f, 5.5f, 4.0f, 2.0f, 0.5f, -0.5f, 0f, 0.5f, 1.0f, 1.5f)),
)

fun defaultEqBands(gainsDb: List<Float> = BuiltinEqPresets.first().gainsDb): List<EqBandUi> =
    DefaultEqFrequenciesHz.mapIndexed { index, (freq, label) ->
        EqBandUi(
            index = index,
            frequencyHz = freq,
            label = label,
            gainDb = gainsDb.getOrElse(index) { 0f }.coerceIn(-12f, 12f),
        )
    }

@Immutable
data class EqStateUi(
    val enabled: Boolean = true,
    val presetName: String = "平坦",
    val bands: List<EqBandUi> = defaultEqBands(),
    val wasapiMode: WasapiModeUi = WasapiModeUi.Shared,
    val wasapiExclusiveSupported: Boolean = true,
)

@Immutable
data class LyricWordUi(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

@Immutable
data class LyricLineUi(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translation: String? = null,
    val romanization: String? = null,
    val words: List<LyricWordUi> = emptyList(),
    val isAccompaniment: Boolean = false,
)

@Immutable
data class LyricsUiState(
    val trackId: String? = null,
    val lines: List<LyricLineUi> = emptyList(),
    val isLoading: Boolean = false,
    val isInstrumental: Boolean = false,
    val showTranslation: Boolean = true,
    val showRomanization: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Leaf-sampled playback spectrum telemetry.
 * Never collect this in page/container Composables; pass as `() -> SpectrumTelemetryUi`.
 */
@Immutable
data class SpectrumTelemetryUi(
    val low: Float = 0f,
    val mid: Float = 0f,
    val high: Float = 0f,
    val pulse: Float = 0f,
) {
    companion object {
        val Zero = SpectrumTelemetryUi()
    }
}

/**
 * Low-frequency structural player state.
 * High-frequency `positionMs` and `SpectrumTelemetryUi` are intentionally excluded here
 * and supplied via lambdas directly to leaf draw nodes.
 */
@Immutable
data class PlayerUiState(
    val currentTrack: PlayerTrackUi? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val durationMs: Long = 0L,
    val volume: Float = 0.8f,
    val isMuted: Boolean = false,
    val playMode: PlayModeUi = PlayModeUi.Order,
    val quality: AudioQualityUi = AudioQualityUi.Lossless,
    val autoMixEnabled: Boolean = false,
    val upcomingArtworkUrl: String? = null,
    val autoMixProgress: Float = 0f,
    val queue: List<PlayerTrackUi> = emptyList(),
    val currentIndex: Int = -1,
    val lyrics: LyricsUiState = LyricsUiState(),
    val eq: EqStateUi = EqStateUi(),
    val isFullScreenOpen: Boolean = false,
    val isLiked: Boolean = false,
    val shuffleEnabled: Boolean = false,
)

@Immutable
data class PlayerActions(
    val onTogglePlayPause: () -> Unit = {},
    val onPrevious: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onSeekTo: (Long) -> Unit = {},
    val onVolumeChange: (Float) -> Unit = {},
    val onToggleMute: () -> Unit = {},
    val onCyclePlayMode: () -> Unit = {},
    val onSelectQuality: (AudioQualityUi) -> Unit = {},
    val onToggleAutoMix: () -> Unit = {},
    val onJumpToQueueIndex: (Int) -> Unit = {},
    val onRemoveQueueIndex: (Int) -> Unit = {},
    val onClearQueue: () -> Unit = {},
    val onToggleEqEnabled: (Boolean) -> Unit = {},
    val onEqBandChange: (Int, Float) -> Unit = { _, _ -> },
    val onSelectEqPreset: (String, List<Float>) -> Unit = { _, _ -> },
    val onSelectWasapiMode: (WasapiModeUi) -> Unit = {},
    val onToggleTranslation: () -> Unit = {},
    val onOpenFullScreen: () -> Unit = {},
    val onDismissFullScreen: () -> Unit = {},
    val onToggleQueueDrawer: () -> Unit = {},
    val onToggleShuffle: () -> Unit = {},
    val onCycleRepeat: () -> Unit = {},
    val onToggleLike: () -> Unit = {},
    val onMoveQueueItem: (Int, Int) -> Unit = { _, _ -> },
    val onOpenLyrics: () -> Unit = {},
    val onOpenQueue: () -> Unit = {},
)

internal fun formatPlayerTime(ms: Long): String {
    if (ms < 0L) return "0:00"
    val totalSeconds = ms / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}
