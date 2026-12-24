// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check with files that have no barcode: sample_test <clip>... Compares with a plain FFmpeg run from start to end.
extern "C" {
#include <libavutil/adler32.h>
#include <libavutil/imgutils.h>
}

#include "helpers.h"
#include "reencode.h"

struct Plain {
    std::vector<uint32_t> pictures;
    std::vector<double> brightness;
    int64_t samples = 0;
};

static uint32_t checksum(const AVFrame* f) {
    const auto format = static_cast<AVPixelFormat>(f->format);
    const int size = av_image_get_buffer_size(format, f->width, f->height, 1);
    std::vector<uint8_t> all(size);
    check(av_image_copy_to_buffer(all.data(), size, f->data, f->linesize, format, f->width, f->height, 1), "picture");
    return av_adler32_update(1, all.data(), all.size());
}

static double brightnessOf(const AVFrame* f) {
    const bool deep = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(f->format))->comp[0].depth > 8;
    int64_t sum = 0;
    for (int y = 0; y < f->height; y++)
        for (int x = 0; x < f->width; x++)
            sum += deep ? reinterpret_cast<const uint16_t*>(f->data[0] + y * f->linesize[0])[x] : f->data[0][y * f->linesize[0] + x];
    return double(sum) / f->width / f->height;
}

/** Decodes everything without this engine's index, seeking or cache. */
static Plain plain(const Source& s) {
    Plain p;
    Format f = s.open();
    std::vector<CodecPtr> codecs(f.ctx->nb_streams);
    for (unsigned i = 0; i < f.ctx->nb_streams; i++) {
        const AVCodecParameters* par = f.ctx->streams[i]->codecpar;
        const AVCodec* codec = avcodec_find_decoder(par->codec_id);
        codecs[i].reset(avcodec_alloc_context3(codec));
        check(avcodec_parameters_to_context(codecs[i].get(), par), "decoder");
        check(avcodec_open2(codecs[i].get(), codec, nullptr), "decoder");
    }
    PacketPtr pkt = newPacket();
    FramePtr frame = newFrame();
    auto decode = [&](int i, const AVPacket* packet) {
        avcodec_send_packet(codecs[i].get(), packet);
        while (avcodec_receive_frame(codecs[i].get(), frame.get()) >= 0) {
            if (i == f.video) p.pictures.push_back(checksum(frame.get())), p.brightness.push_back(brightnessOf(frame.get()));
            else p.samples += frame->nb_samples;
        }
    };
    for (; av_read_frame(f.ctx.get(), pkt.get()) >= 0; av_packet_unref(pkt.get())) decode(pkt->stream_index, pkt.get());
    for (unsigned i = 0; i < codecs.size(); i++) decode(i, nullptr);
    return p;
}

static std::string compare(const Source& s, const std::vector<uint32_t>& want) {
    if (s.frameCount() != static_cast<int>(want.size()))
        return std::to_string(s.frameCount()) + " frames instead of " + std::to_string(want.size());
    FrameDecoder d(s);
    for (int i = 0; i < s.frameCount(); i++)
        if (checksum(d.get(i)) != want[i]) return "frame " + std::to_string(i) + " is another picture";
    return d.errors() ? std::to_string(d.errors()) + " decoder errors" : "";
}

static std::string test(const std::string& path, std::string& notes) {
    const std::string tmp = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/sample_" + path.substr(path.rfind('/') + 1);
    const auto s = load(path);
    const Plain p = plain(*s);
    const int n = s->frameCount();
    if (const auto why = compare(*s, p.pictures); !why.empty()) return why;
    for (int i = 1; i < n; i++)
        if (s->frame(i).pts <= s->frame(i - 1).pts) return "frame " + std::to_string(i) + " is not later than the one before";
    FrameDecoder jumping(*s, 1);
    unsigned x = 12345;
    for (int i = 0; i < 40; i++) {
        x = x * 1103515245 + 12345;
        const int at = (x >> 8) % n;
        if (checksum(jumping.get(at)) != p.pictures[at]) return "random access to " + std::to_string(at) + " gave another picture";
    }
    if (p.samples && !s->soundTracks()) return "the sound is lost";

    auto exported = [&](const Segment& part, Container c, bool copy, auto examine) {
        const std::string out = tmp + (copy ? "_c" : "_r") + (c == Container::Mp4 ? ".mp4" : ".mkv");
        const int fd = open(out.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
        std::string why = problemIn([&] {
            if (copy) copySegments({part}, tracksOf(*s), 0, c, fd, nullptr);
            else reencodeSegments(*s, {part}, tracksOf(*s, false), 0, c, fd, nullptr);
        });
        if (why.empty()) why = problemIn([&] {
            const Source r(fd, nullptr);
            if (r.soundTracks() != s->soundTracks()) throw Error("the sound is lost");
            why = examine(r);
        });
        close(fd);
        if (why.empty()) remove(out.c_str());
        else why = out.substr(out.rfind('/') + 1) + ": " + why;
        return why;
    };
    const auto &starts = s->copyStarts(), &ends = s->copyEnds();
    for (Container c : {Container::Mp4, Container::Mkv})
        for (const Segment& part : {Segment{s, starts.front(), ends.back()}, Segment{s, starts[starts.size() / 2], ends.back()}}) {
            if (const auto problem = problemOf(*s, {part}, c, false); !problem.empty()) {
                notes += " [" + problem + "]";
                break;
            }
            const auto why = exported(part, c, true, [&](const Source& r) {
                return compare(r, {p.pictures.begin() + part.first, p.pictures.begin() + part.last + 1});
            });
            if (!why.empty()) return why;
        }
    return exported({s, 0, n - 1}, Container::Mp4, false, [&](const Source& r) -> std::string {
        if (r.frameCount() != n) return std::to_string(r.frameCount()) + " frames instead of " + std::to_string(n);
        FrameDecoder d(r);
        for (int i = 0; i < n; i++)
            if (std::abs(brightnessOf(d.get(i)) - p.brightness[i]) > 4) return "frame " + std::to_string(i) + " has another brightness";
        notes += " " + std::to_string(n) + " frames, " + std::to_string(p.samples) + " samples";
        return "";
    });
}

int main(int argc, char** argv) {
    av_log_set_level(getenv("VERBOSE") ? AV_LOG_WARNING : AV_LOG_FATAL);
    bool ok = true;
    for (int i = 1; i < argc; i++) {
        std::string notes, why;
        if (const auto thrown = problemIn([&] { why = test(argv[i], notes); }); !thrown.empty()) why = thrown;
        printf("%s %-22s%s %s\n", why.empty() ? "ok  " : "FAIL", strrchr(argv[i], '/') + 1, notes.c_str(), why.c_str());
        fflush(stdout);
        ok &= why.empty();
    }
    return ok ? 0 : 1;
}
