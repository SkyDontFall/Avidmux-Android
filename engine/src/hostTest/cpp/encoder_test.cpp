// SPDX-License-Identifier: GPL-3.0-or-later
// Every encoder: the right frames at the right time, and a file that shows what was asked for: codec, size, distance
// of the keyframes, bitrate, bits and colors. Others stand in for those of the phone.
// encoder_test lists the tests, encoder_test <test>... runs them.
#include <filesystem>
#include <map>

#include "helpers.h"
#include "reencode.h"
#include "render.h"

namespace {

const std::string CLIPS = "../../../testclips/out/";
const std::pair<const char*, Encoder> ALL[] = {
    {"phone_h264", Encoder::PhoneH264}, {"phone_hevc", Encoder::PhoneHevc}, {"phone_av1", Encoder::PhoneAv1}, {"phone_vp9", Encoder::PhoneVp9},
    {"x264", Encoder::X264}, {"x265", Encoder::X265}, {"svtav1", Encoder::SvtAv1}, {"vpx", Encoder::Vpx}};

void require(bool good, const std::string& what) {
    if (!good) throw Error(what);
}

std::string tenths(double v) {
    char text[32];
    snprintf(text, sizeof text, "%.1f", v);
    return text;
}

struct Result {
    SourcePtr video;
    int64_t bytes = 0;  // of the picture
    double seconds = 0;
    double rate() const { return 8 * double(bytes) / seconds; }
};

int number = 0;

Result encoded(const Source& main, const std::vector<Segment>& segments, Container c, const VideoEncoding& e, bool sound = true) {
    const std::string path = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/enc_" + std::to_string(getpid()) + "_" + std::to_string(number++);
    const int fd = open(path.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
    Result r;
    double last = 0;
    try {
        reencodeSegments(main, segments, sound ? tracksOf(main, false) : std::vector<SoundTrack>(), 0, c, fd, [&](double done) {
            if (done < last) throw Error("the progress goes back from " + std::to_string(last) + " to " + std::to_string(done));
            last = done;
            return true;
        }, {}, {}, e);
        r.video = std::make_shared<Source>(fd, nullptr);
    } catch (...) {
        close(fd);
        remove(path.c_str());
        throw;
    }
    close(fd);
    require(last == 1, "the progress ends at " + std::to_string(last));
    for (auto& p : r.video->packets()) r.bytes += p.size;
    r.seconds = double(r.video->frameEnd(r.video->frameCount() - 1) - r.video->frame(0).pts) * av_q2d(r.video->video()->time_base);
    // Windows deletes it when nobody reads it any more.
    static std::vector<std::string> old;
    old.push_back(path);
    atexit([] { for (auto& f : old) remove(f.c_str()); });
    return r;
}

double at(const Source& s, int n) { return double(s.frame(n).pts) * av_q2d(s.video()->time_base); }

/** The longest time between keyframes in seconds. Also checks that a lossless cut is possible at each of them. */
double longestGroup(const Source& s) {
    double longest = 0, last = at(s, 0);
    size_t keys = 0;
    for (int n = 0; n < s.frameCount(); n++) {
        if (!(s.frame(n).startable())) continue;
        keys++;
        longest = std::max(longest, at(s, n) - last);
        last = at(s, n);
    }
    require(s.joinStarts().size() == keys, "only " + std::to_string(s.joinStarts().size()) + " of " + std::to_string(keys) + " keyframes can follow a cut");
    return std::max(longest, double(s.frameEnd(s.frameCount() - 1)) * av_q2d(s.video()->time_base) - last);
}

/** Two parts of one video with another one between them, in every file type that can hold them. */
std::string frames(Encoder e) {
    int files = 0;
    double worst = 0;
    const auto clip = load(CLIPS + "insert.mp4");
    for (const char* name : {"h264_bf.mp4", "vfr.mp4", "rot90.mp4", "hdr10.mkv"}) {
        const auto s = load(CLIPS + name);
        const auto all = codes(*s);
        const int n = s->frameCount();
        const std::vector<Segment> parts = {{s, 11, 47}, {clip, 3, 20}, {s, n - 60, n - 2}};
        const std::vector<int> first(all.begin() + 11, all.begin() + 48), last(all.end() - 60, all.end() - 1);
        for (Container c : {Container::Mp4, Container::Mkv, Container::Mov, Container::Ts, Container::Flv}) {
            VideoEncoding encoding;
            encoding.encoder = e;
            encoding.effort = 0;
            const std::string what = std::string(name) + " in " + label(c) + ": ";
            const bool fits = canHold(c, codecOf(e));
            require(encodeProblem(*s, c, encoding).empty() == fits, what + "problem: " + encodeProblem(*s, c, encoding));
            if (!fits) {
                require(!problemIn([&] { encoded(*s, parts, c, encoding); }).empty(), what + "is made although it cannot be");
                continue;
            }
            // One clip is enough for the less usual types.
            if (name != std::string("h264_bf.mp4") && c != Container::Mp4 && c != Container::Mkv) continue;
            const Result r = encoded(*s, parts, c, encoding);
            require(r.video->videoParams()->codec_id == codecOf(e) && avcodec_get_name(codecOf(e)) == std::string(outputCodec(*s, c, encoding)), what + "wrong codec");
            const auto got = codes(*r.video);
            // The numbers of the other video are not where they were, as it is fitted into the picture.
            require(got.size() == first.size() + 18 + last.size() && std::equal(first.begin(), first.end(), got.begin()) &&
                        std::equal(last.begin(), last.end(), got.end() - long(last.size())), what + "wrong frames");
            const bool rounds = c == Container::Mkv || c == Container::Flv;  // to milliseconds
            double begin = 0;
            for (int k = 0; auto& p : parts) {
                for (int i = p.first; i <= p.last; i++, k++) {
                    const double off = at(*r.video, k) - at(*r.video, 0) - begin - (at(*p.source, i) - at(*p.source, p.first));
                    require(std::abs(off) < (rounds ? 0.0021 : 0.0011), what + "frame " + std::to_string(k) + " moved by " + std::to_string(off) + " s");
                }
                begin += (p.source->frameEnd(p.last) - p.source->frame(p.first).pts) * av_q2d(p.source->video()->time_base);
            }
            require(std::abs(r.seconds - begin) < 0.0021 || c == Container::Flv || c == Container::Ts, what + "lasts " + std::to_string(r.seconds) + " s");
            require(r.video->rotation() == (storesLook(c) ? s->rotation() : 0), what + "rotation");
            // In the last part, as the sound has gone through both cuts there.
            const int from = int(first.size()) + 18;
            const double sync = worstSyncError(*r.video, 0, from, last[0], nullptr) - worstSyncError(*s, 0, n - 60, last[0], nullptr);
            if (std::abs(sync) > std::abs(worst)) worst = sync;
            require(std::abs(sync) < 0.05, what + "sound is off by " + std::to_string(sync) + " s");
            files++;
        }
    }
    return std::to_string(files) + " files, sound off by " + tenths(worst * 1000) + " ms";
}

/** The size and the distance of the keyframes that the user chose. */
std::string looks(Encoder e) {
    const auto s = load(CLIPS + "h264_bf.mp4"), turned = load(CLIPS + "rot90.mp4"), narrow = load(CLIPS + "size_720x576.mp4");
    std::string note;
    for (double apart : {1., 2., 5.}) {
        VideoEncoding encoding;
        encoding.encoder = e;
        encoding.effort = 0;
        encoding.keyframes = apart;
        encoding.side = 180;
        const Result r = encoded(*s, {{s, 0, s->frameCount() - 1}}, Container::Mp4, encoding);
        const auto* par = r.video->videoParams();
        require(par->width == 320 && par->height == 180, "wrong size " + std::to_string(par->width) + "×" + std::to_string(par->height));
        require(codes(*r.video) == codes(*s), "wrong frames");
        const double longest = longestGroup(*r.video);
        require(longest < apart + 0.001 && longest > apart * 0.5, std::to_string(longest) + " s between keyframes instead of " + std::to_string(apart));
        note += tenths(longest) + " ";
    }
    VideoEncoding encoding;
    encoding.encoder = e;
    encoding.side = 360;
    encoding.effort = 0;
    for (auto& [video, width, height] : {std::tuple{turned, turned->videoParams()->width, turned->videoParams()->height}, {narrow, 450, 360}}) {
        const Result r = encoded(*video, {{video, 0, 20}}, Container::Mkv, encoding);
        const auto* par = r.video->videoParams();
        require(par->width == width && par->height == height, "wrong size " + std::to_string(par->width) + "×" + std::to_string(par->height));
        const double shape = av_q2d(pixelAspect(*r.video)) * width / height, own = av_q2d(pixelAspect(*video)) * video->videoParams()->width / video->videoParams()->height;
        require(std::abs(shape / own - 1) < 0.01, "wrong shape " + std::to_string(shape) + " instead of " + std::to_string(own));
    }
    return note + "s between keyframes";
}

/** Bits, colors and brightness of an HDR video and of one with other colors than usual. */
std::string colors(Encoder e) {
    std::string note;
    for (const char* name : {"hdr10.mkv", "hevc10.ts", "fullrange709.mp4", "size_hlg_1920x1080.mp4", "h264_bf.mp4"}) {
        const auto s = load(CLIPS + name);
        VideoEncoding encoding;
        encoding.encoder = e;
        encoding.effort = 0;
        encoding.side = 360;
        encoding.quality = 3;
        const Result r = encoded(*s, {{s, 0, 9}}, Container::Mkv, encoding);
        const std::string what = std::string(name) + ": ";
        const int bits = knowsTenBits(e) ? s->bitDepth() : 8;
        require(r.video->bitDepth() == bits, what + std::to_string(r.video->bitDepth()) + " bits instead of " + std::to_string(bits));
        // What decoders find in the video itself, which players believe rather than the file.
        FrameDecoder before(*s), after(*r.video);
        const AVFrame *a = before.get(4), *b = after.get(4);
        const bool vp9 = codecOf(e) == AV_CODEC_ID_VP9;
        require(a->colorspace == b->colorspace, what + "matrix " + av_color_space_name(b->colorspace));
        require(isFullRange(a) == isFullRange(b), what + "range");
        require(vp9 || (a->color_primaries == b->color_primaries && a->color_trc == b->color_trc), what + "colors");
        const auto *p = s->videoParams(), *q = r.video->videoParams();
        require(p->color_primaries == q->color_primaries && p->color_trc == q->color_trc && p->color_space == q->color_space, what + "colors in the file");
        for (auto type : {AV_PKT_DATA_MASTERING_DISPLAY_METADATA, AV_PKT_DATA_CONTENT_LIGHT_LEVEL})
            require(!av_packet_side_data_get(p->coded_side_data, p->nb_coded_side_data, type) == !av_packet_side_data_get(q->coded_side_data, q->nb_coded_side_data, type),
                    what + "brightness");
        // The same picture: compared as RGB, so that a wrong matrix or range shows as well.
        const int w = 160, h = 90;
        std::vector<uint8_t> x(w * h * 4), y(w * h * 4);
        renderRgba(a, s->rotation(), x.data(), w * 4, w, h);
        renderRgba(b, r.video->rotation(), y.data(), w * 4, w, h);
        double sum = 0;
        for (size_t i = 0; i < x.size(); i++) sum += std::abs(x[i] - y[i]);
        require(sum / double(x.size()) < 3, what + "pictures differ by " + std::to_string(sum / double(x.size())));
        note += tenths(sum / double(x.size())) + " ";
        const bool warned = !reencodeWarnings(*s, {{s, 0, 9}}, Container::Mkv, encoding).empty();
        require(warned == (bits < s->bitDepth()), what + "warning");
    }
    return note + "of 255 apart";
}

/** A big video that does not name its colors, made so small that players guess other ones. Android needs all three facts. */
std::string unnamedColors(Encoder e) {
    const auto s = load(CLIPS + "encoders/moving.mp4");
    VideoEncoding encoding;
    encoding.encoder = e;
    encoding.effort = 0;
    encoding.quality = 3;
    const int w = 160, h = 90;
    std::string note;
    for (int side : {360, 0}) {
        encoding.side = side;
        const Result r = encoded(*s, {{s, 60, 69}}, Container::Mp4, encoding, false);
        FrameDecoder before(*s), after(*r.video);
        const AVFrame *a = before.get(64), *b = after.get(4);
        require(a->colorspace == AVCOL_SPC_UNSPECIFIED, "the clip names its matrix");
        const AVCodecParameters* p = r.video->videoParams();
        require(b->colorspace == (side ? AVCOL_SPC_BT709 : AVCOL_SPC_UNSPECIFIED), std::string("the matrix is ") + av_color_space_name(b->colorspace));
        require(p->color_space == (side ? AVCOL_SPC_BT709 : AVCOL_SPC_UNSPECIFIED) && p->color_primaries == (side ? AVCOL_PRI_BT709 : AVCOL_PRI_UNSPECIFIED) &&
                    p->color_trc == (side ? AVCOL_TRC_BT709 : AVCOL_TRC_UNSPECIFIED), "colors in the file");
        std::vector<uint8_t> x(w * h * 4), y(w * h * 4);
        renderRgba(a, 0, x.data(), w * 4, w, h);
        renderRgba(b, 0, y.data(), w * 4, w, h);
        double sum = 0;
        for (size_t i = 0; i < x.size(); i++) sum += std::abs(x[i] - y[i]);
        note += tenths(sum / double(x.size())) + " ";
        require(sum / double(x.size()) < 3, "pictures differ by " + note);
    }
    return note + "of 255 apart";
}

VideoEncoding with(Encoder e, int64_t bitrate, bool twoPasses) {
    VideoEncoding encoding;
    encoding.encoder = e;
    encoding.bitrate = bitrate;
    encoding.effort = 0;
    encoding.side = bitrate < 2000000 ? 360 : 720;
    encoding.twoPasses = twoPasses;
    return encoding;
}

/** Within 10 % for 10 seconds or more of moving pictures. */
std::string bitrate(Encoder e, bool twoPasses) {
    const auto s = load(CLIPS + "encoders/moving.mp4");
    std::string note;
    for (int64_t wanted : {700000, 4000000}) {
        require(takesTwoPasses(e, with(e, wanted, false)) == (e == Encoder::X265 || e == Encoder::Vpx), "passes");
        VideoEncoding encoding = with(e, wanted, twoPasses);
        const std::filesystem::path folder = "passes_" + std::to_string(getpid());
        std::filesystem::create_directory(folder);
        encoding.folder = folder.string();
        const Result r = encoded(*s, {{s, 0, s->frameCount() - 1}}, Container::Mp4, encoding);
        std::filesystem::remove_all(folder);
        require(r.video->frameCount() == s->frameCount(), std::to_string(r.video->frameCount()) + " frames");
        const double off = 100 * (r.rate() / double(wanted) - 1);
        note += (off > 0 ? "+" : "") + tenths(off) + " % ";
        require(std::abs(off) <= 10, std::to_string(wanted / 1000) + " kbit/s off by " + tenths(off) + " %");
    }
    return note;
}

std::string once(Encoder e) { return bitrate(e, false); }
std::string twice(Encoder e) { return bitrate(e, true); }

/** Better quality takes more bits, and more effort is allowed to take fewer. */
std::string quality(Encoder e) {
    const auto s = load(CLIPS + "encoders/moving.mp4");
    std::string note;
    double last = 0;
    for (int step = 0; step < 4; step++) {
        VideoEncoding encoding;
        encoding.encoder = e;
        encoding.effort = 0;
        encoding.quality = step;
        encoding.side = 360;
        const Result r = encoded(*s, {{s, 60, 119}}, Container::Mp4, encoding, false);
        require(r.rate() > last * 1.2, "quality " + std::to_string(step) + " has " + std::to_string(r.rate()) + " after " + std::to_string(last));
        last = r.rate();
        note += tenths(last / 1e6) + " ";
    }
    return note + "Mbit/s";
}

/** What must not work, with a reason. */
std::string refusals() {
    const auto s = load(CLIPS + "h264_bf.mp4");
    const std::vector<Segment> all = {{s, 0, 20}};
    const auto problem = [&](Encoder e, bool twoPasses, int64_t rate, Container c = Container::Mp4) {
        return problemIn([&] { encoded(*s, all, c, with(e, rate, twoPasses)); });
    };
    require(problem(Encoder::PhoneHevc, true, 1000000).find("Two passes") == 0, "two passes with the phone's encoder");
    require(problem(Encoder::X264, true, 0).find("Two passes") == 0, "two passes without a bitrate");
    require(problem(Encoder::SvtAv1, false, 0, Container::Ts) == "TS files cannot hold AV1 video. Choose another encoder or file type.", "AV1 in TS");
    require(problem(Encoder::X264, false, 0, Container::RawHevc) == "Raw HEVC files cannot hold H.264 video. Choose another encoder or file type.", "H.264 in raw HEVC");
    require(problem(Encoder::X265, false, 0, Container::Mpg).find("MPG files need MPEG-1") == 0, "HEVC in MPG");
    // Stops at once, also in the first pass.
    for (double when : {0.1, 0.6}) {
        const std::string folder = "passes_" + std::to_string(getpid());
        std::filesystem::create_directory(folder);
        VideoEncoding e = with(Encoder::X264, 1000000, true);
        e.folder = folder;
        FILE* f = tmpfile();
        std::string why = "nothing";
        try {
            reencodeSegments(*s, {{s, 0, s->frameCount() - 1}}, {}, 0, Container::Mkv, fileno(f), [&](double done) { return done < when; }, {}, {}, e);
        } catch (const Cancelled&) {
            why.clear();
        }
        fclose(f);
        std::filesystem::remove_all(folder);
        require(why.empty(), "not cancelled at " + std::to_string(when));
    }
    return "";
}

/** Another app may use the phone's encoder for a moment. That it failed then does not count for good, but that it works does. */
std::string busyEncoder() {
    const auto works = [](const char* preset, int seconds) {
        putenv(const_cast<char*>(preset));
        return canEncode(Encoder::PhoneH264, 640, 360, false, seconds);
    };
    require(!works("PRESET=nothing", FAILURE_SECONDS), "the encoder did not fail");
    require(!works("PRESET=ultrafast", FAILURE_SECONDS), "it is tried again at once");
    require(works("PRESET=ultrafast", 0), "it is not tried again");
    require(works("PRESET=nothing", 0), "it is tried although it works");
    return "";
}

std::map<std::string, std::function<std::string()>> tests() {
    std::map<std::string, std::function<std::string()>> all = {{"refusals", refusals}, {"busy_encoder", busyEncoder}};
    for (auto& [name, e] : ALL) {
        const std::string n = name;
        all[n + "_frames"] = [e] { return frames(e); };
        all[n + "_looks"] = [e] { return looks(e); };
        all[n + "_colors"] = [e] { return colors(e); };
        all[n + "_unnamed_colors"] = [e] { return unnamedColors(e); };
        if (isPhones(e)) continue;
        all[n + "_quality"] = [e] { return quality(e); };
        all[n + "_bitrate"] = [e] { return once(e); };
        if (e == Encoder::X264) all[n + "_passes"] = [e] { return twice(e); };
    }
    return all;
}

}  // namespace

int main(int argc, char** argv) {
    av_log_set_level(getenv("VERBOSE") ? AV_LOG_WARNING : AV_LOG_FATAL);
    putenv(const_cast<char*>("SVT_LOG=1"));
    const auto all = tests();
    if (argc < 2)
        for (auto& [name, f] : all) printf("%s\n", name.c_str());
    bool ok = true;
    for (int i = 1; i < argc; i++) {
        std::string note;
        bool good = true;
        try {
            note = all.at(argv[i])();
        } catch (const std::exception& e) {
            note = e.what();
            good = ok = false;
        }
        printf("%s %-18s %s\n", good ? "ok  " : "FAIL", argv[i], note.c_str());
        fflush(stdout);
    }
    return ok ? 0 : 1;
}
