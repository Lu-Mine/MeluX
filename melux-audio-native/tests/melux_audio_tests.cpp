#include "beatnet_native.h"
#include "biquad_eq.hpp"
#include "deck_mixer.hpp"
#include "spectrum_tap.hpp"
#include "spsc_ring_buffer.hpp"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <filesystem>
#include <iostream>
#include <numbers>
#include <string>
#include <thread>
#include <vector>

namespace {

using melux::audio::BiquadEq;
using melux::audio::CrossfadeCurve;
using melux::audio::DeckMixer;
using melux::audio::SpectrumTap;
using melux::audio::SpscRingBuffer;

int g_failures = 0;

void check(bool condition, const char* expr, const char* file, int line) {
    if (!condition) {
        std::cerr << "[FAIL] " << file << ":" << line << " -> " << expr << "\n";
        ++g_failures;
    }
}

#define MELUX_CHECK(expr) check((expr), #expr, __FILE__, __LINE__)

void testSpscRingBufferWrapAndFlush() {
    SpscRingBuffer ring(512, 2);
    MELUX_CHECK(ring.capacityFrames() == 512);
    MELUX_CHECK(ring.availableRead() == 0);
    MELUX_CHECK(ring.availableWrite() == 512);

    std::vector<float> in(400 * 2);
    for (size_t i = 0; i < 400; ++i) {
        in[i * 2] = static_cast<float>(i);
        in[i * 2 + 1] = -static_cast<float>(i);
    }

    MELUX_CHECK(ring.write(in.data(), 400) == 400);
    MELUX_CHECK(ring.availableRead() == 400);
    MELUX_CHECK(ring.availableWrite() == 112);

    std::vector<float> out(250 * 2, 0.0f);
    MELUX_CHECK(ring.read(out.data(), 250) == 250);
    for (size_t i = 0; i < 250; ++i) {
        MELUX_CHECK(out[i * 2] == static_cast<float>(i));
        MELUX_CHECK(out[i * 2 + 1] == -static_cast<float>(i));
    }

    // Wrap around end of buffer.
    std::vector<float> wrapIn(350 * 2);
    for (size_t i = 0; i < 350; ++i) {
        wrapIn[i * 2] = static_cast<float>(1000 + i);
        wrapIn[i * 2 + 1] = static_cast<float>(2000 + i);
    }
    MELUX_CHECK(ring.write(wrapIn.data(), 350) == 350);
    MELUX_CHECK(ring.availableRead() == 500);

    // Overflow write clamps cleanly to remaining 12 frames.
    MELUX_CHECK(ring.write(wrapIn.data(), 50) == 12);
    MELUX_CHECK(ring.availableWrite() == 0);

    // Wait-free flush discards queued frames on next consumer apply/read.
    ring.requestFlush();
    MELUX_CHECK(ring.availableRead() == 0);
    std::vector<float> postFlush(16 * 2, 0.0f);
    MELUX_CHECK(ring.read(postFlush.data(), 16) == 0);
    MELUX_CHECK(ring.availableWrite() == 512);

    // Verify writing fresh post-flush data works seamlessly.
    const float fresh[4] = {42.0f, -42.0f, 84.0f, -84.0f};
    MELUX_CHECK(ring.write(fresh, 2) == 2);
    float freshOut[4] = {};
    MELUX_CHECK(ring.read(freshOut, 2) == 2);
    MELUX_CHECK(freshOut[0] == 42.0f && freshOut[1] == -42.0f && freshOut[2] == 84.0f && freshOut[3] == -84.0f);
}

void testSpscRingBufferConcurrentStress() {
    SpscRingBuffer ring(4096, 2);
    constexpr size_t kTotalFrames = 200000;
    std::atomic<bool> mismatch{false};

    std::thread producer([&]() {
        std::vector<float> block(257 * 2);
        size_t sent = 0;
        while (sent < kTotalFrames) {
            const size_t n = std::min<size_t>(257, kTotalFrames - sent);
            for (size_t i = 0; i < n; ++i) {
                block[i * 2] = static_cast<float>(sent + i);
                block[i * 2 + 1] = static_cast<float>((sent + i) * 2);
            }
            size_t offset = 0;
            while (offset < n) {
                const size_t w = ring.write(block.data() + offset * 2, n - offset);
                offset += w;
                if (w == 0) {
                    std::this_thread::yield();
                }
            }
            sent += n;
        }
    });

    std::thread consumer([&]() {
        std::vector<float> block(193 * 2);
        size_t received = 0;
        while (received < kTotalFrames) {
            const size_t r = ring.read(block.data(), std::min<size_t>(193, kTotalFrames - received));
            for (size_t i = 0; i < r; ++i) {
                const float expL = static_cast<float>(received + i);
                const float expR = static_cast<float>((received + i) * 2);
                if (block[i * 2] != expL || block[i * 2 + 1] != expR) {
                    mismatch.store(true, std::memory_order_relaxed);
                }
            }
            received += r;
            if (r == 0) {
                std::this_thread::yield();
            }
        }
    });

    producer.join();
    consumer.join();
    MELUX_CHECK(!mismatch.load());
    MELUX_CHECK(ring.availableRead() == 0);
}

double measureSineGainDb(BiquadEq& eq, double freqHz, uint32_t sampleRate) {
    constexpr size_t kTotalFrames = 12000;
    constexpr size_t kSettleFrames = 4000;
    std::vector<float> buf(kTotalFrames * 2);
    for (size_t i = 0; i < kTotalFrames; ++i) {
        const float s = 0.2f * static_cast<float>(
            std::sin(2.0 * std::numbers::pi * freqHz * static_cast<double>(i) / static_cast<double>(sampleRate)));
        buf[i * 2] = s;
        buf[i * 2 + 1] = s;
    }

    double inPower = 0.0;
    for (size_t i = kSettleFrames; i < kTotalFrames; ++i) {
        inPower += static_cast<double>(buf[i * 2]) * static_cast<double>(buf[i * 2]);
    }

    eq.processInPlace(buf.data(), kTotalFrames);

    double outPower = 0.0;
    for (size_t i = kSettleFrames; i < kTotalFrames; ++i) {
        outPower += static_cast<double>(buf[i * 2]) * static_cast<double>(buf[i * 2]);
    }

    return 10.0 * std::log10(outPower / std::max(inPower, 1.0e-30));
}

void testBiquadEqResponseAndBypass() {
    constexpr uint32_t kSr = 48000;
    BiquadEq eq(kSr);

    // 1. Flat / disabled passthrough is bit-exact.
    std::vector<float> signal = {0.123456f, -0.654321f, 0.5f, -0.5f, 0.99f, -0.99f};
    std::vector<float> copy = signal;
    eq.processInPlace(copy.data(), copy.size() / 2);
    MELUX_CHECK(copy == signal);

    // 2. +6 dB boost at 1 kHz (band 5).
    float gains[10] = {0, 0, 0, 0, 0, 6.0f, 0, 0, 0, 0};
    eq.setBands(gains, 10, true, 0.0f);
    const double theoreticalBoost = eq.magnitudeResponseDb(1000.0);
    MELUX_CHECK(std::fabs(theoreticalBoost - 6.0) < 0.05);

    const double measuredBoost = measureSineGainDb(eq, 1000.0, kSr);
    MELUX_CHECK(std::fabs(measuredBoost - 6.0) < 0.20);

    // 3. -6 dB cut at 250 Hz (band 3).
    float cutGains[10] = {0, 0, 0, -6.0f, 0, 0, 0, 0, 0, 0};
    eq.setBands(cutGains, 10, true, 0.0f);
    eq.resetState();
    const double measuredCut = measureSineGainDb(eq, 250.0, kSr);
    MELUX_CHECK(std::fabs(measuredCut - (-6.0)) < 0.25);

    // 4. Soft limiter protects +12 dB boosted full-scale signal without exceeding +/-1.0.
    float hotGains[10] = {0, 0, 0, 0, 0, 12.0f, 0, 0, 0, 0};
    eq.setBands(hotGains, 10, true, 0.0f);
    std::vector<float> hot(2048 * 2);
    for (size_t i = 0; i < 2048; ++i) {
        const float s = 0.9f * static_cast<float>(std::sin(2.0 * std::numbers::pi * 1000.0 * static_cast<double>(i) / kSr));
        hot[i * 2] = s;
        hot[i * 2 + 1] = s;
    }
    eq.processInPlace(hot.data(), 2048);
    float peak = 0.0f;
    for (float s : hot) {
        peak = std::max(peak, std::fabs(s));
    }
    MELUX_CHECK(peak > 0.95f && peak < 1.0f);

    // 5. WASAPI Exclusive hardware bypass guarantees bit-exact passthrough even when +12 dB EQ is enabled.
    eq.setHardwareBypass(true);
    std::vector<float> bitPerfect = {0.987654f, -0.987654f, 0.333333f, -0.777777f};
    std::vector<float> bitPerfectCopy = bitPerfect;
    eq.processInPlace(bitPerfectCopy.data(), 2);
    MELUX_CHECK(bitPerfectCopy == bitPerfect);
}

void testDeckMixerCrossfadeAndGapless() {
    // 1. Curve math verification.
    for (int step = 0; step <= 20; ++step) {
        const float t = static_cast<float>(step) / 20.0f;
        float outLin = 0, inLin = 0;
        DeckMixer::computeCrossfadeGains(t, CrossfadeCurve::Linear, outLin, inLin);
        MELUX_CHECK(std::fabs((outLin + inLin) - 1.0f) < 1.0e-5f);

        float outEp = 0, inEp = 0;
        DeckMixer::computeCrossfadeGains(t, CrossfadeCurve::EqualPower, outEp, inEp);
        MELUX_CHECK(std::fabs((outEp * outEp + inEp * inEp) - 1.0f) < 1.0e-5f);

        float outExp = 0, inExp = 0;
        DeckMixer::computeCrossfadeGains(t, CrossfadeCurve::Exponential, outExp, inExp);
        MELUX_CHECK(outExp >= 0.0f && outExp <= 1.0f && inExp >= 0.0f && inExp <= 1.0f);
    }

    float gOut = 0, gIn = 0;
    DeckMixer::computeCrossfadeGains(0.0f, CrossfadeCurve::Exponential, gOut, gIn);
    MELUX_CHECK(std::fabs(gOut - 1.0f) < 1.0e-5f && std::fabs(gIn) < 1.0e-5f);
    DeckMixer::computeCrossfadeGains(1.0f, CrossfadeCurve::Exponential, gOut, gIn);
    MELUX_CHECK(std::fabs(gOut) < 1.0e-5f && std::fabs(gIn - 1.0f) < 1.0e-5f);

    // 2. Real-time Dual-Deck crossfade rendering & automatic deck promotion.
    DeckMixer mixer(48000, 16384);
    mixer.setVolume(1.0f);
    mixer.setPlaying(true);

    // Warm up 5 ms volume ramp to unity first.
    std::vector<float> deckA(4096 * 2, 1.0f);
    std::vector<float> deckB(4096 * 2, -1.0f);
    mixer.deck(0).loaded.store(true);
    mixer.deck(1).loaded.store(true);
    mixer.deck(0).ring.write(deckA.data(), 4096);
    mixer.deck(1).ring.write(deckB.data(), 4096);

    std::vector<float> warmup(512 * 2, 0.0f);
    mixer.render(warmup.data(), 512);
    MELUX_CHECK(std::fabs(warmup[511 * 2] - 1.0f) < 1.0e-4f);

    // Crossfade Deck 0 (+1.0) -> Deck 1 (-1.0) over 20 ms (960 frames) with Linear curve.
    mixer.requestCrossfade(1, 20, CrossfadeCurve::Linear);
    std::vector<float> xfadeOut(960 * 2, 0.0f);
    mixer.render(xfadeOut.data(), 960);

    // At frame 0: ~+1.0, at midpoint (frame 480): ~0.0, at end (frame 959): ~-1.0.
    MELUX_CHECK(std::fabs(xfadeOut[0] - 1.0f) < 1.0e-3f);
    MELUX_CHECK(std::fabs(xfadeOut[480 * 2]) < 1.0e-2f);
    MELUX_CHECK(std::fabs(xfadeOut[959 * 2] - (-1.0f)) < 1.0e-2f);
    MELUX_CHECK(mixer.activeDeckId() == 1);

    // 3. Seamless sample-accurate gapless handoff when active deck hits EOF.
    DeckMixer gaplessMixer(48000, 8192);
    gaplessMixer.setVolume(1.0f);
    gaplessMixer.setPlaying(true);
    std::vector<float> aFrames(600 * 2, 0.5f);
    std::vector<float> bFrames(600 * 2, -0.25f);
    gaplessMixer.deck(0).loaded.store(true);
    gaplessMixer.deck(0).ring.write(aFrames.data(), 600);
    gaplessMixer.deck(0).eof.store(true);
    gaplessMixer.deck(1).loaded.store(true);
    gaplessMixer.deck(1).gapless_armed.store(true);
    gaplessMixer.deck(1).ring.write(bFrames.data(), 600);

    // Consume first 400 frames of Deck A (warms volume ramp to 1.0).
    std::vector<float> first(400 * 2, 0.0f);
    gaplessMixer.render(first.data(), 400);
    MELUX_CHECK(gaplessMixer.activeDeckId() == 0);

    // Next render(300) consumes remaining 200 frames of Deck A and immediately 100 frames of Deck B.
    std::vector<float> boundary(300 * 2, 0.0f);
    gaplessMixer.render(boundary.data(), 300);
    MELUX_CHECK(gaplessMixer.activeDeckId() == 1);
    MELUX_CHECK(std::fabs(boundary[199 * 2] - 0.5f) < 1.0e-4f);
    MELUX_CHECK(std::fabs(boundary[200 * 2] - (-0.25f)) < 1.0e-4f);
    MELUX_CHECK(std::fabs(boundary[299 * 2] - (-0.25f)) < 1.0e-4f);
}

void testSpectrumTapBandSeparation() {
    constexpr uint32_t kSr = 48000;
    auto runTone = [&](double freqHz, bool invertRightChannel) -> SpectrumTap::Snapshot {
        SpectrumTap tap(kSr);
        constexpr size_t kFrames = 4800;  // 100 ms -> 5 windows
        std::vector<float> buf(kFrames * 2);
        for (size_t i = 0; i < kFrames; ++i) {
            const float s = (freqHz == 0.0)
                ? 0.5f
                : 0.8f * static_cast<float>(std::sin(2.0 * std::numbers::pi * freqHz * static_cast<double>(i) / kSr));
            buf[i * 2] = s;
            buf[i * 2 + 1] = invertRightChannel ? -s : s;
        }
        tap.process(buf.data(), kFrames);
        return tap.readSnapshot();
    };

    const auto bassSnap = runTone(100.0, false);
    MELUX_CHECK(bassSnap.bass > bassSnap.mid * 2.0f);
    MELUX_CHECK(bassSnap.bass > bassSnap.treble * 10.0f);
    MELUX_CHECK(std::fabs(bassSnap.peakL - 0.8f) < 0.01f);
    MELUX_CHECK(std::fabs(bassSnap.rmsL - (0.8f / std::sqrt(2.0f))) < 0.02f);

    const auto midSnap = runTone(1000.0, false);
    MELUX_CHECK(midSnap.mid > midSnap.bass * 2.0f);
    MELUX_CHECK(midSnap.mid > midSnap.treble * 2.0f);

    const auto trebleSnap = runTone(8000.0, false);
    MELUX_CHECK(trebleSnap.treble > trebleSnap.mid * 2.0f);
    MELUX_CHECK(trebleSnap.treble > trebleSnap.bass * 10.0f);

    // Opposite-phase stereo must NOT cancel bass energy.
    const auto antiPhaseBass = runTone(100.0, true);
    MELUX_CHECK(std::fabs(antiPhaseBass.bass - bassSnap.bass) < 1.0e-4f);

    // DC signal is rejected by the 30 Hz high-pass filter.
    const auto dcSnap = runTone(0.0, false);
    MELUX_CHECK(dcSnap.bass < 1.0e-3f && dcSnap.mid < 1.0e-3f && dcSnap.treble < 1.0e-3f);
}

void testBeatNetFeatureExtractorAndWeights() {
    // 2 seconds of 440 Hz tone at 22,050 Hz (short input tests zero-padding cleanly).
    std::vector<float> pcm(beatnet::kSampleRate * 2, 0.0f);
    for (size_t i = 0; i < pcm.size(); ++i) {
        pcm[i] = 0.5f * static_cast<float>(
            std::sin(2.0 * std::numbers::pi * 440.0 * static_cast<double>(i) / beatnet::kSampleRate));
    }

    std::vector<float> features(static_cast<size_t>(beatnet::kFrames) * beatnet::kFeatures, -1.0f);
    MELUX_CHECK(beatnet::ExtractFeatures(pcm.data(), static_cast<int>(pcm.size()), features.data()));

    bool allFinite = true;
    float maxEnergy = 0.0f;
    for (float v : features) {
        if (!std::isfinite(v) || v < 0.0f) {
            allFinite = false;
            break;
        }
        maxEnergy = std::max(maxEnergy, v);
    }
    MELUX_CHECK(allFinite);
    MELUX_CHECK(maxEnergy > 0.1f);

#ifdef MELUX_TEST_WEIGHTS_PATH
    if (std::filesystem::exists(MELUX_TEST_WEIGHTS_PATH)) {
        std::vector<float> weights;
        MELUX_CHECK(beatnet::LoadWeightsFromFile(MELUX_TEST_WEIGHTS_PATH, weights));
        MELUX_CHECK(weights.size() == beatnet::kExpectedWeightFloats);
    }
#endif
}

}  // namespace

int main() {
    testSpscRingBufferWrapAndFlush();
    testSpscRingBufferConcurrentStress();
    testBiquadEqResponseAndBypass();
    testDeckMixerCrossfadeAndGapless();
    testSpectrumTapBandSeparation();
    testBeatNetFeatureExtractorAndWeights();

    if (g_failures == 0) {
        std::cout << "[PASS] All melux_audio_tests passed.\n";
        return 0;
    }
    std::cerr << "[FAIL] " << g_failures << " assertion(s) failed.\n";
    return 1;
}
