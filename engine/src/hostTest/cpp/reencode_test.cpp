// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of frame-exact trim and insert, with x264/x265 standing in for the phone's encoder.
// reencode_test <clip>...
#include <fcntl.h>
#include <unistd.h>

#include <cstdio>
#include <cstring>

#include "barcode.h"
#include "decoder.h"
#include "reencode.h"
#include "sync.h"
#ifndef O_BINARY
#define O_BINARY 0
#endif

static std::shared_ptr<Source> load(const std::string& path) {
    int fd = open(path.c_str(), O_RDONLY | O_BINARY);
    auto s = std::make_shared<Source>(fd, nullptr);
    close(fd);
    return s;
}

static std::vector<int> codes(const Source& s, int first, int last) {
    FrameDecoder d(s);
    std::vector<int> v;
    for (int i = first; i <= last; i++) v.push_back(readBarcode(d.get(i)));
    if (d.errors()) throw Error("decoder errors in the output");
    return v;
}

static double at(const Source& s, int n) { return s.frame(n).pts * av_q2d(s.video()->time_base); }
static double endAt(const Source& s, int n) { return s.frameEnd(n) * av_q2d(s.video()->time_base); }

static std::string compareTimes(const Source& s, int a, const Source& r, int from, int count) {
    for (int i = 0; i < count; i++) {
        const double e = (at(s, a + i) - at(s, a)) - (at(r, from + i) - at(r, from));
        if (std::abs(e) > 0.0011) return "frame " + std::to_string(i) + " moved by " + std::to_string(e) + " s";
    }
    return "";
}

static std::shared_ptr<Source> run(const Source& main, const std::vector<Segment>& segs, Container c, const std::string& tmp,
                                   bool keepSound = false) {
    int out = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
    reencodeSegments(main, segs, keepSound, c, out, nullptr);
    auto r = std::make_shared<Source>(out, nullptr);
    close(out);
    return r;
}

int main(int argc, char** argv) {
    av_log_set_level(getenv("VERBOSE") ? AV_LOG_WARNING : AV_LOG_FATAL);
    bool ok = true;
    for (int i = 1; i < argc; i++) {
        const std::string path = argv[i], name = path.substr(path.rfind('/') + 1);
        std::string why;
        double worst = 0;
        try {
            auto s = load(path);
            const int n = s->frameCount(), a = n / 3 + 1, b = n * 2 / 3 + 2;
            const auto all = codes(*s, 0, n - 1);
            const Container c = strstr(s->format().ctx->iformat->name, "mp4") ? Container::Mp4 : Container::Mkv;
            const std::string tmp = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/re_" + name +
                                    (c == Container::Mp4 ? ".mp4" : ".mkv");
            auto sync = [&](const Source& r, int track, int anchor, int code, int sourceFrame) {
                const double e = worstSyncError(r, track, anchor, code, nullptr) -
                                 worstSyncError(*s, track, sourceFrame, code, nullptr);
                if (std::abs(e) > std::abs(worst)) worst = e;
            };
            int tracks = 0;
            for (unsigned k = 0; k < s->format().ctx->nb_streams; k++)
                tracks += s->format().ctx->streams[k]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO;

            {  // Frame-exact trim, starting between keyframes.
                auto r = run(*s, {{s, a, b}}, c, tmp);
                if (codes(*r, 0, r->frameCount() - 1) != std::vector(all.begin() + a, all.begin() + b + 1))
                    why = "trim kept the wrong frames";
                else why = compareTimes(*s, a, *r, 0, b - a + 1);
                if (r->rotation() != s->rotation()) why = "rotation lost";
                if (r->video()->codecpar->width != s->video()->codecpar->width) why = "size changed";
                for (int t = 0; t < tracks; t++) sync(*r, t, 0, all[a], a);
            }
            if (why.empty()) {  // Insert another clip before frame a.
                auto clip = load(path.substr(0, path.rfind('/') + 1) + "insert.mp4");
                auto r = run(*s, {{s, 0, a - 1}, {clip, 0, clip->frameCount() - 1}, {s, a, n - 1}}, c, tmp);
                const int k = clip->frameCount();
                if (r->frameCount() != n + k) why = "insert has " + std::to_string(r->frameCount()) + " frames";
                if (why.empty()) {
                    auto got = codes(*r, 0, r->frameCount() - 1);
                    if (!std::equal(all.begin(), all.begin() + a, got.begin()) ||
                        !std::equal(all.begin() + a, all.end(), got.begin() + a + k))
                        why = "insert moved the main video's frames";
                }
                if (why.empty()) why = compareTimes(*s, 0, *r, 0, a);
                if (why.empty()) why = compareTimes(*clip, 0, *r, a, k);
                if (why.empty()) why = compareTimes(*s, a, *r, a + k, n - a);
                const double want = endAt(*s, n - 1) - at(*s, 0) + endAt(*clip, k - 1) - at(*clip, 0);
                const double got = endAt(*r, n + k - 1) - at(*r, 0);
                if (why.empty() && std::abs(want - got) > 0.002) why = "insert lasts " + std::to_string(got) + " s";
                for (int t = 0; t < tracks; t++) sync(*r, t, a + k, all[a], a);
            }
            if (why.empty() && std::abs(worst) > 0.05) why = "sound is off";
            if (why.empty()) remove(tmp.c_str());
        } catch (const std::exception& e) {
            why = e.what();
        }
        ok &= why.empty();
        printf("%s %-22s worst sync change %+.1f ms %s\n", why.empty() ? "ok  " : "FAIL", name.c_str(), worst * 1000,
               why.c_str());
        fflush(stdout);
    }
    return ok ? 0 : 1;
}
