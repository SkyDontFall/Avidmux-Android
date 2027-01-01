// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of the file types that only outputs have in common, and of a new look without re-encoding:
// output_test <clip>... Copies a part of each clip into each type that can hold it, and encodes a short part for each.
#include <set>

#include "helpers.h"
#include "reencode.h"
#include "render.h"

static const std::vector<Container> TYPES = {Container::Mov, Container::Ts,      Container::Mpg,
                                             Container::Flv, Container::RawH264, Container::RawHevc};

static std::string g_tmp;

/** The types that must take the video of a clip without re-encoding. All others must refuse it. */
static std::set<Container> takenBy(AVCodecID codec, bool turned) {
    using enum Container;
    switch (codec) {
        // TS and FLV files cannot say that a video is turned.
        case AV_CODEC_ID_H264: return turned ? std::set{Mov, RawH264} : std::set{Mov, Ts, Flv, RawH264};
        case AV_CODEC_ID_HEVC: return {Mov, Ts, Flv, RawHevc};
        case AV_CODEC_ID_MPEG1VIDEO: case AV_CODEC_ID_MPEG2VIDEO: return {Mov, Ts, Mpg};
        case AV_CODEC_ID_MPEG4: return {Mov, Ts};
        case AV_CODEC_ID_AV1: case AV_CODEC_ID_VP9: case AV_CODEC_ID_FLV1: return {Flv};
        case AV_CODEC_ID_DNXHD: case AV_CODEC_ID_MJPEG: case AV_CODEC_ID_MSMPEG4V3: case AV_CODEC_ID_PRORES: return {Mov};
        default: return {};
    }
}

/** The number in a frame whose pixels were turned clockwise by this much. */
static int readTurned(const AVFrame* f, int turned) {
    if (!turned) return readBarcode(f);
    FramePtr back = newFrame();
    const bool side = turned % 180;
    const int bytes = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(f->format))->comp[0].step;
    back->format = f->format;
    back->width = side ? f->height : f->width;
    back->height = side ? f->width : f->height;
    check(av_frame_get_buffer(back.get(), 0), "frame");
    rotatePixels(f->data[0], f->linesize[0], f->width, f->height, back->data[0], back->linesize[0], bytes, 360 - turned);
    return readBarcode(back.get());
}

static std::vector<int> codesOf(const Source& s, int turned = 0) {
    FrameDecoder d(s);
    std::vector<int> v;
    for (int i = 0; i < s.frameCount(); i++) v.push_back(readTurned(d.get(i), turned));
    if (d.errors()) throw Error(std::to_string(d.errors()) + " decoder errors");
    return v;
}

/** The numbers in a file without times, as plain FFmpeg decodes it. This engine must refuse it. */
static std::vector<int> rawCodes(const std::string& path, int turned) {
    if (const auto problem = problemIn([&] { load(path); }); problem.find("raw stream") == std::string::npos)
        throw Error("a raw stream should be refused, but: " + problem);
    AVFormatContext* f = nullptr;
    check(avformat_open_input(&f, path.c_str(), nullptr, nullptr), "raw stream");
    const std::unique_ptr<AVFormatContext, void (*)(AVFormatContext*)> close(f, [](AVFormatContext* c) { avformat_close_input(&c); });
    check(avformat_find_stream_info(f, nullptr), "raw stream");
    if (f->nb_streams != 1) throw Error("a raw stream has " + std::to_string(f->nb_streams) + " tracks");
    const AVCodec* codec = avcodec_find_decoder(f->streams[0]->codecpar->codec_id);
    CodecPtr c(avcodec_alloc_context3(codec));
    check(avcodec_parameters_to_context(c.get(), f->streams[0]->codecpar), "decoder");
    check(avcodec_open2(c.get(), codec, nullptr), "decoder");
    std::vector<int> v;
    PacketPtr p = newPacket();
    FramePtr frame = newFrame();
    for (bool more = true; more;) {
        more = av_read_frame(f, p.get()) >= 0;
        check(avcodec_send_packet(c.get(), more ? p.get() : nullptr), "raw stream");
        while (avcodec_receive_frame(c.get(), frame.get()) >= 0) {
            if (frame->decode_error_flags || frame->flags & AV_FRAME_FLAG_CORRUPT) throw Error("decoder errors in the raw stream");
            v.push_back(readTurned(frame.get(), turned));
        }
        av_packet_unref(p.get());
    }
    return v;
}

template <class F>
static std::shared_ptr<Source> written(Container c, F write) {
    int out = open(g_tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
    try {
        write(out);
        auto s = isRaw(c) ? nullptr : std::make_shared<Source>(out, nullptr);
        close(out);
        return s;
    } catch (...) {
        close(out);
        throw;
    }
}

/** What the app would do with the sound: copied where possible, else converted. */
static std::vector<SoundTrack> soundFor(const Source& s, const Segment& part, Container c, bool exact) {
    if (isRaw(c)) return {};
    auto tracks = tracksOf(s), converted = tracksOf(s, false);
    if (c == Container::Flv && tracks.size() > 1) tracks.resize(1);
    for (size_t i = 0; i < tracks.size(); i++) {
        if (copyProblem(tracks[i], Layout::of({part}, s.video()->time_base), c, exact).empty()) continue;
        tracks[i] = converted[i];
        if (!canHold(c, AV_CODEC_ID_AAC)) tracks[i].codec = SoundCodec::Mp3, tracks[i].rate = 48000, tracks[i].bitrate = 192000;
    }
    return tracks;
}

static std::string compareTimes(const Source& s, int first, const Source& r) {
    for (int i = 0; i < r.frameCount(); i++) {
        const double e = (s.frame(first + i).pts - s.frame(first).pts) * av_q2d(s.video()->time_base) -
                         (r.frame(i).pts - r.frame(0).pts) * av_q2d(r.video()->time_base);
        if (std::abs(e) > 0.0011) return "frame " + std::to_string(i) + " moved by " + std::to_string(e) + " s";
    }
    return "";
}

static std::string compareSound(const Source& s, int first, int firstCode, const Source& r, size_t tracks, double& worst) {
    if (size_t(audioTracks(r)) != tracks) return std::to_string(audioTracks(r)) + " audio tracks instead of " + std::to_string(tracks);
    for (int t = 0; t < int(tracks); t++) {
        int n = 0;
        const double e = worstSyncError(r, t, 0, firstCode, &n) - worstSyncError(s, t, first, firstCode, nullptr);
        if (n < r.frameCount() / 25 - 1) return "only " + std::to_string(n) + " beeps";
        if (std::abs(e) > std::abs(worst)) worst = e;
        if (std::abs(e) >= 0.05) return "sound is off by " + std::to_string(e) + " s";
    }
    return "";
}

/** What the pictures need to be shown in the right colors. */
static std::string compareColors(const Source& s, const Source& r) {
    const auto *a = s.videoParams(), *b = r.videoParams();
    // Without a word about the range, players take the limited one.
    const bool sameRange = (a->color_range == AVCOL_RANGE_JPEG) == (b->color_range == AVCOL_RANGE_JPEG);
    if (a->color_trc != b->color_trc || a->color_primaries != b->color_primaries || a->color_space != b->color_space || !sameRange)
        return "the colors are described differently: " + std::to_string(b->color_range) + "/" + std::to_string(b->color_space) + "/" +
               std::to_string(b->color_primaries) + "/" + std::to_string(b->color_trc) + " instead of " + std::to_string(a->color_range) + "/" +
               std::to_string(a->color_space) + "/" + std::to_string(a->color_primaries) + "/" + std::to_string(a->color_trc);
    return "";
}

static bool same(AVRational a, AVRational b) { return std::abs(av_q2d(a) / av_q2d(b) - 1) < 0.005; }

static std::string testCopy(const SourcePtr& s, const std::vector<int>& all, Container c, int first, int last, double& worst) {
    const Segment part{s, first, last};
    const auto tracks = soundFor(*s, part, c, false);
    const auto r = written(c, [&](int out) { copySegments({part}, tracks, 0, c, out, nullptr); });
    const std::vector want(all.begin() + first, all.begin() + last + 1);
    if (!r) return rawCodes(g_tmp, 0) == want ? "" : "wrong frames";
    if (codesOf(*r) != want) return "wrong frames";
    if (videoPacketHashes(*s, first, last) != videoPacketHashes(*r, 0, r->frameCount() - 1)) return "packets differ from the source";
    if (r->rotation() != s->rotation()) return "rotation lost";
    if (!same(pixelAspect(*r), pixelAspect(*s))) return "shape of the pixels lost";
    if (r->bitDepth() != s->bitDepth()) return "bit depth changed";
    if (auto why = compareColors(*s, *r); !why.empty()) return why;
    if (auto why = compareTimes(*s, first, *r); !why.empty()) return why;
    return compareSound(*s, first, all[first], *r, tracks.size(), worst);
}

static std::string testEncode(const SourcePtr& s, const std::vector<int>& all, Container c, double& worst) {
    const int n = s->frameCount(), first = n / 3 + 1, last = std::min(n - 1, first + 29);
    const Segment part{s, first, last};
    const auto tracks = soundFor(*s, part, c, true);
    const auto r = written(c, [&](int out) { reencodeSegments(*s, {part}, tracks, 0, c, out, nullptr); });
    const std::vector want(all.begin() + first, all.begin() + last + 1);
    const int turned = storesLook(c) ? 0 : s->rotation();
    if (!r) return rawCodes(g_tmp, turned) == want ? "" : "wrong frames";
    if (codesOf(*r, turned) != want) return "wrong frames";
    if (r->rotation() != s->rotation() - turned) return "rotation is wrong";
    const AVRational aspect = pixelAspect(*s);
    if (!same(pixelAspect(*r), turned % 180 ? av_inv_q(aspect) : aspect)) return "shape of the pixels is wrong";
    if (auto why = compareTimes(*s, first, *r); !why.empty()) return why;
    return compareSound(*s, first, all[first], *r, tracks.size(), worst);
}

/** Turns and reshapes the picture without encoding, then uses the result, whose video itself knows nothing of that. */
static std::string testLook(const SourcePtr& s, const std::vector<int>& all) {
    const auto size = s->videoParams();
    double unused = 0;
    for (Container c : {Container::Mp4, Container::Mov, Container::Mkv}) {
        const int first = s->copyStarts().front(), last = s->copyEnds().back();
        const Segment part{s, first, last};
        if (!pictureProblem(*s, c).empty()) continue;
        for (int turn : {0, 90, 180, 270}) {
            const std::string what = std::string(label(c)) + " turned by " + std::to_string(turn) + ": ";
            const Look look{turn, turn == 180 ? AVRational{0, 1} : AVRational{4, 3}};
            const auto r = written(c, [&](int out) { copySegments({part}, {}, 0, c, out, nullptr, look); });
            if (codesOf(*r) != std::vector(all.begin() + first, all.begin() + last + 1)) return what + "wrong frames";
            const int total = (s->rotation() + turn) % 360;
            if (r->rotation() != total) return what + "is turned by " + std::to_string(r->rotation());
            const bool side = total % 180;
            const AVRational pixel = pixelAspect(*r);
            const double w = size->width * av_q2d(pixel), h = size->height, shape = side ? h / w : w / h;
            if (look.shape.num ? std::abs(shape / (4 / 3.) - 1) > 0.005 : !same(pixel, pixelAspect(*s))) return what + "has the shape " + std::to_string(shape);
            if (turn != 90) continue;
            const std::vector<int> now(all.begin() + first, all.begin() + last + 1);
            const std::string kept = g_tmp;
            g_tmp += ".again";
            std::string why = testCopy(r, now, c, 0, r->frameCount() - 1, unused);
            if (why.empty() && canHold(Container::Ts, size->codec_id) && pictureProblem(*r, Container::Ts).empty()) why = "TS should have been refused";
            if (why.empty()) why = testEncode(r, now, Container::Ts, unused);
            remove(g_tmp.c_str());
            g_tmp = kept;
            if (!why.empty()) return what + "used again: " + why;
        }
    }
    return "";
}

static bool test(const std::string& path) {
    const std::string name = path.substr(path.rfind('/') + 1);
    g_tmp = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/output_" + name;
    const auto s = load(path);
    const auto all = codesOf(*s);
    const auto &st = s->copyStarts(), &en = s->copyEnds();
    bool ok = true;
    double worst = 0;
    std::string copied, encoded;
    auto say = [&](Container c, const char* what, const std::string& why) {
        ok = false;
        printf("FAIL %-22s %s %s: %s\n", name.c_str(), label(c), what, why.c_str());
    };
    for (Container c : TYPES) {
        if (const char* only = getenv("ONLY"); only && strcmp(only, label(c))) continue;
        std::string why = pictureProblem(*s, c);
        if (why.empty() != (takenBy(s->videoParams()->codec_id, s->rotation()).count(c) > 0)) say(c, "copied", why.empty() ? "should have been refused" : "refused: " + why);
        if (why.empty()) {
            copied += std::string(" ") + label(c);
            why = problemIn([&] {
                auto p = testCopy(s, all, c, st.front(), en[en.size() / 2], worst);
                if (p.empty()) p = testCopy(s, all, c, st[st.size() > 1], en.back(), worst);
                if (!p.empty()) throw Error(p);
            });
            if (!why.empty()) say(c, "copied", why);
        } else if (canHold(c, s->videoParams()->codec_id)) {
            printf("note %-22s %s\n", name.c_str(), why.c_str());
        }
        if (!encodeProblem(c).empty()) continue;
        why = problemIn([&] { if (auto p = testEncode(s, all, c, worst); !p.empty()) throw Error(p); });
        if (!why.empty()) say(c, "encoded", why);
    }
    if (const auto why = problemIn([&] { if (auto p = testLook(s, all); !p.empty()) throw Error(p); }); !why.empty()) say(Container::Mp4, "look", why);
    if (ok) remove(g_tmp.c_str());
    if (ok) printf("ok   %-22s worst sync change %+.1f ms, copied into%s\n", name.c_str(), worst * 1000, copied.empty() ? " none" : copied.c_str());
    fflush(stdout);
    return ok;
}

int main(int argc, char** argv) {
    av_log_set_level(getenv("VERBOSE") ? AV_LOG_WARNING : AV_LOG_FATAL);
    bool ok = true;
    for (int i = 1; i < argc; i++) try {
            ok &= test(argv[i]);
        } catch (const std::exception& e) {
            printf("FAIL %s %s\n", strrchr(argv[i], '/') + 1, e.what());
            ok = false;
        }
    return ok ? 0 : 1;
}
