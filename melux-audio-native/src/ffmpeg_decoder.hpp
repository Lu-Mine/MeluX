#pragma once

#include "spsc_ring_buffer.hpp"

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <mutex>
#include <string>
#include <thread>
#include <utility>
#include <vector>

struct AVFormatContext;
struct AVCodecContext;
struct SwrContext;

namespace melux::audio {

using HttpHeaderList = std::vector<std::pair<std::string, std::string>>;

struct DeckTargets {
    SpscRingBuffer* ring{nullptr};
    std::atomic<int64_t>* durationMs{nullptr};
    std::atomic<int64_t>* playedFrames{nullptr};
    std::atomic<bool>* eof{nullptr};
    std::atomic<bool>* loaded{nullptr};
};

// Dedicated background FFmpeg (LGPL) audio decoder thread for one playback deck.
// Decodes local files and HTTP/HTTPS streams (with custom request headers) into
// stereo float32 interleaved PCM pushed into the deck's lock-free SPSC ring buffer.
// Also provides an offline 22.05 kHz mono PCM decoder for BeatNet beat/downbeat analysis.
class FfmpegDecoder final {
public:
    static constexpr uint32_t kOutputChannels = 2;
    static constexpr uint32_t kBeatNetSampleRate = 22050;

    FfmpegDecoder() = default;
    ~FfmpegDecoder();

    FfmpegDecoder(const FfmpegDecoder&) = delete;
    FfmpegDecoder& operator=(const FfmpegDecoder&) = delete;

    // Opens uri and starts background decoding into targets.ring at outputSampleRate.
    // Returns false if the stream cannot be opened or has no decodable audio track.
    bool load(const std::string& uri,
              const HttpHeaderList& headers,
              uint32_t outputSampleRate,
              const DeckTargets& targets);

    // Requests sample-accurate seek on the active decode thread.
    void seek(int64_t positionMs);

    // Dynamically updates resampler target sample rate (e.g., Shared <-> Exclusive switch).
    void setOutputSampleRate(uint32_t newSampleRate);

    // Stops the decode thread cleanly (interrupting any in-flight network IO) and frees FFmpeg state.
    void stop();

    uint32_t sourceSampleRate() const noexcept {
        return source_sample_rate_.load(std::memory_order_acquire);
    }

    uint32_t sourceBitsPerSample() const noexcept {
        return source_bits_per_sample_.load(std::memory_order_acquire);
    }

    bool isRunning() const noexcept {
        return running_.load(std::memory_order_acquire);
    }

    // Offline synchronous decode of [startMs, startMs + durationMs) to 22,050 Hz mono float32 PCM
    // for BeatNet analysis. Thread-safe and independent of live playback decks.
    static bool decodeOfflineMono22050(const std::string& uri,
                                       const HttpHeaderList& headers,
                                       int64_t startMs,
                                       int64_t durationMs,
                                       std::vector<float>& outMonoPcm,
                                       std::atomic<bool>* cancelFlag = nullptr);

private:
    void decodeLoop();
    bool initResampler(uint32_t outputSampleRate);
    void performSeek(int64_t targetMs);
    void releaseContexts() noexcept;

    std::thread thread_;
    std::mutex wake_mutex_;
    std::condition_variable wake_cv_;

    std::atomic<bool> stop_requested_{false};
    std::atomic<bool> running_{false};
    std::atomic<bool> seek_requested_{false};
    std::atomic<int64_t> seek_target_ms_{0};
    std::atomic<uint32_t> output_sample_rate_{48000};
    std::atomic<uint32_t> pending_sample_rate_{0};
    std::atomic<uint32_t> source_sample_rate_{48000};
    std::atomic<uint32_t> source_bits_per_sample_{16};

    DeckTargets targets_{};
    AVFormatContext* fmt_ctx_{nullptr};
    AVCodecContext* codec_ctx_{nullptr};
    SwrContext* swr_ctx_{nullptr};
    int audio_stream_index_{-1};
    int64_t skip_until_ms_{-1};
};

}  // namespace melux::audio
