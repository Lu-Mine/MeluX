package io.github.lumine.melux.playback.nativebridge

import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Exact JNI bridge matching `melux-audio-native/src/melux_audio_jni.cpp`.
 *
 * Class name, package, and external method signatures must stay byte-for-byte synchronized
 * with the C++ `Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_*` exports.
 */
class MeluxNativeAudioBridge {
    external fun nativeCreate(): Long

    external fun nativeDestroy(handle: Long)

    external fun nativeLoadDeck(
        handle: Long,
        deckId: Int,
        uri: String,
        headersFlat: Array<String>,
    ): Boolean

    external fun nativePlay(handle: Long)

    external fun nativePause(handle: Long)

    external fun nativeStop(handle: Long)

    external fun nativeSeek(handle: Long, positionMs: Long)

    external fun nativeSetVolume(handle: Long, volume: Float)

    external fun nativeCrossfadeTo(
        handle: Long,
        targetDeckId: Int,
        durationMs: Int,
        curveType: Int,
    )

    external fun nativeSetEqBands(
        handle: Long,
        gainsDb: FloatArray,
        enabled: Boolean,
    )

    external fun nativeSetWasapiMode(
        handle: Long,
        exclusive: Boolean,
        deviceId: String?,
    ): Boolean

    external fun nativeListAudioDevices(handle: Long): Array<String>

    external fun nativeReadTelemetry(handle: Long, outBuffer: ByteBuffer)

    external fun nativeAnalyzeBeatNet(
        weightsPath: String,
        monoPcm22050: FloatArray,
        sampleCount: Int,
    ): FloatArray

    companion object {
        const val LIBRARY_NAME = "melux_audio"
        const val TELEMETRY_BUFFER_BYTES = 44

        private val loaded = AtomicBoolean(false)
        private val loadLock = Any()

        val isAvailable: Boolean
            get() = loaded.get()

        /**
         * Attempts to load `melux_audio` from [explicitPath] (if provided and present) or via
         * `System.loadLibrary("melux_audio")`. Returns `false` cleanly if the DLL is absent.
         */
        fun tryLoad(explicitPath: Path? = null): Boolean {
            if (loaded.get()) return true
            synchronized(loadLock) {
                if (loaded.get()) return true
                val ok = runCatching {
                    if (explicitPath != null && Files.isRegularFile(explicitPath)) {
                        System.load(explicitPath.toAbsolutePath().toString())
                    } else {
                        System.loadLibrary(LIBRARY_NAME)
                    }
                    true
                }.getOrDefault(false)
                if (ok) {
                    loaded.set(true)
                }
                return ok
            }
        }
    }
}
