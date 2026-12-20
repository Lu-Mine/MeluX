package io.github.lumine.melux.playback.dsp

import io.github.lumine.melux.playback.MutableAudioTelemetry
import io.github.lumine.melux.playback.SpectrumSnapshot
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure-Kotlin 3-band bass/mid/treble energy and stereo peak/RMS analyzer ported from
 * upstream `PcmSpectrumAnalyzer.kt` and native `spectrum_tap.hpp`.
 *
 * Band split:
 * - 30 Hz 1st-order DC-blocking high-pass filter
 * - 300 Hz 1st-order low-pass filter  -> Bass (30..300 Hz)
 * - 3500 Hz 1st-order low-pass filter -> Mid (300..3500 Hz)
 * - Residual above 3500 Hz            -> Treble (>3500 Hz)
 *
 * Channel energies are accumulated separately so out-of-phase stereo never cancels.
 */
class SpectrumAnalyzer(
    sampleRate: Int = DEFAULT_SAMPLE_RATE,
    private val channelCount: Int = 2,
) {
    init {
        require(sampleRate > 0) { "sampleRate must be positive" }
        require(channelCount > 0) { "channelCount must be positive" }
    }

    private var sampleRate: Int = sampleRate
    private var highPassDecay: Float = 0f
    private var lowPassBlend: Float = 0f
    private var midPassBlend: Float = 0f
    private var windowFrames: Int = 1

    private val previousInput = FloatArray(channelCount)
    private val highPass = FloatArray(channelCount)
    private val lowPass = FloatArray(channelCount)
    private val midPass = FloatArray(channelCount)
    private val windowPower = DoubleArray(3)
    private val windowPeak = FloatArray(channelCount)
    private val windowRmsSq = DoubleArray(channelCount)
    private var windowCount: Int = 0

    // Volatile published values for wait-free reader polling.
    @Volatile private var pubBass: Float = 0f
    @Volatile private var pubMid: Float = 0f
    @Volatile private var pubTreble: Float = 0f
    @Volatile private var pubPeakL: Float = 0f
    @Volatile private var pubPeakR: Float = 0f
    @Volatile private var pubRmsL: Float = 0f
    @Volatile private var pubRmsR: Float = 0f

    init {
        applySampleRate(sampleRate)
    }

    fun configure(sampleRate: Int) {
        if (sampleRate <= 0 || sampleRate == this.sampleRate) return
        applySampleRate(sampleRate)
        clearFilterState()
    }

    fun reset() {
        clearFilterState()
        publishValues(0f, 0f, 0f, 0f, 0f, 0f, 0f)
    }

    fun publishSilence() {
        clearFilterState()
        publishValues(0f, 0f, 0f, 0f, 0f, 0f, 0f)
    }

    /**
     * Read-only tap over interleaved stereo float PCM. Never modifies [samples].
     */
    fun processInterleaved(samples: FloatArray, frameCount: Int, offsetSamples: Int = 0) {
        if (frameCount <= 0) return
        val chCount = channelCount
        val limit = offsetSamples + frameCount * chCount
        require(offsetSamples >= 0 && limit <= samples.size) {
            "Buffer slice [$offsetSamples, $limit) exceeds array size ${samples.size}"
        }

        var idx = offsetSamples
        for (frame in 0 until frameCount) {
            var lowPower = 0.0
            var midPower = 0.0
            var highPower = 0.0

            for (ch in 0 until chCount) {
                val raw = samples[idx++]
                val input = if (raw.isFinite()) raw.coerceIn(-1f, 1f) else 0f
                val absVal = abs(input)
                if (absVal > windowPeak[ch]) {
                    windowPeak[ch] = absVal
                }
                windowRmsSq[ch] += input.toDouble() * input.toDouble()

                val high = highPassDecay * (highPass[ch] + input - previousInput[ch])
                previousInput[ch] = input
                highPass[ch] = high

                lowPass[ch] += lowPassBlend * (high - lowPass[ch])
                midPass[ch] += midPassBlend * (high - midPass[ch])

                val low = lowPass[ch]
                val mid = midPass[ch] - low
                val treble = high - midPass[ch]

                lowPower += low.toDouble() * low.toDouble()
                midPower += mid.toDouble() * mid.toDouble()
                highPower += treble.toDouble() * treble.toDouble()
            }

            windowPower[0] += lowPower
            windowPower[1] += midPower
            windowPower[2] += highPower

            if (++windowCount >= windowFrames) {
                val bandDivisor = windowCount.toDouble() * chCount.toDouble()
                val chDivisor = windowCount.toDouble()
                val peakL = windowPeak[0]
                val peakR = if (chCount > 1) windowPeak[1] else peakL
                val rmsL = sqrt(windowRmsSq[0] / chDivisor).toFloat()
                val rmsR = if (chCount > 1) sqrt(windowRmsSq[1] / chDivisor).toFloat() else rmsL

                publishValues(
                    bass = (windowPower[0] / bandDivisor).toFloat(),
                    mid = (windowPower[1] / bandDivisor).toFloat(),
                    treble = (windowPower[2] / bandDivisor).toFloat(),
                    peakL = peakL,
                    peakR = peakR,
                    rmsL = rmsL,
                    rmsR = rmsR,
                )

                windowPower.fill(0.0)
                windowPeak.fill(0f)
                windowRmsSq.fill(0.0)
                windowCount = 0
            }
        }

        // Flush denormals once per block
        for (ch in 0 until chCount) {
            if (abs(highPass[ch]) < DENORMAL_FLOOR) highPass[ch] = 0f
            if (abs(lowPass[ch]) < DENORMAL_FLOOR) lowPass[ch] = 0f
            if (abs(midPass[ch]) < DENORMAL_FLOOR) midPass[ch] = 0f
        }
    }

    fun writeTo(out: MutableAudioTelemetry) {
        out.bass = pubBass
        out.mid = pubMid
        out.treble = pubTreble
        out.peakL = pubPeakL
        out.peakR = pubPeakR
    }

    fun snapshot(): SpectrumSnapshot = SpectrumSnapshot(
        bass = pubBass,
        mid = pubMid,
        treble = pubTreble,
        peakL = pubPeakL,
        peakR = pubPeakR,
    )

    val rmsL: Float get() = pubRmsL
    val rmsR: Float get() = pubRmsR

    private fun applySampleRate(sr: Int) {
        sampleRate = sr
        val srD = sr.toDouble()
        highPassDecay = exp(-2.0 * PI * 30.0 / srD).toFloat()
        lowPassBlend = (1.0 - exp(-2.0 * PI * min(300.0, srD * 0.45) / srD)).toFloat()
        midPassBlend = (1.0 - exp(-2.0 * PI * min(3_500.0, srD * 0.45) / srD)).toFloat()
        windowFrames = (sr / 50).coerceAtLeast(1)
    }

    private fun clearFilterState() {
        previousInput.fill(0f)
        highPass.fill(0f)
        lowPass.fill(0f)
        midPass.fill(0f)
        windowPower.fill(0.0)
        windowPeak.fill(0f)
        windowRmsSq.fill(0.0)
        windowCount = 0
    }

    private fun publishValues(
        bass: Float,
        mid: Float,
        treble: Float,
        peakL: Float,
        peakR: Float,
        rmsL: Float,
        rmsR: Float,
    ) {
        pubBass = bass
        pubMid = mid
        pubTreble = treble
        pubPeakL = peakL
        pubPeakR = peakR
        pubRmsL = rmsL
        pubRmsR = rmsR
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE = 48_000
        private const val DENORMAL_FLOOR = 1.0e-24f
    }
}
