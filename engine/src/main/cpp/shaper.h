// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <memory>
#include <string>

#include "common.h"

extern "C" {
#include <libavfilter/avfilter.h>
}

/** How the sound of a track is shaped: bands in dB and a strength of compression. */
struct Shape {
    int compression = 0;  // 0 off, 1 light, 2 medium, 3 strong
    int bass = 0, middle = 0, treble = 0;

    bool isNone() const { return !compression && !bass && !middle && !treble; }
    bool operator==(const Shape&) const = default;
};

/**
 * Bands and compression with FFmpeg's filters. Each sample comes out at once, so it works in place. The filters remember what came
 * before; reset() forgets it.
 */
class Shaper {
public:
    Shaper(const Shape& shape, int rate, const AVChannelLayout& layout);
    ~Shaper();

    void process(float** planes, int offset, int count);
    void reset();

private:
    Shape shape_;
    int rate_;
    AVChannelLayout layout_{};
    std::unique_ptr<AVFilterGraph, void (*)(AVFilterGraph*)> graph_;
    AVFilterContext *in_ = nullptr, *out_ = nullptr;
    int64_t done_ = 0;
};
