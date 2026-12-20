#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <numbers>

namespace melux::audio {

// Lock-free, zero-allocation 3-band energy (bass / mid / treble) + peak/RMS accumulator
// ported from upstream MeiloX PcmSpectrumAnalyzer.kt.
//
// Band split matches upstream exactly:
//   - 30 Hz 1st-order DC-blocking high-pass filter
//   - 300 Hz 1st-order low-pass filter  -> Bass  (30..300 Hz)
//   - 3500 Hz 1st-order low-pass filter -> Mid   (300..3500 Hz)
//   - Residual above 3500 Hz            -> Treble (>3500 Hz)
//
// Channel energies are accumulated separately so out-of-phase stereo signals never cancel.
// Snapshots are published atomically every 20 ms (sampleRate / 50 frames) and read
// lock-free from UI/telemetry polling threads at 30/60 Hz.
class SpectrumTap final {
public:
    static constexpr size_t kChannels = 2;
    static constexpr size_t kCacheLineBytes = 64;

    struct Snapshot {
        float bass{0.0f};    // Mean-squared bass band power
        float mid{0.0f};     // Mean-squared mid band power
        float treble{0.0f};  // Mean-squared treble band power
        float peakL{0.0f};   // Left channel window peak amplitude
        float peakR{0.0f};   // Right channel window peak amplitude
        float rmsL{0.0f};    // Left channel window RMS amplitude
        float rmsR{0.0f};    // Right channel window RMS amplitude
        uint64_t sequence{0};
    };

    explicit SpectrumTap(uint32_t sampleRate = 48000) noexcept {
        configure(sampleRate);
        reset();
    }

    // Control-thread API (lock-free): schedules filter coefficient update for new sample rate.
    void configure(uint32_t sampleRate) noexcept {
        const uint32_t sr = sampleRate == 0 ? 48000u : sampleRate;
        requested_sample_rate_.store(sr, std::memory_order_relaxed);
        config_version_.fetch_add(1, std::memory_order_release);
    }

    // Quiescent reset (call when audio thread is stopped or in unit tests).
    void reset() noexcept {
        applyConfiguration(requested_sample_rate_.load(std::memory_order_relaxed));
        applied_config_version_ = config_version_.load(std::memory_order_relaxed);
        clearFilterState();
        publishValues(0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f);
    }

    // Real-time audio callback entry point: zero locks, zero heap allocations.
    // Read-only tap: never modifies interleavedStereo samples.
    void process(const float* interleavedStereo, size_t frameCount) noexcept {
        if (interleavedStereo == nullptr || frameCount == 0) {
            return;
        }

        const uint32_t version = config_version_.load(std::memory_order_acquire);
        if (version != applied_config_version_) {
            applied_config_version_ = version;
            applyConfiguration(requested_sample_rate_.load(std::memory_order_relaxed));
            clearFilterState();
        }

        for (size_t frame = 0; frame < frameCount; ++frame) {
            double lowPower = 0.0;
            double midPower = 0.0;
            double highPower = 0.0;

            for (size_t ch = 0; ch < kChannels; ++ch) {
                const float raw = interleavedStereo[frame * kChannels + ch];
                const float input = std::isfinite(raw) ? std::clamp(raw, -1.0f, 1.0f) : 0.0f;
                const float absVal = std::fabs(input);

                if (absVal > window_peak_[ch]) {
                    window_peak_[ch] = absVal;
                }
                window_rms_sq_[ch] += static_cast<double>(input) * static_cast<double>(input);

                const float high = high_pass_decay_ * (high_pass_[ch] + input - previous_input_[ch]);
                previous_input_[ch] = input;
                high_pass_[ch] = high;

                low_pass_[ch] += low_pass_blend_ * (high - low_pass_[ch]);
                mid_pass_[ch] += mid_pass_blend_ * (high - mid_pass_[ch]);

                const float low = low_pass_[ch];
                const float mid = mid_pass_[ch] - low;
                const float treble = high - mid_pass_[ch];

                lowPower += static_cast<double>(low) * static_cast<double>(low);
                midPower += static_cast<double>(mid) * static_cast<double>(mid);
                highPower += static_cast<double>(treble) * static_cast<double>(treble);
            }

            window_power_[0] += lowPower;
            window_power_[1] += midPower;
            window_power_[2] += highPower;

            if (++window_count_ >= window_frames_) {
                const double bandDivisor = static_cast<double>(window_count_) * static_cast<double>(kChannels);
                const double chDivisor = static_cast<double>(window_count_);
                publishValues(
                    static_cast<float>(window_power_[0] / bandDivisor),
                    static_cast<float>(window_power_[1] / bandDivisor),
                    static_cast<float>(window_power_[2] / bandDivisor),
                    window_peak_[0],
                    window_peak_[1],
                    static_cast<float>(std::sqrt(window_rms_sq_[0] / chDivisor)),
                    static_cast<float>(std::sqrt(window_rms_sq_[1] / chDivisor)));

                window_power_.fill(0.0);
                window_peak_.fill(0.0f);
                window_rms_sq_.fill(0.0);
                window_count_ = 0;
            }
        }

        // Flush denormals on filter state once per callback block.
        for (size_t ch = 0; ch < kChannels; ++ch) {
            if (std::fabs(high_pass_[ch]) < 1.0e-24f) high_pass_[ch] = 0.0f;
            if (std::fabs(low_pass_[ch]) < 1.0e-24f) low_pass_[ch] = 0.0f;
            if (std::fabs(mid_pass_[ch]) < 1.0e-24f) mid_pass_[ch] = 0.0f;
        }
    }

    // Real-time or control-thread helper to clear stale readings when paused/stopped.
    void publishSilence() noexcept {
        clearFilterState();
        publishValues(0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f);
    }

    // Lock-free wait-minimal atomic snapshot read for 30/60 Hz telemetry polling.
    Snapshot readSnapshot() const noexcept {
        Snapshot out{};
        for (int attempt = 0; attempt < 8; ++attempt) {
            const uint64_t seq1 = seq_.load(std::memory_order_acquire);
            if ((seq1 & 1u) != 0u) {
                continue;
            }
            out.bass = pub_bass_.load(std::memory_order_relaxed);
            out.mid = pub_mid_.load(std::memory_order_relaxed);
            out.treble = pub_treble_.load(std::memory_order_relaxed);
            out.peakL = pub_peak_l_.load(std::memory_order_relaxed);
            out.peakR = pub_peak_r_.load(std::memory_order_relaxed);
            out.rmsL = pub_rms_l_.load(std::memory_order_relaxed);
            out.rmsR = pub_rms_r_.load(std::memory_order_relaxed);
            out.sequence = seq1 >> 1;
            const uint64_t seq2 = seq_.load(std::memory_order_acquire);
            if (seq1 == seq2) {
                return out;
            }
        }
        return out;
    }

    uint32_t windowFrames() const noexcept { return window_frames_; }

private:
    void applyConfiguration(uint32_t sampleRate) noexcept {
        const double sr = static_cast<double>(sampleRate == 0 ? 48000u : sampleRate);
        high_pass_decay_ = static_cast<float>(std::exp(-2.0 * std::numbers::pi * 30.0 / sr));
        low_pass_blend_ = static_cast<float>(
            1.0 - std::exp(-2.0 * std::numbers::pi * std::min(300.0, sr * 0.45) / sr));
        mid_pass_blend_ = static_cast<float>(
            1.0 - std::exp(-2.0 * std::numbers::pi * std::min(3500.0, sr * 0.45) / sr));
        window_frames_ = std::max<uint32_t>(1u, sampleRate / 50u);
    }

    void clearFilterState() noexcept {
        previous_input_.fill(0.0f);
        high_pass_.fill(0.0f);
        low_pass_.fill(0.0f);
        mid_pass_.fill(0.0f);
        window_power_.fill(0.0);
        window_peak_.fill(0.0f);
        window_rms_sq_.fill(0.0);
        window_count_ = 0;
    }

    void publishValues(float bass,
                       float mid,
                       float treble,
                       float peakL,
                       float peakR,
                       float rmsL,
                       float rmsR) noexcept {
        const uint64_t s = seq_.load(std::memory_order_relaxed);
        seq_.store(s + 1, std::memory_order_release);
        pub_bass_.store(bass, std::memory_order_relaxed);
        pub_mid_.store(mid, std::memory_order_relaxed);
        pub_treble_.store(treble, std::memory_order_relaxed);
        pub_peak_l_.store(peakL, std::memory_order_relaxed);
        pub_peak_r_.store(peakR, std::memory_order_relaxed);
        pub_rms_l_.store(rmsL, std::memory_order_relaxed);
        pub_rms_r_.store(rmsR, std::memory_order_relaxed);
        seq_.store(s + 2, std::memory_order_release);
    }

    std::atomic<uint32_t> requested_sample_rate_{48000};
    std::atomic<uint32_t> config_version_{1};
    uint32_t applied_config_version_{0};

    // Audio-thread filter & window accumulators.
    float high_pass_decay_{0.0f};
    float low_pass_blend_{0.0f};
    float mid_pass_blend_{0.0f};
    uint32_t window_frames_{960};
    uint32_t window_count_{0};
    std::array<float, kChannels> previous_input_{};
    std::array<float, kChannels> high_pass_{};
    std::array<float, kChannels> low_pass_{};
    std::array<float, kChannels> mid_pass_{};
    std::array<double, 3> window_power_{};
    std::array<float, kChannels> window_peak_{};
    std::array<double, kChannels> window_rms_sq_{};

    // Lock-free published snapshot (atomic floats avoid data races under C++20 memory model).
    alignas(kCacheLineBytes) std::atomic<uint64_t> seq_{0};
    std::atomic<float> pub_bass_{0.0f};
    std::atomic<float> pub_mid_{0.0f};
    std::atomic<float> pub_treble_{0.0f};
    std::atomic<float> pub_peak_l_{0.0f};
    std::atomic<float> pub_peak_r_{0.0f};
    std::atomic<float> pub_rms_l_{0.0f};
    std::atomic<float> pub_rms_r_{0.0f};
};

}  // namespace melux::audio
