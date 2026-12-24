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
