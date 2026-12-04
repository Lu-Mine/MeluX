/*
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from Glasmio NativeGlassRefraction.kt, Lens.kt, Vibrancy.kt & NavigationShadowLift.kt (main@64b2d00).
 * Pure SkSL optical refraction, 7-band spectral chromatic aberration, vibrancy, and shadow lift.
 */

package io.github.lumine.melux.glasmio.render

const val NativeGlassRefractionFunctions = """
float nativeGlassDisplacement(float signedDistance, float inverseHeight, float signedAmount) {
    float u = clamp(-signedDistance * inverseHeight, 0.0, 1.0);
    return signedAmount * (1.0 - clamp(sqrt(u * (2.0 - u)), 0.0, 1.0));
}
float2 nativeGlassDisplacementNormal(float2 gradient, float4 displacementMatrix) {
    return float2(dot(gradient, displacementMatrix.xy), dot(gradient, displacementMatrix.zw));
}
float nativeGlassRefractionWeight(float signedDistance, float threshold0, float threshold1, float opacity) {
    float width = threshold1 - threshold0;
    float progress = width != 0.0 ? clamp((signedDistance - threshold0) / width, 0.0, 1.0)
        : step(threshold1, signedDistance);
    return opacity * progress;
}
float2 nativeGlassAberrationNormal(float2 gradient, float4 matrix, float2 direction) {
    return float2(
        dot(float2(dot(matrix.zw, direction), direction.x * matrix.w - direction.y * matrix.z), gradient),
        dot(float2(dot(matrix.xy, direction), direction.x * matrix.y - direction.y * matrix.x), gradient)
    );
}
"""

const val NativeGlassSpectralFunctions = """
float3 nativeGlassStraightColor(half4 color) {
    float3 rgb = float3(color.rgb);
    rgb = float3(abs(rgb.r) < 0.000001 ? 0.0 : rgb.r,
        abs(rgb.g) < 0.000001 ? 0.0 : rgb.g, abs(rgb.b) < 0.000001 ? 0.0 : rgb.b);
    return rgb / max(float(color.a), 0.000001);
}
half4 nativeGlassAberrate(float2 coordinate, float2 delta, float radius) {
    half4 red = nativeGlassSample(coordinate + delta, radius);
    half4 orange = nativeGlassSample(coordinate + delta * (2.0 / 3.0), radius);
    half4 yellow = nativeGlassSample(coordinate + delta * (1.0 / 3.0), radius);
    half4 green = nativeGlassSample(coordinate, radius);
    half4 cyan = nativeGlassSample(coordinate - delta * (1.0 / 3.0), radius);
    half4 blue = nativeGlassSample(coordinate - delta * (2.0 / 3.0), radius);
    half4 purple = nativeGlassSample(coordinate - delta, radius);
    float3 r = nativeGlassStraightColor(red);
    float3 o = nativeGlassStraightColor(orange);
    float3 y = nativeGlassStraightColor(yellow);
    float3 g = nativeGlassStraightColor(green);
    float3 c = nativeGlassStraightColor(cyan);
    float3 b = nativeGlassStraightColor(blue);
    float3 p = nativeGlassStraightColor(purple);
    float3 result = float3(
        (r.r + o.r * (2.0 / 3.0) + y.r * (1.0 / 3.0)) * 0.5,
        (o.g * (1.0 / 3.0) + y.g * (2.0 / 3.0) + g.g + c.g * (2.0 / 3.0) + b.g * (1.0 / 3.0)) / 3.0,
        (c.b * (1.0 / 3.0) + b.b * (2.0 / 3.0) + p.b) * 0.5);
    float alpha = float(red.a + orange.a + yellow.a + green.a + cyan.a + blue.a + purple.a) / 7.0;
    return half4(result.r * alpha, result.g * alpha, result.b * alpha, alpha);
}
"""

const val CustomGlassChromaticFunctions = """
float2 customGlassChromaticVector(float2 displacement, float2 point, float2 halfExtent) {
    float crossTerm = clamp(point.x * point.y / max(halfExtent.x * halfExtent.y, 0.0001), -1.0, 1.0);
    return displacement * crossTerm;
}
"""

const val GlassRefractionShader = GlassSdfShader + NativeGlassRefractionFunctions + """
uniform shader content;
uniform float capturePadding;
uniform float height;
uniform float amount;
uniform float outerHeight;
uniform float outerAmount;
uniform float refractionOpacity;
uniform float refractionEdgeWidth;
uniform float depthEffect;
uniform float chromatic;
half4 nativeGlassSample(float2 coordinate, float radius) { return content.eval(coordinate); }
""" + NativeGlassSpectralFunctions + CustomGlassChromaticFunctions + """
half4 main(float2 coordinate) {
    float2 p = coordinate - capturePadding;
    float3 field = glassField(p, depthEffect * 0.5);
    float sd = field.x;
    if (sd > 0.0 || -sd >= max(height, outerHeight)) return content.eval(coordinate);
    float innerDistance = nativeGlassDisplacement(sd, 1.0 / max(height, 0.001), -amount);
    float2 displacement = field.yz * innerDistance;
    half4 result = nativeGlassSample(coordinate + displacement, 0.0);
    if (chromatic > 0.5) {
        result = nativeGlassAberrate(coordinate + displacement,
            customGlassChromaticVector(displacement, p - size * 0.5, size * 0.5), 0.0);
    }
    if (outerHeight > 0.0 && outerAmount != 0.0 && refractionOpacity > 0.0) {
        float outerDistance = nativeGlassDisplacement(sd, 1.0 / outerHeight, outerAmount);
        half4 outer = nativeGlassSample(coordinate + field.yz * outerDistance, 0.0);
        float weight = nativeGlassRefractionWeight(sd, -refractionEdgeWidth, 0.0, refractionOpacity);
        result = mix(result, outer, half(weight));
    }
    return result;
}
"""

const val VibrancyShader = """
uniform shader content;
uniform float saturation;
half4 main(float2 p) {
    half4 c = content.eval(p);
    if (c.a <= 0.0001) return c;
    float3 rgb = float3(c.rgb / c.a);
    float y = dot(rgb, float3(0.2126, 0.7152, 0.0722));
    return half4(half3(clamp(y + saturation * (rgb - y), 0.0, 1.0)) * c.a, c.a);
}
"""

/**
 * SkSL adaptation of Glasmio's NavigationShadowLiftShader:
 * replaces AGSL toLinearSrgb/fromLinearSrgb with pure SkSL glassToLinearSrgb/glassFromLinearSrgb.
 */
const val NavigationShadowLiftShader = GlassColorSpaceShaderFunctions + """
uniform shader content;
uniform float suppression;

half4 main(float2 coord) {
    half4 sampled = content.eval(coord);
    float alpha = float(sampled.a);
    if (alpha <= 0.0) {
        return half4(0.0);
    }
    float3 linear = glassToLinearSrgb(float3(sampled.rgb) / alpha);
    float luminance = dot(linear, float3(0.2126, 0.7152, 0.0722));
    const float shadowLimit = 0.18;
    if (luminance >= shadowLimit) {
        return sampled;
    }
    float lift = 0.08 * (1.0 - smoothstep(0.0, shadowLimit, luminance));
    float3 lifted = glassFromLinearSrgb(min(linear + float3(lift), float3(1.0)));
    return half4(mix(lifted * alpha, float3(sampled.rgb), suppression), alpha);
}
"""
