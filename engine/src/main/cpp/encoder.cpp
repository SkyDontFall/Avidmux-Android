// SPDX-License-Identifier: GPL-3.0-or-later
#include "encoder.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <map>
#include <mutex>
#include <optional>
#include <tuple>

AVCodecID codecOf(Encoder encoder) {
    switch (encoder) {
        case Encoder::PhoneHevc:
        case Encoder::X265: return AV_CODEC_ID_HEVC;
        case Encoder::PhoneAv1:
        case Encoder::SvtAv1: return AV_CODEC_ID_AV1;
        case Encoder::PhoneVp9:
        case Encoder::Vpx: return AV_CODEC_ID_VP9;
        default: return AV_CODEC_ID_H264;
    }
}

std::string nameOf(Encoder encoder) {
    switch (encoder) {
        case Encoder::X264: return "x264";
        case Encoder::X265: return "x265";
        case Encoder::SvtAv1: return "SVT-AV1";
        case Encoder::Vpx: return "libvpx";
        default: return "The phone's " + displayName(codecOf(encoder)) + " encoder";
    }
}

/** What FFmpeg calls it. */
static const char* ffmpegName(Encoder encoder) {
    switch (encoder) {
#ifdef __ANDROID__
        case Encoder::PhoneH264: return "h264_mediacodec";
        case Encoder::PhoneHevc: return "hevc_mediacodec";
        case Encoder::PhoneAv1: return "av1_mediacodec";
        case Encoder::PhoneVp9: return "vp9_mediacodec";
#else  // Others stand in for them in desktop tests.
        case Encoder::PhoneH264: return "libx264";
        case Encoder::PhoneHevc: return "libx265";
        case Encoder::PhoneAv1: return "libsvtav1";
        case Encoder::PhoneVp9: return "libvpx-vp9";
#endif
        case Encoder::X264: return "libx264";
        case Encoder::X265: return "libx265";
        case Encoder::SvtAv1: return "libsvtav1";
        case Encoder::Vpx: return "libvpx-vp9";
        case Encoder::Auto: break;
    }
    throw Error("No encoder is chosen.");
}

AVPixelFormat inputFormat(Encoder encoder, bool tenBit) {
#ifdef __ANDROID__
    if (isPhones(encoder)) return tenBit ? AV_PIX_FMT_P010 : AV_PIX_FMT_NV12;
#else  // x264 takes what phones take.
    if (encoder == Encoder::PhoneH264) return AV_PIX_FMT_NV12;
#endif
    return tenBit ? AV_PIX_FMT_YUV420P10 : AV_PIX_FMT_YUV420P;
}

static int profileFor(AVCodecID codec, bool tenBit) {
    switch (codec) {
        case AV_CODEC_ID_HEVC: return tenBit ? AV_PROFILE_HEVC_MAIN_10 : AV_PROFILE_HEVC_MAIN;
        case AV_CODEC_ID_AV1: return AV_PROFILE_AV1_MAIN;
        case AV_CODEC_ID_VP9: return tenBit ? AV_PROFILE_VP9_2 : AV_PROFILE_VP9_0;
        default: return AV_PROFILE_H264_HIGH;
    }
}

/** The options of the encoders in this app. */
static void setOptions(AVDictionary** o, AVCodecContext* c, Encoder encoder, const VideoEncoding& e, Pass pass) {
    const auto set = [&](const char* key, const std::string& value) { check(av_dict_set(o, key, value.c_str(), 0), "Video encoder"); };
    const int effort = std::clamp(e.effort, 0, 2), quality = std::clamp(e.quality, 0, 3);
    const auto rate = [&](std::initializer_list<int> steps) {
        if (!e.bitrate) set("crf", std::to_string(steps.begin()[quality]));
    };
    if (pass == Pass::First) c->flags |= AV_CODEC_FLAG_PASS1;
    if (pass == Pass::Second) c->flags |= AV_CODEC_FLAG_PASS2;
    const std::string notes = e.folder + "/passes";
    switch (encoder) {
        case Encoder::X264:
            set("preset", std::initializer_list<const char*>{"veryfast", "medium", "slow"}.begin()[effort]);
            rate({28, 23, 19, 15});
            set("x264-params", "ratetol=0.1");  // or else a short video misses the bitrate by more than 10 %
            if (pass != Pass::Only) set("stats", notes);
            break;
        case Encoder::X265:
            set("preset", std::initializer_list<const char*>{"superfast", "fast", "slow"}.begin()[effort]);
            rate({29, 25, 21, 17});
            set("x265-params", "log-level=error:slow-firstpass=0");
            if (pass != Pass::Only) set("x265-stats", notes);
            break;
        case Encoder::SvtAv1:
            set("preset", std::initializer_list<const char*>{"10", "8", "5"}.begin()[effort]);
            rate({42, 33, 25, 17});
            // How far it may be off. As it comes, videos can get a quarter too small.
            if (e.bitrate) set("svtav1-params", "undershoot-pct=0:overshoot-pct=5");
            break;
        case Encoder::Vpx:
            set("deadline", "good");
            set("cpu-used", std::initializer_list<const char*>{"5", "3", "1"}.begin()[effort]);
            set("row-mt", "1");
            set("tile-columns", c->width >= 2560 ? "3" : c->width >= 1280 ? "2" : c->width >= 640 ? "1" : "0");
            set("auto-alt-ref", "1");
            set("lag-in-frames", "25");
            rate({42, 34, 27, 18});
            break;
        default: break;
    }
}

CodecPtr openEncoder(Encoder encoder, const VideoEncoding& encoding, const VideoFormat& f, Pass pass, char* notes) {
    const AVCodec* codec = avcodec_find_encoder_by_name(ffmpegName(encoder));
    if (!codec) throw Error(std::string("This build has no ") + ffmpegName(encoder) + " encoder.");
    int error = 0;
    for (bool withProfile : {true, false}) {  // some of the phones' encoders refuse a named profile
        CodecPtr c(avcodec_alloc_context3(codec));
        if (!c) throw std::bad_alloc();
        c->width = f.width;
        c->height = f.height;
        c->pix_fmt = inputFormat(encoder, f.tenBit);
        c->time_base = f.timeBase;
        c->framerate = av_d2q(std::clamp(f.fps, 1., 240.), 1000);
        c->gop_size = std::max(1, int(std::lround(encoding.keyframes * f.fps)));
        if (isPhones(encoder) || encoding.bitrate) c->bit_rate = f.bitrate;
        c->sample_aspect_ratio = f.aspect;
        c->color_range = f.range;
        c->colorspace = f.matrix;
        c->color_primaries = f.primaries;
        c->color_trc = f.curve;
        c->chroma_sample_location = f.chroma;
        if (withProfile) c->profile = profileFor(codec->id, f.tenBit);
        c->flags |= AV_CODEC_FLAG_GLOBAL_HEADER | AV_CODEC_FLAG_CLOSED_GOP;  // the latter so that the result can be cut at every keyframe
        c->stats_in = pass == Pass::Second ? notes : nullptr;
        AVDictionary* options = nullptr;
        const std::unique_ptr<AVDictionary*, void (*)(AVDictionary**)> freeing(&options, av_dict_free);
        if (isPhones(encoder)) {
            c->max_b_frames = 0;
#ifdef __ANDROID__
            av_dict_set(&options, "bitrate_mode", "cbr", 0);
#else
            const bool x26 = codec->id == AV_CODEC_ID_H264 || codec->id == AV_CODEC_ID_HEVC;
            av_dict_set(&options, "preset", x26 ? getenv("PRESET") ? getenv("PRESET") : "ultrafast" : "12", 0);
            if (codec->id == AV_CODEC_ID_HEVC) av_dict_set(&options, "x265-params", "log-level=error", 0);
            if (codec->id == AV_CODEC_ID_VP9) av_dict_set(&options, "deadline", "realtime", 0), av_dict_set(&options, "cpu-used", "8", 0);
#endif
        } else {
            // They write it into the video itself. For the phones' encoders, only the file says it.
            if (f.light)
                for (auto [from, to] : {std::pair{AV_PKT_DATA_MASTERING_DISPLAY_METADATA, AV_FRAME_DATA_MASTERING_DISPLAY_METADATA},
                                        std::pair{AV_PKT_DATA_CONTENT_LIGHT_LEVEL, AV_FRAME_DATA_CONTENT_LIGHT_LEVEL}}) {
                    const auto* sd = av_packet_side_data_get(f.light->coded_side_data, f.light->nb_coded_side_data, from);
                    if (!sd) continue;
                    auto* copy = av_frame_side_data_new(&c->decoded_side_data, &c->nb_decoded_side_data, to, sd->size, 0);
                    if (!copy) throw std::bad_alloc();
                    memcpy(copy->data, sd->data, sd->size);
                }
            c->thread_count = 0;  // as many as the processor has. libvpx would use one.
            setOptions(&options, c.get(), encoder, encoding, pass);
        }
        error = avcodec_open2(c.get(), codec, &options);
        if (error >= 0) return c;
        if (!isPhones(encoder) || f.tenBit) break;
    }
    throw Error(nameOf(encoder) + " does not accept " + std::to_string(f.width) + "×" + std::to_string(f.height) + " video at this rate (" +
                avError(error) + ").");
}

bool canEncode(Encoder encoder, int width, int height, bool tenBit, int failureSeconds) {
    if (tenBit && !knowsTenBits(encoder)) return false;
    if (!isPhones(encoder)) return true;
    using Clock = std::chrono::steady_clock;
    static std::mutex lock;
    // When it failed last, or nothing if it works.
    static std::map<std::tuple<Encoder, int, int, bool>, std::optional<Clock::time_point>> tried;
    std::lock_guard guard(lock);
    const std::tuple key(encoder, width, height, tenBit);
    if (const auto it = tried.find(key); it != tried.end() && (!it->second || Clock::now() - *it->second < std::chrono::seconds(failureSeconds))) return !it->second;
    std::optional<Clock::time_point> failed;
    try {
        openEncoder(encoder, {}, {width, height, {1, 1}, {1, 30}, 30, 10000000, tenBit});
    } catch (const Error&) {
        failed = Clock::now();
    }
    tried[key] = failed;
    return !failed;
}
