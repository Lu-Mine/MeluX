#pragma once

#include "biquad_eq.hpp"
#include "deck_mixer.hpp"
#include "ffmpeg_decoder.hpp"
#include "spectrum_tap.hpp"
#include "wasapi_output.hpp"

#include <array>
#include <cstdint>
#include <mutex>
#include <string>
#include <vector>

namespace melux::audio {

// Packed telemetry snapshot written directly into Kotlin's DirectByteBuffer (44 bytes).
struct TelemetrySnapshot {
    int64_t positionMs{0};
    int64_t durationMs{0};
    int32_t activeDeck{0};
    int32_t isPlaying{0};
    float bass{0.0f};
    float mid{0.0f};
    float treble{0.0f};
    float peakL{0.0f};
    float peakR{0.0f};
};

// High-level Windows native audio engine façade coordinating:
//   - Two background LGPL FFmpeg decoders (Deck A & Deck B)
//   - Lock-free SPSC ring buffers + Dual-Deck AutoMix mixer
//   - 10-band biquad EQ + soft limiter (bypassed in Exclusive bit-perfect mode)
//   - Zero-alloc 3-band spectrum & peak/RMS tap
//   - miniaudio WASAPI Shared / Exclusive output engine
class AudioEngine final {
public:
    static constexpr size_t kTelemetryBytes = 44;

    AudioEngine();
    ~AudioEngine();

    AudioEngine(const AudioEngine&) = delete;
    AudioEngine& operator=(const AudioEngine&) = delete;

    bool loadDeck(int32_t deckId, const std::string& uri, const HttpHeaderList& headers);
    void play();
    void pause();
    void stop();
    void seek(int64_t positionMs);
    void setVolume(float volume);
    void crossfadeTo(int32_t targetDeckId, int32_t durationMs, int32_t curveType);
    void setEqBands(const float* gainsDb, size_t count, bool enabled);
    bool setWasapiMode(bool exclusive, const std::string& deviceId);
    std::vector<AudioDeviceInfo> listAudioDevices();

    // Lock-free telemetry snapshot (never acquires control_mutex_).
    TelemetrySnapshot readTelemetry() const noexcept;

private:
    static void renderCallback(float* outStereo, size_t frameCount, void* userData) noexcept;
    void onAudioCallback(float* outStereo, size_t frameCount) noexcept;
    bool ensureOutputOpenLocked(uint32_t preferredSampleRate);
    void propagateSampleRateLocked(uint32_t actualSampleRate);

    std::mutex control_mutex_;
    DeckMixer mixer_;
    std::array<FfmpegDecoder, DeckMixer::kNumDecks> decoders_;
    BiquadEq eq_;
    SpectrumTap spectrum_;
    WasapiOutput output_;

    bool exclusive_mode_{false};
    std::string preferred_device_id_;
};

}  // namespace melux::audio
