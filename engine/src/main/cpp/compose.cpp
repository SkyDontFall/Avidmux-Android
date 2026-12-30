// SPDX-License-Identifier: GPL-3.0-or-later
#include "compose.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <locale>
#include <sstream>

#include "animated.h"
#include "crew.h"
#include "images.h"
#include "text.h"
#include "tone.h"

extern "C" {
#include <libavutil/csp.h>
}

double LayerPlan::valueAt(const Moving& m, int64_t time) {
    const auto next = std::find_if(m.begin(), m.end(), [&](const Point& p) { return p.at > time; });
    if (next == m.end()) return m.back().value;
    if (next == m.begin()) return m.front().value;
    const Point &from = *std::prev(next), &to = *next;
    double share = double(time - from.at) / double(to.at - from.at);
    switch (from.easing) {
        case Easing::Even: break;
        case Easing::Start: share = share * share; break;
        case Easing::End: share = share * (2 - share); break;
        case Easing::Both: share = share * share * (3 - 2 * share);
    }
    return from.value + (to.value - from.value) * share;
}

static bool stays(const LayerPlan::Moving& m) {
    return std::all_of(m.begin(), m.end(), [&](const LayerPlan::Point& p) { return p.value == m[0].value; });
}

bool LayerPlan::moves() const {
    return kind == Kind::Video || kind == Kind::Animation || !(stays(x) && stays(y) && stays(scale) && stays(turn) && stays(opacity));
}

bool LayerPlans::changeWithin(int64_t from, int64_t to) const {
    return std::any_of(layers.begin(), layers.end(), [&](const LayerPlan& l) {
        const int64_t end = l.start + l.length;
        return l.start < to && end > from && (l.moves() || l.start > from || end < to);
    });
}

LayerPlans LayerPlans::parse(const std::string& text, std::vector<Segment> videos) {
    LayerPlans all{std::move(videos), {}};
    std::istringstream lines(text);
    for (std::string line; std::getline(lines, line);) {
        std::istringstream in(line);
        in.imbue(std::locale::classic());
        const auto fail = [&] { return Error("This layer cannot be read: " + line.substr(0, 80)); };
        const auto part = [&](LayerPlan::Part& p) {
            in >> p.left >> p.top >> p.width >> p.height;
            if (!in || !(p.width > 0 && p.height > 0 && p.left >= 0 && p.top >= 0 && p.left + p.width <= 1.0001 && p.top + p.height <= 1.0001)) throw fail();
        };
        const auto rest = [&] {
            std::string s;
            std::getline(in >> std::ws, s);
            if (s.empty()) throw fail();
            in.clear();
            return s;
        };
        std::string name;
        if (!(in >> name)) continue;
        if (name == "layer") {
            LayerPlan l;
            int kind = -1, blend = -1;
            in >> kind >> l.start >> l.length >> blend;
            if (!in || kind < 0 || kind > 3 || blend < 0 || blend > 3 || l.start < 0 || l.length <= 0) throw fail();
            l.kind = static_cast<LayerPlan::Kind>(kind), l.blend = static_cast<LayerPlan::Blend>(blend);
            all.layers.push_back(std::move(l));
            continue;
        }
        if (all.layers.empty()) throw fail();
        LayerPlan& l = all.layers.back();
        if (name == "video") {
            if (!(in >> l.segment) || l.segment >= all.videos.size()) throw fail();
        } else if (name == "file") l.file = rest();
        else if (name == "repeats") l.repeats = true;
        else if (name == "text") l.text = Effects::parse(line).texts.at(0);
        else if (name == "crop") part(l.crop);
        else if (name == "key") {
            LayerPlan::Key k{};
            in >> k.color >> k.strength >> k.softness;
            if (!in) throw fail();
            // Without a matrix, the line ends here.
            if (in >> std::ws && !in.eof() && (!(in >> k.red >> k.blue) || k.red <= 0 || k.blue <= 0 || k.red + k.blue >= 1)) throw fail();
            in.clear();
            l.key = k;
        } else if (name == "mask") {
            LayerPlan::Mask m{};
            int shape = -1;
            in >> shape >> m.softness;
            if (!in || shape < 0 || shape > 2) throw fail();
            m.shape = static_cast<LayerPlan::Mask::Shape>(shape);
            part(m.box);
            l.mask = m;
        } else if (auto* m = name == "x" ? &l.x : name == "y" ? &l.y : name == "scale" ? &l.scale : name == "turn" ? &l.turn : name == "opacity" ? &l.opacity : nullptr) {
            m->clear();
            int easing = 0;
            for (LayerPlan::Point p; in >> p.at >> p.value >> easing;) {
                if (easing < 0 || easing > 3 || !std::isfinite(p.value) || (!m->empty() && m->back().at >= p.at)) throw fail();
                p.easing = static_cast<LayerPlan::Easing>(easing);
                m->push_back(p);
            }
            if (m->empty() || !in.eof()) throw fail();
            in.clear();
        } else throw fail();
        if (in.fail()) throw fail();
    }
    for (const LayerPlan& l : all.layers) {
        const bool file = l.kind == LayerPlan::Kind::Image || l.kind == LayerPlan::Kind::Animation;
        if ((file && l.file.empty()) || (l.kind == LayerPlan::Kind::Video && all.videos.empty()) || (l.kind == LayerPlan::Kind::Text && l.text.text.empty()) ||
            std::any_of(l.scale.begin(), l.scale.end(), [](const LayerPlan::Point& p) { return p.value < 0.001 || p.value > 100; }) ||
            std::any_of(l.opacity.begin(), l.opacity.end(), [](const LayerPlan::Point& p) { return p.value < 0 || p.value > 100; }) ||
            std::any_of(l.x.begin(), l.x.end(), [](const LayerPlan::Point& p) { return std::abs(p.value) > 100; }) ||
            std::any_of(l.y.begin(), l.y.end(), [](const LayerPlan::Point& p) { return std::abs(p.value) > 100; }))
            throw Error("A layer is not valid.");
    }
    return all;
}

namespace {

template <typename T>
T* rowOf(const AVFrame* f, int plane, int y) {
    return reinterpret_cast<T*>(f->data[plane] + int64_t(y) * f->linesize[plane]);
}

int even(double v) { return 2 * int(std::lround(v / 2)); }

/** The samples of an output as numbers: brightness from 0 to 1, and colors from -0.5 to 0.5. */
struct Scale {
    float black, white, middle, color;  // white and color count from black and from the middle
    float kr, kb;
    int most;

    explicit Scale(const Colors& c) {
        const float unit = c.deep ? 4 : 1;
        most = c.deep ? 1023 : 255;
        black = c.fullRange ? 0 : 16 * unit, white = c.fullRange ? float(most) : 219 * unit;
        middle = 128 * unit, color = c.fullRange ? float(most) : 224 * unit;
        const AVLumaCoefficients* k = av_csp_luma_coeffs_from_avcsp(c.matrix);
        if (!k) k = av_csp_luma_coeffs_from_avcsp(AVCOL_SPC_BT709);
        kr = float(av_q2d(k->cr)), kb = float(av_q2d(k->cb));
    }
    void toRgb(float y, float u, float v, float* rgb) const {
        rgb[0] = y + 2 * (1 - kr) * v, rgb[2] = y + 2 * (1 - kb) * u;
        rgb[1] = (y - kr * rgb[0] - kb * rgb[2]) / (1 - kr - kb);
    }
};

float smoothly(float v) {
    v = std::clamp(v, 0.f, 1.f);
    return v * v * (3 - 2 * v);
}

/** How much of a layer its mask leaves at a place of it, counted in pixels of the output from its upper left corner. */
struct MaskShape {
    using Shape = LayerPlan::Mask::Shape;
    Shape shape;
    float left, top, right, bottom, soft;

    MaskShape(const LayerPlan::Mask& m, double width, double height)
        : shape(m.shape), left(float(m.box.left * width)), top(float(m.box.top * height)), right(float((m.box.left + m.box.width) * width)),
          bottom(float((m.box.top + m.box.height) * height)), soft(float(m.softness) / 100) {}

    /** The edge lies within the box. A hard one is as wide as a pixel, so that it has no steps. */
    static float edge(float inside, float wide) { return wide > 1 ? smoothly(inside / wide) : std::clamp(inside + 0.5f, 0.f, 1.f); }

    float at(float x, float y) const {
        const float rx = (right - left) / 2, ry = (bottom - top) / 2, shorter = std::min(rx, ry);
        if (shape == Shape::Rectangle) return edge(std::min(x - left, right - x), soft * shorter) * edge(std::min(y - top, bottom - y), soft * shorter);
        const float u = (x - left) / rx - 1, v = (y - top) / ry - 1, r2 = u * u + v * v;
        if (shape == Shape::Vignette) return r2 < 1 ? std::pow(1 - r2, 0.5f + 2 * soft) : 0;
        const float r = std::sqrt(r2);
        if (soft * shorter > 1) return smoothly((1 - r) / soft);
        // How far it is to the line, nearly.
        return r < 0.01f ? 1 : edge((1 - r) * r / std::hypot(u / rx, v / ry), 0);
    }
};

float blended(LayerPlan::Blend how, float below, float above) {
    // Light above white is only in HDR. It must not turn darker where the formulas expect that there is none.
    const float b = std::min(below, 1.f), a = std::min(above, 1.f);
    switch (how) {
        case LayerPlan::Blend::Multiply: return below * above;
        case LayerPlan::Blend::Screen: return below + above - b * a;
        case LayerPlan::Blend::Overlay: return (b <= 0.5f ? 2 * b * a : 1 - 2 * (1 - b) * (1 - a)) + below - b;
        default: return above;
    }
}

/** Multiplies the colors with alpha. */
void premultiply(AVFrame* rgba) {
    inRows(rgba->height, [&](int from, int to) {
        for (int y = from; y < to; y++) {
            uint8_t* p = rowOf<uint8_t>(rgba, 0, y);
            for (int x = 0; x < rgba->width; x++, p += 4)
                if (p[3] < 255) for (int c = 0; c < 3; c++) p[c] = uint8_t((p[c] * p[3] + 127) / 255);
        }
    });
}

}  // namespace

/** Levels of HDR as those of a normal picture with the same light, where white is 1 and more is possible, and back. */
class Compositor::Curves {
public:
    explicit Curves(AVColorTransferCharacteristic curve) {
        for (int i = 0; i <= STEPS; i++) {
            normal_[i] = float(std::pow(hdrLight(curve, double(i) / STEPS), 1 / GAMMA));
            level_[i] = float(hdrLevel(curve, std::pow(MOST * i / STEPS, GAMMA)));
        }
    }
    float blend(LayerPlan::Blend how, float below, float above) const {
        // Very strong colors can have a red, green or blue above all light that there is. That much is added again, or a blend that changes nothing would change them.
        const float over = std::max(0.f, below - 1), a = at(normal_, std::min(above, 1.f));
        return at(level_, blended(how, at(normal_, below - over), a) / float(MOST)) + (how == LayerPlan::Blend::Multiply ? over * std::clamp(a, 0.f, 1.f) : over);
    }

private:
    static constexpr int STEPS = 1 << 14;
    static constexpr double GAMMA = 2.4, MOST = 5.2;  // 10000 nits
    static float at(const std::vector<float>& table, float share) {
        // The other half of the curve, for those below 0.
        const float place = std::abs(share) * STEPS;
        const int i = std::min(int(place), STEPS - 1);
        return std::copysign(table[i] + (table[i + 1] - table[i]) * (place - float(i)), share);
    }
    std::vector<float> normal_ = std::vector<float>(STEPS + 1), level_ = std::vector<float>(STEPS + 1);
};

/**
 * A picture with transparency, in YUV 4:2:0 with the depth of the output: the samples multiplied with alpha, and in cover alpha itself, for brightness in the
 * first plane and for color in the second one. Where alpha is full, the samples are those of the picture.
 */
struct Compositor::Sheet {
    FramePtr color, cover;
};

/** What a layer shows. */
struct Compositor::Content {
    using Kind = LayerPlan::Kind;

    Content(const LayerPlan& l, const std::vector<Segment>& videos, Size output, const Colors& colors)
        : plan(l), colors_(colors), format_(colors.deep ? AV_PIX_FMT_YUV420P10 : AV_PIX_FMT_YUV420P) {
        still = stays(l.x) && stays(l.y) && stays(l.scale) && stays(l.turn) && l.turn[0].value == 0;
        const double most = std::max_element(l.scale.begin(), l.scale.end(), [](const auto& a, const auto& b) { return a.value < b.value; })->value;
        if (l.kind == Kind::Text) {
            // Letters larger than this are drawn smaller and made larger.
            const double scale = std::min(most, std::max(1., 4096. / std::max(output.width, output.height)));
            still = still && scale == most;
            rgba_ = TextLayer::picture(l.text, output, scale);
            width = rgba_->width, height = rgba_->height;
            shownWidth = width / scale, shownHeight = height / scale;
        } else {
            Size own;
            if (l.kind == Kind::Video) {
                segment_ = &videos.at(l.segment);
                if (segment_->first < 0 || segment_->last < segment_->first || segment_->last >= segment_->source->frameCount()) throw Error("The range of a layer is not valid.");
                segment_->motion.check();
                const auto& e = segment_->effects;
                own = seenSize(*segment_->source);
                if (e.turn % 180) std::swap(own.width, own.height);
                if (e.crop.width) own = {e.crop.width, e.crop.height};
            } else if (l.kind == Kind::Image) {
                rgba_ = readPicture(l.file);
                own = {rgba_->width, rgba_->height};
            } else {
                animated_ = std::make_unique<Animated>(l.file);
                const AVFrame* first = animated_->get(0);
                own = {first->width, first->height};
            }
            const double fit = std::min(output.width / (own.width * l.crop.width), output.height / (own.height * l.crop.height));
            shownWidth = own.width * fit, shownHeight = own.height * fit;
            // A picture that is much larger than the output is made in its own size.
            if (shownWidth * most * shownHeight * most > 4. * output.width * output.height) still = false;
            const double zoom = still ? fit * most : std::min(1., fit * most);
            width = std::max(2, even(own.width * zoom)), height = std::max(2, even(own.height * zoom));
        }
        cropWidth = std::clamp(even(l.crop.width * width), 2, width), cropHeight = std::clamp(even(l.crop.height * height), 2, height);
        left = std::clamp(even(l.crop.left * width), 0, width - cropWidth), top = std::clamp(even(l.crop.top * height), 0, height - cropHeight);
        if (segment_) {
            Effects e = segment_->effects;
            e.fill = Effects::Fill::Stretch;
            decoder_ = std::make_unique<FrameDecoder>(*segment_->source, segment_->motion.reversed ? BACKWARD_CACHE : 1);
            stage_ = std::make_unique<Stage>(*segment_->source, *decoder_, e, Size{width, height}, colors);
        } else if (rgba_) {
            if (l.kind == Kind::Image) premultiply(rgba_.get());
            draw(rgba_.get());
            rgba_.reset();
        }
    }

    /** Gets the picture for this time after the start of the layer into sheet. */
    void prepare(int64_t time) {
        if (animated_) {
            const int n = animated_->numberAt(time, plan.repeats);
            if (n == number_) return;
            FramePtr f(av_frame_clone(animated_->get(n)));
            if (!f) throw std::bad_alloc();
            check(av_frame_make_writable(f.get()), "Picture");
            premultiply(f.get());
            draw(f.get());
            number_ = n;
        } else if (stage_) {
            // The last frame that has begun. Times are rounded, so one that begins within a millisecond counts.
            int k = 0;
            for (int above = segment_->count(); above - k > 1;) {
                const int middle = (k + above) / 2;
                (segment_->begin(middle, {1, 1000000}) <= time + 1000 ? k : above) = middle;
            }
            const int n = segment_->shownAt(k);
            if (n == number_) return;
            sheet.color = stage_->get(n);
            if (!full_) {
                full_ = pool_.get(format_, width, height);
                for (int p = 0; p < 2; p++)
                    for (int y = 0; y < (p ? height / 2 : height); y++) {
                        const int w = p ? width / 2 : width;
                        if (colors_.deep) std::fill_n(rowOf<uint16_t>(full_.get(), p, y), w, uint16_t(1023));
                        else memset(rowOf<uint8_t>(full_.get(), p, y), 255, size_t(w));
                    }
            }
            sheet.cover.reset(av_frame_clone(full_.get()));
            if (!sheet.cover) throw std::bad_alloc();
            key();
            number_ = n;
        }
    }

    const LayerPlan& plan;
    bool still;                      // stays at one place, and its pictures have the size in which they are seen
    double shownWidth, shownHeight;  // of the whole picture at a scale of 1, in the output
    int width, height;               // of the pictures that this makes
    int left, top, cropWidth, cropHeight;
    Sheet sheet;

private:
    /** Makes the sheet from RGBA whose colors are multiplied with alpha. */
    void draw(const AVFrame* rgba) {
        FramePtr fitted;
        if (rgba->width != width || rgba->height != height) {
            if (!sws_) sws_ = openScaler(rgba, width, height, AV_PIX_FMT_RGBA, SWS_BICUBIC | SWS_ACCURATE_RND | SWS_FULL_CHR_H_INT | SWS_FULL_CHR_H_INP);
            fitted = pool_.get(AV_PIX_FMT_RGBA, width, height);
            check(sws_scale(sws_.get(), rgba->data, rgba->linesize, 0, rgba->height, fitted->data, fitted->linesize), "Fitting a layer");
            rgba = fitted.get();
        }
        sheet = {pool_.get(format_, width, height), pool_.get(format_, width, height)};
        if (colors_.deep) fill<uint16_t>(rgba);
        else fill<uint8_t>(rgba);
        key();
    }

    template <typename T>
    void fill(const AVFrame* rgba) {
        const double most = colors_.deep ? 1023 : 255;
        inRows(height / 2, [&](int from, int to) {
            uint32_t last = 0;
            std::array<double, 3> levels = colors_.levelsOf(0, 0, 0);
            for (int cy = from; cy < to; cy++)
                for (int cx = 0; cx < width / 2; cx++) {
                    double u = 0, v = 0, covers = 0;
                    for (int j = 0; j < 2; j++)
                        for (int i = 0; i < 2; i++) {
                            const int x = 2 * cx + i, y = 2 * cy + j;
                            const uint8_t* px = rowOf<const uint8_t>(rgba, 0, y) + 4 * x;
                            uint32_t now;
                            memcpy(&now, px, 4);
                            if (now != last && px[3]) {
                                const double a = px[3];
                                levels = colors_.levelsOf(std::min(1., px[0] / a), std::min(1., px[1] / a), std::min(1., px[2] / a));
                                for (double& l : levels) l = std::clamp(l, 0., most);
                                last = now;
                            }
                            const double cover = std::round(px[3] * most / 255);
                            rowOf<T>(sheet.cover.get(), 0, y)[x] = T(cover);
                            rowOf<T>(sheet.color.get(), 0, y)[x] = T(std::lround(levels[0] * cover / most));
                            if (px[3]) covers += cover, u += levels[1] * cover, v += levels[2] * cover;
                        }
                    rowOf<T>(sheet.cover.get(), 1, cy)[cx] = T(std::lround(covers / 4));
                    rowOf<T>(sheet.color.get(), 1, cy)[cx] = T(std::lround(u / 4 / most)), rowOf<T>(sheet.color.get(), 2, cy)[cx] = T(std::lround(v / 4 / most));
                }
        });
    }

    void key() {
        if (!plan.key) return;
        if (colors_.deep) keyOut<uint16_t>();
        else keyOut<uint8_t>();
    }

    /**
     * Makes everything in about the key color transparent. How far a color is from it counts mostly in the plane of the colors, so that shadows on a green wall are
     * green as well. The less color the key has, the more its brightness counts, else black and white would be the same.
     */
    template <typename T>
    void keyOut() {
        const Scale s(colors_);
        const auto wanted = colors_.levelsOf((plan.key->color >> 16 & 255) / 255., (plan.key->color >> 8 & 255) / 255., (plan.key->color & 255) / 255.);
        float ky = (float(wanted[0]) - s.black) / s.white, ku = (float(wanted[1]) - s.middle) / s.color, kv = (float(wanted[2]) - s.middle) / s.color;
        // The same color with the user's matrix. The brightness changes by what is returned.
        const float red = float(plan.key->red), blue = float(plan.key->blue);
        const auto changed = [&](float& u, float& v) {
            const float fromBlue = 2 * (1 - s.kb) * u, fromRed = 2 * (1 - s.kr) * v, fromGreen = -(s.kr * fromRed + s.kb * fromBlue) / (1 - s.kr - s.kb);
            const float brighter = red * fromRed + blue * fromBlue + (1 - red - blue) * fromGreen;
            u = (fromBlue - brighter) / (2 * (1 - blue)), v = (fromRed - brighter) / (2 * (1 - red));
            return brighter;
        };
        if (red > 0) ky += changed(ku, kv);
        const float gray = 1 - std::min(1.f, std::hypot(ku, kv) / 0.4f), most = float(s.most);
        const float from = float(plan.key->strength) / 200, wide = float(plan.key->softness) / 200;
        const FramePtr &color = sheet.color, &cover = sheet.cover;
        FramePtr newColor = pool_.get(format_, width, height), newCover = pool_.get(format_, width, height);
        const int w = width / 2, h = height / 2;
        // The colors as they are, at the place of each of them.
        std::vector<float> us(size_t(w) * h), vs(us.size()), brighter(us.size());
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                const float a = float(rowOf<T>(cover.get(), 1, y)[x]) / most;
                if (a > 0) us[size_t(y) * w + x] = (float(rowOf<T>(color.get(), 1, y)[x]) / a - s.middle) / s.color, vs[size_t(y) * w + x] = (float(rowOf<T>(color.get(), 2, y)[x]) / a - s.middle) / s.color;
                if (a > 0 && red > 0) brighter[size_t(y) * w + x] = changed(us[size_t(y) * w + x], vs[size_t(y) * w + x]);
            }
        inRows(h, [&](int first, int end) {
            for (int cy = first; cy < end; cy++)
                for (int cx = 0; cx < w; cx++) {
                    float covers = 0;
                    for (int j = 0; j < 2; j++)
                        for (int i = 0; i < 2; i++) {
                            const int x = 2 * cx + i, y = 2 * cy + j;
                            const float a = float(rowOf<T>(cover.get(), 0, y)[x]) / most;
                            float left = 0;
                            if (a > 0) {
                                // The color between those of the four nearest places. It lies at the first of two pixels, and between two rows.
                                const int x2 = std::min(w - 1, cx + i), y2 = std::clamp(cy + (j ? 1 : -1), 0, h - 1);
                                const auto between = [&](const std::vector<float>& c) {
                                    const float one = c[size_t(cy) * w + cx] + c[size_t(cy) * w + x2], other = c[size_t(y2) * w + cx] + c[size_t(y2) * w + x2];
                                    return (3 * one + other) / 8;
                                };
                                const float dy = ((float(rowOf<T>(color.get(), 0, y)[x]) / a - s.black) / s.white + between(brighter) - ky) * gray, du = between(us) - ku, dv = between(vs) - kv;
                                const float far = std::sqrt(du * du + dv * dv + dy * dy) - from;
                                left = std::round(a * most * (wide > 0 ? std::clamp(far / wide, 0.f, 1.f) : far > 0 ? 1.f : 0.f));
                            }
                            rowOf<T>(newCover.get(), 0, y)[x] = T(left);
                            rowOf<T>(newColor.get(), 0, y)[x] = a > 0 ? T(std::lround(std::min(most, float(rowOf<T>(color.get(), 0, y)[x]) * left / (a * most)))) : T(0);
                            covers += left / 4;
                        }
                    const size_t at = size_t(cy) * w + cx;
                    rowOf<T>(newCover.get(), 1, cy)[cx] = T(std::lround(covers));
                    const float a = std::round(covers) / most;
                    rowOf<T>(newColor.get(), 1, cy)[cx] = T(std::lround((us[at] * s.color + s.middle) * a)), rowOf<T>(newColor.get(), 2, cy)[cx] = T(std::lround((vs[at] * s.color + s.middle) * a));
                }
        });
        sheet = {std::move(newColor), std::move(newCover)};
    }

    const Colors colors_;
    const AVPixelFormat format_;
    FramePool pool_;
    FramePtr rgba_, full_;
    SwsPtr sws_;
    int number_ = -1;  // of the picture in sheet
    std::unique_ptr<Animated> animated_;
    const Segment* segment_ = nullptr;
    std::unique_ptr<FrameDecoder> decoder_;
    std::unique_ptr<Stage> stage_;  // goes before the decoder that it uses
};

namespace {

/** Where a part of a sheet goes in the output, and how it is seen there. */
struct Laid {
    const uint8_t *color[3], *cover[2];
    int colorStride[3], coverStride[2];
    int left, top, width, height;  // even, within the output
    float opacity;
    LayerPlan::Blend blend;
    const MaskShape* mask;
    double x0, y0, ax, ay;  // pixel (x, y) of the output lies at (x0 + x·ax + y·ay, y0 - x·ay + y·ax) of the layer, for the mask
};

template <typename T, class Curves>
void lay(AVFrame* f, const Laid& l, const Scale& s, const Curves* curves) {
    const float most = float(s.most), share = 1 / most;
    const int w = l.width;
    inRows(l.height / 2, [&](int from, int to) {
        std::vector<float> left(size_t(w) * 2, l.opacity);
        for (int cy = from; cy < to; cy++) {
            if (l.mask)
                for (int j = 0; j < 2; j++)
                    for (int x = 0; x < w; x++) {
                        const double px = l.left + x + 0.5, py = l.top + 2 * cy + j + 0.5;
                        left[size_t(j) * w + x] = l.opacity * l.mask->at(float(l.x0 + px * l.ax + py * l.ay), float(l.y0 - px * l.ay + py * l.ax));
                    }
            const auto colorOf = [&](int p, int y) { return reinterpret_cast<const T*>(l.color[p] + int64_t(y) * l.colorStride[p]); };
            const auto coverOf = [&](int p, int y) { return reinterpret_cast<const T*>(l.cover[p] + int64_t(y) * l.coverStride[p]); };
            T* below[4] = {rowOf<T>(f, 0, l.top + 2 * cy) + l.left, rowOf<T>(f, 0, l.top + 2 * cy + 1) + l.left, rowOf<T>(f, 1, l.top / 2 + cy) + l.left / 2, rowOf<T>(f, 2, l.top / 2 + cy) + l.left / 2};
            if (l.blend == LayerPlan::Blend::Normal) {
                for (int j = 0; j < 2; j++) {
                    const T *c = colorOf(0, 2 * cy + j), *a = coverOf(0, 2 * cy + j);
                    const float* m = left.data() + size_t(j) * w;
                    T* out = below[j];
                    for (int x = 0; x < w; x++) out[x] = T(std::clamp(float(out[x]) + (float(c[x]) - float(out[x]) * (float(a[x]) * share)) * m[x] + 0.5f, 0.f, most));
                }
                const T* a = coverOf(1, cy);
                const float *m = left.data(), *n = m + w;
                for (int p = 1; p < 3; p++) {
                    const T* c = colorOf(p, cy);
                    T* out = below[1 + p];
                    for (int x = 0; x < w / 2; x++)
                        out[x] = T(std::clamp(float(out[x]) + (float(c[x]) - float(out[x]) * (float(a[x]) * share)) * ((m[2 * x] + m[2 * x + 1] + n[2 * x] + n[2 * x + 1]) / 4) + 0.5f, 0.f, most));
                }
                continue;
            }
            for (int cx = 0; cx < w / 2; cx++) {
                const float covers = float(coverOf(1, cy)[cx]) * share;
                const float ub = (float(below[2][cx]) - s.middle) / s.color, vb = (float(below[3][cx]) - s.middle) / s.color;
                const float ul = covers > 0 ? (float(colorOf(1, cy)[cx]) / covers - s.middle) / s.color : 0, vl = covers > 0 ? (float(colorOf(2, cy)[cx]) / covers - s.middle) / s.color : 0;
                float du = 0, dv = 0;
                for (int j = 0; j < 2; j++)
                    for (int i = 0; i < 2; i++) {
                        const int x = 2 * cx + i;
                        const float cover = float(coverOf(0, 2 * cy + j)[x]) * share, a = cover * left[size_t(j) * w + x];
                        if (!(a > 0)) continue;
                        T& out = below[j][x];
                        const float yb = (float(out) - s.black) / s.white;
                        float b[3], c[3];
                        s.toRgb(yb, ub, vb, b), s.toRgb((float(colorOf(0, 2 * cy + j)[x]) / cover - s.black) / s.white, ul, vl, c);
                        for (int k = 0; k < 3; k++) c[k] = curves ? curves->blend(l.blend, b[k], c[k]) : blended(l.blend, b[k], c[k]);
                        const float y = s.kr * c[0] + (1 - s.kr - s.kb) * c[1] + s.kb * c[2];
                        du += ((c[2] - y) / (2 * (1 - s.kb)) - ub) * a, dv += ((c[0] - y) / (2 * (1 - s.kr)) - vb) * a;
                        out = T(std::clamp(float(out) + (y - yb) * s.white * a + 0.5f, 0.f, most));
                    }
                below[2][cx] = T(std::clamp(float(below[2][cx]) + du / 4 * s.color + 0.5f, 0.f, most)), below[3][cx] = T(std::clamp(float(below[3][cx]) + dv / 4 * s.color + 0.5f, 0.f, most));
            }
        }
    });
}

}  // namespace

LayerPicture::LayerPicture(const LayerPlan& plan, Size output, double scale) : repeats_(plan.repeats) {
    if (plan.kind == LayerPlan::Kind::Video) throw Error("A video is not a picture.");
    if (plan.kind == LayerPlan::Kind::Text) still_ = TextLayer::picture(plan.text, output, scale);
    else if (plan.kind == LayerPlan::Kind::Image) premultiply((still_ = readPicture(plan.file)).get());
    else animated_ = std::make_unique<Animated>(plan.file);
    const AVFrame* first = animated_ ? animated_->get(0) : still_.get();
    size_ = {first->width, first->height};
}

LayerPicture::~LayerPicture() = default;

int64_t LayerPicture::length() const { return animated_ ? animated_->length() : 0; }

int LayerPicture::numberAt(int64_t time) const { return animated_ ? animated_->numberAt(time, repeats_) : 0; }

FramePtr LayerPicture::get(int n, Size size) {
    FramePtr f(av_frame_clone(animated_ ? animated_->get(n) : still_.get()));
    if (!f) throw std::bad_alloc();
    if (animated_) {
        check(av_frame_make_writable(f.get()), "Picture");
        premultiply(f.get());
    }
    if (size.width == f->width && size.height == f->height) return f;
    FramePtr fitted = newFrame();
    fitted->format = AV_PIX_FMT_RGBA, fitted->width = size.width, fitted->height = size.height;
    check(av_frame_get_buffer(fitted.get(), 0), "Picture");
    const SwsPtr sws = openScaler(f.get(), size.width, size.height, AV_PIX_FMT_RGBA, SWS_AREA | SWS_ACCURATE_RND);
    check(sws_scale(sws.get(), f->data, f->linesize, 0, f->height, fitted->data, fitted->linesize), "Fitting a layer");
    return fitted;
}

Compositor::Compositor(const LayerPlans& plans, Size size, const Colors& colors) : plans_(plans), size_(size), colors_(colors) {
    if (size.width < 2 || size.height < 2 || size.width % 2 || size.height % 2) throw Error("Layers need a size of the picture.");
}

Compositor::~Compositor() = default;

FramePtr Compositor::put(FramePtr f, int64_t time) {
    std::erase_if(open_, [&](const auto& o) { return !plans_.layers[o.first].isSeen(time); });
    bool own = false;
    for (size_t i = 0; i < plans_.layers.size(); i++) {
        const LayerPlan& l = plans_.layers[i];
        if (!l.isSeen(time) || LayerPlan::valueAt(l.opacity, time - l.start) <= 0) continue;
        if (!own && !av_frame_is_writable(f.get())) {
            FramePtr copy = pool_.get(static_cast<AVPixelFormat>(f->format), f->width, f->height);
            check(av_frame_copy_props(copy.get(), f.get()), "Video frame");
            check(av_frame_copy(copy.get(), f.get()), "Video frame");
            f = std::move(copy);
        }
        own = true;
        auto& content = open_[i];
        if (!content) content = std::make_unique<Content>(l, plans_.videos, size_, colors_);
        add(f.get(), *content, time - l.start);
    }
    return f;
}

void Compositor::add(AVFrame* f, Content& c, int64_t time) {
    const LayerPlan& l = c.plan;
    if (f->width != size_.width || f->height != size_.height) throw Error("Layers need a size of the picture.");
    c.prepare(time);
    const bool deep = colors_.deep;
    double x = LayerPlan::valueAt(l.x, time) * size_.width, y = LayerPlan::valueAt(l.y, time) * size_.height;
    double width = c.cropWidth, height = c.cropHeight, sin = 0, cos = 1;  // of what is seen
    // The part of the output that it can cover.
    int left, top, right, bottom;
    if (c.still) {
        left = even(x - width / 2), top = even(y - height / 2), right = left + c.cropWidth, bottom = top + c.cropHeight;
        x = left + width / 2, y = top + height / 2;
    } else {
        const double scale = LayerPlan::valueAt(l.scale, time), turn = LayerPlan::valueAt(l.turn, time) * M_PI / 180;
        width *= c.shownWidth * scale / c.width, height *= c.shownHeight * scale / c.height;
        sin = std::sin(turn), cos = std::cos(turn);
        const double reachX = (std::abs(width * cos) + std::abs(height * sin)) / 2 + 1, reachY = (std::abs(width * sin) + std::abs(height * cos)) / 2 + 1;
        const auto down = [](double v) { return 2 * int(std::floor(v / 2)); };
        left = down(x - reachX), top = down(y - reachY), right = down(x + reachX) + 2, bottom = down(y + reachY) + 2;
    }
    const int x0 = std::clamp(left, 0, size_.width), y0 = std::clamp(top, 0, size_.height), w = std::clamp(right, 0, size_.width) - x0, h = std::clamp(bottom, 0, size_.height) - y0;
    if (w <= 0 || h <= 0) return;

    const int bytes = deep ? 2 : 1;
    const AVFrame *color = c.sheet.color.get(), *cover = c.sheet.cover.get();
    int fromX = c.left + x0 - left, fromY = c.top + y0 - top;
    FramePtr moved[2];
    if (!c.still) {
        for (int i = 0; i < 2; i++) {
            const AVFrame* from = i ? cover : color;
            FramePtr to = pool_.get(deep ? AV_PIX_FMT_YUV420P10 : AV_PIX_FMT_YUV420P, w, h);
            for (int p = 0; p < (i ? 2 : 3); p++) {
                const int step = p ? 2 : 1;
                memset(to->data[p], 0, size_t(to->linesize[p]) * size_t(h / step));
                // Where a sample of this plane comes from: its middle in the output, from the middle of the layer turned back, in samples of the sheet.
                const auto at = [&](int i, int j) {
                    const double dx = x0 + (i + 0.5) * step - x, dy = y0 + (j + 0.5) * step - y;
                    return std::pair(((dx * cos + dy * sin) / width + 0.5) * c.cropWidth / step - 0.5, ((dy * cos - dx * sin) / height + 0.5) * c.cropHeight / step - 0.5);
                };
                const auto [u0, v0] = at(0, 0);
                const auto [u1, v1] = at(1, 0);
                const auto [u2, v2] = at(0, 1);
                const Tilt tilt{u0, v0, u1 - u0, v1 - v0, u2 - u0, v2 - v0, c.cropWidth / step, c.cropHeight / step};
                const uint8_t* corner = from->data[p] + int64_t(c.top / step) * from->linesize[p] + int64_t(c.left / step) * bytes;
                inRows(h / step, [&](int first, int end) {
                    (deep ? tilted<uint16_t> : tilted<uint8_t>)(corner, from->linesize[p], tilt, to->data[p], to->linesize[p], w / step, deep ? 10 : 8, first, end);
                });
            }
            moved[i] = std::move(to);
        }
        color = moved[0].get(), cover = moved[1].get(), fromX = fromY = 0;
    }
    Laid laid{};
    for (int p = 0; p < 3; p++) laid.color[p] = color->data[p] + int64_t(p ? fromY / 2 : fromY) * color->linesize[p] + int64_t(p ? fromX / 2 : fromX) * bytes, laid.colorStride[p] = color->linesize[p];
    for (int p = 0; p < 2; p++) laid.cover[p] = cover->data[p] + int64_t(p ? fromY / 2 : fromY) * cover->linesize[p] + int64_t(p ? fromX / 2 : fromX) * bytes, laid.coverStride[p] = cover->linesize[p];
    laid.left = x0, laid.top = y0, laid.width = w, laid.height = h;
    laid.opacity = float(LayerPlan::valueAt(l.opacity, time) / 100), laid.blend = l.blend;
    const std::optional<MaskShape> mask = l.mask ? std::optional(MaskShape(*l.mask, width, height)) : std::nullopt;
    laid.mask = mask ? &*mask : nullptr;
    laid.ax = cos, laid.ay = sin, laid.x0 = width / 2 - x * cos - y * sin, laid.y0 = height / 2 + x * sin - y * cos;
    if (l.blend != LayerPlan::Blend::Normal && colors_.isHdr() && !curves_) curves_ = std::make_unique<Curves>(colors_.curve);
    if (deep) lay<uint16_t>(f, laid, Scale(colors_), curves_.get());
    else lay<uint8_t>(f, laid, Scale(colors_), curves_.get());
}
