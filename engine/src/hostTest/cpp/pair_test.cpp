// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of lossless joins of different files: pair_test <clip>... Each is joined with the clip
// "first" of its codec, back and forth.
#include "helpers.h"
#include "join.h"
#include "remux.h"

/** The part of the message that names the property, for the clips that must be refused. */
static const char* expected(const std::string& name) {
    static const std::pair<const char*, const char*> all[] = {
        {"size", "the resolution is 640×352 instead of 640×360"}, {"format", "the video format is HEVC instead of H.264"},
        {"color", "the color matrix is bt709 instead of unknown"}, {"range", "the brightness range is full instead of limited"},
        {"depth", "the bit depth is 10 instead of 8"}, {"profile", "the video profile is Main instead of High"},
        {"shape", "the pixel shape is"}, {"rotation", "the rotation is 270° instead of 0°"}};
    for (auto& [key, text] : all)
        if (name.starts_with(std::string("other_") + key)) return text;
    return nullptr;
}

/** Why the sound cannot be copied, for the clips where only the sound does not fit. */
static const char* expectedSound(const std::string& name) {
    static const std::pair<const char*, const char*> all[] = {
        {"rate", "The parts have different sound: the sound's sample rate is 44100 Hz instead of 48000 Hz."},
        {"layout", "The parts have different sound: the sound's channel layout is mono instead of stereo."},
        {"sound", "The parts have different sound: the sound format is AC3 instead of AAC."},
        {"number", "Some parts have no sound and need silence."}};
    for (auto& [key, text] : all)
        if (name.starts_with(std::string("other_") + key)) return text;
    return "";
}

static std::string checkJoin(const std::string& tmp, const std::vector<Segment>& segments, Container c, bool sets, bool copy, double& worst) {
    int fd = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
    copySegments(segments, tracksOf(*(segments[0].source->soundTracks() ? segments[0] : segments[1]).source, copy), 0, c, fd, nullptr);
    Source r(fd, nullptr);
    close(fd);
    std::vector<int> want, starts;
    std::vector<int64_t> packets;
    for (auto& g : segments) {
        const auto all = codes(*g.source);
        starts.push_back(static_cast<int>(want.size()));
        want.insert(want.end(), all.begin() + g.first, all.begin() + g.last + 1);
        auto h = videoPacketHashes(*g.source, g.first, g.last);
        packets.insert(packets.end(), h.begin(), h.end());
    }
    const auto shown = codes(r);  // reports decoder errors
    if (shown != want) return "wrong frames";
    if (packets != videoPacketHashes(r, 0, r.frameCount() - 1)) return "packets differ";
    const uint32_t tag = r.video()->codecpar->codec_tag;
    // Android finds no video under avc3. FFmpeg writes hev1 unless the first file says hvc1.
    const bool hevc = r.video()->codecpar->codec_id == AV_CODEC_ID_HEVC;
    const bool hvc1 = !sets && segments[0].source->video()->codecpar->codec_tag == MKTAG('h', 'v', 'c', '1');
    if (c == Container::Mp4 && tag != (!hevc ? MKTAG('a', 'v', 'c', '1') : hvc1 ? MKTAG('h', 'v', 'c', '1') : MKTAG('h', 'e', 'v', '1')))
        return std::string("wrong tag ") + av_fourcc2str(tag);
    if (hasHeader(c) && sets != r.setsChange()) return "parameter sets are not where they should be";
    // A decoder that starts at any keyframe must find its parameter sets there.
    if (sets) {
        FrameDecoder d(r, 1);
        for (int n : r.joinStarts())
            if (readBarcode(d.get(r.frameCount() - 1)) != want.back() || readBarcode(d.get(n)) != want[n]) return "seeking shows wrong frames";
        if (d.errors()) return "decoder errors after seeking";
    }
    for (int i = 0; i + 1 < r.frameCount(); i++)
        if (std::abs((r.frame(i + 1).pts - r.frame(i).pts) * av_q2d(r.video()->time_base) - 0.04) > 0.0015) return "uneven frame times";
    for (bool continuous : {false, true})
        for (double e : syncErrors(r, 25, shown, 0, starts, continuous)) worst = std::max(worst, std::abs(e));
    if (worst >= 0.05) return "sound is off by " + std::to_string(worst);
    return "";
}

static bool test(const std::string& path) {
    const std::string name = path.substr(path.rfind('/') + 1), folder = path.substr(0, path.rfind('/') + 1);
    if (name.find("_first") != std::string::npos) {
        printf("n/a  %-22s the others are joined to it\n", name.c_str());
        return true;
    }
    const auto first = load(folder + (name.starts_with("hevc") ? "hevc" : "h264") + "_first.mp4"), other = load(path);
    const std::string problem = joinProblem(*first, *other);
    if (const char* reason = expected(name)) {
        const bool right = problem.starts_with(reason);
        printf("%s %-22s %s\n", right ? "ok  " : "FAIL", name.c_str(), problem.c_str());
        return right;
    }
    std::string why = problem;
    const bool sets = name.find("_sets") != std::string::npos;
    if (why.empty() && needsSetsInStream(*first, *other) != sets) why = "parameter sets compared wrongly";
    const std::string sound = expectedSound(name);
    double worst = 0;
    const std::string tmp = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/pair_" + name;
    const std::vector<Segment> there{{first, 30, 89}, {other, 0, 99}, {first, 0, 29}, {other, 60, 99}, {first, 60, 99}};
    const std::vector<Segment> back{{other, 0, 59}, {first, 0, 99}, {other, 30, 99}};
    for (Container c : {Container::Mp4, Container::Mkv, Container::Mov, Container::Ts, Container::Flv}) {
        for (auto* segments : {&there, &back}) {
            if (!why.empty()) break;
            if (segments == &there) {
                const std::string is = problemOf(*first, *segments, c, false);
                // FLV files cannot even hold the sound of one of them.
                if (c == Container::Flv ? is.empty() != sound.empty() : is != sound) why = "wrong reason for the sound: " + is;
                if (!why.empty()) break;
            }
            const std::string file = tmp + (segments == &there ? "_1." : "_2.") + label(c);
            try {
                why = checkJoin(file, *segments, c, sets, sound.empty(), worst);
                // A result that changes its parameter sets on the way can be edited again.
                if (why.empty() && sets && segments == &there) {
                    const auto again = load(file);
                    why = checkJoin(file + ".again.mp4", {{again, 60, 159}, {first, 30, 59}, {again, 0, 89}}, Container::Mp4, true, true, worst);
                    if (!why.empty()) why = "again: " + why;
                    else remove((file + ".again.mp4").c_str());
                }
            } catch (const std::exception& e) {
                why = e.what();
            }
            if (why.empty()) remove(file.c_str());
            else why = file.substr(file.rfind('/')) + " " + why;
        }
    }
    printf("%s %-22s sound off by %.0f ms %s%s\n", why.empty() ? "ok  " : "FAIL", name.c_str(), worst * 1000,
           sound.empty() ? "" : "converted ", why.c_str());
    return why.empty();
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
