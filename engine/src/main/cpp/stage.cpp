// SPDX-License-Identifier: GPL-3.0-or-later
#include "stage.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <locale>
#include <sstream>

#include "crew.h"
#include "images.h"
#include "layers.h"
#include "looks.h"
#include "output.h"
#include "text.h"

extern "C" {
#include <libavfilter/avfilter.h>
#include <libavfilter/buffersink.h>
#include <libavfilter/buffersrc.h>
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
std::pair<double, double> storedColorPlace(const AVFrame* f) {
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

Colors Colors::converted(Convert how) const {
    if (how == Convert::No || !isHdr()) return *this;
    return {AVCOL_SPC_BT709, how == Convert::Picture ? AVCOL_TRC_IEC61966_2_1 : AVCOL_TRC_BT709, false, false};
}

std::array<double, 3> Colors::levelsOf(double r, double g, double b) const {
    double c[3] = {r, g, b};
    if (isHdr()) {
        for (double& v : c) v = toLinear(v);
        // From the primaries of BT.709 to those of BT.2020.
        const double r2 = 0.627404 * c[0] + 0.329283 * c[1] + 0.043313 * c[2], g2 = 0.069097 * c[0] + 0.919540 * c[1] + 0.011362 * c[2],
                     b2 = 0.016391 * c[0] + 0.088013 * c[1] + 0.895595 * c[2];
        c[0] = r2, c[1] = g2, c[2] = b2;
        for (double& v : c) v = curve == AVCOL_TRC_SMPTE2084 ? toPq(v) : toHlg(v);
    }
    const AVLumaCoefficients* k = av_csp_luma_coeffs_from_avcsp(matrix);
    if (!k) k = av_csp_luma_coeffs_from_avcsp(AVCOL_SPC_BT709);
    const double kr = av_q2d(k->cr), kb = av_q2d(k->cb), y = kr * c[0] + (1 - kr - kb) * c[1] + kb * c[2];
    const double u = (c[2] - y) / (2 * (1 - kb)), v = (c[0] - y) / (2 * (1 - kr));
    const int most = deep ? 1023 : 255, unit = deep ? 4 : 1;
    if (fullRange) return {y * most, u * most + 128 * unit, v * most + 128 * unit};
    return {(16 + 219 * y) * unit, (128 + 224 * u) * unit, (128 + 224 * v) * unit};
}

std::array<int, 3> Colors::samplesOf(uint32_t rgb) const {
    const auto l = levelsOf((rgb >> 16 & 255) / 255., (rgb >> 8 & 255) / 255., (rgb & 255) / 255.);
    const int most = deep ? 1023 : 255;
    std::array<int, 3> s;
    for (int i = 0; i < 3; i++) s[i] = std::clamp(int(std::lround(l[i])), 0, most);
    return s;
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

class Deinterlacer {
public:
    explicit Deinterlacer(const AVFrame* like) : graph_(avfilter_graph_alloc()) {
        if (!graph_) throw std::bad_alloc();
        const std::string format = "video_size=" + std::to_string(like->width) + "x" + std::to_string(like->height) + ":pix_fmt=" + std::to_string(like->format) +
                                   ":time_base=1/100:pixel_aspect=1/1";
        AVFilterContext* filter = nullptr;
        add(&in_, "buffer", format.c_str());
        add(&filter, "bwdif", "mode=send_frame:parity=auto:deint=all");
        add(&out_, "buffersink", nullptr);
        check(avfilter_link(in_, 0, filter, 0), NAME);
        check(avfilter_link(filter, 0, out_, 0), NAME);
        check(avfilter_graph_config(graph_.get(), nullptr), NAME);
    }

    /** Takes the frames one after the other, and returns the one before, or null after the first. */
    FramePtr next(AVFrame* f) {
        f->pts = count_++;
        check(av_buffersrc_add_frame_flags(in_, f, AV_BUFFERSRC_FLAG_KEEP_REF), NAME);
        FramePtr out = newFrame();
        const int err = av_buffersink_get_frame(out_, out.get());
        if (err == AVERROR(EAGAIN)) return nullptr;
        check(err, NAME);
        return out;
    }

    int last = -1;  // the frame of the source that came last

private:
    static constexpr const char* NAME = "Deinterlacing";
    void add(AVFilterContext** c, const char* name, const char* options) {
        const AVFilter* f = avfilter_get_by_name(name);
        if (!f) throw Error(std::string("This build has no ") + name + " filter.");
        check(avfilter_graph_create_filter(c, f, name, options, nullptr, graph_.get()), NAME);
    }

    std::unique_ptr<AVFilterGraph, PtrPtrDeleter<avfilter_graph_free>> graph_;
    AVFilterContext *in_ = nullptr, *out_ = nullptr;
    int64_t count_ = 0;
};

class PictureFilter {
public:
    /** For frames like this one. The filter must take their format, or it would be changed. */
    PictureFilter(const AVFrame* like, const char* name, const std::string& options, const char* what) : graph_(avfilter_graph_alloc()), what_(what) {
        if (!graph_) throw std::bad_alloc();
        const std::string format = "video_size=" + std::to_string(like->width) + "x" + std::to_string(like->height) + ":pix_fmt=" + std::to_string(like->format) +
                                   ":time_base=1/100:pixel_aspect=1/1";
        AVFilterContext* filter = nullptr;
        add(&in_, "buffer", format.c_str());
        add(&filter, name, options.c_str());
        add(&out_, "buffersink", nullptr);
        check(avfilter_link(in_, 0, filter, 0), what_);
        check(avfilter_link(filter, 0, out_, 0), what_);
        check(avfilter_graph_config(graph_.get(), nullptr), what_);
        if (av_buffersink_get_format(out_) != like->format) throw Error(std::string(name) + " cannot keep the format of the picture.");
    }

    /** Gives it a frame, which it may keep, and returns the last one that came out then, or null. */
    FramePtr next(AVFrame* f, int64_t pts) {
        f->pts = pts;
        // The filter does not need to know where the colors lie, and would complain that it changes.
        const AVChromaLocation place = f->chroma_location;
        f->chroma_location = AVCHROMA_LOC_UNSPECIFIED;
        const int sent = av_buffersrc_add_frame_flags(in_, f, AV_BUFFERSRC_FLAG_KEEP_REF);
        f->chroma_location = place;
        check(sent, what_);
        FramePtr last;
        for (FramePtr out = newFrame();; out = newFrame()) {
            const int err = av_buffersink_get_frame(out_, out.get());
            if (err == AVERROR(EAGAIN)) {
                if (last) last->chroma_location = place;
                return last;
            }
            check(err, what_);
            last = std::move(out);
        }
    }

    int wanted = -1;   // the frame of the source that comes out next
    int radius = 0;    // how many frames before and after it count
    int64_t pts = 0;  // of the frame that went in last

private:
    void add(AVFilterContext** c, const char* name, const char* options) {
        const AVFilter* f = avfilter_get_by_name(name);
        if (!f) throw Error(std::string("This build has no ") + name + " filter.");
        check(avfilter_graph_create_filter(c, f, name, options, nullptr, graph_.get()), what_);
    }

    std::unique_ptr<AVFilterGraph, PtrPtrDeleter<avfilter_graph_free>> graph_;
    AVFilterContext *in_ = nullptr, *out_ = nullptr;
    const char* what_;
};

/** Options of FFmpeg filters with numbers that have a point, whatever the language of the phone. */
static std::string options(std::initializer_list<std::pair<const char*, double>> values) {
    std::ostringstream s;
    s.imbue(std::locale::classic());
    for (const auto& [name, value] : values) s << (s.tellp() > 0 ? ":" : "") << name << "=" << value;
    return s.str();
}

static Size turned(Size s, int degrees) { return degrees % 180 ? Size{s.height, s.width} : s; }

Stage::Stage(const Source& source, FrameDecoder& decoder, const Effects& effects, Size size, const Colors& colors)
    : source_(source), decoder_(decoder), effects_(effects), size_(size), seen_(turned(seenSize(source), effects.turn)), colors_(colors) {
    if (size.width < 2 || size.height < 2 || size.width % 2 || size.height % 2) throw Error("The size of the picture is not valid.");
    const auto& c = effects.crop;
    if (c.width && (c.left < 0 || c.top < 0 || c.width < 2 || c.height < 2 || c.left + c.width > seen_.width || c.top + c.height > seen_.height ||
                    (c.left | c.top | c.width | c.height) % 2))
        throw Error("The part of the picture that shall stay is not valid.");
    if (const AVFrame* first = source.firstFrame(); !source.images() && ::isHdr(first->color_trc) && !colors.isHdr()) {
        if (auto problem = toneProblem(source.videoParams()); !problem.empty()) throw Error(problem);
        tones_ = std::make_unique<ToneMapper>(first->color_trc, peakOf(source.videoParams(), first), colors.curve == AVCOL_TRC_IEC61966_2_1);
    }
    if (!effects.steady.empty()) steady_ = readSteady(effects.steady);
    for (const auto& p : {effects.zoom.start, effects.zoom.end})
        if (!(p.size >= 0.01 && p.left >= 0 && p.top >= 0 && p.left + p.size <= 1.0001 && p.top + p.size <= 1.0001)) throw Error("The zoom is not valid.");
    if (effects.denoise < 0 || effects.denoise > 100 || effects.sharpen < 0 || effects.sharpen > 100) throw Error("Denoise and sharpen go from 0 to 100.");
    for (const auto& a : effects.hidden)
        if (!(a.left >= -1 && a.top >= -1 && a.left + a.width <= 2 && a.top + a.height <= 2) ||
            std::any_of(a.path.begin(), a.path.end(), [](const Effects::Area::Step& st) { return !(std::abs(st.x - 0.5) <= 1.5 && std::abs(st.y - 0.5) <= 1.5); }))
            throw Error("An area to hide is not valid.");
    for (const auto& d : effects.drawings)
        for (const auto& [x, y] : d.points)
            if (!(std::abs(x) <= 10 && std::abs(y) <= 10)) throw Error("A drawing is not valid.");
    if (effects.look.on()) look_ = std::make_unique<ColorChange>(effects.look, colors);
    for (const auto& p : effects.pictures) layers_.push_back(Layer::picture(p, size, colors));
    for (const auto& d : effects.drawings) layers_.push_back(Layer::drawing(d, size, colors));
    if (!effects.texts.empty() || effects.subtitles.on()) text_ = std::make_unique<TextLayer>(effects, source, size, colors);
}

Stage::~Stage() = default;

FramePtr Stage::get(int n) {
    const int64_t time = av_rescale_q(source_.frame(n).pts - source_.frame(0).pts, source_.video()->time_base, {1, 1000000});
    FramePtr f = upright(effects_.denoise ? denoised(n) : plain(n));
    if (!effects_.hidden.empty() || look_) {
        f = own(std::move(f));
        std::vector<Effects::Area> now;
        for (const auto& area : effects_.hidden)
            if (area.span.has(time)) now.push_back(area.at(time));
        if (!now.empty()) hideAreas(f.get(), now, effects_.turn, effects_.mirrored, effects_.flipped);
        if (look_) look_->apply(f.get());
    }
    // After the hidden areas, which stay on what they hide; the colors do not change the motion.
    if (!steady_.empty()) f = steadied(f.get(), steadyAt(steady_, time));
    f = fitted(std::move(f), time);
    if (effects_.sharpen) {
        if (!sharpener_)
            sharpener_ = std::make_unique<PictureFilter>(f.get(), "unsharp", options({{"lx", 5}, {"ly", 5}, {"la", effects_.sharpen / 50.}, {"cx", 5}, {"cy", 5}, {"ca", 0}}), "Sharpening");
        FramePtr out = sharpener_->next(f.get(), sharpener_->pts++);
        if (!out) throw Error("Sharpening gave no picture.");
        out->chroma_location = f->chroma_location;
        f = std::move(out);
    }
    bool drawn = false;
    for (const Layer& layer : layers_)
        if (layer.span.has(time)) {
            if (!drawn) f = own(std::move(f)), drawn = true;
            layer.put(f.get());
        }
    if (text_) {
        if (!drawn) f = own(std::move(f));
        text_->put(f.get(), time, av_rescale_q(source_.frame(n).pts, source_.video()->time_base, NANO));
    }
    f = faded(std::move(f), time);
    f->colorspace = colors_.matrix;
    f->color_range = colors_.fullRange ? AVCOL_RANGE_JPEG : AVCOL_RANGE_MPEG;
    f->color_trc = colors_.curve;
    f->sample_aspect_ratio = {1, 1};
    return f;
}

FramePtr Stage::plain(int n) { return effects_.deinterlaced ? whole(n) : inColors(decoder_.get(n)); }

/** The frame itself, if nothing else uses its samples, or a copy that can be changed. */
FramePtr Stage::own(FramePtr f) {
    if (av_frame_is_writable(f.get())) return f;
    FramePtr copy = pool_.get(static_cast<AVPixelFormat>(f->format), f->width, f->height);
    copy->chroma_location = f->chroma_location;
    check(av_frame_copy(copy.get(), f.get()), "Video frame");
    return copy;
}

/**
 * Frame n made smooth with the same places of the frames around it (atadenoise), which depends only on them, wherever the user came
 * from. Before the first frame and after the last one, these come again, as the filter does it at the start. A new filter starts
 * a few frames earlier; what it makes of those is not wanted and only copied, as it then counts as off.
 */
FramePtr Stage::denoised(int n) {
    const int last = source_.frameCount() - 1;
    int radius = 4;
    if (!denoiser_ || denoiser_->wanted != n) {
        denoiser_.reset();
        const int start = std::max(0, n - radius);
        FramePtr first = plain(start);
        // 4K frames would need too much memory with the usual nine.
        if (int64_t(first->width) * first->height > 1920 * 1088) radius = 2;
        const double a = effects_.denoise * 0.0008;
        std::string how = options({{"s", 2 * radius + 1}, {"0a", a}, {"0b", 2 * a}, {"1a", a}, {"1b", 2 * a}, {"2a", a}, {"2b", 2 * a}}) + ":enable=gte(t\\,0)";
        denoiser_ = std::make_unique<PictureFilter>(first.get(), "atadenoise", how, "Denoising");
        // The frame after the last one that it needs makes it come out.
        const int sends = n - start + radius + 2;
        FramePtr out;
        for (int i = 0; i < sends; i++) out = denoiser_->next(i ? plain(std::min(start + i, last)).get() : first.get(), i - (sends - 1));
        denoiser_->wanted = n + 1, denoiser_->radius = radius;
        if (!out) throw Error("Denoising gave no picture.");
        return out;
    }
    radius = denoiser_->radius;
    FramePtr out = denoiser_->next(plain(std::min(n + radius + 1, last)).get(), ++denoiser_->pts);
    denoiser_->wanted = n + 1;
    if (!out) throw Error("Denoising gave no picture.");
    return out;
}

/** Frame n without lines of two times. It depends on this frame, the one before and the one after, wherever the user came from. */
FramePtr Stage::whole(int n) {
    const int last = source_.frameCount() - 1;
    const auto send = [&](int k) {
        const AVFrame* decoded = decoder_.get(std::clamp(k, 0, last));
        FramePtr f = inColors(decoded);
        f->flags = decoded->flags & (AV_FRAME_FLAG_INTERLACED | AV_FRAME_FLAG_TOP_FIELD_FIRST);
        const auto place = f->chroma_location;
        if (!deinterlacer_) deinterlacer_ = std::make_unique<Deinterlacer>(f.get());
        FramePtr out = deinterlacer_->next(f.get());
        deinterlacer_->last = k;
        if (out) out->chroma_location = place;
        return out;
    };
    if (!deinterlacer_ || deinterlacer_->last != n) {
        deinterlacer_.reset();
        // Before the first frame, the filter takes the first one again.
        if (n > 0) send(n - 1);
        send(n);
    }
    FramePtr f = send(n + 1);
    if (!f) throw Error("Deinterlacing gave no picture.");
    return f;
}

/** Planes of YUV with the depth, matrix and range of the output. They keep the size of the picture and that of its colors. */
FramePtr Stage::inColors(const AVFrame* f) {
    // Another layout of the same samples, as the phone's decoder gives them, must not change how they are rounded.
    FramePtr same;
    if (const AVPixelFormat planes = decoder_.planes(); planes != AV_PIX_FMT_NONE && f->format != planes) same = inPlanes(f, planes), f = same.get();
    FramePtr toned;
    if (tones_) toned = tones_->convert(f, pool_), toned->colorspace = AVCOL_SPC_BT709, toned->color_range = AVCOL_RANGE_MPEG, f = toned.get();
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

Stage::Place Stage::placeOf(int width, int height, Effects::Fill fill, Size size, const Effects::Zoom::Part& part) const {
    Effects::Crop c = effects_.crop;
    if (!c.width) c = {0, 0, seen_.width, seen_.height};
    double left = c.left, top = c.top, w = c.width, h = c.height;
    int toW = size.width, toH = size.height;
    const double zoomW = toW / w, zoomH = toH / h;
    if (fill == Effects::Fill::Borders) {
        const double zoom = std::min(zoomW, zoomH);
        toW = std::clamp(2 * int(std::lround(w * zoom / 2)), 2, size.width);
        toH = std::clamp(2 * int(std::lround(h * zoom / 2)), 2, size.height);
    } else if (fill == Effects::Fill::Cut) {
        const double zoom = std::max(zoomW, zoomH), goneW = w - toW / zoom, goneH = h - toH / zoom;
        left += goneW / 2, top += goneH / 2, w -= goneW, h -= goneH;
        // Without a change of size, the samples stay as they are, and colors belong to pairs of them.
        if (zoom == 1 && !effects_.zoom.on()) left = 2 * std::floor(left / 2), top = 2 * std::floor(top / 2);
    }
    left += part.left * w, top += part.top * h, w *= part.size, h *= part.size;
    // The stored picture may have pixels that are not square.
    const double pw = double(width) / seen_.width, ph = double(height) / seen_.height;
    Place p{{w * pw / toW, left * pw, 0, 0, toW}, {h * ph / toH, top * ph, 0, 0, toH}, (size.width - toW) / 4 * 2, (size.height - toH) / 4 * 2};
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

/** Where the colors of an upright picture lie. Turning moves them as well. */
std::pair<double, double> Stage::colorPlace(const AVFrame* f) const {
    const int degrees = (source_.rotation() + effects_.turn) % 360;
    auto [x, y] = storedColorPlace(f);
    if (degrees == 90) std::swap(x, y), x = 1 - x;
    if (degrees == 180) x = 1 - x, y = 1 - y;
    if (degrees == 270) std::swap(x, y), y = 1 - y;
    if (effects_.mirrored) x = 1 - x;
    if (effects_.flipped) y = 1 - y;
    const AVPixFmtDescriptor* d = layoutOf(f);
    return {d->log2_chroma_w ? x : 0, d->log2_chroma_h ? y : 0.5};
}

/** One color, or the picture f so large that nothing stays empty, and so blurred that nobody looks at it. */
void Stage::fillBorders(const AVFrame* f, AVFrame* out) {
    const AVPixFmtDescriptor* d = layoutOf(f);
    const bool deep = d->comp[0].depth > 8;
    const int bits = deep ? 10 : 8;
    if (!effects_.blurred) {
        const std::array<int, 3> color = colors_.samplesOf(effects_.border);
        for (int p = 0; p < 3; p++) {
            const int w = p ? out->width / 2 : out->width, h = p ? out->height / 2 : out->height;
            for (int y = 0; y < h; y++)
                if (deep) std::fill_n(rowOf<uint16_t>(out, p, y), w, uint16_t(color[p]));
                else memset(rowOf<uint8_t>(out, p, y), color[p], size_t(w));
        }
        return;
    }
    // Blurring a small picture takes little time, and making it large again blurs it as well.
    const int shorter = std::min(out->width, out->height), less = std::max(1, shorter / 90);
    const Size size{std::max(4, out->width / less / 2 * 2), std::max(4, out->height / less / 2 * 2)};
    const Place place = placeOf(f->width, f->height, Effects::Fill::Cut, size, {});
    const auto [x, y] = colorPlace(f);
    small_.across[0].prepare(place.across), small_.down[0].prepare(place.down);
    small_.across[1].prepare(colorAxis(place.across, d->log2_chroma_w, x)), small_.down[1].prepare(colorAxis(place.down, d->log2_chroma_h, y));
    const Axis across{double(size.width) / out->width, 0, 0, size.width, out->width}, down{double(size.height) / out->height, 0, 0, size.height, out->height};
    large_.across[0].prepare(across), large_.down[0].prepare(down);
    large_.across[1].prepare(colorAxis(across, true, x)), large_.down[1].prepare(colorAxis(down, true, y));
    FramePtr small = pool_.get(planesOf(true, true, deep), size.width, size.height);
    const auto make = deep ? resample<uint16_t> : resample<uint8_t>;
    for (int p = 0; p < 3; p++) {
        inRows(small_.down[p > 0].count(), [&](int from, int to) {
            make(f->data[p], f->linesize[p], small_.across[p > 0], small_.down[p > 0], small->data[p], small->linesize[p], bits, from, to);
        });
        const int w = p ? size.width / 2 : size.width, h = p ? size.height / 2 : size.height;
        (deep ? blur<uint16_t> : blur<uint8_t>)(small->data[p], small->linesize[p], w, h, p ? 2 : 4);
        inRows(large_.down[p > 0].count(), [&](int from, int to) {
            make(small->data[p], small->linesize[p], large_.across[p > 0], large_.down[p > 0], out->data[p], out->linesize[p], bits, from, to);
        });
    }
}

FramePtr Stage::fitted(FramePtr f, int64_t time) {
    const Place place = placeOf(f->width, f->height, effects_.fill, size_, effects_.zoom.at(time));
    const AVPixFmtDescriptor* d = layoutOf(f.get());
    const bool deep = d->comp[0].depth > 8;
    const bool full = place.across.count == size_.width && place.down.count == size_.height;
    if (full && !effects_.tilt && place.across.exact() && place.down.exact() && d->log2_chroma_w && d->log2_chroma_h) {
        // Nothing but a part of the picture, so it can stay where it is.
        const int left = int(place.across.shift), top = int(place.down.shift), bytes = deep ? 2 : 1;
        f->width = size_.width, f->height = size_.height;
        for (int p = 0; p < 3; p++) f->data[p] += int64_t(p ? top / 2 : top) * f->linesize[p] + int64_t(p ? left / 2 : left) * bytes;
        return f;
    }
    const auto [x, y] = colorPlace(f.get());
    FramePtr out = pool_.get(planesOf(true, true, deep), size_.width, size_.height);
    if (!full || effects_.tilt) fillBorders(f.get(), out.get());
    const auto corner = [&](int p) { return out->data[p] + int64_t(p ? place.top / 2 : place.top) * out->linesize[p] + int64_t(p ? place.left / 2 : place.left) * (deep ? 2 : 1); };
    const int bits = deep ? 10 : 8;
    if (effects_.tilt) {
        // From the visible part to the whole picture with square pixels, back by the angle around its middle, and to the stored samples.
        const double angle = effects_.tilt * M_PI / 1800, cos = std::cos(angle), sin = std::sin(angle);
        const double pw = double(f->width) / seen_.width, ph = double(f->height) / seen_.height, middleX = seen_.width / 2., middleY = seen_.height / 2.;
        const auto stored = [&](double ox, double oy) {
            const double sx = (place.across.scale * ox + place.across.shift) / pw - middleX, sy = (place.down.scale * oy + place.down.shift) / ph - middleY;
            return std::pair((sx * cos + sy * sin + middleX) * pw, (sy * cos - sx * sin + middleY) * ph);
        };
        for (int p = 0; p < 3; p++) {
            const int step = p ? 2 : 1, halfW = p ? 1 << d->log2_chroma_w : 1, halfH = p ? 1 << d->log2_chroma_h : 1;
            // Where the first sample of this plane lies, with its color between two pixels, and how far it is to the next ones.
            const double px = p ? x : 0, py = p ? (d->log2_chroma_h ? y : 0.5) : 0;
            const auto at = [&](int i, int j) {
                const auto [u, v] = stored(i * step + px + 0.5, j * step + py + 0.5);
                return std::pair((u - 0.5 - (halfW > 1 ? px : 0)) / halfW, (v - 0.5 - (halfH > 1 ? py : 0)) / halfH);
            };
            const auto [x0, y0] = at(0, 0);
            const auto [x1, y1] = at(1, 0);
            const auto [x2, y2] = at(0, 1);
            const Tilt tilt{x0, y0, x1 - x0, y1 - y0, x2 - x0, y2 - y0, f->width / halfW, f->height / halfH};
            inRows(place.down.count / step, [&](int from, int to) {
                (deep ? tilted<uint16_t> : tilted<uint8_t>)(f->data[p], f->linesize[p], tilt, corner(p), out->linesize[p], place.across.count / step, bits, from, to);
            });
        }
    } else {
        picture_.across[0].prepare(place.across), picture_.down[0].prepare(place.down);
        picture_.across[1].prepare(colorAxis(place.across, d->log2_chroma_w, x)), picture_.down[1].prepare(colorAxis(place.down, d->log2_chroma_h, y));
        for (int p = 0; p < 3; p++)
            inRows(picture_.down[p > 0].count(), [&](int from, int to) {
                (deep ? resample<uint16_t> : resample<uint8_t>)(f->data[p], f->linesize[p], picture_.across[p > 0], picture_.down[p > 0], corner(p), out->linesize[p], bits, from, to);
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
        f = own(std::move(f));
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
