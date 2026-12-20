package io.github.lumine.melux.playback.dsp

import io.github.lumine.melux.playback.TenBandEqConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.math.withSign

/**
 * Pure-Kotlin 10-band peaking/shelving biquad equalizer matching upstream `TenBandEqualizer.kt`
 * and native `biquad_eq.hpp` (Audio EQ Cookbook formulas, Q = 1.4).
 *
 * Designed for zero allocations in [processInterleaved].
 */
class TenBandBiquadFilter(
    sampleRate: Int = DEFAULT_SAMPLE_RATE,
    private val channelCount: Int = 2,
) {
    enum class BandFilterType {
        PEAKING,
        LOW_SHELF,
        HIGH_SHELF,
    }

    data class Coefficients(
        val b0: Float,
        val b1: Float,
        val b2: Float,
        val a1: Float,
        val a2: Float,
    ) {
        companion object {
            val PASSTHROUGH = Coefficients(1f, 0f, 0f, 0f, 0f)

            fun peaking(
                centerFrequencyHz: Double,
                gainDb: Double,
                sampleRate: Double,
                q: Double = DEFAULT_Q,
            ): Coefficients {
                if (sampleRate <= 0.0 || centerFrequencyHz <= 0.0 ||
                    centerFrequencyHz >= sampleRate * 0.49 ||
                    abs(gainDb) < BYPASS_EPSILON
                ) {
                    return PASSTHROUGH
                }
                val amplitude = 10.0.pow(gainDb / 40.0)
                val w0 = 2.0 * PI * centerFrequencyHz / sampleRate
                val alpha = sin(w0) / (2.0 * q)
                val cosine = cos(w0)
                val a0 = 1.0 + alpha / amplitude
                return Coefficients(
                    b0 = ((1.0 + alpha * amplitude) / a0).toFloat(),
                    b1 = ((-2.0 * cosine) / a0).toFloat(),
                    b2 = ((1.0 - alpha * amplitude) / a0).toFloat(),
                    a1 = ((-2.0 * cosine) / a0).toFloat(),
                    a2 = ((1.0 - alpha / amplitude) / a0).toFloat(),
                )
            }

            fun lowShelf(
                centerFrequencyHz: Double,
                gainDb: Double,
                sampleRate: Double,
                shelfSlope: Double = DEFAULT_SHELF_SLOPE,
            ): Coefficients {
                if (sampleRate <= 0.0 || centerFrequencyHz <= 0.0 ||
                    centerFrequencyHz >= sampleRate * 0.49 ||
                    abs(gainDb) < BYPASS_EPSILON
                ) {
                    return PASSTHROUGH
                }
                val a = 10.0.pow(gainDb / 40.0)
                val w0 = 2.0 * PI * centerFrequencyHz / sampleRate
                val cosW0 = cos(w0)
                val sinW0 = sin(w0)
                val alpha = (sinW0 / 2.0) * sqrt((a + 1.0 / a) * (1.0 / shelfSlope - 1.0) + 2.0)
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
                return Coefficients(
                    b0 = ((a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0).toFloat(),
                    b1 = ((2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)) / a0).toFloat(),
                    b2 = ((a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0).toFloat(),
                    a1 = ((-2.0 * ((a - 1.0) + (a + 1.0) * cosW0)) / a0).toFloat(),
                    a2 = (((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0).toFloat(),
                )
            }

            fun highShelf(
                centerFrequencyHz: Double,
                gainDb: Double,
                sampleRate: Double,
                shelfSlope: Double = DEFAULT_SHELF_SLOPE,
            ): Coefficients {
                if (sampleRate <= 0.0 || centerFrequencyHz <= 0.0 ||
                    centerFrequencyHz >= sampleRate * 0.49 ||
                    abs(gainDb) < BYPASS_EPSILON
                ) {
                    return PASSTHROUGH
                }
                val a = 10.0.pow(gainDb / 40.0)
                val w0 = 2.0 * PI * centerFrequencyHz / sampleRate
                val cosW0 = cos(w0)
                val sinW0 = sin(w0)
                val alpha = (sinW0 / 2.0) * sqrt((a + 1.0 / a) * (1.0 / shelfSlope - 1.0) + 2.0)
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
                return Coefficients(
                    b0 = ((a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0).toFloat(),
                    b1 = ((-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)) / a0).toFloat(),
                    b2 = ((a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0).toFloat(),
                    a1 = ((2.0 * ((a - 1.0) - (a + 1.0) * cosW0)) / a0).toFloat(),
                    a2 = (((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0).toFloat(),
                )
            }

            fun design(
                type: BandFilterType,
                centerFrequencyHz: Double,
                gainDb: Double,
                sampleRate: Double,
                q: Double = DEFAULT_Q,
            ): Coefficients = when (type) {
                BandFilterType.LOW_SHELF -> lowShelf(centerFrequencyHz, gainDb, sampleRate)
                BandFilterType.HIGH_SHELF -> highShelf(centerFrequencyHz, gainDb, sampleRate)
                BandFilterType.PEAKING -> peaking(centerFrequencyHz, gainDb, sampleRate, q)
            }
        }
    }

    init {
        require(sampleRate > 0) { "sampleRate must be positive" }
        require(channelCount > 0) { "channelCount must be positive" }
    }

    private val lock = Any()
    @Volatile private var currentSampleRate: Int = sampleRate
    @Volatile private var enabled: Boolean = false
    @Volatile private var hardwareBypass: Boolean = false
    @Volatile private var preampDb: Float = 0f
    private val gainsDb = FloatArray(BAND_COUNT)
    private val bandTypes = Array(BAND_COUNT) { BandFilterType.PEAKING }

    // Active audio-thread parameters
    private var bypassed: Boolean = true
    private var preampLinear: Float = 1f
    private val b0 = FloatArray(BAND_COUNT) { 1f }
    private val b1 = FloatArray(BAND_COUNT)
    private val b2 = FloatArray(BAND_COUNT)
    private val a1 = FloatArray(BAND_COUNT)
    private val a2 = FloatArray(BAND_COUNT)
    private val z1 = FloatArray(BAND_COUNT * channelCount)
    private val z2 = FloatArray(BAND_COUNT * channelCount)
    @Volatile private var dirty: Boolean = true

    val isBypassed: Boolean
        get() {
            if (dirty) rebuildCoefficients()
            return hardwareBypass || bypassed
        }

    fun setSampleRate(sampleRate: Int) {
        if (sampleRate <= 0) return
        synchronized(lock) {
            if (currentSampleRate != sampleRate) {
                currentSampleRate = sampleRate
                dirty = true
            }
        }
    }

    fun setHardwareBypass(bypass: Boolean) {
        hardwareBypass = bypass
    }

    fun setBandFilterType(bandIndex: Int, type: BandFilterType) {
        if (bandIndex !in 0 until BAND_COUNT) return
        synchronized(lock) {
            bandTypes[bandIndex] = type
            dirty = true
        }
    }

    fun configure(gains: FloatArray, enabled: Boolean, preampDb: Float = 0f) {
        synchronized(lock) {
            val n = minOf(gains.size, BAND_COUNT)
            for (i in 0 until BAND_COUNT) {
                val raw = if (i < n) gains[i] else 0f
                gainsDb[i] = if (raw.isFinite()) {
                    raw.coerceIn(TenBandEqConfig.MIN_GAIN_DB, TenBandEqConfig.MAX_GAIN_DB)
                } else {
                    0f
                }
            }
            this.preampDb = if (preampDb.isFinite()) {
                preampDb.coerceIn(TenBandEqConfig.MIN_PREAMP_DB, TenBandEqConfig.MAX_PREAMP_DB)
            } else {
                0f
            }
            this.enabled = enabled
            dirty = true
        }
    }

    fun configure(config: TenBandEqConfig) {
        configure(config.toFloatArray(), config.enabled, config.preampDb)
    }

    fun reset() {
        z1.fill(0f)
        z2.fill(0f)
    }

    /**
     * Processes interleaved float PCM frames in place.
     * Bit-exact passthrough when disabled, all-flat (0 dB), or hardware-bypassed.
     */
    fun processInterleaved(samples: FloatArray, frameCount: Int, offsetSamples: Int = 0) {
        if (frameCount <= 0 || hardwareBypass) return
        if (dirty) rebuildCoefficients()
        if (bypassed) return

        val chCount = channelCount
        val preamp = preampLinear
        val limit = offsetSamples + frameCount * chCount
        require(offsetSamples >= 0 && limit <= samples.size) {
            "Buffer slice [$offsetSamples, $limit) exceeds array size ${samples.size}"
        }

        var idx = offsetSamples
        for (frame in 0 until frameCount) {
            for (ch in 0 until chCount) {
                var sample = samples[idx] * preamp
                for (band in 0 until BAND_COUNT) {
                    val dIdx = band * chCount + ch
                    val out = b0[band] * sample + z1[dIdx]
                    z1[dIdx] = b1[band] * sample - a1[band] * out + z2[dIdx]
                    z2[dIdx] = b2[band] * sample - a2[band] * out
                    sample = out
                }
                samples[idx] = softLimit(sample)
                idx++
            }
        }

        // Flush denormals once per block
        for (i in z1.indices) {
            if (abs(z1[i]) < DENORMAL_FLOOR) z1[i] = 0f
            if (abs(z2[i]) < DENORMAL_FLOOR) z2[i] = 0f
        }
    }

    /** Theoretical transfer-function magnitude in dB at [freqHz]. */
    fun magnitudeResponseDb(freqHz: Double): Double {
        if (hardwareBypass) return 0.0
        synchronized(lock) {
            if (!enabled) return 0.0
            val sr = currentSampleRate.toDouble()
            if (sr <= 0.0 || freqHz <= 0.0 || freqHz >= sr * 0.5) return 0.0
            val w = 2.0 * PI * freqHz / sr
            val cosW = cos(w)
            val sinW = sin(w)
            val cos2W = cos(2.0 * w)
            val sin2W = sin(2.0 * w)

            var totalMagSq = 10.0.pow(preampDb.toDouble() / 10.0)
            for (band in 0 until BAND_COUNT) {
                val c = Coefficients.design(
                    type = bandTypes[band],
                    centerFrequencyHz = CENTER_FREQUENCIES_HZ[band],
                    gainDb = gainsDb[band].toDouble(),
                    sampleRate = sr,
                )
                val numRe = c.b0 + c.b1 * cosW + c.b2 * cos2W
                val numIm = -c.b1 * sinW - c.b2 * sin2W
                val denRe = 1.0 + c.a1 * cosW + c.a2 * cos2W
                val denIm = -c.a1 * sinW - c.a2 * sin2W
                val denMagSq = denRe * denRe + denIm * denIm
                if (denMagSq > 1e-30) {
                    totalMagSq *= (numRe * numRe + numIm * numIm) / denMagSq
                }
            }
            return 10.0 * log10(max(totalMagSq, 1e-30))
        }
    }

    private fun rebuildCoefficients() {
        synchronized(lock) {
            val sr = currentSampleRate.toDouble()
            val isEnabled = enabled
            val preamp = preampDb
            var flat = !isEnabled || abs(preamp) < BYPASS_EPSILON
            if (isEnabled && flat) {
                for (i in 0 until BAND_COUNT) {
                    if (abs(gainsDb[i]) >= BYPASS_EPSILON) {
                        flat = false
                        break
                    }
                }
            }

            if (!isEnabled || flat) {
                bypassed = true
                preampLinear = 1f
                for (i in 0 until BAND_COUNT) {
                    b0[i] = 1f
                    b1[i] = 0f
                    b2[i] = 0f
                    a1[i] = 0f
                    a2[i] = 0f
                }
                z1.fill(0f)
                z2.fill(0f)
            } else {
                bypassed = false
                preampLinear = 10.0.pow(preamp.toDouble() / 20.0).toFloat()
                for (i in 0 until BAND_COUNT) {
                    val c = Coefficients.design(
                        type = bandTypes[i],
                        centerFrequencyHz = CENTER_FREQUENCIES_HZ[i],
                        gainDb = gainsDb[i].toDouble(),
                        sampleRate = sr,
                    )
                    b0[i] = c.b0
                    b1[i] = c.b1
                    b2[i] = c.b2
                    a1[i] = c.a1
                    a2[i] = c.a2
                }
            }
            dirty = false
        }
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE = 48_000
        const val BAND_COUNT = TenBandEqConfig.BAND_COUNT
        const val DEFAULT_Q = 1.4
        const val DEFAULT_SHELF_SLOPE = 0.7071067811865476
        const val BYPASS_EPSILON = 0.0001f
        const val LIMITER_THRESHOLD = 0.95f
        private const val DENORMAL_FLOOR = 1.0e-24f

        val CENTER_FREQUENCIES_HZ: DoubleArray = TenBandEqConfig.EXACT_CENTER_FREQUENCIES_HZ

        /** Transparent soft-knee limiter keeping output in (-1, 1) without altering [-0.95, 0.95]. */
        fun softLimit(x: Float): Float {
            val ax = abs(x)
            if (ax <= LIMITER_THRESHOLD) return x
            val headroom = 1.0f - LIMITER_THRESHOLD
            val excess = ((ax - LIMITER_THRESHOLD) / headroom).toDouble()
            val limited = (LIMITER_THRESHOLD + headroom * tanh(excess)).toFloat()
            return limited.withSign(x)
        }
    }
}
