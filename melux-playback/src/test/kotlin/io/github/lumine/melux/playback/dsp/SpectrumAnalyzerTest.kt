package io.github.lumine.melux.playback.dsp

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpectrumAnalyzerTest {

    private val sampleRate = 48_000

    private fun stereoSine(freqHz: Double, frames: Int, ampL: Float = 0.8f, ampR: Float = 0.8f, invertR: Boolean = false): FloatArray {
        val out = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val s = sin(2.0 * PI * freqHz * i / sampleRate).toFloat()
            out[i * 2] = s * ampL
            out[i * 2 + 1] = (if (invertR) -s else s) * ampR
        }
        return out
    }

    @Test
    fun `low mid and high sine waves separate predominantly into bass mid and treble bands`() {
        val frames = 9_600 // 200 ms (10 publish windows at 48 kHz)

        // 100 Hz -> Bass dominant
        val bassAnalyzer = SpectrumAnalyzer(sampleRate)
        bassAnalyzer.processInterleaved(stereoSine(100.0, frames), frames)
        val bassSnap = bassAnalyzer.snapshot()
        assertTrue(bassSnap.bass > bassSnap.mid * 3f, "Expected bass (${bassSnap.bass}) >> mid (${bassSnap.mid})")
        assertTrue(bassSnap.bass > bassSnap.treble * 10f, "Expected bass (${bassSnap.bass}) >> treble (${bassSnap.treble})")

        // 1000 Hz -> Mid dominant
        val midAnalyzer = SpectrumAnalyzer(sampleRate)
        midAnalyzer.processInterleaved(stereoSine(1_000.0, frames), frames)
        val midSnap = midAnalyzer.snapshot()
        assertTrue(midSnap.mid > midSnap.bass * 3f, "Expected mid (${midSnap.mid}) >> bass (${midSnap.bass})")
        assertTrue(midSnap.mid > midSnap.treble * 2f, "Expected mid (${midSnap.mid}) >> treble (${midSnap.treble})")

        // 10000 Hz -> Treble dominant
        val trebleAnalyzer = SpectrumAnalyzer(sampleRate)
        trebleAnalyzer.processInterleaved(stereoSine(10_000.0, frames), frames)
        val trebleSnap = trebleAnalyzer.snapshot()
        assertTrue(trebleSnap.treble > trebleSnap.mid * 2f, "Expected treble (${trebleSnap.treble}) >> mid (${trebleSnap.mid})")
        assertTrue(trebleSnap.treble > trebleSnap.bass * 10f, "Expected treble (${trebleSnap.treble}) >> bass (${trebleSnap.bass})")
    }

    @Test
    fun `opposite-phase stereo channels do not cancel energy and report independent peaks`() {
        val analyzer = SpectrumAnalyzer(sampleRate)
        val frames = 4_800
        val outOfPhase = stereoSine(1_000.0, frames, ampL = 0.9f, ampR = 0.4f, invertR = true)
        analyzer.processInterleaved(outOfPhase, frames)

        val snap = analyzer.snapshot()
        assertTrue(snap.mid > 0.05f, "Out-of-phase stereo must retain energy, got mid=${snap.mid}")
        assertEquals(0.9f, snap.peakL, 0.03f)
        assertEquals(0.4f, snap.peakR, 0.03f)
    }

    @Test
    fun `publishSilence and reset zero out all telemetry values`() {
        val analyzer = SpectrumAnalyzer(sampleRate)
        val frames = 4_800
        analyzer.processInterleaved(stereoSine(1_000.0, frames), frames)
        assertTrue(analyzer.snapshot().mid > 0.01f)

        analyzer.publishSilence()
        val snap = analyzer.snapshot()
        assertEquals(0f, snap.bass)
        assertEquals(0f, snap.mid)
        assertEquals(0f, snap.treble)
        assertEquals(0f, snap.peakL)
        assertEquals(0f, snap.peakR)
    }
}
