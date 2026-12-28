# SPDX-License-Identifier: GPL-3.0-or-later
cmake_minimum_required(VERSION 3.22)
project(reelseam_engine CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(FFMPEG_INCLUDE ${CMAKE_CURRENT_SOURCE_DIR}/../../../ffmpeg/out/include)
set(FFMPEG_LIBS ${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI})

file(GLOB SOURCES CONFIGURE_DEPENDS *.cpp)
add_library(reelseam_engine SHARED ${SOURCES})
foreach(lib avformat avcodec avfilter swscale swresample avutil)
    add_library(${lib} SHARED IMPORTED)
    set_target_properties(${lib} PROPERTIES IMPORTED_LOCATION ${FFMPEG_LIBS}/lib${lib}.so)
    target_link_libraries(reelseam_engine PRIVATE ${lib})
endforeach()
# libass and what it needs, for text, and vid.stab, to stabilize: static libraries that build.sh makes next to FFmpeg's headers.
foreach(lib ass harfbuzz fribidi freetype vidstab)
    add_library(${lib} STATIC IMPORTED)
    set_target_properties(${lib} PROPERTIES IMPORTED_LOCATION ${FFMPEG_INCLUDE}/../lib/lib${lib}.a)
endforeach()
target_link_libraries(reelseam_engine PRIVATE ass harfbuzz fribidi freetype vidstab)
target_include_directories(reelseam_engine PRIVATE ${FFMPEG_INCLUDE})
target_compile_options(reelseam_engine PRIVATE -Wall -Wextra -Wno-deprecated-declarations -Wno-missing-field-initializers)
target_link_options(reelseam_engine PRIVATE -Wl,-z,max-page-size=16384)
target_link_libraries(reelseam_engine PRIVATE android jnigraphics log)
