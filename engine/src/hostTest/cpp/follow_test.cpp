// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of the area that follows something that moves (F7): a clip of its own, in which a square with a pattern moves on a
// background with another one, and then goes behind a gray wall. The area must be right in every frame, or the square reported as lost.
// follow_test [test]...  Without a test, it names them.
#include <chrono>
#include <functional>
#include <map>

#include "follow.h"
#include "helpers.h"
#include "layers.h"
#include "stage.h"

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/opt.h>
}

namespace {

constexpr int W = 640, H = 360, FRAMES = 90, SIDE = 48, WALL = 64;  // the square is behind the wall from frame WALL on
constexpr double ALLOWED = 3;                                         // pixels away from where the square is

/** Where the middle of the square is in frame n. */
std::pair<double, double> middleAt(int n) { return {110 + 4.5 * n, 180 + 70 * std::sin(n / 14.)}; }

/** Numbers that look random, the same each time. */
uint32_t mix(uint32_t x) {
    x ^= x >> 16, x *= 0x7feb352d, x ^= x >> 15, x *= 0x846ca68b, x ^= x >> 16;
    return x;
}

/** Writes the clip as lossless H.264 in MKV. The background is smooth noise; the square has fine checks; the wall is gray. */
void writeClip(const std::string& path, bool wall) {
    AVFormatContext* out = nullptr;
    check(avformat_alloc_output_context2(&out, nullptr, "matroska", path.c_str()), "Clip");
    const AVCodec* codec = avcodec_find_encoder_by_name("libx264");
    if (!codec) throw std::runtime_error("no libx264 on this computer");
    AVCodecContext* c = avcodec_alloc_context3(codec);
    c->width = W, c->height = H, c->pix_fmt = AV_PIX_FMT_YUV420P, c->time_base = {1, 30}, c->framerate = {30, 1}, c->gop_size = 30;
    av_opt_set(c->priv_data, "qp", "0", 0), av_opt_set(c->priv_data, "preset", "ultrafast", 0);
    if (out->oformat->flags & AVFMT_GLOBALHEADER) c->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
    check(avcodec_open2(c, codec, nullptr), "Clip");
    AVStream* st = avformat_new_stream(out, nullptr);
    avcodec_parameters_from_context(st->codecpar, c);
    st->time_base = c->time_base;
    check(avio_open(&out->pb, path.c_str(), AVIO_FLAG_WRITE), "Clip");
    check(avformat_write_header(out, nullptr), "Clip");
    // The background: a coarse grid of random values, smoothed between its points.
    std::vector<int> grid(41 * 24);
    for (size_t i = 0; i < grid.size(); i++) grid[i] = 40 + int(mix(uint32_t(i) + 7) % 160);
    const auto background = [&](int x, int y) {
        const double gx = x / 16., gy = y / 16.;
        const int x0 = int(gx), y0 = int(gy);
        const double fx = gx - x0, fy = gy - y0;
        const auto g = [&](int i, int j) { return grid[size_t(std::min(j, 23)) * 41 + std::min(i, 40)]; };
        return int((g(x0, y0) * (1 - fx) + g(x0 + 1, y0) * fx) * (1 - fy) + (g(x0, y0 + 1) * (1 - fx) + g(x0 + 1, y0 + 1) * fx) * fy);
    };
    AVPacket* pkt = av_packet_alloc();
    const auto drain = [&](AVFrame* frame) {
        check(avcodec_send_frame(c, frame), "Clip");
        while (avcodec_receive_packet(c, pkt) == 0) {
            av_packet_rescale_ts(pkt, c->time_base, st->time_base);
            pkt->stream_index = 0;
            check(av_interleaved_write_frame(out, pkt), "Clip");
        }
    };
    for (int n = 0; n < FRAMES; n++) {
        AVFrame* f = av_frame_alloc();
        f->format = c->pix_fmt, f->width = W, f->height = H, f->pts = n;
        check(av_frame_get_buffer(f, 0), "Clip");
        const auto [mx, my] = middleAt(n);
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) {
                int v = background(x, y);
                const double dx = x + 0.5 - mx, dy = y + 0.5 - my;
                if (std::abs(dx) < SIDE / 2. && std::abs(dy) < SIDE / 2.) v = ((int(dx + 100) / 6 + int(dy + 100) / 6) % 2) ? 235 : 20;
                if (wall && n >= WALL && x >= 300) v = 128;
                f->data[0][y * f->linesize[0] + x] = uint8_t(v);
            }
        for (int p = 1; p < 3; p++)
            for (int y = 0; y < H / 2; y++) memset(f->data[p] + y * f->linesize[p], 128, W / 2);
        drain(f);
        av_frame_free(&f);
    }
    drain(nullptr);
    av_write_trailer(out);
    av_packet_free(&pkt);
    avcodec_free_context(&c);
    avio_closep(&out->pb);
    avformat_free_context(out);
}

std::string tmpName(const std::string& what) { return std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/follow_" + what + "_" + std::to_string(getpid()) + ".mkv"; }

Effects::Area areaAt(int n) {
    const auto [mx, my] = middleAt(n);
    return {(mx - SIDE / 2.) / W, (my - SIDE / 2.) / H, double(SIDE) / W, double(SIDE) / H};
}

/** How far each middle is from that of the square, at most, in pixels. */
double worst(const Followed& f, int from) {
    double most = 0;
    for (size_t i = 0; i < f.middles.size(); i++) {
        const auto [mx, my] = middleAt(from + int(i));
        most = std::max(most, std::hypot(f.middles[i].first * W - mx, f.middles[i].second * H - my));
    }
    return most;
}

const std::map<std::string, std::function<std::string()>> TESTS = {
    // In the open, the square is followed to the last frame, and never more than a few pixels away.
    {"follows", [] {
         const std::string path = tmpName("open");
         writeClip(path, false);
         const auto s = load(path);
         const auto start = std::chrono::steady_clock::now();
         const Followed f = follow(*s, 5, FRAMES - 1, areaAt(5), {});
         const double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start).count() / (FRAMES - 5);
         remove(path.c_str());
         if (f.lost >= 0) throw std::runtime_error("lost in frame " + std::to_string(f.lost));
         if (f.middles.size() != FRAMES - 5) throw std::runtime_error(std::to_string(f.middles.size()) + " middles");
         const double off = worst(f, 5);
         if (off > ALLOWED) throw std::runtime_error("up to " + std::to_string(off) + " pixels away");
         return "at most " + std::to_string(off).substr(0, 4) + " pixels away, " + std::to_string(ms).substr(0, 4) + " ms for each frame";
     }},
    // Behind the wall, it is lost there, and not before; up to there, the area is right.
    {"lost", [] {
         const std::string path = tmpName("wall");
         writeClip(path, true);
         const auto s = load(path);
         const Followed f = follow(*s, 0, FRAMES - 1, areaAt(0), {});
         remove(path.c_str());
         // The square reaches the wall over a few frames; it may be lost while it goes behind it.
         int first = WALL;
         while (middleAt(first - 1).first + SIDE / 2. > 300) first--;
         if (f.lost < 0) throw std::runtime_error("not lost behind the wall");
         if (f.lost < first || f.lost > WALL + 1) throw std::runtime_error("lost in frame " + std::to_string(f.lost) + ", not between " + std::to_string(first) + " and " + std::to_string(WALL + 1));
         if (int(f.middles.size()) != f.lost) throw std::runtime_error("middles after it was lost");
         const double off = worst(f, 0);
         if (off > ALLOWED) throw std::runtime_error("up to " + std::to_string(off) + " pixels away before it was lost");
         return "lost in frame " + std::to_string(f.lost) + ", at most " + std::to_string(off).substr(0, 4) + " pixels away before";
     }},
    // A hidden area with a path is hidden where the path says, in each frame.
    {"path", [] {
         const std::string path = tmpName("path");
         writeClip(path, false);
         const auto s = load(path);
         FrameDecoder decoder(*s);
         const Colors colors = Colors::of(*s);
         const auto timeOf = [&](int n) { return av_rescale_q(s->frame(n).pts - s->frame(0).pts, s->video()->time_base, {1, 1000000}); };
         Effects e;
         Effects::Area area = areaAt(0);
         area.how = Effects::Area::How::Fill;
         for (int n = 0; n < FRAMES; n += 2) area.path.push_back({timeOf(n), middleAt(n).first / W, middleAt(n).second / H});
         e.hidden = {area};
         Stage stage(*s, decoder, e, {W, H}, colors);
         for (const int n : {0, 1, 30, 31, 89}) {
             // Between two steps, it stays at the earlier one.
             Effects still;
             still.hidden = {areaAt(n - n % 2)};
             still.hidden[0].how = Effects::Area::How::Fill;
             const FramePtr a = stage.get(n), b = Stage(*s, decoder, still, {W, H}, colors).get(n);
             for (int p = 0; p < 3; p++)
                 for (int y = 0; y < (p ? H / 2 : H); y++)
                     if (memcmp(a->data[p] + y * a->linesize[p], b->data[p] + y * b->linesize[p], p ? W / 2 : W))
                         throw std::runtime_error("frame " + std::to_string(n) + " is hidden elsewhere");
         }
         // G1: outside its time, the area is not hidden; the first frame of the time is.
         Effects timed = e;
         timed.hidden[0].span = {timeOf(30), timeOf(40)};
         Stage stageTimed(*s, decoder, timed, {W, H}, colors), plain(*s, decoder, Effects{}, {W, H}, colors);
         const auto same = [&](const FramePtr& a, const FramePtr& b) { return memcmp(a->data[0], b->data[0], size_t(a->linesize[0]) * H) == 0; };
         if (!same(stageTimed.get(29), plain.get(29)) || !same(stageTimed.get(41), plain.get(41))) throw std::runtime_error("hidden outside its time");
         if (!same(stageTimed.get(30), stage.get(30)) || same(stageTimed.get(30), plain.get(30))) throw std::runtime_error("not hidden in its time");
         remove(path.c_str());
         // The engine reads paths and times.
         const Effects read = Effects::parse("hide 2 -1 -1 0.1 0.1 0.2 0.2\npath 0 0 0.2 0.2 40000 0.3 0.25\n");
         if (read.hidden[0].path.size() != 2 || read.hidden[0].at(39999).left != 0.1 || std::abs(read.hidden[0].at(40000).left - 0.2) > 1e-12)
             throw std::runtime_error("a path is not read as it was written");
         if (Effects::parse("hide 0 500 900 0.1 0.1 0.2 0.2\n").hidden[0].span != Effects::Span{500, 900}) throw std::runtime_error("the time of an area is not read");
         bool refused = false;
         try {
             Effects::parse("path 0 0 0.2 0.2\n");
         } catch (const Error&) {
             refused = true;
         }
         if (!refused) throw std::runtime_error("a path without its area is not refused");
         return "";
     }},
};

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
        printf("%s %-16s %s\n", good ? "ok  " : "FAIL", argv[i], note.c_str());
        fflush(stdout);
    }
    return ok ? 0 : 1;
}
