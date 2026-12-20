#pragma once

// BeatNet C++ inference & 22.05 kHz feature extraction for Windows x64 (MSVC / Clang-CL).
//
// Attribution & License Notices:
// - BeatNet model weights (`beatnet_weights.bin`) are converted from Mojtaba Heydari's
//   BeatNet `model_1_weights.pt` (https://github.com/mjhydri/BeatNet), licensed under
//   Creative Commons Attribution 4.0 International (CC BY 4.0).
// - Conv1D + 2-layer LSTM inference architecture and 136-band log-magnitude/diff feature
//   pipeline are ported from upstream MeiloX (`beatnet_native.cpp` & `BeatNetAutoMixAnalyzer.kt`,
//   GPLv3 / Mei Apache License 2.0).

#include <cstddef>
#include <string>
#include <vector>

namespace beatnet {

inline constexpr int kSampleRate = 22050;
inline constexpr int kWindowSeconds = 32;
inline constexpr int kWindowSamples = kSampleRate * kWindowSeconds;  // 705,600 samples
inline constexpr int kFrames = 1600;
inline constexpr int kFeatures = 272;
inline constexpr int kOutputs = 2;  // [beatProbability, downbeatProbability] per frame
inline constexpr size_t kExpectedWeightFloats = 402325;
inline constexpr size_t kExpectedWeightBytes = kExpectedWeightFloats * sizeof(float);  // 1,609,300 bytes

// Extracts 1600 x 272 BeatNet features (136 log-spaced spectral bands + 136 positive 1st diffs)
// from 22,050 Hz mono float32 PCM. Short inputs (< 705,600 samples) are zero-padded cleanly.
bool ExtractFeatures(const float* monoPcm22050, int sampleCount, float* outFeatures);

// Runs Conv1D + MaxPool + Dense + 2-layer LSTM + Softmax inference using explicit weight buffer.
bool PredictWithWeights(const float* features,
                        float* activations,
                        const float* weightFloats,
                        size_t weightFloatCount);

// Runs inference using embedded weights (when built with MELUX_EMBED_BEATNET_WEIGHTS=ON).
bool Predict(const float* features, float* activations);

// Loads and validates beatnet_weights.bin from a UTF-8 filesystem path.
bool LoadWeightsFromFile(const std::string& weightsPath, std::vector<float>& outWeights);

// Full end-to-end analysis: 22.05 kHz mono PCM -> features -> 1600 x 2 activations.
// If weightsPath is non-empty, loads (and caches) weights from that UTF-8 path;
// otherwise falls back to embedded weights when compiled with MELUX_EMBED_BEATNET_WEIGHTS=ON.
bool AnalyzePcm22050(const std::string& weightsPath,
                     const float* monoPcm22050,
                     int sampleCount,
                     float* outActivations);

}  // namespace beatnet
