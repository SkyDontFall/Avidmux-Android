// SPDX-License-Identifier: GPL-3.0-or-later
#include "reencode.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <map>
#include <mutex>

#include "audio.h"
#include "decoder.h"
#include "render.h"

extern "C" {
#include <libavutil/opt.h>
}

namespace {

int audioTracks(const Source& s) {
    int n = 0;
    const AVFormatContext* ctx = s.format().ctx.get();
    for (unsigned i = 0; i < ctx->nb_streams; i++)
        n += ctx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO;
    return n;
}

const AVStream* audioStream(const Source& s, int track) {
    const AVFormatContext* ctx = s.format().ctx.get();
    for (unsigned i = 0; i < ctx->nb_streams; i++)
        if (ctx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO && track-- == 0)
            return ctx->streams[i];
    return nullptr;
}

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

AVRational pixelAspect(const Source& s) {
    AVRational a = av_guess_sample_aspect_ratio(s.format().ctx.get(), const_cast<AVStream*>(s.video()), nullptr);
    return a.num > 0 && a.den > 0 ? a : AVRational{1, 1};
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

/** Turns decoded frames into NV12 or P010 frames of the output's size and colors. */
class Fitter {
public:
    Fitter(const Source& main, const Source& own, int w, int h, bool tenBit)
        : main_(main), own_(own), w_(w), h_(h), tenBit_(tenBit) {}

    FramePtr fit(const AVFrame* f, AVColorSpace matrix, bool fullRange) {
        FramePtr out = allocate(tenBit_ ? AV_PIX_FMT_P010 : AV_PIX_FMT_NV12, w_, h_);
        if (&main_ == &own_) {
            scale(f, out.get(), matrix, fullRange);
            return out;
        }
        // Turn needed to bring the clip into the main video's stored orientation.
        const int turn = (own_.rotation() - main_.rotation() + 360) % 360;
        const bool side = turn % 180;
        const double ownAspect = av_q2d(pixelAspect(own_)), mainAspect = av_q2d(pixelAspect(main_));
        double w = f->width * ownAspect, h = f->height;
        // The main video's pixels may not be square; its stored width counts mainAspect per pixel.
        if (side) std::swap(w, h);
        const double zoom = std::min(w_ * mainAspect / w, h_ / h);
        const int fw = std::clamp(int(std::lround(w * zoom / mainAspect / 2)) * 2, 2, w_);
        const int fh = std::clamp(int(std::lround(h * zoom / 2)) * 2, 2, h_);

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

    const Source &main_, &own_;
    int w_, h_;
    bool tenBit_;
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

/** HEVC stays HEVC. So does deep video in newer codecs, as phones encode 10 bits only in HEVC. */
Target targetFor(const Source& main) {
    const AVCodecParameters* par = main.videoParams();
    const bool deep = main.bitDepth() > 8 && par->codec_id != AV_CODEC_ID_H264 &&
                      canEncodeTenBit(FFALIGN(par->width, 2), FFALIGN(par->height, 2));
    return {par->codec_id == AV_CODEC_ID_HEVC || deep, deep};
}

class Job {
public:
    Job(const Source& main, const std::vector<Segment>& segments, bool keepSound, Container container, int fd,
        const Progress& progress)
        : segments_(segments), main_(main), out_(fd, container, 0.05, progress), keepSound_(keepSound) {
        for (auto& s : segments)
            if (s.first < 0 || s.last < s.first || s.last >= s.source->frameCount())
                throw Error("The range is not valid.");
        if (!keepSound) return;
        for (auto& s : segments)
            if (s.source.get() != &main) throw Error("The original sound can only be kept when all parts come from one video.");
        if (auto problem = soundProblem(main, container); !problem.empty()) throw Error(problem);
    }

    void run() {
        {
            const Segment& s = firstOf(main_, segments_);
            FrameDecoder decoder(main_, 1);
            openVideo(s, decoder.get(s.first));
        }
        for (auto& s : segments_) total_ += seconds(*s.source, s.first, s.last);
        out_.requireSpace(static_cast<int64_t>(video_->bit_rate / 8. * total_));
        if (keepSound_) sound_ = std::make_unique<SoundCopy>(out_, std::vector{segments_[0].source}, segments_.size());
        else openAudio();
        copyMetadata(mux(), main_.format().ctx.get());
        out_.start();

        for (auto& s : segments_) segment(s);
        send(video_.get(), nullptr, videoStream_);
        if (written_ != sent_)
            throw Error("The phone's video encoder returned " + std::to_string(written_) + " of " +
                        std::to_string(sent_) + " frames, so the result would not be exact.");
        writeAudio(clock_, true);
        out_.finish();
    }

private:
    struct Track {
        AudioFormat format;
        CodecPtr encoder;
        AVStream* stream = nullptr;
        std::unique_ptr<AudioReader> reader;
        FramePtr frame;       // being filled
        int filled = 0;
        int64_t samples = 0;  // produced so far
    };

    AVFormatContext* mux() { return out_.mux(); }

    /** s is a part of the main video and first its first frame. */
    void openVideo(const Segment& s, const AVFrame* first) {
        const AVCodecParameters* par = main_.videoParams();
        const Target target = targetFor(main_);
        tenBit_ = target.tenBit;
        const AVCodec* codec = videoEncoder(target.hevc ? "hevc" : "h264");
        // H.264 and HEVC store 4:2:0 video in even sizes only.
        width_ = FFALIGN(par->width, 2);
        height_ = FFALIGN(par->height, 2);
        matrix_ = matrixOf(first);
        fullRange_ = isFullRange(first);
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

        for (bool withProfile : {true, false}) {  // some encoders refuse a named profile
            CodecPtr c(avcodec_alloc_context3(codec));
            c->width = width_;
            c->height = height_;
            c->pix_fmt = tenBit_ ? AV_PIX_FMT_P010 : AV_PIX_FMT_NV12;
#ifndef __ANDROID__
            if (!toH264) c->pix_fmt = tenBit_ ? AV_PIX_FMT_YUV420P10 : AV_PIX_FMT_YUV420P;
#endif
            c->time_base = timeBase_;
            c->framerate = av_d2q(std::clamp(fps, 1., 240.), 1000);
            c->gop_size = std::max(1, int(std::lround(2 * fps)));
            c->max_b_frames = 0;
            c->bit_rate = static_cast<int64_t>(rate);
            c->sample_aspect_ratio = pixelAspect(main_);
            c->color_range = first->color_range;
            c->colorspace = first->colorspace;
            c->color_primaries = first->color_primaries;
            c->color_trc = first->color_trc;
            c->chroma_sample_location = first->chroma_location;
            if (withProfile) c->profile = toH264    ? AV_PROFILE_H264_HIGH
                                          : tenBit_ ? AV_PROFILE_HEVC_MAIN_10
                                                    : AV_PROFILE_HEVC_MAIN;
            if (mux()->oformat->flags & AVFMT_GLOBALHEADER) c->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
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
                            std::to_string(width_) + "×" + std::to_string(height_) + " video at this rate (" +
                            avError(err) + ").");
        }
        videoStream_ = avformat_new_stream(mux(), nullptr);
        if (!videoStream_) throw std::bad_alloc();
        AVCodecParameters* to = videoStream_->codecpar;
        openTagger();
        check(avcodec_parameters_copy(to, tagger_->par_out), "Video track");
        to->codec_tag = 0;
        if (codec->id == AV_CODEC_ID_HEVC && !strcmp(mux()->oformat->name, "mp4"))
            to->codec_tag = MKTAG('h', 'v', 'c', '1');
        for (AVPacketSideDataType type : {AV_PKT_DATA_DISPLAYMATRIX, AV_PKT_DATA_MASTERING_DISPLAY_METADATA,
                                          AV_PKT_DATA_CONTENT_LIGHT_LEVEL}) {
            auto* sd = av_packet_side_data_get(par->coded_side_data, par->nb_coded_side_data, type);
            if (!sd) continue;
            auto* copy = av_packet_side_data_new(&to->coded_side_data, &to->nb_coded_side_data, type, sd->size, 0);
            if (!copy) throw std::bad_alloc();
            memcpy(copy->data, sd->data, sd->size);
        }
        videoStream_->time_base = timeBase_;
        videoStream_->sample_aspect_ratio = video_->sample_aspect_ratio;
        videoStream_->avg_frame_rate = video_->framerate;
        av_dict_copy(&videoStream_->metadata, main_.video()->metadata, 0);
        av_dict_set(&videoStream_->metadata, "encoder", nullptr, 0);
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
        check(av_bsf_init(bsf), "Color information");
    }

    void openAudio() {
        // The main video's tracks; if it has none, one track in the format of the first clip that has.
        const Source* model = &main_;
        int count = audioTracks(main_);
        for (size_t i = 0; !count && i < segments_.size(); i++)
            if (audioTracks(*segments_[i].source)) model = segments_[i].source.get(), count = 1;
        const AVCodec* codec = avcodec_find_encoder_by_name("aac");
        if (count && !codec) throw Error("This build has no AAC encoder.");
        for (int t = 0; t < count; t++) {
            const AVStream* from = audioStream(*model, t);
            Track track;
            track.format.rate = from->codecpar->sample_rate;
            const int* rates = nullptr;
            int rateCount = 0;
            avcodec_get_supported_config(nullptr, codec, AV_CODEC_CONFIG_SAMPLE_RATE, 0,
                                         reinterpret_cast<const void**>(&rates), &rateCount);
            if (rates && std::find(rates, rates + rateCount, track.format.rate) == rates + rateCount)
                track.format.rate = 48000;
            const int channels = from->codecpar->ch_layout.nb_channels;
            av_channel_layout_default(&track.format.layout, channels >= 1 && channels <= 6 ? channels : 2);

            track.encoder.reset(avcodec_alloc_context3(codec));
            AVCodecContext* c = track.encoder.get();
            c->sample_rate = track.format.rate;
            c->sample_fmt = AV_SAMPLE_FMT_FLTP;
            check(av_channel_layout_copy(&c->ch_layout, &track.format.layout), "Audio");
            const int n = c->ch_layout.nb_channels;
            c->bit_rate = std::clamp<int64_t>(from->codecpar->bit_rate, 96000 * n, 160000 * n);
            c->time_base = {1, c->sample_rate};
            if (mux()->oformat->flags & AVFMT_GLOBALHEADER) c->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
            check(avcodec_open2(c, codec, nullptr), "Audio encoder");
            track.stream = avformat_new_stream(mux(), nullptr);
            if (!track.stream) throw std::bad_alloc();
            check(avcodec_parameters_from_context(track.stream->codecpar, c), "Audio track");
            track.stream->time_base = c->time_base;
            track.stream->disposition = from->disposition;
            if (auto* lang = av_dict_get(from->metadata, "language", nullptr, 0))
                av_dict_set(&track.stream->metadata, "language", lang->value, 0);
            tracks_.push_back(std::move(track));
        }
    }

    void segment(const Segment& s) {
        const Source& src = *s.source;
        FrameDecoder decoder(src, 1);
        const AVRational tb = src.video()->time_base;
        const int64_t start = src.frame(s.first).pts;
        const int have = audioTracks(src);
        for (size_t t = 0; t < tracks_.size(); t++) {
            const int use = have ? std::min(int(t), have - 1) : -1;
            tracks_[t].reader = std::make_unique<AudioReader>(s, use, tracks_[t].format);
        }
        Fitter fitter(main_, src, width_, height_, tenBit_);
        const int64_t begin = clock_;
        if (sound_) sound_->begin(s, av_rescale_q(begin, timeBase_, {1, 1000000000}));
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
            send(video_.get(), f.get(), videoStream_);
            writeAudio(clock_, false);
            if (sound_) sound_->writeUntil(av_rescale_q(clock_, timeBase_, {1, 1000000000}));
            out_.report(clock_ * av_q2d(timeBase_) / total_);
        }
        if (sound_) sound_->end();
    }

    /** Produces audio up to a video time. */
    void writeAudio(int64_t until, bool finish) {
        for (auto& t : tracks_) {
            const int64_t goal = av_rescale_q(until, timeBase_, {1, t.format.rate});
            while (t.samples < goal) {
                const int size = t.encoder->frame_size;
                if (!t.frame) {
                    t.frame = newFrame();
                    t.frame->format = AV_SAMPLE_FMT_FLTP;
                    t.frame->nb_samples = size;
                    t.frame->sample_rate = t.format.rate;
                    check(av_channel_layout_copy(&t.frame->ch_layout, &t.format.layout), "Audio");
                    check(av_frame_get_buffer(t.frame.get(), 0), "Audio");
                    t.frame->pts = t.samples;
                    t.filled = 0;
                }
                const int n = static_cast<int>(std::min<int64_t>(size - t.filled, goal - t.samples));
                t.reader->read(reinterpret_cast<float**>(t.frame->extended_data), t.filled, n);
                t.filled += n;
                t.samples += n;
                if (t.filled == size) flushFrame(t);
            }
            if (finish) {
                if (t.frame && t.filled) flushFrame(t);
                send(t.encoder.get(), nullptr, t.stream);
            }
        }
    }

    void flushFrame(Track& t) {
        t.frame->nb_samples = t.filled;
        send(t.encoder.get(), t.frame.get(), t.stream);
        t.frame.reset();
    }

    void send(AVCodecContext* encoder, AVFrame* frame, AVStream* stream) {
        const bool isVideo = encoder == video_.get();
        const char* what = isVideo ? "The video encoder stopped" : "The audio encoder stopped";
        for (int err = AVERROR(EAGAIN); err == AVERROR(EAGAIN);) {
            err = avcodec_send_frame(encoder, frame);
            if (err != AVERROR(EAGAIN)) check(err, what);
            for (;;) {
                const int got = avcodec_receive_packet(encoder, packet_.get());
                if (got == AVERROR(EAGAIN) || got == AVERROR_EOF) break;
                check(got, what);
                if (isVideo) {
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
                }
                av_packet_rescale_ts(packet_.get(), encoder->time_base, stream->time_base);
                packet_->stream_index = stream->index;
                out_.write(packet_.get());
            }
        }
    }

    const std::vector<Segment>& segments_;
    const Source& main_;
    Output out_;
    const bool keepSound_;
    std::unique_ptr<SoundCopy> sound_;
    CodecPtr video_;
    BsfPtr tagger_;
    bool tenBit_ = false;
    AVStream* videoStream_ = nullptr;
    std::vector<Track> tracks_;
    PacketPtr packet_ = newPacket();
    std::map<int64_t, int64_t> durations_;
    AVRational timeBase_{};
    int width_ = 0, height_ = 0;
    AVColorSpace matrix_ = AVCOL_SPC_UNSPECIFIED;
    bool fullRange_ = false;
    int64_t clock_ = 0;  // end of the last frame sent, in timeBase_
    int64_t lastVideo_ = INT64_MIN;
    int sent_ = 0, written_ = 0;
    double total_ = 0;
};

}  // namespace

const char* outputCodec(const Source& main) {
    return targetFor(main).hevc ? "hevc" : "h264";
}

std::vector<std::string> reencodeWarnings(const Source& main, const std::vector<Segment>& segments) {
    std::vector<std::string> v;
    const AVCodecParameters* par = main.videoParams();
    const bool hdr = par->color_trc == AVCOL_TRC_SMPTE2084 || par->color_trc == AVCOL_TRC_ARIB_STD_B67;
    const int kept = targetFor(main).tenBit ? 10 : 8;
    if (main.bitDepth() > kept)
        v.push_back("This video is " + std::to_string(main.bitDepth()) + "-bit" + (hdr ? " HDR" : "") +
                    ". This phone's encoder can only keep " + std::to_string(kept) +
                    " bits, so smooth areas such as skies may show bands.");
    const AVPixFmtDescriptor* d = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(par->format));
    if (d && (d->log2_chroma_w != 1 || d->log2_chroma_h != 1))
        v.push_back("This video stores color in more detail than the phone's encoder can. Fine color edges "
                    "will be softer.");
    if (par->width % 2 || par->height % 2)
        v.push_back("The output will be " + std::to_string(FFALIGN(par->width, 2)) + "×" +
                    std::to_string(FFALIGN(par->height, 2)) + ", because encoders need even sizes.");
    const Segment& s = firstOf(main, segments);
    if (sourceBitrate(main, s.first, s.last) > 100e6)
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

void reencodeSegments(const Source& main, const std::vector<Segment>& segments, bool keepSound, Container container,
                      int outFd, const Progress& progress) {
    Job(main, segments, keepSound, container, outFd, progress).run();
}
