// SPDX-License-Identifier: GPL-3.0-or-later
#include "grab.h"

#include <algorithm>
#include <cmath>
#include <cstring>

#include "render.h"

extern "C" {
#include <libavutil/crc.h>
#include <libavutil/csp.h>
#include <libavutil/intreadwrite.h>
#include <libavutil/mastering_display_metadata.h>
}

/** Inserts a chunk right after the PNG's IHDR. */
static PacketPtr withChunk(const AVPacket* png, const char* type, const std::vector<uint8_t>& data) {
    const int at = 8 + 25;  // signature and IHDR chunk
    const int extra = 12 + static_cast<int>(data.size());
    PacketPtr out = newPacket();
    check(av_new_packet(out.get(), png->size + extra), "PNG");
    uint8_t* p = out->data;
    memcpy(p, png->data, at);
    p += at;
    AV_WB32(p, static_cast<uint32_t>(data.size()));
    memcpy(p + 4, type, 4);
    memcpy(p + 8, data.data(), data.size());
    const uint32_t crc = av_crc(av_crc_get_table(AV_CRC_32_IEEE_LE), ~0u, p + 4, 4 + data.size()) ^ ~0u;
    AV_WB32(p + 8 + data.size(), crc);
    memcpy(p + extra, png->data + at, png->size - at);
    return out;
}

/** Mastering display chunk. FFmpeg 9.1 writes the primaries of this one at the wrong offsets. */
static std::vector<uint8_t> masteringChunk(const AVMasteringDisplayMetadata& m) {
    std::vector<uint8_t> d(24);
    auto scaled = [](AVRational v, int unit) { return uint32_t(av_q2d(v) * unit + 0.5); };
    for (int i = 0; i < 3; i++)
        for (int k = 0; k < 2; k++) AV_WB16(&d[4 * i + 2 * k], scaled(m.display_primaries[i][k], 50000));
    for (int k = 0; k < 2; k++) AV_WB16(&d[12 + 2 * k], scaled(m.white_point[k], 50000));
    AV_WB32(&d[16], scaled(m.max_luminance, 10000));
    AV_WB32(&d[20], scaled(m.min_luminance, 10000));
    return d;
}

/**
 * Converts YUV of more than 8 bits to 16-bit RGB. swscale only upsamples the chroma here: its own
 * conversion puts white at 65280 instead of 65535. Returns false for formats it does not handle.
 */
static bool deepYuvToRgb(const AVFrame* src, AVFrame* dst) {
    const AVPixFmtDescriptor* desc = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(src->format));
    const int depth = desc->comp[0].depth;
    const AVPixelFormat even = depth == 10 ? AV_PIX_FMT_YUV444P10 : depth == 12 ? AV_PIX_FMT_YUV444P12 : AV_PIX_FMT_NONE;
    const AVLumaCoefficients* luma = av_csp_luma_coeffs_from_avcsp(matrixOf(src));
    if ((desc->flags & AV_PIX_FMT_FLAG_RGB) || desc->nb_components < 3 || even == AV_PIX_FMT_NONE || !luma ||
        matrixOf(src) == AVCOL_SPC_BT2020_CL)
        return false;

    FramePtr up = newFrame();
    up->format = even;
    up->width = src->width;
    up->height = src->height;
    check(av_frame_get_buffer(up.get(), 0), "Frame picture");
    SwsPtr sws = openScaler(src, src->width, src->height, even, SWS_BICUBIC | SWS_ACCURATE_RND, matrixOf(src),
                            isFullRange(src));
    check(sws_scale(sws.get(), src->data, src->linesize, 0, src->height, up->data, up->linesize),
          "Converting the frame");

    const bool full = isFullRange(src);
    const float unit = float(1 << (depth - 8)), top = float((1 << depth) - 1);
    const float black = full ? 0 : 16 * unit, ySpan = full ? top : 219 * unit;
    const float middle = 128 * unit, cSpan = full ? top : 224 * unit;
    const float kr = float(av_q2d(luma->cr)), kg = float(av_q2d(luma->cg)), kb = float(av_q2d(luma->cb));
    auto store = [](uint8_t* p, float v) {
        AV_WB16(p, static_cast<uint16_t>(std::lround(std::clamp(v, 0.f, 1.f) * 65535)));
    };
    for (int y = 0; y < src->height; y++) {
        const auto row = [&](int p) {
            return reinterpret_cast<const uint16_t*>(up->data[p] + int64_t(y) * up->linesize[p]);
        };
        const uint16_t *Y = row(0), *U = row(1), *V = row(2);
        uint8_t* out = dst->data[0] + int64_t(y) * dst->linesize[0];
        for (int x = 0; x < src->width; x++, out += 6) {
            const float l = (Y[x] - black) / ySpan;
            const float r = l + 2 * (1 - kr) * (V[x] - middle) / cSpan;
            const float b = l + 2 * (1 - kb) * (U[x] - middle) / cSpan;
            store(out, r);
            store(out + 2, (l - kr * r - kb * b) / kg);
            store(out + 4, b);
        }
    }
    return true;
}

PacketPtr encodePng(const AVFrame* src, int rotation, AVRational aspect) {
    const AVPixFmtDescriptor* desc = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(src->format));
    const int depth = desc->comp[0].depth;
    const AVPixelFormat rgb = depth > 8 ? AV_PIX_FMT_RGB48BE : AV_PIX_FMT_RGB24;
    const int bytes = depth > 8 ? 6 : 3;
    auto picture = [&](int w, int h) {
        FramePtr f = newFrame();
        f->format = rgb;
        f->width = w;
        f->height = h;
        check(av_frame_get_buffer(f.get(), 0), "Frame picture");
        return f;
    };

    FramePtr flat = picture(src->width, src->height);
    if (depth <= 8 || !deepYuvToRgb(src, flat.get())) {
        SwsPtr sws = openScaler(src, src->width, src->height, rgb,
                                SWS_BICUBIC | SWS_ACCURATE_RND | SWS_FULL_CHR_H_INT | SWS_FULL_CHR_H_INP);
        check(sws_scale(sws.get(), src->data, src->linesize, 0, src->height, flat->data, flat->linesize),
              "Converting the frame");
    }
    if (rotation) {
        const bool side = rotation != 180;
        FramePtr turned = picture(side ? src->height : src->width, side ? src->width : src->height);
        rotatePixels(flat->data[0], flat->linesize[0], src->width, src->height, turned->data[0],
                     turned->linesize[0], bytes, rotation);
        flat = std::move(turned);
        if (side) aspect = av_inv_q(aspect);
    }

    // The encoder writes cICP, cHRM and gAMA from these. Files that state no colors get none.
    flat->color_primaries = src->color_primaries;
    flat->color_trc = src->color_trc;
    flat->colorspace = AVCOL_SPC_RGB;
    flat->color_range = AVCOL_RANGE_JPEG;
    if (auto* sd = av_frame_get_side_data(src, AV_FRAME_DATA_CONTENT_LIGHT_LEVEL))
        if (auto* copy = av_frame_new_side_data(flat.get(), sd->type, sd->size))
            memcpy(copy->data, sd->data, sd->size);

    const AVCodec* codec = avcodec_find_encoder_by_name("png");
    if (!codec) throw Error("This build has no PNG encoder.");
    CodecPtr c(avcodec_alloc_context3(codec));
    c->width = flat->width;
    c->height = flat->height;
    c->pix_fmt = rgb;
    c->time_base = {1, 1};
    c->sample_aspect_ratio = aspect;
    c->bits_per_raw_sample = depth;
    c->compression_level = 6;
    c->thread_count = 1;
    check(avcodec_open2(c.get(), codec, nullptr), "PNG encoder");
    PacketPtr png = newPacket();
    check(avcodec_send_frame(c.get(), flat.get()), "PNG encoder");
    check(avcodec_receive_packet(c.get(), png.get()), "PNG encoder");

    if (auto* sd = av_frame_get_side_data(src, AV_FRAME_DATA_MASTERING_DISPLAY_METADATA)) {
        auto* m = reinterpret_cast<AVMasteringDisplayMetadata*>(sd->data);
        if (m->has_primaries && m->has_luminance) return withChunk(png.get(), "mDCV", masteringChunk(*m));
    }
    return png;
}
