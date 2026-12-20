#include "ffmpeg_decoder.hpp"

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/avutil.h>
#include <libavutil/channel_layout.h>
#include <libavutil/dict.h>
#include <libavutil/error.h>
#include <libavutil/mathematics.h>
#include <libavutil/opt.h>
#include <libavutil/samplefmt.h>
#include <libswresample/swresample.h>
}

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>

namespace melux::audio {

namespace {

void ensureFfmpegNetworkInit() {
    static std::once_flag s_once;
    std::call_once(s_once, []() {
        avformat_network_init();
    });
}

int avioInterruptCallback(void* opaque) {
    auto* flag = static_cast<std::atomic<bool>*>(opaque);
    return (flag != nullptr && flag->load(std::memory_order_acquire)) ? 1 : 0;
}

bool isNetworkUri(const std::string& uri) {
    return uri.rfind("http://", 0) == 0 ||
           uri.rfind("https://", 0) == 0 ||
           uri.rfind("rtsp://", 0) == 0 ||
           uri.rfind("rtmp://", 0) == 0;
}

bool equalsIgnoreCaseAscii(const std::string& a, const std::string& b) {
    if (a.size() != b.size()) {
        return false;
    }
    for (size_t i = 0; i < a.size(); ++i) {
        const unsigned char ca = static_cast<unsigned char>(a[i]);
        const unsigned char cb = static_cast<unsigned char>(b[i]);
        const char la = (ca >= 'A' && ca <= 'Z') ? static_cast<char>(ca + ('a' - 'A')) : static_cast<char>(ca);
        const char lb = (cb >= 'A' && cb <= 'Z') ? static_cast<char>(cb + ('a' - 'A')) : static_cast<char>(cb);
        if (la != lb) {
            return false;
        }
    }
    return true;
}

AVDictionary* buildFormatOptions(const std::string& uri, const HttpHeaderList& headers) {
    AVDictionary* opts = nullptr;
    if (!isNetworkUri(uri)) {
        return opts;
    }

    av_dict_set(&opts, "reconnect", "1", 0);
    av_dict_set(&opts, "reconnect_streamed", "1", 0);
    av_dict_set(&opts, "reconnect_delay_max", "5", 0);
    av_dict_set(&opts, "rw_timeout", "15000000", 0);

    std::string headerBlob;
    for (const auto& [key, value] : headers) {
        if (key.empty()) {
            continue;
        }
        if (equalsIgnoreCaseAscii(key, "User-Agent")) {
            av_dict_set(&opts, "user_agent", value.c_str(), 0);
        } else {
            headerBlob.append(key);
            headerBlob.append(": ");
            headerBlob.append(value);
            headerBlob.append("\r\n");
        }
    }
    if (!headerBlob.empty()) {
        av_dict_set(&opts, "headers", headerBlob.c_str(), 0);
    }
    return opts;
}

SwrContext* createResampler(const AVCodecContext* codecCtx,
                            uint32_t outSampleRate,
                            uint32_t outChannels) {
    if (codecCtx == nullptr || codecCtx->sample_rate <= 0 || outSampleRate == 0) {
        return nullptr;
    }

    SwrContext* swr = nullptr;
#if LIBAVUTIL_VERSION_INT >= AV_VERSION_INT(57, 28, 100)
    AVChannelLayout outLayout{};
    if (outChannels == 1) {
        av_channel_layout_from_mask(&outLayout, AV_CH_LAYOUT_MONO);
    } else {
        av_channel_layout_from_mask(&outLayout, AV_CH_LAYOUT_STEREO);
    }

    AVChannelLayout inLayout{};
    bool ownInLayout = false;
    if (codecCtx->ch_layout.nb_channels > 0 && codecCtx->ch_layout.order != AV_CHANNEL_ORDER_UNSPEC) {
        av_channel_layout_copy(&inLayout, &codecCtx->ch_layout);
        ownInLayout = true;
    } else {
        const int nbCh = codecCtx->ch_layout.nb_channels > 0 ? codecCtx->ch_layout.nb_channels : 2;
        av_channel_layout_default(&inLayout, nbCh);
        ownInLayout = true;
    }

    const int rc = swr_alloc_set_opts2(
        &swr,
        &outLayout,
        AV_SAMPLE_FMT_FLT,
        static_cast<int>(outSampleRate),
        &inLayout,
        codecCtx->sample_fmt,
        codecCtx->sample_rate,
        0,
        nullptr);

    av_channel_layout_uninit(&outLayout);
    if (ownInLayout) {
        av_channel_layout_uninit(&inLayout);
    }
    if (rc < 0 || swr == nullptr) {
        swr_free(&swr);
        return nullptr;
    }
#else
    const int64_t outLayoutMask = (outChannels == 1) ? AV_CH_LAYOUT_MONO : AV_CH_LAYOUT_STEREO;
    int64_t inLayoutMask = static_cast<int64_t>(codecCtx->channel_layout);
    if (inLayoutMask == 0) {
        const int nbCh = codecCtx->channels > 0 ? codecCtx->channels : 2;
        inLayoutMask = av_get_default_channel_layout(nbCh);
    }
    swr = swr_alloc_set_opts(
        nullptr,
        outLayoutMask,
        AV_SAMPLE_FMT_FLT,
        static_cast<int>(outSampleRate),
        inLayoutMask,
        codecCtx->sample_fmt,
        codecCtx->sample_rate,
        0,
        nullptr);
    if (swr == nullptr) {
        return nullptr;
    }
#endif

    if (swr_init(swr) < 0) {
        swr_free(&swr);
        return nullptr;
    }
    return swr;
}

uint32_t detectBitsPerSample(const AVCodecContext* codecCtx) noexcept {
    if (codecCtx == nullptr) {
        return 16;
    }
    if (codecCtx->bits_per_raw_sample > 0) {
        return static_cast<uint32_t>(codecCtx->bits_per_raw_sample);
    }
    if (codecCtx->bits_per_coded_sample > 0) {
        return static_cast<uint32_t>(codecCtx->bits_per_coded_sample);
    }
    const int bytes = av_get_bytes_per_sample(codecCtx->sample_fmt);
    return bytes > 0 ? static_cast<uint32_t>(bytes * 8) : 16u;
}

int64_t extractDurationMs(const AVFormatContext* fmtCtx, int streamIndex) noexcept {
    if (fmtCtx == nullptr) {
        return 0;
    }
    if (streamIndex >= 0 && static_cast<unsigned int>(streamIndex) < fmtCtx->nb_streams) {
        const AVStream* stream = fmtCtx->streams[streamIndex];
        if (stream != nullptr && stream->duration != AV_NOPTS_VALUE && stream->duration > 0) {
            return av_rescale_q(stream->duration, stream->time_base, AVRational{1, 1000});
        }
    }
    if (fmtCtx->duration != AV_NOPTS_VALUE && fmtCtx->duration > 0) {
        return av_rescale_q(fmtCtx->duration, AVRational{1, AV_TIME_BASE}, AVRational{1, 1000});
    }
    return 0;
}

}  // namespace

FfmpegDecoder::~FfmpegDecoder() {
    stop();
}

bool FfmpegDecoder::load(const std::string& uri,
                         const HttpHeaderList& headers,
                         uint32_t outputSampleRate,
                         const DeckTargets& targets) {
    stop();

    if (uri.empty() || targets.ring == nullptr) {
        return false;
    }

    ensureFfmpegNetworkInit();
    stop_requested_.store(false, std::memory_order_release);
    seek_requested_.store(false, std::memory_order_release);
    pending_sample_rate_.store(0, std::memory_order_release);
    output_sample_rate_.store(outputSampleRate == 0 ? 48000u : outputSampleRate, std::memory_order_release);
    targets_ = targets;
    skip_until_ms_ = -1;

    fmt_ctx_ = avformat_alloc_context();
    if (fmt_ctx_ == nullptr) {
        return false;
    }
    fmt_ctx_->interrupt_callback.callback = &avioInterruptCallback;
    fmt_ctx_->interrupt_callback.opaque = &stop_requested_;

    AVDictionary* opts = buildFormatOptions(uri, headers);
    const int openRc = avformat_open_input(&fmt_ctx_, uri.c_str(), nullptr, &opts);
    av_dict_free(&opts);
    if (openRc < 0) {
        // avformat_open_input frees fmt_ctx_ on failure.
        fmt_ctx_ = nullptr;
        return false;
    }

    if (avformat_find_stream_info(fmt_ctx_, nullptr) < 0) {
        releaseContexts();
        return false;
    }

    const AVCodec* decoder = nullptr;
    audio_stream_index_ = av_find_best_stream(fmt_ctx_, AVMEDIA_TYPE_AUDIO, -1, -1, &decoder, 0);
    if (audio_stream_index_ < 0 || decoder == nullptr) {
        releaseContexts();
        return false;
    }

    const AVStream* stream = fmt_ctx_->streams[audio_stream_index_];
    codec_ctx_ = avcodec_alloc_context3(decoder);
    if (codec_ctx_ == nullptr) {
        releaseContexts();
        return false;
    }
    if (avcodec_parameters_to_context(codec_ctx_, stream->codecpar) < 0) {
        releaseContexts();
        return false;
    }
    codec_ctx_->pkt_timebase = stream->time_base;

    if (avcodec_open2(codec_ctx_, decoder, nullptr) < 0) {
        releaseContexts();
        return false;
    }

    const uint32_t srcRate = codec_ctx_->sample_rate > 0
        ? static_cast<uint32_t>(codec_ctx_->sample_rate)
        : 48000u;
    source_sample_rate_.store(srcRate, std::memory_order_release);
    source_bits_per_sample_.store(detectBitsPerSample(codec_ctx_), std::memory_order_release);

    if (!initResampler(output_sample_rate_.load(std::memory_order_acquire))) {
        releaseContexts();
        return false;
    }

    targets_.ring->requestFlush();
    if (targets_.durationMs != nullptr) {
        targets_.durationMs->store(extractDurationMs(fmt_ctx_, audio_stream_index_), std::memory_order_release);
    }
    if (targets_.playedFrames != nullptr) {
        targets_.playedFrames->store(0, std::memory_order_release);
    }
    if (targets_.eof != nullptr) {
        targets_.eof->store(false, std::memory_order_release);
    }
    if (targets_.loaded != nullptr) {
        targets_.loaded->store(true, std::memory_order_release);
    }

    running_.store(true, std::memory_order_release);
    thread_ = std::thread(&FfmpegDecoder::decodeLoop, this);
    return true;
}

void FfmpegDecoder::seek(int64_t positionMs) {
    const int64_t clamped = std::max<int64_t>(0, positionMs);
    seek_target_ms_.store(clamped, std::memory_order_relaxed);
    seek_requested_.store(true, std::memory_order_release);
    wake_cv_.notify_all();
}

void FfmpegDecoder::setOutputSampleRate(uint32_t newSampleRate) {
    if (newSampleRate == 0) {
        return;
    }
    pending_sample_rate_.store(newSampleRate, std::memory_order_release);
    wake_cv_.notify_all();
}

void FfmpegDecoder::stop() {
    stop_requested_.store(true, std::memory_order_release);
    wake_cv_.notify_all();
    if (thread_.joinable()) {
        thread_.join();
    }
    running_.store(false, std::memory_order_release);
    releaseContexts();
    if (targets_.loaded != nullptr) {
        targets_.loaded->store(false, std::memory_order_release);
    }
}

bool FfmpegDecoder::initResampler(uint32_t outputSampleRate) {
    if (swr_ctx_ != nullptr) {
        swr_free(&swr_ctx_);
    }
    swr_ctx_ = createResampler(codec_ctx_, outputSampleRate, kOutputChannels);
    return swr_ctx_ != nullptr;
}

void FfmpegDecoder::performSeek(int64_t targetMs) {
    if (fmt_ctx_ == nullptr || codec_ctx_ == nullptr || audio_stream_index_ < 0) {
        return;
    }

    targets_.ring->requestFlush();
    const AVStream* stream = fmt_ctx_->streams[audio_stream_index_];
    const int64_t streamTs = av_rescale_q(targetMs, AVRational{1, 1000}, stream->time_base);

    int rc = av_seek_frame(fmt_ctx_, audio_stream_index_, streamTs, AVSEEK_FLAG_BACKWARD);
    if (rc < 0) {
        const int64_t usTs = targetMs * 1000LL;
        avformat_seek_file(fmt_ctx_, -1, INT64_MIN, usTs, usTs, AVSEEK_FLAG_BACKWARD);
    }

    avcodec_flush_buffers(codec_ctx_);
    initResampler(output_sample_rate_.load(std::memory_order_acquire));

    const uint32_t outSr = output_sample_rate_.load(std::memory_order_acquire);
    if (targets_.playedFrames != nullptr) {
        const int64_t targetFrames = (targetMs * static_cast<int64_t>(outSr)) / 1000LL;
        targets_.playedFrames->store(targetFrames, std::memory_order_release);
    }
    if (targets_.eof != nullptr) {
        targets_.eof->store(false, std::memory_order_release);
    }
    skip_until_ms_ = targetMs;
}

void FfmpegDecoder::decodeLoop() {
    AVPacket* packet = av_packet_alloc();
    AVFrame* frame = av_frame_alloc();
    std::vector<float> resampledBuf;
    resampledBuf.reserve(16384 * kOutputChannels);

    bool inputEof = false;

    auto pushFramesToRing = [&](const float* data, size_t frames) {
        size_t offset = 0;
        while (offset < frames && !stop_requested_.load(std::memory_order_acquire)) {
            if (seek_requested_.load(std::memory_order_acquire) ||
                pending_sample_rate_.load(std::memory_order_acquire) != 0) {
                return;
            }
            const size_t written = targets_.ring->write(data + offset * kOutputChannels, frames - offset);
            offset += written;
            if (offset < frames) {
                std::unique_lock<std::mutex> lock(wake_mutex_);
                wake_cv_.wait_for(lock, std::chrono::milliseconds(3), [this]() {
                    return stop_requested_.load(std::memory_order_acquire) ||
                           seek_requested_.load(std::memory_order_acquire) ||
                           pending_sample_rate_.load(std::memory_order_acquire) != 0 ||
                           targets_.ring->availableWrite() >= 1024;
                });
            }
        }
    };

    auto drainDecodedFrames = [&]() {
        while (!stop_requested_.load(std::memory_order_acquire)) {
            const int recvRc = avcodec_receive_frame(codec_ctx_, frame);
            if (recvRc == AVERROR(EAGAIN)) {
                break;
            }
            if (recvRc == AVERROR_EOF) {
                // Flush resampler delay tail.
                const int delayed = swr_get_out_samples(swr_ctx_, 0);
                if (delayed > 0) {
                    resampledBuf.resize(static_cast<size_t>(delayed) * kOutputChannels);
                    uint8_t* outPlanes[1] = {reinterpret_cast<uint8_t*>(resampledBuf.data())};
                    const int flushed = swr_convert(swr_ctx_, outPlanes, delayed, nullptr, 0);
                    if (flushed > 0) {
                        pushFramesToRing(resampledBuf.data(), static_cast<size_t>(flushed));
                    }
                }
                if (targets_.eof != nullptr) {
                    targets_.eof->store(true, std::memory_order_release);
                }
                break;
            }
            if (recvRc < 0) {
                break;
            }

            const uint32_t outSr = output_sample_rate_.load(std::memory_order_acquire);
            const int maxOutSamples = swr_get_out_samples(swr_ctx_, frame->nb_samples);
            if (maxOutSamples > 0) {
                resampledBuf.resize(static_cast<size_t>(maxOutSamples) * kOutputChannels);
                uint8_t* outPlanes[1] = {reinterpret_cast<uint8_t*>(resampledBuf.data())};
                const int converted = swr_convert(
                    swr_ctx_,
                    outPlanes,
                    maxOutSamples,
                    const_cast<const uint8_t**>(frame->extended_data),
                    frame->nb_samples);

                if (converted > 0) {
                    size_t startFrame = 0;
                    if (skip_until_ms_ >= 0) {
                        const AVStream* stream = fmt_ctx_->streams[audio_stream_index_];
                        const int64_t pts = (frame->best_effort_timestamp != AV_NOPTS_VALUE)
                            ? frame->best_effort_timestamp
                            : frame->pts;
                        if (pts != AV_NOPTS_VALUE) {
                            const int64_t frameStartMs = av_rescale_q(pts, stream->time_base, AVRational{1, 1000});
                            const int64_t frameDurMs = (static_cast<int64_t>(converted) * 1000LL) / static_cast<int64_t>(outSr);
                            if (frameStartMs + frameDurMs <= skip_until_ms_) {
                                startFrame = static_cast<size_t>(converted);
                            } else if (frameStartMs < skip_until_ms_) {
                                const int64_t trimMs = skip_until_ms_ - frameStartMs;
                                startFrame = static_cast<size_t>(
                                    std::min<int64_t>(converted, (trimMs * static_cast<int64_t>(outSr)) / 1000LL));
                                skip_until_ms_ = -1;
                            } else {
                                skip_until_ms_ = -1;
                            }
                        } else {
                            skip_until_ms_ = -1;
                        }
                    }

                    if (startFrame < static_cast<size_t>(converted)) {
                        pushFramesToRing(
                            resampledBuf.data() + startFrame * kOutputChannels,
                            static_cast<size_t>(converted) - startFrame);
                    }
                }
            }
            av_frame_unref(frame);
        }
    };

    while (!stop_requested_.load(std::memory_order_acquire)) {
        const uint32_t newRate = pending_sample_rate_.exchange(0, std::memory_order_acq_rel);
        if (newRate != 0) {
            const uint32_t oldRate = output_sample_rate_.load(std::memory_order_acquire);
            if (newRate != oldRate) {
                output_sample_rate_.store(newRate, std::memory_order_release);
                if (targets_.playedFrames != nullptr && oldRate > 0) {
                    const int64_t oldFrames = targets_.playedFrames->load(std::memory_order_acquire);
                    const int64_t currentMs = (oldFrames * 1000LL) / static_cast<int64_t>(oldRate);
                    initResampler(newRate);
                    performSeek(currentMs);
                    inputEof = false;
                } else {
                    initResampler(newRate);
                }
            }
        }

        if (seek_requested_.exchange(false, std::memory_order_acq_rel)) {
            performSeek(seek_target_ms_.load(std::memory_order_relaxed));
            inputEof = false;
            continue;
        }

        if (inputEof) {
            // Stay alive at EOF so a subsequent seek() can rewind without reopening the stream.
            std::unique_lock<std::mutex> lock(wake_mutex_);
            wake_cv_.wait_for(lock, std::chrono::milliseconds(25), [this]() {
                return stop_requested_.load(std::memory_order_acquire) ||
                       seek_requested_.load(std::memory_order_acquire) ||
                       pending_sample_rate_.load(std::memory_order_acquire) != 0;
            });
            continue;
        }

        // Backpressure: pause packet reads if ring buffer has less than 4096 frames free.
        if (targets_.ring->availableWrite() < 4096) {
            std::unique_lock<std::mutex> lock(wake_mutex_);
            wake_cv_.wait_for(lock, std::chrono::milliseconds(5), [this]() {
                return stop_requested_.load(std::memory_order_acquire) ||
                       seek_requested_.load(std::memory_order_acquire) ||
                       pending_sample_rate_.load(std::memory_order_acquire) != 0 ||
                       targets_.ring->availableWrite() >= 4096;
            });
            continue;
        }

        const int readRc = av_read_frame(fmt_ctx_, packet);
        if (readRc == AVERROR_EOF) {
            avcodec_send_packet(codec_ctx_, nullptr);
            drainDecodedFrames();
            inputEof = true;
            continue;
        }
        if (readRc < 0) {
            if (stop_requested_.load(std::memory_order_acquire)) {
                break;
            }
            // Non-EOF read failure: signal EOF so mixer does not hang indefinitely.
            if (targets_.eof != nullptr) {
                targets_.eof->store(true, std::memory_order_release);
            }
            inputEof = true;
            continue;
        }

        if (packet->stream_index == audio_stream_index_) {
            int sendRc = avcodec_send_packet(codec_ctx_, packet);
            if (sendRc == AVERROR(EAGAIN)) {
                drainDecodedFrames();
                sendRc = avcodec_send_packet(codec_ctx_, packet);
            }
            if (sendRc >= 0) {
                drainDecodedFrames();
            }
        }
        av_packet_unref(packet);
    }

    av_frame_free(&frame);
    av_packet_free(&packet);
    running_.store(false, std::memory_order_release);
}

void FfmpegDecoder::releaseContexts() noexcept {
    if (swr_ctx_ != nullptr) {
        swr_free(&swr_ctx_);
    }
    if (codec_ctx_ != nullptr) {
        avcodec_free_context(&codec_ctx_);
    }
    if (fmt_ctx_ != nullptr) {
        avformat_close_input(&fmt_ctx_);
    }
    audio_stream_index_ = -1;
}

bool FfmpegDecoder::decodeOfflineMono22050(const std::string& uri,
                                           const HttpHeaderList& headers,
                                           int64_t startMs,
                                           int64_t durationMs,
                                           std::vector<float>& outMonoPcm,
                                           std::atomic<bool>* cancelFlag) {
    outMonoPcm.clear();
    if (uri.empty() || durationMs <= 0) {
        return false;
    }

    ensureFfmpegNetworkInit();

    AVFormatContext* fmtCtx = avformat_alloc_context();
    if (fmtCtx == nullptr) {
        return false;
    }
    if (cancelFlag != nullptr) {
        fmtCtx->interrupt_callback.callback = &avioInterruptCallback;
        fmtCtx->interrupt_callback.opaque = cancelFlag;
    }

    AVDictionary* opts = buildFormatOptions(uri, headers);
    const int openRc = avformat_open_input(&fmtCtx, uri.c_str(), nullptr, &opts);
    av_dict_free(&opts);
    if (openRc < 0) {
        return false;
    }

    AVCodecContext* codecCtx = nullptr;
    SwrContext* swrCtx = nullptr;
    AVPacket* packet = nullptr;
    AVFrame* frame = nullptr;

    auto cleanup = [&]() {
        if (frame != nullptr) av_frame_free(&frame);
        if (packet != nullptr) av_packet_free(&packet);
        if (swrCtx != nullptr) swr_free(&swrCtx);
        if (codecCtx != nullptr) avcodec_free_context(&codecCtx);
        if (fmtCtx != nullptr) avformat_close_input(&fmtCtx);
    };

    if (avformat_find_stream_info(fmtCtx, nullptr) < 0) {
        cleanup();
        return false;
    }

    const AVCodec* decoder = nullptr;
    const int streamIdx = av_find_best_stream(fmtCtx, AVMEDIA_TYPE_AUDIO, -1, -1, &decoder, 0);
    if (streamIdx < 0 || decoder == nullptr) {
        cleanup();
        return false;
    }

    const AVStream* stream = fmtCtx->streams[streamIdx];
    codecCtx = avcodec_alloc_context3(decoder);
    if (codecCtx == nullptr ||
        avcodec_parameters_to_context(codecCtx, stream->codecpar) < 0 ||
        avcodec_open2(codecCtx, decoder, nullptr) < 0) {
        cleanup();
        return false;
    }

    swrCtx = createResampler(codecCtx, kBeatNetSampleRate, 1u);
    if (swrCtx == nullptr) {
        cleanup();
        return false;
    }

    const int64_t clampedStartMs = std::max<int64_t>(0, startMs);
    if (clampedStartMs > 0) {
        const int64_t seekTs = av_rescale_q(clampedStartMs, AVRational{1, 1000}, stream->time_base);
        av_seek_frame(fmtCtx, streamIdx, seekTs, AVSEEK_FLAG_BACKWARD);
        avcodec_flush_buffers(codecCtx);
    }

    const size_t targetSamples = static_cast<size_t>(
        (static_cast<uint64_t>(durationMs) * kBeatNetSampleRate + 999ULL) / 1000ULL);
    outMonoPcm.reserve(targetSamples);

    packet = av_packet_alloc();
    frame = av_frame_alloc();
    std::vector<float> tempMono;
    int64_t trimUntilMs = clampedStartMs;

    auto consumeFrames = [&]() {
        while (outMonoPcm.size() < targetSamples) {
            if (cancelFlag != nullptr && cancelFlag->load(std::memory_order_acquire)) {
                return;
            }
            const int rc = avcodec_receive_frame(codecCtx, frame);
            if (rc == AVERROR(EAGAIN) || rc == AVERROR_EOF || rc < 0) {
                break;
            }
            const int maxOut = swr_get_out_samples(swrCtx, frame->nb_samples);
            if (maxOut > 0) {
                tempMono.resize(static_cast<size_t>(maxOut));
                uint8_t* outPlanes[1] = {reinterpret_cast<uint8_t*>(tempMono.data())};
                const int converted = swr_convert(
                    swrCtx,
                    outPlanes,
                    maxOut,
                    const_cast<const uint8_t**>(frame->extended_data),
                    frame->nb_samples);
                if (converted > 0) {
                    size_t skip = 0;
                    if (trimUntilMs > 0) {
                        const int64_t pts = (frame->best_effort_timestamp != AV_NOPTS_VALUE)
                            ? frame->best_effort_timestamp
                            : frame->pts;
                        if (pts != AV_NOPTS_VALUE) {
                            const int64_t frameStartMs = av_rescale_q(pts, stream->time_base, AVRational{1, 1000});
                            const int64_t frameDurMs = (static_cast<int64_t>(converted) * 1000LL) / kBeatNetSampleRate;
                            if (frameStartMs + frameDurMs <= trimUntilMs) {
                                skip = static_cast<size_t>(converted);
                            } else if (frameStartMs < trimUntilMs) {
                                const int64_t deltaMs = trimUntilMs - frameStartMs;
                                skip = static_cast<size_t>(
                                    std::min<int64_t>(converted, (deltaMs * kBeatNetSampleRate) / 1000LL));
                                trimUntilMs = 0;
                            } else {
                                trimUntilMs = 0;
                            }
                        } else {
                            trimUntilMs = 0;
                        }
                    }

                    if (skip < static_cast<size_t>(converted)) {
                        const size_t avail = static_cast<size_t>(converted) - skip;
                        const size_t take = std::min(avail, targetSamples - outMonoPcm.size());
                        outMonoPcm.insert(outMonoPcm.end(), tempMono.data() + skip, tempMono.data() + skip + take);
                    }
                }
            }
            av_frame_unref(frame);
        }
    };

    while (outMonoPcm.size() < targetSamples) {
        if (cancelFlag != nullptr && cancelFlag->load(std::memory_order_acquire)) {
            cleanup();
            outMonoPcm.clear();
            return false;
        }
        const int rc = av_read_frame(fmtCtx, packet);
        if (rc == AVERROR_EOF) {
            avcodec_send_packet(codecCtx, nullptr);
            consumeFrames();
            break;
        }
        if (rc < 0) {
            break;
        }
        if (packet->stream_index == streamIdx) {
            int sendRc = avcodec_send_packet(codecCtx, packet);
            if (sendRc == AVERROR(EAGAIN)) {
                consumeFrames();
                sendRc = avcodec_send_packet(codecCtx, packet);
            }
            if (sendRc >= 0) {
                consumeFrames();
            }
        }
        av_packet_unref(packet);
    }

    if (outMonoPcm.size() < targetSamples) {
        const int delayed = swr_get_out_samples(swrCtx, 0);
        if (delayed > 0) {
            tempMono.resize(static_cast<size_t>(delayed));
            uint8_t* outPlanes[1] = {reinterpret_cast<uint8_t*>(tempMono.data())};
            const int flushed = swr_convert(swrCtx, outPlanes, delayed, nullptr, 0);
            if (flushed > 0) {
                const size_t take = std::min<size_t>(static_cast<size_t>(flushed), targetSamples - outMonoPcm.size());
                outMonoPcm.insert(outMonoPcm.end(), tempMono.data(), tempMono.data() + take);
            }
        }
    }

    cleanup();
    return !outMonoPcm.empty();
}

}  // namespace melux::audio
