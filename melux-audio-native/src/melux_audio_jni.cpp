#ifndef NOMINMAX
#define NOMINMAX
#endif
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif

#include "audio_engine.hpp"
#include "beatnet_native.h"

#include <jni.h>

#ifdef _WIN32
#include <windows.h>
#endif

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

namespace {

using melux::audio::AudioEngine;
using melux::audio::HttpHeaderList;
using melux::audio::TelemetrySnapshot;

// Converts a JNI jstring to standard UTF-8 (handling full Unicode/CJK Windows paths cleanly
// instead of JVM Modified UTF-8).
std::string jstringToUtf8(JNIEnv* env, jstring jstr) {
    if (env == nullptr || jstr == nullptr) {
        return {};
    }
#ifdef _WIN32
    const jchar* chars = env->GetStringChars(jstr, nullptr);
    const jsize length = env->GetStringLength(jstr);
    if (chars == nullptr || length <= 0) {
        if (chars != nullptr) {
            env->ReleaseStringChars(jstr, chars);
        }
        return {};
    }
    const int needed = WideCharToMultiByte(
        CP_UTF8, 0, reinterpret_cast<const wchar_t*>(chars), static_cast<int>(length),
        nullptr, 0, nullptr, nullptr);
    std::string result;
    if (needed > 0) {
        result.resize(static_cast<size_t>(needed));
        WideCharToMultiByte(
            CP_UTF8, 0, reinterpret_cast<const wchar_t*>(chars), static_cast<int>(length),
            result.data(), needed, nullptr, nullptr);
    }
    env->ReleaseStringChars(jstr, chars);
    return result;
#else
    const char* utf = env->GetStringUTFChars(jstr, nullptr);
    if (utf == nullptr) {
        return {};
    }
    std::string result(utf);
    env->ReleaseStringUTFChars(jstr, utf);
    return result;
#endif
}

jstring utf8ToJstring(JNIEnv* env, const std::string& utf8) {
    if (env == nullptr) {
        return nullptr;
    }
#ifdef _WIN32
    if (utf8.empty()) {
        return env->NewString(nullptr, 0);
    }
    const int needed = MultiByteToWideChar(
        CP_UTF8, 0, utf8.data(), static_cast<int>(utf8.size()), nullptr, 0);
    if (needed <= 0) {
        return env->NewString(nullptr, 0);
    }
    std::vector<jchar> wide(static_cast<size_t>(needed));
    MultiByteToWideChar(
        CP_UTF8, 0, utf8.data(), static_cast<int>(utf8.size()),
        reinterpret_cast<wchar_t*>(wide.data()), needed);
    return env->NewString(wide.data(), static_cast<jsize>(needed));
#else
    return env->NewStringUTF(utf8.c_str());
#endif
}

AudioEngine* toEngine(jlong handle) noexcept {
    return handle == 0 ? nullptr : reinterpret_cast<AudioEngine*>(static_cast<uintptr_t>(handle));
}

template <typename T>
void writeLE(uint8_t* base, size_t offset, T value) noexcept {
    std::memcpy(base + offset, &value, sizeof(T));
}

}  // namespace

extern "C" {

// Kotlin: external fun nativeCreate(): Long
JNIEXPORT jlong JNICALL
Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_nativeCreate(
    JNIEnv* /*env*/, jobject /*thiz*/) {
    auto* engine = new AudioEngine();
    return static_cast<jlong>(reinterpret_cast<uintptr_t>(engine));
}

// Kotlin: external fun nativeDestroy(handle: Long)
JNIEXPORT void JNICALL
Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_nativeDestroy(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    AudioEngine* engine = toEngine(handle);
    if (engine != nullptr) {
        delete engine;
    }
}

// Kotlin: external fun nativeLoadDeck(handle: Long, deckId: Int, uri: String, headersFlat: Array<String>): Boolean
JNIEXPORT jboolean JNICALL
Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_nativeLoadDeck(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jint deckId, jstring uri, jobjectArray headersFlat) {
    AudioEngine* engine = toEngine(handle);
    if (engine == nullptr || uri == nullptr) {
        return JNI_FALSE;
    }

    const std::string uriUtf8 = jstringToUtf8(env, uri);
    HttpHeaderList headers;
    if (headersFlat != nullptr) {
        const jsize len = env->GetArrayLength(headersFlat);
        headers.reserve(static_cast<size_t>(len / 2));
        for (jsize i = 0; i + 1 < len; i += 2) {
            auto* jKey = static_cast<jstring>(env->GetObjectArrayElement(headersFlat, i));
            auto* jVal = static_cast<jstring>(env->GetObjectArrayElement(headersFlat, i + 1));
            std::string key = jstringToUtf8(env, jKey);
            std::string val = jstringToUtf8(env, jVal);
            if (jKey != nullptr) env->DeleteLocalRef(jKey);
            if (jVal != nullptr) env->DeleteLocalRef(jVal);
            if (!key.empty()) {
                headers.emplace_back(std::move(key), std::move(val));
            }
        }
    }

    return engine->loadDeck(static_cast<int32_t>(deckId), uriUtf8, headers) ? JNI_TRUE : JNI_FALSE;
}

// Kotlin: external fun nativePlay(handle: Long)
JNIEXPORT void JNICALL
Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_nativePlay(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    if (AudioEngine* engine = toEngine(handle)) {
        engine->play();
    }
}

// Kotlin: external fun nativePause(handle: Long)
JNIEXPORT void JNICALL
Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_nativePause(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    if (AudioEngine* engine = toEngine(handle)) {
        engine->pause();
    }
}

// Kotlin: external fun nativeStop(handle: Long)
JNIEXPORT void JNICALL
Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_nativeStop(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    if (AudioEngine* engine = toEngine(handle)) {
        engine->stop();
    }
}

// Kotlin: external fun nativeSeek(handle: Long, positionMs: Long)
JNIEXPORT void JNICALL
Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_nativeSeek(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jlong positionMs) {
    if (AudioEngine* engine = toEngine(handle)) {
        engine->seek(static_cast<int64_t>(positionMs));
    }
}

// Kotlin: external fun nativeSetVolume(handle: Long, volume: Float)
JNIEXPORT void JNICALL
Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_nativeSetVolume(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat volume) {
    if (AudioEngine* engine = toEngine(handle)) {
        engine->setVolume(static_cast<float>(volume));
    }
}

// Kotlin: external fun nativeCrossfadeTo(handle: Long, targetDeckId: Int, durationMs: Int, curveType: Int)
JNIEXPORT void JNICALL
Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_nativeCrossfadeTo(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jint targetDeckId, jint durationMs, jint curveType) {
    if (AudioEngine* engine = toEngine(handle)) {
        engine->crossfadeTo(
            static_cast<int32_t>(targetDeckId),
            static_cast<int32_t>(durationMs),
            static_cast<int32_t>(curveType));
    }
}

// Kotlin: external fun nativeSetEqBands(handle: Long, gainsDb: FloatArray, enabled: Boolean)
JNIEXPORT void JNICALL
Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_nativeSetEqBands(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jfloatArray gainsDb, jboolean enabled) {
    AudioEngine* engine = toEngine(handle);
    if (engine == nullptr) {
        return;
    }
    if (gainsDb == nullptr) {
        engine->setEqBands(nullptr, 0, enabled == JNI_TRUE);
        return;
    }
    const jsize count = env->GetArrayLength(gainsDb);
    jfloat* ptr = env->GetFloatArrayElements(gainsDb, nullptr);
    if (ptr != nullptr) {
        engine->setEqBands(ptr, static_cast<size_t>(std::max<jsize>(0, count)), enabled == JNI_TRUE);
        env->ReleaseFloatArrayElements(gainsDb, ptr, JNI_ABORT);
    }
}

// Kotlin: external fun nativeSetWasapiMode(handle: Long, exclusive: Boolean, deviceId: String?): Boolean
JNIEXPORT jboolean JNICALL
Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_nativeSetWasapiMode(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jboolean exclusive, jstring deviceId) {
    AudioEngine* engine = toEngine(handle);
    if (engine == nullptr) {
        return JNI_FALSE;
    }
    const std::string devIdUtf8 = jstringToUtf8(env, deviceId);
    return engine->setWasapiMode(exclusive == JNI_TRUE, devIdUtf8) ? JNI_TRUE : JNI_FALSE;
}

// Kotlin: external fun nativeListAudioDevices(handle: Long): Array<String>
// Each entry is formatted as "<wasapiEndpointId>\t<friendlyName>\t<1|0>" (isDefault).
JNIEXPORT jobjectArray JNICALL
Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_nativeListAudioDevices(
    JNIEnv* env, jobject /*thiz*/, jlong handle) {
    jclass stringClass = env->FindClass("java/lang/String");
    if (stringClass == nullptr) {
        return nullptr;
    }

    AudioEngine* engine = toEngine(handle);
    if (engine == nullptr) {
        return env->NewObjectArray(0, stringClass, nullptr);
    }

    const auto devices = engine->listAudioDevices();
    jobjectArray result = env->NewObjectArray(static_cast<jsize>(devices.size()), stringClass, nullptr);
    if (result == nullptr) {
        return nullptr;
    }

    for (size_t i = 0; i < devices.size(); ++i) {
        std::string encoded = devices[i].id;
        encoded.push_back('\t');
        encoded.append(devices[i].name);
        encoded.push_back('\t');
        encoded.push_back(devices[i].isDefault ? '1' : '0');
        jstring jEntry = utf8ToJstring(env, encoded);
        env->SetObjectArrayElement(result, static_cast<jsize>(i), jEntry);
        if (jEntry != nullptr) {
            env->DeleteLocalRef(jEntry);
        }
    }
    return result;
}

// Kotlin: external fun nativeReadTelemetry(handle: Long, outBuffer: ByteBuffer)
// Writes 44 bytes (little-endian / native x64 order) into a DirectByteBuffer with zero allocations:
//   [0..7]   int64 positionMs
//   [8..15]  int64 durationMs
//   [16..19] int32 activeDeck (0 = A, 1 = B)
//   [20..23] int32 isPlaying  (0 = false, 1 = true)
//   [24..27] float bass       (30..300 Hz mean-squared energy)
//   [28..31] float mid        (300..3500 Hz mean-squared energy)
//   [32..35] float treble     (>3500 Hz mean-squared energy)
//   [36..39] float peakL      (left channel peak amplitude)
//   [40..43] float peakR      (right channel peak amplitude)
JNIEXPORT void JNICALL
Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_nativeReadTelemetry(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jobject outBuffer) {
    if (env == nullptr || outBuffer == nullptr) {
        return;
    }
    auto* bytes = static_cast<uint8_t*>(env->GetDirectBufferAddress(outBuffer));
    const jlong capacity = env->GetDirectBufferCapacity(outBuffer);
    if (bytes == nullptr || capacity < static_cast<jlong>(AudioEngine::kTelemetryBytes)) {
        return;
    }

    TelemetrySnapshot snap{};
    if (AudioEngine* engine = toEngine(handle)) {
        snap = engine->readTelemetry();
    }

    writeLE<int64_t>(bytes, 0, snap.positionMs);
    writeLE<int64_t>(bytes, 8, snap.durationMs);
    writeLE<int32_t>(bytes, 16, snap.activeDeck);
    writeLE<int32_t>(bytes, 20, snap.isPlaying);
    writeLE<float>(bytes, 24, snap.bass);
    writeLE<float>(bytes, 28, snap.mid);
    writeLE<float>(bytes, 32, snap.treble);
    writeLE<float>(bytes, 36, snap.peakL);
    writeLE<float>(bytes, 40, snap.peakR);
}

// Kotlin: external fun nativeAnalyzeBeatNet(weightsPath: String, monoPcm22050: FloatArray, sampleCount: Int): FloatArray
JNIEXPORT jfloatArray JNICALL
Java_io_github_lumine_melux_playback_nativebridge_MeluxNativeAudioBridge_nativeAnalyzeBeatNet(
    JNIEnv* env, jobject /*thiz*/, jstring weightsPath, jfloatArray monoPcm22050, jint sampleCount) {
    if (env == nullptr || monoPcm22050 == nullptr || sampleCount <= 0) {
        return env != nullptr ? env->NewFloatArray(0) : nullptr;
    }

    const jsize arrayLen = env->GetArrayLength(monoPcm22050);
    const int effectiveCount = static_cast<int>(std::min<jsize>(arrayLen, static_cast<jsize>(sampleCount)));
    if (effectiveCount <= 0) {
        return env->NewFloatArray(0);
    }

    const std::string weightsPathUtf8 = jstringToUtf8(env, weightsPath);
    jfloat* pcm = env->GetFloatArrayElements(monoPcm22050, nullptr);
    if (pcm == nullptr) {
        return env->NewFloatArray(0);
    }

    constexpr jsize kOutCount = beatnet::kFrames * beatnet::kOutputs;
    std::vector<float> activations(static_cast<size_t>(kOutCount), 0.0f);
    const bool ok = beatnet::AnalyzePcm22050(weightsPathUtf8, pcm, effectiveCount, activations.data());
    env->ReleaseFloatArrayElements(monoPcm22050, pcm, JNI_ABORT);

    if (!ok) {
        return env->NewFloatArray(0);
    }

    jfloatArray outArray = env->NewFloatArray(kOutCount);
    if (outArray != nullptr) {
        env->SetFloatArrayRegion(outArray, 0, kOutCount, activations.data());
    }
    return outArray;
}

}  // extern "C"
