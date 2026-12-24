// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of the finished frames of segments with effects: which samples they have, that stepping about does not
// matter, and that an export holds what the still picture shows.
// effects_test <clip>...
#include "helpers.h"
#include "reencode.h"
#include "stage.h"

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
        } catch (const std::exception& e) {
            why = e.what();
        }
        if (why.empty()) printf("ok   %s%s\n", name.c_str(), note.c_str());
        else printf("FAIL %s: %s%s\n", name.c_str(), why.c_str(), note.c_str()), ok = false;
        fflush(stdout);
    }
    return !ok;
}
