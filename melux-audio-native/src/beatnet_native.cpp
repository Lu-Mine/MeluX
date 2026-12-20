// BeatNet C++ inference & 22.05 kHz feature extraction for Windows x64 (MSVC / Clang-CL).
//
// BeatNet model by Mojtaba Heydari (https://github.com/mjhydri/BeatNet, CC BY 4.0).
// Native Conv1D + 2-layer LSTM inference & feature pipeline ported from upstream MeiloX
// (`beatnet_native.cpp` and `BeatNetAutoMixAnalyzer.kt`, GPLv3 / Apache-2.0).

#include "beatnet_native.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <limits>
#include <mutex>
#include <numbers>
#include <unordered_map>
#include <vector>

#if defined(MELUX_EMBED_BEATNET_WEIGHTS) && MELUX_EMBED_BEATNET_WEIGHTS
extern "C" {
extern const unsigned char melux_beatnet_weights_data[];
extern const size_t melux_beatnet_weights_size;
}
#endif

namespace beatnet {
namespace {

constexpr int kConvChannels = 2;
constexpr int kConvWidth = 263;
constexpr int kPooledWidth = 131;
constexpr int kProjection = 150;
constexpr int kClasses = 3;

constexpr int kFrameSize = 1411;
constexpr int kHopSize = 441;
constexpr int kFftSize = 2048;
constexpr int kFftBinCount = kFftSize / 2;
constexpr int kBandCount = kFeatures / 2;  // 136

struct Weights {
    const float* conv_w;
    const float* conv_b;
    const float* projection_w;
    const float* projection_b;
    const float* lstm0_w;
    const float* lstm0_r;
    const float* lstm0_b;
    const float* lstm1_w;
    const float* lstm1_r;
    const float* lstm1_b;
    const float* output_w;
    const float* output_b;
};

Weights MapWeights(const float* base) noexcept {
    const float* cursor = base;
    auto take = [&cursor](size_t count) noexcept {
        const float* result = cursor;
        cursor += count;
        return result;
    };
    return {
        take(20),
        take(2),
        take(150 * 262),
        take(150),
        take(600 * 150),
        take(600 * 150),
        take(1200),
        take(600 * 150),
        take(600 * 150),
        take(1200),
        take(150 * 3),
        take(3),
    };
}

inline float Sigmoid(float value) noexcept {
    return 1.0f / (1.0f + std::exp(-value));
}

void Dense(const float* input,
           const float* weights,
           const float* bias,
           int rows,
           int columns,
           float* output) noexcept {
    for (int row = 0; row < rows; ++row) {
        const float* weight_row = weights + static_cast<size_t>(row) * static_cast<size_t>(columns);
        float sum = bias[row];
        for (int column = 0; column < columns; ++column) {
            sum += weight_row[column] * input[column];
        }
        output[row] = sum;
    }
}

void LstmLayer(const float* input,
               const float* input_weights,
               const float* recurrent_weights,
               const float* biases,
               float* output) noexcept {
    std::array<float, kProjection> hidden{};
    std::array<float, kProjection> cell{};
    std::array<float, 4 * kProjection> gates{};
    for (int frame = 0; frame < kFrames; ++frame) {
        const float* frame_input = input + static_cast<size_t>(frame) * kProjection;
        for (int gate_row = 0; gate_row < 4 * kProjection; ++gate_row) {
            const float* wx = input_weights + static_cast<size_t>(gate_row) * kProjection;
            const float* rh = recurrent_weights + static_cast<size_t>(gate_row) * kProjection;
            float sum = biases[gate_row] + biases[4 * kProjection + gate_row];
            for (int index = 0; index < kProjection; ++index) {
                sum += wx[index] * frame_input[index] + rh[index] * hidden[index];
            }
            gates[static_cast<size_t>(gate_row)] = sum;
        }
        for (int index = 0; index < kProjection; ++index) {
            const float input_gate = Sigmoid(gates[static_cast<size_t>(index)]);
            const float output_gate = Sigmoid(gates[static_cast<size_t>(kProjection + index)]);
            const float forget_gate = Sigmoid(gates[static_cast<size_t>(2 * kProjection + index)]);
            const float cell_gate = std::tanh(gates[static_cast<size_t>(3 * kProjection + index)]);
            cell[static_cast<size_t>(index)] =
                forget_gate * cell[static_cast<size_t>(index)] + input_gate * cell_gate;
            hidden[static_cast<size_t>(index)] =
                output_gate * std::tanh(cell[static_cast<size_t>(index)]);
            output[static_cast<size_t>(frame) * kProjection + static_cast<size_t>(index)] =
                hidden[static_cast<size_t>(index)];
        }
    }
}

struct WeightedBin {
    int index;
    float weight;
};

struct FeatureTables {
    std::array<float, kFrameSize> hannWindow{};
    std::vector<std::vector<WeightedBin>> filterBank;

    FeatureTables() {
        for (int i = 0; i < kFrameSize; ++i) {
            hannWindow[static_cast<size_t>(i)] = static_cast<float>(
                0.5 - 0.5 * std::cos(2.0 * std::numbers::pi * static_cast<double>(i) / static_cast<double>(kFrameSize)));
        }

        constexpr int kOriginalBinCount = 705;
        const double originalSpacing = static_cast<double>(kSampleRate) / static_cast<double>(kOriginalBinCount * 2);
        const int left = static_cast<int>(std::floor(std::log2(30.0 / 440.0) * 24.0));
        const int right = static_cast<int>(std::ceil(std::log2(17000.0 / 440.0) * 24.0));

        std::vector<int> originalBins;
        originalBins.reserve(140);
        for (int exponent = left; exponent < right; ++exponent) {
            const double frequency = 440.0 * std::pow(2.0, static_cast<double>(exponent) / 24.0);
            if (frequency < 30.0 || frequency > 17000.0) {
                continue;
            }
            const int rounded = static_cast<int>(std::floor(frequency / originalSpacing + 0.5));
            const int bin = std::clamp(rounded, 1, kOriginalBinCount - 1);
            if (originalBins.empty() || originalBins.back() != bin) {
                originalBins.push_back(bin);
            }
        }

        const double fftSpacing = static_cast<double>(kSampleRate) / static_cast<double>(kFftSize);
        if (originalBins.size() >= 3) {
            filterBank.resize(originalBins.size() - 2);
            for (size_t i = 0; i + 2 < originalBins.size(); ++i) {
                const int start = static_cast<int>(std::floor(originalBins[i] * originalSpacing / fftSpacing + 0.5));
                const int center = static_cast<int>(std::floor(originalBins[i + 1] * originalSpacing / fftSpacing + 0.5));
                const int stop = static_cast<int>(std::floor(originalBins[i + 2] * originalSpacing / fftSpacing + 0.5));

                std::vector<WeightedBin> raw;
                double weightSum = 0.0;
                const int limit = std::min(stop, kFftBinCount);
                for (int bin = start; bin < limit; ++bin) {
                    const float weight = (bin < center)
                        ? static_cast<float>(bin - start) / static_cast<float>(std::max(center - start, 1))
                        : static_cast<float>(stop - bin) / static_cast<float>(std::max(stop - center, 1));
                    if (weight > 0.0f && bin >= 0) {
                        raw.push_back({bin, weight});
                        weightSum += static_cast<double>(weight);
                    }
                }
                const float norm = static_cast<float>(
                    std::max(weightSum, static_cast<double>(std::numeric_limits<float>::min())));
                for (auto& wb : raw) {
                    wb.weight /= norm;
                }
                filterBank[i] = std::move(raw);
            }
        }
    }
};

const FeatureTables& GetFeatureTables() {
    static const FeatureTables kTables;
    return kTables;
}

void Radix2Fft(std::array<double, kFftSize>& real, std::array<double, kFftSize>& imag) noexcept {
    int j = 0;
    for (int i = 1; i < kFftSize; ++i) {
        int bit = kFftSize >> 1;
        while ((j & bit) != 0) {
            j ^= bit;
            bit >>= 1;
        }
        j ^= bit;
        if (i < j) {
            std::swap(real[static_cast<size_t>(i)], real[static_cast<size_t>(j)]);
            std::swap(imag[static_cast<size_t>(i)], imag[static_cast<size_t>(j)]);
        }
    }

    for (int length = 2; length <= kFftSize; length <<= 1) {
        const double angle = -2.0 * std::numbers::pi / static_cast<double>(length);
        const double wLenRe = std::cos(angle);
        const double wLenIm = std::sin(angle);
        const int half = length >> 1;
        for (int start = 0; start < kFftSize; start += length) {
            double wr = 1.0;
            double wi = 0.0;
            for (int offset = 0; offset < half; ++offset) {
                const size_t even = static_cast<size_t>(start + offset);
                const size_t odd = even + static_cast<size_t>(half);
                const double oddRe = real[odd] * wr - imag[odd] * wi;
                const double oddIm = real[odd] * wi + imag[odd] * wr;
                real[odd] = real[even] - oddRe;
                imag[odd] = imag[even] - oddIm;
                real[even] += oddRe;
                imag[even] += oddIm;
                const double nextWr = wr * wLenRe - wi * wLenIm;
                wi = wr * wLenIm + wi * wLenRe;
                wr = nextWr;
            }
        }
    }
}

std::filesystem::path utf8ToPath(const std::string& utf8) {
    std::u8string u8;
    u8.resize(utf8.size());
    std::memcpy(u8.data(), utf8.data(), utf8.size());
    return std::filesystem::path(u8);
}

bool GetCachedFileWeights(const std::string& weightsPath, std::vector<float>& outCopy) {
    static std::mutex s_cacheMutex;
    static std::unordered_map<std::string, std::vector<float>> s_cache;

    {
        std::lock_guard<std::mutex> lock(s_cacheMutex);
        auto it = s_cache.find(weightsPath);
        if (it != s_cache.end()) {
            outCopy = it->second;
            return true;
        }
    }

    std::vector<float> loaded;
    if (!LoadWeightsFromFile(weightsPath, loaded)) {
        return false;
    }

    {
        std::lock_guard<std::mutex> lock(s_cacheMutex);
        s_cache[weightsPath] = loaded;
    }
    outCopy = std::move(loaded);
    return true;
}

}  // namespace

bool ExtractFeatures(const float* monoPcm22050, int sampleCount, float* outFeatures) {
    if (monoPcm22050 == nullptr || outFeatures == nullptr || sampleCount <= 0) {
        return false;
    }

    const FeatureTables& tables = GetFeatureTables();
    if (tables.filterBank.size() != static_cast<size_t>(kBandCount)) {
        return false;
    }

    const int usableSamples = std::min(sampleCount, kWindowSamples);
    std::array<float, kBandCount> previousBands{};
    std::array<double, kFftSize> real{};
    std::array<double, kFftSize> imag{};
    std::array<double, kFftBinCount> magnitudes{};

    for (int frameIndex = 0; frameIndex < kFrames; ++frameIndex) {
        real.fill(0.0);
        imag.fill(0.0);
        const int start = frameIndex * kHopSize - kFrameSize / 2;
        for (int wIdx = 0; wIdx < kFrameSize; ++wIdx) {
            const int sampleIdx = start + wIdx;
            if (sampleIdx >= 0 && sampleIdx < usableSamples) {
                const float s = monoPcm22050[sampleIdx];
                const float clean = std::isfinite(s) ? s : 0.0f;
                real[static_cast<size_t>(wIdx)] =
                    static_cast<double>(clean * tables.hannWindow[static_cast<size_t>(wIdx)]);
            }
        }

        Radix2Fft(real, imag);

        for (int bin = 0; bin < kFftBinCount; ++bin) {
            const size_t idx = static_cast<size_t>(bin);
            magnitudes[idx] = std::sqrt(real[idx] * real[idx] + imag[idx] * imag[idx]) * 0.5;
        }

        const size_t frameOffset = static_cast<size_t>(frameIndex) * static_cast<size_t>(kFeatures);
        for (int bandIndex = 0; bandIndex < kBandCount; ++bandIndex) {
            double magnitude = 0.0;
            for (const auto& wb : tables.filterBank[static_cast<size_t>(bandIndex)]) {
                magnitude += magnitudes[static_cast<size_t>(wb.index)] * static_cast<double>(wb.weight);
            }
            const float logarithmic = static_cast<float>(std::log10(magnitude + 1.0));
            outFeatures[frameOffset + static_cast<size_t>(bandIndex)] = logarithmic;
            outFeatures[frameOffset + static_cast<size_t>(kBandCount + bandIndex)] =
                std::max(logarithmic - previousBands[static_cast<size_t>(bandIndex)], 0.0f);
            previousBands[static_cast<size_t>(bandIndex)] = logarithmic;
        }
    }

    return true;
}

bool PredictWithWeights(const float* features,
                        float* activations,
                        const float* weightFloats,
                        size_t weightFloatCount) {
    if (features == nullptr || activations == nullptr || weightFloats == nullptr ||
        weightFloatCount < kExpectedWeightFloats) {
        return false;
    }

    const Weights weights = MapWeights(weightFloats);
    std::vector<float> projected(static_cast<size_t>(kFrames) * kProjection);
    std::array<float, kConvChannels * kConvWidth> convolution{};
    std::array<float, kConvChannels * kPooledWidth> pooled{};

    for (int frame = 0; frame < kFrames; ++frame) {
        const float* feature = features + static_cast<size_t>(frame) * kFeatures;
        for (int channel = 0; channel < kConvChannels; ++channel) {
            for (int position = 0; position < kConvWidth; ++position) {
                float sum = weights.conv_b[channel];
                for (int kernel = 0; kernel < 10; ++kernel) {
                    sum += weights.conv_w[channel * 10 + kernel] * feature[position + kernel];
                }
                convolution[static_cast<size_t>(channel * kConvWidth + position)] = std::max(0.0f, sum);
            }
            for (int position = 0; position < kPooledWidth; ++position) {
                pooled[static_cast<size_t>(channel * kPooledWidth + position)] = std::max(
                    convolution[static_cast<size_t>(channel * kConvWidth + position * 2)],
                    convolution[static_cast<size_t>(channel * kConvWidth + position * 2 + 1)]);
            }
        }
        Dense(pooled.data(),
              weights.projection_w,
              weights.projection_b,
              kProjection,
              2 * kPooledWidth,
              projected.data() + static_cast<size_t>(frame) * kProjection);
    }

    std::vector<float> layer0(static_cast<size_t>(kFrames) * kProjection);
    std::vector<float> layer1(static_cast<size_t>(kFrames) * kProjection);
    LstmLayer(projected.data(), weights.lstm0_w, weights.lstm0_r, weights.lstm0_b, layer0.data());
    LstmLayer(layer0.data(), weights.lstm1_w, weights.lstm1_r, weights.lstm1_b, layer1.data());

    for (int frame = 0; frame < kFrames; ++frame) {
        std::array<float, kClasses> logits{};
        for (int output = 0; output < kClasses; ++output) {
            float sum = weights.output_b[output];
            for (int index = 0; index < kProjection; ++index) {
                sum += layer1[static_cast<size_t>(frame) * kProjection + static_cast<size_t>(index)] *
                       weights.output_w[index * kClasses + output];
            }
            logits[static_cast<size_t>(output)] = sum;
        }
        const float maximum = *std::max_element(logits.begin(), logits.end());
        float denominator = 0.0f;
        for (float& value : logits) {
            value = std::exp(value - maximum);
            denominator += value;
        }
        activations[static_cast<size_t>(frame) * kOutputs] = logits[0] / denominator;
        activations[static_cast<size_t>(frame) * kOutputs + 1] = logits[1] / denominator;
    }

    return true;
}

bool Predict(const float* features, float* activations) {
#if defined(MELUX_EMBED_BEATNET_WEIGHTS) && MELUX_EMBED_BEATNET_WEIGHTS
    if (melux_beatnet_weights_size < kExpectedWeightBytes) {
        return false;
    }
    return PredictWithWeights(
        features,
        activations,
        reinterpret_cast<const float*>(melux_beatnet_weights_data),
        melux_beatnet_weights_size / sizeof(float));
#else
    (void)features;
    (void)activations;
    return false;
#endif
}

bool LoadWeightsFromFile(const std::string& weightsPath, std::vector<float>& outWeights) {
    outWeights.clear();
    if (weightsPath.empty()) {
        return false;
    }
    std::ifstream file(utf8ToPath(weightsPath), std::ios::binary | std::ios::ate);
    if (!file.is_open()) {
        return false;
    }
    const std::streamoff fileSize = file.tellg();
    if (fileSize != static_cast<std::streamoff>(kExpectedWeightBytes)) {
        return false;
    }
    file.seekg(0, std::ios::beg);
    outWeights.resize(kExpectedWeightFloats);
    if (!file.read(reinterpret_cast<char*>(outWeights.data()), static_cast<std::streamsize>(kExpectedWeightBytes))) {
        outWeights.clear();
        return false;
    }
    return true;
}

bool AnalyzePcm22050(const std::string& weightsPath,
                     const float* monoPcm22050,
                     int sampleCount,
                     float* outActivations) {
    if (monoPcm22050 == nullptr || outActivations == nullptr || sampleCount <= 0) {
        return false;
    }

    std::vector<float> features(static_cast<size_t>(kFrames) * static_cast<size_t>(kFeatures));
    if (!ExtractFeatures(monoPcm22050, sampleCount, features.data())) {
        return false;
    }

    if (!weightsPath.empty()) {
        std::vector<float> weights;
        if (!GetCachedFileWeights(weightsPath, weights)) {
            return false;
        }
        return PredictWithWeights(features.data(), outActivations, weights.data(), weights.size());
    }

    return Predict(features.data(), outActivations);
}

}  // namespace beatnet
