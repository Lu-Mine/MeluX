/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio GlassColorSpace.kt (main@64b2d00).
 * Replaces Android AGSL-only toLinearSrgb/fromLinearSrgb built-ins with pure SkSL IEC 61966-2-1 functions.
 */

package io.github.lumine.melux.glasmio.render

/**
 * Pure SkSL color-space transfer helpers (IEC 61966-2-1 extended sRGB).
 * Compatible with Skia SkSL on Windows D3D12/OpenGL without Android AGSL built-ins.
 */
const val GlassColorSpaceShaderFunctions = """
float glassExtendedSrgbEncodeChannel(float value) {
    float magnitude = abs(value);
    float encoded = magnitude <= 0.0031308
        ? 12.92 * magnitude
        : 1.055 * pow(magnitude, 1.0 / 2.4) - 0.055;
    return sign(value) * encoded;
}
float glassExtendedSrgbDecodeChannel(float value) {
    float magnitude = abs(value);
    float decoded = magnitude <= 0.04045
        ? magnitude / 12.92
        : pow((magnitude + 0.055) / 1.055, 2.4);
    return sign(value) * decoded;
}
float3 glassToLinearSrgb(float3 value) {
    return float3(
        glassExtendedSrgbDecodeChannel(value.r),
        glassExtendedSrgbDecodeChannel(value.g),
        glassExtendedSrgbDecodeChannel(value.b)
    );
}
float3 glassFromLinearSrgb(float3 value) {
    return float3(
        glassExtendedSrgbEncodeChannel(value.r),
        glassExtendedSrgbEncodeChannel(value.g),
        glassExtendedSrgbEncodeChannel(value.b)
    );
}
float3 glassWorkingToNativeGamma(float3 straightWorkingRgb) {
    return straightWorkingRgb;
}
float3 glassNativeGammaToWorking(float3 straightNativeRgb) {
    return straightNativeRgb;
}
float4 glassWorkingToNativeGammaPremul(float4 value) {
    return value;
}
float4 glassNativeGammaToWorkingPremul(float4 value) {
    return value;
}
"""
