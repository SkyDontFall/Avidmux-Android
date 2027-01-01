// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of the finished frames of segments with effects: which samples they have, that stepping about does not
// matter, and that an export holds what the still picture shows.
// effects_test <clip>...
#include <map>

#include <fstream>

#include "borders.h"
#include "grab.h"
#include "helpers.h"
#include "images.h"
#include "layers.h"
#include "looks.h"
#include "reencode.h"
#include "stage.h"
#include "text.h"

extern "C" {
#include <ass/ass.h>
#include <libavutil/csp.h>
#include <libavutil/mastering_display_metadata.h>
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

/** A picture of an HDR video with an effect says the same of its colors as one without, and so does a normal video in an HDR edit. */
void testHdrPicture(const std::shared_ptr<Source>& s, const std::string& folder) {
    const auto normal = load(folder + "h264_bf.mp4");
    FrameDecoder decoder(*s), other(*normal);
    const Colors colors = Colors::of(*s);
    Effects mirrored;
    mirrored.mirrored = true;
    // The clips have no mastering data. The stage gets this frame from the store of the decoder.
    auto* own = const_cast<AVFrame*>(decoder.get(5));
    if (!av_frame_get_side_data(own, AV_FRAME_DATA_MASTERING_DISPLAY_METADATA)) {
        auto* m = av_mastering_display_metadata_create_side_data(own);
        m->has_primaries = m->has_luminance = 1;
        for (auto& p : m->display_primaries) p[0] = p[1] = {1, 3};
        m->white_point[0] = m->white_point[1] = {1, 3}, m->min_luminance = {1, 100}, m->max_luminance = {1000, 1};
    }
    const auto chunks = [](const AVFrame* f) {
        const PacketPtr png = encodePng(f, 0, {1, 1});
        const std::string bytes(reinterpret_cast<const char*>(png->data), size_t(png->size));
        std::string found;
        for (const char* type : {"cICP", "cHRM", "cLLI", "mDCV"})
            if (const size_t at = bytes.find(type); at != std::string::npos) found += bytes.substr(at, type == std::string("cICP") ? 8 : 20);
        return found;
    };
    const std::string plain = chunks(own);
    if (plain.find("cICP\x09") == std::string::npos) throw Failure("the clip has other colors");
    if (chunks(Stage(*s, decoder, mirrored, seenSize(*s), colors).get(5).get()) != plain) throw Failure("the picture of an HDR video with an effect says something else of its colors");
    const FramePtr f = Stage(*normal, other, mirrored, seenSize(*s), colors).get(5);
    if (f->color_primaries != own->color_primaries) throw Failure("a normal video in an HDR edit has other color primaries");
    if (av_frame_get_side_data(f.get(), AV_FRAME_DATA_CONTENT_LIGHT_LEVEL)) throw Failure("a normal video says how bright its HDR is");
    if (Colors::of(*s).converted(Colors::Convert::Video).primaries != AVCOL_PRI_BT709) throw Failure("converted colors keep the primaries of HDR");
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

/** A picture of 64 × 48 for the tests: red on the left, half transparent blue on the right, and nothing in the lowest rows. */
std::string g_picture;

void writePicture(const std::string& path) {
    FramePtr f = newFrame();
    f->format = AV_PIX_FMT_RGBA, f->width = 64, f->height = 48;
    check(av_frame_get_buffer(f.get(), 0), "Frame");
    for (int y = 0; y < 48; y++)
        for (int x = 0; x < 64; x++) {
            uint8_t* p = f->data[0] + y * f->linesize[0] + 4 * x;
            const bool right = x >= 32;
            p[0] = right ? 0 : 255, p[1] = uint8_t(4 * y), p[2] = right ? 255 : 0, p[3] = y >= 40 ? 0 : right ? 128 : 255;
        }
    const AVCodec* codec = avcodec_find_encoder(AV_CODEC_ID_PNG);
    CodecPtr c(avcodec_alloc_context3(codec));
    c->width = 64, c->height = 48, c->pix_fmt = AV_PIX_FMT_RGBA, c->time_base = {1, 25};
    check(avcodec_open2(c.get(), codec, nullptr), "PNG");
    check(avcodec_send_frame(c.get(), f.get()), "PNG");
    PacketPtr p = newPacket();
    check(avcodec_receive_packet(c.get(), p.get()), "PNG");
    std::ofstream(path, std::ios::binary).write(reinterpret_cast<const char*>(p->data), p->size);
}

/** From samples to RGB and back, as an output with these colors means them. */
struct Meaning {
    double kr, kb;
    bool full;
    int unit, most;
    explicit Meaning(const Colors& c) {
        const AVLumaCoefficients* k = av_csp_luma_coeffs_from_avcsp(c.matrix);
        kr = av_q2d(k->cr), kb = av_q2d(k->cb), full = c.fullRange, unit = c.deep ? 4 : 1, most = c.deep ? 1023 : 255;
    }
    void rgb(int Y, int U, int V, double c[3]) const {
        const double y = full ? double(Y) / most : (double(Y) / unit - 16) / 219, u = full ? double(U - 128 * unit) / most : (double(U) / unit - 128) / 224,
                     v = full ? double(V - 128 * unit) / most : (double(V) / unit - 128) / 224;
        c[0] = y + 2 * (1 - kr) * v, c[2] = y + 2 * (1 - kb) * u, c[1] = (y - kr * c[0] - kb * c[2]) / (1 - kr - kb);
        for (int i = 0; i < 3; i++) c[i] = std::clamp(c[i], 0., 1.);
    }
    std::array<double, 3> yuv(const double c[3]) const {
        const double y = kr * c[0] + (1 - kr - kb) * c[1] + kb * c[2], u = (c[2] - y) / (2 * (1 - kb)), v = (c[0] - y) / (2 * (1 - kr));
        if (full) return {y * most, u * most + 128 * unit, v * most + 128 * unit};
        return {(16 + 219 * y) * unit, (128 + 224 * u) * unit, (128 + 224 * v) * unit};
    }
};

/** Whether f is base with each sample changed as change(rgb) says, give or take most levels; brightness with the colors of its pair. */
template <class Change>
std::string compareColors(const AVFrame* f, const AVFrame* base, const Meaning& m, double most, Change change) {
    double worst = 0, sum = 0;
    int count = 0;
    for (int y = 0; y < f->height; y++)
        for (int x = 0; x < f->width; x++) {
            double c[3];
            m.rgb(sample(base, 0, x, y), sample(base, 1, x / 2, y / 2), sample(base, 2, x / 2, y / 2), c);
            change(c);
            const double off = std::abs(sample(f, 0, x, y) - std::clamp(m.yuv(c)[0], 0., double(m.most))) / m.unit;
            worst = std::max(worst, off), sum += off, count++;
            if (x % 2 || y % 2) continue;
            int luma = 0;
            for (int j = 0; j < 2; j++) for (int i = 0; i < 2; i++) luma += sample(base, 0, x + i, y + j);
            m.rgb((luma + 2) / 4, sample(base, 1, x / 2, y / 2), sample(base, 2, x / 2, y / 2), c);
            change(c);
            const auto w = m.yuv(c);
            for (int p : {1, 2}) {
                const double o = std::abs(sample(f, p, x / 2, y / 2) - std::clamp(w[p], 0., double(m.most))) / m.unit;
                worst = std::max(worst, o), sum += o, count++;
            }
        }
    if (worst > most || sum / count > 0.3) return "wrong by " + std::to_string(worst) + " levels, " + std::to_string(sum / count) + " on average";
    return "";
}

/** The box blur of the engine, written plainly: three times across and down, each within the box. */
template <typename T>
void plainBlur(std::vector<int>& v, int w, int h, int reach) {
    std::vector<int> line;
    const auto pass = [&](int count, auto at) {
        line.resize(count);
        for (int i = 0; i < count; i++) line[i] = at(i);
        const int all = 2 * reach + 1;
        for (int i = 0; i < count; i++) {
            int sum = 0;
            for (int k = i - reach; k <= i + reach; k++) sum += line[std::clamp(k, 0, count - 1)];
            at(i) = (sum + all / 2) / all;
        }
    };
    for (int time = 0; time < 3; time++) {
        for (int y = 0; y < h; y++) pass(w, [&](int i) -> int& { return v[size_t(y) * w + i]; });
        for (int x = 0; x < w; x++) pass(h, [&](int i) -> int& { return v[size_t(i) * w + x]; });
    }
}

/** Part F: colors, a LUT, sharpen, denoise, hidden areas, pictures and drawings, each against a calculated picture. */
void testLooks(const std::shared_ptr<Source>& s, const std::string& tmp) {
    const Colors colors = Colors::of(*s);
    const int n = s->frameCount(), middle = n / 2, unit = colors.deep ? 4 : 1;
    const Size seen = seenSize(*s);
    FrameDecoder decoder(*s);
    const auto make = [&](const Effects& e, Size size, int frame) { return Stage(*s, decoder, e, size, colors).get(frame); };
    const FramePtr base = make({}, seen, middle);
    const AVPixFmtDescriptor* layout = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(decoder.get(middle)->format));
    const bool plain = av_cmp_q(pixelAspect(*s), {1, 1}) == 0 && layout->log2_chroma_w == 1 && layout->log2_chroma_h == 1;
    const Meaning meaning(colors);
    const auto at = [](const AVFrame* f, int p, int x, int y) { return sample(f, p, x, y); };
    const auto timeOf = [&](int frame) { return av_rescale_q(s->frame(frame).pts - s->frame(0).pts, s->video()->time_base, {1, 1000000}); };

    // Colors: each one as the formula says.
    Effects look;
    look.look = {20, 30, -40, 50};
    const FramePtr colored = make(look, seen, middle);
    if (plain) {
        const double kr = meaning.kr, kb = meaning.kb;
        expect(compareColors(colored.get(), base.get(), meaning, 3, [&](double c[3]) {
            c[0] += 0.05, c[2] -= 0.05;
            for (int i = 0; i < 3; i++) c[i] = (c[i] + 0.1 - 0.5) * std::pow(4., 0.3) + 0.5;
            const double y = kr * c[0] + (1 - kr - kb) * c[1] + kb * c[2];
            for (int i = 0; i < 3; i++) c[i] = std::clamp(y + (c[i] - y) * 0.6, 0., 1.);
        }), "colors");
    }
    if (colored->format != base->format) throw Failure("colors change the depth");

    // A LUT whose colors are calculated: tetrahedral between its points keeps what is straight.
    const std::string cube = tmp + ".cube";
    {
        std::ofstream out(cube);
        out << "# made by effects_test\nTITLE \"swap\"\nLUT_3D_SIZE 9\n";
        for (int b = 0; b < 9; b++) for (int g = 0; g < 9; g++) for (int r = 0; r < 9; r++) out << 0.2 + 0.6 * g / 8 << " " << b / 8. << " " << r / 8. << "\n";
    }
    if (plain) {
        Effects lut;
        lut.look.lut = cube;
        expect(compareColors(make(lut, seen, middle).get(), base.get(), meaning, 3, [&](double c[3]) {
            const double r = c[0];
            c[0] = 0.2 + 0.6 * c[1], c[1] = c[2], c[2] = r;
        }), "a LUT");
    }
    // Other files are refused, with the reason.
    for (const auto& [text, reason] : std::vector<std::pair<std::string, std::string>>{
             {"LUT_1D_SIZE 4\n0 0 0\n", "1D"}, {"LUT_3D_SIZE 66\n", "65"}, {"LUT_3D_SIZE 2\n0 0 0\n1 1 1\n", "should have 8"}, {"0 0 0\n", "no LUT_3D_SIZE"}, {"LUT_3D_SIZE 2\n0 0 x\n", "cannot be read"}}) {
        std::ofstream(cube) << text;
        std::string said;
        try {
            Cube::read(cube);
        } catch (const Error& e) {
            said = e.what();
        }
        if (said.find(reason) == std::string::npos) throw Failure("a bad LUT gives “" + said + "” instead of a reason with " + reason);
    }
    remove(cube.c_str());

    // Sharpen and denoise are FFmpeg's unsharp and atadenoise, denoise with the four frames before and after, also when stepping back.
    {
        Effects e;
        e.sharpen = 60;
        const FramePtr f = make(e, seen, middle);
        std::vector<FramePtr> one;
        one.push_back(make({}, seen, middle));
        const FramePtr wanted = std::move(filtered("unsharp=lx=5:ly=5:la=1.2:cx=5:cy=5:ca=0", one, {1, 25})[0]);
        expect(compare(f.get(), 0, [&](int p, int x, int y) { return at(wanted.get(), p, x, y); }), "sharpened");
    }
    {
        Effects e;
        e.denoise = 50;
        Stage stage(*s, decoder, e, seen, colors);
        // Only where the output has the layout of the video can FFmpeg's filter on finished frames say what it should be.
        const int radius = int64_t(seen.width) * seen.height > 1920 * 1088 ? 2 : 4;
        for (const int k : {middle, n - 1, 1}) {
            std::vector<FramePtr> around;
            for (int i = k - radius; i <= k + radius; i++) around.push_back(make({}, seen, std::clamp(i, 0, n - 1)));
            const FramePtr wanted = plain ? std::move(filtered("atadenoise=s=" + std::to_string(2 * radius + 1) + ":0a=0.04:0b=0.08:1a=0.04:1b=0.08:2a=0.04:2b=0.08", around, {1, 25})[radius])
                                          : Stage(*s, decoder, e, seen, colors).get(k);
            const std::string what = "denoised frame " + std::to_string(k);
            expect(compare(stage.get(k).get(), 0, [&](int p, int x, int y) { return at(wanted.get(), p, x, y); }), what);
            if (k > 1) {
                stage.get(k - 3), stage.get(k - 2), stage.get(k - 1);
                expect(compare(stage.get(k).get(), 0, [&](int p, int x, int y) { return at(wanted.get(), p, x, y); }), what + ", one after the other");
            }
            if (k + 3 < n) {
                stage.get(k + 3);
                expect(compare(stage.get(k).get(), 0, [&](int p, int x, int y) { return at(wanted.get(), p, x, y); }), what + ", after stepping back");
            }
        }
    }

    // Hidden areas: squares of their mean, filled from the edges, blurred; nothing else changes. They stay on what they hide when it turns.
    if (plain) {
        Effects e;
        e.hidden = {{0.05, 0.1, 0.3, 0.35, Effects::Area::How::Pixelate}, {0.4, 0.3, 0.2, 0.25, Effects::Area::How::Fill}, {0.65, 0.5, 0.3, 0.4, Effects::Area::How::Blur}};
        const FramePtr f = make(e, seen, middle);
        std::vector<std::vector<int>> wanted(3);
        for (int p = 0; p < 3; p++) {
            const int w = widthOf(base.get(), p), h = heightOf(base.get(), p), shift = p ? 1 : 0;
            auto& v = wanted[p];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) v.push_back(at(base.get(), p, x, y));
            const auto box = [&](const Effects::Area& a) {
                Box b = boxOf(a, seen.width, seen.height, 1, 1);
                return Box{b.left >> shift, b.top >> shift, b.right >> shift, b.bottom >> shift};
            };
            const Box sq = box(e.hidden[0]);
            const int side = squareOf(std::min(seen.width, seen.height)) >> shift;
            for (int top = sq.top; top < sq.bottom; top += side)
                for (int left = sq.left; left < sq.right; left += side) {
                    int64_t sum = 0, count = 0;
                    for (int y = top; y < std::min(sq.bottom, top + side); y++) for (int x = left; x < std::min(sq.right, left + side); x++) sum += v[size_t(y) * w + x], count++;
                    for (int y = top; y < std::min(sq.bottom, top + side); y++) for (int x = left; x < std::min(sq.right, left + side); x++) v[size_t(y) * w + x] = int((sum + count / 2) / count);
                }
            const Box fb = box(e.hidden[1]);
            for (int y = fb.top; y < fb.bottom; y++)
                for (int x = fb.left; x < fb.right; x++) {
                    const double l = 1. / (x - fb.left + 1), r = 1. / (fb.right - x), t = 1. / (y - fb.top + 1), b = 1. / (fb.bottom - y);
                    v[size_t(y) * w + x] = int(std::lround((v[size_t(y) * w + fb.left - 1] * l + v[size_t(y) * w + fb.right] * r + v[size_t(fb.top - 1) * w + x] * t + v[size_t(fb.bottom) * w + x] * b) / (l + r + t + b)));
                }
            const Box bb = box(e.hidden[2]);
            std::vector<int> part;
            for (int y = bb.top; y < bb.bottom; y++) for (int x = bb.left; x < bb.right; x++) part.push_back(v[size_t(y) * w + x]);
            plainBlur<int>(part, bb.right - bb.left, bb.bottom - bb.top, std::max(1, reachOf(std::min(seen.width, seen.height)) >> shift));
            for (int y = bb.top; y < bb.bottom; y++) for (int x = bb.left; x < bb.right; x++) v[size_t(y) * w + x] = part[size_t(y - bb.top) * (bb.right - bb.left) + x - bb.left];
        }
        expect(compare(f.get(), 0, [&](int p, int x, int y) { return wanted[p][size_t(y) * widthOf(base.get(), p) + x]; }), "hidden areas");
        // Squares and blur start at another corner then, so a filled area shows where it is.
        Effects one;
        one.hidden = {e.hidden[1]};
        const FramePtr filled = make(one, seen, middle);
        one.turn = 90;
        const FramePtr turned = make(one, {seen.height, seen.width}, middle);
        expect(compare(turned.get(), 1, [&](int p, int x, int y) { return at(filled.get(), p, y, heightOf(filled.get(), p) - 1 - x); }), "hidden areas, turned");
    }

    // A picture on top: in its place, with its transparency and half opacity, only between its times.
    if (plain && seen.width >= 128 && seen.height >= 96) {
        Effects e;
        Effects::Picture pic;
        pic.file = g_picture, pic.left = 16. / seen.width, pic.top = 24. / seen.height, pic.width = 64. / seen.width, pic.opacity = 50;
        pic.span = {timeOf(middle), timeOf(middle + 2)};
        e.pictures = {pic};
        Stage stage(*s, decoder, e, seen, colors);
        const FramePtr rgba = readPicture(g_picture);
        const auto put = [&](int p, int x, int y) {
            const int under = at(base.get(), p, x, y);
            const int scale = p ? 2 : 1, px = x * scale - 16, py = y * scale - 24;
            if (px < 0 || py < 0 || px >= 64 || py >= 48) return under;
            int color = 0, cover = 0;
            double sum = 0, weights = 0;
            for (int j = 0; j < scale; j++)
                for (int i = 0; i < scale; i++) {
                    const uint8_t* c = rgba->data[0] + (py + j) * rgba->linesize[0] + 4 * (px + i);
                    const auto l = colors.levelsOf(c[0] / 255., c[1] / 255., c[2] / 255.);
                    const int k = int(std::lround(c[3] / 255. * 0.5 * Layer::COVERED));
                    cover += k, sum += l[p] * c[3], weights += c[3];
                    if (!p) color = std::clamp(int(std::lround(l[0])), 0, colors.deep ? 1023 : 255);
                }
            if (p) {
                if (weights == 0) return under;
                color = std::clamp(int(std::lround(sum / weights)), 0, colors.deep ? 1023 : 255), cover = (cover + 2) / 4;
            }
            return cover ? under + (((color - under) * cover + Layer::COVERED / 2) >> Layer::BITS) : under;
        };
        expect(compare(stage.get(middle).get(), 0, put), "a picture on top");
        expect(compare(stage.get(middle - 1).get(), 0, [&](int p, int x, int y) { return at(make({}, seen, middle - 1).get(), p, x, y); }), "a picture before its time");
    }

    // A line: each pixel covered as far as its middle is from the line, in the color of the drawing.
    if (plain) {
        Effects e;
        Effects::Drawing d;
        d.kind = Effects::Drawing::Kind::Line, d.color = 0xFFFFFF, d.thickness = 20, d.points = {{0.2, 0.5}, {0.8, 0.5}};
        e.drawings = {d};
        const FramePtr f = make(e, seen, middle);
        const double thick = std::max(1., 20. * std::min(seen.width, seen.height) / 1000), y0 = 0.5 * seen.height, x0 = 0.2 * seen.width, x1 = 0.8 * seen.width;
        const auto white = colors.samplesOf(0xFFFFFF);
        const auto coverAt = [&](int x, int y) {
            const double px = x + 0.5, py = y + 0.5, cx = std::clamp(px, x0, x1);
            return Layer::coverOf(std::hypot(px - cx, py - y0), thick);
        };
        expect(compare(f.get(), 0, [&](int p, int x, int y) {
            const int under = at(base.get(), p, x, y);
            int cover = coverAt(x, y);
            if (p) cover = (coverAt(2 * x, 2 * y) + coverAt(2 * x + 1, 2 * y) + coverAt(2 * x, 2 * y + 1) + coverAt(2 * x + 1, 2 * y + 1) + 2) / 4;
            return cover ? under + (((white[p] - under) * cover + Layer::COVERED / 2) >> Layer::BITS) : under;
        }), "a line");
        // The other kinds draw something where they should.
        for (const auto kind : {Effects::Drawing::Kind::Arrow, Effects::Drawing::Kind::Box, Effects::Drawing::Kind::Oval, Effects::Drawing::Kind::Free}) {
            d.kind = kind, d.points = {{0.3, 0.3}, {0.7, 0.7}};
            if (kind == Effects::Drawing::Kind::Free) d.points.emplace_back(0.3, 0.7);
            e.drawings = {d};
            const FramePtr g = make(e, seen, middle);
            const int x = kind == Effects::Drawing::Kind::Oval ? seen.width / 2 : int(0.7 * seen.width), y = kind == Effects::Drawing::Kind::Oval ? int(0.3 * seen.height) : int(0.7 * seen.height);
            if (at(g.get(), 0, x, y) != white[0]) throw Failure("drawing kind " + std::to_string(int(kind)) + " is not where it should be");
            if (at(g.get(), 0, seen.width / 10, seen.height / 10) != at(base.get(), 0, seen.width / 10, seen.height / 10)) throw Failure("a drawing is where it should not be");
        }
    }

    // 10 bits stay 10 bits through all of them.
    if (colors.deep) {
        Effects all;
        all.look = look.look, all.sharpen = 30, all.denoise = 30, all.hidden = {{0.1, 0.1, 0.2, 0.2}};
        const FramePtr f = make(all, seen, middle);
        int fine = 0;
        for (int y = 0; y < f->height; y += 2) for (int x = 0; x < f->width; x += 2) fine += at(f.get(), 0, x, y) % 4 != 0;
        if (f->format != AV_PIX_FMT_YUV420P10 || fine < f->width * f->height / 4 / 4) throw Failure("the effects of part F lose the 10 bits");
    }
}

/** Where the samples of the luma differ, as left, top, right and bottom; all -1 if nowhere. */
std::array<int, 4> changed(const AVFrame* a, const AVFrame* b) {
    std::array<int, 4> box{-1, -1, -1, -1};
    for (int y = 0; y < a->height; y++)
        for (int x = 0; x < a->width; x++)
            if (sample(a, 0, x, y) != sample(b, 0, x, y)) {
                if (box[0] < 0) box = {x, y, x, y};
                box = {std::min(box[0], x), std::min(box[1], y), std::max(box[2], x), std::max(box[3], y)};
            }
    return box;
}

/** Text and subtitles: the samples are those of libass's shares, blended as the formula says, in their place and time. */
void testText(const std::shared_ptr<Source>& s, const std::string& tmp) {
    const Colors colors = Colors::of(*s);
    const int n = s->frameCount(), middle = n / 2;
    const Size seen = seenSize(*s);
    FrameDecoder decoder(*s);
    const auto make = [&](const Effects& e, int frame) { return Stage(*s, decoder, e, seen, colors).get(frame); };
    const auto timeOf = [&](int frame) { return av_rescale_q(s->frame(frame).pts - s->frame(0).pts, s->video()->time_base, {1, 1000000}); };
    const FramePtr base = make({}, middle);
    const int most = colors.deep ? 1023 : 255;

    // The samples: libass's own pictures, blended one after the other with each pixel's share and the mean share for the colors.
    Effects::Text t;
    t.text = "Ag {x} \\N 12", t.x = 0.5, t.y = 0.6, t.align = 5, t.size = 120, t.color = 0xFFC000, t.edge = Effects::Text::Edge::Outline;
    t.span = {timeOf(middle - 1), timeOf(middle + 1)};
    Effects e;
    e.texts = {t};
    const FramePtr f = make(e, middle);
    {
        ASS_Library* lib = ass_library_init();
        ass_set_message_cb(lib, [](int, const char*, va_list, void*) {}, nullptr);
        std::ifstream in("../main/assets/fonts/NotoSans-Regular.ttf", std::ios::binary);
        const std::string font((std::istreambuf_iterator<char>(in)), std::istreambuf_iterator<char>());
        ass_add_font(lib, "Noto Sans", font.data(), int(font.size()));
        ASS_Renderer* r = ass_renderer_init(lib);
        ass_set_frame_size(r, seen.width, seen.height), ass_set_storage_size(r, seen.width, seen.height);
        ass_set_fonts(r, nullptr, "Noto Sans", ASS_FONTPROVIDER_NONE, nullptr, 0);
        std::string script = textScript({&t}, seen);
        ASS_Track* track = ass_read_memory(lib, script.data(), script.size(), nullptr);
        std::vector<std::vector<int>> planes(3);
        for (int p = 0; p < 3; p++)
            for (int y = 0; y < heightOf(base.get(), p); y++)
                for (int x = 0; x < widthOf(base.get(), p); x++) planes[p].push_back(sample(base.get(), p, x, y));
        int images = 0;
        for (const ASS_Image* i = ass_render_frame(r, track, 0, nullptr); i; i = i->next, images++) {
            const auto color = colors.samplesOf(i->color >> 8);
            const int opacity = 255 - int(i->color & 0xFF);
            const auto share = [&](int x, int y) {
                x -= i->dst_x, y -= i->dst_y;
                if (x < 0 || y < 0 || x >= i->w || y >= i->h) return 0;
                return int(std::lround(i->bitmap[y * i->stride + x] * opacity / (255. * 255.) * Layer::COVERED));
            };
            const auto blend = [&](int& v, int c, int cover) { v = v + (((c - v) * cover + Layer::COVERED / 2) >> Layer::BITS); };
            for (int y = 0; y < seen.height; y++)
                for (int x = 0; x < seen.width; x++) blend(planes[0][size_t(y) * seen.width + x], color[0], share(x, y));
            for (int p = 1; p < 3; p++)
                for (int y = 0; y < seen.height / 2; y++)
                    for (int x = 0; x < seen.width / 2; x++)
                        blend(planes[p][size_t(y) * (seen.width / 2) + x], color[p],
                              (share(2 * x, 2 * y) + share(2 * x + 1, 2 * y) + share(2 * x, 2 * y + 1) + share(2 * x + 1, 2 * y + 1) + 2) / 4);
        }
        ass_free_track(track), ass_renderer_done(r), ass_library_done(lib);
        if (images < 2) throw Failure("libass drew no text with an outline");
        expect(compare(f.get(), 0, [&](int p, int x, int y) { return std::clamp(planes[p][size_t(y) * widthOf(f.get(), p) + x], 0, most); }), "text");
    }
    if (f->format != base->format) throw Failure("text changes the depth");
    // Its middle is where it should be; it is seen only in its time.
    const auto box = changed(f.get(), base.get());
    if (std::abs((box[0] + box[2]) / 2 - seen.width / 2) > seen.width / 50 || std::abs((box[1] + box[3]) / 2 - int(0.6 * seen.height)) > seen.height / 25)
        throw Failure("the text is not in its place");
    if (changed(make(e, middle + 2).get(), make({}, middle + 2).get())[0] >= 0) throw Failure("the text is seen after its time");
    // Braces and backslashes are text: without them, it is narrower.
    e.texts[0].text = "Ag x N 12";
    if (const auto plain = changed(make(e, middle).get(), base.get()); plain[2] - plain[0] >= box[2] - box[0]) throw Failure("braces or backslashes in text do something");
    // A corner: the lower left one stands at its point, and twice the size is twice as high.
    e.texts[0].text = "Hello", e.texts[0].align = 1, e.texts[0].x = 0.1, e.texts[0].y = 0.9, e.texts[0].size = 60, e.texts[0].edge = Effects::Text::Edge::None;
    const auto corner = changed(make(e, middle).get(), base.get());
    e.texts[0].size = 120;
    const auto large = changed(make(e, middle).get(), base.get());
    if (std::abs(corner[0] - int(0.1 * seen.width)) > seen.height / 50 || corner[3] > int(0.9 * seen.height) || corner[3] < int(0.85 * seen.height))
        throw Failure("text at a corner is not in its place");
    const double ratio = double(large[3] - large[1]) / (corner[3] - corner[1]);
    if (ratio < 1.8 || ratio > 2.2) throw Failure("text of twice the size is " + std::to_string(ratio) + " times as high");
    // A box behind the text covers more.
    e.texts[0].edge = Effects::Text::Edge::Box;
    if (const auto boxed = changed(make(e, middle).get(), base.get()); boxed[2] - boxed[0] <= large[2] - large[0]) throw Failure("no box behind the text");

    // Subtitles from a file: in their time only, and twice as large at 200 percent. Its times count from where players start.
    // Magenta, which no clip has: white text over white would change nothing there.
    const auto srt = [](int64_t us) {
        char out[32];
        snprintf(out, sizeof out, "%02d:%02d:%02d,%03d", int(us / 3600000000), int(us / 60000000 % 60), int(us / 1000000 % 60), int(us / 1000 % 1000));
        return std::string(out);
    };
    const int64_t start = playerStart(*s), from = av_rescale_q(s->frame(middle).pts, s->video()->time_base, {1, 1000000}) - start;
    const std::string file = tmp + ".srt";
    std::ofstream(file) << "1\n" << srt(std::max<int64_t>(0, from - 20000)) << " --> " << srt(from + 20000) << "\n<font color=\"#ff00ff\">Subtitles</font>\n\n";
    Effects burn;
    burn.subtitles.file = file;
    const auto subtitled = changed(make(burn, middle).get(), base.get());
    if (subtitled[0] < 0 || subtitled[1] < seen.height / 2) throw Failure("subtitles from a file are not in the lower half");
    if (middle + 3 < n && timeOf(middle + 3) - timeOf(middle) > 20000 && changed(make(burn, middle + 3).get(), make({}, middle + 3).get())[0] >= 0)
        throw Failure("subtitles are seen after their time");
    // Twice the size: the letters themselves, as an outline can be black on black.
    const std::string ass = tmp + ".ass";
    {
        char times[64];
        const int64_t a = std::max<int64_t>(0, from - 20000) / 10000, b = (from + 20000) / 10000 + 1;
        snprintf(times, sizeof times, "%d:%02d:%02d.%02d,%d:%02d:%02d.%02d", int(a / 360000), int(a / 6000 % 60), int(a / 100 % 60), int(a % 100),
                 int(b / 360000), int(b / 6000 % 60), int(b / 100 % 60), int(b % 100));
        std::ofstream(ass) << "[Script Info]\nScriptType: v4.00+\nPlayResX: 384\nPlayResY: 288\n\n[V4+ Styles]\n"
                           << "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, "
                              "ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n"
                           << "Style: Default,Arial,16,&H00FF00FF,&H00FF00FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,0,0,2,10,10,10,1\n\n"
                           << "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
                           << "Dialogue: 0," << times << ",Default,,0,0,0,,Subtitles\n";
    }
    burn.subtitles.file = ass;
    const auto once = changed(make(burn, middle).get(), base.get());
    burn.subtitles.size = 200;
    const auto twice = changed(make(burn, middle).get(), base.get());
    const double sub = double(twice[3] - twice[1]) / (once[3] - once[1]);
    if (once[0] < 0 || sub < 1.8 || sub > 2.2) throw Failure("subtitles at 200 percent are " + std::to_string(sub) + " times as high");
    remove(ass.c_str());
    remove(file.c_str());
    // A text track of the video: something is drawn where its first cue is.
    if (!s->texts().empty() && !s->texts()[0]->cues().empty()) {
        Effects own;
        own.subtitles.track = 0;
        const int64_t cue = s->texts()[0]->cues()[0].start;
        int k = 0;
        while (k + 1 < n && av_rescale_q(s->frame(k + 1).pts, s->video()->time_base, NANO) <= cue + 100000000) k++;
        if (changed(make(own, k).get(), make({}, k).get())[0] < 0) throw Failure("the subtitles of the video are not drawn");
    }
    bool refused = false;
    try {
        Effects none;
        none.subtitles.track = int(s->texts().size());
        make(none, middle);
    } catch (const Error&) {
        refused = true;
    }
    if (!refused) throw Failure("subtitles that the video does not have are not refused");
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
    one.look = {10, -20, 30, -40}, one.hidden = {{0.5, 0.5, 0.2, 0.3, Effects::Area::How::Pixelate}};
    one.drawings = {{Effects::Drawing::Kind::Arrow, 0xFF8000, 8, {timeOf(6), -1}, {{0.1, 0.1}, {0.6, 0.4}}}};
    two.mirrored = true, two.fill = Effects::Fill::Cut, two.fadeOut = {timeOf(n - 8), timeOf(n - 1), 0};
    two.sharpen = 40, two.denoise = 40, two.pictures = {{g_picture, 0.3, 0.2, 0.25, 80, {}}};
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
    g_picture = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/fx_picture_" + std::to_string(getpid()) + ".png";
    writePicture(g_picture);
    {
        std::ifstream font("../main/assets/fonts/NotoSans-Regular.ttf", std::ios::binary);
        useFont({std::istreambuf_iterator<char>(font), std::istreambuf_iterator<char>()});
        // Backslashes and line breaks come written out.
        const Effects e = Effects::parse("text 5 0.5 0.5 80 16777215 1 -1 -1 a\\\\b\\nc d\nsubtitles 150 2");
        if (e.texts.size() != 1 || e.texts[0].text != "a\\b\nc d" || e.texts[0].edge != Effects::Text::Edge::Outline || e.subtitles.track != 2 || e.subtitles.size != 150) {
            printf("FAIL text cannot be read\n");
            return 1;
        }
    }
    for (int i = 1; i < argc; i++) {
        const std::string path = argv[i], name = path.substr(path.rfind('/') + 1);
        std::string note, why;
        try {
            test(path, note);
            const std::string tmp = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/fy_" + name + ".mp4";
            const auto s = load(path);
            testMore(s);
            testRates(s, tmp);
            if (isHdr(s->firstFrame()->color_trc)) testSdr(s, path.substr(0, path.rfind('/') + 1), tmp), testHdrPicture(s, path.substr(0, path.rfind('/') + 1));
            // Its colors reach every side of the picture, and one clip of each depth is enough.
            if (name == "h264_bf.mp4" || name == "hevc_10.mp4") testBorders(s, tmp);
            testLooks(s, tmp);
            testText(s, tmp);
        } catch (const std::exception& e) {
            why = e.what();
        }
        if (why.empty()) printf("ok   %s%s\n", name.c_str(), note.c_str());
        else printf("FAIL %s: %s%s\n", name.c_str(), why.c_str(), note.c_str()), ok = false;
        fflush(stdout);
    }
    remove(g_picture.c_str());
    return !ok;
}
