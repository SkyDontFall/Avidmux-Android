// SPDX-License-Identifier: GPL-3.0-or-later
#include "render.h"

#include <algorithm>
#include <cstring>

AVColorSpace matrixOf(const AVFrame* f) {
    if (f->colorspace != AVCOL_SPC_UNSPECIFIED && f->colorspace != AVCOL_SPC_RESERVED)
        return f->colorspace;
    return f->width >= 1280 || f->height > 576 ? AVCOL_SPC_BT709 : AVCOL_SPC_SMPTE170M;
}

bool isFullRange(const AVFrame* f) {
    return f->color_range == AVCOL_RANGE_JPEG || f->format == AV_PIX_FMT_YUVJ420P ||
           f->format == AV_PIX_FMT_YUVJ422P || f->format == AV_PIX_FMT_YUVJ444P;
}

SwsPtr openScaler(const AVFrame* src, int dstW, int dstH, AVPixelFormat dstFormat, int flags,
                  AVColorSpace dstMatrix, bool dstFullRange) {
    SwsPtr sws(sws_getContext(src->width, src->height, static_cast<AVPixelFormat>(src->format), dstW,
                              dstH, dstFormat, flags, nullptr, nullptr, nullptr));
    if (!sws) throw Error("This pixel format cannot be converted.");
    // Fails harmlessly for conversions that involve no YUV matrix.
    sws_setColorspaceDetails(sws.get(), sws_getCoefficients(matrixOf(src)), isFullRange(src),
                             sws_getCoefficients(dstMatrix == AVCOL_SPC_RGB ? matrixOf(src) : dstMatrix),
                             dstFullRange, 0, 1 << 16, 1 << 16);
    return sws;
}

/** Turns a picture whose pixels have this many bytes. Goes over it in tiles, as the processor's cache handles whole columns badly. */
template <int BYTES>
static void turnPixels(const uint8_t* src, int64_t srcStride, int srcW, int srcH, uint8_t* dst, int64_t dstStride, int degrees) {
    constexpr int TILE = 32;
    // How far the next pixel of a row and the next one of a column are from each other after turning.
    const int64_t right = degrees == 90 ? dstStride : degrees == 180 ? -BYTES : -dstStride;
    const int64_t down = degrees == 90 ? -BYTES : degrees == 180 ? -dstStride : BYTES;
    if (right < 0) dst -= right * (srcW - 1);
    if (down < 0) dst -= down * (srcH - 1);
    for (int top = 0; top < srcH; top += TILE)
        for (int left = 0; left < srcW; left += TILE)
            for (int y = top; y < std::min(top + TILE, srcH); y++)
                for (int x = left; x < std::min(left + TILE, srcW); x++) memcpy(dst + y * down + x * right, src + y * srcStride + int64_t(x) * BYTES, BYTES);
}

void rotatePixels(const uint8_t* src, int srcStride, int srcW, int srcH, uint8_t* dst,
                  int dstStride, int bpp, int degrees) {
    if (degrees == 0) {
        for (int y = 0; y < srcH; y++) memcpy(dst + int64_t(y) * dstStride, src + int64_t(y) * srcStride, size_t(srcW) * bpp);
        return;
    }
    switch (bpp) {
        case 1: return turnPixels<1>(src, srcStride, srcW, srcH, dst, dstStride, degrees);
        case 2: return turnPixels<2>(src, srcStride, srcW, srcH, dst, dstStride, degrees);
        case 3: return turnPixels<3>(src, srcStride, srcW, srcH, dst, dstStride, degrees);
        case 4: return turnPixels<4>(src, srcStride, srcW, srcH, dst, dstStride, degrees);
        case 6: return turnPixels<6>(src, srcStride, srcW, srcH, dst, dstStride, degrees);
        default: throw Error("Pixels of this size cannot be turned.");
    }
}

void renderRgba(const AVFrame* frame, int rotation, uint8_t* dst, int stride, int w, int h) {
    const bool side = rotation == 90 || rotation == 270;
    const int sw = side ? h : w, sh = side ? w : h;
    // At full size the picture is kept, not just looked at, so take more care with its colors.
    const bool full = sw >= frame->width && sh >= frame->height;
    SwsPtr sws = openScaler(frame, sw, sh, AV_PIX_FMT_RGBA,
                            SWS_ACCURATE_RND | (full ? SWS_BICUBIC | SWS_FULL_CHR_H_INT | SWS_FULL_CHR_H_INP : SWS_BILINEAR));
    const int tmpStride = FFALIGN(sw * 4, 64);
    std::unique_ptr<uint8_t, decltype(&av_free)> tmp(
        static_cast<uint8_t*>(av_malloc(size_t(tmpStride) * sh + 64)), &av_free);
    if (!tmp) throw std::bad_alloc();
    uint8_t* planes[4] = {tmp.get()};
    int strides[4] = {tmpStride};
    check(sws_scale(sws.get(), frame->data, frame->linesize, 0, frame->height, planes, strides),
          "Drawing the frame");
    rotatePixels(tmp.get(), tmpStride, sw, sh, dst, stride, 4, rotation);
}
