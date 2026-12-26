// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of frame grabs: grab_test <clip>...
#include <fcntl.h>
#include <unistd.h>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>

#include "barcode.h"
#include "decoder.h"
#include "grab.h"
#include "render.h"
#ifndef O_BINARY
#define O_BINARY 0
#endif

/** How often the color planes are halved: 1 and 1 for 4:2:0, 1 and 0 for 4:2:2. */
static std::pair<int, int> chromaShift(const AVFrame* f) {
    const AVPixFmtDescriptor* d = av_pix_fmt_desc_get(AVPixelFormat(f->format));
    return {d->log2_chroma_w, d->log2_chroma_h};
}

/** RGB in 0..1 from the textbook formula, written independently of swscale. */
static void reference(const AVFrame* f, int x, int y, double out[3]) {
    const int depth = av_pix_fmt_desc_get(AVPixelFormat(f->format))->comp[0].depth;
    auto at = [&](int p, int px, int py) -> double {
        const uint8_t* row = f->data[p] + int64_t(py) * f->linesize[p];
        return depth > 8 ? reinterpret_cast<const uint16_t*>(row)[px] : row[px];
    };
    const double unit = 1 << (depth - 8), full = f->color_range == AVCOL_RANGE_JPEG, max = (1 << depth) - 1;
    const double Y = full ? at(0, x, y) / max : (at(0, x, y) - 16 * unit) / (219 * unit);
    const double mid = 128 * unit, span = full ? max : 224 * unit;
    const int cx = x >> chromaShift(f).first, cy = y >> chromaShift(f).second;
    const double U = (at(1, cx, cy) - mid) / span, V = (at(2, cx, cy) - mid) / span;
    double kr = 0.299, kb = 0.114;
    if (matrixOf(f) == AVCOL_SPC_BT709) kr = 0.2126, kb = 0.0722;
    if (matrixOf(f) == AVCOL_SPC_BT2020_NCL) kr = 0.2627, kb = 0.0593;
    out[0] = Y + 2 * (1 - kr) * V;
    out[2] = Y + 2 * (1 - kb) * U;
    out[1] = (Y - kr * out[0] - kb * out[2]) / (1 - kr - kb);
    for (int i = 0; i < 3; i++) out[i] = std::clamp(out[i], 0., 1.);
}

/** True where the chroma samples around a pixel are equal, so upsampling cannot matter. */
static bool flat(const AVFrame* f, int x, int y) {
    const bool deep = av_pix_fmt_desc_get(AVPixelFormat(f->format))->comp[0].depth > 8;
    const int cx = x >> chromaShift(f).first, cy = y >> chromaShift(f).second;
    for (int p = 1; p < 3; p++) {
        auto at = [&](int px, int py) -> int {
            const uint8_t* row = f->data[p] + int64_t(py) * f->linesize[p];
            return deep ? reinterpret_cast<const uint16_t*>(row)[px] : row[px];
        };
        for (int dy = -3; dy <= 3; dy++)
            for (int dx = -3; dx <= 3; dx++)
                if (std::abs(at(cx + dx, cy + dy) - at(cx, cy)) > (deep ? 2 : 0)) return false;
    }
    return true;
}

static bool hasChunk(const AVPacket* p, const char* type, std::string* data = nullptr) {
    for (int at = 8; at + 12 <= p->size;) {
        const uint32_t n = p->data[at] << 24 | p->data[at + 1] << 16 | p->data[at + 2] << 8 | p->data[at + 3];
        if (!memcmp(p->data + at + 4, type, 4)) {
            if (data) data->assign(reinterpret_cast<const char*>(p->data + at + 8), n);
            return true;
        }
        at += 12 + n;
    }
    return false;
}

static bool test(const char* path) {
    const char* name = strrchr(path, '/') ? strrchr(path, '/') + 1 : path;
    std::string why;
    double worst = 0, sum = 0;
    int samples = 0;
    int fd = open(path, O_RDONLY | O_BINARY);
    Source s(fd, nullptr);
    close(fd);
    FrameDecoder d(s);
    for (int n : {s.frameCount() / 3 + 1, s.frameCount() - 1, 0}) {
        const AVFrame* f = d.get(n);
        PacketPtr png = encodePng(f, s.rotation(), {1, 1});
        CodecPtr c(avcodec_alloc_context3(avcodec_find_decoder(AV_CODEC_ID_PNG)));
        c->err_recognition = AV_EF_CRCCHECK | AV_EF_EXPLODE;
        avcodec_open2(c.get(), nullptr, nullptr);
        FramePtr r = newFrame();
        check(avcodec_send_packet(c.get(), png.get()), "decode png");
        check(avcodec_receive_frame(c.get(), r.get()), "decode png");
        const bool deep = s.bitDepth() > 8;
        const int rot = s.rotation(), W = f->width, H = f->height;
        if (r->format != (deep ? AV_PIX_FMT_RGB48BE : AV_PIX_FMT_RGB24)) why = "wrong pixel format";
        if (r->width != (rot % 180 ? H : W) || r->height != (rot % 180 ? W : H)) why = "wrong size";
        if (!why.empty()) break;
        auto pixel = [&](int x, int y, int k) {
            int px = x, py = y;
            if (rot == 90) px = H - 1 - y, py = x;
            if (rot == 180) px = W - 1 - x, py = H - 1 - y;
            if (rot == 270) px = y, py = W - 1 - x;
            const uint8_t* p = r->data[0] + int64_t(py) * r->linesize[0] + px * (deep ? 6 : 3) + k * (deep ? 2 : 1);
            return deep ? (p[0] << 8 | p[1]) / 65535. : p[0] / 255.;
        };
        int code = 0;
        for (int k = 0; k < 12; k++) code |= (pixel((k + 2) * (W / 16) + W / 32, H - H / 16, 1) > 0.5) << k;
        if (code != readBarcode(f)) why = "shows frame " + std::to_string(code);
        for (int y = 16; y < H - 16; y += 7)
            for (int x = 16; x < W - 16; x += 7) {
                if (!flat(f, x, y)) continue;
                double e[3];
                reference(f, x, y, e);
                for (int k = 0; k < 3; k++) {
                    const double error = std::abs(pixel(x, y, k) - e[k]);
                    worst = std::max(worst, error);
                    sum += error / 3;
                }
                samples++;
            }
        if (f->color_trc != AVCOL_TRC_UNSPECIFIED) {
            std::string icp;
            if (!hasChunk(png.get(), "cICP", &icp) || icp[0] != f->color_primaries || icp[1] != f->color_trc ||
                icp[2] != 0 || icp[3] != 1)
                why = "color information missing or wrong";
        }
        if (av_frame_get_side_data(f, AV_FRAME_DATA_MASTERING_DISPLAY_METADATA) && !hasChunk(png.get(), "mDCV"))
            why = "mastering information missing";
    }
    if (why.empty() && samples < 300 && !strstr(name, "xvid")) why = "too few flat areas to judge colors";
    // flat() lets deep chroma vary by 2 steps, which can move a color by up to 4.
    const double step = 1. / ((1 << s.bitDepth()) - 1), mean = sum / std::max(samples, 1);
    if (why.empty() && (mean > 0.3 * step || worst > (s.bitDepth() > 8 ? 4 : 0.6) * step)) why = "colors are off";
    printf("%s %-22s %d-bit, color error average %.2f worst %.2f of 255 over %d samples %s\n", why.empty() ? "ok  " : "FAIL", name,
           s.bitDepth(), sum / std::max(samples, 1) * 255, worst * 255, samples, why.c_str());
    fflush(stdout);
    return why.empty();
}

int main(int argc, char** argv) {
    av_log_set_level(AV_LOG_FATAL);
    bool ok = true;
    for (int i = 1; i < argc; i++) try {
            ok &= test(argv[i]);
        } catch (const std::exception& e) {
            printf("FAIL %s %s\n", argv[i], e.what());
            ok = false;
        }
    return ok ? 0 : 1;
}
