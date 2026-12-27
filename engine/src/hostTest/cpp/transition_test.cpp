// SPDX-License-Identifier: GPL-3.0-or-later
// Transitions: each frame is the one that is calculated here in another way, an export can begin and end within one, and sound and picture stay together.
#include <functional>
#include <map>

#include "animation.h"
#include "encoder.h"
#include "helpers.h"
#include "reencode.h"
#include "stage.h"
#include "transition.h"

using Kind = Transition::Kind;

namespace {

const std::string CLIPS = "../../../testclips/out/", TEMP = getenv("TEMP") ? getenv("TEMP") : "/tmp";
constexpr int64_t FRAME = 40'000'000;  // all of these clips have 25 frames per second
constexpr Size SIZE{640, 360};

void require(bool ok, const std::string& what) {
    if (!ok) throw Error(what);
}

struct Part {
    SourcePtr source;
    int first, last;
};

/** These parts with a transition of n frames between each two. */
std::vector<Segment> joined(const std::vector<Part>& parts, Kind kind, int n) {
    std::vector<Segment> v;
    for (auto& p : parts) {
        Segment s{p.source, p.first, p.last};
        if (!v.empty()) {
            Segment& before = v.back();
            before.aloneLast = before.count() - 1 - n;
            s.aloneFirst = n;
            s.transition = {kind, n * FRAME, {}};
            for (int k = 0; k < n; k++) s.transition.frames.push_back({k * FRAME, before.count() - n + k, k});
        }
        v.push_back(std::move(s));
    }
    return v;
}

/** An export of the pictures, as they go into the encoder, and the file. */
struct Export {
    std::vector<FramePtr> seen;
    SourcePtr file;
    std::string path;
    ~Export() { file.reset(), remove(path.c_str()); }
};

std::unique_ptr<Export> exported(const std::vector<Segment>& segments, const std::vector<SoundTrack>& tracks = {}) {
    static int number = 0;
    auto e = std::make_unique<Export>();
    e->path = TEMP + "/transition_" + std::to_string(getpid()) + "_" + std::to_string(number++) + ".mkv";
    VideoEncoding how;
    // x264 is only for 8 bits here.
    how.encoder = segments[0].source->bitDepth() > 8 ? Encoder::X265 : Encoder::X264, how.effort = 0, how.size = SIZE;
    how.watch = [&](const AVFrame* f) {
        FramePtr copy = newFrame();
        check(av_frame_ref(copy.get(), f), "Frame");
        check(av_frame_make_writable(copy.get()), "Frame");
        e->seen.push_back(std::move(copy));
    };
    const int fd = open(e->path.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
    reencodeSegments(*segments[0].source, segments, tracks, 0, Container::Mkv, fd, nullptr, {}, {}, how);
    e->file = std::make_shared<Source>(fd, nullptr);
    close(fd);
    return e;
}

int at(const AVFrame* f, int plane, int x, int y) {
    const uint8_t* row = f->data[plane] + int64_t(y) * f->linesize[plane];
    return f->format == AV_PIX_FMT_YUV420P10 ? reinterpret_cast<const uint16_t*>(row)[x] : row[x];
}

/** The brightness or color at a place between samples, as straight lines from one to the next say. */
double smooth(const AVFrame* f, int plane, double x, double y, int w, int h) {
    x = std::clamp(x, 0., w - 1.), y = std::clamp(y, 0., h - 1.);
    const int i = std::min(int(x), w - 2), j = std::min(int(y), h - 2);
    const double u = x - i, v = y - j;
    return (at(f, plane, i, j) * (1 - u) + at(f, plane, i + 1, j) * u) * (1 - v) + (at(f, plane, i, j + 1) * (1 - u) + at(f, plane, i + 1, j + 1) * u) * v;
}

/** The largest difference and the average one between a picture and the one between a and b. */
std::pair<double, double> difference(const AVFrame* got, const AVFrame* a, const AVFrame* b, Kind kind, double share) {
    require(got->width == SIZE.width && got->height == SIZE.height && got->format == a->format && a->format == b->format, "another kind of picture");
    double worst = 0, sum = 0;
    int64_t count = 0;
    for (int p = 0; p < 3; p++) {
        const int w = p ? SIZE.width / 2 : SIZE.width, h = p ? SIZE.height / 2 : SIZE.height;
        const int edge = int(std::lround(share * SIZE.width / 2)) * (p ? 1 : 2);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                double want = 0;
                switch (kind) {
                    case Kind::Crossfade: want = at(a, p, x, y) * (1 - share) + at(b, p, x, y) * share; break;
                    case Kind::Wipe: want = at(x < edge ? b : a, p, x, y); break;
                    case Kind::Slide: want = x + edge < w ? at(a, p, x + edge, y) : at(b, p, x + edge - w, y); break;
                    case Kind::Zoom: {
                        const auto from = [&](int k, int length) { return (k + 0.5 - length / 2.) / (1 + share) + length / 2. - 0.5; };
                        want = smooth(a, p, from(x, w), from(y, h), w, h) * (1 - share) + at(b, p, x, y) * share;
                    }
                }
                const double off = std::abs(at(got, p, x, y) - want);
                worst = std::max(worst, off), sum += off, count++;
            }
    }
    return {worst, sum / double(count)};
}

/** The finished frames of some source, without a transition. */
struct Alone {
    SourcePtr source;
    FrameDecoder decoder;
    Stage stage;
    Alone(SourcePtr s, const Source& main) : source(std::move(s)), decoder(*source), stage(*source, decoder, {}, SIZE, Colors::of(main)) {}
};

std::string pictures(Kind kind) {
    std::string notes;
    for (const std::string first : {"golden/bars.mp4", "h264_10.mp4"}) {
        const auto a = load(CLIPS + first), b = load(CLIPS + "golden/cam_a.mp4");
        constexpr int N = 10;
        const auto segments = joined({{a, 10, 39}, {b, 100, 129}}, kind, N);
        const auto e = exported(segments);
        const bool deep = first != "golden/bars.mp4";
        require(int(e->seen.size()) == 50 && e->file->frameCount() == 50, std::to_string(e->seen.size()) + " frames instead of 50");
        require((e->seen[0]->format == AV_PIX_FMT_YUV420P10) == deep, "another number of bits");
        Alone one(a, *a), two(b, *a);
        double worst = 0, average = 0;
        for (int n = 0; n < 50; n++) {
            const double share = std::clamp((n - 20) / double(N), 0., 1.);
            const FramePtr x = one.stage.get(std::min(10 + n, 39)), y = two.stage.get(std::max(100 + n - 20, 100));
            // Alone, each frame is as it is without a transition.
            const auto [most, mean] = share <= 0 ? difference(e->seen[n].get(), x.get(), x.get(), Kind::Wipe, 0)
                                      : share >= 1 ? difference(e->seen[n].get(), y.get(), y.get(), Kind::Wipe, 0) : difference(e->seen[n].get(), x.get(), y.get(), kind, share);
            const std::string what = first + ", frame " + std::to_string(n) + ": off by up to " + std::to_string(most) + ", " + std::to_string(mean) + " on average";
            const bool scaled = kind == Kind::Zoom && share > 0 && share < 1;
            // Enlarging has softer edges than straight lines, so there the average counts, and that the frame is not one with another share.
            if (!scaled) require(most <= (kind == Kind::Crossfade && share > 0 && share < 1 ? 0.51 : 0), what);
            else {
                require(mean < (deep ? 4 : 1), what);
                for (const double other : {share - 0.1, share + 0.1}) require(difference(e->seen[n].get(), x.get(), y.get(), kind, other).second > 2 * mean, what + ", like another share");
            }
            worst = std::max(worst, most), average = std::max(average, mean);
        }
        notes += (deep ? ", 10 bits: " : "8 bits: ") + std::to_string(worst).substr(0, 5) + " at most, " + std::to_string(average).substr(0, 5) + " on average";
    }
    return notes;
}

bool same(const AVFrame* a, const AVFrame* b) { return difference(a, b, b, Kind::Wipe, 0).first == 0; }

/** An export that begins and ends within a transition has the same frames as the whole one, at the same times. */
std::string parts() {
    const auto a = load(CLIPS + "golden/bars.mp4"), b = load(CLIPS + "golden/cam_a.mp4");
    const auto whole = joined({{a, 0, 29}, {b, 50, 79}, {a, 40, 69}}, Kind::Slide, 10);
    const auto all = exported(whole);
    require(all->seen.size() == 70, "the whole edit has " + std::to_string(all->seen.size()) + " frames");
    // From frame 24 on, which is number 4 of the first transition, up to number 6 of the second one, which begins with frame 40.
    auto some = whole;
    some[0].first = 20, some[0].aloneLast = -1, some[0].skip = 4 * FRAME;
    some[2].last = 49, some[2].aloneFirst = 10, some[2].drop = 3 * FRAME;
    auto& in = some[1].transition.frames;
    in.erase(in.begin(), in.begin() + 4);
    for (auto& f : in) f.before -= 20;
    some[2].transition.frames.resize(7);
    const auto part = exported(some);
    require(part->seen.size() == 23, "the part has " + std::to_string(part->seen.size()) + " frames");
    const Source& f = *part->file;
    for (int n = 0; n < 23; n++) {
        require(same(part->seen[n].get(), all->seen[24 + n].get()), "frame " + std::to_string(n) + " of the part is another one");
        const double time = double(f.frame(n).pts - f.frame(0).pts) * av_q2d(f.video()->time_base);
        require(std::abs(time - n * 0.04) < 0.0011, "frame " + std::to_string(n) + " comes at " + std::to_string(time));
    }
    // The same edit without a size of the picture, and as a copy.
    const int fd = open((TEMP + "/transition_none").c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
    require(problemIn([&] { copySegments(whole, {}, 0, Container::Mkv, fd, nullptr); }) == "Transitions need re-encoding.", "a transition was copied");
    require(!problemIn([&] { reencodeSegments(*a, whole, {}, 0, Container::Mkv, fd, nullptr, {}, {}, {}); }).empty(), "a transition without a size");
    close(fd);
    remove((TEMP + "/transition_none").c_str());
    return "23 frames of 70";
}

/** After two transitions, beeps come with their frames. Both clips beep at whole seconds and show their frame number. */
std::string sync() {
    const auto a = load(CLIPS + "golden/bars.mp4");
    std::string notes;
    for (const auto codec : {SoundCodec::Pcm, SoundCodec::Aac}) {
        SoundTrack t;
        t.codec = codec, t.rate = 48000, t.channels = 2, t.bits = 16, t.bitrate = 160000;
        // Content from 0 to 2 s, from 0.4 to 3.6 s at 1.6 s, and from 0.6 to 4 s at 4.4 s.
        const auto e = exported(joined({{a, 0, 49}, {a, 10, 89}, {a, 15, 99}}, Kind::Crossfade, 10), {t});
        const Source& f = *e->file;
        const auto beeps = beepTimes(f, 0);
        const std::vector<double> wanted{0, 1, 2.2, 3.2, 4.2, 4.8, 5.8, 6.8};
        require(beeps.size() == wanted.size(), std::to_string(beeps.size()) + " beeps");
        double worst = 0;
        for (size_t i = 0; i < beeps.size(); i++) worst = std::max(worst, std::abs(beeps[i] - wanted[i]));
        FrameDecoder d(f);
        for (int n = 0; n < f.frameCount(); n++) {
            // Where two are seen, no number can be read.
            if ((n >= 40 && n < 50) || (n >= 110 && n < 120)) continue;
            const int code = readBarcode(d.get(n)), want = n < 50 ? n : n < 120 ? n - 40 + 10 : n - 110 + 15;
            require(code == want, "frame " + std::to_string(n) + " shows " + std::to_string(code) + " instead of " + std::to_string(want));
            worst = std::max(worst, std::abs(double(f.frame(n).pts) * av_q2d(f.video()->time_base) - n * 0.04));
        }
        require(f.frameCount() == 195, std::to_string(f.frameCount()) + " frames");
        require(worst < 0.02, "sound or picture is off by " + std::to_string(worst) + " s");
        notes += (notes.empty() ? "PCM: " : ", AAC: ") + std::to_string(worst * 1000).substr(0, 4) + " ms";
    }
    return notes;
}

/** A WebP without loss: its frames in a wipe consist of those of both parts alone. */
std::string animation() {
    const auto a = load(CLIPS + "golden/bars.mp4"), b = load(CLIPS + "golden/cam_a.mp4");
    Animation how{true, 320, 180, 0, 0, 101};
    how.picture = SIZE, how.colors = Colors::of(*a);
    const std::string path = TEMP + "/transition_" + std::to_string(getpid()) + ".webp";
    const auto written = [&](const std::vector<Segment>& segments) {
        const int fd = open(path.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
        writeAnimation(segments, how, fd, nullptr);
        close(fd);
        AVFormatContext* f = nullptr;
        check(avformat_open_input(&f, path.c_str(), nullptr, nullptr), "opening the result");
        const std::unique_ptr<AVFormatContext*, void (*)(AVFormatContext**)> closing(&f, avformat_close_input);
        check(avformat_find_stream_info(f, nullptr), "reading the result");
        CodecPtr c(avcodec_alloc_context3(avcodec_find_decoder(f->streams[0]->codecpar->codec_id)));
        check(avcodec_parameters_to_context(c.get(), f->streams[0]->codecpar), "decoder");
        check(avcodec_open2(c.get(), nullptr, nullptr), "decoder");
        std::vector<FramePtr> all;
        const auto receive = [&] { for (FramePtr g = newFrame(); avcodec_receive_frame(c.get(), g.get()) >= 0; g = newFrame()) all.push_back(std::move(g)); };
        for (PacketPtr p = newPacket(); av_read_frame(f, p.get()) >= 0; av_packet_unref(p.get())) check(avcodec_send_packet(c.get(), p.get()), "decoding"), receive();
        avcodec_send_packet(c.get(), nullptr), receive();
        return all;
    };
    const auto one = written({{a, 10, 24}}), two = written({{b, 100, 114}}), both = written(joined({{a, 10, 24}, {b, 100, 114}}, Kind::Wipe, 10));
    remove(path.c_str());
    require(one.size() == 15 && two.size() == 15 && both.size() == 20, std::to_string(both.size()) + " frames instead of 20");
    int worst = 0;
    for (int n = 0; n < 20; n++) {
        const int edge = int(std::lround(std::clamp((n - 5) / 10., 0., 1.) * 320));
        for (int y = 0; y < 180; y++)
            for (int x = 0; x < 320; x++) {
                // Making it smaller mixes the samples right at the edge.
                if (n > 5 && n < 15 && std::abs(x - edge) <= 2) continue;
                const bool first = n < 5 || (n < 15 && x >= edge);
                const AVFrame* want = first ? one[n].get() : two[n - 5].get();
                const int step = av_get_bits_per_pixel(av_pix_fmt_desc_get(AVPixelFormat(want->format))) / 8;
                for (int c = 0; c < step; c++)
                    worst = std::max(worst, std::abs(int(both[n]->data[0][int64_t(y) * both[n]->linesize[0] + x * step + c]) - want->data[0][int64_t(y) * want->linesize[0] + x * step + c]));
            }
    }
    require(worst <= 1, "samples are off by up to " + std::to_string(worst));
    return "20 frames, off by up to " + std::to_string(worst);
}

const std::map<std::string, std::function<std::string()>> TESTS = {
    {"crossfade", [] { return pictures(Kind::Crossfade); }}, {"wipe", [] { return pictures(Kind::Wipe); }}, {"slide", [] { return pictures(Kind::Slide); }},
    {"zoom", [] { return pictures(Kind::Zoom); }}, {"parts", parts}, {"sync", sync}, {"animation", animation}};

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
