// SPDX-License-Identifier: GPL-3.0-or-later
#include "shaper.h"

#include <cmath>
#include <cstring>

extern "C" {
#include <libavfilter/avfilter.h>
#include <libavfilter/buffersink.h>
#include <libavfilter/buffersrc.h>
}

namespace {

/** The numbers behind each strength, as the brief says: threshold in dB, ratio, attack and release in ms. */
struct Strength {
    double thresholdDb;
    int ratio, attack, release;
};
constexpr Strength STRENGTHS[] = {{-18, 2, 20, 250}, {-24, 4, 10, 200}, {-30, 8, 5, 150}};

const AVFilter* find(const char* name) {
    const AVFilter* f = avfilter_get_by_name(name);
    if (!f) throw Error(std::string("This build has no ") + name + " filter.");
    return f;
}

void freeGraph(AVFilterGraph* g) { avfilter_graph_free(&g); }

}  // namespace

Shaper::Shaper(const Shape& shape, int rate, const AVChannelLayout& layout) : shape_(shape), rate_(rate), graph_(nullptr, freeGraph) {
    if (shape.compression < 0 || shape.compression > 3 || std::abs(shape.bass) > 12 || std::abs(shape.middle) > 12 || std::abs(shape.treble) > 12)
        throw Error("The sound settings are not possible.");
    check(av_channel_layout_copy(&layout_, &layout), "Sound");
    reset();
}

Shaper::~Shaper() { av_channel_layout_uninit(&layout_); }

void Shaper::reset() {
    graph_.reset(avfilter_graph_alloc());
    if (!graph_) throw std::bad_alloc();
    // One thread: the filters are cheap, and the result must not depend on timing.
    graph_->nb_threads = 1;
    char layout[128];
    av_channel_layout_describe(&layout_, layout, sizeof layout);
    const std::string format = "sample_rate=" + std::to_string(rate_) + ":sample_fmt=fltp:channel_layout=" + layout + ":time_base=1/" + std::to_string(rate_);
    check(avfilter_graph_create_filter(&in_, find("abuffer"), "in", format.c_str(), nullptr, graph_.get()), "Sound");
    std::vector<std::pair<const char*, std::string>> chain;
    if (shape_.bass) chain.emplace_back("bass", "g=" + std::to_string(shape_.bass) + ":f=100");
    if (shape_.middle) chain.emplace_back("equalizer", "f=1000:t=o:w=1:g=" + std::to_string(shape_.middle));
    if (shape_.treble) chain.emplace_back("treble", "g=" + std::to_string(shape_.treble) + ":f=8000");
    if (shape_.compression) {
        const Strength& s = STRENGTHS[shape_.compression - 1];
        char options[160];
        std::snprintf(options, sizeof options, "threshold=%.9f:ratio=%d:attack=%d:release=%d:knee=2.8:makeup=1", std::pow(10.0, s.thresholdDb / 20), s.ratio, s.attack, s.release);
        chain.emplace_back("acompressor", options);
    }
    chain.emplace_back("aformat", "sample_fmts=fltp");
    AVFilterContext* last = in_;
    for (auto& [name, options] : chain) {
        AVFilterContext* f = nullptr;
        check(avfilter_graph_create_filter(&f, find(name), name, options.c_str(), nullptr, graph_.get()), name);
        check(avfilter_link(last, 0, f, 0), name);
        last = f;
    }
    check(avfilter_graph_create_filter(&out_, find("abuffersink"), "out", nullptr, nullptr, graph_.get()), "Sound");
    check(avfilter_link(last, 0, out_, 0), "Sound");
    check(avfilter_graph_config(graph_.get(), nullptr), "Sound");
    done_ = 0;
}

void Shaper::process(float** planes, int offset, int count) {
    if (count <= 0) return;
    const int channels = layout_.nb_channels;
    FramePtr f = newFrame();
    f->format = AV_SAMPLE_FMT_FLTP;
    f->sample_rate = rate_;
    f->nb_samples = count;
    f->pts = done_;
    check(av_channel_layout_copy(&f->ch_layout, &layout_), "Sound");
    check(av_frame_get_buffer(f.get(), 0), "Sound");
    for (int c = 0; c < channels; c++) std::memcpy(f->extended_data[c], planes[c] + offset, sizeof(float) * size_t(count));
    check(av_buffersrc_add_frame(in_, f.get()), "Sound");
    int got = 0;
    while (got < count) {
        FramePtr o = newFrame();
        const int err = av_buffersink_get_frame(out_, o.get());
        if (err == AVERROR(EAGAIN)) break;
        check(err, "Sound");
        const int n = std::min(o->nb_samples, count - got);
        for (int c = 0; c < channels; c++) std::memcpy(planes[c] + offset + got, o->extended_data[c], sizeof(float) * size_t(n));
        got += n;
    }
    // These filters give each sample back at once, so nothing may be missing.
    if (got != count) throw Error("The sound filters held back samples.");
    done_ += count;
}
