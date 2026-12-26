// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of the index and decoder: index_test <clip>...
#include <fcntl.h>
#include <unistd.h>

#include <chrono>
#include <cstdio>
#include <cstring>

#include "barcode.h"
#include "decoder.h"
#include "sync.h"
#ifndef O_BINARY
#define O_BINARY 0
#endif

static std::string list(const std::vector<int>& v) {
    std::string s;
    for (size_t i = 0; i < v.size() && i < 7; i++) s += (i ? "," : "") + std::to_string(v[i]);
    return s + (v.size() > 7 ? ",.. (" + std::to_string(v.size()) + ")" : "");
}

static bool test(const char* path) {
    const char* name = strrchr(path, '/') ? strrchr(path, '/') + 1 : path;
    int fd = open(path, O_RDONLY | O_BINARY);
    std::string problem;
    try {
        Source s(fd, nullptr);
        close(fd);
        const double tb = av_q2d(s.video()->time_base);
        std::vector<int> codes;
        FrameDecoder d(s);
        double firstOffset = 0;
        for (int i = 0; i < s.frameCount(); i++) {
            codes.push_back(readBarcode(d.get(i)));
            // AVI has frame slots, not times, and desktop FFmpeg may leave one empty.
            const double offset = codes[i] / 25.0 - s.frame(i).pts * tb;
            if (!i) firstOffset = offset;
            if (i && codes[i] <= codes[i - 1] && problem.empty())
                problem = "frame " + std::to_string(i) + " shows " + std::to_string(codes[i]) +
                          " after " + std::to_string(codes[i - 1]);
            if (std::abs(offset - firstOffset) > (strstr(name, ".avi") ? 0.041 : 0.002) && !strstr(name, "xvid") &&
                !strstr(name, "insert") && problem.empty())
                problem = "frame " + std::to_string(i) + " shows " + std::to_string(codes[i]) +
                          " at the wrong time (" + std::to_string(offset - firstOffset) + " s off)";
        }
        FrameDecoder r(s, 1);  // no useful cache, so every jump really seeks
        unsigned x = 12345;
        for (int i = 0; i < 25; i++) {
            x = x * 1103515245 + 12345;
            const int n = (x >> 8) % s.frameCount();
            const int got = readBarcode(r.get(n));
            if (got != codes[n] && problem.empty())
                problem = "random access to " + std::to_string(n) + " gave " + std::to_string(got) +
                          " instead of " + std::to_string(codes[n]);
        }
        // The small pictures of the timeline: every keyframe, last one first.
        auto rough = FrameDecoder::rough(s);
        for (int n = s.frameCount() - 1; n >= 0; n--) {
            if (!s.frame(n).startable()) continue;
            const int got = readBarcode(rough->get(n));
            if (got != codes[n] && problem.empty())
                problem = "the small picture of keyframe " + std::to_string(n) + " shows " + std::to_string(got) + " instead of " + std::to_string(codes[n]);
        }
        // The beeps of the clip itself must be where its picture says.
        const bool made = strstr(name, "insert") || strstr(name, "xvid");
        for (int t = 0; !made && s.soundStream(t); t++) {
            int beeps = 0;
            const double e = worstSyncError(s, t, 0, codes[0], &beeps);
            if ((beeps < s.frameCount() / 25 - 1 || std::abs(e) > 0.045) && problem.empty())
                problem = "sound " + std::to_string(t) + " has " + std::to_string(beeps) + " beeps, up to " + std::to_string(e) + " s off";
        }
        const int errors = d.errors() + r.errors() + rough->errors();
        if (errors && problem.empty()) problem = std::to_string(errors) + " decoder errors";
        printf("%s %-24s %3d frames %d..%d rot %d %d-bit starts %s ends %s %s\n",
               problem.empty() ? "ok  " : "FAIL", name, s.frameCount(), codes.front(), codes.back(),
               s.rotation(), s.bitDepth(), list(s.copyStarts()).c_str(), list(s.copyEnds()).c_str(),
               problem.c_str());
    } catch (const std::exception& e) {
        printf("FAIL %-24s %s\n", name, e.what());
        return false;
    }
    fflush(stdout);
    return problem.empty();
}

int main(int argc, char** argv) {
    av_log_set_level(getenv("VERBOSE") ? AV_LOG_WARNING : AV_LOG_FATAL);
    bool ok = true;
    for (int i = 1; i < argc; i++) ok &= test(argv[i]);
    return ok ? 0 : 1;
}
