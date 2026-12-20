package io.github.lumine.melux.playback.dsp

import io.github.lumine.melux.playback.EqualizerBand
import io.github.lumine.melux.playback.TenBandEqConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TenBandBiquadFilterTest {

    private val sampleRate = 48_000

    private fun generateStereoSine(freqHz: Double, frames: Int, amplitude: Float = 0.25f): FloatArray {
        val buf = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val s = (amplitude * sin(2.0 * PI * freqHz * i / sampleRate)).toFloat()
            buf[i * 2] = s
            buf[i * 2 + 1] = s
        }
        return buf
    }

    private fun steadyStateRms(buf: FloatArray, skipFrames: Int): Double {
        var sumSq = 0.0
        var count = 0
        for (f in skipFrames until buf.size / 2) {
            val s = buf[f * 2].toDouble()
            sumSq += s * s
            count++
        }
        return sqrt(sumSq / count)
    }

    @Test
    fun `flat 0dB enabled config is bit-exact passthrough`() {
        val eq = TenBandBiquadFilter(sampleRate)
        eq.configure(FloatArray(10) { 0f }, enabled = true, preampDb = 0f)
        assertTrue(eq.isBypassed)

        val input = generateStereoSine(1_000.0, 2_048)
        val expected = input.copyOf()
        eq.processInterleaved(input, 2_048)
        assertTrue(input.contentEquals(expected))
    }

    @Test
    fun `disabled config bypasses processing even with non-zero gains`() {
        val eq = TenBandBiquadFilter(sampleRate)
        val gains = FloatArray(10) { 8f }
        eq.configure(gains, enabled = false)
        assertTrue(eq.isBypassed)

        val input = generateStereoSine(1_000.0, 2_048)
        val expected = input.copyOf()
        eq.processInterleaved(input, 2_048)
        assertTrue(input.contentEquals(expected))
    }

    @Test
    fun `boost and cut at 1kHz match expected dB gain and leave distant frequencies nearly untouched`() {
        val frames = 16_384
        val skip = 4_096

        // +6 dB boost at 1 kHz (band index 5)
        val boostEq = TenBandBiquadFilter(sampleRate)
        val boostGains = FloatArray(10).apply { this[EqualizerBand.KHZ_1.ordinal] = 6f }
        boostEq.configure(boostGains, enabled = true)
        assertFalse(boostEq.isBypassed)

        val sine1k = generateStereoSine(1_000.0, frames, amplitude = 0.2f)
        val inputRms = steadyStateRms(sine1k, skip)
        boostEq.processInterleaved(sine1k, frames)
        val boostedRms = steadyStateRms(sine1k, skip)
        val measuredBoostDb = 20.0 * log10(boostedRms / inputRms)
        assertEquals(6.0, measuredBoostDb, 0.35, "Expected ~+6 dB at 1 kHz, got $measuredBoostDb dB")
        assertEquals(6.0, boostEq.magnitudeResponseDb(1_000.0), 0.15)

        // Distant frequency (62.5 Hz) should be nearly flat (< 0.3 dB change)
        val sine62 = generateStereoSine(62.5, frames, amplitude = 0.2f)
        val in62Rms = steadyStateRms(sine62, skip)
        boostEq.reset()
        boostEq.processInterleaved(sine62, frames)
        val out62Rms = steadyStateRms(sine62, skip)
        val delta62Db = 20.0 * log10(out62Rms / in62Rms)
        assertTrue(abs(delta62Db) < 0.3, "Expected distant 62.5 Hz delta < 0.3 dB, got $delta62Db dB")

        // -6 dB cut at 1 kHz
        val cutEq = TenBandBiquadFilter(sampleRate)
        val cutGains = FloatArray(10).apply { this[EqualizerBand.KHZ_1.ordinal] = -6f }
        cutEq.configure(cutGains, enabled = true)
        val sineCut = generateStereoSine(1_000.0, frames, amplitude = 0.2f)
        cutEq.processInterleaved(sineCut, frames)
        val cutRms = steadyStateRms(sineCut, skip)
        val measuredCutDb = 20.0 * log10(cutRms / inputRms)
        assertEquals(-6.0, measuredCutDb, 0.35, "Expected ~-6 dB at 1 kHz, got $measuredCutDb dB")
    }

    @Test
    fun `hardware bypass guarantees bit-exact output and soft limiter bounds hot signals`() {
        val eq = TenBandBiquadFilter(sampleRate)
        val hotGains = FloatArray(10) { 12f }
        eq.configure(hotGains, enabled = true, preampDb = 6f)

        // Hardware bypass -> bit-exact
        eq.setHardwareBypass(true)
        val bypassBuf = generateStereoSine(1_000.0, 1_024, amplitude = 0.5f)
        val expected = bypassBuf.copyOf()
        eq.processInterleaved(bypassBuf, 1_024)
        assertTrue(bypassBuf.contentEquals(expected))

        // Disable hardware bypass -> soft limiter prevents samples from exceeding +/-1.0
        eq.setHardwareBypass(false)
        val hotBuf = generateStereoSine(1_000.0, 4_096, amplitude = 0.8f)
        eq.processInterleaved(hotBuf, 4_096)
        for (sample in hotBuf) {
            assertTrue(sample.isFinite() && abs(sample) < 1.0001f, "Sample out of bounds: $sample")
        }
    }

    @Test
    fun `reset clears filter delay lines cleanly`() {
        val eq = TenBandBiquadFilter(sampleRate)
        val gains = FloatArray(10).apply { this[2] = 9f }
        eq.configure(gains, enabled = true)

        val burst = generateStereoSine(125.0, 2_048, amplitude = 0.4f)
        eq.processInterleaved(burst, 2_048)

        eq.reset()
        val silence = FloatArray(512 * 2)
        eq.processInterleaved(silence, 512)
        assertTrue(silence.all { it == 0f }, "Silence after reset must remain exact zero")
    }

    @Test
    fun `band center frequencies match standard 10-band graphic EQ`() {
        assertEquals(
            listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000),
            TenBandEqConfig.CENTER_FREQUENCIES_HZ.toList(),
        )
    }
}
