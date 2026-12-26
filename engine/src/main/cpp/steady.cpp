// SPDX-License-Identifier: GPL-3.0-or-later
#include "steady.h"

#include <algorithm>
#include <cmath>
#include <fstream>
#include <sstream>

#include "stage.h"

extern "C" {
#include <libavutil/pixdesc.h>
#include <vid.stab/libvidstab.h>
}

namespace {

constexpr int LARGEST = 640;    // the frames are examined this small at most: quicker, and enough for the motion of a camera
constexpr int SMOOTHING = 15;   // frames before and after that make the smooth path of the camera, as vid.stab's default
constexpr int MOST_STEPS = 10'000'000;

/** vid.stab says nothing: the engine reports failures itself. */
int quiet(int, const char*, const char*, ...) { return 0; }

/** The brightness of a frame of the stage at 8 bits, rows without gaps, as vid.stab reads PF_GRAY8. */
void grayOf(const AVFrame* f, std::vector<uint8_t>& out) {
    out.resize(size_t(f->width) * f->height);
    const bool deep = av_pix_fmt_desc_get(AVPixelFormat(f->format))->comp[0].depth > 8;
    for (int y = 0; y < f->height; y++) {
        const uint8_t* row = f->data[0] + int64_t(y) * f->linesize[0];
        uint8_t* to = out.data() + size_t(y) * f->width;
        if (deep)
            for (int x = 0; x < f->width; x++) to[x] = uint8_t(std::min(255, reinterpret_cast<const uint16_t*>(row)[x] >> 2));
        else
            std::copy(row, row + f->width, to);
    }
}

/** Moves one plane: for each pixel of the result, the place in the original, between its pixels. */
template <class T>
void movePlane(const AVFrame* from, AVFrame* to, int plane, int shiftX, int shiftY, const Steady& s, int maximum) {
    const int pw = AV_CEIL_RSHIFT(from->width, shiftX), ph = AV_CEIL_RSHIFT(from->height, shiftY);
    // In pixels of the whole picture, as vid.stab counts: p_source = M⁻¹ (p - middle - t) + middle.
    const double w = from->width, h = from->height, sx = 1 << shiftX, sy = 1 << shiftY;
    const double z = 1 - s.zoom / 100, c = z * std::cos(-s.angle), sn = z * std::sin(-s.angle);
    const double tx = s.x * w, ty = s.y * h;
    for (int y = 0; y < ph; y++) {
        T* out = reinterpret_cast<T*>(to->data[plane] + int64_t(y) * to->linesize[plane]);
        const double dy = (y + 0.5) * sy - h / 2;
        for (int x = 0; x < pw; x++) {
            const double dx = (x + 0.5) * sx - w / 2;
            const double fx = std::clamp((c * dx + sn * dy + w / 2 - tx) / sx - 0.5, 0., pw - 1.);
            const double fy = std::clamp((-sn * dx + c * dy + h / 2 - ty) / sy - 0.5, 0., ph - 1.);
            const int x0 = int(fx), y0 = int(fy), x1 = std::min(x0 + 1, pw - 1), y1 = std::min(y0 + 1, ph - 1);
            const double ax = fx - x0, ay = fy - y0;
            const auto at = [&](int px, int py) { return double(reinterpret_cast<const T*>(from->data[plane] + int64_t(py) * from->linesize[plane])[px]); };
            const double v = (at(x0, y0) * (1 - ax) + at(x1, y0) * ax) * (1 - ay) + (at(x0, y1) * (1 - ax) + at(x1, y1) * ax) * ay;
            out[x] = T(std::clamp(int(v + 0.5), 0, maximum));
        }
    }
}

}  // namespace

std::vector<Steady> examineShake(const Source& source, int first, int last, const Progress& progress) {
    if (first < 0 || last <= first || last >= source.frameCount()) throw Error("At least two frames are needed to stabilize.");
    vs_log = quiet;
    const Size seen = seenSize(source);
    const double shrink = std::min(1., double(LARGEST) / std::max(seen.width, seen.height));
    const Size small{std::max(32, 2 * int(seen.width * shrink / 2)), std::max(32, 2 * int(seen.height * shrink / 2))};
    FrameDecoder decoder(source, 1);
    Stage stage(source, decoder, Effects{}, small, Colors::of(source));

    VSFrameInfo info;
    if (!vsFrameInfoInit(&info, small.width, small.height, PF_GRAY8)) throw Error("The stabilizer cannot be started.");
    VSMotionDetectConfig detectHow = vsMotionDetectGetDefaultConfig("steady");
    detectHow.shakiness = 5, detectHow.accuracy = 15, detectHow.numThreads = 1;
    VSMotionDetect detect;
    if (vsMotionDetectInit(&detect, &detectHow, &info) != VS_OK) throw Error("The stabilizer cannot be started.");
    VSManyLocalMotions motions;
    vs_vector_init(&motions, last - first + 1);
    // vid.stab keeps its lists in plain C: they are freed here, whatever happens.
    struct Free {
        VSMotionDetect* detect;
        VSManyLocalMotions* motions;
        ~Free() {
            if (detect) vsMotionDetectionCleanup(detect);
            for (int i = 0; i < vs_vector_size(motions); i++) vs_vector_del(VSMLMGet(motions, i));
            vs_vector_del(motions);
        }
    } free{&detect, &motions};

    std::vector<uint8_t> gray;
    std::vector<int64_t> times;
    for (int n = first; n <= last; n++) {
        report(progress, 0.98 * (n - first) / (last - first + 1));
        const FramePtr f = stage.get(n);
        grayOf(f.get(), gray);
        VSFrame frame{};
        frame.data[0] = gray.data(), frame.linesize[0] = small.width;
        LocalMotions found;
        if (vsMotionDetection(&detect, &found, &frame) != VS_OK) throw Error("The stabilizer failed on frame " + std::to_string(n) + ".");
        vs_vector_append_dup(&motions, &found, sizeof(found));
        times.push_back(av_rescale_q(source.frame(n).pts - source.frame(0).pts, source.video()->time_base, {1, 1000000}));
    }
    vsMotionDetectionCleanup(&detect);
    free.detect = nullptr;

    VSTransformConfig smoothHow = vsTransformGetDefaultConfig("steady");
    smoothHow.relative = 1, smoothHow.smoothing = SMOOTHING, smoothHow.optZoom = 1, smoothHow.crop = VSKeepBorder, smoothHow.interpolType = VS_BiLinear;
    VSTransformData data;
    if (vsTransformDataInit(&data, &smoothHow, &info, &info) != VS_OK) throw Error("The stabilizer cannot be started.");
    VSTransformations moves;
    vsTransformationsInit(&moves);
    const bool done = vsLocalmotions2Transforms(&data, &motions, &moves) == VS_OK && vsPreprocessTransforms(&data, &moves) == VS_OK &&
                      moves.len == int(times.size());
    std::vector<Steady> out;
    if (done)
        for (int i = 0; i < moves.len; i++)
            out.push_back({times[size_t(i)], moves.ts[i].x / small.width, moves.ts[i].y / small.height, moves.ts[i].alpha, moves.ts[i].zoom});
    vsTransformationsCleanup(&moves);
    vsTransformDataCleanup(&data);
    if (!done) throw Error("The stabilizer could not find how the camera moves.");
    report(progress, 1);
    return out;
}

std::string steadyText(const std::vector<Steady>& steps) {
    std::ostringstream out;
    out.precision(9);
    for (const Steady& s : steps) out << s.time << ' ' << s.x << ' ' << s.y << ' ' << s.angle << ' ' << s.zoom << '\n';
    return out.str();
}

std::vector<Steady> readSteady(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) throw Error("The stabilizer's file cannot be read.");
    std::vector<Steady> out;
    for (Steady s; in >> s.time >> s.x >> s.y >> s.angle >> s.zoom;) {
        // Times in order, and moves that leave a picture: at most the whole frame away, a quarter turn, 60 % larger.
        if ((!out.empty() && s.time <= out.back().time) || !(std::abs(s.x) <= 1 && std::abs(s.y) <= 1 && std::abs(s.angle) <= 1.6 && std::abs(s.zoom) <= 60) ||
            out.size() >= MOST_STEPS)
            throw Error("The stabilizer's file is damaged.");
        out.push_back(s);
    }
    if (!in.eof() || out.empty()) throw Error("The stabilizer's file is damaged.");
    return out;
}

const Steady& steadyAt(const std::vector<Steady>& steps, int64_t time) {
    auto after = std::upper_bound(steps.begin(), steps.end(), time, [](int64_t t, const Steady& s) { return t < s.time; });
    return after == steps.begin() ? steps.front() : *(after - 1);
}

FramePtr steadied(const AVFrame* f, const Steady& step) {
    const AVPixFmtDescriptor* d = av_pix_fmt_desc_get(AVPixelFormat(f->format));
    if (!d || !(d->flags & AV_PIX_FMT_FLAG_PLANAR) || d->flags & (AV_PIX_FMT_FLAG_RGB | AV_PIX_FMT_FLAG_BE)) throw Error("This picture cannot be stabilized.");
    FramePtr out = newFrame();
    out->format = f->format, out->width = f->width, out->height = f->height;
    check(av_frame_get_buffer(out.get(), 0), "Stabilizing");
    check(av_frame_copy_props(out.get(), f), "Stabilizing");
    const int depth = d->comp[0].depth;
    for (int p = 0; p < d->nb_components; p++) {
        const int sx = p ? d->log2_chroma_w : 0, sy = p ? d->log2_chroma_h : 0;
        if (depth > 8) movePlane<uint16_t>(f, out.get(), p, sx, sy, step, (1 << depth) - 1);
        else movePlane<uint8_t>(f, out.get(), p, sx, sy, step, 255);
    }
    return out;
}
