// SPDX-License-Identifier: GPL-3.0-or-later
// Layers: each sample is the one that is calculated here in another way, and the still picture is the frame that the encoder gets.
#include <fstream>
#include <functional>
#include <iterator>
#include <map>

#include "animated.h"
#include "animation.h"
#include "compose.h"
#include "encoder.h"
#include "grab.h"
#include "helpers.h"
#include "images.h"
#include "reencode.h"
#include "render.h"
#include "text.h"

namespace {

const std::string CLIPS = "../../../testclips/out/", TEMP = getenv("TEMP") ? getenv("TEMP") : "/tmp";
constexpr Size SIZE{640, 360};
constexpr int W = 640, H = 360;
constexpr int64_t FRAME = 40'000;  // microseconds; all of these clips have 25 frames per second

void require(bool ok, const std::string& what) {
    if (!ok) throw Error(what);
}
std::string str(double v) { return std::to_string(v).substr(0, 7); }

/** A PNG of one color, which is removed at the end. */
struct Png {
    std::string path;
    Png(int w, int h, uint32_t rgb) {
        static int number = 0;
        path = TEMP + "/layer_" + std::to_string(getpid()) + "_" + std::to_string(number++) + ".png";
        FramePtr f = newFrame();
        f->format = AV_PIX_FMT_RGB24, f->width = w, f->height = h, f->colorspace = AVCOL_SPC_RGB, f->color_range = AVCOL_RANGE_JPEG;
        check(av_frame_get_buffer(f.get(), 0), "Picture");
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                for (int c = 0; c < 3; c++) f->data[0][int64_t(y) * f->linesize[0] + 3 * x + c] = uint8_t(rgb >> (16 - 8 * c));
        const PacketPtr p = encodePng(f.get(), 0, {1, 1});
        std::ofstream(path, std::ios::binary).write(reinterpret_cast<const char*>(p->data), p->size);
    }
    ~Png() { remove(path.c_str()); }
};

std::shared_ptr<const LayerPlans> plansOf(const std::string& text, std::vector<Segment> videos = {}) {
    return std::make_shared<const LayerPlans>(LayerPlans::parse(text, std::move(videos)));
}

/** The pictures of an export, as they go into the encoder. */
std::vector<FramePtr> exported(const std::vector<Segment>& segments, const Overlay& overlay, AVRational rate = {0, 1}, bool sdr = false) {
    std::vector<FramePtr> seen;
    VideoEncoding how;
    how.encoder = segments[0].source->bitDepth() > 8 && !sdr ? Encoder::X265 : Encoder::X264, how.effort = 0, how.size = SIZE, how.rate = rate, how.sdr = sdr;
    how.watch = [&](const AVFrame* f) {
        FramePtr copy = newFrame();
        check(av_frame_ref(copy.get(), f), "Frame");
        check(av_frame_make_writable(copy.get()), "Frame");
        seen.push_back(std::move(copy));
    };
    const std::string path = TEMP + "/layer_" + std::to_string(getpid()) + ".mkv";
    const int fd = open(path.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
    reencodeSegments(*segments[0].source, segments, {}, 0, Container::Mkv, fd, nullptr, {}, {}, how, overlay);
    close(fd);
    remove(path.c_str());
    return seen;
}

/** The times of n frames of an edit from this one on. */
std::vector<int64_t> times(int n, int64_t from = 0) {
    std::vector<int64_t> v;
    for (int i = 0; i < n; i++) v.push_back(from + i * FRAME);
    return v;
}

/** The finished frames of a source, without layers. */
struct Alone {
    SourcePtr source;
    FrameDecoder decoder;
    Stage stage;
    Alone(SourcePtr s, const Colors& colors, const Effects& effects = {}, Size size = SIZE)
        : source(std::move(s)), decoder(*source), stage(*source, decoder, effects, size, colors) {}
};

int at(const AVFrame* f, int plane, int x, int y) {
    const uint8_t* row = f->data[plane] + int64_t(y) * f->linesize[plane];
    return av_pix_fmt_desc_get(AVPixelFormat(f->format))->comp[0].depth > 8 ? reinterpret_cast<const uint16_t*>(row)[x] : row[x];
}

/** The largest difference of brightness and of color between a picture and what want says about each sample, which can leave some out with a negative number. */
std::pair<double, double> off(const AVFrame* got, const std::function<double(int p, int x, int y)>& want) {
    double worst[2] = {};
    for (int p = 0; p < 3; p++)
        for (int y = 0; y < (p ? H / 2 : H); y++)
            for (int x = 0; x < (p ? W / 2 : W); x++)
                if (const double v = want(p, x, y); v >= 0) worst[p > 0] = std::max(worst[p > 0], std::abs(at(got, p, x, y) - v));
    return {worst[0], worst[1]};
}
void near(const AVFrame* got, double most, const std::string& what, const std::function<double(int p, int x, int y)>& want) {
    const auto [luma, color] = off(got, want);
    require(luma <= most && color <= most, what + ": off by up to " + str(luma) + " and " + str(color));
}
bool same(const AVFrame* a, const AVFrame* b) { return off(a, [&](int p, int x, int y) { return at(b, p, x, y); }) == std::pair(0., 0.); }

/** BT.601 or BT.709 in the limited range, with 8 or 10 bits. */
struct Samples {
    double kr, kb, unit;
    explicit Samples(const Colors& c) : kr(c.matrix == AVCOL_SPC_BT709 ? 0.2126 : 0.299), kb(c.matrix == AVCOL_SPC_BT709 ? 0.0722 : 0.114), unit(c.deep ? 4 : 1) {}
    std::array<double, 3> rgb(double y, double u, double v) const {
        const double l = (y / unit - 16) / 219, r = l + 2 * (1 - kr) * (v / unit - 128) / 224, b = l + 2 * (1 - kb) * (u / unit - 128) / 224;
        return {r, (l - kr * r - kb * b) / (1 - kr - kb), b};
    }
    std::array<double, 3> yuv(const std::array<double, 3>& c) const {
        const double l = kr * c[0] + (1 - kr - kb) * c[1] + kb * c[2];
        return {(16 + 219 * l) * unit, (128 + 224 * (c[2] - l) / 2 / (1 - kb)) * unit, (128 + 224 * (c[0] - l) / 2 / (1 - kr)) * unit};
    }
};

/** One video over another one that covers all of it, in 8 and 10 bits. */
std::string blends() {
    std::string notes;
    for (const std::string first : {"golden/bars.mp4", "h264_10.mp4"}) {
        const auto a = load(CLIPS + first), b = load(CLIPS + "golden/cam_a.mp4");
        const Colors colors = Colors::of(*a);
        const Samples s(colors);
        const char* NAMES[] = {"normal", "multiply", "screen", "overlay"};
        for (int blend = 0; blend < 4; blend++)
            for (const int opacity : {100, 60}) {
                const auto plans = plansOf("layer 0 0 80000 " + std::to_string(blend) + "\nvideo 0\nopacity 0 " + std::to_string(opacity) + " 0", {{b, 50, 51}});
                const auto got = exported({{a, 10, 12}}, {plans, times(3)});
                Alone one(a, colors), two(b, colors);
                for (int n = 0; n < 2; n++) {
                    const FramePtr x = one.stage.get(10 + n), y = two.stage.get(50 + n);
                    const double share = opacity / 100.;
                    const auto mixed = [&](int px, int py) {
                        const auto below = s.rgb(at(x.get(), 0, px, py), at(x.get(), 1, px / 2, py / 2), at(x.get(), 2, px / 2, py / 2));
                        const auto above = s.rgb(at(y.get(), 0, px, py), at(y.get(), 1, px / 2, py / 2), at(y.get(), 2, px / 2, py / 2));
                        std::array<double, 3> c;
                        for (int i = 0; i < 3; i++) {
                            const double u = below[i], o = above[i], u1 = std::min(1., u), o1 = std::min(1., o);
                            const double full = blend == 0 ? o : blend == 1 ? u * o : blend == 2 ? u + o - u1 * o1 : (u1 <= 0.5 ? 2 * u1 * o1 : 1 - 2 * (1 - u1) * (1 - o1)) + u - u1;
                            c[i] = u + (full - u) * share;
                        }
                        return s.yuv(c);
                    };
                    near(got[n].get(), 0.6, first + ", " + NAMES[blend], [&](int p, int px, int py) {
                        const double v = !p ? mixed(px, py)[0] : (mixed(2 * px, 2 * py)[p] + mixed(2 * px + 1, 2 * py)[p] + mixed(2 * px, 2 * py + 1)[p] + mixed(2 * px + 1, 2 * py + 1)[p]) / 4;
                        return std::clamp(v, 0., colors.deep ? 1023. : 255.);
                    });
                }
                require(same(got[2].get(), one.stage.get(12).get()), "a layer is seen after its end");
            }
        notes += colors.deep ? " and 10 bits" : "8";
    }
    return notes + ", 4 blends with 2 opacities";
}

/** Two layers in order, where they belong: samples stay as they are. */
std::string places() {
    const auto a = load(CLIPS + "golden/bars.mp4"), b = load(CLIPS + "golden/cam_a.mp4"), c = load(CLIPS + "golden/cam_b.mp4");
    const Colors colors = Colors::of(*a);
    const auto plans = plansOf("layer 0 40000 200000 0\nvideo 0\nx 0 0.25 0\ny 0 0.75 0\nscale 0 0.5 0\nlayer 0 0 400000 0\nvideo 1\nx 0 0.4 0\ny 0 0.9 0\nscale 0 0.25 0\ncrop 0.5 0 0.5 1",
                               {{b, 20, 24}, {c, 30, 39}});
    const auto got = exported({{a, 0, 9}}, {plans, times(10)});
    Alone under(a, colors), half(b, colors, {}, {320, 180}), part(c, colors, {}, {320, 180});
    for (int n = 0; n < 10; n++) {
        const FramePtr u = under.stage.get(n), h = n >= 1 && n < 6 ? half.stage.get(19 + n) : nullptr, p = part.stage.get(30 + n);
        // The upper one is the right half of a picture, which fits by its height: 80 x 90 at a quarter, with its middle at (256, 324).
        near(got[n].get(), 0, "frame " + std::to_string(n), [&](int plane, int x, int y) -> double {
            const int d = plane ? 2 : 1;
            if (x >= 216 / d && x < 296 / d && y >= 280 / d) return -1;
            if (h && x < 320 / d && y >= 180 / d) return at(h.get(), plane, x, y - 180 / d);
            return at(u.get(), plane, x, y);
        });
        double sum = 0;
        for (int y = 280; y < 360; y++)
            for (int x = 216; x < 296; x++) {
                double mean = 0;
                for (int j = 0; j < 2; j++)
                    for (int i = 0; i < 2; i++) mean += at(p.get(), 0, 160 + 2 * (x - 216) + i, std::min(179, 2 * (y - 280) + j)) / 4.;
                sum += std::abs(at(got[n].get(), 0, x, y) - mean);
            }
        require(sum / 6400 < 4, "the cropped layer is off by " + str(sum / 6400) + " on average");
    }
    return "10 frames without a difference";
}

/** How much of a white picture on a black one is seen. */
double shareAt(const AVFrame* f, int x, int y) { return (at(f, 0, x, y) - 16) / 219.; }

std::string masks() {
    const auto a = load(CLIPS + "golden/bars.mp4");
    const Png black(64, 36, 0), white(320, 180, 0xFFFFFF);
    const auto smooth = [](double v) { v = std::clamp(v, 0., 1.); return v * v * (3 - 2 * v); };
    std::string notes;
    // The box goes from (128, 36) to (448, 324) in the output. The layer covers all of it.
    for (int shape = 0; shape < 3; shape++)
        for (const int soft : {0, 50, 100}) {
            const auto plans = plansOf("layer 1 0 40000 0\nfile " + black.path + "\nlayer 1 0 40000 0\nfile " + white.path + "\nmask " + std::to_string(shape) + " " + std::to_string(soft) + " 0.2 0.1 0.5 0.8");
            const auto got = exported({{a, 0, 0}}, {plans, {0}});
            double worst = 0;
            for (int y = 0; y < H; y++)
                for (int x = 0; x < W; x++) {
                    const double px = x + 0.5, py = y + 0.5, u = (px - 288) / 160, v = (py - 180) / 144, r = std::hypot(u, v);
                    const double dx = std::min(px - 128, 448 - px), dy = std::min(py - 36, 324 - py);
                    double want;
                    if (shape == 0) want = soft ? smooth(dx / (1.44 * soft)) * smooth(dy / (1.44 * soft)) : dx > 0 && dy > 0;
                    else if (shape == 2) want = r < 1 ? std::pow(1 - r * r, 0.5 + soft / 50.) : 0;
                    else if (soft) want = smooth((1 - r) / (soft / 100.));
                    else if (std::abs(1 - r) * 144 < 1.2) continue;  // the edge itself
                    else want = r < 1;
                    worst = std::max(worst, std::abs(shareAt(got[0].get(), x, y) - want));
                }
            require(worst < 0.005, "shape " + std::to_string(shape) + ", " + std::to_string(soft) + " % soft: off by up to " + str(worst));
            notes += (notes.empty() ? "off by " : ", ") + str(worst);
        }
    return notes;
}

/** The crop comes before the mask: a circle around the middle of the right half. */
std::string order() {
    const auto a = load(CLIPS + "golden/bars.mp4");
    const Png black(64, 36, 0), white(640, 360, 0xFFFFFF);
    const auto plans = plansOf("layer 1 0 40000 0\nfile " + black.path + "\nlayer 1 0 40000 0\nfile " + white.path + "\ncrop 0.5 0 0.5 1\nmask 1 0 0 0 1 1\nturn 0 90 0\nscale 0 0.5 0\nx 0 0.25 0");
    const auto got = exported({{a, 0, 0}}, {plans, {0}});
    int wrong = 0;
    // 320 x 360 fits by its height, so half of that is 160 x 180, and turned it is 180 x 160 around (160, 180).
    for (int y = 0; y < H; y++)
        for (int x = 0; x < W; x++)
            if (const double r = std::hypot((x + 0.5 - 160) / 90, (y + 0.5 - 180) / 80); std::abs(1 - r) * 80 > 1.5) wrong += std::abs(shareAt(got[0].get(), x, y) - (r < 1)) > 0.01;
    require(!wrong, std::to_string(wrong) + " pixels are wrong");
    return "crop, mask, turn";
}

std::string keys() {
    const auto a = load(CLIPS + "golden/bars.mp4"), green = load(CLIPS + "golden/green.mp4");
    const Colors colors = Colors::of(*a);
    const Samples s(colors);
    const auto under = [&] { Alone o(a, colors); return o.stage.get(5); }(), over = [&] { Alone o(green, colors); return o.stage.get(7); }();
    std::string notes;
    const auto wanted = s.yuv({0, 0xB1 / 255., 0x40 / 255.});
    const auto distance = [&](int x, int y) {
        const double u = (at(over.get(), 1, x / 2, y / 2) - wanted[1]) / 224, v = (at(over.get(), 2, x / 2, y / 2) - wanted[2]) / 224, l = (at(over.get(), 0, x, y) - wanted[0]) / 219;
        const double much = std::hypot((wanted[1] - 128) / 224, (wanted[2] - 128) / 224);
        return std::hypot(u, v, l * (1 - std::min(1., much / 0.4)));
    };
    int gone = 0, kept = 0, between = 0;
    for (const auto& [strength, soft] : {std::pair{40, 10}, {20, 100}, {0, 100}, {60, 0}}) {
        const auto plans = plansOf("layer 0 0 40000 0\nvideo 0\nkey " + std::to_string(0x00B140) + " " + std::to_string(strength) + " " + std::to_string(soft), {{green, 7, 7}});
        const auto got = exported({{a, 5, 5}}, {plans, {0}});
        near(got[0].get(), 1, "strength " + std::to_string(strength), [&](int p, int x, int y) -> double {
            // Where the picture has one color around, so that it does not matter how colors are smoothed.
            const int d = p ? 2 : 1, X = x * d, Y = y * d;
            for (int q = 0; q < 3; q++)
                for (int j = -4; j <= 4; j += 2)
                    for (int i = -4; i <= 4; i += 2)
                        if (at(over.get(), q, std::clamp(X + i, 0, W - 1) / (q ? 2 : 1), std::clamp(Y + j, 0, H - 1) / (q ? 2 : 1)) != at(over.get(), q, X / (q ? 2 : 1), Y / (q ? 2 : 1))) return -1;
            const double far = distance(X, Y) - strength / 200., share = soft ? std::clamp(far / (soft / 200.), 0., 1.) : far > 0;
            (share <= 0 ? gone : share >= 1 ? kept : between)++;
            return at(under.get(), p, x, y) + (at(over.get(), p, x, y) - at(under.get(), p, x, y)) * share;
        });
    }
    // The matrix of the output, chosen by hand, changes nothing. Another one still takes the green away and keeps what is far from it, but measures differently.
    const auto withKey = [&](const std::string& matrix) {
        return exported({{a, 5, 5}}, {plansOf("layer 0 0 40000 0\nvideo 0\nkey " + std::to_string(0x00B140) + " 40 60" + matrix, {{green, 7, 7}}), {0}});
    };
    const auto apart = [&](const AVFrame* one, const AVFrame* two) {
        int most = 0;
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) most = std::max(most, int(std::abs(at(one, 0, x, y) - at(two, 0, x, y))));
        return most;
    };
    const std::string hd = " 0.2126 0.0722", sd = " 0.299 0.114";
    const bool isHd = colors.matrix == AVCOL_SPC_BT709;
    const auto usual = withKey(""), same = withKey(isHd ? hd : sd), other = withKey(isHd ? sd : hd);
    require(apart(usual[0].get(), same[0].get()) <= 1, "the output's own matrix changes something");
    require(apart(usual[0].get(), other[0].get()) > 1, "another matrix changes nothing");
    bool refused = false;
    try { plansOf("layer 0 0 40000 0\nvideo 0\nkey 1 40 10 0.9 0.9", {{green, 7, 7}}); } catch (const std::exception&) { refused = true; }
    require(refused, "a wrong matrix was taken");
    require(gone > 100000 && kept > 10000 && between > 10000, "the cases were not all there: " + std::to_string(gone) + ", " + std::to_string(kept) + ", " + std::to_string(between));
    // What FFmpeg's own key left transparent in a PNG with the same picture looks nearly the same.
    return std::to_string(gone) + " samples gone, " + std::to_string(kept) + " kept, " + std::to_string(between) + " in between";
}

/** The place, the size and the turn of a white picture on a black one, while it moves. */
std::string movement() {
    const auto a = load(CLIPS + "golden/bars.mp4");
    const Png black(64, 36, 0), white(200, 100, 0xFFFFFF);
    // 200 x 100 fits by its width: 640 x 320 at a scale of 1.
    const std::string text = "layer 1 0 5000000 0\nfile " + black.path + "\nlayer 1 40000 900000 0\nfile " + white.path +
                             "\nx 0 0.25 1 400000 0.75 3 800000 0.5 0\ny 0 0.5 1 400000 0.4 3 800000 0.6 0\nscale 0 0.1 2 600000 0.4 0\nopacity 0 100 0 800000 50 0";
    double worst = 0;
    for (const bool turned : {false, true}) {
        const auto plans = plansOf(text + (turned ? "\nturn 0 0 0 800000 -120 0" : ""));
        const auto got = exported({{a, 0, 24}}, {plans, times(25)});
        for (int n = 0; n < 25; n++) {
            const double t = n * 40. - 40;
            double sum = 0, sx = 0, sy = 0;
            for (int y = 0; y < H; y++)
                for (int x = 0; x < W; x++) {
                    const double share = shareAt(got[n].get(), x, y);
                    sum += share, sx += share * (x + 0.5), sy += share * (y + 0.5);
                }
            if (t < 0 || t >= 900) {
                require(sum == 0, "frame " + std::to_string(n) + " shows the layer");
                continue;
            }
            const auto ease = [&](double from, double to, double u, int how) { return from + (to - from) * (how == 1 ? u * u : how == 2 ? u * (2 - u) : how == 3 ? u * u * (3 - 2 * u) : u); };
            const double x = t < 400 ? ease(0.25, 0.75, t / 400, 1) : t < 800 ? ease(0.75, 0.5, t / 400 - 1, 3) : 0.5, y = t < 400 ? ease(0.5, 0.4, t / 400, 1) : t < 800 ? ease(0.4, 0.6, t / 400 - 1, 3) : 0.6;
            const double scale = t < 600 ? ease(0.1, 0.4, t / 600, 2) : 0.4, opacity = t < 800 ? 1 - t / 1600 : 0.5, turn = turned ? std::min(t, 800.) / 800 * -120 * M_PI / 180 : 0;
            const std::string what = "frame " + std::to_string(n) + (turned ? ", turned" : "");
            require(std::abs(sx / sum - x * W) < 0.1 && std::abs(sy / sum - y * H) < 0.1, what + ": the middle is at " + str(sx / sum) + ", " + str(sy / sum) + " instead of " + str(x * W) + ", " + str(y * H));
            const double area = 640 * 320 * scale * scale;
            require(std::abs(sum / area / opacity - 1) < 0.02, what + ": it covers " + str(sum) + " instead of " + str(area * opacity));
            for (int py = 0; py < H; py++)
                for (int px = 0; px < W; px++) {
                    // Turned back around its middle.
                    const double dx = px + 0.5 - x * W, dy = py + 0.5 - y * H, u = std::abs(dx * std::cos(turn) + dy * std::sin(turn)) - 320 * scale, v = std::abs(dy * std::cos(turn) - dx * std::sin(turn)) - 160 * scale;
                    // The picture is as large as at its largest, so its edge is softer where it is small.
                    if (std::abs(u) < 1.3 || std::abs(v) < 1.3) continue;
                    worst = std::max(worst, std::abs(shareAt(got[n].get(), px, py) - (u < 0 && v < 0 ? opacity : 0)));
                }
        }
    }
    require(worst < 0.01, "off by up to " + str(worst));
    return "50 frames, off by up to " + str(worst);
}

/** Each kind of animation shows the picture of its time, once and again and again, and lets through what is transparent. */
std::string animations() {
    const auto a = load(CLIPS + "golden/bars.mp4"), green = load(CLIPS + "golden/green.mp4");
    const std::string webp = TEMP + "/layer_" + std::to_string(getpid()) + ".webp";
    Animation how{true, W, H, 0, 0, 101};
    const int fd = open(webp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
    writeAnimation({{green, 0, 99}}, how, fd, nullptr);
    close(fd);
    const FramePtr under = [&] { Alone o(a, Colors::of(*a)); return o.stage.get(3); }();
    for (const std::string& path : {CLIPS + "golden/transparent.gif", CLIPS + "golden/transparent.apng", webp}) {
        for (const bool repeats : {true, false}) {
            const auto plans = plansOf("layer 2 1000000 20000000 0\nfile " + path + (repeats ? "\nrepeats" : ""));
            // It begins at 1 s and is 4 s long, so these are its frames 95 to 99, and then 0 to 4 or the last one.
            const auto got = exported({{a, 3, 12}}, {plans, times(10, 1'000'000 + 95 * FRAME)});
            for (int n = 0; n < 10; n++) {
                const int code = readBarcode(got[n].get()), want = n < 5 ? 95 + n : repeats ? n - 5 : 99;
                require(code == want, path + ": frame " + std::to_string(code) + " instead of " + std::to_string(want));
            }
            if (path != webp) near(got[0].get(), 0, path, [&](int p, int x, int y) { const int d = p ? 2 : 1; return x * d > 400 && x * d < 600 && y * d > 20 && y * d < 180 ? at(under.get(), p, x, y) : -1; });
        }
        // Back and forth, as somebody looks for a frame.
        Animated one(path);
        require(one.length() == 4'000'000, path + " takes " + std::to_string(one.length()));
        for (const int n : {50, 3, 4, 99, 0}) {
            const Colors c{};
            const auto plans = plansOf("layer 2 0 20000000 0\nfile " + path);
            Compositor layers(*plans, SIZE, c);
            FramePtr f = newFrame();
            f->format = AV_PIX_FMT_YUV420P, f->width = W, f->height = H;
            check(av_frame_get_buffer(f.get(), 0), "Picture");
            for (int p = 0; p < 3; p++) memset(f->data[p], p ? 128 : 16, size_t(f->linesize[p]) * (p ? H / 2 : H));
            f = layers.put(std::move(f), n * FRAME + 1);
            require(readBarcode(f.get()) == n && one.numberAt(n * FRAME, false) == n, path + ": not frame " + std::to_string(n));
        }
    }
    remove(webp.c_str());
    return "GIF, APNG and WebP";
}

/** Text as a layer looks as the same title in the picture does. */
std::string texts() {
    std::ifstream font("../main/assets/fonts/NotoSans-Regular.ttf", std::ios::binary);
    useFont({std::istreambuf_iterator<char>(font), std::istreambuf_iterator<char>()});
    const auto a = load(CLIPS + "golden/bars.mp4");
    const Colors colors = Colors::of(*a);
    std::string notes;
    for (int edge = 0; edge < 3; edge++) {
        const std::string line = "text 5 0.5 0.5 120 16763904 " + std::to_string(edge) + " -1 -1 Two lines,\\nand glyphs";
        const auto got = exported({{a, 4, 4}}, {plansOf("layer 3 0 40000 0\n" + line), {0}});
        Alone title(a, colors, Effects::parse(line)), plain(a, colors);
        const FramePtr want = title.stage.get(4), without = plain.stage.get(4);
        near(got[0].get(), 2, "edge " + std::to_string(edge), [&](int p, int x, int y) { return at(want.get(), p, x, y); });
        int changed = 0;
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) changed += at(got[0].get(), 0, x, y) != at(without.get(), 0, x, y);
        require(changed > 1000, "there is no text");
        notes += (edge ? ", " : "") + std::to_string(changed);
    }
    // Twice as large, and somewhere else.
    const std::string text = "text 5 0.5 0.5 60 16777215 0 -1 -1 Hello";
    const auto got = exported({{a, 4, 4}}, {plansOf("layer 3 0 40000 0\n" + text + "\nscale 0 2 0\nx 0 0.25 0"), {0}});
    Alone title(a, colors, Effects::parse("text 5 0.25 0.5 120 16777215 0 -1 -1 Hello"));
    near(got[0].get(), 2, "larger text", [&, want = std::shared_ptr<AVFrame>(title.stage.get(4).release(), [](AVFrame* f) { av_frame_free(&f); })](int p, int x, int y) { return at(want.get(), p, x, y); });
    return notes + " pixels of text";
}

/** What the app shows is what the encoder gets, whatever was looked at before. */
std::string stills() {
    std::ifstream font("../main/assets/fonts/NotoSans-Regular.ttf", std::ios::binary);
    useFont({std::istreambuf_iterator<char>(font), std::istreambuf_iterator<char>()});
    for (const std::string first : {"golden/bars.mp4", "h264_10.mp4", "hdr10.mp4"}) {
        const auto a = load(CLIPS + first), green = load(CLIPS + "golden/green.mp4"), b = load(CLIPS + "golden/cam_a.mp4");
        Segment reversed{b, 20, 60};
        reversed.motion.reversed = true, reversed.motion.speed = 200;
        const auto plans = plansOf("layer 0 0 700000 3\nvideo 1\nscale 0 0.3 1 500000 0.8 0\nturn 0 0 0 500000 45 0\nmask 1 30 0 0 1 1\n"
                                   "layer 0 80000 600000 0\nvideo 0\nkey 45376 40 10\nx 0 0.3 2 600000 0.7 0\ny 0 0.3 2 600000 0.5 0\n"
                                   "layer 2 200000 600000 2\nfile " + CLIPS + "golden/transparent.apng\nrepeats\nscale 0 0.5 0\n"
                                   "layer 3 0 900000 0\ntext 5 0.5 0.5 90 65280 1 -1 -1 Text\nopacity 0 0 0 400000 100 0",
                                   {{green, 10, 40}, reversed});
        const auto got = exported({{a, 5, 24}}, {plans, times(20)});
        Colors colors = Colors::of(*a);
        Alone under(a, colors);
        Compositor layers(*plans, SIZE, colors);
        for (const int n : {12, 3, 19, 0, 13, 13, 7, 1, 18}) {
            const FramePtr f = layers.put(under.stage.get(5 + n), n * FRAME);
            require(same(f.get(), got[n].get()), first + ": frame " + std::to_string(n) + " of the export looks different");
        }
    }
    return "9 of 20 frames each in 8 bits, 10 bits and HDR";
}

/** White of a normal picture is that of HDR, and HDR in a normal video is converted as the main video would be. */
std::string hdr() {
    const Png white(640, 360, 0xFFFFFF), gray(640, 360, 0x808080);
    for (const std::string name : {"hdr10.mp4", "size_hlg_1920x1080.mp4"}) {
        const auto a = load(CLIPS + name), b = load(CLIPS + "golden/bars.mp4");
        const Colors colors = Colors::of(*a);
        require(colors.isHdr() && colors.deep, name + " is not HDR");
        const auto seen = [&](const std::string& file, int blend) { return exported({{a, 5, 5}}, {plansOf("layer 1 0 40000 " + std::to_string(blend) + "\nfile " + file), {0}}); };
        Alone under(a, colors);
        const FramePtr plain = under.stage.get(5);
        const auto normal = seen(white.path, 0), multiplied = seen(white.path, 1), screened = seen(white.path, 2), half = seen(gray.path, 1);
        const auto level = colors.samplesOf(0xFFFFFF);
        near(normal[0].get(), 0, name + ", white", [&](int p, int, int) { return level[p]; });
        // Curves that are looked up in a table are off by a little, where colors are strong.
        near(multiplied[0].get(), 3, name + ", multiplied with white", [&](int p, int x, int y) { return at(plain.get(), p, x, y); });
        double before = 0, after = 0;
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) {
                require(at(screened[0].get(), 0, x, y) >= at(plain.get(), 0, x, y) - 3, name + ": highlights turned darker");
                before += at(plain.get(), 0, x, y), after += at(half[0].get(), 0, x, y);
            }
        require(after < 0.9 * before, name + ": multiplied with gray, it is not darker");
        // An HDR layer in a normal video.
        const Colors usual = Colors::of(*b);
        const auto toned = exported({{b, 0, 0}}, {plansOf("layer 0 0 40000 0\nvideo 0", {{a, 5, 5}}), {0}});
        Effects e;
        e.fill = Effects::Fill::Stretch;
        Alone converted(a, usual, e);
        require(same(toned[0].get(), converted.stage.get(5).get()), name + " in a normal video looks different");
    }
    return "HDR10 and HLG";
}

/** A layer moves on while a frame stays: with a rate of its own, and in a GIF or WebP. */
std::string held() {
    const auto a = load(CLIPS + "golden/bars.mp4");
    const Png black(64, 36, 0), white(160, 90, 0xFFFFFF);
    Segment photo{a, 0, 0};
    photo.motion.hold = 1'000'000'000;
    const auto plans = plansOf("layer 1 0 9000000 0\nfile " + black.path + "\nlayer 1 200000 600000 0\nfile " + white.path + "\nscale 0 0.25 0\nx 0 0.2 0 600000 0.8 0\ny 0 0.5 0 600000 0.5 0");
    const auto got = exported({photo, {a, 1, 5}}, {plans, {0, 1'000'000, 1'040'000, 1'080'000, 1'120'000, 1'160'000}}, {50, 1});
    require(got.size() == 60, std::to_string(got.size()) + " frames instead of 60");
    for (int n = 0; n < 60; n++) {
        double sum = 0, sx = 0;
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) sum += shareAt(got[n].get(), x, y), sx += shareAt(got[n].get(), x, y) * (x + 0.5);
        const double t = n / 50. - 0.2;
        if (t < -1e-9 || t >= 0.6 - 1e-9) require(sum == 0, "frame " + std::to_string(n) + " shows the layer");
        else require(sum > 0 && std::abs(sx / sum - (0.2 + t) * W) < 0.1, "frame " + std::to_string(n) + " has the layer at " + str(sx / sum));
    }
    std::string notes;
    for (const double rate : {0., 10.}) {
        Animation how{true, 320, 180, rate, 0, 101, SIZE, Colors::of(*a), {plans, {0}}};
        const std::string path = TEMP + "/layer_held_" + std::to_string(getpid()) + ".webp";
        const int fd = open(path.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
        writeAnimation({photo}, how, fd, nullptr);
        close(fd);
        Animated file(path);
        const int count = file.numberAt(INT64_MAX / 2, false) + 1;
        // 0.6 s of movement, and a picture before and after it.
        require(rate > 0 ? count == 8 : count >= 18 && count <= 21, std::to_string(count) + " pictures at a rate of " + str(rate));
        require(std::abs(file.length() - 1'000'000) < 20'000, "it takes " + std::to_string(file.length()));
        notes += ", " + std::to_string(count) + " pictures";
        remove(path.c_str());
    }
    return "60 frames" + notes;
}

/** What is wrong is refused, not drawn. */
std::string wrong() {
    const auto a = load(CLIPS + "golden/bars.mp4");
    for (const char* text : {"x 0 1 0", "layer 9 0 1 0", "layer 1 0 0 0\nfile a", "layer 1 0 1 0", "layer 0 0 1 0\nvideo 0", "layer 1 0 1 0\nfile a\nx 5 1 0 5 2 0", "layer 1 0 1 0\nfile a\nx", "layer 1 0 1 0\nfile a\ncrop 0 0 0 1",
                             "layer 1 0 1 0\nfile a\nmask 5 0 0 0 1 1", "layer 1 0 1 0\nfile a\nscale 0 0 0", "layer 1 0 1 0\nfile a\nwhat 1", "layer 3 0 1 0"})
        require(!problemIn([&] { LayerPlans::parse(text, {}); }).empty(), std::string("this was read: ") + text);
    const Png white(64, 36, 0xFFFFFF);
    const auto plans = plansOf("layer 1 0 40000 0\nfile " + white.path);
    require(!problemIn([&] { exported({{a, 0, 1}}, {plans, {0}}); }).empty(), "a time is missing");
    require(!problemIn([&] { exported({{a, 0, 0}}, {plansOf("layer 1 0 40000 0\nfile nothing.png"), {0}}); }).empty(), "a file is missing");
    return "13 of 13";
}

/** Turned pictures have each pixel where a simple loop puts it, and nothing is written beside them. */
std::string turning() {
    int count = 0;
    for (const int bytes : {1, 2, 3, 4, 6})
        for (const Size size : {Size{1, 1}, {32, 32}, {33, 31}, {7, 100}, {131, 65}})
            for (const int degrees : {0, 90, 180, 270}) {
                const bool side = degrees % 180;
                const int w = size.width, h = size.height, stride = w * bytes + 5, toW = side ? h : w, toH = side ? w : h, toStride = toW * bytes + 7;
                std::vector<uint8_t> from(size_t(stride * h)), to(size_t(toStride * toH), 0xEE), wanted = to;
                for (size_t i = 0; i < from.size(); i++) from[i] = uint8_t(i * 31 + i / 256);
                for (int y = 0; y < h; y++)
                    for (int x = 0; x < w; x++) {
                        const int toX = degrees == 0 ? x : degrees == 90 ? h - 1 - y : degrees == 180 ? w - 1 - x : y;
                        const int toY = degrees == 0 ? y : degrees == 90 ? x : degrees == 180 ? h - 1 - y : w - 1 - x;
                        for (int b = 0; b < bytes; b++) wanted[size_t(toY * toStride + toX * bytes + b)] = from[size_t(y * stride + x * bytes + b)];
                    }
                rotatePixels(from.data(), stride, w, h, to.data(), toStride, bytes, degrees);
                require(to == wanted, std::to_string(bytes) + " bytes, " + std::to_string(w) + "x" + std::to_string(h) + " by " + std::to_string(degrees));
                count++;
            }
    return std::to_string(count) + " pictures";
}

const std::map<std::string, std::function<std::string()>> TESTS = {
    {"blends", blends}, {"places", places}, {"masks", masks}, {"order", order}, {"keys", keys}, {"movement", movement}, {"animations", animations}, {"texts", texts}, {"stills", stills}, {"hdr", hdr},
    {"held", held}, {"wrong", wrong}, {"turning", turning}};

}  // namespace

int main(int argc, char** argv) {
    av_log_set_level(getenv("VERBOSE") ? AV_LOG_WARNING : AV_LOG_FATAL);
    if (argc < 2)
        for (auto& [name, f] : TESTS) printf("%s\n", name.c_str());
    bool ok = true;
    for (int i = 1; i < argc; i++) {
        std::string note;
        bool good = true;
        try {
            note = TESTS.at(argv[i])();
        } catch (const std::exception& e) {
            note = e.what();
            good = ok = false;
        }
        printf("%s %-10s %s\n", good ? "ok  " : "FAIL", argv[i], note.c_str());
    }
    return ok ? 0 : 1;
}
