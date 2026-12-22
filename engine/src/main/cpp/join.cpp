// SPDX-License-Identifier: GPL-3.0-or-later
#include "join.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace {

std::string differs(const std::string& what, const std::string& is, const std::string& insteadOf) {
    return what + " is " + is + " instead of " + insteadOf;
}

std::string text(const char* s) { return s ? s : "unknown"; }

std::string size(const AVCodecParameters* p) { return std::to_string(p->width) + "×" + std::to_string(p->height); }

std::string layout(const AVCodecParameters* p) {
    char s[64] = "unknown";
    av_channel_layout_describe(&p->ch_layout, s, sizeof s);
    return s;
}

std::string aspect(const Source& s) {
    auto* st = const_cast<AVStream*>(s.video());
    AVRational a = av_guess_sample_aspect_ratio(const_cast<AVFormatContext*>(s.format().ctx.get()), st, nullptr);
    if (a.num <= 0 || a.den <= 0) a = {1, 1};
    av_reduce(&a.num, &a.den, a.num, a.den, 1 << 16);
    return std::to_string(a.num) + ":" + std::to_string(a.den);
}

/** How many color samples there are per brightness sample, such as 4:2:0. */
std::string chroma(const AVCodecParameters* p) {
    const AVPixFmtDescriptor* d = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(p->format));
    if (!d) return "unknown";
    if (d->nb_components < 3) return "gray";
    if (d->flags & AV_PIX_FMT_FLAG_RGB) return "RGB";
    return !d->log2_chroma_w ? "4:4:4" : !d->log2_chroma_h ? "4:2:2" : "4:2:0";
}

/** Video that does not say has the limited range. */
bool fullRange(const AVCodecParameters* p) {
    const char* format = av_get_pix_fmt_name(static_cast<AVPixelFormat>(p->format));
    return p->color_range == AVCOL_RANGE_JPEG || (format && !strncmp(format, "yuvj", 4));
}

bool hasNals(const AVCodecParameters* p) { return p->codec_id == AV_CODEC_ID_H264 || p->codec_id == AV_CODEC_ID_HEVC; }

bool sameBytes(const AVCodecParameters* a, const AVCodecParameters* b) {
    return a->extradata_size == b->extradata_size && (!a->extradata_size || !memcmp(a->extradata, b->extradata, a->extradata_size));
}

std::vector<const AVCodecParameters*> sounds(const Source& s) {
    std::vector<const AVCodecParameters*> v;
    const AVFormatContext* ctx = s.format().ctx.get();
    for (unsigned i = 0; i < ctx->nb_streams; i++)
        if (ctx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO) v.push_back(ctx->streams[i]->codecpar);
    return v;
}

std::string soundDifference(const AVCodecParameters* a, const AVCodecParameters* b) {
    if (a->codec_id != b->codec_id) return differs("the sound format", displayName(b->codec_id), displayName(a->codec_id));
    if (a->sample_rate != b->sample_rate)
        return differs("the sound's sample rate", std::to_string(b->sample_rate) + " Hz", std::to_string(a->sample_rate) + " Hz");
    if (av_channel_layout_compare(&a->ch_layout, &b->ch_layout)) return differs("the sound's channel layout", layout(b), layout(a));
    if (a->profile != b->profile)
        return differs("the sound's profile", text(avcodec_profile_name(b->codec_id, b->profile)),
                       text(avcodec_profile_name(a->codec_id, a->profile)));
    if (a->codec_id == AV_CODEC_ID_AAC) {
        // Object type, rate and channels are in the first two bytes. Streams with ADTS headers have none.
        if (a->extradata_size >= 2 && b->extradata_size >= 2 && memcmp(a->extradata, b->extradata, 2))
            return "the sound has another codec setup";
        return "";
    }
    return sameBytes(a, b) ? "" : "the sound has another codec setup";
}

}  // namespace

std::string joinProblem(const Source& first, const Source& other) {
    if (&first == &other) return "";
    const AVCodecParameters *a = first.videoParams(), *b = other.videoParams();
    if (a->codec_id != b->codec_id) return differs("the video format", displayName(b->codec_id), displayName(a->codec_id));
    if (a->width != b->width || a->height != b->height) return differs("the resolution", size(b), size(a));
    if (first.rotation() != other.rotation())
        return differs("the rotation", std::to_string(other.rotation()) + "°", std::to_string(first.rotation()) + "°");
    if (aspect(first) != aspect(other)) return differs("the pixel shape", aspect(other), aspect(first));
    if (first.bitDepth() != other.bitDepth())
        return differs("the bit depth", std::to_string(other.bitDepth()), std::to_string(first.bitDepth()));
    if (a->profile != b->profile)
        return differs("the video profile", text(avcodec_profile_name(b->codec_id, b->profile)),
                       text(avcodec_profile_name(a->codec_id, a->profile)));
    if (fullRange(a) != fullRange(b))
        return differs("the brightness range", fullRange(b) ? "full" : "limited", fullRange(a) ? "full" : "limited");
    if (chroma(a) != chroma(b)) return differs("the color sampling", chroma(b), chroma(a));
    if (a->color_primaries != b->color_primaries)
        return differs("the color space", text(av_color_primaries_name(b->color_primaries)), text(av_color_primaries_name(a->color_primaries)));
    if (a->color_trc != b->color_trc)
        return differs("the brightness curve", text(av_color_transfer_name(b->color_trc)), text(av_color_transfer_name(a->color_trc)));
    if (a->color_space != b->color_space)
        return differs("the color matrix", text(av_color_space_name(b->color_space)), text(av_color_space_name(a->color_space)));
    if (!hasNals(a) && !sameBytes(a, b)) return "the video has another codec setup";

    const auto from = sounds(first), to = sounds(other);
    if (from.size() != to.size())
        return differs("the number of audio tracks", std::to_string(to.size()), std::to_string(from.size()));
    for (size_t i = 0; i < from.size(); i++)
        if (auto problem = soundDifference(from[i], to[i]); !problem.empty()) return problem;
    return "";
}

bool needsSetsInStream(const Source& first, const Source& other) {
    if (!hasNals(first.videoParams())) return false;
    auto sorted = [](std::vector<std::string> sets) {
        std::sort(sets.begin(), sets.end());
        sets.erase(std::unique(sets.begin(), sets.end()), sets.end());
        return sets;
    };
    return first.setsChange() || other.setsChange() || sorted(first.setsAt(0)) != sorted(other.setsAt(0));
}
