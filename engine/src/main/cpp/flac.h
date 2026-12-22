// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "common.h"

/**
 * Turns packets cut out of a FLAC stream into a FLAC file of their own. The sound data stays as it is, but
 * every frame holds its number, and the file header the length and a checksum of all samples.
 */
class FlacCopy {
public:
    explicit FlacCopy(const AVCodecParameters* from);
    /** Gives the frame the next number and new check values. */
    void renumber(AVPacket* pkt);
    /** Writes the header for the frames so far. Without samples, their number stays open. */
    void describe(AVCodecParameters* to) const;
    int64_t samples() const { return samples_; }

private:
    std::string info_;  // STREAMINFO
    int64_t samples_ = 0, frames_ = 0;
};
