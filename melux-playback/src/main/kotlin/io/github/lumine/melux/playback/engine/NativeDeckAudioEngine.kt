package io.github.lumine.melux.playback.engine

import io.github.lumine.melux.playback.AudioDeviceInfo
import io.github.lumine.melux.playback.CrossfadeCurve
import io.github.lumine.melux.playback.DeckAudioEngine
import io.github.lumine.melux.playback.MutableAudioTelemetry
import io.github.lumine.melux.playback.WasapiMode
import io.github.lumine.melux.playback.nativebridge.MeluxNativeAudioBridge
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

/**
 * [DeckAudioEngine] backed by `melux_audio.dll` (FFmpeg C API + WASAPI Shared/Exclusive).
 *
 * Pre-allocates a single 44-byte direct little-endian [ByteBuffer] so 30/60 Hz telemetry reads
 * perform zero JVM heap allocations.
 */
class NativeDeckAudioEngine private constructor(
    private val bridge: MeluxNativeAudioBridge,
    initialHandle: Long,
) : DeckAudioEngine {

    private val handleRef = AtomicLong(initialHandle)
    private val telemetryLock = Any()
    private val telemetryBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(MeluxNativeAudioBridge.TELEMETRY_BUFFER_BYTES)
        .order(ByteOrder.LITTLE_ENDIAN)

    override fun loadDeck(
        deckId: Int,
        sourceUri: String,
        headers: Map<String, String>,
        durationMsHint: Long,
    ): Boolean {
        val handle = activeHandle() ?: return false
        val flat = flattenHeaders(headers)
        return bridge.nativeLoadDeck(handle, clampDeckId(deckId), sourceUri, flat)
    }

    override fun play() {
        val handle = activeHandle() ?: return
        bridge.nativePlay(handle)
    }

    override fun pause() {
        val handle = activeHandle() ?: return
        bridge.nativePause(handle)
    }

    override fun stop() {
        val handle = activeHandle() ?: return
        bridge.nativeStop(handle)
    }

    override fun seek(positionMs: Long) {
        val handle = activeHandle() ?: return
        bridge.nativeSeek(handle, positionMs.coerceAtLeast(0L))
    }

    override fun setVolume(volume: Float) {
        val handle = activeHandle() ?: return
        val clamped = if (volume.isFinite()) volume.coerceIn(0f, 2f) else 1f
        bridge.nativeSetVolume(handle, clamped)
    }

    override fun crossfadeTo(targetDeckId: Int, durationMs: Int, curve: CrossfadeCurve) {
        val handle = activeHandle() ?: return
        bridge.nativeCrossfadeTo(handle, clampDeckId(targetDeckId), durationMs.coerceAtLeast(0), curve.nativeCode)
    }

    override fun setEqBands(gainsDb: FloatArray, enabled: Boolean, preampDb: Float) {
        val handle = activeHandle() ?: return
        bridge.nativeSetEqBands(handle, gainsDb, enabled)
    }

    override fun setWasapiMode(mode: WasapiMode, deviceId: String?): Boolean {
        val handle = activeHandle() ?: return false
        return bridge.nativeSetWasapiMode(handle, mode == WasapiMode.EXCLUSIVE, deviceId)
    }

    override fun listAudioDevices(): List<AudioDeviceInfo> {
        val handle = activeHandle() ?: return emptyList()
        val raw = bridge.nativeListAudioDevices(handle)
        return raw.mapNotNull(::parseDeviceEntry)
    }

    override fun readTelemetry(out: MutableAudioTelemetry) {
        val handle = activeHandle()
        if (handle == null) {
            out.reset()
            return
        }
        synchronized(telemetryLock) {
            bridge.nativeReadTelemetry(handle, telemetryBuffer)
            out.positionMs = telemetryBuffer.getLong(0)
            out.durationMs = telemetryBuffer.getLong(8)
            out.activeDeck = telemetryBuffer.getInt(16)
            out.isPlaying = telemetryBuffer.getInt(20) != 0
            out.bass = telemetryBuffer.getFloat(24)
            out.mid = telemetryBuffer.getFloat(28)
            out.treble = telemetryBuffer.getFloat(32)
            out.peakL = telemetryBuffer.getFloat(36)
            out.peakR = telemetryBuffer.getFloat(40)
        }
    }

    override fun close() {
        val handle = handleRef.getAndSet(0L)
        if (handle != 0L) {
            bridge.nativeDestroy(handle)
        }
    }

    private fun activeHandle(): Long? = handleRef.get().takeIf { it != 0L }

    companion object {
        fun tryCreate(): NativeDeckAudioEngine? {
            if (!MeluxNativeAudioBridge.isAvailable && !MeluxNativeAudioBridge.tryLoad()) {
                return null
            }
            val bridge = MeluxNativeAudioBridge()
            val handle = runCatching { bridge.nativeCreate() }.getOrDefault(0L)
            if (handle == 0L) return null
            return NativeDeckAudioEngine(bridge, handle)
        }

        internal fun flattenHeaders(headers: Map<String, String>): Array<String> {
            if (headers.isEmpty()) return emptyArray()
            val list = ArrayList<String>(headers.size * 2)
            for ((k, v) in headers) {
                if (k.isNotBlank()) {
                    list.add(k)
                    list.add(v)
                }
            }
            return list.toTypedArray()
        }

        internal fun parseDeviceEntry(entry: String): AudioDeviceInfo? {
            val parts = entry.split('\t')
            if (parts.size < 2) return null
            val id = parts[0]
            val name = parts[1].ifBlank { id }
            val isDefault = parts.getOrNull(2) == "1"
            return AudioDeviceInfo(id = id, name = name, isDefault = isDefault)
        }

        private fun clampDeckId(deckId: Int): Int =
            if (deckId == DeckAudioEngine.DECK_B) DeckAudioEngine.DECK_B else DeckAudioEngine.DECK_A
    }
}
