// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "common.h"

/** Reads the frame number that testclips/make.py draws along the bottom of each frame. */
inline int readBarcode(const AVFrame* f) {
    const AVPixFmtDescriptor* d = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(f->format));
    const bool wide = d->comp[0].depth > 8;
    const int bar = f->width / 16, y = f->height - f->height / 16;
    int value = 0;
    for (int k = 0; k < 12; k++) {
        const uint8_t* row = f->data[0] + int64_t(y) * f->linesize[0];
        const int x = (k + 2) * bar + bar / 2;
        const int v = wide ? reinterpret_cast<const uint16_t*>(row)[x] >> (d->comp[0].depth - 8) : row[x];
        if (v > 128) value |= 1 << k;
    }
    return value;
}
