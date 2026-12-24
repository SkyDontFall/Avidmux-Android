// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of exports with the phone's decoder: decoder_test <clip>... FFmpeg's stands in for it and lays out its
// pictures as phones do. Every way from there to the encoder must give the same file as FFmpeg's own layout.
#include "helpers.h"
#include "reencode.h"

namespace {

std::vector<int64_t> packets(const Source& main, const std::vector<Segment>& segments, VideoEncoding e, bool phones) {
    const std::string path = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/dec_" + std::to_string(getpid());
    const int fd = open(path.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
    std::vector<int64_t> result;
    std::string problem;
    try {
        e.phoneDecoder = phones;
        reencodeSegments(main, segments, {}, 0, Container::Mkv, fd, nullptr, {}, {}, e);
        Source made(fd, nullptr);
        const auto hashes = videoPacketHashes(made, 0, made.frameCount() - 1);
        result.assign(hashes.begin(), hashes.end());
    } catch (const std::exception& error) {
        problem = error.what();
    }
    close(fd);
    remove(path.c_str());
    if (!problem.empty()) throw Error(problem);
    return result;
}

std::string test(const std::string& path) {
    const SourcePtr clip = load(path);
    const int last = clip->frameCount() - 1, part = std::min(last, 11);
    {
        FrameDecoder decoder(*clip, 1, true);
        const int given = decoder.get(0)->format;
        if (given == decoder.planes()) return "";
        if (given != AV_PIX_FMT_NV12 && given != AV_PIX_FMT_P010) throw Error("a layout that no phone uses");
    }
    if (const std::string d = phoneDecoderDifference({{clip, 0, last}}, nullptr); !d.empty()) throw Error(d);
    const SourcePtr upright = load(path.substr(0, path.find_last_of("/\\") + 1) + "rot90.mp4");
    // Out of order, so that the decoder has to jump.
    const std::vector<Segment> own = {{clip, last - part, last}, {clip, 0, part}}, inserted = {{upright, 0, 3}, {clip, 0, part}};
    const auto with = [](Encoder encoder, int side = 0) { VideoEncoding e; e.encoder = encoder, e.effort = 0, e.side = side; return e; };
    const struct { const char* name; const Source& main; const std::vector<Segment>& segments; VideoEncoding e; } ways[] = {
        {"as it is", *clip, own, with(Encoder::PhoneH264)},
        {"in planes", *clip, own, with(Encoder::X264)},
        {"with the bits of the video", *clip, own, with(Encoder::SvtAv1)},
        {"smaller", *clip, own, with(Encoder::PhoneH264, 180)},
        {"between black bars", *upright, inserted, with(Encoder::PhoneH264)}};
    for (auto& way : ways)
        if (packets(way.main, way.segments, way.e, false) != packets(way.main, way.segments, way.e, true)) throw Error(std::string("differs ") + way.name);
    return std::to_string(std::size(ways)) + " ways";
}

}  // namespace

int main(int argc, char** argv) {
    av_log_set_level(getenv("VERBOSE") ? AV_LOG_WARNING : AV_LOG_FATAL);
    putenv(const_cast<char*>("SVT_LOG=1"));
    bool ok = true;
    for (int i = 1; i < argc; i++) {
        const std::string path = argv[i], name = path.substr(path.find_last_of("/\\") + 1);
        std::string note, state = "FAIL";
        try {
            note = test(path);
            state = note.empty() ? "n/a " : "ok  ";
        } catch (const std::exception& e) {
            note = e.what();
            ok = false;
        }
        printf("%s %-24s %s\n", state.c_str(), name.c_str(), note.c_str());
        fflush(stdout);
    }
    return ok ? 0 : 1;
}
