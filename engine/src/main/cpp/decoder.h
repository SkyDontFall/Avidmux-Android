// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <map>

#include "source.h"

/** Software-decodes frames of a Source by frame number. Not thread-safe. */
class FrameDecoder {
public:
    explicit FrameDecoder(const Source& source, int64_t cacheBytes = 160 << 20);

    /** Returns exactly frame n. The pointer stays valid until the next call. */
    const AVFrame* get(int n);
    int errors() const { return errors_; }

private:
    void start(int packetIndex);
    void sendNext();
    void keep(FramePtr frame, int n, int target);

    const Source& source_;
    PacketReader reader_;
    CodecPtr codec_;
    std::map<int, FramePtr> cache_;
    int64_t cacheBytes_, cached_ = 0;
    int nextPacket_ = -1;   // -1: not started
    int lastFrame_ = -1;    // highest frame number the decoder has returned since start()
    int firstFrame_ = -1;   // frame number of the packet decoding started from
    bool draining_ = false;
    int errors_ = 0;
};
