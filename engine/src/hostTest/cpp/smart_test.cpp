// SPDX-License-Identifier: GPL-3.0-or-later
// Experiment, not part of the app: a frame-exact cut that re-encodes only the frames around each cut and
// copies the rest, with x264 standing in for the phone's encoder. See docs/smart-cut.md.
// smart_test <clip>...      PRESET=veryfast makes x264 use the High profile, as phones are asked to.
#include "helpers.h"
#include "join.h"
#include "reencode.h"

static const std::string folder = getenv("TEMP") ? getenv("TEMP") : "/tmp";

/** These frames as a file of their own, starting with a keyframe. */
static SourcePtr encoded(const Segment& part, const std::string& tmp) {
    int fd = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
    reencodeSegments(*part.source, {part}, tracksOf(*part.source), 0, Container::Mkv, fd, nullptr);
    auto s = std::make_shared<Source>(fd, nullptr);
    close(fd);
    return s;
}

/** Splits a range into the parts to encode and, between them, the longest part that can be copied. */
static std::vector<Segment> split(const Segment& s) {
    const auto &starts = s.source->joinStarts(), &ends = s.source->copyEnds();
    const auto from = std::lower_bound(starts.begin(), starts.end(), s.first);
    const auto to = std::upper_bound(ends.begin(), ends.end(), s.last);
    if (from == starts.end() || to == ends.begin() || *from > *(to - 1)) return {s};
    std::vector<Segment> parts;
    if (*from > s.first) parts.push_back({s.source, s.first, *from - 1});
    parts.push_back({s.source, *from, *(to - 1)});
    if (*(to - 1) < s.last) parts.push_back({s.source, *(to - 1) + 1, s.last});
    return parts;
}

static std::string check(const SourcePtr& s, Container c, const std::string& name, std::string& notes) {
    const auto all = codes(*s);
    const int n = s->frameCount(), tracks = audioTracks(*s);
    std::vector<Segment> wanted, parts;
    for (auto [a, b] : {std::pair{n / 10 + 3, n / 2 + 4}, {n * 2 / 3 + 2, n - 4}, {5, n / 3 + 7}, {n / 2 + 1, n / 2 + 6}}) wanted.push_back({s, a, b});
    std::vector<int> want, starts;
    std::vector<std::pair<int, std::vector<int64_t>>> copied;  // from which frame of the result on, and the packets
    int frames = 0;
    std::vector<std::string> files;
    for (auto& w : wanted)
        for (auto& p : split(w)) {
            const int count = p.last - p.first + 1;
            starts.push_back(static_cast<int>(want.size()));
            want.insert(want.end(), all.begin() + p.first, all.begin() + p.last + 1);
            const auto &st = s->joinStarts(), &en = s->copyEnds();
            if (std::binary_search(st.begin(), st.end(), p.first) && std::binary_search(en.begin(), en.end(), p.last)) {
                copied.push_back({starts.back(), videoPacketHashes(*s, p.first, p.last)});
                parts.push_back(p);
                frames += count;
                continue;
            }
            files.push_back(folder + "/smart_" + name + std::to_string(parts.size()) + ".mkv");
            const auto e = encoded(p, files.back());
            if (e->frameCount() != count) return "the encoder returned another number of frames";
            if (auto problem = joinProblem(*s, *e); !problem.empty()) return "the encoded frames do not fit: " + problem;
            parts.push_back({e, 0, count - 1});
        }
    const std::string tmp = folder + "/smart_" + name + (c == Container::Mp4 ? ".mp4" : ".mkv");
    int fd = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
    copySegments(parts, tracksOf(*s), 0, c, fd, nullptr);
    Source r(fd, nullptr);
    close(fd);

    const auto shown = codes(r);  // reports decoder errors
    if (shown != want) return "wrong frames";
    for (auto& [at, packets] : copied)
        if (packets != videoPacketHashes(r, at, at + static_cast<int>(packets.size()) - 1)) return "copied packets differ";
    FrameDecoder d(r, 1);
    for (int f : r.joinStarts())
        if (readBarcode(d.get(r.frameCount() - 1)) != want.back() || readBarcode(d.get(f)) != want[f]) return "seeking shows wrong frames";
    if (d.errors()) return "decoder errors after seeking";
    double at = 0, off = 0, worst = 0;
    const double tb = av_q2d(s->video()->time_base), rtb = av_q2d(r.video()->time_base);
    int i = 0;
    for (auto& w : wanted) {
        for (int f = w.first; f <= w.last; f++, i++)
            off = std::max(off, std::abs((r.frame(i).pts - r.frame(0).pts) * rtb - at - (s->frame(f).pts - s->frame(w.first).pts) * tb));
        at += (s->frameEnd(w.last) - s->frame(w.first).pts) * tb;
    }
    for (int t = 0; t < tracks; t++) {
        const auto own = syncErrors(*s, 25, all, t, {}, false);
        for (bool continuous : {false, true})
            for (double e : syncErrors(r, 25, shown, t, starts, continuous)) worst = std::max(worst, std::abs(e - own[own.size() / 2]));
    }
    char line[160];
    snprintf(line, sizeof line, " %s: %d of %d frames copied, frames off by %.1f ms, sound by %.0f ms;", muxerName(c), frames,
             int(want.size()), off * 1000, worst * 1000);
    notes += line;
    if (off > 0.0025) return "frame times moved";
    if (worst >= 0.05) return "sound is off";
    for (auto& f : files) remove(f.c_str());
    remove(tmp.c_str());
    return "";
}

int main(int argc, char** argv) {
    av_log_set_level(getenv("VERBOSE") ? AV_LOG_WARNING : AV_LOG_FATAL);
    bool ok = true;
    for (int i = 1; i < argc; i++) {
        const std::string path = argv[i], name = path.substr(path.rfind('/') + 1);
        std::string why, notes;
        try {
            const auto s = load(path);
            if (s->videoParams()->codec_id != AV_CODEC_ID_H264 || name == "rot90.mp4" || name == "insert.mp4" || name.starts_with("size_")) continue;
            for (Container c : {Container::Mp4, Container::Mkv})
                if (why.empty() && problemOf(*s, {{s, 0, s->frameCount() - 1}}, c, false).empty()) why = check(s, c, name, notes);
        } catch (const std::exception& e) {
            why = e.what();
        }
        ok &= why.empty();
        printf("%s %-22s%s %s\n", why.empty() ? "ok  " : "FAIL", name.c_str(), notes.c_str(), why.c_str());
        fflush(stdout);
    }
    return ok ? 0 : 1;
}
