// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of HDR to SDR: patches of known brightness against the formulas in BUILD_PROMPT.md, and which peak a file has.
// hdr_test <test>...      without one, the names of all
#include <array>
#include <map>

#include "helpers.h"
#include "stage.h"
#include "tone.h"

extern "C" {
#include <libavutil/dovi_meta.h>
#include <libavutil/mastering_display_metadata.h>
}

namespace {

using Rgb = std::array<double, 3>;

struct Failure : std::runtime_error {
    using std::runtime_error::runtime_error;
};

double pqLevel(double nits) {
    const double y = std::pow(nits / 10000, 0.1593017578125);
    return std::pow((0.8359375 + 18.8515625 * y) / (1 + 18.6875 * y), 78.84375);
}

double hlgLevel(double scene) { return scene <= 1. / 12 ? std::sqrt(3 * scene) : 0.17883277 * std::log(12 * scene - 0.28466892) + 0.55991073; }

/** The scene light for which a screen of 1000 nits shows these nits. */
Rgb hlgScene(const Rgb& nits) {
    const double y = 0.2627 * nits[0] + 0.6780 * nits[1] + 0.0593 * nits[2], scene = std::pow(y / 1000, 1 / 1.2);
    if (y <= 0) return {};
    const double gain = 1000 * std::pow(scene, 0.2);
    return {nits[0] / gain, nits[1] / gain, nits[2] / gain};
}

/** What the brief says, step by step and in double precision: the levels of red, green and blue from 0 to 1. */
Rgb expected(const Rgb& nits, double peak, bool picture) {
    const double p = peak / 203, x = std::max({nits[0], nits[1], nits[2]}) / 203;
    double y = 0.8 * x;
    if (x > 1) {
        const double t = p > 1 ? std::min(1., (x - 1) / (p - 1)) : 1, k = 4 * (p - 1) - 1;
        y = t < 1 ? 0.8 + 0.2 * t * (1 + k) / (1 + k * t) : 1;
    }
    Rgb c{};
    if (x > 0) for (int i = 0; i < 3; i++) c[i] = nits[i] / 203 * y / x;
    const Rgb wide = c;
    c[0] = 1.660491 * wide[0] - 0.587641 * wide[1] - 0.072850 * wide[2];
    c[1] = -0.124550 * wide[0] + 1.132900 * wide[1] - 0.008349 * wide[2];
    c[2] = -0.018151 * wide[0] - 0.100579 * wide[1] + 1.118730 * wide[2];
    for (double& v : c) {
        v = std::clamp(v, 0., 1.);
        v = !picture ? std::pow(v, 1 / 2.4) : v <= 0.0031308 ? 12.92 * v : 1.055 * std::pow(v, 1 / 2.4) - 0.055;
    }
    return c;
}

/** The other way round, for a level that a video holds. */
double pqNits(double level) {
    const double p = std::pow(std::clamp(level, 0., 1.), 1 / 78.84375);
    return 10000 * std::pow(std::max(0., p - 0.8359375) / (18.8515625 - 18.6875 * p), 1 / 0.1593017578125);
}

Rgb hlgNits(const Rgb& levels) {
    Rgb e;
    for (int i = 0; i < 3; i++) {
        const double l = std::clamp(levels[i], 0., 1.);
        e[i] = l <= 0.5 ? l * l / 3 : (std::exp((l - 0.55991073) / 0.17883277) + 0.28466892) / 12;
    }
    const double gain = 1000 * std::pow(0.2627 * e[0] + 0.6780 * e[1] + 0.0593 * e[2], 0.2);
    return {e[0] * gain, e[1] * gain, e[2] * gain};
}

/** A picture of one color in 10-bit BT.2020, as a video stores it. nits become what its rounded levels say. */
FramePtr patch(Rgb& nits, AVColorTransferCharacteristic curve, AVPixelFormat format = AV_PIX_FMT_YUV420P10) {
    FramePtr f = newFrame();
    f->format = format, f->width = 64, f->height = 48, f->color_trc = curve, f->colorspace = AVCOL_SPC_BT2020_NCL, f->color_range = AVCOL_RANGE_MPEG;
    check(av_frame_get_buffer(f.get(), 0), "Frame");
    const Rgb light = curve == AVCOL_TRC_ARIB_STD_B67 ? hlgScene(nits) : nits;
    Rgb c;
    for (int i = 0; i < 3; i++) c[i] = curve == AVCOL_TRC_ARIB_STD_B67 ? hlgLevel(light[i]) : pqLevel(light[i]);
    const double y = 0.2627 * c[0] + 0.6780 * c[1] + 0.0593 * c[2];
    const int levels[3] = {int(std::lround(64 + 876 * y)), int(std::lround(512 + 896 * (c[2] - y) / 1.8814)), int(std::lround(512 + 896 * (c[0] - y) / 1.4746))};
    const double y2 = (levels[0] - 64) / 876., u = (levels[1] - 512) / 896., v = (levels[2] - 512) / 896.;
    const Rgb rounded{y2 + 1.4746 * v, y2 - 0.164553 * u - 0.571353 * v, y2 + 1.8814 * u};
    nits = curve == AVCOL_TRC_ARIB_STD_B67 ? hlgNits(rounded) : Rgb{pqNits(rounded[0]), pqNits(rounded[1]), pqNits(rounded[2])};
    const auto* d = av_pix_fmt_desc_get(format);
    for (int p = 0; p < 3; p++)
        for (int row = 0; row < (p ? 48 >> d->log2_chroma_h : 48); row++)
            std::fill_n(reinterpret_cast<uint16_t*>(f->data[p] + row * f->linesize[p]), p ? 64 >> d->log2_chroma_w : 64, uint16_t(levels[p]));
    return f;
}

/** Red, green and blue from 0 to 255 of the middle of a converted picture, from its rounded samples. */
Rgb shown(const AVFrame* f) {
    const auto at = [&](int p) { return double(f->data[p][20 * f->linesize[p] + 30]); };
    const double y = (at(0) - 16) / 219, u = (at(1) - 128) / 224, v = (at(2) - 128) / 224;
    return {255 * (y + 1.5748 * v), 255 * (y - 0.187324 * u - 0.468124 * v), 255 * (y + 1.8556 * u)};
}

std::string say(const Rgb& c) { return std::to_string(c[0]) + " " + std::to_string(c[1]) + " " + std::to_string(c[2]); }

/** Gray may be off by one level, colors by two, as the brief says, counted from the rounded levels that the source has. */
std::string patches(AVColorTransferCharacteristic curve, const std::vector<double>& peaks) {
    FramePool pool;
    double worstGray = 0, worst = 0;
    for (const double peak : peaks)
        for (const bool picture : {false, true}) {
            ToneMapper mapper(curve, peak, picture);
            for (const double nits : {0., 1., 10., 50., 100., 203., 400., 600., 1000., 4000.}) {
                if (curve == AVCOL_TRC_ARIB_STD_B67 && nits > 1000) continue;
                for (const AVPixelFormat format : {AV_PIX_FMT_YUV420P10, AV_PIX_FMT_YUV422P10, AV_PIX_FMT_YUV444P10}) {
                    Rgb gray{nits, nits, nits};
                    const FramePtr out = mapper.convert(patch(gray, curve, format).get(), pool);
                    const double wanted = 16 + 219 * expected(gray, peak, picture)[0];
                    const double off = std::abs(out->data[0][20 * out->linesize[0] + 30] - wanted);
                    worstGray = std::max(worstGray, off);
                    if (off > 1.01) throw Failure(std::to_string(nits) + " nits of " + std::to_string(peak) + ": level " + std::to_string(out->data[0][20 * out->linesize[0] + 30]) + " instead of " + std::to_string(wanted));
                    if (std::abs(out->data[1][0] - 128) > 1 || std::abs(out->data[2][0] - 128) > 1) throw Failure("gray gets a color");
                }
                // Colors that BT.709 can show as well.
                for (const Rgb& mix : {Rgb{1, 0.6, 0.5}, {0.5, 1, 0.6}, {0.5, 0.6, 1}, {1, 1, 0.5}, {0.9, 0.7, 0.6}}) {
                    if (nits < 10) continue;
                    Rgb color{nits * mix[0], nits * mix[1], nits * mix[2]};
                    const Rgb got = shown(mapper.convert(patch(color, curve).get(), pool).get()), wanted = expected(color, peak, picture);
                    for (int i = 0; i < 3; i++) {
                        const double off = std::abs(std::clamp(got[i], 0., 255.) - 255 * wanted[i]);
                        worst = std::max(worst, off);
                        if (off > 2) throw Failure(say(color) + " nits of " + std::to_string(peak) + " become " + say(got) + " instead of " + say({255 * wanted[0], 255 * wanted[1], 255 * wanted[2]}));
                    }
                }
            }
            // The one number that everybody compares.
            Rgb gray{203, 203, 203};
            const int white = mapper.convert(patch(gray, curve).get(), pool)->data[0][0];
            if (!picture && std::abs(white - 216) > 1) throw Failure("white has level " + std::to_string(white));
        }
    return "gray off by " + std::to_string(worstGray) + " at most, colors by " + std::to_string(worst);
}

struct Par {
    AVCodecParameters* p = avcodec_parameters_alloc();
    ~Par() { avcodec_parameters_free(&p); }
    template <class T>
    T* add(AVPacketSideDataType type, size_t size = sizeof(T)) {
        auto* sd = av_packet_side_data_new(&p->coded_side_data, &p->nb_coded_side_data, type, size, 0);
        memset(sd->data, 0, size);
        return reinterpret_cast<T*>(sd->data);
    }
};

std::string peaks() {
    for (const auto& [light, screen, wanted] : std::vector<std::tuple<int, int, double>>{
             {1000, 4000, 1000}, {600, 0, 600}, {-1, 4000, 4000}, {0, 600, 600}, {50, 1000, 203}, {20000, 1000, 1000}, {-1, -1, 1000}, {0, 0, 1000}, {20000, 20000, 1000}, {-1, 100, 203}}) {
        for (const bool onFrame : {false, true}) {
            Par par;
            par.p->color_trc = AVCOL_TRC_SMPTE2084;
            FramePtr f = newFrame();
            f->color_trc = AVCOL_TRC_SMPTE2084;
            if (light >= 0) {
                if (onFrame) av_content_light_metadata_create_side_data(f.get())->MaxCLL = unsigned(light);
                else par.add<AVContentLightMetadata>(AV_PKT_DATA_CONTENT_LIGHT_LEVEL)->MaxCLL = unsigned(light);
            }
            if (screen >= 0) {
                auto* m = onFrame ? av_mastering_display_metadata_create_side_data(f.get()) : par.add<AVMasteringDisplayMetadata>(AV_PKT_DATA_MASTERING_DISPLAY_METADATA);
                m->has_luminance = 1, m->max_luminance = {screen * 10000, 10000}, m->min_luminance = {1, 10000};
            }
            if (const double got = peakOf(par.p, f.get()); got != wanted)
                throw Failure("light " + std::to_string(light) + ", screen " + std::to_string(screen) + ": " + std::to_string(got) + " instead of " + std::to_string(wanted));
            f->color_trc = AVCOL_TRC_ARIB_STD_B67;
            if (peakOf(par.p, f.get()) != 1000) throw Failure("HLG has another peak than 1000 nits");
        }
    }
    return "";
}

std::string dolby() {
    for (const int profile : {5, 8}) {
        Par par;
        par.add<AVDOVIDecoderConfigurationRecord>(AV_PKT_DATA_DOVI_CONF)->dv_profile = uint8_t(profile);
        if (toneProblem(par.p).empty() != (profile != 5)) throw Failure("profile " + std::to_string(profile));
    }
    return "";
}

/** The curve never goes down, does not jump, and ends at full white. */
std::string curve() {
    FramePool pool;
    for (const double peak : {203., 210., 300., 1000., 10000.}) {
        ToneMapper mapper(AVCOL_TRC_SMPTE2084, peak, false);
        int before = 0;
        for (double nits = 0.1; nits < 10000; nits *= 1.03) {
            Rgb gray{nits, nits, nits};
            const int level = mapper.convert(patch(gray, AVCOL_TRC_SMPTE2084).get(), pool)->data[0][0];
            if (level < before) throw Failure("darker again at " + std::to_string(nits) + " nits");
            before = level;
        }
        Rgb gray{peak, peak, peak};
        const int end = mapper.convert(patch(gray, AVCOL_TRC_SMPTE2084).get(), pool)->data[0][0];
        // With a peak that is hardly above white, white and peak lie within the steps of 10 bits.
        if (peak >= 300 && std::abs(end - 235) > 1) throw Failure("the peak of " + std::to_string(peak) + " gets level " + std::to_string(end));
        if (before != 235) throw Failure("more than the peak is not full white but " + std::to_string(before));
    }
    return "";
}

const std::map<std::string, std::string (*)()> TESTS = {
    {"pq", [] { return patches(AVCOL_TRC_SMPTE2084, {300, 600, 1000, 4000, 10000}); }}, {"hlg", [] { return patches(AVCOL_TRC_ARIB_STD_B67, {1000}); }},
    {"peaks", peaks}, {"dolby", dolby}, {"curve", curve},
};

}  // namespace

int main(int argc, char** argv) {
    av_log_set_level(getenv("VERBOSE") ? AV_LOG_WARNING : AV_LOG_FATAL);
    if (argc < 2) for (auto& [name, f] : TESTS) printf("%s\n", name.c_str());
    bool ok = true;
    for (int i = 1; i < argc; i++) {
        std::string note;
        bool good = true;
        try {
            note = TESTS.at(argv[i])();
        } catch (const std::exception& e) {
            note = e.what(), good = ok = false;
        }
        printf("%s %-8s %s\n", good ? "ok  " : "FAIL", argv[i], note.c_str());
        fflush(stdout);
    }
    return !ok;
}
