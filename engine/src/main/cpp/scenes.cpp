// SPDX-License-Identifier: GPL-3.0-or-later
#include "scenes.h"

#include <algorithm>
#include <cmath>
#include <cstdlib>

#include "decoder.h"

namespace {

constexpr int ACROSS = 160, DOWN = 90;  // enough to know a scene by, and noise is lost in it

/** A small picture: the mean of what lies in each field, from 0 to 255, for each part of the color. */
template <typename T>
void shrink(const AVFrame* f, const AVPixFmtDescriptor* d, std::vector<float>& out) {
    out.clear();
    for (int i = 0; i < std::min<int>(d->nb_components, 3); i++) {
        const auto& c = d->comp[i];
        const bool half = (i == 1 || i == 2) && !(d->flags & AV_PIX_FMT_FLAG_RGB);
        const int width = half ? AV_CEIL_RSHIFT(f->width, d->log2_chroma_w) : f->width, height = half ? AV_CEIL_RSHIFT(f->height, d->log2_chroma_h) : f->height;
        const int step = c.step / int(sizeof(T)), columns = std::min(ACROSS, width), rows = std::min(DOWN, height);
        const float unit = 255.f / float(((1 << c.depth) - 1) << c.shift);
        for (int r = 0; r < rows; r++) {
            const int top = r * height / rows, bottom = (r + 1) * height / rows;
            for (int k = 0; k < columns; k++) {
                const int left = k * width / columns, right = (k + 1) * width / columns;
                int64_t sum = 0;
                for (int y = top; y < bottom; y++) {
                    const T* row = reinterpret_cast<const T*>(f->data[c.plane] + int64_t(y) * f->linesize[c.plane] + c.offset);
                    for (int x = left; x < right; x++) sum += row[x * step];
                }
                out.push_back(float(sum) * unit / float((bottom - top) * (right - left)));
            }
        }
    }
}

}  // namespace

std::vector<float> sceneScores(const Source& source, int first, int last, const Progress& progress) {
    FrameDecoder decoder(source, 1);
    std::vector<float> scores, before, now;
    float changed = 0;
    // The frame in front of the part says how much moves there.
    for (int n = std::max(0, first - 1); n <= last; n++) {
        report(progress, double(n - first + 1) / (last - first + 2));
        const AVFrame* f = decoder.get(n);
        const auto* d = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(f->format));
        d->comp[0].depth > 8 ? shrink<uint16_t>(f, d, now) : shrink<uint8_t>(f, d, now);
        float score = 0;
        // Pictures of another size are another scene.
        if (!before.empty() && before.size() != now.size()) score = 100;
        else if (!before.empty()) {
            double sum = 0;
            for (size_t i = 0; i < now.size(); i++) sum += std::abs(now[i] - before[i]);
            const float change = float(sum / double(now.size()) * 100 / 255);
            score = std::clamp(change - changed, 0.f, 100.f);
            changed = change;
        }
        if (n >= first) scores.push_back(score);
        std::swap(before, now);
    }
    return scores;
}
