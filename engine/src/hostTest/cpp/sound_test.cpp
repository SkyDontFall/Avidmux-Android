// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of audio tracks: sound_test <test>... Without names it lists the tests. Results are decoded here with
// FFmpeg alone, not with the engine's own reader.
#include <functional>
#include <map>
#include <random>

#include "helpers.h"
#include "reencode.h"
#include "soundwrite.h"
#ifdef _WIN32
#ifndef NOMINMAX
#define NOMINMAX
#endif
#define PSAPI_VERSION 2
#include <windows.h>
#include <psapi.h>
#else
#include <sys/resource.h>
#endif

namespace {

const std::string CLIPS = "../../../testclips/out/";
const std::string TEMP = getenv("TEMP") ? getenv("TEMP") : "/tmp";
constexpr int64_t MS = 1000000, SECOND = 1000 * MS;

using FilePtr = std::shared_ptr<SoundFile>;

int openFd(const std::string& path, int flags = O_RDONLY) {
    const int fd = open(path.c_str(), flags | O_BINARY, 0644);
    if (fd < 0) throw Error("cannot open " + path);
    return fd;
}

FilePtr loadSound(const std::string& name) {
    const int fd = openFd(name.find('/') == 0 || name.find(':') != std::string::npos ? name : CLIPS + "sounds/" + name);
    auto s = std::make_shared<SoundFile>(fd, nullptr);
    close(fd);
    return s;
}

void require(bool ok, const std::string& what) {
    if (!ok) throw Error(what);
}

std::string ms(double seconds) {
    char s[32];
    snprintf(s, sizeof s, "%.1f ms", seconds * 1000);
    return s;
}

/** A decoded track. Samples are placed by their time stamps, as a player that follows them would. */
struct Decoded {
    int rate = 0;
    double start = 0;                    // seconds
    double worstJump = 0;                // between the time stamps and the count of samples
    std::vector<std::vector<float>> ch;
    double end() const { return start + double(ch.at(0).size()) / rate; }
};

float sampleOf(const AVFrame* f, int c, int i) {
    const bool planar = av_sample_fmt_is_planar(static_cast<AVSampleFormat>(f->format));
    const uint8_t* d = f->extended_data[planar ? c : 0];
    const int at = planar ? i : i * f->ch_layout.nb_channels + c;
    switch (av_get_packed_sample_fmt(static_cast<AVSampleFormat>(f->format))) {
        case AV_SAMPLE_FMT_S16: return float(reinterpret_cast<const int16_t*>(d)[at] / 32768.);
        case AV_SAMPLE_FMT_S32: return float(reinterpret_cast<const int32_t*>(d)[at] / 2147483648.);
        case AV_SAMPLE_FMT_FLT: return reinterpret_cast<const float*>(d)[at];
        default: throw Error("unexpected sample format");
    }
}

Decoded decode(const Media& m, int track) {
    Format f = m.open();
    const int stream = m.soundStream(track)->index;
    AVStream* st = f.ctx->streams[stream];
    const AVCodec* codec = avcodec_find_decoder(st->codecpar->codec_id);
    CodecPtr c(avcodec_alloc_context3(codec));
    check(avcodec_parameters_to_context(c.get(), st->codecpar), "decoder");
    c->pkt_timebase = st->time_base;
    check(avcodec_open2(c.get(), codec, nullptr), "decoder");
    PacketPtr p = newPacket();
    FramePtr fr = newFrame();
    Decoded d;
    for (bool eof = false;;) {
        int err = avcodec_receive_frame(c.get(), fr.get());
        if (err == AVERROR(EAGAIN) && !eof) {
            err = av_read_frame(f.ctx.get(), p.get());
            if (err < 0) eof = true, avcodec_send_packet(c.get(), nullptr);
            else if (p->stream_index == stream) check(avcodec_send_packet(c.get(), p.get()), "decoding");
            av_packet_unref(p.get());
            continue;
        }
        if (err == AVERROR_EOF) break;
        check(err, "decoding");
        const double t = fr->best_effort_timestamp * av_q2d(st->time_base);
        if (d.ch.empty()) {
            d.rate = fr->sample_rate;
            d.start = t;
            d.ch.resize(fr->ch_layout.nb_channels);
        }
        require(int(d.ch.size()) == fr->ch_layout.nb_channels && d.rate == fr->sample_rate, "the format changes on the way");
        const double jump = t - d.end();
        d.worstJump = std::max(d.worstJump, std::abs(jump));
        // Joined copies overlap or leave holes of less than a packet.
        const auto at = std::max<int64_t>(0, std::llrint((t - d.start) * d.rate));
        for (size_t k = 0; k < d.ch.size(); k++) {
            if (std::abs(jump) > 0.002) d.ch[k].resize(at);
            for (int i = 0; i < fr->nb_samples; i++) d.ch[k].push_back(sampleOf(fr.get(), int(k), i));
        }
    }
    require(!d.ch.empty(), "no sound came out");
    return d;
}

double peak(const std::vector<float>& v) {
    float p = 0;
    for (float x : v) p = std::max(p, std::abs(x));
    return p;
}

/** How strong a tone is, as its amplitude. */
double tone(const Decoded& d, int channel, double hz, double from = 0.5, double to = 3.5) {
    double re = 0, im = 0;
    const int64_t a = int64_t(from * d.rate), b = std::min<int64_t>(int64_t(to * d.rate), d.ch[channel].size());
    for (int64_t i = a; i < b; i++) {
        const double w = 2 * M_PI * hz * double(i) / d.rate, window = 0.5 - 0.5 * cos(2 * M_PI * double(i - a) / double(b - a));
        re += d.ch[channel][i] * cos(w) * window;
        im += d.ch[channel][i] * sin(w) * window;
    }
    return 4 * std::hypot(re, im) / double(b - a);
}

/** When beeps start and how high they are. */
struct Beep {
    double at, hz;
};

std::vector<Beep> beepsOf(const Decoded& d, int channel = 0, float loud = 0.1f) {
    std::vector<Beep> all;
    const auto& v = d.ch[channel];
    int64_t last = -d.rate;
    int64_t begun = -1, crossings = 0, crossingsTillLast = 0;
    auto close = [&] {
        if (begun >= 0 && last > begun) all.back().hz = double(crossingsTillLast) / 2 * d.rate / double(last - begun);
    };
    for (int64_t i = 0; i < int64_t(v.size()); i++) {
        if (i && (v[i] > 0) != (v[i - 1] > 0) && begun >= 0 && i - last < d.rate / 200) crossings++;
        if (std::abs(v[i]) <= loud) continue;
        if (i - last > d.rate * 6 / 100) {
            close();
            all.push_back({d.start + double(i) / d.rate, 0});
            begun = i;
            crossings = 0;
        }
        last = i;
        crossingsTillLast = crossings;
    }
    close();
    return all;
}

/** Where each beep of the result has to be, worked out from the edit without the engine's own mapping. */
struct Expected {
    std::vector<double> beeps;
    std::vector<double> cuts;  // near these, a beep may be cut
    double length = 0;
};

double timeOf(const Source& s, int64_t pts) { return pts * av_q2d(s.video()->time_base); }

/** contentAt(source, first) is the time of a segment's first frame counted by what the beeps mark. */
Expected expect(const std::vector<Segment>& segments, double shift, const std::function<double(const Segment&)>& contentAt) {
    Expected e;
    for (auto& g : segments) {
        const double length = timeOf(*g.source, g.source->frameEnd(g.last)) - timeOf(*g.source, g.source->frame(g.first).pts);
        const double from = contentAt(g) - shift, begin = contentAt(g) - timeOf(*g.source, g.source->frame(g.first).pts - g.source->frame(0).pts);
        const double end = begin + timeOf(*g.source, g.source->frameEnd(g.source->frameCount() - 1) - g.source->frame(0).pts);
        for (double k = std::ceil(from - 1e-6); k < from + length - 1e-6; k++)
            if (k > begin - 0.01 && k < end - 0.01) e.beeps.push_back(e.length + k - from);
        e.cuts.push_back(e.length);
        e.length += length;
    }
    e.cuts.push_back(e.length);
    return e;
}

/** The largest error of any beep. Throws if one is missing or was not expected. */
double compare(const Expected& e, const std::vector<Beep>& found, double limit, double hz = 0) {
    double worst = 0;
    auto nearCut = [&](double t, double before) {
        return std::any_of(e.cuts.begin(), e.cuts.end(), [&](double c) { return t > c - before && t < c + 0.15; });
    };
    int checked = 0;
    for (double want : e.beeps) {
        if (nearCut(want, 0.15)) continue;
        double best = 9;
        for (auto& b : found) {
            if (std::abs(b.at - want) < std::abs(best)) best = b.at - want;
            if (std::abs(b.at - want) < limit && hz > 0) require(std::abs(b.hz / hz - 1) < 0.05, "a beep of " + std::to_string(b.hz) + " Hz");
        }
        require(std::abs(best) < limit, "the beep due at " + std::to_string(want) + " s is off by " + ms(best));
        worst = std::max(worst, std::abs(best));
        checked++;
    }
    for (auto& b : found) {
        const bool known = std::any_of(e.beeps.begin(), e.beeps.end(), [&](double w) { return std::abs(w - b.at) < limit; });
        require(known || nearCut(b.at, 0.06), "there is a beep at " + std::to_string(b.at) + " s that does not belong there");
    }
    require(checked > 0, "no beep was checked");
    return worst;
}

struct Result {
    SourcePtr video;
    int64_t clipped = 0;
    std::string path;
};

int counter = 0;

Result write(const std::vector<Segment>& segments, const std::vector<SoundTrack>& tracks, Container c, bool copyPicture = true, double startSeconds = 0) {
    Result r;
    r.path = TEMP + "/sound_" + std::to_string(getpid()) + "_" + std::to_string(counter++) + (c == Container::Mp4 ? ".mp4" : ".mkv");
    const int fd = openFd(r.path, O_RDWR | O_CREAT | O_TRUNC);
    const auto start = std::llrint(startSeconds * 1e9);
    r.clipped = (copyPicture ? copySegments(segments, tracks, start, c, fd, nullptr)
                             : reencodeSegments(*segments[0].source, segments, tracks, start, c, fd, nullptr)).clipped;
    close(fd);
    r.video = load(r.path);
    if (!copyPicture) return r;
    std::vector<int64_t> packets;
    for (auto& g : segments) {
        auto h = videoPacketHashes(*g.source, g.first, g.last);
        packets.insert(packets.end(), h.begin(), h.end());
    }
    require(packets == videoPacketHashes(*r.video, 0, r.video->frameCount() - 1), "the picture's packets differ");
    return r;
}

void done(Result& r) {
    r.video.reset();
    remove(r.path.c_str());
}

SoundTrack converted(SoundCodec codec, int rate = 48000, int channels = 2, int track = 0) {
    SoundTrack t;
    t.track = track;
    t.codec = codec;
    t.rate = rate;
    t.channels = channels;
    t.bitrate = codec == SoundCodec::Flac || codec == SoundCodec::Pcm ? 0 : codec == SoundCodec::Mp3 ? 192000 : channels == 6 ? 448000 : 96000 * channels;
    return t;
}

SoundTrack copied(int track = 0) {
    SoundTrack t;
    t.track = track;
    return t;
}

Segment whole(const SourcePtr& s) { return {s, 0, s->frameCount() - 1}; }

/** Sound ends with the picture, within one packet. */
void checkEnd(const Decoded& d, double length, double packet = 0.05) {
    require(std::abs(d.end() - length) <= packet, "the sound ends " + ms(d.end() - length) + " after the picture");
}

double ownContent(const Segment& g) { return timeOf(*g.source, g.source->frame(g.first).pts - g.source->frame(0).pts); }

std::string report(double worst) { return "worst error " + ms(worst); }

// The tests. Each returns a note on what it measured, or throws.

std::string selection() {
    const auto s = load(CLIPS + "sounds/languages.mkv");
    for (Container c : {Container::Mp4, Container::Mkv}) {
        SoundTrack a = copied(2), b = copied(0), twice = copied(2);
        a.ownLanguage = b.ownLanguage = twice.ownLanguage = false;
        a.language = "fra", b.language = "und", twice.language = "jpn";
        b.isDefault = true;
        auto r = write({whole(s)}, {a, b, twice}, c);
        require(r.video->soundTracks() == 3, "wrong number of tracks");
        const char* languages[] = {"fra", "", "jpn"};
        const double hz[] = {3000, 1000, 3000};
        const int from[] = {2, 0, 2};
        for (int t = 0; t < 3; t++) {
            const AVStream* st = r.video->soundStream(t);
            auto* l = av_dict_get(st->metadata, "language", nullptr, 0);
            std::string is = l ? l->value : "";
            if (is == "und") is = "";
            require(is == languages[t], "track " + std::to_string(t) + " has the language " + is);
            require(bool(st->disposition & AV_DISPOSITION_DEFAULT) == (t == 1), "wrong default track in " + std::string(label(c)));
            const auto mine = audioPacketHashes(r.video, t), all = audioPacketHashes(s, from[t]);
            // MKV files cannot start within a packet, so the first one may be missing there.
            require(std::equal(mine.rbegin(), mine.rend(), all.rbegin()) && mine.size() + (c == Container::Mkv) >= all.size(), "the sound's packets differ");
            require(std::abs(beepsOf(decode(*r.video, t)).at(0).hz / hz[t] - 1) < 0.05, "track " + std::to_string(t) + " is another one");
        }
        done(r);
        r = write({whole(s)}, {}, c);
        require(r.video->soundTracks() == 0, "there is sound although all tracks were removed");
        done(r);
        // Untouched, each track keeps the language the file gives it.
        r = write({whole(s)}, tracksOf(*s), c);
        require(!strcmp(av_dict_get(r.video->soundStream(1)->metadata, "language", nullptr, 0)->value, "ger"), "the language was lost");
        done(r);
    }
    return "order, languages, default track and packets are right";
}

/** The same edit of two videos everywhere: 24 segments. Those of the second one count frames from 1000 on. */
std::vector<Segment> manySegments(const SourcePtr& a, const SourcePtr& b, bool copyPicture, bool roomAtEnds) {
    std::vector<Segment> v;
    for (int i = 0; i < 24; i++) {
        const SourcePtr& s = i % 3 == 1 ? b : a;
        if (copyPicture) {
            const auto &st = s->joinStarts(), &en = s->copyEnds();
            const size_t usable = st.size() - (roomAtEnds ? 2 : 0);
            const int first = st[(roomAtEnds ? 1 : 0) + size_t(i * 5 + i / 4) % usable];
            v.push_back({s, first, *std::lower_bound(en.begin(), en.end(), first)});
        } else {
            const int low = roomAtEnds ? 15 : 0, room = s->frameCount() - 2 * low - 45;
            const int first = low + (i * 37 + 11) % room;
            v.push_back({s, first, first + 28 + i % 11});
        }
    }
    return v;
}

double pairContent(const SourcePtr& b, const Segment& g) { return ownContent(g) + (g.source == b ? 40 : 0); }

/** The scenario that ends the phase: many segments from two videos and one shifted track. */
std::string manyShifted(bool copyPicture) {
    const auto a = load(CLIPS + "pairs/h264_first.mp4"), b = load(CLIPS + "pairs/h264_same.mp4");
    std::string notes;
    for (int shift : {0, 300, -450}) {
        const auto segments = manySegments(a, b, copyPicture, shift != 0);
        const auto e = expect(segments, shift / 1e3, [&](const Segment& g) { return pairContent(b, g); });
        for (Container c : {Container::Mp4, Container::Mkv}) {
            SoundTrack copy = copied(), aac = converted(SoundCodec::Aac), plain = copied();
            copy.shift = aac.shift = shift * MS;
            const auto layout = Layout::of(segments, NANO);
            if (auto p = copyProblem(copy, layout, c, false); !p.empty()) throw Error("shift " + std::to_string(shift) + ": " + p);
            auto r = write(segments, {copy, aac, plain}, c, copyPicture);
            const Decoded d = decode(*r.video, 0), exact = decode(*r.video, 1);
            const double copyError = compare(e, beepsOf(d), 0.05, 1000), exactError = compare(e, beepsOf(exact), 0.005, 1000);
            // The other track must not move along.
            compare(expect(segments, 0, [&](const Segment& g) { return pairContent(b, g); }), beepsOf(decode(*r.video, 2)), 0.05);
            checkEnd(d, e.length);
            checkEnd(exact, e.length);
            require(exact.worstJump < 0.002, "the converted sound has gaps");
            notes += " " + std::to_string(shift) + " ms " + label(c) + ": copied " + ms(copyError) + ", converted " + ms(exactError) + ";";
            done(r);
        }
    }
    return notes;
}
std::string manyCopied() { return manyShifted(true); }
std::string manyReencoded() { return manyShifted(false); }

/** A copy with a shift holds the source's own packets, and one that would leave a hole is refused. */
std::string shiftedPackets() {
    const auto s = load(CLIPS + "h264_bf.mp4");
    for (int shift : {0, 500, -700}) {
        SoundTrack t = copied();
        t.shift = shift * MS;
        const auto &st = s->copyStarts(), &en = s->copyEnds();
        auto r = write({{s, st[1], en[en.size() - 2]}}, {t}, Container::Mp4);
        const auto mine = audioPacketHashes(r.video, 0), all = audioPacketHashes(s, 0);
        require(std::search(all.begin(), all.end(), mine.begin(), mine.end()) != all.end(), "the packets are not a run of the source's");
        done(r);
    }
    SoundTrack late = copied(), early = copied();
    late.shift = 300 * MS, early.shift = -300 * MS;
    const auto two = Layout::of({whole(s), whole(s)}, NANO), one = Layout::of({whole(s)}, NANO);
    require(copyProblem(late, two, Container::Mp4, false).find("without sound at a cut") != std::string::npos, "a hole at a cut was not noticed");
    require(copyProblem(early, one, Container::Mp4, false).find("before the picture") != std::string::npos, "sound that ends early was not noticed");
    require(copyProblem(late, one, Container::Mp4, false).empty(), "sound may start late: " + copyProblem(late, one, Container::Mp4, false));
    // At the start of the file, the first packet comes late, but at the right time.
    auto r = write({whole(s)}, {late}, Container::Mp4);
    const double e = compare(expect({whole(s)}, 0.3, ownContent), beepsOf(decode(*r.video, 0)), 0.05);
    done(r);
    return report(e);
}

std::string gains() {
    std::string notes;
    const auto quiet = load(CLIPS + "sounds/quiet.mp4"), loud = load(CLIPS + "sounds/loud.mp4"), none = load(CLIPS + "noaudio.mp4");
    auto run = [&](const SourcePtr& s, SoundTrack t, int64_t* clipped = nullptr) {
        auto r = write({whole(s)}, {t}, Container::Mkv);
        const double p = peak(decode(*r.video, 0).ch[0]);
        if (clipped) *clipped = r.clipped;
        done(r);
        return 20 * log10(p);
    };
    for (double db : {-30., -6., 0., 12., 30.}) {
        SoundTrack t = converted(SoundCodec::Pcm);
        t.bits = 24;
        const double before = run(quiet, t);
        t.gain = pow(10, db / 20);
        const double change = run(quiet, t) - before;
        require(std::abs(change - db) < 0.05, "asked for " + std::to_string(db) + " dB, got " + std::to_string(change));
    }
    int64_t clipped = 0;
    SoundTrack over = converted(SoundCodec::Pcm);
    over.gain = 4;
    run(loud, over, &clipped);
    require(clipped > 1000, "clipping was not reported");
    run(loud, converted(SoundCodec::Pcm), &clipped);
    require(clipped == 0, "clipping was reported without gain");
    for (auto& s : {quiet, loud})
        for (SoundCodec codec : {SoundCodec::Pcm, SoundCodec::Flac, SoundCodec::Aac}) {
            SoundTrack t = converted(codec);
            const double p = peakOf(t, Layout::of({whole(s)}, NANO), nullptr);
            t.gain = pow(10, -1. / 20) / p;
            const double is = run(s, t, &clipped);
            notes += " " + std::to_string(is).substr(0, 6);
            require(std::abs(is + 1) < (codec == SoundCodec::Aac ? 1.0 : 0.05), "the peak is at " + std::to_string(is) + " dBFS");
            require(clipped == 0, "normalizing clipped");
        }
    require(peakOf(converted(SoundCodec::Pcm), Layout::of({whole(none)}, NANO), nullptr) == 0, "silence has a peak");
    // The peak of a part is not that of the whole: between the beeps there is nothing.
    require(peakOf(converted(SoundCodec::Pcm), Layout::of({{loud, 8, 20}}, NANO), nullptr) < 0.01, "the peak is not that of the part");
    return "normalized to" + notes + " dBFS";
}

std::string rates() {
    double worst = 0;
    const auto s = load(CLIPS + "h264_bf.mp4"), other = load(CLIPS + "insert.mp4");
    for (int rate : {32000, 44100, 48000, 96000})
        for (auto& clip : {s, other}) {
            auto r = write({whole(clip)}, {converted(SoundCodec::Flac, rate)}, Container::Mkv);
            const Decoded d = decode(*r.video, 0);
            require(d.rate == rate, "the rate is " + std::to_string(d.rate));
            worst = std::max(worst, compare(expect({whole(clip)}, 0, ownContent), beepsOf(d), 0.005, clip == s ? 1000 : 3000));
            checkEnd(d, timeOf(*clip, clip->frameEnd(clip->frameCount() - 1) - clip->frame(0).pts), 0.001);
            done(r);
        }
    return report(worst);
}

std::string channels() {
    constexpr double HZ[] = {400, 600, 800, 60, 1000, 1200}, A = 0.2;
    for (const char* name : {"surround.mp4", "surround.mkv"}) {
        const auto s = load(CLIPS + "sounds/" + name);
        auto run = [&](SoundTrack t, const std::vector<std::vector<double>>& want) {  // for each output channel, the strength of each input
            t.inputs = 6;
            auto r = write({whole(s)}, {t}, Container::Mkv);
            const Decoded d = decode(*r.video, 0);
            require(d.ch.size() == want.size(), "there are " + std::to_string(d.ch.size()) + " channels");
            for (size_t c = 0; c < want.size(); c++)
                for (int i = 0; i < 6; i++)
                    if (const double is = tone(d, int(c), HZ[i]) / A; std::abs(is - want[c][i]) > 0.03)
                        throw Error(std::string(name) + ": input " + std::to_string(i) + " is at " + std::to_string(is) + " in channel " + std::to_string(c) +
                                    " of " + std::to_string(want.size()) + ", not " + std::to_string(want[c][i]));
            done(r);
        };
        // Left + 0.707 center + 0.707 surround, scaled so that full scale everywhere stays full scale.
        const double h = M_SQRT1_2, n = 1 / (1 + 2 * h);
        run(converted(SoundCodec::Pcm, 48000, 2), {{n, 0, h * n, 0, h * n, 0}, {0, n, h * n, 0, 0, h * n}});
        const double m = 1 / (2 * h + 1 + 2 * 0.5);
        run(converted(SoundCodec::Pcm, 48000, 1), {{h * m, h * m, m, 0, 0.5 * m, 0.5 * m}});
        std::vector<std::vector<double>> same(6, std::vector<double>(6));
        for (int i = 0; i < 6; i++) same[i][i] = 1;
        run(converted(SoundCodec::Flac, 48000, 6), same);
        SoundTrack t = converted(SoundCodec::Pcm, 48000, 6);
        t.map = {1, 0, -1, 3, 5, 4};  // left and right swapped, no center
        run(t, {same[1], same[0], std::vector<double>(6), same[3], same[5], same[4]});
        t = converted(SoundCodec::Pcm, 48000, 1);
        t.map = {2};
        run(t, {same[2]});
        t = converted(SoundCodec::Pcm, 48000, 2);
        t.map = {4, -1};
        run(t, {same[4], std::vector<double>(6)});
    }
    // A mix can be louder than its parts, but not than full scale.
    const auto loud = load(CLIPS + "sounds/loud.mp4");
    for (int channels : {1, 2, 6}) {
        auto r = write({whole(loud)}, {converted(SoundCodec::Pcm, 48000, channels)}, Container::Mkv);
        const Decoded d = decode(*r.video, 0);
        for (auto& c : d.ch) require(peak(c) < 0.9999, "mixing clipped");
        require(channels != 6 || peak(d.ch[2]) < 0.001, "stereo leaked into the center");
        done(r);
    }
    return "mixes, maps and full scale are right";
}

const char* const SOUNDS[] = {"beep.mp3", "beep.aac", "beep.m4a", "beep.flac", "beep.wav", "beep24.wav",
                              "beep.ogg", "beep.ac3", "beep.eac3", "beep.mka", "vorbis.ogg", "vbr.mp3"};

/** Files of raw packets cannot say how much their encoder put in front. */
double hiddenDelay(const std::string& name) { return name == "beep.ac3" || name == "beep.eac3" ? 256 / 48e3 : name == "beep.aac" ? 1024 / 48e3 : 0; }

std::string added() {
    const auto s = load(CLIPS + "h264_bf.mp4");
    std::string notes;
    const auto &st = s->joinStarts(), &en = s->copyEnds();
    // Cuts in the video do not cut the file.
    const std::vector<Segment> cut{{s, st[2], en[3]}, {s, st[0], en[1]}, {s, st[1], en[1]}};
    double length = 0;
    for (auto& g : cut) length += timeOf(*s, s->frameEnd(g.last) - s->frame(g.first).pts);
    for (const char* name : SOUNDS) {
        const auto file = loadSound(name);
        double worst[2] = {0, 0};
        for (double start : {0., 1.4})
            for (int shift : {0, 250, -600}) {
                SoundTrack copy = copied(), aac = converted(SoundCodec::Aac);
                copy.file = aac.file = file;
                copy.shift = aac.shift = shift * MS;
                Expected e;
                e.length = length;
                e.cuts = {0, length};
                for (double k = std::ceil(start - shift / 1e3 - 1e-6); k - start + shift / 1e3 < length; k++)
                    if (k >= 0 && k < 8) e.beeps.push_back(k - start + shift / 1e3 + hiddenDelay(name));
                std::vector<SoundTrack> tracks{aac};
                const auto layout = Layout::of(cut, NANO, std::llrint(start * 1e9));
                const std::string problem = copyProblem(copy, layout, Container::Mkv, false);
                if (problem.empty()) tracks.push_back(copy);
                else throw Error(std::string(name) + ": " + problem);
                auto r = write(cut, tracks, Container::Mkv, true, start);
                for (size_t t = 0; t < tracks.size(); t++) {
                    const Decoded d = decode(*r.video, int(t));
                    try {
                        worst[t] = std::max(worst[t], compare(e, beepsOf(d), t ? 0.05 : 0.005, 3000));
                    } catch (const std::exception& x) {
                        throw Error(std::string(name) + (t ? " copied" : " converted") + " from " + ms(start) + " shifted " + std::to_string(shift) + ": " + x.what());
                    }
                    checkEnd(d, length, 0.1);
                }
                done(r);
            }
        notes += std::string(" ") + name + " " + ms(worst[0]) + "/" + ms(worst[1]);
    }
    // It ends before the picture: silence when converted, a reason when copied.
    const auto file = loadSound("beep.mp3");
    SoundTrack t = converted(SoundCodec::Aac), copy = copied();
    t.file = copy.file = file;
    const std::vector<Segment> longer{whole(s), whole(s)};
    require(!copyProblem(copy, Layout::of(longer, NANO), Container::Mkv, false).empty(), "a copy cannot be filled with silence");
    auto r = write(longer, {t}, Container::Mkv);
    const Decoded d = decode(*r.video, 0);
    checkEnd(d, 12);
    require(beepsOf(d).size() == 8 && beepsOf(d).back().at < 7.1, "the end is not silent");
    done(r);
    return "converted/copied:" + notes;
}

std::string longVideo() {
    const auto s = load(CLIPS + "sounds/long.mp4");
    const auto file = loadSound("vbr.mp3");
    std::string notes;
    const auto &st = s->copyStarts();
    const int late = *std::lower_bound(st.begin(), st.end(), 15000);
    for (int first : {0, late}) {
        const std::vector<Segment> part{{s, first, s->frameCount() - 1}};
        SoundTrack copy = copied(), aac = converted(SoundCodec::Aac), own = copied();
        copy.file = aac.file = file;
        const double start = first / 25.;
        if (auto p = copyProblem(copy, Layout::of(part, NANO, std::llrint(start * 1e9)), Container::Mp4, false); !p.empty()) throw Error(p);
        auto r = write(part, {copy, aac, own}, Container::Mp4, true, start);
        const auto e = expect(part, 0, ownContent);
        notes += " from " + std::to_string(int(start)) + " s copied " + ms(compare(e, beepsOf(decode(*r.video, 0)), 0.05, 3000));
        notes += ", converted " + ms(compare(e, beepsOf(decode(*r.video, 1)), 0.005, 3000));
        notes += ", own sound " + ms(compare(e, beepsOf(decode(*r.video, 2)), 0.05, 1000)) + ";";
        done(r);
    }
    return notes;
}

struct Kind {
    SoundCodec codec;
    const char* name;
    AVCodecID id;
    std::vector<int> channels, rates;
};
const std::vector<Kind> KINDS = {
    {SoundCodec::Aac, "AAC", AV_CODEC_ID_AAC, {1, 2, 6}, {32000, 44100, 48000, 96000}},
    {SoundCodec::Ac3, "AC3", AV_CODEC_ID_AC3, {1, 2, 6}, {32000, 44100, 48000}},
    {SoundCodec::Flac, "FLAC", AV_CODEC_ID_FLAC, {1, 2, 6}, {32000, 44100, 48000, 96000}},
    {SoundCodec::Pcm, "PCM", AV_CODEC_ID_PCM_S16LE, {1, 2, 6}, {32000, 44100, 48000, 96000}},
    {SoundCodec::Opus, "Opus", AV_CODEC_ID_OPUS, {1, 2, 6}, {48000}},
    {SoundCodec::Mp3, "MP3", AV_CODEC_ID_MP3, {1, 2}, {32000, 44100, 48000}}};

std::string codecs() {
    std::string notes;
    const auto a = load(CLIPS + "pairs/h264_first.mp4"), b = load(CLIPS + "pairs/h264_same.mp4");
    const std::vector<Segment> segments{{a, 0, 89}, {b, 30, 99}, {a, 30, 99}};
    const auto e = expect(segments, 0, [&](const Segment& g) { return pairContent(b, g); });
    for (Container c : {Container::Mp4, Container::Mkv})
        for (auto& k : KINDS) {
            double worst = 0;
            for (int n : k.channels)
                for (int rate : k.rates) try {
                        auto r = write(segments, {converted(k.codec, rate, n)}, c);
                        require(r.video->soundStream(0)->codecpar->codec_id == k.id, "another codec");
                        const Decoded d = decode(*r.video, 0);
                        require(int(d.ch.size()) == n && d.rate == rate, "another format");
                        // Mono goes to the center of 5.1 only in other decoders; the left channel has the beeps here.
                        worst = std::max(worst, compare(e, beepsOf(d), 0.005, 1000));
                        checkEnd(d, e.length);
                        done(r);
                    } catch (const std::exception& x) {
                        throw Error(std::string(k.name) + " in " + label(c) + ", " + std::to_string(n) + " channels at " + std::to_string(rate) + ": " + x.what());
                    }
            notes += std::string(" ") + label(c) + "/" + k.name + " " + ms(worst) + ";";
        }
    return notes;
}

Decoded save(const SoundTrack& t, const Layout& layout, Container c, std::string* path, FilePtr* file) {
    *path = TEMP + "/soundfile_" + std::to_string(getpid()) + "_" + std::to_string(counter++) + "." + label(c);
    const int fd = openFd(*path, O_RDWR | O_CREAT | O_TRUNC);
    saveSound(t, layout, c, fd, nullptr);
    close(fd);
    *file = loadSound(*path);
    Decoded d = decode(**file, 0);
    // These files hold no times. Players count from the first sample they play; FFmpeg from the encoder's delay.
    if (!hasTimes(c)) d.start = 0;
    return d;
}

/** The parts of a FLAC file's header that a cut must not leave as they were. */
void checkFlac(const std::string& path, int64_t samples) {
    FILE* f = fopen(path.c_str(), "rb");
    uint8_t h[42] = {};
    const size_t n = fread(h, 1, sizeof h, f);
    fclose(f);
    require(n == sizeof h && !memcmp(h, "fLaC", 4), "no FLAC header");
    const int64_t length = int64_t(h[21] & 15) << 32 | int64_t(h[22]) << 24 | h[23] << 16 | h[24] << 8 | h[25];
    require(length == samples, "the header says " + std::to_string(length) + " samples instead of " + std::to_string(samples));
    require(std::all_of(h + 26, h + 42, [](uint8_t b) { return !b; }), "the header has a checksum of other sound");
}

/** A file may announce a track of which it has no sound. That must neither be offered nor stop an export. */
std::string emptyTrack() {
    const std::string path = TEMP + "/empty_track.ts", copy = TEMP + "/empty_track.mkv";
    {
        Format in = load(CLIPS + "h264_bf.ts")->open();
        AVFormatContext* out = nullptr;
        check(avformat_alloc_output_context2(&out, nullptr, "mpegts", path.c_str()), "output");
        for (unsigned i = 0; i < in.ctx->nb_streams; i++)
            check(avcodec_parameters_copy(avformat_new_stream(out, nullptr)->codecpar, in.ctx->streams[i]->codecpar), "output");
        check(avio_open(&out->pb, path.c_str(), AVIO_FLAG_WRITE), "output");
        check(avformat_write_header(out, nullptr), "output");
        for (PacketPtr p = newPacket(); av_read_frame(in.ctx.get(), p.get()) >= 0; av_packet_unref(p.get()))
            if (p->stream_index == in.video) av_packet_rescale_ts(p.get(), in.ctx->streams[in.video]->time_base, out->streams[in.video]->time_base), check(av_write_frame(out, p.get()), "output");
        check(av_write_trailer(out), "output");
        avio_closep(&out->pb);
        avformat_free_context(out);
    }
    const auto s = load(path);
    require(s->format().ctx->nb_streams == 2, "the file should announce two tracks");
    require(s->soundTracks() == 0, "a track without sound is offered");
    const int fd = openFd(copy, O_RDWR | O_CREAT | O_TRUNC);
    copySegments({{s, s->copyStarts().front(), s->copyEnds().back()}}, tracksOf(*s), 0, Container::Mkv, fd, nullptr);
    require(Source(fd, nullptr).frameCount() == s->frameCount(), "frames are missing");
    close(fd);
    remove(path.c_str());
    remove(copy.c_str());
    return "left out";
}

std::string copiedFiles() {
    std::string notes;
    const auto s = load(CLIPS + "h264_bf.mp4");
    // The video's own sound, in one part and in several.
    for (auto& segments : std::vector<std::vector<Segment>>{{{s, 33, 121}}, {{s, 70, 140}, {s, 5, 64}, {s, 66, 131}}}) {
        const auto layout = Layout::of(segments, NANO);
        std::string path;
        FilePtr f;
        if (auto p = copyProblem(copied(), layout, Container::M4a, segments.size() == 1); !p.empty()) throw Error(p);
        const Decoded d = save(copied(), layout, Container::M4a, &path, &f);
        notes += " M4A " + ms(compare(expect(segments, 0, ownContent), beepsOf(d), 0.05, 1000));
        checkEnd(d, double(layout.length) / 1e9);
        f.reset();
        remove(path.c_str());
    }
    const std::map<std::string, Container> types = {
        {"beep.mp3", Container::Mp3}, {"beep.aac", Container::M4a}, {"beep.m4a", Container::M4a}, {"beep.flac", Container::Flac}, {"beep.wav", Container::Wav},
        {"beep24.wav", Container::Wav}, {"beep.ogg", Container::Ogg}, {"beep.ac3", Container::Ac3}, {"beep.eac3", Container::Eac3},
        {"beep.mka", Container::M4a}, {"vorbis.ogg", Container::Ogg}, {"vbr.mp3", Container::Mp3}};
    for (const char* name : SOUNDS) try {
            const auto file = loadSound(name);
            const Container c = soundFileFor(file->soundStream(0)->codecpar->codec_id);
            require(c == types.at(name), std::string("would become ") + label(c));
            SoundTrack t = copied();
            t.file = file;
            for (double start : {0., 1.32, 1.62}) {
                const auto layout = Layout::of({{s, 0, 99}}, NANO, std::llrint(start * 1e9));
                if (auto p = copyProblem(t, layout, c, false); !p.empty()) throw Error(p);
                std::string path;
                FilePtr f;
                const Decoded d = save(t, layout, c, &path, &f);
                Expected e;
                e.length = 4, e.cuts = {0, 4};
                for (double k = std::ceil(start); k < start + 4; k++) e.beeps.push_back(k - start + hiddenDelay(name));
                // The headers of these say exactly where the sound starts.
                const double worst = compare(e, beepsOf(d), c == Container::Mp3 || name == std::string("beep.ogg") ? 0.002 : 0.05, 3000);
                checkEnd(d, 4, c == Container::Wav ? 0.05 : 0.1);
                if (c == Container::Flac) checkFlac(path, int64_t(d.ch[0].size()));
                notes += std::string(" ") + name + " " + ms(worst);
                f.reset();
                remove(path.c_str());
            }
        } catch (const std::exception& x) {
            throw Error(std::string(name) + ": " + x.what());
        }
    return notes;
}

std::string convertedFiles() {
    std::string notes;
    const auto s = load(CLIPS + "h264_bf.mp4");
    const std::vector<Segment> segments{{s, 70, 140}, {s, 5, 64}, {s, 66, 131}};
    const auto layout = Layout::of(segments, NANO);
    const Container types[] = {Container::M4a, Container::Ac3, Container::Flac, Container::Wav, Container::Ogg, Container::Mp3};
    for (size_t i = 0; i < KINDS.size(); i++)
        for (int n : KINDS[i].channels) try {
                std::string path;
                FilePtr f;
                const Decoded d = save(converted(KINDS[i].codec, 48000, n), layout, types[i], &path, &f);
                const auto e = expect(segments, 0, ownContent);
                notes += std::string(" ") + KINDS[i].name + " " + ms(compare(e, beepsOf(d), 0.005, 1000));
                checkEnd(d, e.length);
                if (types[i] == Container::Flac) {
                    FILE* h = fopen(path.c_str(), "rb");
                    uint8_t b[26];
                    require(fread(b, 1, 26, h) == 26, "short file");
                    fclose(h);
                    const int64_t length = int64_t(b[21] & 15) << 32 | int64_t(b[22]) << 24 | b[23] << 16 | b[24] << 8 | b[25];
                    require(length == int64_t(d.ch[0].size()), "the header has a wrong length");
                }
                f.reset();
                remove(path.c_str());
            } catch (const std::exception& x) {
                throw Error(std::string(KINDS[i].name) + ", " + std::to_string(n) + " channels: " + x.what());
            }
    return notes;
}

/** What the player gets is what exports encode, wherever it starts. */
std::string preview() {
    const auto a = load(CLIPS + "pairs/h264_first.mp4"), b = load(CLIPS + "insert.mp4");
    const std::vector<Segment> segments{{a, 13, 61}, {b, 5, 50}, {a, 0, 99}, {a, 30, 44}};
    double worst = 0;
    std::mt19937 random(1);
    for (int kind = 0; kind < 4; kind++) {
        SoundTrack t = converted(SoundCodec::Pcm, kind == 1 ? 44100 : 48000);
        t.shift = (kind - 1) * 120 * MS;
        t.gain = kind == 2 ? 0.5 : 1;
        if (kind == 3) t.file = loadSound("beep.mp3");
        const auto layout = Layout::of(segments, NANO);
        SoundStream all(t, layout), some(t, layout);
        const auto n = static_cast<int>(all.length());
        std::vector<std::vector<float>> full(2, std::vector<float>(n)), part(2, std::vector<float>(5000));
        float *whole[2] = {full[0].data(), full[1].data()}, *piece[2] = {part[0].data(), part[1].data()};
        for (int at = 0; at < n; at += 4096) all.read(whole, at, std::min(4096, n - at));
        for (int i = 0; i < 40; i++) {
            const int at = int(random() % unsigned(n - 5000));
            some.seek(at);
            some.read(piece, 0, 5000);
            for (int c = 0; c < 2; c++)
                for (int k = 0; k < 5000; k++) worst = std::max(worst, double(std::abs(part[c][k] - full[c][at + k])));
        }
        std::string path;
        FilePtr f;
        const Decoded d = save(t, layout, Container::Wav, &path, &f);
        require(int(d.ch[0].size()) == n, "the export has another length");
        for (int k = 0; k < n; k++) require(std::abs(d.ch[1][k] - full[1][k]) < 1.01 / 32768, "the export differs at sample " + std::to_string(k));
        f.reset();
        remove(path.c_str());
    }
    require(worst < 0.01, "after a seek, samples differ by " + std::to_string(worst));
    return "after a seek, samples differ by up to " + std::to_string(worst);
}

/** Sound of a file whose storage fails must never be taken for sound that ends, neither copied nor converted. */
std::string failingStorage() {
    int checked = 0;
    auto fails = [&](auto& file, int64_t from, const std::string& what, auto job) {
        std::string problem;
        for (int error : {AVERROR(EIO), AVERROR_EOF}) {  // the second one: the file has become shorter
            file.from = from;
            file.error = error;
            file.failed = 0;
            problem = problemIn(job);
            require(file.failed, what + ": the storage did not fail");
            require(problem.find(UNREADABLE) != std::string::npos, what + ": the storage failed, but the result was: " + (problem.empty() ? "success" : problem));
            checked++;
        }
        file.from = INT64_MAX;
        problem = problemIn(job);
        require(problem.empty(), what + ": after the storage works again: " + problem);
    };
    const std::string path = TEMP + "/storage_" + std::to_string(getpid());
    auto output = [&](auto job) {
        return [&path, job] {
            const int fd = openFd(path, O_RDWR | O_CREAT | O_TRUNC);
            const auto problem = problemIn([&] { job(fd); });
            close(fd);
            if (!problem.empty()) throw Error(problem);
        };
    };
    const SoundTrack aac = converted(SoundCodec::Aac);
    for (const char* name : {"h264_bf.mp4", "hevc_nobf.mov", "two_audio.mp4", "h264_bf.mkv", "h264_bf.ts", "xvid.avi"}) {
        const auto s = loadFailing<Source>(CLIPS + name);
        const std::vector<Segment> all{{s, 0, s->frameCount() - 1}};
        const auto layout = Layout::of(all, NANO);
        const int64_t from = s->packets()[s->packets().size() * 2 / 3].pos;
        const std::string n = name;
        fails(*s, from, n + " copied", output([&](int fd) { saveSound(copied(), layout, Container::Mka, fd, nullptr); }));
        fails(*s, from, n + " converted", output([&](int fd) { saveSound(aac, layout, Container::Mka, fd, nullptr); }));
        fails(*s, from, n + " peak", [&] { peakOf(aac, layout, nullptr); });
        fails(*s, from, n + " with the picture copied", output([&](int fd) { copySegments(all, {aac}, 0, Container::Mkv, fd, nullptr); }));
        fails(*s, from, n + " re-encoded", output([&](int fd) { reencodeSegments(*s, all, {aac}, 0, Container::Mkv, fd, nullptr); }));
    }
    const auto video = load(CLIPS + "h264_bf.mp4");
    for (const char* name : {"beep.wav", "vbr.mp3"}) {
        const auto file = loadFailing<SoundFile>(CLIPS + "sounds/" + name);
        SoundTrack copy = copied(), convert = aac;
        copy.file = convert.file = file;
        const std::string n = name;
        // The MP3 file is long and small, so its start is read in one piece.
        const auto layout = Layout::of({whole(video)}, NANO, n == "vbr.mp3" ? 200 * SECOND : 0);
        const int64_t from = 700000;
        fails(*file, from, n + " copied", output([&](int fd) { saveSound(copy, layout, Container::Mka, fd, nullptr); }));
        fails(*file, from, n + " converted", output([&](int fd) { saveSound(convert, layout, Container::Mka, fd, nullptr); }));
    }

    // The storage fails while a file is opened: it must not look shorter than it is.
    auto shortened = [&](const std::string& name, auto open) {
        copyBytes(CLIPS + name, path);
        const int fd = openFd(path), other = openFd(path, O_RDWR);
        const int64_t size = lseek(other, 0, SEEK_END);
        bool done = false;
        const auto problem = problemIn([&] {
            open(fd, [&](double) {
                if (!done) require(!ftruncate(other, static_cast<long>(size * 2 / 3)), "cannot shorten the file");
                return done = true;
            });
        });
        close(fd);
        close(other);
        require(done && problem.find(UNREADABLE) != std::string::npos, name + " became shorter, but opening it said: " + (problem.empty() ? "success" : problem));
        checked++;
    };
    for (const char* name : {"size_3840x2160.mp4", "mpeg2_closed.mkv", "mpeg2_offset.ts", "xvid.avi"})
        shortened(name, [](int fd, const Progress& p) { Source s(fd, p); });
    for (const char* name : {"sounds/beep.wav", "sounds/vbr.mp3"})
        shortened(name, [](int fd, const Progress& p) { SoundFile s(fd, p); });

    // A file that was cut off long ago is damaged, but what it has can still be used.
    for (const char* name : {"sounds/beep.wav", "sounds/vbr.mp3", "sounds/beep.ogg"}) {
        copyBytes(CLIPS + name, path + ".part", name == std::string("sounds/beep.ogg") ? 50000 : 1000000);
        const auto part = loadSound(path + ".part"), full = loadSound(CLIPS + name);
        SoundTrack t = aac;
        t.file = part;
        require(part->extent(0).end < full->extent(0).end, std::string(name) + " was not cut off");
        output([&](int fd) { saveSound(t, Layout::of({whole(video)}, NANO), Container::M4a, fd, nullptr); })();
    }
    remove(path.c_str());
    remove((path + ".part").c_str());
    return std::to_string(checked) + " failures noticed";
}

/** The most memory this program has used so far, in megabytes. */
double memory() {
#ifdef _WIN32
    PROCESS_MEMORY_COUNTERS m{};
    GetProcessMemoryInfo(GetCurrentProcess(), &m, sizeof m);
    return double(m.PeakWorkingSetSize) / 1e6;
#else
    rusage u{};
    getrusage(RUSAGE_SELF, &u);
    return double(u.ru_maxrss) / 1e3;
#endif
}

/** A file that starts late costs neither memory nor much time, and sounds as it does at the start. */
std::string lateSound() {
    constexpr int64_t MINUTE = 60 * SECOND;
    const auto file = loadSound("beep.mp3");
    Layout layout;
    layout.length = 91 * MINUTE;
    constexpr int BLOCK = 4096, SOME = 48000;
    std::vector<float> left(BLOCK), right(BLOCK), first;
    float* planes[] = {left.data(), right.data()};
    std::string note;
    for (const int64_t minutes : {0, 90}) {
        SoundTrack t;
        t.file = file, t.codec = SoundCodec::Aac, t.shift = minutes * MINUTE;
        SoundStream sound(t, layout);
        const double before = memory();
        std::vector<float> heard;
        for (int64_t at = 0, start = minutes * 60 * 48000; at < start + SOME; at += BLOCK) {
            sound.read(planes, 0, BLOCK);
            for (int i = 0; i < BLOCK; i++) {
                if (at + i >= start && heard.size() < size_t(SOME)) heard.push_back(left[i]);
                else if (at + i < start - 100 && left[i] != 0) throw Error("something is heard too early");
            }
        }
        if (!minutes) first = heard;
        float off = 0, loud = 0;
        for (size_t i = 100; i < heard.size(); i++) off = std::max(off, std::abs(heard[i] - first[i])), loud = std::max(loud, std::abs(first[i]));
        if (loud < 0.01f || off > 1e-4f) throw Error("it sounds different after " + std::to_string(minutes) + " minutes: " + std::to_string(off) + " of " + std::to_string(loud));
        const double more = memory() - before;
        if (minutes) note = "90 minutes of silence need " + std::to_string(int(more + 0.5)) + " MB";
        if (more > 20) throw Error(note);
    }
    return note;
}

/** Sound that lies far before or after its picture in the file is heard as it is beside it. FFmpeg looks only 5 seconds into a TS file for its tracks. */
std::string farSound() {
    const auto original = load(CLIPS + "golden/claps.mp4");
    const auto heard = [](const SourcePtr& s) {
        SoundTrack t;
        t.codec = SoundCodec::Aac;
        SoundStream sound(t, Layout::of({{s, 300, 349}}, NANO));
        std::vector<float> left(48000), right(left.size());
        for (int at = 0; at < int(left.size()); at += 4800) {
            float* planes[] = {left.data() + at, right.data() + at};
            sound.read(planes, 0, 4800);
        }
        return left;
    };
    const auto wanted = heard(original);
    std::string note;
    for (const std::string type : {"matroska", "mpegts"})
        for (const int later : {type == "mpegts" ? -4 : -8, type == "mpegts" ? 4 : 8}) {
            const std::string path = TEMP + "/far_sound";
            {
                Format in = original->open();
                std::vector<std::pair<double, PacketPtr>> packets;
                for (PacketPtr p = newPacket(); av_read_frame(in.ctx.get(), p.get()) >= 0; p = newPacket()) {
                    const double at = p->dts * av_q2d(in.ctx->streams[p->stream_index]->time_base) + (p->stream_index == in.video ? 0 : later);
                    packets.emplace_back(at, std::move(p));
                }
                std::stable_sort(packets.begin(), packets.end(), [](auto& a, auto& b) { return a.first < b.first; });
                AVFormatContext* out = nullptr;
                check(avformat_alloc_output_context2(&out, nullptr, type.c_str(), path.c_str()), "output");
                for (unsigned i = 0; i < in.ctx->nb_streams; i++) {
                    AVStream* st = avformat_new_stream(out, nullptr);
                    check(avcodec_parameters_copy(st->codecpar, in.ctx->streams[i]->codecpar), "output");
                    st->codecpar->codec_tag = 0, st->time_base = in.ctx->streams[i]->time_base;
                }
                check(avio_open(&out->pb, path.c_str(), AVIO_FLAG_WRITE), "output");
                check(avformat_write_header(out, nullptr), "output");
                for (auto& [at, p] : packets) {
                    av_packet_rescale_ts(p.get(), in.ctx->streams[p->stream_index]->time_base, out->streams[p->stream_index]->time_base);
                    check(av_write_frame(out, p.get()), "output");
                }
                check(av_write_trailer(out), "output");
                avio_closep(&out->pb);
                avformat_free_context(out);
            }
            const auto got = heard(load(path));
            remove(path.c_str());
            float loud = 0;
            for (float v : got) loud = std::max(loud, std::abs(v));
            float most = 0;
            for (float v : wanted) most = std::max(most, std::abs(v));
            const std::string what = type + (later > 0 ? ", sound later" : ", sound earlier");
            require(most > 0.3f && loud > most * 0.9f, what + ": the sound is lost, the loudest is " + std::to_string(loud) + " instead of " + std::to_string(most));
            note += what + " ok; ";
        }
    return note;
}

/** The end of a sound that is much shorter than the picture is found. */
std::string shortSound() {
    std::string note;
    for (const std::string name : {"sounds/short.mp4", "sounds/short.mkv"}) {
        const auto s = load(CLIPS + name);
        const Extent e = s->extent(0);
        note += ms(double(e.end - 10 * SECOND) / 1e9) + " ";
        require(std::abs(e.end - 10 * SECOND) < SECOND / 10, name + ": the sound ends at " + std::to_string(double(e.end) / 1e9) + " s");
        Loudness loudness(s, 0, 2, 0, {});
        std::vector<float> loud(20);
        loudness.read(5 * SECOND / Loudness::STRETCH, loud.data(), 20);
        require(*std::max_element(loud.begin(), loud.end()) > 0.3f, name + ": silence in the middle of the sound");
    }
    // This type knows no times, so a gap would be a reason not to copy.
    SoundTrack t;
    const auto s = load(CLIPS + "sounds/short.mkv");
    const auto why = [&](int last) { return copyProblem(t, Layout::of({{s, 50, last}}, NANO), Container::Mp3, true); };
    require(why(200).empty(), "a part with sound throughout: " + why(200));
    require(!why(500).empty(), "the gap at the end is not noticed");
    return note;
}

/** Parts of a video at another speed: each beep and each frame is where the speed puts it, and the beeps are as high as they should be. */
std::string speeds(bool keeps) {
    const auto s = load(CLIPS + "h264_nobf.mp4");
    const int frames = s->frameCount();
    require(frames == 150, "the clip is another one");
    double worst = 0;
    std::string slowest;
    for (int speed : {25, 37, 50, 75, 110, 150, 200, 333, 400})
        for (int rate : {0, 30}) {
            const std::string name = std::to_string(speed) + "% " + (keeps ? "same pitch" : "as a tape") + (rate ? " 30/s" : "") + ": ";
            // Normal sound comes before and after it.
            const std::vector<Segment> edit = {{s, 10, 59}, {s, 30, 139, {}, {.speed = speed, .keepsPitch = keeps}}, {s, 15, 69}};
            Result r;
            r.path = TEMP + "/speed_" + std::to_string(getpid()) + (keeps ? "k" : "t") + ".mkv";
            const int fd = openFd(r.path, O_RDWR | O_CREAT | O_TRUNC);
            VideoEncoding how;
            how.encoder = Encoder::X264, how.effort = 0;
            if (rate) how.rate = {rate, 1};
            reencodeSegments(*s, edit, {converted(SoundCodec::Pcm)}, 0, Container::Mkv, fd, nullptr, {}, {}, how);
            close(fd);
            r.video = load(r.path);

            Expected e;
            std::vector<std::pair<double, int>> shown;  // when each frame begins
            for (auto& g : edit) {
                const double by = 100. / g.motion.speed, from = g.first / 25., length = (g.last + 1 - g.first) / 25.;
                for (double k = std::ceil(from - 1e-6); k < from + length - 1e-6; k++) e.beeps.push_back(e.length + (k - from) * by);
                for (int n = g.first; n <= g.last; n++) shown.push_back({e.length + (n - g.first) / 25. * by, n});
                e.cuts.push_back(e.length);
                e.length += length * by;
            }
            e.cuts.push_back(e.length);
            const Decoded d = decode(*r.video, 0);
            const auto beeps = beepsOf(d);
            try {
                // Slow sound is made of pieces that are not slow themselves, so their error counts by the time of the original.
                const double off = compare(e, beeps, 0.02 * std::max(1., 100. / speed)) * std::min(1., speed / 100.);
                if (off > worst) worst = off, slowest = name;
                if (getenv("VERBOSE")) printf("%s%s\n", name.c_str(), ms(off).c_str());
                checkEnd(d, e.length);
                for (auto& b : beeps) {
                    const bool inside = b.at > e.cuts[1] + 0.15 && b.at < e.cuts[2] - 0.3;
                    const double hz = 1000 * (inside && !keeps ? speed / 100. : 1);
                    const bool atCut = std::any_of(e.cuts.begin(), e.cuts.end(), [&](double c) { return std::abs(b.at - c) < 0.5; });
                    if (!atCut) require(std::abs(b.hz / hz - 1) < 0.05, "a beep of " + std::to_string(b.hz) + " Hz");
                }
                const auto is = codes(*r.video);
                const double tb = av_q2d(r.video->video()->time_base), zero = double(r.video->frame(0).pts) * tb;
                if (!rate) require(is.size() == shown.size(), std::to_string(is.size()) + " frames");
                else require(std::abs(double(is.size()) - e.length * rate) <= 1, std::to_string(is.size()) + " frames");
                for (size_t i = 0; i < is.size(); i++) {
                    const double at = double(r.video->frame(int(i)).pts) * tb - zero;
                    if (!rate) {
                        require(is[i] == shown[i].second && std::abs(at - shown[i].first) < 0.0021, "frame " + std::to_string(i) + " is " + std::to_string(is[i]) + " at " + std::to_string(at));
                        continue;
                    }
                    // What is seen in the middle of its time. Next to a change, both are right.
                    const double middle = (double(i) + 0.5) / rate;
                    const bool right = std::any_of(shown.begin(), shown.end(), [&](auto& f) {
                        const size_t k = size_t(&f - shown.data());
                        const double end = k + 1 < shown.size() ? shown[k + 1].first : e.length;
                        return f.second == is[i] && middle > f.first - 0.0021 && middle < end + 0.0021;
                    });
                    require(right, "frame " + std::to_string(i) + " is " + std::to_string(is[i]));
                }
            } catch (const std::exception& x) {
                throw Error(name + x.what());
            }
            done(r);
        }
    // A copy cannot do this.
    const auto problem = problemIn([&] { write({{s, 0, frames - 1, {}, {.speed = 200}}}, {}, Container::Mkv); });
    require(problem.find("speed") != std::string::npos, "a copy at another speed: " + problem);
    return report(worst) + " (" + slowest.substr(0, slowest.find(':')) + ")";
}

std::string samePitch() { return speeds(true); }
std::string asATape() { return speeds(false); }

/** A long video at an odd speed: the sound does not drift away. */
std::string longSpeed() {
    std::string note;
    const auto s = load(CLIPS + "sounds/long.mp4");
    const int last = s->frameCount() - 1;
    for (bool keeps : {true, false}) {
        const Segment g = {s, 0, last, {}, {.speed = 333, .keepsPitch = keeps}};
        const Layout layout = Layout::of({g}, NANO);
        SoundTrack t = converted(SoundCodec::Pcm);
        SoundStream sound(t, layout);
        // Only the end counts, but all before it has to be read.
        Decoded d;
        d.rate = 48000;
        d.ch.resize(2);
        const int64_t from = std::max<int64_t>(0, sound.length() - 20 * 48000);
        std::vector<float> a(8192), b(8192);
        for (int64_t at = 0; at < sound.length(); at += 8192) {
            float* planes[] = {a.data(), b.data()};
            const int n = int(std::min<int64_t>(8192, sound.length() - at));
            sound.read(planes, 0, n);
            if (at < from) continue;
            if (d.ch[0].empty()) d.start = double(at) / 48000;
            for (int c : {0, 1}) d.ch[c].insert(d.ch[c].end(), planes[c], planes[c] + n);
        }
        const auto beeps = beepsOf(d);
        require(beeps.size() > 5, "only " + std::to_string(beeps.size()) + " beeps at the end of " + std::to_string(sound.length() / 48000) + " s");
        double worst = 0;
        for (auto& x : beeps) {
            const double k = x.at * 3.33;
            if (x.at - d.start > 0.1) worst = std::max(worst, std::abs(k - std::round(k)) / 3.33);
        }
        note += (keeps ? "same pitch " : ", as a tape ") + ms(worst);
        require(worst < 0.02, note);
    }
    return note;
}

/** Ramps, reversed parts and frozen frames, for the picture and the sound. The times are worked out here once more, step by step. */
std::string motions() {
    const auto s = load(CLIPS + "h264_nobf.mp4");
    constexpr int64_t FRAME = SECOND / 25;
    const auto ramp = [](int from, int to, bool keeps, bool reversed) {
        Motion m;
        m.speed = from, m.endSpeed = to, m.rampStart = 40 * FRAME, m.rampEnd = 100 * FRAME, m.keepsPitch = keeps, m.reversed = reversed;
        return m;
    };
    std::vector<std::pair<std::string, std::vector<Segment>>> edits;
    for (bool keeps : {true, false}) {
        const std::string pitch = keeps ? "" : " as a tape";
        for (auto [from, to] : {std::pair(100, 200), {400, 100}, {50, 100}, {25, 400}}) {
            const std::string name = "ramp " + std::to_string(from) + "-" + std::to_string(to) + pitch;
            edits.push_back({name, {{s, 5, 20}, {s, 30, 139, {}, ramp(from, to, keeps, false)}, {s, 15, 69}}});
            // A cut inside of a ramp changes nothing.
            edits.push_back({name + " cut", {{s, 30, 70, {}, ramp(from, to, keeps, false)}, {s, 71, 139, {}, ramp(from, to, keeps, false)}}});
        }
        edits.push_back({"reversed ramp" + pitch, {{s, 5, 20}, {s, 30, 139, {}, ramp(100, 200, keeps, true)}, {s, 15, 69}}});
        edits.push_back({"reversed twice as fast" + pitch, {{s, 30, 139, {}, {.speed = 200, .keepsPitch = keeps, .reversed = true}}, {s, 15, 69}}});
        edits.push_back({"reversed at half the speed" + pitch, {{s, 30, 139, {}, {.speed = 50, .keepsPitch = keeps, .reversed = true}}, {s, 15, 69}}});
    }
    edits.push_back({"reversed", {{s, 5, 20}, {s, 0, 149, {}, {.reversed = true}}, {s, 15, 69}}});
    edits.push_back({"frozen", {{s, 0, 60}, {s, 60, 60, {}, {.hold = 1500 * MS}}, {s, 61, 149}}});
    edits.push_back({"still with sound", {{s, 0, 60}, {s, 61, 99, {}, {.still = 61}}, {s, 100, 149}}});
    double worst = 0;
    std::string at;
    for (auto& [name, edit] : edits) try {
            Result r;
            r.path = TEMP + "/motion_" + std::to_string(getpid()) + ".mkv";
            const int fd = openFd(r.path, O_RDWR | O_CREAT | O_TRUNC);
            VideoEncoding how;
            how.encoder = Encoder::X264, how.effort = 0;
            reencodeSegments(*s, edit, {converted(SoundCodec::Pcm)}, 0, Container::Mkv, fd, nullptr, {}, {}, how);
            close(fd);
            r.video = load(r.path);
            // The place in the source for each tenth of a millisecond.
            struct Moment {
                double place, speed;
                int segment;
            };
            std::vector<Moment> moments;
            std::vector<std::pair<double, int>> shown;
            std::vector<double> cuts = {0};
            constexpr double STEP = 1e-4;
            for (size_t i = 0; i < edit.size(); i++) {
                const Segment& g = edit[i];
                const Motion& m = g.motion;
                const double first = g.first / 25., end = (g.last + 1) / 25., a = double(m.rampStart) / 1e9, b = double(m.rampEnd) / 1e9;
                double place = m.reversed ? end : first, length = 0;
                int last = -1;
                while (m.hold ? length < double(m.hold) / 1e9 - STEP / 2 : m.reversed ? place > first + 1e-9 : place < end - 1e-9) {
                    double speed = m.speed / 100.;
                    // Even in time is this in space.
                    if (m.hasRamp()) speed = place <= a ? m.speed / 100. : place >= b ? m.endSpeed / 100. : std::sqrt(speed * speed + (m.endSpeed * m.endSpeed / 1e4 - speed * speed) * (place - a) / (b - a));
                    const int frame = m.still >= 0 ? m.still : m.hold ? g.first : std::clamp(int(m.reversed ? std::ceil(place * 25 - 1e-6) - 1 : std::floor(place * 25 + 1e-6)), g.first, g.last);
                    if (frame != last) shown.push_back({cuts.back() + length, last = frame});
                    moments.push_back({m.hold ? -1 : place, m.reversed ? -speed : speed, int(i)});
                    if (!m.hold) place += (m.reversed ? -speed : speed) * STEP;
                    length += STEP;
                }
                cuts.push_back(cuts.back() + length);
            }
            const double length = cuts.back(), tb = av_q2d(r.video->video()->time_base);
            const double is = double(r.video->frameEnd(r.video->frameCount() - 1) - r.video->frame(0).pts) * tb;
            require(std::abs(is - length) < 0.045, "it takes " + std::to_string(is) + " s instead of " + std::to_string(length));

            auto numbers = codes(*r.video);
            size_t k = 0;
            for (size_t i = 0; i < numbers.size(); i++) {
                if (i && numbers[i] == numbers[i - 1] && (k + 1 >= shown.size() || shown[k + 1].second != numbers[i])) continue;  // one that stays
                if (i) k++;
                require(k < shown.size() && numbers[i] == shown[k].second, "frame " + std::to_string(i) + " is " + std::to_string(numbers[i]));
                const double when = double(r.video->frame(int(i)).pts - r.video->frame(0).pts) * tb;
                require(std::abs(when - shown[k].first) < 0.003, "frame " + std::to_string(i) + " comes " + ms(when - shown[k].first) + " late");
            }
            require(k + 1 == shown.size(), "only " + std::to_string(k + 1) + " of " + std::to_string(shown.size()) + " frames");

            // A beep is heard in the first tenth of each second of the source, so there has to be sound then and silence else.
            const Decoded d = decode(*r.video, 0);
            checkEnd(d, length, 0.06);
            const auto& v = d.ch[0];
            const int block = d.rate / 1000;
            for (size_t i = 0; i < moments.size(); i += 10) {
                const Moment& m = moments[i];
                const double when = double(i) * STEP;
                if (std::any_of(cuts.begin(), cuts.end(), [&](double c) { return std::abs(c - when) < 0.15; })) continue;
                const size_t sample = size_t(when * d.rate);
                if (sample + block > v.size()) break;
                float loud = 0;
                for (int j = 0; j < block; j++) loud = std::max(loud, std::abs(v[sample + j]));
                const double part = m.place < 0 ? 0.5 : m.place - std::floor(m.place);
                // How far this is inside of a beep, or of silence: in the time that is less strict of the source's and the result's.
                const double inside = std::min(std::abs(part), std::abs(part - 0.1)), rest = std::min({inside, 1 - part});
                const bool beeps = part < 0.1, isLoud = loud > 0.2, isQuiet = loud < 0.05;
                if (beeps ? isLoud : isQuiet) continue;
                const double off = rest / std::max(1., std::abs(m.speed));
                if (off > worst) worst = off, at = name;
                require(off < 0.02, std::string(beeps ? "silence" : "sound") + " at " + std::to_string(when) + " s, " + ms(off) + " from where that ends");
            }
            // The pitch, in the middle of the beeps.
            for (auto& b : beepsOf(d)) {
                const size_t i = size_t((b.at + 0.01) / STEP);
                if (i >= moments.size() || std::any_of(cuts.begin(), cuts.end(), [&](double c) { return std::abs(c - b.at) < 0.5; })) continue;
                const double speed = std::abs(moments[i].speed), hz = 1000 * (edit[size_t(moments[i].segment)].motion.keepsPitch ? 1 : speed);
                require(std::abs(b.hz / hz - 1) < 0.12, "a beep of " + std::to_string(b.hz) + " Hz instead of " + std::to_string(hz));
            }
            done(r);
        } catch (const std::exception& e) {
            throw Error(name + ": " + e.what());
        }
    for (Motion m : {Motion{.reversed = true}, Motion{.silent = true}, Motion{.still = 0}, ramp(100, 200, true, false)})
        require(!problemIn([&] { write({{s, 0, s->frameCount() - 1, {}, m}}, {}, Container::Mkv); }).empty(), "a copy cannot do this");
    return report(worst) + " (" + at + "), " + std::to_string(edits.size()) + " edits";
}

/** Backwards through groups that are longer than what is kept of them, from formats with and without B-frames. */
std::string backwards() {
    std::string note;
    for (const char* name : {"h264_bf.mp4", "h264_nobf.mkv", "hevc_bf.mov", "vp9.mkv", "sounds/long.mp4"}) {
        const auto s = load(CLIPS + name);
        const int last = std::min(s->frameCount() - 1, 499);
        const int bytes = av_image_get_buffer_size(AV_PIX_FMT_YUV420P, s->videoParams()->width, s->videoParams()->height, 1);
        FrameDecoder few(*s, int64_t(20) * bytes);
        for (int n = last; n >= 0; n--) require(readBarcode(few.get(n)) == n, std::string(name) + ": frame " + std::to_string(n) + " is another one");
        note += std::string(note.empty() ? "" : ", ") + name;
    }
    return note;
}

/** Playing jumps to any place, and what is heard there is what an export has. */
std::string motionSeeks() {
    const auto s = load(CLIPS + "h264_nobf.mp4");
    double worst = 0;
    for (Motion m : {Motion{.reversed = true}, Motion{.speed = 150, .keepsPitch = false}, Motion{.speed = 50, .keepsPitch = false, .reversed = true},
                     Motion{.speed = 100, .keepsPitch = false, .rampStart = SECOND, .rampEnd = 5 * SECOND, .endSpeed = 300}}) {
        const Layout layout = Layout::of({{s, 0, 9}, {s, 0, 149, {}, m}}, NANO);
        SoundStream whole(converted(SoundCodec::Pcm), layout), part(converted(SoundCodec::Pcm), layout);
        std::vector<float> all[2], some[2] = {std::vector<float>(4096), std::vector<float>(4096)};
        for (auto& a : all) a.resize(size_t(whole.length()));
        float *to[] = {all[0].data(), all[1].data()}, *into[] = {some[0].data(), some[1].data()};
        whole.read(to, 0, int(whole.length()));
        for (int64_t at : {whole.length() / 2, whole.length() / 5, whole.length() * 4 / 5, whole.length() / 3}) {
            // Where there is a beep.
            while (at + 4096 < whole.length() && std::abs(all[0][size_t(at)]) < 0.1f) at++;
            at = std::max<int64_t>(0, std::min(at - 1000, whole.length() - 4096));
            part.seek(at);
            part.read(into, 0, 4096);
            for (int i = 0; i < 4096; i++) worst = std::max(worst, double(std::abs(some[0][size_t(i)] - all[0][size_t(at + i)])));
        }
    }
    require(worst < 0.02, "samples differ by " + std::to_string(worst));
    return "largest difference " + std::to_string(worst);
}

/** Bands and compression on tones, as calculated: the bands by where they act, compression by its threshold and ratio on the RMS level. */
std::string shapes() {
    constexpr int RATE = 48000;
    AVChannelLayout mono = AV_CHANNEL_LAYOUT_MONO;
    // The level in dB that a tone of this amplitude has after the shape.
    const auto after = [&](const Shape& shape, double hz, double amplitude) {
        Shaper shaper(shape, RATE, mono);
        Decoded d;
        d.rate = RATE;
        d.ch.assign(1, std::vector<float>(size_t(3) * RATE));
        for (size_t i = 0; i < d.ch[0].size(); i++) d.ch[0][i] = float(amplitude * sin(2 * M_PI * hz * double(i) / RATE));
        float* planes[] = {d.ch[0].data()};
        // In pieces of different sizes, as playing reads them.
        for (int at = 0, n = 1; at < int(d.ch[0].size()); at += n, n = n * 3 % 5000 + 1) shaper.process(planes, at, std::min(n, int(d.ch[0].size()) - at));
        return 20 * log10(tone(d, 0, hz, 1.5, 3) / amplitude);
    };
    std::string notes;
    const auto expect = [&](const std::string& what, double is, double want, double within) {
        require(std::abs(is - want) <= within, what + ": " + std::to_string(is) + " dB instead of " + std::to_string(want));
        notes += what + " " + std::to_string(std::lround(is * 10) / 10.0).substr(0, 5) + ", ";
    };
    for (int g : {6, -9}) {
        expect("bass " + std::to_string(g) + " at 20 Hz", after({.bass = g}, 20, 0.3), g, 0.6);
        expect("bass at 100 Hz", after({.bass = g}, 100, 0.3), g / 2.0, 1);
        expect("bass at 5 kHz", after({.bass = g}, 5000, 0.3), 0, 0.3);
        expect("middle " + std::to_string(g) + " at 1 kHz", after({.middle = g}, 1000, 0.3), g, 0.2);
        expect("middle at 100 Hz", after({.middle = g}, 100, 0.3), 0, 0.5);
        expect("middle at 10 kHz", after({.middle = g}, 10000, 0.3), 0, 0.5);
        expect("treble " + std::to_string(g) + " at 20 kHz", after({.treble = g}, 20000, 0.3), g, 0.8);
        expect("treble at 8 kHz", after({.treble = g}, 8000, 0.3), g / 2.0, 1);
        expect("treble at 300 Hz", after({.treble = g}, 300, 0.3), 0, 0.3);
    }
    // Compression, calculated sample by sample as acompressor describes it: the square of each sample is followed quickly when it rises
    // (attack) and slowly when it falls (release); above the threshold, the level grows by only 1/ratio. So a tone counts nearly by its peaks.
    const double thresholds[] = {-18, -24, -30}, ratios[] = {2, 4, 8}, attacks[] = {20, 10, 5}, releases[] = {250, 200, 150};
    for (int c = 1; c <= 3; c++) {
        Decoded d;
        d.rate = RATE;
        d.ch.assign(1, std::vector<float>(size_t(3) * RATE));
        const double threshold = log(pow(10.0, thresholds[c - 1] / 20)), kneeStop = threshold + log(sqrt(2.8));
        const double attack = std::min(1.0, 4000 / (attacks[c - 1] * RATE)), release = std::min(1.0, 4000 / (releases[c - 1] * RATE));
        double follow = 0, lowest = 1e9;
        for (size_t i = 0; i < d.ch[0].size(); i++) {
            const double x = 0.7 * sin(2 * M_PI * 440 * double(i) / RATE), square = x * x;
            follow += (square - follow) * (square > follow ? attack : release);
            const double level = 0.5 * log(follow);
            if (i > size_t(RATE)) lowest = std::min(lowest, level);
            d.ch[0][i] = float(x * (level > kneeStop ? exp((level - threshold) / ratios[c - 1] + threshold - level) : 1));
        }
        require(lowest > kneeStop, "the calculation does not cover the knee");
        expect("compression " + std::to_string(c), after({.compression = c}, 440, 0.7), 20 * log10(tone(d, 0, 440, 1.5, 3) / 0.7), 0.2);
        expect("below its threshold", after({.compression = c}, 440, 0.004), 0, 0.1);
    }
    return notes;
}

/** With a shape, a seek still gives the samples of an export. */
std::string shapeSeeks() {
    const auto a = load(CLIPS + "pairs/h264_first.mp4"), b = load(CLIPS + "insert.mp4");
    const auto layout = Layout::of({{a, 13, 61}, {b, 5, 50}, {a, 0, 99}}, NANO);
    SoundTrack t = converted(SoundCodec::Pcm);
    t.shape = {.compression = 3, .bass = 12, .middle = -5, .treble = 7};
    t.gain = 0.5;
    SoundStream all(t, layout), some(t, layout);
    const auto n = static_cast<int>(all.length());
    std::vector<std::vector<float>> full(2, std::vector<float>(n)), part(2, std::vector<float>(5000));
    float *whole[2] = {full[0].data(), full[1].data()}, *piece[2] = {part[0].data(), part[1].data()};
    for (int at = 0; at < n; at += 4096) all.read(whole, at, std::min(4096, n - at));
    double worst = 0, loudest = 0;
    std::mt19937 random(2);
    for (int i = 0; i < 40; i++) {
        const int at = i == 0 ? 0 : int(random() % unsigned(n - 5000));
        some.seek(at);
        some.read(piece, 0, 5000);
        for (int c = 0; c < 2; c++)
            for (int k = 0; k < 5000; k++) worst = std::max(worst, double(std::abs(part[c][k] - full[c][at + k]))), loudest = std::max(loudest, double(std::abs(full[c][at + k])));
    }
    require(loudest > 0.05, "nothing to hear");
    require(worst < 0.001, "after a seek, samples differ by " + std::to_string(worst));
    std::string path;
    FilePtr f;
    const Decoded d = save(t, layout, Container::Wav, &path, &f);
    require(int(d.ch[0].size()) == n, "the export has another length");
    for (int k = 0; k < n; k++) require(std::abs(d.ch[1][k] - full[1][k]) < 1.01 / 32768, "the export differs at sample " + std::to_string(k));
    f.reset();
    remove(path.c_str());
    return "after a seek, samples differ by up to " + std::to_string(worst);
}

/** A WAV file of 16-bit stereo at 48 kHz, with the same in both channels. */
FilePtr wavOf(const std::string& name, double seconds, const std::function<double(double)>& value) {
    const std::string path = TEMP + "/" + name + "_" + std::to_string(getpid()) + ".wav";
    constexpr int RATE = 48000;
    const auto n = uint32_t(seconds * RATE);
    std::vector<int16_t> data(size_t(n) * 2);
    for (uint32_t i = 0; i < n; i++) data[2 * i] = data[2 * i + 1] = int16_t(std::lround(std::clamp(value(double(i) / RATE), -1.0, 1.0) * 32767));
    FILE* f = fopen(path.c_str(), "wb");
    if (!f) throw Error("cannot write " + path);
    const auto put32 = [&](uint32_t v) { fwrite(&v, 4, 1, f); };
    const auto put16 = [&](uint16_t v) { fwrite(&v, 2, 1, f); };
    fwrite("RIFF", 1, 4, f), put32(36 + n * 4), fwrite("WAVEfmt ", 1, 8, f), put32(16), put16(1), put16(2), put32(RATE), put32(RATE * 4), put16(4), put16(16);
    fwrite("data", 1, 4, f), put32(n * 4), fwrite(data.data(), 2, data.size(), f);
    fclose(f);
    return loadSound(path);
}

/** All of a stream, read in pieces of different sizes, as playing reads them. */
Decoded readAll(SoundStream& s, int64_t from = 0, int64_t count = -1) {
    Decoded d;
    d.rate = s.format().rate;
    if (count < 0) count = s.length() - from;
    d.ch.assign(size_t(s.format().layout.nb_channels), std::vector<float>(size_t(count)));
    s.seek(from);
    for (int64_t at = 0, n = 1; at < count; at += n, n = n * 7 % 6000 + 1) {
        n = std::min(n, count - at);
        std::vector<float*> to;
        for (auto& c : d.ch) to.push_back(c.data() + at);
        s.read(to.data(), 0, int(n));
    }
    return d;
}

/** Another pitch of a steady tone: the new note, the old one gone, the same strength and length. And beeps stay where they were. */
std::string pitches() {
    const auto s = load(CLIPS + "h264_nobf.mp4");
    const auto layout = Layout::of({whole(s)}, NANO);
    const auto tone440 = wavOf("tone440", 7, [](double t) { return 0.5 * sin(2 * M_PI * 440 * t); });
    std::string notes;
    for (int p : {-12, -7, -1, 3, 12}) {
        SoundTrack t = converted(SoundCodec::Pcm);
        t.file = tone440;
        t.pitch = p;
        SoundStream stream(t, layout);
        const Decoded d = readAll(stream);
        require(int64_t(d.ch[0].size()) == av_rescale(layout.length, 48000, NANO.den), "another length");
        const double hz = 440 * pow(2.0, p / 12.0), is = tone(d, 0, hz, 1, 5), old = tone(d, 0, 440, 1, 5);
        require(std::abs(20 * log10(is / 0.5)) < 1, std::to_string(p) + " semitones: the tone has " + std::to_string(20 * log10(is / 0.5)) + " dB");
        require(old < 0.02, std::to_string(p) + " semitones: the old tone is still there with " + std::to_string(old));
        notes += std::to_string(p) + ": " + std::to_string(20 * log10(is / 0.5)).substr(0, 5) + " dB, ";
    }
    // The videos' own beeps of 1000 Hz, each second, a fifth higher, at the same times.
    SoundTrack plain = converted(SoundCodec::Pcm), higher = plain;
    higher.pitch = 7;
    SoundStream a(plain, layout), b(higher, layout);
    const auto was = beepsOf(readAll(a)), is = beepsOf(readAll(b));
    require(was.size() == is.size() && was.size() >= 5, std::to_string(is.size()) + " beeps instead of " + std::to_string(was.size()));
    double worst = 0;
    for (size_t i = 0; i < is.size(); i++) {
        worst = std::max(worst, std::abs(is[i].at - was[i].at));
        require(std::abs(is[i].hz / (1000 * pow(2.0, 7 / 12.0)) - 1) < 0.03, "a beep of " + std::to_string(is[i].hz) + " Hz");
    }
    require(worst < 0.012, "a beep moved by " + ms(worst));
    return notes + "beeps moved by up to " + ms(worst);
}

/** Something like a voice, a buzz with the strong parts of a vowel that comes in syllables, with a steady hiss. In the first second and after the last one, only the hiss. */
double voice(double t) {
    if (t < 1 || t > 6) return 0;
    double v = 0;
    const double phase = 2 * M_PI * (130 * t + 1.5 * sin(2 * M_PI * 1.3 * t));
    for (int k = 1; k < 30; k++) v += sin(k * phase) * (exp(-pow((130 * k - 600) / 250.0, 2)) + 0.5 * exp(-pow((130 * k - 1500) / 300.0, 2)) + 0.05 / k);
    return 0.12 * v * std::max(0.0, sin(2 * M_PI * 3 * t));
}

/** Noise goes and the voice stays, at its time and with the same length, whatever the rate. Less of it leaves the original in. A seek gives what playing gives. */
std::string noises() {
    useNoiseModel("../main/assets/noise/rnnoise.rnnn");
    const auto s = load(CLIPS + "h264_nobf.mp4");
    const auto layout = Layout::of({whole(s)}, NANO);
    std::mt19937 random(5);
    std::normal_distribution<double> hiss(0, 0.02);
    const auto noisy = wavOf("noisy", 9, [&](double t) { return voice(t) + hiss(random); });
    const auto rms = [](const Decoded& d, double from, double to) {
        double sum = 0;
        const auto a = size_t(from * d.rate), b = std::min(size_t(to * d.rate), d.ch[0].size());
        for (size_t i = a; i < b; i++) sum += d.ch[0][i] * d.ch[0][i];
        return sqrt(sum / double(b - a));
    };
    std::string notes;
    for (const int rate : {48000, 44100, 32000}) {
        SoundTrack t = converted(SoundCodec::Pcm, rate);
        t.file = noisy;
        SoundStream plain(t, layout);
        const Decoded was = readAll(plain);
        t.noise = 100;
        SoundStream clean(t, layout), seeking(t, layout);
        const Decoded is = readAll(clean);
        require(is.ch[0].size() == was.ch[0].size(), "another length");
        const double less = 20 * log10(rms(was, 0.6, 1) / rms(is, 0.6, 1)), kept = 20 * log10(rms(is, 1.5, 4.5) / rms(was, 1.5, 4.5));
        require(less > 15, "the noise is only " + std::to_string(less) + " dB quieter");
        require(std::abs(kept) < 3, "the voice changed by " + std::to_string(kept) + " dB");
        // At which distance both fit best, in samples.
        int best = 0;
        double most = 0;
        for (int by = -rate / 50; by <= rate / 50; by++) {
            double sum = 0;
            for (int i = rate * 3 / 2; i < rate * 4; i += 3) sum += was.ch[0][size_t(i)] * is.ch[0][size_t(i + by)];
            if (sum > most) most = sum, best = by;
        }
        require(std::abs(best) <= 1, "the voice moved by " + std::to_string(best) + " samples");
        double off = 0;
        for (const int at : {1, rate / 3, rate * 5 / 2 + 7, rate * 4 + 123}) {
            const Decoded late = readAll(seeking, at, 5000);
            for (size_t i = 0; i < 5000; i++) off = std::max(off, double(std::abs(late.ch[1][i] - is.ch[1][size_t(at) + i])));
        }
        require(off < 0.02, "after a seek, samples differ by " + std::to_string(off));
        // With only one percent of it, what comes out is nearly the original, sample by sample.
        t.noise = 1;
        SoundStream little(t, layout);
        const Decoded nearly = readAll(little);
        double worst = 0;
        for (size_t i = 0; i < nearly.ch[0].size(); i++) worst = std::max(worst, double(std::abs(nearly.ch[0][i] - was.ch[0][i])));
        require(worst < 0.03, "with one percent, a sample is off by " + std::to_string(worst));
        notes += std::to_string(rate) + ": noise -" + std::to_string(less).substr(0, 4) + " dB, voice " + std::to_string(kept).substr(0, 4) + " dB, moved " + std::to_string(best) +
                 ", seeks " + std::to_string(off).substr(0, 6) + ", 1 % " + std::to_string(worst).substr(0, 6) + "; ";
    }
    return notes;
}

/** Silent parts of a tone with known gaps: true silence, a short gap and a quiet hum, found where they are, with 0.1 s left at each end. */
std::string silences() {
    const auto s = load(CLIPS + "h264_nobf.mp4");
    const auto gaps = wavOf("gaps", 6, [](double t) {
        if (t >= 1.0 && t < 2.5) return 0.0;
        if (t >= 3.0 && t < 3.6) return 0.0;
        if (t >= 4.2 && t < 5.4) return 0.003 * sin(2 * M_PI * 440 * t);  // -50 dBFS
        return 0.3 * sin(2 * M_PI * 440 * t);
    });
    SoundTrack t = converted(SoundCodec::Pcm);
    t.file = gaps;
    const auto found = [&](double limitDb, double shortest, int64_t startUs = 0) {
        const auto layout = Layout::of({whole(s)}, NANO, startUs * 1000);
        return silencesOf(t, layout, pow(10, limitDb / 20), std::llrint(shortest * 1e6), 100000, nullptr);
    };
    double worst = 0;
    const auto expect = [&](const std::vector<std::pair<int64_t, int64_t>>& got, std::vector<std::pair<double, double>> wanted, const std::string& what) {
        std::string list;
        for (auto& [a, b] : got) list += " " + std::to_string(a) + "-" + std::to_string(b);
        require(got.size() == wanted.size(), what + ": found" + list);
        for (size_t i = 0; i < got.size(); i++)
            for (auto [is, should] : {std::pair{got[i].first, wanted[i].first}, std::pair{got[i].second, wanted[i].second}}) {
                worst = std::max(worst, std::abs(double(is) / 1e6 - should));
                require(std::abs(double(is) / 1e6 - should) < 0.020, what + ": found" + list);
            }
    };
    expect(found(-40, 1), {{1.1, 2.4}, {4.3, 5.3}}, "-40 dB, 1 s");
    expect(found(-60, 1), {{1.1, 2.4}}, "-60 dB, 1 s");
    expect(found(-40, 0.5), {{1.1, 2.4}, {3.1, 3.5}, {4.3, 5.3}}, "-40 dB, 0.5 s");
    expect(found(-20, 5), {}, "-20 dB, 5 s");
    // From 1.5 s in the file on, the times are those of the result, and after the file there is silence.
    expect(found(-40, 0.3, 1500000), {{0.1, 0.9}, {1.6, 2.0}, {2.8, 3.8}, {4.6, 5.9}}, "from 1.5 s, where the file ends at 4.5 s");
    bool refused = false;
    try {
        found(-40, 0.2);
    } catch (const Error&) {
        refused = true;
    }
    require(refused, "a length shorter than both margins is taken");
    return "found within " + ms(worst);
}

/** An added file at another tempo: its beeps come sooner or later, and stay as high. */
std::string tempos() {
    const auto s = load(CLIPS + "h264_nobf.mp4");
    std::string notes;
    for (int tempo : {25, 50, 150, 400})
        for (double start : {0., 1.4})
            for (int shift : {0, 300}) {
                const auto layout = Layout::of({whole(s)}, NANO, std::llrint(start * 1e9));
                SoundTrack t = converted(SoundCodec::Pcm);
                t.file = loadSound("beep.wav");
                t.tempo = tempo;
                t.shift = shift * MS;
                SoundStream stream(t, layout);
                const Decoded d = readAll(stream);
                auto beeps = beepsOf(d);
                // Close to the end, a beep may be cut off.
                std::erase_if(beeps, [](const Beep& b) { return b.at > 5.85; });
                // Beep k of the file is at second k of it, which starts at the shift in the edited video.
                std::vector<double> want;
                for (int k = 0; k < 8; k++)
                    if (const double at = shift / 1e3 + k * 100.0 / tempo - start; at >= 0 && at < 5.85) want.push_back(at);
                const std::string name = std::to_string(tempo) + "% from " + ms(start) + " shifted " + std::to_string(shift) + ": ";
                require(beeps.size() == want.size(), name + std::to_string(beeps.size()) + " beeps instead of " + std::to_string(want.size()));
                for (size_t i = 0; i < want.size(); i++) {
                    // Pieces of slow sound are not slow themselves, so the error counts in the time of the file.
                    require(std::abs(beeps[i].at - want[i]) * std::min(1.0, tempo / 100.0) < 0.012, name + "a beep at " + std::to_string(beeps[i].at) + " instead of " + std::to_string(want[i]));
                    // As high as before: much more of 3000 Hz than of what a tape at that speed would give.
                    const double from = beeps[i].at + 0.01, to = from + 0.08 * 100 / tempo;
                    if (to < 5.9) require(tone(d, 0, 3000, from, to) > 4 * tone(d, 0, 30.0 * tempo, from, to), name + "the beep at " + std::to_string(beeps[i].at) + " is not 3000 Hz");
                }
            }
    return "beeps within 12 ms";
}

/** The volume curve and the fades multiply each sample with what the calculation gives, after the gain; normalizing does not hear them. */
std::string envelopes() {
    const auto s = load(CLIPS + "h264_nobf.mp4");
    const auto layout = Layout::of({{s, 0, 74}, {s, 25, 149}}, NANO, 2 * SECOND);
    const auto noise = wavOf("noise", 9, [](double t) { return 0.3 * sin(2 * M_PI * 440 * t) + 0.2 * sin(2 * M_PI * 3001 * t * t); });
    SoundTrack plain = converted(SoundCodec::Pcm);
    plain.file = noise;
    plain.gain = 0.5;
    SoundTrack t = plain;
    t.curve = {{1.0, -6}, {2.5, 12}, {4.0, -40}};
    t.ramps = {{-1e9, 1e9, 0, 0.8}, {-1e9, 1e9, 8.0, 6.0}, {3.0, 5.0, 4.5, 3.5}};
    const auto expected = [&](double time) {
        double db = time <= 1 ? -6 : time >= 4 ? -40 : time < 2.5 ? -6 + 18 * (time - 1) / 1.5 : 12 - 52 * (time - 2.5) / 1.5;
        double f = pow(10.0, db / 20) * std::clamp(time / 0.8, 0.0, 1.0) * std::clamp((8 - time) / 2, 0.0, 1.0);
        if (time >= 3 && time < 5) f *= std::clamp(4.5 - time, 0.0, 1.0);
        return f;
    };
    SoundStream a(plain, layout), b(t, layout);
    const Decoded x = readAll(a), y = readAll(b);
    double worst = 0;
    for (size_t i = 0; i < x.ch[0].size(); i++) {
        const double want = std::clamp(x.ch[0][i] * expected(double(i) / x.rate), -1.0, 1.0);
        worst = std::max(worst, std::abs(y.ch[0][i] - want));
    }
    require(worst < 1e-5, "a sample differs by " + std::to_string(worst));
    require(std::abs(peakOf(t, layout, nullptr) - peakOf(plain, layout, nullptr)) < 1e-6, "normalizing hears the curve");
    // Seeks give the same, and so does the export.
    SoundStream c(t, layout);
    for (int64_t at : {int64_t(12345), int64_t(48000 * 3), int64_t(48000 * 5 + 7)}) {
        const Decoded z = readAll(c, at, 9000);
        for (size_t i = 0; i < z.ch[0].size(); i++) require(z.ch[0][i] == y.ch[0][size_t(at) + i], "a seek gives another sample");
    }
    std::string path;
    FilePtr f;
    const Decoded e = save(t, layout, Container::Wav, &path, &f);
    require(e.ch[0].size() == y.ch[0].size(), "the export has another length");
    for (size_t k = 0; k < e.ch[0].size(); k++) require(std::abs(e.ch[0][k] - y.ch[0][k]) < 1.01 / 32768, "the export differs at sample " + std::to_string(k));
    f.reset();
    remove(path.c_str());
    return "largest difference " + std::to_string(worst);
}

/**
 * With another pitch, a seek gives the sound that playing up to there gives, as loud in each second, but not each sample: the Tempo
 * chooses its pieces by what it played before, so the ends of sounds can move by a few ms. The export gives exactly what playing gives.
 */
std::string pitchSeeks() {
    const auto a = load(CLIPS + "pairs/h264_first.mp4"), b = load(CLIPS + "insert.mp4");
    const auto layout = Layout::of({{a, 13, 61}, {b, 5, 50}, {a, 0, 99}}, NANO);
    double worst = 0, loudest = 0;
    for (int p : {-12, -5, 4, 12}) {
        SoundTrack t = converted(SoundCodec::Pcm);
        t.pitch = p;
        if (p == 4) t.shape = {.compression = 2, .bass = 4};
        SoundStream all(t, layout), some(t, layout);
        const Decoded full = readAll(all);
        const auto n = int64_t(full.ch[0].size());
        constexpr int LONG = 48000;
        std::mt19937 random(5);
        for (int i = 0; i < 20; i++) {
            const int64_t at = i == 0 ? 0 : int64_t(random() % unsigned(n - LONG));
            const Decoded part = readAll(some, at, LONG);
            double one = 0, other = 0;
            for (int k = 0; k < LONG; k++) one += double(part.ch[0][size_t(k)]) * part.ch[0][size_t(k)], other += double(full.ch[0][size_t(at + k)]) * full.ch[0][size_t(at + k)];
            loudest = std::max(loudest, sqrt(other / LONG));
            if (other / LONG > 1e-4) worst = std::max(worst, std::abs(10 * log10((one + 1e-12) / other)));
        }
        std::string path;
        FilePtr f;
        const Decoded e = save(t, layout, Container::Wav, &path, &f);
        require(int64_t(e.ch[0].size()) == n, "the export has another length");
        for (int64_t k = 0; k < n; k++) require(std::abs(e.ch[0][size_t(k)] - full.ch[0][size_t(k)]) < 1.01 / 32768, "the export differs at sample " + std::to_string(k));
        f.reset();
        remove(path.c_str());
    }
    require(loudest > 0.05, "nothing to hear");
    require(worst < 1, "after a seek, a second is " + std::to_string(worst) + " dB louder or quieter");
    return "after a seek, a second differs by up to " + std::to_string(worst).substr(0, 4) + " dB";
}

/** In a transition, each sample is the sum of both parts alone, the one getting quieter as evenly as the other gets louder. A seek changes nothing. */
std::string crossfades() {
    const auto one = load(CLIPS + "golden/bars.mp4"), two = load(CLIPS + "golden/cam_a.mp4");
    // 2 s and 3 s with 1 s of both. The pictures do not matter here.
    const Segment a{one, 0, 49}, b{two, 100, 174};
    Segment c = b;
    c.transition = {Transition::Kind::Wipe, SECOND, {}};
    const SoundTrack t = converted(SoundCodec::Pcm);
    const auto layout = Layout::of({a, c}, NANO);
    require(layout.length == 4 * SECOND, "the edit takes " + ms(double(layout.length) / 1e9));
    SoundStream s1(t, Layout::of({a}, NANO)), s2(t, Layout::of({b}, NANO)), both(t, layout), seeking(t, layout);
    const Decoded x = readAll(s1), y = readAll(s2), d = readAll(both);
    double worst = 0, loud = 0;
    for (int64_t i = 0; i < 4 * 48000; i++) {
        const double share = std::clamp((double(i) - 48000) / 48000, 0., 1.);
        const double want = (i < 96000 ? x.ch[0][size_t(i)] * (1 - share) : 0) + (i >= 48000 ? y.ch[0][size_t(i - 48000)] * share : 0);
        worst = std::max(worst, std::abs(d.ch[0][size_t(i)] - want));
        if (i > 48000 && i < 96000) loud = std::max(loud, std::abs(want));
    }
    require(loud > 0.1, "there is nothing to hear in the transition");
    require(worst < 1e-4, "a sample is off by " + std::to_string(worst));
    double jump = 0;
    for (const int64_t from : {30000, 47999, 60000, 95000, 100000}) {
        const Decoded part = readAll(seeking, from, 20000);
        for (size_t i = 0; i < 20000; i++) jump = std::max(jump, double(std::abs(part.ch[0][i] - d.ch[0][size_t(from) + i])));
    }
    require(jump < 0.01, "after a seek, a sample is off by " + std::to_string(jump));
    return "off by up to " + std::to_string(worst) + ", after a seek " + std::to_string(jump);
}

/** Several tracks as one: the plain sum while that is not too loud, and else turned down to -1 dBFS, evenly and the same after a seek. */
std::string mixes() {
    const auto s = load(CLIPS + "h264_nobf.mp4");
    const auto layout = Layout::of({whole(s)}, NANO);
    constexpr double PI = M_PI;
    // Loud only from 2 to 3 s.
    const auto low = wavOf("mix440", 5, [](double t) { return (t > 2 && t < 3 ? 0.9 : 0.2) * sin(2 * PI * 440 * t); });
    const auto high = wavOf("mix660", 5, [](double t) { return (t > 2 && t < 3 ? 0.8 : 0.3) * sin(2 * PI * 660 * t); });
    SoundTrack one = converted(SoundCodec::Pcm), two = one, mix = one;
    one.file = low, two.file = high;
    mix.parts = {one, two};
    SoundStream a(one, layout), b(two, layout), both(mix, layout), seeking(mix, layout);
    const Decoded x = readAll(a), y = readAll(b), d = readAll(both);
    double sum = 0;
    for (size_t i = 0; i < 48000 * 3 / 2; i++) sum = std::max(sum, std::abs(double(d.ch[0][i]) - x.ch[0][i] - y.ch[0][i]));
    require(sum < 1e-6, "a quiet mix is not the sum, off by " + std::to_string(sum));
    const double loudest = peak(d.ch[0]), lowest = both.report().lowest;
    require(loudest <= 0.89126 && loudest > 0.85, "the loudest sample is " + std::to_string(loudest));
    require(both.report().clipped == 0 && lowest > 0.5 && lowest < 0.56, "turned down to " + std::to_string(lowest));
    // Turned down evenly, both tones keep their proportion and nothing is added between them, as clipping would.
    const double l = tone(d, 0, 440, 2.2, 2.8), h = tone(d, 0, 660, 2.2, 2.8), wrong = tone(d, 0, 880, 2.2, 2.8) + tone(d, 0, 220, 2.2, 2.8);
    require(std::abs(l / h - 9. / 8) < 0.01 && wrong < 0.002, "distorted: " + std::to_string(l) + ", " + std::to_string(h) + ", " + std::to_string(wrong));
    for (const int64_t from : {90000, 96100, 120000, 145000}) {
        const Decoded part = readAll(seeking, from, 9000);
        for (size_t i = 0; i < 9000; i++) require(part.ch[0][i] == d.ch[0][size_t(from) + i], "another sample after a seek");
    }

    // 20 dB more than there is room for, mono and stereo together, with the video's own sound, in files.
    one.gain = 10, two.gain = 10, two.channels = 1;
    mix.parts = {one, two, converted(SoundCodec::Pcm)};
    std::string notes = "turned down to " + std::to_string(lowest).substr(0, 5);
    for (const auto codec : {SoundCodec::Pcm, SoundCodec::Flac, SoundCodec::Aac}) {
        mix.codec = codec;
        Result r = write({whole(s)}, {mix}, Container::Mkv, false);
        require(r.clipped == 0, std::to_string(r.clipped) + " samples were cut off");
        const Decoded e = decode(*r.video, 0);
        require(r.video->soundTracks() == 1 && e.ch.size() == 2, "not one stereo track");
        const double p = std::max(peak(e.ch[0]), peak(e.ch[1]));
        // AAC does not keep each sample.
        require(p <= (codec == SoundCodec::Aac ? 1 : 0.8914) && p > 0.8, "a peak of " + std::to_string(p));
        notes += ", " + std::to_string(p).substr(0, 5);
        done(r);
    }
    require(!copyProblem(mix, layout, Container::Mkv, false).empty(), "a mix was copied");
    return notes;
}

/** The sound of a layer is that of its part of the video, at its own time in the edit, also if the export begins within it, and it is mixed with the rest. */
std::string layerSounds() {
    const auto s = load(CLIPS + "h264_nobf.mp4");
    const auto layout = Layout::of({Segment{s, 0, 74}}, NANO);
    Segment part{s, 30, 54};
    std::string notes;
    for (const bool reversed : {false, true}) {
        part.motion.reversed = reversed;
        SoundTrack own = converted(SoundCodec::Pcm), layer = own, mix = own;
        SoundStream alone(own, Layout::of({part}, NANO)), below(own, layout);
        const Decoded want = readAll(alone), rest = readAll(below);
        const auto length = int64_t(want.ch[0].size());
        require(length == 48000 && peak(want.ch[0]) > 0.05, "a bad part to test with");
        layer.layer = part;
        for (const int64_t begins : {SECOND / 2, int64_t(0), -SECOND / 4, SECOND * 5 / 2}) {
            layer.begins = begins, layer.gain = 0.5;
            mix.parts = {own, layer};
            SoundStream one(layer, layout), both(mix, layout), seeking(layer, layout);
            const Decoded got = readAll(one), sum = readAll(both);
            require(int64_t(got.ch[0].size()) == layout.length * 48000 / SECOND, "the layer changes the length");
            double worst = 0;
            for (int64_t i = 0; i < int64_t(got.ch[0].size()); i++) {
                const int64_t k = i - begins * 48000 / SECOND;
                const double v = k >= 0 && k < length ? 0.5 * want.ch[0][size_t(k)] : 0;
                worst = std::max({worst, std::abs(got.ch[0][size_t(i)] - v), std::abs(sum.ch[0][size_t(i)] - v - rest.ch[0][size_t(i)])});
            }
            require(worst < 1e-4, "a sample is off by " + std::to_string(worst) + (reversed ? ", reversed" : "") + ", from " + ms(double(begins) / 1e9));
            const Decoded late = readAll(seeking, 40000, 9000);
            for (size_t i = 0; i < 9000; i++) require(std::abs(late.ch[0][i] - got.ch[0][40000 + i]) < 1e-3, "another sample after a seek");
            notes = "off by up to " + std::to_string(worst);
        }
    }
    return notes;
}

const std::map<std::string, std::string (*)()> TESTS = {
    {"crossfades", crossfades}, {"layers", layerSounds}, {"mixes", mixes},
    {"silences", silences}, {"noises", noises}, {"pitches", pitches}, {"tempos", tempos}, {"envelopes", envelopes}, {"pitch_seeks", pitchSeeks},
    {"shapes", shapes}, {"shape_seeks", shapeSeeks},
    {"speed", samePitch}, {"tape_speed", asATape}, {"long_speed", longSpeed}, {"motions", motions}, {"backwards", backwards}, {"motion_seeks", motionSeeks},
    {"selection", selection}, {"many_copied", manyCopied}, {"many_reencoded", manyReencoded}, {"shifted_packets", shiftedPackets},
    {"gains", gains}, {"rates", rates}, {"channels", channels}, {"added", added}, {"long_video", longVideo}, {"codecs", codecs},
    {"copied_files", copiedFiles}, {"converted_files", convertedFiles}, {"preview", preview},
    {"failing_storage", failingStorage}, {"empty_track", emptyTrack}, {"late_sound", lateSound}, {"short_sound", shortSound}, {"far_sound", farSound}};

}  // namespace

int main(int argc, char** argv) {
    av_log_set_level(getenv("VERBOSE") ? AV_LOG_WARNING : AV_LOG_FATAL);
    if (argc < 2)
        for (auto& [name, f] : TESTS) printf("%s\n", name.c_str());
    bool ok = true;
    for (int i = 1; i < argc; i++) {
        std::string note;
        bool good = true;
        try {
            note = TESTS.at(argv[i])();
        } catch (const std::exception& e) {
            note = e.what();
            good = ok = false;
        }
        printf("%s %-16s %s\n", good ? "ok  " : "FAIL", argv[i], note.c_str());
        fflush(stdout);
    }
    return ok ? 0 : 1;
}
