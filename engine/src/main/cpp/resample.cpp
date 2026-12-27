// SPDX-License-Identifier: GPL-3.0-or-later
#include "resample.h"

#include <algorithm>

/** The curve that libswscale uses for "bicubic", so that a picture looks the same whoever makes it smaller. */
static double cubic(double x) {
    constexpr double a = -0.6;
    x = std::abs(x);
    if (x < 1) return ((a + 2) * x - (a + 3)) * x * x + 1;
    return x < 2 ? ((a * x - 5 * a) * x + 8 * a) * x - 4 * a : 0;
}

Axis colorAxis(const Axis& a, bool half, double place) {
    const int step = half ? 2 : 1;
    Axis c = a;
    c.count = a.count / 2;
    c.scale = a.scale * 2 / step;
    c.shift = (a.scale * (place + 0.5) + a.shift - 0.5 - (half ? place : 0)) / step + 0.5 - 0.5 * c.scale;
    c.low = a.low / step;
    c.high = std::max(c.low + 1, (a.high + step - 1) / step);
    return c;
}

void Weights::prepare(const Axis& axis) {
    if (axis == axis_ && taps_) return;
    axis_ = axis;
    const double wide = std::max(1., axis.scale);
    const int reach = axis.exact() ? 1 : 2 * int(std::ceil(2 * wide));
    taps_ = std::clamp(axis.high - axis.low, 1, reach);
    starts_.resize(axis.count);
    values_.resize(size_t(axis.count) * taps_);
    std::vector<double> weights(taps_);
    for (int i = 0; i < axis.count; i++) {
        const double center = axis.scale * (i + 0.5) + axis.shift - 0.5;
        const int first = axis.exact() ? int(std::lround(center)) : int(std::floor(center)) - reach / 2 + 1;
        const int start = starts_[i] = std::clamp(first, axis.low, axis.high - taps_);
        std::fill(weights.begin(), weights.end(), 0);
        double sum = 0;
        // What lies outside looks like the sample at the edge.
        for (int k = 0; k < reach; k++) {
            const double weight = reach == 1 ? 1 : cubic((first + k - center) / wide);
            weights[std::clamp(first + k, axis.low, axis.high - 1) - start] += weight;
            sum += weight;
        }
        int16_t* to = &values_[size_t(i) * taps_];
        int left = UNIT;
        for (int k = 0; k < taps_; k++) left -= to[k] = int16_t(std::lround(weights[k] / sum * UNIT));
        *std::max_element(to, to + taps_) += int16_t(left);
    }
}

/** One row, with 14 bits in each sample. TAPS is 0 if only known when running. */
template <typename T, int TAPS>
static void rowOf(const T* in, const Weights& w, int bits, int16_t* out) {
    const int taps = TAPS ? TAPS : w.taps(), count = w.count();
    const int* starts = w.starts();
    const int16_t* values = w.values();
    for (int x = 0; x < count; x++, values += taps) {
        const T* s = in + starts[x];
        int32_t sum = 1 << (bits - 1);
        for (int k = 0; k < taps; k++) sum += s[k] * values[k];
        out[x] = int16_t(sum >> bits);
    }
}

template <typename T>
void resample(const uint8_t* src, int srcStride, const Weights& across, const Weights& down, uint8_t* dst, int dstStride, int bits, int from, int to) {
    const int taps = down.taps(), width = across.count(), most = (1 << bits) - 1, shift = 2 * Weights::BITS - bits;
    // The rows that are needed again for the next one.
    std::vector<int16_t> rows(size_t(taps) * width);
    std::vector<int> held(taps, -1);
    std::vector<int32_t> sums(width);
    for (int y = from; y < to; y++) {
        const int16_t* values = down.values() + size_t(y) * taps;
        std::fill(sums.begin(), sums.end(), 1 << (shift - 1));
        for (int k = 0; k < taps; k++) {
            const int at = down.starts()[y] + k, place = at % taps;
            int16_t* row = &rows[size_t(place) * width];
            if (held[place] != at) {
                const T* in = reinterpret_cast<const T*>(src + int64_t(at) * srcStride);
                switch (across.taps()) {
                    case 1: rowOf<T, 1>(in, across, bits, row); break;
                    case 4: rowOf<T, 4>(in, across, bits, row); break;
                    case 8: rowOf<T, 8>(in, across, bits, row); break;
                    default: rowOf<T, 0>(in, across, bits, row);
                }
                held[place] = at;
            }
            const int32_t value = values[k];
            int32_t* sum = sums.data();
            for (int x = 0; x < width; x++) sum[x] += value * row[x];
        }
        T* out = reinterpret_cast<T*>(dst + int64_t(y) * dstStride);
        for (int x = 0; x < width; x++) out[x] = T(std::clamp(sums[x] >> shift, 0, most));
    }
}

template void resample<uint8_t>(const uint8_t*, int, const Weights&, const Weights&, uint8_t*, int, int, int, int);
template void resample<uint16_t>(const uint8_t*, int, const Weights&, const Weights&, uint8_t*, int, int, int, int);

template <typename T>
void tilted(const uint8_t* src, int srcStride, const Tilt& t, uint8_t* dst, int dstStride, int count, int bits, int from, int to) {
    // A smaller picture takes all samples into account.
    const double wide = std::max({1., std::hypot(t.ax, t.ay), std::hypot(t.bx, t.by)});
    constexpr int PHASES = 256;
    const int taps = 2 * int(std::ceil(2 * wide)), most = (1 << bits) - 1;
    std::vector<int16_t> table(size_t(PHASES + 1) * taps);
    for (int p = 0; p <= PHASES; p++) {
        std::vector<double> weights(taps);
        double sum = 0;
        for (int k = 0; k < taps; k++) sum += weights[k] = cubic((k - (taps / 2 - 1) - double(p) / PHASES) / wide);
        int16_t* to_ = &table[size_t(p) * taps];
        int left = Weights::UNIT;
        for (int k = 0; k < taps; k++) left -= to_[k] = int16_t(std::lround(weights[k] / sum * Weights::UNIT));
        *std::max_element(to_, to_ + taps) += int16_t(left);
    }
    const ptrdiff_t line = srcStride / ptrdiff_t(sizeof(T));
    const T* plane = reinterpret_cast<const T*>(src);
    std::vector<T> edge(size_t(taps) * taps);
    for (int y = from; y < to; y++) {
        T* out = reinterpret_cast<T*>(dst + int64_t(y) * dstStride);
        for (int x = 0; x < count; x++) {
            const double u = t.x0 + x * t.ax + y * t.bx, v = t.y0 + x * t.ay + y * t.by;
            // How much of the sample lies in the picture, whose first sample begins at -0.5.
            const double inside = std::min({u, v, t.width - 1 - u, t.height - 1 - v}) + 0.5, share = inside / wide + 0.5;
            if (share <= 0) continue;
            const int left = int(std::floor(u)), top = int(std::floor(v));
            const int16_t* across = &table[size_t(std::lround((u - left) * PHASES)) * taps];
            const int16_t* down = &table[size_t(std::lround((v - top) * PHASES)) * taps];
            const int first = left - taps / 2 + 1, upper = top - taps / 2 + 1;
            const T* s = plane + upper * line + first;
            ptrdiff_t step = line;
            if (first < 0 || upper < 0 || first + taps > t.width || upper + taps > t.height) {
                for (int j = 0; j < taps; j++)
                    for (int i = 0; i < taps; i++) edge[size_t(j) * taps + i] = plane[std::clamp(upper + j, 0, t.height - 1) * line + std::clamp(first + i, 0, t.width - 1)];
                s = edge.data(), step = taps;
            }
            int32_t sum = 1 << (2 * Weights::BITS - bits - 1);
            for (int j = 0; j < taps; j++, s += step) {
                int32_t row = 1 << (bits - 1);
                for (int i = 0; i < taps; i++) row += s[i] * across[i];
                sum += (row >> bits) * down[j];
            }
            const int value = std::clamp(sum >> (2 * Weights::BITS - bits), 0, most);
            out[x] = share >= 1 ? T(value) : T(std::lround(out[x] + (value - out[x]) * share));
        }
    }
}

template <typename T>
static void blurLine(T* line, ptrdiff_t step, int count, int reach, std::vector<int>& copy) {
    copy.resize(count);
    for (int i = 0; i < count; i++) copy[i] = line[i * step];
    const auto at = [&](int i) { return copy[std::clamp(i, 0, count - 1)]; };
    int sum = 0;
    const int all = 2 * reach + 1;
    for (int i = -reach; i <= reach; i++) sum += at(i);
    for (int i = 0; i < count; i++) {
        line[i * step] = T((sum + all / 2) / all);
        sum += at(i + reach + 1) - at(i - reach);
    }
}

template <typename T>
void blur(uint8_t* data, int stride, int width, int height, int reach) {
    T* plane = reinterpret_cast<T*>(data);
    const ptrdiff_t line = stride / ptrdiff_t(sizeof(T));
    std::vector<int> copy;
    for (int time = 0; time < 3; time++) {
        for (int y = 0; y < height; y++) blurLine(plane + y * line, 1, width, reach, copy);
        for (int x = 0; x < width; x++) blurLine(plane + x, line, height, reach, copy);
    }
}

template void tilted<uint8_t>(const uint8_t*, int, const Tilt&, uint8_t*, int, int, int, int, int);
template void tilted<uint16_t>(const uint8_t*, int, const Tilt&, uint8_t*, int, int, int, int, int);
template void blur<uint8_t>(uint8_t*, int, int, int, int);
template void blur<uint16_t>(uint8_t*, int, int, int, int);
