// SPDX-License-Identifier: GPL-3.0-or-later
// GIF and animated WebP: every frame is the right one at its time, of the right size, and plays as often as asked for.
#include "animation.h"
#include "helpers.h"
#include "render.h"

extern "C" {
#include <libavutil/intreadwrite.h>
}

static std::string g_tmp;

struct Seen {
    FramePtr frame;
    double start, end;  // seconds
};

struct File {
    std::vector<Seen> frames;
    int plays = 1;
    int64_t size = 0;
};

static std::string bytesOf(const std::string& path) {
    FILE* f = fopen(path.c_str(), "rb");
    std::string all;
    char buf[1 << 16];
    for (size_t n; (n = fread(buf, 1, sizeof buf, f)) > 0;) all.append(buf, n);
    fclose(f);
    return all;
}

/** What FFmpeg, which has nothing in common with the phone's reader, finds in the file. */
static File read(const std::string& path, bool webp) {
    AVFormatContext* f = nullptr;
    check(avformat_open_input(&f, path.c_str(), nullptr, nullptr), "opening the result");
    const std::unique_ptr<AVFormatContext*, void (*)(AVFormatContext**)> close(&f, avformat_close_input);
    check(avformat_find_stream_info(f, nullptr), "reading the result");
    const AVStream* st = f->streams[0];
    CodecPtr c(avcodec_alloc_context3(avcodec_find_decoder(st->codecpar->codec_id)));
    check(avcodec_parameters_to_context(c.get(), st->codecpar), "decoder");
    c->pkt_timebase = st->time_base;
    check(avcodec_open2(c.get(), nullptr, nullptr), "decoder");
    File file;
    const auto receive = [&] {
        for (;;) {
            FramePtr frame = newFrame();
            if (avcodec_receive_frame(c.get(), frame.get()) < 0) return;
            const double start = double(frame->pts) * av_q2d(st->time_base);
            file.frames.push_back({std::move(frame), start, start});
            file.frames.back().end += double(file.frames.back().frame->duration) * av_q2d(st->time_base);
        }
    };
    for (PacketPtr pkt = newPacket(); av_read_frame(f, pkt.get()) >= 0; av_packet_unref(pkt.get())) {
        check(avcodec_send_packet(c.get(), pkt.get()), "decoding the result");
        receive();
    }
    avcodec_send_packet(c.get(), nullptr);
    receive();
    const std::string bytes = bytesOf(path);
    file.size = int64_t(bytes.size());
    const size_t at = bytes.find(webp ? "ANIM" : "NETSCAPE2.0");
    if (at != std::string::npos) {
        const int n = AV_RL16(bytes.data() + at + (webp ? 12 : 13));
        file.plays = webp || !n ? n : n + 1;
    }
    return file;
}

static int64_t write(const std::vector<Segment>& parts, const Animation& a) {
    const int fd = open(g_tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
    double last = 0;
    const auto problem = problemIn([&] {
        writeAnimation(parts, a, fd, [&](double p) {
            if (p < last || p > 1) throw Error("progress goes back");
            last = p;
            return true;
        });
    });
    close(fd);
    if (!problem.empty()) throw Error(problem);
    if (last != 1) throw Error("progress ends early");
    return 0;
}

/** The size of the picture as it is seen, with this width. */
static std::pair<int, int> sized(const Source& s, int width) {
    double w = s.videoParams()->width * av_q2d(pixelAspect(s)), h = s.videoParams()->height;
    if (s.rotation() % 180) std::swap(w, h);
    return {width, std::max(1, int(std::lround(width * h / w)))};
}

/** The clip shows these numbers. */
static void checkOne(const SourcePtr& s, const std::vector<int>& numbers, const Animation& a, const std::vector<Segment>& parts, const std::string& name) {
    write(parts, a);
    const File f = read(g_tmp, a.webp);
    // When each frame is shown in the edit.
    std::vector<std::pair<double, int>> edit;
    double length = 0;
    for (auto& part : parts) {
        const double tb = av_q2d(s->video()->time_base);
        for (int n = part.first; n <= part.last; n++) edit.emplace_back(length + (s->frame(n).pts - s->frame(part.first).pts) * tb, n);
        length += (s->frameEnd(part.last) - s->frame(part.first).pts) * tb;
    }
    const auto at = [&](double t) {
        int n = edit[0].second;
        for (auto& [start, frame] : edit)
            if (start <= t) n = frame;
        return n;
    };
    if (f.frames.empty()) throw Error(name + "has no frames");
    if (f.plays != a.plays) throw Error(name + "plays " + std::to_string(f.plays) + " times");
    if (f.frames[0].start != 0 || std::abs(f.frames.back().end - length) > 0.021)
        throw Error(name + "lasts " + std::to_string(f.frames.back().end) + " s instead of " + std::to_string(length));
    for (size_t i = 0; i < f.frames.size(); i++) {
        const auto& [frame, start, end] = f.frames[i];
        if (frame->width != a.width || frame->height != a.height) throw Error(name + "has another size");
        if (i && std::abs(start - f.frames[i - 1].end) > 0.0001) throw Error(name + "has a hole");
        if (a.rate > 0 && i + 1 < f.frames.size() && end - start < 1 / a.rate - 0.011) throw Error(name + "is too fast");
        if (s->rotation()) continue;  // the numbers lie on their side
        const int code = readBarcode(frame.get());
        const auto number = [&](double t) { return numbers.at(size_t(at(t))); };
        if (code != number(start - 0.006) && code != number(start + 0.006))
            throw Error(name + "shows frame " + std::to_string(code) + " at " + std::to_string(start) + " s instead of " + std::to_string(number(start)));
    }
    if (a.rate > 0) return;
    size_t most = 0;
    double last = -1;
    for (auto& [start, n] : edit)
        if (start - last >= 0.015) most++, last = start;
    if (f.frames.size() < most * 95 / 100) throw Error(name + "has " + std::to_string(f.frames.size()) + " of " + std::to_string(most) + " frames");
}

/** Without loss, each pixel is that of the picture the app shows. */
static void checkPixels(const SourcePtr& s, Animation a, int n) {
    a.quality = 101;
    write({{s, n, n + 3}}, a);
    const File f = read(g_tmp, true);
    FrameDecoder decoder(*s);
    std::vector<uint8_t> want(size_t(a.width) * size_t(a.height) * 4);
    renderRgba(decoder.get(n), s->rotation(), want.data(), a.width * 4, a.width, a.height);
    const AVFrame* got = f.frames.at(0).frame.get();
    const AVPixFmtDescriptor* d = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(got->format));
    for (int y = 0; y < a.height; y++)
        for (int x = 0; x < a.width; x++)
            for (int c = 0; c < 3; c++) {
                const int v = got->data[d->comp[c].plane][int64_t(y) * got->linesize[d->comp[c].plane] + x * d->comp[c].step + d->comp[c].offset];
                if (v != want[size_t(y * a.width + x) * 4 + size_t(c)]) throw Error("lossless WebP has another color at " + std::to_string(x) + ", " + std::to_string(y));
            }
}

/** How far the expected size is from the real one, as a factor. */
static double checkSize(const SourcePtr& s, const Animation& a) {
    const std::vector<Segment> all{{s, 0, s->frameCount() - 1}};
    const auto expected = double(animationSize(all, a, nullptr));
    write(all, a);
    const double factor = expected / double(bytesOf(g_tmp).size());
    if (factor < 0.6 || factor > 1.6) throw Error(std::string(a.webp ? "WebP" : "GIF") + " takes " + std::to_string(1 / factor) + " times what was expected");
    return factor;
}

/** A part from an upright video gets borders at its sides. */
static void checkBorders(const SourcePtr& s, const std::string& folder) {
    const auto tall = load(folder + "size_1080x1920.mp4");
    for (bool webp : {false, true}) {
        write({{s, 0, 4}, {tall, 0, 4}}, {webp, 320, 180, 0, 0, 90});
        const File f = read(g_tmp, webp);
        const AVFrame* last = f.frames.back().frame.get();
        const auto light = [&](int x, int y) {
            const AVPixFmtDescriptor* d = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(last->format));
            return last->data[0][int64_t(y) * last->linesize[0] + x * d->comp[0].step + d->comp[0].offset];
        };
        // 1080 to 1920 in 180 lines are 101 columns, from 109 on.
        for (int y : {5, 90, 175})
            for (int x : {3, 100, 219, 316})
                if (light(x, y) > 24) throw Error("no black border at " + std::to_string(x) + ", " + std::to_string(y));
        int most = 0;
        for (int x = 112; x < 208; x++) most = std::max<int>(most, light(x, 90));
        if (most < 60) throw Error("nothing between the borders");
    }
}

int main(int argc, char** argv) {
    av_log_set_level(AV_LOG_FATAL);
    g_tmp = std::string(argv[0]) + "." + std::to_string(getpid()) + ".tmp";
    int failures = 0;
    for (int i = 1; i < argc; i++) {
        const std::string path = argv[i], folder = path.substr(0, path.find_last_of('/') + 1), file = path.substr(folder.size());
        try {
            const auto s = load(path);
            const int count = s->frameCount();
            const auto numbers = codes(*s);
            const auto [w, h] = sized(*s, s->rotation() % 180 ? 180 : 320);
            std::vector<Segment> parts{{s, 0, count - 1}};
            if (count >= 100) parts = {{s, 70, 99}, {s, 10, 39}};
            checkOne(s, numbers, {false, w, h, 0, 0, 0}, parts, "GIF ");
            checkOne(s, numbers, {false, w, h, 12, 1, 0}, parts, "GIF with 12 fps ");
            checkOne(s, numbers, {true, w, h, 0, 1, 75}, parts, "WebP ");
            checkOne(s, numbers, {true, w, h, 10, 3, 101}, parts, "WebP without loss, 10 fps, ");
            if (count > 5) checkPixels(s, {true, w, h, 0, 0, 0}, count / 2);
            const double gif = checkSize(s, {false, w, h, 10, 0, 0}), webp = checkSize(s, {true, w, h, 0, 0, 75});
            if (file == "h264_bf.mp4") checkBorders(s, folder);
            printf("ok   %s  expected sizes: GIF %.2f, WebP %.2f of the real ones\n", argv[i], gif, webp);
        } catch (const std::exception& e) {
            printf("FAIL %s  %s\n", argv[i], e.what());
            failures++;
        }
        fflush(stdout);
    }
    remove(g_tmp.c_str());
    return failures ? 1 : 0;
}
