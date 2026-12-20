package io.github.lumine.melux.playback.engine

import io.github.lumine.melux.playback.AudioDeviceInfo
import io.github.lumine.melux.playback.CrossfadeCurve
import io.github.lumine.melux.playback.DeckAudioEngine
import io.github.lumine.melux.playback.MutableAudioTelemetry
import io.github.lumine.melux.playback.WasapiMode
import io.github.lumine.melux.playback.dsp.SpectrumAnalyzer
import io.github.lumine.melux.playback.dsp.TenBandBiquadFilter
import java.io.InputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Paths
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.Mixer
import javax.sound.sampled.SourceDataLine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Real JVM desktop [DeckAudioEngine] using `ffmpeg` PCM streaming (`f32le`, 48 kHz, stereo),
 * pure-Kotlin 10-band [TenBandBiquadFilter], dual-deck A/B sample-accurate crossfade mixer,
 * 3-band [SpectrumAnalyzer], and [javax.sound.sampled.SourceDataLine] output.
 *
 * Works immediately on Windows/macOS/Linux whenever `ffmpeg` is on PATH, even without a
 * compiled `melux_audio.dll`.
 */
class FfmpegJvmDeckAudioEngine(
    private val ffmpegExecutable: String = "ffmpeg",
    private val ffprobeExecutable: String = "ffprobe",
    private val sampleRate: Int = DEFAULT_SAMPLE_RATE,
) : DeckAudioEngine {

    private val closed = AtomicBoolean(false)
    private val playing = AtomicBoolean(false)
    private val activeDeckId = AtomicInteger(DeckAudioEngine.DECK_A)
    @Volatile private var targetVolume: Float = 1f
    @Volatile private var wasapiMode: WasapiMode = WasapiMode.SHARED
    @Volatile private var selectedDeviceId: String? = null
    @Volatile private var reopenLineRequested: Boolean = false

    private val equalizer = TenBandBiquadFilter(sampleRate = sampleRate, channelCount = CHANNELS)
    private val spectrum = SpectrumAnalyzer(sampleRate = sampleRate, channelCount = CHANNELS)
    private val decks = Array(2) { DeckSlot(sampleRate) }

    // Crossfade command exchange (control thread -> mixer thread)
    private val xfadeLock = Any()
    @Volatile private var pendingXfadeTarget: Int = -1
    @Volatile private var pendingXfadeDurationMs: Int = 0
    @Volatile private var pendingXfadeCurve: CrossfadeCurve = CrossfadeCurve.EQUAL_POWER
    @Volatile private var cancelXfadeRequested: Boolean = false

    // Mixer thread state
    private var mixerThread: Thread? = null
    private val mixerStarted = AtomicBoolean(false)
    @Volatile private var activeLine: SourceDataLine? = null

    override fun loadDeck(
        deckId: Int,
        sourceUri: String,
        headers: Map<String, String>,
        durationMsHint: Long,
    ): Boolean {
        if (closed.get() || sourceUri.isBlank()) return false
        val idx = clampDeck(deckId)
        val slot = decks[idx]

        slot.stopDecoder()

        val normalizedInput = normalizeInputPath(sourceUri)
        val probedDuration = if (durationMsHint > 0L) {
            durationMsHint
        } else {
            probeDurationMs(normalizedInput, headers)
        }

        slot.sourceUri = normalizedInput
        slot.headers = headers.toMap()
        slot.durationMs.set(probedDuration.coerceAtLeast(0L))
        slot.playedFrames.set(0L)
        slot.eof.set(false)
        slot.loaded.set(true)
        slot.ring.clear()

        val started = slot.startDecoder(
            ffmpegExecutable = ffmpegExecutable,
            sampleRate = sampleRate,
            seekPositionMs = 0L,
        )
        if (!started) {
            slot.loaded.set(false)
            return false
        }
        return true
    }

    override fun play() {
        if (closed.get()) return
        ensureMixerThread()
        playing.set(true)
    }

    override fun pause() {
        playing.set(false)
        spectrum.publishSilence()
    }

    override fun stop() {
        playing.set(false)
        synchronized(xfadeLock) {
            cancelXfadeRequested = true
            pendingXfadeTarget = -1
        }
        for (slot in decks) {
            slot.stopDecoder()
            slot.ring.clear()
            slot.playedFrames.set(0L)
            slot.eof.set(false)
            slot.loaded.set(false)
        }
        activeDeckId.set(DeckAudioEngine.DECK_A)
        spectrum.publishSilence()
        equalizer.reset()
        activeLine?.let { line ->
            runCatching { line.flush() }
        }
    }

    override fun seek(positionMs: Long) {
        if (closed.get()) return
        val clampedMs = positionMs.coerceAtLeast(0L)
        val activeIdx = activeDeckId.get()
        val slot = decks[activeIdx]
        val uri = slot.sourceUri ?: return

        synchronized(xfadeLock) {
            cancelXfadeRequested = true
            pendingXfadeTarget = -1
        }

        slot.stopDecoder()
        slot.ring.clear()
        slot.eof.set(false)
        val startFrames = (clampedMs * sampleRate) / 1000L
        slot.playedFrames.set(startFrames)
        equalizer.reset()
        activeLine?.let { line -> runCatching { line.flush() } }

        slot.sourceUri = uri
        slot.startDecoder(
            ffmpegExecutable = ffmpegExecutable,
            sampleRate = sampleRate,
            seekPositionMs = clampedMs,
        )
    }

    override fun setVolume(volume: Float) {
        targetVolume = if (volume.isFinite()) volume.coerceIn(0f, 2f) else 1f
    }

    override fun crossfadeTo(targetDeckId: Int, durationMs: Int, curve: CrossfadeCurve) {
        if (closed.get()) return
        val target = clampDeck(targetDeckId)
        synchronized(xfadeLock) {
            pendingXfadeTarget = target
            pendingXfadeDurationMs = durationMs.coerceAtLeast(0)
            pendingXfadeCurve = curve
            cancelXfadeRequested = false
        }
        ensureMixerThread()
    }

    override fun setEqBands(gainsDb: FloatArray, enabled: Boolean, preampDb: Float) {
        equalizer.configure(gainsDb, enabled, preampDb)
    }

    override fun setWasapiMode(mode: WasapiMode, deviceId: String?): Boolean {
        // JVM AudioSystem only supports shared OS mixer routing, but we honor device selection
        // and hardware EQ bypass semantics cleanly.
        wasapiMode = mode
        selectedDeviceId = deviceId?.takeIf { it.isNotBlank() }
        equalizer.setHardwareBypass(mode == WasapiMode.EXCLUSIVE)
        reopenLineRequested = true
        return mode == WasapiMode.SHARED
    }

    override fun listAudioDevices(): List<AudioDeviceInfo> {
        val lineInfo = DataLine.Info(SourceDataLine::class.java, pcmOutputFormat(sampleRate))
        val mixers = AudioSystem.getMixerInfo()
        val devices = mutableListOf<AudioDeviceInfo>()
        for (info in mixers) {
            val supported = runCatching { AudioSystem.getMixer(info).isLineSupported(lineInfo) }
                .getOrDefault(false)
            if (supported) {
                devices += AudioDeviceInfo(
                    id = info.name,
                    name = info.name,
                    isDefault = devices.isEmpty(),
                )
            }
        }
        return devices
    }

    override fun readTelemetry(out: MutableAudioTelemetry) {
        val active = activeDeckId.get()
        val slot = decks[active]
        val frames = slot.playedFrames.get()
        out.positionMs = if (frames > 0L) (frames * 1000L) / sampleRate else 0L
        out.durationMs = slot.durationMs.get()
        out.activeDeck = active
        out.isPlaying = playing.get()
        spectrum.writeTo(out)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        playing.set(false)
        for (slot in decks) {
            slot.stopDecoder()
        }
        mixerThread?.interrupt()
        runCatching { mixerThread?.join(1_500L) }
        mixerThread = null
        closeActiveLine()
    }

    private fun ensureMixerThread() {
        if (mixerStarted.compareAndSet(false, true)) {
            val thread = Thread(::runMixerLoop, "melux-jvm-audio-mixer").apply {
                isDaemon = true
                priority = Thread.MAX_PRIORITY.coerceAtMost(Thread.NORM_PRIORITY + 2)
            }
            mixerThread = thread
            thread.start()
        }
    }

    private fun runMixerLoop() {
        val mixBuf = FloatArray(MIX_CHUNK_FRAMES * CHANNELS)
        val scratchOut = FloatArray(MIX_CHUNK_FRAMES * CHANNELS)
        val scratchIn = FloatArray(MIX_CHUNK_FRAMES * CHANNELS)
        val pcm16Bytes = ByteArray(MIX_CHUNK_FRAMES * CHANNELS * 2)

        var currentVolume = 0f
        val volStepPerFrame = 1f / max(1, sampleRate / 200) // ~5 ms ramp

        var xfadeActive = false
        var xfadeOutDeck = 0
        var xfadeInDeck = 1
        var xfadeElapsedFrames = 0L
        var xfadeTotalFrames = 0L
        var xfadeCurve = CrossfadeCurve.EQUAL_POWER
        val gainPair = FloatArray(2)

        while (!closed.get()) {
            // Apply pending crossfade commands
            synchronized(xfadeLock) {
                if (cancelXfadeRequested) {
                    xfadeActive = false
                    xfadeElapsedFrames = 0L
                    xfadeTotalFrames = 0L
                    cancelXfadeRequested = false
                }
                val target = pendingXfadeTarget
                if (target >= 0) {
                    val current = activeDeckId.get()
                    val durMs = pendingXfadeDurationMs
                    val curve = pendingXfadeCurve
                    pendingXfadeTarget = -1
                    if (target != current) {
                        if (durMs <= 0) {
                            xfadeActive = false
                            activeDeckId.set(target)
                        } else {
                            xfadeOutDeck = current
                            xfadeInDeck = target
                            xfadeElapsedFrames = 0L
                            xfadeTotalFrames = (durMs.toLong() * sampleRate) / 1000L
                            xfadeCurve = curve
                            xfadeActive = true
                        }
                    }
                }
            }

            if (reopenLineRequested) {
                reopenLineRequested = false
                closeActiveLine()
            }

            val wantPlay = playing.get()
            if (!wantPlay && currentVolume <= 1e-5f) {
                currentVolume = 0f
                try {
                    Thread.sleep(10L)
                } catch (_: InterruptedException) {
                    if (closed.get()) break
                }
                continue
            }

            val line = ensureSourceDataLine()
            if (line == null) {
                try {
                    Thread.sleep(20L)
                } catch (_: InterruptedException) {
                    if (closed.get()) break
                }
                continue
            }

            // Render next chunk
            if (xfadeActive) {
                val outSlot = decks[xfadeOutDeck]
                val inSlot = decks[xfadeInDeck]
                val readOut = outSlot.ring.read(scratchOut, MIX_CHUNK_FRAMES)
                if (readOut < MIX_CHUNK_FRAMES) {
                    scratchOut.fill(0f, readOut * CHANNELS, MIX_CHUNK_FRAMES * CHANNELS)
                }
                if (readOut > 0) outSlot.playedFrames.addAndGet(readOut.toLong())

                val readIn = inSlot.ring.read(scratchIn, MIX_CHUNK_FRAMES)
                if (readIn < MIX_CHUNK_FRAMES) {
                    scratchIn.fill(0f, readIn * CHANNELS, MIX_CHUNK_FRAMES * CHANNELS)
                }
                if (readIn > 0) inSlot.playedFrames.addAndGet(readIn.toLong())

                val invTotal = 1f / max(1L, xfadeTotalFrames).toFloat()
                for (i in 0 until MIX_CHUNK_FRAMES) {
                    val progress = (xfadeElapsedFrames + i).toFloat() * invTotal
                    computeCrossfadeGains(progress, xfadeCurve, gainPair)
                    val gOut = gainPair[0]
                    val gIn = gainPair[1]
                    val idx = i * CHANNELS
                    mixBuf[idx] = scratchOut[idx] * gOut + scratchIn[idx] * gIn
                    mixBuf[idx + 1] = scratchOut[idx + 1] * gOut + scratchIn[idx + 1] * gIn
                }
                xfadeElapsedFrames += MIX_CHUNK_FRAMES.toLong()
                if (xfadeElapsedFrames >= xfadeTotalFrames) {
                    activeDeckId.set(xfadeInDeck)
                    xfadeActive = false
                    xfadeElapsedFrames = 0L
                    xfadeTotalFrames = 0L
                    outSlot.stopDecoder()
                    outSlot.ring.clear()
                    outSlot.loaded.set(false)
                }
            } else {
                val active = activeDeckId.get()
                val slot = decks[active]
                val read = slot.ring.read(mixBuf, MIX_CHUNK_FRAMES)
                if (read > 0) {
                    slot.playedFrames.addAndGet(read.toLong())
                }
                if (read < MIX_CHUNK_FRAMES) {
                    mixBuf.fill(0f, read * CHANNELS, MIX_CHUNK_FRAMES * CHANNELS)
                    if (slot.eof.get() && slot.ring.availableFrames() == 0) {
                        playing.set(false)
                        spectrum.publishSilence()
                    }
                }
            }

            // Smooth master volume ramp
            val goalVol = if (wantPlay) targetVolume else 0f
            for (i in 0 until MIX_CHUNK_FRAMES) {
                val diff = goalVol - currentVolume
                currentVolume = if (abs(diff) <= volStepPerFrame) {
                    goalVol
                } else {
                    currentVolume + if (diff > 0f) volStepPerFrame else -volStepPerFrame
                }
                val idx = i * CHANNELS
                mixBuf[idx] *= currentVolume
                mixBuf[idx + 1] *= currentVolume
            }

            // 10-band EQ + 3-band spectrum tap
            equalizer.processInterleaved(mixBuf, MIX_CHUNK_FRAMES)
            spectrum.processInterleaved(mixBuf, MIX_CHUNK_FRAMES)

            // Convert float32 stereo -> signed 16-bit little-endian PCM
            var b = 0
            for (i in 0 until MIX_CHUNK_FRAMES * CHANNELS) {
                val clamped = mixBuf[i].coerceIn(-1f, 1f)
                val s = (clamped * 32767f).toInt().coerceIn(-32768, 32767)
                pcm16Bytes[b++] = (s and 0xFF).toByte()
                pcm16Bytes[b++] = ((s ushr 8) and 0xFF).toByte()
            }

            runCatching {
                line.write(pcm16Bytes, 0, pcm16Bytes.size)
            }.onFailure {
                closeActiveLine()
            }
        }
    }

    private fun ensureSourceDataLine(): SourceDataLine? {
        activeLine?.let { if (it.isOpen) return it }
        val format = pcmOutputFormat(sampleRate)
        val info = DataLine.Info(SourceDataLine::class.java, format)
        val line = runCatching {
            val deviceName = selectedDeviceId
            val chosenMixer: Mixer? = if (deviceName != null) {
                AudioSystem.getMixerInfo()
                    .firstOrNull { it.name == deviceName }
                    ?.let { AudioSystem.getMixer(it) }
            } else {
                null
            }
            val candidate = if (chosenMixer != null && chosenMixer.isLineSupported(info)) {
                chosenMixer.getLine(info) as SourceDataLine
            } else {
                AudioSystem.getLine(info) as SourceDataLine
            }
            val bufferBytes = (sampleRate / 10) * CHANNELS * 2 // 100 ms buffer
            candidate.open(format, bufferBytes)
            candidate.start()
            candidate
        }.getOrNull()
        activeLine = line
        return line
    }

    private fun closeActiveLine() {
        val line = activeLine
        activeLine = null
        if (line != null) {
            runCatching {
                line.stop()
                line.flush()
                line.close()
            }
        }
    }

    private fun probeDurationMs(inputPath: String, headers: Map<String, String>): Long {
        val cmd = mutableListOf(
            ffprobeExecutable,
            "-v", "error",
            "-show_entries", "format=duration",
            "-of", "default=noprint_wrappers=1:nokey=1",
        )
        appendHeadersArg(cmd, inputPath, headers)
        cmd += inputPath

        return runCatching {
            val process = ProcessBuilder(cmd)
                .redirectErrorStream(false)
                .start()
            val out = process.inputStream.bufferedReader().use { it.readText().trim() }
            val finished = process.waitFor(3, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return 0L
            }
            val seconds = out.toDoubleOrNull() ?: return 0L
            if (seconds.isFinite() && seconds > 0.0) (seconds * 1000.0).toLong() else 0L
        }.getOrDefault(0L)
    }

    private class DeckSlot(sampleRate: Int) {
        val ring = StereoFloatRingBuffer(capacityFrames = max(sampleRate * 3, 131_072))
        val loaded = AtomicBoolean(false)
        val eof = AtomicBoolean(false)
        val durationMs = AtomicLong(0L)
        val playedFrames = AtomicLong(0L)

        @Volatile var sourceUri: String? = null
        @Volatile var headers: Map<String, String> = emptyMap()

        private val decoderLock = Any()
        private var process: Process? = null
        private var readerThread: Thread? = null
        private val cancelled = AtomicBoolean(false)

        fun startDecoder(
            ffmpegExecutable: String,
            sampleRate: Int,
            seekPositionMs: Long,
        ): Boolean {
            val input = sourceUri ?: return false
            synchronized(decoderLock) {
                stopDecoderLocked()
                cancelled.set(false)

                val cmd = mutableListOf(
                    ffmpegExecutable,
                    "-hide_banner",
                    "-loglevel", "error",
                    "-nostdin",
                )
                appendHeadersArg(cmd, input, headers)
                if (seekPositionMs > 0L) {
                    val sec = String.format(Locale.US, "%.3f", seekPositionMs / 1000.0)
                    cmd += listOf("-ss", sec)
                }
                cmd += listOf(
                    "-i", input,
                    "-vn", "-sn", "-dn",
                    "-f", "f32le",
                    "-ac", CHANNELS.toString(),
                    "-ar", sampleRate.toString(),
                    "pipe:1",
                )

                val proc = runCatching {
                    ProcessBuilder(cmd)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start()
                }.getOrNull() ?: return false

                process = proc
                val thread = Thread({
                    readFfmpegPcm(proc.inputStream)
                    runCatching { proc.waitFor(500, TimeUnit.MILLISECONDS) }
                    if (!cancelled.get()) {
                        eof.set(true)
                    }
                }, "melux-ffmpeg-decoder").apply {
                    isDaemon = true
                }
                readerThread = thread
                thread.start()
                return true
            }
        }

        fun stopDecoder() {
            synchronized(decoderLock) {
                stopDecoderLocked()
            }
        }

        private fun stopDecoderLocked() {
            cancelled.set(true)
            val proc = process
            process = null
            if (proc != null) {
                runCatching { proc.destroy() }
                if (proc.isAlive) {
                    runCatching { proc.destroyForcibly() }
                }
            }
            val thread = readerThread
            readerThread = null
            if (thread != null && thread !== Thread.currentThread()) {
                thread.interrupt()
                runCatching { thread.join(500L) }
            }
        }

        private fun readFfmpegPcm(stream: InputStream) {
            val frameBytes = CHANNELS * Float.SIZE_BYTES
            val rawBuf = ByteArray(DECODE_CHUNK_FRAMES * frameBytes)
            val floatBuf = FloatArray(DECODE_CHUNK_FRAMES * CHANNELS)
            val byteView = ByteBuffer.wrap(rawBuf).order(ByteOrder.LITTLE_ENDIAN)
            var leftover = 0

            try {
                while (!cancelled.get()) {
                    val n = stream.read(rawBuf, leftover, rawBuf.size - leftover)
                    if (n < 0) break
                    if (n == 0) continue

                    val totalBytes = leftover + n
                    val fullFrames = totalBytes / frameBytes
                    val consumedBytes = fullFrames * frameBytes
                    leftover = totalBytes - consumedBytes

                    if (fullFrames > 0) {
                        byteView.position(0)
                        for (i in 0 until fullFrames * CHANNELS) {
                            floatBuf[i] = byteView.float
                        }

                        var written = 0
                        while (written < fullFrames && !cancelled.get()) {
                            val w = ring.write(floatBuf, written, fullFrames - written)
                            if (w > 0) {
                                written += w
                            } else {
                                Thread.sleep(5L)
                            }
                        }
                    }

                    if (leftover > 0 && consumedBytes > 0) {
                        System.arraycopy(rawBuf, consumedBytes, rawBuf, 0, leftover)
                    }
                }
            } catch (_: InterruptedException) {
                // Decoder stopped cleanly
            } catch (_: Exception) {
                // Stream closed during teardown
            } finally {
                runCatching { stream.close() }
            }
        }
    }

    /**
     * Bounded stereo float ring buffer (single-producer decoder thread, single-consumer mixer thread).
     */
    internal class StereoFloatRingBuffer(private val capacityFrames: Int) {
        private val buffer = FloatArray(capacityFrames * CHANNELS)
        private val readPos = AtomicLong(0L)
        private val writePos = AtomicLong(0L)

        fun availableFrames(): Int = (writePos.get() - readPos.get()).toInt().coerceAtLeast(0)

        fun freeFrames(): Int = (capacityFrames - availableFrames()).coerceAtLeast(0)

        fun clear() {
            val w = writePos.get()
            readPos.set(w)
        }

        fun write(srcInterleaved: FloatArray, srcFrameOffset: Int, frameCount: Int): Int {
            val w = writePos.get()
            val r = readPos.get()
            val free = capacityFrames - (w - r).toInt()
            val toWrite = min(frameCount, free)
            if (toWrite <= 0) return 0

            val startFrame = (w % capacityFrames).toInt()
            val firstPart = min(toWrite, capacityFrames - startFrame)
            System.arraycopy(
                srcInterleaved,
                srcFrameOffset * CHANNELS,
                buffer,
                startFrame * CHANNELS,
                firstPart * CHANNELS,
            )
            val secondPart = toWrite - firstPart
            if (secondPart > 0) {
                System.arraycopy(
                    srcInterleaved,
                    (srcFrameOffset + firstPart) * CHANNELS,
                    buffer,
                    0,
                    secondPart * CHANNELS,
                )
            }
            writePos.lazySet(w + toWrite)
            return toWrite
        }

        fun read(dstInterleaved: FloatArray, maxFrames: Int): Int {
            val r = readPos.get()
            val w = writePos.get()
            val avail = (w - r).toInt()
            val toRead = min(maxFrames, avail)
            if (toRead <= 0) return 0

            val startFrame = (r % capacityFrames).toInt()
            val firstPart = min(toRead, capacityFrames - startFrame)
            System.arraycopy(
                buffer,
                startFrame * CHANNELS,
                dstInterleaved,
                0,
                firstPart * CHANNELS,
            )
            val secondPart = toRead - firstPart
            if (secondPart > 0) {
                System.arraycopy(
                    buffer,
                    0,
                    dstInterleaved,
                    firstPart * CHANNELS,
                    secondPart * CHANNELS,
                )
            }
            readPos.lazySet(r + toRead)
            return toRead
        }
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE = 48_000
        private const val CHANNELS = 2
        private const val MIX_CHUNK_FRAMES = 512
        private const val DECODE_CHUNK_FRAMES = 2_048

        private fun clampDeck(deckId: Int): Int =
            if (deckId == DeckAudioEngine.DECK_B) DeckAudioEngine.DECK_B else DeckAudioEngine.DECK_A

        private fun pcmOutputFormat(sampleRate: Int): AudioFormat =
            AudioFormat(
                AudioFormat.Encoding.PCM_SIGNED,
                sampleRate.toFloat(),
                16,
                CHANNELS,
                CHANNELS * 2,
                sampleRate.toFloat(),
                false,
            )

        internal fun normalizeInputPath(sourceUri: String): String {
            if (sourceUri.startsWith("file://", ignoreCase = true)) {
                return runCatching { Paths.get(URI(sourceUri)).toString() }.getOrDefault(sourceUri)
            }
            return sourceUri
        }

        private fun appendHeadersArg(
            cmd: MutableList<String>,
            inputPath: String,
            headers: Map<String, String>,
        ) {
            val isHttp = inputPath.startsWith("http://", ignoreCase = true) ||
                inputPath.startsWith("https://", ignoreCase = true)
            if (!isHttp || headers.isEmpty()) return

            val sb = StringBuilder()
            for ((k, v) in headers) {
                val cleanKey = k.replace("\r", "").replace("\n", "").trim()
                val cleanVal = v.replace("\r", "").replace("\n", "").trim()
                if (cleanKey.isNotEmpty()) {
                    sb.append(cleanKey).append(": ").append(cleanVal).append("\r\n")
                }
            }
            if (sb.isNotEmpty()) {
                cmd += listOf("-headers", sb.toString())
            }
        }

        /**
         * Matches `DeckMixer::computeCrossfadeGains` in `deck_mixer.hpp`.
         * Writes `[outgoingGain, incomingGain]` into [outPair].
         */
        internal fun computeCrossfadeGains(
            rawProgress: Float,
            curve: CrossfadeCurve,
            outPair: FloatArray,
        ) {
            val t = rawProgress.coerceIn(0f, 1f)
            when (curve) {
                CrossfadeCurve.LINEAR -> {
                    outPair[0] = 1f - t
                    outPair[1] = t
                }
                CrossfadeCurve.EXPONENTIAL -> {
                    val k = 3.0
                    val denom = exp(k) - 1.0
                    outPair[0] = ((exp(k * (1.0 - t)) - 1.0) / denom).toFloat()
                    outPair[1] = ((exp(k * t) - 1.0) / denom).toFloat()
                }
                CrossfadeCurve.EQUAL_POWER -> {
                    val smoothed = t * t * (3f - 2f * t)
                    val angle = smoothed.toDouble() * (PI * 0.5)
                    outPair[0] = cos(angle).toFloat()
                    outPair[1] = sin(angle).toFloat()
                }
            }
        }
    }
}
