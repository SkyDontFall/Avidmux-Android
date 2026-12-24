// SPDX-License-Identifier: GPL-3.0-or-later
#include "stage.h"

#include <algorithm>
#include <cmath>
#include <cstring>

#include "crew.h"
#include "images.h"
#include "output.h"

extern "C" {
#include <libavutil/csp.h>
#include <libavutil/imgutils.h>
}

namespace {

/** The same picture without a copy, and without what the decoder says about it, such as captions or the kind of frame it was. */
FramePtr share(const AVFrame* f) {
    FramePtr out = newFrame();
    out->format = f->format, out->width = f->width, out->height = f->height;
    out->chroma_location = f->chroma_location;
    for (int i = 0; i < AV_NUM_DATA_POINTERS; i++) {
        out->data[i] = f->data[i], out->linesize[i] = f->linesize[i];
        if (f->buf[i] && !(out->buf[i] = av_buffer_ref(f->buf[i]))) throw std::bad_alloc();
    }
    return out;
}

template <typename T>
T* rowOf(const AVFrame* f, int plane, int y) {
    return reinterpret_cast<T*>(f->data[plane] + int64_t(y) * f->linesize[plane]);
}

const AVPixFmtDescriptor* layoutOf(const AVFrame* f) { return av_pix_fmt_desc_get(static_cast<AVPixelFormat>(f->format)); }

AVPixelFormat planesOf(bool halfWidth, bool halfHeight, bool deep) {
    if (halfWidth) return halfHeight ? (deep ? AV_PIX_FMT_YUV420P10 : AV_PIX_FMT_YUV420P) : deep ? AV_PIX_FMT_YUV422P10 : AV_PIX_FMT_YUV422P;
    return halfHeight ? (deep ? AV_PIX_FMT_YUV440P10 : AV_PIX_FMT_YUV440P) : deep ? AV_PIX_FMT_YUV444P10 : AV_PIX_FMT_YUV444P;
}

/** Whether a frame has three planes of YUV with this many bits, and colors in half the size at most. */
bool isPlanes(const AVPixFmtDescriptor* d, int bits) {
    if (!d || d->nb_components != 3 || d->flags & (AV_PIX_FMT_FLAG_RGB | AV_PIX_FMT_FLAG_BE) || !(d->flags & AV_PIX_FMT_FLAG_PLANAR)) return false;
    if (d->log2_chroma_w > 1 || d->log2_chroma_h > 1) return false;
    for (int p = 0; p < 3; p++) if (d->comp[p].plane != p || d->comp[p].depth != bits || d->comp[p].shift || d->comp[p].step != (bits > 8 ? 2 : 1)) return false;
    return true;
}

/** Where the color samples lie among those of brightness, across and down: 0 at the first of a pair, 1 at the second. */
std::pair<double, double> colorPlace(const AVFrame* f) {
    switch (f->chroma_location) {
        case AVCHROMA_LOC_CENTER: return {0.5, 0.5};
        case AVCHROMA_LOC_TOPLEFT: return {0, 0};
        case AVCHROMA_LOC_TOP: return {0.5, 0};
        case AVCHROMA_LOC_BOTTOMLEFT: return {0, 1};
        case AVCHROMA_LOC_BOTTOM: return {0.5, 1};
        default: return {0, 0.5};
    }
}

/** How a stored picture becomes an upright one: sample (x, y) comes from (x0 + x·ax + y·bx, y0 + x·ay + y·by). */
struct Turn {
    int x0 = 0, y0 = 0, ax = 1, ay = 0, bx = 0, by = 1;

    /** For a stored plane of this size. */
    Turn(int degrees, bool mirrored, bool flipped, int w, int h) {
        if (degrees == 90) x0 = 0, y0 = h - 1, ax = 0, ay = -1, bx = 1, by = 0;
        if (degrees == 180) x0 = w - 1, y0 = h - 1, ax = -1, ay = 0, bx = 0, by = -1;
        if (degrees == 270) x0 = w - 1, y0 = 0, ax = 0, ay = 1, bx = -1, by = 0;
        const int across = degrees % 180 ? h : w, down = degrees % 180 ? w : h;
        if (mirrored) x0 += (across - 1) * ax, y0 += (across - 1) * ay, ax = -ax, ay = -ay;
        if (flipped) x0 += (down - 1) * bx, y0 += (down - 1) * by, bx = -bx, by = -by;
    }
    bool none() const { return ax == 1 && by == 1; }
};

template <typename T>
void turnPlane(const AVFrame* f, AVFrame* out, int plane, const Turn& t, int w, int h) {
    constexpr int BLOCK = 32;  // columns, so that what is read stays near
    const ptrdiff_t line = f->linesize[plane] / ptrdiff_t(sizeof(T));
    const T* origin = rowOf<const T>(f, plane, t.y0) + t.x0;
    const ptrdiff_t across = t.ax + t.ay * line, down = t.bx + t.by * line;
    inRows(h, [&](int from, int to) {
        for (int top = from; top < to; top += BLOCK)
            for (int left = 0; left < w; left += BLOCK)
                for (int y = top; y < std::min(to, top + BLOCK); y++) {
                    T* to_ = rowOf<T>(out, plane, y);
                    const T* s = origin + down * y + across * left;
                    for (int x = left; x < std::min(w, left + BLOCK); x++, s += across) to_[x] = *s;
                }
    });
}

double toLinear(double v) { return v <= 0.04045 ? v / 12.92 : std::pow((v + 0.055) / 1.055, 2.4); }

/** Light of 1 is the white of a normal picture, which HDR shows with 203 nits. */
double toPq(double light) {
    const double y = std::pow(std::max(0., light) * 203 / 10000, 2610. / 16384);
    return std::pow((3424. / 4096 + 2413. / 128 * y) / (1 + 2392. / 128 * y), 2523. / 32);
}

double toHlg(double light) {
    // White is 75 % of the signal, and screens raise what the camera saw to the power of 1.2.
    const double e = 0.26496256 * std::pow(std::max(0., light), 1 / 1.2);
    return e <= 1. / 12 ? std::sqrt(3 * e) : 0.17883277 * std::log(12 * e - 0.28466892) + 0.55991073;
}

template <typename T>
void blend(AVFrame* f, const std::array<int, 3>& color, int share) {
    for (int p = 0; p < 3; p++) {
        const int w = p ? f->width / 2 : f->width, c = color[p];
        inRows(p ? f->height / 2 : f->height, [&](int from, int to) {
            for (int y = from; y < to; y++) {
                T* row = rowOf<T>(f, p, y);
                for (int x = 0; x < w; x++) row[x] = T(c + (((row[x] - c) * share + (1 << 15)) >> 16));
            }
        });
    }
}

}  // namespace

FramePtr FramePool::get(AVPixelFormat format, int width, int height) {
    constexpr int ALIGN = 64;  // libswscale and NEON code may also touch a few bytes after the last row
    const int size = check(av_image_get_buffer_size(format, width, height, ALIGN), "Video frame") + ALIGN;
    auto& pool = pools_[size];
    if (!pool) pool.reset(av_buffer_pool_init(size_t(size), nullptr));
    FramePtr f = newFrame();
    f->format = format, f->width = width, f->height = height;
    if (!pool || !(f->buf[0] = av_buffer_pool_get(pool.get()))) throw std::bad_alloc();
    check(av_image_fill_arrays(f->data, f->linesize, f->buf[0]->data, format, width, height, ALIGN), "Video frame");
    return f;
}

const AVFrame* Source::firstFrame() const {
    std::call_once(firstOnce_, [this] {
        FrameDecoder decoder(*this, 1);
        const AVFrame* f = decoder.get(0);
        FramePtr first = newFrame();
        check(av_frame_copy_props(first.get(), f), "Video frame");
        first->format = f->format, first->width = f->width, first->height = f->height;
        first_ = std::move(first);
    });
    return first_.get();
}

Colors Colors::of(const Source& main) { return of(main, main.firstFrame()); }

Colors Colors::of(const Source& main, const AVFrame* first) {
    Colors c;
    const bool usual = main.images() || first->colorspace == AVCOL_SPC_RGB;
    c.curve = first->color_trc;
    c.matrix = !usual ? matrixOf(first) : c.isHdr() ? AVCOL_SPC_BT2020_NCL : AVCOL_SPC_BT709;
    c.fullRange = !usual && isFullRange(first);
    c.deep = main.bitDepth() > 8;
    return c;
}

std::array<int, 3> Colors::samplesOf(uint32_t rgb) const {
    double c[3] = {(rgb >> 16 & 255) / 255., (rgb >> 8 & 255) / 255., (rgb & 255) / 255.};
    if (isHdr()) {
        for (double& v : c) v = toLinear(v);
        // From the primaries of BT.709 to those of BT.2020.
        const double r = 0.627404 * c[0] + 0.329283 * c[1] + 0.043313 * c[2], g = 0.069097 * c[0] + 0.919540 * c[1] + 0.011362 * c[2],
                     b = 0.016391 * c[0] + 0.088013 * c[1] + 0.895595 * c[2];
        c[0] = r, c[1] = g, c[2] = b;
        for (double& v : c) v = curve == AVCOL_TRC_SMPTE2084 ? toPq(v) : toHlg(v);
    }
    const AVLumaCoefficients* k = av_csp_luma_coeffs_from_avcsp(matrix);
    if (!k) k = av_csp_luma_coeffs_from_avcsp(AVCOL_SPC_BT709);
    const double kr = av_q2d(k->cr), kb = av_q2d(k->cb), y = kr * c[0] + (1 - kr - kb) * c[1] + kb * c[2];
    const double u = (c[2] - y) / (2 * (1 - kb)), v = (c[0] - y) / (2 * (1 - kr));
    const int most = deep ? 1023 : 255, unit = deep ? 4 : 1;
    const auto level = [&](double x) { return std::clamp(int(std::lround(x)), 0, most); };
    if (fullRange) return {level(y * most), level(u * most + 128 * unit), level(v * most + 128 * unit)};
    return {level((16 + 219 * y) * unit), level((128 + 224 * u) * unit), level((128 + 224 * v) * unit)};
}

Size seenSize(const Source& source) {
    const AVCodecParameters* par = source.videoParams();
    const double aspect = av_q2d(pixelAspect(source));
    const auto even = [](double x) { return std::max(2, 2 * int(std::lround(x / 2))); };
    Size s{std::max(2, par->width / 2 * 2), std::max(2, par->height / 2 * 2)};
    if (aspect > 1) s.width = even(s.width * aspect);
    if (aspect < 1) s.height = even(s.height / aspect);
    if (source.rotation() % 180) std::swap(s.width, s.height);
    return s;
}

static Size turned(Size s, int degrees) { return degrees % 180 ? Size{s.height, s.width} : s; }

Stage::Stage(const Source& source, FrameDecoder& decoder, const Effects& effects, Size size, const Colors& colors)
    : source_(source), decoder_(decoder), effects_(effects), size_(size), seen_(turned(seenSize(source), effects.turn)), colors_(colors) {
    if (size.width < 2 || size.height < 2 || size.width % 2 || size.height % 2) throw Error("The size of the picture is not valid.");
    const auto& c = effects.crop;
    if (c.width && (c.left < 0 || c.top < 0 || c.width < 2 || c.height < 2 || c.left + c.width > seen_.width || c.top + c.height > seen_.height ||
                    (c.left | c.top | c.width | c.height) % 2))
        throw Error("The part of the picture that shall stay is not valid.");
}

FramePtr Stage::get(int n) {
    const AVFrame* decoded = decoder_.get(n);
    const int64_t time = av_rescale_q(source_.frame(n).pts - source_.frame(0).pts, source_.video()->time_base, {1, 1000000});
    FramePtr f = faded(fitted(upright(inColors(decoded))), time);
    f->colorspace = colors_.matrix;
    f->color_range = colors_.fullRange ? AVCOL_RANGE_JPEG : AVCOL_RANGE_MPEG;
    f->color_trc = colors_.curve;
    f->sample_aspect_ratio = {1, 1};
    return f;
}

/** Planes of YUV with the depth, matrix and range of the output. They keep the size of the picture and that of its colors. */
FramePtr Stage::inColors(const AVFrame* f) {
    // Another layout of the same samples, as the phone's decoder gives them, must not change how they are rounded.
    FramePtr same;
    if (const AVPixelFormat planes = decoder_.planes(); planes != AV_PIX_FMT_NONE && f->format != planes) same = inPlanes(f, planes), f = same.get();
    const AVPixFmtDescriptor* d = layoutOf(f);
    if (isPlanes(d, colors_.deep ? 10 : 8) && matrixOf(f) == colors_.matrix && isFullRange(f) == colors_.fullRange) return share(f);
    const bool gray = d->nb_components < 3;
    const AVPixelFormat to = planesOf(gray || d->log2_chroma_w, gray || d->log2_chroma_h, colors_.deep);
    if (!sws_ || f->width != width_ || f->height != height_ || f->format != format_) {
        sws_ = openScaler(f, f->width, f->height, to, SWS_BICUBIC | SWS_ACCURATE_RND, colors_.matrix, colors_.fullRange);
        width_ = f->width, height_ = f->height, format_ = f->format;
    }
    FramePtr out = pool_.get(to, f->width, f->height);
    out->chroma_location = f->chroma_location;
    check(sws_scale(sws_.get(), f->data, f->linesize, 0, f->height, out->data, out->linesize), "Converting the video");
    return out;
}

/** Turned as players do it and as the user wants it. Every sample stays as it is. */
FramePtr Stage::upright(FramePtr f) {
    const int degrees = (source_.rotation() + effects_.turn) % 360, w = std::max(2, f->width / 2 * 2), h = std::max(2, f->height / 2 * 2);
    const AVPixFmtDescriptor* d = layoutOf(f.get());
    const bool side = degrees % 180, deep = d->comp[0].depth > 8;
    if (Turn(degrees, effects_.mirrored, effects_.flipped, w, h).none()) {
        // An odd last row or column is left out, as the output has none.
        f->width = w, f->height = h;
        return f;
    }
    FramePtr out = side ? pool_.get(planesOf(d->log2_chroma_h, d->log2_chroma_w, deep), h, w) : pool_.get(static_cast<AVPixelFormat>(f->format), w, h);
    for (int p = 0; p < 3; p++) {
        const int pw = p ? w >> d->log2_chroma_w : w, ph = p ? h >> d->log2_chroma_h : h;
        const Turn turn(degrees, effects_.mirrored, effects_.flipped, pw, ph);
        if (deep) turnPlane<uint16_t>(f.get(), out.get(), p, turn, side ? ph : pw, side ? pw : ph);
        else turnPlane<uint8_t>(f.get(), out.get(), p, turn, side ? ph : pw, side ? pw : ph);
    }
    out->chroma_location = f->chroma_location;
    return out;
}

/** Where the upright picture goes: axes from the output's columns and rows to its own, and the part of the output that it fills. */
struct Stage::Place {
    Axis across, down;
    int left, top;
};

Stage::Place Stage::placeOf(int width, int height) const {
    Effects::Crop c = effects_.crop;
    if (!c.width) c = {0, 0, seen_.width, seen_.height};
    double left = c.left, top = c.top, w = c.width, h = c.height;
    int toW = size_.width, toH = size_.height;
    const double zoomW = toW / w, zoomH = toH / h;
    if (effects_.fill == Effects::Fill::Borders) {
        const double zoom = std::min(zoomW, zoomH);
        toW = std::clamp(2 * int(std::lround(w * zoom / 2)), 2, size_.width);
        toH = std::clamp(2 * int(std::lround(h * zoom / 2)), 2, size_.height);
    } else if (effects_.fill == Effects::Fill::Cut) {
        const double zoom = std::max(zoomW, zoomH), goneW = w - toW / zoom, goneH = h - toH / zoom;
        left += goneW / 2, top += goneH / 2, w -= goneW, h -= goneH;
        // Without a change of size, the samples stay as they are, and colors belong to pairs of them.
        if (zoom == 1) left = 2 * std::floor(left / 2), top = 2 * std::floor(top / 2);
    }
    // The stored picture may have pixels that are not square.
    const double pw = double(width) / seen_.width, ph = double(height) / seen_.height;
    Place p{{w * pw / toW, left * pw, 0, 0, toW}, {h * ph / toH, top * ph, 0, 0, toH}, (size_.width - toW) / 4 * 2, (size_.height - toH) / 4 * 2};
    p.across.low = std::clamp(int(std::floor(c.left * pw)), 0, width - 1), p.down.low = std::clamp(int(std::floor(c.top * ph)), 0, height - 1);
    p.across.high = std::clamp(int(std::ceil((c.left + c.width) * pw)), p.across.low + 1, width);
    p.down.high = std::clamp(int(std::ceil((c.top + c.height) * ph)), p.down.low + 1, height);
    return p;
}

/**
 * The same axis for color samples. half says whether the source has one for each two of brightness, as the output does, and
 * place where they lie in the source and in the output.
 */
static Axis colorAxis(const Axis& a, bool half, double place) {
    const int step = half ? 2 : 1;
    Axis c = a;
    c.count = a.count / 2;
    c.scale = a.scale * 2 / step;
    c.shift = (a.scale * (place + 0.5) + a.shift - 0.5 - (half ? place : 0)) / step + 0.5 - 0.5 * c.scale;
    c.low = a.low / step;
    c.high = std::max(c.low + 1, (a.high + step - 1) / step);
    return c;
}

FramePtr Stage::fitted(FramePtr f) {
    const Place place = placeOf(f->width, f->height);
    const AVPixFmtDescriptor* d = layoutOf(f.get());
    const bool deep = d->comp[0].depth > 8;
    const bool whole = place.across.exact() && place.down.exact() && place.across.count == size_.width && place.down.count == size_.height;
    if (whole && d->log2_chroma_w && d->log2_chroma_h) {
        // Nothing but a part of the picture, so it can stay where it is.
        const int left = int(place.across.shift), top = int(place.down.shift), bytes = deep ? 2 : 1;
        f->width = size_.width, f->height = size_.height;
        for (int p = 0; p < 3; p++) f->data[p] += int64_t(p ? top / 2 : top) * f->linesize[p] + int64_t(p ? left / 2 : left) * bytes;
        return f;
    }
    // Turning moves the colors as well.
    const int degrees = (source_.rotation() + effects_.turn) % 360;
    auto [x, y] = colorPlace(f.get());
    if (degrees == 90) std::swap(x, y), x = 1 - x;
    if (degrees == 180) x = 1 - x, y = 1 - y;
    if (degrees == 270) std::swap(x, y), y = 1 - y;
    if (effects_.mirrored) x = 1 - x;
    if (effects_.flipped) y = 1 - y;
    if (!d->log2_chroma_w) x = 0;
    if (!d->log2_chroma_h) y = 0.5;
    across_[0].prepare(place.across), down_[0].prepare(place.down);
    across_[1].prepare(colorAxis(place.across, d->log2_chroma_w, x)), down_[1].prepare(colorAxis(place.down, d->log2_chroma_h, y));

    FramePtr out = pool_.get(planesOf(true, true, deep), size_.width, size_.height);
    const std::array<int, 3> border = colors_.samplesOf(0);
    for (int p = 0; p < 3; p++) {
        const Weights &across = across_[p > 0], &down = down_[p > 0];
        const int left = p ? place.left / 2 : place.left, top = p ? place.top / 2 : place.top, bytes = deep ? 2 : 1;
        const int w = p ? size_.width / 2 : size_.width, h = p ? size_.height / 2 : size_.height;
        const auto fill = [&](int y, int from, int to) {
            if (deep) std::fill(rowOf<uint16_t>(out.get(), p, y) + from, rowOf<uint16_t>(out.get(), p, y) + to, uint16_t(border[p]));
            else memset(out->data[p] + int64_t(y) * out->linesize[p] + from, border[p], size_t(to - from));
        };
        for (int y = 0; y < h; y++) {
            if (y < top || y >= top + down.count()) fill(y, 0, w);
            else fill(y, 0, left), fill(y, left + across.count(), w);
        }
        uint8_t* corner = out->data[p] + int64_t(top) * out->linesize[p] + int64_t(left) * bytes;
        inRows(down.count(), [&](int from, int to) {
            (deep ? resample<uint16_t> : resample<uint8_t>)(f->data[p], f->linesize[p], across, down, corner, out->linesize[p], deep ? 10 : 8, from, to);
        });
    }
    out->chroma_location = f->chroma_location;
    return out;
}

FramePtr Stage::faded(FramePtr f, int64_t time) {
    // 65536 is all of the picture.
    const auto apply = [&](const Effects::Fade& fade, bool in) {
        if (!fade.on()) return;
        const double done = std::clamp(double(time - fade.from) / double(fade.to - fade.from), 0., 1.);
        const int share = int(std::lround((in ? done : 1 - done) * 65536));
        if (share == 65536) return;
        if (!av_frame_is_writable(f.get())) {
            FramePtr own = pool_.get(static_cast<AVPixelFormat>(f->format), f->width, f->height);
            own->chroma_location = f->chroma_location;
            check(av_frame_copy(own.get(), f.get()), "Video frame");
            f = std::move(own);
        }
        const auto color = colors_.samplesOf(fade.color);
        if (colors_.deep) blend<uint16_t>(f.get(), color, share);
        else blend<uint8_t>(f.get(), color, share);
    };
    apply(effects_.fadeIn, true);
    apply(effects_.fadeOut, false);
    return f;
}

template <typename T, int SHIFT>
static void interleave(const AVFrame* f, AVFrame* out) {
    inRows(f->height / 2, [&](int from, int to) {
        for (int y = 2 * from; y < 2 * to; y++) {
            const T* s = rowOf<T>(f, 0, y);
            T* d = rowOf<T>(out, 0, y);
            for (int x = 0; x < f->width; x++) d[x] = T(s[x] << SHIFT);
        }
        for (int y = from; y < to; y++) {
            const T *u = rowOf<T>(f, 1, y), *v = rowOf<T>(f, 2, y);
            T* d = rowOf<T>(out, 1, y);
            for (int x = 0; x < f->width / 2; x++) d[2 * x] = T(u[x] << SHIFT), d[2 * x + 1] = T(v[x] << SHIFT);
        }
    });
}

FramePtr packed(FramePtr f, AVPixelFormat format, FramePool& pool) {
    if (f->format == format || (f->format == AV_PIX_FMT_YUVJ420P && format == AV_PIX_FMT_YUV420P)) {
        f->format = format;
        return f;
    }
    FramePtr out = pool.get(format, f->width, f->height);
    check(av_frame_copy_props(out.get(), f.get()), "Video frame");
    if (format == AV_PIX_FMT_NV12) interleave<uint8_t, 0>(f.get(), out.get());
    else if (format == AV_PIX_FMT_P010) interleave<uint16_t, 6>(f.get(), out.get());
    else throw Error("This pixel format cannot be converted.");
    return out;
}
