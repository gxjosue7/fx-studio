cmake_minimum_required(VERSION 3.22.1)
project(fxstudio CXX)

find_package(oboe REQUIRED CONFIG)

file(GLOB DSP_SOURCES CONFIGURE_DEPENDS ${CMAKE_CURRENT_SOURCE_DIR}/dsp/*.cpp ${CMAKE_CURRENT_SOURCE_DIR}/dsp/effects/*.cpp)

add_library(fxstudio SHARED
    ${DSP_SOURCES}
    android/FxEngine.cpp
    android/JniBridge.cpp)

# No -ffast-math: it would let the compiler remove the NaN/Inf guards of the chain.
target_compile_options(fxstudio PRIVATE -O3 -Wall -Wno-unused-parameter -fvisibility=hidden
    -ffunction-sections -fdata-sections)
target_link_libraries(fxstudio oboe::oboe log android)
# 16 KB page-size compatibility (Android 15+ devices) and dead-code stripping.
target_link_options(fxstudio PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)
