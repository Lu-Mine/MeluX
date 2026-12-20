#ifndef NOMINMAX
#define NOMINMAX
#endif
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif

#include "wasapi_output.hpp"

#ifdef _WIN32
#include <windows.h>
#endif

// Configure miniaudio strictly as a lightweight WASAPI output backend.
// FFmpeg handles all container/codec decoding, so all built-in decoders are stripped.
#ifndef MA_ENABLE_ONLY_SPECIFIC_BACKENDS
#define MA_ENABLE_ONLY_SPECIFIC_BACKENDS
#endif
#ifndef MA_ENABLE_WASAPI
#define MA_ENABLE_WASAPI
#endif
#ifndef MA_NO_MP3
#define MA_NO_MP3
#endif
#ifndef MA_NO_FLAC
#define MA_NO_FLAC
#endif
#ifndef MA_NO_WAV
#define MA_NO_WAV
#endif
#ifndef MA_NO_DECODING
#define MA_NO_DECODING
#endif
#ifndef MA_NO_ENCODING
#define MA_NO_ENCODING
#endif
#ifndef MA_NO_GENERATION
#define MA_NO_GENERATION
#endif
#ifndef MA_NO_ENGINE
#define MA_NO_ENGINE
#endif
#ifndef MA_NO_NODE_GRAPH
#define MA_NO_NODE_GRAPH
#endif
#ifndef MA_NO_RESOURCE_MANAGER
#define MA_NO_RESOURCE_MANAGER
#endif
#ifndef MA_NO_STDIO
#define MA_NO_STDIO
#endif

#ifdef _MSC_VER
#pragma warning(push)
#pragma warning(disable : 4100 4201 4244 4245 4324 4456 4457 4459 4701 4702 4703 4996)
#endif
#define MINIAUDIO_IMPLEMENTATION
#include "miniaudio.h"
#ifdef _MSC_VER
#pragma warning(pop)
#endif

#include <cstring>

namespace melux::audio {

namespace {

std::string wasapiDeviceIdToUtf8(const ma_device_id& id) {
#ifdef _WIN32
    const wchar_t* wide = id.wasapi;
    if (wide == nullptr || wide[0] == L'\0') {
        return {};
    }
    const int needed = WideCharToMultiByte(CP_UTF8, 0, wide, -1, nullptr, 0, nullptr, nullptr);
    if (needed <= 1) {
        return {};
    }
    std::string out(static_cast<size_t>(needed - 1), '\0');
    WideCharToMultiByte(CP_UTF8, 0, wide, -1, out.data(), needed, nullptr, nullptr);
    return out;
#else
    (void)id;
    return {};
#endif
}

}  // namespace

struct WasapiOutput::Impl {
    ma_context context{};
    ma_device device{};
    bool context_initialized{false};
    bool device_initialized{false};
    bool started{false};
    bool exclusive{false};
    uint32_t sample_rate{48000};
    std::string active_device_id;

    RenderCallback callback{nullptr};
    void* user_data{nullptr};

    bool ensureContext() {
        if (context_initialized) {
            return true;
        }
        const ma_backend backends[] = {ma_backend_wasapi};
        ma_context_config ctxConfig = ma_context_config_init();
        ctxConfig.threadPriority = ma_thread_priority_realtime;
        const ma_result res = ma_context_init(backends, 1, &ctxConfig, &context);
        if (res != MA_SUCCESS) {
            return false;
        }
        context_initialized = true;
        return true;
    }

    static void dataCallback(ma_device* pDevice, void* pOutput, const void* /*pInput*/, ma_uint32 frameCount) {
        if (pOutput == nullptr || frameCount == 0) {
            return;
        }
        auto* self = static_cast<Impl*>(pDevice->pUserData);
        auto* outFloat = static_cast<float*>(pOutput);
        if (self != nullptr && self->callback != nullptr) {
            self->callback(outFloat, static_cast<size_t>(frameCount), self->user_data);
        } else {
            std::memset(outFloat, 0, static_cast<size_t>(frameCount) * 2u * sizeof(float));
        }
    }

    void closeDevice() {
        if (device_initialized) {
            if (started) {
                ma_device_stop(&device);
                started = false;
            }
            ma_device_uninit(&device);
            device_initialized = false;
        }
    }

    ~Impl() {
        closeDevice();
        if (context_initialized) {
            ma_context_uninit(&context);
            context_initialized = false;
        }
    }
};

WasapiOutput::WasapiOutput() : impl_(std::make_unique<Impl>()) {}

WasapiOutput::~WasapiOutput() {
    close();
}

std::vector<AudioDeviceInfo> WasapiOutput::listDevices() {
    std::vector<AudioDeviceInfo> devices;
    if (!impl_->ensureContext()) {
        return devices;
    }

    ma_device_info* playbackInfos = nullptr;
    ma_uint32 playbackCount = 0;
    if (ma_context_get_devices(&impl_->context, &playbackInfos, &playbackCount, nullptr, nullptr) != MA_SUCCESS) {
        return devices;
    }

    devices.reserve(playbackCount);
    for (ma_uint32 i = 0; i < playbackCount; ++i) {
        AudioDeviceInfo info{};
        info.id = wasapiDeviceIdToUtf8(playbackInfos[i].id);
        info.name = playbackInfos[i].name;
        info.isDefault = playbackInfos[i].isDefault != MA_FALSE;
        devices.push_back(std::move(info));
    }
    return devices;
}

bool WasapiOutput::open(bool exclusive,
                        const std::string& deviceId,
                        uint32_t requestedSampleRate,
                        RenderCallback callback,
                        void* userData) {
    impl_->closeDevice();

    if (!impl_->ensureContext()) {
        return false;
    }

    ma_device_id selectedId{};
    bool hasSelectedId = false;
    if (!deviceId.empty()) {
        ma_device_info* playbackInfos = nullptr;
        ma_uint32 playbackCount = 0;
        if (ma_context_get_devices(&impl_->context, &playbackInfos, &playbackCount, nullptr, nullptr) == MA_SUCCESS) {
            for (ma_uint32 i = 0; i < playbackCount; ++i) {
                const std::string candidateId = wasapiDeviceIdToUtf8(playbackInfos[i].id);
                if (candidateId == deviceId || deviceId == playbackInfos[i].name) {
                    selectedId = playbackInfos[i].id;
                    hasSelectedId = true;
                    break;
                }
            }
        }
    }

    impl_->callback = callback;
    impl_->user_data = userData;

    auto tryInit = [&](bool tryExclusive, uint32_t rate) -> bool {
        ma_device_config cfg = ma_device_config_init(ma_device_type_playback);
        cfg.playback.pDeviceID = hasSelectedId ? &selectedId : nullptr;
        cfg.playback.format = ma_format_f32;
        cfg.playback.channels = 2;
        cfg.playback.shareMode = tryExclusive ? ma_share_mode_exclusive : ma_share_mode_shared;
        cfg.sampleRate = rate;
        cfg.performanceProfile = ma_performance_profile_low_latency;
        cfg.periodSizeInMilliseconds = 10;
        cfg.noPreSilencedOutputBuffer = MA_TRUE;
        cfg.dataCallback = &Impl::dataCallback;
        cfg.pUserData = impl_.get();
        cfg.wasapi.noAutoConvertSRC = tryExclusive ? MA_TRUE : MA_FALSE;
        cfg.wasapi.noDefaultQualitySRC = MA_FALSE;
        cfg.wasapi.noAutoStreamRouting = tryExclusive ? MA_TRUE : MA_FALSE;
        cfg.wasapi.noHardwareOffloading = MA_FALSE;

        return ma_device_init(&impl_->context, &cfg, &impl_->device) == MA_SUCCESS;
    };

    bool ok = false;
    if (exclusive) {
        // Exclusive bit-perfect mode: attempt exact source rate first, then endpoint native rate.
        ok = tryInit(true, requestedSampleRate);
        if (!ok && requestedSampleRate != 0) {
            ok = tryInit(true, 0);
        }
    } else {
        // Shared mode: prefer Windows mixer native rate (0) unless explicitly constrained.
        ok = tryInit(false, requestedSampleRate);
        if (!ok && requestedSampleRate != 0) {
            ok = tryInit(false, 0);
        }
    }

    if (!ok) {
        return false;
    }

    impl_->device_initialized = true;
    impl_->started = false;
    impl_->exclusive = exclusive;
    impl_->sample_rate = impl_->device.sampleRate != 0 ? impl_->device.sampleRate : 48000u;
    impl_->active_device_id = deviceId;
    return true;
}

bool WasapiOutput::start() {
    if (!impl_->device_initialized) {
        return false;
    }
    if (impl_->started) {
        return true;
    }
    if (ma_device_start(&impl_->device) != MA_SUCCESS) {
        return false;
    }
    impl_->started = true;
    return true;
}

void WasapiOutput::stop() {
    if (impl_->device_initialized && impl_->started) {
        ma_device_stop(&impl_->device);
        impl_->started = false;
    }
}

void WasapiOutput::close() {
    if (impl_) {
        impl_->closeDevice();
    }
}

bool WasapiOutput::isOpen() const noexcept {
    return impl_ && impl_->device_initialized;
}

bool WasapiOutput::isStarted() const noexcept {
    return impl_ && impl_->started;
}

bool WasapiOutput::isExclusive() const noexcept {
    return impl_ && impl_->exclusive;
}

uint32_t WasapiOutput::actualSampleRate() const noexcept {
    return impl_ ? impl_->sample_rate : 48000u;
}

std::string WasapiOutput::activeDeviceId() const {
    return impl_ ? impl_->active_device_id : std::string{};
}

}  // namespace melux::audio
