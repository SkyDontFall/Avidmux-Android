// SPDX-License-Identifier: GPL-3.0-or-later
#include "follow.h"

#include <algorithm>
#include <cmath>
#include <array>
#include <complex>
#include <memory>

#include "stage.h"

extern "C" {
#include <libavutil/tx.h>
}

namespace {

using Complex = std::complex<float>;
static_assert(sizeof(Complex) == sizeof(AVComplexFloat));

constexpr int N = 64;              // the side of the patch that the filter sees, in its own pixels
constexpr double CONTEXT = 1.5;    // the patch is this much larger than the area, so that the object can move
constexpr double SIGMA = 2;        // of the wanted answer, a peak in the middle
constexpr double LEARN = 0.125;    // how much each frame adds to the filter
constexpr int LARGEST = 640;       // the frames are made this small at most, which is enough to follow and much quicker

/** A Fourier transform of N × N complex numbers: the rows, then the columns. */
class Fourier {
public:
    explicit Fourier(bool inverse) {
        const float scale = inverse ? 1.f / N : 1.f;
        if (av_tx_init(&tx_, &fn_, AV_TX_FLOAT_FFT, inverse, N, &scale, AV_TX_UNALIGNED) < 0) throw Error("The Fourier transform cannot be made.");
    }
    ~Fourier() { av_tx_uninit(&tx_); }
    Fourier(const Fourier&) = delete;
    Fourier& operator=(const Fourier&) = delete;

    void operator()(std::vector<Complex>& v) {
        std::array<Complex, N> in, out;
        for (int y = 0; y < N; y++) {
            std::copy_n(&v[size_t(y) * N], N, in.begin());
            fn_(tx_, out.data(), in.data(), sizeof(Complex));
            std::copy_n(out.begin(), N, &v[size_t(y) * N]);
        }
        for (int x = 0; x < N; x++) {
            for (int y = 0; y < N; y++) in[y] = v[size_t(y) * N + x];
            fn_(tx_, out.data(), in.data(), sizeof(Complex));
            for (int y = 0; y < N; y++) v[size_t(y) * N + x] = out[y];
        }
    }

private:
    AVTXContext* tx_ = nullptr;
    av_tx_fn fn_ = nullptr;
};

/** The brightness of a frame of YUV, from 0 to 255, between its pixels. */
double brightness(const AVFrame* f, double x, double y) {
    x = std::clamp(x - 0.5, 0., f->width - 1.), y = std::clamp(y - 0.5, 0., f->height - 1.);
    const int x0 = int(x), y0 = int(y), x1 = std::min(x0 + 1, f->width - 1), y1 = std::min(y0 + 1, f->height - 1);
    const double fx = x - x0, fy = y - y0;
    const auto at = [&](int px, int py) {
        const uint8_t* row = f->data[0] + int64_t(py) * f->linesize[0];
        return f->format == AV_PIX_FMT_YUV420P10 ? reinterpret_cast<const uint16_t*>(row)[px] / 4. : double(row[px]);
    };
    return (at(x0, y0) * (1 - fx) + at(x1, y0) * fx) * (1 - fy) + (at(x0, y1) * (1 - fx) + at(x1, y1) * fx) * fy;
}

/**
 * The patch around a middle, of side pixels of the frame, turned by angle and made larger by scale: the logarithm of its
 * brightness, with a mean of 0 and a deviation of 1, and darker to its edges, so that they do not count as a jump.
 */
std::vector<Complex> patchOf(const AVFrame* f, double cx, double cy, double side, double angle = 0, double scale = 1) {
    std::vector<double> v(N * N);
    const double step = side / N / scale, c = std::cos(angle), s = std::sin(angle);
    for (int y = 0; y < N; y++)
        for (int x = 0; x < N; x++) {
            const double dx = (x + 0.5 - N / 2.) * step, dy = (y + 0.5 - N / 2.) * step;
            v[size_t(y) * N + x] = std::log1p(brightness(f, cx + c * dx - s * dy, cy + s * dx + c * dy));
        }
    double mean = 0, squares = 0;
    for (const double a : v) mean += a;
    mean /= v.size();
    for (const double a : v) squares += (a - mean) * (a - mean);
    const double deviation = std::sqrt(squares / v.size()) + 1e-5;
    std::vector<Complex> out(N * N);
    for (int y = 0; y < N; y++)
        for (int x = 0; x < N; x++) {
            const double window = std::sin(M_PI * (x + 0.5) / N) * std::sin(M_PI * (y + 0.5) / N);
            out[size_t(y) * N + x] = float((v[size_t(y) * N + x] - mean) / deviation * window);
        }
    return out;
}

/** Where the answer is largest, between its pixels, and how much larger than the rest: the peak to sidelobe ratio. */
struct Peak {
    double x, y, ratio;
};
Peak peakOf(const std::vector<Complex>& answer) {
    int best = 0;
    for (int i = 1; i < N * N; i++)
        if (answer[i].real() > answer[best].real()) best = i;
    const int px = best % N, py = best / N;
    double sum = 0, squares = 0;
    int count = 0;
    for (int y = 0; y < N; y++)
        for (int x = 0; x < N; x++) {
            // The sidelobe is all but 11 × 11 around the peak.
            if (std::abs(x - px) <= 5 && std::abs(y - py) <= 5) continue;
            const double a = answer[size_t(y) * N + x].real();
            sum += a, squares += a * a, count++;
        }
    const double mean = sum / count, deviation = std::sqrt(std::max(0., squares / count - mean * mean)) + 1e-9;
    // A parabola through the peak and its neighbours.
    const auto shift = [&](double before, double at, double after) {
        const double d = before - 2 * at + after;
        return d < 0 ? std::clamp(0.5 * (before - after) / d, -0.5, 0.5) : 0.;
    };
    const auto a = [&](int x, int y) { return double(answer[size_t((y + N) % N) * N + (x + N) % N].real()); };
    return {px + shift(a(px - 1, py), a(px, py), a(px + 1, py)), py + shift(a(px, py - 1), a(px, py), a(px, py + 1)),
            (answer[best].real() - mean) / deviation};
}

}  // namespace

Followed follow(const Source& source, int first, int last, const Effects::Area& area, const Progress& progress) {
    const Size seen = seenSize(source);
    const double shrink = std::min(1., double(LARGEST) / std::max(seen.width, seen.height));
    const Size small{std::max(16, 2 * int(seen.width * shrink / 2)), std::max(16, 2 * int(seen.height * shrink / 2))};
    if (!(area.width > 0 && area.height > 0) || first < 0 || last < first || last >= source.frameCount()) throw Error("There is nothing to follow.");
    FrameDecoder decoder(source, 1);
    Stage stage(source, decoder, Effects{}, small, Colors::of(source));
    double cx = (area.left + area.width / 2) * small.width, cy = (area.top + area.height / 2) * small.height;
    const double side = std::max(8., CONTEXT * std::max(area.width * small.width, area.height * small.height));
    Fourier forward(false), inverse(true);

    // The wanted answer: a peak in the middle.
    std::vector<Complex> wanted(N * N);
    for (int y = 0; y < N; y++)
        for (int x = 0; x < N; x++)
            wanted[size_t(y) * N + x] = float(std::exp(-((x - N / 2) * (x - N / 2) + (y - N / 2) * (y - N / 2)) / (2 * SIGMA * SIGMA)));
    forward(wanted);
    // The filter is a / b. It starts from the first frame, also slightly turned and scaled, so that it is not too sure of one picture.
    std::vector<Complex> a(N * N), b(N * N);
    Followed out;
    FramePtr f = stage.get(first);
    for (const auto& [angle, scale] : std::initializer_list<std::pair<double, double>>{{0, 1}, {0.1, 1}, {-0.1, 1}, {0, 0.93}, {0, 1.07}, {0.05, 0.96}, {-0.05, 1.04}, {0.15, 1}}) {
        std::vector<Complex> p = patchOf(f.get(), cx, cy, side, angle, scale);
        forward(p);
        for (int i = 0; i < N * N; i++) a[i] += wanted[i] * std::conj(p[i]), b[i] += p[i] * std::conj(p[i]);
    }
    out.middles.emplace_back(cx / small.width, cy / small.height);
    for (int n = first + 1; n <= last; n++) {
        report(progress, double(n - first) / (last - first + 1));
        f = stage.get(n);
        std::vector<Complex> answer = patchOf(f.get(), cx, cy, side);
        forward(answer);
        double floor = 0;
        for (int i = 0; i < N * N; i++) floor = std::max(floor, double(b[i].real()));
        for (int i = 0; i < N * N; i++) answer[i] *= a[i] / (b[i] + float(1e-4 * floor));
        inverse(answer);
        const Peak peak = peakOf(answer);
        cx += (peak.x - N / 2) * side / N, cy += (peak.y - N / 2) * side / N;
        if (peak.ratio < SURE || cx < 0 || cy < 0 || cx > small.width || cy > small.height) {
            out.lost = n;
            break;
        }
        out.middles.emplace_back(cx / small.width, cy / small.height);
        std::vector<Complex> p = patchOf(f.get(), cx, cy, side);
        forward(p);
        for (int i = 0; i < N * N; i++)
            a[i] = float(LEARN) * wanted[i] * std::conj(p[i]) + float(1 - LEARN) * a[i], b[i] = float(LEARN) * p[i] * std::conj(p[i]) + float(1 - LEARN) * b[i];
    }
    return out;
}
