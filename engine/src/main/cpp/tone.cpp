// SPDX-License-Identifier: GPL-3.0-or-later
#include "tone.h"

#include <algorithm>
#include <cmath>

#include "crew.h"
#include "stage.h"

extern "C" {
#include <libavutil/dovi_meta.h>
#include <libavutil/mastering_display_metadata.h>
}

namespace {

constexpr int ROOTS = 1 << 13;
constexpr double FULL = 255 << 8;  // what libswscale makes of full white in 16 bits
constexpr float WHITE = 0.8f;  // the light of normal white in the result

/** Light in nits. */
double fromPq(double level) {
    const double p = std::pow(level, 32 / 2523.);
    return 10000 * std::pow(std::max(0., p - 3424. / 4096) / (2413. / 128 - 2392. / 128 * p), 16384 / 2610.);
}

/** Light of the scene, from 0 to 1. */
double fromHlg(double level) { return level <= 0.5 ? level * level / 3 : (std::exp((level - 0.55991073) / 0.17883277) + 0.28466892) / 12; }

double toSrgb(double light) { return light <= 0.0031308 ? 12.92 * light : 1.055 * std::pow(light, 1 / 2.4) - 0.055; }

const uint8_t* sideData(const AVCodecParameters* par, AVPacketSideDataType type) {
    const auto* sd = par ? av_packet_side_data_get(par->coded_side_data, par->nb_coded_side_data, type) : nullptr;
    return sd ? sd->data : nullptr;
}

const uint8_t* sideData(const AVFrame* f, AVFrameSideDataType type) {
    const auto* sd = f ? av_frame_get_side_data(f, type) : nullptr;
    return sd ? sd->data : nullptr;
}

/** White is 75 % of the signal of HLG, and screens raise what the camera saw to the power of 1.2. */
constexpr double HLG_WHITE = 0.26496256;

}  // namespace

double hdrLevel(AVColorTransferCharacteristic curve, double light) {
    light = std::max(0., light);
    if (curve == AVCOL_TRC_SMPTE2084) {
        const double y = std::pow(light * WHITE_NITS / 10000, 2610. / 16384);
        return std::pow((3424. / 4096 + 2413. / 128 * y) / (1 + 2392. / 128 * y), 2523. / 32);
    }
    const double e = HLG_WHITE * std::pow(light, 1 / 1.2);
    return e <= 1. / 12 ? std::sqrt(3 * e) : 0.17883277 * std::log(12 * e - 0.28466892) + 0.55991073;
}

double hdrLight(AVColorTransferCharacteristic curve, double level) {
    level = std::clamp(level, 0., 1.);
    return curve == AVCOL_TRC_SMPTE2084 ? fromPq(level) / WHITE_NITS : std::pow(fromHlg(level) / HLG_WHITE, 1.2);
}

double peakOf(const AVCodecParameters* par, const AVFrame* first) {
    constexpr double USUAL = 1000;
    if ((first ? first->color_trc : par->color_trc) == AVCOL_TRC_ARIB_STD_B67) return USUAL;
    const auto known = [](double nits) { return nits > 0 && nits <= 10000; };
    for (const uint8_t* data : {sideData(par, AV_PKT_DATA_CONTENT_LIGHT_LEVEL), sideData(first, AV_FRAME_DATA_CONTENT_LIGHT_LEVEL)})
        if (const auto* l = reinterpret_cast<const AVContentLightMetadata*>(data); l && known(l->MaxCLL)) return std::max(WHITE_NITS, double(l->MaxCLL));
    for (const uint8_t* data : {sideData(par, AV_PKT_DATA_MASTERING_DISPLAY_METADATA), sideData(first, AV_FRAME_DATA_MASTERING_DISPLAY_METADATA)})
        if (const auto* m = reinterpret_cast<const AVMasteringDisplayMetadata*>(data); m && m->has_luminance && m->max_luminance.den && known(av_q2d(m->max_luminance)))
            return std::max(WHITE_NITS, av_q2d(m->max_luminance));
    return USUAL;
}

std::string toneProblem(const AVCodecParameters* par) {
    const auto* d = reinterpret_cast<const AVDOVIDecoderConfigurationRecord*>(sideData(par, AV_PKT_DATA_DOVI_CONF));
    if (!d || d->dv_profile != 5) return "";
    return "This is Dolby Vision of profile 5, which holds no normal HDR picture. Its colors cannot be converted.";
}

ToneMapper::ToneMapper(AVColorTransferCharacteristic curve, double peakNits, bool pictures)
    : hlg_(curve == AVCOL_TRC_ARIB_STD_B67), peak_(float(peakNits / WHITE_NITS)), bend_(4 * (peak_ - 1) - 1), light_(65536), level_(ROOTS + 1) {
    for (int i = 0; i < 65536; i++) light_[i] = float(hlg_ ? fromHlg(std::min(1., i / FULL)) : fromPq(std::min(1., i / FULL)) / WHITE_NITS);
    for (int i = 0; i <= ROOTS; i++) {
        const double light = std::pow(double(i) / ROOTS, 2);
        level_[i] = float(pictures ? toSrgb(light) : std::pow(light, 1 / 2.4));
    }
}

inline void ToneMapper::map(float& r, float& g, float& b) const {
    if (hlg_) {
        // What the camera saw becomes what a screen of 1000 nits shows.
        const float y = 0.2627f * r + 0.6780f * g + 0.0593f * b, gain = y > 0 ? float(1000 / WHITE_NITS) * std::pow(y, 0.2f) : 0;
        r *= gain, g *= gain, b *= gain;
    }
    const float most = std::max({r, g, b});
    float gain = WHITE;
    if (most > 1) {
        // Without any room between white and the peak, there is nothing to compress.
        const float t = most < peak_ ? (most - 1) / (peak_ - 1) : 1;
        gain = (t < 1 ? WHITE + (1 - WHITE) * t * (1 + bend_) / (1 + bend_ * t) : 1) / most;
    }
    r *= gain, g *= gain, b *= gain;
    const float r2 = 1.660491f * r - 0.587641f * g - 0.072850f * b, g2 = -0.124550f * r + 1.132900f * g - 0.008349f * b, b2 = -0.018151f * r - 0.100579f * g + 1.118730f * b;
    r = std::clamp(r2, 0.f, 1.f), g = std::clamp(g2, 0.f, 1.f), b = std::clamp(b2, 0.f, 1.f);
}

FramePtr ToneMapper::convert(const AVFrame* f, FramePool& pool) {
    if (!sws_ || f->width != width_ || f->height != height_ || f->format != format_) {
        sws_ = openScaler(f, f->width, f->height, AV_PIX_FMT_GBRP16, SWS_BICUBIC | SWS_ACCURATE_RND | SWS_FULL_CHR_H_INT | SWS_FULL_CHR_H_INP, AVCOL_SPC_RGB, true);
        width_ = f->width, height_ = f->height, format_ = f->format;
    }
    const FramePtr rgb = pool.get(AV_PIX_FMT_GBRP16, f->width, f->height);
    check(sws_scale(sws_.get(), f->data, f->linesize, 0, f->height, rgb->data, rgb->linesize), "Converting the colors");
    FramePtr out = pool.get(AV_PIX_FMT_YUV444P, f->width, f->height);
    inRows(f->height, [&](int from, int to) {
        const auto row = [](const FramePtr& p, int plane, int y) { return p->data[plane] + int64_t(y) * p->linesize[plane]; };
        for (int y = from; y < to; y++) {
            const auto *g = reinterpret_cast<const uint16_t*>(row(rgb, 0, y)), *b = reinterpret_cast<const uint16_t*>(row(rgb, 1, y)), *r = reinterpret_cast<const uint16_t*>(row(rgb, 2, y));
            uint8_t *ys = row(out, 0, y), *us = row(out, 1, y), *vs = row(out, 2, y);
            for (int x = 0; x < f->width; x++) {
                float c[3] = {light_[r[x]], light_[g[x]], light_[b[x]]};
                map(c[0], c[1], c[2]);
                for (float& v : c) v = level_[int(std::sqrt(v) * ROOTS + 0.5f)];
                const float luma = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2];
                ys[x] = uint8_t(16.5f + 219 * luma);
                us[x] = uint8_t(128.5f + 224 * (c[2] - luma) / 1.8556f), vs[x] = uint8_t(128.5f + 224 * (c[0] - luma) / 1.5748f);
            }
        }
    });
    return out;
}
