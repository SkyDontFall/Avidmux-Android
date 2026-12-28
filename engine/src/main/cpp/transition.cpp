// SPDX-License-Identifier: GPL-3.0-or-later
#include "transition.h"

#include <algorithm>
#include <cmath>
#include <cstring>

#include "crew.h"

void eachSeen(const std::vector<Segment>& segments, AVRational base, const std::function<void(const SeenFrame&)>& use) {
    const auto begins = beginsOf(segments, base);
    // When a frame ends is known only with the next one.
    SeenFrame waiting{};
    bool any = false;
    int number = 0;
    const auto add = [&](SeenFrame next) {
        next.start = any ? next.start : 0;
        if (any) waiting.end = next.start, use(waiting);
        waiting = next, waiting.number = number++, any = true;
    };
    for (size_t i = 0; i < segments.size(); i++) {
        const Segment& s = segments[i];
        const int64_t hidden = av_rescale_q(s.transition.length, NANO, base);
        for (int k = std::max(0, s.aloneFirst); k <= std::min(s.count() - 1, s.aloneLast); k++) add({i, k, begins[i] + std::max(hidden, s.begin(k, base)), 0});
        if (i + 1 == segments.size()) break;
        const Transition& t = segments[i + 1].transition;
        for (const auto& f : t.frames) {
            if (f.before < 0 || f.before >= s.count() || f.after < 0 || f.after >= segments[i + 1].count() || f.time < 0 || f.time >= t.length)
                throw Error("A transition is not valid.");
            add({i, f.before, begins[i + 1] + av_rescale_q(f.time, NANO, base), 0, f.after, double(f.time) / double(t.length)});
        }
    }
    if (!any) throw Error("There is nothing to export.");
    waiting.end = begins.back(), waiting.last = true;
    use(waiting);
}

namespace {

template <typename T>
T* rowOf(const AVFrame* f, int plane, int y) {
    return reinterpret_cast<T*>(f->data[plane] + int64_t(y) * f->linesize[plane]);
}

template <typename T>
void put(const AVFrame* a, const AVFrame* b, AVFrame* out, Transition::Kind kind, double share) {
    const int part = int(std::lround(share * 65536)), edge = int(std::lround(share * out->width / 2));
    for (int p = 0; p < 3; p++) {
        const int w = p ? out->width / 2 : out->width, gone = p ? edge : 2 * edge, left = w - gone;
        inRows(p ? out->height / 2 : out->height, [&](int from, int to) {
            for (int y = from; y < to; y++) {
                const T *one = rowOf<const T>(a, p, y), *two = rowOf<const T>(b, p, y);
                T* row = rowOf<T>(out, p, y);
                if (kind == Transition::Kind::Wipe) std::copy_n(two, gone, row), std::copy_n(one + gone, left, row + gone);
                else if (kind == Transition::Kind::Slide) std::copy_n(one + gone, left, row), std::copy_n(two, gone, row + left);
                else for (int x = 0; x < w; x++) row[x] = T(one[x] + (((two[x] - one[x]) * part + (1 << 15)) >> 16));
            }
        });
    }
}

/** The middle of a picture, this much larger. */
FramePtr enlarged(const AVFrame* f, double by, bool deep, FramePool& pool) {
    FramePtr out = pool.get(static_cast<AVPixelFormat>(f->format), f->width, f->height);
    const auto middle = [&](int length) { return Axis{1 / by, (length - length / by) / 2, 0, length, length}; };
    const Axis across = middle(f->width), down = middle(f->height);
    const auto [x, y] = storedColorPlace(f);
    for (int p = 0; p < 3; p++) {
        Weights columns, rows;
        columns.prepare(p ? colorAxis(across, true, x) : across), rows.prepare(p ? colorAxis(down, true, y) : down);
        inRows(rows.count(), [&](int from, int to) {
            (deep ? resample<uint16_t> : resample<uint8_t>)(f->data[p], f->linesize[p], columns, rows, out->data[p], out->linesize[p], deep ? 10 : 8, from, to);
        });
    }
    return out;
}

}  // namespace

FramePtr between(FramePtr a, const AVFrame* b, Transition::Kind kind, double share, FramePool& pool) {
    if (!(share > 0)) return a;
    // The same planes: this name only says that the range is full, which the frame says as well.
    const auto formatOf = [](const AVFrame* f) { return f->format == AV_PIX_FMT_YUVJ420P ? AV_PIX_FMT_YUV420P : static_cast<AVPixelFormat>(f->format); };
    a->format = formatOf(a.get());
    const AVPixFmtDescriptor* d = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(a->format));
    if (!b || a->width != b->width || a->height != b->height || a->format != formatOf(b) || d->nb_components != 3 || d->log2_chroma_w != 1 || d->log2_chroma_h != 1 || share > 1)
        throw Error("These pictures cannot be mixed.");
    const bool deep = d->comp[0].depth > 8;
    FramePtr out = pool.get(static_cast<AVPixelFormat>(a->format), a->width, a->height);
    check(av_frame_copy_props(out.get(), a.get()), "Video frame");
    if (kind == Transition::Kind::Zoom) a = enlarged(a.get(), 1 + share, deep, pool);
    (deep ? put<uint16_t> : put<uint8_t>)(a.get(), b, out.get(), kind, share);
    return out;
}
