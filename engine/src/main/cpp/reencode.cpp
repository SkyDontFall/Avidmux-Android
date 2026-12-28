// SPDX-License-Identifier: GPL-3.0-or-later
#include "reencode.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <map>
#include <optional>

#include "decoder.h"
#include "render.h"
#include "stage.h"
#include "transition.h"

extern "C" {
#include <libavutil/opt.h>
}

namespace {

double seconds(const Source& s, int first, int last) {
    return (s.frameEnd(last) - s.frame(first).pts) * av_q2d(s.video()->time_base);
}

/** Bits per second of the busier of the whole video and the chosen part. */
double sourceBitrate(const Source& s, int first, int last) {
    double all = 0, part = 0;
    for (auto& p : s.packets()) {
        all += p.size;
        if (p.frame >= first && p.frame <= last) part += p.size;
    }
    return 8 * std::max(all / seconds(s, 0, s.frameCount() - 1), part / seconds(s, first, last));
}

/**
 * Average frame length compared with the usual one, 1 for a steady frame rate. Encoders spend bits per
 * frame, so where frames are missing they would stay below the bitrate asked for.
 */
double unevenness(const Source& s, int first, int last) {
    std::vector<int64_t> lengths;
    for (int n = first; n <= last; n++) lengths.push_back(s.frameEnd(n) - s.frame(n).pts);
    const auto middle = lengths.begin() + static_cast<long>(lengths.size() / 2);
    std::nth_element(lengths.begin(), middle, lengths.end());
    const double mean = double(s.frameEnd(last) - s.frame(first).pts) / double(lengths.size());
    return std::clamp(mean / double(std::max<int64_t>(1, *middle)), 1., 2.);
}

FramePtr allocate(AVPixelFormat format, int w, int h) {
    FramePtr f = newFrame();
    f->format = format;
    f->width = w;
    f->height = h;
    check(av_frame_get_buffer(f.get(), 0), "Video frame");
    return f;
}

/** The same picture without a copy, and without what the decoder says about it, such as the kind of frame it was. */
FramePtr share(const AVFrame* f) {
    FramePtr out = newFrame();
    out->format = f->format, out->width = f->width, out->height = f->height;
    for (int i = 0; i < AV_NUM_DATA_POINTERS; i++) {
        out->data[i] = f->data[i], out->linesize[i] = f->linesize[i];
        if (f->buf[i] && !(out->buf[i] = av_buffer_ref(f->buf[i]))) throw std::bad_alloc();
    }
    return out;
}

template <typename T>
T* row(const AVFrame* f, int plane, int y) {
    return reinterpret_cast<T*>(f->data[plane] + int64_t(y) * f->linesize[plane]);
}

/** Puts a planar picture in the middle of a black one, which is planar, NV12 or P010. P010 keeps its 10 bits at the top. */
template <typename T>
void letterbox(const AVFrame* small, AVFrame* out, bool fullRange) {
    const bool planar = out->format == AV_PIX_FMT_YUV420P || out->format == AV_PIX_FMT_YUV420P10;
    const int shift = sizeof(T) == 2 && !planar ? 6 : 0;
    constexpr int deeper = sizeof(T) == 2 ? 2 : 0;
    const T black = T((fullRange ? 0 : 16 << deeper) << shift), gray = T((128 << deeper) << shift);
    const int x0 = (out->width - small->width) / 4 * 2, y0 = (out->height - small->height) / 4 * 2;
    for (int y = 0; y < out->height; y++) std::fill_n(row<T>(out, 0, y), out->width, black);
    for (int y = 0; y < out->height / 2; y++) {
        std::fill_n(row<T>(out, 1, y), planar ? out->width / 2 : out->width, gray);
        if (planar) std::fill_n(row<T>(out, 2, y), out->width / 2, gray);
    }
    for (int y = 0; y < small->height; y++) {
        const T* from = row<T>(small, 0, y);
        T* to = row<T>(out, 0, y + y0) + x0;
        for (int x = 0; x < small->width; x++) to[x] = T(from[x] << shift);
    }
    for (int y = 0; y < small->height / 2; y++) {
        const T *u = row<T>(small, 1, y), *v = row<T>(small, 2, y);
        if (planar) {
            std::copy_n(u, small->width / 2, row<T>(out, 1, y + y0 / 2) + x0 / 2);
            std::copy_n(v, small->width / 2, row<T>(out, 2, y + y0 / 2) + x0 / 2);
            continue;
        }
        T* to = row<T>(out, 1, y + y0 / 2) + x0;
        for (int x = 0; x < small->width / 2; x++) *to++ = T(u[x] << shift), *to++ = T(v[x] << shift);
    }
}

/** The frames of the output: their size, how far players turn them, and the shape of their pixels. */
struct Canvas {
    int width, height, rotation;
    AVRational aspect;
};

/** Turns decoded frames into frames of the output's size, colors and format. */
class Fitter {
public:
    /** isMain says that the canvas was made for this source. */
    Fitter(const Canvas& canvas, const Source& own, bool isMain, AVPixelFormat format)
        : canvas_(canvas), own_(own), isMain_(isMain), to_(format), tenBit_(format == AV_PIX_FMT_P010 || format == AV_PIX_FMT_YUV420P10) {}

    /** layout is that of FFmpeg's decoder if the picture may have another one, see FrameDecoder::planes(). */
    FramePtr fit(const AVFrame* f, AVPixelFormat layout, AVColorSpace matrix, bool fullRange) {
        // Turn needed to bring the picture into the stored orientation of the output.
        const int turn = (own_.rotation() - canvas_.rotation + 360) % 360;
        const bool ready = isMain_ && !turn && f->format == to_ && f->width == canvas_.width && f->height == canvas_.height &&
                           matrixOf(f) == matrix && isFullRange(f) == fullRange;
        if (ready) return share(f);
        // Scaling and leaving out bits would round the samples of another layout differently.
        FramePtr planes;
        if (layout != AV_PIX_FMT_NONE && f->format != layout) planes = inPlanes(f, layout), f = planes.get();
        FramePtr out = allocate(to_, canvas_.width, canvas_.height);
        if (isMain_ && !turn) {
            scale(f, out.get(), matrix, fullRange);
            return out;
        }
        const bool side = turn % 180;
        const double ownAspect = av_q2d(pixelAspect(own_)), outAspect = av_q2d(canvas_.aspect);
        double w = f->width * ownAspect, h = f->height;
        // The output's pixels may not be square; its stored width counts outAspect per pixel.
        if (side) std::swap(w, h);
        const double zoom = std::min(canvas_.width * outAspect / w, canvas_.height / h);
        int fw = std::clamp(int(std::lround(w * zoom / outAspect / 2)) * 2, 2, canvas_.width);
        int fh = std::clamp(int(std::lround(h * zoom / 2)) * 2, 2, canvas_.height);
        if (isMain_) fw = canvas_.width, fh = canvas_.height;

        const AVPixelFormat planar = tenBit_ ? AV_PIX_FMT_YUV420P10 : AV_PIX_FMT_YUV420P;
        FramePtr small = allocate(planar, side ? fh : fw, side ? fw : fh);
        scale(f, small.get(), matrix, fullRange);
        if (turn) {
            FramePtr turned = allocate(planar, fw, fh);
            for (int p = 0; p < 3; p++)
                rotatePixels(small->data[p], small->linesize[p], p ? small->width / 2 : small->width,
                             p ? small->height / 2 : small->height, turned->data[p], turned->linesize[p],
                             tenBit_ ? 2 : 1, turn);
            small = std::move(turned);
        }
        if (tenBit_) letterbox<uint16_t>(small.get(), out.get(), fullRange);
        else letterbox<uint8_t>(small.get(), out.get(), fullRange);
        return out;
    }

private:
    void scale(const AVFrame* f, AVFrame* to, AVColorSpace matrix, bool fullRange) {
        if (!sws_ || f->width != width_ || f->height != height_ || f->format != format_) {
            sws_ = openScaler(f, to->width, to->height, static_cast<AVPixelFormat>(to->format),
                              SWS_BICUBIC | SWS_ACCURATE_RND, matrix, fullRange);
            width_ = f->width, height_ = f->height, format_ = f->format;
        }
        check(sws_scale(sws_.get(), f->data, f->linesize, 0, f->height, to->data, to->linesize),
              "Converting the video");
    }

    const Canvas& canvas_;
    const Source& own_;
    bool isMain_;
    AVPixelFormat to_;
    bool tenBit_;
    SwsPtr sws_;
    int width_ = 0, height_ = 0, format_ = -1;
};

/** Who encodes, and how many bits each sample keeps. */
struct Target {
    Encoder encoder;
    bool tenBit;
};

const Segment& firstOf(const Source& main, const std::vector<Segment>& segments) {
    for (auto& s : segments)
        if (s.source.get() == &main) return s;
    throw Error("There is nothing to export.");
}

/**
 * How the frames of an output with this main video are, whose shorter side becomes encoding.side unless that is 0 or more than
 * it has. A container that cannot say how they are turned and shaped gets the picture as it is seen, as does an edit with effects.
 */
Canvas canvasFor(const Source& main, Container container, const VideoEncoding& encoding) {
    const int side = encoding.side;
    // H.264 and HEVC store 4:2:0 video in even sizes only.
    Canvas c{FFALIGN(main.videoParams()->width, 2), FFALIGN(main.videoParams()->height, 2), main.rotation(), pixelAspect(main)};
    if (encoding.size.width) c = {encoding.size.width, encoding.size.height, 0, {1, 1}};
    if (const int now = std::min(c.width, c.height); side && side < now)
        for (int* length : {&c.width, &c.height}) *length = std::max(2, int(std::lround(double(*length) * side / now / 2)) * 2);
    if (storesLook(container) || encoding.size.width) return c;
    if (c.rotation % 180) std::swap(c.width, c.height), c.aspect = av_inv_q(c.aspect);
    c.rotation = 0;
    return c;
}

/**
 * Without a choice of the user, HEVC stays HEVC. So does deep video in newer codecs, as every phone that encodes 10 bits
 * can do that in HEVC.
 */
Target targetFor(const Source& main, Container container, const VideoEncoding& encoding) {
    const Canvas size = canvasFor(main, container, encoding);
    const bool isDeep = main.bitDepth() > 8 && !encoding.sdr;
    if (encoding.encoder != Encoder::Auto) return {encoding.encoder, isDeep && canEncode(encoding.encoder, size.width, size.height, true)};
    const AVCodecID codec = main.videoParams()->codec_id;
    const bool wanted = container == Container::RawHevc;
    if (!wanted && !canHold(container, AV_CODEC_ID_HEVC)) return {Encoder::PhoneH264, false};
    const bool deep = isDeep && (wanted || codec != AV_CODEC_ID_H264) && canEncode(Encoder::PhoneHevc, size.width, size.height, true);
    return {wanted || codec == AV_CODEC_ID_HEVC || deep ? Encoder::PhoneHevc : Encoder::PhoneH264, deep};
}

class Job {
public:
    Job(const Source& main, const std::vector<Segment>& segments, const std::vector<SoundTrack>& tracks, int64_t start,
        Container container, int fd, const Progress& progress, const Look& look, const Extras& extras, const VideoEncoding& encoding, const Overlay& overlay)
        : segments_(segments), main_(main), tracks_(tracks), start_(start), look_(look), extras_(extras), encoding_(encoding), overlay_(overlay),
          target_(targetFor(main, container, encoding)), twice_(takesTwoPasses(target_.encoder, encoding)), canvas_(canvasFor(main, container, encoding)),
          out_(fd, container, 0.05, progress) {
        if (auto problem = encodeProblem(main, container, encoding); !problem.empty()) throw Error(problem);
        for (auto& s : segments) {
            if (s.first < 0 || s.last < s.first || s.last >= s.source->frameCount())
                throw Error("The range is not valid.");
            if (!isStaged() && encoding_.sdr) throw Error("Converting HDR needs a size of the picture.");
            if (!isStaged() && !s.effects.none()) throw Error("Effects need a size of the picture.");
            if (!isStaged() && s.transition.length) throw Error("Transitions need a size of the picture.");
        }
        if (!isStaged() && overlay_.plans) throw Error("Layers need a size of the picture.");
        if (encoding_.twoPasses && !twice_) throw Error("Two passes need a bitrate and one of the encoders x264, x265 and libvpx.");
        out_.add(extras, Layout::of(segments, NANO, start).length);
    }

    SoundReport run() {
        for (auto& s : segments_) total_ += s.seconds() - double(s.transition.length + s.skip + s.drop) / 1e9;
        eachSeen(segments_, NANO, [&](const SeenFrame&) { count_++; });
        if (overlay_.plans && overlay_.times.size() != size_t(count_)) throw Error("The times of the frames do not fit.");
        if (hasRate()) count_ = framesAt(encoding_.rate);
        format_ = describe();
        out_.requireSpace(static_cast<int64_t>(double(format_.bitrate) / 8 * total_));
        std::string notes;
        if (twice_) notes = firstPass();
        video_ = openEncoder(target_.encoder, encoding_, format_, twice_ ? Pass::Second : Pass::Only, notes.data());
        addVideo();
        const Layout layout = Layout::of(segments_, cutBase_, start_);
        sound_ = std::make_unique<SoundTracks>(out_, tracks_, layout);
        texts_ = std::make_unique<SubtitleTracks>(out_, extras_.subtitles, layout, video_->width, video_->height);
        out_.start();

        eachFrame([&](const AVFrame* f) {
            durations_[f->pts] = f->duration;
            encode(video_.get(), f, [&](AVPacket* p) { write(p); });
            sound_->writeUntil(av_rescale_q(f->pts + f->duration, timeBase_, NANO));
            texts_->writeUntil(av_rescale_q(f->pts + f->duration, timeBase_, NANO));
            // An encoder may keep many frames before it returns the first one.
            sent_++;
            tellProgress();
        });
        encode(video_.get(), nullptr, [&](AVPacket* p) { write(p); });
        if (!durations_.empty())
            throw Error("The video encoder returned " + std::to_string(count_ - int(durations_.size())) + " of " +
                        std::to_string(count_) + " frames, so the result would not be exact.");
        sound_->finish();
        texts_->finish();
        out_.finish();
        return sound_->report();
    }

private:
    /** How much of the progress bar the first of two passes gets. */
    static constexpr double FIRST_PASS = 0.35;

    AVFormatContext* mux() { return out_.mux(); }

    /** Whether the frames are made by a Stage. An edit without effects does without it and stays as it always was. */
    bool isStaged() const { return encoding_.size.width > 0; }

    bool hasRate() const { return encoding_.rate.num > 0; }

    /** How many frames the result has at this rate. */
    int framesAt(AVRational rate) const {
        const int64_t length = Layout::of(segments_, NANO).length;
        return int(std::max<int64_t>(1, av_rescale_q_rnd(length, NANO, av_inv_q(rate), AV_ROUND_NEAR_INF)));
    }

    void tellProgress() {
        const double before = twice_ ? FIRST_PASS : 0;
        out_.report(before + (1 - before) * (sent_ + written_) / (2. * count_));
    }

    /** The new video, with the colors of the main one. */
    VideoFormat describe() {
        const Segment& s = firstOf(main_, segments_);
        FrameDecoder decoder(main_, 1);
        // With effects, the still pictures have to know the same colors, whatever is exported.
        const AVFrame* first = isStaged() ? main_.firstFrame() : decoder.get(s.first);
        const bool usual = main_.images() || first->colorspace == AVCOL_SPC_RGB;
        colors_ = Colors::of(main_, first);
        const bool toSdr = encoding_.sdr && colors_.isHdr();
        if (toSdr) colors_ = colors_.converted(Colors::Convert::Video);
        colors_.deep = target_.tenBit;
        const bool hdr = colors_.isHdr();
        std::vector<AVRational> bases;
        for (auto& part : segments_) bases.push_back(part.timeBase());
        // Transitions can begin between two frames, and photos have few of them.
        if (std::any_of(segments_.begin(), segments_.end(), [](const Segment& s) { return s.transition.length || s.skip || s.drop; })) bases.push_back({1, 1000});
        cutBase_ = commonTimeBase(bases);
        timeBase_ = hasRate() ? av_inv_q(encoding_.rate) : cutBase_;
        double fps = s.count() / s.seconds(), rate = double(encoding_.bitrate);
        // What the user chose is for all frames together.
        if (hasRate()) fps = av_q2d(encoding_.rate);
        if (rate) fps = count_ / total_;
        else rate = usualRate(s, fps);
        VideoFormat format = {
            canvas_.width, canvas_.height, canvas_.aspect, timeBase_, fps, static_cast<int64_t>(rate), target_.tenBit,
            usual ? AVCOL_RANGE_MPEG : first->color_range, usual ? colors_.matrix : first->colorspace,
            usual && !hdr ? AVCOL_PRI_BT709 : first->color_primaries, usual && !hdr ? AVCOL_TRC_BT709 : first->color_trc,
            first->chroma_location, main_.videoParams(),
        };
        if (toSdr) format.range = AVCOL_RANGE_MPEG, format.matrix = AVCOL_SPC_BT709, format.primaries = AVCOL_PRI_BT709, format.curve = AVCOL_TRC_BT709, format.light = nullptr;
        if (canvas_.width != first->width || canvas_.height != first->height) nameColors(format);
        return format;
    }

    /**
     * Players guess the colors that a video does not name from its size, so another size could look different. Android
     * guesses each fact by itself, so all three have to be there.
     */
    void nameColors(VideoFormat& f) const {
        const AVColorSpace m = colors_.matrix;
        const bool sd = m == AVCOL_SPC_SMPTE170M || m == AVCOL_SPC_BT470BG, hd = m == AVCOL_SPC_BT709, wide = m == AVCOL_SPC_BT2020_NCL;
        if (!sd && !hd && !wide) return;
        f.matrix = m;
        if (f.primaries == AVCOL_PRI_UNSPECIFIED) f.primaries = hd ? AVCOL_PRI_BT709 : wide ? AVCOL_PRI_BT2020 : AVCOL_PRI_BT470BG;
        if (f.curve == AVCOL_TRC_UNSPECIFIED) f.curve = hd ? AVCOL_TRC_BT709 : wide ? AVCOL_TRC_BT2020_10 : AVCOL_TRC_SMPTE170M;
    }

    /** Enough bits per second to lose little, for the phone's encoders. */
    double usualRate(const Segment& s, double fps) const {
        const double pixels = double(canvas_.width) * canvas_.height;
        // The size of pictures says nothing about what a video of them needs.
        if (main_.images()) return std::clamp(0.25 * pixels * fps, 500e3, 100e6);
        double rate = sourceBitrate(main_, s.first, s.last);
        // Older codecs need more bits than newer ones for the same quality, and phone encoders tend to
        // stay below the rate they are given, even at a constant bitrate.
        const AVCodecID from = main_.videoParams()->codec_id;
        if (codecOf(target_.encoder) == AV_CODEC_ID_H264 && (from == AV_CODEC_ID_AV1 || from == AV_CODEC_ID_VP9)) rate *= 1.7;
        // Small pictures need more bits for each pixel.
        rate *= std::pow(std::min(1., pixels / (double(main_.videoParams()->width) * main_.videoParams()->height)), 0.75);
        return std::clamp(rate * 1.3 * unevenness(main_, s.first, s.last), 500e3, 100e6);
    }

    /** The first of two passes. Returns the notes that some encoders keep in memory. */
    std::string firstPass() {
        const CodecPtr c = openEncoder(target_.encoder, encoding_, format_, Pass::First);
        const auto nothing = [](AVPacket*) {};
        int done = 0;
        eachFrame([&](const AVFrame* f) {
            encode(c.get(), f, nothing);
            out_.report(FIRST_PASS * ++done / count_);
        });
        encode(c.get(), nullptr, nothing);
        return c->stats_out ? c->stats_out : "";
    }

    void addVideo() {
        const AVCodecParameters* par = main_.videoParams();
        videoStream_ = avformat_new_stream(mux(), nullptr);
        if (!videoStream_) throw std::bad_alloc();
        AVCodecParameters* to = videoStream_->codecpar;
        openTagger();
        // The filter writes the shape into the video, so that all containers have it.
        check(avcodec_parameters_copy(to, tagger_->par_out), "Video track");
        to->codec_tag = 0;
        if (to->codec_id == AV_CODEC_ID_HEVC && isMp4(out_.container()))
            to->codec_tag = MKTAG('h', 'v', 'c', '1');
        for (AVPacketSideDataType type : {AV_PKT_DATA_DISPLAYMATRIX, AV_PKT_DATA_MASTERING_DISPLAY_METADATA,
                                          AV_PKT_DATA_CONTENT_LIGHT_LEVEL}) {
            auto* sd = av_packet_side_data_get(par->coded_side_data, par->nb_coded_side_data, type);
            if (!sd || (type != AV_PKT_DATA_DISPLAYMATRIX && !format_.light) || (type == AV_PKT_DATA_DISPLAYMATRIX && (isStaged() || !storesLook(out_.container())))) continue;
            auto* copy = av_packet_side_data_new(&to->coded_side_data, &to->nb_coded_side_data, type, sd->size, 0);
            if (!copy) throw std::bad_alloc();
            memcpy(copy->data, sd->data, sd->size);
        }
        videoStream_->time_base = timeBase_;
        videoStream_->sample_aspect_ratio = to->sample_aspect_ratio = video_->sample_aspect_ratio;
        // The TS writer does this itself.
        if (!hasHeader(out_.container()) && out_.container() != Container::Ts) out_.filter(videoStream_, "dump_extra");
        if (!look_.isPlain()) applyLook(videoStream_, look_);
        videoStream_->avg_frame_rate = video_->framerate;
        out_.nameLike(videoStream_, main_.video());
    }

    /** Phone encoders write color tags of their own choosing when the source has none; put the real ones back. */
    void openTagger() {
        const char* name = nullptr;
        switch (video_->codec_id) {
            case AV_CODEC_ID_H264: name = "h264_metadata"; break;
            case AV_CODEC_ID_HEVC: name = "hevc_metadata"; break;
            case AV_CODEC_ID_AV1: name = "av1_metadata"; break;
            case AV_CODEC_ID_VP9: name = "vp9_metadata"; break;
            default: throw Error("This build cannot write color information.");
        }
        const AVBitStreamFilter* filter = av_bsf_get_by_name(name);
        if (!filter) throw Error("This build cannot write color information.");
        AVBSFContext* bsf = nullptr;
        check(av_bsf_alloc(filter, &bsf), "Color information");
        tagger_.reset(bsf);
        check(avcodec_parameters_from_context(bsf->par_in, video_.get()), "Color information");
        bsf->time_base_in = video_->time_base;
        const bool av1 = video_->codec_id == AV_CODEC_ID_AV1;
        if (video_->codec_id == AV_CODEC_ID_VP9) {
            // It knows only these. The file says the rest.
            const AVColorSpace m = video_->colorspace;
            av_opt_set_int(bsf->priv_data, "color_space", m == AVCOL_SPC_BT709       ? 2
                                                          : m == AVCOL_SPC_BT470BG   ? 1
                                                          : m == AVCOL_SPC_SMPTE170M ? 3
                                                          : m == AVCOL_SPC_SMPTE240M ? 4
                                                          : m == AVCOL_SPC_BT2020_NCL ? 5
                                                                                      : 0, 0);
            av_opt_set_int(bsf->priv_data, "color_range", colors_.fullRange, 0);
            check(av_bsf_init(bsf), "Color information");
            return;
        }
        av_opt_set_int(bsf->priv_data, av1 ? "color_primaries" : "colour_primaries", video_->color_primaries, 0);
        av_opt_set_int(bsf->priv_data, "transfer_characteristics", video_->color_trc, 0);
        av_opt_set_int(bsf->priv_data, "matrix_coefficients", video_->colorspace, 0);
        if (av1) av_opt_set_int(bsf->priv_data, "color_range", colors_.fullRange, 0);
        else {
            av_opt_set_int(bsf->priv_data, "video_full_range_flag", colors_.fullRange, 0);
            if (av_cmp_q(canvas_.aspect, {1, 1})) av_opt_set_q(bsf->priv_data, "sample_aspect_ratio", canvas_.aspect, 0);
        }
        check(av_bsf_init(bsf), "Color information");
    }

    /** Makes the pictures of one segment. */
    struct Maker {
        FrameDecoder decoder;
        Fitter fitter;
        std::optional<Stage> stage;
    };

    Maker& makerOf(size_t segment) {
        const Segment& s = segments_[segment];
        const Source& src = *s.source;
        const auto found = makers_.find(segment);
        if (found != makers_.end()) return *found->second;
        auto made = std::unique_ptr<Maker>(new Maker{FrameDecoder(src, s.motion.reversed ? BACKWARD_CACHE : 1, encoding_.phoneDecoder),
                                                     Fitter(canvas_, src, &src == &main_, inputFormat(target_.encoder, target_.tenBit)), std::nullopt});
        if (isStaged()) made->stage.emplace(src, made->decoder, s.effects, Size{canvas_.width, canvas_.height}, colors_);
        return *(makers_[segment] = std::move(made));
    }

    FramePtr make(const SeenFrame& at) {
        // Two segments at most are open at once.
        makers_.erase(makers_.begin(), makers_.lower_bound(at.segment));
        Maker& m = makerOf(at.segment);
        const int n = segments_[at.segment].shownAt(at.k);
        if (!m.stage) {
            // First, as planes() is known only then.
            const AVFrame* decoded = m.decoder.get(n);
            return m.fitter.fit(decoded, m.decoder.planes(), colors_.matrix, colors_.fullRange);
        }
        FramePtr f = m.stage->get(n);
        if (at.share > 0) {
            const FramePtr other = makerOf(at.segment + 1).stage->get(segments_[at.segment + 1].shownAt(at.other));
            f = between(std::move(f), other.get(), segments_[at.segment + 1].transition.kind, at.share, pool_);
        }
        return f;
    }

    /** The time in the edit of frame n of a result with a rate of its own, which shows frame at: later ones of the same frame are later, as layers move on. */
    int64_t timeOf(const SeenFrame& at, int64_t first, int64_t n) const {
        const auto& times = overlay_.times;
        if (n == first) return times[at.number];
        const int64_t time = times[0] + av_rescale_q(n, timeBase_, {1, 1000000});
        return std::clamp(time, times[at.number], at.last ? INT64_MAX : std::max(times[at.number], times[at.number + 1] - 1));
    }

    /** Hands out all frames of the result, with their times. */
    template <class Use>
    void eachFrame(Use use) {
        int64_t made = 0;  // frames of the result, if it has a rate of its own
        makers_.clear();
        std::optional<Compositor> layers;
        if (overlay_.plans) layers.emplace(*overlay_.plans, Size{canvas_.width, canvas_.height}, colors_);
        eachSeen(segments_, cutBase_, [&](const SeenFrame& at) {
            const int64_t first = made;
            if (hasRate()) {
                // The next frame does not count yet at the middle of the times of these.
                while (made < count_ && (at.last || av_compare_ts(2 * at.end, cutBase_, 2 * made + 1, timeBase_) >= 0)) made++;
                if (made == first) return;
            }
            FramePtr f = make(at);
            // Without layers, for the next times that it is seen.
            const FramePtr plain(layers && made > first + 1 ? av_frame_clone(f.get()) : nullptr);
            const auto finish = [&](FramePtr picture, int64_t n) {
                if (layers) picture = layers->put(std::move(picture), timeOf(at, first, n));
                return isStaged() ? packed(std::move(picture), inputFormat(target_.encoder, target_.tenBit), pool_) : std::move(picture);
            };
            f = finish(std::move(f), first);
            f->pts = hasRate() ? first : at.start;
            f->duration = hasRate() ? 1 : at.end - at.start;
            f->color_range = format_.range;
            f->colorspace = format_.matrix;
            f->color_primaries = format_.primaries;
            f->color_trc = format_.curve;
            f->sample_aspect_ratio = canvas_.aspect;
            if (encoding_.watch) encoding_.watch(f.get());
            use(f.get());
            for (int64_t n = first + 1; n < made; n++) {
                // An encoder may still hold the one before.
                FramePtr again(av_frame_clone(plain ? plain.get() : f.get()));
                if (!again) throw std::bad_alloc();
                if (plain) again = finish(std::move(again), n), check(av_frame_copy_props(again.get(), f.get()), "Video frame");
                again->pts = n;
                if (encoding_.watch) encoding_.watch(again.get());
                use(again.get());
            }
        });
        makers_.clear();
    }

    /** Sends a frame, or null after the last one, and hands out the packets that are ready. */
    template <class Use>
    void encode(AVCodecContext* c, const AVFrame* frame, Use use) {
        const char* what = "The video encoder stopped";
        for (int err = AVERROR(EAGAIN); err == AVERROR(EAGAIN);) {
            err = avcodec_send_frame(c, frame);
            if (err != AVERROR(EAGAIN)) check(err, what);
            for (;;) {
                const int got = avcodec_receive_packet(c, packet_.get());
                if (got == AVERROR(EAGAIN) || got == AVERROR_EOF) break;
                check(got, what);
                use(packet_.get());
                av_packet_unref(packet_.get());
            }
        }
    }

    void write(AVPacket* p) {
        // Encoders do not pass frame lengths on, and the last one matters.
        const auto it = durations_.find(p->pts);
        if (it == durations_.end()) throw Error("The video encoder returned a frame that it did not get.");
        p->duration = it->second;
        durations_.erase(it);
        // The phone's encoders return frames in the order in which they are shown.
        if (p->dts == AV_NOPTS_VALUE || isPhones(target_.encoder)) p->dts = p->pts;
        if (p->dts <= lastVideo_) throw Error("The video encoder returned frames out of order.");
        lastVideo_ = p->dts;
        check(av_bsf_send_packet(tagger_.get(), p), "Color information");
        check(av_bsf_receive_packet(tagger_.get(), p), "Color information");
        av_packet_rescale_ts(p, video_->time_base, videoStream_->time_base);
        p->stream_index = videoStream_->index;
        out_.write(p);
        written_++;
        tellProgress();
    }

    const std::vector<Segment>& segments_;
    const Source& main_;
    const std::vector<SoundTrack>& tracks_;
    const int64_t start_;
    const Look look_;
    const Extras& extras_;
    const VideoEncoding encoding_;
    const Overlay& overlay_;
    const Target target_;
    const bool twice_;
    const Canvas canvas_;
    Output out_;
    std::unique_ptr<SoundTracks> sound_;
    std::unique_ptr<SubtitleTracks> texts_;
    VideoFormat format_{};
    CodecPtr video_;
    BsfPtr tagger_;
    AVStream* videoStream_ = nullptr;
    PacketPtr packet_ = newPacket();
    std::map<int64_t, int64_t> durations_;  // of the frames that are still in the encoder
    AVRational timeBase_{}, cutBase_{};  // of the new video, and of what the cuts are rounded to
    Colors colors_;
    FramePool pool_;
    std::map<size_t, std::unique_ptr<Maker>> makers_;  // by segment, for those that are seen now
    int64_t lastVideo_ = INT64_MIN;
    int count_ = 0, sent_ = 0, written_ = 0;  // frames
    double total_ = 0;  // seconds
};

}  // namespace

const char* outputCodec(const Source& main, Container container, const VideoEncoding& encoding) {
    return avcodec_get_name(codecOf(targetFor(main, container, encoding).encoder));
}

std::pair<int, int> outputSize(const Source& main, Container container, const VideoEncoding& encoding) {
    const Canvas c = canvasFor(main, container, encoding);
    return c.rotation % 180 ? std::pair{c.height, c.width} : std::pair{c.width, c.height};
}

std::string encodeProblem(Container container) {
    if (canHold(container, AV_CODEC_ID_H264) || canHold(container, AV_CODEC_ID_HEVC)) return "";
    return std::string(label(container)) + " files need MPEG-1 or MPEG-2 video, which this app cannot make. Choose another file type.";
}

std::string encodeProblem(const Source& main, Container container, const VideoEncoding& encoding) {
    if (auto problem = encodeProblem(container); !problem.empty() || encoding.encoder == Encoder::Auto) return problem;
    const AVCodecID codec = codecOf(encoding.encoder);
    if (!canHold(container, codec))
        return std::string(label(container)) + " files cannot hold " + displayName(codec) + " video. Choose another encoder or file type.";
    const Canvas size = canvasFor(main, container, encoding);
    if (canEncode(encoding.encoder, size.width, size.height, false) || canEncode(encoding.encoder, size.width, size.height, true)) return "";
    return nameOf(encoding.encoder) + " does not take " + std::to_string(size.width) + "×" + std::to_string(size.height) +
           " video. Choose another size or encoder.";
}

std::vector<std::string> reencodeWarnings(const Source& main, const std::vector<Segment>& segments, Container container,
                                          const VideoEncoding& encoding) {
    std::vector<std::string> v;
    const AVCodecParameters* par = main.videoParams();
    const bool hdr = isHdr(par->color_trc) && !encoding.sdr;
    const Target target = targetFor(main, container, encoding);
    const bool phones = isPhones(target.encoder);
    const int kept = target.tenBit ? 10 : 8;
    if (main.bitDepth() > kept && !(encoding.sdr && isHdr(par->color_trc)))
        v.push_back("This video is " + std::to_string(main.bitDepth()) + "-bit" + (hdr ? " HDR" : "") + ". " +
                    (encoding.encoder == Encoder::Auto ? "This phone's encoder" : nameOf(target.encoder)) + " can only keep " + std::to_string(kept) +
                    " bits, so smooth areas such as skies may show bands.");
    const AVPixFmtDescriptor* d = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(par->format));
    if (d && (d->log2_chroma_w != 1 || d->log2_chroma_h != 1))
        v.push_back("This video stores color in more detail than the " + std::string(phones ? "phone's encoder can" : "new one will") + ". Fine color edges "
                    "will be softer.");
    const bool smaller = encoding.side && encoding.side < std::min(par->width, par->height);
    if (!smaller && !encoding.size.width && (par->width % 2 || par->height % 2)) {
        const Canvas size = canvasFor(main, container, encoding);
        v.push_back("The output will be " + std::to_string(size.width) + "×" + std::to_string(size.height) + ", because encoders need even sizes.");
    }
    if (phones && hdr && !storesLook(container) && av_packet_side_data_get(par->coded_side_data, par->nb_coded_side_data, AV_PKT_DATA_MASTERING_DISPLAY_METADATA))
        v.push_back(std::string(label(container)) + " files cannot store how bright this HDR video may get, so screens may show it darker or brighter.");
    const Segment& s = firstOf(main, segments);
    if (phones && !encoding.bitrate && !main.images() && sourceBitrate(main, s.first, s.last) > 100e6)
        v.push_back("This video uses more than 100 Mbit/s. The output is limited to that.");
    if (target.encoder == Encoder::PhoneH264 && encoding.bitrate) {
        // Measured on a phone: whatever it is asked for, it makes 0.035 to 0.04 bits for each pixel or more. Its HEVC encoder has no such limit.
        const Canvas size = canvasFor(main, container, encoding);
        const double fps = encoding.rate.num > 0 ? av_q2d(encoding.rate) : s.count() / s.seconds();
        if (double(encoding.bitrate) < 0.04 * size.width * size.height * fps)
            v.push_back("The phone's H.264 encoder may not get down to this bitrate, so the file can get larger. HEVC, x264 or a smaller picture help.");
    }
    for (auto& s : segments) {
        const AVCodecParameters* o = s.source->videoParams();
        const bool otherHdr = isHdr(o->color_trc);
        // In a normal video with a size of its own, HDR parts are converted.
        if (hdr ? o->color_trc != par->color_trc : otherHdr && !encoding.size.width) {
            v.push_back(std::string("The two videos use different brightness standards (HDR and normal). The inserted "
                                    "clip's colors will look wrong.") + (hdr ? " Under Effects, you can convert everything to normal colors." : ""));
            break;
        }
    }
    return v;
}

SoundReport reencodeSegments(const Source& main, const std::vector<Segment>& segments, const std::vector<SoundTrack>& tracks,
                         int64_t start, Container container, int outFd, const Progress& progress, const Look& look,
                         const Extras& extras, const VideoEncoding& encoding, const Overlay& overlay) {
    return Job(main, segments, tracks, start, container, outFd, progress, look, extras, encoding, overlay).run();
}
