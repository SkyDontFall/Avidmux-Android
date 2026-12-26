// SPDX-License-Identifier: GPL-3.0-or-later
#include "looks.h"

#include <algorithm>
#include <cmath>
#include <fstream>
#include <locale>
#include <sstream>

#include "crew.h"

extern "C" {
#include <libavutil/csp.h>
#include <libavutil/pixdesc.h>
}

void Cube::apply(double c[3]) const {
    double at[3];
    int lo[3], hi[3];
    for (int i = 0; i < 3; i++) {
        const double s = std::clamp((c[i] - low[i]) / (high[i] - low[i]), 0., 1.) * (size - 1);
        lo[i] = std::min(int(s), size - 1), hi[i] = std::min(lo[i] + 1, size - 1), at[i] = s - lo[i];
    }
    const auto point = [&](bool r, bool g, bool b) { return &rgb[3 * ((size_t(b ? hi[2] : lo[2]) * size + (g ? hi[1] : lo[1])) * size + (r ? hi[0] : lo[0]))]; };
    const double dr = at[0], dg = at[1], db = at[2];
    // The four corners of the tetrahedron that holds the color, and their weights.
    const float* p[4];
    double w[4];
    p[0] = point(0, 0, 0), p[3] = point(1, 1, 1);
    if (dr > dg) {
        if (dg > db) p[1] = point(1, 0, 0), p[2] = point(1, 1, 0), w[0] = 1 - dr, w[1] = dr - dg, w[2] = dg - db, w[3] = db;
        else if (dr > db) p[1] = point(1, 0, 0), p[2] = point(1, 0, 1), w[0] = 1 - dr, w[1] = dr - db, w[2] = db - dg, w[3] = dg;
        else p[1] = point(0, 0, 1), p[2] = point(1, 0, 1), w[0] = 1 - db, w[1] = db - dr, w[2] = dr - dg, w[3] = dg;
    } else {
        if (db > dg) p[1] = point(0, 0, 1), p[2] = point(0, 1, 1), w[0] = 1 - db, w[1] = db - dg, w[2] = dg - dr, w[3] = dr;
        else if (db > dr) p[1] = point(0, 1, 0), p[2] = point(0, 1, 1), w[0] = 1 - dg, w[1] = dg - db, w[2] = db - dr, w[3] = dr;
        else p[1] = point(0, 1, 0), p[2] = point(1, 1, 0), w[0] = 1 - dg, w[1] = dg - dr, w[2] = dr - db, w[3] = db;
    }
    for (int i = 0; i < 3; i++) c[i] = w[0] * p[0][i] + w[1] * p[1][i] + w[2] * p[2][i] + w[3] * p[3][i];
}

Cube Cube::read(const std::string& path) {
    std::ifstream file(path, std::ios::binary);
    if (!file) throw Error("The LUT file cannot be read.");
    Cube cube;
    size_t count = 0;
    int number = 0;
    for (std::string line; std::getline(file, line);) {
        number++;
        if (!line.empty() && line.back() == '\r') line.pop_back();
        std::istringstream in(line);
        in.imbue(std::locale::classic());
        std::string word;
        if (!(in >> word) || word[0] == '#') continue;
        const auto bad = [&] { return Error("Line " + std::to_string(number) + " of the LUT file cannot be read: " + line.substr(0, 60)); };
        if (std::isalpha(static_cast<unsigned char>(word[0]))) {
            if (word == "LUT_1D_SIZE") throw Error("This is a 1D LUT. Only 3D LUTs can be used.");
            if (word == "LUT_3D_SIZE") {
                if (!(in >> cube.size)) throw bad();
                if (cube.size < 2 || cube.size > MOST)
                    throw Error("The LUT has " + std::to_string(cube.size) + " points on each side. From 2 to " + std::to_string(MOST) + " can be used.");
                cube.rgb.reserve(size_t(3) * cube.size * cube.size * cube.size);
            } else if (word == "DOMAIN_MIN" || word == "DOMAIN_MAX") {
                double* to = word == "DOMAIN_MIN" ? cube.low : cube.high;
                if (!(in >> to[0] >> to[1] >> to[2])) throw bad();
            } else if (word == "LUT_3D_INPUT_RANGE") {
                double a, b;
                if (!(in >> a >> b)) throw bad();
                for (int i = 0; i < 3; i++) cube.low[i] = a, cube.high[i] = b;
            }
            // TITLE and the words of single programs say nothing about the colors.
            continue;
        }
        if (!cube.size) throw Error("The file has no LUT_3D_SIZE before its colors, so it is not a 3D .cube LUT.");
        std::istringstream values(line);
        values.imbue(std::locale::classic());
        double r, g, b;
        if (!(values >> r >> g >> b) || !std::isfinite(r) || !std::isfinite(g) || !std::isfinite(b)) throw bad();
        if (++count > size_t(cube.size) * cube.size * cube.size) break;
        cube.rgb.insert(cube.rgb.end(), {float(r), float(g), float(b)});
    }
    if (!cube.size) throw Error("The file has no LUT_3D_SIZE, so it is not a 3D .cube LUT.");
    const size_t wanted = size_t(cube.size) * cube.size * cube.size;
    if (count != wanted) throw Error("The LUT should have " + std::to_string(wanted) + " colors, but it has " + std::to_string(count) + ".");
    for (int i = 0; i < 3; i++)
        if (!(cube.high[i] > cube.low[i])) throw Error("The LUT says that its colors end before they start.");
    return cube;
}

/** Warmth, brightness, contrast and saturation, without keeping the colors within 0 and 1. */
static void adjust(const Effects::Look& look, double kr, double kb, double c[3]) {
    const double warm = look.warmth / 100. * 0.1, bright = look.brightness / 200., contrast = std::pow(4., look.contrast / 100.), saturation = 1 + look.saturation / 100.;
    c[0] += warm, c[2] -= warm;
    for (int i = 0; i < 3; i++) c[i] = (c[i] + bright - 0.5) * contrast + 0.5;
    const double y = kr * c[0] + (1 - kr - kb) * c[1] + kb * c[2];
    for (int i = 0; i < 3; i++) c[i] = y + (c[i] - y) * saturation;
}

void changeColor(const Effects::Look& look, const Cube* cube, double kr, double kb, double c[3]) {
    for (int i = 0; i < 3; i++) c[i] = std::clamp(c[i], 0., 1.);
    if (cube) cube->apply(c);
    adjust(look, kr, kb, c);
    for (int i = 0; i < 3; i++) c[i] = std::clamp(c[i], 0., 1.);
}

ColorChange::ColorChange(const Effects::Look& look, const Colors& colors) : full_(colors.fullRange), deep_(colors.deep) {
    if (!look.lut.empty()) cube_ = std::make_unique<Cube>(Cube::read(look.lut));
    const AVLumaCoefficients* k = av_csp_luma_coeffs_from_avcsp(colors.matrix);
    if (!k) k = av_csp_luma_coeffs_from_avcsp(AVCOL_SPC_BT709);
    kr_ = av_q2d(k->cr), kb_ = av_q2d(k->cb), kg_ = 1 - kr_ - kb_;
    // The changes are straight, so three colors and black say all about them.
    double zero[3] = {0, 0, 0};
    adjust(look, kr_, kb_, zero);
    for (int i = 0; i < 3; i++) {
        b_[i] = float(zero[i]);
        double one[3] = {0, 0, 0};
        one[i] = 1;
        adjust(look, kr_, kb_, one);
        for (int j = 0; j < 3; j++) a_[i][j] = float(one[j] - zero[j]);
    }
}

ColorChange::~ColorChange() = default;

template <typename T>
void ColorChange::applyTo(AVFrame* f) const {
    const AVPixFmtDescriptor* d = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(f->format));
    const int sw = d->log2_chroma_w, sh = d->log2_chroma_h, cw = f->width >> sw, ch = f->height >> sh;
    const int most = deep_ ? 1023 : 255, unit = deep_ ? 4 : 1;
    // From samples to shares, with Y from 0 to 1 and U and V from -0.5 to 0.5, and back.
    const float yScale = full_ ? 1.f / most : 1.f / (219 * unit), yZero = full_ ? 0 : 16.f * unit;
    const float cScale = full_ ? 1.f / most : 1.f / (224 * unit), cZero = 128.f * unit;
    const float yOut = full_ ? float(most) : 219.f * unit, cOut = full_ ? float(most) : 224.f * unit;
    const float kr = float(kr_), kb = float(kb_), kg = float(kg_), toU = 1 / (2 * (1 - kb)), toV = 1 / (2 * (1 - kr));
    // RGB for a brightness y with these colors, changed.
    const auto change = [&](float y, float ru, float gu, float bu, float out[3]) {
        double c[3] = {std::clamp(y + ru, 0.f, 1.f), std::clamp(y + gu, 0.f, 1.f), std::clamp(y + bu, 0.f, 1.f)};
        if (cube_) cube_->apply(c);
        for (int j = 0; j < 3; j++) out[j] = std::clamp(float(c[0]) * a_[0][j] + float(c[1]) * a_[1][j] + float(c[2]) * a_[2][j] + b_[j], 0.f, 1.f);
    };
    const auto level = [&](float x) { return T(std::clamp(int(std::lround(x)), 0, most)); };
    inRows(ch, [&](int from, int to) {
        for (int cy = from; cy < to; cy++) {
            T* u = reinterpret_cast<T*>(f->data[1] + int64_t(cy) * f->linesize[1]);
            T* v = reinterpret_cast<T*>(f->data[2] + int64_t(cy) * f->linesize[2]);
            for (int cx = 0; cx < cw; cx++) {
                const float us = (u[cx] - cZero) * cScale, vs = (v[cx] - cZero) * cScale;
                const float ru = 2 * (1 - kr) * vs, bu = 2 * (1 - kb) * us, gu = -(kr * ru + kb * bu) / kg;
                int sum = 0;
                float c[3];
                for (int j = 0; j < 1 << sh; j++) {
                    T* row = reinterpret_cast<T*>(f->data[0] + int64_t((cy << sh) + j) * f->linesize[0]) + (cx << sw);
                    for (int i = 0; i < 1 << sw; i++) {
                        sum += row[i];
                        change((row[i] - yZero) * yScale, ru, gu, bu, c);
                        row[i] = level((kr * c[0] + kg * c[1] + kb * c[2]) * yOut + yZero);
                    }
                }
                const int count = 1 << (sw + sh);
                change((float((sum + count / 2) / count) - yZero) * yScale, ru, gu, bu, c);
                const float y = kr * c[0] + kg * c[1] + kb * c[2];
                u[cx] = level((c[2] - y) * toU * cOut + cZero), v[cx] = level((c[0] - y) * toV * cOut + cZero);
            }
        }
    });
}

void ColorChange::apply(AVFrame* f) const {
    if (deep_) applyTo<uint16_t>(f);
    else applyTo<uint8_t>(f);
}
