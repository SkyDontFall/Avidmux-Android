# SPDX-License-Identifier: GPL-3.0-or-later
cmake_minimum_required(VERSION 3.22)
project(avidmux_engine CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(FFMPEG_INCLUDE ${CMAKE_CURRENT_SOURCE_DIR}/../../../ffmpeg/out/include)
set(FFMPEG_LIBS ${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI})

add_library(avidmux_engine SHARED jni.cpp)
foreach(lib avformat avcodec avfilter swscale swresample avutil)
    add_library(${lib} SHARED IMPORTED)
    set_target_properties(${lib} PROPERTIES IMPORTED_LOCATION ${FFMPEG_LIBS}/lib${lib}.so)
    target_link_libraries(avidmux_engine PRIVATE ${lib})
endforeach()
target_include_directories(avidmux_engine PRIVATE ${FFMPEG_INCLUDE})
target_compile_options(avidmux_engine PRIVATE -Wall -Wextra -Wno-deprecated-declarations)
target_link_options(avidmux_engine PRIVATE -Wl,-z,max-page-size=16384)
target_link_libraries(avidmux_engine PRIVATE android jnigraphics log)
