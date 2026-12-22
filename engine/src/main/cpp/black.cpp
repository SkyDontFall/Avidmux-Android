// SPDX-License-Identifier: GPL-3.0-or-later
#include "black.h"

#include <cstring>

#include "decoder.h"

// The same limits as FFmpeg's blackdetect filter uses by default.
static constexpr double BLACK_SHARE = 0.98, DARK = 0.10;

template <class T>
static int64_t countAtMost(const AVFrame* f, const AVComponentDescriptor& c, int limit) {
    int64_t n = 0;
    const int step = c.step / static_cast<int>(sizeof(T));
    for (int y = 0; y < f->height; y++) {
        const T* row = reinterpret_cast<const T*>(f->data[c.plane] + int64_t(y) * f->linesize[c.plane] + c.offset);
        int inRow = 0;
        if (step == 1)  // written out so that the compiler can use vector instructions
            for (int x = 0; x < f->width; x++) inRow += row[x] <= limit;
        else
            for (int x = 0; x < f->width; x++) inRow += row[x * step] <= limit;
        n += inRow;
    }
    return n;
}

bool isBlack(const AVFrame* f) {
    const AVPixFmtDescriptor* d = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(f->format));
    const bool rgb = d->flags & AV_PIX_FMT_FLAG_RGB;
    const bool full = rgb || f->color_range == AVCOL_RANGE_JPEG || strncmp(d->name, "yuvj", 4) == 0;
    const int depth = d->comp[0].depth;
    const double unit = full ? ((1 << depth) - 1) / 255.0 : 1 << (depth - 8);
    const int limit = static_cast<int>(((full ? 0 : 16) + DARK * (full ? 255 : 219)) * unit) << d->comp[0].shift;
    // Brightness is enough for YUV; in RGB, red, green and blue must all be dark.
    for (int i = 0; i < (rgb ? 3 : 1); i++) {
        const int64_t dark = depth > 8 ? countAtMost<uint16_t>(f, d->comp[i], limit) : countAtMost<uint8_t>(f, d->comp[i], limit);
        if (dark < BLACK_SHARE * f->width * f->height) return false;
    }
    return true;
}

int findBlack(const Source& source, int first, int last, bool backward, const Progress& progress) {
    FrameDecoder decoder(source, 1);  // every frame is needed only once
    const double count = last - first + 1;
    if (!backward) {
        for (int n = first; n <= last; n++) {
            report(progress, (n - first) / count);
            if (isBlack(decoder.get(n))) return n;
        }
        return -1;
    }
    // Decoding only runs forward, so go back from keyframe to keyframe and through each group forward.
    for (int end = last; end >= first;) {
        int start = end;
        while (start > first && !source.frame(start).startable()) start--;
        int found = -1;
        for (int n = start; n <= end; n++) {
            report(progress, (last - end + n - start) / count);
            if (isBlack(decoder.get(n))) found = n;
        }
        if (found >= 0) return found;
        end = start - 1;
    }
    return -1;
}
