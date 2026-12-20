#pragma once

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <memory>
#include <string>
#include <vector>

namespace melux::audio {

struct AudioDeviceInfo {
    std::string id;
    std::string name;
    bool isDefault{false};
};

// miniaudio-backed Windows WASAPI playback engine supporting Shared (default)
// and Exclusive bit-perfect modes, device enumeration, clean hardware release
// on stop/switch, and a lock-free / allocation-free real-time render callback.
class WasapiOutput final {
public:
    using RenderCallback = void (*)(float* interleavedStereoOut, size_t frameCount, void* userData) noexcept;

    WasapiOutput();
    ~WasapiOutput();

    WasapiOutput(const WasapiOutput&) = delete;
    WasapiOutput& operator=(const WasapiOutput&) = delete;

    // Enumerates active WASAPI playback endpoints.
    std::vector<AudioDeviceInfo> listDevices();

    // Opens a WASAPI device in Shared or Exclusive mode.
    // Releases any previously open device cleanly before reinitializing.
    // requestedSampleRate == 0 lets Shared mode use the Windows mixer rate (or device native in Exclusive).
    bool open(bool exclusive,
              const std::string& deviceId,
              uint32_t requestedSampleRate,
              RenderCallback callback,
              void* userData);

    bool start();
    void stop();
    void close();

    bool isOpen() const noexcept;
    bool isStarted() const noexcept;
    bool isExclusive() const noexcept;
    uint32_t actualSampleRate() const noexcept;
    std::string activeDeviceId() const;

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

}  // namespace melux::audio
