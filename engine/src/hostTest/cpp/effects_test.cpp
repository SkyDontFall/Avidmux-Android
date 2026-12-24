// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of the finished frames of segments with effects: which samples they have, that stepping about does not
// matter, and that an export holds what the still picture shows.
// effects_test <clip>...
#include <map>

#include "borders.h"
#include "helpers.h"
#include "reencode.h"
#include "stage.h"

extern "C" {
#include <libavfilter/avfilter.h>
#include <libavfilter/buffersink.h>
#include <libavfilter/buffersrc.h>
}

namespace {

int sample(const AVFrame* f, int p, int x, int y) {
    const uint8_t* row = f->data[p] + int64_t(y) * f->linesize[p];
    return f->format == AV_PIX_FMT_YUV420P10 ? reinterpret_cast<const uint16_t*>(row)[x] : row[x];
}

int widthOf(const AVFrame* f, int p) { return p ? f->width / 2 : f->width; }
int heightOf(const AVFrame* f, int p) { return p ? f->height / 2 : f->height; }

/** What is wrong if f is not expected(plane, x, y) everywhere, give or take most. */
template <class Expected>
std::string compare(const AVFrame* f, int most, Expected expected) {
    int worst = 0, wp = 0, wx = 0, wy = 0;
    for (int p = 0; p < 3; p++)
        for (int y = 0; y < heightOf(f, p); y++)
            for (int x = 0; x < widthOf(f, p); x++)
                if (const int e = std::abs(sample(f, p, x, y) - expected(p, x, y)); e > worst) worst = e, wp = p, wx = x, wy = y;
    if (worst <= most) return "";
    return "plane " + std::to_string(wp) + " is wrong by " + std::to_string(worst) + " at " + std::to_string(wx) + "," + std::to_string(wy);
}

/** A number that only the same picture has. */
uint64_t hashOf(const AVFrame* f) {
    uint64_t h = FNV_START;
    const bool deep = f->format == AV_PIX_FMT_YUV420P10;
    for (int p = 0; p < 3; p++)
        for (int y = 0; y < heightOf(f, p); y++) h = fnv1a(f->data[p] + int64_t(y) * f->linesize[p], widthOf(f, p) * (deep ? 2 : 1), h);
    return h;
}

struct Failure : std::runtime_error {
    using std::runtime_error::runtime_error;
};

void expect(const std::string& problem, const std::string& what) {
    if (!problem.empty()) throw Failure(what + ": " + problem);
}

/** The curve that the engine uses to calculate a sample between others. */
double cubic(double x) {
    x = std::abs(x);
    return x < 1 ? (1.4 * x - 2.4) * x * x + 1 : x < 2 ? ((-0.6 * x + 3) * x - 4.8) * x + 2.4 : 0;
}

/** What a filter of FFmpeg makes of these frames. */
std::vector<FramePtr> filtered(const std::string& filter, const std::vector<FramePtr>& frames, AVRational base) {
    std::unique_ptr<AVFilterGraph, PtrPtrDeleter<avfilter_graph_free>> graph(avfilter_graph_alloc());
    AVFilterContext *in, *out;
    const AVFrame* f = frames[0].get();
    const std::string size = "video_size=" + std::to_string(f->width) + "x" + std::to_string(f->height) + ":pix_fmt=" + std::to_string(f->format) +
                             ":time_base=" + std::to_string(base.num) + "/" + std::to_string(base.den);
    check(avfilter_graph_create_filter(&in, avfilter_get_by_name("buffer"), "in", size.c_str(), nullptr, graph.get()), "Filter");
    check(avfilter_graph_create_filter(&out, avfilter_get_by_name("buffersink"), "out", nullptr, nullptr, graph.get()), "Filter");
    AVFilterInOut *from = avfilter_inout_alloc(), *to = avfilter_inout_alloc();
    from->name = av_strdup("in"), from->filter_ctx = in, to->name = av_strdup("out"), to->filter_ctx = out;
    check(avfilter_graph_parse_ptr(graph.get(), filter.c_str(), &to, &from, nullptr), "Filter");
    check(avfilter_graph_config(graph.get(), nullptr), "Filter");
    std::vector<FramePtr> all;
    for (size_t i = 0; i <= frames.size(); i++) {
        check(av_buffersrc_add_frame_flags(in, i < frames.size() ? frames[i].get() : nullptr, AV_BUFFERSRC_FLAG_KEEP_REF), "Filter");
        for (FramePtr o = newFrame(); av_buffersink_get_frame(out, o.get()) >= 0; o = newFrame()) all.push_back(std::move(o));
    }
    return all;
}

/** Straighten, zoom, borders and deinterlacing. */
void testMore(const std::shared_ptr<Source>& s) {
    const Colors colors = Colors::of(*s);
    const int middle = s->frameCount() / 2, unit = colors.deep ? 4 : 1;
    const Size seen = seenSize(*s);
    FrameDecoder decoder(*s);
    const auto make = [&](const Effects& e, Size size, int frame) { return Stage(*s, decoder, e, size, colors).get(frame); };
    const FramePtr base = make({}, seen, middle);
    const AVPixFmtDescriptor* layout = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(decoder.get(middle)->format));
    const bool plain = av_cmp_q(pixelAspect(*s), {1, 1}) == 0 && layout->log2_chroma_w == 1 && layout->log2_chroma_h == 1;

    // A point above the middle goes to the right when the picture turns clockwise. Every sample is the one that belongs there.
    if (plain) for (const int tilt : {37, -200}) {
        Effects e;
        e.tilt = tilt, e.border = 0xFF0000;
        const FramePtr f = make(e, seen, middle);
        const double angle = tilt * M_PI / 1800, cx = seen.width / 2. - 0.5, cy = seen.height / 2. - 0.5;
        const auto red = colors.samplesOf(0xFF0000);
        int inside = 0, outside = 0;
        double sum = 0;
        for (int y = 0; y < seen.height; y += 3)
            for (int x = 0; x < seen.width; x += 3) {
                // Turned back.
                const double u = cx + (x - cx) * std::cos(angle) + (y - cy) * std::sin(angle), v = cy - (x - cx) * std::sin(angle) + (y - cy) * std::cos(angle);
                const int got = sample(f.get(), 0, x, y);
                if (u < -2 || v < -2 || u > seen.width + 1 || v > seen.height + 1) {
                    if (got != red[0]) throw Failure("an empty corner has another color than the borders");
                    outside++;
                }
                if (u < 3 || v < 3 || u > seen.width - 4 || v > seen.height - 4) continue;
                double wanted = 0;
                for (int j = int(std::floor(v)) - 1; j < std::floor(v) + 3; j++)
                    for (int i = int(std::floor(u)) - 1; i < std::floor(u) + 3; i++) wanted += sample(base.get(), 0, i, j) * cubic(u - i) * cubic(v - j);
                const double off = std::abs(got - std::clamp(wanted, 0., colors.deep ? 1023. : 255.));
                sum += off, inside++;
                if (off > 4 * unit) throw Failure("straightened by " + std::to_string(tilt) + ": wrong by " + std::to_string(off) + " at " + std::to_string(x) + "," + std::to_string(y));
            }
        if (!outside || !inside || sum / inside > 0.6 * unit) throw Failure("straightened: " + std::to_string(sum / inside) + " levels off on average");
        // Colors go to the same place: calculated from the same samples in the other order, they are nearly the same.
        const int w = seen.width / 2, h = seen.height / 2;
        const auto [px, py] = std::pair(base->chroma_location == AVCHROMA_LOC_CENTER ? 0.5 : 0., 0.5);
        if (base->chroma_location == AVCHROMA_LOC_LEFT || base->chroma_location == AVCHROMA_LOC_UNSPECIFIED || base->chroma_location == AVCHROMA_LOC_CENTER) {
            if (!s->rotation()) for (int p : {1, 2}) for (int y = 0; y < h; y += 5) for (int x = 0; x < w; x += 5) {
                const double lx = 2 * x + px, ly = 2 * y + py;
                const double u = (cx + (lx - cx) * std::cos(angle) + (ly - cy) * std::sin(angle) - px) / 2, v = (cy - (lx - cx) * std::sin(angle) + (ly - cy) * std::cos(angle) - py) / 2;
                if (u < 3 || v < 3 || u > w - 4 || v > h - 4) continue;
                double wanted = 0;
                for (int j = int(std::floor(v)) - 1; j < std::floor(v) + 3; j++)
                    for (int i = int(std::floor(u)) - 1; i < std::floor(u) + 3; i++) wanted += sample(base.get(), p, i, j) * cubic(u - i) * cubic(v - j);
                if (const double off = std::abs(sample(f.get(), p, x, y) - std::clamp(wanted, 0., colors.deep ? 1023. : 255.)); off > 4 * unit)
                    throw Failure("straightened: a color is wrong by " + std::to_string(off) + " at " + std::to_string(x) + "," + std::to_string(y));
            }
        }
    }

    // A zoom shows what a crop of the same part shows, moves evenly, and is where it belongs before, between and after its times.
    if (plain && seen.width % 8 == 0 && seen.height % 8 == 0) {
        const auto timeOf = [&](int frame) { return av_rescale_q(s->frame(frame).pts - s->frame(0).pts, s->video()->time_base, {1, 1000000}); };
        Effects zoom, crop;
        zoom.zoom = {{}, {0.25, 0.5, 0.5}, timeOf(4), timeOf(middle - 2)};
        crop.crop = {seen.width / 4, seen.height / 2, seen.width / 2, seen.height / 2};
        const FramePtr a = make(zoom, seen, middle), b = make(crop, seen, middle);
        for (int p = 0; p < 3; p++) for (int y = 8; y < heightOf(a.get(), p) - 8; y++) for (int x = 8; x < widthOf(a.get(), p) - 8; x++)
            if (std::abs(sample(a.get(), p, x, y) - sample(b.get(), p, x, y)) > unit) throw Failure("a zoom shows another part of the picture than it should");
        if (hashOf(make(zoom, seen, 3).get()) != hashOf(make({}, seen, 3).get())) throw Failure("a zoom changes a frame before it begins");
        const auto half = zoom.zoom.at((zoom.zoom.from + zoom.zoom.to) / 2);
        if (std::abs(half.left - 0.125) > 1e-5 || std::abs(half.top - 0.25) > 1e-5 || std::abs(half.size - 0.75) > 1e-5) throw Failure("a zoom is not half way in the middle");
    }

    // Borders have their color, or are blurred, and the picture between them stays as it is.
    {
        const Size high{seen.width, (seen.height + 200) / 4 * 4};
        Effects color, blurred;
        color.border = 0x3060C0, blurred.blurred = true;
        const FramePtr a = make({}, high, middle), b = make(color, high, middle), c = make(blurred, high, middle);
        const auto wanted = colors.samplesOf(0x3060C0);
        const int top = (high.height - seen.height) / 4 * 2;
        double rough = 0;
        for (int p = 0; p < 3; p++) {
            const int step = p ? 2 : 1;
            for (int y = 0; y < high.height / step; y++) for (int x = 0; x < high.width / step; x++) {
                const bool border = y < top / step || y >= (top + seen.height) / step;
                if (sample(b.get(), p, x, y) != (border ? wanted[p] : sample(a.get(), p, x, y))) throw Failure("a colored border is not as it should be");
                if (!border && sample(c.get(), p, x, y) != sample(a.get(), p, x, y)) throw Failure("a blurred border changes the picture");
                if (border && !p && x) rough = std::max<double>(rough, std::abs(sample(c.get(), 0, x, y) - sample(c.get(), 0, x - 1, y)));
            }
        }
        if (rough > 12 * unit) throw Failure("a blurred border is not smooth: a step of " + std::to_string(rough));
    }

    // Deinterlaced frames are those of FFmpeg's filter that sees the whole video, wherever the user comes from.
    if (plain && !s->rotation() && s->frameCount() > 24) {
        std::vector<FramePtr> frames;
        for (int n = 0; n < 12; n++) {
            FramePtr f = make({}, seen, n), own = newFrame();
            check(av_frame_ref(own.get(), f.get()), "Frame");
            own->flags = decoder.get(n)->flags & (AV_FRAME_FLAG_INTERLACED | AV_FRAME_FLAG_TOP_FIELD_FIRST), own->pts = n;
            own->colorspace = AVCOL_SPC_UNSPECIFIED, own->color_range = AVCOL_RANGE_UNSPECIFIED;
            frames.push_back(std::move(own));
        }
        const auto wanted = filtered("bwdif=mode=send_frame:parity=auto:deint=all", frames, {1, 25});
        Effects e;
        e.deinterlaced = true;
        Stage stage(*s, decoder, e, seen, colors);
        for (const int n : {0, 1, 2, 7, 6, 10, 3})
            if (hashOf(stage.get(n).get()) != hashOf(wanted.at(n).get())) throw Failure("frame " + std::to_string(n) + " is deinterlaced in another way than by FFmpeg");
        const int last = s->frameCount() - 1;
        const uint64_t end = hashOf(stage.get(last).get());
        stage.get(last - 1);
        if (hashOf(stage.get(last).get()) != end) throw Failure("the last frame is deinterlaced in two ways");
    }
}

/** At a rate of its own, an export has the frames that FFmpeg's fps filter chooses. */
void testRates(const std::shared_ptr<Source>& s, const std::string& tmp) {
    const int n = s->frameCount();
    const std::vector<Segment> segments = {{s, 3, n / 2}, {s, 0, 9}, {s, n / 2 + 3, n - 1}};
    for (const AVRational rate : {AVRational{10, 1}, {24000, 1001}, {60, 1}}) {
        std::vector<int64_t> starts;
        const AVRational base = s->video()->time_base;
        int64_t clock = 0;
        for (auto& part : segments)
            for (int k = part.first; k <= part.last; k++) starts.push_back(clock), clock += s->frameEnd(k) - s->frame(k).pts;
        // Tiny pictures that hold their number.
        std::vector<FramePtr> small;
        for (size_t i = 0; i < starts.size(); i++) {
            FramePtr f = newFrame();
            f->format = AV_PIX_FMT_GRAY16, f->width = f->height = 16;
            check(av_frame_get_buffer(f.get(), 0), "Frame");
            *reinterpret_cast<uint16_t*>(f->data[0]) = uint16_t(i);
            f->pts = starts[i];
            f->duration = (i + 1 < starts.size() ? starts[i + 1] : clock) - starts[i];
            small.push_back(std::move(f));
        }
        std::vector<int> wanted, got;
        const auto chosen = filtered("fps=" + std::to_string(rate.num) + "/" + std::to_string(rate.den) + ":start_time=0", small, base);
        for (auto& f : chosen) wanted.push_back(*reinterpret_cast<const uint16_t*>(f->data[0]));
        std::vector<int64_t> times;
        std::map<uint64_t, std::vector<int>> known;
        VideoEncoding how;
        how.encoder = Encoder::X264, how.effort = 0, how.rate = rate, how.size = {64, 48};
        std::vector<uint64_t> pictures;
        how.watch = [&](const AVFrame* f) { pictures.push_back(hashOf(f)), times.push_back(f->pts); };
        const int out = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
        reencodeSegments(*s, segments, {}, 0, Container::Mp4, out, nullptr, {}, {}, how);
        const auto r = std::make_shared<Source>(out, nullptr);
        close(out);
        Colors colors = Colors::of(*s);
        colors.deep = false;
        FrameDecoder decoder(*s);
        std::vector<uint64_t> all;
        for (auto& part : segments) {
            Stage stage(*s, decoder, {}, how.size, colors);
            for (int k = part.first; k <= part.last; k++) all.push_back(hashOf(stage.get(k).get()));
        }
        const std::string what = std::to_string(rate.num) + "/" + std::to_string(rate.den) + ": ";
        // FFmpeg may count the time after the last frame in another way.
        if (std::abs(int(wanted.size()) - int(pictures.size())) > 1) throw Failure(what + std::to_string(pictures.size()) + " frames instead of " + std::to_string(wanted.size()));
        for (size_t k = 0; k < std::min(wanted.size(), pictures.size()); k++) {
            if (times[k] != int64_t(k)) throw Failure(what + "a wrong time");
            if (pictures[k] != all[wanted[k]]) throw Failure(what + "new frame " + std::to_string(k) + " is not frame " + std::to_string(wanted[k]) + " of the edit");
        }
        if (r->frameCount() != int(pictures.size())) throw Failure(what + "the file has " + std::to_string(r->frameCount()) + " frames");
        const double length = double(r->frameEnd(r->frameCount() - 1) - r->frame(0).pts) * av_q2d(r->video()->time_base), wants = double(clock) * av_q2d(base);
        if (std::abs(length - wants) > 0.6 / av_q2d(rate)) throw Failure(what + "it takes " + std::to_string(length) + " s instead of " + std::to_string(wants));
    }
    remove(tmp.c_str());
}

/** An HDR video becomes a normal one: the still pictures are what the export holds, and the file says nothing of HDR any more. */
void testSdr(const std::shared_ptr<Source>& s, const std::string& folder, const std::string& tmp) {
    const auto normal = load(folder + "h264_bf.mp4");
    const int n = s->frameCount();
    Effects turned;
    turned.turn = 180;
    for (const bool mixed : {false, true}) {
        const std::vector<Segment> segments = mixed ? std::vector<Segment>{{normal, 0, 9}, {s, 5, 14, turned}} : std::vector<Segment>{{s, 0, 9}, {s, n - 10, n - 1, turned}};
        const Source& main = mixed ? *normal : *s;
        std::vector<uint64_t> got, wanted;
        VideoEncoding how;
        how.encoder = Encoder::X264, how.effort = 0, how.size = {640, 360}, how.sdr = !mixed;
        how.watch = [&](const AVFrame* f) { got.push_back(hashOf(f)); };
        const int out = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
        reencodeSegments(main, segments, {}, 0, Container::Mp4, out, nullptr, {}, {}, how);
        const auto r = std::make_shared<Source>(out, nullptr);
        close(out);
        const Colors colors = Colors::of(main).converted(mixed ? Colors::Convert::No : Colors::Convert::Video);
        for (auto& part : segments) {
            FrameDecoder decoder(*part.source);
            Stage stage(*part.source, decoder, part.effects, how.size, colors);
            for (int k = part.first; k <= part.last; k++) wanted.push_back(hashOf(stage.get(k).get()));
        }
        const std::string what = mixed ? "an HDR part in a normal video: " : "HDR to normal: ";
        if (got != wanted) throw Failure(what + "the export has other frames than the still pictures");
        const AVFrame* first = r->firstFrame();
        if (r->bitDepth() != 8 || first->format != AV_PIX_FMT_YUV420P) throw Failure(what + "not 8 bits");
        if (!mixed && (first->color_trc != AVCOL_TRC_BT709 || first->color_primaries != AVCOL_PRI_BT709 || first->colorspace != AVCOL_SPC_BT709 || first->color_range != AVCOL_RANGE_MPEG))
            throw Failure(what + "the file says something else than BT.709");
        const AVCodecParameters* par = r->videoParams();
        static constexpr AVPacketSideDataType OF_FILE[] = {AV_PKT_DATA_MASTERING_DISPLAY_METADATA, AV_PKT_DATA_CONTENT_LIGHT_LEVEL, AV_PKT_DATA_DOVI_CONF};
        for (const auto type : OF_FILE)
            if (av_packet_side_data_get(par->coded_side_data, par->nb_coded_side_data, type)) throw Failure(what + "the file still says how bright its HDR is");
        static constexpr AVFrameSideDataType OF_FRAMES[] = {AV_FRAME_DATA_MASTERING_DISPLAY_METADATA, AV_FRAME_DATA_CONTENT_LIGHT_LEVEL, AV_FRAME_DATA_DYNAMIC_HDR_PLUS};
        for (const auto type : OF_FRAMES)
            if (av_frame_get_side_data(first, type)) throw Failure(what + "the frames still say how bright their HDR is");
    }
    remove(tmp.c_str());
}

/** Black borders of a known size are found again. */
void testBorders(const std::shared_ptr<Source>& s, const std::string& tmp) {
    const Size seen = seenSize(*s);
    if (const auto none = findBorders(*s, 0, s->frameCount() - 1, {}, nullptr); none.width && none.width < seen.width - 4 && none.height < seen.height - 4) throw Failure("borders where there are none");
    VideoEncoding how;
    how.encoder = Encoder::X264, how.effort = 0, how.quality = 1;
    for (const Size size : {Size{seen.width, seen.height / 2 * 2 + 176}, {seen.width / 2 * 2 + 200, seen.height}}) {
        how.size = size;
        const int out = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
        reencodeSegments(*s, {{s, 0, s->frameCount() - 1}}, {}, 0, Container::Mp4, out, nullptr, {}, {}, how);
        const auto r = std::make_shared<Source>(out, nullptr);
        close(out);
        const Effects::Crop wanted{(size.width - seen.width) / 4 * 2, (size.height - seen.height) / 4 * 2, seen.width, seen.height};
        for (const int turn : {0, 90}) {
            Effects e;
            e.turn = turn;
            const auto c = findBorders(*r, 0, r->frameCount() - 1, e, nullptr);
            const auto w = turn ? Effects::Crop{size.height - wanted.top - wanted.height, wanted.left, wanted.height, wanted.width} : wanted;
            if (std::abs(c.left - w.left) > 2 || std::abs(c.top - w.top) > 2 || std::abs(c.left + c.width - w.left - w.width) > 2 || std::abs(c.top + c.height - w.top - w.height) > 2)
                throw Failure("borders found at " + std::to_string(c.left) + "," + std::to_string(c.top) + " " + std::to_string(c.width) + "x" + std::to_string(c.height) +
                              " instead of " + std::to_string(w.left) + "," + std::to_string(w.top) + " " + std::to_string(w.width) + "x" + std::to_string(w.height));
        }
    }
    remove(tmp.c_str());
}

void test(const std::string& path, std::string& note) {
    const auto s = load(path);
    const Colors colors = Colors::of(*s);
    const int n = s->frameCount(), middle = n / 2;
    const Size seen = seenSize(*s);
    const bool deep = colors.deep;
    FrameDecoder decoder(*s);
    const auto make = [&](const Effects& e, Size size, int frame) { return Stage(*s, decoder, e, size, colors).get(frame); };

    // Without effects, nothing changes but what an output needs.
    const FramePtr base = make({}, seen, middle);
    const AVFrame* own = decoder.get(middle);
    const bool square = av_cmp_q(pixelAspect(*s), {1, 1}) == 0;
    const AVPixFmtDescriptor* layout = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(own->format));
    const bool halved = layout->log2_chroma_w == 1 && layout->log2_chroma_h == 1;
    const bool same = square && !s->rotation() && (own->format == AV_PIX_FMT_YUV420P || own->format == AV_PIX_FMT_YUV420P10 || own->format == AV_PIX_FMT_YUVJ420P);
    if (same) expect(compare(base.get(), 0, [&](int p, int x, int y) { return sample(own, p, x, y); }), "a frame without effects");
    if (base->width != seen.width || base->height != seen.height) throw Failure("the size is not that of the video");
    if (square && !s->rotation()) expect(readBarcode(base.get()) == readBarcode(own) ? "" : "no", "the same number in the picture");

    // Turning and changing sides only move samples.
    const auto at = [&](const AVFrame* f, int p, int x, int y) { return sample(f, p, x, y); };
    const auto exact = [&](const AVFrame* f, int most, const auto& expected, const std::string& what) {
        if (halved || !square) return expect(compare(f, most, expected), what);
        // Colors with more detail keep all of it until the end, so they get less of it in another way than in the base.
        expect(compare(f, most, [&](int p, int x, int y) { return p ? at(f, p, x, y) : expected(p, x, y); }), what);
        double sum = 0;
        for (int p : {1, 2}) for (int y = 0; y < f->height / 2; y++) for (int x = 0; x < f->width / 2; x++) sum += std::abs(at(f, p, x, y) - expected(p, x, y));
        if (const double mean = sum / (f->width * f->height / 2) / (deep ? 4 : 1); mean > 1) throw Failure(what + ": the colors differ by " + std::to_string(mean) + " levels on average");
    };
    for (int turn = 0; turn < 360; turn += 90)
        for (int sides = 0; sides < 4; sides++) {
            Effects e;
            e.turn = turn, e.mirrored = sides & 1, e.flipped = sides & 2;
            const Size size = turn % 180 ? Size{seen.height, seen.width} : seen;
            const FramePtr f = make(e, size, middle);
            const std::string what = "turned by " + std::to_string(turn) + (e.mirrored ? ", mirrored" : "") + (e.flipped ? ", flipped" : "");
            const auto moved = [&](int p, int x, int y) {
                if (e.mirrored) x = widthOf(f.get(), p) - 1 - x;
                if (e.flipped) y = heightOf(f.get(), p) - 1 - y;
                const int w = widthOf(base.get(), p), h = heightOf(base.get(), p);
                return turn == 90 ? at(base.get(), p, y, h - 1 - x) : turn == 180 ? at(base.get(), p, w - 1 - x, h - 1 - y) : turn == 270 ? at(base.get(), p, w - 1 - y, x) : at(base.get(), p, x, y);
            };
            // A picture whose size changes is calculated from the turned one, so its samples may be rounded in another way.
            exact(f.get(), square ? 0 : deep ? 40 : 10, moved, what);
        }

    // A part of the picture keeps its samples, in an output of its size and in a larger one, which gets black borders.
    Effects cut;
    cut.crop = {seen.width / 8 * 2, seen.height / 10 * 2, seen.width / 4 * 2, seen.height / 6 * 2};
    const auto& c = cut.crop;
    if (square) {
        const FramePtr f = make(cut, {c.width, c.height}, middle);
        exact(f.get(), 0, [&](int p, int x, int y) { return at(base.get(), p, x + (p ? c.left / 2 : c.left), y + (p ? c.top / 2 : c.top)); }, "cropped");
        const FramePtr large = make(cut, {c.width, c.height + 64}, middle);
        const auto black = colors.samplesOf(0);
        exact(large.get(), 0, [&](int p, int x, int y) {
            y -= p ? 16 : 32;
            return y < 0 || y >= heightOf(f.get(), p) ? black[p] : at(f.get(), p, x, y);
        }, "with borders");
        cut.fill = Effects::Fill::Cut;
        const FramePtr less = make(cut, {c.width, c.height - 8}, middle);
        exact(less.get(), 0, [&](int p, int x, int y) { return at(f.get(), p, x, y + (p ? 2 : 4)); }, "with its edges cut off");
        cut.fill = Effects::Fill::Borders;
    }

    // Another size looks as if FFmpeg had made it.
    {
        const Size half{seen.width / 4 * 2, seen.height / 4 * 2};
        const FramePtr f = make({}, half, middle);
        const SwsPtr sws = openScaler(base.get(), half.width, half.height, static_cast<AVPixelFormat>(base->format), SWS_BICUBIC | SWS_ACCURATE_RND, colors.matrix, colors.fullRange);
        FramePtr other = newFrame();
        other->format = base->format, other->width = half.width, other->height = half.height;
        check(av_frame_get_buffer(other.get(), 0), "Frame");
        check(sws_scale(sws.get(), base->data, base->linesize, 0, base->height, other->data, other->linesize), "Scaling");
        double sum = 0;
        for (int y = 0; y < half.height; y++) for (int x = 0; x < half.width; x++) sum += std::abs(at(f.get(), 0, x, y) - at(other.get(), 0, x, y));
        const double mean = sum / (half.width * half.height) / (deep ? 4 : 1);
        if (square && mean > 0.6) throw Failure("half the size differs from FFmpeg's by " + std::to_string(mean) + " levels on average");
    }

    // A fade blends each sample with the color, by the time of the frame in the video.
    const auto timeOf = [&](int frame) { return av_rescale_q(s->frame(frame).pts - s->frame(0).pts, s->video()->time_base, {1, 1000000}); };
    {
        Effects e;
        e.fadeIn = {timeOf(middle - 4), timeOf(middle + 4), 0}, e.fadeOut = {timeOf(middle + 10), timeOf(middle + 20), 0xFFFFFF};
        Stage stage(*s, decoder, e, seen, colors);
        const auto black = colors.samplesOf(0), white = colors.samplesOf(0xFFFFFF);
        const auto level = [&](int frame, const std::array<int, 3>& color, double share) {
            const FramePtr f = stage.get(frame), plain = make({}, seen, frame);
            expect(compare(f.get(), share == 0 || share == 1 ? 0 : 1, [&](int p, int x, int y) { return int(std::lround(color[p] + (at(plain.get(), p, x, y) - color[p]) * share)); }),
                   "faded to " + std::to_string(share));
        };
        level(middle - 5, black, 0), level(middle - 4, black, 0), level(middle + 4, black, 1), level(middle + 7, black, 1);
        level(middle, black, double(timeOf(middle) - e.fadeIn.from) / double(e.fadeIn.to - e.fadeIn.from));
        level(middle + 20, white, 0), level(middle + 22, white, 0);
        level(middle + 13, white, 1 - double(timeOf(middle + 13) - e.fadeOut.from) / double(e.fadeOut.to - e.fadeOut.from));
        // Stepping back shows the same again.
        const uint64_t before = hashOf(stage.get(middle + 1).get());
        stage.get(middle + 15), stage.get(middle - 7);
        if (hashOf(stage.get(middle + 1).get()) != before) throw Failure("another picture after stepping back");
    }

    // An export holds the still pictures, whoever decodes.
    Effects one, two;
    one.turn = 90, one.crop = {16, 32, 200, 180}, one.fadeIn = {timeOf(5), timeOf(12), 0};
    two.mirrored = true, two.fill = Effects::Fill::Cut, two.fadeOut = {timeOf(n - 8), timeOf(n - 1), 0};
    const std::vector<Segment> segments = {{s, 4, 14, one}, {s, middle, middle + 5}, {s, n - 10, n - 1, two}};
    const std::string tmp = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/fx_" + path.substr(path.rfind('/') + 1) + ".mkv";
    for (const bool phones : {false, true}) {
        if (phones && !strstr("h264 hevc vp9 av1 mpeg4 mpeg2video", avcodec_get_name(s->videoParams()->codec_id))) continue;
        std::vector<uint64_t> got;
        bool tenBit = false;
        VideoEncoding how;
        how.encoder = deep ? Encoder::X265 : Encoder::X264, how.effort = 0, how.quality = 0, how.size = {360, 320}, how.phoneDecoder = phones;
        how.watch = [&](const AVFrame* f) { tenBit = f->format == AV_PIX_FMT_YUV420P10, got.push_back(hashOf(f)); };
        const int out = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
        try {
            reencodeSegments(*s, segments, {}, 0, Container::Mkv, out, nullptr, {}, {}, how);
        } catch (const PhoneDecoderError& e) {
            close(out);
            note += std::string(" (phone's decoder: ") + e.what() + ")";
            continue;
        }
        const auto r = std::make_shared<Source>(out, nullptr);
        close(out);
        Colors c2 = colors;
        c2.deep = tenBit;
        std::vector<uint64_t> wanted;
        for (auto& part : segments) {
            Stage stage(*s, decoder, part.effects, how.size, c2);
            for (int k = part.last; k >= part.first; k--) wanted.insert(wanted.end() - (part.last - k), hashOf(stage.get(k).get()));
        }
        if (got != wanted) throw Failure(std::string("the export has other frames than the still pictures") + (phones ? ", with the phone's decoder" : ""));
        if (tenBit != deep) throw Failure("the export does not have the depth of the video");
        if (r->frameCount() != int(wanted.size())) throw Failure("the export has " + std::to_string(r->frameCount()) + " frames");
        const AVCodecParameters* par = r->videoParams();
        if (par->width != 360 || par->height != 320 || r->rotation() || av_cmp_q(pixelAspect(*r), {1, 1})) throw Failure("the export has another size or shape");
        if (matrixOf(r->firstFrame()) != colors.matrix || isFullRange(r->firstFrame()) != colors.fullRange) throw Failure("the export says something else about its colors");
    }
    remove(tmp.c_str());
}

}  // namespace

int main(int argc, char** argv) {
    av_log_set_level(getenv("VERBOSE") ? AV_LOG_WARNING : AV_LOG_FATAL);
    bool ok = true;
    for (int i = 1; i < argc; i++) {
        const std::string path = argv[i], name = path.substr(path.rfind('/') + 1);
        std::string note, why;
        try {
            test(path, note);
            const std::string tmp = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/fy_" + name + ".mp4";
            const auto s = load(path);
            testMore(s);
            testRates(s, tmp);
            if (isHdr(s->firstFrame()->color_trc)) testSdr(s, path.substr(0, path.rfind('/') + 1), tmp);
            // Its colors reach every side of the picture, and one clip of each depth is enough.
            if (name == "h264_bf.mp4" || name == "hevc_10.mp4") testBorders(s, tmp);
        } catch (const std::exception& e) {
            why = e.what();
        }
        if (why.empty()) printf("ok   %s%s\n", name.c_str(), note.c_str());
        else printf("FAIL %s: %s%s\n", name.c_str(), why.c_str(), note.c_str()), ok = false;
        fflush(stdout);
    }
    return !ok;
}
