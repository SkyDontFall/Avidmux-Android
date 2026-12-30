// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of the stabilizer (G2): a clip of its own, in which a still scene shakes as from a hand-held camera. After vid.stab has
// examined it, the frames must stand much stiller; the move itself keeps 8 and 10 bits exactly where it moves by whole pixels.
// steady_test [test]...  Without a test, it names them.
#include <chrono>
#include <cstdio>
#include <functional>
#include <map>

#include "helpers.h"
#include "stage.h"
#include "steady.h"

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/opt.h>
}

namespace {

constexpr int W = 640, H = 360, FRAMES = 60;

uint32_t mix(uint32_t x) {
    x ^= x >> 16, x *= 0x7feb352d, x ^= x >> 15, x *= 0x846ca68b, x ^= x >> 16;
    return x;
}

/** How far the camera is off in frame n: up to 8 pixels and 0.6 degrees, different in each frame. */
struct Shake {
    double x, y, angle;
};
Shake shakeOf(int n) {
    const auto r = [&](int k) { return (mix(uint32_t(n * 3 + k) + 99) % 2001) / 1000. - 1; };
    return {8 * r(0), 8 * r(1), 0.01 * r(2)};
}

/** The still scene at a place between pixels: smooth noise with dark and bright blocks, which the camera can be seen against. */
double scene(double x, double y) {
    const double gx = x / 24 + 10, gy = y / 24 + 10;
    const int x0 = int(gx), y0 = int(gy);
    const double fx = gx - x0, fy = gy - y0;
    const auto g = [](int i, int j) { return 40. + mix(uint32_t(i * 977 + j * 131)) % 170; };
    const double v = (g(x0, y0) * (1 - fx) + g(x0 + 1, y0) * fx) * (1 - fy) + (g(x0, y0 + 1) * (1 - fx) + g(x0 + 1, y0 + 1) * fx) * fy;
    return v;
}

/** Writes the clip as lossless H.264 in MKV: each frame is the scene as the shaking camera sees it. */
void writeClip(const std::string& path) {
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
        const Shake s = shakeOf(n);
        const double co = std::cos(s.angle), si = std::sin(s.angle);
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) {
                const double dx = x + 0.5 - W / 2., dy = y + 0.5 - H / 2.;
                f->data[0][y * f->linesize[0] + x] = uint8_t(scene(co * dx - si * dy + s.x, si * dx + co * dy + s.y) + 0.5);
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

std::string tmpName(const std::string& what, const char* ending) {
    return std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/steady_" + what + "_" + std::to_string(getpid()) + ending;
}

/** The mean difference of the brightness of two frames in their middle half, where no edge of a moved frame shows. */
double apart(const AVFrame* a, const AVFrame* b) {
    double sum = 0;
    int count = 0;
    for (int y = H / 4; y < 3 * H / 4; y++)
        for (int x = W / 4; x < 3 * W / 4; x++, count++) sum += std::abs(a->data[0][y * a->linesize[0] + x] - b->data[0][y * b->linesize[0] + x]);
    return sum / count;
}

/** A frame with a pattern in all planes, 8 or 10 bits. */
FramePtr patternFrame(AVPixelFormat format) {
    FramePtr f = newFrame();
    f->format = format, f->width = 64, f->height = 48;
    check(av_frame_get_buffer(f.get(), 0), "Pattern");
    const bool deep = format == AV_PIX_FMT_YUV420P10;
    for (int p = 0; p < 3; p++)
        for (int y = 0; y < (p ? 24 : 48); y++)
            for (int x = 0; x < (p ? 32 : 64); x++) {
                const int v = int(mix(uint32_t(p * 10000 + y * 100 + x)) % (deep ? 1024 : 256));
                if (deep) reinterpret_cast<uint16_t*>(f->data[p] + y * f->linesize[p])[x] = uint16_t(v);
                else f->data[p][y * f->linesize[p] + x] = uint8_t(v);
            }
    return f;
}

int sample(const AVFrame* f, int p, int x, int y) {
    return f->format == AV_PIX_FMT_YUV420P10 ? reinterpret_cast<const uint16_t*>(f->data[p] + y * f->linesize[p])[x] : f->data[p][y * f->linesize[p] + x];
}

const std::map<std::string, std::function<std::string()>> TESTS = {
    // The shaking clip stands much stiller after the stabilizer, frame to frame. It is not fixed to the first frame: the camera's path
    // only becomes smooth, so that is only reported.
    {"steadies", [] {
         const std::string clip = tmpName("clip", ".mkv"), file = tmpName("moves", ".txt");
         writeClip(clip);
         const auto s = load(clip);
         const auto start = std::chrono::steady_clock::now();
         const std::vector<Steady> found = examineShake(*s, 0, FRAMES - 1, {});
         const double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start).count() / FRAMES;
         if (found.size() != FRAMES) throw std::runtime_error(std::to_string(found.size()) + " steps");
         FILE* out = fopen(file.c_str(), "wb");
         fputs(steadyText(found).c_str(), out);
         fclose(out);
         FrameDecoder decoder(*s);
         const Colors colors = Colors::of(*s);
         Effects e;
         e.steady = file;
         Stage plain(*s, decoder, Effects{}, {W, H}, colors), steady(*s, decoder, e, {W, H}, colors);
         double before = 0, after = 0, worst = 0;
         const FramePtr first = steady.get(0);
         FramePtr last = steady.get(0), lastPlain = plain.get(0);
         for (int n = 1; n < FRAMES; n++) {
             FramePtr now = steady.get(n), nowPlain = plain.get(n);
             before += apart(nowPlain.get(), lastPlain.get()), after += apart(now.get(), last.get());
             worst = std::max(worst, apart(now.get(), first.get()));
             last = std::move(now), lastPlain = std::move(nowPlain);
         }
         remove(clip.c_str()), remove(file.c_str());
         before /= FRAMES - 1, after /= FRAMES - 1;
         char note[200];
         snprintf(note, sizeof note, "frame to frame %.1f levels apart before, %.1f after; at most %.1f from the first; zoom %.1f %%; %.1f ms for each frame",
                  before, after, worst, found[0].zoom, ms);
         if (!(after < before / 3)) throw std::runtime_error(note);
         // The settings count: without the zoom nothing is enlarged, and a shorter path follows the camera more.
         writeClip(clip);
         const auto again = load(clip);
         const std::vector<Steady> flat = examineShake(*again, 0, FRAMES - 1, {}, {5, 15, false}), brief = examineShake(*again, 0, FRAMES - 1, {}, {5, 1, true});
         remove(clip.c_str());
         for (const Steady& step : flat)
             if (step.zoom != 0) throw std::runtime_error("enlarged without being asked");
         if (brief == found) throw std::runtime_error("the smoothing changes nothing");
         return std::string(note);
     }},
    // Moves by whole pixels keep each sample exactly, at 8 and 10 bits; edges are repeated; the format stays.
    {"exact", [] {
         for (const AVPixelFormat format : {AV_PIX_FMT_YUV420P, AV_PIX_FMT_YUV420P10}) {
             const FramePtr f = patternFrame(format);
             const FramePtr same = steadied(f.get(), {0, 0, 0, 0, 0});
             const FramePtr moved = steadied(f.get(), {0, 4. / 64, -2. / 48, 0, 0});
             if (same->format != format || moved->format != format) throw std::runtime_error("another format");
             for (int p = 0; p < 3; p++) {
                 const int w = p ? 32 : 64, h = p ? 24 : 48, dx = p ? 2 : 4, dy = p ? -1 : -2;
                 for (int y = 0; y < h; y++)
                     for (int x = 0; x < w; x++) {
                         if (sample(same.get(), p, x, y) != sample(f.get(), p, x, y)) throw std::runtime_error("changed without a move");
                         const int sx = std::clamp(x - dx, 0, w - 1), sy = std::clamp(y - dy, 0, h - 1);
                         if (sample(moved.get(), p, x, y) != sample(f.get(), p, sx, sy))
                             throw std::runtime_error(std::string(av_get_pix_fmt_name(format)) + ": plane " + std::to_string(p) + " not moved exactly");
                     }
             }
         }
         return std::string();
     }},
    // The file of the moves: read as written, damage refused, and the step for each time.
    {"file", [] {
         const std::vector<Steady> steps{{0, 0.01, -0.02, 0.003, 4.5}, {33367, 0.015, -0.01, 0, 4.5}, {66733, 0, 0, -0.002, 4.5}};
         const std::string file = tmpName("file", ".txt");
         const auto write = [&](const std::string& text) {
             FILE* out = fopen(file.c_str(), "wb");
             fputs(text.c_str(), out);
             fclose(out);
         };
         write(steadyText(steps));
         const std::vector<Steady> read = readSteady(file);
         if (read.size() != 3 || std::abs(read[1].x - 0.015) > 1e-9 || read[2].time != 66733) throw std::runtime_error("not read as written");
         if (steadyAt(read, -5).time != 0 || steadyAt(read, 33366).time != 0 || steadyAt(read, 40000).time != 33367 || steadyAt(read, 1 << 30).time != 66733)
             throw std::runtime_error("wrong step for a time");
         for (const char* bad : {"", "0 0 0 0 0\n0 0 0 0 0\n", "0 2 0 0 0\n", "0 0 0 0 80\n", "0 0 0 0 1 x\n"}) {
             write(bad);
             bool refused = false;
             try {
                 readSteady(file);
             } catch (const Error&) {
                 refused = true;
             }
             if (!refused) throw std::runtime_error(std::string("a damaged file is used: ") + bad);
         }
         remove(file.c_str());
         if (Effects::parse("steady /data/x y.stab\n").steady != "/data/x y.stab") throw std::runtime_error("the effect is not read");
         return std::string();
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
            note = e.what(), good = false;
        }
        printf("%-4s %-16s %s\n", good ? "ok" : "FAIL", argv[i], note.c_str());
        ok = ok && good;
        fflush(stdout);
    }
    return ok ? 0 : 1;
}
