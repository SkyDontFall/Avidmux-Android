// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <functional>
#include <memory>
#include <string>
#include <vector>

#include "common.h"

extern "C" {
#include <libavfilter/avfilter.h>
}

/** The file with what the noise remover has learned, before the first one is made. */
void useNoiseModel(std::string path);

/**
 * Takes the noise out of speech with FFmpeg's arnndn (RNNoise), each channel for itself. It gives the sound back 10 ms late, which is made up
 * for by reading ahead, so each sample stays at its time. It remembers what came before, so after a seek a new one is needed.
 */
class NoiseRemover {
public:
    using Reading = std::function<void(float** planes, int offset, int count)>;

    /** strength is how much of the cleaned sound there is, in percent; the rest is the original. */
    NoiseRemover(int strength, int rate, const AVChannelLayout& layout);
    ~NoiseRemover();
    /** Fills count samples for each channel, starting at offset in each plane. Takes from in as much as it needs, in order. */
    void read(float** planes, int offset, int count, const Reading& in);

private:
    /** Gives the filter the next block, and keeps what comes out. */
    void nextBlock(const Reading& in);

    const int rate_;
    AVChannelLayout layout_{};
    std::unique_ptr<AVFilterGraph, void (*)(AVFilterGraph*)> graph_;
    AVFilterContext *in_ = nullptr, *out_ = nullptr;
    int64_t fed_ = 0;
    int late_;                              // samples of the delay that are still to be left out
    std::vector<std::vector<float>> ready_;  // for each channel
    size_t used_ = 0;                       // of these
};
