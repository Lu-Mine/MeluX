#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <numbers>

namespace melux::audio {

// 10-band biquad equalizer matching upstream MeiloX TenBandEqualizer.kt center frequencies
// and Q factor (Q = 1.4), with lock-free parameter updates, smooth per-frame coefficient
// interpolation to avoid zipper noise, a transparent soft limiter, and a true bit-exact
// hardware bypass mode for WASAPI Exclusive playback.
class BiquadEq final {
public:
    static constexpr size_t kNumBands = 10;
    static constexpr size_t kChannels = 2;
    static constexpr double kDefaultQ = 1.4;
    static constexpr float kMinGainDb = -12.0f;
    static constexpr float kMaxGainDb = 12.0f;
    static constexpr float kMinPreampDb = -12.0f;
    static constexpr float kMaxPreampDb = 6.0f;
    static constexpr float kBypassEpsilon = 0.0001f;
    static constexpr float kLimiterThreshold = 0.95f;

    static constexpr std::array<double, kNumBands> kCenterFrequenciesHz = {
        31.25, 62.5, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0
    };

    enum class BandFilterType : uint8_t {
        Peaking = 0,
        LowShelf = 1,
        HighShelf = 2,
    };

    struct BiquadCoefficients {
        float b0{1.0f};
        float b1{0.0f};
        float b2{0.0f};
        float a1{0.0f};
        float a2{0.0f};

        static constexpr BiquadCoefficients passthrough() noexcept {
            return {1.0f, 0.0f, 0.0f, 0.0f, 0.0f};
        }

        // Exact Audio EQ Cookbook peaking filter matching TenBandEqualizer.kt (Q = 1.4).
        static BiquadCoefficients peaking(double centerFrequencyHz,
                                          double gainDb,
                                          double sampleRate,
                                          double q = kDefaultQ) noexcept {
            if (sampleRate <= 0.0 || centerFrequencyHz <= 0.0 ||
                centerFrequencyHz >= sampleRate * 0.49 ||
                std::fabs(gainDb) < static_cast<double>(kBypassEpsilon)) {
                return passthrough();
            }
            const double amplitude = std::pow(10.0, gainDb / 40.0);
            const double w0 = 2.0 * std::numbers::pi * centerFrequencyHz / sampleRate;
            const double alpha = std::sin(w0) / (2.0 * q);
            const double cosine = std::cos(w0);
            const double a0 = 1.0 + alpha / amplitude;
            return {
                static_cast<float>((1.0 + alpha * amplitude) / a0),
                static_cast<float>((-2.0 * cosine) / a0),
                static_cast<float>((1.0 - alpha * amplitude) / a0),
                static_cast<float>((-2.0 * cosine) / a0),
                static_cast<float>((1.0 - alpha / amplitude) / a0),
            };
        }

        static BiquadCoefficients lowShelf(double centerFrequencyHz,
                                           double gainDb,
                                           double sampleRate,
                                           double shelfSlope = 0.7071067811865476) noexcept {
            if (sampleRate <= 0.0 || centerFrequencyHz <= 0.0 ||
                centerFrequencyHz >= sampleRate * 0.49 ||
                std::fabs(gainDb) < static_cast<double>(kBypassEpsilon)) {
                return passthrough();
            }
            const double A = std::pow(10.0, gainDb / 40.0);
            const double w0 = 2.0 * std::numbers::pi * centerFrequencyHz / sampleRate;
            const double cosW0 = std::cos(w0);
            const double sinW0 = std::sin(w0);
            const double alpha = (sinW0 / 2.0) * std::sqrt((A + 1.0 / A) * (1.0 / shelfSlope - 1.0) + 2.0);
            const double twoSqrtAAlpha = 2.0 * std::sqrt(A) * alpha;
            const double a0 = (A + 1.0) + (A - 1.0) * cosW0 + twoSqrtAAlpha;
            return {
                static_cast<float>((A * ((A + 1.0) - (A - 1.0) * cosW0 + twoSqrtAAlpha)) / a0),
                static_cast<float>((2.0 * A * ((A - 1.0) - (A + 1.0) * cosW0)) / a0),
                static_cast<float>((A * ((A + 1.0) - (A - 1.0) * cosW0 - twoSqrtAAlpha)) / a0),
                static_cast<float>((-2.0 * ((A - 1.0) + (A + 1.0) * cosW0)) / a0),
                static_cast<float>(((A + 1.0) + (A - 1.0) * cosW0 - twoSqrtAAlpha) / a0),
            };
        }

        static BiquadCoefficients highShelf(double centerFrequencyHz,
                                            double gainDb,
                                            double sampleRate,
                                            double shelfSlope = 0.7071067811865476) noexcept {
            if (sampleRate <= 0.0 || centerFrequencyHz <= 0.0 ||
                centerFrequencyHz >= sampleRate * 0.49 ||
                std::fabs(gainDb) < static_cast<double>(kBypassEpsilon)) {
                return passthrough();
            }
            const double A = std::pow(10.0, gainDb / 40.0);
            const double w0 = 2.0 * std::numbers::pi * centerFrequencyHz / sampleRate;
            const double cosW0 = std::cos(w0);
            const double sinW0 = std::sin(w0);
            const double alpha = (sinW0 / 2.0) * std::sqrt((A + 1.0 / A) * (1.0 / shelfSlope - 1.0) + 2.0);
            const double twoSqrtAAlpha = 2.0 * std::sqrt(A) * alpha;
            const double a0 = (A + 1.0) - (A - 1.0) * cosW0 + twoSqrtAAlpha;
            return {
                static_cast<float>((A * ((A + 1.0) + (A - 1.0) * cosW0 + twoSqrtAAlpha)) / a0),
                static_cast<float>((-2.0 * A * ((A - 1.0) + (A + 1.0) * cosW0)) / a0),
                static_cast<float>((A * ((A + 1.0) + (A - 1.0) * cosW0 - twoSqrtAAlpha)) / a0),
                static_cast<float>((2.0 * ((A - 1.0) - (A + 1.0) * cosW0)) / a0),
                static_cast<float>(((A + 1.0) - (A - 1.0) * cosW0 - twoSqrtAAlpha) / a0),
            };
        }

        static BiquadCoefficients design(BandFilterType type,
                                         double centerFrequencyHz,
                                         double gainDb,
                                         double sampleRate,
                                         double q = kDefaultQ) noexcept {
            switch (type) {
                case BandFilterType::LowShelf:
                    return lowShelf(centerFrequencyHz, gainDb, sampleRate);
                case BandFilterType::HighShelf:
                    return highShelf(centerFrequencyHz, gainDb, sampleRate);
                case BandFilterType::Peaking:
                default:
                    return peaking(centerFrequencyHz, gainDb, sampleRate, q);
            }
        }
    };

    explicit BiquadEq(uint32_t sampleRate = 48000) noexcept {
        for (size_t i = 0; i < kNumBands; ++i) {
            target_gains_db_[i].store(0.0f, std::memory_order_relaxed);
            band_types_[i].store(static_cast<uint8_t>(BandFilterType::Peaking), std::memory_order_relaxed);
            current_coeffs_[i] = BiquadCoefficients::passthrough();
            target_coeffs_[i] = BiquadCoefficients::passthrough();
            step_coeffs_[i] = {0.0f, 0.0f, 0.0f, 0.0f, 0.0f};
        }
        sample_rate_.store(sampleRate == 0 ? 48000u : sampleRate, std::memory_order_relaxed);
        resetState();
    }

    // Control-thread API (lock-free).
    void setSampleRate(uint32_t sampleRate) noexcept {
        if (sampleRate == 0) {
            return;
        }
        sample_rate_.store(sampleRate, std::memory_order_relaxed);
        param_version_.fetch_add(1, std::memory_order_release);
    }

    // Control-thread API (lock-free).
    void setBands(const float* gainsDb, size_t count, bool enabled, float preampDb = 0.0f) noexcept {
        const size_t n = (gainsDb != nullptr) ? std::min(count, kNumBands) : 0;
        for (size_t i = 0; i < kNumBands; ++i) {
            float g = (i < n) ? gainsDb[i] : 0.0f;
            if (!std::isfinite(g)) {
                g = 0.0f;
            }
            g = std::clamp(g, kMinGainDb, kMaxGainDb);
            target_gains_db_[i].store(g, std::memory_order_relaxed);
        }
        float p = std::isfinite(preampDb) ? std::clamp(preampDb, kMinPreampDb, kMaxPreampDb) : 0.0f;
        target_preamp_db_.store(p, std::memory_order_relaxed);
        target_enabled_.store(enabled, std::memory_order_relaxed);
        param_version_.fetch_add(1, std::memory_order_release);
    }

    // Control-thread API (lock-free): optional shelving override for band 0 or 9.
    void setBandFilterType(size_t bandIndex, BandFilterType type) noexcept {
        if (bandIndex >= kNumBands) {
            return;
        }
        band_types_[bandIndex].store(static_cast<uint8_t>(type), std::memory_order_relaxed);
        param_version_.fetch_add(1, std::memory_order_release);
    }

    // Control-thread API (lock-free): true bit-perfect bypass for WASAPI Exclusive mode.
    void setHardwareBypass(bool bypass) noexcept {
        hardware_bypass_.store(bypass, std::memory_order_release);
    }

    bool isHardwareBypassed() const noexcept {
        return hardware_bypass_.load(std::memory_order_acquire);
    }

    // Control-thread API (lock-free): requests delay-line zeroing on next audio callback.
    void requestResetState() noexcept {
        reset_requested_.store(true, std::memory_order_release);
    }

    // Direct state reset when audio thread is stopped (or in unit tests).
    void resetState() noexcept {
        z1_.fill(0.0f);
        z2_.fill(0.0f);
        reset_requested_.store(false, std::memory_order_relaxed);
    }

    // Smooth knee soft limiter keeping boosted EQ output bounded in (-1.0, 1.0)
    // while leaving signals within [-0.95, +0.95] completely untouched.
    static float softLimit(float x) noexcept {
        const float ax = std::fabs(x);
        if (ax <= kLimiterThreshold) {
            return x;
        }
        constexpr float kHeadroom = 1.0f - kLimiterThreshold;
        const float excess = (ax - kLimiterThreshold) / kHeadroom;
        const float limited = kLimiterThreshold + kHeadroom * std::tanh(excess);
        return std::copysign(limited, x);
    }

    // Real-time audio callback entry point: zero locks, zero heap allocations.
    void processInPlace(float* interleavedStereo, size_t frameCount) noexcept {
        if (interleavedStereo == nullptr || frameCount == 0) {
            return;
        }
        if (hardware_bypass_.load(std::memory_order_acquire)) {
            return;
        }

        if (reset_requested_.exchange(false, std::memory_order_acquire)) {
            z1_.fill(0.0f);
            z2_.fill(0.0f);
        }

        syncParametersIfNeeded();

        if (!active_ && ramp_remaining_ == 0) {
            return;
        }

        for (size_t frame = 0; frame < frameCount; ++frame) {
            if (ramp_remaining_ > 0) {
                advanceRamp();
            }

            for (size_t ch = 0; ch < kChannels; ++ch) {
                const size_t sampleIdx = frame * kChannels + ch;
                float sample = interleavedStereo[sampleIdx] * current_preamp_;

                for (size_t band = 0; band < kNumBands; ++band) {
                    const size_t delayIdx = band * kChannels + ch;
                    const auto& c = current_coeffs_[band];
                    const float out = c.b0 * sample + z1_[delayIdx];
                    z1_[delayIdx] = c.b1 * sample - c.a1 * out + z2_[delayIdx];
                    z2_[delayIdx] = c.b2 * sample - c.a2 * out;
                    sample = out;
                }

                interleavedStereo[sampleIdx] = softLimit(sample);
            }
        }

        // Flush denormals once per audio block to keep steady-state CPU usage flat on silence.
        for (size_t i = 0; i < z1_.size(); ++i) {
            if (std::fabs(z1_[i]) < 1.0e-24f) {
                z1_[i] = 0.0f;
            }
            if (std::fabs(z2_[i]) < 1.0e-24f) {
                z2_[i] = 0.0f;
            }
        }
    }

    // Pure theoretical transfer function magnitude (dB) at freqHz for verification & UI curves.
    double magnitudeResponseDb(double freqHz) const noexcept {
        if (hardware_bypass_.load(std::memory_order_acquire) ||
            !target_enabled_.load(std::memory_order_acquire)) {
            return 0.0;
        }
        const double sr = static_cast<double>(sample_rate_.load(std::memory_order_acquire));
        if (sr <= 0.0 || freqHz <= 0.0 || freqHz >= sr * 0.5) {
            return 0.0;
        }
        const double w = 2.0 * std::numbers::pi * freqHz / sr;
        const double cosW = std::cos(w);
        const double sinW = std::sin(w);
        const double cos2W = std::cos(2.0 * w);
        const double sin2W = std::sin(2.0 * w);

        double totalMagSq = std::pow(10.0, static_cast<double>(target_preamp_db_.load(std::memory_order_relaxed)) / 10.0);
        for (size_t band = 0; band < kNumBands; ++band) {
            const auto type = static_cast<BandFilterType>(band_types_[band].load(std::memory_order_relaxed));
            const double gainDb = static_cast<double>(target_gains_db_[band].load(std::memory_order_relaxed));
            const auto c = BiquadCoefficients::design(type, kCenterFrequenciesHz[band], gainDb, sr, kDefaultQ);

            const double numRe = static_cast<double>(c.b0) + static_cast<double>(c.b1) * cosW + static_cast<double>(c.b2) * cos2W;
            const double numIm = -static_cast<double>(c.b1) * sinW - static_cast<double>(c.b2) * sin2W;
            const double denRe = 1.0 + static_cast<double>(c.a1) * cosW + static_cast<double>(c.a2) * cos2W;
            const double denIm = -static_cast<double>(c.a1) * sinW - static_cast<double>(c.a2) * sin2W;
            const double denMagSq = denRe * denRe + denIm * denIm;
            if (denMagSq > 1.0e-30) {
                totalMagSq *= (numRe * numRe + numIm * numIm) / denMagSq;
            }
        }
        return 10.0 * std::log10(std::max(totalMagSq, 1.0e-30));
    }

private:
    void syncParametersIfNeeded() noexcept {
        const uint32_t version = param_version_.load(std::memory_order_acquire);
        if (version == applied_version_) {
            return;
        }
        applied_version_ = version;

        const uint32_t sr = sample_rate_.load(std::memory_order_relaxed);
        const bool enabled = target_enabled_.load(std::memory_order_relaxed);
        const float preampDb = target_preamp_db_.load(std::memory_order_relaxed);

        bool allFlat = !enabled || std::fabs(preampDb) < kBypassEpsilon;
        std::array<float, kNumBands> gains{};
        for (size_t i = 0; i < kNumBands; ++i) {
            gains[i] = target_gains_db_[i].load(std::memory_order_relaxed);
            if (enabled && std::fabs(gains[i]) >= kBypassEpsilon) {
                allFlat = false;
            }
        }

        const bool targetActive = enabled && !allFlat;
        target_active_ = targetActive;
        target_preamp_ = targetActive ? std::pow(10.0f, preampDb / 20.0f) : 1.0f;

        for (size_t i = 0; i < kNumBands; ++i) {
            if (!targetActive) {
                target_coeffs_[i] = BiquadCoefficients::passthrough();
            } else {
                const auto type = static_cast<BandFilterType>(band_types_[i].load(std::memory_order_relaxed));
                target_coeffs_[i] = BiquadCoefficients::design(
                    type,
                    kCenterFrequenciesHz[i],
                    static_cast<double>(gains[i]),
                    static_cast<double>(sr),
                    kDefaultQ);
            }
        }

        if (!initialized_) {
            initialized_ = true;
            current_preamp_ = target_preamp_;
            current_coeffs_ = target_coeffs_;
            active_ = target_active_;
            ramp_remaining_ = 0;
            return;
        }

        // Smooth 10 ms coefficient interpolation to eliminate zipper noise & clicks.
        const uint32_t rampFrames = std::max<uint32_t>(1u, sr / 100u);
        const float invRamp = 1.0f / static_cast<float>(rampFrames);
        step_preamp_ = (target_preamp_ - current_preamp_) * invRamp;
        for (size_t i = 0; i < kNumBands; ++i) {
            step_coeffs_[i].b0 = (target_coeffs_[i].b0 - current_coeffs_[i].b0) * invRamp;
            step_coeffs_[i].b1 = (target_coeffs_[i].b1 - current_coeffs_[i].b1) * invRamp;
            step_coeffs_[i].b2 = (target_coeffs_[i].b2 - current_coeffs_[i].b2) * invRamp;
            step_coeffs_[i].a1 = (target_coeffs_[i].a1 - current_coeffs_[i].a1) * invRamp;
            step_coeffs_[i].a2 = (target_coeffs_[i].a2 - current_coeffs_[i].a2) * invRamp;
        }
        ramp_remaining_ = rampFrames;
        if (target_active_) {
            active_ = true;
        }
    }

    void advanceRamp() noexcept {
        --ramp_remaining_;
        if (ramp_remaining_ == 0) {
            current_preamp_ = target_preamp_;
            current_coeffs_ = target_coeffs_;
            active_ = target_active_;
            if (!active_) {
                z1_.fill(0.0f);
                z2_.fill(0.0f);
            }
            return;
        }
        current_preamp_ += step_preamp_;
        for (size_t i = 0; i < kNumBands; ++i) {
            current_coeffs_[i].b0 += step_coeffs_[i].b0;
            current_coeffs_[i].b1 += step_coeffs_[i].b1;
            current_coeffs_[i].b2 += step_coeffs_[i].b2;
            current_coeffs_[i].a1 += step_coeffs_[i].a1;
            current_coeffs_[i].a2 += step_coeffs_[i].a2;
        }
    }

    // Control-thread written atomics.
    std::array<std::atomic<float>, kNumBands> target_gains_db_{};
    std::array<std::atomic<uint8_t>, kNumBands> band_types_{};
    std::atomic<float> target_preamp_db_{0.0f};
    std::atomic<bool> target_enabled_{false};
    std::atomic<bool> hardware_bypass_{false};
    std::atomic<bool> reset_requested_{false};
    std::atomic<uint32_t> sample_rate_{48000};
    std::atomic<uint32_t> param_version_{1};

    // Audio-thread private DSP state.
    uint32_t applied_version_{0};
    bool initialized_{false};
    bool active_{false};
    bool target_active_{false};
    uint32_t ramp_remaining_{0};
    float current_preamp_{1.0f};
    float target_preamp_{1.0f};
    float step_preamp_{0.0f};
    std::array<BiquadCoefficients, kNumBands> current_coeffs_{};
    std::array<BiquadCoefficients, kNumBands> target_coeffs_{};
    std::array<BiquadCoefficients, kNumBands> step_coeffs_{};
    std::array<float, kNumBands * kChannels> z1_{};
    std::array<float, kNumBands * kChannels> z2_{};
};

}  // namespace melux::audio
