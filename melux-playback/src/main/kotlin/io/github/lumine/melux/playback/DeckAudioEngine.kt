package io.github.lumine.melux.playback

import io.github.lumine.melux.playback.engine.FfmpegJvmDeckAudioEngine
import io.github.lumine.melux.playback.engine.NativeDeckAudioEngine
import io.github.lumine.melux.playback.nativebridge.MeluxNativeAudioBridge
import java.nio.file.Path

/**
 * Dual-deck audio playback engine contract (Deck A = 0, Deck B = 1).
 *
 * Implementations support gapless / crossfaded deck switching, 10-band EQ,
 * WASAPI Shared/Exclusive routing, and zero-allocation telemetry polling.
 */
interface DeckAudioEngine : AutoCloseable {
    fun loadDeck(
        deckId: Int,
        sourceUri: String,
        headers: Map<String, String> = emptyMap(),
        durationMsHint: Long = 0L,
    ): Boolean

    fun play()

    fun pause()

    fun stop()

    fun seek(positionMs: Long)

    fun setVolume(volume: Float)

    fun crossfadeTo(
        targetDeckId: Int,
        durationMs: Int,
        curve: CrossfadeCurve = CrossfadeCurve.EQUAL_POWER,
    )

    fun setEqBands(
        gainsDb: FloatArray,
        enabled: Boolean,
        preampDb: Float = 0f,
    )

    fun setWasapiMode(
        mode: WasapiMode,
        deviceId: String? = null,
    ): Boolean

    fun listAudioDevices(): List<AudioDeviceInfo>

    fun readTelemetry(out: MutableAudioTelemetry)

    override fun close()

    companion object {
        const val DECK_A = 0
        const val DECK_B = 1

        fun otherDeck(deckId: Int): Int = if (deckId == DECK_A) DECK_B else DECK_A
    }
}

/** Identifies which backend powers a [HybridDeckAudioEngine]. */
enum class AudioEngineBackend {
    NATIVE_WASAPI,
    FFMPEG_JVM,
}

/**
 * Desktop engine wrapper that selects [NativeDeckAudioEngine] when `melux_audio.dll` is available
 * and seamlessly falls back to [FfmpegJvmDeckAudioEngine] otherwise.
 */
class HybridDeckAudioEngine private constructor(
    private val delegate: DeckAudioEngine,
    val backend: AudioEngineBackend,
) : DeckAudioEngine by delegate {

    companion object {
        fun create(
            nativeLibraryPath: Path? = null,
            ffmpegExecutable: String = "ffmpeg",
            ffprobeExecutable: String = "ffprobe",
            preferNative: Boolean = true,
        ): HybridDeckAudioEngine {
            if (preferNative && MeluxNativeAudioBridge.tryLoad(nativeLibraryPath)) {
                val nativeEngine = runCatching { NativeDeckAudioEngine.tryCreate() }.getOrNull()
                if (nativeEngine != null) {
                    return HybridDeckAudioEngine(nativeEngine, AudioEngineBackend.NATIVE_WASAPI)
                }
            }
            return HybridDeckAudioEngine(
                delegate = FfmpegJvmDeckAudioEngine(
                    ffmpegExecutable = ffmpegExecutable,
                    ffprobeExecutable = ffprobeExecutable,
                ),
                backend = AudioEngineBackend.FFMPEG_JVM,
            )
        }
    }
}

/** Factory entry point for desktop playback engine instantiation. */
fun createDesktopDeckAudioEngine(
    nativeLibraryPath: Path? = null,
    ffmpegExecutable: String = "ffmpeg",
    ffprobeExecutable: String = "ffprobe",
    preferNative: Boolean = true,
): HybridDeckAudioEngine = HybridDeckAudioEngine.create(
    nativeLibraryPath = nativeLibraryPath,
    ffmpegExecutable = ffmpegExecutable,
    ffprobeExecutable = ffprobeExecutable,
    preferNative = preferNative,
)
