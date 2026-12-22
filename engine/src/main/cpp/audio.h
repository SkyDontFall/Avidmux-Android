// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "remux.h"

extern "C" {
#include <libswresample/swresample.h>
}

struct SwrDeleter {
    void operator()(SwrContext* c) const { swr_free(&c); }
};

/** Sample format of an output track. Samples are always planar float, as the AAC encoder wants. */
struct AudioFormat {
    int rate = 48000;
    AVChannelLayout layout = AV_CHANNEL_LAYOUT_STEREO;
};

/**
 * Decodes one audio track of a segment as a continuous run of samples that starts exactly at the
 * segment's first frame. Gaps in the source become silence; overlaps are dropped.
 */
class AudioReader {
public:
    /** track counts audio tracks only. A track the source does not have reads as silence. */
    AudioReader(const Segment& segment, int track, const AudioFormat& format);
    ~AudioReader();

    /** Fills count samples per channel, starting at offset in each plane. */
    void read(float** planes, int offset, int count);

private:
    bool decodeMore();
    void feed(const uint8_t** data, int samples);
    void feedSilence(int64_t samples);

    const Source& source_;
    AudioFormat format_;
    std::unique_ptr<PacketReader> reader_;
    CodecPtr decoder_;
    std::unique_ptr<SwrContext, SwrDeleter> swr_;
    std::vector<std::vector<float>> buffer_;  // converted samples not read yet, per channel
    size_t bufferStart_ = 0;
    int stream_ = -1;
    AVRational timeBase_{};
    int64_t start_ = 0;     // segment start in timeBase_ units
    int64_t consumed_ = 0;  // input samples handed to the resampler since the segment's start
    int inRate_ = 0, inFormat_ = -1, inChannels_ = 0;
    bool inputDone_ = false, finished_ = false;
};
