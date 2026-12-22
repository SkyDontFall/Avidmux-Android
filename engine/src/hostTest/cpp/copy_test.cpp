// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of lossless trimming: copy_test <clip>...
#include <fcntl.h>
#include <unistd.h>

#include <cstdio>
#include <cstring>

#include "barcode.h"
#include "decoder.h"
#include "remux.h"
#include "sync.h"
#ifndef O_BINARY
#define O_BINARY 0
#endif

static std::vector<int> codes(const Source& s, int first, int last, int* errors) {
    FrameDecoder d(s);
    std::vector<int> v;
    for (int i = first; i <= last; i++) v.push_back(readBarcode(d.get(i)));
    *errors = d.errors();
    return v;
}

/** An unstated range means limited range. */
static bool fullRange(const Source& s) {
    return s.video()->codecpar->color_range == AVCOL_RANGE_JPEG;
}

static bool test(const char* path) {
    const char* name = strrchr(path, '/') ? strrchr(path, '/') + 1 : path;
    bool ok = true;
    int fd = open(path, O_RDONLY | O_BINARY), errors;
    auto s = std::make_shared<Source>(fd, nullptr);
    close(fd);
    const auto all = codes(*s, 0, s->frameCount() - 1, &errors);
    const auto &st = s->copyStarts(), &en = s->copyEnds();
    std::vector<std::pair<int, int>> ranges = {{st.front(), en.back()}, {st.back(), en.back()}};
    if (st.size() > 1) {
        ranges.push_back({st[1], *std::lower_bound(en.begin(), en.end(), st[1])});
        ranges.push_back({st[1], en.back()});
        ranges.push_back({st.front(), en[en.size() / 2]});
    }
    double worst = 0;
    int beeps = 0;
    for (Container c : {Container::Mp4, Container::Mkv}) {
        for (auto [a, b] : ranges) {
            std::string why;
            const std::string tmp = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/copy_" + name +
                                    (c == Container::Mp4 ? ".mp4" : ".mkv");
            try {
                if (auto p = copyProblem(*s, c); !p.empty()) {
                    printf("note %-22s %s\n", name, p.c_str());
                    break;
                }
                int out = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
                copySegments({{s, a, b}}, c, out, nullptr);
                Source r(out, nullptr);
                close(out);
                if (r.frameCount() != b - a + 1)
                    why = std::to_string(r.frameCount()) + " frames, expected " + std::to_string(b - a + 1);
                else if (codes(r, 0, r.frameCount() - 1, &errors) != std::vector(all.begin() + a, all.begin() + b + 1))
                    why = "wrong frames";
                else if (errors) why = std::to_string(errors) + " decoder errors";
                else if (videoPacketHashes(*s, a, b) != videoPacketHashes(r, 0, r.frameCount() - 1))
                    why = "packets differ from the source";
                else if (r.rotation() != s->rotation()) why = "rotation lost";
                else if (r.bitDepth() != s->bitDepth() ||
                         r.video()->codecpar->color_trc != s->video()->codecpar->color_trc ||
                         r.video()->codecpar->color_space != s->video()->codecpar->color_space ||
                         r.video()->codecpar->color_primaries != s->video()->codecpar->color_primaries ||
                         fullRange(r) != fullRange(*s))
                    why = "color information changed";
                for (int i = 0; why.empty() && i <= b - a; i++) {
                    const double ts = (s->frame(a + i).pts - s->frame(a).pts) * av_q2d(s->video()->time_base);
                    const double tr = (r.frame(i).pts - r.frame(0).pts) * av_q2d(r.video()->time_base);
                    if (std::abs(ts - tr) > 0.0011) why = "frame " + std::to_string(i) + " moved in time";
                }
                int tracks = 0, tracksOut = 0;
                for (unsigned i = 0; i < s->format().ctx->nb_streams; i++)
                    tracks += s->format().ctx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO;
                for (unsigned i = 0; i < r.format().ctx->nb_streams; i++)
                    tracksOut += r.format().ctx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO;
                if (why.empty() && tracks != tracksOut) why = "audio tracks lost";
                for (int t = 0; why.empty() && t < tracks; t++) {
                    int n = 0;
                    // Compared with the source, whose own encoder delay is not our doing.
                    const double e = worstSyncError(r, t, 0, all[a], &n) - worstSyncError(*s, t, a, all[a], nullptr);
                    beeps += n;
                    if (n < (b - a + 1) / 25 - 1) why = "only " + std::to_string(n) + " beeps";
                    if (std::abs(e) > std::abs(worst)) worst = e;
                    if (std::abs(e) >= 0.05) why = "sound is off by " + std::to_string(e) + " s";
                }
            } catch (const std::exception& e) {
                why = e.what();
            }
            if (!why.empty()) {
                ok = false;
                printf("FAIL %-22s %s %d..%d: %s\n", name, muxerName(c), a, b, why.c_str());
            } else {
                remove(tmp.c_str());
            }
        }
    }
    if (ok) printf("ok   %-22s worst sync change %+.1f ms over %d beeps\n", name, worst * 1000, beeps);
    fflush(stdout);
    return ok;
}

int main(int argc, char** argv) {
    av_log_set_level(getenv("VERBOSE") ? AV_LOG_WARNING : AV_LOG_FATAL);
    bool ok = true;
    for (int i = 1; i < argc; i++) try {
            ok &= test(argv[i]);
        } catch (const std::exception& e) {
            printf("FAIL %s %s\n", argv[i], e.what());
            ok = false;
        }
    return ok ? 0 : 1;
}
