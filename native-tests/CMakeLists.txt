cmake_minimum_required(VERSION 3.18)
project(fxstudio_dsp_tests CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()

set(DSP_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../app/src/main/cpp/dsp)
file(GLOB DSP_SOURCES CONFIGURE_DEPENDS ${DSP_DIR}/*.cpp ${DSP_DIR}/effects/*.cpp)

add_executable(dsp_tests dsp_tests.cpp ${DSP_SOURCES})
target_compile_options(dsp_tests PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter)
find_package(Threads REQUIRED)
target_link_libraries(dsp_tests PRIVATE Threads::Threads)
