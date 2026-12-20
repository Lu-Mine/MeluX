#pragma once

#include "spsc_ring_buffer.hpp"

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <numbers>

namespace melux::audio {

enum class CrossfadeCurve : int32_t {
    Linear = 0,
    EqualPower = 1,
    Exponential = 2,
};

// Dual-deck (Deck A = 0, Deck B = 1) real-time stereo mixer with sample-accurate
// AutoMix crossfade curves, seamless gapless deck handoff, and click-free volume smoothing.
//
// Zero heap allocations and zero locks occur inside render().
class DeckMixer final {
public:
    static constexpr int32_t kNumDecks = 2;
    static constexpr size_t kChannels = 2;
    static constexpr size_t kChunkFrames = 256;

    struct DeckState {
        explicit DeckState(size_t ringCapacityFrames = 131072)
            : ring(ringCapacityFrames, static_cast<uint32_t>(kChannels)) {}

        SpscRingBuffer ring;
        std::atomic<bool> loaded{false};
        std::atomic<bool> eof{false};
        std::atomic<bool> gapless_armed{false};
        std::atomic<int64_t> duration_ms{0};
        std::atomic<int64_t> played_frames{0};
    };

    struct MixerTelemetry {
        int64_t positionMs{0};
        int64_t durationMs{0};
        int32_t activeDeck{0};
        bool isPlaying{false};
        bool isCrossfading{false};
    };

    explicit DeckMixer(uint32_t sampleRate = 48000, size_t deckRingFrames = 131072)
        : sample_rate_(sampleRate == 0 ? 48000u : sampleRate),
          decks_{DeckState(deckRingFrames), DeckState(deckRingFrames)} {}

    DeckMixer(const DeckMixer&) = delete;
    DeckMixer& operator=(const DeckMixer&) = delete;

    // Pure sample-accurate crossfade gain calculation.
    // EqualPower matches upstream AutoMixController.kt:
    //   smoothed = t^2 * (3 - 2t)
    //   outgoing = cos(smoothed * pi/2), incoming = sin(smoothed * pi/2)
    static void computeCrossfadeGains(float rawProgress,
                                      CrossfadeCurve curve,
                                      float& outOutgoingGain,
                                      float& outIncomingGain) noexcept {
        const float t = std::clamp(rawProgress, 0.0f, 1.0f);
        switch (curve) {
            case CrossfadeCurve::Linear: {
                outOutgoingGain = 1.0f - t;
                outIncomingGain = t;
                return;
            }
            case CrossfadeCurve::Exponential: {
                // Normalized symmetric exponential curves hitting exact (1,0) at t=0 and (0,1) at t=1.
                constexpr double kSteepness = 3.0;
                const double denom = std::exp(kSteepness) - 1.0;
                outOutgoingGain = static_cast<float>((std::exp(kSteepness * (1.0 - static_cast<double>(t))) - 1.0) / denom);
                outIncomingGain = static_cast<float>((std::exp(kSteepness * static_cast<double>(t)) - 1.0) / denom);
                return;
            }
            case CrossfadeCurve::EqualPower:
            default: {
                const float smoothed = t * t * (3.0f - 2.0f * t);
                const double angle = static_cast<double>(smoothed) * (std::numbers::pi * 0.5);
                outOutgoingGain = static_cast<float>(std::cos(angle));
                outIncomingGain = static_cast<float>(std::sin(angle));
                return;
            }
        }
    }

    DeckState& deck(int32_t deckId) noexcept {
        return decks_[static_cast<size_t>(deckId == 1 ? 1 : 0)];
    }

    const DeckState& deck(int32_t deckId) const noexcept {
        return decks_[static_cast<size_t>(deckId == 1 ? 1 : 0)];
    }

    void setSampleRate(uint32_t sampleRate) noexcept {
        if (sampleRate > 0) {
            sample_rate_.store(sampleRate, std::memory_order_release);
        }
    }

    uint32_t sampleRate() const noexcept {
        return sample_rate_.load(std::memory_order_acquire);
    }

    void setPlaying(bool playing) noexcept {
        playing_.store(playing, std::memory_order_release);
    }

    bool isPlaying() const noexcept {
        return playing_.load(std::memory_order_acquire);
    }

    void setVolume(float volume) noexcept {
        const float v = std::isfinite(volume) ? std::clamp(volume, 0.0f, 2.0f) : 1.0f;
        target_volume_.store(v, std::memory_order_release);
    }

    float volume() const noexcept {
        return target_volume_.load(std::memory_order_acquire);
    }

    int32_t activeDeckId() const noexcept {
        return active_deck_.load(std::memory_order_acquire);
    }

    void setActiveDeckImmediate(int32_t deckId) noexcept {
        const int32_t clamped = (deckId == 1) ? 1 : 0;
        active_deck_.store(clamped, std::memory_order_release);
    }

    // Control-thread API (lock-free): schedules sample-accurate crossfade to targetDeckId.
    // durationMs <= 0 performs an instantaneous sample-boundary deck switch.
    void requestCrossfade(int32_t targetDeckId, int32_t durationMs, CrossfadeCurve curve) noexcept {
        const int32_t target = (targetDeckId == 1) ? 1 : 0;
        const uint32_t sr = sample_rate_.load(std::memory_order_acquire);
        const uint64_t frames = durationMs <= 0
            ? 0ULL
            : (static_cast<uint64_t>(durationMs) * static_cast<uint64_t>(sr)) / 1000ULL;

        pending_xfade_target_.store(target, std::memory_order_relaxed);
        pending_xfade_frames_.store(frames, std::memory_order_relaxed);
        pending_xfade_curve_.store(static_cast<int32_t>(curve), std::memory_order_relaxed);
        pending_xfade_seq_.fetch_add(1, std::memory_order_release);
    }

    void cancelCrossfade() noexcept {
        cancel_xfade_requested_.store(true, std::memory_order_release);
    }

    // Lock-free telemetry snapshot for 30/60 Hz polling.
    MixerTelemetry readTelemetry() const noexcept {
        const int32_t active = active_deck_.load(std::memory_order_acquire);
        const auto& d = decks_[static_cast<size_t>(active)];
        const uint32_t sr = sample_rate_.load(std::memory_order_acquire);
        const int64_t frames = d.played_frames.load(std::memory_order_acquire);
        const int64_t posMs = (sr > 0 && frames > 0)
            ? (frames * 1000LL) / static_cast<int64_t>(sr)
            : 0LL;

        MixerTelemetry t{};
        t.positionMs = posMs;
        t.durationMs = d.duration_ms.load(std::memory_order_acquire);
        t.activeDeck = active;
        t.isPlaying = playing_.load(std::memory_order_acquire);
        t.isCrossfading = xfade_active_flag_.load(std::memory_order_acquire);
        return t;
    }

    // Returns true if the audio callback rendered audible (non-paused) audio frames.
    // Real-time callback safe: strictly zero locks, zero heap allocations.
    bool render(float* outInterleavedStereo, size_t frameCount) noexcept {
        if (outInterleavedStereo == nullptr || frameCount == 0) {
            return false;
        }

        // Always honor pending seek/load flushes on both decks even while paused.
        decks_[0].ring.applyPendingFlush();
        decks_[1].ring.applyPendingFlush();

        consumePendingCommands();

        const bool wantPlay = playing_.load(std::memory_order_acquire);
        const float targetVol = wantPlay ? target_volume_.load(std::memory_order_acquire) : 0.0f;

        if (!wantPlay && current_volume_ <= 1.0e-5f) {
            std::memset(outInterleavedStereo, 0, frameCount * kChannels * sizeof(float));
            current_volume_ = 0.0f;
            return false;
        }

        const uint32_t sr = sample_rate_.load(std::memory_order_acquire);
        // ~5 ms per-sample volume ramp to eliminate play/pause/volume zipper clicks.
        const float volStepPerFrame = 1.0f / static_cast<float>(std::max<uint32_t>(1u, sr / 200u));

        std::array<float, kChunkFrames * kChannels> scratchA{};
        std::array<float, kChunkFrames * kChannels> scratchB{};

        size_t rendered = 0;
        while (rendered < frameCount) {
            const size_t chunk = std::min(kChunkFrames, frameCount - rendered);
            float* dst = outInterleavedStereo + rendered * kChannels;

            if (xfade_active_) {
                renderCrossfadeChunk(dst, chunk, scratchA.data(), scratchB.data());
            } else {
                renderSingleDeckChunk(dst, chunk);
            }

            // Apply smoothed master gain (and fade-out to silence if just paused).
            for (size_t i = 0; i < chunk; ++i) {
                const float diff = targetVol - current_volume_;
                if (std::fabs(diff) <= volStepPerFrame) {
                    current_volume_ = targetVol;
                } else {
                    current_volume_ += (diff > 0.0f) ? volStepPerFrame : -volStepPerFrame;
                }
                dst[i * 2] *= current_volume_;
                dst[i * 2 + 1] *= current_volume_;
            }

            rendered += chunk;
        }

        return wantPlay || current_volume_ > 1.0e-5f;
    }

    // Quiescent reset (call only when audio output device is stopped).
    void resetAll() noexcept {
        xfade_active_ = false;
        xfade_active_flag_.store(false, std::memory_order_relaxed);
        xfade_elapsed_frames_ = 0;
        xfade_total_frames_ = 0;
        current_volume_ = 0.0f;
        playing_.store(false, std::memory_order_relaxed);
        for (auto& d : decks_) {
            d.ring.reset();
            d.loaded.store(false, std::memory_order_relaxed);
            d.eof.store(false, std::memory_order_relaxed);
            d.gapless_armed.store(false, std::memory_order_relaxed);
            d.duration_ms.store(0, std::memory_order_relaxed);
            d.played_frames.store(0, std::memory_order_relaxed);
        }
    }

private:
    void consumePendingCommands() noexcept {
        if (cancel_xfade_requested_.exchange(false, std::memory_order_acquire)) {
            xfade_active_ = false;
            xfade_active_flag_.store(false, std::memory_order_release);
            xfade_elapsed_frames_ = 0;
            xfade_total_frames_ = 0;
        }

        const uint32_t seq = pending_xfade_seq_.load(std::memory_order_acquire);
        if (seq == applied_xfade_seq_) {
            return;
        }
        applied_xfade_seq_ = seq;

        const int32_t target = pending_xfade_target_.load(std::memory_order_relaxed);
        const uint64_t frames = pending_xfade_frames_.load(std::memory_order_relaxed);
        const auto curve = static_cast<CrossfadeCurve>(pending_xfade_curve_.load(std::memory_order_relaxed));
        const int32_t current = active_deck_.load(std::memory_order_relaxed);

        if (target == current) {
            xfade_active_ = false;
            xfade_active_flag_.store(false, std::memory_order_release);
            return;
        }

        if (frames == 0) {
            // Instantaneous gapless deck switch.
            xfade_active_ = false;
            xfade_active_flag_.store(false, std::memory_order_release);
            decks_[static_cast<size_t>(target)].gapless_armed.store(false, std::memory_order_release);
            active_deck_.store(target, std::memory_order_release);
            return;
        }

        xfade_outgoing_ = current;
        xfade_incoming_ = target;
        xfade_total_frames_ = frames;
        xfade_elapsed_frames_ = 0;
        xfade_curve_ = curve;
        xfade_active_ = true;
        xfade_active_flag_.store(true, std::memory_order_release);
    }

    void renderSingleDeckChunk(float* dst, size_t chunk) noexcept {
        int32_t activeId = active_deck_.load(std::memory_order_relaxed);
        auto& activeDeck = decks_[static_cast<size_t>(activeId)];

        const size_t read = activeDeck.ring.read(dst, chunk);
        if (read > 0) {
            activeDeck.played_frames.fetch_add(static_cast<int64_t>(read), std::memory_order_relaxed);
        }

        if (read < chunk) {
            const size_t remaining = chunk - read;
            float* tailDst = dst + read * kChannels;

            if (activeDeck.eof.load(std::memory_order_acquire)) {
                const int32_t standbyId = 1 - activeId;
                auto& standbyDeck = decks_[static_cast<size_t>(standbyId)];

                // Sample-accurate gapless handoff when standby deck is armed and loaded.
                if (standbyDeck.loaded.load(std::memory_order_acquire) &&
                    standbyDeck.gapless_armed.load(std::memory_order_acquire)) {
                    standbyDeck.gapless_armed.store(false, std::memory_order_release);
                    active_deck_.store(standbyId, std::memory_order_release);

                    const size_t handoffRead = standbyDeck.ring.read(tailDst, remaining);
                    if (handoffRead > 0) {
                        standbyDeck.played_frames.fetch_add(
                            static_cast<int64_t>(handoffRead), std::memory_order_relaxed);
                    }
                    if (handoffRead < remaining) {
                        std::memset(tailDst + handoffRead * kChannels,
                                    0,
                                    (remaining - handoffRead) * kChannels * sizeof(float));
                    }
                    return;
                }

                // Track reached natural EOF with no gapless successor: zero tail & stop playing.
                std::memset(tailDst, 0, remaining * kChannels * sizeof(float));
                playing_.store(false, std::memory_order_release);
                return;
            }

            // Transient underrun while decoder buffers ahead: insert silence without advancing clock.
            std::memset(tailDst, 0, remaining * kChannels * sizeof(float));
        }
    }

    void renderCrossfadeChunk(float* dst,
                              size_t chunk,
                              float* scratchOut,
                              float* scratchIn) noexcept {
        auto& outDeck = decks_[static_cast<size_t>(xfade_outgoing_)];
        auto& inDeck = decks_[static_cast<size_t>(xfade_incoming_)];

        const size_t readOut = outDeck.ring.read(scratchOut, chunk);
        if (readOut < chunk) {
            std::memset(scratchOut + readOut * kChannels, 0, (chunk - readOut) * kChannels * sizeof(float));
        }
        if (readOut > 0) {
            outDeck.played_frames.fetch_add(static_cast<int64_t>(readOut), std::memory_order_relaxed);
        }

        const size_t readIn = inDeck.ring.read(scratchIn, chunk);
        if (readIn < chunk) {
            std::memset(scratchIn + readIn * kChannels, 0, (chunk - readIn) * kChannels * sizeof(float));
        }
        if (readIn > 0) {
            inDeck.played_frames.fetch_add(static_cast<int64_t>(readIn), std::memory_order_relaxed);
        }

        const float invTotal = 1.0f / static_cast<float>(std::max<uint64_t>(1ULL, xfade_total_frames_));

        for (size_t i = 0; i < chunk; ++i) {
            const uint64_t pos = xfade_elapsed_frames_ + static_cast<uint64_t>(i);
            const float progress = static_cast<float>(pos) * invTotal;
            float gainOut = 0.0f;
            float gainIn = 1.0f;
            computeCrossfadeGains(progress, xfade_curve_, gainOut, gainIn);

            dst[i * 2] = scratchOut[i * 2] * gainOut + scratchIn[i * 2] * gainIn;
            dst[i * 2 + 1] = scratchOut[i * 2 + 1] * gainOut + scratchIn[i * 2 + 1] * gainIn;
        }

        xfade_elapsed_frames_ += static_cast<uint64_t>(chunk);
        if (xfade_elapsed_frames_ >= xfade_total_frames_) {
            // Crossfade complete: promote incoming deck in place without pausing or seeking it.
            inDeck.gapless_armed.store(false, std::memory_order_release);
            active_deck_.store(xfade_incoming_, std::memory_order_release);
            xfade_active_ = false;
            xfade_active_flag_.store(false, std::memory_order_release);
            xfade_elapsed_frames_ = 0;
            xfade_total_frames_ = 0;
        }
    }

    std::atomic<uint32_t> sample_rate_{48000};
    std::array<DeckState, kNumDecks> decks_;
    std::atomic<int32_t> active_deck_{0};
    std::atomic<bool> playing_{false};
    std::atomic<float> target_volume_{1.0f};
    std::atomic<bool> xfade_active_flag_{false};

    // Pending crossfade command slot.
    std::atomic<int32_t> pending_xfade_target_{0};
    std::atomic<uint64_t> pending_xfade_frames_{0};
    std::atomic<int32_t> pending_xfade_curve_{static_cast<int32_t>(CrossfadeCurve::EqualPower)};
    std::atomic<uint32_t> pending_xfade_seq_{0};
    std::atomic<bool> cancel_xfade_requested_{false};

    // Audio-thread private state.
    uint32_t applied_xfade_seq_{0};
    bool xfade_active_{false};
    int32_t xfade_outgoing_{0};
    int32_t xfade_incoming_{1};
    uint64_t xfade_total_frames_{0};
    uint64_t xfade_elapsed_frames_{0};
    CrossfadeCurve xfade_curve_{CrossfadeCurve::EqualPower};
    float current_volume_{0.0f};
};

}  // namespace melux::audio
