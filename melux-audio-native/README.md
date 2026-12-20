# melux-audio-native

Native Windows 10/11 x64 C++20 audio engine (`melux_audio.dll`) for MeluX.

## Architecture

- **Decoder (`src/ffmpeg_decoder.*`)**: Dedicated background decode thread per deck (Deck A / Deck B) using LGPL FFmpeg (`libavformat`, `libavcodec`, `libavutil`, `libswresample`). Outputs stereo `float32` interleaved PCM into each deck's lock-free SPSC ring buffer, handles custom HTTP/HTTPS headers, sample-accurate seek, dynamic sample-rate renegotiation, and offline 22.05 kHz mono PCM decoding for BeatNet.
- **Lock-Free Ring Buffer (`src/spsc_ring_buffer.hpp`)**: Cache-line padded (`alignas(64)`) wait-free single-producer / single-consumer ring buffer with wait-free seek flushing and zero audio-thread allocations.
- **Dual-Deck Mixer (`src/deck_mixer.hpp`)**: Real-time Deck A / Deck B mixer supporting Linear, Equal-Power (matching upstream MeiloX smoothstep `cos`/`sin`), and Exponential crossfade curves plus sample-accurate gapless handoff.
- **10-Band Biquad EQ (`src/biquad_eq.hpp`)**: Exact upstream `TenBandEqualizer.kt` center frequencies (`31.25 Hz` to `16 kHz`, `Q = 1.4`), lock-free parameter updates with 10 ms per-frame coefficient interpolation, transparent soft limiter (`0.95` threshold), and true bit-exact hardware bypass in WASAPI Exclusive mode.
- **3-Band Spectrum Tap (`src/spectrum_tap.hpp`)**: Zero-allocation read-only tap ported from upstream `PcmSpectrumAnalyzer.kt` (30 Hz DC-block, 300 Hz bass, 3500 Hz mid, >3500 Hz treble) plus per-channel Peak/RMS, published atomically at 50 Hz.
- **WASAPI Output (`src/wasapi_output.*`)**: Single-header `miniaudio.h` configured strictly for WASAPI (`MA_ENABLE_WASAPI`, built-in decoders disabled). Supports Shared mode (default) and Exclusive bit-perfect mode with clean device release on stop/pause/mode switch.
- **BeatNet Native (`src/beatnet_native.*`)**: MSVC/Clang-CL compatible C++20 port of BeatNet 136-band log-magnitude feature extraction + Conv1D + 2-layer LSTM inference. Supports both runtime `weightsPath` loading and CMake-generated C++ byte-array embedding (`assets/beatnet_weights.bin`) without GAS `.incbin` assembly.
- **JNI Bridge (`src/melux_audio_jni.cpp`)**: Exposes `io.github.lumine.melux.playback.nativebridge.MeluxNativeAudioBridge`, including zero-allocation 44-byte `DirectByteBuffer` telemetry polling (`nativeReadTelemetry`).

---

## Prerequisites (Windows 10/11 x64)

1. **Visual Studio Build Tools 2022** (or full Visual Studio 2022) with:
   - *Desktop development with C++* (MSVC v143 x64 toolset or Clang-CL)
   - Windows 10/11 SDK
2. **CMake >= 3.22** and **Ninja** (either standalone or bundled with VS Build Tools).
3. **JDK 21** (`JAVA_HOME` pointing to a JDK containing `include/jni.h` and `include/win32/jni_md.h`).
4. **LGPL FFmpeg Windows x64 Shared SDK** (dev headers + `.lib` import libs + `.dll` runtime libs):
   - Download an **LGPL shared** build (not GPL!) such as BtbN `ffmpeg-master-latest-win64-lgpl-shared.zip` from https://github.com/BtbN/FFmpeg-Builds/releases.
   - Extract to e.g. `C:\deps\ffmpeg-lgpl-win64` (directory must contain `include\`, `lib\`, and `bin\`).
5. **`miniaudio.h` (v0.11.22+)**:
   - Either vendor `miniaudio.h` directly into `melux-audio-native\third_party\miniaudio.h` (from https://github.com/mackron/miniaudio/releases),
   - Or pass `-DMELUX_FETCH_MINIAUDIO=ON` to let CMake download it automatically via `FetchContent`.

---

## Build Instructions (x64 Native Tools Command Prompt for VS 2022)

### Full Native Library + Unit Tests

```powershell
# From E:\AgentProjects\MeluX\melux-audio-native
cmake -S . -B build -G Ninja `
  -DCMAKE_BUILD_TYPE=Release `
  -DFFMPEG_ROOT="C:\deps\ffmpeg-lgpl-win64" `
  -DMELUX_EMBED_BEATNET_WEIGHTS=ON `
  -DMELUX_FETCH_MINIAUDIO=ON

cmake --build build --config Release
ctest --test-dir build --output-on-failure
```

Output artifacts:
- `build\melux_audio.dll` — place alongside the LGPL FFmpeg DLLs (`avformat-*.dll`, `avcodec-*.dll`, `avutil-*.dll`, `swresample-*.dll`) on the JVM native library path (`java.library.path`).
- `build\melux_audio_tests.exe` — standalone unit test runner.

### Build & Run DSP/Mixer Unit Tests Only (No FFmpeg / JNI / miniaudio Required)

```powershell
cmake -S . -B build-tests -G Ninja `
  -DCMAKE_BUILD_TYPE=Release `
  -DMELUX_BUILD_NATIVE_LIB=OFF `
  -DMELUX_BUILD_TESTS=ON

cmake --build build-tests
ctest --test-dir build-tests --output-on-failure
```

---

## JNI Contract Summary

Package: `io.github.lumine.melux.playback.nativebridge.MeluxNativeAudioBridge`

### `nativeReadTelemetry(handle: Long, outBuffer: ByteBuffer)` Layout (44 bytes, Little-Endian DirectByteBuffer)

| Offset | Size | Type | Field |
| --- | --- | --- | --- |
| `0` | 8 | `Long` (`int64`) | `positionMs` |
| `8` | 8 | `Long` (`int64`) | `durationMs` |
| `16` | 4 | `Int` (`int32`) | `activeDeck` (`0` = Deck A, `1` = Deck B) |
| `20` | 4 | `Int` (`int32`) | `isPlaying` (`0` = paused/stopped, `1` = playing) |
| `24` | 4 | `Float` | `bass` (30–300 Hz mean-squared energy) |
| `28` | 4 | `Float` | `mid` (300–3500 Hz mean-squared energy) |
| `32` | 4 | `Float` | `treble` (>3500 Hz mean-squared energy) |
| `36` | 4 | `Float` | `peakL` (left peak amplitude) |
| `40` | 4 | `Float` | `peakR` (right peak amplitude) |

### `nativeListAudioDevices(handle: Long): Array<String>` Format

Each string element is tab-delimited:

```text
<wasapiEndpointId>\t<friendlyName>\t<1|0>
```

where the trailing `1` / `0` indicates whether the endpoint is the Windows default playback device. Pass `<wasapiEndpointId>` (or `null` / `""` for system default) to `nativeSetWasapiMode`.

### `nativeCrossfadeTo(handle, targetDeckId, durationMs, curveType)` Curve IDs

- `0`: Linear
- `1`: Equal-Power (default, upstream MeiloX smoothstep `cos`/`sin`)
- `2`: Exponential
