// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of lossless trimming: copy_test <clip>...
#include <set>

#include "helpers.h"

/** The clips with something that neither MP4 nor MKV can hold, and those that only MP4 cannot. The app must refuse these, and no others. */
static const std::set<std::string> IN_NEITHER = {
    "dnxhr.mkv", "dnxhr.mov", "dnxhr.mxf", "mpeg2_bluray.m2ts", "mpeg2_pcm.vob", "msmpeg4v2.asf",
    "msmpeg4v2.avi", "sorenson.flv", "sorenson_adpcm.flv", "sorenson_nelly.flv", "sorenson_pcm.flv",
    "sorenson_speex.flv", "wmv1.wmv", "wmv2.mkv", "wmv2.wmv"};
static const std::set<std::string> NOT_IN_MP4 = {
    "av1_10.mkv", "msmpeg4v3.asf", "msmpeg4v3.avi", "msmpeg4v3.mkv", "prores.mkv", "prores.mov", "prores.mxf",
    "vp8.mkv"};

/** How many beeps belong to these frames, without one that a cut may shorten. */
static int beepsIn(const Source& s, int track, int first, int last) {
    const double tb = av_q2d(s.video()->time_base), start = s.frame(first).pts * tb, end = s.frame(last).pts * tb;
    int n = 0;
    for (double b : beepTimes(s, track)) n += b > start + 0.15 && b + 0.1 < end;
    return n;
}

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

/**
 * The storage fails while the last part of the video is copied. That must never look like a finished export. Returns
 * what is wrong, or empty.
 */
static std::string failingStorage(const char* path, const std::string& tmp) {
    const auto s = loadFailing<Source>(path);
    const Segment all{s, s->copyStarts().front(), s->copyEnds().back()};
    const auto& packets = s->packets();
    if (!problemOf(*s, {all}, Container::Mkv, false).empty()) return "";
    auto copy = [&] {
        s->failed = 0;
        int out = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
        const auto problem = problemIn([&] { copySegments({all}, tracksOf(*s), 0, Container::Mkv, out, nullptr); });
        close(out);
        return problem;
    };
    // An error, and a file that has become shorter.
    for (int error : {AVERROR(EIO), AVERROR_EOF}) {
        s->from = packets[packets.size() * 2 / 3].pos;
        s->error = error;
        auto problem = copy();
        if (!s->failed) {  // the end of a small file was read in one piece with what is before
            s->from = 1;
            problem = copy();
        }
        if (!s->failed) return "the storage did not fail";
        if (problem.find(UNREADABLE) == std::string::npos) return "the storage failed, but the export said: " + (problem.empty() ? "success" : problem);
    }
    s->from = INT64_MAX;
    const auto problem = copy();
    return problem.empty() ? "" : "after the storage works again: " + problem;
}

/** A file that ends too early is damaged, but what it has can still be used. Returns what is wrong, or empty. */
static std::string cutOffFile(const char* path, const std::string& tmp, int frames) {
    const std::string part = tmp + ".part";
    FILE* f = fopen(path, "rb");
    fseek(f, 0, SEEK_END);
    const long size = ftell(f);
    fclose(f);
    copyBytes(path, part, size * 2 / 3);
    std::string why;
    SourcePtr s;
    // MP4 and MOV files have their index at the end here, and some AVI files cannot do without it.
    if (problemIn([&] { s = load(part); }).empty()) {
        if (s->frameCount() < frames / 3 || s->frameCount() >= frames) why = "a cut off file has " + std::to_string(s->frameCount()) + " frames";
        const Segment all{s, s->copyStarts().front(), s->copyEnds().back()};
        if (why.empty() && problemOf(*s, {all}, Container::Mkv, false).empty()) {
            int out = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
            why = problemIn([&] { copySegments({all}, tracksOf(*s), 0, Container::Mkv, out, nullptr); });
            if (why.empty() && Source(out, nullptr).frameCount() != all.last - all.first + 1) why = "frames of a cut off file are missing";
            close(out);
        }
    } else if (strstr(path, ".mkv") || strstr(path, ".ts")) {
        why = "a cut off file does not open";
    }
    s.reset();
    remove(part.c_str());
    return why;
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
        bool refused = false;
        for (auto [a, b] : ranges) {
            std::string why;
            const std::string tmp = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/copy_" + name +
                                    (c == Container::Mp4 ? ".mp4" : ".mkv");
            try {
                if (auto p = problemOf(*s, {{s, a, b}}, c, false); !p.empty()) {
                    printf("note %-22s %s\n", name, p.c_str());
                    refused = true;
                    break;
                }
                int out = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
                copySegments({{s, a, b}}, tracksOf(*s), 0, c, out, nullptr);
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
                    // Each whole second that begins in the range has a beep, if the source has sound there. One at the edge may be cut off.
                    const int there = beepsIn(*s, t, a, b);
                    if (n < there) why = "only " + std::to_string(n) + " of " + std::to_string(there) + " beeps";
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
        if (refused != (IN_NEITHER.count(name) || (c == Container::Mp4 && NOT_IN_MP4.count(name)))) {
            ok = false;
            printf("FAIL %-22s %s %s\n", name, muxerName(c), refused ? "should hold it" : "should have been refused");
        }
    }
    const std::string tmp = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/copy_storage_" + name + ".mkv";
    std::string why = failingStorage(path, tmp);
    if (why.empty()) why = cutOffFile(path, tmp, s->frameCount());
    remove(tmp.c_str());
    if (!why.empty()) {
        ok = false;
        printf("FAIL %-22s %s\n", name, why.c_str());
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
