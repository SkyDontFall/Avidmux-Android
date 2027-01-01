// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "common.h"

extern "C" {
#include <libswscale/swscale.h>
}

struct SwsDeleter {
    void operator()(SwsContext* c) const { sws_freeContext(c); }
};
using SwsPtr = std::unique_ptr<SwsContext, SwsDeleter>;

/** The YUV matrix of a frame; when the file does not say, the usual guess from its size. */
AVColorSpace matrixOf(const AVFrame* f);

bool isFullRange(const AVFrame* f);

/** Converts between frames using the source's matrix and range. RGB output is full range. */
SwsPtr openScaler(const AVFrame* src, int dstW, int dstH, AVPixelFormat dstFormat, int flags,
                  AVColorSpace dstMatrix = AVCOL_SPC_RGB, bool dstFullRange = true);

/** What a scaler was made for. Within one file, all of it can change. */
struct Looks {
    int width = 0, height = 0, format = -1;
    AVColorSpace matrix = AVCOL_SPC_UNSPECIFIED;
    bool fullRange = false;
    static Looks of(const AVFrame* f) { return {f->width, f->height, f->format, matrixOf(f), isFullRange(f)}; }
    bool operator==(const Looks&) const = default;
};

/** Copies packed pixels, turning them clockwise by 0, 90, 180 or 270 degrees. */
void rotatePixels(const uint8_t* src, int srcStride, int srcW, int srcH, uint8_t* dst,
                  int dstStride, int bytesPerPixel, int degrees);

/** Draws a frame, turned upright, into an RGBA buffer of w x h pixels. */
void renderRgba(const AVFrame* frame, int rotation, uint8_t* dst, int stride, int w, int h);
