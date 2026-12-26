// SPDX-License-Identifier: GPL-3.0-or-later
#include "layers.h"

#include <algorithm>
#include <cmath>
#include <cstring>

#include "crew.h"
#include "images.h"
#include "resample.h"

extern "C" {
#include <libavutil/pixdesc.h>
}

namespace {

template <typename T>
T* rowOf(const AVFrame* f, int plane, int y) {
    return reinterpret_cast<T*>(f->data[plane] + int64_t(y) * f->linesize[plane]);
}

int even(double x) { return 2 * int(std::lround(x / 2)); }

/** Each square of the box gets the mean of its samples. Those at the right and lower edge may be smaller. */
template <typename T>
void pixelate(AVFrame* f, int p, const Box& b, int across, int down) {
    for (int top = b.top; top < b.bottom; top += down)
        for (int left = b.left; left < b.right; left += across) {
            const int right = std::min(b.right, left + across), bottom = std::min(b.bottom, top + down), count = (right - left) * (bottom - top);
            int64_t sum = 0;
            for (int y = top; y < bottom; y++) for (int x = left; x < right; x++) sum += rowOf<T>(f, p, y)[x];
            const T mean = T((sum + count / 2) / count);
            for (int y = top; y < bottom; y++) std::fill(rowOf<T>(f, p, y) + left, rowOf<T>(f, p, y) + right, mean);
        }
}

/** Each sample of the box gets those just outside of it, the nearer the more: the sides that the picture has. */
template <typename T>
void fillFromEdges(AVFrame* f, int p, const Box& b, int width, int height) {
    const bool hasLeft = b.left > 0, hasRight = b.right < width, hasTop = b.top > 0, hasBottom = b.bottom < height;
    if (!hasLeft && !hasRight && !hasTop && !hasBottom) return;
    // The edges, before the box changes.
    std::vector<int> left(b.bottom - b.top), right(left.size()), top(b.right - b.left), bottom(top.size());
    for (int y = b.top; y < b.bottom; y++) {
        if (hasLeft) left[y - b.top] = rowOf<T>(f, p, y)[b.left - 1];
        if (hasRight) right[y - b.top] = rowOf<T>(f, p, y)[b.right];
    }
    for (int x = b.left; x < b.right; x++) {
        if (hasTop) top[x - b.left] = rowOf<T>(f, p, b.top - 1)[x];
        if (hasBottom) bottom[x - b.left] = rowOf<T>(f, p, b.bottom)[x];
    }
    inRows(b.bottom - b.top, [&](int from, int to) {
        for (int j = from; j < to; j++) {
            T* row = rowOf<T>(f, p, b.top + j);
            for (int i = 0; i < b.right - b.left; i++) {
                double sum = 0, weights = 0;
                const auto add = [&](bool has, int value, int distance) {
                    const double weight = 1. / distance;
                    if (has) sum += value * weight, weights += weight;
                };
                add(hasLeft, left[j], i + 1), add(hasRight, right[j], b.right - b.left - i);
                add(hasTop, top[i], j + 1), add(hasBottom, bottom[i], b.bottom - b.top - j);
                row[b.left + i] = T(std::lround(sum / weights));
            }
        }
    });
}

double distanceToLine(double px, double py, double ax, double ay, double bx, double by) {
    const double dx = bx - ax, dy = by - ay, length = dx * dx + dy * dy;
    const double t = length > 0 ? std::clamp(((px - ax) * dx + (py - ay) * dy) / length, 0., 1.) : 0;
    return std::hypot(px - ax - t * dx, py - ay - t * dy);
}

}  // namespace

Effects::Area turnedArea(const Effects::Area& a, int turn, bool mirrored, bool flipped) {
    Effects::Area t = a;
    if (turn == 90) t.left = 1 - a.top - a.height, t.top = a.left, t.width = a.height, t.height = a.width;
    if (turn == 180) t.left = 1 - a.left - a.width, t.top = 1 - a.top - a.height;
    if (turn == 270) t.left = a.top, t.top = 1 - a.left - a.width, t.width = a.height, t.height = a.width;
    if (mirrored) t.left = 1 - t.left - t.width;
    if (flipped) t.top = 1 - t.top - t.height;
    return t;
}

Box boxOf(const Effects::Area& a, int width, int height, int hs, int vs) {
    const int across = 1 << hs, down = 1 << vs;
    // The nearest place, so that the same area of a turned picture has the same samples.
    const auto at = [](double x, int all, int step) { return std::clamp(int(std::lround(x * all / step)) * step, 0, all); };
    return {at(a.left, width, across), at(a.top, height, down), at(a.left + a.width, width, across), at(a.top + a.height, height, down)};
}

int squareOf(int shorter) { return std::max(8, shorter / 80 * 2); }
int reachOf(int shorter) { return std::max(3, shorter / 60); }

void hideAreas(AVFrame* f, const std::vector<Effects::Area>& areas, int turn, bool mirrored, bool flipped) {
    const AVPixFmtDescriptor* d = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(f->format));
    const bool deep = d->comp[0].depth > 8;
    const int shorter = std::min(f->width, f->height), square = squareOf(shorter), reach = reachOf(shorter);
    for (const auto& area : areas) {
        const Box luma = boxOf(turnedArea(area, turn, mirrored, flipped), f->width, f->height, d->log2_chroma_w, d->log2_chroma_h);
        if (luma.right <= luma.left || luma.bottom <= luma.top) continue;
        for (int p = 0; p < 3; p++) {
            const int hs = p ? d->log2_chroma_w : 0, vs = p ? d->log2_chroma_h : 0;
            const Box b{luma.left >> hs, luma.top >> vs, luma.right >> hs, luma.bottom >> vs};
            const int bytes = deep ? 2 : 1;
            switch (area.how) {
                case Effects::Area::How::Blur:
                    (deep ? blur<uint16_t> : blur<uint8_t>)(f->data[p] + int64_t(b.top) * f->linesize[p] + int64_t(b.left) * bytes, f->linesize[p], b.right - b.left,
                                                           b.bottom - b.top, std::max(1, reach >> hs));
                    break;
                case Effects::Area::How::Pixelate:
                    if (deep) pixelate<uint16_t>(f, p, b, square >> hs, square >> vs);
                    else pixelate<uint8_t>(f, p, b, square >> hs, square >> vs);
                    break;
                case Effects::Area::How::Fill:
                    if (deep) fillFromEdges<uint16_t>(f, p, b, f->width >> hs, f->height >> vs);
                    else fillFromEdges<uint8_t>(f, p, b, f->width >> hs, f->height >> vs);
                    break;
            }
        }
    }
}

int Layer::coverOf(double distance, double thickness) { return int(std::lround(std::clamp(thickness / 2 + 0.5 - distance, 0., 1.) * COVERED)); }

Layer Layer::drawing(const Effects::Drawing& d, Size output, const Colors& colors) {
    const int W = output.width, H = output.height, shorter = std::min(W, H);
    const double thick = std::max(1., d.thickness * shorter / 1000.);
    using Point = std::pair<double, double>;
    std::vector<Point> points;
    for (const auto& [x, y] : d.points) points.emplace_back(x * W, y * H);
    std::vector<std::pair<Point, Point>> lines;
    const auto chain = [&](const std::vector<Point>& ps, bool closed) {
        for (size_t i = 0; i + 1 < ps.size(); i++) lines.emplace_back(ps[i], ps[i + 1]);
        if (closed && ps.size() > 2) lines.emplace_back(ps.back(), ps.front());
    };
    const Point a = points.front(), b = points.size() > 1 ? points[1] : points.front();
    switch (d.kind) {
        case Effects::Drawing::Kind::Line: chain({a, b}, false); break;
        case Effects::Drawing::Kind::Arrow: {
            chain({a, b}, false);
            const double dx = a.first - b.first, dy = a.second - b.second, length = std::hypot(dx, dy);
            if (length > 0) {
                const double head = std::min(length, std::max(3 * thick, shorter * 0.03)), angle = 25 * M_PI / 180;
                for (const double turn : {angle, -angle}) {
                    const double ux = (dx * std::cos(turn) - dy * std::sin(turn)) / length, uy = (dx * std::sin(turn) + dy * std::cos(turn)) / length;
                    chain({b, {b.first + head * ux, b.second + head * uy}}, false);
                }
            }
            break;
        }
        case Effects::Drawing::Kind::Box: chain({a, {b.first, a.second}, b, {a.first, b.second}}, true); break;
        case Effects::Drawing::Kind::Oval: {
            std::vector<Point> around;
            const double cx = (a.first + b.first) / 2, cy = (a.second + b.second) / 2, rx = std::abs(b.first - a.first) / 2, ry = std::abs(b.second - a.second) / 2;
            for (int i = 0; i < 96; i++) around.emplace_back(cx + rx * std::cos(i * M_PI / 48), cy + ry * std::sin(i * M_PI / 48));
            chain(around, true);
            break;
        }
        case Effects::Drawing::Kind::Free: chain(points, false); break;
    }
    Layer l;
    l.span = d.span;
    l.color_ = colors.samplesOf(d.color);
    const double reach = thick / 2 + 1;
    double x0 = W, y0 = H, x1 = 0, y1 = 0;
    for (const auto& [p, q] : lines)
        x0 = std::min({x0, p.first, q.first}), x1 = std::max({x1, p.first, q.first}), y0 = std::min({y0, p.second, q.second}), y1 = std::max({y1, p.second, q.second});
    l.left_ = std::clamp(int(std::floor((x0 - reach) / 2)) * 2, 0, W), l.top_ = std::clamp(int(std::floor((y0 - reach) / 2)) * 2, 0, H);
    l.width_ = std::clamp(int(std::ceil((x1 + reach) / 2)) * 2, 0, W) - l.left_, l.height_ = std::clamp(int(std::ceil((y1 + reach) / 2)) * 2, 0, H) - l.top_;
    if (l.width_ <= 0 || l.height_ <= 0) {
        l.width_ = l.height_ = 0;
        return l;
    }
    l.cover_.assign(size_t(l.width_) * l.height_, 0);
    for (const auto& [p, q] : lines) {
        const int left = std::max(l.left_, int(std::floor(std::min(p.first, q.first) - reach))), right = std::min(l.left_ + l.width_, int(std::ceil(std::max(p.first, q.first) + reach)));
        const int top = std::max(l.top_, int(std::floor(std::min(p.second, q.second) - reach))), bottom = std::min(l.top_ + l.height_, int(std::ceil(std::max(p.second, q.second) + reach)));
        for (int y = top; y < bottom; y++)
            for (int x = left; x < right; x++) {
                uint16_t& c = l.cover_[size_t(y - l.top_) * l.width_ + (x - l.left_)];
                c = uint16_t(std::max<int>(c, coverOf(distanceToLine(x + 0.5, y + 0.5, p.first, p.second, q.first, q.second), thick)));
            }
    }
    l.colorCover_.resize(size_t(l.width_ / 2) * (l.height_ / 2));
    for (int y = 0; y < l.height_ / 2; y++)
        for (int x = 0; x < l.width_ / 2; x++) {
            const uint16_t* c = &l.cover_[size_t(2 * y) * l.width_ + 2 * x];
            l.colorCover_[size_t(y) * (l.width_ / 2) + x] = uint16_t((c[0] + c[1] + c[l.width_] + c[l.width_ + 1] + 2) / 4);
        }
    return l;
}

Layer Layer::shares(int left, int top, int width, int height, const uint8_t* alpha, int stride, int opacity, uint32_t rgb, Size output,
                    const Colors& colors) {
    Layer l;
    l.color_ = colors.samplesOf(rgb);
    const int x0 = std::clamp(left, 0, output.width) & ~1, y0 = std::clamp(top, 0, output.height) & ~1;
    const int x1 = std::min((std::clamp(left + width, 0, output.width) + 1) & ~1, output.width);
    const int y1 = std::min((std::clamp(top + height, 0, output.height) + 1) & ~1, output.height);
    if (x1 <= x0 || y1 <= y0 || opacity <= 0) return l;
    l.left_ = x0, l.top_ = y0, l.width_ = x1 - x0, l.height_ = y1 - y0;
    l.cover_.assign(size_t(l.width_) * l.height_, 0);
    for (int y = std::max(y0, top); y < std::min(y1, top + height); y++)
        for (int x = std::max(x0, left); x < std::min(x1, left + width); x++)
            l.cover_[size_t(y - y0) * l.width_ + (x - x0)] = uint16_t((alpha[size_t(y - top) * stride + (x - left)] * opacity * COVERED + 255 * 255 / 2) / (255 * 255));
    l.colorCover_.resize(size_t(l.width_ / 2) * (l.height_ / 2));
    for (int y = 0; y < l.height_ / 2; y++)
        for (int x = 0; x < l.width_ / 2; x++) {
            const uint16_t* c = &l.cover_[size_t(2 * y) * l.width_ + 2 * x];
            l.colorCover_[size_t(y) * (l.width_ / 2) + x] = uint16_t((c[0] + c[1] + c[l.width_] + c[l.width_ + 1] + 2) / 4);
        }
    return l;
}

Layer Layer::picture(const Effects::Picture& p, Size output, const Colors& colors) {
    const FramePtr whole = readPicture(p.file);
    const int W = output.width, H = output.height;
    const int w = std::max(2, even(p.width * W)), h = std::max(2, even(double(w) * whole->height / whole->width));
    const int left = even(p.left * W), top = even(p.top * H);
    Layer l;
    l.span = p.span;
    l.left_ = std::clamp(left, 0, W), l.top_ = std::clamp(top, 0, H);
    l.width_ = std::clamp(left + w, 0, W) - l.left_, l.height_ = std::clamp(top + h, 0, H) - l.top_;
    if (l.width_ <= 0 || l.height_ <= 0) {
        l.width_ = l.height_ = 0;
        return l;
    }
    FramePtr rgba = newFrame();
    rgba->format = AV_PIX_FMT_RGBA, rgba->width = w, rgba->height = h;
    check(av_frame_get_buffer(rgba.get(), 0), "Picture");
    const SwsPtr sws = openScaler(whole.get(), w, h, AV_PIX_FMT_RGBA, SWS_BICUBIC | SWS_ACCURATE_RND | SWS_FULL_CHR_H_INT | SWS_FULL_CHR_H_INP);
    check(sws_scale(sws.get(), whole->data, whole->linesize, 0, whole->height, rgba->data, rgba->linesize), "Fitting a picture");
    const bool deep = colors.deep;
    l.samples_ = newFrame();
    l.samples_->format = deep ? AV_PIX_FMT_YUV420P10 : AV_PIX_FMT_YUV420P, l.samples_->width = l.width_, l.samples_->height = l.height_;
    check(av_frame_get_buffer(l.samples_.get(), 0), "Picture");
    l.cover_.resize(size_t(l.width_) * l.height_);
    l.colorCover_.resize(size_t(l.width_ / 2) * (l.height_ / 2));
    const int most = deep ? 1023 : 255, dx = l.left_ - left, dy = l.top_ - top;
    const auto level = [&](double v) { return std::clamp(int(std::lround(v)), 0, most); };
    inRows(l.height_ / 2, [&](int from, int to) {
        for (int cy = from; cy < to; cy++)
            for (int cx = 0; cx < l.width_ / 2; cx++) {
                double u = 0, v = 0, us = 0, vs = 0, weights = 0;
                int covers = 0;
                for (int j = 0; j < 2; j++)
                    for (int i = 0; i < 2; i++) {
                        const int x = 2 * cx + i, y = 2 * cy + j;
                        const uint8_t* px = rgba->data[0] + int64_t(y + dy) * rgba->linesize[0] + int64_t(x + dx) * 4;
                        const auto s = colors.levelsOf(px[0] / 255., px[1] / 255., px[2] / 255.);
                        const int cover = int(std::lround(px[3] / 255. * p.opacity / 100. * COVERED));
                        if (deep) rowOf<uint16_t>(l.samples_.get(), 0, y)[x] = uint16_t(level(s[0]));
                        else rowOf<uint8_t>(l.samples_.get(), 0, y)[x] = uint8_t(level(s[0]));
                        l.cover_[size_t(y) * l.width_ + x] = uint16_t(cover);
                        covers += cover, u += s[1] * px[3], v += s[2] * px[3], weights += px[3], us += s[1], vs += s[2];
                    }
                // The colors of what is seen; where nothing is, those of all.
                const double cu = weights > 0 ? u / weights : us / 4, cv = weights > 0 ? v / weights : vs / 4;
                if (deep) rowOf<uint16_t>(l.samples_.get(), 1, cy)[cx] = uint16_t(level(cu)), rowOf<uint16_t>(l.samples_.get(), 2, cy)[cx] = uint16_t(level(cv));
                else rowOf<uint8_t>(l.samples_.get(), 1, cy)[cx] = uint8_t(level(cu)), rowOf<uint8_t>(l.samples_.get(), 2, cy)[cx] = uint8_t(level(cv));
                l.colorCover_[size_t(cy) * (l.width_ / 2) + cx] = uint16_t((covers + 2) / 4);
            }
    });
    return l;
}

template <typename T>
void Layer::putOn(AVFrame* f) const {
    for (int p = 0; p < 3; p++) {
        const int half = p ? 1 : 0, w = width_ >> half, h = height_ >> half, stride = width_ >> half;
        const std::vector<uint16_t>& cover = p ? colorCover_ : cover_;
        inRows(h, [&](int from, int to) {
            for (int y = from; y < to; y++) {
                T* row = rowOf<T>(f, p, (top_ >> half) + y) + (left_ >> half);
                const T* own = samples_ ? rowOf<const T>(samples_.get(), p, y) : nullptr;
                const uint16_t* c = cover.data() + size_t(y) * stride;
                for (int x = 0; x < w; x++)
                    if (c[x]) {
                        const int to_ = own ? own[x] : color_[p];
                        row[x] = T(row[x] + (((to_ - row[x]) * c[x] + COVERED / 2) >> BITS));
                    }
            }
        });
    }
}

void Layer::put(AVFrame* f) const {
    if (!width_) return;
    if (f->format == AV_PIX_FMT_YUV420P10) putOn<uint16_t>(f);
    else putOn<uint8_t>(f);
}
