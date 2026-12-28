// SPDX-License-Identifier: GPL-3.0-or-later
#include "animation.h"

#include <algorithm>
#include <cmath>
#include <cstring>

#include "decoder.h"
#include "fd_io.h"
#include "output.h"
#include "render.h"
#include "transition.h"

extern "C" {
#include <libavfilter/avfilter.h>
#include <libavfilter/buffersink.h>
#include <libavfilter/buffersrc.h>
#include <libavutil/intreadwrite.h>
}

namespace {

/** GIF counts in hundredths of a second. The same for WebP makes both play alike. */
constexpr AVRational CENTI{1, 100};
/** Browsers show frames that are shorter than this for a tenth of a second instead. */
constexpr int64_t SHORTEST = 2;

struct Shown {
    SeenFrame frame;
    int64_t start, length;  // hundredths of a second
    int64_t time = 0;       // in the edit, in microseconds, for the layers
};

/** How often layers move on while a frame stays, if there is no rate. */
constexpr double LAYER_RATE = 30;

/** Which frame is seen when. A frame that stays for several steps is there once and stays longer, unless layers change on it. */
std::vector<Shown> framesOf(const std::vector<Segment>& segments, const Animation& a) {
    const double rate = a.rate;
    const LayerPlans* layers = a.overlay.plans.get();
    const std::vector<int64_t>& times = a.overlay.times;
    std::vector<SeenFrame> all;
    for (auto& s : segments)
        if (s.first < 0 || s.last < s.first || s.last >= s.source->frameCount()) throw Error("The range is not valid.");
    eachSeen(segments, NANO, [&](const SeenFrame& f) { all.push_back(f); });
    if (layers && times.size() != all.size()) throw Error("The times of the frames do not fit.");
    const auto timeOf = [](const SeenFrame& f) { return double(f.start) / 1e9; };
    const double length = double(all.back().end) / 1e9;
    std::vector<Shown> shown;
    const auto add = [&](const SeenFrame& at, double time) {
        const int64_t start = std::llround(time * CENTI.den);
        if (shown.empty() || start - shown.back().start >= SHORTEST) shown.push_back({at, start, 0, layers ? times[at.number] + std::max<int64_t>(0, std::llround((time - timeOf(at)) * 1e6)) : 0});
    };
    // Whether the layers are others at a time than when the last picture was made.
    const auto changed = [&](const SeenFrame& at, double time) {
        return layers && !shown.empty() && layers->changeWithin(shown.back().time, times[at.number] + std::llround((time - timeOf(at)) * 1e6) + 1);
    };
    if (rate <= 0) {
        for (auto& at : all) {
            add(at, timeOf(at));
            const double end = double(at.end) / 1e9;
            for (int k = 1; layers && timeOf(at) + (k + 0.5) / LAYER_RATE < end; k++)
                if (const double time = timeOf(at) + k / LAYER_RATE; changed(at, time)) add(at, time);
        }
    } else {
        size_t now = 0;
        for (int64_t k = 0; !k || double(k) / rate < length - 0.0005; k++) {
            const double time = double(k) / rate;
            const size_t before = now;
            while (now + 1 < all.size() && timeOf(all[now + 1]) <= time + 0.0005) now++;
            if (!k || now != before || changed(all[now], time)) add(all[now], time);
        }
    }
    for (size_t i = 0; i < shown.size(); i++) {
        const int64_t end = i + 1 < shown.size() ? shown[i + 1].start : std::llround(length * CENTI.den);
        shown[i].length = std::max(SHORTEST, end - shown[i].start);
    }
    return shown;
}

FramePtr blank(int w, int h) {
    FramePtr f = newFrame();
    f->format = AV_PIX_FMT_BGRA;
    f->width = w;
    f->height = h;
    f->colorspace = AVCOL_SPC_RGB;
    f->color_range = AVCOL_RANGE_JPEG;
    check(av_frame_get_buffer(f.get(), 0), "Picture");
    for (int y = 0; y < h; y++) {
        uint8_t* row = f->data[0] + int64_t(y) * f->linesize[0];
        for (int x = 0; x < w; x++) AV_WL32(row + 4 * x, 0xFF000000);
    }
    return f;
}

/** Draws frames as they are seen, in the size of the animation. */
class Painter {
public:
    Painter(const Animation& a, const std::vector<Segment>& segments) : segments_(segments), width_(a.width), height_(a.height), picture_(a.picture), colors_(a.colors) {
        if (a.overlay.plans) layers_.emplace(*a.overlay.plans, picture_, colors_);
        if (!picture_.width && std::any_of(segments.begin(), segments.end(), [](const Segment& s) { return s.transition.length > 0; })) throw Error("Transitions need a size of the picture.");
    }

    FramePtr paint(const Shown& shown) {
        const SeenFrame& at = shown.frame;
        const Segment& segment = segments_[at.segment];
        const Source& s = *segment.source;
        if (next_.segment == &segment) std::swap(now_, next_);
        prepare(now_, segment);
        FramePtr finished = now_.stage ? now_.stage->get(segment.shownAt(at.k)) : nullptr;
        if (finished && at.share > 0) {
            const Segment& other = segments_[at.segment + 1];
            prepare(next_, other);
            finished = between(std::move(finished), next_.stage->get(other.shownAt(at.other)).get(), other.transition.kind, at.share, pool_);
        } else {
            next_ = {};
        }
        if (layers_) finished = layers_->put(std::move(finished), shown.time);
        const AVFrame* f = finished ? finished.get() : now_.decoder->get(segment.shownAt(at.k));
        const int rotation = finished ? 0 : s.rotation();
        double w = f->width * (finished ? 1 : av_q2d(pixelAspect(s))), h = f->height;
        if (rotation % 180) std::swap(w, h);
        const double zoom = std::min(width_ / w, height_ / h);
        int fw = std::clamp(int(std::lround(w * zoom)), 1, width_), fh = std::clamp(int(std::lround(h * zoom)), 1, height_);
        // The size of the animation is rounded, too. That is no reason for a border.
        if (width_ - fw <= 1) fw = width_;
        if (height_ - fh <= 1) fh = height_;
        FramePtr out = blank(width_, height_);
        uint8_t* corner = out->data[0] + int64_t((height_ - fh) / 2) * out->linesize[0] + 4 * ((width_ - fw) / 2);
        renderRgba(f, rotation, corner, out->linesize[0], fw, fh);
        for (int y = 0; y < fh; y++) {
            uint8_t* row = corner + int64_t(y) * out->linesize[0];
            for (int x = 0; x < fw; x++) std::swap(row[4 * x], row[4 * x + 2]);
        }
        out->pts = shown.start;
        out->duration = shown.length;
        return out;
    }

private:
    struct Maker {
        const Segment* segment = nullptr;  // the one that this is for
        std::unique_ptr<FrameDecoder> decoder;
        std::unique_ptr<Stage> stage;  // goes before the decoder that it uses
    };

    void prepare(Maker& m, const Segment& segment) {
        if (m.segment == &segment) return;
        m.stage.reset();
        if (!m.segment || m.segment->source != segment.source) m.decoder = std::make_unique<FrameDecoder>(*segment.source, segment.motion.reversed ? BACKWARD_CACHE : 1);
        if (picture_.width) m.stage = std::make_unique<Stage>(*segment.source, *m.decoder, segment.effects, picture_, colors_);
        m.segment = &segment;
    }

    const std::vector<Segment>& segments_;
    const int width_, height_;
    const Size picture_;
    const Colors colors_;
    Maker now_, next_;  // the segment that is seen, and in a transition the one after it
    FramePool pool_;
    std::optional<Compositor> layers_;
};

/** One of FFmpeg's filters between pictures of these sizes and one that leaves. */
class Filter {
public:
    Filter(const char* name, const char* options, const std::vector<std::pair<int, int>>& sizes) : graph_(avfilter_graph_alloc()) {
        if (!graph_) throw std::bad_alloc();
        AVFilterContext *filter = nullptr;
        check(avfilter_graph_create_filter(&filter, find(name), name, options, nullptr, graph_.get()), name);
        for (size_t i = 0; i < sizes.size(); i++) {
            const std::string in = "in" + std::to_string(i), format = "video_size=" + std::to_string(sizes[i].first) + "x" + std::to_string(sizes[i].second) +
                                   ":pix_fmt=bgra:time_base=1/100:pixel_aspect=1/1:colorspace=gbr:range=pc";
            AVFilterContext* c = nullptr;
            check(avfilter_graph_create_filter(&c, find("buffer"), in.c_str(), format.c_str(), nullptr, graph_.get()), name);
            check(avfilter_link(c, 0, filter, unsigned(i)), name);
            in_.push_back(c);
        }
        check(avfilter_graph_create_filter(&out_, find("buffersink"), "out", nullptr, nullptr, graph_.get()), name);
        check(avfilter_link(filter, 0, out_, 0), name);
        check(avfilter_graph_config(graph_.get(), nullptr), name);
    }

    /** A null picture says that no more will come. */
    void send(size_t input, AVFrame* f) { check(av_buffersrc_add_frame_flags(in_[input], f, AV_BUFFERSRC_FLAG_KEEP_REF), "Colors"); }

    /** Null if there is none yet. */
    FramePtr receive() {
        FramePtr f = newFrame();
        const int err = av_buffersink_get_frame(out_, f.get());
        if (err == AVERROR(EAGAIN) || err == AVERROR_EOF) return nullptr;
        check(err, "Colors");
        return f;
    }

private:
    static const AVFilter* find(const char* name) {
        const AVFilter* f = avfilter_get_by_name(name);
        if (!f) throw Error(std::string("This build has no ") + name + " filter.");
        return f;
    }

    std::unique_ptr<AVFilterGraph, PtrPtrDeleter<avfilter_graph_free>> graph_;
    std::vector<AVFilterContext*> in_;
    AVFilterContext* out_ = nullptr;
};

/** The 256 colors that suit these frames best. */
FramePtr paletteFor(const std::vector<Shown>& frames, const Animation& a, const std::vector<Segment>& segments, const Progress& progress) {
    // More of them hardly change it.
    constexpr size_t MOST = 60;
    const size_t count = std::min(frames.size(), MOST);
    Filter filter("palettegen", "stats_mode=full", {{a.width, a.height}});
    Painter painter(a, segments);
    for (size_t i = 0; i < count; i++) {
        report(progress, double(i) / double(count));
        FramePtr f = painter.paint(frames[i * frames.size() / count]);
        f->pts = int64_t(i);
        filter.send(0, f.get());
    }
    filter.send(0, nullptr);
    FramePtr palette = filter.receive();
    if (!palette) throw Error("The colors could not be chosen.");
    palette->pts = 0;
    return palette;
}

/** Counts what is written, and keeps nothing. */
class Scale : public Io {
public:
    Scale() : Io(true) {}
    int64_t size() const override { return size_; }

private:
    int readFrom(int64_t, uint8_t*, int) override { return AVERROR(ENOSYS); }
    int writeTo(int64_t at, const uint8_t*, int size) override {
        size_ = std::max(size_, at + size);
        return size;
    }
    int64_t size_ = 0;
};

struct Free {
    void operator()(AVFormatContext* c) const { avformat_free_context(c); }
};

/** libwebp gives the last frame the usual length instead of its own. */
void setLength(AVPacket* pkt, int64_t milliseconds) {
    uint8_t* last = nullptr;
    int64_t before = 0;
    for (int64_t at = 12; at + 24 <= pkt->size; at += 8 + FFALIGN(int64_t(AV_RL32(pkt->data + at + 4)), 2)) {
        if (memcmp(pkt->data + at, "ANMF", 4)) continue;
        if (last) before += AV_RL24(last);
        last = pkt->data + at + 8 + 12;
    }
    if (last) AV_WL24(last, unsigned(std::clamp<int64_t>(milliseconds - before, 10, 0xFFFFFF)));
}

/** Encodes the frames into a file. The palette is for GIF only. */
void encode(const std::vector<Shown>& frames, const Animation& a, const std::vector<Segment>& segments, const AVFrame* palette, Io& to, const Progress& progress) {
    AVFormatContext* raw = nullptr;
    check(avformat_alloc_output_context2(&raw, nullptr, a.webp ? "webp" : "gif", nullptr), "Output file");
    const std::unique_ptr<AVFormatContext, Free> mux(raw);
    mux->pb = to.context();
    mux->flags |= AVFMT_FLAG_CUSTOM_IO;

    const char* name = a.webp ? "libwebp_anim" : "gif";
    const AVCodec* codec = avcodec_find_encoder_by_name(name);
    if (!codec) throw Error(std::string("This build has no ") + name + " encoder.");
    CodecPtr c(avcodec_alloc_context3(codec));
    if (!c) throw std::bad_alloc();
    c->width = a.width;
    c->height = a.height;
    c->pix_fmt = a.webp ? AV_PIX_FMT_BGRA : AV_PIX_FMT_PAL8;
    c->time_base = CENTI;
    if (a.webp) {
        av_opt_set_int(c->priv_data, "lossless", a.quality > 100, 0);
        av_opt_set_double(c->priv_data, "quality", a.quality > 100 ? 75 : a.quality, 0);
    }
    check(avcodec_open2(c.get(), codec, nullptr), "Encoder");
    AVStream* st = avformat_new_stream(mux.get(), nullptr);
    if (!st) throw std::bad_alloc();
    check(avcodec_parameters_from_context(st->codecpar, c.get()), "Output file");
    st->time_base = CENTI;
    // WebP says how often it plays, GIF how often it plays again.
    av_opt_set_int(mux->priv_data, "loop", a.webp || !a.plays ? a.plays : a.plays == 1 ? -1 : a.plays - 1, 0);
    check(avformat_write_header(mux.get(), nullptr), "Starting the output file");

    std::unique_ptr<Filter> colors;
    if (palette) {
        colors = std::make_unique<Filter>("paletteuse", "dither=sierra2_4a:diff_mode=rectangle",
                                          std::vector<std::pair<int, int>>{{a.width, a.height}, {palette->width, palette->height}});
        FramePtr p(av_frame_clone(palette));
        if (!p) throw std::bad_alloc();
        colors->send(1, p.get());
        colors->send(1, nullptr);
    }
    const PacketPtr pkt = newPacket();
    size_t written = 0;
    const int64_t zero = frames[0].start;
    const auto send = [&](const AVFrame* f) {
        check(avcodec_send_frame(c.get(), f), "The encoder stopped");
        for (;;) {
            const int err = avcodec_receive_packet(c.get(), pkt.get());
            if (err == AVERROR(EAGAIN) || err == AVERROR_EOF) break;
            check(err, "The encoder stopped");
            if (a.webp) setLength(pkt.get(), 10 * (frames.back().start + frames.back().length - zero));
            else {
                if (written >= frames.size()) throw Error("The encoder returned too many frames.");
                pkt->pts = pkt->dts = frames[written].start - zero;
                pkt->duration = frames[written].length;
            }
            written++;
            pkt->stream_index = 0;
            av_packet_rescale_ts(pkt.get(), CENTI, st->time_base);
            check(av_write_frame(mux.get(), pkt.get()), "Writing the output file");
            av_packet_unref(pkt.get());
        }
    };
    const auto encodeReady = [&] {
        while (FramePtr f = colors->receive()) send(f.get());
    };
    Painter painter(a, segments);
    for (size_t i = 0; i < frames.size(); i++) {
        report(progress, double(i) / double(frames.size()));
        FramePtr f = painter.paint(frames[i]);
        f->pts -= zero;
        if (!colors) {
            send(f.get());
            continue;
        }
        colors->send(0, f.get());
        encodeReady();
    }
    if (colors) {
        colors->send(0, nullptr);
        encodeReady();
    }
    send(nullptr);
    if (written != (a.webp ? 1 : frames.size())) throw Error("The encoder left out frames.");
    check(av_write_trailer(mux.get()), "Finishing the output file");
    avio_flush(mux->pb);
    check(mux->pb->error, "Writing the output file");
}

/** The part from a to b of the whole. */
Progress within(const Progress& all, double a, double b) {
    if (!all) return nullptr;
    return [&all, a, b](double p) { return all(a + (b - a) * p); };
}

void requireSize(const Animation& a) {
    // Of WebP. GIF could hold more, but nobody wants that.
    if (a.width < 1 || a.height < 1 || a.width > 16383 || a.height > 16383) throw Error("This size is not possible.");
}

}  // namespace

void writeAnimation(const std::vector<Segment>& segments, const Animation& a, int fd, const Progress& progress) {
    requireSize(a);
    const auto frames = framesOf(segments, a);
    const FramePtr palette = a.webp ? nullptr : paletteFor(frames, a, segments, within(progress, 0, 0.3));
    FdIo io(fd, true);
    encode(frames, a, segments, palette.get(), io, within(progress, a.webp ? 0 : 0.3, 1));
    report(progress, 1);
}

int64_t animationSize(const std::vector<Segment>& segments, const Animation& a, const Progress& progress) {
    requireSize(a);
    const auto frames = framesOf(segments, a);
    constexpr size_t PARTS = 4, LENGTH = 8;
    const FramePtr palette = a.webp ? nullptr : paletteFor(frames, a, segments, within(progress, 0, 0.4));
    const auto sizeOf = [&](size_t first, size_t count, double from, double to) {
        Scale scale;
        encode({frames.begin() + long(first), frames.begin() + long(first + count)}, a, segments, palette.get(), scale, within(progress, from, to));
        return scale.size();
    };
    const double begin = a.webp ? 0 : 0.4;
    if (frames.size() <= PARTS * LENGTH) return sizeOf(0, frames.size(), begin, 1);
    // The first frame of each part is stored whole, the others only where they differ.
    double whole = 0, more = 0;
    for (size_t i = 0; i < PARTS; i++) {
        const size_t first = i * (frames.size() - LENGTH) / (PARTS - 1);
        const double at = begin + (1 - begin) * double(i) / PARTS, step = (1 - begin) / PARTS;
        const auto one = double(sizeOf(first, 1, at, at + step / LENGTH)), all = double(sizeOf(first, LENGTH, at + step / LENGTH, at + step));
        whole += one / PARTS;
        more += (all - one) / (PARTS * (LENGTH - 1));
    }
    return int64_t(whole + more * double(frames.size() - 1));
}
