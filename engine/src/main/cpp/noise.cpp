// SPDX-License-Identifier: GPL-3.0-or-later
#include "noise.h"

#include <algorithm>
#include <cstring>
#include <mutex>

extern "C" {
#include <libavfilter/buffersink.h>
#include <libavfilter/buffersrc.h>
#include <libavutil/opt.h>
}

namespace {

std::mutex lock;
std::string model;

const AVFilter* find(const char* name) {
    const AVFilter* f = avfilter_get_by_name(name);
    if (!f) throw Error(std::string("This build has no ") + name + " filter.");
    return f;
}

void freeGraph(AVFilterGraph* g) { avfilter_graph_free(&g); }

}  // namespace

void useNoiseModel(std::string path) {
    std::lock_guard guard(lock);
    model = std::move(path);
}

NoiseRemover::NoiseRemover(int strength, int rate, const AVChannelLayout& layout)
    : rate_(rate), graph_(avfilter_graph_alloc(), freeGraph), late_(rate / 100), ready_(size_t(layout.nb_channels)) {
    if (strength < 0 || strength > 100) throw Error("The sound settings are not possible.");
    if (!graph_) throw std::bad_alloc();
    check(av_channel_layout_copy(&layout_, &layout), "Removing noise");
    // One thread: the result must not depend on timing.
    graph_->nb_threads = 1;
    char channels[128];
    av_channel_layout_describe(&layout_, channels, sizeof channels);
    const std::string rates = std::to_string(rate);
    const std::string format = "sample_rate=" + rates + ":sample_fmt=fltp:channel_layout=" + channels + ":time_base=1/" + rates;
    check(avfilter_graph_create_filter(&in_, find("abuffer"), "in", format.c_str(), nullptr, graph_.get()), "Removing noise");
    AVFilterContext* clean = avfilter_graph_alloc_filter(graph_.get(), find("arnndn"), "clean");
    if (!clean) throw std::bad_alloc();
    {
        std::lock_guard guard(lock);
        // Not in a text with options, where a path would need its special characters marked.
        check(av_opt_set(clean, "model", model.c_str(), AV_OPT_SEARCH_CHILDREN), "Removing noise");
    }
    check(av_opt_set_double(clean, "mix", strength / 100.0, AV_OPT_SEARCH_CHILDREN), "Removing noise");
    check(avfilter_init_str(clean, nullptr), "Reading what the noise remover has learned");
    // The filter works at 48 kHz. FFmpeg changes the rate before and after it where that is needed.
    AVFilterContext* back = nullptr;
    check(avfilter_graph_create_filter(&back, find("aformat"), "back", ("sample_fmts=fltp:sample_rates=" + rates).c_str(), nullptr, graph_.get()), "Removing noise");
    check(avfilter_graph_create_filter(&out_, find("abuffersink"), "out", nullptr, nullptr, graph_.get()), "Removing noise");
    check(avfilter_link(in_, 0, clean, 0), "Removing noise");
    check(avfilter_link(clean, 0, back, 0), "Removing noise");
    check(avfilter_link(back, 0, out_, 0), "Removing noise");
    check(avfilter_graph_config(graph_.get(), nullptr), "Removing noise");
}

NoiseRemover::~NoiseRemover() { av_channel_layout_uninit(&layout_); }

void NoiseRemover::nextBlock(const Reading& in) {
    FramePtr f = newFrame();
    f->format = AV_SAMPLE_FMT_FLTP;
    f->sample_rate = rate_;
    f->nb_samples = std::max(1, rate_ / 100);
    f->pts = fed_;
    check(av_channel_layout_copy(&f->ch_layout, &layout_), "Removing noise");
    check(av_frame_get_buffer(f.get(), 0), "Removing noise");
    in(reinterpret_cast<float**>(f->extended_data), 0, f->nb_samples);
    fed_ += f->nb_samples;
    check(av_buffersrc_add_frame(in_, f.get()), "Removing noise");
    for (;;) {
        FramePtr o = newFrame();
        const int err = av_buffersink_get_frame(out_, o.get());
        if (err == AVERROR(EAGAIN)) return;
        check(err, "Removing noise");
        const int skip = std::min(late_, o->nb_samples);
        late_ -= skip;
        for (size_t c = 0; c < ready_.size(); c++) {
            const auto* from = reinterpret_cast<const float*>(o->extended_data[c]);
            ready_[c].insert(ready_[c].end(), from + skip, from + o->nb_samples);
        }
    }
}

void NoiseRemover::read(float** planes, int offset, int count, const Reading& in) {
    while (count > 0) {
        if (used_ == ready_[0].size()) {
            for (auto& r : ready_) r.clear();
            used_ = 0;
            nextBlock(in);
            continue;
        }
        const int n = int(std::min(size_t(count), ready_[0].size() - used_));
        for (size_t c = 0; c < ready_.size(); c++) std::memcpy(planes[c] + offset, ready_[c].data() + used_, sizeof(float) * size_t(n));
        used_ += size_t(n), offset += n, count -= n;
    }
}
