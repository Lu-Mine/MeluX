#pragma once

#include <algorithm>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <vector>

namespace melux::audio {

// Wait-free single-producer / single-consumer interleaved float32 PCM ring buffer.
//
// Threading contract:
//   - Producer thread ONLY calls write() and requestFlush().
//   - Consumer thread (real-time audio callback) ONLY calls read() and applyPendingFlush().
//   - reset() may ONLY be called when both producer and consumer are quiescent/stopped.
//
// Zero heap allocations occur after construction.
class SpscRingBuffer final {
public:
    static constexpr size_t kCacheLineBytes = 64;
    static constexpr size_t kMinCapacityFrames = 256;

    explicit SpscRingBuffer(size_t requestedCapacityFrames = 131072, uint32_t channels = 2)
        : channels_(channels == 0 ? 2u : channels),
          capacity_frames_(nextPowerOfTwo(std::max(requestedCapacityFrames, kMinCapacityFrames))),
          index_mask_(capacity_frames_ - 1),
          storage_(capacity_frames_ * static_cast<size_t>(channels_), 0.0f) {}

    SpscRingBuffer(const SpscRingBuffer&) = delete;
    SpscRingBuffer& operator=(const SpscRingBuffer&) = delete;

    // Producer-only: writes up to frameCount interleaved frames. Returns frames written.
    size_t write(const float* interleavedSamples, size_t frameCount) noexcept {
        if (interleavedSamples == nullptr || frameCount == 0) {
            return 0;
        }
        const uint64_t writePos = write_frame_.load(std::memory_order_relaxed);
        const uint64_t readPos = read_frame_.load(std::memory_order_acquire);
        const uint64_t used = writePos - readPos;
        if (used >= capacity_frames_) {
            return 0;
        }
        const size_t freeFrames = static_cast<size_t>(capacity_frames_ - used);
        const size_t toWrite = std::min(frameCount, freeFrames);
        if (toWrite == 0) {
            return 0;
        }

        const size_t startIndex = static_cast<size_t>(writePos & index_mask_);
        const size_t firstChunk = std::min(toWrite, capacity_frames_ - startIndex);
        const size_t secondChunk = toWrite - firstChunk;

        const size_t ch = static_cast<size_t>(channels_);
        std::memcpy(storage_.data() + startIndex * ch,
                    interleavedSamples,
                    firstChunk * ch * sizeof(float));
        if (secondChunk > 0) {
            std::memcpy(storage_.data(),
                        interleavedSamples + firstChunk * ch,
                        secondChunk * ch * sizeof(float));
        }

        write_frame_.store(writePos + toWrite, std::memory_order_release);
        return toWrite;
    }

    // Producer-only: atomically marks all currently queued frames to be discarded by consumer.
    // Wait-free and race-free: producer never mutates read_frame_.
    void requestFlush() noexcept {
        const uint64_t writePos = write_frame_.load(std::memory_order_relaxed);
        discard_to_frame_.store(writePos, std::memory_order_release);
    }

    // Consumer-only: advances read cursor past any producer-requested flush boundary.
    // Safe to call even while paused so seek flushes complete without stalling the decoder.
    void applyPendingFlush() noexcept {
        const uint64_t readPos = read_frame_.load(std::memory_order_relaxed);
        const uint64_t discardTo = discard_to_frame_.load(std::memory_order_acquire);
        if (discardTo > readPos) {
            const uint64_t writePos = write_frame_.load(std::memory_order_acquire);
            const uint64_t clamped = std::min(discardTo, writePos);
            read_frame_.store(clamped, std::memory_order_release);
        }
    }

    // Consumer-only: reads up to frameCount interleaved frames. Returns frames read.
    size_t read(float* outInterleavedSamples, size_t frameCount) noexcept {
        applyPendingFlush();
        if (outInterleavedSamples == nullptr || frameCount == 0) {
            return 0;
        }

        const uint64_t readPos = read_frame_.load(std::memory_order_relaxed);
        const uint64_t writePos = write_frame_.load(std::memory_order_acquire);
        if (writePos <= readPos) {
            return 0;
        }

        const size_t available = static_cast<size_t>(writePos - readPos);
        const size_t toRead = std::min(frameCount, available);
        if (toRead == 0) {
            return 0;
        }

        const size_t startIndex = static_cast<size_t>(readPos & index_mask_);
        const size_t firstChunk = std::min(toRead, capacity_frames_ - startIndex);
        const size_t secondChunk = toRead - firstChunk;

        const size_t ch = static_cast<size_t>(channels_);
        std::memcpy(outInterleavedSamples,
                    storage_.data() + startIndex * ch,
                    firstChunk * ch * sizeof(float));
        if (secondChunk > 0) {
            std::memcpy(outInterleavedSamples + firstChunk * ch,
                        storage_.data(),
                        secondChunk * ch * sizeof(float));
        }

        read_frame_.store(readPos + toRead, std::memory_order_release);
        return toRead;
    }

    // Quiescent-only reset (call ONLY when both producer and consumer threads are stopped).
    void reset() noexcept {
        write_frame_.store(0, std::memory_order_relaxed);
        discard_to_frame_.store(0, std::memory_order_relaxed);
        read_frame_.store(0, std::memory_order_release);
    }

    size_t availableRead() const noexcept {
        const uint64_t writePos = write_frame_.load(std::memory_order_acquire);
        const uint64_t readPos = read_frame_.load(std::memory_order_acquire);
        const uint64_t discardTo = discard_to_frame_.load(std::memory_order_acquire);
        const uint64_t effectiveRead = std::min(writePos, std::max(readPos, discardTo));
        return static_cast<size_t>(writePos - effectiveRead);
    }

    size_t availableWrite() const noexcept {
        const uint64_t writePos = write_frame_.load(std::memory_order_acquire);
        const uint64_t readPos = read_frame_.load(std::memory_order_acquire);
        const uint64_t used = writePos - readPos;
        return used >= capacity_frames_ ? 0 : static_cast<size_t>(capacity_frames_ - used);
    }

    bool hasPendingFlush() const noexcept {
        const uint64_t discardTo = discard_to_frame_.load(std::memory_order_acquire);
        const uint64_t readPos = read_frame_.load(std::memory_order_acquire);
        return discardTo > readPos;
    }

    size_t capacityFrames() const noexcept { return capacity_frames_; }
    uint32_t channels() const noexcept { return channels_; }

private:
    static constexpr size_t nextPowerOfTwo(size_t value) noexcept {
        if (value <= 1) {
            return 1;
        }
        size_t p = 1;
        while (p < value) {
            p <<= 1;
        }
        return p;
    }

    const uint32_t channels_;
    const size_t capacity_frames_;
    const uint64_t index_mask_;
    std::vector<float> storage_;

    alignas(kCacheLineBytes) std::atomic<uint64_t> write_frame_{0};
    alignas(kCacheLineBytes) std::atomic<uint64_t> discard_to_frame_{0};
    alignas(kCacheLineBytes) std::atomic<uint64_t> read_frame_{0};
};

}  // namespace melux::audio
