#include "audio_engine.hpp"

#include <algorithm>
#include <cstring>

namespace melux::audio {

AudioEngine::AudioEngine()
    : mixer_(48000, 131072),
      eq_(48000),
      spectrum_(48000) {
    // Open WASAPI in Shared mode lazily or at creation so device sample rate is immediately known,
    // while keeping the stream stopped until play() is invoked.
    std::lock_guard<std::mutex> lock(control_mutex_);
    ensureOutputOpenLocked(0);
}

AudioEngine::~AudioEngine() {
    stop();
    std::lock_guard<std::mutex> lock(control_mutex_);
    output_.close();
}

void AudioEngine::renderCallback(float* outStereo, size_t frameCount, void* userData) noexcept {
    auto* engine = static_cast<AudioEngine*>(userData);
    if (engine != nullptr) {
        engine->onAudioCallback(outStereo, frameCount);
    } else if (outStereo != nullptr && frameCount > 0) {
        std::memset(outStereo, 0, frameCount * 2u * sizeof(float));
    }
}

void AudioEngine::onAudioCallback(float* outStereo, size_t frameCount) noexcept {
    // Real-time audio callback: strictly zero heap allocations, zero locks, zero JNI.
    const bool audible = mixer_.render(outStereo, frameCount);
    if (audible) {
        eq_.processInPlace(outStereo, frameCount);
        spectrum_.process(outStereo, frameCount);
    } else {
        spectrum_.publishSilence();
    }
}

bool AudioEngine::ensureOutputOpenLocked(uint32_t preferredSampleRate) {
    if (output_.isOpen()) {
        return true;
    }
    const uint32_t reqRate = exclusive_mode_ ? preferredSampleRate : 0u;
    if (!output_.open(exclusive_mode_, preferred_device_id_, reqRate, &AudioEngine::renderCallback, this)) {
        return false;
    }
    propagateSampleRateLocked(output_.actualSampleRate());
    return true;
}

void AudioEngine::propagateSampleRateLocked(uint32_t actualSampleRate) {
    const uint32_t sr = actualSampleRate == 0 ? 48000u : actualSampleRate;
    mixer_.setSampleRate(sr);
    eq_.setSampleRate(sr);
    spectrum_.configure(sr);
    for (auto& dec : decoders_) {
        if (dec.isRunning()) {
            dec.setOutputSampleRate(sr);
        }
    }
}

bool AudioEngine::loadDeck(int32_t deckId, const std::string& uri, const HttpHeaderList& headers) {
    if (deckId != 0 && deckId != 1) {
        return false;
    }

    std::lock_guard<std::mutex> lock(control_mutex_);

    const int32_t activeId = mixer_.activeDeckId();
    const bool loadingActiveDeck = (deckId == activeId);
    const bool otherLoaded = mixer_.deck(1 - deckId).loaded.load(std::memory_order_acquire);

    // Stop any previous decode stream on this deck first.
    decoders_[static_cast<size_t>(deckId)].stop();

    auto& deckState = mixer_.deck(deckId);
    deckState.gapless_armed.store(false, std::memory_order_release);

    if (!output_.isOpen()) {
        ensureOutputOpenLocked(0);
    }

    uint32_t targetRate = output_.isOpen() ? output_.actualSampleRate() : mixer_.sampleRate();

    DeckTargets targets{};
    targets.ring = &deckState.ring;
    targets.durationMs = &deckState.duration_ms;
    targets.playedFrames = &deckState.played_frames;
    targets.eof = &deckState.eof;
    targets.loaded = &deckState.loaded;

    if (!decoders_[static_cast<size_t>(deckId)].load(uri, headers, targetRate, targets)) {
        return false;
    }

    // In WASAPI Exclusive bit-perfect mode, if we are loading the active deck while not
    // actively playing, renegotiate hardware sample rate to match the source file natively.
    if (exclusive_mode_ && loadingActiveDeck && !mixer_.isPlaying()) {
        const uint32_t srcRate = decoders_[static_cast<size_t>(deckId)].sourceSampleRate();
        if (srcRate != 0 && (!output_.isOpen() || output_.actualSampleRate() != srcRate)) {
            output_.close();
            if (output_.open(true, preferred_device_id_, srcRate, &AudioEngine::renderCallback, this)) {
                propagateSampleRateLocked(output_.actualSampleRate());
            } else {
                // Re-open with device native fallback if exact rate rejected.
                ensureOutputOpenLocked(0);
            }
        }
    }

    // If neither deck was loaded yet, make this deck active immediately.
    if (!otherLoaded) {
        mixer_.setActiveDeckImmediate(deckId);
    } else if (!loadingActiveDeck) {
        // Loading standby deck while active deck is loaded -> arm for seamless gapless handoff.
        deckState.gapless_armed.store(true, std::memory_order_release);
    }

    return true;
}

void AudioEngine::play() {
    std::lock_guard<std::mutex> lock(control_mutex_);
    const int32_t activeId = mixer_.activeDeckId();
    const uint32_t prefRate = exclusive_mode_
        ? decoders_[static_cast<size_t>(activeId)].sourceSampleRate()
        : 0u;
    if (!ensureOutputOpenLocked(prefRate)) {
        return;
    }
    mixer_.setPlaying(true);
    output_.start();
}

void AudioEngine::pause() {
    std::lock_guard<std::mutex> lock(control_mutex_);
    mixer_.setPlaying(false);
    // In Exclusive mode, stop the device on pause so Windows audio focus is not held idle.
    if (exclusive_mode_) {
        output_.stop();
        spectrum_.publishSilence();
    }
}

void AudioEngine::stop() {
    std::lock_guard<std::mutex> lock(control_mutex_);
    mixer_.setPlaying(false);
    mixer_.cancelCrossfade();

    output_.stop();
    if (exclusive_mode_) {
        // Fully release Exclusive WASAPI handle on stop so other Windows apps can use the DAC.
        output_.close();
    }

    for (auto& dec : decoders_) {
        dec.stop();
    }

    mixer_.resetAll();
    eq_.resetState();
    spectrum_.reset();
}

void AudioEngine::seek(int64_t positionMs) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    const int32_t activeId = mixer_.activeDeckId();
    if (decoders_[static_cast<size_t>(activeId)].isRunning()) {
        decoders_[static_cast<size_t>(activeId)].seek(positionMs);
    }
}

void AudioEngine::setVolume(float volume) {
    mixer_.setVolume(volume);
}

void AudioEngine::crossfadeTo(int32_t targetDeckId, int32_t durationMs, int32_t curveType) {
    if (targetDeckId != 0 && targetDeckId != 1) {
        return;
    }
    CrossfadeCurve curve = CrossfadeCurve::EqualPower;
    if (curveType == static_cast<int32_t>(CrossfadeCurve::Linear)) {
        curve = CrossfadeCurve::Linear;
    } else if (curveType == static_cast<int32_t>(CrossfadeCurve::Exponential)) {
        curve = CrossfadeCurve::Exponential;
    }
    mixer_.requestCrossfade(targetDeckId, durationMs, curve);
}

void AudioEngine::setEqBands(const float* gainsDb, size_t count, bool enabled) {
    eq_.setBands(gainsDb, count, enabled, 0.0f);
}

bool AudioEngine::setWasapiMode(bool exclusive, const std::string& deviceId) {
    std::lock_guard<std::mutex> lock(control_mutex_);

    const bool wasPlaying = mixer_.isPlaying();
    const bool prevExclusive = exclusive_mode_;
    const std::string prevDevice = preferred_device_id_;

    output_.close();

    exclusive_mode_ = exclusive;
    preferred_device_id_ = deviceId;

    // Bit-perfect WASAPI Exclusive mode bypasses software EQ cleanly.
    eq_.setHardwareBypass(exclusive);

    const int32_t activeId = mixer_.activeDeckId();
    const uint32_t prefRate = (exclusive && decoders_[static_cast<size_t>(activeId)].isRunning())
        ? decoders_[static_cast<size_t>(activeId)].sourceSampleRate()
        : 0u;

    if (!output_.open(exclusive, deviceId, prefRate, &AudioEngine::renderCallback, this)) {
        // Restore previous working Shared/device configuration on failure.
        exclusive_mode_ = prevExclusive;
        preferred_device_id_ = prevDevice;
        eq_.setHardwareBypass(prevExclusive);
        if (output_.open(prevExclusive, prevDevice, 0, &AudioEngine::renderCallback, this)) {
            propagateSampleRateLocked(output_.actualSampleRate());
            if (wasPlaying) {
                output_.start();
            }
        }
        return false;
    }

    propagateSampleRateLocked(output_.actualSampleRate());
    if (wasPlaying) {
        output_.start();
    }
    return true;
}

std::vector<AudioDeviceInfo> AudioEngine::listAudioDevices() {
    std::lock_guard<std::mutex> lock(control_mutex_);
    return output_.listDevices();
}

TelemetrySnapshot AudioEngine::readTelemetry() const noexcept {
    const auto mix = mixer_.readTelemetry();
    const auto spec = spectrum_.readSnapshot();

    TelemetrySnapshot snap{};
    snap.positionMs = mix.positionMs;
    snap.durationMs = mix.durationMs;
    snap.activeDeck = mix.activeDeck;
    snap.isPlaying = mix.isPlaying ? 1 : 0;
    snap.bass = spec.bass;
    snap.mid = spec.mid;
    snap.treble = spec.treble;
    snap.peakL = spec.peakL;
    snap.peakR = spec.peakR;
    return snap;
}

}  // namespace melux::audio
