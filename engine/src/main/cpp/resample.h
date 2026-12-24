// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cmath>
#include <cstdint>
#include <vector>

/**
 * Where the samples of a line come from: number i lies at scale * (i + 0.5) + shift - 0.5 of the source, which may be
 * between two samples. Only those from low to before high count, so that nothing gets in from outside of a crop.
 */
struct Axis {
    double scale = 1, shift = 0;
    int low = 0, high = 0, count = 0;

    bool operator==(const Axis&) const = default;
    /** Whether each sample is one of the source as it is. */
    bool exact() const { return scale == 1 && shift == std::floor(shift); }
};

/** The weights of the source's samples for each sample of a line, bicubic. A smaller picture takes all samples into account. */
class Weights {
public:
    /** Does nothing if they are for this axis already. */
    void prepare(const Axis& axis);

    int count() const { return axis_.count; }
    int taps() const { return taps_; }
    const int* starts() const { return starts_.data(); }
    /** taps() for each sample. Their sum is UNIT. */
    const int16_t* values() const { return values_.data(); }
    static constexpr int BITS = 14, UNIT = 1 << BITS;

private:
    Axis axis_;
    int taps_ = 0;
    std::vector<int> starts_;
    std::vector<int16_t> values_;
};

/** Makes the rows from to before to of a plane with 8 bits (T = uint8_t) or up to 14 (T = uint16_t) in each sample. */
template <typename T>
void resample(const uint8_t* src, int srcStride, const Weights& across, const Weights& down, uint8_t* dst, int dstStride, int bits, int from, int to);
