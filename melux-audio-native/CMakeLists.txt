cmake_minimum_required(VERSION 3.22)

project(melux_audio LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

option(MELUX_BUILD_NATIVE_LIB "Build melux_audio shared library (requires JNI, LGPL FFmpeg, miniaudio.h)" ON)
option(MELUX_EMBED_BEATNET_WEIGHTS "Embed beatnet_weights.bin into melux_audio via generated C++ byte table" ON)
option(MELUX_BUILD_TESTS "Build standalone zero-dependency C++20 unit tests (CTest)" ON)
option(MELUX_FETCH_MINIAUDIO "Download miniaudio.h via FetchContent if not vendored in third_party/" OFF)

set(FFMPEG_ROOT "" CACHE PATH "Root directory of Windows x64 LGPL FFmpeg SDK (containing include/ and lib/)")
set(MINIAUDIO_INCLUDE_DIR "" CACHE PATH "Directory containing single-header miniaudio.h")

if(MELUX_BUILD_NATIVE_LIB)
    find_package(JNI REQUIRED)

    # --- Resolve miniaudio.h ---
    if(NOT MINIAUDIO_INCLUDE_DIR)
        if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/third_party/miniaudio/miniaudio.h")
            set(MINIAUDIO_INCLUDE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/miniaudio")
        elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/third_party/miniaudio.h")
            set(MINIAUDIO_INCLUDE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party")
        endif()
    endif()

    if(NOT MINIAUDIO_INCLUDE_DIR AND MELUX_FETCH_MINIAUDIO)
        include(FetchContent)
        FetchContent_Declare(
            miniaudio
            GIT_REPOSITORY https://github.com/mackron/miniaudio.git
            GIT_TAG 0.11.22
            GIT_SHALLOW TRUE
        )
        FetchContent_MakeAvailable(miniaudio)
        set(MINIAUDIO_INCLUDE_DIR "${miniaudio_SOURCE_DIR}")
    endif()

    if(NOT MINIAUDIO_INCLUDE_DIR OR NOT EXISTS "${MINIAUDIO_INCLUDE_DIR}/miniaudio.h")
        message(FATAL_ERROR
            "miniaudio.h not found. Place miniaudio.h in melux-audio-native/third_party/miniaudio.h, "
            "pass -DMINIAUDIO_INCLUDE_DIR=<dir>, or configure with -DMELUX_FETCH_MINIAUDIO=ON.")
    endif()

    # --- Resolve LGPL FFmpeg (libavformat, libavcodec, libavutil, libswresample) ---
    set(_ffmpeg_root_hint "${FFMPEG_ROOT}")
    if(NOT _ffmpeg_root_hint AND DEFINED ENV{FFMPEG_ROOT})
        set(_ffmpeg_root_hint "$ENV{FFMPEG_ROOT}")
    endif()

    set(MELUX_FFMPEG_LIBS "")
    set(MELUX_FFMPEG_INCLUDE_DIRS "")

    if(_ffmpeg_root_hint)
        find_path(FFMPEG_INCLUDE_DIR
            NAMES libavformat/avformat.h
            PATHS "${_ffmpeg_root_hint}/include"
            NO_DEFAULT_PATH
            REQUIRED
        )
        find_library(FFMPEG_AVFORMAT_LIB NAMES avformat libavformat PATHS "${_ffmpeg_root_hint}/lib" NO_DEFAULT_PATH REQUIRED)
        find_library(FFMPEG_AVCODEC_LIB NAMES avcodec libavcodec PATHS "${_ffmpeg_root_hint}/lib" NO_DEFAULT_PATH REQUIRED)
        find_library(FFMPEG_AVUTIL_LIB NAMES avutil libavutil PATHS "${_ffmpeg_root_hint}/lib" NO_DEFAULT_PATH REQUIRED)
        find_library(FFMPEG_SWRESAMPLE_LIB NAMES swresample libswresample PATHS "${_ffmpeg_root_hint}/lib" NO_DEFAULT_PATH REQUIRED)

        set(MELUX_FFMPEG_INCLUDE_DIRS "${FFMPEG_INCLUDE_DIR}")
        set(MELUX_FFMPEG_LIBS
            "${FFMPEG_AVFORMAT_LIB}"
            "${FFMPEG_AVCODEC_LIB}"
            "${FFMPEG_AVUTIL_LIB}"
            "${FFMPEG_SWRESAMPLE_LIB}"
        )
    else()
        find_package(PkgConfig QUIET)
        if(PkgConfig_FOUND)
            pkg_check_modules(FFMPEG REQUIRED IMPORTED_TARGET
                libavformat
                libavcodec
                libavutil
                libswresample
            )
            set(MELUX_FFMPEG_LIBS PkgConfig::FFMPEG)
        else()
            message(FATAL_ERROR
                "LGPL FFmpeg SDK not found. Set -DFFMPEG_ROOT=<path/to/ffmpeg-lgpl-shared> "
                "(containing include/ and lib/) or install pkg-config with FFmpeg .pc files.")
        endif()
    endif()

    # --- Optional MSVC-native BeatNet weights embedding (no GAS .incbin required) ---
    set(MELUX_BEATNET_WEIGHTS_SOURCES "")
    if(MELUX_EMBED_BEATNET_WEIGHTS)
        set(MELUX_BEATNET_WEIGHTS_BIN "${CMAKE_CURRENT_SOURCE_DIR}/assets/beatnet_weights.bin")
        set(MELUX_BEATNET_WEIGHTS_CPP "${CMAKE_CURRENT_BINARY_DIR}/generated/beatnet_weights_embedded.cpp")

        add_custom_command(
            OUTPUT "${MELUX_BEATNET_WEIGHTS_CPP}"
            COMMAND "${CMAKE_COMMAND}"
                "-DINPUT_FILE=${MELUX_BEATNET_WEIGHTS_BIN}"
                "-DOUTPUT_FILE=${MELUX_BEATNET_WEIGHTS_CPP}"
                "-DSYMBOL_NAME=melux_beatnet_weights"
                -P "${CMAKE_CURRENT_SOURCE_DIR}/cmake/embed_binary.cmake"
            DEPENDS
                "${MELUX_BEATNET_WEIGHTS_BIN}"
                "${CMAKE_CURRENT_SOURCE_DIR}/cmake/embed_binary.cmake"
            COMMENT "Generating MSVC-compatible BeatNet weights C++ array"
            VERBATIM
        )
        list(APPEND MELUX_BEATNET_WEIGHTS_SOURCES "${MELUX_BEATNET_WEIGHTS_CPP}")
    endif()

    add_library(melux_audio SHARED
        src/audio_engine.cpp
        src/ffmpeg_decoder.cpp
        src/wasapi_output.cpp
        src/beatnet_native.cpp
        src/melux_audio_jni.cpp
        ${MELUX_BEATNET_WEIGHTS_SOURCES}
    )

    set_target_properties(melux_audio PROPERTIES
        OUTPUT_NAME "melux_audio"
        PREFIX ""
        CXX_VISIBILITY_PRESET hidden
        VISIBILITY_INLINES_HIDDEN YES
    )

    target_include_directories(melux_audio PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/src"
        "${MINIAUDIO_INCLUDE_DIR}"
        ${JNI_INCLUDE_DIRS}
        ${MELUX_FFMPEG_INCLUDE_DIRS}
    )

    target_compile_definitions(melux_audio PRIVATE
        NOMINMAX
        WIN32_LEAN_AND_MEAN
        UNICODE
        _UNICODE
        MA_ENABLE_ONLY_SPECIFIC_BACKENDS
        MA_ENABLE_WASAPI
        MA_NO_MP3
        MA_NO_FLAC
        MA_NO_WAV
        MELUX_EMBED_BEATNET_WEIGHTS=$<IF:$<BOOL:${MELUX_EMBED_BEATNET_WEIGHTS}>,1,0>
    )

    if(MSVC)
        target_compile_options(melux_audio PRIVATE
            /W4
            /permissive-
            /utf-8
            /EHsc
            $<$<CONFIG:Release>:/O2 /fp:precise>
        )
    else()
        target_compile_options(melux_audio PRIVATE
            -Wall
            -Wextra
            -Wpedantic
            $<$<CONFIG:Release>:-O3>
        )
    endif()

    target_link_libraries(melux_audio PRIVATE
        ${MELUX_FFMPEG_LIBS}
    )

    if(WIN32)
        target_link_libraries(melux_audio PRIVATE
            ole32
            avrt
            ksuser
            uuid
        )
    endif()
endif()

# --- Optional standalone CTest unit test suite (zero external dependencies) ---
if(MELUX_BUILD_TESTS)
    include(CTest)
    enable_testing()

    add_executable(melux_audio_tests
        tests/melux_audio_tests.cpp
        src/beatnet_native.cpp
    )

    target_include_directories(melux_audio_tests PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/src"
    )

    target_compile_definitions(melux_audio_tests PRIVATE
        MELUX_EMBED_BEATNET_WEIGHTS=0
        MELUX_TEST_WEIGHTS_PATH="${CMAKE_CURRENT_SOURCE_DIR}/assets/beatnet_weights.bin"
    )

    if(MSVC)
        target_compile_options(melux_audio_tests PRIVATE /W4 /permissive- /utf-8 /EHsc)
    else()
        target_compile_options(melux_audio_tests PRIVATE -Wall -Wextra -Wpedantic)
    endif()

    add_test(NAME melux_audio_tests COMMAND melux_audio_tests)
endif()
