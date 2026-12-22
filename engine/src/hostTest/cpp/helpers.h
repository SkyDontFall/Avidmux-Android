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
#include "remux.h"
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

inline int audioTracks(const Source& s) { return s.soundTracks(); }

/** The tracks of a video as they are, copied or converted to AAC as an edit nobody changed would do it. */
inline std::vector<SoundTrack> tracksOf(const Source& s, bool copy = true) {
    std::vector<SoundTrack> v;
    for (int t = 0; const AVStream* st = s.soundStream(t); t++) {
        SoundTrack track;
        track.track = t;
        track.isDefault = st->disposition & AV_DISPOSITION_DEFAULT;
        if (!copy) {
            const int n = st->codecpar->ch_layout.nb_channels;
            track.codec = SoundCodec::Aac;
            track.rate = st->codecpar->sample_rate;
            track.channels = n <= 6 ? n : 2;
            track.bitrate = std::clamp<int64_t>(st->codecpar->bit_rate, 96000 * track.channels, 160000 * track.channels);
        }
        v.push_back(track);
    }
    return v;
}

/** Why a video cannot be copied as it is, picture and sound. */
inline std::string problemOf(const Source& s, const std::vector<Segment>& segments, Container c, bool exact) {
    if (!exact)
        if (auto p = pictureProblem(s, c); !p.empty()) return p;
    for (auto& t : tracksOf(s))
        if (auto p = copyProblem(t, Layout::of(segments, s.video()->time_base), c, exact); !p.empty()) return p;
    return "";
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
