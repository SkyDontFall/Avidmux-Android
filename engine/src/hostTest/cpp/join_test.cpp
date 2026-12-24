// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of edits with many cuts: join_test <clip>...
#include <algorithm>
#include <cstdio>
#include <cstring>
#include <string_view>
#include <unordered_set>

#include "helpers.h"
#include "reencode.h"

/** Compares raw sound by its bytes: except at the cuts, each short run of them must come from the source. */
static std::string rawProblem(const SourcePtr& from, const SourcePtr& to, int track, size_t cuts) {
    constexpr size_t RUN = 96;
    auto bytes = [&](const SourcePtr& s) {
        std::string all;
        auto packets = SoundPackets::of(s, track);
        packets->seek(0, INT64_MAX);
        for (PacketPtr pkt = newPacket(); packets->next(pkt.get()); av_packet_unref(pkt.get()))
            all.append(reinterpret_cast<const char*>(pkt->data), pkt->size);
        return all;
    };
    const std::string source = bytes(from), result = bytes(to);
    const auto* par = from->soundStream(track)->codecpar;
    const size_t frame = par->ch_layout.nb_channels * std::max(1, av_get_bits_per_sample(par->codec_id) / 8);
    std::unordered_set<std::string_view> known;
    for (size_t i = 0; i + RUN <= source.size(); i += frame) known.insert(std::string_view(source).substr(i, RUN));
    size_t unknown = 0;
    for (size_t i = 0; i + RUN <= result.size(); i += RUN) unknown += !known.contains(std::string_view(result).substr(i, RUN));
    return result.empty() ? "there is no sound" : unknown > cuts ? "sound was changed" : "";
}

static bool test(const std::string& path) {
    const std::string name = path.substr(path.rfind('/') + 1);
    if (name == "rot90.mp4" || name.starts_with("size_")) {
        printf("n/a  %-22s barcode turned, or nothing new\n", name.c_str());
        return true;
    }
    const auto s = load(path);
    const auto all = codes(*s);
    const int tracks = audioTracks(*s), n = s->frameCount();
    const double fps = name == "insert.mp4" ? 30 : 25;

    // One group of pictures at a time, jumping around in the file.
    std::vector<Segment> groups, exact;
    const auto &st = s->joinStarts(), &en = s->copyEnds();
    for (int i = 0; i < 24; i++) {
        const int a = st[(i * 3 + i / 5) % st.size()];
        groups.push_back({s, a, *std::lower_bound(en.begin(), en.end(), a)});
    }
    // Where every frame is a group of its own, take as many as in the other list.
    const bool single = static_cast<int>(st.size()) == n;
    for (int i = 0; i < 24; i++) {
        const int a = (i * 53 + 7) % (n - 45);
        exact.push_back({s, a, a + 19 + i % 7});
    }
    if (single) groups = exact;

    bool ok = true;
    char line[200];
    std::string notes;
    for (Container c : {Container::Mp4, Container::Mkv, Container::Mov, Container::Ts, Container::Mpg, Container::Flv})
        for (bool copy : {true, false}) {
            if (copy ? !pictureProblem(*s, c).empty() : !encodeProblem(c).empty()) continue;
            if (c == Container::Flv && tracks > 1) continue;  // the app says that these hold only one
            const auto& segments = copy ? groups : exact;
            const std::string tmp = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/join_" + name +
                                    (copy ? "_c." : "_r.") + label(c);
            std::string why;
            if (!problemOf(*s, segments, c, !copy).empty() || (!copy && !tracks)) continue;
            try {
                int fd = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
                if (copy) copySegments(segments, tracksOf(*s), 0, c, fd, nullptr);
                else reencodeSegments(*s, segments, tracksOf(*s), 0, c, fd, nullptr);
                const auto opened = std::make_shared<Source>(fd, nullptr);
                const Source& r = *opened;
                close(fd);

                std::vector<int> want, starts;
                std::vector<int64_t> packets;
                for (auto& g : segments) {
                    starts.push_back(static_cast<int>(want.size()));
                    want.insert(want.end(), all.begin() + g.first, all.begin() + g.last + 1);
                    if (!copy) continue;
                    auto h = videoPacketHashes(*s, g.first, g.last);
                    packets.insert(packets.end(), h.begin(), h.end());
                }
                const auto shown = codes(r);
                if (shown != want) why = "wrong frames";
                else if (copy && packets != videoPacketHashes(r, 0, r.frameCount() - 1)) why = "packets differ";
                else if (isMp4(c) && !indexFirst(tmp)) why = "the index is not at the start";
                else if (audioTracks(r) != tracks) why = "audio tracks lost";
                for (int t = 0; why.empty() && t < tracks; t++) {
                    // Compared with the source, whose own encoder delay is not our doing.
                    const auto id = s->soundStream(t)->codecpar->codec_id;
                    const bool uneven = id == AV_CODEC_ID_VORBIS || id == AV_CODEC_ID_EAC3;
                    const auto own = syncErrors(*s, fps, all, t, {}, false);
                    double worst[2] = {};
                    for (bool continuous : {false, true}) {
                        const auto e = syncErrors(r, fps, shown, t, starts, continuous);
                        if (name == "insert.mp4" || (copy && st.size() < 3)) continue;  // too few beeps away from the cuts
                        if (e.size() < 8) why = "only " + std::to_string(e.size()) + " beeps";
                        else worst[continuous] = std::max(e.back() - own[own.size() / 2], own[own.size() / 2] - e[0]);
                    }
                    snprintf(line, sizeof line, " %s/%s %.0f %.0f", copy ? "copy" : "exact", muxerName(c),
                             worst[0] * 1000, worst[1] * 1000);
                    notes += line;
                    // Files shorten the last packet of a track, which only Vorbis and E-AC-3 cannot make up for by its size.
                    if (worst[0] >= 0.05 || worst[1] >= (uneven ? 0.075 : 0.05)) why = "sound is off:" + std::string(line);
                    // Every packet must come from the source. Files pack raw sound as they like.
                    if (!strncmp(avcodec_get_name(s->soundStream(t)->codecpar->codec_id), "pcm_", 4)) {
                        if (why.empty()) why = rawProblem(s, opened, t, segments.size());
                        continue;
                    }
                    auto from = audioPacketHashes(s, t);
                    std::sort(from.begin(), from.end());
                    for (auto h : audioPacketHashes(opened, t))
                        if (!std::binary_search(from.begin(), from.end(), h)) why = "sound was changed";
                }
            } catch (const std::exception& e) {
                why = e.what();
            }
            if (why.empty()) remove(tmp.c_str());
            else printf("FAIL %-22s %s %s\n", name.c_str(), tmp.substr(tmp.rfind('/')).c_str(), why.c_str());
            ok &= why.empty();
        }

    // Cancelling while the index moves to the front.
    if (problemOf(*s, groups, Container::Mp4, false).empty()) {
        FILE* f = tmpfile();
        bool moving = false, stopped = false;
        try {
            copySegments(groups, tracksOf(*s), 0, Container::Mp4, fileno(f), [&](double p) { return !(moving = p > 0.65); });
        } catch (const Cancelled&) {
            stopped = moving;
        }
        fclose(f);
        if (!stopped) printf("FAIL %-22s could not be cancelled at the end\n", name.c_str()), ok = false;
    }
    if (ok) printf("ok   %-22s sound off by (ms)%s\n", name.c_str(), notes.c_str());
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
