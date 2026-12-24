// SPDX-License-Identifier: GPL-3.0-or-later
#include "reencode.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <map>
#include <mutex>

#include "decoder.h"
#include "render.h"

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

template <typename T>
T* row(const AVFrame* f, int plane, int y) {
    return reinterpret_cast<T*>(f->data[plane] + int64_t(y) * f->linesize[plane]);
}

/** Puts a planar picture in the middle of a black NV12 or P010 one. P010 keeps its 10 bits at the top. */
template <typename T>
void letterbox(const AVFrame* small, AVFrame* out, bool fullRange) {
    constexpr int shift = sizeof(T) == 2 ? 6 : 0, deeper = sizeof(T) == 2 ? 2 : 0;
    const T black = T((fullRange ? 0 : 16 << deeper) << shift), gray = T((128 << deeper) << shift);
    const int x0 = (out->width - small->width) / 4 * 2, y0 = (out->height - small->height) / 4 * 2;
    for (int y = 0; y < out->height; y++) std::fill_n(row<T>(out, 0, y), out->width, black);
    for (int y = 0; y < out->height / 2; y++) std::fill_n(row<T>(out, 1, y), out->width, gray);
    for (int y = 0; y < small->height; y++) {
        const T* from = row<T>(small, 0, y);
        T* to = row<T>(out, 0, y + y0) + x0;
        for (int x = 0; x < small->width; x++) to[x] = T(from[x] << shift);
    }
    for (int y = 0; y < small->height / 2; y++) {
        const T *u = row<T>(small, 1, y), *v = row<T>(small, 2, y);
        T* to = row<T>(out, 1, y + y0 / 2) + x0;
        for (int x = 0; x < small->width / 2; x++) *to++ = T(u[x] << shift), *to++ = T(v[x] << shift);
    }
}

/** The frames of the output: their size, how far players turn them, and the shape of their pixels. */
struct Canvas {
    int width, height, rotation;
    AVRational aspect;
};

/** Turns decoded frames into NV12 or P010 frames of the output's size and colors. */
class Fitter {
public:
    /** isMain says that the canvas was made for this source. */
    Fitter(const Canvas& canvas, const Source& own, bool isMain, bool tenBit)
        : canvas_(canvas), own_(own), isMain_(isMain), tenBit_(tenBit) {}

    FramePtr fit(const AVFrame* f, AVColorSpace matrix, bool fullRange) {
        FramePtr out = allocate(tenBit_ ? AV_PIX_FMT_P010 : AV_PIX_FMT_NV12, canvas_.width, canvas_.height);
        // Turn needed to bring the picture into the stored orientation of the output.
        const int turn = (own_.rotation() - canvas_.rotation + 360) % 360;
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
    bool isMain_, tenBit_;
    SwsPtr sws_;
    int width_ = 0, height_ = 0, format_ = -1;
};

#ifndef __ANDROID__
/** x265 stands in for the phone's encoder in desktop tests and only takes planar video. */
FramePtr toPlanar(const AVFrame* f, AVPixelFormat format) {
    FramePtr out = allocate(format, f->width, f->height);
    SwsPtr sws(sws_getContext(f->width, f->height, static_cast<AVPixelFormat>(f->format), f->width, f->height, format,
                              SWS_POINT, nullptr, nullptr, nullptr));
    check(sws_scale(sws.get(), f->data, f->linesize, 0, f->height, out->data, out->linesize), "Video frame");
    return out;
}
#endif

struct Target {
    bool hevc;
    bool tenBit;
};

const AVCodec* videoEncoder(const char* codec) {
#ifdef __ANDROID__
    const std::string name = std::string(codec) + "_mediacodec";
#else  // desktop tests
    const std::string name = std::string(codec) == "hevc" ? "libx265" : "libx264";
#endif
    const AVCodec* c = avcodec_find_encoder_by_name(name.c_str());
    if (!c) throw Error("This build has no " + name + " encoder.");
    return c;
}

const Segment& firstOf(const Source& main, const std::vector<Segment>& segments) {
    for (auto& s : segments)
        if (s.source.get() == &main) return s;
    throw Error("There is nothing to export.");
}

/** Whether the phone's HEVC encoder takes 10-bit video of this size. */
bool canEncodeTenBit(int width, int height) {
    static std::mutex lock;
    static std::map<std::pair<int, int>, bool> known;
    std::lock_guard guard(lock);
    auto [it, isNew] = known.try_emplace({width, height});
    if (isNew) {
        const AVCodec* codec = videoEncoder("hevc");
        CodecPtr c(avcodec_alloc_context3(codec));
        c->width = width;
        c->height = height;
#ifdef __ANDROID__
        c->pix_fmt = AV_PIX_FMT_P010;
#else
        c->pix_fmt = AV_PIX_FMT_YUV420P10;
#endif
        c->profile = AV_PROFILE_HEVC_MAIN_10;
        c->time_base = {1, 30};
        c->framerate = {30, 1};
        c->gop_size = 30;
        c->bit_rate = 10000000;
        it->second = avcodec_open2(c.get(), codec, nullptr) >= 0;
    }
    return it->second;
}

/** How the frames of an output with this main video are. A container that cannot say so gets the picture as it is seen. */
Canvas canvasFor(const Source& main, Container container) {
    // H.264 and HEVC store 4:2:0 video in even sizes only.
    Canvas c{FFALIGN(main.videoParams()->width, 2), FFALIGN(main.videoParams()->height, 2), main.rotation(), pixelAspect(main)};
    if (storesLook(container)) return c;
    if (c.rotation % 180) std::swap(c.width, c.height), c.aspect = av_inv_q(c.aspect);
    c.rotation = 0;
    return c;
}

/** HEVC stays HEVC. So does deep video in newer codecs, as phones encode 10 bits only in HEVC. */
Target targetFor(const Source& main, Container container) {
    const AVCodecID codec = main.videoParams()->codec_id;
    const bool wanted = container == Container::RawHevc;
    if (!wanted && !canHold(container, AV_CODEC_ID_HEVC)) return {false, false};
    const Canvas size = canvasFor(main, container);
    const bool deep = main.bitDepth() > 8 && (wanted || codec != AV_CODEC_ID_H264) && canEncodeTenBit(size.width, size.height);
    return {wanted || codec == AV_CODEC_ID_HEVC || deep, deep};
}

class Job {
public:
    Job(const Source& main, const std::vector<Segment>& segments, const std::vector<SoundTrack>& tracks, int64_t start,
        Container container, int fd, const Progress& progress, const Look& look, const Extras& extras)
        : segments_(segments), main_(main), tracks_(tracks), start_(start), look_(look), extras_(extras), canvas_(canvasFor(main, container)),
          out_(fd, container, 0.05, progress) {
        if (auto problem = encodeProblem(container); !problem.empty()) throw Error(problem);
        for (auto& s : segments)
            if (s.first < 0 || s.last < s.first || s.last >= s.source->frameCount())
                throw Error("The range is not valid.");
        out_.add(extras, Layout::of(segments, NANO, start).length);
    }

    /** Returns the number of clipped samples. */
    int64_t run() {
        {
            const Segment& s = firstOf(main_, segments_);
            FrameDecoder decoder(main_, 1);
            openVideo(s, decoder.get(s.first));
        }
        for (auto& s : segments_) total_ += seconds(*s.source, s.first, s.last);
        out_.requireSpace(static_cast<int64_t>(video_->bit_rate / 8. * total_));
        const Layout layout = Layout::of(segments_, timeBase_, start_);
        sound_ = std::make_unique<SoundTracks>(out_, tracks_, layout);
        texts_ = std::make_unique<SubtitleTracks>(out_, extras_.subtitles, layout, video_->width, video_->height);
        out_.start();

        for (auto& s : segments_) segment(s);
        send(nullptr);
        if (written_ != sent_)
            throw Error("The phone's video encoder returned " + std::to_string(written_) + " of " +
                        std::to_string(sent_) + " frames, so the result would not be exact.");
        sound_->finish();
        texts_->finish();
        out_.finish();
        return sound_->clipped();
    }

private:
    AVFormatContext* mux() { return out_.mux(); }

    /** s is a part of the main video and first its first frame. */
    void openVideo(const Segment& s, const AVFrame* first) {
        const AVCodecParameters* par = main_.videoParams();
        const Target target = targetFor(main_, out_.container());
        tenBit_ = target.tenBit;
        const AVCodec* codec = videoEncoder(target.hevc ? "hevc" : "h264");
        // Pictures become what players expect of a video. HDR ones say so and keep their curve.
        const bool usual = main_.images() || first->colorspace == AVCOL_SPC_RGB;
        const bool hdr = first->color_trc == AVCOL_TRC_SMPTE2084 || first->color_trc == AVCOL_TRC_ARIB_STD_B67;
        matrix_ = !usual ? matrixOf(first) : hdr ? AVCOL_SPC_BT2020_NCL : AVCOL_SPC_BT709;
        fullRange_ = !usual && isFullRange(first);
        std::vector<AVRational> bases;
        for (auto& part : segments_) bases.push_back(part.source->video()->time_base);
        timeBase_ = commonTimeBase(bases);
        double rate = sourceBitrate(main_, s.first, s.last);
        // Older codecs need more bits than newer ones for the same quality, and phone encoders tend to
        // stay below the rate they are given, even at a constant bitrate.
        const AVCodecID from = par->codec_id;
        const bool toH264 = codec->id == AV_CODEC_ID_H264;
        if (toH264 && (from == AV_CODEC_ID_AV1 || from == AV_CODEC_ID_VP9)) rate *= 1.7;
        rate = std::clamp(rate * 1.3 * unevenness(main_, s.first, s.last), 500e3, 100e6);
        const double fps = (s.last - s.first + 1) / seconds(main_, s.first, s.last);
        // The size of pictures says nothing about what a video of them needs.
        if (main_.images()) rate = std::clamp(0.25 * canvas_.width * canvas_.height * fps, 500e3, 100e6);

        for (bool withProfile : {true, false}) {  // some encoders refuse a named profile
            CodecPtr c(avcodec_alloc_context3(codec));
            c->width = canvas_.width;
            c->height = canvas_.height;
            c->pix_fmt = tenBit_ ? AV_PIX_FMT_P010 : AV_PIX_FMT_NV12;
#ifndef __ANDROID__
            if (!toH264) c->pix_fmt = tenBit_ ? AV_PIX_FMT_YUV420P10 : AV_PIX_FMT_YUV420P;
#endif
            c->time_base = timeBase_;
            c->framerate = av_d2q(std::clamp(fps, 1., 240.), 1000);
            c->gop_size = std::max(1, int(std::lround(2 * fps)));
            c->max_b_frames = 0;
            c->bit_rate = static_cast<int64_t>(rate);
            c->sample_aspect_ratio = canvas_.aspect;
            c->color_range = usual ? AVCOL_RANGE_MPEG : first->color_range;
            c->colorspace = usual ? matrix_ : first->colorspace;
            c->color_primaries = usual && !hdr ? AVCOL_PRI_BT709 : first->color_primaries;
            c->color_trc = usual && !hdr ? AVCOL_TRC_BT709 : first->color_trc;
            c->chroma_sample_location = first->chroma_location;
            if (withProfile) c->profile = toH264    ? AV_PROFILE_H264_HIGH
                                          : tenBit_ ? AV_PROFILE_HEVC_MAIN_10
                                                    : AV_PROFILE_HEVC_MAIN;
            c->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
            AVDictionary* options = nullptr;
#ifdef __ANDROID__
            av_dict_set(&options, "bitrate_mode", "cbr", 0);
#else
            av_dict_set(&options, "preset", getenv("PRESET") ? getenv("PRESET") : "ultrafast", 0);
            av_dict_set(&options, "x265-params", "log-level=error", 0);
#endif
            const int err = avcodec_open2(c.get(), codec, &options);
            av_dict_free(&options);
            if (err >= 0) {
                video_ = std::move(c);
                break;
            }
            if (!withProfile || tenBit_)
                throw Error("The phone's " + std::string(toH264 ? "H.264" : "HEVC") + " encoder does not accept " +
                            std::to_string(canvas_.width) + "×" + std::to_string(canvas_.height) + " video at this rate (" +
                            avError(err) + ").");
        }
        videoStream_ = avformat_new_stream(mux(), nullptr);
        if (!videoStream_) throw std::bad_alloc();
        AVCodecParameters* to = videoStream_->codecpar;
        openTagger();
        // The filter writes the shape into the video, so that all containers have it.
        check(avcodec_parameters_copy(to, tagger_->par_out), "Video track");
        to->codec_tag = 0;
        if (codec->id == AV_CODEC_ID_HEVC && isMp4(out_.container()))
            to->codec_tag = MKTAG('h', 'v', 'c', '1');
        for (AVPacketSideDataType type : {AV_PKT_DATA_DISPLAYMATRIX, AV_PKT_DATA_MASTERING_DISPLAY_METADATA,
                                          AV_PKT_DATA_CONTENT_LIGHT_LEVEL}) {
            auto* sd = av_packet_side_data_get(par->coded_side_data, par->nb_coded_side_data, type);
            if (!sd || (type == AV_PKT_DATA_DISPLAYMATRIX && !storesLook(out_.container()))) continue;
            auto* copy = av_packet_side_data_new(&to->coded_side_data, &to->nb_coded_side_data, type, sd->size, 0);
            if (!copy) throw std::bad_alloc();
            memcpy(copy->data, sd->data, sd->size);
        }
        videoStream_->time_base = timeBase_;
        videoStream_->sample_aspect_ratio = video_->sample_aspect_ratio;
        // The TS writer does this itself.
        if (!hasHeader(out_.container()) && out_.container() != Container::Ts) out_.filter(videoStream_, "dump_extra");
        if (!look_.isPlain()) applyLook(videoStream_, look_);
        videoStream_->avg_frame_rate = video_->framerate;
        out_.nameLike(videoStream_, main_.video());
    }

    /** Phone encoders write color tags of their own choosing when the source has none; put the real ones back. */
    void openTagger() {
        const bool h264 = video_->codec_id == AV_CODEC_ID_H264;
        const AVBitStreamFilter* filter = av_bsf_get_by_name(h264 ? "h264_metadata" : "hevc_metadata");
        if (!filter) throw Error("This build cannot write color information.");
        AVBSFContext* bsf = nullptr;
        check(av_bsf_alloc(filter, &bsf), "Color information");
        tagger_.reset(bsf);
        check(avcodec_parameters_from_context(bsf->par_in, video_.get()), "Color information");
        bsf->time_base_in = video_->time_base;
        av_opt_set_int(bsf->priv_data, "colour_primaries", video_->color_primaries, 0);
        av_opt_set_int(bsf->priv_data, "transfer_characteristics", video_->color_trc, 0);
        av_opt_set_int(bsf->priv_data, "matrix_coefficients", video_->colorspace, 0);
        av_opt_set_int(bsf->priv_data, "video_full_range_flag", fullRange_, 0);
        if (av_cmp_q(canvas_.aspect, {1, 1})) av_opt_set_q(bsf->priv_data, "sample_aspect_ratio", canvas_.aspect, 0);
        check(av_bsf_init(bsf), "Color information");
    }

    void segment(const Segment& s) {
        const Source& src = *s.source;
        FrameDecoder decoder(src, 1);
        const AVRational tb = src.video()->time_base;
        const int64_t start = src.frame(s.first).pts;
        Fitter fitter(canvas_, src, &src == &main_, tenBit_);
        const int64_t begin = clock_;
        for (int n = s.first; n <= s.last; n++) {
            FramePtr f = fitter.fit(decoder.get(n), matrix_, fullRange_);
#ifndef __ANDROID__
            if (video_->pix_fmt != f->format) f = toPlanar(f.get(), video_->pix_fmt);
#endif
            f->pts = begin + av_rescale_q(src.frame(n).pts - start, tb, timeBase_);
            clock_ = begin + av_rescale_q(src.frameEnd(n) - start, tb, timeBase_);
            f->duration = clock_ - f->pts;
            f->color_range = video_->color_range;
            f->colorspace = video_->colorspace;
            f->color_primaries = video_->color_primaries;
            f->color_trc = video_->color_trc;
            f->sample_aspect_ratio = video_->sample_aspect_ratio;
            durations_[f->pts] = f->duration;
            sent_++;
            send(f.get());
            sound_->writeUntil(av_rescale_q(clock_, timeBase_, NANO));
            texts_->writeUntil(av_rescale_q(clock_, timeBase_, NANO));
            out_.report(clock_ * av_q2d(timeBase_) / total_);
        }
    }

    void send(const AVFrame* frame) {
        const char* what = "The video encoder stopped";
        for (int err = AVERROR(EAGAIN); err == AVERROR(EAGAIN);) {
            err = avcodec_send_frame(video_.get(), frame);
            if (err != AVERROR(EAGAIN)) check(err, what);
            for (;;) {
                const int got = avcodec_receive_packet(video_.get(), packet_.get());
                if (got == AVERROR(EAGAIN) || got == AVERROR_EOF) break;
                check(got, what);
                if (packet_->pts <= lastVideo_) throw Error("The phone's video encoder returned frames out of order.");
                lastVideo_ = packet_->pts;
                packet_->dts = packet_->pts;
                // Encoders do not pass frame lengths on, and the last one matters.
                if (auto it = durations_.find(packet_->pts); it != durations_.end()) {
                    packet_->duration = it->second;
                    durations_.erase(durations_.begin(), std::next(it));
                }
                written_++;
                check(av_bsf_send_packet(tagger_.get(), packet_.get()), "Color information");
                check(av_bsf_receive_packet(tagger_.get(), packet_.get()), "Color information");
                av_packet_rescale_ts(packet_.get(), video_->time_base, videoStream_->time_base);
                packet_->stream_index = videoStream_->index;
                out_.write(packet_.get());
            }
        }
    }

    const std::vector<Segment>& segments_;
    const Source& main_;
    const std::vector<SoundTrack>& tracks_;
    const int64_t start_;
    const Look look_;
    const Extras& extras_;
    const Canvas canvas_;
    Output out_;
    std::unique_ptr<SoundTracks> sound_;
    std::unique_ptr<SubtitleTracks> texts_;
    CodecPtr video_;
    BsfPtr tagger_;
    bool tenBit_ = false;
    AVStream* videoStream_ = nullptr;
    PacketPtr packet_ = newPacket();
    std::map<int64_t, int64_t> durations_;
    AVRational timeBase_{};
    AVColorSpace matrix_ = AVCOL_SPC_UNSPECIFIED;
    bool fullRange_ = false;
    int64_t clock_ = 0;  // end of the last frame sent, in timeBase_
    int64_t lastVideo_ = INT64_MIN;
    int sent_ = 0, written_ = 0;
    double total_ = 0;
};

}  // namespace

const char* outputCodec(const Source& main, Container container) {
    return targetFor(main, container).hevc ? "hevc" : "h264";
}

std::string encodeProblem(Container container) {
    if (canHold(container, AV_CODEC_ID_H264) || canHold(container, AV_CODEC_ID_HEVC)) return "";
    return std::string(label(container)) + " files need MPEG-1 or MPEG-2 video, which this app cannot make. Choose another file type.";
}

std::vector<std::string> reencodeWarnings(const Source& main, const std::vector<Segment>& segments, Container container) {
    std::vector<std::string> v;
    const AVCodecParameters* par = main.videoParams();
    const bool hdr = par->color_trc == AVCOL_TRC_SMPTE2084 || par->color_trc == AVCOL_TRC_ARIB_STD_B67;
    const int kept = targetFor(main, container).tenBit ? 10 : 8;
    if (main.bitDepth() > kept)
        v.push_back("This video is " + std::to_string(main.bitDepth()) + "-bit" + (hdr ? " HDR" : "") +
                    ". This phone's encoder can only keep " + std::to_string(kept) +
                    " bits, so smooth areas such as skies may show bands.");
    const AVPixFmtDescriptor* d = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(par->format));
    if (d && (d->log2_chroma_w != 1 || d->log2_chroma_h != 1))
        v.push_back("This video stores color in more detail than the phone's encoder can. Fine color edges "
                    "will be softer.");
    const Canvas size = canvasFor(main, container);
    if (par->width % 2 || par->height % 2)
        v.push_back("The output will be " + std::to_string(size.width) + "×" + std::to_string(size.height) + ", because encoders need even sizes.");
    if (!storesLook(container) && av_packet_side_data_get(par->coded_side_data, par->nb_coded_side_data, AV_PKT_DATA_MASTERING_DISPLAY_METADATA))
        v.push_back(std::string(label(container)) + " files cannot store how bright this HDR video may get, so screens may show it darker or brighter.");
    const Segment& s = firstOf(main, segments);
    if (!main.images() && sourceBitrate(main, s.first, s.last) > 100e6)
        v.push_back("This video uses more than 100 Mbit/s. The output is limited to that.");
    for (auto& s : segments) {
        const AVCodecParameters* o = s.source->videoParams();
        const bool otherHdr = o->color_trc == AVCOL_TRC_SMPTE2084 || o->color_trc == AVCOL_TRC_ARIB_STD_B67;
        if (otherHdr != hdr || (hdr && o->color_trc != par->color_trc)) {
            v.push_back("The two videos use different brightness standards (HDR and normal). The inserted "
                        "clip's colors will look wrong.");
            break;
        }
    }
    return v;
}

int64_t reencodeSegments(const Source& main, const std::vector<Segment>& segments, const std::vector<SoundTrack>& tracks,
                         int64_t start, Container container, int outFd, const Progress& progress, const Look& look,
                         const Extras& extras) {
    return Job(main, segments, tracks, start, container, outFd, progress, look, extras).run();
}
