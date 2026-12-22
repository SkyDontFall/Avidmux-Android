// SPDX-License-Identifier: GPL-3.0-or-later
// What the tests of joined videos share.
#pragma once

#include <fcntl.h>
#include <unistd.h>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>

#include "barcode.h"
#include "decoder.h"
#include "sync.h"
#ifndef O_BINARY
#define O_BINARY 0
#endif

using SourcePtr = std::shared_ptr<Source>;

inline SourcePtr load(const std::string& path) {
    int fd = open(path.c_str(), O_RDONLY | O_BINARY);
    auto s = std::make_shared<Source>(fd, nullptr);
    close(fd);
    return s;
}

inline std::vector<int> codes(const Source& s) {
    FrameDecoder d(s);
    std::vector<int> v;
    for (int i = 0; i < s.frameCount(); i++) v.push_back(readBarcode(d.get(i)));
    if (d.errors()) throw Error(std::to_string(d.errors()) + " decoder errors");
    return v;
}

inline int audioTracks(const Source& s) {
    int n = 0;
    for (unsigned i = 0; i < s.format().ctx->nb_streams; i++)
        n += s.format().ctx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO;
    return n;
}

/** Whether the index comes before the media data in an MP4 file. */
inline bool indexFirst(const std::string& path) {
    FILE* f = fopen(path.c_str(), "rb");
    uint8_t h[16];
    int64_t at = 0;
    bool found = false;
    while (fread(h, 1, 8, f) == 8) {
        if (!memcmp(h + 4, "moov", 4)) found = true;
        if (found || !memcmp(h + 4, "mdat", 4)) break;
        at += uint32_t(h[0]) << 24 | h[1] << 16 | h[2] << 8 | h[3];
        fseek(f, static_cast<long>(at), SEEK_SET);
    }
    fclose(f);
    return found;
}

/**
 * How far sound and picture are apart at each beep, in seconds. A beep belongs to a whole second of
 * content, and the frame on screen says which content is being shown.
 */
inline std::vector<double> syncErrors(const Source& s, double fps, const std::vector<int>& shown, int track,
                                      const std::vector<int>& starts, bool continuous) {
    const double tb = av_q2d(s.video()->time_base);
    std::vector<double> errors;
    for (double b : beepTimes(s, track, 0.06, continuous)) {
        int n = 0;
        while (n + 1 < s.frameCount() && s.frame(n + 1).pts * tb <= b + 0.0005) n++;
        // A cut inside a beep makes the rest of it look like a beep of its own.
        bool cut = false;
        for (int f : starts) cut |= std::abs(b - s.frame(f).pts * tb) < 0.06;
        if (cut) continue;
        const double content = shown[n] / fps + b - s.frame(n).pts * tb;
        errors.push_back(content - std::round(content));
    }
    std::sort(errors.begin(), errors.end());
    return errors;
}
